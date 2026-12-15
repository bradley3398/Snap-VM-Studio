package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.SnapRealFirmwareEngine
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

class SnapRealFirmwareEngineTest {

    @Test
    fun proceduralBootSplashBmp_producesValid24BitUncompressedBottomUpBmp() {
        val w = 320
        val h = 240
        val bmp = SnapRealFirmwareEngine.generateProceduralBootSplashBmpBytes(w, h)
        assertEquals(54 + (w * 3 * h), bmp.size)
        assertEquals('B'.code.toByte(), bmp[0])
        assertEquals('M'.code.toByte(), bmp[1])

        val header = ByteBuffer.wrap(bmp, 0, 54).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(bmp.size, header.getInt(2))
        assertEquals(54, header.getInt(10))
        assertEquals(40, header.getInt(14))
        assertEquals(w, header.getInt(18))
        assertEquals(h, header.getInt(22)) // positive height = bottom-up DIB for SeaBIOS
        assertEquals(1.toShort(), header.getShort(26))
        assertEquals(24.toShort(), header.getShort(28)) // 24-bit RGB
        assertEquals(0, header.getInt(30)) // BI_RGB uncompressed
    }

    @Test
    fun allWindowsGenerations_buildValidRealQemuCommandsWithBradleyCallisonSmbiosAndSplash() {
        val splashPath = "/tmp/snapvm_real_bootsplash.bmp"

        for (gen in SnapRealFirmwareEngine.WindowsGeneration.entries) {
            val vm = SnapRealFirmwareEngine.buildRealWindowsVmEntity(
                generation = gen,
                primaryDiskPath = "/tmp/${gen.id.lowercase()}.qcow2",
                primaryDiskName = "${gen.id.lowercase()}.qcow2",
                primaryImageFormat = "QCOW2"
            ).copy(bootSplashImagePath = splashPath)

            assertEquals(VirtualizationEngineType.QEMU, vm.engineType)

            val cmd = QemuCommandBuilder.buildCommand(
                vm = vm,
                nativeLibraryDir = "/data/app/lib/arm64",
                kvmAccessible = false,
                primaryImagePath = vm.primaryImageUri,
                uefiBiosPath = "/tmp/fake_fw.fd",
                qemuShareDirPath = "/tmp/qemu-share"
            )
            val joined = cmd.joinToString(" ")

            // Real Bradley Callison SMBIOS Type 0 & fw_cfg must be present on EVERY real QEMU VM
            assertTrue("${gen.id} missing SMBIOS Type 0 vendor", joined.contains("type=0,vendor=Bradley Callison"))
            assertTrue("${gen.id} missing fw_cfg vendor", joined.contains("name=opt/com.snapvm/vendor,string=Bradley Callison"))
            assertTrue("${gen.id} missing real BMP boot splash", joined.contains("splash=$splashPath"))
            assertTrue("${gen.id} missing boot menu=on", joined.contains("menu=on"))

            when (gen) {
                SnapRealFirmwareEngine.WindowsGeneration.WIN95_98_ME -> {
                    assertTrue(joined.contains("libqemu-system-i386.so"))
                    assertTrue(joined.contains("-machine pc"))
                    assertTrue(joined.contains("cirrus-vga"))
                    assertTrue(joined.contains("ide-hd"))
                    assertTrue(joined.contains("ne2k_pci"))
                    assertTrue(joined.contains("version=SnapBIOS v1.0"))
                    assertFalse("Win95/98 must NOT enable Hyper-V flags", joined.contains("hv-relaxed"))
                }
                SnapRealFirmwareEngine.WindowsGeneration.WIN2000_XP_X86 -> {
                    assertTrue(joined.contains("libqemu-system-i386.so"))
                    assertTrue(joined.contains("-machine pc"))
                    assertTrue(joined.contains("vmware-svga"))
                    assertTrue(joined.contains("ide-hd"))
                    assertTrue(joined.contains("rtl8139"))
                    assertTrue(joined.contains("version=SnapBIOS v1.0"))
                    assertFalse("WinXP must NOT enable Hyper-V flags", joined.contains("hv-relaxed"))
                }
                SnapRealFirmwareEngine.WindowsGeneration.WIN_VISTA_7_X64 -> {
                    assertTrue(joined.contains("libqemu-system-x86_64.so"))
                    assertTrue(joined.contains("-machine q35"))
                    assertTrue(joined.contains("qxl-vga"))
                    assertTrue(joined.contains("ich9-ahci"))
                    assertTrue(joined.contains("e1000"))
                    assertTrue(joined.contains("piix3-usb-uhci"))
                    assertTrue(joined.contains("hv-relaxed"))
                    assertTrue(joined.contains("version=SnapBIOS v1.0"))
                }
                SnapRealFirmwareEngine.WindowsGeneration.WIN_8_10_X64 -> {
                    assertTrue(joined.contains("libqemu-system-x86_64.so"))
                    assertTrue(joined.contains("-machine q35"))
                    assertTrue(joined.contains("nvme"))
                    assertTrue(joined.contains("e1000e"))
                    assertTrue(joined.contains("qemu-xhci"))
                    assertTrue(joined.contains("hv-relaxed"))
                    assertTrue(joined.contains("version=SnapUEFI v1.0"))
                }
                SnapRealFirmwareEngine.WindowsGeneration.WIN11_X64_SECURE -> {
                    assertTrue(joined.contains("libqemu-system-x86_64.so"))
                    assertTrue(joined.contains("-machine q35"))
                    assertTrue(joined.contains("nvme"))
                    assertTrue(joined.contains("e1000e"))
                    assertTrue(joined.contains("qemu-xhci"))
                    assertTrue(joined.contains("hv-relaxed"))
                    assertTrue(joined.contains("version=SnapUEFI v1.0"))
                    assertTrue(vm.tpm2Enabled)
                }
                SnapRealFirmwareEngine.WindowsGeneration.WIN11_ARM64_SNAPUEFI -> {
                    assertTrue(joined.contains("libqemu-system-aarch64.so"))
                    assertTrue(joined.contains("-machine virt,gic-version=3,highmem=on,acpi=on"))
                    assertTrue(joined.contains("ramfb"))
                    assertTrue(joined.contains("nvme"))
                    assertTrue(joined.contains("e1000e"))
                    assertTrue(joined.contains("qemu-xhci"))
                    assertTrue(joined.contains("version=SnapUEFI v1.0"))
                    assertTrue(vm.tpm2Enabled)
                }
            }
        }
    }

