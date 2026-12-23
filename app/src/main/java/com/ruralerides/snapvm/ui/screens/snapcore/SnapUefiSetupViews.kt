package com.ruralerides.snapvm.ui.screens.snapcore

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.R
import com.ruralerides.snapvm.engine.SecureBootKeyStore
import com.ruralerides.snapvm.engine.SnapAccelBackend
import com.ruralerides.snapvm.engine.SnapCoreX86Registers
import com.ruralerides.snapvm.engine.SnapCoreX86Telemetry
import com.ruralerides.snapvm.engine.SnapGpuDriverProfile
import com.ruralerides.snapvm.engine.SnapSecureBootMode
import com.ruralerides.snapvm.engine.SnapSecureBootState
import com.ruralerides.snapvm.engine.SnapTpm2State
import com.ruralerides.snapvm.engine.SnapUefiBootDeviceId
import com.ruralerides.snapvm.engine.SnapUefiFirmwareController
import com.ruralerides.snapvm.engine.SnapUefiFirmwareMode
import com.ruralerides.snapvm.engine.SnapUefiGopResolution
import com.ruralerides.snapvm.engine.SnapUefiNvramConfig
import com.ruralerides.snapvm.engine.SnapUefiSetupTab
import com.ruralerides.snapvm.engine.SnapUefiUiState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val UefiBgDeep = Color(0xFF070B14)
private val UefiBgPanel = Color(0xFF0F172A)
private val UefiBgCard = Color(0xFF162033)
private val UefiBorder = Color(0xFF283A5A)
private val UefiAccentCyan = Color(0xFF38BDF8)
private val UefiAccentMint = Color(0xFF34D399)
private val UefiAccentAmber = Color(0xFFFBBF24)
private val UefiTextPrimary = Color(0xFFF1F5F9)
private val UefiTextMuted = Color(0xFF94A3B8)

/**
 * Graphical SnapUEFI POST Boot Splash featuring the actual SnapVM Studio app icon,
 * Bradley Callison firmware branding, live POST progress bar, and F2/DEL / F12 triggers.
 */
@Composable
fun SnapUefiPostSplashView(
    state: SnapUefiUiState,
    onEnterUefiSetup: () -> Unit,
    onOpenBootMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(Color(0xFF050811), Color(0xFF0B1325), Color(0xFF060A14)))
            )
            .padding(16.dp)
            .testTag("snapuefi_post_splash"),
        contentAlignment = Alignment.Center
    ) {
        // Top-left Legacy BIOS / POST copyright line
        Text(
            text = SnapUefiFirmwareController.LEGACY_POST_COPYRIGHT,
            color = UefiTextMuted,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.align(Alignment.TopStart)
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF101C36))
                    .border(1.5.dp, UefiAccentCyan.copy(alpha = 0.7f), RoundedCornerShape(20.dp))
                    .padding(8.dp),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_app_icon_fg),
                    contentDescription = "SnapVM Studio App Icon",
                    modifier = Modifier.fillMaxSize()
                )
            }

            Text(
                text = "SnapVM Studio",
                color = UefiTextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp
            )

            Text(
                text = SnapUefiFirmwareController.BOOT_SPLASH_SUBTITLE,
                color = UefiAccentCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(4.dp))

            LinearProgressIndicator(
                progress = { state.postProgress.coerceIn(0f, 1f) },
                color = UefiAccentCyan,
                trackColor = Color(0xFF1E293B),
                modifier = Modifier
                    .fillMaxWidth(0.75f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )

            Text(
                text = state.postStatusText,
                color = UefiTextMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                maxLines = 2
            )

            Spacer(Modifier.height(6.dp))

            Text(
                text = "Press F2 or DEL to enter SnapUEFI Setup  |  F12 for Boot Menu",
                color = UefiAccentAmber,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onEnterUefiSetup,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("splash_enter_uefi_button")
                ) {
                    Text("F2 / DEL: SnapUEFI Setup", fontSize = 11.sp, color = UefiAccentCyan)
                }
                OutlinedButton(
                    onClick = onOpenBootMenu,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("splash_boot_menu_button")
                ) {
                    Text("F12: Boot Menu", fontSize = 11.sp, color = UefiAccentMint)
                }
            }
        }
    }
}

/**
 * F12 One-Time Boot Device Menu overlay.
 */
