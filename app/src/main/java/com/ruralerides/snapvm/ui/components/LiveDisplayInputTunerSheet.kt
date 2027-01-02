package com.ruralerides.snapvm.ui.components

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ruralerides.snapvm.engine.LiveDisplayPathMode
import com.ruralerides.snapvm.engine.PreLaunchRamReclaimResult
import com.ruralerides.snapvm.engine.SnapQgeDisplayClient
import com.ruralerides.snapvm.engine.SnapResourceFocusEngine
import com.ruralerides.snapvm.engine.TrackpadAccelerationLevel
import com.ruralerides.snapvm.engine.VmRuntimeTunerConfig
import com.ruralerides.snapvm.engine.VmvgaVulkanIcdMode
import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Snapshot of live VM runtime health shown inside the Live Display & Input Tuner.
 */
data class LiveVmHealthSnapshot(
    val activeDisplayPathLabel: String,
    val framebufferWidth: Int,
    val framebufferHeight: Int,
    val usbController: String,
    val activeTbSizeMb: Int?,
    val guestRamMb: Int,
    val hostMemAvailableMb: Int,
    val hostMemTotalMb: Int,
    val lastReclaim: PreLaunchRamReclaimResult? = null
)

/**
 * "No-More-Rebuild-Quirks" Live In-VM Display & Input Tuner + Auto-Heal System.
 *
 * All settings persist per-VM in SharedPreferences ([com.ruralerides.snapvm.engine.VmRuntimeTunerStore])
 * and apply immediately at runtime without restarting the isolated QEMU child process.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveDisplayInputTunerDialog(
    vmName: String,
    config: VmRuntimeTunerConfig,
    health: LiveVmHealthSnapshot,
    onSelectDisplayPath: (LiveDisplayPathMode) -> Unit,
    onSelectRefreshRate: (Int) -> Unit,
    onUpdateConfig: (VmRuntimeTunerConfig) -> Unit,
    onResyncGeometryNow: () -> String,
    onResetAutoHealAndRetest: () -> Unit,
    onRelaunchSafe2dBoot: (() -> Unit)? = null,
    onExportDiagBundle: (() -> Unit)? = null,
    showVmvgaVulkanIcdToggle: Boolean = false,
    turnipIcdAvailable: Boolean = false,
    turnipIcdLabel: String? = null,
    turnipIcdExtensionSummary: String? = null,
    scalingMode: ResolutionScalingMode = ResolutionScalingMode.FIT_ASPECT,
    onSelectScalingMode: ((ResolutionScalingMode) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    var liveHostAvailMb by remember(health.hostMemAvailableMb) { mutableIntStateOf(health.hostMemAvailableMb) }
    var liveHostTotalMb by remember(health.hostMemTotalMb) { mutableIntStateOf(health.hostMemTotalMb) }
    var resyncFeedback by remember { mutableStateOf<String?>(null) }

    // Poll /proc/meminfo live every 2s while the tuner sheet is visible
    LaunchedEffect(Unit) {
        while (true) {
            val headroom = withContext(Dispatchers.IO) {
                runCatching { SnapResourceFocusEngine.readHostMemoryHeadroom() }.getOrNull()
            }
            if (headroom != null && headroom.memAvailableMb > 0) {
                liveHostAvailMb = headroom.memAvailableMb
                liveHostTotalMb = headroom.memTotalMb
            }
            delay(2000L)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 560.dp)
                .heightIn(max = 720.dp)
                .testTag("live_display_input_tuner_dialog"),
            shape = RoundedCornerShape(18.dp),
            color = tokens.surfaceColor,
            contentColor = tokens.textPrimary,
            border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.7f)),
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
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
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = tokens.primaryAccent,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "Live Display & Input Tuner",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "$vmName • Applies instantly without restarting QEMU",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("live_tuner_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Live Tuner",
                            tint = tokens.textSecondary
                        )
                    }
                }

                HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.5f))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. Live VM Health Status Card
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("live_tuner_health_card"),
                        shape = RoundedCornerShape(14.dp),
                        color = tokens.elevatedSurfaceColor,
                        border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.35f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Memory,
                                    contentDescription = null,
                                    tint = tokens.primaryAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Live VM Health",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = tokens.primaryAccent
                                )
                            }

                            val fbLabel = if (health.framebufferWidth > 0 && health.framebufferHeight > 0) {
                                "${health.framebufferWidth}x${health.framebufferHeight}"
                            } else {
                                "Syncing..."
                            }
                            val tbLabel = health.activeTbSizeMb?.let { "${it} MB" } ?: "KVM/Auto"
                            val memLabel = if (liveHostAvailMb > 0) {
                                "${liveHostAvailMb} MB free / ${health.guestRamMb} MB guest"
                            } else {
                                "Guest -m ${health.guestRamMb} MB"
                            }

                            HealthMetricRow("Display Path", health.activeDisplayPathLabel)
                            HealthMetricRow("Framebuffer", fbLabel)
                            HealthMetricRow("USB Controller", health.usbController)
                            HealthMetricRow("Active tb-size", tbLabel)
                            HealthMetricRow("Host vs Guest RAM", memLabel)
                            health.lastReclaim?.let { rec ->
                                val reclaimText = if (!rec.enabled) {
                                    "Disabled"
                                } else {
                                    "${rec.beforeMb} -> ${rec.afterMb} MB (+${rec.freedMb} MB, adb=${rec.usedAdb})"
                                }
                                HealthMetricRow("Pre-Launch Reclaim", reclaimText)
                            }

                            // Per-VM Auto-Heal Memory status + one-tap reset
                            if (config.hasActiveAutoHealQuirk) {
                                val quirkText = buildString {
                                    append("Auto-Heal saved: ")
                                    if (config.autoHealVncFallback) {
                                        append("VNC Fallback")
                                        config.autoHealVncReason?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
                                    } else if (config.autoHealAhbFallback) {
                                        append("2D-memfd Safe")
                                        config.autoHealAhbReason?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(tokens.secondaryAccent.copy(alpha = 0.14f))
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = quirkText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.secondaryAccent
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = onResetAutoHealAndRetest,
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("live_tuner_reset_auto_heal_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.RestartAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (config.hasActiveAutoHealQuirk) {
                                        "Reset Auto-Heal & Retest 3D-AHB"
                                    } else {
                                        "Reset Auto-Heal & Retest"
                                    },
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                            if (onRelaunchSafe2dBoot != null) {
                                OutlinedButton(
                                    onClick = {
                                        onDismiss()
                                        onRelaunchSafe2dBoot()
                                    },
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("live_tuner_safe_2d_boot_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DisplaySettings,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Relaunch Safe 2D Boot (-vga std)",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                                Text(
                                    text = "Win7 (vmvga.vgpu=9) recommended: 16:9/16:10 + FIT_ASPECT/STRETCH_FILL. Test custom ultrawide modes manually via SnapDrivers DISPLAY\\PROBE_MODES_WIN7.CMD (read-only by default, CDS_TEST + 15s auto-revert).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                            if (onExportDiagBundle != null) {
                                OutlinedButton(
                                    onClick = onExportDiagBundle,
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("live_tuner_export_diag_button")
                                ) {
                                    Text(
                                        text = "Export D3D9 / QGE Diagnostic Bundle",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }
                    }

                    // 2. Live Display Path & Refresh Rate Section
                    TunerSectionCard(
                        title = "Live Display Path & Refresh Rate",
                        icon = Icons.Default.DisplaySettings
                    ) {
                        Text(
                            text = "Display Path (live switch without QEMU restart):",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            LiveDisplayPathMode.entries.forEach { mode ->
                                val selected = config.displayPathMode == mode
                                FilterChip(
                                    selected = selected,
                                    onClick = { onSelectDisplayPath(mode) },
                                    label = {
                                        Text(
                                            text = mode.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1
                                        )
                                    },
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("live_tuner_display_path_${mode.storageKey}")
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Target Refresh Rate:",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            SnapQgeDisplayClient.SUPPORTED_REFRESH_RATES_HZ.forEach { hz ->
                                val selected = config.refreshRateHz == hz
                                FilterChip(
                                    selected = selected,
                                    onClick = { onSelectRefreshRate(hz) },
                                    label = { Text("${hz} Hz", style = MaterialTheme.typography.labelSmall) },
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("live_tuner_refresh_${hz}")
                                )
                            }
                        }

                        if (onSelectScalingMode != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Display Fit / Aspect Ratio:",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                ResolutionScalingMode.entries.forEach { fitMode ->
                                    val selected = scalingMode == fitMode
                                    FilterChip(
                                        selected = selected,
                                        onClick = { onSelectScalingMode(fitMode) },
                                        label = {
                                            Text(
                                                text = fitMode.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1
                                            )
                                        },
                                        colors = snapVmFilterChipColors(tokens),
                                        border = snapVmFilterChipBorder(tokens, selected),
                                        shape = tokens.buttonShape(),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("live_tuner_fit_${fitMode.name.lowercase()}")
                                    )
                                }
                            }
                        }

                        if (showVmvgaVulkanIcdToggle) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "VMVGA / DXVK Vulkan ICD (applies on next launch):",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                VmvgaVulkanIcdMode.entries.forEach { icdMode ->
                                    val selected = config.vmvgaVulkanIcdMode == icdMode
                                    val enabled = icdMode == VmvgaVulkanIcdMode.SYSTEM_DEFAULT || turnipIcdAvailable
                                    FilterChip(
                                        selected = selected,
                                        enabled = enabled,
                                        onClick = {
                                            if (enabled) {
                                                onUpdateConfig(config.copy(vmvgaVulkanIcdMode = icdMode))
                                            }
                                        },
                                        label = {
                                            Text(
                                                text = icdMode.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1
                                            )
                                        },
                                        colors = snapVmFilterChipColors(tokens),
                                        border = snapVmFilterChipBorder(tokens, selected),
                                        shape = tokens.buttonShape(),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("live_tuner_vmvga_icd_${icdMode.storageKey}")
                                    )
                                }
                            }
                            Text(
                                text = if (turnipIcdAvailable) {
                                    val extSuffix = turnipIcdExtensionSummary?.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                                    "Staged Turnip ICD ready (${turnipIcdLabel ?: "freedreno_icd.json"}$extSuffix) — default remains Android /system/lib64/libvulkan.so unless opted in."
                                } else {
                                    "No compatible Turnip ICD with VK_KHR_surface is staged yet — default Android /system/lib64/libvulkan.so will be used."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                            if (config.vmvgaVulkanIcdMode == VmvgaVulkanIcdMode.TURNIP_CUSTOM) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(
                                            text = "Turnip Sysmem Fallback (TU_DEBUG=sysmem)",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = tokens.textPrimary
                                        )
                                        Text(
                                            text = "Optional Adreno 830 A/B workaround if GMEM tiling glitches under Turnip. Never applied to System Vulkan.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                    }
                                    Switch(
                                        checked = config.vmvgaTurnipSysmemFallback,
                                        onCheckedChange = { enabled ->
                                            onUpdateConfig(config.copy(vmvgaTurnipSysmemFallback = enabled))
                                        },
                                        modifier = Modifier.testTag("live_tuner_vmvga_turnip_sysmem_switch")
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = "Force Sync Readback (Safe Rollback)",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tokens.textPrimary
                                    )
                                    Text(
                                        text = "Reverts Aero readback to synchronous full-screen copy (applies on next launch) if async/direct readback glitches.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                                Switch(
                                    checked = config.vmvgaForceSyncReadback,
                                    onCheckedChange = { enabled ->
                                        onUpdateConfig(config.copy(vmvgaForceSyncReadback = enabled))
                                    },
                                    modifier = Modifier.testTag("live_tuner_vmvga_force_sync_rb_switch")
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            val d3d9AhbSuppressedReason = when {
                                config.vmvgaForceSyncReadback -> "Auto-suppressed while Force Sync Readback is on."
                                config.displayPathMode == LiveDisplayPathMode.MEMFD_2D_SAFE -> "Auto-suppressed in 2D-memfd Safe mode."
                                config.displayPathMode == LiveDisplayPathMode.VNC_FALLBACK || config.autoHealVncFallback -> "Auto-suppressed in VNC Fallback mode."
                                else -> "Bypasses GPU->CPU readback via D3D9 StretchRect -> AImageReader -> 3D-AHB (applies on next launch; auto-falls back to 2D-memfd on error)."
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = "D3D9 Screen-Target 3D-AHB (Experimental)",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tokens.textPrimary
                                    )
                                    Text(
                                        text = d3d9AhbSuppressedReason,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                                Switch(
                                    checked = config.vmvgaD3d9AhbPresent,
                                    onCheckedChange = { enabled ->
                                        onUpdateConfig(config.copy(vmvgaD3d9AhbPresent = enabled))
                                    },
                                    modifier = Modifier.testTag("live_tuner_vmvga_d3d9_ahb_present_switch")
                                )
                            }
                        }
                    }

                    // 2b. Opt-in TCG Hyper-FPS Lab (Next Launch) — all OFF by default so vm_15 stays safe
                    TunerSectionCard(
                        title = "TCG Hyper-FPS Lab (Next Launch)",
                        icon = Icons.Default.Speed
                    ) {
                        Text(
                            text = "Optional A/B performance flags for x86_64 Windows under TCG. All switches default OFF and apply on the next VM launch.",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "Lean TCG CPU (SSE4.1 / No AVX)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tokens.textPrimary
                                )
                                Text(
                                    text = "Uses qemu64 + SSE4.2/POPCNT without slow software AVX/AVX2/FMA emulation.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                            Switch(
                                checked = config.tcgLeanCpuNoAvx,
                                onCheckedChange = { enabled ->
                                    onUpdateConfig(config.copy(tcgLeanCpuNoAvx = enabled))
                                },
                                modifier = Modifier.testTag("live_tuner_tcg_lean_cpu_switch")
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "Zero-Polling Bus (No UHCI / No 9P)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tokens.textPrimary
                                )
                                Text(
                                    text = "Removes 1000 Hz USB 1.1 UHCI & unused virtio-9p/scsi; uses PS/2 + vmmouse (vmport=on) & AHCI cdrom ports.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                            Switch(
                                checked = config.leanWindowsBusNoUhci,
                                onCheckedChange = { enabled ->
                                    onUpdateConfig(config.copy(leanWindowsBusNoUhci = enabled))
                                },
                                modifier = Modifier.testTag("live_tuner_lean_win_bus_switch")
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "Prime-Core 2-vCPU Turbo Pinning",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tokens.textPrimary
                                )
                                Text(
                                    text = "Runs -smp 2 pinned to your highest-clock Prime cores (halves MTTCG TLB sync overhead & heat).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                            Switch(
                                checked = config.primeCore2VcpuTurbo,
                                onCheckedChange = { enabled ->
                                    onUpdateConfig(config.copy(primeCore2VcpuTurbo = enabled))
                                },
                                modifier = Modifier.testTag("live_tuner_prime_2vcpu_switch")
                            )
                        }
                        Text(
                            text = "Note: QXL + SnapQGE zero-copy mode requires rebuilding libqemu-system-x86_64-vmvga.so with SPICE/QXL (pending Phase 4 approval).",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }

                    // 3. Live Touch & Trackpad Feel Controls
                    TunerSectionCard(
                        title = "Live Touch & Trackpad Feel",
                        icon = Icons.Default.TouchApp
                    ) {
                        // Trackpad Speed (0.4x .. 3.0x)
                        SliderLabelRow(
                            label = "Trackpad Speed",
                            valueText = String.format(Locale.US, "%.2fx", config.trackpadSpeed)
                        )
                        Slider(
                            value = config.trackpadSpeed,
                            onValueChange = { raw ->
                                val stepped = ((raw * 20f).roundToInt() / 20f).coerceIn(
                                    VmRuntimeTunerConfig.MIN_TRACKPAD_SPEED,
                                    VmRuntimeTunerConfig.MAX_TRACKPAD_SPEED
                                )
                                onUpdateConfig(config.copy(trackpadSpeed = stepped))
                            },
                            valueRange = VmRuntimeTunerConfig.MIN_TRACKPAD_SPEED..VmRuntimeTunerConfig.MAX_TRACKPAD_SPEED,
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.primaryAccent,
                                activeTrackColor = tokens.primaryAccent
                            ),
                            modifier = Modifier.testTag("live_tuner_trackpad_speed_slider")
                        )

                        // Trackpad Acceleration (Off / Low / Medium / High)
                        Text(
                            text = "Trackpad Acceleration:",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            TrackpadAccelerationLevel.entries.forEach { level ->
                                val selected = config.trackpadAccelerationLevel == level
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        onUpdateConfig(config.copy(trackpadAccelerationLevel = level))
                                    },
                                    label = { Text(level.label, style = MaterialTheme.typography.labelSmall) },
                                    colors = snapVmFilterChipColors(tokens),
                                    border = snapVmFilterChipBorder(tokens, selected),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("live_tuner_trackpad_accel_${level.storageKey}")
                                )
                            }
                        }

                        // Two-Finger Scroll Speed (0.5x .. 3.0x)
                        SliderLabelRow(
                            label = "Two-Finger Scroll Speed",
                            valueText = String.format(Locale.US, "%.2fx", config.scrollSpeedMultiplier)
                        )
                        Slider(
                            value = config.scrollSpeedMultiplier,
                            onValueChange = { raw ->
                                val stepped = ((raw * 10f).roundToInt() / 10f).coerceIn(
                                    VmRuntimeTunerConfig.MIN_SCROLL_SPEED,
                                    VmRuntimeTunerConfig.MAX_SCROLL_SPEED
                                )
                                onUpdateConfig(config.copy(scrollSpeedMultiplier = stepped))
                            },
                            valueRange = VmRuntimeTunerConfig.MIN_SCROLL_SPEED..VmRuntimeTunerConfig.MAX_SCROLL_SPEED,
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.secondaryAccent,
                                activeTrackColor = tokens.secondaryAccent
                            ),
                            modifier = Modifier.testTag("live_tuner_scroll_speed_slider")
                        )

                        // Long-Press Right-Click Delay (200 ms .. 800 ms)
                        SliderLabelRow(
                            label = "Long-Press Right-Click Delay",
                            valueText = "${config.longPressRightClickDelayMs} ms"
                        )
                        Slider(
                            value = config.longPressRightClickDelayMs.toFloat(),
                            onValueChange = { raw ->
                                val stepped = ((raw / 20f).roundToInt() * 20).coerceIn(
                                    VmRuntimeTunerConfig.MIN_LONG_PRESS_MS,
                                    VmRuntimeTunerConfig.MAX_LONG_PRESS_MS
                                )
                                onUpdateConfig(config.copy(longPressRightClickDelayMs = stepped))
                            },
                            valueRange = VmRuntimeTunerConfig.MIN_LONG_PRESS_MS.toFloat()..VmRuntimeTunerConfig.MAX_LONG_PRESS_MS.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.primaryAccent,
                                activeTrackColor = tokens.primaryAccent
                            ),
                            modifier = Modifier.testTag("live_tuner_long_press_slider")
                        )

                        // Direct Touch Fine Offset X (-20..+20 px)
                        SliderLabelRow(
                            label = "Direct Touch Fine Offset X",
                            valueText = "${if (config.directTouchOffsetX > 0) "+" else ""}${config.directTouchOffsetX} px"
                        )
                        Slider(
                            value = config.directTouchOffsetX.toFloat(),
                            onValueChange = { raw ->
                                val clamped = raw.roundToInt().coerceIn(
                                    VmRuntimeTunerConfig.MIN_DIRECT_TOUCH_OFFSET_PX,
                                    VmRuntimeTunerConfig.MAX_DIRECT_TOUCH_OFFSET_PX
                                )
                                onUpdateConfig(config.copy(directTouchOffsetX = clamped))
                            },
                            valueRange = VmRuntimeTunerConfig.MIN_DIRECT_TOUCH_OFFSET_PX.toFloat()..VmRuntimeTunerConfig.MAX_DIRECT_TOUCH_OFFSET_PX.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.secondaryAccent,
                                activeTrackColor = tokens.secondaryAccent
                            ),
                            modifier = Modifier.testTag("live_tuner_offset_x_slider")
                        )

                        // Direct Touch Fine Offset Y (-20..+20 px)
                        SliderLabelRow(
                            label = "Direct Touch Fine Offset Y",
                            valueText = "${if (config.directTouchOffsetY > 0) "+" else ""}${config.directTouchOffsetY} px"
                        )
                        Slider(
                            value = config.directTouchOffsetY.toFloat(),
                            onValueChange = { raw ->
                                val clamped = raw.roundToInt().coerceIn(
                                    VmRuntimeTunerConfig.MIN_DIRECT_TOUCH_OFFSET_PX,
                                    VmRuntimeTunerConfig.MAX_DIRECT_TOUCH_OFFSET_PX
                                )
                                onUpdateConfig(config.copy(directTouchOffsetY = clamped))
                            },
                            valueRange = VmRuntimeTunerConfig.MIN_DIRECT_TOUCH_OFFSET_PX.toFloat()..VmRuntimeTunerConfig.MAX_DIRECT_TOUCH_OFFSET_PX.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.secondaryAccent,
                                activeTrackColor = tokens.secondaryAccent
                            ),
                            modifier = Modifier.testTag("live_tuner_offset_y_slider")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { resyncFeedback = onResyncGeometryNow() },
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("live_tuner_resync_geometry_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Re-Sync Geometry Now", style = MaterialTheme.typography.labelMedium)
                            }
                            if (config.directTouchOffsetX != 0 || config.directTouchOffsetY != 0) {
                                OutlinedButton(
                                    onClick = {
                                        onUpdateConfig(config.copy(directTouchOffsetX = 0, directTouchOffsetY = 0))
                                    },
                                    shape = tokens.buttonShape(),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("live_tuner_zero_offsets_button")
                                ) {
                                    Text("Zero X/Y", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }

                        resyncFeedback?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = tokens.primaryAccent
                            )
                        }
                    }
                }

                // Footer close CTA
                Button(
                    onClick = onDismiss,
                    colors = snapVmPrimaryButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("live_tuner_done_button")
                ) {
                    Text("Done", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun TunerSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = tokens.elevatedSurfaceColor,
        border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tokens.secondaryAccent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
            }
            content()
        }
    }
}

@Composable
private fun HealthMetricRow(label: String, value: String) {
    val tokens = LocalSnapVmThemeTokens.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textSecondary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SliderLabelRow(label: String, valueText: String) {
    val tokens = LocalSnapVmThemeTokens.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textPrimary
        )
        Text(
            text = valueText,
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = tokens.primaryAccent
        )
    }
}
