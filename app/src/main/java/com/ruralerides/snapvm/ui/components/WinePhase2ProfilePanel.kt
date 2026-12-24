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
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.core.wine.WineProfileEngine
import com.ruralerides.snapvm.core.wine.WineRuntimeManager
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmTonalButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Phase 2 Inside-Wine Engine Control Panel (`WinePhase2ProfilePanel`).
 *
 * Exposes production controls for:
 * - Native Wayland (`winewayland.drv`) vs. embedded Xlorie/X11 (`winex11.drv`) one-tap toggle
 * - Bionic Proton 11 ARM64EC + FEXCore 2603+ RPMalloc/CodeBuffer + WowBox64 32-bit fallback
 * - Configurable persistent FEX DiskCache (`1–4 GB` cap) with real on-disk accounting & LRU prune
 * - Granular per-app FEXCore memory model (`FEX_TSOENABLED`, `FEX_VECTORTSOENABLED`,
 *   `FEX_MEMCPYSETTSOENABLED`, `FEX_HALFBARRIERTSOENABLED`)
 * - Execution optimizers (`FEX_X87REDUCEDPRECISION`, `FEX_MULTIBLOCK`, `FEX_SMCCHECKS`,
 *   `FEX_JITFEATURES=enablex87fip`, Qualcomm Oryon RNG workaround)
 * - Sync (`ESync` / `FSync` / `NTSync` + `WINE_FAST_YIELD=1`), dynamic Prime/Performance CPU
 *   affinity pinning, and persistent DXVK/VKD3D/GPL shader pipeline caches.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WinePhase2ProfilePanel(
    containerId: String,
    executableInput: String,
    filesDir: File,
    onStatusMessage: (String) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val scope = rememberCoroutineScope()

    val profileEngine = remember(filesDir) { WineProfileEngine(filesDir) }
    val runtimeManager = remember(filesDir) { WineRuntimeManager(filesDir) }

    var containerSettings by remember(containerId) {
        mutableStateOf(WineProfileEngine.ContainerWineSettings(containerId = containerId))
    }
    var appProfile by remember(containerId, executableInput) {
        mutableStateOf(
            WineProfileEngine.PerAppWineFexProfile(
                executableKey = profileEngine.normalizeExecutableKey(executableInput),
                displayName = executableInput.ifBlank { "default.exe" }
            )
        )
    }
    var fexConfig by remember(filesDir) { mutableStateOf(WineRuntimeManager.FexRuntimeConfig()) }
    var activeRuntimeName by remember { mutableStateOf("Bionic Proton 11 ARM64EC (Default)") }
    var fexCacheBytes by remember { mutableLongStateOf(0L) }
    var cpuTopology by remember { mutableStateOf<WineProfileEngine.CpuClusterTopology?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    val normalizedExe = remember(executableInput) {
        profileEngine.normalizeExecutableKey(executableInput.ifBlank { "default.exe" })
    }

    LaunchedEffect(containerId, normalizedExe, reloadTick) {
        withContext(Dispatchers.IO) {
            val loadedSettings = profileEngine.loadContainerSettings(containerId)
            val loadedProfile = profileEngine.loadOrDefaultAppProfile(containerId, normalizedExe)
            val rtState = runtimeManager.refresh()
            val activeRt = runtimeManager.getActiveRuntime()
            val topo = profileEngine.probeCpuTopology()
            withContext(Dispatchers.Main) {
                containerSettings = loadedSettings
                appProfile = loadedProfile
                fexConfig = rtState.fexConfig
                fexCacheBytes = rtState.fexDiskCacheBytes
                activeRuntimeName = activeRt?.let { "${it.displayName} (${it.version})" }
                    ?: "Bionic Proton 11 ARM64EC (Auto-Provisioned)"
                cpuTopology = topo
            }
        }
    }

    Surface(
        shape = tokens.nestedPanelShape(),
        color = tokens.backgroundColor,
        border = BorderStroke(1.dp, tokens.secondaryAccent.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wine_phase2_profile_panel")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = "Bionic Proton ARM64EC and FEXCore Engine",
                    tint = tokens.secondaryAccent,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PROTON 11 ARM64EC • FEXCORE & WAYLAND ENGINE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.secondaryAccent
                    )
                    Text(
                        text = activeRuntimeName,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }

            // 1. One-tap Native Wayland vs Xlorie/X11 Display Driver Switch
            Text(
                text = "DISPLAY DRIVER (PER-CONTAINER)",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                WineProfileEngine.WineDisplayDriverMode.entries.forEach { mode ->
                    FilterChip(
                        selected = containerSettings.displayDriverMode == mode,
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                val updated = profileEngine.setContainerDisplayDriver(containerId, mode)
                                withContext(Dispatchers.Main) {
                                    containerSettings = updated
                                    onStatusMessage("Display driver switched to ${mode.label}")
                                }
                            }
                        },
                        label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_display_driver_${mode.id}")
                    )
                }
            }

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

            // 2. FEX 2603+ DiskCache (1–4 GB cap + LRU Prune) & WowBox64 32-bit Fallback
            Text(
                text = "FEX 2603+ DISKCACHE & 32-BIT TRANSLATOR",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            val usedMb = String.format(Locale.US, "%.1f", fexCacheBytes / (1024.0 * 1024.0))
            Text(
                text = "DiskCache Usage: $usedMb MB / ${fexConfig.diskCacheCapMb} MB • CodeBuffer: ${fexConfig.codeBufferSizeMb} MB",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary,
                modifier = Modifier.testTag("wine_fex_diskcache_usage_text")
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(1024 to "1 GB", 2048 to "2 GB", 3072 to "3 GB", 4096 to "4 GB").forEach { (capMb, label) ->
                    FilterChip(
                        selected = fexConfig.diskCacheCapMb == capMb,
                        onClick = {
                            val next = fexConfig.copy(diskCacheCapMb = capMb)
                            fexConfig = next
                            scope.launch(Dispatchers.IO) {
                                runtimeManager.updateFexConfig(next)
                            }
                        },
                        label = { Text(label) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_fex_cache_cap_$capMb")
                    )
                }
                FilledTonalButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            val result = runtimeManager.pruneFexDiskCacheLru()
                            withContext(Dispatchers.Main) {
                                fexCacheBytes = result.afterBytes
                                onStatusMessage(
                                    if (result.prunedFilesCount > 0) {
                                        "Pruned ${result.prunedFilesCount} old FEX cache files (${result.freedBytes / 1024L} KiB freed)."
                                    } else {
                                        "FEX DiskCache is already within its ${fexConfig.diskCacheCapMb} MB cap."
                                    }
                                )
                            }
                        }
                    },
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_fex_cache_prune_btn")
                ) {
                    Icon(Icons.Default.CleaningServices, contentDescription = "Prune FEX DiskCache", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Prune LRU", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
                FilledTonalButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            val cleared = WineProfileEngine.clearAllTranslatorAndShaderCaches(filesDir)
                            val updatedRt = runtimeManager.refresh()
                            withContext(Dispatchers.Main) {
                                fexCacheBytes = updatedRt.fexDiskCacheBytes
                                val freedMb = String.format(Locale.US, "%.2f", cleared.bytesReclaimed / (1024.0 * 1024.0))
                                onStatusMessage(
                                    if (cleared.filesDeleted > 0) {
                                        "Cleared ${cleared.filesDeleted} shader/JIT cache files ($freedMb MB reclaimed)."
                                    } else {
                                        "All DXVK, VKD3D, Mesa, FEX, and Box64 caches are already clean."
                                    }
                                )
                            }
                        }
                    },
                    colors = snapVmTonalButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_clear_all_caches_btn")
                ) {
                    Icon(Icons.Default.CleaningServices, contentDescription = "Clear all shader and translator caches", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Clear All Caches", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }

            Phase2ToggleRow(
                title = "WowBox64 32-bit Fallback",
                subtitle = "Route 32-bit WoW64 workloads through WowBox64 when installed",
                checked = appProfile.preferWowBox64For32Bit,
                testTag = "wine_wowbox64_fallback_switch",
                onCheckedChange = { appProfile = appProfile.copy(preferWowBox64For32Bit = it) }
            )

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

            // 2b. Clean Safe / Balanced / Turbo Translator Presets (FEXCore + Box64 aligned)
            Text(
                text = "TRANSLATOR PROFILE PRESET (FEXCORE + BOX64)",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            Text(
                text = appProfile.translatorPerfTier.summary,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary,
                modifier = Modifier.testTag("wine_translator_preset_summary")
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                WineProfileEngine.TranslatorPerfTier.entries.forEach { tier ->
                    FilterChip(
                        selected = appProfile.translatorPerfTier == tier,
                        onClick = {
                            appProfile = WineProfileEngine.applyTranslatorPreset(appProfile, tier)
                            onStatusMessage("Applied ${tier.label} translator preset: ${tier.summary}")
                        },
                        label = { Text(tier.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_translator_preset_${tier.id}")
                    )
                }
            }

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

            // 3. Granular FEXCore Memory Model (TSO)
            Text(
                text = "FEXCORE MEMORY MODEL (FOR $normalizedExe)",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            Phase2ToggleRow(
                title = "FEX_TSOENABLED",
                subtitle = "Strict x86 Total Store Order memory semantics",
                checked = appProfile.fexTsoEnabled,
                testTag = "wine_fex_tso_switch",
                onCheckedChange = { appProfile = appProfile.copy(fexTsoEnabled = it) }
            )
            Phase2ToggleRow(
                title = "FEX_VECTORTSOENABLED",
                subtitle = "TSO ordering on SSE/AVX vector loads & stores",
                checked = appProfile.fexVectorTsoEnabled,
                testTag = "wine_fex_vector_tso_switch",
                onCheckedChange = { appProfile = appProfile.copy(fexVectorTsoEnabled = it) }
            )
            Phase2ToggleRow(
                title = "FEX_MEMCPYSETTSOENABLED",
                subtitle = "TSO ordering on rep movs/stos memory operations",
                checked = appProfile.fexMemcpySetTsoEnabled,
                testTag = "wine_fex_memcpy_tso_switch",
                onCheckedChange = { appProfile = appProfile.copy(fexMemcpySetTsoEnabled = it) }
            )
            Phase2ToggleRow(
                title = "FEX_HALFBARRIERTSOENABLED",
                subtitle = "ARMv8.3 half-barrier TSO optimization for higher FPS",
                checked = appProfile.fexHalfBarrierTsoEnabled,
                testTag = "wine_fex_halfbarrier_tso_switch",
                onCheckedChange = { appProfile = appProfile.copy(fexHalfBarrierTsoEnabled = it) }
            )

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

            // 4. Execution Optimizers & Qualcomm Oryon RNG Workaround
            Text(
                text = "EXECUTION OPTIMIZERS & SILICON WORKAROUNDS",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            Phase2ToggleRow(
                title = "FEX_X87REDUCEDPRECISION=1",
                subtitle = "Fast 64-bit IEEE math instead of software 80-bit x87",
                checked = appProfile.fexX87ReducedPrecision,
                testTag = "wine_fex_x87_reduced_switch",
                onCheckedChange = { appProfile = appProfile.copy(fexX87ReducedPrecision = it) }
            )
            Phase2ToggleRow(
                title = "FEX_MULTIBLOCK=1",
                subtitle = "Compile multi-block JIT traces for lower overhead",
                checked = appProfile.fexMultiblock,
                testTag = "wine_fex_multiblock_switch",
                onCheckedChange = { appProfile = appProfile.copy(fexMultiblock = it) }
            )
            Phase2ToggleRow(
                title = "FEX_JITFEATURES=enablex87fip",
                subtitle = "Preserve x87 FIP/FDP pointers for legacy DRM/physics",
                checked = appProfile.fexEnableX87Fip,
                testTag = "wine_fex_x87fip_switch",
                onCheckedChange = { appProfile = appProfile.copy(fexEnableX87Fip = it) }
            )
            Phase2ToggleRow(
                title = "Qualcomm Oryon RNG Workaround",
                subtitle = "Mitigates Snapdragon 8 Elite RNDR stalls (FEX_DISABLE_RNDR=1)",
                checked = appProfile.qualcommOryonRngWorkaround,
                testTag = "wine_fex_oryon_rng_switch",
                onCheckedChange = { appProfile = appProfile.copy(qualcommOryonRngWorkaround = it) }
            )

            Text(
                text = "SELF-MODIFYING CODE (FEX_SMCCHECKS)",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                WineProfileEngine.FexSmcChecksMode.entries.forEach { smc ->
                    FilterChip(
                        selected = appProfile.fexSmcChecks == smc,
                        onClick = { appProfile = appProfile.copy(fexSmcChecks = smc) },
                        label = { Text(smc.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_fex_smc_${smc.value}")
                    )
                }
            }

            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))

            // 5. Sync, CPU Affinity & Shader / GPL Caches
            Text(
                text = "SYNC PRIMITIVE & CPU CLUSTER AFFINITY",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.primaryAccent
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                WineProfileEngine.WineSyncMode.entries.forEach { sync ->
                    FilterChip(
                        selected = appProfile.syncMode == sync,
                        onClick = { appProfile = appProfile.copy(syncMode = sync) },
                        label = { Text(sync.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_phase2_sync_${sync.id}")
                    )
                }
            }
            Phase2ToggleRow(
                title = "WINE_FAST_YIELD=1",
                subtitle = "Low-overhead spin/yield for high-FPS Wine threads",
                checked = appProfile.wineFastYield,
                testTag = "wine_fast_yield_switch",
                onCheckedChange = { appProfile = appProfile.copy(wineFastYield = it) }
            )

            cpuTopology?.let { topo ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = "Detected CPU Clusters",
                        tint = tokens.secondaryAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Detected Clusters: ${topo.summaryLabel()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    WineProfileEngine.CpuAffinityMode.AUTO_PRIME_PERF,
                    WineProfileEngine.CpuAffinityMode.PRIME_ONLY,
                    WineProfileEngine.CpuAffinityMode.ALL_CORES
                ).forEach { aff ->
                    FilterChip(
                        selected = appProfile.cpuAffinityMode == aff,
                        onClick = { appProfile = appProfile.copy(cpuAffinityMode = aff) },
                        label = { Text(aff.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("wine_affinity_${aff.id}")
                    )
                }
            }

            Phase2ToggleRow(
                title = "Persistent DXVK / VKD3D & GPL Async Cache",
                subtitle = "Per-prefix shader & Vulkan Graphics Pipeline Library cache",
                checked = appProfile.dxvkStateCacheEnabled && appProfile.dxvkGplAsyncCacheEnabled,
                testTag = "wine_shader_gpl_cache_switch",
                onCheckedChange = { enabled ->
                    appProfile = appProfile.copy(
                        dxvkStateCacheEnabled = enabled,
                        dxvkGplAsyncCacheEnabled = enabled,
                        vkd3dShaderCacheEnabled = enabled
                    )
                }
            )

            Button(
                onClick = {
                    val toSave = appProfile.copy(
                        executableKey = normalizedExe,
                        displayName = executableInput.trim().ifBlank { normalizedExe }
                    )
                    scope.launch(Dispatchers.IO) {
                        profileEngine.saveAppProfile(containerId, toSave)
                        profileEngine.saveContainerSettings(containerSettings)
                        runtimeManager.updateFexConfig(fexConfig)
                        withContext(Dispatchers.Main) {
                            onStatusMessage("Saved FEXCore + ${containerSettings.displayDriverMode.driverName} profile for $normalizedExe.")
                            reloadTick++
                        }
                    }
                },
                colors = snapVmPrimaryButtonColors(tokens),
                shape = tokens.buttonShape(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("wine_phase2_save_profile_btn")
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save FEXCore & Wayland Profile", fontWeight = FontWeight.Bold)
            }

            val wineCtx = androidx.compose.ui.platform.LocalContext.current
            val wcpRoot = remember(wineCtx.filesDir) {
                com.ruralerides.snapvm.core.wine.WcpComponentManager.getComponentsRoot(wineCtx.filesDir)
            }
            val wcpCount = remember(wcpRoot, reloadTick) {
                wcpRoot.listFiles()?.count { it.isDirectory || it.name.endsWith(".wcp") } ?: 0
            }
            val memMb = remember(wineCtx) {
                val mi = android.app.ActivityManager.MemoryInfo()
                (wineCtx.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.getMemoryInfo(mi)
                ((mi.totalMem / (1024L * 1024L)).toInt()).coerceAtLeast(4096)
            }
            val routing = remember(memMb, wcpCount) {
                com.ruralerides.snapvm.core.wine.WineArm64EcRoutingPolicy.selectExecutionPath(
                    is64BitWindowsApp = true,
                    isLegacyApp = false,
                    hostRamMb = memMb,
                    arm64EcPackInstalled = wcpCount > 0,
                    fexCorePackInstalled = wcpCount > 0
                )
            }
            HorizontalDivider(color = tokens.borderColor.copy(alpha = 0.35f))
            Surface(
                shape = tokens.nestedPanelShape(),
                color = tokens.backgroundColor.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, tokens.borderColor.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().testTag("wine_wave2_wcp_routing_card")
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "64-Bit Wine Path: ${routing.path.label}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "Modular .wcp Packs Installed: $wcpCount (${wcpRoot.name})",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = routing.reason,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun Phase2ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
