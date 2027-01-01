package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.QemuCapabilities
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.engine.QemuOsIsoCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UltrawideWindowsGuestDisplayTest {

    private fun resolveRepoRoot(): File {
        return generateSequence(File(".").absoluteFile) { it.parentFile }
            .first { File(it, ".github/workflows/build.yml").isFile }
    }

    @Test
    fun phase1_nonVmvgaGlPathsEmitEdidOnAndUltrawideResolutions() {
        val win11Vm = VirtualMachineEntity(
            id = 42,
            name = "Win11 Ultrawide",
            osFamily = "Windows",
            architecture = "x86_64",
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "/tmp/win11.qcow2",
            primaryImageName = "win11.qcow2",
            primaryImageFormat = "qcow2",
            primaryImageSizeBytes = 1024L,
            vgaCard = "virtio-vga-gl",
            displayResolution = "2560x1080",
            enable3dAcceleration = true,
            virglOpenGlEs = true,
            gpuAccelMode = "VIRGL_HOST_BLOBS",
            vGpuEnabled = true
        )
        val caps = QemuCapabilities(
            supportedDisplayBackends = setOf("egl-headless", "vnc"),
            supportedDevices = setOf("virtio-vga-gl", "virtio-gpu-gl-pci", "vmvga"),
            probeSucceeded = true,
            hasDrmRenderNode = true
        )
        val args = QemuCommandBuilder.buildCommand(
            vm = win11Vm,
            nativeLibraryDir = "/tmp/native",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win11.qcow2",
            qemuBinarySupportsEglGl = true,
            qemuCapabilities = caps
        ).joinToString(" ")

        assertTrue("Expected edid=on on virtio-vga-gl: $args", args.contains("virtio-vga-gl,id=gpu0,edid=on"))
        assertTrue("Expected xres=2560,yres=1080: $args", args.contains("xres=2560,yres=1080"))
    }

    @Test
    fun phase2_vmvgaWin7FlagsRemainByteForByteUnchanged() {
        val win7Vm = VirtualMachineEntity(
            id = 15,
            name = "Windows 7 Aero",
            osFamily = "Windows",
            architecture = "x86_64",
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "/tmp/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "qcow2",
            primaryImageSizeBytes = 1024L,
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            displayResolution = "1560x720",
            enable3dAcceleration = true,
            gpuAccelMode = QemuNextGenGpuAndAeroEngine.VMVGA_VGPU_MODE_9,
            vGpuEnabled = true
        )
        val caps = QemuCapabilities(
            supportedDisplayBackends = setOf("vnc"),
            supportedDevices = setOf("vmvga"),
            probeSucceeded = true
        )
        val args = QemuCommandBuilder.buildCommand(
            vm = win7Vm,
            nativeLibraryDir = "/tmp/native",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            qemuCapabilities = caps
        )
        val joined = args.joinToString(" ")

        assertTrue("vm_15 must preserve vmvga.vgpu=9", joined.contains("-global vmvga.vgpu=9"))
        assertTrue("vm_15 must emit bare -device vmvga", joined.contains("-device vmvga"))
        assertFalse("Must NOT inject edid=on onto vmvga", joined.contains("vmvga,edid=on"))
        assertFalse("Must NOT inject xres onto vmvga", joined.contains("vmvga,xres="))
        assertFalse("Must NOT inject yres onto vmvga", joined.contains("vmvga,yres="))
    }

    @Test
    fun phase1_resolveEdidResolutionForViewportCoversUltrawideAndSafeFallback() {
        assertEquals(1280 to 720, QemuOsIsoCatalog.resolveEdidResolutionForViewport(0, 0))
        assertEquals(1280 to 720, QemuOsIsoCatalog.resolveEdidResolutionForViewport(-1, 720))
        assertEquals(1024 to 768, QemuOsIsoCatalog.resolveEdidResolutionForViewport(1024, 768))
        assertEquals(1280 to 800, QemuOsIsoCatalog.resolveEdidResolutionForViewport(1280, 800))
        assertEquals(1280 to 720, QemuOsIsoCatalog.resolveEdidResolutionForViewport(1920, 1080))
        assertEquals(1560 to 720, QemuOsIsoCatalog.resolveEdidResolutionForViewport(2340, 1080))
        assertEquals(1280 to 592, QemuOsIsoCatalog.resolveEdidResolutionForViewport(1280, 592))
        assertEquals(1680 to 720, QemuOsIsoCatalog.resolveEdidResolutionForViewport(1680, 720))
        assertEquals(2560 to 1080, QemuOsIsoCatalog.resolveEdidResolutionForViewport(2560, 1080))
        assertEquals(3440 to 1440, QemuOsIsoCatalog.resolveEdidResolutionForViewport(3440, 1440))
    }

    @Test
    fun phase1And2_guestDisplayScriptsAndBuildStagingExistWithSafetyGuards() {
        val root = resolveRepoRoot()
        val buildYml = File(root, ".github/workflows/build.yml").readText()
        val win10Script = File(root, "scripts/guest-helpers/display/ULTRA_MODE_WIN10_11.PS1").readText()
        val rollbackCmd = File(root, "scripts/guest-helpers/display/ROLLBACK_DISPLAY_WIN.CMD").readText()
        val win7Ps1 = File(root, "scripts/guest-helpers/display/PROBE_MODES_WIN7.PS1").readText()
        val win7Cmd = File(root, "scripts/guest-helpers/display/PROBE_MODES_WIN7.CMD").readText()
        val displayReadme = File(root, "scripts/guest-helpers/display/README.md").readText()

        assertTrue(buildYml.contains("scripts/guest-helpers/display"))
        assertTrue(buildYml.contains("\${STAGE}/DISPLAY"))

        assertTrue(win10Script.contains("CDS_TEST"))
        assertTrue(win10Script.contains("15 seconds"))
        assertTrue(win10Script.contains("EnumDisplaySettings"))
        assertTrue(win10Script.contains("ChangeDisplaySettingsEx"))
        assertTrue(win10Script.contains("DISP_CHANGE_"))
        assertTrue(rollbackCmd.contains("ULTRA_MODE_WIN10_11.PS1"))
        assertTrue(rollbackCmd.contains("-Rollback"))

        assertTrue(win7Ps1.contains("READ-ONLY"))
        assertTrue(win7Ps1.contains("Win32_VideoController"))
        assertTrue(win7Ps1.contains("EnumDisplaySettings"))
        assertTrue(win7Ps1.contains("CDS_TEST"))
        assertTrue(win7Ps1.contains("15 seconds"))
        assertTrue(win7Ps1.contains("FIT_ASPECT"))
        assertTrue(win7Ps1.contains("STRETCH_FILL"))
        assertTrue(win7Ps1.contains("snapshot"))
        assertTrue(win7Cmd.contains("PROBE_MODES_WIN7.PS1"))
        assertTrue(displayReadme.contains("Relaunch Safe 2D Boot"))
        assertTrue(displayReadme.contains("VM Snapshot"))
    }

    @Test
    fun phase2_win7TcgVcpuClampEmitsTransparentRepairNote() {
        val win7Vm = VirtualMachineEntity(
            id = 15,
            name = "Windows 7 Aero",
            osFamily = "Windows",
            architecture = "x86_64",
            cpuCores = 6,
            ramLimitMb = 4096,
            primaryImageUri = "/tmp/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "qcow2",
            primaryImageSizeBytes = 1024L,
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            displayResolution = "1280x720",
            enable3dAcceleration = true,
            gpuAccelMode = QemuNextGenGpuAndAeroEngine.VMVGA_VGPU_MODE_9,
            vGpuEnabled = true
        )

        val (repaired, notes) = QemuCommandBuilder.autoRepairLaunchConfig(
            vm = win7Vm,
            isSoftwareTcg = true,
            availableHostRamMb = 8192
        )
        assertEquals(4, repaired.cpuCores)
        assertTrue(
            "Expected explicit Win7 TCG vCPU clamp repair note, got: $notes",
            notes.contains("Clamped x86_64 Windows 7 TCG vCPUs from 6 to 4 for stability/thermals")
        )
    }

    @Test
    fun phase2_win7UltrawideCustomModeHelpersHaveBackupAndRollbackGuards() {
        val root = resolveRepoRoot()
        val addCmd = File(root, "scripts/guest-helpers/display/ADD_ULTRAWIDE_WIN7.CMD").readText()
        val addPs1 = File(root, "scripts/guest-helpers/display/ADD_ULTRAWIDE_WIN7.PS1").readText()
        val restoreCmd = File(root, "scripts/guest-helpers/display/RESTORE_WIN7_DISPLAY.CMD").readText()
        val readme = File(root, "scripts/guest-helpers/display/README.md").readText()

        val expectedModes = listOf("1280x592", "1560x720", "1280x544", "1680x720", "2560x1080")
        expectedModes.forEach { mode ->
            assertTrue("ADD_ULTRAWIDE_WIN7.PS1 missing mode $mode", addPs1.contains(mode))
            assertTrue("ADD_ULTRAWIDE_WIN7.CMD missing mode $mode", addCmd.contains(mode))
            assertTrue("README.md missing mode $mode", readme.contains(mode))
        }

        // Backup must run BEFORE any Resolution.N registry write and abort on failure
        val backupIdx = addPs1.indexOf("reg.exe export")
        val writeIdx = addPs1.indexOf("New-ItemProperty")
        assertTrue("ADD_ULTRAWIDE_WIN7.PS1 must back up with reg.exe export", backupIdx > 0)
        assertTrue("ADD_ULTRAWIDE_WIN7.PS1 must write Resolution.N entries", writeIdx > backupIdx)
        assertTrue(addPs1.contains("C:\\SnapVM_Display_Backup"))
        assertTrue(addPs1.contains("Resolution."))
        assertTrue(addPs1.contains("REG_BINARY"))
        assertTrue(addPs1.contains("vm3dmp"))
        assertTrue(addPs1.contains("Services\\vm3dmp\\Device0"))
        assertTrue(addPs1.contains("Control\\Video"))
        assertTrue(addPs1.contains("No registry modifications were performed"))

        assertTrue(addCmd.contains("net session"))
        assertTrue(addCmd.contains("ADD_ULTRAWIDE_WIN7.PS1"))
        assertTrue(addCmd.contains("VM Snapshot"))
        assertTrue(addCmd.contains("Safe 2D Boot"))
        assertTrue(addCmd.contains("-vga std"))

        assertTrue(restoreCmd.contains("net session"))
        assertTrue(restoreCmd.contains("C:\\SnapVM_Display_Backup"))
        assertTrue(restoreCmd.contains("reg.exe import"))
        assertTrue(restoreCmd.contains("Safe 2D Boot"))
        assertTrue(restoreCmd.contains("-vga std"))

        assertTrue(readme.contains("ADD_ULTRAWIDE_WIN7.CMD"))
        assertTrue(readme.contains("ADD_ULTRAWIDE_WIN7.PS1"))
        assertTrue(readme.contains("RESTORE_WIN7_DISPLAY.CMD"))
        assertTrue(readme.contains("C:\\SnapVM_Display_Backup\\"))

        // Win10/11 helpers remain untouched
        assertTrue(File(root, "scripts/guest-helpers/display/ULTRA_MODE_WIN10_11.PS1").isFile)
        assertTrue(File(root, "scripts/guest-helpers/display/ROLLBACK_DISPLAY_WIN.CMD").isFile)
    }

    @Test
    fun snapvmResExeSourceWorkflowsAndKotlinStagingAreWiredSafely() {
        val root = resolveRepoRoot()
        val resC = File(root, "scripts/guest-helpers/snapvm_res.c").readText()
        val buildYml = File(root, ".github/workflows/build.yml").readText()
        val phase2Yml = File(root, ".github/workflows/snapvm-native-phase2.yml").readText()

        // Open-source Win32 APIs only (never undocumented D3DKMT_ESCAPE_DRIVERPRIVATE)
        assertTrue(resC.contains("EnumDisplaySettingsExW"))
        assertTrue(resC.contains("EDS_RAWMODE"))
        assertTrue(resC.contains("ChangeDisplaySettingsExW"))
        assertTrue(resC.contains("CDS_TEST"))
        assertTrue(resC.contains("QueryDisplayConfig"))
        assertTrue(resC.contains("C:\\\\SnapVM_Display_Backup"))
        val resCodeOnly = resC
            .replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
            .replace(Regex("//.*"), "")
        assertTrue(!resCodeOnly.contains("D3DKMT"))

        // GitHub Actions compiles PE32+ x64 snapvm_res.exe and verifies 0x8664 COFF machine
        assertTrue(buildYml.contains("x86_64-w64-mingw32-gcc"))
        assertTrue(buildYml.contains("snapvm_res.exe"))
        assertTrue(buildYml.contains("0x8664"))
        assertTrue(phase2Yml.contains("snapvm_res.exe"))

        // Kotlin auto-staging exposes snapvm_res.exe and Win7 helpers in AEROTOOLS README + bundle list
        val readme = com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine.generateAeroDriverReadme()
        assertTrue(readme.contains("snapvm_res.exe"))
        assertTrue(
            com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine.BUNDLED_WIN7_DISPLAY_HELPERS
                .containsAll(listOf("snapvm_res.exe", "ADD_ULTRAWIDE_WIN7.CMD", "RESTORE_WIN7_DISPLAY.CMD"))
        )
    }

    @Test
    fun phaseAAndPhaseB60FpsAnd120HzPacingInvariantsHold() {
        val root = resolveRepoRoot()
        val hostCpp = File(root, "app/src/main/cpp/snap_display_host.cpp").readText()
        val qgeC = File(root, "scripts/phase2/snapvm_qge.c").readText()
        val buildQemuSh = File(root, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        val surfaceViewKt = File(
            root,
            "app/src/main/java/com/ruralerides/snapvm/ui/components/NativeDisplaySurfaceView.kt"
        ).readText()
        val displayScreenKt = File(
            root,
            "app/src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt"
        ).readText()

        // Phase A: Child ASurfaceControl frame-rate voting + 5s host perf breakdown + Live Tuner wiring
        assertTrue(hostCpp.contains("ASurfaceTransaction_setFrameRateWithChangeStrategy"))
        assertTrue(hostCpp.contains("ASurfaceTransaction_setFrameRate"))
        assertTrue(hostCpp.contains("nativeQgeSetDisplayFrameRateHint"))
        assertTrue(hostCpp.contains("applySurfaceControlFrameRateLocked(tx, surfaceControl"))
        assertTrue(hostCpp.contains("applySurfaceControlFrameRateLocked(tx, cursorSurfaceControl"))
        assertTrue(hostCpp.contains("[SNAPVM-PERF-HOST]"))
        assertTrue(surfaceViewKt.contains("setDisplayFrameRateHint"))
        assertTrue(surfaceViewKt.contains("FRAME_RATE_COMPATIBILITY_DEFAULT"))
        assertTrue(displayScreenKt.contains("qgeTargetRefreshHz"))
        assertTrue(displayScreenKt.contains("effectiveDisplayRefreshHz"))

        // Phase B: Triple-buffered D3D9 swapchain, 6-image AImageReader pool, 16ms/8ms QGE timer, 5s QGE perf
        assertTrue(buildQemuSh.contains("pp.BackBufferCount = 2u;"))
        assertTrue(buildQemuSh.contains("int32_t active_max_images = 6;"))
        assertTrue(buildQemuSh.contains("[SNAPVM-PERF-QGE]"))
        assertTrue(buildQemuSh.contains("vmvga_rev_2026_12_30_b"))
        assertTrue(qgeC.contains("int ms = 1000 / hz;"))
        assertTrue(qgeC.contains("qge_rev_2026_12_30_b"))
        assertTrue(qgeC.contains("SNAPQGE_ACTIVE_AHB_GRACE_NS"))

        // DXVK_CONFIG injected for 3D-AHB without clobbering user override
        val tmpDir = java.nio.file.Files.createTempDirectory("snapvm_dxvk_cfg_").toFile()
        try {
            val envCfg = com.ruralerides.snapvm.engine.QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = tmpDir.absolutePath,
                cacheDir = tmpDir,
                vmSessionDir = tmpDir,
                filesDir = tmpDir,
                extraEnv = mapOf("SNAPVM_QGE_SOCK" to "/tmp/qge.sock", "SNAPVM_QGE_AHB" to "1"),
                enableD3d9AhbPresent = true
            )
            assertEquals(
                "d3d9.maxFrameLatency = 2; d3d9.presentInterval = 0",
                envCfg.cleanEnv["DXVK_CONFIG"]
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
