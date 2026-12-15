package com.ruralerides.snapvm.ui.components

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.WineAppTileCoordinator
import com.ruralerides.snapvm.engine.WineAppTileModel
import com.ruralerides.snapvm.viewmodel.VmManagerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Unified modal sheet and SAF picker bridge for SnapVM Studio v76.0 Ultra Suite.
 * Coordinates App Tiles, QMP Hotplug / Snapshot Diffs, LAN & QR Drop, and Voice Co-Pilot / Vision.
 */
@Composable
fun UltraSuiteOverlayHost(
    vmViewModel: VmManagerViewModel,
    activeEntity: VirtualMachineEntity?,
    isWineMode: Boolean,
    onCaptureViewerBitmap: () -> Bitmap?,
    showAppTilesSheet: Boolean,
    onDismissAppTilesSheet: () -> Unit,
    showQmpDeckSheet: Boolean,
    onDismissQmpDeckSheet: () -> Unit,
    showLanDropSheet: Boolean,
    onDismissLanDropSheet: () -> Unit,
    showVoiceVisionSheet: Boolean,
    onDismissVoiceVisionSheet: () -> Unit,
    onLaunchGuestCommand: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val liveInspector by vmViewModel.liveInspector.collectAsStateWithLifecycle()
    val snapshots by vmViewModel.snapshots.collectAsStateWithLifecycle()
    val lanPeers by vmViewModel.lanNsdPeers.collectAsStateWithLifecycle()
    val lanDiscovering by vmViewModel.lanNsdDiscovering.collectAsStateWithLifecycle()
    val lanAdvertising by vmViewModel.lanNsdAdvertising.collectAsStateWithLifecycle()
    val lanStatus by vmViewModel.lanNsdStatus.collectAsStateWithLifecycle()
    val shareRunning by vmViewModel.shareServerRunning.collectAsStateWithLifecycle()
    val shareLanMode by vmViewModel.shareServerLanMode.collectAsStateWithLifecycle()
    val lanDropUrl by vmViewModel.shareServerLanUrl.collectAsStateWithLifecycle()
    val lanDropToken by vmViewModel.shareServerAccessToken.collectAsStateWithLifecycle()
    val guestWebDavPath by vmViewModel.shareServerWebDavPath.collectAsStateWithLifecycle()
    val sharedFiles by vmViewModel.shareServerFiles.collectAsStateWithLifecycle()
    val voiceState by vmViewModel.voiceCopilotState.collectAsStateWithLifecycle()
    val ultraAiResponse by vmViewModel.ultraAiLatestResponse.collectAsStateWithLifecycle()
    val ultraAiBusy by vmViewModel.ultraAiBusy.collectAsStateWithLifecycle()

    var tilesRefreshTick by remember { mutableIntStateOf(0) }

    val isoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vmViewModel.hotSwapCdromIso(uri)
        }
    }

    val usbPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vmViewModel.hotPlugUsbFileViaQmp(uri)
        }
    }

    val dropUploadPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vmViewModel.uploadUriToShareServer(uri)
        }
    }

    val wineAppTiles by produceState<List<WineAppTileModel>>(
        initialValue = emptyList(),
        activeEntity?.id,
        showAppTilesSheet,
        tilesRefreshTick
    ) {
        if (activeEntity != null) {
            value = withContext(Dispatchers.IO) {
                val prefixDir = File(context.filesDir, "wine_prefix_vm_${activeEntity.id}")
                WineAppTileCoordinator.loadAppTiles(context.filesDir, activeEntity.id, prefixDir)
            }
        }
    }

    val autoTuneProposal = remember(activeEntity, ultraAiResponse) {
        val telemetry = vmViewModel.buildQuickTelemetryForEntity(activeEntity)
        com.ruralerides.snapvm.engine.SnappyVoiceAndAutoTunerEngine.evaluateLiveAutoTuneProposal(telemetry)
    }

    if (showAppTilesSheet && activeEntity != null) {
        WineAppTilesSheet(
            containerName = activeEntity.name,
            tiles = wineAppTiles,
            onDismiss = onDismissAppTilesSheet,
            onRefreshTiles = { tilesRefreshTick++ },
            onLaunchAppTile = { tile ->
                onDismissAppTilesSheet()
                if (onLaunchGuestCommand != null) {
                    onLaunchGuestCommand(tile.app.guestCommand)
                } else {
                    vmViewModel.launchWindowsProgramInWine(activeEntity, tile.app.guestCommand)
                }
            },
            onAutoProfileAppTile = { tile ->
                scope.launch(Dispatchers.IO) {
                    val prefixDir = File(context.filesDir, "wine_prefix_vm_${activeEntity.id}")
                    WineAppTileCoordinator.synthesizeAndSaveProfileForApp(
                        filesDir = context.filesDir,
                        prefixDir = prefixDir,
                        containerId = activeEntity.id,
                        app = tile.app
                    )
                    tilesRefreshTick++
                }
            },
            onPinAppTileToHome = { tile ->
                vmViewModel.pinWineAppTileToHome(context, activeEntity, tile.app)
            }
        )
    }

    if (showQmpDeckSheet) {
        QmpHotplugAndSnapshotDiffSheet(
            vm = activeEntity,
            inspector = liveInspector,
            snapshots = snapshots,
            onDismiss = onDismissQmpDeckSheet,
            onRefreshInspector = { vmViewModel.refreshLiveInspector() },
            onSwapCdromIso = { isoPicker.launch(arrayOf("*/*")) },
            onEjectCdrom = { vmViewModel.ejectActiveIsoViaQmp() },
            onPlugUsbImage = { usbPicker.launch(arrayOf("*/*")) },
            onUnplugUsb = { vmViewModel.hotUnplugUsbViaQmp() },
            onToggleNicLink = { up -> vmViewModel.setGuestNicLink(up) },
            onApplyBalloonMb = { mb -> vmViewModel.setBalloonMemoryViaQmp(mb) },
            onSaveSnapshot = { tag ->
                activeEntity?.let { vm ->
                    vmViewModel.createSnapshot(vm.id, tag, "QMP Live Hotplug Snapshot")
                }
            },
            onLoadSnapshot = { snap -> vmViewModel.restoreSnapshot(snap) },
            onDeleteSnapshot = { snap -> vmViewModel.deleteSnapshot(snap) }
        )
    }

    if (showLanDropSheet) {
        LanDiscoveryAndDropSheet(
            peers = lanPeers,
            isDiscovering = lanDiscovering,
            isAdvertising = lanAdvertising,
            nsdStatusText = lanStatus,
            shareRunning = shareRunning,
            shareLanMode = shareLanMode,
            lanDropUrl = lanDropUrl,
            lanDropToken = lanDropToken,
            guestWebDavPath = guestWebDavPath,
            sharedFiles = sharedFiles,
            onDismiss = onDismissLanDropSheet,
            onToggleDiscovery = { enable -> vmViewModel.toggleLanNsdDiscovery(enable) },
            onToggleLanDropServer = { enable -> vmViewModel.toggleLanDropPortal(enable) },
            onUploadFileToDrop = { dropUploadPicker.launch(arrayOf("*/*")) },
            onDeleteDropFile = { fileItem -> vmViewModel.deleteShareServerFile(fileItem.relativePath) },
            onConnectLanPeer = { peer -> vmViewModel.openLanPeer(context, peer) }
        )
    }

    if (showVoiceVisionSheet) {
        SnappyVoiceAndVisionSheet(
            title = if (isWineMode) "Wine Co-Pilot & Vision" else "SnapVM Co-Pilot & Vision",
            voiceState = voiceState,
            autoTuneProposal = autoTuneProposal,
            latestResponse = ultraAiResponse,
            isBusy = ultraAiBusy,
            onDismiss = onDismissVoiceVisionSheet,
            onStartVoiceQuery = {
                vmViewModel.startVoiceCopilotForEntity(activeEntity, onCaptureViewerBitmap)
            },
            onStopVoiceQuery = { vmViewModel.stopVoiceCopilot() },
            onToggleSpeakLatest = { vmViewModel.toggleSpeakLatestUltraSummary() },
            onInspectLiveScreen = {
                vmViewModel.inspectLiveScreenWithVision(activeEntity, onCaptureViewerBitmap())
            },
            onApplyAutoTune = { vmViewModel.runLiveAutoTuner(activeEntity) },
            onRollbackLastPlaybook = {
                if (activeEntity != null) {
                    vmViewModel.rollbackLastSnappyPlaybook(activeEntity)
                }
            }
        )
    }
}
