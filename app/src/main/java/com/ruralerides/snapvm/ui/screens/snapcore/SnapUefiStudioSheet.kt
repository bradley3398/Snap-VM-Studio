package com.ruralerides.snapvm.ui.screens.snapcore

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FilterVintage
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ruralerides.snapvm.engine.SnapCoreDisplayShader
import com.ruralerides.snapvm.engine.SnapCoreDriveSlot
import com.ruralerides.snapvm.engine.SnapDriversHardwareSpec
import com.ruralerides.snapvm.engine.SnapGpuDriverProfile
import com.ruralerides.snapvm.engine.SnapGpuLoadedDriverState
import com.ruralerides.snapvm.engine.SnapUefiPhase
import com.ruralerides.snapvm.engine.VirtualFatFileEntry
import com.ruralerides.snapvm.viewmodel.VmManagerViewModel
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private enum class StudioDrawerTab(val label: String) {
    DOCK("Dock"),
    DRIVERS("SnapDrivers"),
    DEBUG("Debug"),
    MEDIA_FAT("Media/FAT"),
    SNAPS("Snaps"),
    ASM("ASM"),
    COM_LAN("COM1/LAN"),
    VMS("VMs")
}

/**
 * Fullscreen SnapCore Hyper-Engine + SnapUEFI v1.0 + SnapDrivers Studio modal hosting:
 * - Top Toolbar (Active VM Profile, Enter UEFI, Turbo/MIPS, Shaders, PNG Screenshot, MP4 Rec, Mute, Close)
 * - Live Hardware Bus Activity LED Bar (HDD, FDD, COM1, NET, AUDIO, IRQ0, IRQ1, RM16/PM32, A20)
 * - Live Display Viewport (POST Splash w/ App Icon & Bradley Callison branding, F12 Boot Menu,
 *   5-Tab Graphical UEFI Setup, Live Framebuffer with Display Shaders, Touchpad Virtual Cursor,
 *   and Aero Glass Compositor Mode unlocked by mounting & loading SnapDrivers.iso!)
 * - 8 Workstation & Pro Drawers (Dock, SnapDrivers, Debug, Media/FAT, Snaps, ASM, COM1/LAN, VMs)
 */
