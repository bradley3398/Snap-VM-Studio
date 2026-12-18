package com.ruralerides.snapvm.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.SnapGpuDriverManager
import com.ruralerides.snapvm.engine.SnapInputAndDisplayShaderEngine
import com.ruralerides.snapvm.engine.SnapPlayLibraryEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Checkpoint 3 / Section 5 & 6:
 * `SnapPlay` Big-Picture Console Mode (PS5 / Steam Deck-style horizontal carousel)
 * navigable by D-pad/Gamepad OR touch, paired with the Open-Source GPU Driver Bypass Studio
 * (Mesa Turnip / RADV / PanVK), FEX/Box64 presets, WinComponents matrix & `.snaprecipe.json` hub.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SnapPlayConsoleScreen(
    gpuRendererName: String,
    onLaunchItem: (SnapPlayLibraryEngine.SnapLibraryItem, SnapGpuDriverManager.SnapRecipe) -> Unit,
    onExitToStudio: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val carouselState = rememberLazyListState()

    val tags = remember { listOf("All", "Windows", "Linux", "VMs", "Gaming", "Work") }
    var selectedTag by remember { mutableStateOf("All") }
    var allItems by remember { mutableStateOf<List<SnapPlayLibraryEngine.SnapLibraryItem>>(emptyList()) }
    var focusedIndex by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf<String?>(null) }

    var showGpuStudioSheet by remember { mutableStateOf(false) }
    var showRecipeSheetFor by remember { mutableStateOf<SnapPlayLibraryEngine.SnapLibraryItem?>(null) }
    var showVaultSheetFor by remember { mutableStateOf<SnapPlayLibraryEngine.SnapLibraryItem?>(null) }
    var vaultSnapshots by remember { mutableStateOf<List<SnapPlayLibraryEngine.SaveSnapshotEntry>>(emptyList()) }
    var driverScores by remember { mutableStateOf<List<SnapGpuDriverManager.DriverComparisonScore>>(emptyList()) }
    var activeRecipe by remember {
        mutableStateOf(
            SnapGpuDriverManager.SnapRecipe(
                id = "default",
                title = "SnapPlay Default"
            )
        )
    }
    var installedDrivers by remember { mutableStateOf<List<SnapGpuDriverManager.InstalledGpuDriver>>(emptyList()) }

    val siliconAdvice = remember(gpuRendererName) {
        SnapGpuDriverManager.adviseForGpuRenderer(gpuRendererName)
    }
    val gpuCompatSpec = remember(gpuRendererName) {
        SnapGpuDriverManager.resolveGpuCompatProfile(gpuRendererName)
    }
    var driverFeedUrl by remember { mutableStateOf("") }
    var driverFeedEntries by remember { mutableStateOf<List<SnapGpuDriverManager.DriverFeedEntry>>(emptyList()) }
    var driverFeedBusy by remember { mutableStateOf(false) }
    var driverFeedStatus by remember { mutableStateOf<String?>(null) }
    var driverSearchQuery by remember { mutableStateOf("") }
    var driverFamilyFilter by remember { mutableStateOf<SnapGpuDriverManager.OpenSourceDriverFamily?>(null) }
    var driverRecommendedOnly by remember { mutableStateOf(false) }
    var showAdvancedFeedUrl by remember { mutableStateOf(false) }
    var autoScannedOnce by remember { mutableStateOf(false) }

    val visibleFeedEntries = remember(driverFeedEntries, driverSearchQuery, driverFamilyFilter, driverRecommendedOnly) {
        SnapGpuDriverManager.filterDiscoveredDrivers(
            entries = driverFeedEntries,
            query = driverSearchQuery,
            familyFilter = driverFamilyFilter,
            recommendedOnly = driverRecommendedOnly
        )
    }

    fun scanAllLiveDrivers(familyOnly: SnapGpuDriverManager.OpenSourceDriverFamily? = null) {
        if (driverFeedBusy) return
        driverFeedBusy = true
        driverFeedStatus = "Scanning built-in Turnip, Adreno & PanVK driver releases…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                SnapGpuDriverManager.discoverAllLiveDrivers(
                    gpuRendererName = gpuRendererName,
                    perRepoLimit = 6,
                    familyFilter = familyOnly
                )
            }
            driverFeedBusy = false
            driverFeedEntries = result.entries
            driverFeedStatus = if (result.entries.isNotEmpty()) {
                val recMsg = if (result.recommendedCount > 0) " (${result.recommendedCount} recommended for your GPU)" else ""
                val failMsg = if (result.failedRepos.isNotEmpty()) " • ${result.failedRepos.size} source(s) offline" else ""
                "Found ${result.entries.size} driver(s)$recMsg across ${result.scannedRepos} repos$failMsg."
            } else {
                "No online drivers reachable right now. Check connection or import a local .zip below."
            }
        }
    }

    val filtered = remember(allItems, selectedTag) {
        SnapPlayLibraryEngine.filterByTag(allItems, selectedTag)
    }

    fun rescan() {
        scope.launch {
            allItems = withContext(Dispatchers.IO) {
                SnapPlayLibraryEngine.scanOfflineLibrary(context.filesDir)
            }
            installedDrivers = withContext(Dispatchers.IO) {
                SnapGpuDriverManager.listInstalledDrivers(context.filesDir)
            }
            driverScores = withContext(Dispatchers.IO) {
                SnapGpuDriverManager.loadDriverComparisonScores(context.filesDir)
            }
            driverFeedUrl = withContext(Dispatchers.IO) {
                SnapGpuDriverManager.loadDriverFeedUrl(context.filesDir)
            }
            focusedIndex = 0
        }
    }

    val driverZipPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: return@withContext Result.failure<SnapGpuDriverManager.InstalledGpuDriver>(
                            IllegalStateException("Could not open selected driver .zip")
                        )
                    stream.use {
                        SnapGpuDriverManager.importDriverZip(
                            filesDir = context.filesDir,
                            zipStream = it,
                            fallbackId = uri.lastPathSegment?.substringAfterLast('/')?.removeSuffix(".zip") ?: "custom_gpu"
                        )
                    }
                }
                res.onSuccess { drv ->
                    installedDrivers = withContext(Dispatchers.IO) {
                        SnapGpuDriverManager.listInstalledDrivers(context.filesDir)
                    }
                    activeRecipe = activeRecipe.copy(
                        gpuDriverId = drv.id,
                        nativeBcn = drv.supportsNativeBcn
                    )
                    statusText = "Imported ${drv.name} (${drv.family.label}, native BCn=${drv.supportsNativeBcn})."
                }.onFailure { err ->
                    statusText = "Driver import rejected: ${err.message}"
                }
            }
        }
    }

    val recipeImportPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val txt = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: error("Could not read file")
                        SnapGpuDriverManager.SnapRecipe.fromJsonString(txt)
                    }
                }
                res.onSuccess { imported ->
                    activeRecipe = imported
                    statusText = "Imported recipe '${imported.title}' (${imported.translatorBackend.label}, ${imported.upscalerMode.label})."
                }.onFailure { err ->
                    statusText = "Invalid .snaprecipe.json: ${err.message}"
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        rescan()
        runCatching { focusRequester.requestFocus() }
    }

    LaunchedEffect(focusedIndex, filtered.size) {
        if (filtered.isNotEmpty()) {
            carouselState.animateScrollToItem(focusedIndex.coerceIn(0, filtered.lastIndex))
        }
    }

    BackHandler {
        when {
            showGpuStudioSheet -> showGpuStudioSheet = false
            showRecipeSheetFor != null -> showRecipeSheetFor = null
            else -> onExitToStudio()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF06090F), Color(0xFF0B1220), Color(0xFF06090F))
                )
            )
            .padding(16.dp)
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { ev ->
                if (ev.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (filtered.isNotEmpty()) focusedIndex = (focusedIndex + 1).coerceAtMost(filtered.lastIndex)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (filtered.isNotEmpty()) focusedIndex = (focusedIndex - 1).coerceAtLeast(0)
                        true
                    }
                    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER -> {
                        filtered.getOrNull(focusedIndex)?.let { onLaunchItem(it, activeRecipe) }
                        true
                    }
                    KeyEvent.KEYCODE_BUTTON_B -> {
                        onExitToStudio()
                        true
                    }
                    else -> false
                }
            }
            .testTag("snap_play_console_screen")
    ) {
        // Top Console Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onExitToStudio,
                    modifier = Modifier.testTag("snapplay_exit_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Studio", tint = Color(0xFFE2E8F0))
                }
                Icon(Icons.Default.SportsEsports, contentDescription = "SnapPlay", tint = Color(0xFF38BDF8), modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("SnapPlay Console", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC))
                    Text(
                        "Offline-First • ${gpuCompatSpec.badgeLabel} • ${activeRecipe.upscalerMode.label} • ${if (activeRecipe.fpsCap == 0) "Uncapped" else "${activeRecipe.fpsCap} FPS"}",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (gpuCompatSpec.profile == SnapGpuDriverManager.GpuCompatProfile.ADRENO) Color(0xFF38BDF8) else Color(0xFFFBBF24)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { showGpuStudioSheet = true },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("snapplay_gpu_studio_btn"),
                    border = BorderStroke(1.dp, Color(0xFF22C55E))
                ) {
                    Icon(Icons.Default.Memory, contentDescription = "GPU Bypass Studio", tint = Color(0xFF22C55E), modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("GPU / Drivers", color = Color(0xFF22C55E), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                IconButton(onClick = { rescan() }, modifier = Modifier.testTag("snapplay_rescan_btn")) {
                    Icon(Icons.Default.Refresh, contentDescription = "Rescan Library", tint = Color(0xFF38BDF8))
                }
            }
        }

        statusText?.let { msg ->
            Surface(
                color = Color(0xFF111827),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
            ) {
                Text(msg, color = Color(0xFFE2E8F0), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(10.dp))
            }
        }

        // Tag Filter Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            tags.forEach { tag ->
                FilterChip(
                    selected = selectedTag == tag,
                    onClick = { selectedTag = tag; focusedIndex = 0 },
                    label = { Text(tag, fontWeight = FontWeight.SemiBold) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("snapplay_tag_$tag"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFF38BDF8).copy(alpha = 0.25f),
                        selectedLabelColor = Color(0xFF38BDF8)
                    )
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Horizontal PS5 / Steam Deck-style Carousel
        if (filtered.isEmpty()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)),
                border = BorderStroke(1.dp, Color(0xFF1F2937)),
                modifier = Modifier.fillMaxWidth().weight(1f)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Default.SportsEsports, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("Your offline SnapLibrary is ready", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC))
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Add games to ~/SnapShared/Games, install Linux .desktop apps, or create Wine/QEMU entries. Installer junk (unins*.exe, vcredist*.exe) is filtered automatically.",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )
                }
            }
        } else {
            LazyRow(
                state = carouselState,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.fillMaxWidth().weight(1f)
            ) {
                itemsIndexed(filtered, key = { _, it -> it.id }) { idx, item ->
                    val isFocused = idx == focusedIndex
                    Card(
                        onClick = { focusedIndex = idx },
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(
                            width = if (isFocused) 2.5.dp else 1.dp,
                            color = if (isFocused) Color(0xFF38BDF8) else Color(0xFF1E293B)
                        ),
                        modifier = Modifier
                            .width(260.dp)
                            .height(220.dp)
                            .testTag("snapplay_card_${item.id}")
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(14.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Surface(
                                    color = Color(0xFF38BDF8).copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "${item.kind.tagLabel} • ${item.sourceHint}",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF38BDF8),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = item.title,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFF8FAFC),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Playtime: ${SnapPlayLibraryEngine.formatPlaytime(item.playtimeSeconds)}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onLaunchItem(item, activeRecipe) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E), contentColor = Color(0xFF04120A))
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Play", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Play", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = { showRecipeSheetFor = item },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = "Recipe", modifier = Modifier.size(16.dp))
                                }
                                OutlinedButton(
                                    onClick = {
                                        showVaultSheetFor = item
                                        scope.launch {
                                            vaultSnapshots = withContext(Dispatchers.IO) {
                                                SnapPlayLibraryEngine.listSaveSnapshots(context.filesDir, item.id)
                                            }
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("snapplay_vault_${item.id}")
                                ) {
                                    Icon(Icons.Default.Save, contentDescription = "Save Vault", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Open-Source GPU Driver Bypass Studio (Turnip / RADV / PanVK + FEX/Box64 + WinComponents)
    if (showGpuStudioSheet) {
        ModalBottomSheet(
            onDismissRequest = { showGpuStudioSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF0A0F16)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Open-Source GPU Driver Bypass Studio", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color(0xFFF8FAFC), modifier = Modifier.weight(1f))
                        IconButton(onClick = { showGpuStudioSheet = false }) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFFE2E8F0))
                        }
                    }
                    Text(
                        "${siliconAdvice.recommendedFamily.label}: ${siliconAdvice.reason}",
                        color = Color(0xFF38BDF8),
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        color = if (gpuCompatSpec.profile == SnapGpuDriverManager.GpuCompatProfile.ADRENO) Color(0xFF0C2A3E) else Color(0xFF3B2A0C),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            1.dp,
                            if (gpuCompatSpec.profile == SnapGpuDriverManager.GpuCompatProfile.ADRENO) Color(0xFF38BDF8) else Color(0xFFF59E0B)
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("gpu_compat_profile_badge")
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text(
                                gpuCompatSpec.badgeLabel,
                                color = if (gpuCompatSpec.profile == SnapGpuDriverManager.GpuCompatProfile.ADRENO) Color(0xFF7DD3FC) else Color(0xFFFDE68A),
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            Text(
                                gpuCompatSpec.summary,
                                color = Color(0xFFE2E8F0),
                                fontSize = 10.sp
                            )
                            Text(
                                "Flags: " + gpuCompatSpec.recommendedEnvFlags.entries.joinToString(" • ") { "${it.key}=${it.value}" },
                                color = Color(0xFF94A3B8),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp
                            )
                        }
                    }
                }
                item {
                    LaunchedEffect(showGpuStudioSheet) {
                        if (showGpuStudioSheet && !autoScannedOnce && driverFeedEntries.isEmpty() && !driverFeedBusy) {
                            autoScannedOnce = true
                            scanAllLiveDrivers()
                        }
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)), border = BorderStroke(1.dp, Color(0xFF1F2937))) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Auto-Find GPU & Vulkan Drivers", fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC), fontSize = 13.sp)
                            Text("One tap finds compatible Turnip (Adreno), PanVK (Mali), and Vulkan drivers automatically — no web searching needed.", color = Color(0xFF94A3B8), fontSize = 10.sp)
                            Button(
                                enabled = !driverFeedBusy,
                                onClick = { scanAllLiveDrivers() },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("gpu_auto_discover_btn"),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8), contentColor = Color(0xFF04121C))
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (driverFeedBusy) "Searching Driver Releases…" else "Find Drivers for My GPU",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = driverRecommendedOnly && driverFamilyFilter == null,
                                    onClick = {
                                        driverRecommendedOnly = true
                                        driverFamilyFilter = null
                                    },
                                    label = { Text("Recommended", fontSize = 11.sp) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("gpu_filter_recommended")
                                )
                                FilterChip(
                                    selected = !driverRecommendedOnly && driverFamilyFilter == null,
                                    onClick = {
                                        driverRecommendedOnly = false
                                        driverFamilyFilter = null
                                    },
                                    label = { Text("All GPUs", fontSize = 11.sp) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("gpu_filter_all")
                                )
                                FilterChip(
                                    selected = driverFamilyFilter == SnapGpuDriverManager.OpenSourceDriverFamily.MESA_TURNIP,
                                    onClick = {
                                        driverRecommendedOnly = false
                                        driverFamilyFilter = SnapGpuDriverManager.OpenSourceDriverFamily.MESA_TURNIP
                                    },
                                    label = { Text("Turnip (Adreno)", fontSize = 11.sp) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("gpu_filter_turnip")
                                )
                                FilterChip(
                                    selected = driverFamilyFilter == SnapGpuDriverManager.OpenSourceDriverFamily.MESA_PANVK,
                                    onClick = {
                                        driverRecommendedOnly = false
                                        driverFamilyFilter = SnapGpuDriverManager.OpenSourceDriverFamily.MESA_PANVK
                                    },
                                    label = { Text("PanVK (Mali)", fontSize = 11.sp) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("gpu_filter_panvk")
                                )
                            }
                            if (driverFeedEntries.isNotEmpty()) {
                                OutlinedTextField(
                                    value = driverSearchQuery,
                                    onValueChange = { driverSearchQuery = it },
                                    label = { Text("Filter by chip or version (e.g. 830, 750, v25, mali)", fontSize = 11.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().testTag("gpu_driver_search_input")
                                )
                            }
                            driverFeedStatus?.let { msg ->
                                Text(msg, color = Color(0xFF7DD3FC), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                            }
                            if (driverFeedEntries.isNotEmpty() && visibleFeedEntries.isEmpty()) {
                                Text("No drivers match that filter. Tap 'All GPUs' or clear search.", color = Color(0xFF94A3B8), fontSize = 11.sp)
                            }
                            visibleFeedEntries.take(15).forEach { entry ->
                                Surface(
                                    color = Color(0xFF0B1220),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (entry.isRecommendedForHost) Color(0xFF22C55E).copy(alpha = 0.7f) else Color(0xFF1F2937)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                                            Text(
                                                entry.name,
                                                color = Color(0xFFF8FAFC),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val sizeLabel = if (entry.sizeBytes > 0L) " • ${"%.1f".format(entry.sizeBytes / (1024f * 1024f))} MB" else ""
                                            Text(
                                                "${if (entry.isRecommendedForHost) "★ Recommended • " else ""}${entry.family.label} • ${entry.version}$sizeLabel",
                                                color = if (entry.isRecommendedForHost) Color(0xFF4ADE80) else Color(0xFF94A3B8),
                                                fontSize = 9.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                            Text(
                                                "${entry.repoSlug.ifBlank { entry.gpuSeries }} • ${if (entry.sha256.length == 64) "SHA-256 verified" else "ELF64 ARM64 checked"}",
                                                color = Color(0xFF64748B),
                                                fontSize = 9.sp,
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Button(
                                            enabled = !driverFeedBusy,
                                            onClick = {
                                                driverFeedBusy = true
                                                driverFeedStatus = "Downloading & verifying ${entry.name}…"
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) {
                                                        SnapGpuDriverManager.downloadAndInstallFeedEntry(
                                                            filesDir = context.filesDir,
                                                            entry = entry,
                                                            requireSha256 = false
                                                        )
                                                    }
                                                    driverFeedBusy = false
                                                    res.onSuccess { drv ->
                                                        installedDrivers = withContext(Dispatchers.IO) {
                                                            SnapGpuDriverManager.listInstalledDrivers(context.filesDir)
                                                        }
                                                        activeRecipe = activeRecipe.copy(gpuDriverId = drv.id, nativeBcn = drv.supportsNativeBcn)
                                                        val checkTag = if (entry.sha256.length == 64) "SHA-256 + ELF64 verified" else "ELF64 ARM64 verified"
                                                        driverFeedStatus = "Installed & activated ${drv.name} ($checkTag)."
                                                    }.onFailure { err ->
                                                        driverFeedStatus = "Install blocked: ${err.message}"
                                                    }
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (entry.isRecommendedForHost) Color(0xFF22C55E) else Color(0xFF1E293B),
                                                contentColor = if (entry.isRecommendedForHost) Color(0xFF04120A) else Color(0xFFE2E8F0)
                                            ),
                                            contentPadding = PaddingValues(horizontal = 10.dp)
                                        ) { Text("Install", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = { showAdvancedFeedUrl = !showAdvancedFeedUrl },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("gpu_advanced_feed_toggle")
                            ) {
                                Text(if (showAdvancedFeedUrl) "Hide Custom Feed URL" else "Advanced: Add Custom Feed URL", fontSize = 11.sp)
                            }
                            if (showAdvancedFeedUrl) {
                                OutlinedTextField(
                                    value = driverFeedUrl,
                                    onValueChange = { driverFeedUrl = it },
                                    label = { Text("Custom HTTPS JSON Feed URL (optional)", fontSize = 11.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().testTag("gpu_driver_feed_url_input")
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    OutlinedButton(
                                        enabled = !driverFeedBusy,
                                        onClick = {
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) {
                                                    SnapGpuDriverManager.saveDriverFeedUrl(context.filesDir, driverFeedUrl)
                                                }
                                                driverFeedStatus = res.fold(
                                                    onSuccess = { if (it.isEmpty()) "Cleared custom feed URL." else "Saved custom feed URL." },
                                                    onFailure = { "Invalid URL: ${it.message}" }
                                                )
                                            }
                                        },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("gpu_driver_feed_save_btn")
                                    ) { Text("Save URL", fontSize = 11.sp) }
                                    Button(
                                        enabled = !driverFeedBusy && driverFeedUrl.isNotBlank(),
                                        onClick = {
                                            driverFeedBusy = true
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) {
                                                    SnapGpuDriverManager.fetchDriverFeed(driverFeedUrl)
                                                }
                                                driverFeedBusy = false
                                                res.onSuccess { list ->
                                                    driverFeedEntries = list
                                                    driverFeedStatus = "Loaded ${list.size} driver release(s) from custom feed."
                                                }.onFailure { err ->
                                                    driverFeedStatus = "Custom feed error (${err.message})."
                                                }
                                            }
                                        },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("gpu_driver_feed_fetch_btn")
                                    ) { Text("Load Custom", fontSize = 11.sp) }
                                }
                            }
                        }
                    }
                }
                item {
                    Button(
                        onClick = { driverZipPicker.launch(arrayOf("application/zip", "*/*")) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("gpu_import_zip_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E), contentColor = Color(0xFF04120A))
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import Custom Vulkan Driver .zip (Turnip / RADV / PanVK)", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)), border = BorderStroke(1.dp, Color(0xFF1F2937))) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text("Installed Custom Drivers (${installedDrivers.size})", fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC), fontSize = 13.sp)
                            if (installedDrivers.isEmpty()) {
                                Text("No custom driver .zip imported yet. Using auto-advisor defaults.", color = Color(0xFF94A3B8), fontSize = 11.sp)
                            } else {
                                installedDrivers.forEach { d ->
                                    FilterChip(
                                        selected = activeRecipe.gpuDriverId == d.id,
                                        onClick = {
                                            activeRecipe = activeRecipe.copy(gpuDriverId = d.id, nativeBcn = d.supportsNativeBcn)
                                        },
                                        label = { Text("${d.name} (${d.family.label} • ${d.version})") },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Native BCn (Disable slow software BCn)", color = Color(0xFFE2E8F0), fontSize = 12.sp)
                                Switch(
                                    checked = activeRecipe.nativeBcn,
                                    onCheckedChange = { activeRecipe = activeRecipe.copy(nativeBcn = it) }
                                )
                            }
                        }
                    }
                }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)), border = BorderStroke(1.dp, Color(0xFF1F2937))) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text("Translator Backend", fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC), fontSize = 13.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapGpuDriverManager.TranslatorBackend.entries.forEach { b ->
                                    FilterChip(
                                        selected = activeRecipe.translatorBackend == b,
                                        onClick = { activeRecipe = activeRecipe.copy(translatorBackend = b) },
                                        label = { Text(b.label, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("translator_backend_${b.name}")
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text("FEXCore / Box64 Translator Preset", fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC), fontSize = 13.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapGpuDriverManager.TranslatorPreset.entries.forEach { p ->
                                    FilterChip(
                                        selected = activeRecipe.translatorPreset == p,
                                        onClick = { activeRecipe = activeRecipe.copy(translatorPreset = p) },
                                        label = { Text(p.label, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text("Display Upscaler Shader", fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC), fontSize = 13.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapInputAndDisplayShaderEngine.UpscalerMode.entries.forEach { m ->
                                    FilterChip(
                                        selected = activeRecipe.upscalerMode == m,
                                        onClick = { activeRecipe = activeRecipe.copy(upscalerMode = m) },
                                        label = { Text(m.label, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text("FPS Cap", fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC), fontSize = 13.sp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapInputAndDisplayShaderEngine.FPS_CAP_PRESETS.forEach { (fps, lbl) ->
                                    FilterChip(
                                        selected = activeRecipe.fpsCap == fps,
                                        onClick = { activeRecipe = activeRecipe.copy(fpsCap = fps) },
                                        label = { Text(lbl, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)), border = BorderStroke(1.dp, Color(0xFF1F2937))) {
                        val wc = activeRecipe.winComponents
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text("WinComponents Toggle Matrix", fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC), fontSize = 13.sp)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("cnc-ddraw (Classic 2D games)", color = Color(0xFFE2E8F0), fontSize = 12.sp)
                                Switch(checked = wc.cncDdraw, onCheckedChange = { activeRecipe = activeRecipe.copy(winComponents = wc.copy(cncDdraw = it)) })
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Native XAudio (32/64-bit)", color = Color(0xFFE2E8F0), fontSize = 12.sp)
                                Switch(checked = wc.xaudioNative, onCheckedChange = { activeRecipe = activeRecipe.copy(winComponents = wc.copy(xaudioNative = it)) })
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("OpenGL via Zink", color = Color(0xFFE2E8F0), fontSize = 12.sp)
                                Switch(checked = wc.openglZink, onCheckedChange = { activeRecipe = activeRecipe.copy(winComponents = wc.copy(openglZink = it)) })
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Gyro Aiming", color = Color(0xFFE2E8F0), fontSize = 12.sp)
                                Switch(checked = activeRecipe.gyroEnabled, onCheckedChange = { activeRecipe = activeRecipe.copy(gyroEnabled = it) })
                            }
                        }
                    }
                }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)), border = BorderStroke(1.dp, Color(0xFF1F2937))) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Stock vs Open-Source Driver FPS Comparison", fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC), fontSize = 13.sp)
                            if (driverScores.isEmpty()) {
                                Text("No driver benchmark comparisons recorded yet.", color = Color(0xFF94A3B8), fontSize = 11.sp)
                            } else {
                                driverScores.take(8).forEach { s ->
                                    Text(
                                        "${if (s.isOpenSource) "[OSS]" else "[Stock]"} ${s.driverLabel}: ${"%.1f".format(s.avgFps)} FPS",
                                        color = if (s.isOpenSource) Color(0xFF22C55E) else Color(0xFFCBD5E1),
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        val isOss = activeRecipe.gpuDriverId != "stock"
                                        val lbl = if (isOss) activeRecipe.gpuDriverId else "Stock Vulkan"
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                // Record latest frame timing marker (0.0 FPS until measured in live run)
                                                SnapGpuDriverManager.saveDriverComparisonScore(
                                                    context.filesDir,
                                                    SnapGpuDriverManager.DriverComparisonScore(
                                                        driverLabel = lbl,
                                                        isOpenSource = isOss,
                                                        avgFps = 0f,
                                                        recordedAtMs = System.currentTimeMillis()
                                                    )
                                                )
                                                driverScores = SnapGpuDriverManager.loadDriverComparisonScores(context.filesDir)
                                            }
                                            statusText = "Saved driver comparison slot for '$lbl'."
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("gpu_record_score_slot_btn")
                                ) { Text("Log Active Driver", fontSize = 11.sp) }
                            }
                        }
                    }
                }
            }
        }
    }

    // Per-Game .snaprecipe.json Export / Share Modal
    showRecipeSheetFor?.let { item ->
        val recipeJson = remember(item, activeRecipe) {
            activeRecipe.copy(id = item.id, title = item.title).toJsonString()
        }
        ModalBottomSheet(
            onDismissRequest = { showRecipeSheetFor = null },
            containerColor = Color(0xFF0A0F16)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${item.title} — .snaprecipe.json", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color(0xFFF8FAFC))
                Surface(
                    color = Color(0xFF06090D),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, Color(0xFF1F2937)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        recipeJson,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = Color(0xFF22C55E),
                        modifier = Modifier.padding(10.dp)
                    )
                }
                Button(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("${item.title}.snaprecipe.json", recipeJson))
                        statusText = "Copied ${item.title}.snaprecipe.json to clipboard."
                        showRecipeSheetFor = null
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy .snaprecipe.json", fontWeight = FontWeight.Bold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { recipeImportPicker.launch(arrayOf("application/json", "*/*")) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("recipe_import_file_btn")
                    ) { Text("Import File", fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            runCatching { SnapGpuDriverManager.SnapRecipe.fromJsonString(text) }
                                .onSuccess { imported ->
                                    activeRecipe = imported
                                    statusText = "Imported recipe '${imported.title}' from clipboard."
                                    showRecipeSheetFor = null
                                }.onFailure { err ->
                                    statusText = "Clipboard recipe invalid: ${err.message}"
                                }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("recipe_import_clip_btn")
                    ) { Text("Paste JSON", fontSize = 12.sp) }
                }
            }
        }
    }

    // Per-Game Versioned Save-Game Vault Modal
    showVaultSheetFor?.let { item ->
        ModalBottomSheet(
            onDismissRequest = { showVaultSheetFor = null },
            containerColor = Color(0xFF0A0F16)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${item.title} — Save Vault", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color(0xFFF8FAFC))
                Button(
                    onClick = {
                        scope.launch {
                            val srcDir = java.io.File(item.targetPath).let { if (it.isDirectory) it else it.parentFile }
                            if (srcDir != null && srcDir.isDirectory) {
                                withContext(Dispatchers.IO) {
                                    SnapPlayLibraryEngine.snapshotGameSaves(context.filesDir, item.id, srcDir)
                                    vaultSnapshots = SnapPlayLibraryEngine.listSaveSnapshots(context.filesDir, item.id)
                                }
                                statusText = "Created versioned save snapshot for ${item.title}."
                            } else {
                                statusText = "No local save directory accessible for ${item.title}."
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("vault_snapshot_now_btn"),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E), contentColor = Color(0xFF04120A))
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Snapshot Saves Now", fontWeight = FontWeight.Bold)
                }
                if (vaultSnapshots.isEmpty()) {
                    Text("No save snapshots yet.", color = Color(0xFF94A3B8), fontSize = 12.sp)
                } else {
                    vaultSnapshots.forEach { snap ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(snap.id, color = Color(0xFFE2E8F0), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                Text("${snap.sizeBytes} bytes", color = Color(0xFF94A3B8), fontSize = 10.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val dstDir = java.io.File(item.targetPath).let { if (it.isDirectory) it else it.parentFile }
                                        val ok = dstDir != null && withContext(Dispatchers.IO) {
                                            SnapPlayLibraryEngine.restoreSaveSnapshot(snap, dstDir)
                                        }
                                        statusText = if (ok) "Restored ${snap.id}." else "Restore failed."
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Restore", fontSize = 11.sp) }
                        }
                    }
                }
            }
        }
    }
}
