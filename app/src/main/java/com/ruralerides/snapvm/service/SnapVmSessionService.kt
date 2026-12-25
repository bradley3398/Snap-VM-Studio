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
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ruralerides.snapvm.MainActivity
import com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge
import com.ruralerides.snapvm.engine.WineProcessHibernator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Resilient foreground session service keeping active Wine/Proton, SnapLinux, and VM sessions
 * alive when backgrounded, publishing real `/proc` CPU/RSS/PSS telemetry to the foreground
 * notification, and executing non-blocking graceful shutdown hooks on `onTaskRemoved()` and
 * user-initiated stop actions.
 */
class SnapVmSessionService : Service() {

    data class SessionTelemetry(
        val active: Boolean = false,
        val containerName: String = "",
        val statusText: String = "",
        val cpuPercent: Int = 0,
        val processRssMb: Int = 0,
        val processPssMb: Int = 0,
        val systemRamAvailableMb: Int = 0,
        val systemRamTotalMb: Int = 0,
        val sampledAtEpochMs: Long = 0L
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var telemetryJob: Job? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var activeContainerName: String = "SnapVM Session"
    private var activeStatusText: String = "Running in SnapVM Studio"
    private val shuttingDown = AtomicBoolean(false)
    private val channelEnsured = AtomicBoolean(false)
    private val wakeLockMonitor = Any()

    private var prevCpuTotalJiffies: Long = 0L
    private var prevCpuIdleJiffies: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SESSION -> {
                triggerGracefulShutdownAsync(reason = "user_stop_action", startId = startId)
                return START_NOT_STICKY
            }
            ACTION_RELEASE_WAKELOCK -> {
                serviceScope.launch { releaseWakeLockSafely() }
                return START_NOT_STICKY
            }
            null -> {
                // Avoid resurrecting a stale notification after system process kill
                val gen = sessionGeneration.incrementAndGet()
                stopTelemetryLoop()
                stopForegroundCompat(removeNotification = true)
                cancelNotificationDirectly()
                serviceScope.launch {
                    releaseWakeLockSafely()
                    runSingleFlightNativeShutdown(gen)
                    runCatching { stopSelf(startId) }
                }
                return START_NOT_STICKY
            }
            else -> {
                val myGen = sessionGeneration.incrementAndGet()
                shuttingDown.set(false)
                val containerName = intent.getStringExtra(EXTRA_CONTAINER_NAME) ?: "SnapVM Session"
                val statusText = intent.getStringExtra(EXTRA_STATUS_TEXT) ?: "Running in SnapVM Studio"
                val acquireWake = intent.getBooleanExtra(EXTRA_HOLD_WAKELOCK, false)
                activeContainerName = containerName
                activeStatusText = statusText
                ensureChannel()
                // Never perform blocking /proc or smaps_rollup I/O on the main thread inside onStartCommand.
                val initialSnapshot = SessionTelemetry(
                    active = true,
                    containerName = containerName,
                    statusText = statusText,
                    sampledAtEpochMs = System.currentTimeMillis()
                )
                _telemetry.value = initialSnapshot
                startForegroundSpecialUse(buildNotification(initialSnapshot))
                serviceScope.launch {
                    if (acquireWake && !shuttingDown.get() && sessionGeneration.get() == myGen) {
                        acquireWakeLockSafely()
                    }
                    if (!shuttingDown.get() && sessionGeneration.get() == myGen) {
                        val liveSnap = sampleProcTelemetry(activeContainerName, activeStatusText, active = true)
                        if (sessionGeneration.get() == myGen && !shuttingDown.get()) {
                            _telemetry.value = liveSnap
                            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                            runCatching { nm?.notify(NOTIFICATION_ID, buildNotification(liveSnap)) }
                        }
                    }
                }
                startTelemetryLoop(myGen)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Never block main thread inside onTaskRemoved (zero ANR); dispatch graceful teardown off-thread.
        triggerGracefulShutdownAsync(reason = "task_removed")
        super.onTaskRemoved(rootIntent)
    }

    private fun triggerGracefulShutdownAsync(reason: String, startId: Int? = null) {
        val stopGen = sessionGeneration.incrementAndGet()
        if (!shuttingDown.compareAndSet(false, true)) {
            stopForegroundCompat(removeNotification = true)
            cancelNotificationDirectly()
            if (startId != null) {
                runCatching { stopSelf(startId) }
            }
            return
        }
        stopTelemetryLoop()
        stopForegroundCompat(removeNotification = true)
        cancelNotificationDirectly()
        val hooks = shutdownHooks.values.toList()
        serviceScope.launch {
            releaseWakeLockSafely()
            runCatching { WineProcessHibernator.resumeAll() }
            for (hook in hooks) {
                runCatching {
                    withTimeoutOrNull(3_000L) {
                        hook.invoke(reason)
                    }
                }
            }
            runSingleFlightNativeShutdown(stopGen)
            _telemetry.value = SessionTelemetry(active = false)
            cancelNotificationDirectly()
            if (startId != null) {
                runCatching { stopSelf(startId) }
            } else {
                runCatching { stopSelf() }
            }
        }
    }

    private fun runSingleFlightNativeShutdown(generation: Long) {
        if (lastCleanedGeneration.getAndSet(generation) == generation) return
        runCatching { SnapMemoryHygieneBridge.onSessionShutdown() }
        runCatching { com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.stopIfIdleWithTimeout(1_500L) }
    }

    private fun cancelNotificationDirectly() {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NOTIFICATION_ID)
        }
    }

    private fun startTelemetryLoop(expectedGeneration: Long) {
        telemetryJob?.cancel()
        telemetryJob = serviceScope.launch {
            while (!shuttingDown.get() && sessionGeneration.get() == expectedGeneration) {
                delay(2500L)
                if (shuttingDown.get() || sessionGeneration.get() != expectedGeneration) break
                val snap = sampleProcTelemetry(activeContainerName, activeStatusText, active = true)
                if (shuttingDown.get() || sessionGeneration.get() != expectedGeneration) break
                _telemetry.value = snap
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                runCatching { nm?.notify(NOTIFICATION_ID, buildNotification(snap)) }
            }
        }
    }

    private fun stopTelemetryLoop() {
        telemetryJob?.cancel()
        telemetryJob = null
    }

    private fun sampleProcTelemetry(
        containerName: String,
        statusText: String,
        active: Boolean
    ): SessionTelemetry {
        val cpuPct = readCpuUsagePercent()
        val (rssMb, pssMb) = readSelfProcessMemoryMb()
        val (availMb, totalMb) = readSystemMemInfoMb()
        return SessionTelemetry(
            active = active,
            containerName = containerName,
            statusText = statusText,
            cpuPercent = cpuPct,
            processRssMb = rssMb,
            processPssMb = pssMb,
            systemRamAvailableMb = availMb,
            systemRamTotalMb = totalMb,
            sampledAtEpochMs = System.currentTimeMillis()
        )
    }

    private fun readCpuUsagePercent(): Int {
        val statLine = runCatching {
            File("/proc/stat").bufferedReader().use { it.readLine() }
        }.getOrNull() ?: return 0
        val parsed = parseProcStatCpuLine(statLine) ?: return 0
        val (total, idle) = parsed
        val prevT = prevCpuTotalJiffies
        val prevI = prevCpuIdleJiffies
        prevCpuTotalJiffies = total
        prevCpuIdleJiffies = idle
        if (prevT <= 0L || total <= prevT) return 0
        val deltaTotal = total - prevT
        val deltaIdle = max(0L, idle - prevI)
        val busy = max(0L, deltaTotal - deltaIdle)
        return ((busy * 100.0) / deltaTotal.toDouble()).roundToInt().coerceIn(0, 100)
    }

    private fun acquireWakeLockSafely() {
        synchronized(wakeLockMonitor) {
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
    }

    private fun releaseWakeLockSafely() {
        synchronized(wakeLockMonitor) {
            runCatching {
                cpuWakeLock?.let { wl ->
                    if (wl.isHeld) wl.release()
                }
                cpuWakeLock = null
            }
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
        val gen = sessionGeneration.incrementAndGet()
        shuttingDown.set(true)
        stopTelemetryLoop()
        stopForegroundCompat(removeNotification = true)
        cancelNotificationDirectly()
        serviceScope.launch {
            releaseWakeLockSafely()
            runCatching { WineProcessHibernator.resumeAll() }
            runSingleFlightNativeShutdown(gen)
            _telemetry.value = SessionTelemetry(active = false)
            runCatching { stopSelf(startId) }
        }
    }

    override fun onDestroy() {
        val destroyGen = sessionGeneration.incrementAndGet()
        shuttingDown.set(true)
        stopTelemetryLoop()
        stopForegroundCompat(removeNotification = true)
        cancelNotificationDirectly()
        val wlSnapshot = synchronized(wakeLockMonitor) {
            val wl = cpuWakeLock
            cpuWakeLock = null
            wl
        }
        Thread({
            runCatching { if (wlSnapshot != null && wlSnapshot.isHeld) wlSnapshot.release() }
            runCatching { WineProcessHibernator.resumeAll() }
            runSingleFlightNativeShutdown(destroyGen)
        }, "snapvm-session-destroy").apply {
            isDaemon = true
            start()
        }
        serviceScope.cancel()
        _telemetry.value = SessionTelemetry(active = false)
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (!channelEnsured.compareAndSet(false, true)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Active SnapVM Sessions",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps running SnapVM Wine, Linux, and VM sessions active with live telemetry"
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(t: SessionTelemetry): Notification {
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

        val metricsSuffix = buildString {
            if (t.cpuPercent > 0 || t.processRssMb > 0) {
                append(" • CPU ${t.cpuPercent}% • RSS ${t.processRssMb} MB")
                if (t.processPssMb > 0) append(" (PSS ${t.processPssMb} MB)")
            }
            if (t.systemRamAvailableMb > 0) {
                append(" • Free ${t.systemRamAvailableMb} MB")
            }
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("SnapVM: ${t.containerName}")
            .setContentText("${t.statusText}$metricsSuffix")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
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

        private val sessionGeneration = AtomicLong(0L)
        private val lastCleanedGeneration = AtomicLong(-1L)

        fun currentGeneration(): Long = sessionGeneration.get()

        internal fun advanceGenerationForTest(): Long = sessionGeneration.incrementAndGet()

        internal fun tryMarkGenerationCleaned(generation: Long): Boolean =
            lastCleanedGeneration.getAndSet(generation) != generation

        private val _telemetry = MutableStateFlow(SessionTelemetry())
        val telemetry: StateFlow<SessionTelemetry> = _telemetry.asStateFlow()

        private val shutdownHooks = ConcurrentHashMap<String, (reason: String) -> Unit>()

        fun registerShutdownHook(id: String, callback: (reason: String) -> Unit) {
            shutdownHooks[id] = callback
        }

        fun unregisterShutdownHook(id: String) {
            shutdownHooks.remove(id)
        }

        internal fun invokeShutdownHooksForTest(reason: String) {
            shutdownHooks.values.toList().forEach { runCatching { it.invoke(reason) } }
        }

        internal fun parseProcStatCpuLine(line: String): Pair<Long, Long>? {
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size < 5 || parts[0] != "cpu") return null
            val vals = parts.drop(1).mapNotNull { it.toLongOrNull() }
            if (vals.size < 4) return null
            val total = vals.sum()
            val idle = vals[3] + (vals.getOrNull(4) ?: 0L)
            return total to idle
        }

        internal fun parseProcMemInfoMb(memInfoText: String): Pair<Int, Int> {
            var totalKb = 0L
            var availKb = 0L
            for (line in memInfoText.lineSequence()) {
                when {
                    line.startsWith("MemTotal:") -> {
                        totalKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: totalKb
                    }
                    line.startsWith("MemAvailable:") -> {
                        availKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: availKb
                    }
                }
            }
            return (availKb / 1024L).toInt() to (totalKb / 1024L).toInt()
        }

        internal fun parseSmapsRollupMb(rollupText: String): Pair<Int, Int> {
            var rssKb = 0L
            var pssKb = 0L
            for (line in rollupText.lineSequence()) {
                when {
                    line.startsWith("Rss:") -> {
                        rssKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: rssKb
                    }
                    line.startsWith("Pss:") -> {
                        pssKb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: pssKb
                    }
                }
            }
            return (rssKb / 1024L).toInt() to (pssKb / 1024L).toInt()
        }

        fun readSelfProcessMemoryMb(): Pair<Int, Int> {
            // Prefer O(1) /proc/self/status VmRSS over /proc/self/smaps_rollup so telemetry sampling
            // never contends on kernel mmap_lock across heavy Wine/QEMU virtual address spaces.
            val status = runCatching { File("/proc/${Process.myPid()}/status").readText() }.getOrNull()
            if (!status.isNullOrBlank()) {
                for (line in status.lineSequence()) {
                    if (line.startsWith("VmRSS:")) {
                        val kb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L
                        return (kb / 1024L).toInt() to 0
                    }
                }
            }
            return 0 to 0
        }

        fun readSystemMemInfoMb(): Pair<Int, Int> {
            val text = runCatching { File("/proc/meminfo").readText() }.getOrNull() ?: return 0 to 0
            return parseProcMemInfoMb(text)
        }

        fun start(
            context: Context,
            containerName: String,
            statusText: String = "Desktop active",
            holdCpuWakeLock: Boolean = false
        ) {
            val appCtx = context.applicationContext
            runCatching {
                val intent = Intent(appCtx, SnapVmSessionService::class.java).apply {
                    action = ACTION_START_SESSION
                    putExtra(EXTRA_CONTAINER_NAME, containerName)
                    putExtra(EXTRA_STATUS_TEXT, statusText)
                    putExtra(EXTRA_HOLD_WAKELOCK, holdCpuWakeLock)
                }
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }

        fun startProvisioningJob(context: Context, label: String, statusText: String = "Provisioning Linux packages...") {
            start(context, containerName = label, statusText = statusText, holdCpuWakeLock = true)
        }

        fun releaseProvisioningWakeLock(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                val intent = Intent(appCtx, SnapVmSessionService::class.java).apply {
                    action = ACTION_RELEASE_WAKELOCK
                }
                appCtx.startService(intent)
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                val intent = Intent(appCtx, SnapVmSessionService::class.java).apply {
                    action = ACTION_STOP_SESSION
                }
                appCtx.startService(intent)
            }
        }
    }
}
