package com.ruralerides.snapvm.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import com.ruralerides.snapvm.engine.ConsoleTraceFilter
import com.ruralerides.snapvm.engine.HealthSeverity
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.TraceCategory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewQuilt
import com.ruralerides.snapvm.engine.SnapVmWindowDecorator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import com.ruralerides.snapvm.engine.SnappyVmFeaturePack
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import com.ruralerides.snapvm.R
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.Box64WineRootfsHelper
import com.ruralerides.snapvm.engine.HardwarePointerCaptureCallbacks
import com.ruralerides.snapvm.engine.PointerCaptureHostView
import com.ruralerides.snapvm.engine.SnapVmRuntimeHost
import com.ruralerides.snapvm.ui.components.PointerCaptureHintPill
import com.ruralerides.snapvm.ui.components.PointerCaptureOverlayLayer
import com.ruralerides.snapvm.engine.ConsoleLogLine
import com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator
import com.ruralerides.snapvm.engine.PerfHudDisplayMode
import com.ruralerides.snapvm.engine.ProtonRuntimeAuditor
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuProcessState
import com.ruralerides.snapvm.engine.WineAudioDriverOption
import com.ruralerides.snapvm.engine.SafeModeCrashPrompt
import com.ruralerides.snapvm.engine.SandboxContainerManager
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.DetectedMissingDll
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.WineAppProfileStore
import com.ruralerides.snapvm.engine.WineBuiltinExeCatalog
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineFileExtensionRegistry
import com.ruralerides.snapvm.engine.WineInstalledAppsScanner
import com.ruralerides.snapvm.engine.WineLivePerfMetrics
import com.ruralerides.snapvm.engine.WineShortcutPin
import com.ruralerides.snapvm.engine.WineShortcutStore
import com.ruralerides.snapvm.engine.WineToolsLauncher
import com.ruralerides.snapvm.engine.WineUserAccountManager
import com.ruralerides.snapvm.engine.WineWindowSummary
import com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner
import com.ruralerides.snapvm.engine.WinlatorXServer
import com.ruralerides.snapvm.engine.VulkanLoaderManager
import com.ruralerides.snapvm.engine.GamepadOverlayConfig
import com.ruralerides.snapvm.ui.SnapVmUiCopy
import com.ruralerides.snapvm.ui.components.EditableTouchGamepadOverlay
import com.ruralerides.snapvm.ui.components.WineAppProfilesSheet
import com.ruralerides.snapvm.ui.components.WineAudioQuickSwitcherSheet
import com.ruralerides.snapvm.ui.components.WineDxToolsAndFixesSheet
import com.ruralerides.snapvm.ui.components.WineLivePerformanceHudOverlay
import com.ruralerides.snapvm.ui.components.WinePrefixFileBrowserSheet
import com.ruralerides.snapvm.ui.components.WineSnapshotsAndCloneSheet
import com.ruralerides.snapvm.ui.components.WineTaskManagerSheet
import com.ruralerides.snapvm.ui.components.WineToolsPanelSheet
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import com.ruralerides.snapvm.viewmodel.CursorInputMode
import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dedicated Wine X11R6 Container Viewer — completely separate from the QEMU/AVF VNC Display Console.
 *
 * Connects directly to SnapVM Studio's embedded SnapVM X11R6 (:0) display server, Box64/FEX-Emu
 * translator, and Android Bionic Wine userspace prefix with zero QEMU, BIOS/UEFI, or VNC controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WineContainerViewerScreen(
    activeVm: VirtualMachineEntity,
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
    isImmersiveFullscreen: Boolean,
    scalingMode: ResolutionScalingMode,
    cursorMode: CursorInputMode,
    pointerSpeedScale: Float,
    onToggleFullscreen: () -> Unit,
    onCycleScalingMode: () -> Unit,
    onToggleCursorMode: () -> Unit,
    onLaunchWine: () -> Unit,
    onStopWine: () -> Unit,
    onSendPointer: (buttonMask: Int, x: Int, y: Int) -> Unit,
    onSendKey: (keysym: Int, down: Boolean) -> Unit,
    onSendKeyWithModifiers: (keysym: Int, ctrl: Boolean, alt: Boolean, shift: Boolean, superWin: Boolean) -> Unit,
    onTypeTextToWine: (String) -> Unit,
    onClearLogs: () -> Unit,
    onOpenSoftwareCatalog: () -> Unit,
    onOpenRequiredLibraries: () -> Unit,
    onEnterPipMode: () -> Unit,
    onLaunchWindowsApp: (String) -> Unit = {},
    onFocusWineWindow: (Int) -> Unit = {},
    onToggleMinimizeWineWindow: (Int) -> Unit = {},
    onToggleMaximizeWineWindow: (Int) -> Unit = {},
    onToggleAudioMute: () -> Unit = {},
    isLandscapeWidescreen: Boolean = false,
    onToggleOrientation: () -> Unit = {},
    onBackToContainers: () -> Unit = {},
    wineLivePerfMetrics: WineLivePerfMetrics = WineLivePerfMetrics(),
    telemetryCpuPercent: Float = 0f,
    telemetryRamRssMb: Int = 0,
    batteryTempC: Float = 0f,
    onCloseWineWindow: (Int) -> Unit = {},
    onRepairWineRegistry: () -> Unit = {},
    onRestartWineserver: () -> Unit = {},
    onCloneContainer: (String) -> Unit = {},
    onUpdateAudioSettings: (WineAudioDriverOption, Int, Int) -> Unit = { _, _, _ -> },
    onPinHomeShortcut: () -> Unit = {},
    isAdvancedMode: Boolean = false,
    onSnapWineWindowLeft: (Int) -> Unit = {},
    onSnapWineWindowRight: (Int) -> Unit = {},
    onTileWineWindows: () -> Unit = {},
    onCascadeWineWindows: () -> Unit = {},
    onMinimizeAllWineWindows: () -> Unit = {},
    onToggleAlwaysOnTopWindow: (Int) -> Unit = {},
    onPlayTestSound: (((Boolean, String) -> Unit)?) -> Unit = {},
    onRestartExplorer: () -> Unit = {},
    onForceKillHungApps: (((Boolean, String) -> Unit)?) -> Unit = {},
    onRunWineBackgroundCmd: (String) -> Unit = { onLaunchWindowsApp(it) },
    onInstallFirefoxAndOpenUrl: (String) -> Unit = {},
    safeModeCrashPrompt: SafeModeCrashPrompt? = null,
    onRelaunchSafeMode: (SafeModeCrashPrompt) -> Unit = {},
    onSaveSafeMode: (SafeModeCrashPrompt) -> Unit = {},
    onDismissSafeModePrompt: () -> Unit = {},
    detectedMissingDll: DetectedMissingDll? = null,
    onInstallMissingDllPackage: (VmSoftwarePackageId) -> Unit = {},
    onImportCustomDll: () -> Unit = {},
    onDismissMissingDll: () -> Unit = {},
    pendingDotNetMonoPrompt: Pair<Int, String>? = null,
    onInstallDotNetMono: () -> Unit = {},
    onLaunchIgnoringMonoPrompt: (String) -> Unit = {},
    onDismissDotNetMonoPrompt: () -> Unit = {},
    onRunBrowserFixAll: (() -> Unit)? = null,
    onInstallWebCodecs: (() -> Unit)? = null,
    onInstallRuntimePackage: (VmSoftwarePackageId) -> Unit = {},
    verifiedGpuTier: com.ruralerides.snapvm.engine.WineEngineFutureGuard.VerifiedGpuTier? = null,
    onSwitchToWineD3dOpenGl: (SafeModeCrashPrompt?) -> Unit = {},
    onApplyAndroid39BitMemoryFix: (SafeModeCrashPrompt?) -> Unit = {},
    onOpenSmartAssistantForCrash: (SafeModeCrashPrompt?) -> Unit = {},
    onOpenPowerInspector: () -> Unit = {},
    onCaptureScreenshotPng: (Bitmap?) -> Unit = {},
    onOpenAppTilesSheet: (() -> Unit)? = null,
    onOpenVoiceAiSheet: (() -> Unit)? = null,
    onOpenLanDropSheet: (() -> Unit)? = null,
    onSendMultiTouch: (List<com.ruralerides.snapvm.engine.WinlatorXServer.TouchPointerSample>) -> Unit = {}
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()
    var selectedEra by remember { mutableStateOf(SnapVmWindowDecorator.loadSelectedEra(context)) }
    DisposableEffect(context) {
        val prefs = context.getSharedPreferences("snapvm_era_theme_prefs", Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            selectedEra = SnapVmWindowDecorator.loadSelectedEra(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
    val fpsSamples = remember(activeVm.id) { mutableStateListOf<Float>() }
    LaunchedEffect(wineLivePerfMetrics.fps) {
        if (wineLivePerfMetrics.fps > 0f) {
            fpsSamples.add(wineLivePerfMetrics.fps)
            if (fpsSamples.size > 60) fpsSamples.removeAt(0)
        }
    }
    val framePacing = remember(fpsSamples.size) {
        SnappyVmFeaturePack.computeFramePacingSummary(fpsSamples)
    }

    var showLogsView by remember(activeVm.id) { mutableStateOf(false) }
    var autoSwitchedToDesktopThisSession by remember(activeVm.id) { mutableStateOf(false) }
    val isRunningForAutoSwitch = processState == QemuProcessState.RUNNING || processState == QemuProcessState.STARTING
    LaunchedEffect(wineMappedWindowCount, isRunningForAutoSwitch, activeVm.id) {
        if (!isRunningForAutoSwitch || wineMappedWindowCount == 0) {
            autoSwitchedToDesktopThisSession = false
        } else if (!autoSwitchedToDesktopThisSession) {
            autoSwitchedToDesktopThisSession = true
            showLogsView = false
        }
    }
    var showSoftKeyboardBar by remember { mutableStateOf(false) }
    var keyboardDraft by remember { mutableStateOf("") }
    var copiedNotice by remember { mutableStateOf(false) }
    var showWindowsAppsSheet by remember { mutableStateOf(false) }
    var showStartMenu by remember(activeVm.id) { mutableStateOf(false) }
    var showGamepadOverlay by remember { mutableStateOf(false) }
    var gamepadConfig by remember { mutableStateOf(GamepadOverlayConfig()) }
    var showTaskManagerSheet by remember { mutableStateOf(false) }
    var showFileBrowserSheet by remember { mutableStateOf(false) }
    var showSnapshotsSheet by remember { mutableStateOf(false) }
    var showAppProfilesSheet by remember { mutableStateOf(false) }
    var selectedProfileExeKey by remember { mutableStateOf<String?>(null) }
    var showAudioSwitcherSheet by remember { mutableStateOf(false) }
    var showDxToolsSheet by remember { mutableStateOf(false) }
    var showWineToolsSheet by remember { mutableStateOf(false) }
    var pendingWebAppInstallPrompt by remember { mutableStateOf<WineToolsLauncher.WebAppShortcut?>(null) }
    var pinnedRefreshTick by remember { mutableIntStateOf(0) }
    var appsRefreshTick by remember { mutableIntStateOf(0) }
    var configRefreshTick by remember { mutableIntStateOf(0) }
    var showMoreControlsMenu by remember { mutableStateOf(false) }
    var showFullscreenMoreMenu by remember { mutableStateOf(false) }
    var showFullscreenTaskbar by remember(activeVm.id) { mutableStateOf(true) }
    var fullscreenPillCollapsed by remember(activeVm.id) { mutableStateOf(false) }
    var capturePhysicalMouse by remember { mutableStateOf(true) }
    var isMouseCaptured by remember { mutableStateOf(false) }
    var wineCaptureHostRef by remember { mutableStateOf<PointerCaptureHostView?>(null) }
    BackHandler(enabled = isMouseCaptured || showStartMenu || showLogsView) {
        when {
            isMouseCaptured -> {
                wineCaptureHostRef?.captureController?.releaseCapture()
                isMouseCaptured = false
            }
            showStartMenu -> showStartMenu = false
            showLogsView -> showLogsView = false
        }
    }
    val activeSandboxSession by SandboxContainerManager.activeSandboxSession.collectAsState()
    val pendingExitSandbox by SandboxContainerManager.pendingExitSandbox.collectAsState()
    val isCurrentContainerSandboxed = activeSandboxSession?.sourceContainerId == activeVm.id
    var sandboxLaunchTargetCmd by remember(activeVm.id) { mutableStateOf<String?>(null) }
    var showActiveSandboxDialog by remember(activeVm.id) { mutableStateOf(false) }
    var sandboxClipboardDraft by remember(activeVm.id) { mutableStateOf(false) }
    var sandboxOfflineDraft by remember(activeVm.id) { mutableStateOf(false) }
    var sandboxCopyFolderDraft by remember(activeVm.id) { mutableStateOf(false) }
    var sandboxWorking by remember(activeVm.id) { mutableStateOf(false) }
    var sandboxFeedbackBanner by remember(activeVm.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(isRunningForAutoSwitch, showLogsView) {
        if (!isRunningForAutoSwitch || showLogsView) {
            showStartMenu = false
        }
    }
    LaunchedEffect(
        showStartMenu,
        showWindowsAppsSheet,
        showTaskManagerSheet,
        showFileBrowserSheet,
        showSnapshotsSheet,
        showAppProfilesSheet,
        showAudioSwitcherSheet,
        showDxToolsSheet,
        showWineToolsSheet
    ) {
        if (showStartMenu || showWindowsAppsSheet || showTaskManagerSheet ||
            showFileBrowserSheet || showSnapshotsSheet || showAppProfilesSheet ||
            showAudioSwitcherSheet || showDxToolsSheet || showWineToolsSheet
        ) {
            if (safeModeCrashPrompt != null) {
                onDismissSafeModePrompt()
            }
        }
    }

    val containerPrefixDir = remember(context, activeVm.id) {
        File(context.filesDir, "wine_prefix_vm_${activeVm.id}")
    }
    val pinnedShortcuts by produceState<List<WineShortcutPin>>(
        initialValue = emptyList(),
        activeVm.id,
        showStartMenu,
        pinnedRefreshTick
    ) {
        value = withContext(Dispatchers.IO) {
            WineShortcutStore.loadPinnedShortcuts(context.filesDir, activeVm.id)
        }
    }
    val downloadedInstallers by produceState<List<StartMenuDiscoveredApp>>(
        initialValue = emptyList(),
        activeVm.id,
        showStartMenu,
        appsRefreshTick,
        wineAppExitTick
    ) {
        if (showStartMenu) {
            value = withContext(Dispatchers.IO) {
                scanDownloadedWineInstallers(containerPrefixDir)
            }
        }
    }
    val discoveredStartMenuApps by produceState<List<StartMenuDiscoveredApp>>(
        initialValue = emptyList(),
        activeVm.id,
        showStartMenu,
        appsRefreshTick,
        wineAppExitTick
    ) {
        if (showStartMenu) {
            value = withContext(Dispatchers.IO) {
                WineInstalledAppsScanner.discoverInstalledApps(containerPrefixDir).map { app ->
                    StartMenuDiscoveredApp(
                        title = app.title,
                        guestCommand = app.guestCommand,
                        sourceLabel = app.sourceLabel
                    )
                }
            }
        }
    }

    val activeWineAccount by androidx.compose.runtime.produceState(
        initialValue = WineUserAccountManager.loadDefaultAccount(context),
        key1 = activeVm.id,
        key2 = configRefreshTick
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val cfg = runCatching { WineContainerConfigStore.loadOrCreate(context, activeVm) }.getOrNull()
            if (cfg != null) WineUserAccountManager.resolveAccount(cfg) else WineUserAccountManager.loadDefaultAccount(context)
        }
    }

    // Probe live Wine readiness using the exact same resolver as the launch pipeline
    val readiness by androidx.compose.runtime.produceState(
        initialValue = WineViewerReadiness(
            translatorReady = false,
            translatorLabel = "Probing...",
            wineRuntimeReady = false,
            wineRuntimeName = "Probing...",
            sysrootReady = false,
            sysrootDetail = "Probing...",
            audioReady = false,
            audioDetail = "Probing...",
            graphicsReady = false,
            graphicsDetail = "Probing...",
            desktopReady = false,
            desktopDetail = "Probing...",
            config = null
        ),
        activeVm.id,
        processState,
        nativeLibraryDir,
        configRefreshTick
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val wineCfg = runCatching { WineContainerConfigStore.loadOrCreate(context, activeVm) }.getOrNull()
            val resolvedTranslator = com.ruralerides.snapvm.engine.WineUserspaceTranslatorPipeline.resolveTranslator(
                nativeLibraryDir = nativeLibraryDir,
                filesDir = context.filesDir,
                preference = wineCfg?.translatorEngine ?: com.ruralerides.snapvm.engine.WineTranslatorOption.AUTO
            )
            val translatorReady = resolvedTranslator != null
            val translatorLabel = when (resolvedTranslator?.kind) {
                com.ruralerides.snapvm.engine.WineUserspaceTranslatorPipeline.TranslatorKind.BOX64 ->
                    "${resolvedTranslator.binary.name} (Android Bionic Box64)"
                com.ruralerides.snapvm.engine.WineUserspaceTranslatorPipeline.TranslatorKind.FEX_EMU ->
                    "${resolvedTranslator.binary.name} (Android Bionic FEX-Emu)"
                com.ruralerides.snapvm.engine.WineUserspaceTranslatorPipeline.TranslatorKind.BUNDLED_USERSPACE_X86_64 ->
                    "${resolvedTranslator.binary.name} (Bundled W^X Userspace)"
                null -> {
                    val downloadedBox64 = File(File(context.filesDir, "engines"), "libbox64.so")
                    if (downloadedBox64.exists()) {
                        val (_, probeReason) = com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.probeTranslatorExecutable(
                            binary = downloadedBox64,
                            nativeLibraryDir = nativeLibraryDir,
                            filesDir = context.filesDir
                        )
                        probeReason
                    } else {
                        "Not Installed"
                    }
                }
            }
            val wineRootfs = Box64WineRootfsHelper.findReadyWineRootfs(context)
            val bionicSysrootReady = WinlatorSysrootProvisioner.isBionicArm64SysrootInstalled(context.filesDir) &&
                Box64WineRootfsHelper.isGlibcSysrootReady(context.filesDir)
            val sysrootDetail = if (bionicSysrootReady) {
                "Installed (Android Bionic ARM64 X11 / Fontconfig / TLS)"
            } else {
                "Not Installed — install in Wine → Binaries before launching"
            }
            val detectedAudio = buildList {
                if (wineRootfs != null) {
                    if (File(wineRootfs, "lib/wine/x86_64-unix/winepulse.so").exists() ||
                        File(wineRootfs, "lib/wine/x86_64-windows/winepulse.drv").exists()
                    ) add("winepulse.drv")
                    if (File(wineRootfs, "lib/wine/x86_64-unix/winealsa.so").exists() ||
                        File(wineRootfs, "lib/wine/x86_64-windows/winealsa.drv").exists()
                    ) add("winealsa.drv")
                    if (File(wineRootfs, "lib/wine/x86_64-windows/msacm32.dll").exists()) add("msacm32.dll")
                }
            }
            val detectedGraphics = buildList {
                if (wineRootfs != null) {
                    if (File(wineRootfs, "lib/wine/x86_64-unix/winex11.so").exists() ||
                        File(wineRootfs, "lib/wine/x86_64-windows/winex11.drv").exists()
                    ) add("winex11.drv")
                    if (File(wineRootfs, "lib/wine/x86_64-windows/vulkan-1.dll").exists()) add("vulkan-1.dll")
                    if (File(wineRootfs, "lib/wine/x86_64-windows/d3d11.dll").exists()) add("d3d11.dll")
                }
            }
            val prefixDir = File(context.filesDir, "wine_prefix_vm_${activeVm.id}")
            val wallpaperFile = listOf(
                File(prefixDir, "drive_c/windows/snapvm_cyber_wallpaper.bmp"),
                File(context.filesDir, "wine_assets/snapvm_cyber_wallpaper.bmp")
            ).firstOrNull { it.exists() && it.length() > 54L }
            val systemRegExists = File(prefixDir, "system.reg").let { it.exists() && it.length() > 4096L }
            WineViewerReadiness(
                translatorReady = translatorReady,
                translatorLabel = translatorLabel,
                wineRuntimeReady = wineRootfs != null,
                wineRuntimeName = wineRootfs?.name ?: "Not Installed",
                sysrootReady = bionicSysrootReady,
                sysrootDetail = sysrootDetail,
                audioReady = detectedAudio.isNotEmpty(),
                audioDetail = if (detectedAudio.isNotEmpty()) {
                    "Verified on disk (${detectedAudio.joinToString(", ")})"
                } else {
                    "Waiting for Proton 11 / 10 runtime installation"
                },
                graphicsReady = detectedGraphics.contains("winex11.drv"),
                graphicsDetail = if (detectedGraphics.isNotEmpty()) {
                    "Verified on disk (${detectedGraphics.joinToString(", ")})"
                } else {
                    "Waiting for Proton 11 / 10 winex11.drv installation"
                },
                desktopReady = wallpaperFile != null || systemRegExists,
                desktopDetail = when {
                    wallpaperFile != null && systemRegExists -> "Prefix initialized + Branded Wallpaper BMP ready"
                    wallpaperFile != null -> "Branded Wallpaper BMP ready (prefix initializes on first boot)"
                    systemRegExists -> "Prefix initialized (explorer.exe virtual desktop ready)"
                    else -> "Initializes automatically on first container launch"
                },
                config = wineCfg
            )
        }
    }
    var hudDisplayMode by remember(activeVm.id) {
        mutableStateOf(
            if (readiness.config?.showFpsOverlay == true) PerfHudDisplayMode.COMPACT else PerfHudDisplayMode.OFF
        )
    }
    val wineOnlyLogs = remember(consoleLogs) { filterWineOnlyLogs(consoleLogs) }

    val (defaultW, defaultH) = remember(activeVm.displayResolution, readiness.config?.screenSize) {
        val targetRes = readiness.config?.screenSize?.takeIf { it.isNotBlank() }
            ?: activeVm.displayResolution.ifBlank { "1280x720" }
        QemuCommandBuilder.parseResolution(targetRes)
    }
    val frameWidth = wineX11Frame?.width ?: defaultW
    val frameHeight = wineX11Frame?.height ?: defaultH

    var cursorX by remember(activeVm.id) { mutableFloatStateOf(frameWidth / 2f) }
    var cursorY by remember(activeVm.id) { mutableFloatStateOf(frameHeight / 2f) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val isRunning = processState == QemuProcessState.RUNNING || processState == QemuProcessState.STARTING
    val statusDotColor = when {
        wineX11Frame != null && isRunning -> Color(0xFF10B981)
        processState == QemuProcessState.ERROR -> MaterialTheme.colorScheme.error
        isRunning -> Color(0xFF38BDF8)
        else -> Color(0xFFF59E0B)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070B14))
            .testTag("wine_container_viewer_screen")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Sleek Single-Row Compact Wine X11 Viewer Top Bar (zero duplicate strips)
            AnimatedVisibility(visible = !isImmersiveFullscreen) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(tokens.surfaceColor)
                        .border(1.dp, tokens.borderColor.copy(alpha = 0.45f))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBackToContainers,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("wine_viewer_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to Wine Containers",
                            tint = tokens.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusDotColor)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = activeVm.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (isCurrentContainerSandboxed) {
                                Surface(
                                    onClick = { showActiveSandboxDialog = true },
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFFF59E0B).copy(alpha = 0.22f),
                                    border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.72f)),
                                    modifier = Modifier.testTag("wine_viewer_sandbox_pill")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Security,
                                            contentDescription = "Disposable Sandbox Active",
                                            tint = Color(0xFFFBBF24),
                                            modifier = Modifier.size(11.dp)
                                        )
                                        Text(
                                            text = "SANDBOX",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = Color(0xFFFDE68A),
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                        val statusLabel = when {
                            processState == QemuProcessState.RUNNING -> "Running"
                            processState == QemuProcessState.STARTING -> "Starting"
                            processState == QemuProcessState.STOPPED && lastExitCode != null -> "Exited ($lastExitCode)"
                            else -> "Stopped"
                        }
                        val pacingNote = if (isRunning && fpsSamples.isNotEmpty()) {
                            " • ${framePacing.stabilityPercent}% pace"
                        } else ""
                        Text(
                            text = "${frameWidth}×${frameHeight} • $statusLabel$pacingNote",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (isRunning) {
                        FilledTonalButton(
                            onClick = onStopWine,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.18f),
                                contentColor = Color(0xFFF87171)
                            ),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .testTag("wine_viewer_stop_btn")
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = "Stop Wine", modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("Stop", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    } else {
                        Button(
                            onClick = onLaunchWine,
                            colors = snapVmPrimaryButtonColors(tokens),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .testTag("wine_viewer_launch_btn")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Launch Wine", modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("Launch", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }

                    Surface(
                        onClick = onCycleScalingMode,
                        shape = RoundedCornerShape(8.dp),
                        color = if (scalingMode == ResolutionScalingMode.STRETCH_FILL) {
                            tokens.primaryAccent.copy(alpha = 0.18f)
                        } else {
                            Color.Transparent
                        },
                        border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.55f)),
                        modifier = Modifier.testTag("wine_viewer_scaling_btn")
                    ) {
                        Text(
                            text = if (scalingMode == ResolutionScalingMode.STRETCH_FILL) "Fill" else "Fit",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (scalingMode == ResolutionScalingMode.STRETCH_FILL) tokens.primaryAccent else tokens.textSecondary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }

                    Box {
                        IconButton(
                            onClick = { showMoreControlsMenu = true },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("wine_viewer_more_menu_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Container Controls & Tools",
                                tint = tokens.textPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        WineQuickControlsDropdown(
                            expanded = showMoreControlsMenu,
                            onDismiss = { showMoreControlsMenu = false },
                            isImmersiveFullscreen = false,
                            showFullscreenTaskbar = showFullscreenTaskbar,
                            onToggleFullscreenTaskbar = { showFullscreenTaskbar = !showFullscreenTaskbar },
                            showGamepadOverlay = showGamepadOverlay,
                            onToggleGamepadOverlay = { showGamepadOverlay = !showGamepadOverlay },
                            showSoftKeyboardBar = showSoftKeyboardBar,
                            onToggleSoftKeyboardBar = { showSoftKeyboardBar = !showSoftKeyboardBar },
                            cursorMode = cursorMode,
                            onToggleCursorMode = onToggleCursorMode,
                            capturePhysicalMouse = capturePhysicalMouse,
                            onToggleCapturePhysicalMouse = {
                                val next = !capturePhysicalMouse
                                capturePhysicalMouse = next
                                if (!next) wineCaptureHostRef?.captureController?.releaseCapture()
                            },
                            onRightClick = {
                                val gx = cursorX.toInt().coerceIn(0, frameWidth - 1)
                                val gy = cursorY.toInt().coerceIn(0, frameHeight - 1)
                                scope.launch {
                                    onSendPointer(4, gx, gy)
                                    delay(55L)
                                    onSendPointer(0, gx, gy)
                                }
                            },
                            onSendStartKey = { onSendKeyWithModifiers(0xFFEB, false, false, false, true) },
                            onSendAltTab = { onSendKeyWithModifiers(0xFF09, false, true, false, false) },
                            onSendAltF4 = { onSendKeyWithModifiers(0xFFC1, false, true, false, false) },
                            hudDisplayMode = hudDisplayMode,
                            onCycleHudMode = {
                                hudDisplayMode = when (hudDisplayMode) {
                                    PerfHudDisplayMode.OFF -> PerfHudDisplayMode.COMPACT
                                    PerfHudDisplayMode.COMPACT -> PerfHudDisplayMode.FULL
                                    PerfHudDisplayMode.FULL -> PerfHudDisplayMode.OFF
                                }
                            },
                            scalingMode = scalingMode,
                            onCycleScalingMode = onCycleScalingMode,
                            isLandscapeWidescreen = isLandscapeWidescreen,
                            onToggleOrientation = onToggleOrientation,
                            showLogsView = showLogsView,
                            onToggleLogsView = { showLogsView = !showLogsView },
                            isAdvancedMode = isAdvancedMode,
                            onOpenApps = { showWindowsAppsSheet = true },
                            onOpenWineTools = { showWineToolsSheet = true },
                            onOpenTaskManager = { showTaskManagerSheet = true },
                            onOpenFiles = { showFileBrowserSheet = true },
                            onOpenAudio = { showAudioSwitcherSheet = true },
                            onOpenBackup = { showSnapshotsSheet = true },
                            onOpenDxFixes = { showDxToolsSheet = true },
                            onOpenAppProfiles = { showAppProfilesSheet = true },
                            onOpenSoftwareCatalog = onOpenSoftwareCatalog,
                            onEnterPipMode = onEnterPipMode,
                            onOpenPowerInspector = onOpenPowerInspector,
                            onCaptureScreenshot = {
                                val bmp = runCatching { wineX11Frame?.asAndroidBitmap() }.getOrNull()
                                onCaptureScreenshotPng(bmp)
                            },
                            autoFillUsername = activeWineAccount.username.takeIf { activeWineAccount.autoFillUsername },
                            onAutoFillUsername = { onTypeTextToWine(activeWineAccount.username) }
                        )
                    }

                    IconButton(
                        onClick = onToggleFullscreen,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("wine_viewer_fullscreen_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Fullscreen,
                            contentDescription = "Enter Fullscreen Wine Desktop",
                            tint = tokens.primaryAccent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // 1b. Period-Accurate Windows Era Active Titlebar (Managed / Reparented Mode)
            val activeTitle = wineMappedWindows.firstOrNull { it.isFocused }?.title?.ifBlank { null }
                ?: wineMappedWindows.firstOrNull()?.title?.ifBlank { null }
                ?: activeVm.name
            AnimatedVisibility(visible = !isImmersiveFullscreen && isRunning) {
                SnapVmWindowDecorator.EraTitlebarChrome(
                    title = activeTitle,
                    era = selectedEra,
                    isActive = isRunning,
                    onMinimize = {
                        val focused = wineMappedWindows.firstOrNull { it.isFocused } ?: wineMappedWindows.firstOrNull()
                        if (focused != null) onToggleMinimizeWineWindow(focused.windowId)
                        else onBackToContainers()
                    },
                    onMaximize = {
                        val focused = wineMappedWindows.firstOrNull { it.isFocused } ?: wineMappedWindows.firstOrNull()
                        if (focused != null) onToggleMaximizeWineWindow(focused.windowId)
                        else onToggleFullscreen()
                    },
                    onClose = {
                        val focused = wineMappedWindows.firstOrNull { it.isFocused } ?: wineMappedWindows.firstOrNull()
                        if (focused != null) onCloseWineWindow(focused.windowId)
                        else onStopWine()
                    },
                    onSnapLayout = { choice: SnapVmWindowDecorator.SnapLayoutChoice ->
                        val focused = wineMappedWindows.firstOrNull { it.isFocused } ?: wineMappedWindows.firstOrNull()
                        if (focused != null) {
                            when (choice) {
                                SnapVmWindowDecorator.SnapLayoutChoice.LEFT_HALF -> onSnapWineWindowLeft(focused.windowId)
                                SnapVmWindowDecorator.SnapLayoutChoice.RIGHT_HALF -> onSnapWineWindowRight(focused.windowId)
                                SnapVmWindowDecorator.SnapLayoutChoice.MAXIMIZE -> onToggleMaximizeWineWindow(focused.windowId)
                                SnapVmWindowDecorator.SnapLayoutChoice.CENTER -> onToggleMaximizeWineWindow(focused.windowId)
                            }
                        }
                    }
                )
            }

            // 2. Main Viewport: Either Dedicated Wine X11 Desktop Canvas OR Dedicated Wine Logs View
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF0A141A))
            ) {
            if (showLogsView) {
                WineLogsPanel(
                    consoleLogs = wineOnlyLogs,
                    lastError = lastError,
                    copiedNotice = copiedNotice,
                    onCopyLogs = {
                        val combined = buildString {
                            if (!lastError.isNullOrBlank()) appendLine("[ERROR] $lastError")
                            wineOnlyLogs.takeLast(250).forEach { entry ->
                                appendLine("[${entry.stream}] ${entry.text}")
                            }
                        }
                        runCatching {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("SnapVM Wine Logs", combined))
                            copiedNotice = true
                        }
                        scope.launch {
                            delay(2200L)
                            copiedNotice = false
                        }
                    },
                    onClearLogs = onClearLogs,
                    onBackToDesktop = { showLogsView = false }
                )
            } else if (wineX11Frame != null && isRunning) {
                // Live Wine X11R6 (:0) Interactive Surface + Docked Bottom Windows Taskbar
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        val curCursorMode by rememberUpdatedState(cursorMode)
                        val curFrameWidth by rememberUpdatedState(frameWidth)
                        val curFrameHeight by rememberUpdatedState(frameHeight)
                        val curPointerSpeed by rememberUpdatedState(pointerSpeedScale)
                        val curCanvasSize by rememberUpdatedState(canvasSize)
                        val curScalingMode by rememberUpdatedState(scalingMode)
                        val curOnSendPointer by rememberUpdatedState(onSendPointer)
                        val curOnSendMultiTouch by rememberUpdatedState(onSendMultiTouch)
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                .onSizeChanged { canvasSize = it }
                                .pointerInput(Unit) {
                                    // Unified low-latency touch handler:
                                    // - Zero 300ms double-tap delay on single taps
                                    // - Finger-friendly 13dp Direct Touch slop + drag-start press priming
                                    // - Double-tap coordinate snapping so Wine desktop/Explorer icons open reliably
                                    // - Clean long-press right-click and guaranteed button release on cancel
                                    awaitPointerEventScope {
                                        val densityPx = density.coerceAtLeast(1f)
                                        val trackpadSlop = viewConfiguration.touchSlop.coerceAtLeast(14f)
                                        val directSlop = (13f * densityPx).coerceAtLeast(24f)
                                        val doubleTapSnapRadiusPx = (36f * densityPx).coerceAtLeast(48f)
                                        var activeId: Long? = null
                                        var downTimeMs = 0L
                                        var startX = 0f
                                        var startY = 0f
                                        var startGx = 0
                                        var startGy = 0
                                        var prevX = 0f
                                        var prevY = 0f
                                        var isDragging = false
                                        var longPressFired = false
                                        var lastTapTimeMs = 0L
                                        var lastTapX = 0f
                                        var lastTapY = 0f
                                        var lastTapGx = 0
                                        var lastTapGy = 0
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val touchChanges = event.changes.filter { it.type != PointerType.Mouse }
                                            if (touchChanges.isEmpty()) continue
                                            val pressed = touchChanges.filter { it.pressed }
                                            val now = android.os.SystemClock.uptimeMillis()
                                            val fw = curFrameWidth.coerceAtLeast(1)
                                            val fh = curFrameHeight.coerceAtLeast(1)
                                            val activeSlop = if (curCursorMode == CursorInputMode.DIRECT_TOUCH) directSlop else trackpadSlop

                                            if (pressed.size >= 2) {
                                                // Two-finger gesture is handled by the Initial pass scroller; release any held button
                                                if (isDragging) {
                                                    curOnSendPointer(0, cursorX.toInt().coerceIn(0, fw - 1), cursorY.toInt().coerceIn(0, fh - 1))
                                                }
                                                activeId = null
                                                isDragging = false
                                                longPressFired = false
                                                continue
                                            }

                                            if (pressed.size == 1) {
                                                val p = pressed.first()
                                                if (activeId == null || activeId != p.id.value) {
                                                    activeId = p.id.value
                                                    downTimeMs = now
                                                    startX = p.position.x
                                                    startY = p.position.y
                                                    prevX = p.position.x
                                                    prevY = p.position.y
                                                    isDragging = false
                                                    longPressFired = false
                                                    if (curCursorMode == CursorInputMode.DIRECT_TOUCH) {
                                                        val (hx, hy) = mapTouchToWineCoords(p.position, curCanvasSize, fw, fh, curScalingMode)
                                                        startGx = hx
                                                        startGy = hy
                                                        cursorX = hx.toFloat()
                                                        cursorY = hy.toFloat()
                                                        curOnSendPointer(0, hx, hy)
                                                    }
                                                } else {
                                                    val dx = p.position.x - prevX
                                                    val dy = p.position.y - prevY
                                                    prevX = p.position.x
                                                    prevY = p.position.y
                                                    val distFromStart = kotlin.math.hypot(p.position.x - startX, p.position.y - startY)

                                                    if (!isDragging && !longPressFired && distFromStart < activeSlop && (now - downTimeMs) >= 460L) {
                                                        longPressFired = true
                                                        val (gx, gy) = if (curCursorMode == CursorInputMode.DIRECT_TOUCH) {
                                                            mapTouchToWineCoords(p.position, curCanvasSize, fw, fh, curScalingMode)
                                                        } else {
                                                            cursorX.toInt().coerceIn(0, fw - 1) to cursorY.toInt().coerceIn(0, fh - 1)
                                                        }
                                                        scope.launch {
                                                            curOnSendPointer(0, gx, gy)
                                                            delay(12L)
                                                            curOnSendPointer(4, gx, gy)
                                                            delay(50L)
                                                            curOnSendPointer(0, gx, gy)
                                                        }
                                                    } else if (!longPressFired && (isDragging || distFromStart >= activeSlop)) {
                                                        val justStartedDrag = !isDragging
                                                        isDragging = true
                                                        if (curCursorMode == CursorInputMode.TRACKPAD_RELATIVE) {
                                                            val dist = kotlin.math.hypot(dx, dy)
                                                            val accel = (1.0f + (dist / 24f).coerceIn(0f, 1.4f)) * curPointerSpeed
                                                            cursorX = (cursorX + dx * accel).coerceIn(0f, (fw - 1).toFloat())
                                                            cursorY = (cursorY + dy * accel).coerceIn(0f, (fh - 1).toFloat())
                                                            curOnSendPointer(0, cursorX.toInt(), cursorY.toInt())
                                                        } else {
                                                            if (justStartedDrag) {
                                                                curOnSendPointer(1, startGx, startGy)
                                                            }
                                                            val (gx, gy) = mapTouchToWineCoords(p.position, curCanvasSize, fw, fh, curScalingMode)
                                                            cursorX = gx.toFloat()
                                                            cursorY = gy.toFloat()
                                                            curOnSendPointer(1, gx, gy)
                                                        }
                                                    }
                                                }
                                                p.consume()
                                            } else if (activeId != null) {
                                                val rel = touchChanges.firstOrNull { it.id.value == activeId } ?: touchChanges.first()
                                                val elapsed = now - downTimeMs
                                                val totalDist = kotlin.math.hypot(rel.position.x - startX, rel.position.y - startY)
                                                if (isDragging) {
                                                    if (curCursorMode == CursorInputMode.DIRECT_TOUCH) {
                                                        curOnSendPointer(0, cursorX.toInt().coerceIn(0, fw - 1), cursorY.toInt().coerceIn(0, fh - 1))
                                                    }
                                                } else if (!longPressFired && totalDist < activeSlop && elapsed < 460L) {
                                                    val rawMapped = if (curCursorMode == CursorInputMode.DIRECT_TOUCH) {
                                                        mapTouchToWineCoords(rel.position, curCanvasSize, fw, fh, curScalingMode)
                                                    } else {
                                                        cursorX.toInt().coerceIn(0, fw - 1) to cursorY.toInt().coerceIn(0, fh - 1)
                                                    }
                                                    val tapDist = kotlin.math.hypot(rel.position.x - lastTapX, rel.position.y - lastTapY)
                                                    val isQuickSecondTap = (now - lastTapTimeMs) <= 420L && tapDist <= doubleTapSnapRadiusPx
                                                    val (gx, gy) = if (curCursorMode == CursorInputMode.DIRECT_TOUCH && isQuickSecondTap) {
                                                        lastTapGx.coerceIn(0, fw - 1) to lastTapGy.coerceIn(0, fh - 1)
                                                    } else {
                                                        rawMapped
                                                    }
                                                    cursorX = gx.toFloat()
                                                    cursorY = gy.toFloat()
                                                    lastTapTimeMs = now
                                                    lastTapX = rel.position.x
                                                    lastTapY = rel.position.y
                                                    lastTapGx = gx
                                                    lastTapGy = gy
                                                    scope.launch {
                                                        curOnSendPointer(0, gx, gy)
                                                        delay(10L)
                                                        curOnSendPointer(1, gx, gy)
                                                        delay(if (isQuickSecondTap) 32L else 34L)
                                                        curOnSendPointer(0, gx, gy)
                                                    }
                                                }
                                                activeId = null
                                                isDragging = false
                                                longPressFired = false
                                                touchChanges.forEach { it.consume() }
                                            }
                                        }
                                    }
                                }
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        var prevTwoFingerY = 0f
                                        var twoFingerActive = false
                                        var twoFingerAccumScroll = 0f
                                        var twoFingerMoved = false
                                        var twoFingerDownTimeMs = 0L
                                        var lastMouseButtonsMask = 0
                                        while (true) {
                                            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                            val fw = curFrameWidth.coerceAtLeast(1)
                                            val fh = curFrameHeight.coerceAtLeast(1)
                                            val mouseChange = event.changes.firstOrNull { it.type == PointerType.Mouse }
                                            if (mouseChange != null) {
                                                val (gx, gy) = mapTouchToWineCoords(
                                                    mouseChange.position, curCanvasSize, fw, fh, curScalingMode
                                                )
                                                cursorX = gx.toFloat()
                                                cursorY = gy.toFloat()
                                                val buttonsMask =
                                                    (if (event.buttons.isPrimaryPressed) 1 else 0) or
                                                    (if (event.buttons.isTertiaryPressed) 2 else 0) or
                                                    (if (event.buttons.isSecondaryPressed) 4 else 0)
                                                if (event.type == PointerEventType.Scroll) {
                                                    val scrollY = mouseChange.scrollDelta.y
                                                    if (scrollY != 0f) {
                                                        // Compose scrollDelta.y > 0 means scrolling down -> X11 Button 5 (16)
                                                        val wheelMask = if (scrollY < 0f) 8 else 16
                                                        scope.launch {
                                                            curOnSendPointer(wheelMask or buttonsMask, gx, gy)
                                                            delay(16L)
                                                            curOnSendPointer(buttonsMask, gx, gy)
                                                        }
                                                    }
                                                } else if (
                                                    event.type == PointerEventType.Move ||
                                                    event.type == PointerEventType.Press ||
                                                    event.type == PointerEventType.Release ||
                                                    event.type == PointerEventType.Enter ||
                                                    buttonsMask != lastMouseButtonsMask
                                                ) {
                                                    lastMouseButtonsMask = buttonsMask
                                                    curOnSendPointer(buttonsMask, gx, gy)
                                                }
                                                event.changes.forEach { if (it.type == PointerType.Mouse) it.consume() }
                                                continue
                                            }
                                            val active = event.changes.filter { it.pressed }
                                            if (event.changes.size >= 2) {
                                                val samples = event.changes.map { change ->
                                                    val (gx, gy) = mapTouchToWineCoords(
                                                        change.position, curCanvasSize, fw, fh, curScalingMode
                                                    )
                                                    com.ruralerides.snapvm.engine.WinlatorXServer.TouchPointerSample(
                                                        pointerId = change.id.value.toInt(),
                                                        x = gx,
                                                        y = gy,
                                                        pressed = change.pressed
                                                    )
                                                }
                                                curOnSendMultiTouch(samples)
                                            }
                                            if (active.size == 2) {
                                                val avgY = (active[0].position.y + active[1].position.y) * 0.5f
                                                if (!twoFingerActive) {
                                                    twoFingerActive = true
                                                    prevTwoFingerY = avgY
                                                    twoFingerAccumScroll = 0f
                                                    twoFingerMoved = false
                                                    twoFingerDownTimeMs = System.currentTimeMillis()
                                                } else {
                                                    val dy = avgY - prevTwoFingerY
                                                    prevTwoFingerY = avgY
                                                    if (kotlin.math.abs(dy) > 2f) {
                                                        twoFingerMoved = true
                                                    }
                                                    twoFingerAccumScroll += dy
                                                    val stepPx = 28f
                                                    if (kotlin.math.abs(twoFingerAccumScroll) >= stepPx) {
                                                        val wheelMask = if (twoFingerAccumScroll > 0f) 8 else 16 // X11 button 4 (Up) / 5 (Down)
                                                        twoFingerAccumScroll = 0f
                                                        val sx = cursorX.toInt().coerceIn(0, fw - 1)
                                                        val sy = cursorY.toInt().coerceIn(0, fh - 1)
                                                        scope.launch {
                                                            curOnSendPointer(wheelMask, sx, sy)
                                                            delay(16L)
                                                            curOnSendPointer(0, sx, sy)
                                                        }
                                                    }
                                                }
                                            } else if (twoFingerActive && active.isEmpty()) {
                                                val elapsed = System.currentTimeMillis() - twoFingerDownTimeMs
                                                if (!twoFingerMoved && elapsed in 1L..320L) {
                                                    // Two-finger quick tap -> Right-Click context menu
                                                    val rx = cursorX.toInt().coerceIn(0, fw - 1)
                                                    val ry = cursorY.toInt().coerceIn(0, fh - 1)
                                                    scope.launch {
                                                        curOnSendPointer(4, rx, ry)
                                                        delay(55L)
                                                        curOnSendPointer(0, rx, ry)
                                                    }
                                                }
                                                twoFingerActive = false
                                                twoFingerAccumScroll = 0f
                                                twoFingerMoved = false
                                            }
                                        }
                                    }
                                }
                        ) {
                            Image(
                                bitmap = wineX11Frame,
                                contentDescription = "Live Wine X11 Desktop (${activeVm.name})",
                                contentScale = if (scalingMode == ResolutionScalingMode.STRETCH_FILL) ContentScale.FillBounds else ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("wine_x11_live_canvas")
                            )

                            if (canvasSize.width > 0 && canvasSize.height > 0) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val dest = computeDestinationRect(canvasSize, frameWidth, frameHeight, scalingMode)
                                    val screenX = dest.left + (cursorX / frameWidth.coerceAtLeast(1)) * dest.width
                                    val screenY = dest.top + (cursorY / frameHeight.coerceAtLeast(1)) * dest.height
                                    drawWindowsArrowCursor(Offset(screenX, screenY))
                                }
                            }

                            val wineAppContext = remember(context) { context.applicationContext }
                            val wineCaptureCallbacks = remember {
                                object : HardwarePointerCaptureCallbacks {
                                    override fun getFramebufferSize(): Pair<Int, Int> =
                                        curFrameWidth.coerceAtLeast(1) to curFrameHeight.coerceAtLeast(1)

                                    override fun onRelativeMove(
                                        clampedX: Int,
                                        clampedY: Int,
                                        scaledDx: Float,
                                        scaledDy: Float,
                                        primaryButtonMask: Int
                                    ) {
                                        cursorX = clampedX.toFloat()
                                        cursorY = clampedY.toFloat()
                                        val winePm = SnapVmRuntimeHost.getWineProcessManager(wineAppContext)
                                        val wineSrv = winePm.activeXServerFlow.value
                                        val wineVnc = winePm.activeVncClientFlow.value
                                        if (wineSrv != null) {
                                            wineSrv.injectRelativePointerDelta(scaledDx, scaledDy, primaryButtonMask)
                                        } else if (wineVnc != null) {
                                            wineVnc.sendPointerEvent(primaryButtonMask, clampedX, clampedY)
                                        } else {
                                            curOnSendPointer(primaryButtonMask, clampedX, clampedY)
                                        }
                                    }

                                    override fun onButton(
                                        x11Button: Int,
                                        pressed: Boolean,
                                        clampedX: Int,
                                        clampedY: Int,
                                        primaryButtonMask: Int
                                    ) {
                                        val winePm = SnapVmRuntimeHost.getWineProcessManager(wineAppContext)
                                        val wineSrv = winePm.activeXServerFlow.value
                                        val wineVnc = winePm.activeVncClientFlow.value
                                        if (wineSrv != null) {
                                            wineSrv.injectX11Button(x11Button, pressed, clampedX, clampedY)
                                        } else if (wineVnc != null && x11Button in 1..3) {
                                            wineVnc.sendPointerEvent(primaryButtonMask, clampedX, clampedY)
                                        } else if (x11Button in 1..3) {
                                            curOnSendPointer(primaryButtonMask, clampedX, clampedY)
                                        }
                                    }

                                    override fun onScroll(
                                        verticalSteps: Int,
                                        horizontalSteps: Int,
                                        clampedX: Int,
                                        clampedY: Int
                                    ) {
                                        val winePm = SnapVmRuntimeHost.getWineProcessManager(wineAppContext)
                                        val wineSrv = winePm.activeXServerFlow.value
                                        val wineVnc = winePm.activeVncClientFlow.value
                                        if (wineSrv != null) {
                                            wineSrv.injectScrollWheel(clampedX, clampedY, verticalSteps, horizontalSteps)
                                        } else if (wineVnc != null) {
                                            wineVnc.sendScrollWheel(clampedX, clampedY, verticalSteps, horizontalSteps)
                                        } else if (verticalSteps != 0) {
                                            val wheelMask = if (verticalSteps > 0) 8 else 16
                                            scope.launch {
                                                repeat(kotlin.math.abs(verticalSteps).coerceAtMost(8)) {
                                                    curOnSendPointer(wheelMask, clampedX, clampedY)
                                                    delay(12L)
                                                    curOnSendPointer(0, clampedX, clampedY)
                                                }
                                            }
                                        }
                                    }

                                    override fun onReleaseAllButtons(
                                        releasedButtons: List<Int>,
                                        clampedX: Int,
                                        clampedY: Int
                                    ) {
                                        val winePm = SnapVmRuntimeHost.getWineProcessManager(wineAppContext)
                                        val wineSrv = winePm.activeXServerFlow.value
                                        val wineVnc = winePm.activeVncClientFlow.value
                                        if (wineSrv != null) {
                                            wineSrv.releaseAllPointerButtons()
                                        } else if (wineVnc != null) {
                                            wineVnc.releaseAllPointerButtons()
                                        } else {
                                            curOnSendPointer(0, clampedX, clampedY)
                                        }
                                    }

                                    override fun onCaptureStateChanged(captured: Boolean) {
                                        isMouseCaptured = captured
                                    }
                                }
                            }

                            PointerCaptureOverlayLayer(
                                captureEnabled = capturePhysicalMouse,
                                sensitivity = pointerSpeedScale,
                                callbacks = wineCaptureCallbacks,
                                onHostViewReady = { host ->
                                    wineCaptureHostRef = host
                                    if (host != null && !isMouseCaptured) {
                                        host.captureController.syncCursor(cursorX, cursorY)
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                                testTag = "wine_pointer_capture_overlay"
                            )

                            PointerCaptureHintPill(
                                isCaptured = isMouseCaptured,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 12.dp),
                                testTag = "wine_pointer_capture_hint_pill"
                            )

                            if (isImmersiveFullscreen) {
                                if (fullscreenPillCollapsed) {
                                    Surface(
                                        onClick = { fullscreenPillCollapsed = false },
                                        shape = CircleShape,
                                        color = Color(0x990B1220),
                                        border = BorderStroke(1.dp, Color(0x5538BDF8)),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(8.dp)
                                            .size(36.dp)
                                            .testTag("wine_viewer_expand_fullscreen_pill_btn")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.Tune,
                                                contentDescription = "Show Fullscreen Controls",
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                } else {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = Color(0xB80B1220),
                                        border = BorderStroke(1.dp, Color(0x4438BDF8)),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Surface(
                                                onClick = onCycleScalingMode,
                                                shape = RoundedCornerShape(14.dp),
                                                color = if (scalingMode == ResolutionScalingMode.STRETCH_FILL) {
                                                    Color(0x3300B4D8)
                                                } else {
                                                    Color.Transparent
                                                },
                                                modifier = Modifier.testTag("wine_viewer_scaling_btn")
                                            ) {
                                                Text(
                                                    text = if (scalingMode == ResolutionScalingMode.STRETCH_FILL) "Fill" else "Fit",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (scalingMode == ResolutionScalingMode.STRETCH_FILL) {
                                                        Color(0xFF38BDF8)
                                                    } else {
                                                        Color.White
                                                    },
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = { showFullscreenTaskbar = !showFullscreenTaskbar },
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .testTag("wine_viewer_toggle_taskbar_btn")
                                            ) {
                                                Icon(
                                                    imageVector = if (showFullscreenTaskbar) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                                    contentDescription = if (showFullscreenTaskbar) "Hide Taskbar" else "Show Taskbar",
                                                    tint = Color(0xFFCBD5E1),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            Box {
                                                IconButton(
                                                    onClick = { showFullscreenMoreMenu = true },
                                                    modifier = Modifier
                                                        .size(48.dp)
                                                        .testTag("wine_viewer_fullscreen_menu_btn")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.MoreVert,
                                                        contentDescription = "Fullscreen Wine Controls",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(17.dp)
                                                    )
                                                }
                                                WineQuickControlsDropdown(
                                                    expanded = showFullscreenMoreMenu,
                                                    onDismiss = { showFullscreenMoreMenu = false },
                                                    isImmersiveFullscreen = true,
                                                    showFullscreenTaskbar = showFullscreenTaskbar,
                                                    onToggleFullscreenTaskbar = { showFullscreenTaskbar = !showFullscreenTaskbar },
                                                    showGamepadOverlay = showGamepadOverlay,
                                                    onToggleGamepadOverlay = { showGamepadOverlay = !showGamepadOverlay },
                                                    showSoftKeyboardBar = showSoftKeyboardBar,
                                                    onToggleSoftKeyboardBar = { showSoftKeyboardBar = !showSoftKeyboardBar },
                                                    cursorMode = cursorMode,
                                                    onToggleCursorMode = onToggleCursorMode,
                                                    capturePhysicalMouse = capturePhysicalMouse,
                                                    onToggleCapturePhysicalMouse = {
                                                        val next = !capturePhysicalMouse
                                                        capturePhysicalMouse = next
                                                        if (!next) wineCaptureHostRef?.captureController?.releaseCapture()
                                                    },
                                                    onRightClick = {
                                                        val gx = cursorX.toInt().coerceIn(0, frameWidth - 1)
                                                        val gy = cursorY.toInt().coerceIn(0, frameHeight - 1)
                                                        scope.launch {
                                                            onSendPointer(4, gx, gy)
                                                            delay(55L)
                                                            onSendPointer(0, gx, gy)
                                                        }
                                                    },
                                                    onSendStartKey = { onSendKeyWithModifiers(0xFFEB, false, false, false, true) },
                                                    onSendAltTab = { onSendKeyWithModifiers(0xFF09, false, true, false, false) },
                                                    onSendAltF4 = { onSendKeyWithModifiers(0xFFC1, false, true, false, false) },
                                                    hudDisplayMode = hudDisplayMode,
                                                    onCycleHudMode = {
                                                        hudDisplayMode = when (hudDisplayMode) {
                                                            PerfHudDisplayMode.OFF -> PerfHudDisplayMode.COMPACT
                                                            PerfHudDisplayMode.COMPACT -> PerfHudDisplayMode.FULL
                                                            PerfHudDisplayMode.FULL -> PerfHudDisplayMode.OFF
                                                        }
                                                    },
                                                    scalingMode = scalingMode,
                                                    onCycleScalingMode = onCycleScalingMode,
                                                    isLandscapeWidescreen = isLandscapeWidescreen,
                                                    onToggleOrientation = onToggleOrientation,
                                                    showLogsView = showLogsView,
                                                    onToggleLogsView = { showLogsView = !showLogsView },
                                                    isAdvancedMode = isAdvancedMode,
                                                    onOpenApps = { showWindowsAppsSheet = true },
                                                    onOpenWineTools = { showWineToolsSheet = true },
                                                    onOpenTaskManager = { showTaskManagerSheet = true },
                                                    onOpenFiles = { showFileBrowserSheet = true },
                                                    onOpenAudio = { showAudioSwitcherSheet = true },
                                                    onOpenBackup = { showSnapshotsSheet = true },
                                                    onOpenDxFixes = { showDxToolsSheet = true },
                                                    onOpenAppProfiles = { showAppProfilesSheet = true },
                                                    onOpenSoftwareCatalog = onOpenSoftwareCatalog,
                                                    onEnterPipMode = onEnterPipMode,
                                                    onOpenPowerInspector = onOpenPowerInspector,
                                                    onCaptureScreenshot = {
                                                        val bmp = runCatching { wineX11Frame.asAndroidBitmap() }.getOrNull()
                                                        onCaptureScreenshotPng(bmp)
                                                    },
                                                    autoFillUsername = activeWineAccount.username.takeIf { activeWineAccount.autoFillUsername },
                                                    onAutoFillUsername = { onTypeTextToWine(activeWineAccount.username) }
                                                )
                                            }
                                            IconButton(
                                                onClick = onToggleFullscreen,
                                                modifier = Modifier.testTag("wine_viewer_exit_fullscreen_btn")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.FullscreenExit,
                                                    contentDescription = "Exit Fullscreen",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = { fullscreenPillCollapsed = true },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "Hide Controls Pill",
                                                    tint = Color(0xFF94A3B8),
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (isImmersiveFullscreen && !showFullscreenTaskbar) {
                                Surface(
                                    onClick = { showFullscreenTaskbar = true },
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0x990B1220),
                                    border = BorderStroke(1.dp, Color(0x5500B4D8)),
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(8.dp)
                                        .testTag("wine_viewer_restore_taskbar_btn")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.KeyboardArrowUp,
                                            contentDescription = "Show Taskbar",
                                            tint = Color(0xFF38BDF8),
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Taskbar",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White
                                        )
                                    }
                                }
                            }

                            WineLivePerformanceHudOverlay(
                                mode = hudDisplayMode,
                                perfMetrics = wineLivePerfMetrics,
                                cpuPercent = telemetryCpuPercent,
                                ramRssMb = telemetryRamRssMb,
                                batteryTempC = batteryTempC,
                                wineConfig = readiness.config,
                                onCycleMode = {
                                    hudDisplayMode = when (hudDisplayMode) {
                                        PerfHudDisplayMode.OFF -> PerfHudDisplayMode.COMPACT
                                        PerfHudDisplayMode.COMPACT -> PerfHudDisplayMode.FULL
                                        PerfHudDisplayMode.FULL -> PerfHudDisplayMode.OFF
                                    }
                                },
                                onHide = { hudDisplayMode = PerfHudDisplayMode.OFF },
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(10.dp)
                            )

                            var quickPillExpanded by remember(activeVm.id) { mutableStateOf(false) }
                            val dockSnappySettings by com.ruralerides.snapvm.engine.SnappyContextPacker.settings.collectAsState()
                            com.ruralerides.snapvm.ui.components.QuickPillDockOverlay(
                                expanded = quickPillExpanded,
                                onToggleExpanded = { quickPillExpanded = !quickPillExpanded },
                                primaryDeckLabel = "App Tiles",
                                primaryDeckIsVmHotplug = false,
                                hudVisible = hudDisplayMode != PerfHudDisplayMode.OFF,
                                onOpenPrimaryDeck = { onOpenAppTilesSheet?.invoke() ?: run { showWindowsAppsSheet = true } },
                                onOpenAiVoiceSheet = { onOpenVoiceAiSheet?.invoke() ?: run { onOpenSmartAssistantForCrash(null) } },
                                onOpenLanDropSheet = { onOpenLanDropSheet?.invoke() ?: run { showFileBrowserSheet = true } },
                                onToggleHud = {
                                    hudDisplayMode = when (hudDisplayMode) {
                                        PerfHudDisplayMode.OFF -> PerfHudDisplayMode.COMPACT
                                        PerfHudDisplayMode.COMPACT -> PerfHudDisplayMode.FULL
                                        PerfHudDisplayMode.FULL -> PerfHudDisplayMode.OFF
                                    }
                                },
                                onCycleScaling = onCycleScalingMode,
                                enabled = dockSnappySettings.quickPillDockEnabled,
                                autoFadeEnabled = dockSnappySettings.autoHideQuickPillEnabled,
                                aiOrbVisible = dockSnappySettings.floatingBubbleEnabled,
                                onToggleAiOrbVisible = {
                                    com.ruralerides.snapvm.engine.SnappyContextPacker.updateSettings(context) {
                                        it.copy(floatingBubbleEnabled = !it.floatingBubbleEnabled)
                                    }
                                },
                                onHideDock = {
                                    com.ruralerides.snapvm.engine.SnappyContextPacker.updateSettings(context) {
                                        it.copy(quickPillDockEnabled = false)
                                    }
                                },
                                onShowDock = {
                                    com.ruralerides.snapvm.engine.SnappyContextPacker.updateSettings(context) {
                                        it.copy(quickPillDockEnabled = true)
                                    }
                                },
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 8.dp)
                            )

                            if (showGamepadOverlay) {
                                EditableTouchGamepadOverlay(
                                    initialConfig = gamepadConfig,
                                    onSendKeyRaw = onSendKey,
                                    onSendCombo = onSendKeyWithModifiers,
                                    onSaveConfig = { gamepadConfig = it },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            // Compatibility & Auto-Fix Diagnostic Banners
                            Column(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth(0.92f)
                                    .padding(top = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                safeModeCrashPrompt?.let { prompt ->
                                    val diag = prompt.diagnosis
                                        ?: com.ruralerides.snapvm.engine.WineEngineFutureGuard.diagnoseAppExit(
                                            exeName = prompt.exeName,
                                            exitCode = prompt.exitCode,
                                            lastErrLine = prompt.customMessage,
                                            activeGpuTier = verifiedGpuTier
                                        )
                                    val accentColor = when (diag.category) {
                                        com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.ARM64_PE -> Color(0xFFF59E0B)
                                        com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.MISSING_DLL -> Color(0xFF818CF8)
                                        com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.WOW64_INSTALLER -> Color(0xFF38BDF8)
                                        com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.MEMORY_39BIT_LIMIT -> Color(0xFFFB923C)
                                        com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.VULKAN_INIT -> Color(0xFF2DD4BF)
                                        com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.GENERIC_CRASH -> Color(0xFFF87171)
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = Color(0xF00D1724),
                                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.7f)),
                                        shadowElevation = 6.dp,
                                        modifier = Modifier
                                            .widthIn(max = 460.dp)
                                            .align(Alignment.CenterHorizontally)
                                            .testTag("wine_safe_mode_crash_banner")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.ErrorOutline,
                                                    contentDescription = null,
                                                    tint = accentColor,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = diag.title,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                IconButton(
                                                    onClick = onDismissSafeModePrompt,
                                                    modifier = Modifier.testTag("dismiss_safe_mode_banner")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Close,
                                                        contentDescription = "Dismiss",
                                                        tint = Color(0xFF94A3B8),
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = diag.message,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFFCBD5E1),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (diag.primaryActionLabel != null || diag.secondaryActionLabel != null) {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    when (diag.category) {
                                                        com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.MISSING_DLL -> {
                                                            val missingName = diag.missingDllName?.trim()?.takeIf { it.isNotEmpty() }
                                                            val detectedFix = missingName?.let {
                                                                com.ruralerides.snapvm.engine.WineMissingDllDetector.buildDetectedMissingDll(it, prompt.exeName)
                                                            }
                                                            val targetPkg = when {
                                                                missingName == null -> VmSoftwarePackageId.VCREDIST_2015_2022_X64
                                                                else -> detectedFix?.softwarePackageId
                                                            }
                                                            if (targetPkg != null) {
                                                                Button(
                                                                    onClick = { onInstallRuntimePackage(targetPkg) },
                                                                    shape = RoundedCornerShape(8.dp),
                                                                    colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                    modifier = Modifier.height(30.dp).testTag("crash_install_vcredist_btn")
                                                                ) {
                                                                    Text(
                                                                        diag.primaryActionLabel ?: detectedFix?.actionLabel ?: "Install VC++ x64",
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        color = Color(0xFF0A141A)
                                                                    )
                                                                }
                                                                OutlinedButton(
                                                                    onClick = {
                                                                        onDismissSafeModePrompt()
                                                                        onImportCustomDll()
                                                                    },
                                                                    shape = RoundedCornerShape(8.dp),
                                                                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.7f)),
                                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                    modifier = Modifier.height(30.dp).testTag("crash_import_dll_btn")
                                                                ) {
                                                                    Text("Import .dll", style = MaterialTheme.typography.labelSmall, color = accentColor)
                                                                }
                                                            } else {
                                                                Button(
                                                                    onClick = {
                                                                        onDismissSafeModePrompt()
                                                                        onImportCustomDll()
                                                                    },
                                                                    shape = RoundedCornerShape(8.dp),
                                                                    colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                    modifier = Modifier.height(30.dp).testTag("crash_import_dll_btn")
                                                                ) {
                                                                    Text("Import .dll", style = MaterialTheme.typography.labelSmall, color = Color(0xFF0A141A))
                                                                }
                                                                OutlinedButton(
                                                                    onClick = { onRelaunchSafeMode(prompt) },
                                                                    shape = RoundedCornerShape(8.dp),
                                                                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.7f)),
                                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                    modifier = Modifier.height(30.dp).testTag("crash_safe_mode_btn")
                                                                ) {
                                                                    Text("Safe Mode", style = MaterialTheme.typography.labelSmall, color = accentColor)
                                                                }
                                                            }
                                                        }
                                                        com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.WOW64_INSTALLER -> {
                                                            Button(
                                                                onClick = { onInstallRuntimePackage(VmSoftwarePackageId.VCREDIST_2015_2022_X64) },
                                                                shape = RoundedCornerShape(8.dp),
                                                                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                modifier = Modifier.height(30.dp).testTag("crash_install_vcredist_wow64_btn")
                                                            ) {
                                                                Text("Install VC++ x64", style = MaterialTheme.typography.labelSmall, color = Color(0xFF0A141A))
                                                            }
                                                            OutlinedButton(
                                                                onClick = {
                                                                    onDismissSafeModePrompt()
                                                                    onInstallDotNetMono()
                                                                },
                                                                shape = RoundedCornerShape(8.dp),
                                                                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.7f)),
                                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                modifier = Modifier.height(30.dp).testTag("crash_install_mono_btn")
                                                            ) {
                                                                Text("Wine Mono", style = MaterialTheme.typography.labelSmall, color = accentColor)
                                                            }
                                                        }
                                                        com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.MEMORY_39BIT_LIMIT -> {
                                                            Button(
                                                                onClick = { onApplyAndroid39BitMemoryFix(prompt) },
                                                                shape = RoundedCornerShape(8.dp),
                                                                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                modifier = Modifier.height(30.dp).testTag("crash_fix_39bit_memory_btn")
                                                            ) {
                                                                Text("Fix 39-Bit Memory", style = MaterialTheme.typography.labelSmall, color = Color(0xFF0A141A))
                                                            }
                                                            OutlinedButton(
                                                                onClick = {
                                                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                                    cm?.setPrimaryClip(ClipData.newPlainText("SnapVM Crash Log", "${diag.title}\n${diag.message}"))
                                                                    copiedNotice = true
                                                                },
                                                                shape = RoundedCornerShape(8.dp),
                                                                border = BorderStroke(1.dp, Color(0xFF64748B)),
                                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                modifier = Modifier.height(30.dp).testTag("crash_copy_log_39bit_btn")
                                                            ) {
                                                                Text("Copy Log", style = MaterialTheme.typography.labelSmall, color = Color(0xFFCBD5E1))
                                                            }
                                                        }
                                                        com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.VULKAN_INIT -> {
                                                            Button(
                                                                onClick = { onSwitchToWineD3dOpenGl(prompt) },
                                                                shape = RoundedCornerShape(8.dp),
                                                                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                modifier = Modifier.height(30.dp).testTag("crash_switch_wined3d_btn")
                                                            ) {
                                                                Text("Switch to WineD3D OpenGL", style = MaterialTheme.typography.labelSmall, color = Color(0xFF0A141A))
                                                            }
                                                            OutlinedButton(
                                                                onClick = {
                                                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                                    cm?.setPrimaryClip(ClipData.newPlainText("SnapVM Crash Log", "${diag.title}\n${diag.message}"))
                                                                    copiedNotice = true
                                                                },
                                                                shape = RoundedCornerShape(8.dp),
                                                                border = BorderStroke(1.dp, Color(0xFF64748B)),
                                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                modifier = Modifier.height(30.dp).testTag("crash_copy_log_btn")
                                                            ) {
                                                                Text("Copy Log", style = MaterialTheme.typography.labelSmall, color = Color(0xFFCBD5E1))
                                                            }
                                                        }
                                                        com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.GENERIC_CRASH -> {
                                                            Button(
                                                                onClick = { onRelaunchSafeMode(prompt) },
                                                                shape = RoundedCornerShape(8.dp),
                                                                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                modifier = Modifier.height(30.dp).testTag("relaunch_safe_mode_btn")
                                                            ) {
                                                                Text("Safe Mode", style = MaterialTheme.typography.labelSmall, color = Color(0xFF0A141A))
                                                            }
                                                            OutlinedButton(
                                                                onClick = {
                                                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                                    val snippet = buildString {
                                                                        appendLine("${diag.title}: ${diag.message}")
                                                                        wineOnlyLogs.takeLast(12).forEach { appendLine("[${it.stream}] ${it.text}") }
                                                                    }
                                                                    cm?.setPrimaryClip(ClipData.newPlainText("SnapVM Crash Log", snippet))
                                                                    copiedNotice = true
                                                                },
                                                                shape = RoundedCornerShape(8.dp),
                                                                border = BorderStroke(1.dp, Color(0xFF64748B)),
                                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                                modifier = Modifier.height(30.dp).testTag("save_safe_mode_btn")
                                                            ) {
                                                                Text("Copy Log", style = MaterialTheme.typography.labelSmall, color = Color(0xFFCBD5E1))
                                                            }
                                                        }
                                                        com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.ARM64_PE -> Unit
                                                    }
                                                    OutlinedButton(
                                                        onClick = { onOpenSmartAssistantForCrash(prompt) },
                                                        shape = RoundedCornerShape(8.dp),
                                                        border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                        modifier = Modifier.height(30.dp).testTag("crash_open_assistant_btn")
                                                    ) {
                                                        Text("Assist", style = MaterialTheme.typography.labelSmall, color = Color(0xFF38BDF8))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                val suppressDuplicateMissingDllBanner =
                                    safeModeCrashPrompt?.diagnosis?.category == com.ruralerides.snapvm.engine.WineEngineFutureGuard.CrashDiagnosisCategory.MISSING_DLL
                                if (!suppressDuplicateMissingDllBanner) detectedMissingDll?.let { missing ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xEE1E1B4B),
                                        border = BorderStroke(1.dp, Color(0xFF818CF8)),
                                        shadowElevation = 8.dp,
                                        modifier = Modifier.fillMaxWidth().testTag("wine_missing_dll_banner")
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Build,
                                                    contentDescription = null,
                                                    tint = Color(0xFFA5B4FC),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Text(
                                                    text = "Missing Library: ${missing.dllName}",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                IconButton(
                                                    onClick = onDismissMissingDll,
                                                    modifier = Modifier.testTag("dismiss_missing_dll_banner")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Close,
                                                        contentDescription = "Dismiss",
                                                        tint = Color(0xFF94A3B8),
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = missing.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color(0xFFC7D2FE),
                                                modifier = Modifier.padding(vertical = 4.dp)
                                            )
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.padding(top = 4.dp)
                                            ) {
                                                missing.softwarePackageId?.let { pkg ->
                                                    Button(
                                                        onClick = { onInstallMissingDllPackage(pkg) },
                                                        shape = RoundedCornerShape(6.dp),
                                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6366F1)),
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                                        modifier = Modifier.testTag("install_missing_dll_pkg_btn")
                                                    ) {
                                                        Text(missing.actionLabel, style = MaterialTheme.typography.labelSmall)
                                                    }
                                                }
                                                OutlinedButton(
                                                    onClick = onImportCustomDll,
                                                    shape = RoundedCornerShape(6.dp),
                                                    border = BorderStroke(1.dp, Color(0xFFA5B4FC)),
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                                    modifier = Modifier.testTag("import_custom_dll_btn")
                                                ) {
                                                    Text("Import Custom .dll", style = MaterialTheme.typography.labelSmall, color = Color(0xFFA5B4FC))
                                                }
                                            }
                                        }
                                    }
                                }

                                pendingDotNetMonoPrompt?.let { prompt ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xEE1E293B),
                                        border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                                        shadowElevation = 8.dp,
                                        modifier = Modifier.fillMaxWidth().testTag("wine_dotnet_mono_banner")
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Tune,
                                                    contentDescription = null,
                                                    tint = Color(0xFF38BDF8),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Text(
                                                    text = ".NET App Detected (Needs Wine Mono)",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                IconButton(
                                                    onClick = onDismissDotNetMonoPrompt,
                                                    modifier = Modifier.testTag("dismiss_mono_banner")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Close,
                                                        contentDescription = "Dismiss",
                                                        tint = Color(0xFF94A3B8),
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "This Windows executable requires Wine Mono to run .NET/CLR bytecode.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color(0xFFBAE6FD),
                                                modifier = Modifier.padding(vertical = 4.dp)
                                            )
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.padding(top = 4.dp)
                                            ) {
                                                Button(
                                                    onClick = onInstallDotNetMono,
                                                    shape = RoundedCornerShape(6.dp),
                                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                                    modifier = Modifier.testTag("install_dotnet_mono_btn")
                                                ) {
                                                    Text("Install Wine Mono", style = MaterialTheme.typography.labelSmall)
                                                }
                                                OutlinedButton(
                                                    onClick = { onLaunchIgnoringMonoPrompt(prompt.second) },
                                                    shape = RoundedCornerShape(6.dp),
                                                    border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                                    modifier = Modifier.testTag("launch_ignore_mono_btn")
                                                ) {
                                                    Text("Launch Anyway", style = MaterialTheme.typography.labelSmall, color = Color(0xFF38BDF8))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Floating Start Menu Popup anchored right above the docked bottom Taskbar
                        if (showStartMenu) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0x66020617))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { showStartMenu = false }
                                    .testTag("wine_start_menu_scrim")
                            )
                            WineDesktopStartMenuPopup(
                                containerName = activeVm.name,
                                ownerName = readiness.config?.wallpaperOwnerName?.ifBlank { "Lord Bradley Callison" }
                                    ?: "Lord Bradley Callison",
                                isAdvancedMode = isAdvancedMode,
                                eraTheme = selectedEra,
                                pinnedShortcuts = pinnedShortcuts,
                                downloadedInstallers = downloadedInstallers,
                                installedApps = discoveredStartMenuApps,
                                onLaunchApp = { cmd ->
                                    showStartMenu = false
                                    onLaunchWindowsApp(cmd)
                                },
                                onLaunchWebApp = { shortcut ->
                                    showStartMenu = false
                                    when (val res = WineToolsLauncher.resolveWebAppLaunch(containerPrefixDir, shortcut)) {
                                        is WineToolsLauncher.WebAppLaunchResolution.Ready -> {
                                            onLaunchWindowsApp(res.guestCommand)
                                        }
                                        is WineToolsLauncher.WebAppLaunchResolution.InstallPromptRequired -> {
                                            pendingWebAppInstallPrompt = res.shortcut
                                        }
                                    }
                                },
                                onOpenWineTools = {
                                    showStartMenu = false
                                    showWineToolsSheet = true
                                },
                                onPinShortcut = { title, cmd ->
                                    scope.launch(Dispatchers.IO) {
                                        WineShortcutStore.pinShortcut(
                                            context.filesDir,
                                            activeVm.id,
                                            WineShortcutPin(
                                                id = "pin_${cmd.hashCode()}",
                                                title = title,
                                                guestCommand = cmd,
                                                sourceLabel = cmd
                                            )
                                        )
                                        pinnedRefreshTick++
                                    }
                                },
                                onUnpinShortcut = { pinId ->
                                    scope.launch(Dispatchers.IO) {
                                        WineShortcutStore.unpinShortcut(context.filesDir, activeVm.id, pinId)
                                        pinnedRefreshTick++
                                    }
                                },
                                onOpenTaskManager = {
                                    showStartMenu = false
                                    showTaskManagerSheet = true
                                },
                                onOpenFileBrowser = {
                                    showStartMenu = false
                                    showFileBrowserSheet = true
                                },
                                onOpenAudioSwitcher = {
                                    showStartMenu = false
                                    showAudioSwitcherSheet = true
                                },
                                onPinHomeShortcut = {
                                    showStartMenu = false
                                    onPinHomeShortcut()
                                },
                                onRefreshApps = {
                                    appsRefreshTick++
                                },
                                onRepairRegistry = {
                                    showStartMenu = false
                                    onRepairWineRegistry()
                                },
                                onOpenLogs = {
                                    showStartMenu = false
                                    showLogsView = true
                                },
                                onRestartPrefix = {
                                    showStartMenu = false
                                    onLaunchWindowsApp("wineboot -r")
                                },
                                onShutDown = {
                                    showStartMenu = false
                                    onStopWine()
                                },
                                onEditAppProfile = { guestCmd ->
                                    showStartMenu = false
                                    selectedProfileExeKey = WineAppProfileStore.normalizeExeKey(guestCmd)
                                    showAppProfilesSheet = true
                                },
                                onRunInSandbox = { guestCmd ->
                                    showStartMenu = false
                                    sandboxClipboardDraft = false
                                    sandboxOfflineDraft = false
                                    sandboxCopyFolderDraft = false
                                    sandboxLaunchTargetCmd = guestCmd.ifBlank { "explorer.exe" }
                                },
                                prefixDir = containerPrefixDir,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(start = 8.dp, bottom = 6.dp, end = 8.dp)
                            )
                        }
                    }

                    if (!isImmersiveFullscreen || showFullscreenTaskbar) {
                        WineDesktopTaskbar(
                            startMenuOpen = showStartMenu,
                            eraTheme = selectedEra,
                            mappedWindows = wineMappedWindows,
                            showSoftKeyboardBar = showSoftKeyboardBar,
                            cursorMode = cursorMode,
                            showLogsView = showLogsView,
                            audioMuted = audioMuted,
                            onToggleStartMenu = { showStartMenu = !showStartMenu },
                            onClickWindowPill = { win ->
                                showStartMenu = false
                                if (win.isMinimized || !win.isFocused) {
                                    onFocusWineWindow(win.windowId)
                                } else {
                                    onToggleMinimizeWineWindow(win.windowId)
                                }
                            },
                            onToggleMinimizeWindow = { win ->
                                onToggleMinimizeWineWindow(win.windowId)
                            },
                            onToggleMaximizeWindow = { win ->
                                onToggleMaximizeWineWindow(win.windowId)
                            },
                            onSnapWindowLeft = { win ->
                                onSnapWineWindowLeft(win.windowId)
                            },
                            onSnapWindowRight = { win ->
                                onSnapWineWindowRight(win.windowId)
                            },
                            onToggleAlwaysOnTop = { win ->
                                onToggleAlwaysOnTopWindow(win.windowId)
                            },
                            onTileAllWindows = onTileWineWindows,
                            onCascadeAllWindows = onCascadeWineWindows,
                            onMinimizeAllWindows = onMinimizeAllWineWindows,
                            onCloseWindow = { win ->
                                onCloseWineWindow(win.windowId)
                            },
                            onToggleKeyboard = { showSoftKeyboardBar = !showSoftKeyboardBar },
                            onToggleCursorMode = onToggleCursorMode,
                            onOpenLogs = {
                                showStartMenu = false
                                showLogsView = true
                            },
                            onToggleAudioMute = onToggleAudioMute
                        )
                    }
                }
            } else {
                // Dedicated Wine Runtime Readiness & Launch Panel (when stopped, starting, or missing components)
                WineRuntimeStatusPanel(
                    activeVm = activeVm,
                    processState = processState,
                    lastError = lastError,
                    consoleLogs = wineOnlyLogs,
                    readiness = readiness,
                    onLaunchWine = onLaunchWine,
                    onOpenRequiredLibraries = onOpenRequiredLibraries,
                    onOpenSoftwareCatalog = onOpenSoftwareCatalog,
                    onOpenLogs = { showLogsView = true }
                )
            }
        }

        // 3. Optional Soft Keyboard Direct-Typing Bar & Enhanced Desktop Quick-Keys for Wine Windows
        AnimatedVisibility(visible = showSoftKeyboardBar && !showLogsView) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(tokens.surfaceColor)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DesktopQuickKeysRow(
                    onSendKey = onSendKey,
                    onSendKeyWithModifiers = onSendKeyWithModifiers,
                    scope = scope,
                    autoFillUsername = activeWineAccount.username.takeIf { activeWineAccount.autoFillUsername },
                    onAutoFillUsername = { onTypeTextToWine(activeWineAccount.username) }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = keyboardDraft,
                        onValueChange = { keyboardDraft = it },
                        placeholder = { Text("Type text into Wine window...") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (keyboardDraft.isNotEmpty()) {
                                    onTypeTextToWine(keyboardDraft)
                                    keyboardDraft = ""
                                }
                                onSendKey(0xFF0D, true)
                                scope.launch {
                                    delay(40L)
                                    onSendKey(0xFF0D, false)
                                }
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("wine_viewer_keyboard_input")
                    )
                    FilledTonalButton(
                        onClick = {
                            if (keyboardDraft.isNotEmpty()) {
                                onTypeTextToWine(keyboardDraft)
                                keyboardDraft = ""
                            }
                        },
                        colors = snapVmTonalButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_viewer_send_text_btn")
                    ) {
                        Text("Send")
                    }
                }
            }
        }

        } // End outer Column (header + viewport + optional soft keyboard bar) — zero duplicate bottom action strip!

        if (showWindowsAppsSheet) {
            WindowsAppsQuickLaunchSheet(
                containerId = activeVm.id,
                installedApps = WINDOWS_DEFAULT_APPS,
                onLaunchApp = { appExe ->
                    showWindowsAppsSheet = false
                    onLaunchWindowsApp(appExe)
                },
                onOpenSoftwareCatalog = {
                    showWindowsAppsSheet = false
                    onOpenSoftwareCatalog()
                },
                onDismiss = { showWindowsAppsSheet = false }
            )
        }

        if (showTaskManagerSheet) {
            WineTaskManagerSheet(
                vm = activeVm,
                prefixDir = containerPrefixDir,
                mappedWindows = wineMappedWindows,
                onFocusWindow = { wid ->
                    showTaskManagerSheet = false
                    onFocusWineWindow(wid)
                },
                onToggleMinimizeWindow = onToggleMinimizeWineWindow,
                onCloseWindow = onCloseWineWindow,
                onRestartWineserver = onRestartWineserver,
                onLaunchTaskmgrExe = {
                    showTaskManagerSheet = false
                    onLaunchWindowsApp("taskmgr.exe")
                },
                onDismiss = { showTaskManagerSheet = false }
            )
        }

        if (showFileBrowserSheet) {
            WinePrefixFileBrowserSheet(
                vm = activeVm,
                filesDir = context.filesDir,
                prefixDir = containerPrefixDir,
                onRunInWine = { cmd ->
                    showFileBrowserSheet = false
                    onLaunchWindowsApp(cmd)
                },
                onPinnedChanged = { pinnedRefreshTick++ },
                onDismiss = { showFileBrowserSheet = false }
            )
        }

        if (showSnapshotsSheet) {
            WineSnapshotsAndCloneSheet(
                vm = activeVm,
                isContainerRunning = isRunning,
                filesDir = context.filesDir,
                prefixDir = containerPrefixDir,
                onStopBeforeRestore = onStopWine,
                onCloneContainer = onCloneContainer,
                onDismiss = { showSnapshotsSheet = false }
            )
        }

        if (showAppProfilesSheet) {
            WineAppProfilesSheet(
                vm = activeVm,
                filesDir = context.filesDir,
                prefixDir = containerPrefixDir,
                initialExeKey = selectedProfileExeKey,
                onDismiss = {
                    showAppProfilesSheet = false
                    selectedProfileExeKey = null
                }
            )
        }

        if (showAudioSwitcherSheet) {
            WineAudioQuickSwitcherSheet(
                vm = activeVm,
                currentConfig = readiness.config,
                audioMuted = audioMuted,
                onToggleMute = onToggleAudioMute,
                onApplyAudioSettings = { drv, rate, buf ->
                    onUpdateAudioSettings(drv, rate, buf)
                    configRefreshTick++
                },
                onLaunchAudioTest = {
                    showAudioSwitcherSheet = false
                    onLaunchWindowsApp("winecfg.exe")
                },
                onDismiss = { showAudioSwitcherSheet = false }
            )
        }

        if (showDxToolsSheet) {
            WineDxToolsAndFixesSheet(
                vm = activeVm,
                filesDir = context.filesDir,
                prefixDir = containerPrefixDir,
                onRunWineCommand = { cmd ->
                    showDxToolsSheet = false
                    onLaunchWindowsApp(cmd)
                },
                onOpenSoftwareCatalog = {
                    showDxToolsSheet = false
                    onOpenSoftwareCatalog()
                },
                onOpenBinariesTab = {
                    showDxToolsSheet = false
                    onOpenRequiredLibraries()
                },
                onConfigUpdated = { configRefreshTick++ },
                onDismiss = { showDxToolsSheet = false }
            )
        }

        if (showWineToolsSheet) {
            WineToolsPanelSheet(
                vm = activeVm,
                prefixDir = containerPrefixDir,
                isAdvancedMode = isAdvancedMode,
                isContainerRunning = isRunning,
                onRunWineCommand = { cmd ->
                    onLaunchWindowsApp(cmd)
                },
                onRunBackgroundCommand = { cmd ->
                    onRunWineBackgroundCmd(cmd)
                },
                onRestartExplorer = onRestartExplorer,
                onRepairRegistryAndDxdiagn = onRepairWineRegistry,
                onForceKillHungApps = onForceKillHungApps,
                onTestSound = onPlayTestSound,
                onDismiss = { showWineToolsSheet = false },
                onInstallRuntimePackage = onInstallRuntimePackage,
                onRunBrowserFixAll = onRunBrowserFixAll,
                onInstallWebCodecs = onInstallWebCodecs
            )
        }

        pendingWebAppInstallPrompt?.let { shortcut ->
            AlertDialog(
                onDismissRequest = { pendingWebAppInstallPrompt = null },
                title = {
                    Text(
                        text = "Install Firefox 115 ESR (Recommended for YouTube)?",
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = "No Windows browser is installed in '${activeVm.name}' yet. " +
                            "SnapVM can download Mozilla Firefox 115 ESR (x64) with YouTube VP9/H.264 & audio optimization, " +
                            "install it silently, and open ${shortcut.title} automatically."
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val targetUrl = shortcut.url
                            pendingWebAppInstallPrompt = null
                            onInstallFirefoxAndOpenUrl(targetUrl)
                        },
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("confirm_install_firefox_youtube_btn")
                    ) {
                        Text("Install & Open ${shortcut.title}")
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(
                            onClick = {
                                pendingWebAppInstallPrompt = null
                                onOpenSoftwareCatalog()
                            },
                            modifier = Modifier.testTag("open_software_catalog_for_browser_btn")
                        ) {
                            Text("All Browsers")
                        }
                        TextButton(
                            onClick = { pendingWebAppInstallPrompt = null },
                            modifier = Modifier.testTag("dismiss_install_firefox_youtube_btn")
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            )
        }

        // Snappy Floating Co-Pilot Orb — sits as a true overlay inside the outer Box (steals 0dp height!)
        var showSnappyViewerModal by remember { mutableStateOf(false) }
        val snappySettings by com.ruralerides.snapvm.engine.SnappyContextPacker.settings.collectAsState()
        remember { com.ruralerides.snapvm.engine.SnappyContextPacker.loadSettings(context) }
        val installerWindowTitle = remember(wineMappedWindows) {
            wineMappedWindows.firstOrNull { win ->
                val t = win.title.lowercase(Locale.ROOT)
                t.contains("setup") || t.contains("install") || t.contains("wizard") || t.contains("msiexec")
            }?.title
        }
        val taskbarVisibleNow = wineX11Frame != null && isRunning && !showLogsView &&
            (!isImmersiveFullscreen || showFullscreenTaskbar)
        SnappyFloatingCoPilotOverlay(
            enabled = snappySettings.floatingBubbleEnabled,
            hasCrashAlert = (lastExitCode != null && lastExitCode != 0) || !lastError.isNullOrBlank(),
            batteryTempC = batteryTempC,
            ramRssMb = telemetryRamRssMb,
            audioUnderruns = 0,
            activeInstallerWindowTitle = installerWindowTitle,
            onOpenSnappy = { showSnappyViewerModal = true },
            onHideBubble = {
                com.ruralerides.snapvm.engine.SnappyContextPacker.updateSettings(context) {
                    it.copy(floatingBubbleEnabled = false)
                }
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 6.dp, bottom = if (taskbarVisibleNow) 40.dp else 8.dp)
        )
        if (showSnappyViewerModal) {
            SnappyAssistantModalDialog(
                selectedVm = activeVm,
                activeGpuTier = null,
                recentLogLines = consoleLogs.takeLast(40).map { it.text },
                lastExitCode = lastExitCode,
                liveFps = wineLivePerfMetrics.fps,
                captureViewerBitmap = {
                    runCatching { wineX11Frame?.asAndroidBitmap() }.getOrNull()
                },
                onDismiss = { showSnappyViewerModal = false }
            )
        }

        sandboxLaunchTargetCmd?.let { rawTargetCmd ->
            val targetName = rawTargetCmd.trim().removeSurrounding("\"").replace('\\', '/').substringAfterLast('/').ifBlank { rawTargetCmd }
            AlertDialog(
                onDismissRequest = { if (!sandboxWorking) sandboxLaunchTargetCmd = null },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = Color(0xFFF59E0B)
                        )
                        Text("Run in Disposable Sandbox", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Clones '${activeVm.name}' into a throwaway prefix (<cacheDir>/sandbox_*) in ~2s via hardlinks. Host drives Z: and E: are unmounted so '$targetName' cannot access Android storage or other containers.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Clipboard Sync", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text("Off by default in Sandbox", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                            }
                            Switch(
                                checked = sandboxClipboardDraft,
                                onCheckedChange = { sandboxClipboardDraft = it },
                                modifier = Modifier.testTag("sandbox_toggle_clipboard")
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Offline Network Kill-Switch", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text("Blocks outbound internet & DNS inside sandbox", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                            }
                            Switch(
                                checked = sandboxOfflineDraft,
                                onCheckedChange = { sandboxOfflineDraft = it },
                                modifier = Modifier.testTag("sandbox_toggle_offline")
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Include Target App Folder", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text("Copy sibling DLLs for portable apps", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                            }
                            Switch(
                                checked = sandboxCopyFolderDraft,
                                onCheckedChange = { sandboxCopyFolderDraft = it },
                                modifier = Modifier.testTag("sandbox_toggle_folder")
                            )
                        }
                        sandboxFeedbackBanner?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFF59E0B)
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !sandboxWorking,
                        onClick = {
                            sandboxWorking = true
                            sandboxFeedbackBanner = null
                            scope.launch {
                                val basePrefix = File(context.filesDir, "wine_prefix_vm_${activeVm.id}")
                                val hostExe = WineEngineFutureGuard.resolveGuestPathToHostFile(rawTargetCmd, basePrefix)
                                val res = SandboxContainerManager.createSandboxSession(
                                    cacheDir = context.cacheDir,
                                    sourceContainerId = activeVm.id,
                                    sourcePrefixDir = basePrefix,
                                    targetHostExe = hostExe,
                                    fallbackGuestCommand = rawTargetCmd,
                                    options = SandboxContainerManager.SandboxOptions(
                                        clipboardSyncEnabled = sandboxClipboardDraft,
                                        offlineNetworkKillSwitch = sandboxOfflineDraft,
                                        copyTargetParentFolder = sandboxCopyFolderDraft
                                    )
                                )
                                sandboxWorking = false
                                if (res.success && res.session != null) {
                                    sandboxLaunchTargetCmd = null
                                    if (isRunning) {
                                        onStopWine()
                                    }
                                    onLaunchWine()
                                    onLaunchWindowsApp(res.session.targetGuestCommand)
                                } else {
                                    sandboxFeedbackBanner = res.message
                                }
                            }
                        },
                        modifier = Modifier.testTag("sandbox_confirm_launch_btn")
                    ) {
                        Text(if (sandboxWorking) "Cloning..." else "Launch Sandbox")
                    }
                },
                dismissButton = {
                    TextButton(
                        enabled = !sandboxWorking,
                        onClick = { sandboxLaunchTargetCmd = null }
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (showActiveSandboxDialog && isCurrentContainerSandboxed) {
            val activeSb = activeSandboxSession
            if (activeSb != null) {
                AlertDialog(
                    onDismissRequest = { showActiveSandboxDialog = false },
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Security, contentDescription = null, tint = Color(0xFFF59E0B))
                            Text("Disposable Sandbox Active")
                        }
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Session: ${activeSb.targetDisplayName} (${activeSb.sandboxPrefixDir.name})",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "• Host storage Z: & E: unmounted\n• Offline Kill-Switch: ${if (activeSb.options.offlineNetworkKillSwitch) "Enabled (Blocked)" else "Off"}\n• All changes auto-wipe when closed unless promoted.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Allow Clipboard Sync", style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = activeSb.options.clipboardSyncEnabled,
                                    onCheckedChange = { enabled ->
                                        SandboxContainerManager.updateActiveSandboxOptions { it.copy(clipboardSyncEnabled = enabled) }
                                    }
                                )
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showActiveSandboxDialog = false
                                onStopWine()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706)),
                            modifier = Modifier.testTag("sandbox_stop_and_wipe_btn")
                        ) {
                            Text("Stop & Exit Sandbox")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showActiveSandboxDialog = false }) {
                            Text("Keep Running")
                        }
                    }
                )
            }
        }

        pendingExitSandbox?.let { exitingSb ->
            AlertDialog(
                onDismissRequest = {
                    scope.launch { SandboxContainerManager.wipePendingSandbox() }
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = Color(0xFFF59E0B))
                        Text("Disposable Sandbox Closed")
                    }
                },
                text = {
                    Text(
                        text = "The isolated sandbox for '${exitingSb.targetDisplayName}' has stopped cleanly. Wipe all temporary files now, or promote this sandbox into a permanent SnapVM container?",
                        style = MaterialTheme.typography.bodySmall
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val promotedName = "${activeVm.name} (Promoted ${exitingSb.targetDisplayName.substringBeforeLast('.')})"
                            onCloneContainer(promotedName)
                        },
                        modifier = Modifier.testTag("sandbox_promote_permanent_btn")
                    ) {
                        Text("Promote to Permanent")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            scope.launch { SandboxContainerManager.wipePendingSandbox() }
                        },
                        modifier = Modifier.testTag("sandbox_wipe_now_btn")
                    ) {
                        Text("Wipe & Discard")
                    }
                }
            )
        }
    }
}

