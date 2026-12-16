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
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineDesktopThemeOption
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
    fun `gamepad overlay config round-trips opacity dpadAsWasd and detector flags`() {
        val original = GamepadOverlayConfig(
            opacity = 0.58f,
            dpadScale = 1.15f,
            dpadAsWasd = true
        )
        val restored = GamepadOverlayConfig.fromJson(original.toJson())
        assertEquals(0.58f, restored.opacity, 0.01f)
        assertEquals(1.15f, restored.dpadScale, 0.01f)
        assertTrue(restored.dpadAsWasd)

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
    fun `wine container config preserves owner name theme style and writes branded prefix`() {
        val config = WineContainerConfig(
            containerId = 42,
            name = "My Winlator Space",
            wineDesktopTheme = WineDesktopThemeOption.SNAPVM_EMERALD_PRO.id,
            wallpaperOwnerName = "Lord Bradley Callison",
            customBackgroundStyle = "SNAPVM_CYBER_GRID"
        )
        val json = config.toJson()
        val parsed = WineContainerConfigStore.fromJson(json, fallbackContainerId = 42)
        assertEquals("Lord Bradley Callison", parsed.wallpaperOwnerName)
        assertEquals("SNAPVM_CYBER_GRID", parsed.customBackgroundStyle)
        assertEquals(WineDesktopThemeOption.SNAPVM_EMERALD_PRO.id, parsed.wineDesktopTheme)

        val tempRoot = Files.createTempDirectory("snapvm_wine_test").toFile()
        try {
            val runtimeEnv = parsed.buildRuntimeEnvironment(
                baseEnv = linkedMapOf(),
                cacheDir = File(tempRoot, "cache"),
                nativeLibraryDir = File(tempRoot, "lib").path
            )
            assertEquals("Lord Bradley Callison", runtimeEnv["SNAPVM_WINE_OWNER"])
            assertEquals("SNAPVM_CYBER_GRID", runtimeEnv["SNAPVM_WINE_BG_STYLE"])
            assertEquals(WineDesktopThemeOption.SNAPVM_EMERALD_PRO.id, runtimeEnv["SNAPVM_WINE_THEME"])

            val prefixDir = File(tempRoot, "wine_prefix_vm_42").apply { mkdirs() }
            File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + "A".repeat(55_000))
            WineContainerConfigStore.applyConfigToPrefix(
                filesDir = tempRoot,
                prefixDir = prefixDir,
                config = parsed,
                context = null
            )
            assertTrue(File(prefixDir, "user.reg").exists())
            assertTrue(File(prefixDir, "dxvk.conf").exists())
            assertTrue(File(prefixDir, "drive_c/windows/web/wallpaper/snapvm_cyber_wallpaper.bmp").exists())
            val hasAnyQemuDiskImage = Files.walk(tempRoot.toPath()).use { stream ->
                stream.anyMatch { path ->
                    Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
                        path.fileName.toString().lowercase().let { it.endsWith(".qcow2") || it.endsWith(".img") }
                }
            }
            assertFalse(hasAnyQemuDiskImage)
        } finally {
            WineContainerConfigStore.deleteDirectorySymlinkSafe(tempRoot)
        }
    }
}
