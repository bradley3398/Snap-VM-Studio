package com.ruralerides.snapvm

import android.view.InputDevice
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.GamepadOverlayConfig
import com.ruralerides.snapvm.engine.PerfHudDisplayMode
import com.ruralerides.snapvm.engine.PerformanceHudLogic
import com.ruralerides.snapvm.engine.PhysicalInputDetector
import com.ruralerides.snapvm.engine.ThermalWarningLevel
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.engine.VmSnapshotCommandBuilder
import com.ruralerides.snapvm.engine.WineBackgroundStyleOption
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Pass12HudInputSnapshotTest {

    @Test
    fun `snapshot command builder generates safe qemu-img snapshot args`() {
        val disk = "/data/user/0/com.aistudio.snapvm/files/disks/win11.qcow2"
        val sanitized = VmSnapshotCommandBuilder.sanitizeSnapshotTag("Pre Driver Update! #1")
        assertEquals("Pre_Driver_Update_1", sanitized)

        assertEquals(
            listOf("snapshot", "-c", "Pre_Driver_Update_1", disk),
            VmSnapshotCommandBuilder.buildCreateSnapshotArgs(disk, "Pre Driver Update! #1")
        )
        assertEquals(
            listOf("snapshot", "-a", "Clean_Base", disk),
            VmSnapshotCommandBuilder.buildApplySnapshotArgs(disk, "Clean_Base")
        )
        assertEquals(
            listOf("snapshot", "-d", "Old_Beta", disk),
            VmSnapshotCommandBuilder.buildDeleteSnapshotArgs(disk, "Old_Beta")
        )
        assertEquals(
            listOf("snapshot", "-l", disk),
            VmSnapshotCommandBuilder.buildListSnapshotsArgs(disk)
        )
    }

    @Test
    fun `parseQemuImgSnapshotList parses standard qemu-img output`() {
        val sampleOutput = """
            Snapshot list:
            ID        TAG               VM SIZE                DATE     VM CLOCK     ICOUNT
            1         clean_base        256 MiB 2026-12-01 10:15:30   00:02:11.420      0
            2         pre_gpu_driver      0 B   2026-12-08 09:42:00   00:00:00.000      0
        """.trimIndent()

        val parsed = VmSnapshotCommandBuilder.parseQemuImgSnapshotList(sampleOutput)
        assertEquals(2, parsed.size)
        assertEquals("1", parsed[0].id)
        assertEquals("clean_base", parsed[0].tag)
        assertEquals("256 MiB", parsed[0].vmSize)
        assertEquals("2", parsed[1].id)
        assertEquals("pre_gpu_driver", parsed[1].tag)
        assertEquals("0 B", parsed[1].vmSize)
    }

    @Test
    fun `perf hud cycles through off compact and full and classifies thermals`() {
        assertEquals(PerfHudDisplayMode.COMPACT, PerfHudDisplayMode.OFF.next())
        assertEquals(PerfHudDisplayMode.FULL, PerfHudDisplayMode.COMPACT.next())
        assertEquals(PerfHudDisplayMode.OFF, PerfHudDisplayMode.FULL.next())

        assertEquals(ThermalWarningLevel.NORMAL, PerformanceHudLogic.classifyThermalWarning(35.0f, false))
        assertEquals(ThermalWarningLevel.ELEVATED, PerformanceHudLogic.classifyThermalWarning(39.5f, false))
        assertEquals(ThermalWarningLevel.THROTTLING, PerformanceHudLogic.classifyThermalWarning(43.5f, false))
        assertEquals(ThermalWarningLevel.THROTTLING, PerformanceHudLogic.classifyThermalWarning(36.0f, true))
    }

    @Test
    fun `perf hud resolves engine backend and gpu driver badges accurately`() {
        val wineFexVm = VirtualMachineEntity(
            id = 10,
            name = "Wine Gaming",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.FEX_WINE_DXVK,
            architecture = "x86_64",
            cpuCores = 8,
            ramLimitMb = 4096,
            primaryImageUri = "",
            primaryImageName = "Wine Container",
            primaryImageFormat = "ROOTFS",
            primaryImageSizeBytes = 0L,
            userspaceExecutionMode = "ARM64EC_FEXCORE_WINE",
            vulkanIcdMode = "ADRENO_TURNIP",
            adrenoDriverMode = "TURNIP_GEN8",
            enable3dAcceleration = true
        )
        val wineLabels = PerformanceHudLogic.resolveEngineAndGpuLabels(wineFexVm, "Wine-FEX")
        assertEquals("Wine-FEX", wineLabels.backendLabel)
        assertEquals("Turnip", wineLabels.gpuDriverLabel)

        val qemuVirglVm = VirtualMachineEntity(
            id = 11,
            name = "Ubuntu Desktop",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = "aarch64",
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "file:///tmp/ubuntu.qcow2",
            primaryImageName = "ubuntu.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 1024L,
            vgaCard = "virtio-vga-gl",
            enable3dAcceleration = true
        )
        val qemuLabels = PerformanceHudLogic.resolveEngineAndGpuLabels(qemuVirglVm, "QEMU TCG")
        assertEquals("QEMU TCG", qemuLabels.backendLabel)
        assertEquals("VirGL", qemuLabels.gpuDriverLabel)
    }

    @Test
    fun `gamepad overlay config round-trips xinput and auto-hide flags`() {
        val original = GamepadOverlayConfig(
            opacity = 0.58f,
            dpadAsWasd = true,
            xinputLayout = true,
            autoHideOnPhysicalGamepad = false
        )
        val restored = GamepadOverlayConfig.fromJson(original.toJson())
        assertEquals(0.58f, restored.opacity, 0.01f)
        assertTrue(restored.dpadAsWasd)
        assertTrue(restored.xinputLayout)
        assertFalse(restored.autoHideOnPhysicalGamepad)

        val (gpTrue, kbFalse) = PhysicalInputDetector.classifyInputDeviceSources(
            sources = InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK,
            keyboardType = InputDevice.KEYBOARD_TYPE_NONE,
            isVirtual = false
        )
        assertTrue(gpTrue)
        assertFalse(kbFalse)

        val (virtGp, virtKb) = PhysicalInputDetector.classifyInputDeviceSources(
            sources = InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_KEYBOARD,
            keyboardType = InputDevice.KEYBOARD_TYPE_ALPHABETIC,
            isVirtual = true
        )
        assertFalse(virtGp)
        assertFalse(virtKb)
    }

    @Test
    fun `wine container config preserves owner name style locale and container checkpoints`() {
        val config = WineContainerConfig(
            containerId = 42,
            name = "My Winlator Space",
            wallpaperOwnerName = "Lord Bradley Callison",
            customBackgroundStyle = WineBackgroundStyleOption.USER_CUSTOM_WALLPAPER.id,
            wineLocale = "ja_JP.UTF-8",
            mouseWarpOverride = "force"
        )
        val json = config.toJson()
        val parsed = WineContainerConfigStore.fromJson(json, fallbackContainerId = 42)
        assertEquals("Lord Bradley Callison", parsed.wallpaperOwnerName)
        assertEquals(WineBackgroundStyleOption.USER_CUSTOM_WALLPAPER.id, parsed.customBackgroundStyle)
        assertEquals("ja_JP.UTF-8", parsed.wineLocale)
        assertEquals("force", parsed.mouseWarpOverride)

        val tempRoot = Files.createTempDirectory("snapvm_wine_test").toFile()
        try {
            val runtimeEnv = parsed.buildRuntimeEnvironment(
                baseEnv = linkedMapOf(),
                cacheDir = File(tempRoot, "cache"),
                nativeLibraryDir = File(tempRoot, "lib").path
            )
            assertEquals("ja_JP.UTF-8", runtimeEnv["LC_ALL"])
            assertEquals("Lord Bradley Callison", runtimeEnv["SNAPVM_WINE_OWNER"])
            assertEquals(WineBackgroundStyleOption.USER_CUSTOM_WALLPAPER.id, runtimeEnv["SNAPVM_WINE_BG_STYLE"])

            val vm = VirtualMachineEntity(
                id = 7,
                name = "Wine Test Container",
                osFamily = "Windows",
                engineType = VirtualizationEngineType.FEX_WINE_DXVK,
                architecture = "x86_64",
                cpuCores = 4,
                ramLimitMb = 4096,
                primaryImageUri = "",
                primaryImageName = "Wine Container",
                primaryImageFormat = "ROOTFS",
                primaryImageSizeBytes = 0L
            )
            val prefix7 = WineContainerConfigStore.prefixDir(tempRoot, 7)
            val markerFile = File(prefix7, "drive_c/users/root/test_state.txt").apply {
                parentFile?.mkdirs()
                writeText("clean_v1")
            }

            // Create Wine container checkpoint (directory-based, zero disk images)
            val (ckptOk, _) = WineContainerConfigStore.createWineContainerCheckpoint(tempRoot, vm, "clean_v1")
            assertTrue(ckptOk)

            // Mutate live prefix and revert
            markerFile.writeText("broken_after_bad_install")
            val (restoreOk, _) = WineContainerConfigStore.restoreWineContainerCheckpoint(tempRoot, vm, "clean_v1")
            assertTrue(restoreOk)
            assertEquals("clean_v1", markerFile.readText())

            // Clone container environment into ID 8 without any .qcow2 or .img disk files
            val clonedPrefix = WineContainerConfigStore.cloneWineContainerEnvironment(
                filesDir = tempRoot,
                sourceVm = vm,
                targetVmId = 8,
                clonedName = "Wine Test Container (Clone)"
            )
            assertEquals("clean_v1", File(clonedPrefix, "drive_c/users/root/test_state.txt").readText())
            val hasAnyDiskImage = tempRoot.walkTopDown().any {
                it.isFile && (it.extension.equals("qcow2", true) || it.extension.equals("img", true))
            }
            assertFalse(hasAnyDiskImage)
            assertTrue(WineContainerConfigStore.deleteWineContainerCheckpoint(tempRoot, vm.id, "clean_v1"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
