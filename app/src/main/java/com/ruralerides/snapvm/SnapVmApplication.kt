package com.ruralerides.snapvm

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Global Application entry point for SnapVM Studio.
 * Installs an uncaught-exception recorder so any unexpected crash writes a full diagnostic
 * report to private storage (`filesDir/last_crash_report.txt`) for instant recovery on next launch.
 */
class SnapVmApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        runCatching { com.ruralerides.snapvm.engine.SnapVmCrashShield.install(this) }
        runCatching { com.ruralerides.snapvm.engine.SnappyCloudClient.attachContext(this) }
        runCatching { com.ruralerides.snapvm.engine.WineAudioBridgeServer.registerAudioRouteCallback(this) }
        runCatching { com.ruralerides.snapvm.engine.SnapResourceFocusEngine.installScreenOffLifecycleGuard(this) }
        runCatching { com.ruralerides.snapvm.engine.SnapExternalDisplayManager.install(this) }
        // Startup Orphan Scrubber: clear stale .part files, zero-byte downloads, and expired locks off main thread
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
            .launch {
                runCatching {
                    com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine.scrubStartupOrphans(
                        filesDir = filesDir,
                        cacheDir = cacheDir
                    )
                    com.ruralerides.snapvm.engine.WineV2SharpnessAndStorageEngine.cleanupDeadWineSockets(filesDir)
                }
            }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        runCatching { com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge.onTrimMemory(level) }
        runCatching {
            com.ruralerides.snapvm.engine.SnapResourceFocusEngine.onHostTrimMemoryOrSample(
                context = this,
                trimMemoryLevel = level
            )
        }
    }
}

object CrashRecoveryStore {
    private const val TAG = "SnapVmCrashGuard"
    private const val CRASH_FILE_NAME = "last_crash_report.txt"

    @Volatile
    private var handlerInstalled = false

    fun crashFile(context: Context): File = File(context.applicationContext.filesDir, CRASH_FILE_NAME)

    fun installGlobalCrashHandler(context: Context) {
        if (handlerInstalled) return
        handlerInstalled = true
        val appCtx = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val report = formatCrashReport(thread, throwable)
                Log.e(TAG, report)
                crashFile(appCtx).writeText(report)
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun peekLastCrashReport(context: Context): String? = runCatching {
        val f = crashFile(context)
        if (f.exists() && f.length() > 0L) f.readText().take(8192) else null
    }.getOrNull()

    fun clearLastCrashReport(context: Context) {
        runCatching {
            val f = crashFile(context)
            if (f.exists()) f.delete()
        }
    }

    internal fun formatCrashReport(thread: Thread, throwable: Throwable): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date())
        return buildString {
            appendLine("SnapVM Studio Crash Recovery Report")
            appendLine("Timestamp: $ts")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Thread: ${thread.name} (id=${thread.id})")
            appendLine("Exception: ${throwable.javaClass.name}: ${throwable.message.orEmpty()}")
            appendLine("---")
            append(sw.toString().take(6000))
        }
    }
}
