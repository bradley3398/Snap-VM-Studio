package com.ruralerides.snapvm.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ruralerides.snapvm.engine.QemuOsIsoCatalog
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapPerfPowerEngine
import com.ruralerides.snapvm.engine.SnapShellEngine
import com.ruralerides.snapvm.engine.SnapStoreAndAppHubEngine
import kotlinx.coroutines.launch

/**
 * Section 9: Global `SnapSpotlightOverlay` — Instant fuzzy search across Wine apps,
 * SnapLinux `.desktop` apps, QEMU OS ISOs, SnapShell super-commands, and `~/SnapShared` files.
 */
@Composable
fun SnapSpotlightOverlay(
    themeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId,
    onDismiss: () -> Unit,
    onExecuteResult: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<SnapStoreAndAppHubEngine.UnifiedAppEntry>>(emptyList()) }
    var sharedFiles by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(Unit) {
        val (loadedApps, loadedFiles) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val scannedApps = SnapStoreAndAppHubEngine.scanUnifiedAppDrawer(context.filesDir)
            val scannedFiles = SnapShellEngine.sharedDir(context.filesDir).listFiles()?.map { it.name }.orEmpty()
            scannedApps to scannedFiles
        }
        apps = loadedApps
        sharedFiles = loadedFiles
    }

    val allItems = remember(apps, sharedFiles) {
        buildList {
            apps.forEach { add(Triple(it.name, "${it.world.label} • ${it.subtitle}", it.execCommand)) }
            SnapShellEngine.SUPER_COMMANDS.forEach { cmd ->
                add(Triple(cmd, "SnapShell Super-Command", cmd))
            }
            QemuOsIsoCatalog.VERIFIED_OPEN_SOURCE_ISOS.forEach { iso ->
                add(Triple("${iso.name} ${iso.version}", "QEMU ISO (${iso.arch.label})", "snap-vm"))
            }
            sharedFiles.forEach { name ->
                val route = SnapStoreAndAppHubEngine.resolveCrossWorldFileRoute(name)
                add(Triple(name, "~/SnapShared • ${route.target.label}", route.commandPreview))
            }
        }
    }

    val filtered = remember(query, allItems) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) allItems.take(18)
        else allItems.filter { it.first.lowercase().contains(q) || it.second.lowercase().contains(q) }.take(24)
    }

    Dialog(onDismissRequest = onDismiss) {
        BackHandler(onBack = onDismiss)
        Surface(
            color = themeId.surfaceColor(),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, themeId.primaryAccentColor().copy(alpha = 0.65f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("snapos_spotlight_dialog")
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "SnapOS Spotlight",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = themeId.primaryAccentColor()
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("spotlight_close_btn")) {
                        Icon(Icons.Default.Close, contentDescription = "Close Spotlight", tint = Color(0xFFCBD5E1))
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search apps, snap-* commands, ISOs, ~/SnapShared...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("spotlight_search_input")
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(filtered, key = { idx, item -> "${idx}_${item.first}_${item.third}" }) { _, (title, subtitle, cmd) ->
                        Surface(
                            onClick = {
                                scope.launch {
                                    val res = SnapShellEngine.executeCommand(context, cmd)
                                    onExecuteResult(res.stdout.ifBlank { "Launched $title" }.take(140))
                                    onDismiss()
                                }
                            },
                            color = themeId.bgColor(),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, themeId.borderColor()),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(title, fontWeight = FontWeight.SemiBold, color = Color(0xFFF8FAFC), fontSize = 13.sp)
                                Text(subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Section 13: Floating `SnapOsHudPillOverlay` — Compact live telemetry & quick action bar
 * with `48.dp` minimum interactive targets.
 */
@Composable
fun SnapOsHudPillOverlay(
    themeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId,
    powerProfile: SnapPerfPowerEngine.PowerProfile,
    onOpenSpotlight: () -> Unit,
    onCyclePowerProfile: () -> Unit,
    onPanicStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val telemetry = remember(powerProfile) { SnapApiBridgeServer.readDeviceTelemetry(context) }

    Surface(
        color = themeId.surfaceColor().copy(alpha = 0.94f),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, themeId.primaryAccentColor().copy(alpha = 0.7f)),
        shadowElevation = 6.dp,
        modifier = modifier.testTag("snapos_hud_pill_overlay")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .background(themeId.secondaryAccentColor().copy(alpha = 0.2f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "${powerProfile.targetFpsCap}Hz • ${telemetry.batteryTempC}°C • ${telemetry.batteryPercent}%",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = themeId.secondaryAccentColor()
                )
            }
            IconButton(onClick = onOpenSpotlight, modifier = Modifier.testTag("hud_pill_spotlight_btn")) {
                Icon(Icons.Default.Search, contentDescription = "Open Spotlight", tint = themeId.primaryAccentColor(), modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onCyclePowerProfile, modifier = Modifier.testTag("hud_pill_perf_btn")) {
                Icon(Icons.Default.Speed, contentDescription = "Cycle Power Profile", tint = Color(0xFFE2E8F0), modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onPanicStop, modifier = Modifier.testTag("hud_pill_stop_btn")) {
                Icon(Icons.Default.StopCircle, contentDescription = "Panic Stop Sessions", tint = Color(0xFFF87171), modifier = Modifier.size(20.dp))
            }
        }
    }
}
