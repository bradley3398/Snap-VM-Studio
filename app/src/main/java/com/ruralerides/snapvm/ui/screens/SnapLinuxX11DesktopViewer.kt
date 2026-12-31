package com.ruralerides.snapvm.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.Build
import android.view.KeyEvent as AndroidKeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.roundToInt
import com.ruralerides.snapvm.engine.KeySymMap
import com.ruralerides.snapvm.engine.PureFullscreenGestureEngine
import com.ruralerides.snapvm.engine.SmartMediaOffloadBridge
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import com.ruralerides.snapvm.engine.SnapCheckpoint2ExtrasEngine
import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.SnapEndgameSuiteEngine
import com.ruralerides.snapvm.engine.SnapInputAndDisplayShaderEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapPerfPowerEngine
import com.ruralerides.snapvm.engine.SnapShellEngine
import com.ruralerides.snapvm.engine.TactileHapticsEngine
import com.ruralerides.snapvm.engine.TouchInputCalibration
import com.ruralerides.snapvm.engine.VncClient
import com.ruralerides.snapvm.engine.WineAudioBridgeServer
import com.ruralerides.snapvm.engine.WineLivePerfMetrics
import com.ruralerides.snapvm.engine.WinlatorXServer
import com.ruralerides.snapvm.ui.components.FullscreenDraggableMousePuck
import com.ruralerides.snapvm.ui.components.SnapAdvancedLogsBadgeButton
import com.ruralerides.snapvm.ui.components.SnapAdvancedLogsSheet
import androidx.compose.ui.viewinterop.AndroidView
import com.ruralerides.snapvm.engine.HardwarePointerCaptureCallbacks
import com.ruralerides.snapvm.engine.PointerCaptureHostView
import com.ruralerides.snapvm.ui.components.NativeDisplaySurfaceView
import com.ruralerides.snapvm.ui.components.PointerCaptureHintPill
import com.ruralerides.snapvm.ui.components.PointerCaptureOverlayLayer
import com.ruralerides.snapvm.ui.components.SnapLinuxBootSplashOverlay
import com.ruralerides.snapvm.ui.components.SnapLinuxBridgeSheet
import com.ruralerides.snapvm.ui.components.SnapLinuxBridgeTab
import com.ruralerides.snapvm.ui.components.SnapLinuxContainerConfigSheet
import com.ruralerides.snapvm.ui.components.SnapLinuxEarlyCrashRecoveryOverlay
import com.ruralerides.snapvm.ui.components.SnapLinuxLivePerfHud
import com.ruralerides.snapvm.ui.components.SnapLinuxTouchControlDock
import com.ruralerides.snapvm.ui.components.SnapLinuxVirtualGamepadOverlay
import com.ruralerides.snapvm.ui.components.SnapMultiSessionSwitcherStrip
import com.ruralerides.snapvm.ui.components.SnapOsHudPillOverlay
import com.ruralerides.snapvm.ui.components.SnapPerEngineAudioMixerCard
import com.ruralerides.snapvm.viewmodel.CursorInputMode
import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class ViewerPointerMode(val label: String) {
    TRACKPAD("Trackpad"),
    DIRECT_TOUCH("Touch"),
    RIGHT_CLICK("R-Click")
}

private fun androidKeyCodeToX11KeySym(nativeEvent: AndroidKeyEvent): Int? {
    if (nativeEvent.isCtrlPressed || nativeEvent.isAltPressed || nativeEvent.isMetaPressed) {
        val fixed = KeySymMap.fixedKeysym(nativeEvent.keyCode)
        if (fixed != 0) return fixed
        if (nativeEvent.unicodeChar < 0x20) {
            return KeySymMap.fromAndroidKeyEvent(null, nativeEvent.keyCode)
        }
    }
    return KeySymMap.fromAndroidKeyEvent(nativeEvent, nativeEvent.keyCode)
}

private fun Context.findActivity(): Activity? {
    var cur: Context? = this
    while (cur is ContextWrapper) {
        if (cur is Activity) return cur
        cur = cur.baseContext
    }
    return null
}

