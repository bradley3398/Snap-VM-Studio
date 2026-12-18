package com.ruralerides.snapvm.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.AppBrandConfig
import com.ruralerides.snapvm.engine.BootLoopSafeModeGuard
import com.ruralerides.snapvm.engine.QemuOsIsoCatalog
import com.ruralerides.snapvm.engine.SessionProcessWatchdog
import com.ruralerides.snapvm.engine.SnapAiLocalEngine
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import com.ruralerides.snapvm.engine.SnapCaptureAndMacrosEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapPerfPowerEngine
import com.ruralerides.snapvm.engine.SnapShellEngine
import com.ruralerides.snapvm.engine.SnapStorageManager
import com.ruralerides.snapvm.engine.SnapStoreAndAppHubEngine
import com.ruralerides.snapvm.engine.SnapSyncAndSnapboxEngine
import com.ruralerides.snapvm.engine.UniversalDeviceProfiler
import com.ruralerides.snapvm.engine.WineV2SharpnessAndStorageEngine
import kotlinx.coroutines.launch
import java.io.File

enum class SnapOsHubSection(val label: String) {
    OVERVIEW("HAL & Perf"),
    SNAPSHELL("SnapShell"),
    SNAPLINUX("SnapLinux"),
    SNAPSTORE("Store & Apps"),
    QEMU_ISOS("QEMU ISOs"),
    SNAPAI("SnapAI"),
    STORAGE_SYNC("Storage & Sync"),
    THEMES_RECIPES("Themes & Macros")
}

