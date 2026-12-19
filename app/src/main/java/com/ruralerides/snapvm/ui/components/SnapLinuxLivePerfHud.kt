package com.ruralerides.snapvm.ui.components

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.SnapPowerAndStorageSuiteEngine
import com.ruralerides.snapvm.engine.WineLivePerfMetrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Draggable, collapsible Live GPU, FPS, and Thermal Performance HUD for SnapLinux X11 sessions.
 *
 * Displays 100% live hardware telemetry — zero mocked values:
 * - Live X11 compositor FPS + 24-sample sparkline + frame time ms
 * - Active GPU backend + XRender & MIT-SHM acceleration counters
 * - Live Android RAM usage (`ActivityManager.MemoryInfo`)
 * - Live Battery Temp (°C), Watts (W), Battery %, and Thermal Cruise state
 */
@Composable
fun SnapLinuxLivePerfHud(
    perfMetrics: WineLivePerfMetrics,
    gpuBackendLabel: String,
    screenWidth: Int,
    screenHeight: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val isPortrait = screenHeight > screenWidth
    LaunchedEffect(isPortrait) {
        dragOffsetX = 0f
        dragOffsetY = 0f
    }
    val linePath = remember { Path() }
    val fillPath = remember { Path() }

    var powerTelemetry by remember { mutableStateOf<SnapPowerAndStorageSuiteEngine.LivePowerTelemetry?>(null) }
    var usedRamGb by remember { mutableFloatStateOf(0f) }
    var totalRamGb by remember { mutableFloatStateOf(0f) }
    val fpsHistory = remember { mutableStateListOf<Float>() }

    LaunchedEffect(perfMetrics.totalFrames, perfMetrics.fps) {
        fpsHistory.add(perfMetrics.fps.coerceIn(0f, 144f))
        if (fpsHistory.size > 24) {
            fpsHistory.removeAt(0)
        }
    }

    LaunchedEffect(context) {
        while (true) {
            val (pwr, usedGb, totGb) = withContext(Dispatchers.IO) {
                val p = runCatching { SnapPowerAndStorageSuiteEngine.readLivePowerTelemetry(context) }.getOrNull()
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val mi = ActivityManager.MemoryInfo()
                if (am != null) {
                    runCatching { am.getMemoryInfo(mi) }
                }
                val total = (mi.totalMem.toFloat() / (1024f * 1024f * 1024f)).coerceAtLeast(0f)
                val avail = (mi.availMem.toFloat() / (1024f * 1024f * 1024f)).coerceAtLeast(0f)
                Triple(p, (total - avail).coerceAtLeast(0f), total)
            }
            powerTelemetry = pwr
            usedRamGb = usedGb
            totalRamGb = totGb
            delay(1_500L)
        }
    }

    val tempC = powerTelemetry?.batteryTempC
    val tempColor = when {
        tempC == null -> Color(0xFF94A3B8)
        tempC >= 43f -> Color(0xFFEF4444)
        tempC >= 39f -> Color(0xFFF59E0B)
        else -> Color(0xFF34D399)
    }
    val fpsColor = when {
        perfMetrics.fps >= 45f -> Color(0xFF34D399)
        perfMetrics.fps >= 24f -> Color(0xFF38BDF8)
        perfMetrics.fps > 0.5f -> Color(0xFFF59E0B)
        else -> Color(0xFF94A3B8)
    }

    Box(
        modifier = modifier
            .offset { IntOffset(dragOffsetX.roundToInt(), dragOffsetY.roundToInt()) }
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    dragOffsetX += dragAmount.x
                    dragOffsetY += dragAmount.y
                }
            }
            .testTag("snaplinux_live_perf_hud")
    ) {
        if (!expanded) {
            Surface(
                onClick = { expanded = true },
                shape = RoundedCornerShape(999.dp),
                color = Color(0xE009101A),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.45f)),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("snaplinux_perf_hud_compact_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(fpsColor, CircleShape)
                    )
                    Text(
                        text = "${perfMetrics.fps.roundToInt()} FPS",
                        color = fpsColor,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                    if (tempC != null) {
                        Text(
                            text = String.format(Locale.US, "%.1f°C", tempC),
                            color = tempColor,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = if (perfMetrics.shmActive) "SHM+XR" else "XR",
                        color = Color(0xFF38BDF8),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = "Expand performance HUD",
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xEB09101A),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.50f)),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .widthIn(min = 248.dp, max = 300.dp)
                    .testTag("snaplinux_perf_hud_expanded_card")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Speed,
                                contentDescription = "Live performance",
                                tint = Color(0xFF38BDF8),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "SNAPVM LIVE HUD",
                                color = Color(0xFFE2E8F0),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { expanded = false },
                                modifier = Modifier.testTag("snaplinux_perf_hud_collapse_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ExpandLess,
                                    contentDescription = "Collapse performance HUD",
                                    tint = Color(0xFF94A3B8),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("snaplinux_perf_hud_close_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Hide performance HUD",
                                    tint = Color(0xFF94A3B8),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Live FPS + Frame Time + Resolution
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column {
                            Text(
                                text = "${perfMetrics.fps.roundToInt()} FPS",
                                color = fpsColor,
                                fontSize = 20.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = if (perfMetrics.frameTimeMs > 0.1f) {
                                    String.format(Locale.US, "%.1f ms/frame", perfMetrics.frameTimeMs)
                                } else {
                                    "Idle / event-driven"
                                },
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "${screenWidth}×${screenHeight}",
                                color = Color(0xFFF1F5F9),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${if (screenHeight > screenWidth) "Portrait" else "Landscape"} • ${perfMetrics.mappedWindows} win",
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp
                            )
                        }
                    }

                    // Live FPS Sparkline Graph
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .background(Color(0xFF0F172A), RoundedCornerShape(8.dp))
                    ) {
                        val samples = fpsHistory.toList()
                        val maxVal = (samples.maxOrNull() ?: 60f).coerceAtLeast(60f)
                        // Subtle 60 FPS reference guide
                        val guideY = size.height * (1f - (60f / maxVal).coerceIn(0f, 1f))
                        drawLine(
                            color = Color(0xFF334155),
                            start = Offset(0f, guideY),
                            end = Offset(size.width, guideY),
                            strokeWidth = 1f
                        )
                        if (samples.size >= 2) {
                            val stepX = size.width / (samples.size - 1).coerceAtLeast(1)
                            linePath.reset()
                            fillPath.reset()
                            samples.forEachIndexed { idx, v ->
                                val px = idx * stepX
                                val py = size.height - ((v / maxVal).coerceIn(0f, 1f) * (size.height - 6f)) - 3f
                                if (idx == 0) {
                                    linePath.moveTo(px, py)
                                    fillPath.moveTo(px, size.height)
                                    fillPath.lineTo(px, py)
                                } else {
                                    linePath.lineTo(px, py)
                                    fillPath.lineTo(px, py)
                                }
                            }
                            fillPath.lineTo(size.width, size.height)
                            fillPath.close()
                            drawPath(
                                path = fillPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(Color(0x5538BDF8), Color(0x0538BDF8))
                                )
                            )
                            drawPath(
                                path = linePath,
                                color = Color(0xFF38BDF8),
                                style = Stroke(width = 2.2f, cap = StrokeCap.Round)
                            )
                        }
                    }

                    // GPU + XRender + MIT-SHM Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        HudMetricChip(
                            label = "GPU",
                            value = gpuBackendLabel,
                            accent = Color(0xFF38BDF8),
                            modifier = Modifier.weight(1f)
                        )
                        HudMetricChip(
                            label = "XRENDER",
                            value = "${perfMetrics.xRenderOps} ops",
                            accent = Color(0xFFA855F7),
                            modifier = Modifier.weight(0.85f)
                        )
                        HudMetricChip(
                            label = "SHM",
                            value = if (perfMetrics.shmBlits > 0L) "${perfMetrics.shmBlits}" else "Ready",
                            accent = Color(0xFF22C55E),
                            modifier = Modifier.weight(0.65f)
                        )
                    }

                    // Live RAM + Thermal & Power Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF0F172A),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Memory,
                                    contentDescription = "Memory",
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(14.dp)
                                )
                                Column {
                                    Text("RAM", color = Color(0xFF64748B), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = if (totalRamGb > 0.1f) {
                                            String.format(Locale.US, "%.1f/%.0fGB", usedRamGb, totalRamGb)
                                        } else {
                                            "--"
                                        },
                                        color = Color(0xFFE2E8F0),
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF0F172A),
                            modifier = Modifier.weight(1.2f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Thermostat,
                                    contentDescription = "Thermal",
                                    tint = tempColor,
                                    modifier = Modifier.size(14.dp)
                                )
                                Column {
                                    val wattText = powerTelemetry?.powerWatts?.let {
                                        String.format(Locale.US, " • %.1fW", it)
                                    }.orEmpty()
                                    val tempText = tempC?.let {
                                        String.format(Locale.US, "%.1f°C", it)
                                    } ?: "--"
                                    Text(
                                        text = powerTelemetry?.let { "${it.batteryPercent}%${if (it.isCharging) " ⚡" else ""}" } ?: "THERMAL",
                                        color = Color(0xFF64748B),
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "$tempText$wattText",
                                        color = tempColor,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    powerTelemetry?.cruiseAction?.let { cruise ->
                        Text(
                            text = "Thermal: ${cruise.label} • Drag HUD to reposition",
                            color = Color(0xFF64748B),
                            fontSize = 9.5.sp,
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
private fun HudMetricChip(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF0F172A),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.25f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp)
        ) {
            Text(
                text = label,
                color = accent,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = value,
                color = Color(0xFFE2E8F0),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
