package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.PureFullscreenGestureEngine
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.VncClient
import com.ruralerides.snapvm.engine.WinlatorXServer
import kotlinx.coroutines.delay

private val BOOT_STAGES = listOf(
    1 to "Starting SNAPVM-X11 & Audio",
    2 to "Verifying ARM64 PRoot",
    3 to "Preparing Core Desktop",
    4 to "Applying SnapOS Theme & Layout",
    5 to "Connecting Desktop Frame"
)

/**
 * Section 5: Sleek Obsidian + Rural Blue/Green 5-Stage Live Boot Splash.
 * Stays visible until `SNAPVM-X11` reports its first mapped desktop frame/window, then cross-fades cleanly.
 */
@Composable
fun SnapLinuxBootSplashOverlay(
    session: SnapLinuxDesktopSessionManager.DesktopSessionState,
    modifier: Modifier = Modifier
) {
    var elapsedSec by remember(session.bootStartedAtMs) { mutableLongStateOf(0L) }
    var showLogTail by remember { mutableStateOf(session.phase == SnapLinuxDesktopSessionManager.DesktopPhase.INSTALLING_DESKTOP) }
    val logState = rememberLazyListState()

    LaunchedEffect(session.bootStartedAtMs) {
        val start = session.bootStartedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - start) / 1000L).coerceAtLeast(0L)
            delay(1000L)
        }
    }
    LaunchedEffect(session.logs.size, showLogTail) {
        if (showLogTail && session.logs.isNotEmpty()) {
            runCatching { logState.animateScrollToItem(session.logs.lastIndex) }
        }
    }

    val mins = elapsedSec / 60L
    val secs = elapsedSec % 60L
    val timerStr = "%02d:%02d".format(mins, secs)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF070A0F), Color(0xFF0C1522), Color(0xFF071316))
                )
            )
            .padding(16.dp)
            .testTag("snaplinux_boot_splash_overlay"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = Color(0xEE101722),
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, Color(0xFF0EA5E9).copy(alpha = 0.55f)),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = session.activeDistroName.ifBlank { "SnapLinux Desktop" },
                            color = Color(0xFFF8FAFC),
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        )
                        Text(
                            text = "${session.desktopProfile.label} • ${session.activeDisplayBackend.label} • ${session.screenWidth}×${session.screenHeight} @ ${session.dpi} DPI",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (session.isWarmBoot) {
                            Surface(
                                color = Color(0xFF22C55E).copy(alpha = 0.18f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, Color(0xFF22C55E))
                            ) {
                                Text(
                                    text = "Warm Boot",
                                    color = Color(0xFF4ADE80),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Surface(
                            color = Color(0xFF0EA5E9).copy(alpha = 0.15f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = timerStr,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFF38BDF8),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                LinearProgressIndicator(
                    progress = { (session.bootStageIndex.coerceIn(1, 5) / 5f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = Color(0xFF22C55E),
                    trackColor = Color(0xFF1E293B)
                )

                // 5 Live Boot Stages
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    BOOT_STAGES.forEach { (idx, label) ->
                        val completed = session.bootStageIndex > idx || session.hasFirstMappedFrame
                        val current = session.bootStageIndex == idx && !session.hasFirstMappedFrame
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            when {
                                completed -> Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = Color(0xFF22C55E),
                                    modifier = Modifier.size(16.dp)
                                )
                                current -> CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = Color(0xFF0EA5E9),
                                    modifier = Modifier.size(16.dp)
                                )
                                else -> Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .background(Color(0xFF334155), CircleShape)
                                )
                            }
                            Text(
                                text = if (current) "$idx. ${session.bootStageLabel.ifBlank { label }}" else "$idx. $label",
                                color = when {
                                    completed -> Color(0xFF86EFAC)
                                    current -> Color(0xFFF8FAFC)
                                    else -> Color(0xFF64748B)
                                },
                                fontSize = 12.sp,
                                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }

                // Collapsible Live Log Drawer inside Splash
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = session.statusMessage,
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = { showLogTail = !showLogTail },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("splash_toggle_logs_btn"),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Text(if (showLogTail) "Hide Logs" else "Live Logs (${session.logs.size})", fontSize = 11.sp)
                    }
                }

                if (showLogTail) {
                    Surface(
                        color = Color(0xFF06090D),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color(0xFF1E293B)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                    ) {
                        LazyColumn(
                            state = logState,
                            contentPadding = PaddingValues(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            itemsIndexed(session.logs.takeLast(40)) { _, line ->
                                Text(
                                    text = line,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = if (line.contains("ERROR", true)) Color(0xFFFCA5A5) else Color(0xFFCBD5E1)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Section 5: Early-Crash Watchdog (<15s) Recovery Screen with 7 One-Tap Recovery Pills + Last 40 Log Lines.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapLinuxEarlyCrashRecoveryOverlay(
    session: SnapLinuxDesktopSessionManager.DesktopSessionState,
    onRetryProvision: () -> Unit,
    onRepairAptAndRetry: () -> Unit,
    onBootSafeMode: () -> Unit,
    onExplainWithSnapAi: () -> Unit,
    onOpenSnapShell: () -> Unit,
    onCopyErrorLog: () -> Unit,
    onExitToStudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tailLogs = remember(session.logs) { session.logs.takeLast(40) }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xF5090D14))
            .padding(14.dp)
            .testTag("snaplinux_early_crash_recovery_overlay"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = Color(0xFF101620),
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.7f)),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = Color(0xFFF87171),
                        modifier = Modifier.size(26.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SnapLinux Recovery Watchdog",
                            color = Color(0xFFFEE2E2),
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = session.lastErrorSummary.ifBlank { session.statusMessage },
                            color = Color(0xFFFCA5A5),
                            fontSize = 12.sp
                        )
                    }
                }

                // Live SnapAI Diagnosis Banner
                if (session.isSnapAiDiagnosing || !session.snapAiDiagnosis.isNullOrBlank()) {
                    Surface(
                        color = Color(0xFF0EA5E9).copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color(0xFF0EA5E9)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = if (session.isSnapAiDiagnosing) "SnapAI analyzing crash log..." else "SnapAI Diagnosis & Recommended Fix",
                                color = Color(0xFF38BDF8),
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            session.snapAiDiagnosis?.let { diag ->
                                Spacer(Modifier.height(4.dp))
                                Text(text = diag, color = Color(0xFFE2E8F0), fontSize = 12.sp)
                            }
                        }
                    }
                }

                // 7 One-Tap Recovery Pills (all 48.dp min touch target)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onRetryProvision,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recovery_pill_retry_provision"),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E), contentColor = Color(0xFF052E16))
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Retry Provision", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    Button(
                        onClick = onRepairAptAndRetry,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recovery_pill_repair_apt"),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9), contentColor = Color(0xFF082F49))
                    ) {
                        Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            SnapLinuxDesktopSessionManager.repairActionLabel(session.activePackageManager),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                    OutlinedButton(
                        onClick = onBootSafeMode,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recovery_pill_safe_mode"),
                        border = BorderStroke(1.dp, Color(0xFFF59E0B))
                    ) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Boot Safe Mode (llvmpipe)", color = Color(0xFFFDE68A), fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onExplainWithSnapAi,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recovery_pill_snapai"),
                        border = BorderStroke(1.dp, Color(0xFF38BDF8))
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Explain & Fix with SnapAI", color = Color(0xFFBAE6FD), fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onOpenSnapShell,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recovery_pill_snapshell")
                    ) {
                        Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open SnapShell", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onCopyErrorLog,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recovery_pill_copy_log")
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Error Log", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onExitToStudio,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recovery_pill_exit_studio"),
                        border = BorderStroke(1.dp, Color(0xFFEF4444))
                    ) {
                        Icon(Icons.Default.ExitToApp, contentDescription = null, tint = Color(0xFFF87171), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Exit to Studio", color = Color(0xFFFCA5A5), fontSize = 12.sp)
                    }
                }

                // Last 40 Log Lines
                Text("Last ${tailLogs.size} diagnostic log lines:", color = Color(0xFF94A3B8), fontSize = 11.sp)
                Surface(
                    color = Color(0xFF05070B),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFF1E293B)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                ) {
                    LazyColumn(
                        contentPadding = PaddingValues(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        itemsIndexed(tailLogs) { _, line ->
                            Text(
                                text = line,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = if (line.contains("ERROR", true) || line.contains("E:", false)) {
                                    Color(0xFFFCA5A5)
                                } else {
                                    Color(0xFFCBD5E1)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Section 6: Toggleable Translucent Virtual Gamepad & Macro Overlay (off by default in Pure Fullscreen).
 * Dispatches real X11 KeySym press/release events to either native X.Org [vncClient] or embedded [xServer].
 */
@Composable
fun SnapLinuxVirtualGamepadOverlay(
    profile: PureFullscreenGestureEngine.GamepadOverlayProfile,
    xServer: WinlatorXServer?,
    vncClient: VncClient? = null,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 18.dp)
            .testTag("snaplinux_virtual_gamepad_overlay")
    ) {
        // Left Pad (WASD or Arrow Cross)
        Column(
            modifier = Modifier.align(Alignment.BottomStart),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val left = profile.leftPadButtons
            if (left.size >= 4) {
                GamepadKeyPill(left[0], xServer, vncClient)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GamepadKeyPill(left[1], xServer, vncClient)
                    GamepadKeyPill(left[2], xServer, vncClient)
                    GamepadKeyPill(left[3], xServer, vncClient)
                }
            }
        }

        // Right Action / Macro Pad
        Column(
            modifier = Modifier.align(Alignment.BottomEnd),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val right = profile.rightActionButtons
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                right.take(2).forEach { btn -> GamepadKeyPill(btn, xServer, vncClient) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                right.drop(2).take(2).forEach { btn -> GamepadKeyPill(btn, xServer, vncClient) }
            }
        }
    }
}

@Composable
private fun GamepadKeyPill(
    button: PureFullscreenGestureEngine.MacroKeyButton,
    xServer: WinlatorXServer?,
    vncClient: VncClient? = null
) {
    var pressed by remember { mutableStateOf(false) }
    Surface(
        color = if (pressed) Color(0xCC0EA5E9) else Color(0x88101824),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (pressed) Color(0xFF38BDF8) else Color(0xAA334155)),
        modifier = Modifier
            .size(width = 62.dp, height = 50.dp)
            .pointerInput(button.id, xServer, vncClient) {
                awaitPointerEventScope {
                    while (true) {
                        awaitFirstDown(requireUnconsumed = false)
                        pressed = true
                        if (vncClient != null) {
                            PureFullscreenGestureEngine.dispatchMacroButton(vncClient, button, down = true)
                        } else {
                            PureFullscreenGestureEngine.dispatchMacroButton(xServer, button, down = true)
                        }
                        waitForUpOrCancellation()
                        pressed = false
                        if (vncClient != null) {
                            PureFullscreenGestureEngine.dispatchMacroButton(vncClient, button, down = false)
                        } else {
                            PureFullscreenGestureEngine.dispatchMacroButton(xServer, button, down = false)
                        }
                    }
                }
            }
            .testTag("gamepad_macro_btn_${button.id}")
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = button.label,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp
            )
        }
    }
}
