package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Boot-Loop Safe Mode Guard & Deterministic Session Process Watchdog.
 *
 * - Tracks consecutive rapid crashes per container (`containerId`) and at app level (`"app"`).
 * - After 2 consecutive crashes within [CRASH_WINDOW_MS], automatically engages Safe Mode:
 *   forces software `llvmpipe` rendering, resets custom env overrides, and surfaces a
 *   non-blocking recovery banner until the user exits Safe Mode or achieves a stable launch.
 * - Tracks active child processes and loopback ports across Wine, QEMU, SnapLinux, and
 *   SnapShell so Stop / Panic Cleanup deterministically reaps the full process tree on `Dispatchers.IO`.
 */
object BootLoopSafeModeGuard {

    const val CRASH_THRESHOLD = 2
    const val CRASH_WINDOW_MS = 5 * 60 * 1000L // 5 minutes
    private const val STATE_DIR = "safe_mode_guard"

    data class SafeModeState(
        val scopeKey: String,
        val consecutiveCrashes: Int,
        val lastCrashTimestampMs: Long,
        val lastCrashReason: String,
        val safeModeActive: Boolean
    )

    fun stateFile(filesDir: File, scopeKey: String): File {
        val safeName = scopeKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val dir = File(filesDir, STATE_DIR).apply { mkdirs() }
        return File(dir, "$safeName.state")
    }

    fun readState(filesDir: File, scopeKey: String): SafeModeState {
        val f = stateFile(filesDir, scopeKey)
        if (!f.isFile) {
            return SafeModeState(scopeKey, 0, 0L, "", false)
        }
        val map = runCatching {
            f.readLines().mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx > 0) line.substring(0, idx) to line.substring(idx + 1) else null
            }.toMap()
        }.getOrDefault(emptyMap())
        val count = map["crashes"]?.toIntOrNull() ?: 0
        val ts = map["lastCrashMs"]?.toLongOrNull() ?: 0L
        val reason = map["reason"].orEmpty()
        val active = map["safeMode"]?.toBooleanStrictOrNull() ?: (count >= CRASH_THRESHOLD)
        return SafeModeState(scopeKey, count, ts, reason, active)
    }

    fun recordCrash(
        filesDir: File,
        scopeKey: String,
        reason: String,
        nowMs: Long = System.currentTimeMillis()
    ): SafeModeState {
        val prev = readState(filesDir, scopeKey)
        val withinWindow = prev.lastCrashTimestampMs > 0L && (nowMs - prev.lastCrashTimestampMs) <= CRASH_WINDOW_MS
        val newCount = if (withinWindow) prev.consecutiveCrashes + 1 else 1
        val active = newCount >= CRASH_THRESHOLD
        val next = SafeModeState(
            scopeKey = scopeKey,
            consecutiveCrashes = newCount,
            lastCrashTimestampMs = nowMs,
            lastCrashReason = reason.take(240).replace('\n', ' '),
            safeModeActive = active
        )
        persist(filesDir, next)
        return next
    }

    fun recordHealthyBoot(filesDir: File, scopeKey: String): SafeModeState {
        val clean = SafeModeState(scopeKey, 0, 0L, "", false)
        persist(filesDir, clean)
        return clean
    }

    fun clearSafeMode(filesDir: File, scopeKey: String): SafeModeState =
        recordHealthyBoot(filesDir, scopeKey)

    /**
     * Applies Safe Mode environment overrides to a Wine / SnapLinux launch map:
     * forces llvmpipe software rendering, disables GPU Vulkan ICD overrides, and strips
     * risky user-injected overrides that could cause repeated boot crashes.
     */
    fun applySafeModeEnvironment(env: MutableMap<String, String>) {
        env["SNAPVM_SAFE_MODE"] = "1"
        env["GALLIUM_DRIVER"] = "llvmpipe"
        env["LIBGL_ALWAYS_SOFTWARE"] = "1"
        env["VK_ICD_FILENAMES"] = "/dev/null"
        env["PROTON_USE_WINED3D"] = "1"
        env.remove("MESA_LOADER_DRIVER_OVERRIDE")
        env.remove("TU_DEBUG")
        env.remove("SNAPVM_CUSTOM_USER_ENV")
    }

    private fun persist(filesDir: File, state: SafeModeState) {
        runCatching {
            val f = stateFile(filesDir, state.scopeKey)
            f.parentFile?.mkdirs()
            f.writeText(
                buildString {
                    appendLine("crashes=${state.consecutiveCrashes}")
                    appendLine("lastCrashMs=${state.lastCrashTimestampMs}")
                    appendLine("safeMode=${state.safeModeActive}")
                    appendLine("reason=${state.lastCrashReason}")
                }
            )
        }
    }
}

