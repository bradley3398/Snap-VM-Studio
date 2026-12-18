package com.ruralerides.snapvm.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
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
import com.ruralerides.snapvm.engine.SnapCheckpoint2ExtrasEngine
import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.SnapEndgameSuiteEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore
import com.ruralerides.snapvm.engine.SnapLinuxProcessAndSecurityEngine
import com.ruralerides.snapvm.engine.SnapLinuxWorkstationToolsEngine
import com.ruralerides.snapvm.engine.SnapOciAndPackageEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ContainerToolTab(val label: String) {
    APPS("Apps"),
    FILES("Files"),
    PACKAGES("Packages"),
    PORTS("Ports"),
    PROCESSES("Processes"),
    DEV_SSH("Dev & SSH"),
    SNAPSHOTS("Snapshots"),
    GPU_BENCH("GPU Bench")
}

private val ToolsBg = Color(0xFF0A0F16)
private val ToolsCardBg = Color(0xFF111827)
private val ToolsBorder = Color(0xFF1F2937)
private val ToolsAccent = Color(0xFF38BDF8)
private val ToolsSuccess = Color(0xFF22C55E)
private val ToolsWarn = Color(0xFFF59E0B)
private val ToolsDanger = Color(0xFFEF4444)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SnapContainerToolsSheet(
    instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
    isAdrenoGpu: Boolean,
    onDismiss: () -> Unit,
    onContainersChanged: () -> Unit,
    onStatusMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeTab by remember { mutableStateOf(ContainerToolTab.APPS) }
    var bannerText by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val rootfsDir = instance.rootDir
    val containerDir = instance.containerDir
    val distroFamily = remember(instance.distro.id, instance.distro.pkgManager) {
        when {
            instance.distro.id.contains("ubuntu", true) -> "ubuntu"
            instance.distro.pkgManager == SnapLinuxContainerEngine.PackageManagerKind.APK -> "alpine"
            else -> "debian"
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ToolsBg,
        contentColor = Color(0xFFF1F5F9),
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("snap_container_tools_sheet")
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${instance.displayTitle} — Tools",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF8FAFC),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${instance.distro.displayName} • ${instance.config.linuxUserName}@${instance.config.hostname}",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF94A3B8),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_container_tools_btn")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close Tools", tint = Color(0xFFE2E8F0))
                }
            }

            // Tab Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ContainerToolTab.entries.forEach { tab ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        label = { Text(tab.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("tools_tab_${tab.name.lowercase(Locale.ROOT)}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ToolsAccent.copy(alpha = 0.22f),
                            selectedLabelColor = ToolsAccent,
                            containerColor = ToolsCardBg,
                            labelColor = Color(0xFFCBD5E1)
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = activeTab == tab,
                            borderColor = ToolsBorder,
                            selectedBorderColor = ToolsAccent
                        )
                    )
                }
            }

            if (busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = ToolsAccent)
                Spacer(Modifier.height(6.dp))
            }
            bannerText?.let { msg ->
                Surface(
                    color = ToolsCardBg,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, ToolsAccent.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Text(
                        text = msg,
                        color = Color(0xFFE2E8F0),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            HorizontalDivider(color = ToolsBorder)
            Spacer(Modifier.height(8.dp))

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (activeTab) {
                    ContainerToolTab.APPS -> AppsTabContent(
                        context = context,
                        instance = instance,
                        rootfsDir = rootfsDir,
                        busy = busy,
                        onSetBusy = { busy = it },
                        onBanner = { bannerText = it; onStatusMessage(it) }
                    )
                    ContainerToolTab.FILES -> FilesTabContent(
                        rootfsDir = rootfsDir,
                        onBanner = { bannerText = it; onStatusMessage(it) }
                    )
                    ContainerToolTab.PACKAGES -> PackagesAndOciTabContent(
                        context = context,
                        rootfsDir = rootfsDir,
                        distroFamily = distroFamily,
                        busy = busy,
                        onSetBusy = { busy = it },
                        onBanner = { bannerText = it; onStatusMessage(it) },
                        onContainersChanged = onContainersChanged
                    )
                    ContainerToolTab.PORTS -> PortsTabContent(
                        context = context,
                        containerDir = containerDir,
                        rootfsDir = rootfsDir,
                        busy = busy,
                        onSetBusy = { busy = it },
                        onBanner = { bannerText = it }
                    )
                    ContainerToolTab.PROCESSES -> ProcessesTabContent(
                        context = context,
                        instance = instance,
                        rootfsDir = rootfsDir,
                        busy = busy,
                        onSetBusy = { busy = it },
                        onBanner = { bannerText = it }
                    )
                    ContainerToolTab.DEV_SSH -> DevAndSshTabContent(
                        context = context,
                        instance = instance,
                        rootfsDir = rootfsDir,
                        distroFamily = distroFamily,
                        isAdrenoGpu = isAdrenoGpu,
                        busy = busy,
                        onSetBusy = { busy = it },
                        onBanner = { bannerText = it; onStatusMessage(it) },
                        onContainersChanged = onContainersChanged
                    )
                    ContainerToolTab.SNAPSHOTS -> SnapshotsTabContent(
                        context = context,
                        instance = instance,
                        containerDir = containerDir,
                        isAdrenoGpu = isAdrenoGpu,
                        busy = busy,
                        onSetBusy = { busy = it },
                        onBanner = { bannerText = it; onStatusMessage(it) },
                        onContainersChanged = onContainersChanged
                    )
                    ContainerToolTab.GPU_BENCH -> GpuBenchTabContent(
                        context = context,
                        instance = instance,
                        rootfsDir = rootfsDir,
                        containerDir = containerDir,
                        busy = busy,
                        onSetBusy = { busy = it },
                        onBanner = { bannerText = it; onStatusMessage(it) }
                    )
                }
            }
        }
    }
}

