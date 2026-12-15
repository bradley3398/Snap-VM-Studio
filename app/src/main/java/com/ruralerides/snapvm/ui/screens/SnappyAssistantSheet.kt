package com.ruralerides.snapvm.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.ContextCompat
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.ProcTelemetryReader
import com.ruralerides.snapvm.engine.SnappyActionExecutor
import com.ruralerides.snapvm.engine.SnappyAiOrchestrator
import com.ruralerides.snapvm.engine.SnappyAutoDownloader
import com.ruralerides.snapvm.engine.SnappyCloudClient
import com.ruralerides.snapvm.engine.SnappyContextPacker
import com.ruralerides.snapvm.engine.SnappyVmFeaturePack
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class SnappyChatEntry(
    val id: Long = System.nanoTime(),
    val isUser: Boolean,
    val text: String,
    val response: SnappyAiOrchestrator.SnappyResponse? = null,
    val includedVision: Boolean = false
)

private data class OfflineGuideArticle(
    val title: String,
    val tags: String,
    val body: String
)

private val OFFLINE_CHEAT_SHEET = listOf(
    OfflineGuideArticle(
        title = "QEMU / AVF / UTM Virtual Machines",
        tags = "qemu avf kvm tcg vnc qmp balloon virtio vga acpi socket crash",
        body = "Android 14+ pKVM/AVF delivers native speeds for ARM64 Linux guests when protected VMs are allowed; QEMU TCG handles x86_64/ARM64 Windows & legacy systems cleanly with Safe VGA (ramfb / VGA) fallback and QMP balloon RAM reclaim."
    ),
    OfflineGuideArticle(
        title = "Box64 & Android 39-Bit Memory Guard",
        tags = "box64 mmap32 exit 137 crash firefox electron",
        body = "Android ARM64 kernels expose a 39-bit virtual address space. 64-bit browsers and Electron apps can fail with Exit Code 137 when reserving high addresses. Enable BOX64_MMAP32=1 + STRONGMEM=1 or install 32-bit Firefox 115 ESR."
    ),
    OfflineGuideArticle(
        title = "DirectX (DXVK / VKD3D) vs WineD3D OpenGL",
        tags = "vulkan turnip adreno mali dxvk sarek d7vk opengl black screen",
        body = "Turnip + DXVK 2.x delivers the highest 3D performance on Adreno 7xx/8xx GPUs with Vulkan 1.3. Older Vulkan 1.1 GPUs step down to DXVK-Sarek, and desktop apps/browsers stay most reliable on WineD3D OpenGL."
    ),
    OfflineGuideArticle(
        title = "Windows Era Visual Themes (Win95 to Win11)",
        tags = "win95 xp luna vista aero win7 win8 metro win10 win11 mica theme",
        body = "Switch between authentic Win95 Classic, XP Luna, Vista/7 Aero Glass, Windows 8.1 Metro, Windows 10, and Windows 11 Mica chrome in Settings. Wine registry colors sync automatically once system.reg is healthy."
    ),
    OfflineGuideArticle(
        title = "Shared E: Drive & File Transfers",
        tags = "drive e downloads files zip dll installer bridge",
        body = "Android Downloads maps cleanly to drive E: inside every container. Opening a .exe, .msi, .zip, or .dll from Android Files stages it safely without ever passing raw .zip archives to Wine."
    ),
    OfflineGuideArticle(
        title = "DeX, HDMI External Monitors & Controllers",
        tags = "dex hdmi monitor usb bluetooth controller xinput gamepad",
        body = "SnapVM auto-switches between Trackpad mode for desktop apps and Direct Touch / Gamepad mode for fullscreen games. Snappy can generate custom Touch or XInput profiles on demand."
    )
)

private val SNAPPY_WINE_STARTER_CHIPS = listOf(
    "Diagnose Last Crash",
    "Look at My Screen",
    "Auto-Download Missing Files",
    "Repair Drive Symlinks",
    "Clear Shader Cache",
    "Profile My App (30s)",
    "Will This App Run?",
    "Stretch Battery",
    "Free Up Space",
    "Fix Audio / Bluetooth",
    "Offline Cheat-Sheet",
    "Run 16-Point Checkup"
)

