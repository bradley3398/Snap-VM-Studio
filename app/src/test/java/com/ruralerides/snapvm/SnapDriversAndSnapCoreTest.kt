package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.BlankDiskPreset
import com.ruralerides.snapvm.engine.FileSnapUefiNvramStorage
import com.ruralerides.snapvm.engine.InMemorySnapUefiNvramStorage
import com.ruralerides.snapvm.engine.Iso9660Reader
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.SnapCoreBootRomAssembler
import com.ruralerides.snapvm.engine.SnapCoreDriveSlot
import com.ruralerides.snapvm.engine.SnapCoreHyperEngine
import com.ruralerides.snapvm.engine.SnapCoreMediaManager
import com.ruralerides.snapvm.engine.SnapCoreMicroAssembler
import com.ruralerides.snapvm.engine.SnapCoreNativeDriverLoader
import com.ruralerides.snapvm.engine.SnapCoreProfileLibrary
import com.ruralerides.snapvm.engine.SnapCoreSnapshotManager
import com.ruralerides.snapvm.engine.SnapCoreVirtualFatBridge
import com.ruralerides.snapvm.engine.SnapCoreVirtualLanBus
import com.ruralerides.snapvm.engine.SnapCoreVirtualNic
import com.ruralerides.snapvm.engine.SnapCoreVmSnapshot
import com.ruralerides.snapvm.engine.SnapCoreX86Cpu
import com.ruralerides.snapvm.engine.SnapCoreX86Disassembler
import com.ruralerides.snapvm.engine.SnapDriversCloudWdkPackager
import com.ruralerides.snapvm.engine.SnapDriversHardwareSpec
import com.ruralerides.snapvm.engine.SnapDriversIsoBuilder
import com.ruralerides.snapvm.engine.SnapDriversSourceSuite
import com.ruralerides.snapvm.engine.SnapPe32PlusBuilder
import com.ruralerides.snapvm.engine.SnapPeAndInfValidator
import com.ruralerides.snapvm.engine.SnapPeSubsystem
import com.ruralerides.snapvm.engine.SnapUefiAttachedImage
import com.ruralerides.snapvm.engine.SnapUefiBootDeviceId
import com.ruralerides.snapvm.engine.SnapUefiBootResolver
import com.ruralerides.snapvm.engine.SnapUefiGopResolution
import com.ruralerides.snapvm.engine.SnapUefiNvramConfig
import com.ruralerides.snapvm.engine.SnapUefiNvramStore
import com.ruralerides.snapvm.engine.PciDriverBindingStatus
import com.ruralerides.snapvm.engine.PciTraceCategory
import com.ruralerides.snapvm.engine.SnapAccelBackend
import com.ruralerides.snapvm.engine.SnapAcpiPowerAction
import com.ruralerides.snapvm.engine.SnapDriversExpandedSources
import com.ruralerides.snapvm.engine.SnapGpuDriverProfile
import com.ruralerides.snapvm.engine.SnapGuestAgent
import com.ruralerides.snapvm.engine.SnapJitBlockCache
import com.ruralerides.snapvm.engine.SnapNativeLauncherExporter
import com.ruralerides.snapvm.engine.SnapNvmeController
import com.ruralerides.snapvm.engine.SnapPeArch
import com.ruralerides.snapvm.engine.SnapSecureBootMode
import com.ruralerides.snapvm.engine.SnapSecuritySubsystem
import com.ruralerides.snapvm.engine.SnapSmpScheduler
import com.ruralerides.snapvm.engine.SnapVirtualPciBus
import com.ruralerides.snapvm.engine.SnapWin11ReadinessChecker
import com.ruralerides.snapvm.engine.VirtualFatFileInput
import com.ruralerides.snapvm.engine.VirtualizationEngineRegistry
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

class SnapDriversAndSnapCoreTest {

    // =========================================================================
    // 1. SnapDrivers Studio: PE32+, INF PCI Matching, ISO 9660, Cloud WDK & Loader
    // =========================================================================

