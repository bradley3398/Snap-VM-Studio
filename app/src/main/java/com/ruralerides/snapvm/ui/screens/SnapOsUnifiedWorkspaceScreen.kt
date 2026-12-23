package com.ruralerides.snapvm.ui.screens

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.InputDevice
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import com.ruralerides.snapvm.engine.AppBrandConfig
import com.ruralerides.snapvm.engine.BootLoopSafeModeGuard
import com.ruralerides.snapvm.engine.QemuOsIsoCatalog
import com.ruralerides.snapvm.engine.SessionProcessWatchdog
import com.ruralerides.snapvm.engine.SnapAiLocalEngine
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import com.ruralerides.snapvm.engine.SnapCaptureAndMacrosEngine
import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore
import com.ruralerides.snapvm.ui.components.SnapAdvancedLogsBadgeButton
import com.ruralerides.snapvm.ui.components.SnapAdvancedLogsSheet
import com.ruralerides.snapvm.ui.components.SnapContainerToolsSheet
import com.ruralerides.snapvm.ui.components.SnapMultiSessionSwitcherStrip
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapLinuxSteamAndGamingEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapPerfPowerEngine
import com.ruralerides.snapvm.engine.SnapPlayLibraryEngine
import com.ruralerides.snapvm.engine.SnapPrefixStudioEngine
import com.ruralerides.snapvm.engine.SnapShellEngine
import com.ruralerides.snapvm.engine.SnapStorageManager
import com.ruralerides.snapvm.engine.SnapStoreAndAppHubEngine
import com.ruralerides.snapvm.engine.SnapSyncAndSnapboxEngine
import com.ruralerides.snapvm.engine.SnapWorkstationEcosystemEngine
import com.ruralerides.snapvm.engine.UniversalDeviceProfiler
import com.ruralerides.snapvm.engine.WineV2SharpnessAndStorageEngine
import com.ruralerides.snapvm.ui.components.SnapCommandPaletteDialog
import com.ruralerides.snapvm.ui.components.SnapLinuxContainerConfigSheet
import com.ruralerides.snapvm.ui.components.SnapOnboardingWizardDialog
import com.ruralerides.snapvm.ui.components.SnapShellTerminalPanel
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogo
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogoKind
import com.ruralerides.snapvm.ui.components.SnapLogoBadgeStyle
import com.ruralerides.snapvm.ui.components.SnapSuiteDashboardSheet
import com.ruralerides.snapvm.ui.components.SnapSuiteTab
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

enum class SnapOsHubSection(val label: String) {
    OVERVIEW("HAL & Perf"),
    SNAPSHELL("SnapShell"),
    SNAPLINUX("SnapLinux"),
    SNAPSTORE("Store & Apps"),
    QEMU_ISOS("QEMU ISOs"),
    SNAPAI("SnapAI"),
    STORAGE_SYNC("Storage & Sync"),
    THEMES_RECIPES("Themes & Macros")
}

