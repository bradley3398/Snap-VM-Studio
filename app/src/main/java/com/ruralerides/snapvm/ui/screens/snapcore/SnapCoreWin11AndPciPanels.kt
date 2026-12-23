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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.PciBusTraceEntry
import com.ruralerides.snapvm.engine.PciDriverBindingStatus
import com.ruralerides.snapvm.engine.PciTraceCategory
import com.ruralerides.snapvm.engine.SnapAccelBackend
import com.ruralerides.snapvm.engine.SnapAccelHostCapabilities
import com.ruralerides.snapvm.engine.SnapAcpiPowerAction
import com.ruralerides.snapvm.engine.SnapGuestAgentState
import com.ruralerides.snapvm.engine.SnapJitTelemetry
import com.ruralerides.snapvm.engine.SnapNvmeQueueMetrics
import com.ruralerides.snapvm.engine.SnapPciDeviceState
import com.ruralerides.snapvm.engine.SnapSmpCoreState
import com.ruralerides.snapvm.engine.SnapUefiNvramConfig
import com.ruralerides.snapvm.engine.Win11ReadinessReport
import java.util.Locale

private val PciCardBg = Color(0xFF131C2E)
private val PciBorder = Color(0xFF26354E)
private val PciCyan = Color(0xFF38BDF8)
private val PciMint = Color(0xFF34D399)
private val PciAmber = Color(0xFFFBBF24)
private val PciText = Color(0xFFF1F5F9)
private val PciMuted = Color(0xFF94A3B8)

/**
 * Live 8-Device PCI Configuration Space, BAR0/BAR1, IRQ/MSI, DMA Ring, SnapBalloon & SnapNVMe Inspector.
 */
