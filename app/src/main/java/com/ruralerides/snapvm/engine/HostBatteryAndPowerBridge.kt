package com.ruralerides.snapvm.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ruralerides.snapvm.data.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.concurrent.TimeUnit

data class HostBatterySnapshot(
    val levelPercent: Int = 100,
    val isCharging: Boolean = false,
    val plugSourceLabel: String = "Battery",
    val temperatureC: Float = 0f,
    val qemuBatteryDeviceDetected: Boolean = false,
    val lastSyncedAtMs: Long = 0L
)

/**
 * Monitors Android `ACTION_BATTERY_CHANGED` state in real time while a VM runs, probes QEMU QMP
 * for ACPI battery/AC capability, syncs state if exposed, and handles Charger-Only pause/shutdown policies.
 */
class HostBatteryAndPowerBridge(private val context: Context) {

    private val _batteryState = MutableStateFlow(HostBatterySnapshot())
    val batteryState: StateFlow<HostBatterySnapshot> = _batteryState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var receiver: BroadcastReceiver? = null
    private var qmpProbeJob: Job? = null
    private var qmpProbedForSession = false
    private var hasAcpiPowerNode = false

    fun startMonitoring(
        qmpSocketPath: String?,
        onBatterySnapshotUpdated: ((HostBatterySnapshot) -> Unit)? = null,
        onChargingStateChanged: ((HostBatterySnapshot) -> Unit)? = null
    ) {
        stopMonitoring()
        qmpProbedForSession = false
        hasAcpiPowerNode = false

        val intentFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val br = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                val snapshot = parseBatteryIntent(intent, hasAcpiPowerNode)
                val prevCharging = _batteryState.value.isCharging
                _batteryState.value = snapshot
                onBatterySnapshotUpdated?.invoke(snapshot)
                if (snapshot.isCharging != prevCharging || snapshot.lastSyncedAtMs == 0L) {
                    onChargingStateChanged?.invoke(snapshot)
                }
            }
        }
        try {
            val sticky = ContextCompat.registerReceiver(
                context,
                br,
                intentFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiver = br
            if (sticky != null) {
                val initSnap = parseBatteryIntent(sticky, hasAcpiPowerNode)
                _batteryState.value = initSnap
                onBatterySnapshotUpdated?.invoke(initSnap)
                onChargingStateChanged?.invoke(initSnap)
            }
        } catch (e: Exception) {
            android.util.Log.w("HostBatteryBridge", "Failed to register battery receiver: ${e.message}")
        }

        if (!qmpSocketPath.isNullOrBlank()) {
            qmpProbeJob = scope.launch {
                val probed = probeQemuAcpiBatteryCapability(qmpSocketPath)
                hasAcpiPowerNode = probed
                qmpProbedForSession = true
                _batteryState.value = _batteryState.value.copy(
                    qemuBatteryDeviceDetected = probed,
                    lastSyncedAtMs = System.currentTimeMillis()
                )
            }
        }
    }

    fun stopMonitoring() {
        qmpProbeJob?.cancel()
        qmpProbeJob = null
        receiver?.let { br ->
            try {
                context.unregisterReceiver(br)
            } catch (_: Exception) {
            }
        }
        receiver = null
        qmpProbedForSession = false
        hasAcpiPowerNode = false
    }

    private suspend fun probeQemuAcpiBatteryCapability(socketPath: String): Boolean {
        return try {
            val resp = QmpClient().executeCommand(
                socketPath,
                """{"execute":"qom-list","arguments":{"path":"/machine"}}""",
                "Probe ACPI power devices"
            )
            val raw = resp.rawJson.lowercase()
            raw.contains("battery") || raw.contains("ac-adapter") || raw.contains("goldfish_battery")
        } catch (_: Exception) {
            false
        }
    }

    private fun parseBatteryIntent(intent: Intent, qemuPowerDetected: Boolean): HostBatterySnapshot {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) ((level * 100) / scale).coerceIn(0, 100) else 100
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val charging = plugged != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val source = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC Charger"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB Power"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            else -> "Battery"
        }
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        return HostBatterySnapshot(
            levelPercent = pct,
            isCharging = charging,
            plugSourceLabel = source,
            temperatureC = tempTenths / 10f,
            qemuBatteryDeviceDetected = qemuPowerDetected,
            lastSyncedAtMs = System.currentTimeMillis()
        )
    }

    companion object {
        private const val WORK_UNIQUE_PREFIX = "snapvm_schedule_vm_"

        fun syncScheduleWorkForVm(
            context: Context,
            vmId: Int,
            enabled: Boolean,
            autoBootHour: Int,
            autoBootMinute: Int,
            autoStopHour: Int,
            autoStopMinute: Int,
            chargerOnly: Boolean
        ) {
            val wm = WorkManager.getInstance(context.applicationContext)
            val workName = "$WORK_UNIQUE_PREFIX$vmId"
            if (!enabled) {
                wm.cancelUniqueWork(workName)
                return
            }
            val data = workDataOf(
                VmScheduledActionWorker.KEY_VM_ID to vmId,
                VmScheduledActionWorker.KEY_BOOT_MIN to (autoBootHour * 60 + autoBootMinute),
                VmScheduledActionWorker.KEY_STOP_MIN to (autoStopHour * 60 + autoStopMinute),
                VmScheduledActionWorker.KEY_CHARGER_ONLY to chargerOnly
            )
            val request = PeriodicWorkRequestBuilder<VmScheduledActionWorker>(15, TimeUnit.MINUTES)
                .setInputData(data)
                .build()
            wm.enqueueUniquePeriodicWork(
                workName,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}

class VmScheduledActionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val vmId = inputData.getInt(KEY_VM_ID, -1)
        if (vmId <= 0) return Result.success()
        val vm = AppDatabase.getDatabase(applicationContext).virtualMachineDao().getVmById(vmId)
            ?: return Result.success()
        if (!vm.scheduleEnabled) return Result.success()

        val now = Calendar.getInstance()
        val nowMinuteOfDay = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val bootMin = inputData.getInt(KEY_BOOT_MIN, vm.scheduledBootHour * 60 + vm.scheduledBootMinute)
        val stopMin = inputData.getInt(KEY_STOP_MIN, vm.scheduledStopHour * 60 + vm.scheduledStopMinute)
        val chargerOnly = inputData.getBoolean(KEY_CHARGER_ONLY, vm.chargerOnlyMode)

        val pm = SnapVmRuntimeHost.getProcessManager(applicationContext)
        val isRunning = pm.activeVmId.value == vmId && pm.processState.value == QemuProcessState.RUNNING

        val isPlugged = isHostPluggedIn()
        if (chargerOnly && isRunning && !isPlugged) {
            pm.acpiPowerdownViaQmp()
            return Result.success()
        }

        if (isWithinWindow(nowMinuteOfDay, stopMin, windowMinutes = 15) && isRunning) {
            pm.acpiPowerdownViaQmp()
            return Result.success()
        }

        if (isWithinWindow(nowMinuteOfDay, bootMin, windowMinutes = 15) &&
            pm.processState.value == QemuProcessState.STOPPED &&
            (!chargerOnly || isPlugged)
        ) {
            pm.launchVm(vm)
        }
        return Result.success()
    }

    private fun isWithinWindow(nowMin: Int, targetMin: Int, windowMinutes: Int): Boolean {
        val diff = ((nowMin - targetMin) + 1440) % 1440
        return diff in 0..windowMinutes
    }

    private fun isHostPluggedIn(): Boolean {
        val sticky = applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return true
        val plugged = sticky.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        return plugged != 0
    }

    companion object {
        const val KEY_VM_ID = "vm_id"
        const val KEY_BOOT_MIN = "boot_min"
        const val KEY_STOP_MIN = "stop_min"
        const val KEY_CHARGER_ONLY = "charger_only"
    }
}
