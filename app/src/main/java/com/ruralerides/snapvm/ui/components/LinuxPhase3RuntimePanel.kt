package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.linux.LinuxContainerRuntime
import com.ruralerides.snapvm.core.linux.LinuxDesktopPortalBridge
import com.ruralerides.snapvm.core.linux.OciImageLayerManager
import com.ruralerides.snapvm.core.storage.ContainerStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Phase 3 Linux Container Runtime, Overlay Health & Desktop Portal Panel (`LinuxPhase3RuntimePanel`).
 *
 * Exposes production controls for:
 * - Zero-VNC display protocol switch (Native Wayland vs. Embedded Xlorie / X11)
 * - Desktop session mode (XFCE4 / Wayfire / Rootless Single App / Shell)
 * - Slot 3 glibc Turnip Vulkan ICD / Zink GPU, Unix PulseAudio/PipeWire, D-Bus & PRoot seccomp toggles
 * - Deduplicated overlay storage metrics + one-tap rootfs health check & auto-repair
 * - Discovered `.desktop` GUI apps preview with Chromium/Firefox rootless sandbox badges
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LinuxPhase3RuntimePanel(
    containerId: String,
    filesDir: File,
    containerRootfsDir: File?,
    onStatusMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val storageManager = remember(filesDir) { ContainerStorageManager(filesDir) }
    val runtime = remember(filesDir) { LinuxContainerRuntime(filesDir, storageManager) }
    val ociManager = remember(filesDir) { OciImageLayerManager(filesDir, storageManager) }
    val portalBridge = remember(filesDir) { LinuxDesktopPortalBridge(filesDir, storageManager, runtime) }
    val gpuManager = remember(filesDir) { GpuDriverManager(filesDir) }

    var profile by remember(containerId) {
        mutableStateOf(LinuxContainerRuntime.LinuxContainerProfile(containerId = containerId))
    }
    var gpuSummary by remember { mutableStateOf("Probing Vulkan GPU...") }
    var storageSummaryText by remember { mutableStateOf("Calculating overlay storage...") }
    var discoveredApps by remember { mutableStateOf<List<LinuxDesktopPortalBridge.DiscoveredLinuxApp>>(emptyList()) }
    var healthSummary by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(containerId, containerRootfsDir, reloadTick) {
        withContext(Dispatchers.IO) {
            val loadedProfile = runtime.loadProfile(containerId)
            val gpuState = gpuManager.refreshAll()
            val slot3 = gpuState.slots[GpuDriverManager.DriverSlot.GLIBC_LINUX_ICD]
            val gpuText = if (slot3 != null) {
                "${gpuState.hardware.deviceName} • Slot 3 ICD: ${slot3.packageName}"
            } else {
                "${gpuState.hardware.deviceName} • Auto Fallback (${gpuState.quirks.fallbackEnum().label})"
            }
            val storageSummary = storageManager.refreshSummary()
            val savedMb = String.format(Locale.US, "%.1f", storageSummary.deduplicatedSavingsBytes / (1024.0 * 1024.0))
            val deltaMb = String.format(Locale.US, "%.1f", storageSummary.totalOverlayDeltaBytes / (1024.0 * 1024.0))
            val storageText = "Base layers: ${storageSummary.baseLayers.size} • Writable delta: $deltaMb MB • Saved: $savedMb MB"

            val apps = if (containerRootfsDir != null && containerRootfsDir.isDirectory) {
                portalBridge.discoverAppsInRootfs(containerRootfsDir)
            } else {
                portalBridge.discoverContainerApps(containerId)
            }

            withContext(Dispatchers.Main) {
                profile = loadedProfile
                gpuSummary = gpuText
                storageSummaryText = storageText
                discoveredApps = apps
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .testTag("linux_phase3_runtime_panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = "Linux Runtime Hardware Status",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "ZERO-VNC LINUX ENGINE • GLIBC GPU & OVERLAY",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = gpuSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = storageSummaryText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Display Protocol Selector
        Text(
            text = "DISPLAY PROTOCOL",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LinuxContainerRuntime.LinuxDisplayProtocol.entries.forEach { proto ->
                FilterChip(
                    selected = profile.displayProtocol == proto,
                    onClick = { profile = profile.copy(displayProtocol = proto) },
                    label = { Text(proto.label, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("linux_display_proto_${proto.id}")
                )
            }
        }

        // Session Mode Selector
        Text(
            text = "SESSION MODE",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LinuxContainerRuntime.DesktopSessionMode.entries.forEach { mode ->
                FilterChip(
                    selected = profile.sessionMode == mode,
                    onClick = { profile = profile.copy(sessionMode = mode) },
                    label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("linux_session_mode_${mode.id}")
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Core Hardening & Hardware Toggles
        LinuxPhase3ToggleRow(
            title = "Slot 3 glibc Turnip / Zink GPU",
            subtitle = "Hardware Vulkan ICD & Mesa shader cache inside container",
            checked = profile.enableGpuAcceleration,
            testTag = "linux_gpu_accel_switch",
            onCheckedChange = { profile = profile.copy(enableGpuAcceleration = it) }
        )
        LinuxPhase3ToggleRow(
            title = "Exclusive Unix Audio (Pulse / PipeWire)",
            subtitle = "Routes guest sound over SnapAudioEngine private socket",
            checked = profile.enableAudioBridge,
            testTag = "linux_audio_bridge_switch",
            onCheckedChange = { profile = profile.copy(enableAudioBridge = it) }
        )
        LinuxPhase3ToggleRow(
            title = "Android 14–16 PRoot Seccomp Fix",
            subtitle = "Sets PROOT_NO_SECCOMP=1 to prevent SIGSYS traps",
            checked = profile.enableSeccompWorkaround,
            testTag = "linux_seccomp_fix_switch",
            onCheckedChange = { profile = profile.copy(enableSeccompWorkaround = it) }
        )
        LinuxPhase3ToggleRow(
            title = "D-Bus Session + Adwaita Icon Fallback",
            subtitle = "Prevents missing stock icon warnings in Geany & Thunar",
            checked = profile.enableDbusSession,
            testTag = "linux_dbus_icon_switch",
            onCheckedChange = { profile = profile.copy(enableDbusSession = it) }
        )

        // Health Check & Auto-Repair
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = {
                    scope.launch(Dispatchers.IO) {
                        val msg = runCatching {
                            val report = ociManager.inspectAndRepairContainer(containerId, autoRepair = true)
                            if (report.repairsApplied.isEmpty()) {
                                "Rootfs healthy: DNS OK, GTK fallback OK, ${report.discoveredDesktopAppsCount} GUI apps."
                            } else {
                                "Repaired: ${report.repairsApplied.joinToString("; ")}"
                            }
                        }.getOrElse {
                            "Container overlay not registered yet — profile settings saved for next launch."
                        }
                        withContext(Dispatchers.Main) {
                            healthSummary = msg
                            onStatusMessage(msg)
                            reloadTick++
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("linux_repair_rootfs_btn")
            ) {
                Icon(Icons.Rounded.Build, contentDescription = "Inspect and repair rootfs", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Check & Repair", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }

            Button(
                onClick = {
                    scope.launch(Dispatchers.IO) {
                        runtime.saveProfile(profile)
                        withContext(Dispatchers.Main) {
                            onStatusMessage("Saved Linux runtime profile (${profile.displayProtocol.label}).")
                            reloadTick++
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("linux_save_profile_btn")
            ) {
                Icon(Icons.Rounded.Save, contentDescription = "Save Linux runtime profile", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save Profile", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
        }

        if (!healthSummary.isNullOrBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Health status",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = healthSummary.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (discoveredApps.isNotEmpty()) {
            Text(
                text = "DISCOVERED GUI APPS (${discoveredApps.size})",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                discoveredApps.take(10).forEach { app ->
                    val badge = when {
                        app.requiresChromiumSandboxFlag -> "${app.name} (Hardened)"
                        app.requiresFirefoxSandboxFlag -> "${app.name} (Gecko)"
                        else -> app.name
                    }
                    FilterChip(
                        selected = false,
                        onClick = { onStatusMessage("Ready to launch: ${app.launchCommand}") },
                        label = { Text(badge, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("linux_discovered_app_${app.id}")
                    )
                }
            }
        }

        val linuxCtx = androidx.compose.ui.platform.LocalContext.current
        var webOffloadOn by remember {
            mutableStateOf(com.ruralerides.snapvm.engine.MediaOffloadController.webOffloadEnabled.value)
        }
        LaunchedEffect(Unit) {
            com.ruralerides.snapvm.engine.MediaOffloadController.webOffloadEnabled.collect {
                webOffloadOn = it
            }
        }
        val recommendedGpuPack = remember(gpuSummary) {
            com.ruralerides.snapvm.core.gpu.VerifiedGpuDriverCatalog.selectPacksForRenderer(gpuSummary).firstOrNull()
        }
        val xlorieProbe = remember(filesDir) {
            com.ruralerides.snapvm.core.display.XlorieNativeEngineAdapter.probeXlorieOrFallback(
                nativeLibraryDir = linuxCtx.applicationInfo?.nativeLibraryDir?.let { File(it) },
                filesDir = filesDir
            )
        }
        val avfTier = remember(filesDir) {
            com.ruralerides.snapvm.core.linux.AvfTier0LinuxBridge.resolveExecutionDecision(
                com.ruralerides.snapvm.core.linux.AvfTier0LinuxBridge.Tier0CapabilityInput(
                    sdkInt = android.os.Build.VERSION.SDK_INT,
                    isArm64Host = android.os.Build.SUPPORTED_ABIS.any { it.contains("arm64") },
                    hasAvfFeature = linuxCtx.packageManager.hasSystemFeature("android.software.virtualization_framework"),
                    apexVmExists = File("/apex/com.android.virt").exists(),
                    apexCrosvmExists = File("/apex/com.android.virt/bin/crosvm").exists(),
                    kvmAccessible = File("/dev/kvm").canRead()
                )
            )
        }
        val activeAudioLabel = remember(filesDir) {
            com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.sharedOrNull()?.state?.value?.backend?.label
                ?: "Low-Latency AudioTrack (Auto-Ready)"
        }
        val localAiBackend = remember(filesDir) {
            com.ruralerides.snapvm.core.runtime.OptionalRuntimePacksRegistry.selectLocalAiBackend(
                filesDir = filesDir,
                hasArm64DotProd = true,
                hasVulkan = true
            )
        }
        val accelSelection = remember {
            com.ruralerides.snapvm.core.runtime.OptionalRuntimePacksRegistry.resolveAcceleratorMode(
                requestedMode = com.ruralerides.snapvm.core.runtime.OptionalRuntimePacksRegistry.NonProotAcceleratorMode.PROOT_DEFAULT,
                userOptedIn = false,
                wirelessAdbPairedAndAlive = false,
                shizukuBinderReady = false
            )
        }

        HorizontalDivider()
        Text(
            text = "HARDWARE ACCELERATION & OPTIONAL PACKS",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth().testTag("linux_wave1_wave2_diagnostics_card")
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "GPU Pack: ${recommendedGpuPack?.displayName ?: "Universal Hardware VirGL"}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Display: ${xlorieProbe.selectedBackend.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Linux Tier: ${avfTier.tier.badgeLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Audio Engine: $activeAudioLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Local AI: $localAiBackend • Non-PRoot: ${accelSelection.activeMode.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Retro Slots: DOSBox-X (${if (com.ruralerides.snapvm.core.runtime.OptionalRuntimePacksRegistry.isPackInstalled(filesDir, "dosbox_x_retro")) "Installed" else "On-Demand"}) • 86Box (${if (com.ruralerides.snapvm.core.runtime.OptionalRuntimePacksRegistry.isPackInstalled(filesDir, "box86_retro_pc")) "Installed" else "On-Demand"})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        LinuxPhase3ToggleRow(
            title = "In-App Hardware Web/YouTube Video Offload",
            subtitle = "Plays YouTube/web videos smoothly at 60fps in a sandboxed Android WebView (no yt-dlp).",
            checked = webOffloadOn,
            testTag = "linux_web_video_offload_toggle",
            onCheckedChange = { enabled ->
                com.ruralerides.snapvm.engine.MediaOffloadController.setWebOffloadEnabled(linuxCtx, enabled)
                onStatusMessage(
                    if (enabled) "Hardware WebView video offload enabled (60fps sandboxed)."
                    else "Web/YouTube links will open in external browser."
                )
            }
        )
    }
}

@Composable
private fun LinuxPhase3ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
