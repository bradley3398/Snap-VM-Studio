package com.ruralerides.snapvm.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CameraAlt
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
import com.ruralerides.snapvm.ui.components.DisplayBackendHelpDialog
import com.ruralerides.snapvm.ui.components.computeImeInsertedText
import com.ruralerides.snapvm.ui.components.normalizeGuestKeyboardPasteText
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
import androidx.compose.runtime.MutableState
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.ruralerides.snapvm.engine.QemuProcessManager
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.data.VmSnapshotEntity
import com.ruralerides.snapvm.engine.ConsoleLogLine
import com.ruralerides.snapvm.engine.ConsoleTraceFilter
import com.ruralerides.snapvm.engine.ExternalDisplayInfo
import com.ruralerides.snapvm.engine.GamepadControllerMapper
import com.ruralerides.snapvm.engine.HealthSeverity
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
import com.ruralerides.snapvm.engine.TraceCategory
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private class DisplayConsoleProps(
    val activeVm: VirtualMachineEntity?,
    val processState: QemuProcessState,
    val activePid: Int?,
    val activeAccelStatus: String,
    val activeCommandLine: String,
    val consoleLogs: List<ConsoleLogLine>,
    val vmRuntimeErrors: List<ConsoleLogLine>,
    val lastError: String?,
    val onClearVmErrors: () -> Unit,
    val serialConsoleText: String,
    val onSendSerialText: (String) -> Unit,
    val vncConnectionState: VncConnectionState,
    val vncClient: VncClient,
    val useNativeSurfaceRenderer: Boolean,
    val onToggleNativeSurfaceRenderer: () -> Unit,
    val onOpenExternalDisplay: (String, Int) -> Unit,
    val vncCurrentFps: Int,
    val vncTargetFps: Int,
    val vncTurboVideoMode: Boolean,
    val vncActiveButtonMask: Int,
    val audioStreaming: Boolean,
    val audioMuted: Boolean,
    val isImmersiveFullscreen: Boolean,
    val scalingMode: ResolutionScalingMode,
    val cursorMode: CursorInputMode,
    val onToggleFullscreen: (Boolean) -> Unit,
    val onCycleScalingMode: () -> Unit,
    val onSetScalingMode: (ResolutionScalingMode) -> Unit = {},
    val onToggleCursorMode: () -> Unit,
    val onCycleTargetFps: () -> Unit,
    val onToggleTurboVideoMode: () -> Unit,
    val onToggleAudioMute: () -> Unit,
    val onPasteClipboardToVm: () -> Unit,
    val onTypeClipboardViaQmp: () -> Unit,
    val onSendMacro: (QmpClient.MacroCombo) -> Unit,
    val onBypassWin11Oobe: () -> Unit,
    val onQmpBalloonReclaim: () -> Unit,
    val onQmpWakeup: () -> Unit,
    val liveInspector: QmpLiveInspectorSnapshot?,
    val onRefreshLiveInspector: () -> Unit,
    val onSetGuestNicLink: (Boolean) -> Unit,
    val onInjectGuestNmi: () -> Unit,
    val onConnectVnc: (Int) -> Unit,
    val onDisconnectVnc: () -> Unit,
    val onSendVncPointer: (buttonMask: Int, x: Int, y: Int) -> Unit,
    val onSetVncPointerButton: (buttonBit: Int, pressed: Boolean) -> Unit,
    val onSendVncKeyWithModifiers: (keysym: Int, ctrl: Boolean, alt: Boolean, shift: Boolean, superWin: Boolean) -> Unit,
    val onSendVncKeyRaw: (keysym: Int, down: Boolean) -> Unit,
    val onSendVncText: (String) -> Unit,
    val onSendCtrlAltDel: () -> Unit,
    val onSendBootAnyKey: () -> Unit,
    val onSendEnterUefiSetup: () -> Unit,
    val onSendBootMenu: () -> Unit,
    val onMoveToBackground: () -> Unit,
    val onQmpPause: () -> Unit,
    val onQmpResume: () -> Unit,
    val onQmpReset: () -> Unit,
    val onQmpAcpiPowerdown: () -> Unit,
    val onRunCustomHmpCommand: (String) -> Unit,
    val onHotSwapIsoClick: () -> Unit,
    val onMountDriversIsoClick: () -> Unit,
    val onOpenSoftwareCatalogClick: () -> Unit,
    val onMountVirtioDriversClick: () -> Unit,
    val onMountCustomDriverIsoClick: () -> Unit,
    val onEjectCustomDriverIsoClick: () -> Unit,
    val snapDriversIsoReady: Boolean = false,
    val onMountSnapDriversIsoClick: () -> Unit = {},
    val onMountQuickQxlDriverClick: () -> Unit,
    val onMountDiskClick: () -> Unit,
    val onRelaunchVmClick: () -> Unit,
    val snapshots: List<VmSnapshotEntity>,
    val onSaveSnapshot: (String) -> Unit,
    val onLoadSnapshot: (VmSnapshotEntity) -> Unit,
    val onDeleteSnapshot: (VmSnapshotEntity) -> Unit,
    val onEjectIsoClick: () -> Unit,
    val onClearLogs: () -> Unit,
    val onCopyLogs: () -> Unit,
    val onShareLogs: () -> Unit,
    val thermalThrottleStatus: ThermalThrottleStatus,
    val renderScale: Float,
    val isSandboxSession: Boolean,
    val onWarmBootSaveExit: () -> Unit,
    val onCycleRenderScale: () -> Unit,
    val onEnterPipMode: () -> Unit,
    val externalDisplays: List<ExternalDisplayInfo>,
    val isExternalDisplayProjected: Boolean,
    val onToggleExternalDisplay: () -> Unit,
    val onQuickSaveState: () -> Unit,
    val onMountShareInGuest: () -> Unit,
    val onToggleExternalControllerMode: () -> Unit,
    val onSendRelativePointerDelta: (dx: Float, dy: Float, buttonMask: Int) -> Unit,
    val shareServerRunning: Boolean,
    val shareServerGuestUrl: String,
    val shareServerWebDavPath: String,
    val shareServerFiles: List<SharedFolderFileItem>,
    val shareServerRootLabel: String,
    val onStartShareServer: () -> Unit,
    val onStopShareServer: () -> Unit,
    val onRefreshShareServer: () -> Unit,
    val onUploadUriToShareServer: (Uri) -> Unit,
    val onDeleteShareServerFile: (String) -> Unit,
    val usbDevices: List<UsbOtgDeviceInfo>,
    val micCapturing: Boolean,
    val micLevel: Float,
    val onRefreshUsbDevices: () -> Unit,
    val onRequestUsbPermission: (Int) -> Unit,
    val onSetMicPassthrough: (Boolean) -> Unit,
    val customMacros: List<CustomKeyMacro>,
    val onAddCustomMacro: (String, String) -> Unit,
    val onDeleteCustomMacro: (String) -> Unit,
    val onSendCustomMacro: (CustomKeyMacro) -> Unit,
    val displayShaderFilter: com.ruralerides.snapvm.engine.DisplayShaderFilter,
    val onSelectDisplayShaderFilter: (com.ruralerides.snapvm.engine.DisplayShaderFilter) -> Unit,
    val arrSyncEnabled: Boolean,
    val hapticsEnabled: Boolean,
    val onTriggerKeyHaptic: () -> Unit,
    val onTriggerGamepadHaptic: () -> Unit,
    val crashDiagnosis: com.ruralerides.snapvm.engine.QemuCrashDiagnosis?,
    val onAutoFixAndRelaunch: () -> Unit,
    val lanRemoteState: com.ruralerides.snapvm.engine.LanRemoteSessionState,
    val onToggleLanStream: (Boolean) -> Unit,
    val webcamState: com.ruralerides.snapvm.engine.WebcamBridgeState,
    val onToggleWebcam: () -> Unit,
    val onSwitchWebcamCamera: () -> Unit,
    val batterySnapshot: com.ruralerides.snapvm.engine.HostBatterySnapshot,
    val lastOcrResult: com.ruralerides.snapvm.engine.GuestSnapAndTextResult?,
    val onCaptureOcr: () -> Unit,
    val onDismissOcr: () -> Unit,
    val lastBenchmarkCard: com.ruralerides.snapvm.engine.BenchmarkFlexCardResult?,
    val onGenerateBenchmarkCard: () -> Unit,
    val onDismissBenchmarkCard: () -> Unit,
    val audioVolume: Float,
    val audioLatencyMode: com.ruralerides.snapvm.engine.AudioLatencyMode,
    val pttMicActive: Boolean,
    val onAudioVolumeChange: (Float) -> Unit,
    val onAudioLatencyModeChange: (com.ruralerides.snapvm.engine.AudioLatencyMode) -> Unit,
    val onPttMicChange: (Boolean) -> Unit,
    val gamepadConfig: com.ruralerides.snapvm.engine.GamepadOverlayConfig,
    val onSaveGamepadConfig: (com.ruralerides.snapvm.engine.GamepadOverlayConfig) -> Unit,
    val kioskModeLocked: Boolean,
    val onLockKiosk: () -> Unit,
    val onUnlockKiosk: (String) -> Boolean,
    val activeVirtualMonitor: Int,
    val onSelectVirtualMonitor: (Int) -> Unit,
    val activeSlotIndex: Int,
    val secondaryVmName: String?,
    val secondaryProcessState: QemuProcessState,
    val onSwitchVmSlot: (Int) -> Unit,
    val onStopSlot2: () -> Unit,
    val onPingGuestAgent: () -> Unit,
    val onSyncGuestClock: () -> Unit,
    val onExportCrashDump: () -> Unit,
    val defaultPointerSpeedScale: Float,
    val onPointerSpeedScaleChange: (Float) -> Unit,
    val touchCalibration: TouchCalibrationConfig,
    val onUpdateTouchCalibration: ((TouchCalibrationConfig) -> TouchCalibrationConfig) -> Unit,
    val onResetTouchCalibration: () -> Unit,
    val showPerfHudDefault: Boolean,
    val onShowPerfHudDefaultChange: (Boolean) -> Unit,
    val onUpdateVmEntity: (suspend (VirtualMachineEntity) -> Unit)?,
    val onVmAiAction: (suspend (com.ruralerides.snapvm.engine.SnappyAiOrchestrator.SnappyActionId, VirtualMachineEntity?) -> Pair<Boolean, String>)?,
    val onCaptureScreenshotPng: (Bitmap?) -> Unit,
    val onOpenVmDeepInspector: () -> Unit,
    val onRelaunchSafe2dBoot: () -> Unit
)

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
    vncTargetFps: Int = 60,
    vncTurboVideoMode: Boolean = true,
    vncActiveButtonMask: Int = 0,
    audioStreaming: Boolean = false,
    audioMuted: Boolean = false,
    isImmersiveFullscreen: Boolean,
    scalingMode: ResolutionScalingMode,
    cursorMode: CursorInputMode,
    onToggleFullscreen: (Boolean) -> Unit,
    onCycleScalingMode: () -> Unit,
    onSetScalingMode: (ResolutionScalingMode) -> Unit = {},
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
    onMountCustomDriverIsoClick: () -> Unit = {},
    onEjectCustomDriverIsoClick: () -> Unit = {},
    snapDriversIsoReady: Boolean = false,
    onMountSnapDriversIsoClick: () -> Unit = {},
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
    onUpdateVmEntity: (suspend (VirtualMachineEntity) -> Unit)? = null,
    onVmAiAction: (suspend (com.ruralerides.snapvm.engine.SnappyAiOrchestrator.SnappyActionId, VirtualMachineEntity?) -> Pair<Boolean, String>)? = null,
    onCaptureScreenshotPng: (Bitmap?) -> Unit = {},
    onOpenVmDeepInspector: () -> Unit = {},
    onRelaunchSafe2dBoot: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val props = DisplayConsoleProps(
        activeVm = activeVm,
        processState = processState,
        activePid = activePid,
        activeAccelStatus = activeAccelStatus,
        activeCommandLine = activeCommandLine,
        consoleLogs = consoleLogs,
        vmRuntimeErrors = vmRuntimeErrors,
        lastError = lastError,
        onClearVmErrors = onClearVmErrors,
        serialConsoleText = serialConsoleText,
        onSendSerialText = onSendSerialText,
        vncConnectionState = vncConnectionState,
        vncClient = vncClient,
        useNativeSurfaceRenderer = useNativeSurfaceRenderer,
        onToggleNativeSurfaceRenderer = onToggleNativeSurfaceRenderer,
        onOpenExternalDisplay = onOpenExternalDisplay,
        vncCurrentFps = vncCurrentFps,
        vncTargetFps = vncTargetFps,
        vncTurboVideoMode = vncTurboVideoMode,
        vncActiveButtonMask = vncActiveButtonMask,
        audioStreaming = audioStreaming,
        audioMuted = audioMuted,
        isImmersiveFullscreen = isImmersiveFullscreen,
        scalingMode = scalingMode,
        cursorMode = cursorMode,
        onToggleFullscreen = onToggleFullscreen,
        onCycleScalingMode = onCycleScalingMode,
        onSetScalingMode = onSetScalingMode,
        onToggleCursorMode = onToggleCursorMode,
        onCycleTargetFps = onCycleTargetFps,
        onToggleTurboVideoMode = onToggleTurboVideoMode,
        onToggleAudioMute = onToggleAudioMute,
        onPasteClipboardToVm = onPasteClipboardToVm,
        onTypeClipboardViaQmp = onTypeClipboardViaQmp,
        onSendMacro = onSendMacro,
        onBypassWin11Oobe = onBypassWin11Oobe,
        onQmpBalloonReclaim = onQmpBalloonReclaim,
        onQmpWakeup = onQmpWakeup,
        liveInspector = liveInspector,
        onRefreshLiveInspector = onRefreshLiveInspector,
        onSetGuestNicLink = onSetGuestNicLink,
        onInjectGuestNmi = onInjectGuestNmi,
        onConnectVnc = onConnectVnc,
        onDisconnectVnc = onDisconnectVnc,
        onSendVncPointer = onSendVncPointer,
        onSetVncPointerButton = onSetVncPointerButton,
        onSendVncKeyWithModifiers = onSendVncKeyWithModifiers,
        onSendVncKeyRaw = onSendVncKeyRaw,
        onSendVncText = onSendVncText,
        onSendCtrlAltDel = onSendCtrlAltDel,
        onSendBootAnyKey = onSendBootAnyKey,
        onSendEnterUefiSetup = onSendEnterUefiSetup,
        onSendBootMenu = onSendBootMenu,
        onMoveToBackground = onMoveToBackground,
        onQmpPause = onQmpPause,
        onQmpResume = onQmpResume,
        onQmpReset = onQmpReset,
        onQmpAcpiPowerdown = onQmpAcpiPowerdown,
        onRunCustomHmpCommand = onRunCustomHmpCommand,
        onHotSwapIsoClick = onHotSwapIsoClick,
        onMountDriversIsoClick = onMountDriversIsoClick,
        onOpenSoftwareCatalogClick = onOpenSoftwareCatalogClick,
        onMountVirtioDriversClick = onMountVirtioDriversClick,
        onMountCustomDriverIsoClick = onMountCustomDriverIsoClick,
        onEjectCustomDriverIsoClick = onEjectCustomDriverIsoClick,
        snapDriversIsoReady = snapDriversIsoReady,
        onMountSnapDriversIsoClick = onMountSnapDriversIsoClick,
        onMountQuickQxlDriverClick = onMountQuickQxlDriverClick,
        onMountDiskClick = onMountDiskClick,
        onRelaunchVmClick = onRelaunchVmClick,
        snapshots = snapshots,
        onSaveSnapshot = onSaveSnapshot,
        onLoadSnapshot = onLoadSnapshot,
        onDeleteSnapshot = onDeleteSnapshot,
        onEjectIsoClick = onEjectIsoClick,
        onClearLogs = onClearLogs,
        onCopyLogs = onCopyLogs,
        onShareLogs = onShareLogs,
        thermalThrottleStatus = thermalThrottleStatus,
        renderScale = renderScale,
        isSandboxSession = isSandboxSession,
        onWarmBootSaveExit = onWarmBootSaveExit,
        onCycleRenderScale = onCycleRenderScale,
        onEnterPipMode = onEnterPipMode,
        externalDisplays = externalDisplays,
        isExternalDisplayProjected = isExternalDisplayProjected,
        onToggleExternalDisplay = onToggleExternalDisplay,
        onQuickSaveState = onQuickSaveState,
        onMountShareInGuest = onMountShareInGuest,
        onToggleExternalControllerMode = onToggleExternalControllerMode,
        onSendRelativePointerDelta = onSendRelativePointerDelta,
        shareServerRunning = shareServerRunning,
        shareServerGuestUrl = shareServerGuestUrl,
        shareServerWebDavPath = shareServerWebDavPath,
        shareServerFiles = shareServerFiles,
        shareServerRootLabel = shareServerRootLabel,
        onStartShareServer = onStartShareServer,
        onStopShareServer = onStopShareServer,
        onRefreshShareServer = onRefreshShareServer,
        onUploadUriToShareServer = onUploadUriToShareServer,
        onDeleteShareServerFile = onDeleteShareServerFile,
        usbDevices = usbDevices,
        micCapturing = micCapturing,
        micLevel = micLevel,
        onRefreshUsbDevices = onRefreshUsbDevices,
        onRequestUsbPermission = onRequestUsbPermission,
        onSetMicPassthrough = onSetMicPassthrough,
        customMacros = customMacros,
        onAddCustomMacro = onAddCustomMacro,
        onDeleteCustomMacro = onDeleteCustomMacro,
        onSendCustomMacro = onSendCustomMacro,
        displayShaderFilter = displayShaderFilter,
        onSelectDisplayShaderFilter = onSelectDisplayShaderFilter,
        arrSyncEnabled = arrSyncEnabled,
        hapticsEnabled = hapticsEnabled,
        onTriggerKeyHaptic = onTriggerKeyHaptic,
        onTriggerGamepadHaptic = onTriggerGamepadHaptic,
        crashDiagnosis = crashDiagnosis,
        onAutoFixAndRelaunch = onAutoFixAndRelaunch,
        lanRemoteState = lanRemoteState,
        onToggleLanStream = onToggleLanStream,
        webcamState = webcamState,
        onToggleWebcam = onToggleWebcam,
        onSwitchWebcamCamera = onSwitchWebcamCamera,
        batterySnapshot = batterySnapshot,
        lastOcrResult = lastOcrResult,
        onCaptureOcr = onCaptureOcr,
        onDismissOcr = onDismissOcr,
        lastBenchmarkCard = lastBenchmarkCard,
        onGenerateBenchmarkCard = onGenerateBenchmarkCard,
        onDismissBenchmarkCard = onDismissBenchmarkCard,
        audioVolume = audioVolume,
        audioLatencyMode = audioLatencyMode,
        pttMicActive = pttMicActive,
        onAudioVolumeChange = onAudioVolumeChange,
        onAudioLatencyModeChange = onAudioLatencyModeChange,
        onPttMicChange = onPttMicChange,
        gamepadConfig = gamepadConfig,
        onSaveGamepadConfig = onSaveGamepadConfig,
        kioskModeLocked = kioskModeLocked,
        onLockKiosk = onLockKiosk,
        onUnlockKiosk = onUnlockKiosk,
        activeVirtualMonitor = activeVirtualMonitor,
        onSelectVirtualMonitor = onSelectVirtualMonitor,
        activeSlotIndex = activeSlotIndex,
        secondaryVmName = secondaryVmName,
        secondaryProcessState = secondaryProcessState,
        onSwitchVmSlot = onSwitchVmSlot,
        onStopSlot2 = onStopSlot2,
        onPingGuestAgent = onPingGuestAgent,
        onSyncGuestClock = onSyncGuestClock,
        onExportCrashDump = onExportCrashDump,
        defaultPointerSpeedScale = defaultPointerSpeedScale,
        onPointerSpeedScaleChange = onPointerSpeedScaleChange,
        touchCalibration = touchCalibration,
        onUpdateTouchCalibration = onUpdateTouchCalibration,
        onResetTouchCalibration = onResetTouchCalibration,
        showPerfHudDefault = showPerfHudDefault,
        onShowPerfHudDefaultChange = onShowPerfHudDefaultChange,
        onUpdateVmEntity = onUpdateVmEntity,
        onVmAiAction = onVmAiAction,
        onCaptureScreenshotPng = onCaptureScreenshotPng,
        onOpenVmDeepInspector = onOpenVmDeepInspector,
        onRelaunchSafe2dBoot = onRelaunchSafe2dBoot
    )
    DisplayConsoleBody(props = props, modifier = modifier)
}