private val SNAPPY_VM_STARTER_CHIPS = listOf(
    "Diagnose VM Boot / Crash",
    "Look at My Screen",
    "Optimize VM Hardware",
    "Safe VGA Fallback",
    "Free Guest RAM (Balloon)",
    "Clean Stale Sockets",
    "Fix Fast Disk I/O",
    "Enable Hyper-V Clocks",
    "Export Sanitized Bug Report",
    "Offline Cheat-Sheet"
)

@Composable
fun SnappyAssistantModalDialog(
    selectedVm: VirtualMachineEntity?,
    activeGpuTier: WineEngineFutureGuard.VerifiedGpuTier?,
    recentLogLines: List<String>,
    lastExitCode: Int?,
    liveFps: Float = 0f,
    captureViewerBitmap: (() -> Bitmap?)? = null,
    onUpdateVmEntity: (suspend (VirtualMachineEntity) -> Unit)? = null,
    onVmActionCallback: (suspend (SnappyAiOrchestrator.SnappyActionId, VirtualMachineEntity?) -> Pair<Boolean, String>)? = null,
    onDismiss: () -> Unit,
    onConfigUpdated: () -> Unit = {}
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF0A1922),
            border = BorderStroke(1.dp, Color(0xFF1F6E78)),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 680.dp)
                .testTag("snappy_modal_dialog")
        ) {
            SnappyAssistantPanel(
                selectedVm = selectedVm,
                activeGpuTier = activeGpuTier,
                recentLogLines = recentLogLines,
                lastExitCode = lastExitCode,
                liveFps = liveFps,
                captureViewerBitmap = captureViewerBitmap,
                onUpdateVmEntity = onUpdateVmEntity,
                onVmActionCallback = onVmActionCallback,
                onClose = onDismiss,
                onConfigUpdated = onConfigUpdated
            )
        }
    }
}

