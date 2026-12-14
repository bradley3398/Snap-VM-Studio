package com.ruralerides.snapvm.engine

import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Zero-CPU instant app hibernation for minimized or inactive-workspace Windows processes.
 *
 * Uses `SIGSTOP` / `SIGCONT` exclusively on safe user application PIDs while strictly
 * refusing to freeze `wineserver`, audio drivers, system daemons, or active installers.
 * Every frozen PID is registered with [SnapVmCrashShield] so crashes or shutdowns always thaw cleanly.
 */
object WineProcessHibernator {

    data class HibernatedProcessRecord(
        val pid: Int,
        val processName: String,
        val containerId: Int,
        val workspaceIndex: Int,
        val frozenAtMs: Long = System.currentTimeMillis()
    )

    private val PROTECTED_PROCESS_TOKENS = setOf(
        "wineserver",
        "services.exe",
        "winedevice.exe",
        "plugplay.exe",
        "svchost.exe",
        "rpcss.exe",
        "explorer.exe",
        "msiexec.exe",
        "setup.exe",
        "install",
        "wineboot.exe",
        "winepulse",
        "winealsa",
        "pulseaudio",
        "xserver"
    )

    private val hibernatedByPid = ConcurrentHashMap<Int, HibernatedProcessRecord>()
    private val _hibernatedProcesses = MutableStateFlow<List<HibernatedProcessRecord>>(emptyList())
    val hibernatedProcesses: StateFlow<List<HibernatedProcessRecord>> = _hibernatedProcesses.asStateFlow()

    fun isProtectedProcessName(processName: String): Boolean {
        val lower = processName.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return true
        return PROTECTED_PROCESS_TOKENS.any { token -> lower.contains(token) }
    }

    fun isPidHibernated(pid: Int): Boolean = hibernatedByPid.containsKey(pid)

    fun hibernateProcess(
        pid: Int,
        processName: String,
        containerId: Int,
        workspaceIndex: Int = 0,
        signalSender: (Int, Int) -> Unit = { p, sig -> Os.kill(p, sig) }
    ): Boolean {
        if (pid <= 1) return false
        if (isProtectedProcessName(processName)) return false
        if (hibernatedByPid.containsKey(pid)) return true

        val sent = runCatching {
            signalSender(pid, OsConstants.SIGSTOP)
            true
        }.getOrDefault(false)

        if (sent) {
            SnapVmCrashShield.registerHibernatedPid(pid)
            hibernatedByPid[pid] = HibernatedProcessRecord(
                pid = pid,
                processName = processName,
                containerId = containerId,
                workspaceIndex = workspaceIndex
            )
            publishState()
        }
        return sent
    }

    fun resumeProcess(
        pid: Int,
        signalSender: (Int, Int) -> Unit = { p, sig -> Os.kill(p, sig) }
    ): Boolean {
        if (pid <= 1) return false
        val sent = runCatching {
            signalSender(pid, OsConstants.SIGCONT)
            true
        }.getOrDefault(false)
        SnapVmCrashShield.unregisterHibernatedPid(pid)
        hibernatedByPid.remove(pid)
        publishState()
        return sent
    }

    fun resumeWorkspace(
        containerId: Int,
        workspaceIndex: Int,
        signalSender: (Int, Int) -> Unit = { p, sig -> Os.kill(p, sig) }
    ): Int {
        var count = 0
        hibernatedByPid.values
            .filter { it.containerId == containerId && it.workspaceIndex == workspaceIndex }
            .forEach { rec ->
                if (resumeProcess(rec.pid, signalSender)) count++
            }
        return count
    }

    fun resumeAllForContainer(
        containerId: Int,
        signalSender: (Int, Int) -> Unit = { p, sig -> Os.kill(p, sig) }
    ): Int {
        var count = 0
        hibernatedByPid.values
            .filter { it.containerId == containerId }
            .forEach { rec ->
                if (resumeProcess(rec.pid, signalSender)) count++
            }
        return count
    }

    fun resumeAll(signalSender: (Int, Int) -> Unit = { p, sig -> Os.kill(p, sig) }): Int {
        var count = 0
        hibernatedByPid.keys.toList().forEach { pid ->
            if (resumeProcess(pid, signalSender)) count++
        }
        return count
    }

    /**
     * Scans `/proc` for active Wine guest app processes owned by our UID so Smart Assistant
     * and Workspace Switcher can inspect or safely hibernate/thaw them.
     */
    fun scanLiveWineGuestProcesses(): List<LiveWineProcessInfo> {
        val myUid = runCatching { Os.getuid() }.getOrDefault(-1)
        val procRoot = File("/proc")
        if (!procRoot.isDirectory) return emptyList()
        val out = mutableListOf<LiveWineProcessInfo>()
        procRoot.listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            val cmdline = runCatching {
                File(dir, "cmdline").readBytes()
                    .toString(Charsets.UTF_8)
                    .replace('\u0000', ' ')
                    .trim()
            }.getOrNull().orEmpty()
            if (cmdline.isEmpty()) return@forEach
            val lower = cmdline.lowercase(Locale.ROOT)
            val isWineRelated = lower.contains(".exe") ||
                lower.contains("wineserver") ||
                lower.contains("box64") ||
                lower.contains("/bin/wine")
            if (!isWineRelated) return@forEach

            val statusText = runCatching { File(dir, "status").readText() }.getOrDefault("")
            if (myUid >= 0) {
                val uidLine = statusText.lineSequence().firstOrNull { it.startsWith("Uid:") }
                val procUid = uidLine?.split(Regex("\\s+"))?.getOrNull(1)?.toIntOrNull()
                if (procUid != null && procUid != myUid) return@forEach
            }
            val rssKb = statusText.lineSequence()
                .firstOrNull { it.startsWith("VmRSS:") }
                ?.let { Regex("\\d+").find(it)?.value?.toLongOrNull() }
                ?: 0L
            val threads = statusText.lineSequence()
                .firstOrNull { it.startsWith("Threads:") }
                ?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() }
                ?: 1
            val stateChar = statusText.lineSequence()
                .firstOrNull { it.startsWith("State:") }
                ?.substringAfter("State:")
                ?.trim()
                ?.firstOrNull()
                ?: '?'

            val exeName = cmdline.split(' ')
                .firstOrNull { it.endsWith(".exe", ignoreCase = true) }
                ?.replace('\\', '/')
                ?.substringAfterLast('/')
                ?: cmdline.substringBefore(' ').substringAfterLast('/')

            out += LiveWineProcessInfo(
                pid = pid,
                name = exeName.ifBlank { "pid-$pid" },
                cmdline = cmdline.take(180),
                rssMb = rssKb / 1024L,
                threads = threads,
                isHibernated = stateChar == 'T' || hibernatedByPid.containsKey(pid),
                isZombie = stateChar == 'Z',
                isProtected = isProtectedProcessName(exeName) || isProtectedProcessName(cmdline)
            )
        }
        return out.sortedByDescending { it.rssMb }
    }

    data class LiveWineProcessInfo(
        val pid: Int,
        val name: String,
        val cmdline: String,
        val rssMb: Long,
        val threads: Int,
        val isHibernated: Boolean,
        val isZombie: Boolean,
        val isProtected: Boolean
    )

    private fun publishState() {
        _hibernatedProcesses.value = hibernatedByPid.values.sortedByDescending { it.frozenAtMs }
    }
}
