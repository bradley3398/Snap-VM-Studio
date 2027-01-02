package com.ruralerides.snapvm.service

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.ruralerides.snapvm.engine.SnapLinkBridge
import com.ruralerides.snapvm.engine.SnapLinkFeature
import com.ruralerides.snapvm.engine.SnapLinkPrefs
import java.util.concurrent.ConcurrentHashMap

/**
 * GitHub-sideloaded NotificationListenerService for SnapLink notification mirroring,
 * ephemeral 2FA OTP extraction, and RemoteInput quick-reply / dismiss actions.
 *
 * Strict privacy invariants:
 * - No-op unless SnapLinkPrefs.NOTIFICATIONS_OTP is explicitly enabled by the user.
 * - Notification titles, text, and OTP codes are kept strictly in volatile memory —
 *   NEVER persisted to disk or written to logcat.
 */
class SnapNotificationMirrorService : NotificationListenerService() {

    private data class ReplyHandle(
        val pendingIntent: PendingIntent,
        val remoteInput: RemoteInput,
        val key: String
    )

    private val replyHandles = ConcurrentHashMap<String, ReplyHandle>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
        syncCurrentNotifications()
    }

    override fun onListenerDisconnected() {
        replyHandles.clear()
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        replyHandles.clear()
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == packageName) return
        if (!isMirrorEnabled()) return
        ingestStatusBarNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        val key = sbn.key ?: return
        replyHandles.remove(key)
        SnapLinkBridge.activeInstance()?.removeMirroredNotificationById(key)
    }

    fun syncCurrentNotifications() {
        if (!isMirrorEnabled()) return
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        for (sbn in active) {
            if (sbn.packageName == packageName) continue
            ingestStatusBarNotification(sbn)
        }
    }

    fun sendReply(notifKey: String, replyText: String): Boolean {
        if (!isMirrorEnabled()) return false
        val cleanText = replyText.trim()
        if (cleanText.isEmpty() || cleanText.length > MAX_REPLY_CHARS) return false
        val handle = replyHandles[notifKey] ?: return false
        return runCatching {
            val fillIn = Intent()
            val results = Bundle().apply {
                putCharSequence(handle.remoteInput.resultKey, cleanText)
            }
            RemoteInput.addResultsToIntent(arrayOf(handle.remoteInput), fillIn, results)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                RemoteInput.setResultsSource(fillIn, RemoteInput.SOURCE_FREE_FORM_INPUT)
            }
            handle.pendingIntent.send(this, 0, fillIn)
            true
        }.getOrDefault(false)
    }

    fun dismissByKey(notifKey: String): Boolean {
        replyHandles.remove(notifKey)
        return runCatching {
            cancelNotification(notifKey)
            true
        }.getOrDefault(false)
    }

    private fun isMirrorEnabled(): Boolean {
        val bridge = SnapLinkBridge.activeInstance()
        if (bridge != null) {
            return bridge.prefs.isEnabled(SnapLinkFeature.NOTIFICATIONS_OTP)
        }
        return runCatching {
            SnapLinkPrefs.create(applicationContext).isEnabled(SnapLinkFeature.NOTIFICATIONS_OTP)
        }.getOrDefault(false)
    }

    private fun ingestStatusBarNotification(sbn: StatusBarNotification) {
        val notification = sbn.notification ?: return
        // Skip ongoing silent system chrome notifications unless they carry a reply action.
        val replyHandle = extractReplyHandle(sbn.key, notification)
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0 && replyHandle == null) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty().trim()
        val text = (if (bigText.isNotBlank()) bigText else extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()).trim()
        if (title.isBlank() && text.isBlank()) return

        val appName = resolveAppLabel(sbn.packageName)
        if (replyHandle != null) {
            pruneReplyHandlesIfNeeded()
            replyHandles[sbn.key] = replyHandle
        } else {
            replyHandles.remove(sbn.key)
        }

        SnapLinkBridge.activeInstance()?.upsertSystemNotification(
            id = sbn.key,
            appName = appName,
            title = title,
            text = text,
            timestampMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis(),
            canReply = replyHandle != null
        )
    }

    private fun extractReplyHandle(key: String, notification: Notification): ReplyHandle? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val pi = action.actionIntent ?: continue
            val inputs = action.remoteInputs ?: continue
            val textInput = inputs.firstOrNull { it.allowFreeFormInput } ?: inputs.firstOrNull()
            if (textInput != null) {
                return ReplyHandle(pendingIntent = pi, remoteInput = textInput, key = key)
            }
        }
        return null
    }

    private fun resolveAppLabel(pkg: String?): String {
        if (pkg.isNullOrBlank()) return "App"
        return runCatching {
            val pm = applicationContext.packageManager
            val ai = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))
    }

    private fun pruneReplyHandlesIfNeeded() {
        while (replyHandles.size >= MAX_REPLY_HANDLES) {
            val firstKey = replyHandles.keys.firstOrNull() ?: break
            replyHandles.remove(firstKey)
        }
    }

    companion object {
        private const val MAX_REPLY_HANDLES = 40
        private const val MAX_REPLY_CHARS = 1000

        @Volatile
        var activeInstance: SnapNotificationMirrorService? = null
            internal set
    }
}
