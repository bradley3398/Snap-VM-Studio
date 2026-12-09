package com.ruralerides.snapvm.ui.screens.snapcore

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.PciBusTraceEntry
import com.ruralerides.snapvm.engine.SnapAccelBackend
import com.ruralerides.snapvm.engine.SnapAccelHostCapabilities
import com.ruralerides.snapvm.engine.SnapAcpiPowerAction
import com.ruralerides.snapvm.engine.SnapDriverSourceFile
import com.ruralerides.snapvm.engine.SnapDriversFullValidationReport
import com.ruralerides.snapvm.engine.SnapDriversHardwareSpec
import com.ruralerides.snapvm.engine.SnapDriversIsoBuildResult
import com.ruralerides.snapvm.engine.SnapGpuDriverProfile
import com.ruralerides.snapvm.engine.SnapGpuLoadedDriverState
import com.ruralerides.snapvm.engine.SnapGuestAgentState
import com.ruralerides.snapvm.engine.SnapJitTelemetry
import com.ruralerides.snapvm.engine.SnapNvmeQueueMetrics
import com.ruralerides.snapvm.engine.SnapPciDeviceState
import com.ruralerides.snapvm.engine.SnapSmpCoreState
import com.ruralerides.snapvm.engine.Win11ReadinessReport
import java.util.Locale

private val DrvCardBg = Color(0xFF131C2E)
private val DrvBorder = Color(0xFF26354E)
private val DrvCyan = Color(0xFF38BDF8)
private val DrvMint = Color(0xFF34D399)
private val DrvAmber = Color(0xFFFBBF24)
private val DrvAeroBlue = Color(0xFF60A5FA)
private val DrvText = Color(0xFFF1F5F9)
private val DrvMuted = Color(0xFF94A3B8)

private enum class DriversStudioSubTab(val label: String) {
    BUILD_ISO("Build & ISO"),
    PCI_MMIO("PCI & MMIO"),
    TRACE("Trace Log"),
    GUEST_AGENT("Guest Agent"),
    WIN11_ACCEL("Win11 & Accel"),
    SOURCES("Source Suite")
}

/**
 * Full-Suite SnapDrivers Studio Panel — 8-Device Paravirtual Driver Suite (Windows x86/x64/ARM64 + Linux),
 * WDDM 1.1 / WDDM 2.0 Toggle, Multi-Dir ISO-9660+Joliet Builder, Cloud WDK Kit, Live PCI/MMIO Inspector,
 * Real-Time Bus Trace Log, SnapGuestAgent Center, and Windows 11 Readiness + SnapAccel HUD.
 */