    @Test
    fun `pe32 plus builder generates valid sys dll and efi headers with authentic checksums`() {
        val kmdSys = SnapPe32PlusBuilder.buildPe32PlusImage(
            moduleName = "snapgpu_kmd.sys",
            subsystem = SnapPeSubsystem.NATIVE_DRIVER,
            pciHardwareId = SnapDriversHardwareSpec.HWID_SNAPGPU
        )
        val umdDll = SnapPe32PlusBuilder.buildPe32PlusImage(
            moduleName = "snapgpu_umd.dll",
            subsystem = SnapPeSubsystem.WINDOWS_GUI_DLL,
            pciHardwareId = SnapDriversHardwareSpec.HWID_SNAPGPU
        )
        val gopEfi = SnapPe32PlusBuilder.buildPe32PlusImage(
            moduleName = "snapgpu_gop.efi",
            subsystem = SnapPeSubsystem.EFI_BOOT_SERVICE_DRIVER,
            pciHardwareId = SnapDriversHardwareSpec.HWID_SNAPGPU
        )

        val kmdReport = SnapPeAndInfValidator.validatePeBinary("snapgpu_kmd.sys", kmdSys)
        assertTrue("KMD PE32+ should pass validation: ${kmdReport.errors}", kmdReport.isValid)
        assertTrue(kmdReport.dosMagicOk)
        assertTrue(kmdReport.peSignatureOk)
        assertEquals("AMD64 (0x8664)", kmdReport.machineLabel)
        assertEquals("PE32+ 64-bit (0x020B)", kmdReport.optionalMagicLabel)
        assertEquals(0x1000, kmdReport.entryPointRva)
        assertEquals(1, kmdReport.subsystemCode)
        assertTrue(kmdReport.checksumValid)
        assertEquals(listOf(".text", ".rdata", ".pdata"), kmdReport.sections)
        assertTrue(kmdReport.embeddedMetadata.contains("Bradley Callison"))
        assertTrue(kmdReport.embeddedMetadata.contains(SnapDriversHardwareSpec.HWID_SNAPGPU))

        val umdReport = SnapPeAndInfValidator.validatePeBinary("snapgpu_umd.dll", umdDll)
        assertTrue(umdReport.isValid)
        assertEquals(2, umdReport.subsystemCode)
        assertTrue(umdReport.checksumValid)

        val efiReport = SnapPeAndInfValidator.validatePeBinary("snapgpu_gop.efi", gopEfi)
        assertTrue(efiReport.isValid)
        assertEquals(11, efiReport.subsystemCode)
        assertTrue(efiReport.checksumValid)
    }

    @Test
    fun `snapgpu inf and peripheral driver sources match all four virtual pci ids and bradley callison`() {
        val sources = SnapDriversSourceSuite.generateAllSourceFiles()
        assertTrue(sources.size >= 12)

        val gpuInf = SnapDriversSourceSuite.generateSnapGpuInf()
        val infReport = SnapPeAndInfValidator.validateSnapGpuInf(gpuInf)
        assertTrue("snapgpu.inf validation errors: ${infReport.errors}", infReport.isValid)
        assertTrue(infReport.providerMatched)
        assertTrue(infReport.driverVerFound)
        assertTrue(infReport.featureScoreF8)
        assertTrue(infReport.umdBindingsPresent)
        assertTrue(infReport.wddm11SectionsOk)
        assertTrue(SnapDriversHardwareSpec.HWID_SNAPGPU in infReport.pciIdsDetected)

        val kmdC = SnapDriversSourceSuite.generateSnapGpuKmdSource()
        assertTrue(kmdC.contains("DriverEntry"))
        assertTrue(kmdC.contains("SnapGpuDdiAddDevice"))
        assertTrue(kmdC.contains("SnapGpuDdiStartDevice"))
        assertTrue(kmdC.contains("SnapGpuDdiQueryAdapterInfo"))
        assertTrue(kmdC.contains("SnapGpuDdiPresent"))
        assertTrue(kmdC.contains("SnapGpuSubmitFifoPacket"))

        val umdCpp = SnapDriversSourceSuite.generateSnapGpuUmdSource()
        assertTrue(umdCpp.contains("OpenAdapter"))
        assertTrue(umdCpp.contains("SnapUmdCreateDevice"))
        assertTrue(umdCpp.contains("SnapUmdSetRenderTarget"))
        assertTrue(umdCpp.contains("SnapUmdDrawPrimitive"))
        assertTrue(umdCpp.contains("SnapUmdPresent"))
        assertTrue(umdCpp.contains("D3DPS_VERSION(2, 0)"))

        val allJoined = sources.joinToString("\n") { it.content }
        assertTrue(allJoined.contains(SnapDriversHardwareSpec.HWID_SNAPGPU))
        assertTrue(allJoined.contains(SnapDriversHardwareSpec.HWID_SNAPNET))
        assertTrue(allJoined.contains(SnapDriversHardwareSpec.HWID_SNAPDISK))
        assertTrue(allJoined.contains(SnapDriversHardwareSpec.HWID_SNAPAUDIO))

        val bat = SnapDriversSourceSuite.generateInstallSnapDriversBat()
        assertTrue(bat.contains("bcdedit /set testsigning on"))
        assertTrue(bat.contains("pnputil -i -a"))
        assertTrue(bat.contains("Bradley Callison"))
    }