@Composable
fun SnappyAssistantPanel(
    selectedVm: VirtualMachineEntity?,
    activeGpuTier: WineEngineFutureGuard.VerifiedGpuTier?,
    recentLogLines: List<String>,
    lastExitCode: Int?,
    liveFps: Float = 0f,
    captureViewerBitmap: (() -> Bitmap?)? = null,
    onUpdateVmEntity: (suspend (VirtualMachineEntity) -> Unit)? = null,
    onVmActionCallback: (suspend (SnappyAiOrchestrator.SnappyActionId, VirtualMachineEntity?) -> Pair<Boolean, String>)? = null,
    onClose: (() -> Unit)? = null,
    onConfigUpdated: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by SnappyContextPacker.settings.collectAsState()
    val apiStatus by SnappyCloudClient.apiOnlineStatus.collectAsState()
    remember { SnappyContextPacker.loadSettings(context) }

    LaunchedEffect(settings.autoCheckApiOnOpen, settings.onlineModeEnabled) {
        if (settings.onlineModeEnabled && settings.autoCheckApiOnOpen && apiStatus is SnappyCloudClient.ApiOnlineStatus.Idle) {
            SnappyCloudClient.checkApiOnlineStatus(
                userOverrideKey = settings.userApiKeyOverride,
                preferredModel = settings.preferredModel
            )
        }
    }

    val isVmMode = remember(selectedVm) {
        selectedVm != null && !WineContainerConfigStore.isWineEnvironment(selectedVm)
    }
    val containerId = selectedVm?.id ?: 1
    val activeLogLines = remember(recentLogLines, containerId) {
        SnappyContextPacker.filterActiveLogLines(context, containerId, recentLogLines)
    }

    var activeTab by remember { mutableStateOf("chat") } // "chat" or "guide"
    var guideFilter by remember { mutableStateOf("") }
    var inputText by remember { mutableStateOf("") }
    var isThinking by remember { mutableStateOf(false) }
    var showModelQuickPicker by remember { mutableStateOf(false) }
    var activeDownload by remember { mutableStateOf<SnappyAutoDownloader.DownloadProgress?>(null) }
    var executionBanner by remember { mutableStateOf<String?>(null) }
    var privacyPreviewJson by remember { mutableStateOf<String?>(null) }
    var dryRunPreviewText by remember { mutableStateOf<String?>(null) }

    val messages = remember {
        mutableStateListOf(
            SnappyChatEntry(
                isUser = false,
                text = "Hi, I'm Snappy — your hybrid SnapVM co-pilot (${if (isVmMode) "QEMU/AVF VM Mode" else "Wine & VM Mode"}). Tap any quick chip below, share your screen, speak via mic, or paste an error code."
            )
        )
    }

    // Two-Way Voice: TextToSpeech engine
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(context) {
        var tts: TextToSpeech? = null
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                runCatching { tts?.language = Locale.getDefault() }
            }
        }
        ttsEngine = tts
        onDispose {
            runCatching { tts?.stop(); tts?.shutdown() }
        }
    }

    fun sendPrompt(prompt: String, attachVision: Boolean = false) {
        val clean = prompt.trim()
        if (clean.isEmpty() || isThinking) return
        if (clean.equals("Offline Cheat-Sheet", ignoreCase = true)) {
            activeTab = "guide"
            return
        }
        val historySnapshot = messages
            .drop(1)
            .takeLast(6)
            .map { it.isUser to it.text }
        messages.add(SnappyChatEntry(isUser = true, text = clean, includedVision = attachVision))
        inputText = ""
        isThinking = true
        scope.launch {
            val containerId = selectedVm?.id ?: 1
            val containerName = selectedVm?.name ?: "Default Container"
            val prefixDir = File(context.filesDir, "wine_prefix_vm_$containerId").apply { mkdirs() }
            val cfg = selectedVm?.let { WineContainerConfigStore.loadOrCreate(context, it) }
                ?: WineContainerConfigStore.loadConfig(context.filesDir, containerId)
            val specs = withContext(Dispatchers.IO) {
                runCatching { ProcTelemetryReader(context).readHostSpecs() }.getOrNull()
            }
            val telemetry = SnappyContextPacker.collectLiveTelemetry(
                context = context,
                containerId = containerId,
                containerName = containerName,
                prefixDir = prefixDir,
                config = cfg,
                gpuTier = activeGpuTier,
                recentLogs = activeLogLines,
                lastExitCode = lastExitCode,
                liveFps = liveFps,
                vmEntity = selectedVm,
                hostSpecs = specs
            )
            val jpegBytes = if (attachVision && settings.visionEnabled) {
                captureViewerBitmap?.invoke()?.let { bmp ->
                    SnappyContextPacker.compressVisionBitmap(bmp)
                }
            } else null

            val response = SnappyAiOrchestrator.askSnappy(
                userMessage = clean,
                telemetry = telemetry,
                settings = settings,
                visionJpegBytes = jpegBytes,
                conversationHistory = historySnapshot
            )
            messages.add(SnappyChatEntry(isUser = false, text = response.reply, response = response))
            if (settings.twoWayVoiceEnabled && response.spokenSummary.isNotBlank()) {
                runCatching {
                    ttsEngine?.speak(response.spokenSummary, TextToSpeech.QUEUE_FLUSH, null, "snappy_${System.currentTimeMillis()}")
                }
            }
            isThinking = false
        }
    }

    // Two-Way Voice: SpeechRecognizer via system activity + runtime RECORD_AUDIO check
    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            sendPrompt(spoken, attachVision = false)
        }
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask Snappy anything about SnapVM...")
            }
            runCatching { speechLauncher.launch(intent) }
        } else {
            executionBanner = "Microphone permission is needed for Snappy voice input."
        }
    }

    val tealBg = Color(0xFF0A1922)
    val tealSurface = Color(0xFF102733)
    val tealAccent = Color(0xFF2DD4BF)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(tealBg, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header row with Snappy Avatar, Status Badge, Voice Toggle, Privacy Viewer
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(tealAccent.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = "Snappy Avatar", tint = tealAccent, modifier = Modifier.size(20.dp))
                }
                Column {
                    Text(
                        text = if (isVmMode) "Snappy VM Co-Pilot" else "Snappy Hybrid Co-Pilot",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    val statusTint = when (apiStatus) {
                        is SnappyCloudClient.ApiOnlineStatus.Online -> tealAccent
                        is SnappyCloudClient.ApiOnlineStatus.Checking -> Color(0xFF7DD3FC)
                        is SnappyCloudClient.ApiOnlineStatus.AuthError, is SnappyCloudClient.ApiOnlineStatus.Offline -> Color(0xFFFCA5A5)
                        else -> Color(0xFFFBBF24)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .clickable {
                                scope.launch {
                                    SnappyCloudClient.checkApiOnlineStatus(
                                        userOverrideKey = settings.userApiKeyOverride,
                                        preferredModel = settings.preferredModel
                                    )
                                }
                            }
                            .testTag("snappy_sheet_api_status_badge")
                    ) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(statusTint))
                        Text(
                            text = apiStatus.badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = statusTint
                        )
                        Icon(Icons.Default.Refresh, contentDescription = "Check API status", tint = statusTint, modifier = Modifier.size(12.dp))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        SnappyContextPacker.updateSettings(context) { it.copy(twoWayVoiceEnabled = !it.twoWayVoiceEnabled) }
                    },
                    modifier = Modifier.testTag("snappy_voice_tts_toggle")
                ) {
                    Icon(
                        imageVector = if (settings.twoWayVoiceEnabled) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                        contentDescription = "Toggle spoken replies",
                        tint = if (settings.twoWayVoiceEnabled) tealAccent else Color(0xFF94A3B8)
                    )
                }
                IconButton(
                    onClick = {
                        scope.launch {
                            val cid = selectedVm?.id ?: 1
                            val prefixDir = File(context.filesDir, "wine_prefix_vm_$cid").apply { mkdirs() }
                            val cfg = selectedVm?.let { WineContainerConfigStore.loadOrCreate(context, it) }
                            val specs = withContext(Dispatchers.IO) { runCatching { ProcTelemetryReader(context).readHostSpecs() }.getOrNull() }
                            val telemetry = SnappyContextPacker.collectLiveTelemetry(
                                context, cid, selectedVm?.name ?: "Default", prefixDir, cfg, activeGpuTier, activeLogLines,
                                lastExitCode = lastExitCode, liveFps = liveFps, vmEntity = selectedVm, hostSpecs = specs
                            )
                            privacyPreviewJson = SnappyContextPacker.buildSanitizedContextJson(telemetry).toString(2)
                        }
                    },
                    modifier = Modifier.testTag("snappy_privacy_inspect_btn")
                ) {
                    Icon(Icons.Default.PrivacyTip, contentDescription = "Inspect What Snappy Sees", tint = Color(0xFF94A3B8))
                }
                if (onClose != null) {
                    IconButton(onClick = onClose, modifier = Modifier.testTag("snappy_close_btn")) {
                        Icon(Icons.Default.Close, contentDescription = "Close Snappy", tint = Color(0xFFCBD5E1))
                    }
                }
            }
        }

        // Chat / Offline Cheat-Sheet / Model Selector Switcher
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = activeTab == "chat",
                onClick = { activeTab = "chat" },
                label = { Text("Co-Pilot Chat") },
                modifier = Modifier.heightIn(min = 48.dp).testTag("snappy_tab_chat")
            )
            FilterChip(
                selected = activeTab == "guide",
                onClick = { activeTab = "guide" },
                leadingIcon = { Icon(Icons.Default.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("Cheat-Sheet") },
                modifier = Modifier.heightIn(min = 48.dp).testTag("snappy_tab_cheatsheet")
            )
            val activeModelShort = SnappyCloudClient.SELECTABLE_MODEL_PROFILES
                .firstOrNull { it.id.equals(settings.preferredModel, true) }?.shortLabel ?: "Auto Smart"
            FilterChip(
                selected = showModelQuickPicker,
                onClick = { showModelQuickPicker = !showModelQuickPicker },
                leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("$activeModelShort • ${settings.reasoningDepth.label}") },
                modifier = Modifier.heightIn(min = 48.dp).testTag("snappy_quick_model_toggle")
            )
        }

        AnimatedVisibility(visible = showModelQuickPicker) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = tealSurface,
                border = BorderStroke(1.dp, tealAccent.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                @OptIn(ExperimentalLayoutApi::class)
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Gemini 3.1 Flash-Lite • Spark Free Tier", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tealAccent)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SnappyCloudClient.SELECTABLE_MODEL_PROFILES.forEach { profile ->
                            FilterChip(
                                selected = settings.preferredModel.equals(profile.id, true),
                                onClick = { SnappyContextPacker.updateSettings(context) { it.copy(preferredModel = profile.id) } },
                                label = { Text(profile.shortLabel, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("snappy_sheet_model_${profile.id}")
                            )
                        }
                    }
                    Text("Reasoning Depth", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tealAccent)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SnappyCloudClient.ReasoningDepth.entries.forEach { depth ->
                            FilterChip(
                                selected = settings.reasoningDepth == depth,
                                onClick = { SnappyContextPacker.updateSettings(context) { it.copy(reasoningDepth = depth) } },
                                label = { Text(depth.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("snappy_sheet_depth_${depth.id}")
                            )
                        }
                    }
                }
            }
        }

        if (activeTab == "guide") {
            OutlinedTextField(
                value = guideFilter,
                onValueChange = { guideFilter = it },
                placeholder = { Text("Search Box64, DXVK, XP–11 themes, E: drive, DeX...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("snappy_guide_search")
            )
            val filtered = remember(guideFilter) {
                val q = guideFilter.trim().lowercase(Locale.ROOT)
                if (q.isEmpty()) OFFLINE_CHEAT_SHEET else OFFLINE_CHEAT_SHEET.filter {
                    it.title.lowercase(Locale.ROOT).contains(q) || it.tags.contains(q) || it.body.lowercase(Locale.ROOT).contains(q)
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                filtered.forEach { art ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = tealSurface,
                        border = BorderStroke(1.dp, tealAccent.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(art.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = tealAccent)
                            Text(art.body, style = MaterialTheme.typography.bodySmall, color = Color(0xFFE2E8F0))
                        }
                    }
                }
            }
        } else {

            // Quick-Help Starter Chips
            val starterChips = if (isVmMode) SNAPPY_VM_STARTER_CHIPS else SNAPPY_WINE_STARTER_CHIPS
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                starterChips.forEach { chip ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = tealSurface,
                        border = BorderStroke(1.dp, tealAccent.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .clickable { sendPrompt(chip, attachVision = chip == "Look at My Screen") }
                    ) {
                        Text(
                            text = chip,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFE2E8F0),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            // Live Auto-Download Progress Bar
            activeDownload?.let { dl ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF123442),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${dl.displayName}: ${dl.statusText}", style = MaterialTheme.typography.labelSmall, color = tealAccent)
                        LinearProgressIndicator(progress = { dl.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            executionBanner?.let { banner ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF133A32),
                    border = BorderStroke(1.dp, tealAccent.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(banner, style = MaterialTheme.typography.bodySmall, color = Color.White, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            scope.launch {
                                val cid = selectedVm?.id ?: 1
                                val prefixDir = File(context.filesDir, "wine_prefix_vm_$cid")
                                val (_, msg) = SnappyActionExecutor.rollbackLastPlaybook(context.filesDir, cid, prefixDir)
                                executionBanner = msg
                                onConfigUpdated()
                            }
                        }) {
                            Icon(Icons.Default.Undo, contentDescription = "Undo playbook", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Undo")
                        }
                    }
                }
            }

            // Chat History Stream
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(messages, key = { it.id }) { entry ->
                    SnappyMessageBubble(
                        entry = entry,
                        onPreviewDryRun = { steps -> dryRunPreviewText = SnappyActionExecutor.previewPlaybook(steps) },
                        onSelectFollowUp = { followUp -> sendPrompt(followUp) },
                        onExecutePlaybook = { resp ->
                            scope.launch {
                                val cid = selectedVm?.id ?: 1
                                val prefixDir = File(context.filesDir, "wine_prefix_vm_$cid").apply { mkdirs() }
                                val cfg = selectedVm?.let { WineContainerConfigStore.loadOrCreate(context, it) }
                                    ?: WineContainerConfigStore.loadConfig(context.filesDir, cid)
                                val specs = withContext(Dispatchers.IO) { runCatching { ProcTelemetryReader(context).readHostSpecs() }.getOrNull() }
                                val execCtx = SnappyActionExecutor.ExecutionContext(
                                    context = context,
                                    filesDir = context.filesDir,
                                    containerId = cid,
                                    containerName = selectedVm?.name ?: "Container #$cid",
                                    prefixDir = prefixDir,
                                    config = cfg,
                                    activeGpuTier = activeGpuTier ?: WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL,
                                    requiredPackageIds = resp.requiredFiles,
                                    touchLayoutProfile = resp.touchLayoutProfile,
                                    gamepadMappingProfile = resp.gamepadMappingProfile,
                                    vmEntity = selectedVm,
                                    hostSpecs = specs,
                                    recentLogLines = recentLogLines,
                                    onUpdateVmEntity = onUpdateVmEntity,
                                    onVmActionCallback = onVmActionCallback
                                )
                                val res = SnappyActionExecutor.executePlaybook(
                                    execCtx = execCtx,
                                    steps = resp.playbookSteps,
                                    onDownloadProgress = { prog -> activeDownload = prog }
                                )
                                activeDownload = null
                                executionBanner = res.summary
                                onConfigUpdated()
                            }
                        },
                        onDownloadBundle = { pkgs ->
                            scope.launch {
                                val cid = selectedVm?.id ?: 1
                                val prefixDir = File(context.filesDir, "wine_prefix_vm_$cid").apply { mkdirs() }
                                val rep = SnappyAutoDownloader.downloadAndInstallBundle(
                                    context = context,
                                    filesDir = context.filesDir,
                                    containerId = cid,
                                    prefixDir = prefixDir,
                                    packageIds = pkgs,
                                    onProgress = { prog -> activeDownload = prog }
                                )
                                activeDownload = null
                                executionBanner = rep.summary
                                onConfigUpdated()
                            }
                        }
                    )
                }
            }

            if (isThinking) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = tealAccent)
                    Text("Snappy is analyzing live telemetry...", style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
                }
            }

            // Input Row: Camera/Vision + Mic + Text + Send
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = { sendPrompt("Look at my screen and diagnose any display or popup issue.", attachVision = true) },
                    modifier = Modifier.size(48.dp).testTag("snappy_vision_btn")
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = "Show Snappy My Screen", tint = tealAccent)
                }
                IconButton(
                    onClick = {
                        val hasAudio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (hasAudio) {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask Snappy...")
                            }
                            runCatching { speechLauncher.launch(intent) }
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier.size(48.dp).testTag("snappy_mic_btn")
                ) {
                    Icon(Icons.Default.Mic, contentDescription = "Voice Input", tint = Color(0xFFE2E8F0))
                }
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Ask Snappy...", style = MaterialTheme.typography.bodySmall) },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("snappy_chat_input")
                )
                IconButton(
                    onClick = { sendPrompt(inputText) },
                    modifier = Modifier.size(48.dp).testTag("snappy_send_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send to Snappy", tint = tealAccent)
                }
            }
        }
    }

    // Privacy Viewer Modal ("Inspect What Snappy Sees")
    privacyPreviewJson?.let { json ->
        AlertDialog(
            onDismissRequest = { privacyPreviewJson = null },
            title = { Text("Inspect What Snappy Sees (Sanitized)") },
            text = {
                Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        text = "Personal paths, usernames, emails, and API keys are stripped before any cloud request:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(text = json, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = {
                TextButton(onClick = { privacyPreviewJson = null }) { Text("Close") }
            }
        )
    }

    // Dry-Run Preview Modal
    dryRunPreviewText?.let { preview ->
        AlertDialog(
            onDismissRequest = { dryRunPreviewText = null },
            title = { Text("Playbook Dry-Run Preview") },
            text = { Text(preview, style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { dryRunPreviewText = null }) { Text("Got It") } }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SnappyMessageBubble(
    entry: SnappyChatEntry,
    onPreviewDryRun: (List<SnappyAiOrchestrator.PlaybookStep>) -> Unit,
    onSelectFollowUp: (String) -> Unit,
    onExecutePlaybook: (SnappyAiOrchestrator.SnappyResponse) -> Unit,
    onDownloadBundle: (List<String>) -> Unit
) {
    var showProof by remember { mutableStateOf(false) }
    val bg = if (entry.isUser) Color(0xFF164E63) else Color(0xFF102733)
    val tealAccent = Color(0xFF2DD4BF)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(1.dp, if (entry.isUser) tealAccent.copy(alpha = 0.4f) else Color(0xFF1E3A4A)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (entry.isUser) (if (entry.includedVision) "You + Screen Capture" else "You") else (entry.response?.sourceMode ?: "Snappy"),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tealAccent,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                entry.response?.readinessGrade?.let { grade ->
                    Surface(shape = RoundedCornerShape(6.dp), color = tealAccent.copy(alpha = 0.2f)) {
                        Text(
                            text = "Grade $grade",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tealAccent,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Text(entry.text, style = MaterialTheme.typography.bodySmall, color = Color(0xFFF1F5F9))

            entry.response?.let { resp ->
                if (resp.requiredFiles.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF0E303C),
                        border = BorderStroke(1.dp, tealAccent.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Auto-Download Bundle: ${resp.requiredFiles.joinToString(", ")}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = Color.White)
                            Button(
                                onClick = { onDownloadBundle(resp.requiredFiles) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0D9488)),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Download & Install Automatically")
                            }
                        }
                    }
                }

                if (resp.playbookSteps.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        resp.playbookSteps.forEach { step ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = tealAccent, modifier = Modifier.size(14.dp))
                                Text(step.label, style = MaterialTheme.typography.labelSmall, color = Color(0xFFCBD5E1))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onExecutePlaybook(resp) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F766E)),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("Run Playbook (${resp.playbookSteps.size})")
                            }
                            OutlinedButton(
                                onClick = { onPreviewDryRun(resp.playbookSteps) },
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("Dry-Run")
                            }
                        }
                    }
                }

                if (resp.verificationSteps.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF0B252E),
                        border = BorderStroke(1.dp, tealAccent.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Post-Fix Verification", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = tealAccent)
                            resp.verificationSteps.forEach { check ->
                                Text("• $check", style = MaterialTheme.typography.labelSmall, color = Color(0xFFCBD5E1))
                            }
                        }
                    }
                }

                if (resp.followUpQuestions.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        resp.followUpQuestions.forEach { followUp ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFF133443),
                                border = BorderStroke(1.dp, tealAccent.copy(alpha = 0.42f)),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clickable { onSelectFollowUp(followUp) }
                            ) {
                                Box(
                                    contentAlignment = Alignment.CenterStart,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = followUp,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tealAccent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                if (resp.technicalProof.isNotBlank()) {
                    Text(
                        text = if (showProof) "Hide Technical Proof" else "Technical Proof",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8),
                        modifier = Modifier.clickable { showProof = !showProof }
                    )
                    AnimatedVisibility(visible = showProof) {
                        Text(resp.technicalProof, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = Color(0xFF94A3B8))
                    }
                }
            }
        }
    }
}
