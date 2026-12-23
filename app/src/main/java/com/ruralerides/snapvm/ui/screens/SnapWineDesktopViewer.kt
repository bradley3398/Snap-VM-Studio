package com.ruralerides.snapvm.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.SnapEndgameSuiteEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ruralerides.snapvm.ui.components.SnapAdvancedLogsBadgeButton
import com.ruralerides.snapvm.ui.components.SnapAdvancedLogsSheet
import com.ruralerides.snapvm.ui.components.SnapMultiSessionSwitcherStrip
import com.ruralerides.snapvm.ui.components.SnapPerEngineAudioMixerCard

/**
 * Dedicated Wine / Proton Pure Fullscreen Viewer Shell (`X11 :1–:9`, TCP `6001–6009` isolated pool).
 *
 * Completely decoupled from SnapLinux (`:10–:19`) and QEMU (`5900–5909`) with its own Quick Menu
 * (Windows Apps/Start Menu, Run `.EXE`, Restart `explorer.exe`, Pointer/Gamepad Mode,
 * Virtual Keyboard, DXVK/VKD3D FPS HUD toggle, Prefix Configure, Wine Advanced Logs,
 * Per-Engine Audio Mixer, Multi-Session Switcher, and Clean Shutdown `wineboot -e` -> `wineserver -k`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapWineDesktopViewer(
    prefixId: String,
    prefixName: String,
    displayNumber: Int,
    onOpenStartMenu: () -> Unit,
    onRunExe: () -> Unit,
    onRestartExplorer: () -> Unit,
    onToggleGamepad: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onToggleFpsHud: () -> Unit,
    onOpenConfigure: () -> Unit,
    onCleanShutdown: () -> Unit,
    onAskSnapAi: (String) -> Unit = {},
    onSelectSession: (SnapDisplayPortPool.ActiveSessionEntry) -> Unit = {},
    onInjectKeySym: (Int, Boolean) -> Unit = { _, _ -> },
    onInjectMouseButton: (Int, Boolean) -> Unit = { _, _ -> },
    onMinimize: () -> Unit,
    content: @Composable () -> Unit
) {
    var quickMenuOpen by remember { mutableStateOf(false) }
    var showAdvancedLogs by remember { mutableStateOf(false) }
    var showProTelemetryHud by remember { mutableStateOf(false) }
    var showCustomTouchOverlay by remember { mutableStateOf(false) }
    val externalDisplayState by com.ruralerides.snapvm.engine.SnapExternalDisplayManager.state.collectAsState()
    val tcpPort = SnapDisplayPortPool.X11_TCP_BASE + displayNumber
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var freezeState by remember(prefixId) { mutableStateOf(SnapEndgameSuiteEngine.ViewerFreezeState()) }

    DisposableEffect(lifecycleOwner, prefixId) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    freezeState = freezeState.onEnterBackground(System.currentTimeMillis())
                }
                Lifecycle.Event.ON_RESUME -> {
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
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler {
        if (showAdvancedLogs) {
            showAdvancedLogs = false
        } else {
            quickMenuOpen = !quickMenuOpen
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("snap_wine_desktop_viewer")
    ) {
        content()

        if (showProTelemetryHud) {
            val activeSync = remember(prefixId) {
                com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine.probeKernelSync().activeMode.label
            }
            com.ruralerides.snapvm.ui.components.LiveProTelemetryHud(
                engineLabel = "WINE",
                gpuBackendLabel = "",
                syncModeLabel = activeSync,
                displayTransportLabel = "X11 :$displayNumber (Unix+TCP $tcpPort)",
                onDismiss = { showProTelemetryHud = false },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 36.dp, start = 12.dp)
            )
        }

        // Per-container customizable Touch Controller Overlay (auto-collapses when HDMI/USB-C monitor is attached)
        com.ruralerides.snapvm.ui.components.SnapTouchControllerOverlay(
            containerId = "wine_$prefixId",
            visible = showCustomTouchOverlay && !externalDisplayState.touchOverlayAutoCollapsed,
            onKeyPress = { binding, pressed ->
                com.ruralerides.snapvm.ui.components.SnapTouchLayoutStore.dispatchBindingToX11(
                    binding = binding,
                    pressed = pressed,
                    sendKeySym = onInjectKeySym,
                    sendMouseButton = onInjectMouseButton
                )
            },
            onDismiss = { showCustomTouchOverlay = false }
        )

        AnimatedVisibility(
            visible = quickMenuOpen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                color = Color(0xF00B1220),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .padding(16.dp)
                    .testTag("snap_wine_quick_menu")
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(prefixName, color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("Wine / Proton Pool • X11 :$displayNumber ($tcpPort)", color = Color(0xFF94A3B8), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            Text(
                                "Active ${SnapEndgameSuiteEngine.formatDurationMmSs(freezeState.effectivePlaytimeMs(System.currentTimeMillis()))} • Audio ${if (freezeState.audioReady) "Ready" else "Standby"} • Pad #${freezeState.controllerReconnectCount}",
                                color = Color(0xFF7DD3FC), fontSize = 10.sp, fontFamily = FontFamily.Monospace
                            )
                        }
                        IconButton(onClick = { quickMenuOpen = false }) {
                            Icon(Icons.Default.Close, contentDescription = "Close Menu", tint = Color(0xFFE2E8F0))
                        }
                    }

                    SnapMultiSessionSwitcherStrip(
                        currentSessionKey = "WINE:$prefixId",
                        onSelectSession = {
                            quickMenuOpen = false
                            onSelectSession(it)
                        }
                    )

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { quickMenuOpen = false; onOpenStartMenu() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.Apps, contentDescription = "Windows Start Menu", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Apps / Start", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; onRunExe() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Run EXE", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Run .EXE", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; onRestartExplorer() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.Refresh, contentDescription = "Restart Explorer", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Restart Explorer", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; onToggleGamepad() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.SportsEsports, contentDescription = "Pointer or Gamepad Mode", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Gamepad", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; onToggleKeyboard() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.Keyboard, contentDescription = "Virtual Keyboard", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Keyboard", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                showCustomTouchOverlay = !showCustomTouchOverlay
                                quickMenuOpen = false
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.SportsEsports, contentDescription = "Custom Touch Overlay", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (showCustomTouchOverlay) "Touch Pad: ON" else "Touch Pad", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                com.ruralerides.snapvm.engine.SnapExternalDisplayManager.setPhysicalShortcutCapture(
                                    !externalDisplayState.capturePhysicalShortcuts
                                )
                                quickMenuOpen = false
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.Keyboard, contentDescription = "Capture Physical Keyboard Shortcuts", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (externalDisplayState.capturePhysicalShortcuts) "Shortcuts: ON" else "Shortcuts", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                showProTelemetryHud = !showProTelemetryHud
                                quickMenuOpen = false
                                onToggleFpsHud()
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.Speed, contentDescription = "Toggle Live Pro Telemetry & FPS HUD", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (showProTelemetryHud) "Pro HUD: ON" else "Pro HUD", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; onOpenConfigure() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.Tune, contentDescription = "Configure Prefix", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Configure", fontSize = 12.sp)
                        }
                        SnapAdvancedLogsBadgeButton(
                            scope = SnapLinuxContainerLogStore.TargetScope.WINE,
                            ownerId = prefixId.removePrefix("prefix_"),
                            onClick = { showAdvancedLogs = true }
                        )
                    }

                    SnapPerEngineAudioMixerCard()

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { quickMenuOpen = false; onMinimize() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Minimize Viewer", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Minimize", fontSize = 12.sp)
                        }
                        Button(
                            onClick = { quickMenuOpen = false; onCleanShutdown() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Icon(Icons.Default.StopCircle, contentDescription = "Clean Wine Shutdown", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Clean Shutdown", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        if (showAdvancedLogs) {
            SnapAdvancedLogsSheet(
                scope = SnapLinuxContainerLogStore.TargetScope.WINE,
                ownerId = prefixId.removePrefix("prefix_"),
                displayTitle = prefixName,
                onDismiss = { showAdvancedLogs = false },
                onAskSnapAi = onAskSnapAi
            )
        }
    }
}
