package com.ruralerides.snapvm.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.ruralerides.snapvm.engine.SnapLinkBridge
import com.ruralerides.snapvm.engine.SnapLinkFeature
import com.ruralerides.snapvm.engine.SnapLinkPrefs

/**
 * Receives incoming SMS broadcasts solely to feed the volatile in-memory SnapLink
 * notification mirror and 90-second 2FA OTP helper when explicitly enabled by the user.
 *
 * Strict privacy invariants:
 * - Immediate no-op when SnapLinkPrefs.NOTIFICATIONS_OTP is OFF (default).
 * - Never writes SMS bodies, senders, or OTP codes to disk or logcat.
 */
class SnapSmsOtpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val bridge = SnapLinkBridge.activeInstance()
        val otpEnabled = bridge?.prefs?.isEnabled(SnapLinkFeature.NOTIFICATIONS_OTP)
            ?: runCatching {
                SnapLinkPrefs.create(context.applicationContext).isEnabled(SnapLinkFeature.NOTIFICATIONS_OTP)
            }.getOrDefault(false)
        if (!otpEnabled) return

        val messages = runCatching {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        }.getOrNull() ?: return
        if (messages.isEmpty()) return

        val grouped = LinkedHashMap<String, StringBuilder>()
        var latestTs = System.currentTimeMillis()
        for (sms in messages) {
            val sender = sms.displayOriginatingAddress ?: sms.originatingAddress ?: "SMS"
            val body = sms.displayMessageBody ?: sms.messageBody ?: continue
            grouped.getOrPut(sender) { StringBuilder() }.append(body)
            if (sms.timestampMillis > latestTs) latestTs = sms.timestampMillis
        }

        val activeBridge = bridge ?: return
        for ((sender, bodyBuilder) in grouped) {
            val fullBody = bodyBuilder.toString().trim()
            if (fullBody.isEmpty()) continue
            activeBridge.otpExtractor.ingest(fullBody, "SMS")
            activeBridge.upsertSystemNotification(
                id = "sms_${latestTs}_${sender.hashCode()}",
                appName = "SMS",
                title = sender,
                text = fullBody,
                timestampMs = latestTs,
                canReply = false
            )
        }
    }
}
