package com.ruralerides.snapvm.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.ruralerides.snapvm.MainActivity
import com.ruralerides.snapvm.R

/**
 * Keeps active QEMU virtual machine processes alive in the background on One UI / Android 14-17
 * using FOREGROUND_SERVICE_TYPE_SPECIAL_USE, a PARTIAL_WAKE_LOCK, and a persistent foreground
 * notification offering Pause/Resume and Graceful Stop (QMP system_powerdown) actions.
 */
class QemuForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var currentVmName: String = "QEMU Virtual Machine"
    private var currentPid: Int = -1

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_OR_UPDATE -> {
                val vmName = intent.getStringExtra(EXTRA_VM_NAME) ?: "QEMU Virtual Machine"
                val pid = intent.getIntExtra(EXTRA_PID, -1)
                val isPaused = intent.getBooleanExtra(EXTRA_IS_PAUSED, false)
                currentVmName = vmName
                currentPid = pid
                createNotificationChannel()
                acquireWakeLockIfNeeded()
                val notification = buildNotification(vmName, pid, isPaused, isShuttingDown = false)
                startForegroundSpecialUse(notification)
            }
            ACTION_PAUSE_RESUME -> {
                onPauseResumeCallback?.invoke()
            }
            ACTION_STOP_VM -> {
                val stopCb = onStopVmCallback
                if (stopCb != null) {
                    // Trigger QMP system_powerdown via QemuProcessManager; keep FGS alive while
                    // guest OS flushes disks and shuts down cleanly (cleanupAfterExit stops service).
                    createNotificationChannel()
                    val shuttingDownNotification = buildNotification(
                        vmName = currentVmName,
                        pid = currentPid,
                        isPaused = false,
                        isShuttingDown = true
                    )
                    startForegroundSpecialUse(shuttingDownNotification)
                    stopCb.invoke()
                } else {
                    releaseWakeLock()
                    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                    runCatching { stopSelf() }
                }
            }
            ACTION_SHUTDOWN_SERVICE -> {
                releaseWakeLock()
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                runCatching { stopSelf() }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundSpecialUse(notification: Notification) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun acquireWakeLockIfNeeded() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "SnapVMStudio::QemuHypervisorWakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire(4L * 60L * 60L * 1000L) // 4-hour safety cap (renewed on status updates)
            }
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun buildNotification(
        vmName: String,
        pid: Int,
        isPaused: Boolean,
        isShuttingDown: Boolean
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseResumeIntent = Intent(this, QemuForegroundService::class.java).apply {
            action = ACTION_PAUSE_RESUME
        }
        val pauseResumePending = PendingIntent.getService(
            this,
            1,
            pauseResumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, QemuForegroundService::class.java).apply {
            action = ACTION_STOP_VM
        }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusText = when {
            isShuttingDown -> "Graceful ACPI shutdown in progress (tap again to force stop)"
            isPaused -> "PAUSED (PID ${if (pid > 0) pid else "?"}) • Tap to return"
            else -> "RUNNING in background (PID ${if (pid > 0) pid else "?"}) • WakeLock active"
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("SnapVM: $vmName")
            .setContentText(statusText)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPending)

        if (!isShuttingDown) {
            builder.addAction(
                0,
                if (isPaused) "Resume" else "Pause",
                pauseResumePending
            )
        }
        builder.addAction(
            0,
            if (isShuttingDown) "Force Stop" else "Graceful Stop",
            stopPending
        )
        return builder.build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "QEMU Virtual Machine Execution",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps active QEMU virtual machines running in the background with a WakeLock"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.createNotificationChannel(channel)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        releaseWakeLock()
        val stopCb = onStopVmCallback
        if (stopCb != null) {
            Thread {
                runCatching { stopCb.invoke() }
                com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge.onSessionShutdown()
            }.start()
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { stopSelf() }
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_DETACH)
        stopSelf(startId)
    }

    override fun onDestroy() {
        releaseWakeLock()
        com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge.onSessionShutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "snapvm_qemu_fgs_channel"
        const val NOTIFICATION_ID = 4901

        const val ACTION_START_OR_UPDATE = "com.ruralerides.snapvm.service.action.START_OR_UPDATE"
        const val ACTION_PAUSE_RESUME = "com.ruralerides.snapvm.service.action.PAUSE_RESUME"
        const val ACTION_STOP_VM = "com.ruralerides.snapvm.service.action.STOP_VM"
        const val ACTION_SHUTDOWN_SERVICE = "com.ruralerides.snapvm.service.action.SHUTDOWN_SERVICE"

        const val EXTRA_VM_NAME = "extra_vm_name"
        const val EXTRA_PID = "extra_pid"
        const val EXTRA_IS_PAUSED = "extra_is_paused"

        @Volatile
        var onPauseResumeCallback: (() -> Unit)? = null

        @Volatile
        var onStopVmCallback: (() -> Unit)? = null

        fun startOrUpdate(context: Context, vmName: String, pid: Int?, isPaused: Boolean) {
            try {
                val intent = Intent(context, QemuForegroundService::class.java).apply {
                    action = ACTION_START_OR_UPDATE
                    putExtra(EXTRA_VM_NAME, vmName)
                    putExtra(EXTRA_PID, pid ?: -1)
                    putExtra(EXTRA_IS_PAUSED, isPaused)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun clearCallbacks() {
            onPauseResumeCallback = null
            onStopVmCallback = null
        }

        fun stopService(context: Context) {
            try {
                clearCallbacks()
                val intent = Intent(context, QemuForegroundService::class.java).apply {
                    action = ACTION_SHUTDOWN_SERVICE
                }
                context.startService(intent)
            } catch (_: Exception) {
            }
        }
    }
}