@Composable
private fun DisplayConsoleBody(
    props: DisplayConsoleProps,
    modifier: Modifier = Modifier
) {
    val activeVm = props.activeVm
    val processState = props.processState
    val activePid = props.activePid
    val activeAccelStatus = props.activeAccelStatus
    val activeCommandLine = props.activeCommandLine
    val consoleLogs = props.consoleLogs
    val vmRuntimeErrors = props.vmRuntimeErrors
    val lastError = props.lastError
    val onClearVmErrors = props.onClearVmErrors
    val serialConsoleText = props.serialConsoleText
    val onSendSerialText = props.onSendSerialText
    val vncConnectionState = props.vncConnectionState
    val vncClient = props.vncClient
    val vncCurrentFps = props.vncCurrentFps
    val vncTargetFps = props.vncTargetFps
    val vncActiveButtonMask = props.vncActiveButtonMask
    val isImmersiveFullscreen = props.isImmersiveFullscreen
    val scalingMode = props.scalingMode
    val cursorMode = props.cursorMode
    val onToggleFullscreen = props.onToggleFullscreen
    val onCycleScalingMode = props.onCycleScalingMode
    val onSetScalingMode = props.onSetScalingMode
    val onToggleCursorMode = props.onToggleCursorMode
    val onConnectVnc = props.onConnectVnc
    val onDisconnectVnc = props.onDisconnectVnc
    val onSendVncPointer = props.onSendVncPointer
    val onSetVncPointerButton = props.onSetVncPointerButton
    val onSendVncKeyWithModifiers = props.onSendVncKeyWithModifiers
    val onSendVncKeyRaw = props.onSendVncKeyRaw
    val onSendVncText = props.onSendVncText
    val onSendCtrlAltDel = props.onSendCtrlAltDel
    val onRunCustomHmpCommand = props.onRunCustomHmpCommand
    val onClearLogs = props.onClearLogs
    val onCopyLogs = props.onCopyLogs
    val onShareLogs = props.onShareLogs
    val thermalThrottleStatus = props.thermalThrottleStatus
    val isSandboxSession = props.isSandboxSession
    val customMacros = props.customMacros
    val hapticsEnabled = props.hapticsEnabled
    val onTriggerKeyHaptic = props.onTriggerKeyHaptic
    val crashDiagnosis = props.crashDiagnosis
    val onAutoFixAndRelaunch = props.onAutoFixAndRelaunch
    val batterySnapshot = props.batterySnapshot
    val kioskModeLocked = props.kioskModeLocked
    val defaultPointerSpeedScale = props.defaultPointerSpeedScale
    val onPointerSpeedScaleChange = props.onPointerSpeedScaleChange
    val touchCalibration = props.touchCalibration
    val showPerfHudDefault = props.showPerfHudDefault
    val onShowPerfHudDefaultChange = props.onShowPerfHudDefaultChange
    val onCaptureScreenshotPng = props.onCaptureScreenshotPng

    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val displayBackend = activeVm?.displayBackend ?: QemuCommandBuilder.DISPLAY_QGE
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
    var showDisplayHelpDialog by remember { mutableStateOf(false) }
    var showLiveTunerDialog by remember { mutableStateOf(false) }
    var showCalibrationDialog by remember { mutableStateOf(false) }
    var showQuickComboBar by remember { mutableStateOf(false) }
    var showPerfHud by remember(showPerfHudDefault) { mutableStateOf(showPerfHudDefault) }
    var showKioskUnlockDialog by remember { mutableStateOf(false) }
    var showDisplayView by remember { mutableStateOf(true) }
    var consoleSubTab by remember { mutableIntStateOf(0) }
    var showProKeyboardToolbar by remember { mutableStateOf(false) }
    var softKeyboardActive by remember { mutableStateOf(false) }
    var hudExpanded by remember { mutableStateOf(false) }
    var perfHudFullContainer by remember { mutableStateOf(false) }
    var showLiveErrorWindow by remember(activeVm?.id) { mutableStateOf(false) }
    var dismissedErrorCount by remember(activeVm?.id) { mutableIntStateOf(0) }
    var showAdbBridgeDialog by remember { mutableStateOf(false) }
    var showSnappyDialog by remember { mutableStateOf(false) }
    val fpsHistorySamples = remember(activeVm?.id) { androidx.compose.runtime.mutableStateListOf<Float>() }
    val snappySettings by com.ruralerides.snapvm.engine.SnappyContextPacker.settings.collectAsStateWithLifecycle()
    remember { com.ruralerides.snapvm.engine.SnappyContextPacker.loadSettings(context) }

    LaunchedEffect(vncCurrentFps) {
        if (vncCurrentFps > 0) {
            fpsHistorySamples.add(vncCurrentFps.toFloat())
            if (fpsHistorySamples.size > 120) {
                fpsHistorySamples.removeAt(0)
            }
        }
    }
    val liveFramePacing = remember(fpsHistorySamples.size) {
        com.ruralerides.snapvm.engine.SnappyVmFeaturePack.computeFramePacingSummary(fpsHistorySamples)
    }

    val combinedRuntimeErrors = remember(vmRuntimeErrors, lastError, vncConnectionState, processState) {
        val list = vmRuntimeErrors
            .filterNot { QemuProcessManager.isBenignStderrWarning(it.text) }
            .toMutableList()
        if (!lastError.isNullOrBlank() &&
            !QemuProcessManager.isBenignStderrWarning(lastError) &&
            list.none { it.text == lastError }
        ) {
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

    var stickyCtrl by remember { mutableStateOf(false) }
    var stickyAlt by remember { mutableStateOf(false) }
    var stickyShift by remember { mutableStateOf(false) }
    var stickySuper by remember { mutableStateOf(false) }

    val trackpadXState = remember { mutableFloatStateOf(400f) }
    var trackpadX by trackpadXState
    val trackpadYState = remember { mutableFloatStateOf(300f) }
    var trackpadY by trackpadYState
    var lastSyncedFbDims by remember { mutableStateOf(0 to 0) }
    val trackpadDraggingState = remember { mutableStateOf(false) }
    val lastSingleTapMsState = remember { mutableLongStateOf(0L) }
    val viewportZoomState = remember { mutableFloatStateOf(TouchInputCalibration.MIN_ZOOM) }
    var viewportZoom by viewportZoomState
    val viewportPanState = remember { mutableStateOf(Offset.Zero) }
    var viewportPan by viewportPanState
    var pointerSpeedScale by remember(touchCalibration.pointerSpeedScale, defaultPointerSpeedScale) {
        mutableFloatStateOf(touchCalibration.pointerSpeedScale)
    }
    val pointerAcceleration = remember { PointerAcceleration(touchCalibration.pointerSpeedScale) }
    val pointerCoroutineScope = rememberCoroutineScope()
    val densityPx = LocalDensity.current.density

    LaunchedEffect(pointerSpeedScale, touchCalibration.trackpadAcceleration, touchCalibration.trackpadAccelerationLevel) {
        pointerAcceleration.speedScale = pointerSpeedScale
        pointerAcceleration.accelerationEnabled = touchCalibration.trackpadAcceleration
        pointerAcceleration.accelerationLevel = touchCalibration.trackpadAccelerationLevel
    }

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val runtimeProcessManager = remember(context) {
        com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getProcessManager(context.applicationContext)
    }
    val runtimeWineProcessManager = remember(context) {
        com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getWineProcessManager(context.applicationContext)
    }
    val activeQgeClient by runtimeProcessManager.activeQgeDisplayClient.collectAsStateWithLifecycle()
    val emptyQgeStateFlow = remember {
        kotlinx.coroutines.flow.MutableStateFlow(com.ruralerides.snapvm.engine.SnapQgeDisplayState())
    }
    val activeQgeState by remember(activeQgeClient) {
        activeQgeClient?.state ?: emptyQgeStateFlow
    }.collectAsStateWithLifecycle()
    val activeLaunchedRamMb by runtimeProcessManager.activeLaunchedRamMbFlow.collectAsStateWithLifecycle()
    val activeEffectiveTbSizeMb by runtimeProcessManager.activeEffectiveTbSizeMb.collectAsStateWithLifecycle()
    val activeUsbController by runtimeProcessManager.activeUsbController.collectAsStateWithLifecycle()
    val lastPreLaunchReclaim by runtimeProcessManager.lastPreLaunchRamReclaim.collectAsStateWithLifecycle()
    val liveDisplayPathMode by runtimeProcessManager.liveDisplayPathMode.collectAsStateWithLifecycle()
    val qgeFallbackEvent by runtimeProcessManager.qgeFallbackEvent.collectAsStateWithLifecycle()
    var dismissedWatchdogKey by remember(activeVm?.id) { mutableStateOf<String?>(null) }
    val liveWin7DiagReport = remember(consoleLogs.size) {
        com.ruralerides.snapvm.engine.Win7VmvgaDiagParser.parse(consoleLogs.map { it.text })
    }
    var liveTunerConfig by remember(activeVm?.id) {
        mutableStateOf(
            com.ruralerides.snapvm.engine.VmRuntimeTunerStore.load(
                context = context,
                vmId = activeVm?.id ?: 0,
                fallbackRefreshHz = activeVm?.targetGuestRefreshRateHz ?: 60
            )
        )
    }
    // Load per-VM saved Live Tuner config whenever the active VM changes or Auto-Heal updates it
    LaunchedEffect(activeVm?.id, liveDisplayPathMode) {
        val vmId = activeVm?.id ?: return@LaunchedEffect
        val loaded = com.ruralerides.snapvm.engine.VmRuntimeTunerStore.load(
            context = context,
            vmId = vmId,
            fallbackRefreshHz = activeVm.targetGuestRefreshRateHz
        )
        liveTunerConfig = loaded
        pointerSpeedScale = loaded.trackpadSpeed
        props.onUpdateTouchCalibration { base -> loaded.applyToTouchCalibration(base) }
    }
    val wineX11Frame by runtimeWineProcessManager.wineX11Framebuffer.collectAsStateWithLifecycle()
    val latestWineFrame by rememberUpdatedState(wineX11Frame)

    val connectedFbDims = run {
        val vncPair = (vncConnectionState as? VncConnectionState.Connected)?.let { it.width to it.height }
        val (resolvedW, resolvedH) = com.ruralerides.snapvm.engine.SnapQgeDisplayClient.resolveActiveFramebufferSize(
            wineWidth = 0,
            wineHeight = 0,
            qgeConnected = activeQgeState.connected,
            qgeWidth = activeQgeState.fbWidth,
            qgeHeight = activeQgeState.fbHeight,
            vncWidth = vncPair?.first ?: 0,
            vncHeight = vncPair?.second ?: 0
        )
        if (resolvedW > 0 && resolvedH > 0) resolvedW to resolvedH else null
    }
    LaunchedEffect(connectedFbDims) {
        val (fbW, fbH) = connectedFbDims ?: return@LaunchedEffect
        if (fbW > 0 && fbH > 0 && connectedFbDims != lastSyncedFbDims) {
            val (clampedX, clampedY) = VncClient.clampPointerCoordinates(
                fbW / 2,
                fbH / 2,
                fbW,
                fbH
            )
            trackpadX = clampedX.toFloat()
            trackpadY = clampedY.toFloat()
            lastSyncedFbDims = connectedFbDims
            if (cursorMode == CursorInputMode.TRACKPAD_RELATIVE) {
                onSendVncPointer(0, clampedX, clampedY)
            }
        }
    }

    LaunchedEffect(canvasSize, connectedFbDims, wineX11Frame?.width, wineX11Frame?.height, viewportZoom, scalingMode) {
        val activeFb = wineX11Frame?.let { it.width to it.height } ?: connectedFbDims
        val fbW = activeFb?.first ?: 0
        val fbH = activeFb?.second ?: 0
        if (fbW > 0 && fbH > 0) {
            val maxX = (fbW - 1).coerceAtLeast(0).toFloat()
            val maxY = (fbH - 1).coerceAtLeast(0).toFloat()
            val clampedX = trackpadX.coerceIn(0f, maxX)
            val clampedY = trackpadY.coerceIn(0f, maxY)
            if (clampedX != trackpadX) trackpadX = clampedX
            if (clampedY != trackpadY) trackpadY = clampedY
            if (canvasSize.width > 0 && canvasSize.height > 0) {
                val rect = TouchInputCalibration.computeDisplayViewportRect(
                    canvasWidth = canvasSize.width.toFloat(),
                    canvasHeight = canvasSize.height.toFloat(),
                    fbWidth = fbW,
                    fbHeight = fbH,
                    scalingMode = scalingMode,
                    zoomScale = viewportZoom,
                    panX = viewportPan.x,
                    panY = viewportPan.y
                )
                val (panX, panY) = TouchInputCalibration.clampPanOffset(
                    panX = viewportPan.x,
                    panY = viewportPan.y,
                    canvasWidth = canvasSize.width.toFloat(),
                    canvasHeight = canvasSize.height.toFloat(),
                    zoomedWidth = rect.width,
                    zoomedHeight = rect.height
                )
                val targetPan = if (viewportZoom <= 1.02f) Offset.Zero else Offset(panX, panY)
                if (targetPan != viewportPan) {
                    viewportPan = targetPan
                }
            }
        }
    }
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
    val surfaceFocusRequester = remember { FocusRequester() }
    val imeFocusRequester = remember { FocusRequester() }

    val imeBottomPx = WindowInsets.ime.getBottom(LocalDensity.current)
    val isImeVisible = imeBottomPx > 0
    var wasImeVisible by remember { mutableStateOf(false) }

    LaunchedEffect(isImeVisible) {
        if (wasImeVisible && !isImeVisible) {
            softKeyboardActive = false
            showProKeyboardToolbar = false
        }
        wasImeVisible = isImeVisible
    }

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

    val hideSoftKeyboardAndToolbar: () -> Unit = {
        softKeyboardActive = false
        showProKeyboardToolbar = false
        keyboardController?.hide()
    }

    val toggleVmSoftKeyboard: () -> Unit = {
        if (softKeyboardActive || showProKeyboardToolbar) {
            hideSoftKeyboardAndToolbar()
        } else {
            softKeyboardActive = true
            showProKeyboardToolbar = true
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (isImmersiveFullscreen) Color.Black else Color.Transparent)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    horizontal = if (isImmersiveFullscreen) 0.dp else 16.dp,
                    vertical = if (isImmersiveFullscreen) 0.dp else 10.dp
                ),
            verticalArrangement = Arrangement.spacedBy(if (isImmersiveFullscreen) 0.dp else 8.dp)
        ) {
            DisplayConsoleHeaderAndStatusCard(
                isImmersiveFullscreen = isImmersiveFullscreen,
                showDisplayView = showDisplayView,
                onShowDisplayViewChange = { showDisplayView = it },
                consoleSubTab = consoleSubTab,
                onConsoleSubTabChange = { consoleSubTab = it },
                serialHasPrompt = serialHasPrompt,
                combinedRuntimeErrors = combinedRuntimeErrors,
                showLiveErrorWindow = showLiveErrorWindow,
                onShowLiveErrorWindowChange = { showLiveErrorWindow = it },
                onDismissErrorCountChange = { dismissedErrorCount = it },
                onCaptureScreenshotClick = {
                    val shot = vncClient.latestNativeBitmap()
                        ?: runtimeWineProcessManager.copyActiveX11Bitmap()
                        ?: wineX11Frame?.asAndroidBitmap()
                    onCaptureScreenshotPng(shot)
                },
                onOpenSnappyClick = { showSnappyDialog = true },
                onOpenLiveTunerClick = {
                    val vmId = activeVm?.id ?: 0
                    liveTunerConfig = com.ruralerides.snapvm.engine.VmRuntimeTunerStore.load(
                        context = context,
                        vmId = vmId,
                        fallbackRefreshHz = activeVm?.targetGuestRefreshRateHz ?: 60
                    )
                    showLiveTunerDialog = true
                },
                showLiveTunerDialog = showLiveTunerDialog,
                onOpenDisplayHelpClick = { showDisplayHelpDialog = true },
                softKeyboardActive = softKeyboardActive,
                showProKeyboardToolbar = showProKeyboardToolbar,
                onToggleSoftKeyboard = toggleVmSoftKeyboard,
                showControlCenterDialog = showControlCenterDialog,
                onOpenControlCenterClick = { showControlCenterDialog = true },
                onToggleFullscreen = onToggleFullscreen,
                onCopyLogs = onCopyLogs,
                onShareLogs = onShareLogs,
                onClearLogs = onClearLogs,
                crashDiagnosis = crashDiagnosis,
                hasCriticalRuntimeError = hasCriticalRuntimeError,
                onAutoFixAndRelaunch = onAutoFixAndRelaunch,
                activeVm = activeVm,
                wineX11Frame = wineX11Frame,
                vncConnectionState = vncConnectionState,
                processState = processState,
                activeAccelStatus = activeAccelStatus,
                displayPort = displayPort,
                vncCurrentFps = vncCurrentFps,
                onRefreshLiveInspector = props.onRefreshLiveInspector,
                onOpenInspectorDialog = { showInspectorDialog = true },
                viewportZoom = viewportZoom,
                onResetViewport = {
                    viewportZoom = TouchInputCalibration.MIN_ZOOM
                    viewportPan = Offset.Zero
                },
                cursorMode = cursorMode,
                onToggleCursorMode = onToggleCursorMode,
                pointerSpeedScale = pointerSpeedScale,
                onCyclePointerSpeedScale = { nextScale ->
                    pointerSpeedScale = nextScale
                    onPointerSpeedScaleChange(nextScale)
                },
                onOpenCalibrationDialog = { showCalibrationDialog = true },
                scalingMode = scalingMode,
                onCycleScalingMode = onCycleScalingMode,
                onDisconnectVnc = onDisconnectVnc,
                onConnectVnc = onConnectVnc,
                vncActiveButtonMask = vncActiveButtonMask,
                isSandboxSession = isSandboxSession,
                thermalThrottleStatus = thermalThrottleStatus
            )

            val resolvedRelayRefreshHz = activeQgeState.targetRefreshHz.takeIf { it > 0 }
                ?: liveTunerConfig.refreshRateHz
            LaunchedEffect(thermalThrottleStatus.socTempC, thermalThrottleStatus.isThrottled, resolvedRelayRefreshHz) {
                com.ruralerides.snapvm.engine.SnapGuestRelayServer.updateLiveThermalAndRefresh(
                    socTempC = thermalThrottleStatus.socTempC,
                    isThrottled = thermalThrottleStatus.isThrottled,
                    targetHz = resolvedRelayRefreshHz
                )
            }

            if (showDisplayView) {
                val hasActiveFrame = (vncConnectionState is VncConnectionState.Connected &&
                    vncConnectionState.width > 0 &&
                    vncConnectionState.height > 0) || activeQgeState.connected || wineX11Frame != null
                val isH264HardwareActive = runtimeProcessManager.activeH264DisplayBridge
                    .collectAsStateWithLifecycle().value?.isHardwareDecodingActive == true

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("vnc_framebuffer_container")
                ) {
                    DisplayConsoleSurfaceAndBootOverlay(
                        isImmersiveFullscreen = isImmersiveFullscreen,
                        hasActiveFrame = hasActiveFrame,
                        isH264HardwareActive = isH264HardwareActive,
                        surfaceFocusRequester = surfaceFocusRequester,
                        imeFocusRequester = imeFocusRequester,
                        hapticsEnabled = hapticsEnabled,
                        onTriggerKeyHaptic = onTriggerKeyHaptic,
                        onSendVncKeyWithModifiers = onSendVncKeyWithModifiers,
                        onSendVncKeyRaw = onSendVncKeyRaw,
                        onSetVncPointerButton = onSetVncPointerButton,
                        onCanvasSizeChanged = { canvasSize = it },
                        latestSoftKeyboardActive = latestSoftKeyboardActive,
                        latestWineFrame = latestWineFrame,
                        latestVncClient = latestVncClient,
                        latestCanvasSize = latestCanvasSize,
                        latestCursorMode = latestCursorMode,
                        latestScalingMode = latestScalingMode,
                        latestDensity = latestDensity,
                        latestSendPointer = latestSendPointer,
                        latestTouchCal = latestTouchCal,
                        latestHapticsEnabled = latestHapticsEnabled,
                        latestTriggerHaptic = latestTriggerHaptic,
                        pointerAcceleration = pointerAcceleration,
                        pointerCoroutineScope = pointerCoroutineScope,
                        trackpadXState = trackpadXState,
                        trackpadYState = trackpadYState,
                        trackpadDraggingState = trackpadDraggingState,
                        lastSingleTapMsState = lastSingleTapMsState,
                        viewportZoomState = viewportZoomState,
                        viewportPanState = viewportPanState,
                        isExternalDisplayProjected = props.isExternalDisplayProjected,
                        activeVm = activeVm,
                        externalDisplays = props.externalDisplays,
                        touchCalibration = touchCalibration,
                        onOpenCalibrationDialog = { showCalibrationDialog = true },
                        onSendRelativePointerDelta = props.onSendRelativePointerDelta,
                        onSendVncPointer = onSendVncPointer,
                        onToggleExternalDisplay = props.onToggleExternalDisplay,
                        displayPort = displayPort,
                        activeAccelStatus = activeAccelStatus,
                        onOpenExternalDisplay = props.onOpenExternalDisplay,
                        useNativeSurfaceRenderer = props.useNativeSurfaceRenderer,
                        vncClient = vncClient,
                        wineX11Frame = wineX11Frame,
                        thermalThrottleStatus = thermalThrottleStatus,
                        vncTargetFps = vncTargetFps,
                        renderScale = props.renderScale,
                        scalingMode = scalingMode,
                        cursorMode = cursorMode,
                        vncActiveButtonMask = vncActiveButtonMask,
                        displayShaderFilter = props.displayShaderFilter,
                        arrSyncEnabled = props.arrSyncEnabled,
                        processState = processState,
                        displayBackend = displayBackend,
                        vncConnectionState = vncConnectionState,
                        consoleLogs = consoleLogs,
                        onConnectVnc = onConnectVnc,
                        onToggleFullscreen = onToggleFullscreen,
                        onOpenFullLogcat = {
                            onToggleFullscreen(false)
                            showDisplayView = false
                        }
                    )

                    DisplayConsoleOverlayLayer(
                        activeVm = activeVm,
                        processState = processState,
                        activePid = activePid,
                        hasActiveFrame = hasActiveFrame,
                        isImmersiveFullscreen = isImmersiveFullscreen,
                        hudExpanded = hudExpanded,
                        onHudExpandedChange = { hudExpanded = it },
                        perfHudFullContainer = perfHudFullContainer,
                        onPerfHudFullContainerChange = { perfHudFullContainer = it },
                        showPerfHud = showPerfHud,
                        onShowPerfHudChange = {
                            showPerfHud = it
                            onShowPerfHudDefaultChange(it)
                        },
                        vncCurrentFps = vncCurrentFps,
                        vncTargetFps = vncTargetFps,
                        thermalThrottleStatus = thermalThrottleStatus,
                        batterySnapshot = batterySnapshot,
                        softKeyboardActive = softKeyboardActive,
                        onToggleSoftKeyboard = toggleVmSoftKeyboard,
                        cursorMode = cursorMode,
                        onToggleCursorMode = onToggleCursorMode,
                        scalingMode = scalingMode,
                        onCycleScalingMode = onCycleScalingMode,
                        shareServerRunning = props.shareServerRunning,
                        snapshotsCount = props.snapshots.size,
                        customMacros = customMacros,
                        audioMuted = props.audioMuted,
                        showGamepadOverlay = showGamepadOverlay,
                        onToggleGamepadOverlay = { showGamepadOverlay = !showGamepadOverlay },
                        showQuickComboBar = showQuickComboBar,
                        kioskModeLocked = kioskModeLocked,
                        webcamState = props.webcamState,
                        onSwitchWebcamCamera = props.onSwitchWebcamCamera,
                        onToggleWebcam = props.onToggleWebcam,
                        combinedRuntimeErrors = combinedRuntimeErrors,
                        showLiveErrorWindow = showLiveErrorWindow,
                        onShowLiveErrorWindowChange = { showLiveErrorWindow = it },
                        onDismissErrorCountChange = { dismissedErrorCount = it },
                        showAdbBridgeDialog = showAdbBridgeDialog,
                        onShowAdbBridgeDialogChange = { showAdbBridgeDialog = it },
                        crashDiagnosis = crashDiagnosis,
                        serialHasPrompt = serialHasPrompt,
                        stickyCtrl = stickyCtrl,
                        stickyAlt = stickyAlt,
                        stickyShift = stickyShift,
                        stickySuper = stickySuper,
                        imeFocusRequester = imeFocusRequester,
                        hapticsEnabled = hapticsEnabled,
                        onTriggerKeyHaptic = onTriggerKeyHaptic,
                        onTriggerGamepadHaptic = props.onTriggerGamepadHaptic,
                        gamepadConfig = props.gamepadConfig,
                        onSaveGamepadConfig = props.onSaveGamepadConfig,
                        onToggleFullscreen = onToggleFullscreen,
                        onHotSwapIsoClick = props.onHotSwapIsoClick,
                        onMountVirtioDriversClick = props.onMountVirtioDriversClick,
                        onMountCustomDriverIsoClick = props.onMountCustomDriverIsoClick,
                        onEjectCustomDriverIsoClick = props.onEjectCustomDriverIsoClick,
                        snapDriversIsoReady = props.snapDriversIsoReady,
                        onMountSnapDriversIsoClick = props.onMountSnapDriversIsoClick,
                        onMountDiskClick = props.onMountDiskClick,
                        onEjectIsoClick = props.onEjectIsoClick,
                        onRefreshShareServer = props.onRefreshShareServer,
                        onOpenShareDrawer = { showShareDrawerDialog = true },
                        onOpenSnapshots = { showSnapshotsDialog = true },
                        onSendBootAnyKey = props.onSendBootAnyKey,
                        onSendEnterUefiSetup = props.onSendEnterUefiSetup,
                        onSendBootMenu = props.onSendBootMenu,
                        onQmpResume = props.onQmpResume,
                        onQmpPause = props.onQmpPause,
                        onQmpReset = props.onQmpReset,
                        onQmpAcpiPowerdown = props.onQmpAcpiPowerdown,
                        onWarmBootSaveExit = props.onWarmBootSaveExit,
                        onMoveToBackground = props.onMoveToBackground,
                        onBypassWin11Oobe = props.onBypassWin11Oobe,
                        onTypeClipboardViaQmp = props.onTypeClipboardViaQmp,
                        onSendMacro = props.onSendMacro,
                        onSendCustomMacro = props.onSendCustomMacro,
                        onSendVncKeyWithModifiers = onSendVncKeyWithModifiers,
                        onSendVncKeyRaw = onSendVncKeyRaw,
                        onSendVncText = onSendVncText,
                        onSendCtrlAltDel = onSendCtrlAltDel,
                        onOpenAddMacroDialog = { showAddMacroDialog = true },
                        onOpenControlCenter = { showControlCenterDialog = true },
                        onCycleTargetFps = props.onCycleTargetFps,
                        onToggleAudioMute = props.onToggleAudioMute,
                        onRefreshLiveInspector = props.onRefreshLiveInspector,
                        onOpenInspector = { showInspectorDialog = true },
                        onEnterPipMode = props.onEnterPipMode,
                        onSwitchToConsole = { subTab ->
                            consoleSubTab = subTab
                            showDisplayView = false
                        },
                        onOpenKioskUnlockDialog = { showKioskUnlockDialog = true },
                        onOpenSnappyClick = { showSnappyDialog = true },
                        onOpenLanDropClick = { showLanQrDialog = true },
                        onAutoFixAndRelaunch = onAutoFixAndRelaunch,
                        onClearVmErrors = onClearVmErrors,
                        onCopyLogs = onCopyLogs
                    )
                }

                AnimatedVisibility(visible = showProKeyboardToolbar) {
                    DisplayConsoleProKeyboardToolbar(
                        isImmersiveFullscreen = isImmersiveFullscreen,
                        cursorMode = cursorMode,
                        trackpadX = trackpadX,
                        trackpadY = trackpadY,
                        stickyCtrl = stickyCtrl,
                        onToggleCtrl = { stickyCtrl = !stickyCtrl },
                        stickyAlt = stickyAlt,
                        onToggleAlt = { stickyAlt = !stickyAlt },
                        stickyShift = stickyShift,
                        onToggleShift = { stickyShift = !stickyShift },
                        stickySuper = stickySuper,
                        onToggleSuper = { stickySuper = !stickySuper },
                        customMacros = customMacros,
                        onDeleteCustomMacro = props.onDeleteCustomMacro,
                        onSendCustomMacro = props.onSendCustomMacro,
                        onSendMacro = props.onSendMacro,
                        onTypeClipboardViaQmp = props.onTypeClipboardViaQmp,
                        onOpenAddMacroDialog = { showAddMacroDialog = true },
                        onSendVncKeyWithModifiers = onSendVncKeyWithModifiers,
                        onSendVncPointer = onSendVncPointer,
                        onSendCtrlAltDel = onSendCtrlAltDel,
                        onHideToolbar = hideSoftKeyboardAndToolbar
                    )
                }
            } else {
                DisplayConsoleSerialAndLogPane(
                    consoleSubTab = consoleSubTab,
                    onSelectSubTab = { consoleSubTab = it },
                    isImmersiveFullscreen = isImmersiveFullscreen,
                    onBackToDisplay = { showDisplayView = true },
                    onShareLogs = onShareLogs,
                    serialConsoleText = serialConsoleText,
                    onSendSerialText = onSendSerialText,
                    activeCommandLine = activeCommandLine,
                    consoleLogs = consoleLogs,
                    onRunCustomHmpCommand = onRunCustomHmpCommand,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            }
        }

        if (showDisplayView) {
            val latestWatchdogLine = liveWin7DiagReport.watchdogEvents.lastOrNull()
            val qgeLiveHealthyAhb = activeQgeState.connected &&
                !activeQgeState.fallbackTriggered &&
                activeQgeState.isZeroCopyAhb &&
                activeQgeState.frameSeq > 0
            val watchdogSuppressedByRecovery =
                com.ruralerides.snapvm.engine.Win7VmvgaDiagParser.shouldSuppressTransientWatchdogBanner(
                    qgeFallbackEvent = qgeFallbackEvent,
                    hasPostWatchdogRecovery = liveWin7DiagReport.hasPostWatchdogRecovery,
                    qgeLiveHealthyAhb = qgeLiveHealthyAhb,
                    qgeLiveFrameSeq = activeQgeState.frameSeq
                )
            val watchdogTriggerKey = qgeFallbackEvent?.let { "qge_fb:$it" }
                ?: latestWatchdogLine?.takeUnless { watchdogSuppressedByRecovery }?.let { "wd:$it" }
            val showWatchdogBanner = activeVm != null &&
                !isSandboxSession &&
                watchdogTriggerKey != null &&
                watchdogTriggerKey != dismissedWatchdogKey
            if (showWatchdogBanner) {
                val watchdogTitle = when {
                    qgeFallbackEvent != null -> "Display Fallback Active"
                    latestWatchdogLine?.contains("[SNAPVM-QGE-WATCHDOG]") == true -> "Black-Screen Watchdog Triggered"
                    else -> "VMVGA Watchdog Switched to 2D Safe"
                }
                val watchdogReason = qgeFallbackEvent
                    ?: liveWin7DiagReport.buildRootCauseHeadline()
                val watchdogDiagHint = liveWin7DiagReport.firstD3d9FailureSummary
                    ?: liveWin7DiagReport.latestDiag?.let { d ->
                        val screenInfo = d.screenNonZero?.let { "screen=${it}/256" }
                        val d3dInfo = d.d3d11Hr?.let { "d3d11Hr=$it" }
                        val vkInfo = d.lastVkResult?.takeIf { it != 0 }?.let { "vk=$it" }
                        listOfNotNull(d.phase?.let { "phase=$it" }, screenInfo, d3dInfo, vkInfo)
                            .joinToString(" • ")
                            .takeIf { it.isNotBlank() }
                    }
                com.ruralerides.snapvm.ui.components.WatchdogRecoveryBanner(
                    visible = true,
                    title = watchdogTitle,
                    reasonSummary = watchdogReason,
                    currentMode = liveDisplayPathMode,
                    diagHint = watchdogDiagHint,
                    onRetryAuto3d = {
                        val vmId = activeVm?.id ?: return@WatchdogRecoveryBanner
                        liveTunerConfig = runtimeProcessManager.resetAutoHealAndRetest(vmId)
                        dismissedWatchdogKey = watchdogTriggerKey
                    },
                    onSwitchSafe2d = {
                        val vmId = activeVm?.id ?: return@WatchdogRecoveryBanner
                        liveTunerConfig = runtimeProcessManager.applyLiveDisplayPathMode(
                            vmId,
                            com.ruralerides.snapvm.engine.LiveDisplayPathMode.MEMFD_2D_SAFE
                        )
                        dismissedWatchdogKey = watchdogTriggerKey
                    },
                    onSwitchVnc = {
                        val vmId = activeVm?.id ?: return@WatchdogRecoveryBanner
                        liveTunerConfig = runtimeProcessManager.applyLiveDisplayPathMode(
                            vmId,
                            com.ruralerides.snapvm.engine.LiveDisplayPathMode.VNC_FALLBACK
                        )
                        onConnectVnc(displayPort)
                        dismissedWatchdogKey = watchdogTriggerKey
                    },
                    onExportDiag = {
                        com.ruralerides.snapvm.ui.components.launchSanitizedDiagBundleShare(
                            context = context,
                            vm = activeVm,
                            rawLaunchCommandArgs = activeCommandLine.split(Regex("\\s+")).filter { it.isNotBlank() },
                            recentLogLines = consoleLogs.map { it.text }
                        )
                    },
                    onDismiss = { dismissedWatchdogKey = watchdogTriggerKey },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(top = 48.dp, start = 12.dp, end = 12.dp)
                        .widthIn(max = 560.dp)
                )
            }
        }

        val liveInstallerTitle = remember(consoleLogs.size) {
            consoleLogs.lastOrNull { it.text.contains("setup", true) || it.text.contains("installer", true) }?.text
        }
        val dockContext = LocalContext.current
        SnappyFloatingCoPilotOverlay(
            enabled = snappySettings.floatingBubbleEnabled && !kioskModeLocked,
            hasCrashAlert = crashDiagnosis != null || hasCriticalRuntimeError,
            batteryTempC = batterySnapshot.temperatureC,
            ramRssMb = 0,
            audioUnderruns = 0,
            activeInstallerWindowTitle = liveInstallerTitle,
            onOpenSnappy = { showSnappyDialog = true },
            onHideBubble = {
                com.ruralerides.snapvm.engine.SnappyContextPacker.updateSettings(dockContext) {
                    it.copy(floatingBubbleEnabled = false)
                }
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 10.dp, bottom = if (!isImmersiveFullscreen && showProKeyboardToolbar) 128.dp else 14.dp)
        )
    }

    DisplayConsoleSheetsBridge(
        props = props,
        displayPort = displayPort,
        wineX11Frame = wineX11Frame,
        liveFramePacing = liveFramePacing,
        trackpadX = trackpadX,
        trackpadY = trackpadY,
        onTrackpadPosChanged = { nx, ny -> trackpadX = nx; trackpadY = ny },
        pointerSpeedScale = pointerSpeedScale,
        onPointerSpeedScaleUpdated = { pointerSpeedScale = it },
        pointerAcceleration = pointerAcceleration,
        densityPx = densityPx,
        showSnapshotsDialog = showSnapshotsDialog,
        onShowSnapshotsDialogChange = { showSnapshotsDialog = it },
        showInspectorDialog = showInspectorDialog,
        onShowInspectorDialogChange = { showInspectorDialog = it },
        onOpenAdbBridge = { showAdbBridgeDialog = true },
        showLanQrDialog = showLanQrDialog,
        onShowLanQrDialogChange = { showLanQrDialog = it },
        showAudioMixerDialog = showAudioMixerDialog,
        onShowAudioMixerDialogChange = { showAudioMixerDialog = it },
        showShaderPickerDialog = showShaderPickerDialog,
        onShowShaderPickerDialogChange = { showShaderPickerDialog = it },
        showKioskUnlockDialog = showKioskUnlockDialog,
        onShowKioskUnlockDialogChange = { showKioskUnlockDialog = it },
        showShareDrawerDialog = showShareDrawerDialog,
        onShowShareDrawerDialogChange = { showShareDrawerDialog = it },
        showUsbMicDialog = showUsbMicDialog,
        onShowUsbMicDialogChange = { showUsbMicDialog = it },
        showAddMacroDialog = showAddMacroDialog,
        onShowAddMacroDialogChange = { showAddMacroDialog = it },
        showCalibrationDialog = showCalibrationDialog,
        onShowCalibrationDialogChange = { showCalibrationDialog = it },
        showSnappyDialog = showSnappyDialog,
        onShowSnappyDialogChange = { showSnappyDialog = it },
        showControlCenterDialog = showControlCenterDialog,
        onShowControlCenterDialogChange = { showControlCenterDialog = it },
        showPerfHud = showPerfHud,
        onShowPerfHudChange = {
            showPerfHud = it
            onShowPerfHudDefaultChange(it)
        },
        showGamepadOverlay = showGamepadOverlay,
        onToggleGamepadOverlay = { showGamepadOverlay = !showGamepadOverlay },
        showQuickComboBar = showQuickComboBar,
        onToggleQuickComboBar = { showQuickComboBar = !showQuickComboBar }
    )
    if (showDisplayHelpDialog) {
        DisplayBackendHelpDialog(
            activeDisplayBackend = activeVm?.displayBackend.orEmpty(),
            activeVgaCard = activeVm?.vgaCard.orEmpty(),
            onDismiss = { showDisplayHelpDialog = false }
        )
    }
    if (showLiveTunerDialog) {
        val vmId = activeVm?.id ?: 0
        val currentDisplayPathLabel = when {
            activeQgeState.connected && activeQgeState.isZeroCopyAhb -> "3D-AHB-ZeroCopy"
            activeQgeState.connected -> "2D-memfd-ZeroCopy"
            vncConnectionState is VncConnectionState.Connected -> "VNC"
            else -> liveDisplayPathMode.label
        }
        val (fbW, fbH) = connectedFbDims ?: (0 to 0)
        val initialHeadroom = remember(showLiveTunerDialog) {
            runCatching { com.ruralerides.snapvm.engine.SnapResourceFocusEngine.readHostMemoryHeadroom() }
                .getOrDefault(com.ruralerides.snapvm.engine.SnapResourceFocusEngine.HostMemoryHeadroom(0, 0))
        }
        com.ruralerides.snapvm.ui.components.LiveDisplayInputTunerDialog(
            vmName = activeVm?.name ?: "Active VM",
            config = liveTunerConfig,
            health = com.ruralerides.snapvm.ui.components.LiveVmHealthSnapshot(
                activeDisplayPathLabel = currentDisplayPathLabel,
                framebufferWidth = fbW,
                framebufferHeight = fbH,
                usbController = activeUsbController.ifBlank { activeVm?.usbController ?: "qemu-xhci" },
                activeTbSizeMb = activeEffectiveTbSizeMb,
                guestRamMb = activeLaunchedRamMb.takeIf { it > 0 } ?: (activeVm?.ramLimitMb ?: 0),
                hostMemAvailableMb = initialHeadroom.memAvailableMb,
                hostMemTotalMb = initialHeadroom.memTotalMb,
                lastReclaim = lastPreLaunchReclaim
            ),
            onSelectDisplayPath = { mode ->
                liveTunerConfig = runtimeProcessManager.applyLiveDisplayPathMode(vmId, mode)
                if (mode == com.ruralerides.snapvm.engine.LiveDisplayPathMode.VNC_FALLBACK) {
                    onConnectVnc(displayPort)
                }
            },
            onSelectRefreshRate = { hz ->
                liveTunerConfig = runtimeProcessManager.applyLiveRefreshRate(vmId, hz)
            },
            onUpdateConfig = { updated ->
                val saved = com.ruralerides.snapvm.engine.VmRuntimeTunerStore.save(context, vmId, updated)
                liveTunerConfig = saved
                pointerSpeedScale = saved.trackpadSpeed
                props.onUpdateTouchCalibration { base -> saved.applyToTouchCalibration(base) }
                onPointerSpeedScaleChange(saved.trackpadSpeed)
            },
            onResyncGeometryNow = {
                val qgeDims = runtimeProcessManager.resyncLiveFramebufferGeometry()
                val synced = qgeDims?.takeIf { it.first > 0 && it.second > 0 } ?: connectedFbDims
                if (synced != null && synced.first > 0 && synced.second > 0) {
                    val cx = synced.first / 2
                    val cy = synced.second / 2
                    trackpadX = cx.toFloat()
                    trackpadY = cy.toFloat()
                    lastSyncedFbDims = synced
                    viewportZoom = TouchInputCalibration.MIN_ZOOM
                    viewportPan = Offset.Zero
                    onSendVncPointer(0, cx, cy)
                    "Synced ${synced.first}x${synced.second} • cursor centered ($cx, $cy)"
                } else {
                    "Display geometry pending first guest frame"
                }
            },
            onResetAutoHealAndRetest = {
                liveTunerConfig = runtimeProcessManager.resetAutoHealAndRetest(vmId)
            },
            onRelaunchSafe2dBoot = if (activeVm != null) {
                { props.onRelaunchSafe2dBoot() }
            } else {
                null
            },
            onExportDiagBundle = {
                com.ruralerides.snapvm.ui.components.launchSanitizedDiagBundleShare(
                    context = context,
                    vm = activeVm,
                    rawLaunchCommandArgs = activeCommandLine.split(Regex("\\s+")).filter { it.isNotBlank() },
                    recentLogLines = consoleLogs.map { it.text }
                )
            },
            showVmvgaVulkanIcdToggle = activeVm?.vgaCard?.contains("vmvga", ignoreCase = true) == true,
            scalingMode = scalingMode,
            onSelectScalingMode = onSetScalingMode,
            turnipIcdAvailable = remember(showLiveTunerDialog) {
                val activeDriverId = com.ruralerides.snapvm.engine.VulkanDriverManager.getActiveDriverId(context).orEmpty()
                val icd = com.ruralerides.snapvm.engine.QemuProcessManager.resolveVmvgaTurnipIcdJson(
                    filesDir = context.filesDir,
                    nativeLibraryDir = context.applicationInfo.nativeLibraryDir,
                    activeTurnipDriverId = activeDriverId
                )
                icd != null && com.ruralerides.snapvm.engine.QemuProcessManager.verifyTurnipIcdSupportsSurface(icd)
            },
            turnipIcdLabel = remember(showLiveTunerDialog) {
                val activeDriverId = com.ruralerides.snapvm.engine.VulkanDriverManager.getActiveDriverId(context).orEmpty()
                com.ruralerides.snapvm.engine.QemuProcessManager.resolveVmvgaTurnipIcdJson(
                    filesDir = context.filesDir,
                    nativeLibraryDir = context.applicationInfo.nativeLibraryDir,
                    activeTurnipDriverId = activeDriverId
                )?.name
            },
            turnipIcdExtensionSummary = remember(showLiveTunerDialog) {
                val activeDriverId = com.ruralerides.snapvm.engine.VulkanDriverManager.getActiveDriverId(context).orEmpty()
                val icd = com.ruralerides.snapvm.engine.QemuProcessManager.resolveVmvgaTurnipIcdJson(
                    filesDir = context.filesDir,
                    nativeLibraryDir = context.applicationInfo.nativeLibraryDir,
                    activeTurnipDriverId = activeDriverId
                )
                icd?.let { com.ruralerides.snapvm.engine.QemuProcessManager.inspectTurnipIcdCapabilities(it)?.formatExtensionSummary() }
            },
            onDismiss = { showLiveTunerDialog = false }
        )
    }
}

