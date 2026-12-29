package com.ruralerides.snapvm.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import com.ruralerides.snapvm.engine.DiskImageInfo
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.IsoOsDetectionResult
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.engine.QemuPreFlightStatus
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.ui.components.DisplayBackendHelpDialog
import com.ruralerides.snapvm.ui.components.VramSizeSelectorRow
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.OsVisualTheme
import com.ruralerides.snapvm.ui.theme.SnapVmWindowHeaderStrip
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.cardShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmSunkenPanel
import com.ruralerides.snapvm.ui.theme.snapVmSwitchColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import com.ruralerides.snapvm.viewmodel.PickedSafFile
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class SafPickerTarget {
    PRIMARY_IMAGE,
    DRIVER_ISO,
    CUSTOM_DRIVER_ISO,
    UEFI_BIOS,
    HOTSWAP_ISO,
    KERNEL_FILE,
    INITRD_FILE,
    DTB_FILE,
    MOUNT_VM_ISO,
    MOUNT_VM_DRIVERS_ISO,
    MOUNT_VM_CUSTOM_DRIVER_ISO,
    MOUNT_VM_DISK,
    IMPORT_VECTRAS_CVBI,
    IMPORT_SNAPVM,
    IMPORT_UTM_BUNDLE
}

data class CreateVmRequest(
    val name: String,
    val osFamily: String,
    val engineType: String,
    val architecture: String,
    val cores: Int,
    val ramMb: Int,
    val primaryImage: PickedSafFile,
    val driverIso: PickedSafFile?,
    val uefiBios: PickedSafFile?,
    val useKvm: Boolean,
    val displayBackend: String,
    val displayPort: Int,
    val virglOpenGlEs: Boolean,
    val turnipZinkEnabled: Boolean,
    val vGpuEnabled: Boolean,
    val gpuAccelMode: String,
    val vulkanIcdMode: String,
    val displayResolution: String,
    val audioBackend: String,
    val audioDevice: String,
    val ethernetEnabled: Boolean,
    val portForwardRules: String,
    val sharedFolderUri: String?,
    val sharedFolderName: String?,
    val sharedFolderMode: String,
    val bootloaderMode: String,
    val bootOrder: String,
    val bootMenuEnabled: Boolean,
    val biosFirmwareOption: String,
    val kernelFile: PickedSafFile?,
    val initrdFile: PickedSafFile?,
    val dtbFile: PickedSafFile?,
    val kernelCmdline: String,
    val performancePreset: String,
    val tcgTbSizeMb: Int,
    val diskCacheMode: String,
    val diskAioMode: String,
    val ioThreadEnabled: Boolean,
    val virtioMultiQueue: Boolean,
    val virtioRngEnabled: Boolean,
    val virtioBalloonEnabled: Boolean,
    val usbXhciEnabled: Boolean,
    val guestAgentEnabled: Boolean,
    val virtioInputEnabled: Boolean,
    val gicVersion: Int,
    val rtcHostClock: Boolean,
    val pinPerformanceCores: Boolean,
    val fastTrimDiscard: Boolean,
    val ramPreallocEnabled: Boolean,
    val noHpetOnX86: Boolean,
    val hyperVEnlightenments: Boolean,
    val cpuExtraFlags: String,
    val vgaCard: String,
    val enable3dAcceleration: Boolean,
    val nicModel: String,
    val storageController: String,
    val usbController: String,
    val hidDeviceMode: String,
    val cpuModel: String,
    val nativeSpeedMode: Boolean,
    val tpm2Enabled: Boolean,
    val customCliFlags: String,
    val launchNow: Boolean,
    val l2CacheSizeMb: Int = 0,
    val autoWarmResumeEnabled: Boolean = true,
    val displayRenderScale: Float = 1.0f,
    val useUnixSocketVnc: Boolean = true,
    val micPassthroughEnabled: Boolean = false,
    val dxvkHudEnabled: Boolean = false,
    val fexTsoMode: String = "FAST",
    val wineEsyncEnabled: Boolean = true,
    val dexDisplayWidth: Int = 1920,
    val dexDisplayHeight: Int = 1080,
    val externalControllerMode: Boolean = false,
    val fastRdpMode: Boolean = false,
    val headlessNoVnc: Boolean = false,
    val legacyXpAcpiMode: Boolean = false,
    val disableAcpi: Boolean = false,
    val unattendedIsoPath: String? = null,
    val customDriverIso: PickedSafFile? = null,
    val rememberCustomDriverDefault: Boolean = true,
    val vramMb: Int = 0,
    val targetGuestRefreshRateHz: Int = 60,
    val highPriorityEmulation: Boolean = false,
    val preLaunchRamBoostEnabled: Boolean = true
)

private data class VmHardwareTab(
    val title: String,
    val icon: ImageVector,
    val tag: String
)