@Composable
fun SnapDriversStudioPanel(
    sourceFiles: List<SnapDriverSourceFile>,
    validationReport: SnapDriversFullValidationReport?,
    isoBuildResult: SnapDriversIsoBuildResult?,
    driverRuntimeState: SnapGpuLoadedDriverState,
    gpuProfile: SnapGpuDriverProfile,
    pciDevices: List<SnapPciDeviceState>,
    pciTraceLog: List<PciBusTraceEntry>,
    guestAgentState: SnapGuestAgentState,
    nvmeMetrics: SnapNvmeQueueMetrics,
    win11Readiness: Win11ReadinessReport,
    hostCaps: SnapAccelHostCapabilities,
    accelBackend: SnapAccelBackend,
    jitTelemetry: SnapJitTelemetry,
    smpCores: List<SnapSmpCoreState>,
    hugepagesEnabled: Boolean,
    onSelectGpuProfile: (SnapGpuDriverProfile) -> Unit,
    onBuildAndMountIso: () -> Unit,
    onRunValidator: () -> Unit,
    onExportIso: () -> Unit,
    onExportCloudWdkZip: () -> Unit,
    onLoadDriverFromCd0: () -> Unit,
    onToggleAeroGlass: () -> Unit,
    onProbePciBus: () -> Unit,
    onClearPciTrace: () -> Unit,
    onSetBalloonReclaimMb: (Int) -> Unit,
    onRunNvmeIoTest: () -> Unit,
    onToggleAutoResize: (Boolean) -> Unit,
    onToggleSeamlessPointer: (Boolean) -> Unit,
    onToggleClipboardSync: (Boolean) -> Unit,
    onPushHostClipboard: (String) -> Unit,
    onPullGuestClipboard: () -> Unit,
    onSyncClock: () -> Unit,
    onPushResizePreset: (Int, Int) -> Unit,
    onSendAcpiPower: (SnapAcpiPowerAction) -> Unit,
    onSelectAccelBackend: (SnapAccelBackend) -> Unit,
    onSelectSmpCount: (Int) -> Unit,
    onToggleHugepages: (Boolean) -> Unit,
    onCreateWin11Vm: (Boolean) -> Unit,
    onExportAvfJson: () -> Unit,
    onExportWhpxBat: () -> Unit,
    onExportKvmSh: () -> Unit
) {
    var activeSubTab by remember { mutableStateOf(DriversStudioSubTab.BUILD_ISO) }
    var selectedFileIdx by remember { mutableIntStateOf(0) }
    val activeFile = sourceFiles.getOrNull(selectedFileIdx) ?: sourceFiles.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Sub-Tab Selector Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            DriversStudioSubTab.entries.forEach { tab ->
                FilterChip(
                    selected = activeSubTab == tab,
                    onClick = { activeSubTab = tab },
                    label = {
                        val badge = when (tab) {
                            DriversStudioSubTab.PCI_MMIO -> " (${pciDevices.size})"
                            DriversStudioSubTab.TRACE -> " (${pciTraceLog.size})"
                            DriversStudioSubTab.WIN11_ACCEL -> " ${win11Readiness.passedCount}/${win11Readiness.totalCount}"
                            else -> ""
                        }
                        Text("${tab.label}$badge", fontSize = 10.sp)
                    },
                    modifier = Modifier.testTag("snapdrivers_subtab_${tab.name.lowercase(Locale.US)}")
                )
            }
        }

        when (activeSubTab) {
            DriversStudioSubTab.BUILD_ISO -> {
                BuildAndIsoSection(
                    gpuProfile = gpuProfile,
                    validationReport = validationReport,
                    isoBuildResult = isoBuildResult,
                    driverRuntimeState = driverRuntimeState,
                    onSelectGpuProfile = onSelectGpuProfile,
                    onBuildAndMountIso = onBuildAndMountIso,
                    onRunValidator = onRunValidator,
                    onExportIso = onExportIso,
                    onExportCloudWdkZip = onExportCloudWdkZip,
                    onLoadDriverFromCd0 = onLoadDriverFromCd0,
                    onToggleAeroGlass = onToggleAeroGlass
                )
            }

            DriversStudioSubTab.PCI_MMIO -> {
                SnapPciMmioInspectorSubPanel(
                    devices = pciDevices,
                    nvmeMetrics = nvmeMetrics,
                    guestAgentState = guestAgentState,
                    onProbeBus = onProbePciBus,
                    onSetBalloonReclaimMb = onSetBalloonReclaimMb,
                    onRunNvmeIoTest = onRunNvmeIoTest
                )
            }

            DriversStudioSubTab.TRACE -> {
                SnapPciTraceLogSubPanel(
                    traceLog = pciTraceLog,
                    onClearLog = onClearPciTrace
                )
            }

            DriversStudioSubTab.GUEST_AGENT -> {
                SnapGuestAgentSubPanel(
                    state = guestAgentState,
                    onToggleAutoResize = onToggleAutoResize,
                    onToggleSeamlessPointer = onToggleSeamlessPointer,
                    onToggleClipboardSync = onToggleClipboardSync,
                    onPushHostClipboard = onPushHostClipboard,
                    onPullGuestClipboard = onPullGuestClipboard,
                    onSyncClock = onSyncClock,
                    onPushResizePreset = onPushResizePreset,
                    onSendAcpiPower = onSendAcpiPower
                )
            }

            DriversStudioSubTab.WIN11_ACCEL -> {
                SnapWin11AndAccelSubPanel(
                    readiness = win11Readiness,
                    hostCaps = hostCaps,
                    activeBackend = accelBackend,
                    jitTelemetry = jitTelemetry,
                    smpCores = smpCores,
                    hugepagesEnabled = hugepagesEnabled,
                    onSelectBackend = onSelectAccelBackend,
                    onSelectSmpCount = onSelectSmpCount,
                    onToggleHugepages = onToggleHugepages,
                    onCreateWin11Vm = onCreateWin11Vm,
                    onExportAvfJson = onExportAvfJson,
                    onExportWhpxBat = onExportWhpxBat,
                    onExportKvmSh = onExportKvmSh
                )
            }

            DriversStudioSubTab.SOURCES -> {
                SourceSuiteBrowserSection(
                    sourceFiles = sourceFiles,
                    selectedFileIdx = selectedFileIdx,
                    activeFile = activeFile,
                    onSelectFile = { selectedFileIdx = it }
                )
            }
        }
    }
}

