package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.BochsVirtualizationEngine
import com.ruralerides.snapvm.engine.Box64FexTranslationEngine
import com.ruralerides.snapvm.engine.NativeProcessEnvironment
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.TinyEmuVirtualizationEngine
import com.ruralerides.snapvm.engine.VirtualizationEngineRegistry
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.engine.VmAssetDownloadManager
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.ui.theme.OsVisualTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExampleUnitTest {
    @Test
    fun `verify aarch64 qemu command builder with gicv3 virgl opengl xhci qga rtc and safe audiodev`() {
        val vm = VirtualMachineEntity(
            name = "Debian ARM64",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "content://com.android.externalstorage.documents/document/primary%3Adebian.qcow2",
            primaryImageName = "debian.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 4_000_000_000L,
            driverIsoUri = "content://drivers.iso",
            driverIsoName = "drivers.iso",
            uefiBiosUri = "content://QEMU_EFI.fd",
            uefiBiosName = "QEMU_EFI.fd",
            useKvmIfAvailable = true,
            displayBackend = "VNC",
            displayPort = 5900,
            vGpuEnabled = true,
            virglOpenGlEs = true,
            gpuAccelMode = "VIRGL_OPENGL_ES",
            displayResolution = "1280x720",
            ethernetEnabled = true,
            portForwardRules = "tcp::2222-:22,tcp::8080-:80",
            sharedFolderUri = "content://shared",
            sharedFolderName = "SharedDocs",
            sharedFolderMode = "virtio-9p",
            audioBackend = "AAudio", // Should be safely ignored because QEMU does not compile aaudio
            audioDevice = "virtio-sound-pci",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 1024,
            diskCacheMode = "unsafe",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            virtioMultiQueue = true,
            virtioRngEnabled = true,
            virtioBalloonEnabled = true,
            usbXhciEnabled = true,
            guestAgentEnabled = true,
            virtioInputEnabled = true,
            gicVersion = 3,
            rtcHostClock = true,
            cpuExtraFlags = "pmu=off",
            customCliFlags = "-no-reboot"
        )

        val tcgCmd = QemuCommandBuilder.buildCommand(
            vm = vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/proc/self/fd/42",
            driverIsoPath = "/proc/self/fd/43",
            uefiBiosPath = "/proc/self/fd/44",
            sharedFolderHostPath = "/storage/emulated/0/Download",
            qmpSocketPath = "/data/data/com.ruralerides.snapvm/files/qmp.sock",
            guestAgentSocketPath = "/data/data/com.ruralerides.snapvm/files/qga.sock",
            qemuShareDirPath = "/data/data/com.ruralerides.snapvm/files/qemu-share"
        )

        assertTrue(tcgCmd[0].endsWith("libqemu-system-aarch64.so"))
        assertTrue(tcgCmd.contains("-L"))
        assertTrue(tcgCmd.contains("/data/data/com.ruralerides.snapvm/files/qemu-share"))
        assertTrue(tcgCmd.contains("-accel"))
        assertTrue(tcgCmd.any { it.startsWith("tcg,thread=multi,tb-size=") })
        assertTrue(tcgCmd.contains("-machine"))
        assertTrue(tcgCmd.contains("virt,gic-version=3,highmem=on,its=on,acpi=on"))
        assertTrue(tcgCmd.contains("-cpu"))
        assertTrue(tcgCmd.any { it.contains("cortex-a76") && it.contains("pmu=off") })
        val maxCpuCmd = QemuCommandBuilder.buildCommand(
            vm = vm.copy(cpuModel = "max"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/proc/self/fd/42"
        )
        assertTrue(maxCpuCmd.any { it.contains("pauth=off") && it.contains("sve=off") && it.contains("pmu=off") })
        assertTrue(com.ruralerides.snapvm.engine.ProcTelemetryReader.recommendedTcgCores() in 2..4)
        assertTrue(tcgCmd.contains("-smp"))
        assertTrue(tcgCmd.contains("4,sockets=1,cores=4,threads=1"))
        assertTrue(tcgCmd.contains("-m"))
        assertTrue(tcgCmd.contains("2048M"))
        assertTrue(tcgCmd.contains("-bios"))
        assertTrue(tcgCmd.contains("/proc/self/fd/44"))
        assertTrue(tcgCmd.contains("iothread,id=iothread0"))
        assertTrue(tcgCmd.contains("virtio-scsi-pci,id=scsi0,iothread=iothread0,num_queues=4"))
        assertTrue(tcgCmd.any { it.startsWith("file=/proc/self/fd/42,format=qcow2,if=none,id=drive0,cache=writeback,aio=threads") && it.contains("discard=unmap") })
        assertTrue(tcgCmd.contains("virtio-blk-pci,drive=drive0,bootindex=2,iothread=iothread0,num-queues=4,write-cache=on"))
        assertTrue(tcgCmd.contains("virtio-rng-pci,rng=rng0"))
        assertTrue(tcgCmd.any { it.startsWith("virtio-balloon-pci") })
        assertTrue(tcgCmd.contains("virtio-gpu-pci,edid=on,max_outputs=1,xres=1280,yres=720"))
        assertFalse(tcgCmd.contains("egl-headless,gl=es"))
        assertTrue(tcgCmd.contains("user,id=net0,ipv4=on,ipv6=off,net=10.0.2.0/24,host=10.0.2.2,dhcpstart=10.0.2.15,dns=10.0.2.3,hostfwd=tcp::2222-:22,hostfwd=tcp::8080-:80"))
        assertTrue(tcgCmd.contains("virtio-net-pci,netdev=net0"))
        assertTrue(tcgCmd.any { it.contains("local,id=fsdev0,path=/storage/emulated/0/Download") && it.contains("security_model=mapped-xattr") })
        assertTrue(tcgCmd.any { it.contains("virtio-9p-pci") && it.contains("fsdev=fsdev0") && it.contains("mount_tag=hostshare") })
        assertTrue(tcgCmd.contains("qemu-xhci,id=xhci"))
        assertTrue(tcgCmd.contains("virtio-keyboard-pci"))
        assertTrue(tcgCmd.contains("virtio-tablet-pci"))
        assertTrue(tcgCmd.contains("virtserialport,chardev=qga0,name=org.qemu.guest_agent.0"))
        assertTrue(tcgCmd.contains("-rtc"))
        assertTrue(tcgCmd.contains("base=localtime,clock=host"))
        assertFalse(tcgCmd.contains("aaudio,id=snd0"))
        assertTrue(tcgCmd.contains("-qmp"))
        assertTrue(tcgCmd.contains("unix:/data/data/com.ruralerides.snapvm/files/qmp.sock,server,nowait"))
        assertTrue(tcgCmd.contains("-vnc"))
        assertTrue(tcgCmd.contains("127.0.0.1:0,share=force-shared"))
        assertTrue(tcgCmd.contains("-no-reboot"))
    }

    @Test
    fun `verify snapdragon x2 elite and project renegade woa profiles with nvme e1000e and acpi`() {
        val snapdragonX2Vm = VirtualMachineEntity(
            name = "Windows 11 ARM64 X2 Elite",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 6,
            ramLimitMb = 3072,
            primaryImageUri = "/data/files/disks/win11.qcow2",
            primaryImageName = "win11.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 64_000_000_000L,
            cpuModel = "SNAPDRAGON_X2_ELITE",
            vgaCard = "virtio-gpu-pci",
            enable3dAcceleration = true,
            nicModel = "e1000e",
            storageController = "nvme",
            usbController = "qemu-xhci",
            hidDeviceMode = "VIRTIO_AND_USB",
            audioDevice = "intel-hda",
            nativeSpeedMode = true
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = snapdragonX2Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win11.qcow2",
            driverIsoPath = "/data/files/isos/Windows11_Client_arm64.iso",
            uefiBiosPath = "/data/files/qemu-share/edk2-aarch64-code.fd",
            qemuShareDirPath = "/data/files/qemu-share"
        )
        assertTrue(cmd.contains("-machine"))
        assertTrue(cmd.contains("virt,gic-version=3,highmem=on,acpi=on"))
        assertTrue(cmd.any { it.contains("pauth-impdef=on") && it.contains("pmu=off") })
        assertTrue(cmd.any { it.contains("Qualcomm") && it.contains("Snapdragon X2 Elite") })
        assertTrue(cmd.contains("nvme,serial=SNAPVMNVME01,id=nvme0"))
        assertTrue(cmd.any { it.startsWith("nvme-ns,drive=drive0,bus=nvme0") })
        assertTrue(cmd.any { it.startsWith("scsi-cd,drive=cdrom0,bus=scsi0.0") })
        assertTrue(cmd.contains("usb-tablet,bus=xhci.0"))
        assertTrue(cmd.contains("usb-kbd,bus=xhci.0"))
        assertFalse(cmd.contains("virtio-keyboard-pci"))
        assertFalse(cmd.contains("virtio-tablet-pci"))
        assertTrue(cmd.contains("ramfb"))
        assertTrue(cmd.contains("e1000e,netdev=net0,romfile="))
        assertTrue(cmd.contains("intel-hda"))
        assertTrue(cmd.contains("-L"))

        val virglWin11Vm = snapdragonX2Vm.copy(virglOpenGlEs = true)
        val virglWin11Cmd = QemuCommandBuilder.buildCommand(
            vm = virglWin11Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win11.qcow2"
        )
        assertTrue(virglWin11Cmd.contains("-vga"))
        assertTrue(virglWin11Cmd.contains("none"))
        assertTrue(virglWin11Cmd.contains("virtio-gpu-gl-pci,id=gpu0,edid=on,xres=1280,yres=720"))
        assertTrue(virglWin11Cmd.contains("egl-headless,gl=on"))

        val renegadeVm = snapdragonX2Vm.copy(
            name = "Renegade WoA SDM845",
            cpuModel = "RENEGADE_SDM845",
            vgaCard = "ramfb",
            virglOpenGlEs = false
        )
        val renegadeCmd = QemuCommandBuilder.buildCommand(
            vm = renegadeVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win11.qcow2",
            uefiBiosPath = "/data/files/qemu-share/edk2-aarch64-code.fd",
            qemuShareDirPath = "/data/files/qemu-share"
        )
        assertTrue(renegadeCmd.any { it.contains("Project Renegade") })
        assertTrue(renegadeCmd.contains("ramfb"))
    }

    @Test
    fun `verify bios bootloader direct kernel vulkan venus and x86_64 audio sdl2 spice builders`() {
        assertTrue(QemuCommandBuilder.VM_PRESETS.size >= 8)
        assertEquals(OsVisualTheme.SNAPVM_CYBER, OsVisualTheme.fromId("SNAPVM_CYBER"))
        assertEquals(OsVisualTheme.UBUNTU_YARU, OsVisualTheme.fromId("UBUNTU_YARU"))
        assertTrue(VmAssetId.SEABIOS_FIRMWARE.defaultUrl.startsWith("https://"))
        assertTrue(VmAssetId.VIRTIO_WIN_DRIVER_ISO.defaultUrl.startsWith("https://"))

        val x86SeaBiosVm = VirtualMachineEntity(
            name = "Alpine x86_64 SeaBIOS + Venus",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 2,
            ramLimitMb = 1024,
            primaryImageUri = "/sdcard/alpine.iso",
            primaryImageName = "alpine.iso",
            primaryImageFormat = "ISO",
            primaryImageSizeBytes = 200_000_000L,
            useKvmIfAvailable = true,
            displayBackend = "SDL2",
            displayPort = 5900,
            vGpuEnabled = true,
            virglOpenGlEs = true,
            gpuAccelMode = "VULKAN_VENUS",
            displayResolution = "1920x1080",
            bootloaderMode = "SEABIOS_LEGACY",
            bootOrder = "dc",
            bootMenuEnabled = true,
            kernelCmdline = "console=ttyS0 quiet",
            ethernetEnabled = false,
            audioBackend = "sdl",
            audioDevice = "intel-hda",
            cpuExtraFlags = ""
        )

        val tempBiosDir = java.nio.file.Files.createTempDirectory("snapvm_bios_256k_test").toFile()
        val tempBiosFile = java.io.File(tempBiosDir, "bios-256k.bin").apply { writeBytes(ByteArray(262_144)) }
        try {
            val kvmCmd = QemuCommandBuilder.buildCommand(
                vm = x86SeaBiosVm,
                nativeLibraryDir = "/data/app/lib/arm64",
                kvmAccessible = true,
                primaryImagePath = "/sdcard/alpine.iso",
                uefiBiosPath = tempBiosFile.absolutePath,
                kernelPath = "/sdcard/vmlinuz",
                initrdPath = "/sdcard/initramfs.gz",
                dtbPath = "/sdcard/board.dtb"
            )

            assertTrue(kvmCmd[0].endsWith("libqemu-system-x86_64.so"))
            assertTrue(kvmCmd.contains("kvm,kernel-irqchip=on"))
            assertTrue(kvmCmd.contains("q35,hpet=off"))
            assertTrue(kvmCmd.contains("-bios"))
            assertTrue(kvmCmd.contains(tempBiosFile.absolutePath))
            assertTrue(kvmCmd.contains("-boot"))
            assertTrue(kvmCmd.any { it.contains("bootindex=") })
            assertTrue(kvmCmd.contains("menu=on"))
            assertFalse("Must not mix -boot order= with bootindex=", kvmCmd.any { it.contains("order=") })
            assertFalse(kvmCmd.any { it.contains("splash-time=") || it.contains("splash=") })
            assertTrue(kvmCmd.contains("-kernel"))
            assertTrue(kvmCmd.contains("/sdcard/vmlinuz"))
            assertTrue(kvmCmd.contains("-initrd"))
            assertTrue(kvmCmd.contains("/sdcard/initramfs.gz"))
            assertTrue(kvmCmd.contains("-dtb"))
            assertTrue(kvmCmd.contains("/sdcard/board.dtb"))
            assertTrue(kvmCmd.contains("-append"))
            assertTrue(kvmCmd.contains("console=ttyS0 quiet"))
            assertTrue(kvmCmd.contains("virtio-gpu-pci,edid=on,max_outputs=1,xres=1920,yres=1080"))
            assertTrue(kvmCmd.contains("none,id=snd0"))
            assertTrue(kvmCmd.contains("intel-hda"))
            assertFalse(kvmCmd.contains("virtio-net-pci,netdev=net0"))
            assertEquals("libqemu-system-x86_64.so", QemuCommandBuilder.binaryFileNameForArch("x86_64"))
            assertEquals("libqemu-system-i386.so", QemuCommandBuilder.binaryFileNameForArch("i386"))
        } finally {
            tempBiosDir.deleteRecursively()
        }

        val winX64Vm = VirtualMachineEntity(
            name = "Windows 10 x64 Speed",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "/sdcard/win10.qcow2",
            primaryImageName = "win10.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            ramPreallocEnabled = true,
            noHpetOnX86 = true,
            hyperVEnlightenments = true,
            cpuExtraFlags = "+topoext"
        )
        val winCmd = QemuCommandBuilder.buildCommand(
            vm = winX64Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/win10.qcow2"
        )
        assertFalse(winCmd.contains("-mem-prealloc"))
        assertTrue(winCmd.contains("mem-lock=off"))
        assertTrue(winCmd.contains("q35,hpet=off"))
        assertFalse(winCmd.contains("-no-hpet"))
        assertTrue(winCmd.any { it.contains("max,l3-cache=on,migratable=off,hv-relaxed,hv-spinlocks=0x1fff,hv-vapic,hv-time") })
        assertFalse(winCmd.any { it.contains("+topoext") })
        val winKvmCmd = QemuCommandBuilder.buildCommand(
            vm = winX64Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = true,
            primaryImagePath = "/sdcard/win10.qcow2"
        )
        assertTrue(winKvmCmd.any { it.contains("+topoext") })
        val (fastCores, maskHex) = com.ruralerides.snapvm.engine.ProcTelemetryReader.readPerformanceCpuMask()
        assertTrue(fastCores.isNotEmpty())
        assertTrue(maskHex.startsWith("0x"))

        val i386Vm = x86SeaBiosVm.copy(
            architecture = QemuCommandBuilder.ARCH_I386,
            displayBackend = "SPICE",
            displayPort = 5930,
            gpuAccelMode = "VIRTIO_2D",
            virglOpenGlEs = false
        )
        val i386Cmd = QemuCommandBuilder.buildCommand(
            vm = i386Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/alpine.iso"
        )
        assertTrue(i386Cmd[0].endsWith("libqemu-system-i386.so"))
        assertTrue(i386Cmd.contains("pc,hpet=off"))
        assertTrue(i386Cmd.contains("-spice"))
        assertTrue(i386Cmd.any { it.startsWith("port=5930,addr=127.0.0.1,disable-ticketing=on") })
    }

    @Test
    fun `verify multi-engine registry process environment bochs tinyemu box64 and sha256 verifier`() {
        assertEquals(20, VirtualizationEngineRegistry.allEngines.size)
        assertEquals(
            VirtualizationEngineType.UTM,
            VirtualizationEngineRegistry.getEngine("UTM").engineId
        )
        assertEquals(
            VirtualizationEngineType.AVF_CROSVM,
            VirtualizationEngineRegistry.getEngine("AVF_CROSVM").engineId
        )

        val tmpDir = File(System.getProperty("java.io.tmpdir"), "snapvm_test_cache")
        val homeDir = File(System.getProperty("java.io.tmpdir"), "snapvm_test_home")
        tmpDir.mkdirs()
        homeDir.mkdirs()
        val baseEnv = NativeProcessEnvironment.buildBaseEnvironment(
            nativeLibraryDir = "/data/app/com.ruralerides.snapvm/lib/arm64",
            cacheDir = tmpDir,
            filesDir = homeDir
        )
        assertEquals("/data/app/com.ruralerides.snapvm/lib/arm64", baseEnv["LD_LIBRARY_PATH"])
        assertFalse((baseEnv["LD_LIBRARY_PATH"] ?: "").contains("/vendor/lib64"))
        assertEquals(tmpDir.absolutePath, baseEnv["TMPDIR"])
        assertEquals(homeDir.absolutePath, baseEnv["HOME"])

        val sampleVm = VirtualMachineEntity(
            name = "FreeDOS Bochs",
            osFamily = "Other",
            engineType = VirtualizationEngineType.BOCHS,
            architecture = "i386",
            cpuCores = 2,
            ramLimitMb = 256,
            primaryImageUri = "/sdcard/freedos.img",
            primaryImageName = "freedos.img",
            primaryImageFormat = "IMG",
            primaryImageSizeBytes = 64_000_000L
        )
        val bochsCfg = BochsVirtualizationEngine().generateBochsrcContent(
            vm = sampleVm,
            primaryImagePath = "/sdcard/freedos.img",
            driverIsoPath = "/sdcard/virtio-win.iso",
            uefiBiosPath = null
        )
        assertTrue(bochsCfg.contains("megs: 256"))
        assertTrue(bochsCfg.contains("ata0-master: type=disk, path=\"/sdcard/freedos.img\""))

        val temuCfg = TinyEmuVirtualizationEngine().generateTinyEmuConfig(
            vm = sampleVm.copy(engineType = VirtualizationEngineType.TINYEMU, architecture = "riscv64"),
            primaryImagePath = "/sdcard/riscv_rootfs.img",
            uefiBiosPath = "/sdcard/bbl.bin",
            sharedFolderHostPath = "/sdcard/Download"
        )
        assertTrue(temuCfg.contains("machine: \"riscv64\""))
        assertTrue(temuCfg.contains("drive0: { file: \"/sdcard/riscv_rootfs.img\" }"))

        val box64Env = Box64FexTranslationEngine().buildTurnipZinkBox64Env(
            nativeLibraryDir = "/data/app/com.ruralerides.snapvm/lib/arm64",
            cacheDir = tmpDir,
            filesDir = homeDir,
            enableTurnipZink = true
        )
        assertEquals("1", box64Env["BOX64_DYNAREC"])
        assertEquals("zink", box64Env["MESA_LOADER_DRIVER_OVERRIDE"])
        assertEquals("zink", box64Env["GALLIUM_DRIVER"])

        val shaTestFile = File(tmpDir, "test_firmware.fd")
        shaTestFile.writeText("SnapVM-UEFI-Firmware-Test-Payload")
        val digest = VmAssetDownloadManager.computeFileSha256(shaTestFile)
        assertEquals(64, digest.length)
        shaTestFile.delete()
    }

    @Test
    fun `verify 12 bios modes youtube live audio and x86 i386 to arm64 translation`() {
        assertTrue(QemuCommandBuilder.BOOTLOADER_MODES.size >= 12)
        assertTrue(QemuCommandBuilder.VM_PRESETS.any { it.id == "YOUTUBE_MEDIA_TURBO" })
        assertTrue(QemuCommandBuilder.VM_PRESETS.any { it.id == "X86_TO_ARM64_TRANSLATOR" })

        val ytVm = VirtualMachineEntity(
            name = "YouTube 120 FPS Turbo",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 6,
            ramLimitMb = 3072,
            primaryImageUri = "/sdcard/debian.qcow2",
            primaryImageName = "debian.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 16_000_000_000L,
            displayResolution = "960x540",
            audioBackend = "android_live",
            audioDevice = "intel-hda",
            bootloaderMode = "UEFI_EDK2_SECURE",
            nativeSpeedMode = true
        )
        val ytCmd = QemuCommandBuilder.buildCommand(
            vm = ytVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/debian.qcow2",
            audioStreamWavPath = "/data/cache/snapvm_audio_1.wav"
        )
        assertTrue(ytCmd.contains("virtio-gpu-pci,edid=on,max_outputs=1,xres=960,yres=540"))
        assertTrue(ytCmd.contains("wav,id=snd0,path=/data/cache/snapvm_audio_1.wav,out.fixed-settings=on,out.frequency=44100,out.channels=2,out.format=s16"))
        assertTrue(ytCmd.contains("intel-hda"))

        val i386DynarecVm = VirtualMachineEntity(
            name = "i386 to ARM64",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_I386,
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "/sdcard/win32.qcow2",
            primaryImageName = "win32.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 8_000_000_000L,
            cpuModel = "X86_ARM64_DYNAREC",
            bootloaderMode = "UEFI_I386_32BIT",
            nativeSpeedMode = true
        )
        val i386Cmd = QemuCommandBuilder.buildCommand(
            vm = i386DynarecVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/win32.qcow2"
        )
        assertTrue(i386Cmd.contains("qemu32"))
        assertFalse(i386Cmd.any { it.contains("l3-cache=on") || it.contains("migratable=off") })
        assertTrue(i386Cmd.contains("PIIX4_PM.disable_s3=1"))
    }

    @Test
    fun `verify vectras cvbi archive importer and open source arm bios assets`() {
        assertTrue(VmAssetId.ARM64_UEFI_VARS.defaultUrl.startsWith("https://"))
        assertTrue(VmAssetId.ARM32_UEFI_FIRMWARE.defaultUrl.startsWith("https://"))
        assertTrue(VmAssetId.ALPINE_VIRT_ARM64_ISO.defaultUrl.startsWith("https://"))
        assertTrue(VmAssetId.DEBIAN_NOCLOUD_ARM64_QCOW2.defaultUrl.startsWith("https://"))
        assertTrue(VmAssetId.TINYCORE_PURE64_GUI_ISO.hasGuiDesktop)
        assertTrue(VmAssetId.FEDORA_LXQT_ARM64_ISO.hasGuiDesktop)
        assertTrue(VmAssetId.UBUNTU_DESKTOP_ARM64_ISO.hasGuiDesktop)
        assertTrue(VmAssetId.DEBIAN_LIVE_XFCE_X64_ISO.hasGuiDesktop)
        assertTrue(VmAssetId.downloadableVmEntries.size >= 12)
        assertTrue(VmAssetId.downloadableVmEntries.all { it.defaultUrl.startsWith("https://") })

        val tinyCoreVm = VirtualMachineEntity(
            name = "TinyCorePure64 GUI",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 2,
            ramLimitMb = 1024,
            primaryImageUri = "/data/files/assets/TinyCorePure64-current.iso",
            primaryImageName = "TinyCorePure64-current.iso",
            primaryImageFormat = "ISO",
            primaryImageSizeBytes = 41_943_040L,
            bootloaderMode = "SEABIOS_LEGACY",
            vgaCard = "std",
            storageController = "ide",
            hidDeviceMode = "USB_TABLET_KBD"
        )
        val tinyCoreCmd = QemuCommandBuilder.buildCommand(
            vm = tinyCoreVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/assets/TinyCorePure64-current.iso",
            uefiBiosPath = "/data/files/qemu-share/bios-256k.bin"
        )
        assertTrue(tinyCoreCmd.contains("ide-cd,drive=cd0,bootindex=1"))
        assertTrue(tinyCoreCmd.contains("-vga"))
        assertTrue(tinyCoreCmd.contains("std"))

        // Build a real synthetic Vectras VM .cvbi ZIP archive in memory (with a Zip-Slip entry to ensure it is safely ignored)
        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("../evil_escape.txt"))
            zos.write("blocked".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(java.util.zip.ZipEntry("rom-data.json"))
            val romJson = """
                {
                  "title": "Windows 11 ARM64 Vectras",
                  "arch": "ARM64",
                  "drive": "win11_disk.qcow2",
                  "cdrom": "win11_setup.iso",
                  "qemu": "-m 3072 -smp 6 -vga virtio",
                  "author": "Vectras Community"
                }
            """.trimIndent()
            zos.write(romJson.toByteArray())
            zos.closeEntry()

            zos.putNextEntry(java.util.zip.ZipEntry("win11_disk.qcow2"))
            zos.write(byteArrayOf('Q'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 0xFB.toByte(), 0, 0, 0, 3))
            zos.closeEntry()

            zos.putNextEntry(java.util.zip.ZipEntry("win11_setup.iso"))
            zos.write(ByteArray(2048))
            zos.closeEntry()
        }

        val outDir = File(System.getProperty("java.io.tmpdir"), "snapvm_cvbi_test_${System.currentTimeMillis()}")
        try {
            val result = com.ruralerides.snapvm.engine.VectrasCvbiImporter.importFromStream(
                inputStream = java.io.ByteArrayInputStream(baos.toByteArray()),
                archiveDisplayName = "Win11_ARM64.cvbi",
                targetDir = outDir
            )
            assertTrue(result.hasRomDataJson)
            assertEquals("Windows 11 ARM64 Vectras", result.vm.name)
            assertEquals(QemuCommandBuilder.ARCH_AARCH64, result.vm.architecture)
            assertEquals("Windows", result.vm.osFamily)
            assertEquals(3072, result.vm.ramLimitMb)
            assertEquals(6, result.vm.cpuCores)
            assertEquals("QCOW2", result.vm.primaryImageFormat)
            assertEquals("win11_disk.qcow2", result.vm.primaryImageName)
            assertEquals("win11_setup.iso", result.vm.driverIsoName)
            assertEquals("ramfb", result.vm.vgaCard)
            assertEquals("nvme", result.vm.storageController)
            assertFalse(File(outDir.parentFile, "evil_escape.txt").exists())
        } finally {
            outDir.deleteRecursively()
        }

        val qmpSpace = com.ruralerides.snapvm.engine.QmpClient.buildSendKeyJson(listOf("spc"), 160)
        assertEquals(
            """{"execute":"send-key","arguments":{"keys":[{"type":"qcode","data":"spc"}],"hold-time":160}}""",
            qmpSpace
        )
        val qmpCad = com.ruralerides.snapvm.engine.QmpClient.buildSendKeyJson(listOf("ctrl", "alt", "delete"), 150)
        assertTrue(qmpCad.contains(""""data":"ctrl""""))
        assertTrue(qmpCad.contains(""""data":"delete""""))
        assertTrue(qmpCad.contains(""""hold-time":150"""))
    }

    @Test
    fun `verify qubevm keysym unicode map pointer acceleration pflash x86 and hardware options`() {
        // 1. KeySymMap Unicode & X11 keysym mapping
        assertEquals('A'.code, com.ruralerides.snapvm.engine.KeySymMap.unicodeToKeysym('A'.code))
        assertEquals(0x06E1, com.ruralerides.snapvm.engine.KeySymMap.unicodeToKeysym(0x0410)) // Cyrillic A
        assertEquals(0x05C7, com.ruralerides.snapvm.engine.KeySymMap.unicodeToKeysym(0x0627)) // Arabic Alef
        assertEquals(0x04B1, com.ruralerides.snapvm.engine.KeySymMap.unicodeToKeysym(0x30A2)) // Katakana A (XK_kana_a)
        assertEquals(0x04B2, com.ruralerides.snapvm.engine.KeySymMap.unicodeToKeysym(0x30A4)) // Katakana I (XK_kana_i)
        assertEquals(0x0101F600, com.ruralerides.snapvm.engine.KeySymMap.unicodeToKeysym(0x1F600)) // Direct Unicode keysym fallback

        // 2. Sub-pixel PointerAcceleration remainder carry-over
        val accel = com.ruralerides.snapvm.engine.PointerAcceleration(0.7f)
        assertEquals(0f, accel.updateDx(1f), 0.001f) // accum = 0.7 -> 0 px, remainder = 0.7
        assertEquals(1f, accel.updateDx(1f), 0.001f) // accum = 1.4 -> 1 px, remainder = 0.4
        assertEquals(0f, accel.updateDy(-1f), 0.001f) // accum = -0.7 -> 0 px
        assertEquals(-1f, accel.updateDy(-1f), 0.001f) // accum = -1.4 -> -1 px
        accel.clear()

        // 3. QubeVM ROM assets
        assertTrue(VmAssetId.QUBE_ARM_EFI_FIRMWARE.defaultUrl.startsWith("https://"))
        assertTrue(VmAssetId.QUBE_ARM_VARS_FIRMWARE.defaultUrl.startsWith("https://"))
        assertTrue(VmAssetId.QUBE_X86_EFI_FIRMWARE.defaultUrl.startsWith("https://"))
        assertEquals("a,,b.qcow2", QemuCommandBuilder.escapeQemuOpt("a,b.qcow2"))

        // 4. x86_64 pflash NVRAM + -overcommit mem-lock=off + -vga none for device-backed GPU + ich9-intel-hda
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "snapvm_qube_test_${System.currentTimeMillis()}")
        tmpDir.mkdirs()
        try {
            val x86Code = File(tmpDir, "QUBE_x86_EFI.fd").apply {
                java.io.RandomAccessFile(this, "rw").use { it.setLength(3_653_632L) }
            }
            val x86Vars = File(tmpDir, "vm_99_x86_64_vars.fd").apply {
                java.io.RandomAccessFile(this, "rw").use { it.setLength(540_672L) }
            }
            val x86UefiVm = VirtualMachineEntity(
                name = "QubeVM x86_64 UEFI",
                osFamily = "Linux",
                engineType = VirtualizationEngineType.QEMU,
                architecture = QemuCommandBuilder.ARCH_X86_64,
                cpuCores = 4,
                ramLimitMb = 2048,
                primaryImageUri = "/sdcard/my,disk.qcow2",
                primaryImageName = "my,disk.qcow2",
                primaryImageFormat = "QCOW2",
                primaryImageSizeBytes = 10_000_000_000L,
                bootloaderMode = "UEFI_QUBE_EDK2",
                cpuModel = "Skylake-Client",
                vgaCard = "virtio-gpu-pci",
                enable3dAcceleration = false,
                audioDevice = "ich9-intel-hda"
            )
            val x86Cmd = QemuCommandBuilder.buildCommand(
                vm = x86UefiVm,
                nativeLibraryDir = "/data/app/lib/arm64",
                kvmAccessible = false,
                primaryImagePath = "/sdcard/my,disk.qcow2",
                uefiBiosPath = x86Code.absolutePath,
                uefiVarsPath = x86Vars.absolutePath
            )
            assertTrue(x86Cmd.contains("-overcommit"))
            assertTrue(x86Cmd.contains("mem-lock=off"))
            assertTrue(x86Cmd.contains("if=pflash,format=raw,unit=0,readonly=on,file=${x86Code.absolutePath}"))
            assertTrue(x86Cmd.contains("if=pflash,format=raw,unit=1,file=${x86Vars.absolutePath}"))
            assertTrue(x86Cmd.any { it.contains("file=/sdcard/my,,disk.qcow2,format=qcow2") })
            assertTrue(x86Cmd.contains("-vga"))
            assertTrue(x86Cmd.contains("none"))
            assertTrue(x86Cmd.contains("ich9-intel-hda"))
            assertTrue(x86Cmd.any { it.startsWith("Skylake-Client") })
        } finally {
            tmpDir.deleteRecursively()
        }

        // 5. ARM64 cortex-a78ae + VIRTIO_MMIO_ARM64
        val armMmioVm = VirtualMachineEntity(
            name = "ARM64 MMIO",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "/sdcard/debian.qcow2",
            primaryImageName = "debian.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 8_000_000_000L,
            cpuModel = "cortex-a78ae",
            hidDeviceMode = "VIRTIO_MMIO_ARM64"
        )
        val armCmd = QemuCommandBuilder.buildCommand(
            vm = armMmioVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/debian.qcow2"
        )
        assertTrue(armCmd.any { it.startsWith("cortex-a78ae") })
        assertTrue(armCmd.contains("virtio-keyboard-device"))
        assertTrue(armCmd.contains("virtio-tablet-device"))

        // 6. Serial console ANSI escape stripper for ttyAMA0 prompt streams
        val rawAnsi = "\u001B[0;32m[  OK  ]\u001B[0m Reached target Multi-User System.\r\ndebian login: "
        assertEquals(
            "[  OK  ] Reached target Multi-User System.\r\ndebian login: ",
            com.ruralerides.snapvm.engine.QemuProcessManager.stripAnsiControlSequences(rawAnsi)
        )
    }

    @Test
    fun `ballistic pointer acceleration viewport mapping and windows 7 usb tablet work cleanly`() {
        // 1. Ballistic gain gives steady precision on micro-nudges and smooth acceleration on fast swipes
        val slowGain = com.ruralerides.snapvm.engine.PointerAcceleration.ballisticGain(0.10f)
        val mediumGain = com.ruralerides.snapvm.engine.PointerAcceleration.ballisticGain(0.80f)
        val fastGain = com.ruralerides.snapvm.engine.PointerAcceleration.ballisticGain(2.60f)
        assertEquals(0.85f, slowGain, 0.001f)
        assertTrue(mediumGain > slowGain && mediumGain < fastGain)
        assertTrue(fastGain > 2.0f)

        val accel = com.ruralerides.snapvm.engine.PointerAcceleration(1.4f)
        val (sx1, sy1) = accel.updateTrackpadDelta(
            dxPx = 0.4f,
            dyPx = 0.0f,
            density = 3.0f,
            fbWidth = 1280,
            fbHeight = 720,
            dtMs = 16L
        )
        val (sx2, sy2) = accel.updateTrackpadDelta(
            dxPx = 30f,
            dyPx = -15f,
            density = 3.0f,
            fbWidth = 1280,
            fbHeight = 720,
            dtMs = 8L
        )
        assertTrue(sx1 >= 0f && sy1 == 0f)
        assertTrue(sx2 > 15f && sy2 < -5f)

        // 2. FIT_ASPECT viewport mapping accounts for letterbox black bars accurately
        val (vxCenter, vyCenter) = com.ruralerides.snapvm.ui.screens.mapCanvasPointToFramebuffer(
            touchX = 1200f,
            touchY = 540f,
            canvasWidth = 2400f,
            canvasHeight = 1080f,
            fbWidth = 800,
            fbHeight = 600,
            scalingMode = com.ruralerides.snapvm.viewmodel.ResolutionScalingMode.FIT_ASPECT
        )
        assertTrue(vxCenter in 398..401)
        assertTrue(vyCenter in 298..301)

        // Touching inside left black letterbox bar clamps cleanly to edge (x = 0)
        val (vxLeftBar, vyMid) = com.ruralerides.snapvm.ui.screens.mapCanvasPointToFramebuffer(
            touchX = 100f,
            touchY = 540f,
            canvasWidth = 2400f,
            canvasHeight = 1080f,
            fbWidth = 800,
            fbHeight = 600,
            scalingMode = com.ruralerides.snapvm.viewmodel.ResolutionScalingMode.FIT_ASPECT
        )
        assertEquals(0, vxLeftBar)
        assertTrue(vyMid in 298..301)

        // 3. Legacy Windows 7 x86_64 VM routes xHCI -> piix3-usb-uhci so usb-tablet binds natively
        val win7Vm = VirtualMachineEntity(
            name = "Windows 7 Ultimate x64",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "/sdcard/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            usbController = "qemu-xhci",
            hidDeviceMode = "USB_TABLET_KBD"
        )
        val win7Cmd = QemuCommandBuilder.buildCommand(
            vm = win7Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/win7.qcow2"
        )
        assertTrue(win7Cmd.contains("piix3-usb-uhci,id=uhci"))
        assertTrue(win7Cmd.contains("usb-tablet,bus=uhci.0"))
        assertFalse(win7Cmd.contains("qemu-xhci,id=xhci"))
    }

    @Test
    fun `older os disk controllers support sata ahci nvme classic scsi and legacy ide`() {
        val baseVm = VirtualMachineEntity(
            name = "Legacy Windows VM",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 2,
            ramLimitMb = 1024,
            primaryImageUri = "/sdcard/legacy.qcow2",
            primaryImageName = "legacy.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 16_000_000_000L
        )

        // 1. SATA / AHCI attaches both HDD (ahci0.0) and installer ISO CD-ROM (ahci0.1) to ICH9 AHCI
        val ahciCmd = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(storageController = "ahci"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/legacy.qcow2",
            driverIsoPath = "/sdcard/win7.iso"
        )
        assertTrue(ahciCmd.contains("ich9-ahci,id=ahci0"))
        assertTrue(ahciCmd.contains("ide-hd,drive=drive0,bus=ahci0.0,bootindex=2"))
        assertTrue(ahciCmd.contains("ide-cd,drive=cdrom0,bus=ahci0.1,id=scsi_cdrom0,bootindex=1"))

        // 2. Classic LSI 53C895A SCSI for Windows 2000/XP/7/BSD
        val lsiCmd = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(storageController = "lsi-scsi"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/legacy.qcow2",
            driverIsoPath = "/sdcard/xp.iso"
        )
        assertTrue(lsiCmd.contains("lsi53c895a,id=lsi0"))
        assertTrue(lsiCmd.contains("scsi-hd,drive=drive0,bus=lsi0.0,bootindex=2"))
        assertTrue(lsiCmd.contains("scsi-cd,drive=cdrom0,bus=lsi0.0,id=scsi_cdrom0,bootindex=1"))

        // 3. MegaSAS and AMD PCscsi controllers
        val megaCmd = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(storageController = "megasas"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/legacy.qcow2"
        )
        assertTrue(megaCmd.contains("megasas,id=mega0"))
        assertTrue(megaCmd.contains("scsi-hd,drive=drive0,bus=mega0.0,bootindex=2"))

        val amdCmd = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(storageController = "am53c974"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/legacy.qcow2"
        )
        assertTrue(amdCmd.contains("am53c974,id=amdscsi0"))
        assertTrue(amdCmd.contains("scsi-hd,drive=drive0,bus=amdscsi0.0,bootindex=2"))

        // 4. Legacy IDE on x86_64 automatically selects i440FX (`pc`) instead of q35 so ide.0 bus exists
        val ideCmd = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(storageController = "ide"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/legacy.qcow2",
            driverIsoPath = "/sdcard/win98.iso"
        )
        assertTrue(ideCmd.any { it == "pc" || it.startsWith("pc,") })
        assertFalse(ideCmd.any { it == "q35" || it.startsWith("q35,") })
        assertTrue(ideCmd.contains("ide-hd,drive=drive0,bootindex=2"))
        assertTrue(ideCmd.contains("ide-cd,drive=cdrom0,id=scsi_cdrom0,bootindex=1"))

        // 5. NVMe & WIN7_CLASSIC_X64 preset check
        val nvmeCmd = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(storageController = "nvme"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/legacy.qcow2"
        )
        assertTrue(nvmeCmd.contains("nvme,serial=SNAPVMNVME01,id=nvme0"))
        assertTrue(nvmeCmd.contains("nvme-ns,drive=drive0,bus=nvme0,bootindex=2"))

        val win7Preset = QemuCommandBuilder.VM_PRESETS.first { it.id == "WIN7_CLASSIC_X64" }
        assertEquals("ahci", win7Preset.storageController)
        assertEquals("piix3-usb-uhci", win7Preset.usbController)

        // 6. Windows 7 Aero Glass 3D WDDM Accelerator preset & 128MB VRAM modes
        val aeroPreset = QemuCommandBuilder.VM_PRESETS.first { it.id == "WIN7_AERO_3D_X64" }
        assertEquals("vmware-svga", aeroPreset.vgaCard)
        assertEquals("AERO_WDDM_3D", aeroPreset.gpuAccelMode)
        assertTrue(aeroPreset.enable3dAcceleration)

        val aeroSvgaCmd = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(
                vgaCard = "vmware-svga",
                gpuAccelMode = "AERO_WDDM_3D",
                enable3dAcceleration = true,
                virglOpenGlEs = true,
                storageController = "megasas-gen2",
                usbController = "vt82c686b-usb-uhci",
                nicModel = "pcnet",
                audioDevice = "adlib",
                primaryImageFormat = "VHD"
            ),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/win7_aero.vhd"
        )
        assertTrue(aeroSvgaCmd.contains("-vga"))
        assertTrue(aeroSvgaCmd.contains("none"))
        assertTrue(aeroSvgaCmd.contains("vmware-svga,vgamem_mb=128"))
        assertTrue(aeroSvgaCmd.contains("megasas-gen2,id=mega0"))
        assertTrue(aeroSvgaCmd.contains("scsi-hd,drive=drive0,bus=mega0.0,bootindex=2"))
        assertTrue(aeroSvgaCmd.contains("vt82c686b-usb-uhci,id=uhci"))
        assertTrue(aeroSvgaCmd.contains("pcnet,netdev=net0"))
        assertTrue(aeroSvgaCmd.contains("adlib,audiodev=snd0"))
        assertTrue(aeroSvgaCmd.any { it.contains("file=/sdcard/win7_aero.vhd,format=vpc") })

        val aeroQxlVdiCmd = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(
                vgaCard = "qxl-vga",
                gpuAccelMode = "AERO_WDDM_3D",
                enable3dAcceleration = true,
                storageController = "sdhci-pci",
                usbController = "pci-ohci",
                nicModel = "tulip",
                audioDevice = "cs4231a",
                primaryImageFormat = "VDI"
            ),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/win7_vbox.vdi"
        )
        assertTrue(aeroQxlVdiCmd.contains("-vga"))
        assertTrue(aeroQxlVdiCmd.contains("none"))
        assertTrue(aeroQxlVdiCmd.contains("qxl-vga,vgamem_mb=64,ram_size_mb=128,vram_size_mb=128"))
        assertTrue(aeroQxlVdiCmd.contains("sdhci-pci,id=sdhci0"))
        assertTrue(aeroQxlVdiCmd.contains("sd-card,drive=drive0,bootindex=2"))
        assertTrue(aeroQxlVdiCmd.contains("pci-ohci,id=ohci"))
        assertTrue(aeroQxlVdiCmd.contains("tulip,netdev=net0"))
        assertTrue(aeroQxlVdiCmd.contains("cs4231a,audiodev=snd0"))
        assertTrue(aeroQxlVdiCmd.any { it.contains("file=/sdcard/win7_vbox.vdi,format=vdi") })

        // 7. VHD (.vhd/.vpc) and VDI (.vdi) format inference
        assertEquals("VHD", com.ruralerides.snapvm.engine.DiskImageParser.inferFormatFromExtension("win7.vhd"))
        assertEquals("VHD", com.ruralerides.snapvm.engine.DiskImageParser.inferFormatFromExtension("win7.vpc"))
        assertEquals("VDI", com.ruralerides.snapvm.engine.DiskImageParser.inferFormatFromExtension("ubuntu.vdi"))
    }

    @Test
    fun `verify iso9660 joliet driver packager intel hd graphics and per-vm driver catalog`() {
        // 1. Verify every driver package uses a live HTTPS URL
        val packages = com.ruralerides.snapvm.engine.VmDriverPackageId.entries
        assertTrue(packages.size >= 10)
        assertTrue(packages.all { it.primaryUrl.startsWith("https://") })
        assertTrue(packages.any { it.category == com.ruralerides.snapvm.engine.VmDriverCategory.INTEL_HD })
        assertTrue(packages.any { it.category == com.ruralerides.snapvm.engine.VmDriverCategory.GRAPHICS_AERO })

        // 2. Verify Intel HD Graphics (BIOS & UEFI) and Intel GVT-g 3D QEMU command lines
        assertTrue(QemuCommandBuilder.VGA_CARD_OPTIONS.any { it.first == "intel-hd-graphics" })
        assertTrue(QemuCommandBuilder.VGA_CARD_OPTIONS.any { it.first == "intel-gvt-vgpu" })

        val baseWin7Vm = VirtualMachineEntity(
            name = "Windows 7 Intel HD",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "/sdcard/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            bootloaderMode = "SEABIOS_LEGACY",
            vgaCard = "intel-hd-graphics",
            displayResolution = "1280x720"
        )
        val intelBiosCmd = QemuCommandBuilder.buildCommand(
            vm = baseWin7Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/win7.qcow2"
        )
        assertTrue(intelBiosCmd.contains("-vga"))
        assertTrue(intelBiosCmd.contains("none"))
        assertTrue(intelBiosCmd.any { it.startsWith("VGA,vgamem_mb=128") && it.contains("edid=on") })

        val intelUefiCmd = QemuCommandBuilder.buildCommand(
            vm = baseWin7Vm.copy(bootloaderMode = "UEFI_EDK2_DEFAULT"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/win7.qcow2"
        )
        assertTrue(intelUefiCmd.contains("-vga"))
        assertTrue(intelUefiCmd.contains("none"))
        assertTrue(intelUefiCmd.any { it.startsWith("bochs-display,edid=on") })

        val intelGvtCmd = QemuCommandBuilder.buildCommand(
            vm = baseWin7Vm.copy(vgaCard = "intel-gvt-vgpu", virglOpenGlEs = true),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/win7.qcow2"
        )
        assertTrue(intelGvtCmd.contains("-vga"))
        assertTrue(intelGvtCmd.contains("none"))
        assertTrue(intelGvtCmd.any { it.startsWith("virtio-vga-gl") || it.startsWith("qxl-vga") })

        // 3. Verify IsoImagePackager produces a spec-compliant ISO-9660 + Joliet CD-ROM image
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "snapvm_iso_test_${System.currentTimeMillis()}")
        tmpDir.mkdirs()
        try {
            val driverExe = File(tmpDir, "qxl-wddm-dod-0.21.exe").apply {
                writeBytes("MZ-SNAPVM-DRIVER-PAYLOAD-001".toByteArray(Charsets.US_ASCII))
            }
            val driverZip = File(tmpDir, "virtio-gpu-bundle.zip")
            java.util.zip.ZipOutputStream(driverZip.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("viogpudo.inf"))
                zos.write("[Version]\nSignature=\"\$WINDOWS NT\$\"\n".toByteArray(Charsets.US_ASCII))
                zos.closeEntry()
            }
            val mesa7z = File(tmpDir, "mesa3d-25.0-release-msvc.7z").apply {
                writeBytes("7z-MOCK-HEADER-PAYLOAD".toByteArray(Charsets.US_ASCII))
            }
            val sevenZrExe = File(tmpDir, "7zr.exe").apply {
                writeBytes("MZ-7ZR-STANDALONE-CONSOLE".toByteArray(Charsets.US_ASCII))
            }
            val outputIso = File(tmpDir, "vm_1_drivers.iso")
            val result = com.ruralerides.snapvm.engine.IsoImagePackager.packageFilesToIso(
                sourceFiles = listOf(driverExe, driverZip, mesa7z, sevenZrExe),
                outputIsoFile = outputIso,
                volumeLabel = "SNAPVM_DRV",
                readmeText = "SnapVM Test Drivers ISO",
                extractZipArchives = true
            )

            assertTrue(outputIso.exists())
            assertTrue(result.isoSizeBytes > 19L * 2048L)
            assertEquals(0L, result.isoSizeBytes % 2048L)
            assertTrue(result.includedFileCount >= 6)

            val bytes = outputIso.readBytes()
            // Sector 16: Primary Volume Descriptor (\x01CD001)
            assertEquals(1.toByte(), bytes[16 * 2048])
            assertEquals("CD001", String(bytes, 16 * 2048 + 1, 5, Charsets.US_ASCII))
            // Sector 17: Joliet Supplementary Volume Descriptor (\x02CD001)
            assertEquals(2.toByte(), bytes[17 * 2048])
            assertEquals("CD001", String(bytes, 17 * 2048 + 1, 5, Charsets.US_ASCII))
            // Sector 18: Volume Descriptor Set Terminator (\xFFCD001)
            assertEquals(0xFF.toByte(), bytes[18 * 2048])
            assertEquals("CD001", String(bytes, 18 * 2048 + 1, 5, Charsets.US_ASCII))

            // Verify real payloads, 7zr.exe auto-extraction (without launching 7zr.exe bare), and LDDM diagnostic
            val isoAscii = String(bytes, Charsets.ISO_8859_1)
            assertTrue(isoAscii.contains("MZ-SNAPVM-DRIVER-PAYLOAD-001"))
            assertTrue(isoAscii.contains("Signature=\"\$WINDOWS NT\$\""))
            assertTrue(isoAscii.contains("qxl-wddm-dod-0.21.exe"))
            assertTrue(isoAscii.contains("\"%~dp07zr.exe\" x \"%~dp0mesa3d-25.0-release-msvc.7z\""))
            assertTrue(isoAscii.contains("systemwidedeploy.cmd"))
            assertFalse(isoAscii.contains("start /wait \"\" \"%~dp07zr.exe\""))
            assertTrue(isoAscii.contains("ForceSoftwareD3D"))
            assertTrue(isoAscii.contains("findstr /i \"no LDDM\""))
            assertTrue(isoAscii.contains("SnapVM Test Drivers ISO"))
        } finally {
            tmpDir.deleteRecursively()
        }

        // 4. Verify AndroidHostDnsSync filters loopback/link-local DNS and writes valid resolv.conf
        val resolvConf = com.ruralerides.snapvm.engine.AndroidHostDnsSync.buildResolvConfContent(
            listOf("127.0.0.53", "169.254.1.1", "192.168.1.1", "8.8.8.8")
        )
        assertFalse(resolvConf.contains("127.0.0.53"))
        assertFalse(resolvConf.contains("169.254.1.1"))
        assertTrue(resolvConf.contains("nameserver 192.168.1.1"))
        assertTrue(resolvConf.contains("nameserver 8.8.8.8"))
        assertTrue(resolvConf.contains("nameserver 1.1.1.1"))
    }

    @Test
    fun `verify virgl3d venus gpu firmware profiles qmp clipboard macros qcow2 verifier and android 16 fgs manifest`() {
        // 1. VirGL 3D (x86_64 virtio-vga-gl + ARM64 virtio-gpu-gl-pci) always pass -vga none + -display egl-headless,gl=on
        val x86VirglVm = VirtualMachineEntity(
            name = "Linux VirGL 3D",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "/sdcard/linux.qcow2",
            primaryImageName = "linux.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 16_000_000_000L,
            vgaCard = "virtio-vga-gl",
            virglOpenGlEs = true,
            enable3dAcceleration = true,
            gpuAccelMode = "VIRGL_OPENGL_ES"
        )
        val x86VirglCmd = QemuCommandBuilder.buildCommand(
            vm = x86VirglVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/linux.qcow2"
        )
        assertTrue(x86VirglCmd.contains("-vga"))
        assertTrue(x86VirglCmd.contains("none"))
        assertTrue(x86VirglCmd.contains("-display"))
        assertTrue(x86VirglCmd.contains("egl-headless,gl=on"))
        assertTrue(x86VirglCmd.any { it.startsWith("virtio-vga-gl,") })

        // Vulkan Venus mode emits hostmem=2G,blob=true,venus=true + memory-backend-memfd
        val venusCmd = QemuCommandBuilder.buildCommand(
            vm = x86VirglVm.copy(gpuAccelMode = "VULKAN_VENUS"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/linux.qcow2"
        )
        assertTrue(venusCmd.contains("-vga"))
        assertTrue(venusCmd.contains("none"))
        assertTrue(venusCmd.contains("egl-headless,gl=on"))
        assertTrue(venusCmd.any { it.contains("hostmem=2G,blob=true,venus=true") })
        assertTrue(venusCmd.any { it.contains("memory-backend-memfd,id=mem0,size=2048M") })

        // 2. GPU picker labels and per-GPU firmware/driver mappings
        assertTrue(QemuCommandBuilder.GPU_ACCEL_MODES.any { it.second.contains("VirGL 3D (Linux Mesa + Win11 viogpu3d/Triton)") })
        assertTrue(QemuCommandBuilder.GPU_ACCEL_MODES.any { it.second.contains("2D High-Res (Win7/Win11 viogpudo)") })
        QemuCommandBuilder.VGA_CARD_OPTIONS.forEach { (cardId, _) ->
            val profile = QemuCommandBuilder.gpuFirmwareDriverProfile(cardId, "SEABIOS_LEGACY")
            assertTrue("Missing ROM for $cardId", profile.romFileName.isNotBlank())
            assertTrue("Missing driver label for $cardId", profile.driverStackLabel.isNotBlank())
        }

        // 3. VIRGL_RENDER_SERVER_PATH & LD_LIBRARY_PATH exported by NativeProcessEnvironment
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "snapvm_upgrade_test_${System.currentTimeMillis()}")
        tmpDir.mkdirs()
        try {
            val env = NativeProcessEnvironment.buildBaseEnvironment(
                nativeLibraryDir = "/data/app/lib/arm64",
                cacheDir = tmpDir,
                filesDir = tmpDir
            )
            assertEquals("/data/app/lib/arm64", env["LD_LIBRARY_PATH"])
            assertEquals("/data/app/lib/arm64/libvirgl_render_server.so", env["VIRGL_RENDER_SERVER_PATH"])

            // 4. QMP Type Clipboard ASCII -> QKeyCode mapping + all 5 Macros
            assertEquals(listOf("a"), com.ruralerides.snapvm.engine.QmpClient.charToQcodes('a'))
            assertEquals(listOf("shift", "a"), com.ruralerides.snapvm.engine.QmpClient.charToQcodes('A'))
            assertEquals(listOf("spc"), com.ruralerides.snapvm.engine.QmpClient.charToQcodes(' '))
            assertEquals(listOf("ret"), com.ruralerides.snapvm.engine.QmpClient.charToQcodes('\n'))
            assertEquals(listOf("shift", "2"), com.ruralerides.snapvm.engine.QmpClient.charToQcodes('@'))
            assertEquals(listOf("slash"), com.ruralerides.snapvm.engine.QmpClient.charToQcodes('/'))
            assertEquals(5, com.ruralerides.snapvm.engine.QmpClient.MacroCombo.entries.size)
            assertEquals(listOf("ctrl", "alt", "delete"), com.ruralerides.snapvm.engine.QmpClient.MacroCombo.CTRL_ALT_DEL.qcodes)
            assertEquals(listOf("shift", "f10"), com.ruralerides.snapvm.engine.QmpClient.MacroCombo.SHIFT_F10.qcodes)
            assertEquals(listOf("meta_l", "r"), com.ruralerides.snapvm.engine.QmpClient.MacroCombo.WIN_R.qcodes)
            assertEquals(listOf("alt", "tab"), com.ruralerides.snapvm.engine.QmpClient.MacroCombo.ALT_TAB.qcodes)
            assertEquals(listOf("alt", "f4"), com.ruralerides.snapvm.engine.QmpClient.MacroCombo.ALT_F4.qcodes)

            // 5. QCOW2 header verifier used by safe Compact QCOW2
            val validQcow2 = File(tmpDir, "valid.qcow2").apply {
                val buf = ByteArray(128)
                val bb = java.nio.ByteBuffer.wrap(buf).order(java.nio.ByteOrder.BIG_ENDIAN)
                bb.putInt(0, 0x514649FB)
                bb.putInt(4, 3)
                writeBytes(buf)
            }
            val invalidDisk = File(tmpDir, "bad.qcow2").apply { writeText("not a qcow2") }
            assertTrue(com.ruralerides.snapvm.engine.QemuDiskCreator.isValidQcow2Header(validQcow2))
            assertFalse(com.ruralerides.snapvm.engine.QemuDiskCreator.isQcow2DirtyFlagSet(validQcow2))
            assertFalse(com.ruralerides.snapvm.engine.QemuDiskCreator.isValidQcow2Header(invalidDisk))

            val dirtyQcow2 = File(tmpDir, "dirty.qcow2").apply {
                val buf = ByteArray(128)
                val bb = java.nio.ByteBuffer.wrap(buf).order(java.nio.ByteOrder.BIG_ENDIAN)
                bb.putInt(0, 0x514649FB)
                bb.putInt(4, 3)
                bb.putLong(72, 1L) // QCOW2_INCOMPAT_DIRTY_BIT
                writeBytes(buf)
            }
            assertTrue(com.ruralerides.snapvm.engine.QemuDiskCreator.isQcow2DirtyFlagSet(dirtyQcow2))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `verify full vs headless qemu capabilities audio duplex per-arch filters bootloaders profiles and snapvm zip`() {
        // 1. Parse QEMU -display help & -audiodev help outputs (Full X11 QEMU vs Headless QEMU)
        val fullDisplayHelp = """
            Available display backend types:
            none
            dbus
            egl-headless
            curses
            sdl
            gtk
            vnc
            spice-app
        """.trimIndent()
        val headlessDisplayHelp = """
            Available display backend types:
            none
            egl-headless
            vnc
            spice-app
        """.trimIndent()
        val fullDisplays = QemuCommandBuilder.parseQemuHelpListOutput(fullDisplayHelp)
        val headlessDisplays = QemuCommandBuilder.parseQemuHelpListOutput(headlessDisplayHelp)
        assertTrue("sdl" in fullDisplays && "vnc" in fullDisplays)
        assertFalse("sdl" in headlessDisplays)

        val fullCaps = com.ruralerides.snapvm.engine.QemuCapabilities(
            probeSucceeded = true,
            supportedDisplayBackends = fullDisplays,
            supportedAudioBackends = setOf("pa", "spice", "wav", "none")
        )
        val headlessCaps = com.ruralerides.snapvm.engine.QemuCapabilities(
            probeSucceeded = true,
            supportedDisplayBackends = headlessDisplays,
            supportedAudioBackends = setOf("spice", "wav", "none")
        )
        assertTrue(fullCaps.supportsNativeSdl)
        assertFalse(headlessCaps.supportsNativeSdl)
        assertTrue(QemuCommandBuilder.availableDisplayBackendOptions(true).any { it.first == QemuCommandBuilder.DISPLAY_SDL_NATIVE })
        assertFalse(QemuCommandBuilder.availableDisplayBackendOptions(false).any { it.first == QemuCommandBuilder.DISPLAY_SDL_NATIVE })

        // 2. SDL_NATIVE emits -display sdl,gl=on on full QEMU and falls back cleanly on headless QEMU
        val sdlVm = VirtualMachineEntity(
            name = "Linux SDL GL",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "/sdcard/linux.qcow2",
            primaryImageName = "linux.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 10_000_000_000L,
            displayBackend = QemuCommandBuilder.DISPLAY_SDL_NATIVE,
            vgaCard = "virtio-vga",
            virglOpenGlEs = true,
            enable3dAcceleration = true,
            audioDevice = "ich9-intel-hda",
            audioBackend = "pa"
        )
        val fullSdlCmd = QemuCommandBuilder.buildCommand(
            vm = sdlVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/linux.qcow2",
            qemuCapabilities = fullCaps
        )
        assertFalse("Android QEMU must never emit -display sdl,gl=on", fullSdlCmd.contains("sdl,gl=on"))
        assertTrue(fullSdlCmd.contains("-vnc"))
        assertTrue(fullSdlCmd.contains("pa,id=snd0"))
        assertTrue(fullSdlCmd.contains("ich9-intel-hda"))
        assertTrue(fullSdlCmd.contains("hda-duplex,audiodev=snd0"))

        val headlessFallbackCmd = QemuCommandBuilder.buildCommand(
            vm = sdlVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/linux.qcow2",
            qemuCapabilities = headlessCaps
        )
        assertFalse(headlessFallbackCmd.contains("sdl,gl=on"))
        assertTrue(headlessFallbackCmd.contains("-vnc"))

        // 3. SPICE audio wiring (-audiodev spice,id=snd0 + ich9-intel-hda + hda-duplex)
        val spiceAudioCmd = QemuCommandBuilder.buildCommand(
            vm = sdlVm.copy(displayBackend = QemuCommandBuilder.DISPLAY_SPICE, audioBackend = "spice"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/linux.qcow2",
            qemuCapabilities = fullCaps
        )
        assertTrue(spiceAudioCmd.contains("spice,id=snd0"))
        assertTrue(spiceAudioCmd.contains("ich9-intel-hda"))
        assertTrue(spiceAudioCmd.contains("hda-duplex,audiodev=snd0"))

        // 4. Per-architecture strict device filtering (never mix incompatible ARM64 / x86 devices)
        val armGpus = QemuCommandBuilder.vgaCardOptionsForArch(QemuCommandBuilder.ARCH_AARCH64).map { it.first }
        val x64Gpus = QemuCommandBuilder.vgaCardOptionsForArch(QemuCommandBuilder.ARCH_X86_64).map { it.first }
        assertTrue("ramfb" in armGpus && "virtio-gpu-pci" in armGpus)
        assertFalse("vmware-svga" in armGpus)
        assertFalse("cirrus-vga" in armGpus)
        assertFalse("ramfb" in x64Gpus)
        assertTrue("qxl-vga" in x64Gpus && "virtio-vga" in x64Gpus)

        val armCpus = QemuCommandBuilder.cpuModelOptionsForArch(QemuCommandBuilder.ARCH_AARCH64).map { it.first }
        val x64Cpus = QemuCommandBuilder.cpuModelOptionsForArch(QemuCommandBuilder.ARCH_X86_64).map { it.first }
        assertTrue("SNAPDRAGON_X2_ELITE" in armCpus)
        assertFalse("Skylake-Client" in armCpus)
        assertFalse("SNAPDRAGON_X2_ELITE" in x64Cpus)
        assertTrue("Skylake-Client" in x64Cpus)

        val armBoots = QemuCommandBuilder.bootloaderOptionsForArch(QemuCommandBuilder.ARCH_AARCH64).map { it.first }
        val x64Boots = QemuCommandBuilder.bootloaderOptionsForArch(QemuCommandBuilder.ARCH_X86_64).map { it.first }
        val i386Boots = QemuCommandBuilder.bootloaderOptionsForArch(QemuCommandBuilder.ARCH_I386).map { it.first }
        assertFalse("SEABIOS_LEGACY" in armBoots)
        assertTrue("UEFI_EDK2_NVRAM" in armBoots && "PXE_NETWORK_BOOT" in armBoots)
        assertTrue("LINUXBOOT_DMA" in x64Boots && "MULTIBOOT_DMA" in x64Boots && "PVH_DIRECT" in x64Boots)
        assertTrue("UEFI_I386_SECURE" in i386Boots)

        // PXE network boot prioritizes NIC ('n') in -boot order=ncd
        val pxeCmd = QemuCommandBuilder.buildCommand(
            vm = sdlVm.copy(bootloaderMode = "PXE_NETWORK_BOOT"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/linux.qcow2"
        )
        assertTrue(pxeCmd.any { it.startsWith("order=ncd") })

        // 5. One-Tap 3-Way Performance Profiles (Eco / Balanced / Max Turbo)
        val armVm = sdlVm.copy(architecture = QemuCommandBuilder.ARCH_AARCH64, cpuExtraFlags = "pmu=off")
        val ecoVm = com.ruralerides.snapvm.viewmodel.VmPerformanceTier.applyToVm(armVm, com.ruralerides.snapvm.viewmodel.VmPerformanceTier.ECO)
        assertEquals(2, ecoVm.cpuCores)
        assertEquals(128, ecoVm.tcgTbSizeMb)
        assertEquals(com.ruralerides.snapvm.viewmodel.VmPerformanceTier.ECO, com.ruralerides.snapvm.viewmodel.VmPerformanceTier.fromVm(ecoVm))

        val balancedVm = com.ruralerides.snapvm.viewmodel.VmPerformanceTier.applyToVm(armVm, com.ruralerides.snapvm.viewmodel.VmPerformanceTier.BALANCED)
        assertEquals(4, balancedVm.cpuCores)
        assertEquals(256, balancedVm.tcgTbSizeMb)
        assertEquals(com.ruralerides.snapvm.viewmodel.VmPerformanceTier.BALANCED, com.ruralerides.snapvm.viewmodel.VmPerformanceTier.fromVm(balancedVm))

        val turboVm = com.ruralerides.snapvm.viewmodel.VmPerformanceTier.applyToVm(armVm, com.ruralerides.snapvm.viewmodel.VmPerformanceTier.MAX_TURBO)
        assertEquals(6, turboVm.cpuCores)
        assertEquals(1024, turboVm.tcgTbSizeMb)
        assertTrue(turboVm.cpuExtraFlags.contains("pmu=off"))
        assertEquals(com.ruralerides.snapvm.viewmodel.VmPerformanceTier.MAX_TURBO, com.ruralerides.snapvm.viewmodel.VmPerformanceTier.fromVm(turboVm))

        // 6. .snapvm package filename sanitization (full JSON + vars.fd ZIP round-trip tested in ExampleRobolectricTest)
        assertEquals(
            "Linux_SDL_GL.snapvm",
            com.ruralerides.snapvm.engine.SnapVmPackageManager.sanitizeExportFileName("Linux SDL/GL?!")
        )

        // 7. OVMF UEFI [=3h ANSI stripping and automatic Windows "Press any key to boot from CD or DVD" prompt detection
        val cleanedOvmf = com.ruralerides.snapvm.engine.QemuProcessManager.stripAnsiControlSequences(
            "\u001B[2J\u001B[=3hPress any key to boot from CD or DVD......"
        )
        assertEquals("Press any key to boot from CD or DVD......", cleanedOvmf)
        assertTrue(com.ruralerides.snapvm.engine.QemuProcessManager.isUefiCdBootPrompt(cleanedOvmf))
        assertFalse(com.ruralerides.snapvm.engine.QemuProcessManager.isUefiCdBootPrompt("BdsDxe: failed to load Boot0002"))
    }

    @Test
    fun `verify expanded gpus cpus nics storage sound presets drivers 144hz and boot health advisor`() {
        // 1. Expanded per-arch hardware matrices
        val armGpus = QemuCommandBuilder.vgaCardOptionsForArch(QemuCommandBuilder.ARCH_AARCH64).map { it.first }
        val x64Gpus = QemuCommandBuilder.vgaCardOptionsForArch(QemuCommandBuilder.ARCH_X86_64).map { it.first }
        val i386Gpus = QemuCommandBuilder.vgaCardOptionsForArch(QemuCommandBuilder.ARCH_I386).map { it.first }
        assertTrue("virtio-gpu-gl-venus" in armGpus)
        assertTrue("virtio-gpu-rutabaga" in armGpus)
        assertTrue("virtio-vga-venus" in x64Gpus)
        assertTrue("qxl" in x64Gpus)
        assertTrue("ati-rage128" in i386Gpus)

        val armCpus = QemuCommandBuilder.cpuModelOptionsForArch(QemuCommandBuilder.ARCH_AARCH64).map { it.first }
        val x64Cpus = QemuCommandBuilder.cpuModelOptionsForArch(QemuCommandBuilder.ARCH_X86_64).map { it.first }
        val i386Cpus = QemuCommandBuilder.cpuModelOptionsForArch(QemuCommandBuilder.ARCH_I386).map { it.first }
        assertTrue("SNAPDRAGON_8_GEN3" in armCpus && "SNAPDRAGON_8_ELITE_GEN2" in armCpus && "AMPERE_ALTRA" in armCpus)
        assertTrue("EPYC-Genoa" in x64Cpus && "GraniteRapids" in x64Cpus)
        assertTrue("pentium3" in i386Cpus)

        val x64Nics = QemuCommandBuilder.nicModelOptionsForArch(QemuCommandBuilder.ARCH_X86_64).map { it.first }
        val armNics = QemuCommandBuilder.nicModelOptionsForArch(QemuCommandBuilder.ARCH_AARCH64).map { it.first }
        assertTrue("i82550" in x64Nics)
        assertTrue("sungem" in armNics)

        val x64Storage = QemuCommandBuilder.storageControllerOptionsForArch(QemuCommandBuilder.ARCH_X86_64).map { it.first }
        assertTrue("pvscsi" in x64Storage && "lsi53c810" in x64Storage)

        val x64Sound = QemuCommandBuilder.soundCardOptionsForArch(QemuCommandBuilder.ARCH_X86_64).map { it.first }
        assertTrue("gus" in x64Sound && "hda-micro" in x64Sound)

        // 2. Expanded presets, drivers & pre-made VMs
        val presetIds = QemuCommandBuilder.VM_PRESETS.map { it.id }
        assertTrue(presetIds.containsAll(listOf(
            "WIN11_X64_GAMING_VENUS",
            "ALMALINUX_9_ARM64_WORKSTATION",
            "FREEBSD_14_DESKTOP",
            "DOS_WIN98_GUS_RETRO",
            "ULTRA_REFRESH_144HZ_MEDIA"
        )))

        val driverIds = com.ruralerides.snapvm.engine.VmDriverPackageId.entries
        assertTrue(driverIds.containsAll(listOf(
            com.ruralerides.snapvm.engine.VmDriverPackageId.DXVK_DIRECTX_VULKAN,
            com.ruralerides.snapvm.engine.VmDriverPackageId.WINFSP_VIRTIOFS_WIN,
            com.ruralerides.snapvm.engine.VmDriverPackageId.VIGEMBUS_GAMEPAD_WIN,
            com.ruralerides.snapvm.engine.VmDriverPackageId.VIRTUAL_DISPLAY_120HZ_HDR
        )))

        val assetIds = VmAssetId.entries
        assertTrue(assetIds.containsAll(listOf(
            VmAssetId.LINUX_MINT_XFCE_X64_ISO,
            VmAssetId.XUBUNTU_2404_X64_ISO,
            VmAssetId.LUBUNTU_2404_X64_ISO,
            VmAssetId.FREEBSD_14_X64_ISO,
            VmAssetId.ALMALINUX_9_ARM64_QCOW2,
            VmAssetId.ROCKY_9_ARM64_QCOW2,
            VmAssetId.FREEBSD_14_ARM64_QCOW2,
            VmAssetId.GPARTED_LIVE_X64_ISO
        )))

        // 3. 144 Hz refresh rate & Max Turbo alignment
        assertEquals(144, com.ruralerides.snapvm.viewmodel.VmPerformanceTier.MAX_TURBO.targetFps)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val vnc = com.ruralerides.snapvm.engine.VncClient(scope)
        vnc.setTargetFps(144)
        assertEquals(144, vnc.targetFps.value)
        assertEquals(30, vnc.cycleTargetFps())
        assertEquals(60, vnc.cycleTargetFps())
        assertEquals(90, vnc.cycleTargetFps())
        assertEquals(120, vnc.cycleTargetFps())
        assertEquals(144, vnc.cycleTargetFps())

        // 4. QmpClient set_link JSON builder
        assertEquals(
            """{"execute":"set_link","arguments":{"name":"net0","up":false}}""",
            com.ruralerides.snapvm.engine.QmpClient.buildSetLinkJson("net0", up = false)
        )

        // 5. VmBootHealthAdvisor audit + 1-tap auto-optimize
        val brokenVm = VirtualMachineEntity(
            name = "Misconfigured ARM64",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 12288,
            primaryImageUri = "/sdcard/win11.qcow2",
            primaryImageName = "win11.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 1024L,
            vgaCard = "vmware-svga",
            cpuModel = "Skylake-Client",
            ioThreadEnabled = false,
            diskCacheMode = "writethrough",
            virtioRngEnabled = false
        )
        val host = com.ruralerides.snapvm.engine.HostSystemSpecs(
            socLabel = "Qualcomm Snapdragon 8 Gen 3",
            supportedAbis = listOf("arm64-v8a"),
            cpuCoreCount = 8,
            totalRamMb = 8192,
            availableRamMb = 4096,
            hostNetworkConnected = true,
            hostNetworkTransport = "Wi-Fi",
            hostRxBytes = 0L,
            hostTxBytes = 0L
        )
        val report = com.ruralerides.snapvm.engine.VmBootHealthAdvisor.auditVm(brokenVm, host)
        assertTrue(report.canAutoOptimize)
        assertFalse(report.hasBlockingIssue)
        assertTrue(report.score < 85)

        val fixed = com.ruralerides.snapvm.engine.VmBootHealthAdvisor.applyAutoOptimize(brokenVm, host)
        assertTrue(fixed.ramLimitMb <= com.ruralerides.snapvm.engine.VmBootHealthAdvisor.computeSafeRamCapMb(8192))
        assertTrue(fixed.ioThreadEnabled)
        assertTrue(fixed.virtioRngEnabled)
        assertTrue(fixed.vgaCard in armGpus)
        assertTrue(fixed.cpuModel in armCpus || fixed.cpuModel == "AUTO_FAST")
    }

    private fun buildSyntheticIsoImage(
        volumeId: String,
        publisherId: String = "",
        rootDirs: List<String> = emptyList(),
        rootFiles: List<String> = emptyList(),
        efiBootFiles: List<String> = emptyList(),
        dotDiskInfo: String? = null
    ): ByteArray {
        val sectorSize = 2048
        var nextLba = 20
        val rootDirLba = 18

        // Allocate LBAs for subdirectories and optional /.disk/info payload
        val efiDirLba = if (efiBootFiles.isNotEmpty()) nextLba++ else -1
        val bootDirLba = if (efiBootFiles.isNotEmpty()) nextLba++ else -1
        val dotDiskDirLba = if (dotDiskInfo != null) nextLba++ else -1
        val dotDiskInfoFileLba = if (dotDiskInfo != null) nextLba++ else -1
        val totalSectors = (nextLba + 2).coerceAtLeast(24)
        val image = ByteArray(totalSectors * sectorSize)

        fun writeLe32Be32(buf: ByteArray, offset: Int, value: Int) {
            java.nio.ByteBuffer.wrap(buf, offset, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(value)
            java.nio.ByteBuffer.wrap(buf, offset + 4, 4).order(java.nio.ByteOrder.BIG_ENDIAN).putInt(value)
        }

        fun writeDirRecord(
            buf: ByteArray,
            sectorOffset: Int,
            name: String,
            extentLba: Int,
            dataLen: Int,
            isDir: Boolean
        ): Int {
            val nameBytes = name.toByteArray(Charsets.US_ASCII)
            val pad = if (nameBytes.size % 2 == 0) 1 else 0
            val recLen = 33 + nameBytes.size + pad
            buf[sectorOffset] = recLen.toByte()
            writeLe32Be32(buf, sectorOffset + 2, extentLba)
            writeLe32Be32(buf, sectorOffset + 10, dataLen)
            buf[sectorOffset + 25] = if (isDir) 0x02.toByte() else 0x00.toByte()
            buf[sectorOffset + 32] = nameBytes.size.toByte()
            System.arraycopy(nameBytes, 0, buf, sectorOffset + 33, nameBytes.size)
            return recLen
        }

        // Sector 16: Primary Volume Descriptor (\x01CD001\x01)
        val pvdOff = 16 * sectorSize
        image[pvdOff] = 1
        System.arraycopy("CD001".toByteArray(Charsets.US_ASCII), 0, image, pvdOff + 1, 5)
        image[pvdOff + 6] = 1
        val volPadded = volumeId.padEnd(32, ' ').take(32).toByteArray(Charsets.US_ASCII)
        System.arraycopy(volPadded, 0, image, pvdOff + 40, 32)
        if (publisherId.isNotBlank()) {
            val pubPadded = publisherId.padEnd(128, ' ').take(128).toByteArray(Charsets.US_ASCII)
            System.arraycopy(pubPadded, 0, image, pvdOff + 318, 128)
        }
        // Root Directory Record at PVD + 156
        image[pvdOff + 156] = 34
        writeLe32Be32(image, pvdOff + 156 + 2, rootDirLba)
        writeLe32Be32(image, pvdOff + 156 + 10, sectorSize)
        image[pvdOff + 156 + 25] = 0x02

        // Sector 17: Volume Descriptor Set Terminator (\xFFCD001\x01)
        val termOff = 17 * sectorSize
        image[termOff] = 0xFF.toByte()
        System.arraycopy("CD001".toByteArray(Charsets.US_ASCII), 0, image, termOff + 1, 5)
        image[termOff + 6] = 1

        // Sector 18: Root Directory entries
        var rPos = rootDirLba * sectorSize
        rootDirs.forEach { dirName ->
            rPos += writeDirRecord(image, rPos, dirName, 21, sectorSize, isDir = true)
        }
        rootFiles.forEach { fileName ->
            rPos += writeDirRecord(image, rPos, "$fileName;1", 21, 16, isDir = false)
        }
        if (efiDirLba >= 0) {
            rPos += writeDirRecord(image, rPos, "EFI", efiDirLba, sectorSize, isDir = true)
            var ePos = efiDirLba * sectorSize
            ePos += writeDirRecord(image, ePos, "BOOT", bootDirLba, sectorSize, isDir = true)
            var bPos = bootDirLba * sectorSize
            efiBootFiles.forEach { bootFile ->
                bPos += writeDirRecord(image, bPos, "$bootFile;1", 21, 64, isDir = false)
            }
        }
        if (dotDiskDirLba >= 0 && dotDiskInfo != null) {
            rPos += writeDirRecord(image, rPos, ".DISK", dotDiskDirLba, sectorSize, isDir = true)
            val infoBytes = dotDiskInfo.toByteArray(Charsets.UTF_8)
            var dPos = dotDiskDirLba * sectorSize
            writeDirRecord(image, dPos, "INFO;1", dotDiskInfoFileLba, infoBytes.size, isDir = false)
            System.arraycopy(infoBytes, 0, image, dotDiskInfoFileLba * sectorSize, infoBytes.size.coerceAtMost(sectorSize))
        }

        return image
    }

    @Test
    fun `iso os detector identifies windows xp x64 xp x86 win11 arm64 ubuntu and protects driver isos`() {
        // 1. Windows XP Professional x64 Edition (opaque filename, identified strictly via ISO-9660 /AMD64 + /I386 + /WIN51AP)
        val xpX64Bytes = buildSyntheticIsoImage(
            volumeId = "ARMPXVOL_EN",
            publisherId = "MICROSOFT CORPORATION",
            rootDirs = listOf("AMD64", "I386"),
            rootFiles = listOf("WIN51", "WIN51AP", "SETUP.EXE")
        )
        val xpX64Detected = com.ruralerides.snapvm.engine.IsoOsDetector.inspectBytes("opaque_installer.iso", xpX64Bytes)
        assertEquals("WINXP_X64", xpX64Detected.osId)
        assertEquals("Windows", xpX64Detected.osFamily)
        assertEquals(QemuCommandBuilder.ARCH_X86_64, xpX64Detected.architecture)
        assertEquals("SEABIOS_LEGACY", xpX64Detected.bootloaderMode)
        assertEquals("ide", xpX64Detected.storageController)
        assertEquals("core2duo", xpX64Detected.cpuModel)
        assertEquals("vmvga-aero-dxvk", xpX64Detected.vgaCard)
        assertEquals("rtl8139", xpX64Detected.nicModel)
        assertEquals("AC97", xpX64Detected.audioDevice)
        assertEquals("piix3-usb-uhci", xpX64Detected.usbController)
        assertFalse(xpX64Detected.hyperVEnlightenments)
        assertFalse(xpX64Detected.isDriverOrUtilityIso)

        val baseVm = VirtualMachineEntity(
            name = "Generic VM",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "/sdcard/xp_x64.qcow2",
            primaryImageName = "xp_x64.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 24_000_000_000L,
            driverIsoUri = "content://xp_x64.iso",
            driverIsoName = "opaque_installer.iso"
        )
        val configuredXpX64Vm = xpX64Detected.applyToVm(baseVm, maxHostCores = 8, safeMaxRamMb = 4096)
            .copy(name = xpX64Detected.recommendedVmName)
        val xpX64Cmd = QemuCommandBuilder.buildCommand(
            vm = configuredXpX64Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/xp_x64.qcow2",
            driverIsoPath = "/sdcard/xp_x64.iso",
            uefiBiosPath = "/data/files/qemu-share/bios-256k.bin"
        )
        assertTrue(
            xpX64Cmd[0].endsWith("libqemu-system-x86_64-vmvga.so") ||
                xpX64Cmd[0].endsWith("libqemu-system-x86_64.so")
        )
        assertTrue(xpX64Cmd.any { it == "pc" || it.startsWith("pc,") })
        assertTrue(xpX64Cmd.contains("core2duo"))
        assertTrue(xpX64Cmd.contains("ide-hd,drive=drive0,bootindex=2"))
        assertTrue(xpX64Cmd.contains("ide-cd,drive=cdrom0,id=scsi_cdrom0,bootindex=1"))
        assertTrue(xpX64Cmd.contains("rtl8139,netdev=net0,romfile="))
        assertTrue(xpX64Cmd.contains("AC97,audiodev=snd0"))
        assertTrue(xpX64Cmd.contains("piix3-usb-uhci,id=uhci"))
        assertFalse(xpX64Cmd.any { it.contains("hv-time") })

        // Verify WINXP_X64_EDITION preset exists and VmBootHealthAdvisor auto-fixes broken XP x64 config
        assertTrue(QemuCommandBuilder.VM_PRESETS.any { it.id == "WINXP_X64_EDITION" })
        val brokenXpX64 = configuredXpX64Vm.copy(
            bootloaderMode = "UEFI_EDK2",
            storageController = "nvme",
            usbController = "qemu-xhci",
            hyperVEnlightenments = true
        )
        val host = com.ruralerides.snapvm.engine.HostSystemSpecs(
            socLabel = "Snapdragon 8 Gen 3",
            supportedAbis = listOf("arm64-v8a"),
            cpuCoreCount = 8,
            totalRamMb = 8192,
            availableRamMb = 4096,
            hostNetworkConnected = true,
            hostNetworkTransport = "Wi-Fi",
            hostRxBytes = 0L,
            hostTxBytes = 0L
        )
        val xpAudit = com.ruralerides.snapvm.engine.VmBootHealthAdvisor.auditVm(brokenXpX64, host)
        assertTrue(xpAudit.canAutoOptimize)
        val xpFixed = com.ruralerides.snapvm.engine.VmBootHealthAdvisor.applyAutoOptimize(brokenXpX64, host)
        assertEquals("SEABIOS_LEGACY", xpFixed.bootloaderMode)
        assertEquals("ide", xpFixed.storageController)
        assertEquals("piix3-usb-uhci", xpFixed.usbController)
        assertFalse(xpFixed.hyperVEnlightenments)

        // 2. Windows XP 32-bit (/I386 + /WIN51IP without /AMD64)
        val xpX86Bytes = buildSyntheticIsoImage(
            volumeId = "GRTMPVOL_EN",
            publisherId = "MICROSOFT CORPORATION",
            rootDirs = listOf("I386"),
            rootFiles = listOf("WIN51", "WIN51IP")
        )
        val xpX86Detected = com.ruralerides.snapvm.engine.IsoOsDetector.inspectBytes("disc.iso", xpX86Bytes)
        assertEquals("WINXP_X86", xpX86Detected.osId)
        assertEquals(QemuCommandBuilder.ARCH_I386, xpX86Detected.architecture)
        assertEquals("ide", xpX86Detected.storageController)

        // 3. Windows 11 ARM64 (/SOURCES + /EFI/BOOT/BOOTAA64.EFI)
        val win11ArmBytes = buildSyntheticIsoImage(
            volumeId = "CCCOMA_A64FRE_EN-US_DV9",
            publisherId = "MICROSOFT CORPORATION",
            rootDirs = listOf("SOURCES"),
            efiBootFiles = listOf("BOOTAA64.EFI")
        )
        val win11ArmDetected = com.ruralerides.snapvm.engine.IsoOsDetector.inspectBytes("windows_installer.iso", win11ArmBytes)
        assertEquals("WIN11_ARM64", win11ArmDetected.osId)
        assertEquals(QemuCommandBuilder.ARCH_AARCH64, win11ArmDetected.architecture)
        assertEquals("nvme", win11ArmDetected.storageController)
        assertEquals("ramfb", win11ArmDetected.vgaCard)
        assertEquals("SNAPDRAGON_X2_ELITE", win11ArmDetected.cpuModel)

        // 4. Ubuntu ARM64 (/.disk/info + /EFI/BOOT/BOOTAA64.EFI)
        val ubuntuArmBytes = buildSyntheticIsoImage(
            volumeId = "UBUNTU 24_04 LTS ARM64",
            efiBootFiles = listOf("BOOTAA64.EFI"),
            dotDiskInfo = "Ubuntu 24.04.1 LTS \"Noble Numbat\" - Release arm64 (20240827)"
        )
        val ubuntuDetected = com.ruralerides.snapvm.engine.IsoOsDetector.inspectBytes("linux.iso", ubuntuArmBytes)
        assertEquals("Linux", ubuntuDetected.osFamily)
        assertEquals(QemuCommandBuilder.ARCH_AARCH64, ubuntuDetected.architecture)
        assertEquals("virtio-blk", ubuntuDetected.storageController)
        assertEquals("virtio-gpu-pci", ubuntuDetected.vgaCard)

        // 5. Driver ISO guard (virtio-win.iso must NOT overwrite guest VM hardware)
        val virtioIsoDetected = com.ruralerides.snapvm.engine.IsoOsDetector.inspectBytes("virtio-win-0.1.262.iso", ByteArray(0))
        assertTrue(virtioIsoDetected.isDriverOrUtilityIso)
        assertEquals(configuredXpX64Vm, virtioIsoDetected.applyToVm(configuredXpX64Vm, 8, 4096))
    }

    @Test
    fun `verify true os theme presets tokens and color schemes`() {
        assertEquals(8, OsVisualTheme.trueOsPresets.size)
        assertEquals(OsVisualTheme.SNAPVM_CYBER, OsVisualTheme.fromId("UNKNOWN_ID"))

        val studio = com.ruralerides.snapvm.ui.theme.themeTokensFor(OsVisualTheme.SNAPVM_CYBER)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF0A0F14), studio.backgroundColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF00B4D8), studio.primaryAccent)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF10B981), studio.secondaryAccent)
        assertFalse(studio.isLightSurface)

        val win95 = com.ruralerides.snapvm.ui.theme.themeTokensFor(OsVisualTheme.WINDOWS_95_CLASSIC)
        assertEquals(0, win95.cardTopCornerRadius.value.toInt())
        assertEquals(0, win95.cardBottomCornerRadius.value.toInt())
        assertTrue(win95.hasWin95Bevel)
        assertTrue(win95.isLightSurface)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFC0C0C0), win95.surfaceColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF000080), win95.headerSolidColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF000000), win95.textPrimary)

        val xpLuna = com.ruralerides.snapvm.ui.theme.themeTokensFor(OsVisualTheme.WINDOWS_XP_LUNA)
        assertEquals(6, xpLuna.cardTopCornerRadius.value.toInt())
        assertEquals(0, xpLuna.cardBottomCornerRadius.value.toInt())
        assertTrue(xpLuna.isLightSurface)
        assertTrue(xpLuna.headerGradientColors.contains(androidx.compose.ui.graphics.Color(0xFF245EDC)))
        assertEquals(androidx.compose.ui.graphics.Color(0xFFECE9D8), xpLuna.cardContainerColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF3C9E3C), xpLuna.primaryActionContainer)

        val win7Aero = com.ruralerides.snapvm.ui.theme.themeTokensFor(OsVisualTheme.WINDOWS_7_AERO)
        assertEquals(8, win7Aero.cardTopCornerRadius.value.toInt())
        assertTrue(win7Aero.isAeroGlass)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF38BDF8), win7Aero.primaryAccent)
        assertTrue(win7Aero.specularInnerBorderColor.alpha > 0.1f)

        val win81Amber = com.ruralerides.snapvm.ui.theme.themeTokensFor(OsVisualTheme.WINDOWS_81_METRO)
        assertEquals(0, win81Amber.cardTopCornerRadius.value.toInt())
        assertTrue(win81Amber.isLightSurface)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFDFAC4C), win81Amber.headerSolidColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFFFFFFF), win81Amber.cardContainerColor)

        val win11Mica = com.ruralerides.snapvm.ui.theme.themeTokensFor(OsVisualTheme.WINDOWS_11_FLUENT)
        assertEquals(8, win11Mica.cardTopCornerRadius.value.toInt())
        assertEquals(androidx.compose.ui.graphics.Color(0xFF202020), win11Mica.backgroundColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF2C2C2C), win11Mica.cardContainerColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF60CDFF), win11Mica.primaryAccent)

        val macDark = com.ruralerides.snapvm.ui.theme.themeTokensFor(OsVisualTheme.MACOS_AQUA)
        assertEquals(10, macDark.cardTopCornerRadius.value.toInt())
        assertEquals(androidx.compose.ui.graphics.Color(0xFF1E1E1E), macDark.surfaceColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF0A84FF), macDark.primaryActionContainer)
        assertTrue(macDark.hasTrafficLights)

        OsVisualTheme.entries.forEach { preset ->
            val scheme = com.ruralerides.snapvm.ui.theme.colorSchemeForOsTheme(preset)
            val tokens = com.ruralerides.snapvm.ui.theme.themeTokensFor(preset)
            assertEquals(tokens.theme, preset)
            assertEquals(tokens.backgroundColor, scheme.background)
            assertEquals(tokens.textPrimary, scheme.onSurface)
            assertTrue(tokens.chipSelectedContainerColor.alpha > 0.5f)
            assertTrue(tokens.tonalActionContainer.alpha > 0.5f)
            assertTrue(tokens.switchCheckedTrackColor.alpha > 0.5f)
        }

        // Verify macOS Dark uses cool Apple Blue tonal/chip colors with zero emerald/green leakage
        val macScheme = com.ruralerides.snapvm.ui.theme.colorSchemeForOsTheme(OsVisualTheme.MACOS_AQUA)
        val macTokens = com.ruralerides.snapvm.ui.theme.themeTokensFor(OsVisualTheme.MACOS_AQUA)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF103E6C), macScheme.secondaryContainer)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF0A84FF), macTokens.chipSelectedContainerColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF0A84FF), macTokens.switchCheckedTrackColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF1D3554), macTokens.tonalActionContainer)
    }

    @Test
    fun `verify global speed overrides boost modern vms while protecting windows xp safety`() {
        val hostSpecs = com.ruralerides.snapvm.engine.HostSystemSpecs(
            socLabel = "Snapdragon 8 Elite Test",
            supportedAbis = listOf("arm64-v8a"),
            cpuCoreCount = 8,
            totalRamMb = 12288,
            availableRamMb = 8192,
            hostNetworkConnected = true,
            hostNetworkTransport = "Wi-Fi",
            hostRxBytes = 0L,
            hostTxBytes = 0L
        )

        val modernArm64Vm = VirtualMachineEntity(
            name = "Windows 11 ARM64",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 2,
            ramLimitMb = 4096,
            primaryImageUri = "content://win11_arm64.qcow2",
            primaryImageName = "win11_arm64.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 64_000_000_000L,
            performancePreset = "ECO",
            tcgTbSizeMb = 128,
            diskCacheMode = "writethrough",
            diskAioMode = "native",
            ioThreadEnabled = false,
            pinPerformanceCores = false,
            fastTrimDiscard = false,
            ramPreallocEnabled = false
        )

        val boostedModern = com.ruralerides.snapvm.viewmodel.VmManagerViewModel.applyGlobalSpeedOverrides(
            vm = modernArm64Vm,
            profileId = "TURBO_MAX",
            tbSizeMb = 1024,
            diskCacheMode = "unsafe",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            pinPerformanceCores = true,
            fastTrimDiscard = true,
            ramPreallocEnabled = true,
            hostSpecs = hostSpecs,
            kvmAccessible = true
        )
        assertEquals("TURBO_MAX", boostedModern.performancePreset)
        assertEquals(8, boostedModern.cpuCores)
        assertEquals(1024, boostedModern.tcgTbSizeMb)
        assertEquals("unsafe", boostedModern.diskCacheMode)
        assertEquals("threads", boostedModern.diskAioMode)
        assertTrue(boostedModern.ioThreadEnabled)
        assertTrue(boostedModern.pinPerformanceCores)
        assertTrue(boostedModern.fastTrimDiscard)
        assertTrue(boostedModern.ramPreallocEnabled)
        assertTrue(boostedModern.nativeSpeedMode)
        assertTrue(boostedModern.cpuExtraFlags.contains("pmu=off"))

        val xpX64Vm = VirtualMachineEntity(
            name = "Windows XP Professional x64",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 2,
            ramLimitMb = 2048,
            primaryImageUri = "content://winxp_x64.qcow2",
            primaryImageName = "winxp_x64.iso",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 20_000_000_000L,
            ioThreadEnabled = false,
            hyperVEnlightenments = false
        )
        val boostedXp = com.ruralerides.snapvm.viewmodel.VmManagerViewModel.applyGlobalSpeedOverrides(
            vm = xpX64Vm,
            profileId = "TURBO_MAX",
            tbSizeMb = 1024,
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            ioThreadEnabled = true,
            pinPerformanceCores = true,
            fastTrimDiscard = true,
            ramPreallocEnabled = false,
            hostSpecs = hostSpecs,
            kvmAccessible = false
        )
        assertEquals("TURBO_MAX", boostedXp.performancePreset)
        assertEquals(1024, boostedXp.tcgTbSizeMb)
        assertFalse(boostedXp.ioThreadEnabled)
        assertFalse(boostedXp.hyperVEnlightenments)
        assertTrue(boostedXp.noHpetOnX86)
    }

    @Test
    fun `verify host cpu memory benchmark and vm service port scanner`() {
        val hostSpecs = com.ruralerides.snapvm.engine.HostSystemSpecs(
            socLabel = "Test Host",
            supportedAbis = listOf("arm64-v8a"),
            cpuCoreCount = 8,
            totalRamMb = 8192,
            availableRamMb = 4096,
            hostNetworkConnected = true,
            hostNetworkTransport = "Wi-Fi",
            hostRxBytes = 0L,
            hostTxBytes = 0L
        )
        val bench = com.ruralerides.snapvm.engine.SystemToolsRunner.runHostCpuAndMemoryBenchmark(hostSpecs)
        assertTrue(bench.durationMs >= 1L)
        assertTrue(bench.cpuScoreMops > 0.0 && bench.cpuScoreMops.isFinite())
        assertTrue(bench.memoryBandwidthMbPerSec > 0.0 && bench.memoryBandwidthMbPerSec.isFinite())
        assertTrue(bench.threadsUsed >= 1)
        assertTrue(bench.recommendedTcgCores in 2..8)
        assertTrue(bench.recommendedTbSizeMb >= 256)
        assertTrue(bench.recommendedRamMb >= 1024)
        assertTrue(bench.recommendedProfile in setOf("ECO", "BALANCED", "TURBO_MAX"))

        val portResults = com.ruralerides.snapvm.engine.SystemToolsRunner.scanVmServicePorts()
        val ports = portResults.map { it.port }.toSet()
        assertTrue(ports.containsAll(listOf(5900, 5930, 3389, 2222, 8080)))
        assertTrue(portResults.all { it.serviceLabel.isNotBlank() && it.latencyMs >= 0L })
    }

    @Test
    fun `verify automated thermal throttling governor evaluation hysteresis and scaling`() {
        val gov = com.ruralerides.snapvm.engine.ThermalThrottleGovernor

        // Normal cool device stays unthrottled
        assertFalse(
            gov.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 36.5f,
                thresholdC = 42f,
                thermalStatusCode = 0
            )
        )

        // Crossing threshold triggers throttling
        assertTrue(
            gov.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 42.3f,
                thresholdC = 42f,
                thermalStatusCode = 1
            )
        )

        // Android THERMAL_STATUS_SEVERE (3) triggers throttling even with 0°C sensor
        assertTrue(
            gov.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 0f,
                thresholdC = 45f,
                thermalStatusCode = 3
            )
        )

        // Hysteresis holds throttling at 41.0°C (threshold 42°C - 2°C = 40°C release)
        assertTrue(
            gov.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 41.0f,
                thresholdC = 42f,
                thermalStatusCode = 1
            )
        )

        // Cooling below 40.0°C with nominal thermal code releases throttling
        assertFalse(
            gov.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 39.8f,
                thresholdC = 42f,
                thermalStatusCode = 1
            )
        )

        // Turning feature off always disables throttling
        assertFalse(
            gov.evaluateShouldThrottle(
                enabled = false,
                currentlyThrottled = true,
                currentTempC = 49.0f,
                thresholdC = 40f,
                thermalStatusCode = 4
            )
        )

        // FPS and vCPU computations never raise below user baseline
        assertEquals(30, gov.computeThrottledTargetFps(normalFps = 120, throttledFpsCap = 30))
        assertEquals(24, gov.computeThrottledTargetFps(normalFps = 24, throttledFpsCap = 30))
        assertEquals(2, gov.computeThrottledVcpuCount(baseCores = 8, throttledVcpuCap = 2))
        assertEquals(1, gov.computeThrottledVcpuCount(baseCores = 1, throttledVcpuCap = 2))

        val highPerfVm = VirtualMachineEntity(
            name = "Turbo ARM64",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 6,
            ramLimitMb = 4096,
            primaryImageUri = "content://debian.qcow2",
            primaryImageName = "debian.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 1024,
            pinPerformanceCores = true,
            nativeSpeedMode = true
        )

        // BOTH / VCPU_ONLY drops vCPU cores, TB cache, and big-core pinning
        val throttledLaunchVm = gov.applyThermalOverrideToVmForLaunch(
            vm = highPerfVm,
            isThrottled = true,
            actionMode = com.ruralerides.snapvm.engine.ThermalThrottleAction.REDUCE_BOTH,
            throttledVcpuCap = 2
        )
        assertEquals(2, throttledLaunchVm.cpuCores)
        assertFalse(throttledLaunchVm.pinPerformanceCores)
        assertFalse(throttledLaunchVm.nativeSpeedMode)
        assertEquals("ECO", throttledLaunchVm.performancePreset)
        assertEquals(256, throttledLaunchVm.tcgTbSizeMb)

        // FPS_ONLY leaves vCPU configuration intact
        val fpsOnlyVm = gov.applyThermalOverrideToVmForLaunch(
            vm = highPerfVm,
            isThrottled = true,
            actionMode = com.ruralerides.snapvm.engine.ThermalThrottleAction.REDUCE_FPS_ONLY,
            throttledVcpuCap = 2
        )
        assertEquals(6, fpsOnlyVm.cpuCores)
        assertTrue(fpsOnlyVm.pinPerformanceCores)
        assertEquals("TURBO_MAX", fpsOnlyVm.performancePreset)
    }

    @Test
    fun `verify v2 stability lock qcow2 l2 cache unix vnc warm boot sandbox tb cap and hostfwd`() {
        val qcow2L2Vm = VirtualMachineEntity(
            name = "Win11 Pro",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 6,
            ramLimitMb = 4096,
            primaryImageUri = "/data/local/tmp/win11.qcow2",
            primaryImageName = "win11.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 64_000_000_000L,
            diskCacheMode = "none",
            diskAioMode = "native",
            l2CacheSizeMb = 32,
            tcgTbSizeMb = 2048,
            nativeSpeedMode = true,
            portForwardRules = "3389:3389, 2222:22"
        )
        val cmdLocked = QemuCommandBuilder.buildCommand(
            vm = qcow2L2Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/local/tmp/win11.qcow2",
            driverIsoPath = null,
            uefiBiosPath = "/data/files/qemu-share/edk2-x86_64-code.fd",
            availableHostRamMb = 12288,
            vncUnixSocketPath = "/data/cache/vnc_1.sock",
            loadVmTag = "warm_vm_1",
            sandboxSnapshotMode = false
        )
        val cmdLockedStr = cmdLocked.joinToString(" ")
        assertTrue(cmdLocked.contains("-nodefaults"))
        assertTrue(cmdLockedStr.contains("tb-size=1536"))
        assertTrue(cmdLockedStr.contains("cache=writeback,aio=threads"))
        assertTrue(cmdLockedStr.contains("l2-cache-size=32M"))
        assertFalse(cmdLockedStr.contains("cache=none"))
        assertFalse(cmdLockedStr.contains("aio=native"))
        assertTrue(cmdLocked.contains("unix:/data/cache/vnc_1.sock,share=force-shared,non-adaptive=on"))
        assertTrue(cmdLockedStr.contains("hostfwd=tcp::3389-:3389"))
        assertTrue(cmdLockedStr.contains("hostfwd=tcp::2222-:22"))
        assertTrue(cmdLockedStr.contains("-loadvm warm_vm_1"))
        assertFalse(cmdLocked.contains("-snapshot"))

        // QCOW2 drives promote legacy cache=unsafe to crash-safe cache=writeback to prevent refcount corruption
        val unsafeVm = qcow2L2Vm.copy(diskCacheMode = "unsafe", diskAioMode = "threads", l2CacheSizeMb = 0)
        val cmdSandbox = QemuCommandBuilder.buildCommand(
            vm = unsafeVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/local/tmp/win11.qcow2",
            driverIsoPath = null,
            uefiBiosPath = "/data/files/qemu-share/edk2-x86_64-code.fd",
            availableHostRamMb = 12288,
            loadVmTag = "warm_vm_1",
            sandboxSnapshotMode = true
        )
        val cmdSandboxStr = cmdSandbox.joinToString(" ")
        assertTrue(cmdSandboxStr.contains("cache=writeback,aio=threads"))
        assertFalse(cmdSandboxStr.contains("cache=unsafe"))
        assertTrue(cmdSandbox.contains("-snapshot"))
        assertFalse(cmdSandbox.contains("-loadvm"))
    }

    @Test
    fun `verify host guest share server loopback http and webdav endpoints`() {
        val tempDir = java.nio.file.Files.createTempDirectory("snapvm_share_test").toFile()
        val server = com.ruralerides.snapvm.engine.HostGuestShareServer(context = null)
        try {
            val portResult = server.start(tempDir.absolutePath, preferredPort = 0)
            assertTrue(portResult.isSuccess)
            val port = portResult.getOrThrow()
            assertTrue(server.isRunning.value)
            assertEquals("http://10.0.2.2:$port", server.guestHttpUrl.value)

            val writeRes = server.writeHostFile("hello.txt", "SnapVM Share Payload".toByteArray())
            assertTrue(writeRes.isSuccess)
            assertTrue(server.sharedFiles.value.any { it.name == "hello.txt" })

            // HTTP GET /hello.txt
            val getConn = (java.net.URL("http://127.0.0.1:$port/hello.txt").openConnection(java.net.Proxy.NO_PROXY) as java.net.HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
            }
            assertEquals(200, getConn.responseCode)
            val downloaded = getConn.inputStream.bufferedReader().readText()
            assertEquals("SnapVM Share Payload", downloaded)
            getConn.disconnect()

            // WebDAV OPTIONS /
            java.net.Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                out.write("OPTIONS / HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                val resp = sock.getInputStream().bufferedReader().readText()
                assertTrue(resp.contains("DAV: 1, 2"))
                assertTrue(resp.contains("PROPFIND"))
            }

            // WebDAV PROPFIND /
            java.net.Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                out.write("PROPFIND / HTTP/1.1\r\nHost: 127.0.0.1\r\nDepth: 1\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                val resp = sock.getInputStream().bufferedReader().readText()
                assertTrue(resp.contains("207 Multi-Status"))
                assertTrue(resp.contains("hello.txt"))
            }

            assertTrue(server.deleteHostFile("hello.txt"))
            assertFalse(server.sharedFiles.value.any { it.name == "hello.txt" })
        } finally {
            server.stop()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `verify gamepad controller mapper virtual keys and axis directions`() {
        val keyEvents = mutableListOf<Pair<Int, Boolean>>()
        val mapper = com.ruralerides.snapvm.engine.GamepadControllerMapper(
            sendKey = { sym, down -> keyEvents.add(sym to down) },
            sendMouseDelta = { _, _ -> },
            sendMouseButton = { _, _ -> }
        )
        mapper.setVirtualKeyState(com.ruralerides.snapvm.engine.GamepadControllerMapper.KEY_W, true)
        mapper.setVirtualKeyState(com.ruralerides.snapvm.engine.GamepadControllerMapper.KEY_W, true) // deduped while held
        mapper.setVirtualKeyState(com.ruralerides.snapvm.engine.GamepadControllerMapper.KEY_W, false)
        assertEquals(
            listOf(
                com.ruralerides.snapvm.engine.GamepadControllerMapper.KEY_W to true,
                com.ruralerides.snapvm.engine.GamepadControllerMapper.KEY_W to false
            ),
            keyEvents
        )
        assertEquals(
            com.ruralerides.snapvm.engine.GamepadControllerMapper.KEY_SPACE,
            com.ruralerides.snapvm.engine.GamepadControllerMapper.mapPhysicalKeyCodeToKeysym(android.view.KeyEvent.KEYCODE_BUTTON_A)
        )
        assertEquals(
            com.ruralerides.snapvm.engine.GamepadControllerMapper.KEY_W,
            com.ruralerides.snapvm.engine.GamepadControllerMapper.mapPhysicalKeyCodeToKeysym(android.view.KeyEvent.KEYCODE_DPAD_UP, useWasd = true)
        )
        assertEquals(
            com.ruralerides.snapvm.engine.GamepadControllerMapper.KEY_UP,
            com.ruralerides.snapvm.engine.GamepadControllerMapper.mapPhysicalKeyCodeToKeysym(android.view.KeyEvent.KEYCODE_DPAD_UP, useWasd = false)
        )
        val diagMask = com.ruralerides.snapvm.engine.GamepadControllerMapper.axisToDirections(-0.8f, -0.7f)
        assertEquals(1 or 4, diagMask) // left + up
        assertEquals(0, com.ruralerides.snapvm.engine.GamepadControllerMapper.axisToDirections(0.1f, -0.1f))
    }

    @Test
    fun `verify thermal and battery guard triggers below 15 percent battery`() {
        val gov = com.ruralerides.snapvm.engine.ThermalThrottleGovernor
        assertTrue(
            gov.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 32f,
                thresholdC = 42f,
                thermalStatusCode = 0,
                batteryLevelPercent = 12
            )
        )
        val reason = gov.buildTriggerReason(
            currentTempC = 32f,
            thresholdC = 42f,
            thermalStatusCode = 0,
            thermalStatusLabel = "Cool",
            batteryLevelPercent = 12
        )
        assertTrue(reason.contains("12%"))
        assertFalse(
            gov.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 34f,
                thresholdC = 42f,
                thermalStatusCode = 0,
                batteryLevelPercent = 20
            )
        )
    }

    @Test
    fun `verify mesa shader cache 256m and box64 dynarec environment`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("snapvm_env_test").toFile()
        try {
            val env = NativeProcessEnvironment.buildBaseEnvironment("/data/app/lib/arm64", tempRoot, tempRoot)
            val vm = VirtualMachineEntity(
                name = "Win11",
                osFamily = "Windows",
                engineType = VirtualizationEngineType.QEMU,
                architecture = QemuCommandBuilder.ARCH_AARCH64,
                cpuCores = 4,
                ramLimitMb = 4096,
                primaryImageUri = "/tmp/disk.qcow2",
                primaryImageName = "disk.qcow2",
                primaryImageFormat = "QCOW2",
                primaryImageSizeBytes = 10_000_000_000L,
                gpuAccelMode = "ZINK_TURNIP",
                turnipZinkEnabled = true
            )
            NativeProcessEnvironment.applyGpuAndVulkanEnv(env, vm, "/data/app/lib/arm64", tempRoot)
            assertEquals("256M", env["MESA_SHADER_CACHE_MAX_SIZE"])
            assertEquals("1", env["MESA_DISK_CACHE_SINGLE_FILE"])
            assertEquals("zink", env["GALLIUM_DRIVER"])

            val box64Env = Box64FexTranslationEngine().buildTurnipZinkBox64Env(
                nativeLibraryDir = "/data/app/lib/arm64",
                cacheDir = tempRoot,
                filesDir = tempRoot,
                enableTurnipZink = true
            )
            assertEquals("1", box64Env["BOX64_DYNAREC"])
            assertEquals("512", box64Env["BOX64_DYNAREC_FORWARD"])
            assertEquals("1", box64Env["BOX64_DYNAREC_CALLRET"])
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `verify qemu 11_1 master flags sve sme gicv5 ufs hid nfs airgap pcap vmcoreinfo rtc slew and arm32`() {
        val armFullVm = VirtualMachineEntity(
            name = "QEMU 11.1 Flagship ARM64",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "/tmp/disk.qcow2",
            primaryImageName = "disk.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 16_000_000_000L,
            cpuModel = "max",
            experimentalGicV5 = true,
            arm64VectorMode = "SME_FP8",
            storageController = "ufs",
            ufsWriteBoosterEnabled = true,
            ufsHidEnabled = true,
            virtualDisplayCount = 2,
            networkProfile = "VM_TO_VM_LAN",
            pcapCaptureEnabled = true,
            vmcoreinfoEnabled = true,
            rtcDriftfixSlew = true,
            dynamicMonitorQmpObject = true,
            useMemfdBackend = true,
            arm64ShimPath = "/tmp/shim_aa64.efi",
            bootSplashImagePath = "/tmp/splash.bmp",
            bootMenuEnabled = true
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = armFullVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/tmp/disk.qcow2",
            pcapOutputPath = "/tmp/capture.pcap"
        )
        assertTrue(cmd.any { it.contains("gic-version=5") })
        assertTrue(cmd.any { it.contains("sve=on") && it.contains("sme=on") && it.contains("fp8=on") })
        assertTrue(cmd.any { it.contains("ufs,id=ufs0") })
        assertTrue(cmd.any { it.contains("ufs-lu") && it.contains("write-booster=on") && it.contains("hid=on") })
        assertTrue(cmd.any { it.contains("max_outputs=2") })
        assertTrue(cmd.any { it.contains("socket,id=vmlan0,mcast=230.0.0.1:1234") })
        assertTrue(cmd.any { it.contains("filter-dump,id=f0,netdev=net0,file=/tmp/capture.pcap") })
        assertTrue(cmd.contains("vmcoreinfo"))
        assertTrue(cmd.any { it.contains("driftfix=slew") })
        assertTrue(cmd.any { it.contains("memory-backend-memfd,id=mem0") })
        assertTrue(cmd.contains("-shim"))
        assertTrue(cmd.contains("/tmp/shim_aa64.efi"))
        assertTrue(cmd.any { it.contains("splash=/tmp/splash.bmp") })

        val arm32Vm = armFullVm.copy(
            arm64Aarch64Off = true,
            networkProfile = "AIR_GAPPED",
            nfsDiskUrl = "nfs://10.0.2.2/export/os.qcow2"
        )
        val arm32Cmd = QemuCommandBuilder.buildCommand(
            vm = arm32Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/tmp/disk.qcow2"
        )
        assertTrue(arm32Cmd.any { it.contains("aarch64=off") })
        assertTrue(arm32Cmd.any { it.contains("restrict=on") })
        assertTrue(arm32Cmd.any { it.contains("nfs://10.0.2.2/export/os.qcow2") })
    }

    @Test
    fun `verify display shader filters arr tier selector adblock dns cheat sheet and crash analyzer`() {
        assertEquals(7, com.ruralerides.snapvm.engine.DisplayShaderFilter.entries.size)
        assertEquals(
            com.ruralerides.snapvm.engine.DisplayShaderFilter.CRT_SCANLINES,
            com.ruralerides.snapvm.engine.DisplayShaderFilter.fromId("CRT_SCANLINES")
        )
        assertEquals(30, com.ruralerides.snapvm.engine.AdaptiveRefreshRateHelper.selectOptimalRefreshTierHz(24, 120, true))
        assertEquals(60, com.ruralerides.snapvm.engine.AdaptiveRefreshRateHelper.selectOptimalRefreshTierHz(58, 120, true))
        assertEquals(120, com.ruralerides.snapvm.engine.AdaptiveRefreshRateHelper.selectOptimalRefreshTierHz(110, 120, true))

        assertTrue(com.ruralerides.snapvm.engine.LocalAdBlockDnsServer.isBlockedAdDomain("ads.doubleclick.net"))
        assertTrue(com.ruralerides.snapvm.engine.LocalAdBlockDnsServer.isBlockedAdDomain("telemetry.microsoft.com"))
        assertFalse(com.ruralerides.snapvm.engine.LocalAdBlockDnsServer.isBlockedAdDomain("kernel.org"))

        assertTrue(com.ruralerides.snapvm.engine.StudioCheatSheetCatalog.entries.size >= 8)

        val oomDiag = com.ruralerides.snapvm.engine.QemuCrashAnalyzer.analyze(
            stderrLines = listOf("qemu-system-aarch64: cannot set up guest memory 'mach-virt.ram': Out of memory"),
            exitCode = 1
        )
        assertEquals(com.ruralerides.snapvm.engine.CrashDiagnosisCategory.OUT_OF_MEMORY, oomDiag?.category)

        val gpuDiag = com.ruralerides.snapvm.engine.QemuCrashAnalyzer.analyze(
            stderrLines = listOf("virgl_renderer_init failed: egl-headless context error"),
            exitCode = 1
        )
        assertEquals(com.ruralerides.snapvm.engine.CrashDiagnosisCategory.UNSUPPORTED_GPU_OR_VULKAN, gpuDiag?.category)

        val sockDiag = com.ruralerides.snapvm.engine.QemuCrashAnalyzer.analyze(
            stderrLines = listOf("Failed to bind socket: Address already in use"),
            exitCode = 1
        )
        assertEquals(com.ruralerides.snapvm.engine.CrashDiagnosisCategory.STALE_UNIX_SOCKET, sockDiag?.category)

        val snapDiag = com.ruralerides.snapvm.engine.QemuCrashAnalyzer.analyze(
            stderrLines = listOf("libqemu-system-x86_64.so: Snapshot 'warm_boot_state' does not exist in one or more devices"),
            exitCode = 1
        )
        assertEquals(com.ruralerides.snapvm.engine.CrashDiagnosisCategory.MISSING_WARM_SNAPSHOT, snapDiag?.category)
        val brokenWarmVm = VirtualMachineEntity(
            name = "Win10",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "file:///tmp/win10.qcow2",
            primaryImageName = "win10.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 1024L,
            autoWarmResumeEnabled = true,
            warmBootSnapshotTag = "warm_boot_state",
            dynamicMonitorQmpObject = true
        )
        val fixedWarmVm = com.ruralerides.snapvm.engine.QemuCrashAnalyzer.applyAutoFix(
            brokenWarmVm,
            com.ruralerides.snapvm.engine.CrashDiagnosisCategory.MISSING_WARM_SNAPSHOT
        )
        assertFalse(fixedWarmVm.autoWarmResumeEnabled)
        assertEquals("", fixedWarmVm.warmBootSnapshotTag)

        val qmpObjCmd = QemuCommandBuilder.buildCommand(
            vm = brokenWarmVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win10.qcow2",
            qmpSocketPath = "/tmp/qmp.sock"
        )
        assertTrue(qmpObjCmd.contains("monitor-qmp,id=qmp0,chardev=qmpchar0"))
        assertFalse(qmpObjCmd.contains("-mon"))
    }

    @Test
    fun `verify unattended windows cloudinit remote iso validator gamepad json and cloud config backup`() {
        val unattendXml = com.ruralerides.snapvm.engine.WindowsUnattendedIsoGenerator.buildAutounattendXml(
            com.ruralerides.snapvm.engine.WindowsUnattendedConfig(
                username = "SnapAdmin",
                password = "",
                architecture = QemuCommandBuilder.ARCH_AARCH64,
                bypassMicrosoftAccountOobe = true,
                bypassTpmRamSecureBoot = true,
                autoLoadVirtioDrivers = true
            )
        )
        assertTrue(unattendXml.contains("BypassNRO"))
        assertTrue(unattendXml.contains("BypassTPMCheck"))
        assertTrue(unattendXml.contains("SnapAdmin"))
        assertTrue(unattendXml.contains("arm64"))

        val userData = com.ruralerides.snapvm.engine.LinuxCloudInitGenerator.buildUserData(
            com.ruralerides.snapvm.engine.LinuxCloudInitConfig(
                username = "ubuntu",
                password = "secret",
                sshPublicKey = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAITest",
                hostname = "snapvm-box"
            )
        )
        assertTrue(userData.startsWith("#cloud-config"))
        assertTrue(userData.contains("name: ubuntu"))
        assertTrue(userData.contains("ssh-ed25519"))

        assertTrue(com.ruralerides.snapvm.engine.RemoteHttpIsoValidator.isValidHttpOrHttpsUrl("https://cdimage.debian.org/debian.iso"))
        assertFalse(com.ruralerides.snapvm.engine.RemoteHttpIsoValidator.isValidHttpOrHttpsUrl("ftp://example.com/test.iso"))
        val curlSpec = com.ruralerides.snapvm.engine.RemoteHttpIsoValidator.buildQemuJsonBlockSpec("https://example.com/live.iso")
        assertTrue(curlSpec.contains(""""file.driver":"https""""))
        assertTrue(curlSpec.contains(""""file.force-range":true"""))
    }

    @Test
    fun `windows 11 arm64 overrides ahci to nvme deduplicates pauth and detects edk2 usb boot start`() {
        val win11AhciVm = VirtualMachineEntity(
            name = "Windows 11 ARM64 X2 Elite",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "/data/files/disks/win11_arm64_turbo_disk.qcow2",
            primaryImageName = "win11_arm64_turbo_disk.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 64_000_000_000L,
            cpuModel = "SNAPDRAGON_X2_ELITE",
            cpuExtraFlags = "pmu=off,pauth-impdef=on",
            storageController = "ahci",
            vgaCard = "ramfb",
            nicModel = "e1000e"
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = win11AhciVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win11_arm64_turbo_disk.qcow2",
            driverIsoPath = "/data/files/saf_cache/Windows11_Client_arm64_en-us_26300_9457.iso",
            uefiBiosPath = "/data/files/qemu-share/edk2-aarch64-code.fd"
        )
        // ARM64 EDK2 lacks AHCI DXE driver -> must route to NVMe + nvme-ns, never ich9-ahci
        assertTrue(cmd.contains("nvme,serial=SNAPVMNVME01,id=nvme0"))
        assertTrue(cmd.any { it.startsWith("nvme-ns,drive=drive0,bus=nvme0") })
        assertFalse(cmd.any { it.contains("ich9-ahci") })

        // CPU arg must disable slow/hanging SVE/SME/LPA2 on Win11 ARM64 TCG and never duplicate pauth-impdef=on
        val cpuIdx = cmd.indexOf("-cpu")
        assertTrue(cpuIdx >= 0 && cpuIdx + 1 < cmd.size)
        val cpuArg = cmd[cpuIdx + 1]
        assertEquals("max,pauth-impdef=on,sve=off,sme=off,lpa2=off,pmu=off", cpuArg)

        // EDK2 removable USB/CD-ROM start line detector catches Win11 ARM64 cdboot.efi 3s window
        assertTrue(
            com.ruralerides.snapvm.engine.QemuProcessManager.isUefiRemovableBootStartLine(
                """BdsDxe: starting Boot0001 "UEFI QEMU QEMU USB HARDDRIVE 1-0000:00:01.0-1" from PciRoot(0x0)/Pci(0x1,0x0)/USB(0x0,0x0)"""
            )
        )
        assertFalse(
            com.ruralerides.snapvm.engine.QemuProcessManager.isUefiRemovableBootStartLine(
                """BdsDxe: starting Boot0002 "UEFI QEMU NVMe Ctrl SNAPVM01 1" from PciRoot(0x0)/Pci(0x3,0x0)/NVMe(0x1,00-00-00-00-00-00-00-00)"""
            )
        )
        assertFalse(
            com.ruralerides.snapvm.engine.QemuProcessManager.isUefiRemovableBootStartLine(
                """BdsDxe: failed to start Boot0001 "UEFI QEMU QEMU USB HARDDRIVE 1-0000:00:01.0-1": Time out"""
            )
        )
    }

    @Test
    fun `spice mode emits vdagent clipboard and usb redir once alongside pvpanic pci`() {
        val spiceVm = VirtualMachineEntity(
            name = "Ubuntu Desktop SPICE",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "/tmp/ubuntu.qcow2",
            primaryImageName = "ubuntu.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 20_000_000_000L,
            displayBackend = QemuCommandBuilder.DISPLAY_SPICE,
            guestAgentEnabled = true,
            vmcoreinfoEnabled = true
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = spiceVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/tmp/ubuntu.qcow2",
            guestAgentSocketPath = "/tmp/qga.sock"
        )
        assertEquals(1, cmd.count { it == "virtio-serial-pci,id=vserial0" })
        assertTrue(cmd.contains("spicevmc,id=vdagent,name=vdagent"))
        assertTrue(cmd.contains("virtserialport,chardev=vdagent,name=com.redhat.spice.0"))
        assertTrue(cmd.contains("spicevmc,name=usbredir,id=usbredirchardev1"))
        assertTrue(cmd.contains("usb-redir,chardev=usbredirchardev1,id=usbredirdev1,bus=xhci.0"))
        assertTrue(cmd.contains("vmcoreinfo"))
        assertTrue(cmd.contains("pvpanic-pci"))
    }

    @Test
    fun `qmp greeting parser skips async events and windows arm64 uses dual pflash nvram plus usb unattended iso`() {
        val vncEvent = """{"timestamp": {"seconds": 1796425931, "microseconds": 471200}, "event": "VNC_CONNECTED", "data": {}}"""
        val qmpGreeting = """{"QMP": {"version": {"qemu": {"micro": 4, "minor": 1, "major": 11}}, "capabilities": ["oob"]}}"""
        assertTrue(com.ruralerides.snapvm.engine.QmpClient.isQmpEventLine(vncEvent))
        assertFalse(com.ruralerides.snapvm.engine.QmpClient.isQmpGreetingLine(vncEvent))
        assertTrue(com.ruralerides.snapvm.engine.QmpClient.isQmpGreetingLine(qmpGreeting))
        assertFalse(com.ruralerides.snapvm.engine.QmpClient.isQmpEventLine(qmpGreeting))

        val codeFile = java.io.File.createTempFile("edk2-aarch64-code", ".fd")
        val varsFile = java.io.File.createTempFile("vm_test_aarch64_vars", ".fd")
        try {
            codeFile.writeBytes(ByteArray(16))
            varsFile.writeBytes(ByteArray(16))
            val winVm = VirtualMachineEntity(
                name = "Windows 11 ARM64",
                osFamily = "Windows",
                engineType = VirtualizationEngineType.QEMU,
                architecture = QemuCommandBuilder.ARCH_AARCH64,
                cpuCores = 4,
                ramLimitMb = 3072,
                primaryImageUri = "/tmp/win11.qcow2",
                primaryImageName = "win11.qcow2",
                primaryImageFormat = "QCOW2",
                primaryImageSizeBytes = 64_000_000_000L,
                unattendedIsoPath = "/tmp/unattend_win11.iso"
            )
            val cmd = QemuCommandBuilder.buildCommand(
                vm = winVm,
                nativeLibraryDir = "/data/app/lib/arm64",
                kvmAccessible = false,
                primaryImagePath = "/tmp/win11.qcow2",
                uefiBiosPath = codeFile.absolutePath,
                uefiVarsPath = varsFile.absolutePath
            )
            assertTrue(cmd.any { it.contains("if=pflash,format=raw,readonly=on,file=${codeFile.absolutePath}") })
            assertTrue(cmd.any { it.contains("if=pflash,format=raw,file=${varsFile.absolutePath}") })
            assertFalse(cmd.contains("-bios"))
            assertTrue(cmd.contains("usb-storage,bus=xhci.0,drive=unattend_cd0,removable=on"))
        } finally {
            codeFile.delete()
            varsFile.delete()
        }
    }

    @Test
    fun `app update manager compares github release tags accurately and targets bradley3398 Snap-VM-Studio`() {
        assertEquals("https://github.com/bradley3398/Snap-VM-Studio", com.ruralerides.snapvm.engine.AppUpdateManager.GITHUB_REPO_URL)
        assertEquals("https://bradley3398.github.io/Snap-VM-Studio/", com.ruralerides.snapvm.engine.AppUpdateManager.OFFICIAL_WEBSITE_URL)
        assertTrue(com.ruralerides.snapvm.engine.AppUpdateManager.isRemoteVersionNewer("v28.0", "27.0", 27))
        assertTrue(com.ruralerides.snapvm.engine.AppUpdateManager.isRemoteVersionNewer("27.1", "27.0", 27))
        assertTrue(com.ruralerides.snapvm.engine.AppUpdateManager.isRemoteVersionNewer("v27.0.1", "27.0", 27))
        assertFalse(com.ruralerides.snapvm.engine.AppUpdateManager.isRemoteVersionNewer("v27.0", "27.0", 27))
        assertFalse(com.ruralerides.snapvm.engine.AppUpdateManager.isRemoteVersionNewer("v26.9", "27.0", 27))
        assertFalse(com.ruralerides.snapvm.engine.AppUpdateManager.isRemoteVersionNewer(null, "27.0", 27))
    }

    @Test
    fun `verify safe accelerator fallback via accel help and reflection experimental hypervisor probe plus non-qemu engines`() {
        val sampleVm = VirtualMachineEntity(
            name = "Debian 13 ARM64",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "/tmp/debian.qcow2",
            primaryImageName = "debian.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 10_000_000_000L
        )

        // 1. Parse QEMU `-accel help` output and verify safe TCG fallback when gunyah or kvm is missing or unreadable
        val accelHelpOutput = """
            Accelerators supported in QEMU binary:
            tcg
            kvm
        """.trimIndent()
        val parsedAccels = QemuCommandBuilder.parseQemuHelpListOutput(accelHelpOutput)
        assertEquals(setOf("tcg", "kvm"), parsedAccels)

        val tcgOnlyCaps = com.ruralerides.snapvm.engine.QemuCapabilities(
            supportedAccelerators = setOf("tcg"),
            probedBinaryName = "libqemu-system-aarch64.so",
            probeSucceeded = true
        )
        // Even if kvmAccessible=true or gunyahAccessible=true, if binary only supports tcg, must fall back to tcg!
        assertEquals(
            "tcg,thread=multi,tb-size=512",
            QemuCommandBuilder.resolveSafeQemuAccelerator(
                useKvmIfAvailable = true,
                kvmAccessible = true,
                gunyahAccessible = true,
                preferGunyahIfSupported = true,
                qemuCapabilities = tcgOnlyCaps,
                tbSizeMb = 512
            )
        )

        // When binary supports gunyah AND /dev/gunyah is readable, gunyah is selected only when preferred
        val gunyahCaps = com.ruralerides.snapvm.engine.QemuCapabilities(
            supportedAccelerators = setOf("tcg", "gunyah"),
            probedBinaryName = "libqemu-system-aarch64.so",
            probeSucceeded = true
        )
        assertEquals(
            "gunyah",
            QemuCommandBuilder.resolveSafeQemuAccelerator(
                useKvmIfAvailable = true,
                kvmAccessible = false,
                gunyahAccessible = true,
                preferGunyahIfSupported = true,
                qemuCapabilities = gunyahCaps,
                tbSizeMb = 512
            )
        )
        // If /dev/gunyah is NOT readable, falls back safely to TCG
        assertEquals(
            "tcg,thread=multi,tb-size=512",
            QemuCommandBuilder.resolveSafeQemuAccelerator(
                useKvmIfAvailable = true,
                kvmAccessible = false,
                gunyahAccessible = false,
                preferGunyahIfSupported = true,
                qemuCapabilities = gunyahCaps,
                tbSizeMb = 512
            )
        )

        // Custom CLI flags passing `-accel gunyah` or `-accel kvm` when unsupported are stripped to prevent crashes
        val sanitized = QemuCommandBuilder.sanitizeCustomAccelFlags(
            tokens = listOf("-accel", "gunyah", "-accel=kvm", "-rtc", "base=utc"),
            kvmAccessible = false,
            gunyahAccessible = false,
            qemuCapabilities = tcgOnlyCaps
        )
        assertEquals(listOf("-rtc", "base=utc"), sanitized)

        // 2. Reflection-only ExperimentalHypervisorProbe with Available / Restricted / Unsupported badges
        val readableTempNode = File.createTempFile("fake_gunyah", ".dev")
        val tempFilesDir = kotlin.io.path.createTempDirectory("snapvm_engine_bins").toFile()
        val tempNativeDir = kotlin.io.path.createTempDirectory("snapvm_native_lib").toFile()
        try {
            readableTempNode.writeText("ok")
            val missingNode = File("/tmp/non_existent_hypervisor_node_999999")
            val probeSnap = com.ruralerides.snapvm.engine.ExperimentalHypervisorProbe.probe(
                context = null,
                qemuCapabilities = gunyahCaps,
                kvmFileOverride = missingNode,
                gunyahFileOverride = readableTempNode,
                apexCrosvmOverride = readableTempNode,
                apexVmOverride = missingNode,
                microdroidImgOverride = missingNode,
                nativeLibraryDirOverride = tempNativeDir.absolutePath,
                filesDirOverride = tempFilesDir
            )
            assertEquals(6, probeSnap.items.size)
            val avfStatus = probeSnap.items.first { it.id == VirtualizationEngineType.AVF_CROSVM }
            assertEquals(com.ruralerides.snapvm.engine.HypervisorAvailabilityBadge.RESTRICTED, avfStatus.badge)
            assertTrue(avfStatus.subtitle.contains("Wireless ADB", ignoreCase = true))
            val gunyahStatus = probeSnap.items.first { it.id == VirtualizationEngineType.GUNYAH }
            assertEquals(com.ruralerides.snapvm.engine.HypervisorAvailabilityBadge.AVAILABLE, gunyahStatus.badge)
            val firecrackerStatus = probeSnap.items.first { it.id == VirtualizationEngineType.FIRECRACKER }
            assertTrue(firecrackerStatus.binaryNotBundled)
            assertEquals("libfirecracker.so", firecrackerStatus.expectedBinaryName)
            val kvmStatus = probeSnap.items.first { it.id == "LINUX_KVM" }
            assertEquals(com.ruralerides.snapvm.engine.HypervisorAvailabilityBadge.UNSUPPORTED, kvmStatus.badge)

            // Verify ExternalEngineBinaryLocator for Firecracker, 86Box, and DOSBox-X
            assertEquals(
                "Binary Not Bundled",
                com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.badgeLabelForEngine(
                    nativeLibraryDir = tempNativeDir.absolutePath,
                    filesDir = tempFilesDir,
                    engineType = VirtualizationEngineType.FIRECRACKER
                )
            )
            assertEquals(
                "Binary Not Bundled",
                com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.badgeLabelForEngine(
                    nativeLibraryDir = tempNativeDir.absolutePath,
                    filesDir = tempFilesDir,
                    engineType = VirtualizationEngineType.EIGHTY_SIX_BOX
                )
            )
            assertEquals(
                "Binary Not Bundled",
                com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.badgeLabelForEngine(
                    nativeLibraryDir = tempNativeDir.absolutePath,
                    filesDir = tempFilesDir,
                    engineType = VirtualizationEngineType.DOSBOX_X
                )
            )

            // Place a valid ELF header in filesDir/engines/libfirecracker.so and verify it resolves as bundled
            val enginesSubdir = File(tempFilesDir, "engines").apply { mkdirs() }
            val fakeFirecrackerElf = File(enginesSubdir, "libfirecracker.so")
            val elfBytes = ByteArray(128).also {
                it[0] = 0x7F
                it[1] = 'E'.code.toByte()
                it[2] = 'L'.code.toByte()
                it[3] = 'F'.code.toByte()
            }
            fakeFirecrackerElf.writeBytes(elfBytes)
            assertTrue(
                com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.isEngineBinaryInstalled(
                    nativeLibraryDir = tempNativeDir.absolutePath,
                    filesDir = tempFilesDir,
                    engineType = VirtualizationEngineType.FIRECRACKER
                )
            )
            assertEquals(
                "Binary Ready",
                com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.badgeLabelForEngine(
                    nativeLibraryDir = tempNativeDir.absolutePath,
                    filesDir = tempFilesDir,
                    engineType = VirtualizationEngineType.FIRECRACKER
                )
            )
        } finally {
            readableTempNode.delete()
            tempFilesDir.deleteRecursively()
            tempNativeDir.deleteRecursively()
        }

        // Verify default VirtualMachineEntity uses QEMU 11.1.4 with -accel tcg,thread=multi + VirtIO disk & VirtIO net
        val defaultVm = VirtualMachineEntity(
            name = "Default S25+ VM",
            osFamily = "Linux",
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 6,
            ramLimitMb = 4096,
            primaryImageUri = "file:///tmp/disk.qcow2",
            primaryImageName = "disk.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 10_000_000L
        )
        assertEquals(VirtualizationEngineType.QEMU, defaultVm.engineType)
        assertEquals("virtio-blk", defaultVm.storageController)
        assertEquals("virtio-net-pci", defaultVm.nicModel)
        assertTrue(defaultVm.useUnixSocketVnc)
        val defaultCli = QemuCommandBuilder.generateCliPreview(
            vm = defaultVm,
            primaryPath = "/tmp/disk.qcow2",
            driverIsoPath = null,
            uefiBiosPath = "/tmp/edk2-aarch64-code.fd",
            qemuCapabilities = tcgOnlyCaps
        )
        assertTrue(defaultCli.contains("-accel tcg,thread=multi"))
        assertTrue(defaultCli.contains("virtio-blk-pci"))
        assertTrue(defaultCli.contains("virtio-net-pci"))

        val qxl2dCli = QemuCommandBuilder.generateCliPreview(
            vm = defaultVm.copy(
                architecture = QemuCommandBuilder.ARCH_X86_64,
                vgaCard = "qxl-vga",
                gpuAccelMode = "VIRTIO_2D",
                enable3dAcceleration = false
            ),
            primaryPath = "/tmp/win7.qcow2",
            driverIsoPath = null,
            uefiBiosPath = null,
            qemuCapabilities = tcgOnlyCaps
        )
        assertTrue(qxl2dCli.contains("qxl-vga,ram_size_mb=64,vram_size_mb=64,vgamem_mb=64"))

        // 3. Verify all 6 non-QEMU & modern Android 15/16/17 engine configuration generators
        val ferroJson = com.ruralerides.snapvm.engine.AvfFerrochromeTerminalEngine().generateFerrochromeVmConfigJson(
            vm = sampleVm,
            primaryImagePath = "/tmp/debian.qcow2",
            driverIsoPath = "/tmp/seed.iso",
            uefiBiosPath = null,
            kernelPath = "/tmp/Image",
            initrdPath = "/tmp/initramfs.img",
            sharedFolderHostPath = "/sdcard/Download"
        )
        assertTrue(ferroJson.contains(""""cpu_topology": "match_host""""))
        assertTrue(ferroJson.contains(""""gfxstream-vulkan""""))

        val gunyahJson = com.ruralerides.snapvm.engine.QualcommGunyahHypervisorEngine().generateGunyahVmManifestJson(
            vm = sampleVm,
            primaryImagePath = "/tmp/debian.qcow2",
            uefiBiosPath = "/tmp/QEMU_EFI.fd",
            kernelPath = null
        )
        assertTrue(gunyahJson.contains(""""hypervisor": "gunyah""""))
        assertTrue(gunyahJson.contains(""""device_node": "/dev/gunyah""""))

        val cloudHvJson = com.ruralerides.snapvm.engine.CloudHypervisorVirtualizationEngine().generateCloudHypervisorConfigJson(
            vm = sampleVm,
            primaryImagePath = "/tmp/debian.qcow2",
            driverIsoPath = null,
            uefiBiosPath = "/tmp/CLOUDHV_EFI.fd",
            kernelPath = null,
            initrdPath = null
        )
        assertTrue(cloudHvJson.contains(""""boot_vcpus": 4"""))
        assertTrue(cloudHvJson.contains(""""firmware": "/tmp/CLOUDHV_EFI.fd""""))

        val firecrackerJson = com.ruralerides.snapvm.engine.FirecrackerMicroVmEngine().generateFirecrackerConfigJson(
            vm = sampleVm,
            primaryImagePath = "/tmp/rootfs.ext4",
            kernelPath = "/tmp/vmlinux.bin",
            initrdPath = "/tmp/initrd.img"
        )
        assertTrue(firecrackerJson.contains(""""kernel_image_path": "/tmp/vmlinux.bin""""))
        assertTrue(firecrackerJson.contains(""""mem_size_mib": 2048"""))

        val box86Cfg = com.ruralerides.snapvm.engine.EightySixBoxPcEmulatorEngine().generate86BoxConfigIni(
            vm = sampleVm.copy(architecture = "i386", ramLimitMb = 128),
            primaryImagePath = "/tmp/win98.img",
            driverIsoPath = "/tmp/win98se.iso"
        )
        assertTrue(box86Cfg.contains("cpu_family = pentium2_klamath"))
        assertTrue(box86Cfg.contains("gfxcard = voodoo_banshee"))

        val dosboxConf = com.ruralerides.snapvm.engine.DosBoxXVirtualizationEngine().generateDosBoxXConf(
            vm = sampleVm.copy(architecture = "i386", ramLimitMb = 64),
            primaryImagePath = "/tmp/dos622.img",
            driverIsoPath = "/tmp/games.iso"
        )
        assertTrue(dosboxConf.contains("core=dynamic"))
        assertTrue(dosboxConf.contains("""imgmount C "/tmp/dos622.img" -t hdd -ide 1m"""))
    }

    @Test
    fun `verify windows 7 aero over rdp port 3389 dwm batch and qxl vga global vram`() {
        val win7AeroPreset = QemuCommandBuilder.VM_PRESETS.first { it.id == "WIN7_AERO_3D_X64" }
        val win7ClassicPreset = QemuCommandBuilder.VM_PRESETS.first { it.id == "WIN7_CLASSIC_X64" }
        assertTrue(win7AeroPreset.recommendedPortForwardRules.contains("tcp::3389-:3389"))
        assertTrue(win7ClassicPreset.recommendedPortForwardRules.contains("tcp::3389-:3389"))

        val detectedWin7 = com.ruralerides.snapvm.engine.IsoOsDetector.inspectBytes(
            "en_windows_7_ultimate_with_sp1_x64_dvd_u_677332.iso",
            ByteArray(0)
        )
        assertTrue(detectedWin7.portForwardRules.contains("tcp::3389-:3389"))

        val qxlWin7Vm = VirtualMachineEntity(
            name = "Windows 7 Ultimate x64",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "content://test/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "qcow2",
            primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L,
            vgaCard = "qxl-vga",
            vGpuEnabled = true,
            gpuAccelMode = "VIRTIO_2D",
            useUnixSocketVnc = true
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = qxlWin7Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            vncUnixSocketPath = "/tmp/vnc_0.sock"
        )
        val cmdJoined = cmd.joinToString(" ")
        assertTrue(cmdJoined.contains("-global qxl-vga.ram_size_mb=64"))
        assertTrue(cmdJoined.contains("-global qxl-vga.vram_size_mb=64"))
        assertTrue(cmdJoined.contains("-global qxl-vga.vgamem_mb=64"))
        assertTrue(cmdJoined.contains("hostfwd=tcp::3389-:3389"))
        assertTrue(cmdJoined.contains("-accel tcg,thread=multi"))

        assertTrue(
            com.ruralerides.snapvm.engine.VmDriverPackageId.QXL_WIN7_SIGNED_INF_X64.primaryUrl
                .contains("qxl-0.1-24/qxl_w7_x64.zip")
        )
        assertTrue(
            com.ruralerides.snapvm.engine.VmDriverPackageId.VIRTIO_WIN7_SP1_SIGNED_MSI.primaryUrl
                .contains("virtio-win-0.1.173-9/virtio-win-gt-x64.msi")
        )

        val tempIso = java.io.File.createTempFile("test_win7_toolkit_", ".iso")
        try {
            val packaged = com.ruralerides.snapvm.engine.IsoImagePackager.packageFilesToIso(
                sourceFiles = emptyList(),
                outputIsoFile = tempIso
            )
            assertTrue(packaged.isoSizeBytes > 0L)
            val isoText = tempIso.readBytes().toString(Charsets.ISO_8859_1)
            assertTrue(isoText.contains("sc config Themes start= auto"))
            assertTrue(isoText.contains("sc config uxsms start= auto"))
            assertTrue(isoText.contains("HKCU\\Software\\Microsoft\\Windows\\DWM"))
            assertTrue(isoText.contains("ColorizationOpaqueBlend"))
            assertTrue(isoText.contains("pnputil -i -a"))
            assertTrue(isoText.contains("Aero.msstyles"))
        } finally {
            tempIso.delete()
        }
    }

    @Test
    fun `verify bundled engine bridge spice warning filter and refined win7 win10 driver recommendations`() {
        val tempNativeDir = java.nio.file.Files.createTempDirectory("snapvm_bridge_native_").toFile()
        val tempFilesDir = java.nio.file.Files.createTempDirectory("snapvm_bridge_files_").toFile()
        try {
            val qemuBin = java.io.File(tempNativeDir, "libqemu-system-x86_64.so")
            val elfBytes = ByteArray(128)
            elfBytes[0] = 0x7F
            elfBytes[1] = 'E'.code.toByte()
            elfBytes[2] = 'L'.code.toByte()
            elfBytes[3] = 'F'.code.toByte()
            qemuBin.writeBytes(elfBytes)

            assertTrue(com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.hasBundledQemuBridge(tempNativeDir.absolutePath))
            val bridgedEngines = listOf(
                com.ruralerides.snapvm.engine.VirtualizationEngineType.BOCHS,
                com.ruralerides.snapvm.engine.VirtualizationEngineType.DOSBOX_X,
                com.ruralerides.snapvm.engine.VirtualizationEngineType.TINYEMU,
                com.ruralerides.snapvm.engine.VirtualizationEngineType.CLOUD_HYPERVISOR,
                com.ruralerides.snapvm.engine.VirtualizationEngineType.FIRECRACKER
            )
            for (eng in bridgedEngines) {
                assertTrue(
                    "Expected $eng to be launch ready via bundled QEMU bridge",
                    com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.isLaunchReady(
                        tempNativeDir.absolutePath,
                        tempFilesDir,
                        eng
                    )
                )
                assertEquals(
                    "Bundled (QEMU Bridge)",
                    com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.badgeLabelForEngine(
                        tempNativeDir.absolutePath,
                        tempFilesDir,
                        eng
                    )
                )
            }

            // 86Box and PCem seamlessly launch via bundled QEMU 11.1.4 retro PC bridge when native .so is not imported
            val retroBridgeEngines = listOf(
                com.ruralerides.snapvm.engine.VirtualizationEngineType.EIGHTY_SIX_BOX,
                com.ruralerides.snapvm.engine.VirtualizationEngineType.PCEM
            )
            for (eng in retroBridgeEngines) {
                assertTrue(
                    "Expected $eng to be launch ready via bundled QEMU bridge",
                    com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.isLaunchReady(
                        tempNativeDir.absolutePath,
                        tempFilesDir,
                        eng
                    )
                )
                assertEquals(
                    "Bundled (QEMU Bridge)",
                    com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator.badgeLabelForEngine(
                        tempNativeDir.absolutePath,
                        tempFilesDir,
                        eng
                    )
                )
            }
        } finally {
            tempNativeDir.deleteRecursively()
            tempFilesDir.deleteRecursively()
        }

        assertTrue(
            com.ruralerides.snapvm.engine.QemuProcessManager.isBenignStderrWarning(
                "(/data/app/lib/arm64/libqemu-system-x86_64.so:1234): Spice-WARNING **: spice_server_remove_interface: VD_INTERFACE_REMOVING unsupported"
            )
        )
        assertFalse(
            com.ruralerides.snapvm.engine.QemuProcessManager.isBenignStderrWarning(
                "qemu-system-x86_64: Failed to open disk image: Permission denied"
            )
        )

        val win7Vm = VirtualMachineEntity(
            name = "Windows 7 Ultimate x64",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "content://test/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "qcow2",
            primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L,
            vgaCard = "qxl-vga"
        )
        val win7Rec = com.ruralerides.snapvm.engine.VmDriverManager.recommendedDriverIdsForVm(win7Vm)
        assertTrue(com.ruralerides.snapvm.engine.VmDriverPackageId.QXL_WIN7_SIGNED_INF_X64 in win7Rec)
        assertTrue(com.ruralerides.snapvm.engine.VmDriverPackageId.VIRTIO_WIN7_SP1_SIGNED_MSI in win7Rec)
        assertFalse(com.ruralerides.snapvm.engine.VmDriverPackageId.QXL_WDDM_DOD_STANDALONE in win7Rec)
        assertFalse(com.ruralerides.snapvm.engine.VmDriverPackageId.VIRTUAL_DISPLAY_120HZ_HDR in win7Rec)
        assertFalse(com.ruralerides.snapvm.engine.VmDriverPackageId.VIRTIO_WIN_GT_X64_MSI in win7Rec)

        val win10Vm = win7Vm.copy(name = "Windows 10 Pro x64", primaryImageName = "win10.qcow2", gpuAccelMode = "VIRTIO_2D")
        val win10Rec = com.ruralerides.snapvm.engine.VmDriverManager.recommendedDriverIdsForVm(win10Vm)
        assertTrue(com.ruralerides.snapvm.engine.VmDriverPackageId.QXL_WDDM_DOD_STANDALONE in win10Rec)
        assertTrue(com.ruralerides.snapvm.engine.VmDriverPackageId.VIRTUAL_DISPLAY_120HZ_HDR in win10Rec)
        assertFalse(com.ruralerides.snapvm.engine.VmDriverPackageId.QXL_WIN7_SIGNED_INF_X64 in win10Rec)
        assertFalse(com.ruralerides.snapvm.engine.VmDriverPackageId.VIRTIO_WIN7_SP1_SIGNED_MSI in win10Rec)

        val tempIso = java.io.File.createTempFile("test_recursive_inf_", ".iso")
        try {
            com.ruralerides.snapvm.engine.IsoImagePackager.packageFilesToIso(emptyList(), tempIso)
            val isoText = tempIso.readBytes().toString(Charsets.ISO_8859_1)
            assertTrue(isoText.contains("for /r \"%~dp0\" %%F in (*.inf)"))
            assertTrue(isoText.contains("Requesting Administrator privileges to configure RDP"))
        } finally {
            tempIso.delete()
        }
    }

    @Test
    fun `vnc client handles Android LocalSocket EAGAIN Try again without disconnecting`() {
        assertTrue(com.ruralerides.snapvm.engine.VncClient.isTransientReadTimeout(java.io.IOException("Try again")))
        assertTrue(com.ruralerides.snapvm.engine.VncClient.isTransientReadTimeout(java.io.IOException("Resource temporarily unavailable")))
        assertTrue(com.ruralerides.snapvm.engine.VncClient.isTransientReadTimeout(java.net.SocketTimeoutException("Read timed out")))
        assertFalse(com.ruralerides.snapvm.engine.VncClient.isTransientReadTimeout(java.io.IOException("Broken pipe")))

        var attempts = 0
        val flakyStream = object : java.io.InputStream() {
            override fun read(): Int {
                attempts++
                if (attempts <= 2) throw java.io.IOException("Try again")
                return 0x42
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val v = read()
                b[off] = v.toByte()
                return 1
            }
        }
        val resilient = com.ruralerides.snapvm.engine.VncClient.TimeoutResilientInputStream(
            delegate = flakyStream,
            isClosed = { false }
        )

        // At message boundary: converts LocalSocket IOException("Try again") to SocketTimeoutException
        resilient.allowIdleTimeout = true
        var caughtTimeout = false
        try {
            resilient.read()
        } catch (_: java.net.SocketTimeoutException) {
            caughtTimeout = true
        }
        assertTrue("Message-boundary EAGAIN should map to SocketTimeoutException", caughtTimeout)

        // Mid-frame payload read: retries past EAGAIN without throwing or losing bytes
        resilient.allowIdleTimeout = false
        val payloadByte = resilient.read()
        assertEquals(0x42, payloadByte)
        assertEquals(3, attempts)
    }
}




