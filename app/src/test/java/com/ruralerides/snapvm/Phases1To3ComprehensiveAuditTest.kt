package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.AdaptiveRefreshRateHelper
import com.ruralerides.snapvm.engine.QemuCapabilities
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.engine.SnapGuestRelayServer
import com.ruralerides.snapvm.engine.SnapLinuxSteamAndGamingEngine
import com.ruralerides.snapvm.engine.SnapVmFramePacer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.ThreadPoolExecutor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Phases1To3ComprehensiveAuditTest {

    @Test
    fun phase1_emptyCdrom1TrayEmittedOnWin7AhciWithoutCustomIsoAndShiftsUnattendPort() {
        val tempRoot = kotlin.io.path.createTempDirectory("snapvm_phase1_cdrom1").toFile()
        try {
            val unattend = File(tempRoot, "autounattend.iso").apply { writeBytes(ByteArray(32)) }
            val vm = VirtualMachineEntity(
                name = "vm_15 Win7 Aero",
                osFamily = "Windows 7 SP1",
                architecture = "x86_64",
                cpuCores = 4,
                ramLimitMb = 4096,
                primaryImageUri = "/tmp/win7.qcow2",
                primaryImageName = "win7.qcow2",
                primaryImageFormat = "QCOW2",
                primaryImageSizeBytes = 1024L,
                driverIsoUri = null,
                driverIsoName = null,
                customDriverIsoUri = null,
                customDriverIsoName = null,
                unattendedIsoPath = unattend.absolutePath,
                storageController = "ahci",
                usbController = "none",
                usbXhciEnabled = false,
                vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
                audioDevice = "ich9-intel-hda",
                nicModel = "e1000"
            )
            val cmd = QemuCommandBuilder.buildCommand(
                vm = vm,
                nativeLibraryDir = tempRoot.absolutePath,
                kvmAccessible = false,
                primaryImagePath = "/tmp/win7.qcow2",
                driverIsoPath = null,
                customDriverIsoPath = null,
                qemuCapabilities = QemuCapabilities(supportedDisplayBackends = setOf("vnc"), probeSucceeded = true)
            ).joinToString(" ")

            assertTrue("Empty cdrom1 media tray must always be emitted on AHCI Windows VMs: $cmd", cmd.contains("media=cdrom,if=none,id=cdrom1"))
            assertTrue("cdrom1 device must keep id=scsi_cdrom1 on ahci0.2: $cmd", cmd.contains("ide-cd,drive=cdrom1,bus=ahci0.2,id=scsi_cdrom1"))
            assertTrue("unattend_cd0 must shift to ahci0.3 to avoid colliding with empty cdrom1 tray: $cmd", cmd.contains("ide-cd,drive=unattend_cd0,bus=ahci0.3"))
            assertTrue("Win7 Aero lock on vmvga.vgpu=9 must remain untouched: $cmd", cmd.contains("vgpu=9"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun phase2_framePacerUnlockedEmitsZeroCapAndImmediatePresentMode() {
        val env = SnapVmFramePacer.buildEnvOverrides(SnapVmFramePacer.PacerMode.UNLOCKED, batteryTempC = 45.0f)
        assertEquals(0, SnapVmFramePacer.resolveEffectiveTargetFps(SnapVmFramePacer.PacerMode.UNLOCKED, batteryTempC = 45.0f))
        assertEquals("0", env["DXVK_FRAME_RATE"])
        assertEquals("0", env["VKD3D_FRAME_RATE"])
        assertEquals("immediate", env["MESA_VK_WSI_PRESENT_MODE"])
        assertEquals("0", env["vblank_mode"])
        assertEquals("0", env["SNAPVM_TARGET_FPS"])
        assertEquals(SnapVmFramePacer.PacerMode.UNLOCKED, SnapVmFramePacer.PacerMode.fromId("unlocked"))

        // Existing capped modes remain unchanged
        assertEquals(30, SnapVmFramePacer.resolveEffectiveTargetFps(SnapVmFramePacer.PacerMode.ADAPTIVE, batteryTempC = 43.0f))
        assertEquals("mailbox", SnapVmFramePacer.buildEnvOverrides(SnapVmFramePacer.PacerMode.SMOOTH_60)["MESA_VK_WSI_PRESENT_MODE"])
    }

    @Test
    fun phase2_linuxLaunchersDoNotForceVsyncOnOr60HzKwinCap() {
        val tempRoot = kotlin.io.path.createTempDirectory("snapvm_phase2_linux").toFile()
        try {
            val steamAdreno = SnapLinuxSteamAndGamingEngine.writeProotSafeSteamLauncher(tempRoot, isAdrenoGpu = true).readText()
            val steamOther = SnapLinuxSteamAndGamingEngine.writeProotSafeSteamLauncher(tempRoot, isAdrenoGpu = false).readText()
            assertFalse("Adreno snap-steam must not hardcode vblank_mode=3", steamAdreno.contains("export vblank_mode=3"))
            assertFalse("Non-Adreno snap-steam must not hardcode vblank_mode=3", steamOther.contains("export vblank_mode=3"))
            assertTrue(steamAdreno.contains("""vblank_mode="${'$'}{vblank_mode:-0}""""))

            val powerSuiteFile = File("src/main/java/com/ruralerides/snapvm/engine/SnapLinuxPowerOsSuiteEngine.kt").takeIf { it.exists() }
                ?: File("app/src/main/java/com/ruralerides/snapvm/engine/SnapLinuxPowerOsSuiteEngine.kt")
            val powerSuiteSrc = powerSuiteFile.readText()
            assertFalse("snap-gamemode must not hardcode vblank_mode=3", powerSuiteSrc.contains("export vblank_mode=3"))

            val desktopMgrFile = File("src/main/java/com/ruralerides/snapvm/engine/SnapLinuxDesktopSessionManager.kt").takeIf { it.exists() }
                ?: File("app/src/main/java/com/ruralerides/snapvm/engine/SnapLinuxDesktopSessionManager.kt")
            val desktopMgrSrc = desktopMgrFile.readText()
            assertFalse("KDE Plasma must not hardcode KWIN_X11_REFRESH_RATE=60000", desktopMgrSrc.contains("""KWIN_X11_REFRESH_RATE=\"60000\""""))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun phase2_adaptiveRefreshRateHelperSupportsUpTo240HzPanels() {
        assertEquals(165, AdaptiveRefreshRateHelper.resolveMaxPanelRefreshHz(listOf(60f, 120f, 165f)))
        assertEquals(240, AdaptiveRefreshRateHelper.resolveMaxPanelRefreshHz(listOf(60f, 120f, 240f, 360f)))
        assertEquals(120, AdaptiveRefreshRateHelper.resolveMaxPanelRefreshHz(emptyList()))
    }

    @Test
    fun phase3_relayHardeningCatalogVirtIoSha1SecurityAndUnlockedHz() {
        val virtioWin7 = SnapGuestRelayServer.OFFICIAL_CATALOG.firstOrNull { it.id == "virtio_win_0_1_173_9" }
        assertNotNull("OFFICIAL_CATALOG must include SHA-1 Win7 SP1 VirtIO-Win 0.1.173-9", virtioWin7)
        assertTrue(virtioWin7!!.primaryUrl.startsWith("https://fedorapeople.org/"))
        assertTrue(SnapGuestRelayServer.isAllowedDownloadUrl(virtioWin7.primaryUrl))

        assertNull(SnapGuestRelayServer.validateExternalHttpUrl("file:///etc/passwd"))
        assertNull(SnapGuestRelayServer.validateExternalHttpUrl("javascript:alert(1)"))
        assertNotNull(SnapGuestRelayServer.validateExternalHttpUrl("https://ruralerides.com"))
        assertFalse(SnapGuestRelayServer.isAllowedDownloadUrl("http://fedorapeople.org/groups/virt/virtio-win.iso"))
        assertFalse(SnapGuestRelayServer.isAllowedDownloadUrl("https://evil.example.com/payload.exe"))

        val shareDir = kotlin.io.path.createTempDirectory("snapvm_phase3_share").toFile()
        val cacheDir = kotlin.io.path.createTempDirectory("snapvm_phase3_cache").toFile()
        val relay = SnapGuestRelayServer(sharedFabricDir = shareDir, downloadCacheDir = cacheDir, bindPort = 0)
        try {
            assertNull(SnapGuestRelayServer.resolveConfinedShareFile(shareDir, "../escape.txt", allowCreateParent = true))
            SnapGuestRelayServer.updateLiveThermalAndRefresh(socTempC = 38.5f, isThrottled = false, targetHz = 0)
            assertEquals("liveTargetHz must preserve 0 (Unlocked)", 0, SnapGuestRelayServer.liveTargetHz)
            SnapGuestRelayServer.updateLiveThermalAndRefresh(socTempC = 38.5f, isThrottled = false, targetHz = 240)
            assertEquals("liveTargetHz must allow up to 240 Hz", 240, SnapGuestRelayServer.liveTargetHz)

            assertTrue(relay.start())
            val field = SnapGuestRelayServer::class.java.getDeclaredField("workerExecutor")
            field.isAccessible = true
            val exec = field.get(relay) as ThreadPoolExecutor
            assertEquals("workerExecutor must use bounded queue capacity 32", 32, exec.queue.remainingCapacity() + exec.queue.size)

            // Valid complete upload confirms atomic move works end-to-end
            val payload = "SnapVM atomic upload OK".toByteArray(StandardCharsets.UTF_8)
            val okConn = (URL("http://127.0.0.1:${relay.actualPort}/api/hostshare/put?name=ok.txt").openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                doOutput = true
                setFixedLengthStreamingMode(payload.size)
                connectTimeout = 3000
                readTimeout = 3000
            }
            okConn.outputStream.use { it.write(payload) }
            assertEquals(200, okConn.responseCode)
            okConn.disconnect()
            assertEquals("SnapVM atomic upload OK", File(shareDir, "ok.txt").readText())
            assertTrue("No leftover .part files after successful upload", shareDir.listFiles().orEmpty().none { it.name.contains(".part.") })

            // Truncated upload via raw socket must return 400 and clean up .part without creating target
            java.net.Socket("127.0.0.1", relay.actualPort).use { sock ->
                sock.soTimeout = 3000
                val rawReq = "PUT /api/hostshare/put?name=trunc.bin HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: 256\r\nConnection: close\r\n\r\n0123456789"
                sock.getOutputStream().write(rawReq.toByteArray(StandardCharsets.US_ASCII))
                sock.getOutputStream().flush()
                sock.shutdownOutput()
                val resp = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8).readText()
                assertTrue("Truncated PUT must return 400 Bad Request: $resp", resp.startsWith("HTTP/1.1 400"))
            }
            assertFalse("Truncated upload must not create final target file", File(shareDir, "trunc.bin").exists())
            assertTrue("No leftover .part files after truncated upload", shareDir.listFiles().orEmpty().none { it.name.contains(".part.") })
        } finally {
            relay.stop()
            shareDir.deleteRecursively()
            cacheDir.deleteRecursively()
        }
    }
}
