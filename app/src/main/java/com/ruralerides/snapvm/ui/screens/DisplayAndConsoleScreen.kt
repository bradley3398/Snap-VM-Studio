package com.ruralerides.snapvm.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Eject
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.ruralerides.snapvm.engine.applyDisplayShaderFilter
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.data.VmSnapshotEntity
import com.ruralerides.snapvm.engine.ConsoleLogLine
import com.ruralerides.snapvm.engine.ExternalDisplayInfo
import com.ruralerides.snapvm.engine.GamepadControllerMapper
import com.ruralerides.snapvm.engine.KeySymMap
import com.ruralerides.snapvm.engine.PointerAcceleration
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuProcessState
import com.ruralerides.snapvm.engine.QmpClient
import com.ruralerides.snapvm.engine.QmpLiveInspectorSnapshot
import com.ruralerides.snapvm.engine.SharedFolderFileItem
import com.ruralerides.snapvm.engine.ThermalThrottleStatus
import com.ruralerides.snapvm.engine.TouchCalibrationConfig
import com.ruralerides.snapvm.engine.TouchInputCalibration
import com.ruralerides.snapvm.engine.UsbOtgDeviceInfo
import com.ruralerides.snapvm.engine.VncClient
import com.ruralerides.snapvm.engine.VncConnectionState
import com.ruralerides.snapvm.ui.components.NativeDisplaySurfaceView
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmSunkenPanel
import com.ruralerides.snapvm.viewmodel.CursorInputMode
import com.ruralerides.snapvm.viewmodel.CustomKeyMacro
import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DisplayAndConsoleScreen(
    activeVm: VirtualMachineEntity?,
    processState: QemuProcessState,
    activePid: Int?,
    activeAccelStatus: String = "",
    activeCommandLine: String,
    consoleLogs: List<ConsoleLogLine>,
    vmRuntimeErrors: List<ConsoleLogLine> = emptyList(),
    lastError: String? = null,
    onClearVmErrors: () -> Unit = {},
    serialConsoleText: String = "",
    onSendSerialText: (String) -> Unit = {},
    vncConnectionState: VncConnectionState,
    vncClient: VncClient,
    useNativeSurfaceRenderer: Boolean = true,
    onToggleNativeSurfaceRenderer: () -> Unit = {},
    onOpenExternalDisplay: (String, Int) -> Unit = { _, _ -> },
    vncCurrentFps: Int = 0,
    vncTargetFps: Int = 120,
    vncTurboVideoMode: Boolean = true,
    vncActiveButtonMask: Int = 0,
    audioStreaming: Boolean = false,
    audioMuted: Boolean = false,
    isImmersiveFullscreen: Boolean,
    scalingMode: ResolutionScalingMode,
    cursorMode: CursorInputMode,
    onToggleFullscreen: (Boolean) -> Unit,
    onCycleScalingMode: () -> Unit,
    onToggleCursorMode: () -> Unit,
    onCycleTargetFps: () -> Unit = {},
    onToggleTurboVideoMode: () -> Unit = {},
    onToggleAudioMute: () -> Unit = {},
    onPasteClipboardToVm: () -> Unit = {},
    onTypeClipboardViaQmp: () -> Unit = {},
    onSendMacro: (QmpClient.MacroCombo) -> Unit = {},
    onBypassWin11Oobe: () -> Unit = {},
    onQmpBalloonReclaim: () -> Unit = {},
    onQmpWakeup: () -> Unit = {},
    liveInspector: QmpLiveInspectorSnapshot? = null,
    onRefreshLiveInspector: () -> Unit = {},
    onSetGuestNicLink: (Boolean) -> Unit = {},
    onInjectGuestNmi: () -> Unit = {},
    onConnectVnc: (Int) -> Unit,
    onDisconnectVnc: () -> Unit,
    onSendVncPointer: (buttonMask: Int, x: Int, y: Int) -> Unit,
    onSetVncPointerButton: (buttonBit: Int, pressed: Boolean) -> Unit = { _, _ -> },
    onSendVncKeyWithModifiers: (keysym: Int, ctrl: Boolean, alt: Boolean, shift: Boolean, superWin: Boolean) -> Unit,
    onSendVncKeyRaw: (keysym: Int, down: Boolean) -> Unit,
    onSendVncText: (String) -> Unit,
    onSendCtrlAltDel: () -> Unit,
    onSendBootAnyKey: () -> Unit = {},
    onSendEnterUefiSetup: () -> Unit = {},
    onSendBootMenu: () -> Unit = {},
    onMoveToBackground: () -> Unit = {},
    onQmpPause: () -> Unit,
    onQmpResume: () -> Unit,
    onQmpReset: () -> Unit,
    onQmpAcpiPowerdown: () -> Unit,
    onRunCustomHmpCommand: (String) -> Unit,
    onHotSwapIsoClick: () -> Unit,
    onMountDriversIsoClick: () -> Unit = onHotSwapIsoClick,
    onOpenSoftwareCatalogClick: () -> Unit = {},
    onMountVirtioDriversClick: () -> Unit = {},
    onMountQuickQxlDriverClick: () -> Unit = {},
    onMountDiskClick: () -> Unit = {},
    onRelaunchVmClick: () -> Unit = {},
    snapshots: List<VmSnapshotEntity> = emptyList(),
    onSaveSnapshot: (String) -> Unit = {},
    onLoadSnapshot: (VmSnapshotEntity) -> Unit = {},
    onDeleteSnapshot: (VmSnapshotEntity) -> Unit = {},
    onEjectIsoClick: () -> Unit = {},
    onClearLogs: () -> Unit,
    onCopyLogs: () -> Unit,
    onShareLogs: () -> Unit,
    thermalThrottleStatus: ThermalThrottleStatus = ThermalThrottleStatus(),
    renderScale: Float = 1.0f,
    isSandboxSession: Boolean = false,
    onWarmBootSaveExit: () -> Unit = {},
    onCycleRenderScale: () -> Unit = {},
    onEnterPipMode: () -> Unit = {},
    externalDisplays: List<ExternalDisplayInfo> = emptyList(),
    isExternalDisplayProjected: Boolean = false,
    onToggleExternalDisplay: () -> Unit = {},
    onQuickSaveState: () -> Unit = {},
    onMountShareInGuest: () -> Unit = {},
    onToggleExternalControllerMode: () -> Unit = {},
    onSendRelativePointerDelta: (dx: Float, dy: Float, buttonMask: Int) -> Unit = { _, _, _ -> },
    shareServerRunning: Boolean = false,
    shareServerGuestUrl: String = "",
    shareServerWebDavPath: String = "",
    shareServerFiles: List<SharedFolderFileItem> = emptyList(),
    shareServerRootLabel: String = "",
    onStartShareServer: () -> Unit = {},
    onStopShareServer: () -> Unit = {},
    onRefreshShareServer: () -> Unit = {},
    onUploadUriToShareServer: (Uri) -> Unit = {},
    onDeleteShareServerFile: (String) -> Unit = {},
    usbDevices: List<UsbOtgDeviceInfo> = emptyList(),
    micCapturing: Boolean = false,
    micLevel: Float = 0f,
    onRefreshUsbDevices: () -> Unit = {},
    onRequestUsbPermission: (Int) -> Unit = {},
    onSetMicPassthrough: (Boolean) -> Unit = {},
    customMacros: List<CustomKeyMacro> = emptyList(),
    onAddCustomMacro: (String, String) -> Unit = { _, _ -> },
    onDeleteCustomMacro: (String) -> Unit = {},
    onSendCustomMacro: (CustomKeyMacro) -> Unit = {},
    displayShaderFilter: com.ruralerides.snapvm.engine.DisplayShaderFilter = com.ruralerides.snapvm.engine.DisplayShaderFilter.OFF,
    onSelectDisplayShaderFilter: (com.ruralerides.snapvm.engine.DisplayShaderFilter) -> Unit = {},
    arrSyncEnabled: Boolean = true,
    hapticsEnabled: Boolean = true,
    onTriggerKeyHaptic: () -> Unit = {},
    onTriggerGamepadHaptic: () -> Unit = {},
    crashDiagnosis: com.ruralerides.snapvm.engine.QemuCrashDiagnosis? = null,
    onAutoFixAndRelaunch: () -> Unit = {},
    lanRemoteState: com.ruralerides.snapvm.engine.LanRemoteSessionState = com.ruralerides.snapvm.engine.LanRemoteSessionState(),
    onToggleLanStream: (Boolean) -> Unit = {},
    webcamState: com.ruralerides.snapvm.engine.WebcamBridgeState = com.ruralerides.snapvm.engine.WebcamBridgeState(),
    onToggleWebcam: () -> Unit = {},
    onSwitchWebcamCamera: () -> Unit = {},
    batterySnapshot: com.ruralerides.snapvm.engine.HostBatterySnapshot = com.ruralerides.snapvm.engine.HostBatterySnapshot(),
    lastOcrResult: com.ruralerides.snapvm.engine.GuestSnapAndTextResult? = null,
    onCaptureOcr: () -> Unit = {},
    onDismissOcr: () -> Unit = {},
    lastBenchmarkCard: com.ruralerides.snapvm.engine.BenchmarkFlexCardResult? = null,
    onGenerateBenchmarkCard: () -> Unit = {},
    onDismissBenchmarkCard: () -> Unit = {},
    audioVolume: Float = 1.0f,
    audioLatencyMode: com.ruralerides.snapvm.engine.AudioLatencyMode = com.ruralerides.snapvm.engine.AudioLatencyMode.SMOOTH_ANTI_CRACKLE,
    pttMicActive: Boolean = false,
    onAudioVolumeChange: (Float) -> Unit = {},
    onAudioLatencyModeChange: (com.ruralerides.snapvm.engine.AudioLatencyMode) -> Unit = {},
    onPttMicChange: (Boolean) -> Unit = {},
    gamepadConfig: com.ruralerides.snapvm.engine.GamepadOverlayConfig = com.ruralerides.snapvm.engine.GamepadOverlayConfig(),
    onSaveGamepadConfig: (com.ruralerides.snapvm.engine.GamepadOverlayConfig) -> Unit = {},
    kioskModeLocked: Boolean = false,
    onLockKiosk: () -> Unit = {},
    onUnlockKiosk: (String) -> Boolean = { true },
    activeVirtualMonitor: Int = 1,
    onSelectVirtualMonitor: (Int) -> Unit = {},
    activeSlotIndex: Int = 1,
    secondaryVmName: String? = null,
    secondaryProcessState: QemuProcessState = QemuProcessState.STOPPED,
    onSwitchVmSlot: (Int) -> Unit = {},
    onStopSlot2: () -> Unit = {},
    onPingGuestAgent: () -> Unit = {},
    onSyncGuestClock: () -> Unit = {},
    onExportCrashDump: () -> Unit = {},
    defaultPointerSpeedScale: Float = 1.4f,
    onPointerSpeedScaleChange: (Float) -> Unit = {},
    touchCalibration: TouchCalibrationConfig = TouchCalibrationConfig(pointerSpeedScale = defaultPointerSpeedScale),
    onUpdateTouchCalibration: ((TouchCalibrationConfig) -> TouchCalibrationConfig) -> Unit = {},
    onResetTouchCalibration: () -> Unit = {},
    showPerfHudDefault: Boolean = true,
    onShowPerfHudDefaultChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val displayBackend = activeVm?.displayBackend ?: QemuCommandBuilder.DISPLAY_VNC
    val displayPort = activeVm?.displayPort ?: 5900

    var showSnapshotsDialog by remember { mutableStateOf(false) }
    var showInspectorDialog by remember { mutableStateOf(false) }
    var showGamepadOverlay by remember { mutableStateOf(false) }
    var showShareDrawerDialog by remember { mutableStateOf(false) }
    var showUsbMicDialog by remember { mutableStateOf(false) }
    var showAddMacroDialog by remember { mutableStateOf(false) }
    var showLanQrDialog by remember { mutableStateOf(false) }
    var showAudioMixerDialog by remember { mutableStateOf(false) }
    var showShaderPickerDialog by remember { mutableStateOf(false) }
    var showControlCenterDialog by remember { mutableStateOf(false) }
    var showCalibrationDialog by remember { mutableStateOf(false) }
    var showQuickComboBar by remember { mutableStateOf(false) }
    var showPerfHud by remember(showPerfHudDefault) { mutableStateOf(showPerfHudDefault) }
    var showKioskUnlockDialog by remember { mutableStateOf(false) }
    var kioskPinInput by remember { mutableStateOf("") }
    var kioskPinError by remember { mutableStateOf(false) }
    var newMacroLabel by remember { mutableStateOf("") }
    var newMacroCombo by remember { mutableStateOf("ctrl+shift+esc") }
    var newSnapshotTag by remember { mutableStateOf("") }
    var showDisplayView by remember { mutableStateOf(true) }
    var consoleSubTab by remember { mutableIntStateOf(0) } // 0 = Interactive Serial (ttyAMA0), 1 = Logcat / QMP HMP
    var serialCommandText by remember { mutableStateOf("") }
    var showProKeyboardToolbar by remember { mutableStateOf(!isImmersiveFullscreen) }
    var softKeyboardActive by remember { mutableStateOf(false) }
    var liveImeFieldValue by remember { mutableStateOf(TextFieldValue(" ", TextRange(1))) }
    var showFunctionKeysRow by remember { mutableStateOf(false) }
    var showQuickMacrosMenu by remember { mutableStateOf(false) }
    var showHudMacrosMenu by remember { mutableStateOf(false) }
    var showHudMediaMenu by remember { mutableStateOf(false) }
    var showHudPowerMenu by remember { mutableStateOf(false) }
    var showHudToolsMenu by remember { mutableStateOf(false) }
    var hudExpanded by remember { mutableStateOf(false) }
    var perfHudFullContainer by remember { mutableStateOf(false) }
    var edgeSliderOffsetY by remember { mutableFloatStateOf(0f) }
    var showLiveErrorWindow by remember(activeVm?.id) { mutableStateOf(false) }
    var dismissedErrorCount by remember(activeVm?.id) { mutableIntStateOf(0) }
    var showAdbBridgeDialog by remember { mutableStateOf(false) }

    val shareUploadPickerLauncher = rememberLauncherForActivityResult(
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
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onToggleWebcam()
        }
    }
    val gamepadMapper = remember(onSendVncKeyRaw, onSendRelativePointerDelta, onSetVncPointerButton) {
        GamepadControllerMapper(
            sendKey = { keysym, down -> onSendVncKeyRaw(keysym, down) },
            sendMouseDelta = { dx, dy -> onSendRelativePointerDelta(dx, dy, 0) },
            sendMouseButton = { bit, down -> onSetVncPointerButton(bit, down) }
        )
    }
    val combinedRuntimeErrors = remember(vmRuntimeErrors, lastError, vncConnectionState, processState) {
        val list = vmRuntimeErrors.toMutableList()
        if (!lastError.isNullOrBlank() && list.none { it.text == lastError }) {
            list.add(ConsoleLogLine("LIVE", "EGL_ERR", lastError))
        }
        val vncErr = (vncConnectionState as? VncConnectionState.Error)?.message
        if (processState == QemuProcessState.RUNNING &&
            !vncErr.isNullOrBlank() &&
            list.none { it.text == vncErr }
        ) {
            list.add(ConsoleLogLine("VNC", "VNC_ERR", vncErr))
        }
        list
    }
    val hasCriticalRuntimeError = remember(combinedRuntimeErrors) {
        combinedRuntimeErrors.any { it.stream == "EGL_ERR" || it.stream == "VNC_ERR" }
    }
    LaunchedEffect(combinedRuntimeErrors.size, hasCriticalRuntimeError, processState) {
        if ((processState == QemuProcessState.RUNNING || processState == QemuProcessState.ERROR) &&
            hasCriticalRuntimeError &&
            combinedRuntimeErrors.size > dismissedErrorCount
        ) {
            showLiveErrorWindow = true
        }
    }
    val serialHasPrompt = remember(serialConsoleText) {
        serialConsoleText.contains("login:", ignoreCase = true) ||
            serialConsoleText.contains("~#") ||
            serialConsoleText.contains("~$") ||
            serialConsoleText.contains(":/#")
    }

    LaunchedEffect(isImmersiveFullscreen) {
        if (isImmersiveFullscreen) {
            showProKeyboardToolbar = false
            hudExpanded = false
        }
    }

    // Sticky Modifier States
    var stickyCtrl by remember { mutableStateOf(false) }
    var stickyAlt by remember { mutableStateOf(false) }
    var stickyShift by remember { mutableStateOf(false) }
    var stickySuper by remember { mutableStateOf(false) }

    // Trackpad virtual cursor coordinates + ballistic sub-pixel pointer acceleration
    var trackpadX by remember { mutableFloatStateOf(400f) }
    var trackpadY by remember { mutableFloatStateOf(300f) }
    var lastSyncedFbDims by remember { mutableStateOf(0 to 0) }
    var trackpadDraggingButton by remember { mutableStateOf(false) }
    var lastSingleTapMs by remember { mutableLongStateOf(0L) }
    var viewportZoom by remember { mutableFloatStateOf(TouchInputCalibration.MIN_ZOOM) }
    var viewportPan by remember { mutableStateOf(Offset.Zero) }
    var pointerSpeedScale by remember(touchCalibration.pointerSpeedScale, defaultPointerSpeedScale) {
        mutableFloatStateOf(touchCalibration.pointerSpeedScale)
    }
    val pointerAcceleration = remember { PointerAcceleration(touchCalibration.pointerSpeedScale) }
    val pointerCoroutineScope = rememberCoroutineScope()
    val densityPx = LocalDensity.current.density

    LaunchedEffect(pointerSpeedScale, touchCalibration.trackpadAcceleration) {
        pointerAcceleration.speedScale = pointerSpeedScale
        pointerAcceleration.accelerationEnabled = touchCalibration.trackpadAcceleration
    }

    val connectedFbDims = (vncConnectionState as? VncConnectionState.Connected)?.let { it.width to it.height }
    LaunchedEffect(connectedFbDims) {
        val (fbW, fbH) = connectedFbDims ?: return@LaunchedEffect
        if (fbW > 0 && fbH > 0 && connectedFbDims != lastSyncedFbDims) {
            val cx = (fbW / 2f).coerceIn(0f, (fbW - 1).coerceAtLeast(0).toFloat())
            val cy = (fbH / 2f).coerceIn(0f, (fbH - 1).coerceAtLeast(0).toFloat())
            trackpadX = cx
            trackpadY = cy
            lastSyncedFbDims = connectedFbDims
            if (cursorMode == CursorInputMode.TRACKPAD_RELATIVE) {
                onSendVncPointer(0, cx.toInt(), cy.toInt())
            }
        }
    }

    val runtimeProcessManager = remember(context) {
        com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getProcessManager(context.applicationContext)
    }
    val wineX11Frame by runtimeProcessManager.wineX11Framebuffer.collectAsStateWithLifecycle()
    val latestWineFrame by rememberUpdatedState(wineX11Frame)

    var textToSend by remember { mutableStateOf("") }
    var hmpCommandText by remember { mutableStateOf("") }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val latestVncClient by rememberUpdatedState(vncClient)
    val latestCanvasSize by rememberUpdatedState(canvasSize)
    val latestCursorMode by rememberUpdatedState(cursorMode)
    val latestScalingMode by rememberUpdatedState(scalingMode)
    val latestSoftKeyboardActive by rememberUpdatedState(softKeyboardActive)
    val latestDensity by rememberUpdatedState(densityPx)
    val latestSendPointer by rememberUpdatedState(onSendVncPointer)
    val latestTouchCal by rememberUpdatedState(touchCalibration)
    val latestHapticsEnabled by rememberUpdatedState(hapticsEnabled)
    val latestTriggerHaptic by rememberUpdatedState(onTriggerKeyHaptic)
    val logListState = rememberLazyListState()
    val surfaceFocusRequester = remember { FocusRequester() }
    val imeFocusRequester = remember { FocusRequester() }

    LaunchedEffect(softKeyboardActive) {
        if (softKeyboardActive) {
            delay(60L)
            try {
                imeFocusRequester.requestFocus()
            } catch (_: Exception) {
            }
            keyboardController?.show()
        }
    }

    val toggleVmSoftKeyboard: () -> Unit = {
        if (softKeyboardActive) {
            softKeyboardActive = false
            keyboardController?.hide()
        } else {
            softKeyboardActive = true
            showProKeyboardToolbar = true
        }
    }

    LaunchedEffect(consoleLogs.size) {
        if (consoleLogs.isNotEmpty() && !showDisplayView) {
            logListState.animateScrollToItem(consoleLogs.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (isImmersiveFullscreen) Color.Black else Color.Transparent)
            .padding(
                horizontal = if (isImmersiveFullscreen) 0.dp else 16.dp,
                vertical = if (isImmersiveFullscreen) 0.dp else 10.dp
            ),
        verticalArrangement = Arrangement.spacedBy(if (isImmersiveFullscreen) 0.dp else 8.dp)
    ) {
        // Sleek Uncluttered Top Bar + Compact Status Card (Hidden in fullscreen)
        AnimatedVisibility(visible = !isImmersiveFullscreen) {
            val tokens = LocalSnapVmThemeTokens.current
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        item {
                            FilterChip(
                                selected = showDisplayView,
                                onClick = { showDisplayView = true },
                                leadingIcon = {
                                    Icon(Icons.Default.DesktopWindows, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text("Screen", maxLines = 1, softWrap = false) },
                                colors = snapVmFilterChipColors(tokens),
                                border = snapVmFilterChipBorder(tokens, showDisplayView),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tab_vnc_display")
                            )
                        }
                        item {
                            val serialSelected = !showDisplayView && consoleSubTab == 0
                            FilterChip(
                                selected = serialSelected,
                                onClick = {
                                    consoleSubTab = 0
                                    showDisplayView = false
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text(if (serialHasPrompt) "Serial Ready" else "Serial", maxLines = 1, softWrap = false) },
                                colors = snapVmFilterChipColors(tokens),
                                border = snapVmFilterChipBorder(tokens, serialSelected),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tab_serial_console")
                            )
                        }
                        item {
                            val logsSelected = !showDisplayView && consoleSubTab == 1
                            FilterChip(
                                selected = logsSelected,
                                onClick = {
                                    consoleSubTab = 1
                                    showDisplayView = false
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text("Logs", maxLines = 1, softWrap = false) },
                                colors = snapVmFilterChipColors(tokens),
                                border = snapVmFilterChipBorder(tokens, logsSelected),
                                shape = tokens.buttonShape(),
                                modifier = Modifier.testTag("tab_qemu_logcat")
                            )
                        }
                        if (combinedRuntimeErrors.isNotEmpty() || showLiveErrorWindow) {
                            item {
                                FilterChip(
                                    selected = showLiveErrorWindow,
                                    onClick = {
                                        showDisplayView = true
                                        showLiveErrorWindow = !showLiveErrorWindow
                                        if (!showLiveErrorWindow) dismissedErrorCount = combinedRuntimeErrors.size
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.WarningAmber,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = "Errors (${combinedRuntimeErrors.size})",
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.error,
                                        containerColor = tokens.chipUnselectedContainerColor,
                                        labelColor = tokens.textPrimary
                                    ),
                                    border = snapVmFilterChipBorder(tokens, showLiveErrorWindow),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier.testTag("toggle_live_error_window_chip")
                                )
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (showDisplayView) {
                            IconButton(
                                onClick = toggleVmSoftKeyboard,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("toggle_pro_keyboard_button")
                            ) {
                                Icon(
                                    imageVector = if (softKeyboardActive) Icons.Default.KeyboardHide else Icons.Default.Keyboard,
                                    contentDescription = "Toggle Keyboard",
                                    tint = if (softKeyboardActive || showProKeyboardToolbar) tokens.primaryAccent else tokens.textSecondary
                                )
                            }
                            IconButton(
                                onClick = { showControlCenterDialog = true },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("open_display_tools_sheet_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = "VM Controls & Media",
                                    tint = if (showControlCenterDialog) tokens.primaryAccent else tokens.textPrimary
                                )
                            }
                            IconButton(
                                onClick = { onToggleFullscreen(true) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("enter_fullscreen_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Fullscreen,
                                    contentDescription = "Enter Fullscreen",
                                    tint = tokens.primaryAccent
                                )
                            }
                        } else {
                            IconButton(
                                onClick = onCopyLogs,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("copy_logs_button")
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy Logs", tint = tokens.primaryAccent)
                            }
                            IconButton(
                                onClick = onShareLogs,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("share_logs_button")
                            ) {
                                Icon(Icons.Default.Share, contentDescription = "Export Logs", tint = tokens.secondaryAccent)
                            }
                            IconButton(
                                onClick = onClearLogs,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("clear_logs_button")
                            ) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = "Clear Logs", tint = tokens.textSecondary)
                            }
                        }
                    }
                }
            }
        }

        if (showDisplayView) {
            // Single Compact Status & Quick-Control Card (no duplicate strips or clutter)
            AnimatedVisibility(visible = !isImmersiveFullscreen) {
                val tokens = LocalSnapVmThemeTokens.current
                val statusDotColor = when {
                    wineX11Frame != null -> Color(0xFF10B981)
                    vncConnectionState is VncConnectionState.Connected -> Color(0xFF10B981)
                    vncConnectionState is VncConnectionState.Error || processState == QemuProcessState.ERROR -> MaterialTheme.colorScheme.error
                    else -> Color(0xFFF59E0B)
                }
                val isHardwareEl2 = activeAccelStatus.contains("(Hardware)", ignoreCase = true) ||
                    activeAccelStatus.contains("Hardware", ignoreCase = true)
                val avfFallbackHint = remember(activeAccelStatus) {
                    if (activeAccelStatus.contains("AVF fallback:", ignoreCase = true)) {
                        activeAccelStatus.substringAfter("AVF fallback:", "").trim()
                    } else ""
                }
                val shortAccelBadge = when {
                    wineX11Frame != null -> "Wine X11 (Zero QEMU)"
                    activeAccelStatus.isBlank() -> ""
                    isHardwareEl2 -> "AVF EL2 (Hardware)"
                    avfFallbackHint.isNotEmpty() -> "QEMU TCG (Software) • $avfFallbackHint"
                    else -> "QEMU TCG (Software)"
                }
                val currentWineFrame = wineX11Frame
                val isWineContainerVm = activeVm?.let {
                    com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(it) ||
                        it.engineType == com.ruralerides.snapvm.engine.VirtualizationEngineType.FEX_WINE_DXVK
                } == true
                val statusSummary = when {
                    currentWineFrame != null -> "${currentWineFrame.width}×${currentWineFrame.height} • Winlator X11 :0"
                    isWineContainerVm -> "Wine WoW64 X11 :0 • ${processState.name}"
                    vncConnectionState is VncConnectionState.Connected -> "${vncConnectionState.width}×${vncConnectionState.height} • $vncCurrentFps FPS"
                    vncConnectionState is VncConnectionState.Connecting -> "Connecting :$displayPort..."
                    vncConnectionState is VncConnectionState.Error -> vncConnectionState.message
                    else -> "${processState.name} • :$displayPort"
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(tokens.surfaceColor)
                        .border(1.dp, tokens.borderColor.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    onRefreshLiveInspector()
                                    showInspectorDialog = true
                                },
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(statusDotColor)
                            )
                            Text(
                                text = statusSummary,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                color = if (vncConnectionState is VncConnectionState.Error) MaterialTheme.colorScheme.error else tokens.textPrimary,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (shortAccelBadge.isNotEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (isHardwareEl2) Color(0x2600E676) else Color(0x26FFAB00),
                                    border = BorderStroke(1.dp, if (isHardwareEl2) Color(0x8800E676) else Color(0x88FFAB00))
                                ) {
                                    Text(
                                        text = shortAccelBadge,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isHardwareEl2) Color(0xFF10B981) else Color(0xFFF59E0B),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (viewportZoom > 1.04f) {
                                ProKeyButton(
                                    label = "${String.format(Locale.US, "%.1fx", viewportZoom)} Reset",
                                    testTag = "reset_viewport_zoom_button",
                                    onClick = {
                                        viewportZoom = TouchInputCalibration.MIN_ZOOM
                                        viewportPan = Offset.Zero
                                    }
                                )
                            }
                            ProKeyButton(
                                label = cursorMode.label,
                                onClick = onToggleCursorMode,
                                testTag = "toggle_cursor_input_mode_button"
                            )
                            if (cursorMode == CursorInputMode.TRACKPAD_RELATIVE) {
                                ProKeyButton(
                                    label = "${String.format(Locale.US, "%.1fx", pointerSpeedScale)}",
                                    testTag = "cycle_pointer_speed_button",
                                    onClick = {
                                        val nextScale = when {
                                            pointerSpeedScale < 0.85f -> 1.0f
                                            pointerSpeedScale < 1.2f -> 1.4f
                                            pointerSpeedScale < 1.7f -> 2.0f
                                            pointerSpeedScale < 2.4f -> 2.5f
                                            else -> 0.7f
                                        }
                                        pointerSpeedScale = nextScale
                                        onPointerSpeedScaleChange(nextScale)
                                    }
                                )
                            }
                            ProKeyButton(
                                label = "Calibrate",
                                testTag = "touch_calibrate_button",
                                onClick = { showCalibrationDialog = true }
                            )
                            ProKeyButton(
                                label = scalingMode.label,
                                onClick = onCycleScalingMode
                            )
                            if (vncConnectionState is VncConnectionState.Connected || vncConnectionState is VncConnectionState.Connecting) {
                                IconButton(
                                    onClick = onDisconnectVnc,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("vnc_disconnect_button")
                                ) {
                                    Icon(Icons.Default.LinkOff, contentDescription = "Disconnect Display", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                }
                            } else {
                                IconButton(
                                    onClick = { onConnectVnc(displayPort) },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("vnc_connect_button")
                                ) {
                                    Icon(Icons.Default.Link, contentDescription = "Connect Display", tint = tokens.primaryAccent, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }

                    activeVm?.let { vm ->
                        val isoLabel = vm.driverIsoName?.ifBlank { null } ?: "No ISO"
                        val clickBadge = when {
                            (vncActiveButtonMask and 1) != 0 && (vncActiveButtonMask and 4) != 0 -> " • [L+R]"
                            (vncActiveButtonMask and 1) != 0 -> " • [L-CLICK]"
                            (vncActiveButtonMask and 4) != 0 -> " • [R-CLICK]"
                            else -> ""
                        }
                        val sandboxBadge = if (isSandboxSession) " • SANDBOX" else ""
                        Text(
                            text = "${vm.primaryImageName.ifBlank { "No Disk" }} • $isoLabel$sandboxBadge$clickBadge",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSandboxSession) Color(0xFFFFAB00) else tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { showControlCenterDialog = true }
                        )
                    }

                    AnimatedVisibility(visible = thermalThrottleStatus.isThrottled) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFF59E0B).copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("eco_thermal_battery_guard_banner"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.WarningAmber,
                                contentDescription = "Eco Guard Active",
                                tint = Color(0xFFF59E0B),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Eco Guard: ${thermalThrottleStatus.triggerReason ?: "Thermal Cap"} -> ${thermalThrottleStatus.effectiveFps} FPS",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFF59E0B),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            val hasActiveFrame = (vncConnectionState is VncConnectionState.Connected &&
                vncConnectionState.width > 0 &&
                vncConnectionState.height > 0) || wineX11Frame != null

            // Primary Edge-to-Edge Display Surface + Sibling Floating Fullscreen HUD (isolated from canvas pointerInput)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("vnc_framebuffer_container")
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (isImmersiveFullscreen || hasActiveFrame) {
                                Modifier.background(Color.Black)
                            } else {
                                Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color.Black)
                                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                            }
                        )
                        .focusRequester(surfaceFocusRequester)
                        .focusable()
                        .onPreviewKeyEvent { keyEvent ->
                            val nativeEvt = keyEvent.nativeKeyEvent
                            val nativeCode = nativeEvt.keyCode
                            val isDown = keyEvent.type == KeyEventType.KeyDown
                            val shouldIntercept =
                                nativeCode == KeyEvent.KEYCODE_ESCAPE ||
                                    nativeCode == KeyEvent.KEYCODE_META_LEFT ||
                                    nativeCode == KeyEvent.KEYCODE_META_RIGHT ||
                                    (nativeCode == KeyEvent.KEYCODE_TAB && nativeEvt.isAltPressed) ||
                                    (nativeCode in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12)
                            if (shouldIntercept) {
                                val keysym = KeySymMap.fromAndroidKeyEvent(nativeEvt, nativeCode)
                                if (keysym != null) {
                                    if (isDown && hapticsEnabled) onTriggerKeyHaptic()
                                    if (nativeCode == KeyEvent.KEYCODE_TAB && nativeEvt.isAltPressed && isDown) {
                                        onSendVncKeyWithModifiers(0xFF09, false, true, false, false)
                                    } else {
                                        onSendVncKeyRaw(keysym, isDown)
                                    }
                                    true
                                } else {
                                    false
                                }
                            } else {
                                false
                            }
                        }
                        .onKeyEvent { keyEvent ->
                            val nativeCode = keyEvent.nativeKeyEvent.keyCode
                            val isDown = keyEvent.type == KeyEventType.KeyDown
                            when (nativeCode) {
                                KeyEvent.KEYCODE_VOLUME_UP -> {
                                    onSetVncPointerButton(1, isDown)
                                    true
                                }
                                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                                    onSetVncPointerButton(4, isDown)
                                    true
                                }
                                else -> {
                                    val keysym = KeySymMap.fromAndroidKeyEvent(keyEvent.nativeKeyEvent, nativeCode)
                                    if (keysym != null) {
                                        if (isDown && hapticsEnabled) onTriggerKeyHaptic()
                                        onSendVncKeyRaw(keysym, isDown)
                                        true
                                    } else {
                                        false
                                    }
                                }
                            }
                        }
                        .onSizeChanged { canvasSize = it }
                        .pointerInput(Unit) {
                        // Single stable pointerInput(Unit) prevents VNC frame arrivals from
                        // canceling/restarting active drags mid-glide!
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (!latestSoftKeyboardActive) {
                                runCatching { surfaceFocusRequester.requestFocus() }
                            } else {
                                runCatching { imeFocusRequester.requestFocus() }
                            }

                            val activeWineImg = latestWineFrame
                            val (fbWidth, fbHeight) = if (activeWineImg != null) {
                                activeWineImg.width to activeWineImg.height
                            } else {
                                latestVncClient.currentFramebufferSize()
                            }
                            if (fbWidth <= 0 || fbHeight <= 0) return@awaitEachGesture
                            val fbMaxX = (fbWidth - 1).coerceAtLeast(0).toFloat()
                            val fbMaxY = (fbHeight - 1).coerceAtLeast(0).toFloat()
                            val downTimeMs = down.uptimeMillis
                            var lastEventTimeMs = downTimeMs
                            var totalTravelPx = 0f
                            var isMultiTouch = false
                            var isPinching = false
                            var prevMultiSpan = 0f
                            var twoFingerScrollAccum = 0f

                            fun applyPinchOrScroll(pressedChanges: List<androidx.compose.ui.input.pointer.PointerInputChange>): Pair<Int, Int> {
                                val p0 = pressedChanges[0].position
                                val p1 = pressedChanges[1].position
                                val span = hypot(p0.x - p1.x, p0.y - p1.y)
                                val d0 = pressedChanges[0].positionChange()
                                val d1 = pressedChanges[1].positionChange()
                                val avgDelta = (d0 + d1) / 2f
                                totalTravelPx += hypot(avgDelta.x, avgDelta.y)
                                val curSize = latestCanvasSize
                                val spanDelta = if (prevMultiSpan > 0f) abs(span - prevMultiSpan) else 0f
                                if (!isPinching && prevMultiSpan > 0f && spanDelta > 12f * latestDensity) {
                                    isPinching = true
                                }
                                if (isPinching && prevMultiSpan > 1f && span > 1f && curSize.width > 0 && curSize.height > 0) {
                                    val newZoom = (viewportZoom * (span / prevMultiSpan)).coerceIn(
                                        TouchInputCalibration.MIN_ZOOM,
                                        TouchInputCalibration.MAX_ZOOM
                                    )
                                    viewportZoom = newZoom
                                    val rect = TouchInputCalibration.computeDisplayViewportRect(
                                        canvasWidth = curSize.width.toFloat(),
                                        canvasHeight = curSize.height.toFloat(),
                                        fbWidth = fbWidth,
                                        fbHeight = fbHeight,
                                        scalingMode = latestScalingMode,
                                        zoomScale = newZoom,
                                        panX = viewportPan.x + avgDelta.x,
                                        panY = viewportPan.y + avgDelta.y
                                    )
                                    val (clampedX, clampedY) = TouchInputCalibration.clampPanOffset(
                                        panX = viewportPan.x + avgDelta.x,
                                        panY = viewportPan.y + avgDelta.y,
                                        canvasWidth = curSize.width.toFloat(),
                                        canvasHeight = curSize.height.toFloat(),
                                        zoomedWidth = rect.width,
                                        zoomedHeight = rect.height
                                    )
                                    viewportPan = if (newZoom <= 1.02f) Offset.Zero else Offset(clampedX, clampedY)
                                } else {
                                    val (steps, rem) = TouchInputCalibration.computeScrollWheelSteps(
                                        accumulatedPx = twoFingerScrollAccum,
                                        deltaPx = avgDelta.y,
                                        density = latestDensity,
                                        scrollSpeedMultiplier = latestTouchCal.scrollSpeedMultiplier,
                                        naturalScrolling = latestTouchCal.naturalScrolling
                                    )
                                    twoFingerScrollAccum = rem
                                    if (steps != 0) {
                                        val stepCount = abs(steps).coerceAtMost(5)
                                        val wheelMask = if (steps > 0) 16 else 8
                                        val px = trackpadX.toInt()
                                        val py = trackpadY.toInt()
                                        repeat(stepCount) {
                                            latestSendPointer(wheelMask, px, py)
                                            latestSendPointer(0, px, py)
                                        }
                                    }
                                }
                                prevMultiSpan = span
                                pressedChanges.forEach { it.consume() }
                                return trackpadX.toInt() to trackpadY.toInt()
                            }

                            if (latestCursorMode == CursorInputMode.DIRECT_TOUCH) {
                                val cSize = latestCanvasSize
                                if (cSize.width <= 0 || cSize.height <= 0) return@awaitEachGesture
                                val cal = latestTouchCal
                                var (lastVx, lastVy) = mapCanvasPointToFramebuffer(
                                    touchX = down.position.x,
                                    touchY = down.position.y,
                                    canvasWidth = cSize.width.toFloat(),
                                    canvasHeight = cSize.height.toFloat(),
                                    fbWidth = fbWidth,
                                    fbHeight = fbHeight,
                                    scalingMode = latestScalingMode,
                                    zoomScale = viewportZoom,
                                    panX = viewportPan.x,
                                    panY = viewportPan.y,
                                    calibrationOffsetX = cal.directTouchOffsetX,
                                    calibrationOffsetY = cal.directTouchOffsetY
                                )
                                trackpadX = lastVx.toFloat()
                                trackpadY = lastVy.toFloat()
                                var sentLeftDown = !cal.directTouchLongPressRightClick
                                var longPressTriggered = false
                                var longPressJob: Job? = null
                                if (sentLeftDown) {
                                    latestSendPointer(1, lastVx, lastVy)
                                } else {
                                    latestSendPointer(0, lastVx, lastVy)
                                    longPressJob = pointerCoroutineScope.launch {
                                        delay(420L)
                                        if (!longPressTriggered && !isMultiTouch && totalTravelPx < 6f * latestDensity) {
                                            longPressTriggered = true
                                            if (latestHapticsEnabled) latestTriggerHaptic()
                                            val px = trackpadX.toInt()
                                            val py = trackpadY.toInt()
                                            latestSendPointer(4, px, py)
                                            delay(36L)
                                            latestSendPointer(0, px, py)
                                        }
                                    }
                                }

                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val pressedChanges = event.changes.filter { it.pressed }
                                        val nowMs = event.changes.firstOrNull()?.uptimeMillis ?: downTimeMs
                                        if (pressedChanges.size >= 2) {
                                            if (!isMultiTouch) {
                                                longPressJob?.cancel()
                                                if (sentLeftDown) {
                                                    sentLeftDown = false
                                                    latestSendPointer(0, lastVx, lastVy)
                                                }
                                                isMultiTouch = true
                                                prevMultiSpan = hypot(
                                                    pressedChanges[0].position.x - pressedChanges[1].position.x,
                                                    pressedChanges[0].position.y - pressedChanges[1].position.y
                                                )
                                            }
                                            applyPinchOrScroll(pressedChanges)
                                        } else if (pressedChanges.size == 1 && !isMultiTouch) {
                                            val activeChange = pressedChanges.first()
                                            val delta = activeChange.positionChange()
                                            if (delta != Offset.Zero) {
                                                totalTravelPx += hypot(delta.x, delta.y)
                                                if (!longPressTriggered) {
                                                    if (!sentLeftDown && totalTravelPx >= 4.5f * latestDensity) {
                                                        longPressJob?.cancel()
                                                        sentLeftDown = true
                                                        latestSendPointer(1, lastVx, lastVy)
                                                    }
                                                    val curSize = latestCanvasSize
                                                    if (curSize.width > 0 && curSize.height > 0) {
                                                        val liveCal = latestTouchCal
                                                        val (vx, vy) = mapCanvasPointToFramebuffer(
                                                            touchX = activeChange.position.x,
                                                            touchY = activeChange.position.y,
                                                            canvasWidth = curSize.width.toFloat(),
                                                            canvasHeight = curSize.height.toFloat(),
                                                            fbWidth = fbWidth,
                                                            fbHeight = fbHeight,
                                                            scalingMode = latestScalingMode,
                                                            zoomScale = viewportZoom,
                                                            panX = viewportPan.x,
                                                            panY = viewportPan.y,
                                                            calibrationOffsetX = liveCal.directTouchOffsetX,
                                                            calibrationOffsetY = liveCal.directTouchOffsetY
                                                        )
                                                        lastVx = vx
                                                        lastVy = vy
                                                        trackpadX = vx.toFloat()
                                                        trackpadY = vy.toFloat()
                                                        latestSendPointer(if (sentLeftDown) 1 else 0, vx, vy)
                                                    }
                                                }
                                                activeChange.consume()
                                            }
                                        }
                                        if (pressedChanges.isEmpty()) {
                                            longPressJob?.cancel()
                                            if (isMultiTouch &&
                                                !isPinching &&
                                                cal.directTouchTwoFingerRightClick &&
                                                totalTravelPx < 24f * latestDensity &&
                                                (nowMs - downTimeMs) < 320L
                                            ) {
                                                if (latestHapticsEnabled) latestTriggerHaptic()
                                                pointerCoroutineScope.launch {
                                                    latestSendPointer(4, lastVx, lastVy)
                                                    delay(32L)
                                                    latestSendPointer(0, lastVx, lastVy)
                                                }
                                            } else if (!isMultiTouch && !longPressTriggered) {
                                                if (sentLeftDown) {
                                                    latestSendPointer(0, lastVx, lastVy)
                                                } else {
                                                    if (latestHapticsEnabled) latestTriggerHaptic()
                                                    pointerCoroutineScope.launch {
                                                        latestSendPointer(1, lastVx, lastVy)
                                                        delay(28L)
                                                        latestSendPointer(0, lastVx, lastVy)
                                                    }
                                                }
                                            }
                                            break
                                        }
                                    }
                                } finally {
                                    longPressJob?.cancel()
                                }
                            } else {
                                // TRACKPAD_RELATIVE: zero-touchSlop raw finger glide + double-tap-drag + 2-finger pinch/scroll/right-click
                                var holdLeftButton = (downTimeMs - lastSingleTapMs) in 1L..270L
                                if (holdLeftButton) {
                                    trackpadDraggingButton = true
                                    latestSendPointer(1, trackpadX.toInt(), trackpadY.toInt())
                                }

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressedChanges = event.changes.filter { it.pressed }
                                    val nowMs = event.changes.firstOrNull()?.uptimeMillis ?: downTimeMs
                                    val dtMs = (nowMs - lastEventTimeMs).coerceAtLeast(1L)
                                    lastEventTimeMs = nowMs

                                    if (pressedChanges.size >= 2) {
                                        if (holdLeftButton) {
                                            holdLeftButton = false
                                            trackpadDraggingButton = false
                                            latestSendPointer(0, trackpadX.toInt(), trackpadY.toInt())
                                        }
                                        if (!isMultiTouch) {
                                            isMultiTouch = true
                                            prevMultiSpan = hypot(
                                                pressedChanges[0].position.x - pressedChanges[1].position.x,
                                                pressedChanges[0].position.y - pressedChanges[1].position.y
                                            )
                                        }
                                        applyPinchOrScroll(pressedChanges)
                                    } else if (pressedChanges.size == 1 && !isMultiTouch) {
                                        val primary = pressedChanges.first()
                                        val delta = primary.positionChange()
                                        if (delta != Offset.Zero) {
                                            totalTravelPx += hypot(delta.x, delta.y)
                                            pointerAcceleration.speedScale = latestTouchCal.pointerSpeedScale
                                            pointerAcceleration.accelerationEnabled = latestTouchCal.trackpadAcceleration
                                            val (stepX, stepY) = pointerAcceleration.updateTrackpadDelta(
                                                dxPx = delta.x,
                                                dyPx = delta.y,
                                                density = latestDensity,
                                                fbWidth = fbWidth,
                                                fbHeight = fbHeight,
                                                dtMs = dtMs
                                            )
                                            if (stepX != 0f || stepY != 0f) {
                                                trackpadX = (trackpadX + stepX).coerceIn(0f, fbMaxX)
                                                trackpadY = (trackpadY + stepY).coerceIn(0f, fbMaxY)
                                                latestSendPointer(
                                                    if (holdLeftButton) 1 else 0,
                                                    trackpadX.toInt(),
                                                    trackpadY.toInt()
                                                )
                                            }
                                            primary.consume()
                                        }
                                    }

                                    if (pressedChanges.isEmpty()) {
                                        pointerAcceleration.clear()
                                        val px = trackpadX.toInt()
                                        val py = trackpadY.toInt()
                                        if (holdLeftButton) {
                                            trackpadDraggingButton = false
                                            latestSendPointer(0, px, py)
                                            lastSingleTapMs = 0L
                                        } else if (isMultiTouch &&
                                            !isPinching &&
                                            totalTravelPx < 24f * latestDensity &&
                                            (nowMs - downTimeMs) < 320L
                                        ) {
                                            if (latestHapticsEnabled) latestTriggerHaptic()
                                            pointerCoroutineScope.launch {
                                                latestSendPointer(4, px, py)
                                                delay(30L)
                                                latestSendPointer(0, px, py)
                                            }
                                        } else if (!isMultiTouch &&
                                            latestTouchCal.trackpadTapToClick &&
                                            totalTravelPx < 10f * latestDensity &&
                                            (nowMs - downTimeMs) < 260L
                                        ) {
                                            lastSingleTapMs = nowMs
                                            if (latestHapticsEnabled) latestTriggerHaptic()
                                            pointerCoroutineScope.launch {
                                                latestSendPointer(1, px, py)
                                                delay(28L)
                                                latestSendPointer(0, px, py)
                                            }
                                        }
                                        break
                                    }
                                }
                            }
                        }
                    }
                    .testTag("vnc_framebuffer_canvas"),
                contentAlignment = Alignment.Center
            ) {
                if (isExternalDisplayProjected) {
                    ExternalTouchpadModeSurface(
                        activeVmName = activeVm?.name ?: "Virtual Machine",
                        externalDisplayName = externalDisplays.firstOrNull()?.name ?: "External Monitor",
                        touchCalibration = touchCalibration,
                        onOpenCalibrate = { showCalibrationDialog = true },
                        onRelativeDelta = onSendRelativePointerDelta,
                        onMouseButton = onSetVncPointerButton,
                        onWheelStep = { wheelMask ->
                            onSendVncPointer(wheelMask, trackpadX.toInt(), trackpadY.toInt())
                            onSendVncPointer(0, trackpadX.toInt(), trackpadY.toInt())
                        },
                        onReturnDisplayToPhone = onToggleExternalDisplay
                    )
                } else if (activeVm?.headlessNoVnc == true) {
                    val rdpPort = QemuCommandBuilder.rdpHostPortForDisplayPort(displayPort)
                    val rdpAddress = "127.0.0.1:$rdpPort"
                    val clipboardMgr = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = 24.dp)
                            .testTag("headless_fast_rdp_viewport_card")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = "Headless Fast RDP Active",
                            tint = Color(0xFF00E676),
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = "Headless Fast RDP Mode (-display none)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "VNC framebuffer encoding is disabled to free CPU cycles. Connect with your Android RDP client at:",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFCBD5E1)
                        )
                        Text(
                            text = rdpAddress,
                            style = MaterialTheme.typography.headlineSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF38BDF8),
                            modifier = Modifier.testTag("headless_rdp_address_text")
                        )
                        if (activeAccelStatus.isNotBlank()) {
                            val isHardwareEl2 = activeAccelStatus.contains("Hardware", ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (isHardwareEl2) Color(0x3300E676) else Color(0x33FFAB00))
                                    .border(
                                        width = 1.dp,
                                        color = if (isHardwareEl2) Color(0xFF00E676) else Color(0xFFFFAB00),
                                        shape = RoundedCornerShape(999.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                    .testTag("live_accel_status_badge"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (isHardwareEl2) Icons.Default.Bolt else Icons.Default.Memory,
                                    contentDescription = "Active Virtualization Engine Mode",
                                    tint = if (isHardwareEl2) Color(0xFF00E676) else Color(0xFFFFCA28),
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = activeAccelStatus,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    clipboardMgr?.setPrimaryClip(android.content.ClipData.newPlainText("RDP Address", rdpAddress))
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("copy_headless_rdp_addr_btn")
                            ) {
                                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Copy $rdpAddress", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }
                            Button(
                                onClick = { onOpenExternalDisplay(QemuCommandBuilder.DISPLAY_RDP, displayPort) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("open_headless_rdp_client_btn")
                            ) {
                                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Open RDP Client", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                } else if (hasActiveFrame ||
                    runtimeProcessManager.activeH264DisplayBridge.collectAsStateWithLifecycle().value?.isHardwareDecodingActive == true
                ) {
                    IsolatedVmDisplayCanvas(
                        useNativeSurfaceRenderer = useNativeSurfaceRenderer,
                        vncClient = vncClient,
                        wineX11Frame = wineX11Frame,
                        vncTargetFps = if (thermalThrottleStatus.isThrottled) thermalThrottleStatus.effectiveFps else vncTargetFps,
                        renderScale = renderScale,
                        scalingMode = scalingMode,
                        cursorMode = cursorMode,
                        trackpadX = trackpadX,
                        trackpadY = trackpadY,
                        trackpadDraggingButton = trackpadDraggingButton,
                        vncActiveButtonMask = vncActiveButtonMask,
                        zoomScale = viewportZoom,
                        panX = viewportPan.x,
                        panY = viewportPan.y,
                        showPrecisionCrosshair = touchCalibration.showPrecisionCrosshair,
                        displayShaderFilter = displayShaderFilter,
                        arrSyncEnabled = arrSyncEnabled
                    )
                } else {
                    // Rich Live Bootloader & QEMU Diagnostic Overlay (Scrollable, never clips STDERR or actions!)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 16.dp, end = 16.dp, top = 58.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DesktopWindows,
                            contentDescription = null,
                            tint = if (processState == QemuProcessState.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                        val isWineOverlayVm = activeVm?.let {
                            com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(it) ||
                                it.engineType == com.ruralerides.snapvm.engine.VirtualizationEngineType.FEX_WINE_DXVK
                        } == true
                        Text(
                            text = when {
                                activeVm != null && isWineOverlayVm -> "${activeVm.name} • Wine WoW64 X11 :0 (Zero QEMU)"
                                activeVm != null -> "${activeVm.name} • ${activeVm.bootloaderMode}"
                                else -> "$displayBackend Display ($displayPort)"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                        val vncDiagText = if (isWineOverlayVm) {
                            "Wine X11 :0 • Process: ${processState.name} • Driver: ${activeVm?.adrenoDriverMode?.ifBlank { "TURNIP_ADRENO" } ?: "TURNIP_ADRENO"}"
                        } else {
                            when (vncConnectionState) {
                                is VncConnectionState.Connecting -> "Waiting for QEMU framebuffer on 127.0.0.1:$displayPort..."
                                is VncConnectionState.Connected -> "Connected (${vncConnectionState.width}x${vncConnectionState.height}), awaiting first frame..."
                                is VncConnectionState.Error -> vncConnectionState.message
                                is VncConnectionState.Disconnected -> "Process: ${processState.name} • GPU: ${activeVm?.gpuAccelMode ?: "VIRTIO_2D"}"
                            }
                        }
                        Text(
                            text = vncDiagText,
                            style = MaterialTheme.typography.labelMedium,
                            color = if ((!isWineOverlayVm && vncConnectionState is VncConnectionState.Error) || processState == QemuProcessState.ERROR) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.secondary
                            }
                        )
                        if (activeAccelStatus.isNotBlank()) {
                            val isHardwareEl2 = activeAccelStatus.contains("Hardware", ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (isHardwareEl2) Color(0x3300E676) else Color(0x33FFAB00)
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (isHardwareEl2) Color(0xFF00E676) else Color(0xFFFFAB00),
                                        shape = RoundedCornerShape(999.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                    .testTag("live_accel_status_badge"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (isHardwareEl2) Icons.Default.Bolt else Icons.Default.Memory,
                                    contentDescription = "Active Virtualization Engine Mode",
                                    tint = if (isHardwareEl2) Color(0xFF00E676) else Color(0xFFFFCA28),
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = activeAccelStatus,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2
                                )
                            }
                        }

                        // Scrollable live tail of QEMU stdout/stderr directly in the display viewport
                        val recentLogs = consoleLogs.takeLast(14)
                        if (recentLogs.isNotEmpty()) {
                            val diagScroll = rememberScrollState()
                            LaunchedEffect(recentLogs.size) {
                                diagScroll.animateScrollTo(diagScroll.maxValue)
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xCC0D131F))
                                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                                    .verticalScroll(diagScroll)
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "LIVE BOOT / STDERR OUTPUT",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                                recentLogs.forEach { log ->
                                    val displayLine = if (log.stream == "CMD" && log.text.length > 220) {
                                        log.text.take(220) + " ... [see Full Logcat]"
                                    } else {
                                        log.text
                                    }
                                    val liveLogColor = when (log.stream) {
                                        "STDERR", "EGL_ERR" -> MaterialTheme.colorScheme.error
                                        "VIRGL" -> Color(0xFF00E5FF)
                                        else -> Color(0xFFE2E8F0)
                                    }
                                    Text(
                                        text = "[${log.stream}] $displayLine",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = liveLogColor
                                    )
                                }
                            }
                        }

                        val isWineActionVm = activeVm?.let {
                            com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(it) ||
                                it.engineType == com.ruralerides.snapvm.engine.VirtualizationEngineType.FEX_WINE_DXVK
                        } == true
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!isWineActionVm) {
                                OutlinedButton(
                                    onClick = { onConnectVnc(displayPort) },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.testTag("reconnect_vnc_button")
                                ) {
                                    Text("Reconnect VNC", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    onToggleFullscreen(false)
                                    showDisplayView = false
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("open_full_logcat_button")
                            ) {
                                Text("Full Logcat", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            } // END OF VNC CANVAS BOX — Sibling overlay bars live OUTSIDE pointerInput(Unit) so horizontal toolbar slides never get stolen!

            // Persistent Fullscreen Edge Slider + Top HUD: independent sibling over the canvas
                if (isImmersiveFullscreen) {
                    val statusDotColor = when {
                        hasActiveFrame -> Color(0xFF00E676)
                        processState == QemuProcessState.ERROR -> Color(0xFFFF5252)
                        else -> Color(0xFFFFAB00)
                    }
                    val hudListState = rememberLazyListState()

                    // Screen-edge docked slider tab when HUD is collapsed: tap or swipe inward to open, drag vertically to reposition
                    if (!hudExpanded) {
                        var dragAccumX by remember { mutableFloatStateOf(0f) }
                        Row(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .offset { androidx.compose.ui.unit.IntOffset(0, edgeSliderOffsetY.toInt()) }
                                .clip(RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp))
                                .background(Color(0xD90B101B))
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
                                    shape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)
                                )
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { dragAccumX = 0f },
                                        onDragEnd = { dragAccumX = 0f },
                                        onDragCancel = { dragAccumX = 0f },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragAccumX += dragAmount.x
                                            if (dragAccumX < -28f) {
                                                dragAccumX = 0f
                                                hudExpanded = true
                                            } else {
                                                edgeSliderOffsetY = (edgeSliderOffsetY + dragAmount.y).coerceIn(-220f, 220f)
                                            }
                                        }
                                    )
                                }
                                .clickable { hudExpanded = true }
                                .padding(start = 10.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)
                                .testTag("fullscreen_hud_expand_button"),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.ChevronLeft,
                                contentDescription = "Slide Open Controls",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(statusDotColor)
                                )
                                Text(
                                    text = "${vncCurrentFps}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (thermalThrottleStatus.isThrottled) Color(0xFFFFC107) else Color.White,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(28.dp)
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.75f))
                            )
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = hudExpanded,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 6.dp, start = 8.dp, end = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(24.dp))
                                .background(Color(0xDE0B101B))
                                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f), RoundedCornerShape(24.dp))
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(
                                        onClick = { onToggleFullscreen(false) },
                                        modifier = Modifier
                                            .size(36.dp)
                                            .testTag("exit_fullscreen_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.FullscreenExit,
                                            contentDescription = "Exit Fullscreen",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(statusDotColor)
                                    )
                                    IconButton(
                                        onClick = { pointerCoroutineScope.launch { hudListState.animateScrollBy(-240f) } },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ChevronLeft,
                                            contentDescription = "Slide HUD left",
                                            tint = Color.White.copy(alpha = 0.85f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    LazyRow(
                                        state = hudListState,
                                        modifier = Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        contentPadding = PaddingValues(horizontal = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        item {
                                            ProKeyButton(if (softKeyboardActive) "Hide Keys" else "Keys") {
                                                toggleVmSoftKeyboard()
                                            }
                                        }
                                        item { ProKeyButton(cursorMode.label) { onToggleCursorMode() } }
                                        item { ProKeyButton(scalingMode.label) { onCycleScalingMode() } }
                                        item {
                                            Box {
                                                ProKeyButton("Media ▾", testTag = "hud_media_button") {
                                                    showHudMediaMenu = true
                                                }
                                                DropdownMenu(
                                                    expanded = showHudMediaMenu,
                                                    onDismissRequest = { showHudMediaMenu = false }
                                                ) {
                                                    DropdownMenuItem(
                                                        text = { Text(if (activeVm?.driverIsoName.isNullOrBlank()) "Mount ISO" else "Swap ISO") },
                                                        onClick = { showHudMediaMenu = false; onHotSwapIsoClick() }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("VirtIO Drivers ISO") },
                                                        onClick = { showHudMediaMenu = false; onMountVirtioDriversClick() }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Mount Disk") },
                                                        onClick = { showHudMediaMenu = false; onMountDiskClick() }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Eject ISO") },
                                                        onClick = { showHudMediaMenu = false; onEjectIsoClick() }
                                                    )
                                                    HorizontalDivider()
                                                    DropdownMenuItem(
                                                        text = { Text(if (shareServerRunning) "Share Folder (LIVE)" else "Share Folder") },
                                                        onClick = { showHudMediaMenu = false; onRefreshShareServer(); showShareDrawerDialog = true }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Snapshots (${snapshots.size})") },
                                                        onClick = { showHudMediaMenu = false; showSnapshotsDialog = true }
                                                    )
                                                }
                                            }
                                        }
                                        item {
                                            Box {
                                                ProKeyButton("Power ▾", testTag = "hud_power_button") {
                                                    showHudPowerMenu = true
                                                }
                                                DropdownMenu(
                                                    expanded = showHudPowerMenu,
                                                    onDismissRequest = { showHudPowerMenu = false }
                                                ) {
                                                    DropdownMenuItem(
                                                        text = { Text("Boot Any Key") },
                                                        onClick = { showHudPowerMenu = false; onSendBootAnyKey() }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("UEFI Setup (F2)") },
                                                        onClick = { showHudPowerMenu = false; onSendEnterUefiSetup() }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Boot Menu (F12)") },
                                                        onClick = { showHudPowerMenu = false; onSendBootMenu() }
                                                    )
                                                    HorizontalDivider()
                                                    DropdownMenuItem(
                                                        text = { Text(if (processState == QemuProcessState.PAUSED) "Resume VM" else "Pause VM") },
                                                        onClick = {
                                                            showHudPowerMenu = false
                                                            if (processState == QemuProcessState.PAUSED) onQmpResume() else onQmpPause()
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Reset / Reboot") },
                                                        onClick = { showHudPowerMenu = false; onQmpReset() }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("ACPI Power Off") },
                                                        onClick = { showHudPowerMenu = false; onQmpAcpiPowerdown() }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Warm Save & Exit") },
                                                        onClick = { showHudPowerMenu = false; onWarmBootSaveExit() }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Run in Background") },
                                                        onClick = { showHudPowerMenu = false; onMoveToBackground() }
                                                    )
                                                }
                                            }
                                        }
                                        item {
                                            Box {
                                                ProKeyButton("Macros ▾", testTag = "hud_macros_button") {
                                                    showHudMacrosMenu = true
                                                }
                                                DropdownMenu(
                                                    expanded = showHudMacrosMenu,
                                                    onDismissRequest = { showHudMacrosMenu = false }
                                                ) {
                                                    val isWinHud = activeVm?.osFamily.equals("Windows", ignoreCase = true) == true ||
                                                        activeVm?.name?.contains("Win", ignoreCase = true) == true
                                                    if (isWinHud) {
                                                        DropdownMenuItem(
                                                            text = {
                                                                Column {
                                                                    Text(
                                                                        "Fix Windows OOBELOCAL",
                                                                        fontWeight = FontWeight.Bold,
                                                                        color = MaterialTheme.colorScheme.primary
                                                                    )
                                                                    Text(
                                                                        "Shift+F10 -> BypassNRO + ms-cxh:localonly",
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                    )
                                                                }
                                                            },
                                                            onClick = {
                                                                showHudMacrosMenu = false
                                                                onBypassWin11Oobe()
                                                            },
                                                            modifier = Modifier.testTag("hud_bypass_win11_oobe_item")
                                                        )
                                                        HorizontalDivider()
                                                    }
                                                    DropdownMenuItem(
                                                        text = { Text("Type Clipboard", fontWeight = FontWeight.SemiBold) },
                                                        onClick = {
                                                            showHudMacrosMenu = false
                                                            onTypeClipboardViaQmp()
                                                        },
                                                        modifier = Modifier.testTag("hud_type_clipboard_button")
                                                    )
                                                    HorizontalDivider()
                                                    QmpClient.MacroCombo.entries.forEach { macro ->
                                                        DropdownMenuItem(
                                                            text = {
                                                                Column {
                                                                    Text(macro.label, fontWeight = FontWeight.Bold)
                                                                    Text(
                                                                        macro.description,
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                    )
                                                                }
                                                            },
                                                            onClick = {
                                                                showHudMacrosMenu = false
                                                                onSendMacro(macro)
                                                            },
                                                            modifier = Modifier.testTag("hud_macro_${macro.id}")
                                                        )
                                                    }
                                                    if (customMacros.isNotEmpty()) {
                                                        HorizontalDivider()
                                                        customMacros.forEach { cm ->
                                                            DropdownMenuItem(
                                                                text = { Text("${cm.label} (${cm.qcodes.joinToString("+")})", fontWeight = FontWeight.SemiBold) },
                                                                onClick = {
                                                                    showHudMacrosMenu = false
                                                                    onSendCustomMacro(cm)
                                                                }
                                                            )
                                                        }
                                                    }
                                                    HorizontalDivider()
                                                    DropdownMenuItem(
                                                        text = { Text("+ Add Custom Macro", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) },
                                                        onClick = {
                                                            showHudMacrosMenu = false
                                                            showAddMacroDialog = true
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                        item {
                                            Box {
                                                ProKeyButton("Tools ▾", testTag = "hud_tools_button") {
                                                    showHudToolsMenu = true
                                                }
                                                DropdownMenu(
                                                    expanded = showHudToolsMenu,
                                                    onDismissRequest = { showHudToolsMenu = false }
                                                ) {
                                                    DropdownMenuItem(
                                                        text = { Text("All VM Controls...") },
                                                        onClick = { showHudToolsMenu = false; showControlCenterDialog = true }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(if (perfHudFullContainer) "Close Perf Overlay" else "Perf Overlay") },
                                                        onClick = {
                                                            showHudToolsMenu = false
                                                            showPerfHud = true
                                                            onShowPerfHudDefaultChange(true)
                                                            perfHudFullContainer = !perfHudFullContainer
                                                            hudExpanded = false
                                                        },
                                                        modifier = Modifier.testTag("hud_perf_tab_button")
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Target FPS ($vncCurrentFps/$vncTargetFps)") },
                                                        onClick = { showHudToolsMenu = false; onCycleTargetFps() }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(if (audioMuted) "Unmute Audio" else "Mute Audio") },
                                                        onClick = { showHudToolsMenu = false; onToggleAudioMute() }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(if (showGamepadOverlay) "Hide Gamepad" else "Show Gamepad") },
                                                        onClick = { showHudToolsMenu = false; showGamepadOverlay = !showGamepadOverlay }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Live Inspector") },
                                                        onClick = {
                                                            showHudToolsMenu = false
                                                            onRefreshLiveInspector()
                                                            showInspectorDialog = true
                                                        },
                                                        modifier = Modifier.testTag("hud_inspector_button")
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("PiP Window") },
                                                        onClick = { showHudToolsMenu = false; onEnterPipMode() }
                                                    )
                                                    HorizontalDivider()
                                                    DropdownMenuItem(
                                                        text = { Text("Serial Console") },
                                                        onClick = {
                                                            showHudToolsMenu = false
                                                            consoleSubTab = 0
                                                            showDisplayView = false
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Full Logcat") },
                                                        onClick = {
                                                            showHudToolsMenu = false
                                                            onToggleFullscreen(false)
                                                            consoleSubTab = 1
                                                            showDisplayView = false
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                        if (combinedRuntimeErrors.isNotEmpty()) {
                                            item {
                                                ProKeyButton("Errors (${combinedRuntimeErrors.size})") {
                                                    showLiveErrorWindow = !showLiveErrorWindow
                                                    if (!showLiveErrorWindow) dismissedErrorCount = combinedRuntimeErrors.size
                                                }
                                            }
                                        }
                                    }
                                    IconButton(
                                        onClick = { pointerCoroutineScope.launch { hudListState.animateScrollBy(240f) } },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = "Slide HUD right",
                                            tint = Color.White.copy(alpha = 0.85f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { hudExpanded = false },
                                        modifier = Modifier
                                            .size(34.dp)
                                            .testTag("fullscreen_hud_collapse_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.KeyboardArrowUp,
                                            contentDescription = "Dock to Screen Edge",
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                    }

                    if (serialHasPrompt) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 12.dp, bottom = 14.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color(0xB809141C))
                                .border(1.dp, Color(0xFF00E676).copy(alpha = 0.7f), RoundedCornerShape(18.dp))
                                .clickable {
                                    consoleSubTab = 0
                                    showDisplayView = false
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                                .testTag("fullscreen_serial_ready_pill"),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF00E676))
                            )
                            Text(
                                text = "Serial Ready (ttyAMA0)",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                // Invisible Live-IME Input Proxy
                BasicTextField(
                    value = liveImeFieldValue,
                    onValueChange = { updated ->
                        val prevText = liveImeFieldValue.text
                        val newText = updated.text
                        when {
                            newText.length < prevText.length -> {
                                onSendVncKeyWithModifiers(0xFF08, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                            }
                            newText.length > prevText.length -> {
                                val added = if (newText.startsWith(prevText)) {
                                    newText.substring(prevText.length)
                                } else {
                                    newText.trimStart(' ')
                                }
                                added.forEach { ch ->
                                    if (ch == '\n') {
                                        onSendVncKeyWithModifiers(0xFF0D, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                    } else if (stickyCtrl || stickyAlt || stickySuper) {
                                        val sym = KeySymMap.unicodeToKeysym(ch.code)
                                        onSendVncKeyWithModifiers(sym, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                    } else {
                                        onSendVncText(ch.toString())
                                    }
                                }
                            }
                        }
                        liveImeFieldValue = TextFieldValue(" ", TextRange(1))
                    },
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Send
                    ),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            onSendVncKeyWithModifiers(0xFF0D, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                        }
                    ),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .size(1.dp)
                        .alpha(0f)
                        .focusRequester(imeFocusRequester)
                        .testTag("vm_live_soft_keyboard_proxy")
                )

                // Full-Width Performance HUD Bar that expands to cover the entire VM container screen
                if (showPerfHud && (hasActiveFrame || perfHudFullContainer)) {
                    com.ruralerides.snapvm.ui.components.CornerPerfHudOverlay(
                        activePid = activePid,
                        allocatedCores = activeVm?.cpuCores ?: 2,
                        vncFps = vncCurrentFps,
                        thermalTempC = thermalThrottleStatus.currentTempC,
                        batterySnapshot = batterySnapshot,
                        vmName = activeVm?.name ?: "Virtual Machine",
                        allocatedRamMb = activeVm?.ramLimitMb ?: 2048,
                        targetFps = vncTargetFps,
                        isThrottled = thermalThrottleStatus.isThrottled,
                        expandedFullContainer = perfHudFullContainer,
                        onExpandedChange = { perfHudFullContainer = it },
                        onHideHud = {
                            perfHudFullContainer = false
                            showPerfHud = false
                            onShowPerfHudDefaultChange(false)
                        },
                        modifier = if (perfHudFullContainer) {
                            Modifier.fillMaxSize()
                        } else {
                            Modifier
                                .align(Alignment.TopCenter)
                                .then(if (isImmersiveFullscreen && hudExpanded) Modifier.padding(top = 56.dp) else Modifier)
                        }
                    )
                }

                // Live Webcam MJPEG Bridge Pill
                if (webcamState.isStreaming) {
                    com.ruralerides.snapvm.ui.components.WebcamBridgeStatusPill(
                        state = webcamState,
                        onSwitchCamera = onSwitchWebcamCamera,
                        onStopWebcam = onToggleWebcam,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(bottom = 12.dp, end = 10.dp)
                    )
                }

                // Collapsible Floating Quick-Combo Bar (Ctrl+Alt+Del, Win, Win+R, Alt+Tab, Alt+F4, Esc, F1-F12)
                com.ruralerides.snapvm.ui.components.QuickComboFloatingBar(
                    visible = showQuickComboBar && !kioskModeLocked,
                    onSendCtrlAltDel = {
                        if (hapticsEnabled) onTriggerKeyHaptic()
                        onSendCtrlAltDel()
                    },
                    onSendCombo = { sym, c, a, s, w ->
                        if (hapticsEnabled) onTriggerKeyHaptic()
                        onSendVncKeyWithModifiers(sym, c, a, s, w)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                )

                // Kiosk Mode Unlock Pill
                if (kioskModeLocked) {
                    androidx.compose.material3.Surface(
                        shape = RoundedCornerShape(99.dp),
                        color = Color(0xCC991B1B),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 10.dp, bottom = 10.dp)
                            .clickable {
                                kioskPinInput = ""
                                kioskPinError = false
                                showKioskUnlockDialog = true
                            }
                            .testTag("kiosk_unlock_pill")
                    ) {
                        Text(
                            text = "Kiosk Mode • Tap to Unlock",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }

                // Per-VM Floating Live Error Monitor Window with 1-Tap Crash Auto-Fix
                if (showLiveErrorWindow) {
                    com.ruralerides.snapvm.ui.components.VmFloatingErrorWindow(
                        vmName = activeVm?.name ?: "Virtual Machine",
                        errors = combinedRuntimeErrors,
                        crashDiagnosis = crashDiagnosis,
                        onAutoFixAndRelaunch = if (crashDiagnosis != null) {
                            {
                                showLiveErrorWindow = false
                                onAutoFixAndRelaunch()
                            }
                        } else null,
                        onClearErrors = {
                            onClearVmErrors()
                            dismissedErrorCount = 0
                        },
                        onOpenFullLog = {
                            onToggleFullscreen(false)
                            consoleSubTab = 1
                            showDisplayView = false
                            showLiveErrorWindow = false
                        },
                        onCopyReport = onCopyLogs,
                        onDismiss = {
                            dismissedErrorCount = combinedRuntimeErrors.size
                            showLiveErrorWindow = false
                        },
                        onOpenAdbBridge = {
                            showAdbBridgeDialog = true
                        },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 10.dp, top = if (isImmersiveFullscreen) 56.dp else 10.dp, end = 10.dp)
                    )
                }

                if (showAdbBridgeDialog) {
                    com.ruralerides.snapvm.ui.components.AdbBridgeDialog(
                        onDismiss = { showAdbBridgeDialog = false },
                        onRelaunchVm = if (crashDiagnosis != null) {
                            {
                                showAdbBridgeDialog = false
                                onAutoFixAndRelaunch()
                            }
                        } else null
                    )
                }

                // Editable Virtual Gamepad Overlay (Play / Edit Drag Layout + Tactile Haptics)
                if (showGamepadOverlay) {
                    com.ruralerides.snapvm.ui.components.EditableTouchGamepadOverlay(
                        initialConfig = gamepadConfig,
                        onSendKeyRaw = { sym, down ->
                            if (down && hapticsEnabled) onTriggerGamepadHaptic()
                            onSendVncKeyRaw(sym, down)
                        },
                        onSendCombo = { sym, c, a, s, w ->
                            if (hapticsEnabled) onTriggerGamepadHaptic()
                            onSendVncKeyWithModifiers(sym, c, a, s, w)
                        },
                        onSaveConfig = onSaveGamepadConfig,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            // Pro Virtual Keyboard Toolbar (Smooth LazyRow + Chevron Nudges)
            AnimatedVisibility(visible = showProKeyboardToolbar) {
                val proKeyListState = rememberLazyListState()
                val fnKeyListState = rememberLazyListState()
                val tokens = LocalSnapVmThemeTokens.current
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(if (isImmersiveFullscreen) 0.dp else tokens.cardTopCornerRadius))
                        .background(tokens.surfaceColor.copy(alpha = if (isImmersiveFullscreen) 0.94f else 1f))
                        .border(
                            1.dp,
                            tokens.borderColor.copy(alpha = 0.65f),
                            RoundedCornerShape(if (isImmersiveFullscreen) 0.dp else tokens.cardTopCornerRadius)
                        )
                        .padding(8.dp)
                        .testTag("pro_virtual_keyboard_toolbar"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = { pointerCoroutineScope.launch { proKeyListState.animateScrollBy(-220f) } },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Default.ChevronLeft, contentDescription = "Slide keyboard bar left", tint = tokens.primaryAccent, modifier = Modifier.size(16.dp))
                        }
                        LazyRow(
                            state = proKeyListState,
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            item {
                                Box {
                                    ProKeyButton("Macros ▾", testTag = "quick_macros_button") {
                                        showQuickMacrosMenu = true
                                    }
                                    DropdownMenu(
                                        expanded = showQuickMacrosMenu,
                                        onDismissRequest = { showQuickMacrosMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Type Clipboard", fontWeight = FontWeight.SemiBold) },
                                            onClick = {
                                                showQuickMacrosMenu = false
                                                onTypeClipboardViaQmp()
                                            },
                                            modifier = Modifier.testTag("quick_type_clipboard_button")
                                        )
                                        HorizontalDivider()
                                        QmpClient.MacroCombo.entries.forEach { macro ->
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(macro.label, fontWeight = FontWeight.Bold)
                                                        Text(
                                                            macro.description,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    showQuickMacrosMenu = false
                                                    onSendMacro(macro)
                                                },
                                                modifier = Modifier.testTag("quick_macro_${macro.id}")
                                            )
                                        }
                                        if (customMacros.isNotEmpty()) {
                                            HorizontalDivider()
                                            customMacros.forEach { cm ->
                                                DropdownMenuItem(
                                                    text = { Text("${cm.label} (${cm.qcodes.joinToString("+")})", fontWeight = FontWeight.SemiBold) },
                                                    trailingIcon = {
                                                        IconButton(
                                                            onClick = { onDeleteCustomMacro(cm.id) },
                                                            modifier = Modifier.size(28.dp)
                                                        ) {
                                                            Icon(Icons.Default.Delete, contentDescription = "Delete macro", modifier = Modifier.size(16.dp))
                                                        }
                                                    },
                                                    onClick = {
                                                        showQuickMacrosMenu = false
                                                        onSendCustomMacro(cm)
                                                    }
                                                )
                                            }
                                        }
                                        HorizontalDivider()
                                        DropdownMenuItem(
                                            text = { Text("+ New Custom Macro", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) },
                                            onClick = {
                                                showQuickMacrosMenu = false
                                                showAddMacroDialog = true
                                            }
                                        )
                                    }
                                }
                            }
                            item {
                                ProKeyButton("Space", testTag = "pro_key_space") {
                                    onSendVncKeyWithModifiers(0x0020, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                }
                            }
                            item {
                                ProKeyButton("Enter", testTag = "pro_key_enter") {
                                    onSendVncKeyWithModifiers(0xFF0D, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                }
                            }
                            item {
                                ProKeyButton("Esc", testTag = "pro_key_esc") {
                                    onSendVncKeyWithModifiers(0xFF1B, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                }
                            }
                            item {
                                ProKeyButton("Tab") {
                                    onSendVncKeyWithModifiers(0xFF09, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                }
                            }
                            item { StickyModifierChip("Ctrl", stickyCtrl) { stickyCtrl = !stickyCtrl } }
                            item { StickyModifierChip("Alt", stickyAlt) { stickyAlt = !stickyAlt } }
                            item { StickyModifierChip("Shift", stickyShift) { stickyShift = !stickyShift } }
                            item { StickyModifierChip("Win", stickySuper) { stickySuper = !stickySuper } }
                            item {
                                ProKeyButton("Bksp") {
                                    onSendVncKeyWithModifiers(0xFF08, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                }
                            }
                            item {
                                ProKeyButton("←") {
                                    onSendVncKeyWithModifiers(0xFF51, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                }
                            }
                            item {
                                ProKeyButton("↑") {
                                    onSendVncKeyWithModifiers(0xFF52, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                }
                            }
                            item {
                                ProKeyButton("↓") {
                                    onSendVncKeyWithModifiers(0xFF54, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                }
                            }
                            item {
                                ProKeyButton("→") {
                                    onSendVncKeyWithModifiers(0xFF53, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                }
                            }
                            item {
                                StickyModifierChip("F1-F12", showFunctionKeysRow) {
                                    showFunctionKeysRow = !showFunctionKeysRow
                                }
                            }
                            item {
                                ProKeyButton("Ctrl+Alt+Del") {
                                    onSendCtrlAltDel()
                                }
                            }
                        }
                        IconButton(
                            onClick = { pointerCoroutineScope.launch { proKeyListState.animateScrollBy(220f) } },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Default.ChevronRight, contentDescription = "Slide keyboard bar right", tint = tokens.primaryAccent, modifier = Modifier.size(16.dp))
                        }
                    }

                    AnimatedVisibility(visible = showFunctionKeysRow) {
                        LazyRow(
                            state = fnKeyListState,
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items((1..12).toList()) { fn ->
                                val keysym = 0xFFBE + (fn - 1)
                                ProKeyButton("F$fn") {
                                    onSendVncKeyWithModifiers(keysym, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (cursorMode == CursorInputMode.TRACKPAD_RELATIVE) {
                            ProKeyButton("L-Click") {
                                onSendVncPointer(1, trackpadX.toInt(), trackpadY.toInt())
                                onSendVncPointer(0, trackpadX.toInt(), trackpadY.toInt())
                            }
                            ProKeyButton("R-Click") {
                                onSendVncPointer(4, trackpadX.toInt(), trackpadY.toInt())
                                onSendVncPointer(0, trackpadX.toInt(), trackpadY.toInt())
                            }
                        }

                        val submitTextOrEnter: () -> Unit = {
                            if (textToSend.isNotEmpty()) {
                                onSendVncText(textToSend)
                                textToSend = ""
                            } else {
                                onSendVncKeyWithModifiers(0xFF0D, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                            }
                        }

                        OutlinedTextField(
                            value = textToSend,
                            onValueChange = { textToSend = it },
                            singleLine = true,
                            label = { Text("Type text / command to guest") },
                            keyboardOptions = KeyboardOptions(
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Send
                            ),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (textToSend.isNotEmpty()) {
                                        onSendVncText(textToSend + "\n")
                                        textToSend = ""
                                    } else {
                                        onSendVncKeyWithModifiers(0xFF0D, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                                    }
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("vnc_keyboard_input")
                        )
                        IconButton(
                            onClick = submitTextOrEnter,
                            modifier = Modifier.testTag("vnc_keyboard_send_button")
                        ) {
                            Icon(Icons.Default.Send, contentDescription = "Send Keys or Enter", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        } else {
            // Live Serial Console (ttyAMA0) OR QEMU Process stdout / stderr / QMP Console (works in fullscreen too)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF06090F))
                    .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        ProKeyButton(
                            label = if (consoleSubTab == 0) "[Serial ttyAMA0]" else "Serial ttyAMA0",
                            testTag = "subtab_serial_tty"
                        ) { consoleSubTab = 0 }
                        ProKeyButton(
                            label = if (consoleSubTab == 1) "[Logcat / HMP]" else "Logcat / HMP",
                            testTag = "subtab_qemu_logcat"
                        ) { consoleSubTab = 1 }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (isImmersiveFullscreen) {
                            OutlinedButton(
                                onClick = { showDisplayView = true },
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("Back to Display", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Button(
                            onClick = onShareLogs,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.primary
                            ),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.testTag("export_crash_logs_button")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Export Log", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (consoleSubTab == 0) {
                    val serialScrollState = rememberScrollState()
                    LaunchedEffect(serialConsoleText.length) {
                        serialScrollState.animateScrollTo(serialScrollState.maxValue)
                    }
                    Text(
                        text = "Interactive Guest Serial UART (ttyAMA0) • Cloud/ARM64 Linux login & systemd output streams here in real time",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF020408))
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                            .padding(10.dp)
                            .verticalScroll(serialScrollState)
                    ) {
                        Text(
                            text = serialConsoleText.ifEmpty {
                                "Waiting for guest serial UART output (ttyAMA0)...\nTip: Linux ARM64 cloud/virt images (Debian NoCloud, Alpine, Ubuntu Server) send systemd boot progress and their login prompt here even if VGA pauses on make-ssl-cert."
                            },
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = if (serialConsoleText.isNotEmpty()) Color(0xFF80FFEA) else Color(0xFF94A3B8)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ProKeyButton("Enter") { onSendSerialText("\r") }
                        ProKeyButton("root") { onSendSerialText("root\r") }
                        ProKeyButton("Space") { onSendSerialText(" ") }
                        ProKeyButton("Tab") { onSendSerialText("\t") }
                        ProKeyButton("Ctrl+C") { onSendSerialText("\u0003") }
                        ProKeyButton("Ctrl+D") { onSendSerialText("\u0004") }
                        ProKeyButton("systemctl status") { onSendSerialText("systemctl --failed\r") }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = serialCommandText,
                            onValueChange = { serialCommandText = it },
                            singleLine = true,
                            label = { Text("Send command to Serial ttyAMA0 (e.g. root, ls, ip a)") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    onSendSerialText(serialCommandText + "\r")
                                    serialCommandText = ""
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("serial_console_command_input")
                        )
                        IconButton(
                            onClick = {
                                onSendSerialText(serialCommandText + "\r")
                                serialCommandText = ""
                            },
                            modifier = Modifier.testTag("serial_console_send_button")
                        ) {
                            Icon(Icons.Default.Send, contentDescription = "Send Serial Command", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                } else {
                    if (activeCommandLine.isNotBlank()) {
                        Text(
                            text = "$ $activeCommandLine",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    val virglDiagnostics = consoleLogs.filter { it.stream == "VIRGL" || it.stream == "EGL_ERR" }
                    if (virglDiagnostics.isNotEmpty()) {
                        val hasEglErr = virglDiagnostics.any { it.stream == "EGL_ERR" }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (hasEglErr) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f) else Color(0xFF00E5FF).copy(alpha = 0.12f),
                            border = BorderStroke(
                                1.dp,
                                if (hasEglErr) MaterialTheme.colorScheme.error.copy(alpha = 0.7f) else Color(0xFF00E5FF).copy(alpha = 0.55f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = if (hasEglErr) "EGL / VirGL 3D Init Error Detected" else "EGL / VirGL 3D Pipeline Active",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (hasEglErr) MaterialTheme.colorScheme.error else Color(0xFF00E5FF)
                                )
                                virglDiagnostics.takeLast(4).forEach { diag ->
                                    Text(
                                        text = "[${diag.stream}] ${diag.text}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (diag.stream == "EGL_ERR") MaterialTheme.colorScheme.error else Color(0xFFE2E8F0)
                                    )
                                }
                            }
                        }
                    }

                    LazyColumn(
                        state = logListState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("qemu_logcat_list"),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(consoleLogs) { line ->
                            val lineColor = when (line.stream) {
                                "STDERR", "EGL_ERR" -> MaterialTheme.colorScheme.error
                                "VIRGL" -> Color(0xFF00E5FF)
                                "CMD" -> MaterialTheme.colorScheme.primary
                                "QMP" -> Color(0xFFB388FF)
                                "PREFLIGHT" -> MaterialTheme.colorScheme.secondary
                                "SYSTEM" -> Color(0xFFFFAB00)
                                else -> Color(0xFFE2E8F0)
                            }
                            Text(
                                text = "[${line.timestamp}] [${line.stream}] ${line.text}",
                                style = MaterialTheme.typography.labelSmall,
                                color = lineColor
                            )
                        }
                    }

                    // Live QMP / HMP Monitor Interactive Command Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("info status", "info block", "info network", "info usb", "info qtree").forEach { quickCmd ->
                            ProKeyButton(quickCmd) { onRunCustomHmpCommand(quickCmd) }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = hmpCommandText,
                            onValueChange = { hmpCommandText = it },
                            singleLine = true,
                            label = { Text("Live QEMU HMP Monitor Command (e.g. info kvm, info cpus)") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("qmp_hmp_command_input")
                        )
                        IconButton(
                            onClick = {
                                if (hmpCommandText.isNotBlank()) {
                                    onRunCustomHmpCommand(hmpCommandText)
                                    hmpCommandText = ""
                                }
                            },
                            modifier = Modifier.testTag("qmp_hmp_command_send_button")
                        ) {
                            Icon(Icons.Default.Send, contentDescription = "Run HMP Command", tint = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
        }
    }

    if (showSnapshotsDialog) {
        val vmSnapshots = snapshots.filter { it.vmId == activeVm?.id }
        AlertDialog(
            onDismissRequest = { showSnapshotsDialog = false },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Save,
                        contentDescription = "Snapshots",
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text("Live VM Snapshots (QMP)")
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Instantly freeze or restore QCOW2 virtual machine state via QMP savevm / loadvm commands.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = newSnapshotTag,
                        onValueChange = { newSnapshotTag = it.replace(" ", "_") },
                        label = { Text("New Snapshot Tag") },
                        placeholder = { Text("e.g. clean_install_point") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("snapshot_tag_input")
                    )

                    Button(
                        onClick = {
                            val tag = newSnapshotTag.ifBlank { "snap_${System.currentTimeMillis() / 1000}" }
                            onSaveSnapshot(tag)
                            newSnapshotTag = ""
                            showSnapshotsDialog = false
                        },
                        enabled = processState == QemuProcessState.RUNNING || processState == QemuProcessState.PAUSED,
                        modifier = Modifier.fillMaxWidth().testTag("take_snapshot_button")
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Freeze Live State (savevm)")
                    }

                    Text(
                        text = "Existing Snapshots (${vmSnapshots.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    if (vmSnapshots.isEmpty()) {
                        Text(
                            text = "No saved snapshots for this VM yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        vmSnapshots.forEach { snap ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = snap.tag,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = snap.description,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            onLoadSnapshot(snap)
                                            showSnapshotsDialog = false
                                        },
                                        modifier = Modifier.testTag("restore_snap_${snap.tag}")
                                    ) {
                                        Text("Load", style = MaterialTheme.typography.labelSmall)
                                    }
                                    IconButton(
                                        onClick = { onDeleteSnapshot(snap) },
                                        modifier = Modifier.size(32.dp).testTag("delete_snap_${snap.tag}")
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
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
            },
            confirmButton = {
                Button(onClick = { showSnapshotsDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    if (showInspectorDialog) {
        val inspectorAvfCap = remember(showInspectorDialog) {
            com.ruralerides.snapvm.engine.AvfVirtualMachineRunner.probeAvfCapabilities(context)
        }
        AlertDialog(
            onDismissRequest = { showInspectorDialog = false },
            title = { Text("QEMU & AVF Live Inspector", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .testTag("qmp_inspector_dialog"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "AVF / EL2 Hypervisor Telemetry",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "VM Engine: ${activeVm?.engineType ?: "QEMU"} (${activeVm?.architecture ?: "?"}) • Active: ${activeAccelStatus.ifBlank { "QEMU TCG (Software)" }}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = inspectorAvfCap.statusBadgeLabel(),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (inspectorAvfCap.canRunNonProtectedVm) Color(0xFF10B981) else Color(0xFFF59E0B)
                            )
                            Text(
                                text = inspectorAvfCap.toDiagnosticSummary(),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val avfWhyText = when {
                                activeAccelStatus.contains("AVF EL2 (Hardware)", ignoreCase = true) ->
                                    "Running natively on Android AVF EL2 hardware."
                                activeVm?.engineType == com.ruralerides.snapvm.engine.VirtualizationEngineType.QEMU ->
                                    "This VM is configured to boot with QEMU TCG directly. To attempt AVF on supported hosts, switch Engine to AVF / Microdroid EL2 in Edit VM."
                                inspectorAvfCap.capabilitiesMask != null && !inspectorAvfCap.canRunNonProtectedVm ->
                                    "Host EL2 firmware reports CAPABILITY_NON_PROTECTED_VM=0 (Protected Microdroid only). Unsigned custom OSes (like Windows 11 ARM64) cannot run as Protected VMs and automatically route to tuned QEMU TCG."
                                !inspectorAvfCap.isDirectOrAdbReady ->
                                    "AVF permissions (MANAGE_VIRTUAL_MACHINE) and Wireless ADB are not granted yet. Pair Wireless ADB Bridge to unlock AVF / Microdroid EL2."
                                else ->
                                    "Check Logs tab ([AVF-PROBE] / [AVF-ROUTER]) for the exact AVF fallback detail."
                            }
                            Text(
                                text = avfWhyText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!inspectorAvfCap.hasManageVmPermission || !inspectorAvfCap.isAdbPairedOrSaved) {
                                OutlinedButton(
                                    onClick = {
                                        showInspectorDialog = false
                                        showAdbBridgeDialog = true
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("inspector_open_adb_bridge_btn")
                                ) {
                                    Text("Open Wireless ADB & AVF Bridge", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    if (liveInspector == null) {
                        Text(
                            text = "No active QMP snapshot loaded. Start a VM and tap Refresh to query QEMU runtime telemetry.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = "QEMU ${liveInspector.qemuVersion} • State: ${liveInspector.status}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "KVM Accel: ${if (liveInspector.kvmEnabled) "Enabled" else if (liveInspector.kvmPresent) "Present (Off)" else "TCG Software"}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        liveInspector.balloonActualMb?.let { mb ->
                            Text(
                                text = "VirtIO Balloon Actual RAM: $mb MB",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        if (liveInspector.blockDevices.isNotEmpty()) {
                            Text(
                                text = "Attached Block Devices (${liveInspector.blockDevices.size})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            liveInspector.blockDevices.forEach { dev ->
                                val target = dev.insertedFile?.substringAfterLast('/') ?: if (dev.trayOpen) "(tray open)" else "(empty)"
                                val roLabel = if (dev.readOnly) "RO" else "RW"
                                Text(
                                    text = "• ${dev.device} [$roLabel]: $target",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onRefreshLiveInspector,
                            modifier = Modifier.weight(1f).testTag("qmp_inspector_refresh")
                        ) {
                            Text("Refresh", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = { onSetGuestNicLink(true) },
                            modifier = Modifier.weight(1f).testTag("qmp_nic_up_button")
                        ) {
                            Text("NIC Up", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = { onSetGuestNicLink(false) },
                            modifier = Modifier.weight(1f).testTag("qmp_nic_down_button")
                        ) {
                            Text("NIC Down", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    OutlinedButton(
                        onClick = onInjectGuestNmi,
                        modifier = Modifier.fillMaxWidth().testTag("qmp_inject_nmi_button")
                    ) {
                        Text("Inject Non-Maskable Interrupt (NMI)", style = MaterialTheme.typography.labelSmall)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onPingGuestAgent,
                            modifier = Modifier.weight(1f).testTag("qga_ping_button")
                        ) {
                            Text("Ping QGA", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = onSyncGuestClock,
                            modifier = Modifier.weight(1f).testTag("qga_sync_clock_button")
                        ) {
                            Text("Sync Clock", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    OutlinedButton(
                        onClick = onExportCrashDump,
                        modifier = Modifier.fillMaxWidth().testTag("qmp_export_crash_dump_button")
                    ) {
                        Text("Export Windows Crash Dump (vmcoreinfo)", style = MaterialTheme.typography.labelSmall)
                    }

                    if (secondaryVmName != null) {
                        OutlinedButton(
                            onClick = onStopSlot2,
                            modifier = Modifier.fillMaxWidth().testTag("qmp_stop_slot2_button")
                        ) {
                            Text("Stop Dual-VM Slot 2 ($secondaryVmName • ${secondaryProcessState.name})", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showInspectorDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    if (showLanQrDialog) {
        com.ruralerides.snapvm.ui.components.LanQrRemoteDialog(
            state = lanRemoteState,
            onToggleLanStream = onToggleLanStream,
            onDismiss = { showLanQrDialog = false }
        )
    }

    if (showAudioMixerDialog) {
        com.ruralerides.snapvm.ui.components.AudioMixerModalDialog(
            audioStreaming = audioStreaming,
            audioMuted = audioMuted,
            audioVolume = audioVolume,
            latencyMode = audioLatencyMode,
            pttMicActive = pttMicActive,
            onToggleMute = onToggleAudioMute,
            onVolumeChange = onAudioVolumeChange,
            onSelectLatencyMode = onAudioLatencyModeChange,
            onPttMicStateChange = { active ->
                if (active) {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (granted) onPttMicChange(true) else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    onPttMicChange(false)
                }
            },
            onDismiss = { showAudioMixerDialog = false }
        )
    }

    lastOcrResult?.let { ocr ->
        com.ruralerides.snapvm.ui.components.GuestOcrResultDialog(
            result = ocr,
            onDismiss = onDismissOcr
        )
    }

    lastBenchmarkCard?.let { card ->
        com.ruralerides.snapvm.ui.components.BenchmarkFlexCardDialog(
            cardResult = card,
            onDismiss = onDismissBenchmarkCard
        )
    }

    if (showShaderPickerDialog) {
        AlertDialog(
            onDismissRequest = { showShaderPickerDialog = false },
            title = { Text("Display Filter (AGSL Shaders)", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            "Android 13+ AGSL RuntimeShader active. Choose an upscaling or retro CRT/phosphor filter:"
                        } else {
                            "AGSL shaders require Android 13+. Selections will safely render native frames on this OS."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    com.ruralerides.snapvm.engine.DisplayShaderFilter.entries.forEach { filter ->
                        val selected = displayShaderFilter == filter
                        OutlinedButton(
                            onClick = {
                                onSelectDisplayShaderFilter(filter)
                                showShaderPickerDialog = false
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shader_filter_${filter.name.lowercase()}")
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = if (selected) "✓ ${filter.label}" else filter.label,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                                Text(
                                    text = filter.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showShaderPickerDialog = false }) { Text("Done") }
            }
        )
    }

    if (showKioskUnlockDialog) {
        AlertDialog(
            onDismissRequest = { showKioskUnlockDialog = false },
            title = { Text("Unlock Kiosk Mode", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Enter your Kiosk PIN to restore SnapVM Studio controls.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = kioskPinInput,
                        onValueChange = {
                            kioskPinInput = it
                            kioskPinError = false
                        },
                        label = { Text("Kiosk PIN") },
                        singleLine = true,
                        isError = kioskPinError,
                        modifier = Modifier.fillMaxWidth().testTag("kiosk_unlock_pin_input")
                    )
                    if (kioskPinError) {
                        Text("Incorrect PIN.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (onUnlockKiosk(kioskPinInput)) {
                            showKioskUnlockDialog = false
                        } else {
                            kioskPinError = true
                        }
                    },
                    modifier = Modifier.testTag("kiosk_unlock_confirm_btn")
                ) {
                    Text("Unlock")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showKioskUnlockDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showShareDrawerDialog) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        AlertDialog(
            onDismissRequest = { showShareDrawerDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.FolderShared, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Host-to-Guest Share (HTTP + WebDAV)", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .testTag("share_drawer_dialog"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (shareServerRunning) {
                            "Active Root: $shareServerRootLabel\nGuest HTTP: $shareServerGuestUrl\nWindows Map Drive: $shareServerWebDavPath"
                        } else {
                            "Loopback 127.0.0.1 HTTP & WebDAV server. Start it to transfer files between Android and Windows/Linux (10.0.2.2) with zero drag or VirtIOFS bugs."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { if (shareServerRunning) onStopShareServer() else onStartShareServer() },
                            modifier = Modifier.weight(1f).testTag("share_drawer_toggle_button")
                        ) {
                            Text(if (shareServerRunning) "Stop Server" else "Start Server", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = { shareUploadPickerLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f).testTag("share_drawer_upload_button")
                        ) {
                            Text("Upload File", maxLines = 1, softWrap = false)
                        }
                    }
                    if (shareServerRunning && shareServerGuestUrl.isNotBlank()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { cm?.setPrimaryClip(ClipData.newPlainText("Guest HTTP URL", shareServerGuestUrl)) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Copy HTTP URL", style = MaterialTheme.typography.labelSmall) }
                            OutlinedButton(
                                onClick = { cm?.setPrimaryClip(ClipData.newPlainText("Guest WebDAV Path", shareServerWebDavPath)) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Copy Win Drive", style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                    HorizontalDivider()
                    Text("Shared Files (${shareServerFiles.size})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    if (shareServerFiles.isEmpty()) {
                        Text("No files in shared folder yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        shareServerFiles.take(15).forEach { f ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = f.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onDeleteShareServerFile(f.relativePath) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete shared file", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = { showShareDrawerDialog = false }) { Text("Close") } }
        )
    }

    if (showUsbMicDialog) {
        AlertDialog(
            onDismissRequest = { showUsbMicDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Usb, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("USB OTG & Mic Bridge", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .testTag("usb_mic_drawer_dialog"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Host Microphone (16kHz PCM)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Text("Opt-in live mic bridge for guest audio input", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = micCapturing,
                            onCheckedChange = { enable ->
                                if (enable) {
                                    val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                    if (hasPerm) {
                                        onSetMicPassthrough(true)
                                    } else {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                } else {
                                    onSetMicPassthrough(false)
                                }
                            },
                            modifier = Modifier.testTag("usb_drawer_mic_switch")
                        )
                    }
                    if (micCapturing) {
                        LinearProgressIndicator(progress = { micLevel.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Connected USB OTG Devices (${usbDevices.size})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        OutlinedButton(onClick = onRefreshUsbDevices) { Text("Refresh", style = MaterialTheme.typography.labelSmall) }
                    }
                    if (usbDevices.isEmpty()) {
                        Text("Plug in a USB-C gamepad, flash drive, or DAC to enumerate OTG devices.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        usbDevices.forEach { dev ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(dev.displayLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                    Text("${dev.classLabel} • ${dev.interfaceCount} ifaces", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (dev.hasPermission) {
                                    Text("Authorized", style = MaterialTheme.typography.labelSmall, color = Color(0xFF10B981), fontWeight = FontWeight.Bold)
                                } else {
                                    OutlinedButton(onClick = { onRequestUsbPermission(dev.deviceId) }) {
                                        Text("Allow", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = { showUsbMicDialog = false }) { Text("Done") } }
        )
    }

    if (showAddMacroDialog) {
        AlertDialog(
            onDismissRequest = { showAddMacroDialog = false },
            title = { Text("New Custom Key Macro", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newMacroLabel,
                        onValueChange = { newMacroLabel = it },
                        label = { Text("Button Label (e.g. Task Mgr)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("new_macro_label_input")
                    )
                    OutlinedTextField(
                        value = newMacroCombo,
                        onValueChange = { newMacroCombo = it },
                        label = { Text("QEMU Key Combo (e.g. ctrl+shift+esc)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("new_macro_combo_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAddCustomMacro(newMacroLabel, newMacroCombo)
                        newMacroLabel = ""
                        showAddMacroDialog = false
                    },
                    enabled = newMacroLabel.isNotBlank() && newMacroCombo.isNotBlank(),
                    modifier = Modifier.testTag("save_new_macro_button")
                ) { Text("Save Macro") }
            },
            dismissButton = {
                OutlinedButton(onClick = { showAddMacroDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showControlCenterDialog) {
        val tokens = LocalSnapVmThemeTokens.current
        val isWinVm = activeVm?.osFamily.equals("Windows", ignoreCase = true) == true ||
            activeVm?.name?.contains("Win", ignoreCase = true) == true
        val isArm64Vm = activeVm?.architecture == QemuCommandBuilder.ARCH_AARCH64
        val showQxlOption = isWinVm && !isArm64Vm && activeVm?.vgaCard in setOf("qxl", "qxl-vga", "intel-gvt-vgpu")
        AlertDialog(
            onDismissRequest = { showControlCenterDialog = false },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = tokens.primaryAccent)
                        Text("VM Control Center", fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = { showControlCenterDialog = false }) {
                        Icon(Icons.Default.Close, contentDescription = "Close VM Control Center")
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .testTag("vm_control_center_dialog"),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Media & Drives", style = MaterialTheme.typography.labelMedium, color = tokens.primaryAccent, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        QmpActionChip(
                            icon = Icons.Default.Album,
                            label = if (activeVm?.driverIsoName.isNullOrBlank()) "Mount ISO" else "Swap ISO",
                            onClick = { showControlCenterDialog = false; onHotSwapIsoClick() },
                            testTag = "qmp_hotswap_iso_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Album,
                            label = "VirtIO Drivers ISO",
                            onClick = { showControlCenterDialog = false; onMountVirtioDriversClick() },
                            testTag = "qmp_mount_virtio_drivers_button"
                        )
                        if (showQxlOption) {
                            QmpActionChip(
                                icon = Icons.Default.Album,
                                label = "QXL Driver",
                                onClick = { showControlCenterDialog = false; onMountQuickQxlDriverClick() },
                                testTag = "qmp_mount_qxl_driver_button"
                            )
                        }
                        QmpActionChip(
                            icon = Icons.Default.Eject,
                            label = "Eject ISO",
                            onClick = { showControlCenterDialog = false; onEjectIsoClick() },
                            testTag = "qmp_eject_iso_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Storage,
                            label = "Mount Disk",
                            onClick = { showControlCenterDialog = false; onMountDiskClick() },
                            testTag = "qmp_mount_disk_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Apps,
                            label = "Software",
                            onClick = { showControlCenterDialog = false; onOpenSoftwareCatalogClick() },
                            testTag = "qmp_open_software_catalog_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.FolderShared,
                            label = if (shareServerRunning) "Share LIVE" else "Share Folder",
                            onClick = { showControlCenterDialog = false; onRefreshShareServer(); showShareDrawerDialog = true },
                            testTag = "qmp_share_drawer_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.FolderShared,
                            label = "Mount Share",
                            onClick = { showControlCenterDialog = false; onMountShareInGuest() },
                            testTag = "qmp_mount_share_in_guest_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Save,
                            label = "Save RAM (2s)",
                            onClick = { showControlCenterDialog = false; onQuickSaveState() },
                            testTag = "qmp_quick_save_state_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Save,
                            label = "Snapshots (${snapshots.size})",
                            onClick = { showControlCenterDialog = false; showSnapshotsDialog = true },
                            testTag = "qmp_snapshots_button"
                        )
                    }

                    HorizontalDivider()
                    Text("Boot & Power", style = MaterialTheme.typography.labelMedium, color = tokens.primaryAccent, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        QmpActionChip(
                            icon = Icons.Default.Keyboard,
                            label = "Boot Any Key",
                            onClick = { showControlCenterDialog = false; onSendBootAnyKey() },
                            testTag = "qmp_boot_any_key_quick_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Memory,
                            label = "UEFI Setup (F2)",
                            onClick = { showControlCenterDialog = false; onSendEnterUefiSetup() },
                            testTag = "qmp_enter_real_uefi_setup_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Storage,
                            label = "Boot Menu (F12)",
                            onClick = { showControlCenterDialog = false; onSendBootMenu() },
                            testTag = "qmp_real_boot_menu_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Keyboard,
                            label = "BIOS Del",
                            onClick = { showControlCenterDialog = false; onSendVncKeyWithModifiers(0xFFFF, false, false, false, false) },
                            testTag = "qmp_bios_del_button"
                        )
                        if (isWinVm) {
                            QmpActionChip(
                                icon = Icons.Default.Security,
                                label = "Bypass OOBELOCAL",
                                onClick = { showControlCenterDialog = false; onBypassWin11Oobe() },
                                testTag = "qmp_bypass_win11_oobe_button"
                            )
                        }
                        if (processState == QemuProcessState.PAUSED) {
                            QmpActionChip(
                                icon = Icons.Default.PlayArrow,
                                label = "Resume VM",
                                onClick = { showControlCenterDialog = false; onQmpResume() },
                                testTag = "qmp_resume_button"
                            )
                        } else {
                            QmpActionChip(
                                icon = Icons.Default.Pause,
                                label = "Pause VM",
                                onClick = { showControlCenterDialog = false; onQmpPause() },
                                testTag = "qmp_pause_button"
                            )
                        }
                        QmpActionChip(
                            icon = Icons.Default.RestartAlt,
                            label = "Reset / Reboot",
                            onClick = { showControlCenterDialog = false; onQmpReset() },
                            testTag = "qmp_reset_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.PlayArrow,
                            label = "Relaunch VM",
                            onClick = { showControlCenterDialog = false; onRelaunchVmClick() },
                            testTag = "qmp_relaunch_vm_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.PowerSettingsNew,
                            label = "ACPI Off",
                            onClick = { showControlCenterDialog = false; onQmpAcpiPowerdown() },
                            testTag = "qmp_acpi_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Bolt,
                            label = "Warm Exit",
                            onClick = { showControlCenterDialog = false; onWarmBootSaveExit() },
                            testTag = "qmp_warm_save_exit_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.OpenInNew,
                            label = "Run in BG",
                            onClick = { showControlCenterDialog = false; onMoveToBackground() },
                            testTag = "qmp_run_in_background_button"
                        )
                    }

                    HorizontalDivider()
                    Text("Display, Audio & Stream", style = MaterialTheme.typography.labelMedium, color = tokens.primaryAccent, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        QmpActionChip(
                            icon = Icons.Default.Speed,
                            label = "${vncCurrentFps}/${vncTargetFps} FPS Cap",
                            onClick = onCycleTargetFps,
                            testTag = "qmp_target_fps_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.DesktopWindows,
                            label = if (vncTurboVideoMode) "16b Turbo" else "32b TrueColor",
                            onClick = onToggleTurboVideoMode,
                            testTag = "qmp_turbo_video_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Speed,
                            label = if (useNativeSurfaceRenderer) "SurfaceView HW" else "Compose Canvas",
                            onClick = onToggleNativeSurfaceRenderer,
                            testTag = "qmp_renderer_toggle_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Speed,
                            label = if (renderScale < 0.9f) "0.75x Scale" else "1.0x Scale",
                            onClick = onCycleRenderScale,
                            testTag = "qmp_render_scale_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.DesktopWindows,
                            label = "Filter: ${displayShaderFilter.label}",
                            onClick = { showControlCenterDialog = false; showShaderPickerDialog = true },
                            testTag = "qmp_display_shader_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Info,
                            label = if (showPerfHud) "Perf HUD: On" else "Perf HUD: Off",
                            onClick = {
                                val next = !showPerfHud
                                showPerfHud = next
                                onShowPerfHudDefaultChange(next)
                            },
                            testTag = "qmp_perf_hud_toggle_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.PictureInPictureAlt,
                            label = "PiP Window",
                            onClick = { showControlCenterDialog = false; onEnterPipMode() },
                            testTag = "qmp_pip_button"
                        )
                        val extCount = externalDisplays.size
                        QmpActionChip(
                            icon = Icons.Default.Cast,
                            label = when {
                                isExternalDisplayProjected -> "Touchpad Mode"
                                extCount > 0 -> "Ext Display ($extCount)"
                                else -> "Ext Display"
                            },
                            onClick = { showControlCenterDialog = false; onToggleExternalDisplay() },
                            testTag = "qmp_external_display_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Gamepad,
                            label = if (activeVm?.externalControllerMode == true) "DeX Pad: On" else "DeX Pad",
                            onClick = { showControlCenterDialog = false; onToggleExternalControllerMode() },
                            testTag = "qmp_dex_controller_mode_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.OpenInNew,
                            label = if (isWinVm) "Open RDP (60 FPS)" else "Open RDP",
                            onClick = { showControlCenterDialog = false; onOpenExternalDisplay(QemuCommandBuilder.DISPLAY_RDP, displayPort) },
                            testTag = "qmp_open_rdp_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.OpenInNew,
                            label = "Open aSPICE",
                            onClick = { showControlCenterDialog = false; onOpenExternalDisplay("SPICE", displayPort) },
                            testTag = "qmp_open_aspice_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.OpenInNew,
                            label = "External VNC",
                            onClick = { showControlCenterDialog = false; onOpenExternalDisplay("VNC", displayPort) },
                            testTag = "qmp_open_external_vnc_button"
                        )
                        QmpActionChip(
                            icon = if (audioMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                            label = if (audioMuted) "Audio Off" else if (audioStreaming) "Audio Live" else "Audio On",
                            onClick = onToggleAudioMute,
                            testTag = "qmp_audio_mute_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Speed,
                            label = "Audio Mixer",
                            onClick = { showControlCenterDialog = false; showAudioMixerDialog = true },
                            testTag = "qmp_audio_mixer_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Usb,
                            label = if (micCapturing) "USB • MIC" else "USB / Mic",
                            onClick = { showControlCenterDialog = false; onRefreshUsbDevices(); showUsbMicDialog = true },
                            testTag = "qmp_usb_mic_drawer_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.DesktopWindows,
                            label = if (webcamState.isStreaming) "Cam LIVE" else "Webcam",
                            onClick = {
                                showControlCenterDialog = false
                                if (webcamState.isStreaming) {
                                    onToggleWebcam()
                                } else {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.CAMERA
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) onToggleWebcam() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                }
                            },
                            testTag = "qmp_webcam_bridge_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Cast,
                            label = if (lanRemoteState.enabled) "LAN LIVE" else "LAN QR",
                            onClick = { showControlCenterDialog = false; showLanQrDialog = true },
                            testTag = "qmp_lan_qr_button"
                        )
                        if ((activeVm?.virtualDisplayCount ?: 1) >= 2) {
                            QmpActionChip(
                                icon = Icons.Default.DesktopWindows,
                                label = "Monitor $activeVirtualMonitor",
                                onClick = { onSelectVirtualMonitor(if (activeVirtualMonitor == 1) 2 else 1) },
                                testTag = "qmp_monitor_switch_button"
                            )
                        }
                        if (secondaryVmName != null) {
                            QmpActionChip(
                                icon = Icons.Default.DesktopWindows,
                                label = if (activeSlotIndex == 1) "Slot 2 ($secondaryVmName)" else "Slot 1",
                                onClick = { showControlCenterDialog = false; onSwitchVmSlot(if (activeSlotIndex == 1) 2 else 1) },
                                testTag = "qmp_dual_vm_slot_switch"
                            )
                        }
                    }

                    HorizontalDivider()
                    Text("Input & Diagnostics", style = MaterialTheme.typography.labelMedium, color = tokens.primaryAccent, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        QmpActionChip(
                            icon = Icons.Default.ContentPaste,
                            label = "Type Clipboard",
                            onClick = { showControlCenterDialog = false; onTypeClipboardViaQmp() },
                            testTag = "qmp_type_clipboard_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.ContentPaste,
                            label = "Paste -> VM",
                            onClick = { showControlCenterDialog = false; onPasteClipboardToVm() },
                            testTag = "qmp_paste_clipboard_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Gamepad,
                            label = if (showGamepadOverlay) "Hide Gamepad" else "Gamepad",
                            onClick = { showControlCenterDialog = false; showGamepadOverlay = !showGamepadOverlay },
                            testTag = "qmp_gamepad_toggle_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Keyboard,
                            label = if (showQuickComboBar) "Hide Combos" else "Quick Combos",
                            onClick = { showControlCenterDialog = false; showQuickComboBar = !showQuickComboBar },
                            testTag = "qmp_quick_combos_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.ContentPaste,
                            label = "Screen OCR",
                            onClick = { showControlCenterDialog = false; onCaptureOcr() },
                            testTag = "qmp_snap_ocr_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Speed,
                            label = "Flex Card",
                            onClick = { showControlCenterDialog = false; onGenerateBenchmarkCard() },
                            testTag = "qmp_flex_card_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Info,
                            label = "Live Inspector",
                            onClick = { showControlCenterDialog = false; onRefreshLiveInspector(); showInspectorDialog = true },
                            testTag = "qmp_inspector_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Memory,
                            label = "Balloon -256M",
                            onClick = { showControlCenterDialog = false; onQmpBalloonReclaim() },
                            testTag = "qmp_balloon_reclaim_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.WbSunny,
                            label = "Wake Guest",
                            onClick = { showControlCenterDialog = false; onQmpWakeup() },
                            testTag = "qmp_wakeup_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.TouchApp,
                            label = "Calibrate Touch",
                            onClick = { showControlCenterDialog = false; showCalibrationDialog = true },
                            testTag = "qmp_touch_calibrate_button"
                        )
                        QmpActionChip(
                            icon = Icons.Default.Security,
                            label = if (kioskModeLocked) "Kiosk Locked" else "Kiosk Lock",
                            onClick = {
                                showControlCenterDialog = false
                                if (kioskModeLocked) showKioskUnlockDialog = true else onLockKiosk()
                            },
                            testTag = "qmp_kiosk_lock_button"
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showControlCenterDialog = false }) { Text("Done") }
            }
        )
    }

    if (showCalibrationDialog) {
        val (curFbW, curFbH) = remember(vncConnectionState) {
            (vncConnectionState as? VncConnectionState.Connected)?.let { it.width to it.height } ?: (1280 to 720)
        }
        TouchAndTrackpadCalibrationDialog(
            calibration = touchCalibration,
            cursorMode = cursorMode,
            fbWidth = curFbW.coerceAtLeast(1),
            fbHeight = curFbH.coerceAtLeast(1),
            onToggleCursorMode = onToggleCursorMode,
            onUpdateCalibration = { updater ->
                onUpdateTouchCalibration(updater)
                pointerSpeedScale = updater(touchCalibration).clamped().pointerSpeedScale
            },
            onSendTestClick = { mask ->
                val px = trackpadX.toInt()
                val py = trackpadY.toInt()
                pointerCoroutineScope.launch {
                    onSendVncPointer(mask, px, py)
                    delay(32L)
                    onSendVncPointer(0, px, py)
                }
            },
            onSendTestDoubleClick = {
                val px = trackpadX.toInt()
                val py = trackpadY.toInt()
                pointerCoroutineScope.launch {
                    repeat(2) {
                        onSendVncPointer(1, px, py)
                        delay(28L)
                        onSendVncPointer(0, px, py)
                        delay(65L)
                    }
                }
            },
            onSendRelativeTestDelta = { dx, dy ->
                val maxX = (curFbW - 1).coerceAtLeast(1).toFloat()
                val maxY = (curFbH - 1).coerceAtLeast(1).toFloat()
                pointerAcceleration.speedScale = touchCalibration.pointerSpeedScale
                pointerAcceleration.accelerationEnabled = touchCalibration.trackpadAcceleration
                val (sx, sy) = pointerAcceleration.updateTrackpadDelta(dx, dy, densityPx, curFbW, curFbH, 16L)
                trackpadX = (trackpadX + sx).coerceIn(0f, maxX)
                trackpadY = (trackpadY + sy).coerceIn(0f, maxY)
                onSendVncPointer(0, trackpadX.toInt(), trackpadY.toInt())
            },
            onResetDefaults = {
                onResetTouchCalibration()
                pointerSpeedScale = TouchCalibrationConfig().pointerSpeedScale
            },
            onDismiss = { showCalibrationDialog = false }
        )
    }
}

@Composable
private fun QmpActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String
) {
    val tokens = LocalSnapVmThemeTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(tokens.buttonShape())
            .background(tokens.chipUnselectedContainerColor)
            .border(0.8.dp, tokens.borderColor.copy(alpha = 0.55f), tokens.buttonShape())
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag(testTag)
    ) {
        Icon(icon, contentDescription = label, tint = tokens.primaryAccent, modifier = Modifier.size(15.dp))
        Spacer(modifier = Modifier.width(5.dp))
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = tokens.textPrimary, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun StickyModifierChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(tokens.buttonShape())
            .background(
                if (active) tokens.chipSelectedContainerColor
                else tokens.chipUnselectedContainerColor
            )
            .border(
                1.dp,
                if (active) tokens.primaryAccent else tokens.borderColor,
                tokens.buttonShape()
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        if (active) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(tokens.chipSelectedLabelColor)
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) tokens.chipSelectedLabelColor else tokens.textPrimary,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun ProKeyButton(label: String, testTag: String? = null, onClick: () -> Unit) {
    val tokens = LocalSnapVmThemeTokens.current
    Box(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(tokens.buttonShape())
            .background(tokens.chipUnselectedContainerColor.copy(alpha = 0.85f))
            .border(1.dp, tokens.borderColor.copy(alpha = 0.65f), tokens.buttonShape())
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .let { base -> if (testTag != null) base.testTag(testTag) else base },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textPrimary,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

internal fun computeDisplayViewport(
    canvasWidth: Float,
    canvasHeight: Float,
    fbWidth: Int,
    fbHeight: Int,
    scalingMode: ResolutionScalingMode,
    zoomScale: Float = 1.0f,
    panX: Float = 0f,
    panY: Float = 0f
): Pair<IntOffset, IntSize> {
    val rect = TouchInputCalibration.computeDisplayViewportRect(
        canvasWidth = canvasWidth,
        canvasHeight = canvasHeight,
        fbWidth = fbWidth,
        fbHeight = fbHeight,
        scalingMode = scalingMode,
        zoomScale = zoomScale,
        panX = panX,
        panY = panY
    )
    return IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) to
        IntSize(rect.width.roundToInt().coerceAtLeast(1), rect.height.roundToInt().coerceAtLeast(1))
}

internal fun mapCanvasPointToFramebuffer(
    touchX: Float,
    touchY: Float,
    canvasWidth: Float,
    canvasHeight: Float,
    fbWidth: Int,
    fbHeight: Int,
    scalingMode: ResolutionScalingMode,
    zoomScale: Float = 1.0f,
    panX: Float = 0f,
    panY: Float = 0f,
    calibrationOffsetX: Float = 0f,
    calibrationOffsetY: Float = 0f
): Pair<Int, Int> {
    return TouchInputCalibration.mapCanvasPointToFramebuffer(
        touchX = touchX,
        touchY = touchY,
        canvasWidth = canvasWidth,
        canvasHeight = canvasHeight,
        fbWidth = fbWidth,
        fbHeight = fbHeight,
        scalingMode = scalingMode,
        zoomScale = zoomScale,
        panX = panX,
        panY = panY,
        calibrationOffsetX = calibrationOffsetX,
        calibrationOffsetY = calibrationOffsetY
    )
}

/**
 * Hardware-isolated active VM display container.
 * Intentionally avoids reading MaterialTheme, LocalOsVisualTheme, or LocalSnapVmThemeTokens
 * and keeps the VM canvas strictly Color.Black so theme switches never recompose or drop FPS.
 */
@Composable
internal fun IsolatedVmDisplayCanvas(
    useNativeSurfaceRenderer: Boolean,
    vncClient: VncClient,
    wineX11Frame: androidx.compose.ui.graphics.ImageBitmap? = null,
    vncTargetFps: Int,
    renderScale: Float = 1.0f,
    scalingMode: ResolutionScalingMode,
    cursorMode: CursorInputMode,
    trackpadX: Float,
    trackpadY: Float,
    trackpadDraggingButton: Boolean,
    vncActiveButtonMask: Int,
    zoomScale: Float = 1.0f,
    panX: Float = 0f,
    panY: Float = 0f,
    showPrecisionCrosshair: Boolean = false,
    displayShaderFilter: com.ruralerides.snapvm.engine.DisplayShaderFilter = com.ruralerides.snapvm.engine.DisplayShaderFilter.OFF,
    arrSyncEnabled: Boolean = true
) {
    val appCtx = LocalContext.current.applicationContext
    val h264Bridge by remember(appCtx) {
        com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getProcessManager(appCtx).activeH264DisplayBridge
    }.collectAsStateWithLifecycle()
    val useAgslComposeBranch = displayShaderFilter != com.ruralerides.snapvm.engine.DisplayShaderFilter.OFF &&
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("isolated_vm_display_canvas")
    ) {
        if (wineX11Frame != null) {
            ComposeVncFramebufferLayer(
                vncClient = vncClient,
                overrideFrame = wineX11Frame,
                scalingMode = scalingMode,
                cursorMode = cursorMode,
                trackpadX = trackpadX,
                trackpadY = trackpadY,
                trackpadDraggingButton = trackpadDraggingButton,
                vncActiveButtonMask = vncActiveButtonMask,
                zoomScale = zoomScale,
                panX = panX,
                panY = panY,
                showPrecisionCrosshair = showPrecisionCrosshair,
                displayShaderFilter = displayShaderFilter
            )
        } else if (useNativeSurfaceRenderer && !useAgslComposeBranch) {
            AndroidView(
                factory = { ctx ->
                    NativeDisplaySurfaceView(ctx).apply {
                        attachClient(vncClient)
                        attachH264Bridge(h264Bridge)
                        updateTargetRefreshRate(vncTargetFps, arrSyncEnabled)
                        updateRenderScale(renderScale)
                    }
                },
                update = { view ->
                    view.attachClient(vncClient)
                    view.attachH264Bridge(h264Bridge)
                    view.updateTargetRefreshRate(vncTargetFps, arrSyncEnabled)
                    view.updateRenderScale(renderScale)
                    view.updateOverlayState(
                        scaling = scalingMode,
                        cursor = cursorMode,
                        cursorX = trackpadX,
                        cursorY = trackpadY,
                        dragging = trackpadDraggingButton,
                        buttonMask = vncActiveButtonMask,
                        zoom = zoomScale,
                        panX = panX,
                        panY = panY,
                        precisionCrosshair = showPrecisionCrosshair
                    )
                },
                onRelease = { view ->
                    view.detachH264Bridge()
                    view.detachClient()
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("native_display_surface_view")
            )
        } else {
            ComposeVncFramebufferLayer(
                vncClient = vncClient,
                scalingMode = scalingMode,
                cursorMode = cursorMode,
                trackpadX = trackpadX,
                trackpadY = trackpadY,
                trackpadDraggingButton = trackpadDraggingButton,
                vncActiveButtonMask = vncActiveButtonMask,
                zoomScale = zoomScale,
                panX = panX,
                panY = panY,
                showPrecisionCrosshair = showPrecisionCrosshair,
                displayShaderFilter = displayShaderFilter
            )
        }
    }
}

/**
 * Isolated leaf composable for fallback Compose Canvas rendering.
 * Collecting `vncClient.framebuffer` here keeps per-frame invalidation strictly inside this
 * leaf instead of recomposing the parent screen or root Scaffold.
 */
@Composable
private fun ComposeVncFramebufferLayer(
    vncClient: VncClient,
    overrideFrame: androidx.compose.ui.graphics.ImageBitmap? = null,
    scalingMode: ResolutionScalingMode,
    cursorMode: CursorInputMode,
    trackpadX: Float,
    trackpadY: Float,
    trackpadDraggingButton: Boolean,
    vncActiveButtonMask: Int,
    zoomScale: Float = 1.0f,
    panX: Float = 0f,
    panY: Float = 0f,
    showPrecisionCrosshair: Boolean = false,
    displayShaderFilter: com.ruralerides.snapvm.engine.DisplayShaderFilter = com.ruralerides.snapvm.engine.DisplayShaderFilter.OFF
) {
    val vncFrame by vncClient.framebuffer.collectAsStateWithLifecycle()
    val img = overrideFrame ?: vncFrame ?: return
    var canvasDims by remember { mutableStateOf(IntSize.Zero) }
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { canvasDims = it }
            .applyDisplayShaderFilter(
                filter = displayShaderFilter,
                widthPx = canvasDims.width.toFloat().coerceAtLeast(1f),
                heightPx = canvasDims.height.toFloat().coerceAtLeast(1f)
            )
    ) {
        val cw = size.width
        val ch = size.height
        val fw = (img.width - 1).coerceAtLeast(1).toFloat()
        val fh = (img.height - 1).coerceAtLeast(1).toFloat()

        val (dstOffset, dstSize) = computeDisplayViewport(
            canvasWidth = cw,
            canvasHeight = ch,
            fbWidth = img.width,
            fbHeight = img.height,
            scalingMode = scalingMode,
            zoomScale = zoomScale,
            panX = panX,
            panY = panY
        )

        drawImage(
            image = img,
            dstOffset = dstOffset,
            dstSize = dstSize
        )

        if (showPrecisionCrosshair || cursorMode == CursorInputMode.TRACKPAD_RELATIVE || vncActiveButtonMask != 0) {
            val cx = dstOffset.x + (trackpadX.coerceIn(0f, fw) / fw) * dstSize.width
            val cy = dstOffset.y + (trackpadY.coerceIn(0f, fh) / fh) * dstSize.height
            val cursorCenter = Offset(cx, cy)
            val isLeftDown = trackpadDraggingButton || (vncActiveButtonMask and 1) != 0
            val isRightDown = (vncActiveButtonMask and 4) != 0
            val ringColor = when {
                isRightDown -> Color(0xFFFFAB00)
                isLeftDown -> Color(0xFF00E676)
                else -> Color(0xFF00E5FF)
            }
            if (showPrecisionCrosshair) {
                val arm = 12.dp.toPx()
                val gap = 3.dp.toPx()
                drawLine(ringColor, Offset(cx - arm, cy), Offset(cx - gap, cy), strokeWidth = 1.6.dp.toPx())
                drawLine(ringColor, Offset(cx + gap, cy), Offset(cx + arm, cy), strokeWidth = 1.6.dp.toPx())
                drawLine(ringColor, Offset(cx, cy - arm), Offset(cx, cy - gap), strokeWidth = 1.6.dp.toPx())
                drawLine(ringColor, Offset(cx, cy + gap), Offset(cx, cy + arm), strokeWidth = 1.6.dp.toPx())
            }
            drawCircle(
                color = Color.Black.copy(alpha = 0.6f),
                radius = 7.dp.toPx(),
                center = cursorCenter,
                style = Stroke(width = 2.5.dp.toPx())
            )
            drawCircle(
                color = ringColor,
                radius = 6.dp.toPx(),
                center = cursorCenter,
                style = Stroke(width = 1.8.dp.toPx())
            )
            drawCircle(
                color = ringColor,
                radius = 2.dp.toPx(),
                center = cursorCenter
            )
        }
    }
}

@Composable
private fun VirtualGamepadOverlay(
    mapper: GamepadControllerMapper,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("virtual_gamepad_overlay"),
        shape = RoundedCornerShape(18.dp),
        color = Color(0xCC0A0F14),
        border = BorderStroke(1.dp, Color(0xFF00B4D8).copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GamepadHoldKeyButton("L1", GamepadControllerMapper.KEY_SHIFT_L, mapper)
                    GamepadHoldKeyButton("SELECT", GamepadControllerMapper.KEY_TAB, mapper)
                    GamepadHoldKeyButton("START", GamepadControllerMapper.KEY_ESC, mapper)
                    GamepadHoldKeyButton("R1", GamepadControllerMapper.KEY_ENTER, mapper)
                }
                OutlinedButton(
                    onClick = onClose,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text("Close Pad", style = MaterialTheme.typography.labelSmall, color = Color.White)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    GamepadHoldKeyButton("W / ↑", GamepadControllerMapper.KEY_W, mapper)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        GamepadHoldKeyButton("A / ←", GamepadControllerMapper.KEY_A, mapper)
                        GamepadHoldKeyButton("S / ↓", GamepadControllerMapper.KEY_S, mapper)
                        GamepadHoldKeyButton("D / →", GamepadControllerMapper.KEY_D, mapper)
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        GamepadHoldKeyButton("Y (F)", GamepadControllerMapper.KEY_F, mapper)
                        GamepadHoldKeyButton("X (E)", GamepadControllerMapper.KEY_E, mapper)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        GamepadHoldKeyButton("B (Ctrl)", GamepadControllerMapper.KEY_CTRL_L, mapper)
                        GamepadHoldKeyButton("A (Space)", GamepadControllerMapper.KEY_SPACE, mapper)
                    }
                }
            }
        }
    }
}

@Composable
private fun GamepadHoldKeyButton(
    label: String,
    keysym: Int,
    mapper: GamepadControllerMapper
) {
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF172230))
            .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.65f), RoundedCornerShape(10.dp))
            .pointerInput(keysym) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    mapper.setVirtualKeyState(keysym, true)
                    while (true) {
                        val ev = awaitPointerEvent()
                        if (ev.changes.none { it.pressed }) {
                            mapper.setVirtualKeyState(keysym, false)
                            break
                        }
                    }
                }
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun ExternalTouchpadModeSurface(
    activeVmName: String,
    externalDisplayName: String,
    touchCalibration: TouchCalibrationConfig = TouchCalibrationConfig(),
    onOpenCalibrate: () -> Unit = {},
    onRelativeDelta: (Float, Float, Int) -> Unit,
    onMouseButton: (Int, Boolean) -> Unit,
    onWheelStep: (Int) -> Unit = {},
    onReturnDisplayToPhone: () -> Unit
) {
    var pointerLocked by remember { mutableStateOf(false) }
    var captureHostView by remember { mutableStateOf<View?>(null) }
    val density = LocalDensity.current.density
    val latestCal by rememberUpdatedState(touchCalibration)
    val latestRelativeDelta by rememberUpdatedState(onRelativeDelta)
    val latestMouseButton by rememberUpdatedState(onMouseButton)
    val latestWheelStep by rememberUpdatedState(onWheelStep)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0F14))
            .padding(16.dp)
            .testTag("external_display_touchpad_surface"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Projected to $externalDisplayName",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color(0xFF38BDF8),
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$activeVmName • Touchpad ${String.format(Locale.US, "%.1fx", touchCalibration.pointerSpeedScale)} (${if (pointerLocked) "Mouse Locked" else "2-Finger Scroll & Tap"})",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF94A3B8)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = onOpenCalibrate,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("external_touchpad_calibrate_button")
                ) {
                    Text("Calibrate", style = MaterialTheme.typography.labelSmall, color = Color.White)
                }
                OutlinedButton(
                    onClick = onReturnDisplayToPhone,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("return_display_to_phone_button")
                ) {
                    Text("Return", style = MaterialTheme.typography.labelSmall, color = Color.White)
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF121A24))
                .border(1.dp, Color(0xFF00B4D8).copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downMs = down.uptimeMillis
                        var travelPx = 0f
                        var isTwoFinger = false
                        var scrollAccum = 0f
                        while (true) {
                            val ev = awaitPointerEvent()
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                isTwoFinger = true
                                val avgDy = pressed.map { it.positionChange().y }.average().toFloat()
                                val avgDx = pressed.map { it.positionChange().x }.average().toFloat()
                                travelPx += hypot(avgDx, avgDy)
                                val (steps, rem) = TouchInputCalibration.computeScrollWheelSteps(
                                    accumulatedPx = scrollAccum,
                                    deltaPx = avgDy,
                                    density = density,
                                    scrollSpeedMultiplier = latestCal.scrollSpeedMultiplier,
                                    naturalScrolling = latestCal.naturalScrolling
                                )
                                scrollAccum = rem
                                if (steps != 0) {
                                    val wheelMask = if (steps > 0) 16 else 8
                                    repeat(abs(steps).coerceAtMost(5)) { latestWheelStep(wheelMask) }
                                }
                                pressed.forEach { it.consume() }
                            } else if (pressed.size == 1 && !isTwoFinger) {
                                val primary = pressed.first()
                                val delta = primary.positionChange()
                                if (delta != Offset.Zero) {
                                    travelPx += hypot(delta.x, delta.y)
                                    latestRelativeDelta(delta.x, delta.y, 0)
                                    primary.consume()
                                }
                            } else if (pressed.isEmpty()) {
                                val elapsed = (ev.changes.firstOrNull()?.uptimeMillis ?: downMs) - downMs
                                if (elapsed < 280L && travelPx < 14f * density) {
                                    if (isTwoFinger) {
                                        latestMouseButton(4, true)
                                        latestMouseButton(4, false)
                                    } else if (latestCal.trackpadTapToClick) {
                                        latestMouseButton(1, true)
                                        latestMouseButton(1, false)
                                    }
                                }
                                break
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                factory = { ctx ->
                    View(ctx).apply {
                        isFocusable = true
                        isFocusableInTouchMode = true
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            setOnCapturedPointerListener { _, event ->
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_MOVE -> {
                                        val dx = event.getAxisValue(MotionEvent.AXIS_X)
                                        val dy = event.getAxisValue(MotionEvent.AXIS_Y)
                                        onRelativeDelta(dx, dy, 0)
                                        true
                                    }
                                    MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_DOWN -> {
                                        onMouseButton(1, true)
                                        true
                                    }
                                    MotionEvent.ACTION_BUTTON_RELEASE, MotionEvent.ACTION_UP -> {
                                        onMouseButton(1, false)
                                        true
                                    }
                                    else -> false
                                }
                            }
                        }
                        captureHostView = this
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.TouchApp, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(36.dp))
                Text(
                    text = "1-finger glide • 2-finger scroll • 1/2-finger tap click",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    OutlinedButton(
                        onClick = {
                            val v = captureHostView
                            if (v != null) {
                                v.requestFocus()
                                if (pointerLocked) {
                                    v.releasePointerCapture()
                                    pointerLocked = false
                                } else {
                                    v.requestPointerCapture()
                                    pointerLocked = true
                                }
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("toggle_pointer_capture_button")
                    ) {
                        Text(if (pointerLocked) "Release Hardware Pointer Capture" else "Lock Hardware Mouse Pointer", style = MaterialTheme.typography.labelSmall, color = Color.White)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    onMouseButton(1, true)
                    onMouseButton(1, false)
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("touchpad_left_click_button")
            ) { Text("Left", maxLines = 1, softWrap = false) }
            OutlinedButton(
                onClick = {
                    onMouseButton(2, true)
                    onMouseButton(2, false)
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("touchpad_middle_click_button")
            ) { Text("Mid", color = Color.White, maxLines = 1, softWrap = false) }
            OutlinedButton(
                onClick = { onWheelStep(8) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("touchpad_scroll_up_button")
            ) { Text("↑", color = Color.White) }
            OutlinedButton(
                onClick = { onWheelStep(16) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("touchpad_scroll_down_button")
            ) { Text("↓", color = Color.White) }
            OutlinedButton(
                onClick = {
                    onMouseButton(4, true)
                    onMouseButton(4, false)
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("touchpad_right_click_button")
            ) { Text("Right", color = Color.White, maxLines = 1, softWrap = false) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TouchAndTrackpadCalibrationDialog(
    calibration: TouchCalibrationConfig,
    cursorMode: CursorInputMode,
    fbWidth: Int,
    fbHeight: Int,
    onToggleCursorMode: () -> Unit,
    onUpdateCalibration: ((TouchCalibrationConfig) -> TouchCalibrationConfig) -> Unit,
    onSendTestClick: (Int) -> Unit,
    onSendTestDoubleClick: () -> Unit,
    onSendRelativeTestDelta: (Float, Float) -> Unit,
    onResetDefaults: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    var padSize by remember { mutableStateOf(IntSize.Zero) }
    var lastTapLocal by remember { mutableStateOf<Offset?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.TouchApp, contentDescription = "Touch Calibration", tint = tokens.primaryAccent)
                Text("Touch & Trackpad Calibration", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Mode: ${cursorMode.label} (${fbWidth}×${fbHeight})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.primaryAccent
                    )
                    OutlinedButton(
                        onClick = onToggleCursorMode,
                        shape = tokens.buttonShape(),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("cal_toggle_cursor_mode_btn")
                    ) {
                        Text(if (cursorMode == CursorInputMode.DIRECT_TOUCH) "Switch to Trackpad" else "Switch to Direct", maxLines = 1, softWrap = false)
                    }
                }

                Text(
                    text = "Direct Touch Target Pad — Tap the center crosshair (+) to auto-calibrate finger parallax",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0B121B))
                        .border(1.dp, tokens.primaryAccent.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .onSizeChanged { padSize = it }
                        .pointerInput(fbWidth, fbHeight) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                lastTapLocal = down.position
                                if (padSize.width > 0 && padSize.height > 0) {
                                    val (ox, oy) = TouchInputCalibration.computeDriftCalibrationOffset(
                                        targetX = padSize.width / 2f,
                                        targetY = padSize.height / 2f,
                                        tappedX = down.position.x,
                                        tappedY = down.position.y,
                                        padWidth = padSize.width.toFloat(),
                                        padHeight = padSize.height.toFloat(),
                                        fbWidth = fbWidth,
                                        fbHeight = fbHeight
                                    )
                                    onUpdateCalibration {
                                        it.copy(
                                            directTouchOffsetX = ox.roundToInt().toFloat(),
                                            directTouchOffsetY = oy.roundToInt().toFloat()
                                        )
                                    }
                                }
                                down.consume()
                            }
                        }
                        .testTag("calibration_target_pad"),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        drawLine(Color(0xFF38BDF8), Offset(cx - 18.dp.toPx(), cy), Offset(cx + 18.dp.toPx(), cy), strokeWidth = 2.dp.toPx())
                        drawLine(Color(0xFF38BDF8), Offset(cx, cy - 18.dp.toPx()), Offset(cx, cy + 18.dp.toPx()), strokeWidth = 2.dp.toPx())
                        drawCircle(Color(0xFF38BDF8), radius = 14.dp.toPx(), center = Offset(cx, cy), style = Stroke(width = 1.5.dp.toPx()))
                        lastTapLocal?.let { tap ->
                            drawCircle(Color(0xFF00E676), radius = 5.dp.toPx(), center = tap)
                        }
                    }
                    Text(
                        text = "Offset: X=${calibration.directTouchOffsetX.roundToInt()}px, Y=${calibration.directTouchOffsetY.roundToInt()}px",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFFE2E8F0),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { onUpdateCalibration { it.copy(directTouchOffsetX = it.directTouchOffsetX - 2f) } },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cal_nudge_left_btn")
                    ) { Text("← X-2", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) }
                    OutlinedButton(
                        onClick = { onUpdateCalibration { it.copy(directTouchOffsetX = it.directTouchOffsetX + 2f) } },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cal_nudge_right_btn")
                    ) { Text("X+2 →", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) }
                    OutlinedButton(
                        onClick = { onUpdateCalibration { it.copy(directTouchOffsetY = it.directTouchOffsetY - 2f) } },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cal_nudge_up_btn")
                    ) { Text("↑ Y-2", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) }
                    OutlinedButton(
                        onClick = { onUpdateCalibration { it.copy(directTouchOffsetY = it.directTouchOffsetY + 2f) } },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cal_nudge_down_btn")
                    ) { Text("Y+2 ↓", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) }
                }

                Text(
                    text = "Trackpad Pointer Speed: ${String.format(Locale.US, "%.1fx", calibration.pointerSpeedScale)}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Slider(
                    value = calibration.pointerSpeedScale,
                    onValueChange = { v -> onUpdateCalibration { it.copy(pointerSpeedScale = v) } },
                    valueRange = 0.4f..3.0f,
                    modifier = Modifier.testTag("cal_pointer_speed_slider")
                )

                Text(
                    text = "2-Finger Scroll Speed: ${String.format(Locale.US, "%.1fx", calibration.scrollSpeedMultiplier)}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Slider(
                    value = calibration.scrollSpeedMultiplier,
                    onValueChange = { v -> onUpdateCalibration { it.copy(scrollSpeedMultiplier = v) } },
                    valueRange = 0.5f..2.5f,
                    modifier = Modifier.testTag("cal_scroll_speed_slider")
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(68.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF101926))
                        .border(1.dp, tokens.borderColor.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                onSendRelativeTestDelta(dragAmount.x, dragAmount.y)
                            }
                        }
                        .testTag("cal_trackpad_test_glide_pad"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Slide finger here to test live Trackpad glide speed",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8)
                    )
                }

                CalibrationToggleRow(
                    title = "Ballistic Pointer Acceleration",
                    checked = calibration.trackpadAcceleration,
                    onCheckedChange = { onUpdateCalibration { cal -> cal.copy(trackpadAcceleration = it) } },
                    testTag = "cal_toggle_accel"
                )
                CalibrationToggleRow(
                    title = "Trackpad Tap-to-Click",
                    checked = calibration.trackpadTapToClick,
                    onCheckedChange = { onUpdateCalibration { cal -> cal.copy(trackpadTapToClick = it) } },
                    testTag = "cal_toggle_tap_click"
                )
                CalibrationToggleRow(
                    title = "Natural 2-Finger Scrolling",
                    checked = calibration.naturalScrolling,
                    onCheckedChange = { onUpdateCalibration { cal -> cal.copy(naturalScrolling = it) } },
                    testTag = "cal_toggle_natural_scroll"
                )
                CalibrationToggleRow(
                    title = "Long-Press Direct Touch = Right Click",
                    checked = calibration.directTouchLongPressRightClick,
                    onCheckedChange = { onUpdateCalibration { cal -> cal.copy(directTouchLongPressRightClick = it) } },
                    testTag = "cal_toggle_long_press_rc"
                )
                CalibrationToggleRow(
                    title = "2-Finger Tap = Right Click",
                    checked = calibration.directTouchTwoFingerRightClick,
                    onCheckedChange = { onUpdateCalibration { cal -> cal.copy(directTouchTwoFingerRightClick = it) } },
                    testTag = "cal_toggle_two_finger_rc"
                )
                CalibrationToggleRow(
                    title = "Show Precision Crosshair Overlay",
                    checked = calibration.showPrecisionCrosshair,
                    onCheckedChange = { onUpdateCalibration { cal -> cal.copy(showPrecisionCrosshair = it) } },
                    testTag = "cal_toggle_crosshair"
                )

                Text("Quick Mouse Actions", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { onSendTestClick(1) }, modifier = Modifier.heightIn(min = 48.dp).testTag("cal_btn_left")) {
                        Text("Left", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(onClick = onSendTestDoubleClick, modifier = Modifier.heightIn(min = 48.dp).testTag("cal_btn_double")) {
                        Text("Double", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(onClick = { onSendTestClick(2) }, modifier = Modifier.heightIn(min = 48.dp).testTag("cal_btn_mid")) {
                        Text("Middle", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(onClick = { onSendTestClick(4) }, modifier = Modifier.heightIn(min = 48.dp).testTag("cal_btn_right")) {
                        Text("Right", maxLines = 1, softWrap = false)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp).testTag("cal_done_btn")
            ) {
                Text("Done")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = {
                    lastTapLocal = null
                    onResetDefaults()
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("calibration_reset_button")
            ) {
                Text("Reset Defaults")
            }
        }
    )
}

@Composable
private fun CalibrationToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}



