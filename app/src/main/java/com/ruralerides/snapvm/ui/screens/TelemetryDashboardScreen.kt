package com.ruralerides.snapvm.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.ProcessTelemetrySnapshot
import com.ruralerides.snapvm.engine.QemuProcessState
import com.ruralerides.snapvm.engine.SnappyVmFeaturePack
import com.ruralerides.snapvm.engine.ThermalThrottleGovernor
import com.ruralerides.snapvm.engine.ThermalThrottleStatus
import com.ruralerides.snapvm.ui.components.CircularResourceGauge
import com.ruralerides.snapvm.ui.components.RealTimeWaveformChart
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.SnapVmWindowHeaderStrip
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TelemetryDashboardScreen(
    activeVm: VirtualMachineEntity?,
    processState: QemuProcessState,
    telemetry: ProcessTelemetrySnapshot,
    hostSpecs: HostSystemSpecs,
    showNetworkStatus: Boolean,
    onToggleShowNetworkStatus: (Boolean) -> Unit,
    thermalThrottleStatus: ThermalThrottleStatus = ThermalThrottleStatus(),
    vncFpsHistory: List<Float> = emptyList(),
    thermalThresholdC: Float = ThermalThrottleGovernor.DEFAULT_THRESHOLD_C,
    onUpdateThermalThresholdC: (Float) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val pacingSummary = remember(vncFpsHistory) {
        SnappyVmFeaturePack.computeFramePacingSummary(vncFpsHistory)
    }
    var thermalSliderValue by remember(thermalThresholdC) {
        mutableFloatStateOf(
            thermalThresholdC.coerceIn(
                ThermalThrottleGovernor.MIN_USER_SOC_THRESHOLD_C,
                ThermalThrottleGovernor.MAX_USER_SOC_THRESHOLD_C
            )
        )
    }
    val allocatedRamMb = activeVm?.ramLimitMb?.coerceAtLeast(256) ?: hostSpecs.totalRamMb
    val ramUsagePercent = if (telemetry.isRunning) {
        (telemetry.ramRssMb.toFloat() / allocatedRamMb.toFloat() * 100f).coerceIn(0f, 100f)
    } else {
        0f
    }

    val tokens = LocalSnapVmThemeTokens.current

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("telemetry_dashboard_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Live QEMU Process Telemetry
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .snapVmCardChrome(tokens, isHighlighted = telemetry.isRunning)
            ) {
                if (tokens.hasHeaderBar) {
                    SnapVmWindowHeaderStrip(
                        title = "Process Telemetry • /proc",
                        subtitle = if (telemetry.isRunning) "PID ${telemetry.pid}" else processState.name,
                        tokens = tokens
                    )
                }
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Real Process Telemetry (/proc)",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = telemetry.procStatStatusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    val badgeColor = if (telemetry.isRunning) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(badgeColor.copy(alpha = 0.16f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (telemetry.isRunning) "PID ${telemetry.pid}" else processState.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = badgeColor,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularResourceGauge(
                        label = "QEMU CPU (/proc/stat)",
                        valueText = String.format(Locale.US, "%.1f%%", telemetry.cpuPercent),
                        subText = "${telemetry.threadCount} OS Threads",
                        percentage = telemetry.cpuPercent,
                        accentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    CircularResourceGauge(
                        label = "QEMU RSS RAM",
                        valueText = "${telemetry.ramRssMb} MB",
                        subText = if (telemetry.isRunning) "Limit: $allocatedRamMb MB" else "Stopped",
                        percentage = ramUsagePercent,
                        accentColor = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lan,
                            contentDescription = "Emulated Ethernet Network Toggle",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Emulated Ethernet & GPU Status",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "QEMU -netdev user,id=net0 (virtio-net-pci)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = showNetworkStatus,
                        onCheckedChange = onToggleShowNetworkStatus,
                        colors = SwitchDefaults.colors(checkedThumbColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.testTag("toggle_network_status_view")
                    )
                }
                }
            }
        }

        // 2. Emulated Ethernet & Host Network Panel
        item {
            AnimatedVisibility(visible = showNetworkStatus) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .snapVmCardChrome(tokens)
                        .padding(16.dp)
                        .testTag("ethernet_network_status_panel"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Router,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "VirtIO-Net SLIRP User-Mode NAT Status",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (activeVm?.ethernetEnabled == true && telemetry.isRunning) {
                                    "Active: -netdev user,id=net0 -> Guest DHCP 10.0.2.15"
                                } else {
                                    "Guest NIC Inactive (No running QEMU -netdev user)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (activeVm?.ethernetEnabled == true && telemetry.isRunning) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NetStatTile(
                            label = "HOST LINK",
                            value = if (hostSpecs.hostNetworkConnected) "ONLINE" else "OFFLINE",
                            sub = hostSpecs.hostNetworkTransport,
                            modifier = Modifier.weight(1f)
                        )
                        NetStatTile(
                            label = "BOOTLOADER",
                            value = activeVm?.bootloaderMode ?: "UEFI_EDK2",
                            sub = activeVm?.displayResolution ?: "1280x720",
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NetStatTile(
                            label = "/proc/net/dev RX",
                            value = DiskImageParser.formatSize(hostSpecs.hostRxBytes),
                            sub = "Host Total RX",
                            modifier = Modifier.weight(1f)
                        )
                        NetStatTile(
                            label = "/proc/net/dev TX",
                            value = DiskImageParser.formatSize(hostSpecs.hostTxBytes),
                            sub = "Host Total TX",
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NetStatTile(
                            label = "VULKAN API",
                            value = if (hostSpecs.vulkanSupported) hostSpecs.vulkanVersionLabel else "Unavailable",
                            sub = if (hostSpecs.adrenoTurnipDetected) "Turnip + Venus" else "System ICD",
                            modifier = Modifier.weight(1f)
                        )
                        NetStatTile(
                            label = "OPENGL ES",
                            value = "OpenGL ES ${hostSpecs.openGlEsVersion}",
                            sub = activeVm?.gpuAccelMode ?: "VIRTIO_2D",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 3. Live CPU & RAM Waveform Charts
        item {
            RealTimeWaveformChart(
                title = activeVm?.let { "${it.name} — CPU Usage" } ?: "QEMU Process CPU Usage",
                currentValueLabel = String.format(Locale.US, "%.1f%%", telemetry.cpuPercent),
                subtitle = if (telemetry.isRunning) "/proc/${telemetry.pid}/stat jiffies delta" else "Stopped (0.0%)",
                dataPoints = telemetry.cpuHistory,
                maxValue = 100f,
                lineColor = MaterialTheme.colorScheme.primary,
                fillGradientTop = MaterialTheme.colorScheme.primary
            )
        }

        item {
            RealTimeWaveformChart(
                title = activeVm?.let { "${it.name} — Physical RAM (VmRSS)" } ?: "QEMU Process RAM Usage",
                currentValueLabel = "${telemetry.ramRssMb} MB",
                subtitle = if (telemetry.isRunning) "/proc/${telemetry.pid}/status VmRSS (VmSize: ${telemetry.ramVmSizeMb} MB)" else "Stopped (0 MB)",
                dataPoints = telemetry.ramHistoryMb,
                maxValue = allocatedRamMb.toFloat().coerceAtLeast(256f),
                lineColor = MaterialTheme.colorScheme.secondary,
                fillGradientTop = MaterialTheme.colorScheme.secondary
            )
        }

        // 3B. Live Display Frame Pacing Analytics
        item {
            DeviceInfoSectionCard(
                icon = Icons.Default.Speed,
                title = "Frame Pacing & Stutter Analytics",
                subtitle = if (vncFpsHistory.isNotEmpty()) {
                    "${vncFpsHistory.size} live samples • ${pacingSummary.stabilityPercent}% stability"
                } else {
                    "Connect VNC or Wine X11 display to stream live FPS pacing"
                },
                testTag = "telemetry_frame_pacing_card"
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NetStatTile(
                        label = "AVG FPS",
                        value = String.format(Locale.US, "%.1f", pacingSummary.avgFps),
                        sub = "${String.format(Locale.US, "%.1f", pacingSummary.frameTimeMs)} ms/frame",
                        modifier = Modifier.weight(1f)
                    )
                    NetStatTile(
                        label = "1% LOW / PACE",
                        value = String.format(Locale.US, "%.1f FPS", pacingSummary.onePercentLowFps),
                        sub = "Stability ${pacingSummary.stabilityPercent}%",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 4. Comprehensive Live Device & Android Build Information
        item {
            DeviceInfoSectionCard(
                icon = Icons.Default.PhoneAndroid,
                title = "Device & Android OS Information",
                subtitle = "${hostSpecs.deviceManufacturer} ${hostSpecs.deviceModel}",
                testTag = "device_info_identity_card"
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NetStatTile(
                        label = "MODEL / BRAND",
                        value = hostSpecs.deviceModel,
                        sub = "${hostSpecs.deviceManufacturer} (${hostSpecs.deviceBrand})",
                        modifier = Modifier.weight(1f)
                    )
                    NetStatTile(
                        label = "BOARD / DEVICE",
                        value = hostSpecs.deviceBoard.ifBlank { "Unknown" },
                        sub = "Codename: ${hostSpecs.deviceCodename}",
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NetStatTile(
                        label = "ANDROID OS",
                        value = "Android ${hostSpecs.androidRelease}",
                        sub = "API Level ${hostSpecs.androidSdkInt} • Patch ${hostSpecs.securityPatch}",
                        modifier = Modifier.weight(1f)
                    )
                    NetStatTile(
                        label = "ABIs",
                        value = hostSpecs.supportedAbis.firstOrNull()?.uppercase() ?: "ARM64",
                        sub = hostSpecs.supportedAbis.joinToString(", "),
                        modifier = Modifier.weight(1f)
                    )
                }
                DeviceInfoMonoRow(label = "Linux Kernel", value = hostSpecs.kernelVersion)
            }
        }

        // 5. Live CPU Silicon, Per-Core MHz & ISA Features
        item {
            DeviceInfoSectionCard(
                icon = Icons.Default.DeveloperBoard,
                title = "CPU Silicon, Live Clocks & ISA",
                subtitle = "${hostSpecs.socLabel} • ${hostSpecs.cpuCoreCount} Cores • Big-Core Mask ${hostSpecs.bigCoreMaskHex}",
                testTag = "device_info_cpu_card"
            ) {
                if (hostSpecs.cpuMaxFreqMhzByCore.isNotEmpty()) {
                    val curMap = hostSpecs.cpuCurFreqMhzByCore.toMap()
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        hostSpecs.cpuMaxFreqMhzByCore.forEach { (coreIdx, maxMhz) ->
                            val curMhz = curMap[coreIdx] ?: 0
                            val ratio = if (maxMhz > 0 && curMhz > 0) (curMhz.toFloat() / maxMhz.toFloat()).coerceIn(0.05f, 1f) else 0f
                            Column(
                                modifier = Modifier
                                    .width(104.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "CPU $coreIdx",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = if (curMhz > 0) "$curMhz / $maxMhz MHz" else "Max $maxMhz MHz",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (ratio > 0f) {
                                    LinearProgressIndicator(
                                        progress = { ratio },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                    )
                                }
                            }
                        }
                    }
                }

                if (hostSpecs.cpuIsaFeatures.isNotBlank()) {
                    DeviceInfoMonoRow(label = "CPU ISA Features (/proc/cpuinfo)", value = hostSpecs.cpuIsaFeatures)
                }
            }
        }

        // 6. Memory, Swap & Internal Storage
        item {
            val usedRamMb = (hostSpecs.totalRamMb - hostSpecs.availableRamMb).coerceAtLeast(0)
            val ramRatio = if (hostSpecs.totalRamMb > 0) (usedRamMb.toFloat() / hostSpecs.totalRamMb.toFloat()).coerceIn(0f, 1f) else 0f
            val usedStorageBytes = (hostSpecs.storageTotalBytes - hostSpecs.storageAvailableBytes).coerceAtLeast(0L)
            val storageRatio = if (hostSpecs.storageTotalBytes > 0L) (usedStorageBytes.toDouble() / hostSpecs.storageTotalBytes.toDouble()).toFloat().coerceIn(0f, 1f) else 0f

            DeviceInfoSectionCard(
                icon = Icons.Default.Memory,
                title = "Host Memory, Swap & Storage",
                subtitle = "${hostSpecs.availableRamMb} MB RAM Free • ${DiskImageParser.formatSize(hostSpecs.storageAvailableBytes)} Storage Free",
                testTag = "device_info_memory_storage_card"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Host RAM Usage", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "$usedRamMb / ${hostSpecs.totalRamMb} MB",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    LinearProgressIndicator(
                        progress = { ramRatio },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Text(
                        text = "Available: ${hostSpecs.availableRamMb} MB • Cached: ${hostSpecs.cachedRamMb} MB • Swap: ${hostSpecs.swapFreeMb}/${hostSpecs.swapTotalMb} MB free",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Storage, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.secondary)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Internal Data Storage", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            "${DiskImageParser.formatSize(hostSpecs.storageAvailableBytes)} free / ${DiskImageParser.formatSize(hostSpecs.storageTotalBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    LinearProgressIndicator(
                        progress = { storageRatio },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }

        // 7. Display, Battery & Thermal Health
        item {
            DeviceInfoSectionCard(
                icon = if (hostSpecs.batteryCharging) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd,
                title = "Display, Battery & Thermal Health",
                subtitle = "${hostSpecs.displayResolutionPx} @ ${hostSpecs.displayRefreshRateHz} Hz • Thermal: ${hostSpecs.thermalStatusLabel}",
                testTag = "device_info_display_battery_card"
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NetStatTile(
                        label = "DISPLAY PANEL",
                        value = hostSpecs.displayResolutionPx,
                        sub = "${hostSpecs.displayRefreshRateHz} Hz • ${hostSpecs.displayDensityDpi} DPI",
                        modifier = Modifier.weight(1f)
                    )
                    NetStatTile(
                        label = "REFRESH MODES",
                        value = hostSpecs.supportedRefreshRatesHz.joinToString(" / ") + " Hz",
                        sub = "120 FPS VNC Ready",
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val batteryText = if (hostSpecs.batteryPercent >= 0) "${hostSpecs.batteryPercent}%" else "N/A"
                    val chargeText = if (hostSpecs.batteryCharging) "Charging" else "Discharging"
                    NetStatTile(
                        label = "BATTERY",
                        value = "$batteryText • $chargeText",
                        sub = String.format(Locale.US, "%.1f°C • %d mV", hostSpecs.batteryTempC, hostSpecs.batteryVoltageMv),
                        modifier = Modifier.weight(1f)
                    )
                    NetStatTile(
                        label = "THERMAL STATUS",
                        value = hostSpecs.thermalStatusLabel,
                        sub = "PowerManager Live",
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (thermalThrottleStatus.isThrottled) {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            }
                        )
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Thermostat,
                        contentDescription = null,
                        tint = if (thermalThrottleStatus.isThrottled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            thermalThrottleStatus.isThrottled ->
                                "AUTO THERMAL THROTTLE ACTIVE (${String.format(Locale.US, "%.1f", thermalThrottleStatus.currentTempC)}°C): " +
                                    "Mode ${thermalThrottleStatus.actionMode.label} • ${thermalThrottleStatus.effectiveFps} FPS cap • ${thermalThrottleStatus.throttledVcpuCap} vCPU cap"
                            thermalThrottleStatus.enabled ->
                                "Auto Thermal Governor Armed (${thermalThrottleStatus.thresholdC.toInt()}°C threshold -> ${thermalThrottleStatus.actionMode.label})."
                            else ->
                                "Sustained QEMU workloads run coolest with 16-bit Turbo Video + MTTCG pinned to big cores (${hostSpecs.bigCoreMaskHex})."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "CPU/SoC Thermal Guard Trip Threshold (Batt hard guard: 48°C)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${thermalSliderValue.roundToInt()}°C",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = thermalSliderValue,
                        onValueChange = { thermalSliderValue = it },
                        onValueChangeFinished = {
                            val clamped = thermalSliderValue.roundToInt().toFloat().coerceIn(
                                ThermalThrottleGovernor.MIN_USER_SOC_THRESHOLD_C,
                                ThermalThrottleGovernor.MAX_USER_SOC_THRESHOLD_C
                            )
                            SnappyVmFeaturePack.saveThermalGuardC(context, clamped)
                            onUpdateThermalThresholdC(clamped)
                        },
                        valueRange = ThermalThrottleGovernor.MIN_USER_SOC_THRESHOLD_C..ThermalThrottleGovernor.MAX_USER_SOC_THRESHOLD_C,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("telemetry_thermal_guard_slider")
                    )
                }
            }
        }

        // Phase 5: Unified Studio Diagnostics, Live Hardware Benchmark Suite & SPDX License Compliance
        item {
            com.ruralerides.snapvm.ui.components.StudioPhase5CommandPanel()
        }
    }
}

@Composable
private fun DeviceInfoSectionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    content: @Composable () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(16.dp)
            .testTag(testTag),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        content()
    }
}

@Composable
private fun DeviceInfoMonoRow(label: String, value: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun NetStatTile(label: String, value: String, sub: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(10.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(modifier = Modifier.height(2.dp))
        Text(text = value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(text = sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
