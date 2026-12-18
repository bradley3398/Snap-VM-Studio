package com.ruralerides.snapvm.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
import com.ruralerides.snapvm.engine.KeySymMap
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapPerfPowerEngine
import com.ruralerides.snapvm.engine.SnapShellEngine
import com.ruralerides.snapvm.engine.WinlatorXServer
import com.ruralerides.snapvm.ui.components.SnapLinuxContainerConfigSheet
import com.ruralerides.snapvm.ui.components.SnapOsHudPillOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

private enum class ViewerPointerMode(val label: String) {
    DIRECT_TOUCH("Touch"),
    TRACKPAD("Trackpad"),
    RIGHT_CLICK("R-Click")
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
    onStopAndClose: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val session by SnapLinuxDesktopSessionManager.state.collectAsState()
    val scope = rememberCoroutineScope()

    var frameBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var frameTick by remember { mutableIntStateOf(0) }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    var pointerMode by remember { mutableStateOf(ViewerPointerMode.DIRECT_TOUCH) }
    var trackpadCursorX by remember { mutableFloatStateOf(session.screenWidth / 2f) }
    var trackpadCursorY by remember { mutableFloatStateOf(session.screenHeight / 2f) }
    var showKeyboardBar by remember { mutableStateOf(false) }
    var showOptionsDrawer by remember { mutableStateOf(false) }
    var showFullConfigSheet by remember { mutableStateOf(false) }
    var showLogsDrawer by remember {
        mutableStateOf(
            session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.INSTALLING_DESKTOP ||
                session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.STARTING_X11
        )
    }
    var keyboardText by remember { mutableStateOf("") }
    var viewerToast by remember { mutableStateOf<String?>(null) }

    // Draggable Floating SnapOS Pill state for Fullscreen mode
    var pillOffsetX by remember { mutableFloatStateOf(16f) }
    var pillOffsetY by remember { mutableFloatStateOf(16f) }
    var pillExpanded by remember { mutableStateOf(false) }
    var pillDimmed by remember { mutableStateOf(false) }

    LaunchedEffect(session.isFullscreen, pillExpanded) {
        if (session.isFullscreen && !pillExpanded) {
            pillDimmed = false
            delay(3500L)
            pillDimmed = true
        } else {
            pillDimmed = false
        }
    }

    LaunchedEffect(viewerToast) {
        if (viewerToast != null) {
            delay(2800L)
            viewerToast = null
        }
    }

