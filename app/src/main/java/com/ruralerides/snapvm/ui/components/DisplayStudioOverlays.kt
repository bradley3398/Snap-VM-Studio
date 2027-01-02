package com.ruralerides.snapvm.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ruralerides.snapvm.engine.AudioLatencyMode
import com.ruralerides.snapvm.engine.BenchmarkFlexCardResult
import com.ruralerides.snapvm.engine.GamepadOverlayConfig
import com.ruralerides.snapvm.engine.GuestSnapAndTextResult
import com.ruralerides.snapvm.engine.HostBatterySnapshot
import com.ruralerides.snapvm.engine.LanRemoteSessionState
import com.ruralerides.snapvm.engine.ProcTelemetryReader
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.WebcamBridgeState
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Isolated leaf HUD pill that observes live `[SNAPVM-PERF-QGE]` telemetry
 * without triggering recomposition on `NativeDisplaySurfaceView`.
 */
@Composable
fun QgePerfHudPill(
    telemetryFlow: StateFlow<QemuProcessManager.QgePerfTelemetry?>,
    modifier: Modifier = Modifier
) {
    val telemetry by telemetryFlow.collectAsState()
    val sample = telemetry ?: return
    val gpuMs = sample.dxvkPresentAvgMs + sample.ahbDrainSendAvgMs
    val fpsColor = when {
        sample.fps >= 45f -> Color(0xFF10B981)
        sample.fps >= 20f -> Color(0xFFFBBF24)
        else -> Color(0xFFFF6B6B)
    }
    Surface(
        shape = RoundedCornerShape(99.dp),
        color = Color(0xCC060A10),
        border = BorderStroke(1.dp, Color(0x6600B4D8)),
        modifier = modifier.testTag("qge_perf_hud_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = String.format(Locale.US, "QGE %.1f FPS", sample.fps),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = fpsColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = String.format(Locale.US, "Guest %.1fms", sample.guestGapAvgMs),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = Color(0xFF38BDF8),
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = String.format(Locale.US, "GPU %.1fms", gpuMs),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = Color(0xFFE2E8F0),
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/**
 * Isolated lightweight Performance HUD polling QEMU process telemetry once per second
 * without causing the underlying VM SurfaceView to recompose.
 *
 * - Compact mode: sleek edge-to-edge telemetry bar across the top of the VM container.
 * - Expanded mode: covers the full VM container screen with live FPS, CPU, RAM, Thermal,
 *   and Host Battery cards and 1-tap Minimize/Close controls.
 */
@Composable
fun CornerPerfHudOverlay(
    activePid: Int?,
    allocatedCores: Int,
    vncFps: Int,
    thermalTempC: Float,
    batterySnapshot: HostBatterySnapshot,
    modifier: Modifier = Modifier,
    vmName: String = "Virtual Machine",
    allocatedRamMb: Int = 2048,
    targetFps: Int = 60,
    isThrottled: Boolean = false,
    expandedFullContainer: Boolean = false,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    onHideHud: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val reader = remember(context) { ProcTelemetryReader(context) }
    var cpuPct by remember { mutableStateOf(0f) }
    var rssMb by remember { mutableStateOf(0) }
    var diskIoKbPerSec by remember { mutableStateOf(0) }
    var localExpanded by remember { mutableStateOf(expandedFullContainer) }

    LaunchedEffect(expandedFullContainer) {
        localExpanded = expandedFullContainer
    }
    fun setExpanded(next: Boolean) {
        localExpanded = next
        onExpandedChange?.invoke(next)
    }

    LaunchedEffect(activePid, allocatedCores) {
        var prevSnapshot = reader.sampleProcessTelemetry(activePid, allocatedCores, null)
        cpuPct = prevSnapshot.cpuPercent
        rssMb = prevSnapshot.ramRssMb
        diskIoKbPerSec = prevSnapshot.diskIoKbPerSec
        while (isActive) {
            delay(1000L)
            prevSnapshot = reader.sampleProcessTelemetry(activePid, allocatedCores, prevSnapshot)
            cpuPct = prevSnapshot.cpuPercent
            rssMb = prevSnapshot.ramRssMb
            diskIoKbPerSec = prevSnapshot.diskIoKbPerSec
        }
    }

    val ioRateLabel = remember(diskIoKbPerSec) {
        if (diskIoKbPerSec >= 1024) {
            String.format(java.util.Locale.US, "%.1fM/s", diskIoKbPerSec / 1024f)
        } else {
            "${diskIoKbPerSec}K/s"
        }
    }
    val safeAllocatedRam = allocatedRamMb.coerceAtLeast(256)
    val safeTargetFps = targetFps.coerceAtLeast(15)
    val fpsProgress = (vncFps.toFloat() / safeTargetFps.toFloat()).coerceIn(0f, 1f)
    val cpuProgress = (cpuPct / 100f).coerceIn(0f, 1f)
    val ramProgress = (rssMb.toFloat() / safeAllocatedRam.toFloat()).coerceIn(0f, 1f)
    val tempColor = when {
        thermalTempC >= 43f -> Color(0xFFFF6B6B)
        thermalTempC >= 38f -> Color(0xFFFBBF24)
        else -> Color(0xFF10B981)
    }

    if (!localExpanded) {
        Surface(
            shape = RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp),
            color = Color(0xCC060A10),
            border = BorderStroke(1.dp, Color(0x5500B4D8)),
            modifier = modifier
                .fillMaxWidth()
                .clickable { setExpanded(true) }
                .testTag("corner_perf_hud")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "FPS $vncFps",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = if (isThrottled) Color(0xFFFBBF24) else Color(0xFF10B981),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = "CPU ${cpuPct.roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = Color(0xFF38BDF8),
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = "RAM ${rssMb}M",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = Color(0xFFE2E8F0),
                        maxLines = 1,
                        softWrap = false
                    )
                    if (diskIoKbPerSec > 0) {
                        Text(
                            text = "IO $ioRateLabel",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = Color(0xFF38BDF8),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    if (thermalTempC > 0f) {
                        Text(
                            text = "${thermalTempC.roundToInt()}°C",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = tempColor,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (batterySnapshot.isCharging) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd,
                        contentDescription = "Host Battery ${batterySnapshot.levelPercent}%",
                        tint = if (batterySnapshot.isCharging) Color(0xFF10B981) else Color(0xFF94A3B8),
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "${batterySnapshot.levelPercent}%",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = Color(0xFFCBD5E1),
                        maxLines = 1,
                        softWrap = false
                    )
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Expand Performance Overlay",
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    } else {
        Surface(
            color = Color(0xEA060B12),
            modifier = modifier
                .fillMaxSize()
                .testTag("full_container_perf_overlay")
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                val isWide = maxWidth >= 520.dp
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Top header bar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = "Live Performance",
                                tint = Color(0xFF00B4D8),
                                modifier = Modifier.size(22.dp)
                            )
                            Column {
                                Text(
                                    text = "Live Performance Monitor",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$vmName • PID ${activePid ?: "—"} • $allocatedCores vCPU • Disk $ioRateLabel",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = Color(0xFF94A3B8),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { setExpanded(false) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                border = BorderStroke(1.dp, Color(0x8838BDF8)),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("perf_overlay_minimize_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloseFullscreen,
                                    contentDescription = "Minimize Performance Tab",
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Bar", color = Color.White, style = MaterialTheme.typography.labelMedium)
                            }
                            if (onHideHud != null) {
                                IconButton(
                                    onClick = {
                                        setExpanded(false)
                                        onHideHud()
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("perf_overlay_close_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Hide Performance Overlay",
                                        tint = Color(0xFFCBD5E1)
                                    )
                                }
                            }
                        }
                    }

                    // Responsive 2x2 grid in landscape/wide containers, stacked in compact portrait
                    if (isWide) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PerfContainerMetricCard(
                                title = "FRAME RATE",
                                value = "$vncFps FPS",
                                subtitle = if (isThrottled) "Eco Guard Throttled • Cap ${safeTargetFps} FPS" else "Target Cap ${safeTargetFps} FPS",
                                progress = fpsProgress,
                                accentColor = if (isThrottled) Color(0xFFFBBF24) else Color(0xFF10B981),
                                modifier = Modifier.weight(1f)
                            )
                            PerfContainerMetricCard(
                                title = "CPU UTILIZATION (/proc)",
                                value = "${cpuPct.roundToInt()}%",
                                subtitle = "$allocatedCores vCPU threads allocated",
                                progress = cpuProgress,
                                accentColor = Color(0xFF38BDF8),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PerfContainerMetricCard(
                                title = "GUEST MEMORY (RSS)",
                                value = "${rssMb} MB",
                                subtitle = "of ${safeAllocatedRam} MB allocated (${(ramProgress * 100).roundToInt()}%)",
                                progress = ramProgress,
                                accentColor = Color(0xFFA78BFA),
                                modifier = Modifier.weight(1f)
                            )
                            PerfContainerMetricCard(
                                title = "THERMAL & HOST POWER",
                                value = if (thermalTempC > 0f) "${thermalTempC.roundToInt()}°C • ${batterySnapshot.levelPercent}%" else "${batterySnapshot.levelPercent}%",
                                subtitle = if (batterySnapshot.isCharging) "Host Charging (${batterySnapshot.plugSourceLabel})" else "Running on Battery (${batterySnapshot.plugSourceLabel})",
                                progress = (batterySnapshot.levelPercent / 100f).coerceIn(0f, 1f),
                                accentColor = tempColor,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        PerfContainerMetricCard(
                            title = "FRAME RATE",
                            value = "$vncFps FPS",
                            subtitle = if (isThrottled) "Eco Guard Throttled • Cap ${safeTargetFps} FPS" else "Target Cap ${safeTargetFps} FPS",
                            progress = fpsProgress,
                            accentColor = if (isThrottled) Color(0xFFFBBF24) else Color(0xFF10B981),
                            modifier = Modifier.fillMaxWidth()
                        )
                        PerfContainerMetricCard(
                            title = "CPU UTILIZATION (/proc)",
                            value = "${cpuPct.roundToInt()}%",
                            subtitle = "$allocatedCores vCPU threads allocated",
                            progress = cpuProgress,
                            accentColor = Color(0xFF38BDF8),
                            modifier = Modifier.fillMaxWidth()
                        )
                        PerfContainerMetricCard(
                            title = "GUEST MEMORY (RSS)",
                            value = "${rssMb} MB",
                            subtitle = "of ${safeAllocatedRam} MB allocated (${(ramProgress * 100).roundToInt()}%)",
                            progress = ramProgress,
                            accentColor = Color(0xFFA78BFA),
                            modifier = Modifier.fillMaxWidth()
                        )
                        PerfContainerMetricCard(
                            title = "THERMAL & HOST POWER",
                            value = if (thermalTempC > 0f) "${thermalTempC.roundToInt()}°C • ${batterySnapshot.levelPercent}%" else "${batterySnapshot.levelPercent}%",
                            subtitle = if (batterySnapshot.isCharging) "Host Charging (${batterySnapshot.plugSourceLabel})" else "Running on Battery (${batterySnapshot.plugSourceLabel})",
                            progress = (batterySnapshot.levelPercent / 100f).coerceIn(0f, 1f),
                            accentColor = tempColor,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PerfContainerMetricCard(
    title: String,
    value: String,
    subtitle: String,
    progress: Float,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xCC0F172A),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF94A3B8),
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace),
                color = accentColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            LinearProgressIndicator(
                progress = { progress },
                color = accentColor,
                trackColor = Color(0x33FFFFFF),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp))
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFCBD5E1),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun WebcamBridgeStatusPill(
    state: WebcamBridgeState,
    onSwitchCamera: () -> Unit,
    onStopWebcam: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Surface(
        shape = RoundedCornerShape(99.dp),
        color = Color(0xD90E1726),
        border = BorderStroke(1.dp, Color(0xFF38BDF8)),
        modifier = modifier.testTag("webcam_status_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Default.Videocam, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(15.dp))
            Text(
                text = "CAM ${state.guestUrl}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = Color.White,
                maxLines = 1,
                modifier = Modifier.clickable {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Guest Webcam URL", state.guestUrl))
                }
            )
            IconButton(
                onClick = onSwitchCamera,
                modifier = Modifier.testTag("webcam_flip_btn")
            ) {
                Icon(Icons.Default.Cameraswitch, contentDescription = "Switch Front/Back Camera", tint = Color.White, modifier = Modifier.size(16.dp))
            }
            IconButton(
                onClick = onStopWebcam,
                modifier = Modifier.testTag("webcam_stop_btn")
            ) {
                Icon(Icons.Default.Close, contentDescription = "Stop Webcam Stream", tint = Color(0xFFFCA5A5), modifier = Modifier.size(16.dp))
            }
        }
    }
}

/**
 * Collapsible Floating Quick-Combo Bar with 1-tap `Ctrl+Alt+Del`, `Win`, `Win+R`, `Alt+Tab`,
 * `Alt+F4`, `Esc`, and `F1–F12` keys routed through VNC + QMP.
 */
@Composable
fun QuickComboFloatingBar(
    visible: Boolean,
    onSendCtrlAltDel: () -> Unit,
    onSendCombo: (keysym: Int, ctrl: Boolean, alt: Boolean, shift: Boolean, superWin: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(visible = visible, modifier = modifier) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xDE0B121D),
            border = BorderStroke(1.dp, Color(0x6600B4D8)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("quick_combo_floating_bar")
        ) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                QuickComboChip("Ctrl+Alt+Del") { onSendCtrlAltDel() }
                QuickComboChip("Win") { onSendCombo(0xFFEB, false, false, false, true) }
                QuickComboChip("Win+R") { onSendCombo('r'.code, false, false, false, true) }
                QuickComboChip("Alt+Tab") { onSendCombo(0xFF09, false, true, false, false) }
                QuickComboChip("Alt+F4") { onSendCombo(0xFFC1, false, true, false, false) }
                QuickComboChip("Esc") { onSendCombo(0xFF1B, false, false, false, false) }
                for (fNum in 1..12) {
                    val fKeySym = 0xFFBD + fNum // F1 = 0xFFBE .. F12 = 0xFFC9
                    QuickComboChip("F$fNum") { onSendCombo(fKeySym, false, false, false, false) }
                }
            }
        }
    }
}

@Composable
private fun QuickComboChip(label: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFF1E293B),
        border = BorderStroke(1.dp, Color(0xFF334155)),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = Color(0xFFE2E8F0),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@Composable
fun LanQrRemoteDialog(
    state: LanRemoteSessionState,
    onToggleLanStream: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth().testTag("lan_qr_remote_dialog")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("LAN Remote VNC & QR", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close LAN Remote Dialog")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Stream to LAN (0.0.0.0:${state.port})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text("Generates a one-time VNC password and binds LAN port", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = state.enabled,
                        onCheckedChange = onToggleLanStream,
                        modifier = Modifier.testTag("toggle_stream_to_lan")
                    )
                }

                if (state.enabled) {
                    state.qrBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Scannable LAN VNC QR Code",
                            modifier = Modifier
                                .size(196.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .padding(8.dp)
                        )
                    }
                    Text(
                        text = "VNC Host: ${state.hostIp}:${state.port}\nOne-Time Password: ${state.oneTimePassword}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("SnapVM LAN VNC URI", state.vncUri))
                        },
                        shape = tokens.buttonShape(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy ${state.vncUri}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
fun GuestOcrResultDialog(
    result: GuestSnapAndTextResult,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp)
                .testTag("guest_ocr_result_dialog")
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Guest Screen Capture & OCR", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close OCR result") }
                }
                if (result.savedPath.isNotBlank()) {
                    Text("Saved PNG: ${result.savedPath}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                }
                if (result.highlightedStopCodes.isNotEmpty()) {
                    Text("Detected Stop/Panic Tokens:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    Text(
                        text = result.highlightedStopCodes.joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.error
                    )
                }
                val bodyText = result.extractedText.ifBlank { result.error ?: "No readable text detected in frame." }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 90.dp, max = 260.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF0A0F1A))
                        .padding(10.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = bodyText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = Color(0xFFE2E8F0)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("SnapVM Guest OCR", bodyText))
                        },
                        shape = tokens.buttonShape()
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy Text")
                    }
                    Button(onClick = onDismiss, colors = snapVmPrimaryButtonColors(tokens), shape = tokens.buttonShape()) {
                        Text("Done")
                    }
                }
            }
        }
    }
}