@Composable
fun SnapPciMmioInspectorSubPanel(
    devices: List<SnapPciDeviceState>,
    nvmeMetrics: SnapNvmeQueueMetrics,
    guestAgentState: SnapGuestAgentState,
    onProbeBus: () -> Unit,
    onSetBalloonReclaimMb: (Int) -> Unit,
    onRunNvmeIoTest: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = onProbeBus,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier.weight(1f).testTag("pci_probe_bus_btn")
            ) {
                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Probe PCI Bus (8 Devs)", fontSize = 10.sp)
            }
            OutlinedButton(
                onClick = onRunNvmeIoTest,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier.weight(1f).testTag("nvme_io_test_btn")
            ) {
                Icon(Icons.Default.Storage, contentDescription = null, modifier = Modifier.size(14.dp), tint = PciMint)
                Spacer(Modifier.width(4.dp))
                Text("SnapNVMe SQ/CQ I/O", fontSize = 10.sp)
            }
        }

        // SnapNVMe SQ/CQ Ring Summary
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF0A1424))
                .border(1.dp, PciCyan.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = "SnapNVMe PCIe 1.4 (${nvmeMetrics.pciHardwareId}) • Depth ${nvmeMetrics.queueDepth}",
                color = PciCyan,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "SQ=${nvmeMetrics.sqHead}/${nvmeMetrics.sqTail}  CQ=${nvmeMetrics.cqHead}/${nvmeMetrics.cqTail}  Ops=${nvmeMetrics.completedCommands}  RD=${nvmeMetrics.totalBytesRead / 1024}K  WR=${nvmeMetrics.totalBytesWritten}B",
                color = Color(0xFFCBD5E1),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(text = nvmeMetrics.lastCommandSummary, color = PciMuted, fontSize = 9.sp)
        }

        // SnapBalloon Memory Reclaim Quick Controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(PciCardBg)
                .border(1.dp, PciBorder, RoundedCornerShape(8.dp))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "SnapBalloon (DEV_0006) • Reclaimed ${guestAgentState.balloonReclaimedMb} MB / ${guestAgentState.balloonAllocatedMb} MB",
                color = PciText,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                listOf(0, 16, 32, 128, 512).forEach { mb ->
                    FilterChip(
                        selected = guestAgentState.balloonReclaimedMb == mb,
                        onClick = { onSetBalloonReclaimMb(mb) },
                        label = { Text(if (mb == 0) "0 MB" else "Reclaim ${mb}M", fontSize = 9.5.sp) }
                    )
                }
            }
        }

        // All 8 Live Paravirtual PCI Device Cards
        devices.forEach { dev ->
            val isActive = dev.bindingStatus == PciDriverBindingStatus.SNAPDRIVER_ACTIVE
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(PciCardBg)
                    .border(1.dp, if (isActive) PciMint.copy(alpha = 0.5f) else PciBorder, RoundedCornerShape(8.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${dev.bdf}  ${dev.name}  [${dev.venDevHex}]",
                        color = PciText,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (isActive) PciMint.copy(alpha = 0.18f) else PciAmber.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = dev.bindingStatus.label,
                            color = if (isActive) PciMint else PciAmber,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Text(
                    text = "BAR0=${dev.bar0Hex} | BAR1=${dev.bar1Hex} | IRQ=${dev.irqLine} (cnt=${dev.irqCount}, MSI=${dev.msiCount})",
                    color = PciCyan,
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Ring H/T=${dev.ringHead}/${dev.ringTail} • MMIO R/W=${dev.mmioReads}/${dev.mmioWrites} • Mod=${dev.activeDriverModule}",
                    color = Color(0xFFCBD5E1),
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = dev.liveDetail,
                    color = PciMuted,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Filterable Real-Time Driver & PCI/MMIO Bus Trace Log.
 */
@Composable
fun SnapPciTraceLogSubPanel(
    traceLog: List<PciBusTraceEntry>,
    onClearLog: () -> Unit
) {
    var selectedCategory by remember { mutableStateOf<PciTraceCategory?>(null) }
    val filtered = remember(traceLog, selectedCategory) {
        if (selectedCategory == null) traceLog else traceLog.filter { it.category == selectedCategory }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Live PCI / MMIO Bus Trace (${filtered.size} events)", color = PciCyan, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            OutlinedButton(
                onClick = onClearLog,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.heightIn(min = 48.dp).testTag("pci_clear_trace_btn")
            ) {
                Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text("Clear", fontSize = 9.5.sp)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FilterChip(
                selected = selectedCategory == null,
                onClick = { selectedCategory = null },
                label = { Text("ALL", fontSize = 9.5.sp) }
            )
            PciTraceCategory.entries.forEach { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(cat.tag, fontSize = 9.5.sp) }
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 160.dp, max = 300.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF050A14))
                .border(1.dp, PciBorder, RoundedCornerShape(8.dp))
                .padding(8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (filtered.isEmpty()) {
                Text("No bus events recorded for this filter yet.", color = PciMuted, fontSize = 10.sp)
            } else {
                filtered.take(80).forEach { entry ->
                    Text(
                        text = "[${entry.timestamp}] [${entry.category.tag}] ${entry.bdf} ${entry.summary}\n  ${entry.detail}",
                        color = Color(0xFFD6E4FF),
                        fontSize = 9.sp,
                        lineHeight = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

/**
 * SnapGuestAgent Integration Control Center over SnapChannel (DEV_0007).
 */
@Composable
fun SnapGuestAgentSubPanel(
    state: SnapGuestAgentState,
    onToggleAutoResize: (Boolean) -> Unit,
    onToggleSeamlessPointer: (Boolean) -> Unit,
    onToggleClipboardSync: (Boolean) -> Unit,
    onPushHostClipboard: (String) -> Unit,
    onPullGuestClipboard: () -> Unit,
    onSyncClock: () -> Unit,
    onPushResizePreset: (Int, Int) -> Unit,
    onSendAcpiPower: (SnapAcpiPowerAction) -> Unit
) {
    val clipboard = LocalClipboardManager.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(PciCardBg)
                .border(1.dp, if (state.channelOnline) PciMint.copy(alpha = 0.55f) else PciBorder, RoundedCornerShape(8.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = if (state.channelOnline) "SnapGuestAgent ONLINE (DEV_0007)" else "SnapGuestAgent STANDBY (DEV_0007)",
                color = if (state.channelOnline) PciMint else PciAmber,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Text(text = state.statusBanner, color = PciMuted, fontSize = 9.5.sp)
            Text(
                text = "Viewport=${state.guestWidth}x${state.guestHeight} • RPCs=${state.rpcPacketsSent} • Clock=${state.lastClockSyncUtc} • Drops=${state.sharedDroppedFileCount}",
                color = PciCyan,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace
            )

            AgentToggleRow("Dynamic VidPN Display Auto-Resize", state.autoResizeEnabled, onToggleAutoResize)
            AgentToggleRow("Seamless Absolute HID Pointer (No Capture)", state.seamlessPointerEnabled, onToggleSeamlessPointer)
            AgentToggleRow("Bidirectional Host ↔ Guest Clipboard Sync", state.clipboardSyncEnabled, onToggleClipboardSync)
        }

        // Dynamic VidPN Resolution Presets + Clock Sync
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                onClick = { onPushResizePreset(1280, 720) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f).testTag("agent_resize_720p_btn")
            ) {
                Text("Push 1280x720", fontSize = 9.5.sp)
            }
            OutlinedButton(
                onClick = { onPushResizePreset(1920, 1080) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f).testTag("agent_resize_1080p_btn")
            ) {
                Text("Push 1920x1080", fontSize = 9.5.sp)
            }
            OutlinedButton(
                onClick = onSyncClock,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f).testTag("agent_clock_sync_btn")
            ) {
                Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(3.dp))
                Text("Sync RTC", fontSize = 9.5.sp)
            }
        }

        // Bidirectional Clipboard Sync Row
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = {
                    val clipText = clipboard.getText()?.text ?: "SnapVM Host Clipboard Test"
                    onPushHostClipboard(clipText)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                modifier = Modifier.weight(1f).testTag("agent_clip_push_btn")
            ) {
                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Push Host -> Guest", fontSize = 9.5.sp)
            }
            OutlinedButton(
                onClick = onPullGuestClipboard,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                modifier = Modifier.weight(1f).testTag("agent_clip_pull_btn")
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Pull Guest -> Host", fontSize = 9.5.sp)
            }
        }

        // Graceful ACPI Power Signals
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                onClick = { onSendAcpiPower(SnapAcpiPowerAction.GRACEFUL_REBOOT) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f).testTag("agent_acpi_reboot_btn")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(13.dp), tint = PciCyan)
                Spacer(Modifier.width(3.dp))
                Text("ACPI Reboot", fontSize = 9.5.sp)
            }
            OutlinedButton(
                onClick = { onSendAcpiPower(SnapAcpiPowerAction.GRACEFUL_SHUTDOWN) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f).testTag("agent_acpi_shutdown_btn")
            ) {
                Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(13.dp), tint = PciAmber)
                Spacer(Modifier.width(3.dp))
                Text("ACPI Shutdown", fontSize = 9.5.sp)
            }
        }
    }
}

