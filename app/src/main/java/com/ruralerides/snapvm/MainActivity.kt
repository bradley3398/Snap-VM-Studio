package com.ruralerides.snapvm

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import android.content.ComponentCallbacks2
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import android.view.WindowManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.ui.graphics.asAndroidBitmap
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.util.Rational
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.AppUpdateUiState
import com.ruralerides.snapvm.engine.ExternalDisplayHelper
import com.ruralerides.snapvm.engine.QemuProcessState
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.VmExternalDisplayPresentation
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.SnapAcpiPowerAction
import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapViewerNavigationRouter
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.ui.screens.DisksAndSnapshotsScreen
import com.ruralerides.snapvm.ui.screens.IsolatedVmDisplayCanvas
import com.ruralerides.snapvm.ui.screens.VmDriversBottomSheet
import com.ruralerides.snapvm.ui.screens.VmSoftwareBottomSheet
import com.ruralerides.snapvm.ui.screens.DisplayAndConsoleScreen
import com.ruralerides.snapvm.ui.screens.MachinesScreen
import com.ruralerides.snapvm.ui.screens.SafPickerTarget
import com.ruralerides.snapvm.ui.screens.SmartAssistantScreen
import com.ruralerides.snapvm.ui.screens.TelemetryDashboardScreen
import com.ruralerides.snapvm.ui.screens.ToolsAndSettingsScreen
import com.ruralerides.snapvm.ui.screens.WelcomeScreen
import com.ruralerides.snapvm.ui.screens.WineContainerViewerScreen
import com.ruralerides.snapvm.ui.screens.WineWorkspaceScreen
import com.ruralerides.snapvm.ui.screens.SnapLinuxX11DesktopViewer
import com.ruralerides.snapvm.ui.screens.SnapOsUnifiedWorkspaceScreen
import com.ruralerides.snapvm.ui.screens.SnapQemuVmViewer
import com.ruralerides.snapvm.ui.screens.SnapWineDesktopViewer
import com.ruralerides.snapvm.ui.screens.snapcore.SnapUefiStudioSheet
import com.ruralerides.snapvm.ui.components.AiVmAdvisorDialog
import com.ruralerides.snapvm.ui.components.FirstRunLane
import com.ruralerides.snapvm.ui.components.FirstRunLaneOnboardingStore
import com.ruralerides.snapvm.ui.components.FirstRunLaneWizardSheet
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogo
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogoKind
import com.ruralerides.snapvm.ui.components.SnapLogoBadgeStyle
import com.ruralerides.snapvm.ui.components.SnapOsHudPillOverlay
import com.ruralerides.snapvm.ui.components.SnapSpotlightOverlay
import com.ruralerides.snapvm.ui.components.SnapStartupSplashScreen
import com.ruralerides.snapvm.ui.components.StudioCommandPaletteDialog
import com.ruralerides.snapvm.ui.components.VmDeepInspectorDialog
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.HorizontalDivider
import com.ruralerides.snapvm.ui.theme.LocalOsVisualTheme
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.MacTrafficLightDots
import com.ruralerides.snapvm.ui.theme.MyApplicationTheme
import com.ruralerides.snapvm.ui.theme.OsVisualTheme
import com.ruralerides.snapvm.ui.theme.SnapVmWindowHeaderStrip
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.viewmodel.AppTab
import com.ruralerides.snapvm.viewmodel.PickedSafFile
import com.ruralerides.snapvm.viewmodel.SnapVmWorkspaceMode
import com.ruralerides.snapvm.viewmodel.VmManagerViewModel
import com.ruralerides.snapvm.viewmodel.WineWorkspaceTab

class MainActivity : FragmentActivity() {
    companion object {
        const val ACTION_LAUNCH_PINNED_VM = "com.ruralerides.snapvm.ACTION_LAUNCH_PINNED_VM"
        const val EXTRA_LAUNCH_VM_ID = "extra_launch_vm_id"
        const val EXTRA_LAUNCH_GUEST_CMD = "extra_launch_guest_cmd"
    }

    private val vmViewModel: VmManagerViewModel by viewModels {
        androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(application)
    }
    private var isInPipMode by mutableStateOf(false)

