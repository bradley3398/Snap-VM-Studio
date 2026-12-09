package com.ruralerides.snapvm.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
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
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ruralerides.snapvm.R
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.AssetDownloadPhase
import com.ruralerides.snapvm.engine.Box64WineRootfsHelper
import com.ruralerides.snapvm.engine.DeviceHardwareProfiler
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.ManagedVmAssetState
import com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge
import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType
import com.ruralerides.snapvm.engine.VmSoftwareDownloadState
import com.ruralerides.snapvm.engine.VmSoftwareManager
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import com.ruralerides.snapvm.engine.WineAudioDriverOption
import com.ruralerides.snapvm.engine.WineBackgroundStyleOption
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineDesktopThemeOption
import com.ruralerides.snapvm.engine.WineDeviceAutoDetector
import com.ruralerides.snapvm.engine.WineDriveMapping
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineGameControllerProfile
import com.ruralerides.snapvm.engine.WineGraphicsDriverOption
import com.ruralerides.snapvm.engine.WineStartupSelectionOption
import com.ruralerides.snapvm.engine.WineSyncPrimitiveOption
import com.ruralerides.snapvm.engine.WineTranslatorOption
import com.ruralerides.snapvm.engine.WineWindowManagerMode
import com.ruralerides.snapvm.engine.WinlatorBox64Preset
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.cardShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmSunkenPanel
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import java.io.File
import kotlin.math.roundToInt

private data class WineConfigTab(
    val title: String,
    val icon: ImageVector,
    val tag: String
)

private val WINE_CONFIG_TABS = listOf(
    WineConfigTab("1. General", Icons.Default.DesktopWindows, "wine_tab_general"),
    WineConfigTab("2. Graphics & DX", Icons.Default.DisplaySettings, "wine_tab_graphics"),
    WineConfigTab("3. Translator & CPU", Icons.Default.Memory, "wine_tab_translator"),
    WineConfigTab("4. Audio & Drives", Icons.Default.VolumeUp, "wine_tab_audio_drives"),
    WineConfigTab("5. Env Vars", Icons.Default.Code, "wine_tab_env_vars")
)

