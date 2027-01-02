package com.ruralerides.snapvm.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.DexTrackpadController
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.ExternalDisplayHelper
import com.ruralerides.snapvm.engine.QemuDiskCreator
import com.ruralerides.snapvm.engine.SnapDeckAndSiliconEngine
import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.SnapEndgameSuiteEngine
import com.ruralerides.snapvm.engine.SnapGpuDriverManager
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapPowerAndStorageSuiteEngine
import com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine
import com.ruralerides.snapvm.engine.SnapVmFramePacer
import com.ruralerides.snapvm.engine.SnapWorkstationEcosystemEngine
import com.ruralerides.snapvm.engine.TactileHapticsEngine
import com.ruralerides.snapvm.engine.UniversalDeviceProfiler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private val SuiteBg = Color(0xFF0A0F16)
private val SuiteCard = Color(0xFF111827)
private val SuiteBorder = Color(0xFF1F2937)
private val SuiteAccent = Color(0xFF38BDF8)
private val SuiteGreen = Color(0xFF22C55E)
private val SuiteAmber = Color(0xFFF59E0B)
private val SuiteRed = Color(0xFFEF4444)

enum class SnapSuiteTab(val label: String) {
    SNAPDECK("SnapDeck"),
    POWER("Power"),
    STORAGE("Storage"),
    DOCTOR("Doctor"),
    REMOTE("Remote"),
    SNAPFLOW("SnapFlow")
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText(label, text))
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SnapSuiteDashboardSheet(
    deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile?,
    initialTab: SnapSuiteTab = SnapSuiteTab.SNAPDECK,
    onDismiss: () -> Unit,
    onExecuteFlowAction: (SnapWorkstationEcosystemEngine.FlowAction) -> Unit,
    onStatusMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var statusText by remember { mutableStateOf<String?>(null) }

    // Live data state (loaded strictly on Dispatchers.IO)
    var monitorProfiles by remember { mutableStateOf<List<SnapDeckAndSiliconEngine.MonitorProfileBinding>>(emptyList()) }
    var externalDisplays by remember { mutableStateOf(emptyList<com.ruralerides.snapvm.engine.ExternalDisplayInfo>()) }
    var bridgeDescriptor by remember { mutableStateOf<SnapDeckAndSiliconEngine.PcBridgeSessionDescriptor?>(null) }
    var powerTelemetry by remember { mutableStateOf<SnapPowerAndStorageSuiteEngine.LivePowerTelemetry?>(null) }
    var treemap by remember { mutableStateOf<SnapPowerAndStorageSuiteEngine.TreemapScanReport?>(null) }
    var qcowReports by remember { mutableStateOf<List<SnapPowerAndStorageSuiteEngine.Qcow2HeaderInfo>>(emptyList()) }
    var signal9Report by remember { mutableStateOf<SnapDeckAndSiliconEngine.PhantomProcessDoctorReport?>(null) }
    var privacyReport by remember { mutableStateOf<SnapDeckAndSiliconEngine.PrivacyShieldReport?>(null) }
    var remoteProfiles by remember { mutableStateOf<List<SnapWorkstationEcosystemEngine.RemoteEndpointProfile>>(emptyList()) }
    var remoteProbeResults by remember { mutableStateOf<Map<String, Pair<Boolean, Long>>>(emptyMap()) }
    var hwBridge by remember { mutableStateOf<SnapWorkstationEcosystemEngine.HardwareBridgeSnapshot?>(null) }
    var hwPrefs by remember { mutableStateOf(SnapWorkstationEcosystemEngine.HardwareBridgePrefs()) }
    var flowRules by remember { mutableStateOf<List<SnapWorkstationEcosystemEngine.SnapFlowRule>>(emptyList()) }
    var verifyJson by remember { mutableStateOf("") }
    var webBridgeRunning by remember { mutableStateOf(SnapDeckAndSiliconEngine.SnapDeckWebBridgeServer.isRunning) }
    var showTrackpadDeck by remember { mutableStateOf(false) }
    var trackpadAccumX by remember { mutableStateOf(0f) }
    var trackpadAccumY by remember { mutableStateOf(0f) }
    var trackpadLastEvent by remember { mutableStateOf("Touch & drag inside pad") }
    var compactingDiskPath by remember { mutableStateOf<String?>(null) }
    var pendingOffloadSourceFile by remember { mutableStateOf<File?>(null) }
    var refreshTick by remember { mutableStateOf(0) }
    var selfCheckReport by remember { mutableStateOf<SnapSystemReadinessAndSelfCheckEngine.SystemSelfCheckReport?>(null) }
    var runningSelfCheck by remember { mutableStateOf(false) }
    val haptics = remember(context) { TactileHapticsEngine(context) }

    val offloadCreateDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { destUri: Uri? ->
        val srcFile = pendingOffloadSourceFile
        pendingOffloadSourceFile = null
        if (destUri != null && srcFile != null) {
            scope.launch {
                statusText = "Offloading ${srcFile.name} with SHA-256 verification..."
                val resultMsg = withContext(Dispatchers.IO) {
                    runCatching {
                        val sha = SnapPowerAndStorageSuiteEngine.sha256OfFile(srcFile)
                        val outStream = context.contentResolver.openOutputStream(destUri)
                            ?: return@runCatching "Could not open destination URI for ${srcFile.name}"
                        outStream.use { out ->
                            srcFile.inputStream().use { inp -> inp.copyTo(out) }
                        }
                        val verifySha = context.contentResolver.openInputStream(destUri)?.use { inp ->
                            val md = java.security.MessageDigest.getInstance("SHA-256")
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = inp.read(buf)
                                if (n <= 0) break
                                md.update(buf, 0, n)
                            }
                            md.digest().joinToString("") { "%02x".format(it) }
                        }
                        if (verifySha == sha) {
                            "Offloaded ${srcFile.name} • SHA-256 verified (${sha.take(12)}…)"
                        } else {
                            "Warning: SHA-256 mismatch while offloading ${srcFile.name}"
                        }
                    }.getOrElse { "Offload failed: ${it.message}" }
                }
                statusText = resultMsg
                onStatusMessage(resultMsg)
            }
        }
    }

    val importVerifiedFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                statusText = "Importing & SHA-256 verifying file..."
                val msg = withContext(Dispatchers.IO) {
                    runCatching {
                        val displayName = uri.lastPathSegment?.substringAfterLast('/')?.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                            ?.ifBlank { "offloaded_${System.currentTimeMillis()}.bin" }
                            ?: "offloaded_${System.currentTimeMillis()}.bin"
                        val staging = File(context.cacheDir, ".stage_$displayName")
                        context.contentResolver.openInputStream(uri)?.use { inp ->
                            staging.outputStream().use { out -> inp.copyTo(out) }
                        } ?: return@runCatching "Could not read selected file."
                        val dest = File(File(context.filesDir, "offload_verified"), displayName)
                        val res = SnapPowerAndStorageSuiteEngine.copyFileWithSha256Verify(
                            source = staging,
                            destination = dest,
                            deleteSourceAfterVerify = true
                        )
                        if (res.verifiedMatch) {
                            "Verified copy saved: ${res.destination.name} (${SnapPowerAndStorageSuiteEngine.formatBytesHuman(res.bytesCopied)}, SHA-256 ${res.sha256Hex.take(12)}…)"
                        } else {
                            "SHA-256 verification failed for $displayName"
                        }
                    }.getOrElse { "Import error: ${it.message}" }
                }
                statusText = msg
                refreshTick++
            }
        }
    }

    val exportStudioZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { destUri: Uri? ->
        if (destUri != null) {
            scope.launch {
                statusText = "Exporting Full Studio Profile (.zip) with SHA-256 manifest..."
                val msg = withContext(Dispatchers.IO) {
                    val tmpZip = File(context.cacheDir, "snapvm_studio_export_${System.currentTimeMillis()}.zip")
                    try {
                        val res = SnapEndgameSuiteEngine.exportFullStudioBackup(context.filesDir, tmpZip).getOrThrow()
                        context.contentResolver.openOutputStream(destUri)?.use { out ->
                            tmpZip.inputStream().use { inp -> inp.copyTo(out) }
                        } ?: return@withContext "Could not open destination URI for Studio backup."
                        "Exported ${res.entriesPacked} file(s) (${SnapPowerAndStorageSuiteEngine.formatBytesHuman(res.totalBytes)}, manifest ${res.manifestSha256.take(10)}…)."
                    } catch (t: Throwable) {
                        "Studio export failed: ${t.message}"
                    } finally {
                        tmpZip.delete()
                    }
                }
                statusText = msg
                onStatusMessage(msg)
            }
        }
    }

    val importStudioZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                statusText = "Verifying & importing Full Studio Profile (.zip)..."
                val msg = withContext(Dispatchers.IO) {
                    val tmpZip = File(context.cacheDir, "snapvm_studio_import_${System.currentTimeMillis()}.zip")
                    try {
                        context.contentResolver.openInputStream(uri)?.use { inp ->
                            tmpZip.outputStream().use { out -> inp.copyTo(out) }
                        } ?: return@withContext "Could not open selected backup .zip."
                        val res = SnapEndgameSuiteEngine.importFullStudioBackup(tmpZip, context.filesDir).getOrThrow()
                        "Restored ${res.entriesRestored} verified file(s) (skipped ${res.skippedEntries})."
                    } catch (t: Throwable) {
                        "Studio import rejected: ${t.message}"
                    } finally {
                        tmpZip.delete()
                    }
                }
                statusText = msg
                onStatusMessage(msg)
                refreshTick++
            }
        }
    }

    // New remote bookmark form state
    var newRemLabel by remember { mutableStateOf("") }
    var newRemHost by remember { mutableStateOf("") }
    var newRemPort by remember { mutableStateOf("22") }
    var newRemUser by remember { mutableStateOf("") }
    var newRemProto by remember { mutableStateOf(SnapWorkstationEcosystemEngine.RemoteProtocol.SSH) }

    val siliconAudit = remember(deviceProfile) {
        SnapDeckAndSiliconEngine.auditSiliconCapabilities(
            totalRamGb = (deviceProfile?.totalRamMb ?: 8192L) / 1024.0,
            pageSizeBytes = deviceProfile?.kernel?.pageSizeBytes?.toInt() ?: 4096,
            gpuRenderer = deviceProfile?.gpuRendererRaw ?: "Auto"
        )
    }

    fun refreshAll() {
        scope.launch {
            externalDisplays = ExternalDisplayHelper.listExternalDisplays(context)
            powerTelemetry = withContext(Dispatchers.IO) { SnapPowerAndStorageSuiteEngine.readLivePowerTelemetry(context) }
            val loadedMonitors = withContext(Dispatchers.IO) { SnapDeckAndSiliconEngine.loadMonitorProfiles(context.filesDir) }
            monitorProfiles = loadedMonitors
            val bridge = withContext(Dispatchers.IO) { SnapDeckAndSiliconEngine.buildPcBridgeDescriptor() }
            bridgeDescriptor = bridge
            val scan = withContext(Dispatchers.IO) { SnapPowerAndStorageSuiteEngine.scanStorageTreemap(context.filesDir) }
            treemap = scan
            val qcows = withContext(Dispatchers.IO) {
                listOf(File(context.filesDir, "vm_disks"), File(context.filesDir, "disks"), context.filesDir)
                    .flatMap { d -> d.listFiles()?.filter { it.isFile && it.name.endsWith(".qcow2", true) }.orEmpty() }
                    .distinctBy { it.absolutePath }
                    .map { SnapPowerAndStorageSuiteEngine.inspectQcow2Header(it) }
            }
            qcowReports = qcows
            val s9 = withContext(Dispatchers.IO) { SnapDeckAndSiliconEngine.inspectPhantomProcessStatus(context) }
            signal9Report = s9
            val perms = runCatching {
                val pi = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
                pi.requestedPermissions?.toSet().orEmpty()
            }.getOrDefault(emptySet())
            val priv = SnapDeckAndSiliconEngine.runPrivacyShieldAudit(perms)
            privacyReport = priv
            remoteProfiles = withContext(Dispatchers.IO) { SnapWorkstationEcosystemEngine.loadRemoteProfiles(context.filesDir) }
            val loadedPrefs = withContext(Dispatchers.IO) { SnapWorkstationEcosystemEngine.loadHardwareBridgePrefs(context.filesDir) }
            hwPrefs = loadedPrefs
            hwBridge = SnapWorkstationEcosystemEngine.readHardwareBridgeSnapshot(
                context = context,
                clipboardBridgeEnabled = loadedPrefs.clipboardBridgeEnabled,
                notificationMirrorEnabled = loadedPrefs.notificationMirrorEnabled
            )
            webBridgeRunning = SnapDeckAndSiliconEngine.SnapDeckWebBridgeServer.isRunning
            SnapDeckAndSiliconEngine.SnapDeckWebBridgeServer.activeDescriptor?.let { bridgeDescriptor = it }
            flowRules = withContext(Dispatchers.IO) { SnapWorkstationEcosystemEngine.loadSnapFlowRules(context.filesDir) }
            val activeCount = SnapDisplayPortPool.activeSessions.value.size
            verifyJson = SnapWorkstationEcosystemEngine.buildSnapVerifyReportJson(
                silicon = siliconAudit,
                signal9 = s9,
                privacy = priv,
                storageTotalBytes = scan.totalBytes,
                activeSessionsCount = activeCount
            )
        }
    }

    LaunchedEffect(refreshTick) { refreshAll() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SuiteBg
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .testTag("snap_suite_dashboard_sheet")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("SnapVM Suite Controls", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC))
                    Text("Local-first • Zero ads • Zero trackers", fontSize = 11.sp, color = SuiteGreen, fontFamily = FontFamily.Monospace)
                }
                IconButton(onClick = { refreshAll() }, modifier = Modifier.testTag("suite_refresh_btn")) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Suite Diagnostics", tint = SuiteAccent)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("suite_close_btn")) {
                    Icon(Icons.Default.Close, contentDescription = "Close Suite Sheet", tint = Color(0xFFE2E8F0))
                }
            }

            statusText?.let { msg ->
                Surface(
                    color = SuiteCard,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, SuiteAccent.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Text(msg, color = Color(0xFFE2E8F0), fontSize = 11.sp, modifier = Modifier.padding(8.dp))
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SnapSuiteTab.entries.forEach { tab ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        label = { Text(tab.label, fontSize = 12.sp, fontWeight = if (activeTab == tab) FontWeight.Bold else FontWeight.Medium) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("suite_tab_${tab.name.lowercase()}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SuiteAccent.copy(alpha = 0.22f),
                            selectedLabelColor = SuiteAccent
                        )
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (activeTab) {
                    SnapSuiteTab.SNAPDECK -> {
                        item {
                            SuiteSectionCard("Universal Silicon Capability Audit", Icons.Default.Memory) {
                                Text("${siliconAudit.tierLabel} • Score ${siliconAudit.tierScore}/100", color = SuiteGreen, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "ABI: ${siliconAudit.abi} • Cores: ${siliconAudit.cpuCores} • RAM: ${"%.1f".format(Locale.ROOT, siliconAudit.totalRamGb)} GB • Page: ${siliconAudit.pageSizeBytes}B",
                                    color = Color(0xFFCBD5E1), fontSize = 11.sp, fontFamily = FontFamily.Monospace
                                )
                                val compat = SnapGpuDriverManager.resolveGpuCompatProfile(siliconAudit.gpuRenderer)
                                Text(
                                    "GPU: ${siliconAudit.gpuRenderer} → ${siliconAudit.recommendedDriverFamily.label}",
                                    color = SuiteAccent, fontSize = 11.sp
                                )
                                Spacer(Modifier.height(4.dp))
                                Surface(
                                    color = if (compat.profile == SnapGpuDriverManager.GpuCompatProfile.ADRENO) Color(0xFF0C2A3E) else Color(0xFF3B2A0C),
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (compat.profile == SnapGpuDriverManager.GpuCompatProfile.ADRENO) SuiteAccent else SuiteAmber
                                    ),
                                    modifier = Modifier.fillMaxWidth().testTag("suite_gpu_compat_badge")
                                ) {
                                    Text(
                                        "${compat.badgeLabel} • ${compat.summary}",
                                        color = if (compat.profile == SnapGpuDriverManager.GpuCompatProfile.ADRENO) Color(0xFF7DD3FC) else Color(0xFFFDE68A),
                                        fontSize = 10.sp,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "KVM: ${if (siliconAudit.kvmAvailable) "Available" else "Unavailable (TCG fallback)"} • FEXCore: ${if (siliconAudit.fexCoreSupported) "Supported" else "No"}",
                                    color = Color(0xFF94A3B8), fontSize = 11.sp
                                )
                            }
                        }
                        item {
                            SuiteSectionCard("SnapDeck Unlimited • External Display Profiles", Icons.Default.DesktopWindows) {
                                if (externalDisplays.isEmpty()) {
                                    Text("No external monitor detected right now. Connect USB-C HDMI/DP or configure a default preset below.", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                } else {
                                    externalDisplays.forEach { disp ->
                                        val best = SnapDeckAndSiliconEngine.selectBestPresetForResolution(disp.widthPx, disp.heightPx, disp.refreshRateHz)
                                        Text("${disp.name} (${disp.widthPx}×${disp.heightPx} @ ${disp.refreshRateHz.toInt()}Hz) → Recommended: ${best.label}", color = SuiteAccent, fontSize = 11.sp)
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    val savedDefault = monitorProfiles.firstOrNull { it.displayKey == "default" }?.presetId
                                    SnapDeckAndSiliconEngine.DisplayPreset.entries.forEach { preset ->
                                        FilterChip(
                                            selected = savedDefault == preset.id,
                                            onClick = {
                                                scope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        SnapDeckAndSiliconEngine.saveMonitorProfile(
                                                            context.filesDir,
                                                            SnapDeckAndSiliconEngine.MonitorProfileBinding(
                                                                displayKey = "default",
                                                                displayName = "Default External Display",
                                                                presetId = preset.id
                                                            )
                                                        )
                                                        monitorProfiles = SnapDeckAndSiliconEngine.loadMonitorProfiles(context.filesDir)
                                                    }
                                                    statusText = "Saved SnapDeck preset: ${preset.label}"
                                                }
                                            },
                                            label = { Text(preset.label, fontSize = 10.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                            }
                        }
                        item {
                            bridgeDescriptor?.let { br ->
                                SuiteSectionCard("SnapDeX-for-PC Local Bridge", Icons.Default.Dns) {
                                    Text(
                                        if (webBridgeRunning) "LIVE HTTP BRIDGE • Token-Authenticated" else "Stopped • Start to expose LAN/loopback session page",
                                        color = if (webBridgeRunning) SuiteGreen else SuiteAmber,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text("VNC: ${br.vncUri}", color = Color(0xFFE2E8F0), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                                    Text("Web: ${br.browserUrl}", color = SuiteAccent, fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        if (br.isLocalPrivateSubnet) "Verified private LAN / loopback subnet." else "Warning: non-private IP detected.",
                                        color = if (br.isLocalPrivateSubnet) SuiteGreen else SuiteAmber, fontSize = 11.sp
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    if (webBridgeRunning) {
                                                        withContext(Dispatchers.IO) {
                                                            SnapDeckAndSiliconEngine.SnapDeckWebBridgeServer.stop()
                                                        }
                                                        webBridgeRunning = false
                                                        statusText = "Stopped SnapDeX local HTTP bridge."
                                                    } else {
                                                        val res = withContext(Dispatchers.IO) {
                                                            SnapDeckAndSiliconEngine.SnapDeckWebBridgeServer.start(
                                                                vncPort = br.vncPort,
                                                                webBridgePort = 6080
                                                            )
                                                        }
                                                        res.onSuccess { active ->
                                                            bridgeDescriptor = active
                                                            webBridgeRunning = true
                                                            statusText = "SnapDeX HTTP bridge live on port ${active.webBridgePort} (token required)."
                                                        }.onFailure { err ->
                                                            statusText = "Could not start bridge: ${err.message}"
                                                        }
                                                    }
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("snapdeck_toggle_bridge_btn"),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (webBridgeRunning) SuiteRed else SuiteGreen,
                                                contentColor = Color(0xFF04121C)
                                            )
                                        ) {
                                            Text(if (webBridgeRunning) "Stop Bridge" else "Start Bridge", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                val tokenUrl = "http://${br.lanIp}:${br.webBridgePort}/?token=${br.sessionToken}"
                                                copyToClipboard(context, "SnapDeX Bridge URL", tokenUrl)
                                                statusText = "Copied token-authenticated LAN bridge URL."
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("snapdeck_copy_bridge_btn")
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy Bridge URL", modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Copy URL", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            SuiteSectionCard("Phone Trackpad Deck (Precision Curve)", Icons.Default.DesktopWindows) {
                                Text("Turns this phone into an accelerated laptop trackpad with tap-to-click haptics.", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                Spacer(Modifier.height(6.dp))
                                OutlinedButton(
                                    onClick = { showTrackpadDeck = !showTrackpadDeck },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("snapdeck_trackpad_toggle_btn")
                                ) {
                                    Text(if (showTrackpadDeck) "Hide Trackpad Pad" else "Open Phone Trackpad Deck", fontSize = 12.sp)
                                }
                                if (showTrackpadDeck) {
                                    Spacer(Modifier.height(8.dp))
                                    Surface(
                                        color = Color(0xFF06090D),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, SuiteAccent.copy(alpha = 0.6f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(150.dp)
                                            .testTag("snapdeck_trackpad_surface")
                                            .pointerInput(Unit) {
                                                detectDragGestures { change, dragAmount ->
                                                    change.consume()
                                                    val delta = DexTrackpadController.transformPointerDelta(dragAmount.x, dragAmount.y)
                                                    trackpadAccumX += delta.dx
                                                    trackpadAccumY += delta.dy
                                                    trackpadLastEvent = "Δx=${"%.1f".format(Locale.ROOT, delta.dx)} Δy=${"%.1f".format(Locale.ROOT, delta.dy)}"
                                                }
                                            }
                                            .clickable {
                                                haptics.performKeyClick()
                                                trackpadLastEvent = "Left Click (Tap)"
                                            }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text("TRACKPAD ACTIVE", color = SuiteAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                                Text(trackpadLastEvent, color = Color(0xFFE2E8F0), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                                Text(
                                                    "Cursor: (${trackpadAccumX.toInt()}, ${trackpadAccumY.toInt()})",
                                                    color = Color(0xFF64748B), fontSize = 10.sp, fontFamily = FontFamily.Monospace
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedButton(
                                            onClick = {
                                                haptics.performKeyClick()
                                                trackpadLastEvent = "Left Click"
                                            },
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                        ) { Text("Left", fontSize = 11.sp) }
                                        OutlinedButton(
                                            onClick = {
                                                haptics.performGamepadTrigger(heavy = false)
                                                trackpadLastEvent = "Right Click"
                                            },
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                        ) { Text("Right", fontSize = 11.sp) }
                                        OutlinedButton(
                                            onClick = {
                                                trackpadAccumX = 0f; trackpadAccumY = 0f
                                                trackpadLastEvent = "Centered (0, 0)"
                                            },
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                        ) { Text("Reset", fontSize = 11.sp) }
                                    }
                                }
                            }
                        }
                    }

                    SnapSuiteTab.POWER -> {
                        item {
                            val pt = powerTelemetry
                            val pacerMode = remember { SnapVmFramePacer.loadMode(context) }
                            SuiteSectionCard("SnapPower Live Telemetry & Cruise Control", Icons.Default.BatteryChargingFull) {
                                if (pt == null) {
                                    Text("Reading BatteryManager telemetry...", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                } else {
                                    val color = when (pt.cruiseAction) {
                                        SnapPowerAndStorageSuiteEngine.CruiseControlAction.NORMAL -> SuiteGreen
                                        SnapPowerAndStorageSuiteEngine.CruiseControlAction.PAUSE_BG_DOWNLOADS,
                                        SnapPowerAndStorageSuiteEngine.CruiseControlAction.CAP_FPS_40 -> SuiteAmber
                                        else -> SuiteRed
                                    }
                                    val targetFps = SnapVmFramePacer.resolveEffectiveTargetFps(pacerMode, pt.batteryTempC ?: 34f)
                                    Text(pt.cruiseAction.label, color = color, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Spacer(Modifier.height(6.dp))
                                    Text("Battery: ${pt.batteryPercent}% (${if (pt.isCharging) "Charging" else "Discharging"})", color = Color(0xFFE2E8F0), fontSize = 12.sp)
                                    Text(
                                        "Live Draw: ${pt.powerWatts?.let { "%.2f W".format(Locale.ROOT, it) } ?: "Unavailable on host"}  •  ${pt.currentMa?.let { "${it} mA" } ?: "—"}  •  ${pt.voltageMv?.let { "${it} mV" } ?: "—"}",
                                        color = SuiteAccent, fontSize = 11.sp, fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        "Temp: ${pt.batteryTempC?.let { "%.1f °C".format(Locale.ROOT, it) } ?: "Unavailable"}  •  Temp Margin: ${pt.thermalHeadroomC?.let { "%.1f °C".format(Locale.ROOT, it) } ?: "—"}",
                                        color = Color(0xFFCBD5E1), fontSize = 11.sp, fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        "OS ThermalHeadroom(10s): ${pt.thermalHeadroomScore?.let { "%.2f (1.0 = limit)".format(Locale.ROOT, it) } ?: "Unavailable (API 30+ / HAL)"}",
                                        color = if ((pt.thermalHeadroomScore ?: 0f) >= 0.9f) SuiteAmber else SuiteGreen,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        "Frame Pacer: ${pacerMode.label} → Target ${if (targetFps <= 0) "Unlocked" else "$targetFps FPS"} (1% Low shown live inside active X11/QEMU HUD)",
                                        color = Color(0xFF94A3B8), fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }

                    SnapSuiteTab.STORAGE -> {
                        item {
                            val tm = treemap
                            SuiteSectionCard("SnapStorage Treemap (Symlink-Safe)", Icons.Default.Storage) {
                                if (tm == null) {
                                    Text("Scanning app storage without following symlinks...", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                } else {
                                    Text(
                                        "Total: ${SnapPowerAndStorageSuiteEngine.formatBytesHuman(tm.totalBytes)} across ${tm.totalFiles} files",
                                        color = SuiteAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    tm.buckets.forEach { b ->
                                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(b.category.label, color = Color(0xFFE2E8F0), fontSize = 11.sp)
                                                Text("${SnapPowerAndStorageSuiteEngine.formatBytesHuman(b.bytes)} (${"%.0f".format(Locale.ROOT, b.percentOfTotal)}%)", color = Color(0xFF94A3B8), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                            }
                                            LinearProgressIndicator(
                                                progress = { (b.percentOfTotal / 100f).coerceIn(0f, 1f) },
                                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                                color = SuiteAccent,
                                                trackColor = Color(0xFF1E293B)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                withContext(Dispatchers.IO) {
                                                    SnapLinuxHardeningAndProvisionEngine.scrubStartupOrphans(context.filesDir, context.cacheDir)
                                                }
                                                refreshAll()
                                                statusText = "Scrubbed temporary caches & orphaned downloads."
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("storage_scrub_btn"),
                                        colors = ButtonDefaults.buttonColors(containerColor = SuiteAccent, contentColor = Color(0xFF04121C))
                                    ) {
                                        Text("Scrub Temp Caches & Orphan Files", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        item {
                            SuiteSectionCard("QCOW2 Disk Compactor & Verified OTG Offload", Icons.Default.Dns) {
                                if (qcowReports.isEmpty()) {
                                    Text("No .qcow2 disks found in local VM storage.", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                } else {
                                    qcowReports.forEach { q ->
                                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                            Text(
                                                "${q.file.name} • ${if (q.isValidQcow2) "v${q.version} (${SnapPowerAndStorageSuiteEngine.formatBytesHuman(q.onDiskSizeBytes)} / ${SnapPowerAndStorageSuiteEngine.formatBytesHuman(q.virtualSizeBytes)})" else "Invalid Header"}",
                                                color = if (q.isValidQcow2) Color(0xFFE2E8F0) else SuiteRed,
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                            if (q.compactionRecommended) {
                                                Text("Sparse compaction recommended (>65% allocated).", color = SuiteAmber, fontSize = 10.sp)
                                            }
                                            if (q.isValidQcow2) {
                                                Spacer(Modifier.height(4.dp))
                                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    OutlinedButton(
                                                        onClick = {
                                                            compactingDiskPath = q.file.absolutePath
                                                            scope.launch {
                                                                statusText = "Compacting ${q.file.name}..."
                                                                val (_, msg) = withContext(Dispatchers.IO) {
                                                                    val creator = QemuDiskCreator(context, DiskImageParser(context))
                                                                    creator.compactQcow2Disk(
                                                                        diskPath = q.file.absolutePath,
                                                                        onProgress = { _, pMsg ->
                                                                            scope.launch(Dispatchers.Main) {
                                                                                statusText = pMsg
                                                                            }
                                                                        }
                                                                    )
                                                                }
                                                                compactingDiskPath = null
                                                                statusText = msg
                                                                onStatusMessage(msg)
                                                                refreshAll()
                                                            }
                                                        },
                                                        enabled = compactingDiskPath == null,
                                                        modifier = Modifier.heightIn(min = 48.dp).testTag("storage_compact_qcow2_btn")
                                                    ) {
                                                        Text(if (compactingDiskPath == q.file.absolutePath) "Compacting…" else "Compact QCOW2", fontSize = 11.sp)
                                                    }
                                                    OutlinedButton(
                                                        onClick = {
                                                            pendingOffloadSourceFile = q.file
                                                            offloadCreateDocLauncher.launch(q.file.name)
                                                        },
                                                        modifier = Modifier.heightIn(min = 48.dp).testTag("storage_offload_qcow2_btn")
                                                    ) {
                                                        Text("Offload (OTG/SAF)", fontSize = 11.sp)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = SuiteBorder)
                                OutlinedButton(
                                    onClick = { importVerifiedFileLauncher.launch(arrayOf("*/*")) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("storage_import_sha256_btn")
                                ) {
                                    Text("Import Asset with SHA-256 Verify", fontSize = 12.sp)
                                }
                            }
                        }
                        item {
                            SuiteSectionCard("Full Studio Profile Backup (.zip + SHA-256)", Icons.Default.Storage) {
                                Text(
                                    "Exports & restores .snaprecipe.json configs, controller layouts, remote bookmarks, driver feed settings, and save vaults with SHA-256 manifest verification.",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = { exportStudioZipLauncher.launch("snapvm_studio_profile.zip") },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("storage_export_studio_zip_btn"),
                                        colors = ButtonDefaults.buttonColors(containerColor = SuiteGreen, contentColor = Color(0xFF04120A))
                                    ) {
                                        Text("Export Profile", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { importStudioZipLauncher.launch(arrayOf("application/zip", "*/*")) },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("storage_import_studio_zip_btn")
                                    ) {
                                        Text("Import Profile", fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }

                    SnapSuiteTab.DOCTOR -> {
                        item {
                            SuiteSectionCard("Full System Self-Check (PRoot, Pools, IO, Permissions)", Icons.Default.CheckCircle) {
                                Button(
                                    enabled = !runningSelfCheck,
                                    onClick = {
                                        runningSelfCheck = true
                                        scope.launch {
                                            val rep = withContext(Dispatchers.IO) {
                                                SnapSystemReadinessAndSelfCheckEngine.runFullSystemSelfCheck(context)
                                            }
                                            selfCheckReport = rep
                                            runningSelfCheck = false
                                            statusText = "Self-check complete: ${rep.passCount} PASS, ${rep.warnCount} WARN, ${rep.failCount} FAIL"
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("suite_run_self_check_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = SuiteAccent, contentColor = Color(0xFF04121C))
                                ) {
                                    Text(if (runningSelfCheck) "Running Self-Check…" else "Run Full System Self-Check", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                                Spacer(Modifier.height(6.dp))
                                OutlinedButton(
                                    enabled = !runningSelfCheck,
                                    onClick = {
                                        runningSelfCheck = true
                                        scope.launch {
                                            val report = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    com.ruralerides.snapvm.engine.QemuFirmwareManager.ensureFirmwareExtracted(context)
                                                    java.io.File(context.filesDir, "SnapShared/VmExchange").mkdirs()
                                                    com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.auditAndRewirePrefix(
                                                        filesDir = context.filesDir,
                                                        prefixDir = null
                                                    )
                                                    val liveDns = runCatching {
                                                        com.ruralerides.snapvm.engine.AndroidHostDnsSync.readActiveHostDnsServers(context)
                                                    }.getOrDefault(emptyList())
                                                    com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.listInstalledDistros(context.filesDir).forEach { inst ->
                                                        runCatching {
                                                            val pm = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.detectPackageManager(inst.rootDir, inst.distro.pkgManager)
                                                            com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                                                                distroRoot = inst.rootDir,
                                                                distroId = inst.distro.id,
                                                                pkgManager = pm,
                                                                liveDnsServers = liveDns
                                                            )
                                                        }
                                                    }
                                                    SnapSystemReadinessAndSelfCheckEngine.runFullSystemSelfCheck(context)
                                                }.getOrNull()
                                            }
                                            selfCheckReport = report
                                            runningSelfCheck = false
                                            statusText = if (report != null) {
                                                "Repair & re-audit complete: ${report.passCount} PASS • ${report.warnCount} WARN • ${report.failCount} FAIL"
                                            } else {
                                                "Repair finished with warnings."
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("suite_repair_all_missing_btn"),
                                    border = BorderStroke(1.dp, SuiteAccent.copy(alpha = 0.65f))
                                ) {
                                    Text("Repair All Missing Files", color = SuiteAccent, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                }
                                selfCheckReport?.let { rep ->
                                    Spacer(Modifier.height(6.dp))
                                    val summaryColor = when (rep.overallSeverity) {
                                        SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.PASS -> SuiteGreen
                                        SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.WARN -> SuiteAmber
                                        SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.FAIL -> SuiteRed
                                    }
                                    Text(
                                        "Overall: ${rep.overallSeverity.label} (${rep.passCount} PASS • ${rep.warnCount} WARN • ${rep.failCount} FAIL)",
                                        color = summaryColor,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                    rep.items.forEach { item ->
                                        val c = when (item.severity) {
                                            SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.PASS -> SuiteGreen
                                            SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.WARN -> SuiteAmber
                                            SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.FAIL -> SuiteRed
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                                            Text(item.severity.label, color = c, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.width(38.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(item.title, color = Color(0xFFE2E8F0), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                                Text(item.detail, color = Color(0xFF94A3B8), fontSize = 10.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            signal9Report?.let { s9 ->
                                val riskColor = when (s9.riskLevel) {
                                    SnapDeckAndSiliconEngine.Signal9RiskLevel.SAFE -> SuiteGreen
                                    SnapDeckAndSiliconEngine.Signal9RiskLevel.ELEVATED -> SuiteAmber
                                    SnapDeckAndSiliconEngine.Signal9RiskLevel.UNKNOWN -> SuiteAccent
                                }
                                SuiteSectionCard("Signal 9 Phantom Process Killer Doctor", Icons.Default.Warning) {
                                    Text("Status: ${s9.riskLevel.label}", color = riskColor, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text(s9.summary, color = Color(0xFFCBD5E1), fontSize = 11.sp)
                                    Spacer(Modifier.height(6.dp))
                                    s9.manualSteps.forEach { step ->
                                        Text("• $step", color = Color(0xFFE2E8F0), fontSize = 11.sp)
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Surface(color = Color(0xFF06090D), shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, SuiteBorder)) {
                                        Text(
                                            s9.adbFixCommands.joinToString("\n"),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 9.sp,
                                            color = SuiteGreen,
                                            modifier = Modifier.padding(8.dp)
                                        )
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    OutlinedButton(
                                        onClick = {
                                            copyToClipboard(context, "Signal 9 ADB Fix", s9.adbFixCommands.joinToString("\n"))
                                            statusText = "Copied Signal 9 ADB commands to clipboard."
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("copy_signal9_adb_btn")
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy ADB Commands", modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Copy ADB Fix Commands", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        item {
                            privacyReport?.let { priv ->
                                SuiteSectionCard("Zero-Tracker Privacy Shield", Icons.Default.Shield) {
                                    Text("Privacy Score: ${priv.scorePercent}%", color = if (priv.scorePercent == 100) SuiteGreen else SuiteAmber, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    priv.checks.forEach { c ->
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                                            Icon(
                                                if (c.passed) Icons.Default.CheckCircle else Icons.Default.Warning,
                                                contentDescription = if (c.passed) "Passed" else "Attention",
                                                tint = if (c.passed) SuiteGreen else SuiteAmber,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Column {
                                                Text(c.label, color = Color(0xFFE2E8F0), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                                Text(c.detail, color = Color(0xFF94A3B8), fontSize = 10.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SnapSuiteTab.REMOTE -> {
                        item {
                            hwBridge?.let { hb ->
                                SuiteSectionCard("Android Hardware Bridge", Icons.Default.Usb) {
                                    Text(
                                        "Cameras: ${hb.cameraCount}  •  USB Host Devices: ${hb.usbDeviceCount}  •  Audio: ${if (hb.audioPassthroughReady) "Ready" else "Off"}",
                                        color = SuiteAccent, fontSize = 11.sp, fontFamily = FontFamily.Monospace
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Clipboard Bridge", color = Color(0xFFE2E8F0), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            Text("Share copied text between Android and active desktop sessions.", color = Color(0xFF94A3B8), fontSize = 10.sp)
                                        }
                                        Switch(
                                            checked = hwPrefs.clipboardBridgeEnabled,
                                            onCheckedChange = { checked ->
                                                val updated = hwPrefs.copy(clipboardBridgeEnabled = checked)
                                                hwPrefs = updated
                                                hwBridge = hb.copy(clipboardBridgeEnabled = checked)
                                                scope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        SnapWorkstationEcosystemEngine.saveHardwareBridgePrefs(context.filesDir, updated)
                                                    }
                                                    statusText = "Clipboard Bridge ${if (checked) "enabled" else "disabled"}."
                                                }
                                            },
                                            modifier = Modifier.testTag("hw_clipboard_bridge_switch")
                                        )
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Notification Mirror", color = Color(0xFFE2E8F0), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            Text("Surface guest build & session alerts while docked.", color = Color(0xFF94A3B8), fontSize = 10.sp)
                                        }
                                        Switch(
                                            checked = hwPrefs.notificationMirrorEnabled,
                                            onCheckedChange = { checked ->
                                                val updated = hwPrefs.copy(notificationMirrorEnabled = checked)
                                                hwPrefs = updated
                                                hwBridge = hb.copy(notificationMirrorEnabled = checked)
                                                scope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        SnapWorkstationEcosystemEngine.saveHardwareBridgePrefs(context.filesDir, updated)
                                                    }
                                                    statusText = "Notification Mirror ${if (checked) "enabled" else "disabled"}."
                                                }
                                            },
                                            modifier = Modifier.testTag("hw_notification_mirror_switch")
                                        )
                                    }
                                }
                            }
                        }
                        item {
                            SuiteSectionCard("Remote Client (SSH / SFTP / VNC • Key/Prompt Only)", Icons.Default.Security) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SnapWorkstationEcosystemEngine.RemoteProtocol.entries.forEach { p ->
                                        FilterChip(
                                            selected = newRemProto == p,
                                            onClick = {
                                                newRemProto = p
                                                newRemPort = p.defaultPort.toString()
                                            },
                                            label = { Text(p.label, fontSize = 11.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                                OutlinedTextField(value = newRemLabel, onValueChange = { newRemLabel = it }, label = { Text("Label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                    OutlinedTextField(value = newRemHost, onValueChange = { newRemHost = it }, label = { Text("Host / IP") }, singleLine = true, modifier = Modifier.weight(2f))
                                    OutlinedTextField(value = newRemPort, onValueChange = { newRemPort = it.filter(Char::isDigit) }, label = { Text("Port") }, singleLine = true, modifier = Modifier.weight(1f))
                                }
                                OutlinedTextField(value = newRemUser, onValueChange = { newRemUser = it }, label = { Text("Username (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Spacer(Modifier.height(6.dp))
                                Button(
                                    onClick = {
                                        val prof = SnapWorkstationEcosystemEngine.RemoteEndpointProfile(
                                            id = "rem_${System.currentTimeMillis()}",
                                            label = newRemLabel.ifBlank { "${newRemProto.label} ${newRemHost.trim()}" },
                                            protocol = newRemProto,
                                            host = newRemHost.trim(),
                                            port = newRemPort.toIntOrNull() ?: newRemProto.defaultPort,
                                            username = newRemUser.trim()
                                        )
                                        val err = SnapWorkstationEcosystemEngine.validateRemoteProfile(prof)
                                        if (err != null) {
                                            statusText = err
                                        } else {
                                            scope.launch {
                                                val updated = remoteProfiles + prof
                                                withContext(Dispatchers.IO) { SnapWorkstationEcosystemEngine.saveRemoteProfiles(context.filesDir, updated) }
                                                remoteProfiles = updated
                                                newRemLabel = ""; newRemHost = ""; newRemUser = ""
                                                statusText = "Saved remote bookmark: ${prof.buildUri()}"
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("remote_add_btn")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Save Bookmark (No Password Stored)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                if (remoteProfiles.isNotEmpty()) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = SuiteBorder)
                                    remoteProfiles.forEach { rp ->
                                        val probe = remoteProbeResults[rp.id]
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(rp.label, color = Color(0xFFF8FAFC), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                                Text(rp.buildUri(), color = SuiteAccent, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                                probe?.let { (ok, ms) ->
                                                    Text(if (ok) "Reachable (${ms}ms)" else "Unreachable (${ms}ms)", color = if (ok) SuiteGreen else SuiteRed, fontSize = 10.sp)
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val uri = Uri.parse(rp.buildUri())
                                                    val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    val launched = runCatching { context.startActivity(intent) }.isSuccess
                                                    if (launched) {
                                                        statusText = "Launched ${rp.buildUri()}"
                                                    } else {
                                                        val cmd = when (rp.protocol) {
                                                            SnapWorkstationEcosystemEngine.RemoteProtocol.SSH -> "ssh -p ${rp.port} ${if (rp.username.isNotBlank()) "${rp.username}@" else ""}${rp.host}"
                                                            SnapWorkstationEcosystemEngine.RemoteProtocol.SFTP -> "sftp -P ${rp.port} ${if (rp.username.isNotBlank()) "${rp.username}@" else ""}${rp.host}"
                                                            SnapWorkstationEcosystemEngine.RemoteProtocol.VNC -> rp.buildUri()
                                                        }
                                                        copyToClipboard(context, "Remote Connect Command", cmd)
                                                        statusText = "No handler installed for ${rp.protocol.uriScheme}:// — copied: $cmd"
                                                    }
                                                },
                                                modifier = Modifier.heightIn(min = 48.dp).testTag("remote_connect_btn_${rp.id}")
                                            ) { Text("Connect", fontSize = 11.sp) }
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        val res = withContext(Dispatchers.IO) { SnapWorkstationEcosystemEngine.probeTcpReachability(rp.host, rp.port) }
                                                        remoteProbeResults = remoteProbeResults + (rp.id to res)
                                                    }
                                                },
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            ) { Text("Probe", fontSize = 11.sp) }
                                            IconButton(
                                                onClick = {
                                                    scope.launch {
                                                        val updated = remoteProfiles.filterNot { it.id == rp.id }
                                                        withContext(Dispatchers.IO) { SnapWorkstationEcosystemEngine.saveRemoteProfiles(context.filesDir, updated) }
                                                        remoteProfiles = updated
                                                    }
                                                }
                                            ) { Icon(Icons.Default.Delete, contentDescription = "Delete Remote Profile", tint = SuiteRed) }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SnapSuiteTab.SNAPFLOW -> {
                        item {
                            SuiteSectionCard("SnapFlow Local Automations", Icons.Default.AutoAwesome) {
                                flowRules.forEach { rule ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(rule.name, color = Color(0xFFF8FAFC), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            Text("${rule.trigger.label} → ${rule.action.label}", color = Color(0xFF94A3B8), fontSize = 10.sp)
                                        }
                                        IconButton(onClick = {
                                            onExecuteFlowAction(rule.action)
                                            onStatusMessage("Executed SnapFlow: ${rule.action.label}")
                                            statusText = "Triggered: ${rule.action.label}"
                                        }) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "Run Rule Now", tint = SuiteGreen)
                                        }
                                        Switch(
                                            checked = rule.enabled,
                                            onCheckedChange = { checked ->
                                                scope.launch {
                                                    val updated = flowRules.map { if (it.id == rule.id) it.copy(enabled = checked) else it }
                                                    withContext(Dispatchers.IO) { SnapWorkstationEcosystemEngine.saveSnapFlowRules(context.filesDir, updated) }
                                                    flowRules = updated
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        item {
                            SuiteSectionCard("SnapVerify Compatibility Report (PII-Free)", Icons.Default.CheckCircle) {
                                Surface(color = Color(0xFF06090D), shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, SuiteBorder)) {
                                    Text(
                                        verifyJson.ifBlank { "Generating..." },
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = SuiteGreen,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Button(
                                    onClick = {
                                        copyToClipboard(context, "SnapVerify Report", verifyJson)
                                        statusText = "Copied PII-free SnapVerify JSON report to clipboard."
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("copy_snapverify_btn"),
                                    colors = ButtonDefaults.buttonColors(containerColor = SuiteGreen, contentColor = Color(0xFF04120A))
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Copy SnapVerify Report", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun SuiteSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SuiteCard),
        border = BorderStroke(1.dp, SuiteBorder),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = SuiteAccent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(title, color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}

@Composable
fun SnapCommandPaletteDialog(
    commands: List<SnapWorkstationEcosystemEngine.PaletteCommand>,
    onSelectCommand: (SnapWorkstationEcosystemEngine.PaletteCommand) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(commands, query) {
        SnapWorkstationEcosystemEngine.searchPalette(commands, query)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SuiteBg,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, contentDescription = null, tint = SuiteAccent)
                Spacer(Modifier.width(8.dp))
                Text("Command Palette (Ctrl+K)", color = Color(0xFFF8FAFC), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Jump to SnapPlay, SnapDeck, Doctor, Storage...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("command_palette_input")
                )
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    items(filtered, key = { it.id }) { cmd ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { onSelectCommand(cmd) }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(cmd.title, color = Color(0xFFF8FAFC), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(cmd.subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Surface(color = SuiteAccent.copy(alpha = 0.16f), shape = RoundedCornerShape(6.dp)) {
                                Text(cmd.category, color = SuiteAccent, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun SnapOnboardingWizardDialog(
    onComplete: (SnapWorkstationEcosystemEngine.StarterTrack) -> Unit,
    onSkip: () -> Unit
) {
    var selected by remember { mutableStateOf(SnapWorkstationEcosystemEngine.StarterTrack.LINUX_WORKSTATION) }

    AlertDialog(
        onDismissRequest = onSkip,
        containerColor = SuiteBg,
        title = {
            Text("Welcome to SnapVM Studio", color = Color(0xFFF8FAFC), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pick your primary workflow (you can use everything anytime):", color = Color(0xFF94A3B8), fontSize = 12.sp)
                SnapWorkstationEcosystemEngine.StarterTrack.entries.forEach { track ->
                    val isSel = selected == track
                    Surface(
                        color = if (isSel) SuiteAccent.copy(alpha = 0.16f) else SuiteCard,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (isSel) SuiteAccent else SuiteBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { selected = track }
                            .testTag("onboarding_track_${track.id}")
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(track.label, color = if (isSel) SuiteAccent else Color(0xFFF8FAFC), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(track.subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onComplete(selected) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("onboarding_start_btn"),
                colors = ButtonDefaults.buttonColors(containerColor = SuiteGreen, contentColor = Color(0xFF04120A))
            ) {
                Text("Start Studio", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onSkip, modifier = Modifier.heightIn(min = 48.dp).testTag("onboarding_skip_btn")) {
                Text("Skip")
            }
        }
    )
}
