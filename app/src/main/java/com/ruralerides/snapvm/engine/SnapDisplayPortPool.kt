package com.ruralerides.snapvm.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap

/**
 * Strictly disjoint, thread-safe display & port pool allocator isolating:
 * - **Wine / Proton X11 Pool:** Displays `:1`..`:9` (TCP `127.0.0.1:6001`..`6009`, private socket dir `cacheDir/wine_x11/<prefix_id>`)
 * - **SnapLinux X11 Pool:** Displays `:10`..`:19` (TCP `127.0.0.1:6010`..`6019`, private socket dir `cacheDir/linux_x11/<container_id>`)
 * - **QEMU VM VNC Pool:** VNC ports `5900`..`5909` (zero dependency on `WinlatorXServer`)
 *
 * Also tracks active live sessions for the Unified Multi-Session Switcher strip so users can
 * jump seamlessly between live QEMU, Wine, and SnapLinux viewers without tearing down another engine.
 */
object SnapDisplayPortPool {

    const val WINE_DISPLAY_MIN = 1
    const val WINE_DISPLAY_MAX = 9

    const val LINUX_DISPLAY_MIN = 10
    const val LINUX_DISPLAY_MAX = 19

    const val QEMU_VNC_PORT_MIN = 5900
    const val QEMU_VNC_PORT_MAX = 5909

    const val X11_TCP_BASE = 6000

    enum class EngineKind(val label: String) {
        QEMU("QEMU VM"),
        WINE("Wine / Proton"),
        LINUX("SnapLinux")
    }

    data class DisplayLease(
        val engine: EngineKind,
        val ownerId: String,
        val displayNumber: Int,
        val tcpPort: Int,
        val privateSocketTmpDir: File?,
        val acquiredAtMs: Long = System.currentTimeMillis()
    ) {
        val displayEnvTcp: String
            get() = if (engine == EngineKind.QEMU) "127.0.0.1:${tcpPort - QEMU_VNC_PORT_MIN}" else "127.0.0.1:$displayNumber"

        val displayEnvUnix: String
            get() = if (engine == EngineKind.QEMU) ":${tcpPort - QEMU_VNC_PORT_MIN}" else ":$displayNumber"

        val abstractSocketName: String
            get() = "/tmp/.X11-unix/X$displayNumber"

        val badgeLabel: String
            get() = when (engine) {
                EngineKind.QEMU -> "VNC :${tcpPort - QEMU_VNC_PORT_MIN} ($tcpPort)"
                EngineKind.WINE, EngineKind.LINUX -> "X11 :$displayNumber ($tcpPort)"
            }
    }

    data class ActiveSessionEntry(
        val sessionKey: String,
        val engine: EngineKind,
        val ownerId: String,
        val title: String,
        val endpointLabel: String,
        val startedAtMs: Long = System.currentTimeMillis(),
        val isHeadlessBackground: Boolean = false
    )

    private val lock = Any()
    private val activeWineLeases = ConcurrentHashMap<String, DisplayLease>()
    private val activeLinuxLeases = ConcurrentHashMap<String, DisplayLease>()
    private val activeQemuLeases = ConcurrentHashMap<String, DisplayLease>()
    private val activeSessionsMap = ConcurrentHashMap<String, ActiveSessionEntry>()

    private val _activeSessions = MutableStateFlow<List<ActiveSessionEntry>>(emptyList())
    val activeSessions: StateFlow<List<ActiveSessionEntry>> = _activeSessions.asStateFlow()

    /**
     * Optional override hook for unit tests to simulate busy ports without real OS binds.
     */
    @Volatile
    internal var portAvailabilityProbe: (Int) -> Boolean = { port -> isLoopbackTcpPortFree(port) }