@Composable
private fun WineQuickControlsDropdown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    isImmersiveFullscreen: Boolean,
    showFullscreenTaskbar: Boolean,
    onToggleFullscreenTaskbar: () -> Unit,
    showGamepadOverlay: Boolean,
    onToggleGamepadOverlay: () -> Unit,
    showSoftKeyboardBar: Boolean,
    onToggleSoftKeyboardBar: () -> Unit,
    cursorMode: CursorInputMode,
    onToggleCursorMode: () -> Unit,
    capturePhysicalMouse: Boolean = true,
    onToggleCapturePhysicalMouse: () -> Unit = {},
    onRightClick: () -> Unit,
    onSendStartKey: () -> Unit,
    onSendAltTab: () -> Unit,
    onSendAltF4: () -> Unit,
    hudDisplayMode: PerfHudDisplayMode,
    onCycleHudMode: () -> Unit,
    scalingMode: ResolutionScalingMode,
    onCycleScalingMode: () -> Unit,
    isLandscapeWidescreen: Boolean,
    onToggleOrientation: () -> Unit,
    showLogsView: Boolean,
    onToggleLogsView: () -> Unit,
    isAdvancedMode: Boolean,
    onOpenApps: () -> Unit,
    onOpenWineTools: () -> Unit,
    onOpenTaskManager: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenAudio: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenDxFixes: () -> Unit,
    onOpenAppProfiles: () -> Unit,
    onOpenSoftwareCatalog: () -> Unit,
    onEnterPipMode: () -> Unit,
    onOpenPowerInspector: () -> Unit = {},
    onCaptureScreenshot: () -> Unit = {},
    autoFillUsername: String? = null,
    onAutoFillUsername: () -> Unit = {}
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss
    ) {
        DropdownMenuItem(
            text = { Text("Apps & GameHub") },
            leadingIcon = { Icon(Icons.Default.Apps, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onOpenApps() }
        )
        DropdownMenuItem(
            text = { Text(SnapVmUiCopy.wineToolsLabel(isAdvancedMode)) },
            leadingIcon = { Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onOpenWineTools() }
        )
        DropdownMenuItem(
            text = { Text(if (showGamepadOverlay) "Hide Touch Gamepad" else "Show Touch Gamepad") },
            leadingIcon = { Icon(Icons.Default.Gamepad, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onToggleGamepadOverlay() }
        )
        DropdownMenuItem(
            text = { Text(if (showSoftKeyboardBar) "Hide Keyboard Bar" else "Show Keyboard Bar") },
            leadingIcon = { Icon(Icons.Default.Keyboard, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onToggleSoftKeyboardBar() }
        )
        if (!autoFillUsername.isNullOrBlank()) {
            DropdownMenuItem(
                text = { Text("Fill User ($autoFillUsername)") },
                leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(18.dp)) },
                onClick = { onDismiss(); onAutoFillUsername() },
                modifier = Modifier.testTag("wine_viewer_autofill_user_menu_item")
            )
        }
        DropdownMenuItem(
            text = {
                Text(
                    if (cursorMode == CursorInputMode.DIRECT_TOUCH) {
                        "Input: Direct Touch (Tap to Trackpad)"
                    } else {
                        "Input: Trackpad (Tap to Direct Touch)"
                    }
                )
            },
            leadingIcon = {
                Icon(
                    if (cursorMode == CursorInputMode.DIRECT_TOUCH) Icons.Default.TouchApp else Icons.Default.Mouse,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = { onDismiss(); onToggleCursorMode() }
        )
        DropdownMenuItem(
            text = { Text("Send Right-Click") },
            leadingIcon = { Icon(Icons.Default.Mouse, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onRightClick() }
        )
        DropdownMenuItem(
            text = { Text(if (capturePhysicalMouse) "Capture Physical Mouse: ON" else "Capture Physical Mouse: OFF") },
            leadingIcon = { Icon(Icons.Default.Mouse, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onToggleCapturePhysicalMouse() },
            modifier = Modifier.testTag("wine_capture_physical_mouse_menu_item")
        )
        DropdownMenuItem(
            text = { Text("Keys: Start / Alt+Tab / Alt+F4") },
            leadingIcon = { Icon(Icons.Default.DesktopWindows, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onSendAltTab() }
        )
        DropdownMenuItem(
            text = { Text("Send Win Start Key") },
            onClick = { onDismiss(); onSendStartKey() }
        )
        DropdownMenuItem(
            text = { Text("Close Active App (Alt+F4)") },
            onClick = { onDismiss(); onSendAltF4() }
        )
        HorizontalDivider()
        if (isImmersiveFullscreen) {
            DropdownMenuItem(
                text = { Text(if (showFullscreenTaskbar) "Hide Bottom Taskbar" else "Show Bottom Taskbar") },
                leadingIcon = {
                    Icon(
                        if (showFullscreenTaskbar) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = { onDismiss(); onToggleFullscreenTaskbar() }
            )
        }
        DropdownMenuItem(
            text = {
                Text(
                    if (scalingMode == ResolutionScalingMode.STRETCH_FILL) "Display: Stretch Fill" else "Display: Fit Aspect"
                )
            },
            leadingIcon = { Icon(Icons.Default.Fullscreen, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onCycleScalingMode() }
        )
        DropdownMenuItem(
            text = { Text(if (isLandscapeWidescreen) "Switch to Portrait" else "Switch to Landscape") },
            leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onToggleOrientation() }
        )
        DropdownMenuItem(
            text = {
                Text(
                    when (hudDisplayMode) {
                        PerfHudDisplayMode.OFF -> "Perf HUD: Off"
                        PerfHudDisplayMode.COMPACT -> "Perf HUD: Compact FPS"
                        PerfHudDisplayMode.FULL -> "Perf HUD: Full"
                    }
                )
            },
            leadingIcon = { Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onCycleHudMode() }
        )
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text("Task Manager") },
            leadingIcon = { Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onOpenTaskManager() }
        )
        DropdownMenuItem(
            text = { Text("Files (C:\\)") },
            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onOpenFiles() }
        )
        DropdownMenuItem(
            text = { Text("DX & Fixes") },
            leadingIcon = { Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onOpenDxFixes() }
        )
        DropdownMenuItem(
            text = { Text("App Profiles") },
            leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onOpenAppProfiles() }
        )
        DropdownMenuItem(
            text = { Text("Audio Mixer") },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onOpenAudio() }
        )
        DropdownMenuItem(
            text = { Text("Backup & Clone") },
            leadingIcon = { Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onOpenBackup() }
        )
        DropdownMenuItem(
            text = { Text("Software Installer") },
            leadingIcon = { Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onOpenSoftwareCatalog() }
        )
        DropdownMenuItem(
            text = { Text(if (showLogsView) "Show Wine Desktop" else "Console Logs") },
            leadingIcon = { Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onToggleLogsView() }
        )
        DropdownMenuItem(
            text = { Text("Power Inspector (Reg/DLL/DPI)") },
            leadingIcon = { Icon(Icons.Default.DeveloperBoard, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onOpenPowerInspector() },
            modifier = Modifier.testTag("wine_menu_power_inspector")
        )
        DropdownMenuItem(
            text = { Text("Save PNG Screenshot") },
            leadingIcon = { Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onCaptureScreenshot() },
            modifier = Modifier.testTag("wine_menu_save_png")
        )
        DropdownMenuItem(
            text = { Text("Picture-in-Picture (PiP)") },
            leadingIcon = { Icon(Icons.Default.PictureInPictureAlt, contentDescription = null, modifier = Modifier.size(18.dp)) },
            onClick = { onDismiss(); onEnterPipMode() }
        )
    }
}

private data class WineViewerReadiness(
    val translatorReady: Boolean,
    val translatorLabel: String,
    val wineRuntimeReady: Boolean,
    val wineRuntimeName: String,
    val sysrootReady: Boolean,
    val sysrootDetail: String,
    val audioReady: Boolean,
    val audioDetail: String,
    val graphicsReady: Boolean,
    val graphicsDetail: String,
    val desktopReady: Boolean,
    val desktopDetail: String,
    val config: WineContainerConfig?
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WineRuntimeStatusPanel(
    activeVm: VirtualMachineEntity,
    processState: QemuProcessState,
    lastError: String?,
    consoleLogs: List<ConsoleLogLine>,
    readiness: WineViewerReadiness,
    onLaunchWine: () -> Unit,
    onOpenRequiredLibraries: () -> Unit,
    onOpenSoftwareCatalog: () -> Unit,
    onOpenLogs: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val allReady = readiness.translatorReady && readiness.wineRuntimeReady && readiness.sysrootReady
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(18.dp))
                .border(2.dp, Color(0xFF00E5FF), RoundedCornerShape(18.dp))
                .background(Color(0xFF080E1A)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_app_icon_fg),
                contentDescription = "SnapVM Studio App Icon",
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(18.dp))
            )
        }

        Text(
            text = "${activeVm.name} • Wine X11 Desktop",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Text(
            text = "Dedicated Android Bionic Vanilla Wine desktop with branded wallpaper, codecs, and SnapVM X11 :0",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF94A3B8)
        )

        // Component & Modules Readiness Checklist
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(tokens.nestedPanelShape())
                .background(Color(0xFF0E1627))
                .border(1.dp, Color(0xFF1E293B), tokens.nestedPanelShape())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "WINE RUNTIME COMPONENTS & MODULES",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF38BDF8)
            )
            WineReadinessRow(
                label = "x86_64 → ARM64 Translator (Box64 / FEX-Emu)",
                detail = readiness.translatorLabel,
                installed = readiness.translatorReady
            )
            val runtimeDisplayLabel = when {
                readiness.wineRuntimeName.contains("vanilla", ignoreCase = true) -> "Android Bionic Vanilla Wine (x86_64)"
                readiness.wineRuntimeName.contains("proton", ignoreCase = true) ->
                    ProtonRuntimeAuditor.resolveTrueRuntimeDisplayLabel(File(readiness.wineRuntimeName))
                        .takeIf { it != readiness.wineRuntimeName && !it.contains("Not Installed") }
                        ?: "Android Bionic Proton 11 / 10 (x86_64)"
                else -> "Android Bionic Wine (${readiness.wineRuntimeName})"
            }
            WineReadinessRow(
                label = runtimeDisplayLabel,
                detail = readiness.wineRuntimeName,
                installed = readiness.wineRuntimeReady
            )
            WineReadinessRow(
                label = "Android Bionic ARM64 Sysroot (X11 / Fontconfig / TLS)",
                detail = readiness.sysrootDetail,
                installed = readiness.sysrootReady
            )
            WineReadinessRow(
                label = "Multimedia Codecs & Drivers (PulseAudio, ALSA, ACM)",
                detail = readiness.audioDetail,
                installed = readiness.audioReady
            )
            WineReadinessRow(
                label = "Graphics & Display (Vulkan, Direct3D, X11)",
                detail = readiness.graphicsDetail,
                installed = readiness.graphicsReady
            )
            WineReadinessRow(
                label = "Desktop Prefix & Experience (Bradley Callison)",
                detail = readiness.desktopDetail,
                installed = readiness.desktopReady
            )
        }

        if (!readiness.sysrootReady) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFF59E0B).copy(alpha = 0.16f))
                    .border(1.dp, Color(0xFFF59E0B).copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(12.dp)
                    .testTag("wine_missing_sysroot_banner"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Android Bionic ARM64 Sysroot Required",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFBBF24)
                )
                Text(
                    text = "Install the Android Bionic ARM64 Sysroot pack in Wine → Binaries before launching so Box64 can wrap native ARM64 X11, FreeType, Fontconfig, and libpng libraries.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFFEF3C7)
                )
            }
        }
        if (!lastError.isNullOrBlank()) {
            val isVulkanLoaderError = lastError.contains("libvulkan.so.1", ignoreCase = true) ||
                lastError.contains("libvulkan.so", ignoreCase = true)
            var fixingLoader by remember { mutableStateOf(false) }
            var fixMessage by remember { mutableStateOf<String?>(null) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.16f))
                    .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Wine Runtime Status",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error
                )
                Text(
                    text = lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFFECACA)
                )
                if (isVulkanLoaderError) {
                    Spacer(modifier = Modifier.height(4.dp))
                    if (!fixMessage.isNullOrBlank()) {
                        Text(
                            text = fixMessage.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF34D399)
                        )
                    } else {
                        Button(
                            onClick = {
                                fixingLoader = true
                                scope.launch(Dispatchers.IO) {
                                    val r = VulkanLoaderManager.provisionKhronosLoader(context)
                                    withContext(Dispatchers.Main) {
                                        fixingLoader = false
                                        fixMessage = if (r.isSuccess) "Khronos Vulkan loader installed! You can now start the container." else "Fix failed: ${r.exceptionOrNull()?.message}"
                                    }
                                }
                            },
                            enabled = !fixingLoader,
                            colors = snapVmPrimaryButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .testTag("fix_vulkan_loader_button")
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (fixingLoader) "Fixing Vulkan Loader..." else "Fix Vulkan Loader Now")
                        }
                    }
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!allReady) {
                Button(
                    onClick = onOpenRequiredLibraries,
                    colors = snapVmPrimaryButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_viewer_install_libs_btn")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open Wine Binaries")
                }
            }
            FilledTonalButton(
                onClick = onLaunchWine,
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_viewer_panel_launch_btn")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (processState == QemuProcessState.STARTING) "Starting Wine..." else "Launch Wine Desktop")
            }
            OutlinedButton(
                onClick = onOpenSoftwareCatalog,
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_viewer_panel_software_btn")
            ) {
                Icon(Icons.Default.Apps, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Windows Apps")
            }
            OutlinedButton(
                onClick = onOpenLogs,
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_viewer_panel_logs_btn")
            ) {
                Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Wine Logs (${consoleLogs.size})")
            }
        }

        // Compact Recent Wine Output Preview
        val recentLogs = consoleLogs.takeLast(8)
        if (recentLogs.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0B1120))
                    .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(12.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "LIVE WINE / X11 OUTPUT",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF34D399)
                )
                recentLogs.forEach { entry ->
                    Text(
                        text = "[${entry.stream}] ${entry.text}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        ),
                        color = if (entry.stream == "STDERR") Color(0xFFFCA5A5) else Color(0xFFCBD5E1),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun WineLogsPanel(
    consoleLogs: List<ConsoleLogLine>,
    lastError: String?,
    copiedNotice: Boolean,
    onCopyLogs: () -> Unit,
    onClearLogs: () -> Unit,
    onBackToDesktop: () -> Unit
) {
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hideHarmlessNoise by remember { mutableStateOf(true) }
    var selectedCategory by remember { mutableStateOf(TraceCategory.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    val filteredLogs = remember(consoleLogs, selectedCategory, hideHarmlessNoise, searchQuery) {
        ConsoleTraceFilter.filterLogs(
            logs = consoleLogs,
            category = selectedCategory,
            hideNoise = hideHarmlessNoise,
            query = searchQuery
        )
    }
    val wineHealth = remember(consoleLogs, lastError) {
        ConsoleTraceFilter.computeWineHealthReport(consoleLogs, lastError)
    }
    LaunchedEffect(filteredLogs.size) {
        if (filteredLogs.isNotEmpty()) {
            runCatching { listState.scrollToItem(filteredLogs.lastIndex) }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Wine / Box64 / X11 Console",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF34D399),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onCopyLogs,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("wine_logs_copy_btn")
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy Wine Logs", tint = Color(0xFF38BDF8))
                }
                IconButton(
                    onClick = onClearLogs,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("wine_logs_clear_btn")
                ) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = "Clear Wine Logs", tint = Color(0xFF94A3B8))
                }
                OutlinedButton(
                    onClick = onBackToDesktop,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_logs_back_to_desktop_btn")
                ) {
                    Text("Desktop", maxLines = 1)
                }
            }
        }
        val healthColor = when (wineHealth.severity) {
            HealthSeverity.HEALTHY -> Color(0xFF34D399)
            HealthSeverity.WARNING -> Color(0xFFFBBF24)
            HealthSeverity.ISSUE -> MaterialTheme.colorScheme.error
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = healthColor.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, healthColor.copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wine_health_check_card")
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "${wineHealth.title} • ${wineHealth.summary}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = healthColor
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    wineHealth.checks.forEach { chk ->
                        Text(
                            text = "${if (chk.passed) "✓" else "✗"} ${chk.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (chk.passed) Color(0xFFCBD5E1) else MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(
                TraceCategory.ALL,
                TraceCategory.ERRORS,
                TraceCategory.X11_DISPLAY,
                TraceCategory.VULKAN_GPU,
                TraceCategory.AUDIO_DISK
            ).forEach { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = {
                        Text(
                            text = cat.label,
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    modifier = Modifier.testTag("wine_trace_filter_${cat.name.lowercase(Locale.ROOT)}")
                )
            }
            FilterChip(
                selected = hideHarmlessNoise,
                onClick = { hideHarmlessNoise = !hideHarmlessNoise },
                label = {
                    Text(
                        text = if (hideHarmlessNoise) "Hide Harmless Wine Noise (On)" else "Hide Harmless Wine Noise (Off)",
                        style = MaterialTheme.typography.labelSmall
                    )
                },
                modifier = Modifier.testTag("wine_logs_hide_noise_chip")
            )
        }
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            singleLine = true,
            label = { Text("Filter traces (e.g. winex11, vulkan, WM_NCCREATE)") },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear trace search")
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wine_logs_search_input")
        )
        val hiddenCount = (consoleLogs.size - filteredLogs.size).coerceAtLeast(0)
        if (hiddenCount > 0) {
            Text(
                text = "Showing ${filteredLogs.size}/${consoleLogs.size} lines ($hiddenCount filtered; full log copied)",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF94A3B8)
            )
        }
        if (copiedNotice) {
            Text(
                text = "Copied Wine diagnostic logs to clipboard.",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF34D399)
            )
        }
        if (!lastError.isNullOrBlank()) {
            val isVulkanLoaderError = lastError.contains("libvulkan.so.1", ignoreCase = true) ||
                lastError.contains("libvulkan.so", ignoreCase = true)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "[ERROR] $lastError",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f)
                )
                if (isVulkanLoaderError) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                VulkanLoaderManager.provisionKhronosLoader(context)
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .testTag("fix_vulkan_loader_logs_button")
                    ) {
                        Text("Fix Vulkan Loader Now", fontSize = 12.sp)
                    }
                }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF0A0F1D))
                .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (filteredLogs.isEmpty()) {
                item {
                    Text(
                        text = "No Wine output captured yet. Launch the Wine container to stream Box64/FEX & X11 logs.",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = Color(0xFF64748B)
                    )
                }
            } else {
                itemsIndexed(filteredLogs, key = { index, entry -> "${index}_${entry.timestamp}_${entry.stream}" }) { _, entry ->
                    Text(
                        text = "[${entry.stream}] ${entry.text}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        ),
                        color = when (entry.stream) {
                            "STDERR" -> Color(0xFFFCA5A5)
                            "CMD" -> Color(0xFF38BDF8)
                            else -> Color(0xFFE2E8F0)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun WineReadinessRow(
    label: String,
    detail: String,
    installed: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (installed) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                contentDescription = if (installed) "Installed" else "Missing",
                tint = if (installed) Color(0xFF10B981) else Color(0xFFF59E0B),
                modifier = Modifier.size(18.dp)
            )
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (installed) Color(0xFF34D399) else Color(0xFFFBBF24)
                )
            }
        }
    }
}

