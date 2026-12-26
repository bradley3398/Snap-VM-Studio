package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.engine.AdrenoGpuFamily
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.HostGpuProbeResult
import com.ruralerides.snapvm.engine.InstalledTurnipDriver
import com.ruralerides.snapvm.engine.NativeStackVerifier
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmSunkenPanel
import com.ruralerides.snapvm.ui.theme.snapVmSwitchColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Custom Mesa Turnip / Zink Vulkan Driver Loader UI card inside Settings -> GPU Drivers.
 * Shows detected GPU family (Adreno 8xx / 7xx / 6xx vs Non-Adreno), one-tap GitHub Auto-Install,
 * manual SAF import (`.so` / `.adpkg` / `.zip`), installed driver selector, `TU_DEBUG=sysmem`,
 * and live `dlopen(RTLD_NOW)` Verify Native Stack diagnostics.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GpuDriversSettingsSection(
    gpuProbeResult: HostGpuProbeResult,
    installedDrivers: List<InstalledTurnipDriver>,
    activeDriverId: String?,
    tuDebugSysmemEnabled: Boolean,
    autoInstallBusy: Boolean,
    onCheckDriverUpdates: () -> Unit,
    onImportCustomDriver: () -> Unit,
    onSelectDriver: (String?) -> Unit,
    onDeleteDriver: (String) -> Unit,
    onSetTuDebugSysmem: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSnapVmThemeTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var nativeVerifyBusy by remember { mutableStateOf(false) }
    var nativeVerifyReport by remember { mutableStateOf<NativeStackVerifier.NativeStackReport?>(null) }
    val isAdreno = gpuProbeResult.family.supportsTurnip

    Column(
        modifier = modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens, isHighlighted = isAdreno)
            .padding(16.dp)
            .testTag("settings_gpu_drivers_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SnapEcosystemLogo(
                kind = SnapEcosystemLogoKind.SNAPVM_STUDIO,
                size = 30.dp,
                style = SnapLogoBadgeStyle.CIRCLE_GLOW,
                contentDescription = "GPU Drivers"
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "GPU Drivers — Mesa Turnip & Zink",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Detected: ${gpuProbeResult.rendererString}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Detected GPU Family Badge
        val badgeColor = if (isAdreno) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(tokens.nestedPanelShape())
                .background(badgeColor.copy(alpha = 0.14f))
                .border(1.dp, badgeColor.copy(alpha = 0.45f), tokens.nestedPanelShape())
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                text = when (gpuProbeResult.family) {
                    AdrenoGpuFamily.ADRENO_8XX -> "Adreno 8xx Detected (Snapdragon 8 Elite) • Prioritizes unified A8xx Turnip builds"
                    AdrenoGpuFamily.ADRENO_7XX -> "Adreno 7xx Detected • Standard Mesa Turnip + Zink OpenGL-over-Vulkan ready"
                    AdrenoGpuFamily.ADRENO_6XX -> "Adreno 6xx Detected • Standard Mesa Turnip + Zink OpenGL-over-Vulkan ready"
                    AdrenoGpuFamily.NON_ADRENO -> "Non-Adreno GPU (${gpuProbeResult.family.label}) • Turnip is Adreno-only; System Default Vulkan active"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onCheckDriverUpdates,
                enabled = !autoInstallBusy && isAdreno,
                colors = snapVmPrimaryButtonColors(tokens),
                shape = tokens.buttonShape(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("check_turnip_updates_button")
            ) {
                if (autoInstallBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Fetching Turnip...", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                } else {
                    Icon(
                        imageVector = if (installedDrivers.isEmpty()) Icons.Default.CloudDownload else Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (installedDrivers.isEmpty()) "Auto-Install Latest Turnip" else "Check for Driver Updates",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            OutlinedButton(
                onClick = onImportCustomDriver,
                shape = tokens.buttonShape(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("import_custom_turnip_button")
            ) {
                Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    "Import .so / .adpkg / .zip",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false
                )
            }

            OutlinedButton(
                onClick = {
                    if (nativeVerifyBusy) return@OutlinedButton
                    nativeVerifyBusy = true
                    scope.launch {
                        val report = withContext(Dispatchers.IO) {
                            NativeStackVerifier.verifyNativeStack(context)
                        }
                        nativeVerifyReport = report
                        nativeVerifyBusy = false
                    }
                },
                enabled = !nativeVerifyBusy,
                shape = tokens.buttonShape(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("verify_native_stack_button")
            ) {
                if (nativeVerifyBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Probing dlopen...", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                } else {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = "Verify Native Stack",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Verify Native Stack",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        nativeVerifyReport?.let { report ->
            val allClean = report.failedCount == 0 && report.missingBox64Aliases.isEmpty() && report.jniLoaded
            val reportColor = if (allClean) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(tokens.nestedPanelShape())
                    .background(reportColor.copy(alpha = 0.10f))
                    .border(1.dp, reportColor.copy(alpha = 0.45f), tokens.nestedPanelShape())
                    .padding(12.dp)
                    .testTag("native_stack_report_panel"),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (allClean) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = if (allClean) "Native stack healthy" else "Native stack warnings",
                        tint = reportColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = report.summaryLine,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (report.missingBox64Aliases.isNotEmpty()) {
                    Text(
                        text = "Missing Box64/WSI sysroot aliases (${report.missingBox64Aliases.size}): ${report.missingBox64Aliases.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (report.failures.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        report.failures.take(12).forEach { fail ->
                            Text(
                                text = "FAIL ${fail.label}: ${fail.dlerror.ifBlank { "dlopen returned null" }}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        if (report.failures.size > 12) {
                            Text(
                                text = "...and ${report.failures.size - 12} more dlopen() failures.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        // System Default Vulkan option row
        DriverSelectionRow(
            title = "System Default Vulkan (Android Vendor ICD)",
            subtitle = "Safest fallback for Mali, Xclipse, PowerVR, or Stock Adreno drivers",
            selected = activeDriverId == null,
            isSystemDefault = true,
            onSelect = { onSelectDriver(null) },
            onDelete = null
        )

        if (installedDrivers.isEmpty()) {
            Text(
                text = "No custom Turnip drivers installed yet in filesDir/drivers/.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            installedDrivers.forEach { drv ->
                DriverSelectionRow(
                    title = drv.displayName,
                    subtitle = "${drv.version} • ${drv.sourceRepo} • ${DiskImageParser.formatSize(drv.sizeBytes)}" +
                        if (drv.supportsA8xx) " • A8xx" else "",
                    selected = activeDriverId == drv.id,
                    isSystemDefault = false,
                    onSelect = { onSelectDriver(drv.id) },
                    onDelete = { onDeleteDriver(drv.id) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmSunkenPanel(tokens)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Compatibility Fix: TU_DEBUG=sysmem",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Forces sysmem rendering on Adreno drivers with tiling/VirGL artifacting",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = tuDebugSysmemEnabled,
                onCheckedChange = onSetTuDebugSysmem,
                colors = snapVmSwitchColors(tokens),
                modifier = Modifier.testTag("toggle_tu_debug_sysmem")
            )
        }
    }
}

@Composable
private fun DriverSelectionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    isSystemDefault: Boolean,
    onSelect: () -> Unit,
    onDelete: (() -> Unit)?
) {
    val tokens = LocalSnapVmThemeTokens.current
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else tokens.borderColor.copy(alpha = 0.45f)
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(tokens.nestedPanelShape())
            .background(bgColor)
            .border(1.dp, borderColor, tokens.nestedPanelShape())
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconButton(
            onClick = onSelect,
            modifier = Modifier
                .size(48.dp)
                .testTag(if (isSystemDefault) "select_system_vulkan_btn" else "select_turnip_driver_btn")
        ) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = if (selected) "Selected driver" else "Select $title",
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(22.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (onDelete != null) {
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Delete $title",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
