package com.ruralerides.snapvm

import com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.QemuCapabilities
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuVmBundleManager
import com.ruralerides.snapvm.engine.SnapCrossEngineFabric
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapLinuxWorkstationToolsEngine
import com.ruralerides.snapvm.engine.SnapResourceFocusEngine
import com.ruralerides.snapvm.engine.VulkanCapabilityProber
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.WineAppProfileStore
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WinePeAutopsyEngine
import com.ruralerides.snapvm.engine.WinePerformanceManager
import com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine
import com.ruralerides.snapvm.engine.WinlatorXServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Unmocked JVM, binary-format, and POSIX `sh -n` verification suite for the
 * 7-Phase SnapVM Studio Architecture, Performance & Forensic Master Pass.
 */
class MasterHardeningPassTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun assertPosixShellSyntaxValid(scriptBody: String, label: String) {
        val scriptFile = tempFolder.newFile("${label}_${System.nanoTime()}.sh")
        scriptFile.writeText(scriptBody, Charsets.UTF_8)
        val proc = ProcessBuilder("/bin/sh", "-n", scriptFile.absolutePath)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        val exit = proc.waitFor()
        assertEquals("POSIX sh -n failed for $label:\n$output", 0, exit)
    }

    // =========================================================================
    // PHASE 1: ALL-BIG-CORE CPU TOPOLOGY, VULKAN VENDORID & SNAPGOVERNOR OOM
    // =========================================================================

    @Test
    fun phase1_snapdragon8EliteAllBigCoreTopologyNeverTrapsOnTwoCores() {
        // Snapdragon 8 Elite (2x 4.32 GHz Oryon Prime + 6x 3.53 GHz Oryon Performance)
        val freqs = mapOf(
            0 to 3_532_800L, 1 to 3_532_800L, 2 to 3_532_800L,
            3 to 3_532_800L, 4 to 3_532_800L, 5 to 3_532_800L,
            6 to 4_320_000L, 7 to 4_320_000L
        )
        val capacities = mapOf(
            0 to 820, 1 to 820, 2 to 820, 3 to 820, 4 to 820, 5 to 820,
            6 to 1024, 7 to 1024
        )
        val topo = WineSyncAndTopologyEngine.probeCpuTopology(
            freqOverridesKhz = freqs,
            capacityOverrides = capacities,
            cpuPartOverrides = (0..7).associateWith { "0x001" }
        )
        assertEquals(8, topo.allCores.size)
        assertTrue("8 Elite must have 0 efficiency cores", topo.efficiencyCores.isEmpty())
        assertTrue("Must allocate at least 7 big cores, got ${topo.recommendedCores}", topo.recommendedCores.size >= 7)
        assertFalse("Must NOT trap 8-core flagship on 2 cores", topo.wineCpuTopology.startsWith("2:"))
    }

    @Test
    fun phase1_classicBigLittleMidrCortexA55SeparatesEfficiencyCores() {
        val freqs = mapOf(
            0 to 1_804_800L, 1 to 1_804_800L, 2 to 1_804_800L, 3 to 1_804_800L,
            4 to 2_803_200L, 5 to 2_803_200L, 6 to 2_803_200L, 7 to 3_187_200L
        )
        val parts = mapOf(
            0 to "0xd05", 1 to "0xd05", 2 to "0xd05", 3 to "0xd05", // Cortex-A55 LITTLE
            4 to "0xd47", 5 to "0xd47", 6 to "0xd47", 7 to "0xd48"
        )
        val topo = WineSyncAndTopologyEngine.probeCpuTopology(
            freqOverridesKhz = freqs,
            capacityOverrides = mapOf(0 to 320, 1 to 320, 2 to 320, 3 to 320, 4 to 800, 5 to 800, 6 to 800, 7 to 1024),
            cpuPartOverrides = parts
        )
        assertEquals(listOf(0, 1, 2, 3), topo.efficiencyCores)
        assertEquals(listOf(4, 5, 6, 7), topo.recommendedCores)
    }

    @Test
    fun phase1_vulkanVendorIdClassificationAndTurnipLdLibraryPathStripping() {
        val maliJson = """{"available":true,"vendorId":5045,"deviceId":123,"deviceName":"Mali-G720-Immortalis MC12","apiVersion":"1.3.256","textureCompressionBC":false,"extensions":["VK_KHR_dynamic_rendering","VK_EXT_descriptor_indexing"]}"""
        val parsed = VulkanCapabilityProber.parseNativeVulkanProbeJson(maliJson)
        assertNotNull(parsed)
        assertEquals(0x13B5, parsed!!.vendorId)
        assertEquals(
            VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS,
            VulkanCapabilityProber.classifyGpuFamilyFromVendorAndName(parsed.vendorId, parsed.deviceName, hasKgsl3d0 = false)
        )
        assertEquals(
            VulkanCapabilityProber.GpuFamily.ADRENO_8XX,
            VulkanCapabilityProber.classifyGpuFamilyFromVendorAndName(0x5143, "Adreno (TM) 830", hasKgsl3d0 = true)
        )
        assertEquals(
            VulkanCapabilityProber.GpuFamily.XCLIPSE_RDNA,
            VulkanCapabilityProber.classifyGpuFamilyFromVendorAndName(0x144D, "Samsung Xclipse 940", hasKgsl3d0 = false)
        )
        assertEquals(
            VulkanCapabilityProber.GpuFamily.POWERVR,
            VulkanCapabilityProber.classifyGpuFamilyFromVendorAndName(0x1010, "PowerVR D-Series", hasKgsl3d0 = false)
        )

        val env = mutableMapOf(
            "LD_LIBRARY_PATH" to "/data/user/0/app/files/adrenotools/turnip_25/lib:/data/user/0/app/files/bionic_arm64_sysroot/usr/lib:/system/lib64",
            "SNAPVM_GPU_DRIVER_EXTRA_LD_PATH" to "/data/user/0/app/files/turnip"
        )
        WineEngineFutureGuard.stripTurnipPathsFromLdLibraryPath(env)
        assertFalse(env["LD_LIBRARY_PATH"]!!.contains("turnip", ignoreCase = true))
        assertFalse(env["LD_LIBRARY_PATH"]!!.contains("adrenotools", ignoreCase = true))
        assertTrue(env["LD_LIBRARY_PATH"]!!.contains("bionic_arm64_sysroot"))
        assertNull(env["SNAPVM_GPU_DRIVER_EXTRA_LD_PATH"])
    }

    @Test
    fun phase1_snapGovernorMeminfoAndOomShieldReclaim() {
        val fakeMeminfo = tempFolder.newFile("fake_meminfo")
        fakeMeminfo.writeText(
            """
            MemTotal:       12288000 kB
            MemFree:          180000 kB
            MemAvailable:     512000 kB
            Cached:           400000 kB
            """.trimIndent()
        )
        val headroom = SnapResourceFocusEngine.readHostMemoryHeadroom(fakeMeminfo)
        assertEquals(500, headroom.memAvailableMb)
        assertEquals(12000, headroom.memTotalMb)

        val eval = SnapResourceFocusEngine.evaluateOomShield(
            memAvailableMb = headroom.memAvailableMb,
            memTotalMb = headroom.memTotalMb
        )
        assertEquals(SnapResourceFocusEngine.MemoryPressureLevel.CRITICAL, eval.pressure)
        assertTrue(eval.shouldPurgeCaches)
        assertTrue(eval.shouldShrinkQemuBalloon)
        assertNotNull(eval.warningMessage)

        // API 28–37 capability matrix safety
        assertFalse(SnapResourceFocusEngine.evaluateCapabilities(28).supportsThermalStatusApi)
        assertTrue(SnapResourceFocusEngine.evaluateCapabilities(31).supportsAdpfHintApi)
    }

    // =========================================================================
    // PHASE 2: 4-TIER SYNC, REAL BINARY PE32+ PARSER & CRASH AUTOPSY
    // =========================================================================

    @Test
    fun phase2_fourTierSyncWaterfallRespectsLiveSyscallAndRaisedNofile() {
        val noNtsync = File(tempFolder.root, "no_ntsync_dev")
        val fsyncProbe = WineSyncAndTopologyEngine.probeKernelSync(
            ntsyncDeviceFile = noNtsync,
            rlimitNoFileOverride = 65_536L,
            futexWaitvSyscallOverride = true
        )
        assertEquals(WineSyncAndTopologyEngine.ActiveSyncMode.FSYNC, fsyncProbe.activeMode)

        val esyncProbe = WineSyncAndTopologyEngine.probeKernelSync(
            ntsyncDeviceFile = noNtsync,
            rlimitNoFileOverride = 32_768L,
            futexWaitvSyscallOverride = false
        )
        assertEquals(WineSyncAndTopologyEngine.ActiveSyncMode.ESYNC, esyncProbe.activeMode)

        val serverProbe = WineSyncAndTopologyEngine.probeKernelSync(
            ntsyncDeviceFile = noNtsync,
            rlimitNoFileOverride = 4_096L,
            futexWaitvSyscallOverride = false
        )
        assertEquals(WineSyncAndTopologyEngine.ActiveSyncMode.SERVER, serverProbe.activeMode)
    }

    @Test
    fun phase2_nativeFutexWaitvSeccompGuardTest() {
        val seccompActive = WineSyncAndTopologyEngine.isAndroidSeccompActive()
        val probeResult = SnapMemoryHygieneBridge.probeFutexWaitvOrNull()
        if (seccompActive) {
            assertFalse("When seccomp is active, probeFutexWaitvOrNull must return false to prevent SIGSYS", probeResult == true)
        }
    }

    @Test
    fun phase2_realBinaryPe32PlusImportParserAndCrashAutopsy() {
        val appDir = tempFolder.newFolder("unity_game")
        val exeFile = File(appDir, "MyUnityGame.exe")
        exeFile.writeBytes(buildMinimalPe32PlusWithImports(listOf("UnityPlayer.dll", "vcruntime140.dll")))

        val report = WinePeAutopsyEngine.inspectExecutable(exeFile)
        assertTrue("Valid PE32+ header must parse", report.isValidPe)
        assertEquals(WinePeAutopsyEngine.PeArchitecture.X64, report.architecture)
        assertTrue("Imports must contain UnityPlayer.dll", report.importedDlls.any { it.equals("UnityPlayer.dll", ignoreCase = true) })
        assertTrue("Imports must contain vcruntime140.dll", report.importedDlls.any { it.equals("vcruntime140.dll", ignoreCase = true) })
        assertEquals(WinePeAutopsyEngine.DetectedEngine.UNITY, report.detectedEngine)

        val prefixDir = tempFolder.newFolder("wine_prefix_test")
        File(prefixDir, "drive_c/windows/system32").mkdirs()
        // Provide UnityPlayer.dll locally so ONLY vcruntime140.dll is missing
        File(appDir, "UnityPlayer.dll").writeBytes(byteArrayOf(0x4D, 0x5A))

        val autopsy = WinePeAutopsyEngine.analyzeCrash(
            exitCode = 0xC0000135.toInt(),
            exeFile = exeFile,
            prefixDir = prefixDir,
            stderrLines = listOf("0024:err:module:import_dll Library vcruntime140.dll not found")
        )
        assertEquals("0xC0000135", autopsy.ntStatusHex)
        assertTrue("Must pinpoint missing vcruntime140.dll", autopsy.missingDlls.any { it.equals("vcruntime140.dll", ignoreCase = true) })
        assertTrue("Must recommend Visual C++ runtime pack", autopsy.recommendedRuntimePack == "vcredist_2015_2022")

        val archAutopsy = WinePeAutopsyEngine.analyzeCrash(
            exitCode = 0xC000007B.toInt(),
            exeFile = exeFile,
            prefixDir = prefixDir
        )
        assertTrue(archAutopsy.archMismatch)
        assertEquals("0xC000007B", archAutopsy.ntStatusHex)
    }

    @Test
    fun phase2_lscpuShimWinSxSManifestAndTranslatorPresetsAndDllMerge() {
        val filesDir = tempFolder.newFolder("app_files")
        val binDir = WineSyncAndTopologyEngine.ensurePosixLscpuShim(filesDir)
        val shim = File(binDir, "lscpu")
        assertTrue(shim.isFile)
        assertPosixShellSyntaxValid(shim.readText(), "lscpu_shim")

        val prefixDir = tempFolder.newFolder("prefix_winsxs")
        val created = WineSyncAndTopologyEngine.ensureWinSxSComctl32Manifest(prefixDir)
        assertEquals(2, created)

        val turboBox64Env = mutableMapOf<String, String>()
        WinePerformanceManager.applyTranslatorAndCacheTuning(
            envMap = turboBox64Env,
            preset = WinePerformanceManager.TranslatorTunePreset.TURBO,
            prefixDir = prefixDir,
            isArm64EcFex = false
        )
        assertEquals("3", turboBox64Env["BOX64_DYNAREC_BIGBLOCK"])
        assertTrue(turboBox64Env["DXVK_STATE_CACHE_PATH"]!!.contains("dxvk"))

        val turboFexEnv = mutableMapOf<String, String>()
        WinePerformanceManager.applyTranslatorAndCacheTuning(
            envMap = turboFexEnv,
            preset = WinePerformanceManager.TranslatorTunePreset.TURBO,
            prefixDir = prefixDir,
            isArm64EcFex = true
        )
        assertEquals("0", turboFexEnv["FEX_TSOENABLED"])

        val merged = WineAppProfileStore.mergeDllOverridesReplacingConflicts("d3d11=n;msvcp140=n,b", "d3d11=b")
        assertTrue(merged.contains("d3d11=b"))
        assertTrue(merged.contains("msvcp140=n,b"))
    }

    // =========================================================================
    // PHASE 3: LINUX ZERO-COPY UNIX X11 + MIT-SHM & TRANSPORT READINESS
    // =========================================================================

    @Test
    fun phase3_linuxDesktopSessionPrefersUnixSocketMitShmAndPassesShellSyntax() {
        val unixScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            displayNumber = 10,
            pulseServerEndpoint = "127.0.0.1:4713",
            preferUnixSocket = true
        )
        assertTrue(unixScript.contains("export DISPLAY=\":10\""))
        assertTrue(unixScript.contains("export GDK_DISABLE_SHM=\"0\""))
        assertTrue(unixScript.contains("export QT_X11_NO_MITSHM=\"0\""))
        assertPosixShellSyntaxValid(unixScript, "linux_unix_mitshm_session")

        val readiness = WinlatorXServer.X11TransportReadiness(
            running = true,
            displayNumber = 12,
            tcpListening = true,
            abstractUnixListening = true,
            filesystemUnixListening = true,
            filesystemUnixSocketPath = "/tmp/.X11-unix/X12",
            mitShmReady = true,
            syncExtensionSupported = true,
            shapeExtensionSupported = true,
            dpmsExtensionSupported = true,
            randrExtensionSupported = true,
            preferredDisplayEnv = ":12"
        )
        assertTrue(readiness.running)
        assertEquals(12, readiness.displayNumber)
        assertTrue(readiness.syncExtensionSupported)
        assertTrue(readiness.shapeExtensionSupported)
        assertTrue(readiness.dpmsExtensionSupported)
        assertTrue(readiness.randrExtensionSupported)
    }

    // =========================================================================
    // PHASE 4: QEMU CAPABILITY FILTER, ANTI-BSOD VALIDATOR & COW SANDBOX
    // =========================================================================

    @Test
    fun phase4_qemuDeviceHelpParsingAndCapabilityFiltering() {
        val sampleHelp = """
            Storage devices:
            name "virtio-blk-pci", bus PCI, alias "virtio-blk"
            name "scsi-hd", bus SCSI
            Misc devices:
            name "virtio-rng-pci", bus PCI
        """.trimIndent()
        val parsed = QemuCommandBuilder.parseQemuDeviceHelpOutput(sampleHelp)
        assertTrue("virtio-blk-pci" in parsed)
        assertFalse("virtio-balloon-pci" in parsed)

        val caps = QemuCapabilities(
            supportedDisplayBackends = setOf("vnc"),
            supportedAudioBackends = setOf("wav"),
            supportedAccelerators = setOf("tcg"),
            supportedDevices = parsed,
            probeSucceeded = true
        )
        val rawArgs = listOf(
            "qemu-system-aarch64",
            "-device", "virtio-balloon-pci,free-page-reporting=on",
            "-device", "virtio-scsi-pci,id=scsi0",
            "-spice", "port=5930,disable-ticketing=on",
            "-device", "virtio-blk-pci,drive=drive0"
        )
        val filtered = QemuCommandBuilder.filterCommandArgsForCapabilities(rawArgs, caps)
        assertFalse(filtered.any { it.contains("virtio-balloon-pci") })
        assertFalse(filtered.any { it.contains("virtio-scsi-pci") })
        assertFalse(filtered.contains("-spice"))
        assertTrue(filtered.any { it.contains("virtio-blk-pci") })
    }

    @Test
    fun phase4_antiBsodValidatorCatchesConflictsAndAutoRepairs() {
        val badVm = VirtualMachineEntity(
            id = 42,
            name = "Broken Windows x64",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            ramLimitMb = 6144,
            cpuCores = 4,
            primaryImageUri = "/tmp/win.qcow2",
            primaryImageName = "win.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 1024L,
            cpuModel = "host",
            cpuExtraFlags = "+avx2,+sse4.2",
            uefiBiosUri = "/firmware/QEMU_EFI_aarch64.fd",
            customCliFlags = "-numa node,mem=2048M"
        )
        val badArgs = listOf(
            "qemu-system-x86_64",
            "-accel", "tcg,thread=multi",
            "-cpu", "host,+avx2",
            "-m", "6144",
            "-device", "qxl-vga",
            "-device", "virtio-gpu-pci",
            "-numa", "node,mem=2048M"
        )
        val report = QemuCommandBuilder.validateLaunchConfig(
            vm = badVm,
            commandArgs = badArgs,
            availableHostRamMb = 4096,
            uefiFirmwarePath = badVm.uefiBiosUri
        )
        assertFalse(report.valid)
        val codes = report.errors.map { it.code }.toSet()
        assertTrue("DUAL_PRIMARY_GPU_CONFLICT" in codes)
        assertTrue("BROKEN_NUMA_SPLIT" in codes)
        assertTrue("TCG_HOST_CPU_INVALID" in codes)
        assertTrue("TCG_UNSTABLE_AVX_FLAGS" in codes)
        assertTrue("FIRMWARE_ARCH_MISMATCH" in codes)
        assertTrue("RAM_EXCEEDS_HOST_HEADROOM" in codes)

        val (repaired, notes) = QemuCommandBuilder.autoRepairLaunchConfig(
            vm = badVm,
            isSoftwareTcg = true,
            availableHostRamMb = 4096
        )
        assertEquals("AUTO_FAST", repaired.cpuModel)
        assertFalse(repaired.cpuExtraFlags.contains("avx", ignoreCase = true))
        assertNull(repaired.uefiBiosUri)
        assertTrue(repaired.ramLimitMb <= 3276)
        assertTrue(notes.size >= 4)
    }

    @Test
    fun phase4_cowSandboxOverlayCommandsAndLifecycle() {
        val filesDir = tempFolder.newFolder("bundle_files")
        val createArgs = QemuVmBundleManager.buildCreateCowOverlayArgs(
            qemuImgBinaryPath = "/native/libqemu-img.so",
            baseDiskPath = "/disks/base.qcow2",
            overlayPath = "/vms/vm_7/disks/sandbox_overlay.qcow2",
            backingFormat = "qcow2"
        )
        assertEquals(
            listOf("/native/libqemu-img.so", "create", "-f", "qcow2", "-F", "qcow2", "-b", "/disks/base.qcow2", "/vms/vm_7/disks/sandbox_overlay.qcow2"),
            createArgs
        )
        val commitArgs = QemuVmBundleManager.buildCommitCowOverlayArgs(
            qemuImgBinaryPath = "/native/libqemu-img.so",
            overlayPath = "/vms/vm_7/disks/sandbox_overlay.qcow2"
        )
        assertEquals(listOf("/native/libqemu-img.so", "commit", "/vms/vm_7/disks/sandbox_overlay.qcow2"), commitArgs)

        QemuVmBundleManager.ensureBundleDirectories(filesDir, 7)
        val ov = QemuVmBundleManager.sandboxOverlayFile(filesDir, 7)
        ov.writeBytes(byteArrayOf(0x51, 0x46, 0x49, 0xFB.toByte()))
        assertTrue(QemuVmBundleManager.hasSandboxOverlay(filesDir, 7))
        assertTrue(QemuVmBundleManager.discardSandboxOverlay(filesDir, 7))
        assertFalse(QemuVmBundleManager.hasSandboxOverlay(filesDir, 7))
    }

    // =========================================================================
    // PHASE 5: PROOT PRE-WARMING, CROSS-ENGINE FABRIC & NESTED WAYLAND
    // =========================================================================

    @Test
    fun phase5_prootPreWarmCrossEngineFabricAndNestedWaylandScriptsPassShSyntax() {
        val preWarm = SnapLinuxHardeningAndProvisionEngine.buildProotPreWarmScript()
        assertTrue(preWarm.contains("ldconfig"))
        assertTrue(preWarm.contains("gio-querymodules"))
        assertTrue(preWarm.contains("fc-cache -f"))
        assertTrue(preWarm.contains("gdk-pixbuf-query-loaders"))
        assertPosixShellSyntaxValid(preWarm, "proot_prewarm")

        val westonCmd = SnapLinuxWorkstationToolsEngine.buildNestedWaylandWestonCommand(
            displayEnv = ":10",
            width = 1280,
            height = 720
        )
        assertTrue(westonCmd.contains("dpkg --configure -a"))
        assertTrue(westonCmd.contains("export PATH=/usr/local/sbin"))
        assertPosixShellSyntaxValid("#!/bin/sh\n$westonCmd\n", "nested_wayland_weston")

        val filesDir = tempFolder.newFolder("fabric_files")
        val distroRoot = tempFolder.newFolder("fabric_linux_root")
        val helper = SnapCrossEngineFabric.installSnapOpenWindowsHelper(distroRoot)
        assertNotNull(helper)
        assertPosixShellSyntaxValid(helper!!.readText(), "snap_open_windows")

        // Verify valid handoff manifest consumption + traversal protection
        val sharedDir = SnapCrossEngineFabric.ensureSharedFabricDir(filesDir)
        File(sharedDir, "handoff/installer.exe").writeBytes(byteArrayOf(0x4D, 0x5A))
        File(sharedDir, SnapCrossEngineFabric.HANDOFF_MANIFEST_NAME).writeText(
            """{"guestRelativePath":"handoff/installer.exe","arguments":"/S","requestedAtMs":123456,"sourceEngine":"linux_proot"}"""
        )
        val req = SnapCrossEngineFabric.consumePendingWineHandoff(filesDir, consume = true)
        assertNotNull(req)
        assertEquals("handoff/installer.exe", req!!.guestRelativePath)
        assertEquals("/S", req.arguments)
        assertNull("Consumed manifest must be deleted", SnapCrossEngineFabric.consumePendingWineHandoff(filesDir))

        // Reject path traversal attack
        File(sharedDir, SnapCrossEngineFabric.HANDOFF_MANIFEST_NAME).writeText(
            """{"guestRelativePath":"../../etc/passwd","arguments":"","requestedAtMs":123456,"sourceEngine":"linux_proot"}"""
        )
        assertNull(SnapCrossEngineFabric.consumePendingWineHandoff(filesDir, consume = true))

        // Verify Wine prefix wires S:\ and E:\SnapShared to the exact Cross-Engine Fabric
        val prefixDir = tempFolder.newFolder("fabric_wine_prefix")
        WineContainerConfigStore.ensureWineDosDevices(filesDir = filesDir, prefixDir = prefixDir)
        assertTrue(File(prefixDir, "dosdevices/s:").exists())
        assertTrue(File(prefixDir, "drive_c/SnapVM_Apps/SnapShared").exists())
    }

    /**
     * Synthesizes a valid minimal PE32+ (AMD64) binary with a single `.idata` section containing
     * genuine `IMAGE_IMPORT_DESCRIPTOR` entries pointing to null-terminated DLL names.
     */
    private fun buildMinimalPe32PlusWithImports(dllNames: List<String>): ByteArray {
        val totalSize = 0x600
        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        // DOS Header
        buf.put(0, 'M'.code.toByte())
        buf.put(1, 'Z'.code.toByte())
        val peOffset = 0x80
        buf.putInt(0x3C, peOffset)

        // PE Signature + COFF Header (20 bytes)
        buf.put(peOffset + 0, 'P'.code.toByte())
        buf.put(peOffset + 1, 'E'.code.toByte())
        buf.putShort(peOffset + 4, WinePeAutopsyEngine.IMAGE_FILE_MACHINE_AMD64.toShort())
        buf.putShort(peOffset + 6, 1.toShort()) // NumberOfSections = 1
        buf.putShort(peOffset + 20, 0xF0.toShort()) // SizeOfOptionalHeader = 240 (PE32+)
        buf.putShort(peOffset + 22, WinePeAutopsyEngine.IMAGE_FILE_LARGE_ADDRESS_AWARE.toShort())

        // PE32+ Optional Header at peOffset + 24
        val optOff = peOffset + 24
        buf.putShort(optOff, WinePeAutopsyEngine.PE32PLUS_OPTIONAL_MAGIC.toShort())
        buf.putInt(optOff + 108, 16) // NumberOfRvaAndSizes
        // DataDirectory[1] (Import Table) at optOff + 112 + 8 = optOff + 120
        val idataRva = 0x2000
        val idataRaw = 0x200
        buf.putInt(optOff + 120, idataRva) // Import Table RVA
        buf.putInt(optOff + 124, 0x100) // Import Table Size

        // Section Header #0 (".idata") at optOff + 240 = 0x188
        val secOff = optOff + 0xF0
        ".idata".toByteArray(Charsets.US_ASCII).forEachIndexed { idx, b -> buf.put(secOff + idx, b) }
        buf.putInt(secOff + 8, 0x400) // VirtualSize
        buf.putInt(secOff + 12, idataRva) // VirtualAddress
        buf.putInt(secOff + 16, 0x400) // SizeOfRawData
        buf.putInt(secOff + 20, idataRaw) // PointerToRawData

        // Write IMAGE_IMPORT_DESCRIPTOR array at idataRaw (20 bytes each, plus null terminator)
        var strOffsetInSection = (dllNames.size + 1) * 20
        dllNames.forEachIndexed { idx, name ->
            val descOff = idataRaw + idx * 20
            buf.putInt(descOff + 12, idataRva + strOffsetInSection) // Name RVA
            val bytes = name.toByteArray(Charsets.US_ASCII)
            bytes.forEachIndexed { bIdx, b -> buf.put(idataRaw + strOffsetInSection + bIdx, b) }
            buf.put(idataRaw + strOffsetInSection + bytes.size, 0)
            strOffsetInSection += bytes.size + 1
        }
        return buf.array()
    }
}