/**
 * Full-Screen Live Embedded `SNAPVM-X11` Linux Desktop Viewer.
 *
 * Features:
 * - **True Fullscreen Immersive Landscape Mode** hiding Android system bars (`BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`)
 *   and switching cleanly to `SCREEN_ORIENTATION_SENSOR_LANDSCAPE`, restoring orientation/bars on exit.
 * - **Draggable Auto-Dimming Floating SnapOS Pill** in Fullscreen mode with quick actions.
 * - **Rich In-Viewer `Options` Drawer** (accessible in both Windowed & Fullscreen modes) with live
 *   Resolution, HiDPI, Display Scaling Mode (`1:1 Pixel-Perfect` / `Aspect Fit` / `Fill Screen`),
 *   Night Light (`sct`), 4-Mode Desktop Layout Switcher, Pointer Mode, Keyboard, Screenshot (`SnapCapture`),
 *   Clipboard Sync, Safe Mode toggle, `Edit Full Container Config`, `Restart Session`, and `Stop Session`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapLinuxX11DesktopViewer(
    activeThemeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId,
    activePowerProfile: SnapPerfPowerEngine.PowerProfile,
    showHudPill: Boolean,
    onOpenSpotlight: () -> Unit,
    onCyclePowerProfile: () -> Unit,
    onOpenShell: () -> Unit,
    onMinimize: () -> Unit,
    onEnterPipMode: () -> Unit = {},
    onStopAndClose: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val session by SnapLinuxDesktopSessionManager.state.collectAsState()
    val extDisplayState by com.ruralerides.snapvm.engine.SnapExternalDisplayManager.state.collectAsState()
    val scope = rememberCoroutineScope()

    val activeContainerDir = remember(session.activeContainerId) {
        session.activeContainerId?.let { SnapLinuxContainerEngine.containerDir(context.filesDir, it) }
    }

    var frameBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var frameTick by remember { mutableIntStateOf(0) }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    val resolvedDefaultMode = remember(session.activeContainerId, session.screenWidth, session.screenHeight, session.activeConfig?.preferredInputMode) {
        when (PureFullscreenGestureEngine.InputMode.resolveDefault(session.screenWidth, session.screenHeight, session.activeConfig?.preferredInputMode)) {
            PureFullscreenGestureEngine.InputMode.PRECISION_TRACKPAD -> ViewerPointerMode.TRACKPAD
            PureFullscreenGestureEngine.InputMode.DIRECT_TOUCH -> ViewerPointerMode.DIRECT_TOUCH
        }
    }
    var pointerMode by remember(session.activeContainerId) { mutableStateOf(resolvedDefaultMode) }
    var trackpadSensitivity by remember { mutableFloatStateOf(1.35f) }
    var trackpadCursorX by remember { mutableFloatStateOf(session.screenWidth / 2f) }
    var trackpadCursorY by remember { mutableFloatStateOf(session.screenHeight / 2f) }
    var lastSingleTapMs by remember { mutableLongStateOf(0L) }
    var isDoubleTapDragging by remember { mutableStateOf(false) }
    var isDragLocked by remember { mutableStateOf(false) }
    var activeClickFlashMask by remember { mutableIntStateOf(0) }
    var capturePhysicalMouse by remember { mutableStateOf(true) }
    var isMouseCaptured by remember { mutableStateOf(false) }
    var linuxSurfaceViewRef by remember { mutableStateOf<NativeDisplaySurfaceView?>(null) }
    var linuxCaptureOverlayRef by remember { mutableStateOf<PointerCaptureHostView?>(null) }
    LaunchedEffect(session.screenWidth, session.screenHeight) {
        val maxX = (session.screenWidth - 1).coerceAtLeast(0).toFloat()
        val maxY = (session.screenHeight - 1).coerceAtLeast(0).toFloat()
        trackpadCursorX = trackpadCursorX.coerceIn(0f, maxX)
        trackpadCursorY = trackpadCursorY.coerceIn(0f, maxY)
    }
    LaunchedEffect(activeClickFlashMask) {
        if (activeClickFlashMask != 0) {
            delay(140L)
            activeClickFlashMask = 0
        }
    }
    var showGamepadOverlay by remember { mutableStateOf(false) }
    var selectedGamepadProfile by remember {
        mutableStateOf(PureFullscreenGestureEngine.loadSelectedGamepadProfile(null))
    }
    LaunchedEffect(activeContainerDir) {
        selectedGamepadProfile = withContext(Dispatchers.IO) {
            PureFullscreenGestureEngine.loadSelectedGamepadProfile(activeContainerDir)
        }
    }
    var showKeyboardBar by remember { mutableStateOf(false) }
    var showRadialWheel by remember { mutableStateOf(false) }
    var gyroEnabled by remember { mutableStateOf(false) }
    var upscalerMode by remember { mutableStateOf(SnapInputAndDisplayShaderEngine.UpscalerMode.NATIVE_1_1) }
    var showOptionsDrawer by remember { mutableStateOf(false) }
    var showFullConfigSheet by remember { mutableStateOf(false) }
    var showAdvancedLogsSheet by remember { mutableStateOf(false) }
    var showWatchVideoDialog by remember { mutableStateOf(false) }
    var watchVideoUrl by remember { mutableStateOf("") }
    var isInstallingVideoCodecs by remember { mutableStateOf(false) }
    var videoCodecsReady by remember(session.activeContainerId) { mutableStateOf(false) }
    var detectedClipboardVideo by remember { mutableStateOf<SmartMediaOffloadBridge.OffloadCandidate?>(null) }
    var localVideoEntries by remember { mutableStateOf<List<Pair<File, String>>>(emptyList()) }
    var activeBridgeTab by remember { mutableStateOf<SnapLinuxBridgeTab?>(null) }
    var viewportHostSize by remember { mutableStateOf(IntSize(0, 0)) }
    val haptics = remember(context) { TactileHapticsEngine(context) }

    DisposableEffect(gyroEnabled, session.screenWidth, session.screenHeight) {
        if (!gyroEnabled) return@DisposableEffect onDispose {}
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val gyro = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                if (event == null || event.values.size < 2) return
                val delta = SnapInputAndDisplayShaderEngine.computeGyroAimDelta(
                    gyroXRadPerSec = event.values[0],
                    gyroYRadPerSec = event.values[1],
                    config = SnapInputAndDisplayShaderEngine.GyroAimConfig(
                        enabled = true,
                        sensitivity = 1.4f,
                        deadzoneRadPerSec = 0.04f,
                        holdToActivateTrigger = false
                    ),
                    triggerHeld = true
                )
                if (delta.dx != 0f || delta.dy != 0f) {
                    if (!SnapLinuxDesktopSessionManager.hasActiveDisplayBackend()) return
                    trackpadCursorX = (trackpadCursorX + delta.dx).coerceIn(0f, (session.screenWidth - 1).coerceAtLeast(1).toFloat())
                    trackpadCursorY = (trackpadCursorY + delta.dy).coerceIn(0f, (session.screenHeight - 1).coerceAtLeast(1).toFloat())
                    SnapLinuxDesktopSessionManager.injectPointerEvent(trackpadCursorX.roundToInt(), trackpadCursorY.roundToInt(), 0)
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (gyro != null) {
            sm.registerListener(listener, gyro, SensorManager.SENSOR_DELAY_GAME)
        }
        onDispose {
            sm?.unregisterListener(listener)
        }
    }
    var showLogsDrawer by remember {
        mutableStateOf(
            session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.INSTALLING_DESKTOP ||
                session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.STARTING_X11
        )
    }
    var keyboardText by remember { mutableStateOf("") }
    var viewerToast by remember { mutableStateOf<String?>(null) }

    val isPureFullscreen = session.isFullscreen

    // Auto-release modifiers + Sleep/Wake freeze state & PulseAudio / controller reconnect guard
    var freezeState by remember(session.activeContainerId) {
        mutableStateOf(SnapEndgameSuiteEngine.ViewerFreezeState())
    }
    DisposableEffect(lifecycleOwner, session.activeContainerId, session.autoSyncClipboard) {
        val clipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
            val txt = runCatching { SnapApiBridgeServer.readClipboardText(context) }.getOrDefault("")
            if (txt.isNotEmpty()) {
                if (session.autoSyncClipboard) {
                    SnapLinuxDesktopSessionManager.setHostClipboardText(txt)
                }
                val candidate = SmartMediaOffloadBridge.detectFromText(txt)
                if (candidate != null) {
                    detectedClipboardVideo = candidate
                    if (watchVideoUrl.isBlank()) {
                        watchVideoUrl = candidate.targetUri
                    }
                    viewerToast = "${candidate.displayTitle} copied — tap Play for 60fps"
                }
            }
        }
        if (clipboardManager != null) {
            runCatching { clipboardManager.addPrimaryClipChangedListener(clipListener) }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    SnapLinuxDesktopSessionManager.releaseAllX11Modifiers()
                }
                Lifecycle.Event.ON_STOP -> {
                    SnapLinuxDesktopSessionManager.releaseAllX11Modifiers()
                    SnapLinuxDesktopSessionManager.saveFastResumeStateNow()
                    freezeState = freezeState.onEnterBackground(System.currentTimeMillis())
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (session.autoSyncClipboard) {
                        val txt = runCatching { SnapApiBridgeServer.readClipboardText(context) }.getOrDefault("")
                        if (txt.isNotEmpty()) {
                            SnapLinuxDesktopSessionManager.setHostClipboardText(txt)
                        }
                    }
                    if (freezeState.isPausedByLifecycle) {
                        scope.launch {
                            val pulseOk = withContext(Dispatchers.IO) {
                                SnapEndgameSuiteEngine.isPulseAudioReachable()
                            }
                            freezeState = freezeState.onResumeForeground(
                                nowMs = System.currentTimeMillis(),
                                pulseEndpointReachable = pulseOk,
                                rebindController = true
                            )
                            val elapsed = SnapEndgameSuiteEngine.formatDurationMmSs(
                                freezeState.effectivePlaytimeMs(System.currentTimeMillis())
                            )
                            viewerToast = "Resumed ($elapsed) • Audio ${if (pulseOk) "OK" else "Standby"} • Pad #${freezeState.controllerReconnectCount}"
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            runCatching { clipboardManager?.removePrimaryClipChangedListener(clipListener) }
            lifecycleOwner.lifecycle.removeObserver(observer)
            SnapLinuxDesktopSessionManager.releaseAllX11Modifiers()
        }
    }

    LaunchedEffect(viewerToast) {
        if (viewerToast != null) {
            delay(2800L)
            viewerToast = null
        }
    }

    var orientationLocked by remember { mutableStateOf(false) }

    // True Edge-to-Edge Pure Fullscreen Window (supports Orientation Lock, Portrait & Landscape Auto-Fit,
    // or Sensor Landscape when Auto-Fit is OFF, cleanly restoring bars + cutout + orientation on exit).
    DisposableEffect(isPureFullscreen, session.autoFitOrientation, orientationLocked) {
        val activity = context.findActivity()
        val window = activity?.window
        val prevCutoutMode = if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode
        } else {
            0
        }
        val controller = if (window != null) WindowCompat.getInsetsController(window, view) else null
        if (isPureFullscreen && activity != null && window != null && controller != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val attrs = window.attributes
                attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                window.attributes = attrs
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val attrs = window.attributes
                attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                window.attributes = attrs
            }
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = when {
                orientationLocked -> ActivityInfo.SCREEN_ORIENTATION_LOCKED
                session.autoFitOrientation -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        } else if (controller != null) {
            controller.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = if (orientationLocked) {
                ActivityInfo.SCREEN_ORIENTATION_LOCKED
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
        onDispose {
            if (isPureFullscreen && activity != null && window != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val attrs = window.attributes
                    attrs.layoutInDisplayCutoutMode = prevCutoutMode
                    window.attributes = attrs
                }
                controller?.show(WindowInsetsCompat.Type.systemBars())
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // Live Auto-Fit Portrait & Landscape Resolution Engine (300ms RANDR settle debounce, zero restart!)
    LaunchedEffect(viewportHostSize, session.autoFitOrientation, orientationLocked, session.phase) {
        if (session.autoFitOrientation &&
            !orientationLocked &&
            viewportHostSize.width >= 320 &&
            viewportHostSize.height >= 320 &&
            (session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.RUNNING ||
                session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.LAUNCHING_SESSION)
        ) {
            delay(
                if (session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.LAUNCHING_SESSION) 420L else 200L
            )
            SnapLinuxDesktopSessionManager.applyAutoFitResolution(
                viewportWidthPx = viewportHostSize.width,
                viewportHeightPx = viewportHostSize.height
            )
        }
    }

    BackHandler {
        when {
            isMouseCaptured -> {
                linuxSurfaceViewRef?.captureController?.releaseCapture()
                linuxCaptureOverlayRef?.captureController?.releaseCapture()
                isMouseCaptured = false
            }
            showWatchVideoDialog -> showWatchVideoDialog = false
            activeBridgeTab != null -> activeBridgeTab = null
            showFullConfigSheet -> showFullConfigSheet = false
            showOptionsDrawer -> showOptionsDrawer = false
            showKeyboardBar -> showKeyboardBar = false
            session.isFullscreen -> SnapLinuxDesktopSessionManager.onPureFullscreenBackPressed()
            else -> {
                SnapLinuxDesktopSessionManager.saveFastResumeStateNow()
                onMinimize()
            }
        }
    }

    // Observe the active display backend (native X.Org VncClient OR embedded WinlatorXServer) reactively.
    val xServer = SnapLinuxDesktopSessionManager.activeXServerFlow.collectAsState().value
    val vncClient = SnapLinuxDesktopSessionManager.activeVncClientFlow.collectAsState().value
    val mappedWindowList = xServer?.mappedWindows?.collectAsState()?.value.orEmpty()
    DisposableEffect(xServer, vncClient, session.hasFirstMappedFrame) {
        if ((xServer == null && vncClient == null) || session.hasFirstMappedFrame) {
            onDispose { }
        } else if (vncClient != null) {
            val vncListener = VncClient.NativeFrameListener { _, _, _ ->
                frameTick++
            }
            vncClient.addNativeFrameListener(vncListener)
            if (vncClient.latestNativeBitmap() != null && frameTick == 0) {
                frameTick = 1
            }
            onDispose {
                vncClient.removeNativeFrameListener(vncListener)
            }
        } else {
            val nativeListener = WinlatorXServer.NativeFrameListener { _, _, _ ->
                frameTick++
            }
            xServer!!.addNativeFrameListener(nativeListener)
            if (xServer.latestNativeBitmap() != null && frameTick == 0) {
                frameTick = 1
            }
            onDispose {
                xServer.removeNativeFrameListener(nativeListener)
            }
        }
    }

    LaunchedEffect(session.clientCount, frameTick, mappedWindowList.size, xServer, vncClient) {
        if (vncClient != null && frameTick >= 1) {
            showLogsDrawer = false
            if (!session.hasFirstMappedFrame) {
                SnapLinuxDesktopSessionManager.markFirstMappedFrameReceived()
            }
        } else if (session.clientCount > 0) {
            showLogsDrawer = false
            if (!session.hasFirstMappedFrame) {
                val hasMapped = (xServer?.hasMappedWindow() == true) || mappedWindowList.isNotEmpty()
                if (hasMapped && frameTick >= 1) {
                    SnapLinuxDesktopSessionManager.markFirstMappedFrameReceived()
                } else if (frameTick > 1) {
                    kotlinx.coroutines.delay(900L)
                    if (!session.hasFirstMappedFrame) {
                        SnapLinuxDesktopSessionManager.markFirstMappedFrameReceived()
                    }
                }
            }
        }
    }

    val logListState = rememberLazyListState()
    LaunchedEffect(session.logs.size, showLogsDrawer) {
        if (showLogsDrawer && session.logs.isNotEmpty()) {
            runCatching { logListState.animateScrollToItem(session.logs.lastIndex) }
        }
    }

    val accent = activeThemeId.primaryAccentColor()
    val secondary = activeThemeId.secondaryAccentColor()
    val surfaceBg = activeThemeId.surfaceColor()
    val border = activeThemeId.borderColor()

    fun resolveNativeScaling(mode: SnapLinuxContainerConfigStore.DisplayScalingMode): ResolutionScalingMode =
        when (mode) {
            SnapLinuxContainerConfigStore.DisplayScalingMode.FILL_SCREEN -> ResolutionScalingMode.STRETCH_FILL
            SnapLinuxContainerConfigStore.DisplayScalingMode.PIXEL_PERFECT -> ResolutionScalingMode.INTEGER_1X
            SnapLinuxContainerConfigStore.DisplayScalingMode.ASPECT_FIT -> ResolutionScalingMode.FIT_ASPECT
        }

    fun resolveActiveScalingMode(): ResolutionScalingMode {
        val cw = canvasSize.width.toFloat()
        val ch = canvasSize.height.toFloat()
        val fw = session.screenWidth.toFloat()
        val fh = session.screenHeight.toFloat()
        val autoFit = session.autoFitOrientation ||
            session.activeConfig?.resolutionPresetId == SnapLinuxContainerConfigStore.ResolutionPreset.MATCH_NATIVE.id
        return if (autoFit && cw > 1f && ch > 1f && fw > 1f && fh > 1f) {
            val canvasAspect = cw / ch
            val fbAspect = fw / fh
            val relDiff = kotlin.math.abs(canvasAspect - fbAspect) / canvasAspect.coerceAtLeast(0.01f)
            if (relDiff <= 0.04f) ResolutionScalingMode.STRETCH_FILL else ResolutionScalingMode.FIT_ASPECT
        } else if (autoFit) {
            ResolutionScalingMode.FIT_ASPECT
        } else {
            resolveNativeScaling(session.scalingMode)
        }
    }

    fun mapOffsetToX11(px: Float, py: Float): Pair<Int, Int> {
        val w = canvasSize.width.coerceAtLeast(1).toFloat()
        val h = canvasSize.height.coerceAtLeast(1).toFloat()
        val activeScaling = resolveActiveScalingMode()
        return TouchInputCalibration.mapCanvasPointToFramebuffer(
            touchX = px,
            touchY = py,
            canvasWidth = w,
            canvasHeight = h,
            fbWidth = session.screenWidth,
            fbHeight = session.screenHeight,
            scalingMode = activeScaling
        )
    }

    fun sendTypedTextToX11(text: String, sendEnter: Boolean) {
        if (!SnapLinuxDesktopSessionManager.hasActiveDisplayBackend()) return
        val events = SnapCheckpoint2ExtrasEngine.translateImeCommitToX11Events(text)
        events.forEach { ev ->
            val sym = when (ev) {
                is SnapCheckpoint2ExtrasEngine.X11ImeEvent.KeySym -> ev.symbol
                is SnapCheckpoint2ExtrasEngine.X11ImeEvent.UnicodeCodePoint -> ev.x11KeySym
            }
            SnapLinuxDesktopSessionManager.injectKeyEvent(sym, true)
            SnapLinuxDesktopSessionManager.injectKeyEvent(sym, false)
        }
        if (sendEnter) {
            SnapLinuxDesktopSessionManager.injectKeyEvent(SnapCheckpoint2ExtrasEngine.XK_RETURN, true)
            SnapLinuxDesktopSessionManager.injectKeyEvent(SnapCheckpoint2ExtrasEngine.XK_RETURN, false)
        }
        haptics.performKeyClick()
    }

    fun captureScreenshot() {
        val bmp = SnapLinuxDesktopSessionManager.copyCurrentFramebuffer() ?: frameBitmap
        if (bmp == null) {
            viewerToast = "No active framebuffer yet to capture."
            return
        }
        scope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                runCatching {
                    val outDir = File(SnapShellEngine.sharedDir(context.filesDir), "Captures").apply { mkdirs() }
                    val outFile = File(outDir, "snapx11_${System.currentTimeMillis()}.png")
                    FileOutputStream(outFile).use { fos ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    }
                    outFile.name
                }.getOrNull()
            }
            viewerToast = if (savedPath != null) "Screenshot saved: SnapShared/Captures/$savedPath" else "Screenshot failed"
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                val native = keyEvent.nativeKeyEvent
                val decision = com.ruralerides.snapvm.engine.PhysicalShortcutCapturePolicy.evaluateKeyEvent(
                    keyCode = native.keyCode,
                    metaState = native.metaState,
                    captureEnabled = extDisplayState.capturePhysicalShortcuts
                )
                if (decision == com.ruralerides.snapvm.engine.PhysicalShortcutCapturePolicy.ShortcutDecision.ReleaseCaptureChord) {
                    if (keyEvent.type == KeyEventType.KeyDown) {
                        com.ruralerides.snapvm.engine.SnapExternalDisplayManager.setPhysicalShortcutCapture(false)
                        linuxSurfaceViewRef?.captureController?.releaseCapture()
                        linuxCaptureOverlayRef?.captureController?.releaseCapture()
                        isMouseCaptured = false
                        viewerToast = "Shortcut capture released (Right-Ctrl+Shift)"
                    }
                    return@onPreviewKeyEvent true
                }
                val sym = androidKeyCodeToX11KeySym(native)
                if (sym != null && SnapLinuxDesktopSessionManager.hasActiveDisplayBackend() && !showKeyboardBar) {
                    when (keyEvent.type) {
                        KeyEventType.KeyDown -> {
                            SnapLinuxDesktopSessionManager.injectKeyEvent(sym, true)
                            true
                        }
                        KeyEventType.KeyUp -> {
                            SnapLinuxDesktopSessionManager.injectKeyEvent(sym, false)
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
            .testTag("snaplinux_x11_desktop_viewer")
    ) {
        val isPureFs = session.isFullscreen

        Column(modifier = Modifier.fillMaxSize()) {
            // Top Desktop Control Strip (100% hidden in Pure Fullscreen Desktop-Only mode)
            if (!isPureFs) {
                Surface(
                    color = surfaceBg,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            OutlinedButton(
                                onClick = onMinimize,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("x11_viewer_back_btn"),
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                border = BorderStroke(1.dp, border)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to SnapOS", tint = accent, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "${session.activeDistroName} • ${session.screenWidth}×${session.screenHeight}",
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFF8FAFC),
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = session.statusMessage,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.ERROR) Color(0xFFFCA5A5) else secondary,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val clipTxt = runCatching { SnapApiBridgeServer.readClipboardText(context) }.getOrDefault("")
                                    val detected = SmartMediaOffloadBridge.detectFromText(clipTxt)
                                    if (detected != null) {
                                        detectedClipboardVideo = detected
                                        if (watchVideoUrl.isBlank()) watchVideoUrl = detected.targetUri
                                    }
                                    showWatchVideoDialog = true
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("x11_watch_video_btn"),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (detectedClipboardVideo != null) Color(0xFF22C55E) else accent.copy(alpha = 0.7f)
                                )
                            ) {
                                Icon(
                                    Icons.Default.PlayCircle,
                                    contentDescription = "Watch Video",
                                    tint = if (detectedClipboardVideo != null) Color(0xFF22C55E) else accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            OutlinedButton(
                                onClick = { SnapLinuxDesktopSessionManager.toggleFullscreen() },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("x11_fullscreen_toggle"),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.7f))
                            ) {
                                Icon(Icons.Default.Fullscreen, contentDescription = "Fullscreen Landscape", tint = accent, modifier = Modifier.size(18.dp))
                            }
                            OutlinedButton(
                                onClick = { showOptionsDrawer = !showOptionsDrawer },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("x11_viewer_options_btn"),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                border = BorderStroke(1.dp, if (showOptionsDrawer) secondary else border)
                            ) {
                                Icon(Icons.Default.Tune, contentDescription = "Viewer Options", tint = if (showOptionsDrawer) secondary else Color(0xFFCBD5E1), modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Options", fontSize = 11.sp, color = if (showOptionsDrawer) secondary else Color(0xFFCBD5E1))
                            }
                            OutlinedButton(
                                onClick = {
                                    pointerMode = if (pointerMode == ViewerPointerMode.RIGHT_CLICK) {
                                        ViewerPointerMode.DIRECT_TOUCH
                                    } else {
                                        ViewerPointerMode.RIGHT_CLICK
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("x11_right_click_toggle"),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                border = BorderStroke(1.dp, if (pointerMode == ViewerPointerMode.RIGHT_CLICK) accent else border)
                            ) {
                                Icon(Icons.Default.Mouse, contentDescription = "Pointer Mode", tint = if (pointerMode == ViewerPointerMode.RIGHT_CLICK) accent else Color(0xFFCBD5E1), modifier = Modifier.size(16.dp))
                            }
                            OutlinedButton(
                                onClick = { showKeyboardBar = !showKeyboardBar },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("x11_keyboard_toggle"),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                border = BorderStroke(1.dp, if (showKeyboardBar) accent else border)
                            ) {
                                Icon(Icons.Default.Keyboard, contentDescription = "Keyboard Input", tint = if (showKeyboardBar) accent else Color(0xFFCBD5E1), modifier = Modifier.size(16.dp))
                            }
                            Button(
                                onClick = onStopAndClose,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("x11_stop_desktop_btn"),
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White)
                            ) {
                                Icon(Icons.Default.StopCircle, contentDescription = "Stop Desktop", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            if (!isPureFs && (
                    session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.INSTALLING_DESKTOP ||
                        session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.STARTING_X11 ||
                        session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.LAUNCHING_SESSION
                    )
            ) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = accent,
                    trackColor = Color(0xFF121821)
                )
            }

            // Live Interactive SNAPVM-X11 Framebuffer Viewport
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black)
                    .onSizeChanged { viewportHostSize = it },
                contentAlignment = Alignment.Center
            ) {
                val bmp = frameBitmap
                val viewportModifier = Modifier.fillMaxSize()

                val curIsPureFs by rememberUpdatedState(isPureFs)
                val curPointerMode by rememberUpdatedState(pointerMode)
                val curResolvedDefaultMode by rememberUpdatedState(resolvedDefaultMode)
                val curTrackpadSensitivity by rememberUpdatedState(trackpadSensitivity)
                val curScreenWidth by rememberUpdatedState(session.screenWidth)
                val curScreenHeight by rememberUpdatedState(session.screenHeight)
                val curIsDragLocked by rememberUpdatedState(isDragLocked)
                val curMapOffsetToX11 by rememberUpdatedState(::mapOffsetToX11)
                val linuxCaptureCallbacks = remember {
                    object : HardwarePointerCaptureCallbacks {
                        override fun getFramebufferSize(): Pair<Int, Int> =
                            curScreenWidth.coerceAtLeast(1) to curScreenHeight.coerceAtLeast(1)

                        override fun onRelativeMove(
                            clampedX: Int,
                            clampedY: Int,
                            scaledDx: Float,
                            scaledDy: Float,
                            primaryButtonMask: Int
                        ) {
                            trackpadCursorX = clampedX.toFloat()
                            trackpadCursorY = clampedY.toFloat()
                            SnapLinuxDesktopSessionManager.injectRelativePointerDelta(
                                dx = scaledDx,
                                dy = scaledDy,
                                buttonMask = primaryButtonMask,
                                clampedX = clampedX,
                                clampedY = clampedY
                            )
                        }

                        override fun onButton(
                            x11Button: Int,
                            pressed: Boolean,
                            clampedX: Int,
                            clampedY: Int,
                            primaryButtonMask: Int
                        ) {
                            if (pressed && x11Button in 1..3) {
                                activeClickFlashMask = when (x11Button) {
                                    1 -> 1
                                    2 -> 2
                                    else -> 4
                                }
                            }
                            SnapLinuxDesktopSessionManager.injectX11Button(
                                x11Button = x11Button,
                                pressed = pressed,
                                x = clampedX,
                                y = clampedY
                            )
                        }

                        override fun onScroll(
                            verticalSteps: Int,
                            horizontalSteps: Int,
                            clampedX: Int,
                            clampedY: Int
                        ) {
                            SnapLinuxDesktopSessionManager.injectScrollWheel(
                                x = clampedX,
                                y = clampedY,
                                verticalSteps = verticalSteps,
                                horizontalSteps = horizontalSteps
                            )
                        }

                        override fun onReleaseAllButtons(
                            releasedButtons: List<Int>,
                            clampedX: Int,
                            clampedY: Int
                        ) {
                            SnapLinuxDesktopSessionManager.releaseAllPointerButtons()
                        }

                        override fun onCaptureStateChanged(captured: Boolean) {
                            isMouseCaptured = captured
                        }
                    }
                }

                Box(
                    modifier = viewportModifier
                        .onSizeChanged { canvasSize = it }
                        .pointerInput(Unit) {
                            // Single stable unified pointer handler (never restarts mid-drag on resize/mode toggle):
                            // - Hardware Mouse (PointerType.Mouse): 1:1 hover, Left/Middle/Right buttons, drag & wheel scroll
                            // - 1-finger tap (< 18dp & < 450ms) -> Left Click (or Right Click in RIGHT_CLICK mode)
                            // - 1-finger long-press (>= 420ms stationary) -> Right Click (Button 3)
                            // - 1-finger drag -> Precision Trackpad cursor (with double-tap-drag left-hold) or Direct Touch drag
                            // - 2-finger tap -> Right Click (Button 3)
                            // - 2-finger drag -> Smooth X11 Scroll Wheel (Button 4-7)
                            // - 3-finger tap or Pure Fullscreen top-edge swipe down -> Pure Fullscreen Quick Menu
                            val densityPx = density.coerceAtLeast(1f)
                            val tapSlopPx = (18f * densityPx).coerceAtLeast(24f)
                            val trackpadDragSlopPx = (7f * densityPx).coerceAtLeast(10f)
                            val directDragSlopPx = (11.5f * densityPx).coerceAtLeast(18f)
                            val doubleTapSnapRadiusPx = (36f * densityPx).coerceAtLeast(48f)
                            val twoFingerTapSlopPx = (22f * densityPx).coerceAtLeast(28f)
                            val topEdgeZonePx = (24f * densityPx).coerceAtLeast(36f)
                            val topEdgeSwipeTriggerPx = (48f * densityPx).coerceAtLeast(72f)

                            awaitPointerEventScope {
                                var edgeSwipeStartY = -1f
                                var multiTouchActive = false
                                var twoFingerActive = false
                                var twoFingerMovedPx = 0f
                                var scrollAccumX = 0f
                                var scrollAccumY = 0f
                                var prevMidX = 0f
                                var prevMidY = 0f

                                // Single-finger gesture tracking
                                var activeSingleId: Long? = null
                                var singleDownMs = 0L
                                var singleStartX = 0f
                                var singleStartY = 0f
                                var singlePrevX = 0f
                                var singlePrevY = 0f
                                var singleTotalTravelPx = 0f
                                var singleDragging = false
                                var singleLongPressFired = false
                                var lastDirectTapMs = 0L
                                var lastDirectTapScreenX = 0f
                                var lastDirectTapScreenY = 0f
                                var lastDirectTapX11X = 0
                                var lastDirectTapX11Y = 0
                                var lastMouseButtonsMask = 0

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val firstChange = event.changes.firstOrNull()
                                    val isMouseEvent = firstChange?.type == PointerType.Mouse

                                    // Dedicated Hardware Mouse Path: true 1:1 hover, Left/Middle/Right buttons, drag & wheel
                                    if (isMouseEvent && firstChange != null) {
                                        val (mx, my) = curMapOffsetToX11(firstChange.position.x, firstChange.position.y)
                                        trackpadCursorX = mx.toFloat()
                                        trackpadCursorY = my.toFloat()
                                        if (event.type == PointerEventType.Scroll) {
                                            val delta = firstChange.scrollDelta
                                            val vSteps = when {
                                                delta.y < -0.01f -> (-delta.y).roundToInt().coerceAtLeast(1)
                                                delta.y > 0.01f -> -delta.y.roundToInt().coerceAtLeast(1)
                                                else -> 0
                                            }
                                            val hSteps = when {
                                                delta.x < -0.01f -> (-delta.x).roundToInt().coerceAtLeast(1)
                                                delta.x > 0.01f -> -delta.x.roundToInt().coerceAtLeast(1)
                                                else -> 0
                                            }
                                            SnapLinuxDesktopSessionManager.injectScrollWheel(mx, my, verticalSteps = vSteps, horizontalSteps = hSteps)
                                        } else {
                                            var mask = 0
                                            if (event.buttons.isPrimaryPressed) mask = mask or 1
                                            if (event.buttons.isTertiaryPressed) mask = mask or 2
                                            if (event.buttons.isSecondaryPressed) mask = mask or 4
                                            if (mask != lastMouseButtonsMask || event.type == PointerEventType.Move ||
                                                event.type == PointerEventType.Press || event.type == PointerEventType.Release ||
                                                event.type == PointerEventType.Enter
                                            ) {
                                                SnapLinuxDesktopSessionManager.injectPointerEvent(mx, my, mask)
                                                if (mask != lastMouseButtonsMask && mask != 0) {
                                                    activeClickFlashMask = mask
                                                }
                                                lastMouseButtonsMask = mask
                                            }
                                        }
                                        event.changes.forEach { it.consume() }
                                        continue
                                    }

                                    val pressed = event.changes.filter { it.pressed }
                                    val now = System.currentTimeMillis()
                                    val screenW = curScreenWidth
                                    val screenH = curScreenHeight
                                    val mode = curPointerMode
                                    val dragLocked = curIsDragLocked
                                    val pureFs = curIsPureFs
                                    val sensitivity = curTrackpadSensitivity

                                    when {
                                        pressed.size >= 3 -> {
                                            multiTouchActive = true
                                            twoFingerActive = false
                                            edgeSwipeStartY = -1f
                                            activeSingleId = null
                                            singleDragging = false
                                            if (pureFs) {
                                                SnapLinuxDesktopSessionManager.onPureFullscreenThreeFingerTap()
                                            }
                                            event.changes.forEach { it.consume() }
                                        }
                                        pressed.size == 2 -> {
                                            multiTouchActive = true
                                            edgeSwipeStartY = -1f
                                            if (singleDragging && !dragLocked && (mode != ViewerPointerMode.TRACKPAD || isDoubleTapDragging)) {
                                                isDoubleTapDragging = false
                                                SnapLinuxDesktopSessionManager.injectPointerButtonState(1, false)
                                            }
                                            activeSingleId = null
                                            singleDragging = false
                                            val midX = (pressed[0].position.x + pressed[1].position.x) / 2f
                                            val midY = (pressed[0].position.y + pressed[1].position.y) / 2f
                                            if (!twoFingerActive) {
                                                twoFingerActive = true
                                                twoFingerMovedPx = 0f
                                                scrollAccumX = 0f
                                                scrollAccumY = 0f
                                                prevMidX = midX
                                                prevMidY = midY
                                            } else {
                                                val dx = midX - prevMidX
                                                val dy = midY - prevMidY
                                                prevMidX = midX
                                                prevMidY = midY
                                                twoFingerMovedPx += abs(dx) + abs(dy)
                                                scrollAccumX += dx
                                                scrollAccumY += dy
                                                val out = PureFullscreenGestureEngine.computeScrollSteps(scrollAccumX, scrollAccumY)
                                                scrollAccumX = out.remainingX
                                                scrollAccumY = out.remainingY
                                                if (out.verticalSteps != 0 || out.horizontalSteps != 0) {
                                                    val cx = trackpadCursorX.roundToInt().coerceIn(0, (screenW - 1).coerceAtLeast(0))
                                                    val cy = trackpadCursorY.roundToInt().coerceIn(0, (screenH - 1).coerceAtLeast(0))
                                                    SnapLinuxDesktopSessionManager.injectScrollWheel(
                                                        cx,
                                                        cy,
                                                        verticalSteps = out.verticalSteps,
                                                        horizontalSteps = out.horizontalSteps
                                                    )
                                                }
                                            }
                                            event.changes.forEach { it.consume() }
                                        }
                                        pressed.size == 1 -> {
                                            if (multiTouchActive) {
                                                // Wait for all fingers to lift after a 2/3-finger gesture before accepting a new tap
                                                event.changes.forEach { it.consume() }
                                            } else {
                                                val p = pressed.first()
                                                if (activeSingleId != p.id.value) {
                                                    // New finger down
                                                    activeSingleId = p.id.value
                                                    singleDownMs = now
                                                    singleStartX = p.position.x
                                                    singleStartY = p.position.y
                                                    singlePrevX = p.position.x
                                                    singlePrevY = p.position.y
                                                    singleTotalTravelPx = 0f
                                                    singleDragging = false
                                                    singleLongPressFired = false
                                                    edgeSwipeStartY = if (pureFs && p.position.y <= topEdgeZonePx) p.position.y else -1f
                                                    if (mode == ViewerPointerMode.TRACKPAD &&
                                                        PureFullscreenGestureEngine.isDoubleTapDragStart(lastSingleTapMs, now)
                                                    ) {
                                                        isDoubleTapDragging = true
                                                        SnapLinuxDesktopSessionManager.injectPointerEvent(
                                                            trackpadCursorX.roundToInt().coerceIn(0, (screenW - 1).coerceAtLeast(0)),
                                                            trackpadCursorY.roundToInt().coerceIn(0, (screenH - 1).coerceAtLeast(0)),
                                                            1
                                                        )
                                                    } else {
                                                        isDoubleTapDragging = false
                                                        if (mode == ViewerPointerMode.DIRECT_TOUCH) {
                                                            // Emit hover motion immediately on finger down so GTK3/XFCE menus & buttons prime cleanly
                                                            val (hx, hy) = curMapOffsetToX11(p.position.x, p.position.y)
                                                            trackpadCursorX = hx.toFloat()
                                                            trackpadCursorY = hy.toFloat()
                                                            SnapLinuxDesktopSessionManager.injectPointerEvent(hx, hy, 0)
                                                        }
                                                    }
                                                } else {
                                                    val dx = p.position.x - singlePrevX
                                                    val dy = p.position.y - singlePrevY
                                                    singlePrevX = p.position.x
                                                    singlePrevY = p.position.y
                                                    singleTotalTravelPx += abs(dx) + abs(dy)
                                                    val distFromStart = hypot(
                                                        (p.position.x - singleStartX).toDouble(),
                                                        (p.position.y - singleStartY).toDouble()
                                                    ).toFloat()

                                                    // Top-edge swipe down in Pure Fullscreen opens Quick Menu
                                                    val activeDragSlopPx = if (mode == ViewerPointerMode.DIRECT_TOUCH) directDragSlopPx else trackpadDragSlopPx
                                                    if (pureFs && edgeSwipeStartY >= 0f && (p.position.y - edgeSwipeStartY) > topEdgeSwipeTriggerPx) {
                                                        edgeSwipeStartY = -1f
                                                        singleDragging = true
                                                        singleLongPressFired = true
                                                        SnapLinuxDesktopSessionManager.onPureFullscreenThreeFingerTap()
                                                    } else if (!singleLongPressFired && !singleDragging &&
                                                        distFromStart < tapSlopPx && (now - singleDownMs) >= 420L &&
                                                        !isDoubleTapDragging
                                                    ) {
                                                        // Stationary long-press -> Right Click
                                                        singleLongPressFired = true
                                                        val (rx, ry) = if (mode == ViewerPointerMode.TRACKPAD) {
                                                            trackpadCursorX.roundToInt().coerceIn(0, (screenW - 1).coerceAtLeast(0)) to
                                                                trackpadCursorY.roundToInt().coerceIn(0, (screenH - 1).coerceAtLeast(0))
                                                        } else {
                                                            curMapOffsetToX11(p.position.x, p.position.y)
                                                        }
                                                        SnapLinuxDesktopSessionManager.injectPointerClick(rx, ry, 4)
                                                        activeClickFlashMask = 4
                                                    } else if (!singleLongPressFired && (singleDragging || distFromStart >= activeDragSlopPx)) {
                                                        if (!singleDragging) {
                                                            singleDragging = true
                                                            if (mode != ViewerPointerMode.TRACKPAD) {
                                                                val (mx, my) = curMapOffsetToX11(singleStartX, singleStartY)
                                                                trackpadCursorX = mx.toFloat()
                                                                trackpadCursorY = my.toFloat()
                                                                SnapLinuxDesktopSessionManager.injectPointerEvent(mx, my, 1)
                                                            }
                                                        }
                                                        if (mode == ViewerPointerMode.TRACKPAD) {
                                                            val moved = PureFullscreenGestureEngine.computeTrackpadMove(
                                                                currentX = trackpadCursorX,
                                                                currentY = trackpadCursorY,
                                                                deltaPxX = dx,
                                                                deltaPxY = dy,
                                                                screenWidth = screenW,
                                                                screenHeight = screenH,
                                                                sensitivity = sensitivity
                                                            )
                                                            trackpadCursorX = moved.nextX
                                                            trackpadCursorY = moved.nextY
                                                            SnapLinuxDesktopSessionManager.injectPointerEvent(
                                                                moved.intX,
                                                                moved.intY,
                                                                if (isDoubleTapDragging || dragLocked) 1 else 0
                                                            )
                                                        } else {
                                                            val (mx, my) = curMapOffsetToX11(p.position.x, p.position.y)
                                                            trackpadCursorX = mx.toFloat()
                                                            trackpadCursorY = my.toFloat()
                                                            SnapLinuxDesktopSessionManager.injectPointerEvent(mx, my, 1)
                                                        }
                                                    }
                                                }
                                                p.consume()
                                            }
                                        }
                                        pressed.isEmpty() -> {
                                            if (twoFingerActive && twoFingerMovedPx < twoFingerTapSlopPx) {
                                                // 2-finger tap = Right Click at cursor
                                                val cx = trackpadCursorX.roundToInt().coerceIn(0, (screenW - 1).coerceAtLeast(0))
                                                val cy = trackpadCursorY.roundToInt().coerceAtLeast(0).coerceIn(0, (screenH - 1).coerceAtLeast(0))
                                                SnapLinuxDesktopSessionManager.injectPointerClick(cx, cy, 4)
                                                activeClickFlashMask = 4
                                            } else if (activeSingleId != null && !multiTouchActive) {
                                                val releaseChange = event.changes.firstOrNull { it.id.value == activeSingleId }
                                                    ?: event.changes.firstOrNull()
                                                val releaseX = releaseChange?.position?.x ?: singlePrevX
                                                val releaseY = releaseChange?.position?.y ?: singlePrevY
                                                val totalDist = hypot(
                                                    (releaseX - singleStartX).toDouble(),
                                                    (releaseY - singleStartY).toDouble()
                                                ).toFloat()
                                                val elapsedMs = now - singleDownMs

                                                if (isDoubleTapDragging || (singleDragging && mode != ViewerPointerMode.TRACKPAD)) {
                                                    if (!dragLocked) {
                                                        isDoubleTapDragging = false
                                                        SnapLinuxDesktopSessionManager.injectPointerButtonState(1, false)
                                                    }
                                                } else if (!singleLongPressFired && totalDist < tapSlopPx && elapsedMs < 450L) {
                                                    // Clean single tap!
                                                    val (tx, ty) = if (mode == ViewerPointerMode.TRACKPAD) {
                                                        trackpadCursorX.roundToInt().coerceIn(0, (screenW - 1).coerceAtLeast(0)) to
                                                            trackpadCursorY.roundToInt().coerceIn(0, (screenH - 1).coerceAtLeast(0))
                                                    } else {
                                                        val rawMapped = curMapOffsetToX11(releaseX, releaseY)
                                                        val tapDist = hypot(
                                                            (releaseX - lastDirectTapScreenX).toDouble(),
                                                            (releaseY - lastDirectTapScreenY).toDouble()
                                                        ).toFloat()
                                                        val isQuickDoubleTap = (now - lastDirectTapMs) in 1L..420L &&
                                                            tapDist <= doubleTapSnapRadiusPx
                                                        val snapped = if (isQuickDoubleTap) {
                                                            lastDirectTapX11X.coerceIn(0, (screenW - 1).coerceAtLeast(0)) to
                                                                lastDirectTapX11Y.coerceIn(0, (screenH - 1).coerceAtLeast(0))
                                                        } else {
                                                            rawMapped
                                                        }
                                                        lastDirectTapMs = now
                                                        lastDirectTapScreenX = releaseX
                                                        lastDirectTapScreenY = releaseY
                                                        lastDirectTapX11X = snapped.first
                                                        lastDirectTapX11Y = snapped.second
                                                        trackpadCursorX = snapped.first.toFloat()
                                                        trackpadCursorY = snapped.second.toFloat()
                                                        snapped
                                                    }
                                                    val mask = if (mode == ViewerPointerMode.RIGHT_CLICK) 4 else 1
                                                    SnapLinuxDesktopSessionManager.injectPointerClick(
                                                        tx,
                                                        ty,
                                                        mask,
                                                        settleMs = if (mode == ViewerPointerMode.DIRECT_TOUCH) 10L else 16L,
                                                        holdMs = if (mode == ViewerPointerMode.DIRECT_TOUCH) 22L else 24L
                                                    )
                                                    activeClickFlashMask = mask
                                                    lastSingleTapMs = now
                                                    if (mode == ViewerPointerMode.RIGHT_CLICK) {
                                                        pointerMode = curResolvedDefaultMode
                                                    }
                                                }
                                            }
                                            activeSingleId = null
                                            singleDragging = false
                                            singleLongPressFired = false
                                            multiTouchActive = false
                                            twoFingerActive = false
                                            edgeSwipeStartY = -1f
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                }
                            }
                        }
                        .testTag("snaplinux_x11_framebuffer_canvas")
                ) {
                    if (xServer != null || vncClient != null) {
                        val nativeScaling = resolveActiveScalingMode()
                        val liveButtonMask = activeClickFlashMask or (if (isDoubleTapDragging || isDragLocked) 1 else 0)
                        SnapLinuxLiveFramebufferCanvas(
                            xServer = xServer,
                            vncClient = vncClient,
                            scalingMode = nativeScaling,
                            upscalerMode = upscalerMode,
                            showPrecisionCursor = pointerMode == ViewerPointerMode.TRACKPAD || isDragLocked,
                            cursorX = trackpadCursorX,
                            cursorY = trackpadCursorY,
                            isDragging = isDoubleTapDragging || isDragLocked,
                            buttonMask = liveButtonMask,
                            accentColor = accent,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("snaplinux_native_surface_view")
                        )
                        PointerCaptureOverlayLayer(
                            captureEnabled = capturePhysicalMouse,
                            sensitivity = trackpadSensitivity,
                            callbacks = linuxCaptureCallbacks,
                            onHostViewReady = { host ->
                                linuxCaptureOverlayRef = host
                                if (host != null && !isMouseCaptured) {
                                    host.captureController.syncCursor(trackpadCursorX, trackpadCursorY)
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            testTag = "snaplinux_pointer_capture_overlay"
                        )
                    } else if (bmp != null) {
                        val imgBmp = remember(bmp, frameTick) { bmp.asImageBitmap() }
                        Image(
                            bitmap = imgBmp,
                            contentDescription = "Live SnapLinux X11 Desktop",
                            contentScale = when (session.scalingMode) {
                                SnapLinuxContainerConfigStore.DisplayScalingMode.FILL_SCREEN -> ContentScale.FillBounds
                                SnapLinuxContainerConfigStore.DisplayScalingMode.PIXEL_PERFECT -> ContentScale.Fit
                                SnapLinuxContainerConfigStore.DisplayScalingMode.ASPECT_FIT -> ContentScale.Fit
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = if (session.activeDisplayBackend == SnapLinuxContainerConfigStore.LinuxDisplayBackend.XORG_NATIVE_VNC) {
                                    "X.Org Native (DISPLAY=:${session.displayNumber} • RFB ${session.vncPort} • ${session.screenWidth}×${session.screenHeight})"
                                } else {
                                    "SNAPVM-X11 (DISPLAY=127.0.0.1:${session.displayNumber} • ${session.screenWidth}×${session.screenHeight})"
                                },
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = accent,
                                fontSize = 14.sp
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = session.statusMessage,
                                color = Color(0xFFCBD5E1),
                                fontSize = 12.sp
                            )
                        }
                    }
                    PointerCaptureHintPill(
                        isCaptured = isMouseCaptured,
                        accentColor = accent,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp),
                        testTag = "snaplinux_pointer_capture_hint_pill"
                    )
                }

                // Toggleable Translucent Virtual Gamepad & Macro Overlay (auto-collapses on external monitor)
                if (showGamepadOverlay &&
                    !extDisplayState.touchOverlayAutoCollapsed &&
                    !SnapLinuxDesktopSessionManager.shouldShowBootSplash(session)
                ) {
                    SnapLinuxVirtualGamepadOverlay(
                        profile = selectedGamepadProfile,
                        xServer = xServer,
                        vncClient = vncClient
                    )
                }

                // Floating SnapOsHudPillOverlay (windowed mode ONLY — 100% hidden in Pure Fullscreen)
                if (showHudPill && !isPureFs) {
                    SnapOsHudPillOverlay(
                        themeId = activeThemeId,
                        powerProfile = activePowerProfile,
                        onOpenSpotlight = onOpenSpotlight,
                        onCyclePowerProfile = onCyclePowerProfile,
                        onPanicStop = onStopAndClose,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp)
                    )
                }

                // Live GPU, FPS & Thermal Performance HUD (draggable & collapsible, windowed mode)
                if (session.showLivePerfHud &&
                    !isPureFs &&
                    !SnapLinuxDesktopSessionManager.shouldShowBootSplash(session) &&
                    (xServer != null || vncClient != null)
                ) {
                    val gpuLabel = when {
                        session.safeModeActive -> "llvmpipe"
                        else -> session.activeConfig?.gpuBackend?.label?.substringBefore(" (") ?: "Auto GPU"
                    }
                    val livePerf = if (vncClient != null) {
                        val vncFps by vncClient.currentFps.collectAsState()
                        WineLivePerfMetrics(
                            fps = vncFps.toFloat(),
                            frameTimeMs = if (vncFps > 0) 1000f / vncFps else 0f,
                            totalFrames = vncClient.totalFrames,
                            width = session.screenWidth,
                            height = session.screenHeight,
                            mappedWindows = 1,
                            xRenderActive = true,
                            shmActive = true
                        )
                    } else {
                        xServer!!.livePerfMetrics.collectAsState().value
                    }
                    SnapLinuxLivePerfHud(
                        perfMetrics = livePerf,
                        gpuBackendLabel = if (vncClient != null) "X.Org Native • $gpuLabel" else gpuLabel,
                        screenWidth = session.screenWidth,
                        screenHeight = session.screenHeight,
                        onDismiss = { SnapLinuxDesktopSessionManager.setShowLivePerfHud(false) },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 36.dp)
                    )
                }

                // Draggable Floating Touch Control Dock with Live X11 Window Switcher (auto-collapses on external monitor)
                if (!isPureFs &&
                    !extDisplayState.touchOverlayAutoCollapsed &&
                    !SnapLinuxDesktopSessionManager.shouldShowBootSplash(session)
                ) {
                    val openWins = xServer?.mappedWindows?.collectAsState()?.value.orEmpty()
                    SnapLinuxTouchControlDock(
                        isTrackpadMode = pointerMode == ViewerPointerMode.TRACKPAD,
                        autoFitEnabled = session.autoFitOrientation,
                        showPerfHud = session.showLivePerfHud,
                        openWindows = openWins,
                        isPortrait = session.screenHeight > session.screenWidth,
                        onToggleTrackpadMode = {
                            pointerMode = if (pointerMode == ViewerPointerMode.TRACKPAD) {
                                ViewerPointerMode.DIRECT_TOUCH
                            } else {
                                ViewerPointerMode.TRACKPAD
                            }
                            viewerToast = "Input Mode: ${pointerMode.label}"
                        },
                        onInstantRightClick = {
                            val cx = trackpadCursorX.roundToInt().coerceIn(0, (session.screenWidth - 1).coerceAtLeast(0))
                            val cy = trackpadCursorY.roundToInt().coerceIn(0, (session.screenHeight - 1).coerceAtLeast(0))
                            SnapLinuxDesktopSessionManager.injectPointerClick(cx, cy, 4)
                            haptics.performKeyClick()
                        },
                        onToggleKeyboard = { showKeyboardBar = !showKeyboardBar },
                        onOpenClipboardBridge = { activeBridgeTab = SnapLinuxBridgeTab.CLIPBOARD },
                        onOpenFileBridge = { activeBridgeTab = SnapLinuxBridgeTab.FILES },
                        onOpenSnapshots = { activeBridgeTab = SnapLinuxBridgeTab.SNAPSHOTS },
                        onToggleAutoFit = {
                            val next = !session.autoFitOrientation
                            SnapLinuxDesktopSessionManager.setAutoFitOrientation(next)
                            viewerToast = if (next) "Auto-Fit Portrait & Landscape: ON" else "Auto-Fit: OFF (Fixed Resolution)"
                        },
                        onTogglePerfHud = {
                            SnapLinuxDesktopSessionManager.setShowLivePerfHud(!session.showLivePerfHud)
                        },
                        onFocusWindow = { wid ->
                            SnapLinuxDesktopSessionManager.activeXServer?.focusAndRaiseWindow(wid)
                            haptics.performKeyClick()
                        },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 12.dp, bottom = 14.dp)
                    )
                }

                // Draggable Mouse Control Puck in Pure Fullscreen Mode (always accessible, movable anywhere)
                if (isPureFs &&
                    !session.isPureFullscreenQuickMenuOpen &&
                    !SnapLinuxDesktopSessionManager.shouldShowBootSplash(session)
                ) {
                    FullscreenDraggableMousePuck(
                        isTrackpadMode = pointerMode == ViewerPointerMode.TRACKPAD,
                        isDragLocked = isDragLocked,
                        maxWidthPx = viewportHostSize.width.toFloat().coerceAtLeast(320f),
                        maxHeightPx = viewportHostSize.height.toFloat().coerceAtLeast(240f),
                        accentColor = accent,
                        secondaryColor = secondary,
                        onToggleTrackpadMode = {
                            if (isDragLocked) {
                                isDragLocked = false
                                SnapLinuxDesktopSessionManager.injectPointerButtonState(1, false)
                            }
                            pointerMode = if (pointerMode == ViewerPointerMode.TRACKPAD) {
                                ViewerPointerMode.DIRECT_TOUCH
                            } else {
                                ViewerPointerMode.TRACKPAD
                            }
                            haptics.performKeyClick()
                        },
                        onLeftClick = {
                            val cx = trackpadCursorX.roundToInt().coerceIn(0, (session.screenWidth - 1).coerceAtLeast(0))
                            val cy = trackpadCursorY.roundToInt().coerceIn(0, (session.screenHeight - 1).coerceAtLeast(0))
                            SnapLinuxDesktopSessionManager.injectPointerClick(cx, cy, 1)
                            activeClickFlashMask = 1
                            haptics.performKeyClick()
                        },
                        onRightClick = {
                            val cx = trackpadCursorX.roundToInt().coerceIn(0, (session.screenWidth - 1).coerceAtLeast(0))
                            val cy = trackpadCursorY.roundToInt().coerceIn(0, (session.screenHeight - 1).coerceAtLeast(0))
                            SnapLinuxDesktopSessionManager.injectPointerClick(cx, cy, 4)
                            activeClickFlashMask = 4
                            haptics.performKeyClick()
                        },
                        onToggleDragLock = {
                            val next = !isDragLocked
                            isDragLocked = next
                            val cx = trackpadCursorX.roundToInt().coerceIn(0, (session.screenWidth - 1).coerceAtLeast(0))
                            val cy = trackpadCursorY.roundToInt().coerceIn(0, (session.screenHeight - 1).coerceAtLeast(0))
                            SnapLinuxDesktopSessionManager.injectPointerEvent(cx, cy, if (next) 1 else 0)
                            SnapLinuxDesktopSessionManager.injectPointerButtonState(1, next)
                            if (next && pointerMode != ViewerPointerMode.TRACKPAD) {
                                pointerMode = ViewerPointerMode.TRACKPAD
                            }
                            haptics.performKeyClick()
                        },
                        onScrollStep = { steps ->
                            val cx = trackpadCursorX.roundToInt().coerceIn(0, (session.screenWidth - 1).coerceAtLeast(0))
                            val cy = trackpadCursorY.roundToInt().coerceIn(0, (session.screenHeight - 1).coerceAtLeast(0))
                            SnapLinuxDesktopSessionManager.injectScrollWheel(cx, cy, verticalSteps = steps, horizontalSteps = 0)
                            haptics.performKeyClick()
                        },
                        onOpenQuickMenu = {
                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(true)
                        },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(12.dp)
                    )
                }

                // Pure Fullscreen Translucent Quick Menu Overlay — ZERO permanent clutter;
                // summoned ONLY by pressing Android Back, 3-finger tap, or subtle top-edge swipe!
                if (isPureFs && session.isPureFullscreenQuickMenuOpen) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x88000000))
                            .pointerInput(Unit) {
                                detectTapGestures {
                                    SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                }
                            }
                            .testTag("pure_fullscreen_quick_menu"),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            color = Color(0xF0121821),
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.7f)),
                            modifier = Modifier
                                .padding(horizontal = 16.dp, vertical = 24.dp)
                                .widthIn(max = 560.dp)
                                .heightIn(max = 640.dp)
                                .pointerInput(Unit) { detectTapGestures { } }
                        ) {
                            Column(
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(
                                            text = "${session.activeDistroName} • Pure Fullscreen",
                                            color = Color(0xFFF8FAFC),
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${session.screenWidth}×${session.screenHeight} • Press Back or 3-finger tap anytime",
                                            color = Color(0xFF94A3B8),
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false) },
                                        modifier = Modifier.testTag("pure_fs_dismiss_btn")
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Dismiss Quick Menu", tint = Color(0xFF94A3B8))
                                    }
                                }

                                // Live System Monitor Bar (RAM / Battery Temp / Active Display Port)
                                val quickTelemetry = remember(session.isPureFullscreenQuickMenuOpen) {
                                    com.ruralerides.snapvm.engine.SnapPowerAndStorageSuiteEngine.readLivePowerTelemetry(context)
                                }
                                Surface(
                                    color = Color(0xFF0A0F16),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, Color(0xFF1F2937)),
                                    modifier = Modifier.fillMaxWidth().testTag("pure_fs_monitor_bar")
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "BAT ${quickTelemetry.batteryPercent}% • ${quickTelemetry.batteryTempC?.let { "%.1f°C".format(java.util.Locale.US, it) } ?: "—"}",
                                            color = if ((quickTelemetry.batteryTempC ?: 0f) >= 43f) Color(0xFFF59E0B) else Color(0xFF22C55E),
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "DISP :${session.displayNumber} • TCP ${6000 + session.displayNumber}",
                                            color = accent,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "${quickTelemetry.powerWatts?.let { "%.1fW".format(java.util.Locale.US, it) } ?: "—"}",
                                            color = Color(0xFFCBD5E1),
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { SnapLinuxDesktopSessionManager.setFullscreen(false) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_exit_btn"),
                                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                    ) {
                                        Icon(Icons.Default.FullscreenExit, contentDescription = "Exit Fullscreen", modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Exit Fullscreen", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val entries = ViewerPointerMode.entries
                                            pointerMode = entries[(entries.indexOf(pointerMode) + 1) % entries.size]
                                            viewerToast = "Input Mode: ${pointerMode.label}"
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_input_mode_btn")
                                    ) {
                                        Icon(Icons.Default.Mouse, contentDescription = "Switch Input Mode", tint = secondary, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Input: ${pointerMode.label}", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            showKeyboardBar = !showKeyboardBar
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_keyboard_btn")
                                    ) {
                                        Icon(Icons.Default.Keyboard, contentDescription = "Virtual Keyboard", tint = Color(0xFFE2E8F0), modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Keyboard", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                            onOpenShell()
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_shell_btn")
                                    ) {
                                        Icon(Icons.Default.Terminal, contentDescription = "Floating SnapShell", tint = Color(0xFFE2E8F0), modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("SnapShell", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                            showWatchVideoDialog = true
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_watch_video_btn")
                                    ) {
                                        Icon(Icons.Default.PlayCircle, contentDescription = "Watch Video", tint = accent, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Watch Video", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                            showOptionsDrawer = true
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_options_btn")
                                    ) {
                                        Icon(Icons.Default.Tune, contentDescription = "Options & Configure", tint = secondary, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Options / Configure", fontSize = 12.sp)
                                    }
                                    val focusState by com.ruralerides.snapvm.engine.SnapResourceFocusEngine.state.collectAsState()
                                    OutlinedButton(
                                        onClick = {
                                            val hostAct = context.findActivity()
                                            if (focusState.isBoostActive) {
                                                com.ruralerides.snapvm.engine.SnapResourceFocusEngine.releaseFocus(context, hostAct)
                                                viewerToast = "Resource Focus released"
                                            } else {
                                                val updated = com.ruralerides.snapvm.engine.SnapResourceFocusEngine.engageFocus(context, hostAct)
                                                viewerToast = updated.statusSummary
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_resource_focus_btn")
                                    ) {
                                        Icon(Icons.Default.Shield, contentDescription = "Toggle Resource Focus", tint = if (focusState.isBoostActive) Color(0xFF22C55E) else accent, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            if (focusState.isBoostActive) "Focus: ON (${focusState.thermalLevel.label})" else "Resource Focus",
                                            fontSize = 12.sp
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            showGamepadOverlay = !showGamepadOverlay
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_gamepad_btn")
                                    ) {
                                        Icon(Icons.Default.SportsEsports, contentDescription = "Gamepad Overlay", tint = if (showGamepadOverlay) secondary else accent, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (showGamepadOverlay) "Gamepad: ON" else "Gamepad Overlay", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                            activeBridgeTab = SnapLinuxBridgeTab.CLIPBOARD
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_bridge_btn")
                                    ) {
                                        Icon(Icons.Default.ContentPaste, contentDescription = "Clipboard & Files", tint = accent, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Clipboard & Files", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                            activeBridgeTab = SnapLinuxBridgeTab.SNAPSHOTS
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_snapshots_btn")
                                    ) {
                                        Text("Fast Checkpoints", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val next = !session.autoFitOrientation
                                            SnapLinuxDesktopSessionManager.setAutoFitOrientation(next)
                                            viewerToast = if (next) "Auto-Fit Orientation: ON" else "Auto-Fit Orientation: OFF"
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_autofit_btn")
                                    ) {
                                        Text(if (session.autoFitOrientation) "Auto-Fit: ON" else "Auto-Fit: OFF", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            orientationLocked = !orientationLocked
                                            viewerToast = if (orientationLocked) "Orientation Locked" else "Orientation Unlocked"
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_orientation_lock_btn")
                                    ) {
                                        Text(if (orientationLocked) "Lock Rotate: ON" else "Lock Rotate: OFF", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                            captureScreenshot()
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_screenshot_btn")
                                    ) {
                                        Icon(Icons.Default.CameraAlt, contentDescription = "Screenshot", tint = accent, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Screenshot", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                            onEnterPipMode()
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_pip_btn")
                                    ) {
                                        Text("PiP Window", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            gyroEnabled = !gyroEnabled
                                            haptics.performGamepadTrigger(heavy = false)
                                            viewerToast = "Gyro Aim: ${if (gyroEnabled) "ON" else "OFF"}"
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_gyro_btn")
                                    ) {
                                        Text(if (gyroEnabled) "Gyro: ON" else "Gyro Aim", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            showRadialWheel = !showRadialWheel
                                            haptics.performKeyClick()
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_radial_btn")
                                    ) {
                                        Text("Radial Wheel", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val modes = SnapInputAndDisplayShaderEngine.UpscalerMode.entries
                                            upscalerMode = modes[(modes.indexOf(upscalerMode) + 1) % modes.size]
                                            haptics.performKeyClick()
                                            viewerToast = "Shader: ${upscalerMode.label}"
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_upscaler_btn")
                                    ) {
                                        Text(upscalerMode.label, fontSize = 12.sp)
                                    }
                                    session.activeContainerId?.let { cid ->
                                        SnapAdvancedLogsBadgeButton(
                                            scope = SnapLinuxContainerLogStore.TargetScope.LINUX,
                                            ownerId = cid,
                                            onClick = {
                                                SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                                showAdvancedLogsSheet = true
                                            }
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                            onStopAndClose()
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("pure_fs_stop_btn"),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White)
                                    ) {
                                        Icon(Icons.Default.StopCircle, contentDescription = "Stop Session", modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Stop Session", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                SnapMultiSessionSwitcherStrip(
                                    currentSessionKey = session.activeContainerId?.let { "LINUX:$it" },
                                    onSelectSession = {
                                        SnapLinuxDesktopSessionManager.setPureFullscreenQuickMenuOpen(false)
                                    }
                                )
                                Spacer(Modifier.height(6.dp))
                                SnapPerEngineAudioMixerCard()
                            }
                        }
                    }
                }

                if (showRadialWheel) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x66000000))
                            .pointerInput(Unit) { detectTapGestures { showRadialWheel = false } }
                            .testTag("snap_radial_wheel_overlay"),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            color = Color(0xEC0B1220),
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, accent)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Quick Radial Wheel (8-Slot)", color = accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Spacer(Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SnapInputAndDisplayShaderEngine.DEFAULT_RADIAL_WHEEL.forEach { slot ->
                                        OutlinedButton(
                                            onClick = {
                                                haptics.performGamepadTrigger(heavy = false)
                                                showRadialWheel = false
                                                when (slot.commandOrKey) {
                                                    "F5" -> {
                                                        SnapLinuxDesktopSessionManager.injectKeyEvent(0xFFC2, true)
                                                        SnapLinuxDesktopSessionManager.injectKeyEvent(0xFFC2, false)
                                                    }
                                                    "F9" -> {
                                                        SnapLinuxDesktopSessionManager.injectKeyEvent(0xFFC6, true)
                                                        SnapLinuxDesktopSessionManager.injectKeyEvent(0xFFC6, false)
                                                    }
                                                    "IME_TOGGLE" -> showKeyboardBar = !showKeyboardBar
                                                    "UPSCALER_CAS" -> {
                                                        upscalerMode = if (upscalerMode == SnapInputAndDisplayShaderEngine.UpscalerMode.CAS_SHARP) {
                                                            SnapInputAndDisplayShaderEngine.UpscalerMode.NATIVE_1_1
                                                        } else {
                                                            SnapInputAndDisplayShaderEngine.UpscalerMode.CAS_SHARP
                                                        }
                                                        viewerToast = "Shader: ${upscalerMode.label}"
                                                    }
                                                    "ALT_TAB" -> {
                                                        SnapLinuxDesktopSessionManager.injectKeyEvent(0xFFE9, true)
                                                        SnapLinuxDesktopSessionManager.injectKeyEvent(0xFF09, true)
                                                        SnapLinuxDesktopSessionManager.injectKeyEvent(0xFF09, false)
                                                        SnapLinuxDesktopSessionManager.injectKeyEvent(0xFFE9, false)
                                                    }
                                                    "HUD_TOGGLE" -> {
                                                        SnapLinuxDesktopSessionManager.setShowLivePerfHud(!session.showLivePerfHud)
                                                    }
                                                    "AUDIO_MUTE" -> {
                                                        val curMuted = WineAudioBridgeServer.mixerState.value.linuxMuted
                                                        WineAudioBridgeServer.setEngineMuted(SnapDisplayPortPool.EngineKind.LINUX, !curMuted)
                                                        viewerToast = if (!curMuted) "Linux Audio: Muted" else "Linux Audio: Unmuted"
                                                    }
                                                    "SCREENSHOT" -> captureScreenshot()
                                                    else -> viewerToast = "${slot.label} triggered"
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("radial_slot_${slot.index}")
                                        ) {
                                            Text(slot.label, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (showAdvancedLogsSheet && session.activeContainerId != null) {
                    SnapAdvancedLogsSheet(
                        scope = SnapLinuxContainerLogStore.TargetScope.LINUX,
                        ownerId = session.activeContainerId.orEmpty(),
                        displayTitle = session.activeDistroName.ifBlank { "SnapLinux" },
                        onDismiss = { showAdvancedLogsSheet = false },
                        onExecuteAutoFix = { action ->
                            when (action) {
                                SnapLinuxContainerLogStore.AutoFixActionId.BOOT_SAFE_MODE -> {
                                    showAdvancedLogsSheet = false
                                    SnapLinuxDesktopSessionManager.toggleSafeMode(context)
                                }
                                SnapLinuxContainerLogStore.AutoFixActionId.REPAIR_CONTAINER -> {
                                    showAdvancedLogsSheet = false
                                    SnapLinuxDesktopSessionManager.repairAptAndRetry(context)
                                }
                                SnapLinuxContainerLogStore.AutoFixActionId.ADVANCE_X11_DISPLAY -> {
                                    showAdvancedLogsSheet = false
                                    SnapLinuxDesktopSessionManager.restartActiveSession(context)
                                }
                                else -> {
                                    viewerToast = "Action '${action.label}' queued from container settings."
                                }
                            }
                        },
                        onAskSnapAi = {
                            showAdvancedLogsSheet = false
                            SnapLinuxDesktopSessionManager.requestSnapAiCrashDiagnosis(context)
                        }
                    )
                }

                // Ephemeral viewer status toast
                viewerToast?.let { msg ->
                    Surface(
                        color = Color(0xEB0B0F14),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, secondary),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(12.dp)
                    ) {
                        Text(
                            text = msg,
                            color = Color(0xFFF8FAFC),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Optional Keyboard Input Bar for X11 KeySym Injection
            if (showKeyboardBar) {
                Surface(color = surfaceBg, border = BorderStroke(1.dp, border), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = keyboardText,
                            onValueChange = { keyboardText = it },
                            label = { Text("Type text...", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = {
                                if (keyboardText.isNotEmpty()) {
                                    sendTypedTextToX11(keyboardText, sendEnter = true)
                                    keyboardText = ""
                                }
                            }),
                            modifier = Modifier.weight(1f).testTag("x11_keyboard_input")
                        )
                        Button(
                            onClick = {
                                sendTypedTextToX11(keyboardText, sendEnter = true)
                                keyboardText = ""
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("x11_keyboard_send_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send Keys", modifier = Modifier.size(18.dp))
                        }
                        OutlinedButton(
                            onClick = onOpenShell,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("x11_open_shell_btn")
                        ) {
                            Text("Shell", fontSize = 12.sp)
                        }
                    }
                }
            }

            // Collapsible Live Boot / Package Install Log Drawer
            if (showLogsDrawer) {
                Surface(
                    color = Color(0xFF06090D),
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .testTag("x11_live_log_drawer")
                ) {
                    LazyColumn(
                        state = logListState,
                        contentPadding = PaddingValues(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        itemsIndexed(session.logs) { _, line ->
                            Text(
                                text = line,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = if (line.contains("ERROR", ignoreCase = true)) Color(0xFFFCA5A5) else Color(0xFFCBD5E1)
                            )
                        }
                    }
                }
            }
        }

        // Rich In-Viewer Options & Quick-Configure Side Drawer
        if (showOptionsDrawer) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x88000000))
                    .pointerInput(Unit) { detectTapGestures { showOptionsDrawer = false } }
            ) {
                Surface(
                    color = Color(0xFF0E141C),
                    border = BorderStroke(1.dp, border),
                    shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .fillMaxWidth(0.86f)
                        .pointerInput(Unit) { detectTapGestures { } }
                        .testTag("x11_viewer_options_drawer")
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Tune, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Viewer Options & Live Config", fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC), fontSize = 14.sp)
                            }
                            IconButton(onClick = { showOptionsDrawer = false }) {
                                Icon(Icons.Default.Close, contentDescription = "Close Options", tint = Color(0xFFCBD5E1))
                            }
                        }
                        HorizontalDivider(color = border)

                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (session.needsRestartForDisplay) {
                                item {
                                    Surface(
                                        color = secondary.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, secondary),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                "Resolution/DPI saved to config.json",
                                                color = secondary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Button(
                                                onClick = {
                                                    showOptionsDrawer = false
                                                    SnapLinuxDesktopSessionManager.restartActiveSession(context)
                                                },
                                                modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_apply_restart_btn"),
                                                colors = ButtonDefaults.buttonColors(containerColor = secondary, contentColor = Color(0xFF0B0F14))
                                            ) {
                                                Text("Apply & Restart", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }

                            // Display Server Engine (X.Org Native vs Embedded X11)
                            item {
                                Text("Display Server Engine", color = accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Spacer(Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SnapLinuxContainerConfigStore.LinuxDisplayBackend.entries.forEach { backend ->
                                        val active = session.activeDisplayBackend == backend
                                        FilterChip(
                                            selected = active,
                                            onClick = {
                                                if (active) return@FilterChip
                                                val cfg = session.activeConfig ?: return@FilterChip
                                                showOptionsDrawer = false
                                                SnapLinuxDesktopSessionManager.applyLiveConfigUpdate(
                                                    context = context,
                                                    updatedConfig = cfg.copy(displayBackend = backend),
                                                    restartNow = true
                                                )
                                                viewerToast = "Switching to ${backend.label}..."
                                            },
                                            label = { Text(backend.label, fontSize = 11.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_display_backend_${backend.id}")
                                        )
                                    }
                                }
                                Text(
                                    text = session.activeDisplayBackend.subtitle,
                                    color = Color(0xFF94A3B8),
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                                Spacer(Modifier.height(6.dp))
                                val virglBundled = remember(context) {
                                    com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.isBundled(
                                        context.applicationInfo.nativeLibraryDir.orEmpty()
                                    )
                                }
                                val virglActive = remember(session.activeContainerId, session.phase) {
                                    session.activeContainerId?.let {
                                        com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.isRunning("linux_$it")
                                    } == true
                                }
                                val termuxX11Installed = remember(context) {
                                    com.ruralerides.snapvm.engine.TermuxX11Bridge.isInstalled(context)
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0xFF111827),
                                    border = BorderStroke(
                                        1.dp,
                                        if (virglActive || termuxX11Installed) accent.copy(alpha = 0.55f) else border
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = when {
                                                    virglActive -> "3D GPU: VirGL Active (virpipe)"
                                                    virglBundled -> "3D GPU: VirGL Ready (Built-in)"
                                                    else -> "3D GPU: Turnip/Zink or Software"
                                                },
                                                color = if (virglActive) Color(0xFF4ADE80) else Color(0xFFE2E8F0),
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 11.sp
                                            )
                                            Text(
                                                text = if (termuxX11Installed) {
                                                    "Termux:X11 (DRI3 + AHardwareBuffer) installed"
                                                } else {
                                                    "Install Termux:X11 for zero-copy DRI3 3D"
                                                },
                                                color = Color(0xFF94A3B8),
                                                fontSize = 10.sp
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                val (_, msg) = com.ruralerides.snapvm.engine.TermuxX11Bridge.launchOrOpenReleases(context)
                                                viewerToast = msg
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_termux_x11_btn"),
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            border = BorderStroke(1.dp, accent.copy(alpha = 0.7f))
                                        ) {
                                            Text(
                                                text = if (termuxX11Installed) "Open X11" else "Termux:X11",
                                                fontSize = 11.sp,
                                                color = accent,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }

                            // Display & Resolution
                            item {
                                Text("Display Resolution (persists to config.json)", color = accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Spacer(Modifier.height(6.dp))
                                val quickPresets = listOf(
                                    SnapLinuxContainerConfigStore.ResolutionPreset.HD_720P,
                                    SnapLinuxContainerConfigStore.ResolutionPreset.HD_PLUS_900P,
                                    SnapLinuxContainerConfigStore.ResolutionPreset.FHD_1080P,
                                    SnapLinuxContainerConfigStore.ResolutionPreset.ULTRAWIDE_1080P,
                                    SnapLinuxContainerConfigStore.ResolutionPreset.QHD_1440P,
                                    SnapLinuxContainerConfigStore.ResolutionPreset.UWQHD_1440P
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    quickPresets.forEach { preset ->
                                        val active = session.activeConfig?.screenWidth == preset.width &&
                                            session.activeConfig?.screenHeight == preset.height
                                        FilterChip(
                                            selected = active,
                                            onClick = {
                                                val cfg = session.activeConfig ?: return@FilterChip
                                                SnapLinuxDesktopSessionManager.setAutoFitOrientation(false)
                                                SnapLinuxDesktopSessionManager.applyLiveConfigUpdate(
                                                    context = context,
                                                    updatedConfig = cfg.copy(
                                                        resolutionPresetId = preset.id,
                                                        screenWidth = preset.width,
                                                        screenHeight = preset.height
                                                    ),
                                                    restartNow = false
                                                )
                                                SnapLinuxDesktopSessionManager.requestLiveResize(preset.width, preset.height)
                                                viewerToast = "Applied ${preset.width}×${preset.height} live via RANDR (DPI preserved)."
                                            },
                                            label = {
                                                val tagLabel = when (preset) {
                                                    SnapLinuxContainerConfigStore.ResolutionPreset.FHD_1080P -> "16:9 1080p"
                                                    SnapLinuxContainerConfigStore.ResolutionPreset.UWQHD_1440P -> "21:9 3440×1440"
                                                    else -> "${preset.width}×${preset.height}"
                                                }
                                                Text(tagLabel, fontSize = 11.sp)
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_res_${preset.id}")
                                        )
                                    }
                                }

                                Spacer(Modifier.height(8.dp))
                                Text("HiDPI Scale", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SnapLinuxContainerConfigStore.DPI_PRESETS.forEach { (dpiVal, label) ->
                                        FilterChip(
                                            selected = (session.activeConfig?.dpi ?: session.dpi) == dpiVal,
                                            onClick = {
                                                val cfg = session.activeConfig ?: return@FilterChip
                                                SnapLinuxDesktopSessionManager.applyLiveConfigUpdate(
                                                    context = context,
                                                    updatedConfig = cfg.copy(dpi = dpiVal),
                                                    restartNow = false
                                                )
                                                viewerToast = "HiDPI set to $label"
                                            },
                                            label = { Text(label, fontSize = 11.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }

                                Spacer(Modifier.height(8.dp))
                                Text("Display Scaling Mode", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SnapLinuxContainerConfigStore.DisplayScalingMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = session.scalingMode == mode,
                                            onClick = {
                                                SnapLinuxDesktopSessionManager.setScalingMode(context, mode)
                                                viewerToast = "Scaling: ${mode.label}"
                                            },
                                            label = { Text(mode.label, fontSize = 11.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_scale_${mode.id}")
                                        )
                                    }
                                }

                                Spacer(Modifier.height(8.dp))
                                Text("Night Light (Color Temp)", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(6500 to "Off (6500K)", 4500 to "Warm (4500K)", 3500 to "Night (3500K)").forEach { (k, label) ->
                                        FilterChip(
                                            selected = session.nightLightKelvin == k,
                                            onClick = {
                                                SnapLinuxDesktopSessionManager.applyNightLight(context, k)
                                                viewerToast = "Night Light: $label"
                                            },
                                            label = { Text(label, fontSize = 11.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                            }

                            // Live 4-Mode Desktop Layout Switcher
                            item {
                                Text("Live Desktop Layout Switcher", color = secondary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Spacer(Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.entries.forEach { layout ->
                                        FilterChip(
                                            selected = session.desktopLayout == layout,
                                            onClick = {
                                                SnapLinuxDesktopSessionManager.applyLiveDesktopLayout(context, layout)
                                                viewerToast = "Switched panel layout to ${layout.label}"
                                            },
                                            label = { Text(layout.label, fontSize = 11.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_layout_${layout.id}")
                                        )
                                    }
                                }
                            }

                            // Pointer & Input Tools
                            item {
                                Text("Pointer, Input & Tools", color = accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Spacer(Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ViewerPointerMode.entries.forEach { pm ->
                                        FilterChip(
                                            selected = pointerMode == pm,
                                            onClick = { pointerMode = pm },
                                            label = { Text(pm.label, fontSize = 11.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                    FilterChip(
                                        selected = capturePhysicalMouse,
                                        onClick = {
                                            val next = !capturePhysicalMouse
                                            capturePhysicalMouse = next
                                            if (!next) {
                                                linuxSurfaceViewRef?.captureController?.releaseCapture()
                                                linuxCaptureOverlayRef?.captureController?.releaseCapture()
                                            }
                                            viewerToast = if (next) {
                                                "Capture Physical Mouse: ON (click desktop with USB/BT mouse)"
                                            } else {
                                                "Capture Physical Mouse: OFF"
                                            }
                                        },
                                        label = {
                                            Text(
                                                if (capturePhysicalMouse) "Capture Mouse: ON" else "Capture Mouse: OFF",
                                                fontSize = 11.sp
                                            )
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_capture_physical_mouse_chip")
                                    )
                                }
                                if (pointerMode == ViewerPointerMode.TRACKPAD) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = "Trackpad Sensitivity: ${"%.2fx".format(trackpadSensitivity)} (2-finger tap=R-click, 2-finger drag=scroll)",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 10.sp
                                    )
                                    Slider(
                                        value = trackpadSensitivity,
                                        onValueChange = { trackpadSensitivity = it },
                                        valueRange = 0.6f..2.4f,
                                        modifier = Modifier.fillMaxWidth().testTag("viewer_trackpad_sensitivity_slider")
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text("Virtual Gamepad & Macro Overlay (Off by default)", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChip(
                                        selected = showGamepadOverlay,
                                        onClick = { showGamepadOverlay = !showGamepadOverlay },
                                        label = { Text(if (showGamepadOverlay) "Overlay: ON" else "Overlay: OFF", fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_gamepad_toggle_chip")
                                    )
                                    PureFullscreenGestureEngine.BUILTIN_GAMEPAD_PROFILES.forEach { prof ->
                                        FilterChip(
                                            selected = selectedGamepadProfile.id == prof.id,
                                            onClick = {
                                                selectedGamepadProfile = prof
                                                showGamepadOverlay = true
                                                activeContainerDir?.let { dir ->
                                                    PureFullscreenGestureEngine.saveSelectedGamepadProfileId(dir, prof.id)
                                                }
                                                viewerToast = "Gamepad profile: ${prof.name}"
                                            },
                                            label = { Text(prof.name.substringBefore(" ("), fontSize = 11.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            SnapLinuxDesktopSessionManager.toggleFullscreen()
                                            showOptionsDrawer = false
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_drawer_fullscreen_btn")
                                    ) {
                                        Icon(
                                            if (session.isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (session.isFullscreen) "Exit Fullscreen" else "Fullscreen Landscape", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { captureScreenshot(); showOptionsDrawer = false },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_screenshot_btn")
                                    ) {
                                        Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Screenshot", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            showOptionsDrawer = false
                                            showWatchVideoDialog = true
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_watch_video_btn"),
                                        border = BorderStroke(1.dp, accent.copy(alpha = 0.7f))
                                    ) {
                                        Icon(Icons.Default.PlayCircle, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Watch Video", fontSize = 11.sp, color = accent)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            showOptionsDrawer = false
                                            activeBridgeTab = SnapLinuxBridgeTab.CLIPBOARD
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_clipboard_paste_btn")
                                    ) {
                                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Clipboard & Files", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            showOptionsDrawer = false
                                            activeBridgeTab = SnapLinuxBridgeTab.SNAPSHOTS
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_fast_snapshots_btn")
                                    ) {
                                        Text("Fast Checkpoints", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val next = !session.autoFitOrientation
                                            SnapLinuxDesktopSessionManager.setAutoFitOrientation(next)
                                            viewerToast = if (next) "Auto-Fit Portrait & Landscape: ON" else "Auto-Fit: OFF"
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_autofit_toggle_btn")
                                    ) {
                                        Text(if (session.autoFitOrientation) "Auto-Fit: ON" else "Auto-Fit: OFF", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            SnapLinuxDesktopSessionManager.setShowLivePerfHud(!session.showLivePerfHud)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_perf_hud_toggle_btn")
                                    ) {
                                        Text(if (session.showLivePerfHud) "Perf HUD: ON" else "Perf HUD: OFF", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { showLogsDrawer = !showLogsDrawer; showOptionsDrawer = false },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (showLogsDrawer) "Hide Logs" else "Show Logs", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            showOptionsDrawer = false
                                            SnapLinuxDesktopSessionManager.toggleSafeMode(context)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_safe_mode_btn"),
                                        border = BorderStroke(1.dp, if (session.safeModeActive) Color(0xFFEF4444) else border)
                                    ) {
                                        Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (session.safeModeActive) "Safe Mode: ON" else "Safe Mode: OFF", fontSize = 11.sp)
                                    }
                                }
                            }

                            // Container Config & Session Lifecycle
                            item {
                                HorizontalDivider(color = border)
                                Spacer(Modifier.height(8.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            showOptionsDrawer = false
                                            showFullConfigSheet = true
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_edit_full_config_btn"),
                                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                    ) {
                                        Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Edit Full Container Config", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            showOptionsDrawer = false
                                            SnapLinuxDesktopSessionManager.restartActiveSession(context)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_restart_session_btn")
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Restart Session", fontSize = 12.sp)
                                    }
                                    Button(
                                        onClick = {
                                            showOptionsDrawer = false
                                            onStopAndClose()
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White)
                                    ) {
                                        Icon(Icons.Default.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Stop Session", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5-Stage Live Boot Splash (cross-fades out smoothly once first mapped X11 frame arrives)
        AnimatedVisibility(
            visible = SnapLinuxDesktopSessionManager.shouldShowBootSplash(session),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            SnapLinuxBootSplashOverlay(session = session)
        }

        // Early-Crash Watchdog (<15s) & Provisioning Recovery Screen with 7 One-Tap Pills
        if (session.earlyCrashDetected || session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.ERROR) {
            SnapLinuxEarlyCrashRecoveryOverlay(
                session = session,
                onRetryProvision = { SnapLinuxDesktopSessionManager.retryProvision(context) },
                onRepairAptAndRetry = { SnapLinuxDesktopSessionManager.repairAptAndRetry(context) },
                onBootSafeMode = { SnapLinuxDesktopSessionManager.bootSafeModeNow(context) },
                onExplainWithSnapAi = { SnapLinuxDesktopSessionManager.requestSnapAiCrashDiagnosis(context) },
                onOpenSnapShell = onOpenShell,
                onCopyErrorLog = {
                    val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val text = session.logs.takeLast(80).joinToString("\n")
                    clip?.setPrimaryClip(ClipData.newPlainText("SnapLinux Error Log", text))
                    viewerToast = "Copied last ${session.logs.takeLast(80).size} log lines to clipboard."
                },
                onExitToStudio = onStopAndClose
            )
        }

        // Shared Clipboard, SAF SnapShared File Bridge & Fast Checkpoints Sheet
        val openBridgeTab = activeBridgeTab
        if (openBridgeTab != null) {
            SnapLinuxBridgeSheet(
                initialTab = openBridgeTab,
                xServer = xServer,
                vncClient = vncClient,
                containerDir = activeContainerDir,
                autoSyncClipboard = session.autoSyncClipboard,
                onToggleAutoSyncClipboard = { SnapLinuxDesktopSessionManager.setAutoSyncClipboard(it) },
                onDismiss = { activeBridgeTab = null }
            )
        }

        // Full Container Config Sheet launched live from inside the Viewer
        val liveCfg = session.activeConfig
        if (showFullConfigSheet && liveCfg != null) {
            SnapLinuxContainerConfigSheet(
                initialConfig = liveCfg,
                isEditingExisting = true,
                isCurrentlyRunning = session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.RUNNING,
                activeThemeId = activeThemeId,
                onDismiss = { showFullConfigSheet = false },
                onSave = { updated, restartNow ->
                    showFullConfigSheet = false
                    SnapLinuxDesktopSessionManager.applyLiveConfigUpdate(context, updated, restartNow)
                    viewerToast = if (restartNow) "Restarting with updated config..." else "Saved config.json"
                }
            )
        }

        // Watch Video Modal: Android 60fps Hardware Offload + Linux Desktop MPV + Local Video Browser + Codec Installer
        if (showWatchVideoDialog) {
            LaunchedEffect(showWatchVideoDialog, session.activeContainerId) {
                withContext(Dispatchers.IO) {
                    val codecsOk = SnapLinuxDesktopSessionManager.hasVideoCodecsInActiveContainer()
                    val sharedDir = SnapShellEngine.sharedDir(context.filesDir)
                    val found = mutableListOf<Pair<File, String>>()
                    if (sharedDir.isDirectory) {
                        sharedDir.listFiles()
                            ?.filter { SmartMediaOffloadBridge.detectFromLocalFile(it) != null }
                            ?.sortedByDescending { it.lastModified() }
                            ?.take(12)
                            ?.forEach { file -> found.add(file to "/mnt/snap_shared/${file.name}") }
                    }
                    val guestDownloads = activeContainerDir?.let { File(it, "root/Downloads") }
                    if (guestDownloads != null && guestDownloads.isDirectory) {
                        guestDownloads.listFiles()
                            ?.filter { SmartMediaOffloadBridge.detectFromLocalFile(it) != null }
                            ?.sortedByDescending { it.lastModified() }
                            ?.take(12)
                            ?.forEach { file -> found.add(file to "/root/Downloads/${file.name}") }
                    }
                    withContext(Dispatchers.Main) {
                        videoCodecsReady = codecsOk
                        localVideoEntries = found
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xB8000000))
                    .pointerInput(Unit) { detectTapGestures { showWatchVideoDialog = false } }
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = surfaceBg,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp)
                        .pointerInput(Unit) { detectTapGestures { } }
                        .testTag("watch_video_dialog")
                ) {
                    Column(
                        modifier = Modifier
                            .padding(16.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Default.PlayCircle,
                                    contentDescription = "Watch Video",
                                    tint = accent,
                                    modifier = Modifier.size(22.dp)
                                )
                                Column {
                                    Text(
                                        text = "Watch Video",
                                        color = Color(0xFFF8FAFC),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp
                                    )
                                    Text(
                                        text = "60fps Android Hardware Player • Linux MPV • Firefox Codecs",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            IconButton(
                                onClick = { showWatchVideoDialog = false },
                                modifier = Modifier.testTag("watch_video_close_btn")
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Close Watch Video",
                                    tint = Color(0xFFCBD5E1),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = watchVideoUrl,
                                onValueChange = { watchVideoUrl = it },
                                label = { Text("YouTube, Vimeo, Twitch, or video URL", fontSize = 12.sp) },
                                placeholder = { Text("https://www.youtube.com/watch?v=...", fontSize = 12.sp) },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("watch_video_url_input")
                            )
                            OutlinedButton(
                                onClick = {
                                    val clipTxt = runCatching { SnapApiBridgeServer.readClipboardText(context) }.getOrDefault("")
                                    if (clipTxt.isNotBlank()) {
                                        watchVideoUrl = clipTxt.trim()
                                        viewerToast = "Pasted URL from clipboard"
                                    } else {
                                        viewerToast = "Clipboard is empty"
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("watch_video_paste_btn"),
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                border = BorderStroke(1.dp, border)
                            ) {
                                Icon(
                                    Icons.Default.ContentPaste,
                                    contentDescription = "Paste URL from Clipboard",
                                    tint = accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    val url = watchVideoUrl.trim()
                                    if (url.isBlank()) {
                                        viewerToast = "Paste or enter a video URL first."
                                    } else {
                                        val candidate = SmartMediaOffloadBridge.detectFromText(url)
                                            ?: SmartMediaOffloadBridge.OffloadCandidate(
                                                displayTitle = "Video Stream",
                                                targetUri = if (url.startsWith("http://", true) || url.startsWith("https://", true)) url else "https://$url",
                                                isLocalFile = false,
                                                mimeType = "video/*"
                                            )
                                        val res = SmartMediaOffloadBridge.launchInNativePlayer(context, candidate)
                                        if (res.isSuccess) {
                                            detectedClipboardVideo = null
                                            showWatchVideoDialog = false
                                            viewerToast = "Opened in Android 60fps Hardware Player"
                                        } else {
                                            viewerToast = "No Android video player app handled this URL."
                                        }
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("watch_video_android_btn"),
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                            ) {
                                Icon(Icons.Default.PlayCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Play in Android 60fps", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    val url = watchVideoUrl.trim()
                                    if (url.isBlank()) {
                                        viewerToast = "Paste or enter a video URL or file path first."
                                    } else {
                                        SnapLinuxDesktopSessionManager.launchVideoInActiveDesktop(context, url) { ok, msg ->
                                            viewerToast = msg
                                            if (ok) showWatchVideoDialog = false
                                        }
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("watch_video_mpv_btn"),
                                border = BorderStroke(1.dp, secondary.copy(alpha = 0.8f))
                            ) {
                                Icon(Icons.Default.VideoFile, contentDescription = null, tint = secondary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Play in Linux (MPV)", fontSize = 12.sp, color = Color(0xFFF8FAFC))
                            }
                        }

                        HorizontalDivider(color = border)

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Local Videos (SnapShared & /root/Downloads)",
                                color = Color(0xFFE2E8F0),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                            if (localVideoEntries.isEmpty()) {
                                Text(
                                    text = "No .mp4, .mkv, .webm, or .mov files found yet. Import videos via Clipboard & Files into SnapShared or download into /root/Downloads.",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp
                                )
                            } else {
                                localVideoEntries.forEach { (hostFile, guestPath) ->
                                    val sizeMb = String.format(java.util.Locale.US, "%.1f MB", hostFile.length() / (1024.0 * 1024.0))
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xFF111827),
                                        border = BorderStroke(1.dp, border),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.VideoFile,
                                                contentDescription = null,
                                                tint = secondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = hostFile.name,
                                                    color = Color(0xFFF8FAFC),
                                                    fontSize = 12.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "$sizeMb • $guestPath",
                                                    color = Color(0xFF94A3B8),
                                                    fontSize = 10.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val cand = SmartMediaOffloadBridge.detectFromLocalFile(hostFile)
                                                    if (cand != null) {
                                                        val res = SmartMediaOffloadBridge.launchInNativePlayer(context, cand)
                                                        viewerToast = if (res.isSuccess) "Playing ${hostFile.name} at 60fps" else "No Android player available."
                                                        if (res.isSuccess) showWatchVideoDialog = false
                                                    }
                                                },
                                                modifier = Modifier.heightIn(min = 48.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp),
                                                border = BorderStroke(1.dp, accent.copy(alpha = 0.7f))
                                            ) {
                                                Text("60fps", fontSize = 11.sp, color = accent, fontWeight = FontWeight.Bold)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    SnapLinuxDesktopSessionManager.launchVideoInActiveDesktop(context, guestPath) { ok, msg ->
                                                        viewerToast = msg
                                                        if (ok) showWatchVideoDialog = false
                                                    }
                                                },
                                                modifier = Modifier.heightIn(min = 48.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp),
                                                border = BorderStroke(1.dp, border)
                                            ) {
                                                Text("MPV", fontSize = 11.sp, color = Color(0xFFE2E8F0))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = border)

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF111827),
                            border = BorderStroke(
                                1.dp,
                                if (videoCodecsReady) Color(0xFF22C55E).copy(alpha = 0.5f) else Color(0xFFF59E0B).copy(alpha = 0.6f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (videoCodecsReady) {
                                                "Linux Video Codecs: Ready (FFmpeg + MPV)"
                                            } else {
                                                "Linux Video Codecs: Install FFmpeg + MPV"
                                            },
                                            color = if (videoCodecsReady) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.sp
                                        )
                                        Text(
                                            text = if (videoCodecsReady) {
                                                "Firefox YouTube/MP4/VP9/AV1 in-process decoding and MPV desktop playback are configured."
                                            } else {
                                                "Required for Firefox YouTube/MP4 playback and the SnapOS MPV video player."
                                            },
                                            color = Color(0xFF94A3B8),
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                                if (isInstallingVideoCodecs) {
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth(),
                                        color = accent,
                                        trackColor = Color(0xFF1E293B)
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (!isInstallingVideoCodecs) {
                                            isInstallingVideoCodecs = true
                                            SnapLinuxDesktopSessionManager.installVideoCodecsInActiveContainer(context) { ok, msg ->
                                                isInstallingVideoCodecs = false
                                                videoCodecsReady = ok
                                                viewerToast = msg
                                            }
                                        }
                                    },
                                    enabled = !isInstallingVideoCodecs,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("watch_video_install_codecs_btn"),
                                    border = BorderStroke(1.dp, accent.copy(alpha = 0.7f))
                                ) {
                                    Text(
                                        text = if (isInstallingVideoCodecs) {
                                            "Installing FFmpeg + MPV Local Codecs..."
                                        } else if (videoCodecsReady) {
                                            "Repair / Refresh FFmpeg & MPV Codecs"
                                        } else {
                                            "Install FFmpeg + MPV Local Codecs Now"
                                        },
                                        fontSize = 12.sp,
                                        color = accent,
                                        fontWeight = FontWeight.SemiBold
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

/**
 * Isolated HWUI-composited live X11 framebuffer renderer for SnapLinux.
 *
 * Renders straight inside Jetpack Compose's hardware-accelerated `Canvas` using a private
 * double-buffered ARGB_8888 bitmap pair so:
 * 1. It is 100% immune to Android 14–16 / Samsung OneUI `SurfaceView` hole-punching black screens
 *    when hosted under Compose `AnimatedVisibility` boot splashes, opaque backgrounds, or
 *    dynamic system-bar/cutout transitions.
 * 2. Frame updates only invalidate this leaf `Canvas` (zero parent composable recomposition).
 * 3. Initial framebuffer pixels (SnapOS wallpaper + mapped windows) render immediately on frame 0.
 */