@Composable
private fun AppsTabContent(
    context: Context,
    instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
    rootfsDir: File,
    busy: Boolean,
    onSetBusy: (Boolean) -> Unit,
    onBanner: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<SnapLinuxWorkstationToolsEngine.DesktopAppEntry>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var noSandbox by remember { mutableStateOf(true) }
    var displayEnv by remember {
        val lease = SnapDisplayPortPool.currentLinuxLease(instance.containerId)
        mutableStateOf(lease?.displayEnvTcp ?: "127.0.0.1:10")
    }

    fun reload() {
        scope.launch {
            apps = withContext(Dispatchers.IO) { SnapLinuxWorkstationToolsEngine.scanDesktopApps(rootfsDir) }
        }
    }

    LaunchedEffect(rootfsDir.absolutePath) { reload() }

    val filtered = remember(apps, searchQuery) {
        if (searchQuery.isBlank()) apps
        else apps.filter {
            it.name.contains(searchQuery, true) || it.execRaw.contains(searchQuery, true)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Search .desktop apps (${apps.size})") },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("tools_apps_search")
            )
            IconButton(onClick = { reload() }, modifier = Modifier.testTag("tools_apps_refresh")) {
                Icon(Icons.Default.Refresh, contentDescription = "Rescan Apps", tint = ToolsAccent)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Append --no-sandbox (Electron/Chromium)", fontSize = 12.sp, color = Color(0xFFCBD5E1))
            Switch(
                checked = noSandbox,
                onCheckedChange = { noSandbox = it },
                modifier = Modifier.testTag("tools_apps_nosandbox_switch")
            )
        }
        OutlinedButton(
            enabled = !busy,
            onClick = {
                scope.launch {
                    onSetBusy(true)
                    val westonCmd = SnapLinuxWorkstationToolsEngine.buildNestedWaylandWestonCommand(
                        displayEnv = displayEnv,
                        width = instance.config.screenWidth,
                        height = instance.config.screenHeight
                    )
                    onBanner("Starting Nested Wayland (weston) on DISPLAY=$displayEnv...")
                    val res = SnapLinuxContainerEngine.runProotCommandStreaming(
                        context = context,
                        distroRoot = rootfsDir,
                        shellCommand = westonCmd,
                        processTag = "snap_weston_${instance.containerId}"
                    ) { line ->
                        SnapLinuxContainerLogStore.appendLinuxAuto(context.filesDir, instance.containerId, line)
                    }
                    onSetBusy(false)
                    onBanner("Nested Wayland (weston) exited (${res.exitCode}).")
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("tools_launch_weston_btn")
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = "Nested Wayland", modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Launch Nested Wayland Session (weston)", fontSize = 12.sp)
        }
        Spacer(Modifier.height(6.dp))
        if (filtered.isEmpty()) {
            EmptyStateCard("No .desktop entries found inside rootfs. Install GUI apps via Packages or Store.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                items(filtered, key = { it.desktopFileRelativePath }) { app ->
                    val cmd = remember(app, noSandbox, displayEnv) {
                        app.buildLaunchCommand(noSandbox = noSandbox, displayEnv = displayEnv)
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = ToolsCardBg),
                        border = BorderStroke(1.dp, ToolsBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Apps, contentDescription = app.name, tint = ToolsAccent, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(app.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color(0xFFF8FAFC), modifier = Modifier.weight(1f))
                            }
                            Text(
                                text = cmd,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = Color(0xFF94A3B8),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !busy,
                                    onClick = {
                                        scope.launch {
                                            onSetBusy(true)
                                            onBanner("Launching '${app.name}' on DISPLAY=$displayEnv...")
                                            val res = SnapLinuxContainerEngine.runProotCommandStreaming(
                                                context = context,
                                                distroRoot = rootfsDir,
                                                shellCommand = cmd,
                                                processTag = "snap_app_${app.id}"
                                            ) { line ->
                                                SnapLinuxContainerLogStore.appendLinuxAuto(context.filesDir, instance.containerId, line)
                                            }
                                            onSetBusy(false)
                                            onBanner("'${app.name}' exited (${res.exitCode}).")
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("launch_app_${app.id}"),
                                    colors = ButtonDefaults.buttonColors(containerColor = ToolsAccent, contentColor = Color(0xFF061018))
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Launch", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Launch", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = {
                                        copyToClipboard(context, app.name, cmd)
                                        onBanner("Copied launch command for '${app.name}'.")
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Copy Cmd", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilesTabContent(
    rootfsDir: File,
    onBanner: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var currentRelDir by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<SnapLinuxWorkstationToolsEngine.RootfsFileNode>>(emptyList()) }
    var editingRelPath by remember { mutableStateOf<String?>(null) }
    var editorText by remember { mutableStateOf("") }
    var shaDigest by remember { mutableStateOf<String?>(null) }

    fun loadDir(rel: String) {
        currentRelDir = rel
        scope.launch {
            entries = withContext(Dispatchers.IO) {
                SnapLinuxWorkstationToolsEngine.listRootfsDirectory(rootfsDir, rel)
            }
        }
    }

    LaunchedEffect(rootfsDir.absolutePath) { loadDir("") }

    if (editingRelPath != null) {
        val rel = editingRelPath!!
        Column(modifier = Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                IconButton(onClick = { editingRelPath = null; shaDigest = null }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = ToolsAccent)
                }
                Text(
                    text = "/$rel",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = Color(0xFFF8FAFC),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            shaDigest?.let {
                Text("SHA-256: $it", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = ToolsSuccess, modifier = Modifier.padding(bottom = 4.dp))
            }
            OutlinedTextField(
                value = editorText,
                onValueChange = { editorText = it },
                label = { Text("Unix LF Editor") },
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("tools_file_editor_input")
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching {
                                    SnapLinuxWorkstationToolsEngine.writeTextFileUnixLfSafe(rootfsDir, rel, editorText)
                                }.isSuccess
                            }
                            onBanner(if (ok) "Saved /$rel (Unix LF, symlink-safe)." else "Failed saving /$rel.")
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("tools_file_save_btn"),
                    colors = ButtonDefaults.buttonColors(containerColor = ToolsAccent, contentColor = Color(0xFF061018))
                ) {
                    Icon(Icons.Default.Save, contentDescription = "Save", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Save LF", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                SnapLinuxWorkstationToolsEngine.chmodExecutable(rootfsDir, rel)
                            }
                            onBanner(if (ok) "chmod +x applied to /$rel." else "chmod +x failed for /$rel.")
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("chmod +x") }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            shaDigest = withContext(Dispatchers.IO) {
                                runCatching {
                                    SnapLinuxWorkstationToolsEngine.computeFileSha256(File(rootfsDir, rel))
                                }.getOrNull()
                            }
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("SHA256") }
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                OutlinedButton(
                    enabled = currentRelDir.isNotEmpty(),
                    onClick = {
                        val parent = currentRelDir.substringBeforeLast('/', "")
                        loadDir(parent)
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("tools_files_up_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Parent Dir", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Up")
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "/$currentRelDir",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = ToolsAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { loadDir(currentRelDir) }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = ToolsAccent)
                }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                items(entries, key = { it.relativePath }) { node ->
                    Surface(
                        color = ToolsCardBg,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, ToolsBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable {
                                if (node.isDirectory) {
                                    loadDir(node.relativePath)
                                } else if (!node.isSymlink) {
                                    scope.launch {
                                        val content = withContext(Dispatchers.IO) {
                                            val f = File(rootfsDir, node.relativePath)
                                            if (f.length() > 262_144L) "[File too large for inline editor: ${f.length()} bytes]"
                                            else runCatching { f.readText(Charsets.UTF_8) }.getOrDefault("[Binary/unreadable]")
                                        }
                                        editorText = content
                                        shaDigest = null
                                        editingRelPath = node.relativePath
                                    }
                                } else {
                                    onBanner("Symlink: /${node.relativePath} -> ${node.symlinkTarget ?: "?"}")
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (node.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                                contentDescription = node.name,
                                tint = if (node.isDirectory) ToolsWarn else if (node.isSymlink) Color(0xFFA855F7) else Color(0xFF94A3B8),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(node.name, fontSize = 13.sp, color = Color(0xFFF1F5F9), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = when {
                                    node.isSymlink -> "-> ${node.symlinkTarget ?: "unknown"}"
                                    node.isDirectory -> "directory"
                                    else -> "${formatBytes(node.sizeBytes)}${if (node.isExecutable) " • +x" else ""}"
                                }
                                Text(sub, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF64748B), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PackagesAndOciTabContent(
    context: Context,
    rootfsDir: File,
    distroFamily: String,
    busy: Boolean,
    onSetBusy: (Boolean) -> Unit,
    onBanner: (String) -> Unit,
    onContainersChanged: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var packages by remember { mutableStateOf<List<SnapOciAndPackageEngine.InstalledPackageEntry>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var mirrors by remember { mutableStateOf<List<SnapOciAndPackageEngine.MirrorPingResult>>(emptyList()) }
    var ociRefInput by remember { mutableStateOf("docker.io/library/alpine:latest") }
    var ociProgress by remember { mutableFloatStateOf(0f) }
    var ociStage by remember { mutableStateOf("") }

    val offlinePkgPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                onSetBusy(true)
                val fileName = runCatching {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull() ?: "package.deb"
                val staged = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { inp ->
                        SnapOciAndPackageEngine.stageOfflinePackageIntoRootfs(rootfsDir, fileName, inp)
                    }
                }
                if (staged == null) {
                    onSetBusy(false)
                    onBanner("Could not read selected package file.")
                    return@launch
                }
                val guestPath = "/tmp/snap_offline_pkg/${staged.name}"
                val installCmd = SnapOciAndPackageEngine.buildOfflinePackageInstallCommand(guestPath, distroFamily)
                onBanner("Installing offline package ${staged.name}...")
                val res = SnapLinuxContainerEngine.runProotCommandStreaming(
                    context = context,
                    distroRoot = rootfsDir,
                    shellCommand = installCmd,
                    processTag = "snap_offline_pkg"
                ) { line ->
                    SnapLinuxContainerLogStore.appendLinuxAuto(context.filesDir, rootfsDir.parentFile?.name ?: "linux", line)
                }
                packages = withContext(Dispatchers.IO) {
                    SnapOciAndPackageEngine.readInstalledPackagesOffline(rootfsDir)
                }
                onSetBusy(false)
                onBanner(if (res.exitCode == 0) "Installed ${staged.name}." else "Install exited (${res.exitCode}). Check Advanced Logs.")
            }
        }
    }

    LaunchedEffect(rootfsDir.absolutePath) {
        packages = withContext(Dispatchers.IO) {
            SnapOciAndPackageEngine.readInstalledPackagesOffline(rootfsDir)
        }
    }

    val filtered = remember(packages, search) {
        if (search.isBlank()) packages.take(120)
        else packages.filter { it.name.contains(search, true) || it.summary.contains(search, true) }.take(120)
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsBorder)) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text("Offline Package Installer (.deb / .apk / .pkg.tar.zst / .rpm)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ToolsSuccess)
                    Spacer(Modifier.height(6.dp))
                    Button(
                        enabled = !busy,
                        onClick = { offlinePkgPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("tools_install_offline_pkg_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = ToolsSuccess, contentColor = Color(0xFF04120A))
                    ) {
                        Icon(Icons.Default.Download, contentDescription = "Install Local Package", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Pick & Install Local Package", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }
        item {
            var selectedBundles by remember { mutableStateOf(setOf("vlc", "dev_stack")) }
            val reqMb = remember(selectedBundles) {
                com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.calculateRequiredBundleMb(selectedBundles)
            }
            val freeBytes = remember {
                runCatching { android.os.StatFs(context.filesDir.absolutePath).availableBytes }.getOrDefault(0L)
            }
            val enoughSpace = com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.hasEnoughDiskSpaceForBundles(
                freeBytes = freeBytes,
                selectedIds = selectedBundles
            )
            Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsBorder)) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Install Essential Linux Apps Bundle", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ToolsAccent)
                    Text(
                        "Est. ${reqMb} MB • Free: ${freeBytes / (1024L * 1024L)} MB" + if (!enoughSpace) " (Low Space!)" else "",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (enoughSpace) Color(0xFF94A3B8) else ToolsDanger
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.ESSENTIAL_LINUX_BUNDLES.forEach { b ->
                            val picked = b.id in selectedBundles
                            FilterChip(
                                selected = picked,
                                onClick = {
                                    selectedBundles = if (picked) selectedBundles - b.id else selectedBundles + b.id
                                },
                                label = { Text("${b.label} (~${b.approxSizeMb}M)", fontSize = 10.sp) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                    Button(
                        enabled = !busy && selectedBundles.isNotEmpty() && enoughSpace,
                        onClick = {
                            scope.launch {
                                onSetBusy(true)
                                val cmd = com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.buildEssentialBundleInstallCommand(selectedBundles)
                                val res = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val r = SnapLinuxContainerEngine.runProotCommandStreaming(
                                            context = context,
                                            distroRoot = rootfsDir,
                                            shellCommand = cmd,
                                            processTag = "snap_essential_bundle",
                                            extraEnv = emptyMap()
                                        )
                                        r.exitCode to (r.stdout.ifBlank { r.stderr })
                                    }.getOrElse { -1 to "Bundle install error: ${it.message}" }
                                }
                                onSetBusy(false)
                                onBanner("Essential bundle exit ${res.first}: ${res.second.takeLast(140)}")
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("tools_install_bundles_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = ToolsAccent, contentColor = Color(0xFF04121C))
                    ) {
                        Text("Install Selected Apps (${selectedBundles.size})", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsBorder)) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text("Rootless OCI / Docker Hub Image Puller (ARM64)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ToolsAccent)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = ociRefInput,
                        onValueChange = { ociRefInput = it },
                        label = { Text("OCI Image Reference") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("tools_oci_ref_input")
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SnapOciAndPackageEngine.CURATED_ARM64_IMAGES.take(6).forEach { img ->
                            OutlinedButton(
                                onClick = { ociRefInput = img.reference },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(img.displayName, fontSize = 11.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    if (ociStage.isNotBlank()) {
                        LinearProgressIndicator(progress = { ociProgress }, modifier = Modifier.fillMaxWidth(), color = ToolsSuccess)
                        Text(ociStage, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF94A3B8))
                        Spacer(Modifier.height(4.dp))
                    }
                    Button(
                        enabled = !busy && ociRefInput.isNotBlank(),
                        onClick = {
                            scope.launch {
                                onSetBusy(true)
                                ociStage = "Resolving ARM64 manifest..."
                                val slug = ociRefInput.substringAfterLast('/').replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24)
                                val targetDir = File(context.filesDir, "snaplinux_containers/oci_${slug}_${System.currentTimeMillis() % 10000}")
                                val targetRootfs = File(targetDir, "rootfs")
                                val res = SnapOciAndPackageEngine.pullAndExtractOciImage(
                                    imageRef = ociRefInput,
                                    rootfsDir = targetRootfs,
                                    cacheDir = context.cacheDir,
                                    onProgress = { p ->
                                        ociProgress = if (p.totalBytes > 0) (p.downloadedBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f) else 0.5f
                                        ociStage = "${p.stage} • ${String.format(Locale.US, "%.1f MB/s", p.speedMbPerSec)}"
                                    }
                                )
                                onSetBusy(false)
                                res.onSuccess {
                                    val cfg = SnapLinuxContainerConfigStore.createSmartDefaults(
                                        containerId = targetDir.name,
                                        name = "OCI ${slug}",
                                        distroId = if (ociRefInput.contains("alpine", true)) "alpine" else "debian_13"
                                    )
                                    SnapLinuxContainerConfigStore.saveConfig(targetDir, cfg)
                                    onContainersChanged()
                                    onBanner("Pulled OCI image into ${targetDir.name}.")
                                }.onFailure { err ->
                                    onBanner("OCI pull failed: ${err.message}")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("tools_oci_pull_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = ToolsAccent, contentColor = Color(0xFF061018))
                    ) {
                        Icon(Icons.Default.Download, contentDescription = "Pull OCI Image", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Pull as New Container", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsBorder)) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Mirror Speed Tester ($distroFamily)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color(0xFFF8FAFC), modifier = Modifier.weight(1f))
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                scope.launch {
                                    onSetBusy(true)
                                    mirrors = SnapOciAndPackageEngine.benchmarkMirrors(distroFamily)
                                    onSetBusy(false)
                                    onBanner("Benchmarked ${mirrors.size} mirror(s).")
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_benchmark_mirrors_btn")
                        ) { Text("Test Speed") }
                    }
                    mirrors.forEach { res ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(res.mirror.label, fontSize = 12.sp, color = Color(0xFFE2E8F0))
                                Text(
                                    if (res.reachable) "${res.latencyMs} ms • ${res.mirror.url}" else "Unreachable",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (res.reachable) ToolsSuccess else ToolsDanger
                                )
                            }
                            if (res.reachable) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                SnapOciAndPackageEngine.applyMirror(rootfsDir, res.mirror)
                                            }
                                            onBanner("Applied mirror: ${res.mirror.label}")
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Apply", fontSize = 11.sp) }
                            }
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Installed Packages (${packages.size})") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("tools_pkg_search")
            )
        }
        items(filtered, key = { "${it.source}_${it.name}" }) { pkg ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ToolsCardBg, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(pkg.name, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = Color(0xFFF1F5F9))
                    if (pkg.summary.isNotBlank()) {
                        Text(pkg.summary, fontSize = 10.sp, color = Color(0xFF94A3B8), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(pkg.version, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ToolsAccent)
            }
        }
    }
}

@Composable
private fun PortsTabContent(
    context: Context,
    containerDir: File,
    rootfsDir: File,
    busy: Boolean,
    onSetBusy: (Boolean) -> Unit,
    onBanner: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var ports by remember { mutableStateOf<List<SnapLinuxWorkstationToolsEngine.ListeningPort>>(emptyList()) }
    var firewallRules by remember { mutableStateOf<Map<Int, SnapCheckpoint2ExtrasEngine.PortFirewallRule>>(emptyMap()) }
    var lanIp by remember { mutableStateOf("127.0.0.1") }

    fun refreshPorts() {
        scope.launch {
            onSetBusy(true)
            lanIp = withContext(Dispatchers.IO) { resolveLocalLanIpv4() }
            firewallRules = withContext(Dispatchers.IO) {
                SnapCheckpoint2ExtrasEngine.loadFirewallRules(containerDir)
            }
            val parsed = withContext(Dispatchers.IO) {
                val collected = mutableListOf<SnapLinuxWorkstationToolsEngine.ListeningPort>()
                listOf("/proc/net/tcp" to "TCP", "/proc/net/tcp6" to "TCP6").forEach { (path, proto) ->
                    val raw = runCatching { File(path).readText() }.getOrDefault("")
                    if (raw.isNotBlank()) {
                        collected += SnapLinuxWorkstationToolsEngine.parseProcNetTcpListeners(raw, proto)
                    }
                }
                collected.distinctBy { it.port }.sortedBy { it.port }
            }
            ports = parsed
            onSetBusy(false)
            onBanner("Found ${parsed.size} listening TCP port(s). LAN IP: $lanIp")
        }
    }

    LaunchedEffect(containerDir.absolutePath) { refreshPorts() }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("SnapPorts + Firewall", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color(0xFFF8FAFC))
                Text("LAN Address: $lanIp", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = ToolsAccent)
            }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        val locked = withContext(Dispatchers.IO) {
                            SnapCheckpoint2ExtrasEngine.enforceLocalhostOnlyPanicAll(containerDir)
                        }
                        firewallRules = withContext(Dispatchers.IO) {
                            SnapCheckpoint2ExtrasEngine.loadFirewallRules(containerDir)
                        }
                        onBanner("Locked $locked LAN port rule(s) to Localhost-Only.")
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("tools_ports_panic_lock_btn"),
                border = BorderStroke(1.dp, ToolsDanger.copy(alpha = 0.7f))
            ) {
                Text("Lock LAN", color = ToolsDanger, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                enabled = !busy,
                onClick = { refreshPorts() },
                modifier = Modifier.heightIn(min = 48.dp).testTag("tools_ports_refresh")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Scan Ports", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Scan")
            }
        }
        if (ports.isEmpty()) {
            EmptyStateCard("No listening TCP sockets detected yet. Start Vite, FastAPI, SSH, or code-server inside Linux.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ports, key = { "${it.protocol}_${it.port}" }) { p ->
                    val lanAllowed = firewallRules[p.port]?.mode == SnapCheckpoint2ExtrasEngine.PortFirewallMode.ALLOW_LAN
                    val url = SnapLinuxWorkstationToolsEngine.formatLanUrl(
                        if (!lanAllowed || p.localAddress == "127.0.0.1") "127.0.0.1" else lanIp,
                        p.port
                    )
                    Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsBorder)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Router,
                                    contentDescription = p.label,
                                    tint = if (lanAllowed) ToolsWarn else ToolsSuccess,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(":${p.port} — ${p.label}", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color(0xFFF8FAFC))
                                    Text(
                                        "${p.protocol} • ${if (lanAllowed) "Allow LAN" else "Localhost Only"} • $url",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = Color(0xFF94A3B8)
                                    )
                                }
                                IconButton(onClick = {
                                    copyToClipboard(context, "SnapPorts URL", url)
                                    onBanner("Copied $url")
                                }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy URL", tint = ToolsAccent)
                                }
                                IconButton(onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }
                                }) {
                                    Icon(Icons.Default.OpenInBrowser, contentDescription = "Open URL", tint = ToolsAccent)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Allow LAN Access", fontSize = 11.sp, color = Color(0xFFCBD5E1))
                                Switch(
                                    checked = lanAllowed,
                                    onCheckedChange = { allow ->
                                        scope.launch {
                                            val mode = if (allow) {
                                                SnapCheckpoint2ExtrasEngine.PortFirewallMode.ALLOW_LAN
                                            } else {
                                                SnapCheckpoint2ExtrasEngine.PortFirewallMode.LOCALHOST_ONLY
                                            }
                                            firewallRules = withContext(Dispatchers.IO) {
                                                SnapCheckpoint2ExtrasEngine.setPortFirewallRule(containerDir, p.port, mode, p.label)
                                            }
                                            onBanner("Port :${p.port} -> ${mode.label}")
                                        }
                                    },
                                    modifier = Modifier.testTag("tools_port_firewall_${p.port}")
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProcessesTabContent(
    context: Context,
    instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
    rootfsDir: File,
    busy: Boolean,
    onSetBusy: (Boolean) -> Unit,
    onBanner: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var procs by remember { mutableStateOf<List<SnapLinuxProcessAndSecurityEngine.LinuxProcessInfo>>(emptyList()) }
    var thermalInfo by remember { mutableStateOf<SnapLinuxProcessAndSecurityEngine.ThermalBatteryAction?>(null) }

    fun refresh() {
        scope.launch {
            onSetBusy(true)
            val bm = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tempC = (bm?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300) / 10f
            val level = bm?.getIntExtra(BatteryManager.EXTRA_LEVEL, 80) ?: 80
            val scale = bm?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
            val pct = (level * 100) / scale
            val status = bm?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            thermalInfo = SnapLinuxProcessAndSecurityEngine.evaluateThermalAndBatteryGuard(
                temperatureCelsius = tempC,
                batteryPercent = pct,
                isCharging = charging,
                guardEnabled = instance.config.thermalGuardEnabled
            )
            val res = SnapLinuxContainerEngine.runProotCommandStreaming(
                context = context,
                distroRoot = rootfsDir,
                shellCommand = "ps -eo pid,user,%cpu,rss,comm,args --no-headers 2>/dev/null || ps",
                processTag = "snap_ps_${instance.containerId}"
            )
            procs = SnapLinuxProcessAndSecurityEngine.parsePsOutput(res.stdout)
            onSetBusy(false)
        }
    }

    LaunchedEffect(rootfsDir.absolutePath) { refresh() }

    Column(modifier = Modifier.fillMaxSize()) {
        thermalInfo?.let { info ->
            Surface(
                color = if (info.thermalAlert || info.pauseBackgroundDaemons) ToolsWarn.copy(alpha = 0.14f) else ToolsSuccess.copy(alpha = 0.12f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (info.thermalAlert || info.pauseBackgroundDaemons) ToolsWarn else ToolsSuccess),
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
            ) {
                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Memory, contentDescription = "Thermal Guard", tint = if (info.thermalAlert) ToolsWarn else ToolsSuccess, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(info.summary, fontSize = 11.sp, color = Color(0xFFE2E8F0))
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Guest Processes (${procs.size})", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            OutlinedButton(enabled = !busy, onClick = { refresh() }, modifier = Modifier.heightIn(min = 48.dp).testTag("tools_ps_refresh")) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh Processes", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Refresh")
            }
        }
        if (procs.isEmpty()) {
            EmptyStateCard("No live guest processes reported. Launch a desktop or shell first.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(procs, key = { it.pid }) { p ->
                    Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsBorder)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${p.name} (PID ${p.pid})", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color(0xFFF8FAFC))
                                Text(
                                    "${p.user} • ${String.format(Locale.US, "%.1f%% CPU", p.cpuPct)} • ${String.format(Locale.US, "%.1f MB", p.memMb)}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = ToolsAccent
                                )
                            }
                            if (p.pid > 1) {
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = {
                                        scope.launch {
                                            val cmd = SnapLinuxProcessAndSecurityEngine.buildKillCommand(p.pid, false)
                                            SnapLinuxContainerEngine.runProotCommandStreaming(context, rootfsDir, cmd, "snap_kill")
                                            onBanner("Sent SIGTERM to PID ${p.pid}")
                                            refresh()
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("TERM", fontSize = 10.sp) }
                                Spacer(Modifier.width(4.dp))
                                IconButton(
                                    enabled = !busy,
                                    onClick = {
                                        scope.launch {
                                            val cmd = SnapLinuxProcessAndSecurityEngine.buildKillCommand(p.pid, true)
                                            SnapLinuxContainerEngine.runProotCommandStreaming(context, rootfsDir, cmd, "snap_kill9")
                                            onBanner("Sent SIGKILL to PID ${p.pid}")
                                            refresh()
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.StopCircle, contentDescription = "Force Kill", tint = ToolsDanger)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DevAndSshTabContent(
    context: Context,
    instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
    rootfsDir: File,
    distroFamily: String,
    isAdrenoGpu: Boolean,
    busy: Boolean,
    onSetBusy: (Boolean) -> Unit,
    onBanner: (String) -> Unit,
    onContainersChanged: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var gitName by remember { mutableStateOf("") }
    var gitEmail by remember { mutableStateOf("") }
    var linuxUserInput by remember { mutableStateOf(if (instance.config.linuxUserName == "root") "snapuser" else instance.config.linuxUserName) }
    var pubKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(rootfsDir.absolutePath, instance.config.linuxUserName) {
        pubKey = withContext(Dispatchers.IO) {
            SnapLinuxWorkstationToolsEngine.readSshPublicKey(rootfsDir, instance.config.linuxUserName)
        }
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsBorder)) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text("Real Non-Root Linux User + sudoers", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ToolsAccent)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = linuxUserInput,
                            onValueChange = { linuxUserInput = it },
                            label = { Text("Username") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("tools_nonroot_user_input")
                        )
                        Button(
                            enabled = !busy,
                            onClick = {
                                scope.launch {
                                    onSetBusy(true)
                                    val user = withContext(Dispatchers.IO) {
                                        SnapLinuxProcessAndSecurityEngine.provisionNonRootUser(rootfsDir, linuxUserInput)
                                    }
                                    SnapLinuxContainerEngine.saveAndApplyContainerConfig(
                                        filesDir = context.filesDir,
                                        instance = instance,
                                        updatedConfig = instance.config.copy(linuxUserName = user),
                                        isAdrenoGpu = isAdrenoGpu
                                    )
                                    onContainersChanged()
                                    onSetBusy(false)
                                    onBanner("Provisioned non-root user '$user' with passwordless sudo.")
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_create_user_btn")
                        ) {
                            Icon(Icons.Default.PersonAdd, contentDescription = "Provision User", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Apply")
                        }
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsBorder)) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text("Git Config & Ed25519 SSH Key Studio", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color(0xFFF8FAFC))
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = gitName, onValueChange = { gitName = it }, label = { Text("Git user.name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = gitEmail, onValueChange = { gitEmail = it }, label = { Text("Git user.email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = gitName.isNotBlank() && gitEmail.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        SnapLinuxWorkstationToolsEngine.configureGitUser(
                                            rootfsDir = rootfsDir,
                                            userName = gitName,
                                            userEmail = gitEmail,
                                            linuxUser = instance.config.linuxUserName
                                        )
                                    }
                                    onBanner("Saved .gitconfig (defaultBranch=main, autocrlf=input).")
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_save_git_btn")
                        ) {
                            Icon(Icons.Default.Code, contentDescription = "Save Git", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Save Git")
                        }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                scope.launch {
                                    onSetBusy(true)
                                    val script = SnapLinuxWorkstationToolsEngine.buildEd25519KeygenScript(instance.config.linuxUserName)
                                    SnapLinuxContainerEngine.runProotCommandStreaming(context, rootfsDir, script, "snap_ssh_keygen")
                                    pubKey = withContext(Dispatchers.IO) {
                                        SnapLinuxWorkstationToolsEngine.readSshPublicKey(rootfsDir, instance.config.linuxUserName)
                                    }
                                    onSetBusy(false)
                                    onBanner(if (pubKey != null) "Ed25519 SSH key ready." else "ssh-keygen requires openssh-client inside container.")
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_gen_ssh_btn")
                        ) {
                            Icon(Icons.Default.Key, contentDescription = "Generate SSH Key", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Ed25519 Key")
                        }
                    }
                    pubKey?.let { key ->
                        Spacer(Modifier.height(6.dp))
                        Surface(color = Color(0xFF06090D), shape = RoundedCornerShape(6.dp), border = BorderStroke(1.dp, ToolsBorder)) {
                            Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(key, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = ToolsSuccess, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                IconButton(onClick = {
                                    copyToClipboard(context, "SSH Public Key", key)
                                    onBanner("Copied Ed25519 public key.")
                                }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy SSH Key", tint = ToolsAccent)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Text("One-Tap Dev & Creator Recipes", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ToolsAccent)
        }
        items(SnapLinuxWorkstationToolsEngine.DEV_RECIPES, key = { it.id }) { recipe ->
            Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsBorder)) {
                Row(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(recipe.title, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color(0xFFF8FAFC))
                        Text(recipe.subtitle, fontSize = 11.sp, color = Color(0xFF94A3B8))
                    }
                    Button(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                onSetBusy(true)
                                val cmd = if (distroFamily == "alpine") {
                                    "apk add --no-cache ${recipe.apkPackages.joinToString(" ")}"
                                } else {
                                    "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends ${recipe.aptPackages.joinToString(" ")}"
                                }
                                val res = SnapLinuxContainerEngine.runProotCommandStreaming(
                                    context = context,
                                    distroRoot = rootfsDir,
                                    shellCommand = cmd,
                                    processTag = "snap_recipe_${recipe.id}"
                                ) { line ->
                                    SnapLinuxContainerLogStore.appendLinuxAuto(context.filesDir, instance.containerId, line)
                                }
                                onSetBusy(false)
                                onBanner("Recipe '${recipe.title}' finished (exit=${res.exitCode}).")
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Install", fontSize = 12.sp) }
                }
            }
        }
        item {
            Spacer(Modifier.height(6.dp))
            var aiBackend by remember { mutableStateOf(SnapEndgameSuiteEngine.LocalAiBackend.LLAMA_CPP) }
            var useVulkan by remember { mutableStateOf(true) }
            var modelPath by remember { mutableStateOf("/root/models/model.gguf") }
            val spec = remember(aiBackend, useVulkan, modelPath) {
                SnapEndgameSuiteEngine.buildLocalAiServerRecipe(
                    backend = aiBackend,
                    bindHost = "127.0.0.1",
                    useVulkanIfAvailable = useVulkan,
                    modelPath = modelPath
                )
            }
            Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsAccent.copy(alpha = 0.6f))) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Local AI Server Recipe (Localhost-Safe)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ToolsAccent)
                    Text("SnapPorts: ${spec.snapPortLabel} • Default localhost-only (127.0.0.1)", fontSize = 10.sp, color = Color(0xFF94A3B8), fontFamily = FontFamily.Monospace)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SnapEndgameSuiteEngine.LocalAiBackend.entries.forEach { b ->
                            FilterChip(
                                selected = aiBackend == b,
                                onClick = { aiBackend = b },
                                label = { Text(b.label, fontSize = 11.sp) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("tools_ai_backend_${b.id}")
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Auto-detect Vulkan GPU (CPU fallback)", fontSize = 11.sp, color = Color(0xFFE2E8F0))
                        Switch(checked = useVulkan, onCheckedChange = { useVulkan = it })
                    }
                    if (aiBackend == SnapEndgameSuiteEngine.LocalAiBackend.LLAMA_CPP) {
                        OutlinedTextField(
                            value = modelPath,
                            onValueChange = { modelPath = it },
                            label = { Text("GGUF Model Path in Container", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("tools_ai_model_path_input")
                        )
                    }
                    Button(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                onSetBusy(true)
                                val res = withContext(Dispatchers.IO) {
                                    SnapLinuxContainerEngine.runProotCommandStreaming(
                                        context = context,
                                        distroRoot = rootfsDir,
                                        shellCommand = spec.shellCommand,
                                        processTag = "snap_local_ai_${aiBackend.id}"
                                    ) { line ->
                                        SnapLinuxContainerLogStore.appendLinuxAuto(context.filesDir, instance.containerId, line)
                                    }
                                }
                                onSetBusy(false)
                                onBanner("${spec.snapPortLabel} exited (${res.exitCode}). Check Advanced Logs for output.")
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("tools_launch_local_ai_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = ToolsSuccess, contentColor = Color(0xFF04120A))
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "Launch Local AI Server", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Launch ${aiBackend.label} (127.0.0.1:${spec.port})", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SnapshotsTabContent(
    context: Context,
    instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
    containerDir: File,
    isAdrenoGpu: Boolean,
    busy: Boolean,
    onSetBusy: (Boolean) -> Unit,
    onBanner: (String) -> Unit,
    onContainersChanged: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var snapshots by remember { mutableStateOf<List<SnapLinuxWorkstationToolsEngine.SnapshotRecord>>(emptyList()) }
    var labelInput by remember { mutableStateOf("clean-desktop") }
    var ephemeral by remember { mutableStateOf(instance.config.ephemeralSandboxMode) }
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.US) }

    fun reload() {
        scope.launch {
            snapshots = withContext(Dispatchers.IO) {
                SnapLinuxWorkstationToolsEngine.listNamedSnapshots(containerDir)
            }
        }
    }

    LaunchedEffect(containerDir.absolutePath) { reload() }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Ephemeral Sandbox Mode", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color(0xFFF8FAFC))
                Text("Discard rootfs changes on session exit", fontSize = 10.sp, color = Color(0xFF94A3B8))
            }
            Switch(
                checked = ephemeral,
                onCheckedChange = { next ->
                    ephemeral = next
                    scope.launch {
                        SnapLinuxContainerEngine.saveAndApplyContainerConfig(
                            filesDir = context.filesDir,
                            instance = instance,
                            updatedConfig = instance.config.copy(ephemeralSandboxMode = next),
                            isAdrenoGpu = isAdrenoGpu
                        )
                        onContainersChanged()
                        onBanner("Ephemeral Sandbox Mode: ${if (next) "ON" else "OFF"}")
                    }
                },
                modifier = Modifier.testTag("tools_ephemeral_switch")
            )
        }
        OutlinedButton(
            enabled = !busy,
            onClick = {
                scope.launch {
                    onSetBusy(true)
                    val rep = withContext(Dispatchers.IO) {
                        SnapCheckpoint2ExtrasEngine.safeFactoryResetRootfs(containerDir)
                    }
                    onSetBusy(false)
                    onContainersChanged()
                    onBanner("Safe Factory Reset complete (wiped ${rep.wipedEntryCount}, preserved: ${rep.preservedPaths.joinToString().ifBlank { "none" }}).")
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 8.dp).testTag("tools_safe_factory_reset_btn"),
            border = BorderStroke(1.dp, ToolsDanger.copy(alpha = 0.7f))
        ) {
            Icon(Icons.Default.Restore, contentDescription = "Safe Factory Reset", tint = ToolsDanger, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Safe Factory Reset Rootfs (Keeps /mnt/backup & ~/SnapShared)", color = ToolsDanger, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
        ) {
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        onSetBusy(true)
                        val cmd = com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.buildLinuxDesktopBackupCommand(instance.containerId)
                        val rootfs = File(containerDir, "rootfs")
                        val res = withContext(Dispatchers.IO) {
                            runCatching {
                                val r = SnapLinuxContainerEngine.runProotCommandStreaming(
                                    context = context,
                                    distroRoot = rootfs,
                                    shellCommand = cmd,
                                    processTag = "snap_desktop_backup",
                                    extraEnv = emptyMap()
                                )
                                r.exitCode to (r.stdout.ifBlank { r.stderr })
                            }.getOrElse { -1 to "Backup failed: ${it.message}" }
                        }
                        onSetBusy(false)
                        onBanner("Desktop backup (exit ${res.first}) saved to ~/SnapShared/Backups/")
                    }
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("tools_desktop_backup_btn")
            ) {
                Text("Backup Desktop", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        onSetBusy(true)
                        val rootfs = File(containerDir, "rootfs")
                        val newest = withContext(Dispatchers.IO) {
                            File(rootfs, "root/SnapShared/Backups").listFiles()
                                ?.filter { it.isFile && it.name.endsWith(".tar.gz") }
                                ?.maxByOrNull { it.lastModified() }
                        }
                        if (newest == null) {
                            onSetBusy(false)
                            onBanner("No desktop backup .tar.gz found in ~/SnapShared/Backups/")
                        } else {
                            val cmd = com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.buildLinuxDesktopRestoreCommand(
                                "/root/SnapShared/Backups/${newest.name}"
                            )
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    val r = SnapLinuxContainerEngine.runProotCommandStreaming(
                                        context = context,
                                        distroRoot = rootfs,
                                        shellCommand = cmd,
                                        processTag = "snap_desktop_restore",
                                        extraEnv = emptyMap()
                                    )
                                    r.exitCode to (r.stdout.ifBlank { r.stderr })
                                }.getOrElse { -1 to "Restore failed: ${it.message}" }
                            }
                            onSetBusy(false)
                            onBanner("Restored ${newest.name} (exit ${res.first})")
                        }
                    }
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("tools_desktop_restore_btn")
            ) {
                Text("Restore Latest", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = labelInput,
                onValueChange = { labelInput = it },
                label = { Text("Snapshot Label") },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("tools_snapshot_label_input")
            )
            Button(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        onSetBusy(true)
                        val rec = withContext(Dispatchers.IO) {
                            SnapLinuxWorkstationToolsEngine.createNamedSnapshot(containerDir, labelInput)
                        }
                        onSetBusy(false)
                        reload()
                        onBanner("Created snapshot '${rec.label}' (${formatBytes(rec.sizeBytes)}).")
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("tools_create_snapshot_btn")
            ) {
                Icon(Icons.Default.History, contentDescription = "Save Snapshot", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Save")
            }
        }
        Spacer(Modifier.height(10.dp))
        if (snapshots.isEmpty()) {
            EmptyStateCard("No named snapshots yet. Create a checkpoint before major upgrades or experiments.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(snapshots, key = { it.id }) { snap ->
                    Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsBorder)) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(snap.label, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color(0xFFF8FAFC))
                            Text(
                                "${fmt.format(Date(snap.createdAtMs))} • ${formatBytes(snap.sizeBytes)}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = Color(0xFF94A3B8)
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = {
                                        scope.launch {
                                            onSetBusy(true)
                                            val ok = withContext(Dispatchers.IO) {
                                                SnapLinuxWorkstationToolsEngine.rollbackSnapshot(containerDir, snap)
                                            }
                                            onSetBusy(false)
                                            onContainersChanged()
                                            onBanner(if (ok) "Rolled back to '${snap.label}'." else "Rollback failed.")
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.Restore, contentDescription = "Rollback", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Rollback")
                                }
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = {
                                        scope.launch {
                                            onSetBusy(true)
                                            val newId = "${instance.containerId}_fork_${System.currentTimeMillis() % 10000}"
                                            withContext(Dispatchers.IO) {
                                                SnapLinuxWorkstationToolsEngine.forkSnapshotToNewContainer(
                                                    filesDir = context.filesDir,
                                                    snapshot = snap,
                                                    newContainerId = newId,
                                                    newName = "${instance.displayTitle} (${snap.label})",
                                                    baseConfig = instance.config
                                                )
                                            }
                                            onSetBusy(false)
                                            onContainersChanged()
                                            onBanner("Forked snapshot '${snap.label}' -> '$newId'.")
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Fork Copy") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GpuBenchTabContent(
    context: Context,
    instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
    rootfsDir: File,
    containerDir: File,
    busy: Boolean,
    onSetBusy: (Boolean) -> Unit,
    onBanner: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var cacheBytes by remember { mutableStateOf(0L) }
    var scorecards by remember { mutableStateOf<List<SnapLinuxWorkstationToolsEngine.BenchmarkScoreEntry>>(emptyList()) }

    fun reload() {
        scope.launch {
            cacheBytes = withContext(Dispatchers.IO) {
                SnapLinuxWorkstationToolsEngine.measureShaderCacheBytes(rootfsDir)
            }
            scorecards = withContext(Dispatchers.IO) {
                SnapLinuxWorkstationToolsEngine.loadBenchmarkScorecards(containerDir)
            }
        }
    }

    LaunchedEffect(rootfsDir.absolutePath) { reload() }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsBorder)) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text("GPU Shader Cache Manager", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ToolsAccent)
                    Text(
                        "Mesa / RADV / DXVK cache: ${formatBytes(cacheBytes)} • Cap: ${instance.config.mesaShaderCacheMaxSize}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = Color(0xFFCBD5E1),
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                scope.launch {
                                    val cleared = withContext(Dispatchers.IO) {
                                        SnapLinuxWorkstationToolsEngine.clearShaderCaches(rootfsDir)
                                    }
                                    reload()
                                    onBanner("Cleared $cleared shader cache director(ies).")
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_clear_shader_cache_btn")
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = "Clear Shader Cache", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Purge Cache")
                        }
                        Button(
                            enabled = !busy,
                            onClick = {
                                scope.launch {
                                    onSetBusy(true)
                                    val script = SnapLinuxWorkstationToolsEngine.buildAvailabilityFilteredPluginInstallScript()
                                    val res = SnapLinuxContainerEngine.runProotCommandStreaming(
                                        context = context,
                                        distroRoot = rootfsDir,
                                        shellCommand = script,
                                        processTag = "snap_xfce_plugins"
                                    )
                                    onSetBusy(false)
                                    onBanner("XFCE4 Trixie plugins pass finished (exit=${res.exitCode}).")
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_install_xfce_plugins_btn")
                        ) { Text("XFCE Plugins", fontSize = 12.sp) }
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = ToolsCardBg), border = BorderStroke(1.dp, ToolsBorder)) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("GPU Benchmark Scorecard", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color(0xFFF8FAFC), modifier = Modifier.weight(1f))
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                scope.launch {
                                    onSetBusy(true)
                                    val res = SnapLinuxContainerEngine.runProotCommandStreaming(
                                        context = context,
                                        distroRoot = rootfsDir,
                                        shellCommand = "command -v glxgears >/dev/null 2>&1 && timeout 4 glxgears -info 2>&1 | tail -n 5 || glxinfo -B 2>&1 | head -n 12",
                                        processTag = "snap_gpu_bench"
                                    )
                                    val fpsMatch = Regex("""(\d+(?:\.\d+)?)\s*FPS""", RegexOption.IGNORE_CASE).find(res.stdout)
                                    val fps = fpsMatch?.groupValues?.get(1)?.toFloatOrNull()
                                    if (fps != null) {
                                        withContext(Dispatchers.IO) {
                                            SnapLinuxWorkstationToolsEngine.saveBenchmarkScore(
                                                containerDir,
                                                SnapLinuxWorkstationToolsEngine.BenchmarkScoreEntry(
                                                    driverLabel = instance.config.gpuBackend.name,
                                                    benchmarkName = "glxgears",
                                                    scoreFps = fps,
                                                    timestampMs = System.currentTimeMillis()
                                                )
                                            )
                                        }
                                        reload()
                                        onBanner("Recorded benchmark: $fps FPS (${instance.config.gpuBackend.name}).")
                                    } else {
                                        onBanner("Install mesa-utils to run glxgears FPS benchmark.")
                                    }
                                    onSetBusy(false)
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("tools_run_gpu_bench_btn")
                        ) {
                            Icon(Icons.Default.Speed, contentDescription = "Run Benchmark", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Run")
                        }
                    }
                    if (scorecards.isEmpty()) {
                        Text("No benchmark runs recorded yet.", fontSize = 11.sp, color = Color(0xFF94A3B8), modifier = Modifier.padding(top = 6.dp))
                    } else {
                        scorecards.forEach { s ->
                            Text(
                                "• ${s.benchmarkName} (${s.driverLabel}): ${String.format(Locale.US, "%.1f", s.scoreFps)} FPS",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = ToolsSuccess,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyStateCard(message: String) {
    Surface(
        color = ToolsCardBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, ToolsBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            color = Color(0xFF94A3B8),
            fontSize = 12.sp,
            modifier = Modifier.padding(16.dp)
        )
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun resolveLocalLanIpv4(): String = runCatching {
    NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .firstOrNull { !it.isLoopbackAddress }
        ?.hostAddress ?: "127.0.0.1"
}.getOrDefault("127.0.0.1")

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}
