package com.ruralerides.snapvm.ui.screens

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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.KeySymMap
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapPerfPowerEngine
import com.ruralerides.snapvm.engine.WinlatorXServer
import com.ruralerides.snapvm.ui.components.SnapOsHudPillOverlay
import kotlinx.coroutines.launch

/**
 * Full-Screen Live Embedded `SNAPVM-X11` Linux Desktop Viewer.
 *
 * Renders the live `WinlatorXServer` framebuffer with touch/trackpad pointer tracking,
 * left/right click mode, soft keyboard text/key injection, floating `SnapOsHudPillOverlay`,
 * and collapsible live boot/install log drawer.
 */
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
    val session by SnapLinuxDesktopSessionManager.state.collectAsState()
    val scope = rememberCoroutineScope()

    var frameBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var frameTick by remember { mutableIntStateOf(0) }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    var rightClickArmed by remember { mutableStateOf(false) }
    var showKeyboardBar by remember { mutableStateOf(false) }
    var showLogsDrawer by remember {
        mutableStateOf(
            session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.INSTALLING_DESKTOP ||
                session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.STARTING_X11
        )
    }
    var keyboardText by remember { mutableStateOf("") }

    BackHandler(onBack = onMinimize)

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

    // Auto-collapse log drawer once X11 clients connect and render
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF05070A))
            .testTag("snaplinux_x11_desktop_viewer")
    ) {
        // Compact Top Desktop Control Strip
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
                            text = "${session.activeDistroName} • ${session.desktopProfile.label}",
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
                        onClick = { rightClickArmed = !rightClickArmed },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("x11_right_click_toggle"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        border = BorderStroke(1.dp, if (rightClickArmed) accent else border)
                    ) {
                        Icon(Icons.Default.Mouse, contentDescription = "Toggle Right Click", tint = if (rightClickArmed) accent else Color(0xFFCBD5E1), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (rightClickArmed) "R-Click" else "L-Click", fontSize = 11.sp, color = if (rightClickArmed) accent else Color(0xFFCBD5E1))
                    }
                    OutlinedButton(
                        onClick = { showKeyboardBar = !showKeyboardBar },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("x11_keyboard_toggle"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        border = BorderStroke(1.dp, if (showKeyboardBar) accent else border)
                    ) {
                        Icon(Icons.Default.Keyboard, contentDescription = "Keyboard Input", tint = if (showKeyboardBar) accent else Color(0xFFCBD5E1), modifier = Modifier.size(16.dp))
                    }
                    OutlinedButton(
                        onClick = { showLogsDrawer = !showLogsDrawer },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("x11_logs_toggle"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        border = BorderStroke(1.dp, if (showLogsDrawer) secondary else border)
                    ) {
                        Icon(Icons.Default.Terminal, contentDescription = "Desktop Logs", tint = if (showLogsDrawer) secondary else Color(0xFFCBD5E1), modifier = Modifier.size(16.dp))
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
                .background(Color(0xFF0B0F14)),
            contentAlignment = Alignment.Center
        ) {
            val bmp = frameBitmap
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(session.screenWidth.toFloat() / session.screenHeight.coerceAtLeast(1).toFloat())
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(rightClickArmed) {
                        detectTapGestures { offset ->
                            val (x, y) = mapOffsetToX11(offset.x, offset.y)
                            val mask = if (rightClickArmed) 4 else 1
                            SnapLinuxDesktopSessionManager.activeXServer?.let { srv ->
                                srv.injectPointerEvent(x, y, 0)
                                srv.injectPointerEvent(x, y, mask)
                                srv.injectPointerEvent(x, y, 0)
                            }
                            if (rightClickArmed) rightClickArmed = false
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                val (x, y) = mapOffsetToX11(offset.x, offset.y)
                                SnapLinuxDesktopSessionManager.activeXServer?.injectPointerEvent(x, y, 1)
                            },
                            onDrag = { change, _ ->
                                val (x, y) = mapOffsetToX11(change.position.x, change.position.y)
                                SnapLinuxDesktopSessionManager.activeXServer?.injectPointerEvent(x, y, 1)
                            },
                            onDragEnd = {
                                SnapLinuxDesktopSessionManager.activeXServer?.injectPointerButtonState(1, false)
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
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "SNAPVM-X11 (DISPLAY=127.0.0.1:0)",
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

            // Floating SnapOsHudPillOverlay
            if (showHudPill) {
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
                    .height(180.dp)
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
}
