package com.ruralerides.snapvm.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.layout.heightIn
import androidx.core.content.ContextCompat
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.QemuPreFlightStatus
import com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine
import com.ruralerides.snapvm.engine.UniversalDeviceProfileEngine
import com.ruralerides.snapvm.ui.components.SnapEcosystemBadgePill
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogo
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogoKind
import com.ruralerides.snapvm.ui.components.SnapLogoBadgeStyle
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow

@Composable
fun WelcomeScreen(
    hostSpecs: HostSystemSpecs,
    preFlightStatus: QemuPreFlightStatus,
    onEnterStudio: (skipNextTime: Boolean) -> Unit,
    onCreateFirstVm: (skipNextTime: Boolean) -> Unit = {},
    onEnterToolsAndSettings: (skipNextTime: Boolean) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var skipNextLaunch by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }

    val requiresNotifPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val requiresBtPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val androidOsGen = remember {
        UniversalDeviceProfileEngine.classifyAndroidOsGeneration(Build.VERSION.SDK_INT)
    }
    val scope = rememberCoroutineScope()
    var readiness by remember {
        mutableStateOf(
            SnapSystemReadinessAndSelfCheckEngine.PermissionReadinessState(
                notificationsReady = true,
                batteryUnrestricted = false,
                microphoneGranted = false,
                bluetoothConnectGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S,
                cameraGranted = false,
                persistedSafTreeCount = 0,
                signal9Safe = true,
                signal9Label = "Checking...",
                arm64ProotAvailable = false,
                pageSizeBytes = 4096L,
                freeStorageBytes = 0L
            )
        )
    }
    var hasAttemptedNotifPrompt by remember { mutableStateOf(false) }
    var permissionNotice by remember { mutableStateOf<String?>(null) }

    fun refreshReadiness() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    SnapSystemReadinessAndSelfCheckEngine.readPermissionReadinessState(context)
                }.getOrNull()
            }
            if (loaded != null) {
                readiness = loaded
            }
        }
    }

    LaunchedEffect(context) {
        refreshReadiness()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                refreshReadiness()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshReadiness()
        if (granted && readiness.notificationsReady) {
            permissionNotice = "Notifications enabled — live VM controls active."
        } else {
            // Because targetSdk=28 on Android 13–17 can silently suppress the runtime prompt,
            // open the app's Notification Settings screen directly when not granted.
            SnapSystemReadinessAndSelfCheckEngine.openNotificationSettingsSafely(context)
            permissionNotice = "Opened Android Notification Settings — enable notifications and return."
        }
    }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshReadiness()
        permissionNotice = if (granted) "Microphone passthrough enabled." else "Microphone denied (optional)."
    }

    val btLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshReadiness()
        permissionNotice = if (granted) "Bluetooth controller/audio access enabled." else "Bluetooth access denied (optional)."
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshReadiness()
        permissionNotice = if (granted) "Hardware Bridge camera access enabled." else "Camera denied (optional)."
    }

    val safTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            refreshReadiness()
            permissionNotice = "Persisted SAF folder added (${readiness.persistedSafTreeCount} total)."
        }
    }

    LaunchedEffect(Unit) {
        visible = true
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val bgColor = MaterialTheme.colorScheme.background

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .testTag("welcome_screen_root")
    ) {
        // Atmospheric radial glow & technical grid backdrop
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primaryColor.copy(alpha = 0.22f), bgColor.copy(alpha = 0f)),
                    center = Offset(size.width * 0.85f, size.height * 0.14f),
                    radius = size.maxDimension * 0.55f
                )
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(secondaryColor.copy(alpha = 0.16f), bgColor.copy(alpha = 0f)),
                    center = Offset(size.width * 0.12f, size.height * 0.82f),
                    radius = size.maxDimension * 0.5f
                )
            )
            val step = 56f
            var x = 0f
            while (x < size.width) {
                drawLine(
                    color = primaryColor.copy(alpha = 0.045f),
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1f
                )
                x += step
            }
            var y = 0f
            while (y < size.height) {
                drawLine(
                    color = primaryColor.copy(alpha = 0.045f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f
                )
                y += step
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = fadeIn() + slideInVertically { -it / 4 }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Hero Brand Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        SnapEcosystemLogo(
                            kind = SnapEcosystemLogoKind.SNAPVM_STUDIO,
                            size = 60.dp,
                            style = SnapLogoBadgeStyle.ROUNDED_BADGE,
                            contentDescription = "SnapVM Studio"
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "SnapVM Studio",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Native ARM64 & x86_64 Virtualization Suite",
                                style = MaterialTheme.typography.bodyMedium,
                                color = secondaryColor,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Architected by Lord Bradley Callison",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Custom-Themed Ecosystem Engine & Distro Badges
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("welcome_ecosystem_logo_strip"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SnapEcosystemLogoKind.coreEngineLogos.forEach { engineLogo ->
                            SnapEcosystemBadgePill(kind = engineLogo)
                        }
                        SnapEcosystemLogoKind.distroOrbitLogos.take(4).forEach { distroLogo ->
                            SnapEcosystemBadgePill(kind = distroLogo)
                        }
                    }

                    // Live Host Silicon & QEMU Engine Readiness Card
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Memory,
                                    contentDescription = null,
                                    tint = primaryColor,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Live Host Silicon & QEMU 11.1.4 Pre-Flight",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            WelcomeMetricRow(
                                label = "Host Device",
                                value = "${hostSpecs.deviceManufacturer} ${hostSpecs.deviceModel} • Android ${hostSpecs.androidRelease} (${androidOsGen.shortBadge})"
                            )
                            WelcomeMetricRow(
                                label = "SoC & CPU",
                                value = "${hostSpecs.socLabel} • ${hostSpecs.cpuCoreCount} Cores • ${hostSpecs.totalRamMb} MB RAM"
                            )
                            WelcomeMetricRow(
                                label = "Display & GPU",
                                value = "${hostSpecs.displayResolutionPx} @ ${hostSpecs.displayRefreshRateHz} Hz • ${hostSpecs.vulkanVersionLabel}"
                            )
                            WelcomeMetricRow(
                                label = "QEMU ELF Pack",
                                value = if (preFlightStatus.installedNativeSoFiles.isNotEmpty()) {
                                    "${preFlightStatus.installedNativeSoFiles.size} ARM64 binaries • ${preFlightStatus.bundledRomCount} BIOS/UEFI/ROM/keymap files"
                                } else {
                                    "Initializing native binaries & firmware pack..."
                                },
                                highlight = preFlightStatus.aarch64BinaryExists
                            )
                            WelcomeMetricRow(
                                label = "3D & Accel",
                                value = "${if (preFlightStatus.virglServerExists) "VirGL 3D READY" else "Software 2D"} • ${preFlightStatus.recommendedAccel}",
                                highlight = preFlightStatus.virglServerExists || preFlightStatus.kvmAccessible
                            )
                        }
                    }

                    // Permissions & Runtime Readiness Card
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, secondaryColor.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Security,
                                    contentDescription = null,
                                    tint = secondaryColor,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "App Permissions & Runtime Readiness",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            permissionNotice?.let { note ->
                                Text(
                                    text = note,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = secondaryColor,
                                    modifier = Modifier.padding(horizontal = 2.dp)
                                )
                            }

                            WelcomePermissionRow(
                                icon = Icons.Default.NotificationsActive,
                                title = "Foreground VM Notifications",
                                detail = if (readiness.notificationsReady) {
                                    "Granted — keeps background VM status & quick Pause/Stop controls active."
                                } else {
                                    "Recommended on Android 13+ so active VMs show live controls."
                                },
                                granted = readiness.notificationsReady,
                                actionLabel = if (!readiness.notificationsReady) "Grant" else null,
                                actionTestTag = "welcome_grant_notif_button",
                                onActionClick = {
                                    val act = context as? Activity
                                    val shouldShowRationale = if (act != null && requiresNotifPermission) {
                                        ActivityCompat.shouldShowRequestPermissionRationale(act, Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        false
                                    }
                                    val permGranted = if (requiresNotifPermission) {
                                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                                    } else {
                                        true
                                    }
                                    when (
                                        SnapSystemReadinessAndSelfCheckEngine.resolveNotificationGrantStep(
                                            sdkInt = Build.VERSION.SDK_INT,
                                            permissionGranted = permGranted,
                                            notificationsEnabled = readiness.notificationsReady,
                                            hasAttemptedRuntimePrompt = hasAttemptedNotifPrompt,
                                            shouldShowRationale = shouldShowRationale
                                        )
                                    ) {
                                        SnapSystemReadinessAndSelfCheckEngine.NotificationGrantStep.ALREADY_GRANTED -> {
                                            refreshReadiness()
                                        }
                                        SnapSystemReadinessAndSelfCheckEngine.NotificationGrantStep.REQUEST_RUNTIME_PERMISSION -> {
                                            hasAttemptedNotifPrompt = true
                                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                        SnapSystemReadinessAndSelfCheckEngine.NotificationGrantStep.OPEN_APP_NOTIFICATION_SETTINGS -> {
                                            SnapSystemReadinessAndSelfCheckEngine.openNotificationSettingsSafely(context)
                                            permissionNotice = "Opened Android Notification Settings — enable notifications and return."
                                        }
                                    }
                                }
                            )

                            WelcomePermissionRow(
                                icon = Icons.Default.BatteryChargingFull,
                                title = "Unrestricted Battery",
                                detail = if (readiness.batteryUnrestricted) {
                                    "Unrestricted — prevents Doze kills during APT installs, Steam & QEMU sessions."
                                } else {
                                    "Optional — exempt SnapVM Studio from battery optimization for long sessions."
                                },
                                granted = readiness.batteryUnrestricted,
                                actionLabel = if (!readiness.batteryUnrestricted) "Open" else null,
                                actionTestTag = "welcome_battery_settings_button",
                                onActionClick = {
                                    SnapSystemReadinessAndSelfCheckEngine.openBatterySettingsSafely(context)
                                    permissionNotice = "Set SnapVM Studio battery mode to Unrestricted."
                                }
                            )

                            WelcomePermissionRow(
                                icon = Icons.Default.FolderOpen,
                                title = "Storage Access Framework (SAF)",
                                detail = "${readiness.persistedSafTreeCount} persisted folder(s) • Zero broad storage permissions.",
                                granted = true,
                                actionLabel = "Add Folder",
                                actionTestTag = "welcome_add_saf_folder_button",
                                onActionClick = {
                                    runCatching { safTreeLauncher.launch(null) }
                                        .onFailure { permissionNotice = "Could not open folder picker: ${it.message}" }
                                }
                            )

                            WelcomePermissionRow(
                                icon = Icons.Default.Mic,
                                title = "Microphone Passthrough (Opt-In)",
                                detail = if (readiness.microphoneGranted) "Granted for PulseAudio/Wine/Linux mic input." else "Optional — enable only if you want guest mic input.",
                                granted = readiness.microphoneGranted,
                                actionLabel = if (!readiness.microphoneGranted) "Allow" else null,
                                actionTestTag = "welcome_grant_mic_button",
                                onActionClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                            )

                            if (requiresBtPermission) {
                                WelcomePermissionRow(
                                    icon = Icons.Default.Bluetooth,
                                    title = "Bluetooth Gamepads & Audio",
                                    detail = if (readiness.bluetoothConnectGranted) "Granted for BT controllers & low-latency audio." else "Optional — enable for Bluetooth gamepad/headset routing.",
                                    granted = readiness.bluetoothConnectGranted,
                                    actionLabel = if (!readiness.bluetoothConnectGranted) "Allow" else null,
                                    actionTestTag = "welcome_grant_bt_button",
                                    onActionClick = { btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) }
                                )
                            }

                            WelcomePermissionRow(
                                icon = Icons.Default.CameraAlt,
                                title = "Camera Bridge (Opt-In)",
                                detail = if (readiness.cameraGranted) "Granted for Android Hardware Bridge camera stream." else "Optional — enable only if using guest camera streaming.",
                                granted = readiness.cameraGranted,
                                actionLabel = if (!readiness.cameraGranted) "Allow" else null,
                                actionTestTag = "welcome_grant_camera_button",
                                onActionClick = { cameraLauncher.launch(Manifest.permission.CAMERA) }
                            )

                            WelcomePermissionRow(
                                icon = Icons.Default.DeveloperBoard,
                                title = "OS Compatibility (Android 9.0 – Latest)",
                                detail = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) • ${androidOsGen.label} — ${androidOsGen.capabilitiesSummary}",
                                granted = Build.VERSION.SDK_INT >= UniversalDeviceProfileEngine.PRIMARY_MIN_ANDROID_API,
                                actionLabel = null,
                                actionTestTag = "welcome_os_compat_row",
                                onActionClick = null
                            )

                            WelcomePermissionRow(
                                icon = if (readiness.signal9Safe) Icons.Default.Verified else Icons.Default.Warning,
                                title = "System Readiness",
                                detail = "Signal 9: ${readiness.signal9Label} • Page: ${readiness.pageSizeBytes}B • PRoot: ${if (readiness.arm64ProotAvailable) "Ready" else "Missing"}",
                                granted = readiness.signal9Safe && readiness.arm64ProotAvailable,
                                actionLabel = null,
                                actionTestTag = "welcome_system_readiness_row",
                                onActionClick = null
                            )
                        }
                    }

                    // Quick Start 3-Step Guide
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, primaryColor.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Quick Start in 3 Easy Steps",
                                style = MaterialTheme.typography.labelLarge,
                                color = primaryColor,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "1. Tap Create Virtual Machine below and pick an OS preset.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "2. Tap 1-Tap Quick Disk (plus optional installer ISO).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "3. Tap Save & Launch to boot your machine.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    // Startup preference toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = skipNextLaunch,
                            onCheckedChange = { skipNextLaunch = it },
                            modifier = Modifier.testTag("welcome_skip_checkbox")
                        )
                        Text(
                            text = "Skip welcome screen on future startups (changeable in Settings)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Primary & Secondary Launch Actions
                    Button(
                        onClick = { onCreateFirstVm(skipNextLaunch) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = secondaryColor,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("welcome_create_vm_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AddCircleOutline,
                            contentDescription = "Create Virtual Machine"
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Create & Launch Virtual Machine",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Button(
                        onClick = { onEnterStudio(skipNextLaunch) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = primaryColor,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("welcome_enter_button")
                    ) {
                        Text(
                            text = "Enter SnapVM Studio",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Enter SnapVM Studio"
                        )
                    }

                    OutlinedButton(
                        onClick = { onEnterToolsAndSettings(skipNextLaunch) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("welcome_tools_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Build,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Open Tools & Settings",
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WelcomeMetricRow(
    label: String,
    value: String,
    highlight: Boolean = false
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (highlight) FontWeight.Bold else FontWeight.Medium,
            color = if (highlight) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun WelcomePermissionRow(
    icon: ImageVector,
    title: String,
    detail: String,
    granted: Boolean,
    actionLabel: String?,
    actionTestTag: String = "welcome_grant_notif_button",
    onActionClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(
                    if (granted) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.primaryContainer
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (granted) Icons.Default.CheckCircle else icon,
                contentDescription = title,
                tint = if (granted) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (actionLabel != null && onActionClick != null) {
            Button(
                onClick = onActionClick,
                shape = RoundedCornerShape(10.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.heightIn(min = 48.dp).testTag(actionTestTag)
            ) {
                Text(actionLabel, maxLines = 1, softWrap = false, fontSize = 12.sp)
            }
        }
    }
}
