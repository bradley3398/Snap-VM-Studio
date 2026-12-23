package com.ruralerides.snapvm.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.ProcTelemetryReader
import com.ruralerides.snapvm.engine.SnappyCloudClient
import com.ruralerides.snapvm.engine.SnappyContextPacker
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

/**
 * Settings -> Snappy AI configuration card with live API Online Status verification probe,
 * round-trip latency pill, preferred Gemini model selector, hybrid co-pilot toggles,
 * Explanation Style selector, Privacy Viewer, Memory clear, and optional user API key override.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnappySettingsCard(
    activeContainer: VirtualMachineEntity?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()
    val settings by SnappyContextPacker.settings.collectAsState()
    val apiStatus by SnappyCloudClient.apiOnlineStatus.collectAsState()
    remember { SnappyContextPacker.loadSettings(context) }

    LaunchedEffect(settings.autoCheckApiOnOpen, settings.onlineModeEnabled, settings.userApiKeyOverride) {
        if (settings.onlineModeEnabled && settings.autoCheckApiOnOpen && apiStatus is SnappyCloudClient.ApiOnlineStatus.Idle) {
            SnappyCloudClient.checkApiOnlineStatus(
                userOverrideKey = settings.userApiKeyOverride,
                preferredModel = settings.preferredModel
            )
        }
    }

    var apiKeyDraft by remember(settings.userApiKeyOverride) { mutableStateOf(settings.userApiKeyOverride) }
    var privacyJson by remember { mutableStateOf<String?>(null) }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }

    val (dotColor, pillBg, pillTextColor) = when (apiStatus) {
        is SnappyCloudClient.ApiOnlineStatus.Online -> Triple(Color(0xFF10B981), Color(0xFF0D9488).copy(alpha = 0.22f), Color(0xFF2DD4BF))
        is SnappyCloudClient.ApiOnlineStatus.Checking -> Triple(Color(0xFF38BDF8), Color(0xFF0284C7).copy(alpha = 0.22f), Color(0xFF7DD3FC))
        is SnappyCloudClient.ApiOnlineStatus.RateLimited -> Triple(Color(0xFFF59E0B), Color(0xFFF59E0B).copy(alpha = 0.22f), Color(0xFFFBBF24))
        is SnappyCloudClient.ApiOnlineStatus.AuthError, is SnappyCloudClient.ApiOnlineStatus.Offline ->
            Triple(Color(0xFFEF4444), Color(0xFFEF4444).copy(alpha = 0.20f), Color(0xFFFCA5A5))
        is SnappyCloudClient.ApiOnlineStatus.Idle ->
            if (settings.isOnlineReady()) Triple(Color(0xFFF59E0B), Color(0xFFF59E0B).copy(alpha = 0.18f), Color(0xFFFBBF24))
            else Triple(Color(0xFF94A3B8), Color(0xFF475569).copy(alpha = 0.22f), Color(0xFFCBD5E1))
        SnappyCloudClient.ApiOnlineStatus.NoKeyConfigured -> Triple(Color(0xFF94A3B8), Color(0xFF475569).copy(alpha = 0.22f), Color(0xFFCBD5E1))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(14.dp)
            .testTag("snappy_ai_settings_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Snappy Hybrid AI Co-Pilot",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
                Text(
                    text = "Gemini 3.1 Flash-Lite • 3 Flash (Spark Free) + Offline Engine",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = pillBg,
                modifier = Modifier.testTag("snappy_api_status_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                    Text(
                        text = apiStatus.badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = pillTextColor
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = tokens.elevatedSurfaceColor.copy(alpha = 0.7f),
            border = BorderStroke(1.dp, dotColor.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = apiStatus.detailLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (apiStatus is SnappyCloudClient.ApiOnlineStatus.AuthError) MaterialTheme.colorScheme.error else tokens.textSecondary,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                SnappyCloudClient.attachContext(context)
                                SnappyCloudClient.checkApiOnlineStatus(
                                    userOverrideKey = settings.userApiKeyOverride,
                                    preferredModel = settings.preferredModel
                                )
                            }
                        },
                        enabled = apiStatus !is SnappyCloudClient.ApiOnlineStatus.Checking,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("snappy_check_api_status_btn")
                    ) {
                        if (apiStatus is SnappyCloudClient.ApiOnlineStatus.Checking) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.size(4.dp))
                        Text("Check Status")
                    }
                }

                if (apiStatus is SnappyCloudClient.ApiOnlineStatus.AuthError) {
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.error.copy(alpha = 0.25f))
                    Spacer(Modifier.height(8.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Google Cloud Console Setup Checklist",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Text(
                            "1. Enable 'Generative Language API' in your GCP / Firebase Spark project (APIs & Services > Library).\n" +
                            "2. If your API key has API restrictions, select only 'Generative Language API'.\n" +
                            "3. If restricted to Android apps, register the package name & SHA-1 below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textPrimary
                        )
                        val clipboardManager = LocalClipboardManager.current
                        val diag = SnappyCloudClient.getClientDiagnostics()
                        Text(
                            text = "Key Source: ${SnappyCloudClient.describeActiveKeySource(settings.userApiKeyOverride)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                        if (settings.userApiKeyOverride.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    apiKeyDraft = ""
                                    val cleared = SnappyContextPacker.updateSettings(context) {
                                        it.copy(userApiKeyOverride = "")
                                    }
                                    feedbackMsg = "Cleared personal key override. Re-probing Spark secret..."
                                    scope.launch {
                                        SnappyCloudClient.attachContext(context)
                                        val st = SnappyCloudClient.checkApiOnlineStatus(
                                            userOverrideKey = cleared.userApiKeyOverride,
                                            preferredModel = cleared.preferredModel
                                        )
                                        feedbackMsg = st.detailLabel
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("snappy_clear_override_key_btn")
                            ) {
                                Text("Clear Saved Override Key & Retry", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Button(
                            onClick = {
                                val textToCopy = "Package: ${diag["packageName"]}\nSHA-1: ${diag["sha1"]}\nSHA-256: ${diag["sha256"]}"
                                clipboardManager.setText(AnnotatedString(textToCopy))
                                feedbackMsg = "Copied package & fingerprints to clipboard!"
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("snappy_copy_gcp_fingerprint_btn")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy Package & SHA-1 Fingerprint", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        SnappyToggleRow("Online Mode (Gemini REST + Auto-Failover)", settings.onlineModeEnabled) { enabled ->
            SnappyContextPacker.updateSettings(context) { it.copy(onlineModeEnabled = enabled) }
        }
        SnappyToggleRow("Auto-Check API Online Status on Open", settings.autoCheckApiOnOpen) { enabled ->
            SnappyContextPacker.updateSettings(context) { it.copy(autoCheckApiOnOpen = enabled) }
        }
        SnappyToggleRow("Snappy Vision (Screen Capture Diagnosis)", settings.visionEnabled) { enabled ->
            SnappyContextPacker.updateSettings(context) { it.copy(visionEnabled = enabled) }
        }
        SnappyToggleRow("Two-Way Voice (Mic + Spoken Replies)", settings.twoWayVoiceEnabled) { enabled ->
            SnappyContextPacker.updateSettings(context) { it.copy(twoWayVoiceEnabled = enabled) }
        }
        SnappyToggleRow("Floating Co-Pilot Bubble in Viewer (VM & Wine)", settings.floatingBubbleEnabled) { enabled ->
            SnappyContextPacker.updateSettings(context) { it.copy(floatingBubbleEnabled = enabled) }
        }
        SnappyToggleRow("Quick-Pill Tools Dock in Viewer", settings.quickPillDockEnabled) { enabled ->
            SnappyContextPacker.updateSettings(context) { it.copy(quickPillDockEnabled = enabled) }
        }
        SnappyToggleRow("Auto-Fade Top Tools Pill After 3s", settings.autoHideQuickPillEnabled) { enabled ->
            SnappyContextPacker.updateSettings(context) { it.copy(autoHideQuickPillEnabled = enabled) }
        }
        SnappyToggleRow("Auto-Download Missing Runtimes Silently", settings.autoDownloadRuntimesSilently) { enabled ->
            SnappyContextPacker.updateSettings(context) { it.copy(autoDownloadRuntimesSilently = enabled) }
        }
        SnappyToggleRow("Crash-Loop Breaker (Intercept 3rd Crash in 60s)", settings.crashLoopBreakerEnabled) { enabled ->
            SnappyContextPacker.updateSettings(context) { it.copy(crashLoopBreakerEnabled = enabled) }
        }
        SnappyToggleRow("Startup Subsystem Auto-Checkup", settings.startupAutoCheckupEnabled) { enabled ->
            SnappyContextPacker.updateSettings(context) { it.copy(startupAutoCheckupEnabled = enabled) }
        }
        SnappyToggleRow("Multi-Turn Conversation Memory (10 turns)", settings.deepMemoryContextEnabled) { enabled ->
            SnappyContextPacker.updateSettings(context) { it.copy(deepMemoryContextEnabled = enabled) }
        }

        Text("Preferred Cloud Model (Spark Plan Free Tier)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SnappyCloudClient.SELECTABLE_MODEL_PROFILES.forEach { profile ->
                FilterChip(
                    selected = settings.preferredModel.equals(profile.id, true),
                    onClick = { SnappyContextPacker.updateSettings(context) { it.copy(preferredModel = profile.id) } },
                    label = { Text(profile.shortLabel) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("snappy_model_${profile.id}")
                )
            }
        }
        val activeProfile = SnappyCloudClient.SELECTABLE_MODEL_PROFILES.firstOrNull {
            it.id.equals(settings.preferredModel, true)
        } ?: SnappyCloudClient.SELECTABLE_MODEL_PROFILES.first()
        Text(
            text = activeProfile.description,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textSecondary
        )

        Text("Reasoning Depth (Thinking Config)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SnappyCloudClient.ReasoningDepth.entries.forEach { depth ->
                FilterChip(
                    selected = settings.reasoningDepth == depth,
                    onClick = { SnappyContextPacker.updateSettings(context) { it.copy(reasoningDepth = depth) } },
                    label = { Text("${depth.label} • ${depth.hint}") },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("snappy_reasoning_${depth.id}")
                )
            }
        }

        Text("Explanation Style", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SnappyContextPacker.ExplanationStyle.entries.forEach { style ->
                FilterChip(
                    selected = settings.explanationStyle == style,
                    onClick = { SnappyContextPacker.updateSettings(context) { it.copy(explanationStyle = style) } },
                    label = { Text(style.label) },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }

        OutlinedTextField(
            value = apiKeyDraft,
            onValueChange = { apiKeyDraft = it },
            label = { Text("Optional Personal API Key Override") },
            placeholder = { Text("Leave blank to use CI secret or Offline Mode") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("snappy_user_api_key_input")
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    val updated = SnappyContextPacker.updateSettings(context) { it.copy(userApiKeyOverride = apiKeyDraft.trim()) }
                    feedbackMsg = if (apiKeyDraft.isBlank()) "Cleared override key. Probing API..." else "Saved API key in private prefs. Probing API..."
                    scope.launch {
                        val st = SnappyCloudClient.checkApiOnlineStatus(
                            userOverrideKey = updated.userApiKeyOverride,
                            preferredModel = updated.preferredModel
                        )
                        feedbackMsg = st.detailLabel
                    }
                },
                modifier = Modifier.weight(1f).height(48.dp).testTag("snappy_save_and_test_key_btn")
            ) {
                Text("Save & Test")
            }
            OutlinedButton(
                onClick = {
                    scope.launch {
                        val cid = activeContainer?.id ?: 1
                        val prefixDir = File(context.filesDir, "wine_prefix_vm_$cid").apply { mkdirs() }
                        val cfg = activeContainer?.let { WineContainerConfigStore.loadOrCreate(context, it) }
                        val specs = runCatching { ProcTelemetryReader(context).readHostSpecs() }.getOrNull()
                        val telemetry = SnappyContextPacker.collectLiveTelemetry(
                            context = context,
                            containerId = cid,
                            containerName = activeContainer?.name ?: "Container #$cid",
                            prefixDir = prefixDir,
                            config = cfg,
                            gpuTier = WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL,
                            recentLogs = emptyList(),
                            vmEntity = activeContainer,
                            hostSpecs = specs
                        )
                        privacyJson = SnappyContextPacker.buildSanitizedContextJson(telemetry).toString(2)
                    }
                },
                modifier = Modifier.weight(1f).height(48.dp)
            ) {
                Text("Privacy Viewer")
            }
        }
        OutlinedButton(
            onClick = {
                SnappyContextPacker.clearMemory(context.filesDir)
                feedbackMsg = "Cleared Snappy local memory (.snappy_memory.json)."
            },
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("snappy_clear_memory_btn")
        ) {
            Text("Clear Snappy Memory")
        }

        feedbackMsg?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }

    privacyJson?.let { json ->
        AlertDialog(
            onDismissRequest = { privacyJson = null },
            title = { Text("Inspect What Snappy Sees") },
            text = {
                Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(json, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = { TextButton(onClick = { privacyJson = null }) { Text("Close") } }
        )
    }
}

@Composable
private fun SnappyToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = tokens.textPrimary, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * Optional tiny, draggable translucent Snappy orb inside the Viewer that pulses amber/red
 * ONLY on crash, thermal spike, RAM pressure, or audio underrun, PLUS a subtle non-blocking
 * Smart Installer Tip Pill when an NSIS/Inno/MSI installer window is active.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SnappyFloatingCoPilotOverlay(
    enabled: Boolean,
    hasCrashAlert: Boolean,
    batteryTempC: Float,
    ramRssMb: Int,
    audioUnderruns: Int,
    activeInstallerWindowTitle: String?,
    onOpenSnappy: () -> Unit,
    onHideBubble: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (!enabled) return

    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var dismissedInstallerTitle by remember { mutableStateOf<String?>(null) }

    val isRedAlert = hasCrashAlert || batteryTempC >= 43f
    val isAmberAlert = !isRedAlert && (batteryTempC >= 40f || ramRssMb >= 2200 || audioUnderruns >= 3)
    val shouldPulse = isRedAlert || isAmberAlert

    val pulseAlpha = if (shouldPulse) {
        val transition = rememberInfiniteTransition(label = "snappy_orb_pulse")
        val a by transition.animateFloat(
            initialValue = 0.60f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
            label = "snappy_pulse_alpha"
        )
        a
    } else {
        0.58f
    }

    val orbColor = when {
        isRedAlert -> Color(0xFFEF4444)
        isAmberAlert -> Color(0xFFF59E0B)
        else -> Color(0xFF0D9488)
    }

    Column(
        modifier = modifier.padding(6.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!activeInstallerWindowTitle.isNullOrBlank() && activeInstallerWindowTitle != dismissedInstallerTitle) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xCC0A1922),
                border = BorderStroke(1.dp, Color(0xFF2DD4BF).copy(alpha = 0.5f)),
                modifier = Modifier.clickable(onClick = onOpenSnappy).testTag("snappy_installer_tip_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(Icons.Default.Info, contentDescription = null, tint = Color(0xFF2DD4BF), modifier = Modifier.size(13.dp))
                    Text(
                        text = "Installer tip: keep C:\\Program Files & skip reboot",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFE2E8F0)
                    )
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss installer tip",
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(16.dp)
                            .clickable { dismissedInstallerTitle = activeInstallerWindowTitle }
                            .testTag("snappy_dismiss_installer_tip_btn")
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .size(48.dp)
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        offsetX = (offsetX + dragAmount.x).coerceIn(-1200f, 240f)
                        offsetY = (offsetY + dragAmount.y).coerceIn(-1800f, 240f)
                    }
                }
                .combinedClickable(
                    onClick = onOpenSnappy,
                    onLongClick = { onHideBubble?.invoke() }
                )
                .testTag("snappy_floating_copilot_orb"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .background(orbColor.copy(alpha = 0.88f))
                    .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = "Open Snappy Co-Pilot (long-press to hide)",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (onHideBubble != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(Color(0xE60F172A))
                        .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                        .clickable { onHideBubble() }
                        .testTag("snappy_hide_orb_btn"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Hide Snappy floating orb",
                        tint = Color.White,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
        }
    }
}
