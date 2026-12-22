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
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                color = Color(0xF00B1220),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .padding(16.dp)
                    .testTag("snap_qemu_quick_menu")
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(vmName, color = Color(0xFFFBBF24), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("QEMU Dedicated Pool • VNC :${(vncPort - SnapDisplayPortPool.QEMU_VNC_PORT_MIN).coerceAtLeast(0)} ($vncPort)", color = Color(0xFF94A3B8), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            Text(
                                "Active ${SnapEndgameSuiteEngine.formatDurationMmSs(freezeState.effectivePlaytimeMs(System.currentTimeMillis()))} • Audio ${if (freezeState.audioReady) "Ready" else "Standby"} • Pad #${freezeState.controllerReconnectCount}",
                                color = Color(0xFFFDE68A), fontSize = 10.sp, fontFamily = FontFamily.Monospace
                            )
                        }
                        IconButton(onClick = { quickMenuOpen = false }) {
                            Icon(Icons.Default.Close, contentDescription = "Close Menu", tint = Color(0xFFE2E8F0))
                        }
                    }

                    SnapMultiSessionSwitcherStrip(
                        currentSessionKey = "QEMU:$vmId",
                        onSelectSession = {
                            quickMenuOpen = false
                            onSelectSession(it)
                        }
                    )

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { quickMenuOpen = false; onSendCtrlAltDel() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.Keyboard, contentDescription = "Ctrl+Alt+Del", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Ctrl+Alt+Del", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; onSendAltTab() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Alt+Tab", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; onHotSwapIso() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.Album, contentDescription = "Hot-Swap ISO", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Hot-Swap ISO", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; onSnapshotQcow2() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.CameraAlt, contentDescription = "Snapshot QCOW2", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Snapshot", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; onRestoreSnapshot() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Restore Snap", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; onOpenQmpMonitor() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.Terminal, contentDescription = "QMP Monitor", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("QMP Monitor", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { floppyPicker.launch(arrayOf("*/*")) }, modifier = Modifier.heightIn(min = 48.dp).testTag("qemu_hot_swap_floppy_btn")) {
                            Icon(Icons.Default.Album, contentDescription = "Hot-Swap Floppy", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (lastFloppyPath.isBlank()) "Floppy .img" else "Floppy Ready", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; showRadialWheel = true; haptics.performKeyClick() }, modifier = Modifier.heightIn(min = 48.dp).testTag("qemu_radial_wheel_btn")) {
                            Text("Radial Wheel", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { showParamNotebook = true }, modifier = Modifier.heightIn(min = 48.dp).testTag("qemu_param_notebook_btn")) {
                            Icon(Icons.Default.EditNote, contentDescription = "Param Notebook", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Param Notebook", fontSize = 12.sp)
                        }
                        SnapAdvancedLogsBadgeButton(
                            scope = SnapLinuxContainerLogStore.TargetScope.QEMU,
                            ownerId = vmId,
                            onClick = { showAdvancedLogs = true }
                        )
                        FilterChip(
                            selected = capturePhysicalMouse,
                            onClick = {
                                val next = !capturePhysicalMouse
                                capturePhysicalMouse = next
                                if (!next) qemuCaptureHostRef?.captureController?.releaseCapture()
                            },
                            label = {
                                Text(
                                    if (capturePhysicalMouse) "Capture Mouse: ON" else "Capture Mouse: OFF",
                                    fontSize = 11.sp
                                )
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("qemu_capture_physical_mouse_chip")
                        )
                        FilterChip(
                            selected = autoPauseOnBackground,
                            onClick = { autoPauseOnBackground = !autoPauseOnBackground },
                            label = {
                                Text(
                                    if (autoPauseOnBackground) "Auto-Pause BG: ON" else "Auto-Pause BG: OFF",
                                    fontSize = 11.sp
                                )
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("qemu_auto_pause_bg_chip")
                        )
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SnapInputAndDisplayShaderEngine.UpscalerMode.entries.forEach { m ->
                            FilterChip(
                                selected = upscalerMode == m,
                                onClick = { upscalerMode = m },
                                label = { Text(m.label, fontSize = 10.sp) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SnapInputAndDisplayShaderEngine.FPS_CAP_PRESETS.forEach { (cap, label) ->
                            FilterChip(
                                selected = fpsCap == cap,
                                onClick = { fpsCap = cap },
                                label = { Text(label, fontSize = 10.sp) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("qemu_fps_cap_$cap")
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Brightness", color = Color(0xFF94A3B8), fontSize = 11.sp, modifier = Modifier.width(68.dp))
                        Slider(
                            value = brightness,
                            onValueChange = { brightness = it },
                            valueRange = 0.3f..1.0f,
                            modifier = Modifier.weight(1f)
                        )
                        Text("${(brightness * 100).toInt()}%", color = Color(0xFFE2E8F0), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }

                    SnapPerEngineAudioMixerCard()

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { quickMenuOpen = false; onBack() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Leave Viewer", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Minimize", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; onAcpiShutdown() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.PowerSettingsNew, contentDescription = "ACPI Shutdown", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("ACPI", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { quickMenuOpen = false; onResetVm() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.RestartAlt, contentDescription = "Reset VM", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Reset", fontSize = 12.sp)
                        }
                        Button(
                            onClick = { quickMenuOpen = false; onForceOff() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) {
                            Icon(Icons.Default.StopCircle, contentDescription = "Force Off", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Force Off", fontSize = 12.sp)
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
