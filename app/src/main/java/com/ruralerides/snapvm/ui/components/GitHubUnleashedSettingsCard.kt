package com.ruralerides.snapvm.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.BuildConfig
import com.ruralerides.snapvm.engine.SnapDirectStorageManager
import com.ruralerides.snapvm.engine.SnapGitHubSelfUpdater
import com.ruralerides.snapvm.engine.SnapLinkFeature
import com.ruralerides.snapvm.engine.SnapLinkPrefs
import com.ruralerides.snapvm.engine.SnapModularPackManager
import com.ruralerides.snapvm.engine.SnapShizukuSupercharger
import com.ruralerides.snapvm.engine.UniversalOemSurvivalGuide
import com.ruralerides.snapvm.service.SnapFloatingOverlayService
import com.ruralerides.snapvm.service.SnapVmKeyCaptureAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Unified GitHub-Only Unleashed Power Suite settings card.
 *
 * All privileged features are opt-in (OFF by default) and strictly local:
 * - Zero-Copy Direct Disk & ISO Access (MANAGE_EXTERNAL_STORAGE, SAF fallback)
 * - 1-Tap Direct Battery Optimization Whitelist
 * - Opt-In Hardware Key Capture (canRetrieveWindowContent=false)
 * - Opt-In Always-On-Top Floating Mini-HUD Overlay
 * - Opt-In Android App Launcher Bridge (QUERY_ALL_PACKAGES)
 * - 1-Tap Verified GitHub Release Self-Updater (HTTPS allowlist + SHA-256 mandatory)
 * - On-Demand Modular Binary Packs (llama.cpp ARM64 / Adreno-gated Turnip)
 * - Optional Zero-Root Shizuku Supercharger (allowlisted commands + Wireless ADB fallback)
 */
