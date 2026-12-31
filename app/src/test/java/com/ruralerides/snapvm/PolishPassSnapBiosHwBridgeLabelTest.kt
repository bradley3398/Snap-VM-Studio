package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.HwBridgeIoDisposition
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.engine.SnapHwBridgeClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.File
import java.io.IOException

class PolishPassSnapBiosHwBridgeLabelTest {

    private fun resolveRepoRoot(): File {
        return generateSequence(File(".").absoluteFile) { it.parentFile }
            .first { File(it, "scripts/phase2/build_snapbios_seabios.sh").isFile }
    }

    private fun makeVm(
        id: Int = 15,
        name: String = "Windows 7 Aero",
        imageName: String = "win7_x64.qcow2",
        vgaCard: String = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
        gpuAccelMode: String = QemuNextGenGpuAndAeroEngine.VMVGA_VGPU_MODE_AUTO,
        enable3d: Boolean = true,
        cpuCores: Int = 4,
        ramLimitMb: Int = 3072
    ): VirtualMachineEntity = VirtualMachineEntity(
        id = id,
        name = name,
        osFamily = "Windows",
        architecture = "x86_64",
        cpuCores = cpuCores,
        ramLimitMb = ramLimitMb,
        primaryImageUri = "/tmp/$imageName",
        primaryImageName = imageName,
        primaryImageFormat = "QCOW2",
        primaryImageSizeBytes = 1024L,
        gpuAccelMode = gpuAccelMode,
        vgaCard = vgaCard,
        enable3dAcceleration = enable3d
    )

    @Test
    fun snapBiosScriptUsesShortExtraVersionAndAsciiDashBanner() {
        val script = File(resolveRepoRoot(), "scripts/phase2/build_snapbios_seabios.sh").readText()
        assertTrue(script.contains("EXTRAVERSION=\"-SnapBIOS\""))
        assertFalse(script.contains("EXTRAVERSION=\"-SnapBIOS-BradleyCallison\""))
        assertTrue(script.contains("printf(\"SnapBIOS - SnapVM Studio (Bradley Callison)\\n\");"))
        assertFalse(script.contains("printf(\"SnapBIOS — SnapVM Studio (Bradley Callison)\\n\");"))
        assertTrue(script.contains("-ne 262144"))
        assertTrue(script.contains("grep -aq \"SnapBIOS\""))
    }

    @Test
    fun hwBridgeClassifierLabelsStartupEnoentAndShutdownCleanly() {
        assertEquals(
            HwBridgeIoDisposition.BENIGN_STARTUP_WAIT,
            SnapHwBridgeClient.classifyIoFailure(
                throwable = IOException("connect failed: ENOENT (No such file or directory)"),
                everConnected = false,
                isShuttingDown = false
            )
        )
        assertEquals(
            HwBridgeIoDisposition.BENIGN_STARTUP_WAIT,
            SnapHwBridgeClient.classifyIoFailure(
                throwable = IOException("No such file or directory"),
                everConnected = false,
                isShuttingDown = false
            )
        )
        // Post-connect ENOENT without shutdown must remain visible
        assertEquals(
            HwBridgeIoDisposition.REAL_ERROR,
            SnapHwBridgeClient.classifyIoFailure(
                throwable = IOException("ENOENT"),
                everConnected = true,
                isShuttingDown = false
            )
        )
        // Clean QEMU exit EOF / ECONNRESET are benign while shutting down
        assertEquals(
            HwBridgeIoDisposition.BENIGN_SHUTDOWN,
            SnapHwBridgeClient.classifyIoFailure(
                throwable = EOFException("hwbridge EOF after 0/12 bytes"),
                everConnected = true,
                isShuttingDown = true
            )
        )
        assertEquals(
            HwBridgeIoDisposition.BENIGN_SHUTDOWN,
            SnapHwBridgeClient.classifyIoFailure(
                throwable = IOException("Connection reset by peer (ECONNRESET)"),
                everConnected = true,
                isShuttingDown = true
            )
        )
        // Mid-run reset or EOF without shutdown must stay visible on STDERR
        assertEquals(
            HwBridgeIoDisposition.REAL_ERROR,
            SnapHwBridgeClient.classifyIoFailure(
                throwable = IOException("Connection reset by peer (ECONNRESET)"),
                everConnected = true,
                isShuttingDown = false
            )
        )
        assertEquals(
            HwBridgeIoDisposition.REAL_ERROR,
            SnapHwBridgeClient.classifyIoFailure(
                throwable = EOFException("hwbridge EOF after 4/12 bytes"),
                everConnected = true,
                isShuttingDown = false
            )
        )
    }

    @Test
    fun gpuAndVmSpecLabelsMatchRuntimeVmvgaAndNonVmvgaState() {
        val win7 = makeVm()
        assertEquals("vmvga.vgpu=9 • DXVK", QemuNextGenGpuAndAeroEngine.formatVmGpuDisplayLabel(win7))
        assertEquals("4 vCPU • 3072 MB • vmvga.vgpu=9 • DXVK", QemuNextGenGpuAndAeroEngine.formatVmSpecSummary(win7))

        val win10 = makeVm(name = "Windows 10 Pro", imageName = "win10.qcow2")
        assertEquals("vmvga.vgpu=10 • DXVK", QemuNextGenGpuAndAeroEngine.formatVmGpuDisplayLabel(win10))

        val explicit11 = makeVm(gpuAccelMode = QemuNextGenGpuAndAeroEngine.VMVGA_VGPU_MODE_11)
        assertEquals("vmvga.vgpu=11 • DXVK", QemuNextGenGpuAndAeroEngine.formatVmGpuDisplayLabel(explicit11))

        val virtio3d = makeVm(vgaCard = "virtio-gpu-gl-pci", gpuAccelMode = "VIRGL_OPENGL_ES", enable3d = true)
        assertEquals("virtio-gpu-gl-pci 3D", QemuNextGenGpuAndAeroEngine.formatVmGpuDisplayLabel(virtio3d))

        val std2d = makeVm(vgaCard = "std", gpuAccelMode = "VIRTIO_2D", enable3d = false)
        assertEquals("std", QemuNextGenGpuAndAeroEngine.formatVmGpuDisplayLabel(std2d))
    }

    @Test
    fun qemuWorkerPriorityStaysBelowDisplayAndAudio() {
        val ladder = com.ruralerides.snapvm.engine.QemuProcessManager.resolveQemuWorkerPriorityLadder()
        assertTrue(ladder.isNotEmpty())
        assertTrue(
            "QEMU worker nice values must stay strictly above -8 (THREAD_PRIORITY_URGENT_DISPLAY) to avoid starving display/audio: ${ladder.contentToString()}",
            ladder.all { it > -8 && it < 0 }
        )
        assertTrue(com.ruralerides.snapvm.engine.QemuProcessManager.QEMU_WORKER_TARGET_NICE > -8)
        assertTrue(com.ruralerides.snapvm.engine.QemuProcessManager.QEMU_WORKER_TARGET_NICE < 0)
    }
}
