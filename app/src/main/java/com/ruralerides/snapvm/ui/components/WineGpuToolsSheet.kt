package com.ruralerides.snapvm.ui.components

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.CustomTurnipDriver
import com.ruralerides.snapvm.engine.LiveGpuTelemetrySnapshot
import com.ruralerides.snapvm.engine.RemoteTurnipReleaseAsset
import com.ruralerides.snapvm.engine.TurnipDriverManager
import com.ruralerides.snapvm.engine.TurnipFeedFetchResult
import com.ruralerides.snapvm.engine.TurnipFeedRepo
import com.ruralerides.snapvm.engine.UpstreamRepoCacheManager
import com.ruralerides.snapvm.engine.VulkanLoaderManager
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineGpuDriverSource
import com.ruralerides.snapvm.engine.WineGpuProbeReport
import com.ruralerides.snapvm.engine.WineGraphicsDriverOption
import com.ruralerides.snapvm.engine.WineShaderCacheStats
import com.ruralerides.snapvm.ui.SnapVmUiCopy
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

enum class GpuToolsTab(val title: String, val simpleTitle: String) {
    DRIVERS("Drivers", "Graphics Drivers"),
    DOWNLOAD("Download", "Download Drivers"),
    PROBE("Probe & Audit", "Health Check"),
    TUNING("DXVK & Cache", "Speed & Cache"),
    TESTS("3D Tests", "3D Test")
}

