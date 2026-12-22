package com.ruralerides.snapvm

import com.ruralerides.snapvm.core.display.SnapDisplayHost
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.qemu.QemuHypervisorOrchestrator
import com.ruralerides.snapvm.core.qemu.QemuLiveSnapshotManager
import com.ruralerides.snapvm.core.wine.WineProfileEngine
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.WineAudioBridgeServer
import com.ruralerides.snapvm.engine.WinlatorXServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Non-mocked benchmark-grade verification suite for the Master Breakthrough Pass across:
 * 1. QEMU Source-Level Breakthroughs (Dynamic MTTCG TB-Cache, Big-Core SMP Cap, Modern VirtIO-SCSI
 *    vs Legacy IDE/AHCI, QMP savevm/loadvm/delvm, VirtIO-9P `/mnt/android`, PulseAudio `127.0.0.1:4713`,
 *    and unmocked Tier 0 vs Tier 1 hypervisor badges & advisor).
 * 2. Embedded X11 Server Breakthroughs (Live DPMS 1.1 wire protocol over loopback TCP, dirty-rect
 *    union accumulation & consumption, debounced RANDR resize settling).
 * 3. Android 15/16 PRoot, XFCE 4.20 & Bridge Stability (`xfconfd` race guard, 5-restart 1s supervision
 *    + `trap`, `[ -r /dev/kgsl-3d0 ]`, `MOZ_SHM_NO_SEALS=1`, XFCE 4.20 `rgba1`/`rgba2` & `monitor1`
 *    rewrite, Chromium/Electron/Code `--disable-gpu-sandbox`, idle daemon masking, guest `/etc/asound.conf`,
 *    atomic `/etc/resolv.conf` DNS hot-sync, Save/Restore Config Snapshot).
 * 4. Wine, FEXCore, Box64 & Persistent Shader/JIT Caches (Safe/Balanced/Turbo presets, builtin
 *    `winevulkan`/`vulkan-1` guard, fast internal cache paths, and real byte-exact cache cleanup).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MasterBreakthroughAuditTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // =========================================================================
    // PILLAR 1: QEMU SOURCE-LEVEL BREAKTHROUGHS
    // =========================================================================

    @Test
    fun qemuDynamicTcgTbSize_scalesWithDeviceRamSafely() {
        assertEquals(128, QemuCommandBuilder.computeDynamicTcgTbSizeMb(4096))
        assertEquals(256, QemuCommandBuilder.computeDynamicTcgTbSizeMb(6144))
        assertEquals(384, QemuCommandBuilder.computeDynamicTcgTbSizeMb(8192))
        assertEquals(512, QemuCommandBuilder.computeDynamicTcgTbSizeMb(12288))
    }

    @Test
    fun qemuBigCoreSmpCap_neverOversubscribesEfficiencyCores() {
        val octaDefault = QemuCommandBuilder.computeBigCoreSmpCap(hostTotalCores = 8)
        assertEquals(4, octaDefault.cores)
        assertEquals("cores=4,threads=1,sockets=1", octaDefault.toQemuSmpArg())

        val detectedBig = QemuCommandBuilder.computeBigCoreSmpCap(
            hostTotalCores = 8,
            detectedPerformanceCores = 5
        )
        assertEquals(5, detectedBig.cores)

        val quadHost = QemuCommandBuilder.computeBigCoreSmpCap(hostTotalCores = 4)
        assertEquals(3, quadHost.cores)
    }

    @Test
    fun qemuStorageRecommendation_modernVirtioScsi_withLegacyIdeAhciAndWin11Arm64Nvme() {
        assertEquals(
            "virtio-scsi",
            QemuCommandBuilder.recommendModernStorageController("Linux", "Ubuntu 24.04", QemuCommandBuilder.ARCH_X86_64)
        )
        assertEquals(
            "virtio-scsi",
            QemuCommandBuilder.recommendModernStorageController("Windows", "Windows 11", QemuCommandBuilder.ARCH_X86_64)
        )
        assertEquals(
            "nvme",
            QemuCommandBuilder.recommendModernStorageController("Windows", "Windows 11", QemuCommandBuilder.ARCH_AARCH64)
        )
        assertEquals(
            "ide",
            QemuCommandBuilder.recommendModernStorageController("Windows", "Windows XP", QemuCommandBuilder.ARCH_X86_64)
        )
        assertEquals(
            "ahci",
            QemuCommandBuilder.recommendModernStorageController("Windows", "Windows 7", QemuCommandBuilder.ARCH_X86_64)
        )
        assertEquals(
            "ide",
            QemuCommandBuilder.recommendModernStorageController("DOS", "FreeDOS", QemuCommandBuilder.ARCH_X86_64)
        )
    }

    @Test
    fun qemuCommandBuilder_emitsVirtioScsiTrim_paAudioBridge_virtio9p_andMountHelper() {
        val diskFile = tempFolder.newFile("modern_linux.qcow2")
        val sharedDir = tempFolder.newFolder("shared_android")
        val vm = VirtualMachineEntity(
            id = 42,
            name = "Ubuntu ARM64",
            osFamily = "Linux",
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = diskFile.toURI().toString(),
            primaryImageName = diskFile.name,
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L,
            storageController = "virtio-scsi",
            audioBackend = "pa",
            audioDevice = "intel-hda",
            tcgTbSizeMb = 0
        )

        val cmd = QemuCommandBuilder.buildCommand(
            vm = vm,
            nativeLibraryDir = tempFolder.root.absolutePath,
            kvmAccessible = false,
            primaryImagePath = diskFile.absolutePath,
            sharedFolderHostPath = sharedDir.absolutePath,
            availableHostRamMb = 12288
        ).joinToString(" ")

        assertTrue("Expected dynamic 512 MiB TB-cache on 12 GB host: $cmd", cmd.contains("tb-size=512"))
        assertTrue("Expected virtio-scsi-pci controller: $cmd", cmd.contains("virtio-scsi-pci"))
        assertTrue("Expected scsi-hd drive attachment: $cmd", cmd.contains("scsi-hd"))
        assertTrue("Expected auto-TRIM discard=unmap: $cmd", cmd.contains("discard=unmap"))
        assertTrue("Expected detect-zeroes=unmap: $cmd", cmd.contains("detect-zeroes=unmap"))
        assertTrue("Expected PulseAudio audiodev pa,id=snd0: $cmd", cmd.contains("-audiodev pa,id=snd0"))
        assertTrue("Expected virtio-9p-pci hostshare: $cmd", cmd.contains("virtio-9p-pci"))

        val mountCmd = QemuCommandBuilder.buildVirtio9pGuestMountCommand()
        assertEquals(
            "mkdir -p /mnt/android && mount -t 9p -o trans=virtio,version=9p2000.L hostshare /mnt/android",
            mountCmd
        )
    }

    @Test
    fun qmpSnapshotManager_buildsValidSaveLoadDeleteCommands() {
        val mgr = QemuLiveSnapshotManager(tempFolder.root)
        val saveJson = mgr.buildQmpSaveVmStateCommand("warm_slot_1")
        val loadJson = mgr.buildQmpLoadVmStateCommand("warm_slot_1")
        val delJson = mgr.buildQmpDeleteVmStateCommand("warm_slot_1")

        assertTrue(saveJson.contains("savevm warm_slot_1"))
        assertTrue(loadJson.contains("loadvm warm_slot_1"))
        assertTrue(delJson.contains("delvm warm_slot_1"))
    }

    @Test
    fun qemuHypervisorOrchestrator_emitsUnmockedTier0AndTier1BadgesAndAdvisor() {
        val orchestrator = QemuHypervisorOrchestrator(tempFolder.root)
        val noKvmFile = File(tempFolder.root, "missing_kvm")
        val noGunyahFile = File(tempFolder.root, "missing_gunyah")

        val tier1Probe = orchestrator.probeHypervisorHost(
            kvmDeviceFile = noKvmFile,
            gunyahDeviceFile = noGunyahFile,
            avfFeaturePresent = false
        )
        assertEquals(QemuHypervisorOrchestrator.HypervisorTier.MTTCG_TURBO, tier1Probe.recommendedTier)
        assertFalse(tier1Probe.recommendedTier.isTierZeroHardware)
        assertTrue(tier1Probe.recommendedTier.tierBadgeLabel.contains("Tier 1"))

        val tier0Probe = orchestrator.probeHypervisorHost(
            kvmDeviceFile = noKvmFile,
            gunyahDeviceFile = noGunyahFile,
            avfFeaturePresent = true
        )
        assertEquals(QemuHypervisorOrchestrator.HypervisorTier.ANDROID_AVF_PKVM, tier0Probe.recommendedTier)
        assertTrue(tier0Probe.recommendedTier.isTierZeroHardware)
        assertTrue(tier0Probe.recommendedTier.tierBadgeLabel.contains("Tier 0"))

        val advisor = orchestrator.buildAdvisorRecommendation(
            probe = tier1Probe,
            availableHostRamMb = 8192,
            osFamily = "Linux",
            osHint = "Debian 12",
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            detectedPerformanceCores = 4
        )
        assertEquals(384, advisor.recommendedTbSizeMb)
        assertEquals(4, advisor.recommendedBigCoreSmp.cores)
        assertEquals("virtio-scsi", advisor.recommendedStorage)
        assertTrue(advisor.virtio9pMountCmd.contains("/mnt/android"))
    }

    // =========================================================================
    // PILLAR 2: EMBEDDED X11 SERVER (DPMS 1.1, DIRTY-RECTS, DEBOUNCED RANDR)
    // =========================================================================

    private fun pad4(len: Int): Int = (4 - (len and 3)) and 3

    private fun writeX11Request(out: OutputStream, opcode: Int, dataByte: Int, body: ByteArray = ByteArray(0)) {
        val paddedLen = body.size + pad4(body.size)
        val totalBytes = 4 + paddedLen
        val buf = ByteBuffer.allocate(totalBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(opcode.toByte())
        buf.put(dataByte.toByte())
        buf.putShort((totalBytes / 4).toShort())
        if (body.isNotEmpty()) buf.put(body)
        out.write(buf.array())
        out.flush()
    }

    private fun readX11Reply(dis: DataInputStream, expectedSeq: Int): Pair<ByteArray, ByteArray> {
        while (true) {
            val header = ByteArray(32)
            dis.readFully(header)
            val type = header[0].toInt() and 0xFF
            if (type == 1) {
                val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                val seq = bb.getShort(2).toInt() and 0xFFFF
                val words = bb.getInt(4)
                val payload = ByteArray(words * 4)
                if (payload.isNotEmpty()) dis.readFully(payload)
                assertEquals("X11 reply sequence mismatch", expectedSeq and 0xFFFF, seq)
                return header to payload
            } else {
                assertTrue("Unexpected X11 Error packet (err=${header[1]})", type != 0)
            }
        }
    }

    @Test
    fun x11Server_supportsLiveDpms11Extension_dirtyRectTracking_andDebouncedResize() {
        val displayNum = ServerSocket(0).use { sock ->
            val port = sock.localPort
            if (port > 6000) port - 6000 else 68
        }
        val server = WinlatorXServer(displayNumber = displayNum, screenWidth = 1280, screenHeight = 720)
        assertTrue("X11 server failed to start on display :$displayNum", server.start())
        try {
            // 1. Live loopback X11 connection + DPMS 1.1 wire protocol verification
            Socket("127.0.0.1", 6000 + displayNum).use { sock ->
                sock.soTimeout = 5000
                val out = sock.getOutputStream()
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))

                // Client setup handshake (LSB, X11.0)
                val setup = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                setup.put('l'.code.toByte())
                setup.put(0)
                setup.putShort(11)
                setup.putShort(0)
                setup.putShort(0)
                setup.putShort(0)
                setup.putShort(0)
                out.write(setup.array())
                out.flush()

                val setupHdr = ByteArray(8)
                dis.readFully(setupHdr)
                assertEquals(1, setupHdr[0].toInt() and 0xFF)
                val extraWords = ByteBuffer.wrap(setupHdr).order(ByteOrder.LITTLE_ENDIAN).getShort(6).toInt() and 0xFFFF
                val setupBody = ByteArray(extraWords * 4)
                dis.readFully(setupBody)

                var seq = 0

                // QueryExtension("DPMS") -> opcode 98
                val dpmsName = "DPMS".toByteArray(Charsets.ISO_8859_1)
                val qeBody = ByteBuffer.allocate(4 + dpmsName.size + pad4(dpmsName.size)).order(ByteOrder.LITTLE_ENDIAN)
                qeBody.putShort(dpmsName.size.toShort())
                qeBody.putShort(0)
                qeBody.put(dpmsName)
                writeX11Request(out, 98, 0, qeBody.array())
                seq++
                val (qeHdr, _) = readX11Reply(dis, seq)
                assertEquals("DPMS must be present", 1, qeHdr[8].toInt() and 0xFF)
                val dpmsMajor = qeHdr[9].toInt() and 0xFF
                assertEquals(WinlatorXServer.DPMS_OPCODE, dpmsMajor)

                // DPMSGetVersion (minor 0) -> major=1, minor=1
                val verBody = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort(1).putShort(1).array()
                writeX11Request(out, dpmsMajor, 0, verBody)
                seq++
                val (verHdr, _) = readX11Reply(dis, seq)
                val verBb = ByteBuffer.wrap(verHdr).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(1, verBb.getShort(8).toInt() and 0xFFFF)
                assertEquals(1, verBb.getShort(10).toInt() and 0xFFFF)

                // DPMSCapable (minor 1) -> capable=0 (prevents screensaver blanking)
                writeX11Request(out, dpmsMajor, 1)
                seq++
                val (capHdr, _) = readX11Reply(dis, seq)
                assertEquals(0, capHdr[8].toInt() and 0xFF)

                // DPMSGetTimeouts (minor 2) -> 0/0/0
                writeX11Request(out, dpmsMajor, 2)
                seq++
                val (toHdr, _) = readX11Reply(dis, seq)
                val toBb = ByteBuffer.wrap(toHdr).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(0, toBb.getShort(8).toInt() and 0xFFFF)
                assertEquals(0, toBb.getShort(10).toInt() and 0xFFFF)
                assertEquals(0, toBb.getShort(12).toInt() and 0xFFFF)

                // DPMSInfo (minor 7) -> powerLevel=0 (DPMSModeOn), state=0 (disabled)
                writeX11Request(out, dpmsMajor, 7)
                seq++
                val (infoHdr, _) = readX11Reply(dis, seq)
                val infoBb = ByteBuffer.wrap(infoHdr).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(0, infoBb.getShort(8).toInt() and 0xFFFF)
                assertEquals(0, infoHdr[10].toInt() and 0xFF)
            }

            // 2. Dirty-rectangle union tracking & reset
            server.markDirtyRect(10, 20, 100, 50)
            server.markDirtyRect(80, 40, 200, 120)
            val dirty = server.consumeDirtyRectSnapshot()
            assertNotNull(dirty)
            assertEquals(10, dirty!!.left)
            assertEquals(20, dirty.top)
            assertEquals(280, dirty.right)
            assertEquals(160, dirty.bottom)
            assertNull("Dirty rect should clear after consume", server.consumeDirtyRectSnapshot())
            assertTrue(server.totalDirtyBlitUpdates() >= 2L)

            // 3. Debounced RANDR resize settles on the final target resolution
            server.scheduleDebouncedResizeScreen(1920, 1080, settleWindowMs = 60L)
            server.scheduleDebouncedResizeScreen(3440, 1440, settleWindowMs = 60L)
            Thread.sleep(220L)
            assertEquals(3440, server.screenWidth)
            assertEquals(1440, server.screenHeight)
        } finally {
            server.stop()
        }
    }

    // =========================================================================
    // PILLAR 3: ANDROID 15/16 PROOT, XFCE 4.20 & LIVE BRIDGES
    // =========================================================================

    @Test
    fun linuxSessionScript_hasXfconfdRaceGuard_5RestartSupervision_readableKgsl_andMozShmNoSeals() {
        val rootfs = tempFolder.newFolder("ubuntu_rootfs")
        val scriptFile = SnapLinuxDesktopSessionManager.writeDesktopSessionScript(
            distroRoot = rootfs,
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            isAdrenoGpu = true
        )
        val script = scriptFile.readText()

        assertTrue("Expected xfconf-query -l guard in _ensure_xfconfd", script.contains("xfconf-query -l"))
        assertTrue("Expected pgrep -x xfconfd guard in _ensure_xfconfd", script.contains("pgrep -x xfconfd"))
        assertTrue("Expected max 5 restarts supervision cap for xfwm4", script.contains("\"\\\$_wm_respawns\" -lt 5") || script.contains("\"\$_wm_respawns\" -lt 5"))
        assertTrue("Expected max 5 restarts supervision cap for panel", script.contains("\"\\\$_panel_respawns\" -lt 5") || script.contains("\"\$_panel_respawns\" -lt 5"))
        assertTrue("Expected max 5 restarts supervision cap for xfdesktop", script.contains("\"\\\$_desktop_respawns\" -lt 5") || script.contains("\"\$_desktop_respawns\" -lt 5"))
        assertTrue("Expected 1s cooldown in supervision loop", script.contains("sleep 1"))
        assertTrue("Expected clean trap signal handler", script.contains("trap '_SNAP_STOPPING=1;"))
        assertTrue("Expected readable /dev/kgsl-3d0 check", script.contains("[ -r /dev/kgsl-3d0 ]"))
        assertFalse("Must NOT use plain -e existence check for /dev/kgsl-3d0", script.contains("[ -e /dev/kgsl-3d0 ]"))
        assertTrue("Expected MOZ_SHM_NO_SEALS=1 for Android PRoot Firefox", script.contains("export MOZ_SHM_NO_SEALS=\"1\""))
    }

    @Test
    fun powerOsSuite_xfce420RgbaXml_monitor1Rewrite_wrappers_andIdleDaemonMasking() {
        val rootfs = tempFolder.newFolder("debian_rootfs")
        val xml = SnapLinuxPowerOsSuiteEngine.generateBorderlessXfdesktopXml("/usr/share/backgrounds/snap.png")

        assertTrue("XFCE 4.20 requires rgba1 double array", xml.contains("name=\"rgba1\""))
        assertTrue("XFCE 4.20 requires rgba2 double array", xml.contains("name=\"rgba2\""))
        assertFalse("Must never hardcode monitor1", xml.contains("monitor1"))
        assertTrue("Generated XML must be well-formed", SnapLinuxPowerOsSuiteEngine.validateXmlWellFormed(xml))

        // Verify ensureSnapMonitorXfdesktopXmlIfNeeded rewrites stale monitor1 XML
        val staleFile = File(rootfs, "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-desktop.xml")
        staleFile.parentFile?.mkdirs()
        staleFile.writeText("<channel name=\"xfce4-desktop\"><property name=\"monitor1\" type=\"empty\"/></channel>")
        val rewritten = SnapLinuxPowerOsSuiteEngine.ensureSnapMonitorXfdesktopXmlIfNeeded(rootfs, "/usr/share/backgrounds/snap.png")
        assertTrue("Expected stale monitor1 XML to be rewritten", rewritten)
        val updatedXml = staleFile.readText()
        assertFalse(updatedXml.contains("monitor1"))
        assertTrue(updatedXml.contains("rgba1"))
        assertTrue(updatedXml.contains("rgba2"))

        // Verify wrappers & idle daemon masking
        SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(rootfs)
        val firefoxWrapper = File(rootfs, "usr/local/bin/firefox").readText()
        val chromiumWrapper = File(rootfs, "usr/local/bin/chromium").readText()
        val electronWrapper = File(rootfs, "usr/local/bin/electron").readText()
        val codeWrapper = File(rootfs, "usr/local/bin/code").readText()
        val gpuRun = File(rootfs, "usr/local/bin/snap-gpu-run").readText()
        val gpuCheck = File(rootfs, "usr/local/bin/snap-gpu-check").readText()

        assertTrue(firefoxWrapper.contains("MOZ_SHM_NO_SEALS=1"))
        assertTrue(chromiumWrapper.contains("--disable-gpu-sandbox"))
        assertTrue(chromiumWrapper.contains("--no-sandbox"))
        assertTrue(chromiumWrapper.contains("--disable-dev-shm-usage"))
        assertTrue(electronWrapper.contains("--disable-gpu-sandbox"))
        assertTrue(codeWrapper.contains("--disable-gpu-sandbox"))
        assertTrue(gpuRun.contains("[ -r /dev/kgsl-3d0 ]"))
        assertTrue(gpuCheck.contains("[ -r /dev/kgsl-3d0 ]"))

        SnapLinuxPowerOsSuiteEngine.disableIdleProotBackgroundDaemons(rootfs)
        val tumblerdService = File(rootfs, "root/.local/share/dbus-1/services/org.freedesktop.thumbnails.Thumbnailer1.service")
        val lightLockerAutostart = File(rootfs, "root/.config/autostart/light-locker.desktop")
        assertTrue("tumblerd D-Bus mask must exist", tumblerdService.isFile)
        assertTrue(tumblerdService.readText().contains("Exec=/bin/true"))
        assertTrue("light-locker autostart mask must exist", lightLockerAutostart.isFile)
        assertTrue(lightLockerAutostart.readText().contains("Hidden=true"))
    }

    @Test
    fun guestAlsaConfig_liveDnsHotSync_andContainerConfigSnapshotRoundTrip() {
        val rootfs = tempFolder.newFolder("bridges_rootfs")

        // 1. Guest /etc/asound.conf -> PulseAudio bridge
        WineAudioBridgeServer.writeGuestAlsaConfig(rootfs, "127.0.0.1:4713", audioEnabled = true)
        val asoundText = File(rootfs, "etc/asound.conf").readText()
        assertTrue(asoundText.contains("type pulse"))
        assertTrue(asoundText.contains("tcp:127.0.0.1:4713"))

        // 2. Atomic live DNS hot-sync -> /etc/resolv.conf
        SnapLinuxDesktopSessionManager.writeGuestResolvConfAtomic(rootfs, listOf("1.1.1.1", "8.8.8.8"))
        val resolvText = File(rootfs, "etc/resolv.conf").readText()
        assertTrue(resolvText.contains("nameserver 1.1.1.1"))
        assertTrue(resolvText.contains("nameserver 8.8.8.8"))

        // 3. Save/Restore Config Snapshot round-trip
        val containerDir = tempFolder.newFolder("container_snap")
        val original = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
            containerId = "container_snap",
            name = "Ubuntu Snap",
            distroId = "ubuntu",
            screenWidth = 1920,
            screenHeight = 1080,
            dpi = 144,
            gpuBackend = SnapLinuxContainerConfigStore.LinuxGpuBackend.TURNIP_ZINK
        )
        SnapLinuxContainerConfigStore.saveConfig(containerDir, original)
        SnapLinuxContainerConfigStore.saveConfigSnapshot(containerDir, original)
        assertTrue(SnapLinuxContainerConfigStore.hasConfigSnapshot(containerDir))

        val broken = original.copy(
            screenWidth = 800,
            screenHeight = 600,
            dpi = 96,
            gpuBackend = SnapLinuxContainerConfigStore.LinuxGpuBackend.LLVMPIPE_SAFE
        )
        SnapLinuxContainerConfigStore.saveConfig(containerDir, broken)
        assertEquals(800, SnapLinuxContainerConfigStore.loadConfig(containerDir)!!.screenWidth)

        val restored = SnapLinuxContainerConfigStore.restoreConfigSnapshot(containerDir)
        assertNotNull(restored)
        assertEquals(1920, restored!!.screenWidth)
        assertEquals(144, restored.dpi)
        assertEquals(SnapLinuxContainerConfigStore.LinuxGpuBackend.TURNIP_ZINK, restored.gpuBackend)
        assertEquals(1920, SnapLinuxContainerConfigStore.loadConfig(containerDir)!!.screenWidth)
    }

    // =========================================================================
    // PILLAR 4: WINE TRANSLATOR PRESETS, VULKAN GUARD & REAL CACHE CLEANER
    // =========================================================================

    @Test
    fun wineProfileEngine_safeBalancedTurboPresets_vulkanGuard_andRealCacheCleaner() {
        val filesRoot = tempFolder.newFolder("wine_files")
        val cacheRoot = tempFolder.newFolder("wine_cache")
        val prefixDir = File(filesRoot, "wine_containers/ctr_game").apply { mkdirs() }

        val engine = WineProfileEngine(filesRoot)
        val displayHost = SnapDisplayHost(filesRoot)
        val gpuMgr = GpuDriverManager(filesRoot)
        val baseProfile = WineProfileEngine.PerAppWineFexProfile(
            executableKey = "game.exe",
            displayName = "Game"
        )

        // Safe preset
        val safeProfile = WineProfileEngine.applyTranslatorPreset(baseProfile, WineProfileEngine.TranslatorPerfTier.SAFE)
        assertTrue(safeProfile.fexTsoEnabled)
        assertFalse(safeProfile.fexMultiblock)
        assertEquals(WineProfileEngine.FexSmcChecksMode.FULL, safeProfile.fexSmcChecks)
        val safeEnv = engine.buildProfileEnvironment("ctr_game", prefixDir, safeProfile, displayHost, gpuMgr).env
        assertEquals("1", safeEnv["FEX_TSOENABLED"])
        assertEquals("0", safeEnv["FEX_MULTIBLOCK"])
        assertEquals("2", safeEnv["BOX64_DYNAREC_STRONGMEM"])
        assertEquals("0", safeEnv["BOX64_DYNAREC_BIGBLOCK"])

        // Turbo preset
        val turboProfile = WineProfileEngine.applyTranslatorPreset(baseProfile, WineProfileEngine.TranslatorPerfTier.TURBO)
        assertFalse(turboProfile.fexTsoEnabled)
        assertTrue(turboProfile.fexMultiblock)
        assertEquals(WineProfileEngine.FexSmcChecksMode.NONE, turboProfile.fexSmcChecks)
        val turboEnv = engine.buildProfileEnvironment("ctr_game", prefixDir, turboProfile, displayHost, gpuMgr).env
        assertEquals("0", turboEnv["FEX_TSOENABLED"])
        assertEquals("1", turboEnv["FEX_MULTIBLOCK"])
        assertEquals("0", turboEnv["BOX64_DYNAREC_STRONGMEM"])
        assertEquals("3", turboEnv["BOX64_DYNAREC_BIGBLOCK"])

        // Persistent fast internal cache env vars
        assertNotNull(turboEnv["DXVK_STATE_CACHE_PATH"])
        assertNotNull(turboEnv["VKD3D_SHADER_CACHE_PATH"])
        assertNotNull(turboEnv["MESA_SHADER_CACHE_DIR"])
        assertNotNull(turboEnv["FEX_DISKCACHE_PATH"])
        assertNotNull(turboEnv["BOX64_DYNAREC_CACHE_DIR"])

        // Builtin winevulkan / vulkan-1 guard never lets them become disabled (=d) or native (=n)
        val guarded = WineProfileEngine.ensureBuiltinVulkanOverrides("d3d11=n;winevulkan=d;vulkan-1=n")
        assertTrue(guarded.contains("d3d11=n"))
        assertTrue(guarded.contains("winevulkan=b"))
        assertTrue(guarded.contains("vulkan-1=b"))
        assertFalse(guarded.contains("winevulkan=d"))

        // Real cache measurement & one-tap cleanup across DXVK, VKD3D, Mesa, FEX, Box64
        val f1 = File(prefixDir, "shader_cache/dxvk/game.dxvk-cache").apply { parentFile?.mkdirs(); writeBytes(ByteArray(4096) { 1 }) }
        val f2 = File(prefixDir, "shader_cache/vkd3d/pipelines.bin").apply { parentFile?.mkdirs(); writeBytes(ByteArray(2048) { 2 }) }
        val f3 = File(filesRoot, "mesa_shader_cache/shader.bin").apply { parentFile?.mkdirs(); writeBytes(ByteArray(1024) { 3 }) }
        val f4 = File(filesRoot, "fex_disk_cache/code.fex").apply { parentFile?.mkdirs(); writeBytes(ByteArray(8192) { 4 }) }
        val f5 = File(filesRoot, "box64_jit_cache/block.bin").apply { parentFile?.mkdirs(); writeBytes(ByteArray(512) { 5 }) }
        val f6 = File(cacheRoot, "mesa_shader_cache/tmp.bin").apply { parentFile?.mkdirs(); writeBytes(ByteArray(256) { 6 }) }
        val expectedBytes = 4096L + 2048L + 1024L + 8192L + 512L + 256L

        assertEquals(expectedBytes, WineProfileEngine.measureAllTranslatorAndShaderCacheBytes(filesRoot, cacheRoot))
        val cleared = WineProfileEngine.clearAllTranslatorAndShaderCaches(filesRoot, cacheRoot)
        assertEquals(6, cleared.filesDeleted)
        assertEquals(expectedBytes, cleared.bytesReclaimed)
        assertFalse(f1.exists())
        assertFalse(f2.exists())
        assertFalse(f3.exists())
        assertFalse(f4.exists())
        assertFalse(f5.exists())
        assertFalse(f6.exists())
        assertEquals(0L, WineProfileEngine.measureAllTranslatorAndShaderCacheBytes(filesRoot, cacheRoot))
    }
}