    fun isLoopbackTcpPortFree(port: Int): Boolean {
        if (port !in 1..65535) return false
        return runCatching {
            ServerSocket().use { srv ->
                srv.reuseAddress = true
                srv.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 1)
                true
            }
        }.getOrDefault(false)
    }

    fun wineSocketDir(cacheDir: File, prefixId: String): File {
        val safe = sanitizeOwnerId(prefixId)
        return File(cacheDir, "wine_x11/$safe").apply {
            mkdirs()
            File(this, ".X11-unix").mkdirs()
        }
    }

    fun linuxSocketDir(cacheDir: File, containerId: String): File {
        val safe = sanitizeOwnerId(containerId)
        return File(cacheDir, "linux_x11/$safe").apply {
            mkdirs()
            File(this, ".X11-unix").mkdirs()
        }
    }

    /**
     * Leases the next free Wine / Proton display in `:1`..`:9` (TCP `6001`..`6009`).
     * Reuses the existing lease if [prefixId] already holds one and [preferredDisplay] matches
     * or is null. Skips displays in `TIME_WAIT` or bound by another process.
     */
    fun acquireWineDisplay(
        cacheDir: File,
        prefixId: String,
        preferredDisplay: Int? = null,
        probePorts: Boolean = true
    ): DisplayLease? = synchronized(lock) {
        val safeId = sanitizeOwnerId(prefixId)
        val existing = activeWineLeases[safeId]
        if (existing != null && (preferredDisplay == null || existing.displayNumber == preferredDisplay)) {
            return@synchronized existing
        }
        val candidates = buildCandidateOrder(WINE_DISPLAY_MIN, WINE_DISPLAY_MAX, preferredDisplay)
        val used = activeWineLeases.values.map { it.displayNumber }.toSet()
        for (disp in candidates) {
            if (disp in used) continue
            val port = X11_TCP_BASE + disp
            if (probePorts && !portAvailabilityProbe(port)) continue
            val socketDir = wineSocketDir(cacheDir, safeId)
            runCatching { WinlatorXServer.cleanupStaleX11SocketsAndLocks(disp, listOf(socketDir)) }
            val lease = DisplayLease(
                engine = EngineKind.WINE,
                ownerId = safeId,
                displayNumber = disp,
                tcpPort = port,
                privateSocketTmpDir = socketDir
            )
            activeWineLeases[safeId] = lease
            return@synchronized lease
        }
        null
    }

    /**
     * Leases the next free SnapLinux display in `:10`..`:19` (TCP `6010`..`6019`).
     */
    fun acquireLinuxDisplay(
        cacheDir: File,
        containerId: String,
        preferredDisplay: Int? = null,
        probePorts: Boolean = true
    ): DisplayLease? = synchronized(lock) {
        val safeId = sanitizeOwnerId(containerId)
        val existing = activeLinuxLeases[safeId]
        if (existing != null && (preferredDisplay == null || existing.displayNumber == preferredDisplay)) {
            return@synchronized existing
        }
        val candidates = buildCandidateOrder(LINUX_DISPLAY_MIN, LINUX_DISPLAY_MAX, preferredDisplay)
        val used = activeLinuxLeases.values.map { it.displayNumber }.toSet()
        for (disp in candidates) {
            if (disp in used) continue
            val port = X11_TCP_BASE + disp
            if (probePorts && !portAvailabilityProbe(port)) continue
            val socketDir = linuxSocketDir(cacheDir, safeId)
            runCatching { WinlatorXServer.cleanupStaleX11SocketsAndLocks(disp, listOf(socketDir)) }
            val lease = DisplayLease(
                engine = EngineKind.LINUX,
                ownerId = safeId,
                displayNumber = disp,
                tcpPort = port,
                privateSocketTmpDir = socketDir
            )
            activeLinuxLeases[safeId] = lease
            return@synchronized lease
        }
        null
    }

    /**
     * Leases the next free QEMU VNC port in `5900`..`5909` (isolated from `WinlatorXServer`).
     */
    fun acquireQemuVncPort(
        vmId: String,
        preferredPort: Int? = null,
        probePorts: Boolean = true
    ): DisplayLease? = synchronized(lock) {
        val safeId = sanitizeOwnerId(vmId)
        val existing = activeQemuLeases[safeId]
        if (existing != null && (preferredPort == null || existing.tcpPort == preferredPort)) {
            return@synchronized existing
        }
        val candidates = buildCandidateOrder(QEMU_VNC_PORT_MIN, QEMU_VNC_PORT_MAX, preferredPort)
        val used = activeQemuLeases.values.map { it.tcpPort }.toSet()
        for (port in candidates) {
            if (port in used) continue
            if (probePorts && !portAvailabilityProbe(port)) continue
            val lease = DisplayLease(
                engine = EngineKind.QEMU,
                ownerId = safeId,
                displayNumber = port - QEMU_VNC_PORT_MIN,
                tcpPort = port,
                privateSocketTmpDir = null
            )
            activeQemuLeases[safeId] = lease
            return@synchronized lease
        }
        null
    }

    fun releaseWineDisplay(prefixId: String) = synchronized(lock) {
        val safeId = sanitizeOwnerId(prefixId)
        activeWineLeases.remove(safeId)
        activeSessionsMap.remove(sessionKey(EngineKind.WINE, safeId))
        publishSessionsLocked()
    }

    fun releaseLinuxDisplay(containerId: String) = synchronized(lock) {
        val safeId = sanitizeOwnerId(containerId)
        activeLinuxLeases.remove(safeId)
        activeSessionsMap.remove(sessionKey(EngineKind.LINUX, safeId))
        publishSessionsLocked()
    }

    fun releaseQemuVncPort(vmId: String) = synchronized(lock) {
        val safeId = sanitizeOwnerId(vmId)
        activeQemuLeases.remove(safeId)
        activeSessionsMap.remove(sessionKey(EngineKind.QEMU, safeId))
        publishSessionsLocked()
    }

    fun currentWineLease(prefixId: String): DisplayLease? =
        activeWineLeases[sanitizeOwnerId(prefixId)]

    fun currentLinuxLease(containerId: String): DisplayLease? =
        activeLinuxLeases[sanitizeOwnerId(containerId)]

    fun currentQemuLease(vmId: String): DisplayLease? =
        activeQemuLeases[sanitizeOwnerId(vmId)]

    fun advanceWineDisplay(cacheDir: File, prefixId: String): DisplayLease? = synchronized(lock) {
        val safeId = sanitizeOwnerId(prefixId)
        val prev = activeWineLeases.remove(safeId)?.displayNumber
        val nextPreferred = if (prev == null || prev >= WINE_DISPLAY_MAX) WINE_DISPLAY_MIN else prev + 1
        acquireWineDisplay(cacheDir, safeId, preferredDisplay = nextPreferred, probePorts = true)
    }

    fun advanceLinuxDisplay(cacheDir: File, containerId: String): DisplayLease? = synchronized(lock) {
        val safeId = sanitizeOwnerId(containerId)
        val prev = activeLinuxLeases.remove(safeId)?.displayNumber
        val nextPreferred = if (prev == null || prev >= LINUX_DISPLAY_MAX) LINUX_DISPLAY_MIN else prev + 1
        acquireLinuxDisplay(cacheDir, safeId, preferredDisplay = nextPreferred, probePorts = true)
    }

    fun registerActiveSession(
        engine: EngineKind,
        ownerId: String,
        title: String,
        endpointLabel: String,
        isHeadlessBackground: Boolean = false
    ) = synchronized(lock) {
        val safeId = sanitizeOwnerId(ownerId)
        val key = sessionKey(engine, safeId)
        activeSessionsMap[key] = ActiveSessionEntry(
            sessionKey = key,
            engine = engine,
            ownerId = safeId,
            title = title,
            endpointLabel = endpointLabel,
            isHeadlessBackground = isHeadlessBackground
        )
        publishSessionsLocked()
    }

    fun unregisterActiveSession(engine: EngineKind, ownerId: String) = synchronized(lock) {
        activeSessionsMap.remove(sessionKey(engine, sanitizeOwnerId(ownerId)))
        publishSessionsLocked()
    }

    /**
     * Releases all leases and resets active sessions. Intended for test teardown or full app reset.
     */
    fun resetAllForTests() = synchronized(lock) {
        activeWineLeases.clear()
        activeLinuxLeases.clear()
        activeQemuLeases.clear()
        activeSessionsMap.clear()
        portAvailabilityProbe = { port -> isLoopbackTcpPortFree(port) }
        publishSessionsLocked()
    }

    private fun publishSessionsLocked() {
        _activeSessions.value = activeSessionsMap.values.sortedBy { it.startedAtMs }
    }

    private fun sessionKey(engine: EngineKind, safeId: String): String = "${engine.name}:$safeId"

    private fun buildCandidateOrder(min: Int, max: Int, preferred: Int?): List<Int> {
        val full = (min..max).toList()
        if (preferred == null || preferred !in min..max) return full
        return buildList {
            add(preferred)
            full.forEach { if (it != preferred) add(it) }
        }
    }

    private fun sanitizeOwnerId(raw: String): String =
        raw.trim().lowercase().replace(Regex("[^a-z0-9._-]"), "_").ifBlank { "default" }
}