@Composable
fun GitHubUnleashedSettingsCard(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val slPrefs = remember { SnapLinkPrefs.create(context) }
    var slSnap by remember { mutableStateOf(slPrefs.snapshot()) }
    var directStorage by remember { mutableStateOf(SnapDirectStorageManager.status(context)) }
    var batteryWhitelisted by remember { mutableStateOf(UniversalOemSurvivalGuide.isIgnoringBatteryOptimizations(context)) }
    var shizukuStatus by remember { mutableStateOf(SnapShizukuSupercharger.detectStatus(context)) }
    var shizukuPreview by remember { mutableStateOf<String?>(null) }
    var shizukuOutput by remember { mutableStateOf<String?>(null) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var latestUpdate by remember { mutableStateOf<SnapGitHubSelfUpdater.UpdateCheckResult?>(null) }
    var installedPacks by remember { mutableStateOf(SnapModularPackManager.listInstalledPacks(context)) }

    Card(
        modifier = modifier.fillMaxWidth().testTag("github_unleashed_settings_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.50f)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "GitHub Unleashed / Power Suite",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "GitHub Releases / Obtainium only • All bridges OFF by default",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 1. Direct Storage & Direct Battery Whitelist
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Zero-Copy Storage & Battery Whitelist", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(directStorage.modeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Battery Whitelist: ${if (batteryWhitelisted) "Unrestricted (Active)" else "Optimized (Tap to whitelist)"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (batteryWhitelisted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                SnapDirectStorageManager.openManageAllFilesSettings(context)
                                directStorage = SnapDirectStorageManager.status(context)
                            },
                            modifier = Modifier.testTag("unleashed_direct_storage_button")
                        ) {
                            Text(if (directStorage.allFilesAccessGranted) "All Files Granted" else "All Files Access")
                        }
                        OutlinedButton(
                            onClick = {
                                UniversalOemSurvivalGuide.requestDirectBatteryWhitelist(context)
                                batteryWhitelisted = UniversalOemSurvivalGuide.isIgnoringBatteryOptimizations(context)
                            },
                            modifier = Modifier.testTag("unleashed_battery_whitelist_button")
                        ) {
                            Text(if (batteryWhitelisted) "Battery Unrestricted" else "Whitelist Battery")
                        }
                    }
                }
            }

            HorizontalDivider()

            // 2. Opt-in Hardware Key Capture, Floating HUD & Android App Launcher
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Hardware Alt+Tab / Win Key Capture", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "AccessibilityService with canRetrieveWindowContent=false. Captures keys ONLY inside VM console. Android 13+ tip: if grayed out, tap ⋮ → Allow restricted settings.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = slSnap.systemKeyCaptureEnabled,
                    onCheckedChange = { enabled ->
                        slPrefs.setEnabled(SnapLinkFeature.SYSTEM_KEY_CAPTURE, enabled)
                        slSnap = slPrefs.snapshot()
                    },
                    modifier = Modifier.testTag("unleashed_key_capture_toggle")
                )
            }
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { runCatching { context.startActivity(SnapVmKeyCaptureAccessibilityService.buildAccessibilitySettingsIntent()) } },
                    modifier = Modifier.testTag("unleashed_open_accessibility_button")
                ) {
                    Text("Enable Accessibility")
                }
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(intent) }
                    },
                    modifier = Modifier.testTag("unleashed_open_app_info_button")
                ) {
                    Text("App Info (Restricted)")
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Always-On-Top Floating Mini-HUD", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Draggable overlay pill with FPS, SoC temp, Return to VM, Snapshot, Mute & Macros.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = slSnap.floatingHudEnabled,
                    onCheckedChange = { enabled ->
                        slPrefs.setEnabled(SnapLinkFeature.FLOATING_HUD, enabled)
                        slSnap = slPrefs.snapshot()
                        if (enabled) SnapFloatingOverlayService.start(context) else SnapFloatingOverlayService.stop(context)
                    },
                    modifier = Modifier.testTag("unleashed_floating_hud_toggle")
                )
            }
            OutlinedButton(
                onClick = { runCatching { context.startActivity(SnapFloatingOverlayService.buildOverlayPermissionIntent(context.packageName)) } },
                modifier = Modifier.testTag("unleashed_overlay_permission_button")
            ) {
                Text(if (SnapFloatingOverlayService.canDrawOverlays(context)) "Overlay Permission Granted" else "Allow Draw Over Apps")
            }

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Android App Launcher Bridge", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Allows Guest Studio to list/launch installed Android apps via /api/phone/apps.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = slSnap.androidAppLauncherEnabled,
                    onCheckedChange = { enabled ->
                        slPrefs.setEnabled(SnapLinkFeature.ANDROID_APP_LAUNCHER, enabled)
                        slSnap = slPrefs.snapshot()
                    },
                    modifier = Modifier.testTag("unleashed_app_launcher_toggle")
                )
            }

            HorizontalDivider()

            // 3. Verified GitHub Self-Updater
            Text("Verified GitHub Release Self-Updater", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(
                SnapGitHubSelfUpdater.ANDROID_16_17_SIDELOAD_NOTE,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        updateStatus = "Checking GitHub Releases..."
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                SnapGitHubSelfUpdater.checkLatestRelease(BuildConfig.VERSION_NAME)
                            }
                            latestUpdate = res
                            updateStatus = when {
                                !res.ok -> "Check failed: ${res.error}"
                                res.updateAvailable -> "Update ${res.latestVersion} available (current ${res.currentVersion})."
                                else -> "Up to date (${res.currentVersion})."
                            }
                        }
                    },
                    modifier = Modifier.testTag("unleashed_check_update_button")
                ) {
                    Text("Check GitHub Update")
                }
                val upd = latestUpdate
                if (upd != null && upd.updateAvailable && upd.apkAsset != null) {
                    OutlinedButton(
                        onClick = {
                            updateStatus = "Downloading & verifying SHA-256..."
                            scope.launch {
                                val dl = withContext(Dispatchers.IO) {
                                    SnapGitHubSelfUpdater.downloadAndVerifyUpdate(context, upd.apkAsset, upd.shaSumsAsset)
                                }
                                if (dl.ok && dl.apkFile != null) {
                                    val (ok, msg) = SnapGitHubSelfUpdater.launchInstallVerifiedApk(context, dl.apkFile)
                                    updateStatus = if (ok) "SHA-256 verified! Installer opened." else "Verified! $msg"
                                } else {
                                    updateStatus = "ABORTED: ${dl.error}"
                                }
                            }
                        },
                        modifier = Modifier.testTag("unleashed_install_update_button")
                    ) {
                        Text("Download & Verify")
                    }
                }
            }
            updateStatus?.let { msg ->
                Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }

            HorizontalDivider()

            // 4. Modular Binary Packs Storage Manager
            Text("On-Demand Modular Binary Packs", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            val totalMb = SnapModularPackManager.totalInstalledBytes(context) / (1024L * 1024L)
            Text("Installed storage: $totalMb MB • Strict HTTPS + mandatory SHA-256", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SnapModularPackManager.CATALOG.forEach { spec ->
                val installed = installedPacks.firstOrNull { it.id == spec.id }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(spec.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Text(
                            if (installed != null) {
                                "Installed (${installed.sizeBytes / 1024L} KB) • ${if (installed.shaVerified) "SHA-256 OK" else "Unverified"}"
                            } else {
                                spec.integrationHint + if (spec.adrenoOnly) " • Adreno Only" else ""
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (installed != null) {
                        OutlinedButton(onClick = {
                            SnapModularPackManager.uninstallPack(context, spec.id)
                            installedPacks = SnapModularPackManager.listInstalledPacks(context)
                        }) {
                            Text("Uninstall")
                        }
                    }
                }
            }

            HorizontalDivider()

            // 5. Optional Shizuku Supercharger
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Shizuku Supercharger (Zero-Root UID 2000)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
            Text(shizukuStatus.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (shizukuStatus.running && !shizukuStatus.authorized) {
                    OutlinedButton(onClick = {
                        SnapShizukuSupercharger.requestPermissionIfAvailable()
                        shizukuStatus = SnapShizukuSupercharger.detectStatus(context)
                    }) {
                        Text("Authorize Shizuku")
                    }
                }
                SnapShizukuSupercharger.ShizukuPowerAction.entries.forEach { act ->
                    OutlinedButton(
                        onClick = {
                            shizukuPreview = SnapShizukuSupercharger.commandsForAction(act, context.packageName).joinToString("\n")
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    SnapShizukuSupercharger.executeAllowlistedAction(context, act)
                                }
                                shizukuOutput = res.output
                            }
                        },
                        modifier = Modifier.testTag("unleashed_shizuku_${act.name.lowercase()}")
                    ) {
                        Text(act.title.substringBefore(" ("))
                    }
                }
                OutlinedButton(
                    onClick = {
                        val script = SnapShizukuSupercharger.buildAdbFallbackScript(context.packageName)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("SnapVM ADB Fix", script))
                        shizukuPreview = script
                        shizukuOutput = "Copied Wireless ADB commands to clipboard."
                    },
                    modifier = Modifier.testTag("unleashed_copy_adb_button")
                ) {
                    Text("Copy ADB Commands")
                }
            }
            shizukuPreview?.let { p ->
                Text(p, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
            }
            shizukuOutput?.let { o ->
                Text(o, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