/**
 * Windows 11 Compatibility Checker (6 checks), Live SnapJIT/SMP Speed Benchmark HUD,
 * Windows 11 Pro (Native Speed) Quick-Create Wizard, and Native Speed Launcher Exporters.
 */
@Composable
fun SnapWin11AndAccelSubPanel(
    readiness: Win11ReadinessReport,
    hostCaps: SnapAccelHostCapabilities,
    activeBackend: SnapAccelBackend,
    jitTelemetry: SnapJitTelemetry,
    smpCores: List<SnapSmpCoreState>,
    hugepagesEnabled: Boolean,
    onSelectBackend: (SnapAccelBackend) -> Unit,
    onSelectSmpCount: (Int) -> Unit,
    onToggleHugepages: (Boolean) -> Unit,
    onCreateWin11Vm: (Boolean) -> Unit,
    onExportAvfJson: () -> Unit,
    onExportWhpxBat: () -> Unit,
    onExportKvmSh: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 1. Windows 11 Pro (Native Speed) Quick-Create Wizard
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF0D2038))
                .border(1.dp, if (readiness.allPassed) PciMint.copy(alpha = 0.7f) else PciCyan.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = readiness.headline,
                color = if (readiness.allPassed) PciMint else PciAmber,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = hostCaps.probeSummary,
                color = Color(0xFFCBD5E1),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace
            )
            // 6 Compatibility Checks
            readiness.checks.forEach { chk ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(
                            imageVector = if (chk.passed) Icons.Default.CheckCircle else Icons.Default.Warning,
                            contentDescription = null,
                            tint = if (chk.passed) PciMint else PciAmber,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(chk.label, color = PciText, fontSize = 10.sp)
                    }
                    Text(
                        text = "${chk.currentValue} (${chk.requirement})",
                        color = if (chk.passed) PciCyan else PciAmber,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { onCreateWin11Vm(true) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f).testTag("win11_quick_create_arm64_btn")
                ) {
                    Text("Quick-Create Win11 ARM64", fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = { onCreateWin11Vm(false) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f).testTag("win11_quick_create_x64_btn")
                ) {
                    Text("Quick-Create Win11 x64", fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // 2. SnapAccel Backend Selector + SMP vCPU Count + Hugepages
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(PciCardBg)
                .border(1.dp, PciBorder, RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Speed, contentDescription = null, tint = PciCyan, modifier = Modifier.size(15.dp))
                Text("SnapAccel Native-Speed Engine", color = PciText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                SnapAccelBackend.entries.forEach { backend ->
                    FilterChip(
                        selected = activeBackend == backend,
                        onClick = { onSelectBackend(backend) },
                        label = { Text(backend.shortLabel, fontSize = 9.5.sp) },
                        modifier = Modifier.testTag("accel_backend_${backend.id.lowercase(Locale.US)}")
                    )
                }
            }
            Text(text = activeBackend.subtitle, color = PciMuted, fontSize = 9.5.sp)

            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                SnapUefiNvramConfig.SMP_VCPU_OPTIONS.forEach { cores ->
                    FilterChip(
                        selected = smpCores.size == cores,
                        onClick = { onSelectSmpCount(cores) },
                        label = { Text("$cores vCPU", fontSize = 9.5.sp) }
                    )
                }
            }
            AgentToggleRow("Hugepages & Memory Pre-Allocation", hugepagesEnabled, onToggleHugepages)
        }

        // 3. Live SnapJIT Translation Cache & Per-Core SMP Speed Benchmark Meter
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF0A1424))
                .border(1.dp, PciBorder, RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Memory, contentDescription = null, tint = PciMint, modifier = Modifier.size(15.dp))
                Text("Live SnapJIT Cache & Multi-Core SMP Meter", color = PciMint, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                text = String.format(
                    Locale.US,
                    "JIT Hit Rate: %.1f%%  •  Compiled Blocks: %d  •  JIT MIPS: %.2f  •  Insns: %d",
                    jitTelemetry.hitRatePercent,
                    jitTelemetry.compiledBlocks,
                    jitTelemetry.measuredMips,
                    jitTelemetry.instructionsExecuted
                ),
                color = PciCyan,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace
            )
            smpCores.forEach { core ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${core.roleLabel} (H#${core.pinnedHostCore})",
                        color = PciText,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.width(68.dp)
                    )
                    LinearProgressIndicator(
                        progress = { (core.utilizationPercent / 100f).coerceIn(0f, 1f) },
                        color = if (core.coreId == 0) PciCyan else PciMint,
                        trackColor = Color(0xFF1E293B),
                        modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp))
                    )
                    Text(
                        text = "${core.utilizationPercent}%",
                        color = PciMuted,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.width(32.dp)
                    )
                }
            }
        }

        // 4. Native Speed Launcher Exporter (AVF / WHPX / KVM)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(PciCardBg)
                .border(1.dp, PciBorder, RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Export Native Hardware-Accelerated Launchers", color = PciText, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = onExportAvfJson,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    modifier = Modifier.weight(1f).testTag("export_avf_json_btn")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("AVF .json", fontSize = 9.5.sp)
                }
                OutlinedButton(
                    onClick = onExportWhpxBat,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    modifier = Modifier.weight(1f).testTag("export_whpx_bat_btn")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("WHPX .bat", fontSize = 9.5.sp)
                }
                OutlinedButton(
                    onClick = onExportKvmSh,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    modifier = Modifier.weight(1f).testTag("export_kvm_sh_btn")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("KVM .sh", fontSize = 9.5.sp)
                }
            }
        }
    }
}

@Composable
private fun AgentToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = PciText, fontSize = 10.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