/**
 * Deterministic Session Process Watchdog.
 * Tracks active child processes and bound loopback ports across Wine, QEMU, SnapLinux,
 * and SnapShell so Panic Stop or app shutdown leaves zero orphan processes or stale locks.
 */
object SessionProcessWatchdog {

    enum class EngineDomain { WINE, QEMU, SNAPLINUX, SNAPSHELL, SNAPAI, SNAPAPI }

    data class TrackedProcess(
        val id: String,
        val domain: EngineDomain,
        val label: String,
        val process: Process,
        val startedAtMs: Long = System.currentTimeMillis(),
        val loopbackPorts: List<Int> = emptyList()
    )

    private val activeProcesses = ConcurrentHashMap<String, TrackedProcess>()

    fun register(
        id: String,
        domain: EngineDomain,
        label: String,
        process: Process,
        loopbackPorts: List<Int> = emptyList()
    ) {
        activeProcesses[id] = TrackedProcess(
            id = id,
            domain = domain,
            label = label,
            process = process,
            loopbackPorts = loopbackPorts
        )
    }

    fun unregister(id: String) {
        activeProcesses.remove(id)
    }

    fun activeSnapshot(): List<TrackedProcess> {
        val dead = mutableListOf<String>()
        val alive = mutableListOf<TrackedProcess>()
        activeProcesses.forEach { (id, entry) ->
            if (runCatching { entry.process.isAlive }.getOrDefault(false)) {
                alive += entry
            } else {
                dead += id
            }
        }
        dead.forEach { activeProcesses.remove(it) }
        return alive
    }

    suspend fun stopDomain(domain: EngineDomain): Int = withContext(Dispatchers.IO) {
        var stopped = 0
        val targets = activeProcesses.values.filter { it.domain == domain }
        targets.forEach { entry ->
            terminateProcessQuietly(entry.process)
            activeProcesses.remove(entry.id)
            stopped++
        }
        stopped
    }

    suspend fun panicStopAll(context: Context): Int = withContext(Dispatchers.IO) {
        var stopped = 0
        activeProcesses.keys.toList().forEach { key ->
            val entry = activeProcesses.remove(key) ?: return@forEach
            terminateProcessQuietly(entry.process)
            stopped++
        }
        // Clean stale download/container lock files inside filesDir
        cleanupStaleLockFiles(context.filesDir)
        stopped
    }

    fun cleanupStaleLockFiles(filesDir: File, maxAgeMs: Long = 10 * 60 * 1000L): Int {
        var removed = 0
        val now = System.currentTimeMillis()
        val lockDirs = listOf(
            File(filesDir, "locks"),
            File(filesDir, "downloads"),
            File(filesDir, "tmp")
        )
        lockDirs.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            dir.listFiles()?.forEach { f ->
                if (f.isFile && (f.name.endsWith(".lock") || f.name.endsWith(".part") || f.name.endsWith(".tmp"))) {
                    if (now - f.lastModified() >= maxAgeMs || f.name.endsWith(".lock")) {
                        if (runCatching { f.delete() }.getOrDefault(false)) {
                            removed++
                        }
                    }
                }
            }
        }
        return removed
    }

    private fun terminateProcessQuietly(process: Process) {
        runCatching {
            if (process.isAlive) {
                process.destroy()
                process.waitFor(400, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
            if (process.isAlive) {
                process.destroyForcibly()
            }
        }
    }
}
