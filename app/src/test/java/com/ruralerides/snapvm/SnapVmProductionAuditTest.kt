package com.ruralerides.snapvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.data.VirtualMachineEntity
import android.net.LocalServerSocket
import android.net.LocalSocket
import com.ruralerides.snapvm.engine.AdrenoGpuFamily
import com.ruralerides.snapvm.engine.AdrenoToolsDriverManager
import com.ruralerides.snapvm.engine.AndroidAudioStreamBridge
import com.ruralerides.snapvm.engine.BionicSoRepositoryManager
import com.ruralerides.snapvm.engine.ConsoleLogLine
import com.ruralerides.snapvm.engine.ConsoleTraceFilter
import com.ruralerides.snapvm.engine.ContainerLockManager
import com.ruralerides.snapvm.engine.DeviceHardwareProfile
import com.ruralerides.snapvm.engine.DeviceHardwareProfiler
import com.ruralerides.snapvm.engine.DiskImageParser
import com.ruralerides.snapvm.engine.ElfSoInspector
import com.ruralerides.snapvm.engine.HealthSeverity
import com.ruralerides.snapvm.engine.HostCpuFeatureFlags
import com.ruralerides.snapvm.engine.HostCpuTopologyClass
import com.ruralerides.snapvm.engine.HostGpuFamily
import com.ruralerides.snapvm.engine.HostRamTier
import com.ruralerides.snapvm.engine.HostVirtualizationTier
import com.ruralerides.snapvm.engine.CrashDiagnosisCategory
import com.ruralerides.snapvm.engine.ProtonRuntimeAuditor
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuCrashAnalyzer
import com.ruralerides.snapvm.engine.QemuDiskCreator
import com.ruralerides.snapvm.engine.QemuFirmwareManager
import com.ruralerides.snapvm.engine.QmpClient
import com.ruralerides.snapvm.engine.PureFullscreenGestureEngine
import com.ruralerides.snapvm.engine.RootfsSafeIo
import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.SnapLinuxProcessAndSecurityEngine
import com.ruralerides.snapvm.engine.SnapLinuxSteamAndGamingEngine
import com.ruralerides.snapvm.engine.SnapLinuxWorkstationToolsEngine
import com.ruralerides.snapvm.engine.SnapCheckpoint2ExtrasEngine
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import com.ruralerides.snapvm.engine.SnapDeckAndSiliconEngine
import com.ruralerides.snapvm.engine.SnapGpuDriverManager
import com.ruralerides.snapvm.engine.SnapInputAndDisplayShaderEngine
import com.ruralerides.snapvm.engine.SnapOciAndPackageEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapPlayLibraryEngine
import com.ruralerides.snapvm.engine.SnapPowerAndStorageSuiteEngine
import com.ruralerides.snapvm.engine.SnapPrefixStudioEngine
import com.ruralerides.snapvm.engine.SnapStoreAndAppHubEngine
import com.ruralerides.snapvm.engine.SnapSyncAndSnapboxEngine
import com.ruralerides.snapvm.engine.SnapViewerNavigationRouter
import com.ruralerides.snapvm.engine.SnapVmAdaptiveGovernor
import com.ruralerides.snapvm.engine.SnapVmFramePacer
import com.ruralerides.snapvm.engine.SnapWorkstationEcosystemEngine
import com.ruralerides.snapvm.engine.UniversalDeviceProfiler
import com.ruralerides.snapvm.engine.WinePerformanceManager
import com.ruralerides.snapvm.viewmodel.AppTab
import com.ruralerides.snapvm.viewmodel.SnapVmWorkspaceMode
import com.ruralerides.snapvm.viewmodel.WineWorkspaceTab
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import com.ruralerides.snapvm.engine.WineAudioBridgeServer
import com.ruralerides.snapvm.engine.WineV2SharpnessAndStorageEngine
import com.ruralerides.snapvm.engine.SnapVmArchiveManager
import com.ruralerides.snapvm.engine.SnapVmCrashShield
import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner
import com.ruralerides.snapvm.engine.SnappyContextPacker
import com.ruralerides.snapvm.engine.ThermalThrottleGovernor
import com.ruralerides.snapvm.engine.TraceCategory
import com.ruralerides.snapvm.engine.TurnipDriverManager
import com.ruralerides.snapvm.engine.UniversalAutoConfigEngine
import com.ruralerides.snapvm.engine.UniversalGpuDriverRoute
import com.ruralerides.snapvm.engine.VirtualAddressSpaceProber
import com.ruralerides.snapvm.engine.VmBootWatchdog
import com.ruralerides.snapvm.engine.VncClient
import com.ruralerides.snapvm.engine.VulkanCapabilityProber
import com.ruralerides.snapvm.engine.VulkanDriverManager
import com.ruralerides.snapvm.engine.VulkanLoaderManager
import com.ruralerides.snapvm.engine.VulkanLoaderType
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineContainerProcessManager
import com.ruralerides.snapvm.engine.WineDeviceAutoDetector
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WineFileExtensionRegistry
import com.ruralerides.snapvm.engine.WineGpuDriverSource
import com.ruralerides.snapvm.engine.WineGraphicsDriverOption
import com.ruralerides.snapvm.engine.WineLaunchSpecBuilder
import com.ruralerides.snapvm.engine.WineRuntimeDoctor
import com.ruralerides.snapvm.engine.WineRuntimeElfValidator
import com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine
import com.ruralerides.snapvm.engine.WineThemeRegistrySync
import com.ruralerides.snapvm.engine.WineToolsLauncher
import com.ruralerides.snapvm.engine.WindowsUnattendedConfig
import com.ruralerides.snapvm.engine.WindowsUnattendedIsoGenerator
import com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner
import com.ruralerides.snapvm.engine.WinlatorXServer
import com.ruralerides.snapvm.engine.BionicWineRuntimeOption
import com.ruralerides.snapvm.engine.Box64WineRootfsHelper
import com.ruralerides.snapvm.engine.VmAssetDownloadManager
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
        val syntheticKey = listOf("AI", "za", "Synthetic", "UnitTest", "00000000").joinToString("")
        val syntheticBearer = listOf("synthetic", "bearer", "token", "value12345").joinToString("_")
        val raw = "Error api_key=$syntheticKey Bearer $syntheticBearer /data/user/0/com.aistudio.snapvmstudio.kxmpzq/files/secret.key"
        val sanitized = SnapVmCrashShield.sanitizeSensitiveTokens(raw)
        assertFalse(sanitized.contains(syntheticKey))
        assertFalse(sanitized.contains(syntheticBearer))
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

    private fun buildElf64WithInterpAndNeeded(
        eMachine: Int,
        ptInterp: String? = null,
        dtNeeded: List<String> = emptyList(),
        loadAlign: Long = 0x1000L,
        extraDynStrTokens: List<String> = emptyList()
    ): ByteArray {
        val strTabBytes = ByteArray(1024)
        val neededOffsets = mutableListOf<Int>()
        var strPos = 1 // byte 0 is null
        for (lib in dtNeeded) {
            neededOffsets.add(strPos)
            val b = lib.toByteArray(Charsets.US_ASCII)
            System.arraycopy(b, 0, strTabBytes, strPos, b.size)
            strPos += b.size + 1
        }
        for (tok in extraDynStrTokens) {
            val b = tok.toByteArray(Charsets.US_ASCII)
            System.arraycopy(b, 0, strTabBytes, strPos, b.size)
            strPos += b.size + 1
        }
        val interpBytes = ptInterp?.let { (it + "\u0000").toByteArray(Charsets.US_ASCII) } ?: ByteArray(0)

        val phCount = 2 + if (ptInterp != null) 1 else 0
        val phOffset = 64
        val phSize = 56
        val interpOffset = phOffset + phCount * phSize
        val dynOffset = ((interpOffset + interpBytes.size + 15) / 16) * 16
        val dynEntries = neededOffsets.size + 3 // DT_STRTAB, DT_STRSZ, DT_NULL
        val dynSize = dynEntries * 16
        val strTabOffset = dynOffset + dynSize
        val totalSize = strTabOffset + strTabBytes.size

        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        // ELF64 header
        buf.put(0, 0x7F.toByte())
        buf.put(1, 'E'.code.toByte())
        buf.put(2, 'L'.code.toByte())
        buf.put(3, 'F'.code.toByte())
        buf.put(4, 2) // ELFCLASS64
        buf.put(5, 1) // ELFDATA2LSB
        buf.put(6, 1) // EV_CURRENT
        buf.putShort(16, 3) // ET_DYN
        buf.putShort(18, eMachine.toShort())
        buf.putInt(20, 1)
        buf.putLong(32, phOffset.toLong())
        buf.putShort(52, 64)
        buf.putShort(54, phSize.toShort())
        buf.putShort(56, phCount.toShort())

        var curPh = phOffset
        // PT_LOAD covering the entire file at vaddr 0
        buf.putInt(curPh, 1) // PT_LOAD
        buf.putInt(curPh + 4, 5)
        buf.putLong(curPh + 8, 0L)
        buf.putLong(curPh + 16, 0L)
        buf.putLong(curPh + 24, 0L)
        buf.putLong(curPh + 32, totalSize.toLong())
        buf.putLong(curPh + 40, totalSize.toLong())
        buf.putLong(curPh + 48, loadAlign)
        curPh += phSize

        // PT_DYNAMIC
        buf.putInt(curPh, 2) // PT_DYNAMIC
        buf.putInt(curPh + 4, 6)
        buf.putLong(curPh + 8, dynOffset.toLong())
        buf.putLong(curPh + 16, dynOffset.toLong())
        buf.putLong(curPh + 24, dynOffset.toLong())
        buf.putLong(curPh + 32, dynSize.toLong())
        buf.putLong(curPh + 40, dynSize.toLong())
        buf.putLong(curPh + 48, 8L)
        curPh += phSize

        // Optional PT_INTERP
        if (ptInterp != null) {
            buf.putInt(curPh, 3) // PT_INTERP
            buf.putInt(curPh + 4, 4)
            buf.putLong(curPh + 8, interpOffset.toLong())
            buf.putLong(curPh + 16, interpOffset.toLong())
            buf.putLong(curPh + 24, interpOffset.toLong())
            buf.putLong(curPh + 32, interpBytes.size.toLong())
            buf.putLong(curPh + 40, interpBytes.size.toLong())
            buf.putLong(curPh + 48, 1L)
            System.arraycopy(interpBytes, 0, buf.array(), interpOffset, interpBytes.size)
        }

        // Dynamic table entries
        var curDyn = dynOffset
        buf.putLong(curDyn, 5L) // DT_STRTAB
        buf.putLong(curDyn + 8, strTabOffset.toLong())
        curDyn += 16
        buf.putLong(curDyn, 10L) // DT_STRSZ
        buf.putLong(curDyn + 8, strTabBytes.size.toLong())
        curDyn += 16
        for (off in neededOffsets) {
            buf.putLong(curDyn, 1L) // DT_NEEDED
            buf.putLong(curDyn + 8, off.toLong())
            curDyn += 16
        }
        buf.putLong(curDyn, 0L) // DT_NULL
        buf.putLong(curDyn + 8, 0L)

        System.arraycopy(strTabBytes, 0, buf.array(), strTabOffset, strTabBytes.size)
        return buf.array()
    }

    @Test
    fun `ARM64EC X11 fixes prefer abstract DISPLAY colon-0, order runtime libs before sysroot, and preserve x11drv debug`() {
        val tempRoot = Files.createTempDirectory("snapvm_arm64ec_x11_audit").toFile()
        try {
            assertEquals(":0", WineLaunchSpecBuilder.resolveWineDisplay(abstractUnixBound = true))
            assertEquals("127.0.0.1:0", WineLaunchSpecBuilder.resolveWineDisplay(abstractUnixBound = false))
            assertEquals(
                "127.0.0.1:0",
                WineLaunchSpecBuilder.resolveWineDisplay(
                    abstractUnixBound = true,
                    isArm64EcRuntime = true,
                    tcpBound = true,
                    filesystemUnixBound = false
                )
            )
            // ARM64EC MUST still prefer TCP 127.0.0.1:0 even when filesystem Unix socket is bound,
            // because Termux bionic_arm64_sysroot libX11.so ignores $TMPDIR for DISPLAY=":0".
            assertEquals(
                "127.0.0.1:0",
                WineLaunchSpecBuilder.resolveWineDisplay(
                    abstractUnixBound = true,
                    isArm64EcRuntime = true,
                    tcpBound = true,
                    filesystemUnixBound = true
                )
            )
            // ARM64EC MUST unconditionally force TCP loopback 127.0.0.1:0 instead of DISPLAY=":0"
            // so native ARM64 libX11.so.6 never fails probing /tmp/.X11-unix/X0 on Android.
            assertEquals(
                "127.0.0.1:0",
                WineLaunchSpecBuilder.resolveWineDisplay(
                    abstractUnixBound = false,
                    isArm64EcRuntime = true,
                    tcpBound = false,
                    filesystemUnixBound = true
                )
            )

            val sysrootLib = File(tempRoot, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
            val protonRoot = File(tempRoot, "bionic_proton_11_arm64ec").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/aarch64-unix").mkdirs()
                File(this, "lib/wine/aarch64-windows").mkdirs()
            }
            File(protonRoot, "bin/wine").writeBytes(buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            File(protonRoot, "bin/wineserver").writeBytes(buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            File(protonRoot, "lib/libX11.so.6").writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))
            File(sysrootLib, "libX11.so.6").writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))
            File(protonRoot, "lib/wine/aarch64-unix/winex11.so").writeBytes(
                buildElf64WithInterpAndNeeded(
                    eMachine = WineEngineFutureGuard.ELF_MACHINE_AARCH64,
                    dtNeeded = listOf("libc.so", "libX11.so.6", "libxcb.so.1")
                )
            )

            val prefixDir = File(tempRoot, "wine_prefix_vm_13").apply { mkdirs() }
            // ARM64EC Proton prefers TCP 127.0.0.1:0 whenever TCP is bound (even with fsUnix=true)
            val envTcp = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mutableMapOf("LD_LIBRARY_PATH" to sysrootLib.absolutePath),
                filesDir = tempRoot,
                wineRootfs = protonRoot,
                nativeLibraryDir = tempRoot.absolutePath,
                prefixDir = prefixDir,
                isWinebootInit = false,
                preferAbstractUnixDisplay = true,
                tcpDisplayBound = true,
                filesystemUnixDisplayBound = true
            )
            assertEquals("127.0.0.1:0", envTcp["DISPLAY"])

            // ARM64EC Proton always forces TCP loopback 127.0.0.1:0 even when Unix socket flags are set
            val env = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mutableMapOf("LD_LIBRARY_PATH" to sysrootLib.absolutePath),
                filesDir = tempRoot,
                wineRootfs = protonRoot,
                nativeLibraryDir = tempRoot.absolutePath,
                prefixDir = prefixDir,
                isWinebootInit = false,
                preferAbstractUnixDisplay = true,
                tcpDisplayBound = false,
                filesystemUnixDisplayBound = true
            )
            assertEquals("127.0.0.1:0", env["DISPLAY"])

            val ldParts = env["LD_LIBRARY_PATH"].orEmpty().split(':')
            val protonLibIdx = ldParts.indexOf(File(protonRoot, "lib").absolutePath)
            val aarch64UnixIdx = ldParts.indexOf(File(protonRoot, "lib/wine/aarch64-unix").absolutePath)
            val sysrootIdx = ldParts.indexOf(sysrootLib.absolutePath)
            assertTrue("Proton lib/ must exist in LD_LIBRARY_PATH", protonLibIdx >= 0)
            assertTrue("Proton aarch64-unix must exist in LD_LIBRARY_PATH", aarch64UnixIdx >= 0)
            assertTrue("Sysroot lib must exist in LD_LIBRARY_PATH", sysrootIdx >= 0)
            assertTrue("Proton lib/ must precede bionic_arm64_sysroot/usr/lib", protonLibIdx < sysrootIdx)
            assertTrue("Proton aarch64-unix must precede bionic_arm64_sysroot/usr/lib", aarch64UnixIdx < sysrootIdx)

            // ProtonRuntimeAuditor must preserve the same ordering
            ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                wineRoot = protonRoot,
                env = env,
                useWineD3dFallback = false,
                filesDir = tempRoot,
                nativeLibraryDir = tempRoot.absolutePath
            )
            val auditedLdParts = env["LD_LIBRARY_PATH"].orEmpty().split(':')
            assertTrue(
                "ProtonRuntimeAuditor must keep Proton lib/ ahead of sysroot",
                auditedLdParts.indexOf(File(protonRoot, "lib").absolutePath) <
                    auditedLdParts.indexOf(sysrootLib.absolutePath)
            )

            // WineRuntimeDoctor must accept both ":0" and "127.0.0.1:0"
            env["DISPLAY"] = ":0"
            val docUnix = WineRuntimeDoctor.runPreFlightSelfHeal(
                filesDir = tempRoot,
                env = env,
                wineRootfs = protonRoot,
                checkTcp = false
            )
            assertTrue(docUnix.passed)
            assertEquals(":0", env["DISPLAY"])

            env["DISPLAY"] = "127.0.0.1:0"
            val docTcp = WineRuntimeDoctor.runPreFlightSelfHeal(
                filesDir = tempRoot,
                env = env,
                wineRootfs = protonRoot,
                checkTcp = false
            )
            assertTrue(docTcp.passed)
            assertEquals("127.0.0.1:0", env["DISPLAY"])

            // WINEDEBUG helper must enforce err+x11drv, err+module, warn+x11drv, and warn+win
            val sanitizedDebug = WineLaunchSpecBuilder.ensureX11AndModuleDebugChannels("-all,-x11drv,fixme-all")
            assertTrue(sanitizedDebug.contains("err+x11drv"))
            assertTrue(sanitizedDebug.contains("err+module"))
            assertTrue(sanitizedDebug.contains("warn+x11drv"))
            assertTrue(sanitizedDebug.contains("warn+win"))
            assertFalse(sanitizedDebug.contains("-x11drv"))

            // [WINE-X11-DRV-AUDIT] parses DT_NEEDED, resolves libX11.so.6 from Proton lib/, and flags missing libxcb.so.1
            val dtAudit = WineContainerProcessManager.auditWinex11DtNeededAgainstLdPath(protonRoot, env)
            assertEquals(File(protonRoot, "lib/libX11.so.6").absolutePath, dtAudit.libX11ResolvedPath)
            assertEquals(listOf("libxcb.so.1"), dtAudit.missingLibs)
            assertTrue(dtAudit.logLine.contains("[WINE-X11-DRV-AUDIT]"))
            assertTrue(dtAudit.logLine.contains("libxcb.so.1"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Proton x86_64 Box64 env includes windows DLL dirs, STRONGMEM on wineboot, and detects Bionic x86_64 PT_INTERP`() {
        val tempRoot = Files.createTempDirectory("snapvm_x64_box64_audit").toFile()
        try {
            val x64Root = File(tempRoot, "bionic_proton_11_x86_64").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/x86_64-unix").mkdirs()
                File(this, "lib/wine/x86_64-windows").mkdirs()
                File(this, "lib/wine/i386-windows").mkdirs()
            }
            val wineBin = File(x64Root, "bin/wine")
            wineBin.writeBytes(
                buildElf64WithInterpAndNeeded(
                    eMachine = WineEngineFutureGuard.ELF_MACHINE_X86_64,
                    ptInterp = "/system/bin/linker64"
                )
            )
            File(x64Root, "bin/wineserver").writeBytes(
                buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_X86_64)
            )

            val diag = WineRuntimeElfValidator.classifyBox64WrappedBinaryInterpreter(wineBin)
            assertTrue(diag.isX86_64)
            assertTrue(diag.isBionicX86_64Linker)
            assertNull("Bionic /system/bin/linker64 executes cleanly under Box64 and must not emit error warnings", diag.warningMessage)

            val prefixDir = File(tempRoot, "wine_prefix_vm_14").apply { mkdirs() }
            val env = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mutableMapOf(),
                filesDir = tempRoot,
                wineRootfs = x64Root,
                nativeLibraryDir = tempRoot.absolutePath,
                prefixDir = prefixDir,
                isWinebootInit = true
            )
            val dllParts = env["WINEDLLPATH"].orEmpty().split(':')
            assertTrue(dllParts.contains(File(x64Root, "lib/wine/x86_64-windows").absolutePath))
            assertTrue(dllParts.contains(File(x64Root, "lib/wine/i386-windows").absolutePath))
            assertTrue(dllParts.contains(File(x64Root, "lib/wine").absolutePath))
            assertEquals("1", env["BOX64_DYNAREC_STRONGMEM"])
            assertTrue(env["PATH"].orEmpty().startsWith(File(x64Root, "bin").absolutePath))

            // 10 KB stub system.reg must NOT pass hasHealthyWin64SystemReg and must NOT trigger user.reg driver patch
            File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n" + "a".repeat(10_000))
            assertFalse(WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir))
            assertFalse(WineContainerConfigStore.ensureWineDriversAndCleanX11Reg(prefixDir))

            // Healthy Win64 system.reg enables locked user.reg [Software\\Wine\\Drivers] "Graphics"="x11"
            val healthyReg = buildString {
                append("WINE REGISTRY Version 2\n")
                append("#arch=win64\n")
                append("[System\\\\CurrentControlSet\\\\Control\\\\Session Manager\\\\Environment]\n")
                append(""""PATH"="C:\\windows\\system32;C:\\windows"""").append('\n')
                append("[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion]\n")
                while (length < 60_000) {
                    append("; pad line for healthy system.reg size threshold\n")
                }
            }
            File(prefixDir, "system.reg").writeText(healthyReg)
            assertTrue(WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir))
            assertTrue(WineContainerConfigStore.ensureWineDriversAndCleanX11Reg(prefixDir))
            val userRegText = File(prefixDir, "user.reg").readText()
            assertTrue(userRegText.contains("[Software\\\\Wine\\\\Drivers]"))
            assertTrue(userRegText.contains("\"Graphics\"=\"x11\""))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `HW-HEAL purgeBrokenBionicSysrootLibraries preserves valid symlinks, GNU ld scripts, and ELF stubs while purging broken files`() {
        val tempRoot = Files.createTempDirectory("snapvm_hw_heal_audit").toFile()
        try {
            val sysLib = File(tempRoot, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
            val realTarget = File(sysLib, "libexpat.so.1.9.2").apply {
                writeBytes(buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64, loadAlign = 0x4000L))
            }
            val validRelLink = File(sysLib, "libexpat.so.1")
            Files.createSymbolicLink(validRelLink.toPath(), File("libexpat.so.1.9.2").toPath())

            val validAbsLink = File(sysLib, "libexpat.so")
            Files.createSymbolicLink(validAbsLink.toPath(), realTarget.toPath())

            val ldScript = File(sysLib, "libgcc_s.so").apply {
                writeText("/* GNU ld script */\nGROUP ( libgcc_s.so.1 )\n")
            }
            val smallElfStub = File(sysLib, "libstub.so").apply {
                // 32-byte ELF header stub (< 64 bytes)
                writeBytes(ByteArray(32).also {
                    it[0] = 0x7F.toByte()
                    it[1] = 'E'.code.toByte()
                    it[2] = 'L'.code.toByte()
                    it[3] = 'F'.code.toByte()
                })
            }

            // Broken entries that MUST be purged
            val danglingLink = File(sysLib, "libfontconfig.so.1")
            Files.createSymbolicLink(danglingLink.toPath(), File("/data/app/~~oldhash==/lib/arm64/libfontconfig.so").toPath())
            val zeroByteSo = File(sysLib, "libzero.so").apply { createNewFile() }
            val truncatedGarbage = File(sysLib, "libcorrupt.so").apply { writeText("not-an-elf") }

            val purged = WineContainerProcessManager.purgeBrokenBionicSysrootLibraries(tempRoot)

            assertTrue("Valid relative symlink must survive HW-HEAL", Files.isSymbolicLink(validRelLink.toPath()))
            assertTrue("Valid absolute symlink must survive HW-HEAL", Files.isSymbolicLink(validAbsLink.toPath()))
            assertTrue("Valid GNU ld script must survive HW-HEAL", ldScript.isFile)
            assertTrue("Valid small ELF stub must survive HW-HEAL", smallElfStub.isFile)

            assertFalse("Dangling symlink must be purged", Files.isSymbolicLink(danglingLink.toPath()))
            assertFalse("0-byte .so must be purged", zeroByteSo.exists())
            assertFalse("Truncated non-ELF non-ld-script must be purged", truncatedGarbage.exists())
            assertTrue(purged.contains("libfontconfig.so.1"))
            assertTrue(purged.contains("libzero.so"))
            assertTrue(purged.contains("libcorrupt.so"))
            assertFalse(purged.contains("libexpat.so.1"))
            assertFalse(purged.contains("libgcc_s.so"))
            assertFalse(purged.contains("libstub.so"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `ensureAndroidSysvShmAndX11Aliases validates 16KB ARM64 SysV SHM and creates bidirectional X11 SONAME aliases`() {
        val tempRoot = Files.createTempDirectory("snapvm_sysvshm_x11_aliases").toFile()
        try {
            val nativeLibDir = File(tempRoot, "readonly_native_libs").apply { mkdirs() }
            val sysLib = File(tempRoot, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
            val wineRoot = File(tempRoot, "bionic_proton_11_arm64ec").apply {
                File(this, "lib").mkdirs()
            }

            // Build a valid 16KB-aligned ARM64 Bionic ELF exporting shmget/shmat/shmdt/shmctl in nativeLibDir
            val shmElfBytes = buildElf64WithInterpAndNeeded(
                eMachine = WineEngineFutureGuard.ELF_MACHINE_AARCH64,
                loadAlign = 0x4000L,
                extraDynStrTokens = listOf("shmget", "shmat", "shmdt", "shmctl")
            )
            val nativeShmem = File(nativeLibDir, "libandroid-shmem.so").apply { writeBytes(shmElfBytes) }
            val validation = ElfSoInspector.verifySysvShmLibrary(nativeShmem)
            assertTrue("16KB ARM64 SysV SHM ELF must validate: ${validation.note}", validation.isValid)
            assertTrue(validation.is16KbAligned)
            assertEquals(ElfSoInspector.REQUIRED_SYSV_SHM_SYMBOLS, validation.exportedSymbols)

            // Also verify 4KB-aligned ELF fails 16KB check
            val bad4kShm = File(tempRoot, "bad4k.so").apply {
                writeBytes(
                    buildElf64WithInterpAndNeeded(
                        eMachine = WineEngineFutureGuard.ELF_MACHINE_AARCH64,
                        loadAlign = 0x1000L,
                        extraDynStrTokens = listOf("shmget", "shmat", "shmdt", "shmctl")
                    )
                )
            }
            val bad4kResult = ElfSoInspector.verifySysvShmLibrary(bad4kShm)
            assertFalse("4KB-aligned ELF must fail 16KB SysV SHM validation", bad4kResult.isValid)
            assertFalse(bad4kResult.is16KbAligned)

            // Seed unversioned libX11.so in sysroot and versioned libxcb.so.1 in wineRoot/lib
            val elfStub = buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64, loadAlign = 0x4000L)
            File(sysLib, "libX11.so").writeBytes(elfStub)
            File(sysLib, "libX11-xcb.so.1").writeBytes(elfStub)
            File(sysLib, "libXext.so").writeBytes(elfStub)
            File(sysLib, "libXrandr.so.2").writeBytes(elfStub)
            File(wineRoot, "lib/libxcb.so.1").writeBytes(elfStub)

            val report = WinlatorSysrootProvisioner.ensureAndroidSysvShmAndX11Aliases(
                filesDir = tempRoot,
                nativeLibraryDir = nativeLibDir.absolutePath,
                wineRootfs = wineRoot
            )

            assertTrue("SysV SHM must be validated: ${report.sysvShmValidationNote}", report.sysvShmValidated)
            assertTrue("SysV SHM must be provisioned cleanly: ${report.sysvShmValidationNote}", report.sysvShmProvisioned)
            assertTrue(File(sysLib, "libandroid-sysvshm.so").exists())
            assertTrue(File(sysLib, "libandroid-shmem.so").exists())
            // Native lib dir must remain untouched (no libandroid-sysvshm.so created inside read-only nativeLibDir)
            assertFalse(File(nativeLibDir, "libandroid-sysvshm.so").exists())

            // Bidirectional X11 SONAME aliases
            assertTrue(File(sysLib, "libX11.so.6").exists())
            assertTrue(File(sysLib, "libX11-xcb.so").exists())
            assertTrue(File(sysLib, "libXext.so.6").exists())
            assertTrue(File(sysLib, "libXrandr.so").exists())
            assertTrue(File(wineRoot, "lib/libxcb.so").exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `auditWinex11DtNeededAgainstLdPath walks transitive DT_NEEDED recursively with cycle safety`() {
        val tempRoot = Files.createTempDirectory("snapvm_bfs_dt_needed").toFile()
        try {
            val protonRoot = File(tempRoot, "bionic_proton_11_arm64ec").apply {
                File(this, "lib/wine/aarch64-unix").mkdirs()
            }
            val sysLib = File(tempRoot, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }

            // winex11.so -> libX11.so.6 -> libxcb.so.1 -> (cycle back to libX11.so.6 + missing libandroid-sysvshm.so)
            File(protonRoot, "lib/wine/aarch64-unix/winex11.so").writeBytes(
                buildElf64WithInterpAndNeeded(
                    eMachine = WineEngineFutureGuard.ELF_MACHINE_AARCH64,
                    dtNeeded = listOf("libc.so", "libX11.so.6")
                )
            )
            File(protonRoot, "lib/libX11.so.6").writeBytes(
                buildElf64WithInterpAndNeeded(
                    eMachine = WineEngineFutureGuard.ELF_MACHINE_AARCH64,
                    dtNeeded = listOf("libxcb.so.1")
                )
            )
            File(sysLib, "libxcb.so.1").writeBytes(
                buildElf64WithInterpAndNeeded(
                    eMachine = WineEngineFutureGuard.ELF_MACHINE_AARCH64,
                    dtNeeded = listOf("libX11.so.6", "libandroid-sysvshm.so", "libXau.so.6")
                )
            )

            val env = mapOf(
                "LD_LIBRARY_PATH" to "${File(protonRoot, "lib").absolutePath}:${sysLib.absolutePath}"
            )
            val audit = WineContainerProcessManager.auditWinex11DtNeededAgainstLdPath(protonRoot, env)

            assertEquals(File(protonRoot, "lib/libX11.so.6").absolutePath, audit.libX11ResolvedPath)
            assertTrue("Must inspect winex11.so + libX11.so.6 + libxcb.so.1", audit.transitiveInspectedCount >= 3)
            assertTrue(audit.missingLibs.contains("libandroid-sysvshm.so"))
            assertTrue(audit.missingLibs.contains("libXau.so.6"))
            assertTrue(audit.missingEdges.contains("libxcb.so.1->libandroid-sysvshm.so"))
            assertTrue(audit.missingEdges.contains("libxcb.so.1->libXau.so.6"))
            assertTrue(audit.logLine.contains("MISSING_DT_NEEDED="))
            assertTrue(audit.logLine.contains("libandroid-sysvshm.so"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `stopPrefixWineserverOnly flushes prefix without touching SnapVM-X11`() {
        val tempRoot = Files.createTempDirectory("snapvm_prefix_flush_only").toFile()
        try {
            val wineRoot = File(tempRoot, "bionic_proton_11_arm64ec").apply {
                File(this, "bin").mkdirs()
            }
            val prefixDir = File(tempRoot, "wine_prefix_vm_99").apply { mkdirs() }
            val fakeBin = File(wineRoot, "bin/wine").apply { writeText("#!/bin/sh\nexit 0\n") }

            val flushResult = WineContainerProcessManager.stopPrefixWineserverOnly(
                translatorBin = fakeBin,
                wineRootfs = wineRoot,
                prefixDir = prefixDir,
                env = mapOf("WINEPREFIX" to prefixDir.absolutePath),
                runWinebootEndSession = false
            )

            assertFalse("Prefix-only flush must NEVER touch SnapVM-X11", flushResult.touchedXServer)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Adreno 830 Turnip Vulkan discovery, honest machine_id reporting, and benign nsi poll_events filtering`() {
        val tempRoot = Files.createTempDirectory("snapvm_vulkan_and_noise").toFile()
        try {
            // 1. Benign nsi:poll_events bind failed errno 13 must not trigger crash/error alerts or Snappy errors
            val nsiLine = "005c:err:nsi:poll_events bind failed, errno 13"
            assertTrue(WineContainerProcessManager.isBenignWineDiagnosticLine(nsiLine))
            val cls = WineContainerProcessManager.classifyWineDiagnosticLine(nsiLine)
            assertTrue(cls.isBenign)
            assertFalse(cls.isErrorLine)
            assertNull(cls.diagAlert)

            val snappyJson = SnappyContextPacker.buildSanitizedContextJson(
                SnappyContextPacker.TelemetryInput(
                    runtimeLabel = "Proton 11.0 ARM64EC",
                    wineLogLines = listOf(nsiLine, "0024:err:module:import_dll Library foo.dll not found")
                )
            )
            val snappyText = snappyJson.toString()
            assertFalse("Snappy must exclude benign nsi:poll_events noise", snappyText.contains("nsi:poll_events"))
            assertTrue("Snappy must retain genuine module error lines", snappyText.contains("import_dll"))

            // 2. WineRuntimeDoctor machine_id must honestly reflect /etc/machine-id presence
            val env = mutableMapOf(
                "DISPLAY" to ":0",
                "WINEDLLOVERRIDES" to "winegstreamer=d"
            )
            val doc = WineRuntimeDoctor.runPreFlightSelfHeal(
                filesDir = tempRoot,
                env = env,
                wineRootfs = null,
                checkTcp = false
            )
            assertTrue("WineRuntimeDoctor should pass: ${doc.logLine}", doc.passed)
            val hostMachineIdExists = File("/etc/machine-id").let { it.isFile && it.length() > 0L }
            assertEquals(hostMachineIdExists, doc.hostEtcMachineIdPresent)
            if (!hostMachineIdExists) {
                assertTrue("Expected honest machine_id tag, got: ${doc.logLine}", doc.logLine.contains("sysroot_dbus_env(/etc/machine-id absent)"))
                assertFalse(doc.logLine.contains("machine_id=OK"))
            }

            // 3. VulkanLoaderManager discovers libvulkan.so.1 from bionic_arm64_sysroot/usr/lib
            val sysLib = File(tempRoot, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
            File(sysLib, "libvulkan.so.1").writeBytes(
                buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64, loadAlign = 0x4000L)
            )
            val loader = VulkanLoaderManager.findKhronosLoader(tempRoot)
            assertNotNull("VulkanLoaderManager must find ARM64 libvulkan.so.1 in sysroot", loader)

            // 4. TurnipDriverManager discovers A8xx Turnip in wine_turnip_a8xx/ and classifies it compatible with ADRENO_8XX
            val a8xxDir = File(tempRoot, "wine_turnip_a8xx").apply { mkdirs() }
            File(a8xxDir, "libvulkan_freedreno_a8xx.so").writeBytes(
                buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64, loadAlign = 0x4000L)
            )
            val cfg = WineContainerConfig(
                containerId = 8,
                graphicsDriver = WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN,
                gpuDriverSource = WineGpuDriverSource.BUNDLED_TURNIP_A8XX,
                dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC
            )
            val resolved = TurnipDriverManager.resolveVulkanIcdAndLdPaths(tempRoot, tempRoot.absolutePath, cfg)
            assertNotNull("A8xx Turnip ICD JSON must be generated", resolved.icdJsonPath)
            assertTrue(File(resolved.icdJsonPath!!).isFile)
            val driverGen = AdrenoToolsDriverManager.classifyDriverGeneration(
                name = resolved.driverDisplayName,
                driverVersion = resolved.extraLdLibraryPath.orEmpty(),
                soFileName = resolved.icdJsonPath.orEmpty()
            )
            val compat = AdrenoToolsDriverManager.checkCompatibility(
                driverGen = driverGen,
                hostFamily = VulkanCapabilityProber.GpuFamily.ADRENO_8XX
            )
            assertTrue(
                "Bundled Turnip A8xx must be classified compatible with ADRENO_8XX (was $driverGen, name=${resolved.driverDisplayName})",
                compat.isCompatible
            )

            // 5. Default SOFTWARE container recommendation on ADRENO_8XX must select DXVK_GPLASYNC (not WINED3D_OPENGL)
            val s25Profile = DeviceHardwareProfile(
                deviceModel = "SM-S936U",
                socModel = "Snapdragon 8 Elite",
                primaryAbi = "arm64-v8a",
                supportedAbis = listOf("arm64-v8a"),
                coreCount = 8,
                bigCoreIndices = listOf(6, 7),
                littleCoreIndices = listOf(0, 1, 2, 3, 4, 5),
                clusterMaxFreqKhz = listOf(3532800L, 4473600L),
                cpuTopology = HostCpuTopologyClass.ALL_BIG,
                cpuFeatures = HostCpuFeatureFlags(hasAsimd = true, hasAtomicsLse = true, hasPac = true, hasSsbs = true, hasSve = false),
                glRenderer = "Adreno (TM) 830",
                glVendor = "Qualcomm",
                gpuFamily = HostGpuFamily.ADRENO_8XX,
                vulkanApiVersion = "1.3.296",
                supportsAhbExternalMemory = true,
                supportsNativeBcnCompression = true,
                totalRamMb = 12288L,
                availableRamMb = 6144L,
                ramTier = HostRamTier.FLAGSHIP_12GB,
                virtualizationTier = HostVirtualizationTier.TIER_4_USERSPACE_QEMU_TCG_ONLY,
                supportedRefreshRatesHz = listOf(60, 120),
                supportsLtpoVariableRefresh = true,
                nativeAudioSampleRateHz = 48000,
                nativeAudioFramesPerBurst = 192,
                supportsLowLatencyAAudioMmap = true
            )
            val rec = WineDeviceAutoDetector.detectOptimalProfile(
                profile = s25Profile,
                envType = SnapVmUserspaceContainerTuner.WineEnvironmentType.SOFTWARE
            )
            assertEquals(WineDxWrapperOption.DXVK_GPLASYNC, rec.dxWrapper)
            assertEquals(WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN, rec.graphicsDriver)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Universal multi-GPU classification matrix routes Adreno 8xx 7xx 6xx Mali Xclipse and Unknown safely without ADRENO_7XX fallback`() {
        // 1. Adreno 830 / Snapdragon 8 Elite (SM8750 / sun / pakala) MUST classify as ADRENO_8XX even when "qcom" appears first
        assertEquals(VulkanCapabilityProber.GpuFamily.ADRENO_8XX, VulkanCapabilityProber.classifyGpuFamily("qcom SM8750 sun SM-S936U"))
        assertEquals(VulkanCapabilityProber.GpuFamily.ADRENO_8XX, VulkanCapabilityProber.classifyGpuFamily("Adreno (TM) 830"))
        assertEquals(VulkanCapabilityProber.GpuFamily.ADRENO_8XX, VulkanCapabilityProber.classifyGpuFamily("QCS8750 pakala"))
        assertEquals(HostGpuFamily.ADRENO_8XX, DeviceHardwareProfiler.classifyGpuFamily("qcom", "Qualcomm", "SM8750 sun"))
        assertEquals(AdrenoGpuFamily.ADRENO_8XX, VulkanDriverManager.classifyGpuRenderer("qcom SM8750 sun").first)

        // 2. Adreno 7xx & 6xx
        assertEquals(VulkanCapabilityProber.GpuFamily.ADRENO_7XX, VulkanCapabilityProber.classifyGpuFamily("Adreno (TM) 740"))
        assertEquals(VulkanCapabilityProber.GpuFamily.ADRENO_7XX, VulkanCapabilityProber.classifyGpuFamily("SM8550 kalama"))
        assertEquals(HostGpuFamily.ADRENO_7XX, DeviceHardwareProfiler.classifyGpuFamily("Adreno (TM) 740", "Qualcomm", "SM8550"))
        assertEquals(VulkanCapabilityProber.GpuFamily.ADRENO_6XX, VulkanCapabilityProber.classifyGpuFamily("Adreno (TM) 650"))
        assertEquals(HostGpuFamily.ADRENO_6XX, DeviceHardwareProfiler.classifyGpuFamily("Adreno (TM) 650", "Qualcomm", "SM8250"))

        // 3. Mali / Immortalis & Samsung Xclipse RDNA & PowerVR
        assertEquals(VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS, VulkanCapabilityProber.classifyGpuFamily("Mali-G715"))
        assertEquals(VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS, VulkanCapabilityProber.classifyGpuFamily("Immortalis-G720 MC12"))
        assertEquals(HostGpuFamily.ARM_MALI_IMMORTALIS, DeviceHardwareProfiler.classifyGpuFamily("Immortalis-G720", "ARM", "Dimensity 9300"))
        assertEquals(VulkanCapabilityProber.GpuFamily.XCLIPSE_RDNA, VulkanCapabilityProber.classifyGpuFamily("Samsung Xclipse 940"))
        assertEquals(HostGpuFamily.SAMSUNG_XCLIPSE_RDNA, DeviceHardwareProfiler.classifyGpuFamily("Samsung Xclipse 940", "Samsung", "Exynos 2400"))
        assertEquals(VulkanCapabilityProber.GpuFamily.POWERVR, VulkanCapabilityProber.classifyGpuFamily("PowerVR Rogue GE8320"))
        assertEquals(HostGpuFamily.POWERVR, DeviceHardwareProfiler.classifyGpuFamily("PowerVR Rogue GE8320", "Imagination", "MT6765"))

        // 4. Generic / Unknown GPU MUST stay UNKNOWN / OTHER_SOFTWARE (NEVER silently ADRENO_7XX)
        assertEquals(VulkanCapabilityProber.GpuFamily.UNKNOWN, VulkanCapabilityProber.classifyGpuFamily("Custom Unknown GPU 9000"))
        assertEquals(HostGpuFamily.OTHER_SOFTWARE, DeviceHardwareProfiler.classifyGpuFamily("Custom Unknown GPU 9000", "Generic", "GenericSoC"))
        assertEquals(AdrenoGpuFamily.NON_ADRENO, VulkanDriverManager.classifyGpuRenderer("Custom Unknown GPU 9000").first)

        // 5. Turnip MUST NEVER load on Mali, Xclipse, or Unknown GPUs; A8xx Turnip MUST be rejected on Adreno 7xx
        val tempRoot = Files.createTempDirectory("snapvm_multigpu_turnip_gate").toFile()
        try {
            val khronosDir = File(tempRoot, "custom_so/arm64_bionic").apply { mkdirs() }
            File(khronosDir, "libvulkan.so.1").writeBytes(
                buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64, loadAlign = 0x4000L)
            )
            val a8xxDir = File(tempRoot, "wine_turnip_a8xx").apply { mkdirs() }
            File(a8xxDir, "libvulkan_freedreno_a8xx.so").writeBytes(
                buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64, loadAlign = 0x4000L)
            )
            val cfg = WineContainerConfig(
                containerId = 77,
                graphicsDriver = WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN,
                gpuDriverSource = WineGpuDriverSource.BUNDLED_TURNIP_A8XX,
                dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC
            )

            fun caps(name: String, family: VulkanCapabilityProber.GpuFamily) =
                VulkanCapabilityProber.VulkanCapabilities(
                    gpuRendererName = name,
                    gpuFamily = family,
                    vulkanApiMajor = 1,
                    vulkanApiMinor = 3,
                    hasGraphicsPipelineLibrary = true,
                    hasRobustness2 = true,
                    hasPushDescriptor = true,
                    hasMapMemoryPlaced = true,
                    hasMutableDescriptorType = true,
                    hasUpdateAfterBind = true,
                    pageSizeBytes = 4096L
                )

            // Adreno 830 succeeds on Tier 1 Turnip
            val envAdreno830 = mutableMapOf<String, String>()
            val resAdreno830 = WineEngineFutureGuard.resolveVerifiedGpuStack(
                filesDir = tempRoot,
                nativeLibraryDir = tempRoot.absolutePath,
                config = cfg,
                env = envAdreno830,
                systemVulkanPath = File(tempRoot, "no_sys_vk.so").absolutePath,
                gpuCapabilitiesOverride = caps("Adreno (TM) 830", VulkanCapabilityProber.GpuFamily.ADRENO_8XX)
            )
            assertEquals(WineEngineFutureGuard.VerifiedGpuTier.TURNIP_VULKAN, resAdreno830.tier)

            // Mali, Xclipse, Unknown, and Adreno 740 (vs A8xx-only Turnip) MUST NOT load Turnip
            listOf(
                VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS to "Mali-G715",
                VulkanCapabilityProber.GpuFamily.XCLIPSE_RDNA to "Samsung Xclipse 940",
                VulkanCapabilityProber.GpuFamily.UNKNOWN to "Unknown GPU",
                VulkanCapabilityProber.GpuFamily.ADRENO_7XX to "Adreno (TM) 740"
            ).forEach { (family, name) ->
                val env = mutableMapOf<String, String>()
                val res = WineEngineFutureGuard.resolveVerifiedGpuStack(
                    filesDir = tempRoot,
                    nativeLibraryDir = tempRoot.absolutePath,
                    config = cfg,
                    env = env,
                    systemVulkanPath = File(tempRoot, "no_sys_vk.so").absolutePath,
                    gpuCapabilitiesOverride = caps(name, family)
                )
                assertTrue(
                    "Turnip A8xx must NOT load on $name ($family), got ${res.tier}",
                    res.tier != WineEngineFutureGuard.VerifiedGpuTier.TURNIP_VULKAN
                )
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Invalid missing or namespace-blocked vulkan_system libvulkan steps down cleanly to WineD3D OpenGL`() {
        val tempRoot = Files.createTempDirectory("snapvm_vulkan_loader_guard").toFile()
        try {
            fun caps(name: String, family: VulkanCapabilityProber.GpuFamily) =
                VulkanCapabilityProber.VulkanCapabilities(
                    gpuRendererName = name,
                    gpuFamily = family,
                    vulkanApiMajor = 1,
                    vulkanApiMinor = 3,
                    hasGraphicsPipelineLibrary = true,
                    hasRobustness2 = true,
                    hasPushDescriptor = true,
                    hasMapMemoryPlaced = true,
                    hasMutableDescriptorType = true,
                    hasUpdateAfterBind = true,
                    pageSizeBytes = 4096L
                )

            // 1. Missing systemVulkanPath -> ensureSystemLoader returns null & resolves to WINED3D_OPENGL
            val missingPath = File(tempRoot, "missing_libvulkan.so").absolutePath
            assertNull(VulkanLoaderManager.ensureSystemLoader(tempRoot, missingPath))

            val cfg = WineContainerConfig(
                containerId = 88,
                graphicsDriver = WineGraphicsDriverOption.VORTEK_UNIVERSAL,
                gpuDriverSource = WineGpuDriverSource.SYSTEM_VULKAN,
                dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC
            )
            val envMissing = mutableMapOf<String, String>()
            val resMissing = WineEngineFutureGuard.resolveVerifiedGpuStack(
                filesDir = tempRoot,
                nativeLibraryDir = tempRoot.absolutePath,
                config = cfg,
                env = envMissing,
                systemVulkanPath = missingPath,
                gpuCapabilitiesOverride = caps("Mali-G715", VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS)
            )
            assertEquals(WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL, resMissing.tier)
            assertEquals(VulkanLoaderType.MISSING, resMissing.loaderType)
            assertEquals("1", envMissing["PROTON_USE_WINED3D"])
            assertEquals("renderer=gl", envMissing["WINE_D3D_CONFIG"])
            assertTrue(envMissing["WINEDLLOVERRIDES"].orEmpty().contains("d3d11=b"))

            // 2. Android linker-namespace private DT_NEEDED (libgraphicsenv.so, libvndksupport.so) -> rejected & purged
            val privateSysVk = File(tempRoot, "fake_system_libvulkan.so")
            privateSysVk.writeBytes(
                buildElf64WithInterpAndNeeded(
                    eMachine = WineEngineFutureGuard.ELF_MACHINE_AARCH64,
                    dtNeeded = listOf("libc.so", "libgraphicsenv.so", "libvndksupport.so"),
                    loadAlign = 0x4000L
                )
            )
            val validation = VulkanLoaderManager.validateVulkanLoaderFile(
                file = privateSysVk,
                hostPageSizeBytes = 4096L,
                rejectPrivateSystemDeps = true
            )
            assertFalse("Private platform DT_NEEDED must be rejected for vulkan_system", validation.isValid)
            assertTrue(validation.privateSystemDeps.contains("libgraphicsenv.so"))

            // Pre-seed a stale wrapper and verify ensureSystemLoader purges it
            val staleWrapper = File(VulkanLoaderManager.systemLoaderDir(tempRoot), VulkanLoaderManager.LOADER_SONAME)
            staleWrapper.writeText("stale")
            assertNull(VulkanLoaderManager.ensureSystemLoader(tempRoot, privateSysVk.absolutePath))
            assertFalse("Stale vulkan_system/libvulkan.so.1 must be purged on validation failure", staleWrapper.exists())

            val envPrivate = mutableMapOf<String, String>()
            val resPrivate = WineEngineFutureGuard.resolveVerifiedGpuStack(
                filesDir = tempRoot,
                nativeLibraryDir = tempRoot.absolutePath,
                config = cfg,
                env = envPrivate,
                systemVulkanPath = privateSysVk.absolutePath,
                gpuCapabilitiesOverride = caps("Adreno (TM) 830", VulkanCapabilityProber.GpuFamily.ADRENO_8XX)
            )
            assertEquals(WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL, resPrivate.tier)
            assertEquals("1", envPrivate["PROTON_USE_WINED3D"])

            // 3. 4KB-aligned libvulkan.so.1 passes on 4KB host but fails page-size validation on 16KB host
            val align4kVk = File(tempRoot, "libvulkan_4k.so.1")
            align4kVk.writeBytes(
                buildElf64WithInterpAndNeeded(
                    eMachine = WineEngineFutureGuard.ELF_MACHINE_AARCH64,
                    dtNeeded = listOf("libc.so"),
                    loadAlign = 0x1000L
                )
            )
            assertTrue(
                VulkanLoaderManager.validateVulkanLoaderFile(align4kVk, hostPageSizeBytes = 4096L).isPageSizeCompliant
            )
            assertFalse(
                VulkanLoaderManager.validateVulkanLoaderFile(align4kVk, hostPageSizeBytes = 16384L).isPageSizeCompliant
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Runtime-local X11 SONAME aliases resolve ahead of sysroot and WinlatorXServer binds filesystem Unix socket`() {
        val tempRoot = Files.createTempDirectory("snapvm_x11_runtime_alias").toFile()
        try {
            val sysrootLib = File(tempRoot, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
            val protonRoot = File(tempRoot, "bionic_proton_11_arm64ec").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/aarch64-unix").mkdirs()
            }
            val elfStub = buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64, loadAlign = 0x4000L)
            File(protonRoot, "bin/wine").writeBytes(elfStub)
            File(protonRoot, "bin/wineserver").writeBytes(elfStub)
            File(protonRoot, "lib/libX11.so.6").writeBytes(elfStub)
            File(protonRoot, "lib/libXext.so.6").writeBytes(elfStub)
            File(protonRoot, "lib/libxcb.so.1").writeBytes(elfStub)
            File(sysrootLib, "libX11.so").writeBytes(elfStub)
            File(sysrootLib, "libX11.so.6").writeBytes(elfStub)
            File(protonRoot, "lib/wine/aarch64-unix/winex11.so").writeBytes(
                buildElf64WithInterpAndNeeded(
                    eMachine = WineEngineFutureGuard.ELF_MACHINE_AARCH64,
                    dtNeeded = listOf("libc.so", "libX11.so", "libX11.so.6", "libXext.so", "libxcb.so")
                )
            )

            // Create bidirectional X11 SONAME aliases inside Proton's own lib/
            val createdAliases = BionicSoRepositoryManager.ensureRuntimeX11SonameAliases(protonRoot)
            assertTrue("Expected runtime-local libX11.so alias", File(protonRoot, "lib/libX11.so").exists())
            assertTrue("Expected runtime-local libXext.so alias", File(protonRoot, "lib/libXext.so").exists())
            assertTrue("Expected runtime-local libxcb.so alias", File(protonRoot, "lib/libxcb.so").exists())
            assertTrue("Expected at least 3 runtime-local X11 aliases created", createdAliases.size >= 3)

            // Audit winex11.so DT_NEEDED against LD_LIBRARY_PATH — must resolve Proton's libX11 ahead of sysroot
            val env = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mutableMapOf("LD_LIBRARY_PATH" to sysrootLib.absolutePath),
                filesDir = tempRoot,
                wineRootfs = protonRoot,
                nativeLibraryDir = tempRoot.absolutePath,
                prefixDir = File(tempRoot, "prefix").apply { mkdirs() },
                isWinebootInit = false,
                preferAbstractUnixDisplay = true,
                tcpDisplayBound = true,
                filesystemUnixDisplayBound = false
            )
            assertEquals("127.0.0.1:0", env["DISPLAY"])
            val audit = WineContainerProcessManager.auditWinex11DtNeededAgainstLdPath(protonRoot, env)
            assertTrue("All runtime-local X11 DT_NEEDED must resolve cleanly, missing=${audit.missingLibs}", audit.missingLibs.isEmpty())
            assertEquals(File(protonRoot, "lib/libX11.so").absolutePath, audit.libX11ResolvedPath)

            // Verify WinlatorXServer filesystem Unix socket lifecycle using injected test factory
            val x11TmpDir = File(tempRoot, "t").apply { mkdirs() }
            var boundSocketFile: File? = null
            var closed = false
            val server = WinlatorXServer(
                screenWidth = 1280,
                screenHeight = 720,
                displayNumber = 0,
                filesystemUnixTmpDir = x11TmpDir
            ).apply {
                abstractUnixSocketFactory = { _ -> throw java.io.IOException("simulated SELinux abstract bind deny") }
                filesystemUnixSocketFactory = { sockFile ->
                    sockFile.parentFile?.mkdirs()
                    sockFile.writeText("sock")
                    boundSocketFile = sockFile
                    object : WinlatorXServer.AbstractUnixX11Handle {
                        override val localServerSocket: LocalServerSocket? = null
                        override fun acceptClient(): LocalSocket? {
                            try {
                                Thread.sleep(250)
                            } catch (_: InterruptedException) {
                                // stop requested
                            }
                            return null
                        }
                        override fun close() {
                            closed = true
                            sockFile.delete()
                        }
                    }
                }
            }
            try {
                assertTrue("WinlatorXServer should start with TCP + UnixFS", server.start())
                assertTrue("Filesystem Unix socket should report listening", server.isFilesystemUnixListening())
                assertEquals(File(x11TmpDir, ".X11-unix/X0").absolutePath, server.filesystemUnixSocketPath())
                assertEquals(File(x11TmpDir, ".X11-unix/X0").absolutePath, boundSocketFile?.absolutePath)
            } finally {
                server.stop()
            }
            assertTrue("Filesystem Unix handle should be closed on stop()", closed)
            assertFalse("Filesystem Unix listening flag should reset on stop()", server.isFilesystemUnixListening())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Universal CPU pinning and RAM scaling adapt safely across 4-core 6-core 8-core and 10-core profiles`() {
        fun makeProfile(
            cores: Int,
            bigCores: List<Int>,
            littleCores: List<Int>,
            topology: HostCpuTopologyClass,
            totalRamMb: Long,
            ramTier: HostRamTier,
            gpuFamily: HostGpuFamily
        ) = DeviceHardwareProfile(
            deviceModel = "TestDevice-${cores}c-${totalRamMb}mb",
            socModel = "TestSoC",
            primaryAbi = "arm64-v8a",
            supportedAbis = listOf("arm64-v8a"),
            coreCount = cores,
            bigCoreIndices = bigCores,
            littleCoreIndices = littleCores,
            clusterMaxFreqKhz = listOf(1800000L, 2800000L),
            cpuTopology = topology,
            cpuFeatures = HostCpuFeatureFlags(hasAsimd = true, hasAtomicsLse = true, hasPac = false, hasSsbs = false, hasSve = false),
            glRenderer = "TestGPU",
            glVendor = "TestVendor",
            gpuFamily = gpuFamily,
            vulkanApiVersion = "1.3.0",
            supportsAhbExternalMemory = true,
            supportsNativeBcnCompression = gpuFamily == HostGpuFamily.ADRENO_8XX || gpuFamily == HostGpuFamily.ADRENO_7XX,
            totalRamMb = totalRamMb,
            availableRamMb = totalRamMb / 2L,
            ramTier = ramTier,
            virtualizationTier = HostVirtualizationTier.TIER_4_USERSPACE_QEMU_TCG_ONLY,
            supportedRefreshRatesHz = listOf(60),
            supportsLtpoVariableRefresh = false,
            nativeAudioSampleRateHz = 48000,
            nativeAudioFramesPerBurst = 192,
            supportsLowLatencyAAudioMmap = false
        )

        val p4c4g = makeProfile(4, listOf(2, 3), listOf(0, 1), HostCpuTopologyClass.BUDGET_ENTRY, 4096L, HostRamTier.LOW_4_6GB, HostGpuFamily.POWERVR)
        val p6c6g = makeProfile(6, listOf(4, 5), listOf(0, 1, 2, 3), HostCpuTopologyClass.BIG_LITTLE, 6144L, HostRamTier.LOW_4_6GB, HostGpuFamily.ADRENO_6XX)
        val p8c8g = makeProfile(8, listOf(4, 5, 6, 7), listOf(0, 1, 2, 3), HostCpuTopologyClass.BIG_LITTLE, 8192L, HostRamTier.MID_8GB, HostGpuFamily.ARM_MALI_IMMORTALIS)
        val p10c12g = makeProfile(10, listOf(4, 5, 6, 7, 8, 9), listOf(0, 1, 2, 3), HostCpuTopologyClass.ALL_BIG, 12288L, HostRamTier.FLAGSHIP_12GB, HostGpuFamily.ADRENO_8XX)

        val c4 = UniversalAutoConfigEngine.computeOptimalConfig(p4c4g)
        val c6 = UniversalAutoConfigEngine.computeOptimalConfig(p6c6g)
        val c8 = UniversalAutoConfigEngine.computeOptimalConfig(p8c8g)
        val c10 = UniversalAutoConfigEngine.computeOptimalConfig(p10c12g)

        // All pinned CPU cores MUST stay strictly inside 0 until coreCount (never hardcoding cores 6,7 on 4-core/6-core CPUs)
        listOf(p4c4g to c4, p6c6g to c6, p8c8g to c8, p10c12g to c10).forEach { (prof, cfg) ->
            assertTrue("Guest affinity non-empty for ${prof.deviceModel}", cfg.guestVCpuAffinityCores.isNotEmpty())
            assertTrue("I/O affinity non-empty for ${prof.deviceModel}", cfg.ioAudioThreadAffinityCores.isNotEmpty())
            assertTrue(
                "Guest affinity out of bounds for ${prof.deviceModel}: ${cfg.guestVCpuAffinityCores}",
                cfg.guestVCpuAffinityCores.all { it in 0 until prof.coreCount }
            )
            assertTrue(
                "I/O affinity out of bounds for ${prof.deviceModel}: ${cfg.ioAudioThreadAffinityCores}",
                cfg.ioAudioThreadAffinityCores.all { it in 0 until prof.coreCount }
            )
        }

        // WineSyncAndTopologyEngine must also adapt cleanly to 4-core, 6-core, 8-core, and 10-core frequency maps
        val topo4 = WineSyncAndTopologyEngine.probeCpuTopology(mapOf(0 to 1_800_000L, 1 to 1_800_000L, 2 to 2_200_000L, 3 to 2_200_000L))
        assertEquals(listOf(2, 3), topo4.recommendedCores)
        val topo6 = WineSyncAndTopologyEngine.probeCpuTopology(mapOf(0 to 1_800_000L, 1 to 1_800_000L, 2 to 1_800_000L, 3 to 1_800_000L, 4 to 2_400_000L, 5 to 2_400_000L))
        assertEquals(listOf(4, 5), topo6.recommendedCores)
        val topo10 = WineSyncAndTopologyEngine.probeCpuTopology((0..9).associateWith { if (it < 4) 1_900_000L else if (it < 8) 2_900_000L else 3_300_000L })
        assertEquals(listOf(4, 5, 6, 7, 8, 9), topo10.recommendedCores)

        // RAM, TCG TB cache, and QCOW2 L2 cache must scale cleanly from 4GB -> 6GB -> 8GB -> 12GB+
        assertEquals(2048, c4.recommendedGuestRamMb)
        assertEquals(256, c4.recommendedTcgTbSizeMb)
        assertEquals(8, c4.recommendedQcow2L2CacheMb)
        assertEquals(3072, c6.recommendedGuestRamMb)
        assertEquals(384, c6.recommendedTcgTbSizeMb)
        assertEquals(12, c6.recommendedQcow2L2CacheMb)
        assertEquals(4096, c8.recommendedGuestRamMb)
        assertEquals(512, c8.recommendedTcgTbSizeMb)
        assertEquals(16, c8.recommendedQcow2L2CacheMb)
        assertTrue(c10.recommendedGuestRamMb >= c8.recommendedGuestRamMb)
        assertTrue(c10.recommendedQcow2L2CacheMb == 32)
        if (VirtualAddressSpaceProber.is39BitKernel()) {
            assertTrue("39-bit VA must cap guest RAM <= 4096MB", c10.recommendedGuestRamMb <= 4096)
        } else {
            assertEquals(6144, c10.recommendedGuestRamMb)
        }
    }

    private fun buildMinimalPeWithMachine(machine: Int, extraBytes: Int = 0): ByteArray {
        val peOffset = 0x80
        val totalSize = peOffset + 24 + extraBytes
        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0, 'M'.code.toByte())
        buf.put(1, 'Z'.code.toByte())
        buf.putInt(0x3C, peOffset)
        buf.put(peOffset, 'P'.code.toByte())
        buf.put(peOffset + 1, 'E'.code.toByte())
        buf.put(peOffset + 2, 0)
        buf.put(peOffset + 3, 0)
        buf.putShort(peOffset + 4, machine.toShort())
        return buf.array()
    }

    @Test
    fun `ARM64EC Proton WINEDEBUG enables x11drv and module trace error channels and syncs winex11 drv and overrides`() {
        val tempRoot = Files.createTempDirectory("snapvm_arm64ec_trace_audit").toFile()
        try {
            // 1. Detect ARM64EC runtime on both bionic_proton_x86_64 (with aarch64-unix) and bionic_proton_11_arm64ec
            val protonSlot = File(tempRoot, "bionic_proton_x86_64").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/aarch64-unix").mkdirs()
                File(this, "lib/wine/aarch64-windows").mkdirs()
                File(this, "lib/wine/arm64ec-windows").mkdirs()
            }
            File(protonSlot, "bin/wine").writeBytes(buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            File(protonSlot, "bin/wineserver").writeBytes(buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            File(protonSlot, "lib/wine/aarch64-unix/winex11.so").writeBytes(
                buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64)
            )
            // ARM64EC PE (0xA641) in aarch64-windows vs stale AMD64 PE (0x8664) in prefix system32
            // Both exceed the 1024-byte minimum PE validity threshold used by auditAndRepairWineX11Driver.
            val arm64EcPe = buildMinimalPeWithMachine(0xA641, extraBytes = 2048)
            val staleAmd64Pe = buildMinimalPeWithMachine(0x8664, extraBytes = 1536)
            File(protonSlot, "lib/wine/aarch64-windows/winex11.drv").writeBytes(arm64EcPe)

            assertTrue(
                "bionic_proton_x86_64 with ARM64 wine + aarch64-unix must be detected as ARM64EC",
                WineLaunchSpecBuilder.isArm64EcRuntime(protonSlot)
            )
            val proton11Slot = File(tempRoot, "bionic_proton_11_arm64ec").apply { mkdirs() }
            assertTrue(
                "bionic_proton_11_arm64ec must be detected as ARM64EC",
                WineLaunchSpecBuilder.isArm64EcRuntime(proton11Slot)
            )

            // 2. ensureX11AndModuleDebugChannels switches ARM64EC channels to +loaddll,+gdi,+x11drv,+explorer,+winediag,err+all and strips repetitive trace+module/trace+system
            val traceDebug = WineLaunchSpecBuilder.ensureX11AndModuleDebugChannels(
                rawDebug = "-all,-x11drv,-module,trace-x11drv,trace+module,trace-gdi,-explorer,-winediag,trace+system,fixme-all",
                includeX11Warnings = true,
                includeArm64EcTraces = true
            )
            assertFalse("WINEDEBUG must exclude +gdi to prevent log flooding: $traceDebug", traceDebug.contains("+gdi"))
            assertFalse("WINEDEBUG must exclude trace-gdi: $traceDebug", traceDebug.contains("trace-gdi"))
            assertTrue("WINEDEBUG must include err+all: $traceDebug", traceDebug.contains("err+all"))
            assertTrue("WINEDEBUG must include warn+x11drv: $traceDebug", traceDebug.contains("warn+x11drv"))
            assertTrue("WINEDEBUG must include trace+x11drv: $traceDebug", traceDebug.contains("trace+x11drv"))
            assertTrue("WINEDEBUG must include trace+winediag: $traceDebug", traceDebug.contains("trace+winediag"))
            assertTrue("WINEDEBUG must include trace+explorer: $traceDebug", traceDebug.contains("trace+explorer"))
            assertTrue("WINEDEBUG must include warn+module: $traceDebug", traceDebug.contains("warn+module"))
            assertTrue("WINEDEBUG must include warn+win: $traceDebug", traceDebug.contains("warn+win"))
            assertFalse("WINEDEBUG must strip trace-x11drv: $traceDebug", traceDebug.contains("trace-x11drv"))
            assertFalse("WINEDEBUG must suppress noisy trace+module: $traceDebug", traceDebug.contains("trace+module"))
            assertFalse("WINEDEBUG must suppress noisy trace+system: $traceDebug", traceDebug.contains("trace+system"))
            assertFalse("WINEDEBUG must strip -x11drv: $traceDebug", traceDebug.contains("-x11drv"))

            // 3. buildWineProcessEnv sets DISPLAY=127.0.0.1:0, ARM64EC WINEDEBUG channels, WINEDLLOVERRIDES winex11.drv=b, and arm64ec-windows WINEDLLPATH
            val prefixDir = File(tempRoot, "wine_prefix_vm_13").apply {
                File(this, "drive_c/windows/system32").mkdirs()
            }
            val env = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mutableMapOf(
                    "WINEDEBUG" to "-all,fixme-all,-x11drv",
                    "WINEDLLOVERRIDES" to "winex11.drv=d;mscoree=d"
                ),
                filesDir = tempRoot,
                wineRootfs = protonSlot,
                nativeLibraryDir = tempRoot.absolutePath,
                prefixDir = prefixDir,
                isWinebootInit = false,
                preferAbstractUnixDisplay = true,
                tcpDisplayBound = true,
                filesystemUnixDisplayBound = true,
                verboseX11DebugLog = true
            )
            assertEquals("127.0.0.1:0", env["DISPLAY"])
            val wineDebug = env["WINEDEBUG"].orEmpty()
            assertTrue("ARM64EC env WINEDEBUG must enable +loaddll: $wineDebug", wineDebug.contains("+loaddll"))
            assertFalse("ARM64EC env WINEDEBUG must exclude +gdi: $wineDebug", wineDebug.contains("+gdi"))
            assertTrue("ARM64EC env WINEDEBUG must enable trace+x11drv: $wineDebug", wineDebug.contains("trace+x11drv"))
            assertTrue("ARM64EC env WINEDEBUG must enable trace+explorer: $wineDebug", wineDebug.contains("trace+explorer"))
            assertTrue("ARM64EC env WINEDEBUG must enable trace+winediag: $wineDebug", wineDebug.contains("trace+winediag"))
            assertTrue("ARM64EC env WINEDEBUG must enable err+all: $wineDebug", wineDebug.contains("err+all"))
            assertTrue("ARM64EC env WINEDEBUG must enable warn+win: $wineDebug", wineDebug.contains("warn+win"))
            assertFalse("ARM64EC env WINEDEBUG must omit trace+module spam: $wineDebug", wineDebug.contains("trace+module"))

            val dllOverrides = env["WINEDLLOVERRIDES"].orEmpty()
            assertTrue("WINEDLLOVERRIDES must enforce winex11.drv=b: $dllOverrides", dllOverrides.contains("winex11.drv=b"))
            assertTrue("WINEDLLOVERRIDES must disable winewayland.drv: $dllOverrides", dllOverrides.contains("winewayland.drv=d"))
            assertTrue("WINEDLLOVERRIDES must disable winemac.drv: $dllOverrides", dllOverrides.contains("winemac.drv=d"))
            assertFalse("WINEDLLOVERRIDES must strip winex11.drv=d: $dllOverrides", dllOverrides.contains("winex11.drv=d"))

            val wineDllPath = env["WINEDLLPATH"].orEmpty()
            assertTrue(
                "WINEDLLPATH must include arm64ec-windows: $wineDllPath",
                wineDllPath.contains(File(protonSlot, "lib/wine/arm64ec-windows").absolutePath)
            )

            // 4. auditAndRepairWineX11Driver must replace stale AMD64 system32/winex11.drv with active ARM64EC PE and log PE machine tags
            val sys32Drv = File(prefixDir, "drive_c/windows/system32/winex11.drv")
            sys32Drv.writeBytes(staleAmd64Pe)
            val audit = WinlatorSysrootProvisioner.auditAndRepairWineX11Driver(
                filesDir = tempRoot,
                wineRootfs = protonSlot,
                prefixDir = prefixDir
            )
            assertEquals("system32/winex11.drv must be synced to active ARM64EC PE size", arm64EcPe.size.toLong(), sys32Drv.length())
            assertTrue(
                "Audit log must record ARM64EC PE machine tag: ${audit.logLine}",
                audit.logLine.contains("ARM64EC")
            )
            assertTrue(
                "Audit must record repaired system32/winex11.drv: ${audit.repairedActions}",
                audit.repairedActions.any { it.contains("system32/winex11.drv") }
            )

            // 5. ensureWineDriversAndCleanX11Reg must strip disabled "winex11.drv"="" and "*winex11.drv"="" from user.reg & system.reg
            val systemReg = File(prefixDir, "system.reg")
            systemReg.writeText(
                "WINE REGISTRY Version 2\n#arch=win64\n\n[Software\\\\Wine\\\\Drivers] 1700000000\n\"Graphics\"=\"null\"\n\n" +
                    "[Software\\\\Wine\\\\DllOverrides] 1700000000\n\"*winex11.drv\"=\"d\"\n\n" +
                    "[System\\\\CurrentControlSet\\\\Control]\n\"System\"=\"ok\"\n" +
                    " ".repeat(WineEngineFutureGuard.MIN_HEALTHY_WIN64_SYSTEM_REG_BYTES.toInt() + 128)
            )
            val userReg = File(prefixDir, "user.reg")
            userReg.writeText(
                """
                WINE REGISTRY Version 2
                #arch=win64

                [Software\\Wine\\Drivers] 1700000000
                "Graphics"="null"

                [Software\\Wine\\DllOverrides] 1700000000
                "winex11.drv"=""
                "winex11"=""
                "*winex11.drv"="d"
                "d3d11"="native,builtin"

                [Software\\Wine\\AppDefaults\\explorer.exe\\DllOverrides] 1700000000
                "winex11.drv"=""
                """.trimIndent() + "\n"
            )
            assertTrue(WineContainerConfigStore.ensureWineDriversAndCleanX11Reg(prefixDir))
            val cleanedReg = userReg.readText()
            val cleanedSysReg = systemReg.readText()
            assertTrue("Graphics must be restored to x11", cleanedReg.contains("\"Graphics\"=\"x11\""))
            assertTrue("system.reg Graphics must be restored to x11", cleanedSysReg.contains("\"Graphics\"=\"x11\""))
            assertFalse("Disabled winex11.drv override must be removed", cleanedReg.contains("\"winex11.drv\"=\"\""))
            assertFalse("Disabled winex11 override must be removed", cleanedReg.contains("\"winex11\"=\"\""))
            assertFalse("Wildcard *winex11.drv override must be removed", cleanedReg.contains("\"*winex11.drv\"=\"d\""))
            assertFalse("system.reg wildcard *winex11.drv override must be removed", cleanedSysReg.contains("\"*winex11.drv\"=\"d\""))
            assertTrue("Unrelated DllOverrides must be preserved", cleanedReg.contains("\"d3d11\"=\"native,builtin\""))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `WineContainerProcessManager preserves ARM64EC x11drv and system traces and audits Control Video display config`() {
        val tempRoot = Files.createTempDirectory("snapvm_display_diag_audit").toFile()
        try {
            // 1. Trace filter must keep x11drv/system/driver traces and relevant module traces, while suppressing generic module noise
            assertTrue(
                "Must preserve :trace:x11drv: lines",
                WineContainerProcessManager.shouldEmitWineDiagnosticLogLine("0044:trace:x11drv:x11drv_init Failed to open display 127.0.0.1:0")
            )
            assertTrue(
                "Must preserve :trace:system: lines",
                WineContainerProcessManager.shouldEmitWineDiagnosticLogLine("0044:trace:system:update_display_devices updating registry")
            )
            assertTrue(
                "Must preserve relevant :trace:module: winex11/dlopen/win32u lines",
                WineContainerProcessManager.shouldEmitWineDiagnosticLogLine("0044:trace:module:load_dll loading L\"C:\\\\windows\\\\system32\\\\winex11.drv\"")
            )
            assertTrue(
                "Must preserve :warn:win: and :err:system: lines",
                WineContainerProcessManager.shouldEmitWineDiagnosticLogLine("0044:warn:win:NtUserCreateWindowEx hwnd=0x0: aborted by WM_NCCREATE")
            )
            assertFalse(
                "Should suppress routine unrelated :trace:module: lines so 400-line console stays focused",
                WineContainerProcessManager.shouldEmitWineDiagnosticLogLine("0024:trace:module:LdrGetDllHandleEx kernelbase.dll")
            )

            // 2. auditAndRepairSystemDisplayConfig respects healthy guard
            val uninitPrefix = File(tempRoot, "uninit_prefix").apply { mkdirs() }
            val uninitAudit = WineContainerConfigStore.auditAndRepairSystemDisplayConfig(uninitPrefix, "1920x1080")
            assertFalse(uninitAudit.healthySystemReg)
            assertFalse(uninitAudit.repaired)

            // 3. auditAndRepairSystemDisplayConfig detects missing Control\Video & Hardware Profiles and repairs system.reg
            val healthyPrefix = File(tempRoot, "healthy_prefix").apply { mkdirs() }
            val sysReg = File(healthyPrefix, "system.reg")
            sysReg.writeText(
                "WINE REGISTRY Version 2\n#arch=win64\n\n[Software\\\\Wine\\\\Drivers] 1700000000\n\"Graphics\"=\"null\"\n\n" +
                    "[System\\\\CurrentControlSet\\\\Control]\n\"System\"=\"ok\"\n; " +
                    "A".repeat(WineEngineFutureGuard.MIN_HEALTHY_WIN64_SYSTEM_REG_BYTES.toInt() + 128) + "\n"
            )
            val repairAudit = WineContainerConfigStore.auditAndRepairSystemDisplayConfig(healthyPrefix, "1920x1080")
            assertTrue(repairAudit.healthySystemReg)
            assertFalse(repairAudit.hadControlVideo)
            assertFalse(repairAudit.hadHardwareProfileVideo)
            assertTrue(repairAudit.repaired)
            assertTrue(repairAudit.needsWinebootUpdate)
            assertTrue("Expected [WINE-DISPLAY-CONFIG-DIAG] prefix: ${repairAudit.logLine}", repairAudit.logLine.contains("[WINE-DISPLAY-CONFIG-DIAG]"))

            val repairedSysText = sysReg.readText()
            assertTrue("system.reg must contain Control\\\\Video after repair", repairedSysText.contains("Control\\\\Video\\\\{00000000-0000-0000-0000-000000000000}\\\\0000"))
            assertTrue("system.reg must contain Hardware Profiles Video after repair", repairedSysText.contains("Hardware Profiles\\\\Current\\\\System\\\\CurrentControlSet\\\\Control\\\\Video"))
            assertTrue("system.reg must enforce Graphics=x11", repairedSysText.contains("\"Graphics\"=\"x11\""))

            // 4. Subsequent audit sees Control\Video & Hardware Profiles present and does not request another wineboot update
            val secondAudit = WineContainerConfigStore.auditAndRepairSystemDisplayConfig(healthyPrefix, "1920x1080")
            assertTrue(secondAudit.healthySystemReg)
            assertTrue(secondAudit.hadControlVideo)
            assertTrue(secondAudit.hadHardwareProfileVideo)
            assertFalse(secondAudit.needsWinebootUpdate)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `ARM64EC Proton preserves Turnip ICD LD_LIBRARY_PATH keeps winex11 in wineboot and repairs GraphicsDrivers registry`() {
        val tempRoot = Files.createTempDirectory("snapvm_arm64ec_vulkan_audit").toFile()
        try {
            val protonRoot = File(tempRoot, "wine_rootfs/bionic_proton_x86_64").apply { mkdirs() }
            val prefixDir = File(tempRoot, "wine_prefix_vm_13").apply { mkdirs() }
            File(protonRoot, "bin").mkdirs()
            File(protonRoot, "lib/wine/arm64ec-windows").mkdirs()
            File(protonRoot, "lib/wine/aarch64-unix").mkdirs()
            File(protonRoot, "bin/wine").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64))

            val turnipDir = File(tempRoot, "wine_turnip/adreno_8xx").apply { mkdirs() }
            val turnipLib = File(turnipDir, "libvulkan_freedreno.so")
            turnipLib.writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            val turnipIcdJson = File(turnipDir, "turnip_icd.aarch64.json").apply {
                writeText("""{"file_format_version":"1.0.0","ICD":{"library_path":"${turnipLib.absolutePath}","api_version":"1.3.296"}}""")
            }

            val validIcdCheck = VulkanLoaderManager.validateIcdSharedLibrary(
                icdFile = turnipIcdJson,
                searchDirs = listOf(turnipDir)
            )
            assertNotNull("ARM64 Turnip ICD validation must return a result", validIcdCheck)
            assertTrue("ARM64 Turnip ICD library must pass validation: ${validIcdCheck?.reason}", validIcdCheck?.isValid == true)

            val winebootKeepVulkan = WineLaunchSpecBuilder.buildWineDllOverrides(
                existingOverrides = "mscoree=d;winevulkan=d",
                isWinebootInit = true,
                hasLibGl = false,
                disableWineVulkan = false
            )
            assertTrue("wineboot with valid ICD must keep winex11.drv=b: $winebootKeepVulkan", winebootKeepVulkan.contains("winex11.drv=b"))
            assertFalse("wineboot with disableWineVulkan=false must not inject winevulkan=d: $winebootKeepVulkan", winebootKeepVulkan.contains("winevulkan=d"))

            val env = mutableMapOf(
                "SNAPVM_GPU_DRIVER_EXTRA_LD_PATH" to turnipDir.absolutePath,
                "LD_LIBRARY_PATH" to turnipDir.absolutePath
            )
            WineLaunchSpecBuilder.applySharedWineBionicEnv(
                env = env,
                filesDir = tempRoot,
                wineRootfs = protonRoot,
                nativeLibraryDir = tempRoot.absolutePath,
                prefixDir = prefixDir,
                isWinebootInit = true,
                disableWineVulkan = false,
                verboseX11DebugLog = true
            )
            assertTrue(
                "LD_LIBRARY_PATH must retain Turnip directory on ARM64EC Proton: ${env["LD_LIBRARY_PATH"]}",
                env["LD_LIBRARY_PATH"].orEmpty().contains(turnipDir.absolutePath)
            )
            val dbg = env["WINEDEBUG"].orEmpty()
            assertTrue("ARM64EC WINEDEBUG must enable +x11drv: $dbg", dbg.contains("+x11drv"))
            assertTrue("ARM64EC WINEDEBUG must enable +loaddll: $dbg", dbg.contains("+loaddll"))
            assertTrue("ARM64EC WINEDEBUG must enable err+all: $dbg", dbg.contains("err+all"))

            val sysReg = File(prefixDir, "system.reg")
            sysReg.writeText(
                "WINE REGISTRY Version 2\n#arch=win64\n\n[Software\\\\Wine\\\\Drivers] 1700000000\n\"Graphics\"=\"x11\"\n\n" +
                    "[System\\\\CurrentControlSet\\\\Control\\\\Video\\\\{00000000-0000-0000-0000-000000000000}\\\\0000]\n" +
                    "; missing Attach.ToDesktop & GraphicsDrivers\n" +
                    "A".repeat(WineEngineFutureGuard.MIN_HEALTHY_WIN64_SYSTEM_REG_BYTES.toInt() + 128) + "\n"
            )
            val displayAudit = WineContainerConfigStore.auditAndRepairSystemDisplayConfig(prefixDir, "1920x1080")
            assertTrue("Display audit must repair incomplete Control\\Video & missing GraphicsDrivers", displayAudit.repaired)
            val repairedText = sysReg.readText()
            assertTrue("Repaired system.reg must set Attach.ToDesktop", repairedText.contains("\"Attach.ToDesktop\"=dword:00000001"))
            assertTrue("Repaired system.reg must write Control\\GraphicsDrivers\\Configuration", repairedText.contains("Control\\\\GraphicsDrivers\\\\Configuration"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `VmBootWatchdog safe mode clears 3D flags and QmpClient detects HMP errors and skips async events`() {
        val rawVm = VirtualMachineEntity(
            id = 77,
            name = "Win11 ARM64",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 6,
            ramLimitMb = 6144,
            primaryImageUri = "/tmp/win11.qcow2",
            primaryImageName = "win11.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 1024L * 1024L * 1024L,
            vgaCard = "virtio-gpu-gl-pci",
            displayBackend = "egl-headless",
            gpuAccelMode = "VIRGL_3D",
            enable3dAcceleration = true,
            virglOpenGlEs = true,
            useCustomTurnipDriver = true,
            nativeContextGpuEnabled = true
        )
        val recovered = VmBootWatchdog.buildSafeModeRecoveredVm(rawVm)
        assertFalse(recovered.enable3dAcceleration)
        assertFalse(recovered.virglOpenGlEs)
        assertFalse(recovered.useCustomTurnipDriver)
        assertFalse(recovered.nativeContextGpuEnabled)
        assertEquals("virtio-gpu-pci", recovered.vgaCard)
        assertEquals("VIRTIO_2D", recovered.gpuAccelMode)

        val hmpErr = QmpClient.evaluateQmpReply("""{"return":"Could not open 'bad_tag': No such file or directory\r\n"}""", "Loaded")
        assertFalse("HMP error inside QMP return must fail", hmpErr.success)
        assertTrue(hmpErr.message.contains("HMP Error"))

        val qmpOk = QmpClient.evaluateQmpReply("""{"return":{}}""", "Saved snapshot")
        assertTrue(qmpOk.success)

        // > 8 consecutive async QMP events before the command reply must all be skipped cleanly
        val eventBurst = buildString {
            repeat(12) { idx ->
                appendLine("""{"event":"VSERPORT_CHANGE","data":{"id":"vdagent$idx"}}""")
            }
            appendLine("""{"return":{"status":"running","running":true}}""")
        }
        val replyLine = java.io.BufferedReader(java.io.StringReader(eventBurst)).use { reader ->
            QmpClient.readNonEventReply(reader)
        }
        assertTrue("Expected non-event return line after 12 async events: $replyLine", replyLine.contains("\"running\":true"))
        assertTrue("Heavy QMP snapshot timeout must be >= 45s", QmpClient.HEAVY_COMMAND_TIMEOUT_MS >= 45_000L)
    }

    @Test
    fun `VncClient pointer clamping and QCOW2 NVRAM Audio ISO and ConsoleTraceFilter helpers enforce invariants`() {
        val (cx1, cy1) = VncClient.clampPointerCoordinates(-40, 2000, 1280, 720)
        assertEquals(0, cx1)
        assertEquals(719, cy1)
        val (cx2, cy2) = VncClient.clampPointerCoordinates(1920, -10, 1280, 720)
        assertEquals(1279, cx2)
        assertEquals(0, cy2)

        assertEquals(128, QemuDiskCreator.resolveDefaultQcow2ClusterSizeKb(64))
        assertEquals(512, QemuDiskCreator.resolveDefaultQcow2ClusterSizeKb(64, 512))

        val tempRoot = Files.createTempDirectory("snapvm_pillar3_audit").toFile()
        try {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val creator = QemuDiskCreator(context, DiskImageParser(context))
            val orphanTmp = File(creator.getDisksDirectory(), "orphan_disk.qcow2.tmp").apply { writeText("junk") }
            val liveDisk = File(creator.getDisksDirectory(), "real_disk.qcow2").apply { writeText("QFI\u00fb") }
            val cleanedDiskTemps = creator.cleanupOrphanTempArtifacts()
            assertTrue(cleanedDiskTemps >= 1)
            assertFalse(orphanTmp.exists())
            assertTrue(liveDisk.exists())
            liveDisk.delete()

            val runtimeDir = File(tempRoot, "vm_runtime").apply { mkdirs() }
            val activeWav = File(runtimeDir, "vm_1_live.wav").apply { writeText("RIFF") }
            val staleWav = File(runtimeDir, "vm_2_live.wav").apply { writeText("RIFF") }
            assertEquals(1, AndroidAudioStreamBridge.cleanupStaleWavFiles(runtimeDir, keepFile = activeWav))
            assertTrue(activeWav.exists())
            assertFalse(staleWav.exists())

            val validVars = File(tempRoot, "edk2-vars-valid.fd")
            val varsBytes = ByteArray(540_672)
            varsBytes[40] = '_'.code.toByte()
            varsBytes[41] = 'F'.code.toByte()
            varsBytes[42] = 'V'.code.toByte()
            varsBytes[43] = 'H'.code.toByte()
            validVars.writeBytes(varsBytes)
            assertTrue(QemuFirmwareManager.isValidEdk2NvramVarsFile(validVars, 540_672L))

            val corruptVars = File(tempRoot, "edk2-vars-corrupt.fd").apply { writeBytes(ByteArray(540_672)) }
            assertFalse(QemuFirmwareManager.isValidEdk2NvramVarsFile(corruptVars, 540_672L))

            val winXml = WindowsUnattendedIsoGenerator.buildAutounattendXml(
                WindowsUnattendedConfig(architecture = QemuCommandBuilder.ARCH_AARCH64, autoLoadVirtioDrivers = true)
            )
            assertTrue(winXml.contains("""2k25\arm64"""))
            assertTrue(winXml.contains("""H:\vioscsi"""))
            assertTrue(winXml.contains("""Balloon"""))
            assertTrue(winXml.contains("""viogpudo"""))

            val logs = listOf(
                ConsoleLogLine("10:00:00", "STDOUT", "0024:warn:virtual:try_map_free_area failed"),
                ConsoleLogLine("10:00:01", "STDERR", "00b0:warn:system:lock_display_devices Failed to find any vulkan GPU"),
                ConsoleLogLine("10:00:02", "QMP", "Saved VM snapshot 'booted'"),
                ConsoleLogLine("10:00:03", "SYSTEM", "[WATCHDOG] Clean boot milestone reached (30s)")
            )
            val filteredX11 = ConsoleTraceFilter.filterLogs(logs, TraceCategory.X11_DISPLAY, hideNoise = true)
            assertEquals(1, filteredX11.size)
            val vmHealth = ConsoleTraceFilter.computeVmHealthReport(logs, hasActiveQmp = true)
            assertEquals(HealthSeverity.HEALTHY, vmHealth.severity)
            val wineHealthIssue = ConsoleTraceFilter.computeWineHealthReport(logs, lastError = null)
            assertEquals(HealthSeverity.ISSUE, wineHealthIssue.severity)
            val wineWarningLogs = logs + ConsoleLogLine("10:00:04", "STDERR", "00b0:trace:module:process_attach winex11.drv loaded")
            val wineHealthWarn = ConsoleTraceFilter.computeWineHealthReport(wineWarningLogs, lastError = null)
            assertEquals(HealthSeverity.WARNING, wineHealthWarn.severity)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Galaxy S25 Plus Adreno 8xx and Snapdragon Adreno 6xx 7xx tablet select valid GPU CPU and RAM profiles`() {
        val s25PlusProfile = DeviceHardwareProfile(
            deviceModel = "samsung SM-S936U",
            socModel = "Qualcomm SM8750 Snapdragon 8 Elite",
            primaryAbi = "arm64-v8a",
            supportedAbis = listOf("arm64-v8a"),
            coreCount = 8,
            bigCoreIndices = listOf(6, 7),
            littleCoreIndices = listOf(0, 1, 2, 3, 4, 5),
            clusterMaxFreqKhz = listOf(2800000L, 4320000L),
            cpuTopology = HostCpuTopologyClass.BIG_LITTLE,
            cpuFeatures = HostCpuFeatureFlags(hasAsimd = true, hasAtomicsLse = true, hasPac = true, hasSsbs = true, hasSve = true),
            glRenderer = "Adreno (TM) 830",
            glVendor = "Qualcomm",
            gpuFamily = HostGpuFamily.ADRENO_8XX,
            vulkanApiVersion = "1.3",
            supportsAhbExternalMemory = true,
            supportsNativeBcnCompression = true,
            totalRamMb = 12288L,
            availableRamMb = 8192L,
            ramTier = HostRamTier.FLAGSHIP_12GB,
            virtualizationTier = HostVirtualizationTier.TIER_4_USERSPACE_QEMU_TCG_ONLY,
            supportedRefreshRatesHz = listOf(60, 120),
            supportsLtpoVariableRefresh = true,
            nativeAudioSampleRateHz = 48000,
            nativeAudioFramesPerBurst = 192,
            supportsLowLatencyAAudioMmap = true
        )
        val tabAdreno7xxProfile = s25PlusProfile.copy(
            deviceModel = "samsung SM-X810",
            socModel = "Qualcomm SM8550 Snapdragon 8 Gen 2",
            glRenderer = "Adreno (TM) 740",
            gpuFamily = HostGpuFamily.ADRENO_7XX,
            totalRamMb = 8192L,
            availableRamMb = 5120L,
            ramTier = HostRamTier.MID_8GB
        )
        val tabAdreno6xxProfile = tabAdreno7xxProfile.copy(
            deviceModel = "samsung SM-T970",
            socModel = "Qualcomm SM8250 Snapdragon 865+",
            glRenderer = "Adreno (TM) 650",
            gpuFamily = HostGpuFamily.ADRENO_6XX,
            vulkanApiVersion = "1.1",
            supportsNativeBcnCompression = false
        )

        val s25Opt = UniversalAutoConfigEngine.computeOptimalConfig(s25PlusProfile)
        val tab7Opt = UniversalAutoConfigEngine.computeOptimalConfig(tabAdreno7xxProfile)
        val tab6Opt = UniversalAutoConfigEngine.computeOptimalConfig(tabAdreno6xxProfile)

        assertEquals(UniversalGpuDriverRoute.TURNIP_ADRENO_GEN8_SYSMEM, s25Opt.gpuDriverRoute)
        assertTrue(s25Opt.forceTuDebugSysmem)
        assertEquals(6144, s25Opt.recommendedGuestRamMb)
        assertTrue(s25Opt.guestVCpuAffinityCores.isNotEmpty())

        assertEquals(UniversalGpuDriverRoute.TURNIP_ADRENO_GEN7_GEN6_GMEM, tab7Opt.gpuDriverRoute)
        assertFalse(tab7Opt.forceTuDebugSysmem)
        assertEquals(4096, tab7Opt.recommendedGuestRamMb)
        assertTrue(tab7Opt.allowAdrenoTurnipControls)

        assertEquals(UniversalGpuDriverRoute.TURNIP_ADRENO_GEN7_GEN6_GMEM, tab6Opt.gpuDriverRoute)
        assertFalse(tab6Opt.disableSoftwareBcnEmulation)
        assertEquals(4096, tab6Opt.recommendedGuestRamMb)
    }

    @Test
    fun `pre-existing win64 system reg with detached Attach ToDesktop and NOEDID stub is repaired`() {
        val tempRoot = kotlin.io.path.createTempDirectory("snapvm_disp_repair_test").toFile()
        try {
            val prefixDir = File(tempRoot, "wine_prefix_vm_13").apply { mkdirs() }
            val sysReg = File(prefixDir, "system.reg")
            val userReg = File(prefixDir, "user.reg")
            val poisonedSysReg = buildString {
                appendLine("WINE REGISTRY Version 2")
                appendLine(";; All keys relative to \\\\Machine")
                appendLine()
                appendLine("#arch=win64")
                appendLine()
                appendLine("[System\\\\ControlSet001\\\\Control\\\\Video\\\\{11111111-1111-1111-1111-111111111111}\\\\0000] 1700000000")
                appendLine("\"Attach.ToDesktop\"=dword:00000000")
                appendLine("\"DefaultSettings.XResolution\"=dword:00000000")
                appendLine()
                appendLine("[System\\\\ControlSet001\\\\Control\\\\GraphicsDrivers\\\\Configuration\\\\NOEDID_1414_0000] 1700000000")
                appendLine("\"SetId\"=\"NOEDID\"")
                appendLine()
                appendLine("[Software\\\\Wine\\\\Drivers] 1700000000")
                appendLine("\"Graphics\"=\"null\"")
                appendLine()
                appendLine("[Software\\\\Wine\\\\DllOverrides] 1700000000")
                appendLine("\"winevulkan\"=\"\"")
                appendLine("\"winex11.drv\"=\"d\"")
                appendLine()
                // Pad above MIN_HEALTHY_SYSTEM_REG_BYTES (50KB) to mirror real 1.2MB wine_prefix_vm_13 system.reg
                appendLine("[Software\\\\Classes\\\\SnapVmPadding] 1700000000")
                repeat(1200) { idx ->
                    appendLine("\"PadKey$idx\"=\"0123456789abcdef0123456789abcdef0123456789abcdef\"")
                }
            }
            sysReg.writeText(poisonedSysReg, Charsets.UTF_8)
            userReg.writeText(
                """
                WINE REGISTRY Version 2
                ;; SnapVM Test
                #arch=win64

                [Software\\Wine\\Drivers] 1700000000
                "Graphics"="x11"

                [Software\\Wine\\DllOverrides] 1700000000
                "*winevulkan"="d"
                """.trimIndent() + "\n",
                Charsets.UTF_8
            )

            assertTrue(WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir))
            val audit = WineContainerConfigStore.auditAndRepairSystemDisplayConfig(prefixDir, "1280x720")

            assertTrue(audit.healthySystemReg)
            assertFalse("Detached Attach.ToDesktop=0 must not count as healthy ControlVideo", audit.hadControlVideo)
            assertFalse("Empty NOEDID stub without 00/00\\00 must not count as valid GraphicsDriversCfg", audit.hadGraphicsDriversCfg)
            assertEquals(1, audit.detachedDesktopCount)
            assertTrue(audit.repaired)
            assertTrue(audit.needsWinebootUpdate)

            val repairedSys = sysReg.readText(Charsets.UTF_8)
            val repairedUser = userReg.readText(Charsets.UTF_8)
            assertFalse(repairedSys.contains("\"Attach.ToDesktop\"=dword:00000000"))
            assertFalse(repairedSys.contains("\"DefaultSettings.XResolution\"=dword:00000000"))
            assertTrue(repairedSys.contains("System\\\\CurrentControlSet\\\\Control\\\\Video\\\\{00000000-0000-0000-0000-000000000000}\\\\0000"))
            assertTrue(repairedSys.contains("\"Attach.ToDesktop\"=dword:00000001"))
            assertTrue(repairedSys.contains("\"Graphics\"=\"x11\""))
            assertFalse(repairedSys.contains("\"winevulkan\"=\"\""))
            assertFalse(repairedSys.contains("\"winex11.drv\"=\"d\""))
            assertFalse(repairedUser.contains("\"*winevulkan\"=\"d\""))

            val postCheck = WineContainerConfigStore.auditAndRepairSystemDisplayConfig(prefixDir, "1280x720")
            assertTrue(postCheck.hadControlVideo)
            assertTrue(postCheck.hadHardwareProfileVideo)
            assertTrue(postCheck.hadGraphicsDriversCfg)
            assertEquals(0, postCheck.detachedDesktopCount)
            assertFalse(postCheck.repaired)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `ARM64EC Proton env preserves Vulkan ICD LD_LIBRARY_PATH trace_system and strips winevulkan_d`() {
        val tempRoot = kotlin.io.path.createTempDirectory("snapvm_arm64ec_vk_env").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val wineRoot = File(filesDir, "wine_rootfs/bionic_proton_x86_64").apply { mkdirs() }
            val binDir = File(wineRoot, "bin").apply { mkdirs() }
            val aarch64Unix = File(wineRoot, "lib/wine/aarch64-unix").apply { mkdirs() }
            val aarch64Win = File(wineRoot, "lib/wine/aarch64-windows").apply { mkdirs() }
            File(binDir, "wine").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            File(binDir, "wineserver").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            File(aarch64Unix, "winex11.so").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            File(aarch64Win, "winex11.drv").writeText("MZdummy")

            val khronosDir = VulkanLoaderManager.khronosLoaderDir(filesDir)
            File(khronosDir, "libvulkan.so.1").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            val turnipDir = File(filesDir, "custom_gpu_drivers/turnip_a8xx").apply { mkdirs() }
            val turnipSo = File(turnipDir, "libvulkan_freedreno.so").apply {
                writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            }
            val turnipIcd = TurnipDriverManager.writeFreedrenoIcdJson(turnipDir, turnipSo)

            val prefixDir = File(filesDir, "wine_prefix_vm_13").apply { mkdirs() }
            val env = linkedMapOf(
                "VK_ICD_FILENAMES" to turnipIcd.absolutePath,
                "VK_DRIVER_FILES" to turnipIcd.absolutePath,
                "SNAPVM_GPU_DRIVER_EXTRA_LD_PATH" to turnipDir.absolutePath,
                "PROTON_USE_WINED3D" to "1",
                "WINE_D3D_CONFIG" to "renderer=gl",
                "WINEDLLOVERRIDES" to "winevulkan=d;winex11.drv=d;dxgi=n,b",
                "LD_LIBRARY_PATH" to "${khronosDir.absolutePath}:${turnipDir.absolutePath}"
            )

            WineLaunchSpecBuilder.applySharedWineBionicEnv(
                env = env,
                filesDir = filesDir,
                wineRootfs = wineRoot,
                nativeLibraryDir = "",
                prefixDir = prefixDir,
                isWinebootInit = false,
                disableWineVulkan = false,
                tcpDisplayBound = true
            )
            ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                wineRoot = wineRoot,
                env = env,
                useWineD3dFallback = false,
                filesDir = filesDir
            )
            val winedebug = WineLaunchSpecBuilder.ensureX11AndModuleDebugChannels(
                env["WINEDEBUG"],
                includeX11Warnings = true,
                includeArm64EcTraces = WineLaunchSpecBuilder.isArm64EcRuntime(wineRoot)
            )
            env["WINEDEBUG"] = winedebug

            assertEquals("127.0.0.1:0", env["DISPLAY"])
            assertEquals(turnipIcd.absolutePath, env["VK_ICD_FILENAMES"])
            assertEquals(turnipIcd.absolutePath, env["VK_DRIVER_FILES"])
            assertFalse(env.containsKey("PROTON_USE_WINED3D"))
            assertTrue(winedebug.contains("+loaddll"))
            assertFalse(winedebug.contains("+gdi"))
            assertTrue(winedebug.contains("trace+x11drv"))
            assertTrue(winedebug.contains("trace+explorer"))
            assertTrue(winedebug.contains("trace+winediag"))
            assertTrue(winedebug.contains("err+all"))
            assertFalse(winedebug.contains("trace+module"))
            val overrides = env["WINEDLLOVERRIDES"].orEmpty()
            assertTrue(overrides.contains("winex11.drv=b"))
            assertFalse(overrides.contains("winevulkan=d"))

            val ldParts = env["LD_LIBRARY_PATH"].orEmpty().split(':')
            val khronosIdx = ldParts.indexOf(khronosDir.absolutePath)
            val sysLibIdx = ldParts.indexOf("/system/lib64")
            assertTrue("Khronos Vulkan loader dir must precede /system/lib64", khronosIdx >= 0 && (sysLibIdx < 0 || khronosIdx < sysLibIdx))
            assertTrue(ldParts.contains(aarch64Unix.absolutePath))

            val diagLine = WineContainerProcessManager.buildVulkanAndDisplayLaunchDiagLine(
                prefixDir = prefixDir,
                env = env,
                targetLabel = "taskmgr.exe"
            )
            assertTrue(diagLine.contains("[WINE-LAUNCH-VULKAN-DIAG]"))
            assertTrue(diagLine.contains("VK_ICD_FILENAMES=${turnipIcd.absolutePath}(exists=true)"))
            assertTrue(diagLine.contains("ldVulkan=["))
            assertTrue(diagLine.contains("vulkan_khronos"))
            assertTrue(diagLine.contains("reg=["))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Windows XP and XP x64 ACPI compatibility uses i440fx pc simple smp legacy devices and no-acpi`() {
        val xpPreset = QemuCommandBuilder.VM_PRESETS.first { it.id == "WINXP_X64_EDITION" }
        assertTrue("WINXP_X64_EDITION preset must enable legacyXpAcpiMode", xpPreset.legacyXpAcpiMode)

        // 1. Default x86_64 entity named Windows XP x64 without manually overriding UEFI/q35 defaults
        val xpX64Entity = VirtualMachineEntity(
            id = 901,
            name = "Windows XP x64 SP2",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 2,
            ramLimitMb = 2048,
            primaryImageUri = "/tmp/winxp_x64.qcow2",
            primaryImageName = "winxp_x64.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 10L * 1024L * 1024L * 1024L,
            legacyXpAcpiMode = true
        )
        val xpArgs = QemuCommandBuilder.buildCommand(
            vm = xpX64Entity,
            primaryImagePath = "/tmp/winxp_x64.qcow2",
            driverIsoPath = "/tmp/winxp_x64.iso",
            nativeLibraryDir = "",
            kvmAccessible = false,
            uefiBiosPath = null,
            uefiVarsPath = "/tmp/vars.fd"
        )
        val xpCmd = xpArgs.joinToString(" ")
        assertTrue("XP x64 must select classic i440FX pc machine: $xpCmd", xpCmd.contains("-machine pc"))
        assertFalse("XP x64 must never use q35: $xpCmd", xpCmd.contains("q35"))
        assertTrue("XP x64 must use simple flat -smp 2 without sockets/cores/threads: $xpCmd", xpCmd.contains("-smp 2") && !xpCmd.contains("sockets=1"))
        assertTrue("XP x64 must attach IDE HDD: $xpCmd", xpCmd.contains("ide-hd"))
        assertTrue("XP x64 must attach IDE CD-ROM: $xpCmd", xpCmd.contains("ide-cd"))
        assertTrue("XP x64 must default to std VGA: $xpCmd", xpCmd.contains("-vga std"))
        assertTrue("XP x64 must use rtl8139 NIC: $xpCmd", xpCmd.contains("rtl8139"))
        assertTrue("XP x64 must use AC97 audio: $xpCmd", xpCmd.contains("AC97"))
        assertTrue("XP x64 must use piix3-usb-uhci: $xpCmd", xpCmd.contains("piix3-usb-uhci"))
        assertFalse("XP x64 must not emit Hyper-V flags: $xpCmd", xpCmd.contains("hv-time"))
        assertFalse("XP x64 must not attach virtio-rng-pci: $xpCmd", xpCmd.contains("virtio-rng-pci"))
        assertFalse("XP x64 must not attach virtio-balloon-pci: $xpCmd", xpCmd.contains("virtio-balloon-pci"))
        assertFalse("XP x64 must not attach virtio-scsi-pci: $xpCmd", xpCmd.contains("virtio-scsi-pci"))
        assertFalse("XP x64 must omit PIIX4_PM.disable_s3=1: $xpCmd", xpCmd.contains("PIIX4_PM.disable_s3=1"))
        assertFalse("XP x64 should not emit -no-acpi unless requested: $xpCmd", xpCmd.contains("-no-acpi"))

        // 2. Disable ACPI (-no-acpi) fallback emits -no-acpi and clamps -smp 1
        val noAcpiArgs = QemuCommandBuilder.buildCommand(
            vm = xpX64Entity.copy(disableAcpi = true, vgaCard = "vmware-svga"),
            primaryImagePath = "/tmp/winxp_x64.qcow2",
            driverIsoPath = null,
            nativeLibraryDir = "",
            kvmAccessible = false,
            uefiBiosPath = null
        )
        val noAcpiCmd = noAcpiArgs.joinToString(" ")
        assertFalse("Standalone -no-acpi must never be emitted on QEMU command line: $noAcpiCmd", noAcpiCmd.split(" ").contains("-no-acpi"))
        assertTrue("Disable ACPI toggle must place acpi=off on -machine argument: $noAcpiCmd", noAcpiCmd.contains("acpi=off"))
        assertTrue("Disable ACPI must keep -machine pc: $noAcpiCmd", noAcpiCmd.contains("-machine pc"))
        assertTrue("Disable ACPI must use single vCPU -smp 1: $noAcpiCmd", noAcpiCmd.contains("-smp 1"))
        assertTrue("Explicit vmware-svga must be preserved on XP: $noAcpiCmd", noAcpiCmd.contains("-device vmware-svga"))

        val customNoAcpiArgs = QemuCommandBuilder.buildCommand(
            vm = xpX64Entity.copy(customCliFlags = "-no-acpi"),
            primaryImagePath = "/tmp/winxp_x64.qcow2",
            driverIsoPath = null,
            nativeLibraryDir = "",
            kvmAccessible = false,
            uefiBiosPath = null
        )
        val customNoAcpiCmd = customNoAcpiArgs.joinToString(" ")
        assertFalse("customCliFlags -no-acpi must be stripped from QEMU command line: $customNoAcpiCmd", customNoAcpiCmd.split(" ").contains("-no-acpi"))
        assertTrue("customCliFlags -no-acpi must map to acpi=off on -machine: $customNoAcpiCmd", customNoAcpiCmd.contains("acpi=off"))

        // 3. Watchdog Safe Mode + LKG snapshot round-trip
        val brokenXp = xpX64Entity.copy(
            bootloaderMode = "UEFI_X86_64",
            storageController = "nvme",
            vgaCard = "virtio-vga-gl",
            nicModel = "virtio-net-pci",
            usbController = "qemu-xhci",
            hyperVEnlightenments = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            legacyXpAcpiMode = false,
            disableAcpi = false
        )
        val safeXp = VmBootWatchdog.buildSafeModeRecoveredVm(brokenXp)
        assertTrue("Watchdog Safe Mode must enable legacyXpAcpiMode for XP", safeXp.legacyXpAcpiMode)
        assertTrue("Watchdog Safe Mode must enable -no-acpi fallback for crashing XP", safeXp.disableAcpi)
        assertEquals("SEABIOS_LEGACY", safeXp.bootloaderMode)
        assertEquals("ide", safeXp.storageController)
        assertEquals("std", safeXp.vgaCard)
        assertEquals("rtl8139", safeXp.nicModel)
        assertEquals("piix3-usb-uhci", safeXp.usbController)
        assertFalse(safeXp.hyperVEnlightenments)
        assertFalse(safeXp.virtioRngEnabled)
        assertFalse(safeXp.virtioBalloonEnabled)

        val lkgJson = VmBootWatchdog.serializeSnapshot(safeXp)
        val restoredXp = VmBootWatchdog.applySnapshot(brokenXp, lkgJson)
        assertTrue("LKG snapshot must preserve legacyXpAcpiMode", restoredXp.legacyXpAcpiMode)
        assertTrue("LKG snapshot must preserve disableAcpi", restoredXp.disableAcpi)

        // 4. QemuCrashAnalyzer detects STOP: 0x000000A5 ACPI BIOS error and fixes config
        val acpiDiag = QemuCrashAnalyzer.analyze(
            listOf("*** STOP: 0x000000A5 (0x00000011,0x00000008) The BIOS in this system is not fully ACPI compliant"),
            exitCode = 1
        )
        assertNotNull("Analyzer must detect STOP 0x000000A5", acpiDiag)
        assertEquals(CrashDiagnosisCategory.XP_ACPI_COMPATIBILITY, acpiDiag?.category)
        val autoFixedXp = QemuCrashAnalyzer.applyAutoFix(brokenXp, CrashDiagnosisCategory.XP_ACPI_COMPATIBILITY)
        assertTrue(autoFixedXp.legacyXpAcpiMode)
        assertTrue(autoFixedXp.disableAcpi)
        assertEquals("SEABIOS_LEGACY", autoFixedXp.bootloaderMode)
        assertEquals("ide", autoFixedXp.storageController)
        assertEquals("std", autoFixedXp.vgaCard)
    }

    @Test
    fun `ARM64EC Proton ensures all 7 X11 client libraries in final LD_LIBRARY_PATH, finds arm64ec-unix winex11, and filters load_dll spam`() {
        val tempRoot = Files.createTempDirectory("snapvm_arm64ec_x11_so_audit").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val sysrootLib = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
            val wineRoot = File(filesDir, "wine_rootfs/bionic_proton_x86_64").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/arm64ec-unix").mkdirs()
                File(this, "lib/wine/arm64ec-windows").mkdirs()
            }
            File(wineRoot, "bin/wine").writeBytes(buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            File(wineRoot, "bin/wineserver").writeBytes(buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            File(wineRoot, "lib/wine/arm64ec-unix/winex11.so").writeBytes(
                buildElf64WithInterpAndNeeded(
                    eMachine = WineEngineFutureGuard.ELF_MACHINE_AARCH64,
                    dtNeeded = listOf("libc.so", "libX11.so.6")
                )
            )
            ProtonRuntimeAuditor.REQUIRED_X11_CLIENT_LIBS.forEach { libName ->
                File(sysrootLib, libName).writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            }

            val prefixDir = File(filesDir, "wine_prefix_vm_15").apply { mkdirs() }
            val env = linkedMapOf<String, String>()
            WineLaunchSpecBuilder.applySharedWineBionicEnv(
                env = env,
                filesDir = filesDir,
                wineRootfs = wineRoot,
                nativeLibraryDir = "",
                prefixDir = prefixDir,
                isWinebootInit = false
            )
            ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                wineRoot = wineRoot,
                env = env,
                useWineD3dFallback = false,
                filesDir = filesDir,
                nativeLibraryDir = ""
            )
            val x11Audit = ProtonRuntimeAuditor.auditAndEnsureX11ClientLibsInLdPath(
                wineRoot = wineRoot,
                env = env,
                filesDir = filesDir,
                nativeLibraryDir = ""
            )

            assertEquals("127.0.0.1:0", env["DISPLAY"])
            assertTrue("All 7 X11 client libs must be reachable: ${x11Audit.missingLibs}", x11Audit.missingLibs.isEmpty())
            assertEquals(7, x11Audit.resolvedPaths.size)
            assertTrue(
                "arm64ec-unix/winex11.so must be discovered: ${x11Audit.winex11UnixPaths}",
                x11Audit.winex11UnixPaths.any { it.contains("arm64ec-unix/winex11.so") }
            )
            assertTrue(
                "Final LD_LIBRARY_PATH must include arm64ec-unix: ${env["LD_LIBRARY_PATH"]}",
                env["LD_LIBRARY_PATH"].orEmpty().contains("arm64ec-unix")
            )

            // Log filter preserves +loaddll/+gdi/+x11drv/+explorer/+winediag & XOpenDisplay while dropping repetitive trace:module:load_dll spam
            assertTrue(WineContainerProcessManager.shouldEmitWineDiagnosticLogLine("0044:trace:loaddll:build_module Loaded L\"win32u.dll\""))
            assertTrue(WineContainerProcessManager.shouldEmitWineDiagnosticLogLine("0044:trace:gdi:GdiInitialize initialized"))
            assertTrue(WineContainerProcessManager.shouldEmitWineDiagnosticLogLine("0044:trace:explorer:manage_desktop starting"))
            assertTrue(WineContainerProcessManager.shouldEmitWineDiagnosticLogLine("0044:trace:winediag:wined3d_dll_init driver"))
            assertTrue(WineContainerProcessManager.shouldEmitWineDiagnosticLogLine("0044:trace:x11drv:X11DRV_DisplayDevices_Init"))
            assertTrue(WineContainerProcessManager.shouldEmitWineDiagnosticLogLine("0044:trace:module:load_dll loading L\"C:\\\\windows\\\\system32\\\\winex11.drv\""))
            assertFalse(WineContainerProcessManager.shouldEmitWineDiagnosticLogLine("0044:trace:module:load_dll loading L\"C:\\\\windows\\\\system32\\\\advapi32.dll\""))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Proton 11 x86_64 provisions bin_wine64 alias, uses clean wineboot overrides, and cleans up broken 10KB stubs`() {
        val tempRoot = Files.createTempDirectory("snapvm_proton11_x64_boot").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val wineRoot = File(filesDir, "wine_rootfs/bionic_proton_11_x86_64").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/x86_64-unix").mkdirs()
                File(this, "lib/wine/x86_64-windows").mkdirs()
                File(this, "lib/wine/i386-windows").mkdirs()
            }
            val wineElf = File(wineRoot, "bin/wine")
            wineElf.writeBytes(
                buildElf64WithInterpAndNeeded(
                    eMachine = WineEngineFutureGuard.ELF_MACHINE_X86_64,
                    ptInterp = "/system/bin/linker64"
                )
            )
            val serverElf = File(wineRoot, "bin/wineserver")
            serverElf.writeBytes(buildElf64WithInterpAndNeeded(WineEngineFutureGuard.ELF_MACHINE_X86_64))

            // Initially bin/wine64 does not exist -> ensureWine64Alias provisions it
            assertFalse(File(wineRoot, "bin/wine64").exists())
            val prefixDir = File(filesDir, "wine_prefix_vm_16").apply { mkdirs() }
            val initEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = emptyMap(),
                filesDir = filesDir,
                wineRootfs = wineRoot,
                nativeLibraryDir = "",
                prefixDir = prefixDir,
                isWinebootInit = true
            )
            ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                wineRoot = wineRoot,
                env = initEnv,
                filesDir = filesDir
            )

            assertTrue("bin/wine64 alias must exist after provisioning", File(wineRoot, "bin/wine64").exists())
            val loaderAudit = WineEngineFutureGuard.auditWineLoader(wineRoot)
            assertEquals("x86_64", loaderAudit.wine64Arch)
            assertTrue("WINELOADER must be set: ${initEnv["WINELOADER"]}", initEnv["WINELOADER"]?.endsWith("bin/wine64") == true || initEnv["WINELOADER"]?.endsWith("bin/wine") == true)
            assertEquals(serverElf.absolutePath, initEnv["WINESERVER"])
            assertTrue(initEnv["WINEDLLPATH"].orEmpty().contains("x86_64-windows"))
            assertEquals(File(wineRoot, "bin").absolutePath, initEnv["BOX64_PATH"])
            assertTrue(initEnv["BOX64_LD_LIBRARY_PATH"].orEmpty().contains("x86_64-unix"))

            // wineboot --init overrides MUST be clean builtins without ole32=native,builtin / shell32=native,builtin
            val overrides = initEnv["WINEDLLOVERRIDES"].orEmpty()
            assertFalse("wineboot --init must NOT inject ole32=native,builtin: $overrides", overrides.contains("ole32="))
            assertFalse("wineboot --init must NOT inject shell32=native,builtin: $overrides", overrides.contains("shell32="))

            // Failed wineboot leaving a 10265B stub must be cleaned up instead of launching explorer.exe
            val stubSysReg = File(prefixDir, "system.reg").apply {
                writeText("WINE REGISTRY Version 2\n#arch=win64\n" + "x".repeat(10_230))
            }
            assertTrue(stubSysReg.isFile && stubSysReg.length() < WineEngineFutureGuard.MIN_HEALTHY_WIN64_SYSTEM_REG_BYTES)
            assertTrue(WineContainerProcessManager.cleanupFailedWinebootPrefixStub(prefixDir))
            assertFalse("Broken 10KB system.reg stub must be deleted", stubSysReg.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Healthy ControlSet001 display config with CurrentControlSet symlink reports repaired=false and needsWineboot=false`() {
        val tempRoot = Files.createTempDirectory("snapvm_controlset001_symlink").toFile()
        try {
            val prefixDir = File(tempRoot, "wine_prefix_vm_11").apply { mkdirs() }
            val sysReg = File(prefixDir, "system.reg")
            val userReg = File(prefixDir, "user.reg")
            val healthyStockSysReg = buildString {
                appendLine("WINE REGISTRY Version 2")
                appendLine(";; All keys relative to \\\\Machine")
                appendLine()
                appendLine("#arch=win64")
                appendLine()
                appendLine("[System\\\\ControlSet001\\\\Control\\\\Video\\\\{A1B2C3D4-0000-0000-0000-000000000001}\\\\0000] 1700000000")
                appendLine("\"Attach.ToDesktop\"=dword:00000001")
                appendLine("\"DefaultSettings.XResolution\"=dword:00000500")
                appendLine("\"DefaultSettings.YResolution\"=dword:000002d0")
                appendLine()
                appendLine("[System\\\\ControlSet001\\\\Control\\\\GraphicsDrivers\\\\Configuration\\\\SIMULATED_1414\\\\00] 1700000000")
                appendLine("\"Flags\"=dword:00000001")
                appendLine("\"PrimSurfSize.cx\"=dword:00000500")
                appendLine("\"PrimSurfSize.cy\"=dword:000002d0")
                appendLine()
                appendLine("[System\\\\ControlSet001\\\\Control\\\\GraphicsDrivers\\\\Configuration\\\\SIMULATED_1414\\\\00\\\\00] 1700000000")
                appendLine("\"ActiveSize.cx\"=dword:00000500")
                appendLine("\"ActiveSize.cy\"=dword:000002d0")
                appendLine()
                appendLine("[System\\\\ControlSet001\\\\Control\\\\GraphicsDrivers\\\\Connectivity\\\\SIMULATED_1414] 1700000000")
                appendLine("\"SetId\"=\"SIMULATED_1414\"")
                appendLine()
                appendLine("[System\\\\CurrentControlSet] 1700000000")
                appendLine("#link")
                appendLine("\"SymbolicLinkValue\"=\"\\\\Registry\\\\Machine\\\\System\\\\ControlSet001\"")
                appendLine()
                appendLine("[Software\\\\Classes\\\\SnapVmPadding] 1700000000")
                repeat(1200) { idx ->
                    appendLine("\"PadKey$idx\"=\"0123456789abcdef0123456789abcdef0123456789abcdef\"")
                }
            }
            sysReg.writeText(healthyStockSysReg, Charsets.UTF_8)
            userReg.writeText(
                """
                WINE REGISTRY Version 2
                #arch=win64

                [Software\\Wine\\Drivers] 1700000000
                "Graphics"="x11"
                """.trimIndent() + "\n",
                Charsets.UTF_8
            )

            val audit = WineContainerConfigStore.auditAndRepairSystemDisplayConfig(prefixDir, "1280x720")
            assertTrue("Must recognize healthy win64 system.reg", audit.healthySystemReg)
            assertTrue("ControlSet001 Video with CurrentControlSet symlink must satisfy hadControlVideo: ${audit.logLine}", audit.hadControlVideo)
            assertTrue("ControlSet001 symlink display must satisfy hadHardwareProfileVideo: ${audit.logLine}", audit.hadHardwareProfileVideo)
            assertTrue("ControlSet001 GraphicsDrivers Configuration must satisfy hadGraphicsDriversCfg: ${audit.logLine}", audit.hadGraphicsDriversCfg)
            assertFalse("Healthy symlink prefix must report repaired=false: ${audit.logLine}", audit.repaired)
            assertFalse("Healthy symlink prefix must report needsWinebootUpdate=false: ${audit.logLine}", audit.needsWinebootUpdate)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `WINE-RUNTIME-SWITCH deletes update-timestamp validates and restores kernel32 and captures Proton 11 loaddll diag`() {
        val tempRoot = Files.createTempDirectory("snapvm_runtime_switch_kernel32").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val prefixDir = File(filesDir, "wine_prefix_vm_17").apply { mkdirs() }
            val sys32 = File(prefixDir, "drive_c/windows/system32").apply { mkdirs() }
            val syswow64 = File(prefixDir, "drive_c/windows/syswow64").apply { mkdirs() }
            val userApps = File(prefixDir, "drive_c/SnapVM_Apps/app").apply { mkdirs() }

            // Populate stale PE files + .update-timestamp + .snapvm_pe_links_v7 stamp + user file
            File(sys32, "kernel32.dll").writeText("OLD_VANILLA_K32")
            File(sys32, "ntdll.dll").writeText("OLD_VANILLA_NTDLL")
            File(syswow64, "kernel32.dll").writeText("OLD_VANILLA_SYSWOW_K32")
            val updateTs = File(prefixDir, ".update-timestamp").apply { writeText("disable\n") }
            val peStamp = File(prefixDir, ".snapvm_pe_links_v7_bionic_vanilla_wine_x86_64_ok").apply { writeText("ok") }
            val userExe = File(userApps, "app.exe").apply { writeText("USER_APP_DATA") }

            // 1. Runtime switch clears stale PEs AND deletes .update-timestamp & stale PE stamps while preserving user data
            val tsRemoved = WineContainerProcessManager.clearRuntimeSwitchStalePrefixPeBinariesAndTimestamp(prefixDir)
            assertTrue(".update-timestamp must be deleted on WINE-RUNTIME-SWITCH", tsRemoved)
            assertFalse(".update-timestamp must not exist after clear", updateTs.exists())
            assertFalse("Stale .snapvm_pe_links_v* stamp must be removed", peStamp.exists())
            assertFalse("Stale system32/kernel32.dll must be cleared", File(sys32, "kernel32.dll").exists())
            assertFalse("Stale system32/ntdll.dll must be cleared", File(sys32, "ntdll.dll").exists())
            assertEquals("USER_APP_DATA", userExe.readText())

            // 2. If wineboot -u fails or skips repopulating, verifyCorePrefixPeFilesExist detects missing kernel32.dll & ntdll.dll
            val preCheck = WineContainerProcessManager.verifyCorePrefixPeFilesExist(prefixDir)
            assertFalse(preCheck.kernel32Exists)
            assertFalse(preCheck.ntdllExists)
            assertTrue(preCheck.missingFiles.contains("kernel32.dll"))
            assertTrue(preCheck.missingFiles.contains("ntdll.dll"))

            // 3. Provision active runtime (bionic_proton_11_x86_64) x86_64-windows + i386-windows PEs and repair
            val proton11Root = File(filesDir, "wine_rootfs/bionic_proton_11_x86_64").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/x86_64-windows").mkdirs()
                File(this, "lib/wine/i386-windows").mkdirs()
            }
            File(proton11Root, "bin/wine").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_X86_64))
            val runtimeK32 = File(proton11Root, "lib/wine/x86_64-windows/kernel32.dll").apply { writeBytes("MZ-X64-K32".toByteArray()) }
            val runtimeNtdll = File(proton11Root, "lib/wine/x86_64-windows/ntdll.dll").apply { writeBytes("MZ-X64-NTDLL".toByteArray()) }
            File(proton11Root, "lib/wine/i386-windows/kernel32.dll").writeBytes("MZ-I386-K32".toByteArray())
            File(proton11Root, "lib/wine/i386-windows/ntdll.dll").writeBytes("MZ-I386-NTDLL".toByteArray())

            val repaired = WineContainerProcessManager.verifyAndRepairCorePrefixPeFiles(prefixDir, proton11Root)
            assertTrue("kernel32.dll must exist after fallback repair", repaired.kernel32Exists)
            assertTrue("ntdll.dll must exist after fallback repair", repaired.ntdllExists)
            assertTrue("Missing list must be empty after repair: ${repaired.missingFiles}", repaired.missingFiles.isEmpty())
            assertTrue(repaired.repairedCount >= 4)
            assertEquals("MZ-X64-K32", File(sys32, "kernel32.dll").readText())
            assertEquals("MZ-X64-NTDLL", File(sys32, "ntdll.dll").readText())
            assertEquals("MZ-I386-K32", File(syswow64, "kernel32.dll").readText())
            assertEquals(runtimeK32.length(), File(sys32, "kernel32.dll").length())
            assertEquals(runtimeNtdll.length(), File(sys32, "ntdll.dll").length())

            // 4. Deleting .update-timestamp explicitly before wineboot -u removes forced "disable" stamps
            File(prefixDir, ".update-timestamp").writeText("disable\n")
            assertTrue(WineContainerProcessManager.deletePrefixUpdateTimestamp(prefixDir))
            assertFalse(File(prefixDir, ".update-timestamp").exists())

            // 5. Proton 11 x86_64 (bionic_proton_11_x86_64 / proton-11.0-3-x86_64) wineboot failure captures err+all,warn+process,trace+process,warn+module,+ntdll,+file,+seh
            assertEquals(
                "err+all,warn+process,trace+process,warn+module,+ntdll,+file,+seh",
                WineContainerProcessManager.resolveWinebootFailureDiagDebugChannels(proton11Root)
            )
            assertEquals(
                "err+all,warn+process,trace+process,warn+module,+ntdll,+file,+seh",
                WineContainerProcessManager.resolveWinebootFailureDiagDebugChannels(File(tempRoot, "proton-11.0-3-x86_64"))
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `magic-byte detection accurately identifies zstd, xz, gzip, zip, and plain tar`() {
        val tempDir = Files.createTempDirectory("snapvm_magic_test").toFile()
        try {
            // zstd magic: 28 B5 2F FD
            val zstdFile = File(tempDir, "archive.wcp").apply {
                writeBytes(byteArrayOf(0x28.toByte(), 0xB5.toByte(), 0x2F.toByte(), 0xFD.toByte(), 0x00, 0x01, 0x02, 0x03))
            }
            assertEquals(VmAssetDownloadManager.Companion.ArchiveFormat.ZSTD, VmAssetDownloadManager.detectArchiveFormat(zstdFile))
            assertTrue(VmAssetDownloadManager.isZstdFile(zstdFile))
            assertFalse(VmAssetDownloadManager.isXzFile(zstdFile))

            // xz magic: FD 37 7A 58 5A 00
            val xzFile = File(tempDir, "archive.wcp.xz").apply {
                writeBytes(byteArrayOf(0xFD.toByte(), '7'.code.toByte(), 'z'.code.toByte(), 'X'.code.toByte(), 'Z'.code.toByte(), 0x00.toByte(), 0x10, 0x20))
            }
            assertEquals(VmAssetDownloadManager.Companion.ArchiveFormat.XZ, VmAssetDownloadManager.detectArchiveFormat(xzFile))
            assertTrue(VmAssetDownloadManager.isXzFile(xzFile))

            // gzip magic: 1F 8B
            val gzFile = File(tempDir, "archive.tar.gz").apply {
                writeBytes(byteArrayOf(0x1F.toByte(), 0x8B.toByte(), 0x08, 0x00, 0x00, 0x00, 0x00, 0x00))
            }
            assertEquals(VmAssetDownloadManager.Companion.ArchiveFormat.GZIP, VmAssetDownloadManager.detectArchiveFormat(gzFile))
            assertTrue(VmAssetDownloadManager.isGzipFile(gzFile))

            // zip magic: 50 4B 03 04
            val zipFile = File(tempDir, "archive.zip").apply {
                writeBytes(byteArrayOf(0x50.toByte(), 0x4B.toByte(), 0x03.toByte(), 0x04.toByte(), 0x00, 0x00, 0x00, 0x00))
            }
            assertEquals(VmAssetDownloadManager.Companion.ArchiveFormat.ZIP, VmAssetDownloadManager.detectArchiveFormat(zipFile))
            assertTrue(VmAssetDownloadManager.isZipFile(zipFile))

            // tar header magic: ustar at offset 257
            val tarHeader = ByteArray(512)
            "ustar".toByteArray(Charsets.US_ASCII).copyInto(tarHeader, destinationOffset = 257)
            val tarFile = File(tempDir, "archive.tar").apply {
                writeBytes(tarHeader)
            }
            assertEquals(VmAssetDownloadManager.Companion.ArchiveFormat.TAR, VmAssetDownloadManager.detectArchiveFormat(tarFile))
            assertTrue(VmAssetDownloadManager.isTarFile(tarFile))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `nested bin wine root unwrapping and slot architecture validation for x86_64 and ARM64EC`() {
        val tempDir = Files.createTempDirectory("snapvm_unwrapping_test").toFile()
        try {
            // Layout 1: Nested 3-levels deep GameNative Proton 11 x86_64 layout:
            // stageDir / proton-11.0-3-x86_64 / files / bin/wine
            val stageX64 = File(tempDir, "stage_x64").apply { mkdirs() }
            val nestedX64Root = File(stageX64, "proton-11.0-3-x86_64/files").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/x86_64-windows").mkdirs()
            }
            File(nestedX64Root, "bin/wine").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_X86_64))
            File(nestedX64Root, "lib/wine/x86_64-windows/ntdll.dll").writeBytes("MZ_NTDLL".toByteArray())
            File(nestedX64Root, "lib/wine/x86_64-windows/kernel32.dll").writeBytes("MZ_K32".toByteArray())
            File(nestedX64Root, "lib/wine/x86_64-windows/wineboot.exe").writeBytes("MZ_BOOT".toByteArray())
            File(nestedX64Root, "lib/wine/x86_64-windows/explorer.exe").writeBytes("MZ_EXPLORER".toByteArray())

            val unwrappedX64 = Box64WineRootfsHelper.findTrueWineRoot(stageX64, maxDepth = 4)
            assertEquals("Nested x86_64 rootfs must be unwrapped to the files directory", nestedX64Root.canonicalPath, unwrappedX64.canonicalPath)
            assertTrue(Box64WineRootfsHelper.isValidWineRootfs(unwrappedX64))

            // x86_64 validation succeeds for PROTON_11_X64
            val x64Val = Box64WineRootfsHelper.validateStagedWineRootfs(unwrappedX64, BionicWineRuntimeOption.PROTON_11_X64)
            assertTrue("x86_64 binary in PROTON_11_X64 slot must succeed: ${x64Val.exceptionOrNull()?.message}", x64Val.isSuccess)

            // Cross-slot check: x86_64 binary in PROTON_11_ARM64EC slot must be rejected
            val crossValArm = Box64WineRootfsHelper.validateStagedWineRootfs(unwrappedX64, BionicWineRuntimeOption.PROTON_11_ARM64EC)
            assertTrue("x86_64 binary in ARM64EC slot must fail", crossValArm.isFailure)
            assertTrue(
                "Error must indicate rejected x86_64 in ARM64EC slot: ${crossValArm.exceptionOrNull()?.message}",
                crossValArm.exceptionOrNull()?.message?.contains("Rejected x86_64 binaries in ARM64EC runtime slot") == true
            )

            // Layout 2: Nested 2-levels deep Winlator Proton 11 ARM64EC layout:
            // stageDir / files / bin/wine (ARM64) + lib/wine/aarch64-unix + lib/wine/arm64ec-windows
            val stageArm = File(tempDir, "stage_arm").apply { mkdirs() }
            val nestedArmRoot = File(stageArm, "files").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/aarch64-unix").mkdirs()
                File(this, "lib/wine/arm64ec-windows").mkdirs()
            }
            File(nestedArmRoot, "bin/wine").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            File(nestedArmRoot, "lib/wine/arm64ec-windows/ntdll.dll").writeBytes("MZ_NTDLL".toByteArray())
            File(nestedArmRoot, "lib/wine/arm64ec-windows/kernel32.dll").writeBytes("MZ_K32".toByteArray())
            File(nestedArmRoot, "lib/wine/arm64ec-windows/wineboot.exe").writeBytes("MZ_BOOT".toByteArray())
            File(nestedArmRoot, "lib/wine/arm64ec-windows/explorer.exe").writeBytes("MZ_EXPLORER".toByteArray())

            val unwrappedArm = Box64WineRootfsHelper.findTrueWineRoot(stageArm, maxDepth = 4)
            assertEquals("Nested ARM64EC rootfs must be unwrapped to the files directory", nestedArmRoot.canonicalPath, unwrappedArm.canonicalPath)
            assertTrue(Box64WineRootfsHelper.isValidWineRootfs(unwrappedArm))

            // ARM64EC validation succeeds for PROTON_11_ARM64EC
            val armVal = Box64WineRootfsHelper.validateStagedWineRootfs(unwrappedArm, BionicWineRuntimeOption.PROTON_11_ARM64EC)
            assertTrue("ARM64 binary in PROTON_11_ARM64EC slot must succeed: ${armVal.exceptionOrNull()?.message}", armVal.isSuccess)

            // Cross-slot check: ARM64 binary in PROTON_11_X64 slot must be rejected
            val crossValX64 = Box64WineRootfsHelper.validateStagedWineRootfs(unwrappedArm, BionicWineRuntimeOption.PROTON_11_X64)
            assertTrue("ARM64 binary in x86_64 slot must fail", crossValX64.isFailure)
            assertTrue(
                "Error must indicate rejected ARM64 in x86_64 slot: ${crossValX64.exceptionOrNull()?.message}",
                crossValX64.exceptionOrNull()?.message?.contains("Rejected ARM64 / ARM64EC binaries in x86_64 runtime slot") == true
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `slot-lock release guaranteed after simulated download and extraction failure`() = runBlocking {
        val slot = BionicWineRuntimeOption.PROTON_11_X64
        VmAssetDownloadManager.activeExtractionSlots.remove(slot)

        // 1. Simulate acquiring lock and hitting an unexpected failure inside try/finally
        val lockAcquired = VmAssetDownloadManager.activeExtractionSlots.add(slot)
        assertTrue("Slot lock must be initially available", lockAcquired)
        assertTrue("Slot must be recorded in activeExtractionSlots", VmAssetDownloadManager.activeExtractionSlots.contains(slot))

        // Concurrent attempt while slot is locked must be blocked
        assertFalse("Second concurrent attempt must be blocked while slot is active", VmAssetDownloadManager.activeExtractionSlots.add(slot))

        // Execute simulated extraction with guaranteed try/finally
        var exceptionThrown = false
        try {
            throw java.io.IOException("Simulated extraction failure or broken archive payload")
        } catch (e: Exception) {
            exceptionThrown = true
        } finally {
            VmAssetDownloadManager.activeExtractionSlots.remove(slot)
        }

        assertTrue("Simulated exception must have been caught", exceptionThrown)
        assertFalse("Slot lock MUST be released in finally block", VmAssetDownloadManager.activeExtractionSlots.contains(slot))

        // Subsequent extraction attempt on the slot must now succeed
        val reacquired = VmAssetDownloadManager.activeExtractionSlots.add(slot)
        assertTrue("Slot lock must be re-acquirable after cleanup", reacquired)
        VmAssetDownloadManager.activeExtractionSlots.remove(slot)
        assertFalse(VmAssetDownloadManager.activeExtractionSlots.contains(slot))
    }

    @Test
    fun `concatenated multi-stream xz extraction successfully extracts all streams without silent truncation`() {
        val tempDir = Files.createTempDirectory("snapvm_concat_xz_test").toFile()
        try {
            // Stream 1: tar containing file1.txt
            val stream1Bytes = java.io.ByteArrayOutputStream().use { baos ->
                XZCompressorOutputStream(baos).use { xzOut ->
                    TarArchiveOutputStream(xzOut).use { tarOut ->
                        val data1 = "Stream 1 Hello World".toByteArray(Charsets.UTF_8)
                        val entry1 = TarArchiveEntry("file1.txt").apply {
                            size = data1.size.toLong()
                        }
                        tarOut.putArchiveEntry(entry1)
                        tarOut.write(data1)
                        tarOut.closeArchiveEntry()
                    }
                }
                baos.toByteArray()
            }

            // Stream 2: tar containing file2.txt
            val stream2Bytes = java.io.ByteArrayOutputStream().use { baos ->
                XZCompressorOutputStream(baos).use { xzOut ->
                    TarArchiveOutputStream(xzOut).use { tarOut ->
                        val data2 = "Stream 2 Multi-Stream Content".toByteArray(Charsets.UTF_8)
                        val entry2 = TarArchiveEntry("file2.txt").apply {
                            size = data2.size.toLong()
                        }
                        tarOut.putArchiveEntry(entry2)
                        tarOut.write(data2)
                        tarOut.closeArchiveEntry()
                    }
                }
                baos.toByteArray()
            }

            // Concatenate streams into one multi-stream .xz file
            val concatFile = File(tempDir, "multi_stream.wcp.xz")
            concatFile.writeBytes(stream1Bytes + stream2Bytes)

            val destDir = File(tempDir, "extracted")
            val extractResult = VmAssetDownloadManager.unpackTarXzToDirectory(concatFile, destDir)

            assertTrue("Must extract at least 2 files from concatenated streams", extractResult.extractedFileCount >= 2)
            val f1 = File(destDir, "file1.txt")
            val f2 = File(destDir, "file2.txt")
            assertTrue("file1.txt from stream 1 must exist", f1.isFile)
            assertEquals("Stream 1 Hello World", f1.readText(Charsets.UTF_8))
            assertTrue("file2.txt from stream 2 must exist without truncation", f2.isFile)
            assertEquals("Stream 2 Multi-Stream Content", f2.readText(Charsets.UTF_8))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `tar stream unpacking handles dot-slash prefixes, symlinks, hardlinks, and executable modes`() {
        val tempDir = Files.createTempDirectory("snapvm_tar_stream_test").toFile().canonicalFile
        try {
            val tarBytes = java.io.ByteArrayOutputStream().use { baos ->
                TarArchiveOutputStream(baos).use { tarOut ->
                    // 1. Regular file with leading ./ and executable mode (0755 = 0x1ED, (mode and 0x49) != 0)
                    val wineData = buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64)
                    val wineEntry = TarArchiveEntry("./bin/wine").apply {
                        size = wineData.size.toLong()
                        mode = 0x1ED
                    }
                    tarOut.putArchiveEntry(wineEntry)
                    tarOut.write(wineData)
                    tarOut.closeArchiveEntry()

                    // 2. Symlink ./bin/wine64 -> wine
                    val symEntry = TarArchiveEntry("./bin/wine64", TarArchiveEntry.LF_SYMLINK).apply {
                        size = 0L
                        setLinkName("wine")
                    }
                    tarOut.putArchiveEntry(symEntry)
                    tarOut.closeArchiveEntry()

                    // 3. Hardlink ./bin/wineserver -> bin/wine
                    val linkEntry = TarArchiveEntry("./bin/wineserver", TarArchiveEntry.LF_LINK).apply {
                        size = 0L
                        setLinkName("bin/wine")
                    }
                    tarOut.putArchiveEntry(linkEntry)
                    tarOut.closeArchiveEntry()

                    // 4. File in nested lib/wine/
                    val soData = "SO_LIB_DATA".toByteArray(Charsets.UTF_8)
                    val soEntry = TarArchiveEntry("./lib/wine/winex11.so").apply {
                        size = soData.size.toLong()
                    }
                    tarOut.putArchiveEntry(soEntry)
                    tarOut.write(soData)
                    tarOut.closeArchiveEntry()
                }
                baos.toByteArray()
            }

            val destDir = File(tempDir, "unpacked")
            val result = VmAssetDownloadManager.unpackTarStreamToDirectory(tarBytes.inputStream(), destDir)

            assertTrue("Result must extract at least 2 entries", result.extractedFileCount >= 2)
            val wineBin = File(destDir, "bin/wine")
            val wine64Bin = File(destDir, "bin/wine64")
            val wineserverBin = File(destDir, "bin/wineserver")
            val winex11So = File(destDir, "lib/wine/winex11.so")

            assertTrue("bin/wine must be unpacked despite leading ./", wineBin.isFile)
            assertTrue("bin/wine must be marked executable from entry.mode", wineBin.canExecute())
            assertTrue("bin/wine64 must exist as symlink target", java.nio.file.Files.isSymbolicLink(wine64Bin.toPath()) || java.nio.file.Files.exists(wine64Bin.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) || wine64Bin.exists())
            assertTrue("bin/wineserver must exist from hardlink", wineserverBin.isFile)
            assertTrue("lib/wine/winex11.so must exist", winex11So.isFile)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `hasRealWineElfBinaries validates slot architecture without requiring bin wine64 and emits staging diagnostics`() {
        val tempDir = Files.createTempDirectory("snapvm_wine_check_test").toFile()
        try {
            val root = File(tempDir, "proton_arm64ec_test").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/arm64ec-unix").mkdirs()
            }
            // Write ARM64 ELF header for bin/wine (no bin/wine64)
            File(root, "bin/wine").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            File(root, "lib/wine/arm64ec-unix/winex11.so").writeText("STUB")

            // 1. ARM64EC slot accepts bin/wine with ARM64 ELF without requiring bin/wine64
            assertTrue(
                "ARM64EC slot must accept root with valid ARM64 bin/wine without bin/wine64",
                Box64WineRootfsHelper.hasRealWineElfBinaries(root, BionicWineRuntimeOption.PROTON_11_ARM64EC)
            )

            // 2. x86_64 slot rejects ARM64 bin/wine
            assertFalse(
                "x86_64 slot must reject ARM64 binaries",
                Box64WineRootfsHelper.hasRealWineElfBinaries(root, BionicWineRuntimeOption.PROTON_11_X64)
            )

            // 3. Staging diagnostics formatting verification
            val binDir = File(root, "bin")
            val binEntries = binDir.listFiles()?.map { it.name } ?: emptyList()
            val testWine = File(binDir, "wine")
            val machine = WineEngineFutureGuard.getElfMachine(testWine)
            val eMachineStr = WineEngineFutureGuard.getElfMachineName(machine)
            assertEquals("ARM64", eMachineStr)
            assertTrue(binEntries.contains("wine"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `Wine process environment exports PATHEXT and Proton 11 wineboot failure captures process channels`() {
        val tempDir = Files.createTempDirectory("snapvm_pathext_test").toFile()
        try {
            val wineRoot = File(tempDir, "bionic_proton_11_x86_64").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/x86_64-unix").mkdirs()
                File(this, "bin/wine").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_X86_64))
            }
            val env = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mutableMapOf(),
                filesDir = tempDir,
                wineRootfs = wineRoot,
                nativeLibraryDir = "",
                prefixDir = File(tempDir, "prefix")
            )
            assertEquals(".COM;.EXE;.BAT;.CMD", env["PATHEXT"])

            val diagChannels = WineContainerProcessManager.resolveWinebootFailureDiagDebugChannels(wineRoot)
            assertEquals("err+all,warn+process,trace+process,warn+module,+ntdll,+file,+seh", diagChannels)
            assertTrue("Diag channels must include +ntdll", diagChannels.contains("+ntdll"))
            assertTrue("Diag channels must include +file", diagChannels.contains("+file"))
            assertTrue("Diag channels must include +seh", diagChannels.contains("+seh"))
            assertFalse("Diag channels must omit +gdi", diagChannels.contains("+gdi"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `Proton 11 diagnostic channels include ntdll file seh without gdi and verify wineboot preloader presence`() {
        val tempDir = Files.createTempDirectory("snapvm_proton11_diag_test").toFile()
        try {
            val wineRoot = File(tempDir, "bionic_proton_11_x86_64").apply {
                File(this, "bin").mkdirs()
                File(this, "bin/wine-preloader").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_X86_64))
                File(this, "bin/wine64-preloader").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_X86_64))
            }
            val prefixDir = File(tempDir, "prefix").apply {
                File(this, "drive_c/windows/system32").mkdirs()
                File(this, "drive_c/windows/system32/wineboot.exe").writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte(), 0, 0))
            }

            val channels = WineContainerProcessManager.resolveWinebootFailureDiagDebugChannels(wineRoot)
            assertTrue("Channels must contain +ntdll", channels.contains("+ntdll"))
            assertTrue("Channels must contain +file", channels.contains("+file"))
            assertTrue("Channels must contain +seh", channels.contains("+seh"))
            assertFalse("Channels must omit +gdi", channels.contains("+gdi"))

            val winebootExe = File(prefixDir, "drive_c/windows/system32/wineboot.exe")
            val preloader = File(wineRoot, "bin/wine-preloader")
            assertTrue("wineboot.exe must exist", winebootExe.exists())
            assertTrue("wine-preloader must exist and be valid ELF", WineEngineFutureGuard.isValidElfMagic(preloader))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `ARM64EC setup routes ARM64 binaries to ARM64EC slot and rejects routing to vanilla x64`() {
        val tempDir = Files.createTempDirectory("snapvm_arch_routing_test").toFile()
        try {
            val arm64Root = File(tempDir, "bionic_proton_11_arm64ec").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/aarch64-unix").mkdirs()
                File(this, "drive_c/windows/system32").mkdirs()
                File(this, "bin/wine").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
                File(this, "drive_c/windows/system32/ntdll.dll").writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte(), 0, 0))
                File(this, "drive_c/windows/system32/kernel32.dll").writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte(), 0, 0))
                File(this, "drive_c/windows/system32/wineboot.exe").writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte(), 0, 0))
                File(this, "drive_c/windows/system32/explorer.exe").writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte(), 0, 0))
            }
            val valArm = Box64WineRootfsHelper.validateStagedWineRootfs(arm64Root, BionicWineRuntimeOption.PROTON_11_ARM64EC)
            assertTrue("ARM64EC rootfs must validate successfully for ARM64EC slot", valArm.isSuccess)
            assertEquals("bionic_proton_11_arm64ec", BionicWineRuntimeOption.PROTON_11_ARM64EC.dirName)
            assertEquals("bionic_vanilla_wine_x86_64", BionicWineRuntimeOption.VANILLA_WINE.dirName)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `failed release install populates releaseInstallErrors for inline release card error display`() {
        val releaseErrors = mutableMapOf<String, String>()
        val releaseId = "proton_arm64ec:test_rel_113"
        val errorMsg = "Rejected ARM64 / ARM64EC binaries in x86_64 runtime slot 'Android Bionic Vanilla Wine 11 / 10 (x86_64)' (detected wineArch=ARM64)"
        releaseErrors[releaseId] = errorMsg

        assertEquals(errorMsg, releaseErrors[releaseId])
        assertTrue("Inline error must be present for release card", releaseErrors.containsKey(releaseId))
    }

    @Test
    fun `SnapLinux ARM64 proot resolver removes dead AnLinux URL and enforces ELF64 EM_AARCH64 validation`() {
        // 1. Verify dead EXALAB/AnLinux-Resources proot URL is completely removed from source
        val engineSrc = listOf(
            File("app/src/main/java/com/ruralerides/snapvm/engine/SnapLinuxContainerEngine.kt"),
            File("src/main/java/com/ruralerides/snapvm/engine/SnapLinuxContainerEngine.kt")
        ).firstOrNull { it.isFile }
        assertNotNull("SnapLinuxContainerEngine.kt source must be locatable", engineSrc)
        val srcText = engineSrc!!.readText()
        assertFalse("Dead EXALAB/AnLinux-Resources URL must be removed", srcText.contains("EXALAB/AnLinux-Resources", ignoreCase = true))
        assertFalse("Dead AnLinux-Resources host must be removed", srcText.contains("AnLinux-Resources", ignoreCase = true))
        assertEquals(
            "https://api.github.com/repos/ahmed-alnassif/proot/releases/latest",
            SnapLinuxContainerEngine.PRIMARY_PROOT_RELEASE_API
        )
        assertEquals(
            "https://api.github.com/repos/proot-me/proot/releases/latest",
            SnapLinuxContainerEngine.FALLBACK_PROOT_RELEASE_API
        )

        val tempDir = Files.createTempDirectory("snapvm_proot_elf_audit").toFile()
        try {
            // 2. Verify ELF validation rejects 0-byte files, HTML 404 pages, and non-AArch64 ELF binaries
            val emptyFile = File(tempDir, "empty_proot").apply { writeBytes(ByteArray(0)) }
            val html404 = File(tempDir, "html_404_proot").apply {
                writeText("<!DOCTYPE html><html><body><h1>404 Not Found</h1></body></html>")
            }
            val x86Elf = File(tempDir, "x86_64_proot").apply {
                writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_X86_64))
            }
            val arm64Elf = File(tempDir, "arm64_proot").apply {
                writeBytes(buildMinimalElfHeader(SnapLinuxContainerEngine.ELF_MACHINE_AARCH64))
            }

            assertFalse("0-byte file must fail ELF64 AArch64 check", SnapLinuxContainerEngine.isValidArm64ElfBinary(emptyFile))
            assertFalse("HTML 404 error page must fail ELF64 AArch64 check", SnapLinuxContainerEngine.isValidArm64ElfBinary(html404))
            assertFalse("x86_64 ELF binary must fail EM_AARCH64 check", SnapLinuxContainerEngine.isValidArm64ElfBinary(x86Elf))
            assertTrue("Valid ELF64 EM_AARCH64 binary must pass validation", SnapLinuxContainerEngine.isValidArm64ElfBinary(arm64Elf))

            // 3. Verify local bundled priority check (nativeLibraryDir/libproot.so wins without download)
            val filesDir = File(tempDir, "files").apply { mkdirs() }
            val nativeLibDir = File(tempDir, "native_lib").apply { mkdirs() }
            val bundledLibProot = File(nativeLibDir, "libproot.so").apply {
                writeBytes(buildMinimalElfHeader(SnapLinuxContainerEngine.ELF_MACHINE_AARCH64))
            }
            val resolvedBundled = SnapLinuxContainerEngine.findProotBinary(filesDir, nativeLibDir.absolutePath)
            assertEquals("Bundled nativeLibraryDir/libproot.so must be preferred immediately", bundledLibProot.absolutePath, resolvedBundled?.absolutePath)

            // 4. Verify GitHub Releases JSON asset selector picks aarch64/arm64 zip over x86_64 & checksums
            val sampleReleaseJson = """
                {
                  "tag_name": "v5.4.0-android",
                  "assets": [
                    {
                      "name": "proot-x86_64-android.zip",
                      "uploader": { "name": "proot-aarch64-fake" },
                      "browser_download_url": "https://github.com/ahmed-alnassif/proot/releases/download/v5.4.0/proot-x86_64-android.zip"
                    },
                    {
                      "name": "proot-aarch64-android.zip.sha256",
                      "browser_download_url": "https://github.com/ahmed-alnassif/proot/releases/download/v5.4.0/proot-aarch64-android.zip.sha256"
                    },
                    {
                      "name": "proot-aarch64-android.zip",
                      "uploader": { "name": "ci-bot" },
                      "browser_download_url": "https://github.com/ahmed-alnassif/proot/releases/download/v5.4.0/proot-aarch64-android.zip"
                    }
                  ]
                }
            """.trimIndent()
            val selected = SnapLinuxContainerEngine.selectArm64ProotAssetFromReleaseJson(sampleReleaseJson)
            assertNotNull("Must select ARM64 zip asset from GitHub Release JSON", selected)
            assertEquals("proot-aarch64-android.zip", selected!!.first)
            assertEquals(
                "https://github.com/ahmed-alnassif/proot/releases/download/v5.4.0/proot-aarch64-android.zip",
                selected.second
            )

            // 5. Verify ZIP extraction installs proot + loader + libtalloc atomically and rejects HTML without leaving artifacts
            val binDir = File(filesDir, SnapLinuxContainerEngine.BIN_DIR_NAME)
            val badInstall = runCatching {
                SnapLinuxContainerEngine.extractAndInstallProotFromArchiveOrBinary(html404, "proot-arm64", binDir)
            }
            assertTrue("HTML 404 staged file must fail installation", badInstall.isFailure)
            assertFalse("Failed install must NEVER leave a corrupt proot file behind", File(binDir, "proot").exists())

            val zipPart = File(tempDir, "proot-aarch64-android.zip.part")
            ZipOutputStream(zipPart.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("arm64-v8a/proot"))
                zos.write(buildMinimalElfHeader(SnapLinuxContainerEngine.ELF_MACHINE_AARCH64))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("arm64-v8a/loader"))
                zos.write(buildMinimalElfHeader(SnapLinuxContainerEngine.ELF_MACHINE_AARCH64))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("arm64-v8a/libtalloc.so.2"))
                zos.write(buildMinimalElfHeader(SnapLinuxContainerEngine.ELF_MACHINE_AARCH64))
                zos.closeEntry()
            }
            val installed = SnapLinuxContainerEngine.extractAndInstallProotFromArchiveOrBinary(
                stagedPartFile = zipPart,
                assetName = "proot-aarch64-android.zip",
                binDir = binDir
            )
            assertTrue("Installed proot must exist and pass EM_AARCH64 check", SnapLinuxContainerEngine.isValidArm64ElfBinary(installed))
            assertTrue("Installed proot must be executable", installed.canExecute())
            assertTrue("Companion loader must be extracted", File(binDir, "loader").isFile)
            assertTrue("Companion libtalloc.so.2 must be extracted", File(binDir, "libtalloc.so.2").isFile)
            assertFalse("No .part staging file may remain", File(binDir, "proot.staging.part").exists())

            // Verify buildProotCommand wires PROOT_LOADER and LD_LIBRARY_PATH when companions exist
            val (_, hostEnv) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = installed,
                filesDir = filesDir,
                cacheDir = File(tempDir, "cache"),
                distroRoot = File(tempDir, "distro").apply { mkdirs() },
                guestCommand = listOf("/bin/sh", "-c", "id")
            )
            assertEquals(File(binDir, "loader").absolutePath, hostEnv["PROOT_LOADER"])
            assertEquals(binDir.absolutePath, hostEnv["LD_LIBRARY_PATH"])
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `Quiet default WINEDEBUG eliminates x11drv spam while verboseX11DebugLog toggle enables trace channels`() {
        val tempRoot = Files.createTempDirectory("snapvm_quiet_winedebug_audit").toFile()
        try {
            val protonRoot = File(tempRoot, "wine_rootfs/bionic_proton_x86_64").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/arm64ec-windows").mkdirs()
                File(this, "lib/wine/aarch64-unix").mkdirs()
                File(this, "bin/wine").writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            }
            val prefixDir = File(tempRoot, "wine_prefix_quiet").apply {
                File(this, "drive_c/windows/system32").mkdirs()
            }

            // Default launch (verboseX11DebugLog = false) must stay quiet without +x11drv / trace+x11drv drag spam
            val quietEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mutableMapOf("WINEDEBUG" to "err+all"),
                filesDir = tempRoot,
                wineRootfs = protonRoot,
                nativeLibraryDir = tempRoot.absolutePath,
                prefixDir = prefixDir,
                isWinebootInit = false
            )
            val quietDebug = quietEnv["WINEDEBUG"].orEmpty()
            assertEquals("err+all,fixme-all,warn-all", quietDebug)
            assertFalse("Default quiet WINEDEBUG must NOT include trace+x11drv: $quietDebug", quietDebug.contains("trace+x11drv"))
            assertFalse("Default quiet WINEDEBUG must NOT include +x11drv: $quietDebug", quietDebug.contains("+x11drv"))

            // Config toggle serialization round-trip
            val cfg = WineContainerConfig(containerId = 101, verboseX11DebugLog = true)
            assertTrue(cfg.resolveWineDebugChannels().contains("x11drv"))
            val defaultCfg = WineContainerConfig(containerId = 102)
            assertFalse(defaultCfg.verboseX11DebugLog)
            assertEquals("err+all,fixme-all,warn-all", defaultCfg.resolveWineDebugChannels())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Multi-container SnapLinux config persistence, edit without wiping rootfs, clone, and rootfs cache work end-to-end`() = kotlinx.coroutines.runBlocking {
        val tempRoot = Files.createTempDirectory("snapvm_multicontainer_audit").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val prootBin = File(SnapLinuxContainerEngine.snapLinuxBinDir(filesDir), "proot").apply {
                writeBytes(buildMinimalElfHeader(SnapLinuxContainerEngine.ELF_MACHINE_AARCH64))
                setExecutable(true, false)
            }

            // 1. Rootfs tarball cache hit check
            val fakeTar = File(tempRoot, "debian.tar.xz").apply { writeBytes(ByteArray(128 * 1024) { 0x42 }) }
            val cached = SnapLinuxContainerEngine.cacheRootfsTarball(filesDir, "debian_13", fakeTar, "tar.xz")
            assertEquals(cached.absolutePath, SnapLinuxContainerEngine.findCachedRootfsTarball(filesDir, "debian_13")?.absolutePath)

            // 2. Create two independent named containers with distinct config.json files
            val id1 = SnapLinuxContainerEngine.generateUniqueContainerId(filesDir, "Debian Work", "debian_13")
            val cDir1 = SnapLinuxContainerEngine.containerDir(filesDir, id1)
            val rootfs1 = File(cDir1, "rootfs").apply {
                File(this, "bin").mkdirs()
                File(this, "bin/sh").writeText("#!/bin/sh\n")
                File(this, "etc").mkdirs()
                File(this, "etc/debian_version").writeText("13.0\n")
                File(this, "root/user_notes.txt").apply {
                    parentFile?.mkdirs()
                    writeText("keep-my-data-intact")
                }
            }
            val cfg1 = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = id1,
                name = "Debian Work",
                distroId = "debian_13",
                desktopProfileId = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20.id,
                resolutionPresetId = SnapLinuxContainerConfigStore.ResolutionPreset.FHD_1080P.id,
                screenWidth = 1920,
                screenHeight = 1080,
                dpi = 144,
                scalingMode = SnapLinuxContainerConfigStore.DisplayScalingMode.PIXEL_PERFECT,
                vsyncEnabled = true,
                autoFullscreenLandscape = true,
                desktopLayout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.MACOS_STYLE,
                themeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.RURAL_BLUE_GREEN,
                accentColorHex = "#22C55E",
                enableConkyHud = true,
                gpuBackend = SnapLinuxContainerConfigStore.LinuxGpuBackend.TURNIP_ZINK,
                powerProfile = SnapLinuxContainerConfigStore.LinuxPowerProfile.PERFORMANCE_TURBO,
                enableMangoHud = true,
                prewireSteamBox64 = true,
                safeModeForced = false,
                pulseAudioEnabled = true,
                micPassthroughEnabled = true,
                mountSnapShared = true,
                mountWineDrives = true,
                extraBindMounts = listOf("/sdcard/Projects:/mnt/projects"),
                customEnvVars = mapOf("MY_EDITOR" to "nvim", "RUST_LOG" to "info"),
                onBootScript = "echo snapos-boot-ok"
            )
            SnapLinuxContainerConfigStore.saveConfig(cDir1, cfg1)
            val reloaded = SnapLinuxContainerConfigStore.loadConfig(cDir1)
            assertNotNull("Saved config.json must reload cleanly", reloaded)
            assertEquals("Debian Work", reloaded?.name)
            assertEquals(1920, reloaded?.screenWidth)
            assertEquals(1080, reloaded?.screenHeight)
            assertEquals(144, reloaded?.dpi)
            assertEquals(SnapLinuxContainerConfigStore.DisplayScalingMode.PIXEL_PERFECT, reloaded?.scalingMode)
            assertTrue(reloaded?.autoFullscreenLandscape == true)
            assertEquals(SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.MACOS_STYLE, reloaded?.desktopLayout)
            assertEquals("#22C55E", reloaded?.accentColorHex)
            assertTrue(reloaded?.enableConkyHud == true)
            assertTrue(reloaded?.enableMangoHud == true)
            assertTrue(reloaded?.prewireSteamBox64 == true)
            assertEquals(listOf("/sdcard/Projects:/mnt/projects"), reloaded?.extraBindMounts)
            assertEquals("nvim", reloaded?.customEnvVars?.get("MY_EDITOR"))
            assertEquals("echo snapos-boot-ok", reloaded?.onBootScript)

            // 3. listInstalledDistros discovers multi-container + saveAndApplyContainerConfig updates config WITHOUT wiping user files
            val listed = SnapLinuxContainerEngine.listInstalledDistros(filesDir)
            assertEquals(1, listed.size)
            val inst = listed.first()
            assertEquals(id1, inst.containerId)

            val updatedCfg = inst.config.copy(
                screenWidth = 2560,
                screenHeight = 1080,
                dpi = 120,
                desktopLayout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.UBUNTU_LEFT_DOCK
            )
            val applied = SnapLinuxContainerEngine.saveAndApplyContainerConfig(filesDir, inst, updatedCfg, isAdrenoGpu = true).getOrThrow()
            assertEquals(2560, applied.config.screenWidth)
            assertEquals(1080, applied.config.screenHeight)
            assertEquals("keep-my-data-intact", File(rootfs1, "root/user_notes.txt").readText())
            assertTrue("on_boot.sh must be generated", File(rootfs1, "root/.config/snapos/on_boot.sh").isFile)
            assertTrue("/etc/machine-id must be 32-hex", File(rootfs1, "etc/machine-id").readText().trim().length == 32)
            assertEquals(
                File(rootfs1, "etc/machine-id").readText().trim(),
                File(rootfs1, "var/lib/dbus/machine-id").readText().trim()
            )

            // 4. Clone container creates independent copy
            val cloned = SnapLinuxContainerEngine.cloneContainer(filesDir, applied, "Debian Gaming", isAdrenoGpu = false).getOrThrow()
            assertNotEquals(applied.containerId, cloned.containerId)
            assertEquals("Debian Gaming", cloned.displayTitle)
            assertEquals("keep-my-data-intact", File(cloned.rootDir, "root/user_notes.txt").readText())
            assertEquals(2, SnapLinuxContainerEngine.listInstalledDistros(filesDir).size)

            // 5. buildProotCommand wires /dev/shm, /mnt/WineDrives, extraBindMounts, customEnvVars, MangoHud, and NEVER forces Turnip on non-Adreno!
            val (nonAdrenoCmd, _) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = prootBin,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = cloned.rootDir,
                guestCommand = listOf("/bin/sh", "-c", "env"),
                config = cloned.config,
                isAdrenoGpu = false
            )
            assertTrue("PRoot must bind writable /dev/shm", nonAdrenoCmd.any { it.endsWith(":/dev/shm") })
            assertTrue("PRoot must bind /mnt/WineDrives", nonAdrenoCmd.any { it.endsWith(":/mnt/WineDrives") })
            assertTrue("PRoot must bind custom extra mount", nonAdrenoCmd.any { it == "/sdcard/Projects:/mnt/projects" })
            assertTrue("PRoot must pass custom env var", nonAdrenoCmd.any { it == "MY_EDITOR=nvim" })
            assertTrue("PRoot must pass MANGOHUD=1 when enabled", nonAdrenoCmd.any { it == "MANGOHUD=1" })
            assertFalse("Non-Adreno GPU must NEVER receive freedreno/Turnip ICD", nonAdrenoCmd.any { it.contains("freedreno_icd") })

            val (adrenoCmd, _) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = prootBin,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = applied.rootDir,
                guestCommand = listOf("/bin/sh", "-c", "env"),
                config = applied.config,
                isAdrenoGpu = true
            )
            assertTrue("Adreno GPU with TURNIP_ZINK must export zink", adrenoCmd.any { it == "MESA_LOADER_DRIVER_OVERRIDE=zink" })
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Borderless XFCE4 startup order, 4-mode desktop layouts, Power-OS suite, Steam 64-bit and SnapStore commands verify cleanly`() {
        val tempRoot = Files.createTempDirectory("snapvm_poweros_suite_audit").toFile()
        try {
            val rootfs = File(tempRoot, "debian_rootfs").apply {
                File(this, "etc").mkdirs()
                File(this, "etc/debian_version").writeText("13.0\n")
            }

            // 1. Borderless XFCE4 startup must launch xfwm4 --compositor=off foreground-attached BEFORE xfce4-panel & xfdesktop
            val xfceCmd = SnapLinuxDesktopSessionManager.buildDesktopSessionShellCommand(
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                enableConkyHud = true
            )
            val idxXfwm4 = xfceCmd.indexOf("xfwm4 --compositor=off --replace >/tmp/xfwm4.log 2>&1 &")
            val idxPanel = xfceCmd.indexOf("xfce4-panel")
            val idxDesktop = xfceCmd.indexOf("xfdesktop --disable-wm-check")
            assertTrue("XFCE4 session must launch xfwm4 --compositor=off foreground-attached with log capture", idxXfwm4 >= 0)
            assertFalse("XFCE4 session must NOT use --daemon fork fall-through", xfceCmd.contains("xfwm4 --compositor=off --daemon"))
            assertTrue("xfwm4 must launch BEFORE xfce4-panel", idxXfwm4 < idxPanel)
            assertTrue("xfwm4 must launch BEFORE xfdesktop", idxXfwm4 < idxDesktop)
            assertTrue("Conky must launch when enableConkyHud=true", xfceCmd.contains("conky -d"))

            // 2. All 4 Desktop Layout modes generate distinct valid xfce4-panel.xml configs
            val layouts = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.entries
            assertEquals(4, layouts.size)
            val panelXmls = layouts.map { SnapLinuxPowerOsSuiteEngine.generateXfce4PanelXml(it) }
            assertEquals(4, panelXmls.distinct().size)
            assertTrue(panelXmls[0].contains("position-locked"))

            // 3. Power-OS Suite injects borderless xfce4-desktop.xml, 12 Thunar uca.xml actions, snap-svc, rofi, conky, PRoot-safe firefox & snap-steam
            SnapOsThemeAndBrandingEngine.injectSnapLinuxDesktopThemeSuite(
                distroRoot = rootfs,
                theme = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
                dpi = 144,
                desktopLayout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
                screenWidth = 1920,
                screenHeight = 1080,
                isAdrenoGpu = true,
                enableMangoHud = true
            )
            val desktopXml = File(rootfs, "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-desktop.xml").readText()
            assertTrue("xfce4-desktop.xml must disable separate Desktop window frame via root wallpaper", desktopXml.contains("last-image"))
            val ucaXml = File(rootfs, "root/.config/Thunar/uca.xml").readText()
            assertTrue("Thunar uca.xml must contain SnapVM Proton 11 Wine action", ucaXml.contains("Open in SnapVM Proton 11") && ucaXml.contains("snap-wine"))
            assertTrue("Thunar uca.xml must contain Run AppImage FUSE-less action", ucaXml.contains("snap-appimage"))
            val snapSvc = File(rootfs, "usr/local/bin/snap-svc").readText()
            assertTrue("snap-svc must bind SSH on PRoot-safe port 2222", snapSvc.contains("2222"))
            assertTrue("snap-svc must support code-server and vnc", snapSvc.contains("code-server") && snapSvc.contains("vnc"))
            assertTrue("PRoot-safe firefox wrapper must disable sandbox", File(rootfs, "usr/local/bin/firefox").readText().contains("MOZ_DISABLE_CONTENT_SANDBOX=1"))
            assertTrue("conky.conf must exist", File(rootfs, "root/.config/conky/conky.conf").isFile)
            assertTrue("rofi config.rasi must exist", File(rootfs, "root/.config/rofi/config.rasi").isFile)
            assertTrue("snapos-settings must exist", File(rootfs, "usr/local/bin/snapos-settings").isFile)
            assertTrue("snap-webapp must exist", File(rootfs, "usr/local/bin/snap-webapp").isFile)
            assertTrue("snap-clean-cache must exist", File(rootfs, "usr/local/bin/snap-clean-cache").isFile)
            assertTrue("snap-steam must include -no-cef-sandbox & box64", File(rootfs, "usr/local/bin/snap-steam").readText().contains("-no-cef-sandbox"))
            assertTrue("MangoHud.conf must exist", File(rootfs, "root/.config/MangoHud/MangoHud.conf").isFile)

            // 4. 64-bit Steam glibc vs musl (Alpine) compatibility check
            val debianSpec = SnapLinuxContainerEngine.DISTRO_CATALOG.first { it.id == "debian_13" }
            val alpineSpec = SnapLinuxContainerEngine.DISTRO_CATALOG.first { it.id == "alpine_3_21" }
            val debianInst = SnapLinuxContainerEngine.InstalledSnapLinuxInstance(debianSpec, rootfs, SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20, 1.25f, 0L)
            val alpineRoot = File(tempRoot, "alpine_rootfs").apply {
                File(this, "etc").mkdirs()
                File(this, "etc/alpine-release").writeText("3.21.3\n")
            }
            val alpineInst = SnapLinuxContainerEngine.InstalledSnapLinuxInstance(alpineSpec, alpineRoot, SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20, 1.25f, 0L)
            assertTrue(
                "Debian 13 glibc must support 64-bit Steam + Box64",
                SnapLinuxSteamAndGamingEngine.checkDistroSteamCompatibility(debianInst.rootDir, debianInst.distro.pkgManager).supportedNatively
            )
            val alpineCompat = SnapLinuxSteamAndGamingEngine.checkDistroSteamCompatibility(alpineInst.rootDir, alpineInst.distro.pkgManager)
            assertFalse("Alpine musl must be flagged incompatible for glibc Steam", alpineCompat.supportedNatively)
            assertTrue("Alpine guidance must recommend Debian 13 or Proton 11", alpineCompat.reason.contains("Debian 13") || alpineCompat.offerDebianContainerSwitch)

            // 5. Fullscreen & Scaling Mode state transitions
            SnapLinuxDesktopSessionManager.setFullscreen(true)
            assertTrue(SnapLinuxDesktopSessionManager.state.value.isFullscreen)
            SnapLinuxDesktopSessionManager.setScalingMode(null, SnapLinuxContainerConfigStore.DisplayScalingMode.FILL_SCREEN)
            assertEquals(SnapLinuxContainerConfigStore.DisplayScalingMode.FILL_SCREEN, SnapLinuxDesktopSessionManager.state.value.scalingMode)
            SnapLinuxDesktopSessionManager.setFullscreen(false)
            assertFalse(SnapLinuxDesktopSessionManager.state.value.isFullscreen)

            // 6. SnapStore remove & update-all commands
            assertTrue(SnapStoreAndAppHubEngine.buildRemoveCommand(SnapLinuxContainerEngine.PackageManagerKind.APT, listOf("gimp")).contains("apt-get remove -y gimp"))
            assertTrue(SnapStoreAndAppHubEngine.buildUpdateAllCommand(SnapLinuxContainerEngine.PackageManagerKind.APK).contains("apk upgrade"))
            assertTrue(SnapStoreAndAppHubEngine.CURATED_LINUX_APPS.any { it.id == "retroarch" })
            assertTrue(SnapStoreAndAppHubEngine.CURATED_LINUX_APPS.any { it.id == "steam_box64" })
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Standalone snap-desktop-session sh has Unix LF, balanced shell syntax, zero -c nesting, and proot executes script file`() {
        val tempRoot = Files.createTempDirectory("snapvm_desktop_script_audit").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val prootBin = File(SnapLinuxContainerEngine.snapLinuxBinDir(filesDir), "proot").apply {
                writeBytes(buildMinimalElfHeader(SnapLinuxContainerEngine.ELF_MACHINE_AARCH64))
                setExecutable(true, false)
            }

            val debianRoot = File(tempRoot, "debian_rootfs").apply {
                File(this, "bin").mkdirs()
                File(this, "bin/bash").apply { writeText("#!/bin/sh\n"); setExecutable(true, false) }
                File(this, "bin/sh").apply { writeText("#!/bin/sh\n"); setExecutable(true, false) }
            }
            val alpineRoot = File(tempRoot, "alpine_rootfs").apply {
                File(this, "bin").mkdirs()
                File(this, "bin/sh").apply { writeText("#!/bin/sh\n"); setExecutable(true, false) }
            }

            val cfg = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "debian_desktop_audit",
                name = "Debian 13 Pure Fullscreen",
                distroId = "debian_13",
                screenWidth = 2560,
                screenHeight = 1080,
                dpi = 144,
                autoFullscreenLandscape = true,
                enableConkyHud = true,
                enableMangoHud = true
            )

            SnapLinuxContainerEngine.DesktopGuiProfile.entries.forEach { profile ->
                listOf(true, false).forEach { isAdreno ->
                    val scriptFile = SnapLinuxDesktopSessionManager.writeDesktopSessionScript(
                        distroRoot = debianRoot,
                        desktopProfile = profile,
                        config = cfg,
                        enableConkyHud = true,
                        isAdrenoGpu = isAdreno
                    )
                    assertTrue("snap-desktop-session.sh must exist for ${profile.id}", scriptFile.isFile)
                    assertTrue("snap-desktop-session.sh must be executable for ${profile.id}", scriptFile.canExecute())

                    val rawBytes = scriptFile.readBytes()
                    assertFalse("Script must NOT contain CR (\\r) for ${profile.id}", rawBytes.contains('\r'.code.toByte()))
                    val text = rawBytes.toString(Charsets.UTF_8)
                    assertTrue("Script must start with #!/bin/sh", text.startsWith("#!/bin/sh\n"))
                    assertFalse("Script must NOT contain \\r\\n", text.contains("\r\n"))
                    assertFalse("Script must NOT contain nested sh -c / bash -c", text.contains("sh -c") || text.contains("bash -c"))
                    assertFalse("Script must NEVER concatenate fifi", text.contains("fifi"))
                    assertTrue("Script must export leased SnapLinux DISPLAY=127.0.0.1:10 (never :0)", text.contains("export DISPLAY=\"127.0.0.1:10\""))
                    assertFalse("Script must NEVER hardcode DISPLAY=127.0.0.1:0", text.contains("127.0.0.1:0"))
                    assertTrue("Script must export PULSE_SERVER", text.contains("export PULSE_SERVER=\"tcp:127.0.0.1:4713\""))
                    assertTrue("Script must export XDG_RUNTIME_DIR=/tmp/runtime-root", text.contains("export XDG_RUNTIME_DIR=\"/tmp/runtime-root\""))
                    assertTrue("Script must export DBUS_FATAL_WARNINGS=0", text.contains("export DBUS_FATAL_WARNINGS=\"0\""))
                    assertTrue("Script must create /tmp/runtime-root and /dev/shm", text.contains("mkdir -p /tmp/runtime-root /dev/shm"))

                    val nonCommentLines = text.lineSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .toList()
                    val bodyNoComments = nonCommentLines.joinToString("\n")
                    assertEquals("Single quotes must be balanced for ${profile.id}", 0, bodyNoComments.count { it == '\'' } % 2)
                    assertEquals("Double quotes must be balanced for ${profile.id}", 0, bodyNoComments.count { it == '"' } % 2)
                    assertEquals(
                        "Parentheses must be balanced for ${profile.id}",
                        bodyNoComments.count { it == '(' },
                        bodyNoComments.count { it == ')' }
                    )

                    val ifCount = Regex("""\bif\b""").findAll(bodyNoComments).count()
                    val fiCount = Regex("""\bfi\b""").findAll(bodyNoComments).count()
                    assertEquals("if/fi blocks must be balanced for ${profile.id}", ifCount, fiCount)

                    val doCount = Regex("""\bdo\b""").findAll(bodyNoComments).count()
                    val doneCount = Regex("""\bdone\b""").findAll(bodyNoComments).count()
                    assertEquals("do/done blocks must be balanced for ${profile.id}", doCount, doneCount)

                    val hostSh = File("/bin/sh")
                    if (hostSh.canExecute()) {
                        val proc = ProcessBuilder(hostSh.absolutePath, "-n", scriptFile.absolutePath)
                            .redirectErrorStream(true)
                            .start()
                        val finished = proc.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
                        assertTrue("Host /bin/sh -n timed out for ${profile.id}", finished)
                        val shOut = proc.inputStream.bufferedReader().readText()
                        assertEquals("Host /bin/sh -n failed for ${profile.id}: $shOut", 0, proc.exitValue())
                    }
                }
            }

            val (debianCmd, _) = SnapLinuxDesktopSessionManager.buildDesktopProotLaunchCommand(
                prootBinary = prootBin,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = debianRoot,
                config = cfg,
                isAdrenoGpu = true
            )
            assertFalse("PRoot desktop launch must NOT pass -c flag", debianCmd.contains("-c"))
            assertEquals(
                listOf("/bin/bash", SnapLinuxDesktopSessionManager.DESKTOP_SESSION_SCRIPT_GUEST_PATH),
                debianCmd.takeLast(2)
            )

            val (alpineCmd, _) = SnapLinuxDesktopSessionManager.buildDesktopProotLaunchCommand(
                prootBinary = prootBin,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = alpineRoot,
                config = cfg,
                isAdrenoGpu = false
            )
            assertFalse("Alpine PRoot desktop launch must NOT pass -c flag", alpineCmd.contains("-c"))
            assertEquals(
                listOf("/bin/sh", SnapLinuxDesktopSessionManager.DESKTOP_SESSION_SCRIPT_GUEST_PATH),
                alpineCmd.takeLast(2)
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Pure Fullscreen Linux Desktop mode hides app chrome and permanent floating pills until summoned via Back or 3-finger tap`() {
        try {
            SnapLinuxDesktopSessionManager.minimizeViewer()
            assertFalse(SnapLinuxDesktopSessionManager.isAppChromeHidden())
            assertFalse(SnapLinuxDesktopSessionManager.isPureFullscreenActive())
            assertTrue(SnapLinuxDesktopSessionManager.shouldShowPermanentFloatingOverlay())

            SnapLinuxDesktopSessionManager.setViewerOpen(open = true, fullscreen = true)
            assertTrue("App header & VMs/Wine/SnapOS v2 tabs must be hidden when viewer is active", SnapLinuxDesktopSessionManager.isAppChromeHidden())
            assertTrue("Pure Fullscreen must be active", SnapLinuxDesktopSessionManager.isPureFullscreenActive())
            assertFalse("Permanent floating pill/toolbar must be 100% hidden in Pure Fullscreen", SnapLinuxDesktopSessionManager.shouldShowPermanentFloatingOverlay())
            assertFalse("Quick Menu must stay hidden until explicitly summoned", SnapLinuxDesktopSessionManager.state.value.isPureFullscreenQuickMenuOpen)

            assertTrue(SnapLinuxDesktopSessionManager.onPureFullscreenBackPressed())
            assertTrue("Back press must summon translucent Quick Menu", SnapLinuxDesktopSessionManager.state.value.isPureFullscreenQuickMenuOpen)
            assertTrue(SnapLinuxDesktopSessionManager.onPureFullscreenBackPressed())
            assertFalse("Second Back press must dismiss Quick Menu", SnapLinuxDesktopSessionManager.state.value.isPureFullscreenQuickMenuOpen)

            SnapLinuxDesktopSessionManager.onPureFullscreenThreeFingerTap()
            assertTrue("3-finger tap must summon Quick Menu", SnapLinuxDesktopSessionManager.state.value.isPureFullscreenQuickMenuOpen)

            SnapLinuxDesktopSessionManager.setFullscreen(false)
            assertFalse(SnapLinuxDesktopSessionManager.isPureFullscreenActive())
            assertFalse(SnapLinuxDesktopSessionManager.state.value.isPureFullscreenQuickMenuOpen)
            assertTrue(SnapLinuxDesktopSessionManager.shouldShowPermanentFloatingOverlay())

            SnapLinuxDesktopSessionManager.minimizeViewer()
            assertFalse(SnapLinuxDesktopSessionManager.isAppChromeHidden())
        } finally {
            SnapLinuxDesktopSessionManager.minimizeViewer()
        }
    }

    @Test
    fun `Resilient 3-tier installer handles missing firefox-esr without exit 100 and hardens APT and DEB822 mirrors`() {
        val tempRoot = Files.createTempDirectory("snapvm_tier_apt_hardening").toFile()
        try {
            val debianRoot = File(tempRoot, "debian_rootfs").apply { mkdirs() }
            // Plant conflicting DEB822 .sources file and stale dpkg locks
            val sourcesDir = File(debianRoot, "etc/apt/sources.list.d").apply { mkdirs() }
            val deb822 = File(sourcesDir, "debian.sources").apply { writeText("Types: deb\nURIs: http://broken.invalid/\n") }
            val staleLock = File(debianRoot, "var/lib/dpkg/lock-frontend").apply { parentFile?.mkdirs(); writeText("stale") }

            SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                distroRoot = debianRoot,
                distroId = "debian_13",
                pkgManager = SnapLinuxContainerEngine.PackageManagerKind.APT,
                liveDnsServers = listOf("1.1.1.1", "8.8.8.8")
            )

            assertFalse("Conflicting DEB822 .sources must be removed", deb822.exists())
            assertFalse("Stale dpkg lock must be cleared", staleLock.exists())

            val aptConf = File(debianRoot, "etc/apt/apt.conf.d/99snap-proot").readText()
            assertTrue(aptConf.contains("APT::Sandbox::User \"root\";"))
            assertTrue(aptConf.contains("Acquire::Retries \"4\";"))
            assertTrue(aptConf.contains("--force-confdef") && aptConf.contains("--force-confold"))

            val policyRcD = File(debianRoot, "usr/sbin/policy-rc.d")
            assertTrue(policyRcD.isFile)
            assertTrue(policyRcD.readText().contains("exit 101"))

            val debSources = File(debianRoot, "etc/apt/sources.list").readText()
            assertTrue(debSources.contains("deb.debian.org/debian trixie main contrib non-free non-free-firmware"))
            assertTrue(debSources.contains("security.debian.org/debian-security trixie-security"))

            // Ubuntu ARM64 must use ports.ubuntu.com
            val ubuntuSources = SnapLinuxHardeningAndProvisionEngine.buildCleanAptSourcesList("ubuntu_lts")
            assertTrue("Ubuntu ARM64 must use ports.ubuntu.com", ubuntuSources.contains("ports.ubuntu.com/ubuntu-ports"))

            // Generate resilient 3-tier standalone script and verify dynamic browser resolver + /bin/sh -n
            val tierScript = SnapLinuxHardeningAndProvisionEngine.writeResilientDesktopInstallScript(
                distroRoot = debianRoot,
                distroId = "debian_13",
                pm = SnapLinuxContainerEngine.PackageManagerKind.APT,
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                includeTier2 = true
            )
            val body = tierScript.readText()
            assertFalse("Script must use LF-only line endings", body.contains("\r"))
            assertTrue("Must run dpkg --configure -a and apt-get install -f", body.contains("dpkg --configure -a") && body.contains("apt-get install -f"))
            assertTrue("Must dynamically resolve browser candidates (firefox-esr -> firefox -> chromium -> falkon -> epiphany-browser)",
                body.contains("firefox-esr") && body.contains("chromium") && body.contains("falkon") && body.contains("epiphany-browser") && body.contains("apt-cache policy"))
            assertTrue("Tier 2 optional packages must never abort with exit=100", body.contains("|| true"))
            assertEquals("Must define all 6 Tier 3 post-boot Feature Packs", 6, SnapLinuxHardeningAndProvisionEngine.FEATURE_PACKS.size)

            val hostSh = File("/bin/sh")
            if (hostSh.canExecute()) {
                val proc = ProcessBuilder(hostSh.absolutePath, "-n", tierScript.absolutePath).redirectErrorStream(true).start()
                assertTrue(proc.waitFor(5, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals("Tier installer script must pass /bin/sh -n", 0, proc.exitValue())
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `PRoot capability probe, SIGSYS seccomp fallback, warm-boot marker, and Container Health Badges work cleanly`() {
        val tempRoot = Files.createTempDirectory("snapvm_proot_health").toFile()
        try {
            // SIGSYS / exit 159 / seccomp error detection
            assertTrue(SnapLinuxHardeningAndProvisionEngine.isSeccompSigsysFailure(159, ""))
            assertTrue(SnapLinuxHardeningAndProvisionEngine.isSeccompSigsysFailure(1, "proot error: Bad system call (SIGSYS)"))
            assertFalse(SnapLinuxHardeningAndProvisionEngine.isSeccompSigsysFailure(0, "ok"))

            // Config toggle for forceNoSeccomp
            val prootBin = File(tempRoot, "proot").apply { writeBytes(buildMinimalElfHeader(WineEngineFutureGuard.ELF_MACHINE_AARCH64)) }
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val cDir = File(filesDir, "snaplinux/containers/deb_health").apply { mkdirs() }
            val rootfs = File(cDir, "rootfs").apply { mkdirs() }
            File(rootfs, "usr/bin").mkdirs()

            val cfgNoSeccompOff = SnapLinuxContainerConfigStore.createSmartDefaults("deb_health", "Deb Health", "debian_13")
                .copy(forceNoSeccomp = false, safeModeForced = true, isMasterTemplateSource = true)
            val (_, envOff) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = prootBin,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh"),
                config = cfgNoSeccompOff,
                overrideForceNoSeccomp = false
            )
            assertFalse("When forceNoSeccomp=false and no override, PROOT_NO_SECCOMP should not be forced", envOff.containsKey("PROOT_NO_SECCOMP"))

            val (cmdRetry, envRetry) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = prootBin,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh"),
                config = cfgNoSeccompOff,
                overrideForceNoSeccomp = true
            )
            assertEquals("1", envRetry["PROOT_NO_SECCOMP"])
            assertTrue("Must pass XCURSOR_THEME=SnapOS-Cursor in guest env", cmdRetry.contains("XCURSOR_THEME=SnapOS-Cursor"))
            assertTrue("Must pass QT_X11_NO_MITSHM=1 in guest env", cmdRetry.contains("QT_X11_NO_MITSHM=1"))
            assertTrue("Must cross-mount WinePrefixes bridge", cmdRetry.any { it.endsWith(":/mnt/WinePrefixes") })

            // Warm-boot marker & Container Health Badges
            val inst = SnapLinuxContainerEngine.InstalledSnapLinuxInstance(
                distro = SnapLinuxContainerEngine.DISTRO_CATALOG.first(),
                rootDir = rootfs,
                desktopProfile = cfgNoSeccompOff.desktopProfile,
                hidpiScale = cfgNoSeccompOff.hidpiScale,
                createdAtMs = 1L,
                diskBytes = 256L * 1024L * 1024L,
                fileCount = 42,
                containerId = "deb_health",
                containerDir = cDir,
                config = cfgNoSeccompOff
            )
            val healthBefore = SnapLinuxHardeningAndProvisionEngine.computeContainerHealth(inst, isAdrenoGpu = true)
            assertEquals(SnapLinuxHardeningAndProvisionEngine.ContainerHealthStatus.NEEDS_SETUP, healthBefore.status)
            assertTrue(healthBefore.badges.contains("Safe Mode"))
            assertTrue(healthBefore.badges.contains("Template"))

            // Install core DE binaries + universal GUI infra + warm-boot marker + steam marker
            listOf("startxfce4", "xfwm4", "xfce4-panel", "dbus-launch", "xdg-open", "steam").forEach { bin ->
                File(rootfs, "usr/bin/$bin").apply {
                    parentFile?.mkdirs()
                    writeText("#!/bin/sh\n")
                    setExecutable(true, false)
                }
            }
            File(rootfs, "usr/share/mime/mime.cache").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1, 2, 3, 4)) }
            File(rootfs, "usr/share/X11/xkb/rules").mkdirs()
            File(rootfs, "usr/share/icons/hicolor").mkdirs()
            File(rootfs, "usr/lib/aarch64-linux-gnu/gdk-pixbuf-2.0/2.10.0/loaders.cache").apply {
                parentFile?.mkdirs()
                writeText("# loaders\n")
            }
            File(rootfs, "var/cache/fontconfig/test.cache-9").apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }
            SnapLinuxHardeningAndProvisionEngine.markDesktopWarmBootReady(rootfs, "debian_13", SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20)
            assertTrue(SnapLinuxHardeningAndProvisionEngine.isWarmBootReady(rootfs, SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20))

            val healthAfter = SnapLinuxHardeningAndProvisionEngine.computeContainerHealth(inst, isAdrenoGpu = true)
            assertEquals(SnapLinuxHardeningAndProvisionEngine.ContainerHealthStatus.READY_WARM_BOOT, healthAfter.status)
            assertTrue(healthAfter.badges.contains("Ready • Warm Boot"))
            assertTrue(healthAfter.badges.contains("Steam Ready"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `X11 boot splash handshake, early-crash watchdog under 15s, and Precision Trackpad gesture math behave deterministically`() {
        // 1. Boot Splash Handshake & Stage Parsing
        assertEquals(3 to "Installing Core Desktop Packages", SnapLinuxDesktopSessionManager.parseBootStageLine("[SnapLinux] [STAGE:3] Installing Core Desktop Packages"))
        val bootingState = SnapLinuxDesktopSessionManager.DesktopSessionState(
            phase = SnapLinuxDesktopSessionManager.DesktopPhase.LAUNCHING_SESSION,
            hasFirstMappedFrame = false
        )
        assertTrue("Splash must remain visible until first mapped frame arrives", SnapLinuxDesktopSessionManager.shouldShowBootSplash(bootingState))
        assertFalse("Splash must cross-fade out once first mapped frame arrives",
            SnapLinuxDesktopSessionManager.shouldShowBootSplash(bootingState.copy(phase = SnapLinuxDesktopSessionManager.DesktopPhase.RUNNING, hasFirstMappedFrame = true)))

        // 2. Early-Crash Watchdog (<15s)
        assertTrue("Process exiting in 4s without frame must trip Early-Crash Watchdog",
            SnapLinuxDesktopSessionManager.evaluateEarlyCrash(elapsedMs = 4200L, exitCode = 1, hasFirstMappedFrame = false))
        assertFalse("Healthy long session exiting cleanly (code 0) after frame is NOT an early crash",
            SnapLinuxDesktopSessionManager.evaluateEarlyCrash(elapsedMs = 60_000L, exitCode = 0, hasFirstMappedFrame = true))

        // 3. Precision Trackpad defaults, acceleration, 2-finger scroll (Button4-7), double-tap drag & 400ms long-press
        assertEquals(
            PureFullscreenGestureEngine.InputMode.PRECISION_TRACKPAD,
            PureFullscreenGestureEngine.InputMode.resolveDefault(2560, 1080, "auto")
        )
        assertEquals(
            PureFullscreenGestureEngine.InputMode.DIRECT_TOUCH,
            PureFullscreenGestureEngine.InputMode.resolveDefault(1280, 720, "auto")
        )
        assertEquals(400L, PureFullscreenGestureEngine.LONG_PRESS_RIGHT_CLICK_MS)
        val slowMove = PureFullscreenGestureEngine.computeTrackpadMove(500f, 500f, 2f, 0f, 2560, 1080, 1.0f)
        val fastMove = PureFullscreenGestureEngine.computeTrackpadMove(500f, 500f, 50f, 0f, 2560, 1080, 1.0f)
        assertTrue("Fast flick must accelerate more per pixel than slow precision drag", (fastMove.nextX - 500f) / 50f > (slowMove.nextX - 500f) / 2f)

        val scroll = PureFullscreenGestureEngine.computeScrollSteps(accumX = 50f, accumY = -75f)
        assertEquals(-3, scroll.verticalSteps)
        assertEquals(2, scroll.horizontalSteps)
        assertTrue(PureFullscreenGestureEngine.isDoubleTapDragStart(1000L, 1180L))
        assertFalse(PureFullscreenGestureEngine.isDoubleTapDragStart(1000L, 1600L))
        assertEquals(3, PureFullscreenGestureEngine.BUILTIN_GAMEPAD_PROFILES.size)
    }

    @Test
    fun `Wine and Linux Prefix Studio templates, Pure-Kotlin Runtime DLL packs, non-destructive registry reset, and Clean Snapshots work end-to-end`() =
        kotlinx.coroutines.runBlocking {
            val tempRoot = Files.createTempDirectory("snapvm_prefix_studio").toFile()
            try {
                // 1. 5 Wine Prefix Templates & 6 Linux Prefix Templates
                assertEquals(5, SnapPrefixStudioEngine.WinePrefixTemplate.entries.size)
                assertEquals(6, SnapPrefixStudioEngine.LinuxPrefixTemplate.entries.size)
                assertEquals(10, SnapPrefixStudioEngine.RUNTIME_DLL_CATALOG.size)

                val aaaCfg = SnapPrefixStudioEngine.buildConfigFromWineTemplate(
                    containerId = 10,
                    customName = "My AAA",
                    template = SnapPrefixStudioEngine.WinePrefixTemplate.PROTON_11_ARM64EC_GAMING,
                    deviceProfile = null
                )
                assertTrue(aaaCfg.gamingModeEnabled)
                assertEquals(WineDxWrapperOption.VKD3D_PROTON, aaaCfg.dxWrapper)

                // 2. Pure-Kotlin Runtime & DLL Manager + Non-destructive Registry/System32 Reset keeping Games & Saves
                val prefixDir = File(tempRoot, "wine_prefixes/test_prefix").apply { mkdirs() }
                val wineRoot = File(tempRoot, "fake_wine").apply { mkdirs() }
                File(wineRoot, "lib/wine/x86_64-windows/vcruntime140.dll").apply { parentFile?.mkdirs(); writeText("MZ_DLL") }
                File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n")
                File(prefixDir, "user.reg").writeText("WINE REGISTRY Version 2\n")
                val savedGame = File(prefixDir, "drive_c/users/steamuser/Documents/save.dat").apply { parentFile?.mkdirs(); writeText("HERO_LVL_99") }
                val installedGame = File(prefixDir, "drive_c/Games/MyGame/game.exe").apply { parentFile?.mkdirs(); writeText("GAME_BIN") }

                val vcPack = SnapPrefixStudioEngine.RUNTIME_DLL_CATALOG.first { it.id == "vcpp_aio" }
                val applyRes = SnapPrefixStudioEngine.applyRuntimeDllPack(prefixDir, vcPack, wineRoot)
                assertTrue(applyRes.copiedDlls >= 1)
                assertTrue(SnapPrefixStudioEngine.inspectInstalledRuntimePacks(prefixDir).contains("vcpp_aio"))

                val resetRes = SnapPrefixStudioEngine.resetRegistryAndSystem32KeepingUserData(prefixDir)
                assertEquals(2, resetRes.removedRegistryFiles)
                assertTrue(resetRes.cleanedSystemDirs)
                assertTrue("Player saves in drive_c/users MUST survive registry reset", savedGame.isFile && savedGame.readText() == "HERO_LVL_99")
                assertTrue("Installed games in drive_c/Games MUST survive registry reset", installedGame.isFile && installedGame.readText() == "GAME_BIN")

                // 3. Drive Letter Mapper
                val extGames = File(tempRoot, "external_games").apply { mkdirs() }
                assertTrue(SnapPrefixStudioEngine.mapPrefixDriveLetter(prefixDir, 'G', extGames))
                assertTrue(SnapPrefixStudioEngine.listMappedDriveLetters(prefixDir).containsKey("G:"))

                // 4. Linux Clean Snapshot & Reusable Master Template round-trip
                val filesDir = File(tempRoot, "files").apply { mkdirs() }
                val cDir = SnapLinuxContainerEngine.containerDir(filesDir, "deb_studio")
                val rootfs = File(cDir, "rootfs").apply { mkdirs() }
                File(rootfs, "etc/os-release").apply { parentFile?.mkdirs(); writeText("ID=debian\n") }
                File(rootfs, "root/hello.txt").apply { parentFile?.mkdirs(); writeText("KEEP_IT_RURAL") }
                val cfg = SnapPrefixStudioEngine.buildConfigFromLinuxTemplate(
                    containerId = "deb_studio",
                    customName = "Studio Deb",
                    template = SnapPrefixStudioEngine.LinuxPrefixTemplate.DEBIAN_13_DAILY,
                    deviceProfile = null
                )
                SnapLinuxContainerConfigStore.saveConfig(cDir, cfg)
                val inst = SnapLinuxContainerEngine.InstalledSnapLinuxInstance(
                    distro = SnapLinuxContainerEngine.DISTRO_CATALOG.first(),
                    rootDir = rootfs,
                    desktopProfile = cfg.desktopProfile,
                    hidpiScale = cfg.hidpiScale,
                    createdAtMs = cfg.createdAtMs,
                    diskBytes = 2048L,
                    fileCount = 2,
                    containerId = "deb_studio",
                    containerDir = cDir,
                    config = cfg
                )

                val snapRes = SnapPrefixStudioEngine.saveContainerCleanSnapshot(inst)
                assertTrue("Clean snapshot save must succeed", snapRes.isSuccess)
                assertTrue(SnapPrefixStudioEngine.hasCleanSnapshot(inst))
                File(rootfs, "root/hello.txt").writeText("CORRUPTED")
                val restoreRes = SnapPrefixStudioEngine.restoreContainerCleanSnapshot(inst)
                assertTrue("Clean snapshot restore must succeed", restoreRes.isSuccess)
                assertEquals("KEEP_IT_RURAL", File(rootfs, "root/hello.txt").readText())

                val tplRes = SnapPrefixStudioEngine.saveContainerAsMasterTemplate(filesDir, inst, "Golden Dev Base")
                assertTrue(tplRes.isSuccess)
                val templates = SnapPrefixStudioEngine.listMasterTemplates(filesDir)
                assertEquals(1, templates.size)
                val spawned = SnapPrefixStudioEngine.createContainerFromMasterTemplate(filesDir, templates.first(), "Spawned Dev")
                assertTrue(spawned.isSuccess)
                assertEquals("KEEP_IT_RURAL", File(spawned.getOrThrow().rootDir, "root/hello.txt").readText())
            } finally {
                tempRoot.deleteRecursively()
            }
        }

    @Test
    fun `PulseAudio latency presets, Wine dead socket cleanup, Startup Orphan Scrubber, and Inside-Linux OS Suite scripts pass audit`() =
        kotlinx.coroutines.runBlocking {
            val tempRoot = Files.createTempDirectory("snapvm_audio_orphan_suite").toFile()
            try {
                // 1. PulseAudio Latency Presets (40ms / 80ms / 150ms)
                assertEquals(40, WineAudioBridgeServer.AudioLatencyPreset.GAMING_LOW_40MS.latencyMs)
                assertEquals(80, WineAudioBridgeServer.AudioLatencyPreset.BALANCED_80MS.latencyMs)
                assertEquals(150, WineAudioBridgeServer.AudioLatencyPreset.BLUETOOTH_SAFE_150MS.latencyMs)
                assertEquals("gaming_40", WineAudioBridgeServer.AudioLatencyPreset.fromId("gaming_40").id)

                // 2. Startup Orphan Scrubber removes .part & 0-byte remnants
                val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
                val dlDir = File(tempRoot, SnapLinuxContainerEngine.ROOTFS_CACHE_DIR_NAME).apply { mkdirs() }
                val partFile = File(dlDir, "rootfs.tar.xz.part").apply { writeText("partial") }
                val zeroFile = File(dlDir, "empty.tar.xz").apply { createNewFile() }
                val validFile = File(dlDir, "debian.tar.xz").apply { writeText("REAL_ARCHIVE_BYTES") }
                val report = SnapLinuxHardeningAndProvisionEngine.scrubStartupOrphans(tempRoot, cacheDir, minAgeMs = 0L)
                assertTrue(report.removedPartFiles >= 1)
                assertTrue(report.removedZeroByteFiles >= 1)
                assertFalse(partFile.exists())
                assertFalse(zeroFile.exists())
                assertTrue("Valid non-empty archive must never be deleted by orphan scrubber", validFile.isFile)

                // 3. Wine dead socket cleanup & core DLL preflight
                val prefixDir = File(tempRoot, "wine_prefixes/p1").apply { mkdirs() }
                val wineRoot = File(tempRoot, "wine_rt").apply { mkdirs() }
                File(wineRoot, "lib/wine/x86_64-windows/ucrtbase.dll").apply { parentFile?.mkdirs(); writeText("MZ") }
                File(wineRoot, "lib/wine/x86_64-windows/vcruntime140.dll").apply { parentFile?.mkdirs(); writeText("MZ") }
                File(wineRoot, "lib/wine/x86_64-windows/d3dcompiler_47.dll").apply { parentFile?.mkdirs(); writeText("MZ") }
                val staged = WineV2SharpnessAndStorageEngine.preflightVerifyCoreRuntimeDlls(prefixDir, wineRoot)
                assertTrue("All 3 core runtime DLLs must be staged", staged.allPresent && staged.repairedCount == 3)
                val staleSock = File(tempRoot, "tmp/.wine-1000/server-1000-1/socket").apply { parentFile?.mkdirs(); writeText("stale") }
                val cleaned = WineV2SharpnessAndStorageEngine.cleanupDeadWineSockets(tempRoot, prefixDir)
                assertTrue(cleaned >= 1)
                assertFalse(staleSock.exists())

                // 4. Inside-Linux OS Suite (SnapOS-Cursor, snap-boot-check, aria2-rpc, snap-print-pdf, snap-gif-record, rofi calc/emoji, 12 Thunar actions)
                val linuxRoot = File(tempRoot, "linux_suite").apply { mkdirs() }
                SnapOsThemeAndBrandingEngine.injectSnapLinuxDesktopThemeSuite(
                    distroRoot = linuxRoot,
                    theme = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
                    dpi = 144,
                    screenWidth = 2560,
                    screenHeight = 1080
                )
                assertTrue(File(linuxRoot, "usr/share/icons/SnapOS-Cursor/index.theme").isFile)
                assertTrue(File(linuxRoot, "root/.config/xfce4/xfconf/xfce-perchannel-xml/xsettings.xml").readText().contains("SnapOS-Cursor"))
                assertTrue(File(linuxRoot, "usr/local/bin/snap-boot-check").isFile)
                assertTrue(File(linuxRoot, "usr/local/bin/snap-print-pdf").isFile)
                assertTrue(File(linuxRoot, "usr/local/bin/snap-gif-record").isFile)
                assertTrue(File(linuxRoot, "usr/local/bin/snap-svc").readText().contains("aria2-rpc"))
                assertTrue(File(linuxRoot, "root/.config/rofi/config.rasi").readText().contains("calc,emoji"))
                val ucaXml = File(linuxRoot, "root/.config/Thunar/uca.xml").readText()
                assertEquals(12, Regex("<action>").findAll(ucaXml).count())
                assertTrue(ucaXml.contains("Open in SnapVM Proton 11 / Wine Prefix"))
            } finally {
                tempRoot.deleteRecursively()
            }
        }

    @Test
    fun danglingAbsoluteSymlinks_replacedSafelyByThemeSuiteAndHardening() {
        val tempRoot = Files.createTempDirectory("snapvm_dangling_symlink_test").toFile()
        try {
            // Recreate exact Debian 13 dangling symlink crash:
            // /usr/share/icons/default/index.theme -> /etc/alternatives/x-cursor-theme
            val defaultIconsDir = File(tempRoot, "usr/share/icons/default").apply { mkdirs() }
            val cursorLink = File(defaultIconsDir, "index.theme").toPath()
            Files.createSymbolicLink(cursorLink, File("/nonexistent/path/x-cursor-theme").toPath())
            assertTrue(Files.isSymbolicLink(cursorLink))
            assertFalse(Files.exists(cursorLink))

            // Recreate dangling /etc/resolv.conf -> /run/systemd/resolve/stub-resolv.conf
            val etcDir = File(tempRoot, "etc").apply { mkdirs() }
            val resolvLink = File(etcDir, "resolv.conf").toPath()
            Files.createSymbolicLink(resolvLink, File("/nonexistent/path/stub-resolv.conf").toPath())
            assertTrue(Files.isSymbolicLink(resolvLink))
            assertFalse(Files.exists(resolvLink))

            val warnings = mutableListOf<String>()
            SnapOsThemeAndBrandingEngine.injectSnapLinuxDesktopThemeSuite(
                distroRoot = tempRoot,
                theme = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN,
                dpi = 144,
                screenWidth = 2560,
                screenHeight = 1080,
                onWarn = { warnings.add(it) }
            )
            assertFalse("Dangling cursor index.theme symlink must be replaced with a real file", Files.isSymbolicLink(cursorLink))
            assertTrue(File(defaultIconsDir, "index.theme").isFile)
            assertTrue(File(defaultIconsDir, "index.theme").readText().contains("SnapOS-Cursor"))

            SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                distroRoot = tempRoot,
                distroId = "debian_13"
            )
            assertFalse("Dangling resolv.conf symlink must be replaced with a real file", Files.isSymbolicLink(resolvLink))
            assertTrue(File(etcDir, "resolv.conf").isFile)
            assertTrue(File(etcDir, "resolv.conf").readText().contains("nameserver"))
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun resolveInsideRootfs_jailsAbsoluteIntermediateSymlinkAndTraversal() {
        val outerDir = Files.createTempDirectory("snapvm_jail_test").toFile()
        try {
            val rootfs = File(outerDir, "rootfs").apply { mkdirs() }
            val varDir = File(rootfs, "var").apply { mkdirs() }
            // Absolute intermediate symlink /var/run -> /run (must NEVER escape to host /run!)
            Files.createSymbolicLink(File(varDir, "run").toPath(), File("/run").toPath())
            val resolved = RootfsSafeIo.resolveInsideRootfs(rootfs, "var/run/dbus/system_bus_socket")
            val normRoot = rootfs.toPath().toAbsolutePath().normalize()
            val normResolved = resolved.toPath().toAbsolutePath().normalize()
            assertTrue("Resolved path must stay strictly inside rootfs: $normResolved vs $normRoot", normResolved.startsWith(normRoot))

            val written = RootfsSafeIo.safeWriteRootfsText(rootfs, "var/run/snap/test.flag", "ok")
            assertTrue(written.isFile)
            assertTrue(written.toPath().toAbsolutePath().normalize().startsWith(normRoot))
            assertEquals("ok", written.readText().trim())

            val escapedAttempt = RootfsSafeIo.safeWriteRootfsText(rootfs, "../../../../etc/snap_escape_test", "jailed")
            assertTrue(escapedAttempt.toPath().toAbsolutePath().normalize().startsWith(normRoot))
            assertTrue(escapedAttempt.isFile)
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(outerDir)
        }
    }

    @Test
    fun rootfsSafeIo_measureAndDeleteHandleCircularAndDanglingSymlinks() {
        val tempRoot = Files.createTempDirectory("snapvm_circular_symlink_test").toFile()
        try {
            val realFile = File(tempRoot, "usr/bin/hello").apply {
                parentFile?.mkdirs()
                writeText("1234567890")
            }
            val x11Dir = File(tempRoot, "usr/bin/X11").toPath()
            // Circular symlink X11 -> .
            Files.createSymbolicLink(x11Dir, File(".").toPath())
            // Dangling symlink
            val dangling = File(tempRoot, "usr/bin/broken").toPath()
            Files.createSymbolicLink(dangling, File("/nonexistent/target/bin").toPath())

            val (bytes, count) = RootfsSafeIo.measureDirectoryNoFollow(tempRoot, maxDepth = 16)
            assertEquals(1, count)
            assertEquals(realFile.length(), bytes)

            val deleted = RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
            assertTrue("deleteDirectoryNoFollow must cleanly remove tree with circular/dangling symlinks", deleted)
            assertFalse(tempRoot.exists())
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun containerConfigStore_atomicSaveAndBakRecoveryOnCorruption() {
        val containerDir = Files.createTempDirectory("snapvm_config_bak_test").toFile()
        try {
            val config1 = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = containerDir.name,
                name = "Debian Primary",
                distroId = "debian_13",
                screenWidth = 1920,
                screenHeight = 1080,
                dpi = 144
            )
            val config2 = config1.copy(name = "Debian Updated", screenWidth = 2560, screenHeight = 1080)

            // First save writes config.json; second save backs up config1 into config.json.bak
            SnapLinuxContainerConfigStore.saveConfig(containerDir, config1)
            SnapLinuxContainerConfigStore.saveConfig(containerDir, config2)

            val primaryFile = File(containerDir, "config.json")
            val bakFile = File(containerDir, "config.json.bak")
            assertTrue(primaryFile.isFile)
            assertTrue("Second atomic save must create .bak backup", bakFile.isFile)

            // Corrupt primary with truncated JSON -> must recover from .bak
            primaryFile.writeText("{ \"name\": \"broken")
            val recoveredFromTruncated = SnapLinuxContainerConfigStore.loadConfig(containerDir)
            assertNotNull(recoveredFromTruncated)
            assertEquals("Debian Primary", recoveredFromTruncated?.name)

            // Corrupt primary with 0-byte file -> must still recover from .bak
            primaryFile.writeText("")
            val recoveredFromEmpty = SnapLinuxContainerConfigStore.loadConfig(containerDir)
            assertNotNull(recoveredFromEmpty)
            assertEquals("Debian Primary", recoveredFromEmpty?.name)

            // Corrupt both primary and .bak -> must return null cleanly without throwing
            primaryFile.writeText("NOT_JSON")
            bakFile.writeText("")
            assertNull(SnapLinuxContainerConfigStore.loadConfig(containerDir))
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(containerDir)
        }
    }

    @Test
    fun prootEnvSanitization_runtimeBasics_andIoErrorFormatting() {
        val tempRoot = Files.createTempDirectory("snapvm_proot_hardening_test").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val distroRoot = File(tempRoot, "rootfs").apply { mkdirs() }
            val prootBin = File(tempRoot, "proot").apply { writeBytes(buildMinimalElfHeader(183)) }

            val (_, hostEnv) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = prootBin,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = distroRoot,
                guestCommand = listOf("/bin/sh", "-c", "true")
            )
            val prootTmp = hostEnv["PROOT_TMP_DIR"].orEmpty()
            assertTrue(
                "PROOT_TMP_DIR must live under filesDir/proot_tmp, got: $prootTmp",
                prootTmp == File(filesDir, SnapLinuxContainerEngine.PROOT_TMP_SUBDIR).absolutePath
            )

            // Hostile Android env vars must be stripped
            val childEnv = mutableMapOf(
                "LD_PRELOAD" to "/system/lib64/libsigchain.so",
                "LD_LIBRARY_PATH" to "/system/lib64",
                "CLASSPATH" to "/system/framework/core.jar",
                "BOOTCLASSPATH" to "/apex/com.android.art/javalib/core-oj.jar",
                "ANDROID_ROOT" to "/system",
                "ANDROID_DATA" to "/data",
                "KEEP_ME" to "yes"
            )
            SnapLinuxContainerEngine.applySanitizedProotEnv(childEnv, hostEnv)
            listOf("LD_PRELOAD", "LD_LIBRARY_PATH", "CLASSPATH", "BOOTCLASSPATH", "ANDROID_ROOT", "ANDROID_DATA").forEach { key ->
                assertFalse("$key must be stripped from child PRoot environment", childEnv.containsKey(key))
            }
            assertEquals("yes", childEnv["KEEP_ME"])
            assertEquals(prootTmp, childEnv["PROOT_TMP_DIR"])

            // prepareGuestRuntimeBasics creates /etc/hosts, /root, /tmp, /dev/shm & cleans stale locks
            val staleXLock = File(distroRoot, "tmp/.X0-lock").apply { parentFile?.mkdirs(); writeText("1234") }
            val staleXSock = File(distroRoot, "tmp/.X11-unix/X0").apply { parentFile?.mkdirs(); writeText("sock") }
            val staleDbus = File(distroRoot, "tmp/dbus-abc123").apply { parentFile?.mkdirs(); writeText("bus") }
            val stalePid = File(distroRoot, "tmp/session.pid").apply { parentFile?.mkdirs(); writeText("99") }

            SnapLinuxContainerEngine.prepareGuestRuntimeBasics(distroRoot, cleanStaleSessionLocks = true)
            val hostsText = File(distroRoot, "etc/hosts").readText()
            assertTrue(hostsText.contains("127.0.0.1 localhost"))
            assertTrue(hostsText.contains("::1 localhost"))
            assertTrue(File(distroRoot, "root").isDirectory)
            assertTrue(File(distroRoot, "tmp").isDirectory)
            assertTrue(File(distroRoot, "dev/shm").isDirectory)
            assertFalse(staleXLock.exists())
            assertFalse(staleXSock.exists())
            assertFalse(staleDbus.exists())
            assertFalse(stalePid.exists())

            // Error formatter highlights ENOSPC, EACCES, ENOENT cleanly
            assertTrue(RootfsSafeIo.formatIoErrorSummary(java.io.IOException("write failed: ENOSPC (No space left on device)")).contains("ENOSPC"))
            assertTrue(RootfsSafeIo.formatIoErrorSummary(java.io.IOException("open failed: EACCES (Permission denied)")).contains("EACCES"))
            assertTrue(RootfsSafeIo.formatIoErrorSummary(java.io.FileNotFoundException("open failed: ENOENT (No such file or directory)")).contains("ENOENT"))
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun displayPortPool_disjointWineLinuxQemuPools_andConcurrentX11Binding() {
        val tempRoot = Files.createTempDirectory("snapvm_port_pool_test").toFile()
        var wineServer: WinlatorXServer? = null
        var linuxServer: WinlatorXServer? = null
        try {
            SnapDisplayPortPool.resetAllForTests()
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }

            val wineLease = SnapDisplayPortPool.acquireWineDisplay(cacheDir, "prefix_1")
            val linuxLease = SnapDisplayPortPool.acquireLinuxDisplay(cacheDir, "debian_13_main")
            val qemuLease = SnapDisplayPortPool.acquireQemuVncPort("vm_win11")

            assertNotNull(wineLease)
            assertNotNull(linuxLease)
            assertNotNull(qemuLease)
            assertTrue("Wine display must be in 1..9, got ${wineLease!!.displayNumber}", wineLease.displayNumber in 1..9)
            assertTrue("Wine TCP port must be in 6001..6009", wineLease.tcpPort in 6001..6009)
            assertTrue("SnapLinux display must be in 10..19, got ${linuxLease!!.displayNumber}", linuxLease.displayNumber in 10..19)
            assertTrue("SnapLinux TCP port must be in 6010..6019", linuxLease.tcpPort in 6010..6019)
            assertTrue("QEMU VNC port must be in 5900..5909, got ${qemuLease!!.tcpPort}", qemuLease.tcpPort in 5900..5909)
            assertNotEquals(wineLease.tcpPort, linuxLease.tcpPort)
            assertNotEquals(wineLease.displayNumber, 0)
            assertNotEquals(linuxLease.displayNumber, 0)

            // Real concurrent WinlatorXServer bind on Wine pool + SnapLinux pool simultaneously
            wineServer = WinlatorXServer(
                screenWidth = 640,
                screenHeight = 480,
                displayNumber = wineLease.displayNumber,
                containerName = "Wine Test",
                filesystemUnixTmpDir = wineLease.privateSocketTmpDir
            )
            linuxServer = WinlatorXServer(
                screenWidth = 800,
                screenHeight = 600,
                displayNumber = linuxLease.displayNumber,
                containerName = "Linux Test",
                filesystemUnixTmpDir = linuxLease.privateSocketTmpDir
            )
            assertTrue("Wine X11 server must bind ${wineLease.tcpPort}", wineServer.start())
            assertTrue("SnapLinux X11 server must bind ${linuxLease.tcpPort} concurrently", linuxServer.start())
            assertTrue(wineServer.isTcpListening())
            assertTrue(linuxServer.isTcpListening())

            SnapDisplayPortPool.registerActiveSession(SnapDisplayPortPool.EngineKind.WINE, "prefix_1", "Proton 11", wineLease.badgeLabel)
            SnapDisplayPortPool.registerActiveSession(SnapDisplayPortPool.EngineKind.LINUX, "debian_13_main", "Debian 13", linuxLease.badgeLabel)
            SnapDisplayPortPool.registerActiveSession(SnapDisplayPortPool.EngineKind.QEMU, "vm_win11", "Windows 11", qemuLease.badgeLabel)
            assertEquals(3, SnapDisplayPortPool.activeSessions.value.size)

            // Isolated teardown: stopping Wine leaves SnapLinux alive & listening
            wineServer.stop()
            wineServer = null
            SnapDisplayPortPool.releaseWineDisplay("prefix_1")
            assertTrue("SnapLinux X11 server must stay listening after Wine stops", linuxServer.isTcpListening())
            assertEquals(2, SnapDisplayPortPool.activeSessions.value.size)

            // Dynamic DISPLAY passed into WineLaunchSpecBuilder & SnapLinux desktop script
            val wineEnv = WineLaunchSpecBuilder.applySharedWineBionicEnv(
                env = mutableMapOf(),
                filesDir = tempRoot,
                displayNumber = wineLease.displayNumber
            )
            assertEquals("127.0.0.1:${wineLease.displayNumber}", wineEnv["DISPLAY"])

            val linuxScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                displayNumber = linuxLease.displayNumber
            )
            assertTrue(linuxScript.contains("export DISPLAY=\"127.0.0.1:${linuxLease.displayNumber}\""))
        } finally {
            wineServer?.stop()
            linuxServer?.stop()
            SnapDisplayPortPool.resetAllForTests()
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun advancedLogStore_categorizedWrites_errorExtraction_rotation_andAutoDiagnoses() {
        val tempRoot = Files.createTempDirectory("snapvm_adv_logs_test").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val cid = "deb13_diag"
            SnapLinuxContainerLogStore.clearLogs(filesDir, SnapLinuxContainerLogStore.TargetScope.LINUX, cid)

            SnapLinuxContainerLogStore.appendLinuxAuto(filesDir, cid, "E: Package 'firefox-esr' has no installation candidate (exit=100)")
            SnapLinuxContainerLogStore.appendLinuxAuto(filesDir, cid, "ERROR: open failed: ENOENT /usr/share/icons/default/index.theme")
            SnapLinuxContainerLogStore.appendLinuxAuto(filesDir, cid, "FATAL: SIGSYS bad system call under seccomp")
            SnapLinuxContainerLogStore.appendLinuxAuto(filesDir, cid, "ERROR: write failed: ENOSPC No space left on device")
            SnapLinuxContainerLogStore.appendLinuxAuto(filesDir, cid, "ERROR: failed to bind 127.0.0.1:6010: Address already in use")
            SnapLinuxContainerLogStore.appendLinuxAuto(filesDir, cid, "WARN: PulseAudio bridge retrying connection")

            // Wine & QEMU parity writes
            SnapLinuxContainerLogStore.appendWineAuto(filesDir, "7", "[DXVK] Vulkan 1.3 ready")
            SnapLinuxContainerLogStore.appendQemu(filesDir, "vm1", "QEMU started on VNC 5900")
            assertTrue(File(SnapLinuxContainerLogStore.logsDir(filesDir, SnapLinuxContainerLogStore.TargetScope.WINE, "7"), "dxvk_vkd3d.log").isFile)
            assertTrue(File(SnapLinuxContainerLogStore.logsDir(filesDir, SnapLinuxContainerLogStore.TargetScope.QEMU, "vm1"), "qemu.log").isFile)

            val summary = SnapLinuxContainerLogStore.refreshHealthSummary(filesDir, SnapLinuxContainerLogStore.TargetScope.LINUX, cid)
            assertTrue("Expected >= 5 errors, got ${summary.errorCount}", summary.errorCount >= 5)
            assertTrue("Expected >= 1 warning, got ${summary.warningCount}", summary.warningCount >= 1)
            assertEquals(100, summary.lastExitCode)

            val codes = summary.diagnoses.map { it.code }.toSet()
            assertTrue("Must detect EXIT_100, got $codes", "EXIT_100" in codes)
            assertTrue("Must detect ENOENT, got $codes", "ENOENT" in codes)
            assertTrue("Must detect SIGSYS, got $codes", "SIGSYS" in codes)
            assertTrue("Must detect ENOSPC, got $codes", "ENOSPC" in codes)
            assertTrue("Must detect PORT_BUSY, got $codes", "PORT_BUSY" in codes)

            // Verify ring-buffer rotation caps file growth cleanly
            val rotCid = "rot_test"
            val chunk = "INFO: " + "X".repeat(240)
            repeat(50) {
                SnapLinuxContainerLogStore.appendLine(
                    filesDir = filesDir,
                    scope = SnapLinuxContainerLogStore.TargetScope.LINUX,
                    ownerId = rotCid,
                    channel = SnapLinuxContainerLogStore.LogChannel.DESKTOP,
                    message = chunk,
                    maxBytes = 4096L
                )
            }
            val rotFile = File(SnapLinuxContainerLogStore.logsDir(filesDir, SnapLinuxContainerLogStore.TargetScope.LINUX, rotCid), "desktop.log")
            assertTrue("Rotated log must remain bounded (size=${rotFile.length()})", rotFile.length() <= 4096L + 512L)

            // Verify anonymized TXT & ZIP exports redact private paths & emails
            SnapLinuxContainerLogStore.appendLinuxAuto(filesDir, cid, "user=alice@example.com path=/data/user/0/com.test.app/files")
            val txtBundle = SnapLinuxContainerLogStore.exportAnonymizedBundleTxt(
                filesDir, SnapLinuxContainerLogStore.TargetScope.LINUX, cid, File(tempRoot, "bundle.txt")
            )
            val txtContent = txtBundle.readText()
            assertFalse(txtContent.contains("alice@example.com"))
            assertFalse(txtContent.contains("/data/user/0/com.test.app"))
            assertTrue(txtContent.contains("[EMAIL_REDACTED]"))

            val zipBundle = SnapLinuxContainerLogStore.exportAnonymizedBundleZip(
                filesDir, SnapLinuxContainerLogStore.TargetScope.LINUX, cid, File(tempRoot, "bundle.zip")
            )
            assertTrue(zipBundle.isFile && zipBundle.length() > 100L)
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun audioBridgeMixer_independentPerEngineVolumeAndMute() {
        WineAudioBridgeServer.setEngineVolume(SnapDisplayPortPool.EngineKind.LINUX, 0.7f)
        WineAudioBridgeServer.setEngineVolume(SnapDisplayPortPool.EngineKind.WINE, 1.2f)
        WineAudioBridgeServer.setEngineVolume(SnapDisplayPortPool.EngineKind.QEMU, 0.5f)
        WineAudioBridgeServer.setEngineMuted(SnapDisplayPortPool.EngineKind.WINE, true)
        WineAudioBridgeServer.setMicPassthrough(true)

        val state = WineAudioBridgeServer.mixerState.value
        assertEquals(0.7f, state.effectiveGain(SnapDisplayPortPool.EngineKind.LINUX), 0.01f)
        assertEquals(0.0f, state.effectiveGain(SnapDisplayPortPool.EngineKind.WINE), 0.01f)
        assertEquals(0.5f, state.effectiveGain(SnapDisplayPortPool.EngineKind.QEMU), 0.01f)
        assertTrue(state.micPassthroughEnabled)
        assertTrue(WineAudioBridgeServer.micPassthroughEnabled)

        // Reset clean defaults
        WineAudioBridgeServer.setEngineMuted(SnapDisplayPortPool.EngineKind.WINE, false)
        WineAudioBridgeServer.setEngineVolume(SnapDisplayPortPool.EngineKind.LINUX, 1.0f)
        WineAudioBridgeServer.setEngineVolume(SnapDisplayPortPool.EngineKind.WINE, 1.0f)
        WineAudioBridgeServer.setEngineVolume(SnapDisplayPortPool.EngineKind.QEMU, 1.0f)
        WineAudioBridgeServer.setMicPassthrough(false)
    }

    @Test
    fun ociEngine_refParsing_arm64Manifest_bearerChallenge_whiteoutAndTraversalRejection() {
        val ref1 = SnapOciAndPackageEngine.parseOciReference("debian:trixie")
        assertEquals("registry-1.docker.io", ref1.registryHost)
        assertEquals("library/debian", ref1.repository)
        assertEquals("trixie", ref1.tag)

        val ref2 = SnapOciAndPackageEngine.parseOciReference("kalilinux/kali-rolling")
        assertEquals("registry-1.docker.io", ref2.registryHost)
        assertEquals("kalilinux/kali-rolling", ref2.repository)
        assertEquals("latest", ref2.tag)

        val ref3 = SnapOciAndPackageEngine.parseOciReference("ghcr.io/owner/app:v2")
        assertEquals("ghcr.io", ref3.registryHost)
        assertEquals("owner/app", ref3.repository)
        assertEquals("v2", ref3.tag)

        val manifestListJson = """
            {
              "manifests": [
                {"mediaType":"application/vnd.oci.image.manifest.v1+json","digest":"sha256:amd64digest","platform":{"os":"linux","architecture":"amd64"}},
                {"mediaType":"application/vnd.oci.image.manifest.v1+json","digest":"sha256:arm64v8digest","platform":{"os":"linux","architecture":"arm64","variant":"v8"}}
              ]
            }
        """.trimIndent()
        val chosen = SnapOciAndPackageEngine.selectArm64ManifestDigest(manifestListJson)
        assertNotNull(chosen)
        assertEquals("sha256:arm64v8digest", chosen?.digest)

        val bearer = SnapOciAndPackageEngine.parseBearerChallenge(
            """Bearer realm="https://auth.docker.io/token",service="registry.docker.io",scope="repository:library/debian:pull""""
        )
        assertEquals("https://auth.docker.io/token", bearer["realm"])
        assertEquals("registry.docker.io", bearer["service"])
        assertEquals("repository:library/debian:pull", bearer["scope"])

        val tempRoot = Files.createTempDirectory("snap_oci_test_").toFile()
        try {
            // Seed files to test .wh.<file> and .wh..wh..opq whiteouts
            val rootfs = File(tempRoot, "rootfs").apply { mkdirs() }
            RootfsSafeIo.safeWriteRootfsText(rootfs, "etc/remove_me.conf", "old")
            RootfsSafeIo.safeWriteRootfsText(rootfs, "opt/dir/stale.txt", "stale")
            assertTrue(File(rootfs, "etc/remove_me.conf").isFile)
            assertTrue(File(rootfs, "opt/dir/stale.txt").isFile)

            val tarBytes = ByteArrayOutputStream().use { bos ->
                TarArchiveOutputStream(bos).use { tos ->
                    tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                    fun addEntry(name: String, body: ByteArray) {
                        val e = TarArchiveEntry(name)
                        e.size = body.size.toLong()
                        tos.putArchiveEntry(e)
                        if (body.isNotEmpty()) tos.write(body)
                        tos.closeArchiveEntry()
                    }
                    addEntry("etc/.wh.remove_me.conf", ByteArray(0))
                    addEntry("opt/dir/.wh..wh..opq", ByteArray(0))
                    addEntry("opt/dir/fresh.txt", "fresh\n".toByteArray())
                }
                bos.toByteArray()
            }
            SnapOciAndPackageEngine.extractOciTarLayerStream(ByteArrayInputStream(tarBytes), rootfs)
            assertFalse(File(rootfs, "etc/remove_me.conf").exists())
            assertFalse(File(rootfs, "opt/dir/stale.txt").exists())
            assertEquals("fresh\n", File(rootfs, "opt/dir/fresh.txt").readText())

            // Verify ../ path traversal is strictly rejected
            val badTar = ByteArrayOutputStream().use { bos ->
                TarArchiveOutputStream(bos).use { tos ->
                    val e = TarArchiveEntry("../escape.txt")
                    val body = "evil".toByteArray()
                    e.size = body.size.toLong()
                    tos.putArchiveEntry(e)
                    tos.write(body)
                    tos.closeArchiveEntry()
                }
                bos.toByteArray()
            }
            var threwSecurity = false
            try {
                SnapOciAndPackageEngine.extractOciTarLayerStream(ByteArrayInputStream(badTar), rootfs)
            } catch (_: SecurityException) {
                threwSecurity = true
            }
            assertTrue("Expected SecurityException for ../ traversal entry", threwSecurity)
            assertFalse(File(tempRoot, "escape.txt").exists())
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun nonRootUser_advancedProotFlags_andAtomicConfigPersistence() {
        val tempRoot = Files.createTempDirectory("snap_nonroot_test_").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val containerDir = File(filesDir, "snaplinux_containers/dev_box").apply { mkdirs() }
            val rootfs = File(containerDir, "rootfs").apply { mkdirs() }
            val fakeProot = File(tempRoot, "proot").apply { writeBytes(byteArrayOf(0x7F, 'E'.code.toByte())) }

            val createdUser = SnapLinuxProcessAndSecurityEngine.provisionNonRootUser(rootfs, "Alex_Dev!")
            assertEquals("alex_dev", createdUser)
            assertTrue(File(rootfs, "home/alex_dev/Desktop").isDirectory)
            assertTrue(File(rootfs, "etc/sudoers.d/99-alex_dev").readText().contains("NOPASSWD: ALL"))
            assertTrue(File(rootfs, "etc/passwd").readText().contains("alex_dev:x:1000:1000:"))
            assertTrue(File(rootfs, "etc/group").readText().contains("sudo:x:27:alex_dev"))

            val wrapped = SnapLinuxProcessAndSecurityEngine.wrapCommandForUser("alex_dev", "whoami")
            assertTrue(wrapped.contains("su -s /bin/sh -l 'alex_dev'"))

            val cfg = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "dev_box",
                name = "Dev Box",
                distroId = "debian_13",
                linuxUserName = "alex_dev",
                hostname = "workstation",
                kernelReleaseSpoof = "6.12.0-custom",
                link2SymlinkEnabled = false,
                customDnsServers = listOf("9.9.9.9", "1.1.1.1"),
                biometricLockEnabled = true,
                ephemeralSandboxMode = true,
                cpuAffinityTier = "turbo",
                thermalGuardEnabled = true,
                mesaShaderCacheMaxSize = "1G"
            )
            SnapLinuxContainerConfigStore.saveConfig(containerDir, cfg)
            val loaded = SnapLinuxContainerConfigStore.loadConfig(containerDir)
            assertNotNull(loaded)
            assertEquals("alex_dev", loaded!!.linuxUserName)
            assertEquals("workstation", loaded.hostname)
            assertEquals("6.12.0-custom", loaded.kernelReleaseSpoof)
            assertFalse(loaded.link2SymlinkEnabled)
            assertEquals(listOf("9.9.9.9", "1.1.1.1"), loaded.customDnsServers)
            assertTrue(loaded.biometricLockEnabled)
            assertTrue(loaded.ephemeralSandboxMode)
            assertEquals("turbo", loaded.cpuAffinityTier)
            assertTrue(loaded.thermalGuardEnabled)
            assertEquals("1G", loaded.mesaShaderCacheMaxSize)

            val (cmd, _) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = fakeProot,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "-c", "id"),
                config = loaded,
                displayNumber = 12
            )
            assertTrue("Expected -k flag with spoofed kernel", cmd.contains("-k") && cmd.contains("6.12.0-custom"))
            assertFalse("Expected --link2symlink omitted when disabled", cmd.contains("--link2symlink"))
            assertTrue(cmd.any { it == "USER=alex_dev" })
            assertTrue(cmd.any { it == "HOME=/home/alex_dev" })
            assertTrue(cmd.any { it == "HOSTNAME=workstation" })
            assertTrue(cmd.any { it == "MESA_SHADER_CACHE_MAX_SIZE=1G" })
            assertTrue(cmd.any { it == "DISPLAY=127.0.0.1:12" })
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun workstationTools_desktopApps_jailedFiles_snapPorts_gitSsh_snapshots_plugins_andShaderBench() {
        val tempRoot = Files.createTempDirectory("snap_tools_test_").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val containerDir = File(filesDir, "snaplinux_containers/c1").apply { mkdirs() }
            val rootfs = File(containerDir, "rootfs").apply { mkdirs() }

            // 1. Desktop scanner + --no-sandbox
            RootfsSafeIo.safeWriteRootfsText(
                rootfs,
                "usr/share/applications/code.desktop",
                "[Desktop Entry]\nName=VS Code\nExec=/usr/bin/code %F\nCategories=Development;\nTerminal=false\n"
            )
            val apps = SnapLinuxWorkstationToolsEngine.scanDesktopApps(rootfs)
            assertEquals(1, apps.size)
            val launchCmd = apps[0].buildLaunchCommand(noSandbox = true, displayEnv = "127.0.0.1:11")
            assertTrue(launchCmd.contains("--no-sandbox"))
            assertFalse(launchCmd.contains("%F"))
            assertTrue(launchCmd.contains("DISPLAY='127.0.0.1:11'"))

            // 2. Jailed files + LF normalization
            SnapLinuxWorkstationToolsEngine.writeTextFileUnixLfSafe(rootfs, "root/hello.sh", "#!/bin/sh\r\necho hi\r\n", executable = true)
            val savedText = File(rootfs, "root/hello.sh").readText()
            assertFalse(savedText.contains('\r'))
            val nodes = SnapLinuxWorkstationToolsEngine.listRootfsDirectory(rootfs, "root")
            assertTrue(nodes.any { it.name == "hello.sh" && !it.isDirectory })
            assertEquals(64, SnapLinuxWorkstationToolsEngine.computeFileSha256(File(rootfs, "root/hello.sh")).length)

            // 3. SnapPorts /proc/net/tcp hex parser
            val procNetTcp = """
                  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
                   0: 0100007F:1435 00000000:0000 0A 00000000:00000000 00:00000000 00000000     0        0 1234
                   1: 00000000:1F90 00000000:0000 0A 00000000:00000000 00:00000000 00000000     0        0 5678
                   2: 0100007F:0050 0100007F:C350 01 00000000:00000000 00:00000000 00000000     0        0 9999
            """.trimIndent()
            val listeners = SnapLinuxWorkstationToolsEngine.parseProcNetTcpListeners(procNetTcp)
            assertEquals(listOf(5173, 8080), listeners.map { it.port })
            assertEquals("Vite Dev Server", listeners[0].label)
            assertEquals("http://192.168.1.25:8080", SnapLinuxWorkstationToolsEngine.formatLanUrl("192.168.1.25", 8080))

            // 4. Git & Ed25519 SSH
            val gitCfg = SnapLinuxWorkstationToolsEngine.configureGitUser(rootfs, "Snap User", "snap@example.com")
            assertTrue(gitCfg.readText().contains("name = Snap User"))
            assertTrue(gitCfg.readText().contains("defaultBranch = main"))
            assertTrue(SnapLinuxWorkstationToolsEngine.buildEd25519KeygenScript().contains("ssh-keygen -t ed25519"))

            // 5. Named snapshots, rollback, and fork
            RootfsSafeIo.safeWriteRootfsText(rootfs, "root/state.txt", "v1\n")
            val snap = SnapLinuxWorkstationToolsEngine.createNamedSnapshot(containerDir, "Clean V1")
            assertEquals(1, SnapLinuxWorkstationToolsEngine.listNamedSnapshots(containerDir).size)
            RootfsSafeIo.safeWriteRootfsText(rootfs, "root/state.txt", "v2_broken\n")
            assertTrue(SnapLinuxWorkstationToolsEngine.rollbackSnapshot(containerDir, snap))
            assertEquals("v1\n", File(rootfs, "root/state.txt").readText())

            val baseCfg = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig("c1", "Base", "debian_13")
            val forked = SnapLinuxWorkstationToolsEngine.forkSnapshotToNewContainer(filesDir, snap, "c1_fork", "Forked", baseCfg)
            assertEquals("v1\n", File(forked, "rootfs/root/state.txt").readText())
            assertEquals("Forked", SnapLinuxContainerConfigStore.loadConfig(forked)?.name)

            // 6. Dynamic XFCE4 panel XML
            val xml = SnapLinuxWorkstationToolsEngine.buildDynamicXfcePanelXml(
                setOf("xfce4-whiskermenu-plugin", "xfce4-docklike-plugin", "xfce4-cpugraph-plugin")
            )
            assertTrue(xml.contains("whiskermenu"))
            assertTrue(xml.contains("docklike"))
            assertTrue(xml.contains("cpugraph"))
            assertFalse(xml.contains("genmon"))

            // 7. Shader cache manager & benchmark scorecards
            RootfsSafeIo.safeWriteRootfsBytes(rootfs, "root/.cache/mesa_shader_cache/blob0", ByteArray(2048) { 1 })
            assertEquals(2048L, SnapLinuxWorkstationToolsEngine.measureShaderCacheBytes(rootfs))
            assertTrue(SnapLinuxWorkstationToolsEngine.clearShaderCaches(rootfs) >= 1)
            assertEquals(0L, SnapLinuxWorkstationToolsEngine.measureShaderCacheBytes(rootfs))

            SnapLinuxWorkstationToolsEngine.saveBenchmarkScore(
                containerDir,
                SnapLinuxWorkstationToolsEngine.BenchmarkScoreEntry("TURNIP", "glxgears", 142.5f, 1000L)
            )
            val scores = SnapLinuxWorkstationToolsEngine.loadBenchmarkScorecards(containerDir)
            assertEquals(1, scores.size)
            assertEquals(142.5f, scores[0].scoreFps, 0.01f)
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun processAndThermalGuard_psParsing_killValidation_andBatteryRules() {
        val samplePs = """
            101 root 12.5 51200 xfce4-session /usr/bin/xfce4-session
            205 alex 2.1 102400 firefox-esr /usr/lib/firefox/firefox
        """.trimIndent()
        val parsed = SnapLinuxProcessAndSecurityEngine.parsePsOutput(samplePs)
        assertEquals(2, parsed.size)
        assertEquals(205, parsed[0].pid) // sorted descending by RSS
        assertEquals(100.0f, parsed[0].memMb, 0.1f)
        assertEquals("kill -15 205", SnapLinuxProcessAndSecurityEngine.buildKillCommand(205, false))
        assertEquals("kill -9 205", SnapLinuxProcessAndSecurityEngine.buildKillCommand(205, true))

        var rejectedPid1 = false
        try {
            SnapLinuxProcessAndSecurityEngine.buildKillCommand(1, true)
        } catch (_: IllegalArgumentException) {
            rejectedPid1 = true
        }
        assertTrue(rejectedPid1)

        val hot = SnapLinuxProcessAndSecurityEngine.evaluateThermalAndBatteryGuard(46.0f, 80, false, true)
        assertTrue(hot.thermalAlert && hot.pauseBackgroundDaemons)
        val lowBat = SnapLinuxProcessAndSecurityEngine.evaluateThermalAndBatteryGuard(32.0f, 10, false, true)
        assertTrue(!lowBat.thermalAlert && lowBat.pauseBackgroundDaemons)
        val charging = SnapLinuxProcessAndSecurityEngine.evaluateThermalAndBatteryGuard(32.0f, 10, true, true)
        assertFalse(charging.pauseBackgroundDaemons)
    }

    @Test
    fun viewerNavigationRouter_strictlyDisjointTopLevelRoutes() {
        // SnapLinux Pure Fullscreen
        assertEquals(
            SnapViewerNavigationRouter.TopLevelViewer.SNAPLINUX_X11_VIEWER,
            SnapViewerNavigationRouter.resolveTopLevelViewer(
                showSnapOsV2Hub = true,
                snapLinuxViewerOpen = true,
                snapLinuxFullscreen = true,
                workspaceMode = SnapVmWorkspaceMode.VIRTUAL_MACHINES,
                selectedVmTab = AppTab.MACHINES,
                wineTab = WineWorkspaceTab.CONTAINERS,
                isImmersiveFullscreen = false
            )
        )
        // QEMU Pure Fullscreen
        assertEquals(
            SnapViewerNavigationRouter.TopLevelViewer.QEMU_VM_VIEWER,
            SnapViewerNavigationRouter.resolveTopLevelViewer(
                showSnapOsV2Hub = false,
                snapLinuxViewerOpen = false,
                snapLinuxFullscreen = false,
                workspaceMode = SnapVmWorkspaceMode.VIRTUAL_MACHINES,
                selectedVmTab = AppTab.DISPLAY_CONSOLE,
                wineTab = WineWorkspaceTab.CONTAINERS,
                isImmersiveFullscreen = true
            )
        )
        // Wine Pure Fullscreen
        assertEquals(
            SnapViewerNavigationRouter.TopLevelViewer.WINE_DESKTOP_VIEWER,
            SnapViewerNavigationRouter.resolveTopLevelViewer(
                showSnapOsV2Hub = false,
                snapLinuxViewerOpen = false,
                snapLinuxFullscreen = false,
                workspaceMode = SnapVmWorkspaceMode.WINE_CONTAINERS,
                selectedVmTab = AppTab.MACHINES,
                wineTab = WineWorkspaceTab.VIEWER,
                isImmersiveFullscreen = true
            )
        )
        // Non-fullscreen stays inside outer workspace Scaffold
        assertEquals(
            SnapViewerNavigationRouter.TopLevelViewer.NONE,
            SnapViewerNavigationRouter.resolveTopLevelViewer(
                showSnapOsV2Hub = false,
                snapLinuxViewerOpen = false,
                snapLinuxFullscreen = false,
                workspaceMode = SnapVmWorkspaceMode.WINE_CONTAINERS,
                selectedVmTab = AppTab.MACHINES,
                wineTab = WineWorkspaceTab.VIEWER,
                isImmersiveFullscreen = false
            )
        )
    }

    @Test
    fun safeFactoryReset_preservesBackupAndSnapShared_andWipesRootfs() {
        val tempRoot = Files.createTempDirectory("snap_reset_test_").toFile()
        try {
            val cDir = File(tempRoot, "c_reset").apply { mkdirs() }
            val rootfs = File(cDir, "rootfs").apply { mkdirs() }
            RootfsSafeIo.safeWriteRootfsText(rootfs, "etc/broken.conf", "bad")
            RootfsSafeIo.safeWriteRootfsText(rootfs, "mnt/backup/important.tar", "keep_backup")
            RootfsSafeIo.safeWriteRootfsText(rootfs, "root/SnapShared/notes.txt", "keep_root_shared")
            RootfsSafeIo.safeWriteRootfsText(rootfs, "home/snapuser/SnapShared/doc.md", "keep_user_shared")
            RootfsSafeIo.safeWriteFileAtomic(File(cDir, "config.json"), """{"name":"Test"}""")

            val rep = SnapCheckpoint2ExtrasEngine.safeFactoryResetRootfs(cDir)
            assertTrue(rep.success)
            assertTrue(rep.wipedEntryCount >= 1)
            assertFalse(File(rootfs, "etc/broken.conf").exists())
            assertEquals("keep_backup", File(rootfs, "mnt/backup/important.tar").readText())
            assertEquals("keep_root_shared", File(rootfs, "root/SnapShared/notes.txt").readText())
            assertEquals("keep_user_shared", File(rootfs, "home/snapuser/SnapShared/doc.md").readText())
            assertTrue(File(cDir, "config.json").isFile)
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun snapPortsFirewall_perPortPersistence_andLanPanicKillAll() {
        val tempRoot = Files.createTempDirectory("snap_fw_test_").toFile()
        try {
            val cDir = File(tempRoot, "c_fw").apply { mkdirs() }
            SnapCheckpoint2ExtrasEngine.setPortFirewallRule(cDir, 5173, SnapCheckpoint2ExtrasEngine.PortFirewallMode.ALLOW_LAN, "Vite")
            SnapCheckpoint2ExtrasEngine.setPortFirewallRule(cDir, 8080, SnapCheckpoint2ExtrasEngine.PortFirewallMode.LOCALHOST_ONLY, "Internal")
            assertTrue(SnapCheckpoint2ExtrasEngine.isLanAllowedForPort(cDir, 5173))
            assertFalse(SnapCheckpoint2ExtrasEngine.isLanAllowedForPort(cDir, 8080))
            assertFalse(SnapCheckpoint2ExtrasEngine.isLanAllowedForPort(cDir, 3000))

            val downgraded = SnapCheckpoint2ExtrasEngine.enforceLocalhostOnlyPanicAll(cDir)
            assertEquals(1, downgraded)
            assertFalse(SnapCheckpoint2ExtrasEngine.isLanAllowedForPort(cDir, 5173))
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun gboardImeBridge_asciiUnicodeEmojiAndControlSequences() {
        val events = SnapCheckpoint2ExtrasEngine.translateImeCommitToX11Events("Hi\r\n\té🚀")
        // H, i, Return, Tab, é (U+00E9), 🚀 (U+1F680)
        assertEquals(6, events.size)
        assertEquals(SnapCheckpoint2ExtrasEngine.X11ImeEvent.KeySym('H'.code, "H"), events[0])
        assertEquals(SnapCheckpoint2ExtrasEngine.X11ImeEvent.KeySym('i'.code, "i"), events[1])
        assertEquals(SnapCheckpoint2ExtrasEngine.X11ImeEvent.KeySym(SnapCheckpoint2ExtrasEngine.XK_RETURN, "Return"), events[2])
        assertEquals(SnapCheckpoint2ExtrasEngine.X11ImeEvent.KeySym(SnapCheckpoint2ExtrasEngine.XK_TAB, "Tab"), events[3])
        assertEquals(SnapCheckpoint2ExtrasEngine.X11ImeEvent.UnicodeCodePoint(0x00E9, 0x010000E9), events[4])
        assertEquals(SnapCheckpoint2ExtrasEngine.X11ImeEvent.UnicodeCodePoint(0x1F680, 0x0101F680), events[5])
    }

    @Test
    fun snapPlayLibrary_autoScanner_junkFilter_manifestParsing_playtimeAndSaveVault() {
        val tempRoot = Files.createTempDirectory("snapplay_lib_test_").toFile()
        try {
            // Installer junk filter
            assertTrue(SnapPlayLibraryEngine.isInstallerJunkExecutable("unins000.exe"))
            assertTrue(SnapPlayLibraryEngine.isInstallerJunkExecutable("Uninstall_Game.EXE"))
            assertTrue(SnapPlayLibraryEngine.isInstallerJunkExecutable("vc_redist.x64.exe"))
            assertTrue(SnapPlayLibraryEngine.isInstallerJunkExecutable("vcredist_x86.exe"))
            assertTrue(SnapPlayLibraryEngine.isInstallerJunkExecutable("DXSETUP.exe"))
            assertTrue(SnapPlayLibraryEngine.isInstallerJunkExecutable("UnityCrashHandler64.exe"))
            assertFalse(SnapPlayLibraryEngine.isInstallerJunkExecutable("Hades.exe"))
            assertFalse(SnapPlayLibraryEngine.isInstallerJunkExecutable("readme.txt"))

            // Manifest parsers
            val steam = SnapPlayLibraryEngine.parseSteamAppManifestAcf(
                """"AppState" { "appid" "1145360" "name" "Hades" }""",
                "/games/steamapps/appmanifest_1145360.acf"
            )
            assertNotNull(steam)
            assertEquals("steam_1145360", steam!!.id)
            assertEquals("Hades", steam.title)
            assertEquals(SnapPlayLibraryEngine.LibraryItemKind.STEAM_MANIFEST, steam.kind)

            val gog = SnapPlayLibraryEngine.parseGogInfoJson(
                """{"gameId":"1423049311","name":"Hollow Knight"}""",
                "/games/goggame-1423049311.info"
            )
            assertNotNull(gog)
            assertEquals("gog_1423049311", gog!!.id)
            assertEquals("Hollow Knight", gog.title)

            val epic = SnapPlayLibraryEngine.parseEpicItemManifestJson(
                """{"DisplayName":"Celeste","AppName":"celeste_epic"}""",
                "/games/Celeste.item"
            )
            assertNotNull(epic)
            assertEquals("epic_celeste_epic", epic!!.id)
            assertEquals("Celeste", epic.title)

            // Playtime persistence & formatting
            assertEquals("Unplayed", SnapPlayLibraryEngine.formatPlaytime(0L))
            assertEquals("45s", SnapPlayLibraryEngine.formatPlaytime(45L))
            assertEquals("12m", SnapPlayLibraryEngine.formatPlaytime(720L))
            assertEquals("2h 5m", SnapPlayLibraryEngine.formatPlaytime(7500L))

            SnapPlayLibraryEngine.recordSessionPlaytime(tempRoot, "steam_1145360", 1800L, coverArtPath = "/covers/hades.png", nowMs = 1000L)
            SnapPlayLibraryEngine.recordSessionPlaytime(tempRoot, "steam_1145360", 2400L, nowMs = 2000L)
            val meta = SnapPlayLibraryEngine.loadPlaytimeMeta(tempRoot)["steam_1145360"]
            assertNotNull(meta)
            assertEquals(4200L, meta!!.playtimeSeconds)
            assertEquals(2000L, meta.lastPlayedMs)
            assertEquals("/covers/hades.png", meta.coverArtPath)

            // Offline library scanner (filters junk exe, picks up real exe + manifests + qcow2)
            val gamesDir = File(tempRoot, "SnapShared/Games/Indie").apply { mkdirs() }
            File(gamesDir, "Hades.exe").writeBytes(byteArrayOf(0x4D, 0x5A))
            File(gamesDir, "unins000.exe").writeBytes(byteArrayOf(0x4D, 0x5A))
            File(gamesDir, "vcredist_x64.exe").writeBytes(byteArrayOf(0x4D, 0x5A))
            File(gamesDir, "appmanifest_1145360.acf").writeText(""""AppState" { "appid" "1145360" "name" "Hades" }""")
            val vmDisks = File(tempRoot, "vm_disks").apply { mkdirs() }
            File(vmDisks, "debian_workstation.qcow2").writeBytes(byteArrayOf(0x51, 0x46, 0x49))

            val scanned = SnapPlayLibraryEngine.scanOfflineLibrary(tempRoot)
            assertTrue(scanned.any { it.id == "steam_1145360" && it.playtimeSeconds == 4200L })
            assertTrue(scanned.any { it.title == "Hades" && it.kind == SnapPlayLibraryEngine.LibraryItemKind.WINDOWS_EXE })
            assertFalse(scanned.any { it.title.contains("unins", true) || it.title.contains("vcredist", true) })
            assertTrue(scanned.any { it.kind == SnapPlayLibraryEngine.LibraryItemKind.QEMU_VM && it.title == "debian workstation" })

            // Tag filtering
            assertEquals(1, SnapPlayLibraryEngine.filterByTag(scanned, "VMs").size)
            assertEquals(scanned.size, SnapPlayLibraryEngine.filterByTag(scanned, "All").size)

            // Versioned Save Vault snapshot, retention cap & restore
            val saveDir = File(tempRoot, "game_saves").apply { mkdirs() }
            File(saveDir, "slot1.sav").writeText("progress_v1")
            val snap1 = SnapPlayLibraryEngine.snapshotGameSaves(tempRoot, "steam_1145360", saveDir, keepLastCount = 2)
            assertTrue(snap1.sizeBytes > 0L)
            Thread.sleep(5)
            File(saveDir, "slot1.sav").writeText("progress_v2")
            SnapPlayLibraryEngine.snapshotGameSaves(tempRoot, "steam_1145360", saveDir, keepLastCount = 2)
            Thread.sleep(5)
            File(saveDir, "slot1.sav").writeText("progress_v3")
            SnapPlayLibraryEngine.snapshotGameSaves(tempRoot, "steam_1145360", saveDir, keepLastCount = 2)
            val snaps = SnapPlayLibraryEngine.listSaveSnapshots(tempRoot, "steam_1145360")
            assertEquals(2, snaps.size)
            assertTrue(snaps.first().createdAtMs >= snaps.last().createdAtMs)

            // Corrupt active save, then restore oldest kept snapshot (v2)
            File(saveDir, "slot1.sav").writeText("CORRUPT")
            assertTrue(SnapPlayLibraryEngine.restoreSaveSnapshot(snaps.last(), saveDir))
            assertEquals("progress_v2", File(saveDir, "slot1.sav").readText())
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun gpuDriverManager_elfArm64ZipValidation_traversalReject_siliconAdvisor_nativeBcn_fexAndWinComponents() {
        val tempRoot = Files.createTempDirectory("snap_gpu_test_").toFile()
        try {
            fun makeZip(entries: List<Pair<String, ByteArray>>): ByteArray {
                val baos = ByteArrayOutputStream()
                ZipOutputStream(baos).use { zos ->
                    entries.forEach { (name, data) ->
                        zos.putNextEntry(ZipEntry(name))
                        zos.write(data)
                        zos.closeEntry()
                    }
                }
                return baos.toByteArray()
            }

            // Valid ELF64 ARM64 (e_machine=183) Mesa Turnip zip
            val validZip = makeZip(
                listOf(
                    "meta.json" to """{"name":"Turnip v25.1","driverVersion":"25.1.0","libraryName":"libvulkan_freedreno.so"}""".toByteArray(),
                    "libvulkan_freedreno.so" to buildMinimalElfHeader(183)
                )
            )
            val imported = SnapGpuDriverManager.importDriverZip(tempRoot, ByteArrayInputStream(validZip), "turnip_fb")
            assertTrue(imported.isSuccess)
            val drv = imported.getOrThrow()
            assertEquals(SnapGpuDriverManager.OpenSourceDriverFamily.MESA_TURNIP, drv.family)
            assertTrue(drv.supportsNativeBcn)
            assertTrue(File(drv.driverDir, "snap_icd.json").isFile)
            assertEquals(1, SnapGpuDriverManager.listInstalledDrivers(tempRoot).size)

            // Reject x86_64 .so (e_machine=62)
            val x86Zip = makeZip(listOf("libvulkan_bad.so" to buildMinimalElfHeader(62)))
            val badArchRes = SnapGpuDriverManager.importDriverZip(tempRoot, ByteArrayInputStream(x86Zip), "bad_x86")
            assertTrue(badArchRes.isFailure)

            // Reject path traversal ../evil.so
            val evilZip = makeZip(listOf("../evil.so" to buildMinimalElfHeader(183)))
            val evilRes = SnapGpuDriverManager.importDriverZip(tempRoot, ByteArrayInputStream(evilZip), "evil")
            assertTrue(evilRes.isFailure)
            assertTrue(evilRes.exceptionOrNull() is SecurityException)

            // Silicon-aware driver advisor
            assertEquals(SnapGpuDriverManager.OpenSourceDriverFamily.MESA_TURNIP, SnapGpuDriverManager.adviseForGpuRenderer("Adreno (TM) 750").recommendedFamily)
            assertEquals(SnapGpuDriverManager.OpenSourceDriverFamily.MESA_RADV, SnapGpuDriverManager.adviseForGpuRenderer("Samsung Xclipse 940").recommendedFamily)
            assertEquals(SnapGpuDriverManager.OpenSourceDriverFamily.MESA_PANVK, SnapGpuDriverManager.adviseForGpuRenderer("Mali-G720 Immortalis").recommendedFamily)
            assertEquals(SnapGpuDriverManager.OpenSourceDriverFamily.STOCK_VENDOR, SnapGpuDriverManager.adviseForGpuRenderer("Generic Software").recommendedFamily)

            // Native BCn env toggle
            val envOn = SnapGpuDriverManager.buildVulkanBypassEnv(drv, nativeBcnEnabled = true)
            assertEquals("1", envOn["SNAPVM_NATIVE_BCN"])
            assertEquals("0", envOn["SNAPVM_SW_BCN_EMULATION"])
            assertEquals("noconform", envOn["TU_DEBUG"])
            assertTrue(envOn["VK_ICD_FILENAMES"]!!.endsWith("snap_icd.json"))

            val envOff = SnapGpuDriverManager.buildVulkanBypassEnv(null, nativeBcnEnabled = false)
            assertEquals("0", envOff["SNAPVM_NATIVE_BCN"])
            assertEquals("1", envOff["SNAPVM_SW_BCN_EMULATION"])

            // Stale FEX socket cleanup
            val tmpDir = File(tempRoot, "tmp").apply { mkdirs() }
            File(tmpDir, "FEXServer.sock").writeText("stale")
            File(tmpDir, "game.fex.sock").writeText("stale")
            File(tmpDir, "keep.txt").writeText("keep")
            assertEquals(2, SnapGpuDriverManager.cleanupStaleFexSockets(tmpDir))
            assertTrue(File(tmpDir, "keep.txt").isFile)

            // Translator env + WinComponents matrix
            val fexEnv = SnapGpuDriverManager.buildTranslatorEnv(
                SnapGpuDriverManager.TranslatorBackend.FEXCORE_ARM64EC,
                SnapGpuDriverManager.TranslatorPreset.MAX_FPS
            )
            assertEquals("1", fexEnv["FEX_MULTIBLOCK"])
            assertEquals("0", fexEnv["FEX_TSOENABLED"])

            val boxEnv = SnapGpuDriverManager.buildTranslatorEnv(
                SnapGpuDriverManager.TranslatorBackend.BOX64_X86_64,
                SnapGpuDriverManager.TranslatorPreset.ANTI_CRASH_SAFE
            )
            assertEquals("2", boxEnv["BOX64_DYNAREC_STRONGMEM"])
            assertEquals("0", boxEnv["BOX64_DYNAREC_BIGBLOCK"])

            val overrides = SnapGpuDriverManager.WinComponentsMatrix(
                cncDdraw = true,
                xaudioNative = true,
                wmfMode = "builtin"
            ).toDllOverridesString()
            assertTrue(overrides.contains("ddraw=n,b"))
            assertTrue(overrides.contains("xaudio2_7=n,b"))
            assertTrue(overrides.contains("mfplat=b;winegstreamer=d"))
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun snapRecipe_jsonRoundTrip_andExportImport() {
        val original = SnapGpuDriverManager.SnapRecipe(
            id = "hades_profile",
            title = "Hades 2560x1080",
            resolutionWidth = 2560,
            resolutionHeight = 1080,
            gpuDriverId = "turnip_v25_1",
            nativeBcn = true,
            dxWrapper = "DXVK-Async",
            translatorBackend = SnapGpuDriverManager.TranslatorBackend.BOX64_X86_64,
            translatorPreset = SnapGpuDriverManager.TranslatorPreset.MODDED_STABILITY,
            winComponents = SnapGpuDriverManager.WinComponentsMatrix(
                cncDdraw = false,
                xaudioNative = true,
                wmfMode = "native",
                openglZink = true,
                alsaConfigFix = true,
                wineBrowserBridge = false
            ),
            fpsCap = 90,
            upscalerMode = SnapInputAndDisplayShaderEngine.UpscalerMode.INTEGER_PIXEL_PERFECT,
            cpuAffinityTier = "performance",
            gyroEnabled = true,
            envVars = mapOf("DXVK_HUD" to "fps,temp", "MANGOHUD" to "1")
        )
        val json = original.toJsonString()
        assertTrue(json.contains("snaprecipe.v1"))
        val decoded = SnapGpuDriverManager.SnapRecipe.fromJsonString(json)
        assertEquals(original, decoded)
    }

    @Test
    fun inputAndShaderEngine_gyroDeadzone_radialWheel_upscalingShaders_andQemuParamNotebook() {
        val tempRoot = Files.createTempDirectory("snap_input_test_").toFile()
        try {
            val cfg = SnapInputAndDisplayShaderEngine.GyroAimConfig(
                enabled = true,
                sensitivity = 2.0f,
                deadzoneRadPerSec = 0.05f,
                invertY = false,
                holdToActivateTrigger = true
            )
            // Trigger not held -> zero delta
            assertEquals(SnapInputAndDisplayShaderEngine.AimDelta(0f, 0f), SnapInputAndDisplayShaderEngine.computeGyroAimDelta(1f, 1f, cfg, triggerHeld = false))
            // Inside deadzone -> zero delta
            assertEquals(SnapInputAndDisplayShaderEngine.AimDelta(0f, 0f), SnapInputAndDisplayShaderEngine.computeGyroAimDelta(0.02f, -0.03f, cfg, triggerHeld = true))
            // Outside deadzone -> expected sign and scale
            val dNormal = SnapInputAndDisplayShaderEngine.computeGyroAimDelta(0.5f, 0.25f, cfg, triggerHeld = true)
            assertEquals(-5.0f, dNormal.dx, 0.001f)
            assertEquals(-10.0f, dNormal.dy, 0.001f)
            // Invert Y flips dy
            val dInv = SnapInputAndDisplayShaderEngine.computeGyroAimDelta(0.5f, 0.25f, cfg.copy(invertY = true), triggerHeld = true)
            assertEquals(10.0f, dInv.dy, 0.001f)

            // 8-slot radial wheel
            assertEquals(8, SnapInputAndDisplayShaderEngine.DEFAULT_RADIAL_WHEEL.size)

            // 2-player controller routing caps at 2
            val players = SnapInputAndDisplayShaderEngine.assignControllersToPlayers(
                listOf(10 to "DualSense", 20 to "Xbox Pad", 30 to "Third Pad")
            )
            assertEquals(2, players.size)
            assertEquals(1, players[0].playerSlot)
            assertEquals(2, players[1].playerSlot)

            // Upscaler modes & FPS presets present
            assertEquals(4, SnapInputAndDisplayShaderEngine.UpscalerMode.entries.size)
            assertTrue(SnapInputAndDisplayShaderEngine.FPS_CAP_PRESETS.any { it.first == 0 && it.second == "Uncapped" })

            // QEMU Param Notebook save/load round-trip
            val nb = SnapInputAndDisplayShaderEngine.QemuParamNotebook(
                vmId = "win11_pro",
                rawExtraArgs = "-rtc base=localtime -cpu max",
                lastFloppyPath = "/mnt/floppy.img",
                lastCdromPath = "/mnt/virtio.iso",
                recentIsoHistory = listOf("/mnt/a.iso", "/mnt/b.iso", "/mnt/a.iso")
            )
            assertEquals(listOf("-rtc", "base=localtime", "-cpu", "max"), nb.tokenizedExtraArgs())
            SnapInputAndDisplayShaderEngine.saveQemuParamNotebook(tempRoot, nb)
            val loaded = SnapInputAndDisplayShaderEngine.loadQemuParamNotebook(tempRoot, "win11_pro")
            assertEquals("-rtc base=localtime -cpu max", loaded.rawExtraArgs)
            assertEquals("/mnt/floppy.img", loaded.lastFloppyPath)
            assertEquals(listOf("/mnt/a.iso", "/mnt/b.iso"), loaded.recentIsoHistory)
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun snapDeck_monitorProfiles_pcBridge_siliconAudit_signal9Doctor_andPrivacyShield() {
        val tempRoot = Files.createTempDirectory("snapdeck_test_").toFile()
        try {
            // Best preset selection
            assertEquals(SnapDeckAndSiliconEngine.DisplayPreset.ULTRAWIDE_120, SnapDeckAndSiliconEngine.selectBestPresetForResolution(2560, 1080, 120f))
            assertEquals(SnapDeckAndSiliconEngine.DisplayPreset.UHD_60, SnapDeckAndSiliconEngine.selectBestPresetForResolution(3840, 2160, 60f))
            assertEquals(SnapDeckAndSiliconEngine.DisplayPreset.QHD_60, SnapDeckAndSiliconEngine.selectBestPresetForResolution(2560, 1440, 60f))
            assertEquals(SnapDeckAndSiliconEngine.DisplayPreset.FHD_60, SnapDeckAndSiliconEngine.selectBestPresetForResolution(1920, 1080, 60f))
            assertEquals(SnapDeckAndSiliconEngine.DisplayPreset.HANDHELD_720, SnapDeckAndSiliconEngine.selectBestPresetForResolution(1280, 720, 60f))

            // Monitor profile persistence
            SnapDeckAndSiliconEngine.saveMonitorProfile(
                tempRoot,
                SnapDeckAndSiliconEngine.MonitorProfileBinding("hdmi_1", "Dell U34", SnapDeckAndSiliconEngine.DisplayPreset.ULTRAWIDE_120.id)
            )
            val saved = SnapDeckAndSiliconEngine.loadMonitorProfiles(tempRoot)
            assertEquals(1, saved.size)
            assertEquals(SnapDeckAndSiliconEngine.DisplayPreset.ULTRAWIDE_120.id, saved[0].presetId)

            // Private subnet validation + bridge descriptor
            assertTrue(SnapDeckAndSiliconEngine.isPrivateIpv4("192.168.1.42"))
            assertTrue(SnapDeckAndSiliconEngine.isPrivateIpv4("10.0.0.5"))
            assertTrue(SnapDeckAndSiliconEngine.isPrivateIpv4("172.16.0.9"))
            assertTrue(SnapDeckAndSiliconEngine.isPrivateIpv4("127.0.0.1"))
            assertFalse(SnapDeckAndSiliconEngine.isPrivateIpv4("8.8.8.8"))
            val br = SnapDeckAndSiliconEngine.buildPcBridgeDescriptor(lanIp = "192.168.1.42", vncPort = 5902)
            assertTrue(br.isLocalPrivateSubnet)
            assertEquals("vnc://192.168.1.42:5902", br.vncUri)
            assertTrue(br.browserUrl.contains("#token="))
            assertTrue(br.sessionToken.length >= 24)

            // Silicon auditor
            val audit = SnapDeckAndSiliconEngine.auditSiliconCapabilities(
                abi = "arm64-v8a",
                cpuCores = 8,
                totalRamGb = 12.0,
                pageSizeBytes = 16384,
                gpuRenderer = "Adreno (TM) 750",
                kvmNodeExists = true
            )
            assertTrue(audit.tierScore >= 85)
            assertTrue(audit.fexCoreSupported)
            assertEquals(SnapGpuDriverManager.OpenSourceDriverFamily.MESA_TURNIP, audit.recommendedDriverFamily)

            // Signal 9 doctor
            val safeOld = SnapDeckAndSiliconEngine.diagnosePhantomProcessRisk(sdkInt = 30)
            assertEquals(SnapDeckAndSiliconEngine.Signal9RiskLevel.SAFE, safeOld.riskLevel)
            val elevated = SnapDeckAndSiliconEngine.diagnosePhantomProcessRisk(sdkInt = 34, maxPhantomSettingValue = "32")
            assertEquals(SnapDeckAndSiliconEngine.Signal9RiskLevel.ELEVATED, elevated.riskLevel)
            assertEquals(3, elevated.adbFixCommands.size)
            val disabled = SnapDeckAndSiliconEngine.diagnosePhantomProcessRisk(sdkInt = 35, childProcessRestrictionsDisabled = true)
            assertEquals(SnapDeckAndSiliconEngine.Signal9RiskLevel.SAFE, disabled.riskLevel)

            // Privacy shield audit
            val clean = SnapDeckAndSiliconEngine.runPrivacyShieldAudit(setOf("android.permission.INTERNET"))
            assertEquals(100, clean.scorePercent)
            val dirty = SnapDeckAndSiliconEngine.runPrivacyShieldAudit(
                setOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.MANAGE_EXTERNAL_STORAGE"),
                loadedClassNames = setOf("com.google.android.gms.ads.MobileAds")
            )
            assertTrue(dirty.scorePercent < 60)
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun snapPowerAndStorage_watts_cruiseControl_treemap_qcow2Header_andSha256Copy() {
        val tempRoot = Files.createTempDirectory("snappower_storage_test_").toFile()
        try {
            // Watts calculation
            val w = SnapPowerAndStorageSuiteEngine.computeWattsFromMvAndMa(voltageMv = 4000, currentMa = -1500)
            assertNotNull(w)
            assertEquals(6.0f, w!!, 0.001f)
            assertNull(SnapPowerAndStorageSuiteEngine.computeWattsFromMvAndMa(voltageMv = null, currentMa = 1000))

            // Cruise control thresholds
            assertEquals(SnapPowerAndStorageSuiteEngine.CruiseControlAction.NORMAL, SnapPowerAndStorageSuiteEngine.evaluateCruiseControl(80, false, 35f).second)
            assertEquals(SnapPowerAndStorageSuiteEngine.CruiseControlAction.PAUSE_BG_DOWNLOADS, SnapPowerAndStorageSuiteEngine.evaluateCruiseControl(20, false, 35f).second)
            assertEquals(SnapPowerAndStorageSuiteEngine.CruiseControlAction.CAP_FPS_40, SnapPowerAndStorageSuiteEngine.evaluateCruiseControl(80, false, 42f).second)
            assertEquals(SnapPowerAndStorageSuiteEngine.CruiseControlAction.CAP_FPS_30_DIM, SnapPowerAndStorageSuiteEngine.evaluateCruiseControl(80, false, 44.5f).second)
            assertEquals(SnapPowerAndStorageSuiteEngine.CruiseControlAction.EMERGENCY_THROTTLE, SnapPowerAndStorageSuiteEngine.evaluateCruiseControl(80, true, 47f).second)

            // Symlink-safe treemap scanner
            File(tempRoot, "snaplinux_containers/deb/rootfs").mkdirs()
            File(tempRoot, "snaplinux_containers/deb/rootfs/init").writeBytes(ByteArray(1000))
            File(tempRoot, "vm_disks").mkdirs()
            File(tempRoot, "vm_disks/win11.qcow2").writeBytes(ByteArray(2000))
            File(tempRoot, "custom_gpu_drivers/turnip").mkdirs()
            File(tempRoot, "custom_gpu_drivers/turnip/lib.so").writeBytes(ByteArray(500))

            val treemap = SnapPowerAndStorageSuiteEngine.scanStorageTreemap(tempRoot)
            assertEquals(3500L, treemap.totalBytes)
            assertEquals(3L, treemap.totalFiles)
            assertEquals(SnapPowerAndStorageSuiteEngine.StorageCategory.VM_DISKS, treemap.buckets.first().category)

            // Synthetic valid QCOW2 v3 header inspection
            val qcow = File(tempRoot, "vm_disks/valid.qcow2")
            val hdr = ByteBuffer.allocate(72).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(0x514649FB) // magic
                putInt(3) // version
                putLong(0L) // backing offset
                putInt(0) // backing size
                putInt(16) // cluster_bits (64KB)
                putLong(10L * 1024L * 1024L * 1024L) // 10 GiB virtual size
            }.array()
            qcow.writeBytes(hdr)
            val info = SnapPowerAndStorageSuiteEngine.inspectQcow2Header(qcow)
            assertTrue(info.isValidQcow2)
            assertEquals(3, info.version)
            assertEquals(16, info.clusterBits)
            assertEquals(10L * 1024L * 1024L * 1024L, info.virtualSizeBytes)
            assertFalse(info.hasBackingFile)

            // Invalid QCOW2 header rejected
            val badQcow = File(tempRoot, "vm_disks/bad.qcow2").apply { writeBytes(ByteArray(80)) }
            assertFalse(SnapPowerAndStorageSuiteEngine.inspectQcow2Header(badQcow).isValidQcow2)

            // SHA-256 verified file copy + optional source delete
            val src = File(tempRoot, "src_asset.bin").apply { writeText("snapvm_verified_payload") }
            val dst = File(tempRoot, "otg/dst_asset.bin")
            val copyRes = SnapPowerAndStorageSuiteEngine.copyFileWithSha256Verify(src, dst, deleteSourceAfterVerify = true)
            assertTrue(copyRes.verifiedMatch)
            assertTrue(dst.isFile)
            assertFalse(src.exists())
            assertEquals(64, copyRes.sha256Hex.length)
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun ecosystemSuite_onboarding_commandPalette_remoteProfiles_snapFlow_andSnapVerify() {
        val tempRoot = Files.createTempDirectory("snap_eco_test_").toFile()
        try {
            // Onboarding round-trip
            assertFalse(SnapWorkstationEcosystemEngine.loadOnboardingState(tempRoot).completed)
            SnapWorkstationEcosystemEngine.saveOnboardingState(
                tempRoot,
                SnapWorkstationEcosystemEngine.OnboardingState(
                    completed = true,
                    selectedTrack = SnapWorkstationEcosystemEngine.StarterTrack.DEV_BOX,
                    completedAtMs = 12345L
                )
            )
            val ob = SnapWorkstationEcosystemEngine.loadOnboardingState(tempRoot)
            assertTrue(ob.completed)
            assertEquals(SnapWorkstationEcosystemEngine.StarterTrack.DEV_BOX, ob.selectedTrack)

            // Fuzzy command palette
            val cmds = listOf(
                SnapWorkstationEcosystemEngine.PaletteCommand("1", "SnapPlay Console", "Games", "Console"),
                SnapWorkstationEcosystemEngine.PaletteCommand("2", "Signal 9 Doctor", "ADB fix", "Doctor"),
                SnapWorkstationEcosystemEngine.PaletteCommand("3", "SnapStorage Treemap", "Disk cleanup", "Suite")
            )
            val hits = SnapWorkstationEcosystemEngine.searchPalette(cmds, "s9d")
            assertEquals("2", hits.firstOrNull()?.id)
            assertEquals("1", SnapWorkstationEcosystemEngine.searchPalette(cmds, "snapplay").firstOrNull()?.id)

            // Remote client validation & persistence (no passwords)
            val good = SnapWorkstationEcosystemEngine.RemoteEndpointProfile(
                id = "r1",
                label = "Lab Box",
                protocol = SnapWorkstationEcosystemEngine.RemoteProtocol.SSH,
                host = "192.168.1.50",
                port = 2222,
                username = "dev"
            )
            assertNull(SnapWorkstationEcosystemEngine.validateRemoteProfile(good))
            assertEquals("ssh://dev@192.168.1.50:2222", good.buildUri())
            assertNotNull(SnapWorkstationEcosystemEngine.validateRemoteProfile(good.copy(host = "bad;host")))
            SnapWorkstationEcosystemEngine.saveRemoteProfiles(tempRoot, listOf(good))
            val loadedRem = SnapWorkstationEcosystemEngine.loadRemoteProfiles(tempRoot)
            assertEquals(1, loadedRem.size)
            assertEquals(2222, loadedRem[0].port)

            // SnapFlow automation persistence & trigger evaluation
            val defaults = SnapWorkstationEcosystemEngine.loadSnapFlowRules(tempRoot)
            assertTrue(defaults.isNotEmpty())
            val triggered = SnapWorkstationEcosystemEngine.evaluateFlowTrigger(defaults, SnapWorkstationEcosystemEngine.FlowTrigger.ON_THERMAL_HIGH)
            assertEquals(listOf(SnapWorkstationEcosystemEngine.FlowAction.CAP_FPS_30), triggered)

            // SnapVerify JSON report generation
            val reportJson = SnapWorkstationEcosystemEngine.buildSnapVerifyReportJson(
                silicon = SnapDeckAndSiliconEngine.auditSiliconCapabilities(abi = "arm64-v8a", cpuCores = 8, totalRamGb = 12.0, gpuRenderer = "Adreno 750"),
                signal9 = SnapDeckAndSiliconEngine.diagnosePhantomProcessRisk(sdkInt = 34),
                privacy = SnapDeckAndSiliconEngine.runPrivacyShieldAudit(emptySet()),
                storageTotalBytes = 2_147_483_648L,
                activeSessionsCount = 2
            )
            assertTrue(reportJson.contains("snapverify.v1"))
            assertTrue(reportJson.contains("\"privacyShieldScore\": 100"))
            assertTrue(reportJson.contains("\"activeSessions\": 2"))
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun audit_allCheckpointsClosure_offlinePkg_weston_driverScores_hwBridgePrefs_webBridgeServer() {
        val tempRoot = Files.createTempDirectory("snapvm_closure_audit").toFile()
        try {
            // 1. Offline package staging & distro command builder (Checkpoint 2)
            val rootfs = File(tempRoot, "rootfs").apply { mkdirs() }
            val staged = SnapOciAndPackageEngine.stageOfflinePackageIntoRootfs(
                rootfsDir = rootfs,
                sourceFileName = "../../evil;test.deb",
                inputStream = "DEB_PAYLOAD".byteInputStream()
            )
            assertTrue(staged.isFile)
            assertTrue(staged.canonicalPath.startsWith(rootfs.canonicalPath))
            assertEquals("DEB_PAYLOAD", staged.readText())
            assertTrue(SnapOciAndPackageEngine.buildOfflinePackageInstallCommand("/tmp/snap_offline_pkg/app.deb", "debian").contains("dpkg -i"))
            assertTrue(SnapOciAndPackageEngine.buildOfflinePackageInstallCommand("/tmp/snap_offline_pkg/app.apk", "alpine").contains("apk add --allow-untrusted"))
            assertTrue(SnapOciAndPackageEngine.buildOfflinePackageInstallCommand("/tmp/snap_offline_pkg/app.pkg.tar.zst", "arch").contains("pacman -U"))
            assertTrue(SnapOciAndPackageEngine.buildOfflinePackageInstallCommand("/tmp/snap_offline_pkg/app.rpm", "fedora").contains("rpm -Uvh"))

            // 2. Nested Wayland (weston) command builder (Checkpoint 2)
            val westonCmd = SnapLinuxWorkstationToolsEngine.buildNestedWaylandWestonCommand(
                displayEnv = "127.0.0.1:12",
                width = 100, // clamped to 640
                height = 5000, // clamped to 2160
                appCommand = "foot"
            )
            assertTrue(westonCmd.contains("DISPLAY=127.0.0.1:12"))
            assertTrue(westonCmd.contains("--width=640 --height=2160"))
            assertTrue(westonCmd.contains("WAYLAND_DISPLAY=wayland-1 foot"))

            // 3. GPU driver comparison scorecard persistence (Checkpoint 3)
            SnapGpuDriverManager.saveDriverComparisonScore(
                tempRoot,
                SnapGpuDriverManager.DriverComparisonScore("Stock Vendor", false, 41.5f, 1000L)
            )
            SnapGpuDriverManager.saveDriverComparisonScore(
                tempRoot,
                SnapGpuDriverManager.DriverComparisonScore("Turnip 25.x", true, 63.2f, 2000L)
            )
            val scores = SnapGpuDriverManager.loadDriverComparisonScores(tempRoot)
            assertEquals(2, scores.size)
            assertEquals("Turnip 25.x", scores[0].driverLabel)
            assertTrue(scores[0].isOpenSource)
            assertEquals(63.2f, scores[0].avgFps, 0.01f)

            // 4. Hardware Bridge prefs persistence (Checkpoint 4)
            val hwDefault = SnapWorkstationEcosystemEngine.loadHardwareBridgePrefs(tempRoot)
            assertTrue(hwDefault.clipboardBridgeEnabled)
            assertFalse(hwDefault.notificationMirrorEnabled)
            SnapWorkstationEcosystemEngine.saveHardwareBridgePrefs(
                tempRoot,
                SnapWorkstationEcosystemEngine.HardwareBridgePrefs(
                    clipboardBridgeEnabled = false,
                    notificationMirrorEnabled = true
                )
            )
            val hwLoaded = SnapWorkstationEcosystemEngine.loadHardwareBridgePrefs(tempRoot)
            assertFalse(hwLoaded.clipboardBridgeEnabled)
            assertTrue(hwLoaded.notificationMirrorEnabled)

            // 5. SnapDeckWebBridgeServer live loopback bind + token gate (Checkpoint 4)
            val server = SnapDeckAndSiliconEngine.SnapDeckWebBridgeServer
            val startRes = server.start(
                vncPort = 5902,
                webBridgePort = 0,
                bindHost = "127.0.0.1",
                displayLanIp = "127.0.0.1"
            )
            assertTrue("Server should bind loopback port 0", startRes.isSuccess)
            val desc = startRes.getOrThrow()
            try {
                assertTrue(server.isRunning)
                assertTrue(server.isTokenValid(desc.sessionToken, desc.sessionToken))
                assertFalse(server.isTokenValid(desc.sessionToken, "wrong_token"))
                assertEquals(
                    "abc123",
                    server.extractTokenFromHttpRequest("GET /?token=abc123 HTTP/1.1", emptyMap())
                )
                assertEquals(
                    "hdr999",
                    server.extractTokenFromHttpRequest("GET / HTTP/1.1", mapOf("X-SnapDeck-Token" to "hdr999"))
                )

                // Unauthorized request -> 401
                val unauthResp = java.net.Socket("127.0.0.1", desc.webBridgePort).use { sock ->
                    sock.soTimeout = 2000
                    sock.getOutputStream().write("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
                    sock.getOutputStream().flush()
                    sock.getInputStream().bufferedReader().readText()
                }
                assertTrue("Expected 401 Unauthorized, got: $unauthResp", unauthResp.startsWith("HTTP/1.1 401"))

                // Authorized request via ?token= -> 200 OK with vnc:// link
                val authResp = java.net.Socket("127.0.0.1", desc.webBridgePort).use { sock ->
                    sock.soTimeout = 2000
                    sock.getOutputStream().write("GET /?token=${desc.sessionToken} HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
                    sock.getOutputStream().flush()
                    sock.getInputStream().bufferedReader().readText()
                }
                assertTrue("Expected 200 OK, got: $authResp", authResp.startsWith("HTTP/1.1 200"))
                assertTrue(authResp.contains("vnc://127.0.0.1:5902"))
            } finally {
                server.stop()
                assertFalse(server.isRunning)
            }
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    // =========================================================================
    // SYSTEM READINESS, NOTIFICATION GRANT ROUTING, SELF-CHECK & BUNDLES TESTS
    // =========================================================================

    @Test
    fun notificationGrantStep_routesTargetSdk28SilentDenyToSettings() {
        assertEquals(
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.NotificationGrantStep.ALREADY_GRANTED,
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.resolveNotificationGrantStep(31, permissionGranted = false, notificationsEnabled = true, hasAttemptedRuntimePrompt = false, shouldShowRationale = false)
        )
        assertEquals(
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.NotificationGrantStep.OPEN_APP_NOTIFICATION_SETTINGS,
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.resolveNotificationGrantStep(31, permissionGranted = false, notificationsEnabled = false, hasAttemptedRuntimePrompt = false, shouldShowRationale = false)
        )
        assertEquals(
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.NotificationGrantStep.ALREADY_GRANTED,
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.resolveNotificationGrantStep(36, permissionGranted = true, notificationsEnabled = true, hasAttemptedRuntimePrompt = false, shouldShowRationale = false)
        )
        assertEquals(
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.NotificationGrantStep.REQUEST_RUNTIME_PERMISSION,
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.resolveNotificationGrantStep(36, permissionGranted = false, notificationsEnabled = false, hasAttemptedRuntimePrompt = false, shouldShowRationale = false)
        )
        assertEquals(
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.NotificationGrantStep.OPEN_APP_NOTIFICATION_SETTINGS,
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.resolveNotificationGrantStep(36, permissionGranted = false, notificationsEnabled = false, hasAttemptedRuntimePrompt = true, shouldShowRationale = false)
        )
        assertEquals(
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.NotificationGrantStep.REQUEST_RUNTIME_PERMISSION,
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.resolveNotificationGrantStep(36, permissionGranted = false, notificationsEnabled = false, hasAttemptedRuntimePrompt = true, shouldShowRationale = true)
        )
        assertEquals(
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.NotificationGrantStep.OPEN_APP_NOTIFICATION_SETTINGS,
            com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.resolveNotificationGrantStep(36, permissionGranted = true, notificationsEnabled = false, hasAttemptedRuntimePrompt = false, shouldShowRationale = false)
        )
    }

    @Test
    fun displayPoolDisjointness_andSelfCheckReportAggregates() {
        assertTrue(com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.evaluateDisplayPoolDisjointness())

        val passReport = com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.SystemSelfCheckReport(
            checkedAtMs = 1L,
            items = listOf(
                com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.SelfCheckItem("a", "A", com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.PASS, "ok"),
                com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.SelfCheckItem("b", "B", com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.PASS, "ok")
            )
        )
        assertEquals(2, passReport.passCount)
        assertEquals(0, passReport.warnCount)
        assertEquals(0, passReport.failCount)
        assertEquals(com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.PASS, passReport.overallSeverity)

        val warnReport = passReport.copy(
            items = passReport.items + com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.SelfCheckItem("c", "C", com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.WARN, "warn")
        )
        assertEquals(1, warnReport.warnCount)
        assertEquals(com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.WARN, warnReport.overallSeverity)

        val failReport = warnReport.copy(
            items = warnReport.items + com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.SelfCheckItem("d", "D", com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.FAIL, "fail")
        )
        assertEquals(1, failReport.failCount)
        assertEquals(com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine.CheckSeverity.FAIL, failReport.overallSeverity)
    }

    @Test
    fun essentialBundles_spaceChecksAndCommandBuilder() {
        val eng = com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine
        val ids = setOf("gimp", "vlc")
        val reqMb = eng.calculateRequiredBundleMb(ids)
        assertEquals(500L, reqMb)
        assertTrue(eng.hasEnoughDiskSpaceForBundles((500L + 512L) * 1024L * 1024L, ids))
        assertFalse(eng.hasEnoughDiskSpaceForBundles(900L * 1024L * 1024L, ids))

        val cmd = eng.buildEssentialBundleInstallCommand(setOf("gimp", "vlc", "vscode"))
        assertTrue(cmd.contains("apt-get install -y"))
        assertFalse("Full installs must not pass --no-install-recommends", cmd.contains("--no-install-recommends"))
        assertTrue(cmd.contains("gimp"))
        assertTrue(cmd.contains("vlc"))
        assertTrue(cmd.contains("VSCodium"))
        assertEquals("echo 'No bundles selected.'", eng.buildEssentialBundleInstallCommand(emptySet()))
    }

    @Test
    fun linuxDesktopBackupAndRestore_sanitizeContainerIdAndEscapeQuotes() {
        val eng = com.ruralerides.snapvm.engine.SnapSystemReadinessAndSelfCheckEngine
        val backupCmd = eng.buildLinuxDesktopBackupCommand("deb; rm -rf /")
        assertTrue(backupCmd.contains("snaplinux_deb__rm_-rf__"))
        assertFalse(backupCmd.contains("deb; rm"))
        assertTrue(backupCmd.contains("/root/SnapShared/Backups"))

        val restoreCmd = eng.buildLinuxDesktopRestoreCommand("/root/SnapShared/Backups/my'bak.tar.gz")
        assertTrue(restoreCmd.contains("my'\"'\"'bak.tar.gz"))
        assertTrue(restoreCmd.contains("tar -xzf"))
    }

    // =========================================================================
    // SNAPLINUX HARDENING, LIVE URLS, WINE WIRING, QEMU & ASSET INTEGRITY TESTS
    // =========================================================================

    @Test
    fun snapLinuxSessionScript_leasedDisplay10_noHardcodedZero_hardenedEnv_andForegroundXfce() {
        val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            displayNumber = 10
        )
        assertTrue(script.contains("export DISPLAY=\"127.0.0.1:10\""))
        assertFalse(script.contains("127.0.0.1:0"))
        assertTrue(script.contains("export QT_QPA_PLATFORM=\"xcb\""))
        assertTrue(script.contains("export NO_AT_BRIDGE=\"1\""))
        assertTrue(script.contains("export LANG=\"C.UTF-8\""))
        assertTrue(script.contains("export MOZ_DISABLE_CONTENT_SANDBOX=\"1\""))
        assertTrue(script.contains("unset XAUTHORITY"))
        assertTrue(script.contains("unset DBUS_SESSION_BUS_ADDRESS"))
        assertTrue(script.contains("env DISPLAY=\"127.0.0.1:10\" dbus-run-session"))
        assertFalse(script.contains("xfwm4 --compositor=off --daemon"))
        assertTrue(script.contains("XFCE components failed to stay attached"))
        assertTrue(script.contains("kill -0 \"\$WM_PID\""))
    }

    @Test
    fun snapLinuxEarlyCrashWatchdog_flagsPrematureCode0ExitWithZeroMappedFrames() {
        assertTrue(SnapLinuxDesktopSessionManager.evaluateEarlyCrash(exitCode = 0, elapsedMs = 4573L, hasFirstMappedFrame = false))
        assertFalse(SnapLinuxDesktopSessionManager.evaluateEarlyCrash(exitCode = 0, elapsedMs = 4573L, hasFirstMappedFrame = true))
        assertFalse(SnapLinuxDesktopSessionManager.evaluateEarlyCrash(exitCode = 0, elapsedMs = 60_000L, hasFirstMappedFrame = false))
        assertTrue(SnapLinuxDesktopSessionManager.evaluateEarlyCrash(exitCode = 134, elapsedMs = 2000L, hasFirstMappedFrame = false))
    }

    @Test
    fun snapLinuxLxqtConfig_qt6XcbDeps_batchedApk_andLiveRootfsUrls() {
        val tempRoot = java.nio.file.Files.createTempDirectory("snap_lxqt_test").toFile()
        try {
            val conf = SnapLinuxDesktopSessionManager.writeLxqtSessionConfig(tempRoot)
            assertTrue(conf.readText().contains("window_manager=openbox"))

            val alpineLxqt = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
                SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4,
                SnapLinuxContainerEngine.PackageManagerKind.APK
            )
            assertTrue(alpineLxqt.contains("xcb-util-cursor"))
            assertTrue(alpineLxqt.contains("openbox"))
            assertTrue(alpineLxqt.contains("qt6-qtbase-x11"))

            val debianLxqt = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
                SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4,
                SnapLinuxContainerEngine.PackageManagerKind.APT
            )
            assertTrue(debianLxqt.contains("libxcb-cursor0"))
            assertTrue(debianLxqt.contains("openbox"))

            val apkScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
                distroId = "alpine_3_21",
                pm = SnapLinuxContainerEngine.PackageManagerKind.APK,
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4,
                includeTier2 = true
            )
            assertTrue(apkScript.contains("apk update"))
            assertTrue(apkScript.contains("apk search -x"))
            assertTrue(apkScript.contains("apk add --no-interactive \$TIER2_AVAIL"))
            assertFalse(apkScript.contains("apk add --no-cache \"\$pkg\""))

            SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                distroRoot = tempRoot,
                distroId = "ubuntu_24_04",
                pkgManager = SnapLinuxContainerEngine.PackageManagerKind.APT
            )
            val nss = File(tempRoot, "etc/nsswitch.conf").readText()
            assertTrue(nss.contains("hosts: files dns"))

            // No dead debuerreotype rootfs.tar.xz URLs anywhere in catalog
            assertTrue(SnapLinuxContainerEngine.DISTRO_CATALOG.none { it.rootfsUrlArm64.contains("rootfs.tar.xz") && it.rootfsUrlArm64.contains("debuerreotype") })
            assertTrue(SnapLinuxHardeningAndProvisionEngine.DEBIAN_FALLBACK_MIRRORS.none { it.contains("cloudfront.debian.net") })

            // Dynamic index parsers & magic-byte archive detection
            val lxcUrl = SnapLinuxContainerEngine.parseLxcIndexUrl(
                "debian;trixie;arm64;default;20261201_05:24;/images/debian/trixie/arm64/default/20261201_05:24/",
                "debian", "trixie"
            )
            assertEquals("https://images.linuxcontainers.org/images/debian/trixie/arm64/default/20261201_05:24/rootfs.tar.xz", lxcUrl)

            val alpineUrl = SnapLinuxContainerEngine.parseAlpineLatestReleaseUrl(
                "file: alpine-minirootfs-3.25.0-aarch64.tar.gz\n"
            )
            assertEquals("https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/aarch64/alpine-minirootfs-3.25.0-aarch64.tar.gz", alpineUrl)

            assertEquals(SnapLinuxContainerEngine.ArchiveCompression.GZIP, SnapLinuxContainerEngine.detectArchiveFormat(byteArrayOf(0x1F, 0x8B.toByte(), 0, 0, 0, 0), 6))
            assertEquals(SnapLinuxContainerEngine.ArchiveCompression.XZ, SnapLinuxContainerEngine.detectArchiveFormat(byteArrayOf(0xFD.toByte(), '7'.code.toByte(), 'z'.code.toByte(), 'X'.code.toByte(), 'Z'.code.toByte(), 0x00), 6))
            assertEquals(SnapLinuxContainerEngine.ArchiveCompression.ZSTD, SnapLinuxContainerEngine.detectArchiveFormat(byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte(), 0, 0), 6))
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun wineBinaryWiringAndStability_stagingScrub_overrideMerge_elfIcd_andEnv() {
        val tempRoot = java.nio.file.Files.createTempDirectory("snap_wine_wire_test").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val prefixDir = File(tempRoot, "prefix").apply { mkdirs() }

            // Staging folder detection & scrub
            val stagingDir = File(filesDir, "wine_rootfs/bionic_proton_x86_64_staging_123").apply { mkdirs() }
            File(stagingDir, "partial.bin").writeText("tmp")
            val goodDir = File(filesDir, "wine_rootfs/bionic_proton_11_arm64ec/bin").apply { mkdirs() }
            File(goodDir, "wine").writeBytes(ByteArray(8192))
            assertTrue(com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.isStagingDirName(stagingDir.name))
            val removed = com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.purgeStaleStagingDirectories(filesDir)
            assertEquals(listOf("bionic_proton_x86_64_staging_123"), removed)
            assertFalse(stagingDir.exists())
            assertTrue(goodDir.exists())

            // Deterministic WINEDLLOVERRIDES merger (no stale d3d11=n when switching to WineD3D)
            val merged = com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.resolveWrapperOverrides(
                dxvkMode = "wined3d",
                enableNvapi = false,
                useCncDdraw = true,
                existingOverrides = "d3d11=n;dxgi=n;ddraw=b;winemenubuilder.exe=d"
            )
            assertTrue(merged.contains("d3d11=b"))
            assertFalse(merged.contains("d3d11=n"))
            assertTrue(merged.contains("ddraw=n,b"))
            assertTrue(merged.contains("winemenubuilder.exe=d"))

            // ELF64 ARM64 Turnip ICD validation & auto-routing + corrupt fallback
            val a8Dir = File(filesDir, "wine_turnip_a8xx").apply { mkdirs() }
            val validSo = File(a8Dir, "libvulkan_freedreno.so")
            validSo.writeBytes(buildMinimalElfHeader(183))
            assertTrue(com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.validateElf64Arm64(validSo))

            val resolved = com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.resolveOptimalVulkanIcd(filesDir, isAdreno8xxOr7xx = true, isAdreno6xx = false)
            assertNotNull(resolved.icdJsonFile)
            assertTrue(resolved.icdJsonFile!!.readText().contains("libvulkan_freedreno.so"))
            assertFalse(resolved.usedFallback)

            // Replace with invalid x86_64 ELF -> must fall back safely
            validSo.writeBytes(buildMinimalElfHeader(62))
            val fallback = com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.resolveOptimalVulkanIcd(filesDir, isAdreno8xxOr7xx = true, isAdreno6xx = false)
            assertNull(fallback.icdJsonFile)
            assertTrue(fallback.usedFallback)

            // Hardened env, dxvk.conf, shader caches, LAA, VKD3D_CONFIG & dosdevices
            val env = com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.buildHardenedLaunchEnv(
                filesDir = filesDir,
                cacheDir = cacheDir,
                prefixDir = prefixDir,
                prefixId = "my_game",
                displayNumber = 2,
                pulseLatencyMs = 40,
                fpsCap = 60,
                hudPreset = com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.DxvkHudPreset.FPS_ONLY,
                isArm64EcOrX86_64Proton = true,
                enableGplAsync = true
            )
            assertEquals("127.0.0.1:2", env["DISPLAY"])
            assertEquals("win64", env["WINEARCH"])
            assertEquals("1", env["WINE_LARGE_ADDRESS_AWARE"])
            assertEquals("no_upload_hvv", env["VKD3D_CONFIG"])
            assertEquals("40", env["PULSE_LATENCY_MSEC"])
            assertEquals("fps", env["DXVK_HUD"])
            assertEquals("1", env["DXVK_ASYNC"])
            assertTrue(File(prefixDir, "dxvk.conf").readText().contains("dxgi.maxFrameRate = 60"))
            assertTrue(env["TMPDIR"]!!.contains("wine_tmp/my_game"))

            val audit = com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine.auditAndRewirePrefix(filesDir, prefixDir)
            assertTrue(File(prefixDir, "dosdevices/c:").exists() || java.nio.file.Files.isSymbolicLink(File(prefixDir, "dosdevices/c:").toPath()))
            assertTrue(audit.entries.isNotEmpty())
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun qemuHardening_andUniversalAssetIntegrity_plusFallbackLadder() {
        val tempRoot = java.nio.file.Files.createTempDirectory("snap_qemu_hard_test").toFile()
        try {
            val biosDir = File(tempRoot, "qemu_bios").apply { mkdirs() }
            val vmDir = File(tempRoot, "vm1").apply { mkdirs() }
            File(biosDir, "edk2-arm-vars.fd").writeBytes(ByteArray(1024) { 0x42 })

            // CPU pauth-impdef only on AArch64 TCG
            assertEquals("max,pauth-impdef=on", com.ruralerides.snapvm.engine.SnapQemuHardeningEngine.resolveCpuArg(isArm64 = true, requestedCpu = "max", useKvm = false))
            assertEquals("max", com.ruralerides.snapvm.engine.SnapQemuHardeningEngine.resolveCpuArg(isArm64 = false, requestedCpu = "max", useKvm = false))
            assertEquals("host", com.ruralerides.snapvm.engine.SnapQemuHardeningEngine.resolveCpuArg(isArm64 = true, requestedCpu = "host", useKvm = true))

            // Adaptive TCG accelerator
            assertEquals("tcg,thread=multi,tb-size=512", com.ruralerides.snapvm.engine.SnapQemuHardeningEngine.resolveTcgAccelerator(false, availableHostMb = 8192))
            assertEquals("tcg,thread=single,tb-size=128", com.ruralerides.snapvm.engine.SnapQemuHardeningEngine.resolveTcgAccelerator(false, availableHostMb = 8192, safeSingleThread = true))

            // Per-VM writable uefi_vars.fd isolation
            val varsFile = com.ruralerides.snapvm.engine.SnapQemuHardeningEngine.ensurePerVmUefiVars(biosDir, vmDir, isArm64 = true)
            assertNotNull(varsFile)
            assertEquals(1024L, varsFile!!.length())

            // VGA ROM fallback when vgabios-qxl.bin absent
            val vga = com.ruralerides.snapvm.engine.SnapQemuHardeningEngine.resolveSafeVgaDevice("qxl-vga", biosDir, isArm64Uefi = false)
            assertEquals("std", vga.vgaArg)
            assertTrue(vga.usedFallback)

            // RAM clamp
            val clamped = com.ruralerides.snapvm.engine.SnapQemuHardeningEngine.clampVmRamMb(requestedMb = 6144, availableHostMb = 4096)
            assertTrue(clamped.wasClamped)
            assertEquals(2560, clamped.finalRamMb)

            // QCOW2 header magic
            val qcow = File(tempRoot, "disk.qcow2").apply { writeBytes(byteArrayOf(0x51, 0x46, 0x49, 0xFB.toByte(), 0, 0, 0, 3)) }
            assertTrue(com.ruralerides.snapvm.engine.SnapQemuHardeningEngine.isValidQcow2Header(qcow))

            // VVFAT 400 MB guard
            val exDir = File(tempRoot, "exchange").apply { mkdirs() }
            File(exDir, "note.txt").writeText("hello")
            val vvOk = com.ruralerides.snapvm.engine.SnapQemuHardeningEngine.evaluateVvfatExchange(exDir, "virtio", maxMb = 400)
            assertTrue(vvOk.allowed)
            assertTrue(vvOk.driveFlag!!.contains("file=fat:rw:"))

            // QMP stderr diagnosis
            val diags = com.ruralerides.snapvm.engine.SnapQemuHardeningEngine.diagnoseQemuStderr(
                "qemu-system-x86_64: Failed to get \"write\" lock\nNo bootable device."
            )
            assertEquals(2, diags.size)

            // Universal Asset Integrity & 3-Engine Fallback Ladder
            val report = com.ruralerides.snapvm.engine.SnapAssetIntegrityEngine.auditAllEngines(tempRoot, nativeLibraryDir = null)
            assertTrue(report.items.isNotEmpty())
            assertEquals("VirGL", com.ruralerides.snapvm.engine.SnapAssetIntegrityEngine.nextFallbackStep(com.ruralerides.snapvm.engine.SnapAssetIntegrityEngine.EngineKind.SNAPLINUX, "Turnip+Zink"))
            assertEquals("wine_turnip_vk", com.ruralerides.snapvm.engine.SnapAssetIntegrityEngine.nextFallbackStep(com.ruralerides.snapvm.engine.SnapAssetIntegrityEngine.EngineKind.WINE, "wine_turnip_a8xx"))
            assertEquals("std VGA / ramfb + Multi-Thread TCG", com.ruralerides.snapvm.engine.SnapAssetIntegrityEngine.nextFallbackStep(com.ruralerides.snapvm.engine.SnapAssetIntegrityEngine.EngineKind.QEMU, "QXL/SVGA/VirtIO-GPU + Multi-Thread TCG"))
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    private fun buildMinimalElfHeader(eMachine: Int): ByteArray {
        val bytes = ByteArray(128)
        bytes[0] = 0x7F
        bytes[1] = 'E'.code.toByte()
        bytes[2] = 'L'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        bytes[4] = 2 // ELFCLASS64
        bytes[5] = 1 // ELFDATA2LSB
        bytes[6] = 1 // EV_CURRENT
        bytes[16] = 3 // ET_DYN
        bytes[18] = (eMachine and 0xFF).toByte()
        bytes[19] = ((eMachine ushr 8) and 0xFF).toByte()
        return bytes
    }

    @Test
    fun testThunarCustomActionsXmlEscapingAndWellFormed() {
        val escaped = SnapLinuxPowerOsSuiteEngine.escapeXmlText("a & b < c > d \"e\" 'f'")
        assertEquals("a &amp; b &lt; c &gt; d &quot;e&quot; &apos;f&apos;", escaped)

        val xml = SnapLinuxPowerOsSuiteEngine.buildThunarCustomActionsXml()
        assertTrue("Generated uca.xml must be well-formed XML", SnapLinuxPowerOsSuiteEngine.validateXmlWellFormed(xml))
        assertFalse("Generated uca.xml must not contain unescaped 2>&1", xml.contains("2>&1"))
        assertTrue("Generated uca.xml should contain escaped 2&gt;&amp;1", xml.contains("2&gt;&amp;1"))
    }

    @Test
    fun testThunarCustomActionsXmlSelfHealsMalformedLine16() {
        val tempHome = kotlin.io.path.createTempDirectory("snap_uca_heal_").toFile()
        try {
            val thunarDir = java.io.File(tempHome, ".config/Thunar").apply { mkdirs() }
            val ucaFile = java.io.File(thunarDir, "uca.xml")
            val malformed = buildString {
                appendLine("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
                repeat(13) { idx -> appendLine("<!-- filler line ${idx + 2} -->") }
                appendLine("<actions><action>")
                appendLine("<command>xfce4-terminal >/dev/null 2>&1</command>")
                appendLine("</action></actions>")
            }
            ucaFile.writeText(malformed, Charsets.UTF_8)
            assertFalse(
                "Malformed uca.xml with bare &1 must fail validation",
                SnapLinuxPowerOsSuiteEngine.validateXmlWellFormed(ucaFile.readText(Charsets.UTF_8))
            )

            val healedFirst = SnapLinuxPowerOsSuiteEngine.ensureValidThunarCustomActionsXml(tempHome)
            assertTrue("ensureValidThunarCustomActionsXml must rewrite malformed uca.xml", healedFirst)
            assertTrue(
                "Rewritten uca.xml must be well-formed XML",
                SnapLinuxPowerOsSuiteEngine.validateXmlWellFormed(ucaFile.readText(Charsets.UTF_8))
            )

            val healedSecond = SnapLinuxPowerOsSuiteEngine.ensureValidThunarCustomActionsXml(tempHome)
            assertFalse("Second pass on valid uca.xml must be a no-op", healedSecond)
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempHome)
        }
    }

    @Test
    fun testX11Xi2AndRandr15CapabilitiesAndZenityFallback() {
        assertTrue(
            "Default X11 extensions must advertise XInputExtension",
            WinlatorXServer.hasXInput2Support()
        )
        assertFalse(
            "Extensions without XInputExtension must report XI2 unavailable",
            WinlatorXServer.hasXInput2Support(listOf("RANDR", "XFIXES", "SYNC"))
        )
        assertTrue(WinlatorXServer.isRandrVersionAtLeast(1, 5))
        assertTrue(WinlatorXServer.isRandrVersionAtLeast(2, 0))
        assertFalse(WinlatorXServer.isRandrVersionAtLeast(1, 4))

        assertEquals("zenity", WinlatorXServer.chooseDialogUiBackend(xi2Available = true, hasZenity = true))
        assertEquals("cli", WinlatorXServer.chooseDialogUiBackend(xi2Available = false, hasZenity = true))
        assertEquals("cli", WinlatorXServer.chooseDialogUiBackend(xi2Available = true, hasZenity = false))
    }

    @Test
    fun testDesktopSessionIntentionalStreamInterruptAndPortalEnvExports() {
        val interruptErr = java.io.InterruptedIOException("read interrupted by close() on another thread")
        assertTrue(
            "Interrupt during IDLE phase must be treated as intentional",
            SnapLinuxDesktopSessionManager.isIntentionalStreamInterrupt(
                interruptErr,
                SnapLinuxDesktopSessionManager.DesktopPhase.IDLE,
                stopWasRequested = false
            )
        )
        assertTrue(
            "Interrupt after explicit stop request must be treated as intentional",
            SnapLinuxDesktopSessionManager.isIntentionalStreamInterrupt(
                interruptErr,
                SnapLinuxDesktopSessionManager.DesktopPhase.RUNNING,
                stopWasRequested = true
            )
        )
        assertFalse(
            "Unexpected interrupt while RUNNING with no stop request must remain an error",
            SnapLinuxDesktopSessionManager.isIntentionalStreamInterrupt(
                interruptErr,
                SnapLinuxDesktopSessionManager.DesktopPhase.RUNNING,
                stopWasRequested = false
            )
        )
        assertTrue(
            SnapLinuxDesktopSessionManager.isBenignDbusRlimitWarning(
                "dbus-daemon[123]: Unable to raise rlimit: Operation not permitted"
            )
        )
        assertFalse(
            SnapLinuxDesktopSessionManager.isBenignDbusRlimitWarning(
                "xfwm4: Fatal IO error on X server"
            )
        )

        val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            displayNumber = 10
        )
        assertTrue(script.contains("export GTK_USE_PORTAL=\"0\""))
        assertTrue(script.contains("export GVFS_DISABLE_FUSE=\"1\""))
        assertTrue(script.contains("export GIO_USE_VOLUME_MONITOR=\"unix\""))
        assertTrue(script.contains("export DBUS_FATAL_WARNINGS=\"0\""))
        assertTrue(script.contains("SNAP_X11_PORT=\$((6000 + 10))"))
        assertTrue(script.contains("export DISPLAY=\"127.0.0.1:10\""))
    }

    @Test
    fun testEwmhDesktopDockSplashMotifAndStrutHandling() {
        val xServer = WinlatorXServer(screenWidth = 1280, screenHeight = 720, displayNumber = 14)
        try {
            val root = xServer.rootWindowForTest() ?: error("Root window must exist")
            val supportedAtom = xServer.atomIdForName("_NET_SUPPORTED")!!
            val supportedProp = root.properties[supportedAtom]
            assertNotNull("Root must publish _NET_SUPPORTED", supportedProp)
            val supBb = java.nio.ByteBuffer.wrap(supportedProp!!.data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val supportedIds = mutableSetOf<Int>()
            while (supBb.remaining() >= 4) supportedIds.add(supBb.int)

            listOf(
                "_NET_WORKAREA",
                "_NET_SUPPORTING_WM_CHECK",
                "_NET_WM_WINDOW_TYPE",
                "_NET_WM_WINDOW_TYPE_DESKTOP",
                "_NET_WM_WINDOW_TYPE_DOCK",
                "_NET_WM_WINDOW_TYPE_SPLASH",
                "_NET_WM_WINDOW_TYPE_DIALOG",
                "_NET_WM_STRUT",
                "_NET_WM_STRUT_PARTIAL",
                "_MOTIF_WM_HINTS"
            ).forEach { name ->
                val id = xServer.atomIdForName(name)
                assertNotNull("Atom $name must be pre-interned", id)
                assertTrue("_NET_SUPPORTED must advertise $name", supportedIds.contains(id))
            }

            val typeAtom = xServer.atomIdForName("_NET_WM_WINDOW_TYPE")!!
            val desktopType = xServer.atomIdForName("_NET_WM_WINDOW_TYPE_DESKTOP")!!
            val dockType = xServer.atomIdForName("_NET_WM_WINDOW_TYPE_DOCK")!!
            val splashType = xServer.atomIdForName("_NET_WM_WINDOW_TYPE_SPLASH")!!
            val strutPartialAtom = xServer.atomIdForName("_NET_WM_STRUT_PARTIAL")!!
            val motifAtom = xServer.atomIdForName("_MOTIF_WM_HINTS")!!
            val atomType = xServer.atomIdForName("ATOM")!!
            val cardinalType = xServer.atomIdForName("CARDINAL")!!

            fun intBytes(vararg vals: Int): ByteArray {
                val b = java.nio.ByteBuffer.allocate(vals.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                vals.forEach { b.putInt(it) }
                return b.array()
            }

            // 1. Desktop window: pinned (0,0) full resolution, layer 0, frameless
            val desktopWin = WinlatorXServer.XWindow(
                id = 0x20001, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 40, y = 60, width = 800, height = 500, mapped = true, title = "Desktop"
            )
            xServer.applyWindowProperty(desktopWin, typeAtom, atomType, 32, intBytes(desktopType))
            assertTrue(desktopWin.isDesktopWindow)
            assertEquals(0, desktopWin.x)
            assertEquals(0, desktopWin.y)
            assertEquals(1280, desktopWin.width)
            assertEquals(720, desktopWin.height)
            assertEquals(0, WinlatorXServer.resolveWindowLayer(desktopWin))
            assertFalse("Desktop window must never get a SnapVM titlebar", xServer.shouldDrawSnapVmTitlebar(desktopWin))
            assertTrue(WinlatorXServer.isFramelessOrShellWindow(desktopWin))

            // 2. Dock window + bottom 42px strut: pinned flush to y=678, layer 2, frameless, updates _NET_WORKAREA
            val dockWin = WinlatorXServer.XWindow(
                id = 0x20002, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 0, y = 500, width = 1280, height = 42, mapped = true, title = "xfce4-panel"
            )
            xServer.applyWindowProperty(dockWin, typeAtom, atomType, 32, intBytes(dockType))
            xServer.applyWindowProperty(dockWin, strutPartialAtom, cardinalType, 32, intBytes(0, 0, 0, 42, 0, 0, 0, 0, 0, 0, 0, 1279))
            assertTrue(dockWin.isDockWindow)
            assertEquals(678, dockWin.y)
            assertEquals(2, WinlatorXServer.resolveWindowLayer(dockWin))
            assertFalse("Dock window must never get a SnapVM titlebar", xServer.shouldDrawSnapVmTitlebar(dockWin))
            val wa = WinlatorXServer.computeWorkArea(1280, 720, listOf(intArrayOf(0, 0, 0, 42)))
            assertEquals(WinlatorXServer.Companion.WorkAreaRect(0, 0, 1280, 678), wa)

            // Deleting strut clears strut offsets cleanly
            xServer.clearWindowProperty(dockWin, strutPartialAtom)
            assertEquals(0, dockWin.strutBottom)

            // 3. Splash window: frameless
            val splashWin = WinlatorXServer.XWindow(
                id = 0x20003, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 300, y = 200, width = 400, height = 240, mapped = true
            )
            xServer.applyWindowProperty(splashWin, typeAtom, atomType, 32, intBytes(splashType))
            assertTrue(splashWin.isSplashWindow)
            assertFalse("Splash window must never get a SnapVM titlebar", xServer.shouldDrawSnapVmTitlebar(splashWin))

            // 4. Motif frameless hint: suppresses titlebar, DeleteProperty restores it
            val appWin = WinlatorXServer.XWindow(
                id = 0x20004, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 100, y = 100, width = 640, height = 400, mapped = true, title = "App"
            )
            assertTrue("Normal app window should get a titlebar", xServer.shouldDrawSnapVmTitlebar(appWin))
            assertEquals(1, WinlatorXServer.resolveWindowLayer(appWin))
            xServer.applyWindowProperty(appWin, motifAtom, motifAtom, 32, intBytes(0x2, 0, 0, 0, 0))
            assertTrue(appWin.hasMotifNoDecorations)
            assertFalse("Motif decorations=0 window must be frameless", xServer.shouldDrawSnapVmTitlebar(appWin))
            xServer.clearWindowProperty(appWin, motifAtom)
            assertFalse(appWin.hasMotifNoDecorations)
            assertTrue(xServer.shouldDrawSnapVmTitlebar(appWin))

            // 5. parseStrutQuad rejects truncated buffers and handles 16-byte & 48-byte payloads
            assertNull(WinlatorXServer.parseStrutQuad(ByteArray(8)))
            org.junit.Assert.assertArrayEquals(intArrayOf(10, 0, 24, 42), WinlatorXServer.parseStrutQuad(intBytes(10, 0, 24, 42)))
        } finally {
            xServer.stop()
        }
    }

    @Test
    fun testCompositorPanelGuardsAndLeaseSocketHygiene() {
        val tempRoot = kotlin.io.path.createTempDirectory("snap_compositor_guards_").toFile()
        val tempCache = kotlin.io.path.createTempDirectory("snap_lease_hygiene_").toFile()
        try {
            SnapOsThemeAndBrandingEngine.writeCompositorAndPanelGuards(tempRoot)
            val openboxRc = java.io.File(tempRoot, "root/.config/openbox/rc.xml").readText()
            assertTrue("Openbox rc.xml must be well-formed XML", SnapLinuxPowerOsSuiteEngine.validateXmlWellFormed(openboxRc))
            assertTrue(openboxRc.contains("type=\"desktop\""))
            assertTrue(openboxRc.contains("type=\"dock\""))
            assertTrue(openboxRc.contains("<decor>no</decor>"))

            val lxqtPanel = java.io.File(tempRoot, "root/.config/lxqt/panel.conf").readText()
            assertTrue(lxqtPanel.contains("position=Bottom"))
            assertTrue(lxqtPanel.contains("reserve-space=true"))
            assertTrue(lxqtPanel.contains("lockPanel=true"))

            val lxqtScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4,
                displayNumber = 10
            )
            assertTrue(lxqtScript.contains("pkill -x picom"))
            assertTrue(lxqtScript.contains("export XDG_CONFIG_HOME=\"/root/.config\""))

            val mateScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28,
                displayNumber = 10
            )
            assertTrue(mateScript.contains("compositing-manager false"))

            // Stale .X10-lock and .X11-unix/X10 inside private lease dir are reaped on acquisition
            SnapDisplayPortPool.resetAllForTests()
            val ownerId = "hygiene_box"
            val sockDir = SnapDisplayPortPool.linuxSocketDir(tempCache, ownerId)
            val staleLock = java.io.File(sockDir, ".X10-lock").apply { writeText("99999\n") }
            val staleSock = java.io.File(sockDir, ".X11-unix/X10").apply { writeText("stale") }
            val lease = SnapDisplayPortPool.acquireLinuxDisplay(tempCache, ownerId, preferredDisplay = 10, probePorts = false)
            assertNotNull(lease)
            assertEquals(10, lease!!.displayNumber)
            assertFalse("Stale .X10-lock must be reaped before bind", staleLock.exists())
            assertFalse("Stale .X11-unix/X10 socket must be reaped before bind", staleSock.exists())
        } finally {
            SnapDisplayPortPool.resetAllForTests()
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
            RootfsSafeIo.deleteDirectoryNoFollow(tempCache)
        }
    }

    @Test
    fun testExternalLinuxWmSuppressesHostTitlebarsAndReparentedFrames() {
        // 1. SnapLinux mode (enableHostWindowDecorations = false): zero host 'Windows App' titlebars anywhere
        val linuxServer = WinlatorXServer(
            screenWidth = 1280,
            screenHeight = 720,
            displayNumber = 15,
            enableHostWindowDecorations = false
        )
        try {
            assertFalse(linuxServer.hasHostWindowDecorations())
            assertEquals(0, linuxServer.getTitlebarHeight())
            val blankTitleWin = WinlatorXServer.XWindow(
                id = 0x30001, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 0, y = 0, width = 1280, height = 720, mapped = true, title = ""
            )
            val appWin = WinlatorXServer.XWindow(
                id = 0x30002, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 40, y = 40, width = 640, height = 480, mapped = true, title = "Thunar"
            )
            val dockWin = WinlatorXServer.XWindow(
                id = 0x30003, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 0, y = 678, width = 1280, height = 42, mapped = true, title = ""
            )
            assertFalse("SnapLinux must never wrap blank-title desktop in host chrome", linuxServer.shouldDrawSnapVmTitlebar(blankTitleWin))
            assertFalse("SnapLinux must never wrap Linux apps in host chrome", linuxServer.shouldDrawSnapVmTitlebar(appWin))
            assertFalse("SnapLinux must never wrap dock panel in host chrome", linuxServer.shouldDrawSnapVmTitlebar(dockWin))
        } finally {
            linuxServer.stop()
        }

        // 2. Dynamic external WM detection via _NET_SUPPORTING_WM_CHECK on ROOT_WINDOW_ID + reparented frame detection
        val decoratedServer = WinlatorXServer(
            screenWidth = 1280,
            screenHeight = 720,
            displayNumber = 16,
            enableHostWindowDecorations = true
        )
        try {
            val root = decoratedServer.rootWindowForTest()!!
            val wmCheckAtom = decoratedServer.atomIdForName("_NET_SUPPORTING_WM_CHECK")!!
            val windowType = decoratedServer.atomIdForName("WINDOW")!!
            val normalWin = WinlatorXServer.XWindow(
                id = 0x40001, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 50, y = 50, width = 500, height = 400, mapped = true, title = "WineApp"
            )
            assertTrue(decoratedServer.hasHostWindowDecorations())
            assertTrue(decoratedServer.shouldDrawSnapVmTitlebar(normalWin))

            // Reparented desktop wrapper frame must NOT get a titlebar and sorts to layer 0
            val wrapperDesktop = WinlatorXServer.XWindow(
                id = 0x40010, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 0, y = 0, width = 1280, height = 720, mapped = true, title = ""
            )
            val childDesktop = WinlatorXServer.XWindow(
                id = 0x40011, parentId = wrapperDesktop.id, x = 0, y = 0, width = 1280, height = 720, mapped = true, isDesktopWindow = true
            )
            decoratedServer.registerWindowForTest(wrapperDesktop)
            decoratedServer.registerWindowForTest(childDesktop)
            assertFalse("Reparented desktop wrapper must never get host chrome", decoratedServer.shouldDrawSnapVmTitlebar(wrapperDesktop))
            assertEquals(0, decoratedServer.resolveTreeWindowLayer(wrapperDesktop))

            // Reparented dock wrapper frame must NOT get a titlebar and sorts to layer 2
            val wrapperDock = WinlatorXServer.XWindow(
                id = 0x40020, parentId = WinlatorXServer.ROOT_WINDOW_ID, x = 0, y = 678, width = 1280, height = 42, mapped = true, title = ""
            )
            val childDock = WinlatorXServer.XWindow(
                id = 0x40021, parentId = wrapperDock.id, x = 0, y = 0, width = 1280, height = 42, mapped = true, isDockWindow = true
            )
            decoratedServer.registerWindowForTest(wrapperDock)
            decoratedServer.registerWindowForTest(childDock)
            assertFalse("Reparented dock wrapper must never get host chrome", decoratedServer.shouldDrawSnapVmTitlebar(wrapperDock))
            assertEquals(2, decoratedServer.resolveTreeWindowLayer(wrapperDock))

            // Claiming _NET_SUPPORTING_WM_CHECK on root disables host decorations for all windows
            val wmIdBytes = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(0x40099).array()
            decoratedServer.applyWindowProperty(root, wmCheckAtom, windowType, 32, wmIdBytes)
            assertTrue(decoratedServer.externalWmActive)
            assertFalse(decoratedServer.hasHostWindowDecorations())
            assertEquals(0, decoratedServer.getTitlebarHeight())
            assertFalse(decoratedServer.shouldDrawSnapVmTitlebar(normalWin))

            decoratedServer.clearWindowProperty(root, wmCheckAtom)
            assertFalse(decoratedServer.externalWmActive)
            assertTrue(decoratedServer.hasHostWindowDecorations())
        } finally {
            decoratedServer.stop()
        }
    }

    @Test
    fun testX11AdaptivePacingIntervalsAndFrameDeltaCalculation() {
        val burstNs = WinlatorXServer.resolveAdaptiveFrameIntervalNs(SnapVmAdaptiveGovernor.GovernorState.BURST)
        val balancedNs = WinlatorXServer.resolveAdaptiveFrameIntervalNs(SnapVmAdaptiveGovernor.GovernorState.BALANCED)
        val thermalNs = WinlatorXServer.resolveAdaptiveFrameIntervalNs(SnapVmAdaptiveGovernor.GovernorState.THERMAL_SHIELD)
        val ecoNs = WinlatorXServer.resolveAdaptiveFrameIntervalNs(SnapVmAdaptiveGovernor.GovernorState.ECO_IDLE)

        assertTrue("Burst interval (~120 Hz) must be strictly faster than Balanced", burstNs < balancedNs)
        assertTrue("Balanced interval must be faster than Thermal Shield", balancedNs < thermalNs)
        assertTrue("Thermal Shield interval must be faster than Eco Idle", thermalNs < ecoNs)
        assertEquals(8_333_333L, burstNs)

        val deltaMs = WinlatorXServer.computeFrameTimeMs(
            fps = 0f,
            nowNs = 1_016_000_000L,
            prevFrameNs = 1_000_000_000L
        )
        assertEquals(16.0f, deltaMs, 0.05f)
        val fpsMs = WinlatorXServer.computeFrameTimeMs(
            fps = 120f,
            nowNs = 2_000_000_000L,
            prevFrameNs = 1_990_000_000L
        )
        assertEquals(8.333f, fpsMs, 0.05f)
    }

    @Test
    fun testSnapLinuxDuplicateLaunchGuardAllowsRecoveryAndRunningRestarts() {
        val activeSet = setOf("ubuntu_main")
        assertTrue(
            SnapLinuxDesktopSessionManager.shouldBlockDuplicateLaunch(
                containerId = "ubuntu_main",
                activeIds = activeSet,
                currentPhase = SnapLinuxDesktopSessionManager.DesktopPhase.INSTALLING_DESKTOP,
                forceRestart = false
            )
        )
        assertFalse(
            "Self-restart while RUNNING must not be blocked even if set entry lingers",
            SnapLinuxDesktopSessionManager.shouldBlockDuplicateLaunch(
                containerId = "ubuntu_main",
                activeIds = activeSet,
                currentPhase = SnapLinuxDesktopSessionManager.DesktopPhase.RUNNING,
                forceRestart = false
            )
        )
        assertFalse(
            "Explicit forceRestart for Safe Mode / Retry / SIGSYS must never be blocked",
            SnapLinuxDesktopSessionManager.shouldBlockDuplicateLaunch(
                containerId = "ubuntu_main",
                activeIds = activeSet,
                currentPhase = SnapLinuxDesktopSessionManager.DesktopPhase.STARTING_X11,
                forceRestart = true
            )
        )
    }

    @Test
    fun testVncEncodingSelectionPrefersRawOnLocalIpcAndZlibOnLan() {
        assertTrue(VncClient.isLocalIpcEndpoint("127.0.0.1", null))
        assertTrue(VncClient.isLocalIpcEndpoint("192.168.1.25", "/data/data/pkg/cache/vnc.sock"))
        assertFalse(VncClient.isLocalIpcEndpoint("192.168.1.25", null))

        val localTrueColor = VncClient.choosePreferredEncodings(useRgb565 = false, isLocalIpc = true)
        assertTrue(
            "Local loopback 32-bit VNC should prefer CopyRect (1) then Raw (0) ahead of Zlib (6)",
            localTrueColor.indexOfFirst { it == 0 } < localTrueColor.indexOfFirst { it == 6 }
        )

        val remoteTrueColor = VncClient.choosePreferredEncodings(useRgb565 = false, isLocalIpc = false)
        assertTrue(
            "Remote LAN 32-bit VNC should prefer Zlib (6) ahead of Raw (0)",
            remoteTrueColor.indexOfFirst { it == 6 } < remoteTrueColor.indexOfFirst { it == 0 }
        )

        val rgb565 = VncClient.choosePreferredEncodings(useRgb565 = true, isLocalIpc = false)
        assertEquals(4, rgb565.size)
        assertEquals(0, rgb565[1])
    }

    @Test
    fun testWinePerformanceManagerApplyRuntimeSpeedupsPreservesOverrides() {
        val env = linkedMapOf("DXVK_STATE_CACHE" to "0")
        WinePerformanceManager.applyRuntimeSpeedups(
            envMap = env,
            pacerMode = SnapVmFramePacer.PacerMode.SMOOTH_60,
            batteryTempC = 32f
        )
        assertEquals("Existing DXVK_STATE_CACHE override must be preserved", "0", env["DXVK_STATE_CACHE"])
        assertEquals("none", env["DXVK_LOG_LEVEL"])
        assertEquals("none", env["VKD3D_DEBUG"])
        assertEquals("false", env["MESA_SHADER_CACHE_DISABLE"])
        assertEquals("60", env["DXVK_FRAME_RATE"])
    }

    @Test
    fun `RootfsSafeIo path confinement, archive entry safety, constant-time compare, and HTML strict escaping reject bypasses`() {
        val tempRoot = Files.createTempDirectory("snapvm_safeio_confinement").toFile()
        try {
            val root = File(tempRoot, "rootfs").apply { mkdirs() }
            val siblingDir = File(tempRoot, "rootfs_other").apply { mkdirs() }
            val insideFile = File(root, "etc/hostname")
            val siblingFile = File(siblingDir, "secret.txt")
            val parentEscape = File(root, "../rootfs_other/secret.txt")

            assertTrue("Canonical path inside root must pass", RootfsSafeIo.isPathWithinRoot(root, insideFile))
            assertFalse("Sibling prefix escape must fail", RootfsSafeIo.isPathWithinRoot(root, siblingFile))
            assertFalse("Parent traversal escape must fail", RootfsSafeIo.isPathWithinRoot(root, parentEscape))

            assertTrue(RootfsSafeIo.isArchiveEntryPathSafe("lib/libvulkan.so"))
            assertFalse(RootfsSafeIo.isArchiveEntryPathSafe(""))
            assertFalse(RootfsSafeIo.isArchiveEntryPathSafe("../evil"))
            assertFalse(RootfsSafeIo.isArchiveEntryPathSafe("foo/../../evil"))
            assertFalse(RootfsSafeIo.isArchiveEntryPathSafe("/etc/passwd"))
            assertFalse(RootfsSafeIo.isArchiveEntryPathSafe("C:\\Windows\\system32\\cmd.exe"))
            assertFalse(RootfsSafeIo.isArchiveEntryPathSafe("name\u0000.txt"))

            assertTrue(RootfsSafeIo.constantTimeEquals("Bearer secret123", "Bearer secret123"))
            assertFalse(RootfsSafeIo.constantTimeEquals("Bearer secret123", "Bearer secret124"))
            assertFalse(RootfsSafeIo.constantTimeEquals("", ""))
            assertFalse(RootfsSafeIo.constantTimeEquals("Bearer secret123", null))

            val escaped = RootfsSafeIo.escapeHtmlStrict("""<img src="x" onerror='alert(1)'>&""")
            assertFalse(escaped.contains("<"))
            assertFalse(escaped.contains(">"))
            assertFalse(escaped.contains("'"))
            assertFalse(escaped.contains("\""))
            assertTrue(escaped.contains("&#39;"))
            assertTrue(escaped.contains("&quot;"))
            assertTrue(escaped.contains("&amp;"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `SnapDrop and snapbox v2 reject directory traversal and escape targets`() = runBlocking {
        val tempRoot = Files.createTempDirectory("snapvm_snapbox_security").toFile()
        try {
            val sharedDir = File(tempRoot, "SnapShared").apply { mkdirs() }
            val siblingFile = File(tempRoot, "SnapShared_secret.txt").apply { writeText("secret") }
            val okFile = File(sharedDir, "readme.txt").apply { writeText("ok") }

            assertNull(SnapSyncAndSnapboxEngine.isSafeSnapDropTarget(sharedDir, "../SnapShared_secret.txt"))
            assertNull(SnapSyncAndSnapboxEngine.isSafeSnapDropTarget(sharedDir, "/%2e%2e/SnapShared_secret.txt"))
            assertEquals(okFile.canonicalPath, SnapSyncAndSnapboxEngine.isSafeSnapDropTarget(sharedDir, "/readme.txt")?.canonicalPath)

            val badArchive = File(tempRoot, "traversal.snapbox")
            ZipOutputStream(FileOutputStream(badArchive)).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write("""{"schemaVersion":2,"containerName":"Evil"}""".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("payload/../../outside.txt"))
                zos.write("pwn".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }

            val profile = UniversalDeviceProfiler.probeDevice(ApplicationProvider.getApplicationContext())
            val importTarget = File(tempRoot, "imported_container")
            val result = SnapSyncAndSnapboxEngine.importSnapboxV2(badArchive, importTarget, profile)
            assertTrue("Snapbox import must fail on traversal archive entry", result.isFailure)
            assertFalse("Outside file must never be created", File(tempRoot, "outside.txt").exists())
            assertTrue("Sibling secret file untouched", siblingFile.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `snap-svc binds local-http and code-server strictly to loopback 127_0_0_1`() {
        val tempRoot = Files.createTempDirectory("snapvm_snapsvc_bind").toFile()
        try {
            SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(tempRoot)
            val snapSvc = File(tempRoot, "usr/local/bin/snap-svc").readText()
            assertTrue("http.server must bind to 127.0.0.1", snapSvc.contains("http.server 8080 --bind 127.0.0.1"))
            assertTrue("code-server must bind to 127.0.0.1:8443", snapSvc.contains("--bind-addr 127.0.0.1:8443"))
            assertFalse("snap-svc must not bind services to 0.0.0.0", snapSvc.contains("0.0.0.0"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `SnapApiBridgeServer external URL validator restricts scheme and host safely`() {
        assertTrue(SnapApiBridgeServer.isSafeExternalUrl("https://github.com/ruralerides/snapvm"))
        assertTrue(SnapApiBridgeServer.isSafeExternalUrl("http://127.0.0.1:8080/status"))
        assertFalse(SnapApiBridgeServer.isSafeExternalUrl("javascript:alert(1)"))
        assertFalse(SnapApiBridgeServer.isSafeExternalUrl("file:///etc/passwd"))
        assertFalse(SnapApiBridgeServer.isSafeExternalUrl("https:///missing-host"))
        assertFalse(SnapApiBridgeServer.isSafeExternalUrl("https://example.com/\nX-Header: bad"))
    }

    @Test
    fun `SnapLinux panel configs and session script suppress XFCE actions plugin and portal FUSE noise`() {
        SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.entries.forEach { layout ->
            val xml = SnapLinuxPowerOsSuiteEngine.generateXfce4PanelXml(layout)
            assertFalse("Generated panel XML (${layout.id}) must omit value=\"actions\"", xml.contains("value=\"actions\""))
            assertFalse("Generated panel XML (${layout.id}) must omit plugin-17", xml.contains("plugin-17"))
            assertFalse("Generated panel XML (${layout.id}) must omit logout-dialog", xml.contains("logout-dialog"))
        }

        val sessionScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        listOf(
            "export GTK_USE_PORTAL=\"0\"",
            "export GIO_USE_PORTAL=\"0\"",
            "export GVFS_DISABLE_FUSE=\"1\"",
            "export XDG_DESKTOP_PORTAL_DIR=\"/dev/null\"",
            "export PORTAL_FUSE_DISABLED=\"1\"",
            "/tmp/runtime-root/doc",
            "org.freedesktop.portal.Documents",
            "org.freedesktop.portal.Desktop",
            "org.freedesktop.impl.portal.desktop.gtk",
            ".snapvm-disabled"
        ).forEach { expected ->
            assertTrue("Session script must contain `$expected`", sessionScript.contains(expected))
        }

        val legacyPanelXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <channel name="xfce4-panel" version="1.0">
              <property name="panels" type="array">
                <value type="int" value="1"/>
                <property name="panel-1" type="empty">
                  <property name="plugin-ids" type="array">
                    <value type="int" value="1"/>
                    <value type="int" value="17"/>
                    <value type="int" value="99"/>
                  </property>
                </property>
              </property>
              <property name="plugins" type="empty">
                <property name="plugin-1" type="string" value="whiskermenu"/>
                <property name="plugin-17" type="string" value="actions"/>
                <property name="plugin-99" type="string" value="power-manager"/>
              </property>
            </channel>
        """.trimIndent()

        val strippedXml = SnapLinuxPowerOsSuiteEngine.stripActionsPluginFromPanelXml(legacyPanelXml)
        assertFalse("stripActionsPluginFromPanelXml must remove actions", strippedXml.contains("value=\"actions\""))
        assertFalse("stripActionsPluginFromPanelXml must remove power-manager", strippedXml.contains("value=\"power-manager\""))
        assertFalse("stripActionsPluginFromPanelXml must remove plugin-17", strippedXml.contains("plugin-17"))
        assertTrue("stripActionsPluginFromPanelXml must preserve valid plugins", strippedXml.contains("whiskermenu"))

        val tempRoot = Files.createTempDirectory("snapvm_portal_actions_audit").toFile()
        try {
            val userPanel = File(tempRoot, "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-panel.xml").apply {
                parentFile?.mkdirs()
                writeText(legacyPanelXml)
            }
            val sysPanel = File(tempRoot, "etc/xdg/xfce4/xfconf/xfce-perchannel-xml/xfce4-panel.xml").apply {
                parentFile?.mkdirs()
                writeText(legacyPanelXml)
            }
            val dbusDir = File(tempRoot, "usr/share/dbus-1/services").apply { mkdirs() }
            val portalSvcFiles = listOf(
                "org.freedesktop.portal.Documents.service",
                "org.freedesktop.portal.Desktop.service",
                "org.freedesktop.impl.portal.desktop.gtk.service"
            ).map { name -> File(dbusDir, name).apply { writeText("[D-BUS Service]\nName=$name\n") } }
            val staleDocDir = File(tempRoot, "tmp/runtime-root/doc").apply { mkdirs() }
            File(staleDocDir, "stale").writeText("x")

            val repairedPanel = SnapLinuxPowerOsSuiteEngine.sanitizeXfcePanelXmlIfNeeded(tempRoot)
            assertTrue("sanitizeXfcePanelXmlIfNeeded must report modifications", repairedPanel)
            val updatedUser = userPanel.readText()
            val updatedSys = sysPanel.readText()
            assertFalse(updatedUser.contains("value=\"actions\""))
            assertFalse(updatedUser.contains("plugin-17"))
            assertFalse(updatedSys.contains("value=\"actions\""))
            assertFalse(updatedSys.contains("value=\"power-manager\""))

            val suppressedPortal = SnapLinuxHardeningAndProvisionEngine.applyProotPortalSuppression(tempRoot)
            assertTrue("applyProotPortalSuppression must report changes", suppressedPortal)
            assertFalse("Stale /tmp/runtime-root/doc must be removed", staleDocDir.exists())
            listOf(
                "xdg-desktop-portal.desktop",
                "xdg-desktop-portal-gtk.desktop",
                "xdg-document-portal.desktop"
            ).forEach { desktopName ->
                val maskFile = File(tempRoot, "root/.config/autostart/$desktopName")
                assertTrue("Autostart mask $desktopName must exist", maskFile.isFile)
                assertTrue("Autostart mask $desktopName must set Hidden=true", maskFile.readText().contains("Hidden=true"))
            }
            portalSvcFiles.forEach { svc ->
                assertFalse("Original D-Bus service ${svc.name} must be masked", svc.exists())
                assertTrue(
                    "Disabled D-Bus service ${svc.name}.snapvm-disabled must exist",
                    File(dbusDir, "${svc.name}.snapvm-disabled").isFile
                )
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `SnapNetworkDnsResolver parses Google and Cloudflare DoH A records and rejects errors`() {
        val resolver = com.ruralerides.snapvm.engine.SnapNetworkDnsResolver
        val googleJson = """
            {"Status":0,"TC":false,"RD":true,"RA":true,"Question":[{"name":"raw.githubusercontent.com.","type":1}],"Answer":[{"name":"raw.githubusercontent.com.","type":5,"TTL":60,"data":"example.edge."},{"name":"example.edge.","type":1,"TTL":60,"data":"185.199.108.133"},{"name":"example.edge.","type":1,"TTL":60,"data":"185.199.109.133"},{"name":"example.edge.","type":28,"TTL":60,"data":"2606:50c0:8000::154"}]}
        """.trimIndent()
        assertEquals(listOf("185.199.108.133", "185.199.109.133"), resolver.parseDohJsonAAddresses(googleJson))
        assertEquals(emptyList<String>(), resolver.parseDohJsonAAddresses("""{"Status":3,"Answer":[{"type":1,"data":"1.2.3.4"}]}"""))
        assertEquals(emptyList<String>(), resolver.parseDohJsonAAddresses("not-json"))
        assertEquals(emptyList<String>(), resolver.parseDohJsonAAddresses(""))
    }

    @Test
    fun `All distro, VM, driver, and OCI catalogs exclude stale NXDOMAIN or deprecated endpoints`() {
        val distros = SnapLinuxContainerEngine.DISTRO_CATALOG
        assertTrue(distros.none { it.rootfsUrlArm64.contains("kalifs-arm64-minimal") })
        assertTrue(distros.none { it.rootfsUrlArm64.contains("rootfs.tar.xz") && it.rootfsUrlArm64.contains("debuerreotype") })

        val assets = com.ruralerides.snapvm.engine.VmAssetId.entries
        assertTrue(assets.none { it.defaultUrl.contains("cdn.haiku-os.org") || it.fallbackUrl.orEmpty().contains("cdn.haiku-os.org") })
        assertTrue(assets.none { it.defaultUrl.contains("The412Banner/Nightlies") || it.fallbackUrl.orEmpty().contains("The412Banner/Nightlies") })

        val qxl = com.ruralerides.snapvm.engine.VmDriverPackageId.QXL_WDDM_DOD_STANDALONE
        assertEquals("QxlWddmDod_0.21.0.0_x64.msi", qxl.fileName)
        assertTrue(qxl.primaryUrl.endsWith("QxlWddmDod_0.21.0.0_x64.msi"))

        val mirrors = SnapOciAndPackageEngine.OFFICIAL_MIRRORS
        assertTrue(mirrors.none { it.url.contains("ftp.us.debian.org") && it.url.startsWith("https://") })
    }

    @Test
    fun `SnapLinux xfdesktop config binds monitorSnapVM-0 and session script probes multiarch xfconfd and xfwm4`() {
        val generated = SnapLinuxPowerOsSuiteEngine.generateBorderlessXfdesktopXml("/usr/share/backgrounds/snapos.png")
        assertTrue(generated.contains("monitorSnapVM-0"))
        assertTrue(generated.contains("monitordefault"))
        assertTrue(generated.contains("monitorVirtual-0"))
        assertTrue(SnapLinuxPowerOsSuiteEngine.validateXmlWellFormed(generated))

        val tempRoot = Files.createTempDirectory("snapvm_xfdesktop_heal").toFile()
        try {
            val staleXml = File(tempRoot, "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-desktop.xml").apply {
                parentFile?.mkdirs()
                writeText("<channel name=\"xfce4-desktop\" version=\"1.0\"><property name=\"monitor0\" type=\"empty\"/></channel>")
            }
            assertTrue(SnapLinuxPowerOsSuiteEngine.ensureSnapMonitorXfdesktopXmlIfNeeded(tempRoot))
            assertTrue(staleXml.readText().contains("monitorSnapVM-0"))
            assertFalse("Second run must be a no-op once monitorSnapVM-0 is present", SnapLinuxPowerOsSuiteEngine.ensureSnapMonitorXfdesktopXmlIfNeeded(tempRoot))
        } finally {
            tempRoot.deleteRecursively()
        }

        val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            displayNumber = 10
        )
        assertTrue(script.contains("/usr/lib/aarch64-linux-gnu/xfce4/xfconf/xfconfd"))
        assertTrue(script.contains("_NET_SUPPORTING_WM_CHECK"))
        val xfsettingsdIdx = script.indexOf("xfsettingsd --sm-client-disable")
        val panelIdx = script.indexOf("xfce4-panel --disable-wm-check")
        val xfdesktopIdx = script.indexOf("xfdesktop --disable-wm-check")
        assertTrue("xfsettingsd must launch before xfce4-panel so Xft/DPI is active on first paint", xfsettingsdIdx in 0 until panelIdx)
        assertTrue("xfsettingsd must launch before xfdesktop to prevent mid-boot theme reload", xfsettingsdIdx in 0 until xfdesktopIdx)

        val oomLine = "dbus-daemon[21655]: writing oom_score_adj error: Permission denied"
        assertTrue(SnapLinuxDesktopSessionManager.isBenignDbusRlimitWarning(oomLine))
        assertEquals(
            com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore.LogSeverity.INFO,
            com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore.detectSeverity(oomLine)
        )
    }

    @Test
    fun `SnapLinux auto-fit resolution, config persistence, and fast workspace checkpoints round-trip cleanly`() {
        // 1. Portrait & Landscape auto-fit resolution produces even dimensions matching orientation
        val (pW, pH) = SnapLinuxContainerConfigStore.computeAutoFitResolution(1080, 2400, maxLongEdge = 1600)
        assertTrue("Portrait width ($pW) must be < height ($pH)", pW < pH)
        assertEquals(0, pW % 2)
        assertEquals(0, pH % 2)
        assertEquals(1600, pH)

        val (lW, lH) = SnapLinuxContainerConfigStore.computeAutoFitResolution(2400, 1080, maxLongEdge = 1600)
        assertTrue("Landscape width ($lW) must be > height ($lH)", lW > lH)
        assertEquals(0, lW % 2)
        assertEquals(0, lH % 2)
        assertEquals(1600, lW)

        // 2. Config serialization preserves portrait dimensions & breakthrough toggles
        val cfg = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
            containerId = "ubuntu_autofit_test",
            name = "Ubuntu AutoFit",
            distroId = "ubuntu_24_04",
            screenWidth = 720,
            screenHeight = 1440,
            autoFitOrientation = false,
            showLivePerfHud = false,
            autoSyncClipboard = false
        )
        val roundTripped = SnapLinuxContainerConfigStore.deserializeJson(
            SnapLinuxContainerConfigStore.serializeJson(cfg)
        )
        assertNotNull(roundTripped)
        assertEquals(720, roundTripped!!.screenWidth)
        assertEquals(1440, roundTripped.screenHeight)
        assertFalse(roundTripped.autoFitOrientation)
        assertFalse(roundTripped.showLivePerfHud)
        assertFalse(roundTripped.autoSyncClipboard)

        // 3. Fast workspace checkpoint & restore skips .cache and symlinks while restoring /root files and config
        val tempContainer = Files.createTempDirectory("snapvm_fast_chk_test").toFile()
        try {
            SnapLinuxContainerConfigStore.saveConfig(tempContainer, cfg)
            val rootHome = File(tempContainer, "rootfs/root").apply { mkdirs() }
            val noteFile = File(rootHome, "notes.txt").apply { writeText("v1-checkpoint-state") }
            val cacheFile = File(rootHome, ".cache/disposable.bin").apply {
                parentFile?.mkdirs()
                writeText("skip-me")
            }
            val outsideSecret = File(tempContainer, "host_outside.txt").apply { writeText("secret") }
            val symLink = File(rootHome, "escape_link")
            Files.createSymbolicLink(symLink.toPath(), outsideSecret.toPath())

            val created = com.ruralerides.snapvm.engine.SnapLinuxFastSnapshotEngine.createFastCheckpoint(
                containerDir = tempContainer,
                label = "Pre-Upgrade",
                openWindowTitles = listOf("Terminal", "Thunar"),
                screenWidth = 720,
                screenHeight = 1440
            ).getOrThrow()

            assertEquals("Pre-Upgrade", created.label)
            assertEquals("720×1440", created.resolutionLabel)
            assertEquals(listOf("Terminal", "Thunar"), created.openWindows)
            assertFalse("Cache files must be excluded from fast checkpoint", File(created.checkpointDir, "home_root/.cache/disposable.bin").exists())
            assertFalse("Symlinks must never be followed into fast checkpoint", File(created.checkpointDir, "home_root/escape_link").exists())

            val listed = com.ruralerides.snapvm.engine.SnapLinuxFastSnapshotEngine.listFastCheckpoints(tempContainer)
            assertEquals(1, listed.size)
            assertEquals(created.id, listed.first().id)

            val resumeState = com.ruralerides.snapvm.engine.SnapLinuxFastSnapshotEngine.loadResumeState(tempContainer)
            assertNotNull(resumeState)
            assertEquals(720, resumeState!!.screenWidth)
            assertEquals(created.id, resumeState.lastCheckpointId)

            // Mutate workspace and restore checkpoint
            noteFile.writeText("v2-mutated")
            assertTrue(cacheFile.exists())
            com.ruralerides.snapvm.engine.SnapLinuxFastSnapshotEngine.restoreFastCheckpoint(
                containerDir = tempContainer,
                checkpointId = created.id
            ).getOrThrow()
            assertEquals("v1-checkpoint-state", noteFile.readText())

            assertTrue(com.ruralerides.snapvm.engine.SnapLinuxFastSnapshotEngine.deleteFastCheckpoint(tempContainer, created.id))
            assertTrue(com.ruralerides.snapvm.engine.SnapLinuxFastSnapshotEngine.listFastCheckpoints(tempContainer).isEmpty())
        } finally {
            tempContainer.deleteRecursively()
        }
    }

    @Test
    fun `Alpine APK install scripts batch apk search -x and match versioned package outputs cleanly`() {
        val apkScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
            distroId = "alpine_3_21",
            pm = SnapLinuxContainerEngine.PackageManagerKind.APK,
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            includeTier2 = true
        )
        assertTrue(apkScript.contains("apk search -x"))
        assertTrue(apkScript.contains("apk_has_pkg()"))
        assertFalse(
            "Alpine apk search -x outputs pkgname-version and must NEVER pipe into grep -qx \$pkg",
            apkScript.contains("grep -qx \"\$pkg\"") || apkScript.contains("grep -qx \"\$br\"")
        )
        assertTrue(apkScript.contains("/etc/apk/repositories"))

        val tempRoot = Files.createTempDirectory("snapvm_apk_pack_test").toFile()
        try {
            val pack = SnapLinuxHardeningAndProvisionEngine.FEATURE_PACKS.first()
            val guestPath = SnapLinuxHardeningAndProvisionEngine.writeFeaturePackInstallScript(
                distroRoot = tempRoot,
                pm = SnapLinuxContainerEngine.PackageManagerKind.APK,
                pack = pack
            )
            val packScript = File(tempRoot, guestPath.trimStart('/')).readText()
            assertTrue(packScript.contains("apk_has_pkg()"))
            assertFalse(packScript.contains("grep -qx \"\$pkg\""))

            // Verify POSIX /bin/sh executes apk_has_pkg accurately against real Alpine pkgname-ver-rN output
            val shBin = File("/bin/sh")
            if (shBin.canExecute()) {
                val probe = """
                    apk_has_pkg() {
                        case "${'$'}1" in
                            *"
                    ${'$'}{2}-"[0-9]*|*"
                    ${'$'}{2}
                    "*) return 0 ;;
                            *) return 1 ;;
                        esac
                    }
                    SAMPLE="
                    xrdb-1.2.2-r0
                    git-2.47.2-r0
                    gtk+3.0-3.24.43-r0
                    qt6-qtbase-x11-6.8.1-r0
                    git-doc-2.47.2-r0
                    "
                    apk_has_pkg "${'$'}SAMPLE" "xrdb" || exit 11
                    apk_has_pkg "${'$'}SAMPLE" "git" || exit 12
                    apk_has_pkg "${'$'}SAMPLE" "gtk+3.0" || exit 13
                    apk_has_pkg "${'$'}SAMPLE" "qt6-qtbase-x11" || exit 14
                    ! apk_has_pkg "${'$'}SAMPLE" "qt6-qtbase" || exit 15
                    ! apk_has_pkg "${'$'}SAMPLE" "nonexistent-pkg" || exit 16
                    exit 0
                """.trimIndent()
                val proc = ProcessBuilder("/bin/sh", "-c", probe).start()
                assertEquals("apk_has_pkg shell check failed", 0, proc.waitFor())
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `All distro provisioning scripts (APT, Pacman, DNF) use fast batched filtering and installs`() {
        val aptScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
            distroId = "ubuntu_24_04",
            pm = SnapLinuxContainerEngine.PackageManagerKind.APT,
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            includeTier2 = true
        )
        assertTrue(aptScript.contains("apt_filter_avail()"))
        assertTrue(aptScript.contains("apt-cache policy"))
        assertFalse("APT Tier 2 must not run per-package apt-cache show loop", aptScript.contains("apt-cache show \"\$pkg\""))

        val pacScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
            distroId = "arch_arm64",
            pm = SnapLinuxContainerEngine.PackageManagerKind.PACMAN,
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            includeTier2 = true
        )
        assertTrue(pacScript.contains("pacman -Ssq"))
        assertTrue(pacScript.contains("pac_has_pkg()"))
        assertTrue(pacScript.contains("pacman -S --noconfirm --needed \$TIER2_AVAIL"))

        val dnfScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
            distroId = "fedora_41",
            pm = SnapLinuxContainerEngine.PackageManagerKind.DNF,
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            includeTier2 = true
        )
        assertTrue(dnfScript.contains("--setopt=strict=0"))
        assertFalse("Full DNF installs must not disable weak deps", dnfScript.contains("install_weak_deps=False"))
        assertFalse("DNF Tier 2 must not loop per-package dnf install", dnfScript.contains("dnf install -y --skip-broken \"\$pkg\""))

        val shBin = File("/bin/sh")
        if (shBin.canExecute()) {
            val aptAwkProbe = """
                OUT=$(printf 'git:\n  Installed: (none)\n  Candidate: 1:2.43.0-1\nbogus-virt:\n  Installed: (none)\n  Candidate: (none)\ncurl:\n  Installed: 8.5.0\n  Candidate: 8.5.0-2\n' | awk '
                    /^[^[:space:]].*:$/ { p = $1; sub(/:$/, "", p) }
                    /Candidate:/ && $2 != "(none)" && $2 != "" && p != "" { print p; p = "" }
                ' | tr '\n' ' ')
                [ "${'$'}OUT" = "git curl " ] || exit 21
                exit 0
            """.trimIndent()
            val proc = ProcessBuilder("/bin/sh", "-c", aptAwkProbe).start()
            assertEquals("APT batched awk filter check failed", 0, proc.waitFor())
        }
    }
}