@Composable
fun SnapUefiStudioSheet(
    viewModel: VmManagerViewModel,
    onDismiss: () -> Unit
) {
    val uefiState by viewModel.snapUefiState.collectAsStateWithLifecycle()
    val framebuffer by viewModel.snapCoreFramebuffer.collectAsStateWithLifecycle()
    val registers by viewModel.snapCoreRegisters.collectAsStateWithLifecycle()
    val telemetry by viewModel.snapCoreTelemetry.collectAsStateWithLifecycle()
    val breakpoints by viewModel.snapCoreBreakpoints.collectAsStateWithLifecycle()
    val ramRevision by viewModel.snapCoreRamRevision.collectAsStateWithLifecycle()
    val speakerMuted by viewModel.snapCoreSpeakerMuted.collectAsStateWithLifecycle()
    val speakerFreqHz by viewModel.snapCoreSpeakerFreqHz.collectAsStateWithLifecycle()
    val mediaSlots by viewModel.snapCoreMediaSlots.collectAsStateWithLifecycle()
    val snapshots by viewModel.snapCoreSnapshots.collectAsStateWithLifecycle()
    val profiles by viewModel.snapCoreProfiles.collectAsStateWithLifecycle()
    val activeProfileId by viewModel.snapCoreActiveProfileId.collectAsStateWithLifecycle()
    val sharedFiles by viewModel.snapCoreSharedFiles.collectAsStateWithLifecycle()
    val lanPackets by viewModel.snapCoreLanPackets.collectAsStateWithLifecycle()
    val lanRxCount by viewModel.snapCoreLanRxCount.collectAsStateWithLifecycle()
    val lanTxCount by viewModel.snapCoreLanTxCount.collectAsStateWithLifecycle()
    val lastHttpFetch by viewModel.snapCoreLastHttpFetch.collectAsStateWithLifecycle()
    val displayShader by viewModel.snapCoreDisplayShader.collectAsStateWithLifecycle()
    val rangeStatus by viewModel.snapCoreRangeStreamStatus.collectAsStateWithLifecycle()
    val driversValidation by viewModel.snapDriversValidation.collectAsStateWithLifecycle()
    val driversIsoResult by viewModel.snapDriversIsoResult.collectAsStateWithLifecycle()
    val gpuDriverState by viewModel.snapGpuDriverState.collectAsStateWithLifecycle()
    val driverSourceFiles by viewModel.snapDriverSourceFilesFlow.collectAsStateWithLifecycle()
    val gpuDriverProfile by viewModel.snapGpuDriverProfile.collectAsStateWithLifecycle()
    val pciDevices by viewModel.snapPciDevices.collectAsStateWithLifecycle()
    val pciTraceLog by viewModel.snapPciTraceLog.collectAsStateWithLifecycle()
    val guestAgentState by viewModel.snapGuestAgentState.collectAsStateWithLifecycle()
    val tpm2State by viewModel.snapTpm2State.collectAsStateWithLifecycle()
    val secureBootState by viewModel.snapSecureBootState.collectAsStateWithLifecycle()
    val nvmeMetrics by viewModel.snapNvmeMetrics.collectAsStateWithLifecycle()
    val win11Readiness by viewModel.snapWin11Readiness.collectAsStateWithLifecycle()
    val accelHostCaps by viewModel.snapAccelHostCaps.collectAsStateWithLifecycle()
    val accelBackend by viewModel.snapAccelBackend.collectAsStateWithLifecycle()
    val jitTelemetry by viewModel.snapJitTelemetry.collectAsStateWithLifecycle()
    val smpCores by viewModel.snapSmpCores.collectAsStateWithLifecycle()

    var activeDrawer by remember { mutableStateOf(StudioDrawerTab.DOCK) }
    var touchpadEnabled by remember { mutableStateOf(false) }
    var cursorNormX by remember { mutableFloatStateOf(0.5f) }
    var cursorNormY by remember { mutableFloatStateOf(0.5f) }
    var ledTickMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            ledTickMs = System.currentTimeMillis()
            delay(180L)
        }
    }

    // SAF Pickers & Exporters
    var pendingMountSlot by remember { mutableStateOf(SnapCoreDriveSlot.HD0) }
    val mountMediaLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.mountSnapCoreMediaFromUri(pendingMountSlot, uri, bootImmediately = false)
    }

    val addFatFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.addHostFileToSharedFatQueue(uri)
    }

    var pendingExtractFat by remember { mutableStateOf<Pair<SnapCoreDriveSlot, VirtualFatFileEntry>?>(null) }
    val extractFatLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val req = pendingExtractFat
        if (uri != null && req != null) {
            viewModel.extractFatFileToUri(req.first, req.second, uri)
        }
        pendingExtractFat = null
    }

    var pendingExportSnapId by remember { mutableStateOf<String?>(null) }
    val exportSnapLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val id = pendingExportSnapId
        if (uri != null && id != null) viewModel.exportSnapCoreSnapshotToUri(id, uri)
        pendingExportSnapId = null
    }
    val importSnapLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importSnapCoreSnapshotFromUri(uri)
    }

    var pendingExportProfileId by remember { mutableStateOf<String?>(null) }
    val exportProfileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val id = pendingExportProfileId
        if (uri != null && id != null) viewModel.exportSnapCoreProfileToUri(id, uri)
        pendingExportProfileId = null
    }
    val importProfileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importSnapCoreProfileFromUri(uri)
    }

    val exportTraceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) viewModel.exportSnapCoreOpcodeTraceToUri(uri)
    }

    val exportDriversIsoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) viewModel.exportSnapDriversIsoToUri(uri)
    }

    val exportWdkZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.exportCloudWdkRepoZipToUri(uri)
    }

    val exportAvfJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.exportNativeAvfConfigToUri(uri)
    }
    val exportWhpxBatLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) viewModel.exportWin11WhpxLauncherToUri(uri)
    }
    val exportKvmShLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-shellscript")) { uri ->
        if (uri != null) viewModel.exportWin11KvmLauncherToUri(uri)
    }

    val activeProfile = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.firstOrNull()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler { onDismiss() }

        Surface(
            color = Color(0xFF070D19),
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .testTag("snapcore_uefi_studio_root")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // 1. Top Studio Toolbar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF0E1729))
                        .border(1.dp, Color(0xFF22304A), RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SnapCore + SnapUEFI • ${activeProfile?.name ?: "Lab"}",
                            color = Color(0xFFF1F5F9),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "%.2f MIPS • %d FPS • %s",
                                telemetry.mips,
                                telemetry.fps,
                                if (gpuDriverState.aeroGlassEnabled) "SnapGPU Aero Glass" else telemetry.videoModeLabel
                            ),
                            color = Color(0xFF38BDF8),
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Quick Enter UEFI Button
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF1D4ED8))
                            .clickable { viewModel.snapUefiController.enterUefiSetup() }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("toolbar_enter_uefi_button")
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Settings, contentDescription = "Enter SnapUEFI", tint = Color.White, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("UEFI", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    // Turbo Fast-Loop toggle
                    IconButton(
                        onClick = { viewModel.snapCoreX86Runtime.toggleTurboFastLoop() },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("toolbar_turbo_toggle_button")
                    ) {
                        Icon(
                            Icons.Default.Speed,
                            contentDescription = "Toggle Turbo Fast-Loop",
                            tint = if (telemetry.turboFastLoopEnabled) Color(0xFFFBBF24) else Color(0xFF94A3B8),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Display Shader cycle
                    IconButton(
                        onClick = {
                            val vals = SnapCoreDisplayShader.entries
                            val next = vals[(vals.indexOf(displayShader) + 1) % vals.size]
                            viewModel.setSnapCoreDisplayShader(next)
                        },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("toolbar_shader_cycle_button")
                    ) {
                        Icon(
                            Icons.Default.FilterVintage,
                            contentDescription = "Cycle Display Shader (${displayShader.label})",
                            tint = if (displayShader == SnapCoreDisplayShader.CRISP_PIXEL) Color(0xFF94A3B8) else Color(0xFF34D399),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Aero Glass Quick Toggle (when unlocked)
                    if (gpuDriverState.aeroGlassUnlocked) {
                        IconButton(
                            onClick = { viewModel.toggleSnapGpuAeroGlass() },
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("toolbar_aero_toggle_button")
                        ) {
                            Icon(
                                Icons.Default.Layers,
                                contentDescription = "Toggle Aero Glass Compositor",
                                tint = if (gpuDriverState.aeroGlassEnabled) Color(0xFF38BDF8) else Color(0xFF64748B),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // PC Speaker Mute toggle
                    IconButton(
                        onClick = { viewModel.toggleSnapCoreSpeakerMute() },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("toolbar_speaker_mute_button")
                    ) {
                        Icon(
                            imageVector = if (speakerMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                            contentDescription = if (speakerMuted) "Unmute PC Speaker" else "Mute PC Speaker",
                            tint = if (speakerMuted) Color(0xFF64748B) else if (speakerFreqHz > 0) Color(0xFF34D399) else Color(0xFF38BDF8),
                            modifier = Modifier.size(17.dp)
                        )
                    }

                    // Close Studio
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("toolbar_close_studio_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close SnapCore Studio", tint = Color(0xFFF87171), modifier = Modifier.size(18.dp))
                    }
                }

                // 2. Hardware Bus Activity LED Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF0A1120))
                        .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val bus = telemetry.busActivity
                    HardwareLedBadge("HDD", bus.isHddActive(ledTickMs), Color(0xFF22C55E))
                    HardwareLedBadge("FDD", bus.isFddActive(ledTickMs), Color(0xFF10B981))
                    HardwareLedBadge("COM1", bus.isCom1Active(ledTickMs), Color(0xFF38BDF8))
                    HardwareLedBadge("NET", bus.isNetActive(ledTickMs), Color(0xFFA855F7))
                    HardwareLedBadge("AUD", bus.isAudioActive(ledTickMs) || speakerFreqHz > 0, Color(0xFFF59E0B))
                    HardwareLedBadge("IRQ0", bus.isIrq0Active(ledTickMs), Color(0xFF06B6D4))
                    HardwareLedBadge("IRQ1", bus.isIrq1Active(ledTickMs), Color(0xFFEC4899))
                    Text(
                        text = "${if (telemetry.protectedModeEnabled) "PM32" else "RM16"} | A20:${if (telemetry.a20Enabled) "ON" else "OFF"} | ${displayShader.label}",
                        color = Color(0xFF94A3B8),
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                // 3. VM Display Viewport (POST Splash / F12 Boot Menu / 6-Tab UEFI Setup / Live Framebuffer + Shaders + Aero/DX12)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 235.dp, max = 310.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black)
                        .border(
                            width = if (gpuDriverState.aeroGlassEnabled) 1.5.dp else 1.dp,
                            color = if (gpuDriverState.aeroGlassEnabled) Color(0xFF60A5FA) else Color(0xFF293A57),
                            shape = RoundedCornerShape(10.dp)
                        )
                        .onSizeChanged { size ->
                            if (uefiState.phase == SnapUefiPhase.RUNNING_OS && guestAgentState.autoResizeEnabled && size.width > 100 && size.height > 100) {
                                viewModel.pushGuestViewportResize(size.width, size.height)
                            }
                        }
                        .testTag("snapcore_display_viewport")
                ) {
                    when (uefiState.phase) {
                        SnapUefiPhase.POST_SPLASH -> {
                            SnapUefiPostSplashView(
                                state = uefiState,
                                onEnterUefiSetup = { viewModel.snapUefiController.enterUefiSetup() },
                                onOpenBootMenu = { viewModel.snapUefiController.openBootMenuPopup() }
                            )
                        }
                        SnapUefiPhase.BOOT_MENU_POPUP -> {
                            SnapUefiBootMenuPopupView(
                                state = uefiState,
                                onBootDevice = { dev -> viewModel.snapUefiController.bootDeviceNow(dev) },
                                onEnterSetup = { viewModel.snapUefiController.enterUefiSetup() }
                            )
                        }
                        SnapUefiPhase.UEFI_SETUP -> {
                            SnapUefiGraphicalSetupView(
                                state = uefiState,
                                registers = registers,
                                telemetry = telemetry,
                                tpmState = tpm2State,
                                secureBootState = secureBootState,
                                onSelectTab = { viewModel.snapUefiController.selectSetupTab(it) },
                                onMoveBootDevice = { from, to -> viewModel.snapUefiController.moveBootDevice(from, to) },
                                onBootDeviceNow = { viewModel.snapUefiController.bootDeviceNow(it) },
                                onUpdateDraft = {
                                    viewModel.snapUefiController.updateDraftConfig(it)
                                    viewModel.refreshWin11Readiness()
                                },
                                onSetTpm2Enabled = { viewModel.setTpm2Enabled(it) },
                                onClearTpm2 = { viewModel.clearTpm2() },
                                onSetSecureBootMode = { viewModel.setSecureBootMode(it) },
                                onEnrollDefaultKeys = { viewModel.enrollDefaultSecureBootKeys() },
                                onClearPlatformKey = { viewModel.clearSecureBootPk() },
                                onSetAccelBackend = { viewModel.setSnapAccelBackend(it) },
                                onSetSmpVcpuCount = { viewModel.setSmpVcpuCount(it) },
                                onSetGpuProfile = { viewModel.setSnapGpuDriverProfile(it) },
                                onSetHugepagesEnabled = { viewModel.setHugepagesEnabled(it) },
                                onExecuteShellCommand = { viewModel.snapUefiController.executeShellCommand(it) },
                                onSaveAndReboot = { viewModel.snapUefiController.saveChangesAndReboot() },
                                onDiscardChanges = { viewModel.snapUefiController.discardChanges() },
                                onRestoreDefaults = { viewModel.snapUefiController.restoreDefaults(saveImmediately = false) }
                            )
                        }
                        SnapUefiPhase.RUNNING_OS -> {
                            val colorFilter = remember(displayShader) { buildShaderColorFilter(displayShader) }
                            Box(modifier = Modifier.fillMaxSize()) {
                                val currentFramebuffer = framebuffer
                                if (currentFramebuffer != null) {
                                    Image(
                                        bitmap = currentFramebuffer,
                                        contentDescription = "SnapCore VM Live Display",
                                        contentScale = ContentScale.Fit,
                                        filterQuality = FilterQuality.None,
                                        colorFilter = colorFilter,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text("Initializing SnapCore VGA / GOP Framebuffer...", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                    }
                                }

                                // CRT Scanlines overlay when CRT_SCANLINES shader is active
                                if (displayShader == SnapCoreDisplayShader.CRT_SCANLINES) {
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        var y = 0f
                                        while (y < size.height) {
                                            drawLine(
                                                color = Color.Black.copy(alpha = 0.28f),
                                                start = Offset(0f, y),
                                                end = Offset(size.width, y),
                                                strokeWidth = 1.4f
                                            )
                                            y += 4f
                                        }
                                    }
                                }

                                // Live Aero Glass / WDDM 2.0 DX12 Compositor Mode Overlay
                                if (gpuDriverState.aeroGlassEnabled) {
                                    AeroGlassCompositorChromeOverlay(
                                        driverState = gpuDriverState,
                                        gpuProfile = gpuDriverProfile
                                    )
                                }
                            }
                        }
                    }

                    // Draggable Virtual Touchpad Cursor Indicator
                    if (touchpadEnabled) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val cx = cursorNormX.coerceIn(0.02f, 0.98f) * size.width
                            val cy = cursorNormY.coerceIn(0.02f, 0.98f) * size.height
                            drawCircle(Color(0xFF38BDF8), radius = 7f, center = Offset(cx, cy))
                            drawCircle(Color.White, radius = 3.5f, center = Offset(cx, cy))
                        }
                    }
                }

                // 4. Drawer Selector Strip (8 Pro & Workstation Modules)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    StudioDrawerTab.entries.forEach { tab ->
                        FilterChip(
                            selected = activeDrawer == tab,
                            onClick = { activeDrawer = tab },
                            label = {
                                Text(
                                    text = if (tab == StudioDrawerTab.DRIVERS && gpuDriverState.aeroGlassEnabled) {
                                        "SnapDrivers ★"
                                    } else {
                                        tab.label
                                    },
                                    fontSize = 10.sp
                                )
                            },
                            modifier = Modifier.testTag("studio_drawer_tab_${tab.name.lowercase(Locale.US)}")
                        )
                    }
                }

                // 5. Active Pro / Workstation Drawer Content
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    when (activeDrawer) {
                        StudioDrawerTab.DOCK -> {
                            SnapCoreMobileControlDock(
                                touchpadEnabled = touchpadEnabled,
                                onToggleTouchpad = { touchpadEnabled = !touchpadEnabled },
                                onPressF2 = { viewModel.snapUefiController.enterUefiSetup() },
                                onPressDel = { viewModel.snapUefiController.enterUefiSetup() },
                                onPressF12 = { viewModel.snapUefiController.openBootMenuPopup() },
                                onPressEsc = {
                                    if (uefiState.phase == SnapUefiPhase.UEFI_SETUP) {
                                        viewModel.snapUefiController.discardChanges()
                                    } else {
                                        viewModel.snapCoreX86Runtime.sendKey(0x1B, 0x01)
                                    }
                                },
                                onPressTab = { viewModel.snapCoreX86Runtime.sendKey('\t'.code, 0x0F) },
                                onCtrlAltDel = { viewModel.snapUefiController.powerOn(autoBootAfterSplash = true) },
                                onArrowUp = { viewModel.snapCoreX86Runtime.sendKey(0x00, 0x48) },
                                onArrowDown = { viewModel.snapCoreX86Runtime.sendKey(0x00, 0x50) },
                                onArrowLeft = { viewModel.snapCoreX86Runtime.sendKey(0x00, 0x4B) },
                                onArrowRight = { viewModel.snapCoreX86Runtime.sendKey(0x00, 0x4D) },
                                onEnter = { viewModel.snapCoreX86Runtime.sendKey('\r'.code, 0x1C) },
                                onTouchpadDrag = { dx, dy ->
                                    cursorNormX = (cursorNormX + dx / 360f).coerceIn(0.02f, 0.98f)
                                    cursorNormY = (cursorNormY + dy / 240f).coerceIn(0.02f, 0.98f)
                                    viewModel.snapPciBus.updateSeamlessPointer(
                                        normX = (cursorNormX * 32767f).roundToInt(),
                                        normY = (cursorNormY * 32767f).roundToInt(),
                                        buttonsMask = 0
                                    )
                                },
                                onTouchpadClick = {
                                    viewModel.snapPciBus.updateSeamlessPointer(
                                        normX = (cursorNormX * 32767f).roundToInt(),
                                        normY = (cursorNormY * 32767f).roundToInt(),
                                        buttonsMask = 1
                                    )
                                    viewModel.snapCoreX86Runtime.sendKey('\r'.code, 0x1C)
                                },
                                onSendText = { txt -> viewModel.snapCoreX86Runtime.sendText(txt) }
                            )
                        }

                        StudioDrawerTab.DRIVERS -> {
                            SnapDriversStudioPanel(
                                sourceFiles = driverSourceFiles,
                                validationReport = driversValidation,
                                isoBuildResult = driversIsoResult,
                                driverRuntimeState = gpuDriverState,
                                gpuProfile = gpuDriverProfile,
                                pciDevices = pciDevices,
                                pciTraceLog = pciTraceLog,
                                guestAgentState = guestAgentState,
                                nvmeMetrics = nvmeMetrics,
                                win11Readiness = win11Readiness,
                                hostCaps = accelHostCaps,
                                accelBackend = accelBackend,
                                jitTelemetry = jitTelemetry,
                                smpCores = smpCores,
                                hugepagesEnabled = uefiState.draftConfig.hugepagesEnabled,
                                onSelectGpuProfile = { viewModel.setSnapGpuDriverProfile(it) },
                                onBuildAndMountIso = { viewModel.buildAndMountSnapDriversIso() },
                                onRunValidator = { viewModel.validateSnapDriversSuite() },
                                onExportIso = { exportDriversIsoLauncher.launch("SnapDrivers.iso") },
                                onExportCloudWdkZip = { exportWdkZipLauncher.launch("SnapDrivers-WDK-CloudKit.zip") },
                                onLoadDriverFromCd0 = { viewModel.loadSnapGpuDriverFromMountedCd0() },
                                onToggleAeroGlass = { viewModel.toggleSnapGpuAeroGlass() },
                                onProbePciBus = { viewModel.probeSnapPciBus() },
                                onClearPciTrace = { viewModel.clearSnapPciTraceLog() },
                                onSetBalloonReclaimMb = { viewModel.setSnapBalloonReclaimMb(it) },
                                onRunNvmeIoTest = { viewModel.runSnapNvmeQueueIoTest() },
                                onToggleAutoResize = { viewModel.snapGuestAgent.toggleAutoResize(it) },
                                onToggleSeamlessPointer = { viewModel.snapGuestAgent.toggleSeamlessPointer(it) },
                                onToggleClipboardSync = { viewModel.snapGuestAgent.toggleClipboardSync(it) },
                                onPushHostClipboard = { viewModel.pushHostClipboardToGuest(it) },
                                onPullGuestClipboard = { viewModel.pullGuestClipboardToHost() },
                                onSyncClock = { viewModel.syncGuestClockNow() },
                                onPushResizePreset = { w, h -> viewModel.pushGuestViewportResize(w, h) },
                                onSendAcpiPower = { viewModel.sendGuestAcpiPower(it) },
                                onSelectAccelBackend = { viewModel.setSnapAccelBackend(it) },
                                onSelectSmpCount = { viewModel.setSmpVcpuCount(it) },
                                onToggleHugepages = { viewModel.setHugepagesEnabled(it) },
                                onCreateWin11Vm = { preferArm -> viewModel.createWin11NativeSpeedVm(preferArm) },
                                onExportAvfJson = { exportAvfJsonLauncher.launch("avf_vm_config.json") },
                                onExportWhpxBat = { exportWhpxBatLauncher.launch("launch_win11_whpx.bat") },
                                onExportKvmSh = { exportKvmShLauncher.launch("launch_win11_kvm.sh") }
                            )
                        }

                        StudioDrawerTab.DEBUG -> {
                            SnapCoreDebuggerPanel(
                                cpu = viewModel.snapCoreX86Runtime.cpu,
                                registers = registers,
                                telemetry = telemetry,
                                breakpoints = breakpoints,
                                ramRevision = ramRevision,
                                onTogglePause = { viewModel.snapCoreX86Runtime.togglePause() },
                                onStep = { viewModel.snapCoreX86Runtime.stepSingleInstruction() },
                                onReset = { viewModel.snapUefiController.powerOn(autoBootAfterSplash = true) },
                                onAddBreakpoint = { viewModel.snapCoreX86Runtime.addBreakpoint(it) },
                                onRemoveBreakpoint = { viewModel.snapCoreX86Runtime.removeBreakpoint(it) },
                                onExportTraceTxt = { exportTraceLauncher.launch("snapcore_trace.txt") }
                            )
                        }

                        StudioDrawerTab.MEDIA_FAT -> {
                            SnapCoreMediaAndFatPanel(
                                slots = mediaSlots,
                                sharedFiles = sharedFiles,
                                rangeStreamStatus = rangeStatus,
                                onMountFileForSlot = { slot ->
                                    pendingMountSlot = slot
                                    mountMediaLauncher.launch(arrayOf("*/*"))
                                },
                                onEjectSlot = { viewModel.ejectSnapCoreMedia(it) },
                                onBootSlot = { slot ->
                                    val dev = when (slot) {
                                        SnapCoreDriveSlot.HD0 -> com.ruralerides.snapvm.engine.SnapUefiBootDeviceId.VIRTUAL_HDD
                                        SnapCoreDriveSlot.FD0 -> com.ruralerides.snapvm.engine.SnapUefiBootDeviceId.FLOPPY_FD0
                                        SnapCoreDriveSlot.CD0 -> com.ruralerides.snapvm.engine.SnapUefiBootDeviceId.MOUNTED_IMG
                                    }
                                    viewModel.snapUefiController.bootDeviceNow(dev)
                                },
                                onCreateBlankDisk = { preset, installMbr ->
                                    viewModel.createSnapCoreBlankDisk(preset, installSandboxBootSector = installMbr)
                                },
                                onMountHttpRangeUrl = { slot, url -> viewModel.mountSnapCoreHttpRangeUrl(slot, url) },
                                onAddSharedHostFile = { addFatFileLauncher.launch(arrayOf("*/*")) },
                                onRemoveSharedFile = { viewModel.removeSharedFatQueuedFile(it) },
                                onPackAndMountFat = { useFat16 -> viewModel.packAndMountVirtualFatDrive(useFat16) },
                                onListFatFiles = { slot -> viewModel.listFatFilesInSlot(slot) },
                                onExtractFatFile = { slot, entry ->
                                    pendingExtractFat = slot to entry
                                    extractFatLauncher.launch(entry.displayName)
                                }
                            )
                        }

                        StudioDrawerTab.SNAPS -> {
                            SnapCoreSnapshotsPanel(
                                snapshots = snapshots,
                                onSaveSnapshot = { label -> viewModel.saveSnapCoreSnapshot(label) },
                                onRestoreSnapshot = { viewModel.restoreSnapCoreSnapshot(it) },
                                onCloneSnapshot = { viewModel.cloneSnapCoreSnapshot(it) },
                                onDeleteSnapshot = { viewModel.deleteSnapCoreSnapshot(it) },
                                onExportSnapshot = { id ->
                                    pendingExportSnapId = id
                                    exportSnapLauncher.launch("snapvm_$id.snap")
                                },
                                onImportSnapshot = { importSnapLauncher.launch(arrayOf("*/*")) }
                            )
                        }

                        StudioDrawerTab.ASM -> {
                            SnapCoreAssemblerPanel(
                                cpu = viewModel.snapCoreX86Runtime.cpu,
                                registers = registers,
                                telemetry = telemetry,
                                onAssembleAndBoot = { src, rawHex, slot, bootNow ->
                                    viewModel.assembleAndMountSnapCore(src, rawHex, slot, bootNow)
                                }
                            )
                        }

                        StudioDrawerTab.COM_LAN -> {
                            SnapCoreCom1AndLanPanel(
                                serialOutput = telemetry.serialConsoleOutput,
                                packets = lanPackets,
                                rxCount = lanRxCount,
                                txCount = lanTxCount,
                                lastFetch = lastHttpFetch,
                                httpBridgeEnabled = uefiState.committedConfig.httpFetchBridgeEnabled,
                                onSendCom1 = { txt -> viewModel.snapCoreX86Runtime.sendCom1Input(txt) },
                                onClearCom1 = { viewModel.snapCoreX86Runtime.clearCom1Output() },
                                onSendArpProbe = { viewModel.sendVirtualLanArpProbe() },
                                onSendCustomLanFrame = { payload -> viewModel.sendVirtualLanTestFrame(payload) },
                                onClearPackets = { viewModel.snapCoreVirtualNic.clearPackets() },
                                onTriggerHttpFetch = { url -> viewModel.triggerVirtualHttpFetch(url) }
                            )
                        }

                        StudioDrawerTab.VMS -> {
                            SnapCoreProfilesPanel(
                                profiles = profiles,
                                activeProfileId = activeProfileId,
                                onSwitchProfile = { viewModel.switchSnapCoreProfile(it) },
                                onCreateProfile = { name, desc, ram, preset ->
                                    viewModel.createSnapCoreProfile(name, desc, ram, preset)
                                },
                                onCloneProfile = { viewModel.cloneSnapCoreProfile(it) },
                                onDeleteProfile = { viewModel.deleteSnapCoreProfile(it) },
                                onExportProfile = { id ->
                                    pendingExportProfileId = id
                                    exportProfileLauncher.launch("profile_$id.snapvm")
                                },
                                onImportProfile = { importProfileLauncher.launch(arrayOf("*/*")) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HardwareLedBadge(label: String, active: Boolean, activeColor: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (active) activeColor else Color(0xFF334155))
        )
        Text(
            text = label,
            color = if (active) Color(0xFFF1F5F9) else Color(0xFF64748B),
            fontSize = 8.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold
        )
    }
}

/**
 * Live Windows 7 Aero Glass DWM Compositor chrome overlay activated inside the SnapCore display
 * once `SnapDrivers.iso` is detected on `cd0`, `snapgpu.inf` + PE32+ headers pass validation,
 * and SnapGPU vGPU (`PCI\VEN_534E&DEV_0001`) is loaded live.
 */
@Composable
private fun AeroGlassCompositorChromeOverlay(
    driverState: SnapGpuLoadedDriverState,
    gpuProfile: SnapGpuDriverProfile = SnapGpuDriverProfile.WIN7_WDDM_1_1
) {
    val isWin11 = gpuProfile == SnapGpuDriverProfile.WIN11_WDDM_2_0
    Box(
        modifier = Modifier
            .fillMaxSize()
            .border(
                width = 2.dp,
                brush = Brush.linearGradient(
                    listOf(
                        Color(0xAA93C5FD),
                        Color(0x5538BDF8),
                        Color(0xAA60A5FA)
                    )
                ),
                shape = RoundedCornerShape(10.dp)
            )
            .testTag("aero_glass_compositor_overlay")
    ) {
        // Translucent Top Aero Glass / Win11 Mica Titlebar Reflection
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0x8838BDF8),
                            Color(0x551E3A8A)
                        )
                    )
                )
                .padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${if (isWin11) "Win11 Mica DWM" else "Aero Glass DWM"} • SnapGPU v2.0 (${driverState.pciDeviceId}) • ${driverState.driverVendor}",
                color = Color(0xFFE0F2FE),
                fontSize = 8.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (isWin11) "WDDM 2.0 | DX12 Flip" else "WDDM 1.1 | PS 3.0",
                color = Color(0xFFBAE6FD),
                fontSize = 8.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
        }

        // Translucent Bottom Aero Glass Taskbar Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color(0x880C4A6E),
                            Color(0x661D4ED8),
                            Color(0x880C4A6E)
                        )
                    )
                )
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "● SnapOS Aero Compositor Active",
                color = Color(0xFF7DD3FC),
                fontSize = 8.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "PE ${driverState.peEntryPointHex} • ${SnapDriversHardwareSpec.DRIVER_VERSION_STRING}",
                color = Color(0xFFCBD5E1),
                fontSize = 8.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

private fun buildShaderColorFilter(shader: SnapCoreDisplayShader): ColorFilter? = when (shader) {
    SnapCoreDisplayShader.CRISP_PIXEL,
    SnapCoreDisplayShader.CRT_SCANLINES -> null
    SnapCoreDisplayShader.GREEN_PHOSPHOR -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                0.08f, 0.15f, 0.05f, 0f, 0f,
                0.28f, 0.88f, 0.22f, 0f, 12f,
                0.05f, 0.18f, 0.10f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    SnapCoreDisplayShader.AMBER_PHOSPHOR -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                0.45f, 0.72f, 0.18f, 0f, 14f,
                0.28f, 0.50f, 0.10f, 0f, 4f,
                0.03f, 0.05f, 0.03f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
}
