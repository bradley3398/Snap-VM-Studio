package com.ruralerides.snapvm.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.SnapLinuxProcessAndSecurityEngine
import com.ruralerides.snapvm.engine.SnapOciAndPackageEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapPrefixStudioEngine
import com.ruralerides.snapvm.engine.WineAudioBridgeServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Full-featured, reusable SnapLinux Container Configuration Sheet.
 *
 * Serves BOTH:
 * 1. `+ New Linux Container` creation wizard (with smart defaults pre-populated from `UniversalDeviceProfiler`)
 * 2. `Configure` on any already-created Linux container (or live from inside the SNAPVM-X11 Viewer),
 *    persisting cleanly to `config.json` without wiping or re-downloading the rootfs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapLinuxContainerConfigSheet(
    initialConfig: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig,
    isEditingExisting: Boolean,
    isCurrentlyRunning: Boolean = false,
    activeThemeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId,
    onDismiss: () -> Unit,
    onSave: (SnapLinuxContainerConfigStore.SnapLinuxContainerConfig, Boolean /* restartSession */) -> Unit,
    onRequestLocalArchiveCreate: ((SnapLinuxContainerConfigStore.SnapLinuxContainerConfig) -> Unit)? = null,
    onOciContainerCreated: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val sheetScope = rememberCoroutineScope()
    val dm = context.resources.displayMetrics
    val nativeLandscapeW = maxOf(dm.widthPixels, dm.heightPixels).coerceIn(1280, 3840)
    val nativeLandscapeH = minOf(dm.widthPixels, dm.heightPixels).coerceIn(720, 2160)

    var name by remember { mutableStateOf(initialConfig.name) }
    var distroId by remember { mutableStateOf(initialConfig.distroId) }
    var desktopProfileId by remember { mutableStateOf(initialConfig.desktopProfileId) }

    // Display & Sharpness
    var displayBackend by remember { mutableStateOf(initialConfig.displayBackend) }
    var resolutionPresetId by remember { mutableStateOf(initialConfig.resolutionPresetId) }
    var customWidthText by remember { mutableStateOf(initialConfig.screenWidth.toString()) }
    var customHeightText by remember { mutableStateOf(initialConfig.screenHeight.toString()) }
    var dpi by remember { mutableStateOf(initialConfig.dpi) }
    var scalingMode by remember { mutableStateOf(initialConfig.scalingMode) }
    var vsyncEnabled by remember { mutableStateOf(initialConfig.vsyncEnabled) }
    var autoFullscreenLandscape by remember { mutableStateOf(initialConfig.autoFullscreenLandscape) }

    // Theme & Layout
    var desktopLayout by remember { mutableStateOf(initialConfig.desktopLayout) }
    var themeId by remember { mutableStateOf(initialConfig.themeId) }
    var accentColorHex by remember { mutableStateOf(initialConfig.accentColorHex) }
    var enableConkyHud by remember { mutableStateOf(initialConfig.enableConkyHud) }

    // GPU, CPU & Gaming
    var gpuBackend by remember { mutableStateOf(initialConfig.gpuBackend) }
    var powerProfile by remember { mutableStateOf(initialConfig.powerProfile) }
    var enableMangoHud by remember { mutableStateOf(initialConfig.enableMangoHud) }
    var prewireSteamBox64 by remember { mutableStateOf(initialConfig.prewireSteamBox64) }
    var safeModeForced by remember { mutableStateOf(initialConfig.safeModeForced) }
    var forceNoSeccomp by remember { mutableStateOf(initialConfig.forceNoSeccomp) }

    // Audio, Input, Storage & Advanced
    var pulseAudioEnabled by remember { mutableStateOf(initialConfig.pulseAudioEnabled) }
    var audioLatencyPresetId by remember { mutableStateOf(initialConfig.audioLatencyPresetId) }
    var micPassthroughEnabled by remember { mutableStateOf(initialConfig.micPassthroughEnabled) }
    var preferredInputMode by remember { mutableStateOf(initialConfig.preferredInputMode) }
    var mountSnapShared by remember { mutableStateOf(initialConfig.mountSnapShared) }
    var mountWineDrives by remember { mutableStateOf(initialConfig.mountWineDrives) }
    val extraBindMounts = remember { mutableStateListOf<String>().apply { addAll(initialConfig.extraBindMounts) } }
    var newBindMountText by remember { mutableStateOf("") }
    var envVarsText by remember {
        mutableStateOf(
            initialConfig.customEnvVars.entries.joinToString("\n") { (k, v) -> "$k=$v" }
        )
    }
    var onBootScript by remember { mutableStateOf(initialConfig.onBootScript) }

    // Creation Source Mode (Standard Templates vs Rootless Docker Hub / OCI Registry Pull)
    var useOciSourceTab by remember { mutableStateOf(false) }
    var ociRefInput by remember { mutableStateOf("docker.io/library/debian:trixie") }
    var isOciPulling by remember { mutableStateOf(false) }
    var ociPullProgress by remember { mutableFloatStateOf(0f) }
    var ociPullStage by remember { mutableStateOf("") }
    val ociPullLogs = remember { mutableStateListOf<String>() }

    // Non-root Linux User & Advanced PRoot Controls
    var linuxUserName by remember { mutableStateOf(initialConfig.linuxUserName) }
    var passwordlessAccount by remember { mutableStateOf(initialConfig.passwordlessAccount) }
    var autoFillUsername by remember { mutableStateOf(initialConfig.autoFillUsername) }
    var hostname by remember { mutableStateOf(initialConfig.hostname) }
    var kernelReleaseSpoof by remember { mutableStateOf(initialConfig.kernelReleaseSpoof) }
    var link2SymlinkEnabled by remember { mutableStateOf(initialConfig.link2SymlinkEnabled) }
    var customDnsText by remember { mutableStateOf(initialConfig.customDnsServers.joinToString(", ")) }
    var biometricLockEnabled by remember { mutableStateOf(initialConfig.biometricLockEnabled) }
    var ephemeralSandboxMode by remember { mutableStateOf(initialConfig.ephemeralSandboxMode) }
    var cpuAffinityTier by remember { mutableStateOf(initialConfig.cpuAffinityTier) }
    var thermalGuardEnabled by remember { mutableStateOf(initialConfig.thermalGuardEnabled) }
    var mesaShaderCacheMaxSize by remember { mutableStateOf(initialConfig.mesaShaderCacheMaxSize) }

    val safFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            val rawPath = treeUri.path?.substringAfter("primary:")?.let { "/sdcard/$it" }
                ?: treeUri.toString()
            if (rawPath.isNotBlank() && rawPath !in extraBindMounts) {
                extraBindMounts.add(rawPath)
            }
        }
    }

    val accent = activeThemeId.primaryAccentColor()
    val secondary = activeThemeId.secondaryAccentColor()
    val cardBg = activeThemeId.surfaceColor()
    val border = activeThemeId.borderColor()

    val accentSwatches = listOf(
        "#0EA5E9" to "Cyan",
        "#22C55E" to "Rural",
        "#38BDF8" to "Mica",
        "#F59E0B" to "Amber",
        "#EC4899" to "Magenta",
        "#A855F7" to "Violet"
    )

    fun buildUpdatedConfig(): SnapLinuxContainerConfigStore.SnapLinuxContainerConfig {
        val parsedW = customWidthText.toIntOrNull()?.coerceIn(640, 4096) ?: initialConfig.screenWidth
        val parsedH = customHeightText.toIntOrNull()?.coerceIn(480, 2160) ?: initialConfig.screenHeight
        val envMap = linkedMapOf<String, String>()
        envVarsText.lines().forEach { line ->
            val trimmed = line.trim()
            val eq = trimmed.indexOf('=')
            if (eq > 0) {
                val k = trimmed.substring(0, eq).trim()
                val v = trimmed.substring(eq + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) envMap[k] = v
            }
        }
        return initialConfig.copy(
            name = name.trim().ifBlank { initialConfig.name.ifBlank { "SnapLinux Container" } },
            distroId = distroId,
            desktopProfileId = desktopProfileId,
            resolutionPresetId = resolutionPresetId,
            screenWidth = parsedW,
            screenHeight = parsedH,
            dpi = dpi,
            scalingMode = scalingMode,
            displayBackend = displayBackend,
            vsyncEnabled = vsyncEnabled,
            autoFullscreenLandscape = autoFullscreenLandscape,
            desktopLayout = desktopLayout,
            themeId = themeId,
            accentColorHex = accentColorHex,
            enableConkyHud = enableConkyHud,
            gpuBackend = gpuBackend,
            powerProfile = powerProfile,
            enableMangoHud = enableMangoHud,
            prewireSteamBox64 = prewireSteamBox64,
            safeModeForced = safeModeForced,
            forceNoSeccomp = forceNoSeccomp,
            pulseAudioEnabled = pulseAudioEnabled,
            audioLatencyPresetId = audioLatencyPresetId,
            micPassthroughEnabled = micPassthroughEnabled,
            preferredInputMode = preferredInputMode,
            mountSnapShared = mountSnapShared,
            mountWineDrives = mountWineDrives,
            extraBindMounts = extraBindMounts.toList(),
            customEnvVars = envMap,
            onBootScript = onBootScript.trim(),
            linuxUserName = if (linuxUserName.trim().equals("root", true) || linuxUserName.isBlank()) {
                "root"
            } else {
                SnapLinuxProcessAndSecurityEngine.sanitizeLinuxUsername(linuxUserName)
            },
            passwordlessAccount = passwordlessAccount,
            autoFillUsername = autoFillUsername,
            hostname = hostname.trim().ifBlank { "snapos-linux" },
            kernelReleaseSpoof = kernelReleaseSpoof.trim().ifBlank { "6.6.0-snapos" },
            link2SymlinkEnabled = link2SymlinkEnabled,
            customDnsServers = customDnsText.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() },
            biometricLockEnabled = biometricLockEnabled,
            ephemeralSandboxMode = ephemeralSandboxMode,
            cpuAffinityTier = cpuAffinityTier,
            thermalGuardEnabled = thermalGuardEnabled,
            mesaShaderCacheMaxSize = mesaShaderCacheMaxSize.trim().ifBlank { "512M" }
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF0B0F14),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, border),
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp)
                .testTag("snaplinux_container_config_sheet")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Surface(
                    color = cardBg,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Tune, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = if (isEditingExisting) "Configure Linux Container" else "+ New Linux Container",
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFF8FAFC),
                                    fontSize = 15.sp
                                )
                                Text(
                                    text = if (isEditingExisting) {
                                        "Edits persist to config.json without wiping your rootfs"
                                    } else {
                                        "Hardware-tuned defaults pre-filled • Customize anything before creating"
                                    },
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("linux_config_close_btn")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Close Configuration", tint = Color(0xFFCBD5E1))
                        }
                    }
                }

                // Source Tab Selector for New Container Wizard
                if (!isEditingExisting) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !useOciSourceTab,
                            onClick = { useOciSourceTab = false },
                            label = { Text("Standard Templates", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("new_container_tab_standard"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accent.copy(alpha = 0.22f),
                                selectedLabelColor = accent
                            )
                        )
                        FilterChip(
                            selected = useOciSourceTab,
                            onClick = { useOciSourceTab = true },
                            leadingIcon = { Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Docker Hub / OCI Pull", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("new_container_tab_oci"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = secondary.copy(alpha = 0.22f),
                                selectedLabelColor = secondary
                            )
                        )
                    }
                }

                // Scrollable Settings Sections
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (!isEditingExisting && useOciSourceTab) {
                        item {
                            ConfigSectionBlock("Import from Docker Hub / OCI Registry (ARM64)", secondary, cardBg, border) {
                                Text(
                                    "Pure Kotlin OCI v2 client • Anonymous bearer auth • linux/arm64 manifest • .wh.* whiteout jail",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = name,
                                    onValueChange = { name = it },
                                    label = { Text("Container Name") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().testTag("oci_container_name_input")
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = ociRefInput,
                                    onValueChange = { ociRefInput = it },
                                    label = { Text("OCI Image Reference (docker.io / ghcr.io)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().testTag("oci_image_ref_input")
                                )
                                Spacer(Modifier.height(8.dp))
                                Text("Curated ARM64 Presets", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    SnapOciAndPackageEngine.CURATED_ARM64_IMAGES.forEach { preset ->
                                        val selected = ociRefInput.equals(preset.reference, ignoreCase = true)
                                        FilterChip(
                                            selected = selected,
                                            onClick = {
                                                ociRefInput = preset.reference
                                                name = preset.displayName
                                                distroId = when (preset.distroFamily) {
                                                    "alpine" -> "alpine"
                                                    "ubuntu" -> "ubuntu_24_04"
                                                    else -> "debian_13"
                                                }
                                            },
                                            label = { Text(preset.displayName, fontSize = 11.sp) },
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("oci_preset_${preset.id}"),
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = secondary.copy(alpha = 0.24f),
                                                selectedLabelColor = secondary
                                            )
                                        )
                                    }
                                }
                                if (isOciPulling || ociPullStage.isNotBlank()) {
                                    Spacer(Modifier.height(10.dp))
                                    LinearProgressIndicator(
                                        progress = { ociPullProgress },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = secondary
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = ociPullStage,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = secondary
                                    )
                                }
                                if (ociPullLogs.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    Surface(
                                        color = Color(0xFF06090D),
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, border),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(8.dp)) {
                                            ociPullLogs.takeLast(8).forEach { ln ->
                                                Text(ln, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = Color(0xFF94A3B8))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 0. One-Tap Linux Prefix Templates (New Container Wizard)
                    if (!isEditingExisting && !useOciSourceTab) {
                        item {
                            ConfigSectionBlock("0. Quick Linux Prefix Templates (1-Tap Presets)", secondary, cardBg, border) {
                                Text(
                                    "Pick a pre-tuned Linux workstation blueprint or customize everything below",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    SnapPrefixStudioEngine.LinuxPrefixTemplate.entries.forEach { tpl ->
                                        val selected = distroId == tpl.distroId &&
                                            desktopProfileId == tpl.desktopProfile.id &&
                                            desktopLayout == tpl.layout &&
                                            prewireSteamBox64 == tpl.prewireSteamBox64
                                        FilterChip(
                                            selected = selected,
                                            onClick = {
                                                name = tpl.title
                                                distroId = tpl.distroId
                                                desktopProfileId = tpl.desktopProfile.id
                                                desktopLayout = tpl.layout
                                                themeId = tpl.themeId
                                                powerProfile = tpl.powerProfile
                                                prewireSteamBox64 = tpl.prewireSteamBox64
                                                enableMangoHud = tpl.enableMangoHud
                                                enableConkyHud = tpl.enableConkyHud
                                                audioLatencyPresetId = if (tpl.prewireSteamBox64) "gaming_40" else "balanced_80"
                                            },
                                            label = { Text("${tpl.title} • ${tpl.badge}", fontSize = 11.sp) },
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("linux_prefix_tpl_${tpl.id}"),
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = secondary.copy(alpha = 0.24f),
                                                selectedLabelColor = secondary
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 1. Identity & OS
                    item {
                        ConfigSectionBlock("1. Identity & OS", accent, cardBg, border) {
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it },
                                label = { Text("Container Name") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("linux_config_name_input")
                            )
                            if (!isEditingExisting) {
                                Spacer(Modifier.height(8.dp))
                                Text("Base Distro", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SnapLinuxContainerEngine.DISTRO_CATALOG.forEach { spec ->
                                        val selected = spec.id == distroId
                                        FilterChip(
                                            selected = selected,
                                            onClick = {
                                                val isDefaultName = name.isBlank() ||
                                                    name == "Debian 13 Desktop" ||
                                                    SnapPrefixStudioEngine.LinuxPrefixTemplate.entries.any { it.title == name } ||
                                                    SnapLinuxContainerEngine.DISTRO_CATALOG.any { it.displayName == name }
                                                distroId = spec.id
                                                if (isDefaultName) {
                                                    name = spec.displayName
                                                }
                                            },
                                            leadingIcon = {
                                                SnapEcosystemLogo(
                                                    kind = SnapEcosystemLogoKind.forDistroId(spec.id),
                                                    size = 18.dp,
                                                    style = SnapLogoBadgeStyle.NONE,
                                                    contentDescription = spec.displayName
                                                )
                                            },
                                            label = { Text(spec.displayName, fontSize = 11.sp) },
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("linux_config_distro_${spec.id}"),
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = accent.copy(alpha = 0.22f),
                                                selectedLabelColor = accent
                                            )
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Desktop Environment", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapLinuxContainerEngine.DesktopGuiProfile.entries.forEach { de ->
                                    val selected = de.id == desktopProfileId
                                    FilterChip(
                                        selected = selected,
                                        onClick = { desktopProfileId = de.id },
                                        label = { Text("${de.label} (~${de.approxRamMb}MB)", fontSize = 11.sp) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("linux_config_de_${de.id}"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = secondary.copy(alpha = 0.22f),
                                            selectedLabelColor = secondary
                                        )
                                    )
                                }
                            }
                        }
                    }

                    // 2. Display & Sharpness
                    item {
                        ConfigSectionBlock("2. Display Server & Sharpness", accent, cardBg, border) {
                            Text("Display Server Engine", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapLinuxContainerConfigStore.LinuxDisplayBackend.entries.forEach { backend ->
                                    val selected = backend == displayBackend
                                    FilterChip(
                                        selected = selected,
                                        onClick = { displayBackend = backend },
                                        label = { Text(backend.label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("linux_config_display_backend_${backend.id}"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = accent.copy(alpha = 0.22f),
                                            selectedLabelColor = accent
                                        )
                                    )
                                }
                            }
                            Text(
                                text = displayBackend.subtitle,
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
                            )
                            Text("Screen Resolution", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapLinuxContainerConfigStore.ResolutionPreset.entries.forEach { preset ->
                                    val selected = preset.id == resolutionPresetId
                                    val label = if (preset == SnapLinuxContainerConfigStore.ResolutionPreset.MATCH_NATIVE) {
                                        "Match Native (${nativeLandscapeW}×${nativeLandscapeH})"
                                    } else preset.label
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            resolutionPresetId = preset.id
                                            when (preset) {
                                                SnapLinuxContainerConfigStore.ResolutionPreset.MATCH_NATIVE -> {
                                                    customWidthText = nativeLandscapeW.toString()
                                                    customHeightText = nativeLandscapeH.toString()
                                                }
                                                SnapLinuxContainerConfigStore.ResolutionPreset.CUSTOM -> Unit
                                                else -> {
                                                    customWidthText = preset.width.toString()
                                                    customHeightText = preset.height.toString()
                                                }
                                            }
                                        },
                                        label = { Text(label, fontSize = 11.sp) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("linux_config_res_${preset.id}")
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = customWidthText,
                                    onValueChange = {
                                        customWidthText = it.filter(Char::isDigit).take(4)
                                        resolutionPresetId = SnapLinuxContainerConfigStore.ResolutionPreset.CUSTOM.id
                                    },
                                    label = { Text("Width (px)") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f).testTag("linux_config_custom_w")
                                )
                                OutlinedTextField(
                                    value = customHeightText,
                                    onValueChange = {
                                        customHeightText = it.filter(Char::isDigit).take(4)
                                        resolutionPresetId = SnapLinuxContainerConfigStore.ResolutionPreset.CUSTOM.id
                                    },
                                    label = { Text("Height (px)") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f).testTag("linux_config_custom_h")
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("HiDPI Scaling", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapLinuxContainerConfigStore.DPI_PRESETS.forEach { (dpiVal, dpiLabel) ->
                                    FilterChip(
                                        selected = dpi == dpiVal,
                                        onClick = { dpi = dpiVal },
                                        label = { Text(dpiLabel, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("linux_config_dpi_$dpiVal")
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Display Scaling Mode", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapLinuxContainerConfigStore.DisplayScalingMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = scalingMode == mode,
                                        onClick = { scalingMode = mode },
                                        label = { Text(mode.label, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("linux_config_scale_${mode.id}")
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            ConfigToggleRow(
                                title = "Refresh / VSync Lock",
                                subtitle = "Sets vblank_mode=1 to eliminate tearing on 120Hz displays",
                                checked = vsyncEnabled,
                                onCheckedChange = { vsyncEnabled = it },
                                testTagName = "linux_config_vsync_toggle"
                            )
                            ConfigToggleRow(
                                title = "Auto-Launch in Fullscreen Landscape",
                                subtitle = "Hides Android system bars & enters landscape automatically on Deploy",
                                checked = autoFullscreenLandscape,
                                onCheckedChange = { autoFullscreenLandscape = it },
                                testTagName = "linux_config_auto_fullscreen_toggle"
                            )
                        }
                    }

                    // 3. Theme & Layout
                    item {
                        ConfigSectionBlock("3. Theme & Desktop Layout", secondary, cardBg, border) {
                            Text("Desktop Layout Preset", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.entries.forEach { layout ->
                                    FilterChip(
                                        selected = desktopLayout == layout,
                                        onClick = { desktopLayout = layout },
                                        label = { Text(layout.label, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("linux_config_layout_${layout.id}")
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Theme Preset", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapOsThemeAndBrandingEngine.SnapOsThemeId.entries.forEach { t ->
                                    FilterChip(
                                        selected = themeId == t,
                                        onClick = { themeId = t },
                                        label = { Text(t.displayName, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("linux_config_theme_${t.id}")
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Accent Color", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                accentSwatches.forEach { (hex, label) ->
                                    val swatchColor = Color(android.graphics.Color.parseColor(hex))
                                    FilterChip(
                                        selected = accentColorHex.equals(hex, ignoreCase = true),
                                        onClick = { accentColorHex = hex },
                                        leadingIcon = {
                                            Box(Modifier.size(12.dp).background(swatchColor, CircleShape))
                                        },
                                        label = { Text(label, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            ConfigToggleRow(
                                title = "Enable Conky Desktop HUD",
                                subtitle = "Shows live CPU, RAM, IP, GPU & storage telemetry on the desktop",
                                checked = enableConkyHud,
                                onCheckedChange = { enableConkyHud = it },
                                testTagName = "linux_config_conky_toggle"
                            )
                        }
                    }

                    // 4. GPU, CPU & Gaming
                    item {
                        ConfigSectionBlock("4. GPU, CPU & 64-Bit Gaming", accent, cardBg, border) {
                            Text("GPU Acceleration Backend", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapLinuxContainerConfigStore.LinuxGpuBackend.entries.forEach { backend ->
                                    FilterChip(
                                        selected = gpuBackend == backend,
                                        onClick = { gpuBackend = backend },
                                        label = { Text(backend.label, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("linux_config_gpu_${backend.id}")
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("CPU / Thermal Power Profile", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SnapLinuxContainerConfigStore.LinuxPowerProfile.entries.forEach { prof ->
                                    FilterChip(
                                        selected = powerProfile == prof,
                                        onClick = { powerProfile = prof },
                                        label = { Text(prof.label, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("linux_config_power_${prof.id}")
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            ConfigToggleRow(
                                title = "Enable MangoHud FPS Overlay",
                                subtitle = "Exports MANGOHUD=1 + SnapOS frametime/CPU/RAM config",
                                checked = enableMangoHud,
                                onCheckedChange = { enableMangoHud = it },
                                testTagName = "linux_config_mangohud_toggle"
                            )
                            ConfigToggleRow(
                                title = "Pre-Wire 64-Bit Steam + Box64 / Box86",
                                subtitle = "Configures /usr/local/bin/snap-steam & gaming deps (glibc Debian/Ubuntu)",
                                checked = prewireSteamBox64,
                                onCheckedChange = { prewireSteamBox64 = it },
                                testTagName = "linux_config_steam_toggle"
                            )
                            ConfigToggleRow(
                                title = "Safe Mode (Force llvmpipe Software GL)",
                                subtitle = "Use if GPU driver causes crashes or black windows",
                                checked = safeModeForced,
                                onCheckedChange = { safeModeForced = it },
                                testTagName = "linux_config_safemode_toggle"
                            )
                            ConfigToggleRow(
                                title = "PRoot Seccomp Bypass (PROOT_NO_SECCOMP=1)",
                                subtitle = "Prevents SIGSYS (exit 159) on strict Android kernels; auto-enables on seccomp crash",
                                checked = forceNoSeccomp,
                                onCheckedChange = { forceNoSeccomp = it },
                                testTagName = "linux_config_noseccomp_toggle"
                            )
                        }
                    }

                    // 5. Audio, Input, Storage & Advanced
                    item {
                        ConfigSectionBlock("5. Audio, Input, Storage & Advanced", secondary, cardBg, border) {
                            ConfigToggleRow(
                                title = "PulseAudio Bridge (127.0.0.1:4713)",
                                subtitle = "Routes Linux desktop audio to Android speakers/headphones",
                                checked = pulseAudioEnabled,
                                onCheckedChange = { pulseAudioEnabled = it },
                                testTagName = "linux_config_pulse_toggle"
                            )
                            if (pulseAudioEnabled) {
                                Spacer(Modifier.height(4.dp))
                                Text("PulseAudio Latency Preset", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    WineAudioBridgeServer.AudioLatencyPreset.entries.forEach { preset ->
                                        FilterChip(
                                            selected = audioLatencyPresetId == preset.id,
                                            onClick = { audioLatencyPresetId = preset.id },
                                            label = { Text(preset.label, fontSize = 11.sp) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("linux_config_audio_${preset.id}")
                                        )
                                    }
                                }
                            }
                            ConfigToggleRow(
                                title = "Microphone Passthrough",
                                subtitle = "Exposes SNAPVM_MIC_PASSTHROUGH=1 to Linux audio apps",
                                checked = micPassthroughEnabled,
                                onCheckedChange = { micPassthroughEnabled = it },
                                testTagName = "linux_config_mic_toggle"
                            )
                            Spacer(Modifier.height(6.dp))
                            Text("Pure Fullscreen Touch & Pointer Mode", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    "auto" to "Auto (Trackpad on HiDPI)",
                                    "trackpad" to "Precision Trackpad",
                                    "direct_touch" to "Direct Touch 1:1"
                                ).forEach { (id, lbl) ->
                                    FilterChip(
                                        selected = preferredInputMode == id,
                                        onClick = { preferredInputMode = id },
                                        label = { Text(lbl, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("linux_config_input_$id")
                                    )
                                }
                            }
                            ConfigToggleRow(
                                title = "Mount ~/SnapShared",
                                subtitle = "Binds shared Android <-> Linux <-> Wine folder at /root/SnapShared",
                                checked = mountSnapShared,
                                onCheckedChange = { mountSnapShared = it },
                                testTagName = "linux_config_shared_toggle"
                            )
                            ConfigToggleRow(
                                title = "Mount /mnt/WinePrefixes & /mnt/WineDrives",
                                subtitle = "Cross-World Prefix Bridge: read/write access to active Wine/Proton drive_c inside Linux",
                                checked = mountWineDrives,
                                onCheckedChange = { mountWineDrives = it },
                                testTagName = "linux_config_winedrives_toggle"
                            )

                            Spacer(Modifier.height(8.dp))
                            Text("Extra Bind Mounts", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedTextField(
                                    value = newBindMountText,
                                    onValueChange = { newBindMountText = it },
                                    label = { Text("host:/mnt/guest") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = {
                                        val t = newBindMountText.trim()
                                        if (t.isNotEmpty() && t !in extraBindMounts) {
                                            extraBindMounts.add(t)
                                            newBindMountText = ""
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Add Mount", modifier = Modifier.size(16.dp))
                                }
                                OutlinedButton(
                                    onClick = { safFolderPicker.launch(null) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("linux_config_pick_mount_btn")
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = "Pick Folder", modifier = Modifier.size(16.dp))
                                }
                            }
                            if (extraBindMounts.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    extraBindMounts.forEach { mount ->
                                        FilterChip(
                                            selected = true,
                                            onClick = { extraBindMounts.remove(mount) },
                                            label = { Text("$mount  ✕", fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = envVarsText,
                                onValueChange = { envVarsText = it },
                                label = { Text("Custom Env Vars (KEY=VALUE, one per line)") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth().testTag("linux_config_env_input")
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = onBootScript,
                                onValueChange = { onBootScript = it },
                                label = { Text("Custom onBoot Startup Script (/root/.config/snapos/on_boot.sh)") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth().testTag("linux_config_onboot_input")
                            )
                        }
                    }

                    // 7. Non-Root Linux User & Advanced PRoot Controls
                    item {
                        ConfigSectionBlock("Advanced PRoot, User Account & Security", secondary, cardBg, border) {
                            OutlinedTextField(
                                value = linuxUserName,
                                onValueChange = { linuxUserName = it },
                                label = { Text("Linux User (root or non-root e.g. snapuser)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("linux_config_user_input")
                            )
                            ConfigToggleRow(
                                title = "Passwordless Account (NOPASSWD sudo)",
                                subtitle = "Log in and run sudo without password prompts",
                                checked = passwordlessAccount,
                                onCheckedChange = { passwordlessAccount = it },
                                testTagName = "linux_config_passwordless_switch"
                            )
                            ConfigToggleRow(
                                title = "Auto-Fill Username in Viewer",
                                subtitle = "Show 1-tap username fill chip in Linux keyboard bar",
                                checked = autoFillUsername,
                                onCheckedChange = { autoFillUsername = it },
                                testTagName = "linux_config_autofill_user_switch"
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = hostname,
                                    onValueChange = { hostname = it },
                                    label = { Text("Hostname") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("linux_config_hostname_input")
                                )
                                OutlinedTextField(
                                    value = kernelReleaseSpoof,
                                    onValueChange = { kernelReleaseSpoof = it },
                                    label = { Text("Kernel (-k)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("linux_config_kernel_input")
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = customDnsText,
                                    onValueChange = { customDnsText = it },
                                    label = { Text("Custom DNS (comma-separated)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("linux_config_dns_input")
                                )
                                OutlinedTextField(
                                    value = mesaShaderCacheMaxSize,
                                    onValueChange = { mesaShaderCacheMaxSize = it },
                                    label = { Text("Shader Cap") },
                                    singleLine = true,
                                    modifier = Modifier.width(110.dp).testTag("linux_config_shader_cap_input")
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text("CPU Affinity Tier", color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("eco" to "Eco", "balanced" to "Balanced", "turbo" to "Turbo").forEach { (id, lbl) ->
                                    FilterChip(
                                        selected = cpuAffinityTier == id,
                                        onClick = { cpuAffinityTier = id },
                                        label = { Text(lbl, fontSize = 11.sp) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            ConfigToggleRow(
                                title = "Enable --link2symlink",
                                subtitle = "Required for APT/dpkg hardlinks on Android storage",
                                checked = link2SymlinkEnabled,
                                onCheckedChange = { link2SymlinkEnabled = it },
                                testTagName = "linux_config_link2symlink_switch"
                            )
                            ConfigToggleRow(
                                title = "Thermal & Battery Guard",
                                subtitle = "Warn >44°C and pause background daemons below 15%",
                                checked = thermalGuardEnabled,
                                onCheckedChange = { thermalGuardEnabled = it },
                                testTagName = "linux_config_thermal_guard_switch"
                            )
                            ConfigToggleRow(
                                title = "Ephemeral Sandbox Mode",
                                subtitle = "Auto-rollback container changes on exit",
                                checked = ephemeralSandboxMode,
                                onCheckedChange = { ephemeralSandboxMode = it },
                                testTagName = "linux_config_ephemeral_switch"
                            )
                            ConfigToggleRow(
                                title = "Biometric / PIN Container Lock",
                                subtitle = "Require device unlock before opening this container",
                                checked = biometricLockEnabled,
                                onCheckedChange = { biometricLockEnabled = it },
                                testTagName = "linux_config_biometric_switch"
                            )
                        }
                    }
                }

                // Sticky Footer Actions
                HorizontalDivider(color = border)
                Surface(color = cardBg, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Cancel")
                        }
                        if (!isEditingExisting && useOciSourceTab) {
                            Button(
                                enabled = !isOciPulling && ociRefInput.isNotBlank(),
                                onClick = {
                                    sheetScope.launch {
                                        isOciPulling = true
                                        ociPullProgress = 0.05f
                                        ociPullStage = "Resolving linux/arm64 manifest..."
                                        ociPullLogs.clear()
                                        val cfg = buildUpdatedConfig()
                                        val slug = ociRefInput.substringAfterLast('/').replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24)
                                        val newCid = SnapLinuxContainerEngine.generateUniqueContainerId(context.filesDir, "oci_$slug", cfg.distroId)
                                        val cDir = File(context.filesDir, "snaplinux_containers/$newCid").apply { mkdirs() }
                                        val rootfsDir = File(cDir, "rootfs")
                                        val res = SnapOciAndPackageEngine.pullAndExtractOciImage(
                                            imageRef = ociRefInput,
                                            rootfsDir = rootfsDir,
                                            cacheDir = context.cacheDir,
                                            onProgress = { p ->
                                                ociPullProgress = if (p.totalBytes > 0) (p.downloadedBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f) else 0.5f
                                                ociPullStage = "${p.stage} • ${String.format(Locale.US, "%.1f MB/s", p.speedMbPerSec)}"
                                            },
                                            onLog = { ln -> ociPullLogs.add(ln) }
                                        )
                                        isOciPulling = false
                                        res.onSuccess {
                                            val finalCfg = cfg.copy(containerId = newCid, createdAtMs = System.currentTimeMillis())
                                            if (!finalCfg.linuxUserName.equals("root", true)) {
                                                withContext(Dispatchers.IO) {
                                                    SnapLinuxProcessAndSecurityEngine.provisionNonRootUser(rootfsDir, finalCfg.linuxUserName)
                                                }
                                            }
                                            SnapLinuxContainerConfigStore.saveConfig(cDir, finalCfg)
                                            onOciContainerCreated?.invoke("Pulled OCI image '${finalCfg.name}' ($newCid).")
                                            onDismiss()
                                        }.onFailure { err ->
                                            ociPullStage = "Pull failed: ${err.message}"
                                            ociPullLogs.add("[ERROR] ${err.message}")
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("oci_pull_create_btn"),
                                colors = ButtonDefaults.buttonColors(containerColor = secondary, contentColor = Color(0xFF0B0F14))
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (isOciPulling) "Pulling..." else "Pull & Create Container", fontWeight = FontWeight.Bold)
                            }
                        } else if (!isEditingExisting && distroId == "custom_local" && onRequestLocalArchiveCreate != null) {
                            Button(
                                onClick = { onRequestLocalArchiveCreate(buildUpdatedConfig()) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("linux_config_create_local_btn"),
                                colors = ButtonDefaults.buttonColors(containerColor = secondary, contentColor = Color(0xFF0B0F14))
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Pick .tar.xz / .tar.gz & Create", fontWeight = FontWeight.Bold)
                            }
                        } else {
                            if (isEditingExisting && isCurrentlyRunning) {
                                OutlinedButton(
                                    onClick = { onSave(buildUpdatedConfig(), true) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("linux_config_save_restart_btn"),
                                    border = BorderStroke(1.dp, secondary)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, tint = secondary, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Save & Restart", color = secondary, fontWeight = FontWeight.Bold)
                                }
                            }
                            Button(
                                onClick = { onSave(buildUpdatedConfig(), false) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("linux_config_save_btn"),
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                            ) {
                                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (isEditingExisting) "Save Config" else "Create Container",
                                    fontWeight = FontWeight.Bold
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
private fun ConfigSectionBlock(
    title: String,
    accent: Color,
    cardBg: Color,
    border: Color,
    content: @Composable () -> Unit
) {
    Surface(
        color = cardBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = title,
                color = accent,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun ConfigToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTagName: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = Color(0xFFF1F5F9), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            Text(subtitle, color = Color(0xFF94A3B8), fontSize = 10.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTagName)
        )
    }
}
