package com.ruralerides.snapvm.ui.screens

import com.ruralerides.snapvm.engine.DeviceHardwareProfile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.AssetDownloadPhase
import com.ruralerides.snapvm.engine.Box64WineRootfsHelper
import com.ruralerides.snapvm.engine.DeviceHardwareProfiler
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.ManagedVmAssetState
import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.VmSoftwareDownloadState
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineDeviceAutoDetector
import com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.CircularProgressIndicator
import com.ruralerides.snapvm.engine.BionicWineRuntimeOption
import com.ruralerides.snapvm.engine.SnapPrefixStudioEngine
import com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix
import com.ruralerides.snapvm.engine.UniversalDeviceProfiler
import com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup
import com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.GuidedWorkloadGoal
import com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.RuntimeTrack
import com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.WineProtonReleaseOption
import com.ruralerides.snapvm.ui.components.SetupDownloadTierSection
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.cardShape
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors

private data class WineCreateFocusTab(
    val title: String,
    val icon: ImageVector,
    val tag: String
)

private val WINE_CREATE_FOCUS_TABS = listOf(
    WineCreateFocusTab("All Settings", Icons.Default.Tune, "wine_create_tab_all"),
    WineCreateFocusTab("Identity & BG", Icons.Default.DesktopWindows, "wine_create_tab_general"),
    WineCreateFocusTab("Graphics & DX", Icons.Default.DisplaySettings, "wine_create_tab_graphics"),
    WineCreateFocusTab("Translator & CPU", Icons.Default.Memory, "wine_create_tab_translator"),
    WineCreateFocusTab("Audio & Drives", Icons.AutoMirrored.Filled.VolumeUp, "wine_create_tab_audio"),
    WineCreateFocusTab("Env Vars", Icons.Default.Code, "wine_create_tab_env")
)

