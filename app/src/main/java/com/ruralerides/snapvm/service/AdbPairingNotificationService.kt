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
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.ruralerides.snapvm.MainActivity
import com.ruralerides.snapvm.R
import com.ruralerides.snapvm.engine.DiscoveredAdbEndpoint
import com.ruralerides.snapvm.engine.SnapVmAdbBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Shizuku-style live Wireless Debugging pairing foreground service.
 *
 * Keeps an active mDNS listener for `_adb-tls-pairing._tcp.` and `_adb-tls-connect._tcp.` while
 * the user stays inside Android's Wireless Debugging -> "Pair device with pairing code" dialog.
 * The user enters the 6-digit pairing code directly via notification RemoteInput without ever
 * leaving Settings, preventing Android from closing the ephemeral pairing port (`ECONNREFUSED`).
 */
class AdbPairingNotificationService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var stopMdnsHandle: (() -> Unit)? = null
    @Volatile private var discoveredPairing: DiscoveredAdbEndpoint? = null
    @Volatile private var discoveredConnect: DiscoveredAdbEndpoint? = null
    @Volatile private var isBusyPairing = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                createNotificationChannel()
                SnapVmAdbBridge.updateLivePairingState { state ->
                    state.copy(
                        isNotificationServiceRunning = true,
                        statusText = "Waiting for 'Pair device with pairing code' in Wireless Debugging..."
                    )
                }
                startForegroundSpecialUse(buildWaitingNotification())
                startMdnsIfNeeded()
            }
            ACTION_SUBMIT_CODE -> {
                val replyText = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(KEY_PAIRING_CODE)
                    ?.toString()
                    ?.trim()
                    .orEmpty()
                handlePairingCodeReply(replyText)
            }
            ACTION_CONNECT_GRANT -> {
                handleDirectConnectGrant()
            }
            ACTION_STOP -> {
                stopPairingSession()
            }
        }
        return START_NOT_STICKY
    }

    private fun startMdnsIfNeeded() {
        if (stopMdnsHandle != null) return
        stopMdnsHandle = SnapVmAdbBridge.startMdnsDiscovery(
            context = applicationContext,
            onPairingDiscovered = { endpoint ->
                discoveredPairing = endpoint
                SnapVmAdbBridge.updateLivePairingState { state ->
                    state.copy(
                        discoveredPairing = endpoint,
                        statusText = if (endpoint != null) {
                            "Pairing port detected (${endpoint.host}:${endpoint.port}) — Enter 6-digit code in notification!"
                        } else if (!isBusyPairing) {
                            "Waiting for 'Pair device with pairing code' in Wireless Debugging..."
                        } else {
                            state.statusText
                        }
                    )
                }
                if (!isBusyPairing) {
                    val notification = if (endpoint != null) {
                        buildPairingReadyNotification(endpoint)
                    } else {
                        buildWaitingNotification()
                    }
                    postNotification(notification)
                }
            },
            onConnectDiscovered = { endpoint ->
                discoveredConnect = endpoint
                if (endpoint != null) {
                    SnapVmAdbBridge.savePairingDetails(
                        context = applicationContext,
                        connectEndpoint = "${endpoint.host}:${endpoint.port}"
                    )
                }
                SnapVmAdbBridge.updateLivePairingState { state ->
                    state.copy(discoveredConnect = endpoint)
                }
                if (!isBusyPairing && discoveredPairing == null && endpoint != null) {
                    postNotification(buildWaitingNotification())
                }
            }
        )
    }

    private fun handleDirectConnectGrant() {
        if (isBusyPairing) return
        val connectEp = discoveredConnect
        val saved = SnapVmAdbBridge.getSavedPairingRecord(applicationContext)
        val fallbackEp = SnapVmAdbBridge.parseHostAndPort(saved.lastConnectEndpoint)
        val targetHost = connectEp?.host ?: fallbackEp?.first
        val targetPort = connectEp?.port ?: fallbackEp?.second

        isBusyPairing = true
        SnapVmAdbBridge.updateLivePairingState {
            it.copy(
                isExecuting = true,
                statusText = "Connecting to Wireless ADB (${targetHost ?: "127.0.0.1"}:${targetPort ?: 5555})..."
            )
        }
        postNotification(buildProgressNotification("Connecting using saved ${saved.pairedDeviceLabel} key..."))

        serviceScope.launch {
            val result = SnapVmAdbBridge.executeOneTapGrant(
                context = applicationContext,
                connectHost = targetHost,
                customPort = targetPort,
                onProgress = { progress ->
                    SnapVmAdbBridge.updateLivePairingState { it.copy(statusText = progress) }
                    postNotification(buildProgressNotification(progress))
                }
            )
            isBusyPairing = false
            SnapVmAdbBridge.updateLivePairingState {
                it.copy(
                    isExecuting = false,
                    statusText = result.message,
                    lastResult = result
                )
            }
            if (result.success) {
                stopMdnsHandle?.invoke()
                stopMdnsHandle = null
                SnapVmAdbBridge.updateLivePairingState {
                    it.copy(isNotificationServiceRunning = false)
                }
                stopForeground(STOP_FOREGROUND_DETACH)
                postNotification(buildResultNotification(title = "AVF Permissions Granted!", message = result.message, isSuccess = true))
                stopSelf()
            } else {
                postNotification(buildRetryNotification(result.message, discoveredPairing))
            }
        }
    }

    private fun handlePairingCodeReply(replyText: String) {
        if (isBusyPairing) return
        val parsed = SnapVmAdbBridge.parseNotificationReply(replyText, discoveredPairing)
        if (parsed == null) {
            val hint = if (discoveredPairing == null) {
                "Pairing dialog not detected yet. Open 'Pair device with pairing code' or enter 'PORT CODE' (e.g. 35779 187714)."
            } else {
                "Enter the 6-digit Wi-Fi pairing code shown on screen."
            }
            SnapVmAdbBridge.updateLivePairingState { it.copy(statusText = hint) }
            postNotification(buildRetryNotification(hint, discoveredPairing))
            return
        }

        val (pairHost, pairPort, code) = parsed
        isBusyPairing = true
        SnapVmAdbBridge.updateLivePairingState {
            it.copy(
                isExecuting = true,
                statusText = "Pairing with $pairHost:$pairPort..."
            )
        }
        postNotification(buildProgressNotification("Pairing with $pairHost:$pairPort (TLS 1.3 + SPAKE2)..."))

        serviceScope.launch {
            val connectEp = discoveredConnect
            val result = SnapVmAdbBridge.pairAndEnableAvf(
                context = applicationContext,
                pairHost = pairHost,
                pairPort = pairPort,
                pairingCode = code,
                connectHost = connectEp?.host,
                connectPort = connectEp?.port,
                onProgress = { progress ->
                    SnapVmAdbBridge.updateLivePairingState { it.copy(statusText = progress) }
                    postNotification(buildProgressNotification(progress))
                }
            )

            isBusyPairing = false
            SnapVmAdbBridge.updateLivePairingState {
                it.copy(
                    isExecuting = false,
                    statusText = result.message,
                    lastResult = result
                )
            }

            if (result.success) {
                // Keep final success notification visible and stop foreground service cleanly
                stopMdnsHandle?.invoke()
                stopMdnsHandle = null
                SnapVmAdbBridge.updateLivePairingState {
                    it.copy(isNotificationServiceRunning = false)
                }
                stopForeground(STOP_FOREGROUND_DETACH)
                postNotification(buildResultNotification(title = "AVF Permissions Granted!", message = result.message, isSuccess = true))
                stopSelf()
            } else if (result.pairedSuccessfully) {
                stopMdnsHandle?.invoke()
                stopMdnsHandle = null
                SnapVmAdbBridge.updateLivePairingState {
                    it.copy(isNotificationServiceRunning = false)
                }
                stopForeground(STOP_FOREGROUND_DETACH)
                postNotification(buildResultNotification(title = "Paired — Open SnapVM Studio", message = result.message, isSuccess = false))
                stopSelf()
            } else {
                postNotification(buildRetryNotification(result.message, discoveredPairing))
            }
        }
    }

    private fun stopPairingSession() {
        stopMdnsHandle?.invoke()
        stopMdnsHandle = null
        isBusyPairing = false
        SnapVmAdbBridge.updateLivePairingState {
            it.copy(
                isNotificationServiceRunning = false,
                isExecuting = false
            )
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { stopSelf() }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        runCatching { stopMdnsHandle?.invoke() }
        stopMdnsHandle = null
        isBusyPairing = false
        SnapVmAdbBridge.updateLivePairingState {
            it.copy(isNotificationServiceRunning = false, isExecuting = false)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_DETACH)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(false)
            }
        }
        runCatching { stopSelf(startId) }
    }

    override fun onDestroy() {
        runCatching { stopMdnsHandle?.invoke() }
        stopMdnsHandle = null
        serviceScope.cancel()
        SnapVmAdbBridge.updateLivePairingState {
            it.copy(isNotificationServiceRunning = false, isExecuting = false)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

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

    private fun postNotification(notification: Notification) {
        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Wireless ADB Pairing",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Enter the 6-digit Wireless Debugging pairing code directly without leaving Android Settings."
                    setShowBadge(false)
                }
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                manager?.createNotificationChannel(channel)
            }
        }
    }

    private fun buildWaitingNotification(): Notification {
        val saved = SnapVmAdbBridge.getSavedPairingRecord(applicationContext)
        val hasSavedTrust = saved.isPaired || saved.hasSavedRsaKey
        val connectPort = discoveredConnect?.port
            ?: SnapVmAdbBridge.parseHostAndPort(saved.lastConnectEndpoint)?.second
        val replyAction = buildReplyAction("Enter Code / Port")
        val stopAction = buildStopAction()
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(
                if (hasSavedTrust && connectPort != null) {
                    "${saved.pairedDeviceLabel} Ready (:$connectPort)"
                } else {
                    "SnapVM Wireless Pairing Ready"
                }
            )
            .setContentText(
                if (hasSavedTrust && connectPort != null) {
                    "Already paired in Wireless ADB! Tap 'Connect & Grant' or enter a new code."
                } else {
                    "Tap 'Pair device with pairing code' in Wireless Debugging."
                }
            )
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    if (hasSavedTrust && connectPort != null) {
                        val codeNote = if (saved.lastPairingCode.isNotBlank()) " Last saved code: ${saved.lastPairingCode}." else ""
                        "${saved.pairedDeviceLabel} is saved in Wireless Debugging (port :$connectPort).$codeNote Tap 'Connect & Grant' directly, or open 'Pair device with pairing code' to re-pair."
                    } else {
                        "Open Wireless Debugging and tap 'Pair device with pairing code'. Stay in Settings — SnapVM will detect the live pairing port automatically."
                    }
                )
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(buildOpenAppPendingIntent())
        if (hasSavedTrust && connectPort != null) {
            builder.addAction(buildConnectGrantAction())
        }
        return builder
            .addAction(replyAction)
            .addAction(stopAction)
            .build()
    }

    private fun buildPairingReadyNotification(endpoint: DiscoveredAdbEndpoint): Notification {
        val replyAction = buildReplyAction("Enter 6-Digit Code")
        val stopAction = buildStopAction()
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Pairing Port Ready (:${endpoint.port})")
            .setContentText("Tap 'Enter 6-Digit Code' below without leaving Settings!")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Detected live pairing port ${endpoint.host}:${endpoint.port}. Tap 'Enter 6-Digit Code' right here so Android keeps the pairing dialog open."
                )
            )
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(buildOpenAppPendingIntent())
            .addAction(replyAction)
            .addAction(stopAction)
            .build()
    }

    private fun buildProgressNotification(message: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("SnapVM ADB Bridge Working...")
            .setContentText(message)
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(buildOpenAppPendingIntent())
            .build()
    }

    private fun buildRetryNotification(errorMessage: String, endpoint: DiscoveredAdbEndpoint?): Notification {
        val title = if (endpoint != null) {
            "Retry Pairing (:${endpoint.port})"
        } else {
            "Pairing Retry Needed"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(errorMessage)
            .setStyle(NotificationCompat.BigTextStyle().bigText(errorMessage))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(buildOpenAppPendingIntent())
            .addAction(buildReplyAction("Enter 6-Digit Code"))
            .addAction(buildStopAction())
            .build()
    }

    private fun buildResultNotification(title: String, message: String, isSuccess: Boolean): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setOngoing(false)
            .setAutoCancel(true)
            .setPriority(if (isSuccess) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(buildOpenAppPendingIntent())
            .build()
    }

    private fun buildReplyAction(label: String): NotificationCompat.Action {
        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel("6-digit pairing code (or PORT CODE)")
            .build()

        val replyIntent = Intent(this, AdbPairingNotificationService::class.java).apply {
            action = ACTION_SUBMIT_CODE
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = PendingIntent.getService(this, REQUEST_CODE_REPLY, replyIntent, flags)

        return NotificationCompat.Action.Builder(
            R.mipmap.ic_launcher,
            label,
            pendingIntent
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()
    }

    private fun buildConnectGrantAction(): NotificationCompat.Action {
        val connectIntent = Intent(this, AdbPairingNotificationService::class.java).apply {
            action = ACTION_CONNECT_GRANT
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getService(this, REQUEST_CODE_CONNECT_GRANT, connectIntent, flags)
        return NotificationCompat.Action.Builder(R.mipmap.ic_launcher, "Connect & Grant", pendingIntent).build()
    }

    private fun buildStopAction(): NotificationCompat.Action {
        val stopIntent = Intent(this, AdbPairingNotificationService::class.java).apply {
            action = ACTION_STOP
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getService(this, REQUEST_CODE_STOP, stopIntent, flags)
        return NotificationCompat.Action.Builder(R.mipmap.ic_launcher, "Stop", pendingIntent).build()
    }

    private fun buildOpenAppPendingIntent(): PendingIntent {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_CODE_OPEN_APP,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        const val CHANNEL_ID = "snapvm_adb_pairing_channel"
        const val NOTIFICATION_ID = 4409
        const val KEY_PAIRING_CODE = "adb_pairing_code"

        const val ACTION_START = "com.ruralerides.snapvm.action.START_ADB_PAIRING_NOTIFICATION"
        const val ACTION_SUBMIT_CODE = "com.ruralerides.snapvm.action.SUBMIT_ADB_PAIRING_CODE"
        const val ACTION_CONNECT_GRANT = "com.ruralerides.snapvm.action.CONNECT_GRANT_ADB"
        const val ACTION_STOP = "com.ruralerides.snapvm.action.STOP_ADB_PAIRING_NOTIFICATION"

        private const val REQUEST_CODE_REPLY = 4410
        private const val REQUEST_CODE_STOP = 4411
        private const val REQUEST_CODE_OPEN_APP = 4412
        private const val REQUEST_CODE_CONNECT_GRANT = 4413

        fun start(context: Context) {
            val intent = Intent(context, AdbPairingNotificationService::class.java).apply {
                action = ACTION_START
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, AdbPairingNotificationService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
