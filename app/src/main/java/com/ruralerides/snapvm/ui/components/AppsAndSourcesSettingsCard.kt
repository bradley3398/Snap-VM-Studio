package com.ruralerides.snapvm.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.R
import com.ruralerides.snapvm.engine.AssetDownloadPhase
import com.ruralerides.snapvm.engine.ManagedVmAssetState
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.SnapVmWindowHeaderStrip
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmSunkenPanel
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors

private val CORE_SETTINGS_SOURCES = listOf(
    VmAssetId.WINE_BOX64_MINIMAL_ROOTFS,
    VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64,
    VmAssetId.VIRTIO_WIN_DRIVER_ISO,
    VmAssetId.ARM64_UEFI_FIRMWARE,
    VmAssetId.X86_64_UEFI_FIRMWARE,
    VmAssetId.UBUNTU_DESKTOP_ARM64_ISO,
    VmAssetId.WIN11_ENTERPRISE_EVAL_X64_ISO
)

/**
 * Apps, Wine Runtimes & Live Download Sources Settings panel inside Settings.
 * Allows direct Wine / Sysroot downloads, URL + SHA-256 source editing, and catalog jump.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppsAndSourcesSettingsCard(
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    onDownloadAsset: (VmAssetId) -> Unit,
    onCancelAssetDownload: (VmAssetId) -> Unit,
    onDeleteAsset: (VmAssetId) -> Unit,
    onUpdateAssetUrlOrHash: (VmAssetId, String, String) -> Unit,
    onOpenFullCatalog: () -> Unit,
    expanded: Boolean,
    onToggleExpand: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    var editingAssetId by remember { mutableStateOf<VmAssetId?>(null) }
    val wineReady = managedAssets[VmAssetId.WINE_BOX64_MINIMAL_ROOTFS]?.phase == AssetDownloadPhase.VERIFIED_READY
    val sysrootReady = managedAssets[VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64]?.phase == AssetDownloadPhase.VERIFIED_READY
    val summaryLabel = when {
        wineReady && sysrootReady -> "Wine 9 + Sysroot Ready"
        wineReady -> "Wine 9 Ready"
        else -> "${CORE_SETTINGS_SOURCES.size} Live Sources"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens, isHighlighted = true)
    ) {
        if (tokens.hasHeaderBar) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .testTag("settings_header_apps_sources"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    SnapVmWindowHeaderStrip(
                        title = "Apps, Wine Runtimes & Download Sources",
                        subtitle = summaryLabel,
                        tokens = tokens
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (expanded) "Collapse Apps & Sources" else "Expand Apps & Sources",
                    tint = tokens.primaryAccent,
                    modifier = Modifier.padding(end = 12.dp).size(20.dp)
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .testTag("settings_header_apps_sources")
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Apps, Wine Runtimes & Download Sources",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = tokens.buttonShape(),
                        color = tokens.primaryAccent.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = summaryLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.primaryAccent,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Icon(
                        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (expanded) "Collapse Apps & Sources" else "Expand Apps & Sources",
                        tint = tokens.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Studio Emblem & Wallpaper Showcase using User File Explorer Drawables
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .snapVmSunkenPanel(tokens)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.snapvm_icon_fg_1796769709107),
                        contentDescription = "SnapVM Studio Emblem",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(
                                1.dp,
                                Brush.horizontalGradient(listOf(Color(0xFF38BDF8), Color(0xFF22C55E))),
                                RoundedCornerShape(10.dp)
                            )
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SnapVM App Sources & Live Wine Packs",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Download Kron4ek Wine 9.0, Winlator glibc Sysroot, UEFI/OVMF firmware & customize upstream mirror URLs with SHA-256 verification.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                CORE_SETTINGS_SOURCES.forEach { assetId ->
                    val state = managedAssets[assetId]
                    val phase = state?.phase ?: AssetDownloadPhase.NOT_DOWNLOADED
                    val isBusy = phase == AssetDownloadPhase.DOWNLOADING || phase == AssetDownloadPhase.VERIFYING_SHA256
                    val isReady = phase == AssetDownloadPhase.VERIFIED_READY

                    Surface(
                        shape = tokens.nestedPanelShape(),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(
                            1.dp,
                            if (isReady) Color(0xFF22C55E).copy(alpha = 0.5f) else tokens.borderColor.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_source_row_${assetId.name.lowercase()}")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (isReady) Icons.Default.CheckCircle else Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    tint = if (isReady) Color(0xFF22C55E) else tokens.primaryAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = assetId.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = state?.downloadUrl ?: assetId.defaultUrl,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (isBusy && state != null) {
                                val pct = (state.progressFraction * 100f).toInt().coerceIn(0, 100)
                                LinearProgressIndicator(
                                    progress = { state.progressFraction.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = if (phase == AssetDownloadPhase.VERIFYING_SHA256) "Verifying SHA-256..." else "Downloading... $pct%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.primaryAccent
                                )
                            } else if (phase == AssetDownloadPhase.ERROR && !state?.errorMessage.isNullOrBlank()) {
                                Text(
                                    text = state?.errorMessage.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (isBusy) {
                                    OutlinedButton(
                                        onClick = { onCancelAssetDownload(assetId) },
                                        shape = tokens.buttonShape(),
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Cancel", style = MaterialTheme.typography.labelSmall)
                                    }
                                } else {
                                    FilledTonalButton(
                                        onClick = { onDownloadAsset(assetId) },
                                        colors = snapVmTonalButtonColors(tokens),
                                        shape = tokens.buttonShape(),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("settings_source_download_${assetId.name.lowercase()}")
                                    ) {
                                        Icon(
                                            imageVector = if (isReady) Icons.Default.Refresh else Icons.Default.CloudDownload,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (isReady) "Re-Download" else "Download",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = { editingAssetId = assetId },
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("settings_source_edit_${assetId.name.lowercase()}")
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit source URL", modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Edit URL", style = MaterialTheme.typography.labelSmall)
                                }
                                if (isReady) {
                                    IconButton(
                                        onClick = { onDeleteAsset(assetId) },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "Delete ${assetId.title}",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

                Button(
                    onClick = onOpenFullCatalog,
                    colors = snapVmPrimaryButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("settings_open_all_sources_catalog_btn")
                ) {
                    Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open All ${VmAssetId.entries.size} OS, Firmware & Wine Download Sources")
                }
            }
        }
    }

    val targetAsset = editingAssetId
    if (targetAsset != null) {
        val currentState = managedAssets[targetAsset]
        var urlDraft by remember(targetAsset) { mutableStateOf(currentState?.downloadUrl ?: targetAsset.defaultUrl) }
        var shaDraft by remember(targetAsset) { mutableStateOf(currentState?.expectedSha256 ?: targetAsset.expectedSha256) }
        AlertDialog(
            onDismissRequest = { editingAssetId = null },
            title = {
                Text("Edit Source: ${targetAsset.title}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = urlDraft,
                        onValueChange = { urlDraft = it },
                        label = { Text("HTTPS Source URL") },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("settings_source_url_input")
                    )
                    OutlinedTextField(
                        value = shaDraft,
                        onValueChange = { shaDraft = it },
                        label = { Text("Expected SHA-256 (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("settings_source_sha_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateAssetUrlOrHash(targetAsset, urlDraft.trim(), shaDraft.trim())
                        editingAssetId = null
                    },
                    modifier = Modifier.testTag("settings_source_save_btn")
                ) {
                    Text("Save Source")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { editingAssetId = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
