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
import androidx.core.content.ContextCompat
import com.ruralerides.snapvm.MainActivity
import com.ruralerides.snapvm.engine.WineProcessHibernator

/**
 * Persistent foreground service keeping active Wine/Proton container sessions alive
 * with 1-tap "Return to Desktop" and "Stop Container" actions.
 */
class SnapVmSessionService : Service() {

    private var cpuWakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SESSION -> {
                releaseWakeLockSafely()
                WineProcessHibernator.resumeAll()
                stopForegroundCompat(removeNotification = true)
                runCatching { stopSelf() }
                return START_NOT_STICKY
            }
            ACTION_RELEASE_WAKELOCK -> {
                releaseWakeLockSafely()
                return START_NOT_STICKY
            }
            null -> {
                // Avoid resurrecting a stale notification after system process kill
                releaseWakeLockSafely()
                stopForegroundCompat(removeNotification = true)
                runCatching { stopSelf() }
                return START_NOT_STICKY
            }
            else -> {
                val containerName = intent.getStringExtra(EXTRA_CONTAINER_NAME) ?: "SnapVM Session"
                val statusText = intent.getStringExtra(EXTRA_STATUS_TEXT) ?: "Running in SnapVM Studio"
                val acquireWake = intent.getBooleanExtra(EXTRA_HOLD_WAKELOCK, false)
                if (acquireWake) {
                    acquireWakeLockSafely()
                }
                ensureChannel()
                startForegroundSpecialUse(buildNotification(containerName, statusText))
            }
        }
        return START_NOT_STICKY
    }

    private fun acquireWakeLockSafely() {
        runCatching {
            val existing = cpuWakeLock
            if (existing != null && existing.isHeld) return
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SnapVMStudio:ProvisioningWakeLock").apply {
                setReferenceCounted(false)
                acquire(45L * 60L * 1000L) // 45-minute safety cap
            }
            cpuWakeLock = wl
        }
    }

    private fun releaseWakeLockSafely() {
        runCatching {
            cpuWakeLock?.let { wl ->
                if (wl.isHeld) wl.release()
            }
            cpuWakeLock = null
        }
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

    private fun stopForegroundCompat(removeNotification: Boolean) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(if (removeNotification) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(removeNotification)
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        releaseWakeLockSafely()
        WineProcessHibernator.resumeAll()
        stopForegroundCompat(removeNotification = false)
        runCatching { stopSelf(startId) }
    }

    override fun onDestroy() {
        releaseWakeLockSafely()
        WineProcessHibernator.resumeAll()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Active Windows Sessions",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps running SnapVM Wine/Proton desktop sessions active"
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(containerName: String, statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPending = PendingIntent.getActivity(
            this,
            101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, SnapVmSessionService::class.java).apply {
            action = ACTION_STOP_SESSION
        }
        val stopPending = PendingIntent.getService(
            this,
            102,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("SnapVM: $containerName")
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_play, "Return", openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "snapvm_active_session_channel"
        const val NOTIFICATION_ID = 44201
        const val ACTION_START_SESSION = "com.ruralerides.snapvm.action.START_WINE_SESSION"
        const val ACTION_STOP_SESSION = "com.ruralerides.snapvm.action.STOP_WINE_SESSION"
        const val ACTION_RELEASE_WAKELOCK = "com.ruralerides.snapvm.action.RELEASE_WAKELOCK"
        const val EXTRA_CONTAINER_NAME = "extra_container_name"
        const val EXTRA_STATUS_TEXT = "extra_status_text"
        const val EXTRA_HOLD_WAKELOCK = "extra_hold_wakelock"

        fun start(
            context: Context,
            containerName: String,
            statusText: String = "Desktop active",
            holdCpuWakeLock: Boolean = false
        ) {
            runCatching {
                val intent = Intent(context, SnapVmSessionService::class.java).apply {
                    action = ACTION_START_SESSION
                    putExtra(EXTRA_CONTAINER_NAME, containerName)
                    putExtra(EXTRA_STATUS_TEXT, statusText)
                    putExtra(EXTRA_HOLD_WAKELOCK, holdCpuWakeLock)
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun startProvisioningJob(context: Context, label: String, statusText: String = "Provisioning Linux packages...") {
            start(context, containerName = label, statusText = statusText, holdCpuWakeLock = true)
        }

        fun releaseProvisioningWakeLock(context: Context) {
            runCatching {
                val intent = Intent(context, SnapVmSessionService::class.java).apply {
                    action = ACTION_RELEASE_WAKELOCK
                }
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context, SnapVmSessionService::class.java).apply {
                    action = ACTION_STOP_SESSION
                }
                context.startService(intent)
            }
        }
    }
}
