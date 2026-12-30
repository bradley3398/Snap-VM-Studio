package com.ruralerides.snapvm

import com.ruralerides.snapvm.core.input.SnapGamepadXInputBridge
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.AttachedUsbRedirDevice
import com.ruralerides.snapvm.engine.HostBatterySnapshot
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuFirmwareManager
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.engine.SnapHwBridgeProtocol
import com.ruralerides.snapvm.engine.SnapRealFirmwareEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SnapFirmwareAndHwBridgeTest {

    private fun repoRoot(): File {
        val cwd = File(".").canonicalFile
        return if (File(cwd, "scripts/phase2/build_qemu_vmvga_android.sh").exists()) {
            cwd
        } else {
            cwd.parentFile ?: cwd
        }
    }

    @Test
    fun bmpHeaderAndVesaDimensionsMatchSeaBiosSpec() {
        listOf(
            SnapRealFirmwareEngine.BootSplashVesaMode.VESA_640x480,
            SnapRealFirmwareEngine.BootSplashVesaMode.VESA_1024x768
        ).forEach { mode ->
            val bmp = SnapRealFirmwareEngine.generateProceduralBootSplashBmpBytes(mode.width, mode.height)
            assertEquals('B'.code.toByte(), bmp[0])
            assertEquals('M'.code.toByte(), bmp[1])

            val bb = ByteBuffer.wrap(bmp, 0, 54).order(ByteOrder.LITTLE_ENDIAN)
            val fileSize = bb.getInt(2)
            val pixelOffset = bb.getInt(10)
            val dibSize = bb.getInt(14)
            val width = bb.getInt(18)
            val height = bb.getInt(22)
            val planes = bb.getShort(26).toInt()
            val bpp = bb.getShort(28).toInt()
            val compression = bb.getInt(30)

            val rowBytes = mode.width * 3
            val paddedRowBytes = (rowBytes + 3) and 3.inv()
            val expectedSize = 54 + paddedRowBytes * mode.height

            assertEquals(0, paddedRowBytes % 4)
            assertEquals(expectedSize, bmp.size)
            assertEquals(expectedSize, fileSize)
            assertEquals(54, pixelOffset)
            assertEquals(40, dibSize)
            assertEquals(mode.width, width)
            assertEquals(mode.height, height)
            assertTrue("Height must be positive (bottom-up DIB) for SeaBIOS", height > 0)
            assertEquals(1, planes)
            assertEquals(24, bpp)
            assertEquals(0, compression)
        }
    }

    @Test
    fun splashOptInPolicyPreservesSigbusAndVmvgaDefaults() {
        val samplePath = "/data/user/0/com.ruralerides.snapvm/files/qmp/snapbios_splash.bmp"

        // OFF by default on SEABIOS_LEGACY, legacy XP, and vmvga / vm_15
        assertNull(SnapRealFirmwareEngine.resolveBootSplashPathForPolicy(true, false, false, false, samplePath))
        assertNull(SnapRealFirmwareEngine.resolveBootSplashPathForPolicy(false, true, false, false, samplePath))
        assertNull(SnapRealFirmwareEngine.resolveBootSplashPathForPolicy(false, false, true, false, samplePath))

        // Allowed when user explicitly opts in
        assertEquals(samplePath, SnapRealFirmwareEngine.resolveBootSplashPathForPolicy(true, false, false, true, samplePath))
        assertEquals(samplePath, SnapRealFirmwareEngine.resolveBootSplashPathForPolicy(false, false, true, true, samplePath))

        // Enabled automatically on non-vmvga SNAPBIOS_LEGACY_REAL / UEFI modes
        assertEquals(samplePath, SnapRealFirmwareEngine.resolveBootSplashPathForPolicy(false, false, false, false, samplePath))
        assertNull(SnapRealFirmwareEngine.resolveBootSplashPathForPolicy(false, false, false, true, "   "))
    }

    @Test
    fun hostHardwareFwCfgArgsAreSanitizedAndSpecExists() {
        val summary = SnapRealFirmwareEngine.HostHardwareSplashSummary(
            deviceModel = "Samsung, SM-S936U\n",
            socModel = "SM8750=Elite",
            gpuSummary = "Adreno \"8xx\"",
            totalRamMb = 12288L,
            availableRamMb = 6144L
        )
        val args = SnapRealFirmwareEngine.buildHostFwCfgArgs(summary)
        assertEquals(8, args.size)
        assertTrue(args.contains("name=opt/com.snapvm/host_device,string=Samsung  SM-S936U"))
        assertTrue(args.contains("name=opt/com.snapvm/host_soc,string=SM8750 Elite"))
        assertTrue(args.contains("name=opt/com.snapvm/host_gpu,string=Adreno 8xx"))
        assertTrue(args.contains("name=opt/com.snapvm/host_ram_mb,string=12288"))

        val spec = File(repoRoot(), "docs/SNAPUEFI_LOGO_CI_SPEC.md")
        assertTrue("docs/SNAPUEFI_LOGO_CI_SPEC.md must exist", spec.exists())
        val text = spec.readText()
        assertTrue(text.contains("MdeModulePkg/Logo/Logo.bmp"))
        assertTrue(text.contains("LZMA"))
    }

    @Test
    fun hwBridgeProtocolFramingRoundTripsAndRejectsOversizedOrBadFrames() {
        val hostSummary = SnapRealFirmwareEngine.HostHardwareSplashSummary("SM-S936U", "SM8750", "Adreno 8xx", 12288L, 6144L)
        val hostFrame = SnapHwBridgeProtocol.readFrame(
            ByteArrayInputStream(SnapHwBridgeProtocol.encodeHostInfoFrame(hostSummary))
        )
        assertEquals(SnapHwBridgeProtocol.MSG_HOST_INFO, hostFrame.msgType)
        assertTrue(String(hostFrame.payload, Charsets.UTF_8).contains("SM-S936U"))

        val battery = HostBatterySnapshot(levelPercent = 82, isCharging = true, plugSourceLabel = "AC Charger", temperatureC = 33.5f)
        val batFrame = SnapHwBridgeProtocol.readFrame(
            ByteArrayInputStream(SnapHwBridgeProtocol.encodeBatteryFrame(battery))
        )
        assertEquals(SnapHwBridgeProtocol.MSG_BATTERY, batFrame.msgType)
        assertTrue(String(batFrame.payload, Charsets.UTF_8).contains("\"levelPercent\":82"))

        val clipFrame = SnapHwBridgeProtocol.readFrame(
            ByteArrayInputStream(SnapHwBridgeProtocol.encodeClipboardFrame("SnapVM clipboard test"))
        )
        assertEquals(SnapHwBridgeProtocol.MSG_CLIPBOARD_SET, clipFrame.msgType)
        assertEquals("SnapVM clipboard test", String(clipFrame.payload, Charsets.UTF_8))

        val pad = SnapGamepadXInputBridge.XInputSlotState(
            slotIndex = 1,
            connected = true,
            buttons = SnapGamepadXInputBridge.XINPUT_GAMEPAD_A or SnapGamepadXInputBridge.XINPUT_GAMEPAD_START,
            leftTrigger = 128,
            rightTrigger = 255,
            thumbLX = 16000,
            thumbLY = -8000,
            packetNumber = 42
        )
        val padFrame = SnapHwBridgeProtocol.readFrame(
            ByteArrayInputStream(SnapHwBridgeProtocol.encodeGamepadXInputFrame(pad))
        )
        assertEquals(SnapHwBridgeProtocol.MSG_GAMEPAD_XINPUT, padFrame.msgType)
        assertEquals(SnapGamepadXInputBridge.XINPUT_PACKET_BYTES, padFrame.payload.size)
        val padBuf = ByteBuffer.wrap(padFrame.payload).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(42, padBuf.getInt(0))
        assertEquals((pad.buttons and 0xFFFF).toShort(), padBuf.getShort(4))
        assertEquals(128, padBuf.get(6).toInt() and 0xFF)
        assertEquals(255, padBuf.get(7).toInt() and 0xFF)
        assertEquals(16000.toShort(), padBuf.getShort(8))
        assertEquals((-8000).toShort(), padBuf.getShort(10))

        // Corrupt magic rejected
        val badMagic = SnapHwBridgeProtocol.encodeClipboardFrame("ok").apply { this[0] = 'X'.code.toByte() }
        var caughtBadMagic = false
        try {
            SnapHwBridgeProtocol.readFrame(ByteArrayInputStream(badMagic))
        } catch (_: IOException) {
            caughtBadMagic = true
        }
        assertTrue("Bad magic must throw IOException", caughtBadMagic)

        // Oversized payload length rejected in header
        val oversizedHeader = ByteBuffer.allocate(SnapHwBridgeProtocol.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            .put(SnapHwBridgeProtocol.MAGIC)
            .put(SnapHwBridgeProtocol.PROTOCOL_VERSION.toByte())
            .put(SnapHwBridgeProtocol.MSG_CLIPBOARD_SET.toByte())
            .putShort(0)
            .putInt(SnapHwBridgeProtocol.MAX_PAYLOAD_BYTES + 1)
            .array()
        var caughtOversized = false
        try {
            SnapHwBridgeProtocol.readFrame(ByteArrayInputStream(oversizedHeader))
        } catch (_: IOException) {
            caughtOversized = true
        }
        assertTrue("Oversized payload length must throw IOException", caughtOversized)

        // Oversized clipboard rejected before allocation
        var caughtClipCap = false
        try {
            SnapHwBridgeProtocol.encodeClipboardFrame("A".repeat(SnapHwBridgeProtocol.MAX_CLIPBOARD_BYTES + 1))
        } catch (_: IllegalArgumentException) {
            caughtClipCap = true
        }
        assertTrue("Oversized clipboard must throw IllegalArgumentException", caughtClipCap)
    }

    @Test
    fun hwBridgePortCoexistsWithQgaAndWindowsSkipsVirtioInput() {
        val winVm = VirtualMachineEntity(
            id = 15,
            name = "Windows 7 Aero",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "/tmp/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 0L,
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            bootloaderMode = SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL,
            bootSplashImagePath = "/tmp/snapbios_splash.bmp",
            guestAgentEnabled = true,
            virtioInputEnabled = true
        )
        val cmdDefaultOff = QemuCommandBuilder.buildCommand(
            vm = winVm,
            nativeLibraryDir = "/data/lib",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            guestAgentSocketPath = "/tmp/qga_vm_15.sock",
            hwBridgeSocketPath = "/tmp/hwbridge_vm_15.sock",
            bootSplashOptIn = false
        )
        assertTrue(cmdDefaultOff.contains("virtserialport,chardev=qga0,name=org.qemu.guest_agent.0"))
        assertTrue(cmdDefaultOff.contains("socket,path=/tmp/hwbridge_vm_15.sock,server=on,wait=off,id=hwbridge0"))
        assertTrue(cmdDefaultOff.contains("virtserialport,chardev=hwbridge0,name=com.snapvm.hwbridge.0"))
        assertFalse("Windows must never attach virtio-tablet-pci", cmdDefaultOff.contains("virtio-tablet-pci"))
        assertFalse("Windows must never attach virtio-keyboard-pci", cmdDefaultOff.contains("virtio-keyboard-pci"))
        val bootArgOff = cmdDefaultOff[cmdDefaultOff.indexOf("-boot") + 1]
        assertFalse("vmvga boot splash must stay OFF by default", bootArgOff.contains("splash="))

        val cmdOptInOn = QemuCommandBuilder.buildCommand(
            vm = winVm,
            nativeLibraryDir = "/data/lib",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            guestAgentSocketPath = "/tmp/qga_vm_15.sock",
            hwBridgeSocketPath = "/tmp/hwbridge_vm_15.sock",
            bootSplashOptIn = true
        )
        val bootArgOn = cmdOptInOn[cmdOptInOn.indexOf("-boot") + 1]
        assertTrue("Opt-in splash must attach when toggled on", bootArgOn.contains("splash=/tmp/snapbios_splash.bmp"))

        // Linux guest allows virtio-input; Windows guest always blocks it
        assertTrue(QemuCommandBuilder.shouldAttachVirtioInputForGuest(virtioInputEnabled = true, isWindowsGuest = false))
        assertFalse(QemuCommandBuilder.shouldAttachVirtioInputForGuest(virtioInputEnabled = false, isWindowsGuest = false))
        assertFalse(QemuCommandBuilder.shouldAttachVirtioInputForGuest(virtioInputEnabled = true, isWindowsGuest = true))
        assertNotNull(SnapHwBridgeProtocol.PORT_NAME)
    }

    @Test
    fun snapBios256kIsPreferredWhenValidAndFallsBackToStockBios() {
        val dir = kotlin.io.path.createTempDirectory("snapbios_test").toFile()
        try {
            val stock = File(dir, QemuFirmwareManager.STOCK_SEABIOS_256K).apply { writeBytes(ByteArray(262_144)) }
            val classic = File(dir, "bios.bin").apply { writeBytes(ByteArray(131_072)) }

            // No snapbios yet -> falls back to stock bios-256k.bin
            assertEquals(
                stock.absolutePath,
                QemuFirmwareManager.resolveValidatedSeaBiosInShareDir(dir, QemuFirmwareManager.STOCK_SEABIOS_256K)
            )

            // Truncated/invalid snapbios -> still falls back to stock bios-256k.bin
            val snap = File(dir, QemuFirmwareManager.SNAPBIOS_256K).apply { writeBytes(ByteArray(1000)) }
            assertEquals(
                stock.absolutePath,
                QemuFirmwareManager.resolveValidatedSeaBiosInShareDir(dir, QemuFirmwareManager.STOCK_SEABIOS_256K)
            )

            // Exact 262,144-byte snapbios -> preferred automatically
            snap.writeBytes(ByteArray(262_144))
            assertEquals(
                snap.absolutePath,
                QemuFirmwareManager.resolveValidatedSeaBiosInShareDir(dir, QemuFirmwareManager.STOCK_SEABIOS_256K)
            )

            // QemuCommandBuilder also prefers valid snapbios-256k.bin when given stock path
            val vm = VirtualMachineEntity(
                id = 20,
                name = "Legacy BIOS Test",
                osFamily = "Windows",
                architecture = QemuCommandBuilder.ARCH_X86_64,
                cpuCores = 2,
                ramLimitMb = 1024,
                primaryImageUri = "/tmp/disk.qcow2",
                primaryImageName = "disk.qcow2",
                primaryImageFormat = "QCOW2",
                primaryImageSizeBytes = 0L,
                bootloaderMode = SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL
            )
            val cmdSnap = QemuCommandBuilder.buildCommand(
                vm = vm,
                nativeLibraryDir = "/data/lib",
                kvmAccessible = false,
                primaryImagePath = "/tmp/disk.qcow2",
                uefiBiosPath = stock.absolutePath,
                qemuShareDirPath = dir.absolutePath
            )
            assertEquals(snap.absolutePath, cmdSnap[cmdSnap.indexOf("-bios") + 1])

            // Remove both 256 KB ROMs -> falls back to bios.bin (131,072 bytes)
            snap.delete()
            stock.delete()
            assertEquals(
                classic.absolutePath,
                QemuFirmwareManager.resolveValidatedSeaBiosInShareDir(dir, QemuFirmwareManager.STOCK_SEABIOS_256K)
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun usbRedirFlagsAreStrictlyOptInPerAttachedDevice() {
        val winVm = VirtualMachineEntity(
            id = 15,
            name = "Windows 7 Aero",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "/tmp/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 0L,
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            usbController = "qemu-xhci"
        )
        val nonUsbCmd = QemuCommandBuilder.buildCommand(
            vm = winVm,
            nativeLibraryDir = "/data/lib",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2"
        )
        assertFalse("Non-USB launches must not emit usb-redir flags", nonUsbCmd.any { it.contains("usb-redir") })

        val dev = AttachedUsbRedirDevice(
            deviceId = 7,
            vidPidHex = "045E:028E",
            socketPath = "/tmp/usbredir_7.sock",
            displayLabel = "Xbox Controller"
        )
        val usbCmd = QemuCommandBuilder.buildCommand(
            vm = winVm,
            nativeLibraryDir = "/data/lib",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            attachedUsbRedirDevices = listOf(dev)
        )
        assertTrue(usbCmd.contains("socket,path=/tmp/usbredir_7.sock,server=on,wait=off,id=usbredir_ch_7"))
        assertTrue(usbCmd.any { it.startsWith("usb-redir,chardev=usbredir_ch_7,id=usbredir_dev_7,bus=") })
    }

    @Test
    fun phase2SeaBiosCiAndUsbRedirScriptInvariantsHold() {
        val root = repoRoot()
        val seaBiosScript = File(root, "scripts/phase2/build_snapbios_seabios.sh").readText()
        assertTrue(seaBiosScript.contains("CONFIG_ROM_SIZE=256"))
        assertTrue(seaBiosScript.contains("CONFIG_BOOTSPLASH=y"))
        assertTrue(seaBiosScript.contains("CONFIG_FLOPPY is not set"))
        assertTrue(seaBiosScript.contains("CONFIG_LPT is not set"))
        assertTrue(seaBiosScript.contains("CONFIG_AHCI=y"))
        assertTrue(seaBiosScript.contains("CONFIG_VIRTIO_SCSI=y"))
        assertTrue(seaBiosScript.contains("opt/com.snapvm/host_device"))
        assertTrue(seaBiosScript.contains("262144"))

        val buildYml = File(root, ".github/workflows/build.yml").readText()
        assertTrue(buildYml.contains("snapbios-seabios-256k:"))
        assertTrue(buildYml.contains("slirp4.9.1-resolv1"))

        val phase2Script = File(root, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue(phase2Script.contains("--enable-usb-redir"))
        assertTrue(phase2Script.contains(".snapvm_usbredir_v1"))
        assertTrue(phase2Script.contains(".snapvm_slirp_resolv_v1"))

        val usbCpp = File(root, "app/src/main/cpp/snap_usbredir_bridge.cpp").readText()
        val setOptIdx = usbCpp.indexOf("set_option(nullptr, kLibusbOptionNoDeviceDiscovery)")
        val initIdx = usbCpp.indexOf("rt.init(&session->ctx)")
        assertTrue("NO_DEVICE_DISCOVERY must be called before libusb_init", setOptIdx in 1 until initIdx)
        assertTrue("Must wrap Android FD via libusb_wrap_sys_device", usbCpp.contains("wrap_sys_device("))
    }
}