@Composable
fun SnapUefiBootMenuPopupView(
    state: SnapUefiUiState,
    onBootDevice: (SnapUefiBootDeviceId) -> Unit,
    onEnterSetup: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(UefiBgDeep.copy(alpha = 0.96f))
            .padding(14.dp)
            .testTag("snapuefi_boot_menu_popup"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = UefiBgPanel,
            shape = RoundedCornerShape(14.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, UefiAccentCyan.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Image(
                        painter = painterResource(id = R.drawable.img_app_icon_fg),
                        contentDescription = "SnapUEFI Icon",
                        modifier = Modifier.size(26.dp)
                    )
                    Column(Modifier.weight(1f)) {
                        Text("SnapUEFI v1.0 — F12 One-Time Boot Menu", color = UefiTextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Vendor: ${SnapUefiFirmwareController.FIRMWARE_VENDOR} • Select device to hand off to 0x7C00", color = UefiTextMuted, fontSize = 10.sp)
                    }
                }
                Column(
                    modifier = Modifier
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.committedConfig.bootOrder.forEachIndexed { idx, device ->
                        val attachedDetail = when (device) {
                            SnapUefiBootDeviceId.VIRTUAL_HDD -> state.virtualHddName ?: "No HDD attached"
                            SnapUefiBootDeviceId.FLOPPY_FD0 -> state.floppyFd0Name ?: "No Floppy attached"
                            SnapUefiBootDeviceId.MOUNTED_IMG -> state.mountedImgName ?: "No ISO/IMG mounted"
                            else -> "Ready (Built-in)"
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(UefiBgCard)
                                .border(1.dp, UefiBorder, RoundedCornerShape(8.dp))
                                .clickable { onBootDevice(device) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${idx + 1}.", color = UefiAccentCyan, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(device.displayName, color = UefiTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(attachedDetail, color = UefiTextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(Icons.Default.PlayArrow, contentDescription = "Boot", tint = UefiAccentMint, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    OutlinedButton(onClick = onEnterSetup) {
                        Text("Enter SnapUEFI Setup", fontSize = 11.sp, color = UefiAccentCyan)
                    }
                }
            }
        }
    }
}

/**
 * Full Graphical Dark-Mode SnapUEFI Setup Utility rendered inside the VM viewport.
 * Features SnapVM Studio app icon, SnapUEFI v1.0, Vendor: Bradley Callison badge, live RTC clock,
 * and all 5 working tabs (Main, Boot Manager, Hardware & Chipset, UEFI Shell & Console, Save & Exit).
 */
@Composable
fun SnapUefiGraphicalSetupView(
    state: SnapUefiUiState,
    registers: SnapCoreX86Registers,
    telemetry: SnapCoreX86Telemetry,
    tpmState: SnapTpm2State = SnapTpm2State(),
    secureBootState: SnapSecureBootState = SnapSecureBootState(),
    onSelectTab: (SnapUefiSetupTab) -> Unit,
    onMoveBootDevice: (Int, Int) -> Unit,
    onBootDeviceNow: (SnapUefiBootDeviceId) -> Unit,
    onUpdateDraft: ((SnapUefiNvramConfig) -> SnapUefiNvramConfig) -> Unit,
    onSetTpm2Enabled: (Boolean) -> Unit = {},
    onClearTpm2: () -> Unit = {},
    onSetSecureBootMode: (SnapSecureBootMode) -> Unit = {},
    onEnrollDefaultKeys: () -> Unit = {},
    onClearPlatformKey: () -> Unit = {},
    onSetAccelBackend: (SnapAccelBackend) -> Unit = {},
    onSetSmpVcpuCount: (Int) -> Unit = {},
    onSetGpuProfile: (SnapGpuDriverProfile) -> Unit = {},
    onSetHugepagesEnabled: (Boolean) -> Unit = {},
    onExecuteShellCommand: (String) -> Unit,
    onSaveAndReboot: () -> Unit,
    onDiscardChanges: () -> Unit,
    onRestoreDefaults: () -> Unit,
    modifier: Modifier = Modifier
) {
    var clockText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        while (true) {
            clockText = fmt.format(Date())
            delay(1000L)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(UefiBgDeep)
            .border(1.dp, UefiBorder, RoundedCornerShape(10.dp))
            .testTag("snapuefi_setup_utility")
    ) {
        // Top UEFI Header Bar with SnapVM Studio App Icon + SnapUEFI v1.0 + Vendor: Bradley Callison + Live Telemetry
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(UefiBgPanel)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_app_icon_fg),
                contentDescription = "SnapVM Studio App Icon",
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color(0xFF101C36))
                    .padding(2.dp)
            )
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = SnapUefiFirmwareController.FIRMWARE_VERSION_LABEL,
                        color = UefiTextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    Surface(
                        color = UefiAccentCyan.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(5.dp),
                        border = androidx.compose.foundation.BorderStroke(0.7.dp, UefiAccentCyan.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = "Vendor: ${SnapUefiFirmwareController.FIRMWARE_VENDOR}",
                            color = UefiAccentCyan,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    text = "${if (telemetry.protectedModeEnabled) "PM32" else "RM16"} • ${state.draftConfig.ramMb} MB RAM • GOP ${state.draftConfig.gopResolution.id} • RTC $clockText",
                    color = UefiTextMuted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (state.hasUnsavedChanges) {
                Surface(color = UefiAccentAmber.copy(alpha = 0.2f), shape = RoundedCornerShape(6.dp)) {
                    Text(
                        text = "UNSAVED",
                        color = UefiAccentAmber,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        // UEFI Horizontal Navigation Tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0B1221))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SnapUefiSetupTab.entries.forEach { tab ->
                val selected = state.activeTab == tab
                Surface(
                    color = if (selected) UefiAccentCyan.copy(alpha = 0.2f) else Color.Transparent,
                    shape = RoundedCornerShape(6.dp),
                    border = if (selected) androidx.compose.foundation.BorderStroke(1.dp, UefiAccentCyan) else null,
                    modifier = Modifier
                        .clickable { onSelectTab(tab) }
                        .testTag("uefi_tab_${tab.name.lowercase()}")
                ) {
                    Text(
                        text = tab.title,
                        color = if (selected) UefiAccentCyan else UefiTextMuted,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        state.statusBanner?.let { banner ->
            Text(
                text = banner,
                color = UefiAccentMint,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0D2821))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }

        // Active Tab Body
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(10.dp)
        ) {
            when (state.activeTab) {
                SnapUefiSetupTab.MAIN -> UefiMainTab(state = state, telemetry = telemetry)
                SnapUefiSetupTab.BOOT_MANAGER -> UefiBootManagerTab(
                    state = state,
                    onMoveBootDevice = onMoveBootDevice,
                    onBootDeviceNow = onBootDeviceNow
                )
                SnapUefiSetupTab.HARDWARE -> UefiHardwareTab(
                    config = state.draftConfig,
                    onUpdateDraft = onUpdateDraft,
                    onSetAccelBackend = onSetAccelBackend,
                    onSetSmpVcpuCount = onSetSmpVcpuCount,
                    onSetGpuProfile = onSetGpuProfile,
                    onSetHugepagesEnabled = onSetHugepagesEnabled
                )
                SnapUefiSetupTab.SECURITY -> UefiSecurityTab(
                    tpmState = tpmState,
                    secureBootState = secureBootState,
                    onSetTpm2Enabled = onSetTpm2Enabled,
                    onClearTpm2 = onClearTpm2,
                    onSetSecureBootMode = onSetSecureBootMode,
                    onEnrollDefaultKeys = onEnrollDefaultKeys,
                    onClearPlatformKey = onClearPlatformKey
                )
                SnapUefiSetupTab.UEFI_SHELL -> UefiShellTab(
                    state = state,
                    registers = registers,
                    onExecuteCommand = onExecuteShellCommand
                )
                SnapUefiSetupTab.SAVE_EXIT -> UefiSaveExitTab(
                    state = state,
                    onSaveAndReboot = onSaveAndReboot,
                    onDiscardChanges = onDiscardChanges,
                    onRestoreDefaults = onRestoreDefaults
                )
            }
        }

        // Bottom UEFI Key Legend Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(UefiBgPanel)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("←/→ Tabs  •  Click/Touch Supported", color = UefiTextMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
            Text("NVRAM ${state.nvramChecksumHex}", color = UefiAccentCyan, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun UefiMainTab(state: SnapUefiUiState, telemetry: SnapCoreX86Telemetry) {
    val cfg = state.draftConfig
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        UefiSectionCard("System & Firmware Identity") {
            UefiKeyValueRow("Firmware Version", SnapUefiFirmwareController.FIRMWARE_VERSION_LABEL)
            UefiKeyValueRow("Firmware Vendor", SnapUefiFirmwareController.FIRMWARE_VENDOR, valueColor = UefiAccentCyan)
            UefiKeyValueRow("System Manufacturer", SnapUefiFirmwareController.SYSTEM_MANUFACTURER)
            UefiKeyValueRow("Core Engine", SnapUefiFirmwareController.CORE_ENGINE_NAME, valueColor = UefiAccentMint)
            UefiKeyValueRow("Boot Mode", cfg.firmwareMode.shortLabel)
            UefiKeyValueRow("CPU Mode / A20", "${if (telemetry.protectedModeEnabled) "32-bit Protected (CR0.PE=1)" else "16-bit Real Mode"} • A20=${if (telemetry.a20Enabled) "ON" else "OFF"}")
            UefiKeyValueRow("Allocated RAM", "${cfg.ramMb} MB (SMBIOS @ 0xF0000)")
            UefiKeyValueRow("GOP Framebuffer", cfg.gopResolution.label)
            UefiKeyValueRow("Clock / Performance", "${cfg.cpuThrottlePercent}% Throttle • ${String.format(Locale.US, "%.2f", telemetry.mips)} MIPS")
        }

        UefiSectionCard("Live POST Diagnostics") {
            state.postDiagnostics.forEach { diag ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = if (diag.passed) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = if (diag.passed) UefiAccentMint else Color(0xFFF87171),
                        modifier = Modifier.size(14.dp)
                    )
                    Column(Modifier.weight(1f)) {
                        Text(diag.component, color = UefiTextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text(diag.detail, color = UefiTextMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

@Composable
private fun UefiBootManagerTab(
    state: SnapUefiUiState,
    onMoveBootDevice: (Int, Int) -> Unit,
    onBootDeviceNow: (SnapUefiBootDeviceId) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "Reorder Boot Priority (persisted to NVRAM on Save) or tap Boot Now for immediate 0x7C00 handoff:",
            color = UefiTextMuted,
            fontSize = 10.sp
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(state.draftConfig.bootOrder) { idx, device ->
                val mediaInfo = when (device) {
                    SnapUefiBootDeviceId.VIRTUAL_HDD -> state.virtualHddName?.let { "$it (0x55AA=${state.virtualHddValidMbr})" } ?: "Empty (mount in Media tab)"
                    SnapUefiBootDeviceId.FLOPPY_FD0 -> state.floppyFd0Name?.let { "$it (0x55AA=${state.floppyFd0ValidMbr})" } ?: "Empty (mount in Media tab)"
                    SnapUefiBootDeviceId.MOUNTED_IMG -> state.mountedImgName?.let { "$it (0x55AA=${state.mountedImgValidMbr})" } ?: "Empty (mount in Media tab)"
                    else -> device.description
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(UefiBgCard)
                        .border(1.dp, if (idx == 0) UefiAccentCyan.copy(alpha = 0.6f) else UefiBorder, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("#${idx + 1}", color = UefiAccentCyan, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(device.displayName, color = UefiTextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text(mediaInfo, color = UefiTextMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(
                        onClick = { onMoveBootDevice(idx, idx - 1) },
                        enabled = idx > 0,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.ArrowUpward, contentDescription = "Move Up", tint = if (idx > 0) UefiTextPrimary else UefiBorder, modifier = Modifier.size(16.dp))
                    }
                    IconButton(
                        onClick = { onMoveBootDevice(idx, idx + 1) },
                        enabled = idx < state.draftConfig.bootOrder.lastIndex,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.ArrowDownward, contentDescription = "Move Down", tint = if (idx < state.draftConfig.bootOrder.lastIndex) UefiTextPrimary else UefiBorder, modifier = Modifier.size(16.dp))
                    }
                    OutlinedButton(
                        onClick = { onBootDeviceNow(device) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Text("Boot", fontSize = 10.sp, color = UefiAccentMint)
                    }
                }
            }
        }
    }
}

@Composable
private fun UefiHardwareTab(
    config: SnapUefiNvramConfig,
    onUpdateDraft: ((SnapUefiNvramConfig) -> SnapUefiNvramConfig) -> Unit,
    onSetAccelBackend: (SnapAccelBackend) -> Unit,
    onSetSmpVcpuCount: (Int) -> Unit,
    onSetGpuProfile: (SnapGpuDriverProfile) -> Unit,
    onSetHugepagesEnabled: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        UefiSectionCard("SnapAccel Native Speed & Multi-Core SMP") {
            Text("Hypervisor Acceleration Backend", color = UefiTextMuted, fontSize = 10.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                SnapAccelBackend.entries.forEach { backend ->
                    FilterChip(
                        selected = config.accelBackend == backend,
                        onClick = { onSetAccelBackend(backend) },
                        label = { Text(backend.shortLabel, fontSize = 10.sp) },
                        modifier = Modifier.testTag("uefi_accel_${backend.id.lowercase(Locale.US)}")
                    )
                }
            }
            Text("Multi-Core SMP vCPU Allocation (1–16 vCPUs)", color = UefiTextMuted, fontSize = 10.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                SnapUefiNvramConfig.SMP_VCPU_OPTIONS.forEach { cores ->
                    FilterChip(
                        selected = config.smpVcpuCount == cores,
                        onClick = { onSetSmpVcpuCount(cores) },
                        label = { Text("$cores vCPU", fontSize = 10.sp) }
                    )
                }
            }
            Text("SnapGPU WDDM Profile (Win7 Aero vs Win11 DX12)", color = UefiTextMuted, fontSize = 10.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                SnapGpuDriverProfile.entries.forEach { profile ->
                    FilterChip(
                        selected = config.gpuDriverProfile == profile,
                        onClick = { onSetGpuProfile(profile) },
                        label = { Text(profile.shortLabel, fontSize = 10.sp) }
                    )
                }
            }
            UefiToggleRow(
                label = "Hugepages & Memory Pre-Allocation (Low-Jitter RAM)",
                checked = config.hugepagesEnabled,
                onCheckedChange = { onSetHugepagesEnabled(it) }
            )
        }

        UefiSectionCard("Firmware & Memory") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                SnapUefiFirmwareMode.entries.forEach { mode ->
                    FilterChip(
                        selected = config.firmwareMode == mode,
                        onClick = { onUpdateDraft { it.copy(firmwareMode = mode) } },
                        label = { Text(mode.shortLabel, fontSize = 10.sp) }
                    )
                }
            }
            Text("Allocated RAM (MB)", color = UefiTextMuted, fontSize = 10.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                SnapUefiNvramConfig.RAM_OPTIONS_MB.forEach { mb ->
                    FilterChip(
                        selected = config.ramMb == mb,
                        onClick = { onUpdateDraft { it.copy(ramMb = mb) } },
                        label = { Text("$mb MB", fontSize = 10.sp) }
                    )
                }
            }
            Text("UEFI GOP Framebuffer Resolution", color = UefiTextMuted, fontSize = 10.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                SnapUefiGopResolution.entries.forEach { res ->
                    FilterChip(
                        selected = config.gopResolution == res,
                        onClick = { onUpdateDraft { it.copy(gopResolution = res) } },
                        label = { Text(res.id, fontSize = 10.sp) }
                    )
                }
            }
            Text("CPU Speed / Throttle", color = UefiTextMuted, fontSize = 10.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                SnapUefiNvramConfig.THROTTLE_OPTIONS_PERCENT.forEach { pct ->
                    FilterChip(
                        selected = config.cpuThrottlePercent == pct,
                        onClick = { onUpdateDraft { it.copy(cpuThrottlePercent = pct) } },
                        label = { Text("$pct%", fontSize = 10.sp) }
                    )
                }
            }
        }

        UefiSectionCard("Chipset, VirtIO & Virtual Peripherals (Persisted in NVRAM)") {
            UefiToggleRow("Fast Boot (0.8s POST Splash)", config.fastBoot) { v -> onUpdateDraft { it.copy(fastBoot = v) } }
            UefiToggleRow("PC Speaker Audio (PIT 0x42 + Port 0x61)", config.pcSpeakerEnabled) { v -> onUpdateDraft { it.copy(pcSpeakerEnabled = v) } }
            UefiToggleRow("COM1 Serial UART (0x3F8 / 0x3FD)", config.serialCom1Enabled) { v -> onUpdateDraft { it.copy(serialCom1Enabled = v) } }
            UefiToggleRow("Virtual NIC (NE2000 / VirtIO-Net LAN)", config.virtualNicEnabled) { v -> onUpdateDraft { it.copy(virtualNicEnabled = v) } }
            UefiToggleRow("HTTP Fetch Bridge (Outbound Guest GET)", config.httpFetchBridgeEnabled) { v -> onUpdateDraft { it.copy(httpFetchBridgeEnabled = v) } }
            UefiToggleRow("VirtIO Block + SnapNVMe PCIe Controller", config.virtIoDiskEnabled) { v -> onUpdateDraft { it.copy(virtIoDiskEnabled = v) } }
            UefiToggleRow("PS/2 Mouse & Seamless HID Pointer", config.ps2MouseEnabled) { v -> onUpdateDraft { it.copy(ps2MouseEnabled = v) } }
        }
    }
}

@Composable
private fun UefiSecurityTab(
    tpmState: SnapTpm2State,
    secureBootState: SnapSecureBootState,
    onSetTpm2Enabled: (Boolean) -> Unit,
    onClearTpm2: () -> Unit,
    onSetSecureBootMode: (SnapSecureBootMode) -> Unit,
    onEnrollDefaultKeys: () -> Unit,
    onClearPlatformKey: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag("uefi_security_tab_body"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        UefiSectionCard("Virtual TPM 2.0 Device (SnapTPM CRB/TIS)") {
            UefiToggleRow(
                label = "Enable Virtual TPM 2.0 (Win11 Required)",
                checked = tpmState.enabled,
                onCheckedChange = onSetTpm2Enabled
            )
            UefiKeyValueRow("Interface", tpmState.interfaceMode, UefiAccentCyan)
            UefiKeyValueRow("Firmware", tpmState.firmwareVersion)
            UefiKeyValueRow("Endorsement Key (EK)", tpmState.endorsementKeyFingerprint.take(24) + "…", UefiAccentMint)
            UefiKeyValueRow("Commands / Clears", "${tpmState.commandCount} cmds • ${tpmState.clearCount} clears")
            Text(
                text = "Last TPM2 Op: ${tpmState.lastCommand}",
                color = UefiTextMuted,
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = onClearTpm2,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("uefi_clear_tpm_btn")
                ) {
                    Text("Clear TPM 2.0 (Regen EK)", fontSize = 10.sp, color = UefiAccentAmber)
                }
            }
            if (tpmState.enabled && tpmState.pcrBankSha256.isNotEmpty()) {
                Text("Active SHA-256 PCR Banks (PCR 0, 1, 4, 7):", color = UefiTextMuted, fontSize = 9.5.sp)
                listOf(0, 1, 4, 7).forEach { idx ->
                    val digest = tpmState.pcrBankSha256[idx].orEmpty()
                    Text(
                        text = "PCR[$idx]: ${digest.take(36)}…",
                        color = Color(0xFF93C5FD),
                        fontSize = 8.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        UefiSectionCard("SnapUEFI Secure Boot & Key Management (PK/KEK/db/dbx)") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                SnapSecureBootMode.entries.forEach { mode ->
                    FilterChip(
                        selected = secureBootState.mode == mode,
                        onClick = { onSetSecureBootMode(mode) },
                        label = { Text(mode.shortLabel, fontSize = 10.sp) },
                        modifier = Modifier.testTag("uefi_sb_mode_${mode.id.lowercase(Locale.US)}")
                    )
                }
            }
            UefiKeyValueRow(
                label = "Win11 Secure Boot Check",
                value = if (secureBootState.passesWin11Check) "PASS (Enforcing)" else "NOT ENFORCING",
                valueColor = if (secureBootState.passesWin11Check) UefiAccentMint else UefiAccentAmber
            )
            UefiKeyValueRow(
                label = "Enrolled Key Stores",
                value = "PK=${secureBootState.pkCount} • KEK=${secureBootState.kekCount} • db=${secureBootState.dbCount} • dbx=${secureBootState.dbxCount}",
                valueColor = UefiAccentCyan
            )
            Text(
                text = secureBootState.lastVerificationStatus,
                color = UefiTextMuted,
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = onEnrollDefaultKeys,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("uefi_enroll_keys_btn")
                ) {
                    Text("Enroll MS + Callison Keys", fontSize = 10.sp)
                }
                OutlinedButton(
                    onClick = onClearPlatformKey,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("uefi_clear_pk_btn")
                ) {
                    Text("Clear PK (Setup Mode)", fontSize = 10.sp, color = UefiAccentAmber)
                }
            }
            SecureBootKeyStore.entries.forEach { store ->
                val entries = secureBootState.keys.filter { it.store == store }
                Text(
                    text = "${store.label} (${entries.size}): " +
                        if (entries.isEmpty()) "Empty" else entries.joinToString(" | ") { it.subject.removePrefix("CN=") },
                    color = Color(0xFFCBD5E1),
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun UefiShellTab(
    state: SnapUefiUiState,
    registers: SnapCoreX86Registers,
    onExecuteCommand: (String) -> Unit
) {
    var cmdInput by remember { mutableStateOf("") }
    val shellListState = rememberLazyListState()
    LaunchedEffect(state.shellLines.size) {
        if (state.shellLines.isNotEmpty()) {
            val last = state.shellLines.lastIndex
            val lastVis = shellListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (last - lastVis > 10) {
                shellListState.scrollToItem(last)
            } else {
                shellListState.animateScrollToItem(last)
            }
        }
    }
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Quick command buttons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("sysinfo", "help", "memmap", "lsblk", "nvram", "regs", "boot", "reboot", "reset-nvram").forEach { quick ->
                Surface(
                    color = UefiBgCard,
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(0.7.dp, UefiBorder),
                    modifier = Modifier.clickable { onExecuteCommand(quick) }
                ) {
                    Text(quick, color = UefiAccentCyan, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                }
            }
        }

        // Live Register Strip
        Text(
            text = String.format(
                Locale.US,
                "REGS: AX=%04X BX=%04X CX=%04X DX=%04X CS:IP=%04X:%04X SP=%04X FL=%04X",
                registers.ax, registers.bx, registers.cx, registers.dx,
                registers.cs, registers.ip, registers.sp, registers.flags
            ),
            color = UefiAccentAmber,
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace
        )

        // Shell Output Log
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF04070E))
                .border(1.dp, UefiBorder, RoundedCornerShape(8.dp))
                .padding(8.dp)
        ) {
            LazyColumn(
                state = shellListState,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(state.shellLines, key = { idx, line -> "${idx}_${line.hashCode()}" }) { _, line ->
                    Text(
                        text = line,
                        color = if (line.startsWith("Shell>")) UefiAccentCyan else Color(0xFFCBD5E1),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 13.sp
                    )
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = cmdInput,
                onValueChange = { cmdInput = it },
                placeholder = { Text("Shell> sysinfo / memmap / lsblk / boot", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("uefi_shell_input")
            )
            Button(
                onClick = {
                    if (cmdInput.isNotBlank()) {
                        onExecuteCommand(cmdInput)
                        cmdInput = ""
                    }
                },
                modifier = Modifier.testTag("uefi_shell_run_button")
            ) {
                Icon(Icons.Default.Send, contentDescription = "Run", modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun UefiSaveExitTab(
    state: SnapUefiUiState,
    onSaveAndReboot: () -> Unit,
    onDiscardChanges: () -> Unit,
    onRestoreDefaults: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        UefiSectionCard("Persist NVRAM & Platform Control") {
            Text(
                text = if (state.hasUnsavedChanges) {
                    "Pending changes detected. Save Changes & Reboot will write NVRAM and cold-reset SnapCore."
                } else {
                    "NVRAM is synchronized (Checksum ${state.nvramChecksumHex})."
                },
                color = if (state.hasUnsavedChanges) UefiAccentAmber else UefiAccentMint,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onSaveAndReboot,
                colors = ButtonDefaults.buttonColors(containerColor = UefiAccentCyan, contentColor = Color(0xFF04101C)),
                modifier = Modifier.fillMaxWidth().testTag("uefi_save_reboot_button")
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save Changes & Reboot (F10)", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = onDiscardChanges,
                modifier = Modifier.fillMaxWidth().testTag("uefi_discard_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Discard Changes", color = UefiTextPrimary, fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = onRestoreDefaults,
                modifier = Modifier.fillMaxWidth().testTag("uefi_restore_defaults_button")
            ) {
                Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Restore Factory Defaults", color = UefiAccentAmber, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun UefiSectionCard(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(UefiBgCard)
            .border(1.dp, UefiBorder, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(title, color = UefiAccentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun UefiKeyValueRow(label: String, value: String, valueColor: Color = UefiTextPrimary) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = UefiTextMuted, fontSize = 10.sp)
        Text(value, color = valueColor, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun UefiToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = UefiTextPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