private data class RectF(val left: Float, val top: Float, val width: Float, val height: Float)

private fun computeDestinationRect(
    canvasSize: IntSize,
    frameWidth: Int,
    frameHeight: Int,
    scalingMode: ResolutionScalingMode
): RectF {
    if (canvasSize.width <= 0 || canvasSize.height <= 0 || frameWidth <= 0 || frameHeight <= 0) {
        return RectF(0f, 0f, canvasSize.width.toFloat(), canvasSize.height.toFloat())
    }
    if (scalingMode == ResolutionScalingMode.STRETCH_FILL) {
        return RectF(0f, 0f, canvasSize.width.toFloat(), canvasSize.height.toFloat())
    }
    val viewW = canvasSize.width.toFloat()
    val viewH = canvasSize.height.toFloat()
    val srcAspect = frameWidth.toFloat() / frameHeight.toFloat()
    val viewAspect = viewW / viewH
    return if (viewAspect > srcAspect) {
        val h = viewH
        val w = h * srcAspect
        RectF((viewW - w) / 2f, 0f, w, h)
    } else {
        val w = viewW
        val h = w / srcAspect
        RectF(0f, (viewH - h) / 2f, w, h)
    }
}

private fun mapTouchToWineCoords(
    touch: Offset,
    canvasSize: IntSize,
    frameWidth: Int,
    frameHeight: Int,
    scalingMode: ResolutionScalingMode
): Pair<Int, Int> {
    val dest = computeDestinationRect(canvasSize, frameWidth, frameHeight, scalingMode)
    val normX = ((touch.x - dest.left) / dest.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val normY = ((touch.y - dest.top) / dest.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
    return (normX * (frameWidth - 1)).toInt().coerceIn(0, frameWidth - 1) to
        (normY * (frameHeight - 1)).toInt().coerceIn(0, frameHeight - 1)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawWindowsArrowCursor(tip: Offset) {
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(tip.x, tip.y + 24f)
        lineTo(tip.x + 7f, tip.y + 18f)
        lineTo(tip.x + 13f, tip.y + 26f)
        lineTo(tip.x + 16f, tip.y + 24f)
        lineTo(tip.x + 10f, tip.y + 16f)
        lineTo(tip.x + 18f, tip.y + 16f)
        close()
    }
    drawPath(path, color = Color.Black, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5f))
    drawPath(path, color = Color.White, style = androidx.compose.ui.graphics.drawscope.Fill)
}

private data class QuadF(
    val a: Float,
    val b: Float,
    val c: Float,
    val d: Float
)

private fun filterWineOnlyLogs(logs: List<ConsoleLogLine>): List<ConsoleLogLine> {
    if (logs.isEmpty()) return emptyList()
    return logs.filter { entry ->
        if (entry.stream.equals("PREFLIGHT", ignoreCase = true)) return@filter false
        if (entry.stream.equals("CMD", ignoreCase = true)) return@filter true
        val lower = entry.text.lowercase()
        val mentionsWineStack = lower.contains("wine") ||
            lower.contains("box64") ||
            lower.contains("fex") ||
            lower.contains("x11") ||
            lower.contains("dxvk") ||
            lower.contains("winlator") ||
            lower.contains("turnip") ||
            lower.contains("vkd3d") ||
            lower.contains("sysroot") ||
            lower.contains("wow64") ||
            lower.contains("proton") ||
            lower.contains("bionic") ||
            lower.contains("[exit]") ||
            lower.contains("[exec-err]") ||
            lower.contains("ld_library_path=") ||
            lower.contains("fontconfig_file=") ||
            lower.contains("display=")
        if (mentionsWineStack) return@filter true
        val isQemuNoise = lower.contains("[preflight]") ||
            lower.contains("nativelibrarydir:") ||
            lower.contains("qemu capabilities") ||
            lower.contains("virgl 3d server") ||
            lower.contains("libqemu-system") ||
            lower.contains("qemu-img") ||
            lower.contains("qemu-system") ||
            lower.contains("edk2") ||
            lower.contains("seabios") ||
            lower.contains("aavmf") ||
            lower.contains("ovmf") ||
            lower.contains("qmp") ||
            lower.contains("vnc") ||
            lower.contains("virtio") ||
            lower.contains("microdroid") ||
            lower.contains("avf ") ||
            lower.contains("/dev/kvm")
        if (entry.stream.equals("STDERR", ignoreCase = true) ||
            entry.stream.equals("STDOUT", ignoreCase = true)
        ) {
            return@filter !isQemuNoise
        }
        !isQemuNoise
    }
}

data class WindowsAppQuickLaunchItem(
    val title: String,
    val subtitle: String,
    val executable: String,
    val category: String,
    val iconEmoji: String
)

val WINDOWS_DEFAULT_APPS: List<WindowsAppQuickLaunchItem> =
    WineBuiltinExeCatalog.ALL_EXES.map { spec ->
        WindowsAppQuickLaunchItem(
            title = spec.title,
            subtitle = spec.subtitle,
            executable = spec.command,
            category = spec.category,
            iconEmoji = spec.iconEmoji
        )
    }

data class WindowsThemeQuickItem(
    val id: String,
    val name: String,
    val era: String,
    val primaryColor: Color,
    val accentColor: Color,
    val regFileName: String,
    val iconEmoji: String
)

val WINDOWS_THEMES_LIST: List<WindowsThemeQuickItem> = listOf(
    WindowsThemeQuickItem("WIN_95", "Windows 95", "Classic Teal & 3D Grey", Color(0xFF008080), Color(0xFFC0C0C0), "theme_win_95.reg", "🪟"),
    WindowsThemeQuickItem("WIN_98", "Windows 98 SE", "Cerulean Gradient & Grey", Color(0xFF1084D0), Color(0xFF008080), "theme_win_98.reg", "🪟"),
    WindowsThemeQuickItem("WIN_2000", "Windows 2000", "Classic Cobalt & 3D Grey", Color(0xFF0A246A), Color(0xFFD4D0C8), "theme_win_2000.reg", "🪟"),
    WindowsThemeQuickItem("WIN_XP", "Windows XP", "Luna Royal Blue & Cream", Color(0xFF0054E3), Color(0xFFECE9D8), "theme_win_xp.reg", "🪟"),
    WindowsThemeQuickItem("WIN_7", "Windows 7", "Aero Sky Glass", Color(0xFF5B9BD5), Color(0xFFA8DCFF), "theme_win_7.reg", "🪟"),
    WindowsThemeQuickItem("WIN_8", "Windows 8.1", "Amber Gold Flat Metro", Color(0xFFDFAC4C), Color(0xFFC75050), "theme_win_8.reg", "🪟"),
    WindowsThemeQuickItem("WIN_10", "Windows 10", "Fluent Dark Acrylic", Color(0xFF0078D4), Color(0xFF2B2B2B), "theme_win_10.reg", "🪟"),
    WindowsThemeQuickItem("WIN_11", "Windows 11", "Mica Dark & Cyan Bloom", Color(0xFF60CDFF), Color(0xFF202020), "theme_win_11.reg", "🪟"),
    WindowsThemeQuickItem("SNAPVM_CYBER", "SnapVM Cyber", "Obsidian & Electric Cyan", Color(0xFF00E5FF), Color(0xFF0A0E17), "theme_snapvm_cyber.reg", "⚡"),
    WindowsThemeQuickItem("SNAPVM_EMERALD_PRO", "Emerald Pro", "Slate & Studio Emerald", Color(0xFF10B981), Color(0xFF0C121A), "theme_snapvm_emerald_pro.reg", "🌿"),
    WindowsThemeQuickItem("SNAPVM_ARENA_GAMING", "Arena Gaming", "Carbon Neon Violet", Color(0xFF38BDF8), Color(0xFF7C3AED), "theme_snapvm_arena_gaming.reg", "🎮")
)

data class ExtremePatchItem(
    val title: String,
    val subtitle: String,
    val command: String,
    val badge: String,
    val iconEmoji: String
)

val EXTREME_PATCHES: List<ExtremePatchItem> = listOf(
    ExtremePatchItem(
        title = "⚙️ Wine Configuration (winecfg)",
        subtitle = "Configure Windows version, DPI scaling, virtual desktop, audio & DLL overrides live",
        command = "winecfg.exe",
        badge = "Live Config",
        iconEmoji = "⚙️"
    ),
    ExtremePatchItem(
        title = "🎮 DirectX Diagnostics (dxdiag)",
        subtitle = "Inspect live Direct3D, Vulkan/DXVK adapter & audio driver capabilities",
        command = "dxdiag.exe",
        badge = "DirectX",
        iconEmoji = "🎮"
    ),
    ExtremePatchItem(
        title = "🖥️ Display & Theme Settings",
        subtitle = "Open Windows Display Control Panel to inspect active desktop resolution & theme",
        command = "control.exe desk.cpl",
        badge = "Display",
        iconEmoji = "🖥️"
    ),
    ExtremePatchItem(
        title = "💻 Interactive Wine Shell (cmd.exe)",
        subtitle = "Open an interactive Windows Command Prompt inside the active Wine desktop",
        command = "cmd.exe /k ver",
        badge = "Terminal",
        iconEmoji = "💻"
    ),
    ExtremePatchItem(
        title = "🕹️ DirectInput & XInput Sync",
        subtitle = "Calibrate WineBus virtual gamepad & inspect live controller inputs",
        command = "control.exe joy.cpl",
        badge = "Controls",
        iconEmoji = "🕹️"
    ),
    ExtremePatchItem(
        title = "📊 High-Priority Process Manager",
        subtitle = "Wine Task Manager to monitor running Windows processes & thread priorities",
        command = "taskmgr.exe",
        badge = "Priorities",
        iconEmoji = "📊"
    ),
    ExtremePatchItem(
        title = "📝 Export dxdiag Report (C:\\dxdiag_report.txt)",
        subtitle = "Run dxdiag.exe /t to generate a real DirectX system & driver report parsed by SnapVM",
        command = "dxdiag.exe /t C:\\dxdiag_report.txt",
        badge = "DX Report",
        iconEmoji = "📝"
    ),
    ExtremePatchItem(
        title = "🖥️ DirectX GPU & VRAM WMI Probe",
        subtitle = "Query active Windows video controller name, VRAM budget & driver version via WMIC",
        command = "cmd.exe /k wmic path win32_VideoController get Name,AdapterRAM,DriverVersion",
        badge = "GPU Probe",
        iconEmoji = "🖥️"
    ),
    ExtremePatchItem(
        title = "🔊 Sound & Audio Devices (mmsys.cpl)",
        subtitle = "Inspect active Wine audio endpoints, output devices & ALSA/Pulse/AAudio routing",
        command = "control.exe mmsys.cpl",
        badge = "Audio",
        iconEmoji = "🔊"
    ),
    ExtremePatchItem(
        title = "🗂️ Registry Editor (regedit.exe)",
        subtitle = "Open Wine Registry Editor to inspect Direct3D, DLL overrides & installed app keys",
        command = "regedit.exe",
        badge = "Registry",
        iconEmoji = "🗂️"
    ),
    ExtremePatchItem(
        title = "🔄 Refresh Wine Prefix (wineboot -u)",
        subtitle = "Re-sync Wine system DLLs, registry hives & shell folders without wiping installed apps",
        command = "wineboot.exe -u",
        badge = "Repair",
        iconEmoji = "🔄"
    )
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun WindowsAppsQuickLaunchSheet(
    containerId: Int = 0,
    installedApps: List<WindowsAppQuickLaunchItem>,
    onLaunchApp: (String) -> Unit,
    onOpenSoftwareCatalog: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    var customExeDraft by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var appliedThemeName by remember { mutableStateOf<String?>(null) }
    var appliedPatchName by remember { mutableStateOf<String?>(null) }
    val recentCmds = remember(containerId) {
        if (containerId > 0) SnappyVmFeaturePack.loadWineCmdHistory(context.filesDir, containerId) else emptyList()
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val categories = remember(installedApps) {
        listOf("All") + installedApps.map { it.category }.distinct()
    }

    val filteredApps = remember(installedApps, selectedCategory) {
        if (selectedCategory == null || selectedCategory == "All") installedApps
        else installedApps.filter { it.category == selectedCategory }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.surfaceColor,
        tonalElevation = 6.dp,
        modifier = Modifier.testTag("wine_apps_quick_launch_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Windows Applications & GameHub",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "1-tap launcher for system tools, Control Panel applets & custom EXEs",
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
                        text = "Live Wine",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF34D399),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Custom EXE Launcher Card
            Surface(
                shape = tokens.nestedPanelShape(),
                color = tokens.cardContainerColor,
                border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Run Custom Windows File (.exe / .msi / .bat / .cpl / .reg / .vbs / .hta / .dll)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.primaryAccent
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = customExeDraft,
                            onValueChange = { customExeDraft = it },
                            placeholder = { Text("e.g. D:\\setup.msi, E:\\app.exe, joy.cpl, patch.reg") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("wine_custom_exe_input")
                        )
                        FilledTonalButton(
                            onClick = {
                                if (customExeDraft.isNotBlank()) {
                                    onLaunchApp(customExeDraft.trim())
                                }
                            },
                            colors = snapVmTonalButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("wine_custom_exe_run_btn")
                        ) {
                            Text("Run")
                        }
                    }
                    if (recentCmds.isNotEmpty()) {
                        Text(
                            text = "Recent Commands",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = tokens.textSecondary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            recentCmds.take(6).forEach { cmd ->
                                FilterChip(
                                    selected = false,
                                    onClick = { onLaunchApp(cmd) },
                                    label = { Text(cmd, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, false),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Software Catalog Banner
            Surface(
                shape = tokens.nestedPanelShape(),
                color = Color(0x1F38BDF8),
                border = BorderStroke(1.dp, Color(0x5538BDF8)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenSoftwareCatalog() }
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "🛒", fontSize = 24.sp)
                        Column {
                            Text(
                                text = "Curated Windows Software Catalog",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF38BDF8)
                            )
                            Text(
                                text = "Foobar2000, IrfanView, GZDoom, OpenTTD, Steam, PuTTY, WinSCP, 7-Zip & VLC",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary
                            )
                        }
                    }
                    FilledTonalButton(
                        onClick = onOpenSoftwareCatalog,
                        colors = snapVmTonalButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Browse")
                    }
                }
            }

            // ── Windows Desktop Themes Quick-Switcher (Win 95 to 11) ──
            Surface(
                shape = tokens.nestedPanelShape(),
                color = tokens.cardContainerColor,
                border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "🪟 Windows Desktop Themes & Metrics",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "1-tap live switch: Win 95, 98, 2000, XP, 7, 8, 10, 11 & SnapVM",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary
                            )
                        }
                        if (appliedThemeName != null) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0x2210B981),
                                border = BorderStroke(1.dp, Color(0x6610B981))
                            ) {
                                Text(
                                    text = "Active: $appliedThemeName",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF34D399),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    // Themes Horizontal Scroll Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        WINDOWS_THEMES_LIST.forEach { theme ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = tokens.elevatedSurfaceColor,
                                border = BorderStroke(1.dp, theme.primaryColor.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .clickable {
                                        appliedThemeName = theme.name
                                        val matchedEra = when (theme.id) {
                                            "WIN_95", "WIN_98" -> SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC
                                            "WIN_2000" -> SnapVmWindowDecorator.WindowsEraTheme.XP_CLASSIC
                                            "WIN_XP" -> SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_BLUE
                                            "WIN_7" -> SnapVmWindowDecorator.WindowsEraTheme.WIN7_AERO
                                            "WIN_8" -> SnapVmWindowDecorator.WindowsEraTheme.WIN81_METRO
                                            "WIN_10" -> SnapVmWindowDecorator.WindowsEraTheme.WIN10_DARK
                                            "WIN_11", "SNAPVM_CYBER", "SNAPVM_EMERALD_PRO", "SNAPVM_ARENA_GAMING" -> SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_DARK
                                            else -> SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_DARK
                                        }
                                        SnapVmWindowDecorator.saveSelectedEra(context, matchedEra)
                                        com.ruralerides.snapvm.engine.WineContainerProcessManager.setWineEraTheme(matchedEra)
                                        onLaunchApp("regedit.exe /S C:\\SnapVM_Software\\${theme.regFileName}")
                                    }
                                    .heightIn(min = 52.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(theme.primaryColor)
                                            .border(1.dp, theme.accentColor, CircleShape)
                                    )
                                    Column {
                                        Text(
                                            text = theme.name,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = tokens.textPrimary
                                        )
                                        Text(
                                            text = theme.era,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── Extreme Performance Patches (Winlator Cmod / Mobox) ──
            Surface(
                shape = tokens.nestedPanelShape(),
                color = tokens.cardContainerColor,
                border = BorderStroke(1.dp, Color(0x55F59E0B)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "⚡ Extreme Performance Patches",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFFBBF24)
                                )
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = Color(0x22F59E0B)
                                ) {
                                    Text(
                                        text = "Cmod / Mobox",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFFBBF24),
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "Instant JIT tuning, 3GB LAA memory, DXVK async & stutter fixes",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary
                            )
                        }
                        if (appliedPatchName != null) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0x2210B981),
                                border = BorderStroke(1.dp, Color(0x6610B981))
                            ) {
                                Text(
                                    text = "Boosted!",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF34D399),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    // Patches Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EXTREME_PATCHES.forEach { patch ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = tokens.elevatedSurfaceColor,
                                border = BorderStroke(1.dp, Color(0x44F59E0B)),
                                modifier = Modifier
                                    .clickable {
                                        appliedPatchName = patch.title
                                        onLaunchApp(patch.command)
                                    }
                                    .heightIn(min = 48.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(text = patch.iconEmoji, fontSize = 16.sp)
                                    Column {
                                        Text(
                                            text = patch.title,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = tokens.textPrimary
                                        )
                                        Text(
                                            text = patch.badge,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFFFBBF24)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Category Filter Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                categories.forEach { cat ->
                    val isSelected = (selectedCategory == null && cat == "All") || (selectedCategory == cat)
                    Surface(
                        shape = RoundedCornerShape(99.dp),
                        color = if (isSelected) tokens.primaryAccent else tokens.cardContainerColor,
                        border = BorderStroke(1.dp, if (isSelected) tokens.primaryAccent else tokens.borderColor.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .clickable { selectedCategory = if (cat == "All") null else cat }
                            .heightIn(min = 36.dp)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = cat,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) Color.Black else tokens.textPrimary
                            )
                        }
                    }
                }
            }

            Text(
                text = "Windows Applications (${filteredApps.size})",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )

            // App Cards
            filteredApps.forEach { app ->
                Surface(
                    shape = tokens.nestedPanelShape(),
                    color = tokens.cardContainerColor,
                    border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onLaunchApp(app.executable) }
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = app.iconEmoji, fontSize = 22.sp)
                            Column {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = app.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.textPrimary
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = Color(0x2238BDF8)
                                    ) {
                                        Text(
                                            text = app.category,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF38BDF8),
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = app.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        FilledTonalButton(
                            onClick = { onLaunchApp(app.executable) },
                            colors = snapVmTonalButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("wine_launch_app_${app.executable.substringBefore('.').replace(' ', '_').lowercase()}")
                        ) {
                            Text("Launch")
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun DesktopQuickKeysRow(
    onSendKey: (keysym: Int, down: Boolean) -> Unit,
    onSendKeyWithModifiers: (keysym: Int, ctrl: Boolean, alt: Boolean, shift: Boolean, superWin: Boolean) -> Unit,
    scope: kotlinx.coroutines.CoroutineScope,
    autoFillUsername: String? = null,
    onAutoFillUsername: () -> Unit = {}
) {
    fun pulse(keysym: Int) {
        scope.launch {
            onSendKey(keysym, true)
            delay(35L)
            onSendKey(keysym, false)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!autoFillUsername.isNullOrBlank()) {
            DesktopKeyChip(
                label = "Fill: $autoFillUsername",
                onClick = onAutoFillUsername,
                testTag = "wine_viewer_autofill_user_chip"
            )
        }
        DesktopKeyChip("ESC", { pulse(0xFF1B) })
        DesktopKeyChip("TAB", { pulse(0xFF09) })
        DesktopKeyChip("WIN", { onSendKeyWithModifiers(0xFFEB, false, false, false, true) })
        DesktopKeyChip("ALT", { pulse(0xFFE9) })
        DesktopKeyChip("CTRL", { pulse(0xFFE3) })
        DesktopKeyChip("SHIFT", { pulse(0xFFE1) })
        DesktopKeyChip("ENTER", { pulse(0xFF0D) })
        DesktopKeyChip("BKSP", { pulse(0xFF08) })
        DesktopKeyChip("DEL", { pulse(0xFFFF) })
        DesktopKeyChip("SPACE", { pulse(0x0020) })
        DesktopKeyChip("↑", { pulse(0xFF52) })
        DesktopKeyChip("↓", { pulse(0xFF54) })
        DesktopKeyChip("←", { pulse(0xFF51) })
        DesktopKeyChip("→", { pulse(0xFF53) })
        DesktopKeyChip("Ctrl+C", { onSendKeyWithModifiers(0x0063, true, false, false, false) })
        DesktopKeyChip("Ctrl+V", { onSendKeyWithModifiers(0x0076, true, false, false, false) })
        DesktopKeyChip("Ctrl+Z", { onSendKeyWithModifiers(0x007A, true, false, false, false) })
        DesktopKeyChip("Ctrl+A", { onSendKeyWithModifiers(0x0061, true, false, false, false) })
        DesktopKeyChip("Alt+F4", { onSendKeyWithModifiers(0xFFC1, false, true, false, false) })
        DesktopKeyChip("Alt+Tab", { onSendKeyWithModifiers(0xFF09, false, true, false, false) })
        DesktopKeyChip("F1", { pulse(0xFFBE) })
        DesktopKeyChip("F5", { pulse(0xFFC2) })
        DesktopKeyChip("F11", { pulse(0xFFC8) })
    }
}

@Composable
private fun DesktopKeyChip(
    label: String,
    onClick: () -> Unit,
    testTag: String? = null
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = Color(0xFF1E293B),
        border = BorderStroke(1.dp, Color(0xFF334155)),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clickable(onClick = onClick)
            .heightIn(min = 36.dp)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFE2E8F0)
            )
        }
    }
}

private data class StartMenuBuiltinApp(
    val title: String,
    val command: String,
    val emoji: String
)

private data class StartMenuDiscoveredApp(
    val title: String,
    val guestCommand: String,
    val sourceLabel: String
)

private val START_MENU_BUILTIN_APPS: List<StartMenuBuiltinApp> =
    WineBuiltinExeCatalog.ALL_EXES
        .filter { it.pinToStartMenu }
        .map { StartMenuBuiltinApp(it.title, it.command, it.iconEmoji) }

private fun scanDownloadedWineInstallers(prefixDir: File): List<StartMenuDiscoveredApp> {
    val snapVmAppsDir = File(prefixDir, "drive_c/SnapVM_Apps")
    if (!snapVmAppsDir.isDirectory) return emptyList()
    return snapVmAppsDir.listFiles()
        ?.filter { file ->
            file.isFile && file.length() > 0L &&
                file.extension.lowercase(Locale.ROOT) in setOf("exe", "msi")
        }
        ?.sortedBy { it.name.lowercase(Locale.ROOT) }
        ?.map { file ->
            val ext = file.extension.lowercase(Locale.ROOT)
            val guestCmd = if (ext == "msi") {
                "msiexec.exe /i E:\\${file.name}"
            } else {
                "E:\\${file.name}"
            }
            val cleanTitle = file.nameWithoutExtension.replace('_', ' ').trim().ifBlank { file.name }
            StartMenuDiscoveredApp(
                title = cleanTitle,
                guestCommand = guestCmd,
                sourceLabel = "E:\\${file.name} • .${ext.uppercase(Locale.ROOT)}"
            )
        }
        .orEmpty()
}

private fun scanInstalledWineStartMenuApps(prefixDir: File): List<StartMenuDiscoveredApp> {
    val driveC = File(prefixDir, "drive_c")
    if (!driveC.isDirectory) return emptyList()
    val results = LinkedHashMap<String, StartMenuDiscoveredApp>()

    fun isLaunchableBinary(file: File): Boolean {
        if (!file.isFile) return false
        val low = file.name.lowercase(Locale.ROOT)
        val ext = file.extension.lowercase(Locale.ROOT)
        if (!WineFileExtensionRegistry.isStartMenuLaunchableExtension(ext)) return false
        if (low.startsWith("unins") || low == "uninstall.exe") return false
        return true
    }

    fun addCandidate(file: File, guestPath: String, sourceLabel: String) {
        val key = guestPath.lowercase(Locale.ROOT)
        if (!results.containsKey(key)) {
            val cleanTitle = file.nameWithoutExtension.replace('_', ' ').trim().ifBlank { file.name }
            val extBadge = file.extension.uppercase(Locale.ROOT)
            results[key] = StartMenuDiscoveredApp(
                title = cleanTitle,
                guestCommand = guestPath,
                sourceLabel = if (extBadge.isNotEmpty()) "$sourceLabel • .$extBadge" else sourceLabel
            )
        }
    }

    // 1. E:\ (C:\SnapVM_Apps) & C:\SnapVM_Software
    listOf(
        Triple(File(driveC, "SnapVM_Apps"), "E:", "SnapVM Apps (E:\\)"),
        Triple(File(driveC, "SnapVM_Software"), "C:\\SnapVM_Software", "SnapVM Software")
    ).forEach { (dir, winDir, label) ->
        if (dir.isDirectory) {
            dir.listFiles()?.sortedBy { it.name.lowercase(Locale.ROOT) }?.forEach { file ->
                if (isLaunchableBinary(file)) {
                    addCandidate(file, "$winDir\\${file.name}", label)
                }
            }
        }
    }

    // 2. Every real user directory's Downloads & Desktop under C:\users\*
    val usersDir = File(driveC, "users")
    if (usersDir.isDirectory) {
        usersDir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase(Locale.ROOT) }?.forEach { userFolder ->
            listOf("Downloads" to "Downloads", "Desktop" to "Desktop").forEach { (sub, label) ->
                val subDir = File(userFolder, sub)
                if (subDir.isDirectory) {
                    subDir.listFiles()?.sortedBy { it.name.lowercase(Locale.ROOT) }?.forEach { file ->
                        if (isLaunchableBinary(file)) {
                            addCandidate(file, "C:\\users\\${userFolder.name}\\$sub\\${file.name}", "$label (${userFolder.name})")
                        }
                    }
                }
            }
        }
    }

    // 3. Top-level folders in C:\Program Files and C:\Program Files (x86)
    val skipStubFolders = setOf(
        "common files",
        "internet explorer",
        "windows media player",
        "windows nt",
        "uninstall information"
    )
    listOf(
        File(driveC, "Program Files") to "C:\\Program Files",
        File(driveC, "Program Files (x86)") to "C:\\Program Files (x86)"
    ).forEach { (progRoot, winProgRoot) ->
        if (progRoot.isDirectory) {
            progRoot.listFiles()?.sortedBy { it.name.lowercase(Locale.ROOT) }?.forEach { entry ->
                if (entry.isFile && isLaunchableBinary(entry)) {
                    addCandidate(entry, "$winProgRoot\\${entry.name}", progRoot.name)
                } else if (entry.isDirectory && !skipStubFolders.contains(entry.name.lowercase(Locale.ROOT))) {
                    entry.listFiles()?.sortedBy { it.name.lowercase(Locale.ROOT) }?.forEach { nested ->
                        if (isLaunchableBinary(nested)) {
                            addCandidate(nested, "$winProgRoot\\${entry.name}\\${nested.name}", entry.name)
                        }
                    }
                }
            }
        }
    }

    return results.values.take(60)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WineDesktopTaskbar(
    startMenuOpen: Boolean,
    eraTheme: SnapVmWindowDecorator.WindowsEraTheme = SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_DARK,
    mappedWindows: List<WineWindowSummary>,
    showSoftKeyboardBar: Boolean,
    cursorMode: CursorInputMode,
    showLogsView: Boolean,
    audioMuted: Boolean,
    onToggleStartMenu: () -> Unit,
    onClickWindowPill: (WineWindowSummary) -> Unit,
    onToggleMinimizeWindow: (WineWindowSummary) -> Unit = {},
    onToggleMaximizeWindow: (WineWindowSummary) -> Unit = {},
    onSnapWindowLeft: (WineWindowSummary) -> Unit = {},
    onSnapWindowRight: (WineWindowSummary) -> Unit = {},
    onToggleAlwaysOnTop: (WineWindowSummary) -> Unit = {},
    onTileAllWindows: () -> Unit = {},
    onCascadeAllWindows: () -> Unit = {},
    onMinimizeAllWindows: () -> Unit = {},
    onCloseWindow: (WineWindowSummary) -> Unit = {},
    onToggleKeyboard: () -> Unit,
    onToggleCursorMode: () -> Unit,
    onOpenLogs: () -> Unit,
    onToggleAudioMute: () -> Unit
) {
    var clockText by remember { mutableStateOf("") }
    var menuWindowId by remember { mutableStateOf<Int?>(null) }
    var showWmLayoutMenu by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clockText = fmt.format(Date())
            delay(15_000L)
        }
    }

    val isClassic = eraTheme == SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC ||
        eraTheme == SnapVmWindowDecorator.WindowsEraTheme.XP_CLASSIC
    val isXpLuna = eraTheme == SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_BLUE ||
        eraTheme == SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_OLIVE ||
        eraTheme == SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_SILVER
    val isWin7Aero = eraTheme == SnapVmWindowDecorator.WindowsEraTheme.WIN7_AERO ||
        eraTheme == SnapVmWindowDecorator.WindowsEraTheme.VISTA_AERO
    val isWin81 = eraTheme == SnapVmWindowDecorator.WindowsEraTheme.WIN81_METRO

    val barBg = when {
        isClassic -> Color(0xFFD4D0C8)
        isXpLuna -> Color(0xFF245EDC)
        isWin7Aero -> Color(0xE025588E)
        isWin81 -> Color(0xEB987840)
        else -> Color(0xFF0B1220)
    }
    val barBorder = when {
        isClassic -> Color.White
        isXpLuna -> Color(0xFF3F8CF3)
        isWin7Aero -> Color(0xB3A8DCFF)
        isWin81 -> Color(0xFFDFAC4C)
        else -> Color(0xFF1E293B)
    }
    val trayIconDefaultTint = when {
        isClassic -> Color(0xFF111111)
        isXpLuna || isWin7Aero || isWin81 -> Color.White
        else -> Color(0xFFCBD5E1)
    }

    Surface(
        color = barBg,
        border = BorderStroke(1.dp, barBorder),
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .testTag("wine_desktop_taskbar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (isClassic || isXpLuna || isWin81) 4.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Left: Period-Accurate Branded Start Button
            val startShape = when {
                isClassic || isWin81 -> RoundedCornerShape(0.dp)
                isXpLuna -> RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp, topStart = 2.dp, bottomStart = 2.dp)
                isWin7Aero -> CircleShape
                else -> RoundedCornerShape(7.dp)
            }
            val startBg = when {
                isClassic -> Color(0xFFD4D0C8)
                isXpLuna -> if (startMenuOpen) Color(0xFF2E852A) else Color(0xFF3D9E38)
                isWin7Aero -> if (startMenuOpen) Color(0xFF2E8FE8) else Color(0xFF1F6CC4)
                isWin81 -> if (startMenuOpen) Color.White.copy(alpha = 0.25f) else Color.Transparent
                else -> if (startMenuOpen) Color(0xFF0E7490) else Color(0xFF132033)
            }
            val startBorderColor = when {
                isClassic -> Color(0xFF404040)
                isXpLuna -> Color(0xFF83D47E)
                isWin7Aero -> Color(0xCCA8DCFF)
                isWin81 -> Color.Transparent
                else -> if (startMenuOpen) Color(0xFF22D3EE) else Color(0xFF00B4D8).copy(alpha = 0.65f)
            }
            Surface(
                shape = startShape,
                color = startBg,
                border = if (startBorderColor != Color.Transparent) BorderStroke(1.dp, startBorderColor) else null,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .height(28.dp)
                    .clickable(onClick = onToggleStartMenu)
                    .testTag("wine_taskbar_start_btn")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = if (isWin7Aero) 6.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_app_icon_fg),
                        contentDescription = "SnapVM Start Icon",
                        modifier = Modifier
                            .size(16.dp)
                            .clip(if (isClassic || isWin81) RoundedCornerShape(0.dp) else RoundedCornerShape(4.dp))
                    )
                    if (!isWin7Aero && !isWin81) {
                        Text(
                            text = if (isXpLuna) "start" else "Start",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            fontStyle = if (isXpLuna) FontStyle.Italic else FontStyle.Normal,
                            color = if (isClassic) Color.Black else Color.White,
                            maxLines = 1
                        )
                    }
                }
            }

            // Center: Horizontally Scrollable Open Window Pills (never show desktop shell window)
            val visibleWindowTabs = remember(mappedWindows) {
                mappedWindows.filterNot { WinlatorXServer.isDesktopShellWindowTitle(it.title) }
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                visibleWindowTabs.forEach { win ->
                    val pillShape = if (isClassic || isWin81) RoundedCornerShape(0.dp) else RoundedCornerShape(if (isXpLuna) 4.dp else 7.dp)
                    val pillBg = when {
                        isClassic -> if (win.isFocused && !win.isMinimized) Color(0xFFEAE8E3) else Color(0xFFD4D0C8)
                        isXpLuna -> if (win.isFocused && !win.isMinimized) Color(0xFF1941A5) else Color(0xFF3A7BF2)
                        isWin7Aero -> if (win.isFocused && !win.isMinimized) Color.White.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.14f)
                        isWin81 -> if (win.isFocused && !win.isMinimized) Color.White.copy(alpha = 0.26f) else Color.White.copy(alpha = 0.10f)
                        win.isFocused && !win.isMinimized -> Color(0xFF132C44)
                        win.isMinimized -> Color(0xFF0F172A)
                        else -> Color(0xFF162032)
                    }
                    val pillBorder = when {
                        win.isAlwaysOnTop -> Color(0xFFFBBF24)
                        isClassic -> if (win.isFocused && !win.isMinimized) Color(0xFF404040) else Color.White
                        isXpLuna -> Color(0xFF69A4F9)
                        isWin7Aero -> Color.White.copy(alpha = 0.55f)
                        isWin81 -> Color.White.copy(alpha = 0.35f)
                        win.isFocused && !win.isMinimized -> Color(0xFF00B4D8)
                        win.isMinimized -> Color(0xFF334155)
                        else -> Color(0xFF475569)
                    }
                    val pillTextColor = when {
                        isClassic -> Color.Black
                        win.isMinimized && !isXpLuna && !isWin7Aero && !isWin81 -> Color(0xFF94A3B8)
                        else -> Color.White
                    }
                    Box {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(pillShape)
                                .combinedClickable(
                                    onClick = { onClickWindowPill(win) },
                                    onLongClick = { menuWindowId = win.windowId }
                                )
                                .testTag("wine_taskbar_window_${win.windowId}")
                        ) {
                            Surface(
                                shape = pillShape,
                                color = pillBg,
                                border = BorderStroke(1.dp, pillBorder),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .padding(horizontal = 8.dp)
                                        .height(28.dp),
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(if (isClassic || isWin81) RoundedCornerShape(0.dp) else CircleShape)
                                                .background(
                                                    when {
                                                        win.isFocused && !win.isMinimized -> Color(0xFF10B981)
                                                        win.isMinimized -> Color(0xFF64748B)
                                                        else -> Color(0xFF38BDF8)
                                                    }
                                                )
                                        )
                                        if (win.isAlwaysOnTop) {
                                            Icon(
                                                imageVector = Icons.Default.Star,
                                                contentDescription = "Always on top",
                                                tint = Color(0xFFFBBF24),
                                                modifier = Modifier.size(11.dp)
                                            )
                                        }
                                        Text(
                                            text = win.title,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (win.isFocused && !win.isMinimized) FontWeight.Bold else FontWeight.Medium,
                                            fontStyle = if (win.isMinimized) FontStyle.Italic else FontStyle.Normal,
                                            color = pillTextColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(min = 56.dp, max = 148.dp)
                                        )
                                    }
                                }
                            }
                        }
                        DropdownMenu(
                            expanded = menuWindowId == win.windowId,
                            onDismissRequest = { menuWindowId = null }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Snap Left Half") },
                                onClick = {
                                    menuWindowId = null
                                    onSnapWindowLeft(win)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Snap Right Half") },
                                onClick = {
                                    menuWindowId = null
                                    onSnapWindowRight(win)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (win.isAlwaysOnTop) "Unpin Always on Top" else "Pin Always on Top") },
                                onClick = {
                                    menuWindowId = null
                                    onToggleAlwaysOnTop(win)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (win.isMaximized) "Restore" else "Maximize") },
                                onClick = {
                                    menuWindowId = null
                                    onToggleMaximizeWindow(win)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (win.isMinimized) "Restore Window" else "Minimize") },
                                onClick = {
                                    menuWindowId = null
                                    onToggleMinimizeWindow(win)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Close", color = Color(0xFFF87171)) },
                                onClick = {
                                    menuWindowId = null
                                    onCloseWindow(win)
                                }
                            )
                        }
                    }
                }
            }

            // Right: Compact SnapWM Layout Menu + System Tray
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box {
                    TaskbarTrayIconButton(
                        icon = Icons.Default.ViewQuilt,
                        contentDescription = "Snap Window Manager Layouts",
                        active = showWmLayoutMenu,
                        testTag = "snapwm_layout_menu_btn",
                        onClick = { showWmLayoutMenu = !showWmLayoutMenu }
                    )
                    DropdownMenu(
                        expanded = showWmLayoutMenu,
                        onDismissRequest = { showWmLayoutMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Tile Open Windows") },
                            onClick = {
                                showWmLayoutMenu = false
                                onTileAllWindows()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Cascade Windows") },
                            onClick = {
                                showWmLayoutMenu = false
                                onCascadeAllWindows()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Show Desktop (Minimize All)") },
                            onClick = {
                                showWmLayoutMenu = false
                                onMinimizeAllWindows()
                            }
                        )
                    }
                }
                TaskbarTrayIconButton(
                    icon = Icons.Default.Keyboard,
                    contentDescription = "Toggle On-Screen Keyboard",
                    active = showSoftKeyboardBar,
                    defaultTint = trayIconDefaultTint,
                    testTag = "wine_taskbar_tray_keyboard_btn",
                    onClick = onToggleKeyboard
                )
                TaskbarTrayIconButton(
                    icon = if (cursorMode == CursorInputMode.DIRECT_TOUCH) Icons.Default.TouchApp else Icons.Default.Mouse,
                    contentDescription = if (cursorMode == CursorInputMode.DIRECT_TOUCH) "Touch Mode" else "Trackpad Mode",
                    active = cursorMode == CursorInputMode.TRACKPAD_RELATIVE,
                    defaultTint = trayIconDefaultTint,
                    testTag = "wine_taskbar_tray_cursor_btn",
                    onClick = onToggleCursorMode
                )
                TaskbarTrayIconButton(
                    icon = Icons.Default.Terminal,
                    contentDescription = "Console Logs",
                    active = showLogsView,
                    defaultTint = trayIconDefaultTint,
                    testTag = "wine_taskbar_tray_logs_btn",
                    onClick = onOpenLogs
                )
                TaskbarTrayIconButton(
                    icon = if (audioMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (audioMuted) "Unmute Audio" else "Mute Audio",
                    active = audioMuted,
                    activeTint = Color(0xFFF87171),
                    defaultTint = trayIconDefaultTint,
                    testTag = "wine_taskbar_tray_audio_btn",
                    onClick = onToggleAudioMute
                )
                val clockBg = when {
                    isClassic -> Color(0xFFD4D0C8)
                    isXpLuna -> Color(0xFF1290E8)
                    isWin7Aero -> Color.White.copy(alpha = 0.16f)
                    isWin81 -> Color.Transparent
                    else -> Color(0xFF111827)
                }
                val clockFg = if (isClassic) Color.Black else Color.White
                Surface(
                    shape = if (isClassic || isWin81) RoundedCornerShape(0.dp) else RoundedCornerShape(6.dp),
                    color = clockBg,
                    modifier = Modifier
                        .padding(start = 2.dp)
                        .testTag("wine_taskbar_clock")
                ) {
                    Text(
                        text = clockText.ifBlank { "--:--" },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = clockFg,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskbarTrayIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    active: Boolean,
    testTag: String,
    activeTint: Color = Color(0xFF00B4D8),
    defaultTint: Color = Color(0xFFCBD5E1),
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (active) activeTint.copy(alpha = 0.16f) else Color.Transparent,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(30.dp)
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) activeTint else defaultTint,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

private data class StartMenuEraStyle(
    val cornerRadius: androidx.compose.ui.unit.Dp,
    val panelBg: Color,
    val panelBorder: Color,
    val headerBrush: Brush,
    val headerAccentLine: Color?,
    val headerTitleColor: Color,
    val headerSubColor: Color,
    val headerBadgeBg: Color,
    val headerBadgeText: Color,
    val dividerColor: Color,
    val cardBg: Color,
    val cardBorder: Color,
    val secondaryCardBg: Color,
    val secondaryCardBorder: Color,
    val primaryInk: Color,
    val secondaryInk: Color,
    val accentColor: Color,
    val greenAccent: Color,
    val warnAccent: Color,
    val powerAccent: Color,
    val footerBg: Color,
    val footerActionBg: Color,
    val footerActionInk: Color
)

private fun resolveStartMenuEraStyle(era: SnapVmWindowDecorator.WindowsEraTheme): StartMenuEraStyle =
    when (era) {
        SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC,
        SnapVmWindowDecorator.WindowsEraTheme.XP_CLASSIC -> StartMenuEraStyle(
            cornerRadius = 0.dp,
            panelBg = Color(0xFFD4D0C8),
            panelBorder = Color(0xFF404040),
            headerBrush = Brush.horizontalGradient(listOf(Color(0xFF0A246A), Color(0xFFA6CAF0))),
            headerAccentLine = Color(0xFFFFFFFF),
            headerTitleColor = Color.White,
            headerSubColor = Color(0xFFE5EEF8),
            headerBadgeBg = Color(0xFF0A246A),
            headerBadgeText = Color.White,
            dividerColor = Color(0xFF808080),
            cardBg = Color(0xFFF0EFEA),
            cardBorder = Color(0xFF808080),
            secondaryCardBg = Color(0xFFE6ECF5),
            secondaryCardBorder = Color(0xFF0A246A),
            primaryInk = Color(0xFF111111),
            secondaryInk = Color(0xFF404040),
            accentColor = Color(0xFF0A246A),
            greenAccent = Color(0xFF0B6E3B),
            warnAccent = Color(0xFFB45309),
            powerAccent = Color(0xFFB91C1C),
            footerBg = Color(0xFFD4D0C8),
            footerActionBg = Color(0xFFEAE6DE),
            footerActionInk = Color(0xFF111111)
        )
        SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_BLUE,
        SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_OLIVE,
        SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_SILVER -> {
            val isOlive = era == SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_OLIVE
            val isSilver = era == SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_SILVER
            val hdr = when {
                isOlive -> Brush.verticalGradient(listOf(Color(0xFFA8BC7A), Color(0xFF728D40)))
                isSilver -> Brush.verticalGradient(listOf(Color(0xFFD7DCEB), Color(0xFF8A91AB)))
                else -> Brush.verticalGradient(listOf(Color(0xFF4A97F5), Color(0xFF1868CE), Color(0xFF0054E3)))
            }
            val barColor = when {
                isOlive -> Color(0xFF728D40)
                isSilver -> Color(0xFF7D839B)
                else -> Color(0xFF1C6AE0)
            }
            StartMenuEraStyle(
                cornerRadius = 10.dp,
                panelBg = Color(0xFFFFFFFF),
                panelBorder = barColor,
                headerBrush = hdr,
                headerAccentLine = Color(0xFFE59700),
                headerTitleColor = if (isSilver) Color(0xFF1F2430) else Color.White,
                headerSubColor = if (isSilver) Color(0xFF333B4D) else Color(0xFFD9ECFF),
                headerBadgeBg = Color(0xFF1556B8),
                headerBadgeText = Color.White,
                dividerColor = Color(0xFF95BDEE),
                cardBg = Color(0xFFFFFFFF),
                cardBorder = Color(0xFFC8DCF4),
                secondaryCardBg = Color(0xFFD3E5FA),
                secondaryCardBorder = Color(0xFF5A97E6),
                primaryInk = Color(0xFF0F172A),
                secondaryInk = Color(0xFF1E3A8A),
                accentColor = Color(0xFF0054E3),
                greenAccent = Color(0xFF21A121),
                warnAccent = Color(0xFFE59700),
                powerAccent = Color(0xFFD63820),
                footerBg = barColor,
                footerActionBg = Color(0xFF2B79EB),
                footerActionInk = Color.White
            )
        }
        SnapVmWindowDecorator.WindowsEraTheme.VISTA_AERO,
        SnapVmWindowDecorator.WindowsEraTheme.WIN7_AERO -> StartMenuEraStyle(
            cornerRadius = 10.dp,
            panelBg = Color(0xF2E8F3FC),
            panelBorder = Color(0xFF3E6F9E),
            headerBrush = Brush.verticalGradient(listOf(Color(0xFF9BC4EA), Color(0xFF3A6FA3))),
            headerAccentLine = Color(0xFFDCECFB),
            headerTitleColor = Color.White,
            headerSubColor = Color(0xFFE0F2FE),
            headerBadgeBg = Color(0xFF25588E),
            headerBadgeText = Color.White,
            dividerColor = Color(0xFF8FB4D8),
            cardBg = Color(0xFFF8FBFF),
            cardBorder = Color(0xFFB5CEE6),
            secondaryCardBg = Color(0xFFDCECFB),
            secondaryCardBorder = Color(0xFF4F7DA8),
            primaryInk = Color(0xFF0F2537),
            secondaryInk = Color(0xFF365573),
            accentColor = Color(0xFF25588E),
            greenAccent = Color(0xFF15803D),
            warnAccent = Color(0xFFD97706),
            powerAccent = Color(0xFFE04338),
            footerBg = Color(0xFF25588E),
            footerActionBg = Color(0xFF346CA4),
            footerActionInk = Color.White
        )
        SnapVmWindowDecorator.WindowsEraTheme.WIN81_METRO -> StartMenuEraStyle(
            cornerRadius = 0.dp,
            panelBg = Color(0xFFFDF8EC),
            panelBorder = Color(0xFFB38838),
            headerBrush = Brush.horizontalGradient(listOf(Color(0xFFDFAC4C), Color(0xFFD4972B))),
            headerAccentLine = Color(0xFFB38838),
            headerTitleColor = Color(0xFF1F1606),
            headerSubColor = Color(0xFF4A3610),
            headerBadgeBg = Color(0xFF987840),
            headerBadgeText = Color.White,
            dividerColor = Color(0xFFE0C896),
            cardBg = Color(0xFFFFFFFF),
            cardBorder = Color(0xFFE5D2A7),
            secondaryCardBg = Color(0xFFF6E7C3),
            secondaryCardBorder = Color(0xFFDFAC4C),
            primaryInk = Color(0xFF1C1917),
            secondaryInk = Color(0xFF6B5324),
            accentColor = Color(0xFFB37918),
            greenAccent = Color(0xFF15803D),
            warnAccent = Color(0xFFB45309),
            powerAccent = Color(0xFFC75050),
            footerBg = Color(0xFF987840),
            footerActionBg = Color(0xFFA9884E),
            footerActionInk = Color.White
        )
        else -> StartMenuEraStyle(
            cornerRadius = 14.dp,
            panelBg = Color(0xF50B1220),
            panelBorder = Color(0xFF00B4D8).copy(alpha = 0.55f),
            headerBrush = Brush.horizontalGradient(listOf(Color(0xFF111C2E), Color(0xFF111C2E))),
            headerAccentLine = null,
            headerTitleColor = Color.White,
            headerSubColor = Color(0xFF10B981),
            headerBadgeBg = Color(0xFF0E7490).copy(alpha = 0.25f),
            headerBadgeText = Color(0xFF38BDF8),
            dividerColor = Color(0xFF1E293B),
            cardBg = Color(0xFF131E30),
            cardBorder = Color(0xFF1E293B),
            secondaryCardBg = Color(0xFF102438),
            secondaryCardBorder = Color(0xFF38BDF8).copy(alpha = 0.45f),
            primaryInk = Color(0xFFF1F5F9),
            secondaryInk = Color(0xFF94A3B8),
            accentColor = Color(0xFF38BDF8),
            greenAccent = Color(0xFF34D399),
            warnAccent = Color(0xFFFBBF24),
            powerAccent = Color(0xFFF87171),
            footerBg = Color(0xFF0E1626),
            footerActionBg = Color(0xFF152033),
            footerActionInk = Color(0xFFE2E8F0)
        )
    }

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun WineDesktopStartMenuPopup(
    containerName: String,
    ownerName: String,
    isAdvancedMode: Boolean,
    eraTheme: SnapVmWindowDecorator.WindowsEraTheme = SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_DARK,
    pinnedShortcuts: List<WineShortcutPin>,
    downloadedInstallers: List<StartMenuDiscoveredApp>,
    installedApps: List<StartMenuDiscoveredApp>,
    onLaunchApp: (String) -> Unit,
    onLaunchWebApp: (WineToolsLauncher.WebAppShortcut) -> Unit,
    onOpenWineTools: () -> Unit,
    onPinShortcut: (String, String) -> Unit,
    onUnpinShortcut: (String) -> Unit,
    onOpenTaskManager: () -> Unit,
    onOpenFileBrowser: () -> Unit,
    onOpenAudioSwitcher: () -> Unit,
    onPinHomeShortcut: () -> Unit,
    onRefreshApps: () -> Unit = {},
    onRepairRegistry: () -> Unit = {},
    onOpenLogs: () -> Unit,
    onRestartPrefix: () -> Unit,
    onShutDown: () -> Unit,
    onEditAppProfile: (String) -> Unit = {},
    onRunInSandbox: (String) -> Unit = {},
    prefixDir: File? = null,
    modifier: Modifier = Modifier
) {
    val menuContext = LocalContext.current
    val style = remember(eraTheme) { resolveStartMenuEraStyle(eraTheme) }
    val itemRadius = if (style.cornerRadius == 0.dp) 0.dp else 8.dp
    var runCommandDraft by remember { mutableStateOf("") }
    val visibleBuiltinApps = remember(prefixDir) {
        val wineRoot = Box64WineRootfsHelper.findReadyWineRootfs(menuContext)
        val sys32 = prefixDir?.let { File(it, "drive_c/windows/system32") }
        val wineWin64 = wineRoot?.let { File(it, "lib/wine/x86_64-windows") }
        val canVerify = (sys32 != null && sys32.isDirectory) || (wineWin64 != null && wineWin64.isDirectory)
        if (!canVerify) {
            START_MENU_BUILTIN_APPS
        } else {
            START_MENU_BUILTIN_APPS.filter { app ->
                val rawTok = app.command.trim().substringBefore(' ').lowercase(Locale.ROOT)
                val checkExe = if (rawTok == "wineconsole.exe" || rawTok == "wineconsole") "cmd.exe" else rawTok
                val exeFileName = if (checkExe.endsWith(".exe")) checkExe else "$checkExe.exe"
                val inSys32 = sys32?.let { File(it, exeFileName).isFile } == true
                val inWine = wineWin64?.let { File(it, exeFileName).isFile } == true
                inSys32 || inWine
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(style.cornerRadius),
        color = style.panelBg,
        border = BorderStroke(1.5.dp, style.panelBorder),
        shadowElevation = 12.dp,
        modifier = modifier
            .widthIn(min = 280.dp, max = 360.dp)
            .heightIn(max = 430.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { /* consume clicks so scrim does not dismiss */ }
            .testTag("wine_start_menu_popup")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header: Container + Owner
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(style.headerBrush)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_app_icon_fg),
                    contentDescription = "SnapVM Owner Avatar",
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(if (style.cornerRadius == 0.dp) 0.dp else 6.dp))
                        .border(1.5.dp, Color.White, RoundedCornerShape(if (style.cornerRadius == 0.dp) 0.dp else 6.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = containerName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = style.headerTitleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = ownerName,
                        style = MaterialTheme.typography.labelSmall,
                        color = style.headerSubColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(if (style.cornerRadius == 0.dp) 0.dp else 6.dp),
                    color = style.headerBadgeBg,
                    border = BorderStroke(1.dp, style.headerBadgeText.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "Wine X11",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = style.headerBadgeText,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (style.headerAccentLine != null) {
                HorizontalDivider(thickness = 2.dp, color = style.headerAccentLine)
            } else {
                HorizontalDivider(color = style.dividerColor)
            }

            // Scrollable Apps & Run Section
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Run... Command Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = runCommandDraft,
                        onValueChange = { runCommandDraft = it },
                        textStyle = MaterialTheme.typography.bodySmall.copy(color = style.primaryInk),
                        placeholder = {
                            Text(
                                text = "Run .exe / .msi / .bat / .cpl / .reg",
                                style = MaterialTheme.typography.labelSmall,
                                color = style.secondaryInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(
                            onGo = {
                                val cmd = runCommandDraft.trim()
                                if (cmd.isNotEmpty()) {
                                    runCommandDraft = ""
                                    onLaunchApp(cmd)
                                }
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("wine_start_menu_run_input")
                    )
                    FilledTonalButton(
                        onClick = {
                            val cmd = runCommandDraft.trim()
                            if (cmd.isNotEmpty()) {
                                runCommandDraft = ""
                                onLaunchApp(cmd)
                            }
                        },
                        shape = RoundedCornerShape(itemRadius),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_start_menu_run_btn")
                    ) {
                        Text("Run")
                    }
                    IconButton(
                        onClick = {
                            val cmd = runCommandDraft.trim().ifBlank { "explorer.exe" }
                            runCommandDraft = ""
                            onRunInSandbox(cmd)
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("wine_start_menu_sandbox_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = "Run in Disposable Sandbox",
                            tint = style.warnAccent
                        )
                    }
                    IconButton(
                        onClick = {
                            val cmd = runCommandDraft.trim()
                            if (cmd.isNotEmpty()) {
                                val title = cmd.substringAfterLast('\\').substringAfterLast('/').substringBeforeLast('.').ifBlank { cmd }
                                onPinShortcut(title, cmd)
                                runCommandDraft = ""
                            } else {
                                onOpenFileBrowser()
                            }
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("wine_start_menu_pin_custom_exe_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = "Pin Custom .exe to Start Menu",
                            tint = style.accentColor
                        )
                    }
                }

                // Quick Wine Studio Tools Row
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StartMenuPowerAction(
                        label = SnapVmUiCopy.wineToolsLabel(isAdvancedMode),
                        icon = Icons.Default.Build,
                        tint = style.accentColor,
                        cardBg = style.secondaryCardBg,
                        textColor = style.primaryInk,
                        cornerRadius = itemRadius,
                        testTag = "wine_start_tool_wine_tools",
                        onClick = onOpenWineTools
                    )
                    StartMenuPowerAction(
                        label = "Task Mgr",
                        icon = Icons.Default.Memory,
                        tint = style.accentColor,
                        cardBg = style.secondaryCardBg,
                        textColor = style.primaryInk,
                        cornerRadius = itemRadius,
                        testTag = "wine_start_tool_taskmgr",
                        onClick = onOpenTaskManager
                    )
                    StartMenuPowerAction(
                        label = "Files",
                        icon = Icons.Default.FolderOpen,
                        tint = style.greenAccent,
                        cardBg = style.secondaryCardBg,
                        textColor = style.primaryInk,
                        cornerRadius = itemRadius,
                        testTag = "wine_start_tool_files",
                        onClick = onOpenFileBrowser
                    )
                    StartMenuPowerAction(
                        label = "Audio",
                        icon = Icons.AutoMirrored.Filled.VolumeUp,
                        tint = style.accentColor,
                        cardBg = style.secondaryCardBg,
                        textColor = style.primaryInk,
                        cornerRadius = itemRadius,
                        testTag = "wine_start_tool_audio",
                        onClick = onOpenAudioSwitcher
                    )
                    StartMenuPowerAction(
                        label = "Repair Registry",
                        icon = Icons.Default.Build,
                        tint = style.greenAccent,
                        cardBg = style.secondaryCardBg,
                        textColor = style.primaryInk,
                        cornerRadius = itemRadius,
                        testTag = "wine_start_tool_repair_registry",
                        onClick = onRepairRegistry
                    )
                    StartMenuPowerAction(
                        label = "Pin Home",
                        icon = Icons.Default.PushPin,
                        tint = style.warnAccent,
                        cardBg = style.secondaryCardBg,
                        textColor = style.primaryInk,
                        cornerRadius = itemRadius,
                        testTag = "wine_start_tool_pin_home",
                        onClick = onPinHomeShortcut
                    )
                }

                // Web Apps Section
                Text(
                    text = "WEB APPS (YOUTUBE & BROWSER)",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = style.accentColor
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WineToolsLauncher.WEB_APP_SHORTCUTS.forEach { shortcut ->
                        val icon = when (shortcut.iconKey) {
                            "youtube" -> Icons.Default.PlayArrow
                            "music" -> Icons.Default.MusicNote
                            "search" -> Icons.Default.Search
                            "code" -> Icons.Default.Code
                            "live_tv" -> Icons.Default.LiveTv
                            "menu_book" -> Icons.Default.MenuBook
                            else -> Icons.Default.Public
                        }
                        val tint = when (shortcut.id) {
                            "youtube" -> Color(0xFFEF4444)
                            "youtube_music" -> Color(0xFFF97316)
                            "twitch" -> Color(0xFFA855F7)
                            "github" -> style.primaryInk
                            else -> style.accentColor
                        }
                        StartMenuPowerAction(
                            label = shortcut.title,
                            icon = icon,
                            tint = tint,
                            cardBg = style.cardBg,
                            textColor = style.primaryInk,
                            cornerRadius = itemRadius,
                            testTag = "wine_webapp_${shortcut.id}",
                            onClick = { onLaunchWebApp(shortcut) }
                        )
                    }
                }

                // Pinned Desktop Shortcuts
                if (pinnedShortcuts.isNotEmpty()) {
                    Text(
                        text = "PINNED SHORTCUTS (${pinnedShortcuts.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = style.accentColor
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        pinnedShortcuts.forEach { pin ->
                            Surface(
                                shape = RoundedCornerShape(itemRadius),
                                color = style.secondaryCardBg,
                                border = BorderStroke(1.dp, style.secondaryCardBorder),
                                modifier = Modifier
                                    .clickable { onLaunchApp(pin.guestCommand) }
                                    .testTag("wine_start_pinned_${pin.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PushPin,
                                        contentDescription = null,
                                        tint = style.accentColor,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = pin.title,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = style.primaryInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 120.dp)
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Unpin ${pin.title}",
                                        tint = style.secondaryInk,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable { onUnpinShortcut(pin.id) }
                                    )
                                }
                            }
                        }
                    }
                }

                // Built-in Windows Apps
                Text(
                    text = "BUILT-IN WINDOWS APPS",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = style.secondaryInk
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    visibleBuiltinApps.forEach { app ->
                        Surface(
                            shape = RoundedCornerShape(itemRadius),
                            color = style.cardBg,
                            border = BorderStroke(1.dp, style.cardBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onLaunchApp(app.command) }
                                .testTag("wine_start_app_${app.command.substringBefore('.').lowercase(Locale.ROOT)}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(text = app.emoji, fontSize = 16.sp)
                                Text(
                                    text = app.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = style.primaryInk,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = app.command,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = style.secondaryInk
                                )
                            }
                        }
                    }
                }

                // Downloaded Installers (drive_c/SnapVM_Apps -> E:\)
                Text(
                    text = "DOWNLOADED INSTALLERS (E:\\)",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = style.greenAccent,
                    modifier = Modifier.padding(top = 4.dp)
                )
                if (downloadedInstallers.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(itemRadius),
                        color = style.cardBg,
                        border = BorderStroke(1.dp, style.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No .exe or .msi installers in E:\\ (drive_c/SnapVM_Apps) yet. Download or tap Sync All to Wine in Software Catalog.",
                            style = MaterialTheme.typography.labelSmall,
                            color = style.secondaryInk,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        downloadedInstallers.forEach { installer ->
                            Surface(
                                shape = RoundedCornerShape(itemRadius),
                                color = style.secondaryCardBg,
                                border = BorderStroke(1.dp, style.greenAccent.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onLaunchApp(installer.guestCommand) }
                                    .testTag("wine_start_installer_${installer.title.lowercase(Locale.ROOT).replace(' ', '_')}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = null,
                                        tint = style.greenAccent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = installer.title,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = style.primaryInk,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = installer.sourceLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = style.greenAccent,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { onRunInSandbox(installer.guestCommand) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("wine_start_installer_sandbox_${installer.title.lowercase(Locale.ROOT).replace(' ', '_')}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Security,
                                            contentDescription = "Run ${installer.title} in Disposable Sandbox",
                                            tint = style.warnAccent,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onPinShortcut(installer.title, installer.guestCommand) },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PushPin,
                                            contentDescription = "Pin ${installer.title}",
                                            tint = style.accentColor,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = "Run installer in Wine",
                                        tint = style.greenAccent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Installed Apps Scanner (Strictly separate from E:\ Installers)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "INSTALLED APPS (${installedApps.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = style.accentColor
                    )
                    Surface(
                        shape = RoundedCornerShape(itemRadius),
                        color = style.secondaryCardBg,
                        border = BorderStroke(1.dp, style.secondaryCardBorder),
                        modifier = Modifier
                            .clickable(onClick = onRefreshApps)
                            .testTag("wine_start_menu_refresh_apps_btn")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Refresh Apps",
                                tint = style.accentColor,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Refresh Apps",
                                style = MaterialTheme.typography.labelSmall,
                                color = style.accentColor
                            )
                        }
                    }
                }
                if (installedApps.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(itemRadius),
                        color = style.cardBg,
                        border = BorderStroke(1.dp, style.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No installed Windows apps detected yet. Install an app from E:\\ or tap Refresh Apps / Pin Custom .exe.",
                            style = MaterialTheme.typography.labelSmall,
                            color = style.secondaryInk,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        installedApps.forEach { app ->
                            Surface(
                                shape = RoundedCornerShape(itemRadius),
                                color = style.cardBg,
                                border = BorderStroke(1.dp, style.cardBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { onLaunchApp(app.guestCommand) },
                                        onLongClick = { onEditAppProfile(app.guestCommand) }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FolderOpen,
                                        contentDescription = null,
                                        tint = style.greenAccent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = app.title,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = style.primaryInk,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = app.sourceLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = style.secondaryInk,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { onPinShortcut(app.title, app.guestCommand) },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PushPin,
                                            contentDescription = "Pin ${app.title}",
                                            tint = style.accentColor,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = style.dividerColor)

            // Footer Power Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(style.footerBg)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StartMenuPowerAction(
                    label = "Logs",
                    icon = Icons.Default.Terminal,
                    tint = style.accentColor,
                    cardBg = style.footerActionBg,
                    textColor = style.footerActionInk,
                    cornerRadius = itemRadius,
                    testTag = "wine_start_menu_logs_btn",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenLogs
                )
                StartMenuPowerAction(
                    label = "Restart Prefix",
                    icon = Icons.Default.Refresh,
                    tint = style.warnAccent,
                    cardBg = style.footerActionBg,
                    textColor = style.footerActionInk,
                    cornerRadius = itemRadius,
                    testTag = "wine_start_menu_restart_btn",
                    modifier = Modifier.weight(1.25f),
                    onClick = onRestartPrefix
                )
                StartMenuPowerAction(
                    label = "Shut Down",
                    icon = Icons.Default.PowerSettingsNew,
                    tint = style.powerAccent,
                    cardBg = style.footerActionBg,
                    textColor = style.footerActionInk,
                    cornerRadius = itemRadius,
                    testTag = "wine_start_menu_shutdown_btn",
                    modifier = Modifier.weight(1.1f),
                    onClick = onShutDown
                )
            }
        }
    }
}

@Composable
private fun StartMenuPowerAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    cardBg: Color = Color(0xFF152033),
    textColor: Color = Color(0xFFE2E8F0),
    cornerRadius: androidx.compose.ui.unit.Dp = 8.dp,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(cornerRadius),
        color = cardBg,
        border = BorderStroke(1.dp, tint.copy(alpha = 0.45f)),
        modifier = modifier
            .heightIn(min = 38.dp)
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}




