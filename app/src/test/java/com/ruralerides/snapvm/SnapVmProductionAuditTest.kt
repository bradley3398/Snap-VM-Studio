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
import com.ruralerides.snapvm.engine.ProtonRuntimeAuditor
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineContainerProcessManager
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WineFileExtensionRegistry
import com.ruralerides.snapvm.engine.WineLaunchSpecBuilder
import com.ruralerides.snapvm.engine.WineRuntimeDoctor
import com.ruralerides.snapvm.engine.WineRuntimeElfValidator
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
        dtNeeded: List<String> = emptyList()
    ): ByteArray {
        val strTabBytes = ByteArray(512)
        val neededOffsets = mutableListOf<Int>()
        var strPos = 1 // byte 0 is null
        for (lib in dtNeeded) {
            neededOffsets.add(strPos)
            val b = lib.toByteArray(Charsets.US_ASCII)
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
        buf.putLong(curPh + 48, 0x1000L)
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
            val env = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mutableMapOf("LD_LIBRARY_PATH" to sysrootLib.absolutePath),
                filesDir = tempRoot,
                wineRootfs = protonRoot,
                nativeLibraryDir = tempRoot.absolutePath,
                prefixDir = prefixDir,
                isWinebootInit = false,
                preferAbstractUnixDisplay = true
            )
            assertEquals(":0", env["DISPLAY"])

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

            // WINEDEBUG helper must enforce err+x11drv and err+module
            val sanitizedDebug = WineLaunchSpecBuilder.ensureX11AndModuleDebugChannels("-all,-x11drv,fixme-all")
            assertTrue(sanitizedDebug.contains("err+x11drv"))
            assertTrue(sanitizedDebug.contains("err+module"))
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
            assertNotNull(diag.warningMessage)
            assertTrue(diag.warningMessage!!.contains("/system/bin/linker64"))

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
}
