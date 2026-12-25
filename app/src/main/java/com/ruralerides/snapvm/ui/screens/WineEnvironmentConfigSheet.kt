package com.ruralerides.snapvm.ui.screens

import com.ruralerides.snapvm.engine.DeviceHardwareProfile
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ruralerides.snapvm.R
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.AssetDownloadPhase
import com.ruralerides.snapvm.engine.BionicWineRuntimeOption
import com.ruralerides.snapvm.engine.Box64WineRootfsHelper
import com.ruralerides.snapvm.engine.DeviceHardwareProfiler
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.ManagedVmAssetState
import com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge
import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.VmSoftwareDownloadState
import com.ruralerides.snapvm.engine.VmSoftwareManager
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.WineAudioDriverOption
import com.ruralerides.snapvm.engine.WineBuiltinExeCatalog
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineDesktopThemeOption
import com.ruralerides.snapvm.engine.WineDeviceAutoDetector
import com.ruralerides.snapvm.engine.WineDisplayBackend
import com.ruralerides.snapvm.engine.WineDriveMapping
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineGameControllerProfile
import com.ruralerides.snapvm.engine.WineGpuDriverSource
import com.ruralerides.snapvm.engine.WineGraphicsDriverOption
import com.ruralerides.snapvm.engine.WineStartupSelectionOption
import com.ruralerides.snapvm.engine.WineUserAccountManager
import com.ruralerides.snapvm.engine.WineSyncPrimitiveOption
import com.ruralerides.snapvm.engine.WineTigerVncBridge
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    WineConfigTab("5. Env Vars", Icons.Default.Code, "wine_tab_env_vars"),
    WineConfigTab("6. DLLs & Extensions", Icons.Default.Extension, "wine_tab_dlls_extensions")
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
    nativeLibraryDir: String = "",
    onImportCustomDll: (VirtualMachineEntity) -> Unit = {},
    onOpenBinariesTab: (() -> Unit)? = null,
    onFixBrowsersForContainer: ((VirtualMachineEntity) -> Unit)? = null,
    managedAssets: Map<VmAssetId, ManagedVmAssetState> = emptyMap(),
    onDownloadAsset: (VmAssetId) -> Unit = {},
    onCancelAssetDownload: (VmAssetId) -> Unit = {},
    onDismiss: () -> Unit,
    onSave: (WineContainerConfig, VirtualMachineEntity, Boolean) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val coroutineScope = rememberCoroutineScope()
    var profile by remember(context) {
        mutableStateOf<DeviceHardwareProfile?>(null)
    }
    var config by remember(vm.id, isCreatingNew) {
        mutableStateOf(
            WineContainerConfig.presetFor(
                containerId = if (isCreatingNew) 0 else vm.id,
                name = vm.name.ifBlank { WineEnvironmentType.SOFTWARE.presetTitle },
                envType = WineEnvironmentType.fromId(vm.wineEnvironmentType.ifBlank { WineEnvironmentType.SOFTWARE.id }),
                profile = null
            )
        )
    }
    var hasLoadedPersistedConfig by remember(vm.id, isCreatingNew) { mutableStateOf(isCreatingNew) }
    var isSavingConfig by remember(vm.id) { mutableStateOf(false) }
    var isRepairBusy by remember(vm.id) { mutableStateOf(false) }
    var isWineRuntimeInstalled by remember(context) { mutableStateOf(false) }
    var repairStatusMessage by remember(vm.id) { mutableStateOf<String?>(null) }
    var autoTuneStatusMessage by remember(vm.id) { mutableStateOf<String?>(null) }
    var activeTab by remember { mutableIntStateOf(0) }
    val tabRowState = rememberLazyListState()
    val scrollState = rememberScrollState()

    val hostCoreCount = hostSpecs.cpuCoreCount.coerceIn(4, 16)
    val liveAutoTunePreview = remember(profile, config.environmentType) {
        WineDeviceAutoDetector.detectOptimalProfile(profile, config.environmentType)
    }

    LaunchedEffect(vm.id, isCreatingNew, context) {
        val (loadedProfile, loadedConfig, runtimeReady) = withContext(Dispatchers.IO) {
            val prof = runCatching { DeviceHardwareProfiler.getOrProbeProfile(context) }.getOrNull()
            val cfg = if (isCreatingNew) {
                WineContainerConfig.presetFor(
                    containerId = 0,
                    name = vm.name.ifBlank { WineEnvironmentType.SOFTWARE.presetTitle },
                    envType = WineEnvironmentType.fromId(vm.wineEnvironmentType.ifBlank { WineEnvironmentType.SOFTWARE.id }),
                    profile = prof
                )
            } else {
                runCatching { WineContainerConfigStore.loadOrCreate(context, vm) }.getOrElse {
                    WineContainerConfig.presetFor(
                        containerId = vm.id,
                        name = vm.name.ifBlank { WineEnvironmentType.SOFTWARE.presetTitle },
                        envType = WineEnvironmentType.fromId(vm.wineEnvironmentType.ifBlank { WineEnvironmentType.SOFTWARE.id }),
                        profile = prof
                    )
                }
            }
            val ready = runCatching { Box64WineRootfsHelper.isWineRuntimeReady(context) }.getOrDefault(false)
            Triple(prof, cfg, ready)
        }
        profile = loadedProfile
        config = loadedConfig
        isWineRuntimeInstalled = runtimeReady
        hasLoadedPersistedConfig = true
        onRefreshSoftwareForVm(vm.id)
    }

    LaunchedEffect(wineDownloadState?.phase, context) {
        isWineRuntimeInstalled = withContext(Dispatchers.IO) {
            runCatching { Box64WineRootfsHelper.isWineRuntimeReady(context) }.getOrDefault(false)
        }
    }

    // Debounced async sync of Branded Theme & Wallpaper off the Main thread (never blocks UI composition!)
    LaunchedEffect(
        vm.id,
        isCreatingNew,
        hasLoadedPersistedConfig,
        config.wineDesktopTheme,
        config.brandedAppIconWallpaperEnabled,
        config.gameControllerProfile,
        config.clipboardSyncEnabled,
        config.virtualPdfPrinterEnabled,
        config.clearTypeSubpixelEnabled
    ) {
        if (!isCreatingNew && vm.id > 0 && hasLoadedPersistedConfig) {
            delay(250L)
            val snapshotCfg = config
            withContext(Dispatchers.IO) {
                runCatching {
                    val prefixDir = File(context.filesDir, "wine_prefix_vm_${vm.id}")
                    WineContainerConfigStore.applyConfigToPrefix(context.filesDir, prefixDir, snapshotCfg, context)
                }
            }
        }
    }

    LaunchedEffect(activeTab) {
        tabRowState.animateScrollToItem(activeTab.coerceIn(0, WINE_CONFIG_TABS.lastIndex))
        scrollState.scrollTo(0)
    }

    fun commitWineAction(launchNow: Boolean) {
        if (isSavingConfig) return
        isSavingConfig = true
        val snapshotCfg = config
        coroutineScope.launch {
            val updatedEntity = withContext(Dispatchers.IO) {
                val entity = WineContainerConfigStore.applyConfigToEntity(vm, snapshotCfg)
                if (!isCreatingNew && vm.id > 0) {
                    val prefixDir = File(context.filesDir, "wine_prefix_vm_${vm.id}")
                    WineContainerConfigStore.applyConfigToPrefix(context.filesDir, prefixDir, snapshotCfg, context)
                    MicrodroidEl2RootfsBridge.provisionSnapVmWineThemeAndSoftware(
                        filesDir = context.filesDir,
                        vm = entity,
                        rootfsOrPrefixBaseDir = prefixDir,
                        context = context,
                        wineConfig = snapshotCfg
                    )
                }
                entity
            }
            isSavingConfig = false
            onSave(snapshotCfg, updatedEntity, launchNow)
        }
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
                .background(Color.Black.copy(alpha = 0.65f))
                .statusBarsPadding()
                .imePadding()
                .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = tokens.cardShape(),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp)
                    .fillMaxHeight()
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
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isCreatingNew) "Create Wine Container" else "Wine Config",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Userspace Windows • Winlator / Box64",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!isCreatingNew && onCreateNewWine != null) {
                            FilledTonalButton(
                                onClick = onCreateNewWine,
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("wine_config_header_new_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "New",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                        Button(
                            onClick = { commitWineAction(launchNow = false) },
                            enabled = !isSavingConfig,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF22C55E),
                                contentColor = Color(0xFF052E16)
                            ),
                            shape = tokens.buttonShape(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("wine_config_header_save_button")
                        ) {
                            Icon(
                                imageVector = if (isCreatingNew) Icons.Default.Add else Icons.Default.Save,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isCreatingNew) "Create" else "Save",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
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
                                    .heightIn(min = 48.dp)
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
                            0 -> {
                                if (!isCreatingNew) {
                                    PerContainerRuntimePinCard(
                                        config = config,
                                        managedAssets = managedAssets,
                                        onDownloadAsset = onDownloadAsset,
                                        onCancelAssetDownload = onCancelAssetDownload,
                                        onChange = { config = it }
                                    )
                                }
                                WineGeneralTab(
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
                                            drives = config.drives,
                                            preferredBionicRuntime = config.preferredBionicRuntime,
                                            preferredRuntimeVersionLabel = config.preferredRuntimeVersionLabel
                                        )
                                        autoTuneStatusMessage = WineDeviceAutoDetector.detectOptimalProfile(profile, envType).rationale
                                    },
                                    onAutoDetectDevice = {
                                        autoTuneStatusMessage = "Scanning device CPU/GPU capabilities..."
                                        coroutineScope.launch {
                                            val freshProfile = withContext(Dispatchers.IO) {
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
                                    onCancelWineDownload = onCancelWineDownload,
                                    onDownloadWineSoftware = { pkg -> onDownloadWineSoftware(vm, pkg) },
                                    onDownloadWineStarterPack = { onDownloadWineStarterPack(vm, config.environmentType) },
                                    onRepairPrefix = {
                                        if (!isRepairBusy) {
                                            isRepairBusy = true
                                            repairStatusMessage = "Repairing & optimizing Wine prefix..."
                                            val snapshotCfg = config
                                            coroutineScope.launch {
                                                val msg = withContext(Dispatchers.IO) {
                                                    val prefixDir = File(context.filesDir, "wine_prefix_vm_${vm.id}")
                                                    val report = WineContainerConfigStore.repairAndOptimizeWinePrefix(
                                                        filesDir = context.filesDir,
                                                        vm = vm,
                                                        prefixDir = prefixDir,
                                                        config = snapshotCfg,
                                                        context = context
                                                    )
                                                    val comHealthy = com.ruralerides.snapvm.engine.WineNetworkBridgeManager
                                                        .ensureWineComRegistryHealthy(prefixDir)
                                                    buildString {
                                                        append(report.summary)
                                                        append(
                                                            if (comHealthy) " • COM ShellLink OK"
                                                            else " • COM ShellLink missing (run Repair Windows Registry & Shortcuts from Start Menu)"
                                                        )
                                                    }
                                                }
                                                repairStatusMessage = msg
                                                isRepairBusy = false
                                            }
                                        }
                                    },
                                    onChange = { config = it }
                                )
                            }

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

                            5 -> WineExtensionsAndDllsTab(
                                vmId = vm.id,
                                config = config,
                                onChange = { config = it },
                                onImportCustomDll = { onImportCustomDll(vm) }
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
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { commitWineAction(launchNow = false) },
                                enabled = !isSavingConfig,
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(0.85f)
                                    .heightIn(min = 48.dp)
                                    .testTag("wine_config_save_button")
                            ) {
                                if (isSavingConfig) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(
                                        imageVector = if (isCreatingNew) Icons.Default.Add else Icons.Default.Save,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isSavingConfig) "Saving..." else if (isCreatingNew) "Create" else "Save",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Button(
                                onClick = { commitWineAction(launchNow = true) },
                                enabled = !isSavingConfig,
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1.15f)
                                    .heightIn(min = 48.dp)
                                    .testTag("wine_config_save_launch_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isCreatingNew) "Create & Launch" else "Save & Launch",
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WineCustomBackgroundPreviewCard(
    config: WineContainerConfig,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
        modifier = modifier.testTag("wine_custom_background_preview_card")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp))
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_wine_wallpaper),
                contentDescription = "SnapVM Studio by ${config.wallpaperOwnerName} Wine Wallpaper Preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x55061523))
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xCC0A1929),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.65f)),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "SNAPVM STUDIO • WINLATOR CONTAINER",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF38BDF8),
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = config.wallpaperOwnerName.ifBlank { "Lord Bradley Callison" },
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "${config.name.ifBlank { "Wine Environment" }} • ${config.screenSize}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF34D399)
                    )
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

    // 1. Active Bionic Wine / Proton Runtime Status & 1-Tap Auto-Configure Banner
    val activeSlotLabel = remember(config.preferredBionicRuntime, config.preferredRuntimeVersionLabel) {
        config.preferredRuntimeVersionLabel.ifBlank {
            config.resolvedPinnedRuntimeOption()?.label ?: "Wine / Proton Bionic"
        }
    }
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
                            hasDownloadError -> "$activeSlotLabel Download Interrupted — Tap Retry"
                            isWineRuntimeInstalled -> "$activeSlotLabel Runtime Ready"
                            else -> "$activeSlotLabel Runtime Pack Required (~85 MB)"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isWineRuntimeInstalled) {
                            "Android Bionic Wine/Proton ELF runtime verified. Tuned for $hostGpuLabel with ARM64EC/Box64 & dxvk.conf."
                        } else {
                            "Downloads official Android Bionic Wine/Proton (.wcp) with ARM64EC/Box64/FEX support & auto-extracts runtime."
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
                            "Extracting & configuring $activeSlotLabel rootfs..."
                        } else {
                            "Downloading $activeSlotLabel... $pct% ($sizeInfo)"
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
                            .heightIn(min = 48.dp)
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
                            hasDownloadError -> "Retry $activeSlotLabel Download & Auto-Configure"
                            isWineRuntimeInstalled -> "Re-Run Auto-Configure for $activeSlotLabel"
                            else -> "Download $activeSlotLabel & Auto-Configure Env"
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
                        .heightIn(min = 48.dp)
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

    // 2b. Windows User Account, Passwordless Mode & Auto-Fill Username (replaces LOCALHOST\xuser)
    val localCtx = LocalContext.current
    val resolvedWinAccount = remember(config.windowsUsername, config.wallpaperOwnerName, config.passwordlessAccount, config.autoFillUsername) {
        WineUserAccountManager.resolveAccount(config)
    }
    var accountPasswordDraft by remember(config.containerId) {
        mutableStateOf(
            if (config.passwordlessAccount) "" else WineUserAccountManager.loadStoredPassword(localCtx, config.containerId)
        )
    }
    WineSectionCard(title = "Windows User Account & Auto-Fill") {
        OutlinedTextField(
            value = config.windowsUsername,
            onValueChange = { raw ->
                val cleaned = raw.take(20)
                val updated = config.copy(windowsUsername = cleaned)
                onChange(updated)
                WineUserAccountManager.saveDefaultAccount(
                    localCtx,
                    WineUserAccountManager.resolveAccount(updated)
                )
            },
            label = { Text("Windows User Name") },
            placeholder = { Text(WineUserAccountManager.suggestDefaultUsername(config.wallpaperOwnerName)) },
            supportingText = {
                Text("Active account: ${resolvedWinAccount.domain}\\${resolvedWinAccount.username}")
            },
            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wine_account_username_input")
        )
        WineSwitchRow(
            title = "Passwordless Account (Recommended)",
            subtitle = "Enables AutoAdminLogon, RunAsInvoker & UAC bypass so app installers run without Run as prompts",
            checked = config.passwordlessAccount,
            testTag = "wine_toggle_passwordless_account",
            onCheckedChange = { enabled ->
                val updated = config.copy(passwordlessAccount = enabled)
                if (enabled) {
                    accountPasswordDraft = ""
                    WineUserAccountManager.saveAccountPassword(localCtx, config.containerId, null, true)
                }
                onChange(updated)
                WineUserAccountManager.saveDefaultAccount(
                    localCtx,
                    WineUserAccountManager.resolveAccount(updated)
                )
            }
        )
        if (!config.passwordlessAccount) {
            OutlinedTextField(
                value = accountPasswordDraft,
                onValueChange = { pw ->
                    accountPasswordDraft = pw
                    WineUserAccountManager.saveAccountPassword(localCtx, config.containerId, pw, false)
                },
                label = { Text("Optional Account Password") },
                supportingText = { Text("Stored privately on-device only; never written to logs or container.json.") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wine_account_password_input")
            )
        }
        WineSwitchRow(
            title = "Auto-Fill Username in Viewer",
            subtitle = "Shows a one-tap Fill User button in the Wine keyboard bar & menu for legacy Run as dialogs",
            checked = config.autoFillUsername,
            testTag = "wine_toggle_autofill_username",
            onCheckedChange = { enabled ->
                val updated = config.copy(autoFillUsername = enabled)
                onChange(updated)
                WineUserAccountManager.saveDefaultAccount(
                    localCtx,
                    WineUserAccountManager.resolveAccount(updated)
                )
            }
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

        WineSwitchRow(
            title = "Auto High-DPI Scaling (Wine 10/11)",
            subtitle = "Syncs LogPixels and Wine X11 non-DPI-aware scaling to Android display density",
            checked = config.autoHighDpiScaling,
            testTag = "wine_toggle_auto_high_dpi",
            onCheckedChange = { onChange(config.copy(autoHighDpiScaling = it)) }
        )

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
            text = "Quick Windows .EXE Tools Target",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        val quickTools = buildList {
            addAll(WineBuiltinExeCatalog.QUICK_CONFIG_LAUNCH_TARGETS)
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
            label = { Text("Default Launch Target (.exe / .msi / .bat / .cpl / .reg)") },
            placeholder = { Text("Leave blank to boot Wine Explorer Desktop") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wine_config_exe_path_input")
        )
    }

    // 3b. Wine Locale, Debug Logging & Mouse/Window Controls
    WineSectionCard(title = "Locale, Debug Channels & Window / Mouse Behavior") {
        Text(
            text = "Wine Locale & Codepage (LC_ALL / LANG)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.WINE_LOCALE_OPTIONS.forEach { (localeId, label) ->
                val selected = config.wineLocale == localeId
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(wineLocale = localeId)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_locale_${localeId.lowercase().replace(Regex("[^a-z0-9]"), "_")}")
                )
            }
        }

        Text(
            text = "Wine Debug Channel Preset (WINEDEBUG)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.WINE_DEBUG_CHANNEL_OPTIONS.forEach { (presetId, label) ->
                val selected = config.wineDebugChannelPreset == presetId
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(wineDebugChannelPreset = presetId)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_debug_${presetId.lowercase()}")
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Verbose X11/Process Debug Log",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Off by default (quiet err+all/-all for zero window-drag lag). Enable to trace +x11drv, +loaddll, and explorer startup.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = config.verboseX11DebugLog,
                onCheckedChange = { onChange(config.copy(verboseX11DebugLog = it)) },
                modifier = Modifier.testTag("wine_verbose_x11_debug_toggle")
            )
        }

        Text(
            text = "DirectInput Mouse Warp Mode (MouseWarpOverride)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.MOUSE_WARP_OPTIONS.forEach { (warpId, label) ->
                val selected = config.mouseWarpOverride == warpId
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(mouseWarpOverride = warpId)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_mouse_warp_$warpId")
                )
            }
        }

        WineSwitchRow(
            title = "Capture Mouse in Fullscreen (GrabFullscreen)",
            subtitle = "Locks mouse pointer inside fullscreen Direct3D games to prevent edge drift",
            checked = config.captureMouseInFullscreen,
            testTag = "wine_toggle_grab_fullscreen",
            onCheckedChange = { onChange(config.copy(captureMouseInFullscreen = it)) }
        )
        WineSwitchRow(
            title = "X11 Window Decorations (Decorated)",
            subtitle = "Show classic window borders & titlebars when running outside virtual desktop",
            checked = config.windowDecorationsEnabled,
            testTag = "wine_toggle_window_decorations",
            onCheckedChange = { onChange(config.copy(windowDecorationsEnabled = it)) }
        )
    }

    // 4. Auto-Set Branded Wine Container Wallpaper & Themes (SnapVM Studio • By Lord Bradley Callison)
    WineSectionCard(title = "Branded Container Wallpaper & Theme (Auto-Set)") {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_wine_wallpaper),
                contentDescription = "SnapVM Studio by Lord Bradley Callison Wine Desktop Wallpaper Preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("wine_branded_wallpaper_preview")
            )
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
                        text = "Auto-Set Active (user.reg)",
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
                        tint = MaterialTheme.colorScheme.primary,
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

        WineSwitchRow(
            title = "Auto-Set Branded App-Icon Desktop Wallpaper",
            subtitle = "Automatically writes the 1280×720 'SnapVM Studio • By Lord Bradley Callison' BMP & updates user.reg on every boot",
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
        Spacer(Modifier.height(6.dp))
        val displayBackendCtx = LocalContext.current
        val tigerVncHostName = remember(displayBackendCtx) {
            WineTigerVncBridge.findXorgHostDisplayName(displayBackendCtx.filesDir)
        }
        Text(
            text = "Display Server Backend",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = if (tigerVncHostName != null) {
                "TigerVNC ready via $tigerVncHostName (disjoint RFB ports 5921–5929)"
            } else {
                "Install TigerVNC in a Linux container to enable Real X.Org; otherwise Wine auto-falls back to SNAPVM-X11"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (tigerVncHostName != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
        WineDisplayBackend.entries.forEach { backend ->
            val selected = config.displayBackend == backend
            WineSelectableOptionRow(
                title = backend.label,
                subtitle = backend.subtitle,
                selected = selected,
                testTag = "wine_display_backend_${backend.id.lowercase()}",
                onClick = { onChange(config.copy(displayBackend = backend)) }
            )
        }
        Spacer(Modifier.height(6.dp))
        val virglBundled = remember(displayBackendCtx) {
            com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.isBundled(
                displayBackendCtx.applicationInfo.nativeLibraryDir.orEmpty()
            )
        }
        val termuxX11Installed = remember(displayBackendCtx) {
            com.ruralerides.snapvm.engine.TermuxX11Bridge.isInstalled(displayBackendCtx)
        }
        val isAdreno = remember(displayBackendCtx) {
            com.ruralerides.snapvm.engine.VulkanDriverManager.probeHostGpu(allowEglProbe = false).family.supportsTurnip
        }
        val gpuRec = remember(isAdreno, virglBundled, termuxX11Installed) {
            com.ruralerides.snapvm.engine.TermuxX11Bridge.recommendBestGpuPath(
                isAdrenoGpu = isAdreno,
                virglBundled = virglBundled,
                termuxX11Installed = termuxX11Installed
            )
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = gpuRec.title,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = gpuRec.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = {
                        com.ruralerides.snapvm.engine.TermuxX11Bridge.launchOrOpenReleases(displayBackendCtx)
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("wine_termux_x11_btn")
                ) {
                    Text(if (termuxX11Installed) "Open X11" else "Termux:X11")
                }
            }
        }
    }

    // 5. All-Apps Productivity, Steam Gaming & Prefix Stability Fixes
    WineSectionCard(title = "Compatibility & Stability Fix Suites") {
        WineSwitchRow(
            title = "Auto Browser & App Compatibility Workarounds",
            subtitle = "Automatically applies Chromium/Electron --no-sandbox --disable-gpu, Firefox user.js + MOZ_DISABLE_CONTENT_SANDBOX, and Steam CEF workarounds",
            checked = config.autoBrowserCompatShimsEnabled,
            testTag = "wine_toggle_auto_browser_compat_shims",
            onCheckedChange = { onChange(config.copy(autoBrowserCompatShimsEnabled = it)) }
        )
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
                                    .heightIn(min = 48.dp)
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
        val hasTurnipWithWineD3D = (config.gpuDriverSource == WineGpuDriverSource.BUNDLED_TURNIP_A8XX ||
            config.gpuDriverSource == WineGpuDriverSource.CUSTOM_TURNIP ||
            config.graphicsDriver == WineGraphicsDriverOption.TURNIP_ADRENO ||
            config.graphicsDriver == WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN) &&
            config.dxWrapper == WineDxWrapperOption.WINED3D_OPENGL
        if (hasTurnipWithWineD3D) {
            Surface(
                color = Color(0xFFFEF3C7),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .testTag("turnip_wined3d_mismatch_banner")
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = Color(0xFFD97706),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Turnip is a Vulkan driver — switch DirectX renderer to DXVK for hardware 3D acceleration",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF78350F),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    FilledTonalButton(
                        onClick = { onChange(config.copy(dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC)) },
                        modifier = Modifier.testTag("switch_to_dxvk_button")
                    ) {
                        Text("Switch to DXVK")
                    }
                }
            }
        }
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

        Text(
            text = "WineD3D Renderer Backend (WINE_D3D_CONFIG)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.D3D_RENDERER_OPTIONS.forEach { (id, label) ->
                val selected = config.d3dRendererBackend == id
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(d3dRendererBackend = id)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_d3d_renderer_$id")
                )
            }
        }

        Text(
            text = "Anisotropic Texture Filtering (DXVK samplerAnisotropy)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.ANISOTROPIC_OPTIONS.forEach { level ->
                val selected = config.anisotropicFilteringLevel == level
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(anisotropicFilteringLevel = level)) },
                    label = { Text(if (level == 0) "App Default" else "${level}x AF", style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_aniso_$level")
                )
            }
        }

        Text(
            text = "Max Direct3D Shader Model (MaxShaderModelVS/PS)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WineContainerConfig.SHADER_MODEL_OPTIONS.forEach { sm ->
                val selected = config.maxShaderModel == sm
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(maxShaderModel = sm)) },
                    label = { Text("SM ${sm}.0", style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_shader_model_$sm")
                )
            }
        }

        WineSwitchRow(
            title = "Direct3D Multisampling (MSAA)",
            subtitle = "Allow hardware multisample anti-aliasing in Direct3D render targets",
            checked = config.multisamplingEnabled,
            testTag = "wine_toggle_msaa",
            onCheckedChange = { onChange(config.copy(multisamplingEnabled = it)) }
        )
        WineSwitchRow(
            title = "Always Offscreen Rendering (AlwaysOffscreen)",
            subtitle = "Keeps Direct3D render targets offscreen to avoid flicker and clipped overlays",
            checked = config.alwaysOffscreen,
            testTag = "wine_toggle_always_offscreen",
            onCheckedChange = { onChange(config.copy(alwaysOffscreen = it)) }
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

    // 5. Box64 Extended ISA & Wine Memory Tuning
    WineSectionCard(title = "Box64 ISA Extensions & Wine Memory Tuning") {
        Text(
            text = "Box64 AVX Instruction Emulation (BOX64_AVX)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.BOX64_AVX_OPTIONS.forEach { (level, label) ->
                val selected = config.box64AvxLevel == level
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(box64AvxLevel = level)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_box64_avx_$level")
                )
            }
        }

        Text(
            text = "Box64 Reported CPU Core Cap (BOX64_MAXCPU)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.BOX64_MAX_CPU_OPTIONS.forEach { (cores, label) ->
                val selected = config.box64MaxCpuCores == cores
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(box64MaxCpuCores = cores)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_box64_maxcpu_$cores")
                )
            }
        }

        WineSwitchRow(
            title = "Large Address Aware (WINE_LARGE_ADDRESS_AWARE)",
            subtitle = "Grants 32-bit Windows .exe apps up to 4 GB virtual address space",
            checked = config.enableLargeAddressAware,
            testTag = "wine_toggle_laa",
            onCheckedChange = { onChange(config.copy(enableLargeAddressAware = it)) }
        )
        WineSwitchRow(
            title = "Box64 32-bit Memory Map (BOX64_MMAP32)",
            subtitle = "Forces lower 32-bit allocations for older Unity, Steam & .NET apps",
            checked = config.box64Mmap32,
            testTag = "wine_toggle_box64_mmap32",
            onCheckedChange = { onChange(config.copy(box64Mmap32 = it)) }
        )
        WineSwitchRow(
            title = "Simulate Copy-on-Write (WINE_SIMULATE_WRITECOPY)",
            subtitle = "Improves compatibility with DRM, anti-tamper & self-patching Windows executables",
            checked = config.enableStagingWriteCopy,
            testTag = "wine_toggle_writecopy",
            onCheckedChange = { onChange(config.copy(enableStagingWriteCopy = it)) }
        )
        WineSwitchRow(
            title = "Hide Wine Exports (WINE_HIDE_WINE_EXPORTS)",
            subtitle = "Hides wine_get_version exports from apps that restrict running under Wine",
            checked = config.hideWineExports,
            testTag = "wine_toggle_hide_wine_exports",
            onCheckedChange = { onChange(config.copy(hideWineExports = it)) }
        )
        WineSwitchRow(
            title = "Heap Delay Free (WINE_HEAP_DELAY_FREE)",
            subtitle = "Mitigates use-after-free crashes in older 32-bit Windows installers and games",
            checked = config.heapDelayFree,
            testTag = "wine_toggle_heap_delay_free",
            onCheckedChange = { onChange(config.copy(heapDelayFree = it)) }
        )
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
            text = "DirectSound Sample Rate & Channel Layout",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.AUDIO_SAMPLE_RATE_OPTIONS.forEach { rate ->
                val selected = config.audioSampleRateHz == rate
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(audioSampleRateHz = rate)) },
                    label = { Text("${rate / 1000.0} kHz", style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_audio_rate_$rate")
                )
            }
            WineContainerConfig.AUDIO_CHANNEL_OPTIONS.forEach { (chanId, label) ->
                val selected = config.audioChannels == chanId
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(audioChannels = chanId)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_audio_chan_${chanId.replace('.', '_')}")
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Audio Buffer Latency (PULSE_LATENCY_MSEC): ${config.audioBufferMs} ms",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            Slider(
                value = config.audioBufferMs.toFloat().coerceIn(20f, 200f),
                onValueChange = { raw ->
                    val stepped = ((raw / 10f).roundToInt() * 10).coerceIn(20, 200)
                    onChange(config.copy(audioBufferMs = stepped))
                },
                valueRange = 20f..200f,
                modifier = Modifier.testTag("wine_audio_latency_slider")
            )
        }

        Text(
            text = "Multimedia Backend (Wine 10/11 FFmpeg / GStreamer)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WineContainerConfig.MEDIA_BACKEND_OPTIONS.forEach { (modeId, label) ->
                val selected = config.mediaBackend.equals(modeId, ignoreCase = true)
                FilterChip(
                    selected = selected,
                    onClick = { onChange(config.copy(mediaBackend = modeId)) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_media_backend_${modeId.lowercase()}")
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
            "direct3d" to "Direct3D (d3d9/10/11/dxgi)",
            "directsound" to "DirectSound (dsound)",
            "directmusic" to "DirectMusic (dmusic/dmime)",
            "directshow" to "DirectShow (quartz/qcap)",
            "directplay" to "DirectPlay (dplayx)",
            "vcrun2010" to "Visual C++ 2010 (msvcr100/atl100)",
            "vcrun2022" to "Visual C++ 2015–2022 (vcruntime140/ucrt)",
            "d3dcompiler" to "Direct3D Shaders (d3dcompiler_43/47)",
            "xaudio2" to "XAudio2 Game Audio (xaudio2_7/8/9)",
            "xinput" to "XInput Controllers (xinput1_3/1_4)",
            "gdiplus" to "GDI+ Vector Graphics (gdiplus)",
            "riched20" to "Rich Edit Controls (riched20/32)",
            "wmdecoder" to "Windows Media Decoder (wmvdecod)",
            "opengl" to "OpenGL Bridge (opengl32)"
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
                        .heightIn(min = 48.dp)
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
                        .size(48.dp)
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
                            .size(48.dp)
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
            nativeLibraryDir = context.applicationInfo?.nativeLibraryDir.orEmpty()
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PerContainerRuntimePinCard(
    config: WineContainerConfig,
    managedAssets: Map<VmAssetId, ManagedVmAssetState>,
    onDownloadAsset: (VmAssetId) -> Unit,
    onCancelAssetDownload: (VmAssetId) -> Unit,
    onChange: (WineContainerConfig) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val recommendedSlot = remember(config.environmentType) {
        when (config.environmentType) {
            WineEnvironmentType.GAMING -> BionicWineRuntimeOption.PROTON_11_ARM64EC
            WineEnvironmentType.SOFTWARE,
            WineEnvironmentType.CREATIVE_STUDIO,
            WineEnvironmentType.DEVELOPER_WORKSTATION -> BionicWineRuntimeOption.VANILLA_WINE
            WineEnvironmentType.RETRO_CLASSIC,
            WineEnvironmentType.ULTRA_LITE_STABLE -> BionicWineRuntimeOption.PROTON_11_X64
        }
    }
    val pinnedSlot = config.resolvedPinnedRuntimeOption()
    val assetPhaseSig = remember(managedAssets) {
        listOf(
            VmAssetId.WINE_VANILLA_BIONIC_ROOTFS,
            VmAssetId.WINE_BOX64_MINIMAL_ROOTFS,
            VmAssetId.PROTON_11_X86_64_ROOTFS,
            VmAssetId.PROTON_11_ARM64EC_ROOTFS
        ).map { managedAssets[it]?.phase }
    }
    val runtimeSlotSnapshot by produceState(
        initialValue = Triple(
            BionicWineRuntimeOption.PROTON_11_X64,
            emptySet<BionicWineRuntimeOption>(),
            emptyMap<BionicWineRuntimeOption, String?>()
        ),
        key1 = context,
        key2 = assetPhaseSig
    ) {
        value = withContext(Dispatchers.IO) {
            val selected = runCatching { Box64WineRootfsHelper.getSelectedBionicRuntime(context) }
                .getOrDefault(BionicWineRuntimeOption.PROTON_11_X64)
            val installed = BionicWineRuntimeOption.entries.filter { slot ->
                runCatching { Box64WineRootfsHelper.isRuntimeInstalled(context.filesDir, slot) }.getOrDefault(false)
            }.toSet()
            val labels = BionicWineRuntimeOption.entries.associateWith { slot ->
                runCatching { Box64WineRootfsHelper.getInstalledVersionLabel(context, slot) }.getOrNull()
            }
            Triple(selected, installed, labels)
        }
    }
    val effectiveSlot = pinnedSlot ?: runtimeSlotSnapshot.first
    val effectiveAssetId = when (effectiveSlot) {
        BionicWineRuntimeOption.VANILLA_WINE -> VmAssetId.WINE_VANILLA_BIONIC_ROOTFS
        BionicWineRuntimeOption.PROTON_9_0 -> VmAssetId.WINE_BOX64_MINIMAL_ROOTFS
        BionicWineRuntimeOption.PROTON_11_X64 -> VmAssetId.PROTON_11_X86_64_ROOTFS
        BionicWineRuntimeOption.PROTON_11_ARM64EC -> VmAssetId.PROTON_11_ARM64EC_ROOTFS
    }
    val effectiveInstalled = effectiveSlot in runtimeSlotSnapshot.second
    val dlState = managedAssets[effectiveAssetId]
    val isDownloading = dlState?.phase == AssetDownloadPhase.DOWNLOADING ||
        dlState?.phase == AssetDownloadPhase.VERIFYING_SHA256

    WineSectionCard(title = "Container Wine / Proton Version (Per-Container Pin)") {
        Text(
            text = "Pin a dedicated runtime slot for '${config.name.ifBlank { "Container" }}' or use your Global Default. Missing pinned slots safely auto-fallback on launch.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val isGlobalSelected = pinnedSlot == null
            FilterChip(
                selected = isGlobalSelected,
                onClick = {
                    onChange(
                        config.copy(
                            preferredBionicRuntime = "",
                            preferredRuntimeVersionLabel = ""
                        )
                    )
                },
                label = { Text("Global Default", style = MaterialTheme.typography.labelSmall) },
                colors = snapVmFilterChipColors(tokens),
                border = snapVmFilterChipBorder(tokens, isGlobalSelected),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_config_pin_global")
            )
            BionicWineRuntimeOption.visibleUserOptions.forEach { slot ->
                val selected = pinnedSlot == slot
                val installed = slot in runtimeSlotSnapshot.second
                val shortName = when (slot) {
                    BionicWineRuntimeOption.VANILLA_WINE -> "Vanilla Wine"
                    BionicWineRuntimeOption.PROTON_9_0 -> "Proton 10/9.0"
                    BionicWineRuntimeOption.PROTON_11_X64 -> "Proton 11 x64"
                    BionicWineRuntimeOption.PROTON_11_ARM64EC -> "Proton 11 ARM64EC"
                }
                val suffix = buildString {
                    if (slot == recommendedSlot) append(" ★")
                    if (installed) append(" ✓")
                }
                FilterChip(
                    selected = selected,
                    onClick = {
                        val verLabel = runtimeSlotSnapshot.third[slot] ?: slot.label
                        onChange(
                            config.copy(
                                preferredBionicRuntime = slot.id,
                                preferredRuntimeVersionLabel = verLabel
                            )
                        )
                    },
                    label = { Text("$shortName$suffix", style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_config_pin_${slot.id.lowercase()}")
                )
            }
        }
        Text(
            text = "★ Recommended for ${config.environmentType.presetTitle}: ${recommendedSlot.label}",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF10B981)
        )
        if (!effectiveInstalled) {
            if (isDownloading && dlState != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Installing ${effectiveSlot.label}...",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = { onCancelAssetDownload(effectiveAssetId) },
                        shape = tokens.buttonShape(),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Cancel", style = MaterialTheme.typography.labelSmall)
                    }
                }
                LinearProgressIndicator(
                    progress = { dlState.progressFraction.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                FilledTonalButton(
                    onClick = { onDownloadAsset(effectiveAssetId) },
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("wine_config_install_pinned_btn")
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Download & Install ${effectiveSlot.label}", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

