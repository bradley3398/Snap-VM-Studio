package com.ruralerides.snapvm.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class LogFilterChip(val label: String) {
    ALL("All"),
    ERRORS_ONLY("Errors Only"),
    WARNINGS("Warnings"),
    APT_PKG("APT / Pkg"),
    DESKTOP_PROOT("Desktop / PRoot"),
    X11_GPU("X11 / GPU"),
    AUDIO_SVC("Audio / Svc")
}

/**
 * Compact live severity badge button placed on every Linux container, Wine prefix, and QEMU VM card.
 */
@Composable
fun SnapAdvancedLogsBadgeButton(
    scope: SnapLinuxContainerLogStore.TargetScope,
    ownerId: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val health by remember(scope, ownerId) {
        SnapLinuxContainerLogStore.healthFlow(scope, ownerId)
    }.collectAsState()

    LaunchedEffect(scope, ownerId) {
        withContext(Dispatchers.IO) {
            SnapLinuxContainerLogStore.refreshHealthSummary(context.filesDir, scope, ownerId)
        }
    }

    val (label, bg, fg, borderCol) = when {
        health.errorCount > 0 -> Quad(
            "Logs • ${health.errorCount} Err${if (health.errorCount == 1) "" else "s"}",
            Color(0xFF3F1D1D),
            Color(0xFFFCA5A5),
            Color(0xFFEF4444)
        )
        health.warningCount > 0 -> Quad(
            "Logs • ${health.warningCount} Warn${if (health.warningCount == 1) "" else "s"}",
            Color(0xFF3B2F13),
            Color(0xFFFCD34D),
            Color(0xFFF59E0B)
        )
        else -> Quad(
            "Advanced Logs",
            Color(0xFF0F172A),
            Color(0xFFCBD5E1),
            Color(0xFF334155)
        )
    }

    OutlinedButton(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag("advanced_logs_btn_${scope.name.lowercase()}_$ownerId"),
        contentPadding = PaddingValues(horizontal = 10.dp),
        border = BorderStroke(1.dp, borderCol),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = bg)
    ) {
        Icon(
            imageVector = if (health.errorCount > 0) Icons.Default.ErrorOutline else Icons.Default.Warning,
            contentDescription = label,
            tint = fg,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

/**
 * Full Cyber Obsidian "Advanced Logs" Console & Live Diagnostics Sheet for SnapLinux, Wine, and QEMU.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SnapAdvancedLogsSheet(
    scope: SnapLinuxContainerLogStore.TargetScope,
    ownerId: String,
    displayTitle: String,
    onDismiss: () -> Unit,
    onExecuteAutoFix: (SnapLinuxContainerLogStore.AutoFixActionId) -> Unit = {},
    onAskSnapAi: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val health by remember(scope, ownerId) {
        SnapLinuxContainerLogStore.healthFlow(scope, ownerId)
    }.collectAsState()

    var entries by remember { mutableStateOf<List<SnapLinuxContainerLogStore.LogEntry>>(emptyList()) }
    var selectedFilter by remember { mutableStateOf(LogFilterChip.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var useRegex by remember { mutableStateOf(false) }
    var followLive by remember { mutableStateOf(true) }
    var wordWrap by remember { mutableStateOf(true) }
    var statusFeedback by remember { mutableStateOf<String?>(null) }
    var currentErrorCursor by remember { mutableIntStateOf(-1) }
    val listState = rememberLazyListState()

    suspend fun reloadLogs() {
        val loaded = withContext(Dispatchers.IO) {
            SnapLinuxContainerLogStore.refreshHealthSummary(context.filesDir, scope, ownerId)
            SnapLinuxContainerLogStore.loadEntries(context.filesDir, scope, ownerId)
        }
        entries = loaded
    }

    LaunchedEffect(scope, ownerId, health.lastUpdatedMs) {
        reloadLogs()
    }

    val filteredEntries by remember(entries, selectedFilter, searchQuery, useRegex) {
        derivedStateOf {
            val base = when (selectedFilter) {
                LogFilterChip.ALL -> entries
                LogFilterChip.ERRORS_ONLY -> entries.filter { it.severity == SnapLinuxContainerLogStore.LogSeverity.ERROR }
                LogFilterChip.WARNINGS -> entries.filter {
                    it.severity == SnapLinuxContainerLogStore.LogSeverity.WARN ||
                        it.severity == SnapLinuxContainerLogStore.LogSeverity.ERROR
                }
                LogFilterChip.APT_PKG -> entries.filter { it.channel == SnapLinuxContainerLogStore.LogChannel.PROVISION }
                LogFilterChip.DESKTOP_PROOT -> entries.filter {
                    it.channel == SnapLinuxContainerLogStore.LogChannel.DESKTOP ||
                        it.channel == SnapLinuxContainerLogStore.LogChannel.WINE ||
                        it.channel == SnapLinuxContainerLogStore.LogChannel.QEMU
                }
                LogFilterChip.X11_GPU -> entries.filter {
                    it.channel == SnapLinuxContainerLogStore.LogChannel.X11_GPU ||
                        it.channel == SnapLinuxContainerLogStore.LogChannel.DXVK_VKD3D ||
                        it.channel == SnapLinuxContainerLogStore.LogChannel.X11_WINE
                }
                LogFilterChip.AUDIO_SVC -> entries.filter {
                    it.channel == SnapLinuxContainerLogStore.LogChannel.AUDIO_SVC ||
                        it.channel == SnapLinuxContainerLogStore.LogChannel.QMP_SERIAL
                }
            }
            val q = searchQuery.trim()
            if (q.isEmpty()) base
            else if (useRegex) {
                val regex = runCatching { Regex(q, RegexOption.IGNORE_CASE) }.getOrNull()
                if (regex == null) base else base.filter { regex.containsMatchIn(it.rawLine) }
            } else {
                base.filter { it.rawLine.contains(q, ignoreCase = true) }
            }
        }
    }

    val errorIndices by remember(filteredEntries) {
        derivedStateOf {
            filteredEntries.mapIndexedNotNull { idx, e ->
                if (e.severity == SnapLinuxContainerLogStore.LogSeverity.ERROR) idx else null
            }
        }
    }

    LaunchedEffect(filteredEntries.size, followLive) {
        if (followLive && filteredEntries.isNotEmpty()) {
            listState.scrollToItem(filteredEntries.lastIndex)
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        statusFeedback = "Copied $label (${text.lineSequence().count()} lines)"
    }

    fun exportBundle(asZip: Boolean) {
        coroutineScope.launch {
            val outFile = withContext(Dispatchers.IO) {
                val exportDir = File(context.cacheDir, "log_exports").apply { mkdirs() }
                if (asZip) {
                    SnapLinuxContainerLogStore.exportAnonymizedBundleZip(
                        context.filesDir,
                        scope,
                        ownerId,
                        File(exportDir, "snapvm_${scope.name.lowercase()}_${ownerId}_logs.zip")
                    )
                } else {
                    SnapLinuxContainerLogStore.exportAnonymizedBundleTxt(
                        context.filesDir,
                        scope,
                        ownerId,
                        File(exportDir, "snapvm_${scope.name.lowercase()}_${ownerId}_logs.txt")
                    )
                }
            }
            statusFeedback = "Exported anonymized bundle: ${outFile.name} (${outFile.length() / 1024} KB)"
            runCatching {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = if (asZip) "application/zip" else "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(share, "Share SnapVM Logs"))
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF060B16),
        contentColor = Color(0xFFE2E8F0)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxSize(0.92f)
                .padding(horizontal = 12.dp)
                .testTag("snap_advanced_logs_sheet")
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Advanced Logs • $displayTitle",
                        color = Color(0xFF38BDF8),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${scope.label} • ${health.errorCount} Errors • ${health.warningCount} Warns" +
                            (health.lastExitCode?.let { " • Last Exit: $it" } ?: ""),
                        color = if (health.errorCount > 0) Color(0xFFFCA5A5) else Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                IconButton(onClick = { coroutineScope.launch { reloadLogs() } }, modifier = Modifier.testTag("logs_refresh_btn")) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Logs", tint = Color(0xFF38BDF8))
                }
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("logs_close_btn")) {
                    Icon(Icons.Default.Close, contentDescription = "Close Logs", tint = Color(0xFFCBD5E1))
                }
            }

            // Smart Error Diagnosis Banner
            if (health.diagnoses.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                val top = health.diagnoses.first()
                Surface(
                    color = Color(0xFF2B1316),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("logs_diagnosis_banner")
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.ErrorOutline, contentDescription = "Diagnosis", tint = Color(0xFFFCA5A5), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("[${top.code}] ${top.title}", color = Color(0xFFFEE2E2), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(top.explanation, color = Color(0xFFFECACA), fontSize = 11.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            top.actions.forEach { action ->
                                Button(
                                    onClick = { onExecuteAutoFix(action) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("logs_autofix_${action.name.lowercase()}"),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                                    contentPadding = PaddingValues(horizontal = 10.dp)
                                ) {
                                    Icon(Icons.Default.Build, contentDescription = action.label, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(action.label, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
            if (scope == SnapLinuxContainerLogStore.TargetScope.QEMU) {
                val qemuDiags = remember(entries) {
                    val joined = entries.takeLast(120).joinToString("\n") { it.rawLine }
                    com.ruralerides.snapvm.engine.SnapQemuHardeningEngine.diagnoseQemuStderr(joined)
                }
                if (qemuDiags.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    qemuDiags.forEach { d ->
                        Surface(
                            color = Color(0xFF1F1629),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.65f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 4.dp)
                                .testTag("logs_qemu_diag_${d.fixAction.name.lowercase()}")
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("QEMU Auto-Diagnosis: ${d.headline}", color = Color(0xFFFDE68A), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(d.explanation, color = Color(0xFFFEF3C7), fontSize = 11.sp)
                                Text("Suggested Fix: ${d.fixAction.label}", color = Color(0xFF38BDF8), fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Category Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LogFilterChip.entries.forEach { chip ->
                    val selected = selectedFilter == chip
                    FilterChip(
                        selected = selected,
                        onClick = { selectedFilter = chip },
                        label = { Text(chip.label, fontSize = 11.sp) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("logs_filter_${chip.name.lowercase()}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF0EA5E9).copy(alpha = 0.25f),
                            selectedLabelColor = Color(0xFF38BDF8),
                            containerColor = Color(0xFF0F172A),
                            labelColor = Color(0xFFCBD5E1)
                        ),
                        border = BorderStroke(1.dp, if (selected) Color(0xFF38BDF8) else Color(0xFF334155))
                    )
                }
            }

            // Search + Navigation Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search (${filteredEntries.size} matches)", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search Logs", modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("logs_search_input")
                )
                IconButton(
                    onClick = {
                        if (errorIndices.isNotEmpty()) {
                            val next = if (currentErrorCursor <= 0) errorIndices.lastIndex else currentErrorCursor - 1
                            currentErrorCursor = next
                            followLive = false
                            coroutineScope.launch { listState.animateScrollToItem(errorIndices[next]) }
                        }
                    },
                    modifier = Modifier.testTag("logs_prev_error_btn")
                ) {
                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous Error", tint = Color(0xFFFCA5A5))
                }
                IconButton(
                    onClick = {
                        if (errorIndices.isNotEmpty()) {
                            val next = if (currentErrorCursor >= errorIndices.lastIndex) 0 else currentErrorCursor + 1
                            currentErrorCursor = next
                            followLive = false
                            coroutineScope.launch { listState.animateScrollToItem(errorIndices[next]) }
                        }
                    },
                    modifier = Modifier.testTag("logs_next_error_btn")
                ) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next Error", tint = Color(0xFFFCA5A5))
                }
            }

            // Quick toggles row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = useRegex,
                    onClick = { useRegex = !useRegex },
                    label = { Text("Regex", fontSize = 11.sp) },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
                FilterChip(
                    selected = followLive,
                    onClick = { followLive = !followLive },
                    label = { Text("Follow Live", fontSize = 11.sp) },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
                FilterChip(
                    selected = wordWrap,
                    onClick = { wordWrap = !wordWrap },
                    label = { Text("Word Wrap", fontSize = 11.sp) },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }

            statusFeedback?.let { msg ->
                Text(msg, color = Color(0xFF34D399), fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp))
            }

            // 120 Hz Monospace Console
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF030712), RoundedCornerShape(8.dp))
                    .padding(6.dp)
            ) {
                if (filteredEntries.isEmpty()) {
                    Text(
                        text = "No log lines recorded yet for this filter. Launch, provision, or refresh to capture live output.",
                        color = Color(0xFF64748B),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.align(Alignment.Center).padding(16.dp)
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(
                            items = filteredEntries,
                            key = { idx, item -> "${item.id}_$idx" }
                        ) { idx, entry ->
                            val fg = when (entry.severity) {
                                SnapLinuxContainerLogStore.LogSeverity.ERROR -> Color(0xFFFCA5A5)
                                SnapLinuxContainerLogStore.LogSeverity.WARN -> Color(0xFFFCD34D)
                                SnapLinuxContainerLogStore.LogSeverity.INFO -> Color(0xFFCBD5E1)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 1.dp)
                            ) {
                                Text(
                                    text = "${idx + 1}".padStart(4, ' '),
                                    color = Color(0xFF475569),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = entry.rawLine,
                                    color = fg,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    fontFamily = FontFamily.Monospace,
                                    softWrap = wordWrap,
                                    maxLines = if (wordWrap) Int.MAX_VALUE else 1,
                                    overflow = if (wordWrap) TextOverflow.Clip else TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = Color(0xFF1E293B))
            Spacer(Modifier.height(6.dp))

            // Action Footer
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val errs = entries
                            .filter { it.severity == SnapLinuxContainerLogStore.LogSeverity.ERROR }
                            .joinToString("\n") { it.rawLine }
                            .ifBlank { "No errors recorded." }
                        copyToClipboard("Errors", errs)
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("logs_copy_errors_btn"),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy Errors", modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy Errors", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = {
                        copyToClipboard("Filtered Logs", filteredEntries.joinToString("\n") { it.rawLine })
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("logs_copy_filtered_btn"),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy Filtered", modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy Filtered", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { exportBundle(asZip = false) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("logs_export_txt_btn"),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = "Export TXT", modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Export .txt", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { exportBundle(asZip = true) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("logs_export_zip_btn"),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = "Export ZIP", modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Export .zip", fontSize = 11.sp)
                }
                Button(
                    onClick = {
                        coroutineScope.launch {
                            val ctxText = withContext(Dispatchers.IO) {
                                SnapLinuxContainerLogStore.buildSnapAiErrorContext(context.filesDir, scope, ownerId)
                            }
                            onAskSnapAi(ctxText)
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("logs_ask_snapai_btn"),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = "Ask SnapAI", modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Ask SnapAI", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = {
                        coroutineScope.launch {
                            withContext(Dispatchers.IO) {
                                SnapLinuxContainerLogStore.clearLogs(context.filesDir, scope, ownerId)
                            }
                            entries = emptyList()
                            statusFeedback = "Logs cleared."
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("logs_clear_btn"),
                    border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.6f)),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = "Clear Logs", tint = Color(0xFFFCA5A5), modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Clear", color = Color(0xFFFCA5A5), fontSize = 11.sp)
                }
            }
        }
    }
}