/**
 * SnapVM Studio v2.0 — Unified SnapOS Flagship Workspace Screen.
 *
 * Crisp 120Hz Material 3 obsidian layout (`#0B0F14` / `#121821` with `1.dp` hairline borders,
 * `8.dp` rhythm, `48.dp` touch targets) wiring all 13 v2.0 sections to live engines on `Dispatchers.IO`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapOsUnifiedWorkspaceScreen(
    activeThemeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId,
    onSelectThemeId: (SnapOsThemeAndBrandingEngine.SnapOsThemeId) -> Unit,
    activePowerProfile: SnapPerfPowerEngine.PowerProfile,
    onSelectPowerProfile: (SnapPerfPowerEngine.PowerProfile) -> Unit,
    showHudPill: Boolean,
    onToggleHudPill: () -> Unit,
    onOpenSpotlight: () -> Unit,
    onRequestBackToMain: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedSection by remember { mutableStateOf(SnapOsHubSection.OVERVIEW) }
    var deviceProfile by remember { mutableStateOf<UniversalDeviceProfiler.UniversalDeviceProfile?>(null) }
    var telemetry by remember {
        mutableStateOf(
            SnapApiBridgeServer.HostTelemetrySnapshot(
                batteryPercent = -1,
                isCharging = false,
                batteryTempC = 0f,
                thermalStatus = "Normal"
            )
        )
    }
    var safeModeState by remember {
        mutableStateOf(BootLoopSafeModeGuard.SafeModeState("app", 0, 0L, "", false))
    }
    var storageSummary by remember { mutableStateOf<SnapStorageManager.StorageAuditSummary?>(null) }
    var installedLinux by remember { mutableStateOf<List<SnapLinuxContainerEngine.InstalledSnapLinuxInstance>>(emptyList()) }
    var unifiedApps by remember { mutableStateOf<List<SnapStoreAndAppHubEngine.UnifiedAppEntry>>(emptyList()) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var isSimpleMode by remember { mutableStateOf(false) }

    // SnapLinux live desktop session & background Feature Pack queue state
    val desktopSession by SnapLinuxDesktopSessionManager.state.collectAsState()
    val packQueue by SnapLinuxHardeningAndProvisionEngine.packQueueState.collectAsState()
    var masterTemplates by remember { mutableStateOf<List<SnapPrefixStudioEngine.ReusableMasterTemplate>>(emptyList()) }
    var winePrefixDirs by remember { mutableStateOf<List<File>>(emptyList()) }
    var selectedWinePrefix by remember { mutableStateOf<File?>(null) }
    var installedRuntimePacks by remember { mutableStateOf<Set<String>>(emptySet()) }
    var containerHealthMap by remember {
        mutableStateOf<Map<String, SnapLinuxHardeningAndProvisionEngine.ContainerHealthSummary>>(emptyMap())
    }
    var cleanSnapshotIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var cachedRootfsIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var installedIsoSizes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var snapshotRefreshTick by remember { mutableStateOf(0) }

    // SnapLinux Multi-Container Creation & Configure Sheet state
    var showNewContainerSheet by remember { mutableStateOf(false) }
    var newContainerDraftConfig by remember {
        mutableStateOf(
            SnapLinuxContainerConfigStore.createSmartDefaults(
                containerId = "debian_13_desktop",
                name = "Debian 13 Desktop",
                distroId = "debian_13"
            )
        )
    }
    var pendingLocalArchiveConfig by remember {
        mutableStateOf<SnapLinuxContainerConfigStore.SnapLinuxContainerConfig?>(null)
    }
    var editingContainerInstance by remember {
        mutableStateOf<SnapLinuxContainerEngine.InstalledSnapLinuxInstance?>(null)
    }
    var logsTargetInstance by remember {
        mutableStateOf<SnapLinuxContainerEngine.InstalledSnapLinuxInstance?>(null)
    }
    var toolsTargetInstance by remember {
        mutableStateOf<SnapLinuxContainerEngine.InstalledSnapLinuxInstance?>(null)
    }
    var healthAuditTargetInstance by remember {
        mutableStateOf<SnapLinuxContainerEngine.InstalledSnapLinuxInstance?>(null)
    }
    var orphanContainers by remember {
        mutableStateOf<List<SnapLinuxHardeningAndProvisionEngine.OrphanContainerEntry>>(emptyList())
    }
    var showSnapPlayConsole by remember { mutableStateOf(false) }
    var showSuiteSheet by remember { mutableStateOf(false) }
    var suiteInitialTab by remember { mutableStateOf(SnapSuiteTab.SNAPDECK) }
    var showCommandPalette by remember { mutableStateOf(false) }
    var showOnboardingWizard by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val loadedTelemetry = withContext(Dispatchers.IO) {
            runCatching { SnapApiBridgeServer.readDeviceTelemetry(context) }.getOrNull()
        }
        if (loadedTelemetry != null) {
            telemetry = loadedTelemetry
        }
        val ob = withContext(Dispatchers.IO) { SnapWorkstationEcosystemEngine.loadOnboardingState(context.filesDir) }
        if (!ob.completed) {
            showOnboardingWizard = true
        }
    }

    val executeSnapFlowAction: (SnapWorkstationEcosystemEngine.FlowAction) -> Unit = { action ->
        when (action) {
            SnapWorkstationEcosystemEngine.FlowAction.OPEN_SNAPPLAY -> {
                showSuiteSheet = false
                showSnapPlayConsole = true
            }
            SnapWorkstationEcosystemEngine.FlowAction.ENABLE_POWER_SAVER -> {
                onSelectPowerProfile(SnapPerfPowerEngine.PowerProfile.ECO_COOL)
            }
            SnapWorkstationEcosystemEngine.FlowAction.CAP_FPS_30 -> {
                com.ruralerides.snapvm.engine.SnapVmFramePacer.saveMode(
                    context,
                    com.ruralerides.snapvm.engine.SnapVmFramePacer.PacerMode.BATTERY_30
                )
                statusNotice = "SnapFlow capped frame pacer to 30 FPS."
            }
            SnapWorkstationEcosystemEngine.FlowAction.CAP_FPS_60 -> {
                com.ruralerides.snapvm.engine.SnapVmFramePacer.saveMode(
                    context,
                    com.ruralerides.snapvm.engine.SnapVmFramePacer.PacerMode.SMOOTH_60
                )
                statusNotice = "SnapFlow set frame pacer to 60 FPS."
            }
            SnapWorkstationEcosystemEngine.FlowAction.ENFORCE_LAN_LOCK -> {
                scope.launch {
                    val total = withContext(Dispatchers.IO) {
                        installedLinux.sumOf {
                            com.ruralerides.snapvm.engine.SnapCheckpoint2ExtrasEngine.enforceLocalhostOnlyPanicAll(it.containerDir)
                        }
                    }
                    statusNotice = "Locked $total LAN port(s) to localhost-only."
                }
            }
            SnapWorkstationEcosystemEngine.FlowAction.APPLY_SNAPDECK_PROFILE -> {
                suiteInitialTab = SnapSuiteTab.SNAPDECK
                showSuiteSheet = true
                statusNotice = "SnapFlow opened SnapDeck external display profile."
            }
        }
    }

    DisposableEffect(context) {
        val mainHandler = Handler(Looper.getMainLooper())
        fun dispatchTrigger(trigger: SnapWorkstationEcosystemEngine.FlowTrigger) {
            scope.launch {
                val actions = withContext(Dispatchers.IO) {
                    val rules = SnapWorkstationEcosystemEngine.loadSnapFlowRules(context.filesDir)
                    SnapWorkstationEcosystemEngine.evaluateFlowTrigger(rules, trigger)
                }
                actions.forEach { act ->
                    executeSnapFlowAction(act)
                }
            }
        }

        val powerReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_POWER_CONNECTED -> dispatchTrigger(SnapWorkstationEcosystemEngine.FlowTrigger.ON_CHARGER_PLUGGED)
                    Intent.ACTION_BATTERY_LOW -> dispatchTrigger(SnapWorkstationEcosystemEngine.FlowTrigger.ON_LOW_BATTERY)
                }
            }
        }
        val powerFilter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_BATTERY_LOW)
        }
        runCatching {
            ContextCompat.registerReceiver(context, powerReceiver, powerFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }

        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {
                if (displayId != android.view.Display.DEFAULT_DISPLAY) {
                    dispatchTrigger(SnapWorkstationEcosystemEngine.FlowTrigger.ON_MONITOR_CONNECT)
                }
            }
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) = Unit
        }
        runCatching { displayManager?.registerDisplayListener(displayListener, mainHandler) }

        val inputManager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
        val inputListener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) {
                val dev = InputDevice.getDevice(deviceId) ?: return
                val isGamepad = (dev.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                    (dev.sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                if (isGamepad) {
                    dispatchTrigger(SnapWorkstationEcosystemEngine.FlowTrigger.ON_GAMEPAD_CONNECTED)
                }
            }
            override fun onInputDeviceRemoved(deviceId: Int) = Unit
            override fun onInputDeviceChanged(deviceId: Int) = Unit
        }
        runCatching { inputManager?.registerInputDeviceListener(inputListener, mainHandler) }

        onDispose {
            runCatching { context.unregisterReceiver(powerReceiver) }
            runCatching { displayManager?.unregisterDisplayListener(displayListener) }
            runCatching { inputManager?.unregisterInputDeviceListener(inputListener) }
        }
    }

    // SnapLinux Provisioner & XoDos-style Local Archive Import state
    var selectedDesktopProfile by remember { mutableStateOf(SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20) }
    var isProvisioning by remember { mutableStateOf(false) }
    var provisionProgress by remember { mutableFloatStateOf(0f) }
    val provisionLogs = remember { mutableStateListOf<String>() }
    var localRootfsArchives by remember {
        mutableStateOf<List<SnapLinuxContainerEngine.LocalRootfsArchiveCandidate>>(emptyList())
    }

    // Store & Apps live package install state
    var storeTargetDistroId by remember { mutableStateOf<String?>(null) }
    var storeSelectedCategory by remember { mutableStateOf("All") }
    var storeSearchQuery by remember { mutableStateOf("") }
    var storeCustomPkgInput by remember { mutableStateOf("") }
    var isInstallingPackage by remember { mutableStateOf(false) }
    var showStoreLogDrawer by remember { mutableStateOf(false) }
    val storeInstallLogs = remember { mutableStateListOf<String>() }

    // QEMU ISO download & LAN VNC state
    var downloadingIsoId by remember { mutableStateOf<String?>(null) }
    var isoDownloadProgress by remember { mutableFloatStateOf(0f) }
    var lanVncSession by remember { mutableStateOf<QemuOsIsoCatalog.LanVncShareSession?>(null) }

    // SnapAI state
    var aiEndpoint by remember { mutableStateOf(SnapAiLocalEngine.DEFAULT_LOCAL_ENDPOINT) }
    var aiStatus by remember { mutableStateOf<SnapAiLocalEngine.LocalAiServerStatus?>(null) }
    var aiPrompt by remember { mutableStateOf("") }
    var aiReply by remember { mutableStateOf("") }
    var isBootstrappingAi by remember { mutableStateOf(false) }
    val aiServerLogs = remember { mutableStateListOf<String>() }
    var crashLogInput by remember { mutableStateOf("") }
    var crashReport by remember { mutableStateOf<SnapAiLocalEngine.CrashAnalysisReport?>(null) }
    var mcpOutput by remember { mutableStateOf("") }

    // SnapDrop & DLL Editor state
    var snapDropInfo by remember {
        mutableStateOf(SnapSyncAndSnapboxEngine.SnapDropServerInfo(false, "", "", 0, ""))
    }
    var dllEntries by remember {
        mutableStateOf(
            listOf(
                WineV2SharpnessAndStorageEngine.DllOverrideEntry("d3d11", WineV2SharpnessAndStorageEngine.DllOverrideMode.NATIVE_THEN_BUILTIN),
                WineV2SharpnessAndStorageEngine.DllOverrideEntry("dxgi", WineV2SharpnessAndStorageEngine.DllOverrideMode.NATIVE_THEN_BUILTIN),
                WineV2SharpnessAndStorageEngine.DllOverrideEntry("winegstreamer", WineV2SharpnessAndStorageEngine.DllOverrideMode.DISABLED)
            )
        )
    }
    var newDllName by remember { mutableStateOf("") }
    var macros by remember { mutableStateOf<List<SnapCaptureAndMacrosEngine.ContainerMacro>>(emptyList()) }
    var newMacroCmd by remember { mutableStateOf("") }

    // Zero-permission Android SAF picker for XoDos-style local .tar.xz / .tar.gz rootfs import
    val localRootfsPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val fileName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "custom_rootfs.tar.xz"

            scope.launch {
                isProvisioning = true
                provisionLogs.clear()
                provisionProgress = 0.05f
                val customCfg = pendingLocalArchiveConfig
                pendingLocalArchiveConfig = null
                val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
                val res = if (customCfg != null) {
                    SnapLinuxContainerEngine.importLocalRootfsUriToContainer(
                        context = context,
                        uri = uri,
                        displayName = fileName,
                        config = customCfg,
                        isAdrenoGpu = isAdreno
                    ) { step ->
                        provisionProgress = step.progressFraction
                        provisionLogs.add("[${step.stepIndex}/${step.totalSteps}] ${step.stepTitle}: ${step.logLine}")
                    }
                } else {
                    val smartCfg = SnapLinuxContainerConfigStore.createSmartDefaults(
                        containerId = SnapLinuxContainerEngine.generateUniqueContainerId(context.filesDir, fileName.substringBefore('.'), "custom_local"),
                        name = fileName.substringBefore('.'),
                        distroId = "custom_local",
                        deviceProfile = deviceProfile
                    ).copy(desktopProfileId = selectedDesktopProfile.id, themeId = activeThemeId)
                    SnapLinuxContainerEngine.importLocalRootfsUriToContainer(
                        context = context,
                        uri = uri,
                        displayName = fileName,
                        config = smartCfg,
                        isAdrenoGpu = isAdreno
                    ) { step ->
                        provisionProgress = step.progressFraction
                        provisionLogs.add("[${step.stepIndex}/${step.totalSteps}] ${step.stepTitle}: ${step.logLine}")
                    }
                }
                isProvisioning = false
                val (refreshedLinux, refreshedStorage, refreshedApps) = withContext(Dispatchers.IO) {
                    Triple(
                        SnapLinuxContainerEngine.listInstalledDistros(context.filesDir),
                        SnapStorageManager.auditAppStorage(context),
                        SnapStoreAndAppHubEngine.scanUnifiedAppDrawer(context.filesDir)
                    )
                }
                installedLinux = refreshedLinux
                storageSummary = refreshedStorage
                unifiedApps = refreshedApps
                snapshotRefreshTick++
                statusNotice = res.fold(
                    onSuccess = { "Imported container '${it.displayTitle}' (${it.fileCount} files, ${formatStorageSize(it.diskBytes)})" },
                    onFailure = { "Local rootfs import failed: ${it.message}" }
                )
            }
        }
    }

    // Zero-permission Android SAF picker for importing a local ARM64 proot binary or .zip fallback
    val localProotPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val fileName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "proot"

            scope.launch {
                isProvisioning = true
                provisionLogs.clear()
                provisionProgress = 0.25f
                val res = SnapLinuxContainerEngine.importLocalProotUri(
                    context = context,
                    uri = uri,
                    displayName = fileName
                ) { logLine ->
                    provisionLogs.add(logLine)
                }
                provisionProgress = if (res.isSuccess) 1.0f else 0f
                isProvisioning = false
                statusNotice = res.fold(
                    onSuccess = { "Imported ARM64 PRoot: ${it.name} (${it.length() / 1024} KB)" },
                    onFailure = { "Local PRoot import failed: ${it.message}" }
                )
            }
        }
    }

    // Full-screen Live SNAPVM-X11 Linux Desktop Viewer takes precedence when open
    if (desktopSession.isViewerOpen) {
        SnapLinuxX11DesktopViewer(
            activeThemeId = activeThemeId,
            activePowerProfile = activePowerProfile,
            showHudPill = showHudPill,
            onOpenSpotlight = onOpenSpotlight,
            onCyclePowerProfile = {
                val entries = SnapPerfPowerEngine.PowerProfile.entries
                val next = entries[(entries.indexOf(activePowerProfile) + 1) % entries.size]
                onSelectPowerProfile(next)
            },
            onOpenShell = {
                SnapLinuxDesktopSessionManager.minimizeViewer()
                selectedSection = SnapOsHubSection.SNAPSHELL
            },
            onMinimize = {
                SnapLinuxDesktopSessionManager.minimizeViewer()
            },
            onStopAndClose = {
                scope.launch {
                    SnapLinuxDesktopSessionManager.stopDesktop()
                    statusNotice = "Stopped SnapLinux desktop session."
                }
            }
        )
        return
    }

    BackHandler(enabled = selectedSection != SnapOsHubSection.OVERVIEW) {
        selectedSection = SnapOsHubSection.OVERVIEW
    }

    LaunchedEffect(Unit) {
        deviceProfile = UniversalDeviceProfiler.probeDevice(context)
        val snapshot = withContext(Dispatchers.IO) {
            val safe = BootLoopSafeModeGuard.readState(context.filesDir, "app")
            val simple = com.ruralerides.snapvm.engine.SnapEndgameSuiteEngine.loadSimpleMode(context.filesDir)
            val storage = SnapStorageManager.auditAppStorage(context)
            SnapShellEngine.ensureProvisioned(
                filesDir = context.filesDir,
                apiPort = SnapApiBridgeServer.activePort,
                apiToken = SnapApiBridgeServer.sessionToken
            )
            val linux = SnapLinuxContainerEngine.listInstalledDistros(context.filesDir)
            val templates = SnapPrefixStudioEngine.listMasterTemplates(context.filesDir)
            val prefixes = File(context.filesDir, "wine_prefixes").listFiles()
                ?.filter { it.isDirectory }
                ?.sortedBy { it.name }
                .orEmpty()
            val archives = SnapLinuxContainerEngine.scanLocalRootfsDropFolders(context.filesDir)
            val apps = SnapStoreAndAppHubEngine.scanUnifiedAppDrawer(context.filesDir)
            val drop = SnapSyncAndSnapboxEngine.currentSnapDropInfo(context.filesDir)
            val loadedMacros = SnapCaptureAndMacrosEngine.loadMacros(context.filesDir)
            arrayOf(safe, simple, storage, linux, templates, prefixes, archives, apps, drop, loadedMacros)
        }
        @Suppress("UNCHECKED_CAST")
        run {
            safeModeState = snapshot[0] as BootLoopSafeModeGuard.SafeModeState
            isSimpleMode = snapshot[1] as Boolean
            storageSummary = snapshot[2] as SnapStorageManager.StorageAuditSummary
            installedLinux = snapshot[3] as List<SnapLinuxContainerEngine.InstalledSnapLinuxInstance>
            masterTemplates = snapshot[4] as List<SnapPrefixStudioEngine.ReusableMasterTemplate>
            winePrefixDirs = snapshot[5] as List<File>
            if (selectedWinePrefix == null) selectedWinePrefix = winePrefixDirs.firstOrNull()
            localRootfsArchives = snapshot[6] as List<SnapLinuxContainerEngine.LocalRootfsArchiveCandidate>
            if (storeTargetDistroId == null) {
                storeTargetDistroId = installedLinux.firstOrNull()?.containerId
            }
            unifiedApps = snapshot[7] as List<SnapStoreAndAppHubEngine.UnifiedAppEntry>
            snapDropInfo = snapshot[8] as SnapSyncAndSnapboxEngine.SnapDropServerInfo
            macros = snapshot[9] as List<SnapCaptureAndMacrosEngine.ContainerMacro>
        }
        aiStatus = SnapAiLocalEngine.probeServerStatus(aiEndpoint)
    }

    LaunchedEffect(selectedWinePrefix) {
        val prefix = selectedWinePrefix
        installedRuntimePacks = if (prefix == null) {
            emptySet()
        } else {
            withContext(Dispatchers.IO) {
                SnapPrefixStudioEngine.inspectInstalledRuntimePacks(prefix)
            }
        }
    }

    LaunchedEffect(installedLinux, snapshotRefreshTick, deviceProfile, isProvisioning) {
        val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
        val (healthMap, cleanIds, cachedIds, orphans) = withContext(Dispatchers.IO) {
            val hMap = installedLinux.associate { inst ->
                inst.containerId to SnapLinuxHardeningAndProvisionEngine.computeContainerHealth(inst, isAdreno)
            }
            val cIds = installedLinux.filter { SnapPrefixStudioEngine.hasCleanSnapshot(it) }
                .map { it.containerId }
                .toSet()
            val tarIds = SnapLinuxContainerEngine.DISTRO_CATALOG
                .filter { it.rootfsUrlArm64.isNotBlank() && SnapLinuxContainerEngine.findCachedRootfsTarball(context.filesDir, it.id) != null }
                .map { it.id }
                .toSet()
            val foundOrphans = SnapLinuxHardeningAndProvisionEngine.listOrphanContainers(context.filesDir)
            arrayOf(hMap, cIds, tarIds, foundOrphans)
        }
        @Suppress("UNCHECKED_CAST")
        run {
            containerHealthMap = healthMap as Map<String, SnapLinuxHardeningAndProvisionEngine.ContainerHealthSummary>
            cleanSnapshotIds = cleanIds as Set<String>
            cachedRootfsIds = cachedIds as Set<String>
            orphanContainers = orphans as List<SnapLinuxHardeningAndProvisionEngine.OrphanContainerEntry>
        }
    }

    LaunchedEffect(downloadingIsoId) {
        installedIsoSizes = withContext(Dispatchers.IO) {
            QemuOsIsoCatalog.VERIFIED_OPEN_SOURCE_ISOS.mapNotNull { iso ->
                QemuOsIsoCatalog.installedIsoFile(context, iso)?.let { iso.id to it.length() }
            }.toMap()
        }
    }

    // Modal: + New Linux Container Full Configuration Wizard
    if (showNewContainerSheet) {
        SnapLinuxContainerConfigSheet(
            initialConfig = newContainerDraftConfig,
            isEditingExisting = false,
            isCurrentlyRunning = false,
            activeThemeId = activeThemeId,
            onDismiss = { showNewContainerSheet = false },
            onRequestLocalArchiveCreate = { cfg ->
                showNewContainerSheet = false
                pendingLocalArchiveConfig = cfg
                localRootfsPicker.launch(arrayOf("*/*"))
            },
            onOciContainerCreated = { msg ->
                statusNotice = msg
                scope.launch {
                    val (refreshedLinux, refreshedStorage, refreshedApps) = withContext(Dispatchers.IO) {
                        Triple(
                            SnapLinuxContainerEngine.listInstalledDistros(context.filesDir),
                            SnapStorageManager.auditAppStorage(context),
                            SnapStoreAndAppHubEngine.scanUnifiedAppDrawer(context.filesDir)
                        )
                    }
                    installedLinux = refreshedLinux
                    storageSummary = refreshedStorage
                    unifiedApps = refreshedApps
                }
            },
            onSave = { cfg, _ ->
                showNewContainerSheet = false
                val spec = SnapLinuxContainerEngine.DISTRO_CATALOG.firstOrNull { it.id == cfg.distroId }
                    ?: SnapLinuxContainerEngine.DISTRO_CATALOG.first()
                val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
                scope.launch {
                    isProvisioning = true
                    provisionLogs.clear()
                    provisionProgress = 0.05f
                    val res = SnapLinuxContainerEngine.provisionMultiContainer(
                        context = context,
                        config = cfg,
                        distro = spec,
                        isAdrenoGpu = isAdreno
                    ) { step ->
                        provisionProgress = step.progressFraction
                        provisionLogs.add("[${step.stepIndex}/${step.totalSteps}] ${step.stepTitle}: ${step.logLine}")
                    }
                    isProvisioning = false
                    val (refreshedLinux, refreshedStorage, refreshedApps) = withContext(Dispatchers.IO) {
                        Triple(
                            SnapLinuxContainerEngine.listInstalledDistros(context.filesDir),
                            SnapStorageManager.auditAppStorage(context),
                            SnapStoreAndAppHubEngine.scanUnifiedAppDrawer(context.filesDir)
                        )
                    }
                    installedLinux = refreshedLinux
                    storageSummary = refreshedStorage
                    if (storeTargetDistroId == null) {
                        storeTargetDistroId = refreshedLinux.firstOrNull()?.containerId
                    }
                    unifiedApps = refreshedApps
                    statusNotice = res.fold(
                        onSuccess = { "Created Linux container '${it.displayTitle}' (${it.config.resolutionLabel}, ${formatStorageSize(it.diskBytes)})" },
                        onFailure = { "Container creation failed: ${it.message}" }
                    )
                }
            }
        )
    }

    // Modal: Configure Already-Created Linux Container (without wiping rootfs!)
    editingContainerInstance?.let { targetInst ->
        val isRunningThis = desktopSession.phase == SnapLinuxDesktopSessionManager.DesktopPhase.RUNNING &&
            desktopSession.activeContainerId == targetInst.containerId
        SnapLinuxContainerConfigSheet(
            initialConfig = targetInst.config,
            isEditingExisting = true,
            isCurrentlyRunning = isRunningThis,
            activeThemeId = activeThemeId,
            onDismiss = { editingContainerInstance = null },
            onSave = { updatedCfg, restartNow ->
                editingContainerInstance = null
                val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
                scope.launch {
                    val saved = SnapLinuxContainerEngine.saveAndApplyContainerConfig(
                        filesDir = context.filesDir,
                        instance = targetInst,
                        updatedConfig = updatedCfg,
                        isAdrenoGpu = isAdreno
                    )
                    installedLinux = withContext(Dispatchers.IO) {
                        SnapLinuxContainerEngine.listInstalledDistros(context.filesDir)
                    }
                    saved.onSuccess { updatedInst ->
                        statusNotice = "Saved config.json for '${updatedInst.displayTitle}' (${updatedInst.config.resolutionLabel}, ${updatedInst.config.dpi} DPI)"
                        if (restartNow && isRunningThis) {
                            SnapLinuxDesktopSessionManager.deployDesktop(context = context, distro = updatedInst)
                        }
                    }.onFailure { err ->
                        statusNotice = "Failed saving container config: ${err.message}"
                    }
                }
            }
        )
    }

    // Modal: Universal Per-Container Advanced Logs & Smart Auto-Fix Console
    logsTargetInstance?.let { targetInst ->
        SnapAdvancedLogsSheet(
            scope = SnapLinuxContainerLogStore.TargetScope.LINUX,
            ownerId = targetInst.containerId,
            displayTitle = targetInst.displayTitle,
            onDismiss = { logsTargetInstance = null },
            onExecuteAutoFix = { action ->
                val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
                when (action) {
                    SnapLinuxContainerLogStore.AutoFixActionId.REPAIR_CONTAINER -> {
                        logsTargetInstance = null
                        scope.launch {
                            statusNotice = "Repairing '${targetInst.displayTitle}'..."
                            val rep = SnapLinuxHardeningAndProvisionEngine.repairContainer(
                                context = context,
                                instance = targetInst,
                                isAdrenoGpu = isAdreno,
                                onLogLine = { line ->
                                    SnapLinuxContainerLogStore.appendLinuxAuto(context.filesDir, targetInst.containerId, line)
                                }
                            )
                            statusNotice = rep.fold(
                                onSuccess = { "Repaired '${targetInst.displayTitle}' (exit=${it.exitCode})." },
                                onFailure = { "Repair failed: ${it.message}" }
                            )
                            installedLinux = withContext(Dispatchers.IO) {
                                SnapLinuxContainerEngine.listInstalledDistros(context.filesDir)
                            }
                        }
                    }
                    SnapLinuxContainerLogStore.AutoFixActionId.BOOT_SAFE_MODE -> {
                        logsTargetInstance = null
                        scope.launch {
                            val updated = SnapLinuxContainerEngine.saveAndApplyContainerConfig(
                                filesDir = context.filesDir,
                                instance = targetInst,
                                updatedConfig = targetInst.config.copy(safeModeForced = true),
                                isAdrenoGpu = isAdreno
                            )
                            updated.onSuccess { inst ->
                                SnapLinuxDesktopSessionManager.deployDesktop(context = context, distro = inst)
                            }
                        }
                    }
                    SnapLinuxContainerLogStore.AutoFixActionId.TOGGLE_NO_SECCOMP -> {
                        scope.launch {
                            val nextFlag = !targetInst.config.forceNoSeccomp
                            val updated = SnapLinuxContainerEngine.saveAndApplyContainerConfig(
                                filesDir = context.filesDir,
                                instance = targetInst,
                                updatedConfig = targetInst.config.copy(forceNoSeccomp = nextFlag),
                                isAdrenoGpu = isAdreno
                            )
                            updated.onSuccess {
                                logsTargetInstance = it
                                installedLinux = SnapLinuxContainerEngine.listInstalledDistros(context.filesDir)
                                statusNotice = "Set PROOT_NO_SECCOMP=${if (nextFlag) "1" else "0"} for '${it.displayTitle}'."
                            }
                        }
                    }
                    SnapLinuxContainerLogStore.AutoFixActionId.ADVANCE_X11_DISPLAY -> {
                        val nextLease = SnapDisplayPortPool.advanceLinuxDisplay(context.cacheDir, targetInst.containerId)
                        statusNotice = if (nextLease != null) {
                            "Advanced '${targetInst.displayTitle}' to ${nextLease.badgeLabel}."
                        } else {
                            "All SnapLinux X11 display slots (:10–:19) are currently occupied."
                        }
                    }
                    SnapLinuxContainerLogStore.AutoFixActionId.CLEAN_CACHE -> {
                        scope.launch {
                            val refreshedStorage = withContext(Dispatchers.IO) {
                                SnapLinuxHardeningAndProvisionEngine.scrubStartupOrphans(context.filesDir, context.cacheDir)
                                SnapStorageManager.auditAppStorage(context)
                            }
                            statusNotice = "Cleaned orphaned downloads & temporary caches."
                            storageSummary = refreshedStorage
                        }
                    }
                }
            },
            onAskSnapAi = { errContext ->
                logsTargetInstance = null
                selectedSection = SnapOsHubSection.SNAPAI
                statusNotice = "Loaded ${targetInst.displayTitle} error tail into SnapAI diagnostics."
                SnapLinuxContainerLogStore.appendLinuxAuto(context.filesDir, targetInst.containerId, "[SnapAI] Queued diagnosis context (${errContext.length} chars)")
            }
        )
    }

    // Modal: On-Phone Health Audit & One-Tap Repair (replaces PC/ADB audit scripts)
    healthAuditTargetInstance?.let { targetInst ->
        com.ruralerides.snapvm.ui.components.SnapContainerHealthAuditDialog(
            instance = targetInst,
            isAdrenoGpu = deviceProfile?.gpuVendorFamily?.supportsTurnip == true,
            onDismiss = { healthAuditTargetInstance = null },
            onContainersChanged = {
                snapshotRefreshTick++
                scope.launch {
                    val (refreshedLinux, refreshedOrphans, refreshedStorage) = withContext(Dispatchers.IO) {
                        Triple(
                            SnapLinuxContainerEngine.listInstalledDistros(context.filesDir),
                            SnapLinuxHardeningAndProvisionEngine.listOrphanContainers(context.filesDir),
                            SnapStorageManager.auditAppStorage(context)
                        )
                    }
                    installedLinux = refreshedLinux
                    orphanContainers = refreshedOrphans
                    storageSummary = refreshedStorage
                }
            },
            onStatusMessage = { msg -> statusNotice = msg }
        )
    }

    // Modal: Per-Container Workstation Tools (Apps, Files, Packages/OCI, Ports, Processes, Dev/SSH, Snapshots, GPU Bench)
    toolsTargetInstance?.let { targetInst ->
        SnapContainerToolsSheet(
            instance = targetInst,
            isAdrenoGpu = deviceProfile?.gpuVendorFamily?.supportsTurnip == true,
            onDismiss = { toolsTargetInstance = null },
            onContainersChanged = {
                snapshotRefreshTick++
                scope.launch {
                    val (refreshedLinux, refreshedStorage) = withContext(Dispatchers.IO) {
                        SnapLinuxContainerEngine.listInstalledDistros(context.filesDir) to
                            SnapStorageManager.auditAppStorage(context)
                    }
                    installedLinux = refreshedLinux
                    storageSummary = refreshedStorage
                }
            },
            onStatusMessage = { msg -> statusNotice = msg }
        )
    }

    if (showSnapPlayConsole) {
        SnapPlayConsoleScreen(
            gpuRendererName = deviceProfile?.gpuRendererRaw ?: "Auto",
            onLaunchItem = { item, recipe ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        SnapPlayLibraryEngine.recordSessionPlaytime(
                            filesDir = context.filesDir,
                            gameId = item.id,
                            addedSeconds = 0L,
                            coverArtPath = item.coverArtPath
                        )
                    }
                    when (item.kind) {
                        SnapPlayLibraryEngine.LibraryItemKind.LINUX_APP -> {
                            val containerId = item.targetPath.substringBefore(':')
                            val inst = installedLinux.firstOrNull { it.containerId == containerId }
                            if (inst != null) {
                                showSnapPlayConsole = false
                                SnapLinuxDesktopSessionManager.deployDesktop(context = context, distro = inst)
                                statusNotice = "Launched '${item.title}' in ${inst.displayTitle} (${recipe.upscalerMode.label})."
                            } else {
                                statusNotice = "Linux container '$containerId' not found for '${item.title}'."
                            }
                        }
                        SnapPlayLibraryEngine.LibraryItemKind.QEMU_VM -> {
                            showSnapPlayConsole = false
                            selectedSection = SnapOsHubSection.QEMU_ISOS
                            statusNotice = "Loaded VM '${item.title}' recipe (${recipe.upscalerMode.label}, ${if (recipe.fpsCap == 0) "Uncapped" else "${recipe.fpsCap} FPS"}). Launch it from the VMs tab."
                        }
                        SnapPlayLibraryEngine.LibraryItemKind.WINDOWS_EXE,
                        SnapPlayLibraryEngine.LibraryItemKind.STEAM_MANIFEST,
                        SnapPlayLibraryEngine.LibraryItemKind.GOG_EPIC -> {
                            showSnapPlayConsole = false
                            statusNotice = "Prepared '${item.title}' with ${recipe.translatorBackend.label} / ${recipe.translatorPreset.label} (${recipe.upscalerMode.label}). Launch from Wine tab."
                        }
                    }
                }
            },
            onExitToStudio = { showSnapPlayConsole = false }
        )
        return
    }

    if (showSuiteSheet) {
        SnapSuiteDashboardSheet(
            deviceProfile = deviceProfile,
            initialTab = suiteInitialTab,
            onDismiss = { showSuiteSheet = false },
            onExecuteFlowAction = executeSnapFlowAction,
            onStatusMessage = { msg -> statusNotice = msg }
        )
    }

    if (showCommandPalette) {
        val paletteCommands = remember(installedLinux) {
            buildList {
                add(SnapWorkstationEcosystemEngine.PaletteCommand("open_snapplay", "SnapPlay Console", "Big-Picture offline gaming & app carousel", "Console", "games play deck"))
                add(SnapWorkstationEcosystemEngine.PaletteCommand("suite_snapdeck", "SnapDeck Unlimited", "External displays, PC bridge & Silicon Audit", "Suite", "hdmi dex monitor"))
                add(SnapWorkstationEcosystemEngine.PaletteCommand("suite_power", "SnapPower Telemetry", "Live watts, temp & thermal cruise control", "Suite", "battery watts heat"))
                add(SnapWorkstationEcosystemEngine.PaletteCommand("suite_storage", "SnapStorage Treemap", "Disk breakdown, QCOW2 inspector & cache scrub", "Suite", "disk cleanup space"))
                add(SnapWorkstationEcosystemEngine.PaletteCommand("suite_doctor", "Signal 9 Doctor & Privacy", "Phantom process killer fix & zero-tracker audit", "Doctor", "signal9 adb privacy"))
                add(SnapWorkstationEcosystemEngine.PaletteCommand("suite_remote", "Remote Client & HW Bridge", "SSH/SFTP/VNC bookmarks & USB/Camera status", "Remote", "ssh sftp vnc usb"))
                add(SnapWorkstationEcosystemEngine.PaletteCommand("suite_flow", "SnapFlow & SnapVerify", "Local automations & compatibility report", "Auto", "rules verify report"))
                add(SnapWorkstationEcosystemEngine.PaletteCommand("spotlight", "Spotlight Search", "Search apps, VMs & containers", "Nav", "find"))
                SnapOsHubSection.entries.forEach { sec ->
                    add(SnapWorkstationEcosystemEngine.PaletteCommand("sec_${sec.name}", "Go to ${sec.label}", "Switch workspace tab", "Tab", sec.name))
                }
                installedLinux.forEach { inst ->
                    add(SnapWorkstationEcosystemEngine.PaletteCommand("linux_${inst.containerId}", "Launch ${inst.displayTitle}", "Open SnapLinux desktop session", "Linux", inst.config.distroId))
                }
            }
        }
        SnapCommandPaletteDialog(
            commands = paletteCommands,
            onSelectCommand = { cmd ->
                showCommandPalette = false
                when {
                    cmd.id == "open_snapplay" -> showSnapPlayConsole = true
                    cmd.id == "suite_snapdeck" -> { suiteInitialTab = SnapSuiteTab.SNAPDECK; showSuiteSheet = true }
                    cmd.id == "suite_power" -> { suiteInitialTab = SnapSuiteTab.POWER; showSuiteSheet = true }
                    cmd.id == "suite_storage" -> { suiteInitialTab = SnapSuiteTab.STORAGE; showSuiteSheet = true }
                    cmd.id == "suite_doctor" -> { suiteInitialTab = SnapSuiteTab.DOCTOR; showSuiteSheet = true }
                    cmd.id == "suite_remote" -> { suiteInitialTab = SnapSuiteTab.REMOTE; showSuiteSheet = true }
                    cmd.id == "suite_flow" -> { suiteInitialTab = SnapSuiteTab.SNAPFLOW; showSuiteSheet = true }
                    cmd.id == "spotlight" -> onOpenSpotlight()
                    cmd.id.startsWith("sec_") -> {
                        SnapOsHubSection.entries.firstOrNull { "sec_${it.name}" == cmd.id }?.let { selectedSection = it }
                    }
                    cmd.id.startsWith("linux_") -> {
                        val cid = cmd.id.removePrefix("linux_")
                        installedLinux.firstOrNull { it.containerId == cid }?.let { inst ->
                            SnapLinuxDesktopSessionManager.deployDesktop(context = context, distro = inst)
                        }
                    }
                }
            },
            onDismiss = { showCommandPalette = false }
        )
    }

    if (showOnboardingWizard) {
        SnapOnboardingWizardDialog(
            onComplete = { track ->
                showOnboardingWizard = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        SnapWorkstationEcosystemEngine.saveOnboardingState(
                            context.filesDir,
                            SnapWorkstationEcosystemEngine.OnboardingState(
                                completed = true,
                                selectedTrack = track,
                                completedAtMs = System.currentTimeMillis()
                            )
                        )
                    }
                    when (track) {
                        SnapWorkstationEcosystemEngine.StarterTrack.GAMING_CONSOLE -> showSnapPlayConsole = true
                        SnapWorkstationEcosystemEngine.StarterTrack.LINUX_WORKSTATION -> selectedSection = SnapOsHubSection.SNAPLINUX
                        SnapWorkstationEcosystemEngine.StarterTrack.WINDOWS_VM_LAB -> selectedSection = SnapOsHubSection.QEMU_ISOS
                        SnapWorkstationEcosystemEngine.StarterTrack.DEV_BOX -> { suiteInitialTab = SnapSuiteTab.REMOTE; showSuiteSheet = true }
                    }
                    statusNotice = "Workspace ready for ${track.label}."
                }
            },
            onSkip = {
                showOnboardingWizard = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        SnapWorkstationEcosystemEngine.saveOnboardingState(
                            context.filesDir,
                            SnapWorkstationEcosystemEngine.OnboardingState(completed = true, completedAtMs = System.currentTimeMillis())
                        )
                    }
                }
            }
        )
    }

    val bg = activeThemeId.bgColor()
    val cardBg = activeThemeId.surfaceColor()
    val border = activeThemeId.borderColor()
    val accent = activeThemeId.primaryAccentColor()
    val secondary = activeThemeId.secondaryAccentColor()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.isCtrlPressed && ev.key == Key.K) {
                    showCommandPalette = true
                    true
                } else false
            }
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("snapos_v2_root")
    ) {
        // Sharp v2.0 Header Strip
        Surface(
            color = cardBg,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "${AppBrandConfig.APP_NAME} • ${AppBrandConfig.SUITE_NAME}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = deviceProfile?.shortBadge() ?: "Probing Universal Hardware HAL...",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = { showSnapPlayConsole = true },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("open_snapplay_console_btn"),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        border = BorderStroke(1.dp, Color(0xFF22C55E).copy(alpha = 0.7f))
                    ) {
                        Icon(Icons.Default.SportsEsports, contentDescription = "Open SnapPlay Console", tint = Color(0xFF22C55E), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("SnapPlay", color = Color(0xFF22C55E), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = { suiteInitialTab = SnapSuiteTab.SNAPDECK; showSuiteSheet = true },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("open_suite_sheet_btn"),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.7f))
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = "Open Suite Controls", tint = accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Suite", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = { showCommandPalette = true },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("open_command_palette_btn"),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        border = BorderStroke(1.dp, border)
                    ) {
                        Text("Ctrl+K", color = Color(0xFFE2E8F0), fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onOpenSpotlight,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("snapos_open_spotlight"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.6f))
                    ) {
                        Icon(Icons.Default.Search, contentDescription = "Open Spotlight", tint = accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Search", color = accent, fontSize = 12.sp, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onToggleHudPill,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("snapos_toggle_hud_pill"),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        border = BorderStroke(1.dp, if (showHudPill) secondary else border)
                    ) {
                        Text(if (showHudPill) "HUD On" else "HUD Off", color = if (showHudPill) secondary else Color(0xFFCBD5E1), fontSize = 12.sp, maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = {
                            val next = !isSimpleMode
                            isSimpleMode = next
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    com.ruralerides.snapvm.engine.SnapEndgameSuiteEngine.saveSimpleMode(context.filesDir, next)
                                }
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("snapos_simple_mode_toggle"),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        border = BorderStroke(1.dp, if (isSimpleMode) Color(0xFF22C55E) else border)
                    ) {
                        Text(
                            if (isSimpleMode) "Simple Mode" else "Pro Studio",
                            color = if (isSimpleMode) Color(0xFF22C55E) else Color(0xFFE2E8F0),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        if (isSimpleMode) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("snapos_simple_mode_cards"),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                com.ruralerides.snapvm.engine.SnapEndgameSuiteEngine.SIMPLE_MODE_QUICK_CARDS.forEach { card ->
                    Surface(
                        onClick = {
                            when (card.routeKey) {
                                "linux" -> selectedSection = SnapOsHubSection.SNAPLINUX
                                "wine" -> selectedSection = SnapOsHubSection.SNAPSTORE
                                "vms" -> selectedSection = SnapOsHubSection.QEMU_ISOS
                            }
                        },
                        color = cardBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 68.dp)
                            .testTag("simple_card_${card.id}")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                card.title,
                                color = Color(0xFFF8FAFC),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                card.subtitle,
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Safe Mode Recovery Banner (Section 1)
        if (safeModeState.safeModeActive) {
            Spacer(Modifier.height(8.dp))
            Surface(
                color = Color(0xFF3F1D1D),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Color(0xFFEF4444)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("safe_mode_recovery_banner")
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, contentDescription = "Safe Mode Active", tint = Color(0xFFFCA5A5))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("Boot-Loop Safe Mode Active (llvmpipe)", fontWeight = FontWeight.Bold, color = Color(0xFFFEE2E2), fontSize = 13.sp)
                            Text("Crashes: ${safeModeState.consecutiveCrashes} • ${safeModeState.lastCrashReason}", color = Color(0xFFFECACA), fontSize = 11.sp, maxLines = 2)
                        }
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                safeModeState = withContext(Dispatchers.IO) {
                                    BootLoopSafeModeGuard.clearSafeMode(context.filesDir, "app")
                                }
                                statusNotice = "Safe Mode cleared. Normal GPU driver path restored."
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("safe_mode_clear_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                    ) {
                        Text("Exit Safe Mode", fontSize = 12.sp)
                    }
                }
            }
        }

        statusNotice?.let { notice ->
            Spacer(Modifier.height(6.dp))
            Surface(
                color = secondary.copy(alpha = 0.14f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, secondary.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = notice,
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Horizontal Section Pill Rail (48.dp minimum height)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SnapOsHubSection.entries.forEach { sec ->
                val selected = sec == selectedSection
                FilterChip(
                    selected = selected,
                    onClick = { selectedSection = sec },
                    label = { Text(sec.label, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("snapos_tab_${sec.name.lowercase()}"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = accent.copy(alpha = 0.22f),
                        selectedLabelColor = accent,
                        containerColor = cardBg,
                        labelColor = Color(0xFFCBD5E1)
                    ),
                    border = BorderStroke(1.dp, if (selected) accent else border)
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            when (selectedSection) {
                SnapOsHubSection.OVERVIEW -> {
                    item {
                        val prof = deviceProfile
                        SharpSectionCard(title = "Universal Device HAL (Zero Hardcoding)", icon = Icons.Default.Memory, cardBg = cardBg, border = border, accent = accent) {
                            if (prof == null) {
                                Text("Probing sysfs CPU topology, EGL GPU vendor, and kernel page size...", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            } else {
                                KeyValueRow("Device / SDK", "${prof.manufacturer} ${prof.model} (API ${prof.sdkInt})")
                                KeyValueRow("CPU Clusters", "${prof.cpuTopology.summary()} | PerfMask=[${prof.cpuTopology.performanceAndPrimeMask}]")
                                KeyValueRow("GPU HAL Route", "${prof.gpuVendorFamily.displayName} -> ${prof.recommendedGpuPath.label}")
                                KeyValueRow("Page Size & RAM", "${prof.kernel.pageSizeBytes / 1024} KB Pages (16KB=${prof.kernel.is16KbPageDevice}) • ${prof.totalRamMb} MB (${prof.ramTier.label})")
                                KeyValueRow("Kernel Sync", "SSBS=${prof.kernel.hasArm64Ssbs} • fsync=${prof.kernel.supportsFsync} • ntsync=${prof.kernel.supportsNtsync} • esync=${prof.kernel.supportsEsync}")
                                KeyValueRow("SnapAPI Bridge", if (SnapApiBridgeServer.isRunning()) "Online 127.0.0.1:${SnapApiBridgeServer.activePort}" else "Stopped")
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            deviceProfile = UniversalDeviceProfiler.probeDevice(context)
                                            telemetry = SnapApiBridgeServer.readDeviceTelemetry(context)
                                            statusNotice = "Universal HAL & Telemetry refreshed."
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("hal_refresh_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Refresh HAL", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Re-Probe HAL", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val stopped = SessionProcessWatchdog.panicStopAll(context)
                                            statusNotice = "Watchdog Panic Stop complete ($stopped active processes reaped, stale locks cleaned)."
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("watchdog_panic_stop_btn"),
                                    border = BorderStroke(1.dp, Color(0xFFEF4444))
                                ) {
                                    Text("Panic Stop All", color = Color(0xFFFCA5A5))
                                }
                            }
                        }
                    }

                    item {
                        val topo = deviceProfile?.cpuTopology ?: UniversalDeviceProfiler.probeCpuTopology()
                        val tuning = SnapPerfPowerEngine.resolveTuning(activePowerProfile, topo, telemetry.batteryTempC)
                        SharpSectionCard(title = "SnapPerf Power Profiles & Thermal Guard", icon = Icons.Default.Speed, cardBg = cardBg, border = border, accent = secondary) {
                            Text(tuning.notificationSummary, color = Color(0xFFE2E8F0), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            Spacer(Modifier.height(8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SnapPerfPowerEngine.PowerProfile.entries.forEach { prof ->
                                    val selected = prof == activePowerProfile
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            onSelectPowerProfile(prof)
                                            statusNotice = "Power Profile switched to ${prof.label}"
                                        },
                                        label = { Text("${prof.label} (${prof.targetFpsCap}Hz)") },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("perf_profile_${prof.id}"),
                                        border = BorderStroke(1.dp, if (selected) secondary else border)
                                    )
                                }
                            }
                        }
                    }

                    item {
                        deviceProfile?.oemGuide?.let { guide ->
                            SharpSectionCard(title = "OEM Phantom Process Killer Guide (${guide.manufacturer})", icon = Icons.Default.Security, cardBg = cardBg, border = border, accent = accent) {
                                Text(guide.title, fontWeight = FontWeight.SemiBold, color = Color(0xFFF1F5F9), fontSize = 13.sp)
                                Spacer(Modifier.height(4.dp))
                                guide.steps.forEachIndexed { idx, step ->
                                    Text("${idx + 1}. $step", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(guide.adbCommandHint, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = Color(0xFF94A3B8))
                            }
                        }
                    }
                }

                SnapOsHubSection.SNAPSHELL -> {
                    item {
                        SnapShellTerminalPanel(
                            activeThemeId = activeThemeId,
                            deviceProfile = deviceProfile,
                            installedDistros = installedLinux,
                            onStatusMessage = { statusNotice = it }
                        )
                    }
                }

                SnapOsHubSection.SNAPLINUX -> {
                    if (desktopSession.phase == SnapLinuxDesktopSessionManager.DesktopPhase.RUNNING && !desktopSession.isViewerOpen) {
                        item {
                            Surface(
                                color = secondary.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, secondary),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Live Desktop Active: ${desktopSession.activeDistroName}",
                                        fontWeight = FontWeight.Bold,
                                        color = secondary,
                                        fontSize = 13.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Button(
                                        onClick = { SnapLinuxDesktopSessionManager.openViewer() },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("resume_live_desktop_btn"),
                                        colors = ButtonDefaults.buttonColors(containerColor = secondary, contentColor = Color(0xFF0B0F14))
                                    ) {
                                        Text("Resume Desktop", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "Multi-Container SnapLinux Manager & XoDos Importer", icon = Icons.Default.Computer, cardBg = cardBg, border = border, accent = accent) {
                            Text(
                                text = "Create unlimited independent ARM64 Linux containers (Debian 13, Ubuntu, Alpine, Arch, Fedora, Kali, or local .tar.xz/.tar.gz). Every container stores its own rootfs & persistent config.json.",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )
                            Spacer(Modifier.height(10.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !isProvisioning,
                                    onClick = {
                                        val nextId = SnapLinuxContainerEngine.generateUniqueContainerId(context.filesDir, "debian_desktop", "debian_13")
                                        newContainerDraftConfig = SnapLinuxContainerConfigStore.createSmartDefaults(
                                            containerId = nextId,
                                            name = "Debian 13 Desktop",
                                            distroId = "debian_13",
                                            deviceProfile = deviceProfile
                                        ).copy(themeId = activeThemeId)
                                        showNewContainerSheet = true
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("new_linux_container_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "New Linux Container", modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("+ New Linux Container", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                                Button(
                                    enabled = !isProvisioning,
                                    onClick = {
                                        pendingLocalArchiveConfig = null
                                        localRootfsPicker.launch(arrayOf("*/*"))
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("import_local_rootfs_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = secondary, contentColor = Color(0xFF0B0F14))
                                ) {
                                    Icon(Icons.Default.FileOpen, contentDescription = "Import Local Rootfs", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Import .tar.xz / .tar.gz", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    enabled = !isProvisioning,
                                    onClick = {
                                        localProotPicker.launch(arrayOf("*/*"))
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("import_local_proot_btn"),
                                    border = BorderStroke(1.dp, secondary.copy(alpha = 0.65f))
                                ) {
                                    Icon(Icons.Default.FileOpen, contentDescription = "Import Local PRoot Binary", modifier = Modifier.size(16.dp), tint = secondary)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Import Local PRoot", color = secondary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                            if (localRootfsArchives.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Text("Detected in Downloads/SnapVM_Rootfs/:", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                Spacer(Modifier.height(4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    localRootfsArchives.forEach { cand ->
                                        OutlinedButton(
                                            enabled = !isProvisioning,
                                            onClick = {
                                                scope.launch {
                                                    isProvisioning = true
                                                    provisionLogs.clear()
                                                    val res = SnapLinuxContainerEngine.importLocalRootfsFile(
                                                        context = context,
                                                        archiveFile = cand.file,
                                                        desktopProfile = selectedDesktopProfile,
                                                        themeId = activeThemeId
                                                    ) { step ->
                                                        provisionProgress = step.progressFraction
                                                        provisionLogs.add("[${step.stepIndex}/${step.totalSteps}] ${step.stepTitle}: ${step.logLine}")
                                                    }
                                                    isProvisioning = false
                                                    val (refreshedLinux, refreshedStorage) = withContext(Dispatchers.IO) {
                                                        SnapLinuxContainerEngine.listInstalledDistros(context.filesDir) to
                                                            SnapStorageManager.auditAppStorage(context)
                                                    }
                                                    installedLinux = refreshedLinux
                                                    storageSummary = refreshedStorage
                                                    statusNotice = res.fold(
                                                        onSuccess = { "Imported ${cand.file.name} (${formatStorageSize(it.diskBytes)})" },
                                                        onFailure = { "Import failed: ${it.message}" }
                                                    )
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("${cand.file.name} (${formatStorageSize(cand.sizeBytes)})", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                            if (isProvisioning || provisionLogs.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(progress = { provisionProgress }, modifier = Modifier.fillMaxWidth(), color = secondary)
                                Spacer(Modifier.height(6.dp))
                                Surface(color = Color(0xFF06090D), shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, border), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        provisionLogs.takeLast(12).forEach { log ->
                                            Text(log, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFF94A3B8))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Orphaned Container Cleanup Banner (interrupted installs missing rootfs/etc)
                    if (orphanContainers.isNotEmpty()) {
                        item(key = "orphan_containers_banner") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFFF59E0B).copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.65f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Warning,
                                        contentDescription = "Orphaned Containers",
                                        tint = Color(0xFFFBBF24),
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${orphanContainers.size} Orphaned Container Folder(s) Found",
                                            color = Color(0xFFFDE68A),
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        )
                                        Text(
                                            text = orphanContainers.joinToString(", ") { it.dirName },
                                            color = Color(0xFFFECACA),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    OutlinedButton(
                                        enabled = !isProvisioning,
                                        onClick = {
                                            scope.launch {
                                                val removed = withContext(Dispatchers.IO) {
                                                    SnapLinuxHardeningAndProvisionEngine.purgeOrphanContainers(context.filesDir)
                                                }
                                                val (refreshedOrphans, refreshedStorage) = withContext(Dispatchers.IO) {
                                                    SnapLinuxHardeningAndProvisionEngine.listOrphanContainers(context.filesDir) to
                                                        SnapStorageManager.auditAppStorage(context)
                                                }
                                                orphanContainers = refreshedOrphans
                                                storageSummary = refreshedStorage
                                                snapshotRefreshTick++
                                                statusNotice = "Cleaned up $removed orphaned container folder(s)."
                                            }
                                        },
                                        border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.7f)),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("purge_orphan_containers_banner_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteSweep,
                                            contentDescription = "Purge Orphans",
                                            tint = Color(0xFFF87171),
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text("Clean Up", color = Color(0xFFFCA5A5), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    // Saved Linux Containers (with Health Badges, Deploy Desktop, Configure, Repair, Clean Snapshot/Restore, Save Template, Clone, Steam 64-bit, Delete)
                    if (installedLinux.isEmpty()) {
                        item {
                            com.ruralerides.snapvm.ui.components.GuidedQuickStartCard(
                                engine = com.ruralerides.snapvm.engine.SnapUxModeAndAutoDefaultsEngine.WorkspaceEngine.LINUX,
                                onQuickStartClick = { autoProfile ->
                                    val chosenDistro = SnapLinuxContainerEngine.DISTRO_CATALOG.firstOrNull {
                                        it.id.contains(autoProfile.recommendedLinuxDistroId, ignoreCase = true) && it.rootfsUrlArm64.isNotBlank()
                                    } ?: SnapLinuxContainerEngine.DISTRO_CATALOG.first { it.rootfsUrlArm64.isNotBlank() }
                                    val nextId = SnapLinuxContainerEngine.generateUniqueContainerId(context.filesDir, chosenDistro.displayName, chosenDistro.id)
                                    newContainerDraftConfig = SnapLinuxContainerConfigStore.createSmartDefaults(
                                        containerId = nextId,
                                        name = chosenDistro.displayName,
                                        distroId = chosenDistro.id,
                                        deviceProfile = deviceProfile
                                    ).copy(desktopProfileId = selectedDesktopProfile.id, themeId = activeThemeId)
                                    showNewContainerSheet = true
                                }
                            )
                        }
                    }
                    if (installedLinux.isNotEmpty()) {
                        items(installedLinux, key = { "saved_${it.containerId}_${it.rootDir.absolutePath}" }) { inst ->
                            val cfg = inst.config
                            val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
                            val health = containerHealthMap[inst.containerId]
                            val hasCleanSnap = inst.containerId in cleanSnapshotIds
                            SharpSectionCard(
                                title = "${inst.displayTitle} (${inst.distro.pkgManager.binary}) • ${formatStorageSize(inst.diskBytes)}",
                                icon = Icons.Default.Dns,
                                cardBg = cardBg,
                                border = border,
                                accent = secondary,
                                logoKind = SnapEcosystemLogoKind.forDistroId(inst.distro.id)
                            ) {
                                // Live Container Health Badges
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    health?.badges.orEmpty().forEach { badge ->
                                        val badgeColor = when {
                                            badge.contains("Ready", true) || badge.contains("Warm", true) -> Color(0xFF22C55E)
                                            badge.contains("Repair", true) || badge.contains("Safe", true) -> Color(0xFFF59E0B)
                                            badge.contains("Setup", true) -> Color(0xFF38BDF8)
                                            badge.contains("Template", true) -> Color(0xFFA855F7)
                                            else -> accent
                                        }
                                        Surface(
                                            color = badgeColor.copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.65f))
                                        ) {
                                            Text(
                                                text = badge,
                                                color = badgeColor,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "${inst.distro.displayName} • ${cfg.desktopProfile.label} • ${cfg.resolutionLabel} @ ${cfg.dpi} DPI • ${cfg.desktopLayout.label}",
                                    color = Color(0xFFE2E8F0),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "GPU: ${health?.activeGpuLabel ?: cfg.gpuBackend.label} • Scale: ${cfg.scalingMode.label} • ${"%,d".format(java.util.Locale.US, inst.fileCount)} files" +
                                        if (cfg.autoFullscreenLandscape) " • Pure Fullscreen" else "",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp
                                )
                                Spacer(Modifier.height(8.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            if (cfg.biometricLockEnabled) {
                                                val act = context as? FragmentActivity
                                                val bm = BiometricManager.from(context)
                                                val canAuth = bm.canAuthenticate(
                                                    BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                                                ) == BiometricManager.BIOMETRIC_SUCCESS
                                                if (act != null && canAuth) {
                                                    val prompt = BiometricPrompt(
                                                        act,
                                                        ContextCompat.getMainExecutor(context),
                                                        object : BiometricPrompt.AuthenticationCallback() {
                                                            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                                                                SnapLinuxDesktopSessionManager.deployDesktop(context = context, distro = inst)
                                                            }
                                                            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                                                                statusNotice = "Unlock cancelled: $errString"
                                                            }
                                                        }
                                                    )
                                                    val info = BiometricPrompt.PromptInfo.Builder()
                                                        .setTitle("Unlock ${inst.displayTitle}")
                                                        .setSubtitle("Biometric lock enabled for this container")
                                                        .setAllowedAuthenticators(
                                                            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                                                        )
                                                        .build()
                                                    prompt.authenticate(info)
                                                } else {
                                                    statusNotice = "Biometric/screen lock unavailable on this device — opening unlocked."
                                                    SnapLinuxDesktopSessionManager.deployDesktop(context = context, distro = inst)
                                                }
                                            } else {
                                                SnapLinuxDesktopSessionManager.deployDesktop(
                                                    context = context,
                                                    distro = inst
                                                )
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("deploy_desktop_${inst.containerId}"),
                                        colors = ButtonDefaults.buttonColors(containerColor = secondary, contentColor = Color(0xFF0B0F14))
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "Deploy Desktop", modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Deploy Desktop", fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = { editingContainerInstance = inst },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("configure_linux_container_${inst.containerId}"),
                                        border = BorderStroke(1.dp, accent)
                                    ) {
                                        Icon(Icons.Default.Settings, contentDescription = "Configure Container", tint = accent, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Configure", color = accent, fontWeight = FontWeight.Bold)
                                    }
                                    SnapAdvancedLogsBadgeButton(
                                        scope = SnapLinuxContainerLogStore.TargetScope.LINUX,
                                        ownerId = inst.containerId,
                                        onClick = { logsTargetInstance = inst }
                                    )
                                    OutlinedButton(
                                        onClick = { toolsTargetInstance = inst },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("tools_linux_container_${inst.containerId}"),
                                        border = BorderStroke(1.dp, secondary.copy(alpha = 0.75f))
                                    ) {
                                        Icon(Icons.Default.Build, contentDescription = "Container Tools", tint = secondary, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Tools", color = secondary, fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                SnapShellEngine.SessionManager.openOrFocusDistroTab(context, inst)
                                                selectedSection = SnapOsHubSection.SNAPSHELL
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("open_shell_${inst.containerId}")
                                    ) {
                                        Icon(Icons.Default.Terminal, contentDescription = "Open Shell", modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Shell")
                                    }
                                    OutlinedButton(
                                        enabled = !isProvisioning,
                                        onClick = {
                                            scope.launch {
                                                isProvisioning = true
                                                provisionLogs.clear()
                                                provisionLogs.add("[Clone] Cloning '${inst.displayTitle}'...")
                                                val cloned = SnapLinuxContainerEngine.cloneContainer(
                                                    filesDir = context.filesDir,
                                                    source = inst,
                                                    newName = "${inst.displayTitle} Copy",
                                                    isAdrenoGpu = isAdreno
                                                )
                                                isProvisioning = false
                                                val (refreshedLinux, refreshedStorage) = withContext(Dispatchers.IO) {
                                                    SnapLinuxContainerEngine.listInstalledDistros(context.filesDir) to
                                                        SnapStorageManager.auditAppStorage(context)
                                                }
                                                installedLinux = refreshedLinux
                                                storageSummary = refreshedStorage
                                                statusNotice = cloned.fold(
                                                    onSuccess = { "Cloned '${inst.displayTitle}' -> '${it.displayTitle}'" },
                                                    onFailure = { "Clone failed: ${it.message}" }
                                                )
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("clone_linux_container_${inst.containerId}")
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "Clone Container", modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Clone")
                                    }
                                    OutlinedButton(
                                        enabled = !isProvisioning,
                                        onClick = {
                                            val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
                                            scope.launch {
                                                val compat = withContext(Dispatchers.IO) {
                                                    SnapLinuxSteamAndGamingEngine.checkDistroSteamCompatibility(inst.rootDir, inst.distro.pkgManager)
                                                }
                                                if (!compat.supportedNatively) {
                                                    statusNotice = "Steam 64-bit (${compat.libcKind}): ${compat.reason}"
                                                    val nextId = withContext(Dispatchers.IO) {
                                                        SnapLinuxContainerEngine.generateUniqueContainerId(context.filesDir, "debian_steam", "debian_13")
                                                    }
                                                    newContainerDraftConfig = SnapLinuxContainerConfigStore.createSmartDefaults(
                                                        containerId = nextId,
                                                        name = "Debian 13 Gaming (Steam)",
                                                        distroId = "debian_13",
                                                        deviceProfile = deviceProfile
                                                    ).copy(prewireSteamBox64 = true, enableMangoHud = true, themeId = activeThemeId)
                                                    showNewContainerSheet = true
                                                } else {
                                                    isProvisioning = true
                                                    provisionLogs.clear()
                                                    provisionProgress = 0.2f
                                                    val steamRes = SnapLinuxSteamAndGamingEngine.provisionSteamInContainer(
                                                        context = context,
                                                        container = inst,
                                                        isAdrenoGpu = isAdreno
                                                    ) { line -> provisionLogs.add(line) }
                                                    provisionProgress = 1.0f
                                                    isProvisioning = false
                                                    statusNotice = steamRes.fold(
                                                        onSuccess = { res ->
                                                            if (res.exitCode == 0) {
                                                                "64-bit Steam + Box64 provisioned in '${inst.displayTitle}'! Launch via snap-steam."
                                                            } else {
                                                                "Steam setup exited with code ${res.exitCode} — check logs."
                                                            }
                                                        },
                                                        onFailure = { err ->
                                                            "Steam setup failed: ${err.message}"
                                                        }
                                                    )
                                                }
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("steam_setup_${inst.containerId}")
                                    ) {
                                        Icon(Icons.Default.SportsEsports, contentDescription = "64-Bit Steam Setup", modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Steam 64-bit")
                                    }
                                    OutlinedButton(
                                        enabled = !isProvisioning,
                                        onClick = { healthAuditTargetInstance = inst },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("health_check_${inst.containerId}"),
                                        border = BorderStroke(1.dp, Color(0xFF22C55E).copy(alpha = 0.7f))
                                    ) {
                                        Icon(Icons.Default.HealthAndSafety, contentDescription = "Health Check", tint = Color(0xFF4ADE80), modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Health Check", color = Color(0xFF86EFAC))
                                    }
                                    OutlinedButton(
                                        enabled = !isProvisioning,
                                        onClick = {
                                            scope.launch {
                                                isProvisioning = true
                                                provisionLogs.clear()
                                                provisionProgress = 0.2f
                                                val rep = SnapLinuxHardeningAndProvisionEngine.repairContainer(
                                                    context = context,
                                                    instance = inst,
                                                    isAdrenoGpu = isAdreno
                                                ) { line -> provisionLogs.add(line) }
                                                provisionProgress = 1.0f
                                                isProvisioning = false
                                                snapshotRefreshTick++
                                                installedLinux = SnapLinuxContainerEngine.listInstalledDistros(context.filesDir)
                                                statusNotice = rep.fold(
                                                    onSuccess = { "Repaired '${inst.displayTitle}' (user data preserved) — Ready • Warm Boot!" },
                                                    onFailure = { "Repair warning: ${it.message}" }
                                                )
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("repair_linux_container_${inst.containerId}"),
                                        border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.7f))
                                    ) {
                                        Icon(Icons.Default.Build, contentDescription = "Repair Container", tint = Color(0xFFFBBF24), modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Repair", color = Color(0xFFFDE68A))
                                    }
                                    OutlinedButton(
                                        enabled = !isProvisioning,
                                        onClick = {
                                            scope.launch {
                                                isProvisioning = true
                                                val snap = SnapPrefixStudioEngine.saveContainerCleanSnapshot(inst)
                                                isProvisioning = false
                                                snapshotRefreshTick++
                                                statusNotice = snap.fold(
                                                    onSuccess = { "Clean snapshot saved (${formatStorageSize(it.length())})" },
                                                    onFailure = { "Snapshot failed: ${it.message}" }
                                                )
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("snapshot_distro_${inst.containerId}")
                                    ) {
                                        Text("Save Snapshot")
                                    }
                                    if (hasCleanSnap) {
                                        OutlinedButton(
                                            enabled = !isProvisioning,
                                            onClick = {
                                                scope.launch {
                                                    isProvisioning = true
                                                    val restored = SnapPrefixStudioEngine.restoreContainerCleanSnapshot(inst)
                                                    isProvisioning = false
                                                    snapshotRefreshTick++
                                                    installedLinux = SnapLinuxContainerEngine.listInstalledDistros(context.filesDir)
                                                    statusNotice = restored.fold(
                                                        onSuccess = { "Restored '${inst.displayTitle}' from Clean Snapshot (${it.extractedFiles} files)" },
                                                        onFailure = { "Restore failed: ${it.message}" }
                                                    )
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("restore_snapshot_${inst.containerId}"),
                                            border = BorderStroke(1.dp, secondary)
                                        ) {
                                            Text("Restore Clean", color = secondary)
                                        }
                                    }
                                    OutlinedButton(
                                        enabled = !isProvisioning,
                                        onClick = {
                                            scope.launch {
                                                isProvisioning = true
                                                val tpl = SnapPrefixStudioEngine.saveContainerAsMasterTemplate(
                                                    filesDir = context.filesDir,
                                                    instance = inst,
                                                    templateName = "${inst.displayTitle} Master"
                                                )
                                                isProvisioning = false
                                                masterTemplates = SnapPrefixStudioEngine.listMasterTemplates(context.filesDir)
                                                installedLinux = SnapLinuxContainerEngine.listInstalledDistros(context.filesDir)
                                                snapshotRefreshTick++
                                                statusNotice = tpl.fold(
                                                    onSuccess = { "Saved reusable Master Template '${it.name}' (${formatStorageSize(it.sizeBytes)})" },
                                                    onFailure = { "Template save failed: ${it.message}" }
                                                )
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("save_template_${inst.containerId}")
                                    ) {
                                        Text("Save Template")
                                    }
                                    OutlinedButton(
                                        enabled = !isProvisioning,
                                        onClick = {
                                            scope.launch {
                                                val (refreshedLinux, refreshedStorage) = withContext(Dispatchers.IO) {
                                                    SnapLinuxContainerEngine.deleteContainer(context.filesDir, inst)
                                                    SnapLinuxContainerEngine.listInstalledDistros(context.filesDir) to
                                                        SnapStorageManager.auditAppStorage(context)
                                                }
                                                installedLinux = refreshedLinux
                                                storageSummary = refreshedStorage
                                                statusNotice = "Deleted container '${inst.displayTitle}'"
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("delete_linux_container_${inst.containerId}"),
                                        border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.65f))
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete Container", tint = Color(0xFFFCA5A5), modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }

                    // Saved Reusable Master Templates (Zero-Download Instant Container Spawner)
                    if (masterTemplates.isNotEmpty()) {
                        item {
                            SharpSectionCard(
                                title = "Saved Reusable Master Templates (${masterTemplates.size})",
                                icon = Icons.Default.AutoAwesome,
                                cardBg = cardBg,
                                border = border,
                                accent = Color(0xFFA855F7)
                            ) {
                                masterTemplates.forEach { tpl ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                            Text(tpl.name, fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC), fontSize = 12.sp)
                                            Text("${tpl.sourceDistroId} • ${formatStorageSize(tpl.sizeBytes)}", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Button(
                                                enabled = !isProvisioning,
                                                onClick = {
                                                    val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
                                                    scope.launch {
                                                        isProvisioning = true
                                                        val spawned = SnapPrefixStudioEngine.createContainerFromMasterTemplate(
                                                            filesDir = context.filesDir,
                                                            template = tpl,
                                                            newContainerName = "${tpl.name} Copy",
                                                            isAdrenoGpu = isAdreno
                                                        )
                                                        isProvisioning = false
                                                        installedLinux = withContext(Dispatchers.IO) {
                                                            SnapLinuxContainerEngine.listInstalledDistros(context.filesDir)
                                                        }
                                                        statusNotice = spawned.fold(
                                                            onSuccess = { "Spawned '${it.displayTitle}' from Master Template!" },
                                                            onFailure = { "Spawn failed: ${it.message}" }
                                                        )
                                                    }
                                                },
                                                modifier = Modifier.heightIn(min = 48.dp).testTag("spawn_template_${tpl.id}"),
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFA855F7), contentColor = Color.White),
                                                contentPadding = PaddingValues(horizontal = 10.dp)
                                            ) {
                                                Text("Spawn", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        masterTemplates = withContext(Dispatchers.IO) {
                                                            SnapPrefixStudioEngine.deleteMasterTemplate(tpl)
                                                            SnapPrefixStudioEngine.listMasterTemplates(context.filesDir)
                                                        }
                                                        statusNotice = "Deleted template '${tpl.name}'"
                                                    }
                                                },
                                                modifier = Modifier.heightIn(min = 48.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp)
                                            ) {
                                                Icon(Icons.Default.Delete, contentDescription = "Delete Template", tint = Color(0xFFFCA5A5), modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = border)
                                }
                            }
                        }
                    }

                    // Distro Catalog (Create Configured Container or Instant Quick-Provision using Rootfs Cache)
                    items(SnapLinuxContainerEngine.DISTRO_CATALOG.filter { it.rootfsUrlArm64.isNotBlank() }, key = { "catalog_${it.id}" }) { distro ->
                        val isCachedTar = distro.id in cachedRootfsIds
                        val cacheBadge = if (isCachedTar) " • Cached Locally (Instant)" else " • ~${distro.approxSizeMb} MB"
                        SharpSectionCard(
                            title = "${distro.displayName} (${distro.pkgManager.binary})$cacheBadge",
                            icon = Icons.Default.CloudDownload,
                            cardBg = cardBg,
                            border = border,
                            accent = accent,
                            logoKind = SnapEcosystemLogoKind.forDistroId(distro.id)
                        ) {
                            Text(distro.description, color = Color(0xFFCBD5E1), fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !isProvisioning,
                                    onClick = {
                                        val nextId = SnapLinuxContainerEngine.generateUniqueContainerId(context.filesDir, distro.displayName, distro.id)
                                        newContainerDraftConfig = SnapLinuxContainerConfigStore.createSmartDefaults(
                                            containerId = nextId,
                                            name = distro.displayName,
                                            distroId = distro.id,
                                            deviceProfile = deviceProfile
                                        ).copy(desktopProfileId = selectedDesktopProfile.id, themeId = activeThemeId)
                                        showNewContainerSheet = true
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("configure_new_distro_${distro.id}"),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                ) {
                                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Configure & Create", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    enabled = !isProvisioning,
                                    onClick = {
                                        val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
                                        val nextId = SnapLinuxContainerEngine.generateUniqueContainerId(context.filesDir, distro.displayName, distro.id)
                                        val smartCfg = SnapLinuxContainerConfigStore.createSmartDefaults(
                                            containerId = nextId,
                                            name = distro.displayName,
                                            distroId = distro.id,
                                            deviceProfile = deviceProfile
                                        ).copy(desktopProfileId = selectedDesktopProfile.id, themeId = activeThemeId)
                                        scope.launch {
                                            isProvisioning = true
                                            provisionLogs.clear()
                                            val result = SnapLinuxContainerEngine.provisionMultiContainer(
                                                context = context,
                                                config = smartCfg,
                                                distro = distro,
                                                isAdrenoGpu = isAdreno
                                            ) { step ->
                                                provisionProgress = step.progressFraction
                                                provisionLogs.add("[${step.stepIndex}/${step.totalSteps}] ${step.stepTitle}: ${step.logLine}")
                                            }
                                            isProvisioning = false
                                            val (refreshedLinux, refreshedStorage, refreshedApps) = withContext(Dispatchers.IO) {
                                                Triple(
                                                    SnapLinuxContainerEngine.listInstalledDistros(context.filesDir),
                                                    SnapStorageManager.auditAppStorage(context),
                                                    SnapStoreAndAppHubEngine.scanUnifiedAppDrawer(context.filesDir)
                                                )
                                            }
                                            installedLinux = refreshedLinux
                                            storageSummary = refreshedStorage
                                            if (storeTargetDistroId == null) {
                                                storeTargetDistroId = installedLinux.firstOrNull()?.containerId
                                            }
                                            unifiedApps = refreshedApps
                                            statusNotice = result.fold(
                                                onSuccess = { "Created '${it.displayTitle}' (${formatStorageSize(it.diskBytes)}, ${it.fileCount} files)" },
                                                onFailure = { "Provisioning failed: ${it.message}" }
                                            )
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("provision_distro_${distro.id}")
                                ) {
                                    Text(if (isCachedTar) "Quick Create (Cached)" else "Quick Download (${distro.approxSizeMb} MB)")
                                }
                            }
                        }
                    }
                }

                SnapOsHubSection.SNAPSTORE -> {
                    val activeStoreDistro = installedLinux.firstOrNull { it.containerId == storeTargetDistroId || it.distro.id == storeTargetDistroId }
                        ?: installedLinux.firstOrNull()
                    val activePm = activeStoreDistro?.distro?.pkgManager ?: SnapLinuxContainerEngine.PackageManagerKind.APK

                    item {
                        SharpSectionCard(title = "SnapStore Target Container & Package Maintenance", icon = Icons.Default.Terminal, cardBg = cardBg, border = border, accent = accent) {
                            if (installedLinux.isEmpty()) {
                                Text(
                                    text = "Create a SnapLinux container in the SnapLinux tab first to enable one-tap installs, updates, and repairs.",
                                    color = Color(0xFFFCA5A5),
                                    fontSize = 12.sp
                                )
                            } else {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    installedLinux.forEach { inst ->
                                        val selected = inst.containerId == activeStoreDistro?.containerId
                                        FilterChip(
                                            selected = selected,
                                            onClick = { storeTargetDistroId = inst.containerId },
                                            label = { Text("${inst.displayTitle} (${inst.distro.pkgManager.binary})") },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = activeStoreDistro != null && !isInstallingPackage,
                                        onClick = {
                                            val target = activeStoreDistro ?: return@Button
                                            scope.launch {
                                                isInstallingPackage = true
                                                showStoreLogDrawer = true
                                                storeInstallLogs.clear()
                                                val res = SnapStoreAndAppHubEngine.updateAllPackagesInDistro(context, target) { storeInstallLogs.add(it) }
                                                isInstallingPackage = false
                                                statusNotice = if (res.exitCode == 0) "Updated all packages in ${target.displayTitle}" else "Update exited (${res.exitCode})"
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("store_update_all_btn"),
                                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Update All", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        enabled = activeStoreDistro != null && !isInstallingPackage,
                                        onClick = {
                                            val target = activeStoreDistro ?: return@OutlinedButton
                                            scope.launch {
                                                isInstallingPackage = true
                                                showStoreLogDrawer = true
                                                storeInstallLogs.clear()
                                                val res = SnapStoreAndAppHubEngine.repairPackagesInDistro(context, target) { storeInstallLogs.add(it) }
                                                isInstallingPackage = false
                                                statusNotice = if (res.exitCode == 0) "Package repair completed in ${target.displayTitle}" else "Repair exited (${res.exitCode})"
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("store_repair_btn")
                                    ) {
                                        Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Repair Packages", fontSize = 12.sp)
                                    }
                                }
                            }
                            if (isInstallingPackage || storeInstallLogs.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (isInstallingPackage) "Running ${activePm.binary}..." else "Store Log (${storeInstallLogs.size} lines)",
                                        color = secondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    OutlinedButton(
                                        onClick = { showStoreLogDrawer = !showStoreLogDrawer },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("store_log_drawer_toggle")
                                    ) {
                                        Text(if (showStoreLogDrawer) "Hide Logs" else "Show Logs", fontSize = 11.sp)
                                    }
                                }
                                if (isInstallingPackage) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = secondary)
                                }
                                if (showStoreLogDrawer) {
                                    Spacer(Modifier.height(6.dp))
                                    Surface(color = Color(0xFF06090D), shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, border), modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(8.dp)) {
                                            storeInstallLogs.takeLast(18).forEach { line ->
                                                Text(line, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = Color(0xFFCBD5E1))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        val parsedCustomPkgs = remember(storeCustomPkgInput) {
                            SnapStoreAndAppHubEngine.parseCustomPackageNames(storeCustomPkgInput)
                        }
                        SharpSectionCard(
                            title = "Search Store & Install Any Package (${activePm.binary})",
                            icon = Icons.Default.Search,
                            cardBg = cardBg,
                            border = border,
                            accent = accent
                        ) {
                            OutlinedTextField(
                                value = storeSearchQuery,
                                onValueChange = { storeSearchQuery = it },
                                label = { Text("Search ${SnapStoreAndAppHubEngine.CURATED_LINUX_APPS.size} apps & ${SnapStoreAndAppHubEngine.SNAPDEV_STACKS.size} stacks") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = accent) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("store_search_input")
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = storeCustomPkgInput,
                                    onValueChange = { storeCustomPkgInput = it },
                                    label = { Text("Custom repo packages (e.g. curl git vim)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("store_custom_pkg_input")
                                )
                                Button(
                                    enabled = activeStoreDistro != null && !isInstallingPackage && parsedCustomPkgs.isNotEmpty(),
                                    onClick = {
                                        val target = activeStoreDistro ?: return@Button
                                        val toInstall = parsedCustomPkgs
                                        scope.launch {
                                            isInstallingPackage = true
                                            showStoreLogDrawer = true
                                            storeInstallLogs.clear()
                                            val res = SnapStoreAndAppHubEngine.installPackagesInDistro(
                                                context = context,
                                                distro = target,
                                                packages = toInstall,
                                                itemTitle = toInstall.joinToString(" ")
                                            ) { line -> storeInstallLogs.add(line) }
                                            isInstallingPackage = false
                                            val (refreshedApps, refreshedStorage) = withContext(Dispatchers.IO) {
                                                SnapStoreAndAppHubEngine.scanUnifiedAppDrawer(context.filesDir) to
                                                    SnapStorageManager.auditAppStorage(context)
                                            }
                                            unifiedApps = refreshedApps
                                            storageSummary = refreshedStorage
                                            if (res.exitCode == 0) {
                                                storeCustomPkgInput = ""
                                                statusNotice = "Installed ${toInstall.size} custom package(s) in ${target.displayTitle}"
                                            } else {
                                                statusNotice = "Custom install failed (code ${res.exitCode})"
                                            }
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("store_custom_install_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = "Install custom packages", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Install", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (storeCustomPkgInput.isNotBlank() && parsedCustomPkgs.isEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Enter valid package names separated by spaces (letters, digits, ., +, -, _).",
                                    color = Color(0xFFFCA5A5),
                                    fontSize = 11.sp
                                )
                            } else if (parsedCustomPkgs.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Ready: ${SnapStoreAndAppHubEngine.buildInstallCommand(activePm, parsedCustomPkgs)}",
                                    fontFamily = FontFamily.Monospace,
                                    color = secondary,
                                    fontSize = 10.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Tier 3 Post-Boot Feature Packs (Non-Blocking Background Queue with snap-notify)
                    item {
                        val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
                        SharpSectionCard(
                            title = "Tier 3 Post-Boot Feature Packs (Background Queue)",
                            icon = Icons.Default.AutoAwesome,
                            cardBg = cardBg,
                            border = border,
                            accent = secondary
                        ) {
                            Text(
                                text = "Install complete productivity, creative, developer, gaming, retro, or server suites asynchronously without blocking your live desktop.",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )
                            if (packQueue.activePackId != null || packQueue.statusMessage.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = packQueue.statusMessage.ifBlank { "Installing ${packQueue.activePackTitle}..." },
                                    color = secondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (packQueue.activePackId != null) {
                                    LinearProgressIndicator(
                                        progress = { packQueue.progressFraction.coerceIn(0.05f, 1f) },
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                        color = secondary
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            SnapLinuxHardeningAndProvisionEngine.FEATURE_PACKS.forEach { pack ->
                                val isActive = packQueue.activePackId == pack.id
                                val isQueued = pack.id in packQueue.queuedPackIds
                                val isDone = pack.id in packQueue.completedPackIds
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text("${pack.title} • ${pack.approxSizeLabel}", fontWeight = FontWeight.Bold, color = Color(0xFFF1F5F9), fontSize = 13.sp)
                                        Text(pack.description, color = Color(0xFF94A3B8), fontSize = 11.sp)
                                    }
                                    Button(
                                        enabled = activeStoreDistro != null && !isActive && !isQueued,
                                        onClick = {
                                            val target = activeStoreDistro ?: return@Button
                                            SnapLinuxHardeningAndProvisionEngine.enqueueFeaturePack(
                                                context = context,
                                                container = target,
                                                pack = pack,
                                                isAdrenoGpu = isAdreno
                                            )
                                            statusNotice = "Queued ${pack.title} in background for ${target.displayTitle}"
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("feature_pack_${pack.id}"),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (isDone) Color(0xFF16A34A) else secondary,
                                            contentColor = Color(0xFF0B0F14)
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp)
                                    ) {
                                        Text(
                                            text = when {
                                                isActive -> "Installing..."
                                                isQueued -> "Queued"
                                                isDone -> "Installed"
                                                else -> "Install Pack"
                                            },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                HorizontalDivider(color = border)
                            }
                        }
                    }

                    item {
                        val filteredStacks = remember(storeSearchQuery) {
                            SnapStoreAndAppHubEngine.filterDevStacks(storeSearchQuery)
                        }
                        SharpSectionCard(title = "SnapStore — One-Tap SnapDev Stacks (${filteredStacks.size}/${SnapStoreAndAppHubEngine.SNAPDEV_STACKS.size} • ${activePm.binary})", icon = Icons.Default.Build, cardBg = cardBg, border = border, accent = accent) {
                            if (filteredStacks.isEmpty()) {
                                Text("No stacks match \"$storeSearchQuery\".", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            }
                            filteredStacks.forEach { stack ->
                                val pkgs = stack.packagesFor(activePm)
                                val cmd = SnapStoreAndAppHubEngine.buildInstallCommand(activePm, pkgs)
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text("${stack.title} [${stack.category}]", fontWeight = FontWeight.Bold, color = Color(0xFFF1F5F9), fontSize = 13.sp)
                                        Text(stack.summary, color = Color(0xFF94A3B8), fontSize = 11.sp)
                                        Text(cmd, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                    Button(
                                        enabled = activeStoreDistro != null && !isInstallingPackage,
                                        onClick = {
                                            val target = activeStoreDistro ?: return@Button
                                            scope.launch {
                                                isInstallingPackage = true
                                                showStoreLogDrawer = true
                                                storeInstallLogs.clear()
                                                val res = SnapStoreAndAppHubEngine.installPackagesInDistro(
                                                    context = context,
                                                    distro = target,
                                                    packages = pkgs,
                                                    itemTitle = stack.title
                                                ) { line -> storeInstallLogs.add(line) }
                                                isInstallingPackage = false
                                                storageSummary = withContext(Dispatchers.IO) {
                                                    SnapStorageManager.auditAppStorage(context)
                                                }
                                                statusNotice = if (res.exitCode == 0) "Installed ${stack.title} in ${target.displayTitle}" else "Install ${stack.title} failed (code ${res.exitCode})"
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("install_stack_${stack.id}"),
                                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = "Install ${stack.title}", modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Install", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                HorizontalDivider(color = border)
                            }
                        }
                    }

                    item {
                        val categories = remember {
                            listOf("All") + SnapStoreAndAppHubEngine.CURATED_LINUX_APPS.map { it.category }.distinct()
                        }
                        val filteredApps = remember(storeSearchQuery, storeSelectedCategory) {
                            SnapStoreAndAppHubEngine.filterCuratedApps(storeSearchQuery, storeSelectedCategory)
                        }
                        SharpSectionCard(title = "Linux Desktop, Creative & Gaming Store (${filteredApps.size}/${SnapStoreAndAppHubEngine.CURATED_LINUX_APPS.size} Apps)", icon = Icons.Default.Computer, cardBg = cardBg, border = border, accent = secondary) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                categories.forEach { cat ->
                                    FilterChip(
                                        selected = storeSelectedCategory == cat,
                                        onClick = { storeSelectedCategory = cat },
                                        label = { Text(cat, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            if (filteredApps.isEmpty()) {
                                Text("No curated apps match \"$storeSearchQuery\" in $storeSelectedCategory.", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            }
                            filteredApps.forEach { app ->
                                val pkgName = app.packageNameFor(activePm)
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text("${app.name} [${app.category}]", fontWeight = FontWeight.Bold, color = Color(0xFFF1F5F9), fontSize = 13.sp)
                                        Text("${app.description} (${activePm.binary}: $pkgName)", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Button(
                                            enabled = activeStoreDistro != null && !isInstallingPackage,
                                            onClick = {
                                                val target = activeStoreDistro ?: return@Button
                                                scope.launch {
                                                    isInstallingPackage = true
                                                    showStoreLogDrawer = true
                                                    storeInstallLogs.clear()
                                                    val res = if (app.id == "steam_box64") {
                                                        val isAdreno = deviceProfile?.gpuVendorFamily?.supportsTurnip == true
                                                        SnapLinuxSteamAndGamingEngine.provisionSteamInContainer(
                                                            context = context,
                                                            container = target,
                                                            isAdrenoGpu = isAdreno
                                                        ) { line -> storeInstallLogs.add(line) }.getOrElse { err ->
                                                            SnapLinuxContainerEngine.ProotCommandResult(
                                                                exitCode = 1,
                                                                stdout = "",
                                                                stderr = err.message ?: "Steam provisioning failed",
                                                                durationMs = 0L
                                                            )
                                                        }
                                                    } else {
                                                        SnapStoreAndAppHubEngine.installPackagesInDistro(
                                                            context = context,
                                                            distro = target,
                                                            packages = listOf(pkgName),
                                                            itemTitle = app.name
                                                        ) { line -> storeInstallLogs.add(line) }
                                                    }
                                                    isInstallingPackage = false
                                                    val (refreshedApps, refreshedStorage) = withContext(Dispatchers.IO) {
                                                        SnapStoreAndAppHubEngine.scanUnifiedAppDrawer(context.filesDir) to
                                                            SnapStorageManager.auditAppStorage(context)
                                                    }
                                                    unifiedApps = refreshedApps
                                                    storageSummary = refreshedStorage
                                                    statusNotice = if (res.exitCode == 0) "Installed ${app.name} in ${target.displayTitle}" else "Install ${app.name} failed (code ${res.exitCode})"
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("install_app_${app.id}"),
                                            colors = ButtonDefaults.buttonColors(containerColor = secondary, contentColor = Color(0xFF0B0F14)),
                                            contentPadding = PaddingValues(horizontal = 10.dp)
                                        ) {
                                            Text("Install", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            enabled = activeStoreDistro != null && !isInstallingPackage,
                                            onClick = {
                                                val target = activeStoreDistro ?: return@OutlinedButton
                                                scope.launch {
                                                    isInstallingPackage = true
                                                    showStoreLogDrawer = true
                                                    storeInstallLogs.clear()
                                                    val res = SnapStoreAndAppHubEngine.removePackagesInDistro(
                                                        context = context,
                                                        distro = target,
                                                        packages = listOf(pkgName),
                                                        itemTitle = app.name
                                                    ) { line -> storeInstallLogs.add(line) }
                                                    isInstallingPackage = false
                                                    unifiedApps = SnapStoreAndAppHubEngine.scanUnifiedAppDrawer(context.filesDir)
                                                    statusNotice = if (res.exitCode == 0) "Removed ${app.name} from ${target.displayTitle}" else "Remove ${app.name} exited (${res.exitCode})"
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("remove_app_${app.id}"),
                                            contentPadding = PaddingValues(horizontal = 8.dp)
                                        ) {
                                            Text("Remove", fontSize = 11.sp)
                                        }
                                    }
                                }
                                HorizontalDivider(color = border)
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "Unified SnapOS App Drawer (${unifiedApps.size} Entries)", icon = Icons.Default.PlayArrow, cardBg = cardBg, border = border, accent = secondary) {
                            if (unifiedApps.isEmpty()) {
                                Text("No desktop apps discovered yet. Provision a SnapLinux distro or Wine container.", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            } else {
                                unifiedApps.take(20).forEach { app ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${app.name} [${app.world.label}]", fontWeight = FontWeight.SemiBold, color = Color(0xFFF1F5F9), fontSize = 13.sp)
                                            Text(app.subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    val res = SnapShellEngine.executeCommand(context, app.execCommand, deviceProfile)
                                                    statusNotice = res.stdout.ifBlank { "Executed ${app.name}" }.take(140)
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("Run", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SnapOsHubSection.QEMU_ISOS -> {
                    item {
                        val smartAdapter = QemuOsIsoCatalog.selectSmartDisplayAdapter(
                            arch = QemuOsIsoCatalog.GuestArch.AARCH64,
                            guestOsHint = "Linux",
                            deviceProfile = deviceProfile,
                            safeMode = safeModeState.safeModeActive
                        )
                        val edid = QemuOsIsoCatalog.resolveEdidResolutionForViewport(1920, 1080)
                        val sampleFwd = QemuOsIsoCatalog.buildVirtioNetArgs(listOf(QemuOsIsoCatalog.PortForwardRule("tcp", 2222, 22, "SSH")))
                        SharpSectionCard(title = "QEMU Smart Hardware & LAN VNC/SPICE", icon = Icons.Default.Computer, cardBg = cardBg, border = border, accent = accent) {
                            KeyValueRow("Smart Display Adapter", "${smartAdapter.label} (${smartAdapter.qemuDeviceArg})")
                            KeyValueRow("EDID Viewport Match", "${edid.first}x${edid.second}")
                            KeyValueRow("VirtIO-Net HostFwd", sampleFwd.joinToString(" "))
                            KeyValueRow("VirtIO-9p Mount Tag", "snapshared -> ~/SnapShared")
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = {
                                    scope.launch {
                                        val ip = withContext(Dispatchers.IO) { SnapSyncAndSnapboxEngine.resolveDeviceLanIpv4() }
                                        lanVncSession = QemuOsIsoCatalog.createLanVncShareSession(ip, 5900, useSpice = false)
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("qemu_lan_vnc_pin_btn"),
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                            ) {
                                Text("Generate One-Time LAN VNC PIN")
                            }
                            lanVncSession?.let { s ->
                                Spacer(Modifier.height(6.dp))
                                Text("VNC PIN: ${s.oneTimePin} | URI: ${s.qrPayload}", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = secondary)
                            }
                        }
                    }

                    items(QemuOsIsoCatalog.VERIFIED_OPEN_SOURCE_ISOS, key = { it.id }) { iso ->
                        val localSizeBytes = installedIsoSizes[iso.id]
                        SharpSectionCard(title = "${iso.name} ${iso.version} (${iso.arch.label})", icon = Icons.Default.CloudDownload, cardBg = cardBg, border = border, accent = if (localSizeBytes != null) secondary else accent) {
                            Text("${iso.description} • ~${iso.approxSizeMb} MB • ${iso.license}", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                            if (downloadingIsoId == iso.id) {
                                Spacer(Modifier.height(6.dp))
                                LinearProgressIndicator(progress = { isoDownloadProgress }, modifier = Modifier.fillMaxWidth(), color = accent)
                            }
                            Spacer(Modifier.height(6.dp))
                            Button(
                                enabled = downloadingIsoId == null,
                                onClick = {
                                    scope.launch {
                                        downloadingIsoId = iso.id
                                        isoDownloadProgress = 0f
                                        val res = QemuOsIsoCatalog.downloadIso(context, iso) { dl, total ->
                                            isoDownloadProgress = if (total > 0L) (dl.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0.5f
                                        }
                                        downloadingIsoId = null
                                        statusNotice = res.fold(
                                            onSuccess = { "Downloaded & SHA-256 verified: ${it.name}" },
                                            onFailure = { "ISO download error: ${it.message}" }
                                        )
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("download_iso_${iso.id}"),
                                colors = ButtonDefaults.buttonColors(containerColor = if (localSizeBytes != null) secondary else accent, contentColor = Color(0xFF0B0F14))
                            ) {
                                Text(if (localSizeBytes != null) "Verified (${localSizeBytes / (1024 * 1024)} MB) — Re-Download" else "Download ISO (${iso.approxSizeMb} MB)")
                            }
                        }
                    }
                }

                SnapOsHubSection.SNAPAI -> {
                    item {
                        val aiTargetDistro = installedLinux.firstOrNull()
                        SharpSectionCard(title = "SnapAI — Local llama.cpp Server (127.0.0.1:11434) & LAN Offload", icon = Icons.Default.AutoAwesome, cardBg = cardBg, border = border, accent = accent) {
                            OutlinedTextField(
                                value = aiEndpoint,
                                onValueChange = { aiEndpoint = it },
                                label = { Text("Ollama / LM Studio / llama.cpp Endpoint URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("snapai_endpoint_input")
                            )
                            Spacer(Modifier.height(8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = aiTargetDistro != null && !isBootstrappingAi,
                                    onClick = {
                                        val target = aiTargetDistro ?: return@Button
                                        scope.launch {
                                            isBootstrappingAi = true
                                            aiServerLogs.clear()
                                            val res = SnapAiLocalEngine.setupAndStartLocalAiServer(
                                                context = context,
                                                distro = target
                                            ) { line ->
                                                aiServerLogs.add(line)
                                            }
                                            isBootstrappingAi = false
                                            aiStatus = SnapAiLocalEngine.probeServerStatus(aiEndpoint)
                                            statusNotice = res.fold(
                                                onSuccess = { it },
                                                onFailure = { "Local AI server: ${it.message}" }
                                            )
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("snapai_start_llama_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = secondary, contentColor = Color(0xFF0B0F14))
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Start Local AI", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isBootstrappingAi) "Running llama.cpp..." else "Start Local AI / Setup llama.cpp", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                                if (isBootstrappingAi || SnapAiLocalEngine.isManagedLocalAiRunning()) {
                                    Button(
                                        onClick = {
                                            SnapAiLocalEngine.stopLocalAiServer()
                                            isBootstrappingAi = false
                                            statusNotice = "Stopped local llama-server process."
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("snapai_stop_llama_btn"),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White)
                                    ) {
                                        Icon(Icons.Default.StopCircle, contentDescription = "Stop Local AI", modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Stop AI", fontSize = 12.sp)
                                    }
                                }
                                Button(
                                    onClick = {
                                        scope.launch {
                                            aiStatus = SnapAiLocalEngine.probeServerStatus(aiEndpoint)
                                            statusNotice = "SnapAI probe: ${aiStatus?.detail}"
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("snapai_probe_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                ) { Text("Probe Server") }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val mcp = SnapAiLocalEngine.executeMcpWorkspaceTool(context.filesDir, "list_files")
                                            mcpOutput = "[MCP list_files ~/SnapShared]\n${mcp.output}"
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("snapai_mcp_list_btn")
                                ) { Text("MCP List SnapShared") }
                            }
                            if (aiTargetDistro == null) {
                                Spacer(Modifier.height(4.dp))
                                Text("Provision a SnapLinux distro to run local llama.cpp on-device, or enter a LAN Ollama/LM Studio URL above.", color = Color(0xFF94A3B8), fontSize = 11.sp)
                            }
                            if (aiServerLogs.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Surface(color = Color(0xFF06090D), shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, border), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        aiServerLogs.takeLast(12).forEach { line ->
                                            Text(line, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = Color(0xFFCBD5E1))
                                        }
                                    }
                                }
                            }
                            aiStatus?.let { st ->
                                Spacer(Modifier.height(6.dp))
                                Text("Status: ${if (st.isOnline) "ONLINE" else "OFFLINE"} • ${st.detail}", color = if (st.isOnline) secondary else Color(0xFFFCA5A5), fontSize = 12.sp)
                            }
                            if (mcpOutput.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(mcpOutput, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFFCBD5E1))
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = aiPrompt,
                                onValueChange = { aiPrompt = it },
                                label = { Text("Ask Local SnapAI") },
                                modifier = Modifier.fillMaxWidth().testTag("snapai_prompt_input")
                            )
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = {
                                    scope.launch {
                                        val model = aiStatus?.availableModels?.firstOrNull() ?: "qwen2.5-coder:1.5b"
                                        aiReply = SnapAiLocalEngine.queryLocalCompletion(aiPrompt, model, aiEndpoint)
                                            .getOrElse { "Offline/Error: ${it.message}" }
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("snapai_send_btn")
                            ) { Text("Send Query") }
                            if (aiReply.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(aiReply, color = Color(0xFFE2E8F0), fontSize = 12.sp)
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "Deterministic Crash Log Analyzer", icon = Icons.Default.Warning, cardBg = cardBg, border = border, accent = secondary) {
                            OutlinedTextField(
                                value = crashLogInput,
                                onValueChange = { crashLogInput = it },
                                label = { Text("Paste Wine / QEMU / Android crash line") },
                                modifier = Modifier.fillMaxWidth().testTag("crash_analyzer_input")
                            )
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = { crashReport = SnapAiLocalEngine.analyzeCrashLog(crashLogInput) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("crash_analyzer_run_btn")
                            ) { Text("Analyze Crash Log") }
                            crashReport?.let { r ->
                                Spacer(Modifier.height(6.dp))
                                Text("[${r.severity}] ${r.rootCauseTitle}", fontWeight = FontWeight.Bold, color = accent, fontSize = 13.sp)
                                Text("Action: ${r.recommendedAction}", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                            }
                        }
                    }
                }

                SnapOsHubSection.STORAGE_SYNC -> {
                    item {
                        SharpSectionCard(title = "SnapStorage Manager (StatFs 3x Guard)", icon = Icons.Default.Storage, cardBg = cardBg, border = border, accent = accent) {
                            val st = storageSummary
                            if (st != null) {
                                KeyValueRow("Device Free Space", formatStorageSize(st.availableBytes))
                                KeyValueRow("App Total Usage", "${formatStorageSize(st.totalAppBytes)} (Stale locks cleaned: ${st.staleLocksCleaned})")
                                Spacer(Modifier.height(4.dp))
                                st.categories.forEach { cat ->
                                    KeyValueRow(cat.label, "${formatStorageSize(cat.bytes)} (${cat.fileCount} files)")
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            val (freed, refreshedStorage) = withContext(Dispatchers.IO) {
                                                val bytesFreed = SnapStorageManager.compactCachesAndTemp(context)
                                                bytesFreed to SnapStorageManager.auditAppStorage(context)
                                            }
                                            storageSummary = refreshedStorage
                                            statusNotice = "Reclaimed ${freed / 1024} KB of cache & temp files."
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("storage_compact_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                                ) {
                                    Icon(Icons.Default.DeleteSweep, contentDescription = "Compact", modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Compact Caches")
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                val firstPrefix = context.filesDir.listFiles()?.firstOrNull { it.isDirectory && it.name.startsWith("wine_prefix") }
                                                if (firstPrefix != null) {
                                                    WineV2SharpnessAndStorageEngine.backupContainerSavesToSnapShared(context.filesDir, firstPrefix, firstPrefix.name).summary
                                                } else {
                                                    "No Wine prefix created yet to back up saves."
                                                }
                                            }
                                            statusNotice = res
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("backup_wine_saves_btn")
                                ) { Text("Backup Saves") }
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "SnapDrop LAN Server & Portable .snapbox v2", icon = Icons.Default.Share, cardBg = cardBg, border = border, accent = secondary) {
                            Text(
                                text = if (snapDropInfo.isRunning) "LIVE: ${snapDropInfo.url} (PIN: ${snapDropInfo.pin})" else "SnapDrop LAN HTTP server is stopped.",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = if (snapDropInfo.isRunning) secondary else Color(0xFF94A3B8)
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            snapDropInfo = withContext(Dispatchers.IO) {
                                                if (snapDropInfo.isRunning) {
                                                    SnapSyncAndSnapboxEngine.stopSnapDropServer()
                                                    SnapSyncAndSnapboxEngine.currentSnapDropInfo(context.filesDir)
                                                } else {
                                                    SnapSyncAndSnapboxEngine.startSnapDropServer(context.filesDir)
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("snapdrop_toggle_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = secondary, contentColor = Color(0xFF0B0F14))
                                ) { Text(if (snapDropInfo.isRunning) "Stop SnapDrop" else "Start SnapDrop LAN") }

                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val res = SnapSyncAndSnapboxEngine.exportSnapboxV2(
                                                filesDir = context.filesDir,
                                                containerName = "SnapVM_Workspace",
                                                engineDomain = "WINE",
                                                sourceFiles = emptyList(),
                                                deviceProfile = deviceProfile
                                            )
                                            statusNotice = res.fold(
                                                onSuccess = { "Exported portable v2 bundle: ${it.name}" },
                                                onFailure = { "Export failed: ${it.message}" }
                                            )
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("export_snapbox_v2_btn")
                                ) { Text("Export .snapbox v2") }
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "Visual DLL Override Editor (WINEDLLOVERRIDES)", icon = Icons.Default.FolderShared, cardBg = cardBg, border = border, accent = accent) {
                            Text(
                                text = "WINEDLLOVERRIDES=${WineV2SharpnessAndStorageEngine.serializeDllOverrides(dllEntries)}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = accent
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = newDllName,
                                    onValueChange = { newDllName = it },
                                    label = { Text("DLL name (e.g. d3d9)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("dll_override_input")
                                )
                                Button(
                                    onClick = {
                                        val clean = newDllName.trim()
                                        if (clean.isNotEmpty()) {
                                            dllEntries = dllEntries + WineV2SharpnessAndStorageEngine.DllOverrideEntry(clean, WineV2SharpnessAndStorageEngine.DllOverrideMode.NATIVE_THEN_BUILTIN)
                                            newDllName = ""
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("dll_override_add_btn")
                                ) { Text("Add") }
                            }
                        }
                    }

                    // Wine/Proton Prefix Studio — Pure-Kotlin Runtime & DLL Manager, WinVersion Switcher, Save Vault & Safe Reset
                    item {
                        SharpSectionCard(
                            title = "Wine / Proton Prefix Studio & Runtime DLL Manager",
                            icon = Icons.Default.Build,
                            cardBg = cardBg,
                            border = border,
                            accent = secondary
                        ) {
                            if (winePrefixDirs.isEmpty()) {
                                Text(
                                    text = "Create a Wine/Proton prefix in the Wine tab to manage Runtime & DLL packs, Windows version, Save Vault, or non-destructive Registry Reset.",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp
                                )
                            } else {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    winePrefixDirs.forEach { dir ->
                                        FilterChip(
                                            selected = selectedWinePrefix?.absolutePath == dir.absolutePath,
                                            onClick = { selectedWinePrefix = dir },
                                            label = { Text(dir.name, fontSize = 11.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                                selectedWinePrefix?.let { activePrefix ->
                                    Spacer(Modifier.height(8.dp))
                                    Text("Windows Version Target (safe post-boot update)", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(4.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SnapPrefixStudioEngine.WindowsVersionTarget.entries.forEach { ver ->
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        val ok = SnapPrefixStudioEngine.updateWindowsVersionSafe(activePrefix, ver)
                                                        statusNotice = if (ok) {
                                                            "Switched '${activePrefix.name}' to ${ver.label}"
                                                        } else {
                                                            "Boot '${activePrefix.name}' once first so Wine generates user.reg safely."
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.heightIn(min = 48.dp).testTag("wine_ver_${ver.id}"),
                                                contentPadding = PaddingValues(horizontal = 10.dp)
                                            ) { Text(ver.label, fontSize = 11.sp) }
                                        }
                                    }

                                    Spacer(Modifier.height(8.dp))
                                    Text("Pure-Kotlin Runtime & DLL Packs (${installedRuntimePacks.size}/${SnapPrefixStudioEngine.RUNTIME_DLL_CATALOG.size} staged)", color = secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(4.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SnapPrefixStudioEngine.RUNTIME_DLL_CATALOG.forEach { pack ->
                                            val installed = pack.id in installedRuntimePacks
                                            FilterChip(
                                                selected = installed,
                                                onClick = {
                                                    scope.launch {
                                                        val res = SnapPrefixStudioEngine.applyRuntimeDllPack(
                                                            prefixDir = activePrefix,
                                                            pack = pack,
                                                            wineRoot = null
                                                        )
                                                        installedRuntimePacks = SnapPrefixStudioEngine.inspectInstalledRuntimePacks(activePrefix)
                                                        statusNotice = res.summary
                                                    }
                                                },
                                                label = { Text(if (installed) "${pack.title} ✓" else pack.title, fontSize = 11.sp) },
                                                modifier = Modifier.heightIn(min = 48.dp).testTag("runtime_pack_${pack.id}")
                                            )
                                        }
                                    }

                                    Spacer(Modifier.height(8.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    val res = SnapPrefixStudioEngine.restorePrefixSavesFromVault(
                                                        filesDir = context.filesDir,
                                                        prefixDir = activePrefix,
                                                        containerSlug = activePrefix.name
                                                    )
                                                    statusNotice = res.summary
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("wine_restore_saves_btn")
                                        ) { Text("Restore Saves Vault", fontSize = 11.sp) }
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    val res = SnapPrefixStudioEngine.resetRegistryAndSystem32KeepingUserData(activePrefix)
                                                    statusNotice = res.summary
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("wine_reset_registry_btn"),
                                            border = BorderStroke(1.dp, Color(0xFFF59E0B))
                                        ) {
                                            Text("Reset Registry & System32 (Keep Games)", color = Color(0xFFFDE68A), fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SnapOsHubSection.THEMES_RECIPES -> {
                    item {
                        SharpSectionCard(title = "Unified SnapOS Cross-World Themes", icon = Icons.Default.Palette, cardBg = cardBg, border = border, accent = accent) {
                            SnapOsThemeAndBrandingEngine.SnapOsThemeId.entries.forEach { theme ->
                                val selected = theme == activeThemeId
                                Surface(
                                    onClick = {
                                        onSelectThemeId(theme)
                                        statusNotice = "Applied unified theme: ${theme.displayName}"
                                    },
                                    color = if (selected) theme.primaryAccentColor().copy(alpha = 0.16f) else Color(0xFF0A0E14),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, if (selected) theme.primaryAccentColor() else border),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                        .heightIn(min = 48.dp)
                                        .testTag("snapos_theme_${theme.id}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(theme.displayName, fontWeight = FontWeight.Bold, color = theme.primaryAccentColor(), fontSize = 13.sp)
                                            Text(theme.subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
                                        }
                                        if (selected) {
                                            Icon(Icons.Default.CheckCircle, contentDescription = "Selected", tint = theme.secondaryAccentColor())
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "Workspace Recipes & Lifecycle Macros", icon = Icons.Default.AutoAwesome, cardBg = cardBg, border = border, accent = secondary) {
                            SnapCaptureAndMacrosEngine.BUILTIN_WORKSPACE_RECIPES.forEach { rec ->
                                Text("${rec.title} — ${rec.engineSummary}", fontWeight = FontWeight.Bold, color = Color(0xFFF1F5F9), fontSize = 13.sp)
                                Text(rec.subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
                                Spacer(Modifier.height(4.dp))
                            }
                            HorizontalDivider(color = border, modifier = Modifier.padding(vertical = 6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = newMacroCmd,
                                    onValueChange = { newMacroCmd = it },
                                    label = { Text("Add onBoot macro command") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("macro_cmd_input")
                                )
                                Button(
                                    onClick = {
                                        val cmd = newMacroCmd.trim()
                                        if (cmd.isNotEmpty()) {
                                            val updated = macros + SnapCaptureAndMacrosEngine.ContainerMacro(
                                                id = "m_${System.currentTimeMillis()}",
                                                containerScope = "global",
                                                hook = SnapCaptureAndMacrosEngine.MacroLifecycleHook.ON_BOOT,
                                                command = cmd
                                            )
                                            macros = updated
                                            newMacroCmd = ""
                                            scope.launch {
                                                withContext(Dispatchers.IO) {
                                                    SnapCaptureAndMacrosEngine.saveMacros(context.filesDir, updated)
                                                }
                                                statusNotice = "Saved onBoot macro."
                                            }
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("macro_add_btn")
                                ) { Text("Save") }
                            }
                            macros.forEach { m ->
                                Text("• [${m.hook.key}] ${m.command}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFFCBD5E1))
                            }
                        }
                    }

                    item {
                        SharpSectionCard(title = "${AppBrandConfig.BRAND_ORG} • Open-Source Credits", icon = Icons.Default.CheckCircle, cardBg = cardBg, border = border, accent = accent) {
                            Text("Architected by ${AppBrandConfig.CREATOR_NAME} (${AppBrandConfig.LICENSE_SPDX})", color = Color(0xFFF1F5F9), fontSize = 12.sp)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { SnapApiBridgeServer.openSafeExternalUrl(context, AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("open_rural_erides_youtube_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = secondary, contentColor = Color(0xFF0B0F14))
                                ) { Text("Rural Erides YouTube") }
                                OutlinedButton(
                                    onClick = { SnapApiBridgeServer.openSafeExternalUrl(context, AppBrandConfig.GITHUB_REPO_URL) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("open_github_repo_btn")
                                ) { Text("GitHub Repo") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SharpSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    cardBg: Color,
    border: Color,
    accent: Color,
    logoKind: SnapEcosystemLogoKind? = null,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = cardBg),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (logoKind != null) {
                    SnapEcosystemLogo(
                        kind = logoKind,
                        size = 24.dp,
                        style = SnapLogoBadgeStyle.CIRCLE_GLOW,
                        contentDescription = title
                    )
                } else {
                    Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC))
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun KeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = Color(0xFF94A3B8), fontSize = 12.sp, modifier = Modifier.weight(0.42f))
        Text(value, color = Color(0xFFE2E8F0), fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(0.58f))
    }
}

private fun formatStorageSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}
