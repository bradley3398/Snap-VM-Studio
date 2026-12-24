package com.ruralerides.snapvm.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.engine.Box64WineRootfsHelper
import com.ruralerides.snapvm.engine.ImportedCustomDllRecord
import com.ruralerides.snapvm.engine.InstalledWineBinaryInfo
import com.ruralerides.snapvm.engine.WineBuiltinExeCatalog
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineDllCatalog
import com.ruralerides.snapvm.engine.WineDllCategory
import com.ruralerides.snapvm.engine.WineFileExtensionCategory
import com.ruralerides.snapvm.engine.WineFileExtensionRegistry
import com.ruralerides.snapvm.engine.WineMissingDllDetector
import com.ruralerides.snapvm.engine.WinePeArch
import com.ruralerides.snapvm.engine.ProtonRuntimeAuditor
import com.ruralerides.snapvm.engine.SnappyAutoDownloader
import com.ruralerides.snapvm.engine.WineAutoDllManager
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WineExtensionsAndDllsTab(
    vmId: Int,
    config: WineContainerConfig,
    onChange: (WineContainerConfig) -> Unit,
    onImportCustomDll: () -> Unit = {}
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current

    var dllSearch by remember { mutableStateOf("") }
    var selectedDllCategory by remember { mutableStateOf<WineDllCategory?>(null) }
    var customDllInput by remember { mutableStateOf("") }
    var customDllMode by remember { mutableStateOf("native,builtin") }
    var importedCustomDlls by remember(vmId) { mutableStateOf<List<ImportedCustomDllRecord>>(emptyList()) }
    var importedDllRefreshTick by remember { mutableIntStateOf(0) }

    var extSearch by remember { mutableStateOf("") }
    var selectedExtCategory by remember { mutableStateOf<WineFileExtensionCategory?>(null) }

    var scanRefreshNonce by remember { mutableIntStateOf(0) }
    var installedDlls by remember(vmId) { mutableStateOf<List<InstalledWineBinaryInfo>>(emptyList()) }
    var installedExes by remember(vmId) { mutableStateOf<List<InstalledWineBinaryInfo>>(emptyList()) }
    var showLiveBinariesSection by remember { mutableStateOf(false) }

    LaunchedEffect(vmId, config.customDllOverrides.size, importedDllRefreshTick) {
        if (vmId > 0) {
            val prefixDir = File(context.filesDir, "wine_prefix_vm_$vmId")
            importedCustomDlls = withContext(Dispatchers.IO) {
                WineMissingDllDetector.listImportedCustomDlls(prefixDir)
            }
        }
    }

    LaunchedEffect(vmId, scanRefreshNonce, showLiveBinariesSection) {
        if (!showLiveBinariesSection) return@LaunchedEffect
        val prefixDir = if (vmId > 0) File(context.filesDir, "wine_prefix_vm_$vmId") else null
        val (dlls, exes) = withContext(Dispatchers.IO) {
            val wineRootfs = Box64WineRootfsHelper.findReadyWineRootfs(context)
            WineDllCatalog.scanInstalledDllFiles(prefixDir, wineRootfs) to
                WineBuiltinExeCatalog.scanWineSystemExecutables(prefixDir, wineRootfs)
        }
        installedDlls = dlls
        installedExes = exes
    }

    val extScope = rememberCoroutineScope()
    var selectedExtPackCategory by remember { mutableStateOf<SnappyAutoDownloader.ExtensionCategory?>(null) }
    var extInstallBusy by remember { mutableStateOf(false) }
    var extInstallStatus by remember { mutableStateOf<String?>(null) }
    var showAllFilteredExtensions by remember { mutableStateOf(false) }

    var readinessTick by remember { mutableIntStateOf(0) }
    var readinessBusy by remember { mutableStateOf(false) }
    var dllReadiness by remember(vmId, config.dxWrapper) {
        mutableStateOf<WineAutoDllManager.LoadedDllsReadinessReport?>(null)
    }
    LaunchedEffect(vmId, config.dxWrapper, config.customDllOverrides.size, readinessTick) {
        if (vmId > 0) {
            val prefixDir = File(context.filesDir, "wine_prefix_vm_$vmId")
            dllReadiness = withContext(Dispatchers.IO) {
                WineAutoDllManager.inspectPrefixDllStatus(context.filesDir, prefixDir, config)
            }
        }
    }

    // -1. Loaded DLLs & Runtime Readiness Status Panel (PE-Verified Auto-Loader)
    val readiness = dllReadiness
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens = tokens)
            .padding(14.dp)
            .testTag("wine_loaded_dlls_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Loaded DLLs & Runtime Readiness",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = readiness?.let {
                        "${it.activeWrapperLabel} • stamp ${it.manifestStampShort} • cache ${it.shaderCacheKey}"
                    } ?: "Inspecting prefix system32 / syswow64...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FilledTonalButton(
                onClick = {
                    if (vmId > 0 && !readinessBusy) {
                        readinessBusy = true
                        extScope.launch {
                            val prefixDir = File(context.filesDir, "wine_prefix_vm_$vmId")
                            withContext(Dispatchers.IO) {
                                WineAutoDllManager.syncPrefixDlls(
                                    filesDir = context.filesDir,
                                    prefixDir = prefixDir,
                                    config = config,
                                    forceRestage = true
                                )
                            }
                            readinessTick++
                            readinessBusy = false
                        }
                    }
                },
                enabled = vmId > 0 && !readinessBusy,
                shape = tokens.buttonShape(),
                colors = snapVmTonalButtonColors(tokens),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_loaded_dlls_refresh_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Re-stage DLLs",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (readinessBusy) "Syncing..." else "Re-stage")
            }
        }
        if (readiness != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = "system32: ${readiness.system32Active.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = "syswow64: ${readiness.syswow64Active.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (readiness.monoReady) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = if (readiness.monoReady) "Mono: Ready" else "Mono: Not Installed",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (readiness.monoReady) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (readiness.geckoReady) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = if (readiness.geckoReady) "Gecko: Ready" else "Gecko: Not Installed",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (readiness.geckoReady) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            if (readiness.system32Active.isNotEmpty()) {
                Text(
                    text = "system32 (64-bit): " + readiness.system32Active.joinToString(", ") { "${it.fileName} [${it.sourcePack}]" },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (readiness.syswow64Active.isNotEmpty()) {
                Text(
                    text = "syswow64 (32-bit): " + readiness.syswow64Active.joinToString(", ") { "${it.fileName} [${it.sourcePack}]" },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (readiness.system32Active.isEmpty() && readiness.syswow64Active.isEmpty()) {
                Text(
                    text = "No extra native DLL packs staged yet — using active Wine runtime builtins.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (readiness.rejectedDlls.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Blocked ${readiness.rejectedDlls.size} invalid/mismatched DLL(s): " +
                            readiness.rejectedDlls.take(3).joinToString("; ") { "${it.fileName} (${it.reason})" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
            Text(
                text = "WINEDLLOVERRIDES=${readiness.mergedOverrides}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    // 0. Runtime Extensions & Files (61 Verified Proton & Vanilla Wine Modules)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens = tokens)
            .padding(14.dp)
            .testTag("wine_runtime_extensions_hub_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Runtime Extensions & Files (${SnappyAutoDownloader.VERIFIED_PACKAGE_IDS.size} Verified)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Official Microsoft, Valve/Proton, DXVK, VKD3D & Mesa packs with multi-mirror failover.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                enabled = !extInstallBusy,
                onClick = {
                    extScope.launch {
                        extInstallBusy = true
                        extInstallStatus = "Auditing active runtime & filling missing essentials..."
                        val cid = vmId.coerceAtLeast(1)
                        val prefixDir = File(context.filesDir, "wine_prefix_vm_$cid").apply { mkdirs() }
                        val audit = withContext(Dispatchers.IO) {
                            Box64WineRootfsHelper.findReadyWineRootfs(context)?.let { ProtonRuntimeAuditor.auditRuntime(it) }
                        }
                        val targetIds = buildList {
                            add("vcredist_aio")
                            add("vcredist_x86")
                            add("tls_ca_bundle")
                            if (audit != null && !audit.hasMfplatAndWinedmo) add("winedmo_proton_media")
                            add("core_fonts")
                        }
                        val report = SnappyAutoDownloader.downloadAndInstallBundle(
                            context = context,
                            filesDir = context.filesDir,
                            containerId = cid,
                            prefixDir = prefixDir,
                            packageIds = targetIds,
                            onProgress = { p -> extInstallStatus = "${p.displayName}: ${p.statusText}" }
                        )
                        extInstallStatus = report.summary
                        importedDllRefreshTick++
                        extInstallBusy = false
                    }
                },
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_ext_autofill_missing_btn")
            ) {
                Text("Auto-Fill Missing", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
        }

        // 5 One-Tap Preset Bundles
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SnappyAutoDownloader.PRESET_BUNDLES.forEach { preset ->
                OutlinedButton(
                    enabled = !extInstallBusy,
                    onClick = {
                        extScope.launch {
                            extInstallBusy = true
                            extInstallStatus = "Installing ${preset.displayName} (${preset.packageIds.size} modules)..."
                            val cid = vmId.coerceAtLeast(1)
                            val prefixDir = File(context.filesDir, "wine_prefix_vm_$cid").apply { mkdirs() }
                            val report = SnappyAutoDownloader.downloadAndInstallBundle(
                                context = context,
                                filesDir = context.filesDir,
                                containerId = cid,
                                prefixDir = prefixDir,
                                packageIds = preset.packageIds,
                                onProgress = { p -> extInstallStatus = "${p.displayName}: ${p.statusText}" }
                            )
                            extInstallStatus = "${preset.displayName}: ${report.summary}"
                            importedDllRefreshTick++
                            extInstallBusy = false
                        }
                    },
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_ext_preset_${preset.id}")
                ) {
                    Text(preset.displayName, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Category Filter Chips
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = selectedExtPackCategory == null,
                onClick = {
                    selectedExtPackCategory = null
                    showAllFilteredExtensions = false
                },
                label = { Text("All (${SnappyAutoDownloader.VERIFIED_PACKAGE_IDS.size})") },
                colors = snapVmFilterChipColors(tokens),
                border = snapVmFilterChipBorder(tokens, selectedExtPackCategory == null),
                modifier = Modifier.heightIn(min = 48.dp).testTag("wine_ext_cat_all")
            )
            SnappyAutoDownloader.ExtensionCategory.entries.forEach { cat ->
                val count = SnappyAutoDownloader.listExtensionsByCategory(cat).size
                FilterChip(
                    selected = selectedExtPackCategory == cat,
                    onClick = {
                        selectedExtPackCategory = cat
                        showAllFilteredExtensions = false
                    },
                    label = { Text("${cat.label} ($count)") },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selectedExtPackCategory == cat),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("wine_ext_cat_${cat.id}")
                )
            }
        }

        // Actionable Filtered Modules List (1-tap Install per module)
        val filteredModules = remember(selectedExtPackCategory) {
            SnappyAutoDownloader.listExtensionsByCategory(selectedExtPackCategory)
        }
        val visibleModules = if (showAllFilteredExtensions) filteredModules else filteredModules.take(10)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            visibleModules.forEach { spec ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = spec.displayName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${spec.description} (~${spec.approxSizeMb} MB)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    FilledTonalButton(
                        enabled = !extInstallBusy,
                        onClick = {
                            extScope.launch {
                                extInstallBusy = true
                                extInstallStatus = "Downloading ${spec.displayName}..."
                                val cid = vmId.coerceAtLeast(1)
                                val prefixDir = File(context.filesDir, "wine_prefix_vm_$cid").apply { mkdirs() }
                                val report = SnappyAutoDownloader.downloadAndInstallBundle(
                                    context = context,
                                    filesDir = context.filesDir,
                                    containerId = cid,
                                    prefixDir = prefixDir,
                                    packageIds = listOf(spec.id),
                                    onProgress = { p -> extInstallStatus = "${p.displayName}: ${p.statusText}" }
                                )
                                extInstallStatus = report.results.firstOrNull()?.message ?: report.summary
                                importedDllRefreshTick++
                                extInstallBusy = false
                            }
                        },
                        colors = snapVmTonalButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_ext_install_${spec.id}")
                    ) {
                        Text("Install", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (filteredModules.size > 10) {
                OutlinedButton(
                    onClick = { showAllFilteredExtensions = !showAllFilteredExtensions },
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("wine_ext_toggle_show_all")
                ) {
                    Text(
                        if (showAllFilteredExtensions) "Show Fewer Modules" else "Show All ${filteredModules.size} Modules"
                    )
                }
            }
        }

        extInstallStatus?.let { status ->
            Text(
                text = status,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("wine_ext_install_status")
            )
        }
    }

    // 1. DLL Override Bundles & Custom .DLL Override Manager
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens = tokens)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Extension,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Wine DLL Overrides (.dll / .drv / .ocx)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = "${config.customDllOverrides.size} active",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.secondary
            )
        }
        Text(
            text = "Applies directly to WINEDLLOVERRIDES and HKCU\\Software\\Wine\\DllOverrides in user.reg.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // One-tap DLL Preset Bundles
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                Triple("DirectX + D3DX", WineDllCatalog.DIRECTX_GAMING_BUNDLE, "wine_dll_bundle_dx"),
                Triple("DX12 VKD3D", WineDllCatalog.DX12_VKD3D_BUNDLE, "wine_dll_bundle_dx12"),
                Triple("Classic DirectDraw", WineDllCatalog.CLASSIC_DIRECTDRAW_BUNDLE, "wine_dll_bundle_ddraw"),
                Triple("VC++ 2005–2022", WineDllCatalog.VCPP_RUNTIMES_BUNDLE, "wine_dll_bundle_vcpp"),
                Triple("Office / Win32", WineDllCatalog.WIN32_OFFICE_BUNDLE, "wine_dll_bundle_office"),
                Triple("Audio & Media", WineDllCatalog.AUDIO_MEDIA_BUNDLE, "wine_dll_bundle_audio"),
                Triple("Game Middleware", WineDllCatalog.MODERN_GAME_MIDDLEWARE_BUNDLE, "wine_dll_bundle_middleware"),
                Triple("Codecs & .NET", WineDllCatalog.MEDIA_CODECS_WEB_BUNDLE, "wine_dll_bundle_codecs_web")
            ).forEach { (label, bundle, tag) ->
                FilledTonalButton(
                    onClick = {
                        val merged = LinkedHashMap(config.customDllOverrides)
                        merged.putAll(bundle)
                        onChange(config.copy(customDllOverrides = merged))
                    },
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .testTag(tag)
                ) {
                    Text(text = "+ $label", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                }
            }
            if (config.customDllOverrides.isNotEmpty()) {
                OutlinedButton(
                    onClick = { onChange(config.copy(customDllOverrides = emptyMap())) },
                    shape = tokens.buttonShape(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .testTag("wine_dll_clear_all")
                ) {
                    Text(text = "Clear All", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        // Active Custom DLL Overrides List
        if (config.customDllOverrides.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Active Custom DLL Overrides (tap mode to cycle)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                config.customDllOverrides.entries.forEach { (dllKey, mode) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (dllKey.endsWith(".drv")) dllKey else "$dllKey.dll",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        OutlinedButton(
                            onClick = {
                                val nextIdx = (WineDllCatalog.OVERRIDE_MODES.indexOf(mode).coerceAtLeast(0) + 1) %
                                    WineDllCatalog.OVERRIDE_MODES.size
                                val updated = LinkedHashMap(config.customDllOverrides)
                                updated[dllKey] = WineDllCatalog.OVERRIDE_MODES[nextIdx]
                                onChange(config.copy(customDllOverrides = updated))
                            },
                            shape = tokens.buttonShape(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier
                                .heightIn(min = 38.dp)
                                .testTag("wine_active_dll_cycle_$dllKey")
                        ) {
                            Text(
                                text = mode.uppercase(Locale.ROOT),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        IconButton(
                            onClick = {
                                val updated = LinkedHashMap(config.customDllOverrides)
                                updated.remove(dllKey)
                                onChange(config.copy(customDllOverrides = updated))
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("wine_remove_dll_$dllKey")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Remove $dllKey override",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        // Add Arbitrary Custom .DLL Override
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = customDllInput,
                onValueChange = { customDllInput = it },
                label = { Text("Add .dll / .drv (e.g. d3dx9_43.dll)") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("wine_custom_dll_input")
            )
            OutlinedButton(
                onClick = {
                    val nextIdx = (WineDllCatalog.OVERRIDE_MODES.indexOf(customDllMode).coerceAtLeast(0) + 1) %
                        WineDllCatalog.OVERRIDE_MODES.size
                    customDllMode = WineDllCatalog.OVERRIDE_MODES[nextIdx]
                },
                shape = tokens.buttonShape(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_custom_dll_mode_btn")
            ) {
                Text(
                    text = WineDllCatalog.toWineEnvToken(customDllMode).uppercase(Locale.ROOT),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }
            FilledTonalButton(
                onClick = {
                    val normalized = WineDllCatalog.normalizeOverrideKey(customDllInput)
                    if (normalized.isNotEmpty()) {
                        val updated = LinkedHashMap(config.customDllOverrides)
                        updated[normalized] = customDllMode
                        onChange(config.copy(customDllOverrides = updated))
                        customDllInput = ""
                    }
                },
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("wine_add_custom_dll_btn")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add DLL Override", modifier = Modifier.size(18.dp))
            }
        }

        // 1-Tap Custom .DLL File Importer (PE header auto-routing + native,builtin override)
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Custom Windows .dll Importer",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "Inspects PE header: 64-bit (0x8664) → system32, 32-bit (0x014C) → syswow64 & sets \"native,builtin\".",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                    FilledTonalButton(
                        onClick = onImportCustomDll,
                        colors = snapVmTonalButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_import_custom_dll_btn")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Import Custom .dll", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                }
                if (importedCustomDlls.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        importedCustomDlls.forEach { rec ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = rec.fileName,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.textPrimary
                                    )
                                    val archBadge = when (rec.arch) {
                                        WinePeArch.X64 -> "x64 (0x8664) • system32"
                                        WinePeArch.X86 -> "x86 (0x014C) • syswow64"
                                        WinePeArch.UNKNOWN -> "system32"
                                    }
                                    Text(
                                        text = "$archBadge • native,builtin",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (vmId > 0) {
                                            val prefixDir = File(context.filesDir, "wine_prefix_vm_$vmId")
                                            val updatedCfg = WineMissingDllDetector.removeCustomDllImport(
                                                prefixDir = prefixDir,
                                                config = config,
                                                filesDir = context.filesDir,
                                                dllBaseName = rec.dllBaseName
                                            )
                                            onChange(updatedCfg)
                                            importedDllRefreshTick++
                                        }
                                    },
                                    modifier = Modifier
                                        .size(40.dp)
                                        .testTag("wine_remove_imported_dll_${rec.dllBaseName}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Remove imported ${rec.fileName}",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Browse & Filter Complete Wine DLL Catalog
        OutlinedTextField(
            value = dllSearch,
            onValueChange = { dllSearch = it },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            placeholder = { Text("Filter ${WineDllCatalog.ALL_DLLS.size} Wine/Windows DLLs (d3d11, vcruntime, xaudio...)") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wine_dll_catalog_search")
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = selectedDllCategory == null,
                onClick = { selectedDllCategory = null },
                label = { Text("All (${WineDllCatalog.ALL_DLLS.size})", style = MaterialTheme.typography.labelSmall) },
                colors = snapVmFilterChipColors(tokens),
                border = snapVmFilterChipBorder(tokens, selectedDllCategory == null),
                shape = tokens.buttonShape(),
                modifier = Modifier.testTag("wine_dll_cat_all")
            )
            WineDllCategory.entries.forEach { cat ->
                val selected = selectedDllCategory == cat
                FilterChip(
                    selected = selected,
                    onClick = { selectedDllCategory = if (selected) null else cat },
                    label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_dll_cat_${cat.id.lowercase(Locale.ROOT)}")
                )
            }
        }

        val filteredDlls = remember(dllSearch, selectedDllCategory) {
            val q = dllSearch.trim().lowercase(Locale.ROOT)
            WineDllCatalog.ALL_DLLS.filter { spec ->
                (selectedDllCategory == null || spec.category == selectedDllCategory) &&
                    (q.isEmpty() ||
                        spec.fileName.lowercase(Locale.ROOT).contains(q) ||
                        spec.description.lowercase(Locale.ROOT).contains(q))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            filteredDlls.take(36).forEach { spec ->
                val activeMode = config.customDllOverrides[spec.overrideKey]
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (activeMode != null) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (activeMode != null) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = spec.fileName,
                                style = MaterialTheme.typography.labelLarge,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = spec.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val updated = LinkedHashMap(config.customDllOverrides)
                                if (activeMode == null) {
                                    updated[spec.overrideKey] = spec.recommendedMode
                                } else {
                                    val idx = WineDllCatalog.OVERRIDE_MODES.indexOf(activeMode)
                                    if (idx < 0 || idx == WineDllCatalog.OVERRIDE_MODES.lastIndex) {
                                        updated.remove(spec.overrideKey)
                                    } else {
                                        updated[spec.overrideKey] = WineDllCatalog.OVERRIDE_MODES[idx + 1]
                                    }
                                }
                                onChange(config.copy(customDllOverrides = updated))
                            },
                            shape = tokens.buttonShape(),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .testTag("wine_dll_item_${spec.overrideKey}")
                        ) {
                            Text(
                                text = activeMode?.uppercase(Locale.ROOT) ?: "DEFAULT",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
            if (filteredDlls.size > 36) {
                Text(
                    text = "Showing 36 of ${filteredDlls.size} DLLs — type in the search box or pick a category above to narrow down.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    // 2. Live On-Disk Prefix / Rootfs .DLL & .EXE Inspector
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens = tokens)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Live Prefix & Rootfs .DLL / .EXE Scanner",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            FilledTonalButton(
                onClick = {
                    showLiveBinariesSection = true
                    scanRefreshNonce++
                },
                colors = snapVmTonalButtonColors(tokens),
                shape = tokens.buttonShape(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .testTag("wine_scan_live_binaries_btn")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (showLiveBinariesSection) "Rescan" else "Scan Disk",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Text(
            text = "Inspects actual .dll, .drv, .ocx, .cpl, and .exe files installed inside this container's system32/syswow64 and Proton/Wine rootfs.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (showLiveBinariesSection) {
            Text(
                text = "Detected on disk: ${installedDlls.size} libraries (.dll/.drv/.ocx/.cpl) • ${installedExes.size} executables (.exe)",
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.secondary
            )
            if (installedExes.isNotEmpty()) {
                Text(
                    text = "System .EXE Binaries (tap to set as container launch target)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    installedExes.take(24).forEach { exe ->
                        val selected = config.launchExecutablePath.equals(exe.fileName, ignoreCase = true) ||
                            config.launchExecutablePath.equals(exe.guestPath, ignoreCase = true)
                        FilterChip(
                            selected = selected,
                            onClick = { onChange(config.copy(launchExecutablePath = exe.fileName)) },
                            leadingIcon = { Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(14.dp)) },
                            label = { Text(exe.fileName, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace) },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, selected),
                            shape = tokens.buttonShape()
                        )
                    }
                }
            }
            if (installedDlls.isNotEmpty()) {
                Text(
                    text = "Detected .DLL / .DRV Files (tap to add native,builtin override)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    installedDlls.take(30).forEach { dll ->
                        val key = WineDllCatalog.normalizeOverrideKey(dll.fileName)
                        val isOverridden = config.customDllOverrides.containsKey(key)
                        FilterChip(
                            selected = isOverridden,
                            onClick = {
                                val updated = LinkedHashMap(config.customDllOverrides)
                                if (isOverridden) updated.remove(key) else updated[key] = "native,builtin"
                                onChange(config.copy(customDllOverrides = updated))
                            },
                            label = {
                                Text(
                                    text = "${dll.fileName} (${(dll.sizeBytes / 1024).coerceAtLeast(1)}KB)",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace
                                )
                            },
                            colors = snapVmFilterChipColors(tokens),
                            border = snapVmFilterChipBorder(tokens, isOverridden),
                            shape = tokens.buttonShape()
                        )
                    }
                }
            }
            if (installedDlls.isEmpty() && installedExes.isEmpty()) {
                Text(
                    text = "No prefix or Wine rootfs binaries found yet — download Proton 11 / 10 or boot the container once to populate system32.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    // 3. Wine File Extensions & Registry Handlers
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens = tokens)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Wine Environment File Extensions (${WineFileExtensionRegistry.ALL_EXTENSIONS.size} types)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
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
                    text = "Register Wine File Associations in user.reg",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Maps .msi, .msp, .reg, .cpl, .bat, .cmd, .vbs, .js, .wsf, .hta, .chm, .hlp, .inf, .ini, .cfg, .txt & .rtf in Software\\Classes",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = config.enableFileAssociationsInReg,
                onCheckedChange = { onChange(config.copy(enableFileAssociationsInReg = it)) },
                modifier = Modifier.testTag("wine_toggle_file_associations_reg")
            )
        }

        OutlinedTextField(
            value = extSearch,
            onValueChange = { extSearch = it },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            placeholder = { Text("Search file extensions (.msi, .cpl, .reg, .ocx, .wcp, .ttf...)") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wine_ext_search")
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = selectedExtCategory == null,
                onClick = { selectedExtCategory = null },
                label = { Text("All (${WineFileExtensionRegistry.ALL_EXTENSIONS.size})", style = MaterialTheme.typography.labelSmall) },
                colors = snapVmFilterChipColors(tokens),
                border = snapVmFilterChipBorder(tokens, selectedExtCategory == null),
                shape = tokens.buttonShape(),
                modifier = Modifier.testTag("wine_ext_cat_all")
            )
            WineFileExtensionCategory.entries.forEach { cat ->
                val selected = selectedExtCategory == cat
                FilterChip(
                    selected = selected,
                    onClick = { selectedExtCategory = if (selected) null else cat },
                    label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) },
                    colors = snapVmFilterChipColors(tokens),
                    border = snapVmFilterChipBorder(tokens, selected),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("wine_ext_cat_${cat.id.lowercase(Locale.ROOT)}")
                )
            }
        }

        val filteredExts = remember(extSearch, selectedExtCategory) {
            val q = extSearch.trim().lowercase(Locale.ROOT)
            WineFileExtensionRegistry.ALL_EXTENSIONS.filter { ext ->
                (selectedExtCategory == null || ext.category == selectedExtCategory) &&
                    (q.isEmpty() ||
                        ext.extension.lowercase(Locale.ROOT).contains(q) ||
                        ext.title.lowercase(Locale.ROOT).contains(q) ||
                        ext.wineHandler.lowercase(Locale.ROOT).contains(q) ||
                        ext.description.lowercase(Locale.ROOT).contains(q))
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            filteredExts.forEach { spec ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = spec.extension,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                            Text(
                                text = spec.title,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (spec.launchableInWine) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Text(
                                        text = "Runnable",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = "Handler: ${spec.wineHandler}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = spec.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
