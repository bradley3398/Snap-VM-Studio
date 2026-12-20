package com.ruralerides.snapvm.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.PerfHudDisplayMode
import com.ruralerides.snapvm.engine.PerformanceHudLogic
import com.ruralerides.snapvm.engine.PrefixSnapshotMeta
import com.ruralerides.snapvm.engine.ThermalWarningLevel
import com.ruralerides.snapvm.engine.WineAppAutoTuner
import com.ruralerides.snapvm.engine.WineAppProfileOverride
import com.ruralerides.snapvm.engine.WineAppProfileStore
import com.ruralerides.snapvm.engine.WineAudioBridgeServer
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineLivePerfMetrics
import com.ruralerides.snapvm.engine.WinePrefixSnapshotHelper
import com.ruralerides.snapvm.engine.WineShortcutStore
import com.ruralerides.snapvm.engine.WineSyncPrimitiveOption
import com.ruralerides.snapvm.engine.WineTranslatorOption
import com.ruralerides.snapvm.engine.WinlatorBox64Preset
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WineSnapshotsAndCloneSheet(
    vm: VirtualMachineEntity,
    isContainerRunning: Boolean,
    filesDir: File,
    prefixDir: File,
    onStopBeforeRestore: () -> Unit,
    onCloneContainer: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var snapshots by remember { mutableStateOf<List<PrefixSnapshotMeta>>(emptyList()) }
    var prefixBytes by remember { mutableStateOf(0L) }
    var sysRegKb by remember { mutableStateOf(0L) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var cloneNameDraft by remember(vm.name) { mutableStateOf("${vm.name} (Clone)") }
    var refreshTick by remember { mutableIntStateOf(0) }
    var pendingExportSnap by remember { mutableStateOf<PrefixSnapshotMeta?>(null) }

    LaunchedEffect(vm.id, prefixDir, refreshTick) {
        withContext(Dispatchers.IO) {
            snapshots = WinePrefixSnapshotHelper.listSnapshots(filesDir, vm.id)
            prefixBytes = WinePrefixSnapshotHelper.calculatePrefixDiskUsageBytes(prefixDir)
            sysRegKb = File(prefixDir, "system.reg").takeIf { it.isFile }?.length()?.div(1024L) ?: 0L
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/gzip")
    ) { uri: Uri? ->
        val snap = pendingExportSnap
        pendingExportSnap = null
        if (uri != null && snap != null) {
            scope.launch(Dispatchers.IO) {
                busyMessage = "Exporting ${snap.name}…"
                val ok = context.contentResolver.openOutputStream(uri)?.use { out ->
                    WinePrefixSnapshotHelper.exportSnapshotToStream(snap.file, out)
                } == true
                withContext(Dispatchers.Main) {
                    busyMessage = null
                    statusMessage = if (ok) "Exported snapshot to Android storage." else "Snapshot export failed."
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                busyMessage = "Importing snapshot archive…"
                val imported = context.contentResolver.openInputStream(uri)?.use { input ->
                    WinePrefixSnapshotHelper.importSnapshotFromStream(filesDir, vm.id, input)
                }
                withContext(Dispatchers.Main) {
                    busyMessage = null
                    statusMessage = if (imported != null) "Imported snapshot '${imported.name}'." else "Import failed."
                    refreshTick++
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.surfaceColor,
        modifier = Modifier.testTag("wine_snapshots_clone_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Backup, Clone & Snapshot Restore",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Text(
                text = "${vm.name} • Prefix %.1f MB • system.reg ${sysRegKb} KB".format(
                    Locale.US,
                    prefixBytes / (1024.0 * 1024.0)
                ),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = tokens.secondaryAccent
            )

            busyMessage?.let { msg ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = tokens.textPrimary)
                }
            }
            statusMessage?.let { msg ->
                Text(msg, style = MaterialTheme.typography.labelSmall, color = Color(0xFF34D399))
            }

            // Clone Container Section
            Surface(
                shape = tokens.nestedPanelShape(),
                color = tokens.backgroundColor,
                border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "CLONE CONTAINER (DEEP COPY)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.primaryAccent
                    )
                    OutlinedTextField(
                        value = cloneNameDraft,
                        onValueChange = { cloneNameDraft = it },
                        label = { Text("New cloned container name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("wine_clone_name_input")
                    )
                    FilledTonalButton(
                        onClick = {
                            onCloneContainer(cloneNameDraft.trim().ifBlank { "${vm.name} (Clone)" })
                            statusMessage = "Started cloning '${vm.name}'…"
                        },
                        enabled = busyMessage == null,
                        colors = snapVmTonalButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("wine_clone_confirm_btn")
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clone Container (drive_c + Registry + Shortcuts)")
                    }
                }
            }

            // Snapshot Actions
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            busyMessage = "Creating compressed prefix snapshot…"
                            val created = WinePrefixSnapshotHelper.createSnapshot(filesDir, vm.id, prefixDir)
                            withContext(Dispatchers.Main) {
                                busyMessage = null
                                statusMessage = if (created != null) {
                                    "Saved snapshot '${created.name}' (%.1f MB).".format(
                                        Locale.US,
                                        created.length() / (1024.0 * 1024.0)
                                    )
                                } else {
                                    "Snapshot failed — initialize prefix first."
                                }
                                refreshTick++
                            }
                        }
                    },
                    enabled = busyMessage == null,
                    colors = snapVmPrimaryButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("wine_create_snapshot_btn")
                ) {
                    Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Create Snapshot")
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    enabled = busyMessage == null,
                    shape = tokens.buttonShape(),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("wine_import_snapshot_btn")
                ) {
                    Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import .tar.gz")
                }
            }

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))
            Text(
                text = "SAVED SNAPSHOTS (${snapshots.size})",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.secondaryAccent
            )
            if (snapshots.isEmpty()) {
                Text(
                    text = "No snapshots saved yet. Create a snapshot before installing drivers or mods for instant rollback.",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    snapshots.forEach { snap ->
                        Surface(
                            shape = tokens.nestedPanelShape(),
                            color = tokens.backgroundColor,
                            border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = snap.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tokens.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${snap.formattedDate} • %.1f MB".format(
                                            Locale.US,
                                            snap.sizeBytes / (1024.0 * 1024.0)
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (isContainerRunning) onStopBeforeRestore()
                                        scope.launch(Dispatchers.IO) {
                                            busyMessage = "Restoring ${snap.name}…"
                                            val ok = WinePrefixSnapshotHelper.restoreSnapshotWithFilesDir(
                                                filesDir = filesDir,
                                                containerId = vm.id,
                                                prefixDir = prefixDir,
                                                snapshotFile = snap.file
                                            )
                                            withContext(Dispatchers.Main) {
                                                busyMessage = null
                                                statusMessage = if (ok) "Restored '${snap.name}' cleanly." else "Restore failed."
                                                refreshTick++
                                            }
                                        }
                                    },
                                    enabled = busyMessage == null,
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Restore, contentDescription = "Restore ${snap.name}", tint = Color(0xFF34D399))
                                }
                                IconButton(
                                    onClick = {
                                        pendingExportSnap = snap
                                        exportLauncher.launch(snap.name)
                                    },
                                    enabled = busyMessage == null,
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = "Export ${snap.name}", tint = tokens.primaryAccent)
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch(Dispatchers.IO) {
                                            WinePrefixSnapshotHelper.deleteSnapshot(snap.file)
                                            withContext(Dispatchers.Main) { refreshTick++ }
                                        }
                                    },
                                    enabled = busyMessage == null,
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete ${snap.name}", tint = MaterialTheme.colorScheme.error)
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
fun WineAppProfilesSheet(
    vm: VirtualMachineEntity,
    filesDir: File,
    prefixDir: File,
    initialExeKey: String? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val initialNormalizedKey = remember(initialExeKey) {
        initialExeKey?.let { WineAppProfileOverride.normalizeExecutableKey(it) }.orEmpty()
    }
    var profiles by remember { mutableStateOf<List<WineAppProfileOverride>>(emptyList()) }
    var discoveredExes by remember { mutableStateOf<List<String>>(emptyList()) }
    var exeInput by remember(initialNormalizedKey) { mutableStateOf(initialNormalizedKey) }
    var selectedDpi by remember { mutableStateOf<Int?>(null) }
    var selectedRes by remember { mutableStateOf<String?>(null) }
    var selectedBox64 by remember { mutableStateOf<WinlatorBox64Preset?>(null) }
    var selectedDx by remember { mutableStateOf<WineDxWrapperOption?>(null) }
    var selectedFpsCap by remember { mutableStateOf<Int?>(null) }
    var selectedGraphicsOverride by remember { mutableStateOf<String?>(null) }
    var selectedWindowMode by remember { mutableStateOf<String?>(null) }
    var selectedTranslator by remember { mutableStateOf<WineTranslatorOption?>(null) }
    var selectedSync by remember { mutableStateOf<WineSyncPrimitiveOption?>(null) }
    var selectedAudioLatency by remember { mutableStateOf<String?>(null) }
    var selectedInputMode by remember { mutableStateOf<String?>(null) }
    var selectedSysmem by remember { mutableStateOf<Boolean?>(null) }
    var autoTuneReason by remember { mutableStateOf<String?>(null) }
    var autoTuneNotes by remember { mutableStateOf<List<String>>(emptyList()) }
    var autoTuneExtraEnv by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var showAdvancedOverrides by remember { mutableStateOf(false) }
    var customArgsInput by remember { mutableStateOf("") }
    var bypassAllShims by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }

    fun loadProfileIntoForm(p: WineAppProfileOverride) {
        exeInput = p.displayName
        selectedDpi = p.dpiScale
        selectedRes = p.resolution
        selectedBox64 = p.box64Preset
        selectedDx = p.dxWrapper
        selectedFpsCap = p.fpsLimit
        selectedGraphicsOverride = p.graphicsOverride
        selectedWindowMode = p.windowMode
        selectedTranslator = p.translatorEngine
        selectedSync = p.syncPrimitive
        selectedAudioLatency = p.audioLatencyPresetId
        selectedInputMode = p.preferredInputMode
        selectedSysmem = p.tuDebugSysmem
        autoTuneReason = p.autoTuneReason
        autoTuneExtraEnv = p.extraEnvVars
        customArgsInput = p.customArgs
        bypassAllShims = p.bypassAllShims
    }

    LaunchedEffect(vm.id, prefixDir, refreshTick) {
        withContext(Dispatchers.IO) {
            profiles = WineAppProfileStore.loadProfiles(filesDir, vm.id)
            discoveredExes = WineShortcutStore.discoverPrefixShortcuts(prefixDir)
                .map { WineAppProfileOverride.normalizeExecutableKey(it.guestCommand) }
                .filter { it.endsWith(".exe") }
                .distinct()
                .take(12)
        }
    }

    LaunchedEffect(profiles, initialNormalizedKey) {
        if (initialNormalizedKey.isNotEmpty()) {
            val match = profiles.firstOrNull { it.normalizedKey() == initialNormalizedKey }
            if (match != null) {
                loadProfileIntoForm(match)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.surfaceColor,
        modifier = Modifier.testTag("wine_app_profiles_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Per-App Smart Auto-Tuner & Profiles",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Text(
                text = "One-tap hardware tuning for every .exe — with full manual overrides when you want them.",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary
            )

            OutlinedTextField(
                value = exeInput,
                onValueChange = { exeInput = it },
                label = { Text("Executable name (e.g. game.exe, My Game.exe)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("wine_profile_exe_input")
            )

            if (discoveredExes.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    discoveredExes.forEach { exe ->
                        FilterChip(
                            selected = exeInput.equals(exe, ignoreCase = true),
                            onClick = { exeInput = exe },
                            label = { Text(exe) }
                        )
                    }
                }
            }

            // One-Tap Smart Auto-Tune Card
            Surface(
                shape = tokens.nestedPanelShape(),
                color = tokens.backgroundColor,
                border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth().testTag("wine_auto_tune_card")
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "Smart Auto-Tuner",
                            tint = tokens.primaryAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "SMART AUTO-TUNER",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.primaryAccent
                            )
                            Text(
                                text = "Reads live GPU, Vulkan version, 16 KB kernel, and .exe type",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        WineAppAutoTuner.TuningArchetype.entries.forEach { arch ->
                            FilledTonalButton(
                                onClick = {
                                    val target = exeInput.trim().ifBlank { "game.exe" }
                                    scope.launch(Dispatchers.IO) {
                                        val rec = WineAppAutoTuner.autoTuneForHost(
                                            context = context,
                                            executableInput = target,
                                            archetype = arch
                                        )
                                        withContext(Dispatchers.Main) {
                                            loadProfileIntoForm(rec.profile)
                                            autoTuneNotes = rec.explanations
                                            statusMessage = "Auto-tuned '${rec.profile.displayName}' → ${rec.headline}"
                                        }
                                    }
                                },
                                colors = snapVmTonalButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("wine_autotune_${arch.id}_btn")
                            ) {
                                Text(arch.shortLabel, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Button(
                        onClick = {
                            val target = exeInput.trim().ifBlank {
                                discoveredExes.firstOrNull() ?: "game.exe"
                            }
                            scope.launch(Dispatchers.IO) {
                                val rec = WineAppAutoTuner.autoTuneForHost(
                                    context = context,
                                    executableInput = target,
                                    archetype = null
                                )
                                val updated = WineAppProfileStore.upsertProfile(filesDir, vm.id, rec.profile)
                                WineAppProfileStore.applyProfilesToUserReg(prefixDir, updated)
                                withContext(Dispatchers.Main) {
                                    loadProfileIntoForm(rec.profile)
                                    autoTuneNotes = rec.explanations
                                    statusMessage = "Auto-tuned & saved '${rec.profile.displayName}' (${rec.archetype.label})."
                                    refreshTick++
                                }
                            }
                        },
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("wine_autotune_save_btn")
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Auto-Tune & Save This App", fontWeight = FontWeight.Bold)
                    }

                    if (autoTuneNotes.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            autoTuneNotes.take(4).forEach { note ->
                                Text(
                                    text = "• $note",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }
                }
            }

            Text("FRAME RATE CAP (DXVK + X11)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf<Pair<Int?, String>>(null to "Uncapped", 30 to "30 FPS", 45 to "45 FPS", 60 to "60 FPS", 90 to "90 FPS", 120 to "120 FPS").forEach { (cap, label) ->
                    FilterChip(selected = selectedFpsCap == cap, onClick = { selectedFpsCap = cap }, label = { Text(label) })
                }
            }

            Text("AUDIO LATENCY (ANTI-CRACKLE)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = selectedAudioLatency == null, onClick = { selectedAudioLatency = null }, label = { Text("Default") })
                WineAudioBridgeServer.AudioLatencyPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = selectedAudioLatency == preset.id,
                        onClick = { selectedAudioLatency = preset.id },
                        label = { Text(preset.label) },
                        modifier = Modifier.testTag("wine_profile_audio_${preset.id}")
                    )
                }
            }

            Text("TOUCH & INPUT MODE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    null to "Default",
                    WineAppProfileOverride.INPUT_DIRECT_TOUCH to "Direct Touch",
                    WineAppProfileOverride.INPUT_TRACKPAD_RELATIVE to "Trackpad",
                    WineAppProfileOverride.INPUT_GAMEPAD_OVERLAY to "Gamepad"
                ).forEach { (mode, label) ->
                    FilterChip(
                        selected = selectedInputMode == mode,
                        onClick = { selectedInputMode = mode },
                        label = { Text(label) },
                        modifier = Modifier.testTag("wine_profile_input_${(mode ?: "default").lowercase(Locale.ROOT)}")
                    )
                }
            }

            // Collapsible Manual Overrides so setup stays uncluttered by default
            Surface(
                shape = tokens.nestedPanelShape(),
                color = tokens.backgroundColor,
                border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAdvancedOverrides = !showAdvancedOverrides }
                    .testTag("wine_profile_advanced_toggle")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (showAdvancedOverrides) "Hide Manual Engine Overrides" else "Show Manual Engine Overrides (Box64, DX, DPI, Sync)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.secondaryAccent
                    )
                    Icon(
                        imageVector = if (showAdvancedOverrides) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = tokens.secondaryAccent
                    )
                }
            }

            if (showAdvancedOverrides) {
                Text("DPI OVERRIDE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf<Pair<Int?, String>>(null to "Default", 96 to "96 DPI", 120 to "120 DPI", 144 to "144 DPI", 192 to "192 DPI").forEach { (dpi, label) ->
                        FilterChip(selected = selectedDpi == dpi, onClick = { selectedDpi = dpi }, label = { Text(label) })
                    }
                }

                Text("VIRTUAL DESKTOP RESOLUTION", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf<Pair<String?, String>>(null to "Container Default", "800x600" to "800×600", "1024x768" to "1024×768", "1280x720" to "1280×720", "1600x900" to "1600×900", "1920x1080" to "1920×1080").forEach { (res, label) ->
                        FilterChip(selected = selectedRes == res, onClick = { selectedRes = res }, label = { Text(label) })
                    }
                }

                Text("TRANSLATOR ENGINE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = selectedTranslator == null, onClick = { selectedTranslator = null }, label = { Text("Default") })
                    WineTranslatorOption.entries.forEach { tr ->
                        FilterChip(
                            selected = selectedTranslator == tr,
                            onClick = { selectedTranslator = tr },
                            label = { Text(tr.label.substringBefore(" (")) }
                        )
                    }
                }

                Text("SYNC PRIMITIVE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = selectedSync == null, onClick = { selectedSync = null }, label = { Text("Default") })
                    WineSyncPrimitiveOption.entries.forEach { sync ->
                        FilterChip(
                            selected = selectedSync == sync,
                            onClick = { selectedSync = sync },
                            label = { Text(sync.label.substringBefore(" (")) }
                        )
                    }
                }

                Text("BOX64 DYNAREC PRESET", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = selectedBox64 == null, onClick = { selectedBox64 = null }, label = { Text("Default") })
                    WinlatorBox64Preset.entries.forEach { preset ->
                        FilterChip(selected = selectedBox64 == preset, onClick = { selectedBox64 = preset }, label = { Text(preset.label) })
                    }
                }

                Text("DIRECTX WRAPPER", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = selectedDx == null, onClick = { selectedDx = null }, label = { Text("Default") })
                    WineDxWrapperOption.entries.forEach { dx ->
                        FilterChip(selected = selectedDx == dx, onClick = { selectedDx = dx }, label = { Text(dx.label.substringBefore(" (")) })
                    }
                }

                Text("GRAPHICS BACKEND OVERRIDE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        null to "Default",
                        WineAppProfileOverride.GRAPHICS_DXVK_VULKAN to "DXVK Vulkan",
                        WineAppProfileOverride.GRAPHICS_WINED3D_OPENGL to "WineD3D OpenGL",
                        WineAppProfileOverride.GRAPHICS_SOFTWARE_GDI to "Software GDI"
                    ).forEach { (gId, label) ->
                        FilterChip(
                            selected = selectedGraphicsOverride == gId,
                            onClick = { selectedGraphicsOverride = gId },
                            label = { Text(label) },
                            modifier = Modifier.testTag("wine_profile_gfx_${(gId ?: "default").lowercase(Locale.ROOT)}")
                        )
                    }
                }

                Text("WINDOW MODE OVERRIDE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        null to "Default",
                        WineAppProfileOverride.WINDOW_ROOTLESS to "Rootless",
                        WineAppProfileOverride.WINDOW_VIRTUAL_DESKTOP to "Virtual Desktop"
                    ).forEach { (wId, label) ->
                        FilterChip(
                            selected = selectedWindowMode == wId,
                            onClick = { selectedWindowMode = wId },
                            label = { Text(label) },
                            modifier = Modifier.testTag("wine_profile_window_${(wId ?: "default").lowercase(Locale.ROOT)}")
                        )
                    }
                }

                Text("ADRENO TURNIP SYSMEM (GEN 8 / A830)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tokens.primaryAccent)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf<Pair<Boolean?, String>>(null to "Auto", true to "Force Sysmem", false to "Off (GMEM Fast)").forEach { (flag, label) ->
                        FilterChip(selected = selectedSysmem == flag, onClick = { selectedSysmem = flag }, label = { Text(label) })
                    }
                }

                OutlinedTextField(
                    value = customArgsInput,
                    onValueChange = { customArgsInput = it },
                    label = { Text("Custom Launch Arguments (e.g. --disable-gpu -windowed)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wine_profile_custom_args_input")
                )

                Surface(
                    shape = tokens.nestedPanelShape(),
                    color = tokens.backgroundColor,
                    border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Bypass All Shims (Raw Launch)",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "Launch .exe completely unmodified without pre-flight or compatibility shims to isolate bugs.",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }
                        Switch(
                            checked = bypassAllShims,
                            onCheckedChange = { bypassAllShims = it },
                            modifier = Modifier.testTag("wine_profile_bypass_all_shims_switch")
                        )
                    }
                }
            }

            WinePhase2ProfilePanel(
                containerId = "vm_${vm.id}",
                executableInput = exeInput,
                filesDir = filesDir,
                onStatusMessage = { msg -> statusMessage = msg }
            )

            OutlinedButton(
                onClick = {
                    val key = WineAppProfileOverride.normalizeExecutableKey(exeInput)
                    if (key.isBlank()) {
                        statusMessage = "Enter an executable name (e.g. notepad.exe)."
                        return@OutlinedButton
                    }
                    scope.launch(Dispatchers.IO) {
                        val updated = WineAppProfileStore.upsertProfile(
                            filesDir,
                            vm.id,
                            WineAppProfileOverride(
                                executableKey = key,
                                displayName = key,
                                dpiScale = selectedDpi,
                                resolution = selectedRes,
                                box64Preset = selectedBox64,
                                dxWrapper = selectedDx,
                                fpsLimit = selectedFpsCap,
                                extraEnvVars = autoTuneExtraEnv,
                                graphicsOverride = selectedGraphicsOverride,
                                windowMode = selectedWindowMode,
                                customArgs = customArgsInput.trim(),
                                bypassAllShims = bypassAllShims,
                                translatorEngine = selectedTranslator,
                                syncPrimitive = selectedSync,
                                audioLatencyPresetId = selectedAudioLatency,
                                preferredInputMode = selectedInputMode,
                                tuDebugSysmem = selectedSysmem,
                                autoTunedAtMs = if (autoTuneReason != null) System.currentTimeMillis() else null,
                                autoTuneReason = autoTuneReason
                            )
                        )
                        WineAppProfileStore.applyProfilesToUserReg(prefixDir, updated)
                        withContext(Dispatchers.Main) {
                            statusMessage = "Saved per-app override for '$key' & synced to user.reg."
                            exeInput = ""
                            customArgsInput = ""
                            bypassAllShims = false
                            autoTuneReason = null
                            autoTuneExtraEnv = emptyMap()
                            autoTuneNotes = emptyList()
                            refreshTick++
                        }
                    }
                },
                shape = tokens.buttonShape(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("wine_profile_save_btn")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save Custom Override", fontWeight = FontWeight.Bold)
            }

            statusMessage?.let { msg ->
                Text(msg, style = MaterialTheme.typography.labelSmall, color = Color(0xFF34D399))
            }

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))
            Text(
                text = "ACTIVE PER-APP OVERRIDES (${profiles.size})",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.secondaryAccent
            )
            if (profiles.isEmpty()) {
                Text(
                    text = "No per-app overrides configured yet. Tap Auto-Tune above to tune your first app in one click.",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    profiles.forEach { p ->
                        Surface(
                            shape = tokens.nestedPanelShape(),
                            color = tokens.backgroundColor,
                            border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = p.displayName,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.textPrimary
                                    )
                                    val summary = listOfNotNull(
                                        p.autoTuneReason?.let { "Auto: $it" },
                                        if (p.bypassAllShims) "Bypass Shims (Raw)" else null,
                                        p.graphicsOverride,
                                        p.windowMode,
                                        p.dpiScale?.let { "${it} DPI" },
                                        p.resolution,
                                        p.box64Preset?.label?.let { "Box64: $it" },
                                        p.translatorEngine?.let { "Tr: ${it.id}" },
                                        p.syncPrimitive?.let { "Sync: ${it.id}" },
                                        p.dxWrapper?.label?.substringBefore(" ("),
                                        p.fpsLimit?.let { "${it} FPS" },
                                        p.audioLatencyPresetId?.let { "Audio: $it" },
                                        p.preferredInputMode?.let { "Input: $it" },
                                        if (p.tuDebugSysmem == true) "Sysmem" else null,
                                        p.customArgs.takeIf { it.isNotBlank() }?.let { "Args: $it" }
                                    ).joinToString(" • ").ifBlank { "Container defaults" }
                                    Text(
                                        text = summary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        loadProfileIntoForm(p)
                                        showAdvancedOverrides = true
                                        statusMessage = "Loaded '${p.displayName}' for editing."
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit ${p.displayName}", tint = tokens.primaryAccent)
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch(Dispatchers.IO) {
                                            val remaining = WineAppProfileStore.deleteProfile(filesDir, vm.id, p.executableKey)
                                            WineAppProfileStore.applyProfilesToUserReg(prefixDir, remaining)
                                            withContext(Dispatchers.Main) { refreshTick++ }
                                        }
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete ${p.displayName}", tint = MaterialTheme.colorScheme.error)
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

@Composable
fun WineLivePerformanceHudOverlay(
    mode: PerfHudDisplayMode,
    perfMetrics: WineLivePerfMetrics,
    cpuPercent: Float,
    ramRssMb: Int,
    batteryTempC: Float,
    wineConfig: WineContainerConfig?,
    onCycleMode: () -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (mode == PerfHudDisplayMode.OFF) return
    val thermal = PerformanceHudLogic.classifyThermalWarning(batteryTempC, isThrottled = false)
    val thermalLabel = when (thermal) {
        ThermalWarningLevel.NORMAL -> "Normal"
        ThermalWarningLevel.ELEVATED -> "Warm"
        ThermalWarningLevel.THROTTLING -> "Hot"
    }
    val thermalColor = when (thermal) {
        ThermalWarningLevel.NORMAL -> Color(0xFF34D399)
        ThermalWarningLevel.ELEVATED -> Color(0xFFFBBF24)
        ThermalWarningLevel.THROTTLING -> Color(0xFFF87171)
    }
    val fpsColor = when {
        perfMetrics.fps >= 45f -> Color(0xFF34D399)
        perfMetrics.fps >= 24f -> Color(0xFFFBBF24)
        else -> Color(0xFF38BDF8)
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xCC060B14),
        border = BorderStroke(1.dp, fpsColor.copy(alpha = 0.55f)),
        modifier = modifier
            .clickable(onClick = onCycleMode)
            .testTag("wine_live_perf_hud")
    ) {
        if (mode == PerfHudDisplayMode.COMPACT) {
            Row(
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(fpsColor)
                )
                Text(
                    text = String.format(Locale.US, "%.0f FPS", perfMetrics.fps),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = fpsColor
                )
                Text(
                    text = String.format(Locale.US, "%.1f ms", perfMetrics.frameTimeMs),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFFE2E8F0)
                )
                if (ramRssMb > 0) {
                    Text(
                        text = "${ramRssMb} MB",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF94A3B8)
                    )
                }
            }
        } else {
            val gpuBadge = wineConfig?.graphicsDriver?.label?.substringBefore(" (") ?: "Turnip"
            val dxBadge = wineConfig?.dxWrapper?.label?.substringBefore(" (") ?: "DXVK"
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "SNAPVM WINE HUD • $gpuBadge / $dxBadge",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF38BDF8)
                    )
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Hide Performance HUD",
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier
                            .size(15.dp)
                            .clickable(onClick = onHide)
                    )
                }
                Text(
                    text = String.format(
                        Locale.US,
                        "%.1f FPS (%.1f ms) • %dx%d • %d win",
                        perfMetrics.fps,
                        perfMetrics.frameTimeMs,
                        perfMetrics.width,
                        perfMetrics.height,
                        perfMetrics.mappedWindows
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = fpsColor
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "CPU %.0f%% • RAM %d MB • Temp %.1f°C (%s)",
                        cpuPercent,
                        ramRssMb,
                        batteryTempC,
                        thermalLabel
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = thermalColor
                )
            }
        }
    }
}
