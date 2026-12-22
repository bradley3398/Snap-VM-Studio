package com.ruralerides.snapvm.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * On-phone "Health Audit & One-Tap Repair" dialog replacing external PC/ADB audit scripts.
 * Shows live PASS/FAIL checks for rootfs integrity, DE core binaries, universal GUI caches,
 * dpkg package health, and orphaned container directories, with one-tap repair and report export.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapContainerHealthAuditDialog(
    instance: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
    isAdrenoGpu: Boolean,
    onDismiss: () -> Unit,
    onContainersChanged: () -> Unit,
    onStatusMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isAuditing by remember { mutableStateOf(true) }
    var isRepairing by remember { mutableStateOf(false) }
    var isPurgingOrphans by remember { mutableStateOf(false) }
    var report by remember {
        mutableStateOf<SnapLinuxHardeningAndProvisionEngine.ContainerHealthAuditReport?>(null)
    }
    var orphans by remember {
        mutableStateOf<List<SnapLinuxHardeningAndProvisionEngine.OrphanContainerEntry>>(emptyList())
    }
    var localBanner by remember { mutableStateOf<String?>(null) }
    var hasConfigSnapshot by remember { mutableStateOf(false) }
    var isUnrestrictedBattery by remember { mutableStateOf(true) }
    val repairLogs = remember { mutableStateListOf<String>() }

    suspend fun runAudit() {
        isAuditing = true
        val (freshReport, freshOrphans) = withContext(Dispatchers.IO) {
            SnapLinuxHardeningAndProvisionEngine.auditContainerIntegrity(instance) to
                SnapLinuxHardeningAndProvisionEngine.listOrphanContainers(context.filesDir)
        }
        val snapExists = withContext(Dispatchers.IO) {
            SnapLinuxContainerConfigStore.hasConfigSnapshot(instance.containerDir)
        }
        val unrestricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
            }.getOrDefault(true)
        } else {
            true
        }
        report = freshReport
        orphans = freshOrphans
        hasConfigSnapshot = snapExists
        isUnrestrictedBattery = unrestricted
        isAuditing = false
    }

    LaunchedEffect(instance.containerId, instance.rootDir.absolutePath) {
        runAudit()
    }

    val passGreen = Color(0xFF22C55E)
    val failRed = Color(0xFFEF4444)
    val warnAmber = Color(0xFFF59E0B)
    val cardBg = Color(0xFF0F172A)
    val border = Color(0xFF1E293B)

    Dialog(
        onDismissRequest = { if (!isRepairing && !isPurgingOrphans) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color(0xFF0B0F14),
            border = BorderStroke(1.dp, border),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 720.dp)
                .testTag("health_audit_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.HealthAndSafety,
                        contentDescription = "Health Audit",
                        tint = if (report?.allPassed == true) passGreen else warnAmber,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Health Audit • ${instance.displayTitle}",
                            color = Color(0xFFF8FAFC),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${instance.distro.id} • ${instance.config.desktopProfile.label}",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                    IconButton(
                        enabled = !isRepairing && !isPurgingOrphans,
                        onClick = onDismiss,
                        modifier = Modifier.testTag("health_audit_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Health Audit",
                            tint = Color(0xFF94A3B8)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Summary strip
                report?.let { r ->
                    val stripColor = if (r.allPassed) passGreen else failRed
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = stripColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, stripColor.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (r.allPassed) "All Checks Healthy" else "${r.failCount} Issue(s) Detected",
                                color = stripColor,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "PASS=${r.passCount}  FAIL=${r.failCount}",
                                color = Color(0xFFE2E8F0),
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                localBanner?.let { msg ->
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF172554),
                        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = msg,
                            color = Color(0xFFE0F2FE),
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Action bar
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        enabled = !isRepairing && !isAuditing && !isPurgingOrphans,
                        onClick = {
                            scope.launch {
                                isRepairing = true
                                repairLogs.clear()
                                localBanner = "Running non-destructive package & GUI cache repair..."
                                val rep = SnapLinuxHardeningAndProvisionEngine.repairContainer(
                                    context = context,
                                    instance = instance,
                                    isAdrenoGpu = isAdrenoGpu,
                                    onLogLine = { line ->
                                        SnapLinuxContainerLogStore.appendLinuxAuto(
                                            context.filesDir,
                                            instance.containerId,
                                            line
                                        )
                                        repairLogs.add(line)
                                        if (repairLogs.size > 40) repairLogs.removeAt(0)
                                    }
                                )
                                isRepairing = false
                                runAudit()
                                onContainersChanged()
                                val summaryMsg = rep.fold(
                                    onSuccess = {
                                        val r = report
                                        if (r?.allPassed == true) {
                                            "Repair succeeded — PASS=${r.passCount}, FAIL=0."
                                        } else {
                                            "Repair completed — ${r?.failCount ?: 0} check(s) still need attention."
                                        }
                                    },
                                    onFailure = { "Repair warning: ${it.message}" }
                                )
                                localBanner = summaryMsg
                                onStatusMessage(summaryMsg)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = warnAmber,
                            contentColor = Color(0xFF0B0F14)
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("health_audit_repair_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Build,
                            contentDescription = "One-Tap Repair Missing Packages",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("One-Tap Repair Missing Packages", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }

                    OutlinedButton(
                        enabled = report != null,
                        onClick = {
                            val r = report ?: return@OutlinedButton
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("SnapVM Health Audit", r.formatShareableReport()))
                            localBanner = "Audit report copied to clipboard."
                            onStatusMessage("Copied health audit report for '${instance.displayTitle}'.")
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("health_audit_copy_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy Audit Report",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Copy Audit Report", fontSize = 12.sp)
                    }

                    OutlinedButton(
                        enabled = !isAuditing && !isRepairing,
                        onClick = {
                            scope.launch {
                                localBanner = null
                                runAudit()
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("health_audit_rerun_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Re-Run Audit",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Re-Run", fontSize = 12.sp)
                    }

                    OutlinedButton(
                        enabled = !isRepairing && !isPurgingOrphans,
                        onClick = {
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    val current = SnapLinuxContainerConfigStore.loadConfig(instance.containerDir) ?: instance.config
                                    SnapLinuxContainerConfigStore.saveConfigSnapshot(instance.containerDir, current)
                                    SnapLinuxContainerConfigStore.hasConfigSnapshot(instance.containerDir)
                                }
                                hasConfigSnapshot = saved
                                localBanner = "Saved atomic config snapshot (config.snapshot.json)."
                                onStatusMessage("Saved config snapshot for '${instance.displayTitle}'.")
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("health_audit_save_config_snapshot_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Save,
                            contentDescription = "Save Config Snapshot",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Save Config", fontSize = 12.sp)
                    }

                    OutlinedButton(
                        enabled = hasConfigSnapshot && !isRepairing && !isPurgingOrphans,
                        onClick = {
                            scope.launch {
                                val restored = withContext(Dispatchers.IO) {
                                    SnapLinuxContainerConfigStore.restoreConfigSnapshot(instance.containerDir)
                                }
                                if (restored != null) {
                                    onContainersChanged()
                                    localBanner = "Restored config snapshot (${restored.resolutionLabel}, ${restored.desktopProfile.label})."
                                    onStatusMessage("Restored config snapshot for '${instance.displayTitle}'.")
                                } else {
                                    localBanner = "No valid config snapshot found to restore."
                                }
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("health_audit_restore_config_snapshot_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Restore,
                            contentDescription = "Restore Config Snapshot",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Restore Config", fontSize = 12.sp)
                    }

                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            }.onFailure {
                                localBanner = "Open Android Settings -> Apps -> SnapVM Studio -> Battery -> Unrestricted."
                            }
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isUnrestrictedBattery) passGreen.copy(alpha = 0.65f) else warnAmber.copy(alpha = 0.75f)
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("health_audit_battery_unrestricted_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.BatteryChargingFull,
                            contentDescription = "Unrestricted Battery Settings",
                            tint = if (isUnrestrictedBattery) passGreen else warnAmber,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (isUnrestrictedBattery) "Battery: Unrestricted" else "Fix Battery Kill",
                            fontSize = 12.sp
                        )
                    }
                }

                if (isRepairing) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = warnAmber
                    )
                }

                Spacer(Modifier.height(10.dp))

                // Scrollable checklist body
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isAuditing && report == null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = Color(0xFF38BDF8))
                        }
                    }

                    // Highlight broken dpkg / missing DE binaries up top
                    report?.let { r ->
                        if (r.unconfiguredDpkgPackages.isNotEmpty() || r.missingDeBinaries.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = failRed.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, failRed.copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (r.missingDeBinaries.isNotEmpty()) {
                                        Text(
                                            text = "Missing DE Binaries: ${r.missingDeBinaries.joinToString(", ")}",
                                            color = Color(0xFFFCA5A5),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    if (r.unconfiguredDpkgPackages.isNotEmpty()) {
                                        Text(
                                            text = "Unconfigured dpkg Packages: ${r.unconfiguredDpkgPackages.joinToString(", ")}",
                                            color = Color(0xFFFCA5A5),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }

                        // Grouped PASS/FAIL checks
                        val grouped = r.checks.groupBy { it.category }
                        grouped.forEach { (category, items) ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = cardBg,
                                border = BorderStroke(1.dp, border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = category.uppercase(),
                                        color = Color(0xFF94A3B8),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    items.forEachIndexed { idx, item ->
                                        if (idx > 0) HorizontalDivider(color = border.copy(alpha = 0.6f))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (item.passed) Icons.Default.CheckCircle else Icons.Default.Error,
                                                contentDescription = if (item.passed) "Pass" else "Fail",
                                                tint = if (item.passed) passGreen else failRed,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = item.label,
                                                    color = Color(0xFFE2E8F0),
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                Text(
                                                    text = item.detail,
                                                    color = if (item.passed) Color(0xFF94A3B8) else Color(0xFFFCA5A5),
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 10.sp
                                                )
                                            }
                                            Text(
                                                text = if (item.passed) "PASS" else "FAIL",
                                                color = if (item.passed) passGreen else failRed,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 10.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Orphaned containers cleanup section
                    if (orphans.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = warnAmber.copy(alpha = 0.1f),
                            border = BorderStroke(1.dp, warnAmber.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "ORPHANED CONTAINERS (${orphans.size})",
                                    color = Color(0xFFFDE68A),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                orphans.forEach { entry ->
                                    Text(
                                        text = "• ${entry.dirName} — ${entry.reason}",
                                        color = Color(0xFFFECACA),
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                OutlinedButton(
                                    enabled = !isPurgingOrphans && !isRepairing,
                                    onClick = {
                                        scope.launch {
                                            isPurgingOrphans = true
                                            val removed = withContext(Dispatchers.IO) {
                                                SnapLinuxHardeningAndProvisionEngine.purgeOrphanContainers(context.filesDir)
                                            }
                                            val refreshed = withContext(Dispatchers.IO) {
                                                SnapLinuxHardeningAndProvisionEngine.listOrphanContainers(context.filesDir)
                                            }
                                            orphans = refreshed
                                            isPurgingOrphans = false
                                            onContainersChanged()
                                            val msg = "Purged $removed orphaned container folder(s)."
                                            localBanner = msg
                                            onStatusMessage(msg)
                                        }
                                    },
                                    border = BorderStroke(1.dp, failRed.copy(alpha = 0.7f)),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("health_audit_purge_orphans_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteSweep,
                                        contentDescription = "Purge Orphans",
                                        tint = failRed,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Purge Orphans", color = Color(0xFFFCA5A5), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // Live repair output tail
                    if (repairLogs.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFF06090D),
                            border = BorderStroke(1.dp, border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF06090D))
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(
                                    text = "REPAIR LOG",
                                    color = Color(0xFF64748B),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(4.dp))
                                repairLogs.takeLast(14).forEach { line ->
                                    Text(
                                        text = line,
                                        color = Color(0xFF94A3B8),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
