package com.ruralerides.snapvm.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.ruralerides.snapvm.MainActivity
import com.ruralerides.snapvm.data.AppDatabase
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.QemuProcessState
import com.ruralerides.snapvm.engine.SnapVmRuntimeHost
import kotlinx.coroutines.flow.first

class SnapVmPinnedWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SnapVmPinnedWidget()
}

class SnapVmPinnedWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val allVms = try {
            AppDatabase.getDatabase(context.applicationContext)
                .virtualMachineDao()
                .getAllVirtualMachines()
                .first()
        } catch (_: Exception) {
            emptyList()
        }
        val pinnedVms = allVms.filter { it.pinnedForWidget }
        val displayVms = (if (pinnedVms.isNotEmpty()) pinnedVms else allVms).take(3)

        val primaryPm = SnapVmRuntimeHost.getProcessManager(context.applicationContext)
        val secondaryPm = SnapVmRuntimeHost.getSecondaryProcessManager(context.applicationContext)
        val runningIds = buildSet {
            val s0 = primaryPm.processState.value
            if (s0 == QemuProcessState.RUNNING || s0 == QemuProcessState.STARTING) {
                primaryPm.activeVmId.value?.let { add(it) }
            }
            val s1 = secondaryPm.processState.value
            if (s1 == QemuProcessState.RUNNING || s1 == QemuProcessState.STARTING) {
                secondaryPm.activeVmId.value?.let { add(it) }
            }
        }
        val pausedIds = buildSet {
            if (primaryPm.processState.value == QemuProcessState.PAUSED) {
                primaryPm.activeVmId.value?.let { add(it) }
            }
            if (secondaryPm.processState.value == QemuProcessState.PAUSED) {
                secondaryPm.activeVmId.value?.let { add(it) }
            }
        }

        provideContent {
            PinnedVmsWidgetContent(
                context = context,
                vms = displayVms,
                runningIds = runningIds,
                pausedIds = pausedIds,
                hasExplicitPins = pinnedVms.isNotEmpty()
            )
        }
    }

    companion object {
        suspend fun refreshAll(context: Context) {
            try {
                SnapVmPinnedWidget().updateAll(context.applicationContext)
            } catch (_: Exception) {
            }
        }
    }
}

@Composable
private fun PinnedVmsWidgetContent(
    context: Context,
    vms: List<VirtualMachineEntity>,
    runningIds: Set<Int>,
    pausedIds: Set<Int>,
    hasExplicitPins: Boolean
) {
    val bgColor = ColorProvider(Color(0xFF0A0F14))
    val cardColor = ColorProvider(Color(0xFF141D26))
    val headerAccent = ColorProvider(Color(0xFF00B4D8))
    val emeraldAccent = ColorProvider(Color(0xFF10B981))
    val amberAccent = ColorProvider(Color(0xFFFFAB00))
    val textPrimary = ColorProvider(Color(0xFFF0F4F8))
    val textSecondary = ColorProvider(Color(0xFF94A3B8))

    val openAppIntent = Intent(context, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(bgColor)
            .cornerRadius(16.dp)
            .padding(12.dp)
    ) {
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .clickable(actionStartActivity(openAppIntent)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (hasExplicitPins) "SnapVM Pinned" else "SnapVM Quick Launch",
                style = TextStyle(
                    color = headerAccent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            val activeCount = runningIds.size + pausedIds.size
            Text(
                text = if (activeCount > 0) "$activeCount Active" else "Ready",
                style = TextStyle(
                    color = if (runningIds.isNotEmpty()) emeraldAccent else textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1
            )
        }

        Spacer(modifier = GlanceModifier.height(8.dp))

        if (vms.isEmpty()) {
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(cardColor)
                    .cornerRadius(12.dp)
                    .clickable(actionStartActivity(openAppIntent))
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Tap to open SnapVM Studio and create a VM",
                    style = TextStyle(
                        color = textSecondary,
                        fontSize = 12.sp
                    )
                )
            }
        } else {
            vms.forEachIndexed { index, vm ->
                val isRunning = runningIds.contains(vm.id)
                val isPaused = pausedIds.contains(vm.id)
                val statusLabel = when {
                    isRunning -> "RUNNING"
                    isPaused -> "PAUSED"
                    else -> "BOOT"
                }
                val statusColor = when {
                    isRunning -> emeraldAccent
                    isPaused -> amberAccent
                    else -> headerAccent
                }
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_LAUNCH_PINNED_VM
                    putExtra(MainActivity.EXTRA_LAUNCH_VM_ID, vm.id)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }

                Row(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .background(cardColor)
                        .cornerRadius(10.dp)
                        .clickable(actionStartActivity(launchIntent))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Text(
                            text = vm.name,
                            style = TextStyle(
                                color = textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                        Text(
                            text = "${vm.architecture} • ${vm.cpuCores}C • ${vm.ramLimitMb} MB",
                            style = TextStyle(
                                color = textSecondary,
                                fontSize = 10.sp
                            ),
                            maxLines = 1
                        )
                    }
                    Spacer(modifier = GlanceModifier.width(8.dp))
                    Text(
                        text = statusLabel,
                        style = TextStyle(
                            color = statusColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                }
                if (index < vms.lastIndex) {
                    Spacer(modifier = GlanceModifier.height(6.dp))
                }
            }
        }
    }
}
