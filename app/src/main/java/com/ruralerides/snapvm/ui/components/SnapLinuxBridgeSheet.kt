package com.ruralerides.snapvm.ui.components

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxFastSnapshotEngine
import com.ruralerides.snapvm.engine.SnapShellEngine
import com.ruralerides.snapvm.engine.VncClient
import com.ruralerides.snapvm.engine.WinlatorXServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

enum class SnapLinuxBridgeTab(val label: String) {
    CLIPBOARD("Clipboard"),
    FILES("SnapShared"),
    SNAPSHOTS("Snapshots"),
    ENGINE("Engine")
}

/**
 * Unified Android <-> Linux Bridge & Fast Checkpoint Sheet:
 * 1. Shared Android <-> Linux X11 Clipboard (auto-sync toggle, push/paste, pull, direct type)
 * 2. Zero-permission SAF File Bridge for `~/SnapShared` (import from Android, export to Android, copy Linux path)
 * 3. One-tap Container Fast Checkpoints & Fast Resume (~1-2s save & restore)
 */
@Composable
fun SnapLinuxBridgeSheet(
    initialTab: SnapLinuxBridgeTab,
    xServer: WinlatorXServer?,
    vncClient: VncClient? = null,
    containerDir: File?,
    autoSyncClipboard: Boolean,
    onToggleAutoSyncClipboard: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    // Clipboard state
    var androidClip by remember { mutableStateOf("") }
    var linuxClip by remember { mutableStateOf("") }

    // Files state
    val sharedDir = remember(context) { SnapShellEngine.sharedDir(context.filesDir) }
    var sharedFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var pendingExportFile by remember { mutableStateOf<File?>(null) }

    // Snapshots state
    var checkpointLabel by remember { mutableStateOf("") }
    var checkpoints by remember { mutableStateOf<List<SnapLinuxFastSnapshotEngine.FastCheckpoint>>(emptyList()) }
    var isWorking by remember { mutableStateOf(false) }

    suspend fun refreshAll() {
        androidClip = runCatching { SnapApiBridgeServer.readClipboardText(context) }.getOrDefault("")
        linuxClip = vncClient?.guestClipboardText?.value?.takeIf { it.isNotEmpty() }
            ?: xServer?.getLatestClipboardText().orEmpty()
        val (files, loadedCheckpoints) = withContext(Dispatchers.IO) {
            val fList = sharedDir.listFiles()
                ?.filter { it.isFile }
                ?.sortedByDescending { it.lastModified() }
                ?: emptyList()
            val cList = containerDir?.let { SnapLinuxFastSnapshotEngine.listFastCheckpoints(it) }.orEmpty()
            fList to cList
        }
        sharedFiles = files
        checkpoints = loadedCheckpoints
    }

    LaunchedEffect(activeTab, containerDir) {
        refreshAll()
    }

    // Zero-permission SAF Import from Android -> SnapShared
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isWorking = true
            val resultMsg = withContext(Dispatchers.IO) {
                runCatching {
                    val displayName = resolveSafDisplayName(context, uri)
                        .replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
                        .ifBlank { "imported_${System.currentTimeMillis()}.bin" }
                    val target = File(sharedDir, displayName)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("Unable to open selected document stream.")
                    "Imported '${target.name}' -> /root/SnapShared/${target.name}"
                }.getOrElse { "Import failed: ${it.message}" }
            }
            statusBanner = resultMsg
            refreshAll()
            isWorking = false
        }
    }

    // Zero-permission SAF Export from SnapShared -> Android Downloads/Storage
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val src = pendingExportFile
        pendingExportFile = null
        if (uri == null || src == null || !src.isFile) return@rememberLauncherForActivityResult
        scope.launch {
            isWorking = true
            val resultMsg = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        src.inputStream().use { inp -> inp.copyTo(out) }
                    } ?: error("Unable to open destination file stream.")
                    "Exported '${src.name}' to Android storage."
                }.getOrElse { "Export failed: ${it.message}" }
            }
            statusBanner = resultMsg
            isWorking = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF0A121D),
            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 560.dp)
                .heightIn(max = 620.dp)
                .testTag("snaplinux_bridge_sheet")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "SnapLinux Bridge & Checkpoints",
                            color = Color(0xFFF8FAFC),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Live Android clipboard • ~/SnapShared • Fast checkpoints",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("bridge_sheet_close_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close bridge sheet",
                            tint = Color(0xFFCBD5E1)
                        )
                    }
                }

                // 3-Tab Segmented Row (48.dp touch height)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SnapLinuxBridgeTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        Surface(
                            onClick = { activeTab = tab },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) Color(0xFF0EA5E9).copy(alpha = 0.22f) else Color(0xFF111C2D),
                            border = BorderStroke(
                                1.dp,
                                if (selected) Color(0xFF38BDF8) else Color(0xFF1E293B)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("bridge_tab_${tab.name.lowercase()}")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = tab.label,
                                    color = if (selected) Color(0xFF38BDF8) else Color(0xFFCBD5E1),
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                if (!statusBanner.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF0F293A),
                        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = statusBanner.orEmpty(),
                            color = Color(0xFFE0F2FE),
                            fontSize = 11.5.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                when (activeTab) {
                    SnapLinuxBridgeTab.CLIPBOARD -> {
                        ClipboardBridgePane(
                            androidClip = androidClip,
                            linuxClip = linuxClip,
                            autoSync = autoSyncClipboard,
                            onToggleAutoSync = onToggleAutoSyncClipboard,
                            onRefresh = { scope.launch { refreshAll() } },
                            onPushAndPaste = {
                                val text = runCatching { SnapApiBridgeServer.readClipboardText(context) }.getOrDefault("")
                                androidClip = text
                                val hasBackend = vncClient != null || xServer != null || SnapLinuxDesktopSessionManager.hasActiveDisplayBackend()
                                if (text.isNotEmpty() && hasBackend) {
                                    SnapLinuxDesktopSessionManager.setHostClipboardText(text)
                                    // Send Control_L + v chord into focused Linux app
                                    SnapLinuxDesktopSessionManager.injectKeyEvent(0xFFE3, true)
                                    SnapLinuxDesktopSessionManager.injectKeyEvent(0x0076, true)
                                    SnapLinuxDesktopSessionManager.injectKeyEvent(0x0076, false)
                                    SnapLinuxDesktopSessionManager.injectKeyEvent(0xFFE3, false)
                                    statusBanner = "Synced ${text.length} chars & sent Ctrl+V to Linux."
                                } else {
                                    statusBanner = "Android clipboard is currently empty."
                                }
                            },
                            onTypeToLinux = {
                                val text = runCatching { SnapApiBridgeServer.readClipboardText(context) }.getOrDefault("")
                                androidClip = text
                                val hasBackend = vncClient != null || xServer != null || SnapLinuxDesktopSessionManager.hasActiveDisplayBackend()
                                if (text.isNotEmpty() && hasBackend) {
                                    SnapLinuxDesktopSessionManager.setHostClipboardText(text)
                                    val clipped = text.take(512)
                                    clipped.forEach { ch ->
                                        val sym = when (ch) {
                                            '\n', '\r' -> 0xFF0D
                                            '\t' -> 0xFF09
                                            else -> if (ch.code in 0x20..0x7E) ch.code else 0
                                        }
                                        if (sym != 0) {
                                            val needsShift = ch in 'A'..'Z' || ch in "!@#$%^&*()_+{}|:\"<>?~"
                                            if (needsShift) SnapLinuxDesktopSessionManager.injectKeyEvent(0xFFE1, true)
                                            SnapLinuxDesktopSessionManager.injectKeyEvent(sym, true)
                                            SnapLinuxDesktopSessionManager.injectKeyEvent(sym, false)
                                            if (needsShift) SnapLinuxDesktopSessionManager.injectKeyEvent(0xFFE1, false)
                                        }
                                    }
                                    statusBanner = "Typed ${clipped.length} chars into focused Linux window."
                                } else {
                                    statusBanner = "Android clipboard is currently empty."
                                }
                            },
                            onPullFromLinux = {
                                val latest = vncClient?.guestClipboardText?.value?.takeIf { it.isNotEmpty() }
                                    ?: xServer?.getLatestClipboardText().orEmpty()
                                linuxClip = latest
                                if (latest.isNotEmpty()) {
                                    SnapApiBridgeServer.writeClipboardText(context, latest)
                                    androidClip = latest
                                    statusBanner = "Pulled ${latest.length} chars from Linux to Android clipboard."
                                } else {
                                    statusBanner = "Copy text inside Linux first (Ctrl+C or terminal Copy)."
                                }
                            }
                        )
                    }

                    SnapLinuxBridgeTab.FILES -> {
                        FileBridgePane(
                            files = sharedFiles,
                            isWorking = isWorking,
                            onImport = { importLauncher.launch(arrayOf("*/*")) },
                            onExport = { file ->
                                pendingExportFile = file
                                exportLauncher.launch(file.name)
                            },
                            onCopyGuestPath = { file ->
                                val guestPath = "/root/SnapShared/${file.name}"
                                SnapApiBridgeServer.writeClipboardText(context, guestPath)
                                SnapLinuxDesktopSessionManager.setHostClipboardText(guestPath)
                                statusBanner = "Copied path: $guestPath"
                            },
                            onDelete = { file ->
                                scope.launch {
                                    val deleted = withContext(Dispatchers.IO) { runCatching { file.delete() }.getOrDefault(false) }
                                    if (deleted) {
                                        statusBanner = "Deleted '${file.name}' from SnapShared."
                                        refreshAll()
                                    }
                                }
                            }
                        )
                    }

                    SnapLinuxBridgeTab.SNAPSHOTS -> {
                        SnapshotsBridgePane(
                            label = checkpointLabel,
                            onLabelChange = { checkpointLabel = it },
                            checkpoints = checkpoints,
                            isWorking = isWorking,
                            onSaveCheckpoint = {
                                scope.launch {
                                    isWorking = true
                                    val res = SnapLinuxDesktopSessionManager.createFastCheckpoint(checkpointLabel)
                                    statusBanner = res.fold(
                                        onSuccess = { chk ->
                                            checkpointLabel = ""
                                            "Saved '${chk.label}' (${chk.formattedSize}, ${chk.fileCount} files)."
                                        },
                                        onFailure = { "Checkpoint failed: ${it.message}" }
                                    )
                                    refreshAll()
                                    isWorking = false
                                }
                            },
                            onRestoreCheckpoint = { chk ->
                                isWorking = true
                                statusBanner = "Restoring '${chk.label}' & fast-resuming..."
                                SnapLinuxDesktopSessionManager.restoreCheckpointAndFastResume(
                                    context = context,
                                    checkpointId = chk.id
                                ) { res ->
                                    isWorking = false
                                    if (res.isSuccess) {
                                        onDismiss()
                                    } else {
                                        statusBanner = "Restore failed: ${res.exceptionOrNull()?.message}"
                                    }
                                }
                            },
                            onDeleteCheckpoint = { chk ->
                                containerDir?.let { dir ->
                                    scope.launch {
                                        isWorking = true
                                        withContext(Dispatchers.IO) {
                                            SnapLinuxFastSnapshotEngine.deleteFastCheckpoint(dir, chk.id)
                                        }
                                        statusBanner = "Deleted checkpoint '${chk.label}'."
                                        refreshAll()
                                        isWorking = false
                                    }
                                }
                            }
                        )
                    }

                    SnapLinuxBridgeTab.ENGINE -> {
                        LinuxPhase3RuntimePanel(
                            containerId = containerDir?.name ?: "snaplinux_default",
                            filesDir = context.filesDir,
                            containerRootfsDir = containerDir,
                            onStatusMessage = { msg -> statusBanner = msg }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipboardBridgePane(
    androidClip: String,
    linuxClip: String,
    autoSync: Boolean,
    onToggleAutoSync: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onPushAndPaste: () -> Unit,
    onTypeToLinux: () -> Unit,
    onPullFromLinux: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF111C2D),
            border = BorderStroke(1.dp, Color(0xFF1E293B)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto-Sync Android ↔ Linux Clipboard",
                        color = Color(0xFFF1F5F9),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Syncs clipboard automatically when copying in either OS",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp
                    )
                }
                Switch(
                    checked = autoSync,
                    onCheckedChange = onToggleAutoSync,
                    colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF0EA5E9)),
                    modifier = Modifier.testTag("clipboard_autosync_switch")
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF0F172A),
            border = BorderStroke(1.dp, Color(0xFF1E293B)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("ANDROID CLIPBOARD", color = Color(0xFF38BDF8), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onRefresh, modifier = Modifier.testTag("clipboard_refresh_btn")) {
                        Icon(Icons.Rounded.Sync, contentDescription = "Refresh clipboard", tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                    }
                }
                Text(
                    text = androidClip.ifBlank { "(Empty)" },
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onPushAndPaste,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9)),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("clipboard_push_paste_btn")
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Paste to Linux", fontSize = 12.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onTypeToLinux,
                        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("clipboard_type_btn")
                    ) {
                        Icon(Icons.Rounded.Keyboard, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Type Text", color = Color(0xFFE2E8F0), fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF0F172A),
            border = BorderStroke(1.dp, Color(0xFF1E293B)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("LINUX X11 CLIPBOARD", color = Color(0xFF34D399), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = linuxClip.ifBlank { "(Nothing copied from Linux yet)" },
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                OutlinedButton(
                    onClick = onPullFromLinux,
                    border = BorderStroke(1.dp, Color(0xFF34D399).copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("clipboard_pull_btn")
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Pull Linux Clipboard to Android", color = Color(0xFFE2E8F0), fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun FileBridgePane(
    files: List<File>,
    isWorking: Boolean,
    onImport: () -> Unit,
    onExport: (File) -> Unit,
    onCopyGuestPath: (File) -> Unit,
    onDelete: (File) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.FolderShared, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
                Column {
                    Text("/root/SnapShared", color = Color(0xFFF1F5F9), fontSize = 13.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    Text("${files.size} shared file(s) • Zero-permission SAF bridge", color = Color(0xFF94A3B8), fontSize = 11.sp)
                }
            }
            Button(
                onClick = onImport,
                enabled = !isWorking,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9)),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("file_bridge_import_btn")
            ) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import", fontSize = 12.sp)
            }
        }

        if (files.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF0F172A),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "No files in SnapShared yet. Tap Import to send any Android document, archive, or script directly into /root/SnapShared inside Linux.",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 310.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(files, key = { it.absolutePath }) { file ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF111C2D),
                        border = BorderStroke(1.dp, Color(0xFF1E293B)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.name,
                                    color = Color(0xFFF1F5F9),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = formatFileBytes(file.length()),
                                    color = Color(0xFF94A3B8),
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            IconButton(
                                onClick = { onCopyGuestPath(file) },
                                modifier = Modifier.testTag("file_copy_path_${file.name}")
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy Linux path", tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { onExport(file) },
                                modifier = Modifier.testTag("file_export_${file.name}")
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = "Export to Android", tint = Color(0xFF34D399), modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { onDelete(file) },
                                modifier = Modifier.testTag("file_delete_${file.name}")
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete shared file", tint = Color(0xFFEF4444), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SnapshotsBridgePane(
    label: String,
    onLabelChange: (String) -> Unit,
    checkpoints: List<SnapLinuxFastSnapshotEngine.FastCheckpoint>,
    isWorking: Boolean,
    onSaveCheckpoint: () -> Unit,
    onRestoreCheckpoint: (SnapLinuxFastSnapshotEngine.FastCheckpoint) -> Unit,
    onDeleteCheckpoint: (SnapLinuxFastSnapshotEngine.FastCheckpoint) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = label,
                onValueChange = onLabelChange,
                singleLine = true,
                placeholder = { Text("Checkpoint name (optional)", fontSize = 12.sp, color = Color(0xFF64748B)) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color(0xFF38BDF8),
                    unfocusedBorderColor = Color(0xFF334155),
                    focusedTextColor = Color(0xFFF8FAFC),
                    unfocusedTextColor = Color(0xFFF8FAFC)
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("snapshot_label_input")
            )
            Button(
                onClick = onSaveCheckpoint,
                enabled = !isWorking,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
                modifier = Modifier
                    .height(52.dp)
                    .testTag("snapshot_save_fast_btn")
            ) {
                if (isWorking) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                } else {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text("Save", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (checkpoints.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF0F172A),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.History, contentDescription = null, tint = Color(0xFF38BDF8))
                    Text(
                        text = "Save a 1-tap Fast Checkpoint before testing packages or themes. Captures /root workspace, panel config, and warm-boot state in ~1 second.",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(checkpoints, key = { it.id }) { chk ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF111C2D),
                        border = BorderStroke(1.dp, Color(0xFF1E293B)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = chk.label,
                                    color = Color(0xFFF8FAFC),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${chk.formattedTime} • ${chk.formattedSize} • ${chk.resolutionLabel}",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                if (chk.openWindows.isNotEmpty()) {
                                    Text(
                                        text = "Apps: ${chk.openWindows.take(3).joinToString(", ")}",
                                        color = Color(0xFF38BDF8),
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Button(
                                onClick = { onRestoreCheckpoint(chk) },
                                enabled = !isWorking,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9)),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("snapshot_restore_${chk.id}")
                            ) {
                                Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Resume", fontSize = 11.5.sp)
                            }
                            IconButton(
                                onClick = { onDeleteCheckpoint(chk) },
                                enabled = !isWorking,
                                modifier = Modifier.testTag("snapshot_delete_${chk.id}")
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete checkpoint", tint = Color(0xFFEF4444), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun resolveSafDisplayName(context: Context, uri: Uri): String {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "shared_file.bin"
}

private fun formatFileBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}