    @Test
    fun snapUefiRealBootloader_usesPflashCodeAndPersistentNvramVarsOnX64() {
        val codeFile = File.createTempFile("edk2_code_", ".fd").apply {
            writeBytes(ByteArray(3_653_632))
            deleteOnExit()
        }
        val varsFile = File.createTempFile("edk2_vars_", ".fd").apply {
            writeBytes(ByteArray(540_672))
            deleteOnExit()
        }
        val vm = SnapRealFirmwareEngine.buildRealWindowsVmEntity(
            generation = SnapRealFirmwareEngine.WindowsGeneration.WIN11_X64_SECURE,
            primaryDiskPath = "/tmp/win11_x64.qcow2"
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = vm.primaryImageUri,
            uefiBiosPath = codeFile.absolutePath,
            uefiVarsPath = varsFile.absolutePath
        )
        val joined = cmd.joinToString(" ")
        assertTrue(joined.contains("if=pflash,format=raw,unit=0,readonly=on,file=${codeFile.absolutePath}"))
        assertTrue(joined.contains("if=pflash,format=raw,unit=1,file=${varsFile.absolutePath}"))
    }

    @Test
    fun bootloaderOptionsForAllArchs_includeRealSnapUefiAndSnapBios() {
        val x64 = QemuCommandBuilder.bootloaderOptionsForArch(QemuCommandBuilder.ARCH_X86_64).map { it.first }
        val i386 = QemuCommandBuilder.bootloaderOptionsForArch(QemuCommandBuilder.ARCH_I386).map { it.first }
        val arm64 = QemuCommandBuilder.bootloaderOptionsForArch(QemuCommandBuilder.ARCH_AARCH64).map { it.first }

        assertTrue(SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_REAL in x64)
        assertTrue(SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_SECURE_WIN11 in x64)
        assertTrue(SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL in x64)

        assertTrue(SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL in i386)
        assertTrue(SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_REAL in i386)

        assertTrue(SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_REAL in arm64)
        assertTrue(SnapRealFirmwareEngine.BOOTLOADER_SNAPUEFI_SECURE_WIN11 in arm64)
    }

    @Test
    fun customFirmwareRomKitZip_containsEdk2OverridesSeaBiosConfigBootLogoAndWorkflow() {
        val zipBytes = SnapRealFirmwareEngine.buildCustomFirmwareRomKitZip()
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entries[entry.name] = zis.readBytes()
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        assertTrue("README.md" in entries)
        assertTrue("assets/SnapBootLogo.bmp" in entries)
        assertTrue("edk2/SnapUefiVendorOverrides.dsc.inc" in entries)
        assertTrue("seabios/snapbios.config" in entries)
        assertTrue(".github/workflows/build-snapuefi-roms.yml" in entries)

        val logo = entries.getValue("assets/SnapBootLogo.bmp")
        assertEquals('B'.code.toByte(), logo[0])
        assertEquals('M'.code.toByte(), logo[1])

        val dsc = String(entries.getValue("edk2/SnapUefiVendorOverrides.dsc.inc"), Charsets.UTF_8)
        assertTrue(dsc.contains("Bradley Callison"))
        assertTrue(dsc.contains("SnapUEFI v1.0"))

        val workflow = String(entries.getValue(".github/workflows/build-snapuefi-roms.yml"), Charsets.UTF_8)
        assertTrue(workflow.contains("SnapUEFI_x64_Secure.fd"))
        assertTrue(workflow.contains("SnapUEFI_ARM64.fd"))
        assertTrue(workflow.contains("SnapBIOS_256k.bin"))
    }
}