/**
 * Dedicated Winlator / Mobox / FEX-Emu Wine Userspace Environment Configurations Menu.
 *
 * Distinct from QEMU VM hardware sheets: exposes Wine prefix, DXVK/VKD3D/WineD3D, Turnip/Vortek
 * ICD, Winlator Box64 Dynarec presets, FEX-Emu TSO/Multiblock, WinComponents DLL overrides,
 * Wine dosdevices drive letters, CPU affinity masks, and custom environment variables.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WineEnvironmentConfigSheet(
    vm: VirtualMachineEntity,
    hostSpecs: HostSystemSpecs,
    wineDownloadState: ManagedVmAssetState?,
    onDownloadAndAutoConfigureWine: (WineEnvironmentType) -> Unit,
    onCancelWineDownload: () -> Unit = {},
    vmSoftwareStates: Map<String, VmSoftwareDownloadState> = emptyMap(),
    onRefreshSoftwareForVm: (Int) -> Unit = {},
    onDownloadWineSoftware: (VirtualMachineEntity, VmSoftwarePackageId) -> Unit = { _, _ -> },
    onDownloadWineStarterPack: (VirtualMachineEntity, WineEnvironmentType) -> Unit = { _, _ -> },
    isCreatingNew: Boolean = false,
    onCreateNewWine: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSave: (WineContainerConfig, VirtualMachineEntity, Boolean) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    var profile by remember(context) {
        mutableStateOf(runCatching { DeviceHardwareProfiler.getOrProbeProfile(context) }.getOrNull())
    }
    var config by remember(vm.id, isCreatingNew) {
        mutableStateOf(
            if (isCreatingNew) {
                WineContainerConfig.presetFor(
                    containerId = 0,
                    name = vm.name.ifBlank { WineEnvironmentType.SOFTWARE.presetTitle },
                    envType = WineEnvironmentType.fromId(vm.wineEnvironmentType.ifBlank { WineEnvironmentType.SOFTWARE.id }),
                    profile = profile
                )
            } else {
                WineContainerConfigStore.loadOrCreate(context, vm)
            }
        )
    }
    var repairStatusMessage by remember(vm.id) { mutableStateOf<String?>(null) }
    var autoTuneStatusMessage by remember(vm.id) { mutableStateOf<String?>(null) }
    var activeTab by remember { mutableIntStateOf(0) }
    val tabRowState = rememberLazyListState()
    val scrollState = rememberScrollState()

    val isWineRuntimeInstalled = remember(wineDownloadState?.phase, context) {
        Box64WineRootfsHelper.findWineRootfs(context) != null
    }
    val hostCoreCount = hostSpecs.cpuCoreCount.coerceIn(4, 16)
    val liveAutoTunePreview = remember(profile, config.environmentType) {
        WineDeviceAutoDetector.detectOptimalProfile(profile, config.environmentType)
    }

    LaunchedEffect(vm.id) {
        onRefreshSoftwareForVm(vm.id)
    }

    // Automatically apply Branded Theme & Owner Signature Wallpaper directly into Wine prefix user.reg
    LaunchedEffect(
        vm.id,
        isCreatingNew,
        config.name,
        config.wineDesktopTheme,
        config.brandedAppIconWallpaperEnabled,
        config.wallpaperOwnerName,
        config.customBackgroundStyle,
        config.wineLocale,
        config.mouseWarpOverride,
        config.gameControllerProfile,
        config.clipboardSyncEnabled,
        config.virtualPdfPrinterEnabled,
        config.clearTypeSubpixelEnabled
    ) {
        if (!isCreatingNew && vm.id > 0) {
            runCatching {
                val prefixDir = File(context.filesDir, "wine_prefix_vm_${vm.id}")
                WineContainerConfigStore.applyConfigToPrefix(context.filesDir, prefixDir, config, context)
            }
        }
    }

    LaunchedEffect(activeTab) {
        tabRowState.animateScrollToItem(activeTab.coerceIn(0, WINE_CONFIG_TABS.lastIndex))
        scrollState.scrollTo(0)
    }

    fun commitWineAction(launchNow: Boolean) {
        val updatedEntity = WineContainerConfigStore.applyConfigToEntity(vm, config)
        if (!isCreatingNew) {
            val prefixDir = File(context.filesDir, "wine_prefix_vm_${vm.id}")
            WineContainerConfigStore.applyConfigToPrefix(context.filesDir, prefixDir, config, context)
            MicrodroidEl2RootfsBridge.provisionSnapVmWineThemeAndSoftware(
                filesDir = context.filesDir,
                vm = updatedEntity,
                rootfsOrPrefixBaseDir = prefixDir,
                context = context,
                wineConfig = config
            )
        }
        onSave(config, updatedEntity, launchNow)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            dismissOnBackPress = true
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.65f))
                .systemBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 8.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            val maxSheetHeight = (maxHeight - 28.dp).coerceAtMost(maxHeight * 0.88f).coerceAtLeast(360.dp)
            Surface(
                shape = tokens.cardShape(),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp)
                    .height(maxSheetHeight)
                    .testTag("wine_env_config_sheet")
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = if (isCreatingNew) "Create Wine Environment" else "Wine Environment Config",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "Userspace Windows Container • Winlator / Mobox / FEX Stack",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isCreatingNew) {
                            Button(
                                onClick = { commitWineAction(launchNow = false) },
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("wine_config_header_create_button")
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
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        } else if (onCreateNewWine != null) {
                            FilledTonalButton(
                                onClick = onCreateNewWine,
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("wine_config_header_new_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Create New",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("wine_config_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close Wine Configuration",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    // 5-Tab Horizontal Strip
                    LazyRow(
                        state = tabRowState,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        itemsIndexed(WINE_CONFIG_TABS) { index, tab ->
                            val selected = activeTab == index
                            FilterChip(
                                selected = selected,
                                onClick = { activeTab = index },
                                leadingIcon = {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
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
                                    .heightIn(min = 40.dp)
                                    .testTag(tab.tag)
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Active Tab Body
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(scrollState)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        when (activeTab) {
                            0 -> WineGeneralTab(
                                vm = vm,
                                config = config,
                                isWineRuntimeInstalled = isWineRuntimeInstalled,
                                wineDownloadState = wineDownloadState,
                                vmSoftwareStates = vmSoftwareStates,
                                repairStatusMessage = repairStatusMessage,
                                autoTuneStatusMessage = autoTuneStatusMessage,
                                autoTunePreview = liveAutoTunePreview,
                                hostGpuLabel = profile?.gpuFamily?.displayName ?: "Host Vulkan GPU",
                                onApplyPreset = { envType ->
                                    val preset = WineContainerConfig.presetFor(
                                        containerId = config.containerId,
                                        name = if (isCreatingNew) envType.presetTitle else config.name,
                                        envType = envType,
                                        profile = profile
                                    )
                                    config = preset.copy(
                                        launchExecutablePath = config.launchExecutablePath,
                                        drives = config.drives
                                    )
                                    autoTuneStatusMessage = WineDeviceAutoDetector.detectOptimalProfile(profile, envType).rationale
                                },
                                onAutoDetectDevice = {
                                    val freshProfile = runCatching {
                                        DeviceHardwareProfiler.getOrProbeProfile(context, forceRescan = true)
                                    }.getOrNull()
                                    profile = freshProfile
                                    val (tuned, report) = WineDeviceAutoDetector.applyAutoDetectedProfile(config, freshProfile)
                                    config = tuned
                                    autoTuneStatusMessage = report.rationale
                                },
                                onDownloadAndAutoConfigureWine = onDownloadAndAutoConfigureWine,
                                onCancelWineDownload = onCancelWineDownload,
                                onDownloadWineSoftware = { pkg -> onDownloadWineSoftware(vm, pkg) },
                                onDownloadWineStarterPack = { onDownloadWineStarterPack(vm, config.environmentType) },
                                onRepairPrefix = {
                                    val prefixDir = File(context.filesDir, "wine_prefix_vm_${vm.id}")
                                    val report = WineContainerConfigStore.repairAndOptimizeWinePrefix(
                                        filesDir = context.filesDir,
                                        vm = vm,
                                        prefixDir = prefixDir,
                                        config = config,
                                        context = context
                                    )
                                    repairStatusMessage = report.summary
                                },
                                onChange = { config = it }
                            )

                            1 -> WineGraphicsDxTab(
                                config = config,
                                onChange = { config = it }
                            )

                            2 -> WineTranslatorCpuTab(
                                config = config,
                                hostCoreCount = hostCoreCount,
                                onChange = { config = it }
                            )

                            3 -> WineAudioDllDrivesTab(
                                config = config,
                                onChange = { config = it }
                            )

                            4 -> WineEnvVarsPreviewTab(
                                config = config,
                                onChange = { config = it }
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Bottom Action Bar: Always pinned & visible above system navigation bar
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { commitWineAction(launchNow = false) },
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("wine_config_save_button")
                            ) {
                                Icon(
                                    imageVector = if (isCreatingNew) Icons.Default.Add else Icons.Default.Save,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isCreatingNew) "Create Env" else "Save Config",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Button(
                                onClick = { commitWineAction(launchNow = true) },
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("wine_config_save_launch_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isCreatingNew) "Create & Launch" else "Save & Launch",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WineGeneralTab(
    vm: VirtualMachineEntity,
    config: WineContainerConfig,
    isWineRuntimeInstalled: Boolean,
    wineDownloadState: ManagedVmAssetState?,
    vmSoftwareStates: Map<String, VmSoftwareDownloadState>,
    repairStatusMessage: String?,
    autoTuneStatusMessage: String?,
    autoTunePreview: com.ruralerides.snapvm.engine.WineDeviceAutoTuneReport,
    hostGpuLabel: String,
    onApplyPreset: (WineEnvironmentType) -> Unit,
    onAutoDetectDevice: () -> Unit,
    onDownloadAndAutoConfigureWine: (WineEnvironmentType) -> Unit,
    onCancelWineDownload: () -> Unit,
    onDownloadWineSoftware: (VmSoftwarePackageId) -> Unit,
    onDownloadWineStarterPack: () -> Unit,
    onRepairPrefix: () -> Unit,
    onChange: (WineContainerConfig) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val isDownloading = wineDownloadState?.phase == AssetDownloadPhase.DOWNLOADING ||
        wineDownloadState?.phase == AssetDownloadPhase.VERIFYING_SHA256
    val hasDownloadError = wineDownloadState?.phase == AssetDownloadPhase.ERROR &&
        !wineDownloadState.errorMessage.isNullOrBlank()

    // 1. Wine 9.0 Runtime Pack Status & 1-Tap Auto-Configure Banner (with live Error / Retry / Cancel)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = when {
            hasDownloadError -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
            isWineRuntimeInstalled -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
            else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        },
        border = BorderStroke(
            1.dp,
            when {
                hasDownloadError -> MaterialTheme.colorScheme.error
                isWineRuntimeInstalled -> MaterialTheme.colorScheme.secondary
                else -> MaterialTheme.colorScheme.primary
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wine_config_runtime_banner")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = when {
                        hasDownloadError -> Icons.Default.ErrorOutline
                        isWineRuntimeInstalled -> Icons.Default.CheckCircle
                        else -> Icons.Default.CloudDownload
                    },
                    contentDescription = null,
                    tint = when {
                        hasDownloadError -> MaterialTheme.colorScheme.error
                        isWineRuntimeInstalled -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            hasDownloadError -> "Wine 9.0 Download Interrupted — Tap Retry"
                            isWineRuntimeInstalled -> "Kron4ek Wine 9.0 Runtime Ready"
                            else -> "Wine 9.0 Runtime Pack Required (~52 MB)"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isWineRuntimeInstalled) {
                            "ELF Wine rootfs verified. Tuned for $hostGpuLabel with auto-set user.reg & dxvk.conf."
                        } else {
                            "Downloads official Kron4ek Wine 9.0 amd64 (.tar.xz) with live GitHub Releases mirror failover & auto-extracts wine_rootfs."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (hasDownloadError) {
                Text(
                    text = wineDownloadState?.errorMessage.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("wine_download_error_text")
                )
            }
            if (isDownloading && wineDownloadState != null) {
                val pct = (wineDownloadState.progressFraction * 100f).toInt()
                val mb = wineDownloadState.downloadedBytes / (1024f * 1024f)
                val totalMb = wineDownloadState.totalBytes / (1024f * 1024f)
                val sizeInfo = if (totalMb > 0.5f) {
                    "${String.format("%.1f", mb)} / ${String.format("%.1f", totalMb)} MB"
                } else {
                    "${String.format("%.1f", mb)} MB"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (wineDownloadState.phase == AssetDownloadPhase.VERIFYING_SHA256) {
                            "Extracting & configuring Wine 9.0 rootfs..."
                        } else {
                            "Downloading Wine 9.0... $pct% ($sizeInfo)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = onCancelWineDownload,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .testTag("wine_config_cancel_download_button")
                    ) {
                        Text("Cancel", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (wineDownloadState.totalBytes > 0L && wineDownloadState.phase == AssetDownloadPhase.DOWNLOADING) {
                    LinearProgressIndicator(
                        progress = { wineDownloadState.progressFraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            } else {
                FilledTonalButton(
                    onClick = { onDownloadAndAutoConfigureWine(config.environmentType) },
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("wine_config_download_runtime_button")
                ) {
                    Icon(
                        imageVector = when {
                            hasDownloadError -> Icons.Default.Refresh
                            isWineRuntimeInstalled -> Icons.Default.AutoFixHigh
                            else -> Icons.Default.CloudDownload
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            hasDownloadError -> "Retry Wine 9.0 Download & Auto-Configure"
                            isWineRuntimeInstalled -> "Re-Run Auto-Configure for Wine 9.0"
                            else -> "Download Wine 9.0 & Auto-Configure Env"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    // 1b. Live Device Hardware Auto-Detector Card (Peak Performance & Stability)
    WineSectionCard(title = "Device Auto-Detect (Performance & Stability)") {
        Text(
            text = autoTunePreview.detectedHeadline,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = autoTuneStatusMessage ?: autoTunePreview.rationale,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("wine_auto_detect_summary_text")
        )
        FilledTonalButton(
            onClick = onAutoDetectDevice,
            colors = snapVmTonalButtonColors(tokens),
            shape = tokens.buttonShape(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("wine_auto_detect_device_button")
        ) {
            Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Auto-Detect Device & Apply Best Drivers", fontWeight = FontWeight.Bold)
        }
    }

    // 2. Container Identity & 6 Specialized Wine Environment Presets
    WineSectionCard(title = "Container Identity & 6 Wine Environments") {
        OutlinedTextField(
            value = config.name,
            onValueChange = { onChange(config.copy(name = it)) },
            label = { Text("Environment Name") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wine_config_name_input")
        )
        Text(
            text = "Choose Specialized Wine Environment (Auto-Tunes Drivers, Software & Stability)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        val envChips = listOf(
            Triple(WineEnvironmentType.SOFTWARE, "Productivity Pro", Icons.Default.Work),
            Triple(WineEnvironmentType.GAMING, "3D Gaming + Steam", Icons.Default.SportsEsports),
            Triple(WineEnvironmentType.CREATIVE_STUDIO, "Creative Studio", Icons.Default.Palette),
            Triple(WineEnvironmentType.DEVELOPER_WORKSTATION, "Developer IDE", Icons.Default.Code),
            Triple(WineEnvironmentType.RETRO_CLASSIC, "Retro Win9x/XP", Icons.Default.Speed),
            Triple(WineEnvironmentType.ULTRA_LITE_STABLE, "Ultra-Lite Safe", Icons.Default.Security)
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            envChips.forEach { (envType, chipLabel, chipIcon) ->
                val selected = config.environmentType == envType
                FilterChip(
                    selected = selected,
                    onClick = { onApplyPreset(envType) },
                    leadingIcon = { Icon(chipIcon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(chipLabel, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 42.dp)
                        .testTag("wine_preset_${envType.id.lowercase()}")
                )
            }
        }
        Text(
            text = config.environmentType.cardSubtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    // 3. Virtual Desktop, Ultrawide Resolutions & Quick Windows Tools
    WineSectionCard(title = "Display, Ultrawide Resolutions & Quick Tools") {
        Text(
            text = "Standard Screen Sizes (4:3 & 16:9)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.SCREEN_SIZE_OPTIONS.forEach { res ->
                val selected = config.screenSize == res
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(screenSize = res)) },
                    label = { Text(res, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_res_${res}")
                )
            }
        }

        Text(
            text = "Ultrawide Screen Resolutions (18:9 / 20:9 / 21:9 / 32:9)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.ULTRAWIDE_SCREEN_SIZE_OPTIONS.forEach { (res, label) ->
                val selected = config.screenSize == res
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(screenSize = res)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_uw_res_${res}")
                )
            }
        }

        Text(
            text = "Custom Resolution (WxH) & Locale",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        var customResInput by remember(config.screenSize) { mutableStateOf(config.screenSize) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = customResInput,
                onValueChange = { customResInput = it },
                label = { Text("Custom Resolution (e.g. 1600x900)") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("wine_custom_resolution_input")
            )
            FilledTonalButton(
                onClick = {
                    val cleaned = customResInput.trim().lowercase()
                    if (cleaned.matches(Regex("^\\d{3,4}x\\d{3,4}$"))) {
                        onChange(config.copy(screenSize = cleaned))
                    }
                },
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_apply_custom_resolution_button")
            ) {
                Text("Apply", fontWeight = FontWeight.Bold)
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.LOCALE_OPTIONS.forEach { (locCode, locLabel) ->
                val selected = config.wineLocale == locCode
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(wineLocale = locCode)) },
                    label = { Text(locLabel, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_locale_${locCode.lowercase()}")
                )
            }
        }

        Text(
            text = "Reported Windows Version (HKCU\\Software\\Wine)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.WINDOWS_VERSION_OPTIONS.forEach { (id, label) ->
                val selected = config.windowsVersion == id
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(windowsVersion = id)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_winver_$id")
                )
            }
        }

        Text(
            text = "DPI Scaling (LogPixels)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.DPI_OPTIONS.forEach { (dpi, label) ->
                val selected = config.dpiScale == dpi
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(dpiScale = dpi)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_dpi_$dpi")
                )
            }
        }

        WineSwitchRow(
            title = "Show DXVK / Gallium FPS Overlay HUD",
            subtitle = "Enables live frame rate, GPU load & API version telemetry on screen",
            checked = config.showFpsOverlay,
            testTag = "wine_toggle_fps_hud",
            onCheckedChange = { onChange(config.copy(showFpsOverlay = it)) }
        )

        Text(
            text = "Quick Windows Tools Target",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        val quickTools = buildList {
            add("Explorer Desktop" to "")
            add("winecfg" to "winecfg.exe")
            add("Task Manager" to "taskmgr.exe")
            add("CMD Prompt" to "cmd.exe")
            add("RegEdit" to "regedit.exe")
            add("Notepad" to "notepad.exe")
            if (config.environmentType == WineEnvironmentType.GAMING || config.steamGamingFixesEnabled) {
                add("Steam (CEF Fixed)" to "C:\\users\\root\\Desktop\\Launch_Steam_Fixed.bat")
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            quickTools.forEach { (label, exeTarget) ->
                val selected = config.launchExecutablePath.equals(exeTarget, ignoreCase = true)
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(launchExecutablePath = exeTarget)) },
                    leadingIcon = { Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_quick_tool_${label.lowercase().replace(Regex("[^a-z0-9]"), "_")}")
                )
            }
        }

        OutlinedTextField(
            value = config.launchExecutablePath,
            onValueChange = { onChange(config.copy(launchExecutablePath = it)) },
            label = { Text("Default Launch .EXE / .MSI (Optional)") },
            placeholder = { Text("Leave blank to boot Wine Explorer Desktop") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wine_config_exe_path_input")
        )
    }

    // 4. Custom Background with Owner Signature & Wine Themes (Auto-Set)
    WineSectionCard(title = "Custom Desktop Background & Signature (Auto-Set)") {
        WineCustomBackgroundPreviewCard(
            config = config,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = config.wallpaperOwnerName,
            onValueChange = { onChange(config.copy(wallpaperOwnerName = it)) },
            label = { Text("Name Rendered on Desktop Background") },
            placeholder = { Text("Lord Bradley Callison") },
            singleLine = true,
            trailingIcon = {
                if (config.wallpaperOwnerName != "Lord Bradley Callison") {
                    IconButton(onClick = { onChange(config.copy(wallpaperOwnerName = "Lord Bradley Callison")) }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reset name to Lord Bradley Callison")
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wine_wallpaper_owner_input")
        )

        Text(
            text = "Background Artwork Style",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        WineBackgroundStyleOption.entries.forEach { bgStyle ->
            val selected = config.customBackgroundStyle == bgStyle.id
            WineSelectableOptionRow(
                title = bgStyle.label,
                subtitle = bgStyle.subtitle,
                selected = selected,
                testTag = "wine_bg_style_${bgStyle.id.lowercase()}",
                onClick = { onChange(config.copy(customBackgroundStyle = bgStyle.id)) }
            )
        }

        WineSwitchRow(
            title = "Auto-Set Custom Signature Desktop Wallpaper",
            subtitle = "Generates 1280×720 '${config.wallpaperOwnerName.ifBlank { "Lord Bradley Callison" }}' BMP & updates user.reg + Winlator desktop on boot",
            checked = config.brandedAppIconWallpaperEnabled,
            testTag = "wine_toggle_branded_wallpaper",
            onCheckedChange = { onChange(config.copy(brandedAppIconWallpaperEnabled = it)) }
        )

        Text(
            text = "Auto-Applied Wine Desktop Theme (Control Panel\\Colors + Dark Mode)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        WineDesktopThemeOption.entries.forEach { themeOpt ->
            val selected = config.wineDesktopTheme == themeOpt.id
            WineSelectableOptionRow(
                title = themeOpt.label,
                subtitle = themeOpt.subtitle,
                selected = selected,
                testTag = "wine_theme_${themeOpt.id.lowercase()}",
                onClick = { onChange(config.copy(wineDesktopTheme = themeOpt.id)) }
            )
        }
    }

    // 4b. Game Mode: 6 Different Game Controllers, Deadzone, Rumble & FPS Limiter
    WineSectionCard(title = "Game Mode: 6 Game Controllers & Frame Pacing") {
        Text(
            text = "Select Active Controller Hardware Profile (WineBus SDL2 / HIDRAW / XInput / DirectInput)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        WineGameControllerProfile.entries.forEach { ctrl ->
            val selected = config.gameControllerProfile == ctrl
            WineSelectableOptionRow(
                title = "${ctrl.label}  [${ctrl.driverType}]",
                subtitle = ctrl.subtitle,
                selected = selected,
                testTag = "wine_controller_${ctrl.id.lowercase()}",
                onClick = { onChange(config.copy(gameControllerProfile = ctrl)) }
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Analog Stick Deadzone: ${config.controllerDeadzonePercent}%",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            Slider(
                value = config.controllerDeadzonePercent.toFloat(),
                onValueChange = { onChange(config.copy(controllerDeadzonePercent = it.roundToInt().coerceIn(0, 25))) },
                valueRange = 0f..25f,
                steps = 24,
                modifier = Modifier.testTag("wine_controller_deadzone_slider")
            )
        }

        WineSwitchRow(
            title = "Controller Rumble & Haptic Force Feedback",
            subtitle = "Enables SDL2 / DirectInput vibration & DualSense / HOTAS haptics",
            checked = config.controllerRumbleEnabled,
            testTag = "wine_toggle_controller_rumble",
            onCheckedChange = { onChange(config.copy(controllerRumbleEnabled = it)) }
        )
        WineSwitchRow(
            title = "Auto-Show On-Screen Touch Gamepad Overlay",
            subtitle = "Displays virtual D-Pad, dual thumbsticks & shoulder triggers when launching Game Mode",
            checked = config.autoShowTouchGamepadOverlay,
            testTag = "wine_toggle_touch_gamepad",
            onCheckedChange = { onChange(config.copy(autoShowTouchGamepadOverlay = it)) }
        )

        Text(
            text = "DXVK / Vulkan FPS Limiter (Prevents Thermal Throttling)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.FPS_LIMIT_OPTIONS.forEach { fps ->
                val selected = config.fpsLimit == fps
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(fpsLimit = fps)) },
                    label = { Text(if (fps == 0) "Unlimited" else "$fps FPS", style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_fps_limit_$fps")
                )
            }
        }

        Text(
            text = "DirectInput MouseWarpOverride (3D FPS Cursor Capture)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.MOUSE_WARP_OPTIONS.forEach { (warpId, warpLabel) ->
                val selected = config.mouseWarpOverride.equals(warpId, ignoreCase = true)
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(mouseWarpOverride = warpId)) },
                    label = { Text(warpLabel, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_mouse_warp_${warpId.lowercase()}")
                )
            }
        }
    }

    // 4c. Productivity Pro Workstation Features
    WineSectionCard(title = "Productivity Pro Workstation Features") {
        WineSwitchRow(
            title = "Bidirectional Shared Clipboard Sync",
            subtitle = "Seamless copy & paste between Android apps and Windows Wine programs (X11 UseClipboard=Y)",
            checked = config.clipboardSyncEnabled,
            testTag = "wine_toggle_clipboard_sync",
            onCheckedChange = { onChange(config.copy(clipboardSyncEnabled = it)) }
        )
        WineSwitchRow(
            title = "Virtual PDF Printer Spooler",
            subtitle = "Routes Windows Print dialogs directly to C:\\users\\root\\Documents\\Printed_PDFs",
            checked = config.virtualPdfPrinterEnabled,
            testTag = "wine_toggle_pdf_printer",
            onCheckedChange = { onChange(config.copy(virtualPdfPrinterEnabled = it)) }
        )
        WineSwitchRow(
            title = "Auto-Mount Android Downloads (D:) & Documents (E:)",
            subtitle = "Maps Android shared folders automatically into Wine dosdevices for instant file access",
            checked = config.autoMountAndroidStorage,
            testTag = "wine_toggle_auto_mount_storage",
            onCheckedChange = { onChange(config.copy(autoMountAndroidStorage = it)) }
        )
        WineSwitchRow(
            title = "ClearType Subpixel Font Smoothing & Office Fonts",
            subtitle = "Enables RGB subpixel antialiasing + Arial/Calibri/Segoe UI/Times font substitutes",
            checked = config.clearTypeSubpixelEnabled,
            testTag = "wine_toggle_cleartype",
            onCheckedChange = { onChange(config.copy(clearTypeSubpixelEnabled = it)) }
        )
        Text(
            text = "Window Manager Mode",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        WineWindowManagerMode.entries.forEach { mode ->
            val selected = config.windowManagerMode == mode
            WineSelectableOptionRow(
                title = mode.label,
                subtitle = mode.subtitle,
                selected = selected,
                testTag = "wine_wm_mode_${mode.id.lowercase()}",
                onClick = { onChange(config.copy(windowManagerMode = mode)) }
            )
        }
    }

    // 5. All-Apps Productivity, Steam Gaming & Prefix Stability Fixes
    WineSectionCard(title = "Compatibility & Stability Fix Suites") {
        WineSwitchRow(
            title = "Productivity All-Apps Fix Suite",
            subtitle = "TLS 1.2/1.3 Schannel, Win10 19045 spoof, VC++ 2015–2022/UCRT/Mono overrides & crash dialog suppression",
            checked = config.productivityCompatFixesEnabled,
            testTag = "wine_toggle_productivity_fixes",
            onCheckedChange = { onChange(config.copy(productivityCompatFixesEnabled = it)) }
        )
        WineSwitchRow(
            title = "Steam & 3D PC Gaming Fix Suite",
            subtitle = "Valve Steam CEF no-sandbox registry & Launch_Steam_Fixed.bat, BOX64_MMAP32/AVX, WINE_SIMULATE_WRITECOPY, DirectInput MouseWarp & X11 GrabFullscreen",
            checked = config.steamGamingFixesEnabled,
            testTag = "wine_toggle_steam_gaming_fixes",
            onCheckedChange = { onChange(config.copy(steamGamingFixesEnabled = it)) }
        )
        OutlinedButton(
            onClick = onRepairPrefix,
            shape = tokens.buttonShape(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("wine_repair_prefix_button")
        ) {
            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Repair & Optimize Wine Prefix", fontWeight = FontWeight.SemiBold)
        }
        if (!repairStatusMessage.isNullOrBlank()) {
            Text(
                text = repairStatusMessage,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.testTag("wine_repair_status_text")
            )
        }
    }

    // 6. On-Demand Software & Game Launchers Catalog (Zero .EXE bundled in APK — live upstream fetch to Downloads)
    val starterPack = remember(config.environmentType) {
        VmSoftwareManager.starterPackForEnvironment(config.environmentType)
    }
    val packTitle = when (config.environmentType) {
        WineEnvironmentType.GAMING -> "On-Demand Steam, Launchers & Gaming Pack (${starterPack.size} Apps)"
        WineEnvironmentType.CREATIVE_STUDIO -> "On-Demand Creative & Media Studio Pack (${starterPack.size} Apps)"
        WineEnvironmentType.DEVELOPER_WORKSTATION -> "On-Demand Developer & IDE Pack (${starterPack.size} Apps)"
        WineEnvironmentType.RETRO_CLASSIC -> "On-Demand Retro & Classic Gaming Pack (${starterPack.size} Apps)"
        WineEnvironmentType.ULTRA_LITE_STABLE -> "On-Demand Core Safe-Mode Pack (${starterPack.size} Apps)"
        WineEnvironmentType.SOFTWARE -> "On-Demand Productivity Pro Software Pack (${starterPack.size} Apps)"
    }
    WineSectionCard(title = packTitle) {
        Text(
            text = "Fetches official upstream installers (Steam, Heroic, Playnite, Discord, ONLYOFFICE, LibreOffice, VS Code, GIMP, Blender & runtimes) on demand straight into C:\\users\\root\\Downloads — zero bundled .exe binaries in the APK.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        FilledTonalButton(
            onClick = onDownloadWineStarterPack,
            colors = snapVmTonalButtonColors(tokens),
            shape = tokens.buttonShape(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("wine_download_starter_pack_button")
        ) {
            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Download All ${starterPack.size} Recommended Apps to Downloads",
                fontWeight = FontWeight.Bold
            )
        }

        starterPack.forEach { pkg ->
            val st = vmSoftwareStates["${vm.id}_${pkg.name}"]
            val isDownloadingPkg = st?.isDownloading == true
            val isReadyPkg = st?.isDownloaded == true && !isDownloadingPkg
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(
                    1.dp,
                    if (isReadyPkg) MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f)
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wine_pkg_row_${pkg.name.lowercase()}")
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pkg.title,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = st?.statusMessage?.takeIf { it.isNotBlank() }
                                    ?: "${pkg.fileName} • ${pkg.approxSizeLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isReadyPkg) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isReadyPkg) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "${pkg.title} ready in Downloads",
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(22.dp)
                            )
                        } else {
                            FilledTonalButton(
                                onClick = { onDownloadWineSoftware(pkg) },
                                enabled = !isDownloadingPkg,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("wine_install_pkg_${pkg.name.lowercase()}")
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isDownloadingPkg) "${st.progressPercent}%" else "Install",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    if (isDownloadingPkg) {
                        LinearProgressIndicator(
                            progress = { (st.progressPercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WineGraphicsDxTab(
    config: WineContainerConfig,
    onChange: (WineContainerConfig) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current

    // 1. Graphics Driver ICD
    WineSectionCard(title = "Graphics Driver (Host Vulkan / OpenGL ICD)") {
        WineGraphicsDriverOption.entries.forEach { driver ->
            val selected = config.graphicsDriver == driver
            WineSelectableOptionRow(
                title = driver.label,
                subtitle = driver.subtitle,
                selected = selected,
                testTag = "wine_gfx_${driver.id.lowercase()}",
                onClick = { onChange(config.copy(graphicsDriver = driver)) }
            )
        }
    }

    // 2. DirectX Wrapper (Winlator DXWrapper)
    WineSectionCard(title = "DX Wrapper (DirectX Translation Layer)") {
        WineDxWrapperOption.entries.forEach { wrapper ->
            val selected = config.dxWrapper == wrapper
            WineSelectableOptionRow(
                title = wrapper.label,
                subtitle = "${wrapper.subtitle}\nDLLs: ${wrapper.dllOverrides}",
                selected = selected,
                testTag = "wine_dxwrapper_${wrapper.id.lowercase()}",
                onClick = { onChange(config.copy(dxWrapper = wrapper)) }
            )
        }
    }

    // 3. Winlator gpu_cards.json GPU Spoofing & VRAM
    WineSectionCard(title = "Direct3D GPU Spoof & Video Memory (Winlator gpu_cards.json)") {
        Text(
            text = "Reported Desktop GPU (VideoDescription / PCI ID)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.GPU_SPOOF_CARDS.forEach { card ->
                val selected = config.gpuSpoofCardId == card.id
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(gpuSpoofCardId = card.id)) },
                    label = {
                        Text(
                            text = card.name.removePrefix("NVIDIA GeForce ").removePrefix("AMD Radeon "),
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_gpu_spoof_${card.id.lowercase()}")
                )
            }
        }
        val activeCard = config.gpuSpoofCard()
        Text(
            text = "Active PCI Spoof: ${activeCard.name} (Vendor 0x${activeCard.vendorIdHex} • Device 0x${activeCard.deviceIdHex})",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.primary
        )

        Text(
            text = "Video Memory Size (VideoMemorySize / dxgi.maxDeviceMemory)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.VRAM_SIZE_OPTIONS.forEach { vram ->
                val selected = config.videoMemorySizeMb == vram
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(videoMemorySizeMb = vram)) },
                    label = { Text("${vram} MB", style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_vram_$vram")
                )
            }
        }

        Text(
            text = "Offscreen Rendering Mode",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("fbo" to "FBO (Recommended)", "backbuffer" to "Backbuffer (Legacy)").forEach { (id, label) ->
                val selected = config.offscreenRenderingMode == id
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(offscreenRenderingMode = id)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_offscreen_$id")
                )
            }
        }

        WineSwitchRow(
            title = "CSMT (Command Stream Multithreading)",
            subtitle = "Offloads Direct3D command submission to a dedicated worker thread",
            checked = config.csmtEnabled,
            testTag = "wine_toggle_csmt",
            onCheckedChange = { onChange(config.copy(csmtEnabled = it)) }
        )
        WineSwitchRow(
            title = "Strict Shader Math (d3d9.strictPow)",
            subtitle = "Fixes black textures / lighting glitches in some older DirectX 9 titles",
            checked = config.strictShaderMath,
            testTag = "wine_toggle_strict_shader",
            onCheckedChange = { onChange(config.copy(strictShaderMath = it)) }
        )
        WineSwitchRow(
            title = "Turnip Adreno 8xx Sysmem (TU_DEBUG=sysmem)",
            subtitle = "Prevents GMEM tiling artifacts on Snapdragon 8 Elite / Adreno 8xx GPUs",
            checked = config.tuDebugSysmem,
            testTag = "wine_toggle_tu_sysmem",
            onCheckedChange = { onChange(config.copy(tuDebugSysmem = it)) }
        )
        WineSwitchRow(
            title = "Persistent Mesa / DXVK Shader Cache",
            subtitle = "Caches compiled shaders on UFS storage to eliminate repeat stutter",
            checked = config.mesaShaderCacheEnabled,
            testTag = "wine_toggle_shader_cache",
            onCheckedChange = { onChange(config.copy(mesaShaderCacheEnabled = it)) }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WineTranslatorCpuTab(
    config: WineContainerConfig,
    hostCoreCount: Int,
    onChange: (WineContainerConfig) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current

    // 1. x86_64 -> ARM64 Translator Selection
    WineSectionCard(title = "x86_64 → ARM64 Translator Engine") {
        WineTranslatorOption.entries.forEach { translator ->
            val selected = config.translatorEngine == translator
            WineSelectableOptionRow(
                title = translator.label,
                subtitle = translator.subtitle,
                selected = selected,
                testTag = "wine_translator_${translator.id.lowercase()}",
                onClick = { onChange(config.copy(translatorEngine = translator)) }
            )
        }
    }

    // 2. Winlator Box64 Dynarec Presets
    WineSectionCard(title = "Box64 Dynarec Preset (Winlator Box64PresetManager)") {
        WinlatorBox64Preset.entries.forEach { preset ->
            val selected = config.box64Preset == preset
            WineSelectableOptionRow(
                title = preset.label,
                subtitle = preset.subtitle,
                selected = selected,
                testTag = "wine_box64_preset_${preset.id.lowercase()}",
                onClick = { onChange(config.copy(box64Preset = preset)) }
            )
        }
        // Compact preview of the active Box64 flags
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmSunkenPanel(tokens)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "Active Box64 Flags (${config.box64Preset.label}):",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = config.box64Preset.envVars.entries.joinToString("  •  ") {
                    "${it.key.removePrefix("BOX64_DYNAREC_")}=${it.value}"
                },
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    // 3. FEX-Emu / FEXCore Tuning
    WineSectionCard(title = "FEX-Emu / FEXCore JIT Tuning") {
        Text(
            text = "TSO Memory Ordering Mode",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                "ENABLED_SAFE" to "Safe TSO (Apps)",
                "AUTO_UNALIGNED" to "Half-Barrier Fast",
                "DISABLED_MAX_FPS" to "TSO Off (Max FPS)"
            ).forEach { (id, label) ->
                val selected = config.fexTsoMode == id
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(fexTsoMode = id)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_fex_tso_${id.lowercase()}")
                )
            }
        }

        WineSwitchRow(
            title = "FEX Multiblock JIT (FEX_MULTIBLOCK)",
            subtitle = "Compiles multi-block code graphs for higher x86_64 throughput",
            checked = config.fexMultiblock,
            testTag = "wine_toggle_fex_multiblock",
            onCheckedChange = { onChange(config.copy(fexMultiblock = it)) }
        )
        WineSwitchRow(
            title = "X87 Reduced Precision (64-bit Fast Float)",
            subtitle = "Replaces legacy 80-bit x87 emulation with native ARM64 64-bit FP",
            checked = config.fexX87ReducedPrecision,
            testTag = "wine_toggle_fex_x87",
            onCheckedChange = { onChange(config.copy(fexX87ReducedPrecision = it)) }
        )

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Max Instructions per JIT Block (FEX_MAXINST)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${config.fexMaxInst}",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = config.fexMaxInst.toFloat().coerceIn(500f, 10000f),
                onValueChange = { raw ->
                    val stepped = ((raw / 500f).roundToInt() * 500).coerceIn(500, 10000)
                    onChange(config.copy(fexMaxInst = stepped))
                },
                valueRange = 500f..10000f,
                modifier = Modifier.testTag("wine_fex_maxinst_slider")
            )
        }
    }

    // 4. Synchronization & CPU Core Affinity (Winlator Processor Affinity)
    WineSectionCard(title = "Sync Primitive & Host CPU Core Affinity") {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineSyncPrimitiveOption.entries.forEach { sync ->
                val selected = config.syncPrimitive == sync
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(syncPrimitive = sync)) },
                    label = { Text(sync.label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_sync_${sync.id.lowercase()}")
                )
            }
        }

        Text(
            text = "64-bit Processor Affinity (Active Host Cores: $hostCoreCount)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (core in 0 until hostCoreCount) {
                val bit = 1 shl core
                val enabled = (config.cpuAffinityMask and bit) != 0
                FilterChip(
                    selected = enabled,
                    onClick = {
                        val nextMask = if (enabled) config.cpuAffinityMask and bit.inv() else config.cpuAffinityMask or bit
                        if (nextMask != 0) onChange(config.copy(cpuAffinityMask = nextMask))
                    },
                    label = { Text("CPU $core", style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, enabled),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_cpu_affinity_$core")
                )
            }
        }

        Text(
            text = "32-bit WoW64 Processor Affinity (Pin big/prime cores for 32-bit .exe)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (core in 0 until hostCoreCount) {
                val bit = 1 shl core
                val enabled = (config.wow64CpuAffinityMask and bit) != 0
                FilterChip(
                    selected = enabled,
                    onClick = {
                        val nextMask = if (enabled) config.wow64CpuAffinityMask and bit.inv() else config.wow64CpuAffinityMask or bit
                        if (nextMask != 0) onChange(config.copy(wow64CpuAffinityMask = nextMask))
                    },
                    label = { Text("CPU $core", style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, enabled),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_wow64_affinity_$core")
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WineAudioDllDrivesTab(
    config: WineContainerConfig,
    onChange: (WineContainerConfig) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    var newDriveLetter by remember { mutableStateOf("E") }
    var newDrivePath by remember { mutableStateOf("/storage/emulated/0/Documents") }

    // 1. Audio Driver & Startup Selection
    WineSectionCard(title = "Audio Driver & Service Startup") {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineAudioDriverOption.entries.forEach { audio ->
                val selected = config.audioDriver == audio
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(audioDriver = audio)) },
                    label = { Text(audio.label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_audio_${audio.id.lowercase()}")
                )
            }
        }

        Text(
            text = "Wine Startup Selection (Winlator Services)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        WineStartupSelectionOption.entries.forEach { mode ->
            val selected = config.startupSelection == mode
            WineSelectableOptionRow(
                title = mode.label,
                subtitle = mode.subtitle,
                selected = selected,
                testTag = "wine_startup_${mode.id.lowercase()}",
                onClick = { onChange(config.copy(startupSelection = mode)) }
            )
        }
    }

    // 2. WinComponents (Native vs Builtin DLL Overrides)
    WineSectionCard(title = "WinComponents (Native vs Builtin DLL Overrides)") {
        val componentLabels = listOf(
            "direct3d" to "Direct3D (d3d9/10/11)",
            "directsound" to "DirectSound (dsound)",
            "directmusic" to "DirectMusic (dmusic)",
            "directshow" to "DirectShow (quartz)",
            "directplay" to "DirectPlay (dplayx)",
            "vcrun2010" to "Visual C++ 2010 (msvcr100)",
            "wmdecoder" to "Windows Media Decoder",
            "opengl" to "OpenGL (opengl32)"
        )
        val modes = listOf("builtin", "native", "native,builtin", "disabled")
        componentLabels.forEach { (key, label) ->
            val currentMode = config.winComponents[key] ?: "builtin"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = {
                        val nextIdx = (modes.indexOf(currentMode).coerceAtLeast(0) + 1) % modes.size
                        val updated = LinkedHashMap(config.winComponents).apply {
                            put(key, modes[nextIdx])
                        }
                        onChange(config.copy(winComponents = updated))
                    },
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .heightIn(min = 38.dp)
                        .testTag("wine_wincomp_$key")
                ) {
                    Text(
                        text = currentMode.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    // 3. Wine Drive Letter Mappings (dosdevices/)
    WineSectionCard(title = "Wine Drives (dosdevices/ Symlinks)") {
        // Locked C: and Z: entries
        WineDriveReadOnlyRow("C:", "../drive_c (Container Prefix Root)")
        WineDriveReadOnlyRow("Z:", "/ (Android Host Filesystem)")

        config.drives.forEachIndexed { idx, drive ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "${drive.letter.uppercase()}:",
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = drive.hostPath,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        onChange(config.copy(drives = config.drives.filterIndexed { i, _ -> i != idx }))
                    },
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("wine_remove_drive_${drive.letter.lowercase()}")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Remove Drive ${drive.letter}",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        // Add New Drive Mapping
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newDriveLetter,
                onValueChange = { raw ->
                    val cleaned = raw.uppercase().filter { it in 'D'..'Y' }.take(1)
                    newDriveLetter = cleaned
                },
                label = { Text("Drive") },
                singleLine = true,
                modifier = Modifier
                    .width(74.dp)
                    .testTag("wine_add_drive_letter")
            )
            OutlinedTextField(
                value = newDrivePath,
                onValueChange = { newDrivePath = it },
                label = { Text("Host Folder Path") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("wine_add_drive_path")
            )
            FilledTonalButton(
                onClick = {
                    val letter = newDriveLetter.trim().uppercase().take(1)
                    val path = newDrivePath.trim()
                    if (letter.length == 1 && letter[0] in 'D'..'Y' && path.isNotEmpty()) {
                        val filtered = config.drives.filterNot { it.letter.equals(letter, ignoreCase = true) }
                        onChange(config.copy(drives = filtered + WineDriveMapping(letter, path)))
                        val nextChar = (letter[0] + 1).coerceAtMost('Y')
                        newDriveLetter = nextChar.toString()
                    }
                },
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_add_drive_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add Wine Drive", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WineEnvVarsPreviewTab(
    config: WineContainerConfig,
    onChange: (WineContainerConfig) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    var newKey by remember { mutableStateOf("") }
    var newValue by remember { mutableStateOf("") }

    // 1. Quick-Add Winlator / Mobox Env Chips
    WineSectionCard(title = "Quick-Add Environment Variables") {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.QUICK_ENV_VAR_CHIPS.forEach { (k, v) ->
                val isPresent = config.customEnvVars.containsKey(k)
                FilterChip(
                    selected = isPresent,
                    onClick = {
                        val updated = LinkedHashMap(config.customEnvVars)
                        if (isPresent) updated.remove(k) else updated[k] = v
                        onChange(config.copy(customEnvVars = updated))
                    },
                    label = {
                        Text(
                            text = "$k=$v",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace
                        )
                    },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, isPresent),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_quick_env_${k.lowercase()}")
                )
            }
        }
    }

    // 2. Custom KEY=VALUE Overrides
    WineSectionCard(title = "Custom Environment Overrides") {
        if (config.customEnvVars.isEmpty()) {
            Text(
                text = "No custom overrides added. Preset values above still apply automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            config.customEnvVars.entries.forEach { (k, v) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "$k=$v",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            val updated = LinkedHashMap(config.customEnvVars)
                            updated.remove(k)
                            onChange(config.copy(customEnvVars = updated))
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("wine_remove_env_${k.lowercase()}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Remove $k",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newKey,
                onValueChange = { newKey = it.uppercase().replace(" ", "_") },
                label = { Text("KEY") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("wine_custom_env_key")
            )
            OutlinedTextField(
                value = newValue,
                onValueChange = { newValue = it },
                label = { Text("VALUE") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("wine_custom_env_value")
            )
            FilledTonalButton(
                onClick = {
                    val key = newKey.trim()
                    if (key.isNotEmpty()) {
                        val updated = LinkedHashMap(config.customEnvVars)
                        updated[key] = newValue.trim()
                        onChange(config.copy(customEnvVars = updated))
                        newKey = ""
                        newValue = ""
                    }
                },
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_add_env_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add Environment Variable", modifier = Modifier.size(18.dp))
            }
        }
    }

    // 3. Live Generated Runtime Environment Preview
    val generatedEnv = remember(config) {
        config.buildRuntimeEnvironment(
            baseEnv = linkedMapOf(),
            cacheDir = context.cacheDir,
            nativeLibraryDir = context.applicationInfo.nativeLibraryDir
        )
    }
    WineSectionCard(title = "Live Launch Environment Preview (${generatedEnv.size} vars)") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmSunkenPanel(tokens)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            generatedEnv.entries.forEach { (k, v) ->
                Text(
                    text = "$k=$v",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun WineSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens = tokens)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        content()
    }
}

@Composable
private fun WineSelectableOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (selected) {
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun WineSwitchRow(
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
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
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

@Composable
private fun WineDriveReadOnlyRow(letter: String, description: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Default.FolderOpen,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = letter,
            style = MaterialTheme.typography.labelLarge,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun WineCustomBackgroundPreviewCard(
    config: WineContainerConfig,
    modifier: Modifier = Modifier
) {
    val safeOwner = config.wallpaperOwnerName.trim().ifBlank { "Lord Bradley Callison" }
    val safeContainer = config.name.trim().ifBlank { "Wine Container" }
    val bgStyle = WineBackgroundStyleOption.fromId(config.customBackgroundStyle)

    Box(
        modifier = modifier
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, Color(0xFF38BDF8).copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .testTag("wine_branded_wallpaper_preview")
    ) {
        when (bgStyle) {
            WineBackgroundStyleOption.HOLOGRAPHIC_WATERMARK,
            WineBackgroundStyleOption.USER_CUSTOM_WALLPAPER,
            WineBackgroundStyleOption.USER_CUSTOM_EMBLEM -> {
                val resId = when (bgStyle) {
                    WineBackgroundStyleOption.USER_CUSTOM_WALLPAPER -> R.drawable.img_snapvm_wallpaper_1796769712096
                    WineBackgroundStyleOption.USER_CUSTOM_EMBLEM -> R.drawable.img_app_icon_fg_1796167635038
                    else -> R.drawable.img_wine_wallpaper
                }
                Image(
                    painter = painterResource(id = resId),
                    contentDescription = "Custom Wine Desktop Background Preview with $safeOwner",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF050B14).copy(alpha = 0.42f))
                )
                if (bgStyle == WineBackgroundStyleOption.USER_CUSTOM_EMBLEM) {
                    Image(
                        painter = painterResource(id = R.drawable.snapvm_icon_fg_1796769709107),
                        contentDescription = "Uploaded SnapVM Studio Emblem",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                            .size(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, Color(0xFF22C55E), RoundedCornerShape(10.dp))
                    )
                }
            }
            else -> {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val gradientColors = if (bgStyle == WineBackgroundStyleOption.OBSIDIAN_MONOGRAM) {
                        listOf(Color(0xFF05080F), Color(0xFF0B1C2C), Color(0xFF0B2C26))
                    } else {
                        listOf(Color(0xFF050B14), Color(0xFF09223B), Color(0xFF0C563E), Color(0xFF061018))
                    }
                    drawRect(brush = Brush.linearGradient(colors = gradientColors))
                    val step = (size.width / 14f).coerceAtLeast(18f)
                    var x = 0f
                    while (x <= size.width) {
                        drawLine(
                            color = Color(0xFF38BDF8).copy(alpha = 0.18f),
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = 1f
                        )
                        x += step
                    }
                    var y = 0f
                    while (y <= size.height) {
                        drawLine(
                            color = Color(0xFF22C55E).copy(alpha = 0.16f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1f
                        )
                        y += step
                    }
                    drawCircle(
                        color = Color(0xFF38BDF8).copy(alpha = 0.35f),
                        radius = size.height * 0.36f,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f)
                    )
                    drawCircle(
                        color = Color(0xFF22C55E).copy(alpha = 0.28f),
                        radius = size.height * 0.44f,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f)
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xC208101C),
            border = BorderStroke(
                1.5.dp,
                Brush.horizontalGradient(listOf(Color(0xFF38BDF8), Color(0xFF22C55E)))
            ),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 18.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "SNAPVM STUDIO • WINLATOR CONTAINER",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF34D399)
                )
                Text(
                    text = safeOwner,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$safeContainer • ${config.screenSize}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF7DD3FC),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.88f),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondary,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Auto-Set BMP + X11",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondary
                )
            }
        }
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = Color.Black.copy(alpha = 0.65f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Palette,
                    contentDescription = null,
                    tint = Color(0xFF38BDF8),
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = WineDesktopThemeOption.fromId(config.wineDesktopTheme).label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }
        }
    }
}

