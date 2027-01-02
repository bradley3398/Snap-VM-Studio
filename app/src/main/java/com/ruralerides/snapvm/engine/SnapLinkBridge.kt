package com.ruralerides.snapvm.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.MediaStore
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.SmsManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.ruralerides.snapvm.service.SnapNotificationMirrorService
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * GitHub-Release (non-Play-Store) full native SnapLink softphone, call log,
 * two-way SMS/MMS, RemoteInput notification mirror, media remote, gallery,
 * and bidirectional image clipboard bridge.
 *
 * Strict privacy invariants:
 * - Every feature is gated by SnapLinkPrefs (all default to FALSE -> HTTP 403 disabled_by_user).
 * - Every privileged Android API is guarded by checkSelfPermission + try/catch SecurityException
 *   so revoked permissions or Wi-Fi-only devices never crash.
 * - SMS/MMS/Call/OTP/Notification bodies are NEVER persisted to disk or logged to logcat.
 */
class SnapLinkBridge(
    private val context: Context? = null,
    val prefs: SnapLinkPrefs = SnapLinkPrefs(),
    val otpExtractor: SnapOtpExtractor = SnapOtpExtractor(),
    private val onAudioDuckChanged: (ducked: Boolean) -> Unit = {}
) {
    data class ContactEntry(
        val id: String,
        val name: String,
        val phone: String,
        val note: String = ""
    )

    data class CallLogEntry(
        val id: String,
        val number: String,
        val name: String,
        val type: String, // "incoming", "outgoing", "missed", "rejected"
        val dateMs: Long,
        val durationSec: Long
    )

    data class SmsThreadEntry(
        val threadId: Long,
        val address: String,
        val preview: String,
        val timestampMs: Long,
        val unread: Boolean
    )

    data class SmsMessageEntry(
        val id: String,
        val address: String,
        val body: String,
        val direction: String, // "incoming" | "outgoing"
        val timestampMs: Long
    )

    data class MmsImagePart(
        val partId: String,
        val mimeType: String,
        val bytes: ByteArray
    )

    data class CallStateSnapshot(
        val telephonyAvailable: Boolean,
        val state: String, // "IDLE", "RINGING", "OFFHOOK"
        val number: String = "",
        val muted: Boolean = false,
        val audioRoute: String = "earpiece",
        val qemuAudioDucked: Boolean = false,
        val complianceMode: String = "github_sideload_full_native"
    )

    data class MirrorNotification(
        val id: String,
        val appName: String,
        val title: String,
        val text: String,
        val timestampMs: Long,
        val canReply: Boolean = false
    )

    data class ImageClipboardPayload(
        val seq: Long,
        val fnv1aHash: String,
        val mimeType: String,
        val bytes: ByteArray
    )

    @Volatile
    private var currentCallState: CallStateSnapshot = CallStateSnapshot(
        telephonyAvailable = detectTelephony(),
        state = "IDLE"
    )

    private val notifications = CopyOnWriteArrayList<MirrorNotification>()
    private val userContacts = CopyOnWriteArrayList<ContactEntry>()
    private val smsSendCountWindow = AtomicInteger(0)
    private val smsWindowStartMs = AtomicLong(System.currentTimeMillis())
    private val imageClipSeq = AtomicLong(0L)

    @Volatile
    private var latestImageClip: ImageClipboardPayload? = null

    @Volatile
    private var registeredTelephonyCallback: Any? = null

    @Suppress("DEPRECATION")
    @Volatile
    private var registeredPhoneStateListener: PhoneStateListener? = null

    private fun detectTelephony(): Boolean {
        val ctx = context ?: return false
        return runCatching {
            ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        }.getOrDefault(false)
    }

    private fun hasPermission(permission: String): Boolean {
        val ctx = context ?: return false
        return runCatching {
            ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun registerAsActive() {
        activeRef = WeakReference(this)
    }

    fun unregisterIfActive() {
        if (activeRef?.get() === this) {
            activeRef = null
        }
    }

    fun registerPhoneStateListener() {
        val ctx = context ?: return
        if (!hasPermission(Manifest.permission.READ_PHONE_STATE)) return
        val tm = runCatching { ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager }.getOrNull() ?: return
        unregisterPhoneStateListener()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) {
                        if (!prefs.isEnabled(SnapLinkFeature.CALLS)) return
                        handleTelephonyStateChange(state, "")
                    }
                }
                tm.registerTelephonyCallback(ctx.mainExecutor, cb)
                registeredTelephonyCallback = cb
            } else {
                @Suppress("DEPRECATION")
                val listener = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                        if (!prefs.isEnabled(SnapLinkFeature.CALLS)) return
                        handleTelephonyStateChange(state, phoneNumber.orEmpty())
                    }
                }
                @Suppress("DEPRECATION")
                tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                registeredPhoneStateListener = listener
            }
        }
    }

    fun unregisterPhoneStateListener() {
        val ctx = context ?: return
        val tm = runCatching { ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager }.getOrNull() ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (registeredTelephonyCallback as? TelephonyCallback)?.let { tm.unregisterTelephonyCallback(it) }
                registeredTelephonyCallback = null
            } else {
                @Suppress("DEPRECATION")
                registeredPhoneStateListener?.let { tm.listen(it, PhoneStateListener.LISTEN_NONE) }
                registeredPhoneStateListener = null
            }
        }
    }

    private fun handleTelephonyStateChange(state: Int, number: String) {
        val label = when (state) {
            TelephonyManager.CALL_STATE_RINGING -> "RINGING"
            TelephonyManager.CALL_STATE_OFFHOOK -> "OFFHOOK"
            else -> "IDLE"
        }
        updateAudioDuckForCallState(label, number)
    }

    fun getCallState(): CallStateSnapshot = currentCallState

    fun updateAudioDuckForCallState(state: String, number: String = "") {
        val upper = state.uppercase(Locale.US)
        val shouldDuck = upper == "RINGING" || upper == "OFFHOOK"
        currentCallState = currentCallState.copy(
            state = upper,
            number = number.take(32),
            qemuAudioDucked = shouldDuck
        )
        onAudioDuckChanged(shouldDuck)
    }

    @SuppressLint("MissingPermission")
    fun handleCallAction(action: String, number: String = "", speaker: Boolean = false): Pair<Int, String> {
        if (!prefs.isEnabled(SnapLinkFeature.CALLS)) return 403 to "disabled_by_user"
        val normalized = action.trim().lowercase(Locale.US)
        val ctx = context
        return when (normalized) {
            "dial" -> {
                val safeNum = sanitizeDialString(number)
                if (safeNum.isBlank()) return 400 to "invalid_number"
                if (ctx != null) {
                    val uri = Uri.parse("tel:${Uri.encode(safeNum)}")
                    var placedDirect = false
                    if (hasPermission(Manifest.permission.CALL_PHONE)) {
                        val telecom = runCatching {
                            ctx.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                        }.getOrNull()
                        if (telecom != null) {
                            val extras = Bundle().apply {
                                if (speaker) putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true)
                            }
                            placedDirect = runCatching {
                                telecom.placeCall(uri, extras)
                                true
                            }.getOrDefault(false)
                        }
                    }
                    if (!placedDirect) {
                        val intent = Intent(Intent.ACTION_DIAL, uri).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            if (speaker) putExtra("android.telecom.extra.START_CALL_WITH_SPEAKERPHONE", true)
                        }
                        runCatching { ctx.startActivity(intent) }
                        if (speaker) routeCallAudio("speaker")
                        return 200 to "dial_opened"
                    }
                }
                if (speaker) routeCallAudio("speaker")
                200 to "call_placed"
            }
            "answer" -> {
                if (ctx == null) return 200 to "answered_noop"
                if (!hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) {
                    return 403 to "permission_denied_answer_phone_calls"
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val telecom = runCatching {
                        ctx.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                    }.getOrNull() ?: return 500 to "telecom_unavailable"
                    val ok = runCatching {
                        telecom.acceptRingingCall()
                        true
                    }.getOrDefault(false)
                    if (ok) {
                        updateAudioDuckForCallState("OFFHOOK", currentCallState.number)
                        200 to "answered"
                    } else {
                        500 to "answer_failed"
                    }
                } else {
                    400 to "requires_api_26"
                }
            }
            "end" -> {
                updateAudioDuckForCallState("IDLE")
                if (ctx == null) return 200 to "ended_noop"
                if (!hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) {
                    return 403 to "permission_denied_answer_phone_calls"
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val telecom = runCatching {
                        ctx.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                    }.getOrNull() ?: return 500 to "telecom_unavailable"
                    @Suppress("DEPRECATION")
                    val ended = runCatching { telecom.endCall() }.getOrDefault(false)
                    if (ended) 200 to "ended" else 500 to "end_call_failed"
                } else {
                    400 to "requires_api_28"
                }
            }
            "route_speaker" -> {
                routeCallAudio("speaker")
                200 to "speaker"
            }
            "route_bluetooth" -> {
                routeCallAudio("bluetooth")
                200 to "bluetooth"
            }
            "route_earpiece" -> {
                routeCallAudio("earpiece")
                200 to "earpiece"
            }
            "mute" -> {
                setMicMuted(true)
                200 to "muted"
            }
            "unmute" -> {
                setMicMuted(false)
                200 to "unmuted"
            }
            "quick_sms_decline" -> {
                val safeNum = sanitizeDialString(number)
                val declineMsg = "I'll call you back shortly."
                if (safeNum.isNotBlank() && prefs.isEnabled(SnapLinkFeature.SMS_CONTACTS) &&
                    hasPermission(Manifest.permission.SEND_SMS)
                ) {
                    sendSms(safeNum, declineMsg)
                } else if (ctx != null && safeNum.isNotBlank()) {
                    val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(safeNum)}")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        putExtra("sms_body", declineMsg)
                    }
                    runCatching { ctx.startActivity(smsIntent) }
                }
                handleCallAction("end")
                200 to "quick_sms_decline_sent"
            }
            else -> 400 to "unsupported_action"
        }
    }

    private fun routeCallAudio(route: String) {
        currentCallState = currentCallState.copy(audioRoute = route)
        val ctx = context ?: return
        val am = runCatching { ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull() ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val targetType = when (route) {
                    "speaker" -> AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    "bluetooth" -> AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    else -> AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                }
                val device = am.availableCommunicationDevices.firstOrNull { it.type == targetType }
                if (device != null) am.setCommunicationDevice(device)
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = (route == "speaker")
            }
        }
    }

    private fun setMicMuted(muted: Boolean) {
        currentCallState = currentCallState.copy(muted = muted)
        val ctx = context ?: return
        val am = runCatching { ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull() ?: return
        runCatching { am.isMicrophoneMute = muted }
    }

    fun queryCallLog(filter: String = "all", limit: Int = 40): Pair<Int, List<CallLogEntry>> {
        if (!prefs.isEnabled(SnapLinkFeature.CALLS)) return 403 to emptyList()
        val ctx = context ?: return 200 to emptyList()
        if (!hasPermission(Manifest.permission.READ_CALL_LOG)) {
            return 403 to emptyList()
        }
        val safeLimit = limit.coerceIn(1, 100)
        val (selection, selectionArgs) = when (filter.trim().lowercase(Locale.US)) {
            "missed" -> "${CallLog.Calls.TYPE} = ?" to arrayOf(CallLog.Calls.MISSED_TYPE.toString())
            "incoming" -> "${CallLog.Calls.TYPE} = ?" to arrayOf(CallLog.Calls.INCOMING_TYPE.toString())
            "outgoing" -> "${CallLog.Calls.TYPE} = ?" to arrayOf(CallLog.Calls.OUTGOING_TYPE.toString())
            else -> null to null
        }
        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION
        )
        val results = ArrayList<CallLogEntry>(safeLimit)
        return try {
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${CallLog.Calls.DATE} DESC"
            )?.use { c ->
                val idxId = c.getColumnIndexOrThrow(CallLog.Calls._ID)
                val idxNum = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
                val idxName = c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
                val idxType = c.getColumnIndexOrThrow(CallLog.Calls.TYPE)
                val idxDate = c.getColumnIndexOrThrow(CallLog.Calls.DATE)
                val idxDur = c.getColumnIndexOrThrow(CallLog.Calls.DURATION)
                while (c.moveToNext() && results.size < safeLimit) {
                    val typeLabel = when (c.getInt(idxType)) {
                        CallLog.Calls.INCOMING_TYPE -> "incoming"
                        CallLog.Calls.OUTGOING_TYPE -> "outgoing"
                        CallLog.Calls.MISSED_TYPE -> "missed"
                        CallLog.Calls.REJECTED_TYPE -> "rejected"
                        else -> "other"
                    }
                    results.add(
                        CallLogEntry(
                            id = c.getString(idxId).orEmpty(),
                            number = c.getString(idxNum).orEmpty(),
                            name = c.getString(idxName).orEmpty(),
                            type = typeLabel,
                            dateMs = c.getLong(idxDate),
                            durationSec = c.getLong(idxDur)
                        )
                    )
                }
            }
            200 to results
        } catch (_: SecurityException) {
            403 to emptyList()
        } catch (_: Throwable) {
            500 to emptyList()
        }
    }

    fun sendSms(address: String, body: String): Pair<Int, String> {
        if (!prefs.isEnabled(SnapLinkFeature.SMS_CONTACTS)) return 403 to "disabled_by_user"
        if (body.isBlank()) return 400 to "empty_message"
        if (body.length > MAX_SMS_BODY_CHARS) return 400 to "message_too_long"
        val safeAddr = sanitizeDialString(address)
        if (safeAddr.isBlank()) return 400 to "invalid_number"

        val now = System.currentTimeMillis()
        if (now - smsWindowStartMs.get() > 60_000L) {
            smsWindowStartMs.set(now)
            smsSendCountWindow.set(0)
        }
        if (smsSendCountWindow.incrementAndGet() > MAX_SMS_PER_MINUTE) {
            return 429 to "rate_limited"
        }

        val ctx = context ?: return 200 to "sms_queued_noop"
        if (!hasPermission(Manifest.permission.SEND_SMS)) {
            return 403 to "permission_denied_send_sms"
        }
        return try {
            val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ctx.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val parts = smsManager.divideMessage(body)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(safeAddr, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(safeAddr, null, body, null, null)
            }
            200 to "sms_sent"
        } catch (_: SecurityException) {
            403 to "permission_denied_send_sms"
        } catch (t: Throwable) {
            500 to (t.javaClass.simpleName ?: "sms_send_failed")
        }
    }

    fun openSmsComposer(address: String, body: String): Pair<Int, String> {
        if (!prefs.isEnabled(SnapLinkFeature.SMS_CONTACTS)) return 403 to "disabled_by_user"
        if (body.length > MAX_SMS_BODY_CHARS) return 400 to "message_too_long"
        val safeAddr = sanitizeDialString(address)
        val ctx = context
        if (ctx != null) {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(safeAddr)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("sms_body", body)
            }
            runCatching { ctx.startActivity(intent) }
        }
        return 200 to "sms_composer_opened"
    }

    fun querySmsThreads(limit: Int = 30): Pair<Int, List<SmsThreadEntry>> {
        if (!prefs.isEnabled(SnapLinkFeature.SMS_CONTACTS)) return 403 to emptyList()
        val ctx = context ?: return 200 to emptyList()
        if (!hasPermission(Manifest.permission.READ_SMS)) return 403 to emptyList()
        val safeLimit = limit.coerceIn(1, 80)
        val seenThreads = LinkedHashMap<Long, SmsThreadEntry>(safeLimit)
        val uri = Uri.parse("content://sms")
        val projection = arrayOf("thread_id", "address", "body", "date", "read")
        return try {
            ctx.contentResolver.query(uri, projection, null, null, "date DESC")?.use { c ->
                val idxThread = c.getColumnIndexOrThrow("thread_id")
                val idxAddr = c.getColumnIndexOrThrow("address")
                val idxBody = c.getColumnIndexOrThrow("body")
                val idxDate = c.getColumnIndexOrThrow("date")
                val idxRead = c.getColumnIndexOrThrow("read")
                while (c.moveToNext() && seenThreads.size < safeLimit) {
                    val tid = c.getLong(idxThread)
                    if (!seenThreads.containsKey(tid)) {
                        seenThreads[tid] = SmsThreadEntry(
                            threadId = tid,
                            address = c.getString(idxAddr).orEmpty(),
                            preview = c.getString(idxBody).orEmpty().take(160),
                            timestampMs = c.getLong(idxDate),
                            unread = c.getInt(idxRead) == 0
                        )
                    }
                }
            }
            200 to seenThreads.values.toList()
        } catch (_: SecurityException) {
            403 to emptyList()
        } catch (_: Throwable) {
            500 to emptyList()
        }
    }

    fun querySmsMessages(address: String, limit: Int = 50): Pair<Int, List<SmsMessageEntry>> {
        if (!prefs.isEnabled(SnapLinkFeature.SMS_CONTACTS)) return 403 to emptyList()
        val ctx = context ?: return 200 to emptyList()
        if (!hasPermission(Manifest.permission.READ_SMS)) return 403 to emptyList()
        val target = address.trim()
        if (target.isEmpty()) return 400 to emptyList()
        val safeLimit = limit.coerceIn(1, 100)
        val uri = Uri.parse("content://sms")
        val projection = arrayOf("_id", "address", "body", "date", "type")
        val results = ArrayList<SmsMessageEntry>(safeLimit)
        return try {
            ctx.contentResolver.query(
                uri,
                projection,
                "address = ?",
                arrayOf(target),
                "date DESC"
            )?.use { c ->
                val idxId = c.getColumnIndexOrThrow("_id")
                val idxAddr = c.getColumnIndexOrThrow("address")
                val idxBody = c.getColumnIndexOrThrow("body")
                val idxDate = c.getColumnIndexOrThrow("date")
                val idxType = c.getColumnIndexOrThrow("type")
                while (c.moveToNext() && results.size < safeLimit) {
                    results.add(
                        SmsMessageEntry(
                            id = c.getString(idxId).orEmpty(),
                            address = c.getString(idxAddr).orEmpty(),
                            body = c.getString(idxBody).orEmpty().take(MAX_SMS_BODY_CHARS),
                            direction = if (c.getInt(idxType) == 1) "incoming" else "outgoing",
                            timestampMs = c.getLong(idxDate)
                        )
                    )
                }
            }
            200 to results
        } catch (_: SecurityException) {
            403 to emptyList()
        } catch (_: Throwable) {
            500 to emptyList()
        }
    }

    fun readMmsImagePart(partId: String): Pair<Int, MmsImagePart?> {
        if (!prefs.isEnabled(SnapLinkFeature.SMS_CONTACTS)) return 403 to null
        if (!isValidNumericMmsId(partId)) return 400 to null
        val ctx = context ?: return 404 to null
        if (!hasPermission(Manifest.permission.READ_SMS)) return 403 to null
        val partUri = Uri.parse("content://mms/part/$partId")
        return try {
            val mime = ctx.contentResolver.query(
                Uri.parse("content://mms/part"),
                arrayOf("_id", "ct"),
                "_id = ?",
                arrayOf(partId),
                null
            )?.use { c ->
                if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow("ct")).orEmpty() else ""
            }.orEmpty()
            if (!mime.startsWith("image/", ignoreCase = true)) {
                return 415 to null
            }
            val bytes = ctx.contentResolver.openInputStream(partUri)?.use { input ->
                val baos = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_MMS_PART_BYTES) return 413 to null
                    baos.write(buf, 0, n)
                }
                baos.toByteArray()
            } ?: return 404 to null
            if (bytes.isEmpty()) return 404 to null
            200 to MmsImagePart(partId = partId, mimeType = mime, bytes = bytes)
        } catch (_: SecurityException) {
            403 to null
        } catch (_: Throwable) {
            404 to null
        }
    }

    fun addOrUpdateLocalContact(entry: ContactEntry) {
        userContacts.removeAll { it.id == entry.id }
        userContacts.add(entry)
    }

    fun searchContacts(query: String, limit: Int = 60): List<ContactEntry> {
        val q = query.trim()
        val combined = LinkedHashMap<String, ContactEntry>()
        for (c in userContacts) {
            if (q.isEmpty() || contactMatchesT9(c.name, c.phone, q)) {
                combined[c.phone.filter { it in '0'..'9' }.ifBlank { c.id }] = c
            }
        }
        val ctx = context
        if (ctx != null && prefs.isEnabled(SnapLinkFeature.SMS_CONTACTS) &&
            hasPermission(Manifest.permission.READ_CONTACTS)
        ) {
            try {
                val projection = arrayOf(
                    ContactsContract.CommonDataKinds.Phone._ID,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                )
                ctx.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    projection,
                    null,
                    null,
                    "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
                )?.use { c ->
                    val idxId = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone._ID)
                    val idxName = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val idxNum = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (c.moveToNext() && combined.size < limit) {
                        val name = c.getString(idxName).orEmpty()
                        val phone = c.getString(idxNum).orEmpty()
                        if (phone.isBlank()) continue
                        if (q.isEmpty() || contactMatchesT9(name, phone, q)) {
                            val dedupKey = phone.filter { it in '0'..'9' }.ifBlank { c.getString(idxId).orEmpty() }
                            combined.putIfAbsent(
                                dedupKey,
                                ContactEntry(
                                    id = "c_${c.getString(idxId).orEmpty()}",
                                    name = name.ifBlank { phone },
                                    phone = phone
                                )
                            )
                        }
                    }
                }
            } catch (_: SecurityException) {
                // Permission revoked mid-session; return local contacts only.
            } catch (_: Throwable) {
                // Keep UI/relay resilient on custom ROMs.
            }
        }
        return combined.values.toList()
    }

    fun postNotification(appName: String, title: String, text: String, canReply: Boolean = false): MirrorNotification {
        val n = MirrorNotification(
            id = "n_${System.currentTimeMillis()}_${notifications.size}",
            appName = appName.take(40),
            title = title.take(120),
            text = text.take(512),
            timestampMs = System.currentTimeMillis(),
            canReply = canReply
        )
        notifications.add(0, n)
        while (notifications.size > 40) {
            notifications.removeAt(notifications.lastIndex)
        }
        if (prefs.isEnabled(SnapLinkFeature.NOTIFICATIONS_OTP)) {
            otpExtractor.ingest(text, appName)
        }
        return n
    }

    fun upsertSystemNotification(
        id: String,
        appName: String,
        title: String,
        text: String,
        timestampMs: Long,
        canReply: Boolean
    ) {
        if (!prefs.isEnabled(SnapLinkFeature.NOTIFICATIONS_OTP)) return
        notifications.removeAll { it.id == id }
        val entry = MirrorNotification(
            id = id,
            appName = appName.take(40),
            title = title.take(120),
            text = text.take(512),
            timestampMs = timestampMs,
            canReply = canReply
        )
        notifications.add(0, entry)
        while (notifications.size > 40) {
            notifications.removeAt(notifications.lastIndex)
        }
        otpExtractor.ingest("$title $text", appName)
    }

    fun removeMirroredNotificationById(id: String) {
        notifications.removeAll { it.id == id }
    }

    fun listNotifications(): List<MirrorNotification> = notifications.toList()

    fun replyNotification(id: String, replyText: String): Pair<Int, String> {
        if (!prefs.isEnabled(SnapLinkFeature.NOTIFICATIONS_OTP)) return 403 to "disabled_by_user"
        val clean = replyText.trim()
        if (clean.isEmpty()) return 400 to "empty_reply"
        if (clean.length > MAX_SMS_BODY_CHARS) return 400 to "reply_too_long"
        val svc = SnapNotificationMirrorService.activeInstance
            ?: return 503 to "notification_listener_not_connected"
        return if (svc.sendReply(id, clean)) {
            200 to "remote_input_sent"
        } else {
            404 to "reply_action_unavailable"
        }
    }

    fun dismissNotification(id: String): Boolean {
        val svcRemoved = SnapNotificationMirrorService.activeInstance?.dismissByKey(id) ?: false
        val localRemoved = notifications.removeAll { it.id == id }
        return svcRemoved || localRemoved
    }

    fun setImageClipboard(bytes: ByteArray, mimeType: String = "image/png"): Pair<Int, ImageClipboardPayload?> {
        if (!prefs.isEnabled(SnapLinkFeature.IMAGE_CLIPBOARD)) return 403 to null
        if (bytes.isEmpty()) return 400 to null
        if (bytes.size > MAX_IMAGE_CLIPBOARD_BYTES) return 413 to null
        val hash = fnv1a64Hex(bytes)
        val cur = latestImageClip
        if (cur != null && cur.fnv1aHash == hash) return 200 to cur
        val payload = ImageClipboardPayload(
            seq = imageClipSeq.incrementAndGet(),
            fnv1aHash = hash,
            mimeType = mimeType.ifBlank { "image/png" }.take(64),
            bytes = bytes
        )
        latestImageClip = payload
        return 200 to payload
    }

    fun getImageClipboard(): Pair<Int, ImageClipboardPayload?> {
        if (!prefs.isEnabled(SnapLinkFeature.IMAGE_CLIPBOARD)) return 403 to null
        return 200 to latestImageClip
    }

    fun handleMediaRemote(command: String): Pair<Int, String> {
        if (!prefs.isEnabled(SnapLinkFeature.MEDIA_REMOTE)) return 403 to "disabled_by_user"
        val ctx = context ?: return 200 to command
        val am = runCatching { ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull()
        return when (command.trim().lowercase(Locale.US)) {
            "play_pause" -> {
                dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                200 to "play_pause"
            }
            "next" -> {
                dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_NEXT)
                200 to "next"
            }
            "prev" -> {
                dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                200 to "prev"
            }
            "vol_up" -> {
                am?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                200 to "vol_up"
            }
            "vol_down" -> {
                am?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                200 to "vol_down"
            }
            else -> 400 to "unknown_media_command"
        }
    }

    fun saveImageToGallery(bytes: ByteArray, fileName: String, mimeType: String = "image/bmp"): Pair<Int, String> {
        if (!prefs.isEnabled(SnapLinkFeature.PHOTOS_CAMERA)) return 403 to "disabled_by_user"
        if (bytes.isEmpty()) return 400 to "empty_image"
        if (bytes.size > MAX_GALLERY_BYTES) return 413 to "image_too_large"
        val safeName = UniversalExternalStorageBridge.sanitizeFileName(fileName) ?: "snapvm_${System.currentTimeMillis()}.png"
        val ctx = context ?: return 200 to safeName
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SnapVM")
                }
                val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching 500 to "mediastore_insert_failed"
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                200 to uri.toString()
            } else {
                val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "SnapVM").apply { mkdirs() }
                val f = File(dir, safeName)
                FileOutputStream(f).use { it.write(bytes) }
                200 to f.absolutePath
            }
        }.getOrElse { 500 to (it.message ?: "save_failed") }
    }

    private fun dispatchMediaKey(am: AudioManager?, keyCode: Int) {
        am ?: return
        runCatching {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }

    companion object {
        const val MAX_SMS_BODY_CHARS = 1000
        const val MAX_SMS_PER_MINUTE = 12
        const val MAX_IMAGE_CLIPBOARD_BYTES = 8 * 1024 * 1024
        const val MAX_GALLERY_BYTES = 16 * 1024 * 1024
        const val MAX_MMS_PART_BYTES = 10 * 1024 * 1024

        @Volatile
        private var activeRef: WeakReference<SnapLinkBridge>? = null

        fun activeInstance(): SnapLinkBridge? = activeRef?.get()

        fun sanitizeDialString(raw: String): String =
            raw.filter { it in '0'..'9' || it == '+' || it == '*' || it == '#' || it == ',' || it == ';' }.take(32)

        fun isValidNumericMmsId(raw: String?): Boolean =
            !raw.isNullOrBlank() && raw.length <= 16 && raw.all { it in '0'..'9' }

        fun toT9Digits(input: String): String = buildString(input.length) {
            for (ch in input.uppercase(Locale.US)) {
                when (ch) {
                    'A', 'B', 'C' -> append('2')
                    'D', 'E', 'F' -> append('3')
                    'G', 'H', 'I' -> append('4')
                    'J', 'K', 'L' -> append('5')
                    'M', 'N', 'O' -> append('6')
                    'P', 'Q', 'R', 'S' -> append('7')
                    'T', 'U', 'V' -> append('8')
                    'W', 'X', 'Y', 'Z' -> append('9')
                    in '0'..'9' -> append(ch)
                }
            }
        }

        fun contactMatchesT9(name: String, phone: String, query: String): Boolean {
            val q = query.trim()
            if (q.isEmpty()) return true
            if (name.contains(q, ignoreCase = true)) return true
            val qDigits = q.filter { it in '0'..'9' }
            if (qDigits.isNotEmpty()) {
                val pDigits = phone.filter { it in '0'..'9' }
                if (pDigits.contains(qDigits)) return true
                if (toT9Digits(name).contains(qDigits)) return true
            }
            return false
        }

        fun fnv1a64Hex(bytes: ByteArray): String {
            var hash = -0x340d631b7bdddcdbL // 14695981039346656037 unsigned
            val prime = 0x100000001b3L
            for (b in bytes) {
                hash = hash xor (b.toLong() and 0xFFL)
                hash *= prime
            }
            return java.lang.Long.toUnsignedString(hash, 16).padStart(16, '0').uppercase(Locale.US)
        }
    }
}
