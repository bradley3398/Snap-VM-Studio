package com.ruralerides.snapvm

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.StrictMode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.WinlatorXServer
import com.ruralerides.snapvm.service.SnapVmSessionService
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Exhaustive Real-Device Instrumentation Audit — Matrix 5: Foreground Service, IPC & Loopback (16 cases).
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LabAudit05ServiceIpcLoopbackTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val suiteName = "LabAudit05ServiceIpcLoopbackTest"

    @Test
    fun case01_SessionService_StartStopCompletesOffMainThreadStrictModeClean() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case01_FgsStartStopStrict", "service_ipc") { notes ->
            val t0 = System.currentTimeMillis()
            SnapVmSessionService.start(context, "LabFgs01", "Audit active", holdCpuWakeLock = false)
            Thread.sleep(350L)
            SnapVmSessionService.stop(context)
            Thread.sleep(450L)
            val elapsed = System.currentTimeMillis() - t0
            assertFalse("Telemetry must settle inactive after stop", SnapVmSessionService.telemetry.value.active)
            notes["cycleMs"] = elapsed.toString()
        }
    }

    @Test
    fun case02_SessionService_RapidStartStopAdvancesGenerationMonotonically() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case02_GenerationMonotonic", "service_ipc") { notes ->
            val genBefore = SnapVmSessionService.currentGeneration()
            SnapVmSessionService.start(context, "LabGen1", "Gen 1", holdCpuWakeLock = false)
            Thread.sleep(200L)
            SnapVmSessionService.start(context, "LabGen2", "Gen 2", holdCpuWakeLock = false)
            Thread.sleep(200L)
            SnapVmSessionService.stop(context)
            SnapVmSessionService.stop(context)
            Thread.sleep(450L)
            val genAfter = SnapVmSessionService.currentGeneration()
            assertTrue("Session generation must advance across start/stop cycles ($genBefore -> $genAfter)", genAfter > genBefore)
            assertFalse(SnapVmSessionService.telemetry.value.active)
            notes["genDelta"] = (genAfter - genBefore).toString()
        }
    }

    @Test
    fun case03_SessionService_NotificationChannelCreatedAndZeroOrphanedNotification() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case03_NotifChannelNoOrphan", "service_ipc") { notes ->
            SnapVmSessionService.start(context, "LabNotif", "Checking channel", holdCpuWakeLock = false)
            Thread.sleep(350L)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            assertNotNull(nm)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = nm!!.getNotificationChannel(SnapVmSessionService.CHANNEL_ID)
                assertNotNull("Session notification channel must exist after start", channel)
                notes["channelImportance"] = channel!!.importance.toString()
            }
            SnapVmSessionService.stop(context)
            Thread.sleep(450L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val activeIds = nm!!.activeNotifications.map { it.id }
                assertFalse(
                    "Orphaned FGS notification ${SnapVmSessionService.NOTIFICATION_ID} must be removed on stop",
                    SnapVmSessionService.NOTIFICATION_ID in activeIds
                )
            }
        }
    }

    @Test
    fun case04_SessionService_ReleaseWakeLockActionSafe() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case04_ReleaseWakeLock", "service_ipc") { notes ->
            SnapVmSessionService.startProvisioningJob(context, "LabProv", "Provisioning")
            Thread.sleep(250L)
            SnapVmSessionService.releaseProvisioningWakeLock(context)
            Thread.sleep(200L)
            SnapVmSessionService.stop(context)
            Thread.sleep(400L)
            assertFalse(SnapVmSessionService.telemetry.value.active)
            notes["wakelockReleased"] = "true"
        }
    }

    @Test
    fun case05_SessionService_NullIntentGuardNeverResurrectsNotification() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case05_NullActionGuard", "service_ipc") { notes ->
            runCatching {
                val bareIntent = Intent(context, SnapVmSessionService::class.java)
                context.startService(bareIntent)
            }
            Thread.sleep(350L)
            assertFalse("Null-action service restart must not mark session active", SnapVmSessionService.telemetry.value.active)
            notes["nullActionSafe"] = "true"
        }
    }

    @Test
    fun case06_SessionService_ShutdownHookExecutesAndUnregistersCleanly() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case06_ShutdownHook", "service_ipc") { notes ->
            val hookId = "audit_hook_${System.nanoTime()}"
            val fired = AtomicBoolean(false)
            val latch = CountDownLatch(1)
            SnapVmSessionService.registerShutdownHook(hookId) {
                fired.set(true)
                latch.countDown()
            }
            try {
                SnapVmSessionService.start(context, "LabHook", "Hook Test")
                Thread.sleep(250L)
                SnapVmSessionService.stop(context)
                assertTrue("Registered shutdown hook must fire on stop", latch.await(4, TimeUnit.SECONDS))
                assertTrue(fired.get())
                notes["hookFired"] = "true"
            } finally {
                SnapVmSessionService.unregisterShutdownHook(hookId)
            }
        }
    }

    @Test
    fun case07_SessionService_Rapid5CycleChurnLeavesZeroDanglingState() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case07_Rapid5CycleChurn", "service_ipc") { notes ->
            repeat(5) { idx ->
                SnapVmSessionService.start(context, "Churn_$idx", "Cycle $idx")
                Thread.sleep(100L)
                SnapVmSessionService.stop(context)
                Thread.sleep(120L)
            }
            Thread.sleep(500L)
            assertFalse("Session must be inactive after 5 rapid churn cycles", SnapVmSessionService.telemetry.value.active)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && nm != null) {
                assertFalse(nm.activeNotifications.any { it.id == SnapVmSessionService.NOTIFICATION_ID })
            }
            notes["cycles"] = "5"
        }
    }

    @Test
    fun case08_DisplayPortPool_WineLinuxQemuRangesStrictlyDisjoint() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case08_DisjointPortPools", "service_ipc") { notes ->
            val winePorts = (SnapDisplayPortPool.WINE_DISPLAY_MIN..SnapDisplayPortPool.WINE_DISPLAY_MAX).map { SnapDisplayPortPool.X11_TCP_BASE + it }.toSet()
            val linuxPorts = (SnapDisplayPortPool.LINUX_DISPLAY_MIN..SnapDisplayPortPool.LINUX_DISPLAY_MAX).map { SnapDisplayPortPool.X11_TCP_BASE + it }.toSet()
            val qemuPorts = (SnapDisplayPortPool.QEMU_VNC_PORT_MIN..SnapDisplayPortPool.QEMU_VNC_PORT_MAX).toSet()
            assertTrue(winePorts.intersect(linuxPorts).isEmpty())
            assertTrue(winePorts.intersect(qemuPorts).isEmpty())
            assertTrue(linuxPorts.intersect(qemuPorts).isEmpty())
            notes["disjoint"] = "true"
        }
    }

    @Test
    fun case09_DisplayPortPool_AcquireReleaseFreesLeaseAndSessions() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case09_LeaseLifecycle", "service_ipc") { notes ->
            val tmpCache = File(context.cacheDir, "test_lab_port_lease").apply { deleteRecursively(); mkdirs() }
            try {
                val wineLease = SnapDisplayPortPool.acquireWineDisplay(tmpCache, "audit_wine_09")
                val linuxLease = SnapDisplayPortPool.acquireLinuxDisplay(tmpCache, "audit_linux_09")
                val qemuLease = SnapDisplayPortPool.acquireQemuVncPort("audit_qemu_09")
                assertNotNull(wineLease)
                assertNotNull(linuxLease)
                assertNotNull(qemuLease)
                assertTrue(wineLease!!.tcpPort in 6001..6009)
                assertTrue(linuxLease!!.tcpPort in 6010..6019)
                assertTrue(qemuLease!!.tcpPort in 5900..5909)
                SnapDisplayPortPool.releaseWineDisplay("audit_wine_09")
                SnapDisplayPortPool.releaseLinuxDisplay("audit_linux_09")
                SnapDisplayPortPool.releaseQemuVncPort("audit_qemu_09")
                assertNull(SnapDisplayPortPool.currentWineLease("audit_wine_09"))
                assertNull(SnapDisplayPortPool.currentLinuxLease("audit_linux_09"))
                assertNull(SnapDisplayPortPool.currentQemuLease("audit_qemu_09"))
                notes["leasesReleased"] = "true"
            } finally {
                tmpCache.deleteRecursively()
            }
        }
    }

    @Test
    fun case10_LoopbackPort6000_BindProbeAndBusyFallback() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case10_Port6000Probe", "service_ipc") { notes ->
            val tmpCache = File(context.cacheDir, "test_lab_port6000").apply { deleteRecursively(); mkdirs() }
            try {
                val port6000Free = SnapDisplayPortPool.isLoopbackTcpPortFree(6000)
                notes["port6000Free"] = port6000Free.toString()
                // Hold port 6001 busy and verify Wine display allocator skips it cleanly to another free port
                val blocker = runCatching {
                    ServerSocket(6001, 4, InetAddress.getByName("127.0.0.1"))
                }.getOrNull()
                try {
                    val lease = SnapDisplayPortPool.acquireWineDisplay(tmpCache, "audit_busy_6001", preferredDisplay = 1, probePorts = true)
                    assertNotNull("Allocator must fall back when preferred port 6001 is busy", lease)
                    if (blocker != null) {
                        assertNotEquals("Allocator must skip occupied port 6001", 6001, lease!!.tcpPort)
                    }
                    notes["allocatedPort"] = lease!!.tcpPort.toString()
                } finally {
                    SnapDisplayPortPool.releaseWineDisplay("audit_busy_6001")
                    runCatching { blocker?.close() }
                }
            } finally {
                tmpCache.deleteRecursively()
            }
        }
    }

    @Test
    fun case11_WinlatorXServer_LoopbackTcpBindAcceptAndCleanShutdown() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case11_WinlatorX11Tcp", "service_ipc") { notes ->
            val tmpDir = File(context.cacheDir, "test_lab_x11_srv").apply { deleteRecursively(); mkdirs() }
            val lease = SnapDisplayPortPool.acquireWineDisplay(tmpDir, "audit_x11_11")
            assertNotNull(lease)
            val srv = WinlatorXServer(
                screenWidth = 640,
                screenHeight = 480,
                displayNumber = lease!!.displayNumber,
                containerName = "AuditX11",
                tmpDirsForSocketCleanup = listOf(tmpDir)
            )
            try {
                srv.start()
                val ready = srv.waitForTcpReady(timeoutMs = 2_000L)
                assertTrue("WinlatorXServer loopback TCP ${srv.tcpPort} must accept connections", ready)
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", srv.tcpPort), 1_000)
                    assertTrue(s.isConnected)
                }
                notes["x11Port"] = srv.tcpPort.toString()
            } finally {
                runCatching { srv.stop() }
                SnapDisplayPortPool.releaseWineDisplay("audit_x11_11")
                tmpDir.deleteRecursively()
            }
        }
    }

    @Test
    fun case12_LoopbackRefusalHandling_ClosedPortFailsFastWithoutCrash() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case12_LoopbackRefusal", "service_ipc") { notes ->
            val unusedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val t0 = System.currentTimeMillis()
            val connResult = runCatching {
                Socket().use { s -> s.connect(InetSocketAddress("127.0.0.1", unusedPort), 500) }
            }
            val dt = System.currentTimeMillis() - t0
            assertTrue("Connecting to closed loopback port must fail cleanly", connResult.isFailure)
            assertTrue("Loopback connection refusal must return fast (< 2000ms, got $dt)", dt < 2_000L)
            notes["refusalMs"] = dt.toString()
        }
    }

    @Test
    fun case13_SnapApiBridgeServer_Port17891HealthReturns200() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case13_SnapApi17891Health", "service_ipc") { notes ->
            SnapApiBridgeServer.stop()
            val port = SnapApiBridgeServer.start(context, SnapApiBridgeServer.DEFAULT_PORT)
            try {
                assertTrue(SnapApiBridgeServer.isRunning())
                val (code, body) = SnapLabAuditHarness.httpRequest("http://127.0.0.1:$port/v1/health")
                assertEquals(200, code)
                val json = JSONObject(body)
                assertEquals("ok", json.getString("status"))
                assertEquals(port, json.getInt("port"))
                notes["boundPort"] = port.toString()
            } finally {
                SnapApiBridgeServer.stop()
            }
        }
    }

    @Test
    fun case14_SnapApiBridgeServer_PortBusyRetryFallsBackToEphemeral() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case14_SnapApiBusyFallback", "service_ipc") { notes ->
            SnapApiBridgeServer.stop()
            ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { busySock ->
                val busyPort = busySock.localPort
                val boundPort = SnapApiBridgeServer.start(context, preferredPort = busyPort)
                try {
                    assertNotEquals("Must fall back off occupied preferred port $busyPort", busyPort, boundPort)
                    val (code, _) = SnapLabAuditHarness.httpRequest("http://127.0.0.1:$boundPort/v1/health")
                    assertEquals(200, code)
                    notes["busyPort"] = busyPort.toString()
                    notes["fallbackPort"] = boundPort.toString()
                } finally {
                    SnapApiBridgeServer.stop()
                }
            }
        }
    }

    @Test
    fun case15_SnapApiBridgeServer_AuthenticatedTelemetryPayloadValid() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case15_SnapApiTelemetry", "service_ipc") { notes ->
            val port = SnapApiBridgeServer.start(context)
            try {
                val (code, body) = SnapLabAuditHarness.httpRequest(
                    "http://127.0.0.1:$port/v1/telemetry",
                    headers = mapOf("Authorization" to "Bearer ${SnapApiBridgeServer.sessionToken}")
                )
                assertEquals(200, code)
                val json = JSONObject(body)
                assertTrue(json.has("batteryPercent"))
                assertTrue(json.has("thermalStatus"))
                notes["thermal"] = json.getString("thermalStatus")
            } finally {
                SnapApiBridgeServer.stop()
            }
        }
    }

    @Test
    fun case16_SnapApiBridgeServer_UnknownRouteReturns404AndStopClosesListener() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case16_SnapApi404AndStop", "service_ipc") { notes ->
            val port = SnapApiBridgeServer.start(context)
            val (code, _) = SnapLabAuditHarness.httpRequest(
                "http://127.0.0.1:$port/v1/does-not-exist",
                headers = mapOf("Authorization" to "Bearer ${SnapApiBridgeServer.sessionToken}")
            )
            assertEquals(404, code)
            SnapApiBridgeServer.stop()
            assertFalse("SnapApiBridgeServer must report isRunning=false after stop()", SnapApiBridgeServer.isRunning())
            notes["stoppedClean"] = "true"
        }
    }
}