    // Manage True Fullscreen Immersive Landscape + clean restore on exit/dispose
    DisposableEffect(session.isFullscreen) {
        val activity = context.findActivity()
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val window = activity?.window
        val controller = if (window != null) WindowCompat.getInsetsController(window, view) else null
        if (session.isFullscreen && activity != null && controller != null) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else if (controller != null) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (session.isFullscreen && activity != null) {
                controller?.show(WindowInsetsCompat.Type.systemBars())
                activity.requestedOrientation = prevOrientation
            }
        }
    }

    BackHandler {
        when {
            showFullConfigSheet -> showFullConfigSheet = false
            showOptionsDrawer -> showOptionsDrawer = false
            session.isFullscreen -> SnapLinuxDesktopSessionManager.setFullscreen(false)
            else -> onMinimize()
        }
    }

    // Subscribe to live SNAPVM-X11 framebuffer updates
    val xServer = SnapLinuxDesktopSessionManager.activeXServer
    DisposableEffect(xServer, session.phase) {
        if (xServer == null) {
            onDispose { }
        } else {
            runCatching { frameBitmap = xServer.copyCurrentFramebuffer() }
            val listener = WinlatorXServer.FrameListener { bmp, _, _ ->
                val copy = runCatching { bmp.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                if (copy != null) {
                    frameBitmap = copy
                    frameTick++
                }
            }
            xServer.addFrameListener(listener)
            onDispose {
                xServer.removeFrameListener(listener)
            }
        }
    }

    LaunchedEffect(session.clientCount) {
        if (session.clientCount > 0) {
            showLogsDrawer = false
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

    fun mapOffsetToX11(px: Float, py: Float): Pair<Int, Int> {
        val w = canvasSize.width.coerceAtLeast(1).toFloat()
        val h = canvasSize.height.coerceAtLeast(1).toFloat()
        val x = ((px / w) * session.screenWidth).toInt().coerceIn(0, session.screenWidth - 1)
        val y = ((py / h) * session.screenHeight).toInt().coerceIn(0, session.screenHeight - 1)
        return x to y
    }

    fun sendTypedTextToX11(text: String, sendEnter: Boolean) {
        val srv = SnapLinuxDesktopSessionManager.activeXServer ?: return
        text.forEach { ch ->
            val sym = KeySymMap.unicodeToKeysym(ch.code)
            srv.injectKeyEvent(sym, true)
            srv.injectKeyEvent(sym, false)
        }
        if (sendEnter) {
            srv.injectKeyEvent(0xFF0D, true)
            srv.injectKeyEvent(0xFF0D, false)
        }
    }

    fun captureScreenshot() {
        val bmp = frameBitmap ?: SnapLinuxDesktopSessionManager.activeXServer?.copyCurrentFramebuffer()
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF05070A))
            .testTag("snaplinux_x11_desktop_viewer")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Desktop Control Strip (hidden in True Fullscreen mode)
            if (!session.isFullscreen) {
                Surface(
                    color = surfaceBg,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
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

            if (session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.INSTALLING_DESKTOP ||
                session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.STARTING_X11 ||
                session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.LAUNCHING_SESSION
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
                    .background(Color(0xFF05070A)),
                contentAlignment = Alignment.Center
            ) {
                val bmp = frameBitmap
                val viewportModifier = when (session.scalingMode) {
                    SnapLinuxContainerConfigStore.DisplayScalingMode.FILL_SCREEN ->
                        Modifier.fillMaxSize()
                    SnapLinuxContainerConfigStore.DisplayScalingMode.PIXEL_PERFECT ->
                        Modifier
                            .fillMaxSize()
                            .aspectRatio(
                                session.screenWidth.toFloat() / session.screenHeight.coerceAtLeast(1).toFloat(),
                                matchHeightConstraintsFirst = false
                            )
                    SnapLinuxContainerConfigStore.DisplayScalingMode.ASPECT_FIT ->
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(session.screenWidth.toFloat() / session.screenHeight.coerceAtLeast(1).toFloat())
                }

                Box(
                    modifier = viewportModifier
                        .onSizeChanged { canvasSize = it }
                        .pointerInput(pointerMode, session.screenWidth, session.screenHeight) {
                            detectTapGestures { offset ->
                                val (x, y) = if (pointerMode == ViewerPointerMode.TRACKPAD) {
                                    trackpadCursorX.roundToInt().coerceIn(0, session.screenWidth - 1) to
                                        trackpadCursorY.roundToInt().coerceIn(0, session.screenHeight - 1)
                                } else {
                                    mapOffsetToX11(offset.x, offset.y)
                                }
                                val mask = if (pointerMode == ViewerPointerMode.RIGHT_CLICK) 4 else 1
                                SnapLinuxDesktopSessionManager.activeXServer?.let { srv ->
                                    srv.injectPointerEvent(x, y, 0)
                                    srv.injectPointerEvent(x, y, mask)
                                    srv.injectPointerEvent(x, y, 0)
                                }
                                if (pointerMode == ViewerPointerMode.RIGHT_CLICK) {
                                    pointerMode = ViewerPointerMode.DIRECT_TOUCH
                                }
                            }
                        }
                        .pointerInput(pointerMode, session.screenWidth, session.screenHeight) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    if (pointerMode != ViewerPointerMode.TRACKPAD) {
                                        val (x, y) = mapOffsetToX11(offset.x, offset.y)
                                        SnapLinuxDesktopSessionManager.activeXServer?.injectPointerEvent(x, y, 1)
                                    }
                                },
                                onDrag = { change, dragAmount ->
                                    if (pointerMode == ViewerPointerMode.TRACKPAD) {
                                        trackpadCursorX = (trackpadCursorX + dragAmount.x * 1.4f)
                                            .coerceIn(0f, (session.screenWidth - 1).toFloat())
                                        trackpadCursorY = (trackpadCursorY + dragAmount.y * 1.4f)
                                            .coerceIn(0f, (session.screenHeight - 1).toFloat())
                                        SnapLinuxDesktopSessionManager.activeXServer?.injectPointerEvent(
                                            trackpadCursorX.roundToInt(),
                                            trackpadCursorY.roundToInt(),
                                            0
                                        )
                                    } else {
                                        val (x, y) = mapOffsetToX11(change.position.x, change.position.y)
                                        SnapLinuxDesktopSessionManager.activeXServer?.injectPointerEvent(x, y, 1)
                                    }
                                },
                                onDragEnd = {
                                    if (pointerMode != ViewerPointerMode.TRACKPAD) {
                                        SnapLinuxDesktopSessionManager.activeXServer?.injectPointerButtonState(1, false)
                                    }
                                }
                            )
                        }
                        .testTag("snaplinux_x11_framebuffer_canvas")
                ) {
                    if (bmp != null) {
                        val imgBmp = remember(bmp, frameTick) { bmp.asImageBitmap() }
                        Image(
                            bitmap = imgBmp,
                            contentDescription = "Live SnapLinux X11 Desktop",
                            contentScale = when (session.scalingMode) {
                                SnapLinuxContainerConfigStore.DisplayScalingMode.FILL_SCREEN -> ContentScale.FillBounds
                                SnapLinuxContainerConfigStore.DisplayScalingMode.PIXEL_PERFECT -> ContentScale.Fit
                                SnapLinuxContainerConfigStore.DisplayScalingMode.ASPECT_FIT -> ContentScale.FillBounds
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
                                text = "SNAPVM-X11 (DISPLAY=127.0.0.1:0 • ${session.screenWidth}×${session.screenHeight})",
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
                }

                // Floating SnapOsHudPillOverlay (windowed mode)
                if (showHudPill && !session.isFullscreen) {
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

                // True Fullscreen Draggable Auto-Dimming Floating SnapOS Pill
                if (session.isFullscreen) {
                    Surface(
                        color = Color(0xE6121821),
                        shape = RoundedCornerShape(24.dp),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.75f)),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .offset { IntOffset(pillOffsetX.roundToInt(), pillOffsetY.roundToInt()) }
                            .alpha(if (pillDimmed && !pillExpanded) 0.38f else 0.96f)
                            .pointerInput(Unit) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    pillDimmed = false
                                    pillOffsetX = (pillOffsetX + dragAmount.x).coerceIn(0f, 1600f)
                                    pillOffsetY = (pillOffsetY + dragAmount.y).coerceIn(0f, 900f)
                                }
                            }
                            .testTag("floating_snapos_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    pillDimmed = false
                                    pillExpanded = !pillExpanded
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("floating_pill_expand_btn"),
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                border = BorderStroke(0.dp, Color.Transparent)
                            ) {
                                Text("SnapOS", color = accent, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                            if (pillExpanded) {
                                IconButton(
                                    onClick = { showOptionsDrawer = true; pillExpanded = false },
                                    modifier = Modifier.testTag("floating_pill_options_btn")
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = "Options", tint = secondary, modifier = Modifier.size(18.dp))
                                }
                                IconButton(
                                    onClick = { showKeyboardBar = !showKeyboardBar; pillExpanded = false }
                                ) {
                                    Icon(Icons.Default.Keyboard, contentDescription = "Keyboard", tint = Color(0xFFE2E8F0), modifier = Modifier.size(18.dp))
                                }
                                IconButton(
                                    onClick = { SnapLinuxDesktopSessionManager.setFullscreen(false); pillExpanded = false },
                                    modifier = Modifier.testTag("floating_pill_exit_fullscreen_btn")
                                ) {
                                    Icon(Icons.Default.FullscreenExit, contentDescription = "Exit Fullscreen", tint = accent, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = onOpenShell) {
                                    Icon(Icons.Default.Terminal, contentDescription = "Open Shell", tint = Color(0xFFE2E8F0), modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = onStopAndClose) {
                                    Icon(Icons.Default.StopCircle, contentDescription = "Stop Session", tint = Color(0xFFEF4444), modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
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
                            label = { Text("Type text to Linux Desktop") },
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

                            // Display & Resolution
                            item {
                                Text("Display Resolution (persists to config.json)", color = accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Spacer(Modifier.height(6.dp))
                                val quickPresets = listOf(
                                    SnapLinuxContainerConfigStore.ResolutionPreset.HD_720P,
                                    SnapLinuxContainerConfigStore.ResolutionPreset.HD_PLUS_900P,
                                    SnapLinuxContainerConfigStore.ResolutionPreset.FHD_1080P,
                                    SnapLinuxContainerConfigStore.ResolutionPreset.ULTRAWIDE_1080P,
                                    SnapLinuxContainerConfigStore.ResolutionPreset.QHD_1440P
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    quickPresets.forEach { preset ->
                                        val active = session.activeConfig?.screenWidth == preset.width &&
                                            session.activeConfig?.screenHeight == preset.height
                                        FilterChip(
                                            selected = active,
                                            onClick = {
                                                val cfg = session.activeConfig ?: return@FilterChip
                                                SnapLinuxDesktopSessionManager.applyLiveConfigUpdate(
                                                    context = context,
                                                    updatedConfig = cfg.copy(
                                                        resolutionPresetId = preset.id,
                                                        screenWidth = preset.width,
                                                        screenHeight = preset.height
                                                    ),
                                                    restartNow = false
                                                )
                                                viewerToast = "Saved ${preset.width}×${preset.height} — tap Apply & Restart for full X11 resize."
                                            },
                                            label = { Text("${preset.width}×${preset.height}", fontSize = 11.sp) },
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
                                            val clip = SnapApiBridgeServer.readClipboardText(context)
                                            if (clip.isNotEmpty()) {
                                                sendTypedTextToX11(clip, sendEnter = false)
                                                viewerToast = "Pasted ${clip.length} chars from Android clipboard"
                                            } else {
                                                viewerToast = "Android clipboard is empty"
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("viewer_clipboard_paste_btn")
                                    ) {
                                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Paste Clipboard", fontSize = 11.sp)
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
    }
}