private fun queryDocumentDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else null
        }
    }.getOrNull()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WineGpuToolsSheet(
    vm: VirtualMachineEntity? = null,
    config: WineContainerConfig,
    filesDir: File,
    nativeLibraryDir: String,
    prefixDir: File,
    extraEnv: Map<String, String> = emptyMap(),
    isAdvancedMode: Boolean = false,
    onOpenSoLinker: (() -> Unit)? = null,
    onUpdateConfig: ((WineContainerConfig) -> Unit)? = null,
    onApplyDriver: ((WineContainerConfig, CustomTurnipDriver) -> Unit)? = null,
    onAuditDlls: ((WineContainerConfig) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var currentConfig by remember(config) { mutableStateOf(config) }
    var activeTab by remember { mutableStateOf(GpuToolsTab.DRIVERS) }
    var refreshTick by remember { mutableIntStateOf(0) }

    // Operation feedback
    var isBusy by remember { mutableStateOf(false) }
    var cancelRequested by remember { mutableStateOf(false) }
    var progressFraction by remember { mutableFloatStateOf(0f) }
    var progressLabel by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var interruptedRetryAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    // Drivers tab state
    var customDrivers by remember { mutableStateOf<List<CustomTurnipDriver>>(emptyList()) }
    var driverToDelete by remember { mutableStateOf<CustomTurnipDriver?>(null) }

    // Download feed state
    var selectedFeed by remember { mutableStateOf(TurnipFeedRepo.WHITEBELYASH) }
    var feedResult by remember { mutableStateOf<TurnipFeedFetchResult?>(null) }
    var feedLoading by remember { mutableStateOf(false) }
    var feedCooldownSec by remember { mutableIntStateOf(0) }

    // Probe tab state
    var probeReport by remember { mutableStateOf<WineGpuProbeReport?>(null) }
    var probeRunning by remember { mutableStateOf(false) }

    // Shader cache state
    var cacheStats by remember { mutableStateOf<WineShaderCacheStats?>(null) }

    // Telemetry state
    var telemetry by remember { mutableStateOf<LiveGpuTelemetrySnapshot?>(null) }

    fun persistConfig(newConfig: WineContainerConfig) {
        currentConfig = newConfig
        onUpdateConfig?.invoke(newConfig)
        scope.launch(Dispatchers.IO) {
            WineContainerConfigStore.save(filesDir, newConfig)
            if (prefixDir.isDirectory && WineContainerConfigStore.isSystemRegHealthy(prefixDir)) {
                WineContainerConfigStore.applyConfigToPrefix(filesDir, prefixDir, newConfig, context)
            }
        }
    }

    // Refresh custom drivers and cache stats on launch or tab change
    LaunchedEffect(refreshTick, activeTab) {
        withContext(Dispatchers.IO) {
            customDrivers = TurnipDriverManager.listCustomDrivers(filesDir)
            cacheStats = TurnipDriverManager.inspectShaderCache(filesDir)
            if (activeTab == GpuToolsTab.TESTS) {
                telemetry = TurnipDriverManager.readLiveGpuTelemetry(context)
            }
        }
    }

    // Load GitHub feed when download tab selected
    fun loadSelectedTurnipFeed(force: Boolean = false) {
        feedLoading = true
        statusMessage = null
        interruptedRetryAction = null
        scope.launch(Dispatchers.IO) {
            val res = TurnipDriverManager.fetchTurnipReleasesFeed(filesDir, selectedFeed, forceRefresh = force)
            withContext(Dispatchers.Main) {
                feedLoading = false
                res.fold(
                    onSuccess = {
                        feedResult = it
                        feedCooldownSec = it.cooldownRemainingSec
                        if (it.fromRateLimitFallback) {
                            statusMessage = it.noticeMessage ?: "Showing cached releases (GitHub rate-limit active)."
                        }
                    },
                    onFailure = { err ->
                        statusMessage = "Feed load failed: ${err.message}"
                        feedCooldownSec = UpstreamRepoCacheManager.remainingRefreshCooldownSeconds(selectedFeed.releasesApiUrl())
                    }
                )
            }
        }
    }

    LaunchedEffect(selectedFeed, activeTab) {
        if (activeTab == GpuToolsTab.DOWNLOAD && feedResult?.feed != selectedFeed) {
            loadSelectedTurnipFeed(force = false)
        }
    }

    // Periodic cooldown ticker
    LaunchedEffect(feedCooldownSec) {
        if (feedCooldownSec > 0) {
            while (feedCooldownSec > 0) {
                delay(1000L)
                feedCooldownSec--
            }
        }
    }

    // File import launcher for local .zip packages
    val importDriverLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            isBusy = true
            statusMessage = "Importing AdrenoTools Turnip driver package..."
            scope.launch(Dispatchers.IO) {
                val displayName = queryDocumentDisplayName(context, uri) ?: "turnip_driver.zip"
                val result = TurnipDriverManager.importAdrenoToolsZip(context, uri, displayName)
                withContext(Dispatchers.Main) {
                    isBusy = false
                    result.fold(
                        onSuccess = { driver ->
                            statusMessage = "Imported '${driver.name}' (${driver.driverVersion}) successfully!"
                            persistConfig(
                                currentConfig.copy(
                                    gpuDriverSource = WineGpuDriverSource.CUSTOM_TURNIP,
                                    customTurnipDriverId = driver.id
                                )
                            )
                            onApplyDriver?.invoke(currentConfig, driver)
                            refreshTick++
                        },
                        onFailure = { err ->
                            statusMessage = "Driver import failed: ${err.message}"
                        }
                    )
                }
            }
        }
    }

    // Download driver action
    fun startDriverDownload(asset: RemoteTurnipReleaseAsset) {
        isBusy = true
        cancelRequested = false
        progressFraction = 0f
        progressLabel = "Downloading ${asset.assetFileName}..."
        statusMessage = null
        interruptedRetryAction = null

        scope.launch(Dispatchers.IO) {
            val result = TurnipDriverManager.downloadAndInstallTurnipZip(
                context = context,
                filesDir = filesDir,
                asset = asset,
                cancelRequested = { cancelRequested },
                onProgress = { p ->
                    scope.launch(Dispatchers.Main) {
                        progressFraction = p.fraction
                        progressLabel = "${TurnipDriverManager.formatBytesMb(p.downloadedBytes)} / ${TurnipDriverManager.formatBytesMb(p.totalBytes)} (${(p.fraction * 100).toInt()}%)"
                    }
                }
            )

            withContext(Dispatchers.Main) {
                isBusy = false
                result.fold(
                    onSuccess = { driver ->
                        statusMessage = "Installed and activated '${driver.name}' (${driver.driverVersion})!"
                        persistConfig(
                            currentConfig.copy(
                                gpuDriverSource = WineGpuDriverSource.CUSTOM_TURNIP,
                                customTurnipDriverId = driver.id
                            )
                        )
                        onApplyDriver?.invoke(currentConfig, driver)
                        refreshTick++
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "Download interrupted"
                        statusMessage = "Download failed: $msg"
                        if (msg.contains("interrupt", ignoreCase = true) || msg.contains("timeout", ignoreCase = true) || msg.contains("network", ignoreCase = true)) {
                            interruptedRetryAction = { startDriverDownload(asset) }
                        }
                    }
                )
            }
        }
    }

    val khronosLib = remember(refreshTick) { VulkanLoaderManager.findKhronosLoader(filesDir) }
    val vulkanLoaderStatus = remember(khronosLib) {
        if (khronosLib != null) {
            "Khronos Bionic loader installed (${khronosLib.parentFile?.name})"
        } else {
            "Khronos loader not installed (system fallback active)"
        }
    }

    fun installOrRepairVulkanLoader() {
        isBusy = true
        cancelRequested = false
        progressFraction = 0f
        progressLabel = "Installing Khronos Vulkan loader from Termux..."
        statusMessage = null
        scope.launch(Dispatchers.IO) {
            val r = VulkanLoaderManager.provisionKhronosLoader(
                filesDir = filesDir,
                cacheDir = context.cacheDir,
                onProgress = { p ->
                    scope.launch(Dispatchers.Main) {
                        progressLabel = p
                    }
                }
            )
            withContext(Dispatchers.Main) {
                isBusy = false
                r.fold(
                    onSuccess = { f ->
                        statusMessage = "Khronos Vulkan loader installed: ${f.name} (ready for Turnip)"
                        refreshTick++
                    },
                    onFailure = { err ->
                        statusMessage = "Vulkan loader install failed: ${err.message}"
                    }
                )
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("wine_gpu_tools_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = SnapVmUiCopy.gpuToolsTitle(isAdvancedMode),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = SnapVmUiCopy.gpuToolsSubtitle(isAdvancedMode),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("gpu_tools_close_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Navigation Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GpuToolsTab.entries.forEach { tab ->
                    val isSelected = activeTab == tab
                    FilterChip(
                        selected = isSelected,
                        onClick = { activeTab = tab },
                        label = {
                            Text(if (isAdvancedMode) tab.title else tab.simpleTitle)
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("gpu_tools_tab_${tab.name.lowercase(Locale.ROOT)}")
                    )
                }
            }

            // Global busy / progress indicator
            if (isBusy) {
                Spacer(modifier = Modifier.height(12.dp))
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = progressLabel.ifBlank { "Operation in progress..." },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { cancelRequested = true },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text("Cancel")
                        }
                    }
                    if (progressFraction > 0f) {
                        LinearProgressIndicator(
                            progress = { progressFraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            // Global Status / Error Message
            statusMessage?.let { msg ->
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = if (msg.contains("failed", ignoreCase = true) || msg.contains("error", ignoreCase = true)) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    shape = tokens.nestedPanelShape(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (msg.contains("failed", ignoreCase = true)) Icons.Default.Warning else Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = if (msg.contains("failed", ignoreCase = true)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        if (interruptedRetryAction != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = { interruptedRetryAction?.invoke() },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("gpu_tools_resume_button")
                            ) {
                                Text(SnapVmUiCopy.ctaResumeDownload(isAdvancedMode))
                            }
                        }
                    }
                }
            }

            val hasTurnipWithWineD3D = (currentConfig.gpuDriverSource == WineGpuDriverSource.BUNDLED_TURNIP_A8XX ||
                currentConfig.gpuDriverSource == WineGpuDriverSource.CUSTOM_TURNIP ||
                currentConfig.graphicsDriver == WineGraphicsDriverOption.TURNIP_ADRENO ||
                currentConfig.graphicsDriver == WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN) &&
                currentConfig.dxWrapper == WineDxWrapperOption.WINED3D_OPENGL
            if (hasTurnipWithWineD3D) {
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = Color(0xFFFEF3C7)
                    ),
                    shape = tokens.nestedPanelShape(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("turnip_wined3d_mismatch_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = Color(0xFFD97706),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Turnip is a Vulkan driver — switch DirectX renderer to DXVK for hardware 3D acceleration",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF78350F),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                persistConfig(currentConfig.copy(dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC))
                            },
                            colors = snapVmPrimaryButtonColors(tokens),
                            shape = tokens.buttonShape(),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("switch_to_dxvk_button")
                        ) {
                            Text("Switch to DXVK")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Main Tab Content
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                when (activeTab) {
                    GpuToolsTab.DRIVERS -> {
                        DriversTabContent(
                            config = currentConfig,
                            customDrivers = customDrivers,
                            isAdvancedMode = isAdvancedMode,
                            vulkanLoaderStatus = vulkanLoaderStatus,
                            onInstallOrRepairVulkanLoader = { installOrRepairVulkanLoader() },
                            onSelectSource = { source ->
                                persistConfig(currentConfig.copy(gpuDriverSource = source))
                            },
                            onSelectCustomDriver = { driver ->
                                persistConfig(
                                    currentConfig.copy(
                                        gpuDriverSource = WineGpuDriverSource.CUSTOM_TURNIP,
                                        customTurnipDriverId = driver.id
                                    )
                                )
                                onApplyDriver?.invoke(currentConfig, driver)
                            },
                            onImportZip = {
                                importDriverLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                            },
                            onDeleteDriver = { driver ->
                                driverToDelete = driver
                            }
                        )
                    }

                    GpuToolsTab.DOWNLOAD -> {
                        DownloadTabContent(
                            selectedFeed = selectedFeed,
                            feedResult = feedResult,
                            isLoading = feedLoading,
                            cooldownSec = feedCooldownSec,
                            isAdvancedMode = isAdvancedMode,
                            onSelectFeed = { feed ->
                                selectedFeed = feed
                            },
                            onRefresh = {
                                loadSelectedTurnipFeed(force = true)
                            },
                            onDownloadAsset = { asset ->
                                startDriverDownload(asset)
                            }
                        )
                    }

                    GpuToolsTab.PROBE -> {
                        ProbeTabContent(
                            report = probeReport,
                            isRunning = probeRunning,
                            isAdvancedMode = isAdvancedMode,
                            onRunProbe = {
                                probeRunning = true
                                scope.launch(Dispatchers.IO) {
                                    val r = TurnipDriverManager.runVulkanGpuProbe(
                                        context = context,
                                        filesDir = filesDir,
                                        nativeLibraryDir = nativeLibraryDir,
                                        prefixDir = prefixDir,
                                        config = currentConfig
                                    )
                                    withContext(Dispatchers.Main) {
                                        probeReport = r
                                        probeRunning = false
                                    }
                                }
                            },
                            onOpenSoLinker = onOpenSoLinker
                        )
                    }

                    GpuToolsTab.TUNING -> {
                        TuningTabContent(
                            config = currentConfig,
                            cacheStats = cacheStats,
                            isAdvancedMode = isAdvancedMode,
                            onUpdate = { updated ->
                                persistConfig(updated)
                            },
                            onClearCache = {
                                scope.launch(Dispatchers.IO) {
                                    val res = TurnipDriverManager.clearShaderCache(filesDir)
                                    val newStats = TurnipDriverManager.inspectShaderCache(filesDir)
                                    withContext(Dispatchers.Main) {
                                        cacheStats = newStats
                                        statusMessage = "Cleared ${res.deletedFiles} cache files (${TurnipDriverManager.formatBytesMb(res.freedBytes)} freed)."
                                    }
                                }
                            }
                        )
                    }

                    GpuToolsTab.TESTS -> {
                        TestsTabContent(
                            telemetry = telemetry,
                            isAdvancedMode = isAdvancedMode,
                            onRefreshTelemetry = {
                                scope.launch(Dispatchers.IO) {
                                    val t = TurnipDriverManager.readLiveGpuTelemetry(context)
                                    withContext(Dispatchers.Main) {
                                        telemetry = t
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    // Delete Confirmation Dialog
    driverToDelete?.let { driver ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { driverToDelete = null },
            title = { Text("Delete Driver?") },
            text = { Text("Are you sure you want to delete '${driver.name}' (${driver.driverVersion})? Files will be removed permanently.") },
            confirmButton = {
                Button(
                    onClick = {
                        val deleted = TurnipDriverManager.deleteCustomDriver(filesDir, driver.id)
                        if (deleted) {
                            if (currentConfig.customTurnipDriverId == driver.id) {
                                persistConfig(
                                    currentConfig.copy(
                                        gpuDriverSource = WineGpuDriverSource.BUNDLED_TURNIP_A8XX,
                                        customTurnipDriverId = null
                                    )
                                )
                            }
                            statusMessage = "Deleted driver '${driver.name}'."
                            refreshTick++
                        }
                        driverToDelete = null
                    },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { driverToDelete = null },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun DriversTabContent(
    config: WineContainerConfig,
    customDrivers: List<CustomTurnipDriver>,
    isAdvancedMode: Boolean,
    vulkanLoaderStatus: String,
    onInstallOrRepairVulkanLoader: () -> Unit,
    onSelectSource: (WineGpuDriverSource) -> Unit,
    onSelectCustomDriver: (CustomTurnipDriver) -> Unit,
    onImportZip: () -> Unit,
    onDeleteDriver: (CustomTurnipDriver) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current

    Column(modifier = Modifier.fillMaxWidth()) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            shape = tokens.nestedPanelShape(),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = "Khronos Vulkan Loader (libvulkan.so.1)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = vulkanLoaderStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                FilledTonalButton(
                    onClick = onInstallOrRepairVulkanLoader,
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .testTag("gpu_install_vulkan_loader_btn")
                ) {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Install / Repair Vulkan Loader (libvulkan.so.1)")
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = if (isAdvancedMode) "Active Vulkan Driver Backend" else "Graphics Driver",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))

        WineGpuDriverSource.entries.forEach { source ->
            val isSelected = config.gpuDriverSource == source
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                ),
                shape = tokens.nestedPanelShape(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clickable { onSelectSource(source) }
                    .testTag("gpu_source_${source.id}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = { onSelectSource(source) },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = source.label,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                        Text(
                            text = source.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Custom Turnip Driver section
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isAdvancedMode) "Custom AdrenoTools Turnip Drivers" else "Installed Custom Drivers",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            FilledTonalButton(
                onClick = onImportZip,
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("import_turnip_zip_button")
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Import .zip")
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (customDrivers.isEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = tokens.nestedPanelShape(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "No custom Turnip driver packages imported yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Import an AdrenoTools .zip driver or download one from the 'Download' tab.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            customDrivers.forEach { driver ->
                val isSelected = config.gpuDriverSource == WineGpuDriverSource.CUSTOM_TURNIP && config.customTurnipDriverId == driver.id
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                    ),
                    shape = tokens.nestedPanelShape(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clickable { onSelectCustomDriver(driver) }
                        .testTag("custom_driver_${driver.id}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = { onSelectCustomDriver(driver) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = driver.name,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Version: ${driver.driverVersion} • ${driver.author}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Library: ${driver.libraryName} (${TurnipDriverManager.formatBytesMb(driver.sizeBytes)})",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { onDeleteDriver(driver) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("delete_driver_${driver.id}")
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Delete",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadTabContent(
    selectedFeed: TurnipFeedRepo,
    feedResult: TurnipFeedFetchResult?,
    isLoading: Boolean,
    cooldownSec: Int,
    isAdvancedMode: Boolean,
    onSelectFeed: (TurnipFeedRepo) -> Unit,
    onRefresh: () -> Unit,
    onDownloadAsset: (RemoteTurnipReleaseAsset) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isAdvancedMode) "GitHub Releases Feeds" else "Online Driver Catalogs",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = selectedFeed.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = onRefresh,
                enabled = !isLoading && cooldownSec <= 0,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("feed_refresh_button")
            ) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (cooldownSec > 0) "${cooldownSec}s" else "Refresh")
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Feed repository selector chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TurnipFeedRepo.entries.forEach { feed ->
                FilterChip(
                    selected = selectedFeed == feed,
                    onClick = { onSelectFeed(feed) },
                    label = { Text("${feed.displayName} [${feed.badge}]") },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("feed_chip_${feed.id}")
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (isLoading) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(12.dp))
                Text("Fetching releases from ${selectedFeed.ownerRepo}...")
            }
        } else if (feedResult == null || feedResult.assets.isEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = tokens.nestedPanelShape(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "No compatible .zip drivers found in this feed.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Tap Refresh above or switch to another repository feed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            feedResult.assets.forEach { asset ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = tokens.nestedPanelShape(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = asset.assetFileName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Release: ${asset.releaseName} (${asset.releaseTag})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Size: ${TurnipDriverManager.formatBytesMb(asset.sizeBytes)} • ${asset.publishedAt.take(10)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { onDownloadAsset(asset) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("download_asset_${asset.assetFileName}")
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Install")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProbeTabContent(
    report: WineGpuProbeReport?,
    isRunning: Boolean,
    isAdvancedMode: Boolean,
    onRunProbe: () -> Unit,
    onOpenSoLinker: (() -> Unit)?
) {
    val tokens = LocalSnapVmThemeTokens.current

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isAdvancedMode) "Vulkan ICD & Hardware Probe" else "3D Graphics Health Check",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Validates direct Adreno GPU nodes, ICD libraries, and DXVK",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(
                onClick = onRunProbe,
                enabled = !isRunning,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("run_gpu_probe_button")
            ) {
                if (isRunning) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Run Probe")
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (report == null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = tokens.nestedPanelShape(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Tap 'Run Probe' to inspect active Vulkan ICD, /dev/kgsl-3d0 direct access, and DXVK DLL status.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            // Check status cards
            report.checks.forEach { (name, ok) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // DXVK DLLs audit
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = tokens.nestedPanelShape(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "DirectX Overrides (DXVK DLLs in Prefix)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    report.dxvkDllEntries.forEach { dll ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = dll.dllName,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = if (dll.isPresent) "Installed (${TurnipDriverManager.formatBytesMb(dll.sys32Bytes + dll.syswow64Bytes)})" else "Missing",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = if (dll.isPresent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            if (onOpenSoLinker != null) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onOpenSoLinker,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("open_so_linker_from_probe")
                ) {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open .so Libraries & Linker")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Full text report snippet
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = tokens.nestedPanelShape(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = report.fullTextReport,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TuningTabContent(
    config: WineContainerConfig,
    cacheStats: WineShaderCacheStats?,
    isAdvancedMode: Boolean,
    onUpdate: (WineContainerConfig) -> Unit,
    onClearCache: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = if (isAdvancedMode) "DirectX, Shader Cache & Driver Options" else "Speed & Acceleration Settings",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))

        // DXVK Async Switch
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("DXVK Async (Stutter Reduction)", fontWeight = FontWeight.Medium)
                Text("Compiles shaders asynchronously to reduce in-game frame drops", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(
                checked = config.dxvkAsyncEnabled,
                onCheckedChange = { onUpdate(config.copy(dxvkAsyncEnabled = it)) },
                modifier = Modifier.minimumInteractiveComponentSize()
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        // DXVK HUD Preset Picker
        Text(
            text = "On-Screen Performance HUD (DXVK HUD)",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TurnipDriverManager.DXVK_HUD_PRESETS.forEach { preset ->
                FilterChip(
                    selected = config.dxvkHudPreset.equals(preset, ignoreCase = true),
                    onClick = { onUpdate(config.copy(dxvkHudPreset = preset)) },
                    label = { Text(preset) },
                    modifier = Modifier.minimumInteractiveComponentSize()
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = config.showGpuTempAndLoadInHud,
                onCheckedChange = { onUpdate(config.copy(showGpuTempAndLoadInHud = it)) },
                modifier = Modifier.minimumInteractiveComponentSize()
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Show GPU load & temperature in performance HUD", style = MaterialTheme.typography.bodySmall)
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        // TU_DEBUG Flag options (Turnip debug flags)
        Text(
            text = if (isAdvancedMode) "Turnip Driver Flags (TU_DEBUG)" else "Driver Compatibility Flags",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))
        val currentFlags = config.tuDebugFlags.split(",").map { it.trim().lowercase(Locale.ROOT) }.toSet()
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            TurnipDriverManager.TU_DEBUG_FLAG_OPTIONS.forEach { flag ->
                val active = flag in currentFlags
                FilterChip(
                    selected = active,
                    onClick = {
                        val newFlags = if (active) currentFlags - flag else currentFlags + flag
                        onUpdate(config.copy(tuDebugFlags = newFlags.joinToString(",")))
                    },
                    label = { Text(flag) },
                    modifier = Modifier.minimumInteractiveComponentSize()
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        // Shader Cache management
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = tokens.nestedPanelShape(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = "Vulkan & Mesa Shader Cache",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                if (cacheStats != null) {
                    Text(
                        text = "DXVK Cache: ${TurnipDriverManager.formatBytesMb(cacheStats.dxvkCacheBytes)} (${cacheStats.dxvkCacheFileCount} files)",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Mesa Cache: ${TurnipDriverManager.formatBytesMb(cacheStats.mesaCacheBytes)} (${cacheStats.mesaCacheFileCount} files)",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Total Cache: ${TurnipDriverManager.formatBytesMb(cacheStats.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold
                    )
                } else {
                    Text("Calculating cache size...", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onClearCache,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("clear_shader_cache_button")
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Clear Shader Cache")
                }
            }
        }
    }
}

@Composable
private fun TestsTabContent(
    telemetry: LiveGpuTelemetrySnapshot?,
    isAdvancedMode: Boolean,
    onRefreshTelemetry: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Live GPU Telemetry & 3D Test",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Live stats from /sys/class/kgsl kernel driver",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onRefreshTelemetry,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("refresh_telemetry_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh")
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Telemetry Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = tokens.nestedPanelShape(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("GPU Load", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = telemetry?.gpuBusyPercent?.let { "$it%" } ?: "Idle / N/A",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Column {
                        Text("GPU Clock", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = telemetry?.gpuClockMhz?.let { "$it MHz" } ?: "Auto / Dynamic",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column {
                        Text("Temperature", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = telemetry?.batteryTempC?.let { "%.1f°C".format(it) } ?: "Ambient",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = tokens.nestedPanelShape(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Speed, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("3D Acceleration Status", fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Wine Mode leverages Adreno Direct KGSL hardware mapping and Mesa Turnip Vulkan for native Android 3D acceleration. Any DirectX 9/10/11/12 application launched will automatically route through the configured Turnip driver and DXVK layer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