/**
 * Dedicated standalone Create Wine Environment Container Window modeled on Winlator's
 * full Container Creation screen:
 * - Zero virtual disk images (environment-only prefix + dosdevices symlinks)
 * - Direct Android Bionic Vanilla Wine / Proton + Bionic ARM64 Sysroot download & version picker controls
 * - Live two-tone blue/green custom background preview displaying the user's name
 * - Every setting category exposed together ("All Settings") or filterable by tab
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreateWineContainerWindow(
    draftVm: VirtualMachineEntity,
    hostSpecs: HostSystemSpecs,
    wineDownloadState: ManagedVmAssetState?,
    winlatorSysrootState: ManagedVmAssetState?,
    onDownloadAndAutoConfigureWine: (WineEnvironmentType) -> Unit,
    onCancelWineDownload: () -> Unit,
    onDownloadSysroot: () -> Unit,
    onCancelSysrootDownload: () -> Unit,
    vmSoftwareStates: Map<String, VmSoftwareDownloadState>,
    onDownloadWineSoftware: (VirtualMachineEntity, VmSoftwarePackageId) -> Unit,
    onDownloadWineStarterPack: (VirtualMachineEntity, WineEnvironmentType) -> Unit,
    onDismiss: () -> Unit,
    onCreate: (WineContainerConfig, VirtualMachineEntity, Boolean) -> Unit,
    managedAssets: Map<VmAssetId, ManagedVmAssetState> = emptyMap(),
    selectedBionicRuntime: BionicWineRuntimeOption = BionicWineRuntimeOption.VANILLA_WINE,
    liveVersions: List<WineProtonReleaseOption> = emptyList(),
    isLoadingVersions: Boolean = false,
    installingReleaseId: String? = null,
    onRefreshVersions: () -> Unit = {},
    onSelectBionicRuntime: (BionicWineRuntimeOption) -> Unit = {},
    onDownloadSpecificVersion: (WineProtonReleaseOption) -> Unit = {},
    onDownloadAsset: (VmAssetId) -> Unit = {},
    onCancelAssetDownload: (VmAssetId) -> Unit = {}
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    var universalProfile by remember { mutableStateOf<UniversalDeviceProfiler.UniversalDeviceProfile?>(null) }
    var profile by remember(context) { mutableStateOf<DeviceHardwareProfile?>(null) }
    var hwProfile by remember(hostSpecs) {
        mutableStateOf(UniversalCompatibilityMatrix.getCachedOrFastFallback(context))
    }
    LaunchedEffect(context, hostSpecs) {
        val (uProf, dProf, hProf) = withContext(kotlinx.coroutines.Dispatchers.IO) {
            val u = runCatching { UniversalDeviceProfiler.probeDevice(context) }.getOrNull()
            val d = runCatching { DeviceHardwareProfiler.getOrProbeProfile(context) }.getOrNull()
            val h = UniversalCompatibilityMatrix.probeHostHardware(context)
            Triple(u, d, h)
        }
        universalProfile = uProf
        profile = dProf
        hwProfile = hProf
    }
    var config by remember(draftVm.name, draftVm.wineEnvironmentType) {
        mutableStateOf(
            WineContainerConfig.presetFor(
                containerId = 0,
                name = draftVm.name.ifBlank { WineEnvironmentType.SOFTWARE.presetTitle },
                envType = WineEnvironmentType.fromId(draftVm.wineEnvironmentType.ifBlank { WineEnvironmentType.SOFTWARE.id }),
                profile = null
            )
        )
    }
    val initialGoal = remember(draftVm.wineEnvironmentType) {
        when (WineEnvironmentType.fromId(draftVm.wineEnvironmentType)) {
            WineEnvironmentType.GAMING -> GuidedWorkloadGoal.PC_GAMING_DX9_TO_DX12
            WineEnvironmentType.SOFTWARE -> GuidedWorkloadGoal.WINDOWS_APPS
            else -> GuidedWorkloadGoal.BALANCED_ALL_ROUND
        }
    }
    var selectedGoal by remember(initialGoal) { mutableStateOf(initialGoal) }
    val guidedPlan = remember(hostSpecs, hwProfile, selectedGoal) {
        WineProtonCatalogAndGuidedSetup.buildGuidedSetupPlan(hostSpecs, hwProfile, selectedGoal)
    }
    var chosenSlot by remember(guidedPlan.recommendedSlot) { mutableStateOf(guidedPlan.recommendedSlot) }
    var chosenRelease by remember { mutableStateOf<WineProtonReleaseOption?>(null) }
    var selectedTrack by remember(guidedPlan.recommendedTrack) { mutableStateOf(guidedPlan.recommendedTrack) }
    var selectedExtraAssets by remember(guidedPlan.goal) {
        mutableStateOf(guidedPlan.recommendedDownloads.map { it.assetId }.toSet())
    }
    var repairStatusMessage by remember { mutableStateOf<String?>(null) }
    var autoTuneStatusMessage by remember { mutableStateOf<String?>(null) }
    var activeFocusTab by remember { mutableIntStateOf(0) }
    val tabRowState = rememberLazyListState()
    val scrollState = rememberScrollState()

    LaunchedEffect(Unit) {
        if (liveVersions.isEmpty() && !isLoadingVersions) {
            onRefreshVersions()
        }
    }

    val chosenSlotAssetId = when (chosenSlot) {
        BionicWineRuntimeOption.VANILLA_WINE -> VmAssetId.WINE_VANILLA_BIONIC_ROOTFS
        BionicWineRuntimeOption.PROTON_9_0 -> VmAssetId.WINE_BOX64_MINIMAL_ROOTFS
        BionicWineRuntimeOption.PROTON_11_X64 -> VmAssetId.PROTON_11_X86_64_ROOTFS
        BionicWineRuntimeOption.PROTON_11_ARM64EC -> VmAssetId.PROTON_11_ARM64EC_ROOTFS
    }
    val activeSlotDownloadState = managedAssets[chosenSlotAssetId] ?: wineDownloadState
    val installedSlotsSnapshot by androidx.compose.runtime.produceState(
        initialValue = emptySet<BionicWineRuntimeOption>(),
        key1 = context,
        key2 = activeSlotDownloadState?.phase
    ) {
        value = withContext(kotlinx.coroutines.Dispatchers.IO) {
            BionicWineRuntimeOption.visibleUserOptions.filter { slot ->
                Box64WineRootfsHelper.isRuntimeInstalled(context.filesDir, slot)
            }.toSet()
        }
    }
    val isWineRuntimeInstalled = chosenSlot in installedSlotsSnapshot || (wineDownloadState?.phase == AssetDownloadPhase.VERIFIED_READY)
    val isSysrootInstalled by androidx.compose.runtime.produceState(
        initialValue = false,
        key1 = context,
        key2 = winlatorSysrootState?.phase
    ) {
        value = withContext(kotlinx.coroutines.Dispatchers.IO) {
            Box64WineRootfsHelper.isGlibcSysrootReady(context.filesDir)
        }
    }
    val hostCoreCount = hostSpecs.cpuCoreCount.coerceIn(4, 16)
    val liveAutoTunePreview = remember(profile, config.environmentType) {
        WineDeviceAutoDetector.detectOptimalProfile(profile, config.environmentType)
    }

    LaunchedEffect(activeFocusTab) {
        tabRowState.animateScrollToItem(activeFocusTab.coerceIn(0, WINE_CREATE_FOCUS_TABS.lastIndex))
        scrollState.scrollTo(0)
    }

    fun applyGoalAndRecommendation(goal: GuidedWorkloadGoal) {
        selectedGoal = goal
        val plan = WineProtonCatalogAndGuidedSetup.buildGuidedSetupPlan(hostSpecs, hwProfile, goal)
        chosenSlot = plan.recommendedSlot
        selectedTrack = plan.recommendedTrack
        chosenRelease = null
        selectedExtraAssets = plan.recommendedDownloads.map { it.assetId }.toSet()
        val mappedEnvType = when (goal) {
            GuidedWorkloadGoal.PC_GAMING_DX9_TO_DX12 -> WineEnvironmentType.GAMING
            GuidedWorkloadGoal.WINDOWS_APPS -> WineEnvironmentType.SOFTWARE
            else -> config.environmentType
        }
        config = config.copy(
            environmentType = mappedEnvType,
            dxWrapper = plan.recommendedDxWrapper,
            box64Preset = plan.recommendedBox64Preset,
            screenSize = plan.recommendedResolution,
            box64Mmap32 = if (plan.enable16KbPageSafety) false else plan.enable39BitVaGuard
        )
        autoTuneStatusMessage = "Recommended for ${plan.deviceTitle}: ${plan.recommendedSlot.label} + ${plan.recommendedDxWrapper.label}"
    }

    fun commitCreation(launchNow: Boolean) {
        onSelectBionicRuntime(chosenSlot)
        chosenRelease?.let { rel ->
            if (!Box64WineRootfsHelper.isRuntimeInstalled(context.filesDir, rel.targetSlot)) {
                onDownloadSpecificVersion(rel)
            }
        }
        val resolvedVersionLabel = chosenRelease?.versionLabel
            ?: Box64WineRootfsHelper.getInstalledVersionLabel(context, chosenSlot)
            ?: ""
        val pinnedConfig = config.copy(
            preferredBionicRuntime = chosenSlot.id,
            preferredRuntimeVersionLabel = resolvedVersionLabel
        )
        val updatedEntity = WineContainerConfigStore.applyConfigToEntity(draftVm, pinnedConfig).copy(
            primaryImageName = resolvedVersionLabel.ifBlank { chosenSlot.label },
            ramLimitMb = guidedPlan.recommendedRamMb,
            cpuCores = guidedPlan.recommendedCpuCores
        )
        onCreate(pinnedConfig, updatedEntity, launchNow)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            dismissOnBackPress = true,
            decorFitsSystemWindows = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .statusBarsPadding()
                .imePadding()
                .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = tokens.cardShape(),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    Brush.horizontalGradient(listOf(Color(0xFF38BDF8), Color(0xFF22C55E)))
                ),
                tonalElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .fillMaxHeight()
                    .testTag("create_wine_container_window")
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Blue & Green Two-Tone Winlator Header Strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color(0xFF0A2540), Color(0xFF0B463B))
                                )
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "New Wine Container",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Zero Disk Images • Bionic Wine Prefix",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF86EFAC),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = { commitCreation(launchNow = false) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF22C55E),
                                contentColor = Color(0xFF052E16)
                            ),
                            shape = tokens.buttonShape(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("wine_create_window_header_create_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Create",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("wine_create_window_close_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close Create Wine Window",
                                tint = Color.White
                            )
                        }
                    }

                    // Focus Strip ("All Settings" + granular Winlator tabs)
                    LazyRow(
                        state = tabRowState,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        itemsIndexed(WINE_CREATE_FOCUS_TABS) { index, tab ->
                            val selected = activeFocusTab == index
                            FilterChip(
                                selected = selected,
                                onClick = { activeFocusTab = index },
                                leadingIcon = {
                                    Icon(tab.icon, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = {
                                    Text(
                                        text = tab.title,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                colors = snapVmFilterChipColors(tokens),
                                border = snapVmFilterChipBorder(tokens, selected),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag(tab.tag)
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Scrollable Body with Download Sources + Live Named Background + All Settings
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(scrollState)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (activeFocusTab == 0 || activeFocusTab == 1) {
                            WineCustomBackgroundPreviewCard(
                                config = config,
                                modifier = Modifier.fillMaxWidth()
                            )

                            // Prefix Studio: 5 One-Tap Wine / Proton Prefix Templates
                            Surface(
                                shape = tokens.cardShape(),
                                color = tokens.elevatedSurfaceColor,
                                border = BorderStroke(1.dp, tokens.secondaryAccent.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("wine_prefix_studio_templates_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "Prefix Studio Templates (1-Tap Presets)",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.secondaryAccent
                                    )
                                    Text(
                                        text = "Pre-configures runtime slot, DX wrapper, DLL overrides, Windows version & audio latency",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        SnapPrefixStudioEngine.WinePrefixTemplate.entries.forEach { tpl ->
                                            val isPicked = config.preferredBionicRuntime == tpl.recommendedRuntime.id &&
                                                config.dxWrapper == tpl.dxWrapper &&
                                                config.windowsVersion == tpl.windowsVersion
                                            FilterChip(
                                                selected = isPicked,
                                                onClick = {
                                                    val built = SnapPrefixStudioEngine.buildConfigFromWineTemplate(
                                                        containerId = config.containerId,
                                                        customName = tpl.title,
                                                        template = tpl,
                                                        deviceProfile = universalProfile
                                                    )
                                                    config = built
                                                    chosenSlot = tpl.recommendedRuntime
                                                    autoTuneStatusMessage = "Applied Prefix Template: ${tpl.title} (${tpl.badge})"
                                                },
                                                label = {
                                                    Text(
                                                        text = "${tpl.title} • ${tpl.badge}",
                                                        style = MaterialTheme.typography.labelMedium
                                                    )
                                                },
                                                colors = snapVmFilterChipColors(tokens),
                                                border = snapVmFilterChipBorder(tokens, isPicked),
                                                shape = tokens.buttonShape(),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("wine_prefix_tpl_${tpl.id}")
                                            )
                                        }
                                    }
                                }
                            }

                            // Goal-Based Recommendation + Wine / Proton Version Picker + 3-Tier Downloads
                            Surface(
                                shape = tokens.cardShape(),
                                color = tokens.elevatedSurfaceColor,
                                border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("wine_create_goal_and_version_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AutoAwesome,
                                                contentDescription = null,
                                                tint = tokens.primaryAccent,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Column {
                                                Text(
                                                    text = "Choose Purpose & Wine / Proton Version",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = tokens.textPrimary
                                                )
                                                Text(
                                                    text = "${guidedPlan.deviceTitle} • ${guidedPlan.tierLabel}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = tokens.textSecondary
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = onRefreshVersions,
                                            modifier = Modifier.testTag("wine_create_refresh_versions_btn")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Refresh,
                                                contentDescription = "Refresh live Wine and Proton builds",
                                                tint = tokens.primaryAccent
                                            )
                                        }
                                    }

                                    // 1. What are you going to do with this Wine environment?
                                    Text(
                                        text = "What will you run in this environment?",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.textPrimary
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        GuidedWorkloadGoal.entries.forEach { goal ->
                                            val active = selectedGoal == goal
                                            FilterChip(
                                                selected = active,
                                                onClick = { applyGoalAndRecommendation(goal) },
                                                label = { Text(goal.title.substringBefore(','), maxLines = 1) },
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("wine_create_goal_${goal.id.lowercase()}")
                                            )
                                        }
                                    }

                                    // 2. Recommendation Banner
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xFF10B981).copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.45f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Text(
                                                text = "Recommended for ${selectedGoal.title}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF10B981)
                                            )
                                            Text(
                                                text = guidedPlan.summaryHeadline,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = tokens.textPrimary
                                            )
                                            Text(
                                                text = guidedPlan.rationaleBullets.firstOrNull().orEmpty(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.textSecondary
                                            )
                                        }
                                    }

                                    // 3. Pick any runtime slot (Vanilla Wine 11, Proton 11 x64, Proton 11 ARM64EC)
                                    Text(
                                        text = "Select Runtime Slot (or pick a specific live build below)",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.textPrimary
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        BionicWineRuntimeOption.visibleUserOptions.forEach { slot ->
                                            val isRec = slot == guidedPlan.recommendedSlot
                                            val isSelected = chosenSlot == slot
                                            val installed = slot in installedSlotsSnapshot
                                            val shortName = when (slot) {
                                                BionicWineRuntimeOption.VANILLA_WINE -> "Vanilla Wine"
                                                BionicWineRuntimeOption.PROTON_9_0 -> "Proton 10/9.0"
                                                BionicWineRuntimeOption.PROTON_11_X64 -> "Proton 11 x64"
                                                BionicWineRuntimeOption.PROTON_11_ARM64EC -> "Proton 11 ARM64EC"
                                            }
                                            FilterChip(
                                                selected = isSelected,
                                                onClick = {
                                                    chosenSlot = slot
                                                    chosenRelease = null
                                                    onSelectBionicRuntime(slot)
                                                    selectedTrack = when (slot) {
                                                        BionicWineRuntimeOption.VANILLA_WINE -> RuntimeTrack.VANILLA_WINE
                                                        BionicWineRuntimeOption.PROTON_11_ARM64EC -> RuntimeTrack.PROTON_ARM64EC
                                                        else -> RuntimeTrack.PROTON_VANILLA
                                                    }
                                                },
                                                label = {
                                                    val badge = buildString {
                                                        append(shortName)
                                                        if (isRec) append(" ★")
                                                        if (installed) append(" ✓")
                                                    }
                                                    Text(badge, maxLines = 1)
                                                },
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("wine_create_slot_${slot.id.lowercase()}")
                                            )
                                        }
                                    }

                                    // 4. Specific live GitHub version list for the chosen track
                                    if (isLoadingVersions) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                            Text(
                                                text = "Fetching live ${selectedTrack.shortTitle} versions from GitHub...",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.textSecondary
                                            )
                                        }
                                    } else {
                                        val slotFilter = if (selectedTrack == RuntimeTrack.PROTON_VANILLA) {
                                            BionicWineRuntimeOption.PROTON_11_X64
                                        } else {
                                            null
                                        }
                                        val groupedSeries = remember(liveVersions, selectedTrack, slotFilter) {
                                            WineProtonCatalogAndGuidedSetup.groupTrackReleases(liveVersions, selectedTrack, slotFilter)
                                        }
                                        if (groupedSeries.isNotEmpty()) {
                                            Text(
                                                text = "Live ${selectedTrack.shortTitle} Releases",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = tokens.textPrimary
                                            )
                                            groupedSeries.take(6).forEach { series ->
                                                val rel = series.latest
                                                val isRelSelected = chosenRelease?.downloadUrl == rel.downloadUrl
                                                val dlState = managedAssets[rel.assetId]
                                                val isTrackDownloading = dlState?.phase == AssetDownloadPhase.DOWNLOADING
                                                val isThisInstalling = isTrackDownloading &&
                                                    (installingReleaseId == null || installingReleaseId == rel.id)
                                                val isOtherInstalling = isTrackDownloading ||
                                                    (installingReleaseId != null && installingReleaseId != rel.id)
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = if (isRelSelected) tokens.primaryAccent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface,
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (isRelSelected) tokens.primaryAccent else tokens.borderColor
                                                    ),
                                                    onClick = {
                                                        chosenRelease = rel
                                                        chosenSlot = rel.targetSlot
                                                    },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(min = 48.dp)
                                                        .testTag("wine_create_rel_${rel.id}")
                                                ) {
                                                    Column(
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                        ) {
                                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                                Row(
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                                ) {
                                                                    Text(
                                                                        text = rel.versionLabel,
                                                                        style = MaterialTheme.typography.bodySmall,
                                                                        fontWeight = FontWeight.Bold,
                                                                        color = tokens.textPrimary,
                                                                        maxLines = 2,
                                                                        overflow = TextOverflow.Ellipsis,
                                                                        modifier = Modifier.weight(1f, fill = false)
                                                                    )
                                                                    if (rel.isRecommended && rel.track == guidedPlan.recommendedTrack) {
                                                                        Surface(
                                                                            shape = RoundedCornerShape(6.dp),
                                                                            color = Color(0xFF10B981).copy(alpha = 0.18f)
                                                                        ) {
                                                                            Text(
                                                                                text = "Recommended",
                                                                                style = MaterialTheme.typography.labelSmall,
                                                                                fontWeight = FontWeight.Bold,
                                                                                color = Color(0xFF10B981),
                                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                            )
                                                                        }
                                                                    }
                                                                }
                                                                Text(
                                                                    text = "${rel.sourceRepo} • ${rel.formattedSize}" +
                                                                        if (series.olderBuilds.isNotEmpty()) " • +${series.olderBuilds.size} older" else "",
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = tokens.textSecondary
                                                                )
                                                            }
                                                            FilledTonalButton(
                                                                onClick = {
                                                                    chosenRelease = rel
                                                                    chosenSlot = rel.targetSlot
                                                                    onDownloadSpecificVersion(rel)
                                                                },
                                                                enabled = !isThisInstalling && !isOtherInstalling,
                                                                modifier = Modifier
                                                                    .heightIn(min = 48.dp)
                                                                    .testTag("wine_create_install_rel_${rel.id}")
                                                            ) {
                                                                Text(if (isThisInstalling) "Installing..." else "Install")
                                                            }
                                                        }
                                                        if (isThisInstalling) {
                                                            val prog = dlState?.progressFraction ?: -1f
                                                            if (prog in 0f..1f && (dlState?.totalBytes ?: 0L) > 0L) {
                                                                LinearProgressIndicator(
                                                                    progress = { prog },
                                                                    modifier = Modifier.fillMaxWidth()
                                                                )
                                                            } else {
                                                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    HorizontalDivider(color = tokens.borderColor)

                                    // 5. Required, Recommended & Optional Downloads right inside Wine Creation
                                    SetupDownloadTierSection(
                                        title = "Required Downloads (${guidedPlan.requiredDownloads.size})",
                                        subtitle = "Mandatory files needed to boot this Wine/Proton container",
                                        badgeColor = Color(0xFFEF4444),
                                        items = guidedPlan.requiredDownloads,
                                        managedAssets = managedAssets,
                                        isCheckable = false,
                                        selectedIds = emptySet(),
                                        onToggleSelect = {},
                                        onDownloadAsset = onDownloadAsset,
                                        onCancelAssetDownload = onCancelAssetDownload
                                    )
                                    SetupDownloadTierSection(
                                        title = "Recommended Downloads (${guidedPlan.recommendedDownloads.size})",
                                        subtitle = "Matched to your ${guidedPlan.tierLabel} & ${selectedGoal.title}",
                                        badgeColor = Color(0xFF10B981),
                                        items = guidedPlan.recommendedDownloads,
                                        managedAssets = managedAssets,
                                        isCheckable = true,
                                        selectedIds = selectedExtraAssets,
                                        onToggleSelect = { id ->
                                            selectedExtraAssets = if (id in selectedExtraAssets) selectedExtraAssets - id else selectedExtraAssets + id
                                        },
                                        onDownloadAsset = onDownloadAsset,
                                        onCancelAssetDownload = onCancelAssetDownload
                                    )
                                    SetupDownloadTierSection(
                                        title = "Optional Downloads (${guidedPlan.optionalDownloads.size})",
                                        subtitle = "Extra codecs, .NET/HTML runtimes & legacy helpers",
                                        badgeColor = tokens.primaryAccent,
                                        items = guidedPlan.optionalDownloads,
                                        managedAssets = managedAssets,
                                        isCheckable = true,
                                        selectedIds = selectedExtraAssets,
                                        onToggleSelect = { id ->
                                            selectedExtraAssets = if (id in selectedExtraAssets) selectedExtraAssets - id else selectedExtraAssets + id
                                        },
                                        onDownloadAsset = onDownloadAsset,
                                        onCancelAssetDownload = onCancelAssetDownload
                                    )

                                    Button(
                                        onClick = {
                                            val chosenRel = chosenRelease
                                            if (chosenRel != null) {
                                                onDownloadSpecificVersion(chosenRel)
                                            }
                                            val toQueue = LinkedHashSet<VmAssetId>().apply {
                                                guidedPlan.requiredDownloads.forEach { add(it.assetId) }
                                                selectedExtraAssets.forEach { add(it) }
                                            }
                                            toQueue.forEach { assetId ->
                                                if (chosenRel != null && assetId == chosenRel.assetId) return@forEach
                                                val ph = managedAssets[assetId]?.phase
                                                if (ph != AssetDownloadPhase.VERIFIED_READY && ph != AssetDownloadPhase.DOWNLOADING) {
                                                    onDownloadAsset(assetId)
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("wine_create_download_required_and_selected_btn")
                                    ) {
                                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Download Required + ${selectedExtraAssets.size} Selected Packs")
                                    }
                                }
                            }
                        }

                        if (activeFocusTab == 0 || activeFocusTab == 1) {
                            WineGeneralTab(
                                vm = draftVm,
                                config = config,
                                isWineRuntimeInstalled = isWineRuntimeInstalled,
                                wineDownloadState = activeSlotDownloadState,
                                vmSoftwareStates = vmSoftwareStates,
                                repairStatusMessage = repairStatusMessage,
                                autoTuneStatusMessage = autoTuneStatusMessage,
                                autoTunePreview = liveAutoTunePreview,
                                hostGpuLabel = profile?.gpuFamily?.displayName ?: "Host Vulkan GPU",
                                onApplyPreset = { envType ->
                                    val preset = WineContainerConfig.presetFor(
                                        containerId = 0,
                                        name = config.name.ifBlank { envType.presetTitle },
                                        envType = envType,
                                        profile = profile
                                    )
                                    val mappedGoal = when (envType) {
                                        WineEnvironmentType.GAMING -> GuidedWorkloadGoal.PC_GAMING_DX9_TO_DX12
                                        WineEnvironmentType.SOFTWARE,
                                        WineEnvironmentType.CREATIVE_STUDIO,
                                        WineEnvironmentType.DEVELOPER_WORKSTATION -> GuidedWorkloadGoal.WINDOWS_APPS
                                        WineEnvironmentType.RETRO_CLASSIC,
                                        WineEnvironmentType.ULTRA_LITE_STABLE -> GuidedWorkloadGoal.BALANCED_ALL_ROUND
                                    }
                                    selectedGoal = mappedGoal
                                    config = preset.copy(
                                        wallpaperOwnerName = config.wallpaperOwnerName,
                                        customBackgroundStyle = config.customBackgroundStyle,
                                        launchExecutablePath = config.launchExecutablePath,
                                        drives = config.drives,
                                        preferredBionicRuntime = config.preferredBionicRuntime,
                                        preferredRuntimeVersionLabel = config.preferredRuntimeVersionLabel
                                    )
                                    autoTuneStatusMessage = WineDeviceAutoDetector.detectOptimalProfile(profile, envType).rationale
                                },
                                onAutoDetectDevice = {
                                    autoTuneStatusMessage = "Auto-detecting device capabilities..."
                                    coroutineScope.launch {
                                        val freshProfile = withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            runCatching {
                                                DeviceHardwareProfiler.getOrProbeProfile(context, forceRescan = true)
                                            }.getOrNull()
                                        }
                                        profile = freshProfile
                                        val (tuned, report) = WineDeviceAutoDetector.applyAutoDetectedProfile(config, freshProfile)
                                        config = tuned
                                        autoTuneStatusMessage = report.rationale
                                    }
                                },
                                onDownloadAndAutoConfigureWine = onDownloadAndAutoConfigureWine,
                                onCancelWineDownload = { onCancelAssetDownload(chosenSlotAssetId) },
                                onDownloadWineSoftware = { pkg -> onDownloadWineSoftware(draftVm, pkg) },
                                onDownloadWineStarterPack = { onDownloadWineStarterPack(draftVm, config.environmentType) },
                                onRepairPrefix = {
                                    repairStatusMessage = "Prefix will be provisioned with Winlator dosdevices, theme, and user.reg on creation."
                                },
                                onChange = { config = it }
                            )
                        }

                        if (activeFocusTab == 0 || activeFocusTab == 2) {
                            WineGraphicsDxTab(
                                config = config,
                                onChange = { config = it }
                            )
                        }

                        if (activeFocusTab == 0 || activeFocusTab == 3) {
                            WineTranslatorCpuTab(
                                config = config,
                                hostCoreCount = hostCoreCount,
                                onChange = { config = it }
                            )
                        }

                        if (activeFocusTab == 0 || activeFocusTab == 4) {
                            WineAudioDllDrivesTab(
                                config = config,
                                onChange = { config = it }
                            )
                        }

                        if (activeFocusTab == 0 || activeFocusTab == 5) {
                            WineEnvVarsPreviewTab(
                                config = config,
                                onChange = { config = it }
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Pinned Bottom Create Action Bar
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { commitCreation(launchNow = false) },
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(0.85f)
                                    .heightIn(min = 48.dp)
                                    .testTag("wine_create_window_save_button")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Create",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Button(
                                onClick = { commitCreation(launchNow = true) },
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1.15f)
                                    .heightIn(min = 48.dp)
                                    .testTag("wine_create_window_save_launch_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Create & Launch",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WineSourcesDownloadCard(
    isWineInstalled: Boolean,
    wineState: ManagedVmAssetState?,
    isSysrootInstalled: Boolean,
    sysrootState: ManagedVmAssetState?,
    onDownloadWine: () -> Unit,
    onCancelWine: () -> Unit,
    onDownloadSysroot: () -> Unit,
    onCancelSysroot: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0A1B2E).copy(alpha = 0.85f),
        border = BorderStroke(
            1.dp,
            Brush.horizontalGradient(listOf(Color(0xFF38BDF8), Color(0xFF22C55E)))
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wine_create_sources_download_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Wine & Winlator Runtime Sources",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF7DD3FC)
            )
            DownloadSourceRow(
                title = "Android Bionic Proton 11 (x86_64 .wcp)",
                sourceUrl = wineState?.downloadUrl ?: VmAssetId.PROTON_11_X86_64_ROOTFS.defaultUrl,
                isInstalled = isWineInstalled,
                state = wineState,
                installLabel = if (isWineInstalled) "Re-Verify Proton 11" else "Download Proton 11",
                buttonTag = "wine_create_download_wine_btn",
                onDownload = onDownloadWine,
                onCancel = onCancelWine
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
            DownloadSourceRow(
                title = "Android Bionic ARM64 Sysroot (Termux X11 / Font)",
                sourceUrl = sysrootState?.downloadUrl ?: VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64.defaultUrl,
                isInstalled = isSysrootInstalled,
                state = sysrootState,
                installLabel = if (isSysrootInstalled) "Re-Verify Sysroot" else "Download Sysroot",
                buttonTag = "wine_create_download_sysroot_btn",
                onDownload = onDownloadSysroot,
                onCancel = onCancelSysroot
            )
        }
    }
}

@Composable
private fun DownloadSourceRow(
    title: String,
    sourceUrl: String,
    isInstalled: Boolean,
    state: ManagedVmAssetState?,
    installLabel: String,
    buttonTag: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val busy = state?.phase == AssetDownloadPhase.DOWNLOADING || state?.phase == AssetDownloadPhase.VERIFYING_SHA256
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (isInstalled) Icons.Default.CheckCircle else Icons.Default.CloudDownload,
                contentDescription = null,
                tint = if (isInstalled) Color(0xFF22C55E) else Color(0xFF38BDF8),
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Text(
                    text = sourceUrl,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF94A3B8),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (busy) {
                OutlinedButton(
                    onClick = onCancel,
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel", style = MaterialTheme.typography.labelSmall)
                }
            } else {
                FilledTonalButton(
                    onClick = onDownload,
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(buttonTag)
                ) {
                    Icon(
                        imageVector = if (isInstalled) Icons.Default.Refresh else Icons.Default.CloudDownload,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(installLabel, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
        if (busy) {
            val pct = (state.progressFraction * 100f).toInt().coerceIn(0, 100)
            LinearProgressIndicator(
                progress = { state.progressFraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = if (state.phase == AssetDownloadPhase.VERIFYING_SHA256) {
                    "Extracting & verifying SHA-256..."
                } else {
                    "Downloading... $pct%"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF38BDF8)
            )
        } else if (state?.phase == AssetDownloadPhase.ERROR && !state.errorMessage.isNullOrBlank()) {
            Text(
                text = state.errorMessage,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}