/**
 * SnapVM Studio v2.0 — Unified SnapOS Flagship Workspace Screen.
 *
 * Crisp 120Hz Material 3 obsidian layout (`#0B0F14` / `#121821` with `1.dp` hairline borders,
 * `8.dp` rhythm, `48.dp` touch targets) wiring all 13 v2.0 sections to live engines on `Dispatchers.IO`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapOsUnifiedWorkspaceScreen(
    activeThemeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId,
    onSelectThemeId: (SnapOsThemeAndBrandingEngine.SnapOsThemeId) -> Unit,
    activePowerProfile: SnapPerfPowerEngine.PowerProfile,
    onSelectPowerProfile: (SnapPerfPowerEngine.PowerProfile) -> Unit,
    showHudPill: Boolean,
    onToggleHudPill: () -> Unit,
    onOpenSpotlight: () -> Unit,
    onRequestBackToMain: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedSection by remember { mutableStateOf(SnapOsHubSection.OVERVIEW) }
    var deviceProfile by remember { mutableStateOf<UniversalDeviceProfiler.UniversalDeviceProfile?>(null) }
    var telemetry by remember { mutableStateOf(SnapApiBridgeServer.readDeviceTelemetry(context)) }
    var safeModeState by remember { mutableStateOf(BootLoopSafeModeGuard.readState(context.filesDir, "app")) }
    var storageSummary by remember { mutableStateOf<SnapStorageManager.StorageAuditSummary?>(null) }
    var installedLinux by remember { mutableStateOf(SnapLinuxContainerEngine.listInstalledDistros(context.filesDir)) }
    var unifiedApps by remember { mutableStateOf<List<SnapStoreAndAppHubEngine.UnifiedAppEntry>>(emptyList()) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    // SnapShell state
    var shellInput by remember { mutableStateOf("") }
    val shellLines = remember { mutableStateListOf<String>() }

    // SnapLinux Dual-Pane Provisioner state
    var selectedDesktopProfile by remember { mutableStateOf(SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20) }
    var isProvisioning by remember { mutableStateOf(false) }
    var provisionProgress by remember { mutableFloatStateOf(0f) }
    val provisionLogs = remember { mutableStateListOf<String>() }

    // QEMU ISO download & LAN VNC state
    var downloadingIsoId by remember { mutableStateOf<String?>(null) }
    var isoDownloadProgress by remember { mutableFloatStateOf(0f) }
    var lanVncSession by remember { mutableStateOf<QemuOsIsoCatalog.LanVncShareSession?>(null) }

    // SnapAI state
    var aiEndpoint by remember { mutableStateOf(SnapAiLocalEngine.DEFAULT_LOCAL_ENDPOINT) }
    var aiStatus by remember { mutableStateOf<SnapAiLocalEngine.LocalAiServerStatus?>(null) }
    var aiPrompt by remember { mutableStateOf("") }
    var aiReply by remember { mutableStateOf("") }
    var crashLogInput by remember { mutableStateOf("") }
    var crashReport by remember { mutableStateOf<SnapAiLocalEngine.CrashAnalysisReport?>(null) }
    var mcpOutput by remember { mutableStateOf("") }

    // SnapDrop & DLL Editor state
    var snapDropInfo by remember { mutableStateOf(SnapSyncAndSnapboxEngine.currentSnapDropInfo(context.filesDir)) }
    var dllEntries by remember {
        mutableStateOf(
            listOf(
                WineV2SharpnessAndStorageEngine.DllOverrideEntry("d3d11", WineV2SharpnessAndStorageEngine.DllOverrideMode.NATIVE_THEN_BUILTIN),
                WineV2SharpnessAndStorageEngine.DllOverrideEntry("dxgi", WineV2SharpnessAndStorageEngine.DllOverrideMode.NATIVE_THEN_BUILTIN),
                WineV2SharpnessAndStorageEngine.DllOverrideEntry("winegstreamer", WineV2SharpnessAndStorageEngine.DllOverrideMode.DISABLED)
            )
        )
    }
    var newDllName by remember { mutableStateOf("") }
    var macros by remember { mutableStateOf(SnapCaptureAndMacrosEngine.loadMacros(context.filesDir)) }
    var newMacroCmd by remember { mutableStateOf("") }

    BackHandler(enabled = selectedSection != SnapOsHubSection.OVERVIEW) {
        selectedSection = SnapOsHubSection.OVERVIEW
    }

    LaunchedEffect(Unit) {
        deviceProfile = UniversalDeviceProfiler.probeDevice(context)
        storageSummary = SnapStorageManager.auditAppStorage(context)
        SnapShellEngine.ensureProvisioned(
            filesDir = context.filesDir,
            apiPort = SnapApiBridgeServer.activePort,
            apiToken = SnapApiBridgeServer.sessionToken
        )
        unifiedApps = SnapStoreAndAppHubEngine.scanUnifiedAppDrawer(context.filesDir)
        aiStatus = SnapAiLocalEngine.probeServerStatus(aiEndpoint)
        if (shellLines.isEmpty()) {
            shellLines.add(SnapOsThemeAndBrandingEngine.buildFastfetchMotd(deviceProfile))
            shellLines.add("Type 'help', 'snap-doctor', 'snap-gpu', 'rural', or any POSIX command.")
        }
    }

    val bg = activeThemeId.bgColor()
    val cardBg = activeThemeId.surfaceColor()
    val border = activeThemeId.borderColor()
    val accent = activeThemeId.primaryAccentColor()
    val secondary = activeThemeId.secondaryAccentColor()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("snapos_v2_root")
    ) {
        // Sharp v2.0 Header Strip
        Surface(
            color = cardBg,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${AppBrandConfig.APP_NAME} • ${AppBrandConfig.SUITE_NAME}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = deviceProfile?.shortBadge() ?: "Probing Universal Hardware HAL...",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = onOpenSpotlight,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("snapos_open_spotlight"),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.6f))
                    ) {
                        Icon(Icons.Default.Search, contentDescription = "Open Spotlight", tint = accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Spotlight", color = accent, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onToggleHudPill,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("snapos_toggle_hud_pill"),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        border = BorderStroke(1.dp, if (showHudPill) secondary else border)
                    ) {
                        Text(if (showHudPill) "HUD On" else "HUD Off", color = if (showHudPill) secondary else Color(0xFFCBD5E1), fontSize = 12.sp)
                    }
                }
            }
        }

        // Safe Mode Recovery Banner (Section 1)
        if (safeModeState.safeModeActive) {
            Spacer(Modifier.height(8.dp))
            Surface(
                color = Color(0xFF3F1D1D),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Color(0xFFEF4444)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("safe_mode_recovery_banner")
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, contentDescription = "Safe Mode Active", tint = Color(0xFFFCA5A5))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("Boot-Loop Safe Mode Active (llvmpipe)", fontWeight = FontWeight.Bold, color = Color(0xFFFEE2E2), fontSize = 13.sp)
                            Text("Crashes: ${safeModeState.consecutiveCrashes} • ${safeModeState.lastCrashReason}", color = Color(0xFFFECACA), fontSize = 11.sp, maxLines = 2)
                        }
                    }
                    Button(
                        onClick = {
                            safeModeState = BootLoopSafeModeGuard.clearSafeMode(context.filesDir, "app")
                            statusNotice = "Safe Mode cleared. Normal GPU driver path restored."
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("safe_mode_clear_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                    ) {
                        Text("Exit Safe Mode", fontSize = 12.sp)
                    }
                }
            }
        }

        statusNotice?.let { notice ->
            Spacer(Modifier.height(6.dp))
            Surface(
                color = secondary.copy(alpha = 0.14f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, secondary.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = notice,
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Horizontal Section Pill Rail (48.dp minimum height)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SnapOsHubSection.entries.forEach { sec ->
                val selected = sec == selectedSection
                FilterChip(
                    selected = selected,
                    onClick = { selectedSection = sec },
                    label = { Text(sec.label, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("snapos_tab_${sec.name.lowercase()}"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = accent.copy(alpha = 0.22f),
                        selectedLabelColor = accent,
                        containerColor = cardBg,
                        labelColor = Color(0xFFCBD5E1)
                    ),
                    border = BorderStroke(1.dp, if (selected) accent else border)
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            when (selectedSection) {
                SnapOsHubSection.OVERVIEW -> {
                    item {
                        val prof = deviceProfile
                        SharpSectionCard(title = "Universal Device HAL (Zero Hardcoding)", icon = Icons.Default.Memory, cardBg = cardBg, border = border, accent = accent) {
                            if (prof == null) {
                                Text("Probing sysfs CPU topology, EGL GPU vendor, and kernel page size...", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            } else {
                                KeyValueRow("Device / SDK", "${prof.manufacturer} ${prof.model} (API ${prof.sdkInt})")
                                KeyValueRow("CPU Clusters", "${prof.cpuTopology.summary()} | PerfMask=[${prof.cpuTopology.performanceAndPrimeMask}]")
                                KeyValueRow("GPU HAL Route", "${prof.gpuVendorFamily.displayName} -> ${prof.recommendedGpuPath.label}")
                                KeyValueRow("Page Size & RAM", "${prof.kernel.pageSizeBytes / 1024} KB Pages (16KB=${prof.kernel.is16KbPageDevice}) • ${prof.totalRamMb} MB (${prof.ramTier.label})")
                                KeyValueRow("Kernel Sync", "SSBS=${prof.kernel.hasArm64Ssbs} • fsync=${prof.kernel.supportsFsync} • ntsync=${prof.kernel.supportsNtsync} • esync=${prof.kernel.supportsEsync}")
                                KeyValueRow("SnapAPI Bridge", if (SnapApiBridgeServer.isRunning()) "Online 127.0.0.1:${SnapApiBridgeServer.activePort}" else "Stopped")
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            deviceProfile = UniversalDeviceProfiler.probeDevice(context)
                                            telemetry = SnapApiBridgeServer.readDeviceTelemetry(context)
                                            statusNotice = "Universal HAL & Telemetry refreshed."
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("hal_refresh_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Refresh HAL", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Re-Probe HAL", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val stopped = SessionProcessWatchdog.panicStopAll(context)
                                            statusNotice = "Watchdog Panic Stop complete ($stopped active processes reaped, stale locks cleaned)."
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("watchdog_panic_stop_btn"),
                                    border = BorderStroke(1.dp, Color(0xFFEF4444))
                                ) {
                                    Text("Panic Stop All", color = Color(0xFFFCA5A5))
                                }
                            }
                        }
                    }

                    item {
                        val topo = deviceProfile?.cpuTopology ?: UniversalDeviceProfiler.probeCpuTopology()
                        val tuning = SnapPerfPowerEngine.resolveTuning(activePowerProfile, topo, telemetry.batteryTempC)
                        SharpSectionCard(title = "SnapPerf Power Profiles & Thermal Guard", icon = Icons.Default.Speed, cardBg = cardBg, border = border, accent = secondary) {
                            Text(tuning.notificationSummary, color = Color(0xFFE2E8F0), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            Spacer(Modifier.height(8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SnapPerfPowerEngine.PowerProfile.entries.forEach { prof ->
                                    val selected = prof == activePowerProfile
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            onSelectPowerProfile(prof)
                                            statusNotice = "Power Profile switched to ${prof.label}"
                                        },
                                        label = { Text("${prof.label} (${prof.targetFpsCap}Hz)") },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("perf_profile_${prof.id}"),
                                        border = BorderStroke(1.dp, if (selected) secondary else border)
                                    )
                                }
                            }
                        }
                    }

                    item {
                        deviceProfile?.oemGuide?.let { guide ->
                            SharpSectionCard(title = "OEM Phantom Process Killer Guide (${guide.manufacturer})", icon = Icons.Default.Security, cardBg = cardBg, border = border, accent = accent) {
                                Text(guide.title, fontWeight = FontWeight.SemiBold, color = Color(0xFFF1F5F9), fontSize = 13.sp)
                                Spacer(Modifier.height(4.dp))
                                guide.steps.forEachIndexed { idx, step ->
                                    Text("${idx + 1}. $step", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(guide.adbCommandHint, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = Color(0xFF94A3B8))
                            }
                        }
                    }
                }

                SnapOsHubSection.SNAPSHELL -> {
                    item {
                        SharpSectionCard(title = "SnapShell — Self-Contained POSIX Terminal", icon = Icons.Default.Terminal, cardBg = cardBg, border = border, accent = accent) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("snap-doctor", "snap-gpu", "snap-battery", "snap-share", "snap-export", "rural", "snapvm-about", "help").forEach { cmd ->
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                val res = SnapShellEngine.executeCommand(context, cmd, deviceProfile)
                                                shellLines.add("$ $cmd")
                                                if (res.stdout.isNotBlank()) shellLines.add(res.stdout)
                                                if (res.stderr.isNotBlank()) shellLines.add("[stderr] ${res.stderr}")
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("snapshell_quick_$cmd"),
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        border = BorderStroke(1.dp, border)
                                    ) {
                                        Text(cmd, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = accent)
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Surface(
                                color = Color(0xFF06090D),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    shellLines.takeLast(24).forEach { line ->
                                        Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFFCBD5E1))
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = shellInput,
                                    onValueChange = { shellInput = it },
                                    label = { Text("POSIX / snap-* command") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("snapshell_input")
                                )
                                Button(
                                    onClick = {
                                        val cmd = shellInput.trim()
                                        if (cmd.isNotEmpty()) {
                                            shellInput = ""
                                            scope.launch {
                                                val res = SnapShellEngine.executeCommand(context, cmd, deviceProfile)
                                                shellLines.add("$ $cmd")
                                                if (res.stdout.isNotBlank()) shellLines.add(res.stdout)
                                                if (res.stderr.isNotBlank()) shellLines.add("[stderr] ${res.stderr}")
                                            }
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("snapshell_run_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Run command", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                SnapOsHubSection.SNAPLINUX -> {
                    item {
                        SharpSectionCard(title = "Desktop GUI Profile (HiDPI + FreeType LCD + PulseAudio)", icon = Icons.Default.Computer, cardBg = cardBg, border = border, accent = accent) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SnapLinuxContainerEngine.DesktopGuiProfile.entries.forEach { profile ->
                                    val selected = profile == selectedDesktopProfile
                                    FilterChip(
                                        selected = selected,
                                        onClick = { selectedDesktopProfile = profile },
                                        label = { Text("${profile.label} (~${profile.approxRamMb}MB)") },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("linux_desktop_${profile.id}")
                                    )
                                }
                            }
                            if (isProvisioning || provisionLogs.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(progress = { provisionProgress }, modifier = Modifier.fillMaxWidth(), color = secondary)
                                Spacer(Modifier.height(6.dp))
                                Surface(color = Color(0xFF06090D), shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, border), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        provisionLogs.takeLast(8).forEach { log ->
                                            Text(log, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFF94A3B8))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    items(SnapLinuxContainerEngine.DISTRO_CATALOG, key = { it.id }) { distro ->
                        val installed = installedLinux.firstOrNull { it.distro.id == distro.id }
                        SharpSectionCard(title = "${distro.displayName} (${distro.pkgManager.binary})", icon = Icons.Default.Dns, cardBg = cardBg, border = border, accent = if (installed != null) secondary else accent) {
                            Text(distro.description, color = Color(0xFFCBD5E1), fontSize = 12.sp)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !isProvisioning,
                                    onClick = {
                                        scope.launch {
                                            isProvisioning = true
                                            provisionLogs.clear()
                                            val result = SnapLinuxContainerEngine.provisionDistroWorkspace(
                                                context = context,
                                                distro = distro,
                                                desktopProfile = selectedDesktopProfile,
                                                themeId = activeThemeId
                                            ) { step ->
                                                provisionProgress = step.progressFraction
                                                provisionLogs.add("[${step.stepIndex}/${step.totalSteps}] ${step.stepTitle}: ${step.logLine}")
                                            }
                                            isProvisioning = false
                                            installedLinux = SnapLinuxContainerEngine.listInstalledDistros(context.filesDir)
                                            unifiedApps = SnapStoreAndAppHubEngine.scanUnifiedAppDrawer(context.filesDir)
                                            statusNotice = result.fold(
                                                onSuccess = { "Provisioned ${it.distro.displayName} with ${it.desktopProfile.label}" },
                                                onFailure = { "Provisioning failed: ${it.message}" }
                                            )
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("provision_distro_${distro.id}"),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                ) {
                                    Text(if (installed != null) "Re-Sync ${selectedDesktopProfile.id.uppercase()}" else "Provision (${distro.approxSizeMb} MB)")
                                }
                                if (installed != null) {
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                val snap = SnapLinuxContainerEngine.createTimeMachineSnapshot(context.filesDir, distro.id)
                                                statusNotice = snap.fold(
                                                    onSuccess = { "Time Machine snapshot saved: ${it.name}" },
                                                    onFailure = { "Snapshot failed: ${it.message}" }
                                                )
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("snapshot_distro_${distro.id}")
                                    ) {
                                        Text("Time Machine Snapshot")
                                    }
                                }
                            }
                        }
                    }
                }

                SnapOsHubSection.SNAPSTORE -> {
                    item {
                        SharpSectionCard(title = "SnapStore — One-Tap SnapDev Stacks", icon = Icons.Default.Build, cardBg = cardBg, border = border, accent = accent) {
                            SnapStoreAndAppHubEngine.SNAPDEV_STACKS.forEach { stack ->
                                val cmd = SnapStoreAndAppHubEngine.buildInstallCommand(SnapLinuxContainerEngine.PackageManagerKind.APT, stack.packages)
                                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    Text("${stack.title} [${stack.category}]", fontWeight = FontWeight.Bold, color = Color(0xFFF1F5F9), fontSize = 13.sp)
                                    Text(stack.summary, color = Color(0xFF94A3B8), fontSize = 11.sp)
                                    Text(cmd, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = secondary)
                                }
                                HorizontalDivider(color = border)
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "Unified SnapOS App Drawer (${unifiedApps.size} Entries)", icon = Icons.Default.PlayArrow, cardBg = cardBg, border = border, accent = secondary) {
                            if (unifiedApps.isEmpty()) {
                                Text("No desktop apps discovered yet. Provision a SnapLinux distro or Wine container.", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            } else {
                                unifiedApps.take(20).forEach { app ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${app.name} [${app.world.label}]", fontWeight = FontWeight.SemiBold, color = Color(0xFFF1F5F9), fontSize = 13.sp)
                                            Text(app.subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    val res = SnapShellEngine.executeCommand(context, app.execCommand, deviceProfile)
                                                    statusNotice = res.stdout.ifBlank { "Executed ${app.name}" }.take(140)
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("Run", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SnapOsHubSection.QEMU_ISOS -> {
                    item {
                        val smartAdapter = QemuOsIsoCatalog.selectSmartDisplayAdapter(
                            arch = QemuOsIsoCatalog.GuestArch.AARCH64,
                            guestOsHint = "Linux",
                            deviceProfile = deviceProfile,
                            safeMode = safeModeState.safeModeActive
                        )
                        val edid = QemuOsIsoCatalog.resolveEdidResolutionForViewport(1920, 1080)
                        val sampleFwd = QemuOsIsoCatalog.buildVirtioNetArgs(listOf(QemuOsIsoCatalog.PortForwardRule("tcp", 2222, 22, "SSH")))
                        SharpSectionCard(title = "QEMU Smart Hardware & LAN VNC/SPICE", icon = Icons.Default.Computer, cardBg = cardBg, border = border, accent = accent) {
                            KeyValueRow("Smart Display Adapter", "${smartAdapter.label} (${smartAdapter.qemuDeviceArg})")
                            KeyValueRow("EDID Viewport Match", "${edid.first}x${edid.second}")
                            KeyValueRow("VirtIO-Net HostFwd", sampleFwd.joinToString(" "))
                            KeyValueRow("VirtIO-9p Mount Tag", "snapshared -> ~/SnapShared")
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = {
                                    val ip = SnapSyncAndSnapboxEngine.resolveDeviceLanIpv4()
                                    lanVncSession = QemuOsIsoCatalog.createLanVncShareSession(ip, 5900, useSpice = false)
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("qemu_lan_vnc_pin_btn"),
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                            ) {
                                Text("Generate One-Time LAN VNC PIN")
                            }
                            lanVncSession?.let { s ->
                                Spacer(Modifier.height(6.dp))
                                Text("VNC PIN: ${s.oneTimePin} | URI: ${s.qrPayload}", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = secondary)
                            }
                        }
                    }

                    items(QemuOsIsoCatalog.VERIFIED_OPEN_SOURCE_ISOS, key = { it.id }) { iso ->
                        val localFile = QemuOsIsoCatalog.installedIsoFile(context, iso)
                        SharpSectionCard(title = "${iso.name} ${iso.version} (${iso.arch.label})", icon = Icons.Default.CloudDownload, cardBg = cardBg, border = border, accent = if (localFile != null) secondary else accent) {
                            Text("${iso.description} • ~${iso.approxSizeMb} MB • ${iso.license}", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                            if (downloadingIsoId == iso.id) {
                                Spacer(Modifier.height(6.dp))
                                LinearProgressIndicator(progress = { isoDownloadProgress }, modifier = Modifier.fillMaxWidth(), color = accent)
                            }
                            Spacer(Modifier.height(6.dp))
                            Button(
                                enabled = downloadingIsoId == null,
                                onClick = {
                                    scope.launch {
                                        downloadingIsoId = iso.id
                                        isoDownloadProgress = 0f
                                        val res = QemuOsIsoCatalog.downloadIso(context, iso) { dl, total ->
                                            isoDownloadProgress = if (total > 0L) (dl.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0.5f
                                        }
                                        downloadingIsoId = null
                                        statusNotice = res.fold(
                                            onSuccess = { "Downloaded & SHA-256 verified: ${it.name}" },
                                            onFailure = { "ISO download error: ${it.message}" }
                                        )
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("download_iso_${iso.id}"),
                                colors = ButtonDefaults.buttonColors(containerColor = if (localFile != null) secondary else accent, contentColor = Color(0xFF0B0F14))
                            ) {
                                Text(if (localFile != null) "Verified (${localFile.length() / (1024 * 1024)} MB) — Re-Download" else "Download ISO (${iso.approxSizeMb} MB)")
                            }
                        }
                    }
                }

                SnapOsHubSection.SNAPAI -> {
                    item {
                        SharpSectionCard(title = "SnapAI — Local / LAN OpenAI-Compatible Runtime", icon = Icons.Default.AutoAwesome, cardBg = cardBg, border = border, accent = accent) {
                            OutlinedTextField(
                                value = aiEndpoint,
                                onValueChange = { aiEndpoint = it },
                                label = { Text("Ollama / llama.cpp Endpoint (Local or LAN)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("snapai_endpoint_input")
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            aiStatus = SnapAiLocalEngine.probeServerStatus(aiEndpoint)
                                            statusNotice = "SnapAI probe: ${aiStatus?.detail}"
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("snapai_probe_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                ) { Text("Probe Server") }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val mcp = SnapAiLocalEngine.executeMcpWorkspaceTool(context.filesDir, "list_files")
                                            mcpOutput = "[MCP list_files ~/SnapShared]\n${mcp.output}"
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("snapai_mcp_list_btn")
                                ) { Text("MCP List SnapShared") }
                            }
                            aiStatus?.let { st ->
                                Spacer(Modifier.height(6.dp))
                                Text("Status: ${if (st.isOnline) "ONLINE" else "OFFLINE"} • ${st.detail}", color = if (st.isOnline) secondary else Color(0xFFFCA5A5), fontSize = 12.sp)
                            }
                            if (mcpOutput.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(mcpOutput, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFFCBD5E1))
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = aiPrompt,
                                onValueChange = { aiPrompt = it },
                                label = { Text("Ask Local SnapAI") },
                                modifier = Modifier.fillMaxWidth().testTag("snapai_prompt_input")
                            )
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = {
                                    scope.launch {
                                        val model = aiStatus?.availableModels?.firstOrNull() ?: "qwen2.5-coder:1.5b"
                                        aiReply = SnapAiLocalEngine.queryLocalCompletion(aiPrompt, model, aiEndpoint)
                                            .getOrElse { "Offline/Error: ${it.message}" }
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("snapai_send_btn")
                            ) { Text("Send Query") }
                            if (aiReply.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(aiReply, color = Color(0xFFE2E8F0), fontSize = 12.sp)
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "Deterministic Crash Log Analyzer", icon = Icons.Default.Warning, cardBg = cardBg, border = border, accent = secondary) {
                            OutlinedTextField(
                                value = crashLogInput,
                                onValueChange = { crashLogInput = it },
                                label = { Text("Paste Wine / QEMU / Android crash line") },
                                modifier = Modifier.fillMaxWidth().testTag("crash_analyzer_input")
                            )
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = { crashReport = SnapAiLocalEngine.analyzeCrashLog(crashLogInput) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("crash_analyzer_run_btn")
                            ) { Text("Analyze Crash Log") }
                            crashReport?.let { r ->
                                Spacer(Modifier.height(6.dp))
                                Text("[${r.severity}] ${r.rootCauseTitle}", fontWeight = FontWeight.Bold, color = accent, fontSize = 13.sp)
                                Text("Action: ${r.recommendedAction}", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                            }
                        }
                    }
                }

                SnapOsHubSection.STORAGE_SYNC -> {
                    item {
                        SharpSectionCard(title = "SnapStorage Manager (StatFs 3x Guard)", icon = Icons.Default.Storage, cardBg = cardBg, border = border, accent = accent) {
                            val st = storageSummary
                            if (st != null) {
                                KeyValueRow("Device Free Space", "${st.availableBytes / (1024 * 1024)} MB")
                                KeyValueRow("App Total Usage", "${st.totalAppBytes / (1024 * 1024)} MB (Stale locks cleaned: ${st.staleLocksCleaned})")
                                Spacer(Modifier.height(4.dp))
                                st.categories.forEach { cat ->
                                    KeyValueRow(cat.label, "${cat.bytes / (1024 * 1024)} MB (${cat.fileCount} files)")
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            val freed = SnapStorageManager.compactCachesAndTemp(context)
                                            storageSummary = SnapStorageManager.auditAppStorage(context)
                                            statusNotice = "Reclaimed ${freed / 1024} KB of cache & temp files."
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("storage_compact_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                ) {
                                    Icon(Icons.Default.DeleteSweep, contentDescription = "Compact", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Compact Caches")
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val firstPrefix = context.filesDir.listFiles()?.firstOrNull { it.isDirectory && it.name.startsWith("wine_prefix") }
                                            if (firstPrefix != null) {
                                                val res = WineV2SharpnessAndStorageEngine.backupContainerSavesToSnapShared(context.filesDir, firstPrefix, firstPrefix.name)
                                                statusNotice = res.summary
                                            } else {
                                                statusNotice = "No Wine prefix created yet to back up saves."
                                            }
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("backup_wine_saves_btn")
                                ) { Text("Backup Saves") }
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "SnapDrop LAN Server & Portable .snapbox v2", icon = Icons.Default.Share, cardBg = cardBg, border = border, accent = secondary) {
                            Text(
                                text = if (snapDropInfo.isRunning) "LIVE: ${snapDropInfo.url} (PIN: ${snapDropInfo.pin})" else "SnapDrop LAN HTTP server is stopped.",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = if (snapDropInfo.isRunning) secondary else Color(0xFF94A3B8)
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        snapDropInfo = if (snapDropInfo.isRunning) {
                                            SnapSyncAndSnapboxEngine.stopSnapDropServer()
                                            SnapSyncAndSnapboxEngine.currentSnapDropInfo(context.filesDir)
                                        } else {
                                            SnapSyncAndSnapboxEngine.startSnapDropServer(context.filesDir)
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("snapdrop_toggle_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = secondary, contentColor = Color(0xFF0B0F14))
                                ) { Text(if (snapDropInfo.isRunning) "Stop SnapDrop" else "Start SnapDrop LAN") }

                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val res = SnapSyncAndSnapboxEngine.exportSnapboxV2(
                                                filesDir = context.filesDir,
                                                containerName = "SnapVM_Workspace",
                                                engineDomain = "WINE",
                                                sourceFiles = emptyList(),
                                                deviceProfile = deviceProfile
                                            )
                                            statusNotice = res.fold(
                                                onSuccess = { "Exported portable v2 bundle: ${it.name}" },
                                                onFailure = { "Export failed: ${it.message}" }
                                            )
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("export_snapbox_v2_btn")
                                ) { Text("Export .snapbox v2") }
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "Visual DLL Override Editor (WINEDLLOVERRIDES)", icon = Icons.Default.FolderShared, cardBg = cardBg, border = border, accent = accent) {
                            Text(
                                text = "WINEDLLOVERRIDES=${WineV2SharpnessAndStorageEngine.serializeDllOverrides(dllEntries)}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = accent
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = newDllName,
                                    onValueChange = { newDllName = it },
                                    label = { Text("DLL name (e.g. d3d9)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("dll_override_input")
                                )
                                Button(
                                    onClick = {
                                        val clean = newDllName.trim()
                                        if (clean.isNotEmpty()) {
                                            dllEntries = dllEntries + WineV2SharpnessAndStorageEngine.DllOverrideEntry(clean, WineV2SharpnessAndStorageEngine.DllOverrideMode.NATIVE_THEN_BUILTIN)
                                            newDllName = ""
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("dll_override_add_btn")
                                ) { Text("Add") }
                            }
                        }
                    }
                }

                SnapOsHubSection.THEMES_RECIPES -> {
                    item {
                        SharpSectionCard(title = "Unified SnapOS Cross-World Themes", icon = Icons.Default.Palette, cardBg = cardBg, border = border, accent = accent) {
                            SnapOsThemeAndBrandingEngine.SnapOsThemeId.entries.forEach { theme ->
                                val selected = theme == activeThemeId
                                Surface(
                                    onClick = {
                                        onSelectThemeId(theme)
                                        statusNotice = "Applied unified theme: ${theme.displayName}"
                                    },
                                    color = if (selected) theme.primaryAccentColor().copy(alpha = 0.16f) else Color(0xFF0A0E14),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, if (selected) theme.primaryAccentColor() else border),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                        .heightIn(min = 48.dp)
                                        .testTag("snapos_theme_${theme.id}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(theme.displayName, fontWeight = FontWeight.Bold, color = theme.primaryAccentColor(), fontSize = 13.sp)
                                            Text(theme.subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
                                        }
                                        if (selected) {
                                            Icon(Icons.Default.CheckCircle, contentDescription = "Selected", tint = theme.secondaryAccentColor())
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "Workspace Recipes & Lifecycle Macros", icon = Icons.Default.AutoAwesome, cardBg = cardBg, border = border, accent = secondary) {
                            SnapCaptureAndMacrosEngine.BUILTIN_WORKSPACE_RECIPES.forEach { rec ->
                                Text("${rec.title} — ${rec.engineSummary}", fontWeight = FontWeight.Bold, color = Color(0xFFF1F5F9), fontSize = 13.sp)
                                Text(rec.subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
                                Spacer(Modifier.height(4.dp))
                            }
                            HorizontalDivider(color = border, modifier = Modifier.padding(vertical = 6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = newMacroCmd,
                                    onValueChange = { newMacroCmd = it },
                                    label = { Text("Add onBoot macro command") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("macro_cmd_input")
                                )
                                Button(
                                    onClick = {
                                        val cmd = newMacroCmd.trim()
                                        if (cmd.isNotEmpty()) {
                                            val updated = macros + SnapCaptureAndMacrosEngine.ContainerMacro(
                                                id = "m_${System.currentTimeMillis()}",
                                                containerScope = "global",
                                                hook = SnapCaptureAndMacrosEngine.MacroLifecycleHook.ON_BOOT,
                                                command = cmd
                                            )
                                            macros = updated
                                            SnapCaptureAndMacrosEngine.saveMacros(context.filesDir, updated)
                                            newMacroCmd = ""
                                            statusNotice = "Saved onBoot macro."
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("macro_add_btn")
                                ) { Text("Save") }
                            }
                            macros.forEach { m ->
                                Text("• [${m.hook.key}] ${m.command}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFFCBD5E1))
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "${AppBrandConfig.BRAND_ORG} • Open-Source Credits", icon = Icons.Default.CheckCircle, cardBg = cardBg, border = border, accent = accent) {
                            Text("Architected by ${AppBrandConfig.CREATOR_NAME} (${AppBrandConfig.LICENSE_SPDX})", color = Color(0xFFF1F5F9), fontSize = 12.sp)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { SnapApiBridgeServer.openSafeExternalUrl(context, AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("open_rural_erides_youtube_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = secondary, contentColor = Color(0xFF0B0F14))
                                ) { Text("Rural Erides YouTube") }
                                OutlinedButton(
                                    onClick = { SnapApiBridgeServer.openSafeExternalUrl(context, AppBrandConfig.GITHUB_REPO_URL) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("open_github_repo_btn")
                                ) { Text("GitHub Repo") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SharpSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    cardBg: Color,
    border: Color,
    accent: Color,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = cardBg),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC))
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun KeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = Color(0xFF94A3B8), fontSize = 12.sp, modifier = Modifier.weight(0.42f))
        Text(value, color = Color(0xFFE2E8F0), fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(0.58f))
    }
}