    fun authenticateBiometric(title: String, onSuccess: () -> Unit) {
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val canAuth = BiometricManager.from(this).canAuthenticate(authenticators)
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            onSuccess()
            return
        }
        try {
            val executor = ContextCompat.getMainExecutor(this)
            val prompt = BiometricPrompt(
                this,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        onSuccess()
                    }
                }
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle("Verify device biometric or screen lock to continue")
                .setAllowedAuthenticators(authenticators)
                .build()
            prompt.authenticate(info)
        } catch (_: Exception) {
            onSuccess()
        }
    }

    fun enterVmPictureInPictureMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            } catch (_: Exception) {
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        runCatching { com.ruralerides.snapvm.engine.QemuProcessManager.trimUiCachesOnMemoryPressure(this, level) }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            runCatching {
                val qemuActive = vmViewModel.processState.value == QemuProcessState.RUNNING ||
                    vmViewModel.processState.value == QemuProcessState.STARTING
                val wineActive = vmViewModel.wineRuntimeState.value == QemuProcessState.RUNNING ||
                    vmViewModel.wineRuntimeState.value == QemuProcessState.STARTING
                if (!qemuActive && !wineActive) {
                    com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.stopIfIdleWithTimeout(1_500L)
                }
            }
        }
    }

    private fun handleIncomingWindowsFileIntent(incoming: Intent?) {
        if (incoming == null) return
        val action = incoming.action ?: return
        if (action != Intent.ACTION_VIEW && action != Intent.ACTION_SEND) return
        val uri = incoming.data ?: runCatching {
            androidx.core.content.IntentCompat.getParcelableExtra(incoming, Intent.EXTRA_STREAM, android.net.Uri::class.java)
        }.getOrNull() ?: return
        val appCtx = applicationContext
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val staged = com.ruralerides.snapvm.engine.CrossOsSmartBridge.stageContentUri(appCtx, uri)
                val file = staged.stagedFile ?: return@runCatching
                // Always deliver shared files to every installed SnapLinux container's ~/SnapShared/Inbox/
                val linuxContainers = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.listInstalledDistros(appCtx.filesDir)
                var linuxCount = 0
                linuxContainers.forEach { inst ->
                    val rootfs = java.io.File(inst.containerDir, "rootfs")
                    if (rootfs.isDirectory) {
                        val safeName = staged.originalName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "shared_file" }
                        val relPath = if (inst.config.linuxUserName.equals("root", true)) {
                            "root/SnapShared/Inbox/$safeName"
                        } else {
                            "home/${inst.config.linuxUserName}/SnapShared/Inbox/$safeName"
                        }
                        runCatching {
                            val dst = com.ruralerides.snapvm.engine.RootfsSafeIo.resolveInsideRootfs(rootfs, relPath)
                            com.ruralerides.snapvm.engine.RootfsSafeIo.prepareFileForOverwrite(dst)
                            dst.parentFile?.mkdirs()
                            file.inputStream().use { inp -> dst.outputStream().use { out -> inp.copyTo(out) } }
                            linuxCount++
                        }
                    }
                }
                val container = vmViewModel.virtualMachines.value.firstOrNull {
                    it.engineType == VirtualizationEngineType.FEX_WINE_DXVK
                }
                val wineMessage = if (container != null) {
                    val prefixDir = java.io.File(appCtx.filesDir, "wine_prefix_vm_${container.id}").apply { mkdirs() }
                    com.ruralerides.snapvm.engine.CrossOsSmartBridge.prepareFileDispatch(file, prefixDir).message
                } else {
                    "Staged for SnapVM"
                }
                val summary = if (linuxCount > 0) {
                    "$wineMessage • Delivered to $linuxCount SnapLinux Inbox(es) (~/SnapShared/Inbox)."
                } else {
                    wineMessage
                }
                com.ruralerides.snapvm.engine.CrossOsSmartBridge.notifyWindowsEvent(
                    context = appCtx,
                    title = "SnapVM Share Bridge: ${staged.originalName}",
                    message = summary,
                    notificationId = 7100
                )
            }
        }
    }

    private fun handleLaunchShortcutIntent(incoming: Intent?) {
        if (incoming == null) return
        if (incoming.action == com.ruralerides.snapvm.engine.WindowsShortcutPinner.ACTION_LAUNCH_WINDOWS_SHORTCUT) {
            val containerId = incoming.getIntExtra(
                com.ruralerides.snapvm.engine.WindowsShortcutPinner.EXTRA_CONTAINER_ID,
                -1
            )
            val guestExe = incoming.getStringExtra(
                com.ruralerides.snapvm.engine.WindowsShortcutPinner.EXTRA_GUEST_EXE_PATH
            )
            if (containerId > 0) {
                vmViewModel.launchVmById(containerId, guestExe)
                return
            }
        }
        val pinnedVmId = incoming.getIntExtra(EXTRA_LAUNCH_VM_ID, -1)
        val pinnedGuestCmd = incoming.getStringExtra(EXTRA_LAUNCH_GUEST_CMD)
        if (pinnedVmId > 0) {
            vmViewModel.launchVmById(pinnedVmId, pinnedGuestCmd)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        runCatching {
            val splashScreen = installSplashScreen()
            splashScreen.setOnExitAnimationListener { splashProvider ->
                runCatching {
                    val splashView = splashProvider.view
                    splashView.animate()
                        .alpha(0f)
                        .scaleX(1.04f)
                        .scaleY(1.04f)
                        .setDuration(220L)
                        .withEndAction { runCatching { splashProvider.remove() } }
                        .start()
                }.onFailure {
                    runCatching { splashProvider.remove() }
                }
            }
        }.onFailure {
            runCatching { setTheme(R.style.Theme_MyApplication) }
        }
        super.onCreate(savedInstanceState)
        runCatching { enableEdgeToEdge() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { window.isNavigationBarContrastEnforced = false }
        }
        // Cold-start-only splash gate: never replay on Activity recreation/rotation/resume.
        // Defer non-critical cold scan & intent parsing until after the first frame commits
        // to eliminate cold-launch Choreographer skipped-frame bursts.
        if (savedInstanceState != null) {
            vmViewModel.completeStartupSplashTransition()
        }
        val launchIntent = intent
        val appCacheDir = cacheDir
        window.decorView.post {
            if (savedInstanceState == null) {
                vmViewModel.startColdStartupScanIfNeeded()
            }
            runCatching { handleLaunchShortcutIntent(launchIntent) }
            runCatching { handleIncomingWindowsFileIntent(launchIntent) }
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching {
                    com.ruralerides.snapvm.engine.SandboxContainerManager.sweepOrphanedSandboxes(appCacheDir)
                }
            }
        }
        setContent {
            val osTheme by vmViewModel.osTheme.collectAsStateWithLifecycle()
            val startupScanState by vmViewModel.startupScanState.collectAsStateWithLifecycle()
            val activeMediaRequest by com.ruralerides.snapvm.engine.MediaOffloadController.activeRequest.collectAsStateWithLifecycle()
            MyApplicationTheme(osTheme = osTheme) {
                Box(modifier = Modifier.fillMaxSize()) {
                    SnapVmStudioApp(
                        vmViewModel = vmViewModel,
                        isInPipMode = isInPipMode,
                        onEnterPipMode = { enterVmPictureInPictureMode() },
                        onAuthenticateBiometric = { title, ok -> authenticateBiometric(title, ok) }
                    )
                    AnimatedVisibility(
                        visible = startupScanState.shouldShowSplash,
                        enter = fadeIn(tween(120)),
                        exit = fadeOut(tween(340)) + scaleOut(targetScale = 1.03f, animationSpec = tween(340))
                    ) {
                        SnapStartupSplashScreen(
                            scanState = startupScanState,
                            onEnterWorkspace = { vmViewModel.completeStartupSplashTransition() }
                        )
                    }
                    activeMediaRequest?.let { req ->
                        com.ruralerides.snapvm.ui.components.InAppHardwareVideoModal(
                            request = req,
                            onDismiss = { com.ruralerides.snapvm.engine.MediaOffloadController.dismiss() }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchShortcutIntent(intent)
        handleIncomingWindowsFileIntent(intent)
    }

    @Suppress("DEPRECATION")
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        runCatching {
            val qemuState = vmViewModel.processState.value
            val qemuActive = qemuState == QemuProcessState.RUNNING || qemuState == QemuProcessState.STARTING
            val wineState = vmViewModel.wineRuntimeState.value
            val wineActive = wineState == QemuProcessState.RUNNING || wineState == QemuProcessState.STARTING
            val onVmDisplay = vmViewModel.workspaceMode.value == SnapVmWorkspaceMode.VIRTUAL_MACHINES &&
                vmViewModel.selectedTab.value == AppTab.DISPLAY_CONSOLE
            val onWineViewer = vmViewModel.workspaceMode.value == SnapVmWorkspaceMode.WINE_CONTAINERS &&
                vmViewModel.wineTab.value == WineWorkspaceTab.VIEWER
            if ((qemuActive && onVmDisplay) || (wineActive && onWineViewer)) {
                enterVmPictureInPictureMode()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        runCatching {
            val qemuActive = vmViewModel.processState.value == QemuProcessState.RUNNING ||
                vmViewModel.processState.value == QemuProcessState.STARTING
            val wineActive = vmViewModel.wineRuntimeState.value == QemuProcessState.RUNNING ||
                vmViewModel.wineRuntimeState.value == QemuProcessState.STARTING
            val anyDisplayActive = com.ruralerides.snapvm.engine.SnapDisplayPortPool.activeSessions.value.isNotEmpty()
            val serviceActive = com.ruralerides.snapvm.service.SnapVmSessionService.telemetry.value.active
            if (!qemuActive && !wineActive && !anyDisplayActive && !serviceActive) {
                com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val isDown = when (event.action) {
                KeyEvent.ACTION_DOWN -> true
                KeyEvent.ACTION_UP -> false
                else -> return super.dispatchKeyEvent(event)
            }
            if (vmViewModel.handleHardwareVolumeMouseKey(keyCode, isDown, event.repeatCount > 0)) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }
}

@Composable
fun SnapVmStudioApp(
    vmViewModel: VmManagerViewModel = viewModel(),
    isInPipMode: Boolean = false,
    onEnterPipMode: () -> Unit = {},
    onAuthenticateBiometric: (String, () -> Unit) -> Unit = { _, ok -> ok() }
) {
    val context = LocalContext.current
    var pendingCrashReport by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        pendingCrashReport = CrashRecoveryStore.peekLastCrashReport(context)
    }
    pendingCrashReport?.let { crashText ->
        AlertDialog(
            onDismissRequest = {
                CrashRecoveryStore.clearLastCrashReport(context)
                pendingCrashReport = null
            },
            title = {
                Text(
                    text = "Recovered From Unexpected Stop",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = "SnapVM Studio detected an unexpected crash during your last session and saved this diagnostic trace:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = crashText,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        runCatching {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("SnapVM Crash Report", crashText))
                        }
                        CrashRecoveryStore.clearLastCrashReport(context)
                        pendingCrashReport = null
                    },
                    modifier = Modifier.testTag("crash_recovery_copy_btn")
                ) {
                    Text("Copy Report")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        CrashRecoveryStore.clearLastCrashReport(context)
                        pendingCrashReport = null
                    },
                    modifier = Modifier.testTag("crash_recovery_dismiss_btn")
                ) {
                    Text("Dismiss")
                }
            }
        )
    }
    val virtualMachines by vmViewModel.virtualMachines.collectAsStateWithLifecycle()
    val snapshots by vmViewModel.snapshots.collectAsStateWithLifecycle()
    val createdLocalDisks by vmViewModel.createdLocalDisks.collectAsStateWithLifecycle()
    val diskOperationProgress by vmViewModel.diskOperationProgress.collectAsStateWithLifecycle()
    val inspectedSafDisks by vmViewModel.inspectedSafDisks.collectAsStateWithLifecycle()
    val selectedTab by vmViewModel.selectedTab.collectAsStateWithLifecycle()
    val preFlightStatus by vmViewModel.preFlightStatus.collectAsStateWithLifecycle()
    val processState by vmViewModel.processState.collectAsStateWithLifecycle()
    val wineRuntimeState by vmViewModel.wineRuntimeState.collectAsStateWithLifecycle()
    val activeWinePid by vmViewModel.wineActivePid.collectAsStateWithLifecycle()
    val activeVmId by vmViewModel.activeVmId.collectAsStateWithLifecycle()
    val activeEngineId by vmViewModel.activeEngineId.collectAsStateWithLifecycle()
    val activePid by vmViewModel.activePid.collectAsStateWithLifecycle()
    val activeCommandLine by vmViewModel.activeCommandLine.collectAsStateWithLifecycle()
    val lastError by vmViewModel.lastError.collectAsStateWithLifecycle()
    val lastExitCode by vmViewModel.lastExitCode.collectAsStateWithLifecycle()
    val consoleLogs by vmViewModel.consoleLogs.collectAsStateWithLifecycle()
    val vmRuntimeErrors by vmViewModel.vmRuntimeErrors.collectAsStateWithLifecycle()
    val serialConsoleText by vmViewModel.serialConsoleText.collectAsStateWithLifecycle()
    val managedAssets by vmViewModel.managedAssets.collectAsStateWithLifecycle()
    val onDemandModules by vmViewModel.onDemandModules.collectAsStateWithLifecycle()
    val hostSpecs by vmViewModel.hostSpecs.collectAsStateWithLifecycle()
    val processTelemetry by vmViewModel.processTelemetry.collectAsStateWithLifecycle()
    val showNetworkStatus by vmViewModel.showNetworkStatus.collectAsStateWithLifecycle()
    val isImmersiveFullscreen by vmViewModel.isImmersiveFullscreen.collectAsStateWithLifecycle()
    val scalingMode by vmViewModel.scalingMode.collectAsStateWithLifecycle()
    val cursorMode by vmViewModel.cursorMode.collectAsStateWithLifecycle()
    val bannerMessage by vmViewModel.statusBanner.collectAsStateWithLifecycle()
    val vncConnectionState by vmViewModel.vncConnectionState.collectAsStateWithLifecycle()
    val useNativeSurfaceRenderer by vmViewModel.useNativeSurfaceRenderer.collectAsStateWithLifecycle()
    val vncCurrentFps by vmViewModel.vncCurrentFps.collectAsStateWithLifecycle()
    val vncTargetFps by vmViewModel.vncTargetFps.collectAsStateWithLifecycle()
    val vncTurboVideoMode by vmViewModel.vncTurboVideoMode.collectAsStateWithLifecycle()
    val vncActiveButtonMask by vmViewModel.vncActiveButtonMask.collectAsStateWithLifecycle()
    val audioStreaming by vmViewModel.audioStreaming.collectAsStateWithLifecycle()
    val audioMuted by vmViewModel.audioMuted.collectAsStateWithLifecycle()
    val osTheme by vmViewModel.osTheme.collectAsStateWithLifecycle()
    val diskTargetDirectoryName by vmViewModel.diskTargetDirectoryName.collectAsStateWithLifecycle()
    val welcomeCompleted by vmViewModel.welcomeCompleted.collectAsStateWithLifecycle()
    val showWelcomeOnLaunch by vmViewModel.showWelcomeOnLaunch.collectAsStateWithLifecycle()
    val keepScreenOnWhenVmActive by vmViewModel.keepScreenOnWhenVmActive.collectAsStateWithLifecycle()
    val sustainedPerformanceMode by vmViewModel.sustainedPerformanceMode.collectAsStateWithLifecycle()
    val autoFullscreenOnLaunch by vmViewModel.autoFullscreenOnLaunch.collectAsStateWithLifecycle()
    val liveInspector by vmViewModel.liveInspector.collectAsStateWithLifecycle()
    val toolsHubSection by vmViewModel.toolsHubSection.collectAsStateWithLifecycle()
    val qemuFileInventory by vmViewModel.qemuFileInventory.collectAsStateWithLifecycle()
    val storageBreakdown by vmViewModel.storageBreakdown.collectAsStateWithLifecycle()
    val binaryProbeResults by vmViewModel.binaryProbeResults.collectAsStateWithLifecycle()
    val binaryProbeRunning by vmViewModel.binaryProbeRunning.collectAsStateWithLifecycle()
    val localPortProbes by vmViewModel.localPortProbes.collectAsStateWithLifecycle()
    val qemuImgInfoOutput by vmViewModel.qemuImgInfoOutput.collectAsStateWithLifecycle()
    val cvbiImportProgress by vmViewModel.cvbiImportProgress.collectAsStateWithLifecycle()
    val vmDriverStates by vmViewModel.vmDriverStates.collectAsStateWithLifecycle()
    val vmPackagedDriverIsos by vmViewModel.vmPackagedDriverIsos.collectAsStateWithLifecycle()
    val vmIsPackagingDriverIso by vmViewModel.vmIsPackagingDriverIso.collectAsStateWithLifecycle()
    val vmSoftwareStates by vmViewModel.vmSoftwareStates.collectAsStateWithLifecycle()
    val vmPackagedSoftwareIsos by vmViewModel.vmPackagedSoftwareIsos.collectAsStateWithLifecycle()
    val vmIsPackagingSoftwareIso by vmViewModel.vmIsPackagingSoftwareIso.collectAsStateWithLifecycle()
    val globalSpeedOverrideEnabled by vmViewModel.globalSpeedOverrideEnabled.collectAsStateWithLifecycle()
    val globalSpeedProfile by vmViewModel.globalSpeedProfile.collectAsStateWithLifecycle()
    val globalTcgTbSizeMb by vmViewModel.globalTcgTbSizeMb.collectAsStateWithLifecycle()
    val globalDiskCacheMode by vmViewModel.globalDiskCacheMode.collectAsStateWithLifecycle()
    val globalDiskAioMode by vmViewModel.globalDiskAioMode.collectAsStateWithLifecycle()
    val globalIoThreadEnabled by vmViewModel.globalIoThreadEnabled.collectAsStateWithLifecycle()
    val globalPinPerformanceCores by vmViewModel.globalPinPerformanceCores.collectAsStateWithLifecycle()
    val globalFastTrimDiscard by vmViewModel.globalFastTrimDiscard.collectAsStateWithLifecycle()
    val globalRamPreallocEnabled by vmViewModel.globalRamPreallocEnabled.collectAsStateWithLifecycle()
    val startVmsMuted by vmViewModel.startVmsMuted.collectAsStateWithLifecycle()
    val isAdvancedMode by vmViewModel.isAdvancedMode.collectAsStateWithLifecycle()
    val hostBenchmarkResult by vmViewModel.hostBenchmarkResult.collectAsStateWithLifecycle()
    val hostBenchmarkRunning by vmViewModel.hostBenchmarkRunning.collectAsStateWithLifecycle()
    val thermalThrottleEnabled by vmViewModel.thermalThrottleEnabled.collectAsStateWithLifecycle()
    val thermalThresholdC by vmViewModel.thermalThresholdC.collectAsStateWithLifecycle()
    val thermalThrottleAction by vmViewModel.thermalThrottleAction.collectAsStateWithLifecycle()
    val thermalThrottledFps by vmViewModel.thermalThrottledFps.collectAsStateWithLifecycle()
    val thermalThrottledVcpuCap by vmViewModel.thermalThrottledVcpuCap.collectAsStateWithLifecycle()
    val thermalThrottleStatus by vmViewModel.thermalThrottleStatus.collectAsStateWithLifecycle()
    val renderScale by vmViewModel.renderScale.collectAsStateWithLifecycle()
    val isSandboxSession by vmViewModel.isSandboxSession.collectAsStateWithLifecycle()
    val shareServerRunning by vmViewModel.shareServerRunning.collectAsStateWithLifecycle()
    val shareServerGuestUrl by vmViewModel.shareServerGuestUrl.collectAsStateWithLifecycle()
    val shareServerWebDavPath by vmViewModel.shareServerWebDavPath.collectAsStateWithLifecycle()
    val shareServerFiles by vmViewModel.shareServerFiles.collectAsStateWithLifecycle()
    val shareServerRootLabel by vmViewModel.shareServerRootLabel.collectAsStateWithLifecycle()
    val usbDevices by vmViewModel.usbDevices.collectAsStateWithLifecycle()
    val micCapturing by vmViewModel.micCapturing.collectAsStateWithLifecycle()
    val micLevel by vmViewModel.micLevel.collectAsStateWithLifecycle()
    val externalDisplays by vmViewModel.externalDisplays.collectAsStateWithLifecycle()
    val isExternalDisplayProjected by vmViewModel.isExternalDisplayProjected.collectAsStateWithLifecycle()
    val activeExternalDisplayId by vmViewModel.activeExternalDisplayId.collectAsStateWithLifecycle()
    val box64RunnerOutput by vmViewModel.box64RunnerOutput.collectAsStateWithLifecycle()
    val customMacros by vmViewModel.customMacros.collectAsStateWithLifecycle()
    val displayShaderFilter by vmViewModel.displayShaderFilter.collectAsStateWithLifecycle()
    val arrSyncEnabled by vmViewModel.arrSyncEnabled.collectAsStateWithLifecycle()
    val hapticsEnabled by vmViewModel.hapticsEnabled.collectAsStateWithLifecycle()
    val autoSuspendOnLockEnabled by vmViewModel.autoSuspendOnLockEnabled.collectAsStateWithLifecycle()
    val kioskPinCode by vmViewModel.kioskPinCode.collectAsStateWithLifecycle()
    val kioskLocked by vmViewModel.kioskLocked.collectAsStateWithLifecycle()
    val activeMonitorIndex by vmViewModel.activeMonitorIndex.collectAsStateWithLifecycle()
    val activeSlotIndex by vmViewModel.activeSlotIndex.collectAsStateWithLifecycle()
    val secondaryProcessState by vmViewModel.secondaryProcessState.collectAsStateWithLifecycle()
    val secondaryActiveVmName by vmViewModel.secondaryActiveVmName.collectAsStateWithLifecycle()
    val crashDiagnosis by vmViewModel.crashDiagnosis.collectAsStateWithLifecycle()
    val audioVolume by vmViewModel.audioVolume.collectAsStateWithLifecycle()
    val audioLatencyMode by vmViewModel.audioLatencyMode.collectAsStateWithLifecycle()
    val pttMicActive by vmViewModel.pttMicActive.collectAsStateWithLifecycle()
    val batteryState by vmViewModel.batteryState.collectAsStateWithLifecycle()
    val webcamState by vmViewModel.webcamState.collectAsStateWithLifecycle()
    val lanStreamState by vmViewModel.lanStreamState.collectAsStateWithLifecycle()
    val hostGpuProbe by vmViewModel.hostGpuProbe.collectAsStateWithLifecycle()
    val installedTurnipDrivers by vmViewModel.installedTurnipDrivers.collectAsStateWithLifecycle()
    val activeTurnipDriverId by vmViewModel.activeTurnipDriverId.collectAsStateWithLifecycle()
    val turnipTuDebugSysmem by vmViewModel.turnipTuDebugSysmem.collectAsStateWithLifecycle()
    val turnipAutoInstallBusy by vmViewModel.turnipAutoInstallBusy.collectAsStateWithLifecycle()
    val lastOcrResult by vmViewModel.lastOcrResult.collectAsStateWithLifecycle()
    val lastBenchmarkCard by vmViewModel.lastBenchmarkCard.collectAsStateWithLifecycle()
    val appUpdateState by vmViewModel.appUpdateState.collectAsStateWithLifecycle()
    val appUpdateAutoCheckEnabled by vmViewModel.appUpdateAutoCheckEnabled.collectAsStateWithLifecycle()
    val dismissedUpdateBannerTag by vmViewModel.dismissedUpdateBannerTag.collectAsStateWithLifecycle()
    val showSnapCoreStudio by vmViewModel.showSnapCoreStudio.collectAsStateWithLifecycle()
    val workspaceMode by vmViewModel.workspaceMode.collectAsStateWithLifecycle()
    val wineTab by vmViewModel.wineTab.collectAsStateWithLifecycle()
    val selectedWineVmId by vmViewModel.selectedWineVmId.collectAsStateWithLifecycle()
    val wineX11Framebuffer by vmViewModel.wineX11Framebuffer.collectAsStateWithLifecycle()
    val activeAccelStatus by vmViewModel.activeAccelStatus.collectAsStateWithLifecycle()
    val pointerSpeedScale by vmViewModel.pointerSpeedScale.collectAsStateWithLifecycle()
    val hostActivity = remember(context) { context as? Activity }
    var isLandscapeWidescreen by remember {
        mutableStateOf(hostActivity?.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
    }

    val wineContainers = remember(virtualMachines) {
        virtualMachines.filter { vm ->
            WineContainerConfigStore.isWineEnvironment(vm) ||
                vm.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
                vm.engineType == VirtualizationEngineType.BOX64_FEX
        }
    }
    val vmOnlyList = remember(virtualMachines) {
        virtualMachines.filterNot { vm ->
            WineContainerConfigStore.isWineEnvironment(vm) ||
                vm.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
                vm.engineType == VirtualizationEngineType.BOX64_FEX
        }
    }

    LaunchedEffect(bannerMessage) {
        val current = bannerMessage ?: return@LaunchedEffect
        val low = current.lowercase()
        val isErrorOrWarning = low.contains("fail") ||
            low.contains("error") ||
            low.contains("unable") ||
            low.contains("offline") ||
            low.contains("404") ||
            low.contains("corrupt") ||
            low.contains("missing") ||
            low.contains("rejected")
        if (!isErrorOrWarning) {
            delay(4500L)
            vmViewModel.clearBanner()
        }
    }

    if (isInPipMode) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            val activeEntityInPip = virtualMachines.firstOrNull { it.id == activeVmId }
            val activeIsWineInPip = workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS ||
                (activeEntityInPip != null && (
                    WineContainerConfigStore.isWineEnvironment(activeEntityInPip) ||
                        activeEntityInPip.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
                        activeEntityInPip.engineType == VirtualizationEngineType.BOX64_FEX
                    ))
            if (activeIsWineInPip && wineX11Framebuffer != null) {
                wineX11Framebuffer?.let { frame ->
                    Image(
                        bitmap = frame,
                        contentDescription = "Wine Desktop Picture-in-Picture",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            } else {
                IsolatedVmDisplayCanvas(
                    useNativeSurfaceRenderer = useNativeSurfaceRenderer,
                    vncClient = vmViewModel.displayVncClient,
                    vncTargetFps = vncTargetFps,
                    renderScale = renderScale,
                    scalingMode = scalingMode,
                    cursorMode = cursorMode,
                    trackpadX = 0f,
                    trackpadY = 0f,
                    trackpadDraggingButton = false,
                    vncActiveButtonMask = vncActiveButtonMask,
                    displayShaderFilter = displayShaderFilter,
                    arrSyncEnabled = arrSyncEnabled
                )
            }
        }
        return
    }

    var activePresentation by remember { mutableStateOf<VmExternalDisplayPresentation?>(null) }
    DisposableEffect(isExternalDisplayProjected, activeExternalDisplayId, context) {
        var presentation: VmExternalDisplayPresentation? = null
        val targetDisplayId = activeExternalDisplayId
        if (isExternalDisplayProjected && targetDisplayId != null) {
            val extDisplay = ExternalDisplayHelper.findDisplayById(context, targetDisplayId)
            val activityCtx = (context as? Activity) ?: context
            if (extDisplay != null) {
                val activeExtVm = virtualMachines.firstOrNull { it.id == activeVmId } ?: virtualMachines.firstOrNull()
                presentation = VmExternalDisplayPresentation(
                    outerContext = activityCtx,
                    display = extDisplay,
                    vncClient = vmViewModel.displayVncClient,
                    targetFps = vncTargetFps,
                    renderScale = renderScale,
                    targetWidth = activeExtVm?.dexDisplayWidth ?: 1920,
                    targetHeight = activeExtVm?.dexDisplayHeight ?: 1080,
                    externalControllerMode = activeExtVm?.externalControllerMode ?: false
                ).also {
                    try {
                        it.show()
                    } catch (_: Exception) {
                    }
                }
                activePresentation = presentation
            }
        }
        onDispose {
            try {
                presentation?.dismiss()
            } catch (_: Exception) {
            }
            if (activePresentation == presentation) {
                activePresentation = null
            }
        }
    }
    LaunchedEffect(vncTargetFps, renderScale, activePresentation) {
        activePresentation?.updateDisplaySettings(vncTargetFps, renderScale)
    }

    var openCreateVmFromSetup by remember { mutableStateOf(false) }
    var driversSheetVmId by remember { mutableStateOf<Int?>(null) }
    var softwareSheetVmId by remember { mutableStateOf<Int?>(null) }
    var showCommandPalette by remember { mutableStateOf(false) }
    var showAiAdvisorDialog by remember { mutableStateOf(false) }
    var deepInspectorTargetVm by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    val vncFpsHistory = remember { androidx.compose.runtime.mutableStateListOf<Float>() }
    LaunchedEffect(vncCurrentFps, processState) {
        if (processState == QemuProcessState.RUNNING && vncCurrentFps > 0) {
            vncFpsHistory.add(vncCurrentFps.toFloat())
            while (vncFpsHistory.size > 120) {
                vncFpsHistory.removeAt(0)
            }
        }
    }

    if (!welcomeCompleted) {
        WelcomeScreen(
            hostSpecs = hostSpecs,
            preFlightStatus = preFlightStatus,
            onEnterStudio = { skipNext -> vmViewModel.enterMainStudio(skipNext) },
            onCreateFirstVm = { skipNext ->
                vmViewModel.enterMainStudio(skipNext)
                vmViewModel.selectTab(AppTab.MACHINES)
                openCreateVmFromSetup = true
            },
            onEnterToolsAndSettings = { skipNext ->
                vmViewModel.enterMainStudio(skipNext)
                vmViewModel.setToolsHubSection(0)
                vmViewModel.selectTab(AppTab.SETUP_ASSETS_LICENSES)
            }
        )
        return
    }

    val view = LocalView.current
    DisposableEffect(isImmersiveFullscreen, view) {
        val window = (context as? Activity)?.window
        if (window != null) {
            runCatching {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (isImmersiveFullscreen) {
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
        onDispose {
            val windowOnDispose = (context as? Activity)?.window
            if (windowOnDispose != null && isImmersiveFullscreen) {
                runCatching {
                    WindowCompat.getInsetsController(windowOnDispose, view).show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }

    // Request Android Sustained Performance Mode, Keep Screen On + ARR/120 Hz Display Refresh Rate while VM is active
    DisposableEffect(processState, vncTargetFps, arrSyncEnabled, keepScreenOnWhenVmActive, sustainedPerformanceMode, context) {
        val window = (context as? Activity)?.window
        val vmActive = processState == QemuProcessState.RUNNING || processState == QemuProcessState.STARTING
        if (window != null) {
            runCatching {
                if (vmActive && keepScreenOnWhenVmActive) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }
        if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                window.setSustainedPerformanceMode(vmActive && sustainedPerformanceMode)
            } catch (_: Throwable) {
            }
        }
        if (window != null && Build.VERSION.SDK_INT >= 35) {
            try {
                window.isFrameRatePowerSavingsBalanced = arrSyncEnabled && vncTargetFps in 1..119
            } catch (_: Throwable) {
            }
        }
        if (window != null) {
            try {
                val attrs = window.attributes
                val unlockedMode = vncTargetFps <= 0
                val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager
                val display = displayManager?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
                val curMode = display?.mode
                val sameResModes = if (display != null && curMode != null) {
                    display.supportedModes?.filter {
                        it.physicalWidth == curMode.physicalWidth &&
                            it.physicalHeight == curMode.physicalHeight
                    } ?: emptyList()
                } else {
                    emptyList()
                }
                val maxPanelHz = com.ruralerides.snapvm.engine.AdaptiveRefreshRateHelper
                    .resolveMaxPanelRefreshHz(sameResModes.map { it.refreshRate })
                    .toFloat()
                val desiredHz = if (unlockedMode) maxPanelHz else vncTargetFps.toFloat().coerceIn(30f, 240f)
                attrs.preferredRefreshRate = desiredHz
                val bestMode = sameResModes
                    .filter { it.refreshRate <= desiredHz + 1f }
                    .maxByOrNull { it.refreshRate }
                if (bestMode != null) {
                    attrs.preferredDisplayModeId = bestMode.modeId
                }
                window.attributes = attrs
            } catch (_: Throwable) {
            }
        }
        onDispose {
            if (window != null) {
                runCatching { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
            if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching { window.setSustainedPerformanceMode(false) }
            }
        }
    }

    var currentSafTarget by remember { mutableStateOf(SafPickerTarget.PRIMARY_IMAGE) }
    var mountTargetVm by remember { mutableStateOf<com.ruralerides.snapvm.data.VirtualMachineEntity?>(null) }
    var pendingPrimaryFile by remember { mutableStateOf<PickedSafFile?>(null) }
    var pendingDriverFile by remember { mutableStateOf<PickedSafFile?>(null) }
    var pendingCustomDriverFile by remember { mutableStateOf<PickedSafFile?>(null) }
    var globalDefaultCustomDriverVersion by remember { mutableStateOf(0) }
    val globalDefaultCustomDriverIso = remember(globalDefaultCustomDriverVersion) {
        vmViewModel.getGlobalDefaultCustomDriverIso()?.let { f ->
            PickedSafFile(
                uriString = f.absolutePath,
                displayName = f.name,
                sizeBytes = f.length(),
                format = "ISO"
            )
        }
    }
    var pendingBiosFile by remember { mutableStateOf<PickedSafFile?>(null) }
    var pendingKernelFile by remember { mutableStateOf<PickedSafFile?>(null) }
    var pendingInitrdFile by remember { mutableStateOf<PickedSafFile?>(null) }
    var pendingDtbFile by remember { mutableStateOf<PickedSafFile?>(null) }
    var pendingSharedFolder by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingWineTranslatorEngineId by remember { mutableStateOf<String?>(null) }
    var pendingWineWcpRuntime by remember {
        mutableStateOf(com.ruralerides.snapvm.engine.BionicWineRuntimeOption.VANILLA_WINE)
    }

    val wineTranslatorBinaryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val engineId = pendingWineTranslatorEngineId
        pendingWineTranslatorEngineId = null
        if (uri != null && engineId != null) {
            vmViewModel.importWineTranslatorBinary(engineId, uri)
        }
    }

    val wineWcpArchiveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val runtime = pendingWineWcpRuntime
        if (uri != null) {
            vmViewModel.importLocalWineWcpFromUri(uri, runtime)
        }
    }

    var pendingCustomDllTargetVm by remember { mutableStateOf<VirtualMachineEntity?>(null) }
    val customDllPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = pendingCustomDllTargetVm
            ?: wineContainers.firstOrNull { it.id == activeVmId }
            ?: wineContainers.firstOrNull { it.id == selectedWineVmId }
            ?: wineContainers.firstOrNull()
        pendingCustomDllTargetVm = null
        if (uri != null && target != null) {
            vmViewModel.importCustomDllFromUri(target, uri)
        }
    }

    val safPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            when (currentSafTarget) {
                SafPickerTarget.PRIMARY_IMAGE -> {
                    pendingPrimaryFile = vmViewModel.resolvePickedPrimaryImage(uri)
                }
                SafPickerTarget.DRIVER_ISO -> {
                    pendingDriverFile = vmViewModel.resolvePickedAuxiliaryFile(uri)
                }
                SafPickerTarget.CUSTOM_DRIVER_ISO -> {
                    vmViewModel.importCustomDriverIsoForSheet(uri, setAsVmvgaDefault = true) { picked ->
                        pendingCustomDriverFile = picked
                        globalDefaultCustomDriverVersion++
                    }
                }
                SafPickerTarget.UEFI_BIOS -> {
                    pendingBiosFile = vmViewModel.resolvePickedAuxiliaryFile(uri)
                }
                SafPickerTarget.HOTSWAP_ISO -> {
                    vmViewModel.hotSwapCdromIso(uri)
                }
                SafPickerTarget.KERNEL_FILE -> {
                    pendingKernelFile = vmViewModel.resolvePickedAuxiliaryFile(uri)
                }
                SafPickerTarget.INITRD_FILE -> {
                    pendingInitrdFile = vmViewModel.resolvePickedAuxiliaryFile(uri)
                }
                SafPickerTarget.DTB_FILE -> {
                    pendingDtbFile = vmViewModel.resolvePickedAuxiliaryFile(uri)
                }
                SafPickerTarget.MOUNT_VM_ISO -> {
                    val target = mountTargetVm
                        ?: virtualMachines.firstOrNull { it.id == activeVmId }
                        ?: virtualMachines.firstOrNull()
                    if (target != null) {
                        vmViewModel.mountIsoForVm(target, uri)
                    } else {
                        vmViewModel.hotSwapCdromIso(uri)
                    }
                    mountTargetVm = null
                }
                SafPickerTarget.MOUNT_VM_DRIVERS_ISO -> {
                    val target = mountTargetVm
                        ?: virtualMachines.firstOrNull { it.id == activeVmId }
                        ?: virtualMachines.firstOrNull()
                    vmViewModel.mountDriversIsoForVm(target, uri)
                    mountTargetVm = null
                }
                SafPickerTarget.MOUNT_VM_CUSTOM_DRIVER_ISO -> {
                    val target = mountTargetVm
                        ?: virtualMachines.firstOrNull { it.id == activeVmId }
                        ?: virtualMachines.firstOrNull()
                    vmViewModel.mountCustomDriverIsoForVm(target, uri, setAsVmvgaDefault = true)
                    globalDefaultCustomDriverVersion++
                    mountTargetVm = null
                }
                SafPickerTarget.MOUNT_VM_DISK -> {
                    val target = mountTargetVm
                        ?: virtualMachines.firstOrNull { it.id == activeVmId }
                        ?: virtualMachines.firstOrNull()
                    if (target != null) {
                        vmViewModel.mountDiskForVm(target, uri)
                    }
                    mountTargetVm = null
                }
                SafPickerTarget.IMPORT_VECTRAS_CVBI -> {
                    vmViewModel.importVectrasCvbi(uri)
                }
                SafPickerTarget.IMPORT_SNAPVM -> {
                    vmViewModel.importSnapVmPackage(uri)
                }
                SafPickerTarget.IMPORT_UTM_BUNDLE -> {
                    vmViewModel.importUtmBundle(uri)
                }
            }
        }
    }

    val sharedFolderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            pendingSharedFolder = vmViewModel.resolvePickedSharedFolder(treeUri)
        }
    }

    val diskTargetDirectoryPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            vmViewModel.resolvePickedDiskTargetDirectory(treeUri)
        }
    }

    val cloudConfigExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) vmViewModel.exportCloudConfigBackupToUri(uri)
    }

    val cloudConfigImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vmViewModel.importCloudConfigBackupFromUri(uri)
    }

    val realFirmwareRomKitExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) vmViewModel.exportRealFirmwareRomKitToUri(uri)
    }

    val customTurnipPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vmViewModel.importCustomTurnipDriver(uri)
    }

    val folderToIsoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) vmViewModel.buildIsoFromFolderTree(treeUri, "SNAPVM_DATA")
    }

    var pendingSafExportTarget by remember { mutableStateOf<Pair<com.ruralerides.snapvm.data.VirtualMachineEntity, Boolean>?>(null) }
    val snapVmExportSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val target = pendingSafExportTarget
        if (uri != null && target != null) {
            vmViewModel.exportVmConfigPackage(target.first, target.second, uri)
        }
        pendingSafExportTarget = null
    }

    var pendingUtmSafExportTarget by remember { mutableStateOf<Pair<com.ruralerides.snapvm.data.VirtualMachineEntity, Boolean>?>(null) }
    val utmExportSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val target = pendingUtmSafExportTarget
        if (uri != null && target != null) {
            vmViewModel.exportVmAsUtmBundle(target.first, target.second, uri)
        }
        pendingUtmSafExportTarget = null
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vmViewModel.onHostAppBackgroundChanged(false)
                Lifecycle.Event.ON_RESUME -> vmViewModel.ensureVncConnectedIfVmRunning()
                Lifecycle.Event.ON_STOP -> vmViewModel.onHostAppBackgroundChanged(true)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(context) {
        val screenOffReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                    vmViewModel.onHostScreenLockedOrCall()
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        val registered = runCatching {
            ContextCompat.registerReceiver(context, screenOffReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            true
        }.getOrDefault(false)
        onDispose {
            if (registered) {
                runCatching { context.unregisterReceiver(screenOffReceiver) }
            }
        }
    }

    var askedNotificationPermission by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(processState) {
        val vmStartingOrRunning = processState == QemuProcessState.STARTING || processState == QemuProcessState.RUNNING
        if (vmStartingOrRunning && !askedNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                askedNotificationPermission = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val vmActiveInBackground = processState == QemuProcessState.RUNNING ||
        processState == QemuProcessState.PAUSED ||
        processState == QemuProcessState.STARTING

    var snapOsThemeId by remember { mutableStateOf(com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN) }
    var snapOsPowerProfile by remember { mutableStateOf(com.ruralerides.snapvm.engine.SnapPerfPowerEngine.PowerProfile.BALANCED_DAILY) }
    var showSnapOsV2Hub by remember { mutableStateOf(false) }
    var linuxSettingsOpenTick by remember { mutableStateOf(0) }
    var setupInitialSectionOverride by remember { mutableStateOf(0) }
    var showSnapOsSpotlight by remember { mutableStateOf(false) }
    var showSnapOsHudPill by remember { mutableStateOf(false) }
    var showFirstRunLaneWizard by remember { mutableStateOf(false) }
    val firstRunScope = rememberCoroutineScope()

    LaunchedEffect(context) {
        val shouldShowWizard = kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { FirstRunLaneOnboardingStore.shouldShowFirstRunWizard(context) }.getOrDefault(false)
        }
        if (shouldShowWizard) {
            showFirstRunLaneWizard = true
        }
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { com.ruralerides.snapvm.engine.SnapApiBridgeServer.start(context) }
        }
    }
    DisposableEffect(context) {
        onDispose {
            runCatching { com.ruralerides.snapvm.engine.SnapApiBridgeServer.stop() }
            runCatching { com.ruralerides.snapvm.engine.SnapSyncAndSnapboxEngine.stopSnapDropServer() }
        }
    }

    var lastBackPressAtMs by remember { mutableStateOf(0L) }

    // Single persistent root BackHandler (always below child screen/dialog BackHandlers in LIFO order)
    BackHandler(enabled = true) {
        when {
            showFirstRunLaneWizard -> {
                showFirstRunLaneWizard = false
                firstRunScope.launch(Dispatchers.IO) {
                    runCatching { FirstRunLaneOnboardingStore.markCompleted(context, null) }
                }
            }
            showSnapOsSpotlight -> showSnapOsSpotlight = false
            showSnapCoreStudio -> vmViewModel.closeSnapCoreStudio()
            showCommandPalette -> showCommandPalette = false
            showAiAdvisorDialog -> showAiAdvisorDialog = false
            deepInspectorTargetVm != null -> deepInspectorTargetVm = null
            driversSheetVmId != null -> driversSheetVmId = null
            softwareSheetVmId != null -> softwareSheetVmId = null
            isImmersiveFullscreen -> vmViewModel.setImmersiveFullscreen(false)
            showSnapOsV2Hub -> {
                showSnapOsV2Hub = false
            }
            workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS && wineTab != WineWorkspaceTab.CONTAINERS -> {
                vmViewModel.selectWineTab(WineWorkspaceTab.CONTAINERS)
            }
            workspaceMode == SnapVmWorkspaceMode.VIRTUAL_MACHINES && selectedTab != AppTab.MACHINES -> {
                vmViewModel.selectTab(AppTab.MACHINES)
            }
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressAtMs <= 2000L) {
                    if (vmActiveInBackground) {
                        vmViewModel.notifyBackgroundRunning()
                        (context as? Activity)?.moveTaskToBack(true)
                    } else {
                        (context as? Activity)?.finish()
                    }
                } else {
                    lastBackPressAtMs = now
                    val msg = if (vmActiveInBackground) {
                        if (workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS) {
                            "Wine running — press Back again to minimize"
                        } else {
                            "VM running — press Back again to minimize"
                        }
                    } else {
                        "Press Back again to exit SnapVM Studio"
                    }
                    runCatching {
                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    val activeRunningEntity = virtualMachines.firstOrNull { it.id == activeVmId }
    val activeRunningIsWine = activeRunningEntity != null && (
        WineContainerConfigStore.isWineEnvironment(activeRunningEntity) ||
            activeRunningEntity.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
            activeRunningEntity.engineType == VirtualizationEngineType.BOX64_FEX
        )
    val activeVm = vmOnlyList.firstOrNull { it.id == activeVmId } ?: vmOnlyList.firstOrNull()

    val autoLinkedArm64Uefi = remember(managedAssets) {
        vmViewModel.getVerifiedAssetAsPickedFile(VmAssetId.ARM64_UEFI_FIRMWARE)
    }
    val autoLinkedX86Uefi = remember(managedAssets) {
        vmViewModel.getVerifiedAssetAsPickedFile(VmAssetId.X86_64_UEFI_FIRMWARE)
    }
    val autoLinkedSeaBios = remember(managedAssets) {
        vmViewModel.getVerifiedAssetAsPickedFile(VmAssetId.SEABIOS_FIRMWARE)
    }
    val autoLinkedVirtioWinIso = remember(managedAssets) {
        vmViewModel.getVerifiedAssetAsPickedFile(VmAssetId.VIRTIO_WIN_DRIVER_ISO)
    }

    val snapLinuxSessionState by SnapLinuxDesktopSessionManager.state.collectAsStateWithLifecycle()
    val snapLinuxScope = rememberCoroutineScope()
    val isSnapLinuxViewerActive = showSnapOsV2Hub && snapLinuxSessionState.isViewerOpen
    val topLevelViewer = SnapViewerNavigationRouter.resolveTopLevelViewer(
        showSnapOsV2Hub = showSnapOsV2Hub,
        snapLinuxViewerOpen = snapLinuxSessionState.isViewerOpen,
        snapLinuxFullscreen = snapLinuxSessionState.isFullscreen,
        workspaceMode = workspaceMode,
        selectedVmTab = selectedTab,
        wineTab = wineTab,
        isImmersiveFullscreen = isImmersiveFullscreen
    )

    val switchToSession: (SnapDisplayPortPool.ActiveSessionEntry) -> Unit = { entry ->
        when (entry.engine) {
            SnapDisplayPortPool.EngineKind.LINUX -> {
                vmViewModel.setImmersiveFullscreen(false)
                showSnapOsV2Hub = true
                SnapLinuxDesktopSessionManager.openViewer()
            }
            SnapDisplayPortPool.EngineKind.WINE -> {
                if (snapLinuxSessionState.isViewerOpen) {
                    SnapLinuxDesktopSessionManager.minimizeViewer()
                }
                showSnapOsV2Hub = false
                vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.WINE_CONTAINERS)
                vmViewModel.selectWineTab(WineWorkspaceTab.VIEWER)
                vmViewModel.setImmersiveFullscreen(true)
            }
            SnapDisplayPortPool.EngineKind.QEMU -> {
                if (snapLinuxSessionState.isViewerOpen) {
                    SnapLinuxDesktopSessionManager.minimizeViewer()
                }
                showSnapOsV2Hub = false
                vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.VIRTUAL_MACHINES)
                vmViewModel.selectTab(AppTab.DISPLAY_CONSOLE)
                vmViewModel.setImmersiveFullscreen(true)
            }
        }
    }

    // TRUE DEDICATED PURE FULLSCREEN VIEWERS (ZERO SHARED SURFACE OR CHROME):
    when (topLevelViewer) {
        SnapViewerNavigationRouter.TopLevelViewer.SNAPLINUX_X11_VIEWER -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .testTag("snaplinux_pure_fullscreen_root")
            ) {
                SnapLinuxX11DesktopViewer(
                    activeThemeId = snapOsThemeId,
                    activePowerProfile = snapOsPowerProfile,
                    showHudPill = false,
                    onOpenSpotlight = { showSnapOsSpotlight = true },
                    onCyclePowerProfile = {
                        val entries = com.ruralerides.snapvm.engine.SnapPerfPowerEngine.PowerProfile.entries
                        snapOsPowerProfile = entries[(entries.indexOf(snapOsPowerProfile) + 1) % entries.size]
                    },
                    onOpenShell = { SnapLinuxDesktopSessionManager.minimizeViewer() },
                    onMinimize = { SnapLinuxDesktopSessionManager.minimizeViewer() },
                    onEnterPipMode = onEnterPipMode,
                    onStopAndClose = {
                        snapLinuxScope.launch { SnapLinuxDesktopSessionManager.stopDesktop() }
                    }
                )
            }
            return
        }

        SnapViewerNavigationRouter.TopLevelViewer.QEMU_VM_VIEWER -> {
            val qemuVm = activeVm
            val qemuIdStr = qemuVm?.id?.toString() ?: "default"
            val qemuPort = SnapDisplayPortPool.currentQemuLease(qemuIdStr)?.tcpPort
                ?: SnapDisplayPortPool.QEMU_VNC_PORT_MIN
            SnapQemuVmViewer(
                vmId = qemuIdStr,
                vmName = qemuVm?.name ?: "QEMU Virtual Machine",
                vncPort = qemuPort,
                onSendCtrlAltDel = { vmViewModel.sendVncCtrlAltDel() },
                onSendAltTab = { vmViewModel.sendVncKeyWithModifiers(0xFF09, false, true, false, false) },
                onHotSwapIso = {
                    vmViewModel.setImmersiveFullscreen(false)
                    mountTargetVm = qemuVm
                    currentSafTarget = SafPickerTarget.MOUNT_VM_ISO
                    safPickerLauncher.launch(arrayOf("*/*"))
                },
                onHotSwapCustomDriverIso = {
                    vmViewModel.setImmersiveFullscreen(false)
                    mountTargetVm = qemuVm
                    currentSafTarget = SafPickerTarget.MOUNT_VM_CUSTOM_DRIVER_ISO
                    safPickerLauncher.launch(arrayOf("*/*"))
                },
                onSnapshotQcow2 = {
                    qemuVm?.let {
                        vmViewModel.createSnapshot(it.id, "quick_${System.currentTimeMillis() % 10000}", "Live viewer checkpoint")
                    }
                },
                onRestoreSnapshot = {
                    val latest = snapshots.firstOrNull { it.vmId == qemuVm?.id }
                    if (latest != null) vmViewModel.restoreSnapshot(latest)
                },
                onOpenQmpMonitor = { vmViewModel.setImmersiveFullscreen(false) },
                onAcpiShutdown = { vmViewModel.sendGuestAcpiPower(SnapAcpiPowerAction.GRACEFUL_SHUTDOWN) },
                onResetVm = { vmViewModel.resetActiveVmViaQmp() },
                onForceOff = {
                    vmViewModel.stopActiveVm(force = true)
                    vmViewModel.setImmersiveFullscreen(false)
                },
                onAskSnapAi = { _ ->
                    vmViewModel.setImmersiveFullscreen(false)
                    vmViewModel.selectTab(AppTab.ASSISTANT)
                },
                onSelectSession = switchToSession,
                getFramebufferSize = { vmViewModel.currentVncFramebufferSize() },
                onCapturedMouseMove = { cx, cy, mask -> vmViewModel.sendVncPointer(mask, cx, cy) },
                onCapturedMouseButton = { x11Btn, pressed, cx, cy, mask ->
                    when (x11Btn) {
                        1, 2, 3 -> vmViewModel.sendVncPointer(mask, cx, cy)
                        8 -> vmViewModel.sendVncKey(0x1008FF26, pressed) // XF86Back
                        9 -> vmViewModel.sendVncKey(0x1008FF27, pressed) // XF86Forward
                    }
                },
                onCapturedMouseScroll = { vSteps, hSteps, cx, cy ->
                    vmViewModel.sendVncScroll(vSteps, hSteps, cx, cy)
                },
                onReleaseAllCapturedButtons = { cx, cy ->
                    vmViewModel.sendVncPointer(0, cx, cy)
                },
                onBack = { vmViewModel.setImmersiveFullscreen(false) }
            ) {
                SnapVmDisplayTabHost(
                    vmViewModel = vmViewModel,
                    activeVm = qemuVm,
                    onEnterPipMode = onEnterPipMode,
                    onHotSwapIsoClick = {
                        vmViewModel.setImmersiveFullscreen(false)
                        mountTargetVm = qemuVm
                        currentSafTarget = SafPickerTarget.MOUNT_VM_ISO
                        safPickerLauncher.launch(arrayOf("*/*"))
                    },
                    onMountDriversIsoClick = {
                        vmViewModel.setImmersiveFullscreen(false)
                        qemuVm?.let { driversSheetVmId = it.id }
                    },
                    onMountCustomDriverIsoClick = {
                        vmViewModel.setImmersiveFullscreen(false)
                        mountTargetVm = qemuVm
                        currentSafTarget = SafPickerTarget.MOUNT_VM_CUSTOM_DRIVER_ISO
                        safPickerLauncher.launch(arrayOf("*/*"))
                    },
                    onEjectCustomDriverIsoClick = {
                        vmViewModel.ejectCustomDriverIsoForVm(qemuVm)
                    },
                    onOpenSoftwareCatalogClick = {
                        vmViewModel.setImmersiveFullscreen(false)
                        qemuVm?.let { softwareSheetVmId = it.id }
                    },
                    onMountDiskClick = {
                        vmViewModel.setImmersiveFullscreen(false)
                        mountTargetVm = qemuVm
                        currentSafTarget = SafPickerTarget.MOUNT_VM_DISK
                        safPickerLauncher.launch(arrayOf("*/*"))
                    },
                    onOpenDeepInspector = { vm ->
                        vmViewModel.setImmersiveFullscreen(false)
                        deepInspectorTargetVm = vm
                    }
                )
            }
            return
        }

        SnapViewerNavigationRouter.TopLevelViewer.WINE_DESKTOP_VIEWER -> {
            val focusedWine = wineContainers.firstOrNull { it.id == selectedWineVmId }
                ?: wineContainers.firstOrNull { it.id == activeVmId }
                ?: wineContainers.firstOrNull()
            val wineIdStr = focusedWine?.id?.toString() ?: "default"
            val wineDisplayNum = SnapDisplayPortPool.currentWineLease(wineIdStr)?.displayNumber
                ?: SnapDisplayPortPool.WINE_DISPLAY_MIN
            SnapWineDesktopViewer(
                prefixId = wineIdStr,
                prefixName = focusedWine?.name ?: "Wine / Proton Prefix",
                displayNumber = wineDisplayNum,
                onOpenStartMenu = {
                    vmViewModel.sendVncKeyWithModifiers(0xFFEB, false, false, false, true)
                },
                onRunExe = {
                    vmViewModel.setImmersiveFullscreen(false)
                    focusedWine?.let { softwareSheetVmId = it.id }
                },
                onRestartExplorer = {
                    focusedWine?.let { vmViewModel.restartWineExplorerDesktop(it) }
                },
                onToggleGamepad = { vmViewModel.toggleCursorMode() },
                onToggleKeyboard = { vmViewModel.setImmersiveFullscreen(false) },
                onToggleFpsHud = { vmViewModel.cycleVncTargetFps() },
                onOpenConfigure = {
                    vmViewModel.setImmersiveFullscreen(false)
                    vmViewModel.selectWineTab(WineWorkspaceTab.CONTAINERS)
                },
                onCleanShutdown = {
                    vmViewModel.stopActiveWineContainer(force = false)
                    vmViewModel.setImmersiveFullscreen(false)
                },
                onAskSnapAi = { _ ->
                    vmViewModel.setImmersiveFullscreen(false)
                    vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.VIRTUAL_MACHINES)
                    vmViewModel.selectTab(AppTab.ASSISTANT)
                },
                onSelectSession = switchToSession,
                onInjectKeySym = { sym, down -> vmViewModel.sendVncKey(sym, down) },
                onInjectMouseButton = { btn, down ->
                    val mask = if (down) (if (btn == 3) 4 else 1) else 0
                    vmViewModel.sendVncPointer(mask, -1, -1)
                },
                onMinimize = { vmViewModel.setImmersiveFullscreen(false) }
            ) {
                WineWorkspaceHost(
                    vmViewModel = vmViewModel,
                    wineTab = WineWorkspaceTab.VIEWER,
                    wineContainers = wineContainers,
                    nativeLibraryDir = preFlightStatus.nativeLibraryDir,
                    hostSpecs = hostSpecs,
                    isImmersiveFullscreen = true,
                    isAdvancedMode = isAdvancedMode,
                    isLandscapeWidescreen = isLandscapeWidescreen,
                    onToggleOrientation = {
                        val next = !isLandscapeWidescreen
                        isLandscapeWidescreen = next
                        hostActivity?.requestedOrientation = if (next) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    },
                    onEnterPipMode = onEnterPipMode,
                    onOpenSoftwareCatalog = { target ->
                        vmViewModel.setImmersiveFullscreen(false)
                        softwareSheetVmId = target.id
                    },
                    onImportTranslatorBinary = { engineId ->
                        pendingWineTranslatorEngineId = engineId
                        wineTranslatorBinaryLauncher.launch(arrayOf("*/*"))
                    },
                    onImportLocalWineWcp = { opt ->
                        pendingWineWcpRuntime = opt
                        wineWcpArchiveLauncher.launch(arrayOf("*/*"))
                    },
                    onImportCustomTurnip = { customTurnipPickerLauncher.launch(arrayOf("*/*")) },
                    onImportCustomDll = { targetVm ->
                        pendingCustomDllTargetVm = targetVm
                        customDllPickerLauncher.launch(arrayOf("*/*"))
                    },
                    onOpenAiAdvisor = {
                        vmViewModel.setImmersiveFullscreen(false)
                        showAiAdvisorDialog = true
                    },
                    onCaptureWineScreenshot = { bmp, label ->
                        vmViewModel.captureAndSavePngScreenshot(bmp, label)
                    }
                )
            }
            return
        }

        SnapViewerNavigationRouter.TopLevelViewer.NONE -> Unit
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isImmersiveFullscreen || isSnapLinuxViewerActive) Color.Black else MaterialTheme.colorScheme.background)
    ) {
        val isExpandedScreen = maxWidth >= 640.dp
        val isLandscapeViewport = maxWidth > maxHeight
        val effectiveFullscreenChrome = isImmersiveFullscreen || (isSnapLinuxViewerActive && isLandscapeViewport)

        Scaffold(
            containerColor = if (effectiveFullscreenChrome || isSnapLinuxViewerActive) Color.Black else MaterialTheme.colorScheme.background,
            contentWindowInsets = if (effectiveFullscreenChrome) WindowInsets(0, 0, 0, 0) else WindowInsets.safeDrawing,
            modifier = Modifier.fillMaxSize(),
            topBar = {
                val hideGlobalTopBarForWineViewer = workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS &&
                    wineTab == WineWorkspaceTab.VIEWER
                if (!effectiveFullscreenChrome && !hideGlobalTopBarForWineViewer && !isSnapLinuxViewerActive) {
                    val jumpToLive: (() -> Unit)? = when {
                        activeRunningIsWine && (workspaceMode != SnapVmWorkspaceMode.WINE_CONTAINERS || wineTab != WineWorkspaceTab.VIEWER) -> {
                            {
                                vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.WINE_CONTAINERS)
                                vmViewModel.selectWineTab(WineWorkspaceTab.VIEWER)
                            }
                        }
                        !activeRunningIsWine && (workspaceMode != SnapVmWorkspaceMode.VIRTUAL_MACHINES || selectedTab != AppTab.DISPLAY_CONSOLE) -> {
                            {
                                vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.VIRTUAL_MACHINES)
                                vmViewModel.selectTab(AppTab.DISPLAY_CONSOLE)
                            }
                        }
                        else -> null
                    }
                    SnapVmTopAppBar(
                        workspaceMode = workspaceMode,
                        vmCount = vmOnlyList.size,
                        wineCount = wineContainers.size,
                        onSelectWorkspaceMode = { mode ->
                            showSnapOsV2Hub = false
                            vmViewModel.setWorkspaceMode(mode)
                        },
                        showSnapOsV2Hub = showSnapOsV2Hub,
                        onOpenSnapOsV2Hub = { showSnapOsV2Hub = true },
                        processState = if (workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS) wineRuntimeState else processState,
                        activeEngineId = if (workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS) "WINE" else activeEngineId,
                        activePid = if (workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS) activeWinePid else activePid,
                        primaryAbi = hostSpecs.supportedAbis.firstOrNull() ?: "arm64-v8a",
                        onClearProcessError = {
                            if (workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS) {
                                vmViewModel.clearWineRuntimeError()
                            } else {
                                vmViewModel.clearProcessError()
                            }
                        },
                        bannerMessage = bannerMessage,
                        onDismissBanner = { vmViewModel.clearBanner() },
                        onOpenSettings = {
                            if (showSnapOsV2Hub) {
                                linuxSettingsOpenTick++
                            } else {
                                vmViewModel.openSettingsDirectly()
                            }
                        },
                        onOpenCommandPalette = { showCommandPalette = true },
                        onJumpToLiveDisplay = jumpToLive,
                        appUpdateState = appUpdateState,
                        showUpdateBanner = appUpdateState.updateAvailable &&
                            dismissedUpdateBannerTag != (appUpdateState.latestTag ?: "__dismissed__"),
                        onDismissUpdateBanner = { vmViewModel.dismissUpdateBanner() }
                    )
                }
            },
            bottomBar = {
                if (!isExpandedScreen && !effectiveFullscreenChrome && !showSnapOsV2Hub && !isSnapLinuxViewerActive) {
                    if (workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS) {
                        SnapVmWineBottomNavigation(
                            selectedTab = wineTab,
                            onSelectTab = { vmViewModel.selectWineTab(it) }
                        )
                    } else {
                        SnapVmBottomNavigation(
                            selectedTab = selectedTab,
                            onSelectTab = { vmViewModel.selectTab(it) }
                        )
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isExpandedScreen && !effectiveFullscreenChrome && !showSnapOsV2Hub && !isSnapLinuxViewerActive) {
                    if (workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS) {
                        SnapVmWineNavigationRail(
                            selectedTab = wineTab,
                            onSelectTab = { vmViewModel.selectWineTab(it) }
                        )
                    } else {
                        SnapVmNavigationRail(
                            selectedTab = selectedTab,
                            onSelectTab = { vmViewModel.selectTab(it) }
                        )
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    if (showSnapOsV2Hub) {
                        SnapOsUnifiedWorkspaceScreen(
                            activeThemeId = snapOsThemeId,
                            onSelectThemeId = { snapOsThemeId = it },
                            activePowerProfile = snapOsPowerProfile,
                            onSelectPowerProfile = { snapOsPowerProfile = it },
                            showHudPill = showSnapOsHudPill,
                            onToggleHudPill = { showSnapOsHudPill = !showSnapOsHudPill },
                            onOpenSpotlight = { showSnapOsSpotlight = true },
                            onRequestBackToMain = { showSnapOsV2Hub = false },
                            openLinuxSettingsSignal = linuxSettingsOpenTick,
                            onOpenVmWorkspace = { openIsoCatalog ->
                                showSnapOsV2Hub = false
                                vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.VIRTUAL_MACHINES)
                                if (openIsoCatalog) {
                                    setupInitialSectionOverride = 4
                                    vmViewModel.setToolsHubSection(3)
                                    vmViewModel.selectTab(AppTab.SETUP_ASSETS_LICENSES)
                                } else {
                                    setupInitialSectionOverride = 0
                                    vmViewModel.selectTab(AppTab.MACHINES)
                                }
                            },
                            onOpenWineWorkspace = {
                                showSnapOsV2Hub = false
                                vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.WINE_CONTAINERS)
                                vmViewModel.selectWineTab(WineWorkspaceTab.CONTAINERS)
                            }
                        )
                    } else if (workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS) {
                        WineWorkspaceHost(
                            vmViewModel = vmViewModel,
                            wineTab = wineTab,
                            wineContainers = wineContainers,
                            nativeLibraryDir = preFlightStatus.nativeLibraryDir,
                            hostSpecs = hostSpecs,
                            isImmersiveFullscreen = isImmersiveFullscreen,
                            isAdvancedMode = isAdvancedMode,
                            isLandscapeWidescreen = isLandscapeWidescreen,
                            onToggleOrientation = {
                                val next = !isLandscapeWidescreen
                                isLandscapeWidescreen = next
                                hostActivity?.requestedOrientation = if (next) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            },
                            onEnterPipMode = onEnterPipMode,
                            onOpenSoftwareCatalog = { target -> softwareSheetVmId = target.id },
                            onImportTranslatorBinary = { engineId ->
                                pendingWineTranslatorEngineId = engineId
                                wineTranslatorBinaryLauncher.launch(arrayOf("*/*"))
                            },
                            onImportLocalWineWcp = { opt ->
                                pendingWineWcpRuntime = opt
                                wineWcpArchiveLauncher.launch(arrayOf("*/*"))
                            },
                            onImportCustomTurnip = { customTurnipPickerLauncher.launch(arrayOf("*/*")) },
                            onImportCustomDll = { targetVm ->
                                pendingCustomDllTargetVm = targetVm
                                customDllPickerLauncher.launch(arrayOf("*/*"))
                            },
                            onOpenAiAdvisor = { showAiAdvisorDialog = true },
                            onCaptureWineScreenshot = { bmp, label ->
                                vmViewModel.captureAndSavePngScreenshot(bmp, label)
                            }
                        )
                    } else {
                    when (selectedTab) {
                        AppTab.MACHINES -> {
                            MachinesScreen(
                                virtualMachines = vmOnlyList,
                                preFlightStatus = preFlightStatus,
                                hostSpecs = hostSpecs,
                                processState = processState,
                                activeVmId = activeVmId,
                                activePid = activePid,
                                lastError = lastError,
                                osTheme = osTheme,
                                onSelectOsTheme = { vmViewModel.setOsTheme(it) },
                                createdLocalDisks = createdLocalDisks,
                                diskTargetDirectoryName = diskTargetDirectoryName,
                                onPickDiskTargetDirectoryClick = {
                                    diskTargetDirectoryPickerLauncher.launch(null)
                                },
                                onResetDiskTargetDirectoryClick = {
                                    vmViewModel.resetDiskTargetDirectoryToInternal()
                                },
                                onCreateInlineVirtualDisk = { name, fmt, sizeGb, clusterKb, prealloc, lazyRef ->
                                    vmViewModel.createNewVirtualDisk(
                                        name = name,
                                        format = fmt,
                                        sizeGb = sizeGb,
                                        clusterSizeKb = clusterKb,
                                        preallocation = prealloc,
                                        lazyRefcounts = lazyRef
                                    ) { createdPickedFile ->
                                        pendingPrimaryFile = createdPickedFile
                                    }
                                },
                                onSelectExistingCreatedDisk = { diskInfo ->
                                    pendingPrimaryFile = vmViewModel.diskInfoToPickedSafFile(diskInfo)
                                },
                                pendingPrimaryFile = pendingPrimaryFile,
                                pendingDriverFile = pendingDriverFile,
                                pendingCustomDriverFile = pendingCustomDriverFile,
                                pendingBiosFile = pendingBiosFile,
                                pendingKernelFile = pendingKernelFile,
                                pendingInitrdFile = pendingInitrdFile,
                                pendingDtbFile = pendingDtbFile,
                                pendingSharedFolder = pendingSharedFolder,
                                autoLinkedArm64Uefi = autoLinkedArm64Uefi,
                                autoLinkedX86Uefi = autoLinkedX86Uefi,
                                autoLinkedSeaBios = autoLinkedSeaBios,
                                autoLinkedVirtioWinIso = autoLinkedVirtioWinIso,
                                globalDefaultCustomDriverIso = globalDefaultCustomDriverIso,
                                onClearCustomDriverIso = { pendingCustomDriverFile = null },
                                onClearGlobalCustomDriverDefault = {
                                    vmViewModel.clearGlobalDefaultCustomDriverIso()
                                    globalDefaultCustomDriverVersion++
                                },
                                onLaunchSafPicker = { target ->
                                    currentSafTarget = target
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onLaunchSharedFolderPicker = {
                                    sharedFolderPickerLauncher.launch(null)
                                },
                                onClearPendingFiles = {
                                    pendingPrimaryFile = null
                                    pendingDriverFile = null
                                    pendingCustomDriverFile = null
                                    pendingBiosFile = null
                                    pendingKernelFile = null
                                    pendingInitrdFile = null
                                    pendingDtbFile = null
                                    pendingSharedFolder = null
                                },
                                onRefreshPreFlight = { vmViewModel.refreshPreFlight() },
                                onOpenSetupAndAssets = {
                                    vmViewModel.selectTab(AppTab.SETUP_ASSETS_LICENSES)
                                },
                                onCreateRealWindowsVm = { gen ->
                                    vmViewModel.createRealWindowsVm(gen)
                                },
                                onCreateHardenedBundlePreset = { preset ->
                                    vmViewModel.createVmFromHardenedPreset(preset)
                                },
                                onExportRealFirmwareRomKit = {
                                    realFirmwareRomKitExportLauncher.launch("SnapUEFI_SnapBIOS_EDK2_RomKit.zip")
                                },
                                onCreateVm = { req ->
                                    vmViewModel.createVm(
                                        name = req.name,
                                        osFamily = req.osFamily,
                                        engineType = req.engineType,
                                        architecture = req.architecture,
                                        cpuCores = req.cores,
                                        ramLimitMb = req.ramMb,
                                        primaryImage = req.primaryImage,
                                        driverIso = req.driverIso,
                                        uefiBios = req.uefiBios,
                                        useKvm = req.useKvm,
                                        displayBackend = req.displayBackend,
                                        displayPort = req.displayPort,
                                        targetGuestRefreshRateHz = req.targetGuestRefreshRateHz,
                                        virglOpenGlEs = req.virglOpenGlEs,
                                        turnipZinkEnabled = req.turnipZinkEnabled,
                                        vGpuEnabled = req.vGpuEnabled,
                                        gpuAccelMode = req.gpuAccelMode,
                                        vulkanIcdMode = req.vulkanIcdMode,
                                        displayResolution = req.displayResolution,
                                        audioBackend = req.audioBackend,
                                        audioDevice = req.audioDevice,
                                        ethernetEnabled = req.ethernetEnabled,
                                        portForwardRules = req.portForwardRules,
                                        sharedFolderUri = req.sharedFolderUri,
                                        sharedFolderName = req.sharedFolderName,
                                        sharedFolderMode = req.sharedFolderMode,
                                        bootloaderMode = req.bootloaderMode,
                                        bootOrder = req.bootOrder,
                                        bootMenuEnabled = req.bootMenuEnabled,
                                        biosFirmwareOption = req.biosFirmwareOption,
                                        kernelFile = req.kernelFile,
                                        initrdFile = req.initrdFile,
                                        dtbFile = req.dtbFile,
                                        kernelCmdline = req.kernelCmdline,
                                        performancePreset = req.performancePreset,
                                        tcgTbSizeMb = req.tcgTbSizeMb,
                                        diskCacheMode = req.diskCacheMode,
                                        diskAioMode = req.diskAioMode,
                                        ioThreadEnabled = req.ioThreadEnabled,
                                        virtioMultiQueue = req.virtioMultiQueue,
                                        virtioRngEnabled = req.virtioRngEnabled,
                                        virtioBalloonEnabled = req.virtioBalloonEnabled,
                                        usbXhciEnabled = req.usbXhciEnabled,
                                        guestAgentEnabled = req.guestAgentEnabled,
                                        virtioInputEnabled = req.virtioInputEnabled,
                                        gicVersion = req.gicVersion,
                                        rtcHostClock = req.rtcHostClock,
                                        pinPerformanceCores = req.pinPerformanceCores,
                                        fastTrimDiscard = req.fastTrimDiscard,
                                        ramPreallocEnabled = req.ramPreallocEnabled,
                                        noHpetOnX86 = req.noHpetOnX86,
                                        hyperVEnlightenments = req.hyperVEnlightenments,
                                        cpuExtraFlags = req.cpuExtraFlags,
                                        vgaCard = req.vgaCard,
                                        vramMb = req.vramMb,
                                        enable3dAcceleration = req.enable3dAcceleration,
                                        nicModel = req.nicModel,
                                        storageController = req.storageController,
                                        usbController = req.usbController,
                                        hidDeviceMode = req.hidDeviceMode,
                                        cpuModel = req.cpuModel,
                                        nativeSpeedMode = req.nativeSpeedMode,
                                        tpm2Enabled = req.tpm2Enabled,
                                        l2CacheSizeMb = req.l2CacheSizeMb,
                                        displayRenderScale = req.displayRenderScale,
                                        useUnixSocketVnc = req.useUnixSocketVnc,
                                        autoWarmResumeEnabled = req.autoWarmResumeEnabled,
                                        micPassthroughEnabled = req.micPassthroughEnabled,
                                        dxvkHudEnabled = req.dxvkHudEnabled,
                                        fexTsoMode = req.fexTsoMode,
                                        wineEsyncEnabled = req.wineEsyncEnabled,
                                        dexDisplayWidth = req.dexDisplayWidth,
                                        dexDisplayHeight = req.dexDisplayHeight,
                                        externalControllerMode = req.externalControllerMode,
                                        fastRdpMode = req.fastRdpMode,
                                        headlessNoVnc = req.headlessNoVnc,
                                        legacyXpAcpiMode = req.legacyXpAcpiMode,
                                        disableAcpi = req.disableAcpi,
                                        unattendedIsoPath = req.unattendedIsoPath,
                                        customDriverIso = req.customDriverIso,
                                        rememberCustomDriverDefault = req.rememberCustomDriverDefault,
                                        highPriorityEmulation = req.highPriorityEmulation,
                                        preLaunchRamBoostEnabled = req.preLaunchRamBoostEnabled,
                                        customCliFlags = req.customCliFlags,
                                        launchImmediately = req.launchNow
                                    )
                                    globalDefaultCustomDriverVersion++
                                },
                                onUpdateVm = { vmViewModel.updateVm(it) },
                                onCloneVm = { vmViewModel.cloneVm(it) },
                                onNativeSpeedBoost = { vmViewModel.applyNativeSpeedBoost(it) },
                                onAutoOptimizeVm = { vmViewModel.autoOptimizeVm(it) },
                                onApplyPerformanceTier = { vm, tier -> vmViewModel.applyVmPerformanceTier(vm, tier) },
                                onExportSnapVmConfig = { vmViewModel.exportVmConfigPackage(it) },
                                onImportSnapVmClick = {
                                    currentSafTarget = SafPickerTarget.IMPORT_SNAPVM
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onImportUtmClick = {
                                    currentSafTarget = SafPickerTarget.IMPORT_UTM_BUNDLE
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onEnableAero3d = { vmViewModel.enableAero3dAccelerator(it) },
                                onLaunchVm = { vmViewModel.launchVm(it) },
                                onQuickResumeSnapshot = { vmViewModel.resumeVmFromQuickSnapshot(it) },
                                onPauseVm = { vmViewModel.pauseActiveVmViaQmp() },
                                onResumeVm = { vmViewModel.resumeActiveVmViaQmp() },
                                onStopActiveVm = { vmViewModel.stopActiveVm() },
                                onForceStopActiveVm = { vmViewModel.stopActiveVm(force = true) },
                                onResetVmNvram = { vmViewModel.resetVmNvram(it) },
                                onDeleteVmEntity = { vmViewModel.deleteVm(it) },
                                onBuildCliPreview = { vmViewModel.buildCliPreview(it) },
                                onMountIsoForVm = { target ->
                                    mountTargetVm = target
                                    currentSafTarget = SafPickerTarget.MOUNT_VM_ISO
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onMountDriversIsoForVm = { target ->
                                    driversSheetVmId = target.id
                                },
                                onOpenSoftwareCatalogForVm = { target ->
                                    softwareSheetVmId = target.id
                                },
                                onMountVirtioDriversForVm = { target ->
                                    vmViewModel.mountVirtioDriversIsoForVm(target)
                                },
                                onMountCustomDriverIsoForVm = { target ->
                                    mountTargetVm = target
                                    currentSafTarget = SafPickerTarget.MOUNT_VM_CUSTOM_DRIVER_ISO
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onEjectCustomDriverIsoForVm = { target ->
                                    vmViewModel.ejectCustomDriverIsoForVm(target)
                                },
                                onAttachVirtioDriversIso = {
                                    vmViewModel.mountVirtioDriversIsoForVm(
                                        vm = null,
                                        onPickedForSheet = { picked ->
                                            pendingDriverFile = picked
                                        }
                                    )
                                },
                                onEjectIsoForVm = { target ->
                                    vmViewModel.ejectIsoForVm(target)
                                },
                                onMountDiskForVm = { target ->
                                    mountTargetVm = target
                                    currentSafTarget = SafPickerTarget.MOUNT_VM_DISK
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onMountLocalDiskForVm = { target, disk ->
                                    vmViewModel.mountLocalDiskForVm(target, disk)
                                },
                                cvbiImportProgress = cvbiImportProgress,
                                onImportCvbiClick = {
                                    currentSafTarget = SafPickerTarget.IMPORT_VECTRAS_CVBI
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onDismissCvbiStatus = {
                                    vmViewModel.dismissCvbiImportStatus()
                                },
                                managedAssets = managedAssets,
                                onUpdateAssetUrlOrHash = { id, url, sha ->
                                    vmViewModel.updateAssetUrlOrExpectedSha(id, url, sha)
                                },
                                onDownloadAsset = { id ->
                                    vmViewModel.downloadVmAsset(id)
                                },
                                onCancelAssetDownload = { id ->
                                    vmViewModel.cancelVmAssetDownload(id)
                                },
                                onDeleteAsset = { id ->
                                    vmViewModel.deleteVmAsset(id)
                                },
                                onCreateVmFromAsset = { id, launch ->
                                    vmViewModel.createQuickVmFromDownloadedAsset(id, launch)
                                },
                                onCreateBuiltInMicrodroidVm = { launch ->
                                    vmViewModel.createBuiltInProtectedMicrodroidVm(launch)
                                },
                                onDownloadAndAutoConfigureWine = { envType ->
                                    vmViewModel.downloadAndAutoConfigureWine(envType, launchWhenReady = false)
                                },
                                vmSoftwareStates = vmSoftwareStates,
                                onRefreshSoftwareForVm = { vmId -> vmViewModel.refreshSoftwareForVm(vmId) },
                                onDownloadWineSoftware = { targetVm, pkg ->
                                    vmViewModel.downloadAndAutoPackageVmSoftware(targetVm, pkg)
                                },
                                onDownloadWineStarterPack = { targetVm, envType ->
                                    vmViewModel.downloadOnDemandWineSoftwarePack(targetVm, envType)
                                },
                                onCreateWineEnvironment = { cfg, entity, launchNow ->
                                    vmViewModel.createWineEnvironment(cfg, entity, launchNow)
                                },
                                openCreateVmRequested = openCreateVmFromSetup,
                                onConsumeOpenCreateVmRequest = { openCreateVmFromSetup = false },
                                vmRuntimeErrors = vmRuntimeErrors,
                                onClearVmRuntimeErrors = { vmId -> vmViewModel.clearVmRuntimeErrors(vmId) },
                                onCopyCrashReport = { vmViewModel.copyCrashLogsToClipboard(context) },
                                onOpenDisplayTab = { vmViewModel.selectTab(AppTab.DISPLAY_CONSOLE) },
                                onLaunchVmOptions = { vm, bypassWarm, sandbox ->
                                    vmViewModel.launchVm(
                                        vm = vm,
                                        bypassWarmBoot = bypassWarm,
                                        sandboxSnapshotMode = sandbox
                                    )
                                },
                                onSafe2dLaunch = { vm ->
                                    vmViewModel.launchVm(
                                        vm = vm,
                                        bypassWarmBoot = true,
                                        safe2dBoot = true
                                    )
                                },
                                onClearWarmBootTag = { vm -> vmViewModel.clearWarmBootTag(vm) },
                                onCloneVmMode = { vm, linked -> vmViewModel.cloneVm(vm, linkedClone = linked) },
                                onPinShortcut = { vm -> vmViewModel.pinVmShortcutToHome(context, vm) },
                                onConvertVmDisk = { vm, targetFmt -> vmViewModel.convertVmDiskAndAttach(vm, targetFmt) },
                                onResizeLocalDisk = { path, addGb -> vmViewModel.resizeLocalDisk(path, addGb) },
                                onCompactLocalDisk = { path -> vmViewModel.compactLocalQcow2Disk(path) },
                                onCheckLocalDisk = { path -> vmViewModel.checkLocalDisk(path) },
                                onRepairLocalDisk = { path -> vmViewModel.repairLocalQcow2Disk(path) },
                                diskOperationProgress = diskOperationProgress,
                                onCancelDiskOperation = { vmViewModel.cancelActiveDiskOperation() },
                                onDismissDiskOperation = { vmViewModel.dismissDiskOperationProgress() },
                                snapshots = snapshots,
                                onToggleAutoCheckpoint = { vm, enabled ->
                                    vmViewModel.updateVm(vm.copy(autoCheckpointOnBoot = enabled))
                                },
                                onCreateSnapshotForVm = { vmId, tag, desc ->
                                    vmViewModel.createSnapshot(vmId, tag, desc)
                                },
                                onRestoreSnapshot = { snap -> vmViewModel.restoreSnapshot(snap) },
                                onDeleteSnapshot = { snap -> vmViewModel.deleteSnapshot(snap) },
                                onExportSnapVmToDownloads = { vm, includeDisk ->
                                    vmViewModel.exportVmConfigPackage(vm, includeDiskImage = includeDisk)
                                },
                                onExportSnapVmPickSaf = { vm, includeDisk ->
                                    pendingSafExportTarget = vm to includeDisk
                                    val safeName = vm.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                    snapVmExportSafLauncher.launch("${safeName}.snapvm")
                                },
                                onExportUtmToDownloads = { vm, includeDisk ->
                                    vmViewModel.exportVmAsUtmBundle(vm, includeDiskImage = includeDisk)
                                },
                                onExportUtmPickSaf = { vm, includeDisk ->
                                    pendingUtmSafExportTarget = vm to includeDisk
                                    val safeFileName = com.ruralerides.snapvm.engine.UtmBundleCodec.sanitizeExportZipFileName(vm.name)
                                    utmExportSafLauncher.launch(safeFileName)
                                },
                                onLaunchVmInSlot2 = { vm -> vmViewModel.launchVmInSecondSlot(vm) },
                                onLaunchVmWithLuksPassphrase = { vm, pass ->
                                    vmViewModel.launchVm(vm = vm, luksPassphrase = pass)
                                },
                                onAuthenticateBiometric = onAuthenticateBiometric,
                                onToggleWidgetPin = { vm -> vmViewModel.toggleVmWidgetPin(vm) },
                                onPauseAssetDownload = { id -> vmViewModel.pauseVmAssetDownload(id) },
                                onGenerateWindowsUnattendedIso = { cfg, onDone ->
                                    val targetId = activeVm?.id ?: 0
                                    vmViewModel.generateWindowsUnattendedIso(targetId, cfg, onDone)
                                },
                                onGenerateLinuxCloudInitIso = { cfg, onDone ->
                                    val targetId = activeVm?.id ?: 0
                                    vmViewModel.generateLinuxCloudInitIso(targetId, cfg, onDone)
                                },
                                onResetUefiNvram = { vmId ->
                                    virtualMachines.firstOrNull { it.id == vmId }?.let { vmViewModel.resetVmNvram(it) }
                                },
                                onRecommendHardware = { osFam, arch ->
                                    val rec = vmViewModel.recommendHardwareForHost(osFam, arch)
                                    Triple(rec.cpuCores, rec.ramLimitMb, rec.summaryLine)
                                },
                                onOpenAiAdvisor = { showAiAdvisorDialog = true },
                                onOptimizeAllVms = { vmViewModel.autoOptimizeAllVms() },
                                onCleanSockets = { vmViewModel.cleanOrphanedSocketsAndLocks() },
                                onOpenVmInspector = { vm -> deepInspectorTargetVm = vm }
                            )
                        }

                        AppTab.DISKS_SNAPSHOTS -> {
                            DisksAndSnapshotsScreen(
                                virtualMachines = vmOnlyList,
                                snapshots = snapshots,
                                createdLocalDisks = createdLocalDisks,
                                inspectedSafDisks = inspectedSafDisks,
                                diskTargetDirectoryName = diskTargetDirectoryName,
                                onPickDiskTargetDirectoryClick = {
                                    diskTargetDirectoryPickerLauncher.launch(null)
                                },
                                onResetDiskTargetDirectoryClick = {
                                    vmViewModel.resetDiskTargetDirectoryToInternal()
                                },
                                onCreateVirtualDisk = { name, fmt, sizeGb, clusterKb, prealloc, lazyRef, encryptedLuks, luksPassphrase ->
                                    vmViewModel.createNewVirtualDisk(
                                        name = name,
                                        format = fmt,
                                        sizeGb = sizeGb,
                                        clusterSizeKb = clusterKb,
                                        preallocation = prealloc,
                                        lazyRefcounts = lazyRef,
                                        encryptedLuks = encryptedLuks,
                                        luksPassphrase = luksPassphrase.takeIf { it.isNotBlank() }
                                    )
                                },
                                onLinkedCloneLocalDisk = { basePath ->
                                    val baseFileName = java.io.File(basePath).nameWithoutExtension
                                    vmViewModel.createLinkedCloneLocalDisk(basePath, "${baseFileName}_linked_${System.currentTimeMillis() % 10000}")
                                },
                                onDeleteLocalDisk = { path ->
                                    vmViewModel.deleteLocalVirtualDisk(path)
                                },
                                onResizeLocalDisk = { path, addGb ->
                                    vmViewModel.resizeLocalDisk(path, addGb)
                                },
                                onConvertLocalDisk = { path, targetFmt ->
                                    vmViewModel.convertLocalDisk(path, targetFmt)
                                },
                                onCheckLocalDisk = { path ->
                                    vmViewModel.checkLocalDisk(path)
                                },
                                onCompactLocalDisk = { path ->
                                    vmViewModel.compactLocalQcow2Disk(path)
                                },
                                onRepairLocalDisk = { path ->
                                    vmViewModel.repairLocalQcow2Disk(path)
                                },
                                diskOperationProgress = diskOperationProgress,
                                onCancelDiskOperation = { vmViewModel.cancelActiveDiskOperation() },
                                onDismissDiskOperation = { vmViewModel.dismissDiskOperationProgress() },
                                onInspectSafDiskClick = {
                                    currentSafTarget = SafPickerTarget.PRIMARY_IMAGE
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onHotSwapIsoClick = {
                                    currentSafTarget = SafPickerTarget.HOTSWAP_ISO
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onCreateSnapshot = { vmId, tag, desc ->
                                    vmViewModel.createSnapshot(vmId, tag, desc)
                                },
                                onRestoreSnapshot = { snap ->
                                    vmViewModel.restoreSnapshot(snap)
                                },
                                onDeleteSnapshot = { snap ->
                                    vmViewModel.deleteSnapshot(snap)
                                }
                            )
                        }

                        AppTab.TELEMETRY -> {
                            TelemetryDashboardScreen(
                                activeVm = activeVm,
                                processState = processState,
                                telemetry = processTelemetry,
                                hostSpecs = hostSpecs,
                                showNetworkStatus = showNetworkStatus,
                                onToggleShowNetworkStatus = { vmViewModel.toggleNetworkStatus(it) },
                                thermalThrottleStatus = thermalThrottleStatus,
                                vncFpsHistory = vncFpsHistory.toList(),
                                thermalThresholdC = thermalThresholdC,
                                onUpdateThermalThresholdC = { vmViewModel.setThermalThresholdC(it) }
                            )
                        }

                        AppTab.DISPLAY_CONSOLE -> {
                            SnapVmDisplayTabHost(
                                vmViewModel = vmViewModel,
                                activeVm = activeVm,
                                onEnterPipMode = onEnterPipMode,
                                onHotSwapIsoClick = {
                                    mountTargetVm = activeVm
                                    currentSafTarget = SafPickerTarget.MOUNT_VM_ISO
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onMountDriversIsoClick = {
                                    activeVm?.let { driversSheetVmId = it.id } ?: run {
                                        mountTargetVm = activeVm
                                        currentSafTarget = SafPickerTarget.MOUNT_VM_DRIVERS_ISO
                                        safPickerLauncher.launch(arrayOf("*/*"))
                                    }
                                },
                                onMountCustomDriverIsoClick = {
                                    mountTargetVm = activeVm
                                    currentSafTarget = SafPickerTarget.MOUNT_VM_CUSTOM_DRIVER_ISO
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onEjectCustomDriverIsoClick = {
                                    vmViewModel.ejectCustomDriverIsoForVm(activeVm)
                                },
                                onOpenSoftwareCatalogClick = {
                                    activeVm?.let { softwareSheetVmId = it.id }
                                },
                                onMountDiskClick = {
                                    mountTargetVm = activeVm
                                    currentSafTarget = SafPickerTarget.MOUNT_VM_DISK
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onOpenDeepInspector = { vm -> deepInspectorTargetVm = vm }
                            )
                        }

                        AppTab.ASSISTANT -> {
                            SmartAssistantTabHost(vmViewModel = vmViewModel)
                        }

                        AppTab.SETUP_ASSETS_LICENSES -> {
                            SnapVmToolsTabHost(
                                vmViewModel = vmViewModel,
                                onPickDiskTargetDirectoryClick = {
                                    diskTargetDirectoryPickerLauncher.launch(null)
                                },
                                onImportCvbiClick = {
                                    currentSafTarget = SafPickerTarget.IMPORT_VECTRAS_CVBI
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onImportUtmClick = {
                                    currentSafTarget = SafPickerTarget.IMPORT_UTM_BUNDLE
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onCreateVmClick = {
                                    vmViewModel.selectTab(AppTab.MACHINES)
                                    openCreateVmFromSetup = true
                                },
                                onImportCustomTurnip = {
                                    customTurnipPickerLauncher.launch(arrayOf("application/zip", "*/*"))
                                },
                                onImportSnapVmClick = {
                                    currentSafTarget = SafPickerTarget.IMPORT_SNAPVM
                                    safPickerLauncher.launch(arrayOf("*/*"))
                                },
                                onExportCloudConfigBackupClick = {
                                    cloudConfigExportLauncher.launch("snapvm_cloud_backup.json")
                                },
                                onImportCloudConfigBackupClick = {
                                    cloudConfigImportLauncher.launch(arrayOf("application/json", "*/*"))
                                },
                                onBuildFolderToIsoClick = {
                                    folderToIsoPickerLauncher.launch(null)
                                },
                                setupInitialSection = setupInitialSectionOverride
                            )
                        }
                    }
                    }
                }
            }
        }

        val driversVm = driversSheetVmId?.let { id -> virtualMachines.firstOrNull { it.id == id } }
        if (driversVm != null) {
            VmDriversBottomSheet(
                vm = driversVm,
                recommendedIds = remember(driversVm) { vmViewModel.getRecommendedDriverIdsForVm(driversVm) },
                driverStates = vmDriverStates,
                packagedIsoInfo = vmPackagedDriverIsos[driversVm.id],
                isPackagingIso = vmIsPackagingDriverIso[driversVm.id] == true,
                onRefreshVmDrivers = { vmId -> vmViewModel.refreshDriversForVm(vmId) },
                onDownloadAndAutoPackage = { vm, drvId -> vmViewModel.downloadAndAutoPackageVmDriver(vm, drvId) },
                onCancelDownload = { vmId, drvId -> vmViewModel.cancelVmDriverDownload(vmId, drvId) },
                onRepackageAndMountIso = { vm -> vmViewModel.repackageAndMountVmDriverIso(vm) },
                onDownloadCustomUrl = { vm, url -> vmViewModel.downloadCustomDriverUrlForVm(vm, url) },
                onQuickSwitchGpu = { vm, gpu -> vmViewModel.quickSwitchVmGpu(vm, gpu) },
                onImportLocalIsoClick = { target ->
                    driversSheetVmId = null
                    mountTargetVm = target
                    currentSafTarget = SafPickerTarget.MOUNT_VM_DRIVERS_ISO
                    safPickerLauncher.launch(arrayOf("*/*"))
                },
                onDismiss = { driversSheetVmId = null }
            )
        }

        val softwareVm = softwareSheetVmId?.let { id -> virtualMachines.firstOrNull { it.id == id } }
        if (softwareVm != null) {
            VmSoftwareBottomSheet(
                vm = softwareVm,
                recommendedIds = remember(softwareVm) { vmViewModel.getRecommendedSoftwareIdsForVm(softwareVm) },
                softwareStates = vmSoftwareStates,
                packagedIsoInfo = vmPackagedSoftwareIsos[softwareVm.id],
                isPackagingIso = vmIsPackagingSoftwareIso[softwareVm.id] == true,
                onRefreshVmSoftware = { vmId -> vmViewModel.refreshSoftwareForVm(vmId) },
                onDownloadAndAutoPackage = { vm, appId -> vmViewModel.downloadAndAutoPackageVmSoftware(vm, appId) },
                onCancelDownload = { vmId, appId -> vmViewModel.cancelVmSoftwareDownload(vmId, appId) },
                onDeleteSoftware = { vmId, appId -> vmViewModel.deleteVmSoftwarePackage(vmId, appId) },
                onClearCache = { vmId -> vmViewModel.clearVmSoftwareCache(vmId) },
                onRepackageAndMountIso = { vm -> vmViewModel.repackageAndMountVmSoftwareIso(vm) },
                onDownloadCustomUrl = { vm, url -> vmViewModel.downloadCustomSoftwareUrlForVm(vm, url) },
                onSyncAllToWine = { vm -> vmViewModel.syncAllCatalogToWineContainer(vm) },
                onRunInWine = { vm, fileName ->
                    softwareSheetVmId = null
                    vmViewModel.runCatalogInstallerInWine(vm, fileName)
                },
                isAdvancedMode = isAdvancedMode,
                nativeLibraryDir = preFlightStatus.nativeLibraryDir,
                onRunBrowserFixAll = { targetVm -> vmViewModel.runBrowserReadinessFixAll(targetVm) },
                onInstallWebCodecs = { vmViewModel.installWebVideoCodecs() },
                onDismiss = { softwareSheetVmId = null }
            )
        }

        if (showSnapCoreStudio) {
            SnapUefiStudioSheet(
                viewModel = vmViewModel,
                onDismiss = { vmViewModel.closeSnapCoreStudio() }
            )
        }

        if (showSnapOsSpotlight) {
            SnapSpotlightOverlay(
                themeId = snapOsThemeId,
                onDismiss = { showSnapOsSpotlight = false },
                onExecuteResult = { msg ->
                    runCatching {
                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }

        if (showSnapOsHudPill && !isImmersiveFullscreen) {
            SnapOsHudPillOverlay(
                themeId = snapOsThemeId,
                powerProfile = snapOsPowerProfile,
                onOpenSpotlight = { showSnapOsSpotlight = true },
                onCyclePowerProfile = {
                    val all = com.ruralerides.snapvm.engine.SnapPerfPowerEngine.PowerProfile.entries
                    snapOsPowerProfile = all[(snapOsPowerProfile.ordinal + 1) % all.size]
                },
                onPanicStop = {
                    (context as? FragmentActivity)?.lifecycleScope?.launch(Dispatchers.IO) {
                        com.ruralerides.snapvm.engine.SessionProcessWatchdog.panicStopAll(context)
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 84.dp)
            )
        }

        if (showFirstRunLaneWizard) {
            FirstRunLaneWizardSheet(
                onSelectLane = { lane ->
                    showFirstRunLaneWizard = false
                    firstRunScope.launch(Dispatchers.IO) {
                        runCatching { FirstRunLaneOnboardingStore.markCompleted(context, lane) }
                    }
                    when (lane) {
                        FirstRunLane.LINUX_DESKTOP -> {
                            showSnapOsV2Hub = true
                        }
                        FirstRunLane.WINE_PROTON -> {
                            showSnapOsV2Hub = false
                            vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.WINE_CONTAINERS)
                            vmViewModel.selectWineTab(WineWorkspaceTab.CONTAINERS)
                        }
                        FirstRunLane.QEMU_FULL_OS -> {
                            showSnapOsV2Hub = false
                            vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.VIRTUAL_MACHINES)
                            vmViewModel.selectTab(AppTab.MACHINES)
                            openCreateVmFromSetup = true
                        }
                    }
                },
                onSkip = {
                    showFirstRunLaneWizard = false
                    firstRunScope.launch(Dispatchers.IO) {
                        runCatching { FirstRunLaneOnboardingStore.markCompleted(context, null) }
                    }
                }
            )
        }

        if (showCommandPalette) {
            StudioCommandPaletteDialog(
                onExecuteCommand = { cmdId ->
                    showCommandPalette = false
                    when (cmdId) {
                        "tab_machines" -> {
                            vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.VIRTUAL_MACHINES)
                            vmViewModel.selectTab(AppTab.MACHINES)
                        }
                        "tab_wine" -> {
                            vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.WINE_CONTAINERS)
                            vmViewModel.selectWineTab(WineWorkspaceTab.CONTAINERS)
                        }
                        "tab_display" -> {
                            if (activeRunningIsWine) {
                                vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.WINE_CONTAINERS)
                                vmViewModel.selectWineTab(WineWorkspaceTab.VIEWER)
                            } else {
                                vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.VIRTUAL_MACHINES)
                                vmViewModel.selectTab(AppTab.DISPLAY_CONSOLE)
                            }
                        }
                        "tab_ai" -> {
                            if (workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS) {
                                vmViewModel.selectWineTab(WineWorkspaceTab.ASSISTANT)
                            } else {
                                vmViewModel.selectTab(AppTab.ASSISTANT)
                            }
                        }
                        "tab_telemetry" -> {
                            vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.VIRTUAL_MACHINES)
                            vmViewModel.selectTab(AppTab.TELEMETRY)
                        }
                        "tab_tools" -> {
                            vmViewModel.setWorkspaceMode(SnapVmWorkspaceMode.VIRTUAL_MACHINES)
                            vmViewModel.selectTab(AppTab.SETUP_ASSETS_LICENSES)
                        }
                        "action_check_api" -> {
                            vmViewModel.checkSnappyApiOnlineStatus()
                            vmViewModel.selectTab(AppTab.ASSISTANT)
                        }
                        "action_ai_advisor" -> {
                            showAiAdvisorDialog = true
                        }
                        "action_clean_sockets" -> {
                            vmViewModel.cleanOrphanedSocketsAndLocks()
                        }
                        "action_capture_screenshot" -> {
                            val bmp = if (activeRunningIsWine) {
                                wineX11Framebuffer?.asAndroidBitmap()
                            } else {
                                vmViewModel.displayVncClient.latestNativeBitmap()
                            }
                            vmViewModel.captureAndSavePngScreenshot(bmp, activeRunningEntity?.name ?: "snapvm")
                        }
                    }
                },
                onDismiss = { showCommandPalette = false }
            )
        }

        if (showAiAdvisorDialog) {
            AiVmAdvisorDialog(
                hostSpecs = hostSpecs,
                onApplyRecommendation = { rec ->
                    showAiAdvisorDialog = false
                    vmViewModel.createFromSpecRecommendation(rec)
                },
                onDismiss = { showAiAdvisorDialog = false }
            )
        }

        deepInspectorTargetVm?.let { target ->
            val currentTarget = virtualMachines.firstOrNull { it.id == target.id } ?: target
            VmDeepInspectorDialog(
                vm = currentTarget,
                hostSpecs = hostSpecs,
                snapshotsCount = snapshots.count { it.vmId == currentTarget.id },
                onAutoOptimize = { vmViewModel.autoOptimizeVm(currentTarget) },
                onQmpBalloonReclaim = { vmViewModel.reclaimGuestRamViaQmpBalloon() },
                onQmpWakeup = { vmViewModel.systemWakeupViaQmp() },
                onRepairBundle = { vmViewModel.repairVmBundle(currentTarget) },
                onRepairDiskLeaks = {
                    if (currentTarget.primaryImageUri.startsWith("/")) {
                        vmViewModel.repairLocalQcow2Disk(currentTarget.primaryImageUri, leaksOnly = true)
                    }
                },
                onResetNvram = { vmViewModel.resetVmNvram(currentTarget) },
                onLaunchCowSandbox = { vmViewModel.launchVmInCowSandbox(currentTarget) },
                onCommitCowOverlay = { vmViewModel.commitVmSandboxOverlay(currentTarget) },
                onDiscardCowOverlay = { vmViewModel.discardVmSandboxOverlay(currentTarget) },
                onDismiss = { deepInspectorTargetVm = null }
            )
        }
    }
}

@Composable
private fun SnapVmDisplayTabHost(
    vmViewModel: VmManagerViewModel,
    activeVm: com.ruralerides.snapvm.data.VirtualMachineEntity?,
    onEnterPipMode: () -> Unit,
    onHotSwapIsoClick: () -> Unit,
    onMountDriversIsoClick: () -> Unit,
    onMountCustomDriverIsoClick: () -> Unit = {},
    onEjectCustomDriverIsoClick: () -> Unit = {},
    onOpenSoftwareCatalogClick: () -> Unit,
    onMountDiskClick: () -> Unit,
    onOpenDeepInspector: (VirtualMachineEntity) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val processState by vmViewModel.processState.collectAsStateWithLifecycle()
    val activePid by vmViewModel.activePid.collectAsStateWithLifecycle()
    val activeAccelStatus by vmViewModel.activeAccelStatus.collectAsStateWithLifecycle()
    val activeCommandLine by vmViewModel.activeCommandLine.collectAsStateWithLifecycle()
    val consoleLogs by vmViewModel.consoleLogs.collectAsStateWithLifecycle()
    val vmRuntimeErrors by vmViewModel.vmRuntimeErrors.collectAsStateWithLifecycle()
    val lastError by vmViewModel.lastError.collectAsStateWithLifecycle()
    val serialConsoleText by vmViewModel.serialConsoleText.collectAsStateWithLifecycle()
    val vncConnectionState by vmViewModel.vncConnectionState.collectAsStateWithLifecycle()
    val useNativeSurfaceRenderer by vmViewModel.useNativeSurfaceRenderer.collectAsStateWithLifecycle()
    val vncCurrentFps by vmViewModel.vncCurrentFps.collectAsStateWithLifecycle()
    val vncTargetFps by vmViewModel.vncTargetFps.collectAsStateWithLifecycle()
    val vncTurboVideoMode by vmViewModel.vncTurboVideoMode.collectAsStateWithLifecycle()
    val vncActiveButtonMask by vmViewModel.vncActiveButtonMask.collectAsStateWithLifecycle()
    val audioStreaming by vmViewModel.audioStreaming.collectAsStateWithLifecycle()
    val audioMuted by vmViewModel.audioMuted.collectAsStateWithLifecycle()
    val isImmersiveFullscreen by vmViewModel.isImmersiveFullscreen.collectAsStateWithLifecycle()
    val scalingMode by vmViewModel.scalingMode.collectAsStateWithLifecycle()
    val cursorMode by vmViewModel.cursorMode.collectAsStateWithLifecycle()
    val liveInspector by vmViewModel.liveInspector.collectAsStateWithLifecycle()
    val snapshots by vmViewModel.snapshots.collectAsStateWithLifecycle()
    val thermalThrottleStatus by vmViewModel.thermalThrottleStatus.collectAsStateWithLifecycle()
    val renderScale by vmViewModel.renderScale.collectAsStateWithLifecycle()
    val isSandboxSession by vmViewModel.isSandboxSession.collectAsStateWithLifecycle()
    val externalDisplays by vmViewModel.externalDisplays.collectAsStateWithLifecycle()
    val isExternalDisplayProjected by vmViewModel.isExternalDisplayProjected.collectAsStateWithLifecycle()
    val shareServerRunning by vmViewModel.shareServerRunning.collectAsStateWithLifecycle()
    val shareServerGuestUrl by vmViewModel.shareServerGuestUrl.collectAsStateWithLifecycle()
    val shareServerWebDavPath by vmViewModel.shareServerWebDavPath.collectAsStateWithLifecycle()
    val shareServerFiles by vmViewModel.shareServerFiles.collectAsStateWithLifecycle()
    val shareServerRootLabel by vmViewModel.shareServerRootLabel.collectAsStateWithLifecycle()
    val usbDevices by vmViewModel.usbDevices.collectAsStateWithLifecycle()
    val micCapturing by vmViewModel.micCapturing.collectAsStateWithLifecycle()
    val micLevel by vmViewModel.micLevel.collectAsStateWithLifecycle()
    val customMacros by vmViewModel.customMacros.collectAsStateWithLifecycle()
    val displayShaderFilter by vmViewModel.displayShaderFilter.collectAsStateWithLifecycle()
    val arrSyncEnabled by vmViewModel.arrSyncEnabled.collectAsStateWithLifecycle()
    val hapticsEnabled by vmViewModel.hapticsEnabled.collectAsStateWithLifecycle()
    val crashDiagnosis by vmViewModel.crashDiagnosis.collectAsStateWithLifecycle()
    val lanStreamState by vmViewModel.lanStreamState.collectAsStateWithLifecycle()
    val webcamState by vmViewModel.webcamState.collectAsStateWithLifecycle()
    val batteryState by vmViewModel.batteryState.collectAsStateWithLifecycle()
    val lastOcrResult by vmViewModel.lastOcrResult.collectAsStateWithLifecycle()
    val lastBenchmarkCard by vmViewModel.lastBenchmarkCard.collectAsStateWithLifecycle()
    val audioVolume by vmViewModel.audioVolume.collectAsStateWithLifecycle()
    val audioLatencyMode by vmViewModel.audioLatencyMode.collectAsStateWithLifecycle()
    val pttMicActive by vmViewModel.pttMicActive.collectAsStateWithLifecycle()
    val kioskLocked by vmViewModel.kioskLocked.collectAsStateWithLifecycle()
    val activeMonitorIndex by vmViewModel.activeMonitorIndex.collectAsStateWithLifecycle()
    val activeSlotIndex by vmViewModel.activeSlotIndex.collectAsStateWithLifecycle()
    val secondaryActiveVmName by vmViewModel.secondaryActiveVmName.collectAsStateWithLifecycle()
    val secondaryProcessState by vmViewModel.secondaryProcessState.collectAsStateWithLifecycle()
    val pointerSpeedScale by vmViewModel.pointerSpeedScale.collectAsStateWithLifecycle()
    val touchCalibration by vmViewModel.touchCalibration.collectAsStateWithLifecycle()
    val showPerfHudByDefault by vmViewModel.showPerfHudByDefault.collectAsStateWithLifecycle()
    val snapDriversIsoResult by vmViewModel.snapDriversIsoResult.collectAsStateWithLifecycle()
    var showVmProTools by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
    DisplayAndConsoleScreen(
        activeVm = activeVm,
        processState = processState,
        activePid = activePid,
        activeAccelStatus = activeAccelStatus,
        activeCommandLine = activeCommandLine,
        consoleLogs = consoleLogs,
        vmRuntimeErrors = activeVm?.let { vmRuntimeErrors[it.id] }.orEmpty(),
        lastError = lastError,
        onClearVmErrors = { activeVm?.let { vmViewModel.clearVmRuntimeErrors(it.id) } },
        serialConsoleText = serialConsoleText,
        onSendSerialText = { text -> vmViewModel.sendSerialText(text) },
        vncConnectionState = vncConnectionState,
        vncClient = vmViewModel.displayVncClient,
        useNativeSurfaceRenderer = useNativeSurfaceRenderer,
        onToggleNativeSurfaceRenderer = { vmViewModel.toggleNativeSurfaceRenderer() },
        onOpenExternalDisplay = { mode, port -> vmViewModel.openExternalDisplayClient(context, mode, port) },
        vncCurrentFps = vncCurrentFps,
        vncTargetFps = vncTargetFps,
        vncTurboVideoMode = vncTurboVideoMode,
        vncActiveButtonMask = vncActiveButtonMask,
        audioStreaming = audioStreaming,
        audioMuted = audioMuted,
        isImmersiveFullscreen = isImmersiveFullscreen,
        scalingMode = scalingMode,
        cursorMode = cursorMode,
        onToggleFullscreen = { vmViewModel.setImmersiveFullscreen(it) },
        onCycleScalingMode = { vmViewModel.cycleScalingMode() },
        onSetScalingMode = { vmViewModel.setDefaultScalingMode(it) },
        onToggleCursorMode = { vmViewModel.toggleCursorMode() },
        onCycleTargetFps = { vmViewModel.cycleVncTargetFps() },
        onToggleTurboVideoMode = { vmViewModel.toggleVncTurboVideoMode() },
        onToggleAudioMute = { vmViewModel.toggleAudioMute() },
        onPasteClipboardToVm = { vmViewModel.pasteAndroidClipboardToVm(context) },
        onTypeClipboardViaQmp = { vmViewModel.typeClipboardViaQmp(context) },
        onSendMacro = { macro -> vmViewModel.sendDisplayMacro(macro) },
        onBypassWin11Oobe = { vmViewModel.bypassWindows11OobeLocalViaQmp() },
        onQmpBalloonReclaim = { vmViewModel.reclaimGuestRamViaQmpBalloon() },
        onQmpWakeup = { vmViewModel.systemWakeupViaQmp() },
        liveInspector = liveInspector,
        onRefreshLiveInspector = { vmViewModel.refreshLiveInspector() },
        onSetGuestNicLink = { up -> vmViewModel.setGuestNicLink(up) },
        onInjectGuestNmi = { vmViewModel.injectGuestNmi() },
        onConnectVnc = { port -> vmViewModel.connectVnc(port) },
        onDisconnectVnc = { vmViewModel.disconnectVnc() },
        onSendVncPointer = { mask, x, y -> vmViewModel.sendVncPointer(mask, x, y) },
        onSetVncPointerButton = { bit, pressed -> vmViewModel.setVncPointerButtonState(bit, pressed) },
        onSendVncKeyWithModifiers = { keysym, ctrl, alt, shift, superWin ->
            vmViewModel.sendVncKeyWithModifiers(keysym, ctrl, alt, shift, superWin)
        },
        onSendVncKeyRaw = { keysym, down -> vmViewModel.sendVncKey(keysym, down) },
        onSendVncText = { text -> vmViewModel.sendVncText(text) },
        onSendCtrlAltDel = { vmViewModel.sendVncCtrlAltDel() },
        onSendBootAnyKey = { vmViewModel.sendBootAnyKeyPulse() },
        onSendEnterUefiSetup = { vmViewModel.sendEnterRealUefiSetupPulse() },
        onSendBootMenu = { vmViewModel.sendRealBootMenuPulse() },
        onMoveToBackground = {
            vmViewModel.notifyBackgroundRunning()
            (context as? Activity)?.moveTaskToBack(true)
        },
        onQmpPause = { vmViewModel.pauseActiveVmViaQmp() },
        onQmpResume = { vmViewModel.resumeActiveVmViaQmp() },
        onQmpReset = { vmViewModel.resetActiveVmViaQmp() },
        onQmpAcpiPowerdown = { vmViewModel.acpiPowerdownViaQmp() },
        onRunCustomHmpCommand = { cmd -> vmViewModel.runCustomHmpCommand(cmd) },
        onHotSwapIsoClick = onHotSwapIsoClick,
        onMountDriversIsoClick = onMountDriversIsoClick,
        onOpenSoftwareCatalogClick = onOpenSoftwareCatalogClick,
        onMountVirtioDriversClick = { vmViewModel.mountVirtioDriversIsoForVm(activeVm) },
        onMountCustomDriverIsoClick = onMountCustomDriverIsoClick,
        onEjectCustomDriverIsoClick = onEjectCustomDriverIsoClick,
        snapDriversIsoReady = remember(activeVm?.id, activeVm?.customDriverIsoUri, snapDriversIsoResult) {
            vmViewModel.isSnapDriversIsoReady()
        },
        onMountSnapDriversIsoClick = { vmViewModel.mountSnapDriversIsoForVm(activeVm) },
        onMountQuickQxlDriverClick = { vmViewModel.mountQuickQxlDriverIsoForVm(activeVm) },
        onMountDiskClick = onMountDiskClick,
        onRelaunchVmClick = { vmViewModel.relaunchActiveVm() },
        snapshots = snapshots,
        onSaveSnapshot = { tag ->
            activeVm?.let { vmViewModel.createSnapshot(it.id, tag, "QMP Live Snapshot") }
        },
        onLoadSnapshot = { snap -> vmViewModel.restoreSnapshot(snap) },
        onDeleteSnapshot = { snap -> vmViewModel.deleteSnapshot(snap) },
        onEjectIsoClick = { vmViewModel.ejectActiveIsoViaQmp() },
        onClearLogs = { vmViewModel.clearConsoleLogs() },
        onCopyLogs = { vmViewModel.copyCrashLogsToClipboard(context) },
        onShareLogs = { vmViewModel.shareCrashLogs(context) },
        thermalThrottleStatus = thermalThrottleStatus,
        renderScale = renderScale,
        isSandboxSession = isSandboxSession,
        onWarmBootSaveExit = { vmViewModel.saveWarmBootAndExit(activeVm) },
        onCycleRenderScale = {
            vmViewModel.setRenderScale(if (renderScale < 0.9f) 1.0f else 0.75f)
        },
        onEnterPipMode = onEnterPipMode,
        externalDisplays = externalDisplays,
        isExternalDisplayProjected = isExternalDisplayProjected,
        onToggleExternalDisplay = { vmViewModel.toggleExternalDisplayProjection() },
        onQuickSaveState = { vmViewModel.quickSaveStateForRunningVm() },
        onMountShareInGuest = { vmViewModel.mountSharedFolderInGuest(context, activeVm) },
        onToggleExternalControllerMode = { vmViewModel.toggleExternalControllerMode(activeVm) },
        onSendRelativePointerDelta = { dx, dy, mask ->
            vmViewModel.sendRelativePointerDelta(dx, dy, mask)
        },
        shareServerRunning = shareServerRunning,
        shareServerGuestUrl = shareServerGuestUrl,
        shareServerWebDavPath = shareServerWebDavPath,
        shareServerFiles = shareServerFiles,
        shareServerRootLabel = shareServerRootLabel,
        onStartShareServer = { vmViewModel.startShareServer() },
        onStopShareServer = { vmViewModel.stopShareServer() },
        onRefreshShareServer = { vmViewModel.refreshShareServerFiles() },
        onUploadUriToShareServer = { uri -> vmViewModel.uploadUriToShareServer(uri) },
        onDeleteShareServerFile = { rel -> vmViewModel.deleteShareServerFile(rel) },
        usbDevices = usbDevices,
        micCapturing = micCapturing,
        micLevel = micLevel,
        onRefreshUsbDevices = { vmViewModel.refreshUsbDevices() },
        onRequestUsbPermission = { devId -> vmViewModel.requestUsbPermission(devId) },
        onSetMicPassthrough = { enabled -> vmViewModel.setMicPassthrough(enabled) },
        customMacros = customMacros,
        onAddCustomMacro = { label, combo -> vmViewModel.addCustomMacro(label, combo) },
        onDeleteCustomMacro = { id -> vmViewModel.deleteCustomMacro(id) },
        onSendCustomMacro = { macro -> vmViewModel.sendCustomMacro(macro) },
        displayShaderFilter = displayShaderFilter,
        onSelectDisplayShaderFilter = { vmViewModel.setDisplayShaderFilter(it) },
        arrSyncEnabled = arrSyncEnabled,
        hapticsEnabled = hapticsEnabled,
        onTriggerKeyHaptic = { vmViewModel.triggerKeyHaptic() },
        onTriggerGamepadHaptic = { vmViewModel.triggerGamepadHaptic() },
        crashDiagnosis = crashDiagnosis,
        onAutoFixAndRelaunch = { vmViewModel.autoFixAndRelaunchVm() },
        lanRemoteState = lanStreamState,
        onToggleLanStream = { enabled -> vmViewModel.toggleLanVncStreaming(enabled) },
        webcamState = webcamState,
        onToggleWebcam = {
            vmViewModel.toggleWebcamBridge(!webcamState.isStreaming, lifecycleOwner)
        },
        onSwitchWebcamCamera = { vmViewModel.switchWebcamCamera(lifecycleOwner) },
        batterySnapshot = batteryState,
        lastOcrResult = lastOcrResult,
        onCaptureOcr = { vmViewModel.captureGuestScreenshotAndOcr() },
        onDismissOcr = { vmViewModel.dismissOcrResult() },
        lastBenchmarkCard = lastBenchmarkCard,
        onGenerateBenchmarkCard = { vmViewModel.generateBenchmarkFlexCard() },
        onDismissBenchmarkCard = { vmViewModel.dismissBenchmarkFlexCard() },
        audioVolume = audioVolume,
        audioLatencyMode = audioLatencyMode,
        pttMicActive = pttMicActive,
        onAudioVolumeChange = { vmViewModel.setAudioVolume(it) },
        onAudioLatencyModeChange = { vmViewModel.setAudioLatencyMode(it) },
        onPttMicChange = { vmViewModel.setPttMicActive(it) },
        gamepadConfig = remember(activeVm?.gamepadLayoutJson) {
            com.ruralerides.snapvm.engine.GamepadOverlayConfig.fromJson(activeVm?.gamepadLayoutJson)
        },
        onSaveGamepadConfig = { cfg ->
            activeVm?.let { vmViewModel.saveVmGamepadLayout(it.id, cfg) }
        },
        kioskModeLocked = kioskLocked,
        onLockKiosk = { vmViewModel.lockKioskMode() },
        onUnlockKiosk = { pin -> vmViewModel.unlockKioskMode(pin) },
        activeVirtualMonitor = activeMonitorIndex + 1,
        onSelectVirtualMonitor = { mon1Based -> vmViewModel.selectVirtualMonitor(mon1Based - 1) },
        activeSlotIndex = activeSlotIndex + 1,
        secondaryVmName = secondaryActiveVmName,
        secondaryProcessState = secondaryProcessState,
        onSwitchVmSlot = { slot1Based -> vmViewModel.switchActiveVmSlot(slot1Based - 1) },
        onStopSlot2 = { vmViewModel.stopSecondarySlotVm() },
        onPingGuestAgent = { vmViewModel.pingGuestAgent() },
        onSyncGuestClock = { vmViewModel.syncGuestAgentClock() },
        onExportCrashDump = { vmViewModel.exportWindowsCrashDump() },
        defaultPointerSpeedScale = pointerSpeedScale,
        onPointerSpeedScaleChange = { vmViewModel.setPointerSpeedScale(it) },
        touchCalibration = touchCalibration,
        onUpdateTouchCalibration = { transform -> vmViewModel.updateTouchCalibration(transform) },
        onResetTouchCalibration = { vmViewModel.resetTouchCalibration() },
        showPerfHudDefault = showPerfHudByDefault,
        onShowPerfHudDefaultChange = { vmViewModel.setShowPerfHudByDefault(it) },
        onUpdateVmEntity = { updated -> vmViewModel.updateVmEntityFromAi(updated) },
        onVmAiAction = { id, vm -> vmViewModel.handleVmAiAction(id, vm) },
        onCaptureScreenshotPng = { bmp ->
            vmViewModel.captureAndSavePngScreenshot(bmp, activeVm?.name ?: "vm")
        },
        onOpenVmDeepInspector = { activeVm?.let(onOpenDeepInspector) },
        onRelaunchSafe2dBoot = {
            activeVm?.let { vm ->
                vmViewModel.launchVm(
                    vm = vm,
                    bypassWarmBoot = true,
                    safe2dBoot = true
                )
            }
        }
    )

    if (!isImmersiveFullscreen && activeVm != null) {
        SmallFloatingActionButton(
            onClick = { showVmProTools = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 16.dp)
                .testTag("open_vm_pro_tools_fab")
        ) {
            Icon(
                imageVector = Icons.Default.Tune,
                contentDescription = "Open VM Power Workbench"
            )
        }
    }

    if (showVmProTools && activeVm != null) {
        val currentVm = activeVm
        com.ruralerides.snapvm.ui.components.VmProToolsSheet(
            vm = currentVm,
            lanStreamingActive = lanStreamState.enabled,
            webcamActive = webcamState.isStreaming,
            onDismiss = { showVmProTools = false },
            onQuickSnapshot = { vmViewModel.quickCreateVmCheckpoint(currentVm) },
            onWarmBootSave = { vmViewModel.saveWarmBootAndExit(currentVm) },
            onReclaimRamBalloon = { vmViewModel.reclaimGuestRamViaQmpBalloon() },
            onRefreshQmpInspector = { vmViewModel.refreshLiveInspector() },
            onPasteHostClipboard = { vmViewModel.pasteAndroidClipboardToVm(context) },
            onPickIsoToMount = {
                showVmProTools = false
                onHotSwapIsoClick()
            },
            onPickUsbToHotPlug = {
                showVmProTools = false
                onMountDiskClick()
            },
            onToggleLanStreaming = { enable -> vmViewModel.toggleLanVncStreaming(enable) },
            onToggleWebcamBridge = { enable -> vmViewModel.toggleWebcamBridge(enable, lifecycleOwner) },
            onPingGuestAgent = { vmViewModel.pingGuestAgent() },
            onSyncGuestClock = { vmViewModel.syncGuestAgentClock() },
            onApplyGuidedOsPreset = { vmViewModel.applyGuidedOsPresetToVm(currentVm) },
            onAcpiPowerdown = { vmViewModel.acpiPowerdownViaQmp() }
        )
    }
    }
}

@Composable
private fun SnapVmToolsTabHost(
    vmViewModel: VmManagerViewModel,
    onPickDiskTargetDirectoryClick: () -> Unit,
    onImportCvbiClick: () -> Unit,
    onImportUtmClick: () -> Unit,
    onCreateVmClick: () -> Unit,
    onImportCustomTurnip: () -> Unit,
    onImportSnapVmClick: () -> Unit,
    onExportCloudConfigBackupClick: () -> Unit,
    onImportCloudConfigBackupClick: () -> Unit,
    onBuildFolderToIsoClick: () -> Unit,
    setupInitialSection: Int = 0
) {
    val toolsHubSection by vmViewModel.toolsHubSection.collectAsStateWithLifecycle()
    val hostSpecs by vmViewModel.hostSpecs.collectAsStateWithLifecycle()
    val preFlightStatus by vmViewModel.preFlightStatus.collectAsStateWithLifecycle()
    val onDemandModules by vmViewModel.onDemandModules.collectAsStateWithLifecycle()
    val managedAssets by vmViewModel.managedAssets.collectAsStateWithLifecycle()
    val createdLocalDisks by vmViewModel.createdLocalDisks.collectAsStateWithLifecycle()
    val qemuFileInventory by vmViewModel.qemuFileInventory.collectAsStateWithLifecycle()
    val storageBreakdown by vmViewModel.storageBreakdown.collectAsStateWithLifecycle()
    val binaryProbeResults by vmViewModel.binaryProbeResults.collectAsStateWithLifecycle()
    val binaryProbeRunning by vmViewModel.binaryProbeRunning.collectAsStateWithLifecycle()
    val localPortProbes by vmViewModel.localPortProbes.collectAsStateWithLifecycle()
    val qemuImgInfoOutput by vmViewModel.qemuImgInfoOutput.collectAsStateWithLifecycle()
    val osTheme by vmViewModel.osTheme.collectAsStateWithLifecycle()
    val showWelcomeOnLaunch by vmViewModel.showWelcomeOnLaunch.collectAsStateWithLifecycle()
    val keepScreenOnWhenVmActive by vmViewModel.keepScreenOnWhenVmActive.collectAsStateWithLifecycle()
    val sustainedPerformanceMode by vmViewModel.sustainedPerformanceMode.collectAsStateWithLifecycle()
    val autoFullscreenOnLaunch by vmViewModel.autoFullscreenOnLaunch.collectAsStateWithLifecycle()
    val vncTargetFps by vmViewModel.vncTargetFps.collectAsStateWithLifecycle()
    val vncTurboVideoMode by vmViewModel.vncTurboVideoMode.collectAsStateWithLifecycle()
    val diskTargetDirectoryName by vmViewModel.diskTargetDirectoryName.collectAsStateWithLifecycle()
    val cvbiImportProgress by vmViewModel.cvbiImportProgress.collectAsStateWithLifecycle()
    val virtualMachines by vmViewModel.virtualMachines.collectAsStateWithLifecycle()
    val hostBenchmarkResult by vmViewModel.hostBenchmarkResult.collectAsStateWithLifecycle()
    val hostBenchmarkRunning by vmViewModel.hostBenchmarkRunning.collectAsStateWithLifecycle()
    val useNativeSurfaceRenderer by vmViewModel.useNativeSurfaceRenderer.collectAsStateWithLifecycle()
    val globalSpeedOverrideEnabled by vmViewModel.globalSpeedOverrideEnabled.collectAsStateWithLifecycle()
    val globalSpeedProfile by vmViewModel.globalSpeedProfile.collectAsStateWithLifecycle()
    val globalTcgTbSizeMb by vmViewModel.globalTcgTbSizeMb.collectAsStateWithLifecycle()
    val globalDiskCacheMode by vmViewModel.globalDiskCacheMode.collectAsStateWithLifecycle()
    val globalDiskAioMode by vmViewModel.globalDiskAioMode.collectAsStateWithLifecycle()
    val globalIoThreadEnabled by vmViewModel.globalIoThreadEnabled.collectAsStateWithLifecycle()
    val globalPinPerformanceCores by vmViewModel.globalPinPerformanceCores.collectAsStateWithLifecycle()
    val globalFastTrimDiscard by vmViewModel.globalFastTrimDiscard.collectAsStateWithLifecycle()
    val globalRamPreallocEnabled by vmViewModel.globalRamPreallocEnabled.collectAsStateWithLifecycle()
    val startVmsMuted by vmViewModel.startVmsMuted.collectAsStateWithLifecycle()
    val thermalThrottleEnabled by vmViewModel.thermalThrottleEnabled.collectAsStateWithLifecycle()
    val thermalThresholdC by vmViewModel.thermalThresholdC.collectAsStateWithLifecycle()
    val thermalThrottleAction by vmViewModel.thermalThrottleAction.collectAsStateWithLifecycle()
    val thermalThrottledFps by vmViewModel.thermalThrottledFps.collectAsStateWithLifecycle()
    val thermalThrottledVcpuCap by vmViewModel.thermalThrottledVcpuCap.collectAsStateWithLifecycle()
    val thermalThrottleStatus by vmViewModel.thermalThrottleStatus.collectAsStateWithLifecycle()
    val shareServerRunning by vmViewModel.shareServerRunning.collectAsStateWithLifecycle()
    val shareServerGuestUrl by vmViewModel.shareServerGuestUrl.collectAsStateWithLifecycle()
    val shareServerWebDavPath by vmViewModel.shareServerWebDavPath.collectAsStateWithLifecycle()
    val shareServerFiles by vmViewModel.shareServerFiles.collectAsStateWithLifecycle()
    val shareServerRootLabel by vmViewModel.shareServerRootLabel.collectAsStateWithLifecycle()
    val usbDevices by vmViewModel.usbDevices.collectAsStateWithLifecycle()
    val micCapturing by vmViewModel.micCapturing.collectAsStateWithLifecycle()
    val micLevel by vmViewModel.micLevel.collectAsStateWithLifecycle()
    val box64RunnerOutput by vmViewModel.box64RunnerOutput.collectAsStateWithLifecycle()
    val hostGpuProbe by vmViewModel.hostGpuProbe.collectAsStateWithLifecycle()
    val installedTurnipDrivers by vmViewModel.installedTurnipDrivers.collectAsStateWithLifecycle()
    val activeTurnipDriverId by vmViewModel.activeTurnipDriverId.collectAsStateWithLifecycle()
    val turnipTuDebugSysmem by vmViewModel.turnipTuDebugSysmem.collectAsStateWithLifecycle()
    val turnipAutoInstallBusy by vmViewModel.turnipAutoInstallBusy.collectAsStateWithLifecycle()
    val arrSyncEnabled by vmViewModel.arrSyncEnabled.collectAsStateWithLifecycle()
    val hapticsEnabled by vmViewModel.hapticsEnabled.collectAsStateWithLifecycle()
    val autoSuspendOnLockEnabled by vmViewModel.autoSuspendOnLockEnabled.collectAsStateWithLifecycle()
    val kioskPinCode by vmViewModel.kioskPinCode.collectAsStateWithLifecycle()
    val appUpdateState by vmViewModel.appUpdateState.collectAsStateWithLifecycle()
    val appUpdateAutoCheckEnabled by vmViewModel.appUpdateAutoCheckEnabled.collectAsStateWithLifecycle()
    val scalingMode by vmViewModel.scalingMode.collectAsStateWithLifecycle()
    val cursorMode by vmViewModel.cursorMode.collectAsStateWithLifecycle()
    val pointerSpeedScale by vmViewModel.pointerSpeedScale.collectAsStateWithLifecycle()
    val touchCalibration by vmViewModel.touchCalibration.collectAsStateWithLifecycle()
    val utmUpstreamStatus by vmViewModel.utmUpstreamStatus.collectAsStateWithLifecycle()
    val renderScale by vmViewModel.renderScale.collectAsStateWithLifecycle()
    val displayShaderFilter by vmViewModel.displayShaderFilter.collectAsStateWithLifecycle()
    val showPerfHudByDefault by vmViewModel.showPerfHudByDefault.collectAsStateWithLifecycle()
    val autoBootAnyKeyEnabled by vmViewModel.autoBootAnyKeyEnabled.collectAsStateWithLifecycle()
    val audioVolume by vmViewModel.audioVolume.collectAsStateWithLifecycle()
    val audioLatencyMode by vmViewModel.audioLatencyMode.collectAsStateWithLifecycle()
    val isAdvancedMode by vmViewModel.isAdvancedMode.collectAsStateWithLifecycle()
    val apiStatus by vmViewModel.snappyApiStatus.collectAsStateWithLifecycle()

    ToolsAndSettingsScreen(
        selectedSection = toolsHubSection,
        onSelectSection = { vmViewModel.setToolsHubSection(it) },
        setupInitialSection = setupInitialSection,
        hostSpecs = hostSpecs,
        preFlightStatus = preFlightStatus,
        onDemandModules = onDemandModules,
        managedAssets = managedAssets,
        createdLocalDisks = createdLocalDisks,
        qemuFileInventory = qemuFileInventory,
        storageBreakdown = storageBreakdown,
        binaryProbeResults = binaryProbeResults,
        binaryProbeRunning = binaryProbeRunning,
        localPortProbes = localPortProbes,
        qemuImgInfoOutput = qemuImgInfoOutput,
        osTheme = osTheme,
        showWelcomeOnLaunch = showWelcomeOnLaunch,
        keepScreenOnWhenVmActive = keepScreenOnWhenVmActive,
        sustainedPerformanceMode = sustainedPerformanceMode,
        autoFullscreenOnLaunch = autoFullscreenOnLaunch,
        vncTargetFps = vncTargetFps,
        vncTurboVideoMode = vncTurboVideoMode,
        diskTargetDirectoryName = diskTargetDirectoryName,
        onSelectOsTheme = { vmViewModel.setOsTheme(it) },
        onSetShowWelcomeOnLaunch = { vmViewModel.setShowWelcomeOnLaunch(it) },
        onReopenWelcomeScreen = { vmViewModel.reopenWelcomeScreen() },
        onSetKeepScreenOnWhenVmActive = { vmViewModel.setKeepScreenOnWhenVmActive(it) },
        onSetSustainedPerformanceMode = { vmViewModel.setSustainedPerformanceMode(it) },
        onSetAutoFullscreenOnLaunch = { vmViewModel.setAutoFullscreenOnLaunch(it) },
        onSetTargetFps = { vmViewModel.setTargetFpsSetting(it) },
        onSetTurboVideo = { vmViewModel.setTurboVideoSetting(it) },
        onPickDiskTargetDirectoryClick = onPickDiskTargetDirectoryClick,
        onResetDiskTargetDirectoryClick = { vmViewModel.resetDiskTargetDirectoryToInternal() },
        onRunBinaryProbes = { vmViewModel.runQemuBinaryProbes() },
        onRunLocalPortScan = { vmViewModel.runLocalPortScan() },
        onRunQemuImgInfo = { path -> vmViewModel.runQemuImgInfoOnPath(path) },
        onReExtractAllQemuFiles = { vmViewModel.reExtractAllQemuFiles() },
        onClearSafCache = { vmViewModel.clearSafStagingCache() },
        onClearTempFiles = { vmViewModel.clearTempAudioAndScreenshots() },
        onExportFullDiagnostic = { ctx -> vmViewModel.exportFullSystemDiagnostic(ctx) },
        onRefreshCheck = { vmViewModel.refreshPreFlight() },
        onRequestOnDemandModule = { mod -> vmViewModel.requestOnDemandEngineModule(mod) },
        onUpdateAssetUrlOrHash = { id, url, sha -> vmViewModel.updateAssetUrlOrExpectedSha(id, url, sha) },
        onDownloadAsset = { id -> vmViewModel.downloadVmAsset(id) },
        onCancelAssetDownload = { id -> vmViewModel.cancelVmAssetDownload(id) },
        onDeleteAsset = { id -> vmViewModel.deleteVmAsset(id) },
        cvbiImportProgress = cvbiImportProgress,
        onImportCvbiClick = onImportCvbiClick,
        onImportUtmClick = onImportUtmClick,
        onCreateVmFromAsset = { id, launch -> vmViewModel.createQuickVmFromDownloadedAsset(id, launch) },
        onCreateBuiltInMicrodroidVm = { launch -> vmViewModel.createBuiltInProtectedMicrodroidVm(launch) },
        onCreateVmClick = onCreateVmClick,
        savedVms = virtualMachines,
        hostBenchmarkResult = hostBenchmarkResult,
        hostBenchmarkRunning = hostBenchmarkRunning,
        onRunHostBenchmark = { vmViewModel.runHostCpuBenchmark() },
        onAutoFixVm = { vm -> vmViewModel.autoOptimizeVm(vm) },
        onAutoFixAllVms = { vmViewModel.autoFixAllVms() },
        onBoostAllVms = { vmViewModel.boostAllVmsToMaxSpeed() },
        onCheckLocalDisk = { path -> vmViewModel.checkLocalDisk(path) },
        onCompactLocalDisk = { path -> vmViewModel.compactLocalQcow2Disk(path) },
        useNativeSurfaceRenderer = useNativeSurfaceRenderer,
        onToggleNativeSurfaceRenderer = { vmViewModel.toggleNativeSurfaceRenderer() },
        globalSpeedOverrideEnabled = globalSpeedOverrideEnabled,
        globalSpeedProfile = globalSpeedProfile,
        globalTcgTbSizeMb = globalTcgTbSizeMb,
        globalDiskCacheMode = globalDiskCacheMode,
        globalDiskAioMode = globalDiskAioMode,
        globalIoThreadEnabled = globalIoThreadEnabled,
        globalPinPerformanceCores = globalPinPerformanceCores,
        globalFastTrimDiscard = globalFastTrimDiscard,
        globalRamPreallocEnabled = globalRamPreallocEnabled,
        startVmsMuted = startVmsMuted,
        onSetGlobalSpeedOverrideEnabled = { vmViewModel.setGlobalSpeedOverrideEnabled(it) },
        onSetGlobalSpeedProfile = { vmViewModel.setGlobalSpeedProfile(it) },
        onSetGlobalTcgTbSizeMb = { vmViewModel.setGlobalTcgTbSizeMb(it) },
        onSetGlobalDiskCacheMode = { vmViewModel.setGlobalDiskCacheMode(it) },
        onSetGlobalDiskAioMode = { vmViewModel.setGlobalDiskAioMode(it) },
        onSetGlobalIoThreadEnabled = { vmViewModel.setGlobalIoThreadEnabled(it) },
        onSetGlobalPinPerformanceCores = { vmViewModel.setGlobalPinPerformanceCores(it) },
        onSetGlobalFastTrimDiscard = { vmViewModel.setGlobalFastTrimDiscard(it) },
        onSetGlobalRamPreallocEnabled = { vmViewModel.setGlobalRamPreallocEnabled(it) },
        onSetStartVmsMuted = { vmViewModel.setStartVmsMuted(it) },
        thermalThrottleEnabled = thermalThrottleEnabled,
        thermalThresholdC = thermalThresholdC,
        thermalThrottleAction = thermalThrottleAction,
        thermalThrottledFps = thermalThrottledFps,
        thermalThrottledVcpuCap = thermalThrottledVcpuCap,
        thermalThrottleStatus = thermalThrottleStatus,
        onSetThermalThrottleEnabled = { vmViewModel.setThermalThrottleEnabled(it) },
        onSetThermalThresholdC = { vmViewModel.setThermalThresholdC(it) },
        onSetThermalThrottleAction = { vmViewModel.setThermalThrottleAction(it) },
        onSetThermalThrottledFps = { vmViewModel.setThermalThrottledFps(it) },
        onSetThermalThrottledVcpuCap = { vmViewModel.setThermalThrottledVcpuCap(it) },
        shareServerRunning = shareServerRunning,
        shareServerGuestUrl = shareServerGuestUrl,
        shareServerWebDavPath = shareServerWebDavPath,
        shareServerFiles = shareServerFiles,
        shareServerRootLabel = shareServerRootLabel,
        onStartShareServer = { vmViewModel.startShareServer() },
        onStopShareServer = { vmViewModel.stopShareServer() },
        onUploadUriToShareServer = { uri -> vmViewModel.uploadUriToShareServer(uri) },
        onDeleteShareServerFile = { rel -> vmViewModel.deleteShareServerFile(rel) },
        usbDevices = usbDevices,
        micCapturing = micCapturing,
        micLevel = micLevel,
        onRefreshUsbDevices = { vmViewModel.refreshUsbDevices() },
        onRequestUsbPermission = { devId -> vmViewModel.requestUsbPermission(devId) },
        onSetMicPassthrough = { enabled -> vmViewModel.setMicPassthrough(enabled) },
        box64RunnerOutput = box64RunnerOutput,
        onRunBox64QuickElf = { path, args -> vmViewModel.runBox64QuickElf(path, args) },
        hostGpuProbe = hostGpuProbe,
        installedTurnipDrivers = installedTurnipDrivers,
        activeTurnipDriverId = activeTurnipDriverId,
        turnipTuDebugSysmem = turnipTuDebugSysmem,
        turnipAutoInstallBusy = turnipAutoInstallBusy,
        onCheckTurnipUpdates = { vmViewModel.checkForTurnipUpdates() },
        onImportCustomTurnip = onImportCustomTurnip,
        onSelectVulkanDriver = { id -> vmViewModel.selectVulkanDriver(id) },
        onDeleteVulkanDriver = { id -> vmViewModel.deleteVulkanDriver(id) },
        onSetTuDebugSysmem = { enabled -> vmViewModel.setTuDebugSysmem(enabled) },
        arrSyncEnabled = arrSyncEnabled,
        onSetArrSyncEnabled = { vmViewModel.setArrSyncEnabled(it) },
        hapticsEnabled = hapticsEnabled,
        onSetHapticsEnabled = { vmViewModel.setHapticsEnabled(it) },
        autoSuspendOnLockEnabled = autoSuspendOnLockEnabled,
        onSetAutoSuspendOnLockEnabled = { vmViewModel.setAutoSuspendOnLockEnabled(it) },
        kioskPin = kioskPinCode,
        onSetKioskPin = { vmViewModel.setKioskPin(it) },
        onCleanCacheAndSockets = { vmViewModel.clearCacheAndSockets() },
        onImportSnapVmClick = onImportSnapVmClick,
        onExportCloudConfigBackupClick = onExportCloudConfigBackupClick,
        onImportCloudConfigBackupClick = onImportCloudConfigBackupClick,
        onBuildFolderToIsoClick = onBuildFolderToIsoClick,
        onPauseAssetDownload = { id -> vmViewModel.pauseVmAssetDownload(id) },
        appUpdateState = appUpdateState,
        appUpdateAutoCheckEnabled = appUpdateAutoCheckEnabled,
        onCheckAppUpdates = { vmViewModel.checkForAppUpdates(userInitiated = true) },
        onSetAppUpdateAutoCheckEnabled = { vmViewModel.setAppUpdateAutoCheckEnabled(it) },
        onPostAppUpdateNotification = { vmViewModel.postCurrentAppUpdateNotification() },
        scalingMode = scalingMode,
        onSetScalingMode = { vmViewModel.setDefaultScalingMode(it) },
        cursorMode = cursorMode,
        onSetCursorMode = { vmViewModel.setDefaultCursorMode(it) },
        pointerSpeedScale = pointerSpeedScale,
        onSetPointerSpeedScale = { vmViewModel.setPointerSpeedScale(it) },
        touchCalibration = touchCalibration,
        onUpdateTouchCalibration = { transform -> vmViewModel.updateTouchCalibration(transform) },
        onResetTouchCalibration = { vmViewModel.resetTouchCalibration() },
        utmUpstreamStatus = utmUpstreamStatus,
        onCheckUtmUpstream = { vmViewModel.checkUtmUpstreamRelease() },
        onQuickCreateUtmVm = { winArm64 -> vmViewModel.createQuickUtmVm(winArm64) },
        renderScale = renderScale,
        onSetRenderScale = { vmViewModel.setRenderScale(it) },
        displayShaderFilter = displayShaderFilter,
        onSetDisplayShaderFilter = { vmViewModel.setDisplayShaderFilter(it) },
        showPerfHudDefault = showPerfHudByDefault,
        onSetShowPerfHudDefault = { vmViewModel.setShowPerfHudByDefault(it) },
        autoBootAnyKeyEnabled = autoBootAnyKeyEnabled,
        onSetAutoBootAnyKeyEnabled = { vmViewModel.setAutoBootAnyKeyEnabled(it) },
        audioVolume = audioVolume,
        onSetAudioVolume = { vmViewModel.setAudioVolume(it) },
        audioLatencyMode = audioLatencyMode,
        onSetAudioLatencyMode = { vmViewModel.setAudioLatencyMode(it) },
        onResetAllSettingsToDefaults = { vmViewModel.resetAllSettingsToDefaults() },
        isAdvancedMode = isAdvancedMode,
        onSetAdvancedMode = { vmViewModel.setAdvancedMode(it) },
        apiStatus = apiStatus,
        onCheckApiStatus = { vmViewModel.checkSnappyApiOnlineStatus() }
    )
}

@Composable
private fun SnapVmTopAppBar(
    workspaceMode: SnapVmWorkspaceMode,
    vmCount: Int,
    wineCount: Int,
    onSelectWorkspaceMode: (SnapVmWorkspaceMode) -> Unit,
    showSnapOsV2Hub: Boolean = false,
    onOpenSnapOsV2Hub: () -> Unit = {},
    processState: QemuProcessState,
    activeEngineId: String,
    activePid: Int?,
    primaryAbi: String,
    bannerMessage: String?,
    onDismissBanner: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenCommandPalette: () -> Unit = {},
    onJumpToLiveDisplay: (() -> Unit)? = null,
    appUpdateState: AppUpdateUiState? = null,
    showUpdateBanner: Boolean = false,
    onDismissUpdateBanner: () -> Unit = {},
    onClearProcessError: (() -> Unit)? = null
) {
    val activeOsTheme = LocalOsVisualTheme.current
    val tokens = LocalSnapVmThemeTokens.current
    val topBarBg = when (activeOsTheme) {
        OsVisualTheme.WINDOWS_7_AERO -> Color(0xCC1E4F82)
        else -> MaterialTheme.colorScheme.surface
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(topBarBg)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
    ) {
        when (activeOsTheme) {
            OsVisualTheme.WINDOWS_95_CLASSIC -> {
                SnapVmWindowHeaderStrip(
                    title = "SnapVM Studio — Hypervisor Manager",
                    tokens = tokens
                )
            }
            OsVisualTheme.WINDOWS_XP_LUNA -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .background(Brush.verticalGradient(tokens.headerGradientColors))
                )
            }
            OsVisualTheme.WINDOWS_10_FLUENT -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(tokens.primaryAccent)
                )
            }
            OsVisualTheme.WINDOWS_11_FLUENT -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .background(tokens.primaryAccent)
                )
            }
            OsVisualTheme.WINDOWS_81_METRO -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(tokens.headerSolidColor)
                )
            }
            OsVisualTheme.WINDOWS_7_AERO -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(Brush.horizontalGradient(listOf(tokens.specularInnerBorderColor, tokens.primaryAccent, tokens.specularInnerBorderColor)))
                )
            }
            else -> Unit
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (tokens.hasTrafficLights) {
                            MacTrafficLightDots(dotSize = 10.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        SnapEcosystemLogo(
                            kind = SnapEcosystemLogoKind.SNAPVM_STUDIO,
                            size = 24.dp,
                            style = SnapLogoBadgeStyle.ROUNDED_BADGE,
                            contentDescription = "SnapVM Studio Logo"
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "SnapVM Studio",
                            style = if (tokens.useMonospaceHeaders) {
                                MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace)
                            } else {
                                MaterialTheme.typography.titleMedium
                            },
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    // Move ABI and Engine PID badges to subtitle row so SnapVM Studio title is never cut off
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(tokens.nestedPanelShape())
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = primaryAbi.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        val isLive = processState == QemuProcessState.RUNNING || processState == QemuProcessState.PAUSED
                        Box(
                            modifier = Modifier
                                .clip(tokens.nestedPanelShape())
                                .background(
                                    if (isLive) MaterialTheme.colorScheme.secondaryContainer
                                    else if (processState == QemuProcessState.ERROR) MaterialTheme.colorScheme.error.copy(alpha = 0.2f)
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .then(
                                    if (isLive && onJumpToLiveDisplay != null) {
                                        Modifier
                                            .clickable { onJumpToLiveDisplay() }
                                            .testTag("topbar_jump_live_display_pill")
                                    } else if (processState == QemuProcessState.ERROR && onClearProcessError != null) {
                                        Modifier
                                            .clickable { onClearProcessError() }
                                            .testTag("topbar_clear_error_pill")
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (isLive) {
                                    if (onJumpToLiveDisplay != null) "● Live • Display" else "$activeEngineId (${activePid ?: "?"})"
                                } else processState.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isLive) MaterialTheme.colorScheme.secondary
                                else if (processState == QemuProcessState.ERROR) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onOpenCommandPalette,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("top_bar_command_palette_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Open Studio Command Palette",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Box(contentAlignment = Alignment.TopEnd) {
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("top_bar_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "Open Settings",
                                tint = if (appUpdateState?.updateAvailable == true) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        if (appUpdateState?.updateAvailable == true) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 10.dp, end = 10.dp)
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF10B981))
                            )
                        }
                    }
                }
            }

            Text(
                text = "By Lord Bradley Callison • ${activeOsTheme.label}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            // Dedicated 2-Mode Switcher: Virtual Machines (QEMU/AVF) vs Wine (Standalone X11 Containers)
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
            ) {
                val compactModeLabels = maxWidth < 380.dp
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val vmSelected = !showSnapOsV2Hub && workspaceMode == SnapVmWorkspaceMode.VIRTUAL_MACHINES
                        val wineSelected = !showSnapOsV2Hub && workspaceMode == SnapVmWorkspaceMode.WINE_CONTAINERS
                        val snapOsSelected = showSnapOsV2Hub
                        val vmLabel = when {
                            vmCount > 0 -> "VMs ($vmCount)"
                            else -> "VMs"
                        }
                        val wineLabel = if (wineCount > 0) "Wine ($wineCount)" else "Wine"

                        Surface(
                            onClick = { onSelectWorkspaceMode(SnapVmWorkspaceMode.VIRTUAL_MACHINES) },
                            shape = RoundedCornerShape(11.dp),
                            color = if (vmSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                            contentColor = if (vmSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("mode_switch_vm")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SnapEcosystemLogo(
                                    kind = SnapEcosystemLogoKind.QEMU,
                                    size = 18.dp,
                                    style = SnapLogoBadgeStyle.NONE,
                                    contentDescription = "Virtual Machines Mode"
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = vmLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (vmSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Surface(
                            onClick = { onSelectWorkspaceMode(SnapVmWorkspaceMode.WINE_CONTAINERS) },
                            shape = RoundedCornerShape(11.dp),
                            color = if (wineSelected) MaterialTheme.colorScheme.secondary else Color.Transparent,
                            contentColor = if (wineSelected) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("mode_switch_wine")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SnapEcosystemLogo(
                                    kind = SnapEcosystemLogoKind.WINE,
                                    size = 18.dp,
                                    style = SnapLogoBadgeStyle.NONE,
                                    contentDescription = "Wine Containers Mode"
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = wineLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (wineSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Surface(
                            onClick = onOpenSnapOsV2Hub,
                            shape = RoundedCornerShape(11.dp),
                            color = if (snapOsSelected) MaterialTheme.colorScheme.tertiary else Color.Transparent,
                            contentColor = if (snapOsSelected) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("mode_switch_snapos_v2")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SnapEcosystemLogo(
                                    kind = SnapEcosystemLogoKind.LINUX,
                                    size = 18.dp,
                                    style = SnapLogoBadgeStyle.NONE,
                                    contentDescription = "Linux and SnapOS Workspace"
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "Linux",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (snapOsSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = bannerMessage != null) {
                bannerMessage?.let { msg ->
                    val low = msg.lowercase()
                    val isError = low.contains("fail") || low.contains("error") ||
                        low.contains("unable") || low.contains("offline") ||
                        low.contains("404") || low.contains("corrupt") ||
                        low.contains("rejected") || low.contains("missing")
                    val isSuccess = !isError && (low.contains("installed") || low.contains("verified") ||
                        low.contains("ready") || low.contains("exported") ||
                        low.contains("created") || low.contains("saved") ||
                        low.contains("auto-wired") || low.contains("applied"))
                    val bannerBg = when {
                        isError -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.88f)
                        isSuccess -> Color(0xFF10B981).copy(alpha = 0.16f)
                        else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                    }
                    val bannerBorder = when {
                        isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                        isSuccess -> Color(0xFF10B981).copy(alpha = 0.45f)
                        else -> tokens.borderColor.copy(alpha = 0.45f)
                    }
                    val bannerIcon = when {
                        isError -> Icons.Default.ErrorOutline
                        isSuccess -> Icons.Default.CheckCircle
                        else -> Icons.Default.Info
                    }
                    val bannerTint = when {
                        isError -> MaterialTheme.colorScheme.error
                        isSuccess -> Color(0xFF10B981)
                        else -> tokens.primaryAccent
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(tokens.nestedPanelShape())
                            .background(bannerBg)
                            .border(1.dp, bannerBorder, tokens.nestedPanelShape())
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = bannerIcon,
                            contentDescription = null,
                            tint = bannerTint,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismissBanner,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss notification",
                                tint = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showUpdateBanner && appUpdateState?.updateAvailable == true) {
                appUpdateState?.let { upd ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(tokens.nestedPanelShape())
                            .background(Color(0xFF10B981).copy(alpha = 0.16f))
                            .border(1.dp, Color(0xFF10B981).copy(alpha = 0.4f), tokens.nestedPanelShape())
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                            .testTag("top_bar_app_update_banner"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.NewReleases,
                            contentDescription = "Update Available",
                            tint = Color(0xFF34D399),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "SnapVM ${upd.latestTag ?: "Update"} live on GitHub",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onOpenSettings,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("top_bar_open_updates_panel_btn")
                        ) {
                            Text("Updates", maxLines = 1, softWrap = false)
                        }
                        IconButton(
                            onClick = onDismissUpdateBanner,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss update banner",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(
            thickness = if (tokens.hasWin95Bevel) 2.dp else 1.dp,
            color = if (tokens.hasWin95Bevel) tokens.bevelShadowColor else tokens.borderColor.copy(alpha = 0.65f)
        )
    }
}

@Composable
private fun SnapVmBottomNavigation(
    selectedTab: AppTab,
    onSelectTab: (AppTab) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val navBg = when (tokens.theme) {
        OsVisualTheme.WINDOWS_7_AERO -> Color(0xCC1E4F82)
        else -> tokens.surfaceColor
    }
    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = if (tokens.hasWin95Bevel) tokens.chipSelectedLabelColor else tokens.primaryAccent,
        selectedTextColor = tokens.primaryAccent,
        indicatorColor = tokens.chipSelectedContainerColor,
        unselectedIconColor = tokens.textSecondary,
        unselectedTextColor = tokens.textSecondary
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(navBg)
            .navigationBarsPadding()
            .semantics { isTraversalGroup = true }
            .testTag("vm_bottom_nav_bar")
    ) {
        HorizontalDivider(
            thickness = if (tokens.hasWin95Bevel) 2.dp else 1.dp,
            color = if (tokens.hasWin95Bevel) tokens.bevelLightColor else tokens.borderColor.copy(alpha = 0.65f)
        )
        NavigationBar(
            containerColor = navBg,
            tonalElevation = if (tokens.hasWin95Bevel) 0.dp else 6.dp,
            windowInsets = WindowInsets(0)
        ) {
            NavigationBarItem(
                selected = selectedTab == AppTab.MACHINES,
                onClick = { onSelectTab(AppTab.MACHINES) },
                icon = { Icon(Icons.Default.Computer, contentDescription = "VMs / Machines") },
                label = {
                    Text(
                        "VMs",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = (-0.2).sp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip
                    )
                },
                colors = itemColors,
                modifier = Modifier.testTag("nav_tab_machines")
            )

            NavigationBarItem(
                selected = selectedTab == AppTab.DISKS_SNAPSHOTS,
                onClick = { onSelectTab(AppTab.DISKS_SNAPSHOTS) },
                icon = { Icon(Icons.Default.Storage, contentDescription = "Disks & Snapshots") },
                label = {
                    Text(
                        "Disks",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = itemColors,
                modifier = Modifier.testTag("nav_tab_disks_snapshots")
            )

            NavigationBarItem(
                selected = selectedTab == AppTab.TELEMETRY,
                onClick = { onSelectTab(AppTab.TELEMETRY) },
                icon = { Icon(Icons.Default.Speed, contentDescription = "Telemetry") },
                label = {
                    Text(
                        "Stats",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = itemColors,
                modifier = Modifier.testTag("nav_tab_telemetry")
            )

            NavigationBarItem(
                selected = selectedTab == AppTab.DISPLAY_CONSOLE,
                onClick = { onSelectTab(AppTab.DISPLAY_CONSOLE) },
                icon = { Icon(Icons.Default.DesktopWindows, contentDescription = "Display & Console") },
                label = {
                    Text(
                        "Display",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = itemColors,
                modifier = Modifier.testTag("nav_tab_display_console")
            )

            NavigationBarItem(
                selected = selectedTab == AppTab.ASSISTANT,
                onClick = { onSelectTab(AppTab.ASSISTANT) },
                icon = { Icon(Icons.Default.AutoFixHigh, contentDescription = "Smart Assistant") },
                label = {
                    Text(
                        "Assist",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = itemColors,
                modifier = Modifier.testTag("nav_tab_assistant")
            )

            NavigationBarItem(
                selected = selectedTab == AppTab.SETUP_ASSETS_LICENSES,
                onClick = { onSelectTab(AppTab.SETUP_ASSETS_LICENSES) },
                icon = { Icon(Icons.Default.Build, contentDescription = "Tools, Settings & QEMU Files") },
                label = {
                    Text(
                        "Tools",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = itemColors,
                modifier = Modifier.testTag("nav_tab_setup_assets")
            )
        }
    }
}

@Composable
private fun SnapVmNavigationRail(
    selectedTab: AppTab,
    onSelectTab: (AppTab) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val railColors = androidx.compose.material3.NavigationRailItemDefaults.colors(
        selectedIconColor = if (tokens.hasWin95Bevel) tokens.chipSelectedLabelColor else tokens.primaryAccent,
        selectedTextColor = tokens.primaryAccent,
        indicatorColor = tokens.chipSelectedContainerColor,
        unselectedIconColor = tokens.textSecondary,
        unselectedTextColor = tokens.textSecondary
    )
    NavigationRail(
        containerColor = if (tokens.theme == OsVisualTheme.WINDOWS_7_AERO) Color(0xCC1E4F82) else tokens.surfaceColor,
        windowInsets = WindowInsets(0),
        modifier = Modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .semantics { isTraversalGroup = true }
            .testTag("vm_navigation_rail")
    ) {
        NavigationRailItem(
            selected = selectedTab == AppTab.MACHINES,
            onClick = { onSelectTab(AppTab.MACHINES) },
            icon = { Icon(Icons.Default.Computer, contentDescription = "Machines") },
            label = { Text("Machines", maxLines = 1, softWrap = false) },
            colors = railColors,
            modifier = Modifier.testTag("rail_tab_machines")
        )
        NavigationRailItem(
            selected = selectedTab == AppTab.DISKS_SNAPSHOTS,
            onClick = { onSelectTab(AppTab.DISKS_SNAPSHOTS) },
            icon = { Icon(Icons.Default.Storage, contentDescription = "Disks & Snapshots") },
            label = { Text("Disks", maxLines = 1, softWrap = false) },
            colors = railColors,
            modifier = Modifier.testTag("rail_tab_disks_snapshots")
        )
        NavigationRailItem(
            selected = selectedTab == AppTab.TELEMETRY,
            onClick = { onSelectTab(AppTab.TELEMETRY) },
            icon = { Icon(Icons.Default.Speed, contentDescription = "Telemetry") },
            label = { Text("Stats", maxLines = 1, softWrap = false) },
            colors = railColors,
            modifier = Modifier.testTag("rail_tab_telemetry")
        )
        NavigationRailItem(
            selected = selectedTab == AppTab.DISPLAY_CONSOLE,
            onClick = { onSelectTab(AppTab.DISPLAY_CONSOLE) },
            icon = { Icon(Icons.Default.DesktopWindows, contentDescription = "Display & Console") },
            label = { Text("Display", maxLines = 1, softWrap = false) },
            colors = railColors,
            modifier = Modifier.testTag("rail_tab_display_console")
        )
        NavigationRailItem(
            selected = selectedTab == AppTab.ASSISTANT,
            onClick = { onSelectTab(AppTab.ASSISTANT) },
            icon = { Icon(Icons.Default.AutoFixHigh, contentDescription = "Smart Assistant") },
            label = { Text("Assist", maxLines = 1, softWrap = false) },
            colors = railColors,
            modifier = Modifier.testTag("rail_tab_assistant")
        )
        NavigationRailItem(
            selected = selectedTab == AppTab.SETUP_ASSETS_LICENSES,
            onClick = { onSelectTab(AppTab.SETUP_ASSETS_LICENSES) },
            icon = { Icon(Icons.Default.Build, contentDescription = "Tools, Settings & QEMU Files") },
            label = { Text("Tools", maxLines = 1, softWrap = false) },
            colors = railColors,
            modifier = Modifier.testTag("rail_tab_setup_assets")
        )
    }
}

@Composable
private fun SnapVmWineBottomNavigation(
    selectedTab: WineWorkspaceTab,
    onSelectTab: (WineWorkspaceTab) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val navBg = when (tokens.theme) {
        OsVisualTheme.WINDOWS_7_AERO -> Color(0xCC1E4F82)
        else -> tokens.surfaceColor
    }
    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = if (tokens.hasWin95Bevel) tokens.chipSelectedLabelColor else MaterialTheme.colorScheme.secondary,
        selectedTextColor = MaterialTheme.colorScheme.secondary,
        indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
        unselectedIconColor = tokens.textSecondary,
        unselectedTextColor = tokens.textSecondary
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(navBg)
            .navigationBarsPadding()
            .semantics { isTraversalGroup = true }
            .testTag("wine_bottom_nav_bar")
    ) {
        HorizontalDivider(
            thickness = if (tokens.hasWin95Bevel) 2.dp else 1.dp,
            color = if (tokens.hasWin95Bevel) tokens.bevelLightColor else tokens.borderColor.copy(alpha = 0.65f)
        )
        NavigationBar(
            containerColor = navBg,
            tonalElevation = if (tokens.hasWin95Bevel) 0.dp else 6.dp,
            windowInsets = WindowInsets(0)
        ) {
            NavigationBarItem(
                selected = selectedTab == WineWorkspaceTab.CONTAINERS,
                onClick = { onSelectTab(WineWorkspaceTab.CONTAINERS) },
                icon = { Icon(Icons.Default.Apps, contentDescription = "Wine Containers") },
                label = {
                    Text(
                        "Prefixes",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = (-0.2).sp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = itemColors,
                modifier = Modifier.testTag("wine_nav_tab_containers")
            )

            NavigationBarItem(
                selected = selectedTab == WineWorkspaceTab.VIEWER,
                onClick = { onSelectTab(WineWorkspaceTab.VIEWER) },
                icon = { Icon(Icons.Default.DesktopWindows, contentDescription = "Wine X11 Viewer") },
                label = {
                    Text(
                        "Viewer",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = itemColors,
                modifier = Modifier.testTag("wine_nav_tab_viewer")
            )

            NavigationBarItem(
                selected = selectedTab == WineWorkspaceTab.BINARIES,
                onClick = { onSelectTab(WineWorkspaceTab.BINARIES) },
                icon = { Icon(Icons.Default.Download, contentDescription = "Wine Binaries & Translators") },
                label = {
                    Text(
                        "Binaries",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = itemColors,
                modifier = Modifier.testTag("wine_nav_tab_binaries")
            )

            NavigationBarItem(
                selected = selectedTab == WineWorkspaceTab.ASSISTANT,
                onClick = { onSelectTab(WineWorkspaceTab.ASSISTANT) },
                icon = { Icon(Icons.Default.AutoFixHigh, contentDescription = "Smart Assistant") },
                label = {
                    Text(
                        "Assist",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = itemColors,
                modifier = Modifier.testTag("wine_nav_tab_assistant")
            )

            NavigationBarItem(
                selected = selectedTab == WineWorkspaceTab.SETTINGS,
                onClick = { onSelectTab(WineWorkspaceTab.SETTINGS) },
                icon = { Icon(Icons.Default.Settings, contentDescription = "Wine Settings & GPU Drivers") },
                label = {
                    Text(
                        "Settings",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = itemColors,
                modifier = Modifier.testTag("wine_nav_tab_settings")
            )
        }
    }
}

@Composable
private fun SnapVmWineNavigationRail(
    selectedTab: WineWorkspaceTab,
    onSelectTab: (WineWorkspaceTab) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val railColors = androidx.compose.material3.NavigationRailItemDefaults.colors(
        selectedIconColor = if (tokens.hasWin95Bevel) tokens.chipSelectedLabelColor else MaterialTheme.colorScheme.secondary,
        selectedTextColor = MaterialTheme.colorScheme.secondary,
        indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
        unselectedIconColor = tokens.textSecondary,
        unselectedTextColor = tokens.textSecondary
    )
    NavigationRail(
        containerColor = if (tokens.theme == OsVisualTheme.WINDOWS_7_AERO) Color(0xCC1E4F82) else tokens.surfaceColor,
        windowInsets = WindowInsets(0),
        modifier = Modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .semantics { isTraversalGroup = true }
            .testTag("wine_navigation_rail")
    ) {
        NavigationRailItem(
            selected = selectedTab == WineWorkspaceTab.CONTAINERS,
            onClick = { onSelectTab(WineWorkspaceTab.CONTAINERS) },
            icon = { Icon(Icons.Default.Apps, contentDescription = "Wine Containers") },
            label = { Text("Prefixes", maxLines = 1, softWrap = false) },
            colors = railColors,
            modifier = Modifier.testTag("wine_rail_tab_containers")
        )
        NavigationRailItem(
            selected = selectedTab == WineWorkspaceTab.VIEWER,
            onClick = { onSelectTab(WineWorkspaceTab.VIEWER) },
            icon = { Icon(Icons.Default.DesktopWindows, contentDescription = "Wine X11 Viewer") },
            label = { Text("Viewer", maxLines = 1, softWrap = false) },
            colors = railColors,
            modifier = Modifier.testTag("wine_rail_tab_viewer")
        )
        NavigationRailItem(
            selected = selectedTab == WineWorkspaceTab.BINARIES,
            onClick = { onSelectTab(WineWorkspaceTab.BINARIES) },
            icon = { Icon(Icons.Default.Download, contentDescription = "Wine Binaries") },
            label = { Text("Binaries", maxLines = 1, softWrap = false) },
            colors = railColors,
            modifier = Modifier.testTag("wine_rail_tab_binaries")
        )
        NavigationRailItem(
            selected = selectedTab == WineWorkspaceTab.ASSISTANT,
            onClick = { onSelectTab(WineWorkspaceTab.ASSISTANT) },
            icon = { Icon(Icons.Default.AutoFixHigh, contentDescription = "Smart Assistant") },
            label = { Text("Assist", maxLines = 1, softWrap = false) },
            colors = railColors,
            modifier = Modifier.testTag("wine_rail_tab_assistant")
        )
        NavigationRailItem(
            selected = selectedTab == WineWorkspaceTab.SETTINGS,
            onClick = { onSelectTab(WineWorkspaceTab.SETTINGS) },
            icon = { Icon(Icons.Default.Settings, contentDescription = "Wine Settings") },
            label = { Text("Settings", maxLines = 1, softWrap = false) },
            colors = railColors,
            modifier = Modifier.testTag("wine_rail_tab_settings")
        )
    }
}

@Composable
private fun WineWorkspaceHost(
    vmViewModel: VmManagerViewModel,
    wineTab: WineWorkspaceTab,
    wineContainers: List<VirtualMachineEntity>,
    nativeLibraryDir: String,
    hostSpecs: com.ruralerides.snapvm.engine.HostSystemSpecs,
    isImmersiveFullscreen: Boolean,
    isAdvancedMode: Boolean,
    isLandscapeWidescreen: Boolean,
    onToggleOrientation: () -> Unit,
    onEnterPipMode: () -> Unit,
    onOpenSoftwareCatalog: (VirtualMachineEntity) -> Unit,
    onImportTranslatorBinary: (String) -> Unit,
    onImportLocalWineWcp: (com.ruralerides.snapvm.engine.BionicWineRuntimeOption) -> Unit,
    onImportCustomTurnip: () -> Unit,
    onImportCustomDll: (VirtualMachineEntity) -> Unit,
    onOpenAiAdvisor: () -> Unit = {},
    onCaptureWineScreenshot: (android.graphics.Bitmap?, String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val selectedWineVmId by vmViewModel.selectedWineVmId.collectAsStateWithLifecycle()
    val activeVmId by vmViewModel.activeWineContainerId.collectAsStateWithLifecycle()
    val processState by vmViewModel.wineRuntimeState.collectAsStateWithLifecycle()
    val activePid by vmViewModel.wineActivePid.collectAsStateWithLifecycle()
    val activeAccelStatus by vmViewModel.wineActiveAccelStatus.collectAsStateWithLifecycle()
    val lastError by vmViewModel.wineErrorBanner.collectAsStateWithLifecycle()
    val lastExitCode by vmViewModel.wineLastExitCode.collectAsStateWithLifecycle()
    val consoleLogs by vmViewModel.wineLogs.collectAsStateWithLifecycle()
    val wineX11Framebuffer by vmViewModel.wineX11Framebuffer.collectAsStateWithLifecycle()
    val wineMappedWindowCount by vmViewModel.wineMappedWindowCount.collectAsStateWithLifecycle()
    val wineMappedWindows by vmViewModel.wineMappedWindows.collectAsStateWithLifecycle()
    val wineAppExitTick by vmViewModel.wineAppExitTick.collectAsStateWithLifecycle()
    val audioMuted by vmViewModel.wineAudioMuted.collectAsStateWithLifecycle()
    val wineLiveTasks by vmViewModel.wineLiveTasks.collectAsStateWithLifecycle()
    val wineSafeRegEntries by vmViewModel.wineSafeRegEntries.collectAsStateWithLifecycle()
    val wineSafeRegHealthy by vmViewModel.wineSafeRegHealthy.collectAsStateWithLifecycle()
    val winePrefixBackups by vmViewModel.winePrefixBackups.collectAsStateWithLifecycle()
    val wineShaderCacheStats by vmViewModel.wineShaderCacheStats.collectAsStateWithLifecycle()
    val winePerAppProfiles by vmViewModel.winePerAppProfiles.collectAsStateWithLifecycle()
    val liveRuntimeVersions by vmViewModel.liveRuntimeVersions.collectAsStateWithLifecycle()
    val isLoadingRuntimeVersions by vmViewModel.isLoadingRuntimeVersions.collectAsStateWithLifecycle()
    val runtimeVersionsStatus by vmViewModel.runtimeVersionsStatus.collectAsStateWithLifecycle()
    val installingReleaseId by vmViewModel.installingReleaseId.collectAsStateWithLifecycle()
    val releaseInstallErrors by vmViewModel.releaseInstallErrors.collectAsStateWithLifecycle()
    var showWineProTools by remember { mutableStateOf(false) }
    var showGuidedDeviceSetup by remember { mutableStateOf(false) }
    var showVersionPicker by remember { mutableStateOf(false) }
    val managedAssets by vmViewModel.managedAssets.collectAsStateWithLifecycle()
    val vmSoftwareStates by vmViewModel.vmSoftwareStates.collectAsStateWithLifecycle()
    val scalingMode by vmViewModel.scalingMode.collectAsStateWithLifecycle()
    val cursorMode by vmViewModel.cursorMode.collectAsStateWithLifecycle()
    val pointerSpeedScale by vmViewModel.pointerSpeedScale.collectAsStateWithLifecycle()
    val hostGpuProbe by vmViewModel.hostGpuProbe.collectAsStateWithLifecycle()
    val installedTurnipDrivers by vmViewModel.installedTurnipDrivers.collectAsStateWithLifecycle()
    val activeTurnipDriverId by vmViewModel.activeTurnipDriverId.collectAsStateWithLifecycle()
    val turnipTuDebugSysmem by vmViewModel.turnipTuDebugSysmem.collectAsStateWithLifecycle()
    val turnipAutoInstallBusy by vmViewModel.turnipAutoInstallBusy.collectAsStateWithLifecycle()
    val selectedBionicWineRuntime by vmViewModel.selectedBionicWineRuntime.collectAsStateWithLifecycle()
    val wineLivePerfMetrics by vmViewModel.wineLivePerfMetrics.collectAsStateWithLifecycle()
    val processTelemetry by vmViewModel.processTelemetry.collectAsStateWithLifecycle()
    val batteryState by vmViewModel.batteryState.collectAsStateWithLifecycle()
    val safeModeCrashPrompt by vmViewModel.safeModeCrashPrompt.collectAsStateWithLifecycle()
    val detectedMissingDll by vmViewModel.detectedMissingDll.collectAsStateWithLifecycle()
    val pendingDotNetMonoPrompt by vmViewModel.pendingDotNetMonoPrompt.collectAsStateWithLifecycle()
    val verifiedGpuTier by vmViewModel.verifiedGpuTier.collectAsStateWithLifecycle()
    val wineFileWiringReport by vmViewModel.wineFileWiringReport.collectAsStateWithLifecycle()
    val customImportStatus by vmViewModel.customImportStatus.collectAsStateWithLifecycle()
    val isCustomImportBusy by vmViewModel.isCustomImportBusy.collectAsStateWithLifecycle()

    var pendingCustomImportTarget by remember {
        mutableStateOf(com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport.CustomImportTarget.AUTO_DETECT)
    }
    val localCustomWineFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vmViewModel.importLocalWineCustomFile(uri, pendingCustomImportTarget)
        }
    }

    val focusedWineVm = remember(wineContainers, activeVmId, selectedWineVmId) {
        wineContainers.firstOrNull { it.id == activeVmId }
            ?: wineContainers.firstOrNull { it.id == selectedWineVmId }
            ?: wineContainers.firstOrNull()
    }

    LaunchedEffect(focusedWineVm?.id, managedAssets, selectedBionicWineRuntime) {
        vmViewModel.refreshWineFileWiringReport(focusedWineVm)
    }

    Box(modifier = Modifier.fillMaxSize()) {
    WineWorkspaceScreen(
        selectedTab = wineTab,
        wineContainers = wineContainers,
        selectedWineVmId = selectedWineVmId,
        activeVmId = activeVmId,
        processState = processState,
        activePid = activePid,
        activeAccelStatus = activeAccelStatus,
        lastError = lastError,
        lastExitCode = lastExitCode,
        consoleLogs = consoleLogs,
        wineX11Frame = wineX11Framebuffer,
        wineMappedWindowCount = wineMappedWindowCount,
        wineMappedWindows = wineMappedWindows,
        wineAppExitTick = wineAppExitTick,
        audioMuted = audioMuted,
        nativeLibraryDir = nativeLibraryDir,
        hostSpecs = hostSpecs,
        managedAssets = managedAssets,
        vmSoftwareStates = vmSoftwareStates,
        isImmersiveFullscreen = isImmersiveFullscreen,
        scalingMode = scalingMode,
        cursorMode = cursorMode,
        pointerSpeedScale = pointerSpeedScale,
        hostGpuProbe = hostGpuProbe,
        installedTurnipDrivers = installedTurnipDrivers,
        activeTurnipDriverId = activeTurnipDriverId,
        turnipTuDebugSysmem = turnipTuDebugSysmem,
        turnipAutoInstallBusy = turnipAutoInstallBusy,
        onSelectWineTab = { vmViewModel.selectWineTab(it) },
        onSelectWineContainer = { vmViewModel.selectWineContainer(it) },
        onLaunchWine = { vmViewModel.launchVm(it) },
        onStopWine = { vmViewModel.stopActiveWineContainer() },
        onDeleteWine = { vmViewModel.deleteVm(it) },
        onCreateWineEnvironment = { cfg, entity, launchNow ->
            vmViewModel.createWineEnvironment(cfg, entity, launchNow)
        },
        onUpdateWineEnvironment = { vmViewModel.updateVm(it) },
        onDownloadAsset = { id -> vmViewModel.downloadVmAsset(id) },
        onCancelAssetDownload = { id -> vmViewModel.cancelVmAssetDownload(id) },
        onDeleteAsset = { id -> vmViewModel.deleteVmAsset(id) },
        onDownloadAndAutoConfigureWine = { envType ->
            vmViewModel.downloadAndAutoConfigureWine(envType, launchWhenReady = false)
        },
        onImportTranslatorBinary = onImportTranslatorBinary,
        selectedBionicRuntime = selectedBionicWineRuntime,
        onSelectBionicRuntime = { opt -> vmViewModel.selectBionicWineRuntime(opt) },
        onWipeAndReinstallRuntime = { opt -> vmViewModel.wipeAndReinstallRuntime(opt) },
        onImportLocalWineWcp = onImportLocalWineWcp,
        onOpenSoftwareCatalog = onOpenSoftwareCatalog,
        onRefreshSoftwareForVm = { vmId -> vmViewModel.refreshSoftwareForVm(vmId) },
        onDownloadWineSoftware = { targetVm, pkg ->
            vmViewModel.downloadAndAutoPackageVmSoftware(targetVm, pkg)
        },
        onDownloadWineStarterPack = { targetVm, envType ->
            vmViewModel.downloadOnDemandWineSoftwarePack(targetVm, envType)
        },
        onToggleFullscreen = { vmViewModel.setImmersiveFullscreen(!isImmersiveFullscreen) },
        onCycleScalingMode = { vmViewModel.cycleScalingMode() },
        onToggleCursorMode = { vmViewModel.toggleCursorMode() },
        onSetScalingMode = { mode -> vmViewModel.setDefaultScalingMode(mode) },
        onSetCursorMode = { mode -> vmViewModel.setDefaultCursorMode(mode) },
        onSetPointerSpeedScale = { speed -> vmViewModel.setPointerSpeedScale(speed) },
        onCheckTurnipUpdates = { vmViewModel.checkForTurnipUpdates() },
        onImportCustomTurnip = onImportCustomTurnip,
        onSelectVulkanDriver = { id -> vmViewModel.selectVulkanDriver(id) },
        onDeleteVulkanDriver = { id -> vmViewModel.deleteVulkanDriver(id) },
        onSetTuDebugSysmem = { enabled -> vmViewModel.setTuDebugSysmem(enabled) },
        onSendPointer = { mask, x, y -> vmViewModel.sendVncPointer(mask, x, y) },
        onSendMultiTouch = { pointers -> vmViewModel.sendWineMultiTouch(pointers) },
        onSendKey = { keysym, down -> vmViewModel.sendVncKey(keysym, down) },
        onSendKeyWithModifiers = { keysym, ctrl, alt, shift, superWin ->
            vmViewModel.sendVncKeyWithModifiers(keysym, ctrl, alt, shift, superWin)
        },
        onTypeTextToWine = { text -> vmViewModel.sendVncText(text) },
        onClearLogs = { vmViewModel.clearWineLogs() },
        onEnterPipMode = onEnterPipMode,
        onLaunchWindowsApp = { appPath ->
            val targetVm = wineContainers.firstOrNull { it.id == activeVmId }
                ?: wineContainers.firstOrNull { it.id == selectedWineVmId }
                ?: wineContainers.firstOrNull()
            if (targetVm != null) {
                vmViewModel.launchWindowsProgramInWine(targetVm, appPath)
            }
        },
        isLandscapeWidescreen = isLandscapeWidescreen,
        onFocusWineWindow = { wid -> vmViewModel.focusWineWindow(wid) },
        onToggleMinimizeWineWindow = { wid -> vmViewModel.toggleMinimizeWineWindow(wid) },
        onToggleMaximizeWineWindow = { wid -> vmViewModel.toggleMaximizeWineWindow(wid) },
        onToggleAudioMute = { vmViewModel.toggleWineAudioMute() },
        onToggleOrientation = onToggleOrientation,
        wineLivePerfMetrics = wineLivePerfMetrics,
        telemetryCpuPercent = processTelemetry.cpuPercent,
        telemetryRamRssMb = processTelemetry.ramRssMb,
        batteryTempC = batteryState.temperatureC,
        onCloseWineWindow = { wid -> vmViewModel.closeWineWindow(wid) },
        onRepairWineRegistry = { targetVm -> vmViewModel.repairWineRegistryAndShortcuts(targetVm) },
        onRestartWineserver = { targetVm -> vmViewModel.restartActiveWineserver(targetVm) },
        onCloneWineContainer = { targetVm, cloneName ->
            vmViewModel.cloneWineContainer(targetVm, cloneName)
        },
        onUpdateWineAudioSettings = { targetVm, drv, rate, buf ->
            vmViewModel.updateWineAudioQuickSettings(targetVm, drv, rate, buf)
        },
        onPinWineHomeShortcut = { targetVm ->
            vmViewModel.pinWineContainerHomeShortcut(targetVm)
        },
        onLaunchWineAppForContainer = { targetVm, cmd ->
            vmViewModel.launchWindowsProgramInWine(targetVm, cmd)
        },
        isAdvancedMode = isAdvancedMode,
        onSnapWineWindowLeft = { wid -> vmViewModel.snapWineWindowLeft(wid) },
        onSnapWineWindowRight = { wid -> vmViewModel.snapWineWindowRight(wid) },
        onTileWineWindows = { vmViewModel.tileWineWindows() },
        onCascadeWineWindows = { vmViewModel.cascadeWineWindows() },
        onMinimizeAllWineWindows = { vmViewModel.minimizeAllWineWindows() },
        onToggleAlwaysOnTopWindow = { wid -> vmViewModel.toggleAlwaysOnTopWineWindow(wid) },
        onPlayTestSound = { cb -> vmViewModel.playWineTestSound(cb) },
        onRestartExplorer = { targetVm -> vmViewModel.restartWineExplorerDesktop(targetVm) },
        onForceKillHungApps = { targetVm, cb ->
            vmViewModel.forceKillHungWineAppsAndRestartDesktop(targetVm, cb)
        },
        onRunWineBackgroundCmd = { targetVm, cmd ->
            vmViewModel.runWineToolBackgroundCommand(targetVm, cmd)
        },
        onInstallFirefoxAndOpenUrl = { targetVm, url ->
            vmViewModel.installFirefox115EsrAndOpenUrl(targetVm, url)
        },
        safeModeCrashPrompt = safeModeCrashPrompt,
        onRelaunchSafeMode = { targetVm, prompt ->
            vmViewModel.relaunchAppInSafeMode(targetVm, prompt)
        },
        onSaveSafeMode = { targetVm, prompt ->
            vmViewModel.saveSafeModeForApp(targetVm, prompt)
        },
        onDismissSafeModePrompt = { vmViewModel.dismissSafeModeCrashPrompt() },
        detectedMissingDll = detectedMissingDll,
        onInstallMissingDllPackage = { targetVm, pkg ->
            vmViewModel.installMissingDllPackage(targetVm, pkg)
        },
        onImportCustomDll = onImportCustomDll,
        onDismissMissingDll = { vmViewModel.clearDetectedMissingDll() },
        pendingDotNetMonoPrompt = pendingDotNetMonoPrompt,
        onInstallDotNetMono = { targetVm ->
            vmViewModel.installDotNetMonoForContainer(targetVm)
        },
        onInstallWineGecko = { targetVm ->
            vmViewModel.installWineGeckoForContainer(targetVm)
        },
        onLaunchIgnoringMonoPrompt = { targetVm, cmd ->
            vmViewModel.launchDotNetAppIgnoringMonoPrompt(targetVm, cmd)
        },
        onDismissDotNetMonoPrompt = { vmViewModel.dismissPendingDotNetMonoPrompt() },
        onRunBrowserFixAll = { targetVm ->
            vmViewModel.runBrowserReadinessFixAll(targetVm)
        },
        onInstallWebCodecs = { vmViewModel.installWebVideoCodecs() },
        verifiedGpuTier = verifiedGpuTier,
        onSwitchToWineD3dOpenGl = { targetVm, prompt ->
            vmViewModel.switchContainerToWineD3dOpenGl(targetVm, prompt)
        },
        onApplyAndroid39BitMemoryFix = { targetVm, prompt ->
            vmViewModel.applyAndroid39BitMemoryFix(targetVm, prompt)
        },
        onOpenSmartAssistantForCrash = { targetVm, prompt ->
            vmViewModel.openSmartAssistantForCrash(targetVm, prompt)
        },
        onInstallRuntimePackage = { targetVm, pkg ->
            vmViewModel.installRuntimePackageInWine(targetVm, pkg)
        },
        onOpenAiAdvisor = onOpenAiAdvisor,
        onOpenGuidedDeviceSetup = {
            vmViewModel.refreshLiveRuntimeVersions()
            showGuidedDeviceSetup = true
        },
        onOpenVersionPicker = {
            vmViewModel.refreshLiveRuntimeVersions()
            showVersionPicker = true
        },
        liveRuntimeVersions = liveRuntimeVersions,
        isLoadingRuntimeVersions = isLoadingRuntimeVersions,
        installingReleaseId = installingReleaseId,
        onRefreshLiveRuntimeVersions = { vmViewModel.refreshLiveRuntimeVersions() },
        onDownloadSpecificRuntimeVersion = { rel -> vmViewModel.downloadSpecificRuntimeVersion(rel) },
        wineFileWiringReport = wineFileWiringReport,
        customImportStatus = customImportStatus,
        isCustomImportBusy = isCustomImportBusy,
        onRefreshWineWiringAudit = { vmViewModel.refreshWineFileWiringReport(focusedWineVm) },
        onAutoWireAllWineFiles = { vmViewModel.autoWireActiveWineContainer(focusedWineVm) },
        onImportCustomWineUrl = { url, target -> vmViewModel.importCustomWineUrl(url, target) },
        onPickLocalCustomWineFile = { target ->
            pendingCustomImportTarget = target
            localCustomWineFileLauncher.launch(arrayOf("*/*"))
        },
        onCaptureWineScreenshot = onCaptureWineScreenshot,
        smartAssistantContent = {
            SmartAssistantTabHost(vmViewModel = vmViewModel)
        }
    )

    if (!isImmersiveFullscreen && focusedWineVm != null && wineTab == WineWorkspaceTab.CONTAINERS) {
        SmallFloatingActionButton(
            onClick = {
                vmViewModel.refreshWineProTools(focusedWineVm)
                showWineProTools = true
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 16.dp)
                .testTag("open_wine_pro_tools_fab")
        ) {
            Icon(
                imageVector = Icons.Default.Tune,
                contentDescription = "Open Wine & Proton Pro Studio"
            )
        }
    }

    if (showWineProTools && focusedWineVm != null) {
        val currentCfg = remember(focusedWineVm.id, showWineProTools) {
            com.ruralerides.snapvm.engine.WineContainerConfigStore.loadOrCreate(context, focusedWineVm)
        }
        com.ruralerides.snapvm.ui.components.WineProToolsSheet(
            vm = focusedWineVm,
            selectedRuntime = selectedBionicWineRuntime,
            currentDllOverrides = com.ruralerides.snapvm.engine.WineProToolsEngine.formatDllOverrides(currentCfg.customDllOverrides),
            liveTasks = wineLiveTasks,
            regEntries = wineSafeRegEntries,
            regHealthy = wineSafeRegHealthy,
            backups = winePrefixBackups,
            shaderStats = wineShaderCacheStats,
            appProfiles = winePerAppProfiles,
            onDismiss = { showWineProTools = false },
            onRefresh = { vmViewModel.refreshWineProTools(focusedWineVm) },
            onSelectRuntime = { opt -> vmViewModel.switchWineProtonRuntimeAndRefresh(opt, focusedWineVm) },
            onSaveDllOverrides = { overrides -> vmViewModel.updateWineDllOverrides(focusedWineVm, overrides) },
            onKillTask = { task -> vmViewModel.killWineTask(focusedWineVm, task) },
            onUpdateRegEntry = { sec, k, v, isDw -> vmViewModel.updateWineSafeRegEntry(focusedWineVm, sec, k, v, isDw) },
            onCreateBackup = { label -> vmViewModel.createWinePrefixBackup(focusedWineVm, label) },
            onRestoreBackup = { file -> vmViewModel.restoreWinePrefixBackup(focusedWineVm, file) },
            onClearShaderCache = { vmViewModel.clearWineShaderCache(focusedWineVm) },
            onSaveAppProfile = { prof -> vmViewModel.savePerAppWineProfile(focusedWineVm, prof) },
            onDeleteAppProfile = { key -> vmViewModel.deletePerAppWineProfile(focusedWineVm, key) },
            onOpenVersionPicker = {
                showWineProTools = false
                vmViewModel.refreshLiveRuntimeVersions()
                showVersionPicker = true
            }
        )
    }

    if (showGuidedDeviceSetup) {
        com.ruralerides.snapvm.ui.components.GuidedDeviceSetupSheet(
            hostSpecs = hostSpecs,
            selectedRuntime = selectedBionicWineRuntime,
            managedAssets = managedAssets,
            liveVersions = liveRuntimeVersions,
            isLoadingVersions = isLoadingRuntimeVersions,
            versionsStatus = runtimeVersionsStatus,
            installingReleaseId = installingReleaseId,
            releaseInstallErrors = releaseInstallErrors,
            onRefreshVersions = { vmViewModel.refreshLiveRuntimeVersions() },
            onSelectInstalledSlot = { opt -> vmViewModel.switchWineProtonRuntimeAndRefresh(opt, focusedWineVm) },
            onDownloadSpecificVersion = { rel -> vmViewModel.downloadSpecificRuntimeVersion(rel) },
            onDownloadAsset = { id -> vmViewModel.downloadVmAsset(id) },
            onCancelAssetDownload = { id -> vmViewModel.cancelVmAssetDownload(id) },
            existingWineContainerName = focusedWineVm?.name,
            onApplyGuidedSetup = { goal, chosenRel, autoDl, extraAssets, createNew ->
                vmViewModel.applyGuidedDeviceSetup(
                    goal = goal,
                    chosenRelease = chosenRel,
                    targetVm = if (createNew) null else focusedWineVm,
                    autoDownloadMissing = autoDl,
                    selectedExtraAssets = extraAssets,
                    createNewContainer = createNew
                )
            },
            onDismiss = { showGuidedDeviceSetup = false }
        )
    }

    if (showVersionPicker) {
        com.ruralerides.snapvm.ui.components.WineProtonVersionPickerSheet(
            selectedRuntime = selectedBionicWineRuntime,
            managedAssets = managedAssets,
            liveVersions = liveRuntimeVersions,
            isLoadingVersions = isLoadingRuntimeVersions,
            versionsStatus = runtimeVersionsStatus,
            installingReleaseId = installingReleaseId,
            releaseInstallErrors = releaseInstallErrors,
            onRefreshVersions = { vmViewModel.refreshLiveRuntimeVersions() },
            onSelectInstalledSlot = { opt -> vmViewModel.switchWineProtonRuntimeAndRefresh(opt, focusedWineVm) },
            onDownloadSpecificVersion = { rel -> vmViewModel.downloadSpecificRuntimeVersion(rel) },
            onCancelAssetDownload = { id -> vmViewModel.cancelVmAssetDownload(id) },
            onDismiss = { showVersionPicker = false }
        )
    }
    }
}

@Composable
private fun SmartAssistantTabHost(
    vmViewModel: VmManagerViewModel
) {
    val context = LocalContext.current
    val assistantState by vmViewModel.smartAssistantState.collectAsStateWithLifecycle()
    val allVms by vmViewModel.virtualMachines.collectAsStateWithLifecycle()
    val qemuLogs by vmViewModel.consoleLogs.collectAsStateWithLifecycle()
    val wineLogs by vmViewModel.wineLogs.collectAsStateWithLifecycle()
    val apiStatus by vmViewModel.snappyApiStatus.collectAsStateWithLifecycle()
    val hostSpecs by vmViewModel.hostSpecs.collectAsStateWithLifecycle()
    val qemuExitCode by vmViewModel.lastExitCode.collectAsStateWithLifecycle()
    val wineExitCode by vmViewModel.wineLastExitCode.collectAsStateWithLifecycle()
    val vncCurrentFps by vmViewModel.vncCurrentFps.collectAsStateWithLifecycle()
    val wineLivePerfMetrics by vmViewModel.wineLivePerfMetrics.collectAsStateWithLifecycle()

    val isWineScope = assistantState.targetFilter.equals("WINE", ignoreCase = true)
    val scopedLogs = if (isWineScope) wineLogs else qemuLogs
    val scopedExitCode = if (isWineScope) wineExitCode else qemuExitCode
    val logStrings = remember(scopedLogs.size, isWineScope) {
        scopedLogs.takeLast(80).map { "[${it.stream}] ${it.text}" }
    }

    SmartAssistantScreen(
        state = assistantState,
        containers = allVms,
        liveLogCount = scopedLogs.size,
        onSelectSection = { section -> vmViewModel.selectSmartAssistantSection(section) },
        onRefresh = { targetVm -> vmViewModel.refreshSmartAssistant(targetVm) },
        onApplyFix = { targetVm, action -> vmViewModel.applySmartAssistantFix(targetVm, action) },
        onRepairAll = { targetVm -> vmViewModel.repairAllSmartAssistantIssues(targetVm) },
        onApplyPreset = { targetVm, presetId -> vmViewModel.applySmartAssistantPreset(targetVm, presetId) },
        onInspectFile = { targetVm, file -> vmViewModel.inspectSmartAssistantExecutable(targetVm, file) },
        onInspectUri = { targetVm, uri -> vmViewModel.inspectSmartAssistantUri(targetVm, uri) },
        onLaunchInspected = { targetVm, report -> vmViewModel.launchInspectedExecutable(targetVm, report) },
        onSendQuery = { targetVm, query -> vmViewModel.sendSmartAssistantQuery(targetVm, query) },
        onClearChat = { vmViewModel.clearSmartAssistantChat() },
        apiStatus = apiStatus,
        onCheckApiStatus = { vmViewModel.checkSnappyApiOnlineStatus() },
        onSelectTargetFilter = { filter -> vmViewModel.setSmartAssistantTargetFilter(filter) },
        recentLogLines = logStrings,
        lastExitCode = scopedExitCode,
        liveFps = if (isWineScope) wineLivePerfMetrics.fps else vncCurrentFps.toFloat(),
        hostSpecs = hostSpecs,
        captureViewerBitmap = {
            if (isWineScope) {
                vmViewModel.wineX11Framebuffer.value?.asAndroidBitmap()
            } else {
                vmViewModel.displayVncClient.latestNativeBitmap()
            }
        },
        onAutoOptimizeVm = { targetVm -> vmViewModel.autoOptimizeVm(targetVm) },
        onUpdateVmEntity = { updated -> vmViewModel.updateVmEntityFromAi(updated) },
        onVmActionCallback = { actionId, targetVm -> vmViewModel.handleVmAiAction(actionId, targetVm) },
        onCreateFromNaturalLanguage = { prompt -> vmViewModel.createEnvironmentFromNaturalLanguage(prompt) },
        onAnalyzeLiveScreen = { targetVm -> vmViewModel.analyzeActiveScreenWithSnappy(targetVm) },
        onStartVoiceCommand = { targetVm ->
            vmViewModel.startVoiceCopilotForEntity(targetVm) {
                if (targetVm != null && com.ruralerides.snapvm.engine.EngineModeRouter.isWineContainer(targetVm)) {
                    vmViewModel.wineX11Framebuffer.value?.asAndroidBitmap()
                } else {
                    vmViewModel.displayVncClient.latestNativeBitmap()
                }
            }
        },
        onExportDiagnosticReport = { vmViewModel.exportFullSystemDiagnostic(context) }
    )
}

