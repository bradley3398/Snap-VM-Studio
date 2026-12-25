package com.ruralerides.snapvm.ui.components

import kotlinx.coroutines.withContext
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.engine.AssetDownloadPhase
import com.ruralerides.snapvm.engine.BionicWineRuntimeOption
import com.ruralerides.snapvm.engine.Box64WineRootfsHelper
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.ManagedVmAssetState
import com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup
import com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.GuidedWorkloadGoal
import com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.RuntimeTrack
import com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.WineProtonReleaseOption
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens

/**
 * Interactive 3-step Guided Device Setup modal sheet that probes real Android hardware
 * (CPU, RAM, GPU/Vulkan/Turnip, Kernel page size, VA width, KVM), recommends the optimal
 * Vanilla Wine / Proton Vanilla / Proton ARM64EC runtime + DX wrapper + Box64/FEX tuning,
 * lets the user pick any specific live GitHub version, and applies + downloads missing packs.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GuidedDeviceSetupSheet(
    hostSpecs: HostSystemSpecs,
    selectedRuntime: BionicWineRuntimeOption,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    liveVersions: List<WineProtonReleaseOption>,
    isLoadingVersions: Boolean,
    versionsStatus: String?,
    installingReleaseId: String? = null,
    releaseInstallErrors: Map<String, String> = emptyMap(),
    onRefreshVersions: () -> Unit,
    onSelectInstalledSlot: (BionicWineRuntimeOption) -> Unit,
    onDownloadSpecificVersion: (WineProtonReleaseOption) -> Unit,
    onDownloadAsset: (VmAssetId) -> Unit = {},
    onCancelAssetDownload: (VmAssetId) -> Unit = {},
    existingWineContainerName: String? = null,
    onApplyGuidedSetup: (GuidedWorkloadGoal, WineProtonReleaseOption?, Boolean, Set<VmAssetId>, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var step by remember { mutableIntStateOf(0) }
    var selectedGoal by remember { mutableStateOf(GuidedWorkloadGoal.BALANCED_ALL_ROUND) }
    var selectedTrackFilter by remember { mutableStateOf<RuntimeTrack?>(null) }
    var selectedProtonSlotFilter by remember { mutableStateOf<BionicWineRuntimeOption?>(null) }
    var chosenRelease by remember { mutableStateOf<WineProtonReleaseOption?>(null) }
    var createNewContainer by remember { mutableStateOf(true) }

    var hwProfile by remember(hostSpecs) {
        mutableStateOf(UniversalCompatibilityMatrix.probeHostHardware(context))
    }
    LaunchedEffect(context, hostSpecs) {
        hwProfile = withContext(kotlinx.coroutines.Dispatchers.IO) {
            UniversalCompatibilityMatrix.probeHostHardware(context)
        }
    }
    val plan = remember(hostSpecs, hwProfile, selectedGoal) {
        WineProtonCatalogAndGuidedSetup.buildGuidedSetupPlan(hostSpecs, hwProfile, selectedGoal)
    }
    var selectedExtraAssets by remember(plan.goal) {
        mutableStateOf(plan.recommendedDownloads.map { it.assetId }.toSet())
    }

    val managedPhases = remember(managedAssets) {
        managedAssets.values.map { it.phase }
    }
    val installedSlotsSnapshot by androidx.compose.runtime.produceState(
        initialValue = emptyMap<BionicWineRuntimeOption, Pair<Boolean, String?>>(),
        key1 = context,
        key2 = managedPhases
    ) {
        value = withContext(kotlinx.coroutines.Dispatchers.IO) {
            BionicWineRuntimeOption.entries.associateWith { slot ->
                val installed = Box64WineRootfsHelper.isRuntimeInstalled(context.filesDir, slot)
                val verLabel = Box64WineRootfsHelper.getInstalledVersionLabel(context, slot)
                installed to verLabel
            }
        }
    }

    LaunchedEffect(Unit) {
        if (liveVersions.isEmpty() && !isLoadingVersions) {
            onRefreshVersions()
        }
    }

    LaunchedEffect(plan.recommendedTrack) {
        if (selectedTrackFilter == null) {
            selectedTrackFilter = plan.recommendedTrack
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.cardContainerColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState())
                .testTag("guided_device_setup_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = tokens.primaryAccent,
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = "Guided Device Setup",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "${plan.deviceTitle} • ${plan.tierLabel}",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onRefreshVersions,
                    modifier = Modifier.testTag("guided_setup_refresh_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh live Wine and Proton versions",
                        tint = tokens.primaryAccent
                    )
                }
            }

            // Step navigation pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("1. Device Specs", "2. Goal & Version", "3. Review & Apply").forEachIndexed { idx, label ->
                    FilterChip(
                        selected = step == idx,
                        onClick = { step = idx },
                        label = { Text(label, maxLines = 1) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("guided_setup_step_$idx")
                    )
                }
            }

            when (step) {
                0 -> {
                    // STEP 1: Live Probed Device Specs
                    Text(
                        text = "Live Hardware Probe",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    plan.specRows.forEach { row ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = tokens.elevatedSurfaceColor,
                            border = BorderStroke(
                                1.dp,
                                if (row.isOptimal) Color(0xFF10B981).copy(alpha = 0.4f) else Color(0xFFF59E0B).copy(alpha = 0.45f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = row.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = tokens.textSecondary
                                    )
                                    Text(
                                        text = row.value,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tokens.textPrimary
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (row.isOptimal) Color(0xFF10B981).copy(alpha = 0.16f) else Color(0xFFF59E0B).copy(alpha = 0.18f)
                                ) {
                                    Text(
                                        text = row.statusTag,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (row.isOptimal) Color(0xFF10B981) else Color(0xFFF59E0B),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Installed Runtime Slots summary
                    Text(
                        text = "Installed Runtime Slots",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    BionicWineRuntimeOption.entries.forEach { slot ->
                        val slotInfo = installedSlotsSnapshot[slot]
                        val installed = slotInfo?.first == true
                        val versionTag = slotInfo?.second
                        val mismatchWarning = if (installed) {
                            com.ruralerides.snapvm.engine.VmAssetDownloadManager.detectSlotVersionMismatch(slot, versionTag)
                        } else null
                        val isActive = selectedRuntime == slot
                        val hasMismatch = mismatchWarning != null
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                isActive -> tokens.primaryAccent.copy(alpha = 0.14f)
                                hasMismatch -> Color(0xFFF59E0B).copy(alpha = 0.10f)
                                else -> tokens.elevatedSurfaceColor
                            },
                            border = BorderStroke(
                                1.dp,
                                when {
                                    hasMismatch -> Color(0xFFF59E0B)
                                    isActive -> tokens.primaryAccent
                                    else -> tokens.borderColor
                                }
                            ),
                            onClick = { onSelectInstalledSlot(slot) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("guided_slot_${slot.id.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = slot.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tokens.textPrimary
                                    )
                                    Text(
                                        text = when {
                                            hasMismatch -> "$mismatchWarning Open Step 2 to install a matching build."
                                            installed && !versionTag.isNullOrBlank() -> "Installed: $versionTag"
                                            installed -> "Installed & verified Bionic ELF"
                                            else -> "Not downloaded yet"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when {
                                            hasMismatch -> Color(0xFFF59E0B)
                                            installed -> Color(0xFF10B981)
                                            else -> tokens.textSecondary
                                        }
                                    )
                                }
                                Icon(
                                    imageVector = when {
                                        hasMismatch -> Icons.Default.Warning
                                        installed -> Icons.Default.CheckCircle
                                        else -> Icons.Default.CloudDownload
                                    },
                                    contentDescription = when {
                                        hasMismatch -> "Version mismatch"
                                        installed -> "Installed"
                                        else -> "Not installed"
                                    },
                                    tint = when {
                                        hasMismatch -> Color(0xFFF59E0B)
                                        installed -> Color(0xFF10B981)
                                        else -> tokens.textSecondary
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Button(
                        onClick = { step = 1 },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("guided_setup_next_step_1")
                    ) {
                        Text("Continue to Goal & Version Picker")
                    }
                }

                1 -> {
                    // STEP 2: Choose Workload Goal & Live Wine/Proton Version
                    Text(
                        text = "What will you run on this device?",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    GuidedWorkloadGoal.entries.forEach { goal ->
                        val active = selectedGoal == goal
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) tokens.primaryAccent.copy(alpha = 0.16f) else tokens.elevatedSurfaceColor,
                            border = BorderStroke(1.dp, if (active) tokens.primaryAccent else tokens.borderColor),
                            onClick = {
                                selectedGoal = goal
                                val updatedPlan = WineProtonCatalogAndGuidedSetup.buildGuidedSetupPlan(hostSpecs, hwProfile, goal)
                                selectedTrackFilter = updatedPlan.recommendedTrack
                                chosenRelease = null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("guided_goal_${goal.id.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = goal.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.textPrimary
                                    )
                                    Text(
                                        text = goal.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.textSecondary
                                    )
                                }
                                if (active) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Selected goal",
                                        tint = tokens.primaryAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = tokens.borderColor)

                    // Recommended highlight banner
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF10B981).copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Recommended for ${plan.deviceTitle}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF10B981)
                            )
                            Text(
                                text = plan.summaryHeadline,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = tokens.textPrimary
                            )
                        }
                    }

                    // Live Wine / Proton Vanilla / Proton ARM64EC Version Picker
                    Text(
                        text = "Pick Wine / Proton Vanilla / ARM64EC Version (Live GitHub)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        RuntimeTrack.entries.forEach { track ->
                            val selected = selectedTrackFilter == track
                            FilterChip(
                                selected = selected,
                                onClick = { selectedTrackFilter = track },
                                label = {
                                    val recMark = if (track == plan.recommendedTrack) " ★" else ""
                                    Text("${track.shortTitle}$recMark", maxLines = 1)
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("guided_track_${track.id.lowercase()}")
                            )
                        }
                    }

                    val activeTrack = selectedTrackFilter ?: plan.recommendedTrack
                    if (activeTrack == RuntimeTrack.PROTON_VANILLA) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf<Pair<BionicWineRuntimeOption?, String>>(
                                null to "All Proton x64",
                                BionicWineRuntimeOption.PROTON_11_X64 to "Proton 11 only",
                                BionicWineRuntimeOption.PROTON_9_0 to "Proton 10 / 9.0 only"
                            ).forEach { (slotOption, label) ->
                                FilterChip(
                                    selected = selectedProtonSlotFilter == slotOption,
                                    onClick = { selectedProtonSlotFilter = slotOption },
                                    label = { Text(label, maxLines = 1) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("guided_proton_filter_${slotOption?.id?.lowercase() ?: "all"}")
                                )
                            }
                        }
                    }
                    Text(
                        text = activeTrack.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )

                    if (isLoadingVersions) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = versionsStatus ?: "Querying live GitHub releases...",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary
                            )
                        }
                    } else {
                        val effectiveSlotFilter = if (activeTrack == RuntimeTrack.PROTON_VANILLA) selectedProtonSlotFilter else null
                        val groupedSeries = remember(liveVersions, activeTrack, effectiveSlotFilter) {
                            WineProtonCatalogAndGuidedSetup.groupTrackReleases(liveVersions, activeTrack, effectiveSlotFilter)
                        }
                        var expandedSeriesKeys by remember(activeTrack, effectiveSlotFilter) { mutableStateOf(emptySet<String>()) }
                        if (groupedSeries.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = tokens.elevatedSurfaceColor,
                                border = BorderStroke(1.dp, tokens.borderColor),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = versionsStatus ?: "No live versions loaded yet for ${activeTrack.shortTitle}.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.textSecondary
                                    )
                                    OutlinedButton(
                                        onClick = onRefreshVersions,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("guided_retry_fetch_versions")
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Retry Live GitHub Fetch")
                                    }
                                }
                            }
                        } else {
                            groupedSeries.take(10).forEach { series ->
                                val visibleBuilds = if (series.seriesKey in expandedSeriesKeys) {
                                    listOf(series.latest) + series.olderBuilds
                                } else {
                                    listOf(series.latest)
                                }
                                visibleBuilds.forEach { rel ->
                                    val isChosen = chosenRelease?.downloadUrl == rel.downloadUrl
                                    val dlState = managedAssets[rel.assetId]
                                    val isTrackDownloading = dlState?.phase == AssetDownloadPhase.DOWNLOADING
                                    val isSlotBusy = com.ruralerides.snapvm.engine.VmAssetDownloadManager.activeExtractionSlots.contains(rel.targetSlot) ||
                                        isTrackDownloading || installingReleaseId != null
                                    val isThisInstalling = isTrackDownloading &&
                                        (installingReleaseId == null || installingReleaseId == rel.id)
                                    val inlineError = releaseInstallErrors[rel.id] ?: (if (dlState?.phase == AssetDownloadPhase.ERROR) dlState.errorMessage else null)
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isChosen) tokens.primaryAccent.copy(alpha = 0.16f) else tokens.elevatedSurfaceColor,
                                        border = BorderStroke(
                                            1.dp,
                                            if (isChosen) tokens.primaryAccent else tokens.borderColor
                                        ),
                                        onClick = { chosenRelease = rel },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("guided_release_${rel.id}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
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
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            color = tokens.textPrimary,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.weight(1f, fill = false)
                                                        )
                                                        if (rel.isRecommended) {
                                                            Surface(
                                                                shape = RoundedCornerShape(6.dp),
                                                                color = Color(0xFF10B981).copy(alpha = 0.18f)
                                                            ) {
                                                                Text(
                                                                    text = "Latest",
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = Color(0xFF10B981),
                                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                    Text(
                                                        text = "${WineProtonCatalogAndGuidedSetup.slotBadgeLabel(rel.targetSlot)} • ${rel.sourceRepo} • ${rel.formattedSize}" +
                                                            if (rel.publishedAt.isNotBlank()) " • ${rel.publishedAt}" else "",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = tokens.textSecondary
                                                    )
                                                }
                                                FilledTonalButton(
                                                    onClick = {
                                                        chosenRelease = rel
                                                        onDownloadSpecificVersion(rel)
                                                    },
                                                    enabled = !isThisInstalling && !isSlotBusy,
                                                    modifier = Modifier
                                                        .heightIn(min = 48.dp)
                                                        .testTag("guided_install_release_${rel.id}")
                                                ) {
                                                    Text(if (isThisInstalling) "Installing..." else if (isSlotBusy && !isThisInstalling) "Slot busy" else "Install")
                                                }
                                            }
                                            if (!inlineError.isNullOrBlank()) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text(
                                                        text = inlineError,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.error,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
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
                                                dlState?.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                                                    Text(
                                                        text = msg,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = tokens.textSecondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (series.olderBuilds.isNotEmpty()) {
                                    val isExpanded = series.seriesKey in expandedSeriesKeys
                                    androidx.compose.material3.TextButton(
                                        onClick = {
                                            expandedSeriesKeys = if (isExpanded) {
                                                expandedSeriesKeys - series.seriesKey
                                            } else {
                                                expandedSeriesKeys + series.seriesKey
                                            }
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("guided_toggle_series_${series.latest.id}")
                                    ) {
                                        Text(
                                            text = if (isExpanded) {
                                                "Hide ${series.olderBuilds.size} older daily build(s)"
                                            } else {
                                                "Show ${series.olderBuilds.size} older daily build(s)"
                                            },
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { step = 0 },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("guided_setup_back_0")
                        ) {
                            Text("Back")
                        }
                        Button(
                            onClick = { step = 2 },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("guided_setup_next_step_2")
                        ) {
                            Text("Review Plan")
                        }
                    }
                }

                else -> {
                    // STEP 3: Review Tuned Profile & Apply
                    Text(
                        text = "Hardware-Matched Setup Summary",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = tokens.elevatedSurfaceColor,
                        border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Runtime: ${chosenRelease?.versionLabel ?: plan.recommendedSlot.label}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "Graphics Pipeline: ${plan.recommendedDxWrapper.label}",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "Translator & Safety: ${plan.recommendedTranslator} (${plan.recommendedBox64Preset.label})",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "Container Allocation: ${plan.recommendedRamMb} MB RAM • ${plan.recommendedCpuCores} vCPUs • ${plan.recommendedResolution}",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textPrimary
                            )
                        }
                    }

                    Text(
                        text = "Why These Settings Match Your Device",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    plan.rationaleBullets.forEach { bullet ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF10B981),
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(16.dp)
                            )
                            Text(
                                text = bullet,
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary
                            )
                        }
                    }

                    // 1. REQUIRED DOWNLOADS
                    SetupDownloadTierSection(
                        title = "Required Downloads (${plan.requiredDownloads.size})",
                        subtitle = "Mandatory files needed to boot Wine/Proton on your device",
                        badgeColor = Color(0xFFEF4444),
                        items = plan.requiredDownloads,
                        managedAssets = managedAssets,
                        isCheckable = false,
                        selectedIds = emptySet(),
                        onToggleSelect = {},
                        onDownloadAsset = onDownloadAsset,
                        onCancelAssetDownload = onCancelAssetDownload
                    )

                    // 2. RECOMMENDED DOWNLOADS
                    SetupDownloadTierSection(
                        title = "Recommended Downloads (${plan.recommendedDownloads.size})",
                        subtitle = "Matched to your ${plan.tierLabel} & ${plan.goal.title}",
                        badgeColor = Color(0xFF10B981),
                        items = plan.recommendedDownloads,
                        managedAssets = managedAssets,
                        isCheckable = true,
                        selectedIds = selectedExtraAssets,
                        onToggleSelect = { id ->
                            selectedExtraAssets = if (id in selectedExtraAssets) {
                                selectedExtraAssets - id
                            } else {
                                selectedExtraAssets + id
                            }
                        },
                        onDownloadAsset = onDownloadAsset,
                        onCancelAssetDownload = onCancelAssetDownload
                    )

                    // 3. OPTIONAL DOWNLOADS
                    SetupDownloadTierSection(
                        title = "Optional Downloads (${plan.optionalDownloads.size})",
                        subtitle = "Extra codecs, .NET/HTML runtimes & retro/DX12 compatibility packs",
                        badgeColor = tokens.primaryAccent,
                        items = plan.optionalDownloads,
                        managedAssets = managedAssets,
                        isCheckable = true,
                        selectedIds = selectedExtraAssets,
                        onToggleSelect = { id ->
                            selectedExtraAssets = if (id in selectedExtraAssets) {
                                selectedExtraAssets - id
                            } else {
                                selectedExtraAssets + id
                            }
                        },
                        onDownloadAsset = onDownloadAsset,
                        onCancelAssetDownload = onCancelAssetDownload
                    )

                    // Wine Container Setup Target
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = tokens.elevatedSurfaceColor,
                        border = BorderStroke(1.dp, tokens.primaryAccent.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Wine Container Setup",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            if (existingWineContainerName != null) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    FilterChip(
                                        selected = createNewContainer,
                                        onClick = { createNewContainer = true },
                                        label = { Text("Create New Wine Container") },
                                        modifier = Modifier.testTag("guided_setup_create_new_container_chip")
                                    )
                                    FilterChip(
                                        selected = !createNewContainer,
                                        onClick = { createNewContainer = false },
                                        label = { Text("Update $existingWineContainerName", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        modifier = Modifier.testTag("guided_setup_update_existing_container_chip")
                                    )
                                }
                            } else {
                                Text(
                                    text = "Will create, wire, and initialize a ready-to-launch Wine container automatically.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }

                    val selectedCount = selectedExtraAssets.size
                    val effectiveCreateNew = existingWineContainerName == null || createNewContainer
                    Button(
                        onClick = {
                            onApplyGuidedSetup(selectedGoal, chosenRelease, true, selectedExtraAssets, effectiveCreateNew)
                            onDismiss()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("guided_setup_apply_and_download_btn")
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (selectedCount > 0) {
                                if (effectiveCreateNew) "Create Container & Download Required + $selectedCount"
                                else "Update Container & Download Required + $selectedCount"
                            } else {
                                if (effectiveCreateNew) "Create Wine Container & Download Required"
                                else "Update Wine Container & Download Required"
                            }
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            onApplyGuidedSetup(selectedGoal, chosenRelease, true, emptySet(), effectiveCreateNew)
                            onDismiss()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("guided_setup_download_required_only_btn")
                    ) {
                        Text(
                            if (effectiveCreateNew) "Create Container & Download Required Only"
                            else "Update Container & Download Required Only"
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onApplyGuidedSetup(selectedGoal, chosenRelease, false, emptySet(), effectiveCreateNew)
                            onDismiss()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("guided_setup_apply_config_only_btn")
                    ) {
                        Text(
                            if (effectiveCreateNew) "Create & Configure Wine Container Now"
                            else "Apply Container Tuning Now"
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
internal fun SetupDownloadTierSection(
    title: String,
    subtitle: String,
    badgeColor: Color,
    items: List<WineProtonCatalogAndGuidedSetup.SetupDownloadItem>,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    isCheckable: Boolean,
    selectedIds: Set<VmAssetId>,
    onToggleSelect: (VmAssetId) -> Unit,
    onDownloadAsset: (VmAssetId) -> Unit,
    onCancelAssetDownload: (VmAssetId) -> Unit
) {
    if (items.isEmpty()) return
    val tokens = LocalSnapVmThemeTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = badgeColor
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
            }
        }
        items.forEach { item ->
            val dlState = managedAssets[item.assetId]
            val phase = dlState?.phase
            val isReady = phase == AssetDownloadPhase.VERIFIED_READY
            val isDownloading = phase == AssetDownloadPhase.DOWNLOADING
            val checked = !isCheckable || item.assetId in selectedIds
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = tokens.elevatedSurfaceColor,
                border = BorderStroke(
                    1.dp,
                    if (isReady) Color(0xFF10B981).copy(alpha = 0.45f)
                    else if (isCheckable && checked) badgeColor.copy(alpha = 0.45f)
                    else tokens.borderColor
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("guided_dl_${item.tier.name.lowercase()}_${item.assetId.name.lowercase()}")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isCheckable) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { onToggleSelect(item.assetId) },
                                modifier = Modifier.testTag("guided_dl_chk_${item.assetId.name.lowercase()}")
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = item.assetId.title,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${item.reason} (${item.assetId.approximateSizeLabel.ifBlank { "Live" }})",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }
                        when {
                            isReady -> {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Installed",
                                    tint = Color(0xFF10B981),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            isDownloading -> {
                                OutlinedButton(
                                    onClick = { onCancelAssetDownload(item.assetId) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("guided_dl_cancel_${item.assetId.name.lowercase()}")
                                ) {
                                    Text("Cancel")
                                }
                            }
                            else -> {
                                val isError = phase == AssetDownloadPhase.ERROR
                                FilledTonalButton(
                                    onClick = { onDownloadAsset(item.assetId) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("guided_dl_btn_${item.assetId.name.lowercase()}")
                                ) {
                                    Text(if (isError) "Retry" else "Download")
                                }
                            }
                        }
                    }
                    if (isDownloading) {
                        val prog = dlState.progressFraction
                        if (prog in 0f..1f && dlState.totalBytes > 0L) {
                            LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        dlState.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else if (phase == AssetDownloadPhase.ERROR) {
                        dlState?.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Standalone live Wine / Proton Vanilla / Proton ARM64EC Version Picker modal sheet
 * accessible directly from Wine Binaries & Wine Pro Studio.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WineProtonVersionPickerSheet(
    selectedRuntime: BionicWineRuntimeOption,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    liveVersions: List<WineProtonReleaseOption>,
    isLoadingVersions: Boolean,
    versionsStatus: String?,
    installingReleaseId: String? = null,
    releaseInstallErrors: Map<String, String> = emptyMap(),
    onRefreshVersions: () -> Unit,
    onSelectInstalledSlot: (BionicWineRuntimeOption) -> Unit,
    onDownloadSpecificVersion: (WineProtonReleaseOption) -> Unit,
    onCancelAssetDownload: (VmAssetId) -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTrack by remember { mutableStateOf(RuntimeTrack.PROTON_VANILLA) }
    var selectedProtonSlotFilter by remember { mutableStateOf<BionicWineRuntimeOption?>(null) }
    var expandedSeriesKeys by remember(selectedTrack, selectedProtonSlotFilter) { mutableStateOf(emptySet<String>()) }

    val managedPhases = remember(managedAssets) {
        managedAssets.values.map { it.phase }
    }
    val installedSlotsSnapshot by androidx.compose.runtime.produceState(
        initialValue = emptyMap<BionicWineRuntimeOption, Pair<Boolean, String?>>(),
        key1 = context,
        key2 = managedPhases
    ) {
        value = withContext(kotlinx.coroutines.Dispatchers.IO) {
            BionicWineRuntimeOption.entries.associateWith { slot ->
                val installed = Box64WineRootfsHelper.isRuntimeInstalled(context.filesDir, slot)
                val verLabel = Box64WineRootfsHelper.getInstalledVersionLabel(context, slot)
                installed to verLabel
            }
        }
    }

    LaunchedEffect(Unit) {
        if (liveVersions.isEmpty() && !isLoadingVersions) {
            onRefreshVersions()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.cardContainerColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState())
                .testTag("wine_proton_version_picker_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Wine & Proton Version Picker",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "Choose any live Vanilla Wine, Proton x86_64, or Proton ARM64EC release",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                }
                IconButton(
                    onClick = onRefreshVersions,
                    modifier = Modifier.testTag("version_picker_refresh_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh live releases",
                        tint = tokens.primaryAccent
                    )
                }
            }

            // Track switcher tabs
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RuntimeTrack.entries.forEach { track ->
                    FilterChip(
                        selected = selectedTrack == track,
                        onClick = { selectedTrack = track },
                        label = { Text(track.shortTitle, maxLines = 1) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("version_picker_track_${track.id.lowercase()}")
                    )
                }
            }

            if (selectedTrack == RuntimeTrack.PROTON_VANILLA) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf<Pair<BionicWineRuntimeOption?, String>>(
                        null to "All Proton x64",
                        BionicWineRuntimeOption.PROTON_11_X64 to "Proton 11 only",
                        BionicWineRuntimeOption.PROTON_9_0 to "Proton 10 / 9.0 only"
                    ).forEach { (slotOption, label) ->
                        FilterChip(
                            selected = selectedProtonSlotFilter == slotOption,
                            onClick = { selectedProtonSlotFilter = slotOption },
                            label = { Text(label, maxLines = 1) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("version_picker_proton_filter_${slotOption?.id?.lowercase() ?: "all"}")
                        )
                    }
                }
            }

            Text(
                text = selectedTrack.description,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )

            // Active slot status banner
            val relatedSlots = remember(selectedTrack) {
                when (selectedTrack) {
                    RuntimeTrack.VANILLA_WINE -> listOf(BionicWineRuntimeOption.VANILLA_WINE)
                    RuntimeTrack.PROTON_VANILLA -> listOf(BionicWineRuntimeOption.PROTON_11_X64, BionicWineRuntimeOption.PROTON_9_0)
                    RuntimeTrack.PROTON_ARM64EC -> listOf(BionicWineRuntimeOption.PROTON_11_ARM64EC)
                }
            }
            relatedSlots.forEach { slot ->
                val slotInfo = installedSlotsSnapshot[slot]
                val installed = slotInfo?.first == true
                val verLabel = slotInfo?.second
                val mismatchWarning = if (installed) {
                    com.ruralerides.snapvm.engine.VmAssetDownloadManager.detectSlotVersionMismatch(slot, verLabel)
                } else null
                val hasMismatch = mismatchWarning != null
                val isActive = selectedRuntime == slot
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = when {
                        isActive -> tokens.primaryAccent.copy(alpha = 0.14f)
                        hasMismatch -> Color(0xFFF59E0B).copy(alpha = 0.10f)
                        else -> tokens.elevatedSurfaceColor
                    },
                    border = BorderStroke(
                        1.dp,
                        when {
                            hasMismatch -> Color(0xFFF59E0B)
                            isActive -> tokens.primaryAccent
                            else -> tokens.borderColor
                        }
                    ),
                    onClick = { onSelectInstalledSlot(slot) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("version_picker_slot_${slot.id.lowercase()}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = slot.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = when {
                                    hasMismatch -> "$mismatchWarning"
                                    installed && !verLabel.isNullOrBlank() -> "Installed: $verLabel"
                                    installed -> "Installed on device"
                                    else -> "Empty slot — pick a version below to install"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    hasMismatch -> Color(0xFFF59E0B)
                                    installed -> Color(0xFF10B981)
                                    else -> tokens.textSecondary
                                }
                            )
                        }
                        if (hasMismatch) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "Version mismatch",
                                tint = Color(0xFFF59E0B),
                                modifier = Modifier.size(18.dp)
                            )
                        } else if (isActive) {
                            Text(
                                text = "ACTIVE",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.primaryAccent
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = tokens.borderColor)

            if (isLoadingVersions) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(vertical = 8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = versionsStatus ?: "Loading live builds from GitHub...",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                }
            } else {
                val effectiveSlotFilter = if (selectedTrack == RuntimeTrack.PROTON_VANILLA) selectedProtonSlotFilter else null
                val groupedSeries = remember(liveVersions, selectedTrack, effectiveSlotFilter) {
                    WineProtonCatalogAndGuidedSetup.groupTrackReleases(liveVersions, selectedTrack, effectiveSlotFilter)
                }
                if (groupedSeries.isEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = versionsStatus ?: "No live versions found yet. Tap Refresh to query upstream catalogs.",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                        OutlinedButton(
                            onClick = onRefreshVersions,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("version_picker_retry_fetch_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Retry Live Fetch")
                        }
                    }
                } else {
                    groupedSeries.forEach { series ->
                        val visibleBuilds = if (series.seriesKey in expandedSeriesKeys) {
                            listOf(series.latest) + series.olderBuilds
                        } else {
                            listOf(series.latest)
                        }
                        visibleBuilds.forEach { rel ->
                            val dlState = managedAssets[rel.assetId]
                            val isTrackDownloading = dlState?.phase == AssetDownloadPhase.DOWNLOADING
                            val isSlotBusy = com.ruralerides.snapvm.engine.VmAssetDownloadManager.activeExtractionSlots.contains(rel.targetSlot) ||
                                isTrackDownloading || installingReleaseId != null
                            val isThisInstalling = isTrackDownloading &&
                                (installingReleaseId == null || installingReleaseId == rel.id)
                            val inlineError = releaseInstallErrors[rel.id] ?: (if (dlState?.phase == AssetDownloadPhase.ERROR) dlState.errorMessage else null)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = tokens.elevatedSurfaceColor,
                                border = BorderStroke(
                                    1.dp,
                                    if (rel.isRecommended) Color(0xFF10B981).copy(alpha = 0.45f) else tokens.borderColor
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("version_picker_item_${rel.id}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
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
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = tokens.textPrimary,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (rel.isRecommended) {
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
                                                text = "${WineProtonCatalogAndGuidedSetup.slotBadgeLabel(rel.targetSlot)} • ${rel.sourceRepo} • ${rel.formattedSize}" +
                                                    if (rel.publishedAt.isNotBlank()) " • ${rel.publishedAt}" else "",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.textSecondary
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            FilledTonalButton(
                                                onClick = { onDownloadSpecificVersion(rel) },
                                                enabled = !isThisInstalling && !isSlotBusy,
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("version_picker_download_${rel.id}")
                                            ) {
                                                Text(if (isThisInstalling) "Installing..." else if (isSlotBusy && !isThisInstalling) "Slot busy" else "Install")
                                            }
                                            if (isThisInstalling) {
                                                OutlinedButton(
                                                    onClick = { onCancelAssetDownload(rel.assetId) },
                                                    modifier = Modifier
                                                        .heightIn(min = 48.dp)
                                                        .testTag("version_picker_cancel_${rel.id}")
                                                ) {
                                                    Text("Cancel")
                                                }
                                            }
                                        }
                                    }
                                    if (!inlineError.isNullOrBlank()) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = inlineError,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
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
                                        dlState?.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                                            Text(
                                                text = msg,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (series.olderBuilds.isNotEmpty()) {
                            val isExpanded = series.seriesKey in expandedSeriesKeys
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    expandedSeriesKeys = if (isExpanded) {
                                        expandedSeriesKeys - series.seriesKey
                                    } else {
                                        expandedSeriesKeys + series.seriesKey
                                    }
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("version_picker_toggle_series_${series.latest.id}")
                            ) {
                                Text(
                                    text = if (isExpanded) {
                                        "Hide ${series.olderBuilds.size} older daily build(s)"
                                    } else {
                                        "Show ${series.olderBuilds.size} older daily build(s)"
                                    },
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}