    @Test
    fun `iso9660 builder packages SnapDrivers iso and SnapCore native loader unlocks aero glass`() {
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "snapdrv_iso_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val isoFile = File(tmpDir, "SnapDrivers.iso")
            val result = SnapDriversIsoBuilder.buildSnapDriversIso(isoFile)
            assertTrue(isoFile.exists())
            assertTrue(result.isoSizeBytes >= 32 * 2048L)
            assertEquals("SNAPDRIVERS", result.volumeLabel)
            assertTrue(result.validation.overallPassed)

            val isoBytes = isoFile.readBytes()
            val inspection = Iso9660Reader.inspect(isoBytes)
            assertTrue(inspection.isValidIso9660)
            assertEquals("SNAPDRIVERS", inspection.volumeLabel)
            val fileNames = inspection.files.map { it.name.lowercase() }
            assertTrue("snapgpu.inf" in fileNames)
            assertTrue("snapgpu_kmd.sys" in fileNames)
            assertTrue("snapgpu_umd.dll" in fileNames)
            assertTrue("snapgpu_gop.efi" in fileNames)
            assertTrue("install_snapdrivers.bat" in fileNames)

            // Verify raw byte extraction from ISO 9660 matches valid PE32+
            val extractedSys = Iso9660Reader.extractFile(isoBytes, "snapgpu_kmd.sys")
            assertNotNull(extractedSys)
            assertTrue(SnapPeAndInfValidator.validatePeBinary("snapgpu_kmd.sys", extractedSys!!).isValid)

            // Verify SnapOS / SnapCore Native Driver Loader parses mounted ISO and unlocks Aero Glass Compositor Mode
            val loadedState = SnapCoreNativeDriverLoader.probeAndLoadFromIsoBytes(isoBytes)
            assertTrue(loadedState.isoDetected)
            assertTrue(loadedState.driverLoaded)
            assertTrue(loadedState.aeroGlassUnlocked)
            assertTrue(loadedState.aeroGlassEnabled)
            assertEquals("Bradley Callison", loadedState.driverVendor)
            assertEquals(SnapDriversHardwareSpec.HWID_SNAPGPU, loadedState.pciDeviceId)
            assertEquals("0x1000", loadedState.peEntryPointHex)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `zero pc cloud wdk repo zip exports github actions yaml sln vcxproj and wdk nuget config`() {
        val zipBytes = SnapDriversCloudWdkPackager.buildCloudWdkRepoZipBytes()
        assertTrue(zipBytes.size > 4096)

        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entries[entry.name] = String(zis.readBytes(), StandardCharsets.UTF_8)
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        assertTrue("SnapDrivers.sln" in entries)
        assertTrue("Directory.Build.props" in entries)
        assertTrue("packages.config" in entries)
        assertTrue("src/snapgpu_kmd/snapgpu_kmd.vcxproj" in entries)
        assertTrue("src/snapgpu_umd/snapgpu_umd.vcxproj" in entries)
        assertTrue(".github/workflows/build-snapdrivers.yml" in entries)
        assertTrue("src/snapgpu_kmd/snapgpu_kmd.c" in entries)
        assertTrue("src/snapgpu_umd/snapgpu_umd.cpp" in entries)
        assertTrue("inf/snapgpu.inf" in entries)

        val yaml = entries[".github/workflows/build-snapdrivers.yml"]!!
        assertTrue(yaml.contains("runs-on: windows-latest"))
        assertTrue(yaml.contains("nuget restore SnapDrivers.sln"))
        assertTrue(yaml.contains("msbuild SnapDrivers.sln"))
        assertTrue(yaml.contains("Inf2Cat"))
        assertTrue(yaml.contains("SnapDrivers-Compiled.iso"))
        assertTrue(yaml.contains("Bradley Callison"))

        val pkgCfg = entries["packages.config"]!!
        assertTrue(pkgCfg.contains("Microsoft.Windows.WDK.x64"))
        assertTrue(pkgCfg.contains("Microsoft.Windows.WDK.x86"))
    }

    // =========================================================================
    // 2. SnapUEFI, Bradley Callison SMBIOS, Snapshots, Debugger, COM1, ASM,
    //    Multi-VM Profiles, FAT12/16, Virtual LAN, and 32-bit Protected Mode
    // =========================================================================

    @Test
    fun `snapuefi nvram persistence boot order resolution smbios bradley callison and 0x7c00 boot`() {
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "snapuefi_nvram_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val nvramFile = File(tmpDir, "nvram.json")
            val store1 = SnapUefiNvramStore(FileSnapUefiNvramStorage(nvramFile))
            val customCfg = SnapUefiNvramConfig(
                ramMb = 128,
                gopResolution = SnapUefiGopResolution.RES_1024x768,
                fastBoot = true,
                pcSpeakerEnabled = false,
                httpFetchBridgeEnabled = true,
                bootOrder = listOf(
                    SnapUefiBootDeviceId.MOUNTED_IMG,
                    SnapUefiBootDeviceId.BUILTIN_VGA_PLASMA,
                    SnapUefiBootDeviceId.BUILTIN_BIOS_SHELL,
                    SnapUefiBootDeviceId.VIRTUAL_HDD,
                    SnapUefiBootDeviceId.FLOPPY_FD0,
                    SnapUefiBootDeviceId.BUILTIN_BOOT_SANDBOX,
                    SnapUefiBootDeviceId.UEFI_SHELL
                )
            )
            store1.save(customCfg)

            val store2 = SnapUefiNvramStore(FileSnapUefiNvramStorage(nvramFile))
            val reloaded = store2.load()
            assertEquals(128, reloaded.ramMb)
            assertEquals(SnapUefiGopResolution.RES_1024x768, reloaded.gopResolution)
            assertTrue(reloaded.fastBoot)
            assertFalse(reloaded.pcSpeakerEnabled)
            assertTrue(reloaded.httpFetchBridgeEnabled)
            assertEquals(customCfg.bootOrder, reloaded.bootOrder)
            assertEquals(customCfg.computeChecksumHex(), reloaded.computeChecksumHex())

            // Boot-order resolver selects custom disk when valid 0x55AA MBR is attached
            val validMbr = SnapCoreBootRomAssembler.buildInteractiveShellBootSector()
            val resolved = SnapUefiBootResolver.resolveBootTarget(
                bootOrder = reloaded.bootOrder,
                mountedImg = SnapUefiAttachedImage("custom.img", validMbr),
                strictMbrCheck = true
            )
            assertEquals(SnapUefiBootDeviceId.MOUNTED_IMG, resolved.device)

            // Execute real boot sector on SnapCoreX86Cpu and verify Bradley Callison SMBIOS & VGA output
            val cpu = SnapCoreX86Cpu()
            cpu.loadBootImage(validMbr)
            cpu.executeBatch(4000)

            val smbiosRegion = String(cpu.readMemorySlice(0xF0000, 512), StandardCharsets.US_ASCII)
            assertTrue(smbiosRegion.contains("_SM_"))
            assertTrue(smbiosRegion.contains("Bradley Callison"))
            assertTrue(smbiosRegion.contains("Bradley Callison / SnapVM Studio"))

            val vgaText = buildString {
                for (i in 0 until 80 * 25) {
                    val ch = cpu.ram[0xB8000 + i * 2].toInt() and 0xFF
                    if (ch in 32..126) append(ch.toChar())
                }
            }
            assertTrue(vgaText.contains("Bradley Callison"))
            assertTrue(vgaText.contains("SNAPCORE>"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `snapshot save restore clone json roundtrip and debugger breakpoints work`() {
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "snapcore_snap_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val cpu = SnapCoreX86Cpu()
            val asmRes = SnapCoreMicroAssembler.assemble(SnapCoreMicroAssembler.DEFAULT_SANDBOX_ASM, rawHexMode = false)
            assertTrue(asmRes.success)
            val bootSector = asmRes.bootSector!!
            assertEquals(512, bootSector.size)
            assertEquals(0x55, bootSector[510].toInt() and 0xFF)
            assertEquals(0xAA, bootSector[511].toInt() and 0xFF)

            cpu.loadBootImage(bootSector)
            cpu.addBreakpoint(0x7C00)
            cpu.executeBatch(50)
            assertEquals(0x7C00, cpu.lastBreakpointHit)
            cpu.removeBreakpoint(0x7C00)
            cpu.step()
            assertTrue(cpu.ip != 0x7C00)

            cpu.ax = 0x1337
            cpu.bx = 0xBEEF
            cpu.ram[0x0500] = 0x42
            cpu.ram[0x0501] = 0x7F

            val snapMgr = SnapCoreSnapshotManager(tmpDir)
            val mediaMgr = SnapCoreMediaManager(File(tmpDir, "media"))
            val saved = snapMgr.saveSnapshot(
                label = "Pre-Flight Check",
                cpu = cpu,
                bootSourceName = "Sandbox ASM",
                nvramConfig = SnapUefiNvramConfig(),
                mediaSlots = mediaMgr.slots.value
            )

            // Export -> JSON -> Import round-trip (uses PureBase64 safe for API 24+)
            val exportedJson = snapMgr.exportSnapshotJson(saved.id)!!
            val parsed = SnapCoreVmSnapshot.fromSnapJson(exportedJson)!!
            assertEquals("Pre-Flight Check", parsed.label)
            assertEquals(0x1337, parsed.registers.ax)
            assertEquals(0xBEEF, parsed.registers.bx)

            // Wipe CPU and restore snapshot without reboot
            cpu.reset()
            assertEquals(0, cpu.ax)
            cpu.restoreSnapshotState(parsed)
            assertEquals(0x1337, cpu.ax)
            assertEquals(0xBEEF, cpu.bx)
            assertEquals(0x42.toByte(), cpu.ram[0x0500])
            assertEquals(0x7F.toByte(), cpu.ram[0x0501])

            val cloned = snapMgr.cloneSnapshot(saved.id)
            assertNotNull(cloned)
            assertTrue(cloned!!.label.contains("(Clone)"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `int13h disk read com1 serial uart protected mode 32bit trace log fat12 fat16 lan and multi vm profiles`() {
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "snapcore_ws_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            // 1. INT 13h sector read from mounted HD0
            val disk = ByteArray(1024)
            "SNAPDISK_SECTOR2_OK".toByteArray(StandardCharsets.US_ASCII).copyInto(disk, 512)
            // Boot sector code: AH=02 AL=01 CH=00 CL=02 DH=00 DL=80 ES=0000 BX=0600 -> INT 13h -> HLT
            val int13Asm = """
                MOV AX, 0x0201
                MOV CX, 0x0002
                MOV DX, 0x0080
                MOV BX, 0x0600
                INT 0x13
                HLT
            """.trimIndent()
            val int13Mbr = SnapCoreMicroAssembler.assemble(int13Asm, false).bootSector!!
            int13Mbr.copyInto(disk, 0)

            val cpu = SnapCoreX86Cpu()
            cpu.attachDriveSlot(SnapCoreDriveSlot.HD0, disk)
            cpu.loadBootImage(int13Mbr)
            cpu.executeBatch(100)
            val readBack = String(cpu.readMemorySlice(0x0600, 19), StandardCharsets.US_ASCII)
            assertEquals("SNAPDISK_SECTOR2_OK", readBack)

            // 2. Bidirectional COM1 UART (0x3F8 TX/RX + 0x3FD LSR)
            val com1Asm = """
                MOV DX, 0x03FD
                IN AL, DX
                MOV DX, 0x03F8
                IN AL, DX
                OUT DX, AL
                IN AL, DX
                OUT DX, AL
                HLT
            """.trimIndent()
            val com1Mbr = SnapCoreMicroAssembler.assemble(com1Asm, false).bootSector!!
            cpu.loadBootImage(com1Mbr)
            cpu.enqueueCom1Input("HI")
            cpu.executeBatch(100)
            assertTrue(cpu.serialOutputSnapshot().contains("HI"))

            // 3. 32-bit Protected Mode Stub + Fast A20 + rolling 500-opcode trace log + all 5 templates assemble cleanly
            for (tpl in SnapCoreX86Disassembler.TEMPLATES) {
                val res = SnapCoreMicroAssembler.assemble(tpl.code, false)
                assertTrue("Template ${tpl.title} failed: ${res.errorMessage}", res.success)
                assertEquals(512, res.bootSector?.size)
            }
            val pm32Template = SnapCoreX86Disassembler.TEMPLATES.first { it.id == "multiboot_pm32" }
            val pm32Mbr = SnapCoreMicroAssembler.assemble(pm32Template.code, false).bootSector!!
            cpu.loadBootImage(pm32Mbr)
            cpu.executeBatch(2000)
            assertTrue(cpu.a20Enabled)
            assertTrue(cpu.protectedModeEnabled)
            assertEquals(1, cpu.cr0 and 1)
            val trace = cpu.getOpcodeTraceLog()
            assertTrue(trace.isNotEmpty() && trace.size <= 500)

            // 4. Virtual FAT12 & FAT16 pack -> list -> exact extraction
            val sampleA = "Hello Bradley Callison from FAT12!".toByteArray(StandardCharsets.UTF_8)
            val sampleB = ByteArray(1500) { (it * 7 and 0xFF).toByte() }
            val fatInputs = listOf(VirtualFatFileInput("README.TXT", sampleA), VirtualFatFileInput("DATA.BIN", sampleB))

            val fat12Img = SnapCoreVirtualFatBridge.buildFat12FloppyImage(fatInputs)
            val fat12Entries = SnapCoreVirtualFatBridge.listFiles(fat12Img)
            assertEquals(2, fat12Entries.size)
            assertArrayEquals(sampleA, SnapCoreVirtualFatBridge.extractFile(fat12Img, fat12Entries.first { it.displayName == "README.TXT" }))
            assertArrayEquals(sampleB, SnapCoreVirtualFatBridge.extractFile(fat12Img, fat12Entries.first { it.displayName == "DATA.BIN" }))

            val fat16Img = SnapCoreVirtualFatBridge.buildFat16DiskImage(fatInputs, sizeMb = 4)
            val fat16Entries = SnapCoreVirtualFatBridge.listFiles(fat16Img)
            assertEquals(2, fat16Entries.size)
            assertArrayEquals(sampleA, SnapCoreVirtualFatBridge.extractFile(fat16Img, fat16Entries.first { it.displayName == "README.TXT" }))

            // 5. Virtual LAN Ethernet Switch peer frame delivery
            val nicA = SnapCoreVirtualNic(macAddress = "52:54:00:AA:00:01")
            val nicB = SnapCoreVirtualNic(macAddress = "52:54:00:AA:00:02")
            try {
                nicA.sendFrame("FF:FF:FF:FF:FF:FF", 0x88B5, "SNAPNET_PING".toByteArray(StandardCharsets.US_ASCII))
                assertTrue(nicB.rxCount.value >= 1L)
                assertTrue(nicB.packetLog.value.any { it.srcMac == "52:54:00:AA:00:01" && it.payloadAsciiPreview.contains("SNAPNET_PING") })
            } finally {
                nicA.close()
                nicB.close()
            }

            // 6. Multi-VM Profile Isolation & .snapvm bundle export/import
            val library = SnapCoreProfileLibrary(File(tmpDir, "profiles"))
            val p1 = library.createProfile("OS Dev A", "Profile A", 64, SnapUefiBootDeviceId.BUILTIN_BIOS_SHELL)
            val p2 = library.createProfile("OS Dev B", "Profile B", 256, SnapUefiBootDeviceId.BUILTIN_VGA_PLASMA)
            assertEquals(64, library.nvramStoreFor(p1.id).load().ramMb)
            assertEquals(256, library.nvramStoreFor(p2.id).load().ramMb)
            val bundleJson = library.exportProfileBundleJson(p2.id)!!
            val imported = library.importProfileBundleJson(bundleJson)!!
            assertEquals(256, library.nvramStoreFor(imported.id).load().ramMb)

            // 7. VirtualizationEngineRegistry includes SNAPCORE & SNAPCORE_X86
            assertEquals(VirtualizationEngineType.SNAPCORE, VirtualizationEngineRegistry.getEngine(VirtualizationEngineType.SNAPCORE).engineId)
            assertEquals(VirtualizationEngineType.SNAPCORE_X86, VirtualizationEngineRegistry.getEngine(VirtualizationEngineType.SNAPCORE_X86).engineId)
            val rawVm = VirtualMachineEntity(
                name = "Flagship SnapCore",
                osFamily = "Linux",
                engineType = VirtualizationEngineType.SNAPCORE,
                architecture = QemuCommandBuilder.ARCH_AARCH64,
                cpuCores = 2,
                ramLimitMb = 1024,
                primaryImageUri = "/sdcard/linux.qcow2",
                primaryImageName = "linux.qcow2",
                primaryImageFormat = "QCOW2",
                primaryImageSizeBytes = 4_000_000_000L
            )
            val tuned = SnapCoreHyperEngine.autoTuneVmForSnapCore(rawVm, hostCores = 8)
            assertTrue(tuned.tunedVm.ioThreadEnabled && tuned.tunedVm.virtioMultiQueue)
            assertEquals(BlankDiskPreset.FLOPPY_1_44MB.sizeBytes, 1_474_560L)
            assertNotNull(SnapUefiNvramStore(InMemorySnapUefiNvramStorage()).load())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    // =========================================================================
    // 3. 8-Device PCI Bus, Multi-Dir ISO 9660+Joliet, SnapGuestAgent,
    //    vTPM 2.0 + Secure Boot, WDDM 2.0, SnapJIT, SMP 1..16, SnapNVMe & Win11
    // =========================================================================

    @Test
    fun `eight device pci bus guest agent multi dir iso wddm 20 and modern cloud wdk pack pass`() {
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "snapdrv_v2_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            // 1. Multi-architecture PE32 (x86) + PE32+ (x64 & ARM64) + WDDM 2.0 INF validation
            val x86Pe = SnapPe32PlusBuilder.buildPe32PlusImage("snapgpu_kmd.sys", SnapPeSubsystem.NATIVE_DRIVER, SnapDriversHardwareSpec.HWID_SNAPGPU, arch = SnapPeArch.X86)
            val armPe = SnapPe32PlusBuilder.buildPe32PlusImage("snapgpu_kmd.sys", SnapPeSubsystem.NATIVE_DRIVER, SnapDriversHardwareSpec.HWID_SNAPGPU, arch = SnapPeArch.ARM64)
            val x86Rep = SnapPeAndInfValidator.validatePeBinary("win7_x86/snapgpu_kmd.sys", x86Pe)
            val armRep = SnapPeAndInfValidator.validatePeBinary("win_arm64/snapgpu_kmd.sys", armPe)
            assertTrue("x86 PE32 valid: ${x86Rep.errors}", x86Rep.isValid && x86Rep.optionalMagicLabel.contains("0x010B"))
            assertTrue("ARM64 PE32+ valid: ${armRep.errors}", armRep.isValid && armRep.machineLabel.contains("0xAA64"))

            val win11Inf = SnapDriversSourceSuite.generateSnapGpuInf(SnapGpuDriverProfile.WIN11_WDDM_2_0)
            assertTrue(win11Inf.contains("FeatureScore = D0"))
            assertTrue(win11Inf.contains("NTarm64"))
            assertTrue(SnapPeAndInfValidator.validateSnapGpuInf(win11Inf).isValid)

            // 2. Multi-directory ISO-9660 + Joliet (win7_x86, win7_x64, win_arm64, linux + SnapTools_Setup)
            val isoFile = File(tmpDir, "SnapDrivers.iso")
            val isoRes = SnapDriversIsoBuilder.buildSnapDriversIso(isoFile, gpuProfile = SnapGpuDriverProfile.WIN11_WDDM_2_0)
            assertTrue(isoRes.validation.overallPassed)
            assertEquals(8, isoRes.validation.auditedInfCount)
            assertEquals(8, isoRes.validation.passedInfCount)
            assertTrue(isoRes.validation.allPciIdsMatched)

            val isoBytes = isoFile.readBytes()
            val inspect = Iso9660Reader.inspect(isoBytes)
            assertTrue(inspect.isValidIso9660)
            assertTrue(inspect.directories.any { it.equals("win7_x86", ignoreCase = true) })
            assertTrue(inspect.directories.any { it.equals("win7_x64", ignoreCase = true) })
            assertTrue(inspect.directories.any { it.equals("win_arm64", ignoreCase = true) })
            assertTrue(inspect.directories.any { it.equals("linux", ignoreCase = true) })
            assertNotNull(Iso9660Reader.extractFile(isoBytes, "SnapTools_Setup.bat"))
            assertNotNull(Iso9660Reader.extractFile(isoBytes, "SnapTools_Setup.ps1"))
            assertNotNull(Iso9660Reader.extractFile(isoBytes, "linux/snapgpu_drm.c"))
            assertNotNull(Iso9660Reader.extractFile(isoBytes, "win_arm64/snapvm_arm64.dts"))

            // 3. Live 8-Device Paravirtual PCI Bus + Hot-Load + SnapGuestAgent over DEV_0007
            val pciBus = SnapVirtualPciBus()
            assertEquals(8, pciBus.devices.value.size)
            assertTrue(pciBus.devices.value.all { it.bindingStatus == PciDriverBindingStatus.GENERIC_FALLBACK })
            assertEquals(0x0001_534E, pciBus.readPciConfig32(1, 0x00))
            assertEquals(0x0008_534E, pciBus.readPciConfig32(8, 0x00))

            pciBus.activateAllDriversFromIso("SNAPDRIVERS", "0x1000")
            assertTrue(pciBus.devices.value.all { it.bindingStatus == PciDriverBindingStatus.SNAPDRIVER_ACTIVE })
            pciBus.setGpuDriverProfile(SnapGpuDriverProfile.WIN11_WDDM_2_0)
            assertEquals(0x20, pciBus.readPciConfigBytes(1)[0x08].toInt() and 0xFF)

            val agent = SnapGuestAgent(pciBus)
            agent.setChannelOnline(true, guestRamMb = 6144)
            assertTrue(agent.state.value.channelOnline)
            assertTrue(agent.pushViewportResize(1920, 1080, aeroEnabled = true))
            assertEquals(1920, agent.state.value.guestWidth)
            assertTrue(agent.pushHostClipboardToGuest("Hello from Bradley Callison Host"))
            assertEquals("Hello from Bradley Callison Host", agent.state.value.lastGuestClipboard)
            agent.setBalloonReclaimMb(512, allocatedMb = 6144)
            assertEquals(512, agent.state.value.balloonReclaimedMb)
            agent.sendAcpiPowerSignal(SnapAcpiPowerAction.GRACEFUL_REBOOT)
            agent.notifySharedFileDropped("test_drop.txt", 2048L)
            assertEquals(1, agent.state.value.sharedDroppedFileCount)
            assertTrue(pciBus.traceLog.value.any { it.category == PciTraceCategory.CHANNEL })
            assertTrue(pciBus.traceLog.value.any { it.category == PciTraceCategory.BALLOON })

            // 4. Modern Cloud WDK .zip verification
            val zipBytes = SnapDriversCloudWdkPackager.buildCloudWdkRepoZipBytes()
            val zipEntries = mutableMapOf<String, String>()
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    zipEntries[e.name] = String(zis.readBytes(), StandardCharsets.UTF_8)
                    zis.closeEntry()
                    e = zis.nextEntry
                }
            }
            val workflow = zipEntries[".github/workflows/build-snapdrivers.yml"]!!
            assertTrue(workflow.contains("microsoft/setup-msbuild@v3"))
            assertTrue(workflow.contains("10.0.28000.3231"))
            assertTrue(workflow.contains("ARM64"))
            val pkgCfg = zipEntries["packages.config"]!!
            assertTrue(pkgCfg.contains("Microsoft.Windows.WDK.ARM64"))
            assertTrue("linux/snapgpu_drm.c" in zipEntries)
            assertTrue("arm64/snapvm_arm64.dts" in zipEntries)
            assertTrue(SnapDriversExpandedSources.generateSnapToolsSetupPs1().contains("pnputil"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `vtpm2 secure boot snapjit smp snapnvme win11 readiness and native launchers work`() {
        // 1. Virtual TPM 2.0 (CRB/TIS @ 0xFED40000) & SnapUEFI Secure Boot
        val security = SnapSecuritySubsystem(initialEnabled = true, initialSecureBootMode = SnapSecureBootMode.ENFORCING)
        assertTrue(security.tpmState.value.passesWin11Check)
        assertTrue(security.secureBootState.value.passesWin11Check)
        assertEquals(SnapSecuritySubsystem.TPM_DID_VID, security.readCrbRegister(0x04))

        val pcr0Before = security.readPcrHex(0)
        assertEquals(64, pcr0Before.length)
        val pcr2Extended = security.extendPcr(2, "CustomMeasurement".toByteArray(StandardCharsets.UTF_8))
        assertEquals(64, pcr2Extended.length)
        assertTrue(pcr2Extended != "0".repeat(64))

        val ekBefore = security.tpmState.value.endorsementKeyFingerprint
        security.clearTpm()
        assertTrue(security.tpmState.value.endorsementKeyFingerprint != ekBefore)
        assertEquals(1, security.tpmState.value.clearCount)

        // Secure Boot PK Clear -> Audit/Setup Mode -> fails Enforcing check -> Enroll restores 100% pass
        security.clearPlatformKeyToSetupMode()
        assertFalse(security.secureBootState.value.passesWin11Check)
        security.enrollDefaultKeys()
        assertTrue(security.secureBootState.value.passesWin11Check)

        val serialized = security.serializeState()
        val restored = SnapSecuritySubsystem(initialEnabled = false, initialSecureBootMode = SnapSecureBootMode.DISABLED)
        restored.restoreState(serialized)
        assertTrue(restored.tpmState.value.enabled)
        assertEquals(SnapSecureBootMode.ENFORCING, restored.secureBootState.value.mode)

        // 2. SnapJIT Basic-Block Translation Cache & Multi-Core SMP (1..16 vCPUs)
        val cpu = SnapCoreX86Cpu()
        val loopAsm = """
            MOV CX, 0x0040
        spin:
            INC AX
            DEC CX
            JNZ spin
            HLT
        """.trimIndent()
        val loopRes = SnapCoreMicroAssembler.assemble(loopAsm, false)
        assertTrue("Loop asm failed: ${loopRes.errorMessage}", loopRes.success)
        val loopMbr = loopRes.bootSector!!
        cpu.loadBootImage(loopMbr)

        val jit = SnapJitBlockCache()
        val ran = jit.executeWithJit(cpu, 2000)
        assertTrue(ran > 50)
        val jitTel = jit.snapshotTelemetry()
        assertTrue("Expected JIT cache hits > 0, got ${jitTel.cacheHits}", jitTel.cacheHits > 0)
        assertTrue("Expected JIT compiled blocks > 0", jitTel.compiledBlocks > 0)
        assertTrue("Expected positive hit rate", jitTel.hitRatePercent > 50.0)

        val smp = SnapSmpScheduler(initialCores = 8)
        assertEquals(8, smp.vcpuCount())
        val coreStates = smp.dispatchQuantum(ran, jitActive = true)
        assertEquals(8, coreStates.size)
        assertEquals("BSP", coreStates[0].roleLabel)
        assertTrue(coreStates.all { it.utilizationPercent > 0 })

        // 3. SnapNVMe SQ/CQ Ring Controller
        val nvme = SnapNvmeController(queueDepth = 64)
        val backing = ByteArray(8 * 512)
        val payload = "SNAPNVME_GEN4_VERIFIED_DATA".toByteArray(StandardCharsets.US_ASCII)
        assertTrue(nvme.submitWrite(2L, payload, backing))
        val readOut = nvme.submitRead(2L, 1, backing)
        assertEquals("SNAPNVME_GEN4_VERIFIED_DATA", String(readOut, 0, payload.size, StandardCharsets.US_ASCII))
        assertEquals(2L, nvme.metrics.value.completedCommands)

        // 4. Windows 11 Readiness (6/6 Pass) + Quick-Create VM + Native Speed Launchers
        val report = SnapWin11ReadinessChecker.evaluate(
            architecture = "aarch64",
            vcpuCores = 4,
            ramMb = 6144,
            secureBootState = security.secureBootState.value,
            tpmState = security.tpmState.value,
            gpuProfile = SnapGpuDriverProfile.WIN11_WDDM_2_0
        )
        assertTrue("Win11 readiness should pass 6/6: ${report.headline}", report.allPassed)
        assertEquals(6, report.passedCount)

        val win11Vm = SnapWin11ReadinessChecker.buildWin11NativeSpeedVm(preferArm64 = true)
        assertEquals(QemuCommandBuilder.ARCH_AARCH64, win11Vm.architecture)
        assertEquals("nvme", win11Vm.storageController)
        assertEquals("UEFI_EDK2", win11Vm.bootloaderMode)
        assertTrue(win11Vm.tpm2Enabled && win11Vm.hyperVEnlightenments)

        val avfJson = SnapNativeLauncherExporter.generateAvfVmConfigJson("Win11", "win11.qcow2", 4, 6144, true, true, SnapSecureBootMode.ENFORCING)
        assertTrue(avfJson.contains("pKVM_EL2_crosvm") && avfJson.contains("Bradley Callison") && avfJson.contains("0xFED40000"))

        val whpxBat = SnapNativeLauncherExporter.generateWin11WhpxLauncherBat("Win11", "win11.qcow2", 4, 6144, true)
        assertTrue(whpxBat.contains("accel=whpx") && whpxBat.contains("hv_relaxed") && whpxBat.contains("tpm-crb"))

        val kvmSh = SnapNativeLauncherExporter.generateWin11KvmLauncherSh("Win11", "win11.qcow2", "x86_64", 8, 8192, true, true)
        assertTrue(kvmSh.contains("accel=kvm") && kvmSh.contains("swtpm socket --tpm2") && kvmSh.contains("/dev/hugepages") && kvmSh.contains("taskset -c 0-7"))

        // 5. NVRAM persistence of new Win11 + SnapAccel fields
        val nvramCfg = SnapUefiNvramConfig(
            ramMb = 6144,
            tpm2Enabled = true,
            secureBootMode = SnapSecureBootMode.ENFORCING,
            gpuDriverProfile = SnapGpuDriverProfile.WIN11_WDDM_2_0,
            accelBackend = SnapAccelBackend.ANDROID_AVF_PKVM,
            smpVcpuCount = 8,
            hugepagesEnabled = true
        )
        val roundTripped = SnapUefiNvramConfig.deserialize(nvramCfg.serialize())
        assertEquals(6144, roundTripped.ramMb)
        assertEquals(SnapGpuDriverProfile.WIN11_WDDM_2_0, roundTripped.gpuDriverProfile)
        assertEquals(SnapAccelBackend.ANDROID_AVF_PKVM, roundTripped.accelBackend)
        assertEquals(8, roundTripped.smpVcpuCount)
        assertTrue(roundTripped.hugepagesEnabled)
    }
}