@Composable
fun BenchmarkFlexCardDialog(
    cardResult: BenchmarkFlexCardResult,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val previewBmp = remember(cardResult.file.absolutePath) {
        android.graphics.BitmapFactory.decodeFile(cardResult.file.absolutePath)
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(0.94f).widthIn(max = 560.dp).testTag("benchmark_flex_card_dialog")
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Benchmark & Boot Flex Card", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close Flex Card") }
                }
                previewBmp?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "SnapVM Benchmark Card",
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    )
                }
                Text(cardResult.summaryText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    OutlinedButton(onClick = onDismiss, shape = tokens.buttonShape()) { Text("Close") }
                    Button(
                        onClick = {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "image/png"
                                putExtra(Intent.EXTRA_STREAM, cardResult.shareUri)
                                putExtra(Intent.EXTRA_TEXT, cardResult.summaryText)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(share, "Share SnapVM Benchmark Card"))
                            }
                        },
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.testTag("share_benchmark_card_btn")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Share Card")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudioMixerModalDialog(
    audioStreaming: Boolean,
    audioMuted: Boolean,
    audioVolume: Float,
    latencyMode: AudioLatencyMode,
    pttMicActive: Boolean,
    onToggleMute: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onSelectLatencyMode: (AudioLatencyMode) -> Unit,
    onPttMicStateChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth().testTag("audio_mixer_dialog")
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (audioMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Live Audio Mixer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(if (audioStreaming) "44.1kHz Stereo Stream Active" else "Audio stream standby", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close Audio Mixer") }
                }

                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Guest Speaker Volume", style = MaterialTheme.typography.labelMedium)
                        Text("${(audioVolume * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = audioVolume.coerceIn(0f, 1f),
                        onValueChange = onVolumeChange,
                        valueRange = 0f..1f
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onToggleMute,
                        shape = tokens.buttonShape(),
                        modifier = Modifier.weight(1f).testTag("mixer_mute_toggle")
                    ) {
                        Text(if (audioMuted) "Unmute Speakers" else "1-Tap Mute", maxLines = 1, softWrap = false)
                    }
                    Surface(
                        shape = tokens.buttonShape(),
                        color = if (pttMicActive) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .weight(1f)
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onPress = {
                                        onPttMicStateChange(true)
                                        tryAwaitRelease()
                                        onPttMicStateChange(false)
                                    }
                                )
                            }
                            .testTag("mixer_ptt_mic_hold")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Mic, contentDescription = "Hold for Push to Talk", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (pttMicActive) "Talking..." else "Hold PTT Mic", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }

                Text("Audio Buffer & Latency Mode", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AudioLatencyMode.entries.forEach { mode ->
                        FilterChip(
                            selected = latencyMode == mode,
                            onClick = { onSelectLatencyMode(mode) },
                            label = { Text(mode.label, maxLines = 1, softWrap = false) }
                        )
                    }
                }
                Text(latencyMode.subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * Editable On-Screen Touch Gamepad Overlay supporting Play mode vs Edit Layout dragging,
 * adjustable opacity/scale, D-Pad vs WASD toggle, and persisted JSON layout per VM.
 */
@Composable
fun EditableTouchGamepadOverlay(
    initialConfig: GamepadOverlayConfig,
    onSendKeyRaw: (keysym: Int, down: Boolean) -> Unit,
    onSendCombo: (keysym: Int, ctrl: Boolean, alt: Boolean, shift: Boolean, superWin: Boolean) -> Unit,
    onSaveConfig: (GamepadOverlayConfig) -> Unit,
    modifier: Modifier = Modifier
) {
    var config by remember(initialConfig) { mutableStateOf(initialConfig) }
    var editMode by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("editable_gamepad_overlay")
    ) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(100f)
        val heightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(100f)

        // Play / Edit Toolbar at top center
        Surface(
            shape = RoundedCornerShape(99.dp),
            color = Color(0xCC0F172A),
            border = BorderStroke(1.dp, if (editMode) Color(0xFFF59E0B) else Color(0x6600B4D8)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = editMode,
                    onClick = {
                        if (editMode) {
                            onSaveConfig(config)
                        }
                        editMode = !editMode
                    },
                    label = { Text(if (editMode) "Save Layout" else "Edit Layout", style = MaterialTheme.typography.labelSmall) },
                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    modifier = Modifier.testTag("gamepad_toggle_edit_mode")
                )
                if (editMode) {
                    FilterChip(
                        selected = config.dpadAsWasd,
                        onClick = { config = config.copy(dpadAsWasd = !config.dpadAsWasd) },
                        label = { Text(if (config.dpadAsWasd) "WASD" else "Arrows", style = MaterialTheme.typography.labelSmall) }
                    )
                    Text(
                        text = "Opacity ${(config.opacity * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.clickable {
                            val nextOp = when {
                                config.opacity > 0.85f -> 0.45f
                                config.opacity > 0.65f -> 0.90f
                                else -> 0.72f
                            }
                            config = config.copy(opacity = nextOp)
                        }
                    )
                }
            }
        }

        // D-Pad cluster
        val dpadSizeDp = 128.dp * config.dpadScale
        val dpadOffsetX = (config.dpadXFraction * widthPx - with(density) { dpadSizeDp.toPx() } / 2f).roundToInt()
        val dpadOffsetY = (config.dpadYFraction * heightPx - with(density) { dpadSizeDp.toPx() } / 2f).roundToInt()

        Box(
            modifier = Modifier
                .offset { IntOffset(dpadOffsetX, dpadOffsetY) }
                .size(dpadSizeDp)
                .alpha(config.opacity)
                .then(
                    if (editMode) {
                        Modifier
                            .border(1.5.dp, Color(0xFFF59E0B), RoundedCornerShape(16.dp))
                            .pointerInput(widthPx, heightPx) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    config = config.copy(
                                        dpadXFraction = (config.dpadXFraction + dragAmount.x / widthPx).coerceIn(0.08f, 0.92f),
                                        dpadYFraction = (config.dpadYFraction + dragAmount.y / heightPx).coerceIn(0.15f, 0.90f)
                                    )
                                }
                            }
                    } else Modifier
                )
        ) {
            val upSym = if (config.dpadAsWasd) 'w'.code else 0xFF52
            val downSym = if (config.dpadAsWasd) 's'.code else 0xFF54
            val leftSym = if (config.dpadAsWasd) 'a'.code else 0xFF51
            val rightSym = if (config.dpadAsWasd) 'd'.code else 0xFF53
            GamepadHoldButton(
                label = if (config.dpadAsWasd) "W" else "▲",
                enabled = !editMode,
                onHoldChanged = { down -> onSendKeyRaw(upSym, down) },
                modifier = Modifier.align(Alignment.TopCenter).size(42.dp)
            )
            GamepadHoldButton(
                label = if (config.dpadAsWasd) "S" else "▼",
                enabled = !editMode,
                onHoldChanged = { down -> onSendKeyRaw(downSym, down) },
                modifier = Modifier.align(Alignment.BottomCenter).size(42.dp)
            )
            GamepadHoldButton(
                label = if (config.dpadAsWasd) "A" else "◀",
                enabled = !editMode,
                onHoldChanged = { down -> onSendKeyRaw(leftSym, down) },
                modifier = Modifier.align(Alignment.CenterStart).size(42.dp)
            )
            GamepadHoldButton(
                label = if (config.dpadAsWasd) "D" else "▶",
                enabled = !editMode,
                onHoldChanged = { down -> onSendKeyRaw(rightSym, down) },
                modifier = Modifier.align(Alignment.CenterEnd).size(42.dp)
            )
        }

        // Right Action Diamond (Space / Enter / Esc / Tab)
        val faceSizeDp = 128.dp * config.facePadScale
        val faceOffsetX = (config.facePadXFraction * widthPx - with(density) { faceSizeDp.toPx() } / 2f).roundToInt()
        val faceOffsetY = (config.facePadYFraction * heightPx - with(density) { faceSizeDp.toPx() } / 2f).roundToInt()

        Box(
            modifier = Modifier
                .offset { IntOffset(faceOffsetX, faceOffsetY) }
                .size(faceSizeDp)
                .alpha(config.opacity)
                .then(
                    if (editMode) {
                        Modifier
                            .border(1.5.dp, Color(0xFFF59E0B), RoundedCornerShape(16.dp))
                            .pointerInput(widthPx, heightPx) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    config = config.copy(
                                        facePadXFraction = (config.facePadXFraction + dragAmount.x / widthPx).coerceIn(0.08f, 0.92f),
                                        facePadYFraction = (config.facePadYFraction + dragAmount.y / heightPx).coerceIn(0.15f, 0.90f)
                                    )
                                }
                            }
                    } else Modifier
                )
        ) {
            GamepadHoldButton(
                label = "ESC",
                enabled = !editMode,
                onHoldChanged = { down -> onSendKeyRaw(0xFF1B, down) },
                modifier = Modifier.align(Alignment.TopCenter).size(42.dp)
            )
            GamepadHoldButton(
                label = "SPC",
                enabled = !editMode,
                onHoldChanged = { down -> onSendKeyRaw(0x0020, down) },
                modifier = Modifier.align(Alignment.BottomCenter).size(42.dp)
            )
            GamepadHoldButton(
                label = "TAB",
                enabled = !editMode,
                onHoldChanged = { down -> onSendKeyRaw(0xFF09, down) },
                modifier = Modifier.align(Alignment.CenterStart).size(42.dp)
            )
            GamepadHoldButton(
                label = "ENT",
                enabled = !editMode,
                onHoldChanged = { down -> onSendKeyRaw(0xFF0D, down) },
                modifier = Modifier.align(Alignment.CenterEnd).size(42.dp)
            )
        }

        // Custom Macro Buttons
        config.customMacros.forEachIndexed { idx, macro ->
            val mx = (macro.xFraction * widthPx - 56f).roundToInt()
            val my = (macro.yFraction * heightPx - 20f).roundToInt()
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xCC1E293B),
                border = BorderStroke(1.dp, if (editMode) Color(0xFFF59E0B) else Color(0xFF00B4D8)),
                modifier = Modifier
                    .offset { IntOffset(mx, my) }
                    .alpha(config.opacity)
                    .then(
                        if (editMode) {
                            Modifier.pointerInput(macro.id, widthPx, heightPx) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    val updatedList = config.customMacros.toMutableList()
                                    val cur = updatedList[idx]
                                    updatedList[idx] = cur.copy(
                                        xFraction = (cur.xFraction + dragAmount.x / widthPx).coerceIn(0.08f, 0.92f),
                                        yFraction = (cur.yFraction + dragAmount.y / heightPx).coerceIn(0.12f, 0.90f)
                                    )
                                    config = config.copy(customMacros = updatedList)
                                }
                            }
                        } else {
                            Modifier.clickable {
                                when (macro.id) {
                                    "taskmgr" -> onSendCombo(0xFF1B, true, false, true, false)
                                    "explorer" -> onSendCombo('e'.code, false, false, false, true)
                                    else -> onSendCombo(0xFF0D, false, true, false, false)
                                }
                            }
                        }
                    )
            ) {
                Text(
                    text = macro.label,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun GamepadHoldButton(
    label: String,
    enabled: Boolean,
    onHoldChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = Color(0xCC0F172A),
        border = BorderStroke(1.5.dp, Color(0xAA38BDF8)),
        modifier = modifier.then(
            if (enabled) {
                Modifier.pointerInput(label) {
                    detectTapGestures(
                        onPress = {
                            onHoldChanged(true)
                            tryAwaitRelease()
                            onHoldChanged(false)
                        }
                    )
                }
            } else Modifier
        )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