@Composable
private fun DisplayConsoleSheetsBridge(
    props: DisplayConsoleProps,
    displayPort: Int,
    wineX11Frame: androidx.compose.ui.graphics.ImageBitmap?,
    liveFramePacing: com.ruralerides.snapvm.engine.SnappyVmFeaturePack.FramePacingSummary,
    trackpadX: Float,
    trackpadY: Float,
    onTrackpadPosChanged: (Float, Float) -> Unit,
    pointerSpeedScale: Float,
    onPointerSpeedScaleUpdated: (Float) -> Unit,
    pointerAcceleration: PointerAcceleration,
    densityPx: Float,
    showSnapshotsDialog: Boolean,
    onShowSnapshotsDialogChange: (Boolean) -> Unit,
    showInspectorDialog: Boolean,
    onShowInspectorDialogChange: (Boolean) -> Unit,
    onOpenAdbBridge: () -> Unit,
    showLanQrDialog: Boolean,
    onShowLanQrDialogChange: (Boolean) -> Unit,
    showAudioMixerDialog: Boolean,
    onShowAudioMixerDialogChange: (Boolean) -> Unit,
    showShaderPickerDialog: Boolean,
    onShowShaderPickerDialogChange: (Boolean) -> Unit,
    showKioskUnlockDialog: Boolean,
    onShowKioskUnlockDialogChange: (Boolean) -> Unit,
    showShareDrawerDialog: Boolean,
    onShowShareDrawerDialogChange: (Boolean) -> Unit,
    showUsbMicDialog: Boolean,
    onShowUsbMicDialogChange: (Boolean) -> Unit,
    showAddMacroDialog: Boolean,
    onShowAddMacroDialogChange: (Boolean) -> Unit,
    showCalibrationDialog: Boolean,
    onShowCalibrationDialogChange: (Boolean) -> Unit,
    showSnappyDialog: Boolean,
    onShowSnappyDialogChange: (Boolean) -> Unit,
    showControlCenterDialog: Boolean,
    onShowControlCenterDialogChange: (Boolean) -> Unit,
    showPerfHud: Boolean,
    onShowPerfHudChange: (Boolean) -> Unit,
    showGamepadOverlay: Boolean,
    onToggleGamepadOverlay: () -> Unit,
    showQuickComboBar: Boolean,
    onToggleQuickComboBar: () -> Unit
) {
    val context = LocalContext.current
    val shareUploadPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            props.onUploadUriToShareServer(uri)
        }
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            props.onSetMicPassthrough(true)
        }
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            props.onToggleWebcam()
        }
    }

    DisplayConsoleDialogsHost(
        activeVm = props.activeVm,
        processState = props.processState,
        activeAccelStatus = props.activeAccelStatus,
        snapshots = props.snapshots,
        onSaveSnapshot = props.onSaveSnapshot,
        onLoadSnapshot = props.onLoadSnapshot,
        onDeleteSnapshot = props.onDeleteSnapshot,
        liveInspector = props.liveInspector,
        onRefreshLiveInspector = props.onRefreshLiveInspector,
        onHotSwapIsoClick = props.onHotSwapIsoClick,
        onEjectIsoClick = props.onEjectIsoClick,
        onMountDiskClick = props.onMountDiskClick,
        onSetGuestNicLink = props.onSetGuestNicLink,
        onInjectGuestNmi = props.onInjectGuestNmi,
        onPingGuestAgent = props.onPingGuestAgent,
        onSyncGuestClock = props.onSyncGuestClock,
        onExportCrashDump = props.onExportCrashDump,
        secondaryVmName = props.secondaryVmName,
        secondaryProcessState = props.secondaryProcessState,
        onStopSlot2 = props.onStopSlot2,
        lanRemoteState = props.lanRemoteState,
        onToggleLanStream = props.onToggleLanStream,
        audioStreaming = props.audioStreaming,
        audioMuted = props.audioMuted,
        audioVolume = props.audioVolume,
        audioLatencyMode = props.audioLatencyMode,
        pttMicActive = props.pttMicActive,
        onToggleAudioMute = props.onToggleAudioMute,
        onAudioVolumeChange = props.onAudioVolumeChange,
        onAudioLatencyModeChange = props.onAudioLatencyModeChange,
        onPttMicChange = props.onPttMicChange,
        onRequestMicPermission = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
        lastOcrResult = props.lastOcrResult,
        onDismissOcr = props.onDismissOcr,
        lastBenchmarkCard = props.lastBenchmarkCard,
        onDismissBenchmarkCard = props.onDismissBenchmarkCard,
        displayShaderFilter = props.displayShaderFilter,
        onSelectDisplayShaderFilter = props.onSelectDisplayShaderFilter,
        onUnlockKiosk = props.onUnlockKiosk,
        shareServerRunning = props.shareServerRunning,
        shareServerRootLabel = props.shareServerRootLabel,
        shareServerGuestUrl = props.shareServerGuestUrl,
        shareServerWebDavPath = props.shareServerWebDavPath,
        shareServerFiles = props.shareServerFiles,
        onStartShareServer = props.onStartShareServer,
        onStopShareServer = props.onStopShareServer,
        onUploadShareClick = { shareUploadPickerLauncher.launch(arrayOf("*/*")) },
        onDeleteShareServerFile = props.onDeleteShareServerFile,
        micCapturing = props.micCapturing,
        micLevel = props.micLevel,
        onSetMicPassthrough = props.onSetMicPassthrough,
        usbDevices = props.usbDevices,
        onRefreshUsbDevices = props.onRefreshUsbDevices,
        onRequestUsbPermission = props.onRequestUsbPermission,
        onAddCustomMacro = props.onAddCustomMacro,
        vncConnectionState = props.vncConnectionState,
        touchCalibration = props.touchCalibration,
        cursorMode = props.cursorMode,
        onToggleCursorMode = props.onToggleCursorMode,
        onUpdateTouchCalibration = { updater ->
            props.onUpdateTouchCalibration(updater)
            onPointerSpeedScaleUpdated(updater(props.touchCalibration).clamped().pointerSpeedScale)
        },
        onResetTouchCalibration = {
            props.onResetTouchCalibration()
            onPointerSpeedScaleUpdated(TouchCalibrationConfig().pointerSpeedScale)
        },
        trackpadX = trackpadX,
        trackpadY = trackpadY,
        onTrackpadPosChanged = onTrackpadPosChanged,
        pointerAcceleration = pointerAcceleration,
        densityPx = densityPx,
        onSendVncPointer = props.onSendVncPointer,
        consoleLogs = props.consoleLogs,
        vncCurrentFps = props.vncCurrentFps,
        captureViewerBitmap = {
            props.vncClient.latestNativeBitmap()
                ?: com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getWineProcessManager(context.applicationContext).copyActiveX11Bitmap()
                ?: wineX11Frame?.asAndroidBitmap()
        },
        onUpdateVmEntity = props.onUpdateVmEntity,
        onVmAiAction = props.onVmAiAction,
        showSnapshotsDialog = showSnapshotsDialog,
        onShowSnapshotsDialogChange = onShowSnapshotsDialogChange,
        showInspectorDialog = showInspectorDialog,
        onShowInspectorDialogChange = onShowInspectorDialogChange,
        onOpenAdbBridge = onOpenAdbBridge,
        showLanQrDialog = showLanQrDialog,
        onShowLanQrDialogChange = onShowLanQrDialogChange,
        showAudioMixerDialog = showAudioMixerDialog,
        onShowAudioMixerDialogChange = onShowAudioMixerDialogChange,
        showShaderPickerDialog = showShaderPickerDialog,
        onShowShaderPickerDialogChange = onShowShaderPickerDialogChange,
        showKioskUnlockDialog = showKioskUnlockDialog,
        onShowKioskUnlockDialogChange = onShowKioskUnlockDialogChange,
        showShareDrawerDialog = showShareDrawerDialog,
        onShowShareDrawerDialogChange = onShowShareDrawerDialogChange,
        showUsbMicDialog = showUsbMicDialog,
        onShowUsbMicDialogChange = onShowUsbMicDialogChange,
        showAddMacroDialog = showAddMacroDialog,
        onShowAddMacroDialogChange = onShowAddMacroDialogChange,
        showCalibrationDialog = showCalibrationDialog,
        onShowCalibrationDialogChange = onShowCalibrationDialogChange,
        showSnappyDialog = showSnappyDialog,
        onShowSnappyDialogChange = onShowSnappyDialogChange
    )

    if (showControlCenterDialog) {
        DisplayConsoleControlCenterDialog(
            activeVm = props.activeVm,
            processState = props.processState,
            displayPort = displayPort,
            snapshotsCount = props.snapshots.size,
            shareServerRunning = props.shareServerRunning,
            vncCurrentFps = props.vncCurrentFps,
            vncTargetFps = props.vncTargetFps,
            vncTurboVideoMode = props.vncTurboVideoMode,
            useNativeSurfaceRenderer = props.useNativeSurfaceRenderer,
            renderScale = props.renderScale,
            displayShaderFilter = props.displayShaderFilter,
            showPerfHud = showPerfHud,
            externalDisplays = props.externalDisplays,
            isExternalDisplayProjected = props.isExternalDisplayProjected,
            audioMuted = props.audioMuted,
            audioStreaming = props.audioStreaming,
            micCapturing = props.micCapturing,
            webcamState = props.webcamState,
            lanRemoteState = props.lanRemoteState,
            activeVirtualMonitor = props.activeVirtualMonitor,
            activeSlotIndex = props.activeSlotIndex,
            secondaryVmName = props.secondaryVmName,
            showGamepadOverlay = showGamepadOverlay,
            showQuickComboBar = showQuickComboBar,
            kioskModeLocked = props.kioskModeLocked,
            liveFramePacing = liveFramePacing,
            onDismiss = { onShowControlCenterDialogChange(false) },
            onHotSwapIsoClick = props.onHotSwapIsoClick,
            onMountVirtioDriversClick = props.onMountVirtioDriversClick,
            onMountCustomDriverIsoClick = props.onMountCustomDriverIsoClick,
            onEjectCustomDriverIsoClick = props.onEjectCustomDriverIsoClick,
            snapDriversIsoReady = props.snapDriversIsoReady,
            onMountSnapDriversIsoClick = props.onMountSnapDriversIsoClick,
            onMountQuickQxlDriverClick = props.onMountQuickQxlDriverClick,
            onEjectIsoClick = props.onEjectIsoClick,
            onMountDiskClick = props.onMountDiskClick,
            onOpenSoftwareCatalogClick = props.onOpenSoftwareCatalogClick,
            onRefreshShareServer = props.onRefreshShareServer,
            onOpenShareDrawer = { onShowShareDrawerDialogChange(true) },
            onMountShareInGuest = props.onMountShareInGuest,
            onQuickSaveState = props.onQuickSaveState,
            onOpenSnapshots = { onShowSnapshotsDialogChange(true) },
            onSendBootAnyKey = props.onSendBootAnyKey,
            onSendEnterUefiSetup = props.onSendEnterUefiSetup,
            onSendBootMenu = props.onSendBootMenu,
            onSendBiosDel = { props.onSendVncKeyWithModifiers(0xFFFF, false, false, false, false) },
            onBypassWin11Oobe = props.onBypassWin11Oobe,
            onQmpResume = props.onQmpResume,
            onQmpPause = props.onQmpPause,
            onQmpReset = props.onQmpReset,
            onRelaunchVmClick = props.onRelaunchVmClick,
            onQmpAcpiPowerdown = props.onQmpAcpiPowerdown,
            onWarmBootSaveExit = props.onWarmBootSaveExit,
            onMoveToBackground = props.onMoveToBackground,
            onCycleTargetFps = props.onCycleTargetFps,
            onToggleTurboVideoMode = props.onToggleTurboVideoMode,
            onToggleNativeSurfaceRenderer = props.onToggleNativeSurfaceRenderer,
            onCycleRenderScale = props.onCycleRenderScale,
            onOpenShaderPicker = { onShowShaderPickerDialogChange(true) },
            onTogglePerfHud = { onShowPerfHudChange(!showPerfHud) },
            onEnterPipMode = props.onEnterPipMode,
            onToggleExternalDisplay = props.onToggleExternalDisplay,
            onToggleExternalControllerMode = props.onToggleExternalControllerMode,
            onOpenExternalDisplay = props.onOpenExternalDisplay,
            onToggleAudioMute = props.onToggleAudioMute,
            onOpenAudioMixer = { onShowAudioMixerDialogChange(true) },
            onRefreshUsbDevices = props.onRefreshUsbDevices,
            onOpenUsbMicDialog = { onShowUsbMicDialogChange(true) },
            onToggleWebcamOrRequestPermission = {
                if (props.webcamState.isStreaming) {
                    props.onToggleWebcam()
                } else {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) props.onToggleWebcam() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }
            },
            onOpenLanQr = { onShowLanQrDialogChange(true) },
            onSelectVirtualMonitor = props.onSelectVirtualMonitor,
            onSwitchVmSlot = props.onSwitchVmSlot,
            onTypeClipboardViaQmp = props.onTypeClipboardViaQmp,
            onPasteClipboardToVm = props.onPasteClipboardToVm,
            onToggleGamepadOverlay = onToggleGamepadOverlay,
            onToggleQuickComboBar = onToggleQuickComboBar,
            onCaptureOcr = props.onCaptureOcr,
            onGenerateBenchmarkCard = props.onGenerateBenchmarkCard,
            onRefreshLiveInspector = props.onRefreshLiveInspector,
            onOpenInspector = { onShowInspectorDialogChange(true) },
            onQmpBalloonReclaim = props.onQmpBalloonReclaim,
            onQmpWakeup = props.onQmpWakeup,
            onOpenCalibration = { onShowCalibrationDialogChange(true) },
            onLockOrUnlockKiosk = {
                if (props.kioskModeLocked) onShowKioskUnlockDialogChange(true) else props.onLockKiosk()
            },
            onOpenSnappy = { onShowSnappyDialogChange(true) },
            onCaptureScreenshotPng = {
                props.onCaptureScreenshotPng(
                    props.vncClient.latestNativeBitmap()
                        ?: com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getWineProcessManager(context.applicationContext).copyActiveX11Bitmap()
                        ?: wineX11Frame?.asAndroidBitmap()
                )
            },
            onOpenVmDeepInspector = props.onOpenVmDeepInspector
        )
    }
}

