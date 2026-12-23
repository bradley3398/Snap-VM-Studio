package com.ruralerides.snapvm.ui.components

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.engine.SnapResumableDownloadEngine
import com.ruralerides.snapvm.engine.SnapStorageHygieneEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VisualStorageAndHygieneCard(
    hasRunningVm: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var report by remember { mutableStateOf<SnapStorageHygieneEngine.VisualStorageMapReport?>(null) }
    var busyLabel by remember { mutableStateOf<String?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    fun refreshScan() {
        scope.launch {
            busyLabel = "Scanning storage..."
            val scanned = withContext(Dispatchers.IO) {
                SnapStorageHygieneEngine.scanVisualStorageMap(context.filesDir, context.cacheDir)
            }
            report = scanned
            busyLabel = null
        }
    }

    LaunchedEffect(Unit) { refreshScan() }

    val offlineImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busyLabel = "Importing offline package via SAF..."
            val result = withContext(Dispatchers.IO) {
                val displayName = resolveSafDisplayName(context, uri)
                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .ifBlank { "imported_asset_${System.currentTimeMillis()}.bin" }
                val destDir = File(context.filesDir, "offline_imports").apply { mkdirs() }
                val destFile = File(destDir, displayName)
                SnapResumableDownloadEngine.importLocalFileFromSafUri(
                    context = context,
                    sourceUri = uri,
                    destinationFile = destFile
                )
            }
            statusBanner = when (result) {
                is SnapResumableDownloadEngine.DownloadResult.Success ->
                    "Imported ${result.file.name} (${SnapStorageHygieneEngine.formatBytesHuman(result.totalBytes)}) • SHA-256 ${result.sha256Hex.take(12)}…"
                is SnapResumableDownloadEngine.DownloadResult.Cancelled ->
                    "Offline import cancelled."
                is SnapResumableDownloadEngine.DownloadResult.Failure ->
                    result.errorMessage
            }
            refreshScan()
        }
    }

    val categoryColors = remember {
        mapOf(
            SnapStorageHygieneEngine.StorageCategory.LINUX_CONTAINERS to Color(0xFF0EA5E9),
            SnapStorageHygieneEngine.StorageCategory.WINE_PREFIXES to Color(0xFF8B5CF6),
            SnapStorageHygieneEngine.StorageCategory.QEMU_VM_BUNDLES to Color(0xFF10B981),
            SnapStorageHygieneEngine.StorageCategory.SHADER_AND_JIT_CACHES to Color(0xFFF59E0B),
            SnapStorageHygieneEngine.StorageCategory.DOWNLOADS_AND_TEMP to Color(0xFFEF4444)
        )
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("visual_storage_hygiene_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Storage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Visual Storage Map & Hygiene",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = report?.let {
                                "Total app storage: ${SnapStorageHygieneEngine.formatBytesHuman(it.totalBytes)} • ${it.compactableQcow2Files.size} QCOW2 disks"
                            } ?: "Calculating exact container & disk footprint…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = { refreshScan() },
                    enabled = busyLabel == null,
                    modifier = Modifier.testTag("storage_map_refresh_button")
                ) {
                    if (busyLabel != null) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh storage map")
                    }
                }
            }

            report?.let { snap ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    val nonEmpty = snap.slices.filter { it.bytes > 0L }
                    if (nonEmpty.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.outlineVariant)
                        )
                    } else {
                        nonEmpty.forEach { slice ->
                            Box(
                                modifier = Modifier
                                    .weight(slice.shareFraction.coerceAtLeast(0.03f))
                                    .fillMaxHeight()
                                    .background(categoryColors[slice.category] ?: MaterialTheme.colorScheme.primary)
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    snap.slices.forEach { slice ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(categoryColors[slice.category] ?: MaterialTheme.colorScheme.primary)
                                )
                                Text(
                                    text = "${slice.category.label} (${slice.fileCount})",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = SnapStorageHygieneEngine.formatBytesHuman(slice.bytes),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                busyLabel = "Sweeping orphaned .part & temp files..."
                                val swept = withContext(Dispatchers.IO) {
                                    SnapStorageHygieneEngine.sweepOrphanedTempAndPartFiles(
                                        filesDir = context.filesDir,
                                        cacheDir = context.cacheDir,
                                        includeShaderCaches = false
                                    )
                                }
                                statusBanner = if (swept.deletedFiles > 0) {
                                    "Swept ${swept.deletedFiles} orphaned file(s), reclaimed ${SnapStorageHygieneEngine.formatBytesHuman(swept.reclaimedBytes)}."
                                } else {
                                    "Storage clean — 0 orphaned .part or temp files found."
                                }
                                refreshScan()
                            }
                        },
                        enabled = busyLabel == null,
                        modifier = Modifier.testTag("sweep_orphans_button")
                    ) {
                        Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(
                            if (snap.orphanedTempCount > 0) {
                                "Sweep Orphans (${SnapStorageHygieneEngine.formatBytesHuman(snap.orphanedTempBytes)})"
                            } else {
                                "Sweep Orphans"
                            }
                        )
                    }

                    val largestQcow2 = snap.compactableQcow2Files.firstOrNull()
                    if (largestQcow2 != null) {
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    busyLabel = "Compacting ${largestQcow2.name}..."
                                    val (_, msg) = withContext(Dispatchers.IO) {
                                        SnapStorageHygieneEngine.compactStoppedVmQcow2(
                                            context = context,
                                            diskPath = largestQcow2.absolutePath,
                                            isVmRunning = hasRunningVm
                                        )
                                    }
                                    statusBanner = msg
                                    refreshScan()
                                }
                            },
                            enabled = busyLabel == null && !hasRunningVm,
                            modifier = Modifier.testTag("compact_qcow2_button")
                        ) {
                            Icon(Icons.Default.Compress, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Compact ${largestQcow2.name}")
                        }
                    }

                    OutlinedButton(
                        onClick = { offlineImportLauncher.launch(arrayOf("*/*")) },
                        enabled = busyLabel == null,
                        modifier = Modifier.testTag("import_offline_saf_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Import Offline Package (SAF)")
                    }
                }
            }

            busyLabel?.let { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            statusBanner?.let { banner ->
                Text(
                    text = banner,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun resolveSafDisplayName(context: android.content.Context, uri: Uri): String {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "offline_asset.bin"
}
