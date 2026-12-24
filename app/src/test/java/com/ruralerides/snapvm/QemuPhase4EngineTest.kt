package com.ruralerides.snapvm

import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.core.display.SnapDisplayHost
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.input.SnapGamepadXInputBridge
import com.ruralerides.snapvm.core.qemu.QemuGuestAgentBridge
import com.ruralerides.snapvm.core.qemu.QemuHypervisorOrchestrator
import com.ruralerides.snapvm.core.qemu.QemuLiveSnapshotManager
import com.ruralerides.snapvm.core.thermal.SnapThermalGovernor
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.QemuCapabilities
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/**
 * Unmocked Phase 4 QEMU Hypervisor, QCOW2 Snapshot & Guest-Agent Verification Suite
 * (`QemuPhase4EngineTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QemuPhase4EngineTest {

    private fun sampleArm64Vm(diskPath: String): VirtualMachineEntity = VirtualMachineEntity(
        id = 7,
        name = "Debian ARM64 VM",
        osFamily = "Linux",
        architecture = "aarch64",
        cpuCores = 4,
        ramLimitMb = 4096,
        primaryImageUri = diskPath,
        primaryImageName = "debian.qcow2",
        primaryImageFormat = "QCOW2",
        primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L,
        useKvmIfAvailable = true,
        gpuAccelMode = "VULKAN_VENUS",
        vgaCard = "virtio-gpu-pci",
        virtioBalloonEnabled = true
    )

    private fun writeSyntheticQcow2V3(
        target: File,
        virtualSizeBytes: Long,
        clusterBits: Int = 16,
        backingPath: String? = null
    ) {
        val backingBytes = backingPath?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        val headerSize = 104
        val backingOffset = if (backingBytes.isNotEmpty()) headerSize.toLong() else 0L
        val total = ByteArray(headerSize + backingBytes.size)
        val bb = ByteBuffer.wrap(total).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(QemuLiveSnapshotManager.QCOW2_MAGIC)
        bb.putInt(3) // version 3
        bb.putLong(backingOffset)
        bb.putInt(backingBytes.size)
        bb.putInt(clusterBits)
        bb.putLong(virtualSizeBytes)
        if (backingBytes.isNotEmpty()) {
            System.arraycopy(backingBytes, 0, total, headerSize, backingBytes.size)
        }
        FileOutputStream(target).use { it.write(total) }
    }

    @Test
    fun hypervisorHostProbingResolvesAvfGunyahKvmAndSafeMttcgFallback() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase4_probe").toFile()
        try {
            val orch = QemuHypervisorOrchestrator(tmpRoot)
            val missing = File(tmpRoot, "missing_dev")
            val fakeKvm = File(tmpRoot, "dev_kvm").apply { writeText("kvm") }
            val fakeGunyah = File(tmpRoot, "dev_gunyah").apply { writeText("gunyah") }

            val capsAll = QemuCapabilities(
                supportedAccelerators = setOf("tcg", "kvm", "gunyah"),
                supportedAudioBackends = setOf("pa", "none"),
                probeSucceeded = true
            )

            // 1. AVF pKVM wins on ARM64 when present
            val avfProbe = orch.probeHypervisorHost(fakeKvm, fakeGunyah, avfFeaturePresent = true, qemuCapabilities = capsAll, isArm64Guest = true)
            assertEquals(QemuHypervisorOrchestrator.HypervisorTier.ANDROID_AVF_PKVM, avfProbe.recommendedTier)

            // 2. Gunyah wins when AVF unavailable and /dev/gunyah readable
            val gunyahProbe = orch.probeHypervisorHost(fakeKvm, fakeGunyah, avfFeaturePresent = false, qemuCapabilities = capsAll, isArm64Guest = true)
            assertEquals(QemuHypervisorOrchestrator.HypervisorTier.GUNYAH_HYP, gunyahProbe.recommendedTier)

            // 3. KVM wins when /dev/kvm readable and /dev/gunyah absent
            val kvmProbe = orch.probeHypervisorHost(fakeKvm, missing, avfFeaturePresent = false, qemuCapabilities = capsAll, isArm64Guest = true)
            assertEquals(QemuHypervisorOrchestrator.HypervisorTier.KVM_KERNEL, kvmProbe.recommendedTier)

            // 4. Safe MTTCG fallback when no kernel hypervisor node exists
            val tcgProbe = orch.probeHypervisorHost(missing, missing, avfFeaturePresent = false, qemuCapabilities = capsAll, isArm64Guest = true)
            assertEquals(QemuHypervisorOrchestrator.HypervisorTier.MTTCG_TURBO, tcgProbe.recommendedTier)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun buildLaunchBlueprintWiresVenusGpuVirtioSoundQmpQgaSocketsXInputAndThermal() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase4_launch").toFile()
        try {
            val orch = QemuHypervisorOrchestrator(tmpRoot)
            val displayHost = SnapDisplayHost(tmpRoot)
            val audioEngine = SnapAudioEngine(tmpRoot)
            val gpuMgr = GpuDriverManager(tmpRoot)
            val gamepadBridge = SnapGamepadXInputBridge()
            gamepadBridge.registerDevice(99, "DualSense Wireless Controller")

            val diskFile = File(tmpRoot, "debian.qcow2")
            writeSyntheticQcow2V3(diskFile, 32L * 1024L * 1024L * 1024L)
            val vm = sampleArm64Vm(diskFile.absolutePath)

            // Persist custom Phase 4 hypervisor profile and reload
            val saved = orch.saveProfile(
                QemuHypervisorOrchestrator.QemuHypervisorProfile(
                    vmId = "vm_${vm.id}",
                    preferredTier = QemuHypervisorOrchestrator.HypervisorTier.MTTCG_TURBO,
                    gpuProfile = QemuHypervisorOrchestrator.VirtioGpuProfile.VULKAN_VENUS,
                    venusHostMemMb = 768,
                    enableVirtioSound = true,
                    enableVirtioBalloonFreePageReporting = true,
                    enableQemuGuestAgent = true,
                    enableQmpUnixSocket = true,
                    tcgTbSizeMb = 1024
                )
            )
            val reloaded = orch.loadProfile("vm_${vm.id}")
            assertEquals(saved, reloaded)

            val adreno830 = GpuDriverManager.GpuHardwareInfo(
                deviceName = "Adreno (TM) 830",
                architecture = GpuDriverManager.GpuArchitecture.ADRENO_8XX.name,
                adrenoModelNumber = 830
            )
            val criticalThermal = SnapThermalGovernor.ThermalGovernorState(
                tier = SnapThermalGovernor.ThermalTier.CRITICAL,
                recommendedShaderThreads = 1,
                recommendedFpsCap = 30
            )
            val caps = QemuCapabilities(
                supportedAccelerators = setOf("tcg"),
                supportedAudioBackends = setOf("pa", "none"),
                probeSucceeded = true
            )

            val blueprint = orch.buildLaunchBlueprint(
                vm = vm,
                nativeLibraryDir = "/data/app/lib/arm64",
                displayHost = displayHost,
                audioEngine = audioEngine,
                gpuDriverManager = gpuMgr,
                gamepadBridge = gamepadBridge,
                thermalState = criticalThermal,
                qemuCapabilities = caps,
                kvmDeviceFile = File(tmpRoot, "no_kvm"),
                gunyahDeviceFile = File(tmpRoot, "no_gunyah"),
                gpuHardwareOverride = adreno830,
                gpuQuirksOverride = gpuMgr.computeRecommendedQuirks(adreno830)
            )

            assertEquals(QemuHypervisorOrchestrator.HypervisorTier.MTTCG_TURBO, blueprint.resolvedTier)
            // Under CRITICAL thermal tier, MTTCG tb-size is proactively capped to 256 MB
            assertEquals("tcg,thread=multi,tb-size=256", blueprint.resolvedAcceleratorArg)
            assertTrue(blueprint.argv.any { it.contains("qmp.sock") })
            assertTrue(blueprint.argv.any { it.contains("qga.sock") })
            assertTrue(blueprint.argv.any { it.contains("org.qemu.guest_agent.0") })
            assertTrue(blueprint.argv.any { it.contains("virtio-sound-pci") })
            assertTrue(blueprint.argv.any { it.contains("virtio-balloon-pci") && it.contains("free-page-reporting=on") })
            assertEquals("1", blueprint.env["VIRGL_USE_VENUS"])
            assertEquals("768", blueprint.env["SNAPVM_VENUS_HOSTMEM_MB"])
            assertEquals("sysmem", blueprint.env["TU_DEBUG"])
            assertEquals("1", blueprint.env["SNAPVM_XINPUT_CONNECTED_SLOTS"])
            assertEquals("30", blueprint.env["SNAPVM_DISPLAY_FPS_CAP"])
            assertTrue(blueprint.env["PULSE_SERVER"].orEmpty().startsWith("unix:"))
            assertTrue(blueprint.qcow2L2CacheOpts.contains("l2-cache-size="))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun qcow2HeaderInspectorParsesValidV3AndQmpCommandsBlockInjection() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase4_qcow2").toFile()
        try {
            val mgr = QemuLiveSnapshotManager(tmpRoot)
            val diskFile = File(tmpRoot, "overlay.qcow2")
            val virtualSize = 64L * 1024L * 1024L * 1024L
            writeSyntheticQcow2V3(
                target = diskFile,
                virtualSizeBytes = virtualSize,
                clusterBits = 16,
                backingPath = "/data/base/win11_base.qcow2"
            )

            val info = mgr.inspectQcow2Header(diskFile)
            assertTrue("Expected valid QCOW2 v3 header: ${info.error}", info.validQcow2)
            assertEquals(3, info.version)
            assertEquals(65536, info.clusterSizeBytes)
            assertEquals(virtualSize, info.virtualSizeBytes)
            assertEquals("/data/base/win11_base.qcow2", info.backingFilePath)
            assertTrue(info.thinProvisionSavedBytes > 60L * 1024L * 1024L * 1024L)

            val badDisk = File(tmpRoot, "not_qcow2.img").apply { writeBytes(ByteArray(128) { 0x42 }) }
            val badInfo = mgr.inspectQcow2Header(badDisk)
            assertFalse(badInfo.validQcow2)

            // Verify QMP JSON-RPC builders sanitize snapshot tags against monitor command injection
            val saveCmd = JSONObject(mgr.buildQmpSaveVmStateCommand("clean; quit\nmalicious"))
            assertEquals("human-monitor-command", saveCmd.getString("execute"))
            val cmdLine = saveCmd.getJSONObject("arguments").getString("command-line")
            assertFalse("Command line must not contain semicolon or newline: $cmdLine", cmdLine.contains(";") || cmdLine.contains("\n"))

            val extSnap = JSONObject(mgr.buildQmpExternalLiveSnapshotCommand("drive0", "/tmp/snap1.qcow2"))
            assertEquals("blockdev-snapshot-sync", extSnap.getString("execute"))
            assertEquals("/tmp/snap1.qcow2", extSnap.getJSONObject("arguments").getString("snapshot-file"))

            val balloon = JSONObject(mgr.buildQmpBalloonTargetCommand(100)) // clamped to min 256 MB
            assertEquals(256L * 1024L * 1024L, balloon.getJSONObject("arguments").getLong("value"))

            // Atomic snapshot catalog CRUD
            val listAfterAdd = mgr.registerSnapshot(
                QemuLiveSnapshotManager.VmSnapshotRecord(
                    snapshotId = "pre_update",
                    vmId = "vm_7",
                    label = "Before Kernel Upgrade",
                    overlayFilePath = diskFile.absolutePath,
                    backingFilePath = "/data/base/win11_base.qcow2",
                    includesRamState = true,
                    createdAtEpochMs = 1_700_000_000_000L
                )
            )
            assertEquals(1, listAfterAdd.size)
            assertEquals("pre_update", mgr.listSnapshots("vm_7").first().snapshotId)
            val listAfterDel = mgr.deleteSnapshotRecord("vm_7", "pre_update", deleteOverlayFile = false)
            assertTrue(listAfterDel.isEmpty())
            assertTrue("Overlay file should remain when deleteOverlayFile=false", diskFile.exists())
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun qemuGuestAgentBridgeEncodesStructuredCommandsAndDecodesLiveTelemetry() {
        val bridge = QemuGuestAgentBridge()

        val execJson = JSONObject(
            bridge.buildGuestExecCommand(
                executablePath = "/usr/bin/echo",
                args = listOf("hello; rm -rf /", "literal arg"),
                captureOutput = true
            )
        )
        assertEquals("guest-exec", execJson.getString("execute"))
        val execArgs = execJson.getJSONObject("arguments")
        assertEquals("/usr/bin/echo", execArgs.getString("path"))
        assertEquals(2, execArgs.getJSONArray("arg").length())
        assertEquals("hello; rm -rf /", execArgs.getJSONArray("arg").getString(0))

        val osResp = """
            {"return":{"id":"debian","name":"Debian GNU/Linux","pretty-name":"Debian 13 (Trixie)","version":"13","kernel-release":"6.12.0-arm64","machine":"aarch64"}}
        """.trimIndent()
        val osInfo = bridge.parseOsInfoResponse(osResp)
        assertNotNull(osInfo)
        assertEquals("Debian 13 (Trixie)", osInfo!!.prettyName)
        assertEquals("aarch64", osInfo.machine)

        val netResp = """
            {"return":[{"name":"eth0","hardware-address":"52:54:00:12:34:56","ip-addresses":[{"ip-address":"10.0.2.15","ip-address-type":"ipv4"},{"ip-address":"fe80::1","ip-address-type":"ipv6"}]}]}
        """.trimIndent()
        val ifaces = bridge.parseNetworkInterfacesResponse(netResp)
        assertEquals(1, ifaces.size)
        assertEquals(listOf("10.0.2.15"), ifaces[0].ipv4Addresses)
        assertEquals(listOf("fe80::1"), ifaces[0].ipv6Addresses)

        val capsResp = """
            {"return":{"version":"9.2.0","supported_commands":[{"name":"guest-ping","enabled":true},{"name":"guest-exec","enabled":true},{"name":"guest-disabled","enabled":false}]}}
        """.trimIndent()
        val caps = bridge.parseGuestInfoResponse(capsResp)
        assertNotNull(caps)
        assertEquals("9.2.0", caps!!.agentVersion)
        assertTrue("guest-exec" in caps.supportedCommands)
        assertFalse("guest-disabled" in caps.supportedCommands)

        assertEquals(2, bridge.parseFsFreezeCountResponse("""{"return": 2}"""))
        assertTrue(bridge.telemetry.value.qgaConnected)
        assertEquals(2, bridge.telemetry.value.frozenFilesystemsCount)
    }
}
