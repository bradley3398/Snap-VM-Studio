package com.ruralerides.snapvm.ui.components

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.WineAudioDriverOption
import com.ruralerides.snapvm.engine.WineBrowserRoot
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WinePrefixFileBrowser
import com.ruralerides.snapvm.engine.WinePrefixFileEntry
import com.ruralerides.snapvm.engine.WineProcessInspector
import com.ruralerides.snapvm.engine.WineRunningProcessInfo
import com.ruralerides.snapvm.engine.WineShortcutPin
import com.ruralerides.snapvm.engine.WineShortcutStore
import com.ruralerides.snapvm.engine.WineWindowSummary
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WineTaskManagerSheet(
    vm: VirtualMachineEntity,
    prefixDir: File,
    mappedWindows: List<WineWindowSummary>,
    onFocusWindow: (Int) -> Unit,
    onToggleMinimizeWindow: (Int) -> Unit,
    onCloseWindow: (Int) -> Unit,
    onRestartWineserver: () -> Unit,
    onLaunchTaskmgrExe: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var processes by remember { mutableStateOf<List<WineRunningProcessInfo>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(prefixDir, refreshTick) {
        while (isActive) {
            processes = withContext(Dispatchers.IO) {
                WineProcessInspector.listPrefixProcesses(prefixDir)
            }
            delay(2000L)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.surfaceColor,
        modifier = Modifier.testTag("wine_task_manager_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Wine Live Task Manager",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "${vm.name} • ${processes.size} live /proc processes • ${mappedWindows.size} X11 windows",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
                IconButton(
                    onClick = { refreshTick++ },
                    modifier = Modifier.minimumInteractiveComponentSize().testTag("wine_taskmgr_refresh_btn")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Processes", tint = tokens.primaryAccent)
                }
            }

            statusMessage?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = tokens.primaryAccent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textPrimary,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = {
                        onRestartWineserver()
                        statusMessage = "Restarted wineserver for ${vm.name}."
                        refreshTick++
                    },
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("wine_taskmgr_restart_server_btn")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Restart Wineserver")
                }
                OutlinedButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            var killed = 0
                            processes.filter { !it.isCoreDaemon }.forEach { p ->
                                if (WineProcessInspector.killProcessByPid(p.pid, forceKill = true)) killed++
                            }
                            withContext(Dispatchers.Main) {
                                statusMessage = "Terminated $killed user Wine process(es)."
                                refreshTick++
                            }
                        }
                    },
                    shape = tokens.buttonShape(),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("wine_taskmgr_kill_apps_btn")
                ) {
                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Kill All Apps")
                }
                OutlinedButton(
                    onClick = onLaunchTaskmgrExe,
                    shape = tokens.buttonShape(),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("wine_taskmgr_launch_win_btn")
                ) {
                    Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open taskmgr.exe")
                }
            }

            if (mappedWindows.isNotEmpty()) {
                HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))
                Text(
                    text = "ACTIVE X11 WINDOWS (${mappedWindows.size})",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.secondaryAccent
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    mappedWindows.forEach { win ->
                        Surface(
                            shape = tokens.nestedPanelShape(),
                            color = tokens.backgroundColor,
                            border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = win.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tokens.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "WID 0x${win.windowId.toString(16)} • ${if (win.isMinimized) "Minimized" else if (win.isFocused) "Focused" else "Open"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = tokens.textSecondary
                                    )
                                }
                                TextButton(onClick = { onFocusWindow(win.windowId) }) { Text("Focus") }
                                TextButton(onClick = { onToggleMinimizeWindow(win.windowId) }) {
                                    Text(if (win.isMinimized) "Restore" else "Min")
                                }
                                IconButton(
                                    onClick = { onCloseWindow(win.windowId) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Close ${win.title}", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))
            Text(
                text = "LIVE LINUX /PROC PROCESSES (${processes.size})",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            if (processes.isEmpty()) {
                Text(
                    text = "No active Wine processes detected in /proc for this prefix.",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    processes.forEach { proc ->
                        Surface(
                            shape = tokens.nestedPanelShape(),
                            color = tokens.backgroundColor,
                            border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth().testTag("wine_proc_row_${proc.pid}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${proc.imageName}${if (proc.isCoreDaemon) " (Core)" else ""}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "PID ${proc.pid} • ${proc.rssMb} MB RSS • ${proc.threads} thr • State ${proc.stateCode}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = tokens.textSecondary
                                    )
                                }
                                Button(
                                    onClick = {
                                        scope.launch(Dispatchers.IO) {
                                            val ok = WineProcessInspector.killProcessByPid(proc.pid, forceKill = true)
                                            withContext(Dispatchers.Main) {
                                                statusMessage = if (ok) "Killed ${proc.imageName} (PID ${proc.pid})." else "Could not signal PID ${proc.pid}."
                                                refreshTick++
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = Color.White
                                    ),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.heightIn(min = 40.dp).testTag("wine_kill_pid_${proc.pid}")
                                ) {
                                    Text("Kill", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.heightIn(min = 18.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WinePrefixFileBrowserSheet(
    vm: VirtualMachineEntity,
    filesDir: File,
    prefixDir: File,
    onRunInWine: (String) -> Unit,
    onPinnedChanged: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedRoot by remember { mutableStateOf(WineBrowserRoot.DRIVE_E) }
    var rootDir by remember(selectedRoot, prefixDir) {
        mutableStateOf(WinePrefixFileBrowser.resolveRootDir(filesDir, prefixDir, selectedRoot))
    }
    var currentDir by remember(rootDir) { mutableStateOf(rootDir) }
    var entries by remember { mutableStateOf<List<WinePrefixFileEntry>>(emptyList()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderDraft by remember { mutableStateOf("") }
    var pendingExportEntry by remember { mutableStateOf<WinePrefixFileEntry?>(null) }

    LaunchedEffect(rootDir, currentDir, selectedRoot, refreshTick) {
        entries = withContext(Dispatchers.IO) {
            WinePrefixFileBrowser.listDirectory(rootDir, currentDir, selectedRoot)
        }
    }

    val importPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                var displayName = "imported_file.bin"
                runCatching {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) displayName = c.getString(idx) ?: displayName
                        }
                    }
                }
                val saved = context.contentResolver.openInputStream(uri)?.use { input ->
                    WinePrefixFileBrowser.importFromStream(currentDir, displayName, input)
                }
                withContext(Dispatchers.Main) {
                    statusMessage = if (saved != null) "Imported '${saved.name}' into ${selectedRoot.driveLetter}" else "Import failed."
                    refreshTick++
                }
            }
        }
    }

    val exportPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val src = pendingExportEntry
        pendingExportEntry = null
        if (uri != null && src != null) {
            scope.launch(Dispatchers.IO) {
                val ok = context.contentResolver.openOutputStream(uri)?.use { out ->
                    WinePrefixFileBrowser.exportToStream(src.file, out)
                } == true
                withContext(Dispatchers.Main) {
                    statusMessage = if (ok) "Exported '${src.name}' to Android storage." else "Export failed."
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.surfaceColor,
        modifier = Modifier.testTag("wine_file_browser_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Wine Prefix File Browser",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Text(
                text = WinePrefixFileBrowser.toWindowsPath(rootDir, currentDir, selectedRoot),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = tokens.secondaryAccent
            )

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                WineBrowserRoot.entries.forEach { root ->
                    FilterChip(
                        selected = selectedRoot == root,
                        onClick = { selectedRoot = root },
                        label = { Text(root.label, maxLines = 1) },
                        modifier = Modifier.testTag("wine_fb_root_${root.name.lowercase(Locale.ROOT)}")
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val canGoUp = runCatching { currentDir.canonicalPath != rootDir.canonicalPath }.getOrDefault(false)
                if (canGoUp) {
                    OutlinedButton(
                        onClick = {
                            currentDir.parentFile?.takeIf { WinePrefixFileBrowser.isWithinRoot(rootDir, it) }?.let {
                                currentDir = it
                            }
                        },
                        shape = tokens.buttonShape(),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("wine_fb_up_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Up")
                    }
                }
                Button(
                    onClick = { importPicker.launch(arrayOf("*/*")) },
                    colors = snapVmPrimaryButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("wine_fb_import_btn")
                ) {
                    Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import from Android")
                }
                FilledTonalButton(
                    onClick = { showNewFolderDialog = true },
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("wine_fb_mkdir_btn")
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New Folder")
                }
            }

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF34D399)
                )
            }

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

            if (entries.isEmpty()) {
                Text(
                    text = "Folder is empty. Tap 'Import from Android' to copy .exe, .msi, saves, or mods into this Wine drive.",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    entries.forEach { entry ->
                        Surface(
                            shape = tokens.nestedPanelShape(),
                            color = tokens.backgroundColor,
                            border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (entry.isDirectory) {
                                        currentDir = entry.file
                                    } else if (entry.isLaunchable) {
                                        onRunInWine(entry.windowsPath)
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (entry.isDirectory) Icons.Default.Folder else Icons.Default.Description,
                                    contentDescription = null,
                                    tint = if (entry.isDirectory) Color(0xFFFBBF24) else tokens.primaryAccent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tokens.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (entry.isDirectory) "Folder" else formatFileSizeCompact(entry.sizeBytes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                                if (entry.isLaunchable) {
                                    IconButton(
                                        onClick = { onRunInWine(entry.windowsPath) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "Run ${entry.name}", tint = Color(0xFF34D399))
                                    }
                                    IconButton(
                                        onClick = {
                                            scope.launch(Dispatchers.IO) {
                                                val title = entry.file.nameWithoutExtension.ifBlank { entry.name }
                                                WineShortcutStore.pinShortcut(
                                                    filesDir,
                                                    vm.id,
                                                    WineShortcutPin(
                                                        id = "pin_${entry.windowsPath.hashCode()}",
                                                        title = title,
                                                        guestCommand = entry.windowsPath,
                                                        sourceLabel = entry.windowsPath
                                                    )
                                                )
                                                WineShortcutStore.createDesktopBatShortcut(prefixDir, title, entry.windowsPath)
                                                withContext(Dispatchers.Main) {
                                                    statusMessage = "Pinned '$title' & created Desktop .bat shortcut."
                                                    onPinnedChanged()
                                                }
                                            }
                                        },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Default.PushPin, contentDescription = "Pin ${entry.name}", tint = Color(0xFF38BDF8))
                                    }
                                }
                                if (!entry.isDirectory) {
                                    IconButton(
                                        onClick = {
                                            pendingExportEntry = entry
                                            exportPicker.launch(entry.name)
                                        },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = "Export ${entry.name}", tint = tokens.secondaryAccent)
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch(Dispatchers.IO) {
                                            val ok = WinePrefixFileBrowser.deleteEntrySafely(rootDir, entry.file)
                                            withContext(Dispatchers.Main) {
                                                statusMessage = if (ok) "Deleted '${entry.name}'." else "Could not delete '${entry.name}'."
                                                refreshTick++
                                            }
                                        }
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete ${entry.name}", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.heightIn(min = 18.dp))
        }
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("Create Folder", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newFolderDraft,
                    onValueChange = { newFolderDraft = it },
                    label = { Text("Folder name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = newFolderDraft.trim()
                        showNewFolderDialog = false
                        newFolderDraft = ""
                        if (name.isNotEmpty()) {
                            scope.launch(Dispatchers.IO) {
                                val created = WinePrefixFileBrowser.createSubfolder(currentDir, name)
                                withContext(Dispatchers.Main) {
                                    statusMessage = if (created != null) "Created folder '${created.name}'." else "Invalid folder name."
                                    refreshTick++
                                }
                            }
                        }
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WineAudioQuickSwitcherSheet(
    vm: VirtualMachineEntity,
    currentConfig: WineContainerConfig?,
    audioMuted: Boolean,
    onToggleMute: () -> Unit,
    onApplyAudioSettings: (WineAudioDriverOption, Int, Int) -> Unit,
    onLaunchAudioTest: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedDriver by remember(currentConfig) {
        mutableStateOf(currentConfig?.audioDriver ?: WineAudioDriverOption.PULSE_AAUDIO)
    }
    var selectedSampleRate by remember(currentConfig) {
        mutableIntStateOf(currentConfig?.audioSampleRateHz ?: 44100)
    }
    var selectedBufferMs by remember(currentConfig) {
        mutableIntStateOf(currentConfig?.audioBufferMs ?: 60)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.surfaceColor,
        modifier = Modifier.testTag("wine_audio_switcher_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Wine Audio Driver & Latency",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Text(
                text = "${vm.name} • Writes live backend selection into Wine config & user.reg",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onToggleMute,
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("wine_audio_mute_btn")
                ) {
                    Icon(
                        if (audioMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (audioMuted) "Unmute Audio" else "Mute Audio")
                }
                OutlinedButton(
                    onClick = onLaunchAudioTest,
                    shape = tokens.buttonShape(),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("wine_audio_test_btn")
                ) {
                    Text("Test in winecfg")
                }
            }

            Text(
                text = "AUDIO BACKEND DRIVER",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                WineAudioDriverOption.entries.forEach { opt ->
                    FilterChip(
                        selected = selectedDriver == opt,
                        onClick = { selectedDriver = opt },
                        label = { Text(opt.label) },
                        modifier = Modifier.testTag("wine_audio_drv_${opt.name.lowercase(Locale.ROOT)}")
                    )
                }
            }

            Text(
                text = "SAMPLE RATE",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(44100 to "44.1 kHz", 48000 to "48 kHz").forEach { (hz, label) ->
                    FilterChip(
                        selected = selectedSampleRate == hz,
                        onClick = { selectedSampleRate = hz },
                        label = { Text(label) }
                    )
                }
            }

            Text(
                text = "BUFFER LATENCY",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(30 to "30 ms (Low)", 60 to "60 ms (Balanced)", 100 to "100 ms (Safe)").forEach { (ms, label) ->
                    FilterChip(
                        selected = selectedBufferMs == ms,
                        onClick = { selectedBufferMs = ms },
                        label = { Text(label) }
                    )
                }
            }

            Button(
                onClick = {
                    onApplyAudioSettings(selectedDriver, selectedSampleRate, selectedBufferMs)
                    onDismiss()
                },
                colors = snapVmPrimaryButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("wine_audio_apply_btn")
            ) {
                Text("Apply Audio Settings to Container", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.heightIn(min = 18.dp))
        }
    }
}

private fun formatFileSizeCompact(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
