package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.Build
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.ruralerides.snapvm.BuildConfig
import com.ruralerides.snapvm.CrashRecoveryStore
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Global Android Crash Shield for SnapVM Studio.
 *
 * - Captures uncaught exceptions into sanitized `<filesDir>/crash_reports/` files atomically.
 * - Unfreezes any `SIGSTOP`-hibernated Wine child PIDs before process exit so orphaned tasks
 *   never deadlock the prefix on next launch.
 * - Releases stale Wine / X11 loopback sockets and invokes registered emergency cleanup hooks.
 * - Exports sanitized bug report `.zip` bundles containing crash reports, recent Wine logs,
 *   and build signing token metadata.
 */
object SnapVmCrashShield {

    private const val TAG = "SnapVmCrashShield"
    private const val CRASH_REPORTS_DIR = "crash_reports"
    private const val MAX_REPORTS_RETAINED = 10

    @Volatile
    private var installed = false

    private val hibernatedPids = ConcurrentHashMap.newKeySet<Int>()
    private val emergencyHooks = CopyOnWriteArrayList<() -> Unit>()

    fun crashReportsDir(filesDir: File): File =
        File(filesDir, CRASH_REPORTS_DIR).apply { mkdirs() }

    fun registerHibernatedPid(pid: Int) {
        if (pid > 1) hibernatedPids.add(pid)
    }

    fun unregisterHibernatedPid(pid: Int) {
        hibernatedPids.remove(pid)
    }

    fun registerEmergencyCleanupHook(hook: () -> Unit) {
        emergencyHooks.add(hook)
    }

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                unfreezeAllHibernatedPids()
                emergencyHooks.forEach { hook -> runCatching { hook() } }
                cleanupStaleSockets(appCtx.filesDir)
                val report = formatSanitizedCrashReport(thread, throwable)
                Log.e(TAG, report)
                writeCrashReportAtomically(appCtx.filesDir, report)
                ContainerLockManager.atomicWriteText(CrashRecoveryStore.crashFile(appCtx), report)
            } catch (t: Throwable) {
                Log.e(TAG, "CrashShield cleanup failed: ${t.message}")
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun unfreezeAllHibernatedPids(): Int {
        var resumed = 0
        val snapshot = hibernatedPids.toList()
        snapshot.forEach { pid ->
            runCatching {
                Os.kill(pid, OsConstants.SIGCONT)
                resumed++
            }
            hibernatedPids.remove(pid)
        }
        return resumed
    }

    fun cleanupStaleSockets(filesDir: File) {
        runCatching {
            val tmpDir = File(filesDir, "tmp")
            if (tmpDir.isDirectory) {
                tmpDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith("server-") || f.name.startsWith(".X11") || f.name.startsWith(".wine-")) {
                        runCatching { f.deleteRecursively() }
                    }
                }
            }
        }
    }

    fun writeCrashReportAtomically(filesDir: File, reportText: String): File {
        val dir = crashReportsDir(filesDir)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(dir, "crash_$stamp.txt")
        ContainerLockManager.atomicWriteText(outFile, reportText)
        val existing = dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        existing.drop(MAX_REPORTS_RETAINED).forEach { stale -> runCatching { stale.delete() } }
        return outFile
    }

    fun listCrashReports(filesDir: File): List<File> {
        val dir = File(filesDir, CRASH_REPORTS_DIR)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }

    fun formatSanitizedCrashReport(thread: Thread, throwable: Throwable): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date())
        val rawTrace = sw.toString().take(8000)
        val sanitized = sanitizeSensitiveTokens(rawTrace)
        return buildString {
            appendLine("SnapVM Studio Crash Shield Report")
            appendLine("Timestamp: $ts")
            appendLine("Version: ${BuildConfig.VERSION_NAME} (code=${BuildConfig.VERSION_CODE}, token=${BuildConfig.SIGNING_TOKEN_SHORT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Thread: ${thread.name} (id=${thread.id})")
            appendLine("Exception: ${throwable.javaClass.name}: ${sanitizeSensitiveTokens(throwable.message.orEmpty())}")
            appendLine("---")
            append(sanitized)
        }
    }

    fun sanitizeSensitiveTokens(input: String): String {
        return input
            .replace(Regex("(?i)(api[_-]?key|token|password|secret|authorization)\\s*[:=]\\s*\\S+"), "$1=[REDACTED]")
            .replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "[EMAIL_REDACTED]")
    }

    /**
     * Packages sanitized crash reports, recent Wine logs, and container metadata into a shareable `.zip`.
     */
    fun exportSanitizedBugReportZip(
        filesDir: File,
        recentWineLogs: List<String>,
        diagnosticsSummary: String
    ): File {
        val exportDir = File(filesDir, "bug_reports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val zipFile = File(exportDir, "snapvm_bug_report_$stamp.zip")
        val tmpZip = File(exportDir, ".snapvm_bug_report_$stamp.zip.tmp")

        ZipOutputStream(FileOutputStream(tmpZip)).use { zos ->
            zos.putNextEntry(ZipEntry("summary.txt"))
            val summaryPayload = buildString {
                appendLine("SnapVM Studio Sanitized Bug Report")
                appendLine("Generated: $stamp")
                appendLine("Signing Token: ${BuildConfig.SIGNING_TOKEN_SHORT}")
                appendLine("VersionCode: ${BuildConfig.VERSION_CODE}")
                appendLine("---")
                appendLine(sanitizeSensitiveTokens(diagnosticsSummary))
            }
            zos.write(summaryPayload.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("wine_console_tail.log"))
            val logPayload = recentWineLogs.takeLast(300)
                .joinToString("\n") { sanitizeSensitiveTokens(it) }
            zos.write(logPayload.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            listCrashReports(filesDir).take(5).forEach { report ->
                runCatching {
                    zos.putNextEntry(ZipEntry("crash_reports/${report.name}"))
                    zos.write(sanitizeSensitiveTokens(report.readText()).toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
            }
        }
        ContainerLockManager.atomicCopy(tmpZip, zipFile)
        runCatching { tmpZip.delete() }
        return zipFile
    }
}
