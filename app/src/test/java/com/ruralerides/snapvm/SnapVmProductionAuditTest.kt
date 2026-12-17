package com.ruralerides.snapvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.ContainerLockManager
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.SnapVmArchiveManager
import com.ruralerides.snapvm.engine.SnapVmCrashShield
import com.ruralerides.snapvm.engine.SnappyContextPacker
import com.ruralerides.snapvm.engine.ThermalThrottleGovernor
import com.ruralerides.snapvm.engine.VirtualAddressSpaceProber
import com.ruralerides.snapvm.engine.VmBootWatchdog
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineFileExtensionRegistry
import com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine
import com.ruralerides.snapvm.engine.WineThemeRegistrySync
import com.ruralerides.snapvm.engine.WineToolsLauncher
import com.ruralerides.snapvm.engine.WindowsUnattendedConfig
import com.ruralerides.snapvm.engine.WindowsUnattendedIsoGenerator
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
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SnapVmProductionAuditTest {

    @Test
    fun `WineContainerConfig preserves all serialized fields across toJson and fromJson`() {
        val original = WineContainerConfig(
            containerId = 42,
            preferredBionicRuntime = "bionic_proton_11_arm64ec",
            preferredRuntimeVersionLabel = "Proton 11.0 ARM64EC",
            dxvkAsyncEnabled = false,
            dxvkStateCacheEnabled = false,
            dxvkHudPreset = "FPS_ONLY",
            tuDebugFlags = "noconform,sysmem",
            mesaVkWsiPresentMode = "fifo",
            vkd3dConfigMode = "nodxr",
            showGpuTempAndLoadInHud = false,
            gamingModeEnabled = true,
            steamVguiLowOverhead = false,
            includeLegacyVcppPack = true,
            chromium39BitSafeMode = false,
            suppressCrashDialog = false,
            bypassAllShims = true,
            mediaBackend = "GSTREAMER",
            autoHighDpiScaling = false
        )
        val roundTripped = WineContainerConfigStore.fromJson(original.toJson(), fallbackContainerId = 42)
        assertEquals(original.preferredBionicRuntime, roundTripped.preferredBionicRuntime)
        assertEquals(original.preferredRuntimeVersionLabel, roundTripped.preferredRuntimeVersionLabel)
        assertEquals(original.dxvkAsyncEnabled, roundTripped.dxvkAsyncEnabled)
        assertEquals(original.dxvkStateCacheEnabled, roundTripped.dxvkStateCacheEnabled)
        assertEquals(original.dxvkHudPreset, roundTripped.dxvkHudPreset)
        assertEquals(original.tuDebugFlags, roundTripped.tuDebugFlags)
        assertEquals(original.mesaVkWsiPresentMode, roundTripped.mesaVkWsiPresentMode)
        assertEquals(original.vkd3dConfigMode, roundTripped.vkd3dConfigMode)
        assertEquals(original.showGpuTempAndLoadInHud, roundTripped.showGpuTempAndLoadInHud)
        assertEquals(original.gamingModeEnabled, roundTripped.gamingModeEnabled)
        assertEquals(original.steamVguiLowOverhead, roundTripped.steamVguiLowOverhead)
        assertEquals(original.includeLegacyVcppPack, roundTripped.includeLegacyVcppPack)
        assertEquals(original.chromium39BitSafeMode, roundTripped.chromium39BitSafeMode)
        assertEquals(original.suppressCrashDialog, roundTripped.suppressCrashDialog)
        assertEquals(original.bypassAllShims, roundTripped.bypassAllShims)
        assertEquals(original.mediaBackend, roundTripped.mediaBackend)
        assertEquals(original.autoHighDpiScaling, roundTripped.autoHighDpiScaling)
    }

    @Test
    fun `SnapVmArchiveManager rejects Zip-Slip traversal entries on import`() {
        val tempRoot = Files.createTempDirectory("snapvm_zipslip_test").toFile()
        try {
            val evilZip = File(tempRoot, "evil.snapvm")
            val extractDir = File(tempRoot, "extract").apply { mkdirs() }
            val escapedFile = File(tempRoot, "escaped_pwn.txt")
            ZipOutputStream(FileOutputStream(evilZip)).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write("""{"formatVersion":1,"vm":{"name":"TestVM","architecture":"x86_64"}}""".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("../escaped_pwn.txt"))
                zos.write("malicious".toByteArray())
                zos.closeEntry()
            }
            runCatching {
                SnapVmArchiveManager.importSnapVmArchive(evilZip, extractDir)
            }
            assertFalse("Escaped Zip-Slip file must never be created", escapedFile.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `VirtualAddressSpaceProber never injects HODLL on x86_64 runtime`() {
        val tempRuntime = Files.createTempDirectory("snapvm_x86_rt").toFile()
        try {
            File(tempRuntime, "lib/wine/x86_64-windows").mkdirs()
            val env = mutableMapOf(
                "HODLL" to "libwow64fex.dll",
                "WINEARCH" to "win64"
            )
            VirtualAddressSpaceProber.applyWine39BitEnvironment(env, tempRuntime)
            assertNull("HODLL must not remain set for x86_64 Box64 runtime", env["HODLL"])
        } finally {
            tempRuntime.deleteRecursively()
        }
    }

    @Test
    fun `WineThemeRegistrySync preserves existing X11 Driver keys while updating theme keys`() {
        val tempPrefix = Files.createTempDirectory("snapvm_theme_reg").toFile()
        try {
            val sysReg = File(tempPrefix, "system.reg")
            sysReg.writeText("WINE REGISTRY Version 2\n#arch=win64\n" + "x".repeat(52_000))
            val userReg = File(tempPrefix, "user.reg")
            userReg.writeText(
                """
                WINE REGISTRY Version 2
                #arch=win64

                [Software\\Wine\\X11 Driver] 1700000000
                "UseTakeFocus"="N"
                "Managed"="Y"
                "GrabFullscreen"="Y"
                """.trimIndent() + "\n"
            )
            WineThemeRegistrySync.syncThemeToRegistry(
                prefixDir = tempPrefix,
                eraId = "WIN11_MICA_DARK",
                clearTypeEnabled = true,
                reparentedManagedFrame = true
            )
            val updated = userReg.readText()
            assertTrue("Existing UseTakeFocus key must be preserved", updated.contains("\"UseTakeFocus\"=\"N\""))
            assertTrue("Existing GrabFullscreen key must be preserved", updated.contains("\"GrabFullscreen\"=\"Y\""))
        } finally {
            tempPrefix.deleteRecursively()
        }
    }

    @Test
    fun `SnapVmCrashShield redacts API keys bearer tokens and Android home paths`() {
        val raw = "Error key=AIzaSyAbCdEf1234567890_secretToken12345 Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig /data/user/0/com.aistudio.snapvmstudio.kxmpzq/files/secret.key"
        val sanitized = SnapVmCrashShield.sanitizeSensitiveTokens(raw)
        assertFalse(sanitized.contains("AIzaSyAbCdEf"))
        assertFalse(sanitized.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(sanitized.contains("/data/user/0/"))
    }

    @Test
    fun `VmBootWatchdog applies arch-safe VGA fallback and disables 3D acceleration`() {
        val x86Vm = VirtualMachineEntity(
            id = 1,
            name = "Win10",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "/tmp/win10.qcow2",
            primaryImageName = "win10.qcow2",
            primaryImageFormat = "qcow2",
            primaryImageSizeBytes = 1024L,
            vgaCard = "virtio-gpu-gl-pci",
            enable3dAcceleration = true,
            virglOpenGlEs = true,
            turnipZinkEnabled = true
        )
        val x86Safe = VmBootWatchdog.buildSafeModeRecoveredVm(x86Vm)
        assertEquals("std", x86Safe.vgaCard)
        assertFalse(x86Safe.enable3dAcceleration)
        assertFalse(x86Safe.virglOpenGlEs)
        assertFalse(x86Safe.turnipZinkEnabled)

        val armVm = x86Vm.copy(id = 2, architecture = QemuCommandBuilder.ARCH_AARCH64)
        val armSafe = VmBootWatchdog.buildSafeModeRecoveredVm(armVm)
        assertEquals("virtio-gpu-pci", armSafe.vgaCard)
        assertFalse(armSafe.enable3dAcceleration)
    }

    @Test
    fun `WineSyncAndTopologyEngine enforces STAGING_SHARED_MEMORY=0 and clears kernel verified flag for SERVER`() {
        val env = mutableMapOf(
            "STAGING_SHARED_MEMORY" to "1",
            "SNAPVM_KERNEL_SYNC_VERIFIED" to "1"
        )
        val serverProbe = WineSyncAndTopologyEngine.SyncProbeResult(
            activeMode = WineSyncAndTopologyEngine.ActiveSyncMode.SERVER,
            hasNtsyncDevice = false,
            hasFutexWaitv = false,
            rlimitNoFile = 4096L,
            reason = "test server fallback"
        )
        WineSyncAndTopologyEngine.applySyncEnvironment(serverProbe, env)
        assertEquals("0", env["STAGING_SHARED_MEMORY"])
        assertNull(env["SNAPVM_KERNEL_SYNC_VERIFIED"])

        val fsyncProbe = WineSyncAndTopologyEngine.SyncProbeResult(
            activeMode = WineSyncAndTopologyEngine.ActiveSyncMode.FSYNC,
            hasNtsyncDevice = false,
            hasFutexWaitv = true,
            rlimitNoFile = 65536L,
            reason = "test fsync"
        )
        WineSyncAndTopologyEngine.applySyncEnvironment(fsyncProbe, env)
        assertEquals("0", env["STAGING_SHARED_MEMORY"])
        assertEquals("1", env["SNAPVM_KERNEL_SYNC_VERIFIED"])
    }

    @Test
    fun `ThermalThrottleGovernor skips low-battery throttling while device is charging`() {
        val throttledOnBattery = ThermalThrottleGovernor.evaluateShouldThrottle(
            enabled = true,
            currentlyThrottled = false,
            currentTempC = 32f,
            thresholdC = 43f,
            thermalStatusCode = 0,
            batteryLevelPercent = 12,
            isCharging = false
        )
        assertTrue("Low battery on discharge should trigger Eco Guard", throttledOnBattery)

        val throttledWhileCharging = ThermalThrottleGovernor.evaluateShouldThrottle(
            enabled = true,
            currentlyThrottled = false,
            currentTempC = 32f,
            thresholdC = 43f,
            thermalStatusCode = 0,
            batteryLevelPercent = 12,
            isCharging = true
        )
        assertFalse("Low battery while plugged in should not trigger Eco Guard", throttledWhileCharging)
    }

    @Test
    fun `SnappyContextPacker recovers when 400-line ring buffer wraps or container log resets`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cid = 9091
        val initialLines = (1..400).map { "line-$it" }
        SnappyContextPacker.setLastAcknowledgedLogOffset(
            context = context,
            containerId = cid,
            offset = initialLines.size,
            lastAcknowledgedLine = initialLines.last()
        )
        val wrappedLines = (3..402).map { "line-$it" }
        val delta = SnappyContextPacker.filterActiveLogLines(context, cid, wrappedLines)
        assertEquals(listOf("line-401", "line-402"), delta)

        val freshLog = listOf("boot-1", "boot-2")
        val freshDelta = SnappyContextPacker.filterActiveLogLines(context, cid, freshLog)
        assertEquals(freshLog, freshDelta)
    }

    @Test
    fun `WineFileExtensionRegistry preserves trailing arguments for msi and bat paths with spaces`() {
        val msiTokens = WineFileExtensionRegistry.buildLaunchTokensForTarget(
            """"C:\Program Files\My App\setup.msi" /qn ALLUSERS=1"""
        )
        assertEquals(
            listOf("msiexec.exe", "/i", """C:\Program Files\My App\setup.msi""", "/qn", "ALLUSERS=1"),
            msiTokens
        )

        val batTokens = WineFileExtensionRegistry.buildLaunchTokensForTarget(
            """"C:\My Scripts\run app.bat" --fast"""
        )
        assertEquals(
            listOf("cmd.exe", "/c", """C:\My Scripts\run app.bat""", "--fast"),
            batTokens
        )
    }

    @Test
    fun `WineToolsLauncher parseDxDiagReport scopes Sound Devices separately from Display Devices`() {
        val tempPrefix = Files.createTempDirectory("snapvm_dxdiag_test").toFile()
        try {
            val driveC = File(tempPrefix, "drive_c").apply { mkdirs() }
            File(driveC, "dxdiag_report.txt").writeText(
                """
                ---------------
                Display Devices
                ---------------
                      Card name: Turnip Adreno 830
                      Device Name: DISPLAY1
                      Display Memory: 4096 MB
                      Driver Version: 24.3.0
                -------------
                Sound Devices
                -------------
                      Description: SnapVM PulseAudio Bridge
                      Device Name: PulseOut
                """.trimIndent()
            )
            val parsed = WineToolsLauncher.parseDxDiagReport(tempPrefix)
            assertNotNull(parsed)
            assertEquals("Turnip Adreno 830", parsed!!.displayAdapter)
            assertEquals("SnapVM PulseAudio Bridge", parsed.soundDevice)
        } finally {
            tempPrefix.deleteRecursively()
        }
    }

    @Test
    fun `WindowsUnattendedIsoGenerator maps architectures and includes VirtIO driver paths`() {
        val i386Xml = WindowsUnattendedIsoGenerator.buildAutounattendXml(
            WindowsUnattendedConfig(
                architecture = QemuCommandBuilder.ARCH_I386,
                autoLoadVirtioDrivers = true
            )
        )
        assertTrue(i386Xml.contains("processorArchitecture=\"x86\""))
        assertTrue(i386Xml.contains("""w10\x86"""))

        val x64Xml = WindowsUnattendedIsoGenerator.buildAutounattendXml(
            WindowsUnattendedConfig(
                architecture = QemuCommandBuilder.ARCH_X86_64,
                autoLoadVirtioDrivers = true
            )
        )
        assertTrue(x64Xml.contains("processorArchitecture=\"amd64\""))
        assertTrue(x64Xml.contains("""w11\amd64"""))
        assertTrue(x64Xml.contains("""w10\amd64"""))
    }

    @Test
    fun `ContainerLockManager unlinkBeforeWrite removes dangling symlink without throwing`() {
        val tempDir = Files.createTempDirectory("snapvm_symlink_guard").toFile()
        try {
            val target = File(tempDir, "nonexistent_target.bin")
            val link = File(tempDir, "dangling_link.bin")
            Files.createSymbolicLink(link.toPath(), target.toPath())
            assertTrue(Files.isSymbolicLink(link.toPath()))
            ContainerLockManager.unlinkBeforeWrite(link)
            assertFalse(Files.isSymbolicLink(link.toPath()))
            assertFalse(link.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