private val VM_CREATE_CATEGORIES = listOf(
    VmHardwareTab("1. OS & Media", Icons.Default.Album, "vm_cat_basics"),
    VmHardwareTab("2. CPU", Icons.Default.Memory, "vm_cat_cpu"),
    VmHardwareTab("3. Memory & Speed", Icons.Default.Speed, "vm_cat_speed"),
    VmHardwareTab("4. Storage", Icons.Default.Storage, "vm_cat_storage"),
    VmHardwareTab("5. GPU & Display", Icons.Default.DisplaySettings, "vm_cat_display"),
    VmHardwareTab("6. Audio", Icons.Default.VolumeUp, "vm_cat_audio"),
    VmHardwareTab("7. Network", Icons.Default.Lan, "vm_cat_network"),
    VmHardwareTab("8. USB & Input", Icons.Default.Usb, "vm_cat_usb"),
    VmHardwareTab("9. BIOS & TPM", Icons.Default.Security, "vm_cat_bios_net"),
    VmHardwareTab("10. CLI", Icons.Default.Tune, "vm_cat_qemu_parameters")
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreateVmBottomSheet(
    hostSpecs: HostSystemSpecs,
    preFlight: QemuPreFlightStatus,
    createdLocalDisks: List<DiskImageInfo>,
    diskTargetDirectoryName: String,
    onPickDiskTargetDirectoryClick: () -> Unit,
    onResetDiskTargetDirectoryClick: () -> Unit,
    onCreateInlineVirtualDisk: (
        name: String,
        format: String,
        sizeGb: Int,
        clusterSizeKb: Int,
        preallocation: String,
        lazyRefcounts: Boolean
    ) -> Unit,
    onSelectExistingCreatedDisk: (DiskImageInfo) -> Unit,
    onSelectOsTheme: (OsVisualTheme) -> Unit,
    pickedPrimary: PickedSafFile?,
    pickedDriver: PickedSafFile?,
    pickedCustomDriver: PickedSafFile? = null,
    pickedBios: PickedSafFile?,
    pickedKernel: PickedSafFile?,
    pickedInitrd: PickedSafFile?,
    pickedDtb: PickedSafFile?,
    pickedSharedFolder: Pair<String, String>?,
    autoLinkedArm64Uefi: PickedSafFile?,
    autoLinkedX86Uefi: PickedSafFile?,
    autoLinkedSeaBios: PickedSafFile?,
    autoLinkedVirtioWinIso: PickedSafFile?,
    globalDefaultCustomDriverIso: PickedSafFile? = null,
    onClearCustomDriverIso: () -> Unit = {},
    onClearGlobalCustomDriverDefault: () -> Unit = {},
    onPickFile: (SafPickerTarget) -> Unit,
    onPickSharedFolder: () -> Unit,
    onAttachVirtioDriversIso: () -> Unit = {},
    wineDownloadState: com.ruralerides.snapvm.engine.ManagedVmAssetState? = null,
    onDownloadAndAutoConfigureWine: (com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType) -> Unit = {},
    onDismiss: () -> Unit,
    onCreateVm: (CreateVmRequest) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val maxCores = hostSpecs.cpuCoreCount.coerceAtLeast(2)
    val maxRamMb = (hostSpecs.totalRamMb * 0.75f).toInt().coerceIn(512, 16384)
    val defaultBigCores = if (preFlight.kvmAccessible) {
        (maxCores - 1).coerceIn(2, 6)
    } else {
        com.ruralerides.snapvm.engine.ProcTelemetryReader.recommendedTcgCores().coerceIn(2, maxCores)
    }

    var activeCategory by remember { mutableIntStateOf(0) }
    val tabListState = rememberLazyListState()
    val tabScope = rememberCoroutineScope()

    LaunchedEffect(activeCategory) {
        tabListState.animateScrollToItem(activeCategory.coerceIn(0, VM_CREATE_CATEGORIES.lastIndex))
    }

    var selectedPresetId by remember { mutableStateOf("WIN11_ARM64_TURBO") }
    var name by remember { mutableStateOf("Windows 11 ARM64 X2 Elite") }
    var osFamily by remember { mutableStateOf("Windows") }
    var engineType by remember { mutableStateOf(VirtualizationEngineType.QEMU) }
    val sheetContext = androidx.compose.ui.platform.LocalContext.current
    var engineBinaryProbeTick by remember { mutableIntStateOf(0) }
    var engineBinaryImportMessage by remember { mutableStateOf<String?>(null) }
    val engineBinaryImportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val res = com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.importEngineBinaryFromUri(
                context = sheetContext,
                engineType = engineType,
                uri = uri
            )
            engineBinaryImportMessage = res.fold(
                onSuccess = { f ->
                    engineBinaryProbeTick++
                    "Imported ${f.name} (${f.length() / 1024} KB) into filesDir/engines/"
                },
                onFailure = { e -> "Import failed: ${e.message}" }
            )
        }
    }
    val effectiveNativeLibDir = preFlight.nativeLibraryDir.ifBlank {
        sheetContext.applicationInfo?.nativeLibraryDir.orEmpty()
    }
    val isSelectedEngineStandaloneInstalled = remember(engineType, effectiveNativeLibDir, engineBinaryProbeTick) {
        com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.isEngineBinaryInstalled(
            nativeLibraryDir = effectiveNativeLibDir,
            filesDir = sheetContext.filesDir,
            engineType = engineType
        )
    }
    val isSelectedEngineLaunchReady = remember(engineType, effectiveNativeLibDir, engineBinaryProbeTick) {
        com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.isLaunchReady(
            nativeLibraryDir = effectiveNativeLibDir,
            filesDir = sheetContext.filesDir,
            engineType = engineType
        )
    }
    val isSelectedEngineBundledBridge = remember(engineType, isSelectedEngineStandaloneInstalled, isSelectedEngineLaunchReady) {
        com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.requiresStandaloneBinaryCheck(engineType) &&
            !isSelectedEngineStandaloneInstalled &&
            isSelectedEngineLaunchReady
    }
    val isSelectedEngineBinaryMissing = remember(engineType, isSelectedEngineLaunchReady) {
        com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.requiresStandaloneBinaryCheck(engineType) &&
            !isSelectedEngineLaunchReady
    }
    var architecture by remember { mutableStateOf(QemuCommandBuilder.ARCH_AARCH64) }
    var coresSlider by remember { mutableFloatStateOf(defaultBigCores.toFloat()) }
    var ramSliderMb by remember { mutableFloatStateOf(3072f.coerceAtMost(maxRamMb.toFloat())) }

    var useKvm by remember { mutableStateOf(preFlight.kvmAccessible) }
    var displayBackend by remember { mutableStateOf(QemuCommandBuilder.DISPLAY_VNC) }
    var targetGuestRefreshRateHz by remember { mutableIntStateOf(60) }
    val createSheetCtx = androidx.compose.ui.platform.LocalContext.current
    var pointerSpeedPref by remember {
        mutableFloatStateOf(
            createSheetCtx.getSharedPreferences("snapvm_studio_prefs", android.content.Context.MODE_PRIVATE)
                .getFloat("default_pointer_speed", 1.4f)
                .coerceIn(0.4f, 3.0f)
        )
    }
    var showDisplayHelpDialog by remember { mutableStateOf(false) }
    var displayPortText by remember { mutableStateOf("5900") }
    var gpuAccelMode by remember { mutableStateOf("VIRGL_OPENGL_ES") }
    var vulkanIcdMode by remember { mutableStateOf("AUTO") }
    var displayResolution by remember { mutableStateOf("1280x720") }
    var vramMb by remember { mutableIntStateOf(0) }
    var virglOpenGlEs by remember { mutableStateOf(true) }
    var turnipZinkEnabled by remember { mutableStateOf(true) }
    var vGpuEnabled by remember { mutableStateOf(true) }

    var cpuModel by remember { mutableStateOf("SNAPDRAGON_X2_ELITE") }
    var nativeSpeedMode by remember { mutableStateOf(true) }
    var vgaCard by remember { mutableStateOf("ramfb") }
    var enable3dAcceleration by remember { mutableStateOf(true) }
    var nicModel by remember { mutableStateOf("e1000e") }
    var storageController by remember { mutableStateOf("nvme") }
    var usbController by remember { mutableStateOf("qemu-xhci") }
    var hidDeviceMode by remember { mutableStateOf("USB_TABLET_KBD") }
    var tpm2Enabled by remember { mutableStateOf(true) }

    var bootloaderMode by remember { mutableStateOf("UEFI_EDK2") }
    var biosFirmwareOption by remember { mutableStateOf("AUTO") }
    var bootOrder by remember { mutableStateOf("dc") }
    var bootMenuEnabled by remember { mutableStateOf(true) }
    var kernelCmdline by remember { mutableStateOf("console=ttyAMA0 root=/dev/vda1 rw") }

    var performancePreset by remember { mutableStateOf("TURBO_MAX") }
    var tcgTbSizeMb by remember { mutableIntStateOf(0) }
    var diskCacheMode by remember { mutableStateOf("writeback") }
    var diskAioMode by remember { mutableStateOf("threads") }
    var ioThreadEnabled by remember { mutableStateOf(true) }
    var virtioMultiQueue by remember { mutableStateOf(true) }
    var virtioRngEnabled by remember { mutableStateOf(true) }
    var virtioBalloonEnabled by remember { mutableStateOf(true) }
    var usbXhciEnabled by remember { mutableStateOf(true) }
    var guestAgentEnabled by remember { mutableStateOf(true) }
    var virtioInputEnabled by remember { mutableStateOf(true) }
    var gicVersion by remember { mutableIntStateOf(3) }
    var rtcHostClock by remember { mutableStateOf(true) }
    var pinPerformanceCores by remember { mutableStateOf(true) }
    var highPriorityEmulation by remember { mutableStateOf(false) }
    var fastTrimDiscard by remember { mutableStateOf(true) }
    var ramPreallocEnabled by remember { mutableStateOf(false) }
    var preLaunchRamBoostEnabled by remember {
        mutableStateOf(com.ruralerides.snapvm.engine.VmRuntimeTunerStore.getDefaultPreLaunchRamBoost(createSheetCtx))
    }
    var noHpetOnX86 by remember { mutableStateOf(true) }
    var hyperVEnlightenments by remember { mutableStateOf(true) }
    var cpuExtraFlags by remember { mutableStateOf("pmu=off") }

    var showInlineDiskCreator by remember { mutableStateOf(true) }
    var inlineDiskName by remember { mutableStateOf("win11_arm64_root") }
    var inlineDiskFormat by remember { mutableStateOf("qcow2") }
    var inlineDiskSizeGb by remember { mutableFloatStateOf(64f) }
    var inlineClusterKb by remember { mutableIntStateOf(128) }
    var inlinePrealloc by remember { mutableStateOf("off") }
    var inlineLazyRefcounts by remember { mutableStateOf(true) }

    var audioBackend by remember { mutableStateOf("android_live") }
    var audioDevice by remember { mutableStateOf("intel-hda") }

    var ethernetEnabled by remember { mutableStateOf(true) }
    var portForwardRules by remember { mutableStateOf("tcp::2222-:22,tcp::8080-:80") }
    var sharedFolderMode by remember { mutableStateOf("virtio-9p") }
    var customCliFlags by remember { mutableStateOf("") }
    var l2CacheSizeMb by remember { mutableIntStateOf(0) }
    var autoWarmResumeEnabled by remember { mutableStateOf(true) }
    var displayRenderScale by remember { mutableFloatStateOf(1.0f) }
    var useUnixSocketVnc by remember { mutableStateOf(true) }
    var micPassthroughEnabled by remember { mutableStateOf(false) }
    var dxvkHudEnabled by remember { mutableStateOf(false) }
    var fexTsoMode by remember { mutableStateOf("FAST") }
    var wineEsyncEnabled by remember { mutableStateOf(true) }
    var dexDisplayWidth by remember { mutableIntStateOf(1920) }
    var dexDisplayHeight by remember { mutableIntStateOf(1080) }
    var externalControllerMode by remember { mutableStateOf(false) }
    var fastRdpMode by remember { mutableStateOf(false) }
    var headlessNoVnc by remember { mutableStateOf(false) }
    var legacyXpAcpiMode by remember { mutableStateOf(false) }
    var disableAcpi by remember { mutableStateOf(false) }
    var unattendedIsoPath by remember { mutableStateOf<String?>(null) }
    var userEditedName by remember { mutableStateOf(false) }
    var lastAutoAppliedIsoUri by remember { mutableStateOf<String?>(null) }

    val activeDetectedPair: Pair<String, IsoOsDetectionResult>? = remember(pickedPrimary, pickedDriver) {
        when {
            pickedPrimary?.detectedOs != null && !pickedPrimary.detectedOs.isDriverOrUtilityIso ->
                pickedPrimary.uriString to pickedPrimary.detectedOs
            pickedDriver?.detectedOs != null && !pickedDriver.detectedOs.isDriverOrUtilityIso ->
                pickedDriver.uriString to pickedDriver.detectedOs
            else -> null
        }
    }
    val activeDetectedOs: IsoOsDetectionResult? = activeDetectedPair?.second

    LaunchedEffect(activeDetectedPair?.first) {
        val (isoUri, detected) = activeDetectedPair ?: return@LaunchedEffect
        if (isoUri == lastAutoAppliedIsoUri) return@LaunchedEffect
        lastAutoAppliedIsoUri = isoUri
        selectedPresetId = "ISO_AUTO_${detected.osId}"
        osFamily = detected.osFamily
        engineType = VirtualizationEngineType.QEMU
        architecture = detected.architecture
        coresSlider = detected.recommendedCores.coerceIn(1, maxCores).toFloat()
        ramSliderMb = detected.recommendedRamMb.coerceIn(256, maxRamMb).toFloat()
        bootloaderMode = detected.bootloaderMode
        biosFirmwareOption = "AUTO"
        bootOrder = "dc"
        cpuModel = detected.cpuModel
        vgaCard = detected.vgaCard
        enable3dAcceleration = detected.enable3dAcceleration
        virglOpenGlEs = detected.enable3dAcceleration && detected.vgaCard !in setOf(
            "qxl-vga", "qxl", "vmvga-aero-dxvk", "vmware-svga",
            "vmware-svga-3d", "win7-aero-svga3d", "retro-3dfx-softgpu",
            "std", "ramfb", "cirrus-vga", "ati-vga", "ati-rage128", "ati-rv100"
        )
        vGpuEnabled = true
        gpuAccelMode = detected.gpuAccelMode
        storageController = detected.storageController
        nicModel = detected.nicModel
        audioDevice = detected.audioDevice
        usbController = detected.usbController
        usbXhciEnabled = detected.usbController != "none"
        hidDeviceMode = detected.hidDeviceMode
        hyperVEnlightenments = detected.hyperVEnlightenments
        noHpetOnX86 = detected.noHpetOnX86
        virtioRngEnabled = detected.virtioRngEnabled
        virtioBalloonEnabled = detected.virtioBalloonEnabled
        tpm2Enabled = detected.tpm2Enabled
        displayResolution = detected.displayResolution
        portForwardRules = detected.portForwardRules
        cpuExtraFlags = if (detected.architecture == QemuCommandBuilder.ARCH_AARCH64) "pmu=off" else ""
        inlineDiskName = detected.inlineDiskNameHint
        inlineDiskSizeGb = detected.recommendedDiskSizeGb.toFloat()
        kernelCmdline = if (detected.architecture == QemuCommandBuilder.ARCH_AARCH64) {
            "console=ttyAMA0 root=/dev/vda1 rw"
        } else {
            "console=ttyS0 root=/dev/vda1 rw"
        }
        if (!userEditedName) {
            name = detected.recommendedVmName
        }
        legacyXpAcpiMode = detected.legacyXpAcpiMode
        disableAcpi = false
        onSelectOsTheme(detected.recommendedTheme)
    }

    val effectiveBios: PickedSafFile? = when (biosFirmwareOption) {
        "NONE" -> null
        "CUSTOM_SAF" -> pickedBios
        else -> pickedBios ?: when {
            bootloaderMode.startsWith("SEABIOS_") || architecture == QemuCommandBuilder.ARCH_I386 -> autoLinkedSeaBios
            architecture == QemuCommandBuilder.ARCH_AARCH64 -> autoLinkedArm64Uefi
            architecture == QemuCommandBuilder.ARCH_X86_64 -> autoLinkedX86Uefi
            else -> null
        }
    }
    val effectiveDriverIso: PickedSafFile? = pickedDriver ?: if (
        osFamily.equals("Windows", ignoreCase = true) && activeDetectedOs?.osId != "WIN98_X86"
    ) {
        autoLinkedVirtioWinIso
    } else {
        null
    }
    val parsedPort = displayPortText.toIntOrNull()?.coerceIn(5900, 65535) ?: 5900
    val isBuiltInMicrodroidWithoutDisk = pickedPrimary == null &&
        engineType == VirtualizationEngineType.AVF_MICRODROID_EL2
    val effectivePrimaryForSave: PickedSafFile? = pickedPrimary ?: if (isBuiltInMicrodroidWithoutDisk) {
        PickedSafFile(
            uriString = "",
            displayName = "microdroid.img (APEX Signed EL2)",
            format = "IMG",
            sizeBytes = 0L
        )
    } else {
        null
    }

    var rememberCustomDriverDefault by remember { mutableStateOf(true) }
    val effectiveCustomDriverIso = pickedCustomDriver
        ?: if (vgaCard == com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK &&
            osFamily.contains("Windows", ignoreCase = true)
        ) {
            globalDefaultCustomDriverIso
        } else {
            null
        }

    fun buildRequest(launchNow: Boolean, primary: PickedSafFile) = CreateVmRequest(
        name = name,
        osFamily = osFamily,
        engineType = engineType,
        architecture = architecture,
        cores = coresSlider.roundToInt(),
        ramMb = ramSliderMb.roundToInt(),
        primaryImage = primary,
        driverIso = effectiveDriverIso,
        uefiBios = effectiveBios,
        useKvm = useKvm,
        displayBackend = displayBackend,
        displayPort = parsedPort,
        virglOpenGlEs = virglOpenGlEs,
        turnipZinkEnabled = turnipZinkEnabled,
        vGpuEnabled = vGpuEnabled,
        gpuAccelMode = gpuAccelMode,
        vulkanIcdMode = vulkanIcdMode,
        displayResolution = displayResolution,
        audioBackend = audioBackend,
        audioDevice = audioDevice,
        ethernetEnabled = ethernetEnabled,
        portForwardRules = portForwardRules,
        sharedFolderUri = pickedSharedFolder?.first,
        sharedFolderName = pickedSharedFolder?.second,
        sharedFolderMode = sharedFolderMode,
        bootloaderMode = bootloaderMode,
        bootOrder = bootOrder,
        bootMenuEnabled = bootMenuEnabled,
        biosFirmwareOption = biosFirmwareOption,
        kernelFile = pickedKernel,
        initrdFile = pickedInitrd,
        dtbFile = pickedDtb,
        kernelCmdline = kernelCmdline,
        performancePreset = performancePreset,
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
        vgaCard = vgaCard,
        enable3dAcceleration = enable3dAcceleration,
        nicModel = nicModel,
        storageController = storageController,
        usbController = usbController,
        hidDeviceMode = hidDeviceMode,
        cpuModel = cpuModel,
        nativeSpeedMode = nativeSpeedMode,
        tpm2Enabled = tpm2Enabled,
        customCliFlags = customCliFlags,
        launchNow = launchNow,
        l2CacheSizeMb = l2CacheSizeMb,
        autoWarmResumeEnabled = autoWarmResumeEnabled,
        displayRenderScale = displayRenderScale,
        useUnixSocketVnc = useUnixSocketVnc,
        micPassthroughEnabled = micPassthroughEnabled,
        dxvkHudEnabled = dxvkHudEnabled,
        fexTsoMode = fexTsoMode,
        wineEsyncEnabled = wineEsyncEnabled,
        dexDisplayWidth = dexDisplayWidth,
        dexDisplayHeight = dexDisplayHeight,
        externalControllerMode = externalControllerMode,
        fastRdpMode = fastRdpMode,
        headlessNoVnc = headlessNoVnc,
        legacyXpAcpiMode = legacyXpAcpiMode,
        disableAcpi = disableAcpi,
        unattendedIsoPath = unattendedIsoPath,
        customDriverIso = effectiveCustomDriverIso,
        rememberCustomDriverDefault = rememberCustomDriverDefault,
        vramMb = vramMb,
        targetGuestRefreshRateHz = targetGuestRefreshRateHz,
        highPriorityEmulation = highPriorityEmulation,
        preLaunchRamBoostEnabled = preLaunchRamBoostEnabled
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
                    .testTag("create_vm_dialog_surface"),
                shape = tokens.cardShape(),
                color = Color.Transparent,
                contentColor = tokens.textPrimary
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (tokens.hasHeaderBar) {
                        SnapVmWindowHeaderStrip(
                            title = "Create Virtual Machine",
                            subtitle = "$architecture • ${coresSlider.roundToInt()}c / ${ramSliderMb.roundToInt()}M",
                            tokens = tokens
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Sticky Header + Top Launch/Disk Button + Explicit Close Button
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Create Virtual Machine",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$engineType • $architecture • ${coresSlider.roundToInt()} vCPU • ${ramSliderMb.roundToInt()}MB • ${if (effectivePrimaryForSave != null) "Disk Ready" else "Needs Disk"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (effectivePrimaryForSave != null) tokens.secondaryAccent else tokens.primaryAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (effectivePrimaryForSave != null) {
                                Button(
                                    onClick = { onCreateVm(buildRequest(launchNow = true, primary = effectivePrimaryForSave)) },
                                    colors = snapVmPrimaryButtonColors(tokens),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier
                                        .heightIn(min = 40.dp)
                                        .testTag("create_vm_top_launch_button")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Launch", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = {
                                        onCreateInlineVirtualDisk(
                                            inlineDiskName,
                                            inlineDiskFormat,
                                            inlineDiskSizeGb.roundToInt(),
                                            inlineClusterKb,
                                            inlinePrealloc,
                                            inlineLazyRefcounts
                                        )
                                    },
                                    colors = snapVmTonalButtonColors(tokens),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    shape = tokens.buttonShape(),
                                    modifier = Modifier
                                        .heightIn(min = 40.dp)
                                        .testTag("create_vm_top_quick_disk_button")
                                ) {
                                    Text("+ ${inlineDiskSizeGb.roundToInt()}G Disk", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                            }
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("close_create_vm_sheet_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close create VM dialog",
                                    tint = tokens.textSecondary
                                )
                            }
                        }

                        // Compact Readiness Strip
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            SetupStepPill(label = "1. OS Preset", done = true)
                            SetupStepPill(
                                label = if (pickedPrimary != null) "2. Disk Ready" else "2. Pick or Create Disk",
                                done = pickedPrimary != null
                            )
                            SetupStepPill(
                                label = if (pickedPrimary != null) "3. Ready to Launch" else "3. Launch",
                                done = pickedPrimary != null
                            )
                        }

                        // 10 Individual Hardware Tabs with Effortless Sliding + Chevron Nudges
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
                                itemsIndexed(VM_CREATE_CATEGORIES) { idx, cat ->
                                    val selected = activeCategory == idx
                                    FilterChip(
                                        selected = selected,
                                        onClick = { activeCategory = idx },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = cat.icon,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = cat.title,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        },
                                        colors = snapVmFilterChipColors(tokens),
                                        border = snapVmFilterChipBorder(tokens, selected),
                                        shape = tokens.buttonShape(),
                                        modifier = Modifier.testTag(cat.tag)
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

                        // Scrollable Hardware Tab Body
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
                                    CategorySectionCard(
                                        title = "OS Configuration Presets",
                                        icon = Icons.Default.Speed
                                    ) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            QemuCommandBuilder.VM_PRESETS
                                                .filter {
                                                    it.engineType != VirtualizationEngineType.FEX_WINE_DXVK &&
                                                        it.engineType != VirtualizationEngineType.BOX64_FEX
                                                }
                                                .forEach { preset ->
                                                val selected = selectedPresetId == preset.id
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = {
                                                        userEditedName = false
                                                        selectedPresetId = preset.id
                                                        name = preset.defaultVmName
                                                        osFamily = preset.osFamily
                                                        engineType = preset.engineType
                                                        architecture = preset.architecture
                                                        coresSlider = preset.recommendedCores.coerceIn(1, maxCores).toFloat()
                                                        ramSliderMb = preset.recommendedRamMb.coerceIn(256, maxRamMb).toFloat()
                                                        displayBackend = preset.displayBackend
                                                        virglOpenGlEs = preset.virglOpenGlEs
                                                        turnipZinkEnabled = preset.turnipZinkEnabled
                                                        vGpuEnabled = preset.vGpuEnabled
                                                        gpuAccelMode = preset.gpuAccelMode
                                                        bootloaderMode = preset.bootloaderMode
                                                        performancePreset = preset.performancePreset
                                                        tcgTbSizeMb = preset.tcgTbSizeMb
                                                        diskCacheMode = preset.diskCacheMode
                                                        diskAioMode = preset.diskAioMode
                                                        ioThreadEnabled = preset.ioThreadEnabled
                                                        virtioMultiQueue = preset.virtioMultiQueue
                                                        virtioRngEnabled = preset.virtioRngEnabled
                                                        virtioBalloonEnabled = preset.virtioBalloonEnabled
                                                        cpuExtraFlags = preset.cpuExtraFlags
                                                        customCliFlags = preset.customCliFlags
                                                        vgaCard = preset.vgaCard
                                                        enable3dAcceleration = preset.enable3dAcceleration
                                                        nicModel = preset.nicModel
                                                        storageController = preset.storageController
                                                        usbController = preset.usbController
                                                        hidDeviceMode = preset.hidDeviceMode
                                                        cpuModel = preset.cpuModel
                                                        audioDevice = preset.audioDevice
                                                        audioBackend = preset.audioBackend
                                                        displayResolution = preset.displayResolution
                                                        portForwardRules = preset.recommendedPortForwardRules
                                                        hyperVEnlightenments = preset.osFamily.equals("Windows", ignoreCase = true) &&
                                                            !preset.id.startsWith("WINXP") &&
                                                            !preset.id.contains("WIN98")
                                                        tpm2Enabled = preset.id.contains("WIN11")
                                                        nativeSpeedMode = true
                                                        fastRdpMode = preset.fastRdpMode
                                                        headlessNoVnc = preset.headlessNoVnc
                                                        legacyXpAcpiMode = preset.legacyXpAcpiMode
                                                        disableAcpi = preset.disableAcpi
                                                        dxvkHudEnabled = preset.engineType == VirtualizationEngineType.FEX_WINE_DXVK
                                                        inlineDiskName = preset.id.lowercase() + "_disk"
                                                        inlineDiskSizeGb = preset.recommendedDiskSizeGb.coerceAtLeast(1).toFloat()
                                                        kernelCmdline = if (preset.engineType == VirtualizationEngineType.AVF_MICRODROID_EL2) {
                                                            "microdroid console=hvc0"
                                                        } else if (preset.architecture == QemuCommandBuilder.ARCH_AARCH64) {
                                                            "console=ttyAMA0 root=/dev/vda1 rw"
                                                        } else {
                                                            "console=ttyS0 root=/dev/vda1 rw"
                                                        }
                                                        onSelectOsTheme(preset.recommendedOsTheme)
                                                    },
                                                    label = { Text(preset.title, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("vm_preset_chip_${preset.id}")
                                                )
                                            }
                                        }
                                        QemuCommandBuilder.VM_PRESETS.firstOrNull { it.id == selectedPresetId }?.let { activePreset ->
                                            Text(
                                                text = activePreset.subtitle,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = tokens.secondaryAccent
                                            )
                                        }
                                    }

                                    CategorySectionCard(
                                        title = "Machine Identity, Engine & Architecture",
                                        icon = Icons.Default.Tune
                                    ) {
                                        OutlinedTextField(
                                            value = name,
                                            onValueChange = {
                                                userEditedName = true
                                                name = it
                                            },
                                            label = { Text("VM Name") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("input_vm_name")
                                        )

                                        Text("Guest OS Family", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            listOf("Windows", "Linux", "macOS", "Other").forEach { os ->
                                                val selected = osFamily == os
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { osFamily = os },
                                                    label = { Text(os, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }

                                        Text("Virtualization Engine (Real QEMU 11.1.4 + SnapUEFI / SnapBIOS)", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            listOf(
                                                VirtualizationEngineType.QEMU to "QEMU 11.1.4 (Real SnapUEFI / SnapBIOS)",
                                                VirtualizationEngineType.UTM to "UTM (QEMU + SPICE / .utm)",
                                                VirtualizationEngineType.SNAPCORE to "SnapCore Hyper-Engine (QEMU Bridge)",
                                                VirtualizationEngineType.PROOT_LINUX to "Native PRoot Linux (ARM64)",
                                                VirtualizationEngineType.SHEEPSHAVER to "SheepShaver (PowerPC Mac)",
                                                VirtualizationEngineType.BOCHS to "Bochs (x86 Cycle-Accurate)",
                                                VirtualizationEngineType.EIGHTY_SIX_BOX to "86Box (Retro PC + 3dfx)",
                                                VirtualizationEngineType.PCEM to "PCem (Retro PC + 3dfx)",
                                                VirtualizationEngineType.DOSBOX_X to "DOSBox-X (DOS / Win9x)",
                                                VirtualizationEngineType.TINYEMU to "TinyEMU (RISC-V / x86)"
                                            ).forEach { (engId, label) ->
                                                val selected = engineType == engId
                                                val missingBadge = remember(engId, effectiveNativeLibDir, engineBinaryProbeTick) {
                                                    com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.badgeLabelForEngine(
                                                        nativeLibraryDir = effectiveNativeLibDir,
                                                        filesDir = sheetContext.filesDir,
                                                        engineType = engId
                                                    )
                                                }
                                                val chipText = if (missingBadge != null) "$label • $missingBadge" else label
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = {
                                                        engineType = engId
                                                        when (engId) {
                                                            VirtualizationEngineType.PROOT_LINUX -> {
                                                                architecture = QemuCommandBuilder.ARCH_AARCH64
                                                                osFamily = "Linux"
                                                            }
                                                            VirtualizationEngineType.SHEEPSHAVER -> {
                                                                architecture = "ppc"
                                                                osFamily = "macOS"
                                                            }
                                                            VirtualizationEngineType.BOCHS,
                                                            VirtualizationEngineType.EIGHTY_SIX_BOX,
                                                            VirtualizationEngineType.PCEM,
                                                            VirtualizationEngineType.DOSBOX_X -> architecture = QemuCommandBuilder.ARCH_I386
                                                            VirtualizationEngineType.TINYEMU -> architecture = "riscv64"
                                                        }
                                                    },
                                                    label = { Text(chipText, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("engine_toggle_$engId")
                                                )
                                            }
                                        }
                                        val createAvfLiveCap = remember(engineBinaryProbeTick) {
                                            com.ruralerides.snapvm.engine.AvfVirtualMachineRunner.probeAvfCapabilities(sheetContext)
                                        }
                                        Text(
                                            "Hardware Hypervisors (AVF / pKVM / Wireless ADB + QEMU 11.1.4 Bridge):",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            listOf(
                                                VirtualizationEngineType.AVF_CROSVM to "AVF / pKVM (crosvm)",
                                                VirtualizationEngineType.AVF_MICRODROID_EL2 to "AVF Microdroid EL2",
                                                VirtualizationEngineType.AVF_FERROCHROME to "AVF Ferrochrome (Android 15/16+)",
                                                VirtualizationEngineType.GUNYAH to "Qualcomm Gunyah (Snapdragon EL2)",
                                                VirtualizationEngineType.LKVM to "lkvm KVMtool MicroVM",
                                                VirtualizationEngineType.CLOUD_HYPERVISOR to "Cloud Hypervisor (Rust VMM)",
                                                VirtualizationEngineType.FIRECRACKER to "AWS Firecracker (MicroVM)"
                                            ).forEach { (engId, label) ->
                                                val selected = engineType == engId
                                                val badge = remember(engId, effectiveNativeLibDir, engineBinaryProbeTick, createAvfLiveCap) {
                                                    if (engId in setOf(
                                                            VirtualizationEngineType.AVF_CROSVM,
                                                            VirtualizationEngineType.AVF_MICRODROID_EL2,
                                                            VirtualizationEngineType.AVF_FERROCHROME,
                                                            VirtualizationEngineType.GUNYAH
                                                        )
                                                    ) {
                                                        createAvfLiveCap.shortChipBadgeForEngine(engId)
                                                    } else {
                                                        com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.badgeLabelForEngine(
                                                            nativeLibraryDir = effectiveNativeLibDir,
                                                            filesDir = sheetContext.filesDir,
                                                            engineType = engId
                                                        )
                                                    }
                                                }
                                                val chipText = if (badge != null) "$label • $badge" else label
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = {
                                                        engineType = engId
                                                        architecture = QemuCommandBuilder.ARCH_AARCH64
                                                    },
                                                    label = { Text(chipText, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("engine_toggle_$engId")
                                                )
                                            }
                                        }
                                        if (isSelectedEngineBundledBridge) {
                                            val expectedBin = com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.binaryFileNameForEngine(engineType) ?: "libengine.so"
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(tokens.nestedPanelShape())
                                                    .background(tokens.primaryAccent.copy(alpha = 0.12f))
                                                    .border(1.dp, tokens.primaryAccent.copy(alpha = 0.45f), tokens.nestedPanelShape())
                                                    .padding(10.dp)
                                                    .testTag("create_vm_bundled_bridge_banner"),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = "Bundled via QEMU 11.1.4 Bridge — Ready to Launch",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = tokens.primaryAccent
                                                )
                                                Text(
                                                    text = "Generates the native $engineType configuration and launches directly on SnapVM's bundled 16 KB-aligned QEMU 11.1.4 runtime. Optionally import a standalone $expectedBin ARM64 ELF below.",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = tokens.textPrimary
                                                )
                                                OutlinedButton(
                                                    onClick = { engineBinaryImportLauncher.launch("*/*") },
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("create_vm_import_engine_binary_btn")
                                                ) {
                                                    Text("Import Standalone $expectedBin (Optional)", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        } else if (isSelectedEngineBinaryMissing) {
                                            val expectedBin = com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.binaryFileNameForEngine(engineType) ?: "libengine.so"
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(tokens.nestedPanelShape())
                                                    .background(Color(0xFFEF4444).copy(alpha = 0.14f))
                                                    .border(1.dp, Color(0xFFEF4444).copy(alpha = 0.55f), tokens.nestedPanelShape())
                                                    .padding(10.dp)
                                                    .testTag("create_vm_binary_not_bundled_banner"),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = "Binary Not Bundled: $expectedBin not found in nativeLibraryDir or filesDir/engines",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFFEF4444)
                                                )
                                                Text(
                                                    text = "Direct launch is disabled until $expectedBin (ARM64 ELF) is imported, or switch back to the bundled QEMU 11.1.4 (Default TCG) engine.",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = tokens.textPrimary
                                                )
                                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    OutlinedButton(
                                                        onClick = { engineBinaryImportLauncher.launch("*/*") },
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier.testTag("create_vm_import_engine_binary_btn")
                                                    ) {
                                                        Text("Import $expectedBin", style = MaterialTheme.typography.labelSmall)
                                                    }
                                                    FilledTonalButton(
                                                        onClick = { engineType = VirtualizationEngineType.QEMU },
                                                        colors = snapVmTonalButtonColors(tokens),
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier.testTag("create_vm_use_default_qemu_btn")
                                                    ) {
                                                        Text("Use Default QEMU 11.1.4 (TCG)", style = MaterialTheme.typography.labelSmall)
                                                    }
                                                }
                                            }
                                        }
                                        engineBinaryImportMessage?.let { importMsg ->
                                            Text(
                                                text = importMsg,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.primaryAccent
                                            )
                                        }

                                        Text("Target Architecture", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            listOf(
                                                QemuCommandBuilder.ARCH_AARCH64 to "aarch64 (ARM64)",
                                                QemuCommandBuilder.ARCH_X86_64 to "x86_64 (AMD64)",
                                                QemuCommandBuilder.ARCH_I386 to "i386 (32-bit)",
                                                "ppc" to "ppc (PowerPC G4)",
                                                "riscv64" to "riscv64"
                                            ).forEach { (archCode, label) ->
                                                val selected = architecture == archCode
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = {
                                                        architecture = archCode
                                                        if (archCode != QemuCommandBuilder.ARCH_AARCH64 && engineType in setOf(
                                                                VirtualizationEngineType.AVF_CROSVM,
                                                                VirtualizationEngineType.AVF_MICRODROID_EL2,
                                                                VirtualizationEngineType.AVF_FERROCHROME,
                                                                VirtualizationEngineType.GUNYAH
                                                            )
                                                        ) {
                                                            engineType = VirtualizationEngineType.QEMU
                                                        }
                                                        cpuExtraFlags = if (archCode == QemuCommandBuilder.ARCH_AARCH64) "pmu=off" else "+topoext,+invtsc"
                                                        bootloaderMode = QemuCommandBuilder.coerceOptionForArch(bootloaderMode, QemuCommandBuilder.bootloaderOptionsForArch(archCode))
                                                        cpuModel = QemuCommandBuilder.coerceOptionForArch(cpuModel, QemuCommandBuilder.cpuModelOptionsForArch(archCode))
                                                        vgaCard = QemuCommandBuilder.coerceOptionForArch(vgaCard, QemuCommandBuilder.vgaCardOptionsForArch(archCode))
                                                        audioDevice = QemuCommandBuilder.coerceOptionForArch(audioDevice, QemuCommandBuilder.soundCardOptionsForArch(archCode))
                                                        storageController = QemuCommandBuilder.coerceOptionForArch(storageController, QemuCommandBuilder.storageControllerOptionsForArch(archCode))
                                                        nicModel = QemuCommandBuilder.coerceOptionForArch(nicModel, QemuCommandBuilder.nicModelOptionsForArch(archCode))
                                                        usbController = QemuCommandBuilder.coerceOptionForArch(usbController, QemuCommandBuilder.usbControllerOptionsForArch(archCode))
                                                        hidDeviceMode = QemuCommandBuilder.coerceOptionForArch(hidDeviceMode, QemuCommandBuilder.hidDeviceModeOptionsForArch(archCode))
                                                    },
                                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("arch_toggle_$archCode")
                                                )
                                            }
                                        }
                                    }

                                    CategorySectionCard(
                                        title = "Installer ISO, Media & Quick Disk",
                                        icon = Icons.Default.Album,
                                        accentSecondary = true
                                    ) {
                                        if (activeDetectedOs != null) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .snapVmSunkenPanel(tokens, containerColor = tokens.chipSelectedContainerColor.copy(alpha = 0.35f))
                                                    .padding(10.dp)
                                                    .testTag("iso_auto_detected_card"),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.CheckCircle,
                                                        contentDescription = "Detected OS",
                                                        tint = tokens.secondaryAccent,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Text(
                                                        text = "Detected: ${activeDetectedOs.displayTitle}",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        color = tokens.textPrimary
                                                    )
                                                }
                                                Text(
                                                    text = activeDetectedOs.detectionSource,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = tokens.textSecondary
                                                )
                                                Text(
                                                    text = "Hardware: ${activeDetectedOs.hardwareSummary}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = tokens.primaryAccent
                                                )
                                            }
                                        }

                                        SafPickerRow(
                                            title = "Primary Disk or Boot ISO (.qcow2, .iso, .img) *",
                                            pickedFile = pickedPrimary,
                                            buttonLabel = "Pick File",
                                            testTag = "pick_primary_image_button",
                                            onPickClick = { onPickFile(SafPickerTarget.PRIMARY_IMAGE) }
                                        )
                                        SafPickerRow(
                                            title = "Installer / VirtIO Driver ISO (cdrom0)",
                                            pickedFile = effectiveDriverIso,
                                            isAutoLinked = pickedDriver == null && effectiveDriverIso != null,
                                            buttonLabel = "Pick ISO",
                                            testTag = "pick_driver_iso_button",
                                            onPickClick = { onPickFile(SafPickerTarget.DRIVER_ISO) }
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            FilledTonalButton(
                                                onClick = { onPickFile(SafPickerTarget.DRIVER_ISO) },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 44.dp)
                                                    .testTag("pick_device_drivers_iso_button")
                                            ) {
                                                Icon(Icons.Default.Storage, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text(
                                                    text = "Drivers ISO",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    softWrap = false
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = onAttachVirtioDriversIso,
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 44.dp)
                                                    .testTag("attach_virtio_drivers_iso_button")
                                            ) {
                                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = if (autoLinkedVirtioWinIso != null) "VirtIO ISO Ready" else "VirtIO ISO",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    softWrap = false
                                                )
                                            }
                                        }
                                        SafPickerRow(
                                            title = "Custom Extracted Driver ISO (cdrom1 • Secondary)",
                                            pickedFile = effectiveCustomDriverIso,
                                            isAutoLinked = pickedCustomDriver == null && effectiveCustomDriverIso != null,
                                            buttonLabel = "Pick Driver ISO",
                                            testTag = "pick_custom_driver_iso_button",
                                            onPickClick = { onPickFile(SafPickerTarget.CUSTOM_DRIVER_ISO) }
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .minimumInteractiveComponentSize()
                                                    .clickable { rememberCustomDriverDefault = !rememberCustomDriverDefault }
                                            ) {
                                                Checkbox(
                                                    checked = rememberCustomDriverDefault,
                                                    onCheckedChange = { rememberCustomDriverDefault = it },
                                                    modifier = Modifier.testTag("remember_custom_driver_default_checkbox")
                                                )
                                                Text(
                                                    text = "Default for VMVGA VMs",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = tokens.textSecondary
                                                )
                                            }
                                            if (pickedCustomDriver != null) {
                                                TextButton(
                                                    onClick = onClearCustomDriverIso,
                                                    modifier = Modifier.testTag("clear_custom_driver_iso_button")
                                                ) {
                                                    Text("Clear", style = MaterialTheme.typography.labelSmall)
                                                }
                                            } else if (globalDefaultCustomDriverIso != null) {
                                                TextButton(
                                                    onClick = onClearGlobalCustomDriverDefault,
                                                    modifier = Modifier.testTag("clear_global_custom_driver_default_button")
                                                ) {
                                                    Text("Forget Default", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                        Text(
                                            text = "Mounts alongside cdrom0 on a second AHCI/IDE drive so your OS ISO stays plugged in. Cached in files/driver_isos/. Win7 VirtIO: virtio-win-0.1.173-9.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                        if (createdLocalDisks.isNotEmpty()) {
                                            Text(
                                                text = "Or tap a local virtual disk to attach:",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.textSecondary
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                createdLocalDisks.take(4).forEach { diskInfo ->
                                                    val selected = pickedPrimary?.uriString == diskInfo.uriOrPath
                                                    FilterChip(
                                                        selected = selected,
                                                        onClick = { onSelectExistingCreatedDisk(diskInfo) },
                                                        label = {
                                                            Text(
                                                                "${diskInfo.displayName} (${diskInfo.detectedFormat})",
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
                                        if (pickedPrimary == null) {
                                            FilledTonalButton(
                                                onClick = {
                                                    onCreateInlineVirtualDisk(
                                                        inlineDiskName,
                                                        inlineDiskFormat,
                                                        inlineDiskSizeGb.roundToInt(),
                                                        inlineClusterKb,
                                                        inlinePrealloc,
                                                        inlineLazyRefcounts
                                                    )
                                                },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .testTag("basics_quick_create_disk_button")
                                            ) {
                                                Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = "1-Tap Create & Attach ${inlineDiskSizeGb.roundToInt()} GB .$inlineDiskFormat Disk",
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        } else {
                                            Button(
                                                onClick = { onCreateVm(buildRequest(launchNow = true, primary = pickedPrimary)) },
                                                colors = snapVmPrimaryButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .testTag("basics_launch_vm_button")
                                            ) {
                                                Icon(Icons.Default.PlayArrow, contentDescription = "Launch Machine", modifier = Modifier.size(20.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Ready! Launch Machine Now", fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { activeCategory = 3 },
                                            shape = tokens.buttonShape(),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 44.dp)
                                        ) {
                                            Icon(Icons.Default.Storage, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Customize Disk Size & Controller in Storage Tab")
                                        }
                                    }
                                }

                                // TAB 2: CPU
                                1 -> {
                                    CategorySectionCard(
                                        title = "vCPU Cores & Processor Silicon ($architecture)",
                                        icon = Icons.Default.Memory
                                    ) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("vCPU Cores (-smp)", style = MaterialTheme.typography.labelMedium)
                                            Text(
                                                "${coresSlider.roundToInt()} / $maxCores",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = tokens.primaryAccent,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Slider(
                                            value = coresSlider,
                                            onValueChange = { coresSlider = it },
                                            valueRange = 1f..maxCores.toFloat(),
                                            steps = (maxCores - 2).coerceAtLeast(0),
                                            colors = SliderDefaults.colors(
                                                thumbColor = tokens.primaryAccent,
                                                activeTrackColor = tokens.primaryAccent
                                            )
                                        )

                                        Text("Compatible CPU Profiles ($architecture):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.cpuModelOptionsForArch(architecture).forEach { (cpuId, cpuLabel) ->
                                                val selected = cpuModel == cpuId
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { cpuModel = cpuId },
                                                    label = { Text(cpuLabel, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("cpu_model_chip_$cpuId")
                                                )
                                            }
                                        }
                                    }

                                    CategorySectionCard(
                                        title = "Hypervisor Acceleration, Scheduling & CPU Flags",
                                        icon = Icons.Default.Bolt,
                                        accentSecondary = true
                                    ) {
                                        ToggleRow("Native Speed Engine (pauth-impdef + OOM Governor)", nativeSpeedMode) { nativeSpeedMode = it }
                                        ToggleRow("Use KVM if /dev/kvm accessible (${preFlight.kvmAccessible})", useKvm) { useKvm = it }
                                        ToggleRow("Pin QEMU to Big/Prime CPU Cores (taskset)", pinPerformanceCores) { pinPerformanceCores = it }
                                        ToggleRow(
                                            label = "High-Priority Emulation (nice boost, SELinux-safe)",
                                            checked = highPriorityEmulation,
                                            testTag = "create_vm_high_priority_toggle"
                                        ) { highPriorityEmulation = it }
                                        Text(
                                            "TCG Translation Block Cache (tb-size, Auto clamps safely to free RAM):",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.TCG_TB_SIZE_OPTIONS.forEach { (tbMb, tbLabel) ->
                                                val selected = tcgTbSizeMb == tbMb
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { tcgTbSizeMb = tbMb },
                                                    label = { Text(tbLabel, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("create_cpu_tb_size_chip_$tbMb")
                                                )
                                            }
                                        }
                                        if (architecture == QemuCommandBuilder.ARCH_AARCH64) {
                                            ToggleRow("ARM64 GICv3 Interrupt Controller", gicVersion == 3) { gicVersion = if (it) 3 else 2 }
                                        } else {
                                            ToggleRow("Disable Legacy HPET Timer (hpet=off)", noHpetOnX86) { noHpetOnX86 = it }
                                            ToggleRow("Windows Hyper-V Enlightenments (hv-time/hv-vapic)", hyperVEnlightenments) { hyperVEnlightenments = it }
                                            ToggleRow(
                                                label = "Legacy XP / XP x64 ACPI Mode (i440FX pc + simple CPU)",
                                                checked = legacyXpAcpiMode,
                                                testTag = "create_vm_legacy_xp_acpi_toggle"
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
                                                    virglOpenGlEs = false
                                                }
                                            }
                                            ToggleRow(
                                                label = "Disable ACPI (-no-acpi, fixes XP BSOD 0x000000A5)",
                                                checked = disableAcpi,
                                                testTag = "create_vm_disable_acpi_toggle"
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
                                            label = { Text("Extra CPU Flags (e.g. pmu=off)") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }

                                // TAB 3: MEMORY & SPEED
                                2 -> {
                                    CategorySectionCard(
                                        title = "Guest RAM & Memory Preallocation",
                                        icon = Icons.Default.Speed
                                    ) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("Guest Memory (-m)", style = MaterialTheme.typography.labelMedium)
                                            Text(
                                                "${ramSliderMb.roundToInt()} MB",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = tokens.secondaryAccent,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Slider(
                                            value = ramSliderMb,
                                            onValueChange = { ramSliderMb = (it / 256f).roundToInt() * 256f },
                                            valueRange = 256f..maxRamMb.toFloat(),
                                            colors = SliderDefaults.colors(
                                                thumbColor = tokens.secondaryAccent,
                                                activeTrackColor = tokens.secondaryAccent
                                            )
                                        )
                                        ToggleRow(
                                            label = "Pre-Launch RAM Boost (Safe Cache Trim)",
                                            checked = preLaunchRamBoostEnabled,
                                            testTag = "create_pre_launch_ram_boost_toggle"
                                        ) { preLaunchRamBoostEnabled = it }
                                        Text(
                                            text = "Trims safe non-system background caches & UI heap pages before launch (keeps -overcommit mem-lock=off & lazy memfd paging, never -mem-prealloc). Never touches SystemUI, keyboard, launcher, or OS services.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary
                                        )
                                        ToggleRow("VirtIO Dynamic Memory Balloon", virtioBalloonEnabled) { virtioBalloonEnabled = it }
                                    }

                                    CategorySectionCard(
                                        title = "MTTCG JIT Translation Cache & Entropy / Timers",
                                        icon = Icons.Default.Bolt,
                                        accentSecondary = true
                                    ) {
                                        Text("MTTCG JIT Translation Cache (tb-size):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.TCG_TB_SIZE_OPTIONS.forEach { (tbMb, tbLabel) ->
                                                val selected = tcgTbSizeMb == tbMb
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { tcgTbSizeMb = tbMb },
                                                    label = { Text(tbLabel, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("tb_size_chip_$tbMb")
                                                )
                                            }
                                        }
                                        ToggleRow("VirtIO-RNG Entropy Accelerator", virtioRngEnabled) { virtioRngEnabled = it }
                                        ToggleRow("Host-Synchronized RTC Clock (-rtc clock=host)", rtcHostClock) { rtcHostClock = it }
                                        ToggleRow("Auto Warm-Boot 3s Resume (loadvm)", autoWarmResumeEnabled) { autoWarmResumeEnabled = it }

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
                                                    modifier = Modifier.testTag("create_l2_cache_chip_$mb")
                                                )
                                            }
                                        }
                                    }
                                }

                                // TAB 4: STORAGE
                                3 -> {
                                    CategorySectionCard(
                                        title = "Built-In Virtual Disk Creator",
                                        icon = Icons.Default.Storage,
                                        accentSecondary = true
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Target: $diskTargetDirectoryName",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = tokens.primaryAccent,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            OutlinedButton(
                                                onClick = { showInlineDiskCreator = !showInlineDiskCreator },
                                                shape = tokens.buttonShape(),
                                                modifier = Modifier.testTag("toggle_inline_disk_creator_button")
                                            ) {
                                                Text(if (showInlineDiskCreator) "Hide" else "Open", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }

                                        AnimatedVisibility(visible = showInlineDiskCreator) {
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    OutlinedButton(
                                                        onClick = onPickDiskTargetDirectoryClick,
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier.testTag("vm_sheet_pick_disk_dir_button")
                                                    ) {
                                                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text("Pick Folder", style = MaterialTheme.typography.labelSmall)
                                                    }
                                                    OutlinedButton(
                                                        onClick = onResetDiskTargetDirectoryClick,
                                                        shape = tokens.buttonShape()
                                                    ) {
                                                        Text("Internal", style = MaterialTheme.typography.labelSmall)
                                                    }
                                                }

                                                OutlinedTextField(
                                                    value = inlineDiskName,
                                                    onValueChange = { inlineDiskName = it },
                                                    label = { Text("New Disk Filename") },
                                                    singleLine = true,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .testTag("inline_disk_name_input")
                                                )

                                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    listOf("qcow2", "raw", "vmdk", "vhdx").forEach { fmt ->
                                                        val selected = inlineDiskFormat == fmt
                                                        FilterChip(
                                                            selected = selected,
                                                            onClick = { inlineDiskFormat = fmt },
                                                            label = { Text(".$fmt", style = MaterialTheme.typography.labelSmall) },
                                                            colors = snapVmFilterChipColors(tokens),
                                                            border = snapVmFilterChipBorder(tokens, selected),
                                                            shape = tokens.buttonShape()
                                                        )
                                                    }
                                                    if (inlineDiskFormat == "qcow2") {
                                                        listOf(64 to "64K", 128 to "128K", 1024 to "1M").forEach { (kb, lbl) ->
                                                            val selected = inlineClusterKb == kb
                                                            FilterChip(
                                                                selected = selected,
                                                                onClick = { inlineClusterKb = kb },
                                                                label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                                colors = snapVmFilterChipColors(tokens),
                                                                border = snapVmFilterChipBorder(tokens, selected),
                                                                shape = tokens.buttonShape()
                                                            )
                                                        }
                                                    }
                                                }
                                                if (inlineDiskFormat == "qcow2") {
                                                    Text(
                                                        "Preallocate Disk (Faster Writes):",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = tokens.textSecondary
                                                    )
                                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        listOf(
                                                            "off" to "Sparse (Off)",
                                                            "metadata" to "Metadata (Fast)",
                                                            "falloc" to "Full (falloc)"
                                                        ).forEach { (mode, lbl) ->
                                                            val selected = inlinePrealloc == mode
                                                            FilterChip(
                                                                selected = selected,
                                                                onClick = { inlinePrealloc = mode },
                                                                label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                                colors = snapVmFilterChipColors(tokens),
                                                                border = snapVmFilterChipBorder(tokens, selected),
                                                                shape = tokens.buttonShape(),
                                                                modifier = Modifier.testTag("inline_prealloc_chip_$mode")
                                                            )
                                                        }
                                                    }
                                                }

                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text("Virtual Capacity", style = MaterialTheme.typography.labelSmall)
                                                    Text(
                                                        "${inlineDiskSizeGb.roundToInt()} GB",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = tokens.secondaryAccent,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                                Slider(
                                                    value = inlineDiskSizeGb,
                                                    onValueChange = { inlineDiskSizeGb = it },
                                                    valueRange = 2f..256f,
                                                    colors = SliderDefaults.colors(
                                                        thumbColor = tokens.secondaryAccent,
                                                        activeTrackColor = tokens.secondaryAccent
                                                    )
                                                )

                                                Button(
                                                    onClick = {
                                                        onCreateInlineVirtualDisk(
                                                            inlineDiskName,
                                                            inlineDiskFormat,
                                                            inlineDiskSizeGb.roundToInt(),
                                                            inlineClusterKb,
                                                            inlinePrealloc,
                                                            inlineLazyRefcounts
                                                        )
                                                    },
                                                    colors = snapVmPrimaryButtonColors(tokens),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .testTag("inline_create_and_attach_disk_button")
                                                ) {
                                                    Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        "Create & Attach .$inlineDiskFormat (${inlineDiskSizeGb.roundToInt()} GB)",
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }

                                        if (createdLocalDisks.isNotEmpty()) {
                                            Text("Attach Existing Local Disk:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                createdLocalDisks.take(6).forEach { diskInfo ->
                                                    val selected = pickedPrimary?.uriString == diskInfo.uriOrPath
                                                    FilterChip(
                                                        selected = selected,
                                                        onClick = { onSelectExistingCreatedDisk(diskInfo) },
                                                        label = { Text("${diskInfo.displayName} (${diskInfo.detectedFormat})", style = MaterialTheme.typography.labelSmall) },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, selected),
                                                        shape = tokens.buttonShape()
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    CategorySectionCard(
                                        title = "Storage Bus, Cache, AIO & I/O Acceleration",
                                        icon = Icons.Default.FolderOpen
                                    ) {
                                        Text(
                                            "Auto keeps Windows 7/Vista on AHCI/SATA (avoids 0x7B BSOD). Linux & Win 10/11 can opt into VirtIO-SCSI or NVMe.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.secondaryAccent
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.storageControllerOptionsForArch(architecture).forEach { (ctrlId, ctrlLabel) ->
                                                val selected = storageController == ctrlId
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { storageController = ctrlId },
                                                    label = { Text(ctrlLabel, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("storage_ctrl_chip_$ctrlId")
                                                )
                                            }
                                        }

                                        Text("Disk Cache & Async I/O:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            listOf("unsafe" to "unsafe (Fastest)", "writeback" to "writeback", "none" to "none").forEach { (cMode, lbl) ->
                                                val selected = diskCacheMode == cMode
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { diskCacheMode = cMode },
                                                    label = { Text("cache=$lbl", style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("cache_mode_chip_$cMode")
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

                                        ToggleRow("Dedicated Async IOThread (-object iothread)", ioThreadEnabled) { ioThreadEnabled = it }
                                        ToggleRow("VirtIO Multi-Queue Block/SCSI", virtioMultiQueue) { virtioMultiQueue = it }
                                        ToggleRow("Sparse TRIM / Zero-Detect (discard=unmap)", fastTrimDiscard) { fastTrimDiscard = it }
                                    }
                                }

                                // TAB 5: GPU & DISPLAY
                                4 -> {
                                    CategorySectionCard(
                                        title = "Windows Real 3D GPU Profiles (Per Windows Version — No Code 43)",
                                        icon = Icons.Default.Bolt,
                                        accentSecondary = true
                                    ) {
                                        Text(
                                            text = "Pick the real hardware 3D GPU that matches your OS. Stock vmware-svga is 2D-only SVGA-II (PCI 15AD:0405, causes Code 43 with VMware WDDM vm3d). Use 'Win7/Vista Aero (VMVGA+DXVK)' for QEMU 11.2.0 VMVGA + standalone INF 8.17.03 Aero Glass (or Linux vmwgfx), or VirtIO-VGA VirGL / Vulkan Venus for VirtIO 3D.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            FilledTonalButton(
                                                onClick = {
                                                    vGpuEnabled = true
                                                    enable3dAcceleration = true
                                                    virglOpenGlEs = true
                                                    turnipZinkEnabled = true
                                                    vgaCard = if (architecture == QemuCommandBuilder.ARCH_AARCH64) "virtio-gpu-gl-pci" else "win7-aero-virgl"
                                                    gpuAccelMode = "VIRGL_OPENGL_ES"
                                                    usbController = if (architecture == QemuCommandBuilder.ARCH_AARCH64) "qemu-xhci" else "piix3-usb-uhci"
                                                    hidDeviceMode = "USB_TABLET_KBD"
                                                    onAttachVirtioDriversIso()
                                                },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("create_vm_enable_win7_aero_virgl_button")
                                            ) {
                                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Win7 Real 3D (VirGL viogpu3d)", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    vGpuEnabled = true
                                                    enable3dAcceleration = true
                                                    virglOpenGlEs = true
                                                    turnipZinkEnabled = true
                                                    vgaCard = if (architecture == QemuCommandBuilder.ARCH_AARCH64) "virtio-gpu-gl-pci" else "virtio-vga-gl"
                                                    gpuAccelMode = "VIRGL_OPENGL_ES"
                                                    onAttachVirtioDriversIso()
                                                },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("create_vm_enable_win10_11_virgl_button")
                                            ) {
                                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Win10/11 Real 3D (VirGL GL)", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    vGpuEnabled = true
                                                    enable3dAcceleration = true
                                                    virglOpenGlEs = true
                                                    turnipZinkEnabled = true
                                                    vgaCard = if (architecture == QemuCommandBuilder.ARCH_AARCH64) "virtio-gpu-gl-venus" else "virtio-vga-venus"
                                                    gpuAccelMode = "VULKAN_VENUS"
                                                    onAttachVirtioDriversIso()
                                                },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("create_vm_enable_win10_11_venus_button")
                                            ) {
                                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Win10/11 Vulkan 3D (Venus)", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    vGpuEnabled = true
                                                    enable3dAcceleration = true
                                                    virglOpenGlEs = false
                                                    turnipZinkEnabled = false
                                                    vgaCard = if (architecture == QemuCommandBuilder.ARCH_AARCH64) "virtio-gpu-pci" else "qxl-vga"
                                                    gpuAccelMode = "AERO_WDDM_3D"
                                                    onAttachVirtioDriversIso()
                                                },
                                                colors = snapVmTonalButtonColors(tokens),
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("create_vm_enable_aero_3d_svga_button")
                                            ) {
                                                Icon(Icons.Default.DisplaySettings, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Win7 Safe QXL 128MB + SoftGPU", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    vGpuEnabled = true
                                                    enable3dAcceleration = true
                                                    virglOpenGlEs = false
                                                    turnipZinkEnabled = false
                                                    vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK
                                                    gpuAccelMode = "AERO_WDDM_3D"
                                                    displayResolution = "1280x800"
                                                    tcgTbSizeMb = maxOf(tcgTbSizeMb, 1024)
                                                    if (osFamily.equals("Windows", ignoreCase = true) && architecture != QemuCommandBuilder.ARCH_AARCH64) {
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
                                                    .testTag("create_vm_enable_vmvga_aero_dxvk_button")
                                            ) {
                                                Icon(Icons.Default.DisplaySettings, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Win7/Vista Aero (VMVGA+DXVK)", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    vGpuEnabled = true
                                                    enable3dAcceleration = false
                                                    virglOpenGlEs = false
                                                    turnipZinkEnabled = false
                                                    vgaCard = "vmware-svga"
                                                    gpuAccelMode = "VIRTIO_2D"
                                                },
                                                shape = tokens.buttonShape(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("create_vm_enable_xp_svga2_button")
                                            ) {
                                                Icon(Icons.Default.DisplaySettings, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Win98/XP 2D (SVGA-II XPDM)", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                                            }
                                        }
                                        if (vgaCard == QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK) {
                                            val vmvgaCap = remember(architecture) {
                                                QemuNextGenGpuAndAeroEngine.probeQemuNextGenCapabilities(sheetContext, architecture)
                                            }
                                            var aeroIsoStatus by remember { mutableStateOf<String?>(null) }
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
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
                                                    .testTag("create_vm_vmvga_status_card")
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
                                                                .testTag("create_vm_vmvga_help_button")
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
                                                                    vGpuEnabled = true
                                                                    enable3dAcceleration = true
                                                                },
                                                                label = { Text(modeLabel, style = MaterialTheme.typography.labelSmall) },
                                                                colors = snapVmFilterChipColors(tokens),
                                                                border = snapVmFilterChipBorder(tokens, sel),
                                                                shape = tokens.buttonShape(),
                                                                modifier = Modifier.testTag("create_vm_vgpu_chip_$modeId")
                                                            )
                                                        }
                                                    }
                                                    FilledTonalButton(
                                                        onClick = {
                                                            val res = runCatching {
                                                                QemuNextGenGpuAndAeroEngine.generateAeroHelperIso(sheetContext, "new_vm")
                                                            }.getOrNull()
                                                            if (res != null) {
                                                                unattendedIsoPath = res.isoFile.absolutePath
                                                                aeroIsoStatus = "Attached ${res.volumeLabel} (${res.isoFile.name}) — run SETUP_AERO.CMD inside Windows or VMWGFX_CHECK.SH in Linux."
                                                            } else {
                                                                aeroIsoStatus = "Failed to package AEROTOOLS ISO."
                                                            }
                                                        },
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier
                                                            .heightIn(min = 48.dp)
                                                            .testTag("create_vm_generate_aerotools_iso_button")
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
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = "Hardware Notice: QEMU's vmware-svga only emulates 2D SVGA-II (PCI 15AD:0405, no SVGA_CAP_3D, no SVGA3 15AD:0406). VMware WDDM 3D drivers (vm3d) will fail with Code 43 on Win7/10/11. Tap 'Win7 Real 3D (VirGL viogpu3d)' or 'Win10/11 Real 3D (VirGL GL)' for genuine hardware 3D!",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                    modifier = Modifier.padding(10.dp)
                                                )
                                            }
                                        }
                                    }

                                    CategorySectionCard(
                                        title = "Graphics Adapter, 3D Pipeline & Resolution",
                                        icon = Icons.Default.DisplaySettings
                                    ) {
                                        Text(
                                            text = "Host GPU: ${hostSpecs.vulkanVersionLabel} • OpenGL ES ${hostSpecs.openGlEsVersion} • Turnip: ${if (hostSpecs.adrenoTurnipDetected) "DETECTED" else "System"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.primaryAccent
                                        )

                                        ToggleRow("VirtIO GPU Enabled", vGpuEnabled) { vGpuEnabled = it }
                                        ToggleRow("Enable 3D Acceleration (VirGL / GL4ES / Turnip / Aero WDDM)", enable3dAcceleration) {
                                            enable3dAcceleration = it
                                            virglOpenGlEs = it
                                            if (it && gpuAccelMode == "VIRTIO_2D") gpuAccelMode = "VIRGL_OPENGL_ES"
                                        }
                                        ToggleRow("Mesa Turnip Vulkan + Zink", turnipZinkEnabled) { turnipZinkEnabled = it }

                                        Text("Virtual GPU Pipeline:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.GPU_ACCEL_MODES.forEach { (gpuId, gpuLabel) ->
                                                val selected = gpuAccelMode == gpuId
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = {
                                                        gpuAccelMode = gpuId
                                                        vGpuEnabled = true
                                                        virglOpenGlEs = gpuId != "VIRTIO_2D"
                                                        if (gpuId == "ZINK_TURNIP") turnipZinkEnabled = true
                                                    },
                                                    label = { Text(gpuLabel, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("gpu_mode_chip_$gpuId")
                                                )
                                            }
                                        }

                                        Text("Compatible Graphics Cards ($architecture):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.vgaCardOptionsForArch(architecture).forEach { (cardId, cardLabel) ->
                                                val selected = vgaCard == cardId
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = {
                                                        vgaCard = cardId
                                                        if (cardId == QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK) {
                                                            vGpuEnabled = true
                                                            enable3dAcceleration = true
                                                            virglOpenGlEs = false
                                                            turnipZinkEnabled = false
                                                            gpuAccelMode = "AERO_WDDM_3D"
                                                            displayResolution = "1280x800"
                                                            tcgTbSizeMb = maxOf(tcgTbSizeMb, 1024)
                                                        }
                                                    },
                                                    label = { Text(cardLabel, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("vga_card_chip_$cardId")
                                                )
                                            }
                                        }

                                        VramSizeSelectorRow(
                                            vgaCard = vgaCard,
                                            selectedVramMb = vramMb,
                                            isAero3dActive = enable3dAcceleration ||
                                                gpuAccelMode == "AERO_WDDM_3D" ||
                                                QemuNextGenGpuAndAeroEngine.isExplicitVgpuOverride(gpuAccelMode),
                                            tagPrefix = "create_vm",
                                            onSelectVramMb = { vramMb = it }
                                        )

                                        Text("Guest Display Resolution (Standard):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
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
                                                    modifier = Modifier.testTag("vm_create_res_$res")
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
                                                    modifier = Modifier.testTag("vm_create_uw_res_$res")
                                                )
                                            }
                                        }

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
                                                    .testTag("create_vm_display_help_button")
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
                                                    modifier = Modifier.testTag("display_backend_$backend")
                                                )
                                            }
                                        }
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
                                                    modifier = Modifier.testTag("create_vm_refresh_${hz}hz")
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
                                                        createSheetCtx.getSharedPreferences("snapvm_studio_prefs", android.content.Context.MODE_PRIVATE)
                                                            .edit()
                                                            .putFloat("default_pointer_speed", spd)
                                                            .apply()
                                                    },
                                                    label = { Text("${String.format(java.util.Locale.US, "%.1fx", spd)}", style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, sel),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("create_pointer_speed_${(spd * 10).toInt()}")
                                                )
                                            }
                                        }
                                        OutlinedTextField(
                                            value = displayPortText,
                                            onValueChange = { displayPortText = it.filter { ch -> ch.isDigit() } },
                                            label = { Text("Display Port") },
                                            singleLine = true,
                                            modifier = Modifier.width(128.dp)
                                        )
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
                                                    modifier = Modifier.testTag("create_dex_res_${wh.first}x${wh.second}")
                                                )
                                            }
                                        }
                                        ToggleRow("Use Phone as DeX Trackpad & Controller", externalControllerMode) { externalControllerMode = it }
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
                                                    modifier = Modifier.testTag("create_render_scale_${if (sc < 0.9f) "075" else "100"}")
                                                )
                                            }
                                        }
                                    }
                                }

                                // TAB 6: AUDIO
                                5 -> {
                                    CategorySectionCard(
                                        title = "Guest Audio Hardware & Host Driver",
                                        icon = Icons.Default.VolumeUp,
                                        accentSecondary = true
                                    ) {
                                        val audioEnabled = !audioDevice.equals("none", ignoreCase = true)
                                        ToggleRow(
                                            label = "Enable Virtual Sound Card",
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
                                                QemuCommandBuilder.soundCardOptionsForArch(architecture).filter { it.first != "none" }.forEach { (devId, devLabel) ->
                                                    val selected = audioDevice == devId
                                                    FilterChip(
                                                        selected = selected,
                                                        onClick = { audioDevice = devId },
                                                        label = { Text(devLabel, style = MaterialTheme.typography.labelSmall) },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, selected),
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier.testTag("sound_card_chip_$devId")
                                                    )
                                                }
                                            }
                                            Text("Audio Output Driver (-audiodev):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                QemuCommandBuilder.AUDIO_BACKEND_OPTIONS.forEach { (backend, label) ->
                                                    val selected = audioBackend == backend
                                                    FilterChip(
                                                        selected = selected,
                                                        onClick = { audioBackend = backend },
                                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, selected),
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier.testTag("audio_backend_chip_$backend")
                                                    )
                                                }
                                            }
                                        }
                                        ToggleRow("Opt-in Host Microphone Bridge (16kHz PCM)", micPassthroughEnabled) { micPassthroughEnabled = it }
                                    }
                                }

                                // TAB 7: NETWORK
                                6 -> {
                                    CategorySectionCard(
                                        title = "Network Adapter & Port Forwarding ($architecture)",
                                        icon = Icons.Default.Lan
                                    ) {
                                        ToggleRow("Guest Internet & Ethernet (-netdev user)", ethernetEnabled) { ethernetEnabled = it }
                                        if (ethernetEnabled) {
                                            Text("Virtual NIC Model:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                QemuCommandBuilder.nicModelOptionsForArch(architecture).forEach { (nicId, nicLabel) ->
                                                    val selected = nicModel == nicId
                                                    FilterChip(
                                                        selected = selected,
                                                        onClick = { nicModel = nicId },
                                                        label = { Text(nicLabel, style = MaterialTheme.typography.labelSmall) },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, selected),
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier.testTag("nic_model_chip_$nicId")
                                                    )
                                                }
                                            }
                                            OutlinedTextField(
                                                value = portForwardRules,
                                                onValueChange = { portForwardRules = it },
                                                label = { Text("Port Forwarding (hostfwd)") },
                                                singleLine = true,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("input_port_forward_rules")
                                            )
                                            Text("1-Tap Port Forward Presets:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                listOf(
                                                    "+ RDP 3389" to "tcp::3389-:3389",
                                                    "+ SSH 22" to "tcp::2222-:22",
                                                    "+ HTTP 80" to "tcp::8080-:80"
                                                ).forEach { (lbl, rule) ->
                                                    val active = portForwardRules.contains(rule)
                                                    FilterChip(
                                                        selected = active,
                                                        onClick = {
                                                            val parts = portForwardRules.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                                                            if (active) parts.removeAll { it == rule } else parts.add(rule)
                                                            portForwardRules = parts.joinToString(",")
                                                        },
                                                        label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                        colors = snapVmFilterChipColors(tokens),
                                                        border = snapVmFilterChipBorder(tokens, active),
                                                        shape = tokens.buttonShape(),
                                                        modifier = Modifier.testTag("create_portfwd_preset_${rule.substringAfterLast(':')}")
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    CategorySectionCard(
                                        title = "Host Shared Folder (VirtIO-9p / SMB)",
                                        icon = Icons.Default.FolderOpen,
                                        accentSecondary = true
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("Shared Directory", style = MaterialTheme.typography.labelSmall, color = tokens.primaryAccent)
                                                Text(
                                                    text = pickedSharedFolder?.second ?: "None selected",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = tokens.textPrimary
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = onPickSharedFolder,
                                                shape = tokens.buttonShape(),
                                                modifier = Modifier.testTag("pick_shared_folder_button")
                                            ) {
                                                Text("Pick Folder", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf("virtio-9p", "smb").forEach { mode ->
                                                val selected = sharedFolderMode == mode
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { sharedFolderMode = mode },
                                                    label = { Text(mode, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }
                                    }
                                }

                                // TAB 8: USB & INPUT
                                7 -> {
                                    CategorySectionCard(
                                        title = "USB Host Controller & HID Pointer ($architecture)",
                                        icon = Icons.Default.Usb
                                    ) {
                                        Text("USB Host Controller ($architecture):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.usbControllerOptionsForArch(architecture).forEach { (usbId, usbLabel) ->
                                                val selected = usbController == usbId
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { usbController = usbId; usbXhciEnabled = usbId != "none" },
                                                    label = { Text(usbLabel, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("usb_ctrl_chip_$usbId")
                                                )
                                            }
                                        }

                                        Text("HID Input Mode ($architecture):", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.hidDeviceModeOptionsForArch(architecture).forEach { (hidId, hidLabel) ->
                                                val selected = hidDeviceMode == hidId
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { hidDeviceMode = hidId },
                                                    label = { Text(hidLabel, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("hid_mode_chip_$hidId")
                                                )
                                            }
                                        }

                                        ToggleRow("VirtIO HID Keyboard/Tablet PCI", virtioInputEnabled) { virtioInputEnabled = it }
                                        ToggleRow("QEMU Guest Agent (org.qemu.guest_agent.0)", guestAgentEnabled) { guestAgentEnabled = it }
                                    }
                                }

                                // TAB 9: BIOS & TPM
                                8 -> {
                                    CategorySectionCard(
                                        title = "BIOS, UEFI, Boot Order & Security TPM 2.0",
                                        icon = Icons.Default.Security
                                    ) {
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            QemuCommandBuilder.bootloaderOptionsForArch(architecture).forEach { (modeId, modeLabel) ->
                                                val selected = bootloaderMode == modeId
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { bootloaderMode = modeId },
                                                    label = { Text(modeLabel, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("bootloader_chip_$modeId")
                                                )
                                            }
                                        }

                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            listOf("AUTO" to "Auto-Link BIOS", "CUSTOM_SAF" to "Custom SAF BIOS", "NONE" to "Built-in Default").forEach { (opt, lbl) ->
                                                val selected = biosFirmwareOption == opt
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { biosFirmwareOption = opt },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape(),
                                                    modifier = Modifier.testTag("bios_option_chip_$opt")
                                                )
                                            }
                                        }

                                        if (biosFirmwareOption != "NONE") {
                                            SafPickerRow(
                                                title = "BIOS / UEFI Firmware File (-bios)",
                                                pickedFile = effectiveBios,
                                                isAutoLinked = pickedBios == null && effectiveBios != null,
                                                buttonLabel = "Pick BIOS",
                                                testTag = "pick_bios_button",
                                                onPickClick = { onPickFile(SafPickerTarget.UEFI_BIOS) }
                                            )
                                        }

                                        Text("Boot Device Priority:", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            listOf("dc" to "ISO -> Disk", "cd" to "Disk -> ISO", "c" to "Disk Only", "d" to "ISO Only", "ncd" to "PXE Net First").forEach { (orderCode, lbl) ->
                                                val selected = bootOrder == orderCode
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { bootOrder = orderCode },
                                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                    colors = snapVmFilterChipColors(tokens),
                                                    border = snapVmFilterChipBorder(tokens, selected),
                                                    shape = tokens.buttonShape()
                                                )
                                            }
                                        }

                                        ToggleRow("Enable BIOS/UEFI Boot Menu (-boot menu=on)", bootMenuEnabled) { bootMenuEnabled = it }
                                        ToggleRow("Windows 11 TPM 2.0 / RAM / SecureBoot Auto-Bypass (OEMDRV)", tpm2Enabled) { tpm2Enabled = it }
                                        if (architecture != QemuCommandBuilder.ARCH_AARCH64) {
                                            ToggleRow(
                                                label = "Legacy XP / XP x64 ACPI Mode (i440FX pc + simple CPU)",
                                                checked = legacyXpAcpiMode,
                                                testTag = "create_vm_bios_legacy_xp_acpi_toggle"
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
                                                testTag = "create_vm_bios_disable_acpi_toggle"
                                            ) { enabled ->
                                                disableAcpi = enabled
                                                if (enabled) legacyXpAcpiMode = true
                                            }
                                        }

                                        AnimatedVisibility(visible = bootloaderMode == "DIRECT_LINUX_KERNEL" || pickedKernel != null) {
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                SafPickerRow("Linux Kernel (-kernel)", pickedKernel, buttonLabel = "Pick", testTag = "pick_kernel_button") { onPickFile(SafPickerTarget.KERNEL_FILE) }
                                                SafPickerRow("Initrd (-initrd)", pickedInitrd, buttonLabel = "Pick", testTag = "pick_initrd_button") { onPickFile(SafPickerTarget.INITRD_FILE) }
                                                SafPickerRow("Device Tree (-dtb)", pickedDtb, buttonLabel = "Pick", testTag = "pick_dtb_button") { onPickFile(SafPickerTarget.DTB_FILE) }
                                                OutlinedTextField(
                                                    value = kernelCmdline,
                                                    onValueChange = { kernelCmdline = it },
                                                    label = { Text("Kernel Cmdline (-append)") },
                                                    singleLine = true,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .testTag("input_kernel_cmdline")
                                                )
                                            }
                                        }
                                    }
                                }

                                // TAB 10: CLI
                                9 -> {
                                    CategorySectionCard(
                                        title = "QEMU Parameters & CLI Command Line",
                                        icon = Icons.Default.Tune,
                                        accentSecondary = true
                                    ) {
                                        Text(
                                            text = "Live QEMU (11.1.4 stock / 11.2.0 VMVGA) arguments generated from your configured VM selections:",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary
                                        )

                                        val previewVm = remember(
                                            name, osFamily, engineType, architecture, coresSlider, ramSliderMb,
                                            pickedPrimary, effectiveDriverIso, effectiveCustomDriverIso, effectiveBios,
                                            vgaCard, virglOpenGlEs, enable3dAcceleration, displayBackend, displayPortText,
                                            storageController, nicModel, usbController, hidDeviceMode,
                                            performancePreset, tcgTbSizeMb, diskCacheMode, diskAioMode,
                                            bootloaderMode, bootOrder, bootMenuEnabled, cpuModel, customCliFlags,
                                            ethernetEnabled, portForwardRules, tpm2Enabled, audioDevice, audioBackend,
                                            l2CacheSizeMb, autoWarmResumeEnabled, useUnixSocketVnc,
                                            fastRdpMode, headlessNoVnc, dxvkHudEnabled, fexTsoMode, wineEsyncEnabled,
                                            dexDisplayWidth, dexDisplayHeight, externalControllerMode,
                                            legacyXpAcpiMode, disableAcpi, vramMb
                                        ) {
                                            com.ruralerides.snapvm.data.VirtualMachineEntity(
                                                name = name.ifBlank { "New VM" },
                                                osFamily = osFamily,
                                                engineType = engineType,
                                                architecture = architecture,
                                                cpuCores = coresSlider.roundToInt(),
                                                ramLimitMb = ramSliderMb.roundToInt(),
                                                primaryImageUri = pickedPrimary?.uriString ?: "primary_disk.qcow2",
                                                primaryImageName = pickedPrimary?.displayName ?: "primary_disk.qcow2",
                                                primaryImageFormat = pickedPrimary?.format ?: "qcow2",
                                                primaryImageSizeBytes = pickedPrimary?.sizeBytes ?: (inlineDiskSizeGb * 1024L * 1024L * 1024L).toLong(),
                                                driverIsoUri = effectiveDriverIso?.uriString,
                                                driverIsoName = effectiveDriverIso?.displayName,
                                                customDriverIsoUri = effectiveCustomDriverIso?.uriString,
                                                customDriverIsoName = effectiveCustomDriverIso?.displayName,
                                                uefiBiosUri = effectiveBios?.uriString,
                                                uefiBiosName = effectiveBios?.displayName,
                                                vGpuEnabled = vGpuEnabled,
                                                gpuAccelMode = gpuAccelMode,
                                                turnipZinkEnabled = turnipZinkEnabled,
                                                displayResolution = displayResolution,
                                                vgaCard = vgaCard,
                                                vramMb = vramMb,
                                                virglOpenGlEs = virglOpenGlEs,
                                                enable3dAcceleration = enable3dAcceleration,
                                                displayBackend = displayBackend,
                                                displayPort = parsedPort,
                                                storageController = storageController,
                                                nicModel = nicModel,
                                                usbController = usbController,
                                                hidDeviceMode = hidDeviceMode,
                                                performancePreset = performancePreset,
                                                tcgTbSizeMb = tcgTbSizeMb,
                                                diskCacheMode = diskCacheMode,
                                                diskAioMode = diskAioMode,
                                                bootloaderMode = bootloaderMode,
                                                bootOrder = bootOrder,
                                                bootMenuEnabled = bootMenuEnabled,
                                                cpuModel = cpuModel,
                                                audioDevice = audioDevice,
                                                audioBackend = audioBackend,
                                                ethernetEnabled = ethernetEnabled,
                                                portForwardRules = portForwardRules,
                                                tpm2Enabled = tpm2Enabled,
                                                customCliFlags = customCliFlags,
                                                l2CacheSizeMb = l2CacheSizeMb,
                                                autoWarmResumeEnabled = autoWarmResumeEnabled,
                                                displayRenderScale = displayRenderScale,
                                                useUnixSocketVnc = useUnixSocketVnc,
                                                micPassthroughEnabled = micPassthroughEnabled,
                                                dxvkHudEnabled = dxvkHudEnabled,
                                                fexTsoMode = fexTsoMode,
                                                wineEsyncEnabled = wineEsyncEnabled,
                                                dexDisplayWidth = dexDisplayWidth,
                                                dexDisplayHeight = dexDisplayHeight,
                                                externalControllerMode = externalControllerMode,
                                                fastRdpMode = fastRdpMode,
                                                headlessNoVnc = headlessNoVnc,
                                                legacyXpAcpiMode = legacyXpAcpiMode,
                                                disableAcpi = disableAcpi
                                            )
                                        }
                                        val context = androidx.compose.ui.platform.LocalContext.current
                                        val cliString = QemuCommandBuilder.generateCliPreview(
                                            vm = previewVm,
                                            primaryPath = pickedPrimary?.displayName ?: "primary_disk.qcow2",
                                            driverIsoPath = effectiveDriverIso?.displayName,
                                            uefiBiosPath = effectiveBios?.displayName,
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
                                                .testTag("copy_qemu_parameters_button")
                                        ) {
                                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Copy Configured QEMU Parameters")
                                        }

                                        OutlinedTextField(
                                            value = customCliFlags,
                                            onValueChange = { customCliFlags = it },
                                            label = { Text("QEMU Parameters Field (Custom Flags)") },
                                            placeholder = { Text("e.g. -no-reboot -snapshot") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("input_custom_cli_flags_tab6")
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.55f))

                        // Sticky Bottom Action Bar
                        if (effectivePrimaryForSave == null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Need a disk to boot:",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFFAB00),
                                    modifier = Modifier.weight(1f)
                                )
                                FilledTonalButton(
                                    onClick = {
                                        onCreateInlineVirtualDisk(
                                            inlineDiskName,
                                            inlineDiskFormat,
                                            inlineDiskSizeGb.roundToInt(),
                                            inlineClusterKb,
                                            inlinePrealloc,
                                            inlineLazyRefcounts
                                        )
                                    },
                                    colors = snapVmTonalButtonColors(tokens),
                                    shape = tokens.buttonShape(),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("footer_quick_disk_button")
                                ) {
                                    Text("Quick ${inlineDiskSizeGb.roundToInt()}G Disk", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = { onPickFile(SafPickerTarget.PRIMARY_IMAGE) },
                                    shape = tokens.buttonShape(),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("footer_pick_file_button")
                                ) {
                                    Text("Pick File", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                enabled = effectivePrimaryForSave != null && !isSelectedEngineBinaryMissing,
                                onClick = {
                                    effectivePrimaryForSave?.let { primary ->
                                        onCreateVm(buildRequest(launchNow = false, primary = primary))
                                    }
                                },
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("save_vm_button")
                            ) {
                                Text("Save VM", maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                            }

                            Button(
                                enabled = effectivePrimaryForSave != null && !isSelectedEngineBinaryMissing,
                                onClick = {
                                    effectivePrimaryForSave?.let { primary ->
                                        onCreateVm(buildRequest(launchNow = true, primary = primary))
                                    }
                                },
                                colors = snapVmPrimaryButtonColors(tokens),
                                shape = tokens.buttonShape(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1.35f)
                                    .heightIn(min = 48.dp)
                                    .testTag("save_and_launch_vm_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isSelectedEngineBinaryMissing) "Binary Not Bundled" else "Save & Launch",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    softWrap = false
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
private fun SetupStepPill(
    label: String,
    done: Boolean
) {
    val tokens = LocalSnapVmThemeTokens.current
    val bgColor = if (done) {
        tokens.chipSelectedContainerColor.copy(alpha = 0.85f)
    } else {
        tokens.elevatedSurfaceColor.copy(alpha = 0.85f)
    }
    val fgColor = if (done) {
        tokens.chipSelectedLabelColor
    } else {
        tokens.textSecondary
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(if (tokens.hasWin95Bevel) 0.dp else 999.dp))
            .background(bgColor)
            .border(
                width = 0.8.dp,
                color = if (done) tokens.primaryAccent.copy(alpha = 0.55f) else tokens.borderColor.copy(alpha = 0.45f),
                shape = RoundedCornerShape(if (tokens.hasWin95Bevel) 0.dp else 999.dp)
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (done) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(12.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fgColor,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
fun CategorySectionCard(
    title: String,
    icon: ImageVector,
    accentSecondary: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val accentColor = if (accentSecondary) tokens.secondaryAccent else tokens.primaryAccent
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmSunkenPanel(tokens, containerColor = tokens.elevatedSurfaceColor.copy(alpha = if (tokens.isAeroGlass) 0.68f else 0.78f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = accentColor,
                fontWeight = FontWeight.Bold
            )
        }
        content()
    }
}

@Composable
fun SafPickerRow(
    title: String,
    pickedFile: PickedSafFile?,
    isAutoLinked: Boolean = false,
    buttonLabel: String,
    testTag: String,
    onPickClick: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(tokens.nestedPanelShape())
            .background(tokens.cardContainerColor)
            .border(
                1.dp,
                if (pickedFile != null) tokens.secondaryAccent.copy(alpha = 0.65f) else tokens.borderColor.copy(alpha = 0.6f),
                tokens.nestedPanelShape()
            )
            .padding(10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.labelSmall, color = tokens.primaryAccent)
            Text(
                text = if (pickedFile != null) {
                    val autoBadge = if (isAutoLinked) "[Auto-Linked] " else ""
                    "$autoBadge${pickedFile.displayName} (${pickedFile.format} • ${DiskImageParser.formatSize(pickedFile.sizeBytes)})"
                } else {
                    "None selected — tap $buttonLabel"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (isAutoLinked) tokens.secondaryAccent else tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        OutlinedButton(
            onClick = onPickClick,
            shape = tokens.buttonShape(),
            modifier = Modifier.testTag(testTag)
        ) {
            Text(buttonLabel, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
fun ToggleRow(
    label: String,
    checked: Boolean,
    testTag: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .let { if (testTag != null) it.testTag(testTag) else it },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = tokens.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = snapVmSwitchColors(tokens)
        )
    }
}
