package com.ruralerides.snapvm.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import android.graphics.Bitmap
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.AssetDownloadPhase
import com.ruralerides.snapvm.engine.BionicWineRuntimeOption
import com.ruralerides.snapvm.engine.Box64WineRootfsHelper
import com.ruralerides.snapvm.engine.ConsoleLogLine
import com.ruralerides.snapvm.engine.DetectedMissingDll
import com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator
import com.ruralerides.snapvm.engine.HostGpuProbeResult
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.InstalledTurnipDriver
import com.ruralerides.snapvm.engine.ManagedVmAssetState
import com.ruralerides.snapvm.engine.QemuProcessState
import com.ruralerides.snapvm.engine.SafeModeCrashPrompt
import com.ruralerides.snapvm.engine.SnapPrefixStudioEngine
import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.engine.VmAssetDownloadManager
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.WineV2SharpnessAndStorageEngine
import com.ruralerides.snapvm.engine.VmSoftwareDownloadState
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.WineAudioDriverOption
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport
import com.ruralerides.snapvm.engine.WineLivePerfMetrics
import com.ruralerides.snapvm.engine.WineShortcutPin
import com.ruralerides.snapvm.engine.WineShortcutStore
import com.ruralerides.snapvm.engine.WineWindowSummary
import com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner
import com.ruralerides.snapvm.engine.WinlatorXServer
import com.ruralerides.snapvm.ui.SnapVmUiCopy
import com.ruralerides.snapvm.ui.components.CustomWcpAndSoImportCard
import com.ruralerides.snapvm.ui.components.GpuDriversSettingsSection
import com.ruralerides.snapvm.ui.components.SoLinkerInitialTab
import com.ruralerides.snapvm.ui.components.WineAppProfilesSheet
import com.ruralerides.snapvm.ui.components.WineDxToolsAndFixesSheet
import com.ruralerides.snapvm.ui.components.WineFileWiringInspectorCard
import com.ruralerides.snapvm.ui.components.WinePowerInspectorSheet
import com.ruralerides.snapvm.ui.components.WinePrefixFileBrowserSheet
import com.ruralerides.snapvm.ui.components.WineSmokeTestCard
import com.ruralerides.snapvm.ui.components.WineSnapshotsAndCloneSheet
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogo
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogoKind
import com.ruralerides.snapvm.ui.components.SnapLogoBadgeStyle
import com.ruralerides.snapvm.ui.components.WineSoLibrariesLinkerSheet
import com.ruralerides.snapvm.ui.components.WineToolsPanelSheet
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.cardShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import com.ruralerides.snapvm.viewmodel.CursorInputMode
import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode
import com.ruralerides.snapvm.viewmodel.WineWorkspaceTab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Dedicated Wine Studio Workspace — completely isolated from Virtual Machines (QEMU/AVF/Disks/Snapshots).
 *
 * Houses four clean, focused Wine-only tabs:
 * 1. Containers — manage, create (with CreateWineContainerWindow), configure, and launch Bionic Vanilla Wine & Proton containers
 * 2. Viewer — standalone Wine X11R6 (:0) desktop canvas (`WineContainerViewerScreen`)
 * 3. Binaries — 1-tap live downloads, direct URL/local `.wcp` & `.so` import, File Wiring Inspector, Box64/FEXCore, Bionic ARM64 Sysroot, GPU drivers, and DirectX packs
 * 4. Settings — Mesa Turnip/Zink Vulkan GPU drivers, Wine X11 scaling/input controls, and Wine open-source licenses
 */
