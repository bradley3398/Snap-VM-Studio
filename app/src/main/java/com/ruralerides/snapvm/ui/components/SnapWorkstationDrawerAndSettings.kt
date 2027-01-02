package com.ruralerides.snapvm.ui.components

import android.Manifest
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.engine.QmpVmSnapshotInfo
import com.ruralerides.snapvm.engine.SnapAiConfig
import com.ruralerides.snapvm.engine.SnapAiEngine
import com.ruralerides.snapvm.engine.SnapAiPrefs
import com.ruralerides.snapvm.engine.SnapLinkBridge
import com.ruralerides.snapvm.engine.SnapLinkFeature
import com.ruralerides.snapvm.engine.SnapLinkPrefs
import com.ruralerides.snapvm.engine.UniversalOemSurvivalGuide
import com.ruralerides.snapvm.engine.UniversalTopologyAndThermalEngine
import com.ruralerides.snapvm.engine.VmMacroButton
import com.ruralerides.snapvm.engine.VmSnapshotThumbnailStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * OFF-by-default privacy settings card for all SnapLink phone & hardware bridges.
 */
@Composable
fun SnapLinkPrivacySettingsCard(
    prefs: SnapLinkPrefs,
    telephonyAvailable: Boolean,
    biometricAvailable: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf(prefs.snapshot()) }
    var permissionHint by remember { mutableStateOf<String?>(null) }
    val snapLinkPermissions = remember {
        arrayOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.SEND_SMS
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.count { it }
        permissionHint = "Granted $granted / ${results.size} SnapLink permissions."
    }

    Card(
        modifier = modifier.fillMaxWidth().testTag("snaplink_privacy_settings_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("SnapLink Privacy & Hardware Bridges", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(
                text = SnapLinkPrefs.CALLING_PRIVACY_HONEST_NOTE,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Android 13+ Sideload Tip: If SMS/Call or Notification Access is grayed out, tap ⋮ → Allow restricted settings in App Info once.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}")
                                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                                runCatching { context.startActivity(intent) }
                            },
                            modifier = Modifier.testTag("snaplink_open_app_info_button")
                        ) {
                            Text("App Info")
                        }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                    .apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                                runCatching { context.startActivity(intent) }
                            },
                            modifier = Modifier.testTag("snaplink_open_notification_access_button")
                        ) {
                            Text("Notification Access")
                        }
                        OutlinedButton(
                            onClick = { runCatching { permissionLauncher.launch(snapLinkPermissions) } },
                            modifier = Modifier.testTag("snaplink_grant_permissions_button")
                        ) {
                            Text("Grant Call/SMS")
                        }
                    }
                    permissionHint?.let { hint ->
                        Text(
                            text = hint,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            SnapLinkFeature.entries.forEach { feature ->
                val checked = when (feature) {
                    SnapLinkFeature.CALLS -> snapshot.callsEnabled
                    SnapLinkFeature.SMS_CONTACTS -> snapshot.smsContactsEnabled
                    SnapLinkFeature.NOTIFICATIONS_OTP -> snapshot.notificationsOtpEnabled
                    SnapLinkFeature.MEDIA_REMOTE -> snapshot.mediaRemoteEnabled
                    SnapLinkFeature.PHOTOS_CAMERA -> snapshot.photosCameraEnabled
                    SnapLinkFeature.PRINT_BRIDGE -> snapshot.printBridgeEnabled
                    SnapLinkFeature.BIOMETRIC_UNLOCK -> snapshot.biometricUnlockEnabled
                    SnapLinkFeature.IMAGE_CLIPBOARD -> snapshot.imageClipboardEnabled
                    SnapLinkFeature.SENSORS -> snapshot.sensorsEnabled
                    SnapLinkFeature.GPS_LOCATION -> snapshot.gpsLocationEnabled
                    SnapLinkFeature.ANDROID_APP_LAUNCHER -> snapshot.androidAppLauncherEnabled
                    SnapLinkFeature.SYSTEM_KEY_CAPTURE -> snapshot.systemKeyCaptureEnabled
                    SnapLinkFeature.FLOATING_HUD -> snapshot.floatingHudEnabled
                }
                val unavailableReason = when {
                    feature == SnapLinkFeature.CALLS && !telephonyAvailable -> "No cellular radio detected"
                    feature == SnapLinkFeature.BIOMETRIC_UNLOCK && !biometricAvailable -> "No biometric sensor enrolled"
                    else -> null
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(feature.label, style = MaterialTheme.typography.bodyMedium)
                        if (unavailableReason != null) {
                            Text(unavailableReason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Switch(
                        checked = checked,
                        onCheckedChange = { enabled ->
                            prefs.setEnabled(feature, enabled)
                            snapshot = prefs.snapshot()
                        },
                        modifier = Modifier.testTag("snaplink_toggle_${feature.prefKey}")
                    )
                }
            }
        }
    }
}

/**
 * Settings card for SnapAI (built-in CI Gemini secret, Offline-Only mode, model selector, optional Local AI URL).
 */
@Composable
fun SnapAiSettingsCard(
    aiPrefs: SnapAiPrefs,
    aiEngine: SnapAiEngine,
    modifier: Modifier = Modifier
) {
    var cfg by remember { mutableStateOf(aiPrefs.snapshot()) }
    var localUrlDraft by remember { mutableStateOf(cfg.localEndpointUrl) }
    val status = remember(cfg) { aiEngine.status() }

    Card(
        modifier = modifier.fillMaxWidth().testTag("snapai_settings_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("SnapAI Engine", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(
                text = "Active: ${status.providerName} (${status.modelName}) • Built-in key: ${if (status.builtInGeminiConfigured) "Ready" else "Offline Fallback"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Offline-Only Mode (No Cloud Calls)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(
                    checked = cfg.offlineOnly,
                    onCheckedChange = {
                        aiPrefs.setOfflineOnly(it)
                        cfg = aiPrefs.snapshot()
                    },
                    modifier = Modifier.testTag("snapai_offline_only_toggle")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SnapAiConfig.PRESET_MODELS.forEach { model ->
                    FilterChip(
                        selected = cfg.modelName == model,
                        onClick = {
                            aiPrefs.setModelName(model)
                            cfg = aiPrefs.snapshot()
                        },
                        label = { Text(model, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("snapai_model_$model")
                    )
                }
            }
            OutlinedTextField(
                value = localUrlDraft,
                onValueChange = { localUrlDraft = it },
                label = { Text("Optional Local AI URL (OpenAI-compatible)") },
                placeholder = { Text("http://127.0.0.1:8080/v1/chat/completions") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("snapai_local_url_input")
            )
            OutlinedButton(
                onClick = {
                    aiPrefs.setLocalEndpointUrl(localUrlDraft)
                    cfg = aiPrefs.snapshot()
                },
                modifier = Modifier.fillMaxWidth().testTag("snapai_save_local_url_button")
            ) {
                Text("Save Local AI Endpoint")
            }
        }
    }
}

/**
 * Universal Device Readiness & OEM Background-Killer Survival Wizard card.
 */
@Composable
fun SnapUniversalReadinessCard(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val topology = remember { UniversalTopologyAndThermalEngine.detectTopology() }
    val thermal = remember { UniversalTopologyAndThermalEngine.readThermal(context) }
    val survivalPlan = remember(context.packageName) {
        UniversalOemSurvivalGuide.buildPlan(context.packageName)
    }

    Card(
        modifier = modifier.fillMaxWidth().testTag("universal_readiness_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(survivalPlan.headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                text = "CPU Topology: ${topology.layoutSignature} (${topology.totalCores} cores) • Thermal: ${"%.1f".format(thermal.temperatureC)}°C (${thermal.sourceLabel})",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            survivalPlan.tips.forEach { tip ->
                Text("• $tip", style = MaterialTheme.typography.bodySmall)
            }
            survivalPlan.phantomProcessTip?.let { tip ->
                Text(tip, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                survivalPlan.actions.forEach { action ->
                    OutlinedButton(
                        onClick = { UniversalOemSurvivalGuide.launchFirstAvailable(context, action.intentCandidates) },
                        modifier = Modifier.testTag("oem_survival_${action.id}")
                    ) {
                        Text(action.title, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
    }
}

/**
 * Console slide-over Quick Drawer for Dialer/Calls, Messages/Notifications, and Quick SnapAI.
 * Automatically hides cellular Dialer tab when telephony is unavailable (e.g., Wi-Fi tablets).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnapQuickDrawerSheet(
    snapLinkBridge: SnapLinkBridge,
    snapAiEngine: SnapAiEngine,
    onDismiss: () -> Unit
) {
    val hasTelephony = remember { snapLinkBridge.getCallState().telephonyAvailable }
    val tabs = remember(hasTelephony) {
        buildList {
            if (hasTelephony) add("Dialer")
            add("Messages")
            add("SnapAI")
        }
    }
    var selectedTab by remember { mutableIntStateOf(0) }
    var dialNumber by remember { mutableStateOf("") }
    var aiPrompt by remember { mutableStateOf("") }
    var aiReply by remember { mutableStateOf("Ask SnapAI about Windows errors, drivers, FPS tuning, or scripts.") }
    var aiBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("SnapLink & SnapAI Drawer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("close_quick_drawer")) {
                    Icon(Icons.Default.Close, contentDescription = "Close Drawer")
                }
            }

            TabRow(selectedTabIndex = selectedTab) {
                tabs.forEachIndexed { idx, label ->
                    Tab(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        text = { Text(label) },
                        icon = {
                            when (label) {
                                "Dialer" -> Icon(Icons.Default.Call, contentDescription = null)
                                "Messages" -> Icon(Icons.Default.Message, contentDescription = null)
                                else -> Icon(Icons.Default.AutoAwesome, contentDescription = null)
                            }
                        }
                    )
                }
            }

            when (tabs[selectedTab]) {
                "Dialer" -> {
                    OutlinedTextField(
                        value = dialNumber,
                        onValueChange = { dialNumber = it },
                        label = { Text("Phone Number") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("quick_drawer_dial_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { snapLinkBridge.handleCallAction("dial", dialNumber, speaker = true) },
                            modifier = Modifier.weight(1f).testTag("quick_drawer_call_speaker")
                        ) { Text("Call (Speaker)") }
                        OutlinedButton(
                            onClick = { snapLinkBridge.handleCallAction("quick_sms_decline", dialNumber) },
                            modifier = Modifier.weight(1f).testTag("quick_drawer_quick_sms")
                        ) { Text("Quick SMS") }
                    }
                }
                "Messages" -> {
                    val notifs = remember { snapLinkBridge.listNotifications() }
                    if (notifs.isEmpty()) {
                        Text("No continuity messages yet. Enable Notifications & OTP in Settings -> SnapLink.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        notifs.take(6).forEach { n ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text("${n.appName}: ${n.title}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                    Text(n.text, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                else -> {
                    OutlinedTextField(
                        value = aiPrompt,
                        onValueChange = { aiPrompt = it },
                        label = { Text("Ask SnapAI") },
                        placeholder = { Text("e.g., Fix BSOD 0x7B or optimize Win7 FPS") },
                        modifier = Modifier.fillMaxWidth().testTag("quick_drawer_ai_input")
                    )
                    Button(
                        enabled = !aiBusy && aiPrompt.isNotBlank(),
                        onClick = {
                            aiBusy = true
                            val q = aiPrompt
                            scope.launch {
                                val res = withContext(Dispatchers.IO) { snapAiEngine.chat("doctor", q) }
                                aiReply = "[${res.provider}]\n${res.reply}" +
                                    if (res.suggestedCommand.isNotBlank()) "\n\nSuggested (${res.commandRisk}): ${res.suggestedCommand}" else ""
                                aiBusy = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("quick_drawer_ai_send")
                    ) { Text(if (aiBusy) "Thinking..." else "Ask SnapAI") }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(aiReply, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

/**
 * Visual Snapshot Time-Machine drawer showing real JPEG thumbnails per QMP snapshot tag.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnapVisualSnapshotTimeMachineSheet(
    vmId: Int,
    snapshots: List<QmpVmSnapshotInfo>,
    thumbnailStore: VmSnapshotThumbnailStore,
    onRestoreSnapshot: (String) -> Unit,
    onPanicRollback: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Visual Snapshot Time-Machine", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = onPanicRollback, modifier = Modifier.testTag("panic_rollback_button")) {
                    Text("Panic Rollback")
                }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                items(snapshots, key = { it.id + it.tag }) { snap ->
                    val thumbFile = remember(vmId, snap.tag) { thumbnailStore.getThumbnail(vmId, snap.tag) }
                    val thumbBmp = remember(thumbFile) { thumbFile?.let { runCatching { BitmapFactory.decodeFile(it.absolutePath) }.getOrNull() } }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (thumbBmp != null) {
                                Image(
                                    bitmap = thumbBmp.asImageBitmap(),
                                    contentDescription = "Snapshot preview ${snap.tag}",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(64.dp, 44.dp).clip(RoundedCornerShape(6.dp))
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(snap.tag, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                Text("${snap.vmSize} • ${snap.date}", style = MaterialTheme.typography.labelSmall)
                            }
                            Button(onClick = { onRestoreSnapshot(snap.tag) }, modifier = Modifier.testTag("restore_snap_${snap.tag}")) {
                                Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Restore")
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact 1-tap customizable Touch Macro Deck + Magnifier Loupe toggle bar.
 */
@Composable
fun SnapTouchMacroDeckBar(
    macros: List<VmMacroButton>,
    loupeEnabled: Boolean,
    onTriggerMacro: (VmMacroButton) -> Unit,
    onToggleLoupe: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onToggleLoupe, modifier = Modifier.testTag("toggle_magnifier_loupe")) {
            Icon(
                Icons.Default.ZoomIn,
                contentDescription = "Toggle Magnifier Loupe",
                tint = if (loupeEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        macros.forEach { macro ->
            OutlinedButton(
                onClick = { onTriggerMacro(macro) },
                modifier = Modifier.testTag("macro_btn_${macro.id}")
            ) {
                Text(macro.label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}
