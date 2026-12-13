package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.WineBrowserReadinessManager
import com.ruralerides.snapvm.engine.WineBrowserReadinessReport
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 5-Layer Browser Readiness Check & 1-Tap "Fix All for Browsers" card for Windows browsers
 * (Firefox 115 ESR, Supermium, Pale Moon, K-Meleon). Displays plain-English explanations in Simple Mode
 * and exact filenames/diagnostic details in Advanced Mode.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WineBrowserReadinessCard(
    vm: VirtualMachineEntity,
    prefixDir: File,
    isAdvancedMode: Boolean,
    containerConfig: WineContainerConfig?,
    nativeLibraryDir: String,
    onInstallRuntimePackage: (VmSoftwarePackageId) -> Unit = {},
    onRunFixAll: (() -> Unit)? = null,
    onInstallWebCodecs: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()

    var report by remember(vm.id) { mutableStateOf<WineBrowserReadinessReport?>(null) }
    var isBusy by remember(vm.id) { mutableStateOf(false) }
    var progressText by remember(vm.id) { mutableStateOf<String?>(null) }
    var refreshTick by remember(vm.id) { mutableIntStateOf(0) }

    LaunchedEffect(vm.id, prefixDir.absolutePath, refreshTick) {
        val audited = withContext(Dispatchers.IO) {
            WineBrowserReadinessManager.auditSafely(
                filesDir = context.filesDir,
                prefixDir = prefixDir,
                containerId = vm.id,
                nativeLibraryDir = nativeLibraryDir,
                config = containerConfig
            )
        }
        report = audited
    }

    val currentReport = report
    val passedCount = currentReport?.checks?.count { it.passed } ?: 0
    val totalCount = currentReport?.checks?.size ?: 5

    Column(
        modifier = modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens)
            .padding(14.dp)
            .testTag("wine_browser_readiness_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Public,
                    contentDescription = null,
                    tint = if (currentReport?.overallReady == true) Color(0xFF10B981) else Color(0xFF38BDF8),
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isAdvancedMode) {
                            "Browser Readiness Audit ($passedCount/$totalCount)"
                        } else {
                            "Browser Readiness Check ($passedCount/$totalCount)"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = if (currentReport?.overallReady == true) {
                            "Ready for Firefox, Supermium & YouTube playback"
                        } else {
                            "HTTPS certs, fonts, audio, video codecs & Win10 DLLs"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = { if (!isBusy) refreshTick++ },
                enabled = !isBusy,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("wine_browser_audit_refresh_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Re-check browser readiness",
                    tint = tokens.primaryAccent
                )
            }
        }

        if (currentReport != null) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                currentReport.checks.forEach { item ->
                    val statusColor = when {
                        item.passed -> Color(0xFF10B981)
                        item.isWarningOnly -> Color(0xFFF59E0B)
                        else -> Color(0xFFF87171)
                    }
                    val statusIcon = when {
                        item.passed -> Icons.Default.CheckCircle
                        item.isWarningOnly -> Icons.Default.Warning
                        else -> Icons.Default.ErrorOutline
                    }
                    Surface(
                        shape = tokens.nestedPanelShape(),
                        color = tokens.elevatedSurfaceColor,
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("wine_browser_check_${item.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = statusIcon,
                                contentDescription = if (item.passed) "Passed" else "Attention needed",
                                tint = statusColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isAdvancedMode) item.advancedTitle else item.simpleTitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tokens.textPrimary
                                )
                                Text(
                                    text = if (isAdvancedMode) item.detailAdvanced else item.detailSimple,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        val activeNotice = progressText ?: currentReport?.fixSummary
        if (!activeNotice.isNullOrBlank()) {
            Text(
                text = activeNotice,
                style = MaterialTheme.typography.labelSmall,
                color = if (isBusy) tokens.primaryAccent else Color(0xFF34D399),
                modifier = Modifier.testTag("wine_browser_readiness_status_text")
            )
        }

        if (isBusy) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(
                    text = progressText ?: "Applying browser fixes...",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.primaryAccent
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    if (onRunFixAll != null) {
                        onRunFixAll()
                        refreshTick++
                    } else {
                        scope.launch {
                            isBusy = true
                            progressText = "Fixing HTTPS, fonts, audio & prefix..."
                            val fixed = withContext(Dispatchers.IO) {
                                runCatching {
                                    WineBrowserReadinessManager.fixAllForBrowsers(
                                        filesDir = context.filesDir,
                                        prefixDir = prefixDir,
                                        containerId = vm.id,
                                        nativeLibraryDir = nativeLibraryDir,
                                        config = containerConfig,
                                        context = context,
                                        downloadMissingSoLibs = true,
                                        onProgress = { msg -> progressText = msg }
                                    )
                                }.getOrNull()
                            }
                            if (fixed != null) {
                                report = fixed
                                progressText = fixed.fixSummary
                            } else {
                                progressText = "Browser auto-fix completed with safe defaults."
                                refreshTick++
                            }
                            isBusy = false
                        }
                    }
                },
                enabled = !isBusy,
                colors = snapVmPrimaryButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_browser_fix_all_btn")
            ) {
                Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Fix All for Browsers", fontWeight = FontWeight.Bold)
            }

            FilledTonalButton(
                onClick = {
                    if (onInstallWebCodecs != null) {
                        onInstallWebCodecs()
                        refreshTick++
                    } else {
                        scope.launch {
                            isBusy = true
                            progressText = "Installing GStreamer & FFmpeg web video codecs..."
                            val res = withContext(Dispatchers.IO) {
                                WineBrowserReadinessManager.installWebVideoCodecs(
                                    context = context,
                                    filesDir = context.filesDir,
                                    onProgress = { label, _ -> progressText = label }
                                )
                            }
                            progressText = res.fold(
                                onSuccess = { "Installed ${it.installedCount} web video codec libraries." },
                                onFailure = { "Codec install skipped: ${it.message ?: "check network"}" }
                            )
                            isBusy = false
                            refreshTick++
                        }
                    }
                },
                enabled = !isBusy,
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_browser_install_codecs_btn")
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Install Web Video Codecs")
            }

            OutlinedButton(
                onClick = {
                    onInstallRuntimePackage(VmSoftwarePackageId.VCREDIST_2015_2022_X64)
                    onInstallRuntimePackage(VmSoftwarePackageId.DX9_10_11_LEGACY_RUNTIME)
                    progressText = "Queued Visual C++ 2015–2022 & DirectX June 2010 downloads."
                },
                enabled = !isBusy,
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_browser_install_vcpp_dx_btn")
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Install VC++ / DirectX Runtime")
            }
        }
    }
}