@Composable
private fun SnapLinuxLiveFramebufferCanvas(
    xServer: WinlatorXServer? = null,
    vncClient: VncClient? = null,
    scalingMode: ResolutionScalingMode,
    upscalerMode: SnapInputAndDisplayShaderEngine.UpscalerMode,
    showPrecisionCursor: Boolean,
    cursorX: Float,
    cursorY: Float,
    isDragging: Boolean,
    buttonMask: Int,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var currentImage by remember(xServer, vncClient) { mutableStateOf<ImageBitmap?>(null) }
    var renderGeneration by remember(xServer, vncClient) { mutableLongStateOf(0L) }

    DisposableEffect(xServer, vncClient) {
        val copyLock = Any()
        val slotBitmaps = arrayOfNulls<Bitmap>(2)
        val slotCanvases = arrayOfNulls<android.graphics.Canvas>(2)
        val slotImages = arrayOfNulls<ImageBitmap>(2)
        var activeSlot = 0
        val pendingImageRef = java.util.concurrent.atomic.AtomicReference<ImageBitmap?>(null)
        val publishScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
        val disposed = java.util.concurrent.atomic.AtomicBoolean(false)

        val srcBlitPaint = android.graphics.Paint().apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC)
        }
        fun publishSnapshot(src: Bitmap) {
            if (disposed.get() || src.isRecycled || src.width <= 0 || src.height <= 0) return
            val nextImg: ImageBitmap? = synchronized(copyLock) {
                if (disposed.get() || src.isRecycled || src.width <= 0 || src.height <= 0) return@synchronized null
                val nextSlot = 1 - activeSlot
                var dstBmp = slotBitmaps[nextSlot]
                if (dstBmp == null || dstBmp.isRecycled || dstBmp.width != src.width || dstBmp.height != src.height) {
                    dstBmp = runCatching {
                        Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
                    }.getOrNull() ?: return@synchronized null
                    slotBitmaps[nextSlot] = dstBmp
                    slotCanvases[nextSlot] = android.graphics.Canvas(dstBmp)
                    slotImages[nextSlot] = dstBmp.asImageBitmap()
                }
                val canvas = slotCanvases[nextSlot] ?: return@synchronized null
                val ok = runCatching {
                    if (!src.isRecycled) {
                        canvas.drawBitmap(src, 0f, 0f, srcBlitPaint)
                        true
                    } else false
                }.getOrDefault(false)
                if (!ok) return@synchronized null
                activeSlot = nextSlot
                slotImages[nextSlot]
            }
            if (nextImg != null) {
                pendingImageRef.set(nextImg)
                if (publishScheduled.compareAndSet(false, true)) {
                    mainHandler.post {
                        publishScheduled.set(false)
                        if (!disposed.get()) {
                            pendingImageRef.get()?.let { latest ->
                                currentImage = latest
                                renderGeneration++
                            }
                        }
                    }
                }
            }
        }

        // Seed immediately so frame 0 renders without waiting for the next X11/RFB damage event.
        val seedBitmap = when {
            vncClient != null -> runCatching { vncClient.latestNativeBitmap() ?: vncClient.copyCurrentFramebuffer() }.getOrNull()
            xServer != null -> runCatching { xServer.latestNativeBitmap() ?: xServer.copyCurrentFramebuffer() }.getOrNull()
            else -> null
        }
        seedBitmap?.let { publishSnapshot(it) }

        val vncListener = if (vncClient != null) {
            VncClient.NativeFrameListener { bmp, _, _ -> publishSnapshot(bmp) }.also {
                vncClient.addNativeFrameListener(it)
            }
        } else null

        val x11Listener = if (vncClient == null && xServer != null) {
            WinlatorXServer.NativeFrameListener { bmp, _, _ -> publishSnapshot(bmp) }.also {
                xServer.addNativeFrameListener(it)
            }
        } else null

        onDispose {
            disposed.set(true)
            if (vncListener != null) vncClient?.removeNativeFrameListener(vncListener)
            if (x11Listener != null) xServer?.removeNativeFrameListener(x11Listener)
            synchronized(copyLock) {
                for (i in slotBitmaps.indices) {
                    slotBitmaps[i] = null
                    slotCanvases[i] = null
                    slotImages[i] = null
                }
            }
        }
    }

    val liveFilterQuality = if (upscalerMode == SnapInputAndDisplayShaderEngine.UpscalerMode.INTEGER_PIXEL_PERFECT) {
        FilterQuality.None
    } else {
        FilterQuality.High
    }
    val liveColorFilter = remember(upscalerMode) {
        if (upscalerMode == SnapInputAndDisplayShaderEngine.UpscalerMode.CAS_SHARP) {
            ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        1.08f, 0f, 0f, 0f, -6f,
                        0f, 1.08f, 0f, 0f, -6f,
                        0f, 0f, 1.08f, 0f, -6f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        } else null
    }

    Canvas(modifier = modifier) {
        // Read renderGeneration inside DrawScope so only the draw pass invalidates on new frames.
        val frameGen = renderGeneration
        val img = currentImage
        if (img != null && frameGen >= 0L && img.width > 0 && img.height > 0 && size.width > 0f && size.height > 0f) {
            val vp = TouchInputCalibration.computeDisplayViewportRect(
                canvasWidth = size.width,
                canvasHeight = size.height,
                fbWidth = img.width,
                fbHeight = img.height,
                scalingMode = scalingMode,
                zoomScale = 1.0f,
                panX = 0f,
                panY = 0f
            )
            val dstLeft = vp.left.roundToInt()
            val dstTop = vp.top.roundToInt()
            val dstW = (vp.right - vp.left).roundToInt().coerceAtLeast(1)
            val dstH = (vp.bottom - vp.top).roundToInt().coerceAtLeast(1)

            drawImage(
                image = img,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(img.width, img.height),
                dstOffset = IntOffset(dstLeft, dstTop),
                dstSize = IntSize(dstW, dstH),
                filterQuality = liveFilterQuality,
                colorFilter = liveColorFilter
            )

            if (upscalerMode == SnapInputAndDisplayShaderEngine.UpscalerMode.RETRO_CRT_SCANLINES) {
                var y = vp.top
                while (y < vp.bottom) {
                    drawLine(
                        color = Color(0x33000000),
                        start = Offset(vp.left, y),
                        end = Offset(vp.right, y),
                        strokeWidth = 1.5f
                    )
                    y += 4f
                }
            }

            if (showPrecisionCursor) {
                val cx = vp.left + (cursorX / img.width.toFloat().coerceAtLeast(1f)) * (vp.right - vp.left)
                val cy = vp.top + (cursorY / img.height.toFloat().coerceAtLeast(1f)) * (vp.bottom - vp.top)
                val activeColor = when {
                    isDragging || (buttonMask and 1) != 0 -> Color(0xFF22C55E)
                    (buttonMask and 4) != 0 -> Color(0xFFF59E0B)
                    else -> accentColor
                }
                val outerRadius = if (isDragging || buttonMask != 0) 14f else 11f
                drawCircle(
                    color = Color(0xA0000000),
                    radius = outerRadius + 2f,
                    center = Offset(cx, cy),
                    style = Stroke(width = 3.5f)
                )
                drawCircle(
                    color = activeColor,
                    radius = outerRadius,
                    center = Offset(cx, cy),
                    style = Stroke(width = 2.2f)
                )
                drawCircle(
                    color = Color.White,
                    radius = 3.2f,
                    center = Offset(cx, cy)
                )
            }
        }
    }
}