@Composable
private fun DisplayConsoleHeaderAndStatusCard(
    isImmersiveFullscreen: Boolean,
    showDisplayView: Boolean,
    onShowDisplayViewChange: (Boolean) -> Unit,
    consoleSubTab: Int,
    onConsoleSubTabChange: (Int) -> Unit,
    serialHasPrompt: Boolean,
    combinedRuntimeErrors: List<ConsoleLogLine>,
    showLiveErrorWindow: Boolean,
    onShowLiveErrorWindowChange: (Boolean) -> Unit,
    onDismissErrorCountChange: (Int) -> Unit,
    onCaptureScreenshotClick: () -> Unit,
    onOpenSnappyClick: () -> Unit,
    onOpenLiveTunerClick: () -> Unit,
    showLiveTunerDialog: Boolean,
    onOpenDisplayHelpClick: () -> Unit,
    softKeyboardActive: Boolean,
    showProKeyboardToolbar: Boolean,
    onToggleSoftKeyboard: () -> Unit,
    showControlCenterDialog: Boolean,
    onOpenControlCenterClick: () -> Unit,
    onToggleFullscreen: (Boolean) -> Unit,
    onCopyLogs: () -> Unit,
    onShareLogs: () -> Unit,
    onClearLogs: () -> Unit,
    crashDiagnosis: com.ruralerides.snapvm.engine.QemuCrashDiagnosis?,
    hasCriticalRuntimeError: Boolean,
    onAutoFixAndRelaunch: () -> Unit,
    activeVm: VirtualMachineEntity?,
    wineX11Frame: androidx.compose.ui.graphics.ImageBitmap?,
    vncConnectionState: VncConnectionState,
    processState: QemuProcessState,
    activeAccelStatus: String,
    displayPort: Int,
    vncCurrentFps: Int,
    onRefreshLiveInspector: () -> Unit,
    onOpenInspectorDialog: () -> Unit,
    viewportZoom: Float,
    onResetViewport: () -> Unit,
    cursorMode: CursorInputMode,
    onToggleCursorMode: () -> Unit,
    pointerSpeedScale: Float,
    onCyclePointerSpeedScale: (Float) -> Unit,
    onOpenCalibrationDialog: () -> Unit,
    scalingMode: ResolutionScalingMode,
    onCycleScalingMode: () -> Unit,
    onDisconnectVnc: () -> Unit,
    onConnectVnc: (Int) -> Unit,
    vncActiveButtonMask: Int,
    isSandboxSession: Boolean,
    thermalThrottleStatus: ThermalThrottleStatus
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
                            onClick = { onShowDisplayViewChange(true) },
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
                                onConsoleSubTabChange(0)
                                onShowDisplayViewChange(false)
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
                                onConsoleSubTabChange(1)
                                onShowDisplayViewChange(false)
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
                    item {
                        FilterChip(
                            selected = false,
                            onClick = onOpenSnappyClick,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = Color(0xFF2DD4BF),
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("AI Tools", maxLines = 1, softWrap = false) },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, false),
                            shape = tokens.buttonShape(),
                            modifier = Modifier.testTag("tab_inline_ai_tools")
                        )
                    }
                    if (combinedRuntimeErrors.isNotEmpty() || showLiveErrorWindow) {
                        item {
                            FilterChip(
                                selected = showLiveErrorWindow,
                                onClick = {
                                    onShowDisplayViewChange(true)
                                    val next = !showLiveErrorWindow
                                    onShowLiveErrorWindowChange(next)
                                    if (!next) onDismissErrorCountChange(combinedRuntimeErrors.size)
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
                            onClick = onCaptureScreenshotClick,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("capture_vm_screenshot_png_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.CameraAlt,
                                contentDescription = "Save PNG Screenshot",
                                tint = tokens.secondaryAccent
                            )
                        }
                        IconButton(
                            onClick = onOpenSnappyClick,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("open_vm_snappy_copilot_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = "Ask Snappy AI Co-Pilot",
                                tint = Color(0xFF2DD4BF)
                            )
                        }
                        IconButton(
                            onClick = onOpenLiveTunerClick,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("open_live_tuner_sheet_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DisplaySettings,
                                contentDescription = "Live Display & Input Tuner",
                                tint = if (showLiveTunerDialog) tokens.primaryAccent else tokens.secondaryAccent
                            )
                        }
                        IconButton(
                            onClick = onOpenDisplayHelpClick,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("viewer_display_help_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                                contentDescription = "Display and 3D guide",
                                tint = tokens.textSecondary
                            )
                        }
                        IconButton(
                            onClick = onToggleSoftKeyboard,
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
                            onClick = onOpenControlCenterClick,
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
        if (!isImmersiveFullscreen && (crashDiagnosis != null || hasCriticalRuntimeError)) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.28f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vm_display_crash_triage_bar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.WarningAmber,
                        contentDescription = "Runtime error",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = crashDiagnosis?.category?.title ?: "Runtime warning detected",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = onOpenSnappyClick,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("vm_triage_ask_snappy_btn")
                    ) {
                        Text("Ask Snappy", maxLines = 1, softWrap = false)
                    }
                    if (crashDiagnosis != null) {
                        Button(
                            onClick = onAutoFixAndRelaunch,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("vm_triage_autofix_btn")
                        ) {
                            Text("Auto-Fix", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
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
                currentWineFrame != null -> "${currentWineFrame.width}×${currentWineFrame.height} • SnapVM X11 :0"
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
                                onOpenInspectorDialog()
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
                                onClick = onResetViewport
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
                                    onCyclePointerSpeedScale(nextScale)
                                }
                            )
                        }
                        ProKeyButton(
                            label = "Calibrate",
                            testTag = "touch_calibrate_button",
                            onClick = onOpenCalibrationDialog
                        )
                        ProKeyButton(
                            label = scalingMode.label,
                            onClick = onCycleScalingMode
                        )
                        if (vncConnectionState is VncConnectionState.Connected || vncConnectionState is VncConnectionState.Connecting) {
                            IconButton(
                                onClick = onDisconnectVnc,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("vnc_disconnect_button")
                            ) {
                                Icon(Icons.Default.LinkOff, contentDescription = "Disconnect Display", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            }
                        } else {
                            IconButton(
                                onClick = { onConnectVnc(displayPort) },
                                modifier = Modifier
                                    .size(48.dp)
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
                        modifier = Modifier.clickable(onClick = onOpenControlCenterClick)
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
    }
}

@Composable
private fun DisplayConsoleSurfaceAndBootOverlay(
    isImmersiveFullscreen: Boolean,
    hasActiveFrame: Boolean,
    isH264HardwareActive: Boolean,
    surfaceFocusRequester: FocusRequester,
    imeFocusRequester: FocusRequester,
    hapticsEnabled: Boolean,
    onTriggerKeyHaptic: () -> Unit,
    onSendVncKeyWithModifiers: (keysym: Int, ctrl: Boolean, alt: Boolean, shift: Boolean, superWin: Boolean) -> Unit,
    onSendVncKeyRaw: (keysym: Int, down: Boolean) -> Unit,
    onSetVncPointerButton: (buttonBit: Int, pressed: Boolean) -> Unit,
    onCanvasSizeChanged: (IntSize) -> Unit,
    latestSoftKeyboardActive: Boolean,
    latestWineFrame: androidx.compose.ui.graphics.ImageBitmap?,
    latestVncClient: VncClient,
    latestCanvasSize: IntSize,
    latestCursorMode: CursorInputMode,
    latestScalingMode: ResolutionScalingMode,
    latestDensity: Float,
    latestSendPointer: (buttonMask: Int, x: Int, y: Int) -> Unit,
    latestTouchCal: TouchCalibrationConfig,
    latestHapticsEnabled: Boolean,
    latestTriggerHaptic: () -> Unit,
    pointerAcceleration: PointerAcceleration,
    pointerCoroutineScope: CoroutineScope,
    trackpadXState: MutableState<Float>,
    trackpadYState: MutableState<Float>,
    trackpadDraggingState: MutableState<Boolean>,
    lastSingleTapMsState: MutableState<Long>,
    viewportZoomState: MutableState<Float>,
    viewportPanState: MutableState<Offset>,
    isExternalDisplayProjected: Boolean,
    activeVm: VirtualMachineEntity?,
    externalDisplays: List<ExternalDisplayInfo>,
    touchCalibration: TouchCalibrationConfig,
    onOpenCalibrationDialog: () -> Unit,
    onSendRelativePointerDelta: (dx: Float, dy: Float, buttonMask: Int) -> Unit,
    onSendVncPointer: (buttonMask: Int, x: Int, y: Int) -> Unit,
    onToggleExternalDisplay: () -> Unit,
    displayPort: Int,
    activeAccelStatus: String,
    onOpenExternalDisplay: (String, Int) -> Unit,
    useNativeSurfaceRenderer: Boolean,
    vncClient: VncClient,
    wineX11Frame: androidx.compose.ui.graphics.ImageBitmap?,
    thermalThrottleStatus: ThermalThrottleStatus,
    vncTargetFps: Int,
    renderScale: Float,
    scalingMode: ResolutionScalingMode,
    cursorMode: CursorInputMode,
    vncActiveButtonMask: Int,
    displayShaderFilter: com.ruralerides.snapvm.engine.DisplayShaderFilter,
    arrSyncEnabled: Boolean,
    processState: QemuProcessState,
    displayBackend: String,
    vncConnectionState: VncConnectionState,
    consoleLogs: List<ConsoleLogLine>,
    onConnectVnc: (Int) -> Unit,
    onToggleFullscreen: (Boolean) -> Unit,
    onOpenFullLogcat: () -> Unit
) {
    val context = LocalContext.current
    val activeQgeClientForInput by remember(context) {
        com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getProcessManager(context.applicationContext).activeQgeDisplayClient
    }.collectAsStateWithLifecycle()
    val curQgeClient by rememberUpdatedState(activeQgeClientForInput)
    val curSoftKeyboardActive by rememberUpdatedState(latestSoftKeyboardActive)
    val curWineFrame by rememberUpdatedState(latestWineFrame)
    val curVncClient by rememberUpdatedState(latestVncClient)
    val curCanvasSize by rememberUpdatedState(latestCanvasSize)
    val curCursorMode by rememberUpdatedState(latestCursorMode)
    val curScalingMode by rememberUpdatedState(latestScalingMode)
    val curDensity by rememberUpdatedState(latestDensity)
    val curSendPointer by rememberUpdatedState(latestSendPointer)
    val curTouchCal by rememberUpdatedState(latestTouchCal)
    val curHapticsEnabled by rememberUpdatedState(latestHapticsEnabled)
    val curTriggerHaptic by rememberUpdatedState(latestTriggerHaptic)
    val extDisplayState by com.ruralerides.snapvm.engine.SnapExternalDisplayManager.state.collectAsStateWithLifecycle()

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
                val shortcutDecision = com.ruralerides.snapvm.engine.PhysicalShortcutCapturePolicy.evaluateKeyEvent(
                    keyCode = nativeCode,
                    metaState = nativeEvt.metaState,
                    captureEnabled = extDisplayState.capturePhysicalShortcuts
                )
                if (shortcutDecision == com.ruralerides.snapvm.engine.PhysicalShortcutCapturePolicy.ShortcutDecision.ReleaseCaptureChord) {
                    if (isDown) {
                        com.ruralerides.snapvm.engine.SnapExternalDisplayManager.setPhysicalShortcutCapture(false)
                    }
                    return@onPreviewKeyEvent true
                }
                val shouldIntercept =
                    shortcutDecision is com.ruralerides.snapvm.engine.PhysicalShortcutCapturePolicy.ShortcutDecision.ForwardToGuest ||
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
            .onSizeChanged(onCanvasSizeChanged)
            .pointerInput(Unit) {
                // Single stable pointerInput(Unit) prevents VNC frame arrivals from
                // canceling/restarting active drags mid-glide!
                var lastDirectTapMs = 0L
                var lastDirectTapScreenPos = Offset.Zero
                var lastDirectTapFbCoords = 0 to 0
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!curSoftKeyboardActive) {
                        runCatching { surfaceFocusRequester.requestFocus() }
                    } else {
                        runCatching { imeFocusRequester.requestFocus() }
                    }

                    fun currentActiveFbDims(): Pair<Int, Int> {
                        val activeWineImg = curWineFrame
                        val qge = curQgeClient
                        val qgeConnected = qge != null && qge.isConnected
                        val (qgeW, qgeH) = if (qgeConnected) qge!!.currentFramebufferSize() else (0 to 0)
                        val (vncW, vncH) = curVncClient.currentFramebufferSize()
                        return com.ruralerides.snapvm.engine.SnapQgeDisplayClient.resolveActiveFramebufferSize(
                            wineWidth = activeWineImg?.width ?: 0,
                            wineHeight = activeWineImg?.height ?: 0,
                            qgeConnected = qgeConnected,
                            qgeWidth = qgeW,
                            qgeHeight = qgeH,
                            vncWidth = vncW,
                            vncHeight = vncH
                        )
                    }

                    val (initialFbWidth, initialFbHeight) = currentActiveFbDims()
                    if (initialFbWidth <= 0 || initialFbHeight <= 0) return@awaitEachGesture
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
                        val curSize = curCanvasSize
                        val spanDelta = if (prevMultiSpan > 0f) abs(span - prevMultiSpan) else 0f
                        if (!isPinching && prevMultiSpan > 0f && spanDelta > 12f * curDensity) {
                            isPinching = true
                        }
                        if (isPinching && prevMultiSpan > 1f && span > 1f && curSize.width > 0 && curSize.height > 0) {
                            val newZoom = (viewportZoomState.value * (span / prevMultiSpan)).coerceIn(
                                TouchInputCalibration.MIN_ZOOM,
                                TouchInputCalibration.MAX_ZOOM
                            )
                            viewportZoomState.value = newZoom
                            val curPan = viewportPanState.value
                            val (liveFbW, liveFbH) = currentActiveFbDims()
                            if (liveFbW > 0 && liveFbH > 0) {
                                val rect = TouchInputCalibration.computeDisplayViewportRect(
                                    canvasWidth = curSize.width.toFloat(),
                                    canvasHeight = curSize.height.toFloat(),
                                    fbWidth = liveFbW,
                                    fbHeight = liveFbH,
                                    scalingMode = curScalingMode,
                                    zoomScale = newZoom,
                                    panX = curPan.x + avgDelta.x,
                                    panY = curPan.y + avgDelta.y
                                )
                                val (clampedX, clampedY) = TouchInputCalibration.clampPanOffset(
                                    panX = curPan.x + avgDelta.x,
                                    panY = curPan.y + avgDelta.y,
                                    canvasWidth = curSize.width.toFloat(),
                                    canvasHeight = curSize.height.toFloat(),
                                    zoomedWidth = rect.width,
                                    zoomedHeight = rect.height
                                )
                                viewportPanState.value = if (newZoom <= 1.02f) Offset.Zero else Offset(clampedX, clampedY)
                            }
                        } else {
                            val (steps, rem) = TouchInputCalibration.computeScrollWheelSteps(
                                accumulatedPx = twoFingerScrollAccum,
                                deltaPx = avgDelta.y,
                                density = curDensity,
                                scrollSpeedMultiplier = curTouchCal.scrollSpeedMultiplier,
                                naturalScrolling = curTouchCal.naturalScrolling
                            )
                            twoFingerScrollAccum = rem
                            if (steps != 0) {
                                val stepCount = abs(steps).coerceAtMost(5)
                                val wheelMask = if (steps > 0) 16 else 8
                                val px = trackpadXState.value.toInt()
                                val py = trackpadYState.value.toInt()
                                repeat(stepCount) {
                                    curSendPointer(wheelMask, px, py)
                                    curSendPointer(0, px, py)
                                }
                            }
                        }
                        prevMultiSpan = span
                        pressedChanges.forEach { it.consume() }
                        return trackpadXState.value.toInt() to trackpadYState.value.toInt()
                    }

                    if (curCursorMode == CursorInputMode.DIRECT_TOUCH) {
                        val cW = size.width.takeIf { it > 0 } ?: curCanvasSize.width
                        val cH = size.height.takeIf { it > 0 } ?: curCanvasSize.height
                        if (cW <= 0 || cH <= 0) return@awaitEachGesture
                        val cal = curTouchCal
                        val curPan = viewportPanState.value
                        var (lastVx, lastVy) = mapCanvasPointToFramebuffer(
                            touchX = down.position.x,
                            touchY = down.position.y,
                            canvasWidth = cW.toFloat(),
                            canvasHeight = cH.toFloat(),
                            fbWidth = initialFbWidth,
                            fbHeight = initialFbHeight,
                            scalingMode = curScalingMode,
                            zoomScale = viewportZoomState.value,
                            panX = curPan.x,
                            panY = curPan.y,
                            calibrationOffsetX = cal.directTouchOffsetX,
                            calibrationOffsetY = cal.directTouchOffsetY
                        )
                        val isQuickDoubleTapDown = (downTimeMs - lastDirectTapMs) in 1L..420L &&
                            hypot(down.position.x - lastDirectTapScreenPos.x, down.position.y - lastDirectTapScreenPos.y) <= 32f * curDensity
                        if (isQuickDoubleTapDown) {
                            lastVx = lastDirectTapFbCoords.first
                            lastVy = lastDirectTapFbCoords.second
                        }
                        var lastScreenPos = down.position
                        trackpadXState.value = lastVx.toFloat()
                        trackpadYState.value = lastVy.toFloat()
                        var sentLeftDown = !cal.directTouchLongPressRightClick
                        var longPressTriggered = false
                        var longPressJob: Job? = null
                        if (sentLeftDown) {
                            lastDirectTapMs = downTimeMs
                            lastDirectTapScreenPos = down.position
                            lastDirectTapFbCoords = lastVx to lastVy
                            curSendPointer(1, lastVx, lastVy)
                        } else {
                            curSendPointer(0, lastVx, lastVy)
                            longPressJob = pointerCoroutineScope.launch {
                                delay(cal.longPressRightClickDelayMs.toLong().coerceIn(200L, 800L))
                                if (!longPressTriggered && !isMultiTouch && totalTravelPx < 9.5f * curDensity) {
                                    longPressTriggered = true
                                    if (curHapticsEnabled) curTriggerHaptic()
                                    val px = trackpadXState.value.toInt()
                                    val py = trackpadYState.value.toInt()
                                    curSendPointer(4, px, py)
                                    delay(36L)
                                    curSendPointer(0, px, py)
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
                                            curSendPointer(0, lastVx, lastVy)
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
                                    lastScreenPos = activeChange.position
                                    val delta = activeChange.positionChange()
                                    if (delta != Offset.Zero) {
                                        totalTravelPx += hypot(delta.x, delta.y)
                                        if (!longPressTriggered) {
                                            if (!sentLeftDown && totalTravelPx >= 9.5f * curDensity) {
                                                longPressJob?.cancel()
                                                sentLeftDown = true
                                                curSendPointer(1, lastVx, lastVy)
                                            }
                                            val curW = size.width.takeIf { it > 0 } ?: curCanvasSize.width
                                            val curH = size.height.takeIf { it > 0 } ?: curCanvasSize.height
                                            if (curW > 0 && curH > 0) {
                                                val (liveFbW, liveFbH) = currentActiveFbDims().let {
                                                    if (it.first > 0 && it.second > 0) it else initialFbWidth to initialFbHeight
                                                }
                                                val liveCal = curTouchCal
                                                val livePan = viewportPanState.value
                                                val (vx, vy) = mapCanvasPointToFramebuffer(
                                                    touchX = activeChange.position.x,
                                                    touchY = activeChange.position.y,
                                                    canvasWidth = curW.toFloat(),
                                                    canvasHeight = curH.toFloat(),
                                                    fbWidth = liveFbW,
                                                    fbHeight = liveFbH,
                                                    scalingMode = curScalingMode,
                                                    zoomScale = viewportZoomState.value,
                                                    panX = livePan.x,
                                                    panY = livePan.y,
                                                    calibrationOffsetX = liveCal.directTouchOffsetX,
                                                    calibrationOffsetY = liveCal.directTouchOffsetY
                                                )
                                                lastVx = vx
                                                lastVy = vy
                                                trackpadXState.value = vx.toFloat()
                                                trackpadYState.value = vy.toFloat()
                                                curSendPointer(if (sentLeftDown) 1 else 0, vx, vy)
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
                                        totalTravelPx < 24f * curDensity &&
                                        (nowMs - downTimeMs) < 320L
                                    ) {
                                        if (curHapticsEnabled) curTriggerHaptic()
                                        pointerCoroutineScope.launch {
                                            curSendPointer(4, lastVx, lastVy)
                                            delay(32L)
                                            curSendPointer(0, lastVx, lastVy)
                                        }
                                    } else if (!isMultiTouch && !longPressTriggered) {
                                        if (sentLeftDown) {
                                            curSendPointer(0, lastVx, lastVy)
                                        } else {
                                            val tapDistFromPrev = hypot(
                                                lastScreenPos.x - lastDirectTapScreenPos.x,
                                                lastScreenPos.y - lastDirectTapScreenPos.y
                                            )
                                            val isQuickTapSnap = (nowMs - lastDirectTapMs) in 1L..420L &&
                                                tapDistFromPrev <= 32f * curDensity
                                            val tapX = if (isQuickTapSnap) lastDirectTapFbCoords.first else lastVx
                                            val tapY = if (isQuickTapSnap) lastDirectTapFbCoords.second else lastVy
                                            lastDirectTapMs = nowMs
                                            lastDirectTapScreenPos = lastScreenPos
                                            lastDirectTapFbCoords = tapX to tapY
                                            trackpadXState.value = tapX.toFloat()
                                            trackpadYState.value = tapY.toFloat()
                                            if (curHapticsEnabled) curTriggerHaptic()
                                            pointerCoroutineScope.launch {
                                                curSendPointer(0, tapX, tapY)
                                                delay(8L)
                                                curSendPointer(1, tapX, tapY)
                                                delay(30L)
                                                curSendPointer(0, tapX, tapY)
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
                        var holdLeftButton = (downTimeMs - lastSingleTapMsState.value) in 1L..270L
                        if (holdLeftButton) {
                            trackpadDraggingState.value = true
                            curSendPointer(1, trackpadXState.value.toInt(), trackpadYState.value.toInt())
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
                                    trackpadDraggingState.value = false
                                    curSendPointer(0, trackpadXState.value.toInt(), trackpadYState.value.toInt())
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
                                    pointerAcceleration.speedScale = curTouchCal.pointerSpeedScale
                                    pointerAcceleration.accelerationEnabled = curTouchCal.trackpadAcceleration
                                    pointerAcceleration.accelerationLevel = curTouchCal.trackpadAccelerationLevel
                                    val (liveFbW, liveFbH) = currentActiveFbDims().let {
                                        if (it.first > 0 && it.second > 0) it else initialFbWidth to initialFbHeight
                                    }
                                    val liveFbMaxX = (liveFbW - 1).coerceAtLeast(0).toFloat()
                                    val liveFbMaxY = (liveFbH - 1).coerceAtLeast(0).toFloat()
                                    val (stepX, stepY) = pointerAcceleration.updateTrackpadDelta(
                                        dxPx = delta.x,
                                        dyPx = delta.y,
                                        density = curDensity,
                                        fbWidth = liveFbW,
                                        fbHeight = liveFbH,
                                        dtMs = dtMs
                                    )
                                    if (stepX != 0f || stepY != 0f) {
                                        trackpadXState.value = (trackpadXState.value + stepX).coerceIn(0f, liveFbMaxX)
                                        trackpadYState.value = (trackpadYState.value + stepY).coerceIn(0f, liveFbMaxY)
                                        curSendPointer(
                                            if (holdLeftButton) 1 else 0,
                                            trackpadXState.value.toInt(),
                                            trackpadYState.value.toInt()
                                        )
                                    }
                                    primary.consume()
                                }
                            }

                            if (pressedChanges.isEmpty()) {
                                pointerAcceleration.clear()
                                val px = trackpadXState.value.toInt()
                                val py = trackpadYState.value.toInt()
                                if (holdLeftButton) {
                                    trackpadDraggingState.value = false
                                    curSendPointer(0, px, py)
                                    lastSingleTapMsState.value = 0L
                                } else if (isMultiTouch &&
                                    !isPinching &&
                                    totalTravelPx < 24f * curDensity &&
                                    (nowMs - downTimeMs) < 320L
                                ) {
                                    if (curHapticsEnabled) curTriggerHaptic()
                                    pointerCoroutineScope.launch {
                                        curSendPointer(4, px, py)
                                        delay(30L)
                                        curSendPointer(0, px, py)
                                    }
                                } else if (!isMultiTouch &&
                                    curTouchCal.trackpadTapToClick &&
                                    totalTravelPx < 10f * curDensity &&
                                    (nowMs - downTimeMs) < 260L
                                ) {
                                    lastSingleTapMsState.value = nowMs
                                    if (curHapticsEnabled) curTriggerHaptic()
                                    pointerCoroutineScope.launch {
                                        curSendPointer(1, px, py)
                                        delay(28L)
                                        curSendPointer(0, px, py)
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
                onOpenCalibrate = onOpenCalibrationDialog,
                onRelativeDelta = onSendRelativePointerDelta,
                onMouseButton = onSetVncPointerButton,
                onWheelStep = { wheelMask ->
                    onSendVncPointer(wheelMask, trackpadXState.value.toInt(), trackpadYState.value.toInt())
                    onSendVncPointer(0, trackpadXState.value.toInt(), trackpadYState.value.toInt())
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
        } else if (hasActiveFrame || isH264HardwareActive) {
            IsolatedVmDisplayCanvas(
                useNativeSurfaceRenderer = useNativeSurfaceRenderer,
                vncClient = vncClient,
                wineX11Frame = wineX11Frame,
                vncTargetFps = if (thermalThrottleStatus.isThrottled) thermalThrottleStatus.effectiveFps else vncTargetFps,
                thermalThrottleFpsCap = if (thermalThrottleStatus.isThrottled) thermalThrottleStatus.effectiveFps else null,
                renderScale = renderScale,
                scalingMode = scalingMode,
                cursorMode = cursorMode,
                trackpadX = trackpadXState.value,
                trackpadY = trackpadYState.value,
                trackpadDraggingButton = trackpadDraggingState.value,
                vncActiveButtonMask = vncActiveButtonMask,
                zoomScale = viewportZoomState.value,
                panX = viewportPanState.value.x,
                panY = viewportPanState.value.y,
                showPrecisionCrosshair = touchCalibration.showPrecisionCrosshair,
                displayShaderFilter = displayShaderFilter,
                arrSyncEnabled = arrSyncEnabled
            )
        } else {
            val isWineOverlayVm = activeVm?.let {
                com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(it) ||
                    it.engineType == com.ruralerides.snapvm.engine.VirtualizationEngineType.FEX_WINE_DXVK
            } == true

            if (isWineOverlayVm) {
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
                    Text(
                        text = "${activeVm?.name ?: "Wine"} • Wine WoW64 X11 :0",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Wine X11 :0 • Process: ${processState.name} • Driver: ${activeVm?.adrenoDriverMode?.ifBlank { "TURNIP_ADRENO" } ?: "TURNIP_ADRENO"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (processState == QemuProcessState.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                    )
                    val recentLogs = consoleLogs.takeLast(14)
                    if (recentLogs.isNotEmpty()) {
                        val diagScroll = rememberScrollState()
                        LaunchedEffect(recentLogs.size) { diagScroll.animateScrollTo(diagScroll.maxValue) }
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
                            recentLogs.forEach { log ->
                                Text(
                                    text = "[${log.stream}] ${log.text.take(220)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (log.stream in setOf("STDERR", "EGL_ERR")) MaterialTheme.colorScheme.error else Color(0xFFE2E8F0)
                                )
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenFullLogcat,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("open_full_logcat_button")
                    ) {
                        Text("Full Logcat", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                    }
                }
            } else {
                // Authentic PC BIOS / UEFI Power-On Self-Test (POST) Boot Screen
                var showPostLogs by remember { mutableStateOf(processState == QemuProcessState.ERROR) }
                LaunchedEffect(processState) {
                    if (processState == QemuProcessState.ERROR) showPostLogs = true
                }
                val isUefi = activeVm == null ||
                    com.ruralerides.snapvm.engine.SnapRealFirmwareEngine.isUefiMode(
                        activeVm.bootloaderMode,
                        activeVm.architecture
                    )
                val firmwareTitle = if (isUefi) {
                    "SnapUEFI v1.0 • Firmware Vendor: Bradley Callison"
                } else {
                    "SnapBIOS v1.0 • PC/AT ACPI Compatible Firmware"
                }
                val postStatusText = when (vncConnectionState) {
                    is VncConnectionState.Connecting -> "POST: Initializing PCIe & Display Framebuffer (127.0.0.1:$displayPort)..."
                    is VncConnectionState.Connected -> "VGA Sync (${vncConnectionState.width}x${vncConnectionState.height}) — Handing off to Bootloader..."
                    is VncConnectionState.Error -> vncConnectionState.message
                    is VncConnectionState.Disconnected -> "Power State: ${processState.name} • Standby"
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF04070D))
                        .padding(start = 16.dp, end = 16.dp, top = 56.dp, bottom = 14.dp)
                        .testTag("pc_bios_post_boot_screen"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // PC POST Branding Banner
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0A1220))
                            .border(1.dp, Color(0xFF1E3A5F), RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Memory,
                                contentDescription = "PC Firmware POST",
                                tint = if (processState == QemuProcessState.ERROR) MaterialTheme.colorScheme.error else Color(0xFF38BDF8),
                                modifier = Modifier.size(28.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeVm?.name ?: "SnapVM PC Workstation",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFF8FAFC),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = firmwareTitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFF38BDF8)
                                )
                            }
                        }
                        Text(
                            text = postStatusText,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (vncConnectionState is VncConnectionState.Error || processState == QemuProcessState.ERROR) {
                                MaterialTheme.colorScheme.error
                            } else {
                                Color(0xFFA7F3D0)
                            }
                        )
                        if (activeAccelStatus.isNotBlank()) {
                            val isHardwareEl2 = activeAccelStatus.contains("Hardware", ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (isHardwareEl2) Color(0x2800E676) else Color(0x2838BDF8))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                    .testTag("live_accel_status_badge"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (isHardwareEl2) Icons.Default.Bolt else Icons.Default.Speed,
                                    contentDescription = "Virtualization Accelerator",
                                    tint = if (isHardwareEl2) Color(0xFF00E676) else Color(0xFF38BDF8),
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = activeAccelStatus,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Hardware Configuration POST Summary Table
                    if (activeVm != null && !showPostLogs) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 640.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF070D17))
                                .border(1.dp, Color(0xFF17253B), RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            val hwRows = listOf(
                                "CPU" to "${activeVm.cpuModel.ifBlank { "AUTO_FAST" }} • ${activeVm.cpuCores} Cores (${activeVm.architecture})",
                                "MEMORY" to "${activeVm.ramLimitMb} MB System RAM • Boot: ${activeVm.bootloaderMode}",
                                "GRAPHICS" to "${activeVm.vgaCard} (${activeVm.gpuAccelMode}) • ${activeVm.displayResolution}",
                                "STORAGE" to "${activeVm.storageController} • ${activeVm.primaryImageName.ifBlank { "Boot Media / ISO" }}",
                                "NETWORK" to "${activeVm.nicModel} • User NAT (${activeVm.networkProfile})"
                            )
                            hwRows.forEach { (k, v) ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = k.padEnd(9, ' '),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF60A5FA)
                                    )
                                    Text(
                                        text = v,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color(0xFFE2E8F0),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    // Expandable live POST / QEMU console stream when toggled or on error
                    val recentLogs = consoleLogs.takeLast(16)
                    if (showPostLogs && recentLogs.isNotEmpty()) {
                        val diagScroll = rememberScrollState()
                        LaunchedEffect(recentLogs.size) {
                            diagScroll.animateScrollTo(diagScroll.maxValue)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 640.dp)
                                .weight(1f, fill = false)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF0A0F1A))
                                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                                .verticalScroll(diagScroll)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "POST / QEMU HARDWARE STREAM",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFF38BDF8),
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
                                    fontFamily = FontFamily.Monospace,
                                    color = liveLogColor
                                )
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f, fill = false))
                    }

                    // Live Firmware Boot Hotkey Strip + Reconnect / Diagnostics
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (hapticsEnabled) onTriggerKeyHaptic()
                                pointerCoroutineScope.launch {
                                    onSendVncKeyRaw(0xFFBF, true) // F2 down
                                    delay(90L)
                                    onSendVncKeyRaw(0xFFBF, false)
                                    delay(40L)
                                    onSendVncKeyRaw(0xFFFF, true) // Delete down
                                    delay(90L)
                                    onSendVncKeyRaw(0xFFFF, false)
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("pc_post_bios_setup_button")
                        ) {
                            Text(
                                text = "[F2/DEL] Setup",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                if (hapticsEnabled) onTriggerKeyHaptic()
                                pointerCoroutineScope.launch {
                                    onSendVncKeyRaw(0xFFC9, true) // F12 Boot Menu
                                    delay(90L)
                                    onSendVncKeyRaw(0xFFC9, false)
                                    delay(40L)
                                    onSendVncKeyRaw(0xFF1B, true) // ESC SeaBIOS Boot Menu
                                    delay(90L)
                                    onSendVncKeyRaw(0xFF1B, false)
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("pc_post_boot_menu_button")
                        ) {
                            Text(
                                text = "[F12] Boot Menu",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        OutlinedButton(
                            onClick = { showPostLogs = !showPostLogs },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("pc_post_toggle_logs_button")
                        ) {
                            Text(
                                text = if (showPostLogs) "Hide Stream" else "[ESC] POST Log",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        OutlinedButton(
                            onClick = { onConnectVnc(displayPort) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("reconnect_vnc_button")
                        ) {
                            Text("Reconnect VNC", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onOpenFullLogcat,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("open_full_logcat_button")
                        ) {
                            Text("Full Logcat", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.DisplayConsoleOverlayLayer(
    activeVm: VirtualMachineEntity?,
    processState: QemuProcessState,
    activePid: Int?,
    hasActiveFrame: Boolean,
    isImmersiveFullscreen: Boolean,
    hudExpanded: Boolean,
    onHudExpandedChange: (Boolean) -> Unit,
    perfHudFullContainer: Boolean,
    onPerfHudFullContainerChange: (Boolean) -> Unit,
    showPerfHud: Boolean,
    onShowPerfHudChange: (Boolean) -> Unit,
    vncCurrentFps: Int,
    vncTargetFps: Int,
    thermalThrottleStatus: ThermalThrottleStatus,
    batterySnapshot: com.ruralerides.snapvm.engine.HostBatterySnapshot,
    softKeyboardActive: Boolean,
    onToggleSoftKeyboard: () -> Unit,
    cursorMode: CursorInputMode,
    onToggleCursorMode: () -> Unit,
    scalingMode: ResolutionScalingMode,
    onCycleScalingMode: () -> Unit,
    shareServerRunning: Boolean,
    snapshotsCount: Int,
    customMacros: List<CustomKeyMacro>,
    audioMuted: Boolean,
    showGamepadOverlay: Boolean,
    onToggleGamepadOverlay: () -> Unit,
    showQuickComboBar: Boolean,
    kioskModeLocked: Boolean,
    webcamState: com.ruralerides.snapvm.engine.WebcamBridgeState,
    onSwitchWebcamCamera: () -> Unit,
    onToggleWebcam: () -> Unit,
    combinedRuntimeErrors: List<ConsoleLogLine>,
    showLiveErrorWindow: Boolean,
    onShowLiveErrorWindowChange: (Boolean) -> Unit,
    onDismissErrorCountChange: (Int) -> Unit,
    showAdbBridgeDialog: Boolean,
    onShowAdbBridgeDialogChange: (Boolean) -> Unit,
    crashDiagnosis: com.ruralerides.snapvm.engine.QemuCrashDiagnosis?,
    serialHasPrompt: Boolean,
    stickyCtrl: Boolean,
    stickyAlt: Boolean,
    stickyShift: Boolean,
    stickySuper: Boolean,
    imeFocusRequester: FocusRequester,
    hapticsEnabled: Boolean,
    onTriggerKeyHaptic: () -> Unit,
    onTriggerGamepadHaptic: () -> Unit,
    gamepadConfig: com.ruralerides.snapvm.engine.GamepadOverlayConfig,
    onSaveGamepadConfig: (com.ruralerides.snapvm.engine.GamepadOverlayConfig) -> Unit,
    onToggleFullscreen: (Boolean) -> Unit,
    onHotSwapIsoClick: () -> Unit,
    onMountVirtioDriversClick: () -> Unit,
    onMountCustomDriverIsoClick: () -> Unit = {},
    onEjectCustomDriverIsoClick: () -> Unit = {},
    snapDriversIsoReady: Boolean = false,
    onMountSnapDriversIsoClick: () -> Unit = {},
    onMountDiskClick: () -> Unit,
    onEjectIsoClick: () -> Unit,
    onRefreshShareServer: () -> Unit,
    onOpenShareDrawer: () -> Unit,
    onOpenSnapshots: () -> Unit,
    onSendBootAnyKey: () -> Unit,
    onSendEnterUefiSetup: () -> Unit,
    onSendBootMenu: () -> Unit,
    onQmpResume: () -> Unit,
    onQmpPause: () -> Unit,
    onQmpReset: () -> Unit,
    onQmpAcpiPowerdown: () -> Unit,
    onWarmBootSaveExit: () -> Unit,
    onMoveToBackground: () -> Unit,
    onBypassWin11Oobe: () -> Unit,
    onTypeClipboardViaQmp: () -> Unit,
    onSendMacro: (QmpClient.MacroCombo) -> Unit,
    onSendCustomMacro: (CustomKeyMacro) -> Unit,
    onSendVncKeyWithModifiers: (Int, Boolean, Boolean, Boolean, Boolean) -> Unit,
    onSendVncKeyRaw: (Int, Boolean) -> Unit,
    onSendVncText: (String) -> Unit,
    onSendCtrlAltDel: () -> Unit,
    onOpenAddMacroDialog: () -> Unit,
    onOpenControlCenter: () -> Unit,
    onCycleTargetFps: () -> Unit,
    onToggleAudioMute: () -> Unit,
    onRefreshLiveInspector: () -> Unit,
    onOpenInspector: () -> Unit,
    onEnterPipMode: () -> Unit,
    onSwitchToConsole: (Int) -> Unit,
    onOpenKioskUnlockDialog: () -> Unit,
    onOpenSnappyClick: () -> Unit = {},
    onOpenLanDropClick: () -> Unit = {},
    onAutoFixAndRelaunch: () -> Unit,
    onClearVmErrors: () -> Unit,
    onCopyLogs: () -> Unit
) {
    val overlayScope = rememberCoroutineScope()
    var showHudMacrosMenu by remember { mutableStateOf(false) }
    var showHudMediaMenu by remember { mutableStateOf(false) }
    var showHudPowerMenu by remember { mutableStateOf(false) }
    var showHudToolsMenu by remember { mutableStateOf(false) }
    var showGovernorHud by remember { mutableStateOf(false) }
    var edgeSliderOffsetY by remember { mutableFloatStateOf(0f) }
    var liveImeFieldValue by remember { mutableStateOf(TextFieldValue(" ", TextRange(1))) }

    if (isImmersiveFullscreen) {
        val statusDotColor = when {
            hasActiveFrame -> Color(0xFF00E676)
            processState == QemuProcessState.ERROR -> Color(0xFFFF5252)
            else -> Color(0xFFFFAB00)
        }
        val hudListState = rememberLazyListState()

        if (!hudExpanded) {
            var dragAccumX by remember { mutableFloatStateOf(0f) }
            Row(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .offset { androidx.compose.ui.unit.IntOffset(0, edgeSliderOffsetY.toInt()) }
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp))
                    .background(Color(0xA60B101B))
                    .border(
                        width = 0.75.dp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.42f),
                        shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp)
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
                                    onHudExpandedChange(true)
                                } else {
                                    edgeSliderOffsetY = (edgeSliderOffsetY + dragAmount.y).coerceIn(-220f, 220f)
                                }
                            }
                        )
                    }
                    .clickable { onHudExpandedChange(true) }
                    .padding(start = 8.dp, end = 5.dp, top = 8.dp, bottom = 8.dp)
                    .testTag("fullscreen_hud_expand_button"),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.ChevronLeft,
                    contentDescription = "Slide Open Controls",
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                    modifier = Modifier.size(16.dp)
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(statusDotColor)
                    )
                    Text(
                        text = "$vncCurrentFps",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (thermalThrottleStatus.isThrottled) Color(0xFFFFC107) else Color.White.copy(alpha = 0.92f),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Box(
                    modifier = Modifier
                        .width(2.5.dp)
                        .height(22.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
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
                        .size(48.dp)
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
                    onClick = { overlayScope.launch { hudListState.animateScrollBy(-240f) } },
                    modifier = Modifier.size(48.dp)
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
                            onToggleSoftKeyboard()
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
                                    text = {
                                        Text(
                                            if (activeVm?.customDriverIsoName.isNullOrBlank()) {
                                                "Custom Driver ISO (cdrom1)"
                                            } else {
                                                "Swap Driver ISO (cdrom1)"
                                            }
                                        )
                                    },
                                    onClick = { showHudMediaMenu = false; onMountCustomDriverIsoClick() }
                                )
                                DropdownMenuItem(
                                    modifier = Modifier.testTag("hud_mount_snapdrivers_iso_item"),
                                    text = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text("SnapDrivers ISO")
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = if (snapDriversIsoReady) {
                                                    MaterialTheme.colorScheme.primaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.errorContainer
                                                }
                                            ) {
                                                Text(
                                                    text = if (snapDriversIsoReady) "Ready" else "Missing",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (snapDriversIsoReady) {
                                                        MaterialTheme.colorScheme.onPrimaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.onErrorContainer
                                                    },
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    },
                                    onClick = { showHudMediaMenu = false; onMountSnapDriversIsoClick() }
                                )
                                if (!activeVm?.customDriverIsoName.isNullOrBlank()) {
                                    DropdownMenuItem(
                                        text = { Text("Eject Driver ISO (cdrom1)") },
                                        onClick = { showHudMediaMenu = false; onEjectCustomDriverIsoClick() }
                                    )
                                }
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
                                    onClick = { showHudMediaMenu = false; onRefreshShareServer(); onOpenShareDrawer() }
                                )
                                DropdownMenuItem(
                                    text = { Text("Snapshots ($snapshotsCount)") },
                                    onClick = { showHudMediaMenu = false; onOpenSnapshots() }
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
                                    text = { Text("Ctrl+Shift+Esc (Task Manager)", fontWeight = FontWeight.Medium) },
                                    onClick = {
                                        showHudMacrosMenu = false
                                        onSendVncKeyWithModifiers(0xFF1B, true, false, true, false)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Ctrl+Alt+F1 (Linux TTY1)", fontWeight = FontWeight.Medium) },
                                    onClick = {
                                        showHudMacrosMenu = false
                                        onSendVncKeyWithModifiers(0xFFBE, true, true, false, false)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Ctrl+Alt+F2 (Linux TTY2)", fontWeight = FontWeight.Medium) },
                                    onClick = {
                                        showHudMacrosMenu = false
                                        onSendVncKeyWithModifiers(0xFFBF, true, true, false, false)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("+ Add Custom Macro", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) },
                                    onClick = {
                                        showHudMacrosMenu = false
                                        onOpenAddMacroDialog()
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
                                    text = { Text("Ask Snappy AI") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            tint = Color(0xFF2DD4BF)
                                        )
                                    },
                                    onClick = {
                                        showHudToolsMenu = false
                                        onHudExpandedChange(false)
                                        onOpenSnappyClick()
                                    },
                                    modifier = Modifier.testTag("hud_snappy_ai_button")
                                )
                                DropdownMenuItem(
                                    text = { Text("LAN & QR Share") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Share,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showHudToolsMenu = false
                                        onHudExpandedChange(false)
                                        onOpenLanDropClick()
                                    },
                                    modifier = Modifier.testTag("hud_lan_qr_button")
                                )
                                DropdownMenuItem(
                                    text = { Text(if (showPerfHud) "Hide Perf HUD" else "Show Perf HUD") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Speed,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showHudToolsMenu = false
                                        onShowPerfHudChange(!showPerfHud)
                                    },
                                    modifier = Modifier.testTag("hud_perf_hud_toggle_button")
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("All VM Controls...") },
                                    onClick = { showHudToolsMenu = false; onOpenControlCenter() }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (perfHudFullContainer) "Close Perf Overlay" else "Perf Overlay") },
                                    onClick = {
                                        showHudToolsMenu = false
                                        onShowPerfHudChange(true)
                                        onPerfHudFullContainerChange(!perfHudFullContainer)
                                        onHudExpandedChange(false)
                                    },
                                    modifier = Modifier.testTag("hud_perf_tab_button")
                                )
                                DropdownMenuItem(
                                    text = { Text(if (showGovernorHud) "Hide SnapGovernor HUD" else "SnapGovernor HUD") },
                                    onClick = {
                                        showHudToolsMenu = false
                                        showGovernorHud = !showGovernorHud
                                    },
                                    modifier = Modifier.testTag("hud_governor_hud_button")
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
                                    onClick = { showHudToolsMenu = false; onToggleGamepadOverlay() }
                                )
                                DropdownMenuItem(
                                    text = { Text("Live Inspector") },
                                    onClick = {
                                        showHudToolsMenu = false
                                        onRefreshLiveInspector()
                                        onOpenInspector()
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
                                        onSwitchToConsole(0)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Full Logcat") },
                                    onClick = {
                                        showHudToolsMenu = false
                                        onToggleFullscreen(false)
                                        onSwitchToConsole(1)
                                    }
                                )
                            }
                        }
                    }
                    if (combinedRuntimeErrors.isNotEmpty()) {
                        item {
                            ProKeyButton("Errors (${combinedRuntimeErrors.size})") {
                                val next = !showLiveErrorWindow
                                onShowLiveErrorWindowChange(next)
                                if (!next) onDismissErrorCountChange(combinedRuntimeErrors.size)
                            }
                        }
                    }
                }
                IconButton(
                    onClick = { overlayScope.launch { hudListState.animateScrollBy(240f) } },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = "Slide HUD right",
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = { onHudExpandedChange(false) },
                    modifier = Modifier
                        .size(48.dp)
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
                    .clickable { onSwitchToConsole(0) }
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

    BasicTextField(
        value = liveImeFieldValue,
        onValueChange = { updated ->
            val prevText = liveImeFieldValue.text
            val newText = updated.text
            val insertedRaw = computeImeInsertedText(prevText, newText)
            if (insertedRaw.isNotEmpty()) {
                val normalized = normalizeGuestKeyboardPasteText(insertedRaw)
                if (stickyCtrl || stickyAlt || stickySuper) {
                    normalized.forEach { ch ->
                        if (ch == '\n') {
                            onSendVncKeyWithModifiers(0xFF0D, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                        } else {
                            val sym = KeySymMap.unicodeToKeysym(ch.code)
                            onSendVncKeyWithModifiers(sym, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                        }
                    }
                } else {
                    // Send contiguous plain-text runs in a single ordered batch so Samsung Keyboard
                    // clipboard pastes don't drop characters or spam single-char VNC packets.
                    val lines = normalized.split('\n')
                    lines.forEachIndexed { idx, segment ->
                        if (segment.isNotEmpty()) {
                            onSendVncText(segment)
                        }
                        if (idx < lines.lastIndex) {
                            onSendVncKeyWithModifiers(0xFF0D, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                        }
                    }
                }
            } else if (newText.length < prevText.length) {
                repeat(prevText.length - newText.length) {
                    onSendVncKeyWithModifiers(0xFF08, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                }
            }
            liveImeFieldValue = TextFieldValue(" ", TextRange(1))
        },
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Text,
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
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val code = keyEvent.nativeKeyEvent.keyCode
                val keysym = when (code) {
                    KeyEvent.KEYCODE_DEL,
                    KeyEvent.KEYCODE_FORWARD_DEL,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER,
                    KeyEvent.KEYCODE_TAB,
                    KeyEvent.KEYCODE_ESCAPE,
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_DPAD_DOWN -> KeySymMap.fixedKeysym(code)
                    else -> 0
                }
                if (keysym != 0) {
                    onSendVncKeyWithModifiers(keysym, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                    true
                } else {
                    false
                }
            }
            .testTag("vm_live_soft_keyboard_proxy")
    )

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
            onExpandedChange = onPerfHudFullContainerChange,
            onHideHud = {
                onPerfHudFullContainerChange(false)
                onShowPerfHudChange(false)
            },
            modifier = if (perfHudFullContainer) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .align(Alignment.TopCenter)
                    .then(if (isImmersiveFullscreen && hudExpanded) Modifier.padding(top = 56.dp) else Modifier)
            }
        )
        if (!perfHudFullContainer) {
            com.ruralerides.snapvm.ui.components.QgePerfHudPill(
                telemetryFlow = com.ruralerides.snapvm.engine.QemuProcessManager.activeQgePerfTelemetry,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (isImmersiveFullscreen && hudExpanded) 86.dp else 30.dp)
            )
        }
    }

    if (showGovernorHud) {
        val gpuLabel = activeVm?.vgaCard?.ifBlank { "virtio-gpu-pci" } ?: "virtio-gpu-pci"
        val transportLabel = if (activeVm?.useUnixSocketVnc == true) "Unix VNC" else "TCP VNC"
        val cpuMaskLabel = "${activeVm?.cpuCores ?: 2} vCPU (${activeVm?.architecture ?: "aarch64"})"
        com.ruralerides.snapvm.ui.components.LiveProTelemetryHud(
            engineLabel = "QEMU ${activeVm?.architecture ?: "aarch64"}",
            gpuBackendLabel = gpuLabel,
            syncModeLabel = activeVm?.performancePreset?.ifBlank { "MTTCG" } ?: "MTTCG",
            displayTransportLabel = transportLabel,
            fps = vncCurrentFps,
            cpuMaskOverride = cpuMaskLabel,
            onDismiss = { showGovernorHud = false },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = if (isImmersiveFullscreen && hudExpanded) 58.dp else 10.dp, end = 10.dp)
        )
    }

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

    if (kioskModeLocked) {
        androidx.compose.material3.Surface(
            shape = RoundedCornerShape(99.dp),
            color = Color(0xCC991B1B),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 10.dp, bottom = 10.dp)
                .clickable { onOpenKioskUnlockDialog() }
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

    if (showLiveErrorWindow) {
        com.ruralerides.snapvm.ui.components.VmFloatingErrorWindow(
            vmName = activeVm?.name ?: "Virtual Machine",
            errors = combinedRuntimeErrors,
            crashDiagnosis = crashDiagnosis,
            onAutoFixAndRelaunch = if (crashDiagnosis != null) {
                {
                    onShowLiveErrorWindowChange(false)
                    onAutoFixAndRelaunch()
                }
            } else null,
            onClearErrors = {
                onClearVmErrors()
                onDismissErrorCountChange(0)
            },
            onOpenFullLog = {
                onToggleFullscreen(false)
                onSwitchToConsole(1)
                onShowLiveErrorWindowChange(false)
            },
            onCopyReport = onCopyLogs,
            onDismiss = {
                onDismissErrorCountChange(combinedRuntimeErrors.size)
                onShowLiveErrorWindowChange(false)
            },
            onOpenAdbBridge = { onShowAdbBridgeDialogChange(true) },
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 10.dp, top = if (isImmersiveFullscreen) 56.dp else 10.dp, end = 10.dp)
        )
    }

    if (showAdbBridgeDialog) {
        com.ruralerides.snapvm.ui.components.AdbBridgeDialog(
            onDismiss = { onShowAdbBridgeDialogChange(false) },
            onRelaunchVm = if (crashDiagnosis != null) {
                {
                    onShowAdbBridgeDialogChange(false)
                    onAutoFixAndRelaunch()
                }
            } else null
        )
    }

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

@Composable
private fun DisplayConsoleProKeyboardToolbar(
    isImmersiveFullscreen: Boolean,
    cursorMode: CursorInputMode,
    trackpadX: Float,
    trackpadY: Float,
    stickyCtrl: Boolean,
    onToggleCtrl: () -> Unit,
    stickyAlt: Boolean,
    onToggleAlt: () -> Unit,
    stickyShift: Boolean,
    onToggleShift: () -> Unit,
    stickySuper: Boolean,
    onToggleSuper: () -> Unit,
    customMacros: List<CustomKeyMacro>,
    onDeleteCustomMacro: (String) -> Unit,
    onSendCustomMacro: (CustomKeyMacro) -> Unit,
    onSendMacro: (QmpClient.MacroCombo) -> Unit,
    onTypeClipboardViaQmp: () -> Unit,
    onOpenAddMacroDialog: () -> Unit,
    onSendVncKeyWithModifiers: (Int, Boolean, Boolean, Boolean, Boolean) -> Unit,
    onSendVncPointer: (Int, Int, Int) -> Unit,
    onSendCtrlAltDel: () -> Unit,
    onHideToolbar: () -> Unit = {}
) {
    val proKeyListState = rememberLazyListState()
    val fnKeyListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val tokens = LocalSnapVmThemeTokens.current
    var showFunctionKeysRow by remember { mutableStateOf(false) }
    var showQuickMacrosMenu by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(if (isImmersiveFullscreen) 0.dp else tokens.cardTopCornerRadius))
            .background(tokens.surfaceColor.copy(alpha = if (isImmersiveFullscreen) 0.92f else 0.98f))
            .border(
                0.75.dp,
                tokens.borderColor.copy(alpha = 0.45f),
                RoundedCornerShape(if (isImmersiveFullscreen) 0.dp else tokens.cardTopCornerRadius)
            )
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .testTag("pro_virtual_keyboard_toolbar"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = { scope.launch { proKeyListState.animateScrollBy(-220f) } },
                modifier = Modifier.size(48.dp)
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
                                                modifier = Modifier.size(48.dp)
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
                                text = { Text("Ctrl+Shift+Esc (Task Manager)") },
                                onClick = {
                                    showQuickMacrosMenu = false
                                    onSendVncKeyWithModifiers(0xFF1B, true, false, true, false)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Ctrl+Alt+F1 (TTY1) / Ctrl+Alt+F2 (TTY2)") },
                                onClick = {
                                    showQuickMacrosMenu = false
                                    onSendVncKeyWithModifiers(0xFFBE, true, true, false, false)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("SysRq Sync + Reboot (REISUB)") },
                                onClick = {
                                    showQuickMacrosMenu = false
                                    scope.launch {
                                        listOf(0x0072, 0x0065, 0x0069, 0x0073, 0x0075, 0x0062).forEach { sym ->
                                            onSendVncKeyWithModifiers(sym, false, true, false, false)
                                            delay(110L)
                                        }
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("+ New Custom Macro", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) },
                                onClick = {
                                    showQuickMacrosMenu = false
                                    onOpenAddMacroDialog()
                                }
                            )
                        }
                    }
                }
                item { ProKeyButton("Space", testTag = "pro_key_space") { onSendVncKeyWithModifiers(0x0020, stickyCtrl, stickyAlt, stickyShift, stickySuper) } }
                item { ProKeyButton("Enter", testTag = "pro_key_enter") { onSendVncKeyWithModifiers(0xFF0D, stickyCtrl, stickyAlt, stickyShift, stickySuper) } }
                item { ProKeyButton("Esc", testTag = "pro_key_esc") { onSendVncKeyWithModifiers(0xFF1B, stickyCtrl, stickyAlt, stickyShift, stickySuper) } }
                item { ProKeyButton("Tab") { onSendVncKeyWithModifiers(0xFF09, stickyCtrl, stickyAlt, stickyShift, stickySuper) } }
                item { StickyModifierChip("Ctrl", stickyCtrl, onToggleCtrl) }
                item { StickyModifierChip("Alt", stickyAlt, onToggleAlt) }
                item { StickyModifierChip("Shift", stickyShift, onToggleShift) }
                item { StickyModifierChip("Win", stickySuper, onToggleSuper) }
                item { ProKeyButton("Bksp") { onSendVncKeyWithModifiers(0xFF08, stickyCtrl, stickyAlt, stickyShift, stickySuper) } }
                item { ProKeyButton("←") { onSendVncKeyWithModifiers(0xFF51, stickyCtrl, stickyAlt, stickyShift, stickySuper) } }
                item { ProKeyButton("↑") { onSendVncKeyWithModifiers(0xFF52, stickyCtrl, stickyAlt, stickyShift, stickySuper) } }
                item { ProKeyButton("↓") { onSendVncKeyWithModifiers(0xFF54, stickyCtrl, stickyAlt, stickyShift, stickySuper) } }
                item { ProKeyButton("→") { onSendVncKeyWithModifiers(0xFF53, stickyCtrl, stickyAlt, stickyShift, stickySuper) } }
                item { StickyModifierChip("F1-F12", showFunctionKeysRow) { showFunctionKeysRow = !showFunctionKeysRow } }
                item { ProKeyButton("Ctrl+Alt+Del") { onSendCtrlAltDel() } }
            }
            IconButton(
                onClick = { scope.launch { proKeyListState.animateScrollBy(220f) } },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(Icons.Default.ChevronRight, contentDescription = "Slide keyboard bar right", tint = tokens.primaryAccent, modifier = Modifier.size(16.dp))
            }
            IconButton(
                onClick = onHideToolbar,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(48.dp)
                    .testTag("hide_pro_keyboard_toolbar_button")
            ) {
                Icon(
                    imageVector = Icons.Default.KeyboardHide,
                    contentDescription = "Hide keyboard and special keys bar",
                    tint = tokens.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        AnimatedVisibility(visible = showFunctionKeysRow) {
            LazyRow(
                state = fnKeyListState,
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items((1..12).toList(), key = { it }) { fn ->
                    val keysym = 0xFFBE + (fn - 1)
                    ProKeyButton("F$fn") {
                        onSendVncKeyWithModifiers(keysym, stickyCtrl, stickyAlt, stickyShift, stickySuper)
                    }
                }
            }
        }

        if (cursorMode == CursorInputMode.TRACKPAD_RELATIVE) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ProKeyButton("L-Click") {
                    onSendVncPointer(1, trackpadX.toInt(), trackpadY.toInt())
                    onSendVncPointer(0, trackpadX.toInt(), trackpadY.toInt())
                }
                ProKeyButton("R-Click") {
                    onSendVncPointer(4, trackpadX.toInt(), trackpadY.toInt())
                    onSendVncPointer(0, trackpadX.toInt(), trackpadY.toInt())
                }
            }
        }
    }
}

@Composable
private fun DisplayConsoleSerialAndLogPane(
    consoleSubTab: Int,
    onSelectSubTab: (Int) -> Unit,
    isImmersiveFullscreen: Boolean,
    onBackToDisplay: () -> Unit,
    onShareLogs: () -> Unit,
    serialConsoleText: String,
    onSendSerialText: (String) -> Unit,
    activeCommandLine: String,
    consoleLogs: List<ConsoleLogLine>,
    onRunCustomHmpCommand: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val logListState = rememberLazyListState()
    var serialCommandText by remember { mutableStateOf("") }
    var hmpCommandText by remember { mutableStateOf("") }
    var selectedTraceCategory by remember { mutableStateOf(TraceCategory.ALL) }
    var hideConsoleNoise by remember { mutableStateOf(true) }
    val filteredConsoleLogs = remember(consoleLogs, selectedTraceCategory, hideConsoleNoise) {
        ConsoleTraceFilter.filterLogs(
            logs = consoleLogs,
            category = selectedTraceCategory,
            hideNoise = hideConsoleNoise
        )
    }
    val vmHealthReport = remember(consoleLogs) {
        ConsoleTraceFilter.computeVmHealthReport(
            logs = consoleLogs,
            hasActiveQmp = consoleLogs.any { it.stream == "QMP" }
        )
    }

    LaunchedEffect(filteredConsoleLogs.size) {
        if (filteredConsoleLogs.isNotEmpty()) {
            val last = filteredConsoleLogs.lastIndex
            val lastVisible = logListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (last - lastVisible > 10) {
                logListState.scrollToItem(last)
            } else {
                kotlinx.coroutines.delay(60)
                logListState.animateScrollToItem(last)
            }
        }
    }

    Column(
        modifier = modifier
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
                ) { onSelectSubTab(0) }
                ProKeyButton(
                    label = if (consoleSubTab == 1) "[Logcat / HMP]" else "Logcat / HMP",
                    testTag = "subtab_qemu_logcat"
                ) { onSelectSubTab(1) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (isImmersiveFullscreen) {
                    OutlinedButton(
                        onClick = onBackToDisplay,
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
                ProKeyButton("dmesg | tail") { onSendSerialText("dmesg | tail -n 25\r") }
                ProKeyButton("free -m") { onSendSerialText("free -m\r") }
                ProKeyButton("lscpu") { onSendSerialText("lscpu\r") }
                ProKeyButton("ip a") { onSendSerialText("ip a\r") }
                ProKeyButton("uname -a") { onSendSerialText("uname -a\r") }
                ProKeyButton("df -h") { onSendSerialText("df -h\r") }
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

            val healthAccent = when (vmHealthReport.severity) {
                HealthSeverity.HEALTHY -> Color(0xFF34D399)
                HealthSeverity.WARNING -> Color(0xFFFBBF24)
                HealthSeverity.ISSUE -> MaterialTheme.colorScheme.error
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = healthAccent.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, healthAccent.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vm_health_check_card")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "${vmHealthReport.title} • ${vmHealthReport.summary}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = healthAccent
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        vmHealthReport.checks.forEach { chk ->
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
                    TraceCategory.QMP_WATCHDOG,
                    TraceCategory.VULKAN_GPU,
                    TraceCategory.AUDIO_DISK
                ).forEach { cat ->
                    FilterChip(
                        selected = selectedTraceCategory == cat,
                        onClick = { selectedTraceCategory = cat },
                        label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("vm_trace_filter_${cat.name.lowercase(java.util.Locale.ROOT)}")
                    )
                }
                FilterChip(
                    selected = hideConsoleNoise,
                    onClick = { hideConsoleNoise = !hideConsoleNoise },
                    label = {
                        Text(
                            text = if (hideConsoleNoise) "Hide Noise" else "All Noise",
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    modifier = Modifier.testTag("vm_logs_hide_noise_chip")
                )
            }

            LazyColumn(
                state = logListState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("qemu_logcat_list"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                itemsIndexed(filteredConsoleLogs, key = { index, line -> "${index}_${line.timestamp}_${line.stream}" }) { _, line ->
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

@Composable
private fun DisplayConsoleDialogsHost(
    activeVm: VirtualMachineEntity?,
    processState: QemuProcessState,
    activeAccelStatus: String,
    snapshots: List<VmSnapshotEntity>,
    onSaveSnapshot: (String) -> Unit,
    onLoadSnapshot: (VmSnapshotEntity) -> Unit,
    onDeleteSnapshot: (VmSnapshotEntity) -> Unit,
    liveInspector: QmpLiveInspectorSnapshot?,
    onRefreshLiveInspector: () -> Unit,
    onHotSwapIsoClick: () -> Unit = {},
    onEjectIsoClick: () -> Unit = {},
    onMountDiskClick: () -> Unit = {},
    onSetGuestNicLink: (Boolean) -> Unit,
    onInjectGuestNmi: () -> Unit,
    onPingGuestAgent: () -> Unit,
    onSyncGuestClock: () -> Unit,
    onExportCrashDump: () -> Unit,
    secondaryVmName: String?,
    secondaryProcessState: QemuProcessState,
    onStopSlot2: () -> Unit,
    lanRemoteState: com.ruralerides.snapvm.engine.LanRemoteSessionState,
    onToggleLanStream: (Boolean) -> Unit,
    audioStreaming: Boolean,
    audioMuted: Boolean,
    audioVolume: Float,
    audioLatencyMode: com.ruralerides.snapvm.engine.AudioLatencyMode,
    pttMicActive: Boolean,
    onToggleAudioMute: () -> Unit,
    onAudioVolumeChange: (Float) -> Unit,
    onAudioLatencyModeChange: (com.ruralerides.snapvm.engine.AudioLatencyMode) -> Unit,
    onPttMicChange: (Boolean) -> Unit,
    onRequestMicPermission: () -> Unit,
    lastOcrResult: com.ruralerides.snapvm.engine.GuestSnapAndTextResult?,
    onDismissOcr: () -> Unit,
    lastBenchmarkCard: com.ruralerides.snapvm.engine.BenchmarkFlexCardResult?,
    onDismissBenchmarkCard: () -> Unit,
    displayShaderFilter: com.ruralerides.snapvm.engine.DisplayShaderFilter,
    onSelectDisplayShaderFilter: (com.ruralerides.snapvm.engine.DisplayShaderFilter) -> Unit,
    onUnlockKiosk: (String) -> Boolean,
    shareServerRunning: Boolean,
    shareServerRootLabel: String,
    shareServerGuestUrl: String,
    shareServerWebDavPath: String,
    shareServerFiles: List<SharedFolderFileItem>,
    onStartShareServer: () -> Unit,
    onStopShareServer: () -> Unit,
    onUploadShareClick: () -> Unit,
    onDeleteShareServerFile: (String) -> Unit,
    micCapturing: Boolean,
    micLevel: Float,
    onSetMicPassthrough: (Boolean) -> Unit,
    usbDevices: List<UsbOtgDeviceInfo>,
    onRefreshUsbDevices: () -> Unit,
    onRequestUsbPermission: (Int) -> Unit,
    onAddCustomMacro: (String, String) -> Unit,
    vncConnectionState: VncConnectionState,
    touchCalibration: TouchCalibrationConfig,
    cursorMode: CursorInputMode,
    onToggleCursorMode: () -> Unit,
    onUpdateTouchCalibration: ((TouchCalibrationConfig) -> TouchCalibrationConfig) -> Unit,
    onResetTouchCalibration: () -> Unit,
    trackpadX: Float,
    trackpadY: Float,
    onTrackpadPosChanged: (Float, Float) -> Unit,
    pointerAcceleration: PointerAcceleration,
    densityPx: Float,
    onSendVncPointer: (Int, Int, Int) -> Unit,
    consoleLogs: List<ConsoleLogLine>,
    vncCurrentFps: Int,
    captureViewerBitmap: () -> Bitmap?,
    onUpdateVmEntity: (suspend (VirtualMachineEntity) -> Unit)?,
    onVmAiAction: (suspend (com.ruralerides.snapvm.engine.SnappyAiOrchestrator.SnappyActionId, VirtualMachineEntity?) -> Pair<Boolean, String>)?,
    showSnapshotsDialog: Boolean,
    onShowSnapshotsDialogChange: (Boolean) -> Unit,
    showInspectorDialog: Boolean,
    onShowInspectorDialogChange: (Boolean) -> Unit,
    onOpenAdbBridge: () -> Unit,
    showLanQrDialog: Boolean,
    onShowLanQrDialogChange: (Boolean) -> Unit,
    showAudioMixerDialog: Boolean,
    onShowAudioMixerDialogChange: (Boolean) -> Unit,
    showShaderPickerDialog: Boolean,
    onShowShaderPickerDialogChange: (Boolean) -> Unit,
    showKioskUnlockDialog: Boolean,
    onShowKioskUnlockDialogChange: (Boolean) -> Unit,
    showShareDrawerDialog: Boolean,
    onShowShareDrawerDialogChange: (Boolean) -> Unit,
    showUsbMicDialog: Boolean,
    onShowUsbMicDialogChange: (Boolean) -> Unit,
    showAddMacroDialog: Boolean,
    onShowAddMacroDialogChange: (Boolean) -> Unit,
    showCalibrationDialog: Boolean,
    onShowCalibrationDialogChange: (Boolean) -> Unit,
    showSnappyDialog: Boolean,
    onShowSnappyDialogChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val pointerCoroutineScope = rememberCoroutineScope()
    var newSnapshotTag by remember { mutableStateOf("") }
    var kioskPinInput by remember { mutableStateOf("") }
    var kioskPinError by remember { mutableStateOf(false) }
    var newMacroLabel by remember { mutableStateOf("") }
    var newMacroCombo by remember { mutableStateOf("ctrl+shift+esc") }

    LaunchedEffect(showKioskUnlockDialog) {
        if (showKioskUnlockDialog) {
            kioskPinInput = ""
            kioskPinError = false
        }
    }

    if (showSnapshotsDialog) {
        val vmSnapshots = snapshots.filter { it.vmId == activeVm?.id }
        AlertDialog(
            onDismissRequest = { onShowSnapshotsDialogChange(false) },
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
                            onShowSnapshotsDialogChange(false)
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
                                            onShowSnapshotsDialogChange(false)
                                        },
                                        modifier = Modifier.testTag("restore_snap_${snap.tag}")
                                    ) {
                                        Text("Load", style = MaterialTheme.typography.labelSmall)
                                    }
                                    IconButton(
                                        onClick = { onDeleteSnapshot(snap) },
                                        modifier = Modifier.size(48.dp).testTag("delete_snap_${snap.tag}")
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
                Button(onClick = { onShowSnapshotsDialogChange(false) }) {
                    Text("Close")
                }
            }
        )
    }

    if (showInspectorDialog) {
        com.ruralerides.snapvm.ui.components.QmpHotplugAndSnapshotDiffSheet(
            vm = activeVm,
            inspector = liveInspector,
            snapshots = snapshots,
            onDismiss = { onShowInspectorDialogChange(false) },
            onRefreshInspector = onRefreshLiveInspector,
            onSwapCdromIso = onHotSwapIsoClick,
            onEjectCdrom = onEjectIsoClick,
            onPlugUsbImage = onMountDiskClick,
            onUnplugUsb = {
                (context.applicationContext as? android.app.Application)?.let { app ->
                    com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getProcessManager(app)
                        .hotUnplugUsbDriveViaQmp { onRefreshLiveInspector() }
                }
            },
            onToggleNicLink = onSetGuestNicLink,
            onApplyBalloonMb = { mb ->
                (context.applicationContext as? android.app.Application)?.let { app ->
                    com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getProcessManager(app)
                        .setBalloonMemoryViaQmp(mb) { onRefreshLiveInspector() }
                }
            },
            onSaveSnapshot = onSaveSnapshot,
            onLoadSnapshot = onLoadSnapshot,
            onDeleteSnapshot = onDeleteSnapshot
        )
    }

    if (showLanQrDialog) {
        com.ruralerides.snapvm.ui.components.LanQrRemoteDialog(
            state = lanRemoteState,
            onToggleLanStream = onToggleLanStream,
            onDismiss = { onShowLanQrDialogChange(false) }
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
                    if (granted) onPttMicChange(true) else onRequestMicPermission()
                } else {
                    onPttMicChange(false)
                }
            },
            onDismiss = { onShowAudioMixerDialogChange(false) }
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
            onDismissRequest = { onShowShaderPickerDialogChange(false) },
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
                                onShowShaderPickerDialogChange(false)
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
                Button(onClick = { onShowShaderPickerDialogChange(false) }) { Text("Done") }
            }
        )
    }

    if (showKioskUnlockDialog) {
        AlertDialog(
            onDismissRequest = { onShowKioskUnlockDialogChange(false) },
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
                            onShowKioskUnlockDialogChange(false)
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
                OutlinedButton(onClick = { onShowKioskUnlockDialogChange(false) }) { Text("Cancel") }
            }
        )
    }

    if (showShareDrawerDialog) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        AlertDialog(
            onDismissRequest = { onShowShareDrawerDialogChange(false) },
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
                            onClick = onUploadShareClick,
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
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete shared file", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = { onShowShareDrawerDialogChange(false) }) { Text("Close") } }
        )
    }

    if (showUsbMicDialog) {
        AlertDialog(
            onDismissRequest = { onShowUsbMicDialogChange(false) },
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
                                        onRequestMicPermission()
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
                    val usbProcessManager = remember(context) {
                        com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getProcessManager(context.applicationContext)
                    }
                    val attachedUsbIds by usbProcessManager.attachedUsbDeviceIds.collectAsStateWithLifecycle()
                    val usbDialogScope = rememberCoroutineScope()
                    var usbActionFeedback by remember { mutableStateOf<String?>(null) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Connected USB OTG Devices (${usbDevices.size})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        OutlinedButton(
                            onClick = onRefreshUsbDevices,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) { Text("Refresh", style = MaterialTheme.typography.labelSmall) }
                    }
                    usbActionFeedback?.let { feedback ->
                        Text(
                            text = feedback,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("usb_otg_action_feedback")
                        )
                    }
                    if (usbDevices.isEmpty()) {
                        Text("Plug in a USB-C gamepad, flash drive, or DAC to enumerate OTG devices.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        usbDevices.forEach { dev ->
                            val isAttached = attachedUsbIds.contains(dev.deviceId)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(dev.displayLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = "${dev.classLabel} • ${dev.interfaceCount} ifaces" + if (isAttached) " • Attached to VM" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isAttached) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (!dev.hasPermission) {
                                    OutlinedButton(
                                        onClick = { onRequestUsbPermission(dev.deviceId) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("Allow", style = MaterialTheme.typography.labelSmall)
                                    }
                                } else if (isAttached) {
                                    OutlinedButton(
                                        onClick = {
                                            val res = usbProcessManager.detachUsbOtgDevice(dev.deviceId)
                                            usbActionFeedback = res.getOrElse { it.message ?: "Detach failed" }
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("usb_otg_detach_${dev.deviceId}")
                                    ) {
                                        Text("Detach", style = MaterialTheme.typography.labelSmall)
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            usbDialogScope.launch {
                                                val res = usbProcessManager.attachUsbOtgDevice(dev)
                                                usbActionFeedback = res.getOrElse { it.message ?: "Attach failed" }
                                            }
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("usb_otg_attach_${dev.deviceId}")
                                    ) {
                                        Text("Attach", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = { onShowUsbMicDialogChange(false) }) { Text("Done") } }
        )
    }

    if (showAddMacroDialog) {
        AlertDialog(
            onDismissRequest = { onShowAddMacroDialogChange(false) },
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
                        onShowAddMacroDialogChange(false)
                    },
                    enabled = newMacroLabel.isNotBlank() && newMacroCombo.isNotBlank(),
                    modifier = Modifier.testTag("save_new_macro_button")
                ) { Text("Save Macro") }
            },
            dismissButton = {
                OutlinedButton(onClick = { onShowAddMacroDialogChange(false) }) { Text("Cancel") }
            }
        )
    }

    if (showCalibrationDialog) {
        val dlgCtx = LocalContext.current
        val dlgQgeClient by remember(dlgCtx) {
            com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getProcessManager(dlgCtx.applicationContext).activeQgeDisplayClient
        }.collectAsStateWithLifecycle()
        val emptyDlgQgeFlow = remember {
            kotlinx.coroutines.flow.MutableStateFlow(com.ruralerides.snapvm.engine.SnapQgeDisplayState())
        }
        val dlgQgeState by remember(dlgQgeClient) {
            dlgQgeClient?.state ?: emptyDlgQgeFlow
        }.collectAsStateWithLifecycle()
        val (curFbW, curFbH) = remember(vncConnectionState, dlgQgeState.connected, dlgQgeState.fbWidth, dlgQgeState.fbHeight) {
            val vncPair = (vncConnectionState as? VncConnectionState.Connected)?.let { it.width to it.height }
            val (w, h) = com.ruralerides.snapvm.engine.SnapQgeDisplayClient.resolveActiveFramebufferSize(
                wineWidth = 0,
                wineHeight = 0,
                qgeConnected = dlgQgeState.connected,
                qgeWidth = dlgQgeState.fbWidth,
                qgeHeight = dlgQgeState.fbHeight,
                vncWidth = vncPair?.first ?: 0,
                vncHeight = vncPair?.second ?: 0
            )
            if (w > 0 && h > 0) w to h else (1280 to 720)
        }
        TouchAndTrackpadCalibrationDialog(
            calibration = touchCalibration,
            cursorMode = cursorMode,
            fbWidth = curFbW.coerceAtLeast(1),
            fbHeight = curFbH.coerceAtLeast(1),
            onToggleCursorMode = onToggleCursorMode,
            onUpdateCalibration = onUpdateTouchCalibration,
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
                pointerAcceleration.accelerationLevel = touchCalibration.trackpadAccelerationLevel
                val (sx, sy) = pointerAcceleration.updateTrackpadDelta(dx, dy, densityPx, curFbW, curFbH, 16L)
                val nx = (trackpadX + sx).coerceIn(0f, maxX)
                val ny = (trackpadY + sy).coerceIn(0f, maxY)
                onTrackpadPosChanged(nx, ny)
                onSendVncPointer(0, nx.toInt(), ny.toInt())
            },
            onResetDefaults = onResetTouchCalibration,
            onDismiss = { onShowCalibrationDialogChange(false) }
        )
    }

    if (showSnappyDialog) {
        SnappyAssistantModalDialog(
            selectedVm = activeVm,
            activeGpuTier = null,
            recentLogLines = consoleLogs.takeLast(60).map { "[${it.stream}] ${it.text}" },
            lastExitCode = null,
            liveFps = vncCurrentFps.toFloat(),
            captureViewerBitmap = captureViewerBitmap,
            onConfigUpdated = { onRefreshLiveInspector() },
            onUpdateVmEntity = onUpdateVmEntity,
            onVmActionCallback = onVmAiAction,
            onDismiss = { onShowSnappyDialogChange(false) }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DisplayConsoleControlCenterDialog(
    activeVm: VirtualMachineEntity?,
    processState: QemuProcessState,
    displayPort: Int,
    snapshotsCount: Int,
    shareServerRunning: Boolean,
    vncCurrentFps: Int,
    vncTargetFps: Int,
    vncTurboVideoMode: Boolean,
    useNativeSurfaceRenderer: Boolean,
    renderScale: Float,
    displayShaderFilter: com.ruralerides.snapvm.engine.DisplayShaderFilter,
    showPerfHud: Boolean,
    externalDisplays: List<ExternalDisplayInfo>,
    isExternalDisplayProjected: Boolean,
    audioMuted: Boolean,
    audioStreaming: Boolean,
    micCapturing: Boolean,
    webcamState: com.ruralerides.snapvm.engine.WebcamBridgeState,
    lanRemoteState: com.ruralerides.snapvm.engine.LanRemoteSessionState,
    activeVirtualMonitor: Int,
    activeSlotIndex: Int,
    secondaryVmName: String?,
    showGamepadOverlay: Boolean,
    showQuickComboBar: Boolean,
    kioskModeLocked: Boolean,
    liveFramePacing: com.ruralerides.snapvm.engine.SnappyVmFeaturePack.FramePacingSummary,
    onDismiss: () -> Unit,
    onHotSwapIsoClick: () -> Unit,
    onMountVirtioDriversClick: () -> Unit,
    onMountCustomDriverIsoClick: () -> Unit = {},
    onEjectCustomDriverIsoClick: () -> Unit = {},
    snapDriversIsoReady: Boolean = false,
    onMountSnapDriversIsoClick: () -> Unit = {},
    onMountQuickQxlDriverClick: () -> Unit,
    onEjectIsoClick: () -> Unit,
    onMountDiskClick: () -> Unit,
    onOpenSoftwareCatalogClick: () -> Unit,
    onRefreshShareServer: () -> Unit,
    onOpenShareDrawer: () -> Unit,
    onMountShareInGuest: () -> Unit,
    onQuickSaveState: () -> Unit,
    onOpenSnapshots: () -> Unit,
    onSendBootAnyKey: () -> Unit,
    onSendEnterUefiSetup: () -> Unit,
    onSendBootMenu: () -> Unit,
    onSendBiosDel: () -> Unit,
    onBypassWin11Oobe: () -> Unit,
    onQmpResume: () -> Unit,
    onQmpPause: () -> Unit,
    onQmpReset: () -> Unit,
    onRelaunchVmClick: () -> Unit,
    onQmpAcpiPowerdown: () -> Unit,
    onWarmBootSaveExit: () -> Unit,
    onMoveToBackground: () -> Unit,
    onCycleTargetFps: () -> Unit,
    onToggleTurboVideoMode: () -> Unit,
    onToggleNativeSurfaceRenderer: () -> Unit,
    onCycleRenderScale: () -> Unit,
    onOpenShaderPicker: () -> Unit,
    onTogglePerfHud: () -> Unit,
    onEnterPipMode: () -> Unit,
    onToggleExternalDisplay: () -> Unit,
    onToggleExternalControllerMode: () -> Unit,
    onOpenExternalDisplay: (String, Int) -> Unit,
    onToggleAudioMute: () -> Unit,
    onOpenAudioMixer: () -> Unit,
    onRefreshUsbDevices: () -> Unit,
    onOpenUsbMicDialog: () -> Unit,
    onToggleWebcamOrRequestPermission: () -> Unit,
    onOpenLanQr: () -> Unit,
    onSelectVirtualMonitor: (Int) -> Unit,
    onSwitchVmSlot: (Int) -> Unit,
    onTypeClipboardViaQmp: () -> Unit,
    onPasteClipboardToVm: () -> Unit,
    onToggleGamepadOverlay: () -> Unit,
    onToggleQuickComboBar: () -> Unit,
    onCaptureOcr: () -> Unit,
    onGenerateBenchmarkCard: () -> Unit,
    onRefreshLiveInspector: () -> Unit,
    onOpenInspector: () -> Unit,
    onQmpBalloonReclaim: () -> Unit,
    onQmpWakeup: () -> Unit,
    onOpenCalibration: () -> Unit,
    onLockOrUnlockKiosk: () -> Unit,
    onOpenSnappy: () -> Unit,
    onCaptureScreenshotPng: () -> Unit,
    onOpenVmDeepInspector: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val isWinVm = activeVm?.osFamily.equals("Windows", ignoreCase = true) == true ||
        activeVm?.name?.contains("Win", ignoreCase = true) == true
    val isArm64Vm = activeVm?.architecture == QemuCommandBuilder.ARCH_AARCH64
    val showQxlOption = isWinVm && !isArm64Vm && activeVm?.vgaCard in setOf("qxl", "qxl-vga", "intel-gvt-vgpu")
    AlertDialog(
        onDismissRequest = onDismiss,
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
                IconButton(onClick = onDismiss) {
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
                        onClick = { onDismiss(); onHotSwapIsoClick() },
                        testTag = "qmp_hotswap_iso_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Album,
                        label = "VirtIO Drivers ISO",
                        onClick = { onDismiss(); onMountVirtioDriversClick() },
                        testTag = "qmp_mount_virtio_drivers_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Album,
                        label = if (activeVm?.customDriverIsoName.isNullOrBlank()) "Driver ISO (cdrom1)" else "Swap Driver ISO",
                        onClick = { onDismiss(); onMountCustomDriverIsoClick() },
                        testTag = "qmp_mount_custom_driver_iso_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Album,
                        label = if (snapDriversIsoReady) "SnapDrivers ISO • Ready" else "SnapDrivers ISO • Missing",
                        onClick = { onDismiss(); onMountSnapDriversIsoClick() },
                        testTag = "qmp_mount_snapdrivers_iso_button"
                    )
                    if (!activeVm?.customDriverIsoName.isNullOrBlank()) {
                        QmpActionChip(
                            icon = Icons.Default.Eject,
                            label = "Eject Driver ISO",
                            onClick = { onDismiss(); onEjectCustomDriverIsoClick() },
                            testTag = "qmp_eject_custom_driver_iso_button"
                        )
                    }
                    if (showQxlOption) {
                        QmpActionChip(
                            icon = Icons.Default.Album,
                            label = "QXL Driver",
                            onClick = { onDismiss(); onMountQuickQxlDriverClick() },
                            testTag = "qmp_mount_qxl_driver_button"
                        )
                    }
                    QmpActionChip(
                        icon = Icons.Default.Eject,
                        label = "Eject ISO",
                        onClick = { onDismiss(); onEjectIsoClick() },
                        testTag = "qmp_eject_iso_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Storage,
                        label = "Mount Disk",
                        onClick = { onDismiss(); onMountDiskClick() },
                        testTag = "qmp_mount_disk_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Apps,
                        label = "Software",
                        onClick = { onDismiss(); onOpenSoftwareCatalogClick() },
                        testTag = "qmp_open_software_catalog_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.FolderShared,
                        label = if (shareServerRunning) "Share LIVE" else "Share Folder",
                        onClick = { onDismiss(); onRefreshShareServer(); onOpenShareDrawer() },
                        testTag = "qmp_share_drawer_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.FolderShared,
                        label = "Mount Share",
                        onClick = { onDismiss(); onMountShareInGuest() },
                        testTag = "qmp_mount_share_in_guest_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Save,
                        label = "Save RAM (2s)",
                        onClick = { onDismiss(); onQuickSaveState() },
                        testTag = "qmp_quick_save_state_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Save,
                        label = "Snapshots ($snapshotsCount)",
                        onClick = { onDismiss(); onOpenSnapshots() },
                        testTag = "qmp_snapshots_button"
                    )
                }

                HorizontalDivider()
                Text("Boot & Power", style = MaterialTheme.typography.labelMedium, color = tokens.primaryAccent, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    QmpActionChip(
                        icon = Icons.Default.Keyboard,
                        label = "Boot Any Key",
                        onClick = { onDismiss(); onSendBootAnyKey() },
                        testTag = "qmp_boot_any_key_quick_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Memory,
                        label = "UEFI Setup (F2)",
                        onClick = { onDismiss(); onSendEnterUefiSetup() },
                        testTag = "qmp_enter_real_uefi_setup_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Storage,
                        label = "Boot Menu (F12)",
                        onClick = { onDismiss(); onSendBootMenu() },
                        testTag = "qmp_real_boot_menu_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Keyboard,
                        label = "BIOS Del",
                        onClick = { onDismiss(); onSendBiosDel() },
                        testTag = "qmp_bios_del_button"
                    )
                    if (isWinVm) {
                        QmpActionChip(
                            icon = Icons.Default.Security,
                            label = "Bypass OOBELOCAL",
                            onClick = { onDismiss(); onBypassWin11Oobe() },
                            testTag = "qmp_bypass_win11_oobe_button"
                        )
                    }
                    if (processState == QemuProcessState.PAUSED) {
                        QmpActionChip(
                            icon = Icons.Default.PlayArrow,
                            label = "Resume VM",
                            onClick = { onDismiss(); onQmpResume() },
                            testTag = "qmp_resume_button"
                        )
                    } else {
                        QmpActionChip(
                            icon = Icons.Default.Pause,
                            label = "Pause VM",
                            onClick = { onDismiss(); onQmpPause() },
                            testTag = "qmp_pause_button"
                        )
                    }
                    QmpActionChip(
                        icon = Icons.Default.RestartAlt,
                        label = "Reset / Reboot",
                        onClick = { onDismiss(); onQmpReset() },
                        testTag = "qmp_reset_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.PlayArrow,
                        label = "Relaunch VM",
                        onClick = { onDismiss(); onRelaunchVmClick() },
                        testTag = "qmp_relaunch_vm_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.PowerSettingsNew,
                        label = "ACPI Off",
                        onClick = { onDismiss(); onQmpAcpiPowerdown() },
                        testTag = "qmp_acpi_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Bolt,
                        label = "Warm Exit",
                        onClick = { onDismiss(); onWarmBootSaveExit() },
                        testTag = "qmp_warm_save_exit_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.OpenInNew,
                        label = "Run in BG",
                        onClick = { onDismiss(); onMoveToBackground() },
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
                        onClick = { onDismiss(); onOpenShaderPicker() },
                        testTag = "qmp_display_shader_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Info,
                        label = if (showPerfHud) "Perf HUD: On" else "Perf HUD: Off",
                        onClick = onTogglePerfHud,
                        testTag = "qmp_perf_hud_toggle_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.PictureInPictureAlt,
                        label = "PiP Window",
                        onClick = { onDismiss(); onEnterPipMode() },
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
                        onClick = { onDismiss(); onToggleExternalDisplay() },
                        testTag = "qmp_external_display_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Gamepad,
                        label = if (activeVm?.externalControllerMode == true) "DeX Pad: On" else "DeX Pad",
                        onClick = { onDismiss(); onToggleExternalControllerMode() },
                        testTag = "qmp_dex_controller_mode_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.OpenInNew,
                        label = if (isWinVm) "Open RDP (60 FPS)" else "Open RDP",
                        onClick = { onDismiss(); onOpenExternalDisplay(QemuCommandBuilder.DISPLAY_RDP, displayPort) },
                        testTag = "qmp_open_rdp_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.OpenInNew,
                        label = "Open aSPICE",
                        onClick = { onDismiss(); onOpenExternalDisplay("SPICE", displayPort) },
                        testTag = "qmp_open_aspice_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.OpenInNew,
                        label = "External VNC",
                        onClick = { onDismiss(); onOpenExternalDisplay("VNC", displayPort) },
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
                        onClick = { onDismiss(); onOpenAudioMixer() },
                        testTag = "qmp_audio_mixer_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Usb,
                        label = if (micCapturing) "USB • MIC" else "USB / Mic",
                        onClick = { onDismiss(); onRefreshUsbDevices(); onOpenUsbMicDialog() },
                        testTag = "qmp_usb_mic_drawer_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.DesktopWindows,
                        label = if (webcamState.isStreaming) "Cam LIVE" else "Webcam",
                        onClick = {
                            onDismiss()
                            onToggleWebcamOrRequestPermission()
                        },
                        testTag = "qmp_webcam_bridge_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Cast,
                        label = if (lanRemoteState.enabled) "LAN LIVE" else "LAN QR",
                        onClick = { onDismiss(); onOpenLanQr() },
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
                            onClick = { onDismiss(); onSwitchVmSlot(if (activeSlotIndex == 1) 2 else 1) },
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
                        onClick = { onDismiss(); onTypeClipboardViaQmp() },
                        testTag = "qmp_type_clipboard_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.ContentPaste,
                        label = "Paste -> VM",
                        onClick = { onDismiss(); onPasteClipboardToVm() },
                        testTag = "qmp_paste_clipboard_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Gamepad,
                        label = if (showGamepadOverlay) "Hide Gamepad" else "Gamepad",
                        onClick = { onDismiss(); onToggleGamepadOverlay() },
                        testTag = "qmp_gamepad_toggle_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Keyboard,
                        label = if (showQuickComboBar) "Hide Combos" else "Quick Combos",
                        onClick = { onDismiss(); onToggleQuickComboBar() },
                        testTag = "qmp_quick_combos_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.ContentPaste,
                        label = "Screen OCR",
                        onClick = { onDismiss(); onCaptureOcr() },
                        testTag = "qmp_snap_ocr_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Speed,
                        label = "Flex Card",
                        onClick = { onDismiss(); onGenerateBenchmarkCard() },
                        testTag = "qmp_flex_card_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Info,
                        label = "Live Inspector",
                        onClick = { onDismiss(); onRefreshLiveInspector(); onOpenInspector() },
                        testTag = "qmp_inspector_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Memory,
                        label = "Balloon -256M",
                        onClick = { onDismiss(); onQmpBalloonReclaim() },
                        testTag = "qmp_balloon_reclaim_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.WbSunny,
                        label = "Wake Guest",
                        onClick = { onDismiss(); onQmpWakeup() },
                        testTag = "qmp_wakeup_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.TouchApp,
                        label = "Calibrate Touch",
                        onClick = { onDismiss(); onOpenCalibration() },
                        testTag = "qmp_touch_calibrate_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Security,
                        label = if (kioskModeLocked) "Kiosk Locked" else "Kiosk Lock",
                        onClick = {
                            onDismiss()
                            onLockOrUnlockKiosk()
                        },
                        testTag = "qmp_kiosk_lock_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.AutoAwesome,
                        label = "Ask Snappy AI",
                        onClick = {
                            onDismiss()
                            onOpenSnappy()
                        },
                        testTag = "qmp_snappy_ai_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.CameraAlt,
                        label = "Save PNG Shot",
                        onClick = {
                            onDismiss()
                            onCaptureScreenshotPng()
                        },
                        testTag = "qmp_capture_png_button"
                    )
                    QmpActionChip(
                        icon = Icons.Default.Info,
                        label = "Deep Inspector",
                        onClick = {
                            onDismiss()
                            onOpenVmDeepInspector()
                        },
                        testTag = "qmp_deep_inspector_button"
                    )
                }
                if (liveFramePacing.avgFps > 0f) {
                    HorizontalDivider()
                    Text(
                        text = "Frame Pacing: ${String.format(Locale.US, "%.1f", liveFramePacing.avgFps)} avg FPS • ${String.format(Locale.US, "%.1f", liveFramePacing.onePercentLowFps)} 1% low • ${String.format(Locale.US, "%.1f", liveFramePacing.frameTimeMs)}ms (${liveFramePacing.stabilityPercent}% stable)",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = tokens.secondaryAccent
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Done") }
        }
    )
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
    thermalThrottleFpsCap: Int? = null,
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
    val activeQgeClient by remember(appCtx) {
        com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getProcessManager(appCtx).activeQgeDisplayClient
    }.collectAsStateWithLifecycle()
    val qgeStateFlow = remember(activeQgeClient) { activeQgeClient?.state }
    val qgeRoutingTuple by remember(qgeStateFlow) {
        if (qgeStateFlow != null) {
            qgeStateFlow
                .map { Triple(it.connected, it.fallbackTriggered, it.isZeroCopyAhb) }
                .distinctUntilChanged()
        } else {
            flowOf<Triple<Boolean, Boolean, Boolean>?>(null)
        }
    }.collectAsStateWithLifecycle(
        initialValue = qgeStateFlow?.value?.let {
            Triple(it.connected, it.fallbackTriggered, it.isZeroCopyAhb)
        }
    )
    val qgeTargetRefreshHz by remember(qgeStateFlow) {
        if (qgeStateFlow != null) {
            qgeStateFlow
                .map { it.targetRefreshHz }
                .distinctUntilChanged()
        } else {
            flowOf<Int?>(null)
        }
    }.collectAsStateWithLifecycle(initialValue = qgeStateFlow?.value?.targetRefreshHz)
    val qgeConnected = qgeRoutingTuple?.first == true
    val qgeFallbackTriggered = qgeRoutingTuple?.second == true
    val qgeOwnsDisplay = activeQgeClient != null && qgeConnected && !qgeFallbackTriggered
    val effectiveDisplayRefreshHz = run {
        val baseHz = if (activeQgeClient != null && !qgeFallbackTriggered) {
            qgeTargetRefreshHz ?: vncTargetFps
        } else {
            vncTargetFps
        }
        thermalThrottleFpsCap?.let { minOf(baseHz, it) } ?: baseHz
    }
    val activeWineXServer by remember(appCtx) {
        com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getWineProcessManager(appCtx).activeXServerFlow
    }.collectAsStateWithLifecycle()
    val activeWineVncClient by remember(appCtx) {
        com.ruralerides.snapvm.engine.SnapVmRuntimeHost.getWineProcessManager(appCtx).activeVncClientFlow
    }.collectAsStateWithLifecycle()
    val useAgslComposeBranch = displayShaderFilter != com.ruralerides.snapvm.engine.DisplayShaderFilter.OFF &&
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
    val viewerLifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var nativeSurfaceViewRef by remember { mutableStateOf<NativeDisplaySurfaceView?>(null) }
    androidx.compose.runtime.DisposableEffect(viewerLifecycleOwner, nativeSurfaceViewRef) {
        val targetView = nativeSurfaceViewRef
        if (targetView == null) {
            onDispose {}
        } else {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_PAUSE,
                    androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                        com.ruralerides.snapvm.service.SnapVmKeyCaptureAccessibilityService.setVmConsoleFocused(false)
                        targetView.onViewerPaused()
                    }
                    androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                        com.ruralerides.snapvm.service.SnapVmKeyCaptureAccessibilityService.setVmConsoleFocused(true)
                        targetView.onViewerResumed()
                    }
                    else -> Unit
                }
            }
            viewerLifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                com.ruralerides.snapvm.service.SnapVmKeyCaptureAccessibilityService.setVmConsoleFocused(false)
                viewerLifecycleOwner.lifecycle.removeObserver(observer)
            }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("isolated_vm_display_canvas")
    ) {
        if (useNativeSurfaceRenderer && !useAgslComposeBranch && (activeWineXServer != null || activeWineVncClient != null || wineX11Frame == null)) {
            AndroidView(
                factory = { ctx ->
                    NativeDisplaySurfaceView(ctx).apply {
                        nativeSurfaceViewRef = this
                        val wineSrv = activeWineXServer
                        val wineVnc = activeWineVncClient
                        if (wineSrv != null) {
                            attachQgeClient(null)
                            attachXServer(wineSrv)
                        } else if (wineVnc != null) {
                            attachQgeClient(null)
                            attachClient(wineVnc)
                            attachH264Bridge(null)
                        } else if (qgeOwnsDisplay) {
                            detachClient()
                            attachH264Bridge(null)
                            attachQgeClient(activeQgeClient)
                        } else if (activeQgeClient != null && !qgeFallbackTriggered) {
                            detachClient()
                            attachH264Bridge(null)
                            attachQgeClient(activeQgeClient)
                        } else {
                            attachQgeClient(activeQgeClient)
                            attachClient(vncClient)
                            attachH264Bridge(h264Bridge)
                        }
                        updateTargetRefreshRate(effectiveDisplayRefreshHz, arrSyncEnabled, pushToQge = false)
                        updateRenderScale(renderScale)
                    }
                },
                update = { view ->
                    nativeSurfaceViewRef = view
                    val wineSrv = activeWineXServer
                    val wineVnc = activeWineVncClient
                    if (wineSrv != null) {
                        view.attachQgeClient(null)
                        view.attachXServer(wineSrv)
                        view.attachH264Bridge(null)
                    } else if (wineVnc != null) {
                        view.attachQgeClient(null)
                        view.attachClient(wineVnc)
                        view.attachH264Bridge(null)
                    } else if (qgeOwnsDisplay) {
                        view.detachClient()
                        view.attachH264Bridge(null)
                        view.attachQgeClient(activeQgeClient)
                    } else if (activeQgeClient != null && !qgeFallbackTriggered) {
                        view.detachClient()
                        view.attachH264Bridge(null)
                        view.attachQgeClient(activeQgeClient)
                    } else {
                        view.attachQgeClient(activeQgeClient)
                        view.attachClient(vncClient)
                        view.attachH264Bridge(h264Bridge)
                    }
                    view.updateTargetRefreshRate(effectiveDisplayRefreshHz, arrSyncEnabled, pushToQge = false)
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
                    if (nativeSurfaceViewRef === view) {
                        nativeSurfaceViewRef = null
                    }
                    view.releaseRenderer()
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("native_display_surface_view")
            )
        } else {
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
        }
        if (activeWineXServer == null && activeWineVncClient == null) {
            val badgeLabel = activeQgeClient?.activeBackendBadgeLabel() ?: "VNC Fallback"
            val badgeAccent = if (qgeOwnsDisplay) Color(0xFF4ADE80) else Color(0xFFFBBF24)
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .background(Color.Black.copy(alpha = 0.42f), androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                    .border(0.75.dp, badgeAccent.copy(alpha = 0.35f), androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
                    .testTag("active_display_backend_badge")
            ) {
                Text(
                    text = badgeLabel,
                    color = badgeAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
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

        runCatching {
            drawImage(
                image = img,
                dstOffset = dstOffset,
                dstSize = dstSize
            )
        }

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



