package com.ruralerides.snapvm.ui.screens

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.ruralerides.snapvm.engine.QemuProcessManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.BuildConfig
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.AppInstallDiffTracker
import com.ruralerides.snapvm.engine.Box64WineRootfsHelper
import com.ruralerides.snapvm.engine.ContainerMaxProvisioner
import com.ruralerides.snapvm.engine.ContainerSnapshotManager
import com.ruralerides.snapvm.engine.ProtonRuntimeAuditor
import com.ruralerides.snapvm.engine.SmartWindowContextEngine
import com.ruralerides.snapvm.engine.SnapVmAdaptiveGovernor
import com.ruralerides.snapvm.engine.SnapVmCrashShield
import com.ruralerides.snapvm.engine.SnapVmDeltaJournal
import com.ruralerides.snapvm.engine.SnapVmWindowDecorator
import com.ruralerides.snapvm.engine.VulkanCapabilityProber
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import java.security.MessageDigest
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WineProcessHibernator
import com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine
import com.ruralerides.snapvm.engine.WineThemeRegistrySync
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Phase 6 & Phase 7 Settings Suite:
 * - Simple Mode default (`isAdvancedMode = false`) with clean toggle to Advanced Mode
 * - True Windows XP -> Windows 11 Era Titlebar & Chrome picker with live interactive preview
 * - Strictly Advanced Mode controls: Adaptive Governor, Zero-CPU Hibernation, Delta Prefix Shield,
 *   Vulkan/BCn/D3D 1-12 matrix, Kernel Sync & CPU Topology, Full-Max 7-Step Provisioner,
 *   Named Restore Points, Clean Uninstall Manifests, and About Permanent Signing Token verification.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapVmAdvancedSettingsSuite(
    activeContainer: VirtualMachineEntity?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()

    var isAdvancedMode by remember { mutableStateOf(SmartWindowContextEngine.isAdvancedMode(context)) }
    var selectedEra by remember { mutableStateOf(SnapVmWindowDecorator.loadSelectedEra(context)) }
    var taskbarEraSync by remember { mutableStateOf(SnapVmWindowDecorator.isTaskbarEraSyncEnabled(context)) }
    var modalAutoZoom by remember { mutableStateOf(SmartWindowContextEngine.isModalAutoZoomEnabled(context)) }
    var autoInputSwitch by remember { mutableStateOf(SmartWindowContextEngine.isAutoInputSwitchEnabled(context)) }
    var selectedGovMode by remember { mutableStateOf(SnapVmAdaptiveGovernor.GovernorMode.AUTO_SMART) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    val prefixDir = remember(context, activeContainer?.id) {
        activeContainer?.let { File(context.filesDir, "wine_prefix_vm_${it.id}") }
    }
    var hasCustomMsstyles by remember(prefixDir) {
        mutableStateOf(prefixDir?.let { File(it, "drive_c/windows/resources/themes/custom/custom.msstyles").isFile } ?: false)
    }

    val provisionProgress by ContainerMaxProvisioner.progress.collectAsState()
    val hibernatedList by WineProcessHibernator.hibernatedProcesses.collectAsState()

    val msstylesPickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && prefixDir != null) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val temp = File(context.cacheDir, "picked_theme_${System.currentTimeMillis()}.msstyles")
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        java.io.FileOutputStream(temp).use { output -> input.copyTo(output) }
                    }
                    val imported = WineThemeRegistrySync.importCustomMsstyles(prefixDir, temp)
                    WineThemeRegistrySync.syncThemeToRegistry(prefixDir, selectedEra.id, customMsstylesPath = imported.absolutePath)
                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        hasCustomMsstyles = true
                        statusNotice = "Imported custom theme: ${imported.name} & applied to ThemeManager."
                    }
                } catch (e: Exception) {
                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        statusNotice = "Failed to import .msstyles: ${e.message}"
                    }
                } finally {
                    temp.delete()
                }
            }
        }
    }
    var wineRoot by remember(context) { mutableStateOf<File?>(null) }
    var vkCaps by remember(context) { mutableStateOf<VulkanCapabilityProber.VulkanCapabilities?>(null) }
    var syncProbe by remember { mutableStateOf<WineSyncAndTopologyEngine.SyncProbeResult?>(null) }
    var cpuTopo by remember { mutableStateOf<WineSyncAndTopologyEngine.CpuTopologyResult?>(null) }
    var crashReportsCount by remember(context) { mutableStateOf(0) }
    LaunchedEffect(context) {
        val probed = withContext(Dispatchers.IO) {
            listOf(
                Box64WineRootfsHelper.findWineRootfs(context),
                VulkanCapabilityProber.probeHostCapabilities(context),
                WineSyncAndTopologyEngine.probeKernelSync(),
                WineSyncAndTopologyEngine.probeCpuTopology(),
                SnapVmCrashShield.listCrashReports(context.filesDir).size
            )
        }
        wineRoot = probed[0] as? File
        vkCaps = probed[1] as? VulkanCapabilityProber.VulkanCapabilities
        syncProbe = probed[2] as? WineSyncAndTopologyEngine.SyncProbeResult
        cpuTopo = probed[3] as? WineSyncAndTopologyEngine.CpuTopologyResult
        crashReportsCount = (probed[4] as? Int) ?: 0
    }
    val bcnPolicy = remember(vkCaps) {
        vkCaps?.let { VulkanCapabilityProber.computeBcnWrapperPolicy(it.gpuFamily) }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Simple Mode vs Advanced Mode Switch + Appearance & Windows Era Theme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmCardChrome(tokens)
                .padding(14.dp)
                .testTag("snapvm_appearance_and_mode_card"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Advanced Mode",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = if (isAdvancedMode) {
                            "Showing full 2026 Wine/Proton, Vulkan/BCn, Governor & Registry controls"
                        } else {
                            "Simple Mode active — clean, jargon-free controls for everyday use"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                }
                Switch(
                    checked = isAdvancedMode,
                    onCheckedChange = { enabled ->
                        isAdvancedMode = enabled
                        SmartWindowContextEngine.setAdvancedMode(context, enabled)
                    },
                    modifier = Modifier.testTag("snapvm_advanced_mode_switch")
                )
            }

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

            Text(
                text = "Windows Era Titlebar & Chrome (Win95 – Win11)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )

            // Live GPU-accelerated preview of selected Windows Era titlebar
            SnapVmWindowDecorator.EraTitlebarChrome(
                title = "${selectedEra.displayName} — Preview",
                era = selectedEra,
                isActive = true,
                onMinimize = {},
                onMaximize = {},
                onClose = {},
                onSnapLayout = { choice -> statusNotice = "Snap Layout ready: ${choice.label}" }
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SnapVmWindowDecorator.WindowsEraTheme.entries.forEach { era ->
                    FilterChip(
                        selected = selectedEra == era,
                        onClick = {
                            selectedEra = era
                            SnapVmWindowDecorator.saveSelectedEra(context, era)
                            com.ruralerides.snapvm.engine.WineContainerProcessManager.setWineEraTheme(era)
                            if (prefixDir != null) {
                                scope.launch(Dispatchers.IO) {
                                    val synced = WineThemeRegistrySync.syncThemeToRegistry(prefixDir, era.id)
                                    withContext(Dispatchers.Main) {
                                        statusNotice = if (synced) {
                                            "Applied ${era.displayName} chrome & synced interior Win32 palette."
                                        } else {
                                            "Selected ${era.displayName} chrome (registry sync waits for win64 boot)."
                                        }
                                    }
                                }
                            }
                        },
                        label = { Text(era.displayName, maxLines = 1) },
                        colors = snapVmFilterChipColors(tokens),
                        border = snapVmFilterChipBorder(tokens, selectedEra == era),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("era_theme_chip_${era.id.lowercase()}")
                    )
                }
            }

            // Custom .msstyles Theme Import & Reset
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { msstylesPickerLauncher.launch(arrayOf("*/*")) },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, tokens.borderColor),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("import_custom_msstyles_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (hasCustomMsstyles) "Change Custom .msstyles" else "Import Custom .msstyles",
                        maxLines = 1
                    )
                }
                if (hasCustomMsstyles) {
                    androidx.compose.material3.FilledTonalButton(
                        onClick = {
                            if (prefixDir != null) {
                                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                    WineThemeRegistrySync.resetToBuiltInModernTheme(prefixDir, selectedEra.id)
                                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        hasCustomMsstyles = false
                                        statusNotice = "Reset to Built-In Modern Theme (${selectedEra.displayName})"
                                    }
                                }
                            }
                        },
                        shape = RoundedCornerShape(8.dp),
                        colors = snapVmTonalButtonColors(tokens),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("reset_to_builtin_modern_theme_btn")
                    ) {
                        Text("Reset Built-In")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Taskbar Era Sync", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                Switch(
                    checked = taskbarEraSync,
                    onCheckedChange = {
                        taskbarEraSync = it
                        SnapVmWindowDecorator.setTaskbarEraSyncEnabled(context, it)
                    }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Smart Modal Auto-Zoom", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                Switch(
                    checked = modalAutoZoom,
                    onCheckedChange = {
                        modalAutoZoom = it
                        SmartWindowContextEngine.setModalAutoZoomEnabled(context, it)
                    }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Auto-Switch Trackpad / Gamepad", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                Switch(
                    checked = autoInputSwitch,
                    onCheckedChange = {
                        autoInputSwitch = it
                        SmartWindowContextEngine.setAutoInputSwitchEnabled(context, it)
                    }
                )
            }
        }

        // 2. Strictly Advanced Mode Suite (Phase 7)
        AnimatedVisibility(visible = isAdvancedMode) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Smart Wine, Proton, Governor, Sync, Topology, BCn & D3D Matrix
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .snapVmCardChrome(tokens)
                        .padding(14.dp)
                        .testTag("snapvm_advanced_engine_card"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = tokens.primaryAccent, modifier = Modifier.size(20.dp))
                        Text(
                            text = "Smart Wine, Proton & Graphics Engine",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                    }

                    val runtimeLabel = remember(wineRoot) { ProtonRuntimeAuditor.resolveTrueRuntimeDisplayLabel(wineRoot) }
                    val hodllProbe = remember(wineRoot, prefixDir) {
                        WineEngineFutureGuard.detectTranslatorModules(wineRoot, prefixDir)
                    }
                    val vaProbe = remember {
                        com.ruralerides.snapvm.engine.VirtualAddressSpaceProber.probe()
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = tokens.elevatedSurfaceColor.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("snapvm_va_space_status_badge")
                    ) {
                        Text(
                            text = "VA Space: ${vaProbe.statusBadge}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = tokens.textPrimary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    Text(
                        text = "Runtime: $runtimeLabel\n" +
                            "Translator / HODLL: ${hodllProbe.activeTranslatorLabel}\n" +
                            "Kernel Sync: ${syncProbe?.activeMode?.label ?: "Probing..."} (${syncProbe?.reason ?: ""})\n" +
                            "CPU Topology: ${cpuTopo?.summary ?: "Probing..."}\n" +
                            "GPU & BCn Gate: ${vkCaps?.gpuFamily?.label ?: "Unknown"} (Vulkan ${vkCaps?.vulkanApiMajor ?: 1}.${vkCaps?.vulkanApiMinor ?: 0}) • ${bcnPolicy?.summary ?: ""}\n" +
                            "Hibernated App PIDs: ${hibernatedList.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )

                    Text("Adaptive Wine Governor Mode", style = MaterialTheme.typography.labelMedium, color = tokens.textPrimary)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SnapVmAdaptiveGovernor.GovernorMode.entries.forEach { gm ->
                            FilterChip(
                                selected = selectedGovMode == gm,
                                onClick = {
                                    selectedGovMode = gm
                                    SnapVmAdaptiveGovernor.evaluateLive(
                                        context = context,
                                        mode = gm,
                                        cpuLoadPercent = 30,
                                        availableRamMb = 3072L
                                    )
                                    statusNotice = "Governor set to ${gm.label}."
                                },
                                label = { Text(gm.label) },
                                colors = snapVmFilterChipColors(tokens),
                                border = snapVmFilterChipBorder(tokens, selectedGovMode == gm),
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }

                    if (hibernatedList.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                val count = WineProcessHibernator.resumeAll()
                                statusNotice = "Resumed $count hibernated Windows app(s)."
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text("Resume All ${hibernatedList.size} Hibernated App(s)")
                        }
                    }
                }

                // Full-Max 7-Step Upgrade + Named Restore Points + Transactional Delta Shield
                if (activeContainer != null && prefixDir != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .snapVmCardChrome(tokens)
                            .padding(14.dp)
                            .testTag("snapvm_advanced_provision_card"),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = tokens.secondaryAccent, modifier = Modifier.size(20.dp))
                            Text(
                                text = "Container Provisioning, Restore Points & Delta Shield",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                        }

                        provisionProgress?.let { prog ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Step ${prog.stepNumber}/${prog.totalSteps}: ${prog.title}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = tokens.primaryAccent
                                )
                                LinearProgressIndicator(
                                    progress = { prog.progressFraction },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(prog.detail, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                            }
                        }

                        Button(
                            onClick = {
                                scope.launch {
                                    val res = ContainerMaxProvisioner.provisionContainerToMax(
                                        context = context,
                                        containerId = activeContainer.id,
                                        prefixDir = prefixDir,
                                        windowsEraTheme = selectedEra.id
                                    )
                                    statusNotice = res.summary
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("upgrade_container_full_max_btn")
                        ) {
                            Text("Upgrade '${activeContainer.name}' to Full Max (7 Steps)")
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val res = ContainerSnapshotManager.createRestorePoint(
                                            activeContainer.id,
                                            prefixDir,
                                            "Manual Backup"
                                        )
                                        statusNotice = res.message
                                    }
                                },
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Save Restore Point")
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val latestTxn = withContext(Dispatchers.IO) {
                                            SnapVmDeltaJournal.listCheckpoints(prefixDir).firstOrNull()
                                        }
                                        statusNotice = if (latestTxn != null) {
                                            SnapVmDeltaJournal.rollback(activeContainer.id, prefixDir, latestTxn.id).message
                                        } else {
                                            "No pre-installer delta checkpoints recorded yet."
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("Delta Rollback")
                            }
                        }

                        var manifests by remember(prefixDir) {
                            mutableStateOf<List<com.ruralerides.snapvm.engine.AppInstallDiffTracker.InstalledAppManifest>>(emptyList())
                        }
                        var restorePoints by remember(prefixDir) {
                            mutableStateOf<List<com.ruralerides.snapvm.engine.ContainerSnapshotManager.RestorePoint>>(emptyList())
                        }
                        var builtinSuiteGroups by remember(prefixDir, isAdvancedMode) {
                            mutableStateOf<Map<com.ruralerides.snapvm.engine.WineBuiltinSuiteRegistry.SuiteGroup, List<com.ruralerides.snapvm.engine.WineBuiltinSuiteRegistry.BuiltinWineApp>>>(emptyMap())
                        }
                        LaunchedEffect(prefixDir, isAdvancedMode, statusNotice) {
                            val scanned = withContext(Dispatchers.IO) {
                                val m = com.ruralerides.snapvm.engine.AppInstallDiffTracker.listInstalledManifests(prefixDir)
                                val r = com.ruralerides.snapvm.engine.ContainerSnapshotManager.listRestorePoints(prefixDir)
                                val wRoot = com.ruralerides.snapvm.engine.Box64WineRootfsHelper.findReadyWineRootfs(context)
                                val apps = com.ruralerides.snapvm.engine.WineBuiltinSuiteRegistry.discoverAvailableApps(
                                    prefixDir = prefixDir,
                                    wineRoot = wRoot,
                                    includeAdvancedMode = isAdvancedMode
                                )
                                Triple(m, r, com.ruralerides.snapvm.engine.WineBuiltinSuiteRegistry.groupByCategory(apps))
                            }
                            manifests = scanned.first
                            restorePoints = scanned.second
                            builtinSuiteGroups = scanned.third
                        }
                        val totalBuiltins = builtinSuiteGroups.values.sumOf { it.size }
                        Text(
                            text = "Saved Restore Points: ${restorePoints.size} • Tracked Clean-Uninstall Apps: ${manifests.size} • Verified Wine Built-in Apps: $totalBuiltins",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                }
            }
        }

        statusNotice?.let { notice ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textPrimary,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // 2.5 Settings -> Snappy Hybrid AI Co-Pilot
        SnappySettingsCard(activeContainer = activeContainer)

        // 3. About & Permanent Signing Token Verification (Always Visible)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmCardChrome(tokens)
                .padding(14.dp)
                .testTag("snapvm_about_signing_card"),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = tokens.secondaryAccent, modifier = Modifier.size(18.dp))
                Text(
                    text = "About & Permanent Signing Verification",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
            }
            val liveSigningSummary = remember(context) { readLiveApkSigningStatus(context) }
            Text(
                text = "App Version: ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})\n" +
                    "Pinned Permanent Signing Token: ${BuildConfig.SIGNING_TOKEN_SHORT}\n" +
                    "Live APK Certificate: $liveSigningSummary\n" +
                    "Crash Shield Reports Saved: $crashReportsCount",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )
            if (crashReportsCount > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Text(
                        text = "SnapVmCrashShield recovered cleanly from a prior session. Export a sanitized bug report in Smart Assistant.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))
            val oemChecklist = remember {
                com.ruralerides.snapvm.ui.components.buildOemBackgroundStabilityChecklist()
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("general_oem_stability_checklist"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "OEM Background-Killer Stability Checklist (${oemChecklist.oemLabel})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textPrimary
                )
                oemChecklist.steps.forEach { step ->
                    Text(
                        text = "• $step",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }
        }
    }
}

private fun readLiveApkSigningStatus(context: Context): String {
    return runCatching {
        val pm = context.packageManager
        val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signingInfo = info.signingInfo
            val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo?.signingCertificateHistory
            }
            sigs?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                .signatures?.firstOrNull()?.toByteArray()
        }
        if (certBytes == null) {
            "Not available in preview/test harness"
        } else {
            val shaHex = MessageDigest.getInstance("SHA-256").digest(certBytes)
                .joinToString("") { "%02X".format(it) }
            val liveToken = shaHex.take(12)
            val pinned = BuildConfig.SIGNING_TOKEN_SHORT.trim().uppercase()
            if (pinned == "UNPINNED" || pinned.isBlank()) {
                "$liveToken (Unpinned)"
            } else if (liveToken == pinned) {
                "$liveToken (Matched — Install-over-old verified)"
            } else {
                "$liveToken (Mismatch vs pinned $pinned — re-sign with permanent key)"
            }
        }
    }.getOrElse { "Unavailable (${it.javaClass.simpleName})" }
}
