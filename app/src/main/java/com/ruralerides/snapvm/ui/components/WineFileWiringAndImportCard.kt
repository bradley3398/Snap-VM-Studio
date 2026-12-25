package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport
import com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.CustomImportTarget
import com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.WineFileWiringReport
import com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.WiringStatus
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors

/**
 * Live real-disk **Wine File Wiring Inspector** card.
 * Displays real verification status across all 8 Wine subsystems (.wcp runtime, Box64/FEXCore,
 * Bionic ARM64 .so sysroot, TLS/Audio/GStreamer .so, Turnip/Zink GPU .so, DirectX DLLs,
 * Mono/Gecko x64+x86, and Core Fonts) with one-tap Auto-Wire All and per-item Download triggers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WineFileWiringInspectorCard(
    report: WineFileWiringReport?,
    onRefreshAudit: () -> Unit,
    onAutoWireAll: () -> Unit,
    onDownloadAsset: (VmAssetId) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSnapVmThemeTokens.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(14.dp)
            .testTag("wine_file_wiring_inspector_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Live Wine File Wiring Inspector",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
                Text(
                    text = report?.let {
                        "${it.containerName} • ${it.wiredCount}/${it.totalChecks} subsystems wired"
                    } ?: "Scanning live Wine runtime, .so libraries & DLL wiring...",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
            }
            if (report != null) {
                val pillColor = when {
                    report.allHealthy -> Color(0xFF10B981)
                    report.wiredCount >= 4 -> Color(0xFFF59E0B)
                    else -> Color(0xFFEF4444)
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = pillColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, pillColor.copy(alpha = 0.55f))
                ) {
                    Text(
                        text = "${report.wiredCount}/${report.totalChecks} WIRED",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = pillColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (report?.didFallback == true && !report.fallbackWarning.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xFFF59E0B).copy(alpha = 0.14f),
                border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Runtime fallback warning",
                        tint = Color(0xFFF59E0B),
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = report.fallbackWarning,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textPrimary
                    )
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onAutoWireAll,
                colors = snapVmPrimaryButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_auto_wire_all_button")
            ) {
                Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Auto-Wire All Files")
            }
            OutlinedButton(
                onClick = onRefreshAudit,
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_refresh_wiring_audit_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Re-Scan Disk")
            }
        }

        if (report != null) {
            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                report.checks.forEach { check ->
                    val statusColor = when (check.status) {
                        WiringStatus.WIRED -> Color(0xFF10B981)
                        WiringStatus.PARTIAL -> Color(0xFFF59E0B)
                        WiringStatus.MISSING -> Color(0xFFEF4444)
                    }
                    val statusIcon = when (check.status) {
                        WiringStatus.WIRED -> Icons.Default.CheckCircle
                        WiringStatus.PARTIAL -> Icons.Default.Warning
                        WiringStatus.MISSING -> Icons.Default.ErrorOutline
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .testTag("wine_wiring_row_${check.id}"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = statusIcon,
                                contentDescription = check.status.label,
                                tint = statusColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = check.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = check.detail,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = tokens.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (check.suggestedAssetId != null) {
                            Spacer(modifier = Modifier.width(6.dp))
                            FilledTonalButton(
                                onClick = { onDownloadAsset(check.suggestedAssetId) },
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("wine_wiring_download_${check.id}")
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Get")
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(statusColor)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Direct HTTPS URL paste & local Android file picker card for importing custom `.wcp`, `.wcp.xz`,
 * `.so`, `.zip`, `.tar.gz`, `.msi`, or `contents.json` feeds directly into the right Wine/sysroot folder.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomWcpAndSoImportCard(
    isBusy: Boolean,
    statusMessage: String?,
    onImportUrl: (url: String, target: CustomImportTarget) -> Unit,
    onPickLocalFile: (target: CustomImportTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSnapVmThemeTokens.current
    var urlInput by remember { mutableStateOf("") }
    var selectedTarget by remember { mutableStateOf(CustomImportTarget.AUTO_DETECT) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(14.dp)
            .testTag("custom_wcp_so_import_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Direct URL Paste & Local .wcp / .so Importer",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = tokens.textPrimary
        )
        Text(
            text = "Paste any live HTTPS .wcp, .wcp.xz, .so, Turnip .zip, .msi, or Winlator contents.json URL — or import a local .wcp / .so file from Android storage.",
            style = MaterialTheme.typography.bodySmall,
            color = tokens.textSecondary
        )

        OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            singleLine = true,
            enabled = !isBusy,
            label = { Text("Direct .wcp / .so / contents.json HTTPS URL") },
            placeholder = { Text("https://github.com/.../proton-11-arm64ec.wcp.xz") },
            leadingIcon = { Icon(Icons.Default.Link, contentDescription = null) },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("custom_import_url_input")
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CustomImportTarget.visibleUserTargets.forEach { target ->
                FilterChip(
                    selected = selectedTarget == target,
                    onClick = { selectedTarget = target },
                    enabled = !isBusy,
                    label = {
                        Text(
                            text = target.label,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("custom_import_target_${target.id}")
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onImportUrl(urlInput.trim(), selectedTarget) },
                enabled = !isBusy && urlInput.trim().startsWith("http"),
                colors = snapVmPrimaryButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("custom_import_url_button")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                } else {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isBusy) "Wiring..." else "Download & Wire URL")
            }

            FilledTonalButton(
                onClick = { onPickLocalFile(selectedTarget) },
                enabled = !isBusy,
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("custom_import_local_file_button")
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Import Local .wcp / .so")
            }
        }

        if (!statusMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = tokens.textPrimary,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
    }
}
