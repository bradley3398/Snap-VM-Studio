package com.ruralerides.snapvm.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dangerous
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.TrackChanges
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ruralerides.snapvm.engine.HardwarePointerCaptureCallbacks
import com.ruralerides.snapvm.engine.PointerCaptureHostView
import com.ruralerides.snapvm.engine.QmpClient
import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.SnapEndgameSuiteEngine
import com.ruralerides.snapvm.engine.SnapInputAndDisplayShaderEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore
import com.ruralerides.snapvm.engine.TactileHapticsEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.ruralerides.snapvm.ui.components.PointerCaptureHintPill
import com.ruralerides.snapvm.ui.components.PointerCaptureOverlayLayer
import com.ruralerides.snapvm.ui.components.SnapAdvancedLogsBadgeButton
import com.ruralerides.snapvm.ui.components.SnapAdvancedLogsSheet
import com.ruralerides.snapvm.ui.components.SnapMultiSessionSwitcherStrip
import com.ruralerides.snapvm.ui.components.SnapPerEngineAudioMixerCard

/**
 * Dedicated QEMU VM Pure Fullscreen Viewer Shell (`VNC 5900–5909` isolated pool).
 *
 * Wraps the QEMU framebuffer surface independently from Wine (`:1–:9`) and SnapLinux (`:10–:19`)
 * with its own QEMU-specific Quick Menu (`Ctrl+Alt+Del`, `Alt+Tab`, Hot-Swap CD/ISO,
 * Live QCOW2 Snapshot/Restore, QMP/HMP Monitor, `ACPI Shutdown / Reset / Force Off`,
 * VM Advanced Logs, Audio Mixer, and Multi-Session Switcher).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapQemuVmViewer(
    vmId: String,
    vmName: String,
    vncPort: Int,
    onSendCtrlAltDel: () -> Unit,
    onSendAltTab: () -> Unit,
    onHotSwapIso: () -> Unit,
    onHotSwapCustomDriverIso: () -> Unit = {},
    onSnapshotQcow2: () -> Unit,
    onRestoreSnapshot: () -> Unit,
    onOpenQmpMonitor: () -> Unit,
    onAcpiShutdown: () -> Unit,
    onResetVm: () -> Unit,
    onForceOff: () -> Unit,
    onAskSnapAi: (String) -> Unit = {},
    onSelectSession: (SnapDisplayPortPool.ActiveSessionEntry) -> Unit = {},
    getFramebufferSize: () -> Pair<Int, Int> = { 1280 to 720 },
    pointerSensitivity: Float = 1.0f,
    onCapturedMouseMove: (clampedX: Int, clampedY: Int, primaryButtonMask: Int) -> Unit = { _, _, _ -> },
    onCapturedMouseButton: (x11Button: Int, pressed: Boolean, clampedX: Int, clampedY: Int, primaryButtonMask: Int) -> Unit = { _, _, _, _, _ -> },
    onCapturedMouseScroll: (verticalSteps: Int, horizontalSteps: Int, clampedX: Int, clampedY: Int) -> Unit = { _, _, _, _ -> },
    onReleaseAllCapturedButtons: (clampedX: Int, clampedY: Int) -> Unit = { _, _ -> },
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val haptics = remember(context) { TactileHapticsEngine(context) }
    var freezeState by remember(vmId) { mutableStateOf(SnapEndgameSuiteEngine.ViewerFreezeState()) }
    var autoPauseOnBackground by remember(vmId) { mutableStateOf(true) }
    val qmpClient = remember { QmpClient() }

    DisposableEffect(lifecycleOwner, vmId, autoPauseOnBackground) {
        fun resolveActiveQmpSocketPath(): String? {
            val candidates = listOf(
                File(context.cacheDir, "vm_runtime/qmp_vm_${vmId}.sock"),
                File(context.filesDir, "vm_runtime/qmp_vm_${vmId}.sock"),
                File(context.filesDir, "sockets/qemu_vm_${vmId}/qmp.sock"),
                File(context.filesDir, "vm_sockets/${vmId}.qmp")
            )
            return candidates.firstOrNull { it.exists() }?.absolutePath
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (autoPauseOnBackground) {
                        freezeState = freezeState.onEnterBackground(System.currentTimeMillis())
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    resolveActiveQmpSocketPath()?.let { qmpClient.pauseVm(it) }
                                }
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (freezeState.isPausedByLifecycle) {
                        scope.launch {
                            val pulseOk = withContext(Dispatchers.IO) {
                                runCatching {
                                    resolveActiveQmpSocketPath()?.let { qmpClient.resumeVm(it) }
                                }
                                SnapEndgameSuiteEngine.isPulseAudioReachable()
                            }
                            freezeState = freezeState.onResumeForeground(
                                nowMs = System.currentTimeMillis(),
                                pulseEndpointReachable = pulseOk,
                                rebindController = true
                            )
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var quickMenuOpen by remember { mutableStateOf(false) }
    var showAdvancedLogs by remember { mutableStateOf(false) }
    var showParamNotebook by remember { mutableStateOf(false) }
    var showRadialWheel by remember { mutableStateOf(false) }
    var capturePhysicalMouse by remember { mutableStateOf(true) }
    var isMouseCaptured by remember { mutableStateOf(false) }
    var qemuCaptureHostRef by remember { mutableStateOf<PointerCaptureHostView?>(null) }
    var upscalerMode by remember { mutableStateOf(SnapInputAndDisplayShaderEngine.UpscalerMode.NATIVE_1_1) }
    var fpsCap by remember { mutableIntStateOf(60) }
    var brightness by remember { mutableFloatStateOf(1.0f) }
    var notebookArgs by remember(vmId) {
        mutableStateOf(SnapInputAndDisplayShaderEngine.loadQemuParamNotebook(context.filesDir, vmId).rawExtraArgs)
    }
    var lastFloppyPath by remember(vmId) {
        mutableStateOf(SnapInputAndDisplayShaderEngine.loadQemuParamNotebook(context.filesDir, vmId).lastFloppyPath)
    }
    val floppyPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val dest = java.io.File(context.filesDir, "vm_disks/floppy_${vmId}.img").apply { parentFile?.mkdirs() }
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { inp ->
                    dest.outputStream().use { out -> inp.copyTo(out) }
                }
            }.onSuccess {
                lastFloppyPath = dest.absolutePath
                val cur = SnapInputAndDisplayShaderEngine.loadQemuParamNotebook(context.filesDir, vmId)
                SnapInputAndDisplayShaderEngine.saveQemuParamNotebook(context.filesDir, cur.copy(lastFloppyPath = dest.absolutePath))
                haptics.performKeyClick()
            }
        }
    }

    BackHandler {
        when {
            isMouseCaptured -> {
                qemuCaptureHostRef?.captureController?.releaseCapture()
                isMouseCaptured = false
            }
            showParamNotebook -> showParamNotebook = false
            showAdvancedLogs -> showAdvancedLogs = false
            else -> quickMenuOpen = !quickMenuOpen
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("snap_qemu_vm_viewer")
    ) {
        content()
        val curGetFbSize by rememberUpdatedState(getFramebufferSize)
        val curOnMove by rememberUpdatedState(onCapturedMouseMove)
        val curOnButton by rememberUpdatedState(onCapturedMouseButton)
        val curOnScroll by rememberUpdatedState(onCapturedMouseScroll)
        val curOnReleaseAll by rememberUpdatedState(onReleaseAllCapturedButtons)
        val qemuCaptureCallbacks = remember {
            object : HardwarePointerCaptureCallbacks {
                override fun getFramebufferSize(): Pair<Int, Int> {
                    val (w, h) = curGetFbSize()
                    return w.coerceAtLeast(1) to h.coerceAtLeast(1)
                }

                override fun onRelativeMove(
                    clampedX: Int,
                    clampedY: Int,
                    scaledDx: Float,
                    scaledDy: Float,
                    primaryButtonMask: Int
                ) {
                    curOnMove(clampedX, clampedY, primaryButtonMask)
                }

                override fun onButton(
                    x11Button: Int,
                    pressed: Boolean,
                    clampedX: Int,
                    clampedY: Int,
                    primaryButtonMask: Int
                ) {
                    curOnButton(x11Button, pressed, clampedX, clampedY, primaryButtonMask)
                }

                override fun onScroll(
                    verticalSteps: Int,
                    horizontalSteps: Int,
                    clampedX: Int,
                    clampedY: Int
                ) {
                    curOnScroll(verticalSteps, horizontalSteps, clampedX, clampedY)
                }

                override fun onReleaseAllButtons(
                    releasedButtons: List<Int>,
                    clampedX: Int,
                    clampedY: Int
                ) {
                    curOnReleaseAll(clampedX, clampedY)
                }

                override fun onCaptureStateChanged(captured: Boolean) {
                    isMouseCaptured = captured
                }
            }
        }
        PointerCaptureOverlayLayer(
            captureEnabled = capturePhysicalMouse,
            sensitivity = pointerSensitivity,
            callbacks = qemuCaptureCallbacks,
            onHostViewReady = { host -> qemuCaptureHostRef = host },
            modifier = Modifier.fillMaxSize(),
            testTag = "qemu_pointer_capture_overlay"
        )
        PointerCaptureHintPill(
            isCaptured = isMouseCaptured,
            accentColor = Color(0xFFFBBF24),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp),
            testTag = "qemu_pointer_capture_hint_pill"
        )
        if (upscalerMode == SnapInputAndDisplayShaderEngine.UpscalerMode.RETRO_CRT_SCANLINES) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                var y = 0f
                while (y < size.height) {
                    drawLine(
                        color = Color(0x33000000),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.5f
                    )
                    y += 4f
                }
            }
        }
        if (brightness < 0.99f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = (1f - brightness).coerceIn(0f, 0.72f)))
            )
        }

        AnimatedVisibility(
            visible = quickMenuOpen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { quickMenuOpen = false }
                    )
                    .safeDrawingPadding()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = Color(0xFF0C121E),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.55f)),
                    shadowElevation = 12.dp,
                    modifier = Modifier
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .testTag("snap_qemu_quick_menu")
                ) {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .semantics { isTraversalGroup = true }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Pinned header — close button stays visible on every screen width
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = vmName,
                                    color = Color(0xFFFBBF24),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "QEMU • VNC :${(vncPort - SnapDisplayPortPool.QEMU_VNC_PORT_MIN).coerceAtLeast(0)} ($vncPort) • Active ${SnapEndgameSuiteEngine.formatDurationMmSs(freezeState.effectivePlaytimeMs(System.currentTimeMillis()))}",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Audio ${if (freezeState.audioReady) "Ready" else "Standby"} • Pad #${freezeState.controllerReconnectCount}",
                                    color = Color(0xFFFDE68A),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { quickMenuOpen = false },
                                modifier = Modifier.testTag("qemu_quick_menu_close_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close Menu",
                                    tint = Color(0xFFE2E8F0)
                                )
                            }
                        }

                        HorizontalDivider(color = Color(0xFF1E293B))

                        // Unified non-nested middle body inside the outer scrollable card so every
                        // quick-menu action (including qemu_force_kill_btn) shares one scrollable ancestor
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SnapMultiSessionSwitcherStrip(
                                currentSessionKey = "QEMU:$vmId",
                                onSelectSession = {
                                    quickMenuOpen = false
                                    onSelectSession(it)
                                }
                            )

                            QemuMenuSectionLabel("Keys & Media")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QemuMenuActionButton(
                                    label = "Ctrl+Alt+Del",
                                    icon = Icons.Default.Keyboard,
                                    onClick = { quickMenuOpen = false; onSendCtrlAltDel() },
                                    modifier = Modifier.weight(1f)
                                )
                                QemuMenuActionButton(
                                    label = "Alt+Tab",
                                    icon = Icons.Default.Keyboard,
                                    onClick = { quickMenuOpen = false; onSendAltTab() },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QemuMenuActionButton(
                                    label = "Snapshot",
                                    icon = Icons.Default.CameraAlt,
                                    onClick = { quickMenuOpen = false; onSnapshotQcow2() },
                                    modifier = Modifier.weight(1f)
                                )
                                QemuMenuActionButton(
                                    label = "Restore Snap",
                                    icon = Icons.Default.Restore,
                                    onClick = { quickMenuOpen = false; onRestoreSnapshot() },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QemuMenuActionButton(
                                    label = "Hot-Swap ISO",
                                    icon = Icons.Default.Album,
                                    onClick = { quickMenuOpen = false; onHotSwapIso() },
                                    modifier = Modifier.weight(1f)
                                )
                                QemuMenuActionButton(
                                    label = if (lastFloppyPath.isBlank()) "Floppy .img" else "Floppy Ready",
                                    icon = Icons.Default.Album,
                                    onClick = { floppyPicker.launch(arrayOf("*/*")) },
                                    modifier = Modifier.weight(1f).testTag("qemu_hot_swap_floppy_btn")
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QemuMenuActionButton(
                                    label = "Driver ISO (cdrom1)",
                                    icon = Icons.Default.Album,
                                    onClick = { quickMenuOpen = false; onHotSwapCustomDriverIso() },
                                    modifier = Modifier.weight(1f).testTag("qemu_hot_swap_custom_driver_iso_btn")
                                )
                            }

                            QemuMenuSectionLabel("Tools & Diagnostics")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QemuMenuActionButton(
                                    label = "QMP Monitor",
                                    icon = Icons.Default.Terminal,
                                    onClick = { quickMenuOpen = false; onOpenQmpMonitor() },
                                    modifier = Modifier.weight(1f)
                                )
                                QemuMenuActionButton(
                                    label = "Param Notebook",
                                    icon = Icons.Default.EditNote,
                                    onClick = { showParamNotebook = true },
                                    modifier = Modifier.weight(1f).testTag("qemu_param_notebook_btn")
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                QemuMenuActionButton(
                                    label = "Radial Wheel",
                                    icon = Icons.Default.TrackChanges,
                                    onClick = {
                                        quickMenuOpen = false
                                        showRadialWheel = true
                                        haptics.performKeyClick()
                                    },
                                    modifier = Modifier.weight(1f).testTag("qemu_radial_wheel_btn")
                                )
                                SnapAdvancedLogsBadgeButton(
                                    scope = SnapLinuxContainerLogStore.TargetScope.QEMU,
                                    ownerId = vmId,
                                    onClick = { showAdvancedLogs = true },
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            QemuMenuSectionLabel("Input & Display")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = capturePhysicalMouse,
                                    onClick = {
                                        val next = !capturePhysicalMouse
                                        capturePhysicalMouse = next
                                        if (!next) qemuCaptureHostRef?.captureController?.releaseCapture()
                                    },
                                    label = {
                                        Text(
                                            text = if (capturePhysicalMouse) "Mouse Capture: ON" else "Mouse Capture: OFF",
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF065F46),
                                        selectedLabelColor = Color(0xFFECFDF5),
                                        containerColor = Color(0xFF131C2E),
                                        labelColor = Color(0xFFCBD5E1)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("qemu_capture_physical_mouse_chip")
                                )
                                FilterChip(
                                    selected = autoPauseOnBackground,
                                    onClick = { autoPauseOnBackground = !autoPauseOnBackground },
                                    label = {
                                        Text(
                                            text = if (autoPauseOnBackground) "Auto-Pause: ON" else "Auto-Pause: OFF",
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF065F46),
                                        selectedLabelColor = Color(0xFFECFDF5),
                                        containerColor = Color(0xFF131C2E),
                                        labelColor = Color(0xFFCBD5E1)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("qemu_auto_pause_bg_chip")
                                )
                            }

                            SnapInputAndDisplayShaderEngine.UpscalerMode.entries.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    pair.forEach { m ->
                                        FilterChip(
                                            selected = upscalerMode == m,
                                            onClick = { upscalerMode = m },
                                            label = {
                                                Text(
                                                    text = m.label,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = Color(0xFF0E7490),
                                                selectedLabelColor = Color(0xFFECFEFF),
                                                containerColor = Color(0xFF131C2E),
                                                labelColor = Color(0xFFCBD5E1)
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                        )
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SnapInputAndDisplayShaderEngine.FPS_CAP_PRESETS.forEach { (cap, label) ->
                                    FilterChip(
                                        selected = fpsCap == cap,
                                        onClick = { fpsCap = cap },
                                        label = {
                                            Text(
                                                text = label,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = Color(0xFF065F46),
                                            selectedLabelColor = Color(0xFFECFDF5),
                                            containerColor = Color(0xFF131C2E),
                                            labelColor = Color(0xFFCBD5E1)
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("qemu_fps_cap_$cap")
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Brightness6,
                                    contentDescription = "Brightness",
                                    tint = Color(0xFFFBBF24),
                                    modifier = Modifier.size(18.dp)
                                )
                                Slider(
                                    value = brightness,
                                    onValueChange = { brightness = it },
                                    valueRange = 0.3f..1.0f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color(0xFFFBBF24),
                                        activeTrackColor = Color(0xFFF59E0B)
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${(brightness * 100).toInt()}%",
                                    color = Color(0xFFE2E8F0),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.width(38.dp)
                                )
                            }

                            SnapPerEngineAudioMixerCard()
                        }

                        HorizontalDivider(color = Color(0xFF1E293B))

                        // Pinned power bar — always accessible without scrolling
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { quickMenuOpen = false; onBack() },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    border = BorderStroke(1.dp, Color(0xFF334155))
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Minimize Viewer", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Minimize", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = { quickMenuOpen = false; onAcpiShutdown() },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    border = BorderStroke(1.dp, Color(0xFF334155))
                                ) {
                                    Icon(Icons.Default.PowerSettingsNew, contentDescription = "ACPI Shutdown", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("ACPI", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = { quickMenuOpen = false; onResetVm() },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    border = BorderStroke(1.dp, Color(0xFF334155))
                                ) {
                                    Icon(Icons.Default.RestartAlt, contentDescription = "Reset VM", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Reset", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Button(
                                onClick = { quickMenuOpen = false; onForceOff() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFFDC2626),
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("qemu_force_kill_btn"),
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) {
                                Icon(Icons.Default.Dangerous, contentDescription = "Force Kill VM", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Force Kill VM", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        if (showParamNotebook) {
            AlertDialog(
                onDismissRequest = { showParamNotebook = false },
                title = { Text("QEMU Param Notebook ($vmName)") },
                text = {
                    OutlinedTextField(
                        value = notebookArgs,
                        onValueChange = { notebookArgs = it },
                        label = { Text("Extra Raw QEMU CLI Flags") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth().testTag("qemu_param_notebook_input")
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        SnapInputAndDisplayShaderEngine.saveQemuParamNotebook(
                            context.filesDir,
                            SnapInputAndDisplayShaderEngine.QemuParamNotebook(
                                vmId = vmId,
                                rawExtraArgs = notebookArgs
                            )
                        )
                        showParamNotebook = false
                    }) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = { showParamNotebook = false }) { Text("Cancel") }
                }
            )
        }

        if (showRadialWheel) {
            AlertDialog(
                onDismissRequest = { showRadialWheel = false },
                title = { Text("Quick Radial Wheel (8-Slot)") },
                text = {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val qemuSlots = SnapInputAndDisplayShaderEngine.DEFAULT_RADIAL_WHEEL.filter {
                            it.commandOrKey in setOf("F5", "F9", "ALT_TAB", "UPSCALER_CAS", "AUDIO_MUTE")
                        }
                        qemuSlots.forEach { slot ->
                            OutlinedButton(
                                onClick = {
                                    haptics.performGamepadTrigger(heavy = false)
                                    showRadialWheel = false
                                    when (slot.commandOrKey) {
                                        "F5" -> onSnapshotQcow2()
                                        "F9" -> onRestoreSnapshot()
                                        "ALT_TAB" -> onSendAltTab()
                                        "AUDIO_MUTE" -> {
                                            val curMuted = com.ruralerides.snapvm.engine.WineAudioBridgeServer.mixerState.value.qemuMuted
                                            com.ruralerides.snapvm.engine.WineAudioBridgeServer.setEngineMuted(SnapDisplayPortPool.EngineKind.QEMU, !curMuted)
                                        }
                                        "UPSCALER_CAS" -> {
                                            upscalerMode = if (upscalerMode == SnapInputAndDisplayShaderEngine.UpscalerMode.CAS_SHARP) {
                                                SnapInputAndDisplayShaderEngine.UpscalerMode.NATIVE_1_1
                                            } else {
                                                SnapInputAndDisplayShaderEngine.UpscalerMode.CAS_SHARP
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text(slot.label, fontSize = 11.sp) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showRadialWheel = false }) { Text("Close") } }
            )
        }

        if (showAdvancedLogs) {
            SnapAdvancedLogsSheet(
                scope = SnapLinuxContainerLogStore.TargetScope.QEMU,
                ownerId = vmId,
                displayTitle = vmName,
                onDismiss = { showAdvancedLogs = false },
                onAskSnapAi = onAskSnapAi
            )
        }
    }
}

@Composable
private fun QemuMenuSectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        color = Color(0xFF64748B),
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(top = 2.dp)
    )
}

@Composable
private fun QemuMenuActionButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Color(0xFF283548)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color(0xFF131C2E),
            contentColor = Color(0xFFE2E8F0)
        ),
        contentPadding = PaddingValues(horizontal = 10.dp),
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = Color(0xFF38BDF8),
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