@Composable
private fun BuildAndIsoSection(
    gpuProfile: SnapGpuDriverProfile,
    validationReport: SnapDriversFullValidationReport?,
    isoBuildResult: SnapDriversIsoBuildResult?,
    driverRuntimeState: SnapGpuLoadedDriverState,
    onSelectGpuProfile: (SnapGpuDriverProfile) -> Unit,
    onBuildAndMountIso: () -> Unit,
    onRunValidator: () -> Unit,
    onExportIso: () -> Unit,
    onExportCloudWdkZip: () -> Unit,
    onLoadDriverFromCd0: () -> Unit,
    onToggleAeroGlass: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Header + WDDM 1.1 / WDDM 2.0 Profile Toggle + Build Controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.horizontalGradient(listOf(Color(0xFF0E223D), Color(0xFF162C46), Color(0xFF12233B))))
                .border(1.dp, DrvCyan.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SnapDrivers Studio • 8-Device Paravirtual Suite",
                        color = DrvCyan,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Author: ${SnapDriversHardwareSpec.AUTHOR} • Ver ${SnapDriversHardwareSpec.DRIVER_VERSION_STRING}",
                        color = DrvMuted,
                        fontSize = 9.5.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (driverRuntimeState.aeroGlassEnabled) DrvAeroBlue.copy(alpha = 0.25f) else Color(0xFF1E293B))
                        .border(1.dp, if (driverRuntimeState.aeroGlassEnabled) DrvAeroBlue else DrvBorder, RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = if (driverRuntimeState.aeroGlassEnabled) gpuProfile.shortLabel.uppercase(Locale.US) else "VEN_534E",
                        color = if (driverRuntimeState.aeroGlassEnabled) Color(0xFFBAE6FD) else DrvMuted,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            // Switchable WDDM 1.1 (Win7 Aero) vs WDDM 2.0 (Win11 DX12) Profile Toggle
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SnapGpuDriverProfile.entries.forEach { profile ->
                    FilterChip(
                        selected = gpuProfile == profile,
                        onClick = { onSelectGpuProfile(profile) },
                        label = { Text(profile.shortLabel, fontSize = 9.5.sp) },
                        modifier = Modifier.testTag("snapgpu_profile_${profile.id.lowercase(Locale.US)}")
                    )
                }
            }
            Text(
                text = "${gpuProfile.apiStack} • FeatureScore=${gpuProfile.featureScore}",
                color = Color(0xFFCBD5E1),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace
            )

            // Primary Action Row
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = onBuildAndMountIso,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                    modifier = Modifier.weight(1.35f).testTag("snapdrivers_build_mount_iso_btn")
                ) {
                    Icon(Icons.Default.Album, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Build & Mount SnapDrivers.iso (cd0)", fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onRunValidator,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp),
                    modifier = Modifier.weight(0.65f).testTag("snapdrivers_validate_btn")
                ) {
                    Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(14.dp), tint = DrvMint)
                    Spacer(Modifier.width(4.dp))
                    Text("Audit 8 INFs", fontSize = 9.5.sp, maxLines = 1)
                }
            }

            // Secondary Export + Hot-Load Row
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = onExportIso,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f).testTag("snapdrivers_export_iso_btn")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Save .iso", fontSize = 9.5.sp, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onExportCloudWdkZip,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1.25f).testTag("snapdrivers_export_wdk_zip_btn")
                ) {
                    Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(14.dp), tint = DrvCyan)
                    Spacer(Modifier.width(4.dp))
                    Text("Cloud WDK .zip", fontSize = 9.5.sp, maxLines = 1)
                }
                Button(
                    onClick = if (driverRuntimeState.aeroGlassUnlocked) onToggleAeroGlass else onLoadDriverFromCd0,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (driverRuntimeState.aeroGlassEnabled) Color(0xFF0EA5E9) else Color(0xFF1E3A5F)
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1.15f).testTag("snapdrivers_load_aero_btn")
                ) {
                    Icon(Icons.Default.Layers, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = when {
                            driverRuntimeState.aeroGlassEnabled -> "Compositor: ON"
                            driverRuntimeState.aeroGlassUnlocked -> "Compositor: OFF"
                            else -> "Hot-Load cd0"
                        },
                        fontSize = 9.5.sp,
                        maxLines = 1
                    )
                }
            }
        }

        // Live Driver Loader + Multi-Dir ISO Summary Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(DrvCardBg)
                .border(1.dp, if (driverRuntimeState.driverLoaded) DrvMint.copy(alpha = 0.55f) else DrvBorder, RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    imageVector = if (driverRuntimeState.driverLoaded) Icons.Default.CheckCircle else Icons.Default.Album,
                    contentDescription = null,
                    tint = if (driverRuntimeState.driverLoaded) DrvMint else DrvAmber,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = if (driverRuntimeState.driverLoaded) {
                        "SnapOS Hot-Load Active • ${driverRuntimeState.wddmProfile}"
                    } else {
                        "SnapOS / SnapUEFI Multi-Dir ISO Driver Loader (cd0)"
                    },
                    color = if (driverRuntimeState.driverLoaded) DrvMint else DrvText,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(text = driverRuntimeState.statusMessage, color = DrvMuted, fontSize = 9.5.sp)
            if (isoBuildResult != null) {
                Text(
                    text = "ISO: ${isoBuildResult.isoFile.name} (${isoBuildResult.isoSizeBytes / 1024} KB • ${isoBuildResult.includedFiles.size} files across \\win7_x86, \\win7_x64, \\win_arm64, \\linux + SnapTools_Setup)",
                    color = Color(0xFF93C5FD),
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // Automated 8-INF + PE32/PE32+ Pre-Flight Validator Card
        if (validationReport != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF0A1424))
                    .border(1.dp, if (validationReport.overallPassed) DrvMint.copy(alpha = 0.6f) else Color(0xFFEF4444), RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = if (validationReport.overallPassed) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (validationReport.overallPassed) DrvMint else Color(0xFFF87171),
                        modifier = Modifier.size(15.dp)
                    )
                    Text("Automated PE32 / PE32+ & 8-INF Pre-Flight Audit", color = DrvText, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = validationReport.summary,
                    color = if (validationReport.overallPassed) DrvMint else Color(0xFFFCA5A5),
                    fontSize = 9.5.sp
                )
                val kmd = validationReport.kmdPeReport
                val x86 = validationReport.pe32X86Report
                val arm = validationReport.pe32PlusArm64Report
                Text(
                    text = "x64=${kmd.machineLabel}/${kmd.optionalMagicLabel} | x86=${x86?.machineLabel ?: "-"}/${x86?.optionalMagicLabel ?: "-"} | ARM64=${arm?.machineLabel ?: "-"}/${arm?.optionalMagicLabel ?: "-"}",
                    color = Color(0xFFCBD5E1),
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "INFs=${validationReport.passedInfCount}/${validationReport.auditedInfCount} | Provider=${validationReport.gpuInfReport.providerMatched} | FeatureScore(F8/D0)=${validationReport.gpuInfReport.featureScoreF8} | All 8 PCI IDs=${validationReport.allPciIdsMatched}",
                    color = DrvCyan,
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun SourceSuiteBrowserSection(
    sourceFiles: List<SnapDriverSourceFile>,
    selectedFileIdx: Int,
    activeFile: SnapDriverSourceFile?,
    onSelectFile: (Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(DrvCardBg)
            .border(1.dp, DrvBorder, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "Generated Driver Source Suite & Cloud WDK Pack (${sourceFiles.size} files)",
            color = DrvText,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            sourceFiles.forEachIndexed { idx, file ->
                FilterChip(
                    selected = selectedFileIdx == idx,
                    onClick = { onSelectFile(idx) },
                    label = { Text(file.fileName, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace) },
                    modifier = Modifier.testTag("snapdriver_file_chip_${file.fileName}")
                )
            }
        }
        if (activeFile != null) {
            Text(
                text = "${activeFile.path}  •  ${activeFile.language}  •  ${activeFile.component.pciId}",
                color = DrvCyan,
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            )
            Text(text = activeFile.description, color = DrvMuted, fontSize = 9.5.sp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = 260.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF060B14))
                    .border(1.dp, DrvBorder, RoundedCornerShape(8.dp))
                    .padding(8.dp)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
            ) {
                Text(
                    text = activeFile.content,
                    color = Color(0xFFD6E4FF),
                    fontSize = 9.sp,
                    lineHeight = 12.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}
