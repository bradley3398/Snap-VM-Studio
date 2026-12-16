package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.WineBuiltinExeCatalog
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineDllCatalog
import com.ruralerides.snapvm.engine.WineFileExtensionRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WineEnvironmentExpansionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `WineContainerConfig buildRuntimeEnvironment and upsertWineUserReg emit new Wine DLL, graphics, audio, and file association settings`() {
        val filesDir = tempFolder.newFolder("files")
        val prefixDir = File(filesDir, "wine_prefix_vm_406").apply { mkdirs() }
        val cacheDir = File(filesDir, "cache").apply { mkdirs() }

        // Default config preserves WINEDEBUG guard
        val defaultCfg = WineContainerConfig(containerId = 405, name = "Default Debug Guard")
        assertEquals("err+all,fixme-all,warn-all", defaultCfg.resolveWineDebugChannels())
        val defaultEnv = defaultCfg.buildRuntimeEnvironment(
            baseEnv = linkedMapOf(),
            cacheDir = cacheDir,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64"
        )
        assertEquals("err+all,fixme-all,warn-all", defaultEnv["WINEDEBUG"])

        // Expanded config emits all environment overrides
        val customCfg = WineContainerConfig(
            containerId = 406,
            name = "Expanded Wine Runtime",
            wineLocale = "en_US.UTF-8",
            wineDebugChannelPreset = "DLL_LOAD",
            d3dRendererBackend = "vulkan",
            anisotropicFilteringLevel = 8,
            multisamplingEnabled = true,
            maxShaderModel = 4,
            alwaysOffscreen = true,
            audioSampleRateHz = 48000,
            audioBufferMs = 45,
            audioChannels = "stereo",
            mouseWarpOverride = "force",
            captureMouseInFullscreen = true,
            windowDecorationsEnabled = false,
            enableFileAssociationsInReg = true,
            enableLargeAddressAware = true,
            enableStagingWriteCopy = true,
            hideWineExports = true,
            heapDelayFree = true,
            box64AvxLevel = 2,
            box64Mmap32 = true,
            box64MaxCpuCores = 4,
            customDllOverrides = linkedMapOf(
                "vcruntime140" to "native,builtin",
                "msvcp140" to "native,builtin",
                "nvapi64" to "disabled"
            )
        )
        val env = customCfg.buildRuntimeEnvironment(
            baseEnv = linkedMapOf(),
            cacheDir = cacheDir,
            nativeLibraryDir = "/data/app/snapvm/lib/arm64"
        )
        assertEquals("en_US.UTF-8", env["LC_ALL"])
        assertEquals("en_US.UTF-8", env["LANG"])
        assertEquals("+loaddll,err+all", env["WINEDEBUG"])
        assertEquals("8", env["DXVK_FILTER_ANISOTROPY"])
        assertEquals("renderer=vulkan", env["WINE_D3D_CONFIG"])
        assertEquals("45", env["PULSE_LATENCY_MSEC"])
        assertEquals("2", env["BOX64_AVX"])
        assertEquals("1", env["BOX64_MMAP32"])
        assertEquals("4", env["BOX64_MAXCPU"])
        assertEquals("1", env["WINE_LARGE_ADDRESS_AWARE"])
        assertEquals("1", env["WINE_SIMULATE_WRITECOPY"])
        assertEquals("1", env["WINE_HIDE_WINE_EXPORTS"])
        assertEquals("1", env["WINE_HEAP_DELAY_FREE"])
        val dllOverrides = env["WINEDLLOVERRIDES"].orEmpty()
        assertTrue(dllOverrides.contains("vcruntime140=n,b"))
        assertTrue(dllOverrides.contains("msvcp140=n,b"))
        assertTrue(dllOverrides.contains("nvapi64=d"))

        // Zero pre-boot .reg writes: upsertWineUserReg does not create user.reg until system.reg >= 50 KB #arch=win64
        val preBootUserReg = WineContainerConfigStore.upsertWineUserReg(prefixDir, customCfg, virtualDesktopEnabled = false)
        assertFalse(preBootUserReg.exists())

        // upsertWineUserReg writes Direct3D, DirectSound, X11 Driver, DllOverrides, and Software\Classes file associations once system.reg is healthy
        File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + "A".repeat(55_000))
        val userReg = WineContainerConfigStore.upsertWineUserReg(prefixDir, customCfg, virtualDesktopEnabled = false)
        val regText = userReg.readText()
        assertTrue(regText.contains("[Software\\\\Wine\\\\DllOverrides]"))
        assertTrue(regText.contains("\"vcruntime140\"=\"native,builtin\""))
        assertTrue(regText.contains("\"nvapi64\"=\"\""))
        assertTrue(regText.contains("[Software\\\\Wine\\\\DirectSound]"))
        assertTrue(regText.contains("\"DefaultSampleRate\"=\"48000\""))
        assertTrue(regText.contains("\"MaxShaderModelVS\"=dword:00000004"))
        assertTrue(regText.contains("\"AlwaysOffscreen\"=\"enabled\""))
        assertTrue(regText.contains("\"GrabFullscreen\"=\"Y\""))
        assertTrue(regText.contains("\"Decorated\"=\"N\""))
        assertTrue(regText.contains("[Software\\\\Classes\\\\.msi]"))
        assertTrue(regText.contains("[Software\\\\Classes\\\\.reg]"))

        // Disabling enableFileAssociationsInReg strips Software\Classes association sections cleanly
        val noAssocReg = WineContainerConfigStore.upsertWineUserReg(
            prefixDir,
            customCfg.copy(enableFileAssociationsInReg = false),
            virtualDesktopEnabled = false
        )
        assertFalse(noAssocReg.readText().contains("[Software\\\\Classes\\\\.msi]"))
    }

    @Test
    fun `WineFileExtensionRegistry routes all Wine file extensions and scans installed prefix DLLs and EXEs`() {
        val reg = WineFileExtensionRegistry
        assertEquals(listOf("msiexec.exe", "/i", "E:\\setup.msi", "/qb", "/norestart"), reg.buildLaunchTokensForTarget("E:\\setup.msi"))
        assertEquals(listOf("msiexec.exe", "/p", "E:\\patch.msp", "/qb", "/norestart"), reg.buildLaunchTokensForTarget("E:\\patch.msp"))
        assertEquals(listOf("regedit.exe", "/S", "E:\\tweaks.reg"), reg.buildLaunchTokensForTarget("E:\\tweaks.reg"))
        assertEquals(listOf("control.exe", "joy.cpl"), reg.buildLaunchTokensForTarget("joy.cpl"))
        assertEquals(listOf("cmd.exe", "/c", "E:\\run.bat"), reg.buildLaunchTokensForTarget("E:\\run.bat"))
        assertEquals(listOf("cmd.exe", "/c", "E:\\build.cmd"), reg.buildLaunchTokensForTarget("E:\\build.cmd"))
        assertEquals(listOf("wscript.exe", "E:\\script.vbs"), reg.buildLaunchTokensForTarget("E:\\script.vbs"))
        assertEquals(listOf("mshta.exe", "E:\\panel.hta"), reg.buildLaunchTokensForTarget("E:\\panel.hta"))
        assertEquals(listOf("hh.exe", "E:\\manual.chm"), reg.buildLaunchTokensForTarget("E:\\manual.chm"))
        assertEquals(listOf("winhlp32.exe", "E:\\old.hlp"), reg.buildLaunchTokensForTarget("E:\\old.hlp"))
        assertEquals(
            listOf("rundll32.exe", "setupapi.dll,InstallHinfSection", "DefaultInstall", "128", "E:\\driver.inf"),
            reg.buildLaunchTokensForTarget("E:\\driver.inf")
        )
        assertEquals(listOf("regsvr32.exe", "E:\\plugin.dll"), reg.buildLaunchTokensForTarget("E:\\plugin.dll"))
        assertEquals(listOf("regsvr32.exe", "E:\\grid.ocx"), reg.buildLaunchTokensForTarget("E:\\grid.ocx"))
        assertEquals(listOf("cmd.exe", "/c", "start", "", "E:\\game.lnk"), reg.buildLaunchTokensForTarget("E:\\game.lnk"))
        assertEquals(listOf("notepad.exe", "E:\\dxvk.ini"), reg.buildLaunchTokensForTarget("E:\\dxvk.ini"))
        assertEquals(listOf("E:\\stars.scr", "/s"), reg.buildLaunchTokensForTarget("E:\\stars.scr"))
        assertEquals(listOf("cmd.exe", "/k", "ver"), reg.buildLaunchTokensForTarget("cmd.exe /k ver"))

        assertTrue(WineDllCatalog.ALL_DLLS.size >= 85)
        assertTrue(WineBuiltinExeCatalog.ALL_EXES.size >= 50)
        assertTrue(reg.ALL_EXTENSIONS.size >= 50)

        // Verify live prefix/rootfs DLL and EXE scanners
        val root = tempFolder.newFolder("scan_root")
        val wineRootfs = File(root, "bionic_proton_x86_64").apply { mkdirs() }
        val prefixDir = File(root, "wine_prefix_vm_1").apply { mkdirs() }
        val sys32 = File(prefixDir, "drive_c/windows/system32").apply { mkdirs() }
        File(sys32, "d3d11.dll").writeBytes(ByteArray(128))
        File(sys32, "dxgi.dll").writeBytes(ByteArray(128))
        File(sys32, "dxdiag.exe").writeBytes(ByteArray(128))
        val rootfsWin = File(wineRootfs, "lib/wine/x86_64-windows").apply { mkdirs() }
        File(rootfsWin, "winex11.drv").writeBytes(ByteArray(64))
        File(rootfsWin, "regedit.exe").writeBytes(ByteArray(64))

        val scannedDlls = WineDllCatalog.scanInstalledDllFiles(prefixDir, wineRootfs)
        assertTrue(scannedDlls.any { it.fileName.equals("d3d11.dll", ignoreCase = true) })
        assertTrue(scannedDlls.any { it.fileName.equals("winex11.drv", ignoreCase = true) })

        val scannedExes = WineBuiltinExeCatalog.scanWineSystemExecutables(prefixDir, wineRootfs)
        assertTrue(scannedExes.any { it.fileName.equals("dxdiag.exe", ignoreCase = true) })
        assertTrue(scannedExes.any { it.fileName.equals("regedit.exe", ignoreCase = true) })

        // Verify newly added real software catalog packages exist
        val allPkgIds = VmSoftwarePackageId.entries
        assertTrue(allPkgIds.contains(VmSoftwarePackageId.SYSINTERNALS_AUTORUNS))
        assertTrue(allPkgIds.contains(VmSoftwarePackageId.DEPENDENCIES_DLL_INSPECTOR))
        assertTrue(allPkgIds.contains(VmSoftwarePackageId.DXVK_OFFICIAL_DLL_PACK))
        assertTrue(allPkgIds.contains(VmSoftwarePackageId.VKD3D_PROTON_DLL_PACK))
        assertTrue(allPkgIds.contains(VmSoftwarePackageId.VCREDIST_2015_2022_X64))
    }

    @Test
    fun `Pure-JVM guard verifies system_reg 100KB repair trigger, lowercase dosdevices symlinks, catalog sync, exit 143 suppression, and taskbar filter`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("wine_s25_pure_jvm_guard").toFile()
        try {
            // 1. system.reg < 100 KB repair trigger + lowercase dosdevices symlinks
            val prefixDir = File(tempRoot, "wine_prefix_vm_68").apply { mkdirs() }
            val systemReg = File(prefixDir, "system.reg")
            systemReg.writeBytes(ByteArray(16_384) { 'R'.code.toByte() })
            assertTrue(WineContainerConfigStore.needsSystemRegRepair(prefixDir))
            assertTrue(com.ruralerides.snapvm.engine.WineContainerProcessManager.shouldTriggerSystemRegRepair(16_384L))
            systemReg.writeBytes(ByteArray(120_000) { 'R'.code.toByte() })
            assertFalse(WineContainerConfigStore.needsSystemRegRepair(prefixDir))

            val dosDevices = File(prefixDir, "dosdevices").apply { mkdirs() }
            File(dosDevices, "C:").mkdirs()
            File(dosDevices, "D:").mkdirs()
            File(dosDevices, "e:").mkdirs()

            val audit = WineContainerConfigStore.ensureWineDosDevices(tempRoot, prefixDir)
            assertFalse(File(dosDevices, "C:").exists())
            assertFalse(File(dosDevices, "D:").exists())
            assertTrue(java.nio.file.Files.isSymbolicLink(File(dosDevices, "c:").toPath()))
            assertTrue(java.nio.file.Files.isSymbolicLink(File(dosDevices, "d:").toPath()))
            assertTrue(java.nio.file.Files.isSymbolicLink(File(dosDevices, "e:").toPath()))
            assertTrue(java.nio.file.Files.isSymbolicLink(File(dosDevices, "z:").toPath()))
            assertEquals("../drive_c", java.nio.file.Files.readSymbolicLink(File(dosDevices, "c:").toPath()).toString())
            assertEquals("../drive_c/SnapVM_Apps", java.nio.file.Files.readSymbolicLink(File(dosDevices, "e:").toPath()).toString())
            assertEquals("/", java.nio.file.Files.readSymbolicLink(File(dosDevices, "z:").toPath()).toString())
            assertTrue(audit.logLine.startsWith("[WINE-DRIVES-AUDIT]"))

            val wineRootfs = File(tempRoot, "bionic_proton_x86_64").apply { mkdirs() }
            val box64File = File(tempRoot, "libbox64.so").apply { writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())) }
            val wineServerBin = File(wineRootfs, "bin/wineserver").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())) }
            val wineBin = File(wineRootfs, "bin/wine").apply { writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())) }
            val wineInf = File(wineRootfs, "share/wine/wine.inf").apply {
                parentFile?.mkdirs()
                writeText("[DefaultInstall]\n" + "; wine.inf test payload\n".repeat(64))
            }
            assertEquals(wineInf.absolutePath, com.ruralerides.snapvm.engine.WineLaunchSpecBuilder.findWineInfFile(wineRootfs)?.absolutePath)
            assertEquals(
                listOf(box64File.absolutePath, wineServerBin.absolutePath, "-w"),
                com.ruralerides.snapvm.engine.WineLaunchSpecBuilder.buildBox64WineserverWaitCommand(box64File, wineRootfs)
            )
            assertTrue(
                com.ruralerides.snapvm.engine.WineLaunchSpecBuilder.buildWineInfInstallCommand(box64File, wineBin, wineInf)
                    .contains("setupapi,InstallHinfSection")
            )

            // 2. syncCatalogToWinePrefix copies cached .exe/.msi into drive_c/SnapVM_Apps & Public/Downloads
            assertEquals("C:\\", WineContainerConfigStore.resolveInitialWinefileDrive(prefixDir))
            val vmSoftDir = File(tempRoot, "vm_software/vm_68").apply { mkdirs() }
            File(vmSoftDir, "7z2606-x64.exe").writeBytes(ByteArray(4096) { 0x4D })
            val dlDir = File(tempRoot, "downloads").apply { mkdirs() }
            File(dlDir, "installer.msi").writeBytes(ByteArray(1024) { 0x50 })

            val syncReport = WineContainerConfigStore.syncCatalogToWinePrefix(tempRoot, 68, prefixDir)
            assertEquals(2, syncReport.cacheFoundCount)
            assertTrue(File(prefixDir, "drive_c/SnapVM_Apps/7z2606-x64.exe").exists())
            assertTrue(File(prefixDir, "drive_c/SnapVM_Apps/installer.msi").exists())
            assertTrue(File(prefixDir, "drive_c/users/Public/Downloads/7z2606-x64.exe").exists())
            assertEquals("E:\\", WineContainerConfigStore.resolveInitialWinefileDrive(prefixDir))
            assertTrue(syncReport.logLine.contains("[WINE-APPS-AUDIT]"))

            // 3. userRequestedStop suppresses code 143 / 137 crash errors
            assertTrue(com.ruralerides.snapvm.engine.WineContainerProcessManager.shouldSuppressWineExitError(143, userRequestedStop = true))
            assertTrue(com.ruralerides.snapvm.engine.WineContainerProcessManager.shouldSuppressWineExitError(137, userRequestedStop = true))
            assertFalse(com.ruralerides.snapvm.engine.WineContainerProcessManager.shouldSuppressWineExitError(143, userRequestedStop = false))

            // 4. SnapVM - Wine desktop filtered from taskbar while apps/dialogs stay visible
            assertTrue(com.ruralerides.snapvm.engine.WinlatorXServer.isDesktopShellWindowTitle("SnapVM - Wine desktop"))
            assertFalse(com.ruralerides.snapvm.engine.WinlatorXServer.isDesktopShellWindowTitle("Wine File Manager"))
            assertFalse(com.ruralerides.snapvm.engine.WinlatorXServer.isDesktopShellWindowTitle("Wine configuration"))
            assertFalse(com.ruralerides.snapvm.engine.WinlatorXServer.isDesktopShellWindowTitle("Game Controllers"))
        } finally {
            WineContainerConfigStore.deleteDirectorySymlinkSafe(tempRoot)
        }
    }
}
