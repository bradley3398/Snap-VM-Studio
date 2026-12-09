package com.ruralerides.snapvm.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ruralerides.snapvm.engine.AdbBridgeExecutionResult
import com.ruralerides.snapvm.engine.DiscoveredAdbEndpoint
import com.ruralerides.snapvm.engine.SnapVmAdbBridge
import com.ruralerides.snapvm.service.AdbPairingNotificationService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun AdbBridgeDialog(
    onDismiss: () -> Unit,
    onRelaunchVm: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val logScrollState = rememberScrollState()
    val liveServiceState by SnapVmAdbBridge.livePairingState.collectAsStateWithLifecycle()

    var status by remember { mutableStateOf(SnapVmAdbBridge.checkStatus(context)) }
    var isRootAvailable by remember { mutableStateOf(SnapVmAdbBridge.isRootAvailable()) }
    var savedPairing by remember { mutableStateOf(SnapVmAdbBridge.getSavedPairingRecord(context)) }
    var isExecuting by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var executionResult by remember { mutableStateOf<AdbBridgeExecutionResult?>(null) }
    val executionLogs = remember { mutableStateListOf<String>() }

    // Pre-fill from remembered pairing record; track auto-filled endpoints so live mDNS updates stale ports
    var pairEndpointInput by remember { mutableStateOf(savedPairing.lastPairEndpoint) }
    var lastAutoFilledPair by remember { mutableStateOf(savedPairing.lastPairEndpoint) }
    var pairingCodeInput by remember { mutableStateOf(savedPairing.lastPairingCode) }
    var connectEndpointInput by remember { mutableStateOf(savedPairing.lastConnectEndpoint) }
    var lastAutoFilledConnect by remember { mutableStateOf(savedPairing.lastConnectEndpoint) }

    var discoveredPairing by remember { mutableStateOf<DiscoveredAdbEndpoint?>(null) }
    var discoveredConnect by remember { mutableStateOf<DiscoveredAdbEndpoint?>(null) }

    val dismissedFlag = remember { AtomicBoolean(false) }
    val safeDismiss: () -> Unit = {
        if (dismissedFlag.compareAndSet(false, true)) {
            runCatching { onDismiss() }
        }
    }

    fun refreshStatus() {
        runCatching {
            status = SnapVmAdbBridge.checkStatus(context)
            isRootAvailable = SnapVmAdbBridge.isRootAvailable()
            val updatedSaved = SnapVmAdbBridge.getSavedPairingRecord(context)
            savedPairing = updatedSaved
            if (updatedSaved.lastPairingCode.isNotBlank() && pairingCodeInput.isBlank()) {
                pairingCodeInput = updatedSaved.lastPairingCode
            }
            if (updatedSaved.lastPairEndpoint.isNotBlank() && pairEndpointInput.isBlank()) {
                pairEndpointInput = updatedSaved.lastPairEndpoint
                lastAutoFilledPair = updatedSaved.lastPairEndpoint
            }
            if (updatedSaved.lastConnectEndpoint.isNotBlank() && connectEndpointInput.isBlank()) {
                connectEndpointInput = updatedSaved.lastConnectEndpoint
                lastAutoFilledConnect = updatedSaved.lastConnectEndpoint
            }
        }
    }

    fun launchNotificationPairingAndSettings() {
        runCatching { AdbPairingNotificationService.start(context) }
        runCatching {
            Toast.makeText(
                context,
                "Tap 'Pair device with pairing code' and reply from the SnapVM notification!",
                Toast.LENGTH_LONG
            ).show()
        }
        SnapVmAdbBridge.openWirelessDebuggingSettings(context)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchNotificationPairingAndSettings()
        } else {
            Toast.makeText(
                context,
                "Notification permission denied — use Split-Screen with Step 1 below instead.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    LaunchedEffect(Unit) {
        refreshStatus()
    }

    // Sync results & live mDNS endpoints from AdbPairingNotificationService whenever user returns to app
    LaunchedEffect(liveServiceState) {
        liveServiceState.discoveredPairing?.let { ep ->
            discoveredPairing = ep
            val formatted = "${ep.host}:${ep.port}"
            if (pairEndpointInput.isBlank() || pairEndpointInput == lastAutoFilledPair) {
                pairEndpointInput = formatted
                lastAutoFilledPair = formatted
            }
        }
        liveServiceState.discoveredConnect?.let { ep ->
            discoveredConnect = ep
            val formatted = "${ep.host}:${ep.port}"
            if (connectEndpointInput.isBlank() || connectEndpointInput == lastAutoFilledConnect) {
                connectEndpointInput = formatted
                lastAutoFilledConnect = formatted
            }
        }
        liveServiceState.lastResult?.let { res ->
            if (executionResult !== res) {
                executionResult = res
                executionLogs.clear()
                executionLogs.addAll(res.outputLog)
                statusMessage = res.message
                val latestSaved = SnapVmAdbBridge.getSavedPairingRecord(context)
                savedPairing = latestSaved
                if (latestSaved.lastPairingCode.isNotBlank()) {
                    pairingCodeInput = latestSaved.lastPairingCode
                }
                refreshStatus()
            }
        }
    }

    // Live mDNS discovery while dialog is open
    DisposableEffect(context) {
        val effectActive = AtomicBoolean(true)
        val stopDiscovery = SnapVmAdbBridge.startMdnsDiscovery(
            context = context,
            onPairingDiscovered = { endpoint ->
                if (!effectActive.get()) return@startMdnsDiscovery
                runCatching {
                    coroutineScope.launch(Dispatchers.Main.immediate) {
                        if (!effectActive.get()) return@launch
                        discoveredPairing = endpoint
                        if (endpoint != null) {
                            val formatted = "${endpoint.host}:${endpoint.port}"
                            if (pairEndpointInput.isBlank() || pairEndpointInput == lastAutoFilledPair) {
                                pairEndpointInput = formatted
                                lastAutoFilledPair = formatted
                            }
                        }
                    }
                }
            },
            onConnectDiscovered = { endpoint ->
                if (!effectActive.get()) return@startMdnsDiscovery
                runCatching {
                    coroutineScope.launch(Dispatchers.Main.immediate) {
                        if (!effectActive.get()) return@launch
                        discoveredConnect = endpoint
                        if (endpoint != null) {
                            val formatted = "${endpoint.host}:${endpoint.port}"
                            if (connectEndpointInput.isBlank() || connectEndpointInput == lastAutoFilledConnect) {
                                connectEndpointInput = formatted
                                lastAutoFilledConnect = formatted
                            }
                        }
                    }
                }
            }
        )
        onDispose {
            effectActive.set(false)
            runCatching { stopDiscovery() }
        }
    }

    val effectiveConnectEndpoint = discoveredConnect ?: liveServiceState.discoveredConnect
    val effectivePairingEndpoint = discoveredPairing ?: liveServiceState.discoveredPairing

    LaunchedEffect(executionResult, executionLogs.size) {
        if (executionResult != null || executionLogs.isNotEmpty()) {
            runCatching { logScrollState.animateScrollTo(logScrollState.maxValue) }
            runCatching { scrollState.animateScrollTo(scrollState.maxValue) }
        }
    }

    Dialog(
        onDismissRequest = safeDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 10.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                    .testTag("adb_bridge_dialog"),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                // Compact Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Wireless ADB & AVF Bridge",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Android 11+ TLS Pairing (SPAKE2) & Shell Grant",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { refreshStatus() },
                        modifier = Modifier.size(48.dp).testTag("adb_bridge_refresh_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh Status", modifier = Modifier.size(20.dp))
                    }
                    IconButton(
                        onClick = safeDismiss,
                        modifier = Modifier.size(48.dp).testTag("adb_bridge_close_btn")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close", modifier = Modifier.size(20.dp))
                    }
                }

                // Compact Live Permission & mDNS Status Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "MANAGE_VIRTUAL_MACHINE",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        PermissionBadge(granted = status.hasManageVirtualMachine)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "USE_CUSTOM_VIRTUAL_MACHINE",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        PermissionBadge(granted = status.hasUseCustomVirtualMachine)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Wifi,
                                contentDescription = null,
                                tint = if (effectivePairingEndpoint != null || effectiveConnectEndpoint != null) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = when {
                                    effectivePairingEndpoint != null && effectiveConnectEndpoint != null ->
                                        "Pair :${effectivePairingEndpoint.port} • Connect :${effectiveConnectEndpoint.port}"
                                    effectivePairingEndpoint != null ->
                                        "Pairing detected: ${effectivePairingEndpoint.host}:${effectivePairingEndpoint.port}"
                                    effectiveConnectEndpoint != null ->
                                        "Wireless ADB ready: ${effectiveConnectEndpoint.host}:${effectiveConnectEndpoint.port}"
                                    isRootAvailable -> "Root (su) detected"
                                    else -> "Listening for Wireless Debugging mDNS..."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (effectivePairingEndpoint != null || effectiveConnectEndpoint != null || isRootAvailable) {
                                    Color(0xFF10B981)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (effectiveConnectEndpoint != null) {
                            val liveFormatted = "${effectiveConnectEndpoint.host}:${effectiveConnectEndpoint.port}"
                            if (connectEndpointInput != liveFormatted) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(0x3310B981))
                                        .clickable {
                                            connectEndpointInput = liveFormatted
                                            lastAutoFilledConnect = liveFormatted
                                            SnapVmAdbBridge.savePairingDetails(context, connectEndpoint = liveFormatted)
                                            savedPairing = SnapVmAdbBridge.getSavedPairingRecord(context)
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                        .testTag("adb_sync_live_connect_port_btn")
                                ) {
                                    Text(
                                        text = "Use :${effectiveConnectEndpoint.port}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF10B981)
                                    )
                                }
                            }
                        }
                    }

                    // Remembered Wireless Debugging Paired Device & Pairing Code Row
                    val hasSavedDevice = savedPairing.isPaired || savedPairing.hasSavedRsaKey
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (hasSavedDevice) Color(0x1A10B981) else MaterialTheme.colorScheme.surface.copy(alpha = 0.4f)
                            )
                            .border(
                                1.dp,
                                if (hasSavedDevice) Color(0x5510B981) else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("adb_saved_pairing_banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (hasSavedDevice) Icons.Default.CheckCircle else Icons.Default.Lock,
                                contentDescription = null,
                                tint = if (hasSavedDevice) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        savedPairing.isPaired -> "Paired in Wireless ADB: ${savedPairing.pairedDeviceLabel}"
                                        savedPairing.hasSavedRsaKey -> "Saved ADB Key: ${savedPairing.pairedDeviceLabel}"
                                        else -> "Wireless ADB Key: Not paired yet"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (hasSavedDevice) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (savedPairing.lastPairingCode.isNotBlank()) {
                                    Text(
                                        text = "Remembered code: ${savedPairing.lastPairingCode}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                } else if (hasSavedDevice) {
                                    Text(
                                        text = "Saved RSA key ready — tap Grant in Step 2 directly.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (savedPairing.lastPairingCode.isNotBlank() || savedPairing.isPaired ||
                            savedPairing.lastPairEndpoint.isNotBlank() || savedPairing.lastConnectEndpoint.isNotBlank()
                        ) {
                            IconButton(
                                onClick = {
                                    SnapVmAdbBridge.clearSavedPairingRecord(context)
                                    savedPairing = SnapVmAdbBridge.getSavedPairingRecord(context)
                                    pairingCodeInput = ""
                                    pairEndpointInput = effectivePairingEndpoint?.let { "${it.host}:${it.port}" }.orEmpty()
                                    lastAutoFilledPair = pairEndpointInput
                                    connectEndpointInput = effectiveConnectEndpoint?.let { "${it.host}:${it.port}" }.orEmpty()
                                    lastAutoFilledConnect = connectEndpointInput
                                    Toast.makeText(context, "Cleared saved pairing code & endpoints", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("adb_clear_saved_pairing_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Clear remembered pairing code",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                // RECOMMENDED: Shizuku-Style Notification Pairing (No Split-Screen Needed!)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "RECOMMENDED: 1-TAP NOTIFICATION PAIRING (NO SPLIT-SCREEN)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Android closes the pairing port the moment you leave Settings. Start the live notification, open 'Pair device with pairing code', and type the 6-digit code directly into the notification shade.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (liveServiceState.isNotificationServiceRunning) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { SnapVmAdbBridge.openWirelessDebuggingSettings(context) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("adb_open_settings_while_pairing_btn")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Open Wireless Settings", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = { AdbPairingNotificationService.stop(context) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("adb_stop_notification_pairing_btn")
                            ) {
                                Text("Stop", fontWeight = FontWeight.Bold)
                            }
                        }
                        liveServiceState.statusText?.let { liveText ->
                            Text(
                                text = liveText,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF38BDF8),
                                fontWeight = FontWeight.Medium
                            )
                        }
                    } else {
                        Button(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    launchNotificationPairingAndSettings()
                                }
                            },
                            enabled = !isExecuting && !liveServiceState.isExecuting,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (status.isFullyEnabled) Color(0xFF10B981) else MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("adb_bridge_start_notification_pairing_btn")
                        ) {
                            Icon(
                                imageVector = if (status.isFullyEnabled) Icons.Default.CheckCircle else Icons.Default.NotificationsActive,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (status.isFullyEnabled) "AVF Permissions Active" else "Pair via Notification (No Split-Screen)",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // STEP 1: Manual / Split-Screen Pairing (TLS 1.3 + SPAKE2)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "SPLIT-SCREEN PAIRING (KEEP SETTINGS OPEN)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Only works while 'Pair with device' stays open on screen in Split-Screen.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = pairEndpointInput,
                            onValueChange = { pairEndpointInput = it.trim() },
                            label = { Text("Pair IP:Port", maxLines = 1) },
                            placeholder = { Text("192.168.0.22:35779", maxLines = 1) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier
                                .weight(1.3f)
                                .testTag("adb_pair_port_input"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                            )
                        )
                        OutlinedTextField(
                            value = pairingCodeInput,
                            onValueChange = { raw ->
                                val clean = raw.filter { c -> c.isDigit() }.take(6)
                                pairingCodeInput = clean
                                if (clean.length == 6) {
                                    savedPairing = SnapVmAdbBridge.savePairingDetails(
                                        context = context,
                                        pairingCode = clean,
                                        pairEndpoint = pairEndpointInput.ifBlank { null }
                                    )
                                }
                            },
                            label = { Text("6-Digit Code", maxLines = 1) },
                            placeholder = { Text("187714", maxLines = 1) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("adb_pair_code_input"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                            )
                        )
                    }

                    FilledTonalButton(
                        onClick = {
                            val parsedPair = SnapVmAdbBridge.parseHostAndPort(pairEndpointInput)
                                ?: effectivePairingEndpoint?.let { it.host to it.port }
                            if (parsedPair == null) {
                                Toast.makeText(context, "Enter the live Pairing IP:Port", Toast.LENGTH_SHORT).show()
                                return@FilledTonalButton
                            }
                            if (pairingCodeInput.length != 6) {
                                Toast.makeText(context, "Enter the 6-digit pairing code", Toast.LENGTH_SHORT).show()
                                return@FilledTonalButton
                            }
                            val parsedConnect = effectiveConnectEndpoint?.let { it.host to it.port }
                                ?: SnapVmAdbBridge.parseHostAndPort(connectEndpointInput)

                            isExecuting = true
                            executionLogs.clear()
                            statusMessage = "Pairing with ${parsedPair.first}:${parsedPair.second}..."
                            coroutineScope.launch {
                                val res = SnapVmAdbBridge.pairAndEnableAvf(
                                    context = context,
                                    pairHost = parsedPair.first,
                                    pairPort = parsedPair.second,
                                    pairingCode = pairingCodeInput,
                                    connectHost = parsedConnect?.first,
                                    connectPort = parsedConnect?.second,
                                    onProgress = { msg ->
                                        coroutineScope.launch(Dispatchers.Main) {
                                            statusMessage = msg
                                        }
                                    }
                                )
                                executionLogs.clear()
                                executionLogs.addAll(res.outputLog)
                                executionResult = res
                                statusMessage = res.message
                                isExecuting = false
                                refreshStatus()
                                if (res.success) {
                                    Toast.makeText(context, "AVF Permissions Granted!", Toast.LENGTH_SHORT).show()
                                } else if (res.pairedSuccessfully) {
                                    Toast.makeText(context, "Paired! Now tap Grant below.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        enabled = !isExecuting && !liveServiceState.isExecuting,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("adb_bridge_pair_and_enable_btn")
                    ) {
                        if (isExecuting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(statusMessage ?: "Working...", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        } else {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pair & Enable AVF", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // STEP 2: Connect & Grant (Already Paired / Root / TCP 5555)
                val highlightDirectGrant = (savedPairing.isPaired || savedPairing.hasSavedRsaKey) && !status.isFullyEnabled
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (highlightDirectGrant) Color(0x1A10B981)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        )
                        .border(
                            1.dp,
                            if (highlightDirectGrant) Color(0x7710B981) else Color.Transparent,
                            RoundedCornerShape(12.dp)
                        )
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (highlightDirectGrant) {
                            "STEP 2: CONNECT & GRANT (${savedPairing.pairedDeviceLabel} SAVED)"
                        } else {
                            "STEP 2: CONNECT & GRANT (ALREADY PAIRED / ROOT)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (highlightDirectGrant) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (highlightDirectGrant) {
                            "${savedPairing.pairedDeviceLabel} is already saved in Wireless Debugging. Tap Grant below to connect directly without re-pairing."
                        } else {
                            "Uses the main Wireless Debugging 'IP address & Port' (auto-updated via mDNS)."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = connectEndpointInput,
                            onValueChange = { connectEndpointInput = it.trim() },
                            label = { Text("Connect IP:Port", maxLines = 1) },
                            placeholder = {
                                Text(
                                    text = effectiveConnectEndpoint?.let { "Auto (${it.host}:${it.port})" } ?: "Auto or 5555",
                                    maxLines = 1
                                )
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("adb_port_input"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                            )
                        )
                        Button(
                            onClick = {
                                val parsed = SnapVmAdbBridge.parseHostAndPort(connectEndpointInput)
                                    ?: effectiveConnectEndpoint?.let { it.host to it.port }
                                if (parsed != null) {
                                    savedPairing = SnapVmAdbBridge.savePairingDetails(
                                        context = context,
                                        connectEndpoint = "${parsed.first}:${parsed.second}"
                                    )
                                }
                                isExecuting = true
                                executionLogs.clear()
                                statusMessage = "Connecting to ADB..."
                                coroutineScope.launch {
                                    val res = SnapVmAdbBridge.executeOneTapGrant(
                                        context = context,
                                        connectHost = parsed?.first,
                                        customPort = parsed?.second,
                                        onProgress = { msg ->
                                            coroutineScope.launch(Dispatchers.Main) {
                                                statusMessage = msg
                                            }
                                        }
                                    )
                                    executionLogs.clear()
                                    executionLogs.addAll(res.outputLog)
                                    executionResult = res
                                    statusMessage = res.message
                                    isExecuting = false
                                    refreshStatus()
                                    if (res.success) {
                                        Toast.makeText(context, "AVF Permissions Granted!", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            enabled = !isExecuting && !liveServiceState.isExecuting,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (highlightDirectGrant) Color(0xFF10B981) else MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = if (highlightDirectGrant) Color(0xFF03150E) else MaterialTheme.colorScheme.onSecondaryContainer
                            ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("adb_connect_port_btn")
                        ) {
                            Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Grant", fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }

                // Clean 2-Button Quick Actions Row (Open Wireless Settings + Copy PC ADB Command)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { SnapVmAdbBridge.openWirelessDebuggingSettings(context) },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("adb_open_wireless_settings_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Wireless Settings",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val cmd = SnapVmAdbBridge.getFullAdbCommand(context)
                            clipboardManager.setText(AnnotatedString(cmd))
                            Toast.makeText(context, "Copied ADB command to clipboard!", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("adb_copy_full_cmd_btn")
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Copy ADB Cmd",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Result summary & Full Scrollable Execution Log Console with Copy Button
                if (executionResult != null || executionLogs.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0A0F1A))
                            .border(
                                1.dp,
                                when {
                                    executionResult?.success == true -> Color(0x8810B981)
                                    executionResult?.pairedSuccessfully == true -> Color(0x8800E5FF)
                                    executionResult != null -> Color(0x88EF4444)
                                    else -> Color(0x33FFFFFF)
                                },
                                RoundedCornerShape(10.dp)
                            )
                            .padding(10.dp)
                            .testTag("adb_bridge_logs"),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "EXECUTION LOG (${executionLogs.size} lines)",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF00E5FF)
                            )
                            OutlinedButton(
                                onClick = {
                                    val fullLogText = buildString {
                                        executionResult?.let { res ->
                                            appendLine("Method: ${res.method} | Success: ${res.success}")
                                            appendLine("Summary: ${res.message}")
                                        }
                                        executionLogs.forEach { appendLine(it) }
                                    }.trim()
                                    clipboardManager.setText(AnnotatedString(fullLogText))
                                    Toast.makeText(context, "Copied full execution log!", Toast.LENGTH_SHORT).show()
                                },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("adb_bridge_copy_log_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "Copy Execution Log",
                                    tint = Color(0xFF00E5FF),
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Copy Log",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF00E5FF)
                                )
                            }
                        }

                        SelectionContainer {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp, max = 280.dp)
                                    .verticalScroll(logScrollState),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                executionResult?.message?.let { msg ->
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = when {
                                            executionResult?.success == true -> Color(0xFF10B981)
                                            executionResult?.pairedSuccessfully == true -> Color(0xFF38BDF8)
                                            else -> Color(0xFFFCA5A5)
                                        }
                                    )
                                }
                                executionLogs.forEach { line ->
                                    val color = when {
                                        line.contains("GRANTED", ignoreCase = true) || line.contains("SUCCESS", ignoreCase = true) -> Color(0xFF10B981)
                                        line.contains("ERROR", ignoreCase = true) || line.contains("ERR", ignoreCase = true) || line.contains("FAILED", ignoreCase = true) -> Color(0xFFFF6B6B)
                                        line.contains("TLS", ignoreCase = true) || line.contains("SPAKE2", ignoreCase = true) -> Color(0xFF38BDF8)
                                        line.contains("TX", ignoreCase = true) || line.contains("RX", ignoreCase = true) -> Color(0xFFFFD54F)
                                        else -> Color(0xFFCBD5E1)
                                    }
                                    Text(
                                        text = line,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = color
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                        }
                    }
                }

                // Bottom Action: Relaunch VM if granted
                if (status.isFullyEnabled && onRelaunchVm != null) {
                    Button(
                        onClick = {
                            safeDismiss()
                            runCatching { onRelaunchVm() }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("adb_bridge_relaunch_vm_btn")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Relaunch VM with AVF Now", fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun PermissionBadge(granted: Boolean) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (granted) Color(0x3310B981) else Color(0x33EF4444))
            .border(1.dp, if (granted) Color(0xFF10B981) else Color(0xFFEF4444), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(
            text = if (granted) "GRANTED" else "NOT GRANTED",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (granted) Color(0xFF10B981) else Color(0xFFFF6B6B)
        )
    }
}
