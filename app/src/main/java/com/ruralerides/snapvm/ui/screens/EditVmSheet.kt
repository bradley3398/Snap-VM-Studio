package com.ruralerides.snapvm.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.DiskImageInfo
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.LinuxCloudInitConfig
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.engine.QemuPreFlightStatus
import com.ruralerides.snapvm.engine.RemoteHttpIsoValidator
import com.ruralerides.snapvm.engine.SnapRealFirmwareEngine
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.engine.VmStartupChime
import com.ruralerides.snapvm.engine.WindowsUnattendedConfig
import com.ruralerides.snapvm.ui.components.DisplayBackendHelpDialog
import com.ruralerides.snapvm.ui.components.VramSizeSelectorRow
import com.ruralerides.snapvm.ui.components.LinuxCloudInitWizardDialog
import com.ruralerides.snapvm.ui.components.QemuPhase4HypervisorPanel
import com.ruralerides.snapvm.ui.components.WindowsUnattendedWizardDialog
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.SnapVmWindowHeaderStrip
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.cardShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmSunkenPanel
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private data class EditVmHardwareTab(
    val label: String,
    val icon: ImageVector,
    val tag: String
)

private val EDIT_VM_CATEGORIES = listOf(
    EditVmHardwareTab("1. OS & Media", Icons.Default.Album, "edit_cat_basics"),
    EditVmHardwareTab("2. CPU", Icons.Default.Memory, "edit_cat_cpu"),
    EditVmHardwareTab("3. Memory & Speed", Icons.Default.Speed, "edit_cat_speed"),
    EditVmHardwareTab("4. Storage", Icons.Default.Storage, "edit_cat_storage"),
    EditVmHardwareTab("5. GPU & Display", Icons.Default.DisplaySettings, "edit_cat_display"),
    EditVmHardwareTab("6. Audio", Icons.Default.VolumeUp, "edit_cat_audio"),
    EditVmHardwareTab("7. Network", Icons.Default.Lan, "edit_cat_network"),
    EditVmHardwareTab("8. USB & Input", Icons.Default.Usb, "edit_cat_usb"),
    EditVmHardwareTab("9. BIOS & TPM", Icons.Default.Security, "edit_cat_bios"),
    EditVmHardwareTab("10. CLI", Icons.Default.Tune, "edit_cat_cli"),
    EditVmHardwareTab("11. Hypervisor", Icons.Default.Bolt, "edit_cat_hypervisor")
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditVmBottomSheet(
    vm: VirtualMachineEntity,
    hostSpecs: HostSystemSpecs,
    preFlight: QemuPreFlightStatus,
    createdLocalDisks: List<DiskImageInfo>,
    onMountIsoClick: (VirtualMachineEntity) -> Unit,
    onMountDriversIsoClick: (VirtualMachineEntity) -> Unit = onMountIsoClick,
    onMountVirtioDriversClick: (VirtualMachineEntity) -> Unit = {},
    onMountCustomDriverIsoClick: (VirtualMachineEntity) -> Unit = {},
    onEjectCustomDriverIsoClick: (VirtualMachineEntity) -> Unit = {},
    globalDefaultCustomDriverIsoName: String? = null,
    onEjectIsoClick: (VirtualMachineEntity) -> Unit,
    onMountDiskClick: (VirtualMachineEntity) -> Unit,
    onSelectLocalDiskClick: (VirtualMachineEntity, DiskImageInfo) -> Unit,
    onGenerateWindowsUnattendedIso: (WindowsUnattendedConfig, (String) -> Unit) -> Unit = { _, _ -> },
    onGenerateLinuxCloudInitIso: (LinuxCloudInitConfig, (String) -> Unit) -> Unit = { _, _ -> },
    onResetUefiNvram: (Int) -> Unit = {},
    onRecommendHardware: (osFamily: String, architecture: String) -> Triple<Int, Int, String>? = { _, _ -> null },
    onDismiss: () -> Unit,
    onSave: (VirtualMachineEntity) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val maxCores = hostSpecs.cpuCoreCount.coerceAtLeast(2)
    val maxRamMb = (hostSpecs.totalRamMb * 0.75f).toInt().coerceIn(512, 16384)

    var activeCategory by remember { mutableIntStateOf(0) }
    val tabListState = rememberLazyListState()
    val tabScope = rememberCoroutineScope()

    LaunchedEffect(activeCategory) {
        tabListState.animateScrollToItem(activeCategory.coerceIn(0, EDIT_VM_CATEGORIES.lastIndex))
    }

    var engineType by remember(vm.id) { mutableStateOf(vm.engineType) }
    var architecture by remember(vm.id) { mutableStateOf(vm.architecture) }
    var displayBackend by remember(vm.id) { mutableStateOf(vm.displayBackend) }
    var targetGuestRefreshRateHz by remember(vm.id) {
        mutableIntStateOf(com.ruralerides.snapvm.engine.SnapQgeDisplayClient.normalizeRefreshRateHz(vm.targetGuestRefreshRateHz))
    }
    val pointerSpeedCtx = androidx.compose.ui.platform.LocalContext.current
    var pointerSpeedPref by remember(vm.id) {
        mutableFloatStateOf(
            pointerSpeedCtx.getSharedPreferences("snapvm_studio_prefs", android.content.Context.MODE_PRIVATE)
                .getFloat("default_pointer_speed", 1.4f)
                .coerceIn(0.4f, 3.0f)
        )
    }
    var showDisplayHelpDialog by remember(vm.id) { mutableStateOf(false) }
    var gpuAccelMode by remember(vm.id) { mutableStateOf(vm.gpuAccelMode) }
    var vulkanIcdMode by remember(vm.id) { mutableStateOf(vm.vulkanIcdMode) }
    var displayResolution by remember(vm.id) { mutableStateOf(vm.displayResolution) }
    var vramMb by remember(vm.id) { mutableIntStateOf(vm.vramMb) }
    var virgl by remember(vm.id) { mutableStateOf(vm.virglOpenGlEs) }
    var turnipZink by remember(vm.id) { mutableStateOf(vm.turnipZinkEnabled) }
    var cores by remember(vm.id) { mutableFloatStateOf(vm.cpuCores.toFloat().coerceIn(1f, maxCores.toFloat())) }
    var ramMb by remember(vm.id) { mutableFloatStateOf(vm.ramLimitMb.toFloat().coerceIn(256f, maxRamMb.toFloat())) }
    var useKvm by remember(vm.id) { mutableStateOf(vm.useKvmIfAvailable) }
    var vGpu by remember(vm.id) { mutableStateOf(vm.vGpuEnabled) }
    var bootloaderMode by remember(vm.id) { mutableStateOf(vm.bootloaderMode) }
    var biosFirmwareOption by remember(vm.id) { mutableStateOf(vm.biosFirmwareOption) }
    var customBiosUri by remember(vm.id) { mutableStateOf(vm.uefiBiosUri) }
    var customBiosName by remember(vm.id) { mutableStateOf(vm.uefiBiosName) }
    var customBiosStatusMsg by remember(vm.id) { mutableStateOf<String?>(null) }
    var bootOrder by remember(vm.id, vm.bootOrder) { mutableStateOf(vm.bootOrder) }
    var bootMenuEnabled by remember(vm.id) { mutableStateOf(vm.bootMenuEnabled) }
    var audioBackend by remember(vm.id) {
        mutableStateOf(
            if (vm.audioBackend.lowercase() in QemuCommandBuilder.SUPPORTED_QEMU_AUDIO_BACKENDS) vm.audioBackend else "android_live"
        )
    }
    var audioDevice by remember(vm.id) { mutableStateOf(vm.audioDevice) }
    var vgaCard by remember(vm.id) { mutableStateOf(vm.vgaCard) }
    var enable3dAcceleration by remember(vm.id) { mutableStateOf(vm.enable3dAcceleration) }
    var nicModel by remember(vm.id) { mutableStateOf(vm.nicModel) }
    var storageController by remember(vm.id) { mutableStateOf(vm.storageController) }
    var usbController by remember(vm.id) { mutableStateOf(vm.usbController) }
    var hidDeviceMode by remember(vm.id) { mutableStateOf(vm.hidDeviceMode) }
    var cpuModel by remember(vm.id) { mutableStateOf(vm.cpuModel) }
    var nativeSpeedMode by remember(vm.id) { mutableStateOf(vm.nativeSpeedMode) }
    var tpm2Enabled by remember(vm.id) { mutableStateOf(vm.tpm2Enabled) }
    var ethernet by remember(vm.id) { mutableStateOf(vm.ethernetEnabled) }
    var portForwards by remember(vm.id) { mutableStateOf(vm.portForwardRules) }
    var tcgTbSizeMb by remember(vm.id) { mutableIntStateOf(vm.tcgTbSizeMb) }
    var diskCacheMode by remember(vm.id) { mutableStateOf(vm.diskCacheMode) }
    var diskAioMode by remember(vm.id) { mutableStateOf(vm.diskAioMode) }
    var ioThreadEnabled by remember(vm.id) { mutableStateOf(vm.ioThreadEnabled) }
    var virtioMultiQueue by remember(vm.id) { mutableStateOf(vm.virtioMultiQueue) }
    var virtioRngEnabled by remember(vm.id) { mutableStateOf(vm.virtioRngEnabled) }
    var virtioBalloonEnabled by remember(vm.id) { mutableStateOf(vm.virtioBalloonEnabled) }
    var usbXhciEnabled by remember(vm.id) { mutableStateOf(vm.usbXhciEnabled) }
    var guestAgentEnabled by remember(vm.id) { mutableStateOf(vm.guestAgentEnabled) }
    var virtioInputEnabled by remember(vm.id) { mutableStateOf(vm.virtioInputEnabled) }
    var gicVersion by remember(vm.id) { mutableIntStateOf(vm.gicVersion) }
    var rtcHostClock by remember(vm.id) { mutableStateOf(vm.rtcHostClock) }
    var pinPerformanceCores by remember(vm.id) { mutableStateOf(vm.pinPerformanceCores) }
    var fastTrimDiscard by remember(vm.id) { mutableStateOf(vm.fastTrimDiscard) }
    var ramPreallocEnabled by remember(vm.id) { mutableStateOf(vm.ramPreallocEnabled) }
    var runtimeTunerConfig by remember(vm.id) {
        mutableStateOf(
            com.ruralerides.snapvm.engine.VmRuntimeTunerStore
                .load(pointerSpeedCtx, vm.id, vm.targetGuestRefreshRateHz)
        )
    }
    var preLaunchRamBoostEnabled by remember(vm.id) {
        mutableStateOf(runtimeTunerConfig.preLaunchRamBoostEnabled)
    }
    var bootSplashOptInEnabled by remember(vm.id) {
        mutableStateOf(runtimeTunerConfig.bootSplashOptInEnabled)
    }
    var bootSplashVesaMode by remember(vm.id) {
        mutableStateOf(runtimeTunerConfig.bootSplashVesaMode)
    }
    var noHpetOnX86 by remember(vm.id) { mutableStateOf(vm.noHpetOnX86) }
    var hyperVEnlightenments by remember(vm.id) { mutableStateOf(vm.hyperVEnlightenments) }
    var cpuExtraFlags by remember(vm.id) { mutableStateOf(vm.cpuExtraFlags) }
    var customFlags by remember(vm.id) { mutableStateOf(vm.customCliFlags) }
    var l2CacheSizeMb by remember(vm.id) { mutableIntStateOf(vm.l2CacheSizeMb) }
    var autoWarmResumeEnabled by remember(vm.id) { mutableStateOf(vm.autoWarmResumeEnabled) }
    var displayRenderScale by remember(vm.id) { mutableFloatStateOf(vm.displayRenderScale) }
    var useUnixSocketVnc by remember(vm.id) { mutableStateOf(vm.useUnixSocketVnc) }
    var micPassthroughEnabled by remember(vm.id) { mutableStateOf(vm.micPassthroughEnabled) }
    var performancePreset by remember(vm.id) { mutableStateOf(vm.performancePreset) }
    var fastRdpMode by remember(vm.id) { mutableStateOf(vm.fastRdpMode) }
    var headlessNoVnc by remember(vm.id) { mutableStateOf(vm.headlessNoVnc) }
    var dxvkHudEnabled by remember(vm.id) { mutableStateOf(vm.dxvkHudEnabled) }
    var fexTsoMode by remember(vm.id) { mutableStateOf(vm.fexTsoMode) }
    var wineEsyncEnabled by remember(vm.id) { mutableStateOf(vm.wineEsyncEnabled) }
    var dexDisplayWidth by remember(vm.id) { mutableIntStateOf(vm.dexDisplayWidth) }
    var dexDisplayHeight by remember(vm.id) { mutableIntStateOf(vm.dexDisplayHeight) }
    var externalControllerMode by remember(vm.id) { mutableStateOf(vm.externalControllerMode) }
    var legacyXpAcpiMode by remember(vm.id) { mutableStateOf(vm.legacyXpAcpiMode) }
    var disableAcpi by remember(vm.id) { mutableStateOf(vm.disableAcpi) }
    // Master Upgrade + Omega + Titan + QEMU 11.1 fields
    var arm64VectorMode by remember(vm.id) { mutableStateOf(vm.arm64VectorMode) }
    var arm32CompatMode by remember(vm.id) { mutableStateOf(vm.arm64Aarch64Off) }
    var experimentalGicV5 by remember(vm.id) { mutableStateOf(vm.experimentalGicV5) }
    var useMemfdBackend by remember(vm.id) { mutableStateOf(vm.useMemfdBackend) }
    var ufsWriteBoosterEnabled by remember(vm.id) { mutableStateOf(vm.ufsWriteBoosterEnabled) }
    var ufsHidEnabled by remember(vm.id) { mutableStateOf(vm.ufsHidEnabled) }
    var nfsDiskUrl by remember(vm.id) { mutableStateOf(vm.nfsDiskUrl ?: "") }
    var nativeContextGpuEnabled by remember(vm.id) { mutableStateOf(vm.nativeContextGpuEnabled) }
    var useCustomTurnipDriver by remember(vm.id) { mutableStateOf(vm.useCustomTurnipDriver) }
    var virtualDisplayCount by remember(vm.id) { mutableIntStateOf(vm.virtualDisplayCount) }
    var remoteIsoUrl by remember(vm.id) { mutableStateOf(vm.remoteIsoUrl ?: "") }
    var remoteIsoValidationMsg by remember(vm.id) { mutableStateOf<String?>(null) }
    var unattendedIsoPath by remember(vm.id) { mutableStateOf(vm.unattendedIsoPath) }
    var cloudInitIsoPath by remember(vm.id) { mutableStateOf(vm.cloudInitIsoPath) }
    var arm64ShimPath by remember(vm.id) { mutableStateOf(vm.arm64ShimPath ?: "") }
    var bootSplashImagePath by remember(vm.id) { mutableStateOf(vm.bootSplashImagePath ?: "") }
    var networkProfile by remember(vm.id) { mutableStateOf(vm.networkProfile) }
    var adBlockDnsEnabled by remember(vm.id) { mutableStateOf(vm.adBlockDnsEnabled) }
    var pcapCaptureEnabled by remember(vm.id) { mutableStateOf(vm.pcapCaptureEnabled) }
    var rtcDriftfixSlew by remember(vm.id) { mutableStateOf(vm.rtcDriftfixSlew) }
    var dynamicMonitorQmpObject by remember(vm.id) { mutableStateOf(vm.dynamicMonitorQmpObject) }
    var vmcoreinfoEnabled by remember(vm.id) { mutableStateOf(vm.vmcoreinfoEnabled) }
    var autoCheckpointOnBoot by remember(vm.id) { mutableStateOf(vm.autoCheckpointOnBoot) }
    var vmFolderTag by remember(vm.id) { mutableStateOf(vm.vmFolderTag) }
    var startupChimeId by remember(vm.id) { mutableStateOf(vm.startupChimeId) }
    var biometricLocked by remember(vm.id) { mutableStateOf(vm.biometricLocked) }
    var scheduleEnabled by remember(vm.id) { mutableStateOf(vm.scheduleEnabled) }
    var scheduleStartHour by remember(vm.id) { mutableIntStateOf(vm.scheduledBootHour) }
    var scheduleStopHour by remember(vm.id) { mutableIntStateOf(vm.scheduledStopHour) }
    var scheduleChargerOnly by remember(vm.id) { mutableStateOf(vm.chargerOnlyMode) }
    var pinnedForWidget by remember(vm.id) { mutableStateOf(vm.pinnedForWidget) }
    var highPriorityEmulation by remember(vm.id) { mutableStateOf(vm.highPriorityEmulation) }
    var snapQgeAhbEnabled by remember(vm.id) { mutableStateOf(vm.snapQgeAhbEnabled) }
    var showWindowsUnattendedDialog by remember { mutableStateOf(false) }
    var showLinuxCloudInitDialog by remember { mutableStateOf(false) }

    LaunchedEffect(
        vm.driverIsoUri,
        vm.primaryImageUri,
        vm.architecture,
        vm.bootloaderMode,
        vm.storageController,
        vm.cpuModel,
        vm.vgaCard,
        vm.nicModel,
        vm.audioDevice,
        vm.usbController,
        vm.ramLimitMb,
        vm.cpuCores,
        vm.hyperVEnlightenments,
        vm.tpm2Enabled,
        vm.legacyXpAcpiMode,
        vm.disableAcpi
    ) {
        engineType = vm.engineType
        architecture = vm.architecture
        displayBackend = vm.displayBackend
        gpuAccelMode = vm.gpuAccelMode
        vulkanIcdMode = vm.vulkanIcdMode
        displayResolution = vm.displayResolution
        virgl = vm.virglOpenGlEs
        turnipZink = vm.turnipZinkEnabled
        cores = vm.cpuCores.toFloat().coerceIn(1f, maxCores.toFloat())
        ramMb = vm.ramLimitMb.toFloat().coerceIn(256f, maxRamMb.toFloat())
        useKvm = vm.useKvmIfAvailable
        vGpu = vm.vGpuEnabled
        bootloaderMode = vm.bootloaderMode
        bootOrder = vm.bootOrder
        bootMenuEnabled = vm.bootMenuEnabled
        audioBackend = if (vm.audioBackend.lowercase() in QemuCommandBuilder.SUPPORTED_QEMU_AUDIO_BACKENDS) vm.audioBackend else "android_live"
        audioDevice = vm.audioDevice
        vgaCard = vm.vgaCard
        vramMb = vm.vramMb
        enable3dAcceleration = vm.enable3dAcceleration
        nicModel = vm.nicModel
        storageController = vm.storageController
        usbController = vm.usbController
        hidDeviceMode = vm.hidDeviceMode
        cpuModel = vm.cpuModel
        nativeSpeedMode = vm.nativeSpeedMode
        tpm2Enabled = vm.tpm2Enabled
        tcgTbSizeMb = vm.tcgTbSizeMb
        diskCacheMode = vm.diskCacheMode
        diskAioMode = vm.diskAioMode
        ioThreadEnabled = vm.ioThreadEnabled
        virtioMultiQueue = vm.virtioMultiQueue
        virtioRngEnabled = vm.virtioRngEnabled
        virtioBalloonEnabled = vm.virtioBalloonEnabled
        usbXhciEnabled = vm.usbXhciEnabled
        guestAgentEnabled = vm.guestAgentEnabled
        virtioInputEnabled = vm.virtioInputEnabled
        gicVersion = vm.gicVersion
        rtcHostClock = vm.rtcHostClock
        pinPerformanceCores = vm.pinPerformanceCores
        fastTrimDiscard = vm.fastTrimDiscard
        ramPreallocEnabled = vm.ramPreallocEnabled
        noHpetOnX86 = vm.noHpetOnX86
        hyperVEnlightenments = vm.hyperVEnlightenments
        cpuExtraFlags = vm.cpuExtraFlags
        customFlags = vm.customCliFlags
        l2CacheSizeMb = vm.l2CacheSizeMb
        autoWarmResumeEnabled = vm.autoWarmResumeEnabled
        displayRenderScale = vm.displayRenderScale
        useUnixSocketVnc = vm.useUnixSocketVnc
        micPassthroughEnabled = vm.micPassthroughEnabled
        performancePreset = vm.performancePreset
        fastRdpMode = vm.fastRdpMode
        headlessNoVnc = vm.headlessNoVnc
        dxvkHudEnabled = vm.dxvkHudEnabled
        fexTsoMode = vm.fexTsoMode
        wineEsyncEnabled = vm.wineEsyncEnabled
        dexDisplayWidth = vm.dexDisplayWidth
        dexDisplayHeight = vm.dexDisplayHeight
        externalControllerMode = vm.externalControllerMode
        legacyXpAcpiMode = vm.legacyXpAcpiMode
        disableAcpi = vm.disableAcpi
    }

    val editSheetContext = androidx.compose.ui.platform.LocalContext.current
    var editBinaryProbeTick by remember { mutableIntStateOf(0) }
    var editBinaryImportMessage by remember { mutableStateOf<String?>(null) }
    val editBinaryImportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val res = com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.importEngineBinaryFromUri(
                context = editSheetContext,
                engineType = engineType,
                uri = uri
            )
            editBinaryImportMessage = res.fold(
                onSuccess = { f ->
                    editBinaryProbeTick++
                    "Imported ${f.name} (${f.length() / 1024} KB) into filesDir/engines/"
                },
                onFailure = { e -> "Import failed: ${e.message}" }
            )
        }
    }
    val editBiosImportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            try {
                val biosDir = java.io.File(editSheetContext.filesDir, "bios").apply { mkdirs() }
                val rawName = runCatching {
                    editSheetContext.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull()?.ifBlank { null } ?: "custom_bios_${vm.id}.rom"
                val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val destFile = java.io.File(biosDir, "vm_${vm.id}_$safeName")
                editSheetContext.contentResolver.openInputStream(uri)?.use { input ->
                    destFile.outputStream().use { output -> input.copyTo(output) }
                }
                if (destFile.exists() && destFile.length() > 0L) {
                    customBiosUri = destFile.absolutePath
                    customBiosName = safeName
                    biosFirmwareOption = "CUSTOM_SAF"
                    customBiosStatusMsg = "Imported BIOS ROM: $safeName (${destFile.length() / 1024} KB)"
                } else {
                    customBiosStatusMsg = "BIOS import failed: empty file"
                }
            } catch (e: Exception) {
                customBiosStatusMsg = "BIOS import failed: ${e.message}"
            }
        }
    }
    val editNativeLibDir = preFlight.nativeLibraryDir.ifBlank {
        editSheetContext.applicationInfo?.nativeLibraryDir.orEmpty()
    }
    val isEditEngineStandaloneInstalled = remember(engineType, editNativeLibDir, editBinaryProbeTick) {
        com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.isEngineBinaryInstalled(
            nativeLibraryDir = editNativeLibDir,
            filesDir = editSheetContext.filesDir,
            engineType = engineType
        )
    }
    val isEditEngineLaunchReady = remember(engineType, editNativeLibDir, editBinaryProbeTick) {
        com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.isLaunchReady(
            nativeLibraryDir = editNativeLibDir,
            filesDir = editSheetContext.filesDir,
            engineType = engineType
        )
    }
    val isEditEngineBundledBridge = remember(engineType, isEditEngineStandaloneInstalled, isEditEngineLaunchReady) {
        com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.requiresStandaloneBinaryCheck(engineType) &&
            !isEditEngineStandaloneInstalled &&
            isEditEngineLaunchReady
    }
    val isEditEngineBinaryMissing = remember(engineType, isEditEngineLaunchReady) {
        com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.requiresStandaloneBinaryCheck(engineType) &&
            !isEditEngineLaunchReady
    }

    fun buildUpdatedVm(): VirtualMachineEntity = vm.copy(
        engineType = engineType,
        architecture = architecture,
        displayBackend = displayBackend,
        targetGuestRefreshRateHz = targetGuestRefreshRateHz,
        gpuAccelMode = gpuAccelMode,
        vulkanIcdMode = vulkanIcdMode,
        displayResolution = displayResolution,
        virglOpenGlEs = virgl,
        turnipZinkEnabled = turnipZink,
        cpuCores = cores.roundToInt(),
        ramLimitMb = ramMb.roundToInt(),
        useKvmIfAvailable = useKvm,
        vGpuEnabled = vGpu,
        bootloaderMode = bootloaderMode,
        biosFirmwareOption = biosFirmwareOption,
        uefiBiosUri = customBiosUri,
        uefiBiosName = customBiosName,
        bootOrder = bootOrder,
        bootMenuEnabled = bootMenuEnabled,
        audioBackend = audioBackend,
        audioDevice = audioDevice,
        vgaCard = vgaCard,
        vramMb = vramMb,
        enable3dAcceleration = enable3dAcceleration,
        nicModel = nicModel,
        storageController = storageController,
        usbController = usbController,
        hidDeviceMode = hidDeviceMode,
        cpuModel = cpuModel,
        nativeSpeedMode = nativeSpeedMode,
        tpm2Enabled = tpm2Enabled,
        ethernetEnabled = ethernet,
        portForwardRules = portForwards,
        tcgTbSizeMb = tcgTbSizeMb,
        diskCacheMode = diskCacheMode,
        diskAioMode = diskAioMode,
        ioThreadEnabled = ioThreadEnabled,
        virtioMultiQueue = virtioMultiQueue,
        virtioRngEnabled = virtioRngEnabled,
        virtioBalloonEnabled = virtioBalloonEnabled,
        usbXhciEnabled = usbXhciEnabled,
        guestAgentEnabled = guestAgentEnabled,
        virtioInputEnabled = virtioInputEnabled,
        gicVersion = gicVersion,
        rtcHostClock = rtcHostClock,
        pinPerformanceCores = pinPerformanceCores,
        fastTrimDiscard = fastTrimDiscard,
        ramPreallocEnabled = ramPreallocEnabled,
        noHpetOnX86 = noHpetOnX86,
        hyperVEnlightenments = hyperVEnlightenments,
        cpuExtraFlags = cpuExtraFlags,
        customCliFlags = customFlags,
        l2CacheSizeMb = l2CacheSizeMb,
        autoWarmResumeEnabled = autoWarmResumeEnabled,
        displayRenderScale = displayRenderScale,
        useUnixSocketVnc = useUnixSocketVnc,
        micPassthroughEnabled = micPassthroughEnabled,
        performancePreset = performancePreset,
        fastRdpMode = fastRdpMode,
        headlessNoVnc = headlessNoVnc,
        dxvkHudEnabled = dxvkHudEnabled,
        fexTsoMode = fexTsoMode,
        wineEsyncEnabled = wineEsyncEnabled,
        dexDisplayWidth = dexDisplayWidth,
        dexDisplayHeight = dexDisplayHeight,
        externalControllerMode = externalControllerMode,
        arm64VectorMode = arm64VectorMode,
        arm64Aarch64Off = arm32CompatMode,
        experimentalGicV5 = experimentalGicV5,
        useMemfdBackend = useMemfdBackend,
        ufsWriteBoosterEnabled = ufsWriteBoosterEnabled,
        ufsHidEnabled = ufsHidEnabled,
        nfsDiskUrl = nfsDiskUrl.trim().ifBlank { null },
        nativeContextGpuEnabled = nativeContextGpuEnabled,
        useCustomTurnipDriver = useCustomTurnipDriver,
        virtualDisplayCount = virtualDisplayCount,
        remoteIsoUrl = remoteIsoUrl.trim().ifBlank { null },
        unattendedIsoPath = unattendedIsoPath,
        cloudInitIsoPath = cloudInitIsoPath,
        arm64ShimPath = arm64ShimPath.trim().ifBlank { null },
        bootSplashImagePath = bootSplashImagePath.trim().ifBlank { null },
        networkProfile = networkProfile,
        adBlockDnsEnabled = adBlockDnsEnabled,
        pcapCaptureEnabled = pcapCaptureEnabled,
        rtcDriftfixSlew = rtcDriftfixSlew,
        dynamicMonitorQmpObject = dynamicMonitorQmpObject,
        vmcoreinfoEnabled = vmcoreinfoEnabled,
        autoCheckpointOnBoot = autoCheckpointOnBoot,
        vmFolderTag = vmFolderTag.trim(),
        startupChimeId = startupChimeId,
        biometricLocked = biometricLocked,
        scheduleEnabled = scheduleEnabled,
        scheduledBootHour = scheduleStartHour,
        scheduledStopHour = scheduleStopHour,
        chargerOnlyMode = scheduleChargerOnly,
        pinnedForWidget = pinnedForWidget,
        highPriorityEmulation = highPriorityEmulation,
        snapQgeAhbEnabled = snapQgeAhbEnabled,
        legacyXpAcpiMode = legacyXpAcpiMode,
        disableAcpi = disableAcpi
    )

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
                .imePadding()
                .padding(horizontal = 8.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            val maxSheetHeight = (maxHeight - 28.dp).coerceAtMost(maxHeight * 0.88f).coerceAtLeast(320.dp)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 740.dp)
                    .heightIn(max = maxSheetHeight)
                    .snapVmCardChrome(
                        tokens = tokens,
                        containerColor = tokens.surfaceColor,
                        isHighlighted = true
                    )
                    .testTag("edit_vm_dialog_surface"),
                shape = tokens.cardShape(),
                color = Color.Transparent,
                contentColor = tokens.textPrimary
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (tokens.hasHeaderBar) {
                        SnapVmWindowHeaderStrip(
                            title = "Edit Hardware • ${vm.name}",
                            subtitle = "$architecture • ${cores.roundToInt()}c / ${ramMb.roundToInt()}M",
                            tokens = tokens
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Edit ${vm.name}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$engineType • $architecture • ${cores.roundToInt()} vCPU • ${ramMb.roundToInt()}MB • $storageController",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = tokens.primaryAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = {
                                    val currentTuner = com.ruralerides.snapvm.engine.VmRuntimeTunerStore.load(
                                        pointerSpeedCtx,
                                        vm.id,
                                        vm.targetGuestRefreshRateHz
                                    )
                                    com.ruralerides.snapvm.engine.VmRuntimeTunerStore.save(
                                        pointerSpeedCtx,
                                        vm.id,
                                        currentTuner.copy(
                                            preLaunchRamBoostEnabled = preLaunchRamBoostEnabled,
                                            bootSplashOptInEnabled = bootSplashOptInEnabled,
                                            bootSplashVesaMode = bootSplashVesaMode
                                        )
                                    )
                                    onSave(buildUpdatedVm())
                                },
                                colors = snapVmPrimaryButtonColors(tokens),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                shape = tokens.buttonShape(),
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("edit_vm_top_save_button")
                            ) {
                                Text("Save", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("close_edit_vm_sheet_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close edit VM dialog",
                                    tint = tokens.textSecondary
                                )
                            }
                        }

                        // 10 Hardware Tabs with Chevron Nudges + LazyRow Swipe
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    tabScope.launch { tabListState.animateScrollBy(-240f) }
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ChevronLeft,
                                    contentDescription = "Scroll tabs left",
                                    tint = tokens.textSecondary
                                )
                            }
                            LazyRow(
                                state = tabListState,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                contentPadding = PaddingValues(vertical = 2.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                itemsIndexed(EDIT_VM_CATEGORIES) { idx, tab ->
                                    val selected = activeCategory == idx
                                    FilterChip(
                                        selected = selected,
                                        onClick = { activeCategory = idx },
                                        leadingIcon = {
                                            Icon(tab.icon, contentDescription = null, modifier = Modifier.size(16.dp))
                                        },
                                        label = {
                                            Text(
                                                tab.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        },
                                        colors = snapVmFilterChipColors(tokens),
                                        border = snapVmFilterChipBorder(tokens, selected),
                                        shape = tokens.buttonShape(),
                                        modifier = Modifier.testTag(tab.tag)
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    tabScope.launch { tabListState.animateScrollBy(240f) }
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = "Scroll tabs right",
                                    tint = tokens.textSecondary
                                )
                            }
                        }

                        HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.55f))

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            when (activeCategory) {
                                // TAB 1: OS & MEDIA
                                0 -> {
                                    CategorySectionCard("Boot & Installer ISO Media (CD-ROM cdrom0)", Icons.Default.Album, accentSecondary = true) {
                                        Text(
                                            text = vm.driverIsoName?.ifBlank { null } ?: "No ISO mounted — pick a Windows/Linux .iso to boot installer",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (!vm.driverIsoName.isNullOrBlank()) tokens.textPrimary else tokens.textSecondary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!vm.driverIsoName.isNullOrBlank()) {
                                            Text(
                                                text = "Hardware: $architecture • $cpuModel • $bootloaderMode • $storageController • $vgaCard • $nicModel • ${cores.roundToInt()}c/${ramMb.roundToInt()}MB",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.secondaryAccent,
                                                modifier = Modifier.testTag("edit_vm_iso_hardware_summary")
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            FilledTonalButton(
                                                onClick = { onMountIsoClick(vm) },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("edit_vm_mount_iso_button")
                                            ) {
                                                Icon(Icons.Default.Album, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    if (vm.driverIsoName.isNullOrBlank()) "Mount ISO" else "Change ISO",
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    softWrap = false
                                                )
                                            }
                                            if (!vm.driverIsoName.isNullOrBlank()) {
                                                OutlinedButton(
                                                    onClick = { onEjectIsoClick(vm) },
                                                    shape = tokens.buttonShape(),
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                                    modifier = Modifier.testTag("edit_vm_eject_iso_button")
                                                ) {
                                                    Icon(Icons.Default.Close, contentDescription = "Eject ISO", modifier = Modifier.size(16.dp))
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("Eject", maxLines = 1, softWrap = false)
                                                }
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            FilledTonalButton(
                                                onClick = { onMountDriversIsoClick(vm) },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("edit_vm_mount_drivers_iso_button")
                                            ) {
                                                Icon(Icons.Default.Storage, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text("Drivers ISO", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                            OutlinedButton(
                                                onClick = { onMountVirtioDriversClick(vm) },
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("edit_vm_virtio_drivers_button")
                                            ) {
                                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("VirtIO ISO", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                        }
                                        val isVmvgaWin = vm.osFamily.contains("Windows", ignoreCase = true) &&
                                            vgaCard == com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK
                                        val customDriverLabel = vm.customDriverIsoName?.takeIf { it.isNotBlank() }
                                            ?: if (isVmvgaWin && !globalDefaultCustomDriverIsoName.isNullOrBlank()) {
                                                "$globalDefaultCustomDriverIsoName (Global VMVGA default)"
                                            } else {
                                                "None attached (mounts alongside cdrom0)"
                                            }
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(tokens.nestedPanelShape())
                                                .background(tokens.surfaceColor)
                                                .border(1.dp, tokens.borderColor, tokens.nestedPanelShape())
                                                .padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = "Custom Extracted Driver ISO (cdrom1)",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = tokens.textPrimary
                                            )
                                            Text(
                                                text = customDriverLabel,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = tokens.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.testTag("edit_vm_custom_driver_iso_label")
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                FilledTonalButton(
                                                    onClick = { onMountCustomDriverIsoClick(vm) },
                                                    colors = snapVmTonalButtonColors(tokens),
                                                    shape = tokens.buttonShape(),
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .testTag("edit_vm_mount_custom_driver_iso_button")
                                                ) {
                                                    Icon(Icons.Default.Album, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        if (vm.customDriverIsoName.isNullOrBlank()) "Mount Driver ISO" else "Swap Driver ISO",
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        softWrap = false
                                                    )
                                                }
                                                if (!vm.customDriverIsoName.isNullOrBlank()) {
                                                    OutlinedButton(
                                                        onClick = { onEjectCustomDriverIsoClick(vm) },
                                                        shape = tokens.buttonShape(),
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                                        modifier = Modifier.testTag("edit_vm_eject_custom_driver_iso_button")
                                                    ) {
                                                        Icon(Icons.Default.Close, contentDescription = "Eject Custom Driver ISO", modifier = Modifier.size(16.dp))
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text("Eject", maxLines = 1, softWrap = false)
                                                    }
                                                }
                                            }
                                            Text(
                                                text = "Cached in files/driver_isos/. SETUP_AERO.CMD auto-scans D:-Z: via pnputil -i -a (never runs VMware hypervisor setup). Win7 VirtIO: virtio-win-0.1.173-9.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.textSecondary
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(
                                                onClick = { showWindowsUnattendedDialog = true },
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier.weight(1f).testTag("edit_vm_windows_unattended_btn")
                                            ) {
                                                Text(
                                                    if (unattendedIsoPath != null) "Win Unattend ✓" else "Win Unattended ISO",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = { showLinuxCloudInitDialog = true },
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier.weight(1f).testTag("edit_vm_linux_cloudinit_btn")
                                            ) {
                                                Text(
                                                    if (cloudInitIsoPath != null) "Cloud-Init ✓" else "Linux Cloud-Init",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }

                                        HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))
                                        Text("Remote HTTP/HTTPS ISO Streaming (No Download Needed):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            OutlinedTextField(
                                                value = remoteIsoUrl,
                                                onValueChange = {
                                                    remoteIsoUrl = it
                                                    remoteIsoValidationMsg = null
                                                },
                                                label = { Text("https://.../live.iso") },
                                                singleLine = true,
                                                modifier = Modifier.weight(1f).testTag("edit_vm_remote_iso_url")
                                            )
                                            OutlinedButton(
                                                onClick = {
                                                    val validUrl = RemoteHttpIsoValidator.isValidHttpOrHttpsUrl(remoteIsoUrl)
                                                    remoteIsoValidationMsg = if (!validUrl) {
                                                        "Enter a valid http:// or https:// ISO URL"
                                                    } else {
                                                        "Valid URL • QEMU curl spec ready (requires libcurl in QEMU binary)"
                                                    }
                                                },
                                                shape = tokens.buttonShape(),
                                                modifier = Modifier.testTag("edit_vm_validate_remote_iso_btn")
                                            ) {
                                                Text("Check", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                        remoteIsoValidationMsg?.let { msg ->
                                            Text(msg, style = MaterialTheme.typography.labelSmall, color = tokens.primaryAccent)
                                        }
                                    }

                                    CategorySectionCard("Organization, Chime, Vault & Smart Automation", Icons.Default.Tune) {
                                        OutlinedTextField(
                                            value = vmFolderTag,
                                            onValueChange = { vmFolderTag = it },
                                            label = { Text("Folder / Tag (e.g. Work, Gaming, Linux Lab)") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth().testTag("edit_vm_folder_tag_input")
                                        )
                                        Text("Retro Boot Startup Chime:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            VmStartupChime.entries.forEach { chime ->
                                                val sel = startupChimeId == chime.id
                                                FilterChip(
                                                    selected = sel,
                                                    onClick = { startupChimeId = chime.id },
                                                    label = { Text(chime.label, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, sel),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }
                                        ToggleRow("Auto-Checkpoint Before Boot", autoCheckpointOnBoot) { autoCheckpointOnBoot = it }
                                        ToggleRow("Biometric / Face Vault Lock", biometricLocked) { biometricLocked = it }
                                        ToggleRow("Pin to SnapVM Home Widget", pinnedForWidget) { pinnedForWidget = it }
                                        ToggleRow("Auto-Start / Stop Daily Schedule", scheduleEnabled) { scheduleEnabled = it }
                                        if (scheduleEnabled) {
                                            ToggleRow("Only Run Schedule When Plugged Into Charger", scheduleChargerOnly) { scheduleChargerOnly = it }
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedButton(
                                                    onClick = { scheduleStartHour = (scheduleStartHour + 1) % 24 },
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.weight(1f)
                                                ) { Text("Start: ${String.format("%02d:00", scheduleStartHour)}", style = MaterialTheme.typography.labelSmall) }
                                                OutlinedButton(
                                                    onClick = { scheduleStopHour = (scheduleStopHour + 1) % 24 },
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.weight(1f)
                                                ) { Text("Stop: ${String.format("%02d:00", scheduleStopHour)}", style = MaterialTheme.typography.labelSmall) }
                                            }
                                        }
                                    }

                                    CategorySectionCard("Engine & Target Architecture", Icons.Default.Memory) {
                                        FilledTonalButton(
                                            onClick = {
                                                onRecommendHardware(vm.osFamily, architecture)?.let { (recCores, recRam, _) ->
                                                    cores = recCores.toFloat().coerceIn(1f, maxCores.toFloat())
                                                    ramMb = recRam.toFloat().coerceIn(256f, maxRamMb.toFloat())
                                                }
                                            },
                                            colors = snapVmTonalButtonColors(tokens),
                                            shape = tokens.buttonShape(),
                                            modifier = Modifier.fillMaxWidth().testTag("edit_vm_auto_recommend_hw_btn")
                                        ) {
                                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Auto-Recommend Optimal vCPU & RAM for This Phone", style = MaterialTheme.typography.labelSmall)
                                        }
                                        Text("Virtualization Engine (Real QEMU 11.1.4 + SnapUEFI / SnapBIOS):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            listOf(
                                                VirtualizationEngineType.QEMU to "QEMU 11.1.4 (Real SnapUEFI / SnapBIOS)",
                                                VirtualizationEngineType.UTM to "UTM (QEMU + SPICE / .utm)",
                                                VirtualizationEngineType.SNAPCORE to "SnapCore Hyper-Engine (QEMU Bridge)",
                                                VirtualizationEngineType.PROOT_LINUX to "Native PRoot Linux",
                                                VirtualizationEngineType.FEX_WINE_DXVK to "FEX-Emu + Wine DXVK",
                                                VirtualizationEngineType.BOX64_FEX to "Box64 / FEX",
                                                VirtualizationEngineType.SHEEPSHAVER to "SheepShaver (PPC)",
                                                VirtualizationEngineType.BOCHS to "Bochs",
                                                VirtualizationEngineType.EIGHTY_SIX_BOX to "86Box",
                                                VirtualizationEngineType.PCEM to "PCem",
                                                VirtualizationEngineType.DOSBOX_X to "DOSBox-X",
                                                VirtualizationEngineType.TINYEMU to "TinyEMU"
                                            ).forEach { (eng, label) ->
                                                val selected = engineType == eng
                                                val missingBadge = remember(eng, editNativeLibDir, editBinaryProbeTick) {
                                                    com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.badgeLabelForEngine(
                                                        nativeLibraryDir = editNativeLibDir,
                                                        filesDir = editSheetContext.filesDir,
                                                        engineType = eng
                                                    )
                                                }
                                                val chipText = if (missingBadge != null) "$label • $missingBadge" else label
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = {
                                                        engineType = eng
                                                        when (eng) {
                                                            VirtualizationEngineType.PROOT_LINUX -> architecture = QemuCommandBuilder.ARCH_AARCH64
                                                            VirtualizationEngineType.FEX_WINE_DXVK -> {
                                                                architecture = QemuCommandBuilder.ARCH_X86_64
                                                                dxvkHudEnabled = true
                                                            }
                                                            VirtualizationEngineType.SHEEPSHAVER -> architecture = "ppc"
                                                        }
                                                    },
                                                    label = { Text(chipText, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }
                                        val editAvfLiveCap = remember(editBinaryProbeTick) {
                                            com.ruralerides.snapvm.engine.AvfVirtualMachineRunner.probeAvfCapabilities(editSheetContext)
                                        }
                                        Text("Hardware Hypervisors (AVF / pKVM / Wireless ADB + QEMU 11.1.4 Bridge):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            listOf(
                                                VirtualizationEngineType.AVF_CROSVM to "AVF / pKVM (crosvm)",
                                                VirtualizationEngineType.AVF_MICRODROID_EL2 to "AVF Microdroid EL2",
                                                VirtualizationEngineType.AVF_FERROCHROME to "AVF Ferrochrome",
                                                VirtualizationEngineType.GUNYAH to "Qualcomm Gunyah",
                                                VirtualizationEngineType.LKVM to "lkvm KVMtool",
                                                VirtualizationEngineType.CLOUD_HYPERVISOR to "Cloud Hypervisor",
                                                VirtualizationEngineType.FIRECRACKER to "AWS Firecracker"
                                            ).forEach { (eng, label) ->
                                                val selected = engineType == eng
                                                val badge = remember(eng, editNativeLibDir, editBinaryProbeTick, editAvfLiveCap) {
                                                    if (eng in setOf(
                                                            VirtualizationEngineType.AVF_CROSVM,
                                                            VirtualizationEngineType.AVF_MICRODROID_EL2,
                                                            VirtualizationEngineType.AVF_FERROCHROME,
                                                            VirtualizationEngineType.GUNYAH
                                                        )
                                                    ) {
                                                        editAvfLiveCap.shortChipBadgeForEngine(eng)
                                                    } else {
                                                        com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.badgeLabelForEngine(
                                                            nativeLibraryDir = editNativeLibDir,
                                                            filesDir = editSheetContext.filesDir,
                                                            engineType = eng
                                                        )
                                                    }
                                                }
                                                val chipText = if (badge != null) "$label • $badge" else label
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = {
                                                        engineType = eng
                                                        if (eng in setOf(
                                                                VirtualizationEngineType.AVF_CROSVM,
                                                                VirtualizationEngineType.AVF_MICRODROID_EL2,
                                                                VirtualizationEngineType.AVF_FERROCHROME,
                                                                VirtualizationEngineType.GUNYAH,
                                                                VirtualizationEngineType.LKVM
                                                            )
                                                        ) {
                                                            architecture = QemuCommandBuilder.ARCH_AARCH64
                                                        }
                                                    },
                                                    label = { Text(chipText, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }
                                        if (isEditEngineBundledBridge) {
                                            val expectedBin = com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.binaryFileNameForEngine(engineType) ?: "libengine.so"
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(tokens.nestedPanelShape())
                                                    .background(tokens.primaryAccent.copy(alpha = 0.12f))
                                                    .border(1.dp, tokens.primaryAccent.copy(alpha = 0.45f), tokens.nestedPanelShape())
                                                    .padding(10.dp)
                                                    .testTag("edit_vm_bundled_bridge_banner"),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = "Bundled via QEMU 11.1.4 Bridge — Ready to Launch",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = tokens.primaryAccent
                                                )
                                                Text(
                                                    text = "Generates the native $engineType config and runs directly on SnapVM's bundled 16 KB-aligned QEMU 11.1.4 runtime. Optionally import a standalone $expectedBin ARM64 ELF below.",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = tokens.textPrimary
                                                )
                                                OutlinedButton(
                                                    onClick = { editBinaryImportLauncher.launch("*/*") },
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_vm_import_engine_binary_btn")
                                                ) {
                                                    Text("Import Standalone $expectedBin (Optional)", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        } else if (isEditEngineBinaryMissing) {
                                            val expectedBin = com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.binaryFileNameForEngine(engineType) ?: "libengine.so"
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(tokens.nestedPanelShape())
                                                    .background(Color(0xFFEF4444).copy(alpha = 0.14f))
                                                    .border(1.dp, Color(0xFFEF4444).copy(alpha = 0.55f), tokens.nestedPanelShape())
                                                    .padding(10.dp)
                                                    .testTag("edit_vm_binary_not_bundled_banner"),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = "Binary Not Bundled: $expectedBin not found in nativeLibraryDir or filesDir/engines",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFFEF4444)
                                                )
                                                Text(
                                                    text = "Direct launch is disabled until $expectedBin (ARM64 ELF) is imported, or switch back to QEMU 11.1.4 (Default TCG).",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = tokens.textPrimary
                                                )
                                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    OutlinedButton(
                                                        onClick = { editBinaryImportLauncher.launch("*/*") },
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier.testTag("edit_vm_import_engine_binary_btn")
                                                    ) {
                                                        Text("Import $expectedBin", style = MaterialTheme.typography.labelSmall)
                                                    }
                                                    FilledTonalButton(
                                                        onClick = { engineType = VirtualizationEngineType.QEMU },
                                                        colors = snapVmTonalButtonColors(tokens),
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier.testTag("edit_vm_use_default_qemu_btn")
                                                    ) {
                                                        Text("Use Default QEMU 11.1.4 (TCG)", style = MaterialTheme.typography.labelSmall)
                                                    }
                                                }
                                            }
                                        }
                                        editBinaryImportMessage?.let { importMsg ->
                                            Text(
                                                text = importMsg,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.primaryAccent
                                            )
                                        }
                                        Text("Architecture:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            listOf(QemuCommandBuilder.ARCH_AARCH64, QemuCommandBuilder.ARCH_X86_64, QemuCommandBuilder.ARCH_I386, "ppc").forEach { arch ->
                                                val selected = architecture == arch
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = {
                                                        architecture = arch
                                                        if (arch != QemuCommandBuilder.ARCH_AARCH64 && engineType in setOf(
                                                                VirtualizationEngineType.AVF_CROSVM,
                                                                VirtualizationEngineType.AVF_MICRODROID_EL2,
                                                                VirtualizationEngineType.AVF_FERROCHROME,
                                                                VirtualizationEngineType.GUNYAH
                                                            )
                                                        ) {
                                                            engineType = VirtualizationEngineType.QEMU
                                                        }
                                                        bootloaderMode = QemuCommandBuilder.coerceOptionForArch(bootloaderMode, QemuCommandBuilder.bootloaderOptionsForArch(arch))
                                                        cpuModel = QemuCommandBuilder.coerceOptionForArch(cpuModel, QemuCommandBuilder.cpuModelOptionsForArch(arch))
                                                        vgaCard = QemuCommandBuilder.coerceOptionForArch(vgaCard, QemuCommandBuilder.vgaCardOptionsForArch(arch))
                                                        audioDevice = QemuCommandBuilder.coerceOptionForArch(audioDevice, QemuCommandBuilder.soundCardOptionsForArch(arch))
                                                        storageController = QemuCommandBuilder.coerceOptionForArch(storageController, QemuCommandBuilder.storageControllerOptionsForArch(arch))
                                                        nicModel = QemuCommandBuilder.coerceOptionForArch(nicModel, QemuCommandBuilder.nicModelOptionsForArch(arch))
                                                        usbController = QemuCommandBuilder.coerceOptionForArch(usbController, QemuCommandBuilder.usbControllerOptionsForArch(arch))
                                                        hidDeviceMode = QemuCommandBuilder.coerceOptionForArch(hidDeviceMode, QemuCommandBuilder.hidDeviceModeOptionsForArch(arch))
                                                    },
                                                    label = { Text(arch, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }
                                    }
                                }

                                // TAB 2: CPU
                                1 -> {
                                    CategorySectionCard("vCPU Cores & Silicon Profile ($architecture)", Icons.Default.Memory) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("-smp vCPU Cores", style = MaterialTheme.typography.labelMedium)
                                            Text("${cores.roundToInt()}", style = MaterialTheme.typography.labelLarge, color = tokens.primaryAccent, fontWeight = FontWeight.Bold)
                                        }
                                        Slider(
                                            value = cores,
                                            onValueChange = { cores = it },
                                            valueRange = 1f..maxCores.toFloat(),
                                            steps = (maxCores - 2).coerceAtLeast(0),
                                            colors = SliderDefaults.colors(
                                                thumbColor = tokens.primaryAccent,
                                                activeTrackColor = tokens.primaryAccent
                                            )
                                        )

                                        Text("CPU Model ($architecture):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.cpuModelOptionsForArch(architecture).forEach { (cpuId, lbl) ->
                                                val selected = cpuModel == cpuId
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { cpuModel = cpuId },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }
                                    }

                                    CategorySectionCard("Hypervisor Acceleration & CPU Flags", Icons.Default.Bolt, accentSecondary = true) {
                                        ToggleRow("Native Speed Engine (pauth-impdef + OOM Governor)", nativeSpeedMode) { nativeSpeedMode = it }
                                        ToggleRow("Use KVM (/dev/kvm: ${preFlight.kvmAccessible})", useKvm) { useKvm = it }
                                        ToggleRow("Pin QEMU to Big/Prime CPU Cores", pinPerformanceCores) { pinPerformanceCores = it }
                                        ToggleRow(
                                            label = "High-Priority Emulation (nice boost, SELinux-safe)",
                                            checked = highPriorityEmulation,
                                            testTag = "edit_vm_high_priority_toggle"
                                        ) { highPriorityEmulation = it }
                                        Text(
                                            "TCG Translation Block Cache (tb-size, Auto clamps safely to free RAM):",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.TCG_TB_SIZE_OPTIONS.forEach { (tb, lbl) ->
                                                val selected = tcgTbSizeMb == tb
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { tcgTbSizeMb = tb },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_cpu_tb_size_chip_$tb")
                                                )
                                            }
                                        }
                                        if (architecture == QemuCommandBuilder.ARCH_AARCH64) {
                                            ToggleRow("ARM64 GICv3 Interrupt Controller", gicVersion == 3) { gicVersion = if (it) 3 else 2 }
                                            ToggleRow("Experimental QEMU 11.1 GICv5 (gic-version=5)", experimentalGicV5) { experimentalGicV5 = it }
                                            ToggleRow("32-bit ARM Compatibility (aarch64=off)", arm32CompatMode) { arm32CompatMode = it }
                                            Text("ARM64 Vector Extensions (QEMU 11.1 SVE / SME FP8):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                listOf("OFF" to "Off (Fastest)", "SVE_128" to "SVE 128-bit", "SVE_256" to "SVE 256-bit", "SME_FP8" to "SME + FP8").forEach { (id, lbl) ->
                                                    val sel = arm64VectorMode == id
                                                    FilterChip(
                                                        selected = sel,
                                                        onClick = { arm64VectorMode = id },
                                                        label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, sel),
                                                        shape = tokens.buttonShape()
                                                    )
                                                }
                                            }
                                        } else {
                                            ToggleRow("Disable Legacy HPET Timer (hpet=off)", noHpetOnX86) { noHpetOnX86 = it }
                                            ToggleRow("Windows Hyper-V Enlightenments (hv-time/hv-vapic)", hyperVEnlightenments) { hyperVEnlightenments = it }
                                            ToggleRow(
                                                label = "Legacy XP / XP x64 ACPI Mode (i440FX pc + simple CPU)",
                                                checked = legacyXpAcpiMode,
                                                testTag = "edit_vm_legacy_xp_acpi_toggle"
                                            ) { enabled ->
                                                legacyXpAcpiMode = enabled
                                                if (enabled) {
                                                    if (bootloaderMode.startsWith("UEFI_") || bootloaderMode.startsWith("SNAPUEFI")) bootloaderMode = "SEABIOS_LEGACY"
                                                    if (storageController !in setOf("ide", "lsi-scsi", "am53c974")) storageController = "ide"
                                                    if (vgaCard !in setOf("std", "cirrus-vga", "vmware-svga")) vgaCard = "std"
                                                    if (nicModel !in setOf("rtl8139", "ne2k_pci", "pcnet")) nicModel = "rtl8139"
                                                    if (audioDevice != "sb16") audioDevice = "AC97"
                                                    usbController = "piix3-usb-uhci"
                                                    if (cpuModel == "AUTO_FAST" || cpuModel == "max") cpuModel = "core2duo"
                                                    hyperVEnlightenments = false
                                                    noHpetOnX86 = true
                                                    ioThreadEnabled = false
                                                    virtioRngEnabled = false
                                                    virtioBalloonEnabled = false
                                                    tpm2Enabled = false
                                                    enable3dAcceleration = false
                                                    virgl = false
                                                }
                                            }
                                            ToggleRow(
                                                label = "Disable ACPI (-no-acpi, fixes XP BSOD 0x000000A5)",
                                                checked = disableAcpi,
                                                testTag = "edit_vm_disable_acpi_toggle"
                                            ) { enabled ->
                                                disableAcpi = enabled
                                                if (enabled) {
                                                    legacyXpAcpiMode = true
                                                    if (bootloaderMode.startsWith("UEFI_") || bootloaderMode.startsWith("SNAPUEFI")) bootloaderMode = "SEABIOS_LEGACY"
                                                    if (storageController !in setOf("ide", "lsi-scsi", "am53c974")) storageController = "ide"
                                                    if (vgaCard !in setOf("std", "cirrus-vga", "vmware-svga")) vgaCard = "std"
                                                    hyperVEnlightenments = false
                                                    noHpetOnX86 = true
                                                    ioThreadEnabled = false
                                                    virtioRngEnabled = false
                                                    virtioBalloonEnabled = false
                                                    tpm2Enabled = false
                                                }
                                            }
                                        }
                                        OutlinedTextField(
                                            value = cpuExtraFlags,
                                            onValueChange = { cpuExtraFlags = it },
                                            label = { Text("CPU Flags (e.g. pmu=off)") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }

                                // TAB 3: MEMORY & SPEED
                                2 -> {
                                    CategorySectionCard("Guest Memory (-m) & Preallocation", Icons.Default.Speed) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("-m Memory (MB)", style = MaterialTheme.typography.labelMedium)
                                            Text("${ramMb.roundToInt()}M", style = MaterialTheme.typography.labelLarge, color = tokens.secondaryAccent, fontWeight = FontWeight.Bold)
                                        }
                                        Slider(
                                            value = ramMb,
                                            onValueChange = { ramMb = (it / 256f).roundToInt() * 256f },
                                            valueRange = 256f..maxRamMb.toFloat(),
                                            colors = SliderDefaults.colors(
                                                thumbColor = tokens.secondaryAccent,
                                                activeTrackColor = tokens.secondaryAccent
                                            )
                                        )
                                        ToggleRow(
                                            label = "Pre-Launch RAM Boost (Safe Cache Trim)",
                                            checked = preLaunchRamBoostEnabled,
                                            testTag = "edit_pre_launch_ram_boost_toggle"
                                        ) { preLaunchRamBoostEnabled = it }
                                        Text(
                                            text = "Trims safe non-system background caches & UI heap pages before launch so more host RAM is available. Never touches SystemUI, keyboard, launcher, or Android OS services.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary
                                        )
                                        ToggleRow("Memory Backend Memfd (Lazy Paging — No -mem-prealloc)", useMemfdBackend) { useMemfdBackend = it }
                                        ToggleRow("VirtIO Dynamic Memory Balloon", virtioBalloonEnabled) { virtioBalloonEnabled = it }
                                    }

                                    CategorySectionCard("JIT Translation Cache, Clock & Entropy", Icons.Default.Bolt, accentSecondary = true) {
                                        Text("MTTCG JIT Translation Cache (tb-size):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.TCG_TB_SIZE_OPTIONS.forEach { (tb, lbl) ->
                                                val selected = tcgTbSizeMb == tb
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { tcgTbSizeMb = tb },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_tb_size_chip_$tb")
                                                )
                                            }
                                        }
                                        ToggleRow("VirtIO-RNG Entropy Accelerator", virtioRngEnabled) { virtioRngEnabled = it }
                                        ToggleRow("Host-Synchronized RTC Clock", rtcHostClock) { rtcHostClock = it }
                                        ToggleRow("RTC Clock Driftfix Slew (driftfix=slew)", rtcDriftfixSlew) { rtcDriftfixSlew = it }
                                        ToggleRow("Auto Warm-Boot 3s Resume (loadvm)", autoWarmResumeEnabled) { autoWarmResumeEnabled = it }
                                        ToggleRow("Dynamic QMP Monitor Object (-object monitor-qmp)", dynamicMonitorQmpObject) { dynamicMonitorQmpObject = it }
                                        ToggleRow("Crash Dump & Panic Detector (vmcoreinfo + pvpanic-pci)", vmcoreinfoEnabled) { vmcoreinfoEnabled = it }

                                        Text("QCOW2 L2 RAM Cache (Stability Lock: writeback+threads):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            listOf(0 to "Off (Unsafe)", -1 to "Auto", 8 to "8M", 16 to "16M", 32 to "32M").forEach { (mb, lbl) ->
                                                val selected = l2CacheSizeMb == mb
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { l2CacheSizeMb = mb },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_l2_cache_chip_$mb")
                                                )
                                            }
                                        }
                                        HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))
                                        val isMinimalPerf = performancePreset == "MAX_PERF_MINIMAL"
                                        FilledTonalButton(
                                            onClick = {
                                                performancePreset = "MAX_PERF_MINIMAL"
                                                storageController = "virtio-blk"
                                                diskCacheMode = "writeback"
                                                diskAioMode = "threads"
                                                nicModel = "virtio-net-pci"
                                                usbController = "none"
                                                usbXhciEnabled = false
                                                audioDevice = "none"
                                                audioBackend = "none"
                                                virtioBalloonEnabled = false
                                                hidDeviceMode = "VIRTIO_ONLY"
                                                fastRdpMode = true
                                            },
                                            colors = snapVmTonalButtonColors(tokens),
                                            shape = tokens.buttonShape(),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 48.dp)
                                                .testTag("edit_vm_max_perf_minimal_btn")
                                        ) {
                                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                if (isMinimalPerf) "Max Performance (Minimal Hardware) Active" else "Apply Max Performance (Minimal Hardware)",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }

                                // TAB 4: STORAGE
                                3 -> {
                                    CategorySectionCard("Primary Disk Image (${vm.primaryImageFormat})", Icons.Default.Storage, accentSecondary = true) {
                                        Text(
                                            text = if (vm.primaryImageName.isNotBlank()) {
                                                "${vm.primaryImageName} (${DiskImageParser.formatSize(vm.primaryImageSizeBytes)})"
                                            } else {
                                                "No disk image attached"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = tokens.textPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        FilledTonalButton(
                                            onClick = { onMountDiskClick(vm) },
                                            colors = snapVmTonalButtonColors(tokens),
                                            shape = tokens.buttonShape(),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("edit_vm_mount_disk_button")
                                        ) {
                                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Pick Disk / ISO File", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                        }

                                        if (createdLocalDisks.isNotEmpty()) {
                                            Text(
                                                text = "Or attach a created local virtual disk:",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.textSecondary
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                createdLocalDisks.forEach { disk ->
                                                    val selected = vm.primaryImageUri == disk.uriOrPath
                                                    FilterChip(
                                                        selected = selected,
                                                        onClick = { onSelectLocalDiskClick(vm, disk) },
                                                        label = {
                                                            Text(
                                                                "${disk.displayName} (${disk.detectedFormat})",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, selected),
                                                        shape = tokens.buttonShape()
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    CategorySectionCard("Disk Controller, Cache & I/O Acceleration", Icons.Default.FolderOpen) {
                                        Text(
                                            "Disk Controller Type (SATA / NVMe / SCSI / IDE):",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.storageControllerOptionsForArch(architecture).forEach { (id, lbl) ->
                                                val selected = storageController == id
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { storageController = id },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_storage_ctrl_chip_$id")
                                                )
                                            }
                                        }

                                        Text("Disk Cache & Async I/O:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            listOf("unsafe", "writeback", "none").forEach { cm ->
                                                val selected = diskCacheMode == cm
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { diskCacheMode = cm },
                                                    label = { Text("cache=$cm", style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_cache_mode_chip_$cm")
                                                )
                                            }
                                            listOf("threads", "io_uring", "native").forEach { aio ->
                                                val selected = diskAioMode == aio
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { diskAioMode = aio },
                                                    label = { Text("aio=$aio", style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }
                                        ToggleRow("Dedicated IOThread (-object iothread,id=iothread0)", ioThreadEnabled) { ioThreadEnabled = it }
                                        ToggleRow("VirtIO Multi-Queue Block/SCSI", virtioMultiQueue) { virtioMultiQueue = it }
                                        ToggleRow("Auto-Trim / Reclaim Space (discard=unmap)", fastTrimDiscard) { fastTrimDiscard = it }
                                        if (storageController == "ufs") {
                                            ToggleRow("UFS 4.1 Write Booster (write-booster=on)", ufsWriteBoosterEnabled) { ufsWriteBoosterEnabled = it }
                                            ToggleRow("UFS 4.1 Host Initiated Defrag (hid=on)", ufsHidEnabled) { ufsHidEnabled = it }
                                        }
                                        OutlinedTextField(
                                            value = nfsDiskUrl,
                                            onValueChange = { nfsDiskUrl = it },
                                            label = { Text("Optional NFS Network Disk URL (nfs://host/path/disk.qcow2)") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth().testTag("edit_vm_nfs_url")
                                        )
                                    }
                                }

                                // TAB 5: GPU & DISPLAY
                                4 -> {
                                    com.ruralerides.snapvm.ui.components.VmQuickFixAndQuirkPanel(
                                        vmName = vm.name,
                                        tunerConfig = runtimeTunerConfig,
                                        onClearAhbQuirk = {
                                            runtimeTunerConfig = com.ruralerides.snapvm.engine.VmRuntimeTunerStore
                                                .clearAhbQuirk(pointerSpeedCtx, vm.id)
                                        },
                                        onClearVncQuirk = {
                                            runtimeTunerConfig = com.ruralerides.snapvm.engine.VmRuntimeTunerStore
                                                .clearVncQuirk(pointerSpeedCtx, vm.id)
                                        },
                                        onResetAllQuirks = {
                                            runtimeTunerConfig = com.ruralerides.snapvm.engine.VmRuntimeTunerStore
                                                .resetAutoHeal(pointerSpeedCtx, vm.id)
                                        },
                                        onSelectDisplayMode = { mode ->
                                            runtimeTunerConfig = com.ruralerides.snapvm.engine.VmRuntimeTunerStore
                                                .setDisplayPathMode(pointerSpeedCtx, vm.id, mode)
                                        },
                                        onExportDiagBundle = {
                                            val crashLines = com.ruralerides.snapvm.CrashRecoveryStore
                                                .peekLastCrashReport(pointerSpeedCtx)
                                                ?.lines()
                                                .orEmpty()
                                            com.ruralerides.snapvm.ui.components.launchSanitizedDiagBundleShare(
                                                context = pointerSpeedCtx,
                                                vm = vm,
                                                rawLaunchCommandArgs = customFlags.split(Regex("\\s+")).filter { it.isNotBlank() },
                                                recentLogLines = crashLines
                                            )
                                        },
                                        onCopyDiagSummary = {
                                            val crashLines = com.ruralerides.snapvm.CrashRecoveryStore
                                                .peekLastCrashReport(pointerSpeedCtx)
                                                ?.lines()
                                                .orEmpty()
                                            com.ruralerides.snapvm.ui.components.copyParsedDiagSummaryToClipboard(
                                                context = pointerSpeedCtx,
                                                vmName = vm.name,
                                                tunerConfig = runtimeTunerConfig,
                                                recentLogLines = crashLines
                                            )
                                        }
                                    )
                                    CategorySectionCard("Windows Real 3D GPU Profiles (Per Windows Version — No Code 43)", Icons.Default.Bolt, accentSecondary = true) {
                                        Text(
                                            text = "Pick the real hardware 3D GPU that matches your OS. Stock vmware-svga is 2D-only SVGA-II (PCI 15AD:0405, causes Code 43 with VMware WDDM vm3d). Use 'Win7/Vista Aero (VMVGA+DXVK)' for QEMU 11.2.0 VMVGA + standalone INF 8.17.03 Aero Glass (or Linux vmwgfx), or VirtIO-VGA VirGL / Vulkan Venus for VirtIO 3D.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            FilledTonalButton(
                                                onClick = {
                                                    vGpu = true
                                                    enable3dAcceleration = true
                                                    virgl = true
                                                    turnipZink = true
                                                    vgaCard = if (architecture == QemuCommandBuilder.ARCH_AARCH64) "virtio-gpu-gl-pci" else "win7-aero-virgl"
                                                    gpuAccelMode = "VIRGL_OPENGL_ES"
                                                    usbController = if (architecture == QemuCommandBuilder.ARCH_AARCH64) "qemu-xhci" else "piix3-usb-uhci"
                                                    hidDeviceMode = "USB_TABLET_KBD"
                                                    onMountDriversIsoClick(vm)
                                                },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("edit_vm_enable_win7_aero_virgl_button")
                                            ) {
                                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Win7 Real 3D (VirGL viogpu3d)", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    vGpu = true
                                                    enable3dAcceleration = true
                                                    virgl = true
                                                    turnipZink = true
                                                    vgaCard = if (architecture == QemuCommandBuilder.ARCH_AARCH64) "virtio-gpu-gl-pci" else "virtio-vga-gl"
                                                    gpuAccelMode = "VIRGL_OPENGL_ES"
                                                    onMountDriversIsoClick(vm)
                                                },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("edit_vm_enable_win10_11_virgl_button")
                                            ) {
                                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Win10/11 Real 3D (VirGL GL)", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    vGpu = true
                                                    enable3dAcceleration = true
                                                    virgl = true
                                                    turnipZink = true
                                                    vgaCard = if (architecture == QemuCommandBuilder.ARCH_AARCH64) "virtio-gpu-gl-venus" else "virtio-vga-venus"
                                                    gpuAccelMode = "VULKAN_VENUS"
                                                    onMountDriversIsoClick(vm)
                                                },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("edit_vm_enable_win10_11_venus_button")
                                            ) {
                                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Win10/11 Vulkan 3D (Venus)", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    vGpu = true
                                                    enable3dAcceleration = true
                                                    virgl = false
                                                    turnipZink = false
                                                    vgaCard = if (architecture == QemuCommandBuilder.ARCH_AARCH64) "virtio-gpu-pci" else "qxl-vga"
                                                    gpuAccelMode = "AERO_WDDM_3D"
                                                    onMountVirtioDriversClick(vm)
                                                },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("edit_vm_enable_aero_3d_svga_button")
                                            ) {
                                                Icon(Icons.Default.DisplaySettings, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Win7 Safe QXL 128MB + SoftGPU", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    vGpu = true
                                                    enable3dAcceleration = true
                                                    virgl = false
                                                    turnipZink = false
                                                    vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK
                                                    gpuAccelMode = "AERO_WDDM_3D"
                                                    displayResolution = "1280x800"
                                                    tcgTbSizeMb = maxOf(tcgTbSizeMb, 1024)
                                                    if (vm.osFamily.equals("Windows", ignoreCase = true) && architecture != QemuCommandBuilder.ARCH_AARCH64) {
                                                        bootloaderMode = "SEABIOS_LEGACY"
                                                        storageController = "ahci"
                                                        nicModel = "e1000e"
                                                        audioDevice = "ich9-intel-hda"
                                                        usbController = "piix3-usb-uhci"
                                                        hidDeviceMode = "USB_TABLET_KBD"
                                                    }
                                                },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("edit_vm_enable_vmvga_aero_dxvk_button")
                                            ) {
                                                Icon(Icons.Default.DisplaySettings, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Win7/Vista Aero (VMVGA+DXVK)", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    vGpu = true
                                                    enable3dAcceleration = true
                                                    virgl = false
                                                    turnipZink = false
                                                    vgaCard = QemuNextGenGpuAndAeroEngine.CARD_RETRO_3DFX_SOFTGPU
                                                    gpuAccelMode = "VIRTIO_2D"
                                                },
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("edit_vm_enable_retro_3dfx_button")
                                            ) {
                                                Icon(Icons.Default.DisplaySettings, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Retro 3D (3dfx / SoftGPU)", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    vGpu = true
                                                    enable3dAcceleration = false
                                                    virgl = false
                                                    turnipZink = false
                                                    vgaCard = "vmware-svga"
                                                    gpuAccelMode = "VIRTIO_2D"
                                                },
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("edit_vm_enable_xp_svga2_button")
                                            ) {
                                                Icon(Icons.Default.DisplaySettings, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Win98/XP 2D (SVGA-II XPDM)", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                        }
                                        if (vgaCard == QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK) {
                                            val vmvgaCap = remember(architecture) {
                                                QemuNextGenGpuAndAeroEngine.probeQemuNextGenCapabilities(editSheetContext, architecture)
                                            }
                                            var aeroIsoStatus by remember(vm.id) { mutableStateOf<String?>(null) }
                                            Surface(
                                                shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                                                color = if (vmvgaCap.isFullVmvgaAeroReady) {
                                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                                } else {
                                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                                                },
                                                border = androidx.compose.foundation.BorderStroke(
                                                    1.dp,
                                                    if (vmvgaCap.isFullVmvgaAeroReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("edit_vm_vmvga_status_card")
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(10.dp),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = "VMVGA Aero Status: ${vmvgaCap.vmvgaBadge}",
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                        IconButton(
                                                            onClick = { showDisplayHelpDialog = true },
                                                            modifier = Modifier
                                                                .minimumInteractiveComponentSize()
                                                                .testTag("edit_vm_vmvga_help_button")
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                                                                contentDescription = "VMVGA and display guide",
                                                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                                                            )
                                                        }
                                                    }
                                                    val liveVmvgaVram = QemuNextGenGpuAndAeroEngine.resolveEffectiveVramMb(
                                                        vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
                                                        requestedVramMb = vramMb,
                                                        isAero3dActive = true
                                                    )
                                                    Text(
                                                        text = "Standalone display INF only (DO NOT install full VMware Tools): Win7/8 = 8.17.03 · Vista = 8.16.01 · Win10/11 = 9.17.11 · XP = 12.01.08. Emits -global vmvga.vgamem_mb=$liveVmvgaVram, -global vmvga.vgpu=9/10/11, -device vmvga, and vmport=on.",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                                    )
                                                    FlowRow(
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        QemuNextGenGpuAndAeroEngine.VMVGA_VGPU_OPTIONS.forEach { (modeId, modeLabel) ->
                                                            val sel = gpuAccelMode == modeId ||
                                                                (modeId == QemuNextGenGpuAndAeroEngine.VMVGA_VGPU_MODE_AUTO &&
                                                                    !QemuNextGenGpuAndAeroEngine.isExplicitVgpuOverride(gpuAccelMode))
                                                            FilterChip(
                                                                selected = sel,
                                                                onClick = {
                                                                    gpuAccelMode = modeId
                                                                    vGpu = true
                                                                    enable3dAcceleration = true
                                                                },
                                                                label = { Text(modeLabel, style = MaterialTheme.typography.labelSmall) },
                                                                colors = snapVmFilterChipColors(tokens),
                                                                border = snapVmFilterChipBorder(tokens, sel),
                                                                shape = tokens.buttonShape(),
                                                                modifier = Modifier.testTag("edit_vm_vgpu_chip_$modeId")
                                                            )
                                                        }
                                                    }
                                                    FilledTonalButton(
                                                        onClick = {
                                                            val res = runCatching {
                                                                QemuNextGenGpuAndAeroEngine.generateAeroHelperIso(editSheetContext, "vm_${vm.id}")
                                                            }.getOrNull()
                                                            if (res != null) {
                                                                unattendedIsoPath = res.isoFile.absolutePath
                                                                aeroIsoStatus = "Attached ${res.volumeLabel} (${res.isoFile.name}) — run SETUP_AERO.CMD inside Windows."
                                                            } else {
                                                                aeroIsoStatus = "Failed to package AEROTOOLS ISO."
                                                            }
                                                        },
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier
                                                            .heightIn(min = 48.dp)
                                                            .testTag("edit_vm_generate_aerotools_iso_button")
                                                    ) {
                                                        Text("Attach AEROTOOLS Helper ISO (SETUP_AERO.CMD)")
                                                    }
                                                    if (!aeroIsoStatus.isNullOrBlank()) {
                                                        Text(
                                                            text = aeroIsoStatus.orEmpty(),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        if (vgaCard in setOf("vmware-svga", "vmware-svga-3d", "win7-aero-svga3d")) {
                                            Surface(
                                                shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = "Hardware Notice: Stock QEMU's vmware-svga only emulates 2D SVGA-II (PCI 15AD:0405, no SVGA_CAP_3D). For genuine Windows 7/Vista Aero Glass, select 'Win7/Vista Aero (VMVGA+DXVK)' (Phase 2 VMVGA build) or 'Win7 Real 3D (VirGL viogpu3d)'.",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                    modifier = Modifier.padding(10.dp)
                                                )
                                            }
                                        }
                                    }

                                    CategorySectionCard("Graphics, 3D Acceleration & Display Backend", Icons.Default.DisplaySettings) {
                                        ToggleRow("VirtIO GPU Enabled", vGpu) { vGpu = it }
                                        ToggleRow("Enable 3D Acceleration (VirGL / GL4ES / Turnip / Aero WDDM)", enable3dAcceleration) {
                                            enable3dAcceleration = it
                                            virgl = it
                                        }
                                        ToggleRow("Mesa Turnip Vulkan + Zink", turnipZink) { turnipZink = it }
                                        ToggleRow("Use Active Custom Turnip Driver (VK_ICD_FILENAMES)", useCustomTurnipDriver) { useCustomTurnipDriver = it }
                                        ToggleRow("VirtIO-GPU Native Context (QEMU 11.1)", nativeContextGpuEnabled) { nativeContextGpuEnabled = it }
                                        Text("Virtual Displays (VirtIO-GPU max_outputs):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            listOf(1 to "1 Display", 2 to "2 Displays (Dual Monitor)").forEach { (cnt, lbl) ->
                                                val sel = virtualDisplayCount == cnt
                                                FilterChip(
                                                    selected = sel,
                                                    onClick = { virtualDisplayCount = cnt },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, sel),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_virtual_displays_$cnt")
                                                )
                                            }
                                        }

                                        Text("Compatible GPUs for $architecture:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.vgaCardOptionsForArch(architecture).forEach { (cardId, lbl) ->
                                                val selected = vgaCard == cardId
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = {
                                                        vgaCard = cardId
                                                        if (cardId == QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK) {
                                                            vGpu = true
                                                            enable3dAcceleration = true
                                                            virgl = false
                                                            turnipZink = false
                                                            gpuAccelMode = "AERO_WDDM_3D"
                                                            displayResolution = "1280x800"
                                                            tcgTbSizeMb = maxOf(tcgTbSizeMb, 1024)
                                                        }
                                                    },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }

                                        VramSizeSelectorRow(
                                            vgaCard = vgaCard,
                                            selectedVramMb = vramMb,
                                            isAero3dActive = enable3dAcceleration ||
                                                gpuAccelMode == "AERO_WDDM_3D" ||
                                                QemuNextGenGpuAndAeroEngine.isExplicitVgpuOverride(gpuAccelMode),
                                            tagPrefix = "edit_vm",
                                            onSelectVramMb = { vramMb = it }
                                        )

                                        Text("Virtual GPU Pipeline:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.GPU_ACCEL_MODES.forEach { (gpuId, lbl) ->
                                                val selected = gpuAccelMode == gpuId
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = {
                                                        gpuAccelMode = gpuId
                                                        vGpu = true
                                                        virgl = gpuId != "VIRTIO_2D"
                                                        enable3dAcceleration = gpuId != "VIRTIO_2D"
                                                    },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }

                                        Text("Resolution (Standard):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.STANDARD_DISPLAY_RESOLUTIONS.forEach { res ->
                                                val selected = displayResolution == res
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { displayResolution = res },
                                                    label = { Text(res, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("vm_edit_res_$res")
                                                )
                                            }
                                        }
                                        Text("Ultrawide Resolutions (18:9 / 20:9 / 21:9 / 32:9):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.ULTRAWIDE_DISPLAY_RESOLUTIONS.forEach { (res, label) ->
                                                val selected = displayResolution == res
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { displayResolution = res },
                                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("vm_edit_uw_res_$res")
                                                )
                                            }
                                        }
                                        Text(
                                            text = "Recommended Win7 (vmvga.vgpu=9) default: 16:9/16:10 + FIT_ASPECT or STRETCH_FILL. Custom ultrawide modes depend on vm3dmp.sys — test manually with DISPLAY\\PROBE_MODES_WIN7.CMD (CDS_TEST + 15s auto-revert) and use Relaunch Safe 2D Boot (-vga std) to recover if needed.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = if (preFlight.capabilities.supportsNativeSdl) {
                                                    "Display Backend (Full QEMU SDL2 + GL Unlocked):"
                                                } else {
                                                    "Display Backend (Headless QEMU — SDL auto-hidden):"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.textSecondary,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = { showDisplayHelpDialog = true },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("edit_vm_display_help_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                                                    contentDescription = "Display and 3D guide",
                                                    tint = tokens.primaryAccent
                                                )
                                            }
                                        }
                                        if (showDisplayHelpDialog) {
                                            DisplayBackendHelpDialog(
                                                activeDisplayBackend = displayBackend,
                                                activeVgaCard = vgaCard,
                                                onDismiss = { showDisplayHelpDialog = false }
                                            )
                                        }
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.availableDisplayBackendOptions(preFlight.capabilities.supportsNativeSdl).forEach { (backend, label) ->
                                                val selected = displayBackend.equals(backend, ignoreCase = true)
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { displayBackend = backend },
                                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_display_backend_$backend")
                                                )
                                            }
                                        }
                                        ToggleRow(
                                            label = if (snapQgeAhbEnabled) {
                                                "SnapQGE 3D Direct (AHB) — Active (zero-copy GPU handoff)"
                                            } else {
                                                "SnapQGE 3D Direct (AHB) — Off (2D-memfd Safe mode)"
                                            },
                                            checked = snapQgeAhbEnabled,
                                            testTag = "edit_vm_snapqge_ahb_toggle"
                                        ) { snapQgeAhbEnabled = it }
                                        Text(
                                            "VM Refresh Rate (${targetGuestRefreshRateHz} Hz — QGE & Display Pacing):",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            com.ruralerides.snapvm.engine.SnapQgeDisplayClient.SUPPORTED_REFRESH_RATES_HZ.forEach { hz ->
                                                val sel = targetGuestRefreshRateHz == hz
                                                FilterChip(
                                                    selected = sel,
                                                    onClick = { targetGuestRefreshRateHz = hz },
                                                    label = { Text("${hz} Hz", style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, sel),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_vm_refresh_${hz}hz")
                                                )
                                            }
                                        }
                                        Text(
                                            "Pointer Speed (${String.format(java.util.Locale.US, "%.1fx", pointerSpeedPref)}):",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            listOf(0.8f, 1.0f, 1.4f, 2.0f, 2.5f).forEach { spd ->
                                                val sel = kotlin.math.abs(pointerSpeedPref - spd) < 0.08f
                                                FilterChip(
                                                    selected = sel,
                                                    onClick = {
                                                        pointerSpeedPref = spd
                                                        editSheetContext.getSharedPreferences("snapvm_studio_prefs", android.content.Context.MODE_PRIVATE)
                                                            .edit()
                                                            .putFloat("default_pointer_speed", spd)
                                                            .apply()
                                                    },
                                                    label = { Text("${String.format(java.util.Locale.US, "%.1fx", spd)}", style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, sel),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_pointer_speed_${(spd * 10).toInt()}")
                                                )
                                            }
                                        }

                                        ToggleRow("Zero-Copy AF_UNIX VNC Socket Transport", useUnixSocketVnc) { useUnixSocketVnc = it }
                                        ToggleRow("Fast RDP Mode (Auto 127.0.0.1:3389 Bridge)", fastRdpMode) { fastRdpMode = it }
                                        ToggleRow("Headless / No-VNC (-display none, Max CPU Speed)", headlessNoVnc) { enabled ->
                                            headlessNoVnc = enabled
                                            if (enabled) {
                                                fastRdpMode = true
                                                displayBackend = QemuCommandBuilder.DISPLAY_RDP
                                            }
                                        }
                                        Text("Samsung DeX / External Monitor Target:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            listOf(
                                                (1280 to 720) to "720p",
                                                (1920 to 1080) to "1080p DeX",
                                                (2560 to 1440) to "1440p QHD",
                                                (3440 to 1440) to "Ultrawide"
                                            ).forEach { (wh, lbl) ->
                                                val sel = dexDisplayWidth == wh.first && dexDisplayHeight == wh.second
                                                FilterChip(
                                                    selected = sel,
                                                    onClick = { dexDisplayWidth = wh.first; dexDisplayHeight = wh.second },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, sel),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_dex_res_${wh.first}x${wh.second}")
                                                )
                                            }
                                        }
                                        ToggleRow("Use Phone as DeX Trackpad & Controller", externalControllerMode) { externalControllerMode = it }
                                        if (engineType in setOf(
                                                VirtualizationEngineType.FEX_WINE_DXVK,
                                                VirtualizationEngineType.BOX64_FEX,
                                                VirtualizationEngineType.PROOT_LINUX
                                            ) || vm.osFamily.equals("Linux", ignoreCase = true)
                                        ) {
                                            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))
                                            Text("PC Gaming & Translation Pipeline (FEX / Wine / DXVK):", style = MaterialTheme.typography.labelSmall, color = tokens.primaryAccent)
                                            ToggleRow("DXVK HUD Overlay (FPS / Frametime / GPU)", dxvkHudEnabled) { dxvkHudEnabled = it }
                                            ToggleRow("Wine ESync / FSync Lock Acceleration", wineEsyncEnabled) { wineEsyncEnabled = it }
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                listOf("FAST" to "TSO: Fast", "PARANOID" to "TSO: Strict").forEach { (tso, lbl) ->
                                                    val sel = fexTsoMode == tso
                                                    FilterChip(
                                                        selected = sel,
                                                        onClick = { fexTsoMode = tso },
                                                        label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, sel),
                                                        shape = tokens.buttonShape()
                                                    )
                                                }
                                            }
                                        }
                                        Text("Hardware Render Scale:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            listOf(1.0f to "1.0x Native", 0.75f to "0.75x Perf").forEach { (sc, lbl) ->
                                                val selected = kotlin.math.abs(displayRenderScale - sc) < 0.05f
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { displayRenderScale = sc },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_render_scale_${if (sc < 0.9f) "075" else "100"}")
                                                )
                                            }
                                        }
                                    }
                                }

                                // TAB 6: AUDIO
                                5 -> {
                                    CategorySectionCard("Guest Audio Engine (Win7 / Win11 / Linux)", Icons.Default.VolumeUp, accentSecondary = true) {
                                        val audioEnabled = !audioDevice.equals("none", ignoreCase = true)
                                        ToggleRow(
                                            label = "Audio Output (ich9-intel-hda + hda-duplex)",
                                            checked = audioEnabled,
                                            onCheckedChange = { enabled ->
                                                if (enabled) {
                                                    audioDevice = QemuCommandBuilder.coerceOptionForArch(
                                                        "ich9-intel-hda",
                                                        QemuCommandBuilder.soundCardOptionsForArch(architecture)
                                                    )
                                                    if (audioBackend == "none") {
                                                        audioBackend = if (displayBackend.equals(QemuCommandBuilder.DISPLAY_SPICE, ignoreCase = true)) {
                                                            "spice"
                                                        } else {
                                                            "android_live"
                                                        }
                                                    }
                                                } else {
                                                    audioDevice = "none"
                                                }
                                            }
                                        )
                                        if (audioEnabled) {
                                            Text("Compatible Sound Cards ($architecture):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                QemuCommandBuilder.soundCardOptionsForArch(architecture).filter { it.first != "none" }.forEach { (id, lbl) ->
                                                    val selected = audioDevice == id
                                                    FilterChip(
                                                        selected = selected,
                                                        onClick = { audioDevice = id },
                                                        label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, selected),
                                                        shape = tokens.buttonShape()
                                                    )
                                                }
                                            }
                                            Text("Host Audio Driver (-audiodev):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                QemuCommandBuilder.AUDIO_BACKEND_OPTIONS.forEach { (ab, lbl) ->
                                                    val selected = audioBackend == ab
                                                    FilterChip(
                                                        selected = selected,
                                                        onClick = { audioBackend = ab },
                                                        label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, selected),
                                                        shape = tokens.buttonShape()
                                                    )
                                                }
                                            }
                                        }
                                        ToggleRow("Opt-in Host Microphone Bridge (16kHz PCM)", micPassthroughEnabled) { micPassthroughEnabled = it }
                                    }
                                }

                                // TAB 7: NETWORK
                                6 -> {
                                    CategorySectionCard("Network Interface & Port Forwarding ($architecture)", Icons.Default.Lan) {
                                        ToggleRow("VirtIO Net (-netdev user,id=net0)", ethernet) { ethernet = it }
                                        if (ethernet) {
                                            Text("NIC Adapter Model:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                QemuCommandBuilder.nicModelOptionsForArch(architecture).forEach { (nicId, lbl) ->
                                                    val selected = nicModel == nicId
                                                    FilterChip(
                                                        selected = selected,
                                                        onClick = { nicModel = nicId },
                                                        label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, selected),
                                                        shape = tokens.buttonShape()
                                                    )
                                                }
                                            }
                                            OutlinedTextField(
                                                value = portForwards,
                                                onValueChange = { portForwards = it },
                                                label = { Text("Host Port Forwarding (hostfwd)") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Text("1-Tap Port Forward Presets:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                listOf(
                                                    "+ RDP 3389" to "tcp::3389-:3389",
                                                    "+ SSH 22" to "tcp::2222-:22",
                                                    "+ HTTP 80" to "tcp::8080-:80"
                                                ).forEach { (lbl, rule) ->
                                                    val active = portForwards.contains(rule)
                                                    FilterChip(
                                                        selected = active,
                                                        onClick = {
                                                            val parts = portForwards.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                                                            if (active) parts.removeAll { it == rule } else parts.add(rule)
                                                            portForwards = parts.joinToString(",")
                                                        },
                                                        label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, active),
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier.testTag("edit_portfwd_preset_${rule.substringAfterLast(':')}")
                                                    )
                                                }
                                            }
                                            Text("Network Security Profile:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                listOf(
                                                    "SLIRP_NAT" to "SLIRP NAT (Internet)",
                                                    "AIR_GAPPED" to "Air-Gapped (restrict=on)",
                                                    "VM_TO_VM_LAN" to "VM-to-VM LAN (mcast)"
                                                ).forEach { (id, lbl) ->
                                                    val sel = networkProfile == id
                                                    FilterChip(
                                                        selected = sel,
                                                        onClick = { networkProfile = id },
                                                        label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, sel),
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier.testTag("edit_net_profile_$id")
                                                    )
                                                }
                                            }
                                            ToggleRow("Ad-Block & Privacy DNS Proxy", adBlockDnsEnabled) { adBlockDnsEnabled = it }
                                            ToggleRow("Capture Live Traffic to .pcap (filter-dump)", pcapCaptureEnabled) { pcapCaptureEnabled = it }
                                        }
                                    }
                                }

                                // TAB 8: USB & INPUT
                                7 -> {
                                    CategorySectionCard("USB Host Controller, HID Pointer & Guest Agent ($architecture)", Icons.Default.Usb) {
                                        Text("USB Host Controller:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.usbControllerOptionsForArch(architecture).forEach { (id, lbl) ->
                                                val selected = usbController == id
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { usbController = id; usbXhciEnabled = id != "none" },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }
                                        Text("HID Input Device Mode:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.hidDeviceModeOptionsForArch(architecture).forEach { (id, lbl) ->
                                                val selected = hidDeviceMode == id
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { hidDeviceMode = id },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }
                                        ToggleRow("VirtIO HID Keyboard/Tablet PCI", virtioInputEnabled) { virtioInputEnabled = it }
                                        ToggleRow("QEMU Guest Agent (org.qemu.guest_agent.0)", guestAgentEnabled) { guestAgentEnabled = it }
                                    }
                                }

                                // TAB 9: BIOS & TPM
                                8 -> {
                                    CategorySectionCard("BIOS / UEFI Firmware, Boot Order & Virtual TPM 2.0", Icons.Default.Security, accentSecondary = true) {
                                        Text("Bootloader Firmware ($architecture):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.bootloaderOptionsForArch(architecture).forEach { (modeId, lbl) ->
                                                val selected = bootloaderMode == modeId
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { bootloaderMode = modeId },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }

                                        Text("Boot Priority Order:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        val bootLabels = listOf(
                                            "dc" to "ISO First (dc)",
                                            "cd" to "Disk First (cd)",
                                            "c" to "Disk Only (c)",
                                            "d" to "ISO Only (d)",
                                            "ncd" to "PXE Net First (ncd)"
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            bootLabels.forEach { (order, lbl) ->
                                                val selected = bootOrder == order
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { bootOrder = order },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }
                                        ToggleRow("Enable BIOS/UEFI Boot Menu (-boot menu=on,splash-time=5000)", bootMenuEnabled) { bootMenuEnabled = it }
                                        ToggleRow("Windows 11 TPM 2.0 / RAM / SecureBoot Auto-Bypass (OEMDRV)", tpm2Enabled) { tpm2Enabled = it }
                                        if (architecture != QemuCommandBuilder.ARCH_AARCH64) {
                                            ToggleRow(
                                                label = "Legacy XP / XP x64 ACPI Mode (i440FX pc + simple CPU)",
                                                checked = legacyXpAcpiMode,
                                                testTag = "edit_vm_bios_legacy_xp_acpi_toggle"
                                            ) { enabled ->
                                                legacyXpAcpiMode = enabled
                                                if (enabled) {
                                                    if (bootloaderMode.startsWith("UEFI_") || bootloaderMode.startsWith("SNAPUEFI")) bootloaderMode = "SEABIOS_LEGACY"
                                                    if (storageController !in setOf("ide", "lsi-scsi", "am53c974")) storageController = "ide"
                                                    if (vgaCard !in setOf("std", "cirrus-vga", "vmware-svga")) vgaCard = "std"
                                                    if (nicModel !in setOf("rtl8139", "ne2k_pci", "pcnet")) nicModel = "rtl8139"
                                                    if (audioDevice != "sb16") audioDevice = "AC97"
                                                    usbController = "piix3-usb-uhci"
                                                    hyperVEnlightenments = false
                                                    noHpetOnX86 = true
                                                    ioThreadEnabled = false
                                                    virtioRngEnabled = false
                                                    virtioBalloonEnabled = false
                                                    tpm2Enabled = false
                                                }
                                            }
                                            ToggleRow(
                                                label = "Disable ACPI (-no-acpi, fixes XP BSOD 0x000000A5)",
                                                checked = disableAcpi,
                                                testTag = "edit_vm_bios_disable_acpi_toggle"
                                            ) { enabled ->
                                                disableAcpi = enabled
                                                if (enabled) legacyXpAcpiMode = true
                                            }
                                        }
                                        if (architecture == QemuCommandBuilder.ARCH_AARCH64) {
                                            OutlinedTextField(
                                                value = arm64ShimPath,
                                                onValueChange = { arm64ShimPath = it },
                                                label = { Text("ARM64 Signed UEFI Shim (-shim path)") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth().testTag("edit_vm_arm64_shim")
                                            )
                                        }
                                        ToggleRow(
                                            label = "Boot Splash Screen (opt-in on SeaBIOS / vm_15)",
                                            checked = bootSplashOptInEnabled,
                                            testTag = "edit_vm_boot_splash_optin_toggle"
                                        ) { enabled ->
                                            bootSplashOptInEnabled = enabled
                                        }
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            SnapRealFirmwareEngine.BootSplashVesaMode.entries.forEach { mode ->
                                                val selected = bootSplashVesaMode == mode.key
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { bootSplashVesaMode = mode.key },
                                                    label = { Text("Splash ${mode.label}", style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    modifier = Modifier
                                                        .heightIn(min = 48.dp)
                                                        .testTag("edit_vm_boot_splash_vesa_${mode.key}")
                                                )
                                            }
                                        }
                                        OutlinedTextField(
                                            value = bootSplashImagePath,
                                            onValueChange = { bootSplashImagePath = it },
                                            label = { Text("Custom Boot Splash Logo Path (.bmp / .jpg)") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth().testTag("edit_vm_boot_splash")
                                        )
                                        HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.4f))
                                        Text(
                                            text = "Custom BIOS / Firmware ROM (-bios — supports VirtualBox, SeaBIOS, OVMF .rom/.bin/.fd):",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                        Text(
                                            text = if (!customBiosName.isNullOrBlank() && biosFirmwareOption != "NONE") {
                                                "Active ROM: $customBiosName ($biosFirmwareOption)"
                                            } else {
                                                "Active ROM: Built-in Default ($bootloaderMode)"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = tokens.primaryAccent
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            OutlinedButton(
                                                onClick = { editBiosImportLauncher.launch("*/*") },
                                                shape = tokens.buttonShape(),
                                                modifier = Modifier.testTag("edit_vm_pick_custom_bios_btn")
                                            ) {
                                                Text("Import Custom BIOS (.rom/.bin)", style = MaterialTheme.typography.labelSmall)
                                            }
                                            if (!customBiosUri.isNullOrBlank()) {
                                                FilledTonalButton(
                                                    onClick = {
                                                        customBiosUri = null
                                                        customBiosName = null
                                                        biosFirmwareOption = "AUTO"
                                                        customBiosStatusMsg = "Cleared custom BIOS — restored default firmware."
                                                    },
                                                    colors = snapVmTonalButtonColors(tokens),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("edit_vm_clear_custom_bios_btn")
                                                ) {
                                                    Text("Use Default BIOS", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                        customBiosStatusMsg?.let { biosMsg ->
                                            Text(
                                                text = biosMsg,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.secondaryAccent
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { onResetUefiNvram(vm.id) },
                                            shape = tokens.buttonShape(),
                                            modifier = Modifier.fillMaxWidth().testTag("edit_vm_reset_nvram_btn")
                                        ) {
                                            Text("Reset Per-VM UEFI NVRAM (VARS.fd)", maxLines = 1, softWrap = false)
                                        }
                                    }
                                }

                                // TAB 10: CLI
                                9 -> {
                                    CategorySectionCard("QEMU Parameters & CLI Command Line", Icons.Default.Tune, accentSecondary = true) {
                                        Text(
                                            text = "Live QEMU (11.1.4 stock / 11.2.0 VMVGA) arguments generated from your configured VM selections:",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary
                                        )

                                        val context = androidx.compose.ui.platform.LocalContext.current
                                        val updatedVm = buildUpdatedVm()
                                        val cliString = QemuCommandBuilder.generateCliPreview(
                                            vm = updatedVm,
                                            primaryPath = updatedVm.primaryImageName,
                                            driverIsoPath = updatedVm.driverIsoName,
                                            uefiBiosPath = updatedVm.uefiBiosName,
                                            qemuCapabilities = preFlight.capabilities,
                                            nativeLibraryDir = preFlight.nativeLibraryDir.ifBlank { context.applicationInfo?.nativeLibraryDir },
                                            filesDirPath = context.filesDir.absolutePath
                                        )

                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(tokens.nestedPanelShape())
                                                .background(Color(0xFF070B14))
                                                .border(1.dp, tokens.primaryAccent.copy(alpha = 0.5f), tokens.nestedPanelShape())
                                                .padding(12.dp)
                                        ) {
                                            Text(
                                                text = cliString,
                                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                                color = Color(0xFF80D8FF)
                                            )
                                        }

                                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                        OutlinedButton(
                                            onClick = {
                                                cm?.setPrimaryClip(android.content.ClipData.newPlainText("QEMU CLI Parameters", cliString))
                                            },
                                            shape = tokens.buttonShape(),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("edit_copy_qemu_parameters_button")
                                        ) {
                                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Copy Configured QEMU Parameters")
                                        }

                                        OutlinedTextField(
                                            value = customFlags,
                                            onValueChange = { customFlags = it },
                                            label = { Text("QEMU Parameters Field (Custom Flags)") },
                                            placeholder = { Text("e.g. -no-reboot -snapshot") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("edit_input_custom_cli_flags")
                                        )
                                    }
                                }

                                // TAB 11: PHASE 4 HYPERVISOR, VIRTIO & LIVE SNAPSHOTS
                                10 -> {
                                    QemuPhase4HypervisorPanel(
                                        vm = vm,
                                        qemuCapabilities = preFlight.capabilities,
                                        avfSupported = preFlight.avfSupported
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.55f))

                        Button(
                            enabled = !isEditEngineBinaryMissing,
                            onClick = {
                                com.ruralerides.snapvm.engine.VmRuntimeTunerStore.setPreLaunchRamBoost(
                                    pointerSpeedCtx,
                                    vm.id,
                                    preLaunchRamBoostEnabled
                                )
                                onSave(buildUpdatedVm())
                            },
                            colors = snapVmPrimaryButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("edit_vm_bottom_save_button")
                        ) {
                            Text(
                                text = if (isEditEngineBinaryMissing) "Binary Not Bundled — Import .so or Use Default QEMU" else "Save Changes",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }

    if (showWindowsUnattendedDialog) {
        WindowsUnattendedWizardDialog(
            architecture = architecture,
            onGenerate = { cfg ->
                onGenerateWindowsUnattendedIso(cfg) { isoPath ->
                    unattendedIsoPath = isoPath
                }
                showWindowsUnattendedDialog = false
            },
            onDismiss = { showWindowsUnattendedDialog = false }
        )
    }

    if (showLinuxCloudInitDialog) {
        LinuxCloudInitWizardDialog(
            onGenerate = { cfg ->
                onGenerateLinuxCloudInitIso(cfg) { isoPath ->
                    cloudInitIsoPath = isoPath
                }
                showLinuxCloudInitDialog = false
            },
            onDismiss = { showLinuxCloudInitDialog = false }
        )
    }
}
