package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ruralerides.snapvm.engine.SnapResourceFocusEngine
import com.ruralerides.snapvm.engine.VulkanCapabilityProber
import com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Live Pro Telemetry HUD overlay powered by real kernel sysfs/procfs telemetry & SnapGovernor.
 * Displays active CPU core topology mask, GPU backend, Sync primitive, Display transport,
 * live FPS, MemAvailable RAM headroom, and thermal status with pre-LMKD OOM Shield alerts.
 */
@Composable
fun LiveProTelemetryHud(
    engineLabel: String,
    gpuBackendLabel: String,
    syncModeLabel: String,
    displayTransportLabel: String,
    fps: Int = 0,
    cpuMaskOverride: String? = null,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusState by SnapResourceFocusEngine.state.collectAsStateWithLifecycle()
    val frameSnap by com.ruralerides.snapvm.engine.GlobalFrameTelemetryRegistry.snapshot.collectAsStateWithLifecycle()
    var cpuMaskText by remember(cpuMaskOverride) { mutableStateOf(cpuMaskOverride ?: "Probing...") }
    var gpuFamilyText by remember(gpuBackendLabel) { mutableStateOf(gpuBackendLabel) }

    LaunchedEffect(cpuMaskOverride, gpuBackendLabel) {
        withContext(Dispatchers.IO) {
            if (cpuMaskOverride.isNullOrBlank()) {
                val topo = WineSyncAndTopologyEngine.probeCpuTopology()
                cpuMaskText = topo.wineCpuTopology
            }
            if (gpuBackendLabel.isBlank()) {
                val caps = VulkanCapabilityProber.probeHostCapabilities(context)
                gpuFamilyText = "${caps.gpuFamily.label} (Vk ${caps.vulkanApiMajor}.${caps.vulkanApiMinor})"
            }
        }
    }

    LaunchedEffect(context) {
        while (isActive) {
            withContext(Dispatchers.IO) {
                SnapResourceFocusEngine.onHostTrimMemoryOrSample(context = context)
            }
            delay(focusState.recommendedPollingDelayMs.coerceIn(1000L, 6000L))
        }
    }

    val colorScheme = MaterialTheme.colorScheme
    val isMemWarn = focusState.memoryPressureLevel.isWarning
    val isThermalWarn = focusState.thermalLevel.shouldReduceEffects || !focusState.thermalWarningPill.isNullOrBlank()
    val borderColor = when {
        focusState.memoryPressureLevel == SnapResourceFocusEngine.MemoryPressureLevel.CRITICAL ||
            focusState.thermalLevel == SnapResourceFocusEngine.ThermalLevel.CRITICAL -> colorScheme.error
        isMemWarn || isThermalWarn -> colorScheme.tertiary
        else -> colorScheme.primary.copy(alpha = 0.65f)
    }

    Surface(
        color = colorScheme.surfaceContainerHighest.copy(alpha = 0.90f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 6.dp,
        modifier = modifier.testTag("live_pro_telemetry_hud")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val effectiveAvgFps = if (frameSnap.avgFps > 0.5f) frameSnap.avgFps.toInt() else fps
            val low1PctFps = frameSnap.onePercentLowFps.toInt()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Speed,
                    contentDescription = "Live Pro Telemetry",
                    tint = colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = buildString {
                        append(engineLabel)
                        append(" • ")
                        if (effectiveAvgFps > 0) {
                            append("$effectiveAvgFps FPS")
                            if (low1PctFps > 0) append(" (1% $low1PctFps)")
                        } else {
                            append("LIVE")
                        }
                    },
                    color = colorScheme.onSurface,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("live_pro_telemetry_hud_close")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Hide Telemetry HUD",
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            val pacingSummary = buildString {
                if (frameSnap.avgFrameTimeMs > 0.1f) {
                    append(String.format("%.1f ms", frameSnap.avgFrameTimeMs))
                } else {
                    append("-- ms")
                }
                if (frameSnap.inputToBlitLatencyMs > 0.1f) {
                    append(" • In->Blit ${String.format("%.1f", frameSnap.inputToBlitLatencyMs)} ms")
                }
                append(" • ${frameSnap.powerStateLabel}")
            }
            TelemetryRow("PACE", pacingSummary)
            TelemetryRow("CPU", cpuMaskText)
            TelemetryRow("GPU", gpuFamilyText)
            TelemetryRow("SYNC", syncModeLabel)
            TelemetryRow("DISP", displayTransportLabel)

            val ramText = if (focusState.memTotalMb > 0) {
                "${focusState.memAvailableMb} / ${focusState.memTotalMb} MB free (${focusState.memoryPressureLevel.label})"
            } else {
                "Sampling /proc/meminfo..."
            }
            TelemetryRow(
                label = "RAM",
                value = ramText,
                highlightError = isMemWarn
            )

            val thermalText = buildString {
                append(focusState.thermalLevel.label)
                if (!focusState.thermalHeadroom.isNaN()) {
                    append(" • Headroom ${String.format("%.2f", focusState.thermalHeadroom)}")
                }
                if (focusState.adpfSessionActive) append(" • ADPF")
            }
            TelemetryRow(
                label = "THRM",
                value = thermalText,
                highlightError = isThermalWarn
            )

            val thermalPill = focusState.thermalWarningPill
            if (!thermalPill.isNullOrBlank()) {
                Surface(
                    color = colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("live_pro_telemetry_thermal_pill")
                ) {
                    Text(
                        text = thermalPill,
                        color = colorScheme.onTertiaryContainer,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            val oomWarn = focusState.oomShieldWarning
            if (!oomWarn.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .heightIn(min = 24.dp)
                        .padding(top = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "OOM Shield Alert",
                        tint = colorScheme.error,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = oomWarn,
                        color = colorScheme.error,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryRow(
    label: String,
    value: String,
    highlightError: Boolean = false
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            color = colorScheme.primary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = value,
            color = if (highlightError) colorScheme.error else colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}
