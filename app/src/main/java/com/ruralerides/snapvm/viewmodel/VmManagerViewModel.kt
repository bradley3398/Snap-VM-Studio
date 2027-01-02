package com.ruralerides.snapvm.viewmodel

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.update
import com.ruralerides.snapvm.data.AppDatabase
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.data.VirtualMachineRepository
import com.ruralerides.snapvm.data.VmSnapshotEntity
import com.ruralerides.snapvm.engine.AppStorageBreakdown
import com.ruralerides.snapvm.engine.ConsoleLogLine
import com.ruralerides.snapvm.engine.DiskImageInfo
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.EngineBuildKitManager
import com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator
import com.ruralerides.snapvm.engine.GuestKeyBackend
import com.ruralerides.snapvm.engine.GuestKeyboardRouter
import com.ruralerides.snapvm.engine.HostBenchmarkResult
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.WineAppCompatShims
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineToolsLauncher
import com.ruralerides.snapvm.engine.WineWindowSummary
import android.provider.OpenableColumns
import java.io.FileOutputStream
import com.ruralerides.snapvm.engine.BionicSoRepositoryManager
import com.ruralerides.snapvm.engine.CustomDllImportResult
import com.ruralerides.snapvm.engine.DetectedMissingDll
import com.ruralerides.snapvm.engine.SafeModeCrashPrompt
import com.ruralerides.snapvm.engine.SoInstallResult
import com.ruralerides.snapvm.engine.WineAppProfileStore
import com.ruralerides.snapvm.engine.WineBrowserReadinessManager
import com.ruralerides.snapvm.engine.WineBrowserReadinessReport
import com.ruralerides.snapvm.engine.WineMissingDllDetector
import com.ruralerides.snapvm.engine.IsoOsDetectionResult
import com.ruralerides.snapvm.engine.IsoOsDetector
import com.ruralerides.snapvm.engine.LocalPortProbeResult
import com.ruralerides.snapvm.engine.ManagedVmAssetState
import com.ruralerides.snapvm.engine.OnDemandEngineModuleStatus
import com.ruralerides.snapvm.engine.ProcTelemetryReader
import com.ruralerides.snapvm.engine.ProcessTelemetrySnapshot
import com.ruralerides.snapvm.engine.QemuBinaryProbeResult
import com.ruralerides.snapvm.engine.QemuBundledFileEntry
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuDiskCreator
import com.ruralerides.snapvm.engine.QemuFirmwareManager
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.engine.QemuPreFlightStatus
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.QemuProcessState
import com.ruralerides.snapvm.engine.QemuVmBundleManager
import com.ruralerides.snapvm.engine.QmpClient
import com.ruralerides.snapvm.engine.QmpLiveInspectorSnapshot
import com.ruralerides.snapvm.engine.SnapRealFirmwareEngine
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.ruralerides.snapvm.MainActivity
import com.ruralerides.snapvm.R
import com.ruralerides.snapvm.engine.AdaptiveRefreshRateHelper
import com.ruralerides.snapvm.engine.AndroidAudioInputBridge
import com.ruralerides.snapvm.engine.AssetDownloadPhase
import com.ruralerides.snapvm.engine.AudioLatencyMode
import com.ruralerides.snapvm.engine.BenchmarkCardRenderer
import com.ruralerides.snapvm.engine.BenchmarkFlexCardResult
import com.ruralerides.snapvm.engine.CvbiImportProgress
import com.ruralerides.snapvm.engine.DisplayShaderFilter
import com.ruralerides.snapvm.engine.AppUpdateManager
import com.ruralerides.snapvm.engine.AppUpdateUiState
import com.ruralerides.snapvm.engine.ExternalDisplayHelper
import com.ruralerides.snapvm.engine.ExternalDisplayInfo
import com.ruralerides.snapvm.engine.FolderToIsoMaker
import com.ruralerides.snapvm.engine.GamepadOverlayConfig
import com.ruralerides.snapvm.engine.QemuGuestAgentClient
import com.ruralerides.snapvm.engine.GuestSnapAndTextResult
import com.ruralerides.snapvm.engine.GuestTextCaptureHelper
import com.ruralerides.snapvm.engine.HardwareAutoRecommender
import com.ruralerides.snapvm.engine.HostBatterySnapshot
import com.ruralerides.snapvm.engine.HostGpuProbeResult
import com.ruralerides.snapvm.engine.HostGuestShareServer
import com.ruralerides.snapvm.engine.InstalledTurnipDriver
import com.ruralerides.snapvm.engine.LanRemoteSessionState
import com.ruralerides.snapvm.engine.LinuxCloudInitConfig
import com.ruralerides.snapvm.engine.LinuxCloudInitGenerator
import com.ruralerides.snapvm.engine.LiveUpdateProgressNotificationManager
import com.ruralerides.snapvm.engine.QemuCrashAnalyzer
import com.ruralerides.snapvm.engine.QemuCrashDiagnosis
import com.ruralerides.snapvm.engine.RecommendedVmHardware
import com.ruralerides.snapvm.engine.RemoteHttpIsoProbeResult
import com.ruralerides.snapvm.engine.RemoteHttpIsoValidator
import com.ruralerides.snapvm.engine.SafStorageHelper
import com.ruralerides.snapvm.engine.SharedFolderFileItem
import com.ruralerides.snapvm.engine.SnapVmPackageManager
import com.ruralerides.snapvm.engine.SnapVmRuntimeHost
import com.ruralerides.snapvm.engine.StartupScanStage
import com.ruralerides.snapvm.engine.StartupScanUiState
import com.ruralerides.snapvm.engine.StartupSystemScanner
import com.ruralerides.snapvm.engine.SystemToolsRunner
import com.ruralerides.snapvm.engine.TactileHapticsEngine
import com.ruralerides.snapvm.engine.PointerAcceleration
import com.ruralerides.snapvm.engine.ThermalThrottleAction
import com.ruralerides.snapvm.engine.ThermalThrottleGovernor
import com.ruralerides.snapvm.engine.ThermalThrottleStatus
import com.ruralerides.snapvm.engine.TouchCalibrationConfig
import com.ruralerides.snapvm.engine.UsbOtgDeviceInfo
import com.ruralerides.snapvm.engine.UsbOtgHelper
import com.ruralerides.snapvm.engine.UtmBundleCodec
import com.ruralerides.snapvm.engine.UtmUpstreamReleaseFetcher
import com.ruralerides.snapvm.engine.UtmUpstreamStatus
import com.ruralerides.snapvm.engine.VectrasCvbiImporter
import com.ruralerides.snapvm.engine.VirtualizationEngineRegistry
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.engine.VmAssetCategory
import com.ruralerides.snapvm.engine.VmAssetDownloadManager
import com.ruralerides.snapvm.engine.BionicWineRuntimeOption
import com.ruralerides.snapvm.engine.Box64WineRootfsHelper
import com.ruralerides.snapvm.engine.DeviceHardwareProfiler
import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType
import com.ruralerides.snapvm.engine.UniversalAutoConfigEngine
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.VmBootHealthAdvisor
import com.ruralerides.snapvm.engine.VmDriverDownloadState
import com.ruralerides.snapvm.engine.VmDriverManager
import com.ruralerides.snapvm.engine.VmDriverPackageId
import com.ruralerides.snapvm.engine.VmPackagedDriverIsoInfo
import com.ruralerides.snapvm.engine.VmPackagedSoftwareIsoInfo
import com.ruralerides.snapvm.engine.VmSoftwareDownloadState
import com.ruralerides.snapvm.engine.VmSoftwareManager
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.VncClient
import com.ruralerides.snapvm.engine.VncConnectionState
import com.ruralerides.snapvm.engine.VulkanDriverManager
import com.ruralerides.snapvm.engine.WebcamBridgeState
import com.ruralerides.snapvm.engine.WindowsUnattendedConfig
import com.ruralerides.snapvm.engine.WindowsUnattendedIsoGenerator
import com.ruralerides.snapvm.engine.WinlatorXServer
import com.ruralerides.snapvm.ui.theme.OsVisualTheme
import com.ruralerides.snapvm.widget.SnapVmPinnedWidget
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import com.ruralerides.snapvm.engine.BlankDiskPreset
import com.ruralerides.snapvm.engine.SnapCoreAssembleResult
import com.ruralerides.snapvm.engine.SnapCoreDisplayShader
import com.ruralerides.snapvm.engine.SnapCoreDriveSlot
import com.ruralerides.snapvm.engine.SnapCoreHttpRangeMedia
import com.ruralerides.snapvm.engine.SnapCoreMediaManager
import com.ruralerides.snapvm.engine.SnapCoreMediaSlotsState
import com.ruralerides.snapvm.engine.SnapCoreMicroAssembler
import com.ruralerides.snapvm.engine.SnapCoreNativeDriverLoader
import com.ruralerides.snapvm.engine.SnapCorePcSpeakerAudio
import com.ruralerides.snapvm.engine.SnapCoreProfileLibrary
import com.ruralerides.snapvm.engine.SnapCoreSnapshotManager
import com.ruralerides.snapvm.engine.SnapCoreVirtualFatBridge
import com.ruralerides.snapvm.engine.SnapCoreVirtualNic
import com.ruralerides.snapvm.engine.SnapCoreVmSnapshot
import com.ruralerides.snapvm.engine.SnapCoreX86Runtime
import com.ruralerides.snapvm.engine.PciBusTraceEntry
import com.ruralerides.snapvm.engine.PciTraceCategory
import com.ruralerides.snapvm.engine.SecureBootKeyStore
import com.ruralerides.snapvm.engine.SnapAccelBackend
import com.ruralerides.snapvm.engine.SnapAccelHostCapabilities
import com.ruralerides.snapvm.engine.SnapAcpiPowerAction
import com.ruralerides.snapvm.engine.SnapDriverSourceFile
import com.ruralerides.snapvm.engine.SnapDriversCloudWdkPackager
import com.ruralerides.snapvm.engine.SnapDriversFullValidationReport
import com.ruralerides.snapvm.engine.SnapDriversHardwareSpec
import com.ruralerides.snapvm.engine.SnapDriversIsoBuildResult
import com.ruralerides.snapvm.engine.SnapDriversIsoBuilder
import com.ruralerides.snapvm.engine.SnapDriversSourceSuite
import com.ruralerides.snapvm.engine.SnapGpuDriverProfile
import com.ruralerides.snapvm.engine.SnapGpuLoadedDriverState
import com.ruralerides.snapvm.engine.SnapGuestAgent
import com.ruralerides.snapvm.engine.SnapGuestAgentState
import com.ruralerides.snapvm.engine.SnapJitBlockCache
import com.ruralerides.snapvm.engine.SnapJitTelemetry
import com.ruralerides.snapvm.engine.SnapNativeLauncherExporter
import com.ruralerides.snapvm.engine.SnapNvmeController
import com.ruralerides.snapvm.engine.SnapNvmeQueueMetrics
import com.ruralerides.snapvm.engine.SnapPciDeviceState
import com.ruralerides.snapvm.engine.SnapPe32PlusBuilder
import com.ruralerides.snapvm.engine.SnapPeAndInfValidator
import com.ruralerides.snapvm.engine.SnapPeSubsystem
import com.ruralerides.snapvm.engine.SnapSecureBootMode
import com.ruralerides.snapvm.engine.SnapSecureBootState
import com.ruralerides.snapvm.engine.SnapSecuritySubsystem
import com.ruralerides.snapvm.engine.SnapSmpCoreState
import com.ruralerides.snapvm.engine.SnapSmpScheduler
import com.ruralerides.snapvm.engine.SnapTpm2State
import com.ruralerides.snapvm.engine.SnapUefiBootDeviceId
import com.ruralerides.snapvm.engine.SnapUefiFirmwareController
import com.ruralerides.snapvm.engine.SnapUefiUiState
import com.ruralerides.snapvm.engine.SnapVirtualPciBus
import com.ruralerides.snapvm.engine.SnapWin11ReadinessChecker
import com.ruralerides.snapvm.engine.VirtualFatFileEntry
import com.ruralerides.snapvm.engine.VirtualFatFileInput
import com.ruralerides.snapvm.engine.Win11ReadinessReport
import com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner

enum class SnapVmWorkspaceMode(val label: String) {
    VIRTUAL_MACHINES("Virtual Machines"),
    WINE_CONTAINERS("Wine")
}

enum class WineWorkspaceTab(val label: String) {
    CONTAINERS("Containers"),
    VIEWER("Viewer"),
    BINARIES("Binaries"),
    ASSISTANT("Assist"),
    SETTINGS("Settings")
}

enum class AppTab {
    MACHINES,
    DISKS_SNAPSHOTS,
    TELEMETRY,
    DISPLAY_CONSOLE,
    ASSISTANT,
    SETUP_ASSETS_LICENSES
}

enum class SmartAssistantSection(val label: String) {
    HEALTH_CRASH("Health"),
    AUTO_TUNE("Auto-Tune"),
    BOTTLENECKS("Bottlenecks"),
    INSPECTOR("Inspector"),
    LOG_CHAT("Log Chat")
}

data class SmartAssistantUiState(
    val selectedSection: SmartAssistantSection = SmartAssistantSection.HEALTH_CRASH,
    val selectedContainerId: Int? = null,
    val targetFilter: String = "ALL",
    val isScanning: Boolean = false,
    val isApplyingFix: Boolean = false,
    val activeConfig: com.ruralerides.snapvm.engine.WineContainerConfig? = null,
    val activeGpuTier: com.ruralerides.snapvm.engine.WineEngineFutureGuard.VerifiedGpuTier? = null,
    val healthReport: com.ruralerides.snapvm.engine.SnapVmLocalDoctor.ContainerHealthReport? = null,
    val recentCrashDiagnosis: com.ruralerides.snapvm.engine.SnapVmLocalDoctor.LocalDoctorDiagnosis? = null,
    val presetPreviews: List<com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.SmartTunePresetPreview> = emptyList(),
    val bottleneckReport: com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.BottleneckReport? = null,
    val vmHealthReport: com.ruralerides.snapvm.engine.VmHealthReport? = null,
    val vmBootCrashDiagnosis: com.ruralerides.snapvm.engine.QemuCrashDiagnosis? = null,
    val vmBottleneckReport: com.ruralerides.snapvm.engine.SnappyVmFeaturePack.VmBottleneckReport? = null,
    val logAnomalies: List<com.ruralerides.snapvm.engine.SnappyVmFeaturePack.LogAnomaly> = emptyList(),
    val discoveredExecutables: List<File> = emptyList(),
    val inspectedExeReport: com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.ExeCompatibilityReport? = null,
    val chatMessages: List<com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.AssistantChatMessage> = emptyList(),
    val lastFixFeedback: String? = null
)

enum class ResolutionScalingMode(val label: String) {
    FIT_ASPECT("Fit Aspect"),
    STRETCH_FILL("Stretch"),
    INTEGER_1X("1:1 Native")
}

enum class CursorInputMode(val label: String) {
    DIRECT_TOUCH("Direct Touch"),
    TRACKPAD_RELATIVE("Trackpad Mode")
}

enum class VmPerformanceTier(
    val id: String,
    val label: String,
    val cores: Int,
    val tbSizeMb: Int,
    val targetFps: Int,
    val rgb565Turbo: Boolean,
    val pauthImpdef: Boolean
) {
    ECO("ECO", "Eco", 2, 128, 30, false, false),
    BALANCED("BALANCED", "Balanced", 4, 256, 60, false, false),
    MAX_TURBO("MAX_TURBO", "Max Turbo", 6, 1024, 144, true, false);

    companion object {
        fun fromVm(vm: VirtualMachineEntity): VmPerformanceTier {
            return when (vm.performancePreset.uppercase()) {
                "ECO" -> ECO
                "BALANCED" -> BALANCED
                "MAX_TURBO", "TURBO_MAX" -> MAX_TURBO
                else -> when {
                    vm.cpuCores <= 2 && vm.tcgTbSizeMb <= 128 -> ECO
                    vm.cpuCores >= 6 && vm.tcgTbSizeMb >= 512 -> MAX_TURBO
                    else -> BALANCED
                }
            }
        }

        fun applyToVm(vm: VirtualMachineEntity, tier: VmPerformanceTier): VirtualMachineEntity {
            val isArm64 = vm.architecture.equals(QemuCommandBuilder.ARCH_AARCH64, ignoreCase = true)
            val cleanedTokens = vm.cpuExtraFlags
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("pauth", ignoreCase = true) }
                .toMutableList()
            if (isArm64 && tier == MAX_TURBO && cleanedTokens.none { it.startsWith("pmu", ignoreCase = true) }) {
                cleanedTokens.add("pmu=off")
            }
            return vm.copy(
                cpuCores = tier.cores,
                tcgTbSizeMb = tier.tbSizeMb,
                performancePreset = tier.id,
                nativeSpeedMode = (tier == MAX_TURBO),
                pinPerformanceCores = (tier != ECO),
                cpuExtraFlags = cleanedTokens.joinToString(",")
            )
        }
    }
}

data class CustomKeyMacro(
    val id: String,
    val label: String,
    val qcodes: List<String>
)

data class PickedSafFile(
    val uriString: String,
    val displayName: String,
    val format: String,
    val sizeBytes: Long,
    val inspectedInfo: DiskImageInfo? = null,
    val detectedOs: IsoOsDetectionResult? = null
)

data class DiskOperationProgress(
    val isRunning: Boolean = false,
    val operationTitle: String = "",
    val sourceName: String = "",
    val targetFormat: String = "",
    val progressPercent: Int = 0,
    val detailMessage: String = "",
    val isCompleted: Boolean = false,
    val isError: Boolean = false
)

class VmManagerViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("snapvm_studio_prefs", Context.MODE_PRIVATE)
    private val repository: VirtualMachineRepository
    private val safHelper = SnapVmRuntimeHost.getSafHelper(application)
    private val diskParser = DiskImageParser(application)
    private val diskCreator = QemuDiskCreator(application, diskParser, safHelper)
    private val procReader = ProcTelemetryReader(application)
    private val processManager = SnapVmRuntimeHost.getProcessManager(application)
    private val secondaryProcessManager = SnapVmRuntimeHost.getSecondaryProcessManager(application)
    private val wineProcessManager = SnapVmRuntimeHost.getWineProcessManager(application)
    private val assetDownloadManager = VmAssetDownloadManager(application, viewModelScope)
    private val driverManager = VmDriverManager(application, viewModelScope)
    private val softwareManager = VmSoftwareManager(application, viewModelScope)
    private val vncClient = SnapVmRuntimeHost.getVncClient()
    private val secondaryVncClient = SnapVmRuntimeHost.getSecondaryVncClient()
    private val shareServer = HostGuestShareServer(application)
    private val lanNsdEngine = com.ruralerides.snapvm.engine.LanNsdDiscoveryEngine(application)
    private val voiceAutoTunerEngine = com.ruralerides.snapvm.engine.SnappyVoiceAndAutoTunerEngine(application)
    private val usbHelper = UsbOtgHelper(application)
    private val micBridge = AndroidAudioInputBridge(application, viewModelScope)
    private val tactileHaptics = TactileHapticsEngine(application)
    private val displayManager = application.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

    // Original SnapCore-x86 Engine + SnapUEFI v1.0 Firmware Suite + Workstation Expansion
    val snapCoreProfileLibrary = SnapCoreProfileLibrary(File(application.filesDir, "snapcore_profiles"))
    val snapCoreX86Runtime = SnapCoreX86Runtime(viewModelScope)
    val snapCorePcSpeakerAudio = SnapCorePcSpeakerAudio(viewModelScope)
    val snapCoreVirtualNic = SnapCoreVirtualNic().apply {
        onActivity = { snapCoreX86Runtime.cpu.notifyNetActivity() }
    }
    var snapCoreMediaManager = SnapCoreMediaManager(
        snapCoreProfileLibrary.mediaDir(snapCoreProfileLibrary.activeProfileId.value)
    )
        private set
    var snapCoreSnapshotManager = SnapCoreSnapshotManager(
        snapCoreProfileLibrary.snapshotsDir(snapCoreProfileLibrary.activeProfileId.value)
    )
        private set
    val snapUefiController = SnapUefiFirmwareController(
        scope = viewModelScope,
        runtime = snapCoreX86Runtime,
        nvramStore = snapCoreProfileLibrary.nvramStoreFor(snapCoreProfileLibrary.activeProfileId.value),
        mediaManager = snapCoreMediaManager,
        pcSpeakerAudio = snapCorePcSpeakerAudio
    )

    private val _showSnapCoreStudio = MutableStateFlow(false)
    val showSnapCoreStudio: StateFlow<Boolean> = _showSnapCoreStudio.asStateFlow()
    val snapUefiState: StateFlow<SnapUefiUiState> = snapUefiController.uiState
    val snapCoreFramebuffer = snapCoreX86Runtime.framebuffer
    val snapCoreRegisters = snapCoreX86Runtime.registers
    val snapCoreTelemetry = snapCoreX86Runtime.telemetry
    val snapCoreBreakpoints = snapCoreX86Runtime.breakpoints
    val snapCoreRamRevision = snapCoreX86Runtime.ramRevision
    val snapCoreSpeakerMuted = snapCorePcSpeakerAudio.isMuted
    val snapCoreSpeakerFreqHz = snapCorePcSpeakerAudio.activeFrequencyHz
    val snapCoreProfiles = snapCoreProfileLibrary.profiles
    val snapCoreActiveProfileId = snapCoreProfileLibrary.activeProfileId
    val snapCoreLanPackets = snapCoreVirtualNic.packetLog
    val snapCoreLanRxCount = snapCoreVirtualNic.rxCount
    val snapCoreLanTxCount = snapCoreVirtualNic.txCount
    val snapCoreLastHttpFetch = snapCoreVirtualNic.lastFetchResponse

    private val _snapCoreMediaSlots = MutableStateFlow(snapCoreMediaManager.slots.value)
    val snapCoreMediaSlots: StateFlow<SnapCoreMediaSlotsState> = _snapCoreMediaSlots.asStateFlow()

    private val _snapCoreSnapshots = MutableStateFlow(snapCoreSnapshotManager.snapshots.value)
    val snapCoreSnapshots: StateFlow<List<SnapCoreVmSnapshot>> = _snapCoreSnapshots.asStateFlow()

    private val _snapCoreSharedFiles = MutableStateFlow<List<VirtualFatFileInput>>(emptyList())
    val snapCoreSharedFiles: StateFlow<List<VirtualFatFileInput>> = _snapCoreSharedFiles.asStateFlow()

    private val _snapCoreDisplayShader = MutableStateFlow(SnapCoreDisplayShader.CRISP_PIXEL)
    val snapCoreDisplayShader: StateFlow<SnapCoreDisplayShader> = _snapCoreDisplayShader.asStateFlow()

    private val _snapCoreRangeStreamStatus = MutableStateFlow<String?>(null)
    val snapCoreRangeStreamStatus: StateFlow<String?> = _snapCoreRangeStreamStatus.asStateFlow()

    // SnapDrivers Studio (8-Device Paravirtual PCI Bus, SnapGuestAgent, vTPM 2.0/Secure Boot, WDDM 1.1/2.0 & SnapAccel)
    val snapPciBus = SnapVirtualPciBus()
    val snapGuestAgent = SnapGuestAgent(snapPciBus)
    val snapSecurity = SnapSecuritySubsystem(
        initialEnabled = snapUefiController.uiState.value.committedConfig.tpm2Enabled,
        initialSecureBootMode = snapUefiController.uiState.value.committedConfig.secureBootMode,
        initialEkSeed = prefs.getString("snap_tpm2_ek_seed", null)
    )
    val snapJitCache = SnapJitBlockCache()
    val snapSmpScheduler = SnapSmpScheduler(
        initialCores = snapUefiController.uiState.value.committedConfig.smpVcpuCount
    )
    val snapNvmeController = SnapNvmeController(queueDepth = 64)

    val snapPciDevices: StateFlow<List<SnapPciDeviceState>> = snapPciBus.devices
    val snapPciTraceLog: StateFlow<List<PciBusTraceEntry>> = snapPciBus.traceLog
    val snapGuestAgentState: StateFlow<SnapGuestAgentState> = snapGuestAgent.state
    val snapTpm2State: StateFlow<SnapTpm2State> = snapSecurity.tpmState
    val snapSecureBootState: StateFlow<SnapSecureBootState> = snapSecurity.secureBootState
    val snapJitTelemetry: StateFlow<SnapJitTelemetry> = snapCoreX86Runtime.jitTelemetry
    val snapSmpCores: StateFlow<List<SnapSmpCoreState>> = snapSmpScheduler.cores
    val snapNvmeMetrics: StateFlow<SnapNvmeQueueMetrics> = snapNvmeController.metrics

    private val _snapAccelHostCaps = MutableStateFlow(
        runCatching { SnapNativeLauncherExporter.probeHostAcceleration(application) }.getOrElse {
            SnapAccelHostCapabilities(
                isArm64Host = true,
                avfFeaturePresent = false,
                kvmDevicePresent = false,
                hostCpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
                recommendedBackend = SnapAccelBackend.SNAPJIT_SMP_TURBO,
                probeSummary = "Fallback SnapJIT host capability profile"
            )
        }
    )
    val snapAccelHostCaps: StateFlow<SnapAccelHostCapabilities> = _snapAccelHostCaps.asStateFlow()

    private val _snapGpuDriverProfile = MutableStateFlow(snapUefiController.uiState.value.committedConfig.gpuDriverProfile)
    val snapGpuDriverProfile: StateFlow<SnapGpuDriverProfile> = _snapGpuDriverProfile.asStateFlow()

    private val _snapAccelBackend = MutableStateFlow(snapUefiController.uiState.value.committedConfig.accelBackend)
    val snapAccelBackend: StateFlow<SnapAccelBackend> = _snapAccelBackend.asStateFlow()

    private val _snapWin11Readiness = MutableStateFlow(
        SnapWin11ReadinessChecker.evaluate(
            architecture = if (_snapAccelHostCaps.value.isArm64Host) "aarch64" else "x86_64",
            vcpuCores = snapUefiController.uiState.value.committedConfig.smpVcpuCount,
            ramMb = snapUefiController.uiState.value.committedConfig.ramMb,
            secureBootState = snapSecurity.secureBootState.value,
            tpmState = snapSecurity.tpmState.value,
            gpuProfile = snapUefiController.uiState.value.committedConfig.gpuDriverProfile
        )
    )
    val snapWin11Readiness: StateFlow<Win11ReadinessReport> = _snapWin11Readiness.asStateFlow()

    private val _snapDriverSourceFiles = MutableStateFlow<List<SnapDriverSourceFile>>(emptyList())
    val snapDriverSourceFilesFlow: StateFlow<List<SnapDriverSourceFile>> = _snapDriverSourceFiles.asStateFlow()
    val snapDriverSourceFiles: List<SnapDriverSourceFile>
        get() {
            val current = _snapDriverSourceFiles.value
            if (current.isNotEmpty()) return current
            val generated = SnapDriversSourceSuite.generateAllSourceFiles()
            _snapDriverSourceFiles.value = generated
            return generated
        }

    // Cold-start-only animated splash screen state driven by real concurrent Dispatchers.IO probes
    private val _startupScanState = MutableStateFlow(StartupScanUiState.initial())
    val startupScanState: StateFlow<StartupScanUiState> = _startupScanState.asStateFlow()
    private val startupScanStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    fun startColdStartupScanIfNeeded() {
        if (!startupScanStarted.compareAndSet(false, true)) return
        _startupScanState.value = _startupScanState.value.copy(
            isScanning = true,
            hasRunColdStartScan = true
        )
        val scanExceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, throwable ->
            android.util.Log.e("VmManagerViewModel", "Recovered from startup scan error", throwable)
            _startupScanState.update { current ->
                current.copy(
                    isScanning = false,
                    isCompleted = true,
                    hasRunColdStartScan = true
                )
            }
        }
        viewModelScope.launch(Dispatchers.IO + scanExceptionHandler) {
            val result = runCatching {
                StartupSystemScanner.runLiveScan(
                    context = getApplication<Application>(),
                    ioDispatcher = Dispatchers.IO,
                    onStageUpdate = { updatedStage ->
                        _startupScanState.update { current ->
                            val nextStages = current.stages.map { existing ->
                                if (existing.id == updatedStage.id) updatedStage else existing
                            }
                            current.copy(stages = nextStages)
                        }
                    }
                )
            }.getOrNull()
            _startupScanState.update { current ->
                if (result != null) {
                    current.copy(
                        isScanning = false,
                        isCompleted = true,
                        hasRunColdStartScan = true,
                        stages = result.stages,
                        totalDurationMs = result.totalDurationMs,
                        ranEntirelyOffMainThread = result.ranEntirelyOffMainThread
                    )
                } else {
                    current.copy(
                        isScanning = false,
                        isCompleted = true,
                        hasRunColdStartScan = true
                    )
                }
            }
        }
    }

    fun completeStartupSplashTransition() {
        startupScanStarted.set(true)
        _startupScanState.update { current ->
            current.copy(
                shouldShowSplash = false,
                isScanning = false,
                isCompleted = true,
                hasRunColdStartScan = true
            )
        }
    }

    private val _snapDriversValidation = MutableStateFlow<SnapDriversFullValidationReport?>(null)
    val snapDriversValidation: StateFlow<SnapDriversFullValidationReport?> = _snapDriversValidation.asStateFlow()

    private val _snapDriversIsoResult = MutableStateFlow<SnapDriversIsoBuildResult?>(null)
    val snapDriversIsoResult: StateFlow<SnapDriversIsoBuildResult?> = _snapDriversIsoResult.asStateFlow()

    private val _workspaceMode = MutableStateFlow(
        runCatching {
            val saved = prefs.getString("snapvm_workspace_mode", SnapVmWorkspaceMode.VIRTUAL_MACHINES.name)
            SnapVmWorkspaceMode.valueOf(saved ?: SnapVmWorkspaceMode.VIRTUAL_MACHINES.name)
        }.getOrDefault(SnapVmWorkspaceMode.VIRTUAL_MACHINES)
    )
    val workspaceMode: StateFlow<SnapVmWorkspaceMode> = _workspaceMode.asStateFlow()

    private val _wineTab = MutableStateFlow(WineWorkspaceTab.CONTAINERS)
    val wineTab: StateFlow<WineWorkspaceTab> = _wineTab.asStateFlow()

    private val _selectedWineVmId = MutableStateFlow<Int?>(null)
    val selectedWineVmId: StateFlow<Int?> = _selectedWineVmId.asStateFlow()

    private val _selectedBionicWineRuntime = MutableStateFlow(
        runCatching { Box64WineRootfsHelper.getSelectedBionicRuntime(application) }
            .getOrDefault(BionicWineRuntimeOption.PROTON_11_ARM64EC)
    )
    val selectedBionicWineRuntime: StateFlow<BionicWineRuntimeOption> = _selectedBionicWineRuntime.asStateFlow()

    private val _snapGpuDriverState = MutableStateFlow(SnapGpuLoadedDriverState())
    val snapGpuDriverState: StateFlow<SnapGpuLoadedDriverState> = _snapGpuDriverState.asStateFlow()

    val virtualMachines: StateFlow<List<VirtualMachineEntity>>
    val snapshots: StateFlow<List<VmSnapshotEntity>>

    val preFlightStatus: StateFlow<QemuPreFlightStatus> = processManager.preFlightStatus
    val processState: StateFlow<QemuProcessState> = processManager.processState
    val qemuRuntimeState: StateFlow<QemuProcessState> = processManager.processState
    val activeVmId: StateFlow<Int?> = processManager.activeVmId
    val activeQemuVmId: StateFlow<Int?> = processManager.activeVmId
    val activeEngineId: StateFlow<String> = processManager.activeEngineId
    val activeAccelStatus: StateFlow<String> = processManager.activeAccelStatus
    val activePid: StateFlow<Int?> = processManager.activePid
    val activeCommandLine: StateFlow<String> = processManager.activeCommandLine
    val lastError: StateFlow<String?> = processManager.lastError
    val qemuErrorBanner: StateFlow<String?> = processManager.lastError
    val lastExitCode: StateFlow<Int?> = processManager.lastExitCode
    val qemuLastExitCode: StateFlow<Int?> = processManager.lastExitCode
    val consoleLogs: StateFlow<List<ConsoleLogLine>> = processManager.consoleLogs
    val qemuLogs: StateFlow<List<ConsoleLogLine>> = processManager.consoleLogs
    val vmRuntimeErrors: StateFlow<Map<Int, List<ConsoleLogLine>>> = processManager.vmRuntimeErrors

    // Isolated Wine / Proton Container State Flows (ZERO sharing with QEMU VM flows)
    val wineRuntimeState: StateFlow<QemuProcessState> = wineProcessManager.wineRuntimeState
    val activeWineContainerId: StateFlow<Int?> = wineProcessManager.activeWineContainerId
    val activeWineContainerName: StateFlow<String?> = wineProcessManager.activeWineContainerName
    val wineActiveEngineId: StateFlow<String> = wineProcessManager.activeWineEngineId
    val wineActiveAccelStatus: StateFlow<String> = wineProcessManager.activeWineAccelStatus
    val wineActivePid: StateFlow<Int?> = wineProcessManager.activeWinePid
    val wineActiveCommandLine: StateFlow<String> = wineProcessManager.activeWineCommandLine
    val wineErrorBanner: StateFlow<String?> = wineProcessManager.wineErrorBanner
    val wineLastExitCode: StateFlow<Int?> = wineProcessManager.wineLastExitCode
    val wineLogs: StateFlow<List<ConsoleLogLine>> = wineProcessManager.wineLogs
    val wineContainerErrors: StateFlow<Map<Int, List<ConsoleLogLine>>> = wineProcessManager.wineContainerErrors
    val wineAudioMuted: StateFlow<Boolean> = wineProcessManager.wineAudioMuted

    private val _compatibilityReport = MutableStateFlow<com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix.UniversalCompatibilityReport?>(null)
    val compatibilityReport: StateFlow<com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix.UniversalCompatibilityReport?> =
        _compatibilityReport.asStateFlow()

    // Live Wine / Proton Vanilla / Proton ARM64EC version picker state
    private val _liveRuntimeVersions = MutableStateFlow<List<com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.WineProtonReleaseOption>>(emptyList())
    val liveRuntimeVersions: StateFlow<List<com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.WineProtonReleaseOption>> =
        _liveRuntimeVersions.asStateFlow()
    private val _isLoadingRuntimeVersions = MutableStateFlow(false)
    val isLoadingRuntimeVersions: StateFlow<Boolean> = _isLoadingRuntimeVersions.asStateFlow()
    private val _runtimeVersionsStatus = MutableStateFlow<String?>(null)
    val runtimeVersionsStatus: StateFlow<String?> = _runtimeVersionsStatus.asStateFlow()
    private val _installingReleaseId = MutableStateFlow<String?>(null)
    val installingReleaseId: StateFlow<String?> = _installingReleaseId.asStateFlow()
    private val _releaseInstallErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val releaseInstallErrors: StateFlow<Map<String, String>> = _releaseInstallErrors.asStateFlow()

    // Live Wine File Wiring Inspector & Custom .wcp / .so Importer state
    private val _wineFileWiringReport = MutableStateFlow<com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.WineFileWiringReport?>(null)
    val wineFileWiringReport: StateFlow<com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.WineFileWiringReport?> =
        _wineFileWiringReport.asStateFlow()
    private val _customImportStatus = MutableStateFlow<String?>(null)
    val customImportStatus: StateFlow<String?> = _customImportStatus.asStateFlow()
    private val _isCustomImportBusy = MutableStateFlow(false)
    val isCustomImportBusy: StateFlow<Boolean> = _isCustomImportBusy.asStateFlow()

    // Dual-VM Slot 2 & Advanced Engine Flows
    private val _activeSlotIndex = MutableStateFlow(0)
    val activeSlotIndex: StateFlow<Int> = _activeSlotIndex.asStateFlow()
    val secondaryProcessState: StateFlow<QemuProcessState> = secondaryProcessManager.processState
    val secondaryActiveVmId: StateFlow<Int?> = secondaryProcessManager.activeVmId
    val secondaryActiveVmName: StateFlow<String?> = secondaryProcessManager.activeVmName
    val crashDiagnosis: StateFlow<QemuCrashDiagnosis?> = processManager.crashDiagnosis
    val audioVolume: StateFlow<Float> = processManager.audioVolume
    val audioLatencyMode: StateFlow<AudioLatencyMode> = processManager.audioLatencyMode
    val pttMicActive: StateFlow<Boolean> = processManager.pttMicActive
    val batteryState: StateFlow<HostBatterySnapshot> = processManager.batteryState
    val webcamState: StateFlow<WebcamBridgeState> = processManager.webcamState
    val lanStreamState: StateFlow<LanRemoteSessionState> = processManager.lanStreamState
    val nicLinkUp: StateFlow<Boolean> = processManager.nicLinkUp
    val hotPluggedUsbId: StateFlow<String?> = processManager.hotPluggedUsbId
    val bootElapsedMs: StateFlow<Long?> = processManager.bootElapsedMs
    val adBlockBlockedCount: StateFlow<Int> = processManager.adBlockBlockedCount
    val adBlockRunning: StateFlow<Boolean> = processManager.adBlockRunning

    fun clearVmRuntimeErrors(vmId: Int) {
        processManager.clearErrorsForVm(vmId)
    }

    fun clearProcessError() {
        processManager.clearProcessError()
    }

    fun clearWineRuntimeError() {
        wineProcessManager.clearWineRuntimeError()
    }
    val serialConsoleText: StateFlow<String> = processManager.serialConsoleText
    val liveInspector: StateFlow<QmpLiveInspectorSnapshot?> = processManager.liveInspector

    val managedAssets: StateFlow<Map<VmAssetId, ManagedVmAssetState>> = assetDownloadManager.assetsState
    val onDemandModules: StateFlow<List<OnDemandEngineModuleStatus>> = assetDownloadManager.onDemandModules
    val vmDriverStates: StateFlow<Map<String, VmDriverDownloadState>> = driverManager.driverStates
    val vmPackagedDriverIsos: StateFlow<Map<Int, VmPackagedDriverIsoInfo>> = driverManager.packagedIsos
    val vmIsPackagingDriverIso: StateFlow<Map<Int, Boolean>> = driverManager.isPackagingForVm
    val vmSoftwareStates: StateFlow<Map<String, VmSoftwareDownloadState>> = softwareManager.softwareStates
    val vmPackagedSoftwareIsos: StateFlow<Map<Int, VmPackagedSoftwareIsoInfo>> = softwareManager.packagedIsos
    val vmIsPackagingSoftwareIso: StateFlow<Map<Int, Boolean>> = softwareManager.isPackaging

    val displayVncClient: VncClient
        get() = if (_activeSlotIndex.value == 1) secondaryVncClient else vncClient
    val vncConnectionState: StateFlow<VncConnectionState> = vncClient.connectionState
    val secondaryVncConnectionState: StateFlow<VncConnectionState> = secondaryVncClient.connectionState
    val vncFramebuffer: StateFlow<ImageBitmap?> = vncClient.framebuffer
    val wineX11Framebuffer: StateFlow<ImageBitmap?> = wineProcessManager.wineX11Framebuffer
    val wineMappedWindowCount: StateFlow<Int> = wineProcessManager.wineMappedWindowCount
    val wineMappedWindows: StateFlow<List<WineWindowSummary>> = wineProcessManager.wineMappedWindows
    val wineAppExitTick: StateFlow<Long> = wineProcessManager.wineAppExitTick
    val wineLivePerfMetrics: StateFlow<com.ruralerides.snapvm.engine.WineLivePerfMetrics> = wineProcessManager.wineLivePerfMetrics
    val safeModeCrashPrompt: StateFlow<SafeModeCrashPrompt?> = wineProcessManager.safeModeCrashPrompt
    val verifiedGpuTier: StateFlow<com.ruralerides.snapvm.engine.WineEngineFutureGuard.VerifiedGpuTier?> =
        wineProcessManager.verifiedGpuTier
    val detectedMissingDll: StateFlow<DetectedMissingDll?> = wineProcessManager.detectedMissingDll
    val pendingDotNetMonoPrompt: StateFlow<Pair<Int, String>?> = wineProcessManager.pendingDotNetMonoPrompt

    fun focusWineWindow(windowId: Int) {
        wineProcessManager.focusWineWindow(windowId)
    }

    fun toggleMinimizeWineWindow(windowId: Int) {
        wineProcessManager.toggleMinimizeWineWindow(windowId)
    }

    fun toggleMaximizeWineWindow(windowId: Int) {
        wineProcessManager.toggleMaximizeWineWindow(windowId)
    }

    fun closeWineWindow(windowId: Int) {
        wineProcessManager.closeWineWindow(windowId)
    }

    fun snapWineWindowLeft(windowId: Int) {
        wineProcessManager.snapWineWindowLeft(windowId)
    }

    fun snapWineWindowRight(windowId: Int) {
        wineProcessManager.snapWineWindowRight(windowId)
    }

    fun tileWineWindows() {
        wineProcessManager.tileWineWindows()
        _statusBanner.value = "Tiled open Wine windows"
    }

    fun cascadeWineWindows() {
        wineProcessManager.cascadeWineWindows()
        _statusBanner.value = "Cascaded open Wine windows"
    }

    fun minimizeAllWineWindows() {
        wineProcessManager.minimizeAllWineWindows()
    }

    fun toggleAlwaysOnTopWineWindow(windowId: Int) {
        wineProcessManager.toggleAlwaysOnTopWineWindow(windowId)
    }

    fun playWineTestSound(onComplete: ((Boolean, String) -> Unit)? = null) {
        wineProcessManager.playWineTestSound { ok, msg ->
            viewModelScope.launch(Dispatchers.Main) {
                _statusBanner.value = msg
                onComplete?.invoke(ok, msg)
            }
        }
    }

    fun restartWineExplorerDesktop(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val isRunning = (wineProcessManager.wineRuntimeState.value == QemuProcessState.RUNNING ||
                wineProcessManager.wineRuntimeState.value == QemuProcessState.STARTING) &&
                wineProcessManager.activeWineContainerId.value == vm.id
            if (isRunning && wineProcessManager.restartWineExplorerDesktop(vm)) {
                _statusBanner.value = "Restarted Explorer desktop in '${vm.name}'"
            } else {
                launchVm(vm)
                _statusBanner.value = "Starting Wine Explorer desktop for '${vm.name}'..."
            }
        }
    }

    fun forceKillHungWineAppsAndRestartDesktop(
        vm: VirtualMachineEntity,
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        _statusBanner.value = "Terminating hung Wine apps via wineserver -k..."
        wineProcessManager.forceKillHungWineAppsAndRestartDesktop(vm) { ok, msg ->
            viewModelScope.launch(Dispatchers.Main) {
                _statusBanner.value = msg
                onComplete?.invoke(ok, msg)
            }
        }
    }

    fun runWineToolBackgroundCommand(vm: VirtualMachineEntity, command: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                com.ruralerides.snapvm.engine.SnappyVmFeaturePack.recordWineCmdHistory(
                    getApplication<Application>().filesDir,
                    vm.id,
                    command
                )
            }
            val isRunning = wineProcessManager.wineRuntimeState.value == QemuProcessState.RUNNING &&
                wineProcessManager.activeWineContainerId.value == vm.id
            if (isRunning && wineProcessManager.launchWineExecutableInActiveSession(command)) {
                _statusBanner.value = "Running $command in '${vm.name}'..."
                return@launch
            }
            if (wineProcessManager.activeWineContainerId.value != vm.id ||
                wineProcessManager.wineRuntimeState.value == QemuProcessState.STOPPED ||
                wineProcessManager.wineRuntimeState.value == QemuProcessState.ERROR
            ) {
                withContext(Dispatchers.Main) { launchVm(vm) }
            }
            val startWait = System.currentTimeMillis()
            while (System.currentTimeMillis() - startWait < 25_000L) {
                if (wineProcessManager.wineRuntimeState.value == QemuProcessState.RUNNING &&
                    wineProcessManager.activeWineContainerId.value == vm.id
                ) {
                    delay(800L)
                    if (wineProcessManager.launchWineExecutableInActiveSession(command)) {
                        _statusBanner.value = "Running $command in '${vm.name}'..."
                        return@launch
                    }
                }
                delay(400L)
            }
            _statusBanner.value = "Launch the Wine desktop first to run $command"
        }
    }

    fun installFirefox115EsrAndOpenUrl(vm: VirtualMachineEntity, targetUrl: String) {
        val app = getApplication<Application>()
        _statusBanner.value = "Downloading Mozilla Firefox 115 ESR (Recommended for YouTube)..."
        softwareManager.downloadAndAutoPackageSoftware(vm, VmSoftwarePackageId.FIREFOX_ESR_WIN7_X64) { _, summary ->
            viewModelScope.launch(Dispatchers.IO) {
                val prefixDir = File(app.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
                val wineCfg = runCatching { WineContainerConfigStore.loadOrCreate(app, vm) }.getOrNull()
                WineContainerConfigStore.ensureWineDosDevices(app.filesDir, prefixDir, wineCfg)
                WineContainerConfigStore.syncCatalogToWinePrefix(
                    filesDir = app.filesDir,
                    containerId = vm.id,
                    prefixDir = prefixDir
                ) { stream, msg -> wineProcessManager.appendLog(stream, msg) }
                softwareManager.refreshVmSoftware(vm.id)

                val existingBrowser = WineToolsLauncher.resolveInstalledWindowsBrowser(prefixDir)
                if (existingBrowser != null && existingBrowser.exeName == "firefox.exe") {
                    WineAppCompatShims.injectFirefoxUserJs(prefixDir)
                    val launchCmd = "\"${existingBrowser.guestExePath}\" \"$targetUrl\""
                    launchWindowsProgramInWine(vm, launchCmd)
                    _statusBanner.value = "Opening $targetUrl in Firefox 115 ESR..."
                    return@launch
                }

                val appsDir = File(prefixDir, "drive_c/SnapVM_Apps")
                val installerFile = appsDir.listFiles()?.firstOrNull {
                    it.isFile && (it.name.equals(VmSoftwarePackageId.FIREFOX_ESR_WIN7_X64.fileName, ignoreCase = true) ||
                        it.name.contains("firefox", ignoreCase = true) && it.extension.equals("exe", ignoreCase = true))
                }
                if (installerFile == null) {
                    _statusBanner.value = summary
                    return@launch
                }

                val installCmd = "E:\\${installerFile.name} /S"
                _statusBanner.value = "Installing Firefox 115 ESR silently inside '${vm.name}'..."
                val isRunning = wineProcessManager.wineRuntimeState.value == QemuProcessState.RUNNING &&
                    wineProcessManager.activeWineContainerId.value == vm.id
                if (isRunning) {
                    wineProcessManager.launchWineExecutableInActiveSession(installCmd)
                } else {
                    withContext(Dispatchers.Main) { launchVm(vm) }
                    val bootDeadline = System.currentTimeMillis() + 25_000L
                    while (System.currentTimeMillis() < bootDeadline) {
                        if (wineProcessManager.wineRuntimeState.value == QemuProcessState.RUNNING &&
                            wineProcessManager.activeWineContainerId.value == vm.id
                        ) {
                            delay(900L)
                            wineProcessManager.launchWineExecutableInActiveSession(installCmd)
                            break
                        }
                        delay(400L)
                    }
                }

                val installDeadline = System.currentTimeMillis() + 90_000L
                var resolved = WineToolsLauncher.resolveInstalledWindowsBrowser(prefixDir)
                while (resolved?.exeName != "firefox.exe" && System.currentTimeMillis() < installDeadline) {
                    delay(1500L)
                    resolved = WineToolsLauncher.resolveInstalledWindowsBrowser(prefixDir)
                }
                if (resolved != null && resolved.exeName == "firefox.exe") {
                    WineAppCompatShims.injectFirefoxUserJs(prefixDir)
                    val launchCmd = "\"${resolved.guestExePath}\" \"$targetUrl\""
                    wineProcessManager.launchWineExecutableInActiveSession(launchCmd)
                    _statusBanner.value = "Firefox 115 ESR installed! Opening $targetUrl..."
                } else {
                    _statusBanner.value = "Firefox installer started (${installerFile.name}). Tap YouTube again once setup finishes."
                }
            }
        }
    }

    fun repairWineRegistryAndShortcuts(vm: VirtualMachineEntity) {
        _statusBanner.value = "Repairing Windows COM registry & Start Menu shortcuts for ${vm.name}..."
        wineProcessManager.repairWineRegistryAndShortcuts(vm) { _, message ->
            _statusBanner.value = message
        }
    }

    fun dismissSafeModeCrashPrompt() {
        wineProcessManager.dismissSafeModeCrashPrompt()
    }

    fun clearDetectedMissingDll() {
        wineProcessManager.clearDetectedMissingDll()
    }

    fun dismissPendingDotNetMonoPrompt() {
        wineProcessManager.dismissPendingDotNetMonoPrompt()
    }

    fun relaunchAppInSafeMode(vm: VirtualMachineEntity, prompt: SafeModeCrashPrompt) {
        wineProcessManager.dismissSafeModeCrashPrompt()
        _statusBanner.value = "Relaunching in Safe Mode (WineD3D, pure-interpreter)..."
        wineProcessManager.launchWineExecutableInActiveSession(vm, prompt.commandLine, forceSafeMode = true)
    }

    fun saveSafeModeForApp(vm: VirtualMachineEntity, prompt: SafeModeCrashPrompt) {
        viewModelScope.launch(Dispatchers.IO) {
            val exeKey = WineAppProfileStore.normalizeExeKey(prompt.commandLine)
            val profile = WineAppProfileStore.buildSafeModeProfile(exeKey)
            WineAppProfileStore.saveProfile(getApplication<Application>().filesDir, vm.id, profile)
            wineProcessManager.dismissSafeModeCrashPrompt()
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Saved Safe Mode profile for '$exeKey'"
            }
        }
    }

    fun switchContainerToWineD3dOpenGl(vm: VirtualMachineEntity, prompt: SafeModeCrashPrompt? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val existing = WineContainerConfigStore.loadOrCreate(appCtx, vm)
            val updated = existing.copy(dxWrapper = com.ruralerides.snapvm.engine.WineDxWrapperOption.WINED3D_OPENGL)
            WineContainerConfigStore.saveConfig(appCtx.filesDir, vm.id, updated)
            wineProcessManager.dismissSafeModeCrashPrompt()
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Switched '${vm.name}' to WineD3D OpenGL (bypassing broken Vulkan/DXVK)."
            }
            if (prompt != null && prompt.commandLine.isNotBlank()) {
                wineProcessManager.launchWineExecutableInActiveSession(vm, prompt.commandLine, forceSafeMode = true)
            }
        }
    }

    fun applyWine16KbSafeRecovery(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val existing = WineContainerConfigStore.loadOrCreate(appCtx, vm)
            val updated = existing.copy(
                dxWrapper = com.ruralerides.snapvm.engine.WineDxWrapperOption.WINED3D_OPENGL,
                box64Preset = com.ruralerides.snapvm.engine.WinlatorBox64Preset.COMPATIBILITY
            )
            WineContainerConfigStore.saveConfig(appCtx.filesDir, vm.id, updated)
            com.ruralerides.snapvm.engine.WineContainerProcessManager.purgeBrokenBionicSysrootLibraries(appCtx.filesDir)
            wineProcessManager.dismissSafeModeCrashPrompt()
            wineProcessManager.appendLog(
                "SYSTEM",
                "[WINE-RECOVERY] Applied 16KB/SIGBUS Safe Mode (WineD3D OpenGL + Box64 Compatibility + sysroot check) for '${vm.name}'."
            )
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Applied 16KB/SIGBUS Safe Recovery & relaunching '${vm.name}'..."
                launchVm(vm)
            }
        }
    }

    fun applyAndroid39BitMemoryFix(vm: VirtualMachineEntity, prompt: SafeModeCrashPrompt? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
            val existing = WineContainerConfigStore.loadOrCreate(appCtx, vm)
            val hostExe = prompt?.commandLine?.let {
                com.ruralerides.snapvm.engine.WineEngineFutureGuard.resolveGuestPathToHostFile(it, prefixDir)
            }
            val fix = com.ruralerides.snapvm.engine.SnapVmLocalDoctor.applyAndroid39BitMemoryFix(
                filesDir = appCtx.filesDir,
                prefixDir = prefixDir,
                config = existing,
                hostExeFile = hostExe
            )
            wineProcessManager.dismissSafeModeCrashPrompt()
            wineProcessManager.appendLog("SYSTEM", "[WINE-DOCTOR] ${fix.summary}")
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Applied 39-Bit Memory Fix (BOX64_MMAP32=1 + low-memory snapvm.cfg) for '${vm.name}'."
            }
            if (prompt != null && prompt.commandLine.isNotBlank()) {
                wineProcessManager.launchWineExecutableInActiveSession(vm, prompt.commandLine, forceSafeMode = false)
            }
        }
    }

    fun stopActiveWineContainer(force: Boolean = false) {
        wineProcessManager.stopActiveContainer(force = force) { msg ->
            viewModelScope.launch(Dispatchers.Main) {
                _statusBanner.value = msg
            }
        }
        if (force) {
            _isImmersiveFullscreen.value = false
            if (_wineTab.value == WineWorkspaceTab.VIEWER) {
                _wineTab.value = WineWorkspaceTab.CONTAINERS
            }
        }
    }

    fun clearWineLogs() {
        wineProcessManager.clearLogs()
    }

    fun toggleWineAudioMute() {
        val muted = wineProcessManager.toggleAudioMute()
        _statusBanner.value = if (muted) "Wine container audio muted" else "Wine container audio active"
    }

    fun copyWineCrashLogsToClipboard(context: Context) {
        val report = wineProcessManager.buildExportableWineCrashReport()
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("SnapVM Wine Diagnostic Report", report))
        _statusBanner.value = "Copied Wine diagnostic & crash report to clipboard"
    }

    fun shareWineCrashLogs(context: Context) {
        val report = wineProcessManager.buildExportableWineCrashReport()
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "SnapVM Studio Wine Diagnostic Report")
            putExtra(Intent.EXTRA_TEXT, report)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(Intent.createChooser(shareIntent, "Export Wine Logs").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }.onFailure { err ->
            _statusBanner.value = "Unable to open share sheet: ${err.message}"
        }
    }

    fun refreshCompatibilityReport(
        vm: VirtualMachineEntity?,
        engineMode: com.ruralerides.snapvm.engine.EngineMode? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val mode = engineMode ?: when {
                vm != null -> com.ruralerides.snapvm.engine.EngineModeRouter.resolve(vm)
                _workspaceMode.value == SnapVmWorkspaceMode.WINE_CONTAINERS ->
                    com.ruralerides.snapvm.engine.EngineMode.WINE_CONTAINER
                else -> com.ruralerides.snapvm.engine.EngineMode.QEMU_VM
            }
            val report = com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix.evaluateTarget(
                context = app,
                vm = vm,
                engineMode = mode,
                hostSpecs = _hostSpecs.value
            )
            _compatibilityReport.value = report
        }
    }

    fun installCompatibilityDownload(
        vm: VirtualMachineEntity?,
        item: com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix.CompatibilityDownloadItem
    ) {
        when (item.backend) {
            com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix.DownloadBackend.VM_ASSET -> {
                val assetId = item.vmAssetId
                if (assetId != null) {
                    _statusBanner.value = "Fetching ${item.title}..."
                    downloadVmAsset(assetId)
                }
            }
            com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix.DownloadBackend.VM_DRIVER_ISO -> {
                val driverId = item.vmDriverPackageId
                if (vm != null && driverId != null) {
                    _statusBanner.value = "Downloading ${item.title} for '${vm.name}'..."
                    downloadAndAutoPackageVmDriver(vm, driverId)
                } else {
                    _statusBanner.value = "Select a VM first to attach ${item.title}."
                }
            }
            com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix.DownloadBackend.WINE_MONO_GECKO -> {
                if (vm != null) {
                    if (item.id.contains("gecko", ignoreCase = true)) {
                        installWineGeckoForContainer(vm)
                    } else {
                        installDotNetMonoForContainer(vm)
                    }
                } else {
                    _statusBanner.value = "Select a Wine container first to install ${item.title}."
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Smart Assistant (100% Offline Local Diagnostics, Health, Auto-Tune & Log Chat)
    // -------------------------------------------------------------------------

    val snappyApiStatus: StateFlow<com.ruralerides.snapvm.engine.SnappyCloudClient.ApiOnlineStatus> =
        com.ruralerides.snapvm.engine.SnappyCloudClient.apiOnlineStatus

    private val _smartAssistantState = MutableStateFlow(SmartAssistantUiState())
    val smartAssistantState: StateFlow<SmartAssistantUiState> = _smartAssistantState.asStateFlow()

    fun checkSnappyApiOnlineStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val settings = com.ruralerides.snapvm.engine.SnappyContextPacker.loadSettings(appCtx)
            com.ruralerides.snapvm.engine.SnappyCloudClient.checkApiOnlineStatus(
                userOverrideKey = settings.userApiKeyOverride,
                preferredModel = settings.preferredModel
            )
        }
    }

    fun selectSmartAssistantSection(section: SmartAssistantSection) {
        _smartAssistantState.value = _smartAssistantState.value.copy(selectedSection = section)
    }

    fun setSmartAssistantTargetFilter(filter: String) {
        val normalized = when (filter.uppercase(java.util.Locale.ROOT)) {
            "VM", "WINE", "ALL" -> filter.uppercase(java.util.Locale.ROOT)
            else -> "ALL"
        }
        _smartAssistantState.value = _smartAssistantState.value.copy(targetFilter = normalized)
        refreshSmartAssistant(resolveDefaultAssistantVm(null, normalized))
    }

    suspend fun updateVmEntityFromAi(updatedVm: VirtualMachineEntity) {
        withContext(Dispatchers.IO) {
            repository.updateVm(updatedVm)
        }
        withContext(Dispatchers.Main) {
            _statusBanner.value = "Snappy updated '${updatedVm.name}'"
        }
        refreshSmartAssistant(updatedVm)
    }

    suspend fun handleVmAiAction(
        actionId: com.ruralerides.snapvm.engine.SnappyAiOrchestrator.SnappyActionId,
        vm: VirtualMachineEntity?
    ): Pair<Boolean, String> {
        val appCtx = getApplication<Application>()
        return when (actionId) {
            com.ruralerides.snapvm.engine.SnappyAiOrchestrator.SnappyActionId.VM_QMP_BALLOON_RECLAIM -> {
                reclaimGuestRamViaQmpBalloon()
                true to "Sent QMP virtio-balloon RAM reclaim request to active VM."
            }
            com.ruralerides.snapvm.engine.SnappyAiOrchestrator.SnappyActionId.VM_SEND_ACPI_WAKEUP -> {
                systemWakeupViaQmp()
                true to "Sent ACPI system wakeup signal via QMP."
            }
            com.ruralerides.snapvm.engine.SnappyAiOrchestrator.SnappyActionId.VM_CLEAN_STALE_SOCKETS -> {
                val report = withContext(Dispatchers.IO) {
                    com.ruralerides.snapvm.engine.SnappyVmFeaturePack.scanAndCleanStaleSockets(appCtx.filesDir)
                }
                true to report.summary
            }
            else -> false to "Action ${actionId.name} handled via container/VM executor."
        }
    }

    fun cleanOrphanedSocketsAndLocks() {
        viewModelScope.launch(Dispatchers.IO) {
            val report = com.ruralerides.snapvm.engine.SnappyVmFeaturePack.scanAndCleanStaleSockets(
                getApplication<Application>().filesDir
            )
            withContext(Dispatchers.Main) {
                _statusBanner.value = report.summary
            }
        }
    }

    fun autoOptimizeAllVms() {
        viewModelScope.launch(Dispatchers.IO) {
            val vms = virtualMachines.value.filter {
                !WineContainerConfigStore.isWineEnvironment(it) &&
                    it.engineType != VirtualizationEngineType.FEX_WINE_DXVK
            }
            if (vms.isEmpty()) {
                withContext(Dispatchers.Main) {
                    _statusBanner.value = "No QEMU/AVF/UTM VMs found to optimize."
                }
                return@launch
            }
            val specs = _hostSpecs.value
            val preFlight = preFlightStatus.value
            var updatedCount = 0
            vms.forEach { vm ->
                val opt = VmBootHealthAdvisor.applyAutoOptimize(vm, specs, preFlight)
                if (opt != vm) {
                    repository.updateVm(opt)
                    updatedCount++
                }
            }
            withContext(Dispatchers.Main) {
                _statusBanner.value = if (updatedCount > 0) {
                    "Auto-Optimized $updatedCount/${vms.size} VM configuration(s) cleanly."
                } else {
                    "All ${vms.size} VM(s) are already tuned for your device."
                }
            }
        }
    }

    fun captureAndSavePngScreenshot(bitmap: android.graphics.Bitmap?, label: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = com.ruralerides.snapvm.engine.SnappyVmFeaturePack.captureBitmapToPicturesOrAppFiles(
                context = getApplication<Application>(),
                bitmap = bitmap,
                label = label
            )
            withContext(Dispatchers.Main) {
                _statusBanner.value = res.message
            }
        }
    }

    fun refreshSmartAssistant(vm: VirtualMachineEntity?) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val current = _smartAssistantState.value
            val targetVm = vm ?: resolveDefaultAssistantVm(current.selectedContainerId, current.targetFilter)
            _smartAssistantState.value = current.copy(
                selectedContainerId = targetVm?.id ?: current.selectedContainerId,
                isScanning = true
            )

            val freshHostSpecs = runCatching { procReader.readHostSpecs() }.getOrDefault(_hostSpecs.value)
            _hostSpecs.value = freshHostSpecs
            val liveGpu = runCatching {
                com.ruralerides.snapvm.engine.TurnipDriverManager.readLiveGpuTelemetry(appCtx)
            }.getOrDefault(com.ruralerides.snapvm.engine.LiveGpuTelemetrySnapshot())
            val isWineTarget = targetVm != null && com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(targetVm)
            val rawLogLines = if (isWineTarget) {
                wineLogs.value.map { it.text }
            } else {
                qemuLogs.value.map { it.text }
            }
            val logAnomalies = com.ruralerides.snapvm.engine.SnappyVmFeaturePack.extractLogAnomalies(rawLogLines)
            val activePrompt = if (isWineTarget) safeModeCrashPrompt.value else null

            if (targetVm == null) {
                val bottleneck = com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.analyzeBottlenecks(
                    hostSpecs = freshHostSpecs,
                    telemetry = _processTelemetry.value,
                    liveGpu = liveGpu,
                    config = null,
                    gpuTier = null,
                    recentLogs = rawLogLines
                )
                _smartAssistantState.value = _smartAssistantState.value.copy(
                    isScanning = false,
                    activeConfig = null,
                    activeGpuTier = null,
                    healthReport = null,
                    recentCrashDiagnosis = null,
                    presetPreviews = emptyList(),
                    bottleneckReport = bottleneck,
                    vmHealthReport = null,
                    vmBootCrashDiagnosis = null,
                    vmBottleneckReport = null,
                    logAnomalies = logAnomalies,
                    discoveredExecutables = emptyList()
                )
                return@launch
            }

            if (!isWineTarget) {
                val preFlight = preFlightStatus.value
                val vmHealth = VmBootHealthAdvisor.auditVm(targetVm, freshHostSpecs, preFlight)
                val vmErrLines = vmRuntimeErrors.value[targetVm.id].orEmpty().map { it.text }
                val combinedVmLogs = rawLogLines + vmErrLines
                val exit = if (activeQemuVmId.value == targetVm.id) (qemuLastExitCode.value ?: 0) else 0
                val vmCrash = if (exit != 0 || vmErrLines.isNotEmpty() || logAnomalies.isNotEmpty()) {
                    QemuCrashAnalyzer.analyze(combinedVmLogs, if (exit != 0) exit else 1)
                } else {
                    null
                }
                val vmBottlenecks = com.ruralerides.snapvm.engine.SnappyVmFeaturePack.analyzeVmHardwareBottlenecks(
                    vm = targetVm,
                    hostSpecs = freshHostSpecs
                )
                val bottleneck = com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.analyzeBottlenecks(
                    hostSpecs = freshHostSpecs,
                    telemetry = _processTelemetry.value,
                    liveGpu = liveGpu,
                    config = null,
                    gpuTier = null,
                    recentLogs = combinedVmLogs
                )
                _smartAssistantState.value = _smartAssistantState.value.copy(
                    selectedContainerId = targetVm.id,
                    isScanning = false,
                    activeConfig = null,
                    activeGpuTier = null,
                    healthReport = null,
                    recentCrashDiagnosis = null,
                    presetPreviews = emptyList(),
                    bottleneckReport = bottleneck,
                    vmHealthReport = vmHealth,
                    vmBootCrashDiagnosis = vmCrash,
                    vmBottleneckReport = vmBottlenecks,
                    logAnomalies = logAnomalies,
                    discoveredExecutables = emptyList()
                )
                return@launch
            }

            val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${targetVm.id}").apply { mkdirs() }
            val config = WineContainerConfigStore.loadOrCreate(appCtx, targetVm)
            val gpuResolution = runCatching {
                com.ruralerides.snapvm.engine.WineEngineFutureGuard.resolveVerifiedGpuStack(
                    filesDir = appCtx.filesDir,
                    nativeLibraryDir = appCtx.applicationInfo.nativeLibraryDir.orEmpty(),
                    config = config,
                    env = mutableMapOf()
                )
            }.getOrNull()
            val gpuTier = gpuResolution?.tier
            val runtimeId = _selectedBionicWineRuntime.value.id

            val healthReport = com.ruralerides.snapvm.engine.SnapVmLocalDoctor.scanContainerHealth(
                filesDir = appCtx.filesDir,
                prefixDir = prefixDir,
                config = config,
                activeRuntimeId = runtimeId,
                gpuTier = gpuTier,
                checkTcp = true
            )
            val wineErrLines = wineContainerErrors.value[targetVm.id].orEmpty().map { it.text }
            val combinedWineLogs = rawLogLines + wineErrLines
            val crashDiag = if (activePrompt != null) {
                com.ruralerides.snapvm.engine.SnapVmLocalDoctor.diagnoseAppCrash(
                    exeName = activePrompt.exeName,
                    exitCode = activePrompt.exitCode,
                    logLines = combinedWineLogs + listOfNotNull(activePrompt.diagnosis?.lastErrLine),
                    missingDllName = activePrompt.diagnosis?.missingDllName,
                    activeGpuTier = gpuTier
                )
            } else {
                val inferredCode = when {
                    combinedWineLogs.any { it.contains("code 135", true) || it.contains("SIGBUS", true) } -> 135
                    combinedWineLogs.any { it.contains("code 139", true) || it.contains("SIGSEGV", true) } -> 139
                    combinedWineLogs.any { it.contains("map_fixed_area", true) || it.contains("try_map_free_area", true) } -> 137
                    combinedWineLogs.any { it.contains("code 84", true) } -> 84
                    combinedWineLogs.any { it.contains("import_dll", true) } -> 53
                    else -> if (activeWineContainerId.value == targetVm.id) (wineLastExitCode.value ?: 0) else 0
                }
                if (inferredCode != 0 || combinedWineLogs.any { it.contains("winegstreamer_create_video_decoder", true) || it.contains("icd=none", true) }) {
                    com.ruralerides.snapvm.engine.SnapVmLocalDoctor.diagnoseAppCrash(
                        exeName = targetVm.name,
                        exitCode = if (inferredCode != 0) inferredCode else 1,
                        logLines = combinedWineLogs,
                        activeGpuTier = gpuTier
                    )
                } else {
                    null
                }
            }
            val presets = com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.evaluatePresets(config, gpuTier)
            val bottleneck = com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.analyzeBottlenecks(
                hostSpecs = freshHostSpecs,
                telemetry = _processTelemetry.value,
                liveGpu = liveGpu,
                config = config,
                gpuTier = gpuTier,
                recentLogs = combinedWineLogs
            )
            val discoveredExes = com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.discoverContainerExecutables(prefixDir)

            _smartAssistantState.value = _smartAssistantState.value.copy(
                selectedContainerId = targetVm.id,
                isScanning = false,
                activeConfig = config,
                activeGpuTier = gpuTier,
                healthReport = healthReport,
                recentCrashDiagnosis = crashDiag,
                presetPreviews = presets,
                bottleneckReport = bottleneck,
                vmHealthReport = null,
                vmBootCrashDiagnosis = null,
                vmBottleneckReport = null,
                logAnomalies = logAnomalies,
                discoveredExecutables = discoveredExes
            )
        }
    }

    private fun resolveDefaultAssistantVm(
        preferredId: Int?,
        filter: String = _smartAssistantState.value.targetFilter
    ): VirtualMachineEntity? {
        val all = virtualMachines.value
        val scoped = when (filter.uppercase(java.util.Locale.ROOT)) {
            "VM" -> all.filter { com.ruralerides.snapvm.engine.EngineModeRouter.isQemuVm(it) }
            "WINE" -> all.filter { com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(it) }
            else -> all
        }.ifEmpty { all }
        val activeMatch = when (filter.uppercase(java.util.Locale.ROOT)) {
            "WINE" -> scoped.firstOrNull { it.id == activeWineContainerId.value }
            "VM" -> scoped.firstOrNull { it.id == activeQemuVmId.value }
            else -> scoped.firstOrNull { it.id == activeWineContainerId.value }
                ?: scoped.firstOrNull { it.id == activeQemuVmId.value }
        }
        return scoped.firstOrNull { it.id == preferredId }
            ?: activeMatch
            ?: scoped.firstOrNull { it.id == _selectedWineVmId.value }
            ?: scoped.firstOrNull()
    }

    fun applySmartAssistantFix(
        vm: VirtualMachineEntity,
        action: com.ruralerides.snapvm.engine.SnapVmLocalDoctor.DoctorFixAction
    ) {
        when (action) {
            com.ruralerides.snapvm.engine.SnapVmLocalDoctor.DoctorFixAction.INSTALL_VCPP_X64 -> {
                installRuntimePackageInWine(vm, VmSoftwarePackageId.VCREDIST_2015_2022_X64)
                _smartAssistantState.value = _smartAssistantState.value.copy(
                    lastFixFeedback = "Started silent Visual C++ 2015–2022 x64 installation for '${vm.name}'."
                )
                return
            }
            com.ruralerides.snapvm.engine.SnapVmLocalDoctor.DoctorFixAction.INSTALL_WINE_MONO -> {
                installRuntimePackageInWine(vm, VmSoftwarePackageId.WINE_MONO_RUNTIME)
                _smartAssistantState.value = _smartAssistantState.value.copy(
                    lastFixFeedback = "Started Wine Mono (.NET) installation for '${vm.name}'."
                )
                return
            }
            else -> Unit
        }

        viewModelScope.launch(Dispatchers.IO) {
            _smartAssistantState.value = _smartAssistantState.value.copy(isApplyingFix = true)
            val appCtx = getApplication<Application>()
            val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
            val existing = WineContainerConfigStore.loadOrCreate(appCtx, vm)
            val result = com.ruralerides.snapvm.engine.SnapVmLocalDoctor.executeLocalFix(
                filesDir = appCtx.filesDir,
                prefixDir = prefixDir,
                config = existing,
                action = action
            )
            processManager.appendLog("SYSTEM", "[SMART-ASSISTANT] ${result.summary}")
            withContext(Dispatchers.Main) {
                _statusBanner.value = result.summary
            }
            _smartAssistantState.value = _smartAssistantState.value.copy(
                isApplyingFix = false,
                lastFixFeedback = result.summary
            )
            refreshSmartAssistant(vm)
        }
    }

    fun repairAllSmartAssistantIssues(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val actions = _smartAssistantState.value.healthReport?.repairableActions.orEmpty()
                .filter {
                    it != com.ruralerides.snapvm.engine.SnapVmLocalDoctor.DoctorFixAction.INSTALL_VCPP_X64 &&
                        it != com.ruralerides.snapvm.engine.SnapVmLocalDoctor.DoctorFixAction.INSTALL_WINE_MONO
                }
            if (actions.isEmpty()) {
                _smartAssistantState.value = _smartAssistantState.value.copy(
                    lastFixFeedback = "All safe container checks already pass."
                )
                return@launch
            }
            _smartAssistantState.value = _smartAssistantState.value.copy(isApplyingFix = true)
            val appCtx = getApplication<Application>()
            val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
            var currentCfg = WineContainerConfigStore.loadOrCreate(appCtx, vm)
            var appliedCount = 0
            actions.forEach { action ->
                val res = com.ruralerides.snapvm.engine.SnapVmLocalDoctor.executeLocalFix(
                    filesDir = appCtx.filesDir,
                    prefixDir = prefixDir,
                    config = currentCfg,
                    action = action
                )
                currentCfg = res.updatedConfig
                if (res.success) appliedCount++
                processManager.appendLog("SYSTEM", "[SMART-ASSISTANT] ${res.summary}")
            }
            val msg = "Repaired $appliedCount container health item(s) for '${vm.name}'."
            withContext(Dispatchers.Main) {
                _statusBanner.value = msg
            }
            _smartAssistantState.value = _smartAssistantState.value.copy(
                isApplyingFix = false,
                lastFixFeedback = msg
            )
            refreshSmartAssistant(vm)
        }
    }

    fun applySmartAssistantPreset(
        vm: VirtualMachineEntity,
        presetId: com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.SmartTunePresetId
    ) {
        applySmartAssistantFix(vm, presetId.fixAction)
    }

    fun inspectSmartAssistantExecutable(vm: VirtualMachineEntity, file: File) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
            val config = WineContainerConfigStore.loadOrCreate(appCtx, vm)
            val wineRootfs = Box64WineRootfsHelper.findWineRootfs(appCtx)
            val report = com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.inspectExecutable(
                file = file,
                prefixDir = prefixDir,
                config = config,
                wineRootfs = wineRootfs
            )
            _smartAssistantState.value = _smartAssistantState.value.copy(
                selectedSection = SmartAssistantSection.INSPECTOR,
                inspectedExeReport = report
            )
        }
    }

    fun inspectSmartAssistantUri(vm: VirtualMachineEntity, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val displayName = resolveSafDisplayName(appCtx, uri) ?: "selected_binary.exe"
            val tempDir = File(appCtx.cacheDir, "smart_inspector").apply { mkdirs() }
            val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val tempFile = File(tempDir, safeName)
            try {
                appCtx.contentResolver.openInputStream(uri)?.use { input ->
                    tempFile.outputStream().use { out ->
                        // Copy up to 64 MB for PE header + import/ZIP inspection
                        val buf = ByteArray(16 * 1024)
                        var total = 0L
                        val maxBytes = 64L * 1024L * 1024L
                        while (total < maxBytes) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            total += read
                        }
                    }
                }
                val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
                val config = WineContainerConfigStore.loadOrCreate(appCtx, vm)
                val wineRootfs = Box64WineRootfsHelper.findWineRootfs(appCtx)
                val report = com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.inspectExecutable(
                    file = tempFile,
                    prefixDir = prefixDir,
                    config = config,
                    wineRootfs = wineRootfs
                ).copy(fileName = displayName)
                _smartAssistantState.value = _smartAssistantState.value.copy(
                    selectedSection = SmartAssistantSection.INSPECTOR,
                    inspectedExeReport = report
                )
            } catch (e: Exception) {
                _smartAssistantState.value = _smartAssistantState.value.copy(
                    lastFixFeedback = "Could not inspect '$displayName': ${e.message ?: "unreadable file"}"
                )
            } finally {
                runCatching { tempFile.delete() }
            }
        }
    }

    private fun resolveSafDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    fun launchInspectedExecutable(
        vm: VirtualMachineEntity,
        report: com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.ExeCompatibilityReport
    ) {
        if (report.isBlockedArm64) {
            _statusBanner.value = "Blocked: ARM64 Windows PE (0xAA64) cannot run under x64 Wine/Box64."
            return
        }
        val hostFile = File(report.hostPath)
        if (!hostFile.isFile) {
            _statusBanner.value = "External inspected files must be imported into the container before launching."
            return
        }
        selectWineContainer(vm.id)
        selectWineTab(WineWorkspaceTab.VIEWER)
        wineProcessManager.launchWineExecutableInActiveSession(vm, hostFile.absolutePath, forceSafeMode = false)
    }

    fun sendSmartAssistantQuery(vm: VirtualMachineEntity?, query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        val userMsg = com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.AssistantChatMessage(
            id = "user_${System.currentTimeMillis()}",
            isUser = true,
            headline = "You",
            body = trimmed
        )
        val state = _smartAssistantState.value
        val isWineTarget = vm != null && com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(vm)
        val logLines = if (isWineTarget) wineLogs.value.map { it.text } else qemuLogs.value.map { it.text }
        val reply = com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor.answerLiveQuery(
            query = trimmed,
            logLines = logLines,
            config = state.activeConfig,
            healthReport = state.healthReport,
            bottleneckReport = state.bottleneckReport,
            lastCrash = if (isWineTarget) safeModeCrashPrompt.value else null,
            containerName = vm?.name ?: "Active Target"
        )
        _smartAssistantState.value = state.copy(
            selectedSection = SmartAssistantSection.LOG_CHAT,
            chatMessages = (state.chatMessages + userMsg + reply).takeLast(30)
        )
    }

    fun clearSmartAssistantChat() {
        _smartAssistantState.value = _smartAssistantState.value.copy(chatMessages = emptyList())
    }

    fun openSmartAssistantForCrash(vm: VirtualMachineEntity?, prompt: SafeModeCrashPrompt?) {
        val isWine = vm?.let { com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(it) }
            ?: (_workspaceMode.value == SnapVmWorkspaceMode.WINE_CONTAINERS)
        if (isWine) {
            _workspaceMode.value = SnapVmWorkspaceMode.WINE_CONTAINERS
            _wineTab.value = WineWorkspaceTab.ASSISTANT
        } else {
            _workspaceMode.value = SnapVmWorkspaceMode.VIRTUAL_MACHINES
            _selectedTab.value = AppTab.ASSISTANT
        }
        _smartAssistantState.value = _smartAssistantState.value.copy(
            targetFilter = if (isWine) "WINE" else "VM",
            selectedContainerId = vm?.id ?: _smartAssistantState.value.selectedContainerId,
            selectedSection = SmartAssistantSection.HEALTH_CRASH
        )
        refreshSmartAssistant(vm)
        if (prompt != null) {
            sendSmartAssistantQuery(vm, "Why did ${prompt.exeName} crash with exit code ${prompt.exitCode}?")
        }
    }

    fun installRuntimePackageInWine(vm: VirtualMachineEntity, pkgId: VmSoftwarePackageId) {
        wineProcessManager.clearDetectedMissingDll()
        wineProcessManager.dismissSafeModeCrashPrompt()
        val appCtx = getApplication<Application>()
        val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }

        fun executeDownloadedRuntime() {
            viewModelScope.launch(Dispatchers.IO) {
                val wineCfg = runCatching { WineContainerConfigStore.loadOrCreate(appCtx, vm) }.getOrNull()
                WineContainerConfigStore.ensureWineDosDevices(appCtx.filesDir, prefixDir, wineCfg)
                WineContainerConfigStore.syncCatalogToWinePrefix(
                    filesDir = appCtx.filesDir,
                    containerId = vm.id,
                    prefixDir = prefixDir
                ) { stream, msg -> wineProcessManager.appendLog(stream, msg) }
                softwareManager.refreshVmSoftware(vm.id)

                val cleanName = File(pkgId.fileName).name
                val winPath = "E:\\$cleanName"
                if (pkgId == VmSoftwarePackageId.WINE_MONO_RUNTIME || pkgId == VmSoftwarePackageId.WINE_GECKO_X64) {
                    com.ruralerides.snapvm.engine.WineMonoGeckoProvisioner.deployMonoAndGecko(appCtx.filesDir, prefixDir)
                }
                val guestCmd = when (pkgId) {
                    VmSoftwarePackageId.VCREDIST_2015_2022_X64,
                    VmSoftwarePackageId.VCREDIST_2015_2022_X86,
                    VmSoftwarePackageId.VCREDIST_2013_X64,
                    VmSoftwarePackageId.VCREDIST_2013_X86 ->
                        "\"$winPath\" /install /quiet /norestart"
                    VmSoftwarePackageId.DX9_10_11_LEGACY_RUNTIME -> {
                        writeDirectXNativeBuiltinOverrides(prefixDir)
                        "cmd.exe /c \"$winPath\" /Q /T:C:\\dxtemp && C:\\dxtemp\\DXSETUP.exe /silent"
                    }
                    VmSoftwarePackageId.WINE_MONO_RUNTIME,
                    VmSoftwarePackageId.WINE_GECKO_X64 ->
                        "msiexec.exe /i \"$winPath\""
                    else -> if (cleanName.endsWith(".msi", ignoreCase = true)) {
                        "msiexec.exe /i \"$winPath\""
                    } else {
                        winPath
                    }
                }

                val isRunning = (wineProcessManager.wineRuntimeState.value == QemuProcessState.RUNNING ||
                    wineProcessManager.wineRuntimeState.value == QemuProcessState.STARTING) &&
                    wineProcessManager.activeWineContainerId.value == vm.id
                if (isRunning) {
                    val ok = wineProcessManager.launchWineExecutableInActiveSession(vm, guestCmd)
                    withContext(Dispatchers.Main) {
                        _statusBanner.value = if (ok) {
                            "Executing ${pkgId.title} silently inside '${vm.name}'..."
                        } else {
                            "Synced $cleanName to E:\\ — open Viewer to finish installing ${pkgId.title}."
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        _statusBanner.value = "Launching '${vm.name}' to install ${pkgId.title}..."
                    }
                    launchWindowsProgramInWine(vm, guestCmd)
                }
            }
        }

        // If already cached on disk, skip re-downloading and execute right away
        val cachedState = softwareManager.softwareStates.value["${vm.id}_${pkgId.name}"]
        if (cachedState?.isDownloaded == true && !cachedState.localFilePath.isNullOrBlank() && File(cachedState.localFilePath).isFile) {
            executeDownloadedRuntime()
            return
        }

        _statusBanner.value = "Downloading ${pkgId.title} (${pkgId.approxSizeLabel})..."
        softwareManager.downloadAndAutoPackageSoftware(vm, pkgId) { fileOrIso, summary ->
            if (fileOrIso.isFile && fileOrIso.length() > 0L) {
                executeDownloadedRuntime()
            } else {
                viewModelScope.launch(Dispatchers.Main) {
                    _statusBanner.value = "Failed to download ${pkgId.title}: $summary"
                }
            }
        }
    }

    private fun writeDirectXNativeBuiltinOverrides(prefixDir: File) {
        if (!com.ruralerides.snapvm.engine.WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return
        val userReg = File(prefixDir, "user.reg")
        if (!userReg.isFile || userReg.length() == 0L) return
        val requiredKeys = listOf(
            "d3dcompiler_43",
            "d3dcompiler_47",
            "d3dx9_43",
            "xaudio2_7",
            "xinput1_3",
            "xinput1_4"
        )
        runCatching {
            val content = userReg.readText(Charsets.UTF_8)
            val missing = requiredKeys.filter { k -> !content.contains("\"$k\"=", ignoreCase = true) }
            if (missing.isNotEmpty()) {
                val block = buildString {
                    appendLine()
                    appendLine("[Software\\\\Wine\\\\DllOverrides] ${System.currentTimeMillis() / 1000L}")
                    missing.forEach { k -> appendLine("\"$k\"=\"native,builtin\"") }
                }
                userReg.appendText(block, Charsets.UTF_8)
            }
        }
    }

    fun installMissingDllPackage(vm: VirtualMachineEntity, pkgId: VmSoftwarePackageId) {
        installRuntimePackageInWine(vm, pkgId)
    }

    fun importCustomDllFromUri(
        vm: VirtualMachineEntity,
        uri: Uri,
        onComplete: ((CustomDllImportResult) -> Unit)? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            var fileName = "imported.dll"
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex != -1 && cursor.moveToFirst()) {
                    val rawName = cursor.getString(nameIndex)
                    if (!rawName.isNullOrBlank()) {
                        fileName = File(rawName).name
                            .replace(Regex("[^A-Za-z0-9._-]"), "_")
                            .ifBlank { "imported.dll" }
                            .take(64)
                    }
                }
            }
            val tempFile = File(context.cacheDir, "temp_custom_dll_${System.currentTimeMillis()}_$fileName")
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                    }
                }
                val config = WineContainerConfigStore.loadConfig(context.filesDir, vm.id)
                val prefixDir = WineContainerConfigStore.resolvePrefixDir(context.filesDir, vm.id, config)
                val res = WineMissingDllDetector.importCustomDll(
                    prefixDir = prefixDir,
                    config = config,
                    filesDir = context.filesDir,
                    sourceFile = tempFile,
                    displayName = fileName
                )
                if (res.updatedConfig != null) {
                    WineContainerConfigStore.saveConfig(context.filesDir, vm.id, res.updatedConfig)
                }
                wineProcessManager.clearDetectedMissingDll()
                withContext(Dispatchers.Main) {
                    _statusBanner.value = res.summary
                    onComplete?.invoke(res)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _statusBanner.value = "Failed to import custom DLL: ${e.message}"
                }
            } finally {
                runCatching { tempFile.delete() }
            }
        }
    }

    fun installDotNetMonoForContainer(vm: VirtualMachineEntity) {
        wineProcessManager.dismissPendingDotNetMonoPrompt()
        _statusBanner.value = "Preparing Wine Mono (.NET) for '${vm.name}'..."
        val app = getApplication<Application>()
        val prefixDir = File(app.filesDir, "wine_prefix_vm_${vm.id}")
        com.ruralerides.snapvm.engine.WineMonoGeckoProvisioner.deployMonoAndGecko(app.filesDir, prefixDir)
        val monoMsi = com.ruralerides.snapvm.engine.WineMonoGeckoProvisioner.findMonoMsi(app.filesDir)
        if (monoMsi != null && monoMsi.isFile) {
            val winPath = "E:\\${monoMsi.name}"
            launchWindowsProgramInWine(vm, "msiexec.exe /i \"$winPath\"")
            _statusBanner.value = "Launching Wine Mono installer inside '${vm.name}'..."
            return
        }
        _statusBanner.value = "Downloading Wine Mono runtime..."
        softwareManager.downloadAndAutoPackageSoftware(vm, VmSoftwarePackageId.WINE_MONO_RUNTIME) { isoFile, summary ->
            com.ruralerides.snapvm.engine.WineMonoGeckoProvisioner.deployMonoAndGecko(app.filesDir, prefixDir)
            val downloadedMsi = com.ruralerides.snapvm.engine.WineMonoGeckoProvisioner.findMonoMsi(app.filesDir)
            if (downloadedMsi != null) {
                launchWindowsProgramInWine(vm, "msiexec.exe /i \"E:\\${downloadedMsi.name}\"")
            }
            viewModelScope.launch(Dispatchers.Main) {
                _statusBanner.value = if (isoFile.isFile) "Installed Wine Mono: $summary" else "Failed to install Wine Mono: $summary"
            }
        }
    }

    fun installWineGeckoForContainer(vm: VirtualMachineEntity) {
        _statusBanner.value = "Preparing Wine Gecko (HTML Engine) for '${vm.name}'..."
        val app = getApplication<Application>()
        val prefixDir = File(app.filesDir, "wine_prefix_vm_${vm.id}")
        com.ruralerides.snapvm.engine.WineMonoGeckoProvisioner.deployMonoAndGecko(app.filesDir, prefixDir)
        val geckoMsi = com.ruralerides.snapvm.engine.WineMonoGeckoProvisioner.findGeckoMsi(app.filesDir)
        if (geckoMsi != null && geckoMsi.isFile) {
            val winPath = "E:\\${geckoMsi.name}"
            launchWindowsProgramInWine(vm, "msiexec.exe /i \"$winPath\"")
            _statusBanner.value = "Launching Wine Gecko installer inside '${vm.name}'..."
            return
        }
        _statusBanner.value = "Downloading Wine Gecko web engine..."
        softwareManager.downloadAndAutoPackageSoftware(vm, VmSoftwarePackageId.WINE_GECKO_X64) { isoFile, summary ->
            com.ruralerides.snapvm.engine.WineMonoGeckoProvisioner.deployMonoAndGecko(app.filesDir, prefixDir)
            val downloadedMsi = com.ruralerides.snapvm.engine.WineMonoGeckoProvisioner.findGeckoMsi(app.filesDir)
            if (downloadedMsi != null) {
                launchWindowsProgramInWine(vm, "msiexec.exe /i \"E:\\${downloadedMsi.name}\"")
            }
            viewModelScope.launch(Dispatchers.Main) {
                _statusBanner.value = if (isoFile.isFile) "Installed Wine Gecko: $summary" else "Failed to install Wine Gecko: $summary"
            }
        }
    }

    fun launchDotNetAppIgnoringMonoPrompt(vm: VirtualMachineEntity, guestCommand: String) {
        wineProcessManager.dismissPendingDotNetMonoPrompt()
        launchWindowsProgramInWine(vm, guestCommand)
    }

    fun runBrowserReadinessFixAll(
        vm: VirtualMachineEntity,
        onDone: ((Boolean, String) -> Unit)? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _statusBanner.value = "Running Browser Compatibility Auto-Fix for '${vm.name}'..."
            val config = WineContainerConfigStore.loadConfig(getApplication<Application>().filesDir, vm.id)
            val prefixDir = WineContainerConfigStore.resolvePrefixDir(getApplication<Application>().filesDir, vm.id, config)
            val nativeLibDir = getApplication<Application>().applicationInfo.nativeLibraryDir ?: ""
            val report = runCatching {
                WineBrowserReadinessManager.fixAllForBrowsers(
                    filesDir = getApplication<Application>().filesDir,
                    prefixDir = prefixDir,
                    containerId = vm.id,
                    nativeLibraryDir = nativeLibDir,
                    config = config,
                    context = getApplication<Application>()
                ) { progressMsg ->
                    viewModelScope.launch(Dispatchers.Main) {
                        _statusBanner.value = progressMsg
                    }
                }
            }.getOrNull()

            withContext(Dispatchers.Main) {
                if (report != null) {
                    val summary = "Browser Auto-Fix complete (${report.passCount}/${report.totalChecks} checks passing)."
                    _statusBanner.value = summary
                    onDone?.invoke(report.isAllPassing, summary)
                } else {
                    val err = "Browser Auto-Fix encountered an unexpected error."
                    _statusBanner.value = err
                    onDone?.invoke(false, err)
                }
            }
        }
    }

    fun installWebVideoCodecs(onDone: ((Boolean, String) -> Unit)? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            _statusBanner.value = "Downloading Web Video Codecs (libvpx, libopus, libx264, libdav1d)..."
            val app = getApplication<Application>()
            val result = WineBrowserReadinessManager.installWebVideoCodecs(
                context = app,
                filesDir = app.filesDir
            )
            withContext(Dispatchers.Main) {
                result.fold(
                    onSuccess = { res ->
                        val msg = "Installed ${res.installedCount} web video codec libraries."
                        _statusBanner.value = msg
                        onDone?.invoke(true, msg)
                    },
                    onFailure = { err ->
                        val msg = "Failed to install web video codecs: ${err.message}"
                        _statusBanner.value = msg
                        onDone?.invoke(false, msg)
                    }
                )
            }
        }
    }

    fun restartActiveWineserver(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val prefixDir = File(app.filesDir, "wine_prefix_vm_${vm.id}")
            wineProcessManager.restartActiveWineserver(prefixDir)
            _statusBanner.value = "Restarted wineserver for ${vm.name}. Re-launching Wine desktop…"
            launchVm(vm)
        }
    }
    val secondaryVncFramebuffer: StateFlow<ImageBitmap?> = secondaryVncClient.framebuffer
    @Volatile
    private var wineButtonMask: Int = 0
    val vncCurrentFps: StateFlow<Int> = vncClient.currentFps
    val vncTargetFps: StateFlow<Int> = vncClient.targetFps
    val vncTurboVideoMode: StateFlow<Boolean> = vncClient.turboVideoMode
    val vncActiveButtonMask: StateFlow<Int> = vncClient.activeButtonMask
    val renderScale: StateFlow<Float> = vncClient.renderScale
    val isSandboxSession: StateFlow<Boolean> = processManager.isSandboxSession
    val activeVncSocketPath: StateFlow<String?> = processManager.activeVncSocketPath
    val audioStreaming: StateFlow<Boolean> = processManager.audioStreaming
    val audioMuted: StateFlow<Boolean> = processManager.audioMuted

    val shareServerRunning: StateFlow<Boolean> = shareServer.isRunning
    val shareServerPort: StateFlow<Int> = shareServer.listenPort
    val shareServerGuestUrl: StateFlow<String> = shareServer.guestHttpUrl
    val shareServerWebDavPath: StateFlow<String> = shareServer.guestWebDavPath
    val shareServerFiles: StateFlow<List<SharedFolderFileItem>> = shareServer.sharedFiles
    val shareServerStatus: StateFlow<String> = shareServer.statusText
    val shareServerRootLabel: StateFlow<String> = shareServer.activeRootLabel
    val shareServerLanMode: StateFlow<Boolean> = shareServer.isLanMode
    val shareServerAccessToken: StateFlow<String> = shareServer.activeAccessToken
    val shareServerLanUrl: StateFlow<String> = shareServer.lanDropUrl

    val lanNsdPeers: StateFlow<List<com.ruralerides.snapvm.engine.DiscoveredLanPeer>> = lanNsdEngine.peers
    val lanNsdDiscovering: StateFlow<Boolean> = lanNsdEngine.isDiscovering
    val lanNsdAdvertising: StateFlow<Boolean> = lanNsdEngine.isAdvertising
    val lanNsdStatus: StateFlow<String> = lanNsdEngine.statusText

    val voiceCopilotState: StateFlow<com.ruralerides.snapvm.engine.VoiceCopilotState> = voiceAutoTunerEngine.voiceState

    private val _ultraAiLatestResponse = MutableStateFlow<com.ruralerides.snapvm.engine.SnappyAiOrchestrator.SnappyResponse?>(null)
    val ultraAiLatestResponse: StateFlow<com.ruralerides.snapvm.engine.SnappyAiOrchestrator.SnappyResponse?> = _ultraAiLatestResponse.asStateFlow()

    private val _ultraAiBusy = MutableStateFlow(false)
    val ultraAiBusy: StateFlow<Boolean> = _ultraAiBusy.asStateFlow()

    private val _usbDevices = MutableStateFlow<List<UsbOtgDeviceInfo>>(emptyList())
    val usbDevices: StateFlow<List<UsbOtgDeviceInfo>> = _usbDevices.asStateFlow()

    val micCapturing: StateFlow<Boolean> = micBridge.isCapturing
    val micLevel: StateFlow<Float> = micBridge.inputLevel

    private val _externalDisplays = MutableStateFlow<List<ExternalDisplayInfo>>(emptyList())
    val externalDisplays: StateFlow<List<ExternalDisplayInfo>> = _externalDisplays.asStateFlow()

    private val _isExternalDisplayProjected = MutableStateFlow(false)
    val isExternalDisplayProjected: StateFlow<Boolean> = _isExternalDisplayProjected.asStateFlow()

    private val _activeExternalDisplayId = MutableStateFlow<Int?>(null)
    val activeExternalDisplayId: StateFlow<Int?> = _activeExternalDisplayId.asStateFlow()

    // Infinity Pack & Master Upgrade StateFlows
    private val _displayShaderFilter = MutableStateFlow(
        DisplayShaderFilter.fromId(prefs.getString("display_shader_filter", DisplayShaderFilter.OFF.id))
    )
    val displayShaderFilter: StateFlow<DisplayShaderFilter> = _displayShaderFilter.asStateFlow()

    private val _arrSyncEnabled = MutableStateFlow(prefs.getBoolean("arr_sync_enabled", true))
    val arrSyncEnabled: StateFlow<Boolean> = _arrSyncEnabled.asStateFlow()

    private val _hapticsEnabled = MutableStateFlow(prefs.getBoolean("haptics_enabled", true))
    val hapticsEnabled: StateFlow<Boolean> = _hapticsEnabled.asStateFlow()

    private val _autoSuspendOnLockEnabled = MutableStateFlow(prefs.getBoolean("auto_suspend_on_lock", false))
    val autoSuspendOnLockEnabled: StateFlow<Boolean> = _autoSuspendOnLockEnabled.asStateFlow()

    private val _isAdvancedMode = MutableStateFlow(prefs.getBoolean("advanced_mode_enabled", false))
    val isAdvancedMode: StateFlow<Boolean> = _isAdvancedMode.asStateFlow()

    fun setAdvancedMode(enabled: Boolean) {
        _isAdvancedMode.value = enabled
        prefs.edit().putBoolean("advanced_mode_enabled", enabled).apply()
        _statusBanner.value = if (enabled) {
            "Switched to Advanced / Developer Mode"
        } else {
            "Switched to Simple Plain-English Mode"
        }
    }

    private val _kioskPinCode = MutableStateFlow(prefs.getString("kiosk_pin_code", "") ?: "")
    val kioskPinCode: StateFlow<String> = _kioskPinCode.asStateFlow()

    private val _kioskLocked = MutableStateFlow(false)
    val kioskLocked: StateFlow<Boolean> = _kioskLocked.asStateFlow()

    private val _pointerSpeedScale = MutableStateFlow(
        prefs.getFloat("default_pointer_speed", 1.4f).coerceIn(0.4f, 3.0f)
    )
    val pointerSpeedScale: StateFlow<Float> = _pointerSpeedScale.asStateFlow()

    private val _touchCalibration = MutableStateFlow(
        TouchCalibrationConfig(
            pointerSpeedScale = prefs.getFloat("default_pointer_speed", 1.4f),
            trackpadAcceleration = prefs.getBoolean("touch_cal_trackpad_accel", true),
            trackpadTapToClick = prefs.getBoolean("touch_cal_tap_to_click", true),
            naturalScrolling = prefs.getBoolean("touch_cal_natural_scroll", false),
            scrollSpeedMultiplier = prefs.getFloat("touch_cal_scroll_speed", 1.0f),
            directTouchOffsetX = prefs.getFloat("touch_cal_offset_x", 0f),
            directTouchOffsetY = prefs.getFloat("touch_cal_offset_y", 0f),
            directTouchLongPressRightClick = prefs.getBoolean("touch_cal_long_press_rc", true),
            directTouchTwoFingerRightClick = prefs.getBoolean("touch_cal_two_finger_rc", true),
            showPrecisionCrosshair = prefs.getBoolean("touch_cal_crosshair", false)
        ).clamped()
    )
    val touchCalibration: StateFlow<TouchCalibrationConfig> = _touchCalibration.asStateFlow()

    private val _showPerfHudByDefault = MutableStateFlow(
        prefs.getBoolean("show_perf_hud_default", true)
    )
    val showPerfHudByDefault: StateFlow<Boolean> = _showPerfHudByDefault.asStateFlow()

    private val _autoBootAnyKeyEnabled = MutableStateFlow(
        prefs.getBoolean("auto_boot_any_key", true)
    )
    val autoBootAnyKeyEnabled: StateFlow<Boolean> = _autoBootAnyKeyEnabled.asStateFlow()

    private val _activeMonitorIndex = MutableStateFlow(0)
    val activeMonitorIndex: StateFlow<Int> = _activeMonitorIndex.asStateFlow()

    private val _hostGpuProbe = MutableStateFlow(
        VulkanDriverManager.probeHostGpu(allowEglProbe = false)
    )
    val hostGpuProbe: StateFlow<HostGpuProbeResult> = _hostGpuProbe.asStateFlow()

    private val _installedTurnipDrivers = MutableStateFlow<List<InstalledTurnipDriver>>(emptyList())
    val installedTurnipDrivers: StateFlow<List<InstalledTurnipDriver>> = _installedTurnipDrivers.asStateFlow()

    private val _activeTurnipDriverId = MutableStateFlow<String?>(VulkanDriverManager.getActiveDriverId(application))
    val activeTurnipDriverId: StateFlow<String?> = _activeTurnipDriverId.asStateFlow()

    private val _turnipTuDebugSysmem = MutableStateFlow(
        VulkanDriverManager.isTuDebugSysmemEnabled(application, allowEglProbe = false)
    )
    val turnipTuDebugSysmem: StateFlow<Boolean> = _turnipTuDebugSysmem.asStateFlow()

    private val _turnipAutoInstallBusy = MutableStateFlow(false)
    val turnipAutoInstallBusy: StateFlow<Boolean> = _turnipAutoInstallBusy.asStateFlow()

    private val _turnipStatusMessage = MutableStateFlow<String?>(null)
    val turnipStatusMessage: StateFlow<String?> = _turnipStatusMessage.asStateFlow()

    private val _appUpdateState = MutableStateFlow(AppUpdateManager.initialState())
    val appUpdateState: StateFlow<AppUpdateUiState> = _appUpdateState.asStateFlow()

    private val _appUpdateAutoCheckEnabled = MutableStateFlow(prefs.getBoolean("app_update_auto_check", true))
    val appUpdateAutoCheckEnabled: StateFlow<Boolean> = _appUpdateAutoCheckEnabled.asStateFlow()

    private val _dismissedUpdateBannerTag = MutableStateFlow<String?>(null)
    val dismissedUpdateBannerTag: StateFlow<String?> = _dismissedUpdateBannerTag.asStateFlow()

    private val _utmUpstreamStatus = MutableStateFlow(UtmUpstreamStatus())
    val utmUpstreamStatus: StateFlow<UtmUpstreamStatus> = _utmUpstreamStatus.asStateFlow()

    private val _lastOcrResult = MutableStateFlow<GuestSnapAndTextResult?>(null)
    val lastOcrResult: StateFlow<GuestSnapAndTextResult?> = _lastOcrResult.asStateFlow()

    private val _lastBenchmarkCard = MutableStateFlow<BenchmarkFlexCardResult?>(null)
    val lastBenchmarkCard: StateFlow<BenchmarkFlexCardResult?> = _lastBenchmarkCard.asStateFlow()

    private val _guestAgentStatus = MutableStateFlow<QemuGuestAgentClient.GuestAgentResult?>(null)
    val guestAgentStatus: StateFlow<QemuGuestAgentClient.GuestAgentResult?> = _guestAgentStatus.asStateFlow()

    private val _remoteIsoProbeResult = MutableStateFlow<RemoteHttpIsoProbeResult?>(null)
    val remoteIsoProbeResult: StateFlow<RemoteHttpIsoProbeResult?> = _remoteIsoProbeResult.asStateFlow()

    private val assetNotifJobs = java.util.concurrent.ConcurrentHashMap<VmAssetId, Job>()

    private val _box64RunnerOutput = MutableStateFlow<String?>(null)
    val box64RunnerOutput: StateFlow<String?> = _box64RunnerOutput.asStateFlow()

    private val _customMacros = MutableStateFlow<List<CustomKeyMacro>>(emptyList())
    val customMacros: StateFlow<List<CustomKeyMacro>> = _customMacros.asStateFlow()

    @Volatile
    private var capturedCursorX: Float = 400f

    @Volatile
    private var capturedCursorY: Float = 300f

    @Volatile
    private var lastExternalDeltaAtMs: Long = 0L

    private val externalTouchpadAccel = PointerAcceleration(1.4f).apply {
        speedScale = _touchCalibration.value.pointerSpeedScale
        accelerationEnabled = _touchCalibration.value.trackpadAcceleration
    }

    private val _useNativeSurfaceRenderer = MutableStateFlow(
        prefs.getBoolean("use_native_surface_renderer", true)
    )
    val useNativeSurfaceRenderer: StateFlow<Boolean> = _useNativeSurfaceRenderer.asStateFlow()

    private val _osTheme = MutableStateFlow(
        OsVisualTheme.fromId(prefs.getString("selected_os_theme", OsVisualTheme.SNAPVM_CYBER.id))
    )
    val osTheme: StateFlow<OsVisualTheme> = _osTheme.asStateFlow()

    private val _diskTargetDirectoryUri = MutableStateFlow<String?>(
        prefs.getString("disk_target_dir_uri", null)
    )
    val diskTargetDirectoryUri: StateFlow<String?> = _diskTargetDirectoryUri.asStateFlow()

    private val _diskTargetDirectoryName = MutableStateFlow(
        prefs.getString("disk_target_dir_name", null) ?: "Internal Storage (filesDir/disks)"
    )
    val diskTargetDirectoryName: StateFlow<String> = _diskTargetDirectoryName.asStateFlow()

    private val _selectedTab = MutableStateFlow(AppTab.MACHINES)
    val selectedTab: StateFlow<AppTab> = _selectedTab.asStateFlow()

    private val _hostSpecs = MutableStateFlow(procReader.readLightweightInitialSpecs())
    val hostSpecs: StateFlow<HostSystemSpecs> = _hostSpecs.asStateFlow()

    private val _processTelemetry = MutableStateFlow(
        procReader.sampleProcessTelemetry(pid = null, allocatedCores = 1, previousHistory = null)
    )
    val processTelemetry: StateFlow<ProcessTelemetrySnapshot> = _processTelemetry.asStateFlow()

    private val _createdLocalDisks = MutableStateFlow<List<DiskImageInfo>>(emptyList())
    val createdLocalDisks: StateFlow<List<DiskImageInfo>> = _createdLocalDisks.asStateFlow()

    private val _diskOperationProgress = MutableStateFlow(DiskOperationProgress())
    val diskOperationProgress: StateFlow<DiskOperationProgress> = _diskOperationProgress.asStateFlow()
    private var activeDiskOperationCancelFlag: AtomicBoolean? = null

    private val _inspectedSafDisks = MutableStateFlow<List<DiskImageInfo>>(emptyList())
    val inspectedSafDisks: StateFlow<List<DiskImageInfo>> = _inspectedSafDisks.asStateFlow()

    private val _showNetworkStatus = MutableStateFlow(true)
    val showNetworkStatus: StateFlow<Boolean> = _showNetworkStatus.asStateFlow()

    private val _isImmersiveFullscreen = MutableStateFlow(false)
    val isImmersiveFullscreen: StateFlow<Boolean> = _isImmersiveFullscreen.asStateFlow()

    private val _scalingMode = MutableStateFlow(
        ResolutionScalingMode.entries.firstOrNull {
            it.name == prefs.getString("default_scaling_mode", null)
        } ?: ResolutionScalingMode.FIT_ASPECT
    )
    val scalingMode: StateFlow<ResolutionScalingMode> = _scalingMode.asStateFlow()

    private val _cursorMode = MutableStateFlow(
        CursorInputMode.entries.firstOrNull {
            it.name == prefs.getString("default_cursor_mode", null)
        } ?: CursorInputMode.DIRECT_TOUCH
    )
    val cursorMode: StateFlow<CursorInputMode> = _cursorMode.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    // Welcome Screen & Persisted App Settings
    private val _showWelcomeOnLaunch = MutableStateFlow(prefs.getBoolean("show_welcome_on_launch", true))
    val showWelcomeOnLaunch: StateFlow<Boolean> = _showWelcomeOnLaunch.asStateFlow()

    private val _welcomeCompleted = MutableStateFlow(!prefs.getBoolean("show_welcome_on_launch", true))
    val welcomeCompleted: StateFlow<Boolean> = _welcomeCompleted.asStateFlow()

    private val _keepScreenOnWhenVmActive = MutableStateFlow(prefs.getBoolean("keep_screen_on_vm", true))
    val keepScreenOnWhenVmActive: StateFlow<Boolean> = _keepScreenOnWhenVmActive.asStateFlow()

    private val _sustainedPerformanceMode = MutableStateFlow(prefs.getBoolean("sustained_perf_mode", true))
    val sustainedPerformanceMode: StateFlow<Boolean> = _sustainedPerformanceMode.asStateFlow()

    private val _autoFullscreenOnLaunch = MutableStateFlow(prefs.getBoolean("auto_fullscreen_launch", true))
    val autoFullscreenOnLaunch: StateFlow<Boolean> = _autoFullscreenOnLaunch.asStateFlow()

    // Tools, QEMU Files Inventory & Setup Sub-Section Routing
    private val _toolsHubSection = MutableStateFlow(0) // 0=Tools, 1=Settings, 2=QEMU Files, 3=Assets, 4=Engines & About
    val toolsHubSection: StateFlow<Int> = _toolsHubSection.asStateFlow()

    private val _qemuFileInventory = MutableStateFlow<List<QemuBundledFileEntry>>(emptyList())
    val qemuFileInventory: StateFlow<List<QemuBundledFileEntry>> = _qemuFileInventory.asStateFlow()

    private val _storageBreakdown = MutableStateFlow(
        AppStorageBreakdown(0L, 0L, 0, 0L, 0, 0L, 0L)
    )
    val storageBreakdown: StateFlow<AppStorageBreakdown> = _storageBreakdown.asStateFlow()

    private val _binaryProbeResults = MutableStateFlow<List<QemuBinaryProbeResult>>(emptyList())
    val binaryProbeResults: StateFlow<List<QemuBinaryProbeResult>> = _binaryProbeResults.asStateFlow()

    private val _binaryProbeRunning = MutableStateFlow(false)
    val binaryProbeRunning: StateFlow<Boolean> = _binaryProbeRunning.asStateFlow()

    private val _localPortProbes = MutableStateFlow<List<LocalPortProbeResult>>(emptyList())
    val localPortProbes: StateFlow<List<LocalPortProbeResult>> = _localPortProbes.asStateFlow()

    private val _qemuImgInfoOutput = MutableStateFlow<String?>(null)
    val qemuImgInfoOutput: StateFlow<String?> = _qemuImgInfoOutput.asStateFlow()

    private val _cvbiImportProgress = MutableStateFlow(CvbiImportProgress())
    val cvbiImportProgress: StateFlow<CvbiImportProgress> = _cvbiImportProgress.asStateFlow()

    // Global VM Performance & Engine Override Settings
    private val _globalSpeedOverrideEnabled = MutableStateFlow(prefs.getBoolean("global_speed_override_enabled", false))
    val globalSpeedOverrideEnabled: StateFlow<Boolean> = _globalSpeedOverrideEnabled.asStateFlow()

    private val _globalSpeedProfile = MutableStateFlow(prefs.getString("global_speed_profile", "TURBO_MAX") ?: "TURBO_MAX")
    val globalSpeedProfile: StateFlow<String> = _globalSpeedProfile.asStateFlow()

    private val _globalTcgTbSizeMb = MutableStateFlow(prefs.getInt("global_tcg_tb_size_mb", 512).coerceIn(128, 2048))
    val globalTcgTbSizeMb: StateFlow<Int> = _globalTcgTbSizeMb.asStateFlow()

    private val _globalDiskCacheMode = MutableStateFlow(prefs.getString("global_disk_cache_mode", "writeback") ?: "writeback")
    val globalDiskCacheMode: StateFlow<String> = _globalDiskCacheMode.asStateFlow()

    private val _globalDiskAioMode = MutableStateFlow(prefs.getString("global_disk_aio_mode", "threads") ?: "threads")
    val globalDiskAioMode: StateFlow<String> = _globalDiskAioMode.asStateFlow()

    private val _globalIoThreadEnabled = MutableStateFlow(prefs.getBoolean("global_iothread_enabled", true))
    val globalIoThreadEnabled: StateFlow<Boolean> = _globalIoThreadEnabled.asStateFlow()

    private val _globalPinPerformanceCores = MutableStateFlow(prefs.getBoolean("global_pin_perf_cores", true))
    val globalPinPerformanceCores: StateFlow<Boolean> = _globalPinPerformanceCores.asStateFlow()

    private val _globalFastTrimDiscard = MutableStateFlow(prefs.getBoolean("global_fast_trim_discard", true))
    val globalFastTrimDiscard: StateFlow<Boolean> = _globalFastTrimDiscard.asStateFlow()

    private val _globalRamPreallocEnabled = MutableStateFlow(prefs.getBoolean("global_ram_prealloc_enabled", false))
    val globalRamPreallocEnabled: StateFlow<Boolean> = _globalRamPreallocEnabled.asStateFlow()

    private val _startVmsMuted = MutableStateFlow(prefs.getBoolean("start_vms_muted", false))
    val startVmsMuted: StateFlow<Boolean> = _startVmsMuted.asStateFlow()

    private val _hostBenchmarkResult = MutableStateFlow<HostBenchmarkResult?>(null)
    val hostBenchmarkResult: StateFlow<HostBenchmarkResult?> = _hostBenchmarkResult.asStateFlow()

    private val _hostBenchmarkRunning = MutableStateFlow(false)
    val hostBenchmarkRunning: StateFlow<Boolean> = _hostBenchmarkRunning.asStateFlow()

    // Automated Thermal Throttling Preferences & Live Governor State
    private val _thermalThrottleEnabled = MutableStateFlow(
        prefs.getBoolean("thermal_throttle_enabled", true)
    )
    val thermalThrottleEnabled: StateFlow<Boolean> = _thermalThrottleEnabled.asStateFlow()

    private val _thermalThresholdC = MutableStateFlow(
        run {
            val minSoc = ThermalThrottleGovernor.MIN_USER_SOC_THRESHOLD_C
            val maxSoc = ThermalThrottleGovernor.MAX_USER_SOC_THRESHOLD_C
            val saved = prefs.getFloat("thermal_threshold_c", ThermalThrottleGovernor.DEFAULT_THRESHOLD_C)
            val migrated = if (!prefs.getBoolean("thermal_default_v4_82c_soc", false)) {
                val isLegacyDefault = !prefs.contains("thermal_threshold_c") ||
                    saved <= 55f ||
                    kotlin.math.abs(saved - 75f) < 0.1f
                val next = if (isLegacyDefault) ThermalThrottleGovernor.DEFAULT_THRESHOLD_C else saved
                prefs.edit()
                    .putFloat("thermal_threshold_c", next.coerceIn(minSoc, maxSoc))
                    .putBoolean("thermal_default_v3_75c_soc", true)
                    .putBoolean("thermal_default_v4_82c_soc", true)
                    .apply()
                next
            } else {
                saved
            }
            migrated.coerceIn(minSoc, maxSoc)
        }
    )
    val thermalThresholdC: StateFlow<Float> = _thermalThresholdC.asStateFlow()

    private val _thermalThrottleAction = MutableStateFlow(
        ThermalThrottleAction.fromId(prefs.getString("thermal_throttle_action", ThermalThrottleAction.REDUCE_BOTH.id))
    )
    val thermalThrottleAction: StateFlow<ThermalThrottleAction> = _thermalThrottleAction.asStateFlow()

    private val _thermalThrottledFps = MutableStateFlow(
        prefs.getInt("thermal_throttled_fps", ThermalThrottleGovernor.DEFAULT_THROTTLED_FPS).coerceIn(15, 60)
    )
    val thermalThrottledFps: StateFlow<Int> = _thermalThrottledFps.asStateFlow()

    private val _thermalThrottledVcpuCap = MutableStateFlow(
        prefs.getInt("thermal_throttled_vcpu_cap", ThermalThrottleGovernor.DEFAULT_THROTTLED_VCPU_CAP).coerceIn(1, 4)
    )
    val thermalThrottledVcpuCap: StateFlow<Int> = _thermalThrottledVcpuCap.asStateFlow()

    private var _preThrottleTargetFps: Int? = null
    private var _lastThermalTransitionMs: Long = 0L
    private val viewModelCreatedAtMs: Long = System.currentTimeMillis()
    private var _smoothedSocTempC: Float = 0f
    private var _consecutiveSocHotTicks: Int = 0
    private var _consecutiveSocCoolTicks: Int = 0
    private var _lastHotSpikeMs: Long = 0L

    private val _thermalThrottleStatus = MutableStateFlow(
        ThermalThrottleStatus(
            enabled = _thermalThrottleEnabled.value,
            isThrottled = false,
            thresholdC = _thermalThresholdC.value,
            actionMode = _thermalThrottleAction.value,
            effectiveFps = prefs.getInt("default_target_fps", 60).coerceIn(15, 144),
            throttledVcpuCap = _thermalThrottledVcpuCap.value
        )
    )
    val thermalThrottleStatus: StateFlow<ThermalThrottleStatus> = _thermalThrottleStatus.asStateFlow()

    companion object {
        fun applyGlobalSpeedOverrides(
            vm: VirtualMachineEntity,
            profileId: String,
            tbSizeMb: Int,
            diskCacheMode: String,
            diskAioMode: String,
            ioThreadEnabled: Boolean,
            pinPerformanceCores: Boolean,
            fastTrimDiscard: Boolean,
            ramPreallocEnabled: Boolean,
            hostSpecs: HostSystemSpecs,
            kvmAccessible: Boolean
        ): VirtualMachineEntity {
            val normalizedProfile = when (profileId.uppercase()) {
                "ECO" -> "ECO"
                "BALANCED" -> "BALANCED"
                else -> "TURBO_MAX"
            }
            val isArm64 = vm.architecture.equals(QemuCommandBuilder.ARCH_AARCH64, ignoreCase = true)
            val isX86 = vm.architecture.equals(QemuCommandBuilder.ARCH_X86_64, ignoreCase = true) ||
                vm.architecture.equals(QemuCommandBuilder.ARCH_I386, ignoreCase = true)
            val isWindows = vm.osFamily.equals("Windows", ignoreCase = true)
            val hintLower = "${vm.name} ${vm.primaryImageName} ${vm.driverIsoName.orEmpty()}".lowercase()
            val isPreVistaWindows = isWindows && isX86 && listOf(
                "winxp", "win xp", "windows xp", "windows_xp", "xp x64", "xpx64", "xp64",
                "server 2003", "server2003", "win2003", "win 2003", "windows 2003",
                "armpx", "crmpx", "win2000", "win 2000", "windows 2000", "win98", "win 98", "windows 98"
            ).any { hintLower.contains(it) }

            val targetCores = when (normalizedProfile) {
                "ECO" -> 2.coerceAtMost(hostSpecs.cpuCoreCount.coerceAtLeast(1))
                "BALANCED" -> 4.coerceAtMost(hostSpecs.cpuCoreCount.coerceAtLeast(2))
                else -> if (kvmAccessible) {
                    hostSpecs.cpuCoreCount.coerceIn(2, 8)
                } else {
                    ProcTelemetryReader.recommendedTcgCores()
                        .coerceAtMost(QemuCommandBuilder.MAX_AUTO_TCG_VCPUS)
                }
            }
            val effectiveTbMb = when (normalizedProfile) {
                "ECO" -> tbSizeMb.coerceAtMost(256)
                "BALANCED" -> tbSizeMb.coerceIn(256, 512)
                else -> tbSizeMb.coerceIn(256, 2048)
            }
            val safeCache = if (diskCacheMode in setOf("unsafe", "writeback", "none", "writethrough")) diskCacheMode else "writeback"
            val safeAio = if (diskAioMode in setOf("threads", "io_uring", "native")) diskAioMode else "threads"
            val effectiveIoThread = if (isPreVistaWindows) false else ioThreadEnabled
            val effectiveHyperV = if (isPreVistaWindows) false else if (isX86 && isWindows) true else vm.hyperVEnlightenments
            val cleanedTokens = vm.cpuExtraFlags
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("pauth", ignoreCase = true) }
                .toMutableList()
            if (isArm64 && normalizedProfile == "TURBO_MAX" && cleanedTokens.none { it.startsWith("pmu", ignoreCase = true) }) {
                cleanedTokens.add("pmu=off")
            }

            return vm.copy(
                cpuCores = targetCores,
                performancePreset = normalizedProfile,
                tcgTbSizeMb = effectiveTbMb,
                diskCacheMode = safeCache,
                diskAioMode = safeAio,
                ioThreadEnabled = effectiveIoThread,
                pinPerformanceCores = pinPerformanceCores,
                fastTrimDiscard = fastTrimDiscard,
                ramPreallocEnabled = ramPreallocEnabled,
                nativeSpeedMode = (normalizedProfile != "ECO"),
                noHpetOnX86 = if (isX86) true else vm.noHpetOnX86,
                hyperVEnlightenments = effectiveHyperV,
                cpuExtraFlags = cleanedTokens.joinToString(",")
            )
        }
    }

    init {
        val dao = AppDatabase.getDatabase(application).virtualMachineDao()
        repository = VirtualMachineRepository(dao)
        virtualMachines = repository.allVirtualMachines.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )
        snapshots = repository.allSnapshots.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        // Restore saved VNC FPS, render scale, audio, and boot preferences
        vncClient.setTargetFps(prefs.getInt("default_target_fps", 60).coerceIn(30, 144))
        vncClient.setTurboVideoMode(prefs.getBoolean("default_turbo_video", true))
        vncClient.setRenderScale(prefs.getFloat("default_render_scale", 1.0f))
        processManager.autoBootAnyKeyEnabled = _autoBootAnyKeyEnabled.value
        processManager.setAudioVolume(prefs.getFloat("default_audio_volume", 1.0f).coerceIn(0f, 1f))
        prefs.getString("default_audio_latency_mode", null)?.let { modeId ->
            processManager.setAudioLatencyMode(AudioLatencyMode.fromId(modeId))
        }
        _customMacros.value = loadCustomMacrosFromPrefs()
        assetDownloadManager.runtimeLogCallback = { stream, line ->
            wineProcessManager.appendLog(stream, line)
        }
        // Restore persisted SnapTPM 2.0 / Secure Boot NVRAM state & wire SnapAccel into SnapCore runtime
        prefs.getString("snap_security_nvram_v1", null)?.let { savedSec ->
            snapSecurity.restoreState(savedSec)
        }
        snapCoreX86Runtime.attachSnapAccel(snapJitCache, snapSmpScheduler)
        snapPciBus.setGpuDriverProfile(_snapGpuDriverProfile.value)
        runCatching { refreshWin11Readiness() }
        runCatching { registerDisplayListener() }
        val vmInitExceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, throwable ->
            android.util.Log.e("VmManagerViewModel", "Recovered from background coroutine error", throwable)
            _statusBanner.value = "Recovered from background error: ${throwable.message ?: throwable.javaClass.simpleName}"
        }

        viewModelScope.launch(Dispatchers.IO + vmInitExceptionHandler) {
            runCatching { refreshExternalDisplays() }
            runCatching { refreshUsbDevices() }
        }
        viewModelScope.launch(Dispatchers.Default + vmInitExceptionHandler) {
            runCatching {
                if (_snapDriverSourceFiles.value.isEmpty()) {
                    _snapDriverSourceFiles.value = SnapDriversSourceSuite.generateAllSourceFiles()
                }
            }
        }

        // SnapQGE Auto-Fallback Watchdog: if zero-copy QGE cannot connect (e.g. stock binary),
        // seamlessly bring up VNC without leaving a blank screen.
        viewModelScope.launch(vmInitExceptionHandler) {
            processManager.qgeFallbackEvent.collect { reason ->
                if (!reason.isNullOrBlank()) {
                    val procState = processManager.processState.value
                    if (procState == QemuProcessState.RUNNING || procState == QemuProcessState.STARTING) {
                        ensureVncConnectedIfVmRunning()
                        _statusBanner.value = "SnapQGE fallback -> VNC active"
                    }
                }
            }
        }

        // Zero-Drop Auto-Reconnecting VNC Watchdog: recovers cleanly from transient Android socket glitches while QEMU is booting or running.
        viewModelScope.launch(vmInitExceptionHandler) {
            val retryDelaysMs = listOf(450L, 900L, 1500L, 2500L, 3500L)
            var consecutiveAutoReconnects = 0
            vncClient.connectionState.collect { state ->
                when (state) {
                    is VncConnectionState.Connected -> {
                        consecutiveAutoReconnects = 0
                    }
                    is VncConnectionState.Error -> {
                        val procState = processManager.processState.value
                        val activeVm = virtualMachines.value.firstOrNull { it.id == processManager.activeVmId.value }
                        val isHeadlessNoVnc = activeVm != null &&
                            activeVm.headlessNoVnc &&
                            !activeVm.displayBackend.equals(QemuCommandBuilder.DISPLAY_SDL_NATIVE, ignoreCase = true)
                        if (!isHeadlessNoVnc &&
                            (procState == QemuProcessState.RUNNING || procState == QemuProcessState.STARTING) &&
                            consecutiveAutoReconnects < retryDelaysMs.size
                        ) {
                            val waitMs = retryDelaysMs[consecutiveAutoReconnects]
                            consecutiveAutoReconnects++
                            delay(waitMs)
                            val refreshedState = processManager.processState.value
                            if ((refreshedState == QemuProcessState.RUNNING || refreshedState == QemuProcessState.STARTING) &&
                                vncClient.connectionState.value is VncConnectionState.Error
                            ) {
                                ensureVncConnectedIfVmRunning()
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }

        viewModelScope.launch(Dispatchers.IO + vmInitExceptionHandler) {
            if (_appUpdateAutoCheckEnabled.value) {
                runCatching { checkForAppUpdates(userInitiated = false) }
            }
            runCatching {
                val snappySettings = com.ruralerides.snapvm.engine.SnappyContextPacker.loadSettings(application)
                if (snappySettings.startupAutoCheckupEnabled && snappySettings.onlineModeEnabled) {
                    com.ruralerides.snapvm.engine.SnappyCloudClient.checkApiOnlineStatus(
                        userOverrideKey = snappySettings.userApiKeyOverride,
                        preferredModel = snappySettings.preferredModel
                    )
                }
            }
            runCatching { QemuFirmwareManager.ensureFirmwareExtracted(application) }
            runCatching { EngineBuildKitManager.ensureAllBuildKits(application) }
            runCatching { assetDownloadManager.refreshLocalAssetInventory() }
            runCatching { processManager.runPreFlightCheck() }
            runCatching { refreshCreatedLocalDisks() }
            runCatching { _qemuFileInventory.value = QemuFirmwareManager.listAllExtractedQemuFiles(application) }
            runCatching { SystemToolsRunner.clearTempAudioAndScreenshots(application) }
            runCatching { _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(application) }
            // Automatic GPU detection & zero-setup Adreno Turnip auto-installer (non-EGL during cold start to avoid HWUI contention)
            runCatching {
                val probe = VulkanDriverManager.probeHostGpu(allowEglProbe = false)
                _hostGpuProbe.value = probe
                _turnipTuDebugSysmem.value = VulkanDriverManager.isTuDebugSysmemEnabled(application, allowEglProbe = false)
                val installedDrivers = VulkanDriverManager.listInstalledDrivers(application)
                _installedTurnipDrivers.value = installedDrivers
                _activeTurnipDriverId.value = VulkanDriverManager.getActiveDriverId(application)
                if (probe.family.supportsTurnip && installedDrivers.isEmpty() && !VulkanDriverManager.hasAttemptedAutoInstall(application)) {
                    _turnipAutoInstallBusy.value = true
                    _turnipStatusMessage.value = "Detected ${probe.rendererString} — fetching optimal Mesa Turnip..."
                    val res = VulkanDriverManager.autoInstallBestTurnipDriver(application, probe.family)
                    _turnipAutoInstallBusy.value = false
                    _turnipStatusMessage.value = res.message
                    _installedTurnipDrivers.value = VulkanDriverManager.listInstalledDrivers(application)
                    _activeTurnipDriverId.value = VulkanDriverManager.getActiveDriverId(application)
                }
            }
            // Preserve user-selected live audio backends, repair legacy misclassified QEMU VMs first,
            // normalize genuine Wine rows away from UEFI/VIRTIO_2D, and keep local disk list in sync
            repository.allVirtualMachines.collect { list ->
                runCatching { refreshCreatedLocalDisks(list) }
                for (existing in list) {
                    var patched = com.ruralerides.snapvm.engine.EngineModeRouter.repairLegacyVmEntity(existing)
                    if (patched.audioDevice != "none" &&
                        patched.audioBackend.lowercase() !in setOf("android_live", "wav", "spice", "pa", "none")
                    ) {
                        patched = patched.copy(audioBackend = "android_live")
                    }
                    if (!com.ruralerides.snapvm.engine.EngineModeRouter.isQemuDiskOrFirmwareTarget(patched) &&
                        com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(patched) &&
                        (patched.bootloaderMode == "UEFI_EDK2" ||
                            patched.gpuAccelMode == "VIRTIO_2D" ||
                            patched.engineType != VirtualizationEngineType.FEX_WINE_DXVK)
                    ) {
                        patched = patched.copy(
                            engineType = VirtualizationEngineType.FEX_WINE_DXVK,
                            bootloaderMode = "WINE_USER_SPACE",
                            gpuAccelMode = "TURNIP_ZINK_DXVK",
                            primaryImageFormat = "ROOTFS"
                        )
                    }
                    if (patched != existing) {
                        runCatching { repository.updateVm(patched) }
                    }
                }
            }
        }

        runCatching { startRealProcTelemetryPolling() }

        // Bidirectional Clipboard: auto-sync text copied inside the guest VM -> Android host clipboard
        viewModelScope.launch(Dispatchers.Main + vmInitExceptionHandler) {
            vncClient.guestClipboardText.collect { guestText ->
                if (!guestText.isNullOrEmpty()) {
                    runCatching {
                        val cm = application.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("SnapVM Guest Clipboard", guestText))
                    }
                }
            }
        }

        // Persist Wine crash triage history whenever a Wine process fails
        viewModelScope.launch(Dispatchers.IO + vmInitExceptionHandler) {
            safeModeCrashPrompt.collect { prompt ->
                if (prompt != null) {
                    com.ruralerides.snapvm.engine.SnappyVmFeaturePack.recordWineCrashEvent(
                        filesDir = application.filesDir,
                        containerId = prompt.containerId,
                        exeName = prompt.exeName,
                        exitCode = prompt.exitCode,
                        summary = prompt.diagnosis?.message
                            ?: prompt.customMessage?.takeIf { it.isNotBlank() }
                            ?: "Exit code ${prompt.exitCode}"
                    )
                }
            }
        }

        // Auto-exit Display Console container back to Machines tab when the guest OS shuts down
        viewModelScope.launch(Dispatchers.Main + vmInitExceptionHandler) {
            var previousState = processManager.processState.value
            processManager.processState.collect { currentState ->
                val wasActive = previousState == QemuProcessState.RUNNING ||
                    previousState == QemuProcessState.PAUSED ||
                    previousState == QemuProcessState.STARTING
                if (wasActive && currentState == QemuProcessState.STOPPED) {
                    delay(150L)
                    if (processManager.processState.value != QemuProcessState.STOPPED) {
                        previousState = processManager.processState.value
                        return@collect
                    }
                    vncClient.disconnect()
                    _isImmersiveFullscreen.value = false
                    if (_workspaceMode.value == SnapVmWorkspaceMode.WINE_CONTAINERS) {
                        // Keep user in the Wine Viewer screen so they can view diagnostics or tap Launch Wine without being kicked out
                        if (_statusBanner.value == null) {
                            _statusBanner.value = "Wine container stopped"
                        }
                    } else {
                        if (_selectedTab.value == AppTab.DISPLAY_CONSOLE) {
                            _selectedTab.value = AppTab.MACHINES
                        }
                        if (_statusBanner.value == null) {
                            _statusBanner.value = "Guest VM shut down — exited display container to Machines tab"
                        }
                    }
                }
                previousState = currentState
            }
        }

        // Auto-dismiss status toast banner after 3 seconds
        viewModelScope.launch(Dispatchers.Main + vmInitExceptionHandler) {
            _statusBanner.collectLatest { banner ->
                if (banner != null) {
                    delay(3000L)
                    if (_statusBanner.value == banner) {
                        _statusBanner.value = null
                    }
                }
            }
        }
    }

    private fun startRealProcTelemetryPolling() {
        val telemetryExceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, throwable ->
            android.util.Log.w("VmManagerViewModel", "Recovered from telemetry polling error", throwable)
        }
        viewModelScope.launch(Dispatchers.IO + telemetryExceptionHandler) {
            while (isActive) {
                runCatching {
                    val specs = procReader.readHostSpecs()
                    _hostSpecs.value = specs

                    val pid = processManager.activePid.value
                    val vm = virtualMachines.value.firstOrNull { it.id == processManager.activeVmId.value }
                    val cores = vm?.cpuCores ?: specs.cpuCoreCount

                    _processTelemetry.value = procReader.sampleProcessTelemetry(
                        pid = pid,
                        allocatedCores = cores,
                        previousHistory = _processTelemetry.value
                    )
                    evaluateThermalThrottling(specs, vm)
                }
                delay(1000L)
            }
        }
    }

    @Synchronized
    private fun evaluateThermalThrottling(
        specs: HostSystemSpecs = _hostSpecs.value,
        activeVm: VirtualMachineEntity? = virtualMachines.value.firstOrNull { it.id == processManager.activeVmId.value }
    ) {
        val enabled = _thermalThrottleEnabled.value
        val thresholdC = _thermalThresholdC.value
        val actionMode = _thermalThrottleAction.value
        val throttledFpsCap = _thermalThrottledFps.value
        val vcpuCap = _thermalThrottledVcpuCap.value
        val wasThrottled = _thermalThrottleStatus.value.isThrottled
        val wasBatteryWarning = _thermalThrottleStatus.value.batteryWarning

        val nowMs = System.currentTimeMillis()
        val qemuState = processManager.processState.value
        val wineState = wineProcessManager.wineRuntimeState.value
        val hasActiveVm = (qemuState == QemuProcessState.STARTING ||
            qemuState == QemuProcessState.RUNNING ||
            qemuState == QemuProcessState.PAUSED) ||
            (wineState == QemuProcessState.STARTING ||
                wineState == QemuProcessState.RUNNING ||
                wineState == QemuProcessState.PAUSED)
        val coldStartGraceElapsed = (nowMs - viewModelCreatedAtMs) >= ThermalThrottleGovernor.COLD_START_WARMUP_GRACE_MS
        val smoothedSocTempC = ThermalThrottleGovernor.smoothSocTempC(_smoothedSocTempC, specs.socTempC)
        _smoothedSocTempC = smoothedSocTempC
        _consecutiveSocHotTicks = if (hasActiveVm && coldStartGraceElapsed) {
            ThermalThrottleGovernor.updateConsecutiveHotTicks(
                previousTicks = _consecutiveSocHotTicks,
                socTempC = smoothedSocTempC,
                thresholdC = thresholdC
            )
        } else {
            0
        }
        if (hasActiveVm && coldStartGraceElapsed && smoothedSocTempC >= thresholdC) {
            _lastHotSpikeMs = nowMs
        }
        _consecutiveSocCoolTicks = if (hasActiveVm && wasThrottled) {
            ThermalThrottleGovernor.updateConsecutiveCoolTicks(
                previousTicks = _consecutiveSocCoolTicks,
                socTempC = smoothedSocTempC,
                thresholdC = thresholdC,
                hysteresisC = ThermalThrottleGovernor.SOC_HYSTERESIS_C
            )
        } else {
            0
        }

        val shouldThrottle = ThermalThrottleGovernor.evaluateShouldThrottle(
            enabled = enabled,
            currentlyThrottled = wasThrottled,
            currentTempC = smoothedSocTempC,
            thresholdC = thresholdC,
            thermalStatusCode = specs.thermalStatusCode,
            hysteresisC = ThermalThrottleGovernor.SOC_HYSTERESIS_C,
            batteryLevelPercent = specs.batteryPercent,
            isCharging = specs.batteryCharging,
            batteryTempC = specs.batteryTempC,
            consecutiveSocHotTicks = _consecutiveSocHotTicks,
            requiredSocHotTicks = ThermalThrottleGovernor.SOC_CONSECUTIVE_HOT_TICKS,
            nowMs = nowMs,
            lastTransitionMs = _lastThermalTransitionMs,
            minDwellMs = ThermalThrottleGovernor.MIN_THROTTLE_DWELL_MS,
            osThermalReleaseMaxCode = android.os.PowerManager.THERMAL_STATUS_LIGHT,
            hasActiveVm = hasActiveVm,
            coldStartGraceElapsed = coldStartGraceElapsed,
            consecutiveSocCoolTicks = _consecutiveSocCoolTicks,
            requiredSocCoolTicks = ThermalThrottleGovernor.SOC_CONSECUTIVE_COOL_TICKS,
            postSpikeCooldownMs = ThermalThrottleGovernor.MIN_RESTORE_COOLDOWN_MS,
            lastHotSpikeMs = _lastHotSpikeMs
        )
        if (!hasActiveVm && !shouldThrottle) {
            _lastThermalTransitionMs = 0L
            _lastHotSpikeMs = 0L
            _consecutiveSocCoolTicks = 0
        }
        val batteryWarning = ThermalThrottleGovernor.isBatteryTempWarning(specs.batteryTempC)
        val batteryTempTriggered = ThermalThrottleGovernor.isBatteryTempProtected(specs.batteryTempC)

        val sensorTriggerSummary = String.format(
            java.util.Locale.US,
            "soc=%.1f°C(raw %.1f°C)/thr=%d°C batt=%.1f°C os=%s(%d) hotTicks=%d coolTicks=%d",
            smoothedSocTempC,
            specs.socTempC,
            thresholdC.toInt(),
            specs.batteryTempC,
            specs.thermalStatusLabel,
            specs.thermalStatusCode,
            _consecutiveSocHotTicks,
            _consecutiveSocCoolTicks
        )

        val baseVcpus = activeVm?.cpuCores ?: 0
        val effectiveVcpus = if (shouldThrottle && actionMode != ThermalThrottleAction.REDUCE_FPS_ONLY && baseVcpus > 0) {
            ThermalThrottleGovernor.computeThrottledVcpuCount(baseVcpus, vcpuCap)
        } else {
            baseVcpus
        }

        if (!wasThrottled && shouldThrottle) {
            _lastThermalTransitionMs = nowMs
            val savedNormalFps = prefs.getInt("default_target_fps", vncClient.targetFps.value).coerceIn(15, 144)
            _preThrottleTargetFps = savedNormalFps

            if (actionMode != ThermalThrottleAction.REDUCE_VCPU_ONLY) {
                val cappedFps = ThermalThrottleGovernor.computeThrottledTargetFps(savedNormalFps, throttledFpsCap)
                vncClient.setTargetFps(cappedFps)
            }
            if (actionMode != ThermalThrottleAction.REDUCE_FPS_ONLY) {
                val pinRestore = activeVm?.pinPerformanceCores ?: _globalPinPerformanceCores.value
                processManager.applyThermalScheduling(
                    throttled = true,
                    pinBigCoresOnRestore = pinRestore,
                    triggerDetail = sensorTriggerSummary
                )
            }

            val reason = ThermalThrottleGovernor.buildTriggerReason(
                currentTempC = smoothedSocTempC,
                thresholdC = thresholdC,
                thermalStatusCode = specs.thermalStatusCode,
                thermalStatusLabel = specs.thermalStatusLabel,
                batteryLevelPercent = specs.batteryPercent,
                isCharging = specs.batteryCharging,
                batteryTempC = specs.batteryTempC
            )
            _statusBanner.value = "Thermal Guard Active: $reason -> ${actionMode.label}"
        } else if (wasThrottled && !shouldThrottle) {
            _lastThermalTransitionMs = nowMs
            val restoreFps = _preThrottleTargetFps
                ?: prefs.getInt("default_target_fps", 60).coerceIn(15, 144)
            _preThrottleTargetFps = null
            vncClient.setTargetFps(restoreFps)

            val pinRestore = activeVm?.pinPerformanceCores ?: _globalPinPerformanceCores.value
            processManager.applyThermalScheduling(
                throttled = false,
                pinBigCoresOnRestore = pinRestore,
                triggerDetail = sensorTriggerSummary
            )

            val socText = if (smoothedSocTempC > 0f) "SoC ${String.format(java.util.Locale.US, "%.1f", smoothedSocTempC)}°C, " else ""
            _statusBanner.value = "Thermal Guard Cleared (${socText}Batt ${String.format(java.util.Locale.US, "%.1f", specs.batteryTempC)}°C, ${specs.batteryPercent}%): restored ${restoreFps} FPS & normal vCPU clocks"
        } else if (shouldThrottle) {
            // Ensure active caps reflect setting edits immediately even while already throttled
            if (actionMode != ThermalThrottleAction.REDUCE_VCPU_ONLY) {
                val baseFps = _preThrottleTargetFps ?: prefs.getInt("default_target_fps", vncClient.targetFps.value)
                val targetCap = ThermalThrottleGovernor.computeThrottledTargetFps(baseFps, throttledFpsCap)
                if (vncClient.targetFps.value > targetCap) {
                    vncClient.setTargetFps(targetCap)
                }
            }
        } else if (!wasBatteryWarning && batteryWarning && enabled) {
            _statusBanner.value = "Battery Warm Warning (${String.format(java.util.Locale.US, "%.1f", specs.batteryTempC)}°C >= ${ThermalThrottleGovernor.BATTERY_WARNING_C.toInt()}°C; hard guard engages at ${ThermalThrottleGovernor.BATTERY_PROTECT_C.toInt()}°C)"
        }

        val triggerReason = if (shouldThrottle) {
            ThermalThrottleGovernor.buildTriggerReason(
                currentTempC = smoothedSocTempC,
                thresholdC = thresholdC,
                thermalStatusCode = specs.thermalStatusCode,
                thermalStatusLabel = specs.thermalStatusLabel,
                batteryLevelPercent = specs.batteryPercent,
                isCharging = specs.batteryCharging,
                batteryTempC = specs.batteryTempC
            )
        } else {
            null
        }
        val batteryLow = !specs.batteryCharging &&
            specs.batteryPercent in 1..ThermalThrottleGovernor.DEFAULT_LOW_BATTERY_PERCENT

        _thermalThrottleStatus.value = ThermalThrottleStatus(
            enabled = enabled,
            isThrottled = shouldThrottle,
            triggerReason = triggerReason,
            currentTempC = if (smoothedSocTempC > 0f) smoothedSocTempC else specs.batteryTempC,
            socTempC = smoothedSocTempC,
            batteryTempC = specs.batteryTempC,
            batteryWarning = batteryWarning,
            batteryTempTriggered = batteryTempTriggered,
            thresholdC = thresholdC,
            thermalStatusLabel = specs.thermalStatusLabel,
            thermalStatusCode = specs.thermalStatusCode,
            batteryLevelPercent = specs.batteryPercent,
            batteryTriggered = batteryLow || batteryTempTriggered,
            isCharging = specs.batteryCharging,
            actionMode = actionMode,
            originalFps = _preThrottleTargetFps,
            effectiveFps = vncClient.targetFps.value,
            throttledVcpuCap = vcpuCap,
            activeVmBaseVcpus = baseVcpus,
            activeVmEffectiveVcpus = effectiveVcpus,
            lastTransitionMs = _lastThermalTransitionMs
        )
    }

    fun setThermalThrottleEnabled(enabled: Boolean) {
        _thermalThrottleEnabled.value = enabled
        prefs.edit().putBoolean("thermal_throttle_enabled", enabled).apply()
        evaluateThermalThrottling()
        _statusBanner.value = if (enabled) {
            "Automated Thermal Throttling enabled (${_thermalThresholdC.value.toInt()}°C threshold)"
        } else {
            "Automated Thermal Throttling disabled"
        }
    }

    fun setThermalThresholdC(thresholdC: Float) {
        val clamped = thresholdC.coerceIn(
            ThermalThrottleGovernor.MIN_USER_SOC_THRESHOLD_C,
            ThermalThrottleGovernor.MAX_USER_SOC_THRESHOLD_C
        )
        _thermalThresholdC.value = clamped
        prefs.edit().putFloat("thermal_threshold_c", clamped).apply()
        evaluateThermalThrottling()
        _statusBanner.value = "Thermal throttle threshold set to ${clamped.toInt()}°C"
    }

    fun setThermalThrottleAction(action: ThermalThrottleAction) {
        val prevAction = _thermalThrottleAction.value
        _thermalThrottleAction.value = action
        prefs.edit().putString("thermal_throttle_action", action.id).apply()
        if (_thermalThrottleStatus.value.isThrottled) {
            if (action == ThermalThrottleAction.REDUCE_VCPU_ONLY && prevAction != ThermalThrottleAction.REDUCE_VCPU_ONLY) {
                val restoreFps = _preThrottleTargetFps ?: prefs.getInt("default_target_fps", 60)
                vncClient.setTargetFps(restoreFps)
            }
            val vm = virtualMachines.value.firstOrNull { it.id == processManager.activeVmId.value }
            val pinRestore = vm?.pinPerformanceCores ?: _globalPinPerformanceCores.value
            if (action == ThermalThrottleAction.REDUCE_FPS_ONLY && prevAction != ThermalThrottleAction.REDUCE_FPS_ONLY) {
                processManager.applyThermalScheduling(throttled = false, pinBigCoresOnRestore = pinRestore)
            } else if (action != ThermalThrottleAction.REDUCE_FPS_ONLY) {
                processManager.applyThermalScheduling(throttled = true, pinBigCoresOnRestore = pinRestore)
            }
        }
        evaluateThermalThrottling()
        _statusBanner.value = "Thermal throttle action: ${action.label}"
    }

    fun setThermalThrottledFps(fps: Int) {
        val clamped = fps.coerceIn(15, 60)
        _thermalThrottledFps.value = clamped
        prefs.edit().putInt("thermal_throttled_fps", clamped).apply()
        if (_thermalThrottleStatus.value.isThrottled && _thermalThrottleAction.value != ThermalThrottleAction.REDUCE_VCPU_ONLY) {
            val baseFps = _preThrottleTargetFps ?: prefs.getInt("default_target_fps", 60)
            vncClient.setTargetFps(ThermalThrottleGovernor.computeThrottledTargetFps(baseFps, clamped))
        }
        evaluateThermalThrottling()
        _statusBanner.value = "Throttled refresh target set to $clamped FPS"
    }

    fun setThermalThrottledVcpuCap(vcpuCap: Int) {
        val clamped = vcpuCap.coerceIn(1, 4)
        _thermalThrottledVcpuCap.value = clamped
        prefs.edit().putInt("thermal_throttled_vcpu_cap", clamped).apply()
        evaluateThermalThrottling()
        _statusBanner.value = "Throttled VM vCPU cap set to $clamped vCPU(s)"
    }

    fun setOsTheme(theme: OsVisualTheme) {
        _osTheme.value = theme
        prefs.edit().putString("selected_os_theme", theme.id).apply()
        _statusBanner.value = "Applied OS Visual Theme: ${theme.label} (${theme.badge})"
    }

    fun resolvePickedDiskTargetDirectory(treeUri: Uri) {
        safHelper.persistUriPermission(treeUri)
        val folderName = safHelper.queryDirectoryTreeName(treeUri)
        val resolvedPosix = safHelper.resolveDirectoryPathForQemu(treeUri.toString())
        val label = if (!resolvedPosix.isNullOrBlank()) {
            "$folderName ($resolvedPosix)"
        } else {
            "SAF Folder: $folderName"
        }
        _diskTargetDirectoryUri.value = treeUri.toString()
        _diskTargetDirectoryName.value = label
        prefs.edit()
            .putString("disk_target_dir_uri", treeUri.toString())
            .putString("disk_target_dir_name", label)
            .apply()
        _statusBanner.value = "Disk target directory set to: $label"
    }

    fun resetDiskTargetDirectoryToInternal() {
        _diskTargetDirectoryUri.value = null
        val defaultLabel = "Internal Storage (filesDir/disks)"
        _diskTargetDirectoryName.value = defaultLabel
        prefs.edit()
            .remove("disk_target_dir_uri")
            .putString("disk_target_dir_name", defaultLabel)
            .apply()
        _statusBanner.value = "Disk target directory reset to $defaultLabel"
    }

    fun setWorkspaceMode(mode: SnapVmWorkspaceMode) {
        _workspaceMode.value = mode
        _isImmersiveFullscreen.value = false
        prefs.edit().putString("snapvm_workspace_mode", mode.name).apply()
        val scopedFilter = if (mode == SnapVmWorkspaceMode.WINE_CONTAINERS) "WINE" else "VM"
        if (_smartAssistantState.value.targetFilter != scopedFilter) {
            _smartAssistantState.value = _smartAssistantState.value.copy(targetFilter = scopedFilter)
        }
        _statusBanner.value = null
    }

    fun selectWineTab(tab: WineWorkspaceTab) {
        _wineTab.value = tab
        if (tab == WineWorkspaceTab.ASSISTANT) {
            setSmartAssistantTargetFilter("WINE")
        }
        _statusBanner.value = null
    }

    fun selectWineContainer(vmId: Int?) {
        _selectedWineVmId.value = vmId
    }

    fun selectBionicWineRuntime(option: BionicWineRuntimeOption) {
        val app = getApplication<Application>()
        Box64WineRootfsHelper.setSelectedBionicRuntime(app, option, explicitUserChoice = true)
        _selectedBionicWineRuntime.value = option
        refreshPreFlight()
        val installed = Box64WineRootfsHelper.isRuntimeInstalled(app.filesDir, option)
        _statusBanner.value = if (installed) {
            "Active Wine runtime switched to ${option.label}"
        } else {
            "Preferred Wine runtime set to ${option.label} (download or import it in Wine -> Binaries)"
        }
    }

    fun importLocalWineWcpFromUri(
        uri: Uri,
        targetRuntime: BionicWineRuntimeOption = BionicWineRuntimeOption.VANILLA_WINE
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            _statusBanner.value = "Importing local ${targetRuntime.label} archive..."
            val result = assetDownloadManager.importLocalWineWcpArchive(uri, targetRuntime)
            result.fold(
                onSuccess = { installedDir ->
                    _selectedBionicWineRuntime.value = Box64WineRootfsHelper.getSelectedBionicRuntime(app)
                    refreshPreFlight()
                    val msg = "Imported ${targetRuntime.label} at ${installedDir.name} — ready for Wine!"
                    wineProcessManager.appendLog("SYSTEM", msg)
                    _statusBanner.value = msg
                },
                onFailure = { err ->
                    val msg = "Wine .wcp import failed: ${err.message ?: "Invalid or incompatible Wine archive"}"
                    wineProcessManager.appendLog("STDERR", msg)
                    _statusBanner.value = msg
                }
            )
        }
    }

    fun importWineTranslatorBinary(engineId: String, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val result = ExternalEngineBinaryLocator.importEngineBinaryFromUri(
                context = app,
                engineType = engineId,
                uri = uri
            )
            result.fold(
                onSuccess = { importedFile ->
                    refreshPreFlight()
                    _statusBanner.value = "Imported ${importedFile.name} (${importedFile.length() / 1024} KB) — ready for Wine!"
                },
                onFailure = { err ->
                    _statusBanner.value = "Translator import failed: ${err.message ?: "Invalid ELF binary"}"
                }
            )
        }
    }

    fun selectTab(tab: AppTab) {
        _selectedTab.value = tab
        if (tab == AppTab.ASSISTANT) {
            setSmartAssistantTargetFilter("VM")
        }
        _statusBanner.value = null
    }

    fun setImmersiveFullscreen(enabled: Boolean) {
        _isImmersiveFullscreen.value = enabled
    }

    fun cycleScalingMode() {
        val values = ResolutionScalingMode.entries
        val next = values[(values.indexOf(_scalingMode.value) + 1) % values.size]
        setDefaultScalingMode(next)
    }

    fun setDefaultScalingMode(mode: ResolutionScalingMode) {
        _scalingMode.value = mode
        prefs.edit().putString("default_scaling_mode", mode.name).apply()
        _statusBanner.value = "Display Scaling: ${mode.label}"
    }

    fun toggleCursorMode() {
        val next = if (_cursorMode.value == CursorInputMode.DIRECT_TOUCH) {
            CursorInputMode.TRACKPAD_RELATIVE
        } else {
            CursorInputMode.DIRECT_TOUCH
        }
        setDefaultCursorMode(next)
    }

    fun setDefaultCursorMode(mode: CursorInputMode) {
        _cursorMode.value = mode
        prefs.edit().putString("default_cursor_mode", mode.name).apply()
        _statusBanner.value = "Cursor Mode: ${mode.label}"
    }

    fun setPointerSpeedScale(speed: Float) {
        val clamped = ((speed * 10f).toInt() / 10f).coerceIn(0.4f, 3.0f)
        _pointerSpeedScale.value = clamped
        val updatedCal = _touchCalibration.value.copy(pointerSpeedScale = clamped).clamped()
        _touchCalibration.value = updatedCal
        externalTouchpadAccel.speedScale = updatedCal.pointerSpeedScale
        prefs.edit().putFloat("default_pointer_speed", updatedCal.pointerSpeedScale).apply()
        _statusBanner.value = "Trackpad Pointer Speed: ${String.format(java.util.Locale.US, "%.1fx", updatedCal.pointerSpeedScale)}"
    }

    fun updateTouchCalibration(transform: (TouchCalibrationConfig) -> TouchCalibrationConfig) {
        val updated = transform(_touchCalibration.value).clamped()
        _touchCalibration.value = updated
        _pointerSpeedScale.value = updated.pointerSpeedScale
        externalTouchpadAccel.speedScale = updated.pointerSpeedScale
        externalTouchpadAccel.accelerationEnabled = updated.trackpadAcceleration
        prefs.edit()
            .putFloat("default_pointer_speed", updated.pointerSpeedScale)
            .putBoolean("touch_cal_trackpad_accel", updated.trackpadAcceleration)
            .putBoolean("touch_cal_tap_to_click", updated.trackpadTapToClick)
            .putBoolean("touch_cal_natural_scroll", updated.naturalScrolling)
            .putFloat("touch_cal_scroll_speed", updated.scrollSpeedMultiplier)
            .putFloat("touch_cal_offset_x", updated.directTouchOffsetX)
            .putFloat("touch_cal_offset_y", updated.directTouchOffsetY)
            .putBoolean("touch_cal_long_press_rc", updated.directTouchLongPressRightClick)
            .putBoolean("touch_cal_two_finger_rc", updated.directTouchTwoFingerRightClick)
            .putBoolean("touch_cal_crosshair", updated.showPrecisionCrosshair)
            .apply()
    }

    fun resetTouchCalibration() {
        val defaults = TouchCalibrationConfig()
        updateTouchCalibration { defaults }
        _statusBanner.value = "Touch & Trackpad calibration reset to defaults"
    }

    fun setShowPerfHudByDefault(enabled: Boolean) {
        _showPerfHudByDefault.value = enabled
        prefs.edit().putBoolean("show_perf_hud_default", enabled).apply()
        _statusBanner.value = if (enabled) "Live Performance HUD enabled" else "Live Performance HUD hidden"
    }

    fun setAutoBootAnyKeyEnabled(enabled: Boolean) {
        _autoBootAnyKeyEnabled.value = enabled
        processManager.autoBootAnyKeyEnabled = enabled
        prefs.edit().putBoolean("auto_boot_any_key", enabled).apply()
        _statusBanner.value = if (enabled) {
            "Auto-Press Boot Any Key enabled for CD/USB installers"
        } else {
            "Auto-Press Boot Any Key disabled (manual UEFI/DVD prompt)"
        }
    }

    fun resetAllSettingsToDefaults() {
        prefs.edit()
            .remove("default_target_fps")
            .remove("default_turbo_video")
            .remove("default_render_scale")
            .remove("default_scaling_mode")
            .remove("default_cursor_mode")
            .remove("default_pointer_speed")
            .remove("touch_cal_trackpad_accel")
            .remove("touch_cal_tap_to_click")
            .remove("touch_cal_natural_scroll")
            .remove("touch_cal_scroll_speed")
            .remove("touch_cal_offset_x")
            .remove("touch_cal_offset_y")
            .remove("touch_cal_long_press_rc")
            .remove("touch_cal_two_finger_rc")
            .remove("touch_cal_crosshair")
            .remove("show_perf_hud_default")
            .remove("auto_boot_any_key")
            .remove("display_shader_filter")
            .remove("arr_sync_enabled")
            .remove("haptics_enabled")
            .remove("auto_suspend_on_lock")
            .remove("use_native_surface_renderer")
            .remove("keep_screen_on_vm")
            .remove("sustained_perf_mode")
            .remove("auto_fullscreen_launch")
            .remove("start_vms_muted")
            .remove("default_audio_volume")
            .remove("default_audio_latency_mode")
            .remove("global_speed_override_enabled")
            .remove("global_speed_profile")
            .remove("global_tcg_tb_size_mb")
            .remove("global_disk_cache_mode")
            .remove("global_disk_aio_mode")
            .remove("global_iothread_enabled")
            .remove("global_pin_perf_cores")
            .remove("global_fast_trim_discard")
            .remove("global_ram_prealloc_enabled")
            .remove("thermal_throttle_enabled")
            .remove("thermal_threshold_c")
            .remove("thermal_throttle_action")
            .remove("thermal_throttled_fps")
            .remove("thermal_throttled_vcpu_cap")
            .apply()

        _scalingMode.value = ResolutionScalingMode.FIT_ASPECT
        _cursorMode.value = CursorInputMode.DIRECT_TOUCH
        _pointerSpeedScale.value = 1.4f
        _touchCalibration.value = TouchCalibrationConfig()
        externalTouchpadAccel.speedScale = 1.4f
        externalTouchpadAccel.accelerationEnabled = true
        externalTouchpadAccel.clear()
        _showPerfHudByDefault.value = true
        _autoBootAnyKeyEnabled.value = true
        processManager.autoBootAnyKeyEnabled = true
        _displayShaderFilter.value = DisplayShaderFilter.OFF
        _arrSyncEnabled.value = true
        _hapticsEnabled.value = true
        _autoSuspendOnLockEnabled.value = false
        _useNativeSurfaceRenderer.value = true
        _keepScreenOnWhenVmActive.value = true
        _sustainedPerformanceMode.value = true
        _autoFullscreenOnLaunch.value = true
        _startVmsMuted.value = false
        processManager.setAudioMuted(false)
        processManager.setAudioVolume(1.0f)
        processManager.setAudioLatencyMode(AudioLatencyMode.SMOOTH_ANTI_CRACKLE)
        vncClient.setTargetFps(60)
        vncClient.setTurboVideoMode(true)
        vncClient.setRenderScale(1.0f)
        _globalSpeedOverrideEnabled.value = false
        _globalSpeedProfile.value = "TURBO_MAX"
        _globalTcgTbSizeMb.value = 512
        _globalDiskCacheMode.value = "writeback"
        _globalDiskAioMode.value = "threads"
        _globalIoThreadEnabled.value = true
        _globalPinPerformanceCores.value = true
        _globalFastTrimDiscard.value = true
        _globalRamPreallocEnabled.value = false
        _thermalThrottleEnabled.value = true
        _thermalThresholdC.value = ThermalThrottleGovernor.DEFAULT_THRESHOLD_C
        _thermalThrottleAction.value = ThermalThrottleAction.REDUCE_BOTH
        _thermalThrottledFps.value = ThermalThrottleGovernor.DEFAULT_THROTTLED_FPS
        _thermalThrottledVcpuCap.value = ThermalThrottleGovernor.DEFAULT_THROTTLED_VCPU_CAP
        _statusBanner.value = "All studio settings restored to recommended defaults"
    }

    fun toggleNativeSurfaceRenderer() {
        val next = !_useNativeSurfaceRenderer.value
        _useNativeSurfaceRenderer.value = next
        prefs.edit().putBoolean("use_native_surface_renderer", next).apply()
        _statusBanner.value = if (next) {
            "Switched to Hardware NativeDisplaySurfaceView (zero-recomposition 60/120Hz)"
        } else {
            "Switched to Compose Canvas Fallback Renderer"
        }
    }

    private enum class ExternalProbeResult {
        READY,
        PORT_NOT_LISTENING,
        GUEST_CLOSED_CONNECTION,
        WRONG_PROTOCOL
    }

    /**
     * Performs a real RDP X.224 Connection Request (TPKT + COTP CR) probe against `127.0.0.1:port`.
     * QEMU SLIRP `hostfwd` always completes the TCP handshake even when Windows Remote Desktop
     * is disabled or firewalled inside the guest, then immediately sends TCP FIN/RST (EOF) on read —
     * which causes external viewer apps to fail with "The connection closed unexpectedly."
     */
    private fun probeLiveRdpEndpoint(port: Int, timeoutMs: Int = 600): ExternalProbeResult {
        return try {
            java.net.Socket().use { sock ->
                sock.soTimeout = timeoutMs
                sock.connect(java.net.InetSocketAddress("127.0.0.1", port), timeoutMs)
                // Standard 19-byte RDP X.224 Connection Request (TPKT v3 + COTP CR + RDP Negotiation Request)
                val x224Cr = byteArrayOf(
                    0x03, 0x00, 0x00, 0x13, // TPKT header (version=3, length=19)
                    0x0e, 0xe0.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, // COTP CR
                    0x01, 0x00, 0x08, 0x00, 0x03, 0x00, 0x00, 0x00 // RDP_NEG_REQ (TLS + CredSSP/NLA)
                )
                sock.getOutputStream().write(x224Cr)
                sock.getOutputStream().flush()
                val resp = ByteArray(11)
                val readCount = sock.getInputStream().read(resp)
                when {
                    readCount <= 0 -> ExternalProbeResult.GUEST_CLOSED_CONNECTION
                    readCount >= 4 && resp[0] == 0x03.toByte() && resp[1] == 0x00.toByte() ->
                        ExternalProbeResult.READY
                    else -> ExternalProbeResult.WRONG_PROTOCOL
                }
            }
        } catch (_: java.net.SocketTimeoutException) {
            // Guest accepted socket & didn't close it (slow NLA / TermService warming up) — allow launch
            ExternalProbeResult.READY
        } catch (_: java.net.ConnectException) {
            ExternalProbeResult.PORT_NOT_LISTENING
        } catch (_: Exception) {
            ExternalProbeResult.GUEST_CLOSED_CONNECTION
        }
    }

    private fun probeLiveVncBanner(port: Int, timeoutMs: Int = 500): Boolean {
        return try {
            java.net.Socket().use { sock ->
                sock.soTimeout = timeoutMs
                sock.connect(java.net.InetSocketAddress("127.0.0.1", port), timeoutMs)
                val banner = ByteArray(4)
                val n = sock.getInputStream().read(banner)
                n >= 3 && String(banner, 0, n, Charsets.US_ASCII).startsWith("RFB")
            }
        } catch (_: Exception) {
            false
        }
    }

    fun openExternalDisplayClient(context: Context, mode: String, displayPort: Int) {
        val modeUpper = mode.uppercase()
        val liveRdpPort = processManager.activeRdpHostPort.value
            ?: QemuCommandBuilder.rdpHostPortForDisplayPort(displayPort)

        viewModelScope.launch(Dispatchers.IO) {
            when (modeUpper) {
                QemuCommandBuilder.DISPLAY_RDP -> {
                    withContext(Dispatchers.Main) {
                        try {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("SnapVM RDP Endpoint", "127.0.0.1:$liveRdpPort"))
                        } catch (_: Exception) {
                        }
                    }

                    when (probeLiveRdpEndpoint(liveRdpPort)) {
                        ExternalProbeResult.PORT_NOT_LISTENING -> {
                            _statusBanner.value = "RDP port 127.0.0.1:$liveRdpPort is not listening — make sure the VM is running with Ethernet enabled."
                            return@launch
                        }
                        ExternalProbeResult.GUEST_CLOSED_CONNECTION -> {
                            _statusBanner.value = "Windows closed RDP (127.0.0.1:$liveRdpPort) — enable Remote Desktop inside Windows (System Properties → Remote → Allow connections + set a password) or run the SnapVM Drivers ISO. Use In-App Display or External VNC (:$displayPort) until RDP is enabled."
                            return@launch
                        }
                        ExternalProbeResult.WRONG_PROTOCOL -> {
                            _statusBanner.value = "Port 127.0.0.1:$liveRdpPort did not reply with an RDP handshake — verify guest Remote Desktop is listening on TCP 3389."
                            return@launch
                        }
                        ExternalProbeResult.READY -> Unit
                    }

                    // Target genuine RDP clients ONLY (never let RealVNC Viewer hijack an RDP URI!).
                    // Microsoft Windows App / RD Client requires `rdp://full%20address=s:<host>:<port>` URI syntax;
                    // aRDP / aFreeRDP use `rdp://<host>:<port>`.
                    val msRdpUri = "rdp://full%20address=s:127.0.0.1:$liveRdpPort&audiomode=i:0&disable%20wallpaper=i:0"
                    val genericRdpUri = "rdp://127.0.0.1:$liveRdpPort"
                    val knownRdpPackages = listOf(
                        "com.microsoft.rdc.androidx" to msRdpUri,
                        "com.microsoft.rdc.android" to msRdpUri,
                        "com.iiordanov.freeaRDP" to genericRdpUri,
                        "com.iiordanov.aRDP" to genericRdpUri,
                        "com.freerdp.afreerdp" to genericRdpUri,
                        "com.freerdp.freerdp" to genericRdpUri
                    )

                    withContext(Dispatchers.Main) {
                        val pm = context.packageManager
                        var launchedPkg: String? = null
                        for ((pkg, rdpUri) in knownRdpPackages) {
                            val targeted = Intent(Intent.ACTION_VIEW, Uri.parse(rdpUri)).apply {
                                setPackage(pkg)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            if (targeted.resolveActivity(pm) != null) {
                                try {
                                    context.startActivity(targeted)
                                    launchedPkg = pkg
                                    break
                                } catch (_: Exception) {
                                }
                            }
                        }
                        if (launchedPkg != null) {
                            _statusBanner.value = "Windows RDP LIVE! Opening $launchedPkg → 127.0.0.1:$liveRdpPort (copied to clipboard)"
                        } else {
                            // Try generic rdp:// only if the resolved handler is NOT a VNC viewer
                            val genericIntent = Intent(Intent.ACTION_VIEW, Uri.parse(genericRdpUri)).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            val resolvedPkg = genericIntent.resolveActivity(pm)?.packageName.orEmpty()
                            if (resolvedPkg.isNotBlank() && !resolvedPkg.contains("vnc", ignoreCase = true)) {
                                try {
                                    context.startActivity(genericIntent)
                                    _statusBanner.value = "Windows RDP LIVE! Opening $resolvedPkg → 127.0.0.1:$liveRdpPort"
                                    return@withContext
                                } catch (_: Exception) {
                                }
                            }
                            _statusBanner.value = "Windows RDP is LIVE at 127.0.0.1:$liveRdpPort (copied to clipboard) — install Microsoft Windows App or aRDP to connect (VNC Viewer apps cannot connect to RDP)."
                        }
                    }
                }

                QemuCommandBuilder.DISPLAY_SPICE -> {
                    val spicePort = QemuCommandBuilder.spicePortForDisplayPort(displayPort)
                    val uriString = "spice://127.0.0.1:$spicePort"
                    withContext(Dispatchers.Main) {
                        try {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        } catch (_: Exception) {
                            _statusBanner.value = "No external app handled $uriString — install aSPICE and connect to 127.0.0.1:$spicePort"
                        }
                    }
                }

                else -> {
                    // External VNC: if QEMU uses Zero-Copy AF_UNIX VNC socket, bridge 127.0.0.1:$displayPort <-> AF_UNIX first!
                    if (!processManager.activeVncSocketPath.value.isNullOrBlank()) {
                        processManager.ensureTcpVncBridge(displayPort)
                        delay(80L)
                    }
                    val vncReady = probeLiveVncBanner(displayPort)
                    if (!vncReady) {
                        _statusBanner.value = "External VNC port 127.0.0.1:$displayPort is not ready yet — wait for the VM display to initialize, then try again."
                        return@launch
                    }
                    val uriString = "vnc://127.0.0.1:$displayPort"
                    withContext(Dispatchers.Main) {
                        try {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("SnapVM VNC Endpoint", "127.0.0.1:$displayPort"))
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                            _statusBanner.value = "External VNC LIVE at 127.0.0.1:$displayPort (shared session enabled)"
                        } catch (_: Exception) {
                            _statusBanner.value = "Copied 127.0.0.1:$displayPort — install RealVNC / bVNC / AVNC to connect."
                        }
                    }
                }
            }
        }
    }

    fun applyVmPerformanceTier(vm: VirtualMachineEntity, tier: VmPerformanceTier) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = VmPerformanceTier.applyToVm(vm, tier)
            repository.updateVm(updated)
            vncClient.setTargetFps(tier.targetFps)
            vncClient.setTurboVideoMode(tier.rgb565Turbo)
            prefs.edit()
                .putInt("default_target_fps", tier.targetFps)
                .putBoolean("default_turbo_video", tier.rgb565Turbo)
                .apply()
            _statusBanner.value = "Applied ${tier.label} to '${vm.name}': ${tier.cores} vCPUs, TB=${tier.tbSizeMb}M, ${tier.targetFps} FPS" +
                if (tier.rgb565Turbo) " + RGB565 Turbo" else ""
        }
    }

    fun exportVmConfigPackage(
        vm: VirtualMachineEntity,
        includeDiskImage: Boolean = false,
        safDestinationUri: Uri? = null
    ) {
        val app = getApplication<Application>()
        val taskId = "export_${vm.id}_${System.currentTimeMillis()}"
        val cancelFlag = AtomicBoolean(false)
        LiveUpdateProgressNotificationManager.registerCancelHandler(taskId) { cancelFlag.set(true) }
        LiveUpdateProgressNotificationManager.postProgress(
            context = app,
            taskId = taskId,
            title = "Exporting ${vm.name}.snapvm",
            detail = if (includeDiskImage) "Bundling config + virtual disk..." else "Bundling config + NVRAM...",
            progressPercent = 0
        )
        viewModelScope.launch(Dispatchers.IO) {
            val result = SnapVmPackageManager.exportVmPackage(
                context = app,
                vm = vm,
                includeDiskImage = includeDiskImage,
                safDestinationUri = safDestinationUri,
                onProgress = { pct, msg ->
                    LiveUpdateProgressNotificationManager.postProgress(
                        context = app,
                        taskId = taskId,
                        title = "Exporting ${vm.name}.snapvm",
                        detail = msg,
                        progressPercent = pct
                    )
                },
                cancelFlag = cancelFlag
            )
            if (result.success) {
                val nvramNote = if (result.includedNvram) " + vars.fd NVRAM" else ""
                val diskNote = if (result.includedDisk) " + disk" else ""
                val msg = "Exported '${result.fileName}'$nvramNote$diskNote -> ${result.displayPath}"
                LiveUpdateProgressNotificationManager.postCompleted(app, taskId, "Export Complete", msg, true)
                _statusBanner.value = msg
            } else {
                val err = result.error ?: "Failed to export .snapvm package"
                LiveUpdateProgressNotificationManager.postCompleted(app, taskId, "Export Stopped", err, false)
                _statusBanner.value = err
            }
        }
    }

    fun importSnapVmPackage(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val parsed = SnapVmPackageManager.importVmPackageFromUri(app, uri)
            if (!parsed.success || parsed.vm == null) {
                _statusBanner.value = parsed.error ?: "Invalid .snapvm archive"
                return@launch
            }
            val importedVm = parsed.vm
            val newId = repository.insertVm(importedVm).toInt()
            val restoredNvram = SnapVmPackageManager.restoreNvramFileForVm(
                context = app,
                newVmId = newId,
                architecture = importedVm.architecture,
                tempNvramFile = parsed.restoredNvramTempFile
            )
            val nvramSuffix = if (restoredNvram != null) " + restored vars.fd NVRAM" else ""
            _statusBanner.value = "Imported SnapVM '${importedVm.name}' (${importedVm.architecture})$nvramSuffix"
        }
    }

    fun exportVmAsUtmBundle(
        vm: VirtualMachineEntity,
        includeDiskImage: Boolean = false,
        safDestinationUri: Uri? = null
    ) {
        val app = getApplication<Application>()
        val taskId = "export_utm_${vm.id}_${System.currentTimeMillis()}"
        val cancelFlag = AtomicBoolean(false)
        LiveUpdateProgressNotificationManager.registerCancelHandler(taskId) { cancelFlag.set(true) }
        LiveUpdateProgressNotificationManager.postProgress(
            context = app,
            taskId = taskId,
            title = "Exporting ${vm.name}.utm.zip",
            detail = if (includeDiskImage) "Bundling config.plist + Data disk..." else "Bundling config.plist...",
            progressPercent = 0
        )
        viewModelScope.launch(Dispatchers.IO) {
            val result = UtmBundleCodec.exportVmAsUtmPackage(
                context = app,
                vm = vm,
                includeDiskImage = includeDiskImage,
                safDestinationUri = safDestinationUri,
                onProgress = { pct, msg ->
                    LiveUpdateProgressNotificationManager.postProgress(
                        context = app,
                        taskId = taskId,
                        title = "Exporting ${vm.name}.utm.zip",
                        detail = msg,
                        progressPercent = pct
                    )
                },
                cancelFlag = cancelFlag
            )
            if (result.success) {
                val diskNote = if (result.includedDisk) " + virtual disk" else ""
                val msg = "Exported UTM '${result.fileName}' (config.plist$diskNote) -> ${result.displayPath}"
                LiveUpdateProgressNotificationManager.postCompleted(app, taskId, "UTM Export Complete", msg, true)
                _statusBanner.value = msg
            } else {
                val err = result.error ?: "Failed to export .utm.zip package"
                LiveUpdateProgressNotificationManager.postCompleted(app, taskId, "UTM Export Stopped", err, false)
                _statusBanner.value = err
            }
        }
    }

    fun importUtmBundle(uri: Uri) {
        if (_cvbiImportProgress.value.isImporting) return
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            _cvbiImportProgress.value = CvbiImportProgress(
                isImporting = true,
                archiveName = uri.lastPathSegment?.substringAfterLast('/') ?: "bundle.utm.zip",
                currentEntry = "Opening .utm bundle...",
                statusMessage = "Parsing UTM config.plist & Data images..."
            )
            try {
                val result = UtmBundleCodec.importFromUri(
                    context = app,
                    uri = uri
                ) { entryName, bytesExtracted, filesExtracted ->
                    _cvbiImportProgress.value = _cvbiImportProgress.value.copy(
                        isImporting = true,
                        currentEntry = entryName,
                        bytesExtracted = bytesExtracted,
                        filesExtracted = filesExtracted,
                        statusMessage = "Extracting UTM $entryName (${bytesExtracted / (1024L * 1024L)} MB)..."
                    )
                }
                repository.insertVm(result.vm)
                refreshCreatedLocalDisks()
                _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
                _cvbiImportProgress.value = CvbiImportProgress(
                    isImporting = false,
                    archiveName = result.vm.name,
                    bytesExtracted = result.totalExtractedBytes,
                    filesExtracted = result.extractedFiles.size,
                    statusMessage = result.summary
                )
                _statusBanner.value = result.summary
                _selectedTab.value = AppTab.MACHINES
            } catch (e: Exception) {
                val errMsg = "UTM import failed: ${e.message ?: e.javaClass.simpleName}"
                _cvbiImportProgress.value = CvbiImportProgress(
                    isImporting = false,
                    error = errMsg
                )
                _statusBanner.value = errMsg
            }
        }
    }

    fun refreshPreFlight() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { processManager.runPreFlightCheck() }
            runCatching { assetDownloadManager.refreshLocalAssetInventory() }
            runCatching { assetDownloadManager.refreshOnDemandModuleStatuses() }
            runCatching { _hostSpecs.value = procReader.readHostSpecs() }
            runCatching { refreshCreatedLocalDisks() }
            runCatching { _qemuFileInventory.value = QemuFirmwareManager.listAllExtractedQemuFiles(app) }
            runCatching { _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app) }
        }
    }

    fun enterMainStudio(skipNextLaunch: Boolean = false) {
        if (skipNextLaunch) {
            setShowWelcomeOnLaunch(false)
        }
        _welcomeCompleted.value = true
    }

    fun reopenWelcomeScreen() {
        _welcomeCompleted.value = false
    }

    fun setShowWelcomeOnLaunch(enabled: Boolean) {
        _showWelcomeOnLaunch.value = enabled
        prefs.edit().putBoolean("show_welcome_on_launch", enabled).apply()
    }

    fun setKeepScreenOnWhenVmActive(enabled: Boolean) {
        _keepScreenOnWhenVmActive.value = enabled
        prefs.edit().putBoolean("keep_screen_on_vm", enabled).apply()
    }

    fun setSustainedPerformanceMode(enabled: Boolean) {
        _sustainedPerformanceMode.value = enabled
        prefs.edit().putBoolean("sustained_perf_mode", enabled).apply()
    }

    fun setAutoFullscreenOnLaunch(enabled: Boolean) {
        _autoFullscreenOnLaunch.value = enabled
        prefs.edit().putBoolean("auto_fullscreen_launch", enabled).apply()
    }

    fun setTargetFpsSetting(fps: Int) {
        val clamped = fps.coerceIn(15, 144)
        prefs.edit().putInt("default_target_fps", clamped).apply()
        if (_thermalThrottleStatus.value.isThrottled && _thermalThrottleAction.value != ThermalThrottleAction.REDUCE_VCPU_ONLY) {
            _preThrottleTargetFps = clamped
            val capped = ThermalThrottleGovernor.computeThrottledTargetFps(clamped, _thermalThrottledFps.value)
            vncClient.setTargetFps(capped)
            processManager.activeQgeDisplayClient.value?.setRefreshRate(capped)
            _statusBanner.value = "Saved $clamped FPS (currently capped at $capped FPS by Thermal Throttle)"
        } else {
            vncClient.setTargetFps(clamped)
            processManager.activeQgeDisplayClient.value?.setRefreshRate(clamped)
            _statusBanner.value = "Display performance target set to $clamped FPS"
        }
    }

    fun setTurboVideoSetting(enabled: Boolean) {
        vncClient.setTurboVideoMode(enabled)
        prefs.edit().putBoolean("default_turbo_video", enabled).apply()
        _statusBanner.value = if (enabled) "Enabled 16-bit RGB565 Turbo Video" else "Enabled 32-bit TrueColor ARGB"
    }

    fun setToolsHubSection(sectionIndex: Int) {
        _toolsHubSection.value = sectionIndex.coerceIn(0, 5)
    }

    fun openSettingsDirectly() {
        if (_workspaceMode.value == SnapVmWorkspaceMode.WINE_CONTAINERS) {
            _wineTab.value = WineWorkspaceTab.SETTINGS
        } else {
            _workspaceMode.value = SnapVmWorkspaceMode.VIRTUAL_MACHINES
            _toolsHubSection.value = 1
            _selectedTab.value = AppTab.SETUP_ASSETS_LICENSES
        }
    }

    fun runQemuBinaryProbes() {
        if (_binaryProbeRunning.value) return
        val app = getApplication<Application>()
        _binaryProbeRunning.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val results = SystemToolsRunner.probeAllQemuBinaries(app)
            _binaryProbeResults.value = results
            _binaryProbeRunning.value = false
            val okCount = results.count { it.exitCode == 0 }
            _statusBanner.value = "Probed ${results.size} QEMU ARM64 binaries ($okCount executable & verified)"
        }
    }

    fun setGlobalSpeedOverrideEnabled(enabled: Boolean) {
        _globalSpeedOverrideEnabled.value = enabled
        prefs.edit().putBoolean("global_speed_override_enabled", enabled).apply()
        _statusBanner.value = if (enabled) {
            "Global VM Speed Override active (${_globalSpeedProfile.value} • ${_globalTcgTbSizeMb.value} MB TB)"
        } else {
            "Using per-VM saved hardware performance settings"
        }
    }

    fun setGlobalSpeedProfile(profileId: String) {
        val norm = profileId.uppercase()
        val presetTb = when (norm) {
            "ECO" -> 128
            "BALANCED" -> 256
            else -> 1024
        }
        val presetCache = "writeback"
        _globalSpeedProfile.value = norm
        _globalTcgTbSizeMb.value = presetTb
        _globalDiskCacheMode.value = presetCache
        _globalPinPerformanceCores.value = (norm != "ECO")
        _globalIoThreadEnabled.value = true
        _globalFastTrimDiscard.value = true
        prefs.edit()
            .putString("global_speed_profile", norm)
            .putInt("global_tcg_tb_size_mb", presetTb)
            .putString("global_disk_cache_mode", presetCache)
            .putBoolean("global_pin_perf_cores", norm != "ECO")
            .putBoolean("global_iothread_enabled", true)
            .putBoolean("global_fast_trim_discard", true)
            .apply()
        _statusBanner.value = "Speed profile set to $norm (TB=$presetTb MB, cache=$presetCache)"
    }

    fun setGlobalTcgTbSizeMb(sizeMb: Int) {
        val clamped = sizeMb.coerceIn(128, 2048)
        _globalTcgTbSizeMb.value = clamped
        prefs.edit().putInt("global_tcg_tb_size_mb", clamped).apply()
    }

    fun setGlobalDiskCacheMode(mode: String) {
        _globalDiskCacheMode.value = mode
        prefs.edit().putString("global_disk_cache_mode", mode).apply()
    }

    fun setGlobalDiskAioMode(mode: String) {
        _globalDiskAioMode.value = mode
        prefs.edit().putString("global_disk_aio_mode", mode).apply()
    }

    fun setGlobalIoThreadEnabled(enabled: Boolean) {
        _globalIoThreadEnabled.value = enabled
        prefs.edit().putBoolean("global_iothread_enabled", enabled).apply()
    }

    fun setGlobalPinPerformanceCores(enabled: Boolean) {
        _globalPinPerformanceCores.value = enabled
        prefs.edit().putBoolean("global_pin_perf_cores", enabled).apply()
    }

    fun setGlobalFastTrimDiscard(enabled: Boolean) {
        _globalFastTrimDiscard.value = enabled
        prefs.edit().putBoolean("global_fast_trim_discard", enabled).apply()
    }

    fun setGlobalRamPreallocEnabled(enabled: Boolean) {
        _globalRamPreallocEnabled.value = enabled
        prefs.edit().putBoolean("global_ram_prealloc_enabled", enabled).apply()
    }

    fun setStartVmsMuted(muted: Boolean) {
        _startVmsMuted.value = muted
        prefs.edit().putBoolean("start_vms_muted", muted).apply()
        processManager.setAudioMuted(muted)
        _statusBanner.value = if (muted) "All VMs will start muted" else "VMs will start with live stereo audio"
    }

    fun runHostCpuBenchmark() {
        if (_hostBenchmarkRunning.value) return
        _hostBenchmarkRunning.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val result = SystemToolsRunner.runHostCpuAndMemoryBenchmark(_hostSpecs.value)
            _hostBenchmarkResult.value = result
            _hostBenchmarkRunning.value = false
            _statusBanner.value = String.format(
                java.util.Locale.US,
                "Benchmark: %.0f MOPS • %.0f MB/s RAM -> Recommended %s (%d cores)",
                result.cpuScoreMops,
                result.memoryBandwidthMbPerSec,
                result.recommendedProfile,
                result.recommendedTcgCores
            )
        }
    }

    fun runLocalPortScan() {
        viewModelScope.launch(Dispatchers.IO) {
            val results = SystemToolsRunner.scanVmServicePorts()
            _localPortProbes.value = results
            val openCount = results.count { it.isListening }
            _statusBanner.value = "Scanned VM service ports (VNC/SPICE/RDP/SSH/HTTP — $openCount active)"
        }
    }

    fun runQemuImgInfoOnPath(imagePath: String) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val resolved = safHelper.resolveForQemuProcess(imagePath, readOnly = true)?.pathForQemu ?: imagePath
            val out = SystemToolsRunner.runQemuImgInfo(app, resolved)
            _qemuImgInfoOutput.value = out
            _statusBanner.value = "Ran qemu-img info on ${java.io.File(resolved).name}"
        }
    }

    fun reExtractAllQemuFiles() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val count = QemuFirmwareManager.forceReExtractAllQemuFiles(app)
            assetDownloadManager.refreshLocalAssetInventory()
            processManager.runPreFlightCheck()
            _qemuFileInventory.value = QemuFirmwareManager.listAllExtractedQemuFiles(app)
            _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
            _statusBanner.value = "Verified & extracted all $count QEMU BIOS, UEFI, VGA, NIC & keymap files"
        }
    }

    fun clearSafStagingCache() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val (count, freed) = safHelper.clearSafCache()
            _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
            _statusBanner.value = "Cleared $count staged SAF file(s) (freed ${DiskImageParser.formatSize(freed)})"
        }
    }

    fun clearTempAudioAndScreenshots() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val (count, freed) = SystemToolsRunner.clearTempAudioAndScreenshots(app)
            _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
            _statusBanner.value = "Cleaned $count temporary audio/screenshot file(s) (freed ${DiskImageParser.formatSize(freed)})"
        }
    }

    fun exportFullSystemDiagnostic(context: Context) {
        val specs = _hostSpecs.value
        val pf = preFlightStatus.value
        val storage = _storageBreakdown.value
        val report = buildString {
            appendLine("=== SnapVM Studio System & QEMU Diagnostic ===")
            appendLine("Device: ${specs.deviceManufacturer} ${specs.deviceModel} (${specs.deviceCodename} / ${specs.deviceBoard})")
            appendLine("SoC: ${specs.socLabel} | Cores: ${specs.cpuCoreCount} | Big Mask: ${specs.bigCoreMaskHex}")
            appendLine("Android: ${specs.androidRelease} (SDK ${specs.androidSdkInt}) | Patch: ${specs.securityPatch}")
            appendLine("Kernel: ${specs.kernelVersion}")
            appendLine("ABIs: ${specs.supportedAbis.joinToString(", ")}")
            appendLine("RAM: ${specs.availableRamMb} MB free / ${specs.totalRamMb} MB total (Swap: ${specs.swapTotalMb} MB)")
            appendLine("Display: ${specs.displayResolutionPx} @ ${specs.displayRefreshRateHz} Hz (Modes: ${specs.supportedRefreshRatesHz.joinToString("/")} Hz)")
            appendLine("GPU: ${specs.vulkanVersionLabel} | OpenGL ES ${specs.openGlEsVersion} | Turnip: ${specs.adrenoTurnipDetected}")
            appendLine("Battery: ${specs.batteryPercent}% (${specs.batteryTempC}C, ${specs.batteryVoltageMv} mV) | Thermal: ${specs.thermalStatusLabel}")
            appendLine("QEMU ELF Libs: ${pf.installedNativeSoFiles.size} | Extracted QEMU Files: ${pf.bundledRomCount}")
            appendLine("KVM: ${pf.kvmAccessible} | AVF: ${pf.avfStatusSummary}")
            appendLine("Storage Managed: ${DiskImageParser.formatSize(storage.totalManagedBytes)} (Disks: ${DiskImageParser.formatSize(storage.disksBytes)}, SAF Cache: ${DiskImageParser.formatSize(storage.safCacheBytes)})")
            appendLine()
            append(processManager.buildExportableCrashReport())
        }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (cm == null) {
            _statusBanner.value = "Clipboard service unavailable on this device"
            return
        }
        cm.setPrimaryClip(ClipData.newPlainText("SnapVM Full Diagnostic", report))
        _statusBanner.value = "Copied full Device & QEMU diagnostic bundle to clipboard"
    }

    fun updateAssetUrlOrExpectedSha(assetId: VmAssetId, customUrl: String, expectedSha256: String) {
        assetDownloadManager.updateAssetUrlOrExpectedSha(assetId, customUrl, expectedSha256)
    }

    fun downloadVmAsset(assetId: VmAssetId) {
        val app = getApplication<Application>()
        val taskId = "asset_${assetId.name}"
        assetNotifJobs.remove(assetId)?.cancel()
        LiveUpdateProgressNotificationManager.registerCancelHandler(taskId) { cancelVmAssetDownload(assetId) }
        LiveUpdateProgressNotificationManager.postProgress(
            context = app,
            taskId = taskId,
            title = "Downloading ${assetId.fileName}",
            detail = "Connecting...",
            progressPercent = 0
        )
        assetNotifJobs[assetId] = viewModelScope.launch(Dispatchers.IO) {
            var lastPct = -1
            var lastStatusMsg: String? = null
            managedAssets.collect { map ->
                val st = map[assetId] ?: return@collect
                when (st.phase) {
                    AssetDownloadPhase.DOWNLOADING, AssetDownloadPhase.VERIFYING_SHA256 -> {
                        val pct = (st.progressFraction * 100f).toInt().coerceIn(0, 100)
                        if (pct != lastPct || st.statusMessage != lastStatusMsg) {
                            lastPct = pct
                            lastStatusMsg = st.statusMessage
                            val detail = st.statusMessage?.takeIf { it.isNotBlank() }
                                ?: if (st.phase == AssetDownloadPhase.VERIFYING_SHA256) {
                                    "Verifying SHA-256..."
                                } else {
                                    "$pct% (${st.downloadedBytes / (1024 * 1024)} MB)"
                                }
                            LiveUpdateProgressNotificationManager.postProgress(
                                context = app,
                                taskId = taskId,
                                title = "Downloading ${assetId.title}",
                                detail = detail,
                                progressPercent = pct
                            )
                        }
                    }
                    AssetDownloadPhase.PAUSED -> {
                        LiveUpdateProgressNotificationManager.postCompleted(
                            app, taskId, "Download Paused", "${assetId.fileName} paused (resumable)", false
                        )
                        assetNotifJobs.remove(assetId)?.cancel()
                    }
                    AssetDownloadPhase.VERIFIED_READY -> {
                        val readyText = if (assetId.isWineAsset) {
                            "${assetId.title} installed for Wine"
                        } else {
                            "${assetId.fileName} ready for VM creation"
                        }
                        LiveUpdateProgressNotificationManager.postCompleted(
                            app, taskId, "Download Verified", readyText, true
                        )
                        assetNotifJobs.remove(assetId)?.cancel()
                    }
                    AssetDownloadPhase.ERROR -> {
                        LiveUpdateProgressNotificationManager.postCompleted(
                            app, taskId, "Download Failed", st.errorMessage ?: "Network error", false
                        )
                        assetNotifJobs.remove(assetId)?.cancel()
                    }
                    else -> Unit
                }
            }
        }
        assetDownloadManager.downloadAsset(assetId) { result ->
            if (result.isReadyForVm) {
                if (assetId.isWineAsset) {
                    _selectedBionicWineRuntime.value = Box64WineRootfsHelper.getSelectedBionicRuntime(app)
                    refreshPreFlight()
                    val msg = "Installed ${assetId.title} — verified and ready for Wine!"
                    processManager.appendLog("SYSTEM", msg)
                    _statusBanner.value = msg
                } else {
                    val msg = "Verified ${assetId.fileName} (SHA-256: ${result.computedSha256?.take(12)}...) -> Ready for VM creation"
                    processManager.appendLog("SYSTEM", msg)
                    _statusBanner.value = msg
                }
            } else if (result.errorMessage != null) {
                processManager.appendLog("STDERR", "${assetId.fileName}: ${result.errorMessage}")
                _statusBanner.value = "${assetId.fileName}: ${result.errorMessage}"
            }
        }
    }

    fun pauseVmAssetDownload(assetId: VmAssetId) {
        assetDownloadManager.pauseDownload(assetId)
        _statusBanner.value = "Paused download for ${assetId.fileName} (tap Resume anytime)"
    }

    fun cancelVmAssetDownload(assetId: VmAssetId) {
        assetNotifJobs.remove(assetId)?.cancel()
        assetDownloadManager.cancelDownload(assetId)
        val activeRelId = _installingReleaseId.value
        if (activeRelId != null) {
            val matched = _liveRuntimeVersions.value.firstOrNull { it.id == activeRelId }
            if (matched == null || matched.assetId == assetId) {
                _installingReleaseId.value = null
            }
        }
        _statusBanner.value = "Cancelled download for ${assetId.fileName}"
    }

    fun deleteVmAsset(assetId: VmAssetId) {
        val app = getApplication<Application>()
        assetDownloadManager.deleteDownloadedAsset(assetId)
        if (assetId.isWineAsset) {
            _selectedBionicWineRuntime.value = Box64WineRootfsHelper.getSelectedBionicRuntime(app)
            refreshPreFlight()
            _statusBanner.value = "Removed ${assetId.title} from Wine runtime storage"
        } else {
            _statusBanner.value = "Deleted ${assetId.fileName} from filesDir/assets/"
        }
    }

    fun requestOnDemandEngineModule(moduleName: String) {
        assetDownloadManager.requestOnDemandEngineModule(moduleName) { msg ->
            processManager.appendLog("SYSTEM", msg)
            _statusBanner.value = msg
        }
    }

    /**
     * Returns a PickedSafFile pointing to a verified downloaded firmware or driver asset
     * in `context.filesDir/assets/` if available, so the VM Creation screen can auto-link it.
     */
    fun getVerifiedAssetAsPickedFile(assetId: VmAssetId): PickedSafFile? {
        val state = managedAssets.value[assetId] ?: return null
        if (!state.isReadyForVm) return null
        return PickedSafFile(
            uriString = state.localFilePath,
            displayName = assetId.fileName,
            format = DiskImageParser.inferFormatFromExtension(assetId.fileName),
            sizeBytes = state.downloadedBytes
        )
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun toggleNetworkStatus(enabled: Boolean) {
        _showNetworkStatus.value = enabled
    }

    fun resolvePickedPrimaryImage(uri: Uri): PickedSafFile {
        safHelper.persistUriPermission(uri)
        val (name, size) = safHelper.queryUriDisplayNameAndSize(uri)
        val info = diskParser.inspectUri(uri, name, size)
        val isIso = info.detectedFormat.equals("ISO", ignoreCase = true) || name.lowercase().endsWith(".iso")
        val detected = if (isIso) {
            IsoOsDetector.inspectUri(getApplication(), uri, name, info.physicalSizeBytes).also { res ->
                if (!res.isDriverOrUtilityIso) {
                    _statusBanner.value = "Detected ${res.displayTitle} — auto-selected ${res.hardwareSummary}"
                }
            }
        } else {
            null
        }
        _inspectedSafDisks.value = (listOf(info) + _inspectedSafDisks.value).distinctBy { it.uriOrPath }
        return PickedSafFile(
            uriString = uri.toString(),
            displayName = name,
            format = info.detectedFormat,
            sizeBytes = info.physicalSizeBytes,
            inspectedInfo = info,
            detectedOs = detected
        )
    }

    fun resolvePickedAuxiliaryFile(uri: Uri): PickedSafFile {
        safHelper.persistUriPermission(uri)
        val (name, size) = safHelper.queryUriDisplayNameAndSize(uri)
        val format = DiskImageParser.inferFormatFromExtension(name)
        val isIso = format.equals("ISO", ignoreCase = true) || name.lowercase().endsWith(".iso")
        val detected = if (isIso) {
            IsoOsDetector.inspectUri(getApplication(), uri, name, size).also { res ->
                if (!res.isDriverOrUtilityIso) {
                    _statusBanner.value = "Detected ${res.displayTitle} — auto-selected ${res.hardwareSummary}"
                }
            }
        } else {
            null
        }
        return PickedSafFile(
            uriString = uri.toString(),
            displayName = name,
            format = format,
            sizeBytes = size,
            detectedOs = detected
        )
    }

    fun resolvePickedSharedFolder(treeUri: Uri): Pair<String, String> {
        safHelper.persistUriPermission(treeUri)
        val folderName = safHelper.queryDirectoryTreeName(treeUri)
        return treeUri.toString() to folderName
    }

    fun diskInfoToPickedSafFile(info: DiskImageInfo): PickedSafFile {
        return PickedSafFile(
            uriString = info.uriOrPath,
            displayName = info.displayName,
            format = info.detectedFormat,
            sizeBytes = info.physicalSizeBytes,
            inspectedInfo = info
        )
    }

    fun createNewVirtualDisk(
        name: String,
        format: String,
        sizeGb: Int,
        clusterSizeKb: Int = 64,
        preallocation: String = "off",
        lazyRefcounts: Boolean = true,
        targetDirectoryUri: String? = _diskTargetDirectoryUri.value,
        encryptedLuks: Boolean = false,
        luksPassphrase: String? = null,
        onCreated: ((PickedSafFile) -> Unit)? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = diskCreator.createVirtualDisk(
                rawName = name,
                format = format,
                virtualSizeGb = sizeGb,
                clusterSizeKb = clusterSizeKb,
                preallocation = preallocation,
                lazyRefcounts = lazyRefcounts,
                targetDirectoryTreeUri = targetDirectoryUri,
                encryptedLuks = encryptedLuks,
                luksPassphrase = luksPassphrase
            )
            refreshCreatedLocalDisks()
            processManager.appendLog("SYSTEM", res.commandOutput)
            _statusBanner.value = res.commandOutput
            val picked = PickedSafFile(
                uriString = res.file.absolutePath,
                displayName = res.file.name,
                format = res.info.detectedFormat,
                sizeBytes = res.info.physicalSizeBytes,
                inspectedInfo = res.info
            )
            if (onCreated != null) {
                withContext(Dispatchers.Main) {
                    onCreated(picked)
                }
            }
        }
    }

    private fun refreshCreatedLocalDisks(vms: List<VirtualMachineEntity> = virtualMachines.value) {
        val attachedPaths = vms.flatMap { vm ->
            listOfNotNull(vm.primaryImageUri, vm.driverIsoUri, vm.kernelUri, vm.initrdUri)
        }.filter { it.isNotBlank() && !it.startsWith("content://") }
        _createdLocalDisks.value = diskCreator.listCreatedDisks(attachedPaths)
    }

    fun cancelActiveDiskOperation() {
        activeDiskOperationCancelFlag?.set(true)
        if (_diskOperationProgress.value.isRunning) {
            _diskOperationProgress.value = _diskOperationProgress.value.copy(
                detailMessage = "Cancelling qemu-img operation..."
            )
        }
    }

    fun dismissDiskOperationProgress() {
        if (!_diskOperationProgress.value.isRunning) {
            _diskOperationProgress.value = DiskOperationProgress()
        }
    }

    fun createLinkedCloneLocalDisk(basePath: String, newName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val (ok, res) = diskCreator.createLinkedCloneDisk(basePath, newName)
            refreshCreatedLocalDisks()
            val msg = if (ok && res != null) res.commandOutput else "Linked QCOW2 clone failed"
            processManager.appendLog(if (ok) "SYSTEM" else "STDERR", msg)
            _statusBanner.value = msg
        }
    }

    fun deleteLocalVirtualDisk(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (diskCreator.deleteLocalDisk(path)) {
                refreshCreatedLocalDisks()
                _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(getApplication())
                _statusBanner.value = "Deleted local virtual disk"
            }
        }
    }

    fun resizeLocalDisk(path: String, addGb: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val (ok, msg) = diskCreator.resizeVirtualDisk(path, addGb)
            refreshCreatedLocalDisks()
            processManager.appendLog(if (ok) "SYSTEM" else "STDERR", msg)
            _statusBanner.value = msg
        }
    }

    fun convertLocalDisk(path: String, targetFormat: String) {
        if (_diskOperationProgress.value.isRunning) {
            _statusBanner.value = "Another disk conversion or compact operation is already running"
            return
        }
        val app = getApplication<Application>()
        val taskId = "convert_${path.hashCode()}"
        val cancelFlag = AtomicBoolean(false)
        activeDiskOperationCancelFlag = cancelFlag
        val fileName = java.io.File(path).name
        val normalizedExt = QemuDiskCreator.targetExtensionForFormat(targetFormat).uppercase()
        _diskOperationProgress.value = DiskOperationProgress(
            isRunning = true,
            operationTitle = "Converting to .$normalizedExt",
            sourceName = fileName,
            targetFormat = normalizedExt,
            progressPercent = 0,
            detailMessage = "Starting qemu-img convert ($fileName -> .$normalizedExt)..."
        )
        LiveUpdateProgressNotificationManager.registerCancelHandler(taskId) { cancelFlag.set(true) }
        LiveUpdateProgressNotificationManager.postProgress(
            app, taskId, "Converting $fileName", "Starting qemu-img convert -> .$normalizedExt", 0
        )
        viewModelScope.launch(Dispatchers.IO) {
            val (ok, msg) = diskCreator.convertVirtualDisk(
                sourcePath = path,
                targetFormat = targetFormat,
                onProgress = { pct, detail ->
                    _diskOperationProgress.value = _diskOperationProgress.value.copy(
                        isRunning = true,
                        progressPercent = pct.coerceIn(0, 100),
                        detailMessage = detail
                    )
                    LiveUpdateProgressNotificationManager.postProgress(
                        app, taskId, "Converting $fileName", detail, pct
                    )
                },
                cancelFlag = cancelFlag
            )
            activeDiskOperationCancelFlag = null
            refreshCreatedLocalDisks()
            _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
            _diskOperationProgress.value = DiskOperationProgress(
                isRunning = false,
                operationTitle = if (ok) "Converted to .$normalizedExt" else "Conversion ${if (cancelFlag.get()) "Cancelled" else "Failed"}",
                sourceName = fileName,
                targetFormat = normalizedExt,
                progressPercent = if (ok) 100 else _diskOperationProgress.value.progressPercent,
                detailMessage = msg,
                isCompleted = ok,
                isError = !ok
            )
            LiveUpdateProgressNotificationManager.postCompleted(app, taskId, "Disk Conversion", msg, ok)
            processManager.appendLog(if (ok) "SYSTEM" else "STDERR", msg)
            _statusBanner.value = msg
        }
    }

    fun checkLocalDisk(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val (ok, msg) = diskCreator.checkVirtualDiskIntegrity(path)
            processManager.appendLog(if (ok) "SYSTEM" else "STDERR", msg)
            _statusBanner.value = msg
        }
    }

    fun compactLocalQcow2Disk(path: String) {
        if (_diskOperationProgress.value.isRunning) {
            _statusBanner.value = "Another disk conversion or compact operation is already running"
            return
        }
        val state = processManager.processState.value
        val activeId = processManager.activeVmId.value
        if (activeId != null && (state == QemuProcessState.RUNNING || state == QemuProcessState.PAUSED || state == QemuProcessState.STARTING)) {
            val activeVm = virtualMachines.value.firstOrNull { it.id == activeId }
            val activePath = activeVm?.primaryImageUri.orEmpty()
            if (activePath == path || (activePath.isNotBlank() && java.io.File(activePath).name == java.io.File(path).name)) {
                _statusBanner.value = "Stop '${activeVm?.name ?: "the running VM"}' before compacting its active QCOW2 disk"
                return
            }
        }
        val app = getApplication<Application>()
        val taskId = "compact_${path.hashCode()}"
        val cancelFlag = AtomicBoolean(false)
        activeDiskOperationCancelFlag = cancelFlag
        val fileName = java.io.File(path).name
        _statusBanner.value = "Compacting QCOW2 disk safely via qemu-img convert (temp file + verify)..."
        _diskOperationProgress.value = DiskOperationProgress(
            isRunning = true,
            operationTitle = "Compacting QCOW2",
            sourceName = fileName,
            targetFormat = "QCOW2",
            progressPercent = 0,
            detailMessage = "Staging compacted QCOW2 for $fileName..."
        )
        LiveUpdateProgressNotificationManager.registerCancelHandler(taskId) { cancelFlag.set(true) }
        LiveUpdateProgressNotificationManager.postProgress(
            app, taskId, "Compacting $fileName", "Staging compacted QCOW2...", 0
        )
        viewModelScope.launch(Dispatchers.IO) {
            val (ok, msg) = diskCreator.compactQcow2Disk(
                diskPath = path,
                onProgress = { pct, detail ->
                    _diskOperationProgress.value = _diskOperationProgress.value.copy(
                        isRunning = true,
                        progressPercent = pct.coerceIn(0, 100),
                        detailMessage = detail
                    )
                    LiveUpdateProgressNotificationManager.postProgress(
                        app, taskId, "Compacting $fileName", detail, pct
                    )
                },
                cancelFlag = cancelFlag
            )
            activeDiskOperationCancelFlag = null
            refreshCreatedLocalDisks()
            _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
            _diskOperationProgress.value = DiskOperationProgress(
                isRunning = false,
                operationTitle = if (ok) "Compacted QCOW2" else "Compact Failed",
                sourceName = fileName,
                targetFormat = "QCOW2",
                progressPercent = if (ok) 100 else _diskOperationProgress.value.progressPercent,
                detailMessage = msg,
                isCompleted = ok,
                isError = !ok
            )
            LiveUpdateProgressNotificationManager.postCompleted(app, taskId, "QCOW2 Compaction", msg, ok)
            processManager.appendLog(if (ok) "SYSTEM" else "STDERR", msg)
            _statusBanner.value = msg
        }
    }

    fun repairLocalQcow2Disk(path: String, leaksOnly: Boolean = false) {
        val state = processManager.processState.value
        val activeId = processManager.activeVmId.value
        if (activeId != null && (state == QemuProcessState.RUNNING || state == QemuProcessState.PAUSED || state == QemuProcessState.STARTING)) {
            val activeVm = virtualMachines.value.firstOrNull { it.id == activeId }
            val activePath = activeVm?.primaryImageUri.orEmpty()
            if (activePath == path || (activePath.isNotBlank() && java.io.File(activePath).name == java.io.File(path).name)) {
                _statusBanner.value = "Stop '${activeVm?.name ?: "the running VM"}' before repairing its active QCOW2 disk"
                return
            }
        }
        val modeLabel = if (leaksOnly) "-r leaks" else "-r all"
        _statusBanner.value = "Repairing QCOW2 image via qemu-img check $modeLabel..."
        viewModelScope.launch(Dispatchers.IO) {
            val (ok, msg) = diskCreator.repairQcow2Disk(path, leaksOnly = leaksOnly)
            refreshCreatedLocalDisks()
            processManager.appendLog(if (ok) "SYSTEM" else "STDERR", msg)
            _statusBanner.value = msg
        }
    }

    fun getAutoLinkedBiosForConfig(arch: String, bootloaderMode: String): PickedSafFile? {
        return when {
            bootloaderMode == "SEABIOS_LEGACY" -> getVerifiedAssetAsPickedFile(VmAssetId.SEABIOS_FIRMWARE)
            arch == QemuCommandBuilder.ARCH_AARCH64 -> getVerifiedAssetAsPickedFile(VmAssetId.ARM64_UEFI_FIRMWARE)
            arch == QemuCommandBuilder.ARCH_X86_64 -> getVerifiedAssetAsPickedFile(VmAssetId.X86_64_UEFI_FIRMWARE)
            else -> null
        }
    }

    fun createVm(
        name: String,
        osFamily: String,
        engineType: String = VirtualizationEngineType.QEMU,
        architecture: String,
        cpuCores: Int,
        ramLimitMb: Int,
        primaryImage: PickedSafFile,
        driverIso: PickedSafFile?,
        uefiBios: PickedSafFile?,
        useKvm: Boolean,
        displayBackend: String,
        displayPort: Int,
        targetGuestRefreshRateHz: Int = 60,
        virglOpenGlEs: Boolean,
        turnipZinkEnabled: Boolean = true,
        vGpuEnabled: Boolean,
        gpuAccelMode: String = if (virglOpenGlEs) "VIRGL_OPENGL_ES" else "VIRTIO_2D",
        vulkanIcdMode: String = "AUTO",
        displayResolution: String = "1280x720",
        audioBackend: String,
        audioDevice: String,
        ethernetEnabled: Boolean,
        portForwardRules: String,
        sharedFolderUri: String?,
        sharedFolderName: String?,
        sharedFolderMode: String,
        bootloaderMode: String = "UEFI_EDK2",
        bootOrder: String = "dc",
        bootMenuEnabled: Boolean = true,
        biosFirmwareOption: String = "AUTO",
        kernelFile: PickedSafFile? = null,
        initrdFile: PickedSafFile? = null,
        dtbFile: PickedSafFile? = null,
        kernelCmdline: String = "console=ttyAMA0 root=/dev/vda1 rw",
        performancePreset: String = "TURBO_MAX",
        tcgTbSizeMb: Int = 0,
        diskCacheMode: String = "writeback",
        diskAioMode: String = "threads",
        ioThreadEnabled: Boolean = true,
        virtioMultiQueue: Boolean = true,
        virtioRngEnabled: Boolean = true,
        virtioBalloonEnabled: Boolean = true,
        usbXhciEnabled: Boolean = true,
        guestAgentEnabled: Boolean = true,
        virtioInputEnabled: Boolean = true,
        gicVersion: Int = 3,
        rtcHostClock: Boolean = true,
        pinPerformanceCores: Boolean = true,
        fastTrimDiscard: Boolean = true,
        ramPreallocEnabled: Boolean = false,
        noHpetOnX86: Boolean = true,
        hyperVEnlightenments: Boolean = true,
        cpuExtraFlags: String = "pmu=off",
        vgaCard: String = "virtio-gpu-pci",
        vramMb: Int = 0,
        enable3dAcceleration: Boolean = true,
        nicModel: String = "virtio-net-pci",
        storageController: String = "virtio-blk",
        usbController: String = "qemu-xhci",
        hidDeviceMode: String = "VIRTIO_AND_USB",
        cpuModel: String = "AUTO_FAST",
        nativeSpeedMode: Boolean = true,
        tpm2Enabled: Boolean = false,
        l2CacheSizeMb: Int = 0,
        displayRenderScale: Float = 1.0f,
        useUnixSocketVnc: Boolean = true,
        autoWarmResumeEnabled: Boolean = true,
        micPassthroughEnabled: Boolean = false,
        dxvkHudEnabled: Boolean = false,
        fexTsoMode: String = "FAST",
        wineEsyncEnabled: Boolean = true,
        dexDisplayWidth: Int = 1920,
        dexDisplayHeight: Int = 1080,
        externalControllerMode: Boolean = false,
        fastRdpMode: Boolean = false,
        headlessNoVnc: Boolean = false,
        legacyXpAcpiMode: Boolean = false,
        disableAcpi: Boolean = false,
        unattendedIsoPath: String? = null,
        customDriverIso: PickedSafFile? = null,
        rememberCustomDriverDefault: Boolean = true,
        highPriorityEmulation: Boolean = false,
        preLaunchRamBoostEnabled: Boolean = true,
        customCliFlags: String,
        launchImmediately: Boolean
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val resolvedCustomDriver: Pair<String?, String?> = if (customDriverIso != null) {
                val uriStr = customDriverIso.uriString
                val cachedFile = if (uriStr.startsWith("content://")) {
                    VmDriverManager.importCustomDriverIso(
                        context = getApplication<Application>(),
                        safUri = Uri.parse(uriStr),
                        displayName = customDriverIso.displayName,
                        setAsVmvgaDefault = rememberCustomDriverDefault
                    )
                } else {
                    val f = File(uriStr)
                    if (f.exists() && rememberCustomDriverDefault) {
                        VmDriverManager.setGlobalDefaultCustomDriverIso(getApplication<Application>(), f)
                    }
                    f.takeIf { it.exists() }
                }
                if (cachedFile != null) {
                    cachedFile.absolutePath to cachedFile.name
                } else {
                    uriStr to customDriverIso.displayName
                }
            } else {
                null to null
            }
            val entity = VirtualMachineEntity(
                name = name.trim().ifBlank { "$osFamily ($engineType / $architecture)" },
                osFamily = osFamily,
                engineType = engineType,
                architecture = architecture,
                cpuCores = cpuCores,
                ramLimitMb = ramLimitMb,
                primaryImageUri = primaryImage.uriString,
                primaryImageName = primaryImage.displayName,
                primaryImageFormat = primaryImage.format,
                primaryImageSizeBytes = primaryImage.sizeBytes,
                driverIsoUri = driverIso?.uriString,
                driverIsoName = driverIso?.displayName,
                uefiBiosUri = uefiBios?.uriString,
                uefiBiosName = uefiBios?.displayName,
                useKvmIfAvailable = useKvm,
                displayBackend = displayBackend,
                displayPort = displayPort,
                targetGuestRefreshRateHz = com.ruralerides.snapvm.engine.SnapQgeDisplayClient.normalizeRefreshRateHz(targetGuestRefreshRateHz),
                virglOpenGlEs = vgaCard !in setOf(
                    "qxl-vga", "qxl", "vmvga-aero-dxvk", "vmware-svga",
                    "vmware-svga-3d", "win7-aero-svga3d", "retro-3dfx-softgpu",
                    "std", "ramfb", "cirrus-vga", "ati-vga", "ati-rage128", "ati-rv100"
                ) && (virglOpenGlEs || enable3dAcceleration || gpuAccelMode == "VIRGL_OPENGL_ES" || gpuAccelMode == "VULKAN_VENUS" || gpuAccelMode == "ZINK_TURNIP"),
                turnipZinkEnabled = vgaCard !in setOf(
                    "qxl-vga", "qxl", "vmvga-aero-dxvk", "vmware-svga",
                    "vmware-svga-3d", "win7-aero-svga3d", "retro-3dfx-softgpu",
                    "std", "ramfb", "cirrus-vga", "ati-vga", "ati-rage128", "ati-rv100"
                ) && (turnipZinkEnabled || gpuAccelMode == "ZINK_TURNIP"),
                vGpuEnabled = vGpuEnabled,
                gpuAccelMode = gpuAccelMode,
                vulkanIcdMode = vulkanIcdMode,
                displayResolution = displayResolution,
                audioBackend = audioBackend,
                audioDevice = audioDevice,
                ethernetEnabled = ethernetEnabled,
                portForwardRules = portForwardRules,
                sharedFolderUri = sharedFolderUri,
                sharedFolderName = sharedFolderName,
                sharedFolderMode = sharedFolderMode,
                bootloaderMode = bootloaderMode,
                bootOrder = bootOrder,
                bootMenuEnabled = bootMenuEnabled,
                biosFirmwareOption = biosFirmwareOption,
                kernelUri = kernelFile?.uriString,
                kernelName = kernelFile?.displayName,
                initrdUri = initrdFile?.uriString,
                initrdName = initrdFile?.displayName,
                dtbUri = dtbFile?.uriString,
                dtbName = dtbFile?.displayName,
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
                vramMb = vramMb,
                enable3dAcceleration = enable3dAcceleration,
                nicModel = nicModel,
                storageController = storageController,
                usbController = usbController,
                hidDeviceMode = hidDeviceMode,
                cpuModel = cpuModel,
                nativeSpeedMode = nativeSpeedMode,
                tpm2Enabled = tpm2Enabled,
                l2CacheSizeMb = l2CacheSizeMb,
                displayRenderScale = displayRenderScale,
                useUnixSocketVnc = useUnixSocketVnc,
                autoWarmResumeEnabled = autoWarmResumeEnabled,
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
                customDriverIsoUri = resolvedCustomDriver.first,
                customDriverIsoName = resolvedCustomDriver.second,
                highPriorityEmulation = highPriorityEmulation,
                customCliFlags = customCliFlags
            )
            val insertedId = repository.insertVm(entity).toInt()
            com.ruralerides.snapvm.engine.VmRuntimeTunerStore.setPreLaunchRamBoost(
                getApplication(),
                insertedId,
                preLaunchRamBoostEnabled
            )
            val savedVm = entity.copy(id = insertedId)
            runCatching {
                QemuVmBundleManager.writeManifestAtomic(getApplication<Application>().filesDir, savedVm)
            }
            _statusBanner.value = "Saved VM '${savedVm.name}' (${savedVm.cpuModel} • ${savedVm.vgaCard})"
            if (launchImmediately) {
                launchVm(savedVm)
            }
        }
    }

    fun updateVm(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateVm(vm)
            runCatching {
                QemuVmBundleManager.writeManifestAtomic(getApplication<Application>().filesDir, vm)
            }
            _statusBanner.value = "Updated '${vm.name}'"
        }
    }

    fun cloneVm(vm: VirtualMachineEntity, linkedClone: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val baseFileName = vm.primaryImageName.substringBeforeLast('.').ifBlank { "vm_disk" }
            val stamp = (System.currentTimeMillis() / 1000L) % 100000L
            val targetName = "${baseFileName}_${if (linkedClone) "linked" else "clone"}_$stamp"
            val srcUri = vm.primaryImageUri
            val localFile = srcUri.takeIf { it.isNotBlank() && !it.startsWith("content://") }?.let { java.io.File(it) }
            var newImageUri = srcUri
            var newImageName = vm.primaryImageName
            var newImageFormat = vm.primaryImageFormat
            var cloneNote = "config clone"

            if (localFile != null && localFile.exists() && localFile.isFile) {
                val (ok, createdResult) = if (linkedClone) {
                    diskCreator.createLinkedCloneDisk(
                        baseDiskPath = localFile.absolutePath,
                        newDiskName = targetName
                    )
                } else {
                    diskCreator.cloneStandaloneDisk(
                        baseDiskPath = localFile.absolutePath,
                        newDiskName = targetName
                    )
                }
                if (ok && createdResult != null) {
                    val clonedFile = createdResult.file
                    newImageUri = clonedFile.absolutePath
                    newImageName = clonedFile.name
                    newImageFormat = createdResult.info.detectedFormat.ifBlank { "QCOW2" }
                    cloneNote = if (linkedClone) "linked QCOW2 clone" else "full independent QCOW2 clone"
                    refreshCreatedLocalDisks()
                } else {
                    processManager.appendLog("SYSTEM", "[CLONE] Disk clone fallback (using source disk reference)")
                }
            }

            val cloned = vm.copy(
                id = 0,
                name = "${vm.name} (${if (linkedClone) "Linked" else "Clone"})",
                primaryImageUri = newImageUri,
                primaryImageName = newImageName,
                primaryImageFormat = newImageFormat,
                warmBootSnapshotTag = "",
                displayPort = (vm.displayPort + 1).coerceAtMost(65535),
                createdAt = System.currentTimeMillis()
            )
            val insertedCloneId = repository.insertVm(cloned).toInt()
            runCatching {
                QemuVmBundleManager.cloneBundleArtifacts(
                    filesDir = getApplication<Application>().filesDir,
                    sourceVmId = vm.id,
                    destVm = cloned.copy(id = insertedCloneId)
                )
            }
            _statusBanner.value = "Cloned '${vm.name}' -> '${cloned.name}' ($cloneNote, port :${cloned.displayPort})"
        }
    }

    fun applyNativeSpeedBoost(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val isArm64 = vm.architecture == QemuCommandBuilder.ARCH_AARCH64
            val isWin = vm.osFamily.equals("Windows", ignoreCase = true)
            val optimalCores = if (preFlightStatus.value.kvmAccessible) {
                _hostSpecs.value.cpuCoreCount.coerceIn(2, 6)
            } else {
                ProcTelemetryReader.recommendedTcgCores()
            }
            val isLinuxArm64 = isArm64 && !isWin
            val boosted = vm.copy(
                cpuCores = optimalCores,
                nativeSpeedMode = true,
                performancePreset = "TURBO_MAX",
                tcgTbSizeMb = 1024,
                diskCacheMode = "writeback",
                diskAioMode = "threads",
                ioThreadEnabled = true,
                virtioMultiQueue = true,
                virtioRngEnabled = true,
                virtioBalloonEnabled = false,
                fastTrimDiscard = true,
                ramPreallocEnabled = false,
                pinPerformanceCores = true,
                noHpetOnX86 = true,
                hyperVEnlightenments = true,
                enable3dAcceleration = false,
                virglOpenGlEs = false,
                gpuAccelMode = "VIRTIO_2D",
                usbController = if (isLinuxArm64) "none" else vm.usbController,
                hidDeviceMode = if (isLinuxArm64) "VIRTIO_ONLY" else vm.hidDeviceMode,
                cpuModel = when {
                    isArm64 && isWin && vm.cpuModel == "AUTO_FAST" -> "SNAPDRAGON_X2_ELITE"
                    isLinuxArm64 && (vm.cpuModel == "AUTO_FAST" || vm.cpuModel == "max" || vm.cpuModel.isBlank()) -> "cortex-a76"
                    vm.cpuModel.isBlank() -> "AUTO_FAST"
                    else -> vm.cpuModel
                },
                cpuExtraFlags = if (isArm64) "pmu=off" else "+topoext,+invtsc"
            )
            repository.updateVm(boosted)
            val accelLabel = if (preFlightStatus.value.kvmAccessible) "KVM Bare-Metal" else "Cortex-A76 Fast-TCG (1024MB TB, pmu=off)"
            _statusBanner.value = "Native Speed Boost applied to '${vm.name}' (${optimalCores} Big-Core vCPUs • $accelLabel)"
        }
    }

    fun enableAero3dAccelerator(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val isArm64 = vm.architecture == QemuCommandBuilder.ARCH_AARCH64
            val aeroCard = if (isArm64) "virtio-gpu-gl-pci" else "win7-aero-virgl"
            val updated = vm.copy(
                enable3dAcceleration = true,
                virglOpenGlEs = true,
                turnipZinkEnabled = true,
                vGpuEnabled = true,
                gpuAccelMode = "VIRGL_OPENGL_ES",
                vgaCard = aeroCard,
                usbController = if (isArm64) vm.usbController else "piix3-usb-uhci",
                hidDeviceMode = "USB_TABLET_KBD",
                hyperVEnlightenments = true
            )
            repository.updateVm(updated)
            _statusBanner.value = "Enabled Real Hardware 3D ($aeroCard VirGL + viogpu3d WDDM, No Code 43) on '${vm.name}'"
        }
    }

    fun deleteVm(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            if (processManager.activeVmId.value == vm.id) {
                vncClient.disconnect()
                processManager.stopActiveVm()
            }
            if (wineProcessManager.activeWineContainerId.value == vm.id) {
                wineProcessManager.stopActiveContainer(force = true) {}
            }
            repository.deleteVmById(vm.id)
            runCatching {
                val appFilesDir = getApplication<Application>().filesDir
                val nvramFile = java.io.File(appFilesDir, "firmware/nvram/vm_${vm.id}_vars.fd")
                if (nvramFile.exists() && !java.nio.file.Files.isSymbolicLink(nvramFile.toPath())) {
                    nvramFile.delete()
                }
                val unattendIso = java.io.File(appFilesDir, "unattend/vm_${vm.id}_autounattend.iso")
                if (unattendIso.exists() && !java.nio.file.Files.isSymbolicLink(unattendIso.toPath())) {
                    unattendIso.delete()
                }
                QemuVmBundleManager.deleteBundle(appFilesDir, vm.id)
            }
            _statusBanner.value = "Deleted '${vm.name}'"
        }
    }

    fun autoOptimizeVm(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val optimized = VmBootHealthAdvisor.applyAutoOptimize(
                vm = vm,
                hostSpecs = _hostSpecs.value,
                preFlight = preFlightStatus.value
            )
            repository.updateVm(optimized)
            _statusBanner.value = "Auto-Optimized '${vm.name}' (${optimized.architecture} • ${optimized.vgaCard} • ${optimized.ramLimitMb} MB RAM)"
        }
    }

    fun boostAllVmsToMaxSpeed() {
        viewModelScope.launch(Dispatchers.IO) {
            val vms = virtualMachines.value
            val specs = _hostSpecs.value
            val kvm = preFlightStatus.value.kvmAccessible
            _globalSpeedProfile.value = "TURBO_MAX"
            _globalTcgTbSizeMb.value = 1024
            _globalDiskCacheMode.value = "writeback"
            _globalDiskAioMode.value = "threads"
            _globalIoThreadEnabled.value = true
            _globalPinPerformanceCores.value = true
            _globalFastTrimDiscard.value = true
            _globalSpeedOverrideEnabled.value = true
            prefs.edit()
                .putBoolean("global_speed_override_enabled", true)
                .putString("global_speed_profile", "TURBO_MAX")
                .putInt("global_tcg_tb_size_mb", 1024)
                .putString("global_disk_cache_mode", "writeback")
                .putString("global_disk_aio_mode", "threads")
                .putBoolean("global_iothread_enabled", true)
                .putBoolean("global_pin_perf_cores", true)
                .putBoolean("global_fast_trim_discard", true)
                .apply()

            vms.forEach { vm ->
                val boosted = applyGlobalSpeedOverrides(
                    vm = vm,
                    profileId = "TURBO_MAX",
                    tbSizeMb = 1024,
                    diskCacheMode = "writeback",
                    diskAioMode = "threads",
                    ioThreadEnabled = true,
                    pinPerformanceCores = true,
                    fastTrimDiscard = true,
                    ramPreallocEnabled = _globalRamPreallocEnabled.value,
                    hostSpecs = specs,
                    kvmAccessible = kvm
                )
                repository.updateVm(boosted)
            }
            vncClient.setTargetFps(60)
            vncClient.setTurboVideoMode(true)
            prefs.edit().putInt("default_target_fps", 60).putBoolean("default_turbo_video", true).apply()
            _statusBanner.value = "Boosted ${vms.size} VM(s) to Turbo Max (1024 MB TB, Big-Core Pin, Fast I/O)"
        }
    }

    fun autoFixAllVms() {
        viewModelScope.launch(Dispatchers.IO) {
            val vms = virtualMachines.value
            val specs = _hostSpecs.value
            val pf = preFlightStatus.value
            var tunedCount = 0
            vms.forEach { vm ->
                val report = VmBootHealthAdvisor.auditVm(vm, specs, pf)
                if (report.canAutoOptimize) {
                    val optimized = VmBootHealthAdvisor.applyAutoOptimize(vm, specs, pf)
                    repository.updateVm(optimized)
                    tunedCount++
                }
            }
            _statusBanner.value = if (tunedCount > 0) {
                "Auto-tuned $tunedCount VM(s) across your fleet"
            } else {
                "All ${vms.size} saved VM(s) already report Optimal health"
            }
        }
    }

    fun launchVm(
        vm: VirtualMachineEntity,
        bypassWarmBoot: Boolean = false,
        sandboxSnapshotMode: Boolean = false,
        luksPassphrase: String? = null,
        skipAutoDownloadCheck: Boolean = false,
        safe2dBoot: Boolean = false
    ) {
        val repairedVm = com.ruralerides.snapvm.engine.EngineModeRouter.repairLegacyVmEntity(vm)
        val normalizedVm = when {
            repairedVm.engineType in setOf(VirtualizationEngineType.AVF_FERROCHROME, VirtualizationEngineType.AVF_CROSVM, VirtualizationEngineType.GUNYAH) &&
                !repairedVm.architecture.equals(QemuCommandBuilder.ARCH_AARCH64, ignoreCase = true) -> {
                repairedVm.copy(engineType = VirtualizationEngineType.QEMU)
            }
            else -> repairedVm
        }
        if (normalizedVm != vm) {
            viewModelScope.launch(Dispatchers.IO) {
                repository.updateVm(normalizedVm)
            }
        }
        val preResolvedEngineMode = com.ruralerides.snapvm.engine.EngineModeRouter.resolve(normalizedVm)
        val isWineLaunchTarget = preResolvedEngineMode == com.ruralerides.snapvm.engine.EngineMode.WINE_CONTAINER
        if (isWineLaunchTarget) {
            val app = getApplication<Application>()
            val isBionicSysrootReady = WinlatorSysrootProvisioner.isBionicArm64SysrootInstalled(app.filesDir)
            if (!isBionicSysrootReady) {
                _statusBanner.value = "Android Bionic ARM64 Sysroot is required before launching Wine. Install it in Wine → Binaries."
                return
            }
            if (!skipAutoDownloadCheck) {
                val isWineReady = Box64WineRootfsHelper.isWineRuntimeReady(app)
                if (!isWineReady) {
                    autoProvisionMissingWineFilesAndLaunch(
                        vm = normalizedVm,
                        isWineReady = isWineReady,
                        bypassWarmBoot = bypassWarmBoot,
                        sandboxSnapshotMode = sandboxSnapshotMode,
                        luksPassphrase = luksPassphrase
                    )
                    return
                }
            }
        }
        val tier = VmPerformanceTier.fromVm(normalizedVm)
        val vmDefaultFps = com.ruralerides.snapvm.engine.SnapQgeDisplayClient.normalizeRefreshRateHz(
            normalizedVm.targetGuestRefreshRateHz
        )
        val launchTunerCfg = com.ruralerides.snapvm.engine.VmRuntimeTunerStore.load(
            context = getApplication(),
            vmId = normalizedVm.id,
            fallbackRefreshHz = vmDefaultFps
        )
        val savedGlobalDefaultFps = if (prefs.contains("default_target_fps")) {
            prefs.getInt("default_target_fps", vmDefaultFps).coerceIn(30, 144)
        } else {
            null
        }
        val effectiveFps = com.ruralerides.snapvm.engine.SnapQgeDisplayClient.resolveLaunchRefreshRateHz(
            savedGlobalDefaultFps = savedGlobalDefaultFps,
            vmTargetRefreshHz = vmDefaultFps,
            tunerRefreshHz = launchTunerCfg.refreshRateHz,
            refreshHzExplicit = launchTunerCfg.refreshHzExplicit
        )
        val effectiveTurboVideo = if (prefs.contains("default_turbo_video")) {
            prefs.getBoolean("default_turbo_video", tier.rgb565Turbo)
        } else {
            tier.rgb565Turbo
        }
        val speedTarget = if (_globalSpeedOverrideEnabled.value) {
            applyGlobalSpeedOverrides(
                vm = normalizedVm,
                profileId = _globalSpeedProfile.value,
                tbSizeMb = _globalTcgTbSizeMb.value,
                diskCacheMode = _globalDiskCacheMode.value,
                diskAioMode = _globalDiskAioMode.value,
                ioThreadEnabled = _globalIoThreadEnabled.value,
                pinPerformanceCores = _globalPinPerformanceCores.value,
                fastTrimDiscard = _globalFastTrimDiscard.value,
                ramPreallocEnabled = _globalRamPreallocEnabled.value,
                hostSpecs = _hostSpecs.value,
                kvmAccessible = preFlightStatus.value.kvmAccessible
            )
        } else {
            normalizedVm
        }
        val thermalStatus = _thermalThrottleStatus.value
        val launchNowMs = System.currentTimeMillis()
        val launchTarget = ThermalThrottleGovernor.applyLaunchThermalOverride(
            vm = speedTarget,
            status = thermalStatus,
            nowMs = launchNowMs,
            viewModelCreatedAtMs = viewModelCreatedAtMs
        )
        val launchThrottledForBoot = launchTarget != speedTarget
        val launchFps = if (launchThrottledForBoot && thermalStatus.actionMode != ThermalThrottleAction.REDUCE_VCPU_ONLY) {
            _preThrottleTargetFps = effectiveFps
            ThermalThrottleGovernor.computeThrottledTargetFps(effectiveFps, _thermalThrottledFps.value)
        } else {
            effectiveFps
        }
        if (launchThrottledForBoot) {
            processManager.appendLog(
                "SYSTEM",
                "[THERMAL-LAUNCH] Eco Guard adjusted '${launchTarget.name}' at boot: vCPUs ${speedTarget.cpuCores}->${launchTarget.cpuCores}, tb=${launchTarget.tcgTbSizeMb}MB, nativeSpeed=${launchTarget.nativeSpeedMode} (${thermalStatus.triggerReason ?: "thermal"})"
            )
        }
        _activeSlotIndex.value = 0
        _activeMonitorIndex.value = 0
        if (_hapticsEnabled.value) {
            tactileHaptics.performVmBootPulse()
        }
        val resolvedEngineMode = com.ruralerides.snapvm.engine.EngineModeRouter.resolve(launchTarget)
        if (resolvedEngineMode == com.ruralerides.snapvm.engine.EngineMode.WINE_CONTAINER) {
            wineButtonMask = 0
            vncClient.disconnect()
            wineProcessManager.setAudioMuted(_startVmsMuted.value)
            if (!wineProcessManager.isLaunchInFlight(launchTarget.id)) {
                wineProcessManager.launchContainer(
                    vm = launchTarget,
                    sandboxSnapshotMode = sandboxSnapshotMode
                )
            }
            _workspaceMode.value = SnapVmWorkspaceMode.WINE_CONTAINERS
            _selectedWineVmId.value = launchTarget.id
            _wineTab.value = WineWorkspaceTab.VIEWER
            _isImmersiveFullscreen.value = _autoFullscreenOnLaunch.value
            if (sandboxSnapshotMode) {
                _statusBanner.value = "Disposable Wine Sandbox active for '${launchTarget.name}' — changes isolated"
            }
            viewModelScope.launch(Dispatchers.IO) {
                SnapVmPinnedWidget.refreshAll(getApplication())
            }
            return
        }

        vncClient.setTargetFps(launchFps)
        vncClient.setTurboVideoMode(effectiveTurboVideo)
        vncClient.setRenderScale(launchTarget.displayRenderScale)
        processManager.setAudioMuted(_startVmsMuted.value)
        processManager.launchVm(
            vm = launchTarget,
            bypassWarmBoot = bypassWarmBoot || safe2dBoot,
            sandboxSnapshotMode = sandboxSnapshotMode,
            luksPassphrase = luksPassphrase,
            safe2dBoot = safe2dBoot
        )
        _workspaceMode.value = SnapVmWorkspaceMode.VIRTUAL_MACHINES
        _selectedTab.value = AppTab.DISPLAY_CONSOLE
        _isImmersiveFullscreen.value = _autoFullscreenOnLaunch.value
        when {
            safe2dBoot ->
                _statusBanner.value = "Safe 2D Boot (-vga std) active for '${launchTarget.name}' — saved 3D config & disk untouched"
            sandboxSnapshotMode ->
                _statusBanner.value = "Sandbox Boot (-snapshot): changes to '${launchTarget.name}' will not be saved"
            launchTarget.headlessNoVnc ->
                _statusBanner.value = "Headless Fast RDP active — connect Android RDP client to 127.0.0.1:${QemuCommandBuilder.rdpHostPortForDisplayPort(launchTarget.displayPort)}"
            launchTarget.fastRdpMode ->
                _statusBanner.value = "Fast RDP Mode active on 127.0.0.1:${QemuCommandBuilder.rdpHostPortForDisplayPort(launchTarget.displayPort)} + Live VNC"
            launchTarget.cpuCores < speedTarget.cpuCores || launchFps < effectiveFps ->
                _statusBanner.value = "Eco Guard boot: ${launchTarget.cpuCores} vCPU(s), $launchFps FPS (${String.format(java.util.Locale.US, "%.1f", thermalStatus.currentTempC)}°C, ${thermalStatus.batteryLevelPercent}%)"
        }
        viewModelScope.launch(Dispatchers.IO) {
            SnapVmPinnedWidget.refreshAll(getApplication())
            if (launchTarget.headlessNoVnc &&
                !launchTarget.displayBackend.equals(QemuCommandBuilder.DISPLAY_SDL_NATIVE, ignoreCase = true)
            ) {
                vncClient.disconnect()
                return@launch
            }
            // Wait until QEMU finishes preflight/AVF negotiation and sets activeVncSocketPath / RUNNING
            // before dialing VNC, so Unix-socket VNC never races and dials dead TCP 127.0.0.1:5900.
            var waitedMs = 0L
            while (waitedMs < 15_000L) {
                val curState = processManager.processState.value
                val hasSocket = !processManager.activeVncSocketPath.value.isNullOrBlank()
                if (curState == QemuProcessState.ERROR || curState == QemuProcessState.STOPPED) {
                    return@launch
                }
                if (curState == QemuProcessState.RUNNING || hasSocket) {
                    break
                }
                delay(80L)
                waitedMs += 80L
            }
            val state = processManager.processState.value
            val qgeActive = !safe2dBoot &&
                launchTarget.displayBackend.equals(QemuCommandBuilder.DISPLAY_QGE, ignoreCase = true) &&
                processManager.activeQgeDisplayClient.value != null &&
                processManager.qgeFallbackEvent.value.isNullOrBlank()
            if (!qgeActive &&
                state != QemuProcessState.ERROR &&
                state != QemuProcessState.STOPPED
            ) {
                val unixSockPath = processManager.activeVncSocketPath.value
                if (!unixSockPath.isNullOrBlank()) {
                    vncClient.connectUnix(
                        socketPath = unixSockPath,
                        fallbackHost = "127.0.0.1",
                        fallbackPort = launchTarget.displayPort,
                        retryDurationMs = 15000L
                    )
                } else if (state == QemuProcessState.RUNNING) {
                    vncClient.connect("127.0.0.1", launchTarget.displayPort, retryDurationMs = 15000L)
                }
            }
        }
    }

    fun stopActiveVm(force: Boolean = false) {
        val isShuttingDown = processManager.isShuttingDownCleanly.value
        if (isShuttingDown || force) {
            vncClient.disconnect()
            processManager.stopActiveVm(force = true) { msg ->
                _statusBanner.value = msg
            }
            _isImmersiveFullscreen.value = false
            if (_selectedTab.value == AppTab.DISPLAY_CONSOLE) {
                _selectedTab.value = AppTab.MACHINES
            }
        } else {
            processManager.stopActiveVm(force = false) { msg ->
                _statusBanner.value = msg
            }
        }
    }

    fun pauseActiveVmViaQmp() {
        processManager.pauseActiveVmViaQmp { res ->
            _statusBanner.value = res.message
        }
    }

    fun resumeActiveVmViaQmp() {
        processManager.resumeActiveVmViaQmp { res ->
            _statusBanner.value = res.message
        }
    }

    fun resetActiveVmViaQmp() {
        processManager.resetActiveVmViaQmp { res ->
            _statusBanner.value = res.message
        }
    }

    fun acpiPowerdownViaQmp() {
        processManager.acpiPowerdownViaQmp { res ->
            _statusBanner.value = res.message
        }
    }

    fun hotSwapCdromIso(uri: Uri) {
        val active = virtualMachines.value.firstOrNull { it.id == activeVmId.value }
            ?: virtualMachines.value.firstOrNull()
        if (active != null) {
            mountIsoForVm(active, uri, rebootIfRunning = false)
        } else {
            safHelper.persistUriPermission(uri)
            val (name, _) = safHelper.queryUriDisplayNameAndSize(uri)
            processManager.hotSwapIsoViaQmp(uri.toString()) { res ->
                _statusBanner.value = if (res.success) "Mounted ISO '$name' — tap Reset to boot" else res.message
            }
        }
    }

    fun mountIsoForVm(vm: VirtualMachineEntity, uri: Uri, rebootIfRunning: Boolean = false) {
        safHelper.persistUriPermission(uri)
        val (name, size) = safHelper.queryUriDisplayNameAndSize(uri)
        viewModelScope.launch(Dispatchers.IO) {
            val detected = IsoOsDetector.inspectUri(getApplication(), uri, name, size)
            val baseWithIso = vm.copy(
                driverIsoUri = uri.toString(),
                driverIsoName = name,
                bootOrder = if (vm.bootOrder.startsWith("d")) vm.bootOrder else "dc"
            )
            val maxCores = _hostSpecs.value.cpuCoreCount.coerceAtLeast(2)
            val safeMaxRam = VmBootHealthAdvisor.computeSafeRamCapMb(_hostSpecs.value.totalRamMb)
            val updated = if (!detected.isDriverOrUtilityIso) {
                detected.applyToVm(baseWithIso, maxCores, safeMaxRam)
            } else {
                baseWithIso
            }
            val machineChanged = updated.architecture != vm.architecture ||
                updated.bootloaderMode != vm.bootloaderMode ||
                updated.storageController != vm.storageController ||
                updated.vgaCard != vm.vgaCard ||
                updated.cpuModel != vm.cpuModel
            repository.updateVm(updated)
            val isRunning = processManager.activeVmId.value == vm.id &&
                (processManager.processState.value == QemuProcessState.RUNNING ||
                    processManager.processState.value == QemuProcessState.PAUSED)
            val detectedPrefix = if (!detected.isDriverOrUtilityIso) {
                "Detected ${detected.displayTitle} (${detected.hardwareSummary})"
            } else {
                "Mounted '$name'"
            }
            if (isRunning) {
                if (machineChanged) {
                    _statusBanner.value = "$detectedPrefix — tap Relaunch to boot with new hardware"
                } else {
                    processManager.hotSwapIsoViaQmp(uri.toString()) { res ->
                        if (res.success) {
                            if (rebootIfRunning) {
                                processManager.resetActiveVmViaQmp {
                                    _statusBanner.value = "$detectedPrefix & rebooted VM"
                                }
                            } else {
                                _statusBanner.value = "$detectedPrefix in cdrom0 (tap Reset to boot ISO)"
                            }
                        } else {
                            _statusBanner.value = "$detectedPrefix — relaunch VM to boot it"
                        }
                    }
                }
            } else {
                _statusBanner.value = "$detectedPrefix — Boot Order: ISO First"
            }
        }
    }

    /**
     * Mounts a Device Drivers ISO disk image (`virtio-win.iso` or any custom drivers `.iso`) into
     * `cdrom0` (`scsi_cdrom0`) without forcing CD-first boot order, and live hot-mounts it via QMP
     * if the VM is currently running so the guest OS can open the CD drive and install drivers immediately.
     */
    fun mountDriversIsoForVm(vm: VirtualMachineEntity?, uri: Uri) {
        safHelper.persistUriPermission(uri)
        val (name, _) = safHelper.queryUriDisplayNameAndSize(uri)
        val targetVm = vm
            ?: virtualMachines.value.firstOrNull { it.id == activeVmId.value }
            ?: virtualMachines.value.firstOrNull()
        if (targetVm == null) {
            processManager.hotSwapIsoViaQmp(uri.toString()) { res ->
                _statusBanner.value = if (res.success) {
                    "Mounted Device Drivers ISO '$name' in CD-ROM drive"
                } else {
                    res.message
                }
            }
            return
        }
        val updated = targetVm.copy(
            driverIsoUri = uri.toString(),
            driverIsoName = name
        )
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateVm(updated)
            val isRunning = processManager.activeVmId.value == targetVm.id &&
                (processManager.processState.value == QemuProcessState.RUNNING ||
                    processManager.processState.value == QemuProcessState.PAUSED)
            if (isRunning) {
                processManager.hotSwapIsoViaQmp(uri.toString()) { res ->
                    _statusBanner.value = if (res.success) {
                        "Mounted Device Drivers ISO '$name' in cdrom0 — open CD drive in guest to install drivers"
                    } else {
                        "Attached Device Drivers ISO '$name' to '${targetVm.name}' (relaunch VM if drive was detached)"
                    }
                }
            } else {
                _statusBanner.value = "Mounted Device Drivers ISO '$name' on '${targetVm.name}' (ready in cdrom0)"
            }
        }
    }

    /**
     * Returns the globally remembered custom extracted driver ISO (cached in `files/driver_isos/`),
     * used as the optional default secondary CD-ROM (`cdrom1`) for `vmvga-aero-dxvk` VMs.
     */
    fun getGlobalDefaultCustomDriverIso(): File? =
        VmDriverManager.getGlobalDefaultCustomDriverIso(getApplication<Application>())

    /**
     * Clears the globally remembered default custom driver ISO for `vmvga-aero-dxvk` VMs.
     */
    fun clearGlobalDefaultCustomDriverIso() {
        VmDriverManager.setGlobalDefaultCustomDriverIso(getApplication<Application>(), null)
        _statusBanner.value = "Cleared global default custom driver ISO for VMVGA VMs"
    }

    /**
     * Imports a user-picked extracted driver ISO into `files/driver_isos/` via SAF so it persists
     * across VMs and optionally remembers it as the default for `vmvga-aero-dxvk` VMs.
     */
    fun importCustomDriverIsoForSheet(
        uri: Uri,
        setAsVmvgaDefault: Boolean = true,
        onReady: (PickedSafFile) -> Unit
    ) {
        safHelper.persistUriPermission(uri)
        val (name, size) = safHelper.queryUriDisplayNameAndSize(uri)
        _statusBanner.value = "Importing custom driver ISO '$name' into files/driver_isos/..."
        viewModelScope.launch(Dispatchers.IO) {
            val cachedFile = VmDriverManager.importCustomDriverIso(
                context = getApplication<Application>(),
                safUri = uri,
                displayName = name,
                setAsVmvgaDefault = setAsVmvgaDefault
            )
            if (cachedFile != null) {
                val picked = PickedSafFile(
                    uriString = cachedFile.absolutePath,
                    displayName = cachedFile.name,
                    sizeBytes = cachedFile.length().coerceAtLeast(size),
                    format = "ISO"
                )
                withContext(Dispatchers.Main) {
                    onReady(picked)
                }
                _statusBanner.value = if (setAsVmvgaDefault) {
                    "Cached custom driver ISO '${cachedFile.name}' (default for VMVGA VMs)"
                } else {
                    "Cached custom driver ISO '${cachedFile.name}' in files/driver_isos/"
                }
            } else {
                _statusBanner.value = "Failed to import custom driver ISO '$name'"
            }
        }
    }

    /**
     * Imports a user-supplied extracted driver ISO into `files/driver_isos/`, attaches it to the
     * secondary optical drive (`cdrom1` / `scsi_cdrom1`) alongside `cdrom0`, remembers it as the
     * global default for `vmvga-aero-dxvk` VMs, and live hot-swaps via QMP if the VM is running.
     */
    fun mountCustomDriverIsoForVm(
        vm: VirtualMachineEntity?,
        uri: Uri,
        setAsVmvgaDefault: Boolean = true
    ) {
        safHelper.persistUriPermission(uri)
        val (name, _) = safHelper.queryUriDisplayNameAndSize(uri)
        val targetVm = vm
            ?: virtualMachines.value.firstOrNull { it.id == activeVmId.value }
            ?: virtualMachines.value.firstOrNull()
        _statusBanner.value = "Importing custom driver ISO '$name' for cdrom1..."
        viewModelScope.launch(Dispatchers.IO) {
            val cachedFile = VmDriverManager.importCustomDriverIso(
                context = getApplication<Application>(),
                safUri = uri,
                displayName = name,
                setAsVmvgaDefault = setAsVmvgaDefault
            )
            if (cachedFile == null) {
                _statusBanner.value = "Failed to import custom driver ISO '$name'"
                return@launch
            }
            if (targetVm == null) {
                processManager.hotSwapCustomDriverIsoViaQmp(cachedFile.absolutePath) { res ->
                    _statusBanner.value = if (res.success) {
                        "Mounted custom driver ISO '${cachedFile.name}' in cdrom1"
                    } else {
                        res.message
                    }
                }
                return@launch
            }
            val updated = targetVm.copy(
                customDriverIsoUri = cachedFile.absolutePath,
                customDriverIsoName = cachedFile.name
            )
            repository.updateVm(updated)
            val isRunning = processManager.activeVmId.value == targetVm.id &&
                (processManager.processState.value == QemuProcessState.RUNNING ||
                    processManager.processState.value == QemuProcessState.PAUSED)
            if (isRunning) {
                processManager.hotSwapCustomDriverIsoViaQmp(cachedFile.absolutePath) { res ->
                    _statusBanner.value = if (res.success) {
                        "Hot-swapped '${cachedFile.name}' into cdrom1 (secondary driver drive)"
                    } else {
                        "Attached '${cachedFile.name}' to cdrom1 on '${targetVm.name}' (relaunch VM to expose second optical drive)"
                    }
                }
            } else {
                _statusBanner.value = "Attached custom driver ISO '${cachedFile.name}' to cdrom1 on '${targetVm.name}'"
            }
        }
    }

    /**
     * Ejects the custom extracted driver ISO from the secondary optical drive (`cdrom1`).
     */
    fun ejectCustomDriverIsoForVm(vm: VirtualMachineEntity?) {
        val targetVm = vm
            ?: virtualMachines.value.firstOrNull { it.id == activeVmId.value }
            ?: virtualMachines.value.firstOrNull()
        if (targetVm == null) {
            processManager.ejectCustomDriverIsoViaQmp { res ->
                _statusBanner.value = res.message
            }
            return
        }
        val updated = targetVm.copy(customDriverIsoUri = null, customDriverIsoName = null)
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateVm(updated)
            val isRunning = processManager.activeVmId.value == targetVm.id &&
                (processManager.processState.value == QemuProcessState.RUNNING ||
                    processManager.processState.value == QemuProcessState.PAUSED)
            if (isRunning) {
                processManager.ejectCustomDriverIsoViaQmp { res ->
                    _statusBanner.value = res.message
                }
            } else {
                _statusBanner.value = "Ejected custom driver ISO from cdrom1 on '${targetVm.name}'"
            }
        }
    }

    /**
     * One-tap mounts the official VirtIO WHQL Device Drivers ISO (`virtio-win.iso`) onto the target VM
     * (or downloads and auto-mounts it if not yet downloaded).
     */
    fun mountVirtioDriversIsoForVm(
        vm: VirtualMachineEntity? = null,
        onPickedForSheet: ((PickedSafFile) -> Unit)? = null
    ) {
        val targetVm = vm
            ?: virtualMachines.value.firstOrNull { it.id == activeVmId.value }
            ?: virtualMachines.value.firstOrNull()

        fun applyReadyDriverFile(picked: PickedSafFile) {
            onPickedForSheet?.invoke(picked)
            if (targetVm != null) {
                val updated = targetVm.copy(
                    driverIsoUri = picked.uriString,
                    driverIsoName = picked.displayName
                )
                viewModelScope.launch(Dispatchers.IO) {
                    repository.updateVm(updated)
                    val isRunning = processManager.activeVmId.value == targetVm.id &&
                        (processManager.processState.value == QemuProcessState.RUNNING ||
                            processManager.processState.value == QemuProcessState.PAUSED)
                    if (isRunning) {
                        processManager.hotSwapIsoViaQmp(picked.uriString) { res ->
                            _statusBanner.value = if (res.success) {
                                "Mounted VirtIO Device Drivers ISO ('${picked.displayName}') in CD-ROM drive — install drivers in guest"
                            } else {
                                "Attached VirtIO Drivers ISO ('${picked.displayName}') to '${targetVm.name}'"
                            }
                        }
                    } else {
                        _statusBanner.value = "Mounted VirtIO Device Drivers ISO ('${picked.displayName}') on '${targetVm.name}'"
                    }
                }
            } else {
                _statusBanner.value = "Attached VirtIO Device Drivers ISO ('${picked.displayName}')"
            }
        }

        val readyVirtio = getVerifiedAssetAsPickedFile(VmAssetId.VIRTIO_WIN_DRIVER_ISO)
        if (readyVirtio != null) {
            applyReadyDriverFile(readyVirtio)
            return
        }

        _statusBanner.value = "Downloading VirtIO Device Drivers ISO (virtio-win.iso) — will auto-mount when ready..."
        assetDownloadManager.downloadAsset(VmAssetId.VIRTIO_WIN_DRIVER_ISO) { result ->
            if (result.isReadyForVm) {
                val downloaded = PickedSafFile(
                    uriString = result.localFilePath,
                    displayName = VmAssetId.VIRTIO_WIN_DRIVER_ISO.fileName,
                    format = "ISO",
                    sizeBytes = result.downloadedBytes
                )
                applyReadyDriverFile(downloaded)
            } else if (result.errorMessage != null) {
                _statusBanner.value = "VirtIO Drivers ISO download failed: ${result.errorMessage}"
            }
        }
    }

    /**
     * Checks deterministically whether `SnapDrivers.iso` is available on disk across
     * `filesDir`, `snapdrivers`, `saf_cache`, `snap_shared_fabric`, or `qemu-share` assets.
     */
    fun isSnapDriversIsoReady(): Boolean =
        QemuFirmwareManager.resolveSnapDriversIso(getApplication(), extractAssetsIfMissing = false) != null

    /**
     * One-tap mounts the resolved `SnapDrivers.iso` onto the secondary CD-ROM drive (`cdrom1`).
     * Always surfaces a clear non-fatal status banner (never a silent no-op).
     */
    fun mountSnapDriversIsoForVm(vm: VirtualMachineEntity? = null) {
        val targetVm = vm
            ?: virtualMachines.value.firstOrNull { it.id == activeVmId.value }
            ?: virtualMachines.value.firstOrNull()
        viewModelScope.launch(Dispatchers.IO) {
            val resolved = QemuFirmwareManager.resolveSnapDriversIso(
                getApplication(),
                extractAssetsIfMissing = true
            )
            if (resolved == null) {
                _statusBanner.value = "SnapDrivers.iso not found (checked filesDir, snapdrivers, saf_cache, snap_shared_fabric, qemu-share). Build or import SnapDrivers.iso first."
                return@launch
            }
            val sizeKb = (resolved.sizeBytes / 1024L).coerceAtLeast(1L)
            if (targetVm == null) {
                _statusBanner.value = "SnapDrivers.iso is ready (${sizeKb} KB, ${resolved.sourceLabel}), but no VM is selected."
                return@launch
            }
            val updated = targetVm.copy(
                customDriverIsoUri = resolved.file.absolutePath,
                customDriverIsoName = QemuFirmwareManager.SNAP_DRIVERS_ISO_FILENAME
            )
            repository.updateVm(updated)
            val isRunning = processManager.activeVmId.value == targetVm.id &&
                (processManager.processState.value == QemuProcessState.RUNNING ||
                    processManager.processState.value == QemuProcessState.PAUSED)
            if (isRunning) {
                processManager.hotSwapCustomDriverIsoViaQmp(resolved.file.absolutePath) { res ->
                    _statusBanner.value = if (res.success) {
                        "Mounted SnapDrivers.iso (${sizeKb} KB, ${resolved.sourceLabel}) on cdrom1"
                    } else {
                        "Saved SnapDrivers.iso (${resolved.sourceLabel}) for cdrom1 — live QMP swap unavailable (${res.message}); relaunch VM to attach."
                    }
                }
            } else {
                _statusBanner.value = "Attached SnapDrivers.iso (${sizeKb} KB, ${resolved.sourceLabel}) to cdrom1 on '${targetVm.name}'"
            }
        }
    }

    fun refreshDriversForVm(vmId: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            driverManager.refreshStateForVm(vmId)
        }
    }

    fun getRecommendedDriverIdsForVm(vm: VirtualMachineEntity): Set<VmDriverPackageId> =
        driverManager.recommendedDriverIdsForVm(vm)

    private fun attachPackagedDriverIsoToVm(vm: VirtualMachineEntity, isoFile: java.io.File, bannerText: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val latestVm = virtualMachines.value.firstOrNull { it.id == vm.id } ?: vm
            val updated = latestVm.copy(
                driverIsoUri = isoFile.absolutePath,
                driverIsoName = isoFile.name
            )
            repository.updateVm(updated)
            val isRunning = processManager.activeVmId.value == latestVm.id &&
                (processManager.processState.value == QemuProcessState.RUNNING ||
                    processManager.processState.value == QemuProcessState.PAUSED)
            if (isRunning) {
                processManager.hotSwapIsoViaQmp(isoFile.absolutePath) { res ->
                    _statusBanner.value = if (res.success) {
                        "$bannerText • Hot-swapped into live CD-ROM!"
                    } else {
                        bannerText
                    }
                }
            } else {
                _statusBanner.value = bannerText
            }
        }
    }

    fun downloadAndAutoPackageVmDriver(vm: VirtualMachineEntity, driverId: VmDriverPackageId) {
        _statusBanner.value = "Downloading '${driverId.title}' for '${vm.name}'..."
        driverManager.downloadAndAutoPackageDriver(vm, driverId) { isoFile, summary ->
            attachPackagedDriverIsoToVm(vm, isoFile, summary)
        }
    }

    /**
     * 1-tap downloads the official signed Red Hat QXL display driver for the active Windows VM
     * (`qxl_w7_x64.zip` ~150 KB on Win7 x64, `qxl_w7_x86.zip` ~140 KB on 32-bit, or `qxl-wddm-dod-0.21.exe`
     * on Win8/10/11), auto-extracts `qxl.inf` + `qxl.sys` + `qxldd.dll` onto the CD root with an
     * auto-elevating `Install_Drivers.bat` (`pnputil -i -a`), and live hot-mounts the ISO via QMP.
     */
    fun mountQuickQxlDriverIsoForVm(vm: VirtualMachineEntity? = null) {
        val targetVm = vm
            ?: virtualMachines.value.firstOrNull { it.id == activeVmId.value }
            ?: virtualMachines.value.firstOrNull()
        if (targetVm == null) {
            _statusBanner.value = "Select a Windows VM first to mount the QXL Display Driver ISO"
            return
        }
        val pkg = driverManager.quickQxlDriverPackageForVm(targetVm)
        _statusBanner.value = "Downloading '${pkg.title}' (${pkg.approxSizeLabel}) & building QXL Driver ISO..."
        driverManager.downloadAndAutoPackageDriver(targetVm, pkg) { isoFile, summary ->
            attachPackagedDriverIsoToVm(
                targetVm,
                isoFile,
                "$summary — Open CD Drive in Windows and run Install_Drivers.bat to install Red Hat QXL!"
            )
        }
    }

    fun cancelVmDriverDownload(vmId: Int, driverId: VmDriverPackageId) {
        driverManager.cancelDownload(vmId, driverId)
    }

    fun repackageAndMountVmDriverIso(vm: VirtualMachineEntity) {
        driverManager.repackageAllForVm(vm) { isoFile, msg ->
            if (isoFile != null) {
                attachPackagedDriverIsoToVm(vm, isoFile, msg)
            } else {
                _statusBanner.value = msg
            }
        }
    }

    fun downloadCustomDriverUrlForVm(vm: VirtualMachineEntity, rawUrl: String) {
        _statusBanner.value = "Downloading custom driver URL & packaging ISO..."
        driverManager.downloadCustomUrlAndPackage(vm, rawUrl) { isoFile, msg ->
            if (isoFile != null) {
                attachPackagedDriverIsoToVm(vm, isoFile, msg)
            } else {
                _statusBanner.value = msg
            }
        }
    }

    fun refreshSoftwareForVm(vmId: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            softwareManager.refreshVmSoftware(vmId)
            val vm = virtualMachines.value.firstOrNull { it.id == vmId } ?: return@launch
            if (WineContainerConfigStore.isWineEnvironment(vm)) {
                val appCtx = getApplication<Application>()
                val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
                val wineCfg = runCatching { WineContainerConfigStore.loadOrCreate(appCtx, vm) }.getOrNull()
                WineContainerConfigStore.ensureWineDosDevices(appCtx.filesDir, prefixDir, wineCfg)
                WineContainerConfigStore.syncCatalogToWinePrefix(
                    filesDir = appCtx.filesDir,
                    containerId = vm.id,
                    prefixDir = prefixDir
                ) { stream, msg -> processManager.appendLog(stream, msg) }
                softwareManager.refreshVmSoftware(vmId)
            }
        }
    }

    fun getRecommendedSoftwareIdsForVm(vm: VirtualMachineEntity): Set<VmSoftwarePackageId> =
        VmSoftwareManager.recommendedSoftwareIdsForVm(vm)

    fun downloadAndAutoPackageVmSoftware(vm: VirtualMachineEntity, softwareId: VmSoftwarePackageId) {
        val isWineEnv = com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(vm)
        _statusBanner.value = if (isWineEnv) {
            "Downloading '${softwareId.title}' directly into '${vm.name}' (E:\\ & C:\\SnapVM_Apps)..."
        } else {
            "Downloading '${softwareId.title}' for '${vm.name}'..."
        }
        softwareManager.downloadAndAutoPackageSoftware(vm, softwareId) { fileOrIso, summary ->
            if (isWineEnv) {
                viewModelScope.launch(Dispatchers.IO) {
                    val appCtx = getApplication<Application>()
                    val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
                    WineContainerConfigStore.syncCatalogToWinePrefix(
                        filesDir = appCtx.filesDir,
                        containerId = vm.id,
                        prefixDir = prefixDir
                    ) { stream, msg -> processManager.appendLog(stream, msg) }
                    softwareManager.refreshVmSoftware(vm.id)
                }
                _statusBanner.value = summary
            } else {
                attachPackagedDriverIsoToVm(vm, fileOrIso, summary)
            }
        }
    }

    fun syncAllCatalogToWineContainer(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
            val wineCfg = runCatching { WineContainerConfigStore.loadOrCreate(appCtx, vm) }.getOrNull()
            val drivesAudit = WineContainerConfigStore.ensureWineDosDevices(appCtx.filesDir, prefixDir, wineCfg)
            processManager.appendLog("SYSTEM", drivesAudit.logLine)
            val report = WineContainerConfigStore.syncCatalogToWinePrefix(
                filesDir = appCtx.filesDir,
                containerId = vm.id,
                prefixDir = prefixDir
            ) { stream, msg -> processManager.appendLog(stream, msg) }
            softwareManager.refreshVmSoftware(vm.id)
            _statusBanner.value = if (report.inSnapVmAppsCount > 0) {
                "Synced ${report.inSnapVmAppsCount} installer(s) into Wine E:\\ (${report.inSnapVmAppsFiles.take(3).joinToString(", ")})"
            } else {
                "No cached .exe/.msi installers found yet — tap Download to Wine on any app below."
            }
        }
    }

    fun runCatalogInstallerInWine(vm: VirtualMachineEntity, fileName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val cleanName = File(fileName).name
            if (cleanName.isBlank()) return@launch
            val appCtx = getApplication<Application>()
            val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
            val wineCfg = runCatching { WineContainerConfigStore.loadOrCreate(appCtx, vm) }.getOrNull()
            WineContainerConfigStore.ensureWineDosDevices(appCtx.filesDir, prefixDir, wineCfg)
            WineContainerConfigStore.syncCatalogToWinePrefix(
                filesDir = appCtx.filesDir,
                containerId = vm.id,
                prefixDir = prefixDir
            ) { stream, msg -> processManager.appendLog(stream, msg) }

            val matchingRuntimePkg = VmSoftwarePackageId.entries.firstOrNull {
                it.fileName.equals(cleanName, ignoreCase = true)
            }
            if (matchingRuntimePkg in setOf(
                    VmSoftwarePackageId.VCREDIST_2015_2022_X64,
                    VmSoftwarePackageId.VCREDIST_2015_2022_X86,
                    VmSoftwarePackageId.VCREDIST_2013_X64,
                    VmSoftwarePackageId.VCREDIST_2013_X86,
                    VmSoftwarePackageId.DX9_10_11_LEGACY_RUNTIME
                ) && matchingRuntimePkg != null
            ) {
                installRuntimePackageInWine(vm, matchingRuntimePkg)
                return@launch
            }

            val winTarget = "E:\\$cleanName"
            val guestCommand = when {
                cleanName.endsWith(".msi", ignoreCase = true) ->
                    "msiexec.exe /i \"$winTarget\" /qb /norestart"
                cleanName.endsWith(".zip", ignoreCase = true) -> {
                    val zipOnDisk = File(prefixDir, "drive_c/SnapVM_Apps/$cleanName")
                    if (zipOnDisk.isFile) {
                        val appName = zipOnDisk.nameWithoutExtension.ifBlank { "PortableApp" }
                        val extractedDir = com.ruralerides.snapvm.engine.WineSoftwareHubCatalog
                            .extractPortableZipToProgramFiles(zipOnDisk, prefixDir, appName)
                            .getOrNull()
                        val driveC = File(prefixDir, "drive_c")
                        val mainExe = extractedDir?.walkTopDown()
                            ?.filter { it.isFile && it.name.endsWith(".exe", ignoreCase = true) }
                            ?.filterNot {
                                val n = it.name.lowercase()
                                n.contains("unins") || n.contains("crashreporter") || n.contains("updater")
                            }
                            ?.sortedByDescending { it.length() }
                            ?.firstOrNull()
                        if (mainExe != null) {
                            "C:\\${mainExe.relativeTo(driveC).path.replace('/', '\\')}"
                        } else {
                            withContext(Dispatchers.Main) {
                                _statusBanner.value = "Extracted $cleanName into C:\\Program Files\\$appName\\"
                            }
                            return@launch
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            _statusBanner.value = "Archive $cleanName not found in E:\\ yet — sync cache first."
                        }
                        return@launch
                    }
                }
                com.ruralerides.snapvm.engine.WineAppCompatShims.isMozillaNsisInstaller(cleanName) ->
                    "\"$winTarget\" -ms"
                else -> winTarget
            }
            val isRunning = (wineProcessManager.wineRuntimeState.value == QemuProcessState.RUNNING ||
                wineProcessManager.wineRuntimeState.value == QemuProcessState.STARTING) &&
                wineProcessManager.activeWineContainerId.value == vm.id
            if (isRunning) {
                val launched = wineProcessManager.launchWineExecutableInActiveSession(vm, guestCommand)
                _statusBanner.value = if (launched) {
                    "Running $cleanName inside active Wine session ($guestCommand)"
                } else {
                    "Synced $cleanName to Wine E:\\ — open Start -> Downloaded Installers to launch it."
                }
            } else {
                _statusBanner.value = "Synced $cleanName to Wine E:\\ — launching '${vm.name}' to run $cleanName..."
                launchWindowsProgramInWine(vm, guestCommand)
            }
        }
    }

    fun downloadOnDemandWineSoftwarePack(
        vm: VirtualMachineEntity,
        envType: com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType
    ) {
        val pack = VmSoftwareManager.starterPackForEnvironment(envType)
        softwareManager.refreshVmSoftware(vm.id)
        val states = softwareManager.softwareStates.value
        val pending = pack.filter { pkg ->
            val st = states["${vm.id}_${pkg.name}"]
            st == null || (!st.isDownloaded && !st.isDownloading)
        }
        if (pending.isEmpty()) {
            // Re-sync existing downloaded installers into container Downloads folder
            viewModelScope.launch(Dispatchers.IO) {
                val appCtx = getApplication<Application>()
                val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
                val wineCfg = com.ruralerides.snapvm.engine.WineContainerConfigStore.loadOrCreate(appCtx, vm)
                com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.provisionSnapVmWineThemeAndSoftware(
                    filesDir = appCtx.filesDir,
                    vm = vm,
                    rootfsOrPrefixBaseDir = prefixDir,
                    context = appCtx,
                    wineConfig = wineCfg
                )
            }
            _statusBanner.value = "All ${pack.size} starter installers synced into '${vm.name}' Downloads folder!"
            return
        }
        _statusBanner.value = "Fetching ${pending.size} official installer(s) into '${vm.name}' Downloads folder..."
        pending.forEach { pkg ->
            downloadAndAutoPackageVmSoftware(vm, pkg)
        }
    }

    fun cancelVmSoftwareDownload(vmId: Int, softwareId: VmSoftwarePackageId) {
        softwareManager.cancelDownload(vmId, softwareId)
    }

    fun deleteVmSoftwarePackage(vmId: Int, softwareId: VmSoftwarePackageId) {
        softwareManager.deleteDownloadedSoftware(vmId, softwareId)
        _statusBanner.value = "Removed '${softwareId.title}' from VM cache"
    }

    fun clearVmSoftwareCache(vmId: Int) {
        softwareManager.clearVmSoftwareCache(vmId) { msg ->
            _statusBanner.value = msg
        }
    }

    fun repackageAndMountVmSoftwareIso(vm: VirtualMachineEntity) {
        softwareManager.repackageAllForVm(vm) { isoFile, msg ->
            if (isoFile != null) {
                attachPackagedDriverIsoToVm(vm, isoFile, msg)
            } else {
                _statusBanner.value = msg
            }
        }
    }

    fun downloadCustomSoftwareUrlForVm(vm: VirtualMachineEntity, rawUrl: String) {
        val isWineEnv = WineContainerConfigStore.isWineEnvironment(vm)
        _statusBanner.value = if (isWineEnv) {
            "Downloading custom software directly into Wine E:\\ & C:\\SnapVM_Apps..."
        } else {
            "Downloading custom software URL & packaging ISO..."
        }
        softwareManager.downloadCustomSoftwareUrlAndPackage(vm, rawUrl) { isoFile, msg ->
            if (isWineEnv) {
                viewModelScope.launch(Dispatchers.IO) {
                    val appCtx = getApplication<Application>()
                    val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
                    WineContainerConfigStore.syncCatalogToWinePrefix(
                        filesDir = appCtx.filesDir,
                        containerId = vm.id,
                        prefixDir = prefixDir
                    ) { stream, logMsg -> processManager.appendLog(stream, logMsg) }
                }
                _statusBanner.value = msg
            } else if (isoFile != null) {
                attachPackagedDriverIsoToVm(vm, isoFile, msg)
            } else {
                _statusBanner.value = msg
            }
        }
    }

    fun quickSwitchVmGpu(vm: VirtualMachineEntity, newVgaCard: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val latestVm = virtualMachines.value.firstOrNull { it.id == vm.id } ?: vm
            val virglCards = setOf(
                "virtio-vga-gl", "virtio-gpu-gl-pci", "win7-aero-virgl",
                "virtio-vga-venus", "virtio-gpu-gl-venus", "virtio-gpu-rutabaga"
            )
            val enableAero = newVgaCard in setOf(
                "vmvga-aero-dxvk", "win7-aero-svga3d", "vmware-svga-3d", "win7-aero-virgl",
                "qxl-vga", "intel-hd-graphics", "intel-gvt-vgpu", "virtio-vga-gl", "virtio-gpu-gl-pci",
                "virtio-vga-venus", "virtio-gpu-gl-venus", "virtio-gpu-rutabaga"
            )
            val isVirgl = newVgaCard in virglCards
            val newAccelMode = when {
                newVgaCard in setOf("virtio-vga-venus", "virtio-gpu-gl-venus") -> "VULKAN_VENUS"
                newVgaCard == "virtio-gpu-rutabaga" -> "RUTABAGA_VULKAN"
                isVirgl -> "VIRGL_OPENGL_ES"
                enableAero -> "AERO_WDDM_3D"
                else -> "VIRTIO_2D"
            }
            val updated = latestVm.copy(
                vGpuEnabled = true,
                vgaCard = newVgaCard,
                enable3dAcceleration = enableAero,
                virglOpenGlEs = isVirgl,
                turnipZinkEnabled = isVirgl,
                gpuAccelMode = newAccelMode
            )
            repository.updateVm(updated)
            _statusBanner.value = "Switched '${latestVm.name}' display adapter to $newVgaCard"
        }
    }

    fun ejectIsoForVm(vm: VirtualMachineEntity) {
        val updated = vm.copy(driverIsoUri = null, driverIsoName = null)
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateVm(updated)
            val isRunning = processManager.activeVmId.value == vm.id &&
                (processManager.processState.value == QemuProcessState.RUNNING ||
                    processManager.processState.value == QemuProcessState.PAUSED)
            if (isRunning) {
                processManager.ejectIsoViaQmp { res ->
                    _statusBanner.value = res.message
                }
            } else {
                _statusBanner.value = "Ejected ISO from '${vm.name}'"
            }
        }
    }

    fun ejectActiveIsoViaQmp() {
        val active = virtualMachines.value.firstOrNull { it.id == activeVmId.value }
        if (active != null) {
            ejectIsoForVm(active)
        } else {
            processManager.ejectIsoViaQmp { res ->
                _statusBanner.value = res.message
            }
        }
    }

    fun mountDiskForVm(vm: VirtualMachineEntity, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val picked = resolvePickedPrimaryImage(uri)
            val isIso = picked.format.equals("ISO", ignoreCase = true)
            val detected = picked.detectedOs
            val baseWithDisk = vm.copy(
                primaryImageUri = picked.uriString,
                primaryImageName = picked.displayName,
                primaryImageFormat = picked.format,
                primaryImageSizeBytes = picked.sizeBytes,
                bootOrder = if (isIso) "dc" else vm.bootOrder
            )
            val maxCores = _hostSpecs.value.cpuCoreCount.coerceAtLeast(2)
            val safeMaxRam = VmBootHealthAdvisor.computeSafeRamCapMb(_hostSpecs.value.totalRamMb)
            val updated = if (isIso && detected != null && !detected.isDriverOrUtilityIso) {
                detected.applyToVm(baseWithDisk, maxCores, safeMaxRam)
            } else {
                baseWithDisk
            }
            repository.updateVm(updated)
            val isRunning = processManager.activeVmId.value == vm.id &&
                (processManager.processState.value == QemuProcessState.RUNNING ||
                    processManager.processState.value == QemuProcessState.PAUSED)
            _statusBanner.value = when {
                isIso && detected != null && !detected.isDriverOrUtilityIso -> {
                    val suffix = if (isRunning) " — tap Relaunch to boot" else ""
                    "Detected ${detected.displayTitle} (${detected.hardwareSummary})$suffix"
                }
                isRunning -> "Attached ${picked.format} '${picked.displayName}' — tap Relaunch to boot"
                else -> "Mounted ${picked.format} '${picked.displayName}' on '${vm.name}'"
            }
        }
    }

    fun mountLocalDiskForVm(vm: VirtualMachineEntity, disk: DiskImageInfo) {
        val updated = vm.copy(
            primaryImageUri = disk.uriOrPath,
            primaryImageName = disk.displayName,
            primaryImageFormat = disk.detectedFormat,
            primaryImageSizeBytes = disk.virtualSizeBytes.coerceAtLeast(disk.physicalSizeBytes)
        )
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateVm(updated)
            _statusBanner.value = "Mounted disk '${disk.displayName}' (${disk.detectedFormat}) on '${vm.name}'"
        }
    }

    fun relaunchActiveVm() {
        val active = virtualMachines.value.firstOrNull { it.id == activeVmId.value }
            ?: virtualMachines.value.firstOrNull()
            ?: return
        viewModelScope.launch(Dispatchers.IO) {
            vncClient.disconnect()
            processManager.stopActiveVm()
            delay(450L)
            withContext(Dispatchers.Main) {
                launchVm(active)
            }
        }
    }

    fun runCustomHmpCommand(command: String) {
        val clean = command.trim()
        if (clean.isEmpty()) return
        processManager.runCustomHmpViaQmp(clean) { res ->
            _statusBanner.value = if (res.success) "HMP '$clean' executed (see Console)" else res.message
        }
    }

    fun reclaimGuestRamViaQmpBalloon() {
        val vm = virtualMachines.value.firstOrNull { it.id == activeVmId.value } ?: return
        val reducedMb = (vm.ramLimitMb - 256).coerceAtLeast(512)
        processManager.setBalloonMemoryViaQmp(reducedMb) { res ->
            _statusBanner.value = res.message
        }
    }

    fun systemWakeupViaQmp() {
        processManager.systemWakeupViaQmp { res ->
            _statusBanner.value = res.message
        }
    }

    fun refreshLiveInspector() {
        processManager.refreshLiveInspectorViaQmp { snap ->
            if (snap == null) {
                _statusBanner.value = "Start a QEMU VM to inspect live QMP state"
            }
        }
    }

    fun setGuestNicLink(up: Boolean) {
        processManager.setGuestNicLinkViaQmp(up = up) { res ->
            _statusBanner.value = res.message
            if (res.success) {
                processManager.refreshLiveInspectorViaQmp()
            }
        }
    }

    fun injectGuestNmi() {
        processManager.injectNmiViaQmp { res ->
            _statusBanner.value = res.message
        }
    }

    fun toggleAudioMute() {
        val muted = processManager.toggleAudioMute()
        _statusBanner.value = if (muted) "Guest speaker audio muted" else "Guest speaker audio active (44.1kHz Stereo)"
    }

    fun cycleVncTargetFps() {
        val next = vncClient.cycleTargetFps()
        _statusBanner.value = when {
            next >= 144 -> "Screen Performance: 144 FPS Hyper-Refresh Turbo"
            next >= 120 -> "Screen Performance: 120 FPS Turbo"
            else -> "Screen Performance target set to $next FPS"
        }
    }

    fun toggleVncTurboVideoMode() {
        val turbo = vncClient.toggleTurboVideoMode()
        _statusBanner.value = if (turbo) {
            "Display mode: Turbo Video 16-bit RGB565 (Max 144 FPS speed)"
        } else {
            "Display mode: TrueColor 32-bit ARGB + Zlib"
        }
    }

    fun pasteAndroidClipboardToVm(context: Context) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
        if (text.isNullOrEmpty()) {
            _statusBanner.value = "Android clipboard is empty"
            return
        }
        vncClient.sendClientCutText(text)
        _statusBanner.value = "Sent ${text.length} chars from Android clipboard to VM"
    }

    fun typeClipboardViaQmp(context: Context) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
        if (text.isNullOrEmpty()) {
            _statusBanner.value = "Android clipboard is empty"
            return
        }
        _statusBanner.value = "Typing ${text.length.coerceAtMost(2048)} clipboard chars into guest via QMP send-key..."
        processManager.typeTextViaQmp(text) { res ->
            if (res.success) {
                _statusBanner.value = res.message
            } else {
                // Fallback to VNC typing if QMP socket isn't ready
                ensureVncConnectedIfVmRunning()
                vncClient.sendTextString(text.take(2048))
                _statusBanner.value = "Typed ${text.length.coerceAtMost(2048)} clipboard chars via VNC fallback (${res.message})"
            }
        }
    }

    fun sendDisplayMacro(macro: QmpClient.MacroCombo) {
        ensureVncConnectedIfVmRunning()
        processManager.sendKeyViaQmp(macro.qcodes, holdTimeMs = 150) { res ->
            if (!res.success) {
                vncClient.sendKeyClick(
                    keysym = macro.vncKeysym,
                    ctrl = macro.vncCtrl,
                    alt = macro.vncAlt,
                    shift = macro.vncShift,
                    superWin = macro.vncSuper,
                    holdMs = 110L
                )
            }
        }
        _statusBanner.value = "Dispatched macro ${macro.label} (${macro.description})"
    }

    /**
     * Escapes Windows 11 `Something went wrong / OOBELOCAL` screen in one tap by:
     * 1. Opening OOBE Administrator Command Prompt via `Shift+F10`
     * 2. Setting `BypassNRO = 1` in Registry and launching `start ms-cxh:localonly`
     *    to open offline local account setup directly over OOBE.
     */
    fun bypassWindows11OobeLocalViaQmp() {
        ensureVncConnectedIfVmRunning()
        _statusBanner.value = "Opening Windows Command Prompt (Shift+F10) to bypass OOBELOCAL..."
        viewModelScope.launch(Dispatchers.IO) {
            processManager.sendKeyViaQmp(QmpClient.MacroCombo.SHIFT_F10.qcodes, holdTimeMs = 180) { res ->
                if (!res.success) {
                    vncClient.sendKeyClick(
                        keysym = QmpClient.MacroCombo.SHIFT_F10.vncKeysym,
                        shift = true,
                        holdMs = 150L
                    )
                }
            }
            kotlinx.coroutines.delay(1500L)
            val bypassCmd =
                """reg add HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\OOBE /v BypassNRO /t REG_DWORD /d 1 /f & start ms-cxh:localonly""" + "\n"
            processManager.typeTextViaQmp(bypassCmd) { res ->
                if (res.success) {
                    _statusBanner.value = "Sent BypassNRO + local account command — enter your PC username when the dialog appears!"
                } else {
                    vncClient.sendTextString(bypassCmd)
                    _statusBanner.value = "Sent BypassNRO + local account command via VNC fallback!"
                }
            }
        }
    }

    fun createSnapshot(vmId: Int, tag: String, description: String) {
        val cleanTag = tag.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank {
            "snap_${System.currentTimeMillis() / 1000}"
        }
        viewModelScope.launch(Dispatchers.IO) {
            val snap = VmSnapshotEntity(
                vmId = vmId,
                tag = cleanTag,
                description = description.ifBlank { "QMP savevm snapshot" }
            )
            repository.insertSnapshot(snap)
            if (processManager.activeVmId.value == vmId &&
                (processManager.processState.value == QemuProcessState.RUNNING ||
                    processManager.processState.value == QemuProcessState.PAUSED)
            ) {
                processManager.saveSnapshotViaQmp(cleanTag) { res ->
                    _statusBanner.value = res.message
                }
            } else {
                _statusBanner.value = "Recorded snapshot '$cleanTag' (start VM to execute QMP savevm)"
            }
        }
    }

    fun restoreSnapshot(snapshot: VmSnapshotEntity) {
        processManager.loadSnapshotViaQmp(snapshot.tag) { res ->
            _statusBanner.value = res.message
        }
    }

    fun deleteSnapshot(snapshot: VmSnapshotEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteSnapshotById(snapshot.id)
            if (processManager.activeVmId.value == snapshot.vmId) {
                processManager.deleteSnapshotViaQmp(snapshot.tag)
            }
            _statusBanner.value = "Deleted snapshot '${snapshot.tag}'"
        }
    }

    fun quickSaveStateForRunningVm() {
        val currentId = activeVmId.value ?: processManager.activeVmId.value
        val vm = virtualMachines.value.firstOrNull { it.id == currentId } ?: return
        val tag = "quick_resume"
        if (!vm.primaryImageFormat.equals("QCOW2", ignoreCase = true)) {
            _statusBanner.value = "Quick RAM Snapshot requires a QCOW2 primary disk (${vm.primaryImageFormat} attached)"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _statusBanner.value = "Freezing RAM & device state for 2-second resume..."
            processManager.saveSnapshotViaQmp(tag) { res ->
                if (res.success) {
                    viewModelScope.launch(Dispatchers.IO) {
                        val updated = vm.copy(
                            lastQuickSnapshotTag = tag,
                            warmBootSnapshotTag = tag,
                            autoWarmResumeEnabled = true
                        )
                        repository.updateVm(updated)
                        if (snapshots.value.none { it.vmId == vm.id && it.tag == tag }) {
                            repository.insertSnapshot(
                                VmSnapshotEntity(
                                    vmId = vm.id,
                                    tag = tag,
                                    description = "2-Second Live RAM State"
                                )
                            )
                        }
                    }
                }
                _statusBanner.value = if (res.success) {
                    "Live RAM state saved ('$tag') — tap Resume State anytime for ~2s restore"
                } else {
                    res.message
                }
            }
        }
    }

    fun resumeVmFromQuickSnapshot(vm: VirtualMachineEntity) {
        val tag = vm.lastQuickSnapshotTag.ifBlank { vm.warmBootSnapshotTag.ifBlank { "quick_resume" } }
        val resumeVm = vm.copy(
            warmBootSnapshotTag = tag,
            autoWarmResumeEnabled = true
        )
        _statusBanner.value = "Resuming '${vm.name}' from live RAM state ($tag)..."
        launchVm(resumeVm, bypassWarmBoot = false, sandboxSnapshotMode = false)
    }

    fun mountSharedFolderInGuest(context: Context, vm: VirtualMachineEntity?) {
        val currentId = activeVmId.value ?: processManager.activeVmId.value
        val target = vm ?: virtualMachines.value.firstOrNull { it.id == currentId }
        viewModelScope.launch(Dispatchers.IO) {
            if (!shareServer.isRunning.value) {
                shareServer.start(target?.sharedFolderUri)
            }
            val isWin = target?.osFamily.equals("Windows", ignoreCase = true) ||
                target?.name?.contains("Win", ignoreCase = true) == true
            val isSmb = target?.sharedFolderMode.equals("smb", ignoreCase = true)
            val mountCommand = when {
                isWin && isSmb -> """net use Z: \\10.0.2.4\qemu /persistent:no"""
                isWin -> """net use Z: ${shareServer.guestWebDavPath.value.ifBlank { "http://10.0.2.2:18080/dav" }}"""
                isSmb -> "sudo mkdir -p /mnt/hostshare && sudo mount -t cifs //10.0.2.4/qemu /mnt/hostshare -o guest,uid=1000"
                else -> "sudo mkdir -p /mnt/hostshare && sudo mount -t 9p -o trans=virtio,version=9p2000.L hostshare /mnt/hostshare"
            }
            withContext(Dispatchers.Main) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("SnapVM Guest Mount Command", mountCommand))
            }
            if (!isWin && processManager.processState.value == QemuProcessState.RUNNING) {
                processManager.sendSerialText(mountCommand + "\n")
            }
            _statusBanner.value = "Copied guest mount command: $mountCommand"
        }
    }

    fun toggleExternalControllerMode(vm: VirtualMachineEntity?) {
        val currentId = activeVmId.value ?: processManager.activeVmId.value
        val target = vm ?: virtualMachines.value.firstOrNull { it.id == currentId } ?: return
        val next = !target.externalControllerMode
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateVm(target.copy(externalControllerMode = next))
        }
        if (next) {
            _cursorMode.value = CursorInputMode.TRACKPAD_RELATIVE
        }
        _statusBanner.value = if (next) {
            "DeX Phone Controller Mode enabled for '${target.name}' (Touchpad + Keyboard)"
        } else {
            "DeX Phone Controller Mode disabled for '${target.name}'"
        }
    }

    fun dismissCvbiImportStatus() {
        _cvbiImportProgress.value = CvbiImportProgress()
    }

    fun importVectrasCvbi(uri: Uri) {
        if (_cvbiImportProgress.value.isImporting) return
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            _cvbiImportProgress.value = CvbiImportProgress(
                isImporting = true,
                archiveName = uri.lastPathSegment?.substringAfterLast('/') ?: "archive.cvbi",
                currentEntry = "Opening .cvbi archive...",
                statusMessage = "Extracting Vectras VM .cvbi package..."
            )
            try {
                val result = VectrasCvbiImporter.importFromUri(
                    context = app,
                    uri = uri
                ) { entryName, bytesExtracted, filesExtracted ->
                    _cvbiImportProgress.value = _cvbiImportProgress.value.copy(
                        isImporting = true,
                        currentEntry = entryName,
                        bytesExtracted = bytesExtracted,
                        filesExtracted = filesExtracted,
                        statusMessage = "Extracting $entryName (${bytesExtracted / (1024L * 1024L)} MB)..."
                    )
                }
                repository.insertVm(result.vm)
                refreshCreatedLocalDisks()
                _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
                _cvbiImportProgress.value = CvbiImportProgress(
                    isImporting = false,
                    archiveName = result.vm.name,
                    bytesExtracted = result.totalExtractedBytes,
                    filesExtracted = result.extractedFileCount,
                    statusMessage = result.summary
                )
                _statusBanner.value = result.summary
                _selectedTab.value = AppTab.MACHINES
            } catch (e: Exception) {
                val errMsg = "CVBI import failed: ${e.message ?: e.javaClass.simpleName}"
                _cvbiImportProgress.value = CvbiImportProgress(
                    isImporting = false,
                    error = errMsg
                )
                _statusBanner.value = errMsg
            }
        }
    }

    fun createBuiltInProtectedMicrodroidVm(launchImmediately: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val optimalCores = if (preFlightStatus.value.kvmAccessible) {
                _hostSpecs.value.cpuCoreCount.coerceIn(2, 6)
            } else {
                ProcTelemetryReader.recommendedTcgCores()
            }
            val vm = VirtualMachineEntity(
                name = "Protected Microdroid EL2 (Built-In pVM)",
                osFamily = "Microdroid",
                engineType = VirtualizationEngineType.AVF_MICRODROID_EL2,
                architecture = QemuCommandBuilder.ARCH_AARCH64,
                cpuCores = optimalCores,
                ramLimitMb = 1024,
                primaryImageUri = "",
                primaryImageName = "microdroid.img (APEX Signed EL2)",
                primaryImageFormat = "IMG",
                primaryImageSizeBytes = 0L,
                useKvmIfAvailable = true,
                displayBackend = QemuCommandBuilder.DISPLAY_VNC,
                displayPort = 5900,
                vGpuEnabled = false,
                virglOpenGlEs = false,
                gpuAccelMode = "VIRTIO_2D",
                displayResolution = "1280x720",
                audioBackend = "none",
                audioDevice = "none",
                ethernetEnabled = true,
                bootloaderMode = "UEFI_EDK2",
                bootOrder = "cd",
                bootMenuEnabled = true,
                performancePreset = "TURBO_MAX",
                tcgTbSizeMb = 256,
                diskCacheMode = "writeback",
                diskAioMode = "threads",
                ioThreadEnabled = true,
                virtioMultiQueue = true,
                virtioBalloonEnabled = true,
                vgaCard = "ramfb",
                enable3dAcceleration = false,
                nicModel = "virtio-net-pci",
                storageController = "virtio-blk",
                usbController = "none",
                hidDeviceMode = "VIRTIO_ONLY",
                cpuModel = "cortex-a76",
                cpuExtraFlags = "pmu=off",
                nativeSpeedMode = true,
                vmFolderTag = "Protected AVF pVM"
            )
            val insertedId = repository.insertVm(vm).toInt()
            val insertedVm = vm.copy(id = insertedId)
            _statusBanner.value = "Created 'Protected Microdroid EL2 (Built-In pVM)' using on-device /apex/com.android.virt/etc/fs/microdroid.img!"
            if (launchImmediately) {
                launchVm(insertedVm)
            } else {
                _selectedTab.value = AppTab.MACHINES
            }
        }
    }

    fun createQuickVmFromDownloadedAsset(assetId: VmAssetId, launchImmediately: Boolean = false) {
        val state = managedAssets.value[assetId] ?: return
        val file = java.io.File(state.localFilePath)
        if (!file.exists() || file.length() <= 0L) {
            _statusBanner.value = "Download '${assetId.title}' first before creating a VM."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            if (assetId.category == VmAssetCategory.PROTECTED_AVF_PVM) {
                val pvmTarget = VmAssetDownloadManager.resolveProtectedVmPrimaryTarget(
                    filesDir = app.filesDir,
                    assetId = assetId,
                    downloadedFile = file
                )
                val avfCap = com.ruralerides.snapvm.engine.AvfVirtualMachineRunner.probeAvfCapabilities(app)
                val optimalCores = _hostSpecs.value.cpuCoreCount.coerceIn(2, 6)
                val ramMb = if (assetId == VmAssetId.AVF_MICRODROID_ALPINE_PVM) 1024 else 2048
                val engineType = when (assetId) {
                    VmAssetId.AVF_MICRODROID_ALPINE_PVM,
                    VmAssetId.AVF_MICRODROID_UBUNTU_PVM -> VirtualizationEngineType.AVF_MICRODROID_EL2
                    VmAssetId.AVF_FERROCHROME_DEBIAN_PVM -> VirtualizationEngineType.AVF_FERROCHROME
                    VmAssetId.AVF_DEBIAN_12_RAW_PVM -> if (avfCap.canRunNonProtectedVm) {
                        VirtualizationEngineType.AVF_CROSVM
                    } else {
                        VirtualizationEngineType.AVF_FERROCHROME
                    }
                    else -> VirtualizationEngineType.AVF_MICRODROID_EL2
                }
                val osFamily = if (engineType == VirtualizationEngineType.AVF_MICRODROID_EL2) "Microdroid" else "Linux"
                val vm = VirtualMachineEntity(
                    name = assetId.title,
                    osFamily = osFamily,
                    engineType = engineType,
                    architecture = QemuCommandBuilder.ARCH_AARCH64,
                    cpuCores = optimalCores,
                    ramLimitMb = ramMb,
                    primaryImageUri = pvmTarget.primaryPath,
                    primaryImageName = pvmTarget.displayName,
                    primaryImageFormat = pvmTarget.format,
                    primaryImageSizeBytes = pvmTarget.sizeBytes,
                    uefiBiosUri = pvmTarget.bootloaderPath,
                    uefiBiosName = pvmTarget.bootloaderPath?.let { java.io.File(it).name },
                    kernelUri = pvmTarget.kernelPath,
                    kernelName = pvmTarget.kernelPath?.let { java.io.File(it).name },
                    initrdUri = pvmTarget.initrdPath,
                    initrdName = pvmTarget.initrdPath?.let { java.io.File(it).name },
                    kernelCmdline = if (engineType == VirtualizationEngineType.AVF_MICRODROID_EL2) {
                        "microdroid console=hvc0"
                    } else {
                        "console=hvc0 root=/dev/vda1 rw"
                    },
                    useKvmIfAvailable = true,
                    displayBackend = QemuCommandBuilder.DISPLAY_VNC,
                    displayPort = 5900,
                    vGpuEnabled = !pvmTarget.isRootfsDirectory,
                    virglOpenGlEs = false,
                    gpuAccelMode = "VIRTIO_2D",
                    displayResolution = "1280x720",
                    audioBackend = "none",
                    audioDevice = "none",
                    ethernetEnabled = true,
                    bootloaderMode = "UEFI_EDK2",
                    bootOrder = "cd",
                    bootMenuEnabled = true,
                    performancePreset = "TURBO_MAX",
                    tcgTbSizeMb = 384,
                    diskCacheMode = "writeback",
                    diskAioMode = "threads",
                    ioThreadEnabled = true,
                    virtioMultiQueue = true,
                    virtioBalloonEnabled = true,
                    vgaCard = "virtio-gpu-pci",
                    enable3dAcceleration = false,
                    nicModel = "virtio-net-pci",
                    storageController = "virtio-blk",
                    usbController = "none",
                    hidDeviceMode = "VIRTIO_ONLY",
                    cpuModel = "cortex-a76",
                    cpuExtraFlags = "pmu=off",
                    nativeSpeedMode = true,
                    vmFolderTag = "Protected AVF pVM"
                )
                val insertedId = repository.insertVm(vm).toInt()
                val insertedVm = vm.copy(id = insertedId)
                _statusBanner.value = "Created Protected AVF VM '${assetId.title}' (${pvmTarget.displayName} • $engineType)!"
                if (launchImmediately) {
                    launchVm(insertedVm)
                } else {
                    _selectedTab.value = AppTab.MACHINES
                }
                return@launch
            }

            if (assetId == VmAssetId.WINE_BOX64_MINIMAL_ROOTFS ||
                assetId == VmAssetId.WINE_VANILLA_BIONIC_ROOTFS ||
                assetId == VmAssetId.PROTON_11_X86_64_ROOTFS ||
                assetId == VmAssetId.PROTON_11_ARM64EC_ROOTFS
            ) {
                val profile = DeviceHardwareProfiler.getOrProbeProfile(app)
                val baseTemplate = VirtualMachineEntity(
                    name = "Wine: Software & Productivity",
                    osFamily = "Windows",
                    engineType = VirtualizationEngineType.FEX_WINE_DXVK,
                    architecture = QemuCommandBuilder.ARCH_AARCH64,
                    cpuCores = _hostSpecs.value.cpuCoreCount.coerceIn(4, 8),
                    ramLimitMb = 4096,
                    primaryImageUri = "",
                    primaryImageName = "Wine Runtime Container",
                    primaryImageFormat = "ROOTFS",
                    primaryImageSizeBytes = 0L,
                    vmFolderTag = "Wine Containers"
                )
                val configuredVm = UniversalAutoConfigEngine.applyWineEnvironmentToVm(
                    vm = baseTemplate,
                    profile = profile,
                    environmentType = WineEnvironmentType.SOFTWARE
                )
                val insertedId = repository.insertVm(configuredVm).toInt()
                val insertedVm = configuredVm.copy(id = insertedId)
                _statusBanner.value = "Created and auto-configured Wine container '${insertedVm.name}'!"
                if (launchImmediately) {
                    launchVm(insertedVm)
                } else {
                    _selectedTab.value = AppTab.MACHINES
                }
                return@launch
            }

            val isIso = file.extension.equals("iso", ignoreCase = true)
            val targetArch = assetId.targetArch.ifBlank { QemuCommandBuilder.ARCH_AARCH64 }
            val isX86 = targetArch == QemuCommandBuilder.ARCH_X86_64 || targetArch == QemuCommandBuilder.ARCH_I386
            val isWindowsCategory = assetId.category == VmAssetCategory.WINDOWS_PREMADE &&
                assetId != VmAssetId.FREEDOS_13_LIVE_CD_ISO

            // Automatically provision a blank virtual hard drive when creating a VM from a persistent OS installer ISO
            val needsCompanionInstallDisk = isIso && assetId in setOf(
                VmAssetId.WIN11_ENTERPRISE_EVAL_X64_ISO,
                VmAssetId.WIN10_ENTERPRISE_LTSC_EVAL_X64_ISO,
                VmAssetId.WIN_SERVER_2022_EVAL_X64_ISO,
                VmAssetId.REACTOS_WIN_INSTALLER_ISO,
                VmAssetId.FREEBSD_14_X64_ISO
            )
            val createdInstallDisk = if (needsCompanionInstallDisk) {
                val diskGb = if (assetId == VmAssetId.REACTOS_WIN_INSTALLER_ISO || assetId == VmAssetId.FREEBSD_14_X64_ISO) 32 else 64
                val baseName = "${assetId.name.lowercase()}_system_disk"
                val result = diskCreator.createVirtualDisk(
                    rawName = baseName,
                    format = "qcow2",
                    virtualSizeGb = diskGb,
                    clusterSizeKb = 128,
                    preallocation = "off",
                    lazyRefcounts = true,
                    targetDirectoryTreeUri = _diskTargetDirectoryUri.value
                )
                refreshCreatedLocalDisks()
                result.file
            } else {
                null
            }

            val ramMb = when (assetId) {
                VmAssetId.FREEDOS_13_LIVE_CD_ISO,
                VmAssetId.KOLIBRIOS_INSTANT_GUI_ISO -> 512
                VmAssetId.TINYCORE_PURE64_GUI_ISO,
                VmAssetId.ALPINE_VIRT_ARM64_ISO,
                VmAssetId.ALPINE_NOCLOUD_ARM64_QCOW2,
                VmAssetId.REACTOS_WIN_LIVE_GUI_ISO,
                VmAssetId.REACTOS_WIN_INSTALLER_ISO,
                VmAssetId.SLAX_DEBIAN_FAST_GUI_ISO,
                VmAssetId.GPARTED_LIVE_X64_ISO -> 1024
                VmAssetId.PUPPY_LINUX_BOOKWORM_GUI_ISO,
                VmAssetId.HAIKU_R1B5_X64_GUI_ISO,
                VmAssetId.DEBIAN_NOCLOUD_ARM64_QCOW2,
                VmAssetId.DEBIAN_NOCLOUD_X64_QCOW2,
                VmAssetId.FEDORA_CLOUD_BASE_ARM64_QCOW2,
                VmAssetId.UBUNTU_CLOUD_ARM64_IMG,
                VmAssetId.UBUNTU_CLOUD_X64_IMG,
                VmAssetId.FEDORA_LXQT_ARM64_ISO,
                VmAssetId.FEDORA_XFCE_ARM64_ISO,
                VmAssetId.LUBUNTU_2404_X64_ISO,
                VmAssetId.FREEBSD_14_X64_ISO,
                VmAssetId.ALMALINUX_9_ARM64_QCOW2,
                VmAssetId.ROCKY_9_ARM64_QCOW2,
                VmAssetId.FREEBSD_14_ARM64_QCOW2 -> 2048
                VmAssetId.WIN11_ENTERPRISE_EVAL_X64_ISO,
                VmAssetId.WIN10_ENTERPRISE_LTSC_EVAL_X64_ISO,
                VmAssetId.WIN_SERVER_2022_EVAL_X64_ISO,
                VmAssetId.WINDOWS_PE_HIRE_RESCUE_X64_ISO,
                VmAssetId.UBUNTU_DESKTOP_ARM64_ISO,
                VmAssetId.UBUNTU_DESKTOP_X64_ISO,
                VmAssetId.LINUX_MINT_CINNAMON_X64_ISO,
                VmAssetId.LINUX_MINT_XFCE_X64_ISO,
                VmAssetId.XUBUNTU_2404_X64_ISO,
                VmAssetId.ZORIN_OS_CORE_X64_ISO,
                VmAssetId.FEDORA_KDE_PLASMA_ARM64_ISO,
                VmAssetId.FEDORA_WORKSTATION_ARM64_ISO,
                VmAssetId.KALI_LINUX_ARM64_ISO,
                VmAssetId.KALI_LIVE_X64_ISO -> 3072
                else -> 2048
            }
            val vmName = assetId.title
            val osFamily = when {
                isWindowsCategory -> "Windows"
                assetId == VmAssetId.HAIKU_R1B5_X64_GUI_ISO ||
                    assetId == VmAssetId.KOLIBRIOS_INSTANT_GUI_ISO ||
                    assetId == VmAssetId.FREEDOS_13_LIVE_CD_ISO ||
                    assetId == VmAssetId.FREEBSD_14_X64_ISO ||
                    assetId == VmAssetId.FREEBSD_14_ARM64_QCOW2 -> "Other"
                else -> "Linux"
            }
            val useLegacyBios = isX86 && assetId in setOf(
                VmAssetId.REACTOS_WIN_LIVE_GUI_ISO,
                VmAssetId.REACTOS_WIN_INSTALLER_ISO,
                VmAssetId.FREEDOS_13_LIVE_CD_ISO,
                VmAssetId.TINYCORE_PURE64_GUI_ISO,
                VmAssetId.KOLIBRIOS_INSTANT_GUI_ISO,
                VmAssetId.SLAX_DEBIAN_FAST_GUI_ISO,
                VmAssetId.PUPPY_LINUX_BOOKWORM_GUI_ISO,
                VmAssetId.HAIKU_R1B5_X64_GUI_ISO,
                VmAssetId.LINUX_MINT_CINNAMON_X64_ISO,
                VmAssetId.LINUX_MINT_XFCE_X64_ISO,
                VmAssetId.XUBUNTU_2404_X64_ISO,
                VmAssetId.LUBUNTU_2404_X64_ISO,
                VmAssetId.ZORIN_OS_CORE_X64_ISO,
                VmAssetId.DEBIAN_LIVE_LXQT_X64_ISO,
                VmAssetId.DEBIAN_LIVE_XFCE_X64_ISO,
                VmAssetId.UBUNTU_DESKTOP_X64_ISO,
                VmAssetId.DEBIAN_NOCLOUD_X64_QCOW2,
                VmAssetId.UBUNTU_CLOUD_X64_IMG,
                VmAssetId.KALI_LIVE_X64_ISO,
                VmAssetId.FREEBSD_14_X64_ISO,
                VmAssetId.GPARTED_LIVE_X64_ISO
            )
            val enableAero3d = assetId in setOf(
                VmAssetId.WIN11_ENTERPRISE_EVAL_X64_ISO,
                VmAssetId.WIN10_ENTERPRISE_LTSC_EVAL_X64_ISO,
                VmAssetId.WIN_SERVER_2022_EVAL_X64_ISO
            )
            val vgaCard = when {
                enableAero3d -> "vmware-svga"
                assetId in setOf(
                    VmAssetId.REACTOS_WIN_LIVE_GUI_ISO,
                    VmAssetId.REACTOS_WIN_INSTALLER_ISO,
                    VmAssetId.FREEDOS_13_LIVE_CD_ISO,
                    VmAssetId.WINDOWS_PE_HIRE_RESCUE_X64_ISO,
                    VmAssetId.TINYCORE_PURE64_GUI_ISO,
                    VmAssetId.KOLIBRIOS_INSTANT_GUI_ISO,
                    VmAssetId.SLAX_DEBIAN_FAST_GUI_ISO,
                    VmAssetId.PUPPY_LINUX_BOOKWORM_GUI_ISO,
                    VmAssetId.HAIKU_R1B5_X64_GUI_ISO,
                    VmAssetId.FREEBSD_14_X64_ISO,
                    VmAssetId.GPARTED_LIVE_X64_ISO
                ) -> "std"
                isX86 -> "virtio-vga"
                !assetId.hasGuiDesktop -> "ramfb"
                else -> "virtio-gpu-pci"
            }
            val storageCtrl = when {
                assetId in setOf(
                    VmAssetId.REACTOS_WIN_LIVE_GUI_ISO,
                    VmAssetId.REACTOS_WIN_INSTALLER_ISO,
                    VmAssetId.FREEDOS_13_LIVE_CD_ISO,
                    VmAssetId.TINYCORE_PURE64_GUI_ISO,
                    VmAssetId.KOLIBRIOS_INSTANT_GUI_ISO
                ) -> "ide"
                isX86 -> "ahci"
                else -> "virtio-blk"
            }
            val nicModel = when (assetId) {
                VmAssetId.REACTOS_WIN_LIVE_GUI_ISO,
                VmAssetId.REACTOS_WIN_INSTALLER_ISO,
                VmAssetId.FREEDOS_13_LIVE_CD_ISO,
                VmAssetId.KOLIBRIOS_INSTANT_GUI_ISO -> "pcnet"
                VmAssetId.WIN11_ENTERPRISE_EVAL_X64_ISO,
                VmAssetId.WIN10_ENTERPRISE_LTSC_EVAL_X64_ISO,
                VmAssetId.WIN_SERVER_2022_EVAL_X64_ISO,
                VmAssetId.WINDOWS_PE_HIRE_RESCUE_X64_ISO,
                VmAssetId.FREEBSD_14_X64_ISO,
                VmAssetId.FREEBSD_14_ARM64_QCOW2 -> "e1000e"
                VmAssetId.TINYCORE_PURE64_GUI_ISO,
                VmAssetId.SLAX_DEBIAN_FAST_GUI_ISO,
                VmAssetId.PUPPY_LINUX_BOOKWORM_GUI_ISO,
                VmAssetId.HAIKU_R1B5_X64_GUI_ISO,
                VmAssetId.GPARTED_LIVE_X64_ISO -> "e1000"
                else -> "virtio-net-pci"
            }
            val soundCard = when {
                assetId == VmAssetId.FREEDOS_13_LIVE_CD_ISO -> "sb16"
                assetId in setOf(
                    VmAssetId.REACTOS_WIN_LIVE_GUI_ISO,
                    VmAssetId.REACTOS_WIN_INSTALLER_ISO,
                    VmAssetId.KOLIBRIOS_INSTANT_GUI_ISO
                ) -> "AC97"
                !assetId.hasGuiDesktop -> "none"
                isX86 -> "intel-hda"
                else -> "virtio-sound-pci"
            }
            val isLinuxArm64 = !isX86 && !osFamily.equals("Windows", ignoreCase = true) && !assetId.name.startsWith("FREEBSD")
            val optimalCores = if (preFlightStatus.value.kvmAccessible) {
                _hostSpecs.value.cpuCoreCount.coerceIn(2, 6)
            } else {
                ProcTelemetryReader.recommendedTcgCores()
            }

            val primaryFile = createdInstallDisk ?: file
            val primaryFormat = if (createdInstallDisk != null || !isIso) "QCOW2" else "ISO"
            val attachedDriverIsoUri = if (createdInstallDisk != null) file.absolutePath else null
            val attachedDriverIsoName = if (createdInstallDisk != null) file.name else null

            val vm = VirtualMachineEntity(
                name = vmName,
                osFamily = osFamily,
                engineType = VirtualizationEngineType.QEMU,
                architecture = targetArch,
                cpuCores = optimalCores,
                ramLimitMb = ramMb,
                primaryImageUri = primaryFile.absolutePath,
                primaryImageName = primaryFile.name,
                primaryImageFormat = primaryFormat,
                primaryImageSizeBytes = primaryFile.length(),
                driverIsoUri = attachedDriverIsoUri,
                driverIsoName = attachedDriverIsoName,
                useKvmIfAvailable = true,
                displayBackend = QemuCommandBuilder.DISPLAY_QGE,
                displayPort = 5900,
                vGpuEnabled = true,
                virglOpenGlEs = enableAero3d,
                gpuAccelMode = if (enableAero3d) "AERO_WDDM_3D" else "VIRTIO_2D",
                displayResolution = if (assetId in setOf(
                        VmAssetId.TINYCORE_PURE64_GUI_ISO,
                        VmAssetId.REACTOS_WIN_LIVE_GUI_ISO,
                        VmAssetId.REACTOS_WIN_INSTALLER_ISO,
                        VmAssetId.FREEDOS_13_LIVE_CD_ISO,
                        VmAssetId.KOLIBRIOS_INSTANT_GUI_ISO
                    )
                ) "1024x768" else "1280x720",
                audioBackend = "android_live",
                audioDevice = soundCard,
                ethernetEnabled = true,
                bootloaderMode = when {
                    !useLegacyBios -> "UEFI_EDK2"
                    vgaCard.equals(QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK, ignoreCase = true) ||
                        assetId in setOf(
                            VmAssetId.REACTOS_WIN_LIVE_GUI_ISO,
                            VmAssetId.REACTOS_WIN_INSTALLER_ISO,
                            VmAssetId.FREEDOS_13_LIVE_CD_ISO,
                            VmAssetId.KOLIBRIOS_INSTANT_GUI_ISO
                        ) -> "SEABIOS_LEGACY"
                    else -> SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL
                },
                bootOrder = if (isIso) "dc" else "cd",
                bootMenuEnabled = true,
                performancePreset = "TURBO_MAX",
                tcgTbSizeMb = if (isWindowsCategory) 512 else 384,
                diskCacheMode = "writeback",
                diskAioMode = "threads",
                ioThreadEnabled = true,
                virtioMultiQueue = true,
                virtioBalloonEnabled = false,
                vgaCard = vgaCard,
                enable3dAcceleration = enableAero3d,
                nicModel = nicModel,
                storageController = storageCtrl,
                usbController = when {
                    isLinuxArm64 -> "none"
                    assetId in setOf(
                        VmAssetId.REACTOS_WIN_LIVE_GUI_ISO,
                        VmAssetId.REACTOS_WIN_INSTALLER_ISO,
                        VmAssetId.FREEDOS_13_LIVE_CD_ISO
                    ) -> "piix3-usb-uhci"
                    else -> "qemu-xhci"
                },
                hidDeviceMode = when {
                    isLinuxArm64 -> "VIRTIO_ONLY"
                    isX86 -> "USB_TABLET_KBD"
                    else -> "VIRTIO_AND_USB"
                },
                cpuModel = if (isLinuxArm64) "cortex-a76" else "AUTO_FAST",
                cpuExtraFlags = if (isX86) "+topoext,+invtsc" else "pmu=off",
                nativeSpeedMode = true
            )
            val insertedId = repository.insertVm(vm).toInt()
            val insertedVm = vm.copy(id = insertedId)
            val diskMsg = if (createdInstallDisk != null) " + ${createdInstallDisk.name} hard drive" else ""
            _statusBanner.value = "Created '$vmName' (${targetArch.uppercase()}) from ${file.name}$diskMsg!"
            if (launchImmediately) {
                launchVm(insertedVm)
            } else {
                _selectedTab.value = AppTab.MACHINES
            }
        }
    }

    private fun autoProvisionMissingWineFilesAndLaunch(
        vm: VirtualMachineEntity,
        isWineReady: Boolean,
        bypassWarmBoot: Boolean,
        sandboxSnapshotMode: Boolean,
        luksPassphrase: String?
    ) {
        val app = getApplication<Application>()
        val envType = WineEnvironmentType.entries.firstOrNull {
            it.id.equals(vm.wineEnvironmentType, ignoreCase = true)
        } ?: WineEnvironmentType.SOFTWARE

        if (!isWineReady) {
            _statusBanner.value = "Auto-downloading Android Bionic Proton 11 (~85 MB) before launching '${vm.name}'..."
            assetDownloadManager.downloadAsset(
                assetId = VmAssetId.PROTON_11_X86_64_ROOTFS,
                resumeIfPossible = true,
                onComplete = { wineState ->
                    viewModelScope.launch(Dispatchers.IO) {
                        if (wineState.phase == AssetDownloadPhase.VERIFIED_READY) {
                            val profile = DeviceHardwareProfiler.getOrProbeProfile(app)
                            UniversalAutoConfigEngine.autoConfigureWineEnvironment(app, profile, envType)
                            viewModelScope.launch(Dispatchers.Main) {
                                launchVm(
                                    vm = vm,
                                    bypassWarmBoot = bypassWarmBoot,
                                    sandboxSnapshotMode = sandboxSnapshotMode,
                                    luksPassphrase = luksPassphrase,
                                    skipAutoDownloadCheck = true
                                )
                            }
                        } else {
                            _statusBanner.value = "Proton 11 runtime download failed: ${wineState.errorMessage ?: wineState.phase.name}"
                        }
                    }
                }
            )
        }
    }

    /**
     * 1-Tap "Download Wine / Proton & Auto-Configure Env":
     * Downloads the selected Android Bionic Wine/Proton `.wcp` pack if not already installed, extracts
     * ELF binaries into `filesDir/wine_rootfs/`, provisions isolated Software/Gaming Wine prefixes
     * with `C:\SnapVM_Software` and SnapVM theme, and creates or updates a ready-to-boot Wine VM.
     */
    fun downloadAndAutoConfigureWine(
        environmentType: WineEnvironmentType = WineEnvironmentType.SOFTWARE,
        launchWhenReady: Boolean = false
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val profile = DeviceHardwareProfiler.getOrProbeProfile(app)
            val selectedOpt = Box64WineRootfsHelper.getSelectedBionicRuntime(app)
            val existingWine = Box64WineRootfsHelper.findWineRootfsIn(app.filesDir, selectedOpt)
            val targetAsset = when (selectedOpt) {
                BionicWineRuntimeOption.VANILLA_WINE -> VmAssetId.WINE_VANILLA_BIONIC_ROOTFS
                BionicWineRuntimeOption.PROTON_9_0 -> VmAssetId.WINE_BOX64_MINIMAL_ROOTFS
                BionicWineRuntimeOption.PROTON_11_X64 -> VmAssetId.PROTON_11_X86_64_ROOTFS
                BionicWineRuntimeOption.PROTON_11_ARM64EC -> VmAssetId.PROTON_11_ARM64EC_ROOTFS
            }

            if (existingWine != null && Box64WineRootfsHelper.hasRealWineElfBinaries(existingWine)) {
                val report = UniversalAutoConfigEngine.autoConfigureWineEnvironment(app, profile, environmentType)
                _statusBanner.value = report.statusSummary
                val existingVms = virtualMachines.value
                val wineVm = existingVms.firstOrNull {
                    it.wineEnvironmentType.equals(environmentType.id, ignoreCase = true) ||
                        (it.wineEnvironmentType.isNotBlank() && it.name.contains("wine", ignoreCase = true))
                }
                if (wineVm != null) {
                    val updated = UniversalAutoConfigEngine.applyWineEnvironmentToVm(wineVm, profile, environmentType)
                    repository.updateVm(updated)
                    if (launchWhenReady) launchVm(updated)
                } else {
                    val newVm = UniversalAutoConfigEngine.applyWineEnvironmentToVm(
                        vm = VirtualMachineEntity(
                            name = environmentType.presetTitle,
                            osFamily = "Windows",
                            engineType = VirtualizationEngineType.FEX_WINE_DXVK,
                            architecture = QemuCommandBuilder.ARCH_AARCH64,
                            bootloaderMode = "WINE_USER_SPACE",
                            gpuAccelMode = "TURNIP_ZINK_DXVK",
                            cpuCores = _hostSpecs.value.cpuCoreCount.coerceIn(4, 8),
                            ramLimitMb = 4096,
                            primaryImageUri = "",
                            primaryImageName = selectedOpt.label,
                            primaryImageFormat = "ROOTFS",
                            primaryImageSizeBytes = 0L,
                            vmFolderTag = "Wine Containers"
                        ),
                        profile = profile,
                        environmentType = environmentType
                    )
                    val insertedId = repository.insertVm(newVm).toInt()
                    val insertedVm = newVm.copy(id = insertedId)
                    if (launchWhenReady) launchVm(insertedVm)
                }
            } else {
                _statusBanner.value = "Downloading ${selectedOpt.label} and auto-configuring environment..."
                assetDownloadManager.downloadAsset(
                    assetId = targetAsset,
                    resumeIfPossible = true,
                    onComplete = { verifiedState ->
                        viewModelScope.launch(Dispatchers.IO) {
                            if (verifiedState.phase == AssetDownloadPhase.VERIFIED_READY) {
                                val report = UniversalAutoConfigEngine.autoConfigureWineEnvironment(app, profile, environmentType)
                                _statusBanner.value = report.statusSummary
                                val existingWineVm = virtualMachines.value.firstOrNull {
                                    it.wineEnvironmentType.equals(environmentType.id, ignoreCase = true)
                                }
                                val finalVm = if (existingWineVm != null) {
                                    val updated = UniversalAutoConfigEngine.applyWineEnvironmentToVm(existingWineVm, profile, environmentType)
                                    repository.updateVm(updated)
                                    updated
                                } else {
                                    val newVm = UniversalAutoConfigEngine.applyWineEnvironmentToVm(
                                        vm = VirtualMachineEntity(
                                            name = environmentType.presetTitle,
                                            osFamily = "Windows",
                                            engineType = VirtualizationEngineType.FEX_WINE_DXVK,
                                            architecture = QemuCommandBuilder.ARCH_AARCH64,
                                            bootloaderMode = "WINE_USER_SPACE",
                                            gpuAccelMode = "TURNIP_ZINK_DXVK",
                                            cpuCores = _hostSpecs.value.cpuCoreCount.coerceIn(4, 8),
                                            ramLimitMb = 4096,
                                            primaryImageUri = "",
                                            primaryImageName = selectedOpt.label,
                                            primaryImageFormat = "ROOTFS",
                                            primaryImageSizeBytes = 0L,
                                            vmFolderTag = "Wine Containers"
                                        ),
                                        profile = profile,
                                        environmentType = environmentType
                                    )
                                    val insertedId = repository.insertVm(newVm).toInt()
                                    newVm.copy(id = insertedId)
                                }
                                if (launchWhenReady) launchVm(finalVm)
                            } else {
                                _statusBanner.value = "Android Bionic Proton 11 / 10 (x86_64) download failed: ${verifiedState.errorMessage ?: verifiedState.phase.name}"
                            }
                        }
                    }
                )
            }
        }
    }

    fun createWineEnvironment(
        config: com.ruralerides.snapvm.engine.WineContainerConfig,
        entity: VirtualMachineEntity,
        launchAfterCreate: Boolean = false
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val profile = DeviceHardwareProfiler.getOrProbeProfile(app)
            val baseEntity = com.ruralerides.snapvm.engine.WineContainerConfigStore.applyConfigToEntity(
                vm = UniversalAutoConfigEngine.applyWineEnvironmentToVm(
                    vm = entity.copy(
                        id = 0,
                        osFamily = "Windows",
                        engineType = VirtualizationEngineType.FEX_WINE_DXVK,
                        architecture = QemuCommandBuilder.ARCH_AARCH64,
                        bootloaderMode = "WINE_USER_SPACE",
                        gpuAccelMode = "TURNIP_ZINK_DXVK",
                        cpuCores = _hostSpecs.value.cpuCoreCount.coerceIn(4, 8),
                        ramLimitMb = 4096,
                        primaryImageFormat = "ROOTFS",
                        vmFolderTag = "Wine Containers"
                    ),
                    profile = profile,
                    environmentType = config.environmentType
                ),
                config = config
            )
            val insertedId = repository.insertVm(baseEntity).toInt()
            val insertedVm = baseEntity.copy(id = insertedId)
            val finalConfig = config.copy(containerId = insertedId)
            val prefixDir = File(app.filesDir, "wine_prefix_vm_$insertedId").apply { mkdirs() }
            com.ruralerides.snapvm.engine.WineContainerConfigStore.applyConfigToPrefix(
                filesDir = app.filesDir,
                prefixDir = prefixDir,
                config = finalConfig,
                context = app
            )
            com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.provisionSnapVmWineThemeAndSoftware(
                filesDir = app.filesDir,
                vm = insertedVm,
                rootfsOrPrefixBaseDir = prefixDir,
                context = app,
                wineConfig = finalConfig
            )
            val resolved = com.ruralerides.snapvm.engine.Box64WineRootfsHelper.resolveRuntimeForContainer(app, finalConfig)
            com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.autoWireAllWineFilesForContainer(
                filesDir = app.filesDir,
                nativeLibraryDir = app.applicationInfo.nativeLibraryDir ?: "",
                prefixDir = prefixDir,
                config = finalConfig,
                resolvedRuntime = resolved
            )
            refreshWineFileWiringReport(insertedVm)
            softwareManager.refreshVmSoftware(insertedId)
            _selectedWineVmId.value = insertedId
            _workspaceMode.value = SnapVmWorkspaceMode.WINE_CONTAINERS
            if (!launchAfterCreate) {
                _wineTab.value = WineWorkspaceTab.CONTAINERS
            }
            _statusBanner.value = "Created Wine environment '${insertedVm.name}' with branded theme & compatibility fixes!"
            if (launchAfterCreate) {
                launchVm(insertedVm)
            }
        }
    }

    fun launchWindowsProgramInWine(vm: VirtualMachineEntity, executablePath: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            runCatching {
                com.ruralerides.snapvm.engine.SnappyVmFeaturePack.recordWineCmdHistory(app.filesDir, vm.id, executablePath)
            }
            val isRunning = wineProcessManager.wineRuntimeState.value == QemuProcessState.RUNNING &&
                wineProcessManager.activeWineContainerId.value == vm.id
            if (isRunning) {
                val launched = wineProcessManager.launchWineExecutableInActiveSession(executablePath)
                if (launched) {
                    _statusBanner.value = "Launched $executablePath in active Wine session"
                    return@launch
                }
            }
            val cfg = WineContainerConfigStore.loadOrCreate(app, vm)
            WineContainerConfigStore.save(app.filesDir, cfg.copy(launchExecutablePath = executablePath))
            launchVm(vm)
        }
    }

    fun cloneWineContainer(sourceVm: VirtualMachineEntity, cloneNameInput: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val cloneName = cloneNameInput.trim().ifBlank { "${sourceVm.name} (Clone)" }
            _statusBanner.value = "Cloning Wine container '${sourceVm.name}' → '$cloneName'…"
            val newEntity = sourceVm.copy(
                id = 0,
                name = cloneName,
                createdAt = System.currentTimeMillis()
            )
            val newId = repository.insertVm(newEntity).toInt()
            val insertedVm = newEntity.copy(id = newId)
            val srcCfg = WineContainerConfigStore.loadOrCreate(app, sourceVm)
            val clonedCfg = srcCfg.copy(containerId = newId, name = cloneName)
            WineContainerConfigStore.save(app.filesDir, clonedCfg)
            val pendingSandbox = com.ruralerides.snapvm.engine.SandboxContainerManager.pendingExitSandbox.value
                ?.takeIf { it.sourceContainerId == sourceVm.id && cloneName.contains("Promoted", ignoreCase = true) }
            if (pendingSandbox != null) {
                val promo = com.ruralerides.snapvm.engine.SandboxContainerManager.promoteSandboxToPermanentContainer(
                    session = pendingSandbox,
                    targetContainerId = newId,
                    filesDir = app.filesDir
                )
                _statusBanner.value = promo.message
                return@launch
            }
            val srcPrefix = File(app.filesDir, "wine_prefix_vm_${sourceVm.id}")
            val dstPrefix = File(app.filesDir, "wine_prefix_vm_$newId")
            val ok = com.ruralerides.snapvm.engine.WinePrefixSnapshotHelper.clonePrefixDirectory(
                filesDir = app.filesDir,
                sourceContainerId = sourceVm.id,
                sourcePrefixDir = srcPrefix,
                targetContainerId = newId,
                targetPrefixDir = dstPrefix
            )
            _statusBanner.value = if (ok) {
                "Cloned '${sourceVm.name}' → '${insertedVm.name}' (including drive_c, registry & shortcuts)."
            } else {
                "Created '${insertedVm.name}', but prefix copy reported an issue."
            }
        }
    }

    fun updateWineAudioQuickSettings(
        vm: VirtualMachineEntity,
        audioDriver: com.ruralerides.snapvm.engine.WineAudioDriverOption,
        sampleRateHz: Int,
        bufferMs: Int
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val existing = WineContainerConfigStore.loadOrCreate(app, vm)
            val updated = existing.copy(
                audioDriver = audioDriver,
                audioSampleRateHz = sampleRateHz,
                audioBufferMs = bufferMs
            )
            WineContainerConfigStore.save(app.filesDir, updated)
            val prefixDir = File(app.filesDir, "wine_prefix_vm_${vm.id}")
            if (prefixDir.isDirectory) {
                runCatching {
                    val userReg = File(prefixDir, "user.reg")
                    val text = if (userReg.isFile) userReg.readText() else "WINE REGISTRY Version 2\n"
                    val marker = "[Software\\\\Wine\\\\Drivers]"
                    val driverVal = when (audioDriver) {
                        com.ruralerides.snapvm.engine.WineAudioDriverOption.PULSE_AAUDIO -> "pulse"
                        com.ruralerides.snapvm.engine.WineAudioDriverOption.ALSA -> "alsa"
                        com.ruralerides.snapvm.engine.WineAudioDriverOption.DISABLED -> ""
                    }
                    val block = "\n$marker\n\"Audio\"=\"$driverVal\"\n"
                    if (!text.contains(marker)) {
                        userReg.writeText(text + block)
                    } else {
                        val updatedReg = text.replace(Regex("\"Audio\"=\"[^\"]*\""), "\"Audio\"=\"$driverVal\"")
                        userReg.writeText(updatedReg)
                    }
                }
            }
            _statusBanner.value = "Updated Wine audio for '${vm.name}': ${audioDriver.label} • ${sampleRateHz / 1000} kHz • ${bufferMs} ms."
        }
    }

    fun pinWineContainerHomeShortcut(vm: VirtualMachineEntity) {
        val app = getApplication<Application>()
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(app)) {
            _statusBanner.value = "Launcher does not support pinned home-screen shortcuts."
            return
        }
        runCatching {
            val launchIntent = Intent(app, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                putExtra(MainActivity.EXTRA_LAUNCH_VM_ID, vm.id)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val shortcut = ShortcutInfoCompat.Builder(app, "snapvm_wine_${vm.id}")
                .setShortLabel(vm.name.take(18))
                .setLongLabel("Wine: ${vm.name}")
                .setIcon(IconCompat.createWithResource(app, R.mipmap.ic_launcher))
                .setIntent(launchIntent)
                .build()
            ShortcutManagerCompat.requestPinShortcut(app, shortcut, null)
            _statusBanner.value = "Requested home-screen shortcut for '${vm.name}'."
        }.onFailure {
            _statusBanner.value = "Could not pin shortcut: ${it.message}"
        }
    }

    fun buildCliPreview(vm: VirtualMachineEntity): String = runCatching {
        val status = preFlightStatus.value
        val app = getApplication<Application>()
        val isWine = WineContainerConfigStore.isWineEnvironment(vm) ||
            vm.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
            vm.engineType == VirtualizationEngineType.BOX64_FEX
        if (isWine) {
            val (box64File, box64Ok) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
                status.nativeLibraryDir, app.filesDir, "libbox64.so"
            )
            val (wowBox64File, wowBox64Ok) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
                status.nativeLibraryDir, app.filesDir, "libwowbox64.so"
            )
            val (fexInterpFile, fexInterpOk) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
                status.nativeLibraryDir, app.filesDir, "libFEXInterpreter.so"
            )
            val (fexEmuFile, fexEmuOk) = ExternalEngineBinaryLocator.resolveOrDefaultBinaryPath(
                status.nativeLibraryDir, app.filesDir, "libfex_emu.so"
            )
            val translatorPath = when {
                fexInterpOk -> fexInterpFile.absolutePath
                fexEmuOk -> fexEmuFile.absolutePath
                box64Ok -> box64File.absolutePath
                wowBox64Ok -> wowBox64File.absolutePath
                else -> null
            }
            val wineRootfs = Box64WineRootfsHelper.findWineRootfs(app)
            val res = vm.displayResolution.ifBlank { "1280x720" }
            return@runCatching when {
                translatorPath != null && wineRootfs != null -> {
                    val wineBin = com.ruralerides.snapvm.engine.WineEngineFutureGuard.resolveWineBinary(wineRootfs)
                        ?.absolutePath ?: "${wineRootfs.absolutePath}/bin/wine"
                    "DISPLAY=${com.ruralerides.snapvm.engine.WineLaunchSpecBuilder.WINE_DISPLAY} WINEARCH=win64 $translatorPath $wineBin explorer.exe /desktop=SnapVM,$res winefile.exe"
                }
                translatorPath == null && wineRootfs == null ->
                    "# Android Bionic Proton 11 / 10 (Zero QEMU) • Install Box64/FEX & Proton 11 / 10 Runtime Pack in Wine → Binaries"
                translatorPath == null ->
                    "# Android Bionic Proton 11 / 10 (Zero QEMU) • Proton installed; import libbox64.so or libFEXInterpreter.so to launch"
                else ->
                    "# Android Bionic Proton 11 / 10 (Zero QEMU) • Translator ready; download Proton 11 / 10 Runtime Pack in Wine → Binaries"
            }
        }

        val qmpSock = "${app.filesDir.absolutePath}/qmp/qmp_vm_${vm.id}.sock"
        val qgaSock = "${app.filesDir.absolutePath}/qmp/qga_vm_${vm.id}.sock"
        val vncSock = if (vm.displayBackend.equals(QemuCommandBuilder.DISPLAY_VNC, true) && vm.useUnixSocketVnc) {
            "${app.filesDir.absolutePath}/vnc/vnc_vm_${vm.id}.sock"
        } else {
            null
        }
        val sharedHost = safHelper.resolveDirectoryPathForQemu(vm.sharedFolderUri)
        val engine = VirtualizationEngineRegistry.getEngine(vm.engineType)
        val plan = engine.prepareLaunchPlan(
            context = app,
            vm = vm,
            nativeLibraryDir = status.nativeLibraryDir,
            kvmAccessible = status.kvmAccessible,
            primaryImagePath = vm.primaryImageName.ifBlank { vm.primaryImageUri },
            driverIsoPath = vm.driverIsoName,
            uefiBiosPath = vm.uefiBiosName,
            qmpSocketPath = qmpSock,
            sharedFolderHostPath = sharedHost,
            kernelPath = vm.kernelName,
            initrdPath = vm.initrdName,
            dtbPath = vm.dtbName,
            guestAgentSocketPath = if (vm.guestAgentEnabled) qgaSock else null,
            qemuCapabilities = status.capabilities,
            vncUnixSocketPath = vncSock,
            loadVmTag = if (vm.autoWarmResumeEnabled) vm.warmBootSnapshotTag else null,
            sandboxSnapshotMode = false
        )
        plan.commandArgs.joinToString(" ")
    }.getOrElse { err ->
        "# ${vm.engineType} preview pending: ${err.message ?: "install required runtime components"}"
    }

    fun connectVnc(port: Int = 5900, preserveLastFrame: Boolean = false) {
        val unixSockPath = processManager.activeVncSocketPath.value
        if (!unixSockPath.isNullOrBlank()) {
            vncClient.connectUnix(
                socketPath = unixSockPath,
                fallbackHost = "127.0.0.1",
                fallbackPort = port,
                retryDurationMs = 10000L,
                preserveLastFrame = preserveLastFrame
            )
        } else {
            vncClient.connect("127.0.0.1", port, retryDurationMs = 10000L, preserveLastFrame = preserveLastFrame)
        }
    }

    fun ensureVncConnectedIfVmRunning() {
        val qgeClient = processManager.activeQgeDisplayClient.value
        if (qgeClient != null) {
            val qgeState = qgeClient.state.value
            if (qgeClient.isConnected || (qgeState.active && !qgeState.fallbackTriggered)) {
                return
            }
        }
        val state = processManager.processState.value
        val vm = virtualMachines.value.firstOrNull { it.id == processManager.activeVmId.value }
        val isHeadlessNoVnc = vm != null &&
            vm.headlessNoVnc &&
            !vm.displayBackend.equals(QemuCommandBuilder.DISPLAY_SDL_NATIVE, ignoreCase = true)
        if ((state == QemuProcessState.RUNNING || state == QemuProcessState.STARTING) &&
            vm != null &&
            !isHeadlessNoVnc
        ) {
            val vncState = vncClient.connectionState.value
            if (vncState is VncConnectionState.Disconnected || vncState is VncConnectionState.Error) {
                val unixSockPath = processManager.activeVncSocketPath.value
                if (!unixSockPath.isNullOrBlank()) {
                    vncClient.connectUnix(unixSockPath, "127.0.0.1", vm.displayPort, retryDurationMs = 5000L, preserveLastFrame = true)
                } else {
                    vncClient.connect("127.0.0.1", vm.displayPort, retryDurationMs = 5000L, preserveLastFrame = true)
                }
            }
        }
    }

    fun notifyBackgroundRunning() {
        val state = processManager.processState.value
        if (state == QemuProcessState.RUNNING || state == QemuProcessState.PAUSED || state == QemuProcessState.STARTING) {
            _statusBanner.value = "VM running in background via Foreground Service — tap notification to return"
        }
    }

    fun disconnectVnc() {
        vncClient.disconnect()
    }

    fun sendVncPointer(buttonMask: Int, x: Int, y: Int) {
        if (_workspaceMode.value == SnapVmWorkspaceMode.WINE_CONTAINERS && wineProcessManager.isWineSessionActive()) {
            wineButtonMask = buttonMask
            wineProcessManager.sendWinePointerEvent(buttonMask, x, y)
            return
        }
        val qgeClient = processManager.activeQgeDisplayClient.value
        if (qgeClient != null && qgeClient.isConnected) {
            qgeClient.sendPointerEvent(buttonMask, x, y)
            return
        }
        vncClient.sendPointerEvent(buttonMask, x, y)
    }

    fun currentVncFramebufferSize(): Pair<Int, Int> {
        val qgeClient = processManager.activeQgeDisplayClient.value
        if (qgeClient != null && qgeClient.isConnected) {
            return qgeClient.currentFramebufferSize()
        }
        return vncClient.currentFramebufferSize()
    }

    fun sendVncScroll(verticalSteps: Int, horizontalSteps: Int, x: Int, y: Int) {
        val activeQge = processManager.activeQgeDisplayClient.value?.takeIf { it.isConnected }
        val vCount = kotlin.math.abs(verticalSteps).coerceAtMost(8)
        if (vCount > 0) {
            val mask = if (verticalSteps > 0) 8 else 16 // VNC button 4 (Up) / 5 (Down)
            repeat(vCount) {
                if (activeQge != null) {
                    activeQge.sendPointerEvent(mask, x, y)
                    activeQge.sendPointerEvent(0, x, y)
                } else {
                    vncClient.sendPointerEvent(mask, x, y)
                    vncClient.sendPointerEvent(0, x, y)
                }
            }
        }
        val hCount = kotlin.math.abs(horizontalSteps).coerceAtMost(8)
        if (hCount > 0) {
            val mask = if (horizontalSteps > 0) 32 else 64 // VNC button 6 (Left) / 7 (Right)
            repeat(hCount) {
                if (activeQge != null) {
                    activeQge.sendPointerEvent(mask, x, y)
                    activeQge.sendPointerEvent(0, x, y)
                } else {
                    vncClient.sendPointerEvent(mask, x, y)
                    vncClient.sendPointerEvent(0, x, y)
                }
            }
        }
    }

    fun sendWineMultiTouch(pointers: List<WinlatorXServer.TouchPointerSample>) {
        if (wineProcessManager.isWineSessionActive()) {
            wineProcessManager.sendWineMultiTouchEvent(pointers)
        }
    }

    fun setVncPointerButtonState(buttonBit: Int, pressed: Boolean) {
        if (_workspaceMode.value == SnapVmWorkspaceMode.WINE_CONTAINERS && wineProcessManager.isWineSessionActive()) {
            wineButtonMask = if (pressed) {
                wineButtonMask or buttonBit
            } else {
                wineButtonMask and buttonBit.inv()
            }
            wineProcessManager.sendWinePointerButtonState(buttonBit, pressed)
            return
        }
        val qgeClient = processManager.activeQgeDisplayClient.value
        if (qgeClient != null && qgeClient.isConnected) {
            qgeClient.setPointerButtonState(buttonBit, pressed)
            return
        }
        vncClient.setPointerButtonState(buttonBit, pressed)
    }

    val volumeKeysMouseClicksEnabled = MutableStateFlow(true)
    val swapVolumeMouseKeys = MutableStateFlow(false)

    /**
     * Maps hardware Volume Up -> Left Mouse Click and Volume Down -> Right Mouse Click
     * whenever the user is viewing the Wine desktop viewer or VM display console.
     */
    fun handleHardwareVolumeMouseKey(keyCode: Int, isDown: Boolean, isRepeat: Boolean = false): Boolean {
        if (!_welcomeCompleted.value) return false
        val isWineViewer = _workspaceMode.value == SnapVmWorkspaceMode.WINE_CONTAINERS &&
            _wineTab.value == WineWorkspaceTab.VIEWER && wineProcessManager.isWineSessionActive()
        val isDisplayConsole = _selectedTab.value == AppTab.DISPLAY_CONSOLE
        if (!isWineViewer && !isDisplayConsole) return false
        if (!volumeKeysMouseClicksEnabled.value) return false

        val swap = swapVolumeMouseKeys.value
        val buttonBit = when (keyCode) {
            android.view.KeyEvent.KEYCODE_VOLUME_UP -> if (swap) 4 else 1
            android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> if (swap) 1 else 4
            else -> return false
        }
        if (isWineViewer) {
            if (isDown) {
                if (!isRepeat) {
                    wineProcessManager.sendWinePointerButtonState(buttonBit, true)
                }
            } else {
                wineProcessManager.sendWinePointerButtonState(buttonBit, false)
            }
        } else {
            if (isDown) {
                if (!isRepeat) setVncPointerButtonState(buttonBit, true)
            } else {
                setVncPointerButtonState(buttonBit, false)
            }
        }
        return true
    }

    private val inputKeyDiagLimiter = GuestKeyboardRouter.InputKeyDiagLimiter()
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val guestKeyDispatchDispatcher = Dispatchers.IO.limitedParallelism(1)

    private fun logInputKeyDiag(backend: GuestKeyBackend, detail: String) {
        val sessionKey = "${processManager.activeVmId.value ?: -1}:${processManager.activePid.value ?: -1}"
        val line = inputKeyDiagLimiter.formatIfAllowed(sessionKey, backend, detail) ?: return
        processManager.appendLog("SYSTEM", line)
    }

    private fun isVncAttached(): Boolean =
        vncClient.connectionState.value is com.ruralerides.snapvm.engine.VncConnectionState.Connected

    private fun isQmpAvailable(): Boolean =
        !processManager.activeQmpSocketPath.value.isNullOrBlank()

    fun sendVncKey(keysym: Int, down: Boolean) {
        if (_workspaceMode.value == SnapVmWorkspaceMode.WINE_CONTAINERS && wineProcessManager.isWineSessionActive()) {
            wineProcessManager.sendWineKeyEvent(keysym, down)
            return
        }
        val qgeClient = processManager.activeQgeDisplayClient.value
        val qgeConnected = qgeClient != null && qgeClient.isConnected
        val vncConnected = isVncAttached()
        val qmpAvailable = isQmpAvailable()
        val backend = GuestKeyboardRouter.dispatchKeyEvent(
            keysym = keysym,
            down = down,
            qgeConnected = qgeConnected,
            vncConnected = vncConnected,
            qmpAvailable = qmpAvailable,
            sendQgeKey = { sym, isDown -> qgeClient?.sendKeyEvent(sym, isDown) },
            sendVncKey = { sym, isDown -> vncClient.sendKeyEvent(sym, isDown) },
            sendQmpKey = { qcodes -> processManager.sendKeyViaQmp(qcodes, holdTimeMs = 90) }
        )
        if (down && backend != GuestKeyBackend.NONE) {
            logInputKeyDiag(backend, GuestKeyboardRouter.formatDiagDetailForKey(keysym, true))
        }
    }

    fun sendVncKeyWithModifiers(
        keysym: Int,
        ctrl: Boolean,
        alt: Boolean,
        shift: Boolean,
        superWin: Boolean
    ) {
        if (_workspaceMode.value == SnapVmWorkspaceMode.WINE_CONTAINERS && wineProcessManager.isWineSessionActive()) {
            viewModelScope.launch(guestKeyDispatchDispatcher) {
                if (ctrl) wineProcessManager.sendWineKeyEvent(0xFFE3, true)
                if (alt) wineProcessManager.sendWineKeyEvent(0xFFE9, true)
                if (shift) wineProcessManager.sendWineKeyEvent(0xFFE1, true)
                wineProcessManager.sendWineKeyEvent(keysym, true)
                delay(90L)
                wineProcessManager.sendWineKeyEvent(keysym, false)
                if (shift) wineProcessManager.sendWineKeyEvent(0xFFE1, false)
                if (alt) wineProcessManager.sendWineKeyEvent(0xFFE9, false)
                if (ctrl) wineProcessManager.sendWineKeyEvent(0xFFE3, false)
            }
            return
        }
        val qgeClient = processManager.activeQgeDisplayClient.value
        val qgeConnected = qgeClient != null && qgeClient.isConnected
        val vncConnected = isVncAttached()
        val qmpAvailable = isQmpAvailable()
        val backend = GuestKeyboardRouter.selectBackend(qgeConnected, vncConnected, qmpAvailable)
        val mods = buildString {
            if (ctrl) append('C')
            if (alt) append('A')
            if (shift) append('S')
            if (superWin) append('W')
        }
        if (backend != GuestKeyBackend.NONE) {
            logInputKeyDiag(backend, GuestKeyboardRouter.formatDiagDetailForKey(keysym, true, mods))
        }
        if (backend == GuestKeyBackend.QGE && qgeClient != null) {
            viewModelScope.launch(guestKeyDispatchDispatcher) {
                if (ctrl) qgeClient.sendKeyEvent(0xFFE3, true)
                if (alt) qgeClient.sendKeyEvent(0xFFE9, true)
                if (shift) qgeClient.sendKeyEvent(0xFFE1, true)
                if (superWin) qgeClient.sendKeyEvent(0xFFEB, true)
                qgeClient.sendKeyEvent(keysym, true)
                delay(45L)
                qgeClient.sendKeyEvent(keysym, false)
                if (superWin) qgeClient.sendKeyEvent(0xFFEB, false)
                if (shift) qgeClient.sendKeyEvent(0xFFE1, false)
                if (alt) qgeClient.sendKeyEvent(0xFFE9, false)
                if (ctrl) qgeClient.sendKeyEvent(0xFFE3, false)
            }
            return
        }
        if (backend == GuestKeyBackend.QMP) {
            val combo = GuestKeyboardRouter.qcodeComboForKeysym(keysym, ctrl, alt, shift, superWin)
            if (combo != null) {
                processManager.sendKeyViaQmp(combo, holdTimeMs = 120)
            }
            if (!ctrl && !alt && !shift && !superWin && processManager.isWithinEarlyBootWindow()) {
                val serialPayload = when (keysym) {
                    0x0020 -> " "
                    0xFF0D -> "\r"
                    0xFF1B -> "\u001B"
                    else -> ""
                }
                if (serialPayload.isNotEmpty()) {
                    processManager.sendSerialText(serialPayload)
                }
            }
            return
        }
        ensureVncConnectedIfVmRunning()
        vncClient.sendKeyClick(
            keysym = keysym,
            ctrl = ctrl,
            alt = alt,
            shift = shift,
            superWin = superWin,
            holdMs = 90L
        )
        // Also inject direct QMP hardware keystrokes for Space, Enter, navigation, and firmware keys
        if (!ctrl && !alt && !shift && !superWin) {
            val qcode = when (keysym) {
                0x0020 -> "spc"
                0xFF0D -> "ret"
                0xFF09 -> "tab"
                0xFF08 -> "backspace"
                0xFF1B -> "esc"
                0xFFBF -> "f2"
                0xFFC9 -> "f12"
                0xFFFF -> "delete"
                else -> null
            }
            if (qcode != null) {
                processManager.sendKeyViaQmp(listOf(qcode), holdTimeMs = 160)
            }
            if (processManager.isWithinEarlyBootWindow() && (keysym == 0x0020 || keysym == 0xFF0D || keysym == 0xFF1B)) {
                val serialPayload = when (keysym) {
                    0x0020 -> " "
                    0xFF0D -> "\r"
                    0xFF1B -> "\u001B"
                    else -> ""
                }
                if (serialPayload.isNotEmpty()) {
                    processManager.sendSerialText(serialPayload)
                }
            }
        }
    }

    fun sendBootAnyKeyPulse() {
        ensureVncConnectedIfVmRunning()
        vncClient.sendKeyClick(0x0020, holdMs = 140L) // Space
        vncClient.sendKeyClick(0xFF0D, holdMs = 140L) // Enter
        processManager.sendKeyViaQmp(listOf("spc"), holdTimeMs = 180)
        processManager.sendKeyViaQmp(listOf("ret"), holdTimeMs = 180)
        processManager.sendSerialText(" \r")
        processManager.appendLog("SYSTEM", "Dispatched Boot Key pulse (Space + Enter via USB HID, QMP & UEFI Serial)")
        _statusBanner.value = "Sent Boot Key pulse (Space + Enter via USB HID, QMP & Serial)"
    }

    /**
     * Sends genuine ESC + F2 hardware scancodes to the live QEMU EDK2 UEFI / SeaBIOS firmware
     * across VNC, QMP, and UEFI Serial so the user enters the REAL firmware Setup utility.
     */
    fun sendEnterRealUefiSetupPulse() {
        ensureVncConnectedIfVmRunning()
        vncClient.sendKeyClick(0xFF1B, holdMs = 140L) // ESC (EDK2 Setup)
        vncClient.sendKeyClick(0xFFBF, holdMs = 140L) // F2 (OVMF / BIOS Setup)
        processManager.sendKeyViaQmp(listOf("esc"), holdTimeMs = 180)
        processManager.sendKeyViaQmp(listOf("f2"), holdTimeMs = 180)
        processManager.sendSerialText("\u001B\u001BOQ")
        processManager.appendLog("SYSTEM", "[SnapUEFI] Sent real ESC + F2 to enter live EDK2 UEFI / BIOS Setup")
        _statusBanner.value = "Sent ESC + F2 to real QEMU UEFI/BIOS firmware"
    }

    /**
     * Sends genuine F12 + ESC hardware scancodes to the live QEMU SeaBIOS / EDK2 firmware
     * to open the REAL interactive Boot Device Menu.
     */
    fun sendRealBootMenuPulse() {
        ensureVncConnectedIfVmRunning()
        vncClient.sendKeyClick(0xFFC9, holdMs = 140L) // F12
        vncClient.sendKeyClick(0xFF1B, holdMs = 140L) // ESC (SeaBIOS Boot Menu)
        processManager.sendKeyViaQmp(listOf("f12"), holdTimeMs = 180)
        processManager.sendKeyViaQmp(listOf("esc"), holdTimeMs = 180)
        processManager.sendSerialText("\u001B[24~\u001B")
        processManager.appendLog("SYSTEM", "[SnapBIOS/UEFI] Sent real F12 + ESC to open live Boot Menu")
        _statusBanner.value = "Sent F12 + ESC to open real Boot Menu"
    }

    /**
     * One-tap creator for ANY Windows generation (Win 95/98/ME, Win 2000/XP, Win Vista/7, Win 8.1/10,
     * Win 11 x64, Win 11 ARM64) backed by REAL QEMU 11.1.4 + Real SnapUEFI/SnapBIOS + Real QCOW2 disk
     * + Real Bradley Callison SMBIOS + Real Graphical BMP Boot Splash + Real Graphics & Drivers.
     */
    fun createRealWindowsVm(generation: com.ruralerides.snapvm.engine.SnapRealFirmwareEngine.WindowsGeneration) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Ensure the real 24-bit BMP boot splash exists on disk immediately
                com.ruralerides.snapvm.engine.SnapRealFirmwareEngine.ensureBootSplashBmp(app)

                // Provision a real sparse QCOW2 virtual hard drive on-device via libqemu-img.so
                val timestamp = (System.currentTimeMillis() / 1000L) % 10000L
                val diskBaseName = "${generation.id.lowercase()}_$timestamp"
                val createdDisk = runCatching {
                    diskCreator.createVirtualDisk(
                        rawName = diskBaseName,
                        format = "QCOW2",
                        virtualSizeGb = generation.diskGb,
                        clusterSizeKb = 64,
                        preallocation = "off",
                        lazyRefcounts = true,
                        targetDirectoryTreeUri = _diskTargetDirectoryUri.value
                    )
                }.getOrNull()
                if (createdDisk != null) {
                    refreshCreatedLocalDisks()
                }

                // Auto-link real downloaded VirtIO-Win ISO for Vista / 7 / 8.1 / 10 / 11 when present
                val autoVirtioFile = if (generation != com.ruralerides.snapvm.engine.SnapRealFirmwareEngine.WindowsGeneration.WIN95_98_ME &&
                    generation != com.ruralerides.snapvm.engine.SnapRealFirmwareEngine.WindowsGeneration.WIN2000_XP_X86
                ) {
                    val f = File(File(app.filesDir, "assets"), VmAssetId.VIRTIO_WIN_DRIVER_ISO.fileName)
                    f.takeIf { it.exists() && it.length() > 0L }
                } else {
                    null
                }

                val vm = com.ruralerides.snapvm.engine.SnapRealFirmwareEngine.buildRealWindowsVmEntity(
                    generation = generation,
                    primaryDiskPath = createdDisk?.exportedSafUri ?: createdDisk?.file?.absolutePath ?: "",
                    primaryDiskName = createdDisk?.file?.name ?: "${diskBaseName}.qcow2",
                    primaryImageFormat = "QCOW2",
                    driverIsoPath = autoVirtioFile?.absolutePath,
                    driverIsoName = autoVirtioFile?.name
                )
                val insertedId = repository.insertVm(vm).toInt()
                runCatching {
                    QemuVmBundleManager.writeManifestAtomic(app.filesDir, vm.copy(id = insertedId))
                }
                val fwLabel = com.ruralerides.snapvm.engine.SnapRealFirmwareEngine.firmwareDisplayLabel(
                    vm.bootloaderMode,
                    vm.architecture
                )
                processManager.appendLog(
                    "SYSTEM",
                    "[SnapRealFirmware] Created REAL QEMU VM '${vm.name}' | $fwLabel | GPU=${vm.vgaCard} | Storage=${vm.storageController} | Disk=${vm.primaryImageName}"
                )
                _statusBanner.value = "Created '${vm.name}' (${generation.diskGb}GB QCOW2 + $fwLabel). Mount your Windows ISO & tap Play!"
            } catch (e: Exception) {
                _statusBanner.value = "Failed to create ${generation.shortLabel} VM: ${e.message}"
            }
        }
    }

    fun createFromSpecRecommendation(rec: com.ruralerides.snapvm.engine.SnappyVmFeaturePack.SpecRecommendation) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (rec.targetIsWineContainer) {
                    val envType = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.entries
                        .firstOrNull { it.id.equals(rec.wineEnvironmentType, ignoreCase = true) }
                        ?: com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING
                    val selectedRuntime = Box64WineRootfsHelper.getSelectedBionicRuntime(app)
                    val runtimeLabel = Box64WineRootfsHelper.getInstalledVersionLabel(app, selectedRuntime)
                        ?: selectedRuntime.label
                    val cfg = com.ruralerides.snapvm.engine.WineContainerConfig(
                        containerId = 0,
                        name = rec.title,
                        environmentType = envType,
                        dxWrapper = rec.wineDxWrapper,
                        screenSize = "1280x720",
                        preferredBionicRuntime = selectedRuntime.id,
                        preferredRuntimeVersionLabel = runtimeLabel
                    )
                    val entity = VirtualMachineEntity(
                        name = rec.title,
                        osFamily = "Windows",
                        engineType = VirtualizationEngineType.FEX_WINE_DXVK,
                        architecture = QemuCommandBuilder.ARCH_AARCH64,
                        cpuCores = rec.cpuCores,
                        ramLimitMb = rec.ramMb,
                        primaryImageUri = "",
                        primaryImageName = runtimeLabel,
                        primaryImageFormat = "ROOTFS",
                        primaryImageSizeBytes = 0L,
                        bootloaderMode = "WINE_USER_SPACE",
                        gpuAccelMode = "TURNIP_ZINK_DXVK",
                        displayResolution = "1280x720",
                        wineEnvironmentType = envType.id
                    )
                    createWineEnvironment(cfg, entity, launchAfterCreate = false)
                } else {
                    val stamp = (System.currentTimeMillis() / 1000L) % 10000L
                    val diskBaseName = rec.title.lowercase(java.util.Locale.US)
                        .replace(Regex("[^a-z0-9]+"), "_")
                        .trim('_')
                        .take(18)
                        .ifBlank { "ai_vm" } + "_$stamp"
                    val diskSizeGb = if (rec.osFamily.equals("Windows", ignoreCase = true)) 64 else 32
                    val createdDisk = runCatching {
                        diskCreator.createVirtualDisk(
                            rawName = diskBaseName,
                            format = "QCOW2",
                            virtualSizeGb = diskSizeGb,
                            clusterSizeKb = 64,
                            preallocation = "off",
                            lazyRefcounts = true,
                            targetDirectoryTreeUri = _diskTargetDirectoryUri.value
                        )
                    }.getOrNull()
                    if (createdDisk != null) {
                        refreshCreatedLocalDisks()
                    }
                    val useKvmHost = preFlightStatus.value.kvmAccessible &&
                        rec.architecture == QemuCommandBuilder.ARCH_AARCH64
                    val vm = VirtualMachineEntity(
                        name = rec.title,
                        osFamily = rec.osFamily,
                        engineType = rec.engineType,
                        architecture = rec.architecture,
                        cpuCores = rec.cpuCores,
                        ramLimitMb = rec.ramMb,
                        primaryImageUri = createdDisk?.exportedSafUri ?: createdDisk?.file?.absolutePath ?: "",
                        primaryImageName = createdDisk?.file?.name ?: "${diskBaseName}.qcow2",
                        primaryImageFormat = "QCOW2",
                        primaryImageSizeBytes = createdDisk?.file?.length() ?: 0L,
                        useKvmIfAvailable = useKvmHost,
                        vgaCard = rec.vgaCard,
                        gpuAccelMode = rec.gpuAccelMode,
                        virglOpenGlEs = rec.gpuAccelMode.contains("VIRGL", true) || rec.gpuAccelMode.contains("TURNIP", true),
                        turnipZinkEnabled = rec.gpuAccelMode.contains("TURNIP", true),
                        enable3dAcceleration = rec.gpuAccelMode.contains("VIRGL", true) || rec.gpuAccelMode.contains("TURNIP", true),
                        bootloaderMode = rec.bootloaderMode,
                        storageController = rec.storageController,
                        nicModel = if (rec.bootloaderMode == "SEABIOS_LEGACY") "rtl8139" else "virtio-net-pci",
                        displayResolution = if (rec.vgaCard == "std") "1024x768" else "1280x720",
                        ioThreadEnabled = rec.storageController.contains("virtio", ignoreCase = true),
                        hyperVEnlightenments = rec.osFamily.equals("Windows", ignoreCase = true) && rec.bootloaderMode != "SEABIOS_LEGACY",
                        pinPerformanceCores = true,
                        fastTrimDiscard = true,
                        performancePreset = "TURBO_MAX"
                    )
                    repository.insertVm(vm)
                    _workspaceMode.value = SnapVmWorkspaceMode.VIRTUAL_MACHINES
                    _selectedTab.value = AppTab.MACHINES
                    _statusBanner.value = "Created '${vm.name}' (${diskSizeGb}GB QCOW2 • ${vm.cpuCores} vCPU • ${vm.ramLimitMb}MB). Attach an ISO to boot!"
                }
            } catch (e: Exception) {
                _statusBanner.value = "Failed to provision '${rec.title}': ${e.message}"
            }
        }
    }

    fun exportRealFirmwareRomKitToUri(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val splashBytes = com.ruralerides.snapvm.engine.SnapRealFirmwareEngine
                    .ensureBootSplashBmp(app)
                    ?.takeIf { it.exists() }
                    ?.readBytes()
                val zipBytes = com.ruralerides.snapvm.engine.SnapRealFirmwareEngine
                    .buildCustomFirmwareRomKitZip(splashBytes)
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(zipBytes)
                    out.flush()
                }
                _statusBanner.value = "Exported Real SnapUEFI/SnapBIOS EDK2 + SeaBIOS ROM Build Kit (${zipBytes.size / 1024} KB)"
            } catch (e: Exception) {
                _statusBanner.value = "Firmware ROM kit export failed: ${e.message}"
            }
        }
    }

    fun sendVncText(text: String) {
        if (text.isEmpty()) return
        if (_workspaceMode.value == SnapVmWorkspaceMode.WINE_CONTAINERS && wineProcessManager.isWineSessionActive()) {
            viewModelScope.launch(guestKeyDispatchDispatcher) {
                for (ch in text) {
                    val keysym = GuestKeyboardRouter.keysymForChar(ch)
                    wineProcessManager.sendWineKeyEvent(keysym, true)
                    delay(12L)
                    wineProcessManager.sendWineKeyEvent(keysym, false)
                }
            }
            return
        }
        val qgeClient = processManager.activeQgeDisplayClient.value
        val qgeConnected = qgeClient != null && qgeClient.isConnected
        val vncConnected = isVncAttached()
        val qmpAvailable = isQmpAvailable()
        val selected = GuestKeyboardRouter.selectBackend(qgeConnected, vncConnected, qmpAvailable)
        if (selected != GuestKeyBackend.NONE) {
            logInputKeyDiag(selected, GuestKeyboardRouter.formatDiagDetailForText(text))
        }
        when (selected) {
            GuestKeyBackend.QGE -> {
                if (qgeClient != null) {
                    viewModelScope.launch(guestKeyDispatchDispatcher) {
                        GuestKeyboardRouter.dispatchText(
                            text = text,
                            qgeConnected = true,
                            vncConnected = vncConnected,
                            qmpAvailable = qmpAvailable,
                            sendQgeKey = { sym, isDown -> qgeClient.sendKeyEvent(sym, isDown) },
                            sendVncText = { vncClient.sendTextString(it) },
                            sendQmpText = { processManager.typeTextViaQmp(it) },
                            sleepBetweenEvents = { Thread.sleep(8L) }
                        )
                    }
                }
            }
            GuestKeyBackend.VNC -> vncClient.sendTextString(text)
            GuestKeyBackend.QMP -> processManager.typeTextViaQmp(text)
            GuestKeyBackend.NONE -> {
                ensureVncConnectedIfVmRunning()
                vncClient.sendTextString(text)
            }
        }
    }

    fun sendSerialText(text: String) {
        processManager.sendSerialText(text)
    }

    fun sendVncCtrlAltDel() {
        if (_workspaceMode.value == SnapVmWorkspaceMode.WINE_CONTAINERS && wineProcessManager.isWineSessionActive()) {
            sendVncKeyWithModifiers(0xFFFF, ctrl = true, alt = true, shift = false, superWin = false)
            return
        }
        ensureVncConnectedIfVmRunning()
        vncClient.sendCtrlAltDel()
        processManager.sendKeyViaQmp(listOf("ctrl", "alt", "delete"), holdTimeMs = 150)
    }

    fun clearConsoleLogs() {
        processManager.clearLogs()
    }

    fun copyCrashLogsToClipboard(context: Context) {
        val report = processManager.buildExportableCrashReport()
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("SnapVM QEMU Diagnostic Report", report))
        _statusBanner.value = "Copied QEMU diagnostic & crash report to clipboard"
    }

    fun shareCrashLogs(context: Context) {
        val report = processManager.buildExportableCrashReport()
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "SnapVM Studio QEMU Diagnostic Report")
            putExtra(Intent.EXTRA_TEXT, report)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(Intent.createChooser(shareIntent, "Export QEMU Logs").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }.onFailure { err ->
            _statusBanner.value = "Unable to open share sheet: ${err.message}"
        }
    }

    // ==================== v2.0 Power Tools, Warm-Boot, Share Server, USB/Mic, External Display ====================

    fun saveWarmBootAndExit(vm: VirtualMachineEntity? = null) {
        val target = vm
            ?: virtualMachines.value.firstOrNull { it.id == activeVmId.value }
            ?: return
        val tag = "warm_vm_${target.id}"
        _statusBanner.value = "Freezing RAM & CPU state to '$tag'..."
        processManager.saveWarmStateAndQuit(tag) { res ->
            if (res.success) {
                viewModelScope.launch(Dispatchers.IO) {
                    repository.updateVm(target.copy(warmBootSnapshotTag = tag, autoWarmResumeEnabled = true))
                }
                _statusBanner.value = "Saved Warm-Boot state ('$tag') — next boot resumes in ~3s!"
            } else {
                _statusBanner.value = "Warm-Boot save failed: ${res.message}"
            }
        }
    }

    fun clearWarmBootTag(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateVm(vm.copy(warmBootSnapshotTag = ""))
            _statusBanner.value = "Cleared saved Warm-Boot checkpoint for '${vm.name}'"
        }
    }

    fun setRenderScale(scale: Float) {
        val clamped = if (scale < 0.9f) 0.75f else 1.0f
        vncClient.setRenderScale(clamped)
        prefs.edit().putFloat("default_render_scale", clamped).apply()
        val activeVm = virtualMachines.value.firstOrNull { it.id == activeVmId.value }
        if (activeVm != null) {
            viewModelScope.launch(Dispatchers.IO) {
                repository.updateVm(activeVm.copy(displayRenderScale = clamped))
            }
        }
        _statusBanner.value = if (clamped < 1.0f) {
            "Surface Render Scale: 0.75x HWC Perf Upscale"
        } else {
            "Surface Render Scale: 1.0x Native Pixel Crispness"
        }
    }

    fun launchVmById(vmId: Int, optionalGuestCommand: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val vm = virtualMachines.value.firstOrNull { it.id == vmId }
                ?: AppDatabase.getDatabase(getApplication()).virtualMachineDao().getVmById(vmId)
            if (vm != null) {
                withContext(Dispatchers.Main) {
                    launchVm(vm)
                }
                val cleanCmd = optionalGuestCommand?.trim().orEmpty()
                if (cleanCmd.isNotBlank()) {
                    delay(1800L)
                    launchWindowsProgramInWine(vm, cleanCmd)
                }
            } else {
                _statusBanner.value = "Pinned VM (#$vmId) was not found"
            }
        }
    }

    fun toggleLanDropPortal(enable: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (enable) {
                val activeVmFolder = virtualMachines.value.firstOrNull { it.id == activeVmId.value }?.sharedFolderUri
                val res = shareServer.start(
                    rootPathOrTreeUri = activeVmFolder,
                    bindAllInterfaces = true
                )
                res.onSuccess { port ->
                    val lanUrl = shareServer.lanDropUrl.value
                    lanNsdEngine.registerSnapVmService(
                        serviceName = "SnapVM-${android.os.Build.MODEL.take(18)}",
                        port = port,
                        kind = com.ruralerides.snapvm.engine.LanPeerServiceKind.SNAPVM_STUDIO,
                        txtAttributes = mapOf("portal" to lanUrl, "proto" to "http")
                    )
                    _statusBanner.value = "LAN Drop Portal live: $lanUrl"
                }.onFailure { err ->
                    _statusBanner.value = "LAN Drop start failed: ${err.message}"
                }
            } else {
                lanNsdEngine.unregisterAll()
                shareServer.stop()
                _statusBanner.value = "LAN Drop Portal stopped"
            }
        }
    }

    fun toggleLanNsdDiscovery(enable: Boolean) {
        if (enable) {
            lanNsdEngine.startDiscovery()
        } else {
            lanNsdEngine.stopDiscovery()
        }
    }

    fun openLanPeer(context: Context, peer: com.ruralerides.snapvm.engine.DiscoveredLanPeer) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(peer.targetUri)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(intent)
        }.onFailure {
            _statusBanner.value = "No external handler for ${peer.targetUri}"
        }
    }

    fun setBalloonMemoryViaQmp(targetMb: Int) {
        processManager.setBalloonMemoryViaQmp(targetMb) { res ->
            _statusBanner.value = res.message
            refreshLiveInspector()
        }
    }

    fun hotPlugUsbFileViaQmp(uri: Uri) {
        safHelper.persistUriPermission(uri)
        processManager.hotPlugUsbDriveViaQmp(uri.toString()) { res ->
            _statusBanner.value = res.message
            refreshLiveInspector()
        }
    }

    fun hotUnplugUsbViaQmp() {
        processManager.hotUnplugUsbDriveViaQmp { res ->
            _statusBanner.value = res.message
            refreshLiveInspector()
        }
    }

    fun pinWineAppTileToHome(
        context: Context,
        vm: VirtualMachineEntity,
        app: com.ruralerides.snapvm.engine.InstalledWineApp
    ) {
        com.ruralerides.snapvm.engine.WineAppTileCoordinator
            .requestPinWineAppShortcut(context, vm, app)
            .onSuccess { msg -> _statusBanner.value = msg }
            .onFailure { err -> _statusBanner.value = err.message ?: "Unable to pin shortcut" }
    }

    fun buildQuickTelemetryForEntity(entity: VirtualMachineEntity?): com.ruralerides.snapvm.engine.SnappyContextPacker.TelemetryInput {
        val specs = _hostSpecs.value
        val logs = consoleLogs.value.takeLast(60).map { it.text }
        val isVm = entity != null &&
            !WineContainerConfigStore.isWineEnvironment(entity) &&
            entity.engineType != VirtualizationEngineType.FEX_WINE_DXVK
        val vncRunning = vncConnectionState.value is VncConnectionState.Connected
        val wineMetrics = wineLivePerfMetrics.value
        return com.ruralerides.snapvm.engine.SnappyContextPacker.TelemetryInput(
            containerId = entity?.id ?: 0,
            containerName = entity?.name ?: "SnapVM Session",
            liveFps = if (vncCurrentFps.value > 0) vncCurrentFps.value.toFloat() else wineMetrics.fps,
            frameTimeMs = wineMetrics.frameTimeMs,
            freeRamMb = specs.availableRamMb.coerceAtLeast(256),
            thermalStatus = thermalThrottleStatus.value.thermalStatusLabel,
            lastExitCode = lastExitCode.value,
            wineLogLines = logs,
            isVmMode = isVm,
            vmArchitecture = entity?.architecture.orEmpty(),
            vmOsFamily = entity?.osFamily.orEmpty(),
            vmEngineType = entity?.engineType.orEmpty(),
            vmCpuCores = entity?.cpuCores ?: 0,
            vmRamLimitMb = entity?.ramLimitMb ?: 0,
            vmGpuAccelMode = entity?.gpuAccelMode.orEmpty(),
            vmVgaCard = entity?.vgaCard.orEmpty(),
            vmBootloaderMode = entity?.bootloaderMode.orEmpty(),
            vmStorageController = entity?.storageController.orEmpty(),
            vmNicModel = entity?.nicModel.orEmpty(),
            vmVncConnected = vncRunning
        )
    }

    fun startVoiceCopilotForEntity(
        entity: VirtualMachineEntity?,
        captureBitmap: () -> Bitmap?
    ) {
        voiceAutoTunerEngine.ensureTtsInitialized()
        voiceAutoTunerEngine.startListening { transcript ->
            val appCtx = getApplication<Application>()
            viewModelScope.launch(Dispatchers.IO) {
                _ultraAiBusy.value = true
                val settings = com.ruralerides.snapvm.engine.SnappyContextPacker.loadSettings(appCtx)
                val telemetry = buildQuickTelemetryForEntity(entity)
                val response = com.ruralerides.snapvm.engine.SnappyVoiceAndAutoTunerEngine
                    .runLiveVisionScreenInspection(
                        bitmap = captureBitmap(),
                        promptQuestion = transcript,
                        telemetry = telemetry,
                        settings = settings
                    )
                _ultraAiLatestResponse.value = response
                _ultraAiBusy.value = false
                withContext(Dispatchers.Main) {
                    voiceAutoTunerEngine.speakSummary(response.spokenSummary)
                }
            }
        }
    }

    fun stopVoiceCopilot() {
        voiceAutoTunerEngine.stopListening()
    }

    fun toggleSpeakLatestUltraSummary() {
        val vs = voiceAutoTunerEngine.voiceState.value
        if (vs.isSpeaking) {
            voiceAutoTunerEngine.stopSpeaking()
        } else {
            val txt = _ultraAiLatestResponse.value?.spokenSummary.orEmpty()
            if (txt.isNotBlank()) voiceAutoTunerEngine.speakSummary(txt)
        }
    }

    fun inspectLiveScreenWithVision(entity: VirtualMachineEntity?, bitmap: Bitmap?) {
        val appCtx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            _ultraAiBusy.value = true
            val settings = com.ruralerides.snapvm.engine.SnappyContextPacker.loadSettings(appCtx)
            val telemetry = buildQuickTelemetryForEntity(entity)
            val response = com.ruralerides.snapvm.engine.SnappyVoiceAndAutoTunerEngine
                .runLiveVisionScreenInspection(
                    bitmap = bitmap,
                    promptQuestion = "Inspect this live screen frame and give concise diagnostics and next fix.",
                    telemetry = telemetry,
                    settings = settings
                )
            _ultraAiLatestResponse.value = response
            _ultraAiBusy.value = false
        }
    }

    fun runLiveAutoTuner(entity: VirtualMachineEntity?) {
        val target = entity ?: return
        val appCtx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            _ultraAiBusy.value = true
            val telemetry = buildQuickTelemetryForEntity(target)
            val proposal = com.ruralerides.snapvm.engine.SnappyVoiceAndAutoTunerEngine
                .evaluateLiveAutoTuneProposal(telemetry)
            val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${target.id}").apply { mkdirs() }
            val cfg = WineContainerConfigStore.loadOrCreate(appCtx, target)
            val execCtx = com.ruralerides.snapvm.engine.SnappyActionExecutor.ExecutionContext(
                context = appCtx,
                filesDir = appCtx.filesDir,
                containerId = target.id,
                containerName = target.name,
                prefixDir = prefixDir,
                config = cfg,
                freeRamMb = telemetry.freeRamMb,
                vmEntity = target,
                hostSpecs = _hostSpecs.value,
                recentLogLines = telemetry.wineLogLines,
                onUpdateVmEntity = { updated -> repository.updateVm(updated) },
                onVmActionCallback = { actionId, vmEntity -> handleVmAiAction(actionId, vmEntity) }
            )
            val res = com.ruralerides.snapvm.engine.SnappyActionExecutor.executePlaybook(execCtx, proposal.steps)
            _ultraAiBusy.value = false
            _statusBanner.value = res.summary
        }
    }

    fun rollbackLastSnappyPlaybook(entity: VirtualMachineEntity) {
        val appCtx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${entity.id}")
            val (_, msg) = com.ruralerides.snapvm.engine.SnappyActionExecutor.rollbackLastPlaybook(
                filesDir = appCtx.filesDir,
                containerId = entity.id,
                prefixDir = prefixDir
            )
            _statusBanner.value = msg
        }
    }

    fun pinVmShortcutToHome(context: Context, vm: VirtualMachineEntity) {
        try {
            if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
                _statusBanner.value = "Home launcher does not support pinning shortcuts"
                return
            }
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                action = MainActivity.ACTION_LAUNCH_PINNED_VM
                putExtra(MainActivity.EXTRA_LAUNCH_VM_ID, vm.id)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val shortcut = ShortcutInfoCompat.Builder(context, "snapvm_vm_${vm.id}")
                .setShortLabel(vm.name.take(18).ifBlank { "SnapVM" })
                .setLongLabel("Launch ${vm.name}")
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(launchIntent)
                .build()
            val ok = ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
            _statusBanner.value = if (ok) {
                "Pin shortcut requested for '${vm.name}'"
            } else {
                "Unable to request Home Screen shortcut"
            }
        } catch (e: Exception) {
            _statusBanner.value = "Pin shortcut failed: ${e.message}"
        }
    }

    fun convertVmDiskAndAttach(vm: VirtualMachineEntity, targetFormat: String) {
        if (_diskOperationProgress.value.isRunning) {
            _statusBanner.value = "Another disk conversion or compact operation is already running"
            return
        }
        val rawPath = vm.primaryImageUri
        if (rawPath.isBlank() || rawPath.startsWith("content://")) {
            _statusBanner.value = "Select a local virtual disk or copy to filesDir/disks first to convert format"
            return
        }
        val app = getApplication<Application>()
        val taskId = "convert_vm_${vm.id}_${System.currentTimeMillis()}"
        val cancelFlag = AtomicBoolean(false)
        activeDiskOperationCancelFlag = cancelFlag
        val normalizedExt = QemuDiskCreator.targetExtensionForFormat(targetFormat).uppercase()
        val displayDiskName = vm.primaryImageName.ifBlank { java.io.File(rawPath).name }
        _statusBanner.value = "Converting '$displayDiskName' -> .$normalizedExt via qemu-img..."
        _diskOperationProgress.value = DiskOperationProgress(
            isRunning = true,
            operationTitle = "Converting ${vm.name} -> .$normalizedExt",
            sourceName = displayDiskName,
            targetFormat = normalizedExt,
            progressPercent = 0,
            detailMessage = "Starting qemu-img convert ($displayDiskName -> .$normalizedExt)..."
        )
        LiveUpdateProgressNotificationManager.registerCancelHandler(taskId) { cancelFlag.set(true) }
        LiveUpdateProgressNotificationManager.postProgress(
            app, taskId, "Converting $displayDiskName", "Starting conversion -> .$normalizedExt", 0
        )
        viewModelScope.launch(Dispatchers.IO) {
            val outFile = diskCreator.resolveConvertedDiskFile(rawPath, targetFormat)
            val (ok, msg) = diskCreator.convertVirtualDisk(
                sourcePath = rawPath,
                targetFormat = targetFormat,
                onProgress = { pct, detail ->
                    _diskOperationProgress.value = _diskOperationProgress.value.copy(
                        isRunning = true,
                        progressPercent = pct.coerceIn(0, 100),
                        detailMessage = detail
                    )
                    LiveUpdateProgressNotificationManager.postProgress(
                        app, taskId, "Converting $displayDiskName", detail, pct
                    )
                },
                cancelFlag = cancelFlag
            )
            activeDiskOperationCancelFlag = null
            if (ok && outFile.exists()) {
                val info = diskParser.inspectFile(outFile)
                val resolvedFormat = when {
                    normalizedExt == "IMG" -> "IMG"
                    normalizedExt == "RAW" -> "RAW"
                    else -> info.detectedFormat
                }
                repository.updateVm(
                    vm.copy(
                        primaryImageUri = outFile.absolutePath,
                        primaryImageName = outFile.name,
                        primaryImageFormat = resolvedFormat,
                        primaryImageSizeBytes = info.virtualSizeBytes.coerceAtLeast(info.physicalSizeBytes),
                        warmBootSnapshotTag = ""
                    )
                )
            }
            refreshCreatedLocalDisks()
            _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
            _diskOperationProgress.value = DiskOperationProgress(
                isRunning = false,
                operationTitle = if (ok) "Converted & Attached .$normalizedExt" else "Conversion ${if (cancelFlag.get()) "Cancelled" else "Failed"}",
                sourceName = displayDiskName,
                targetFormat = normalizedExt,
                progressPercent = if (ok) 100 else _diskOperationProgress.value.progressPercent,
                detailMessage = msg,
                isCompleted = ok,
                isError = !ok
            )
            LiveUpdateProgressNotificationManager.postCompleted(app, taskId, "Disk Conversion", msg, ok)
            processManager.appendLog(if (ok) "SYSTEM" else "STDERR", msg)
            _statusBanner.value = msg
        }
    }

    fun startShareServer(rootPathOrTreeUri: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val activeVmFolder = virtualMachines.value.firstOrNull { it.id == activeVmId.value }?.sharedFolderUri
            val chosen = rootPathOrTreeUri ?: activeVmFolder
            val res = shareServer.start(chosen)
            res.onSuccess { port ->
                processManager.appendLog(
                    "SYSTEM",
                    "[SHARE] HTTP/WebDAV active: http://10.0.2.2:$port & \\\\10.0.2.2@$port\\DavWWWRoot"
                )
                _statusBanner.value = "Share Server live on guest http://10.0.2.2:$port"
            }.onFailure { err ->
                _statusBanner.value = "Share Server failed: ${err.message}"
            }
        }
    }

    fun stopShareServer() {
        shareServer.stop()
        _statusBanner.value = "Host-to-Guest Share Server stopped"
    }

    fun refreshShareServerFiles() {
        shareServer.refreshFiles()
    }

    fun uploadUriToShareServer(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val (name, _) = safHelper.queryUriDisplayNameAndSize(uri)
            val bytes = try {
                app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (_: Exception) {
                null
            }
            if (bytes == null) {
                _statusBanner.value = "Unable to read '$name' for shared folder upload"
                return@launch
            }
            if (!shareServer.isRunning.value) {
                shareServer.start(null)
            }
            shareServer.writeHostFile(name, bytes).onSuccess { savedName ->
                _statusBanner.value = "Copied '$savedName' to Shared Folder -> ${shareServer.guestHttpUrl.value}"
            }.onFailure { err ->
                _statusBanner.value = "Share upload failed: ${err.message}"
            }
        }
    }

    fun deleteShareServerFile(relativePath: String) {
        viewModelScope.launch(Dispatchers.IO) {
            shareServer.deleteHostFile(relativePath)
        }
    }

    fun refreshUsbDevices() {
        runCatching {
            _usbDevices.value = usbHelper.enumerateDevices()
        }
    }

    fun requestUsbPermission(deviceId: Int) {
        val granted = usbHelper.requestPermissionForDevice(deviceId) { dev, allowed ->
            refreshUsbDevices()
            _statusBanner.value = if (allowed) {
                "USB OTG authorized: ${dev.displayLabel}"
            } else {
                "USB permission denied for ${dev.displayLabel}"
            }
        }
        if (granted) {
            refreshUsbDevices()
        }
    }

    fun setMicPassthrough(enabled: Boolean) {
        if (enabled) {
            val ok = micBridge.startCapture()
            if (ok) {
                processManager.appendLog("SYSTEM", "[MIC] Started 16kHz PCM microphone capture bridge")
                _statusBanner.value = "Host microphone bridge active (16kHz PCM)"
            } else {
                _statusBanner.value = "Microphone capture requires RECORD_AUDIO permission"
            }
        } else {
            micBridge.stopCapture()
            _statusBanner.value = "Host microphone bridge stopped"
        }
    }

    fun runBox64QuickElf(binaryPath: String, argsString: String = "") {
        val app = getApplication<Application>()
        val cleanPath = binaryPath.trim()
        if (cleanPath.isBlank()) {
            _statusBanner.value = "Enter a Linux ELF path to test Box64 / QEMU-User"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val output = SystemToolsRunner.runBox64OrQemuUserBinary(
                context = app,
                preferBox64 = true,
                targetElfPath = cleanPath,
                extraArgs = argsString
            )
            _box64RunnerOutput.value = output
            processManager.appendLog("SYSTEM", "[USER-BIN] $output")
            _statusBanner.value = "Executed ${java.io.File(cleanPath).name}"
        }
    }

    private var displayListener: DisplayManager.DisplayListener? = null

    private fun registerDisplayListener() {
        displayListener?.let { old -> runCatching { displayManager?.unregisterDisplayListener(old) } }
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = refreshExternalDisplays()
            override fun onDisplayRemoved(displayId: Int) = refreshExternalDisplays()
            override fun onDisplayChanged(displayId: Int) = refreshExternalDisplays()
        }
        val registered = runCatching {
            displayManager?.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
            displayManager != null
        }.getOrDefault(false)
        if (registered) {
            displayListener = listener
        }
    }

    fun refreshExternalDisplays() {
        runCatching {
            val app = getApplication<Application>()
            val list = ExternalDisplayHelper.listExternalDisplays(app)
            _externalDisplays.value = list
            if (list.isEmpty() && _isExternalDisplayProjected.value) {
                _isExternalDisplayProjected.value = false
                _activeExternalDisplayId.value = null
            }
        }
    }

    fun toggleExternalDisplayProjection(targetDisplayId: Int? = null) {
        val displays = ExternalDisplayHelper.listExternalDisplays(getApplication())
        _externalDisplays.value = displays
        if (_isExternalDisplayProjected.value) {
            _isExternalDisplayProjected.value = false
            _activeExternalDisplayId.value = null
            _statusBanner.value = "Returned VM display to phone screen"
            return
        }
        val chosen = displays.firstOrNull { targetDisplayId == null || it.displayId == targetDisplayId }
        if (chosen == null) {
            _statusBanner.value = "Connect a USB-C / HDMI or wireless external display first"
            return
        }
        _activeExternalDisplayId.value = chosen.displayId
        _isExternalDisplayProjected.value = true
        _cursorMode.value = CursorInputMode.TRACKPAD_RELATIVE
        _statusBanner.value = "Projected VM display to '${chosen.name}' — phone is now a Touchpad"
    }

    fun sendRelativePointerDelta(dx: Float, dy: Float, buttonMask: Int) {
        val activeQge = processManager.activeQgeDisplayClient.value?.takeIf { it.isConnected }
        val (fbW, fbH) = if (activeQge != null) activeQge.currentFramebufferSize() else vncClient.currentFramebufferSize()
        if (fbW <= 0 || fbH <= 0) return
        val cal = _touchCalibration.value
        externalTouchpadAccel.speedScale = cal.pointerSpeedScale
        externalTouchpadAccel.accelerationEnabled = cal.trackpadAcceleration
        val now = android.os.SystemClock.uptimeMillis()
        val dt = if (lastExternalDeltaAtMs == 0L) 16L else (now - lastExternalDeltaAtMs).coerceIn(4L, 50L)
        lastExternalDeltaAtMs = now
        val density = getApplication<Application>().resources.displayMetrics.density.coerceAtLeast(1f)
        val (stepX, stepY) = externalTouchpadAccel.updateTrackpadDelta(
            dxPx = dx,
            dyPx = dy,
            density = density,
            fbWidth = fbW,
            fbHeight = fbH,
            dtMs = dt
        )
        capturedCursorX = (capturedCursorX + stepX).coerceIn(0f, (fbW - 1).toFloat())
        capturedCursorY = (capturedCursorY + stepY).coerceIn(0f, (fbH - 1).toFloat())
        if (activeQge != null) {
            activeQge.sendPointerEvent(buttonMask, capturedCursorX.toInt(), capturedCursorY.toInt())
        } else {
            vncClient.sendPointerEvent(buttonMask, capturedCursorX.toInt(), capturedCursorY.toInt())
        }
    }

    fun addCustomMacro(label: String, rawCombo: String) {
        val cleanLabel = label.trim()
        val qcodes = rawCombo.trim()
            .split(Regex("[+,\\s]+"))
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        if (cleanLabel.isEmpty() || qcodes.isEmpty()) return
        val newMacro = CustomKeyMacro(
            id = "macro_${System.currentTimeMillis()}",
            label = cleanLabel,
            qcodes = qcodes
        )
        val updated = _customMacros.value + newMacro
        _customMacros.value = updated
        saveCustomMacrosToPrefs(updated)
        _statusBanner.value = "Saved custom macro '$cleanLabel' (${qcodes.joinToString("+")})"
    }

    fun deleteCustomMacro(macroId: String) {
        val updated = _customMacros.value.filterNot { it.id == macroId }
        _customMacros.value = updated
        saveCustomMacrosToPrefs(updated)
    }

    fun sendCustomMacro(macro: CustomKeyMacro) {
        ensureVncConnectedIfVmRunning()
        processManager.sendKeyViaQmp(macro.qcodes, holdTimeMs = 150) { res ->
            if (!res.success && macro.qcodes.isNotEmpty()) {
                val lastKey = macro.qcodes.last()
                val sym = when (lastKey) {
                    "ret", "enter" -> 0xFF0D
                    "esc" -> 0xFF1B
                    "tab" -> 0xFF09
                    "spc", "space" -> 0x0020
                    "delete", "del" -> 0xFFFF
                    else -> if (lastKey.length == 1) lastKey[0].code else 0x0020
                }
                val ctrl = macro.qcodes.any { it.contains("ctrl") }
                val alt = macro.qcodes.any { it.contains("alt") }
                val shift = macro.qcodes.any { it.contains("shift") }
                val win = macro.qcodes.any { it.contains("meta") || it == "win" || it == "super" }
                vncClient.sendKeyClick(sym, ctrl = ctrl, alt = alt, shift = shift, superWin = win)
            }
        }
        _statusBanner.value = "Sent macro: ${macro.label}"
    }

    private fun loadCustomMacrosFromPrefs(): List<CustomKeyMacro> {
        val raw = prefs.getString("custom_key_macros_json", null)
        if (raw.isNullOrBlank()) {
            return listOf(
                CustomKeyMacro("builtin_taskmgr", "Task Mgr", listOf("ctrl", "shift", "esc")),
                CustomKeyMacro("builtin_alttab", "Alt+Tab", listOf("alt", "tab")),
                CustomKeyMacro("builtin_winx", "Win+X", listOf("meta_l", "x")),
                CustomKeyMacro("builtin_winr", "Run (Win+R)", listOf("meta_l", "r"))
            )
        }
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val codesArr = obj.optJSONArray("qcodes") ?: JSONArray()
                val codes = (0 until codesArr.length()).mapNotNull { j -> codesArr.optString(j).takeIf { it.isNotBlank() } }
                CustomKeyMacro(
                    id = obj.optString("id"),
                    label = obj.optString("label"),
                    qcodes = codes
                ).takeIf { it.id.isNotBlank() && it.label.isNotBlank() && it.qcodes.isNotEmpty() }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveCustomMacrosToPrefs(list: List<CustomKeyMacro>) {
        val arr = JSONArray()
        list.forEach { macro ->
            val obj = JSONObject()
            obj.put("id", macro.id)
            obj.put("label", macro.label)
            val codes = JSONArray()
            macro.qcodes.forEach { codes.put(it) }
            obj.put("qcodes", codes)
            arr.put(obj)
        }
        prefs.edit().putString("custom_key_macros_json", arr.toString()).apply()
    }

    // ==================== SnapVM Studio v2.0 Final Master Upgrade & Infinity Pack ====================

    fun setDisplayShaderFilter(filter: DisplayShaderFilter) {
        _displayShaderFilter.value = filter
        prefs.edit().putString("display_shader_filter", filter.id).apply()
        _statusBanner.value = "Display Filter: ${filter.label}"
    }

    fun setArrSyncEnabled(enabled: Boolean) {
        _arrSyncEnabled.value = enabled
        prefs.edit().putBoolean("arr_sync_enabled", enabled).apply()
        _statusBanner.value = if (enabled) "Adaptive Refresh Rate (ARR) Sync enabled" else "Adaptive Refresh Rate Sync disabled"
    }

    fun setHapticsEnabled(enabled: Boolean) {
        _hapticsEnabled.value = enabled
        prefs.edit().putBoolean("haptics_enabled", enabled).apply()
        if (enabled) tactileHaptics.performKeyClick()
        _statusBanner.value = if (enabled) "Tactile Haptic Feedback enabled" else "Tactile Haptic Feedback muted"
    }

    fun triggerKeyHaptic() {
        if (_hapticsEnabled.value) tactileHaptics.performKeyClick()
    }

    fun triggerGamepadHaptic(heavy: Boolean = false) {
        if (_hapticsEnabled.value) tactileHaptics.performGamepadTrigger(heavy)
    }

    fun setAutoSuspendOnLockEnabled(enabled: Boolean) {
        _autoSuspendOnLockEnabled.value = enabled
        prefs.edit().putBoolean("auto_suspend_on_lock", enabled).apply()
        _statusBanner.value = if (enabled) "Auto-Suspend on screen lock / call enabled" else "Auto-Suspend on screen lock disabled"
    }

    fun onHostScreenLockedOrCall() {
        if (_autoSuspendOnLockEnabled.value && processManager.processState.value == QemuProcessState.RUNNING) {
            processManager.pauseActiveVmViaQmp()
            processManager.appendLog("SYSTEM", "[POWER] Auto-Suspended VM on screen lock / incoming call")
        }
    }

    fun onHostAppBackgroundChanged(isBackground: Boolean) {
        val activeVm = virtualMachines.value.firstOrNull { it.id == activeVmId.value }
        processManager.onAppBackgroundStateChanged(isBackground, activeVm)
    }

    fun setKioskPin(pin: String) {
        val cleaned = pin.filter { it.isDigit() }.take(8)
        _kioskPinCode.value = cleaned
        prefs.edit().putString("kiosk_pin_code", cleaned).apply()
        _statusBanner.value = if (cleaned.isNotEmpty()) "Kiosk Mode PIN updated" else "Kiosk Mode PIN cleared"
    }

    fun lockKioskMode() {
        if (_kioskPinCode.value.isBlank()) {
            _statusBanner.value = "Set a 4-digit Kiosk PIN first"
            return
        }
        _kioskLocked.value = true
        _isImmersiveFullscreen.value = true
        _statusBanner.value = "Kiosk / Demo Lock active — enter PIN to exit"
    }

    fun unlockKioskMode(enteredPin: String): Boolean {
        val ok = enteredPin.trim() == _kioskPinCode.value
        if (ok) {
            _kioskLocked.value = false
            _statusBanner.value = "Kiosk Mode unlocked"
        }
        return ok
    }

    fun selectVirtualMonitor(index: Int) {
        _activeMonitorIndex.value = index.coerceIn(0, 1)
        _statusBanner.value = "Switched active virtual display to Monitor ${_activeMonitorIndex.value + 1}"
    }

    fun launchVmInSecondSlot(vm: VirtualMachineEntity, luksPassphrase: String? = null) {
        val app = getApplication<Application>()
        if (!SnapVmRuntimeHost.hasAvailableRamForDualVm(app, vm.ramLimitMb)) {
            _statusBanner.value = "Low free RAM for Dual-VM Slot 2 (${vm.ramLimitMb} MB needed + 512 MB headroom)"
            return
        }
        val slot2Vm = vm.copy(
            displayPort = if (vm.displayPort == 5900) 5901 else vm.displayPort + 1,
            useUnixSocketVnc = false
        )
        secondaryProcessManager.launchVm(slot2Vm, luksPassphrase = luksPassphrase)
        _activeSlotIndex.value = 1
        _selectedTab.value = AppTab.DISPLAY_CONSOLE
        _statusBanner.value = "Launched '${vm.name}' in Dual-VM Slot 2 (VNC :${slot2Vm.displayPort})"
        viewModelScope.launch(Dispatchers.IO) {
            delay(250L)
            secondaryVncClient.connect("127.0.0.1", slot2Vm.displayPort, retryDurationMs = 12000L)
        }
    }

    fun switchActiveVmSlot(slotIndex: Int) {
        _activeSlotIndex.value = slotIndex.coerceIn(0, 1)
        _statusBanner.value = "Focused VM Slot ${_activeSlotIndex.value + 1}"
    }

    fun stopSecondarySlotVm(force: Boolean = false) {
        secondaryVncClient.disconnect()
        secondaryProcessManager.stopActiveVm(force = force) { msg -> _statusBanner.value = msg }
        if (_activeSlotIndex.value == 1) _activeSlotIndex.value = 0
    }

    fun autoFixAndRelaunchVm() {
        val diagnosis = processManager.crashDiagnosis.value ?: return
        val vm = processManager.lastLaunchedVm.value
            ?: virtualMachines.value.firstOrNull { it.id == activeVmId.value }
            ?: return
        viewModelScope.launch(Dispatchers.IO) {
            processManager.cleanStaleSocketFiles()
            val fixedVm = QemuCrashAnalyzer.applyAutoFix(vm, diagnosis.category)
            repository.updateVm(fixedVm)
            processManager.dismissCrashDiagnosis()
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Auto-Fix applied (${diagnosis.category.autoFixLabel}) — relaunching..."
                launchVm(fixedVm, bypassWarmBoot = true)
            }
        }
    }

    fun dismissCrashDiagnosis() {
        processManager.dismissCrashDiagnosis()
    }

    fun toggleLanVncStreaming(enable: Boolean) {
        val activeVm = virtualMachines.value.firstOrNull { it.id == activeVmId.value }
            ?: processManager.lastLaunchedVm.value
            ?: return
        processManager.toggleLanRemoteStream(enable, activeVm)
        _statusBanner.value = if (enable) {
            "LAN QR Remote VNC enabled on port ${activeVm.displayPort}"
        } else {
            "LAN QR Remote VNC disabled"
        }
    }

    fun toggleWebcamBridge(
        enable: Boolean,
        lifecycleOwner: androidx.lifecycle.LifecycleOwner? = null,
        useFrontCamera: Boolean = webcamState.value.useFrontCamera
    ) {
        processManager.toggleWebcamBridge(enable, lifecycleOwner, useFrontCamera) { msg ->
            _statusBanner.value = msg
        }
    }

    fun switchWebcamCamera(lifecycleOwner: androidx.lifecycle.LifecycleOwner) {
        processManager.switchWebcamCamera(lifecycleOwner)
    }

    fun captureGuestScreenshotAndOcr() {
        val app = getApplication<Application>()
        val bmp = displayVncClient.latestNativeBitmap()
        if (bmp == null) {
            _statusBanner.value = "No live VM framebuffer frame available yet for OCR"
            return
        }
        val vmName = virtualMachines.value.firstOrNull { it.id == activeVmId.value }?.name ?: "SnapVM"
        _statusBanner.value = "Running on-device ML Kit OCR on guest screen..."
        GuestTextCaptureHelper.captureAndRecognizeText(app, vmName, bmp) { res ->
            _lastOcrResult.value = res
            if (res.error != null) {
                _statusBanner.value = res.error
            } else {
                _statusBanner.value = "Extracted ${res.extractedText.length} chars from guest display"
            }
        }
    }

    fun dismissOcrResult() {
        _lastOcrResult.value = null
    }

    fun generateBenchmarkFlexCard() {
        val app = getApplication<Application>()
        val vm = virtualMachines.value.firstOrNull { it.id == activeVmId.value }
            ?: processManager.lastLaunchedVm.value
            ?: virtualMachines.value.firstOrNull()
            ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val bootSec = processManager.bootElapsedMs.value?.let { it / 1000f }
            val result = BenchmarkCardRenderer.renderAndSaveCard(
                context = app,
                vm = vm,
                bootDurationSec = bootSec,
                vncFps = vncClient.currentFps.value,
                gpuRendererLabel = _hostGpuProbe.value.rendererString,
                hostBenchmark = _hostBenchmarkResult.value
            )
            _lastBenchmarkCard.value = result
            _statusBanner.value = "Generated Benchmark Flex Card (${result.file.name})"
        }
    }

    fun dismissBenchmarkFlexCard() {
        _lastBenchmarkCard.value = null
    }

    fun shareBenchmarkFlexCard(context: Context) {
        val card = _lastBenchmarkCard.value ?: return
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, card.shareUri)
                putExtra(Intent.EXTRA_TEXT, card.summaryText)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Share SnapVM Benchmark Card").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            _statusBanner.value = "Unable to share benchmark card: ${e.message}"
        }
    }

    fun setAudioVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        processManager.setAudioVolume(clamped)
        prefs.edit().putFloat("default_audio_volume", clamped).apply()
    }

    fun setAudioLatencyMode(mode: AudioLatencyMode) {
        processManager.setAudioLatencyMode(mode)
        prefs.edit().putString("default_audio_latency_mode", mode.id).apply()
        val activeVm = virtualMachines.value.firstOrNull { it.id == activeVmId.value }
        if (activeVm != null) {
            viewModelScope.launch(Dispatchers.IO) {
                repository.updateVm(activeVm.copy(audioLatencyMode = mode.id))
            }
        }
        _statusBanner.value = "Audio latency: ${mode.label}"
    }

    fun setPttMicActive(active: Boolean) {
        processManager.setPttMicActive(active)
        setMicPassthrough(active)
    }

    fun saveVmGamepadLayout(vmId: Int, config: GamepadOverlayConfig) {
        viewModelScope.launch(Dispatchers.IO) {
            val vm = virtualMachines.value.firstOrNull { it.id == vmId } ?: return@launch
            repository.updateVm(vm.copy(gamepadLayoutJson = config.toJson()))
            _statusBanner.value = "Saved custom Touch Gamepad layout for '${vm.name}'"
        }
    }

    fun generateWindowsUnattendedIso(
        vmId: Int,
        config: WindowsUnattendedConfig,
        onGenerated: (String) -> Unit
    ) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val res = WindowsUnattendedIsoGenerator.generateIsoForVm(app, "vm_$vmId", config)
            val path = res.isoFile.absolutePath
            val vm = virtualMachines.value.firstOrNull { it.id == vmId }
            if (vm != null) {
                repository.updateVm(vm.copy(unattendedIsoPath = path))
            }
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Generated Windows autounattend.xml ISO (${res.isoFile.name})"
                onGenerated(path)
            }
        }
    }

    fun generateLinuxCloudInitIso(
        vmId: Int,
        config: LinuxCloudInitConfig,
        onGenerated: (String) -> Unit
    ) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val res = LinuxCloudInitGenerator.generateIsoForVm(app, "vm_$vmId", config)
            val path = res.isoFile.absolutePath
            val vm = virtualMachines.value.firstOrNull { it.id == vmId }
            if (vm != null) {
                repository.updateVm(vm.copy(cloudInitIsoPath = path))
            }
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Generated Linux Cloud-Init cidata ISO (${res.isoFile.name})"
                onGenerated(path)
            }
        }
    }

    fun validateRemoteIsoUrl(url: String) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val res = RemoteHttpIsoValidator.validateRemoteIso(app, url)
            _remoteIsoProbeResult.value = res
            _statusBanner.value = res.message
        }
    }

    fun clearRemoteIsoProbe() {
        _remoteIsoProbeResult.value = null
    }

    fun recommendHardwareForHost(osFamily: String, architecture: String): RecommendedVmHardware {
        return HardwareAutoRecommender.recommendDefaults(
            hostSpecs = _hostSpecs.value,
            preFlight = preFlightStatus.value,
            gpuProbe = _hostGpuProbe.value,
            osFamily = osFamily,
            architecture = architecture
        )
    }

    fun resetVmNvram(vm: VirtualMachineEntity) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val reset = SnapVmPackageManager.resetPerVmNvramFile(app, vm)
            _statusBanner.value = if (reset) {
                "Reset UEFI NVRAM (ovmf_vars.fd) for '${vm.name}' — fresh boot entries on next launch"
            } else {
                "No custom UEFI NVRAM file found for '${vm.name}' (already clean)"
            }
        }
    }

    fun repairVmBundle(vm: VirtualMachineEntity) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val report = QemuVmBundleManager.runPreBootBundlePreflight(app.filesDir, vm)
            QemuVmBundleManager.writeManifestAtomic(app.filesDir, vm)
            _statusBanner.value = "Healed bundle vms/vm_${vm.id} (score ${report.scorePercent}%, sockets cleaned, manifest synced)"
        }
    }

    fun launchVmInCowSandbox(vm: VirtualMachineEntity) {
        launchVm(vm = vm, bypassWarmBoot = true, sandboxSnapshotMode = true)
    }

    fun commitVmSandboxOverlay(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val (_, msg) = processManager.commitSandboxOverlay(vm)
            _statusBanner.value = msg
        }
    }

    fun discardVmSandboxOverlay(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val (_, msg) = processManager.discardSandboxOverlay(vm)
            _statusBanner.value = msg
        }
    }

    fun createVmFromHardenedPreset(preset: QemuVmBundleManager.BundleOsPreset) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val timestamp = (System.currentTimeMillis() / 1000L) % 10000L
                val diskBaseName = "${preset.id}_$timestamp"
                val createdDisk = runCatching {
                    diskCreator.createVirtualDisk(
                        rawName = diskBaseName,
                        format = "QCOW2",
                        virtualSizeGb = preset.defaultDiskGb,
                        clusterSizeKb = 64,
                        preallocation = "off",
                        lazyRefcounts = true,
                        targetDirectoryTreeUri = _diskTargetDirectoryUri.value
                    )
                }.getOrNull()
                if (createdDisk != null) {
                    refreshCreatedLocalDisks()
                }
                val isWin = preset.id.startsWith("win")
                val autoVirtioFile = if (isWin) {
                    File(File(app.filesDir, "assets"), VmAssetId.VIRTIO_WIN_DRIVER_ISO.fileName)
                        .takeIf { it.exists() && it.length() > 0L }
                } else {
                    null
                }
                val recommendedRam = preset.defaultRamMb.coerceAtMost(
                    (_hostSpecs.value.totalRamMb * 55 / 100).coerceAtLeast(1024)
                )
                val entity = VirtualMachineEntity(
                    name = preset.label,
                    osFamily = if (isWin) "Windows" else "Linux",
                    engineType = VirtualizationEngineType.QEMU,
                    architecture = preset.arch,
                    cpuCores = preset.defaultCpuCores.coerceAtMost(_hostSpecs.value.cpuCoreCount.coerceAtLeast(2)),
                    ramLimitMb = recommendedRam,
                    primaryImageUri = createdDisk?.exportedSafUri ?: createdDisk?.file?.absolutePath ?: "",
                    primaryImageName = createdDisk?.file?.name ?: "${diskBaseName}.qcow2",
                    primaryImageFormat = "QCOW2",
                    primaryImageSizeBytes = createdDisk?.file?.length() ?: 0L,
                    driverIsoUri = autoVirtioFile?.absolutePath,
                    driverIsoName = autoVirtioFile?.name,
                    bootloaderMode = if (preset.uefiBoot) "UEFI_EDK2" else SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL,
                    vgaCard = when (preset) {
                        QemuVmBundleManager.BundleOsPreset.WINDOWS_11_ARM64 -> "ramfb"
                        QemuVmBundleManager.BundleOsPreset.WINDOWS_10_X86_64 -> "std"
                        else -> "virtio-gpu-pci"
                    },
                    gpuAccelMode = "VIRTIO_2D",
                    enable3dAcceleration = false,
                    virglOpenGlEs = false,
                    storageController = when (preset) {
                        QemuVmBundleManager.BundleOsPreset.WINDOWS_11_ARM64,
                        QemuVmBundleManager.BundleOsPreset.WINDOWS_10_X86_64 -> "nvme"
                        else -> "virtio-blk"
                    },
                    nicModel = when (preset) {
                        QemuVmBundleManager.BundleOsPreset.WINDOWS_11_ARM64,
                        QemuVmBundleManager.BundleOsPreset.WINDOWS_10_X86_64 -> "e1000e"
                        else -> "virtio-net-pci"
                    },
                    audioDevice = when (preset) {
                        QemuVmBundleManager.BundleOsPreset.WINDOWS_11_ARM64,
                        QemuVmBundleManager.BundleOsPreset.WINDOWS_10_X86_64 -> "intel-hda"
                        else -> "virtio-sound-pci"
                    },
                    usbController = if (preset.arch == QemuCommandBuilder.ARCH_AARCH64 && !isWin) "none" else "qemu-xhci",
                    hidDeviceMode = when {
                        isWin -> "USB_TABLET_KBD"
                        preset.arch == QemuCommandBuilder.ARCH_AARCH64 -> "VIRTIO_ONLY"
                        else -> "VIRTIO_AND_USB"
                    },
                    tpm2Enabled = preset == QemuVmBundleManager.BundleOsPreset.WINDOWS_11_ARM64,
                    hyperVEnlightenments = isWin && preset.arch != QemuCommandBuilder.ARCH_AARCH64,
                    performancePreset = "TURBO_MAX",
                    tcgTbSizeMb = 1024,
                    diskCacheMode = "writeback",
                    diskAioMode = "threads",
                    ioThreadEnabled = true,
                    virtioMultiQueue = true,
                    fastTrimDiscard = true,
                    nativeSpeedMode = true
                )
                val insertedId = repository.insertVm(entity).toInt()
                val savedVm = entity.copy(id = insertedId)
                QemuVmBundleManager.runPreBootBundlePreflight(app.filesDir, savedVm)
                QemuVmBundleManager.writeManifestAtomic(app.filesDir, savedVm)
                processManager.appendLog(
                    "SYSTEM",
                    "[QEMU-BUNDLE] Created self-contained bundle vms/vm_$insertedId (${preset.label}, ${preset.defaultDiskGb}GB QCOW2)"
                )
                _statusBanner.value = "Created hardened bundle '${preset.shortChipLabel}' (${preset.defaultDiskGb}GB QCOW2). Mount ISO & tap Launch!"
            } catch (e: Exception) {
                _statusBanner.value = "Failed to create ${preset.shortChipLabel} bundle: ${e.message}"
            }
        }
    }

    fun clearCacheAndSockets() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val (count, bytes) = SystemToolsRunner.clearCacheAndTempSockets(app)
            val socks = processManager.cleanStaleSocketFiles()
            _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
            _statusBanner.value = "Cleaned ${count + socks} temp/socket files (reclaimed ${bytes / 1024} KB)"
        }
    }

    fun refreshTurnipDrivers() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            _hostGpuProbe.value = VulkanDriverManager.probeHostGpu()
            _installedTurnipDrivers.value = VulkanDriverManager.listInstalledDrivers(app)
            _activeTurnipDriverId.value = VulkanDriverManager.getActiveDriverId(app)
            _turnipTuDebugSysmem.value = VulkanDriverManager.isTuDebugSysmemEnabled(app)
        }
    }

    fun checkForTurnipUpdates() {
        val app = getApplication<Application>()
        if (_turnipAutoInstallBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _turnipAutoInstallBusy.value = true
            val probe = VulkanDriverManager.probeHostGpu()
            _hostGpuProbe.value = probe
            _turnipStatusMessage.value = "Checking latest Mesa Turnip releases for ${probe.family.label}..."
            val res = VulkanDriverManager.autoInstallBestTurnipDriver(app, probe.family)
            _turnipAutoInstallBusy.value = false
            _turnipStatusMessage.value = res.message
            _installedTurnipDrivers.value = VulkanDriverManager.listInstalledDrivers(app)
            _activeTurnipDriverId.value = VulkanDriverManager.getActiveDriverId(app)
            _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
            _statusBanner.value = res.message
        }
    }

    fun checkForAppUpdates(userInitiated: Boolean = true) {
        val app = getApplication<Application>()
        if (_appUpdateState.value.checking) return
        viewModelScope.launch(Dispatchers.IO) {
            _appUpdateState.value = _appUpdateState.value.copy(
                checking = true,
                errorMessage = null,
                statusMessage = "Checking GitHub Releases (${AppUpdateManager.GITHUB_REPO_SLUG})..."
            )
            val result = AppUpdateManager.checkLatestRelease()
            _appUpdateState.value = result
            if (result.updateAvailable) {
                val tag = result.latestTag ?: result.latestReleaseName ?: "latest"
                val lastNotifiedTag = prefs.getString("last_notified_update_tag", null)
                if (userInitiated || (_appUpdateAutoCheckEnabled.value && lastNotifiedTag != tag)) {
                    val posted = AppUpdateManager.postUpdateAvailableNotification(app, result)
                    if (posted) {
                        prefs.edit().putString("last_notified_update_tag", tag).apply()
                    }
                }
                if (userInitiated) {
                    _statusBanner.value = "Update $tag available on GitHub (${AppUpdateManager.GITHUB_REPO_SLUG})"
                }
            } else if (userInitiated) {
                _statusBanner.value = result.errorMessage ?: result.statusMessage
            }
        }
    }

    fun checkUtmUpstreamRelease() {
        if (_utmUpstreamStatus.value.checking) return
        viewModelScope.launch(Dispatchers.IO) {
            _utmUpstreamStatus.value = _utmUpstreamStatus.value.copy(
                checking = true,
                errorMessage = null,
                statusMessage = "Querying GitHub API (utmapp/UTM & virtio-gpu-wddm-dod)..."
            )
            val result = UtmUpstreamReleaseFetcher.checkLatestRelease()
            _utmUpstreamStatus.value = result
            _statusBanner.value = result.errorMessage ?: result.statusMessage
        }
    }

    fun createQuickUtmVm(windowsArm64: Boolean) {
        val presetId = if (windowsArm64) "UTM_WIN11_ARM64" else "UTM_SPICE_WORKSTATION"
        val preset = QemuCommandBuilder.VM_PRESETS.firstOrNull { it.id == presetId } ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val stamp = (System.currentTimeMillis() / 1000L) % 10000L
                val diskName = "${presetId.lowercase()}_$stamp"
                val createdDisk = runCatching {
                    diskCreator.createVirtualDisk(
                        rawName = diskName,
                        format = "QCOW2",
                        virtualSizeGb = preset.recommendedDiskSizeGb,
                        clusterSizeKb = 64,
                        preallocation = "off",
                        lazyRefcounts = true,
                        targetDirectoryTreeUri = _diskTargetDirectoryUri.value
                    )
                }.getOrNull()
                if (createdDisk != null) {
                    refreshCreatedLocalDisks()
                }
                val entity = VirtualMachineEntity(
                    name = preset.defaultVmName,
                    osFamily = preset.osFamily,
                    engineType = VirtualizationEngineType.UTM,
                    architecture = preset.architecture,
                    cpuCores = preset.recommendedCores,
                    ramLimitMb = preset.recommendedRamMb,
                    primaryImageUri = createdDisk?.exportedSafUri ?: createdDisk?.file?.absolutePath ?: "",
                    primaryImageName = createdDisk?.file?.name ?: "$diskName.qcow2",
                    primaryImageFormat = "QCOW2",
                    primaryImageSizeBytes = createdDisk?.file?.length() ?: 0L,
                    useKvmIfAvailable = true,
                    displayBackend = preset.displayBackend,
                    displayPort = 5900,
                    virglOpenGlEs = preset.virglOpenGlEs,
                    turnipZinkEnabled = preset.turnipZinkEnabled,
                    vGpuEnabled = preset.vGpuEnabled,
                    gpuAccelMode = preset.gpuAccelMode,
                    audioBackend = preset.audioBackend,
                    audioDevice = preset.audioDevice,
                    ethernetEnabled = true,
                    portForwardRules = preset.recommendedPortForwardRules,
                    sharedFolderMode = "virtio-9p",
                    bootloaderMode = preset.bootloaderMode,
                    performancePreset = preset.performancePreset,
                    tcgTbSizeMb = preset.tcgTbSizeMb,
                    diskCacheMode = preset.diskCacheMode,
                    diskAioMode = preset.diskAioMode,
                    ioThreadEnabled = preset.ioThreadEnabled,
                    virtioMultiQueue = preset.virtioMultiQueue,
                    virtioRngEnabled = preset.virtioRngEnabled,
                    virtioBalloonEnabled = preset.virtioBalloonEnabled,
                    cpuExtraFlags = preset.cpuExtraFlags,
                    vgaCard = preset.vgaCard,
                    enable3dAcceleration = preset.enable3dAcceleration,
                    nicModel = preset.nicModel,
                    storageController = preset.storageController,
                    usbController = preset.usbController,
                    hidDeviceMode = preset.hidDeviceMode,
                    cpuModel = preset.cpuModel,
                    tpm2Enabled = windowsArm64,
                    nativeSpeedMode = true,
                    vmFolderTag = "UTM"
                )
                repository.insertVm(entity)
                _statusBanner.value = "Created UTM VM '${entity.name}' (${preset.architecture} • ${preset.recommendedDiskSizeGb}GB QCOW2)"
            } catch (e: Exception) {
                _statusBanner.value = "Failed to create UTM VM: ${e.message}"
            }
        }
    }

    fun setAppUpdateAutoCheckEnabled(enabled: Boolean) {
        _appUpdateAutoCheckEnabled.value = enabled
        prefs.edit().putBoolean("app_update_auto_check", enabled).apply()
        if (enabled && _appUpdateState.value.checkedAtEpochMs == 0L) {
            checkForAppUpdates(userInitiated = false)
        }
    }

    fun postCurrentAppUpdateNotification() {
        val app = getApplication<Application>()
        val state = _appUpdateState.value
        if (!state.updateAvailable) {
            _statusBanner.value = "No newer GitHub release detected yet — tap Check GitHub Releases Now."
            return
        }
        val posted = AppUpdateManager.postUpdateAvailableNotification(app, state)
        _statusBanner.value = if (posted) {
            "Posted update alert for ${state.latestTag ?: "latest release"}"
        } else {
            "Enable notification permission above to post Android system update alerts"
        }
    }

    fun dismissUpdateBanner() {
        _dismissedUpdateBannerTag.value = _appUpdateState.value.latestTag ?: "__dismissed__"
    }

    fun importCustomTurnipDriver(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val (name, _) = safHelper.queryUriDisplayNameAndSize(uri)
            val installed = VulkanDriverManager.importDriverFromUri(app, uri, name)
            _installedTurnipDrivers.value = VulkanDriverManager.listInstalledDrivers(app)
            _activeTurnipDriverId.value = VulkanDriverManager.getActiveDriverId(app)
            _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
            _statusBanner.value = if (installed != null) {
                "Installed custom Turnip driver: ${installed.displayName}"
            } else {
                "Failed to import Turnip driver ZIP/.so (no Vulkan ARM64 library found)"
            }
        }
    }

    fun selectVulkanDriver(driverId: String?) {
        val app = getApplication<Application>()
        VulkanDriverManager.setActiveDriverId(app, driverId)
        _activeTurnipDriverId.value = driverId
        _statusBanner.value = if (driverId == null) {
            "Switched Vulkan ICD to System Default Vulkan"
        } else {
            "Activated custom Mesa Turnip driver ($driverId)"
        }
    }

    fun deleteVulkanDriver(driverId: String) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            if (VulkanDriverManager.deleteDriver(app, driverId)) {
                _installedTurnipDrivers.value = VulkanDriverManager.listInstalledDrivers(app)
                _activeTurnipDriverId.value = VulkanDriverManager.getActiveDriverId(app)
                _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
                _statusBanner.value = "Removed Turnip driver package"
            }
        }
    }

    fun setTuDebugSysmem(enabled: Boolean) {
        val app = getApplication<Application>()
        VulkanDriverManager.setTuDebugSysmemEnabled(app, enabled)
        _turnipTuDebugSysmem.value = enabled
        _statusBanner.value = if (enabled) "TU_DEBUG=sysmem enabled (stability fallback)" else "TU_DEBUG=noconform (default)"
    }

    fun buildIsoFromFolderTree(treeUri: Uri, volumeLabel: String = "SNAPVM_DATA") {
        val app = getApplication<Application>()
        safHelper.persistUriPermission(treeUri)
        _statusBanner.value = "Packaging Android folder into ISO-9660 image..."
        viewModelScope.launch(Dispatchers.IO) {
            val res = FolderToIsoMaker.buildIsoFromSafTree(app, treeUri, volumeLabel)
            _storageBreakdown.value = SystemToolsRunner.computeAppStorageBreakdown(app)
            processManager.appendLog(if (res.success) "SYSTEM" else "STDERR", "[ISO-MAKER] ${res.message}")
            _statusBanner.value = res.message
        }
    }

    fun exportCloudConfigBackupToUri(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val json = SnapVmPackageManager.exportAllVmsConfigBackupJson(virtualMachines.value)
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
                _statusBanner.value = "Backed up ${virtualMachines.value.size} VM profiles to Cloud/SAF JSON"
            } catch (e: Exception) {
                _statusBanner.value = "Cloud config backup failed: ${e.message}"
            }
        }
    }

    fun importCloudConfigBackupFromUri(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val json = app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                val imported = SnapVmPackageManager.importAllVmsConfigBackupJson(json)
                if (imported.isEmpty()) {
                    _statusBanner.value = "No VM profiles found in selected backup JSON"
                    return@launch
                }
                val existingNames = virtualMachines.value.map { it.name }.toSet()
                var added = 0
                for (vm in imported) {
                    val safeName = if (vm.name in existingNames) "${vm.name} (Restored)" else vm.name
                    repository.insertVm(vm.copy(id = 0, name = safeName))
                    added++
                }
                SnapVmPinnedWidget.refreshAll(app)
                _statusBanner.value = "Restored $added VM profile(s) from Cloud Config Backup"
            } catch (e: Exception) {
                _statusBanner.value = "Cloud config restore failed: ${e.message}"
            }
        }
    }

    fun pingGuestAgent() {
        processManager.pingGuestAgent { info ->
            _guestAgentStatus.value = info
            _statusBanner.value = info.summary
        }
    }

    fun syncGuestAgentClock() {
        processManager.syncGuestAgentClock { res ->
            _statusBanner.value = res.summary
        }
    }

    fun exportWindowsCrashDump() {
        processManager.dumpGuestMemoryViaQmp { res ->
            _statusBanner.value = res.message
        }
    }

    fun toggleVmWidgetPin(vm: VirtualMachineEntity) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val next = !vm.pinnedForWidget
            repository.updateVm(vm.copy(pinnedForWidget = next))
            SnapVmPinnedWidget.refreshAll(app)
            _statusBanner.value = if (next) "Pinned '${vm.name}' to Home Screen Widget" else "Unpinned '${vm.name}' from Home Screen Widget"
        }
    }

    // =========================================================================
    // SnapCore-x86 Engine + SnapUEFI v1.0 Pro Hypervisor Suite Actions
    // =========================================================================

    fun openSnapCoreStudio(powerOnImmediately: Boolean = true) {
        _showSnapCoreStudio.value = true
        if (powerOnImmediately && !snapCoreTelemetry.value.isRunning) {
            snapUefiController.powerOn(autoBootAfterSplash = true)
        }
    }

    fun closeSnapCoreStudio() {
        _showSnapCoreStudio.value = false
        snapUefiController.stopAll()
    }

    fun toggleSnapCoreSpeakerMute() {
        val muted = snapCorePcSpeakerAudio.toggleMute()
        _statusBanner.value = if (muted) "PC Speaker audio muted" else "PC Speaker audio active"
    }

    fun mountSnapCoreMediaFromUri(slot: SnapCoreDriveSlot, uri: Uri, bootImmediately: Boolean = false) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val displayName = safHelper.queryUriDisplayNameAndSize(uri).first.ifBlank { "disk_${slot.shortName}.img" }
                val bytes = app.contentResolver.openInputStream(uri)?.use { input ->
                    val maxLen = SnapCoreMediaManager.MAX_IN_MEMORY_BYTES
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16384)
                    var total = 0
                    while (total < maxLen) {
                        val n = input.read(buf, 0, minOf(buf.size, maxLen - total))
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                    out.toByteArray()
                } ?: ByteArray(0)

                if (bytes.isEmpty()) {
                    _statusBanner.value = "Selected media '$displayName' was empty."
                    return@launch
                }
                snapCoreMediaManager.mountBytes(slot, displayName, bytes, bytes.size.toLong())
                _snapCoreMediaSlots.value = snapCoreMediaManager.slots.value
                snapUefiController.attachDiskImageToSlot(
                    slot = slot,
                    name = displayName,
                    bytes = bytes,
                    totalSizeBytes = bytes.size.toLong(),
                    bootImmediately = bootImmediately
                )
                _statusBanner.value = "Mounted $displayName to ${slot.shortName} (INT 13h 0x${String.format(java.util.Locale.US, "%02X", slot.biosDriveNumber)})"
            } catch (e: Exception) {
                _statusBanner.value = "Failed to mount image: ${e.message}"
            }
        }
    }

    fun createSnapCoreBlankDisk(
        preset: BlankDiskPreset,
        customName: String? = null,
        installSandboxBootSector: Boolean = false
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val created = snapCoreMediaManager.createBlankDisk(
                    preset = preset,
                    customName = customName,
                    installSandboxBootSector = installSandboxBootSector
                )
                _snapCoreMediaSlots.value = snapCoreMediaManager.slots.value
                snapUefiController.attachDiskImageToSlot(
                    slot = created.slot,
                    name = created.name,
                    bytes = created.inMemoryBytes,
                    totalSizeBytes = created.totalSizeBytes,
                    bootImmediately = false
                )
                _statusBanner.value = "Created ${created.name} (${preset.label}) & mounted to ${created.slot.shortName}"
            } catch (e: Exception) {
                _statusBanner.value = "Blank disk creation failed: ${e.message}"
            }
        }
    }

    fun ejectSnapCoreMedia(slot: SnapCoreDriveSlot) {
        snapCoreMediaManager.eject(slot)
        snapCoreX86Runtime.cpu.attachHttpRangeDrive(slot, null)
        _snapCoreMediaSlots.value = snapCoreMediaManager.slots.value
        snapUefiController.ejectSlot(slot)
    }

    fun mountSnapCoreHttpRangeUrl(slot: SnapCoreDriveSlot, url: String) {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            _snapCoreRangeStreamStatus.value = "Enter a valid http:// or https:// ISO/IMG URL."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _snapCoreRangeStreamStatus.value = "Probing HTTP Range headers..."
            val name = cleanUrl.substringAfterLast('/').substringBefore('?').ifBlank { "remote_${slot.shortName}.img" }
            val streamer = SnapCoreHttpRangeMedia(cleanUrl, name)
            val ok = streamer.probeRemoteMetadata()
            val firstSector = streamer.readRange(0L, 4096)
            if (ok && firstSector != null && firstSector.isNotEmpty()) {
                snapCoreX86Runtime.cpu.attachHttpRangeDrive(slot, streamer)
                val totalSize = if (streamer.totalLengthBytes > 0L) streamer.totalLengthBytes else firstSector.size.toLong()
                snapCoreMediaManager.mountBytes(slot, "$name (HTTP Range)", firstSector, totalSize)
                _snapCoreMediaSlots.value = snapCoreMediaManager.slots.value
                snapUefiController.attachDiskImageToSlot(slot, "$name (HTTP Range)", firstSector, totalSize, bootImmediately = false)
                _snapCoreRangeStreamStatus.value = "Mounted $name (${totalSize / 1024} KB) via HTTP Range streaming (64 KB block cache)"
                _statusBanner.value = "Mounted remote HTTP Range image '$name' to ${slot.shortName}"
            } else {
                _snapCoreRangeStreamStatus.value = "Server did not return readable HTTP Range data for '$name'."
            }
        }
    }

    fun saveSnapCoreSnapshot(label: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val saved = snapCoreSnapshotManager.saveSnapshot(
                label = label,
                cpu = snapCoreX86Runtime.cpu,
                bootSourceName = snapCoreTelemetry.value.bootSourceName,
                nvramConfig = snapUefiState.value.committedConfig,
                mediaSlots = snapCoreMediaManager.slots.value
            )
            _snapCoreSnapshots.value = snapCoreSnapshotManager.snapshots.value
            _statusBanner.value = "Saved VM snapshot '${saved.label}'"
        }
    }

    fun restoreSnapCoreSnapshot(snapshot: SnapCoreVmSnapshot) {
        snapUefiController.restoreFromSnapshot(snapshot)
        _statusBanner.value = "Restored snapshot '${snapshot.label}' without reboot"
    }

    fun cloneSnapCoreSnapshot(snapshotId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val cloned = snapCoreSnapshotManager.cloneSnapshot(snapshotId)
            _snapCoreSnapshots.value = snapCoreSnapshotManager.snapshots.value
            if (cloned != null) _statusBanner.value = "Cloned snapshot -> '${cloned.label}'"
        }
    }

    fun deleteSnapCoreSnapshot(snapshotId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            snapCoreSnapshotManager.deleteSnapshot(snapshotId)
            _snapCoreSnapshots.value = snapCoreSnapshotManager.snapshots.value
            _statusBanner.value = "Deleted VM snapshot"
        }
    }

    fun exportSnapCoreSnapshotToUri(snapshotId: String, uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val json = snapCoreSnapshotManager.exportSnapshotJson(snapshotId)
                if (json == null) {
                    _statusBanner.value = "Snapshot not found for export"
                    return@launch
                }
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
                _statusBanner.value = "Exported .snap state file successfully"
            } catch (e: Exception) {
                _statusBanner.value = "Snapshot export failed: ${e.message}"
            }
        }
    }

    fun importSnapCoreSnapshotFromUri(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val json = app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                val imported = snapCoreSnapshotManager.importSnapshotJson(json)
                _snapCoreSnapshots.value = snapCoreSnapshotManager.snapshots.value
                if (imported != null) {
                    _statusBanner.value = "Imported snapshot '${imported.label}' — tap Restore to resume"
                } else {
                    _statusBanner.value = "Invalid .snap snapshot JSON file"
                }
            } catch (e: Exception) {
                _statusBanner.value = "Snapshot import failed: ${e.message}"
            }
        }
    }

    fun assembleAndMountSnapCore(
        source: String,
        rawHexMode: Boolean,
        targetSlot: SnapCoreDriveSlot,
        bootNow: Boolean
    ): SnapCoreAssembleResult {
        val res = SnapCoreMicroAssembler.assemble(source, rawHexMode = rawHexMode)
        if (res.success && res.bootSector != null) {
            val imgName = if (rawHexMode) "custom_hex_mbr.bin" else "custom_asm_mbr.bin"
            snapCoreMediaManager.mountBytes(targetSlot, imgName, res.bootSector, 512L)
            _snapCoreMediaSlots.value = snapCoreMediaManager.slots.value
            snapUefiController.attachDiskImageToSlot(
                slot = targetSlot,
                name = imgName,
                bytes = res.bootSector,
                totalSizeBytes = 512L,
                bootImmediately = bootNow
            )
            _statusBanner.value = if (bootNow) {
                "Assembled ${res.codeByteLength} B (+0x55AA) -> booted from ${targetSlot.shortName}"
            } else {
                "Assembled ${res.codeByteLength} B (+0x55AA) -> mounted to ${targetSlot.shortName}"
            }
        }
        return res
    }

    fun readSnapCoreRamSlice(startAddress: Int, length: Int): ByteArray =
        snapCoreX86Runtime.cpu.readMemorySlice(startAddress, length)

    // --- Multi-VM Profile Library (Isolated NVRAM, Media & Snapshots) ---

    fun switchSnapCoreProfile(profileId: String) {
        val profile = snapCoreProfileLibrary.switchActiveProfile(profileId) ?: return
        snapCoreMediaManager = SnapCoreMediaManager(snapCoreProfileLibrary.mediaDir(profile.id))
        snapCoreSnapshotManager = SnapCoreSnapshotManager(snapCoreProfileLibrary.snapshotsDir(profile.id))
        _snapCoreMediaSlots.value = snapCoreMediaManager.slots.value
        _snapCoreSnapshots.value = snapCoreSnapshotManager.snapshots.value
        snapUefiController.switchNvramStore(snapCoreProfileLibrary.nvramStoreFor(profile.id), powerOnAfterSwitch = true)
        _statusBanner.value = "Switched isolated VM profile -> ${profile.name} (${profile.ramMb} MB)"
    }

    fun createSnapCoreProfile(name: String, description: String, ramMb: Int, preset: SnapUefiBootDeviceId) {
        val created = snapCoreProfileLibrary.createProfile(name, description, ramMb, preset)
        switchSnapCoreProfile(created.id)
    }

    fun renameSnapCoreProfile(profileId: String, newName: String) {
        if (snapCoreProfileLibrary.renameProfile(profileId, newName)) {
            _statusBanner.value = "Renamed VM profile to '$newName'"
        }
    }

    fun cloneSnapCoreProfile(profileId: String) {
        val cloned = snapCoreProfileLibrary.cloneProfile(profileId)
        if (cloned != null) {
            _statusBanner.value = "Cloned VM profile -> '${cloned.name}'"
        }
    }

    fun deleteSnapCoreProfile(profileId: String) {
        if (snapCoreProfileLibrary.deleteProfile(profileId)) {
            switchSnapCoreProfile(snapCoreProfileLibrary.activeProfileId.value)
            _statusBanner.value = "Deleted isolated VM profile"
        } else {
            _statusBanner.value = "Cannot delete the last remaining VM profile"
        }
    }

    fun exportSnapCoreProfileToUri(profileId: String, uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val json = snapCoreProfileLibrary.exportProfileBundleJson(profileId) ?: return@launch
                app.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                _statusBanner.value = "Exported .snapvm profile bundle"
            } catch (e: Exception) {
                _statusBanner.value = "Profile export failed: ${e.message}"
            }
        }
    }

    fun importSnapCoreProfileFromUri(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val json = app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                val imported = snapCoreProfileLibrary.importProfileBundleJson(json)
                if (imported != null) {
                    switchSnapCoreProfile(imported.id)
                    _statusBanner.value = "Imported .snapvm profile '${imported.name}'"
                } else {
                    _statusBanner.value = "Invalid .snapvm profile bundle file"
                }
            } catch (e: Exception) {
                _statusBanner.value = "Profile import failed: ${e.message}"
            }
        }
    }

    // --- Host-to-Guest Shared Folder (Virtual FAT12 / FAT16 Bridge) ---

    fun addHostFileToSharedFatQueue(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val name = safHelper.queryUriDisplayNameAndSize(uri).first.ifBlank { "file_${System.currentTimeMillis() % 1000}.bin" }
                val data = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                if (data.size > 1_200_000) {
                    _statusBanner.value = "Shared file '$name' capped to 1.2 MB for FAT floppy packing"
                }
                val item = VirtualFatFileInput(name, data.copyOf(minOf(data.size, 1_200_000)))
                _snapCoreSharedFiles.value = _snapCoreSharedFiles.value + item
                _statusBanner.value = "Added '$name' (${item.data.size} B) to Virtual FAT Shared Drive"
            } catch (e: Exception) {
                _statusBanner.value = "Failed reading host file: ${e.message}"
            }
        }
    }

    fun removeSharedFatQueuedFile(index: Int) {
        val cur = _snapCoreSharedFiles.value.toMutableList()
        if (index in cur.indices) {
            cur.removeAt(index)
            _snapCoreSharedFiles.value = cur
        }
    }

    fun packAndMountVirtualFatDrive(useFat16Hdd: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val files = _snapCoreSharedFiles.value
            val imgBytes = if (useFat16Hdd) {
                SnapCoreVirtualFatBridge.buildFat16DiskImage(files, sizeMb = 4)
            } else {
                SnapCoreVirtualFatBridge.buildFat12FloppyImage(files)
            }
            val slot = if (useFat16Hdd) SnapCoreDriveSlot.HD0 else SnapCoreDriveSlot.FD0
            val imgName = if (useFat16Hdd) "shared_fat16_hd1.img" else "shared_fat12_fd1.img"
            snapCoreMediaManager.mountBytes(slot, imgName, imgBytes, imgBytes.size.toLong())
            _snapCoreMediaSlots.value = snapCoreMediaManager.slots.value
            snapUefiController.attachDiskImageToSlot(slot, imgName, imgBytes, imgBytes.size.toLong(), bootImmediately = false)
            snapGuestAgent.notifySharedFileDropped(imgName, imgBytes.size.toLong())
            _statusBanner.value = "Packed ${files.size} file(s) into $imgName & mounted to ${slot.shortName}"
        }
    }

    fun listFatFilesInSlot(slot: SnapCoreDriveSlot): List<VirtualFatFileEntry> {
        val bytes = snapCoreMediaManager.slots.value.get(slot)?.inMemoryBytes ?: return emptyList()
        return SnapCoreVirtualFatBridge.listFiles(bytes)
    }

    fun extractFatFileToUri(slot: SnapCoreDriveSlot, entry: VirtualFatFileEntry, destUri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val disk = snapCoreMediaManager.slots.value.get(slot)?.inMemoryBytes ?: return@launch
                val extracted = SnapCoreVirtualFatBridge.extractFile(disk, entry) ?: return@launch
                app.contentResolver.openOutputStream(destUri)?.use { it.write(extracted) }
                _statusBanner.value = "Extracted '${entry.displayName}' (${extracted.size} B) to device"
            } catch (e: Exception) {
                _statusBanner.value = "FAT extract failed: ${e.message}"
            }
        }
    }

    // --- Virtual LAN NIC & HTTP Fetch Bridge ---

    fun sendVirtualLanTestFrame(payloadText: String, etherType: Int = 0x88B5) {
        if (!snapUefiState.value.committedConfig.virtualNicEnabled) {
            _statusBanner.value = "Virtual NIC is disabled in SnapUEFI Hardware & Chipset."
            return
        }
        val payload = payloadText.ifBlank { "HELLO FROM SNAPCORE (${snapCoreProfileLibrary.activeProfile().name})" }
            .toByteArray(Charsets.US_ASCII)
        snapCoreVirtualNic.sendFrame("FF:FF:FF:FF:FF:FF", etherType, payload)
        snapPciBus.notifyNetPacket(isTx = true, byteCount = payload.size, peerInfo = "FF:FF:FF:FF:FF:FF")
    }

    fun sendVirtualLanArpProbe() {
        if (!snapUefiState.value.committedConfig.virtualNicEnabled) {
            _statusBanner.value = "Virtual NIC is disabled in SnapUEFI Hardware & Chipset."
            return
        }
        snapCoreVirtualNic.sendArpWhoHasProbe()
        snapPciBus.notifyNetPacket(isTx = true, byteCount = 42, peerInfo = "ARP WHO-HAS")
    }

    fun triggerVirtualHttpFetch(url: String) {
        val allowed = snapUefiState.value.committedConfig.httpFetchBridgeEnabled
        viewModelScope.launch(Dispatchers.IO) {
            val res = snapCoreVirtualNic.performHttpFetch(url.trim(), allowedByFirmware = allowed)
            _statusBanner.value = if (res.error != null) {
                "Fetch Bridge: ${res.error}"
            } else {
                "Fetch Bridge HTTP ${res.statusCode} (${res.byteLength} B)"
            }
        }
    }

    // --- Display Shaders, 1-Tap PNG Screenshot, Video Recording & Opcode Trace Export ---

    fun setSnapCoreDisplayShader(shader: SnapCoreDisplayShader) {
        _snapCoreDisplayShader.value = shader
    }

    fun exportSnapCoreOpcodeTraceToUri(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val txt = snapCoreX86Runtime.cpu.exportOpcodeTraceTxt()
                app.contentResolver.openOutputStream(uri)?.use { it.write(txt.toByteArray(Charsets.UTF_8)) }
                _statusBanner.value = "Exported rolling 500-opcode trace (.txt)"
            } catch (e: Exception) {
                _statusBanner.value = "Trace export failed: ${e.message}"
            }
        }
    }

    // --- SnapDrivers Studio: 8-Device Paravirtual PCI Suite, Guest Agent, vTPM/Secure Boot & SnapAccel ---

    private fun persistSecurityNvram() {
        prefs.edit().putString("snap_security_nvram_v1", snapSecurity.serializeState()).apply()
    }

    fun refreshWin11Readiness() {
        val cfg = snapUefiController.uiState.value.draftConfig
        val arch = if (_snapAccelHostCaps.value.isArm64Host) "aarch64" else "x86_64"
        _snapWin11Readiness.value = SnapWin11ReadinessChecker.evaluate(
            architecture = arch,
            vcpuCores = snapSmpScheduler.vcpuCount(),
            ramMb = cfg.ramMb,
            secureBootState = snapSecurity.secureBootState.value,
            tpmState = snapSecurity.tpmState.value,
            gpuProfile = _snapGpuDriverProfile.value
        )
    }

    fun setSnapGpuDriverProfile(profile: SnapGpuDriverProfile) {
        _snapGpuDriverProfile.value = profile
        snapPciBus.setGpuDriverProfile(profile)
        snapUefiController.updateDraftConfig { it.copy(gpuDriverProfile = profile) }
        val updatedSources = SnapDriversSourceSuite.generateAllSourceFiles().map { file ->
            if (file.fileName.equals("snapgpu.inf", ignoreCase = true)) {
                file.copy(content = SnapDriversSourceSuite.generateSnapGpuInf(profile))
            } else file
        }
        _snapDriverSourceFiles.value = updatedSources
        refreshWin11Readiness()
        _statusBanner.value = "SnapGPU Profile switched -> ${profile.label}"
    }

    fun setTpm2Enabled(enabled: Boolean) {
        snapSecurity.setTpmEnabled(enabled)
        snapUefiController.updateDraftConfig { it.copy(tpm2Enabled = enabled) }
        persistSecurityNvram()
        refreshWin11Readiness()
        _statusBanner.value = if (enabled) "SnapTPM 2.0 (CRB/TIS @ 0xFED40000) ENABLED" else "SnapTPM 2.0 DISABLED"
    }

    fun clearTpm2() {
        snapSecurity.clearTpm()
        persistSecurityNvram()
        refreshWin11Readiness()
        _statusBanner.value = "SnapTPM 2.0 cleared — new Endorsement Key generated & PCR banks re-measured"
    }

    fun setSecureBootMode(mode: SnapSecureBootMode) {
        snapSecurity.setSecureBootMode(mode)
        snapUefiController.updateDraftConfig { it.copy(secureBootMode = mode) }
        persistSecurityNvram()
        refreshWin11Readiness()
        _statusBanner.value = "SnapUEFI Secure Boot -> ${mode.label}"
    }

    fun enrollDefaultSecureBootKeys() {
        snapSecurity.enrollDefaultKeys()
        snapUefiController.updateDraftConfig { it.copy(secureBootMode = SnapSecureBootMode.ENFORCING) }
        persistSecurityNvram()
        refreshWin11Readiness()
        _statusBanner.value = "Enrolled default Microsoft + Bradley Callison PK/KEK/db/dbx keys"
    }

    fun clearSecureBootPk() {
        snapSecurity.clearPlatformKeyToSetupMode()
        snapUefiController.updateDraftConfig { it.copy(secureBootMode = SnapSecureBootMode.AUDIT) }
        persistSecurityNvram()
        refreshWin11Readiness()
        _statusBanner.value = "Cleared Platform Key (PK) — Secure Boot entered Setup/Audit Mode"
    }

    fun setSnapAccelBackend(backend: SnapAccelBackend) {
        _snapAccelBackend.value = backend
        snapUefiController.updateDraftConfig { it.copy(accelBackend = backend) }
        if (backend == SnapAccelBackend.SNAPJIT_SMP_TURBO) {
            snapCoreX86Runtime.setTurboFastLoop(true)
        }
        _statusBanner.value = "SnapAccel Backend -> ${backend.title}"
    }

    fun setSmpVcpuCount(count: Int) {
        val clamped = count.coerceIn(1, 16)
        snapSmpScheduler.setVcpuCount(clamped)
        snapUefiController.updateDraftConfig { it.copy(smpVcpuCount = clamped) }
        refreshWin11Readiness()
        _statusBanner.value = "SnapCore Multi-Core SMP configured to $clamped vCPU(s)"
    }

    fun setHugepagesEnabled(enabled: Boolean) {
        snapUefiController.updateDraftConfig { it.copy(hugepagesEnabled = enabled) }
        _statusBanner.value = if (enabled) {
            "Hugepages & Memory Pre-Allocation ENABLED for low-jitter RAM access"
        } else {
            "Hugepages & Memory Pre-Allocation DISABLED"
        }
    }

    fun probeSnapPciBus() {
        val devs = snapPciBus.probeBusEnumeration()
        _statusBanner.value = "PCI Host Bridge probed ${devs.size} VEN_534E paravirtual functions (00:01.0..00:08.0)"
    }

    fun clearSnapPciTraceLog() {
        snapPciBus.clearTraceLog()
    }

    fun pushGuestViewportResize(widthPx: Int, heightPx: Int) {
        if (snapGuestAgent.pushViewportResize(widthPx, heightPx, aeroEnabled = _snapGpuDriverState.value.aeroGlassEnabled)) {
            _statusBanner.value = "SnapGuestAgent pushed live VidPN Auto-Resize (${widthPx}x${heightPx})"
        }
    }

    fun pushHostClipboardToGuest(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            _statusBanner.value = "Host clipboard is empty"
            return
        }
        if (snapGuestAgent.pushHostClipboardToGuest(clean)) {
            _statusBanner.value = "Synced Android Host clipboard -> Guest (${clean.length} chars)"
        }
    }

    fun pullGuestClipboardToHost() {
        val text = snapGuestAgent.state.value.lastGuestClipboard.ifBlank {
            "SnapVM Studio (${SnapDriversHardwareSpec.AUTHOR}) • SnapChannel DEV_0007 Live"
        }
        val received = snapGuestAgent.receiveGuestClipboardUpdate(text)
        try {
            val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("SnapVM Guest Clipboard", received))
                _statusBanner.value = "Synced Guest clipboard -> Android Host (${received.length} chars)"
            } else {
                _statusBanner.value = "Clipboard service unavailable"
            }
        } catch (e: Exception) {
            _statusBanner.value = "Clipboard sync error: ${e.message}"
        }
    }

    fun syncGuestClockNow() {
        val utc = snapGuestAgent.syncHostClockToGuest()
        _statusBanner.value = "Synced Host RTC -> Guest: $utc"
    }

    fun sendGuestAcpiPower(action: SnapAcpiPowerAction) {
        snapGuestAgent.sendAcpiPowerSignal(action)
        when (action) {
            SnapAcpiPowerAction.GRACEFUL_REBOOT -> snapUefiController.powerOn(autoBootAfterSplash = true)
            SnapAcpiPowerAction.GRACEFUL_SHUTDOWN -> snapCoreX86Runtime.setPaused(true)
            SnapAcpiPowerAction.SUSPEND_S3 -> snapCoreX86Runtime.setPaused(true)
        }
        _statusBanner.value = "Dispatched ${action.label} over SnapChannel (00:07.0)"
    }

    fun setSnapBalloonReclaimMb(reclaimMb: Int) {
        val allocMb = snapUefiState.value.draftConfig.ramMb.coerceAtLeast(64)
        snapGuestAgent.setBalloonReclaimMb(reclaimMb, allocatedMb = allocMb)
    }

    fun runSnapNvmeQueueIoTest() {
        viewModelScope.launch(Dispatchers.Default) {
            val backing = snapCoreMediaManager.slots.value.hd0?.inMemoryBytes
                ?: ByteArray(64 * 512) { idx -> (idx and 0xFF).toByte() }
            val probeData = "SNAPNVME-PCIe-1.4-OK-${System.currentTimeMillis()}".toByteArray(Charsets.US_ASCII)
            snapNvmeController.submitWrite(0L, probeData, backing)
            snapNvmeController.submitRead(0L, 8, backing)
            snapPciBus.notifyNvmeQueueActivity(snapNvmeController.metrics.value)
            _statusBanner.value = snapNvmeController.metrics.value.lastCommandSummary
        }
    }

    fun createWin11NativeSpeedVm(preferArm64: Boolean = _snapAccelHostCaps.value.isArm64Host) {
        viewModelScope.launch(Dispatchers.IO) {
            val archLabel = if (preferArm64) "ARM64" else "x64"
            val vm = SnapWin11ReadinessChecker.buildWin11NativeSpeedVm(
                name = "Windows 11 Pro ($archLabel Native Speed)",
                preferArm64 = preferArm64,
                imageName = if (preferArm64) "win11_arm64_nvme.qcow2" else "win11_x64_nvme.qcow2"
            )
            repository.insertVm(vm)
            // Also align SnapUEFI + SnapTPM + Secure Boot + WDDM 2.0 + 4 vCPUs + 6144 MB RAM for 6/6 Win11 Pass!
            snapSecurity.setTpmEnabled(true)
            snapSecurity.enrollDefaultKeys()
            persistSecurityNvram()
            _snapGpuDriverProfile.value = SnapGpuDriverProfile.WIN11_WDDM_2_0
            snapPciBus.setGpuDriverProfile(SnapGpuDriverProfile.WIN11_WDDM_2_0)
            snapSmpScheduler.setVcpuCount(4)
            snapUefiController.updateDraftConfig {
                it.copy(
                    ramMb = 6144,
                    tpm2Enabled = true,
                    secureBootMode = SnapSecureBootMode.ENFORCING,
                    gpuDriverProfile = SnapGpuDriverProfile.WIN11_WDDM_2_0,
                    smpVcpuCount = 4,
                    hugepagesEnabled = true,
                    accelBackend = _snapAccelHostCaps.value.recommendedBackend
                )
            }
            refreshWin11Readiness()
            _statusBanner.value = "Created '${vm.name}' (UEFI Secure Boot + vTPM 2.0 + WDDM 2.0 + SnapNVMe — 6/6 Win11 Ready!)"
        }
    }

    fun exportNativeAvfConfigToUri(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cfg = snapUefiState.value.draftConfig
                val content = SnapNativeLauncherExporter.generateAvfVmConfigJson(
                    vmName = "Windows 11 Pro (${snapCoreProfileLibrary.activeProfile().name})",
                    diskImageName = snapCoreMediaManager.slots.value.hd0?.name ?: "win11_arm64_nvme.qcow2",
                    vcpuCores = snapSmpScheduler.vcpuCount(),
                    ramMb = cfg.ramMb.coerceAtLeast(4096),
                    hugepagesEnabled = cfg.hugepagesEnabled,
                    tpmEnabled = snapSecurity.tpmState.value.enabled,
                    secureBootMode = snapSecurity.secureBootState.value.mode
                )
                app.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                _statusBanner.value = "Exported avf_vm_config.json (Android AVF / pKVM EL2 native launcher)"
            } catch (e: Exception) {
                _statusBanner.value = "AVF config export failed: ${e.message}"
            }
        }
    }

    fun exportWin11WhpxLauncherToUri(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cfg = snapUefiState.value.draftConfig
                val content = SnapNativeLauncherExporter.generateWin11WhpxLauncherBat(
                    vmName = "Windows 11 Pro (${snapCoreProfileLibrary.activeProfile().name})",
                    diskImageName = snapCoreMediaManager.slots.value.hd0?.name ?: "win11_x64_nvme.qcow2",
                    vcpuCores = snapSmpScheduler.vcpuCount(),
                    ramMb = cfg.ramMb.coerceAtLeast(4096),
                    tpmEnabled = snapSecurity.tpmState.value.enabled
                )
                app.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                _statusBanner.value = "Exported launch_win11_whpx.bat (Windows WHPX + Hyper-V enlightenments)"
            } catch (e: Exception) {
                _statusBanner.value = "WHPX launcher export failed: ${e.message}"
            }
        }
    }

    fun exportWin11KvmLauncherToUri(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cfg = snapUefiState.value.draftConfig
                val content = SnapNativeLauncherExporter.generateWin11KvmLauncherSh(
                    vmName = "Windows 11 Pro (${snapCoreProfileLibrary.activeProfile().name})",
                    diskImageName = snapCoreMediaManager.slots.value.hd0?.name ?: "win11_nvme.qcow2",
                    architecture = if (_snapAccelHostCaps.value.isArm64Host) "aarch64" else "x86_64",
                    vcpuCores = snapSmpScheduler.vcpuCount(),
                    ramMb = cfg.ramMb.coerceAtLeast(4096),
                    hugepagesEnabled = cfg.hugepagesEnabled,
                    tpmEnabled = snapSecurity.tpmState.value.enabled
                )
                app.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                _statusBanner.value = "Exported launch_win11_kvm.sh (Linux KVM + swtpm + Hugepages + Pinning)"
            } catch (e: Exception) {
                _statusBanner.value = "KVM launcher export failed: ${e.message}"
            }
        }
    }

    fun validateSnapDriversSuite() {
        viewModelScope.launch(Dispatchers.Default) {
            val profile = _snapGpuDriverProfile.value
            val kmd = SnapPe32PlusBuilder.buildPe32PlusImage(
                moduleName = "snapgpu_kmd.sys",
                subsystem = SnapPeSubsystem.NATIVE_DRIVER,
                pciHardwareId = SnapDriversHardwareSpec.HWID_SNAPGPU
            )
            val efi = SnapPe32PlusBuilder.buildPe32PlusImage(
                moduleName = "snapgpu_gop.efi",
                subsystem = SnapPeSubsystem.EFI_BOOT_SERVICE_DRIVER,
                pciHardwareId = SnapDriversHardwareSpec.HWID_SNAPGPU
            )
            val report = SnapPeAndInfValidator.runFullValidation(
                kmdSysBytes = kmd,
                efiBytes = efi,
                gpuInfText = SnapDriversSourceSuite.generateSnapGpuInf(profile),
                allSources = snapDriverSourceFiles
            )
            _snapDriversValidation.value = report
            _statusBanner.value = report.summary
        }
    }

    fun buildAndMountSnapDriversIso() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val profile = _snapGpuDriverProfile.value
                val outDir = File(app.filesDir, "snapdrivers").apply { mkdirs() }
                val isoFile = File(outDir, "SnapDrivers.iso")
                val result = SnapDriversIsoBuilder.buildSnapDriversIso(isoFile, gpuProfile = profile)
                val isoBytes = isoFile.readBytes()
                _snapDriversIsoResult.value = result
                _snapDriversValidation.value = result.validation

                snapCoreMediaManager.mountBytes(
                    slot = SnapCoreDriveSlot.CD0,
                    name = "SnapDrivers.iso",
                    bytes = isoBytes,
                    totalSizeBytes = isoBytes.size.toLong()
                )
                _snapCoreMediaSlots.value = snapCoreMediaManager.slots.value
                snapUefiController.attachDiskImageToSlot(
                    slot = SnapCoreDriveSlot.CD0,
                    name = "SnapDrivers.iso",
                    bytes = isoBytes,
                    totalSizeBytes = isoBytes.size.toLong(),
                    bootImmediately = false
                )
                val loadedState = SnapCoreNativeDriverLoader.probeAndLoadFromIsoBytes(isoBytes)
                _snapGpuDriverState.value = loadedState
                snapPciBus.activateAllDriversFromIso(
                    volumeLabel = loadedState.volumeLabel,
                    peEntryHex = loadedState.peEntryPointHex
                )
                snapPciBus.setGpuDriverProfile(profile)
                snapGuestAgent.setChannelOnline(true, guestRamMb = snapUefiState.value.draftConfig.ramMb)
                snapSecurity.verifyBootPayload("SnapDrivers.iso", isoBytes.copyOf(minOf(isoBytes.size, 4096)))
                _statusBanner.value = "Built & mounted multi-dir SnapDrivers.iso (${result.isoSizeBytes / 1024} KB) — All 8 VEN_534E Drivers ACTIVE!"
            } catch (e: Exception) {
                _statusBanner.value = "SnapDrivers.iso build failed: ${e.message}"
            }
        }
    }

    fun loadSnapGpuDriverFromMountedCd0() {
        viewModelScope.launch(Dispatchers.IO) {
            val cdMedia = snapCoreMediaManager.slots.value.cd0
            val bytes = cdMedia?.inMemoryBytes
            val state = if (bytes != null && bytes.isNotEmpty()) {
                SnapCoreNativeDriverLoader.probeAndLoadFromIsoBytes(bytes)
            } else {
                val fallbackIso = File(getApplication<Application>().filesDir, "snapdrivers/SnapDrivers.iso")
                if (fallbackIso.exists()) {
                    SnapCoreNativeDriverLoader.probeAndLoadFromIsoFile(fallbackIso)
                } else {
                    SnapGpuLoadedDriverState(
                        statusMessage = "No ISO mounted in CD-ROM (cd0). Tap 'Build & Mount SnapDrivers.iso' first."
                    )
                }
            }
            _snapGpuDriverState.value = state
            if (state.driverLoaded) {
                snapPciBus.activateAllDriversFromIso(state.volumeLabel, state.peEntryPointHex)
                snapPciBus.setGpuDriverProfile(_snapGpuDriverProfile.value)
                snapGuestAgent.setChannelOnline(true, guestRamMb = snapUefiState.value.draftConfig.ramMb)
            }
            _statusBanner.value = state.statusMessage
        }
    }

    fun toggleSnapGpuAeroGlass() {
        val cur = _snapGpuDriverState.value
        if (!cur.aeroGlassUnlocked) {
            _statusBanner.value = "Build & mount SnapDrivers.iso to cd0 to unlock Aero Glass / DX12 Compositor Mode."
            return
        }
        val next = !cur.aeroGlassEnabled
        _snapGpuDriverState.value = cur.copy(aeroGlassEnabled = next)
        snapPciBus.submitGpuDmaFrame(
            snapGuestAgent.state.value.guestWidth,
            snapGuestAgent.state.value.guestHeight,
            aeroEnabled = next,
            reason = if (next) "Compositor ON" else "Raw Framebuffer"
        )
        _statusBanner.value = if (next) {
            "SnapGPU ${_snapGpuDriverProfile.value.shortLabel} Compositor ACTIVE"
        } else {
            "Switched display to Raw Framebuffer Mode"
        }
    }

    fun exportSnapDriversIsoToUri(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val outDir = File(app.filesDir, "snapdrivers").apply { mkdirs() }
                val isoFile = File(outDir, "SnapDrivers.iso")
                val built = SnapDriversIsoBuilder.buildSnapDriversIso(isoFile, gpuProfile = _snapGpuDriverProfile.value)
                _snapDriversIsoResult.value = built
                _snapDriversValidation.value = built.validation
                val bytes = isoFile.readBytes()
                app.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                _statusBanner.value = "Exported multi-dir SnapDrivers.iso (${bytes.size / 1024} KB)"
            } catch (e: Exception) {
                _statusBanner.value = "ISO export failed: ${e.message}"
            }
        }
    }

    fun exportCloudWdkRepoZipToUri(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val zipBytes = SnapDriversCloudWdkPackager.buildCloudWdkRepoZipBytes()
                app.contentResolver.openOutputStream(uri)?.use { it.write(zipBytes) }
                _statusBanner.value = "Exported SnapDrivers-WDK-CloudKit.zip (${zipBytes.size / 1024} KB) — ready for GitHub Actions (x64/x86/ARM64)!"
            } catch (e: Exception) {
                _statusBanner.value = "Cloud WDK ZIP export failed: ${e.message}"
            }
        }
    }

    // =========================================================================
    // WINE PRO TOOLS, VM PRO TOOLS & SNAPPY HYBRID AI PRO ACTIONS
    // =========================================================================

    private val _wineLiveTasks = MutableStateFlow<List<com.ruralerides.snapvm.engine.WineProToolsEngine.LiveWineTask>>(emptyList())
    val wineLiveTasks: StateFlow<List<com.ruralerides.snapvm.engine.WineProToolsEngine.LiveWineTask>> = _wineLiveTasks.asStateFlow()

    private val _wineSafeRegEntries = MutableStateFlow<List<com.ruralerides.snapvm.engine.WineProToolsEngine.SafeRegEntry>>(emptyList())
    val wineSafeRegEntries: StateFlow<List<com.ruralerides.snapvm.engine.WineProToolsEngine.SafeRegEntry>> = _wineSafeRegEntries.asStateFlow()

    private val _wineSafeRegHealthy = MutableStateFlow(false)
    val wineSafeRegHealthy: StateFlow<Boolean> = _wineSafeRegHealthy.asStateFlow()

    private val _winePrefixBackups = MutableStateFlow<List<com.ruralerides.snapvm.engine.WineProToolsEngine.PrefixBackupInfo>>(emptyList())
    val winePrefixBackups: StateFlow<List<com.ruralerides.snapvm.engine.WineProToolsEngine.PrefixBackupInfo>> = _winePrefixBackups.asStateFlow()

    private val _wineShaderCacheStats = MutableStateFlow(com.ruralerides.snapvm.engine.WineProToolsEngine.ShaderCacheStats(0L, 0, emptyList()))
    val wineShaderCacheStats: StateFlow<com.ruralerides.snapvm.engine.WineProToolsEngine.ShaderCacheStats> = _wineShaderCacheStats.asStateFlow()

    private val _winePerAppProfiles = MutableStateFlow<List<com.ruralerides.snapvm.engine.WineAppProfileOverride>>(emptyList())
    val winePerAppProfiles: StateFlow<List<com.ruralerides.snapvm.engine.WineAppProfileOverride>> = _winePerAppProfiles.asStateFlow()

    fun refreshWineProTools(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val filesDir = getApplication<Application>().filesDir
            val prefixDir = com.ruralerides.snapvm.engine.EngineModeRouter.winePrefixDir(filesDir, vm.id)
            val tasks = com.ruralerides.snapvm.engine.WineProToolsEngine.scanLiveWineTasks(
                containerId = vm.id,
                mappedWindows = wineMappedWindows.value,
                activeWinePid = wineActivePid.value
            )
            val (regHealthy, regEntries) = com.ruralerides.snapvm.engine.WineProToolsEngine.readSafeRegistryEntries(prefixDir)
            val backups = com.ruralerides.snapvm.engine.WineProToolsEngine.listPrefixBackups(filesDir, vm.id)
            val shaderStats = com.ruralerides.snapvm.engine.WineProToolsEngine.inspectShaderCache(filesDir, vm.id)
            val appProfiles = com.ruralerides.snapvm.engine.WineAppProfileStore.loadProfiles(filesDir, vm.id)

            _wineLiveTasks.value = tasks
            _wineSafeRegHealthy.value = regHealthy
            _wineSafeRegEntries.value = regEntries
            _winePrefixBackups.value = backups
            _wineShaderCacheStats.value = shaderStats
            _winePerAppProfiles.value = appProfiles
        }
    }

    fun killWineTask(vm: VirtualMachineEntity, task: com.ruralerides.snapvm.engine.WineProToolsEngine.LiveWineTask) {
        val pid = task.pid ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val killed = com.ruralerides.snapvm.engine.WineProToolsEngine.terminateWinePid(pid)
            withContext(Dispatchers.Main) {
                _statusBanner.value = if (killed) {
                    "Terminated Wine process ${task.name} (PID $pid)."
                } else {
                    "Could not terminate PID $pid (may have already exited)."
                }
            }
            refreshWineProTools(vm)
        }
    }

    fun updateWineSafeRegEntry(
        vm: VirtualMachineEntity,
        section: String,
        key: String,
        value: String,
        isDword: Boolean = false
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val filesDir = getApplication<Application>().filesDir
            val prefixDir = com.ruralerides.snapvm.engine.EngineModeRouter.winePrefixDir(filesDir, vm.id)
            val result = com.ruralerides.snapvm.engine.WineProToolsEngine.upsertSafeRegistryEntry(
                containerId = vm.id,
                prefixDir = prefixDir,
                section = section,
                key = key,
                value = value,
                isDword = isDword
            )
            withContext(Dispatchers.Main) {
                _statusBanner.value = result.message
            }
            refreshWineProTools(vm)
        }
    }

    fun createWinePrefixBackup(vm: VirtualMachineEntity, label: String = "manual") {
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Compressing Wine prefix backup for '${vm.name}'..."
            }
            val filesDir = getApplication<Application>().filesDir
            val result = com.ruralerides.snapvm.engine.WineProToolsEngine.createPrefixBackup(filesDir, vm.id, label)
            withContext(Dispatchers.Main) {
                _statusBanner.value = result.message
            }
            refreshWineProTools(vm)
        }
    }

    fun restoreWinePrefixBackup(vm: VirtualMachineEntity, backupFile: File) {
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Restoring Wine prefix backup '${backupFile.name}'..."
            }
            val filesDir = getApplication<Application>().filesDir
            val result = com.ruralerides.snapvm.engine.WineProToolsEngine.restorePrefixBackup(filesDir, vm.id, backupFile)
            withContext(Dispatchers.Main) {
                _statusBanner.value = result.message
            }
            refreshWineProTools(vm)
        }
    }

    fun clearWineShaderCache(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val filesDir = getApplication<Application>().filesDir
            val summary = com.ruralerides.snapvm.engine.WineProToolsEngine.clearShaderCache(filesDir, vm.id)
            withContext(Dispatchers.Main) {
                _statusBanner.value = summary
            }
            refreshWineProTools(vm)
        }
    }

    fun savePerAppWineProfile(vm: VirtualMachineEntity, profile: com.ruralerides.snapvm.engine.WineAppProfileOverride) {
        viewModelScope.launch(Dispatchers.IO) {
            val filesDir = getApplication<Application>().filesDir
            com.ruralerides.snapvm.engine.WineAppProfileStore.saveProfile(filesDir, vm.id, profile)
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Saved per-app Wine profile for '${profile.displayName}'."
            }
            refreshWineProTools(vm)
        }
    }

    fun deletePerAppWineProfile(vm: VirtualMachineEntity, exeKey: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val filesDir = getApplication<Application>().filesDir
            com.ruralerides.snapvm.engine.WineAppProfileStore.deleteProfile(filesDir, vm.id, exeKey)
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Removed per-app profile '$exeKey'."
            }
            refreshWineProTools(vm)
        }
    }

    fun updateWineDllOverrides(vm: VirtualMachineEntity, overridesText: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val existing = WineContainerConfigStore.loadOrCreate(appCtx, vm)
            val parsed = com.ruralerides.snapvm.engine.WineProToolsEngine.parseDllOverrides(overridesText)
            WineContainerConfigStore.saveConfig(
                appCtx.filesDir,
                vm.id,
                existing.copy(customDllOverrides = parsed)
            )
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Updated WINEDLLOVERRIDES (${parsed.size} rules) for '${vm.name}'."
            }
        }
    }

    fun switchWineProtonRuntimeAndRefresh(option: BionicWineRuntimeOption, vm: VirtualMachineEntity? = null) {
        selectBionicWineRuntime(option)
        if (vm != null) {
            viewModelScope.launch(Dispatchers.IO) {
                val appCtx = getApplication<Application>()
                val installedVer = Box64WineRootfsHelper.getInstalledVersionLabel(appCtx, option).orEmpty()
                val cfg = WineContainerConfigStore.loadOrCreate(appCtx, vm).copy(
                    preferredBionicRuntime = option.id,
                    preferredRuntimeVersionLabel = installedVer
                )
                WineContainerConfigStore.save(appCtx.filesDir, cfg)
                val updatedVm = vm.copy(
                    primaryImageName = installedVer.ifBlank { option.label }
                )
                repository.updateVm(updatedVm)
                refreshCompatibilityReport(updatedVm, com.ruralerides.snapvm.engine.EngineMode.WINE_CONTAINER)
            }
        }
    }

    fun quickCreateVmCheckpoint(vm: VirtualMachineEntity) {
        val tag = "snap_${System.currentTimeMillis() / 1000L}"
        createSnapshot(vm.id, tag, "Quick live checkpoint for ${vm.name}")
    }

    fun applyGuidedOsPresetToVm(vm: VirtualMachineEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val specs = hostSpecs.value
            val profile = com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix.matchQemuGuestProfile(
                osHint = "${vm.name} ${vm.osFamily} ${vm.primaryImageName}",
                hostRamMb = specs.totalRamMb,
                hostCpuCores = specs.cpuCoreCount
            )
            val bootloader = if (profile.recommendedBootloader.contains("UEFI", ignoreCase = true)) {
                "UEFI_EDK2"
            } else {
                "SEABIOS_LEGACY"
            }
            val storageBus = when (profile.recommendedDiskBus.lowercase()) {
                "virtio" -> "virtio-blk"
                "sata" -> "ahci"
                else -> profile.recommendedDiskBus
            }
            val nic = when (profile.recommendedNic.lowercase()) {
                "virtio-net" -> "virtio-net-pci"
                else -> profile.recommendedNic
            }
            val updated = vm.copy(
                vgaCard = profile.recommendedVga,
                bootloaderMode = bootloader,
                tpm2Enabled = profile.needsTpm2,
                nicModel = nic,
                storageController = storageBus,
                ramLimitMb = profile.recommendedRamMb,
                cpuCores = profile.recommendedCores,
                displayBackend = QemuCommandBuilder.DISPLAY_QGE,
                useUnixSocketVnc = true
            )
            repository.updateVm(updated)
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Applied ${profile.osFamilyLabel} guided preset (${profile.recommendedVga}, $bootloader, ${profile.recommendedRamMb}MB)."
            }
            refreshCompatibilityReport(updated, com.ruralerides.snapvm.engine.EngineMode.QEMU_VM)
        }
    }

    fun createEnvironmentFromNaturalLanguage(prompt: String, autoLaunch: Boolean = false) {
        val clean = prompt.trim()
        if (clean.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val hostProfile = com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix.probeHostHardware(appCtx)
            val specs = hostSpecs.value
            val blueprint = com.ruralerides.snapvm.engine.SnappyProCapabilities.parseNaturalLanguageSetup(
                prompt = clean,
                hostProfile = hostProfile,
                hostRamMb = specs.totalRamMb,
                hostCpuCores = specs.cpuCoreCount
            )
            val newId = repository.insertVm(blueprint.vmEntity).toInt()
            val saved = blueprint.vmEntity.copy(id = newId)
            if (blueprint.engineMode == com.ruralerides.snapvm.engine.EngineMode.WINE_CONTAINER) {
                val baseCfg = WineContainerConfigStore.loadOrCreate(appCtx, saved)
                val pinnedOpt = blueprint.preferredProtonRuntime
                val pinnedVer = pinnedOpt?.let { Box64WineRootfsHelper.getInstalledVersionLabel(appCtx, it) }.orEmpty()
                val tunedCfg = baseCfg.copy(
                    dxWrapper = blueprint.wineDxWrapper ?: baseCfg.dxWrapper,
                    box64Preset = blueprint.wineBox64Preset ?: baseCfg.box64Preset,
                    screenSize = blueprint.resolution,
                    preferredBionicRuntime = pinnedOpt?.id ?: baseCfg.preferredBionicRuntime,
                    preferredRuntimeVersionLabel = pinnedVer.ifBlank { baseCfg.preferredRuntimeVersionLabel }
                )
                WineContainerConfigStore.saveConfig(appCtx.filesDir, newId, tunedCfg)
                pinnedOpt?.let {
                    Box64WineRootfsHelper.setSelectedBionicRuntime(appCtx, it, explicitUserChoice = true)
                    _selectedBionicWineRuntime.value = it
                }
            }
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Snappy AI created '${saved.name}': ${blueprint.summary}"
                if (autoLaunch) {
                    launchVm(saved)
                }
            }
        }
    }

    fun analyzeActiveScreenWithSnappy(vm: VirtualMachineEntity?) {
        val isWine = vm != null && com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(vm)
        val frame = if (isWine) wineX11Framebuffer.value else vncFramebuffer.value
        val capture = com.ruralerides.snapvm.engine.SnappyProCapabilities.captureFramebufferForVision(frame)
        if (capture == null) {
            _statusBanner.value = "No live framebuffer active yet — start a VM or Wine session first to inspect its screen."
            return
        }
        val bmp = runCatching {
            android.graphics.BitmapFactory.decodeByteArray(capture.jpegBytes, 0, capture.jpegBytes.size)
        }.getOrNull()
        _statusBanner.value = "Snappy Vision (${capture.width}x${capture.height}): ${capture.offlineVisualHint}"
        inspectLiveScreenWithVision(vm, bmp)
    }

    fun executeSnappyVoiceCommand(vm: VirtualMachineEntity?, transcript: String) {
        val intent = com.ruralerides.snapvm.engine.SnappyProCapabilities.routeVoiceCommand(transcript)
        voiceAutoTunerEngine.ensureTtsInitialized()
        voiceAutoTunerEngine.speakSummary(intent.spokenConfirmation)
        when (intent.action) {
            com.ruralerides.snapvm.engine.SnappyProCapabilities.VoiceActionType.TAKE_VM_SNAPSHOT -> {
                if (vm != null && !com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(vm)) {
                    quickCreateVmCheckpoint(vm)
                } else if (vm != null) {
                    createWinePrefixBackup(vm, "voice")
                }
            }
            com.ruralerides.snapvm.engine.SnappyProCapabilities.VoiceActionType.AUTO_FIX_CRASH -> {
                if (vm != null) {
                    if (com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(vm)) {
                        applyWine16KbSafeRecovery(vm)
                    } else {
                        autoOptimizeVm(vm)
                    }
                }
            }
            com.ruralerides.snapvm.engine.SnappyProCapabilities.VoiceActionType.ANALYZE_LIVE_SCREEN -> {
                analyzeActiveScreenWithSnappy(vm)
            }
            com.ruralerides.snapvm.engine.SnappyProCapabilities.VoiceActionType.TOGGLE_AUDIO_MUTE -> {
                if (vm != null && com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(vm)) {
                    toggleWineAudioMute()
                } else {
                    toggleAudioMute()
                }
            }
            com.ruralerides.snapvm.engine.SnappyProCapabilities.VoiceActionType.CLEAR_SHADER_CACHE -> {
                if (vm != null) clearWineShaderCache(vm)
            }
            com.ruralerides.snapvm.engine.SnappyProCapabilities.VoiceActionType.NATURAL_LANGUAGE_SETUP -> {
                createEnvironmentFromNaturalLanguage(intent.payloadText, autoLaunch = false)
            }
            com.ruralerides.snapvm.engine.SnappyProCapabilities.VoiceActionType.LAUNCH_ACTIVE_TARGET -> {
                if (vm != null) launchVm(vm)
            }
            com.ruralerides.snapvm.engine.SnappyProCapabilities.VoiceActionType.STOP_ACTIVE_TARGET -> {
                if (vm != null && com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(vm)) {
                    stopActiveWineContainer()
                } else {
                    stopActiveVm()
                }
            }
            else -> {
                sendSmartAssistantQuery(vm, intent.payloadText)
            }
        }
    }

    fun refreshLiveRuntimeVersions() {
        if (_isLoadingRuntimeVersions.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isLoadingRuntimeVersions.value = true
            _runtimeVersionsStatus.value = "Fetching live Vanilla Wine, Proton x86_64 & Proton ARM64EC builds from GitHub..."
            val result = com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.fetchLiveRuntimeVersions(
                cacheDir = getApplication<Application>().cacheDir
            )
            _liveRuntimeVersions.value = result.releases
            _runtimeVersionsStatus.value = when {
                result.releases.isNotEmpty() ->
                    "Loaded ${result.releases.size} live builds from ${result.queriedSources.joinToString(", ")}"
                else ->
                    result.errorMessage ?: "Could not load upstream builds (check network)"
            }
            _isLoadingRuntimeVersions.value = false
        }
    }

    fun downloadSpecificRuntimeVersion(
        release: com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.WineProtonReleaseOption
    ) {
        if (_installingReleaseId.value == release.id) {
            return
        }
        if (com.ruralerides.snapvm.engine.VmAssetDownloadManager.activeExtractionSlots.contains(release.targetSlot)) {
            val busyMsg = "Runtime slot ${release.targetSlot.label} is already installing — please wait."
            _statusBanner.value = busyMsg
            return
        }
        _installingReleaseId.value = release.id
        _releaseInstallErrors.value = _releaseInstallErrors.value - release.id
        _statusBanner.value = "Downloading ${release.versionLabel} into ${release.targetSlot.label}..."
        wineProcessManager.appendLog("SYSTEM", "[RUNTIME-CATALOG] Starting live download: ${release.versionLabel} (${release.sourceRepo})")
        assetDownloadManager.downloadRuntimeReleaseVersion(release) { state ->
            viewModelScope.launch(Dispatchers.Main) {
                if (state.phase != AssetDownloadPhase.DOWNLOADING && _installingReleaseId.value == release.id) {
                    _installingReleaseId.value = null
                }
                if (state.phase == AssetDownloadPhase.VERIFIED_READY) {
                    _selectedBionicWineRuntime.value = release.targetSlot
                    refreshPreFlight()
                    _statusBanner.value = "Installed & activated ${release.versionLabel} (${release.targetSlot.label})."
                    wineProcessManager.appendLog("SYSTEM", "[RUNTIME-CATALOG] ACTIVATED: ${release.versionLabel} in ${release.targetSlot.label}")
                    _releaseInstallErrors.value = _releaseInstallErrors.value - release.id
                } else if (state.phase == AssetDownloadPhase.ERROR) {
                    val err = state.errorMessage ?: "Unknown error"
                    _statusBanner.value = "Download failed for ${release.versionLabel}: $err"
                    _releaseInstallErrors.value = _releaseInstallErrors.value + (release.id to err)
                    wineProcessManager.appendLog("STDERR", "[RUNTIME-CATALOG] FAILED ($err)")
                }
            }
        }
    }

    fun wipeAndReinstallRuntime(runtimeOption: BionicWineRuntimeOption) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            Box64WineRootfsHelper.deleteInstalledRuntime(app.filesDir, runtimeOption)
            val assetId = when (runtimeOption) {
                BionicWineRuntimeOption.VANILLA_WINE -> VmAssetId.WINE_VANILLA_BIONIC_ROOTFS
                BionicWineRuntimeOption.PROTON_9_0 -> VmAssetId.WINE_BOX64_MINIMAL_ROOTFS
                BionicWineRuntimeOption.PROTON_11_X64 -> VmAssetId.PROTON_11_X86_64_ROOTFS
                BionicWineRuntimeOption.PROTON_11_ARM64EC -> VmAssetId.PROTON_11_ARM64EC_ROOTFS
            }
            assetDownloadManager.deleteDownloadedAsset(assetId)
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Wiped runtime slot ${runtimeOption.label}. Re-downloading & installing..."
                assetDownloadManager.downloadAsset(assetId) { state ->
                    if (state.phase == AssetDownloadPhase.VERIFIED_READY) {
                        Box64WineRootfsHelper.setSelectedBionicRuntime(app, runtimeOption, explicitUserChoice = true)
                        _selectedBionicWineRuntime.value = runtimeOption
                        refreshPreFlight()
                        _statusBanner.value = "Successfully re-installed ${runtimeOption.label}"
                    }
                }
            }
        }
    }

    fun applyGuidedDeviceSetup(
        goal: com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.GuidedWorkloadGoal,
        chosenRelease: com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.WineProtonReleaseOption? = null,
        targetVm: VirtualMachineEntity? = null,
        autoDownloadMissing: Boolean = true,
        selectedExtraAssets: Set<VmAssetId> = emptySet(),
        createNewContainer: Boolean = false
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val specs = hostSpecs.value
            val hwProfile = com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix.probeHostHardware(appCtx)
            val deviceProfile = DeviceHardwareProfiler.getOrProbeProfile(appCtx)
            val plan = com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.buildGuidedSetupPlan(
                hostSpecs = specs,
                hwProfile = hwProfile,
                goal = goal
            )
            val effectiveSlot = chosenRelease?.targetSlot ?: plan.recommendedSlot
            Box64WineRootfsHelper.setSelectedBionicRuntime(appCtx, effectiveSlot, explicitUserChoice = true)
            _selectedBionicWineRuntime.value = effectiveSlot

            val recommendedTranslator = if (effectiveSlot == BionicWineRuntimeOption.PROTON_11_ARM64EC) {
                com.ruralerides.snapvm.engine.WineTranslatorOption.FEX_EMU
            } else {
                com.ruralerides.snapvm.engine.WineTranslatorOption.BOX64
            }
            val recommendedGfxDriver = when {
                plan.recommendedDxWrapper == com.ruralerides.snapvm.engine.WineDxWrapperOption.WINED3D_OPENGL ->
                    com.ruralerides.snapvm.engine.WineGraphicsDriverOption.ZINK_VULKAN_GL
                hwProfile.gpuRenderer.contains("Qualcomm", ignoreCase = true) ||
                    hwProfile.gpuRenderer.contains("Adreno", ignoreCase = true) ||
                    hwProfile.gpuTier.label.contains("Adreno", ignoreCase = true) ->
                    com.ruralerides.snapvm.engine.WineGraphicsDriverOption.TURNIP_ADRENO
                else -> com.ruralerides.snapvm.engine.WineGraphicsDriverOption.ZINK_VULKAN_GL
            }
            val resolvedVersionLabel = chosenRelease?.versionLabel
                ?: Box64WineRootfsHelper.getInstalledVersionLabel(appCtx, effectiveSlot)
                ?: ""

            // Create a fresh hardware-matched Wine container when requested or when none exist;
            // otherwise update the targeted Wine container in place.
            val existingWineVm = if (createNewContainer) {
                null
            } else {
                targetVm?.takeIf { com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(it) }
                    ?: virtualMachines.value.firstOrNull { com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(it) }
            }

            val createdFresh = existingWineVm == null
            val runtimeShortTitle = when (effectiveSlot) {
                BionicWineRuntimeOption.PROTON_11_ARM64EC -> "Proton 11 ARM64EC"
                BionicWineRuntimeOption.PROTON_11_X64 -> "Proton 11 x86_64"
                BionicWineRuntimeOption.PROTON_9_0 -> "Proton 9"
                BionicWineRuntimeOption.VANILLA_WINE -> "Vanilla Wine"
            }
            val goalShortTitle = goal.title.substringBefore(',').trim()
            val containerName = existingWineVm?.name ?: "$runtimeShortTitle • $goalShortTitle"

            val initialConfig = if (existingWineVm != null) {
                WineContainerConfigStore.loadOrCreate(appCtx, existingWineVm)
            } else {
                com.ruralerides.snapvm.engine.WineContainerConfig(
                    containerId = 0,
                    name = containerName
                )
            }
            val tunedCfgBase = initialConfig.copy(
                name = containerName,
                dxWrapper = plan.recommendedDxWrapper,
                graphicsDriver = recommendedGfxDriver,
                translatorEngine = recommendedTranslator,
                box64Preset = plan.recommendedBox64Preset,
                screenSize = plan.recommendedResolution,
                box64Mmap32 = if (plan.enable16KbPageSafety) false else plan.enable39BitVaGuard,
                preferredBionicRuntime = effectiveSlot.id,
                preferredRuntimeVersionLabel = resolvedVersionLabel
            )

            val tunedVm = if (existingWineVm != null) {
                val updated = WineContainerConfigStore.applyConfigToEntity(
                    vm = existingWineVm.copy(
                        ramLimitMb = plan.recommendedRamMb,
                        cpuCores = plan.recommendedCpuCores,
                        primaryImageName = chosenRelease?.versionLabel ?: effectiveSlot.label,
                        gpuAccelMode = if (plan.recommendedDxWrapper == com.ruralerides.snapvm.engine.WineDxWrapperOption.WINED3D_OPENGL) "SW_OPENGL" else "TURNIP_ZINK_DXVK"
                    ),
                    config = tunedCfgBase
                )
                repository.updateVm(updated)
                updated
            } else {
                val baseEntity = WineContainerConfigStore.applyConfigToEntity(
                    vm = UniversalAutoConfigEngine.applyWineEnvironmentToVm(
                        vm = VirtualMachineEntity(
                            name = containerName,
                            osFamily = "Windows",
                            engineType = VirtualizationEngineType.FEX_WINE_DXVK,
                            architecture = QemuCommandBuilder.ARCH_AARCH64,
                            bootloaderMode = "WINE_USER_SPACE",
                            gpuAccelMode = if (plan.recommendedDxWrapper == com.ruralerides.snapvm.engine.WineDxWrapperOption.WINED3D_OPENGL) "SW_OPENGL" else "TURNIP_ZINK_DXVK",
                            cpuCores = plan.recommendedCpuCores,
                            ramLimitMb = plan.recommendedRamMb,
                            primaryImageUri = "",
                            primaryImageName = chosenRelease?.versionLabel ?: effectiveSlot.label,
                            primaryImageFormat = "ROOTFS",
                            primaryImageSizeBytes = 0L,
                            vmFolderTag = "Wine Containers"
                        ),
                        profile = deviceProfile,
                        environmentType = tunedCfgBase.environmentType
                    ),
                    config = tunedCfgBase
                )
                val id = repository.insertVm(baseEntity).toInt()
                baseEntity.copy(id = id)
            }

            val tunedCfg = tunedCfgBase.copy(containerId = tunedVm.id)
            WineContainerConfigStore.save(appCtx.filesDir, tunedCfg)

            // Fully provision & wire the Wine container prefix right away (same pipeline as createWineEnvironment)
            val prefixDir = File(appCtx.filesDir, "wine_prefix_vm_${tunedVm.id}").apply { mkdirs() }
            runCatching {
                WineContainerConfigStore.applyConfigToPrefix(
                    filesDir = appCtx.filesDir,
                    prefixDir = prefixDir,
                    config = tunedCfg,
                    context = appCtx
                )
                WineContainerConfigStore.ensureWineDosDevices(appCtx.filesDir, prefixDir, tunedCfg)
                com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.provisionSnapVmWineThemeAndSoftware(
                    filesDir = appCtx.filesDir,
                    vm = tunedVm,
                    rootfsOrPrefixBaseDir = prefixDir,
                    context = appCtx,
                    wineConfig = tunedCfg
                )
                val resolvedRuntime = Box64WineRootfsHelper.resolveRuntimeForContainer(appCtx, tunedCfg)
                com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.autoWireAllWineFilesForContainer(
                    filesDir = appCtx.filesDir,
                    nativeLibraryDir = appCtx.applicationInfo.nativeLibraryDir ?: "",
                    prefixDir = prefixDir,
                    config = tunedCfg,
                    resolvedRuntime = resolvedRuntime
                )
                WineContainerConfigStore.syncCatalogToWinePrefix(appCtx.filesDir, tunedVm.id, prefixDir) { _, _ -> }
            }
            softwareManager.refreshVmSoftware(tunedVm.id)
            _selectedWineVmId.value = tunedVm.id
            _workspaceMode.value = SnapVmWorkspaceMode.WINE_CONTAINERS
            _wineTab.value = WineWorkspaceTab.CONTAINERS

            var startedDownloads = 0
            if (autoDownloadMissing) {
                val managed = assetDownloadManager.assetsState.value
                if (chosenRelease != null) {
                    _installingReleaseId.value = chosenRelease.id
                    assetDownloadManager.downloadRuntimeReleaseVersion(chosenRelease) { state ->
                        if (state.phase != AssetDownloadPhase.DOWNLOADING && _installingReleaseId.value == chosenRelease.id) {
                            _installingReleaseId.value = null
                        }
                        if (state.phase == AssetDownloadPhase.VERIFIED_READY) {
                            viewModelScope.launch(Dispatchers.IO) {
                                runCatching {
                                    val refreshedRuntime = Box64WineRootfsHelper.resolveRuntimeForContainer(appCtx, tunedCfg)
                                    com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.autoWireAllWineFilesForContainer(
                                        filesDir = appCtx.filesDir,
                                        nativeLibraryDir = appCtx.applicationInfo.nativeLibraryDir ?: "",
                                        prefixDir = prefixDir,
                                        config = tunedCfg,
                                        resolvedRuntime = refreshedRuntime
                                    )
                                }
                                refreshPreFlight()
                                refreshWineFileWiringReport(tunedVm)
                            }
                        }
                    }
                    startedDownloads++
                }
                // Always download all REQUIRED files, plus any user-checked RECOMMENDED / OPTIONAL files
                val queueIds = LinkedHashSet<VmAssetId>().apply {
                    plan.requiredDownloads.forEach { add(it.assetId) }
                    selectedExtraAssets.forEach { add(it) }
                }
                queueIds.forEach { assetId ->
                    if (chosenRelease != null && assetId == chosenRelease.assetId) return@forEach
                    val phase = managed[assetId]?.phase
                    val alreadyInstalled = phase == AssetDownloadPhase.VERIFIED_READY ||
                        phase == AssetDownloadPhase.DOWNLOADING
                    if (!alreadyInstalled) {
                        assetDownloadManager.downloadAsset(assetId)
                        startedDownloads++
                    }
                }
            }

            refreshPreFlight()
            refreshCompatibilityReport(tunedVm, com.ruralerides.snapvm.engine.EngineMode.WINE_CONTAINER)
            refreshWineFileWiringReport(tunedVm)
            withContext(Dispatchers.Main) {
                val actionPrefix = if (createdFresh) "Created & configured Wine container '${tunedVm.name}'" else "Updated & wired Wine container '${tunedVm.name}'"
                val dlSuffix = if (startedDownloads > 0) " • downloading $startedDownloads pack(s) live" else " • ready to launch"
                _statusBanner.value = "$actionPrefix (${chosenRelease?.versionLabel ?: effectiveSlot.label} + ${plan.recommendedDxWrapper.label})$dlSuffix"
            }
        }
    }

    fun refreshWineFileWiringReport(vm: VirtualMachineEntity? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val targetVm = vm ?: virtualMachines.value.firstOrNull { it.id == _selectedWineVmId.value }
                ?: virtualMachines.value.firstOrNull { com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(it) }
            val cfg = targetVm?.let { WineContainerConfigStore.loadOrCreate(appCtx, it) }
            val prefixDir = targetVm?.let { File(appCtx.filesDir, "wine_prefix_vm_${it.id}") }
            val report = com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.auditWineFileWiring(
                filesDir = appCtx.filesDir,
                nativeLibraryDir = appCtx.applicationInfo.nativeLibraryDir ?: "",
                prefixDir = prefixDir,
                config = cfg,
                globalSelectedSlot = Box64WineRootfsHelper.getSelectedBionicRuntime(appCtx),
                installedVersionLabelProvider = { slot ->
                    Box64WineRootfsHelper.getInstalledVersionLabel(appCtx, slot)
                }
            )
            _wineFileWiringReport.value = report
        }
    }

    fun autoWireActiveWineContainer(vm: VirtualMachineEntity? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val targetVm = vm ?: virtualMachines.value.firstOrNull { it.id == _selectedWineVmId.value }
                ?: virtualMachines.value.firstOrNull { com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(it) }
            val cfg = targetVm?.let { WineContainerConfigStore.loadOrCreate(appCtx, it) }
                ?: com.ruralerides.snapvm.engine.WineContainerConfig(containerId = 0, name = "Global Wine Stack")
            val prefixDir = targetVm?.let { File(appCtx.filesDir, "wine_prefix_vm_${it.id}") }
                ?: File(appCtx.filesDir, "wine_prefix_default")
            val resolved = Box64WineRootfsHelper.resolveRuntimeForContainer(appCtx, cfg)
            val result = com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.autoWireAllWineFilesForContainer(
                filesDir = appCtx.filesDir,
                nativeLibraryDir = appCtx.applicationInfo.nativeLibraryDir ?: "",
                prefixDir = prefixDir,
                config = cfg,
                resolvedRuntime = resolved
            )
            wineProcessManager.appendLog("SYSTEM", result.logSummary)
            assetDownloadManager.refreshLocalAssetInventory()
            refreshPreFlight()
            refreshWineFileWiringReport(targetVm)
            withContext(Dispatchers.Main) {
                _statusBanner.value = "Auto-wired ${result.runtimeSlotLabel}: ${result.stagedDxDllCount} DX DLLs, ${result.stagedFexDllCount} FEX files, ${result.stagedFontCount} fonts, ${result.monoGeckoMirroredCount} Mono/Gecko MSIs."
            }
        }
    }

    fun importCustomWineUrl(
        rawUrl: String,
        target: com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.CustomImportTarget
    ) {
        if (_isCustomImportBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            _isCustomImportBusy.value = true
            _customImportStatus.value = "Starting HTTPS import..."
            val outcome = com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.importFromCustomUrl(
                context = appCtx,
                rawUrl = rawUrl,
                target = target,
                onProgress = { msg -> _customImportStatus.value = msg }
            )
            _isCustomImportBusy.value = false
            outcome.onSuccess { summary ->
                _customImportStatus.value = summary
                wineProcessManager.appendLog("SYSTEM", "[CUSTOM-IMPORT] $summary")
                assetDownloadManager.refreshLocalAssetInventory()
                refreshPreFlight()
                refreshWineFileWiringReport()
                withContext(Dispatchers.Main) { _statusBanner.value = summary }
            }.onFailure { err ->
                val msg = "Import failed: ${err.message ?: "Unknown network or file error"}"
                _customImportStatus.value = msg
                wineProcessManager.appendLog("WARN", "[CUSTOM-IMPORT] $msg")
                withContext(Dispatchers.Main) { _statusBanner.value = msg }
            }
        }
    }

    fun importLocalWineCustomFile(
        uri: android.net.Uri,
        target: com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.CustomImportTarget
    ) {
        if (_isCustomImportBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            _isCustomImportBusy.value = true
            _customImportStatus.value = "Reading local file..."
            val outcome = com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.importFromLocalUri(
                context = appCtx,
                uri = uri,
                target = target,
                onProgress = { msg -> _customImportStatus.value = msg }
            )
            _isCustomImportBusy.value = false
            outcome.onSuccess { summary ->
                _customImportStatus.value = summary
                wineProcessManager.appendLog("SYSTEM", "[LOCAL-IMPORT] $summary")
                assetDownloadManager.refreshLocalAssetInventory()
                refreshPreFlight()
                refreshWineFileWiringReport()
                withContext(Dispatchers.Main) { _statusBanner.value = summary }
            }.onFailure { err ->
                val msg = "Local import failed: ${err.message ?: "Invalid or unsupported file"}"
                _customImportStatus.value = msg
                wineProcessManager.appendLog("WARN", "[LOCAL-IMPORT] $msg")
                withContext(Dispatchers.Main) { _statusBanner.value = msg }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        displayListener?.let { listener ->
            runCatching { displayManager?.unregisterDisplayListener(listener) }
        }
        displayListener = null
        snapCoreVirtualNic.close()
        snapUefiController.stopAll()
        micBridge.stopCapture()
        shareServer.stop()
        lanNsdEngine.shutdown()
        voiceAutoTunerEngine.release()
        usbHelper.release()
        // Keep SnapVmRuntimeHost (QemuProcessManager & VncClient) alive so active VMs keep running in the background.
    }
}
