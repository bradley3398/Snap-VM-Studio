package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.AvfDeviceCapability
import com.ruralerides.snapvm.engine.AvfLiveRuntimeCapability
import com.ruralerides.snapvm.engine.AvfVirtualMachineRunner
import com.ruralerides.snapvm.engine.ExternalEngineBinaryLocator
import com.ruralerides.snapvm.engine.PointerAcceleration
import com.ruralerides.snapvm.engine.QemuCapabilities
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.SnapVmAdbBridge
import com.ruralerides.snapvm.engine.TouchInputCalibration
import com.ruralerides.snapvm.engine.UtmBundleCodec
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.engine.VmDriverManager
import com.ruralerides.snapvm.engine.VmDriverPackageId
import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class AvfAndEnginesUnitTest {

    @Test
    fun `parseCapabilitiesMask decodes protected and non-protected AVF capability bits accurately`() {
        assertEquals(false to false, AvfVirtualMachineRunner.parseCapabilitiesMask(null))
        assertEquals(false to false, AvfVirtualMachineRunner.parseCapabilitiesMask(0))
        assertEquals(true to false, AvfVirtualMachineRunner.parseCapabilitiesMask(AvfVirtualMachineRunner.CAPABILITY_PROTECTED_VM))
        assertEquals(false to true, AvfVirtualMachineRunner.parseCapabilitiesMask(AvfVirtualMachineRunner.CAPABILITY_NON_PROTECTED_VM))
        assertEquals(
            true to true,
            AvfVirtualMachineRunner.parseCapabilitiesMask(
                AvfVirtualMachineRunner.CAPABILITY_PROTECTED_VM or AvfVirtualMachineRunner.CAPABILITY_NON_PROTECTED_VM
            )
        )
    }

    @Test
    fun `isRawOrIsoAvfCompatibleImage distinguishes raw block disks from qcow2 images`() {
        assertTrue(AvfVirtualMachineRunner.isRawOrIsoAvfCompatibleImage("/data/files/ubuntu.img", "IMG"))
        assertTrue(AvfVirtualMachineRunner.isRawOrIsoAvfCompatibleImage("/data/files/alpine.raw", "RAW"))
        assertTrue(AvfVirtualMachineRunner.isRawOrIsoAvfCompatibleImage("/data/files/debian.iso", "ISO"))
        assertFalse(AvfVirtualMachineRunner.isRawOrIsoAvfCompatibleImage("/data/files/win11.qcow2", "QCOW2"))
        assertFalse(AvfVirtualMachineRunner.isRawOrIsoAvfCompatibleImage("/data/files/disk.vmdk", "VMDK"))
        assertFalse(AvfVirtualMachineRunner.isRawOrIsoAvfCompatibleImage("/data/files/disk.vhdx", "VHDX"))
    }

    @Test
    fun `AvfLiveRuntimeCapability reflects granted permissions and wireless ADB readiness`() {
        val grantedAndAdb = AvfLiveRuntimeCapability(
            sdkInt = 36,
            hasManageVmPermission = true,
            hasCustomVmPermission = true,
            hasSystemFeatureAvf = true,
            hasVirtualMachineManagerClass = true,
            hasCustomImageConfigClass = true,
            capabilitiesMask = AvfVirtualMachineRunner.CAPABILITY_PROTECTED_VM,
            canRunProtectedVm = true,
            canRunNonProtectedVm = false,
            apexVmExists = true,
            apexCrosvmExists = true,
            isAdbPairedOrSaved = true,
            adbConnectEndpoint = "192.168.0.22:43169"
        )
        assertTrue(grantedAndAdb.isPermissionReady)
        assertTrue(grantedAndAdb.isAdbAvfReady)
        assertTrue(grantedAndAdb.isDirectOrAdbReady)
        assertEquals("AVF + ADB Ready", grantedAndAdb.shortChipBadge())
        assertTrue(grantedAndAdb.statusBadgeLabel().contains("Wireless ADB Ready"))

        val pkvmFull = grantedAndAdb.copy(
            capabilitiesMask = AvfVirtualMachineRunner.CAPABILITY_PROTECTED_VM or AvfVirtualMachineRunner.CAPABILITY_NON_PROTECTED_VM,
            canRunNonProtectedVm = true
        )
        assertEquals("AVF Active", pkvmFull.shortChipBadge())
        assertTrue(pkvmFull.statusBadgeLabel().contains("Unprotected + Protected"))

        val adbOnly = grantedAndAdb.copy(
            hasManageVmPermission = false,
            hasCustomVmPermission = false
        )
        assertFalse(adbOnly.isPermissionReady)
        assertTrue(adbOnly.isAdbAvfReady)
        assertTrue(adbOnly.isDirectOrAdbReady)
        assertEquals("ADB Ready", adbOnly.shortChipBadge())

        // Per-engine honest chip badges: Microdroid EL2 works on protected-only hosts while custom OSes route to QEMU
        assertEquals("EL2 Ready", grantedAndAdb.shortChipBadgeForEngine(VirtualizationEngineType.AVF_MICRODROID_EL2))
        assertEquals("ADB EL2 Ready", adbOnly.shortChipBadgeForEngine(VirtualizationEngineType.AVF_MICRODROID_EL2))
        assertEquals("pVM Only → QEMU", grantedAndAdb.shortChipBadgeForEngine(VirtualizationEngineType.AVF_CROSVM))
        assertEquals("pVM Only → QEMU", grantedAndAdb.shortChipBadgeForEngine(VirtualizationEngineType.AVF_FERROCHROME))
        assertEquals("pVM Only → QEMU", grantedAndAdb.shortChipBadgeForEngine(VirtualizationEngineType.GUNYAH))
        assertEquals("AVF Active", pkvmFull.shortChipBadgeForEngine(VirtualizationEngineType.AVF_CROSVM))
    }

    @Test
    fun `AvfDeviceCapability reports supported when permissions granted or wireless ADB paired`() {
        val capWithPerm = AvfDeviceCapability(
            sdkInt = 36,
            hasSystemFeatureAvf = true,
            hasVirtualMachineManagerClass = true,
            apexCrosvmExists = true,
            bundledCrosvmExists = false,
            kvmDeviceExists = false,
            kvmAccessible = false,
            pkvmSysfsDetected = false,
            hasManageVmPermission = true,
            hasCustomVmPermission = true,
            vmmCapabilitiesMask = 1,
            adbPaired = true
        )
        assertTrue(capWithPerm.isSupported)
        assertTrue(capWithPerm.toHumanReadableReport().contains("MANAGE_VM: GRANTED"))
        assertTrue(capWithPerm.toHumanReadableReport().contains("Wireless ADB: READY"))
    }

    @Test
    fun `all external engines are launch ready via bundled QEMU bridge`() {
        val tempNativeDir = kotlin.io.path.createTempDirectory("snapvm_all_engines_native").toFile()
        val tempFilesDir = kotlin.io.path.createTempDirectory("snapvm_all_engines_files").toFile()
        try {
            val fakeQemu = File(tempNativeDir, "libqemu-system-aarch64.so")
            val elfBytes = ByteArray(128).also {
                it[0] = 0x7F
                it[1] = 'E'.code.toByte()
                it[2] = 'L'.code.toByte()
                it[3] = 'F'.code.toByte()
            }
            fakeQemu.writeBytes(elfBytes)

            val allBridgeableEngines = listOf(
                VirtualizationEngineType.BOCHS,
                VirtualizationEngineType.EIGHTY_SIX_BOX,
                VirtualizationEngineType.PCEM,
                VirtualizationEngineType.DOSBOX_X,
                VirtualizationEngineType.TINYEMU,
                VirtualizationEngineType.CLOUD_HYPERVISOR,
                VirtualizationEngineType.FIRECRACKER
            )
            for (eng in allBridgeableEngines) {
                assertTrue(
                    "Engine $eng should be launch ready when QEMU runtime is bundled",
                    ExternalEngineBinaryLocator.isLaunchReady(tempNativeDir.absolutePath, tempFilesDir, eng)
                )
                assertEquals(
                    "Bundled (QEMU Bridge)",
                    ExternalEngineBinaryLocator.badgeLabelForEngine(tempNativeDir.absolutePath, tempFilesDir, eng)
                )
            }
        } finally {
            tempNativeDir.deleteRecursively()
            tempFilesDir.deleteRecursively()
        }
    }

    @Test
    fun `safe NSD callback executor runs active tasks and drops post-dispose tasks without throwing`() {
        val disposed = AtomicBoolean(false)
        val executor = SnapVmAdbBridge.createSafeCallbackExecutor(disposed)
        val ranCount = AtomicInteger(0)
        val latch = CountDownLatch(1)

        executor.execute {
            ranCount.incrementAndGet()
            latch.countDown()
        }
        assertTrue("Active NSD callback should run", latch.await(2, TimeUnit.SECONDS))
        assertEquals(1, ranCount.get())

        // Simulate AdbBridgeDialog dismissal (X or Back) followed by late NsdManager unregister callbacks
        disposed.set(true)
        repeat(10) {
            executor.execute { ranCount.incrementAndGet() }
        }
        Thread.sleep(50L)
        assertEquals("Disposed NSD callback executor must silently drop late tasks", 1, ranCount.get())
    }

    @Test
    fun `safe AVF callback executor drops late onStopped callbacks after stop without throwing`() {
        val activeFlag = AtomicBoolean(true)
        val executor = AvfVirtualMachineRunner.createSafeCallbackExecutor(activeFlag)
        val ranCount = AtomicInteger(0)
        val latch = CountDownLatch(1)

        executor.execute {
            ranCount.incrementAndGet()
            latch.countDown()
        }
        assertTrue("Active AVF callback should run", latch.await(2, TimeUnit.SECONDS))
        assertEquals(1, ranCount.get())

        // Simulate AVF VM stop followed by late Binder callback delivery
        activeFlag.set(false)
        repeat(10) {
            executor.execute { ranCount.incrementAndGet() }
        }
        Thread.sleep(50L)
        assertEquals("Stopped AVF callback executor must silently drop late tasks", 1, ranCount.get())
    }

    @Test
    fun `benign EDK2 ARM64 UEFI boot messages are not falsely flagged as runtime errors`() {
        assertTrue(QemuProcessManager.isBenignStderrWarning("Error: Image at 000FFC86000 start failed: Unsupported"))
        assertTrue(QemuProcessManager.isBenignStderrWarning("Error: Image at 000FFC0B000 start failed: Not Found"))
        assertTrue(QemuProcessManager.isBenignStderrWarning("Error: Image at 0017FDB6000 start failed: 00000001"))
        assertTrue(QemuProcessManager.isBenignStderrWarning("Error: Image at 0017FB5D000 start failed: Aborted"))
        assertTrue(QemuProcessManager.isBenignStderrWarning("Error: Image at 0017FA10000 start failed: Time out"))
        assertTrue(QemuProcessManager.isBenignStderrWarning("ConvertPages: failed to find range 10000000 - 1012BFFF"))
        assertTrue(QemuProcessManager.isBenignStderrWarning("ConvertPages: failed to find range 102000 - 102FFF"))

        // Real failures must still be reported as runtime errors
        assertFalse(QemuProcessManager.isBenignStderrWarning("qemu-system-aarch64: Failed to open disk image: Permission denied"))
        assertFalse(QemuProcessManager.isBenignStderrWarning("EGL_ERR: Failed to initialize VirGL renderer"))
    }

    @Test
    fun `sanitizeUnavailableHostForwardRules remaps busy port 3389 and drops fully blocked ports safely`() {
        val originalArgs = listOf(
            "/data/app/lib/arm64/libqemu-system-x86_64.so",
            "-netdev",
            "user,id=net0,ipv4=on,ipv6=off,hostfwd=tcp::2222-:22,hostfwd=tcp::3389-:3389,hostfwd=tcp::8080-:80",
            "-device",
            "e1000e,netdev=net0"
        )

        // Simulate port 3389 busy, 3390 free, 2222 & 8080 free
        val (remappedArgs, remapNotes) = QemuCommandBuilder.sanitizeUnavailableHostForwardRules(
            commandArgs = originalArgs,
            isPortAvailable = { _, _, port -> port != 3389 }
        )
        val netdevOpt = remappedArgs[remappedArgs.indexOf("-netdev") + 1]
        assertTrue("Free port 2222 must stay untouched", netdevOpt.contains("hostfwd=tcp::2222-:22"))
        assertTrue("Busy port 3389 must auto-remap to 3390", netdevOpt.contains("hostfwd=tcp:127.0.0.1:3390-:3389"))
        assertFalse("Busy port 3389 must not remain in -netdev", netdevOpt.contains("hostfwd=tcp::3389-:3389"))
        assertTrue("Free port 8080 must stay untouched", netdevOpt.contains("hostfwd=tcp::8080-:80"))
        assertEquals(1, remapNotes.size)

        // Simulate every candidate port busy — rule must be dropped cleanly so QEMU still boots
        val (droppedArgs, dropNotes) = QemuCommandBuilder.sanitizeUnavailableHostForwardRules(
            commandArgs = originalArgs,
            isPortAvailable = { _, _, _ -> false }
        )
        val droppedNetdev = droppedArgs[droppedArgs.indexOf("-netdev") + 1]
        assertFalse("All blocked hostfwd rules must be removed", droppedNetdev.contains("hostfwd="))
        assertTrue("Base SLIRP options must remain intact", droppedNetdev.startsWith("user,id=net0,ipv4=on,ipv6=off"))
        assertEquals(3, dropNotes.size)
    }

    @Test
    fun `windows 11 arm64 uses fast pauth-impdef cpu acpi and nvme scsi-cd under TCG while linux arm64 keeps cortex-a76`() {
        val win11Vm = VirtualMachineEntity(
            name = "Windows 11 ARM64",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "/data/files/disks/win11_arm64_root.qcow2",
            primaryImageName = "win11_arm64_root.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 64_000_000_000L,
            cpuModel = "SNAPDRAGON_X2_ELITE",
            cpuExtraFlags = "pmu=off",
            tcgTbSizeMb = 384,
            nativeSpeedMode = true
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = win11Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win11_arm64_root.qcow2",
            driverIsoPath = "/data/files/isos/win11_arm64.iso",
            uefiBiosPath = "/data/files/qemu-share/edk2-aarch64-code.fd",
            qemuShareDirPath = "/data/files/qemu-share",
            availableHostRamMb = 12288
        )
        val cpuArg = cmd[cmd.indexOf("-cpu") + 1]
        val machineArg = cmd[cmd.indexOf("-machine") + 1]
        val accelArg = cmd[cmd.indexOf("-accel") + 1]
        val fullCmd = cmd.joinToString(" ")
        assertEquals("max,pauth-impdef=on,sve=off,sme=off,lpa2=off,pmu=off", cpuArg)
        assertTrue("Win11 ARM64 requires acpi=on on virt machine (got $machineArg)", machineArg.contains("acpi=on"))
        assertTrue("Win11 ARM64 must attach NVMe namespace (got $fullCmd)", fullCmd.contains("nvme-ns"))
        assertTrue("Win11 ARM64 ISO must attach scsi-cd (got $fullCmd)", fullCmd.contains("scsi-cd"))
        assertTrue("Win11 ARM64 TCG should honor explicit tcgTbSizeMb=384 when configured (got $accelArg)", accelArg.contains("tb-size=384"))
        val autoTbCmd = QemuCommandBuilder.buildCommand(
            vm = win11Vm.copy(tcgTbSizeMb = 0),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win11_arm64_root.qcow2",
            uefiBiosPath = "/data/files/qemu-share/edk2-aarch64-code.fd",
            qemuShareDirPath = "/data/files/qemu-share",
            availableHostRamMb = 12288
        )
        assertTrue(
            "Win11 ARM64 TCG Auto mode should select 512 MB TB cache on 12GB host",
            autoTbCmd[autoTbCmd.indexOf("-accel") + 1].contains("tb-size=512")
        )
        val maxTbCmd = QemuCommandBuilder.buildCommand(
            vm = win11Vm.copy(tcgTbSizeMb = 1024),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win11_arm64_root.qcow2",
            uefiBiosPath = "/data/files/qemu-share/edk2-aarch64-code.fd",
            qemuShareDirPath = "/data/files/qemu-share",
            availableHostRamMb = 12288
        )
        assertTrue(
            "Win11 ARM64 TCG should allocate 1024 MB TB cache when explicitly selected on 12GB host",
            maxTbCmd[maxTbCmd.indexOf("-accel") + 1].contains("tb-size=1024")
        )

        // Even if an older saved VM had stale pauth-impdef=on, no duplicate flags are emitted
        val legacyCmd = QemuCommandBuilder.buildCommand(
            vm = win11Vm.copy(cpuExtraFlags = "pauth-impdef=on"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win11_arm64_root.qcow2",
            uefiBiosPath = "/data/files/qemu-share/edk2-aarch64-code.fd",
            qemuShareDirPath = "/data/files/qemu-share",
            availableHostRamMb = 12288
        )
        assertEquals("max,pauth-impdef=on,sve=off,sme=off,lpa2=off,pmu=off", legacyCmd[legacyCmd.indexOf("-cpu") + 1])

        // Linux ARM64 keeps fast cortex-a76,pmu=off without PAuth overhead
        val linuxArm64Cmd = QemuCommandBuilder.buildCommand(
            vm = win11Vm.copy(name = "Ubuntu ARM64", osFamily = "Linux"),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/ubuntu.qcow2",
            uefiBiosPath = "/data/files/qemu-share/edk2-aarch64-code.fd",
            qemuShareDirPath = "/data/files/qemu-share",
            availableHostRamMb = 12288
        )
        assertEquals("cortex-a76,pmu=off", linuxArm64Cmd[linuxArm64Cmd.indexOf("-cpu") + 1])

        assertTrue(AvfVirtualMachineRunner.shortFallbackReason("AVF crosvm requires a RAW/IMG/ISO block image (current disk is QCOW2)").contains("QCOW2"))
        assertTrue(AvfVirtualMachineRunner.shortFallbackReason("Host EL2 supports Protected Microdroid VMs only (CAPABILITY_NON_PROTECTED_VM=0)").contains("Microdroid-only"))
    }

    @Test
    fun `windows 10 x64 and x86 presets generate valid machine cpu and storage arguments`() {
        val win10X64 = QemuCommandBuilder.buildCommand(
            vm = VirtualMachineEntity(
                name = "Windows 10 x86_64 LTSC",
                osFamily = "Windows",
                engineType = VirtualizationEngineType.QEMU,
                architecture = QemuCommandBuilder.ARCH_X86_64,
                cpuCores = 6,
                ramLimitMb = 3072,
                primaryImageUri = "/data/files/disks/win10_x64.qcow2",
                primaryImageName = "win10_x64.qcow2",
                primaryImageFormat = "QCOW2",
                primaryImageSizeBytes = 48_000_000_000L,
                storageController = "nvme",
                cpuModel = "AUTO_FAST",
                vgaCard = "std",
                nicModel = "e1000e",
                nativeSpeedMode = true
            ),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win10_x64.qcow2",
            driverIsoPath = "/data/files/isos/win10_x64.iso",
            uefiBiosPath = "/data/files/qemu-share/edk2-x86_64-code.fd",
            qemuShareDirPath = "/data/files/qemu-share",
            availableHostRamMb = 12288
        )
        val x64Joined = win10X64.joinToString(" ")
        assertTrue("Win10 x64 NVMe should use q35 machine", win10X64[win10X64.indexOf("-machine") + 1].startsWith("q35"))
        assertTrue("Win10 x64 should include Hyper-V enlightenments", win10X64[win10X64.indexOf("-cpu") + 1].contains("hv-time"))
        assertTrue("Win10 x64 should attach nvme-ns", x64Joined.contains("nvme-ns"))

        val tempShareDir = java.nio.file.Files.createTempDirectory("snapvm_avf_bios_test").toFile()
        val tempBios256 = java.io.File(tempShareDir, "bios-256k.bin").apply { writeBytes(ByteArray(262_144)) }
        try {
            val win10I386 = QemuCommandBuilder.buildCommand(
                vm = VirtualMachineEntity(
                    name = "Windows 10 x86 32-bit",
                    osFamily = "Windows",
                    engineType = VirtualizationEngineType.QEMU,
                    architecture = QemuCommandBuilder.ARCH_I386,
                    cpuCores = 4,
                    ramLimitMb = 2048,
                    primaryImageUri = "/data/files/disks/win10_x86.qcow2",
                    primaryImageName = "win10_x86.qcow2",
                    primaryImageFormat = "QCOW2",
                    primaryImageSizeBytes = 32_000_000_000L,
                    bootloaderMode = "SEABIOS_LEGACY",
                    storageController = "ide",
                    cpuModel = "core2duo",
                    vgaCard = "std",
                    nicModel = "e1000",
                    nativeSpeedMode = true
                ),
                nativeLibraryDir = "/data/app/lib/arm64",
                kvmAccessible = false,
                primaryImagePath = "/data/files/disks/win10_x86.qcow2",
                driverIsoPath = "/data/files/isos/win10_x86.iso",
                uefiBiosPath = tempBios256.absolutePath,
                qemuShareDirPath = tempShareDir.absolutePath,
                availableHostRamMb = 12288
            )
            val i386Joined = win10I386.joinToString(" ")
            assertTrue("Win10 i386 should use pc (i440FX) machine", win10I386[win10I386.indexOf("-machine") + 1].startsWith("pc"))
            assertTrue("Win10 i386 should use core2duo CPU", win10I386[win10I386.indexOf("-cpu") + 1].startsWith("core2duo"))
            assertTrue("Win10 i386 should use SeaBIOS", i386Joined.contains("bios-256k.bin"))
        } finally {
            tempShareDir.deleteRecursively()
        }

        assertTrue(
            "Uefi CD boot prompt detector should recognize Press any key prompt",
            com.ruralerides.snapvm.engine.QemuProcessManager.isUefiCdBootPrompt("Press any key to boot from CD or DVD..")
        )
        assertTrue(
            "Removable boot line detector should catch EDK2 QEMU USB HARDDRIVE",
            com.ruralerides.snapvm.engine.QemuProcessManager.isUefiRemovableBootStartLine(
                "BdsDxe: starting Boot0001 \"UEFI QEMU QEMU USB HARDDRIVE 1\""
            )
        )
    }

    @Test
    fun `parseAdbVmInfoOutput does not misclassify pvm_supported=1 or Only protected VMs as non-protected`() {
        val sample = """
            === VM_INFO ===
            Only protected VMs are supported.
            Hypervisor version not set.
            /dev/kvm does not exist.
            Available OS list: ["microdroid"]
            === PROPS ===
            version=gunyah-1.0
            vm_supported=1
            pvm_supported=1
        """.trimIndent()
        val parsed = SnapVmAdbBridge.parseAdbVmInfoOutput(sample)
        assertFalse("Only protected VMs are supported must force nonPVM=false", parsed.supportsNonProtectedVm)
        assertTrue("Protected VMs must remain true", parsed.supportsProtectedVm)
        assertEquals("gunyah-1.0", parsed.hypervisorVersion)
        assertEquals(listOf("microdroid"), parsed.availableOsList)
    }

    @Test
    fun `selectPerformanceCpuMask unlocks all 8 Oryon cores on Snapdragon 8 Elite while isolating big cores on hybrid SoCs`() {
        val snapdragon8Elite = listOf(
            0 to 3_532_800L, 1 to 3_532_800L, 2 to 3_532_800L, 3 to 3_532_800L,
            4 to 3_532_800L, 5 to 3_532_800L, 6 to 4_473_600L, 7 to 4_473_600L
        )
        val (eliteCores, eliteMask) = com.ruralerides.snapvm.engine.ProcTelemetryReader.selectPerformanceCpuMask(
            snapdragon8Elite,
            minCoreCount = 5
        )
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7), eliteCores)
        assertEquals("0xff", eliteMask)

        val hybridBigLittle = listOf(
            0 to 1_804_800L, 1 to 1_804_800L, 2 to 1_804_800L, 3 to 1_804_800L,
            4 to 2_803_200L, 5 to 2_803_200L, 6 to 2_803_200L, 7 to 3_302_400L
        )
        val (hybridCores, hybridMask) = com.ruralerides.snapvm.engine.ProcTelemetryReader.selectPerformanceCpuMask(
            hybridBigLittle,
            minCoreCount = 4
        )
        assertEquals(listOf(4, 5, 6, 7), hybridCores)
        assertEquals("0xf0", hybridMask)
    }

    @Test
    fun `win11 oobelocal bypass command encodes every character cleanly to qcodes and autounattend sets NetworkLocation`() {
        val bypassCmd =
            """reg add HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\OOBE /v BypassNRO /t REG_DWORD /d 1 /f & start ms-cxh:localonly""" + "\n"
        for (ch in bypassCmd) {
            val mapped = com.ruralerides.snapvm.engine.QmpClient.charToQcodes(ch)
            assertTrue("Character '$ch' must map to a valid QEMU QKeyCode", mapped != null && mapped.isNotEmpty())
        }
        val xml = com.ruralerides.snapvm.engine.WindowsUnattendedIsoGenerator.buildAutounattendXml(
            com.ruralerides.snapvm.engine.WindowsUnattendedConfig(
                username = "SnapUser",
                bypassMicrosoftAccountOobe = true
            )
        )
        assertTrue(xml.contains("<NetworkLocation>Work</NetworkLocation>"))
        assertTrue(xml.contains("<SkipMachineOOBE>true</SkipMachineOOBE>"))
    }

    @Test
    fun `qemu disk creator maps img and raw conversion targets to distinct extensions and raw qemu format`() {
        assertEquals("img", com.ruralerides.snapvm.engine.QemuDiskCreator.targetExtensionForFormat("img"))
        assertEquals("img", com.ruralerides.snapvm.engine.QemuDiskCreator.targetExtensionForFormat("IMG"))
        assertEquals("raw", com.ruralerides.snapvm.engine.QemuDiskCreator.targetExtensionForFormat("raw"))
        assertEquals("vhd", com.ruralerides.snapvm.engine.QemuDiskCreator.targetExtensionForFormat("vpc"))
        assertEquals("qcow2", com.ruralerides.snapvm.engine.QemuDiskCreator.targetExtensionForFormat("qcow2"))

        assertEquals("raw", com.ruralerides.snapvm.engine.QemuDiskCreator.qemuFormatForTarget("img"))
        assertEquals("raw", com.ruralerides.snapvm.engine.QemuDiskCreator.qemuFormatForTarget("raw"))
        assertEquals("vpc", com.ruralerides.snapvm.engine.QemuDiskCreator.qemuFormatForTarget("vhd"))
        assertEquals("qcow2", com.ruralerides.snapvm.engine.QemuDiskCreator.qemuFormatForTarget("qcow2"))
    }

    @Test
    fun `avf wireless adb vm run config json includes mandatory platform_version and partitions`() {
        val vm = VirtualMachineEntity(
            id = 7,
            name = "AVF Guest",
            osFamily = "Linux",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "/data/local/tmp/root.img",
            primaryImageName = "root.img",
            primaryImageFormat = "IMG",
            primaryImageSizeBytes = 8_000_000_000L
        )
        val json = AvfVirtualMachineRunner.buildAdbVmRunConfigJson(
            vm = vm.copy(nativeSpeedMode = true, vGpuEnabled = true, enable3dAcceleration = true, virtioBalloonEnabled = true),
            primaryImagePath = "/data/local/tmp/root.img",
            driverIsoPath = null,
            effectiveBootloader = "/data/local/tmp/QEMU_EFI.fd",
            effectiveKernel = null,
            effectiveInitrd = null,
            isProtected = false
        )
        assertTrue(json.contains("\"platform_version\": \"~1.0\""))
        assertTrue(json.contains("\"partitions\": []"))
        assertTrue(json.contains("\"console_out\": true"))
        assertTrue(json.contains("\"connect_console\": true"))
        assertTrue(json.contains("\"cpu_topology\": \"match_host\""))
        assertTrue(json.contains("\"hugepages\": true"))
        assertTrue(json.contains("\"boost_uclamp\": true"))
        assertTrue(json.contains("\"balloon\": true"))
        assertTrue(json.contains("\"network\": true"))
        assertTrue(json.contains("\"input\":"))
        assertTrue(json.contains("\"touchscreen\": true"))
        assertTrue(json.contains("\"gpu\":"))
        assertTrue(json.contains("\"gfxstream\"") || json.contains("\"virglrenderer\""))

        val tcgMidRamCmd = QemuCommandBuilder.buildCommand(
            vm = vm.copy(
                osFamily = "Windows",
                name = "Windows 11 ARM64",
                nativeSpeedMode = true,
                tcgTbSizeMb = 936
            ),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win11.qcow2",
            uefiBiosPath = "/data/files/qemu-share/edk2-aarch64-code.fd",
            availableHostRamMb = 5200
        )
        val midAccel = tcgMidRamCmd[tcgMidRamCmd.indexOf("-accel") + 1]
        assertTrue("Expected tb-size=936 (not clamped to 512) when 5200 MB host RAM free, got $midAccel", midAccel.contains("tb-size=936"))
    }

    @Test
    fun `win11 max performance minimal hardware preset enables writeback aio threads 127_0_0_1 rdp bypass and strips idle devices`() {
        val preset = QemuCommandBuilder.VM_PRESETS.first { it.id == "WIN11_ARM64_MAX_PERF_MINIMAL" }
        assertTrue(preset.fastRdpMode)
        assertEquals("virtio-blk", preset.storageController)
        assertEquals("writeback", preset.diskCacheMode)
        assertEquals("threads", preset.diskAioMode)
        assertEquals("none", preset.usbController)
        assertEquals("none", preset.audioDevice)

        val vm = VirtualMachineEntity(
            name = preset.defaultVmName,
            osFamily = preset.osFamily,
            engineType = preset.engineType,
            architecture = preset.architecture,
            cpuCores = preset.recommendedCores,
            ramLimitMb = preset.recommendedRamMb,
            primaryImageUri = "/data/files/disks/win11_min.qcow2",
            primaryImageName = "win11_min.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 64_000_000_000L,
            vgaCard = preset.vgaCard,
            virglOpenGlEs = preset.virglOpenGlEs,
            enable3dAcceleration = preset.enable3dAcceleration,
            displayBackend = preset.displayBackend,
            storageController = preset.storageController,
            nicModel = preset.nicModel,
            usbController = preset.usbController,
            hidDeviceMode = preset.hidDeviceMode,
            performancePreset = preset.performancePreset,
            tcgTbSizeMb = preset.tcgTbSizeMb,
            diskCacheMode = preset.diskCacheMode,
            diskAioMode = preset.diskAioMode,
            ioThreadEnabled = preset.ioThreadEnabled,
            virtioMultiQueue = preset.virtioMultiQueue,
            virtioRngEnabled = preset.virtioRngEnabled,
            virtioBalloonEnabled = preset.virtioBalloonEnabled,
            audioDevice = preset.audioDevice,
            audioBackend = preset.audioBackend,
            cpuModel = preset.cpuModel,
            cpuExtraFlags = preset.cpuExtraFlags,
            nativeSpeedMode = true,
            fastRdpMode = preset.fastRdpMode,
            headlessNoVnc = preset.headlessNoVnc
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win11_min.qcow2",
            uefiBiosPath = "/data/files/qemu-share/edk2-aarch64-code.fd",
            qemuShareDirPath = "/data/files/qemu-share",
            availableHostRamMb = 12288
        )
        val joined = cmd.joinToString(" ")
        assertTrue("Max Perf must use virtio-blk-pci (got $joined)", joined.contains("virtio-blk-pci"))
        assertTrue("Max Perf must use cache=writeback (got $joined)", joined.contains("cache=writeback"))
        assertTrue("Max Perf must use aio=threads (got $joined)", joined.contains("aio=threads"))
        assertTrue("Max Perf must expose local 127.0.0.1:3389 RDP forward (got $joined)", joined.contains("hostfwd=tcp:127.0.0.1:3389-:3389"))
        assertFalse("Max Perf minimal hardware must strip qemu-xhci USB hub", joined.contains("qemu-xhci"))
        assertFalse("Max Perf minimal hardware must strip emulated intel-hda audio", joined.contains("intel-hda"))
        assertTrue("Default Fast RDP still retains VNC until headlessNoVnc enabled", cmd.contains("-vnc"))
    }

    @Test
    fun `headlessNoVnc omits vnc emits display none and keeps fast rdp bypass`() {
        val headlessVm = VirtualMachineEntity(
            name = "Windows 11 Headless RDP",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 6,
            ramLimitMb = 4096,
            primaryImageUri = "/data/files/disks/win11_headless.qcow2",
            primaryImageName = "win11_headless.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 64_000_000_000L,
            storageController = "virtio-blk",
            diskCacheMode = "writeback",
            diskAioMode = "threads",
            nicModel = "virtio-net-pci",
            usbController = "none",
            audioDevice = "none",
            audioBackend = "none",
            performancePreset = "MAX_PERF_MINIMAL",
            displayPort = 5902,
            fastRdpMode = true,
            headlessNoVnc = true
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = headlessVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win11_headless.qcow2",
            uefiBiosPath = "/data/files/qemu-share/edk2-aarch64-code.fd",
            qemuShareDirPath = "/data/files/qemu-share"
        )
        val joined = cmd.joinToString(" ")
        assertFalse("headlessNoVnc must omit -vnc to skip framebuffer encoding", cmd.contains("-vnc"))
        assertTrue("headlessNoVnc must emit -display none", joined.contains("-display none"))
        val expectedPort = QemuCommandBuilder.rdpHostPortForDisplayPort(5902)
        assertTrue(
            "headlessNoVnc must retain 127.0.0.1:$expectedPort RDP bridge (got $joined)",
            joined.contains("hostfwd=tcp:127.0.0.1:$expectedPort-:3389")
        )
    }

    @Test
    fun `extended gaming proot lkvm avf microdroid and sheepshaver engines integrate with bridge and helpers`() {
        val tempNativeDir = kotlin.io.path.createTempDirectory("snapvm_ext_engines_native").toFile()
        val tempFilesDir = kotlin.io.path.createTempDirectory("snapvm_ext_engines_files").toFile()
        val tempRootfsDir = kotlin.io.path.createTempDirectory("snapvm_proot_rootfs").toFile()
        try {
            val fakeQemu = File(tempNativeDir, "libqemu-system-aarch64.so")
            val elfBytes = ByteArray(128).also {
                it[0] = 0x7F
                it[1] = 'E'.code.toByte()
                it[2] = 'L'.code.toByte()
                it[3] = 'F'.code.toByte()
            }
            fakeQemu.writeBytes(elfBytes)

            val qemuBridgedEngines = listOf(
                VirtualizationEngineType.PROOT_LINUX,
                VirtualizationEngineType.AVF_MICRODROID_EL2,
                VirtualizationEngineType.LKVM,
                VirtualizationEngineType.SHEEPSHAVER
            )
            for (eng in qemuBridgedEngines) {
                assertTrue(
                    "New engine $eng must be launch-ready via smart auto-routing / QEMU bridge",
                    ExternalEngineBinaryLocator.isLaunchReady(tempNativeDir.absolutePath, tempFilesDir, eng)
                )
            }

            // Wine never uses QEMU system emulator: libqemu-system-aarch64.so alone must NOT make FEX_WINE_DXVK ready
            assertFalse(
                "FEX_WINE_DXVK must never rely on QEMU system binaries alone",
                ExternalEngineBinaryLocator.isLaunchReady(tempNativeDir.absolutePath, tempFilesDir, VirtualizationEngineType.FEX_WINE_DXVK)
            )
            // A shared library without PT_INTERP must be rejected (prevents exit code 139 SIGSEGV)
            File(tempNativeDir, "libbox64.so").writeBytes(elfBytes)
            assertFalse(
                "FEX_WINE_DXVK must reject non-executable ELF shared libs lacking PT_INTERP",
                ExternalEngineBinaryLocator.isLaunchReady(tempNativeDir.absolutePath, tempFilesDir, VirtualizationEngineType.FEX_WINE_DXVK)
            )
            // Valid ARM64 Android Bionic ELF64 PIE executable with PT_INTERP=/system/bin/linker64
            val interpPath = "/system/bin/linker64\u0000".toByteArray(Charsets.US_ASCII)
            val bionicArm64Elf = ByteArray(64 + 56 + interpPath.size)
            bionicArm64Elf[0] = 0x7F; bionicArm64Elf[1] = 'E'.code.toByte(); bionicArm64Elf[2] = 'L'.code.toByte(); bionicArm64Elf[3] = 'F'.code.toByte()
            bionicArm64Elf[4] = 2 // ELFCLASS64
            bionicArm64Elf[5] = 1 // ELFDATA2LSB
            java.nio.ByteBuffer.wrap(bionicArm64Elf).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                putShort(16, 3)   // ET_DYN (PIE executable)
                putShort(18, 183) // EM_AARCH64
                putLong(32, 64L)  // e_phoff = 64
                putShort(54, 56)  // e_phentsize = 56
                putShort(56, 1)   // e_phnum = 1
                // Program header 0: PT_INTERP (type = 3)
                putInt(64, 3)                      // p_type = PT_INTERP
                putLong(64 + 8, 120L)              // p_offset = 64 + 56
                putLong(64 + 32, interpPath.size.toLong()) // p_filesz
            }
            System.arraycopy(interpPath, 0, bionicArm64Elf, 120, interpPath.size)
            File(tempNativeDir, "libbox64.so").writeBytes(bionicArm64Elf)
            assertTrue(
                "FEX_WINE_DXVK must be launch-ready once runnable ARM64 Bionic Box64 binary exists",
                ExternalEngineBinaryLocator.isLaunchReady(tempNativeDir.absolutePath, tempFilesDir, VirtualizationEngineType.FEX_WINE_DXVK)
            )

            File(tempRootfsDir, "bin").mkdirs()
            File(tempRootfsDir, "bin/sh").writeText("#!/bin/sh\n")
            assertTrue(com.ruralerides.snapvm.engine.ProotNativeLinuxEngine.isLinuxRootfsDirectory(tempRootfsDir.absolutePath))

            val macVm = VirtualMachineEntity(
                name = "Mac OS 9.0.4",
                osFamily = "macOS",
                engineType = VirtualizationEngineType.SHEEPSHAVER,
                architecture = "ppc",
                cpuCores = 1,
                ramLimitMb = 512,
                primaryImageUri = "/data/files/macos9.img",
                primaryImageName = "macos9.img",
                primaryImageFormat = "IMG",
                primaryImageSizeBytes = 2_000_000_000L,
                displayResolution = "1024x768"
            )
            val prefs = com.ruralerides.snapvm.engine.SheepShaverPowerPcEngine().generateSheepShaverPrefs(
                vm = macVm,
                primaryImagePath = "/data/files/macos9.img",
                driverIsoPath = "/data/files/os9.iso",
                romPath = "/data/files/newworld86.rom",
                sharedFolderHostPath = "/sdcard/MacShare"
            )
            assertTrue(prefs.contains("disk /data/files/macos9.img"))
            assertTrue(prefs.contains("rom /data/files/newworld86.rom"))
            assertTrue(prefs.contains("extfs /sdcard/MacShare"))
            assertTrue(prefs.contains("screen win/1024/768"))
        } finally {
            tempNativeDir.deleteRecursively()
            tempFilesDir.deleteRecursively()
            tempRootfsDir.deleteRecursively()
        }
    }

    @Test
    fun `utm codec parses config plist generates valid bundle zip and reimports cleanly`() {
        val samplePlist = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <plist version="1.0">
            <dict>
                <key>Backend</key><string>QEMU</string>
                <key>Information</key>
                <dict>
                    <key>Name</key><string>Windows 11 ARM UTM</string>
                    <key>Notes</key><string>Imported from UTM</string>
                </dict>
                <key>System</key>
                <dict>
                    <key>Architecture</key><string>aarch64</string>
                    <key>CPUCount</key><integer>6</integer>
                    <key>MemorySize</key><integer>4096</integer>
                    <key>JITCacheSize</key><integer>768</integer>
                    <key>Target</key><string>virt</string>
                </dict>
                <key>QEMU</key>
                <dict>
                    <key>UEFIBoot</key><true/>
                    <key>Hypervisor</key><true/>
                    <key>RNGDevice</key><true/>
                    <key>TPMDevice</key><true/>
                </dict>
                <key>Displays</key>
                <array>
                    <dict>
                        <key>Hardware</key><string>virtio-ramfb</string>
                    </dict>
                </array>
                <key>Sound</key>
                <array>
                    <dict>
                        <key>Hardware</key><string>intel-hda</string>
                    </dict>
                </array>
                <key>Network</key>
                <array>
                    <dict>
                        <key>Mode</key><string>Emulated</string>
                        <key>Hardware</key><string>virtio-net-pci</string>
                    </dict>
                </array>
                <key>Drives</key>
                <array>
                    <dict>
                        <key>ImageName</key><string>win11_arm.qcow2</string>
                        <key>ImageType</key><string>Disk</string>
                        <key>Interface</key><string>NVMe</string>
                        <key>ReadOnly</key><false/>
                    </dict>
                </array>
            </dict>
            </plist>
        """.trimIndent()

        val parsed = com.ruralerides.snapvm.engine.UtmBundleCodec.parseConfigPlist(samplePlist)
        assertEquals("Windows 11 ARM UTM", parsed.name)
        assertEquals(QemuCommandBuilder.ARCH_AARCH64, parsed.architecture)
        assertEquals(6, parsed.cpuCores)
        assertEquals(4096, parsed.ramLimitMb)
        assertEquals(768, parsed.tcgTbSizeMb)
        assertTrue(parsed.uefiBoot)
        assertTrue(parsed.tpm2Enabled)
        assertEquals("virtio-gpu-pci", parsed.vgaHardware)
        assertEquals("intel-hda", parsed.soundHardware)
        assertEquals("virtio-net-pci", parsed.nicHardware)
        assertEquals("NVMe", parsed.drives.first().iface)

        val tempDir = kotlin.io.path.createTempDirectory("snapvm_utm_test").toFile()
        try {
            val zipOutFile = File(tempDir, "test_export.utm.zip")
            val sourceDisk = File(tempDir, "win11_arm.qcow2").apply {
                writeBytes(byteArrayOf(0x51, 0x46, 0x49, 0xFB.toByte(), 0x00, 0x00, 0x00, 0x03))
            }
            val vm = com.ruralerides.snapvm.engine.UtmBundleCodec.buildVmEntityFromUtm(
                config = parsed,
                fallbackName = "Windows 11 ARM UTM",
                extractedFiles = listOf(sourceDisk)
            )
            assertEquals(VirtualizationEngineType.UTM, vm.engineType)
            assertEquals("nvme", vm.storageController)
            assertEquals("Windows", vm.osFamily)

            sourceDisk.inputStream().use { diskStream ->
                zipOutFile.outputStream().use { fos ->
                    com.ruralerides.snapvm.engine.UtmBundleCodec.writeUtmZip(
                        outputStream = fos,
                        vm = vm,
                        diskInputStream = diskStream,
                        diskFileName = "win11_arm.qcow2",
                        diskTotalBytes = sourceDisk.length()
                    )
                }
            }

            val importDest = File(tempDir, "imported")
            val imported = zipOutFile.inputStream().use { fis ->
                com.ruralerides.snapvm.engine.UtmBundleCodec.importFromStream(
                    inputStream = fis,
                    archiveDisplayName = "test_export.utm.zip",
                    targetDir = importDest
                )
            }
            assertEquals("Windows 11 ARM UTM", imported.vm.name)
            assertEquals(VirtualizationEngineType.UTM, imported.vm.engineType)
            assertEquals("nvme", imported.vm.storageController)
            assertEquals(4096, imported.vm.ramLimitMb)
            assertTrue(File(imported.vm.primaryImageUri).exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `TouchInputCalibration maps oversized INTEGER_1X viewports, zoom pan offsets, scroll steps, and drift`() {
        // Oversized 1920x1080 framebuffer in 1080x1920 portrait container scales down safely to fit width
        val safe1x = TouchInputCalibration.computeDisplayViewportRect(
            canvasWidth = 1080f,
            canvasHeight = 1920f,
            fbWidth = 1920,
            fbHeight = 1080,
            scalingMode = ResolutionScalingMode.INTEGER_1X
        )
        assertEquals(1080f, safe1x.width, 0.5f)
        assertEquals(607.5f, safe1x.height, 0.5f)

        // Direct touch mapping with 2x zoom + calibration offset maps center accurately
        val (cx, cy) = TouchInputCalibration.mapCanvasPointToFramebuffer(
            touchX = 500f,
            touchY = 500f,
            canvasWidth = 1000f,
            canvasHeight = 1000f,
            fbWidth = 1000,
            fbHeight = 1000,
            scalingMode = ResolutionScalingMode.STRETCH_FILL,
            zoomScale = 2.0f,
            panX = 0f,
            panY = 0f,
            calibrationOffsetX = 12f,
            calibrationOffsetY = -8f
        )
        assertEquals(512, cx)
        assertEquals(492, cy)

        // Scroll quantization respects Natural Scrolling and 2.0x speed multiplier
        val (stepsNatural, remNatural) = TouchInputCalibration.computeScrollWheelSteps(
            accumulatedPx = 0f,
            deltaPx = 45f,
            density = 1f,
            scrollSpeedMultiplier = 2.0f,
            naturalScrolling = true
        )
        // stepPx = (20 * 1) / 2.0 = 10px, natural reverses 45f -> -45f => -4 clicks, -5f remainder
        assertEquals(-4, stepsNatural)
        assertEquals(-5f, remNatural, 0.01f)

        // Drift calibration clamps to [-48, +48]
        val (driftX, driftY) = TouchInputCalibration.computeDriftCalibrationOffset(
            targetX = 100f,
            targetY = 100f,
            tappedX = 200f,
            tappedY = 90f,
            padWidth = 400f,
            padHeight = 400f,
            fbWidth = 1280,
            fbHeight = 720
        )
        assertEquals(-48f, driftX, 0.01f)
        assertEquals(18f, driftY, 0.5f)
    }

    @Test
    fun `PointerAcceleration respects acceleration toggle and preserves subpixel remainders`() {
        val accelOn = PointerAcceleration(initialScale = 1.4f).apply { accelerationEnabled = true }
        val accelOff = PointerAcceleration(initialScale = 1.4f).apply { accelerationEnabled = false }

        // Fast swipe across 200px in 8ms -> ballistic gain should exceed flat 1.0x gain
        val (axFast, _) = accelOn.updateTrackpadDelta(
            dxPx = 200f,
            dyPx = 0f,
            density = 2.0f,
            fbWidth = 1280,
            fbHeight = 720,
            dtMs = 8L
        )
        val (lxFast, _) = accelOff.updateTrackpadDelta(
            dxPx = 200f,
            dyPx = 0f,
            density = 2.0f,
            fbWidth = 1280,
            fbHeight = 720,
            dtMs = 8L
        )
        assertTrue(axFast > lxFast)

        // Subpixel nudges accumulate until threshold crosses 1 pixel
        val fine = PointerAcceleration(initialScale = 1.0f)
        assertEquals(0f, fine.updateDx(0.4f), 0.001f)
        assertEquals(0f, fine.updateDx(0.4f), 0.001f)
        assertEquals(1f, fine.updateDx(0.4f), 0.001f)
    }

    @Test
    fun `UtmBundleCodec roundtrips PortForward TSO VirtFS WebDAV and parses live upstream release JSON`() {
        val baseVm = VirtualMachineEntity(
            id = 42,
            name = "UTM PortTest",
            engineType = VirtualizationEngineType.UTM,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            osFamily = "Linux",
            primaryImageUri = "/tmp/utm.qcow2",
            primaryImageName = "utm.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 10_000_000_000L,
            cpuCores = 4,
            ramLimitMb = 4096,
            portForwardRules = "tcp:127.0.0.1:3389-:3389,udp::5353-:5353",
            sharedFolderMode = "smb",
            fexTsoMode = "STRICT"
        )
        val plist = UtmBundleCodec.generateConfigPlist(baseVm)
        assertTrue(plist.contains("<key>PortForward</key>"))
        assertTrue(plist.contains("<string>WebDAV</string>"))
        assertTrue(plist.contains("<key>TSO</key>"))

        val parsed = UtmBundleCodec.parseConfigPlist(plist)
        assertTrue(parsed.tsoEnabled)
        assertEquals("smb", parsed.directoryShareMode)
        assertEquals(2, parsed.portForwardRules.size)
        assertEquals(3389, parsed.portForwardRules[0].hostPort)
        assertEquals("UDP", parsed.portForwardRules[1].protocol)

        val rebuiltVm = UtmBundleCodec.buildVmEntityFromUtm(
            config = parsed,
            fallbackName = "UTM PortTest",
            extractedFiles = emptyList()
        )
        assertEquals("STRICT", rebuiltVm.fexTsoMode)
        assertEquals("smb", rebuiltVm.sharedFolderMode)
        assertTrue(rebuiltVm.portForwardRules.contains("tcp:127.0.0.1:3389-:3389"))
        assertTrue(VirtualizationEngineType.isQemuBackedRuntime(VirtualizationEngineType.UTM))
    }

    @Test
    fun `Win7 Aero Special GPUs emit SVGA3D and VirGL WDDM driver profiles with local RDP 3389`() {
        val svgaWin7Vm = VirtualMachineEntity(
            id = 77,
            name = "Windows 7 Ultimate x64",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            osFamily = "Windows",
            primaryImageUri = "/tmp/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            cpuCores = 4,
            ramLimitMb = 4096,
            vgaCard = "win7-aero-svga3d",
            gpuAccelMode = "AERO_WDDM_3D",
            enable3dAcceleration = true,
            ethernetEnabled = true,
            nicModel = "e1000"
        )
        val svgaCmd = QemuCommandBuilder.buildCommand(
            vm = svgaWin7Vm,
            nativeLibraryDir = "/tmp/lib",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            qemuCapabilities = QemuCapabilities(supportedDisplayBackends = setOf("vnc"))
        ).joinToString(" ")
        assertTrue(svgaCmd.contains("vmware-svga,vgamem_mb=128"))
        assertFalse(svgaCmd.contains("virtio-gpu-gl-pci"))
        assertTrue(svgaCmd.contains("hostfwd=tcp:127.0.0.1:3389-:3389"))

        val virglWin7Vm = svgaWin7Vm.copy(
            vgaCard = "win7-aero-virgl",
            virglOpenGlEs = true,
            vGpuEnabled = true
        )
        val virglCmd = QemuCommandBuilder.buildCommand(
            vm = virglWin7Vm,
            nativeLibraryDir = "/tmp/lib",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            qemuCapabilities = QemuCapabilities(supportedDisplayBackends = setOf("vnc", "egl-headless"))
        ).joinToString(" ")
        assertTrue(virglCmd.contains("virtio-vga-gl"))
        assertTrue(virglCmd.contains("hostfwd=tcp:127.0.0.1:3389-:3389"))

        val svgaRecs = VmDriverManager.recommendedDriverIdsForVm(svgaWin7Vm)
        assertTrue(VmDriverPackageId.WIN7_AERO_VMWARE_WDDM_TOOLS in svgaRecs)
        assertTrue(VmDriverPackageId.VIRTUALBOX_GUEST_ADDITIONS_WIN7 in svgaRecs)

        val virglRecs = VmDriverManager.recommendedDriverIdsForVm(virglWin7Vm)
        assertTrue(VmDriverPackageId.WIN7_AERO_VIRGL_WDDM in virglRecs)
        assertTrue(VmDriverPackageId.MESA3D_AERO_DIRECTX_OPENGL in virglRecs)
    }

    @Test
    fun `protected AVF pVM catalog assets and presets are valid ARM64 HTTPS entries`() {
        val pvmAssets = com.ruralerides.snapvm.engine.VmAssetId.downloadableVmEntries.filter {
            it.category == com.ruralerides.snapvm.engine.VmAssetCategory.PROTECTED_AVF_PVM
        }
        assertEquals(4, pvmAssets.size)
        for (asset in pvmAssets) {
            assertTrue("Protected pVM asset ${asset.name} must be downloadable", asset.isDownloadableVm)
            assertEquals("aarch64", asset.targetArch)
            assertTrue("Default URL must use HTTPS (${asset.defaultUrl})", asset.defaultUrl.startsWith("https://"))
            asset.fallbackUrl?.let { fb ->
                assertTrue("Fallback URL must use HTTPS ($fb)", fb.startsWith("https://"))
            }
        }

        val presetIds = QemuCommandBuilder.VM_PRESETS.map { it.id }.toSet()
        assertTrue("AVF_PROTECTED_MICRODROID_EL2" in presetIds)
        assertTrue("AVF_PROTECTED_ALPINE_PVM" in presetIds)
        assertTrue("AVF_PROTECTED_UBUNTU_PVM" in presetIds)
        assertTrue("AVF_PROTECTED_DEBIAN_FERROCHROME" in presetIds)

        val microdroidPreset = QemuCommandBuilder.VM_PRESETS.first { it.id == "AVF_PROTECTED_MICRODROID_EL2" }
        assertEquals(0, microdroidPreset.recommendedDiskSizeGb)
        assertEquals(VirtualizationEngineType.AVF_MICRODROID_EL2, microdroidPreset.engineType)
    }

    @Test
    fun `unpackTarGzToDirectory extracts rootfs and ferrochrome disk payloads while blocking path traversal`() {
        val tempDir = kotlin.io.path.createTempDirectory("snapvm_pvm_targz_test").toFile()
        try {
            val archiveFile = File(tempDir, "test_pvm.tar.gz")
            java.util.zip.GZIPOutputStream(archiveFile.outputStream()).use { gz ->
                fun writeTarEntry(name: String, content: ByteArray, typeFlag: Char = '0') {
                    val header = ByteArray(512)
                    val nameBytes = name.toByteArray(Charsets.UTF_8)
                    System.arraycopy(nameBytes, 0, header, 0, minOf(nameBytes.size, 100))
                    val sizeOct = "%011o".format(content.size)
                    val sizeBytes = sizeOct.toByteArray(Charsets.US_ASCII)
                    System.arraycopy(sizeBytes, 0, header, 124, sizeBytes.size)
                    header[156] = typeFlag.code.toByte()
                    val ustar = "ustar".toByteArray(Charsets.US_ASCII)
                    System.arraycopy(ustar, 0, header, 257, ustar.size)
                    gz.write(header)
                    if (content.isNotEmpty()) {
                        gz.write(content)
                        val pad = (512 - (content.size % 512)) % 512
                        if (pad > 0) gz.write(ByteArray(pad))
                    }
                }

                writeTarEntry("bin/sh", "#!/bin/sh\necho ok\n".toByteArray())
                writeTarEntry("etc/os-release", "ID=alpine\nVERSION_ID=3.21.3\n".toByteArray())
                writeTarEntry("kernel", "ARM64_KERNEL_STUB".toByteArray())
                writeTarEntry("debian.img", ByteArray(4096) { 0x55 })
                writeTarEntry("../../evil_escape.txt", "blocked".toByteArray())
                // End-of-archive two 512-byte zero blocks
                gz.write(ByteArray(1024))
            }

            assertTrue(com.ruralerides.snapvm.engine.VmAssetDownloadManager.isGzipFile(archiveFile))
            val destDir = File(tempDir, "extracted")
            val result = com.ruralerides.snapvm.engine.VmAssetDownloadManager.unpackTarGzToDirectory(archiveFile, destDir)

            assertEquals(4, result.extractedFileCount)
            assertTrue(File(destDir, "bin/sh").exists())
            assertTrue(File(destDir, "etc/os-release").exists())
            assertEquals("debian.img", result.primaryDiskImage?.name)
            assertEquals("kernel", result.kernelFile?.name)
            assertFalse("Path traversal entry must never escape destDir", File(tempDir, "evil_escape.txt").exists())

            val resolved = com.ruralerides.snapvm.engine.VmAssetDownloadManager.resolveProtectedVmPrimaryTarget(
                filesDir = tempDir,
                assetId = com.ruralerides.snapvm.engine.VmAssetId.AVF_FERROCHROME_DEBIAN_PVM,
                downloadedFile = archiveFile
            )
            assertTrue(resolved.primaryPath.endsWith("debian.img"))
            assertEquals("IMG", resolved.format)
            assertFalse(resolved.isRootfsDirectory)
            assertTrue(resolved.kernelPath?.endsWith("kernel") == true)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `buildMicrodroidRunCommandFromHelp respects probed vm run-microdroid flags and rejects tar_gz or rootfs for raw AVF`() {
        assertFalse(AvfVirtualMachineRunner.isRawOrIsoAvfCompatibleImage("/data/pvm/alpine.tar.gz", "RAW"))
        assertFalse(AvfVirtualMachineRunner.isRawOrIsoAvfCompatibleImage("/data/pvm/alpine_dir", "ROOTFS"))

        val fullHelp = """
            vm-run-microdroid
            Run a microdroid VM
            OPTIONS:
                --protected            Run as protected VM
                --os <OS>              OS name (microdroid, microdroid_16k)
                --cpu-topology <TOPO>  one_cpu or match_host
                --hugepages            Use transparent hugepages
                --mem <MIB>            Memory in MiB
                --storage <PATH>       Path to storage image
                --debug <LEVEL>        none or full
        """.trimIndent()
        val fullCmd = AvfVirtualMachineRunner.buildMicrodroidRunCommandFromHelp(
            helpOutput = fullHelp,
            ramLimitMb = 2048,
            cpuCores = 4,
            nativeSpeedMode = true,
            isProtected = true,
            stagedStoragePath = "/data/local/tmp/snapvm_avf/storage.img",
            osName = "microdroid_16k"
        )
        assertTrue(fullCmd.contains("--protected"))
        assertTrue(fullCmd.contains("--os microdroid_16k"))
        assertTrue(fullCmd.contains("--cpu-topology match_host"))
        assertTrue(fullCmd.contains("--hugepages"))
        assertTrue(fullCmd.contains("--mem 2048"))
        assertTrue(fullCmd.contains("--storage /data/local/tmp/snapvm_avf/storage.img"))
        assertTrue(fullCmd.contains("--debug full"))

        val minimalHelp = "OPTIONS: --protected --mem <MIB> --debug <LEVEL>"
        val minimalCmd = AvfVirtualMachineRunner.buildMicrodroidRunCommandFromHelp(
            helpOutput = minimalHelp,
            ramLimitMb = 1024,
            cpuCores = 4,
            nativeSpeedMode = true,
            isProtected = true,
            stagedStoragePath = "/data/local/tmp/snapvm_avf/storage.img",
            osName = "microdroid_16k"
        )
        assertTrue(minimalCmd.contains("--protected"))
        assertTrue(minimalCmd.contains("--mem 1024"))
        assertFalse("Unsupported --os flag must be omitted", minimalCmd.contains("--os"))
        assertFalse("Unsupported --storage flag must be omitted", minimalCmd.contains("--storage"))
        assertFalse("Unsupported --hugepages flag must be omitted", minimalCmd.contains("--hugepages"))
    }

    @Test
    fun `Microdroid EL2 Box64 Wine preset and SnapVM Cyber Wine theme wallpaper and software provisioner work cleanly`() {
        val preset = QemuCommandBuilder.VM_PRESETS.firstOrNull {
            it.id == com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.PRESET_ID_MICRODROID_BOX64_WINE
        }
        assertTrue("AVF_MICRODROID_EL2_BOX64_WINE preset must exist", preset != null)
        assertEquals("Wine: SnapVM Cyber (Box64 / FEXCore)", preset!!.title)
        assertEquals(VirtualizationEngineType.FEX_WINE_DXVK, preset.engineType)
        assertEquals(com.ruralerides.snapvm.ui.theme.OsVisualTheme.SNAPVM_CYBER, preset.recommendedOsTheme)
        assertEquals("ZINK_TURNIP", preset.gpuAccelMode)

        // Verify per-Windows-version real 3D GPU truth matrix vs QEMU 2D-only vmware-svga
        assertTrue(QemuCommandBuilder.WINDOWS_VERSION_GPU_MATRIX.size >= 4)
        assertFalse(QemuCommandBuilder.gpuFirmwareDriverProfile("vmware-svga").supportsHardware3d)
        assertFalse(QemuCommandBuilder.gpuFirmwareDriverProfile("vmware-svga-3d").supportsHardware3d)
        assertFalse(QemuCommandBuilder.gpuFirmwareDriverProfile("win7-aero-svga3d").supportsHardware3d)
        assertTrue(QemuCommandBuilder.gpuFirmwareDriverProfile("win7-aero-virgl").supportsHardware3d)
        assertTrue(QemuCommandBuilder.gpuFirmwareDriverProfile("virtio-vga-gl").supportsHardware3d)
        assertTrue(QemuCommandBuilder.gpuFirmwareDriverProfile("virtio-vga-venus").supportsHardware3d)

        // Verify Windows 7 VirGL 3D emits real virtio-vga-gl + pure usb-tablet (no conflicting virtio-tablet-pci) + shared VNC
        val win7Real3dVm = VirtualMachineEntity(
            name = "Windows 7 Real 3D x64",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            osFamily = "Windows",
            primaryImageUri = "/tmp/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            cpuCores = 4,
            ramLimitMb = 4096,
            vgaCard = "win7-aero-virgl",
            vGpuEnabled = true,
            virglOpenGlEs = true,
            enable3dAcceleration = true,
            gpuAccelMode = "VIRGL_OPENGL_ES",
            displayBackend = QemuCommandBuilder.DISPLAY_VNC,
            useUnixSocketVnc = false,
            hidDeviceMode = "VIRTIO_AND_USB"
        )
        val win7Real3dCmd = QemuCommandBuilder.buildCommand(
            vm = win7Real3dVm,
            nativeLibraryDir = "/tmp/lib",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            qemuCapabilities = QemuCapabilities(supportedDisplayBackends = setOf("vnc", "egl-headless"))
        ).joinToString(" ")
        assertTrue("Win7 Real 3D must emit virtio-vga-gl", win7Real3dCmd.contains("virtio-vga-gl"))
        assertTrue("Win7 Real 3D must emit egl-headless,gl=on", win7Real3dCmd.contains("egl-headless,gl=on"))
        assertTrue("Win7 Real 3D must use piix3-usb-uhci for inbox tablet support", win7Real3dCmd.contains("piix3-usb-uhci"))
        assertTrue("Windows guests must emit usb-tablet", win7Real3dCmd.contains("usb-tablet"))
        assertFalse("Windows guests must NOT emit conflicting virtio-tablet-pci", win7Real3dCmd.contains("virtio-tablet-pci"))
        assertTrue("VNC must always enable share=force-shared for external viewers", win7Real3dCmd.contains("share=force-shared"))

        val env = com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.buildBox64WineEl2Environment(6, "1280x720")
        assertEquals("1", env["BOX64_DYNAREC"])
        assertEquals("llvmpipe", env["GALLIUM_DRIVER"])
        assertEquals("1", env["LIBGL_ALWAYS_SOFTWARE"])
        assertEquals("6", env["LP_NUM_THREADS"])
        assertEquals("SNAPVM_CYBER", env["SNAPVM_THEME"])

        val bmpBytes = com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.generateSnapVmCyberWallpaperBmp(160, 90)
        assertTrue(bmpBytes.size > 54)
        assertEquals('B'.code.toByte(), bmpBytes[0])
        assertEquals('M'.code.toByte(), bmpBytes[1])

        val tempDir = kotlin.io.path.createTempDirectory("snapvm_wine_provision_test").toFile()
        try {
            val vm = VirtualMachineEntity(
                id = 77,
                name = "Microdroid EL2 (Box64 + Wine)",
                osFamily = "Microdroid",
                engineType = VirtualizationEngineType.AVF_MICRODROID_EL2,
                architecture = QemuCommandBuilder.ARCH_AARCH64,
                cpuCores = 6,
                ramLimitMb = 2048,
                primaryImageUri = "",
                primaryImageName = "microdroid.img",
                primaryImageFormat = "IMG",
                primaryImageSizeBytes = 0L,
                customCliFlags = "--box64-wine --gallium=llvmpipe"
            )
            assertTrue(com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.isBox64WineEl2Profile(vm))

            // Stage a sample downloaded Windows installer in filesDir/vm_software/vm_77/
            val vmSoftDir = File(File(tempDir, "vm_software"), "vm_77").apply { mkdirs() }
            File(vmSoftDir, "7z2409-x64.exe").writeBytes(ByteArray(2048) { 0x4D })

            val provision = com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.provisionSnapVmWineThemeAndSoftware(
                filesDir = tempDir,
                vm = vm
            )
            assertTrue(provision.themeRegFile.exists())
            assertTrue(provision.themeRegFile.readText().contains("REGEDIT4"))
            assertTrue(provision.themeRegFile.readText().contains("snapvm_cyber_wallpaper.bmp"))
            assertTrue(provision.wallpaperBmpFile.exists())
            assertTrue(File(provision.softwareHubDir, "7z2409-x64.exe").exists())
            assertTrue(File(provision.softwareHubDir, "SnapVM_Software_Hub.bat").exists())
            assertTrue(File(provision.desktopDir, "SnapVM_Software_Hub.bat").exists())

            val bootstrap = com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.generateMicrodroidEl2BootstrapScript(
                vm = vm,
                rootfsMountSource = "/data/local/tmp/snapvm_avf/alpine_rootfs",
                box64WineEnabled = true
            )
            assertTrue(bootstrap.contains("VSOCK-LISTEN:7890"))
            assertTrue(bootstrap.contains("GALLIUM_DRIVER=\"llvmpipe\""))
            assertTrue(bootstrap.contains("snapvm_cyber_theme.reg"))
            assertTrue(bootstrap.contains("libx264"))

            val compatSoft = com.ruralerides.snapvm.engine.VmSoftwareManager.compatibleSoftwareForVm(vm)
            assertTrue(compatSoft.contains(com.ruralerides.snapvm.engine.VmSoftwarePackageId.SEVEN_ZIP_WIN_X64))
            assertTrue(compatSoft.contains(com.ruralerides.snapvm.engine.VmSoftwarePackageId.NOTEPAD_PLUS_PLUS_X64))
            val recSoft = com.ruralerides.snapvm.engine.VmSoftwareManager.recommendedSoftwareIdsForVm(vm)
            assertTrue(recSoft.contains(com.ruralerides.snapvm.engine.VmSoftwarePackageId.SEVEN_ZIP_WIN_X64))
        } finally {
            com.ruralerides.snapvm.engine.WineContainerConfigStore.deleteDirectorySymlinkSafe(tempDir)
        }
    }

    @Test
    fun `HardwareH264DisplayBridge extractAnnexBNalUnits parses SPS PPS IDR and non-IDR slice NAL units`() {
        val stream = byteArrayOf(
            // 4-byte start code + SPS (NAL type 7 -> 0x67)
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1F,
            // 4-byte start code + PPS (NAL type 8 -> 0x68)
            0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte(),
            // 3-byte start code + IDR keyframe (NAL type 5 -> 0x65)
            0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte(), 0x21,
            // 4-byte start code + non-IDR slice (NAL type 1 -> 0x41)
            0x00, 0x00, 0x00, 0x01, 0x41, 0x9A.toByte(), 0x22
        )
        val units = com.ruralerides.snapvm.engine.HardwareH264DisplayBridge.extractAnnexBNalUnits(stream)
        assertEquals(4, units.size)
        assertTrue(units[0].isSps)
        assertTrue(units[1].isPps)
        assertTrue(units[2].isIdrKeyframe)
        assertTrue(units[3].isNonIdrSlice)
        assertTrue(units.all { it.isConfigOrFrame })
    }

    @Test
    fun `WineContainerConfigStore detects Wine containers and builds Winlator runtime environment`() {
        val wineVm = VirtualMachineEntity(
            id = 42,
            name = "Wine: 3D Gaming",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.FEX_WINE_DXVK,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "",
            primaryImageName = "Wine 9.0 Environment",
            primaryImageFormat = "ROOTFS",
            primaryImageSizeBytes = 0L,
            wineEnvironmentType = "GAMING",
            vmFolderTag = "Wine Containers"
        )
        val qemuVm = wineVm.copy(
            id = 43,
            name = "Windows 11 x64",
            engineType = VirtualizationEngineType.QEMU,
            primaryImageName = "win11.qcow2",
            primaryImageFormat = "QCOW2",
            wineEnvironmentType = "",
            vmFolderTag = "Desktop"
        )
        assertTrue(com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(wineVm))
        assertFalse(com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(qemuVm))

        val preset = com.ruralerides.snapvm.engine.WineContainerConfig.presetFor(
            containerId = 42,
            name = "Winlator Gaming Test",
            envType = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING
        ).copy(
            dxWrapper = com.ruralerides.snapvm.engine.WineDxWrapperOption.VKD3D_PROTON,
            box64Preset = com.ruralerides.snapvm.engine.WinlatorBox64Preset.UNITY,
            gpuSpoofCardId = "RTX_4060",
            videoMemorySizeMb = 8192,
            showFpsOverlay = true,
            customEnvVars = linkedMapOf("DXVK_FRAME_RATE" to "60", "CUSTOM_TEST_KEY" to "1")
        )

        val tempDir = kotlin.io.path.createTempDirectory("snapvm_wine_cfg_test").toFile()
        try {
            val env = preset.buildRuntimeEnvironment(
                baseEnv = linkedMapOf(),
                cacheDir = File(tempDir, "cache"),
                nativeLibraryDir = "/data/app/lib/arm64"
            )
            assertEquals("0", env["BOX64_DYNAREC_BIGBLOCK"])
            assertEquals("1", env["BOX64_DYNAREC_STRONGMEM"])
            assertTrue(env["WINEDLLOVERRIDES"].orEmpty().contains("d3d12"))
            assertEquals("1", env["CUSTOM_TEST_KEY"])
            assertTrue(env["DXVK_HUD"].orEmpty().contains("fps"))
            assertEquals("NVIDIA GeForce RTX 4060", preset.gpuSpoofCard().name)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `QemuCommandBuilder avoids egl-headless crash when host Android has no accessible DRM render node`() {
        val win7VirglVm = VirtualMachineEntity(
            name = "Windows 7 Aero 3D",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "/data/files/disks/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            vgaCard = "win7-aero-virgl",
            enable3dAcceleration = true,
            virglOpenGlEs = true,
            gpuAccelMode = "VIRGL_OPENGL_ES"
        )
        val androidNoDrmCaps = QemuCapabilities(
            supportedDisplayBackends = setOf("vnc", "egl-headless", "none"),
            probeSucceeded = true,
            hasDrmRenderNode = false
        )
        assertFalse("supportsEglHeadless must be false when no /dev/dri/renderD* is accessible", androidNoDrmCaps.supportsEglHeadless)

        val safeCmd = QemuCommandBuilder.buildCommand(
            vm = win7VirglVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/win7.qcow2",
            qemuCapabilities = androidNoDrmCaps
        )
        assertFalse("Must NOT emit egl-headless,gl=on without DRM render node", safeCmd.contains("egl-headless,gl=on"))
        assertFalse("Must NOT emit virtio-vga-gl without DRM render node", safeCmd.any { it.startsWith("virtio-vga-gl") })
        assertTrue("Must gracefully fall back to virtio-vga", safeCmd.any { it.startsWith("virtio-vga,") })

        val missingDriDir = File("/nonexistent_snapvm_dri_dir_12345")
        assertFalse(QemuCommandBuilder.hasAccessibleDrmRenderNode(missingDriDir))
    }

    @Test
    fun `Wine on-demand packs use official upstream HTTPS installers with zero exe or msi bundled in APK assets`() {
        // Verify APK assets directory contains zero proprietary .exe or .msi installers
        // (allow only the first-party open-source CI-compiled qemu/display helpers).
        val allowedFirstPartyHelpers = setOf(
            "qemu/display/snapvm_res.exe",
            "qemu/display/SnapVMStudio.exe",
            "qemu/display/SnapVMStudio_x86.exe"
        )
        val assetsDir = File("src/main/assets")
        if (assetsDir.exists()) {
            val bundledBinaries = assetsDir.walkTopDown()
                .filter { file ->
                    file.isFile &&
                        (file.name.endsWith(".exe", ignoreCase = true) || file.name.endsWith(".msi", ignoreCase = true)) &&
                        file.relativeTo(assetsDir).invariantSeparatorsPath !in allowedFirstPartyHelpers
                }
                .toList()
            assertTrue(
                "APK assets must NEVER bundle proprietary .exe or .msi installers; found: ${bundledBinaries.map { it.relativeTo(assetsDir).invariantSeparatorsPath }}",
                bundledBinaries.isEmpty()
            )
        }

        // Verify Steam is wired to official Valve CDN SteamSetup.exe and included in Gaming pack
        val steam = com.ruralerides.snapvm.engine.VmSoftwarePackageId.STEAM_CLIENT_WIN
        assertEquals("SteamSetup.exe", steam.fileName)
        assertTrue(steam.primaryUrl.startsWith("https://cdn.fastly.steamstatic.com/"))
        assertTrue(steam.primaryUrl.endsWith("SteamSetup.exe"))
        assertTrue(steam in com.ruralerides.snapvm.engine.VmSoftwareManager.WINE_GAMING_STEAM_ON_DEMAND_PACK)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.VCREDIST_AIO_WIN in com.ruralerides.snapvm.engine.VmSoftwareManager.WINE_GAMING_STEAM_ON_DEMAND_PACK)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.WINE_MONO_RUNTIME in com.ruralerides.snapvm.engine.VmSoftwareManager.WINE_PRODUCTIVITY_ON_DEMAND_PACK)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.ONLYOFFICE_WIN_X64 in com.ruralerides.snapvm.engine.VmSoftwareManager.WINE_PRODUCTIVITY_ON_DEMAND_PACK)

        // Verify all 3 branded Wine themes produce distinct registry palettes + dark mode
        val cyberReg = com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.generateSnapVmWineThemeReg("SNAPVM_CYBER")
        val emeraldReg = com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.generateSnapVmWineThemeReg("SNAPVM_EMERALD_PRO")
        val arenaReg = com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.generateSnapVmWineThemeReg("SNAPVM_ARENA_GAMING")
        assertTrue(cyberReg.contains("AppsUseLightTheme"))
        assertTrue(cyberReg.contains("\"ActiveTitle\"=\"0 184 212\""))
        assertTrue(emeraldReg.contains("\"ActiveTitle\"=\"13 148 136\""))
        assertTrue(arenaReg.contains("\"ActiveTitle\"=\"56 189 248\""))

        // Verify Productivity & Steam Gaming runtime env vars + Lord Bradley Callison branding
        val tempDir = kotlin.io.path.createTempDirectory("snapvm_wine_suites_test").toFile()
        try {
            val prodCfg = com.ruralerides.snapvm.engine.WineContainerConfig.presetFor(
                containerId = 801,
                name = "Productivity Studio",
                envType = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.SOFTWARE
            )
            val prodEnv = prodCfg.buildRuntimeEnvironment(linkedMapOf(), File(tempDir, "cache1"), "/data/app/lib/arm64")
            assertEquals("1", prodEnv["ELECTRON_DISABLE_GPU"])
            assertEquals("windows", prodEnv["QT_QPA_PLATFORM"])
            assertEquals("1", prodEnv["WINE_LARGE_ADDRESS_AWARE"])
            assertTrue(prodEnv["WINEDLLOVERRIDES"].orEmpty().contains("msvcp140"))
            assertTrue(prodEnv["SNAPVM_WINE_BRAND"].orEmpty().contains("Lord Bradley Callison"))

            val gameCfg = com.ruralerides.snapvm.engine.WineContainerConfig.presetFor(
                containerId = 802,
                name = "Steam Arena",
                envType = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING
            ).copy(dxWrapper = com.ruralerides.snapvm.engine.WineDxWrapperOption.VKD3D_PROTON)
            val gameEnv = gameCfg.buildRuntimeEnvironment(linkedMapOf(), File(tempDir, "cache2"), "/data/app/lib/arm64")
            assertEquals("1", gameEnv["BOX64_MMAP32"])
            assertEquals("1", gameEnv["BOX64_AVX"])
            assertEquals("1", gameEnv["WINE_SIMULATE_WRITECOPY"])
            assertTrue(gameEnv["SNAPVM_STEAM_CEF_ARGS"].orEmpty().contains("-no-cef-sandbox"))
            assertTrue(gameEnv["VKD3D_CONFIG"].orEmpty().contains("dxr11"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `AvfVirtualMachineRunner clamps AVF guest RAM safely against available host memory`() {
        // On an 8 GB phone with 3000 MB free, requesting 6144 MB clamps to 60% = 1800 MB (4 MB aligned)
        val clamped = com.ruralerides.snapvm.engine.AvfVirtualMachineRunner.computeSafeAvfMemoryMb(
            requestedMb = 6144,
            availHostRamMb = 3000L
        )
        assertEquals(1800, clamped)
        assertEquals(0, clamped % 4)

        // When plenty of host RAM is available (10000 MB free), requested 4096 MB is preserved
        assertEquals(
            4096,
            com.ruralerides.snapvm.engine.AvfVirtualMachineRunner.computeSafeAvfMemoryMb(4096, 10000L)
        )
        // Minimum clamp to 256 MB
        assertEquals(
            256,
            com.ruralerides.snapvm.engine.AvfVirtualMachineRunner.computeSafeAvfMemoryMb(128, 4096L)
        )
    }

    @Test
    fun `Wine download asset uses verified Android Bionic Proton URLs and never legacy broken glibc URL`() {
        val wineAsset = com.ruralerides.snapvm.engine.VmAssetId.WINE_BOX64_MINIMAL_ROOTFS
        assertTrue(
            "Primary Wine download URL must use verified Android Bionic Proton archive, got ${wineAsset.defaultUrl}",
            wineAsset.defaultUrl.contains("Proton.9.0-x86_64.wcp")
        )
        assertFalse(
            "Primary Wine URL must not use broken glibc wine-9.21-amd64-wow64.tar.xz",
            wineAsset.defaultUrl.contains("wine-9.21-amd64-wow64.tar.xz")
        )
        val fallback = wineAsset.fallbackUrl.orEmpty()
        assertFalse(
            "Proton 10 / 9.0 fallback URL must never point to Proton 11, got $fallback",
            fallback.contains("11.0") || fallback.contains("proton-11", ignoreCase = true)
        )
        assertFalse(
            "Fallback Wine URL must not use broken glibc wine-9.21-amd64-wow64.tar.xz",
            fallback.contains("wine-9.21-amd64-wow64.tar.xz")
        )
    }

    @Test
    fun `Wine exposes 6 game controllers 6 environments 9 GPU drivers 8 DX wrappers and expanded official software packs`() {
        // 6 real game controller profiles with distinct VID:PID & runtime env vars
        val controllers = com.ruralerides.snapvm.engine.WineGameControllerProfile.entries
        assertEquals(6, controllers.size)
        assertEquals(6, controllers.map { "${it.vendorIdHex}:${it.productIdHex}" }.toSet().size)

        val tempDir = kotlin.io.path.createTempDirectory("snapvm_controllers_test").toFile()
        try {
            for (ctrl in controllers) {
                val cfg = com.ruralerides.snapvm.engine.WineContainerConfig.presetFor(
                    containerId = 500 + ctrl.ordinal,
                    name = "Controller ${ctrl.label}",
                    envType = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING
                ).copy(
                    gameControllerProfile = ctrl,
                    controllerDeadzonePercent = 12,
                    controllerRumbleEnabled = true,
                    autoShowTouchGamepadOverlay = true,
                    fpsLimit = 60
                )
                val env = cfg.buildRuntimeEnvironment(linkedMapOf(), File(tempDir, "c_${ctrl.ordinal}"), "/data/app/lib/arm64")
                assertEquals(ctrl.id, env["SNAPVM_WINE_CONTROLLER_ID"])
                assertEquals("${ctrl.vendorIdHex}:${ctrl.productIdHex}", env["SNAPVM_WINE_CONTROLLER_VID_PID"])
                assertEquals(ctrl.driverType, env["SNAPVM_WINE_CONTROLLER_DRIVER"])
                assertEquals("12", env["SDL_JOYSTICK_DEADZONE_PCT"])
                assertEquals("1", env["SDL_HAPTIC_ENABLED"])
                assertEquals("60", env["DXVK_FRAME_RATE"])
                assertEquals("1", env["SNAPVM_TOUCH_GAMEPAD_OVERLAY"])
            }
        } finally {
            tempDir.deleteRecursively()
        }

        // 6 Wine environments, 9 GPU drivers, 8 DX wrappers
        val envs = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.entries
        assertEquals(6, envs.size)
        assertEquals(9, com.ruralerides.snapvm.engine.WineGraphicsDriverOption.entries.size)
        assertEquals(8, com.ruralerides.snapvm.engine.WineDxWrapperOption.entries.size)

        // Expanded on-demand official software packs for all 6 environments
        for (envType in envs) {
            val pack = com.ruralerides.snapvm.engine.VmSoftwareManager.starterPackForEnvironment(envType)
            assertTrue("Environment $envType must have an on-demand starter pack", pack.isNotEmpty())
            for (pkg in pack) {
                assertTrue(
                    "Package ${pkg.name} must use live HTTPS URL (got ${pkg.primaryUrl})",
                    pkg.primaryUrl.startsWith("https://")
                )
            }
        }
        val gamingPack = com.ruralerides.snapvm.engine.VmSoftwareManager.WINE_GAMING_STEAM_ON_DEMAND_PACK
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.STEAM_CLIENT_WIN in gamingPack)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.HEROIC_GAMES_LAUNCHER_WIN in gamingPack)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.PLAYNITE_GAME_LAUNCHER_WIN in gamingPack)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.DISCORD_DESKTOP_WIN in gamingPack)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.DIRECTX_END_USER_RUNTIME in gamingPack)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.RETROARCH_WIN_X64 in gamingPack)

        val prodPack = com.ruralerides.snapvm.engine.VmSoftwareManager.WINE_PRODUCTIVITY_ON_DEMAND_PACK
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.ONLYOFFICE_WIN_X64 in prodPack)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.LIBREOFFICE_WIN_X64 in prodPack)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.THUNDERBIRD_WIN_X64 in prodPack)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.DOTNET_DESKTOP_8_WIN_X64 in prodPack)

        val devPack = com.ruralerides.snapvm.engine.VmSoftwareManager.WINE_DEVELOPER_IDE_ON_DEMAND_PACK
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.VSCODE_WIN_X64 in devPack)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.GIT_FOR_WINDOWS_X64 in devPack)

        val creativePack = com.ruralerides.snapvm.engine.VmSoftwareManager.WINE_CREATIVE_STUDIO_ON_DEMAND_PACK
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.GIMP_WIN_X64 in creativePack)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.BLENDER_WIN_X64 in creativePack)
        assertTrue(com.ruralerides.snapvm.engine.VmSoftwarePackageId.KRITA_WIN_X64 in creativePack)
    }

    @Test
    fun `WineDeviceAutoDetector selects optimal drivers DX wrappers and VRAM per host GPU hardware profile`() {
        fun sampleProfile(
            gpu: com.ruralerides.snapvm.engine.HostGpuFamily,
            ramTier: com.ruralerides.snapvm.engine.HostRamTier,
            totalRamMb: Long
        ) = com.ruralerides.snapvm.engine.DeviceHardwareProfile(
            deviceModel = "Test Flagship",
            socModel = "Test SoC",
            primaryAbi = "arm64-v8a",
            supportedAbis = listOf("arm64-v8a"),
            coreCount = 8,
            bigCoreIndices = listOf(4, 5, 6, 7),
            littleCoreIndices = listOf(0, 1, 2, 3),
            clusterMaxFreqKhz = listOf(2_000_000L, 3_500_000L),
            cpuTopology = com.ruralerides.snapvm.engine.HostCpuTopologyClass.BIG_LITTLE,
            cpuFeatures = com.ruralerides.snapvm.engine.HostCpuFeatureFlags(hasAsimd = true, hasAtomicsLse = true),
            glRenderer = gpu.displayName,
            glVendor = "TestVendor",
            gpuFamily = gpu,
            vulkanApiVersion = "1.3",
            supportsAhbExternalMemory = true,
            supportsNativeBcnCompression = true,
            totalRamMb = totalRamMb,
            availableRamMb = totalRamMb / 2,
            ramTier = ramTier,
            virtualizationTier = com.ruralerides.snapvm.engine.HostVirtualizationTier.TIER_3_PROTECTED_AVF_ONLY,
            supportedRefreshRatesHz = listOf(60, 120),
            supportsLtpoVariableRefresh = true,
            nativeAudioSampleRateHz = 48000,
            nativeAudioFramesPerBurst = 192,
            supportsLowLatencyAAudioMmap = true
        )

        val gamingEnv = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING

        val adreno8 = com.ruralerides.snapvm.engine.WineDeviceAutoDetector.detectOptimalProfile(
            sampleProfile(com.ruralerides.snapvm.engine.HostGpuFamily.ADRENO_8XX, com.ruralerides.snapvm.engine.HostRamTier.ULTRA_16GB_PLUS, 16384L),
            gamingEnv
        )
        assertEquals(com.ruralerides.snapvm.engine.WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN, adreno8.graphicsDriver)
        assertEquals(com.ruralerides.snapvm.engine.WineDxWrapperOption.DXVK_GPLASYNC, adreno8.dxWrapper)
        assertEquals(8192, adreno8.videoMemorySizeMb)
        assertEquals(90, adreno8.recommendedFpsLimit)
        assertTrue(adreno8.tuDebugSysmem)

        val mali = com.ruralerides.snapvm.engine.WineDeviceAutoDetector.detectOptimalProfile(
            sampleProfile(com.ruralerides.snapvm.engine.HostGpuFamily.ARM_MALI_IMMORTALIS, com.ruralerides.snapvm.engine.HostRamTier.MID_8GB, 8192L),
            gamingEnv
        )
        assertEquals(com.ruralerides.snapvm.engine.WineGraphicsDriverOption.MALI_PANVK_ZINK, mali.graphicsDriver)
        assertEquals(com.ruralerides.snapvm.engine.WineDxWrapperOption.DXVK_SAREK, mali.dxWrapper)

        val xclipse = com.ruralerides.snapvm.engine.WineDeviceAutoDetector.detectOptimalProfile(
            sampleProfile(com.ruralerides.snapvm.engine.HostGpuFamily.SAMSUNG_XCLIPSE_RDNA, com.ruralerides.snapvm.engine.HostRamTier.FLAGSHIP_12GB, 12288L),
            gamingEnv
        )
        assertEquals(com.ruralerides.snapvm.engine.WineGraphicsDriverOption.XCLIPSE_RDNA_VULKAN, xclipse.graphicsDriver)
        assertEquals("RX_6600", xclipse.gpuSpoofCardId)

        val softwareOnly = com.ruralerides.snapvm.engine.WineDeviceAutoDetector.detectOptimalProfile(
            sampleProfile(com.ruralerides.snapvm.engine.HostGpuFamily.OTHER_SOFTWARE, com.ruralerides.snapvm.engine.HostRamTier.LOW_4_6GB, 4096L),
            com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.ULTRA_LITE_STABLE
        )
        assertEquals(com.ruralerides.snapvm.engine.WineGraphicsDriverOption.LLVMPIPE_CPU, softwareOnly.graphicsDriver)
        assertEquals(1024, softwareOnly.videoMemorySizeMb)
    }

    @Test
    fun `Ultrawide screen resolutions are supported across both Wine containers and QEMU VMs`() {
        val wineUltrawides = com.ruralerides.snapvm.engine.WineContainerConfig.ULTRAWIDE_SCREEN_SIZE_OPTIONS.map { it.first }
        assertTrue(wineUltrawides.contains("2560x1080"))
        assertTrue(wineUltrawides.contains("3440x1440"))
        assertTrue(wineUltrawides.contains("3840x1080"))
        assertTrue(wineUltrawides.contains("2400x1080"))

        val vmUltrawides = QemuCommandBuilder.ULTRAWIDE_DISPLAY_RESOLUTIONS.map { it.first }
        assertTrue(vmUltrawides.contains("2560x1080"))
        assertTrue(vmUltrawides.contains("3440x1440"))
        assertTrue(vmUltrawides.contains("3840x1080"))
        assertTrue(vmUltrawides.contains("2400x1080"))

        assertEquals(3440 to 1440, QemuCommandBuilder.parseResolution("3440x1440"))
        assertEquals(2560 to 1080, QemuCommandBuilder.parseResolution("2560x1080"))
        assertEquals(3840 to 1080, QemuCommandBuilder.parseResolution("3840x1080"))

        val ultrawideVm = VirtualMachineEntity(
            name = "Ultrawide Workstation",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "/data/files/disks/uw.qcow2",
            primaryImageName = "uw.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            vgaCard = "virtio-vga",
            displayResolution = "3440x1440"
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = ultrawideVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/uw.qcow2",
            uefiBiosPath = "/data/files/qemu-share/edk2-x86_64-code.fd"
        )
        val joined = cmd.joinToString(" ")
        assertTrue("QEMU command must pass xres=3440,yres=1440 for ultrawide VMs (got $joined)", joined.contains("xres=3440,yres=1440"))

        val ultrawideArmLinux = ultrawideVm.copy(
            osFamily = "Linux",
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            vgaCard = "virtio-gpu-pci",
            displayResolution = "2560x1080"
        )
        val armCmd = QemuCommandBuilder.buildCommand(
            vm = ultrawideArmLinux,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/files/disks/uw.qcow2",
            uefiBiosPath = "/data/files/qemu-share/edk2-aarch64-code.fd"
        ).joinToString(" ")
        assertTrue("ARM64 Linux VM must pass xres=2560,yres=1080 (got $armCmd)", armCmd.contains("xres=2560,yres=1080"))
    }

    @Test
    fun `WineContainerConfigStore applies zero-QEMU WoW64 defaults and stable Wine 9_21 environment`() {
        val baseVm = VirtualMachineEntity(
            name = "Wine Productivity Studio",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "",
            primaryImageName = "Wine 9.0 Environment",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 0L,
            bootloaderMode = "UEFI_EDK2",
            gpuAccelMode = "VIRTIO_2D"
        )
        val cfg = com.ruralerides.snapvm.engine.WineContainerConfig(
            containerId = 42,
            name = "Wine Productivity Studio",
            graphicsDriver = com.ruralerides.snapvm.engine.WineGraphicsDriverOption.TURNIP_ADRENO,
            dxWrapper = com.ruralerides.snapvm.engine.WineDxWrapperOption.DXVK_GPLASYNC,
            box64Preset = com.ruralerides.snapvm.engine.WinlatorBox64Preset.COMPATIBILITY,
            syncPrimitive = com.ruralerides.snapvm.engine.WineSyncPrimitiveOption.ESYNC
        )
        val normalized = com.ruralerides.snapvm.engine.WineContainerConfigStore.applyConfigToEntity(baseVm, cfg)
        assertEquals(VirtualizationEngineType.FEX_WINE_DXVK, normalized.engineType)
        assertEquals("WINE_USER_SPACE", normalized.bootloaderMode)
        assertEquals("TURNIP_ZINK_DXVK", normalized.gpuAccelMode)
        assertEquals("ROOTFS", normalized.primaryImageFormat)
        assertTrue(normalized.primaryImageName.contains("Proton"))
        assertEquals(
            com.ruralerides.snapvm.engine.WineSyncPrimitiveOption.SERVER,
            com.ruralerides.snapvm.engine.WineContainerConfig(containerId = 99).syncPrimitive
        )
        assertEquals(
            com.ruralerides.snapvm.engine.WineSyncPrimitiveOption.SERVER,
            com.ruralerides.snapvm.engine.WineDeviceAutoDetector.detectOptimalProfile(
                null,
                com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.SOFTWARE
            ).syncPrimitive
        )

        val tempCache = File(System.getProperty("java.io.tmpdir"), "snapvm_wine_env_test").apply { mkdirs() }
        val env = cfg.buildRuntimeEnvironment(
            baseEnv = linkedMapOf(),
            cacheDir = tempCache,
            nativeLibraryDir = "/data/app/lib/arm64"
        )
        assertEquals("win64", env["WINEARCH"])
        assertEquals("1", env["BOX64_DYNAREC"])
        assertEquals("0", env["BOX64_DYNACACHE"])
        assertEquals("0", env["STAGING_SHARED_MEMORY"])
        assertEquals("@im=none", env["XMODIFIERS"])
        assertFalse(env.containsKey("WINEBOOT_DISABLE_WINEGECKO"))
        assertEquals("127.0.0.1:0", env["DISPLAY"])
        assertEquals("0", env["WINEESYNC"])
        assertEquals("0", env["WINEFSYNC"])
        assertEquals("0", env["WINENTSYNC"])
        assertEquals("1", env["PROTON_NO_ESYNC"])
        assertEquals("1", env["PROTON_NO_FSYNC"])

        val retroCfg = com.ruralerides.snapvm.engine.WineContainerConfig.presetFor(
            containerId = 43,
            name = "Retro Classic",
            envType = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.RETRO_CLASSIC
        )
        val retroEnv = retroCfg.buildRuntimeEnvironment(
            baseEnv = linkedMapOf<String, String>(),
            cacheDir = tempCache,
            nativeLibraryDir = "/data/app/lib/arm64"
        )
        assertEquals("2003", retroEnv["MESA_EXTENSION_MAX_YEAR"])
    }

    @Test
    fun `CrashRecoveryStore formats structured crash report with exception class and stack trace`() {
        val sampleError = IllegalStateException("Simulated container failure")
        val report = CrashRecoveryStore.formatCrashReport(Thread.currentThread(), sampleError)
        assertTrue(report.contains("SnapVM Studio Crash Recovery Report"))
        assertTrue(report.contains("IllegalStateException"))
        assertTrue(report.contains("Simulated container failure"))
        assertTrue(report.contains("Thread:"))
    }

    @Test
    fun `two-mode workspace strictly isolates Wine containers and dedicated Wine viewer from Virtual Machines`() {
        assertEquals(
            listOf(
                com.ruralerides.snapvm.viewmodel.SnapVmWorkspaceMode.VIRTUAL_MACHINES,
                com.ruralerides.snapvm.viewmodel.SnapVmWorkspaceMode.WINE_CONTAINERS
            ),
            com.ruralerides.snapvm.viewmodel.SnapVmWorkspaceMode.entries
        )
        assertEquals(
            listOf(
                com.ruralerides.snapvm.viewmodel.WineWorkspaceTab.CONTAINERS,
                com.ruralerides.snapvm.viewmodel.WineWorkspaceTab.VIEWER,
                com.ruralerides.snapvm.viewmodel.WineWorkspaceTab.BINARIES,
                com.ruralerides.snapvm.viewmodel.WineWorkspaceTab.ASSISTANT,
                com.ruralerides.snapvm.viewmodel.WineWorkspaceTab.SETTINGS
            ),
            com.ruralerides.snapvm.viewmodel.WineWorkspaceTab.entries
        )

        val qemuVm = VirtualMachineEntity(
            id = 1,
            name = "Windows 11 ARM64",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "/tmp/win11.qcow2",
            primaryImageName = "win11.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 64_000_000_000L
        )
        val wineContainer = VirtualMachineEntity(
            id = 2,
            name = "Wine 9.21 WoW64 Studio",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.FEX_WINE_DXVK,
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "",
            primaryImageName = "Wine 9.21 WoW64 Environment",
            primaryImageFormat = "ROOTFS",
            primaryImageSizeBytes = 0L,
            bootloaderMode = "WINE_USER_SPACE",
            gpuAccelMode = "TURNIP_ZINK_DXVK"
        )
        val mixed = listOf(qemuVm, wineContainer)
        val wineOnly = mixed.filter {
            com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(it) ||
                it.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
                it.engineType == VirtualizationEngineType.BOX64_FEX
        }
        val vmsOnly = mixed.filterNot {
            com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(it) ||
                it.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
                it.engineType == VirtualizationEngineType.BOX64_FEX
        }
        assertEquals(listOf(wineContainer), wineOnly)
        assertEquals(listOf(qemuVm), vmsOnly)
        assertFalse(com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(qemuVm))
        assertTrue(com.ruralerides.snapvm.engine.WineContainerConfigStore.isWineEnvironment(wineContainer))
    }

    @Test
    fun `VM asset catalogs strictly exclude Wine packs and Wine Binaries include direct Box64 and FEX downloads`() {
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.downloadableVmEntries.none { it.isWineAsset })
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.firmwareAndDriverEntries.none { it.isWineAsset })
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.wineRuntimeEntries.contains(com.ruralerides.snapvm.engine.VmAssetId.WINE_BOX64_MINIMAL_ROOTFS))
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.wineRuntimeEntries.contains(com.ruralerides.snapvm.engine.VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64))
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.wineRuntimeEntries.contains(com.ruralerides.snapvm.engine.VmAssetId.BOX64_ARM64_BINARY))
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.wineRuntimeEntries.contains(com.ruralerides.snapvm.engine.VmAssetId.FEX_EMU_ARM64_BINARY))
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.wineRuntimeEntries.contains(com.ruralerides.snapvm.engine.VmAssetId.BOX86_ARM32_WOW64_BINARY))
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.wineRuntimeEntries.contains(com.ruralerides.snapvm.engine.VmAssetId.WINE_MONO_PACKAGE))
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.wineRuntimeEntries.contains(com.ruralerides.snapvm.engine.VmAssetId.WINE_GECKO_PACKAGE))
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.wineRuntimeEntries.contains(com.ruralerides.snapvm.engine.VmAssetId.GSTREAMER_CODECS_AMD64))
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.wineRuntimeEntries.contains(com.ruralerides.snapvm.engine.VmAssetId.VKD3D_PROTON_DX12))
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.BOX64_ARM64_BINARY.isWineTranslatorBinary)
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.FEX_EMU_ARM64_BINARY.isWineTranslatorBinary)
        assertTrue(com.ruralerides.snapvm.engine.VmAssetId.BOX86_ARM32_WOW64_BINARY.isWineTranslatorBinary)
    }

    @Test
    fun `ExternalEngineBinaryLocator maps Box64 and FEX engines and strict ELF checks reject empty directories`() {
        assertEquals("libbox64.so", ExternalEngineBinaryLocator.binaryFileNameForEngine(VirtualizationEngineType.BOX64_FEX))
        assertEquals("libFEXInterpreter.so", ExternalEngineBinaryLocator.binaryFileNameForEngine(VirtualizationEngineType.FEX_WINE_DXVK))

        val emptyDir = java.nio.file.Files.createTempDirectory("snapvm_empty_wine_test").toFile()
        try {
            assertFalse(com.ruralerides.snapvm.engine.Box64WineRootfsHelper.hasRealWineElfBinaries(emptyDir))
            assertFalse(com.ruralerides.snapvm.engine.Box64WineRootfsHelper.isGlibcSysrootReady(emptyDir))
            val fakeBin = File(emptyDir, "not_an_elf.so").apply { writeText("not elf content") }
            assertFalse(ExternalEngineBinaryLocator.isArm64ElfBinary(fakeBin))

            // Regression: legacy #!/bin/sh stub in wine_rootfs/bin/wine must NEVER shadow real extracted Android Bionic Proton runtime
            val wineBase = File(emptyDir, "wine_rootfs").apply { mkdirs() }
            File(wineBase, "bin").mkdirs()
            File(wineBase, "bin/wine").writeText("#!/bin/sh\nexec box64 wine \"$@\"\n")
            File(wineBase, "bin/wineserver").writeText("#!/bin/sh\nexec box64 wineserver \"$@\"\n")
            assertEquals(null, com.ruralerides.snapvm.engine.Box64WineRootfsHelper.findWineRootfsIn(emptyDir))

            val protonDir = File(wineBase, "bionic_proton_x86_64").apply { mkdirs() }
            File(protonDir, "bin").mkdirs()
            val elfBytes = ByteArray(128).apply {
                this[0] = 0x7F
                this[1] = 'E'.code.toByte()
                this[2] = 'L'.code.toByte()
                this[3] = 'F'.code.toByte()
            }
            File(protonDir, "bin/wine").writeBytes(elfBytes)
            File(protonDir, "bin/wineserver").writeBytes(elfBytes)
            val found = com.ruralerides.snapvm.engine.Box64WineRootfsHelper.findWineRootfsIn(emptyDir)
            assertEquals(protonDir.canonicalPath, found?.canonicalPath)
            assertTrue(found != null && com.ruralerides.snapvm.engine.Box64WineRootfsHelper.hasRealWineElfBinaries(found))
        } finally {
            emptyDir.deleteRecursively()
        }
    }

    @Test
    fun `inspectArm64Executable rejects shared libs without PT_INTERP and accepts bundled libqemu-x86_64`() {
        val tmpDir = java.nio.file.Files.createTempDirectory("snapvm_elf_inspect_test").toFile()
        try {
            // 1. Simulated ARM64 shared library (.so with ET_DYN=3 and 0 program headers -> no PT_INTERP, would SIGSEGV 139)
            val sharedLib = File(tmpDir, "libFEXCore_fake.so")
            val soHdr = ByteArray(128)
            soHdr[0] = 0x7F; soHdr[1] = 'E'.code.toByte(); soHdr[2] = 'L'.code.toByte(); soHdr[3] = 'F'.code.toByte()
            soHdr[4] = 2 // ELFCLASS64
            soHdr[5] = 1 // ELFDATA2LSB
            java.nio.ByteBuffer.wrap(soHdr).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                putShort(16, 3) // ET_DYN
                putShort(18, 183) // EM_AARCH64
            }
            sharedLib.writeBytes(soHdr)
            val soInspection = ExternalEngineBinaryLocator.inspectArm64Executable(sharedLib)
            assertTrue(soInspection.isArm64)
            assertFalse("Shared library without PT_INTERP must be rejected to prevent SIGSEGV 139", soInspection.isRunnableOnAndroid)

            // 2. Real bundled libqemu-x86_64.so in jniLibs/arm64-v8a MUST pass Android Bionic PT_INTERP inspection
            val jniDir = listOf(
                File("src/main/jniLibs/arm64-v8a"),
                File("app/src/main/jniLibs/arm64-v8a")
            ).firstOrNull { it.isDirectory }
            val realUserspaceBin = jniDir?.let { File(it, "libqemu-x86_64.so") }
            if (realUserspaceBin != null && realUserspaceBin.exists()) {
                val realInsp = ExternalEngineBinaryLocator.inspectArm64Executable(realUserspaceBin)
                assertTrue("Bundled libqemu-x86_64.so must be runnable on Android: ${realInsp.diagnosticReason}", realInsp.isRunnableOnAndroid)
                assertEquals("/system/bin/linker64", realInsp.interpreterPath)

                // 3. Verify bundled userspace Wine invocation isolates guest x86_64 LD_LIBRARY_PATH from host ARM64 nativeLibraryDir
                val sysroot = File(tmpDir, "sysroot").apply { mkdirs() }
                val wineRootfs = File(tmpDir, "wine-9.21-amd64-wow64").apply { mkdirs(); File(this, "bin").mkdirs() }
                val wineBin = File(wineRootfs, "bin/wine64").apply { writeBytes(soHdr) }
                val prefixDir = File(tmpDir, "pfx").apply { mkdirs() }
                val (cmd, hostEnv) = com.ruralerides.snapvm.engine.WineUserspaceTranslatorPipeline.buildBundledUserspaceInvocation(
                    translatorBinary = realUserspaceBin,
                    nativeLibraryDir = jniDir.absolutePath,
                    filesDir = tmpDir,
                    sysrootDir = sysroot,
                    wineRootfs = wineRootfs,
                    prefixDir = prefixDir,
                    guestBinary = wineBin,
                    guestArgs = listOf("explorer.exe", "/desktop=SnapVM,1280x720"),
                    baseEnv = emptyMap(),
                    wineConfig = com.ruralerides.snapvm.engine.WineContainerConfig.presetFor(
                        containerId = 1,
                        name = "Wine Test",
                        envType = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.SOFTWARE,
                        profile = null
                    )
                )
                assertEquals(realUserspaceBin.absolutePath, cmd.first())
                assertTrue(cmd.contains("-L"))
                assertTrue(cmd.contains(sysroot.absolutePath))
                // Verify ONLY LD_LIBRARY_PATH is passed via -E and ZERO -E arguments contain unescaped commas
                // (commas in -E cause qemu-x86_64 to split arguments, print usage help, and exit with code 1!)
                val eValues = cmd.indices.filter { cmd[it] == "-E" && it + 1 < cmd.size }.map { cmd[it + 1] }
                assertEquals(1, eValues.size)
                assertTrue(eValues.first().startsWith("LD_LIBRARY_PATH=/usr/lib/x86_64-linux-gnu"))
                assertFalse("No -E argument may contain unescaped commas (QEMU splits -E on ',')", eValues.any { it.contains(",") })
                assertEquals(jniDir.absolutePath, hostEnv["LD_LIBRARY_PATH"])
                assertEquals(sysroot.absolutePath, hostEnv["QEMU_LD_PREFIX"])
                assertEquals("Nehalem", hostEnv["QEMU_CPU"])
                assertFalse("QEMU_STACK_SIZE must not be overridden (causes SIGBUS on Android ARM64)", hostEnv.containsKey("QEMU_STACK_SIZE"))
                assertEquals("5.15.0", hostEnv["QEMU_UNAME"])
                assertTrue(hostEnv["GLIBC_TUNABLES"]?.contains("-AVX512F") == true)
                assertTrue(hostEnv["GLIBC_TUNABLES"]?.contains("-ERMS") == true)
                assertFalse("SSE4.2 must stay enabled for Nehalem x86_64 Wine builds", hostEnv["GLIBC_TUNABLES"]?.contains("-SSE4_2") == true)
                assertEquals("1", hostEnv["WINELOADERNOEXEC"])
                assertEquals("0", hostEnv["WINEESYNC"])
                assertEquals("0", hostEnv["WINEFSYNC"])
                assertEquals("0", hostEnv["WINENTSYNC"])
                assertTrue(hostEnv["WINEDLLOVERRIDES"]?.contains("services.exe=d") == true)
                assertTrue(hostEnv["WINEDLLOVERRIDES"]?.contains("rpcss.exe=d") == true)
                assertTrue(hostEnv["WINEDLLOVERRIDES"]?.contains("winedevice.exe=d") == true)
                assertTrue(hostEnv["WINEDLLOVERRIDES"]?.contains("plugplay.exe=d") == true)
                assertTrue(hostEnv["WINEDLLOVERRIDES"]?.contains("svchost.exe=d") == true)
                assertEquals("err+all,fixme-all", hostEnv["WINEDEBUG"])
                assertEquals("127.0.0.1:0", hostEnv["DISPLAY"])
                val requiredPkgs = com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.REQUIRED_WINE_X11_PACKAGES
                assertTrue(requiredPkgs.contains("libx11-data"))
                assertTrue(requiredPkgs.contains("libx11-xcb1"))
                assertTrue(requiredPkgs.contains("libxcb-glx0"))
                assertTrue(requiredPkgs.contains("libstdc++6"))
                assertTrue(requiredPkgs.contains("libgcc-s1"))
                assertTrue(requiredPkgs.contains("fonts-liberation"))
                assertTrue(
                    com.ruralerides.snapvm.engine.VmAssetId.BOX86_ARM32_WOW64_BINARY.defaultUrl.contains("Pi-Apps-Coders.github.io/box86-debs")
                )
                assertTrue(
                    com.ruralerides.snapvm.engine.VmAssetId.BOX86_ARM32_WOW64_BINARY.fallbackUrl?.contains("weekly-box86-debs") == true
                )
                hostEnv["WINELOADER"]?.let { loaderPath ->
                    assertTrue(
                        "WINELOADER shim must live inside wineRootfs/bin/ so ../lib/wine/x86_64-unix/ntdll.so resolves",
                        loaderPath.startsWith(File(wineRootfs, "bin").absolutePath)
                    )
                }

                // 4. Verify ensureQuickSysrootLoaderAndTmp creates WINEPREFIX/tmp -> $SYSROOT/tmp symlink and root/.wine -> prefixDir
                com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.ensureQuickSysrootLoaderAndTmp(sysroot, prefixDir)
                val prefixTmpLink = File(prefixDir, "tmp").toPath()
                assertTrue("WINEPREFIX/tmp must be symlinked to sysroot/tmp for patched wineserver", java.nio.file.Files.isSymbolicLink(prefixTmpLink))
                assertEquals(File(sysroot, "tmp").absolutePath, java.nio.file.Files.readSymbolicLink(prefixTmpLink).toString())
                val rootDotWine = File(sysroot, "root/.wine").toPath()
                assertTrue("sysroot/root/.wine must symlink to prefixDir", java.nio.file.Files.isSymbolicLink(rootDotWine))
                assertEquals(prefixDir.absolutePath, java.nio.file.Files.readSymbolicLink(rootDotWine).toString())

                // 4b. Verify populatePrefixSystem32FromWineRootfs copies/links explorer.exe & wineboot.exe and seeds system.reg
                val win64PeDir = File(wineRootfs, "lib/wine/x86_64-windows").apply { mkdirs() }
                File(win64PeDir, "explorer.exe").writeBytes("MZ-FAKE-PE-EXPLORER".toByteArray())
                File(win64PeDir, "wineboot.exe").writeBytes("MZ-FAKE-PE-WINEBOOT".toByteArray())
                File(win64PeDir, "ntdll.dll").writeBytes("MZ-FAKE-PE-NTDLL".toByteArray())
                val populatedCount = com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.populatePrefixSystem32FromWineRootfs(wineRootfs, prefixDir)
                assertTrue("populatePrefixSystem32FromWineRootfs must populate system32 PEs", populatedCount >= 3)
                assertTrue(File(prefixDir, "drive_c/windows/system32/explorer.exe").exists())
                assertTrue(File(prefixDir, "drive_c/windows/system32/wineboot.exe").exists())
                assertTrue(File(prefixDir, "system.reg").exists())
                val testWineCfg = com.ruralerides.snapvm.engine.WineContainerConfig.presetFor(
                    containerId = 99,
                    name = "Wine Reg Test",
                    envType = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.SOFTWARE,
                    profile = null
                )
                val desktopReg = com.ruralerides.snapvm.engine.WineContainerConfigStore.upsertWineUserReg(
                    prefixDir = prefixDir,
                    config = testWineCfg,
                    virtualDesktopEnabled = true
                ).readText()
                assertTrue(desktopReg.contains("[Software\\\\Wine\\\\Explorer]"))
                assertTrue(desktopReg.contains("\"Desktop\"=\"Default\""))
                assertTrue(desktopReg.contains("[Software\\\\Wine\\\\Explorer\\\\Desktops]"))
                val rootlessReg = com.ruralerides.snapvm.engine.WineContainerConfigStore.upsertWineUserReg(
                    prefixDir = prefixDir,
                    config = testWineCfg,
                    virtualDesktopEnabled = false
                ).readText()
                assertFalse(rootlessReg.contains("\"Desktop\"=\"Default\""))
                assertTrue("buildBundledUserspaceInvocation must pass -U LD_PRELOAD", cmd.contains("-U") && cmd.contains("LD_PRELOAD"))

                // 5. AUTO mode must prioritize bundled W^X-safe userspace translator first
                val autoResolved = com.ruralerides.snapvm.engine.WineUserspaceTranslatorPipeline.resolveTranslator(
                    nativeLibraryDir = jniDir.absolutePath,
                    filesDir = tmpDir,
                    preference = com.ruralerides.snapvm.engine.WineTranslatorOption.AUTO
                )
                assertTrue(autoResolved != null)
                assertEquals(
                    com.ruralerides.snapvm.engine.WineUserspaceTranslatorPipeline.TranslatorKind.BUNDLED_USERSPACE_X86_64,
                    autoResolved?.kind
                )
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `unpackTarStreamToDirectory and unpackDebDataToDirectory preserve SONAME symlinks even through symlinked Android destDir`() {
        val baseDir = java.nio.file.Files.createTempDirectory("snapvm_symlink_deb_test").toFile()
        try {
            // Simulate Android's /data/user/0/<pkg> -> /data/data/<pkg> directory symlink
            val realDataDir = File(baseDir, "data_data_pkg").apply { mkdirs() }
            val userZeroLink = File(baseDir, "data_user_0_pkg")
            java.nio.file.Files.createSymbolicLink(userZeroLink.toPath(), realDataDir.toPath())
            val symlinkedSysroot = File(userZeroLink, "winlator_sysroot_amd64").apply { mkdirs() }

            // Build a synthetic POSIX ustar archive with:
            //   1. Regular file ./usr/lib/x86_64-linux-gnu/libX11.so.6.4.0 (8192 bytes)
            //   2. Relative symlink ./usr/lib/x86_64-linux-gnu/libX11.so.6 -> libX11.so.6.4.0
            //   3. Absolute symlink ./usr/lib64/ld-linux-x86-64.so.2 -> /lib/x86_64-linux-gnu/ld-linux-x86-64.so.2
            fun buildTarHeader(name: String, size: Long, typeFlag: Char, linkName: String = ""): ByteArray {
                val hdr = ByteArray(512)
                val nameBytes = name.toByteArray(Charsets.UTF_8)
                System.arraycopy(nameBytes, 0, hdr, 0, minOf(nameBytes.size, 100))
                val modeBytes = "0000755\u0000".toByteArray(Charsets.US_ASCII)
                System.arraycopy(modeBytes, 0, hdr, 100, modeBytes.size)
                val sizeOctal = String.format(java.util.Locale.US, "%011o\u0000", size).toByteArray(Charsets.US_ASCII)
                System.arraycopy(sizeOctal, 0, hdr, 124, sizeOctal.size)
                hdr[156] = typeFlag.code.toByte()
                if (linkName.isNotEmpty()) {
                    val linkBytes = linkName.toByteArray(Charsets.UTF_8)
                    System.arraycopy(linkBytes, 0, hdr, 157, minOf(linkBytes.size, 100))
                }
                val magic = "ustar\u000000".toByteArray(Charsets.US_ASCII)
                System.arraycopy(magic, 0, hdr, 257, magic.size)
                for (i in 148 until 156) hdr[i] = ' '.code.toByte()
                val sum = hdr.sumOf { it.toInt() and 0xFF }
                val chkBytes = String.format(java.util.Locale.US, "%06o\u0000 ", sum).toByteArray(Charsets.US_ASCII)
                System.arraycopy(chkBytes, 0, hdr, 148, chkBytes.size)
                return hdr
            }

            val elfPayload = ByteArray(8192).also {
                it[0] = 0x7F; it[1] = 'E'.code.toByte(); it[2] = 'L'.code.toByte(); it[3] = 'F'.code.toByte()
            }
            val tarBuffer = java.io.ByteArrayOutputStream()
            // Regular file: libX11.so.6.4.0
            tarBuffer.write(buildTarHeader("./usr/lib/x86_64-linux-gnu/libX11.so.6.4.0", elfPayload.size.toLong(), '0'))
            tarBuffer.write(elfPayload)
            // Relative symlink: libX11.so.6 -> libX11.so.6.4.0
            tarBuffer.write(buildTarHeader("./usr/lib/x86_64-linux-gnu/libX11.so.6", 0L, '2', "libX11.so.6.4.0"))
            // Regular file: ld-linux-x86-64.so.2 in /lib/x86_64-linux-gnu
            tarBuffer.write(buildTarHeader("./lib/x86_64-linux-gnu/ld-linux-x86-64.so.2", elfPayload.size.toLong(), '0'))
            tarBuffer.write(elfPayload)
            // Absolute symlink inside sysroot: ./usr/lib64/ld-linux-x86-64.so.2 -> /lib/x86_64-linux-gnu/ld-linux-x86-64.so.2
            tarBuffer.write(buildTarHeader("./usr/lib64/ld-linux-x86-64.so.2", 0L, '2', "/lib/x86_64-linux-gnu/ld-linux-x86-64.so.2"))
            // Two 512-byte zero blocks at EOF
            tarBuffer.write(ByteArray(1024))

            // Compress tar into data.tar.xz and wrap inside an ar (.deb) archive
            val xzOut = java.io.ByteArrayOutputStream()
            org.tukaani.xz.XZOutputStream(xzOut, org.tukaani.xz.LZMA2Options(1)).use { xz ->
                xz.write(tarBuffer.toByteArray())
            }
            val dataTarXz = xzOut.toByteArray()

            val debOut = java.io.ByteArrayOutputStream()
            debOut.write("!<arch>\n".toByteArray(Charsets.US_ASCII))
            fun writeArMember(name: String, content: ByteArray) {
                val header = String.format(
                    java.util.Locale.US,
                    "%-16s%-12d%-6d%-6d%-8s%-10d`\n",
                    name, 0, 0, 0, "100644", content.size
                ).toByteArray(Charsets.US_ASCII)
                debOut.write(header)
                debOut.write(content)
                if (content.size % 2 != 0) debOut.write('\n'.code)
            }
            writeArMember("debian-binary", "2.0\n".toByteArray(Charsets.US_ASCII))
            writeArMember("data.tar.xz", dataTarXz)

            val debFile = File(baseDir, "libx11-6_test.deb").apply {
                writeBytes(debOut.toByteArray())
            }
            val extractedCount = com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.unpackDebDataToDirectory(
                debFile,
                symlinkedSysroot
            )
            assertTrue("Expected at least 4 entries extracted from synthetic .deb, got $extractedCount", extractedCount >= 4)
            assertTrue(
                "libX11.so.6 symlink must exist and resolve to >4KB ELF via symlinked destDir",
                com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.hasSysrootLib(symlinkedSysroot, "libX11.so.6")
            )
            val absLinkTarget = File(symlinkedSysroot, "usr/lib64/ld-linux-x86-64.so.2")
            assertTrue("Absolute sysroot symlink must resolve inside sysroot", absLinkTarget.exists() && absLinkTarget.length() == 8192L)

            // Also verify repairVersionedSonameSymlinks self-heals missing SONAME links
            val libDir = File(symlinkedSysroot, "usr/lib/x86_64-linux-gnu")
            File(libDir, "libfreetype.so.6.18.3").writeBytes(elfPayload)
            assertFalse(com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.hasSysrootLib(symlinkedSysroot, "libfreetype.so.6"))
            val repaired = com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.repairVersionedSonameSymlinks(symlinkedSysroot)
            assertTrue("repairVersionedSonameSymlinks must create missing libfreetype.so.6 symlink", repaired >= 1)
            assertTrue(
                "libfreetype.so.6 must be found after repairVersionedSonameSymlinks",
                com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.hasSysrootLib(symlinkedSysroot, "libfreetype.so.6")
            )
        } finally {
            baseDir.deleteRecursively()
        }
    }

    @Test
    fun `ensureWineRootfsRelativeTmpPaths patches ntdll_so and wineserver for relative tmp socket paths`() {
        val baseDir = kotlin.io.path.createTempDirectory("snapvm_ntdll_tmp_patch_test").toFile()
        try {
            val wineRootfs = File(baseDir, "wine-9.21-amd64-wow64").apply { mkdirs() }
            val binDir = File(wineRootfs, "bin").apply { mkdirs() }
            val unix64Dir = File(wineRootfs, "lib/wine/x86_64-unix").apply { mkdirs() }
            val unix32Dir = File(wineRootfs, "lib/wine/i386-unix").apply { mkdirs() }

            fun makeSyntheticElfWithWineTmp(text: String): ByteArray {
                val raw = ByteArray(256)
                raw[0] = 0x7F; raw[1] = 'E'.code.toByte(); raw[2] = 'L'.code.toByte(); raw[3] = 'F'.code.toByte()
                raw[4] = 2; raw[5] = 1; raw[6] = 1; raw[16] = 3; raw[18] = 62 // x86_64 ET_DYN
                val strBytes = text.toByteArray(Charsets.US_ASCII)
                System.arraycopy(strBytes, 0, raw, 64, strBytes.size)
                return raw
            }

            val wsFile = File(binDir, "wineserver").apply {
                writeBytes(makeSyntheticElfWithWineTmp("/tmp/.wine-%u"))
            }
            val ntdll64 = File(unix64Dir, "ntdll.so").apply {
                writeBytes(makeSyntheticElfWithWineTmp("/tmp/.wine-%u/server-%llx-%llx"))
            }
            val ntdll32 = File(unix32Dir, "ntdll.so").apply {
                writeBytes(makeSyntheticElfWithWineTmp("/tmp/.wine-%u/server-%llx-%llx"))
            }

            assertFalse(com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.isNtdllRelativeTmpPatched(ntdll64))
            assertTrue(com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.ensureWineRootfsRelativeTmpPaths(wineRootfs))
            assertTrue("x86_64 ntdll.so must be patched to tmp//.wine-", com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.isNtdllRelativeTmpPatched(ntdll64))
            assertTrue("i386 ntdll.so must be patched to tmp//.wine-", com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.isNtdllRelativeTmpPatched(ntdll32))
            assertTrue("wineserver must be patched to tmp//.wine-", com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.isNtdllRelativeTmpPatched(wsFile))

            val prefixDir = File(baseDir, "wine_prefix_vm_1").apply { mkdirs() }
            val x64PeDir = File(wineRootfs, "lib/wine/x86_64-windows").apply { mkdirs() }
            File(x64PeDir, "explorer.exe").writeBytes("MZ-FAKE-PE-EXPLORER".toByteArray())
            File(x64PeDir, "wineboot.exe").writeBytes("MZ-FAKE-PE-WINEBOOT".toByteArray())
            File(x64PeDir, "winevulkan.dll").writeBytes("MZ-FAKE-PE-WINEVULKAN".toByteArray())
            File(x64PeDir, "d3d11.dll").writeBytes("MZ-FAKE-PE-D3D11".toByteArray())
            File(x64PeDir, "winex11.drv").writeBytes("MZ-FAKE-PE-WINEX11".toByteArray())
            com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.populatePrefixSystem32FromWineRootfs(wineRootfs, prefixDir)
            assertEquals("disable", File(prefixDir, ".update-timestamp").readText().trim())
            assertTrue("vulkan-1.dll must be generated from winevulkan.dll", File(prefixDir, "drive_c/windows/system32/vulkan-1.dll").exists())
            assertTrue("explorer.exe must exist in system32", File(prefixDir, "drive_c/windows/system32/explorer.exe").exists())
            assertTrue("winex11.drv must exist in system32 as real file", File(prefixDir, "drive_c/windows/system32/winex11.drv").isFile)
            assertTrue("winex11.drv must exist in windows root as real file", File(prefixDir, "drive_c/windows/winex11.drv").isFile)
            assertTrue("vulkan-1.dll must exist in windows root", File(prefixDir, "drive_c/windows/vulkan-1.dll").exists())
        } finally {
            baseDir.deleteRecursively()
        }
    }

    @Test
    fun `ensureNtdllSegvTrapPatch redirects QEMU trap -1 and 0 to TRAP_x86_PAGEFLT idempotently`() {
        val baseDir = kotlin.io.path.createTempDirectory("snapvm_ntdll_trap_patch_test").toFile()
        try {
            val wineRootfs = File(baseDir, "wine-9.21-amd64-wow64").apply { mkdirs() }
            val unix64Dir = File(wineRootfs, "lib/wine/x86_64-unix").apply { mkdirs() }

            // Build a minimal valid ELF64 x86_64 binary with 1 PT_LOAD segment mapping vaddr == fileOff
            val img = ByteArray(4096)
            fun putU16(off: Int, v: Int) {
                img[off] = (v and 0xFF).toByte()
                img[off + 1] = ((v ushr 8) and 0xFF).toByte()
            }
            fun putI32(off: Int, v: Int) {
                img[off] = (v and 0xFF).toByte()
                img[off + 1] = ((v ushr 8) and 0xFF).toByte()
                img[off + 2] = ((v ushr 16) and 0xFF).toByte()
                img[off + 3] = ((v ushr 24) and 0xFF).toByte()
            }
            fun putI64(off: Int, v: Long) {
                for (i in 0 until 8) img[off + i] = ((v ushr (i * 8)) and 0xFFL).toByte()
            }
            img[0] = 0x7F; img[1] = 'E'.code.toByte(); img[2] = 'L'.code.toByte(); img[3] = 'F'.code.toByte()
            img[4] = 2; img[5] = 1; img[6] = 1
            putU16(16, 3)  // ET_DYN
            putU16(18, 62) // EM_X86_64
            putI64(32, 64L) // e_phoff = 64
            putU16(54, 56) // e_phentsize = 56
            putU16(56, 1)  // e_phnum = 1
            // PT_LOAD at offset 64: p_type=1, p_offset=0, p_vaddr=0, p_filesz=4096
            putI32(64, 1)
            putI64(64 + 8, 0L)
            putI64(64 + 16, 0L)
            putI64(64 + 32, img.size.toLong())

            val siteOff = 0x200
            val defaultOff = siteOff + 38 // 0x226
            val case14Off = 0x5CB         // mimics +0x3a5 distance from defaultOff
            val tableOff = 0x800
            val disp32 = tableOff - (siteOff + 20)

            val segvSwitch = byteArrayOf(
                0x4c, 0x8b.toByte(), 0x85.toByte(), 0xc8.toByte(), 0x00, 0x00, 0x00, // mov r8, [rbp+0xc8]
                0x49, 0x83.toByte(), 0xf8.toByte(), 0x13,                           // cmp r8, 0x13
                0x77, 0x19,                                                         // ja defaultOff
                0x48, 0x8d.toByte(), 0x15,                                          // lea rdx, [rip+disp32]
                0x00, 0x00, 0x00, 0x00,
                0x4a, 0x63, 0x04, 0x82.toByte(),                                    // movsxd rax, [rdx+r8*4]
                0x48, 0x01, 0xd0.toByte(),                                          // add rax, rdx
                0xff.toByte(), 0xe0.toByte(),                                       // jmp rax
                0x66, 0x0f, 0x1f, 0x84.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00      // 9-byte NOP cave
            )
            System.arraycopy(segvSwitch, 0, img, siteOff, segvSwitch.size)
            putI32(siteOff + 16, disp32)

            // Jump table: entries 0..19 default to defaultOff, entry 14 points to case14Off
            for (i in 0 until 20) {
                putI32(tableOff + i * 4, defaultOff - tableOff)
            }
            putI32(tableOff + 14 * 4, case14Off - tableOff)

            // case 14 (TRAP_x86_PAGEFLT) prologue: mov rax, [rbp+0xc0] (ERROR_sig)
            val pageFltBytes = byteArrayOf(0x48, 0x8b.toByte(), 0x85.toByte(), 0xc0.toByte(), 0x00, 0x00, 0x00)
            System.arraycopy(pageFltBytes, 0, img, case14Off, pageFltBytes.size)

            // Include virtual_handle_fault write-fault check patterns
            val pat1 = byteArrayOf(
                0x41, 0x83.toByte(), 0xe7.toByte(), 0x01,
                0x0f, 0x84.toByte(), 0xe8.toByte(), 0x01, 0x00, 0x00
            )
            val pat2 = byteArrayOf(
                0x41, 0x83.toByte(), 0xe7.toByte(), 0x01,
                0x0f, 0x84.toByte(), 0xa3.toByte(), 0x00, 0x00, 0x00
            )
            val pat1Off = 0x900
            val pat2Off = 0x980
            System.arraycopy(pat1, 0, img, pat1Off, pat1.size)
            System.arraycopy(pat2, 0, img, pat2Off, pat2.size)

            val ntdllFile = File(unix64Dir, "ntdll.so").apply { writeBytes(img) }
            assertFalse(com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.isNtdllSegvTrapPatched(ntdllFile))

            assertTrue(com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.ensureWineRootfsRelativeTmpPaths(wineRootfs))
            assertTrue(
                "x86_64 ntdll.so segv_handler must be patched for QEMU trap -1 and virtual_handle_fault write watch",
                com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.isNtdllSegvTrapPatched(ntdllFile)
            )

            val patched = ntdllFile.readBytes()
            assertEquals("ja must target the 9-byte cave (+0x10)", 0x10.toByte(), patched[siteOff + 12])
            assertEquals(0x49.toByte(), patched[siteOff + 29])
            assertEquals(0xff.toByte(), patched[siteOff + 30])
            assertEquals(0xc0.toByte(), patched[siteOff + 31])
            assertEquals(0x0f.toByte(), patched[siteOff + 32])
            assertEquals(0x84.toByte(), patched[siteOff + 33])
            val patchedRel32 = (patched[siteOff + 34].toInt() and 0xFF) or
                ((patched[siteOff + 35].toInt() and 0xFF) shl 8) or
                ((patched[siteOff + 36].toInt() and 0xFF) shl 16) or
                ((patched[siteOff + 37].toInt() and 0xFF) shl 24)
            assertEquals("jz must target exact case14Off", case14Off - defaultOff, patchedRel32)

            val entry0 = (patched[tableOff].toInt() and 0xFF) or
                ((patched[tableOff + 1].toInt() and 0xFF) shl 8) or
                ((patched[tableOff + 2].toInt() and 0xFF) shl 16) or
                ((patched[tableOff + 3].toInt() and 0xFF) shl 24)
            assertEquals("table[0] must redirect trap 0 on SIGSEGV to case14Off", case14Off - tableOff, entry0)

            for (i in 0 until 10) {
                assertEquals("pat1 byte $i must be NOP (0x90)", 0x90.toByte(), patched[pat1Off + i])
                assertEquals("pat2 byte $i must be NOP (0x90)", 0x90.toByte(), patched[pat2Off + i])
            }

            // Idempotency check
            assertTrue(com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.ensureNtdllSegvTrapPatch(ntdllFile))
            assertTrue(com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.isNtdllSegvTrapPatched(ntdllFile))
        } finally {
            baseDir.deleteRecursively()
        }
    }

    @Test
    fun `win32u fontconfig null guard and glibc 2_36 symbol repair work cleanly`() {
        val baseDir = kotlin.io.path.createTempDirectory("snapvm_win32u_glibc_test").toFile()
        try {
            val wineRootfs = File(baseDir, "wine_rootfs").apply { mkdirs() }
            val unix64Dir = File(wineRootfs, "lib/wine/x86_64-unix").apply { mkdirs() }
            val img = ByteArray(1024)
            img[0] = 0x7F; img[1] = 'E'.code.toByte(); img[2] = 'L'.code.toByte(); img[3] = 'F'.code.toByte()
            img[4] = 2; img[5] = 1; img[6] = 1

            val epilogueSeq = byteArrayOf(
                0x48, 0x83.toByte(), 0xc4.toByte(), 0x10,
                0x4c, 0x89.toByte(), 0xe0.toByte(),
                0x5b, 0x5d, 0x41, 0x5c, 0xc3.toByte()
            )
            val secondEpilogueAndNop = epilogueSeq + byteArrayOf(
                0x0f, 0x1f, 0x84.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00
            )
            val funcPrologueAndTest = byteArrayOf(
                0x41, 0x54, 0x41, 0x89.toByte(), 0xf4.toByte(),
                0x53, 0x48, 0x89.toByte(), 0xd3.toByte(),
                0x48, 0x83.toByte(), 0xec.toByte(), 0x18,
                0x40, 0xf6.toByte(), 0xc7.toByte(), 0x01,
                0x75, 0x55
            )
            val retFalseSeq = byteArrayOf(
                0x48, 0x83.toByte(), 0xc4.toByte(), 0x18,
                0x31, 0xc0.toByte(), 0x5b, 0x41, 0x5c, 0xc3.toByte()
            )
            val idx = 0x17c
            System.arraycopy(epilogueSeq, 0, img, idx - 0x1f, epilogueSeq.size)
            System.arraycopy(secondEpilogueAndNop, 0, img, idx, secondEpilogueAndNop.size)
            System.arraycopy(funcPrologueAndTest, 0, img, idx + secondEpilogueAndNop.size, funcPrologueAndTest.size)
            System.arraycopy(retFalseSeq, 0, img, idx + 0x6d, retFalseSeq.size)

            val win32uFile = File(unix64Dir, "win32u.so").apply { writeBytes(img) }
            assertFalse(com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.isWin32uFontconfigNullGuardPatched(win32uFile))
            assertTrue(com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.ensureWin32uFontconfigNullGuardPatch(win32uFile))
            assertTrue(com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.isWin32uFontconfigNullGuardPatched(win32uFile))

            // Verify glibc 2.36 symbol repair on libexpat.so.1.8.10
            val sysrootDir = File(baseDir, "sysroot").apply { mkdirs() }
            val libDir = File(sysrootDir, "usr/lib/x86_64-linux-gnu").apply { mkdirs() }
            val expatBytes = ByteArray(256)
            expatBytes[0] = 0x7F; expatBytes[1] = 'E'.code.toByte(); expatBytes[2] = 'L'.code.toByte(); expatBytes[3] = 'F'.code.toByte()
            val arc4Buf = "arc4random_buf\u0000".toByteArray(Charsets.US_ASCII)
            val glibc236 = "GLIBC_2.36\u0000".toByteArray(Charsets.US_ASCII)
            val vernaux236 = byteArrayOf(0xb6.toByte(), 0x91.toByte(), 0x96.toByte(), 0x06, 0x00, 0x00, 0x03, 0x00, 0x20, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
            System.arraycopy(arc4Buf, 0, expatBytes, 32, arc4Buf.size)
            System.arraycopy(glibc236, 0, expatBytes, 64, glibc236.size)
            System.arraycopy(vernaux236, 0, expatBytes, 128, vernaux236.size)
            val expatFile = File(libDir, "libexpat.so.1.8.10").apply { writeBytes(expatBytes) }

            assertEquals(1, com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.repairGlibc236SymbolsInSysroot(sysrootDir))
            val repairedExpat = expatFile.readBytes()
            val repairedAscii = String(repairedExpat, Charsets.US_ASCII)
            assertTrue(repairedAscii.contains("getentropy\u0000"))
            assertTrue(repairedAscii.contains("GLIBC_2.25\u0000"))
            assertFalse(repairedAscii.contains("arc4random_buf"))
            assertFalse(repairedAscii.contains("GLIBC_2.36"))
            assertEquals(0x85.toByte(), repairedExpat[128])
        } finally {
            baseDir.deleteRecursively()
        }
    }

    @Test
    fun `isBox64DynarecNoise filters high frequency box64 spam while preserving real errors`() {
        assertTrue(com.ruralerides.snapvm.engine.WineContainerProcessManager.isBox64DynarecNoise("Special unaligned case fixed @0x123456"))
        assertTrue(com.ruralerides.snapvm.engine.WineContainerProcessManager.isBox64DynarecNoise("Marked db 0x7f80001000 as dirty"))
        assertTrue(com.ruralerides.snapvm.engine.WineContainerProcessManager.isBox64DynarecNoise("Warning: program break not found in elf"))
        assertFalse(com.ruralerides.snapvm.engine.WineContainerProcessManager.isBox64DynarecNoise("Box64 with Dynarec v0.3.2 built on Dec 2025"))
        assertFalse(com.ruralerides.snapvm.engine.WineContainerProcessManager.isBox64DynarecNoise("0024:err:x11drv:process_attach failed to connect"))
    }
}
