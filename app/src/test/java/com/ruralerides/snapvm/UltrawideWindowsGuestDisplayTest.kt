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
}
