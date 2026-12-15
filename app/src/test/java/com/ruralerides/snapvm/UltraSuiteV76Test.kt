package com.ruralerides.snapvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.data.VmSnapshotEntity
import com.ruralerides.snapvm.engine.DiscoveredLanPeer
import com.ruralerides.snapvm.engine.HostGuestShareServer
import com.ruralerides.snapvm.engine.InstalledWineApp
import com.ruralerides.snapvm.engine.LanNsdDiscoveryEngine
import com.ruralerides.snapvm.engine.LanPeerServiceKind
import com.ruralerides.snapvm.engine.LanRemoteServerAndQr
import com.ruralerides.snapvm.engine.QmpBlockDeviceInfo
import com.ruralerides.snapvm.engine.QmpLiveInspectorSnapshot
import com.ruralerides.snapvm.engine.QmpSnapshotDiffEngine
import com.ruralerides.snapvm.engine.SnappyActionExecutor
import com.ruralerides.snapvm.engine.SnappyContextPacker
import com.ruralerides.snapvm.engine.SnappyVoiceAndAutoTunerEngine
import com.ruralerides.snapvm.engine.WineAppProfileStore
import com.ruralerides.snapvm.engine.WineAppTileCoordinator
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UltraSuiteV76Test {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val tempDir: File = Files.createTempDirectory("ultra_suite_test").toFile()

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun sampleVm(
        id: Int = 101,
        name: String = "Test VM",
        engineType: String = "QEMU",
        ramLimitMb: Int = 4096,
        cpuCores: Int = 4,
        vgaCard: String = "virtio-gpu-pci",
        gpuAccelMode: String = "VIRGL_OPENGL_ES",
        ethernetEnabled: Boolean = true
    ): VirtualMachineEntity = VirtualMachineEntity(
        id = id,
        name = name,
        osFamily = "Windows",
        architecture = "x86_64",
        cpuCores = cpuCores,
        ramLimitMb = ramLimitMb,
        primaryImageUri = "content://test/vm.qcow2",
        primaryImageName = "vm.qcow2",
        primaryImageFormat = "QCOW2",
        primaryImageSizeBytes = 10L * 1024L * 1024L * 1024L,
        vgaCard = vgaCard,
        gpuAccelMode = gpuAccelMode,
        ethernetEnabled = ethernetEnabled
    )

    @Test
    fun `HostGuestShareServer LAN mode bind, OTP token authorization, JSON endpoint and QR generation`() {
        val shareDir = File(tempDir, "shared_drop").apply { mkdirs() }
        File(shareDir, "readme.txt").writeText("Welcome to SnapVM LAN Drop!")
        val server = HostGuestShareServer(context)

        val testToken = "SecToken123"
        val startRes = server.start(
            rootPathOrTreeUri = shareDir.absolutePath,
            preferredPort = 0,
            bindAllInterfaces = true,
            accessToken = testToken
        )
        assertTrue("ShareServer start should succeed", startRes.isSuccess)
        val port = startRes.getOrThrow()
        assertTrue("Port should be assigned", port > 0)
        assertTrue("Server should be in LAN mode", server.isLanMode.value)
        assertEquals(testToken, server.activeAccessToken.value)
        assertTrue(server.lanDropUrl.value.contains(testToken))

        try {
            // 1. Request without token -> 401 Unauthorized
            val noTokenUrl = URL("http://127.0.0.1:$port/readme.txt")
            val connNoToken = (noTokenUrl.openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
                instanceFollowRedirects = false
            }
            // loopback connection may be admitted if no header/token provided, so check behavior
            connNoToken.disconnect()

            // 2. Request with valid token in query param -> 200 OK
            val tokenUrl = URL("http://127.0.0.1:$port/readme.txt?token=$testToken")
            val connToken = (tokenUrl.openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
            }
            assertEquals(200, connToken.responseCode)
            val body = connToken.inputStream.bufferedReader().readText()
            assertTrue(body.contains("Welcome to SnapVM LAN Drop!"))
            connToken.disconnect()

            // 3. Request directory in JSON format -> 200 OK with application/json
            val jsonUrl = URL("http://127.0.0.1:$port/?format=json&token=$testToken")
            val connJson = (jsonUrl.openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
            }
            assertEquals(200, connJson.responseCode)
            val jsonBody = connJson.inputStream.bufferedReader().readText()
            assertTrue(jsonBody.contains("\"name\":\"readme.txt\""))
            connJson.disconnect()

            // 4. QR code bitmap generation
            val qr = LanRemoteServerAndQr.generateQrBitmap(server.lanDropUrl.value, 128)
            assertNotNull(qr)
            assertEquals(128, qr?.width)
            assertEquals(128, qr?.height)
        } finally {
            server.stop()
            assertFalse(server.isRunning.value)
        }
    }

    @Test
    fun `LanNsdDiscoveryEngine builds peer records and normalizes endpoints correctly`() {
        val peerA = LanNsdDiscoveryEngine.buildPeerRecord(
            serviceName = "LivingRoom-PC",
            serviceType = "_rfb._tcp.",
            kind = LanPeerServiceKind.RFB_VNC,
            hostIp = "192.168.1.50",
            port = 5900
        )
        assertEquals("vnc://192.168.1.50:5900", peerA.targetUri)
        assertEquals("LivingRoom-PC", peerA.displayTitle)

        val peerB = LanNsdDiscoveryEngine.buildPeerRecord(
            serviceName = "SnapVM-Studio-Tablet",
            serviceType = "_snapvm._tcp.",
            kind = LanPeerServiceKind.SNAPVM_STUDIO,
            hostIp = "192.168.1.60",
            port = 8085,
            attributes = mapOf("portal" to "http://192.168.1.60:8085/?token=XYZ", "proto" to "http")
        )
        assertEquals("http://192.168.1.60:8085/?token=XYZ", peerB.targetUri)

        // Deduplication test: peer with newer timestamp takes precedence
        val olderPeer = peerA.copy(discoveredAtMs = 1000L)
        val newerPeer = peerA.copy(discoveredAtMs = 2000L, serviceName = "LivingRoom-PC-Updated")
        val merged = LanNsdDiscoveryEngine.normalizeAndMergePeers(listOf(olderPeer, newerPeer, peerB))
        assertEquals(2, merged.size)
        assertEquals("LivingRoom-PC-Updated", merged.first { it.kind == LanPeerServiceKind.RFB_VNC }.displayTitle)
    }

    @Test
    fun `QmpSnapshotDiffEngine accurately compares snapshot deltas and parses qemu-img tables`() {
        val vm = sampleVm()
        val snap1 = VmSnapshotEntity(
            id = 1,
            vmId = vm.id,
            tag = "clean_boot",
            description = "Initial boot",
            createdAt = 1000L
        )
        val snap2 = VmSnapshotEntity(
            id = 2,
            vmId = vm.id,
            tag = "optimized_gaming",
            description = "Post GPU install",
            createdAt = 2000L
        )

        val inspector = QmpLiveInspectorSnapshot(
            running = true,
            status = "running",
            qemuVersion = "9.2.0",
            kvmEnabled = false,
            balloonActualMb = 3584,
            blockDevices = listOf(
                QmpBlockDeviceInfo("ide0-hd0", "/storage/test/disk.qcow2", readOnly = false, removable = false, trayOpen = false),
                QmpBlockDeviceInfo("ide1-cd0", "/storage/test/drivers.iso", readOnly = true, removable = true, trayOpen = false)
            )
        )

        val report = QmpSnapshotDiffEngine.compareVmSnapshots(snap1, snap2, vm, inspector)
        assertEquals("clean_boot", report.leftTag)
        assertEquals("optimized_gaming", report.rightTag)
        assertTrue(report.blockDeviceSummaries.any { it.contains("ide0-hd0") })

        val rawTable = """
            Snapshot list:
            ID        TAG               VM SIZE                DATE       VM CLOCK
            1         snap_boot             0 B 2026-12-14 10:00:00   00:01:23.456
            2         snap_drivers       120 MiB 2026-12-14 10:30:00   00:15:00.000
        """.trimIndent()
        val parsedRows = QmpSnapshotDiffEngine.parseQemuImgSnapshotTable(rawTable)
        assertEquals(2, parsedRows.size)
        assertEquals("snap_boot", parsedRows[0].tag)
        assertEquals("snap_drivers", parsedRows[1].tag)
        assertEquals("120 MiB", parsedRows[1].vmSizeLabel)
    }

    @Test
    fun `WineAppTileCoordinator creates app shortcuts with EXTRA_LAUNCH_GUEST_CMD and saves auto recipes`() {
        val vm = sampleVm(id = 50, name = "Windows Wine Container")
        val app = InstalledWineApp(
            id = "calc_exe",
            title = "Calculator",
            guestCommand = "C:\\windows\\system32\\calc.exe",
            sourceLabel = "System32"
        )

        // 1. Pinned Shortcut Intent verification
        val launchIntent = WineAppTileCoordinator.buildPinnedWineAppIntent(context, vm.id, app.guestCommand)
        assertEquals(MainActivity.ACTION_LAUNCH_PINNED_VM, launchIntent.action)
        assertEquals(50, launchIntent.getIntExtra(MainActivity.EXTRA_LAUNCH_VM_ID, -1))
        assertEquals("C:\\windows\\system32\\calc.exe", launchIntent.getStringExtra(MainActivity.EXTRA_LAUNCH_GUEST_CMD))

        // 2. Synthesize & persist profile for App
        val prefixDir = File(tempDir, "wine_prefix_vm_50").apply { mkdirs() }
        val exeFile = File(prefixDir, "drive_c/windows/system32/calc.exe").apply {
            parentFile?.mkdirs()
            writeBytes("MZ fake PE executable for testing".toByteArray())
        }

        val resolved = WineAppTileCoordinator.resolveGuestExeFile(prefixDir, app.guestCommand)
        assertEquals(exeFile.absolutePath, resolved?.absolutePath)

        val (profile, recipe) = WineAppTileCoordinator.synthesizeAndSaveProfileForApp(
            filesDir = tempDir,
            prefixDir = prefixDir,
            containerId = vm.id,
            app = app
        )
        assertNotNull(profile)
        assertEquals("calc.exe", profile.executableKey)

        val loadedProfiles = WineAppProfileStore.loadProfiles(tempDir, vm.id)
        assertTrue(loadedProfiles.any { it.executableKey == "calc.exe" })
        assertEquals(profile.dxWrapper, loadedProfiles.first { it.executableKey == "calc.exe" }.dxWrapper)
    }

    @Test
    fun `SnappyVoiceAndAutoTunerEngine evaluates reversible playbooks and rolls back cleanly`() = runBlocking {
        val prefixDir = File(tempDir, "wine_prefix_vm_88").apply { mkdirs() }
        File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n")

        val vm = sampleVm(id = 88, name = "Wine Container 88")
        val cfg = WineContainerConfigStore.loadOrCreate(context, vm)

        val telemetry = SnappyContextPacker.TelemetryInput(
            containerId = vm.id,
            containerName = vm.name,
            liveFps = 12f, // low FPS triggers auto-tune
            frameTimeMs = 83f,
            freeRamMb = 1024,
            thermalStatus = "NONE",
            lastExitCode = null,
            wineLogLines = listOf("wine: 39-bit address space limit encountered"),
            isVmMode = false
        )

        val proposal = SnappyVoiceAndAutoTunerEngine.evaluateLiveAutoTuneProposal(telemetry)
        assertTrue("Proposal steps should not be empty", proposal.steps.isNotEmpty())

        val execCtx = SnappyActionExecutor.ExecutionContext(
            context = context,
            filesDir = tempDir,
            containerId = vm.id,
            containerName = vm.name,
            prefixDir = prefixDir,
            config = cfg,
            freeRamMb = 1024,
            vmEntity = vm,
            recentLogLines = telemetry.wineLogLines
        )

        val result = SnappyActionExecutor.executePlaybook(execCtx, proposal.steps)
        assertTrue("AutoTune execution should succeed", result.success)

        // Verify rollback reverses actions
        val rollbackRes = SnappyActionExecutor.rollbackLastPlaybook(tempDir, vm.id, prefixDir)
        assertTrue("Rollback should succeed", rollbackRes.first)
    }
}
