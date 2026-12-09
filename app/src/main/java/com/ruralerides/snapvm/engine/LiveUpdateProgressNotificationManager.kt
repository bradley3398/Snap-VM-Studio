package com.ruralerides.snapvm.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import androidx.core.app.NotificationCompat
import com.ruralerides.snapvm.MainActivity
import com.ruralerides.snapvm.R
import java.util.concurrent.ConcurrentHashMap

/**
 * Progress-Centric Live Update Notification Manager for long-running background tasks:
 * - QCOW2 compaction
 * - Virtual disk format conversion
 * - OS / Firmware / Driver ISO downloads
 * - Portable `.snapvm` bundle export
 *
 * Uses Android 16 `Notification.ProgressStyle` (`setStyledByProgress`, segments, points,
 * `setShortCriticalText`) on API 36+, with a clean `NotificationCompat` progress bar + Cancel
 * action fallback on API < 36.
 */
object LiveUpdateProgressNotificationManager {

    const val CHANNEL_ID = "snapvm_live_progress_updates"
    const val ACTION_CANCEL_TASK = "com.ruralerides.snapvm.action.CANCEL_LIVE_UPDATE_TASK"
    const val EXTRA_TASK_ID = "extra_live_task_id"

    private val cancelCallbacks = ConcurrentHashMap<String, () -> Unit>()

    fun notificationIdForTask(taskId: String): Int {
        return 41000 + (taskId.hashCode() and 0x0FFF)
    }

    fun registerCancelHandler(taskId: String, onCancel: () -> Unit) {
        cancelCallbacks[taskId] = onCancel
    }

    fun unregisterCancelHandler(taskId: String) {
        cancelCallbacks.remove(taskId)
    }

    fun dispatchCancel(context: Context, taskId: String) {
        val cb = cancelCallbacks.remove(taskId)
        cb?.invoke()
        dismiss(context, taskId)
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "SnapVM Live Task Progress",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Real-time progress updates for disk compaction, conversion, ISO downloads, and .snapvm export"
                    setSound(null, null)
                    enableVibration(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    fun postProgress(
        context: Context,
        taskId: String,
        title: String,
        detail: String,
        progressPercent: Int,
        indeterminate: Boolean = false
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureChannel(context)
        val clamped = progressPercent.coerceIn(0, 100)
        val notifId = notificationIdForTask(taskId)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(context, LiveUpdateCancelReceiver::class.java).apply {
            action = ACTION_CANCEL_TASK
            putExtra(EXTRA_TASK_ID, taskId)
        }
        val cancelPending = PendingIntent.getBroadcast(
            context,
            notifId + 1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = if (Build.VERSION.SDK_INT >= 36) {
            buildAndroid16ProgressNotification(
                context = context,
                title = title,
                detail = detail,
                progressPercent = clamped,
                indeterminate = indeterminate,
                contentIntent = openPending,
                cancelIntent = cancelPending
            )
        } else {
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(detail)
                .setSubText(if (indeterminate) "Working..." else "$clamped%")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setContentIntent(openPending)
                .setProgress(100, clamped, indeterminate)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPending)
                .build()
        }

        try {
            nm.notify(notifId, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted on API 33+ — fail silently without crashing
        } catch (_: Throwable) {
        }
    }

    fun postCompleted(
        context: Context,
        taskId: String,
        title: String,
        summary: String,
        success: Boolean = true
    ) {
        unregisterCancelHandler(taskId)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureChannel(context)
        val notifId = notificationIdForTask(taskId)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(summary)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .setProgress(0, 0, false)
            .setSubText(if (success) "Complete" else "Stopped")
            .build()
        try {
            nm.notify(notifId, notification)
        } catch (_: Throwable) {
        }
    }

    fun dismiss(context: Context, taskId: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        try {
            nm.cancel(notificationIdForTask(taskId))
        } catch (_: Throwable) {
        }
    }

    private fun buildAndroid16ProgressNotification(
        context: Context,
        title: String,
        detail: String,
        progressPercent: Int,
        indeterminate: Boolean,
        contentIntent: PendingIntent,
        cancelIntent: PendingIntent
    ): Notification {
        if (Build.VERSION.SDK_INT < 36) {
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(detail)
                .setProgress(100, progressPercent, indeterminate)
                .build()
        }
        val progressStyle = Notification.ProgressStyle()
            .setStyledByProgress(true)
            .setProgressIndeterminate(indeterminate)
            .setProgress(progressPercent)
            .setProgressSegments(
                listOf(
                    Notification.ProgressStyle.Segment(50).setColor(Color.parseColor("#00B4D8")),
                    Notification.ProgressStyle.Segment(50).setColor(Color.parseColor("#10B981"))
                )
            )
            .setProgressPoints(
                listOf(
                    Notification.ProgressStyle.Point(50).setColor(Color.parseColor("#38BDF8")),
                    Notification.ProgressStyle.Point(100).setColor(Color.parseColor("#10B981"))
                )
            )

        val cancelAction = Notification.Action.Builder(
            null,
            "Cancel",
            cancelIntent
        ).build()

        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)
            .setShortCriticalText(if (indeterminate) "Busy" else "$progressPercent%")
            .setStyle(progressStyle)
            .addAction(cancelAction)
            .build()
    }
}

class LiveUpdateCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != LiveUpdateProgressNotificationManager.ACTION_CANCEL_TASK) return
        val taskId = intent.getStringExtra(LiveUpdateProgressNotificationManager.EXTRA_TASK_ID) ?: return
        LiveUpdateProgressNotificationManager.dispatchCancel(context, taskId)
    }
}