@Composable
fun WineWorkspaceScreen(
    selectedTab: WineWorkspaceTab,
    wineContainers: List<VirtualMachineEntity>,
    selectedWineVmId: Int?,
    activeVmId: Int?,
    processState: QemuProcessState,
    activePid: Int?,
    activeAccelStatus: String,
    lastError: String?,
    lastExitCode: Int? = null,
    consoleLogs: List<ConsoleLogLine>,
    wineX11Frame: ImageBitmap?,
    wineMappedWindowCount: Int = 0,
    wineMappedWindows: List<WineWindowSummary> = emptyList(),
    wineAppExitTick: Long = 0L,
    audioMuted: Boolean = false,
    nativeLibraryDir: String,
    hostSpecs: HostSystemSpecs,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    vmSoftwareStates: Map<String, VmSoftwareDownloadState>,
    isImmersiveFullscreen: Boolean,
    scalingMode: ResolutionScalingMode,
    cursorMode: CursorInputMode,
    pointerSpeedScale: Float,
    hostGpuProbe: HostGpuProbeResult,
    installedTurnipDrivers: List<InstalledTurnipDriver>,
    activeTurnipDriverId: String?,
    turnipTuDebugSysmem: Boolean,
    turnipAutoInstallBusy: Boolean,
    onSelectWineTab: (WineWorkspaceTab) -> Unit,
    onSelectWineContainer: (Int) -> Unit,
    onLaunchWine: (VirtualMachineEntity) -> Unit,
    onStopWine: () -> Unit,
    onDeleteWine: (VirtualMachineEntity) -> Unit,
    onCreateWineEnvironment: (WineContainerConfig, VirtualMachineEntity, Boolean) -> Unit,
    onUpdateWineEnvironment: (VirtualMachineEntity) -> Unit,
    onDownloadAsset: (VmAssetId) -> Unit,
    onCancelAssetDownload: (VmAssetId) -> Unit,
    onDeleteAsset: (VmAssetId) -> Unit,
    onDownloadAndAutoConfigureWine: (WineEnvironmentType) -> Unit,
    onImportTranslatorBinary: (String) -> Unit,
    selectedBionicRuntime: BionicWineRuntimeOption = BionicWineRuntimeOption.PROTON_11_X64,
    onSelectBionicRuntime: (BionicWineRuntimeOption) -> Unit = {},
    onWipeAndReinstallRuntime: (BionicWineRuntimeOption) -> Unit = {},
    onImportLocalWineWcp: (BionicWineRuntimeOption) -> Unit = {},
    onOpenSoftwareCatalog: (VirtualMachineEntity) -> Unit,
    onRefreshSoftwareForVm: (Int) -> Unit,
    onDownloadWineSoftware: (VirtualMachineEntity, VmSoftwarePackageId) -> Unit,
    onDownloadWineStarterPack: (VirtualMachineEntity, WineEnvironmentType) -> Unit,
    onToggleFullscreen: () -> Unit,
    onCycleScalingMode: () -> Unit,
    onToggleCursorMode: () -> Unit,
    onSetScalingMode: (ResolutionScalingMode) -> Unit,
    onSetCursorMode: (CursorInputMode) -> Unit,
    onSetPointerSpeedScale: (Float) -> Unit,
    onCheckTurnipUpdates: () -> Unit,
    onImportCustomTurnip: () -> Unit,
    onSelectVulkanDriver: (String?) -> Unit,
    onDeleteVulkanDriver: (String) -> Unit,
    onSetTuDebugSysmem: (Boolean) -> Unit,
    onSendPointer: (Int, Int, Int) -> Unit,
    onSendKey: (Int, Boolean) -> Unit,
    onSendKeyWithModifiers: (Int, Boolean, Boolean, Boolean, Boolean) -> Unit,
    onTypeTextToWine: (String) -> Unit,
    onClearLogs: () -> Unit,
    onEnterPipMode: () -> Unit,
    onLaunchWindowsApp: (String) -> Unit = {},
    isLandscapeWidescreen: Boolean = false,
    onFocusWineWindow: (Int) -> Unit = {},
    onToggleMinimizeWineWindow: (Int) -> Unit = {},
    onToggleMaximizeWineWindow: (Int) -> Unit = {},
    onToggleAudioMute: () -> Unit = {},
    onToggleOrientation: () -> Unit = {},
    wineLivePerfMetrics: WineLivePerfMetrics = WineLivePerfMetrics(),
    telemetryCpuPercent: Float = 0f,
    telemetryRamRssMb: Int = 0,
    batteryTempC: Float = 0f,
    onCloseWineWindow: (Int) -> Unit = {},
    onRepairWineRegistry: (VirtualMachineEntity) -> Unit = {},
    onRestartWineserver: (VirtualMachineEntity) -> Unit = {},
    onCloneWineContainer: (VirtualMachineEntity, String) -> Unit = { _, _ -> },
    onUpdateWineAudioSettings: (VirtualMachineEntity, WineAudioDriverOption, Int, Int) -> Unit = { _, _, _, _ -> },
    onPinWineHomeShortcut: (VirtualMachineEntity) -> Unit = {},
    onLaunchWineAppForContainer: (VirtualMachineEntity, String) -> Unit = { _, app -> onLaunchWindowsApp(app) },
    isAdvancedMode: Boolean = false,
    onSnapWineWindowLeft: (Int) -> Unit = {},
    onSnapWineWindowRight: (Int) -> Unit = {},
    onTileWineWindows: () -> Unit = {},
    onCascadeWineWindows: () -> Unit = {},
    onMinimizeAllWineWindows: () -> Unit = {},
    onToggleAlwaysOnTopWindow: (Int) -> Unit = {},
    onPlayTestSound: (((Boolean, String) -> Unit)?) -> Unit = {},
    onRestartExplorer: (VirtualMachineEntity) -> Unit = {},
    onForceKillHungApps: (VirtualMachineEntity, ((Boolean, String) -> Unit)?) -> Unit = { _, _ -> },
    onRunWineBackgroundCmd: (VirtualMachineEntity, String) -> Unit = { vm, cmd -> onLaunchWineAppForContainer(vm, cmd) },
    onInstallFirefoxAndOpenUrl: (VirtualMachineEntity, String) -> Unit = { _, _ -> },
    safeModeCrashPrompt: SafeModeCrashPrompt? = null,
    onRelaunchSafeMode: (VirtualMachineEntity, SafeModeCrashPrompt) -> Unit = { _, _ -> },
    onSaveSafeMode: (VirtualMachineEntity, SafeModeCrashPrompt) -> Unit = { _, _ -> },
    onDismissSafeModePrompt: () -> Unit = {},
    detectedMissingDll: DetectedMissingDll? = null,
    onInstallMissingDllPackage: (VirtualMachineEntity, VmSoftwarePackageId) -> Unit = { _, _ -> },
    onImportCustomDll: (VirtualMachineEntity) -> Unit = {},
    onDismissMissingDll: () -> Unit = {},
    pendingDotNetMonoPrompt: Pair<Int, String>? = null,
    onInstallDotNetMono: (VirtualMachineEntity) -> Unit = {},
    onInstallWineGecko: (VirtualMachineEntity) -> Unit = {},
    onLaunchIgnoringMonoPrompt: (VirtualMachineEntity, String) -> Unit = { _, _ -> },
    onDismissDotNetMonoPrompt: () -> Unit = {},
    onRunBrowserFixAll: (VirtualMachineEntity) -> Unit = {},
    onInstallWebCodecs: () -> Unit = {},
    verifiedGpuTier: com.ruralerides.snapvm.engine.WineEngineFutureGuard.VerifiedGpuTier? = null,
    onSwitchToWineD3dOpenGl: (VirtualMachineEntity, SafeModeCrashPrompt?) -> Unit = { _, _ -> },
    onApplyAndroid39BitMemoryFix: (VirtualMachineEntity, SafeModeCrashPrompt?) -> Unit = { _, _ -> },
    onOpenSmartAssistantForCrash: (VirtualMachineEntity, SafeModeCrashPrompt?) -> Unit = { _, _ -> },
    onInstallRuntimePackage: (VirtualMachineEntity, VmSoftwarePackageId) -> Unit = { vm, pkg -> onDownloadWineSoftware(vm, pkg) },
    onOpenAiAdvisor: () -> Unit = {},
    onOpenGuidedDeviceSetup: () -> Unit = {},
    onOpenVersionPicker: () -> Unit = {},
    liveRuntimeVersions: List<com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.WineProtonReleaseOption> = emptyList(),
    isLoadingRuntimeVersions: Boolean = false,
    installingReleaseId: String? = null,
    onRefreshLiveRuntimeVersions: () -> Unit = {},
    onDownloadSpecificRuntimeVersion: (com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.WineProtonReleaseOption) -> Unit = {},
    wineFileWiringReport: WineFileWiringAndCustomImport.WineFileWiringReport? = null,
    customImportStatus: String? = null,
    isCustomImportBusy: Boolean = false,
    onRefreshWineWiringAudit: () -> Unit = {},
    onAutoWireAllWineFiles: () -> Unit = {},
    onImportCustomWineUrl: (String, WineFileWiringAndCustomImport.CustomImportTarget) -> Unit = { _, _ -> },
    onPickLocalCustomWineFile: (WineFileWiringAndCustomImport.CustomImportTarget) -> Unit = {},
    onCaptureWineScreenshot: (Bitmap?, String) -> Unit = { _, _ -> },
    onSendMultiTouch: (List<com.ruralerides.snapvm.engine.WinlatorXServer.TouchPointerSample>) -> Unit = {},
    smartAssistantContent: @Composable () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var createPresetType by remember { mutableStateOf<WineEnvironmentType?>(null) }
    var editingWineContainer by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    var deleteConfirmTarget by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    var filesSheetTarget by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    var snapshotsSheetTarget by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    var profilesSheetTarget by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    var dxToolsSheetTarget by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    var wineToolsSheetTarget by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    var powerInspectorTarget by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    var appTilesSheetTarget by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    var showSoLinkerSheet by remember { mutableStateOf(false) }
    var pinnedRefreshTick by remember { mutableIntStateOf(0) }

    val activeViewerVm = remember(wineContainers, selectedWineVmId, activeVmId) {
        wineContainers.firstOrNull { it.id == activeVmId }
            ?: wineContainers.firstOrNull { it.id == selectedWineVmId }
            ?: wineContainers.firstOrNull()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (selectedTab) {
            WineWorkspaceTab.CONTAINERS -> {
                WineContainersListTab(
                    wineContainers = wineContainers,
                    activeVmId = activeVmId,
                    processState = processState,
                    nativeLibraryDir = nativeLibraryDir,
                    managedAssets = managedAssets,
                    pinnedRefreshTick = pinnedRefreshTick,
                    isAdvancedMode = isAdvancedMode,
                    onCreateNew = { envType -> createPresetType = envType },
                    onOpenAiAdvisor = onOpenAiAdvisor,
                    onOpenBinaries = { onSelectWineTab(WineWorkspaceTab.BINARIES) },
                    onLaunch = { vm ->
                        onSelectWineContainer(vm.id)
                        onLaunchWine(vm)
                    },
                    onOpenViewer = { vm ->
                        onSelectWineContainer(vm.id)
                        onSelectWineTab(WineWorkspaceTab.VIEWER)
                    },
                    onStop = onStopWine,
                    onConfigure = { vm -> editingWineContainer = vm },
                    onOpenSoftware = onOpenSoftwareCatalog,
                    onOpenFiles = { vm -> filesSheetTarget = vm },
                    onOpenBackupClone = { vm -> snapshotsSheetTarget = vm },
                    onOpenProfiles = { vm -> profilesSheetTarget = vm },
                    onOpenDxTools = { vm -> dxToolsSheetTarget = vm },
                    onOpenWineTools = { vm -> wineToolsSheetTarget = vm },
                    onOpenPowerInspector = { vm -> powerInspectorTarget = vm },
                    onOpenAppTiles = { vm -> appTilesSheetTarget = vm },
                    onPinHomeShortcut = onPinWineHomeShortcut,
                    onLaunchPinnedApp = { vm, cmd ->
                        onSelectWineContainer(vm.id)
                        onLaunchWineAppForContainer(vm, cmd)
                    },
                    onUnpinShortcut = { vm, pinId ->
                        scope.launch(Dispatchers.IO) {
                            WineShortcutStore.unpinShortcut(context.filesDir, vm.id, pinId)
                            pinnedRefreshTick++
                        }
                    },
                    onOpenGuidedDeviceSetup = onOpenGuidedDeviceSetup,
                    onOpenVersionPicker = onOpenVersionPicker,
                    onDelete = { vm -> deleteConfirmTarget = vm }
                )
            }

            WineWorkspaceTab.VIEWER -> {
                if (activeViewerVm != null) {
                    WineContainerViewerScreen(
                        activeVm = activeViewerVm,
                        processState = if (activeVmId == activeViewerVm.id) processState else QemuProcessState.STOPPED,
                        activePid = if (activeVmId == activeViewerVm.id) activePid else null,
                        activeAccelStatus = activeAccelStatus,
                        lastError = lastError,
                        lastExitCode = lastExitCode,
                        consoleLogs = consoleLogs,
                        wineX11Frame = wineX11Frame,
                        wineMappedWindowCount = if (activeVmId == activeViewerVm.id) wineMappedWindowCount else 0,
                        wineMappedWindows = if (activeVmId == activeViewerVm.id) wineMappedWindows else emptyList(),
                        wineAppExitTick = wineAppExitTick,
                        audioMuted = audioMuted,
                        nativeLibraryDir = nativeLibraryDir,
                        isImmersiveFullscreen = isImmersiveFullscreen,
                        scalingMode = scalingMode,
                        cursorMode = cursorMode,
                        pointerSpeedScale = pointerSpeedScale,
                        onToggleFullscreen = onToggleFullscreen,
                        onCycleScalingMode = onCycleScalingMode,
                        onToggleCursorMode = onToggleCursorMode,
                        onLaunchWine = { onLaunchWine(activeViewerVm) },
                        onStopWine = onStopWine,
                        onSendPointer = onSendPointer,
                        onSendKey = onSendKey,
                        onSendKeyWithModifiers = onSendKeyWithModifiers,
                        onTypeTextToWine = onTypeTextToWine,
                        onClearLogs = onClearLogs,
                        onOpenSoftwareCatalog = { onOpenSoftwareCatalog(activeViewerVm) },
                        onOpenRequiredLibraries = { onSelectWineTab(WineWorkspaceTab.BINARIES) },
                        onEnterPipMode = onEnterPipMode,
                        onLaunchWindowsApp = onLaunchWindowsApp,
                        onFocusWineWindow = onFocusWineWindow,
                        onToggleMinimizeWineWindow = onToggleMinimizeWineWindow,
                        onToggleMaximizeWineWindow = onToggleMaximizeWineWindow,
                        onToggleAudioMute = onToggleAudioMute,
                        isLandscapeWidescreen = isLandscapeWidescreen,
                        onToggleOrientation = onToggleOrientation,
                        onBackToContainers = { onSelectWineTab(WineWorkspaceTab.CONTAINERS) },
                        wineLivePerfMetrics = if (activeVmId == activeViewerVm.id) wineLivePerfMetrics else WineLivePerfMetrics(),
                        telemetryCpuPercent = telemetryCpuPercent,
                        telemetryRamRssMb = telemetryRamRssMb,
                        batteryTempC = batteryTempC,
                        onCloseWineWindow = onCloseWineWindow,
                        onRepairWineRegistry = { onRepairWineRegistry(activeViewerVm) },
                        onRestartWineserver = { onRestartWineserver(activeViewerVm) },
                        onCloneContainer = { cloneName -> onCloneWineContainer(activeViewerVm, cloneName) },
                        onUpdateAudioSettings = { drv, rate, buf ->
                            onUpdateWineAudioSettings(activeViewerVm, drv, rate, buf)
                        },
                        onPinHomeShortcut = { onPinWineHomeShortcut(activeViewerVm) },
                        isAdvancedMode = isAdvancedMode,
                        onSnapWineWindowLeft = onSnapWineWindowLeft,
                        onSnapWineWindowRight = onSnapWineWindowRight,
                        onTileWineWindows = onTileWineWindows,
                        onCascadeWineWindows = onCascadeWineWindows,
                        onMinimizeAllWineWindows = onMinimizeAllWineWindows,
                        onToggleAlwaysOnTopWindow = onToggleAlwaysOnTopWindow,
                        onPlayTestSound = onPlayTestSound,
                        onRestartExplorer = { onRestartExplorer(activeViewerVm) },
                        onForceKillHungApps = { cb -> onForceKillHungApps(activeViewerVm, cb) },
                        onRunWineBackgroundCmd = { cmd -> onRunWineBackgroundCmd(activeViewerVm, cmd) },
                        onInstallFirefoxAndOpenUrl = { url ->
                            onInstallFirefoxAndOpenUrl(activeViewerVm, url)
                        },
                        safeModeCrashPrompt = safeModeCrashPrompt,
                        onRelaunchSafeMode = { prompt -> onRelaunchSafeMode(activeViewerVm, prompt) },
                        onSaveSafeMode = { prompt -> onSaveSafeMode(activeViewerVm, prompt) },
                        onDismissSafeModePrompt = onDismissSafeModePrompt,
                        detectedMissingDll = detectedMissingDll,
                        onInstallMissingDllPackage = { pkg -> onInstallMissingDllPackage(activeViewerVm, pkg) },
                        onImportCustomDll = { onImportCustomDll(activeViewerVm) },
                        onDismissMissingDll = onDismissMissingDll,
                        pendingDotNetMonoPrompt = pendingDotNetMonoPrompt,
                        onInstallDotNetMono = { onInstallDotNetMono(activeViewerVm) },
                        onLaunchIgnoringMonoPrompt = { cmd -> onLaunchIgnoringMonoPrompt(activeViewerVm, cmd) },
                        onDismissDotNetMonoPrompt = onDismissDotNetMonoPrompt,
                        onRunBrowserFixAll = { onRunBrowserFixAll(activeViewerVm) },
                        onInstallWebCodecs = onInstallWebCodecs,
                        onInstallRuntimePackage = { pkg -> onInstallRuntimePackage(activeViewerVm, pkg) },
                        verifiedGpuTier = if (activeVmId == activeViewerVm.id) verifiedGpuTier else null,
                        onSwitchToWineD3dOpenGl = { prompt -> onSwitchToWineD3dOpenGl(activeViewerVm, prompt) },
                        onApplyAndroid39BitMemoryFix = { prompt -> onApplyAndroid39BitMemoryFix(activeViewerVm, prompt) },
                        onOpenSmartAssistantForCrash = { prompt -> onOpenSmartAssistantForCrash(activeViewerVm, prompt) },
                        onOpenPowerInspector = { powerInspectorTarget = activeViewerVm },
                        onCaptureScreenshotPng = { bmp -> onCaptureWineScreenshot(bmp, activeViewerVm.name) },
                        onOpenAppTilesSheet = { appTilesSheetTarget = activeViewerVm },
                        onSendMultiTouch = onSendMultiTouch
                    )
                } else {
                    WineViewerEmptyState(
                        onCreateWine = { createPresetType = WineEnvironmentType.SOFTWARE },
                        onOpenBinaries = { onSelectWineTab(WineWorkspaceTab.BINARIES) }
                    )
                }
            }

            WineWorkspaceTab.BINARIES -> {
                WineBinariesTab(
                    nativeLibraryDir = nativeLibraryDir,
                    managedAssets = managedAssets,
                    selectedBionicRuntime = selectedBionicRuntime,
                    onSelectBionicRuntime = onSelectBionicRuntime,
                    onWipeAndReinstallRuntime = onWipeAndReinstallRuntime,
                    onDownloadAsset = onDownloadAsset,
                    onCancelAssetDownload = onCancelAssetDownload,
                    onDeleteAsset = onDeleteAsset,
                    onImportTranslatorBinary = onImportTranslatorBinary,
                    onImportLocalWineWcp = onImportLocalWineWcp,
                    onOpenSoLinker = { showSoLinkerSheet = true },
                    onOpenGuidedDeviceSetup = onOpenGuidedDeviceSetup,
                    onOpenVersionPicker = onOpenVersionPicker,
                    wineContainers = wineContainers,
                    selectedWineVmId = selectedWineVmId,
                    onInstallDotNetMono = onInstallDotNetMono,
                    onInstallWineGecko = onInstallWineGecko,
                    wineFileWiringReport = wineFileWiringReport,
                    customImportStatus = customImportStatus,
                    isCustomImportBusy = isCustomImportBusy,
                    onRefreshWineWiringAudit = onRefreshWineWiringAudit,
                    onAutoWireAllWineFiles = onAutoWireAllWineFiles,
                    onImportCustomWineUrl = onImportCustomWineUrl,
                    onPickLocalCustomWineFile = onPickLocalCustomWineFile
                )
            }

            WineWorkspaceTab.ASSISTANT -> {
                smartAssistantContent()
            }

            WineWorkspaceTab.SETTINGS -> {
                WineSettingsTab(
                    hostGpuProbe = hostGpuProbe,
                    installedTurnipDrivers = installedTurnipDrivers,
                    activeTurnipDriverId = activeTurnipDriverId,
                    turnipTuDebugSysmem = turnipTuDebugSysmem,
                    turnipAutoInstallBusy = turnipAutoInstallBusy,
                    scalingMode = scalingMode,
                    cursorMode = cursorMode,
                    pointerSpeedScale = pointerSpeedScale,
                    activeContainer = activeViewerVm,
                    nativeLibraryDir = nativeLibraryDir,
                    onCheckTurnipUpdates = onCheckTurnipUpdates,
                    onImportCustomTurnip = onImportCustomTurnip,
                    onSelectVulkanDriver = onSelectVulkanDriver,
                    onDeleteVulkanDriver = onDeleteVulkanDriver,
                    onSetTuDebugSysmem = onSetTuDebugSysmem,
                    onSetScalingMode = onSetScalingMode,
                    onSetCursorMode = onSetCursorMode,
                    onSetPointerSpeedScale = onSetPointerSpeedScale,
                    onRepairPrefix = { target -> onRepairWineRegistry(target) },
                    onFixBrowsers = onRunBrowserFixAll,
                    onOpenBinaries = { onSelectWineTab(WineWorkspaceTab.BINARIES) }
                )
            }
        }

        createPresetType?.let { envType ->
            val draftWineVm = remember(envType) {
                VirtualMachineEntity(
                    name = envType.presetTitle,
                    osFamily = "Windows",
                    engineType = VirtualizationEngineType.FEX_WINE_DXVK,
                    architecture = "x86_64",
                    cpuCores = 4,
                    ramLimitMb = 4096,
                    primaryImageUri = "",
                    primaryImageName = selectedBionicRuntime.label,
                    primaryImageFormat = "ROOTFS",
                    primaryImageSizeBytes = 0L,
                    bootloaderMode = "WINE_USER_SPACE",
                    gpuAccelMode = "TURNIP_ZINK_DXVK",
                    displayResolution = "1280x720",
                    wineEnvironmentType = envType.id
                )
            }
            CreateWineContainerWindow(
                draftVm = draftWineVm,
                hostSpecs = hostSpecs,
                wineDownloadState = managedAssets[VmAssetId.PROTON_11_X86_64_ROOTFS],
                winlatorSysrootState = managedAssets[VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64],
                onDownloadAndAutoConfigureWine = onDownloadAndAutoConfigureWine,
                onCancelWineDownload = { onCancelAssetDownload(VmAssetId.PROTON_11_X86_64_ROOTFS) },
                onDownloadSysroot = { onDownloadAsset(VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64) },
                onCancelSysrootDownload = { onCancelAssetDownload(VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64) },
                vmSoftwareStates = vmSoftwareStates,
                onDownloadWineSoftware = onDownloadWineSoftware,
                onDownloadWineStarterPack = onDownloadWineStarterPack,
                onDismiss = { createPresetType = null },
                onCreate = { cfg, entity, launchNow ->
                    createPresetType = null
                    onCreateWineEnvironment(cfg, entity, launchNow)
                },
                managedAssets = managedAssets,
                selectedBionicRuntime = selectedBionicRuntime,
                liveVersions = liveRuntimeVersions,
                isLoadingVersions = isLoadingRuntimeVersions,
                installingReleaseId = installingReleaseId,
                onRefreshVersions = onRefreshLiveRuntimeVersions,
                onSelectBionicRuntime = onSelectBionicRuntime,
                onDownloadSpecificVersion = onDownloadSpecificRuntimeVersion,
                onDownloadAsset = onDownloadAsset,
                onCancelAssetDownload = onCancelAssetDownload
            )
        }

        editingWineContainer?.let { targetVm ->
            val targetSlotAsset = when (selectedBionicRuntime) {
                BionicWineRuntimeOption.VANILLA_WINE -> VmAssetId.WINE_VANILLA_BIONIC_ROOTFS
                BionicWineRuntimeOption.PROTON_9_0 -> VmAssetId.PROTON_11_X86_64_ROOTFS
                BionicWineRuntimeOption.PROTON_11_X64 -> VmAssetId.PROTON_11_X86_64_ROOTFS
                BionicWineRuntimeOption.PROTON_11_ARM64EC -> VmAssetId.PROTON_11_ARM64EC_ROOTFS
            }
            WineEnvironmentConfigSheet(
                vm = targetVm,
                isCreatingNew = false,
                hostSpecs = hostSpecs,
                wineDownloadState = managedAssets[targetSlotAsset] ?: managedAssets[VmAssetId.PROTON_11_X86_64_ROOTFS],
                onDownloadAndAutoConfigureWine = onDownloadAndAutoConfigureWine,
                onCancelWineDownload = { onCancelAssetDownload(targetSlotAsset) },
                vmSoftwareStates = vmSoftwareStates,
                onRefreshSoftwareForVm = onRefreshSoftwareForVm,
                onDownloadWineSoftware = onDownloadWineSoftware,
                onDownloadWineStarterPack = onDownloadWineStarterPack,
                nativeLibraryDir = nativeLibraryDir,
                onImportCustomDll = onImportCustomDll,
                onOpenBinariesTab = {
                    editingWineContainer = null
                    onSelectWineTab(WineWorkspaceTab.BINARIES)
                },
                onFixBrowsersForContainer = onRunBrowserFixAll,
                managedAssets = managedAssets,
                onDownloadAsset = onDownloadAsset,
                onCancelAssetDownload = onCancelAssetDownload,
                onDismiss = { editingWineContainer = null },
                onSave = { cfg, updatedEntity, launchNow ->
                    runCatching { WineContainerConfigStore.save(context.filesDir, cfg) }
                    onUpdateWineEnvironment(updatedEntity)
                    pinnedRefreshTick++
                    editingWineContainer = null
                    if (launchNow) {
                        onSelectWineContainer(updatedEntity.id)
                        onLaunchWine(updatedEntity)
                    }
                }
            )
        }

        deleteConfirmTarget?.let { target ->
            AlertDialog(
                onDismissRequest = { deleteConfirmTarget = null },
                title = { Text("Delete Wine Container?", fontWeight = FontWeight.Bold) },
                text = { Text("Remove '${target.name}' from your Wine containers list?") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onDeleteWine(target)
                            deleteConfirmTarget = null
                        },
                        modifier = Modifier.testTag("wine_confirm_delete_btn")
                    ) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deleteConfirmTarget = null }) {
                        Text("Cancel")
                    }
                }
            )
        }

        filesSheetTarget?.let { target ->
            WinePrefixFileBrowserSheet(
                vm = target,
                filesDir = context.filesDir,
                prefixDir = File(context.filesDir, "wine_prefix_vm_${target.id}"),
                onRunInWine = { cmd ->
                    filesSheetTarget = null
                    onSelectWineContainer(target.id)
                    onLaunchWineAppForContainer(target, cmd)
                },
                onPinnedChanged = { pinnedRefreshTick++ },
                onDismiss = { filesSheetTarget = null }
            )
        }

        snapshotsSheetTarget?.let { target ->
            val targetRunning = activeVmId == target.id &&
                (processState == QemuProcessState.RUNNING || processState == QemuProcessState.STARTING)
            WineSnapshotsAndCloneSheet(
                vm = target,
                isContainerRunning = targetRunning,
                filesDir = context.filesDir,
                prefixDir = File(context.filesDir, "wine_prefix_vm_${target.id}"),
                onStopBeforeRestore = onStopWine,
                onCloneContainer = { cloneName -> onCloneWineContainer(target, cloneName) },
                onDismiss = { snapshotsSheetTarget = null }
            )
        }

        profilesSheetTarget?.let { target ->
            WineAppProfilesSheet(
                vm = target,
                filesDir = context.filesDir,
                prefixDir = File(context.filesDir, "wine_prefix_vm_${target.id}"),
                onDismiss = { profilesSheetTarget = null }
            )
        }

        dxToolsSheetTarget?.let { target ->
            WineDxToolsAndFixesSheet(
                vm = target,
                filesDir = context.filesDir,
                prefixDir = File(context.filesDir, "wine_prefix_vm_${target.id}"),
                onRunWineCommand = { cmd ->
                    dxToolsSheetTarget = null
                    onSelectWineContainer(target.id)
                    onLaunchWineAppForContainer(target, cmd)
                },
                onOpenSoftwareCatalog = {
                    dxToolsSheetTarget = null
                    onOpenSoftwareCatalog(target)
                },
                onOpenBinariesTab = {
                    dxToolsSheetTarget = null
                    onSelectWineTab(WineWorkspaceTab.BINARIES)
                },
                onConfigUpdated = { pinnedRefreshTick++ },
                onDismiss = { dxToolsSheetTarget = null }
            )
        }

        wineToolsSheetTarget?.let { target ->
            val targetRunning = activeVmId == target.id &&
                (processState == QemuProcessState.RUNNING || processState == QemuProcessState.STARTING)
            WineToolsPanelSheet(
                vm = target,
                prefixDir = File(context.filesDir, "wine_prefix_vm_${target.id}"),
                isAdvancedMode = isAdvancedMode,
                isContainerRunning = targetRunning,
                onRunWineCommand = { cmd ->
                    onSelectWineContainer(target.id)
                    onLaunchWineAppForContainer(target, cmd)
                },
                onRunBackgroundCommand = { cmd ->
                    onRunWineBackgroundCmd(target, cmd)
                },
                onRestartExplorer = { onRestartExplorer(target) },
                onRepairRegistryAndDxdiagn = { onRepairWineRegistry(target) },
                onForceKillHungApps = { cb -> onForceKillHungApps(target, cb) },
                onTestSound = onPlayTestSound,
                onInstallRuntimePackage = { pkg -> onInstallRuntimePackage(target, pkg) },
                onRunBrowserFixAll = { onRunBrowserFixAll(target) },
                onInstallWebCodecs = onInstallWebCodecs,
                onDismiss = { wineToolsSheetTarget = null }
            )
        }

        if (showSoLinkerSheet) {
            WineSoLibrariesLinkerSheet(
                filesDir = context.filesDir,
                nativeLibraryDir = nativeLibraryDir,
                isAdvancedMode = isAdvancedMode,
                initialTab = SoLinkerInitialTab.AUTOFIX,
                onDismiss = { showSoLinkerSheet = false }
            )
        }

        powerInspectorTarget?.let { target ->
            val targetRunning = activeVmId == target.id &&
                (processState == QemuProcessState.RUNNING || processState == QemuProcessState.STARTING)
            WinePowerInspectorSheet(
                vm = target,
                filesDir = context.filesDir,
                prefixDir = File(context.filesDir, "wine_prefix_vm_${target.id}"),
                isContainerRunning = targetRunning,
                onStopContainer = onStopWine,
                onLaunchCommand = { cmd ->
                    powerInspectorTarget = null
                    onSelectWineContainer(target.id)
                    onLaunchWineAppForContainer(target, cmd)
                },
                onDismiss = {
                    powerInspectorTarget = null
                    pinnedRefreshTick++
                }
            )
        }

        appTilesSheetTarget?.let { target ->
            val prefixDir = remember(target.id) { File(context.filesDir, "wine_prefix_vm_${target.id}") }
            val tiles by produceState<List<com.ruralerides.snapvm.engine.WineAppTileModel>>(
                initialValue = emptyList(),
                target.id,
                pinnedRefreshTick
            ) {
                value = withContext(Dispatchers.IO) {
                    com.ruralerides.snapvm.engine.WineAppTileCoordinator.loadAppTiles(context.filesDir, target.id, prefixDir)
                }
            }
            com.ruralerides.snapvm.ui.components.WineAppTilesSheet(
                containerName = target.name,
                tiles = tiles,
                onDismiss = { appTilesSheetTarget = null },
                onRefreshTiles = { pinnedRefreshTick++ },
                onLaunchAppTile = { tile ->
                    appTilesSheetTarget = null
                    onSelectWineContainer(target.id)
                    onLaunchWineAppForContainer(target, tile.app.guestCommand)
                },
                onAutoProfileAppTile = { tile ->
                    scope.launch(Dispatchers.IO) {
                        com.ruralerides.snapvm.engine.WineAppTileCoordinator.synthesizeAndSaveProfileForApp(
                            filesDir = context.filesDir,
                            prefixDir = prefixDir,
                            containerId = target.id,
                            app = tile.app
                        )
                        pinnedRefreshTick++
                    }
                },
                onPinAppTileToHome = { tile ->
                    com.ruralerides.snapvm.engine.WineAppTileCoordinator.requestPinWineAppShortcut(context, target, tile.app)
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WineContainersListTab(
    wineContainers: List<VirtualMachineEntity>,
    activeVmId: Int?,
    processState: QemuProcessState,
    nativeLibraryDir: String,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    pinnedRefreshTick: Int,
    isAdvancedMode: Boolean,
    onCreateNew: (WineEnvironmentType) -> Unit,
    onOpenAiAdvisor: () -> Unit,
    onOpenBinaries: () -> Unit,
    onLaunch: (VirtualMachineEntity) -> Unit,
    onOpenViewer: (VirtualMachineEntity) -> Unit,
    onStop: () -> Unit,
    onConfigure: (VirtualMachineEntity) -> Unit,
    onOpenSoftware: (VirtualMachineEntity) -> Unit,
    onOpenFiles: (VirtualMachineEntity) -> Unit,
    onOpenBackupClone: (VirtualMachineEntity) -> Unit,
    onOpenProfiles: (VirtualMachineEntity) -> Unit,
    onOpenDxTools: (VirtualMachineEntity) -> Unit,
    onOpenWineTools: (VirtualMachineEntity) -> Unit,
    onOpenPowerInspector: (VirtualMachineEntity) -> Unit,
    onOpenAppTiles: (VirtualMachineEntity) -> Unit = {},
    onPinHomeShortcut: (VirtualMachineEntity) -> Unit,
    onLaunchPinnedApp: (VirtualMachineEntity, String) -> Unit,
    onUnpinShortcut: (VirtualMachineEntity, String) -> Unit,
    onOpenGuidedDeviceSetup: () -> Unit = {},
    onOpenVersionPicker: () -> Unit = {},
    onDelete: (VirtualMachineEntity) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val box64Phase = managedAssets[VmAssetId.BOX64_ARM64_BINARY]?.phase
    val fexPhase = managedAssets[VmAssetId.FEX_EMU_ARM64_BINARY]?.phase
    val winePhaseKey = listOf(
        managedAssets[VmAssetId.PROTON_11_X86_64_ROOTFS]?.phase,
        managedAssets[VmAssetId.PROTON_11_ARM64EC_ROOTFS]?.phase,
        managedAssets[VmAssetId.WINE_VANILLA_BIONIC_ROOTFS]?.phase,
        managedAssets[VmAssetId.WINE_BOX64_MINIMAL_ROOTFS]?.phase
    ).joinToString("|")
    val translatorInstalled = remember(nativeLibraryDir, box64Phase, fexPhase) {
        val (_, b1) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeLibraryDir, context.filesDir, "libbox64.so")
        val (_, b2) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeLibraryDir, context.filesDir, "libwowbox64.so")
        val (_, f1) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeLibraryDir, context.filesDir, "libFEXInterpreter.so")
        val (_, f2) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeLibraryDir, context.filesDir, "libfex_emu.so")
        b1 || b2 || f1 || f2
    }
    val wineInstalled by produceState(
        initialValue = false,
        key1 = winePhaseKey,
        key2 = context
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            Box64WineRootfsHelper.isWineRuntimeReady(context)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("wine_containers_list_tab"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Dedicated Wine Mode Hero Banner
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmCardChrome(tokens)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Wine & Proton Studio",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "Vanilla Wine, Proton x86_64 & Proton ARM64EC • Embedded X11 :0 • Zero QEMU",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0x2210B981),
                        border = BorderStroke(1.dp, Color(0x6610B981))
                    ) {
                        Text(
                            text = "${wineContainers.size} Active",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF34D399),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onCreateNew(WineEnvironmentType.SOFTWARE) },
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_mode_create_container_btn")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("New Wine Container", fontWeight = FontWeight.Bold)
                    }
                    FilledTonalButton(
                        onClick = onOpenGuidedDeviceSetup,
                        colors = snapVmTonalButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_mode_guided_setup_btn")
                    ) {
                        Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Guided Device Setup")
                    }
                    OutlinedButton(
                        onClick = onOpenVersionPicker,
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_mode_version_picker_btn")
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pick Wine / Proton")
                    }
                    OutlinedButton(
                        onClick = onOpenAiAdvisor,
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_mode_ai_advisor_btn")
                    ) {
                        Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("AI Spec Advisor")
                    }
                    if (!translatorInstalled || !wineInstalled) {
                        FilledTonalButton(
                            onClick = onOpenBinaries,
                            colors = snapVmTonalButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("wine_mode_open_binaries_btn")
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Download Wine & Box64")
                        }
                    }
                }

                // Quick Preset Launchers
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = { onCreateNew(WineEnvironmentType.SOFTWARE) },
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_preset_productivity_btn")
                    ) {
                        Text("+ Productivity")
                    }
                    OutlinedButton(
                        onClick = { onCreateNew(WineEnvironmentType.GAMING) },
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_preset_gaming_btn")
                    ) {
                        Text("+ PC Gaming (DXVK)")
                    }
                    OutlinedButton(
                        onClick = { onCreateNew(WineEnvironmentType.RETRO_CLASSIC) },
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_preset_retro_btn")
                    ) {
                        Text("+ Retro Classic")
                    }
                }
            }
        }

        if (wineContainers.isEmpty()) {
            item {
                com.ruralerides.snapvm.ui.components.GuidedQuickStartCard(
                    engine = com.ruralerides.snapvm.engine.SnapUxModeAndAutoDefaultsEngine.WorkspaceEngine.WINE,
                    onQuickStartClick = { autoProfile ->
                        val envType = when (autoProfile.hardwareTier) {
                            com.ruralerides.snapvm.engine.SnapUxModeAndAutoDefaultsEngine.HardwareTier.ULTRA ->
                                WineEnvironmentType.GAMING
                            else -> WineEnvironmentType.SOFTWARE
                        }
                        onCreateNew(envType)
                    }
                )
            }
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .snapVmCardChrome(tokens)
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DesktopWindows,
                        contentDescription = null,
                        tint = tokens.secondaryAccent,
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = "No Wine Containers Yet",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "Create a dedicated Android Bionic Vanilla Wine or Proton container to run Windows apps and games in the isolated Wine X11 viewer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                }
            }
        } else {
            items(wineContainers, key = { it.id }) { vm ->
                val isRunningThis = activeVmId == vm.id &&
                    (processState == QemuProcessState.RUNNING || processState == QemuProcessState.STARTING)
                val pinnedShortcuts by produceState<List<WineShortcutPin>>(
                    initialValue = emptyList(),
                    vm.id,
                    pinnedRefreshTick
                ) {
                    value = withContext(Dispatchers.IO) {
                        WineShortcutStore.loadPinnedShortcuts(context.filesDir, vm.id)
                    }
                }
                WineContainerCard(
                    vm = vm,
                    isRunning = isRunningThis,
                    isAdvancedMode = isAdvancedMode,
                    pinnedShortcuts = pinnedShortcuts,
                    managedAssets = managedAssets,
                    pinnedRefreshTick = pinnedRefreshTick,
                    onLaunch = { onLaunch(vm) },
                    onOpenViewer = { onOpenViewer(vm) },
                    onStop = onStop,
                    onConfigure = { onConfigure(vm) },
                    onOpenSoftware = { onOpenSoftware(vm) },
                    onOpenFiles = { onOpenFiles(vm) },
                    onOpenBackupClone = { onOpenBackupClone(vm) },
                    onOpenProfiles = { onOpenProfiles(vm) },
                    onOpenDxTools = { onOpenDxTools(vm) },
                    onOpenWineTools = { onOpenWineTools(vm) },
                    onOpenPowerInspector = { onOpenPowerInspector(vm) },
                    onOpenAppTiles = { onOpenAppTiles(vm) },
                    onPinHomeShortcut = { onPinHomeShortcut(vm) },
                    onLaunchPinnedApp = { cmd -> onLaunchPinnedApp(vm, cmd) },
                    onUnpinShortcut = { pinId -> onUnpinShortcut(vm, pinId) },
                    onDelete = { onDelete(vm) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WineContainerCard(
    vm: VirtualMachineEntity,
    isRunning: Boolean,
    isAdvancedMode: Boolean,
    pinnedShortcuts: List<WineShortcutPin>,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    pinnedRefreshTick: Int,
    onLaunch: () -> Unit,
    onOpenViewer: () -> Unit,
    onStop: () -> Unit,
    onConfigure: () -> Unit,
    onOpenSoftware: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenBackupClone: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenDxTools: () -> Unit,
    onOpenWineTools: () -> Unit,
    onOpenPowerInspector: () -> Unit,
    onOpenAppTiles: () -> Unit = {},
    onPinHomeShortcut: () -> Unit,
    onLaunchPinnedApp: (String) -> Unit,
    onUnpinShortcut: (String) -> Unit,
    onDelete: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(14.dp)
            .testTag("wine_container_card_${vm.id}"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    SnapEcosystemLogo(
                        kind = SnapEcosystemLogoKind.WINE,
                        size = 34.dp,
                        style = SnapLogoBadgeStyle.ROUNDED_BADGE,
                        contentDescription = "Wine Container Logo"
                    )
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (isRunning) Color(0xFF10B981) else MaterialTheme.colorScheme.secondary)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = vm.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val cardCtx = LocalContext.current
                    val assetPhaseKey = remember(managedAssets) {
                        listOf(
                            VmAssetId.WINE_VANILLA_BIONIC_ROOTFS,
                            VmAssetId.WINE_BOX64_MINIMAL_ROOTFS,
                            VmAssetId.PROTON_11_X86_64_ROOTFS,
                            VmAssetId.PROTON_11_ARM64EC_ROOTFS
                        ).map { managedAssets[it]?.phase }
                    }
                    val resolvedRuntimeInfo by produceState(
                        initialValue = Triple("Detecting...", false, false),
                        key1 = vm.id,
                        key2 = pinnedRefreshTick,
                        key3 = assetPhaseKey
                    ) {
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val cfg = WineContainerConfigStore.loadOrCreate(cardCtx, vm)
                            val resolved = Box64WineRootfsHelper.resolveRuntimeForContainer(cardCtx, cfg)
                            val pinnedSlot = cfg.resolvedPinnedRuntimeOption()
                            val displayVer = when {
                                resolved != null -> {
                                    val installedVer = Box64WineRootfsHelper.getInstalledVersionLabel(cardCtx, resolved.slot)
                                        ?: com.ruralerides.snapvm.engine.ProtonRuntimeAuditor.resolveTrueRuntimeDisplayLabel(resolved.rootfsDir)
                                    if (resolved.didFallback) {
                                        "Fallback: ${resolved.slot.label} ($installedVer)"
                                    } else {
                                        "${resolved.slot.label} • ${cfg.preferredRuntimeVersionLabel.ifBlank { installedVer }}"
                                    }
                                }
                                pinnedSlot != null -> "${pinnedSlot.label} (Not Installed)"
                                else -> "Runtime Not Installed"
                            }
                            Triple(displayVer, resolved != null && !resolved.didFallback, resolved?.didFallback == true)
                        }
                    }
                    val runtimeBadgeColor = when {
                        resolvedRuntimeInfo.second -> Color(0xFF10B981)
                        resolvedRuntimeInfo.third -> Color(0xFFF59E0B)
                        else -> Color(0xFFEF4444)
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = runtimeBadgeColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, runtimeBadgeColor.copy(alpha = 0.50f)),
                        modifier = Modifier
                            .padding(top = 2.dp, bottom = 2.dp)
                            .testTag("wine_container_runtime_badge_${vm.id}")
                    ) {
                        Text(
                            text = resolvedRuntimeInfo.first,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = runtimeBadgeColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "${vm.displayResolution.ifBlank { "1280x720" }} • ${vm.adrenoDriverMode.ifBlank { "Auto GPU" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("wine_delete_btn_${vm.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete ${vm.name}",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isRunning) {
                Button(
                    onClick = onOpenViewer,
                    colors = snapVmPrimaryButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_open_viewer_btn_${vm.id}")
                ) {
                    Icon(Icons.Default.DesktopWindows, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open Viewer")
                }
                Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = Color.White
                    ),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_stop_btn_${vm.id}")
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Stop")
                }
            } else {
                Button(
                    onClick = onLaunch,
                    colors = snapVmPrimaryButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_launch_btn_${vm.id}")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Launch Wine")
                }
            }

            FilledTonalButton(
                onClick = onConfigure,
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_configure_btn_${vm.id}")
            ) {
                Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Configure")
            }

            OutlinedButton(
                onClick = onOpenSoftware,
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_apps_btn_${vm.id}")
            ) {
                Icon(Icons.Default.Apps, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Windows Apps")
            }

            OutlinedButton(
                onClick = onOpenFiles,
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_files_btn_${vm.id}")
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Files")
            }

            OutlinedButton(
                onClick = onOpenBackupClone,
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_backup_btn_${vm.id}")
            ) {
                Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Backup / Clone")
            }

            OutlinedButton(
                onClick = onOpenProfiles,
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_profiles_btn_${vm.id}")
            ) {
                Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("App Profiles")
            }

            OutlinedButton(
                onClick = onOpenAppTiles,
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_app_tiles_btn_${vm.id}")
            ) {
                Icon(Icons.Default.Apps, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("App Tiles")
            }

            FilledTonalButton(
                onClick = onOpenWineTools,
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_tools_card_btn_${vm.id}")
            ) {
                Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(SnapVmUiCopy.wineToolsLabel(isAdvancedMode))
            }

            FilledTonalButton(
                onClick = onOpenDxTools,
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_dx_tools_btn_${vm.id}")
            ) {
                Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("DX & Fixes")
            }

            OutlinedButton(
                onClick = onOpenPowerInspector,
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_power_inspector_btn_${vm.id}")
            ) {
                Icon(Icons.Default.DeveloperBoard, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Power Inspector")
            }

            OutlinedButton(
                onClick = onPinHomeShortcut,
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_pin_home_btn_${vm.id}")
            ) {
                Icon(Icons.Default.PushPin, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Pin Home")
            }
        }

        if (pinnedShortcuts.isNotEmpty()) {
            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))
            Text(
                text = "PINNED LAUNCHER TILES (${pinnedShortcuts.size})",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.secondaryAccent
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pinnedShortcuts.forEach { pin ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = tokens.primaryAccent.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clickable { onLaunchPinnedApp(pin.guestCommand) }
                            .testTag("wine_card_pin_${vm.id}_${pin.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PushPin,
                                contentDescription = null,
                                tint = tokens.primaryAccent,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = pin.title,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = { onUnpinShortcut(pin.id) },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Unpin ${pin.title}",
                                    tint = tokens.textSecondary,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WineViewerEmptyState(
    onCreateWine: () -> Unit,
    onOpenBinaries: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070B14))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.DesktopWindows,
            contentDescription = null,
            tint = Color(0xFF34D399),
            modifier = Modifier.size(48.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Wine X11 Viewer",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Create a Bionic Vanilla Wine or Proton container to open its dedicated X11 desktop display here.",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF94A3B8)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onCreateWine,
                colors = snapVmPrimaryButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Create Wine Container")
            }
            OutlinedButton(
                onClick = onOpenBinaries,
                shape = tokens.buttonShape(),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Wine Binaries")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WineBinariesTab(
    nativeLibraryDir: String,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    selectedBionicRuntime: BionicWineRuntimeOption,
    onSelectBionicRuntime: (BionicWineRuntimeOption) -> Unit,
    onWipeAndReinstallRuntime: (BionicWineRuntimeOption) -> Unit = {},
    onDownloadAsset: (VmAssetId) -> Unit,
    onCancelAssetDownload: (VmAssetId) -> Unit,
    onDeleteAsset: (VmAssetId) -> Unit,
    onImportTranslatorBinary: (String) -> Unit,
    onImportLocalWineWcp: (BionicWineRuntimeOption) -> Unit,
    onOpenSoLinker: () -> Unit = {},
    onOpenGuidedDeviceSetup: () -> Unit = {},
    onOpenVersionPicker: () -> Unit = {},
    wineContainers: List<VirtualMachineEntity> = emptyList(),
    selectedWineVmId: Int? = null,
    onInstallDotNetMono: (VirtualMachineEntity) -> Unit = {},
    onInstallWineGecko: (VirtualMachineEntity) -> Unit = {},
    wineFileWiringReport: WineFileWiringAndCustomImport.WineFileWiringReport? = null,
    customImportStatus: String? = null,
    isCustomImportBusy: Boolean = false,
    onRefreshWineWiringAudit: () -> Unit = {},
    onAutoWireAllWineFiles: () -> Unit = {},
    onImportCustomWineUrl: (String, WineFileWiringAndCustomImport.CustomImportTarget) -> Unit = { _, _ -> },
    onPickLocalCustomWineFile: (WineFileWiringAndCustomImport.CustomImportTarget) -> Unit = {}
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current

    val box64State = managedAssets[VmAssetId.BOX64_ARM64_BINARY]
    val box86State = managedAssets[VmAssetId.BOX86_ARM32_WOW64_BINARY]
    val monoState = managedAssets[VmAssetId.WINE_MONO_PACKAGE]
    val geckoState = managedAssets[VmAssetId.WINE_GECKO_PACKAGE]
    val geckoX86State = managedAssets[VmAssetId.WINE_GECKO_X86_PACKAGE]
    val fexcoreDllState = managedAssets[VmAssetId.FEXCORE_ARM64EC_DLL_PACK]
    val gstreamerState = managedAssets[VmAssetId.GSTREAMER_CODECS_AMD64]
    val dxvkState = managedAssets[VmAssetId.DXVK_VULKAN_D3D_PACK]
    val vkd3dState = managedAssets[VmAssetId.VKD3D_PROTON_DX12]
    val dxvkGplAsyncState = managedAssets[VmAssetId.DXVK_GPLASYNC_PACK]
    val dxvkSarekState = managedAssets[VmAssetId.DXVK_SAREK_PACK]
    val dxvkLegacyState = managedAssets[VmAssetId.DXVK_LEGACY_1103_PACK]
    val dxvkNvapiState = managedAssets[VmAssetId.DXVK_NVAPI_PACK]
    val d7vkState = managedAssets[VmAssetId.D7VK_PACK]
    val d8vkDdrawState = managedAssets[VmAssetId.D8VK_CNC_DDRAW_PACK]
    val faudioOpenalState = managedAssets[VmAssetId.FAUDIO_OPENAL_PACK]
    val turnipVkState = managedAssets[VmAssetId.TURNIP_MESA_VK_PACK]
    val turnipA8xxState = managedAssets[VmAssetId.TURNIP_A8XX_ADRENO_PACK]
    val zinkMesaGlState = managedAssets[VmAssetId.ZINK_MESA_GL_PACK]
    val coreFontsState = managedAssets[VmAssetId.WINE_CORE_FONTS_PACK]
    val vanillaWineState = managedAssets[VmAssetId.WINE_VANILLA_BIONIC_ROOTFS]
    val wineState = managedAssets[VmAssetId.WINE_BOX64_MINIMAL_ROOTFS]
    val proton11X64State = managedAssets[VmAssetId.PROTON_11_X86_64_ROOTFS]
    val proton11Arm64EcState = managedAssets[VmAssetId.PROTON_11_ARM64EC_ROOTFS]
    val sysrootState = managedAssets[VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64]

    val bundledUserspaceFile = remember(nativeLibraryDir) {
        ExternalEngineBinaryLocator.resolveBundledUserspaceX86Translator(nativeLibraryDir)
    }
    val box64Audit = remember(nativeLibraryDir, box64State?.phase, box64State?.downloadedBytes) {
        val (p1, ok1) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeLibraryDir, context.filesDir, "libbox64.so")
        val target = if (ok1) p1 else {
            val (p2, ok2) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeLibraryDir, context.filesDir, "libwowbox64.so")
            if (ok2) p2 else p1
        }
        val insp = if (target.exists()) ExternalEngineBinaryLocator.inspectArm64Executable(target) else null
        Triple(target, insp?.isRunnableOnAndroid == true, insp?.diagnosticReason)
    }
    val box64File = box64Audit.first
    val box64Ok = box64Audit.second
    val box64Diag = box64Audit.third

    val fexAudit = remember(nativeLibraryDir, managedAssets[VmAssetId.FEX_EMU_ARM64_BINARY]?.phase) {
        val (p1, ok1) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeLibraryDir, context.filesDir, "libFEXInterpreter.so")
        val target = if (ok1) p1 else {
            val (p2, ok2) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(nativeLibraryDir, context.filesDir, "libfex_emu.so")
            if (ok2) p2 else p1
        }
        val insp = if (target.exists()) ExternalEngineBinaryLocator.inspectArm64Executable(target) else null
        Triple(target, insp?.isRunnableOnAndroid == true, insp?.diagnosticReason)
    }
    val fexFile = fexAudit.first
    val fexOk = fexAudit.second
    val fexDiag = fexAudit.third

    val phaseSignature = remember(
        nativeLibraryDir,
        vanillaWineState?.phase, wineState?.phase, proton11X64State?.phase, proton11Arm64EcState?.phase,
        sysrootState?.phase, box86State?.phase, monoState?.phase, geckoState?.phase, gstreamerState?.phase,
        dxvkState?.phase, vkd3dState?.phase, dxvkGplAsyncState?.phase, dxvkLegacyState?.phase,
        dxvkNvapiState?.phase, d8vkDdrawState?.phase, faudioOpenalState?.phase, turnipVkState?.phase,
        zinkMesaGlState?.phase, geckoX86State?.phase, fexcoreDllState?.phase, dxvkSarekState?.phase,
        d7vkState?.phase, turnipA8xxState?.phase, coreFontsState?.phase, box64Ok, fexOk
    ) {
        listOf(
            nativeLibraryDir,
            vanillaWineState?.phase, wineState?.phase, proton11X64State?.phase, proton11Arm64EcState?.phase,
            sysrootState?.phase, box86State?.phase, monoState?.phase, geckoState?.phase, gstreamerState?.phase,
            dxvkState?.phase, vkd3dState?.phase, dxvkGplAsyncState?.phase, dxvkLegacyState?.phase,
            dxvkNvapiState?.phase, d8vkDdrawState?.phase, faudioOpenalState?.phase, turnipVkState?.phase,
            zinkMesaGlState?.phase, geckoX86State?.phase, fexcoreDllState?.phase, dxvkSarekState?.phase,
            d7vkState?.phase, turnipA8xxState?.phase, coreFontsState?.phase, box64Ok, fexOk
        ).hashCode()
    }

    val box86File = remember(context) {
        File(context.filesDir, "engines/libbox86.so")
    }

    val diskScan by produceState(
        initialValue = WineBinariesDiskScanState(),
        key1 = phaseSignature,
        key2 = context
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val filesDir = context.filesDir
            fun hasMatchingFile(subDir: String, predicate: (File) -> Boolean): Boolean {
                val dir = File(filesDir, subDir)
                return dir.isDirectory && dir.walkTopDown().any { it.isFile && predicate(it) }
            }
            val b86 = listOf(File(filesDir, "engines/libbox86.so"), File(filesDir, "bin/libbox86.so"))
                .firstOrNull { it.exists() && it.length() > 0L } != null
            WineBinariesDiskScanState(
                vanillaWineReady = Box64WineRootfsHelper.isRuntimeInstalled(filesDir, BionicWineRuntimeOption.VANILLA_WINE),
                protonReady = Box64WineRootfsHelper.isRuntimeInstalled(filesDir, BionicWineRuntimeOption.PROTON_9_0),
                proton11X64Ready = Box64WineRootfsHelper.isRuntimeInstalled(filesDir, BionicWineRuntimeOption.PROTON_11_X64),
                proton11Arm64EcReady = Box64WineRootfsHelper.isRuntimeInstalled(filesDir, BionicWineRuntimeOption.PROTON_11_ARM64EC),
                sysrootReady = WinlatorSysrootProvisioner.isBionicArm64SysrootInstalled(filesDir),
                box86Ok = b86,
                monoInstalled = com.ruralerides.snapvm.engine.WineMonoGeckoProvisioner.isMonoInstalled(filesDir),
                geckoInstalled = com.ruralerides.snapvm.engine.WineMonoGeckoProvisioner.isGeckoInstalled(filesDir),
                gstreamerInstalled = WinlatorSysrootProvisioner.areWineCodecsAndDriversInstalled(File(filesDir, "bionic_arm64_sysroot")),
                dxvkInstalled = hasMatchingFile("wine_dxvk") { it.name.equals("d3d11.dll", true) || it.name.equals("d3d9.dll", true) },
                vkd3dInstalled = hasMatchingFile("wine_vkd3d") { it.name.equals("d3d12.dll", true) || it.name.equals("d3d12core.dll", true) },
                dxvkGplAsyncInstalled = hasMatchingFile("wine_dxvk_gplasync") { it.name.equals("d3d11.dll", true) || it.name.equals("d3d9.dll", true) },
                dxvkLegacyInstalled = hasMatchingFile("wine_dxvk_legacy") { it.name.equals("d3d11.dll", true) || it.name.equals("d3d9.dll", true) },
                dxvkNvapiInstalled = hasMatchingFile("wine_dxvk_nvapi") { it.name.equals("nvapi64.dll", true) || it.name.equals("nvapi.dll", true) },
                d8vkDdrawInstalled = hasMatchingFile("wine_d8vk_ddraw") { it.name.equals("ddraw.dll", true) },
                faudioOpenalInstalled = hasMatchingFile("wine_faudio_openal") { it.name.endsWith(".dll", true) },
                turnipVkInstalled = hasMatchingFile("wine_turnip_vk") { it.name.endsWith(".so", true) || it.name.endsWith(".json", true) },
                zinkMesaGlInstalled = hasMatchingFile("wine_zink_mesa") { it.length() > 1024L },
                geckoX86Installed = File(filesDir, "wine_rootfs/share/wine/gecko").let { dir ->
                    dir.isDirectory && dir.listFiles()?.any { it.name.contains("x86", true) && !it.name.contains("x86_64", true) && it.length() > 1024L } == true
                },
                fexcoreDllInstalled = hasMatchingFile("wine_fexcore_dlls") { it.name.endsWith(".dll", true) || it.name.endsWith(".so", true) },
                dxvkSarekInstalled = hasMatchingFile("wine_dxvk_sarek") { it.name.endsWith(".dll", true) },
                d7vkInstalled = hasMatchingFile("wine_d7vk") { it.name.endsWith(".dll", true) },
                turnipA8xxInstalled = hasMatchingFile("wine_turnip_a8xx") { it.name.endsWith(".so", true) },
                coreFontsInstalled = hasMatchingFile("wine_core_fonts") { it.name.endsWith(".ttf", true) || it.name.endsWith(".otf", true) },
                wineBinaryInventory = scanWineOnlyBinaryInventory(filesDir, nativeLibraryDir)
            )
        }
    }

    val vanillaWineReady = diskScan.vanillaWineReady
    val protonReady = diskScan.protonReady
    val proton11X64Ready = diskScan.proton11X64Ready
    val proton11Arm64EcReady = diskScan.proton11Arm64EcReady
    val wineReady = vanillaWineReady || protonReady || proton11X64Ready || proton11Arm64EcReady
    val sysrootReady = diskScan.sysrootReady
    val box86Ok = diskScan.box86Ok
    val monoInstalled = monoState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.monoInstalled
    val geckoInstalled = geckoState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.geckoInstalled
    val gstreamerInstalled = gstreamerState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.gstreamerInstalled
    val dxvkInstalled = dxvkState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.dxvkInstalled
    val vkd3dInstalled = vkd3dState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.vkd3dInstalled
    val dxvkGplAsyncInstalled = dxvkGplAsyncState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.dxvkGplAsyncInstalled
    val dxvkLegacyInstalled = dxvkLegacyState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.dxvkLegacyInstalled
    val dxvkNvapiInstalled = dxvkNvapiState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.dxvkNvapiInstalled
    val d8vkDdrawInstalled = d8vkDdrawState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.d8vkDdrawInstalled
    val faudioOpenalInstalled = faudioOpenalState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.faudioOpenalInstalled
    val turnipVkInstalled = turnipVkState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.turnipVkInstalled
    val zinkMesaGlInstalled = zinkMesaGlState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.zinkMesaGlInstalled
    val geckoX86Installed = geckoX86State?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.geckoX86Installed
    val fexcoreDllInstalled = fexcoreDllState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.fexcoreDllInstalled
    val dxvkSarekInstalled = dxvkSarekState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.dxvkSarekInstalled
    val d7vkInstalled = d7vkState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.d7vkInstalled
    val turnipA8xxInstalled = turnipA8xxState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.turnipA8xxInstalled
    val coreFontsInstalled = coreFontsState?.phase == AssetDownloadPhase.VERIFIED_READY || diskScan.coreFontsInstalled
    val wineBinaryInventory = diskScan.wineBinaryInventory

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("wine_binaries_tab"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Wine Binaries & Translators",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = tokens.textPrimary
        )
        Text(
            text = "Wine runs directly in Android Bionic userspace over embedded X11 :0 (no full VM or VNC). SnapVM Studio wires Bionic Vanilla Wine, Proton x86_64, Proton ARM64EC, Box64/FEXCore, Android Bionic ARM64 .so libraries, Turnip/Zink Vulkan packs, and DirectX DLLs live.",
            style = MaterialTheme.typography.bodySmall,
            color = tokens.textSecondary
        )

        // Live Wine File Wiring Inspector (8-subsystem real-disk audit + 1-tap Auto-Wire All)
        WineFileWiringInspectorCard(
            report = wineFileWiringReport,
            onRefreshAudit = onRefreshWineWiringAudit,
            onAutoWireAll = onAutoWireAllWineFiles,
            onDownloadAsset = onDownloadAsset
        )

        // Direct HTTPS URL Paste & Local .wcp / .so File Importer
        CustomWcpAndSoImportCard(
            isBusy = isCustomImportBusy,
            statusMessage = customImportStatus,
            onImportUrl = onImportCustomWineUrl,
            onPickLocalFile = onPickLocalCustomWineFile
        )

        // Bionic .so Dependency Scanner & Termux / GitHub Library Linker
        Surface(
            shape = tokens.cardShape(),
            color = tokens.surfaceColor,
            border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wine_bin_so_linker_card")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Extension,
                    contentDescription = null,
                    tint = tokens.primaryAccent,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Bionic .so Library Linker & Termux Repo",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "Scan missing ARM64 .so dependencies, pull live Termux / GitHub libraries, and auto-heal symlinks.",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                }
                FilledTonalButton(
                    onClick = onOpenSoLinker,
                    shape = tokens.buttonShape(),
                    colors = snapVmTonalButtonColors(tokens),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("open_wine_so_linker_button")
                ) {
                    Text("Open Linker", maxLines = 1, softWrap = false)
                }
            }
        }

        // 0. Active Userspace x86_64 Translator Status (Bundled W^X or Installed Bionic Box64/FEX)
        val activeTranslatorReady = bundledUserspaceFile != null || box64Ok || fexOk
        Surface(
            shape = tokens.cardShape(),
            color = tokens.surfaceColor,
            border = BorderStroke(
                1.dp,
                if (activeTranslatorReady) Color(0xFF10B981).copy(alpha = 0.55f) else tokens.borderColor
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wine_bin_bundled_userspace")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (activeTranslatorReady) Icons.Default.CheckCircle else Icons.Default.Memory,
                    contentDescription = null,
                    tint = if (activeTranslatorReady) Color(0xFF10B981) else Color(0xFFF59E0B),
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (bundledUserspaceFile != null) {
                            "Bundled Userspace x86_64 Translator (W^X Safe)"
                        } else if (box64Ok) {
                            "Active Userspace x86_64 Translator (Bionic Box64)"
                        } else if (fexOk) {
                            "Active Userspace x86_64 Translator (Bionic FEX-Emu)"
                        } else {
                            "Userspace x86_64 Translator (Not Installed)"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    val isBox64BundledInNativeDir = box64Ok && nativeLibraryDir.isNotBlank() &&
                        box64File.absolutePath.startsWith(nativeLibraryDir)
                    val box64Mb = box64File.length().toDouble() / (1024.0 * 1024.0)
                    Text(
                        text = when {
                            isBox64BundledInNativeDir ->
                                "Verified bundled Box64 (%.1f MB) in nativeLibraryDir".format(java.util.Locale.US, box64Mb)
                            bundledUserspaceFile != null ->
                                "Verified 16 KB-aligned Android Bionic ELF (${bundledUserspaceFile.name}, ${bundledUserspaceFile.length() / 1024} KB)"
                            box64Ok ->
                                "Running downloaded Android Bionic Box64 from app files (${box64File.name}, %.1f MB)".format(java.util.Locale.US, box64Mb)
                            fexOk ->
                                "Running downloaded Android Bionic FEX-Emu from app files (${fexFile.name}, ${fexFile.length() / 1024} KB)"
                            else ->
                                "No translator detected yet — download or import Android Bionic Box64/FEX below"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                }
            }
        }

        val activeRuntimeReady = when (selectedBionicRuntime) {
            BionicWineRuntimeOption.VANILLA_WINE -> vanillaWineReady
            BionicWineRuntimeOption.PROTON_9_0 -> protonReady
            BionicWineRuntimeOption.PROTON_11_X64 -> proton11X64Ready
            BionicWineRuntimeOption.PROTON_11_ARM64EC -> proton11Arm64EcReady
        }

        // Active Bionic Wine Runtime Selector (All 4 Slots + Guided Setup + Live Version Picker)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmCardChrome(tokens)
                .padding(14.dp)
                .testTag("wine_runtime_selector_card"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Active Bionic Wine / Proton Runtime",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Text(
                text = "Switch side-by-side between Vanilla Wine 11, Proton 11 x86_64, and Proton 11 ARM64EC, or pick any live upstream version.",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BionicWineRuntimeOption.visibleUserOptions.forEach { option ->
                    val optionInstalled = when (option) {
                        BionicWineRuntimeOption.VANILLA_WINE -> vanillaWineReady
                        BionicWineRuntimeOption.PROTON_9_0 -> protonReady
                        BionicWineRuntimeOption.PROTON_11_X64 -> proton11X64Ready
                        BionicWineRuntimeOption.PROTON_11_ARM64EC -> proton11Arm64EcReady
                    }
                    val installedVer = remember(option, optionInstalled) {
                        Box64WineRootfsHelper.getInstalledVersionLabel(context, option)
                    }
                    val mismatchWarn = remember(option, optionInstalled, installedVer) {
                        if (optionInstalled) VmAssetDownloadManager.detectSlotVersionMismatch(option, installedVer) else null
                    }
                    val isSelected = selectedBionicRuntime == option
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectBionicRuntime(option) },
                        label = {
                            val shortTitle = when (option) {
                                BionicWineRuntimeOption.VANILLA_WINE -> "Vanilla Wine"
                                BionicWineRuntimeOption.PROTON_9_0 -> "Proton 10 / 9.0"
                                BionicWineRuntimeOption.PROTON_11_X64 -> "Proton 11 x64"
                                BionicWineRuntimeOption.PROTON_11_ARM64EC -> "Proton 11 ARM64EC"
                            }
                            val statusSuffix = when {
                                mismatchWarn != null -> " (Mismatch: ${installedVer?.take(14).orEmpty()})"
                                optionInstalled && !installedVer.isNullOrBlank() -> " (${installedVer.take(18)})"
                                optionInstalled -> " (Installed)"
                                else -> " (Not Installed)"
                            }
                            Text(
                                text = "$shortTitle$statusSuffix",
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        leadingIcon = if (isSelected || optionInstalled) {
                            {
                                Icon(
                                    imageVector = when {
                                        mismatchWarn != null -> Icons.Default.ErrorOutline
                                        optionInstalled -> Icons.Default.CheckCircle
                                        else -> Icons.Default.Build
                                    },
                                    contentDescription = if (mismatchWarn != null) "Version mismatch" else null,
                                    tint = if (mismatchWarn != null) Color(0xFFF59E0B) else Color.Unspecified,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else {
                            null
                        },
                        colors = snapVmFilterChipColors(tokens),
                        border = snapVmFilterChipBorder(tokens, isSelected),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_runtime_chip_${option.id.lowercase()}")
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onOpenVersionPicker,
                    shape = tokens.buttonShape(),
                    colors = snapVmTonalButtonColors(tokens),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_bin_open_version_picker_btn")
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Pick Specific Version (Live GitHub)")
                }
                OutlinedButton(
                    onClick = onOpenGuidedDeviceSetup,
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_bin_open_guided_setup_btn")
                ) {
                    Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Guided Device Setup")
                }
                if (activeRuntimeReady) {
                    OutlinedButton(
                        onClick = { onWipeAndReinstallRuntime(selectedBionicRuntime) },
                        shape = tokens.buttonShape(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444)),
                        border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.5f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wipe_reinstall_runtime_btn")
                    ) {
                        Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Wipe & Reinstall Runtime")
                    }
                }
            }
        }

        val activeRuntimeAssetId = when (selectedBionicRuntime) {
            BionicWineRuntimeOption.VANILLA_WINE -> VmAssetId.WINE_VANILLA_BIONIC_ROOTFS
            BionicWineRuntimeOption.PROTON_9_0 -> VmAssetId.WINE_BOX64_MINIMAL_ROOTFS
            BionicWineRuntimeOption.PROTON_11_X64 -> VmAssetId.PROTON_11_X86_64_ROOTFS
            BionicWineRuntimeOption.PROTON_11_ARM64EC -> VmAssetId.PROTON_11_ARM64EC_ROOTFS
        }
        val requiredMissingCount = listOfNotNull(
            activeRuntimeAssetId.takeIf { !activeRuntimeReady },
            VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64.takeIf { !sysrootReady },
            VmAssetId.FEXCORE_ARM64EC_DLL_PACK.takeIf {
                selectedBionicRuntime == BionicWineRuntimeOption.PROTON_11_ARM64EC && !fexcoreDllInstalled
            }
        ).size
        val recommendedMissingAssets = listOfNotNull(
            VmAssetId.DXVK_VULKAN_D3D_PACK.takeIf { !dxvkInstalled },
            VmAssetId.DXVK_SAREK_PACK.takeIf { !dxvkSarekInstalled },
            VmAssetId.TURNIP_MESA_VK_PACK.takeIf { !turnipVkInstalled },
            VmAssetId.TURNIP_A8XX_ADRENO_PACK.takeIf { !turnipA8xxInstalled },
            VmAssetId.WINE_MONO_PACKAGE.takeIf { !monoInstalled },
            VmAssetId.WINE_GECKO_PACKAGE.takeIf { !geckoInstalled },
            VmAssetId.WINE_GECKO_X86_PACKAGE.takeIf { !geckoX86Installed },
            VmAssetId.WINE_CORE_FONTS_PACK.takeIf { !coreFontsInstalled }
        )

        // TIER 1: REQUIRED DOWNLOADS
        WineBinariesTierHeader(
            tierBadge = "REQUIRED",
            title = "Required Downloads",
            subtitle = "Core Android Bionic Wine/Proton runtime, Bionic ARM64 sysroot & FEXCore DLLs needed to boot Windows apps.",
            badgeColor = Color(0xFFEF4444),
            actionLabel = if (requiredMissingCount > 0) "Download All Required ($requiredMissingCount)" else null,
            onActionClick = if (requiredMissingCount > 0) {
                {
                    if (!activeRuntimeReady) onDownloadAsset(activeRuntimeAssetId)
                    if (!sysrootReady) onDownloadAsset(VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64)
                    if (selectedBionicRuntime == BionicWineRuntimeOption.PROTON_11_ARM64EC && !fexcoreDllInstalled) {
                        onDownloadAsset(VmAssetId.FEXCORE_ARM64EC_DLL_PACK)
                    }
                }
            } else {
                null
            },
            testTag = "wine_binaries_tier_required"
        )

        // 1A. Full Android Bionic Vanilla Wine 11 (x86_64 .wcp) — without Steam/Gamescope winex11 patches
        WineAssetDownloadCard(
            title = "Full Android Bionic Vanilla Wine 11 (x86_64 .wcp)",
            subtitle = if (vanillaWineReady) {
                "Verified Android Bionic Vanilla Wine 11 x86_64 runtime installed (non-Proton winex11)"
            } else {
                "Full Android Bionic Vanilla Wine 11 (.wcp) without Steam/Gamescope patches — download or import a local .wcp / .tar.xz / .tar.zst archive"
            },
            state = vanillaWineState,
            isInstalledOverride = vanillaWineReady,
            testTagPrefix = "wine_setup_vanilla",
            onDownload = { onDownloadAsset(VmAssetId.WINE_VANILLA_BIONIC_ROOTFS) },
            onCancel = { onCancelAssetDownload(VmAssetId.WINE_VANILLA_BIONIC_ROOTFS) },
            onDelete = { onDeleteAsset(VmAssetId.WINE_VANILLA_BIONIC_ROOTFS) },
            onImportFile = { onImportLocalWineWcp(BionicWineRuntimeOption.VANILLA_WINE) },
            importButtonLabel = "Import Local Full Wine .wcp"
        )

        // 1B. Android Bionic Proton 11 (x86_64) Dedicated Side-by-Side Slot
        WineAssetDownloadCard(
            title = "Android Bionic Proton 11 (x86_64 Latest)",
            subtitle = if (proton11X64Ready) {
                "Verified Proton 11 x86_64 slot installed side-by-side"
            } else {
                "Dedicated Proton 11 x86_64 runtime slot auto-resolved live from GameNative/proton-wine"
            },
            state = proton11X64State,
            isInstalledOverride = proton11X64Ready,
            testTagPrefix = "wine_setup_proton11_x64",
            onDownload = { onDownloadAsset(VmAssetId.PROTON_11_X86_64_ROOTFS) },
            onCancel = { onCancelAssetDownload(VmAssetId.PROTON_11_X86_64_ROOTFS) },
            onDelete = { onDeleteAsset(VmAssetId.PROTON_11_X86_64_ROOTFS) },
            onImportFile = { onImportLocalWineWcp(BionicWineRuntimeOption.PROTON_11_X64) },
            importButtonLabel = "Import Proton 11 x64 .wcp"
        )

        // 1D. Android Bionic Proton 11 ARM64EC (Native FEXCore) Dedicated Slot
        WineAssetDownloadCard(
            title = "Android Bionic Proton 11 ARM64EC (Native FEXCore)",
            subtitle = if (proton11Arm64EcReady) {
                "Verified Proton 11 ARM64EC native FEXCore runtime installed side-by-side"
            } else {
                "Native ARM64EC Proton 11 .wcp running native ARM64 Wine + FEXCore for top speed & battery life"
            },
            state = proton11Arm64EcState,
            isInstalledOverride = proton11Arm64EcReady,
            testTagPrefix = "wine_setup_proton11_arm64ec",
            onDownload = { onDownloadAsset(VmAssetId.PROTON_11_ARM64EC_ROOTFS) },
            onCancel = { onCancelAssetDownload(VmAssetId.PROTON_11_ARM64EC_ROOTFS) },
            onDelete = { onDeleteAsset(VmAssetId.PROTON_11_ARM64EC_ROOTFS) },
            onImportFile = { onImportLocalWineWcp(BionicWineRuntimeOption.PROTON_11_ARM64EC) },
            importButtonLabel = "Import Proton 11 ARM64EC .wcp"
        )

        // 2. Android Bionic ARM64 Sysroot (Required)
        WineAssetDownloadCard(
            title = "Android Bionic ARM64 Sysroot",
            subtitle = if (sysrootReady) {
                "Verified native Termux aarch64 .deb libraries (libx11, freetype, fontconfig, libpng, zlib) ready for Bionic Box64 wrapping"
            } else {
                "Required native Termux aarch64 libraries (libx11, freetype, fontconfig, libpng, zlib, etc.) for Bionic Box64 wrapping"
            },
            state = sysrootState,
            isInstalledOverride = sysrootReady,
            testTagPrefix = "wine_setup_sysroot",
            onDownload = { onDownloadAsset(VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64) },
            onCancel = { onCancelAssetDownload(VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64) },
            onDelete = { onDeleteAsset(VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64) }
        )

        // 21. FEXCore ARM64EC / WoW64 PE DLL & .so Pack
        WineAssetDownloadCard(
            title = "FEXCore ARM64EC / WoW64 DLL Pack (libarm64ecfex.dll)",
            subtitle = if (fexcoreDllInstalled) {
                "Verified FEXCore ARM64EC / WoW64 DLLs & .so installed in wine_fexcore_dlls — auto-wired into system32"
            } else {
                "Required FEXCore translation DLLs & libraries for Proton 11 ARM64EC native ARM64 speed"
            },
            state = fexcoreDllState,
            isInstalledOverride = fexcoreDllInstalled,
            testTagPrefix = "wine_setup_fexcore_dlls",
            onDownload = { onDownloadAsset(VmAssetId.FEXCORE_ARM64EC_DLL_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.FEXCORE_ARM64EC_DLL_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.FEXCORE_ARM64EC_DLL_PACK) }
        )

        val activeTargetContainer = wineContainers.firstOrNull { it.id == selectedWineVmId } ?: wineContainers.firstOrNull()

        // TIER 2: RECOMMENDED DOWNLOADS
        WineBinariesTierHeader(
            tierBadge = "RECOMMENDED",
            title = "Recommended Downloads",
            subtitle = "DXVK DirectX Vulkan translation, Turnip Adreno ICDs, .NET Mono, 64/32-bit Gecko & Core Windows Fonts.",
            badgeColor = Color(0xFF10B981),
            actionLabel = if (recommendedMissingAssets.isNotEmpty()) {
                "Download Recommended (${recommendedMissingAssets.size})"
            } else null,
            onActionClick = if (recommendedMissingAssets.isNotEmpty()) {
                {
                    recommendedMissingAssets.forEach { assetId ->
                        if (managedAssets[assetId]?.phase != AssetDownloadPhase.DOWNLOADING) {
                            onDownloadAsset(assetId)
                        }
                    }
                }
            } else null,
            testTag = "wine_binaries_tier_recommended"
        )

        // 9. DXVK 2.5.3 DirectX 8/9/10/11 to Vulkan Drivers
        WineAssetDownloadCard(
            title = "DXVK 2.5.3 DirectX 8/9/10/11 to Vulkan Drivers",
            subtitle = if (dxvkInstalled) {
                "Verified DXVK 2.5.3 DLLs (d3d8, d3d9, d3d10core, d3d11, dxgi) installed into Wine prefixes"
            } else {
                "Official doitsujin DXVK DirectX 8–11 to Vulkan graphics drivers for Windows games & 3D apps"
            },
            state = dxvkState,
            isInstalledOverride = dxvkInstalled,
            testTagPrefix = "wine_setup_dxvk",
            onDownload = { onDownloadAsset(VmAssetId.DXVK_VULKAN_D3D_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.DXVK_VULKAN_D3D_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.DXVK_VULKAN_D3D_PACK) }
        )

        // 18. DXVK-Sarek Async (Vulkan 1.1+ Adreno 6xx/Mali/Older GPUs)
        WineAssetDownloadCard(
            title = "DXVK-Sarek Async (Vulkan 1.1+ DirectX 8–11)",
            subtitle = if (dxvkSarekInstalled) {
                "Verified DXVK-Sarek DLLs installed in wine_dxvk_sarek — auto-wired on launch"
            } else {
                "Vulkan 1.1-friendly async DXVK build for Adreno 6xx, older Mali & budget GPUs"
            },
            state = dxvkSarekState,
            isInstalledOverride = dxvkSarekInstalled,
            testTagPrefix = "wine_setup_dxvk_sarek",
            onDownload = { onDownloadAsset(VmAssetId.DXVK_SAREK_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.DXVK_SAREK_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.DXVK_SAREK_PACK) }
        )

        // 16. Mesa Freedreno Turnip Vulkan ICD Pack
        WineAssetDownloadCard(
            title = "Mesa Freedreno Turnip Vulkan ICD Pack (Adreno)",
            subtitle = if (turnipVkInstalled) {
                "Verified Mesa Turnip Vulkan driver pack extracted in wine_turnip_vk"
            } else {
                "Open-source Mesa Turnip Vulkan 1.3 driver pack for Qualcomm Snapdragon Adreno GPUs"
            },
            state = turnipVkState,
            isInstalledOverride = turnipVkInstalled,
            testTagPrefix = "wine_setup_turnip_vk",
            onDownload = { onDownloadAsset(VmAssetId.TURNIP_MESA_VK_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.TURNIP_MESA_VK_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.TURNIP_MESA_VK_PACK) }
        )

        // 20. Turnip Adreno A8xx / A7xx Driver Pack (.so)
        WineAssetDownloadCard(
            title = "Turnip Adreno A8xx / A7xx Driver Pack (8 Elite / 8 Gen 3)",
            subtitle = if (turnipA8xxInstalled) {
                "Verified Turnip A8xx/A7xx Vulkan driver .so & Freedreno ICD JSON wired in wine_turnip_a8xx"
            } else {
                "Latest AdrenoTools & Banners-Turnip Vulkan 1.3 .so drivers for Snapdragon 8 Elite (A8xx) & A7xx"
            },
            state = turnipA8xxState,
            isInstalledOverride = turnipA8xxInstalled,
            testTagPrefix = "wine_setup_turnip_a8xx",
            onDownload = { onDownloadAsset(VmAssetId.TURNIP_A8XX_ADRENO_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.TURNIP_A8XX_ADRENO_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.TURNIP_A8XX_ADRENO_PACK) }
        )

        // 6. Wine Mono 11.3 (.NET Framework)
        WineAssetDownloadCard(
            title = "Wine Mono 11.3 (.NET Framework Runtime)",
            subtitle = if (monoInstalled) {
                "Verified Wine Mono .NET package installed in wine_rootfs/share/wine/mono"
            } else {
                "Recommended for .NET Framework 2.0–4.8, C# apps, and Windows game launchers"
            },
            state = monoState,
            isInstalledOverride = monoInstalled,
            testTagPrefix = "wine_setup_mono",
            onDownload = { onDownloadAsset(VmAssetId.WINE_MONO_PACKAGE) },
            onCancel = { onCancelAssetDownload(VmAssetId.WINE_MONO_PACKAGE) },
            onDelete = { onDeleteAsset(VmAssetId.WINE_MONO_PACKAGE) },
            onOpenInContainer = if (activeTargetContainer != null) {
                { onInstallDotNetMono(activeTargetContainer) }
            } else null,
            openButtonLabel = "Open / Install in Wine"
        )

        // 7. Wine Gecko 2.47.4 (MSHTML Web Engine)
        WineAssetDownloadCard(
            title = "Wine Gecko 2.47.4 (HTML / Web Engine)",
            subtitle = if (geckoInstalled) {
                "Verified Wine Gecko package installed in wine_rootfs/share/wine/gecko"
            } else {
                "Recommended for HTML rendering, Internet Explorer controls, and web login dialogs"
            },
            state = geckoState,
            isInstalledOverride = geckoInstalled,
            testTagPrefix = "wine_setup_gecko",
            onDownload = { onDownloadAsset(VmAssetId.WINE_GECKO_PACKAGE) },
            onCancel = { onCancelAssetDownload(VmAssetId.WINE_GECKO_PACKAGE) },
            onDelete = { onDeleteAsset(VmAssetId.WINE_GECKO_PACKAGE) },
            onOpenInContainer = if (activeTargetContainer != null) {
                { onInstallWineGecko(activeTargetContainer) }
            } else null,
            openButtonLabel = "Open / Install in Wine"
        )

        // 22. Wine Gecko 32-bit (x86) HTML Engine MSI
        WineAssetDownloadCard(
            title = "Wine Gecko 32-bit (x86) Web Engine MSI",
            subtitle = if (geckoX86Installed) {
                "Verified 32-bit Wine Gecko MSI wired into share/wine/gecko for WoW64 installers & launchers"
            } else {
                "Official WineHQ 32-bit x86 Gecko MSI — fixes blank embedded browser pages in 32-bit Windows apps"
            },
            state = geckoX86State,
            isInstalledOverride = geckoX86Installed,
            testTagPrefix = "wine_setup_gecko_x86",
            onDownload = { onDownloadAsset(VmAssetId.WINE_GECKO_X86_PACKAGE) },
            onCancel = { onCancelAssetDownload(VmAssetId.WINE_GECKO_X86_PACKAGE) },
            onDelete = { onDeleteAsset(VmAssetId.WINE_GECKO_X86_PACKAGE) }
        )

        // 23. Core Windows Fonts Pack (Liberation / Carlito / Caladea)
        WineAssetDownloadCard(
            title = "Core Windows Fonts Pack (Arial / Times / Calibri Metrics)",
            subtitle = if (coreFontsInstalled) {
                "Verified Core Fonts installed in wine_core_fonts — auto-wired into drive_c/windows/Fonts & Fontconfig"
            } else {
                "Metric-compatible open-source Windows fonts preventing missing glyphs & clipped UI text"
            },
            state = coreFontsState,
            isInstalledOverride = coreFontsInstalled,
            testTagPrefix = "wine_setup_core_fonts",
            onDownload = { onDownloadAsset(VmAssetId.WINE_CORE_FONTS_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.WINE_CORE_FONTS_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.WINE_CORE_FONTS_PACK) }
        )

        // TIER 3: OPTIONAL DOWNLOADS
        WineBinariesTierHeader(
            tierBadge = "OPTIONAL",
            title = "Optional Downloads & Specialized Wrappers",
            subtitle = "Standalone Box64/FEX/Box86 translators, DirectX 12/7/Draw wrappers, OpenAL 3D audio, Mesa Zink OpenGL & GStreamer.",
            badgeColor = tokens.primaryAccent,
            actionLabel = null,
            onActionClick = null,
            testTag = "wine_binaries_tier_optional"
        )

        // 3. Optional Box64 ARM64 Direct Download + Import
        WineTranslatorDownloadCard(
            title = "Optional Box64 ARM64 Translator (libbox64.so)",
            subtitle = when {
                box64Ok -> "Active in AUTO mode: High-speed Dynarec translator (${box64File.name}, ${box64File.length() / 1024} KB) automatically preferred for maximum performance."
                box64File.exists() && !box64Diag.isNullOrBlank() -> "Incompatible file (${box64File.length() / 1024} KB): $box64Diag. AUTO uses Bundled Userspace Translator."
                else -> "Optional advanced dynarec — download or import a local Android Bionic box64 binary"
            },
            state = box64State,
            isVerifiedInstalled = box64Ok,
            canDelete = File(context.filesDir, "engines/libbox64.so").exists() ||
                File(context.filesDir, "engines/libwowbox64.so").exists() ||
                File(context.filesDir, "bin/libbox64.so").exists(),
            testTagPrefix = "wine_bin_box64",
            onDownload = { onDownloadAsset(VmAssetId.BOX64_ARM64_BINARY) },
            onCancel = { onCancelAssetDownload(VmAssetId.BOX64_ARM64_BINARY) },
            onDelete = { onDeleteAsset(VmAssetId.BOX64_ARM64_BINARY) },
            onImportFile = { onImportTranslatorBinary(VirtualizationEngineType.BOX64_FEX) }
        )

        // 4. Optional FEX-Emu / FEXCore ARM64 Package (One-Tap Download + Local Import)
        val fexPackReady = fexOk || fexcoreDllInstalled
        WineTranslatorDownloadCard(
            title = "Optional FEX-Emu / FEXCore ARM64 Pack (libFEXInterpreter.so / FEXCore DLLs)",
            subtitle = when {
                fexOk && fexcoreDllInstalled -> "Installed: ${fexFile.name} (${fexFile.length() / 1024} KB) + FEXCore ARM64EC/WoW64 DLLs"
                fexOk -> "Verified runnable Android Bionic ELF at ${fexFile.name} (${fexFile.length() / 1024} KB)"
                fexcoreDllInstalled -> "FEXCore ARM64EC/WoW64 DLLs installed and ready in filesDir/wine_fexcore_dlls/"
                fexFile.exists() && !fexDiag.isNullOrBlank() -> "Incompatible file (${fexFile.length() / 1024} KB): $fexDiag. Tap Remove to clean up."
                else -> "Download FEXCore ARM64EC/WoW64 pack directly or import a local Android Bionic FEXInterpreter ELF"
            },
            state = managedAssets[VmAssetId.FEX_EMU_ARM64_BINARY],
            isVerifiedInstalled = fexPackReady,
            canDelete = File(context.filesDir, "engines/libFEXInterpreter.so").exists() ||
                File(context.filesDir, "engines/libfex_emu.so").exists() ||
                fexcoreDllInstalled,
            testTagPrefix = "wine_bin_fex",
            onDownload = { onDownloadAsset(VmAssetId.FEX_EMU_ARM64_BINARY) },
            onCancel = { onCancelAssetDownload(VmAssetId.FEX_EMU_ARM64_BINARY) },
            onDelete = { onDeleteAsset(VmAssetId.FEX_EMU_ARM64_BINARY) },
            onImportFile = { onImportTranslatorBinary(VirtualizationEngineType.FEX_WINE_DXVK) }
        )

        // 5. Optional Box86 ARM32 Translator (One-Tap Download + Local Import)
        WineTranslatorDownloadCard(
            title = "Optional Box86 ARM32 Translator (libbox86.so)",
            subtitle = when {
                box86Ok -> "Verified runnable Box86 translator installed (${box86File.name}, ${box86File.length() / 1024} KB)."
                else -> "32-bit Windows apps run automatically via Proton WoW64 + Box64. Download or import Box86 ARM32 only if needed."
            },
            state = box86State,
            isVerifiedInstalled = box86Ok,
            canDelete = File(context.filesDir, "engines/libbox86.so").exists() ||
                File(context.filesDir, "bin/libbox86.so").exists(),
            testTagPrefix = "wine_bin_box86",
            onDownload = { onDownloadAsset(VmAssetId.BOX86_ARM32_WOW64_BINARY) },
            onCancel = { onCancelAssetDownload(VmAssetId.BOX86_ARM32_WOW64_BINARY) },
            onDelete = { onDeleteAsset(VmAssetId.BOX86_ARM32_WOW64_BINARY) },
            onImportFile = { onImportTranslatorBinary(VirtualizationEngineType.BOX64_FEX) }
        )

        // 8. GStreamer, Mesa GL/EGL & Audio Codecs Pack
        WineAssetDownloadCard(
            title = "GStreamer, Mesa GL/EGL & Audio Codecs Pack",
            subtitle = if (gstreamerInstalled) {
                "Verified Debian amd64 GStreamer 1.0, OpenAL, MP3/Opus/FLAC, Mesa GLX/EGL/GBM & WIC drivers installed"
            } else {
                "Live Debian amd64 GStreamer, OpenAL, Mesa OpenGL/EGL/GBM, and DirectShow multimedia drivers"
            },
            state = gstreamerState,
            isInstalledOverride = gstreamerInstalled,
            testTagPrefix = "wine_setup_gstreamer",
            onDownload = { onDownloadAsset(VmAssetId.GSTREAMER_CODECS_AMD64) },
            onCancel = { onCancelAssetDownload(VmAssetId.GSTREAMER_CODECS_AMD64) },
            onDelete = { onDeleteAsset(VmAssetId.GSTREAMER_CODECS_AMD64) }
        )

        // 10. VKD3D-Proton & WineHQ DirectX 12
        WineAssetDownloadCard(
            title = "VKD3D-Proton & WineHQ DirectX 12 to Vulkan",
            subtitle = if (vkd3dInstalled) {
                "Verified VKD3D DirectX 12->Vulkan drivers (libvkd3d1 / libvkd3d-shader1) installed"
            } else {
                "DirectX 12 to Vulkan translation drivers for modern Windows 10/11 titles"
            },
            state = vkd3dState,
            isInstalledOverride = vkd3dInstalled,
            testTagPrefix = "wine_setup_vkd3d",
            onDownload = { onDownloadAsset(VmAssetId.VKD3D_PROTON_DX12) },
            onCancel = { onCancelAssetDownload(VmAssetId.VKD3D_PROTON_DX12) },
            onDelete = { onDeleteAsset(VmAssetId.VKD3D_PROTON_DX12) }
        )

        // 11. DXVK-GPLAsync 2.5.3 (Zero-Stutter Async DirectX 8–11)
        WineAssetDownloadCard(
            title = "DXVK-GPLAsync 2.5.3 (Zero-Stutter Async D3D8–11)",
            subtitle = if (dxvkGplAsyncInstalled) {
                "Verified DXVK-GPLAsync DLLs installed in wine_dxvk_gplasync — deploy via DX & Fixes sheet"
            } else {
                "Async pipeline-compiling DXVK fork eliminating shader compile stutter on Vulkan 1.3"
            },
            state = dxvkGplAsyncState,
            isInstalledOverride = dxvkGplAsyncInstalled,
            testTagPrefix = "wine_setup_dxvk_gplasync",
            onDownload = { onDownloadAsset(VmAssetId.DXVK_GPLASYNC_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.DXVK_GPLASYNC_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.DXVK_GPLASYNC_PACK) }
        )

        // 12. DXVK 1.10.3 Legacy (Vulkan 1.1 / Adreno 6xx & Mali)
        WineAssetDownloadCard(
            title = "DXVK 1.10.3 Legacy (Vulkan 1.1 / Adreno 6xx & Mali)",
            subtitle = if (dxvkLegacyInstalled) {
                "Verified DXVK 1.10.3 Legacy DLLs installed in wine_dxvk_legacy"
            } else {
                "Vulkan 1.1-compatible DXVK build for older Snapdragon 6xx/7xx & Mali GPUs"
            },
            state = dxvkLegacyState,
            isInstalledOverride = dxvkLegacyInstalled,
            testTagPrefix = "wine_setup_dxvk_legacy",
            onDownload = { onDownloadAsset(VmAssetId.DXVK_LEGACY_1103_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.DXVK_LEGACY_1103_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.DXVK_LEGACY_1103_PACK) }
        )

        // 13. DXVK-NVAPI 0.8.0 (NVAPI / GPU Spoofing DLLs)
        WineAssetDownloadCard(
            title = "DXVK-NVAPI 0.8.0 (nvapi64.dll / nvapi.dll)",
            subtitle = if (dxvkNvapiInstalled) {
                "Verified DXVK-NVAPI DLLs installed in wine_dxvk_nvapi"
            } else {
                "Enables NVAPI GPU capability detection for AAA DirectX 11/12 games"
            },
            state = dxvkNvapiState,
            isInstalledOverride = dxvkNvapiInstalled,
            testTagPrefix = "wine_setup_dxvk_nvapi",
            onDownload = { onDownloadAsset(VmAssetId.DXVK_NVAPI_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.DXVK_NVAPI_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.DXVK_NVAPI_PACK) }
        )

        // 14. CNC-DDraw Classic DirectDraw 1–7 Wrapper
        WineAssetDownloadCard(
            title = "CNC-DDraw Classic DirectDraw Wrapper (ddraw.dll)",
            subtitle = if (d8vkDdrawInstalled) {
                "Verified CNC-DDraw ddraw.dll installed in wine_d8vk_ddraw"
            } else {
                "Fixes black screens & palette bugs in classic 1995–2004 DirectDraw 2D Windows titles"
            },
            state = d8vkDdrawState,
            isInstalledOverride = d8vkDdrawInstalled,
            testTagPrefix = "wine_setup_cnc_ddraw",
            onDownload = { onDownloadAsset(VmAssetId.D8VK_CNC_DDRAW_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.D8VK_CNC_DDRAW_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.D8VK_CNC_DDRAW_PACK) }
        )

        // 15. OpenAL Soft 1.24.2 3D Spatial Audio Pack
        WineAssetDownloadCard(
            title = "OpenAL Soft 1.24.2 3D Audio DLL Pack (OpenAL32.dll)",
            subtitle = if (faudioOpenalInstalled) {
                "Verified OpenAL Soft x64/x32 DLLs installed in wine_faudio_openal"
            } else {
                "Fixes missing 3D positional audio in OpenGL, Unity & classic DirectX Windows games"
            },
            state = faudioOpenalState,
            isInstalledOverride = faudioOpenalInstalled,
            testTagPrefix = "wine_setup_openal_pack",
            onDownload = { onDownloadAsset(VmAssetId.FAUDIO_OPENAL_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.FAUDIO_OPENAL_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.FAUDIO_OPENAL_PACK) }
        )

        // 17. Mesa3D OpenGL / Zink & Software GL Pack
        WineAssetDownloadCard(
            title = "Mesa3D OpenGL / Zink Library Pack (opengl32.dll)",
            subtitle = if (zinkMesaGlInstalled) {
                "Verified Mesa3D OpenGL pack installed in wine_zink_mesa"
            } else {
                "Desktop OpenGL 4.6 Mesa3D library pack for Blender, Krita, CAD & OpenGL Windows apps"
            },
            state = zinkMesaGlState,
            isInstalledOverride = zinkMesaGlInstalled,
            testTagPrefix = "wine_setup_zink_gl",
            onDownload = { onDownloadAsset(VmAssetId.ZINK_MESA_GL_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.ZINK_MESA_GL_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.ZINK_MESA_GL_PACK) }
        )

        // 19. D7VK DirectDraw / Direct3D 7 to Vulkan Wrapper
        WineAssetDownloadCard(
            title = "D7VK DirectDraw / Direct3D 7 to Vulkan",
            subtitle = if (d7vkInstalled) {
                "Verified D7VK ddraw.dll / d3d7 Vulkan wrapper installed in wine_d7vk"
            } else {
                "Modern Vulkan acceleration for classic Direct3D 6/7 & DirectDraw Windows games"
            },
            state = d7vkState,
            isInstalledOverride = d7vkInstalled,
            testTagPrefix = "wine_setup_d7vk",
            onDownload = { onDownloadAsset(VmAssetId.D7VK_PACK) },
            onCancel = { onCancelAssetDownload(VmAssetId.D7VK_PACK) },
            onDelete = { onDeleteAsset(VmAssetId.D7VK_PACK) }
        )

        // 5. Wine-Only Installed Binaries Inventory (Zero QEMU binaries)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmCardChrome(tokens)
                .padding(14.dp)
                .testTag("wine_binaries_inventory_card"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Memory,
                    contentDescription = null,
                    tint = tokens.secondaryAccent,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Installed Wine & Translator Binaries (${wineBinaryInventory.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
            val auditScope = androidx.compose.runtime.rememberCoroutineScope()
            var wineAuditSummary by remember { mutableStateOf<String?>(null) }
            var wineAuditReport by remember {
                mutableStateOf<com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.WineWiringAuditReport?>(null)
            }
            var showAuditDetails by remember { mutableStateOf(false) }
            var auditingWine by remember { mutableStateOf(false) }
            OutlinedButton(
                enabled = !auditingWine,
                onClick = {
                    auditingWine = true
                    auditScope.launch {
                        val rep = withContext(Dispatchers.IO) {
                            val caps = com.ruralerides.snapvm.engine.VulkanCapabilityProber.probeHostCapabilities(context)
                            val isA8Or7 = caps.gpuFamily == com.ruralerides.snapvm.engine.VulkanCapabilityProber.GpuFamily.ADRENO_8XX ||
                                caps.gpuFamily == com.ruralerides.snapvm.engine.VulkanCapabilityProber.GpuFamily.ADRENO_7XX
                            val isA6 = caps.gpuFamily == com.ruralerides.snapvm.engine.VulkanCapabilityProber.GpuFamily.ADRENO_6XX
                            com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.auditAndRewirePrefix(
                                filesDir = context.filesDir,
                                prefixDir = null,
                                isAdreno8xxOr7xx = isA8Or7,
                                isAdreno6xx = isA6
                            )
                        }
                        wineAuditReport = rep
                        wineAuditSummary = "${rep.okCount} WIRED • ${rep.warnCount} FALLBACK • ${rep.missingCount} MISSING • ICD: ${rep.resolvedIcdLabel}" +
                            if (rep.removedStagingDirs.isNotEmpty()) " • Cleaned ${rep.removedStagingDirs.size} staging dir(s)" else ""
                        showAuditDetails = rep.missingCount > 0 || rep.warnCount > 0
                        auditingWine = false
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("wine_verify_rewire_btn")
            ) {
                Text(if (auditingWine) "Auditing & Scrubbing…" else "Verify & Re-Wire Binaries", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            wineAuditSummary?.let { msg ->
                Text(msg, style = MaterialTheme.typography.labelSmall, color = tokens.secondaryAccent)
            }
            wineAuditReport?.let { rep ->
                if (rep.missingEntries.isNotEmpty() || rep.fallbackEntries.isNotEmpty()) {
                    TextButton(
                        onClick = { showAuditDetails = !showAuditDetails },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = if (showAuditDetails) "Hide slot details" else "Show ${rep.missingCount + rep.warnCount} flagged slot(s)",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    if (showAuditDetails) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            rep.fallbackEntries.forEach { e ->
                                Text("• FALLBACK: ${e.component} — ${e.detail}", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFB74D))
                            }
                            rep.missingEntries.forEach { e ->
                                Text("• MISSING: ${e.component} — ${e.detail}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
            if (wineBinaryInventory.isEmpty()) {
                Text(
                    text = "No Wine translator or runtime binaries installed yet. Tap Direct Download above or Guided Device Setup to install Box64/FEXCore and Bionic Vanilla Wine or Proton.",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            } else {
                wineBinaryInventory.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(tokens.nestedPanelShape())
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                fontWeight = FontWeight.SemiBold,
                                color = tokens.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = item.location,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = item.sizeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF34D399)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WineBinariesTierHeader(
    tierBadge: String,
    title: String,
    subtitle: String,
    badgeColor: Color,
    actionLabel: String?,
    onActionClick: (() -> Unit)?,
    testTag: String
) {
    val tokens = LocalSnapVmThemeTokens.current
    Surface(
        shape = tokens.cardShape(),
        color = badgeColor.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeColor.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.65f))
                ) {
                    Text(
                        text = tierBadge,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )
            if (!actionLabel.isNullOrBlank() && onActionClick != null) {
                Button(
                    onClick = onActionClick,
                    colors = snapVmPrimaryButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("${testTag}_action_btn")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(actionLabel, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private data class WineInventoryEntry(
    val name: String,
    val location: String,
    val sizeLabel: String
)

private data class WineBinariesDiskScanState(
    val vanillaWineReady: Boolean = false,
    val protonReady: Boolean = false,
    val proton11X64Ready: Boolean = false,
    val proton11Arm64EcReady: Boolean = false,
    val sysrootReady: Boolean = false,
    val box86Ok: Boolean = false,
    val monoInstalled: Boolean = false,
    val geckoInstalled: Boolean = false,
    val gstreamerInstalled: Boolean = false,
    val dxvkInstalled: Boolean = false,
    val vkd3dInstalled: Boolean = false,
    val dxvkGplAsyncInstalled: Boolean = false,
    val dxvkLegacyInstalled: Boolean = false,
    val dxvkNvapiInstalled: Boolean = false,
    val d8vkDdrawInstalled: Boolean = false,
    val faudioOpenalInstalled: Boolean = false,
    val turnipVkInstalled: Boolean = false,
    val zinkMesaGlInstalled: Boolean = false,
    val geckoX86Installed: Boolean = false,
    val fexcoreDllInstalled: Boolean = false,
    val dxvkSarekInstalled: Boolean = false,
    val d7vkInstalled: Boolean = false,
    val turnipA8xxInstalled: Boolean = false,
    val coreFontsInstalled: Boolean = false,
    val wineBinaryInventory: List<WineInventoryEntry> = emptyList()
)

private fun scanWineOnlyBinaryInventory(filesDir: File, nativeLibraryDir: String): List<WineInventoryEntry> {
    val entries = mutableListOf<WineInventoryEntry>()
    val enginesDir = File(filesDir, "engines")
    enginesDir.listFiles()
        ?.filter { it.isFile && it.length() > 0L }
        ?.sortedBy { it.name }
        ?.forEach { f ->
            val lower = f.name.lowercase()
            if (lower.contains("box64") || lower.contains("fex") || lower.contains("wine") || lower.contains("turnip")) {
                entries += WineInventoryEntry(
                    name = f.name,
                    location = "filesDir/engines/",
                    sizeLabel = formatBinarySize(f.length())
                )
            }
        }
    if (nativeLibraryDir.isNotBlank()) {
        File(nativeLibraryDir).listFiles()
            ?.filter { it.isFile && it.length() > 0L }
            ?.sortedBy { it.name }
            ?.forEach { f ->
                val lower = f.name.lowercase()
                if ((lower.contains("box64") || lower.contains("fex") || lower.contains("wine") || lower.contains("turnip") || lower.contains("vulkan")) &&
                    !lower.contains("qemu")
                ) {
                    entries += WineInventoryEntry(
                        name = f.name,
                        location = "nativeLibraryDir/",
                        sizeLabel = formatBinarySize(f.length())
                    )
                }
            }
    }
    val wineRootfs = File(filesDir, "wine_rootfs")
    if (wineRootfs.isDirectory) {
        wineRootfs.walkTopDown().maxDepth(4)
            .onEnter { !com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.isStagingDirName(it.name) }
            .filter {
                it.isFile && (it.name == "wine" || it.name == "wine64") && it.length() > 4096L &&
                    !com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.isPathInsideStagingDir(it.absolutePath)
            }
            .forEach { wineBin ->
                entries += WineInventoryEntry(
                    name = "${wineBin.parentFile?.parentFile?.name ?: "wine_rootfs"}/bin/${wineBin.name}",
                    location = "filesDir/wine_rootfs/",
                    sizeLabel = formatBinarySize(wineBin.length())
                )
            }
    }
    val bionicSysrootDir = File(filesDir, "bionic_arm64_sysroot")
    val bionicLibDir = File(bionicSysrootDir, "usr/lib")
    if (bionicLibDir.isDirectory) {
        val libStats = com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.measureSysrootLibraryStorage(bionicLibDir)
        if (libStats.totalEntries > 0) {
            entries += WineInventoryEntry(
                name = "Bionic ARM64 X11/Font Sysroot (${libStats.totalEntries} libs)",
                location = "filesDir/bionic_arm64_sysroot/usr/lib/",
                sizeLabel = libStats.formattedSizeSummary()
            )
        }
        val fontsConf = File(bionicSysrootDir, "etc/fonts/fonts.conf")
        if (fontsConf.isFile && fontsConf.length() > 0L) {
            entries += WineInventoryEntry(
                name = "fonts.conf",
                location = "filesDir/bionic_arm64_sysroot/etc/fonts/",
                sizeLabel = formatBinarySize(fontsConf.length())
            )
        }
    }
    listOf(
        "wine_dxvk" to "DXVK 2.5.3",
        "wine_dxvk_sarek" to "DXVK-Sarek Async",
        "wine_dxvk_gplasync" to "DXVK-GPLAsync 2.5.3",
        "wine_dxvk_legacy" to "DXVK 1.10.3 Legacy",
        "wine_vkd3d" to "VKD3D-Proton DX12",
        "wine_dxvk_nvapi" to "DXVK-NVAPI",
        "wine_d7vk" to "D7VK DirectDraw/D3D7",
        "wine_d8vk_ddraw" to "CNC-DDraw",
        "wine_faudio_openal" to "OpenAL Soft",
        "wine_turnip_vk" to "Turnip Vulkan ICD",
        "wine_turnip_a8xx" to "Turnip A8xx/A7xx Adreno",
        "wine_zink_mesa" to "Mesa3D OpenGL",
        "wine_fexcore_dlls" to "FEXCore ARM64EC DLLs",
        "wine_core_fonts" to "Core Windows Fonts"
    ).forEach { (dirName, label) ->
        val dir = File(filesDir, dirName)
        if (dir.isDirectory) {
            val packFiles = dir.walkTopDown().filter { it.isFile && it.length() > 1024L }.toList()
            if (packFiles.isNotEmpty()) {
                entries += WineInventoryEntry(
                    name = "$label (${packFiles.size} files)",
                    location = "filesDir/$dirName/",
                    sizeLabel = formatBinarySize(packFiles.sumOf { it.length() })
                )
            }
        }
    }
    return entries
}

private fun formatBinarySize(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "${bytes / 1024L} KB"
        else -> "$bytes B"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WineTranslatorDownloadCard(
    title: String,
    subtitle: String,
    state: ManagedVmAssetState?,
    isVerifiedInstalled: Boolean,
    canDelete: Boolean,
    testTagPrefix: String,
    onDownload: (() -> Unit)?,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onImportFile: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val isDownloading = state?.phase == AssetDownloadPhase.DOWNLOADING || state?.phase == AssetDownloadPhase.VERIFYING_SHA256

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isVerifiedInstalled) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = if (isVerifiedInstalled) Color(0xFF10B981) else Color(0xFFF59E0B),
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            }
        }

        if (isDownloading) {
            val pct = state.progressFraction.coerceIn(0f, 1f)
            val isIndeterminate = state.totalBytes <= 0L && pct <= 0f
            if (isIndeterminate) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(
                    progress = { pct },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val progressText = state.statusMessage?.takeIf { it.isNotBlank() }
                    ?: if (state.phase == AssetDownloadPhase.VERIFYING_SHA256) {
                        "Extracting & verifying ARM64 ELF..."
                    } else {
                        "Downloading ${(pct * 100).toInt()}%..."
                    }
                Text(
                    text = progressText,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.primaryAccent,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.testTag("${testTagPrefix}_cancel_btn")
                ) {
                    Text("Cancel")
                }
            }
        } else {
            if (state?.phase == AssetDownloadPhase.ERROR && !state.errorMessage.isNullOrBlank()) {
                Text(
                    text = state.errorMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (onDownload != null) {
                    Button(
                        onClick = onDownload,
                        colors = if (isVerifiedInstalled) snapVmTonalButtonColors(tokens) else snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("${testTagPrefix}_download_btn")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isVerifiedInstalled) "Re-Download" else "Direct Download")
                    }
                }
                OutlinedButton(
                    onClick = onImportFile,
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("${testTagPrefix}_import_btn")
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Import File")
                }
                if (canDelete) {
                    OutlinedButton(
                        onClick = onDelete,
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("${testTagPrefix}_delete_btn")
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Remove $title",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Remove", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WineAssetDownloadCard(
    title: String,
    subtitle: String,
    state: ManagedVmAssetState?,
    isInstalledOverride: Boolean,
    testTagPrefix: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onImportFile: (() -> Unit)? = null,
    importButtonLabel: String = "Import Local .wcp",
    onOpenInContainer: (() -> Unit)? = null,
    openButtonLabel: String = "Open in Wine"
) {
    val tokens = LocalSnapVmThemeTokens.current
    val isDownloading = state?.phase == AssetDownloadPhase.DOWNLOADING || state?.phase == AssetDownloadPhase.VERIFYING_SHA256
    // Strict ground-truth readiness check: never show a green check unless verified ELF/loader exists on disk
    val isReady = isInstalledOverride

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isReady) Icons.Default.CheckCircle else Icons.Default.Download,
                contentDescription = null,
                tint = if (isReady) Color(0xFF10B981) else tokens.primaryAccent,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            }
        }

        if (isDownloading) {
            val pct = state.progressFraction.coerceIn(0f, 1f)
            val isIndeterminate = state.totalBytes <= 0L && pct <= 0f
            if (isIndeterminate) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(
                    progress = { pct },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val progressText = state.statusMessage?.takeIf { it.isNotBlank() }
                    ?: if (state.phase == AssetDownloadPhase.VERIFYING_SHA256) {
                        "Extracting & verifying ELF binaries..."
                    } else {
                        "Downloading ${(pct * 100).toInt()}%..."
                    }
                Text(
                    text = progressText,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.primaryAccent,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.testTag("${testTagPrefix}_cancel_btn")
                ) {
                    Text("Cancel")
                }
            }
        } else {
            if (state?.phase == AssetDownloadPhase.ERROR && !state.errorMessage.isNullOrBlank()) {
                Text(
                    text = state.errorMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (onOpenInContainer != null && isReady) {
                    Button(
                        onClick = onOpenInContainer,
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("${testTagPrefix}_open_btn")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(openButtonLabel)
                    }
                }
                Button(
                    onClick = onDownload,
                    colors = if (isReady) snapVmTonalButtonColors(tokens) else snapVmPrimaryButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("${testTagPrefix}_download_btn")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isReady) "Re-Download / Repair" else "Download Pack")
                }
                if (onImportFile != null) {
                    OutlinedButton(
                        onClick = onImportFile,
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("${testTagPrefix}_import_btn")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(importButtonLabel)
                    }
                }
                if (isReady) {
                    OutlinedButton(
                        onClick = onDelete,
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("${testTagPrefix}_delete_btn")
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Remove $title",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Remove", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WineSettingsTab(
    hostGpuProbe: HostGpuProbeResult,
    installedTurnipDrivers: List<InstalledTurnipDriver>,
    activeTurnipDriverId: String?,
    turnipTuDebugSysmem: Boolean,
    turnipAutoInstallBusy: Boolean,
    scalingMode: ResolutionScalingMode,
    cursorMode: CursorInputMode,
    pointerSpeedScale: Float,
    activeContainer: VirtualMachineEntity? = null,
    nativeLibraryDir: String = "",
    onCheckTurnipUpdates: () -> Unit,
    onImportCustomTurnip: () -> Unit,
    onSelectVulkanDriver: (String?) -> Unit,
    onDeleteVulkanDriver: (String) -> Unit,
    onSetTuDebugSysmem: (Boolean) -> Unit,
    onSetScalingMode: (ResolutionScalingMode) -> Unit,
    onSetCursorMode: (CursorInputMode) -> Unit,
    onSetPointerSpeedScale: (Float) -> Unit,
    onRepairPrefix: (VirtualMachineEntity) -> Unit = {},
    onFixBrowsers: (VirtualMachineEntity) -> Unit = {},
    onOpenBinaries: () -> Unit = {}
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("wine_settings_tab"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = null,
                tint = tokens.secondaryAccent,
                modifier = Modifier.size(22.dp)
            )
            Column {
                Text(
                    text = "Wine Studio Settings & GPU Drivers",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
                Text(
                    text = "Vulkan Turnip ICD, Wine X11 display scaling & touch input controls",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            }
        }

        // 1. Mesa Turnip & Zink GPU Drivers (Direct Wine Vulkan ICD Configuration)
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

        // 2. Wine X11 Display & Touch/Trackpad Input Controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmCardChrome(tokens)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Wine X11 Display & Pointer Controls",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Text(
                text = "Viewport Scaling Mode",
                style = MaterialTheme.typography.labelMedium,
                color = tokens.textSecondary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ResolutionScalingMode.entries.forEach { mode ->
                    FilterChip(
                        selected = scalingMode == mode,
                        onClick = { onSetScalingMode(mode) },
                        label = { Text(mode.label) },
                        colors = snapVmFilterChipColors(tokens),
                        border = snapVmFilterChipBorder(tokens, scalingMode == mode),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_settings_scale_${mode.name.lowercase()}")
                    )
                }
            }

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

            Text(
                text = "Touch & Mouse Input Mode",
                style = MaterialTheme.typography.labelMedium,
                color = tokens.textSecondary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CursorInputMode.entries.forEach { mode ->
                    FilterChip(
                        selected = cursorMode == mode,
                        onClick = { onSetCursorMode(mode) },
                        label = { Text(mode.label) },
                        colors = snapVmFilterChipColors(tokens),
                        border = snapVmFilterChipBorder(tokens, cursorMode == mode),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_settings_cursor_${mode.name.lowercase()}")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Trackpad Pointer Speed",
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.textSecondary
                )
                Text(
                    text = String.format(Locale.US, "%.1fx", pointerSpeedScale),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = tokens.primaryAccent
                )
            }
            Slider(
                value = pointerSpeedScale.coerceIn(0.4f, 3.0f),
                onValueChange = { onSetPointerSpeedScale(it) },
                valueRange = 0.4f..3.0f,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wine_settings_pointer_speed_slider")
            )
        }

        // 2b. Container Health & 7-Point Smoke Test
        activeContainer?.let { containerVm ->
            val prefixDir = remember(context, containerVm.id) {
                File(context.filesDir, "wine_prefix_vm_${containerVm.id}")
            }
            val cfg by produceState<WineContainerConfig?>(initialValue = null, key1 = containerVm.id) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { WineContainerConfigStore.loadOrCreate(context, containerVm) }.getOrNull()
                }
            }
            WineSmokeTestCard(
                vm = containerVm,
                prefixDir = prefixDir,
                config = cfg,
                nativeLibraryDir = nativeLibraryDir,
                onRepairPrefix = { onRepairPrefix(containerVm) },
                onFixBrowsers = { onFixBrowsers(containerVm) },
                onOpenBinaries = onOpenBinaries
            )
        }

        // 2c. Wine Prefix Studio, Save Vault Backup/Restore, Registry Reset & WINEDLLOVERRIDES Editor
        WinePrefixStudioAndDllToolsCard(activeContainer = activeContainer)

        // 2d. Simple/Advanced Mode, Windows XP-11 Era Chrome, Phase 7 Engine Suite & Permanent Signing About Card
        SnapVmAdvancedSettingsSuite(activeContainer = activeContainer)

        // 3. Wine & Userspace Stack Open-Source Licenses
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmCardChrome(tokens)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Build,
                    contentDescription = null,
                    tint = tokens.primaryAccent,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Wine Stack Open-Source Licenses",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
            }
            Text(
                text = "• Vanilla Wine 11 / 10 & Proton 11 / 10 (Valve, WineHQ & Android Bionic Winlator WCP builds) — GNU LGPL-2.1-or-later\n" +
                    "• Box64 x86_64→ARM64 Dynarec — MIT License (ptitSeb)\n" +
                    "• FEX-Emu / FEXCore ARM64EC — MIT License (FEX-Emu Contributors)\n" +
                    "• DXVK, DXVK-Sarek, D7VK & VKD3D-Proton — zlib/libpng & LGPL-2.1\n" +
                    "• Mesa 3D Turnip (A7xx/A8xx) / Zink Vulkan ICD — MIT License",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WinePrefixStudioAndDllToolsCard(
    activeContainer: VirtualMachineEntity?
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var dllEntries by remember {
        mutableStateOf(
            listOf(
                WineV2SharpnessAndStorageEngine.DllOverrideEntry("d3d11", WineV2SharpnessAndStorageEngine.DllOverrideMode.NATIVE_THEN_BUILTIN),
                WineV2SharpnessAndStorageEngine.DllOverrideEntry("dxgi", WineV2SharpnessAndStorageEngine.DllOverrideMode.NATIVE_THEN_BUILTIN),
                WineV2SharpnessAndStorageEngine.DllOverrideEntry("winegstreamer", WineV2SharpnessAndStorageEngine.DllOverrideMode.DISABLED)
            )
        )
    }
    var newDllName by remember { mutableStateOf("") }

    val winePrefixDirs by produceState<List<File>>(initialValue = emptyList(), key1 = context.filesDir) {
        value = withContext(Dispatchers.IO) {
            val topLevel = context.filesDir.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("wine_prefix_vm_") }
                .orEmpty()
            val nested = File(context.filesDir, "wine_prefixes").listFiles()
                ?.filter { it.isDirectory }
                .orEmpty()
            (topLevel + nested).distinctBy { it.absolutePath }.sortedBy { it.name }
        }
    }
    var selectedPrefix by remember(activeContainer, winePrefixDirs) {
        mutableStateOf(
            activeContainer?.let { vm -> winePrefixDirs.firstOrNull { it.name == "wine_prefix_vm_${vm.id}" } }
                ?: winePrefixDirs.firstOrNull()
        )
    }
    val installedPacks by produceState<Set<String>>(initialValue = emptySet(), key1 = selectedPrefix, key2 = statusMessage) {
        val prefix = selectedPrefix
        value = if (prefix == null) emptySet() else withContext(Dispatchers.IO) {
            SnapPrefixStudioEngine.inspectInstalledRuntimePacks(prefix)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(14.dp)
            .testTag("wine_prefix_studio_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Backup,
                contentDescription = null,
                tint = tokens.primaryAccent,
                modifier = Modifier.size(18.dp)
            )
            Column {
                Text(
                    text = "Wine Prefix Studio, Save Vault & DLL Overrides",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
                Text(
                    text = "Windows version target, runtime DLL packs, Save Vault backups & registry reset",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            }
        }

        if (winePrefixDirs.isEmpty()) {
            Text(
                text = "Create a Wine container to manage Windows version, DLL packs, Save Vault backups, or safe registry reset.",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                winePrefixDirs.forEach { dir ->
                    val selected = selectedPrefix?.absolutePath == dir.absolutePath
                    FilterChip(
                        selected = selected,
                        onClick = { selectedPrefix = dir },
                        label = { Text(dir.name) },
                        colors = snapVmFilterChipColors(tokens),
                        border = snapVmFilterChipBorder(tokens, selected),
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            selectedPrefix?.let { activePrefix ->
                Text(
                    text = "Windows Version Target",
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.textSecondary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SnapPrefixStudioEngine.WindowsVersionTarget.entries.forEach { ver ->
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val ok = SnapPrefixStudioEngine.updateWindowsVersionSafe(activePrefix, ver)
                                    statusMessage = if (ok) {
                                        "Switched '${activePrefix.name}' to ${ver.label}"
                                    } else {
                                        "Boot '${activePrefix.name}' once first so Wine generates user.reg safely."
                                    }
                                }
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("wine_ver_${ver.id}"),
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) { Text(ver.label) }
                    }
                }

                Text(
                    text = "Runtime & DLL Packs (${installedPacks.size}/${SnapPrefixStudioEngine.RUNTIME_DLL_CATALOG.size} staged)",
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.textSecondary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SnapPrefixStudioEngine.RUNTIME_DLL_CATALOG.forEach { pack ->
                        val installed = pack.id in installedPacks
                        FilterChip(
                            selected = installed,
                            onClick = {
                                scope.launch {
                                    val res = SnapPrefixStudioEngine.applyRuntimeDllPack(
                                        prefixDir = activePrefix,
                                        pack = pack,
                                        wineRoot = null
                                    )
                                    statusMessage = res.summary
                                }
                            },
                            label = { Text(if (installed) "${pack.title} ✓" else pack.title) },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, installed),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("runtime_pack_${pack.id}")
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val res = WineV2SharpnessAndStorageEngine.backupContainerSavesToSnapShared(
                                    filesDir = context.filesDir,
                                    prefixDir = activePrefix,
                                    containerSlug = activePrefix.name
                                )
                                statusMessage = res.summary
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("backup_wine_saves_btn")
                    ) { Text("Backup Saves") }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val res = SnapPrefixStudioEngine.restorePrefixSavesFromVault(
                                    filesDir = context.filesDir,
                                    prefixDir = activePrefix,
                                    containerSlug = activePrefix.name
                                )
                                statusMessage = res.summary
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_restore_saves_btn")
                    ) { Text("Restore Saves Vault") }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val res = SnapPrefixStudioEngine.resetRegistryAndSystem32KeepingUserData(activePrefix)
                                statusMessage = res.summary
                            }
                        },
                        border = BorderStroke(1.dp, Color(0xFFF59E0B)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_reset_registry_btn")
                    ) {
                        Text("Reset Registry & System32 (Keep Games)", color = Color(0xFFF59E0B))
                    }
                }
            }
        }

        HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

        Text(
            text = "WINEDLLOVERRIDES=${WineV2SharpnessAndStorageEngine.serializeDllOverrides(dllEntries)}",
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.primaryAccent
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newDllName,
                onValueChange = { newDllName = it },
                label = { Text("DLL name (e.g. d3d9)") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("dll_override_input")
            )
            Button(
                onClick = {
                    val clean = newDllName.trim()
                    if (clean.isNotEmpty()) {
                        dllEntries = dllEntries + WineV2SharpnessAndStorageEngine.DllOverrideEntry(
                            clean,
                            WineV2SharpnessAndStorageEngine.DllOverrideMode.NATIVE_THEN_BUILTIN
                        )
                        newDllName = ""
                    }
                },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("dll_override_add_btn")
            ) { Text("Add") }
        }

        statusMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.secondaryAccent
            )
        }
    }
}

