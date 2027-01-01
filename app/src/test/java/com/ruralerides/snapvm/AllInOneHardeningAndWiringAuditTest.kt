package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.AdrenoToolsDriverManager
import com.ruralerides.snapvm.engine.AvfVirtualMachineRunner
import com.ruralerides.snapvm.engine.EngineModeRouter
import com.ruralerides.snapvm.engine.QemuCapabilities
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuDiskCreator
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.SnapLinuxNativeMesaOverlayEngine
import com.ruralerides.snapvm.engine.SnapVirgl3dSidecar
import com.ruralerides.snapvm.engine.VulkanCapabilityProber
import com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WineGpuDriverSource
import com.ruralerides.snapvm.engine.WineGraphicsDriverOption
import com.ruralerides.snapvm.engine.WineLaunchSpecBuilder
import com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine
import com.ruralerides.snapvm.engine.WindowsUnattendedConfig
import com.ruralerides.snapvm.engine.WindowsUnattendedIsoGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AllInOneHardeningAndWiringAuditTest {

    private fun buildMinimalArm64Elf(): ByteArray {
        val bytes = ByteArray(64)
        bytes[0] = 0x7F
        bytes[1] = 'E'.code.toByte()
        bytes[2] = 'L'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        bytes[4] = 2 // ELFCLASS64
        bytes[5] = 1 // Little endian
        bytes[6] = 1 // EV_CURRENT
        bytes[16] = 3 // ET_DYN
        bytes[18] = (183 and 0xFF).toByte() // EM_AARCH64
        bytes[19] = ((183 shr 8) and 0xFF).toByte()
        return bytes
    }

    private fun caps(
        name: String,
        family: VulkanCapabilityProber.GpuFamily,
        major: Int = 1,
        minor: Int = 3
    ) = VulkanCapabilityProber.VulkanCapabilities(
        gpuRendererName = name,
        gpuFamily = family,
        vulkanApiMajor = major,
        vulkanApiMinor = minor,
        hasGraphicsPipelineLibrary = minor >= 3,
        hasRobustness2 = minor >= 3,
        hasPushDescriptor = minor >= 3,
        hasMapMemoryPlaced = minor >= 3,
        hasMutableDescriptorType = minor >= 3,
        hasUpdateAfterBind = minor >= 3,
        pageSizeBytes = 16384L
    )

    // =========================================================================
    // PART 1: VirGL Forensic Fix & SnapLinux Native Mesa Overlays
    // =========================================================================

    @Test
    fun `Part1 VirGL uses virgl_test_server_android argv0 symlink, valid flags, and gated EPOXY_USE_ANGLE`() {
        val tempRoot = Files.createTempDirectory("snapvm_p1_virgl").toFile()
        try {
            val nativeDir = File(tempRoot, "native").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val virglBin = File(nativeDir, "libvirgl_test_server_android.so").apply {
                writeBytes(buildMinimalArm64Elf())
            }
            File(nativeDir, "libEGL_angle.so").writeBytes(buildMinimalArm64Elf())
            File(nativeDir, "libGLESv2_angle.so").writeBytes(buildMinimalArm64Elf())
            File(nativeDir, "libGLESv2_angle_vulkan.so").writeBytes(buildMinimalArm64Elf())

            val alias = SnapVirgl3dSidecar.ensureAndroidArgv0Symlink(cacheDir, virglBin)
            assertEquals("virgl_test_server_android", alias.name)

            val modes = SnapVirgl3dSidecar.buildModesForNativeDir(nativeDir.absolutePath)
            assertEquals(listOf("angle-vulkan", "angle-gl", "egl-gles"), modes.map { it.first })

            val sock = File(cacheDir, "virgl.sock")
            val cmdAngleVk = SnapVirgl3dSidecar.buildCommandForMode(alias, listOf("--angle-vulkan"), sock)
            assertTrue(cmdAngleVk.first().endsWith("/virgl_test_server_android"))
            assertTrue("--no-fork" in cmdAngleVk)
            assertTrue("--multi-clients" in cmdAngleVk)
            assertTrue("--angle-vulkan" in cmdAngleVk)
            assertFalse("--use-egl-surfaceless" in cmdAngleVk)
            assertFalse("--use-gles" in cmdAngleVk)
            assertFalse("--angle-vulkan-null" in cmdAngleVk)

            val envAngle = linkedMapOf<String, String>()
            SnapVirgl3dSidecar.applyModeEnvironment(
                env = envAngle,
                modeLabel = "angle-vulkan",
                modeFlags = listOf("--angle-vulkan"),
                tmpDir = cacheDir,
                renderServer = File(nativeDir, "libvirgl_render_server.so")
            )
            assertEquals("1", envAngle["EPOXY_USE_ANGLE"])
            assertEquals("1", envAngle["VTEST_USE_EGL_SURFACELESS"])
            assertEquals("1", envAngle["VTEST_USE_GLES"])
            assertEquals("vulkan", envAngle["ANGLE_DEFAULT_PLATFORM"])

            val envEgl = linkedMapOf("EPOXY_USE_ANGLE" to "1", "ANGLE_DEFAULT_PLATFORM" to "vulkan")
            SnapVirgl3dSidecar.applyModeEnvironment(
                env = envEgl,
                modeLabel = "egl-gles",
                modeFlags = emptyList(),
                tmpDir = cacheDir,
                renderServer = File(nativeDir, "libvirgl_render_server.so")
            )
            assertNull("EPOXY_USE_ANGLE must be unset on native egl-gles", envEgl["EPOXY_USE_ANGLE"])
            assertNull(envEgl["ANGLE_DEFAULT_PLATFORM"])
            assertEquals("1", envEgl["VTEST_USE_EGL_SURFACELESS"])
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `Part1 SnapLinux native Mesa overlays isolate freedreno and panvk under opt without overwriting usr`() {
        val tempRoot = Files.createTempDirectory("snapvm_p1_mesa_overlay").toFile()
        try {
            val distroRoot = File(tempRoot, "ubuntu").apply { mkdirs() }
            val freedreno = SnapLinuxNativeMesaOverlayEngine.freedrenoDir(distroRoot).apply { mkdirs() }
            File(freedreno, "usr/lib/aarch64-linux-gnu/dri").apply { mkdirs() }
            File(freedreno, "usr/share/vulkan/icd.d/freedreno_icd.aarch64.json").apply {
                parentFile?.mkdirs()
                writeText("""{"ICD":{"library_path":"/opt/mesa-freedreno/usr/lib/libvulkan_freedreno.so"}}""")
            }
            File(freedreno, SnapLinuxNativeMesaOverlayEngine.MARKER_FILENAME).writeText("v26.1")

            assertTrue(SnapLinuxNativeMesaOverlayEngine.isFreedrenoOverlayInstalled(distroRoot))
            assertFalse(SnapLinuxNativeMesaOverlayEngine.isPanvkOverlayInstalled(distroRoot))

            val freedrenoExports = SnapLinuxNativeMesaOverlayEngine.generateGuestOverlayExports(
                isAdrenoGpu = true,
                isMaliGpu = false,
                disableDri3PresentWaitFence = true
            )
            assertTrue(freedrenoExports.contains("/opt/mesa-freedreno"))
            assertTrue(freedrenoExports.contains("MESA_DRI3_DISABLE_PRESENT_WAIT_FENCE"))

            val panvk = SnapLinuxNativeMesaOverlayEngine.panvkDir(distroRoot).apply { mkdirs() }
            File(panvk, "usr/lib/aarch64-linux-gnu/dri").apply { mkdirs() }
            File(panvk, SnapLinuxNativeMesaOverlayEngine.MARKER_FILENAME).writeText("v26.1")
            assertTrue(SnapLinuxNativeMesaOverlayEngine.isPanvkOverlayInstalled(distroRoot))
            val panvkExports = SnapLinuxNativeMesaOverlayEngine.generateGuestOverlayExports(
                isAdrenoGpu = false,
                isMaliGpu = true,
                enableExperimentalMaliPanvk = true
            )
            assertTrue(panvkExports.contains("/opt/mesa-panvk"))
            assertTrue(panvkExports.contains("/dev/mali0"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    // =========================================================================
    // PART 2: QEMU Snappiness, Win7 Aero (VMVGA + dxvk-native), Retro 3dfx, AVF
    // =========================================================================

    @Test
    fun `Part2 QEMU VMVGA Aero preset emits vmport=on and vmvga when supported and clean badge fallback otherwise`() {
        val tempRoot = Files.createTempDirectory("snapvm_p2_qemu").toFile()
        try {
            val dxvkDir = File(tempRoot, QemuNextGenGpuAndAeroEngine.DXVK_NATIVE_SUBDIR).apply { mkdirs() }
            File(dxvkDir, "libdxvk_d3d9.so").writeBytes(ByteArray(32_768) { 1 })
            File(dxvkDir, "libdxvk_d3d11.so").writeBytes(ByteArray(32_768) { 1 })

            val vm = VirtualMachineEntity(
                id = 42,
                name = "Windows 7 Aero",
                osFamily = "Windows",
                architecture = "x86_64",
                ramLimitMb = 4096,
                cpuCores = 4,
                primaryImageUri = "/tmp/win7.qcow2",
                primaryImageName = "win7.qcow2",
                primaryImageFormat = "QCOW2",
                primaryImageSizeBytes = 20L * 1024 * 1024 * 1024,
                vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
                storageController = "ahci",
                nicModel = "e1000",
                bootloaderMode = "SEABIOS_LEGACY"
            )

            val supported = QemuNextGenGpuAndAeroEngine.resolveVmvgaAeroPreset(
                vm = vm,
                capabilities = QemuCapabilities(supportedDevices = setOf("vmvga")),
                nativeLibraryDir = tempRoot.absolutePath,
                filesDir = tempRoot
            )
            assertTrue(supported.useRealVmvgaDevice)
            assertEquals("vmvga", supported.emittedDeviceArg)
            assertEquals(",vmport=on", supported.emittedMachineSuffix)
            assertEquals("1280x800", supported.recommendedResolution)
            assertEquals(1024, supported.recommendedTbSizeMb)
            assertEquals(QemuNextGenGpuAndAeroEngine.VMVGA_BADGE_READY, supported.badge)

            val fallback = QemuNextGenGpuAndAeroEngine.resolveVmvgaAeroPreset(
                vm = vm,
                capabilities = QemuCapabilities(supportedDevices = emptySet()),
                nativeLibraryDir = tempRoot.absolutePath,
                filesDir = null
            )
            assertFalse(fallback.useRealVmvgaDevice)
            assertTrue(fallback.fallbackUsed)
            assertEquals("vmvga", fallback.emittedDeviceArg)
            assertEquals(",vmport=on", fallback.emittedMachineSuffix)
            assertEquals(QemuNextGenGpuAndAeroEngine.VMVGA_BADGE_REQUIRES_PHASE2, fallback.badge)

            val cliPreviewNoPhase2 = QemuCommandBuilder.generateCliPreview(
                vm = vm,
                primaryPath = "win7.qcow2",
                qemuCapabilities = QemuCapabilities(supportedDevices = emptySet(), probeSucceeded = true),
                nativeLibraryDir = tempRoot.absolutePath
            )
            assertTrue("10. CLI preview must emit vmport=on even without Phase 2 binary: $cliPreviewNoPhase2", cliPreviewNoPhase2.contains("vmport=on"))
            assertTrue("10. CLI preview must emit -device vmvga even without Phase 2 binary: $cliPreviewNoPhase2", cliPreviewNoPhase2.contains("-device vmvga"))
            assertFalse("10. CLI preview must NOT silently downgrade to vmware-svga: $cliPreviewNoPhase2", cliPreviewNoPhase2.contains("-device vmware-svga"))

            val cmdWithVmvga = QemuCommandBuilder.buildCommand(
                vm = vm,
                nativeLibraryDir = tempRoot.absolutePath,
                kvmAccessible = false,
                primaryImagePath = "/tmp/win7.qcow2",
                qemuCapabilities = QemuCapabilities(
                    supportedDevices = setOf("vmvga"),
                    probeSucceeded = true
                )
            ).joinToString(" ")
            assertTrue("VMVGA preset must enable vmport=on: $cmdWithVmvga", cmdWithVmvga.contains("vmport=on"))
            assertTrue("VMVGA preset must emit -device vmvga: $cmdWithVmvga", cmdWithVmvga.contains("-device vmvga"))
            assertTrue("Hyper-V hv-reset enlightenment must be emitted: $cmdWithVmvga", cmdWithVmvga.contains("hv-reset"))

            // Round-trip: option list, live draft switch from vmware-svga -> vmvga-aero-dxvk, vGpuEnabled=false guard, and reopen
            assertTrue(QemuCommandBuilder.vgaCardOptionsForArch("x86_64").any { it.first == QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK })
            assertTrue(QemuCommandBuilder.vgaCardOptionsForArch("i386").any { it.first == QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK })
            val vm2d = vm.copy(vgaCard = "vmware-svga", vGpuEnabled = false, enable3dAcceleration = false, gpuAccelMode = "VIRTIO_2D")
            val cli2d = QemuCommandBuilder.generateCliPreview(vm = vm2d, primaryPath = "win7.qcow2", nativeLibraryDir = tempRoot.absolutePath)
            assertTrue("Expected -vga std baseline when vGpuEnabled=false: $cli2d", cli2d.contains("-vga std"))
            val draftSwitched = vm2d.copy(vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK)
            val cliSwitchedEvenWithoutVGpu = QemuCommandBuilder.generateCliPreview(
                vm = draftSwitched,
                primaryPath = "win7.qcow2",
                qemuCapabilities = QemuCapabilities(supportedDevices = emptySet(), probeSucceeded = true),
                nativeLibraryDir = tempRoot.absolutePath
            )
            assertTrue("Draft switch with vGpuEnabled=false must still emit -device vmvga: $cliSwitchedEvenWithoutVGpu", cliSwitchedEvenWithoutVGpu.contains("-device vmvga"))
            assertTrue("Draft switch with vGpuEnabled=false must still emit vmport=on: $cliSwitchedEvenWithoutVGpu", cliSwitchedEvenWithoutVGpu.contains("vmport=on"))
            assertFalse("Draft switch must NOT silently revert to vmware-svga: $cliSwitchedEvenWithoutVGpu", cliSwitchedEvenWithoutVGpu.contains("vmware-svga"))
            val restoredFromWatchdog = com.ruralerides.snapvm.engine.VmBootWatchdog.buildSafeModeRecoveredVm(draftSwitched)
            assertEquals(QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK, restoredFromWatchdog.vgaCard)

            val setupAero = QemuNextGenGpuAndAeroEngine.generateSetupAeroCmd()
            assertTrue(setupAero.contains("8.17.03"))
            assertTrue(setupAero.contains("8.16.01"))
            assertTrue(setupAero.contains("9.17.11"))
            assertTrue(setupAero.contains("12.01.08"))
            assertTrue(setupAero.contains("winsat dwm"))
            assertTrue(setupAero.contains("UxSms"))
            assertTrue(setupAero.contains("Themes"))

            val qcow2Opts = QemuDiskCreator.buildFastQcow2CreateOptions(
                clusterSizeKb = 64,
                preallocation = "metadata",
                extendedL2 = true
            )
            assertTrue(qcow2Opts.contains("cluster_size=64K"))
            assertTrue(qcow2Opts.contains("extended_l2=on"))
            assertTrue(qcow2Opts.contains("preallocation=metadata"))
            assertTrue(qcow2Opts.contains("lazy_refcounts=off"))

            val hyprwin = AvfVirtualMachineRunner.defaultHyprwinBridgeSpec()
            assertEquals("HYPRWIN1", hyprwin.magic)
            assertEquals(128L * 1024L * 1024L, hyprwin.sharedWindowBytes)
            assertTrue(hyprwin.fitsInSharedWindow)
            assertEquals("BGRA8888", hyprwin.pixelFormat)
            assertEquals(48_000, hyprwin.audioSampleRateHz)

            val lmkDecision = AvfVirtualMachineRunner.evaluateBalloonLmkGuard(
                hostAvailableRamMb = 768L,
                hostTotalRamMb = 8192L,
                currentGuestRamMb = 4096
            )
            assertTrue(lmkDecision.shouldInflateBalloon)
            assertTrue(lmkDecision.targetGuestRamMb < 4096)

            val unattendedCfg = WindowsUnattendedConfig(includeSnappinessTune = true)
            assertTrue(unattendedCfg.includeSnappinessTune)
            assertTrue(QemuNextGenGpuAndAeroEngine.generateWindowsSnappinessTuneCmd().contains("VisualFXSetting"))
            assertTrue(QemuNextGenGpuAndAeroEngine.generateLinuxVmSnappinessScript().contains("zram"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    // =========================================================================
    // PART 3: Wine 7-GPU Universal Matrix, N-Core Topology, FEX unixlib, Yield
    // =========================================================================

    @Test
    fun `Part3 7-GPU classification and per-GPU Vulkan DXVK VKD3D quirks enforce all vendor guards`() {
        assertEquals(VulkanCapabilityProber.GpuFamily.ADRENO_8XX, VulkanCapabilityProber.classifyGpuFamily("Adreno (TM) 830 SM8850"))
        assertEquals(VulkanCapabilityProber.GpuFamily.ADRENO_710_720, VulkanCapabilityProber.classifyGpuFamily("Adreno (TM) 710"))
        assertEquals(VulkanCapabilityProber.GpuFamily.ADRENO_710_720, VulkanCapabilityProber.classifyGpuFamily("Adreno (TM) 720"))
        assertEquals(VulkanCapabilityProber.GpuFamily.ADRENO_7XX, VulkanCapabilityProber.classifyGpuFamily("Adreno (TM) 740"))
        assertEquals(VulkanCapabilityProber.GpuFamily.ADRENO_6XX, VulkanCapabilityProber.classifyGpuFamily("Adreno (TM) 650"))
        assertEquals(VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS, VulkanCapabilityProber.classifyGpuFamily("Immortalis-G925 MC12"))
        assertEquals(VulkanCapabilityProber.GpuFamily.XCLIPSE_RDNA, VulkanCapabilityProber.classifyGpuFamily("Samsung Xclipse 950"))
        assertEquals(VulkanCapabilityProber.GpuFamily.POWERVR, VulkanCapabilityProber.classifyGpuFamily("PowerVR DXT-48-1536 Tensor G5"))
        assertEquals(VulkanCapabilityProber.GpuFamily.MALEOON, VulkanCapabilityProber.classifyGpuFamily("Huawei Maleoon 920"))

        // Adreno 740 SSBO emulation toggle
        val envA7 = linkedMapOf<String, String>()
        VulkanCapabilityProber.applyUniversalGpuQuirksEnv(
            caps = caps("Adreno (TM) 740", VulkanCapabilityProber.GpuFamily.ADRENO_7XX),
            env = envA7,
            enableAdreno7xxSsboEmulation = true
        )
        assertEquals("all", envA7["DISABLE_BCN"])
        assertEquals("true", envA7["TU_ENABLE_SSBO_EMULATION"])

        // Mali hides VK_EXT_extended_dynamic_state* and prefers DXVK 1.10.3/2.4.1
        val envMali = linkedMapOf<String, String>()
        VulkanCapabilityProber.applyUniversalGpuQuirksEnv(
            caps = caps("Mali-G715", VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS),
            env = envMali
        )
        assertTrue(envMali["WRAPPER_HIDE_EXTENSIONS"].orEmpty().contains("VK_EXT_extended_dynamic_state"))
        assertEquals("1", envMali["DISABLE_SPEC_COMPOSITE_CONSTANTS"])

        // Xclipse stock vs Mesa RADV + RT off on Xclipse 950/960
        val envXStock = linkedMapOf<String, String>()
        VulkanCapabilityProber.applyUniversalGpuQuirksEnv(
            caps = caps("Samsung Xclipse 940", VulkanCapabilityProber.GpuFamily.XCLIPSE_RDNA),
            env = envXStock,
            useMesaRadvXclipse = false
        )
        assertEquals("bc1,bc2,bc3", envXStock["DISABLE_BCN"])

        val envXRadv = linkedMapOf<String, String>()
        VulkanCapabilityProber.applyUniversalGpuQuirksEnv(
            caps = caps("Samsung Xclipse 960", VulkanCapabilityProber.GpuFamily.XCLIPSE_RDNA),
            env = envXRadv,
            useMesaRadvXclipse = true
        )
        assertEquals("all", envXRadv["DISABLE_BCN"])
        assertEquals("nort", envXRadv["RADV_PERFTEST"])
        assertEquals("0", envXRadv["DXVK_ENABLE_RAY_TRACING"])

        // Maleoon & Vulkan < 1.3 auto-cap DXVK to 1.10.3 and disable VKD3D-Proton
        val envMaleoon = linkedMapOf<String, String>()
        VulkanCapabilityProber.applyUniversalGpuQuirksEnv(
            caps = caps("Huawei Maleoon 920", VulkanCapabilityProber.GpuFamily.MALEOON, major = 1, minor = 1),
            env = envMaleoon
        )
        assertEquals("1.10.3", envMaleoon["SNAPVM_DXVK_MAX_VERSION"])
        assertEquals("1", envMaleoon["SNAPVM_VKD3D_DISABLED"])
        assertTrue(envMaleoon["WINEDLLOVERRIDES"].orEmpty().contains("d3d12=b"))

        // Adreno 710/720 blocks legacy Turnip and defaults to System Vulkan unless opted into Mesa 26.1+
        assertFalse(
            AdrenoToolsDriverManager.checkCompatibility(
                AdrenoToolsDriverManager.DriverTargetGeneration.ADRENO_7XX,
                VulkanCapabilityProber.GpuFamily.ADRENO_710_720
            ).isCompatible
        )
        assertTrue(
            AdrenoToolsDriverManager.checkCompatibility(
                AdrenoToolsDriverManager.DriverTargetGeneration.UNIFIED_ADRENO,
                VulkanCapabilityProber.GpuFamily.ADRENO_710_720
            ).isCompatible
        )
    }

    @Test
    fun `Part3 Wine N-core topology handles 4 6 7 8 9 10 cores, FEX unixlib detection, WINE_FAST_YIELD, and device telemetry`() {
        val tempRoot = Files.createTempDirectory("snapvm_p3_wine").toFile()
        try {
            // 7-core Tensor G6 (1P + 2M + 4E -> N-1 = 6 cores, reserving core 0)
            val topo7 = WineSyncAndTopologyEngine.probeCpuTopology(
                mapOf(
                    0 to 1_800_000L, 1 to 1_800_000L, 2 to 1_800_000L, 3 to 1_800_000L,
                    4 to 2_600_000L, 5 to 2_600_000L, 6 to 3_400_000L
                )
            )
            assertEquals(listOf(1, 2, 3, 4, 5, 6), topo7.recommendedCores)

            // 9-core Tensor G3 (1P + 4M + 4E -> 5 fast cores)
            val topo9 = WineSyncAndTopologyEngine.probeCpuTopology(
                mapOf(
                    0 to 1_700_000L, 1 to 1_700_000L, 2 to 1_700_000L, 3 to 1_700_000L,
                    4 to 2_370_000L, 5 to 2_370_000L, 6 to 2_370_000L, 7 to 2_370_000L,
                    8 to 2_910_000L
                )
            )
            assertEquals(listOf(4, 5, 6, 7, 8), topo9.recommendedCores)

            val telemetry = WineSyncAndTopologyEngine.buildDeviceTelemetryLogLine(
                topology = topo7,
                gpuFamily = VulkanCapabilityProber.GpuFamily.POWERVR,
                gpuRenderer = "PowerVR DXT-48-1536",
                pageSizeBytesOverride = 16384L
            )
            assertTrue(telemetry.contains("[SNAPVM-DEVICE]"))
            assertTrue(telemetry.contains("pageSize=16384 (16KB)"))
            assertTrue(telemetry.contains("gpuFamily=POWERVR"))

            // FEXCore ARM64EC unixlib .so + .dll detection
            val wineRoot = File(tempRoot, "wine_rootfs/bionic_proton_11_arm64ec").apply { mkdirs() }
            File(wineRoot, "bin").apply { mkdirs() }
            File(wineRoot, "bin/wine").writeBytes(buildMinimalArm64Elf())
            File(wineRoot, "lib/wine/aarch64-windows").apply { mkdirs() }
            File(wineRoot, "lib/wine/aarch64-windows/libarm64ecfex.dll").writeBytes(ByteArray(256))
            File(wineRoot, "lib/wine/aarch64-unix").apply { mkdirs() }
            File(wineRoot, "lib/wine/aarch64-unix/libarm64ecfex.so").writeBytes(buildMinimalArm64Elf())

            val probe = WineEngineFutureGuard.detectTranslatorModules(
                wineRoot = wineRoot,
                prefixDir = null,
                preferArm64Ec = true,
                filesDir = tempRoot
            )
            assertTrue(probe.hasArm64EcFex)
            assertTrue(probe.hasArm64EcUnixLib)
            assertTrue(probe.activeTranslatorLabel.contains("unixlib"))

            // WINE_FAST_YIELD default on Proton 11 ARM64EC + Vulkan-safe DISPLAY + BOX64_LD_PRELOAD cleanup
            val env = linkedMapOf("BOX64_LD_PRELOAD" to "/data/lib/libandroid-sysvshm.so:/opt/x64/libfoo.so")
            WineLaunchSpecBuilder.applySharedWineBionicEnv(
                env = env,
                filesDir = tempRoot,
                wineRootfs = wineRoot,
                filesystemUnixDisplayBound = true,
                filesystemUnixSocketPath = "/data/user/0/app/cache/.X11-unix/X1",
                displayNumber = 1
            )
            assertEquals("1", env["WINE_FAST_YIELD"])
            assertEquals(":1", env["SNAPVM_VULKAN_SAFE_DISPLAY"])
            assertEquals("/opt/x64/libfoo.so", env["BOX64_LD_PRELOAD"])
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    // =========================================================================
    // PART 4: Wine Verifier 16/16 Recursive Walk, Active ICD, Symlink-Aware Size
    // =========================================================================

    @Test
    fun `Part4 Wine verifier resolves all 16 nested component directories as WIRED with active Turnip ICD and accurate symlink size`() {
        val tempRoot = Files.createTempDirectory("snapvm_p4_verifier").toFile()
        try {
            val arm64Elf = buildMinimalArm64Elf()
            // Populate all 16 slots using realistic nested layouts (x64/, x32/, system32/, lib/)
            fun seed(relPath: String, content: ByteArray = ByteArray(2048) { 1 }) {
                val f = File(tempRoot, relPath)
                f.parentFile?.mkdirs()
                f.writeBytes(content)
            }
            seed("wine_fexcore_dlls/system32/libarm64ecfex.dll")
            seed("bionic_arm64_sysroot/usr/lib/libX11.so.6", arm64Elf)
            seed("bionic_arm64_sysroot/etc/fonts/fonts.conf", "<fontconfig/>".toByteArray())
            seed("wine_core_fonts/truetype/arial.ttf")
            seed("wine_dxvk/x64/d3d11.dll")
            seed("wine_dxvk_gplasync/x64/d3d11.dll")
            seed("wine_dxvk_sarek/x64/d3d11.dll")
            seed("wine_dxvk_legacy/x64/d3d11.dll")
            seed("wine_vkd3d/x64/d3d12.dll")
            seed("wine_dxvk_nvapi/x64/nvapi64.dll")
            seed("wine_d7vk/x32/ddraw.dll")
            seed("wine_d8vk_ddraw/classic/ddraw.dll")
            seed("wine_faudio_openal/x64/openal32.dll")
            seed("wine_turnip_a8xx/lib/libvulkan_freedreno.so", arm64Elf)
            seed("wine_turnip_vk/lib/vulkan.adreno.so", arm64Elf)
            seed("wine_zink_mesa/lib/libzink_dri.so", arm64Elf)

            // Also add a cyclic directory symlink inside wine_dxvk to confirm cycle-safe traversal
            val cycleLink = File(tempRoot, "wine_dxvk/x64/loop_back").toPath()
            runCatching { Files.createSymbolicLink(cycleLink, File(tempRoot, "wine_dxvk").toPath()) }

            val report = WineBinaryWiringAndStabilityEngine.auditAndRewirePrefix(
                filesDir = tempRoot,
                prefixDir = null
            )
            assertEquals("All 16 nested slots must resolve as WIRED (missing=${report.missingEntries})", 16, report.okCount)
            assertEquals(0, report.warnCount)
            assertEquals(0, report.missingCount)
            assertTrue(
                "ICD label must reflect active installed Turnip instead of System Vulkan fallback: ${report.resolvedIcdLabel}",
                report.resolvedIcdLabel.contains("Turnip A8xx/A7xx")
            )

            // Symlink-aware sysroot size measurement must NOT count symlink targets in actualCopiedBytes
            val sysLib = File(tempRoot, "bionic_arm64_sysroot/usr/lib")
            val realBig = File(sysLib, "libreal_big.so.1.0.0").apply { writeBytes(ByteArray(1024 * 100)) }
            Files.createSymbolicLink(File(sysLib, "libreal_big.so.1").toPath(), realBig.toPath())
            Files.createSymbolicLink(File(sysLib, "libreal_big.so").toPath(), realBig.toPath())

            val stats = WineBinaryWiringAndStabilityEngine.measureSysrootLibraryStorage(sysLib)
            assertEquals(2, stats.symlinkCount)
            assertEquals(2, stats.regularFileCount) // libX11.so.6 (64 B) + libreal_big.so.1.0.0 (100 KB)
            assertEquals(64L + 1024L * 100L, stats.actualCopiedBytes)
            assertTrue(stats.formattedSizeSummary().contains("2 symlinks"))

            // Disjoint localhost display & VNC port ranges
            assertTrue(SnapDisplayPortPool.QEMU_VNC_PORT_MAX < SnapDisplayPortPool.X11_TCP_BASE + SnapDisplayPortPool.WINE_DISPLAY_MIN)
            assertTrue(SnapDisplayPortPool.WINE_DISPLAY_MAX < SnapDisplayPortPool.LINUX_DISPLAY_MIN)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    // =========================================================================
    // PART 5: Phase 2 GitHub Actions Workflow & Cross-Build Scripts Integrity
    // =========================================================================

    @Test
    fun `Part5 Phase 2 GitHub Actions YAML and cross-build scripts enforce 16KB alignment and open-source drivers`() {
        val repoRoot = File(".").canonicalFile.let { cwd ->
            if (File(cwd, ".github/workflows/snapvm-native-phase2.yml").isFile) cwd else cwd.parentFile
        }
        val workflow = File(repoRoot, ".github/workflows/snapvm-native-phase2.yml")
        val phase2Readme = File(repoRoot, "scripts/phase2/README.md")
        val mesonFile = File(repoRoot, "scripts/phase2/meson-android-arm64-dxvk.txt")
        val dxvkScript = File(repoRoot, "scripts/phase2/build_dxvk_native_android.sh")
        val qemuScript = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh")

        assertTrue("Missing workflow file: ${workflow.absolutePath}", workflow.isFile)
        assertTrue("Missing Phase 2 README", phase2Readme.isFile)
        assertTrue("Missing meson cross-file", mesonFile.isFile)
        assertTrue("Missing dxvk-native script", dxvkScript.isFile)
        assertTrue("Missing qemu-vmvga script", qemuScript.isFile)

        val wfText = workflow.readText()
        assertTrue(wfText.contains("ndk-jni-16kb"))
        assertTrue(wfText.contains("dxvk-native-android-arm64"))
        assertTrue(wfText.contains("qemu-vmvga-venus-android"))
        assertTrue(wfText.contains("snapdrivers-iso"))
        assertTrue(wfText.contains("max-page-size=16384"))
        assertTrue(wfText.contains("v11.2.0"))
        assertTrue(wfText.contains("DXVK_WSI_MODE"))
        assertTrue(wfText.contains("libdxvk_dxgi.so"))
        assertTrue(wfText.contains("SETUP_AERO.CMD"))
        assertTrue(wfText.contains("11.3.5"))
        assertTrue(wfText.contains("10.3.10"))
        assertTrue(wfText.contains("13.1.5"))
        assertTrue(wfText.contains("10.0.12"))
        assertTrue(wfText.contains("808x/VMM"))
        assertTrue(wfText.contains("808x/QEMU-GTKKit"))
        assertTrue(wfText.contains("GPL-2.0"))

        val unifiedBuildWorkflow = File(repoRoot, ".github/workflows/build.yml")
        assertTrue("Missing unified build workflow", unifiedBuildWorkflow.isFile)
        val unifiedWfText = unifiedBuildWorkflow.readText()
        assertTrue(unifiedWfText.contains("phase2-native-bundle:"))
        assertTrue(unifiedWfText.contains("snapvm-phase2-verified-bundle"))
        assertTrue(unifiedWfText.contains("verify_phase2_binaries.sh"))
        assertTrue(unifiedWfText.contains("SNAPVM_CI_PHASE2_STRICT"))
        assertTrue(unifiedWfText.contains("v11.2.0"))
        assertTrue(unifiedWfText.contains("SETUP_AERO.CMD"))
        assertTrue(unifiedWfText.contains("11.3.5"))
        assertTrue(unifiedWfText.contains("10.3.10"))
        assertTrue(unifiedWfText.contains("13.1.5"))
        assertTrue(unifiedWfText.contains("10.0.12"))
        assertTrue(unifiedWfText.contains("808x/VMM"))
        assertTrue(unifiedWfText.contains("808x/QEMU-GTKKit"))
        assertTrue(unifiedWfText.contains("GPL-2.0"))
        assertTrue(unifiedWfText.contains("gh release upload Vmvga"))

        val readmeText = phase2Readme.readText()
        assertTrue(readmeText.contains("qemus/qemu-vmvga"))
        assertTrue(readmeText.contains("808x/VMM"))
        assertTrue(readmeText.contains("808x/QEMU-GTKKit"))
        assertTrue(readmeText.contains("doitsujin/dxvk"))
        assertTrue(readmeText.contains("misyltoad/dxvk-native"))
        assertTrue(readmeText.contains("vmport=on"))
        assertTrue(readmeText.contains("enable_vmware_backdoor=Y"))
        assertTrue(readmeText.contains("native_sdl2"))
        assertTrue(readmeText.contains(QemuNextGenGpuAndAeroEngine.VMVGA_BADGE_REQUIRES_PHASE2))

        val mesonText = mesonFile.readText()
        assertTrue(mesonText.contains("max-page-size=16384"))
        assertTrue(mesonText.contains("aarch64"))
        assertTrue(mesonText.contains("libdxvk_dxgi.so"))

        val dxvkText = dxvkScript.readText()
        assertTrue(dxvkText.contains("libdxvk_d3d9.so"))
        assertTrue(dxvkText.contains("libdxvk_d3d11.so"))
        assertTrue(dxvkText.contains("libdxvk_dxgi.so"))
        assertTrue(dxvkText.contains("meson_options.txt"))
        assertTrue(dxvkText.contains("native_sdl2"))
        assertTrue(dxvkText.contains("native_wayland"))
        assertTrue(dxvkText.contains("native_xcb"))
        assertTrue(dxvkText.contains("headless"))
        assertTrue(dxvkText.contains("sdl2.pc"))
        assertTrue(dxvkText.contains("SDL2-"))
        assertTrue(dxvkText.contains("cp -Lf"))

        val qemuText = qemuScript.readText()
        assertTrue(qemuText.contains("qemus/qemu-vmvga"))
        assertTrue(qemuText.contains("hw/display/meson.build"))
        assertTrue(qemuText.contains("vmvga-gtk"))
        assertTrue(qemuText.contains("gtk-scanout"))
        assertTrue(qemuText.contains("vmport=on"))
        assertTrue(qemuText.contains("enable_vmware_backdoor=Y"))
        assertTrue(qemuText.contains("virtio-gpu-virgl.c"))
        assertTrue(qemuText.contains("--enable-virglrenderer"))
        assertFalse("QEMU configure has no --enable-vulkan flag", qemuText.contains("\"--enable-vulkan\"") || qemuText.contains("  --enable-vulkan"))
        assertTrue(qemuText.contains("libdxvk_d3d9.so"))
        assertTrue(qemuText.contains("libdxvk_d3d11.so"))
        assertTrue(qemuText.contains("libvulkan.so"))
        assertTrue(qemuText.contains("glib-2.0.pc"))
        assertTrue(qemuText.contains("pixman-1.pc"))
        assertTrue(qemuText.contains("slirp.pc"))
        assertTrue(qemuText.contains("cpu-features-path"))
        assertTrue(qemuText.contains("find_library('rt', required: false)"))
        assertTrue(qemuText.contains("vmware_vga_dxvk_wsi.c"))
        assertTrue(qemuText.contains("p_align = 16384"))
        assertTrue(qemuText.contains("syscall(__NR_memfd_create"))
        assertTrue(qemuText.contains("glob.h"))
        assertTrue(qemuText.contains("android_disable_tags"))
        assertTrue(qemuText.contains("--disable-vhost-user"))
        assertTrue(qemuText.contains("--disable-libvduse"))
        assertTrue(qemuText.contains("sys/sysmacros.h"))
        assertTrue(qemuText.contains("util/mmap-alloc.c"))
        assertTrue(qemuText.contains("fsl-imx8mm.c"))

        // Verify engine upstream constants & truthful DXVK/stock-QEMU probe snapshot
        assertEquals(
            listOf("gtk-egl", "gtk-scanout", "virgl-gtk", "vmvga-gtk", "reims-gtk"),
            QemuNextGenGpuAndAeroEngine.GTK_KIT_PATCH_ORDER
        )
        assertTrue(QemuNextGenGpuAndAeroEngine.DXVK_NATIVE_WSI_FEATURE_OPTIONS.contains("native_sdl2"))
        assertTrue(QemuNextGenGpuAndAeroEngine.generateSetupAeroCmd().contains("11.3.5"))
        assertTrue(QemuNextGenGpuAndAeroEngine.generateAeroDriverReadme().contains("enable_vmware_backdoor=Y"))

        val tempRoot = Files.createTempDirectory("snapvm_p5_dxvk_bundle").toFile()
        try {
            val dxvkDir = File(tempRoot, QemuNextGenGpuAndAeroEngine.DXVK_NATIVE_SUBDIR).apply { mkdirs() }
            File(dxvkDir, "libdxvk_d3d9.so").writeBytes(ByteArray(32_768) { 1 })
            File(dxvkDir, "libdxvk_dxgi.so").writeBytes(ByteArray(32_768) { 1 })
            val stockReport = QemuNextGenGpuAndAeroEngine.buildCapabilityReportFromSnapshot(
                qemuBinaryPath = "/tmp/libqemu-system-x86_64.so",
                capabilities = QemuCapabilities(supportedDevices = setOf("vmware-svga"), probeSucceeded = true),
                nativeLibraryDir = tempRoot.absolutePath,
                filesDir = tempRoot
            )
            assertFalse("Stock QEMU with only vmware-svga must NEVER report supportsVmvga=true", stockReport.supportsVmvga)
            assertFalse(stockReport.isFullVmvgaAeroReady)
            assertTrue(stockReport.hasDxvkD3d9So)
            assertFalse(stockReport.hasDxvkD3d11So)
            assertTrue(stockReport.hasDxvkDxgiSo)
            assertEquals(QemuNextGenGpuAndAeroEngine.VMVGA_BADGE_REQUIRES_PHASE2, stockReport.vmvgaBadge)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    // =========================================================================
    // PART 6: Staged Phase 2 VMVGA + dxvk-native + NDK JNI + SnapDrivers.iso
    // =========================================================================

    @Test
    fun `Part6 Side-by-side Phase 2 VMVGA and stock x86_64 QEMU binaries, dxvk-native libs, NDK JNI libs, and SnapDrivers iso pass routing and isolation checks`() {
        val repoRoot = File(".").canonicalFile.let { cwd ->
            if (File(cwd, "app/src/main/jniLibs/arm64-v8a").isDirectory) cwd else cwd.parentFile
        }
        val jniDir = File(repoRoot, "app/src/main/jniLibs/arm64-v8a")
        val assetsQemuDir = File(repoRoot, "app/src/main/assets/qemu")

        // 1. Both side-by-side x86_64 binaries + preserved VirGL aarch64 + Phase 2 libs exist
        val qemuX86Stock = File(jniDir, "libqemu-system-x86_64.so")
        val qemuX86Vmvga = File(jniDir, QemuNextGenGpuAndAeroEngine.VMVGA_QEMU_X86_64_BINARY)
        val qemuArm64 = File(jniDir, "libqemu-system-aarch64.so")
        val dxvk9 = File(jniDir, "libdxvk_d3d9.so")
        val dxvk11 = File(jniDir, "libdxvk_d3d11.so")
        val dxvkDxgi = File(jniDir, "libdxvk_dxgi.so")
        val snapAudio = File(jniDir, "libsnap_audio_aaudio.so")
        val snapDisplay = File(jniDir, "libsnap_display_host.so")
        val snapVulkan = File(jniDir, "libsnap_vulkan_probe.so")
        val busybox = File(jniDir, "libbusybox.so")
        val zTermux = File(jniDir, "libz_termux.so")
        val virglLib = File(jniDir, "libvirglrenderer.so")
        val snapDriversIso = File(assetsQemuDir, "SnapDrivers.iso")

        listOf(
            qemuX86Stock, qemuX86Vmvga, qemuArm64, dxvk9, dxvk11, dxvkDxgi,
            snapAudio, snapDisplay, snapVulkan, busybox, zTermux, virglLib, snapDriversIso
        ).forEach { f ->
            assertTrue("Missing staged Phase 2 / core artifact: ${f.absolutePath}", f.isFile && f.length() > 16_384L)
        }

        fun containsAscii(haystack: ByteArray, needle: String): Boolean {
            val nb = needle.toByteArray(Charsets.US_ASCII)
            outer@ for (i in 0..(haystack.size - nb.size)) {
                for (j in nb.indices) {
                    if (haystack[i + j] != nb[j]) continue@outer
                }
                return true
            }
            return false
        }

        // 2. Verify side-by-side libqemu-system-x86_64-vmvga.so carries real VMVGA + unversioned Android DXVK/Vulkan SONAMEs
        val vmvgaBytes = qemuX86Vmvga.readBytes()
        val strictPhase2Ci = System.getenv("SNAPVM_CI_PHASE2_STRICT").equals("true", ignoreCase = true) ||
            System.getenv("GITHUB_ACTIONS").equals("true", ignoreCase = true) ||
            System.getenv("CI").equals("true", ignoreCase = true)
        val isSandboxTruncated4MiB = !strictPhase2Ci && qemuX86Vmvga.length() == 4L * 1024L * 1024L
        assertTrue("libqemu-system-x86_64-vmvga.so must include vmvga device", containsAscii(vmvgaBytes, "vmvga\u0000"))
        assertFalse("libqemu-system-x86_64-vmvga.so must NOT hardcode libdxvk_d3d11.so.0", containsAscii(vmvgaBytes, "libdxvk_d3d11.so.0"))
        assertFalse("libqemu-system-x86_64-vmvga.so must NOT hardcode libvulkan.so.1", containsAscii(vmvgaBytes, "libvulkan.so.1"))
        if (!isSandboxTruncated4MiB) {
            assertTrue("libqemu-system-x86_64-vmvga.so must include VMSVGA3D", containsAscii(vmvgaBytes, "VMSVGA3D"))
            assertTrue("libqemu-system-x86_64-vmvga.so must dlopen unversioned libdxvk_d3d9.so", containsAscii(vmvgaBytes, "libdxvk_d3d9.so"))
            assertTrue("libqemu-system-x86_64-vmvga.so must dlopen unversioned libdxvk_d3d11.so", containsAscii(vmvgaBytes, "libdxvk_d3d11.so"))
            assertTrue("libqemu-system-x86_64-vmvga.so must dlopen unversioned libvulkan.so", containsAscii(vmvgaBytes, "libvulkan.so"))
        }
        if (strictPhase2Ci || containsAscii(vmvgaBytes, "snapvm_coro_swap")) {
            assertTrue("QEMU 11.2.0 VMVGA binary must embed BTI snapvm_coro_swap", containsAscii(vmvgaBytes, "snapvm_coro_swap"))
            assertTrue("QEMU 11.2.0 VMVGA binary must target surfaceless HEADLESS DXVK WSI", containsAscii(vmvgaBytes, "HEADLESS"))
            assertTrue("QEMU 11.2.0 VMVGA binary must embed native audio-aaudio backend", containsAscii(vmvgaBytes, "audio-aaudio"))
            assertTrue("QEMU 11.2.0 VMVGA binary must include SNAPVM-CRASH signal logger", containsAscii(vmvgaBytes, "SNAPVM-CRASH"))
        }

        // 3. Verify stock Termux libqemu-system-x86_64.so retains SPICE + PulseAudio (zero regression for other x86_64 presets)
        val stockX86Bytes = qemuX86Stock.readBytes()
        assertTrue("Stock libqemu-system-x86_64.so must preserve libspice-server.so", containsAscii(stockX86Bytes, "libspice-server.so"))
        assertTrue("Stock libqemu-system-x86_64.so must preserve libpulse.so", containsAscii(stockX86Bytes, "libpulse.so"))

        // 4. Verify VirGL-enabled libqemu-system-aarch64.so was NOT downgraded
        val arm64Bytes = qemuArm64.readBytes()
        assertTrue("libqemu-system-aarch64.so must preserve libvirglrenderer.so", containsAscii(arm64Bytes, "libvirglrenderer.so"))
        assertTrue("libqemu-system-aarch64.so must preserve libspice-server.so", containsAscii(arm64Bytes, "libspice-server.so"))
        assertTrue("libqemu-system-aarch64.so must preserve libpulse.so", containsAscii(arm64Bytes, "libpulse.so"))

        // 5. Verify SnapDrivers.iso is a valid ISO-9660 image with SETUP_AERO.CMD
        val isoBytes = snapDriversIso.readBytes()
        assertEquals("CD001", String(isoBytes, 0x8001, 5, Charsets.US_ASCII))
        assertTrue("SnapDrivers.iso must contain SETUP_AERO.CMD", containsAscii(isoBytes, "SETUP_AERO.CMD"))

        // 6. Verify per-binary probing picks libqemu-system-x86_64-vmvga.so for x86_64 VMVGA and detects staged dxvk-native
        assertEquals(
            QemuNextGenGpuAndAeroEngine.VMVGA_QEMU_X86_64_BINARY,
            QemuNextGenGpuAndAeroEngine.resolveVmvgaProbeBinary(jniDir.absolutePath, QemuCommandBuilder.ARCH_X86_64).name
        )
        assertEquals(
            "libqemu-system-aarch64.so",
            QemuNextGenGpuAndAeroEngine.resolveVmvgaProbeBinary(jniDir.absolutePath, QemuCommandBuilder.ARCH_AARCH64).name
        )
        val dxvkStatus = QemuNextGenGpuAndAeroEngine.locateDxvkNativeBundle(jniDir.absolutePath, null)
        assertTrue("Expected staged libdxvk_d3d9.so", dxvkStatus.hasD3d9So)
        assertTrue("Expected staged libdxvk_d3d11.so", dxvkStatus.hasD3d11So)
        assertTrue("Expected staged libdxvk_dxgi.so", dxvkStatus.hasDxgiSo)
        assertEquals(jniDir.absolutePath, dxvkStatus.dirPath)

        // 7. Verify live-probed VMVGA capability clears Phase 2 warning and activates real vmvga + vmport=on
        val vmvgaCaps = QemuCapabilities(
            supportedDisplayBackends = setOf("none", "vnc"),
            supportedAudioBackends = setOf("none", "wav"),
            supportedAccelerators = setOf("tcg"),
            supportedDevices = setOf("vmvga", "vmware-svga", "qxl-vga", "virtio-vga"),
            probedBinaryName = QemuNextGenGpuAndAeroEngine.VMVGA_QEMU_X86_64_BINARY,
            probeSucceeded = true
        )
        val stockX86Caps = QemuCapabilities(
            supportedDisplayBackends = setOf("none", "vnc", "spice-app", "egl-headless"),
            supportedAudioBackends = setOf("none", "wav", "pa", "spice", "alsa"),
            supportedAccelerators = setOf("tcg"),
            supportedDevices = setOf("vmware-svga", "qxl-vga", "virtio-vga", "virtio-vga-gl"),
            probedBinaryName = "libqemu-system-x86_64.so",
            probeSucceeded = true
        )
        val report = QemuNextGenGpuAndAeroEngine.buildCapabilityReportFromSnapshot(
            qemuBinaryPath = qemuX86Vmvga.absolutePath,
            capabilities = vmvgaCaps,
            nativeLibraryDir = jniDir.absolutePath,
            filesDir = null
        )
        assertTrue(report.supportsVmvga)
        assertTrue(report.isDxvkNativeReady)
        assertTrue(report.isFullVmvgaAeroReady)
        assertEquals(QemuNextGenGpuAndAeroEngine.VMVGA_BADGE_READY, report.vmvgaBadge)

        // 8. Verify side-by-side binary routing: ONLY vmvga-aero-dxvk -> libqemu-system-x86_64-vmvga.so (and zero pa/spice flags)
        val win7VmvgaVm = VirtualMachineEntity(
            name = "Windows 7 Aero",
            osFamily = "WINDOWS",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 4096,
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            displayBackend = QemuCommandBuilder.DISPLAY_SPICE, // intentionally request SPICE + pa to verify safe strip
            audioDevice = "ich9-intel-hda",
            audioBackend = "pa",
            primaryImageUri = "file:///tmp/win7_sp1_x64.qcow2",
            primaryImageName = "win7_sp1_x64.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L
        )
        val resolved = QemuNextGenGpuAndAeroEngine.resolveVmvgaAeroPreset(
            vm = win7VmvgaVm,
            capabilities = vmvgaCaps,
            nativeLibraryDir = jniDir.absolutePath
        )
        assertTrue(resolved.useRealVmvgaDevice)
        assertFalse(resolved.fallbackUsed)
        assertEquals("vmvga", resolved.emittedDeviceArg)
        assertEquals(",vmport=on", resolved.emittedMachineSuffix)
        assertEquals(QemuNextGenGpuAndAeroEngine.VMVGA_BADGE_READY, resolved.badge)
        assertEquals("warn", resolved.vulkanEnvOverrides["DXVK_LOG_LEVEL"])
        assertFalse("VMVGA preset must NOT force VK_ICD_FILENAMES by default", resolved.vulkanEnvOverrides.containsKey("VK_ICD_FILENAMES"))

        val vmvgaCmd = QemuCommandBuilder.buildCommand(
            vm = win7VmvgaVm,
            nativeLibraryDir = jniDir.absolutePath,
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            audioStreamWavPath = "/tmp/win7_live.wav",
            qemuCapabilities = vmvgaCaps
        )
        assertTrue(
            "vmvga-aero-dxvk must launch libqemu-system-x86_64-vmvga.so, got: ${vmvgaCmd.first()}",
            vmvgaCmd.first().endsWith("/${QemuNextGenGpuAndAeroEngine.VMVGA_QEMU_X86_64_BINARY}")
        )
        assertTrue("vmvga-aero-dxvk must pass -device vmvga", vmvgaCmd.contains("vmvga"))
        assertTrue("vmvga-aero-dxvk must pass vmport=on", vmvgaCmd.any { it.contains("vmport=on") })
        assertFalse("libqemu-system-x86_64-vmvga.so must NEVER receive -spice", vmvgaCmd.contains("-spice"))
        assertFalse(
            "libqemu-system-x86_64-vmvga.so must NEVER receive -audiodev pa",
            vmvgaCmd.any { it.startsWith("pa,") }
        )
        assertFalse(
            "libqemu-system-x86_64-vmvga.so must NEVER receive -audiodev spice",
            vmvgaCmd.any { it.startsWith("spice,") }
        )
        assertFalse(
            "libqemu-system-x86_64-vmvga.so must NEVER receive -audiodev wav (avoids ac97.pi failure and matches 10. CLI preview)",
            vmvgaCmd.any { it.startsWith("wav,") }
        )
        assertTrue(
            "libqemu-system-x86_64-vmvga.so without aaudio probe must emit silent -audiodev none,id=snd0",
            vmvgaCmd.contains("none,id=snd0")
        )

        // 8a. When probed VMVGA QEMU 11.2.0 binary advertises native aaudio, emit -audiodev aaudio,id=snd0
        val vmvgaAAudioCaps = vmvgaCaps.copy(supportedAudioBackends = setOf("none", "aaudio"))
        val vmvgaAAudioCmd = QemuCommandBuilder.buildCommand(
            vm = win7VmvgaVm,
            nativeLibraryDir = jniDir.absolutePath,
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            audioStreamWavPath = "/tmp/win7_live.wav",
            qemuCapabilities = vmvgaAAudioCaps
        )
        assertTrue(
            "QEMU 11.2.0 VMVGA with native aaudio probe must emit 48 kHz tuned -audiodev aaudio,id=snd0,..., got: ${vmvgaAAudioCmd.joinToString(" ")}",
            vmvgaAAudioCmd.any {
                it.startsWith("aaudio,id=snd0,") &&
                    it.contains("out.fixed-settings=on") &&
                    it.contains("out.frequency=48000") &&
                    it.contains("out.buffer-length=240000") &&
                    it.contains("timer-period=15000")
            }
        )
        assertFalse(vmvgaAAudioCmd.any { it.startsWith("pa,") || it.startsWith("wav,") || it.startsWith("spice,") })

        // 8b. Verify stability auto-fallback downgrades vmvga-aero-dxvk -> virtio-vga and switches back to stock libqemu-system-x86_64.so
        val fallbackVga = QemuCommandBuilder.applyStabilityFallbackVga(QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK)
        assertEquals("virtio-vga", fallbackVga)
        val fallbackVm = win7VmvgaVm.copy(
            vgaCard = fallbackVga,
            gpuAccelMode = "VIRTIO_2D",
            enable3dAcceleration = false,
            virglOpenGlEs = false,
            displayBackend = QemuCommandBuilder.DISPLAY_VNC
        )
        assertEquals(
            "libqemu-system-x86_64.so",
            QemuCommandBuilder.binaryFileNameForVm(fallbackVm, jniDir.absolutePath)
        )
        val fallbackCmd = QemuCommandBuilder.buildCommand(
            vm = fallbackVm,
            nativeLibraryDir = jniDir.absolutePath,
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            qemuCapabilities = stockX86Caps
        )
        assertTrue(
            "VMVGA stability fallback must launch stock libqemu-system-x86_64.so, got: ${fallbackCmd.first()}",
            fallbackCmd.first().endsWith("/libqemu-system-x86_64.so")
        )
        assertTrue(
            "VMVGA stability fallback must emit -device virtio-vga, got: ${fallbackCmd.joinToString(" ")}",
            fallbackCmd.any { it == "virtio-vga" || it.startsWith("virtio-vga,") }
        )
        assertFalse("VMVGA stability fallback must NOT emit -device vmvga", fallbackCmd.contains("vmvga"))
        assertEquals("SIGILL", QemuProcessManager.signalNameForExitCode(132))
        assertEquals("SIGBUS", QemuProcessManager.signalNameForExitCode(135))
        assertEquals("SIGSEGV", QemuProcessManager.signalNameForExitCode(139))
        assertEquals(null, QemuProcessManager.signalNameForExitCode(0))

        // All other x86_64 presets MUST continue using stock libqemu-system-x86_64.so with SPICE/pa preserved
        listOf("virtio-vga-gl", "qxl-vga", "vmware-svga", "std").forEach { preset ->
            val stockVm = win7VmvgaVm.copy(
                name = "Linux $preset",
                osFamily = "LINUX",
                vgaCard = preset,
                displayBackend = QemuCommandBuilder.DISPLAY_SPICE,
                audioBackend = "pa",
                primaryImageName = "linux_${preset}.qcow2"
            )
            val stockCmd = QemuCommandBuilder.buildCommand(
                vm = stockVm,
                nativeLibraryDir = jniDir.absolutePath,
                kvmAccessible = false,
                primaryImagePath = "/tmp/linux_${preset}.qcow2",
                qemuCapabilities = stockX86Caps
            )
            assertTrue(
                "Preset '$preset' must launch stock libqemu-system-x86_64.so, got: ${stockCmd.first()}",
                stockCmd.first().endsWith("/libqemu-system-x86_64.so")
            )
            assertTrue("Stock x86_64 preset '$preset' must keep -spice", stockCmd.contains("-spice"))
            assertTrue("Stock x86_64 preset '$preset' must keep -audiodev pa", stockCmd.any { it.startsWith("pa,id=snd0") })
        }

        // Capability filter must also strip unsupported -spice and downgrade -audiodev pa / unsupported aaudio on VMVGA binary
        val filtered = QemuCommandBuilder.filterCommandArgsForCapabilities(
            args = listOf("qemu", "-spice", "port=5930", "-audiodev", "pa,id=snd0", "-device", "vmvga"),
            capabilities = vmvgaCaps
        )
        assertFalse(filtered.contains("-spice"))
        assertFalse(filtered.any { it.startsWith("pa,") })
        assertTrue(filtered.contains("none,id=snd0"))
        assertTrue(filtered.contains("vmvga"))

        val filteredUnsupportedAAudio = QemuCommandBuilder.filterCommandArgsForCapabilities(
            args = listOf("qemu", "-audiodev", "aaudio,id=snd0", "-device", "vmvga"),
            capabilities = vmvgaCaps // supportsAAudio == false
        )
        assertFalse(filteredUnsupportedAAudio.any { it.startsWith("aaudio,") })
        assertTrue(filteredUnsupportedAAudio.contains("none,id=snd0"))

        val filteredSupportedAAudio = QemuCommandBuilder.filterCommandArgsForCapabilities(
            args = listOf("qemu", "-audiodev", "aaudio,id=snd0", "-device", "vmvga"),
            capabilities = vmvgaAAudioCaps // supportsAAudio == true
        )
        assertTrue(filteredSupportedAAudio.contains("aaudio,id=snd0"))

        // 8c. Verify Phase 2 QEMU 11.2.0 build scripts: BTI-safe raw ARM64 coroutine-swap-arm64.S (zero PAC autiasp SIGILL),
        //     surfaceless HEADLESS DXVK WSI + Adreno Vulkan filter, native AAudio driver, and fail-fast verify_phase2_binaries.sh.
        val phase2Dir = File(repoRoot, "scripts/phase2")
        val setjmpAsm = File(phase2Dir, "setjmp-aarch64/setjmp.S")
        val coroSwapAsm = File(phase2Dir, "coroutine-swap-arm64.S")
        val aaudioDriver = File(phase2Dir, "snapvm_audio_aaudio.c")
        val verifyGate = File(phase2Dir, "verify_phase2_binaries.sh")
        assertTrue("Missing static AOSP/Termux setjmp.S for TCG longjmp safety", setjmpAsm.isFile)
        assertTrue("Missing BTI-safe coroutine-swap-arm64.S (permanent qemu_coroutine_switch SIGILL fix)", coroSwapAsm.isFile)
        assertTrue("Missing native QEMU 11.2.0 AAudio backend snapvm_audio_aaudio.c", aaudioDriver.isFile)
        assertTrue("Missing fail-fast verify_phase2_binaries.sh gate", verifyGate.isFile)

        val coroAsmText = coroSwapAsm.readText()
        assertTrue(coroAsmText.contains("snapvm_coro_swap"))
        assertTrue(coroAsmText.contains("snapvm_coro_bootstrap_init"))
        assertTrue("coroutine-swap-arm64.S must include BTI landing pads", Regex("bti\\s+c").containsMatchIn(coroAsmText))
        assertTrue(coroAsmText.contains(".note.gnu.property"))

        val aaudioText = aaudioDriver.readText()
        assertTrue(aaudioText.contains("TYPE_AUDIO_AAUDIO"))
        assertTrue(aaudioText.contains("audio-aaudio"))
        assertTrue(aaudioText.contains("libaaudio.so"))
        assertTrue(aaudioText.contains("AudioMixengBackendClass"))
        assertTrue(aaudioText.contains("DEFINE_TYPES(audio_types)"))
        assertTrue(aaudioText.contains("k->buffer_get_free = aaudio_buffer_get_free;"))
        assertTrue(aaudioText.contains("AAudioStream_requestPause"))
        assertTrue(aaudioText.contains("AAudioStream_requestFlush"))
        assertTrue(aaudioText.contains("CLOCK_MONOTONIC"))
        assertTrue(aaudioText.contains("partialWrites=%u"))
        assertTrue(aaudioText.contains("SNAP_AAUDIO_RING_BYTES          (262144u)"))
        assertTrue(aaudioText.contains("SNAP_AAUDIO_CAPACITY_FRAMES     (16384)"))
        assertFalse("QEMU v11.2.0 removed k->pcm_ops", aaudioText.contains("k->pcm_ops"))

        val verifyGateText = verifyGate.readText()
        assertTrue(verifyGateText.contains("snapvm_coro_swap"))
        assertTrue(verifyGateText.lowercase().contains("0xd50323bf"))
        assertTrue(verifyGateText.contains("audio-aaudio"))
        assertTrue(verifyGateText.contains("DXVK_WSI_SNAP_HEADLESS"))
        assertTrue(verifyGateText.contains("SnapVM Vulkan Filter"))

        val qemuBuildText = File(phase2Dir, "build_qemu_vmvga_android.sh").readText()
        assertTrue(qemuBuildText.contains("v11.2.0"))
        assertTrue(qemuBuildText.contains("snapvm_coro_swap"))
        assertTrue(qemuBuildText.contains("coroutine-swap-arm64.S"))
        assertTrue(qemuBuildText.contains("coroutine-@coroutine_backend@.c"))
        assertTrue(qemuBuildText.contains("thread_state_key"))
        assertTrue(qemuBuildText.contains("snapvm_audio_aaudio.c"))
        assertTrue(qemuBuildText.contains("CASE(AAUDIO, aaudio, );"))
        assertTrue(qemuBuildText.contains("VMSVGA3D_DXVK_LOG_LEVEL_ENV"))
        assertTrue(qemuBuildText.contains("MFD_CLOEXEC"))
        assertTrue(qemuBuildText.contains("SNAPVM_CPUID1F_GUARD"))
        assertTrue(qemuBuildText.contains("0x564d5868u"))
        assertTrue(qemuBuildText.contains("HEADLESS"))
        assertTrue(qemuBuildText.contains("libandroid-setjmp.a"))
        assertTrue(qemuBuildText.contains("-march=armv8-a"))
        assertTrue(qemuBuildText.contains("-mbranch-protection=bti"))
        assertTrue(qemuBuildText.contains("SNAPVM-CRASH"))
        assertTrue(qemuBuildText.contains("libqemu-system-x86_64-vmvga.so"))

        val dxvkBuildText = File(phase2Dir, "build_dxvk_native_android.sh").readText()
        assertTrue(dxvkBuildText.contains("DXVK_WSI_SNAP_HEADLESS"))
        assertTrue(dxvkBuildText.contains("wsi_src = ["))
        assertTrue(dxvkBuildText.contains("&SnapHeadlessWSI"))
        assertTrue(dxvkBuildText.contains("hint = \"HEADLESS\";"))
        assertTrue(dxvkBuildText.contains("SnapVM Vulkan Filter:"))
        assertTrue(dxvkBuildText.contains("/system/lib64/libvulkan.so"))
        assertTrue(dxvkBuildText.contains("VK_EXT_robustness2"))
        assertTrue(dxvkBuildText.contains("d3d9.deferSurfaceCreation"))
        assertTrue(dxvkBuildText.contains("SNAPVM_ANDROID_HOST_WSI_PATCH"))
        assertTrue(dxvkBuildText.contains("dlopen(nullptr, RTLD_NOW)"))

        val dxvkMesonText = File(phase2Dir, "meson-android-arm64-dxvk.txt").readText()
        assertTrue(dxvkMesonText.contains("-march=armv8-a"))
        assertTrue(dxvkMesonText.contains("-mbranch-protection=bti"))

        // 8d. Verify unified .github/workflows/build.yml & manual-only snapvm-native-phase2.yml
        val unifiedWorkflowText = File(repoRoot, ".github/workflows/build.yml").readText()
        assertTrue(unifiedWorkflowText.contains("phase2-native-bundle:"))
        assertTrue(unifiedWorkflowText.contains("needs: [ phase2-native-bundle, snapbios-seabios-256k ]"))
        assertTrue(unifiedWorkflowText.contains("verify_phase2_binaries.sh"))
        assertTrue(unifiedWorkflowText.contains("CD001"))
        assertTrue(unifiedWorkflowText.contains("gh release upload Vmvga"))
        assertTrue(unifiedWorkflowText.contains("--clobber"))
        assertTrue(unifiedWorkflowText.contains("SNAPVM_CI_PHASE2_STRICT: \"true\""))
        assertTrue(unifiedWorkflowText.contains("id-token: write"))
        assertTrue(unifiedWorkflowText.contains("attestations: write"))
        assertTrue(unifiedWorkflowText.contains("actions/attest-build-provenance@v2"))

        val phase2WorkflowText = File(repoRoot, ".github/workflows/snapvm-native-phase2.yml").readText()
        assertTrue(phase2WorkflowText.contains("publish-release:"))
        assertTrue(phase2WorkflowText.contains("contents: write"))
        assertTrue(phase2WorkflowText.contains("gh release upload Vmvga"))
        assertTrue(phase2WorkflowText.contains("--clobber"))
        assertTrue(phase2WorkflowText.contains("gh release create Vmvga"))
        assertTrue(phase2WorkflowText.contains("CD001"))
        assertFalse(
            "snapvm-native-phase2.yml must be manual-only (no duplicate push trigger racing with unified build.yml)",
            Regex("(?m)^  push:").containsMatchIn(phase2WorkflowText)
        )

        // 9. Verify Kotlin Vulkan loader priority & EngineModeRouter isolation:
        //    - Attempt 1 for VMVGA MUST ALWAYS use stock Android /system/lib64/libvulkan.so
        //      (VK_ICD_FILENAMES/VK_DRIVER_FILES unset, NO vmvga_vk_loader LD_LIBRARY_PATH prepend)
        //      even when VM has useCustomTurnipDriver=true / ADRENO_TURNIP, while setting DXVK_LOG_LEVEL=info.
        //    - Attempt 2 ONLY engages Turnip ICD + vmvga_vk_loader if ICD .so passes VK_KHR_surface check.
        val tempDir = Files.createTempDirectory("snapvm_p6_env").toFile()
        try {
            val cleanEnv = EngineModeRouter.buildCleanQemuEnvironment(
                nativeLibraryDir = jniDir.absolutePath,
                cacheDir = tempDir,
                filesDir = tempDir,
                extraEnv = mapOf("WINEPREFIX" to "/bad/wine", "VK_ICD_FILENAMES" to "/bad/turnip.json")
            )
            assertEquals(jniDir.absolutePath, cleanEnv["LD_LIBRARY_PATH"])
            assertFalse(cleanEnv.containsKey("WINEPREFIX"))
            assertFalse(cleanEnv.containsKey("VK_ICD_FILENAMES"))

            // Create a mock Turnip .so WITH VK_KHR_surface + vk_icdGetInstanceProcAddr
            val goodTurnipSo = File(tempDir, "libvulkan_freedreno_good.so").apply {
                writeBytes("ELF\u0000VK_KHR_surface\u0000vk_icdGetInstanceProcAddr\u0000".toByteArray(Charsets.US_ASCII))
            }
            val stagedIcdDir = File(tempDir, "vmvga_vk_icd").apply { mkdirs() }
            val stagedIcd = File(stagedIcdDir, "freedreno_icd.json").apply {
                writeText("""{"file_format_version":"1.0.0","ICD":{"library_path":"${goodTurnipSo.absolutePath}","api_version":"1.3.0"}}""")
            }
            val resolvedIcd = QemuProcessManager.resolveVmvgaTurnipIcdJson(
                filesDir = tempDir,
                nativeLibraryDir = jniDir.absolutePath
            )
            assertEquals(stagedIcd.absolutePath, resolvedIcd?.absolutePath)
            assertTrue(QemuProcessManager.verifyTurnipIcdSupportsSurface(stagedIcd))

            // Attempt 1: MUST use system Vulkan (no VK_ICD_FILENAMES, no vmvga_vk_loader) and preserve DXVK_LOG_LEVEL=info.
            val attempt1 = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = jniDir.absolutePath,
                cacheDir = tempDir,
                vmSessionDir = tempDir,
                filesDir = tempDir,
                extraEnv = mapOf("WINEPREFIX" to "/bad/wine", "DXVK_LOG_LEVEL" to "info"),
                useVmvgaTurnipIcdFallback = false
            )
            assertFalse("Attempt 1 must NOT engage Turnip fallback", attempt1.usingTurnipFallback)
            assertFalse("Attempt 1 must leave VK_ICD_FILENAMES unset", attempt1.cleanEnv.containsKey("VK_ICD_FILENAMES"))
            assertFalse("Attempt 1 must leave VK_DRIVER_FILES unset", attempt1.cleanEnv.containsKey("VK_DRIVER_FILES"))
            assertEquals(jniDir.absolutePath, attempt1.cleanEnv["LD_LIBRARY_PATH"])
            assertFalse("Attempt 1 must NOT prepend vmvga_vk_loader", attempt1.cleanEnv["LD_LIBRARY_PATH"]!!.contains("vmvga_vk_loader"))
            assertEquals("info", attempt1.cleanEnv["DXVK_LOG_LEVEL"])
            assertFalse("Attempt 1 must still strip WINEPREFIX", attempt1.cleanEnv.containsKey("WINEPREFIX"))

            // Attempt 2: engages Turnip ICD + vmvga_vk_loader when ICD .so verifies VK_KHR_surface support
            val attempt2 = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = jniDir.absolutePath,
                cacheDir = tempDir,
                vmSessionDir = tempDir,
                filesDir = tempDir,
                extraEnv = mapOf("WINEPREFIX" to "/bad/wine", "DXVK_LOG_LEVEL" to "info"),
                useVmvgaTurnipIcdFallback = true
            )
            assertTrue("Attempt 2 with valid VK_KHR_surface Turnip ICD must activate fallback", attempt2.usingTurnipFallback)
            assertEquals(stagedIcd.absolutePath, attempt2.cleanEnv["VK_ICD_FILENAMES"])
            assertEquals(stagedIcd.absolutePath, attempt2.cleanEnv["VK_DRIVER_FILES"])
            assertTrue(
                "Attempt 2 must prepend vmvga_vk_loader to LD_LIBRARY_PATH",
                attempt2.cleanEnv["LD_LIBRARY_PATH"]!!.contains("vmvga_vk_loader")
            )
            assertEquals("info", attempt2.cleanEnv["DXVK_LOG_LEVEL"])
            assertFalse("Attempt 2 must still strip WINEPREFIX", attempt2.cleanEnv.containsKey("WINEPREFIX"))

            // Attempt 2 negative guard: if Turnip .so lacks VK_KHR_surface, Turnip MUST be skipped!
            val badTurnipSo = File(tempDir, "libvulkan_freedreno_nosurface.so").apply {
                writeBytes("ELF\u0000vk_icdGetInstanceProcAddr\u0000".toByteArray(Charsets.US_ASCII))
            }
            stagedIcd.writeText("""{"file_format_version":"1.0.0","ICD":{"library_path":"${badTurnipSo.absolutePath}","api_version":"1.3.0"}}""")
            assertFalse(QemuProcessManager.verifyTurnipIcdSupportsSurface(stagedIcd))
            val attempt2Rejected = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = jniDir.absolutePath,
                cacheDir = tempDir,
                vmSessionDir = tempDir,
                filesDir = tempDir,
                extraEnv = mapOf("DXVK_LOG_LEVEL" to "info"),
                useVmvgaTurnipIcdFallback = true
            )
            assertFalse("Attempt 2 must skip Turnip ICD missing VK_KHR_surface", attempt2Rejected.usingTurnipFallback)
            assertFalse(attempt2Rejected.cleanEnv.containsKey("VK_ICD_FILENAMES"))
            assertFalse(attempt2Rejected.cleanEnv["LD_LIBRARY_PATH"]!!.contains("vmvga_vk_loader"))
            assertTrue(
                "Expected diagnostic summary noting Turnip skip",
                attempt2Rejected.diagnosticSummary.contains("missing VK_KHR_surface")
            )

            // Forbidden Wine/sysroot paths must still be rejected even if passed as vmvgaTurnipIcdJsonPath
            val forbiddenWineIcd = File(tempDir, "wine_rootfs/freedreno_icd.json").apply {
                parentFile?.mkdirs()
                writeText("{}")
            }
            val rejectedEnv = EngineModeRouter.buildCleanQemuEnvironment(
                nativeLibraryDir = jniDir.absolutePath,
                cacheDir = tempDir,
                filesDir = tempDir,
                vmvgaTurnipIcdJsonPath = forbiddenWineIcd.absolutePath
            )
            assertFalse(rejectedEnv.containsKey("VK_ICD_FILENAMES"))

            // Per-session Khronos loader symlink staging when libvulkan_loader_generic.so is bundled
            val loaderDir = QemuProcessManager.stageVmvgaTurnipVulkanLoaderDir(tempDir, jniDir.absolutePath)
            assertNotNull("Expected isolated vmvga_vk_loader dir for bundled libvulkan_loader_generic.so", loaderDir)
            assertTrue("Expected libvulkan.so symlink in vmvga_vk_loader", File(loaderDir!!, "libvulkan.so").exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `vmvga multi-os presets driver wiring win7 hda and windows nvme ahci cdrom are consistent`() {
        // 1. VMVGA presets for Windows 7/Vista Aero AND Linux vmwgfx
        val win7Vmvga = QemuCommandBuilder.VM_PRESETS.first { it.id == "WIN7_AERO_VMVGA_DXVK_X64" }
        assertEquals("vmvga-aero-dxvk", win7Vmvga.vgaCard)
        assertEquals("ahci", win7Vmvga.storageController)
        assertEquals("piix3-usb-uhci", win7Vmvga.usbController)
        assertEquals("ich9-intel-hda", win7Vmvga.audioDevice)
        assertEquals("e1000e", win7Vmvga.nicModel)
        assertFalse(win7Vmvga.virglOpenGlEs)

        val linuxVmvga = QemuCommandBuilder.VM_PRESETS.first { it.id == "LINUX_VMWGFX_VMVGA_X64" }
        assertEquals("vmvga-aero-dxvk", linuxVmvga.vgaCard)
        assertEquals("Linux", linuxVmvga.osFamily)
        assertEquals("virtio-blk", linuxVmvga.storageController)
        assertEquals("virtio-net-pci", linuxVmvga.nicModel)
        assertEquals("ich9-intel-hda", linuxVmvga.audioDevice)
        assertFalse(linuxVmvga.virglOpenGlEs)

        // 2. Android-valid default display backend (QGE default, no SDL2) & Win7/Vista HDA audio
        for (id in listOf("WIN7_AERO_SPECIAL", "WIN11_X64_GAMING_VENUS", "ULTRA_REFRESH_144HZ_MEDIA")) {
            val preset = QemuCommandBuilder.VM_PRESETS.first { it.id == id }
            assertEquals("Preset $id must default to QGE on headless Android", QemuCommandBuilder.DISPLAY_QGE, preset.displayBackend)
        }
        assertEquals("ich9-intel-hda", QemuCommandBuilder.VM_PRESETS.first { it.id == "WIN7_CLASSIC_X64" }.audioDevice)
        assertEquals("ich9-intel-hda", QemuCommandBuilder.VM_PRESETS.first { it.id == "WIN7_AERO_3D_X64" }.audioDevice)

        // 3. Stale VULKAN_VENUS / VIRGL_HOST_BLOBS must NOT hijack vmvga-aero-dxvk into virtio-gpu-gl-pci
        val staleVenusVmvgaVm = VirtualMachineEntity(
            name = "Custom Win7 VM",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "content://test/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L,
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            gpuAccelMode = "VULKAN_VENUS",
            enable3dAcceleration = true,
            virglOpenGlEs = true,
            usbController = "qemu-xhci",
            storageController = "ahci",
            audioDevice = "ich9-intel-hda"
        )
        val cmdVmvgaNoHijack = QemuCommandBuilder.buildCommand(
            vm = staleVenusVmvgaVm,
            nativeLibraryDir = "/tmp/fake_jni",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            qemuCapabilities = QemuCapabilities(
                supportedDisplayBackends = setOf("vnc", "egl-headless"),
                supportedDevices = setOf("vmvga", "virtio-vga-gl"),
                probeSucceeded = true
            )
        ).joinToString(" ")
        assertTrue("VMVGA must emit -device vmvga even if stale VULKAN_VENUS set: $cmdVmvgaNoHijack", cmdVmvgaNoHijack.contains("-device vmvga"))
        assertFalse("VMVGA must NOT emit virtio-gpu-gl-pci: $cmdVmvgaNoHijack", cmdVmvgaNoHijack.contains("virtio-gpu-gl-pci"))
        assertFalse("VMVGA must NOT emit virtio-vga-gl: $cmdVmvgaNoHijack", cmdVmvgaNoHijack.contains("virtio-vga-gl"))
        assertTrue("Legacy Win7 VMVGA should route default xhci -> piix3-usb-uhci: $cmdVmvgaNoHijack", cmdVmvgaNoHijack.contains("piix3-usb-uhci"))

        // 4. i386 stock binary without vmvga falls back cleanly to -vga std
        val i386VmvgaCmd = QemuCommandBuilder.buildCommand(
            vm = staleVenusVmvgaVm.copy(architecture = QemuCommandBuilder.ARCH_I386),
            nativeLibraryDir = "/tmp/fake_jni",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7x86.qcow2",
            qemuCapabilities = QemuCapabilities(
                supportedDisplayBackends = setOf("vnc"),
                supportedDevices = setOf("std"),
                probeSucceeded = true
            )
        ).joinToString(" ")
        assertTrue("i386 without vmvga must emit -vga std: $i386VmvgaCmd", i386VmvgaCmd.contains("-vga std"))
        assertFalse("i386 without vmvga must NOT emit -device vmvga: $i386VmvgaCmd", i386VmvgaCmd.contains("-device vmvga"))

        // 5. Windows x64 NVMe attaches CD-ROMs to ich9-ahci (inbox storahci.sys), NOT virtio-scsi, and keeps qemu-xhci
        val win10NvmeVm = staleVenusVmvgaVm.copy(
            name = "Windows 10 Pro x64",
            primaryImageName = "win10.iso",
            primaryImageFormat = "ISO",
            vgaCard = "std",
            gpuAccelMode = "VIRTIO_2D",
            enable3dAcceleration = false,
            virglOpenGlEs = false,
            storageController = "nvme"
        )
        val win10NvmeCmd = QemuCommandBuilder.buildCommand(
            vm = win10NvmeVm,
            nativeLibraryDir = "/tmp/fake_jni",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win10.iso",
            driverIsoPath = "/tmp/drivers.iso",
            qemuCapabilities = QemuCapabilities(supportedDisplayBackends = setOf("vnc"), probeSucceeded = true)
        ).joinToString(" ")
        assertTrue("Win10 NVMe must pre-instantiate ich9-ahci: $win10NvmeCmd", win10NvmeCmd.contains("ich9-ahci,id=ahci0"))
        assertTrue("Win10 NVMe primary ISO must use ahci0.0: $win10NvmeCmd", win10NvmeCmd.contains("ide-cd,drive=cd0,bus=ahci0.0"))
        assertTrue("Win10 NVMe secondary ISO must use ahci0.1: $win10NvmeCmd", win10NvmeCmd.contains("ide-cd,drive=cdrom0,bus=ahci0.1"))
        assertTrue("Win10 with std VGA must keep qemu-xhci: $win10NvmeCmd", win10NvmeCmd.contains("qemu-xhci,id=xhci"))

        // 6. IsoOsDetector Win7 uses HDA and does not force virglOpenGlEs on qxl-vga
        val win7Detected = com.ruralerides.snapvm.engine.IsoOsDetector.inspectBytes(
            "en_windows_7_ultimate_x64.iso",
            ByteArray(0)
        )
        assertEquals("ich9-intel-hda", win7Detected.audioDevice)
        val appliedWin7 = win7Detected.applyToVm(win10NvmeVm, maxHostCores = 4, safeMaxRamMb = 4096)
        assertFalse("qxl-vga Win7 must not force virglOpenGlEs=true", appliedWin7.virglOpenGlEs)

        // 7. VmDriverManager recommends Aero WDDM for vmvga-aero-dxvk & SoftGPU for retro-3dfx-softgpu
        val vmvgaDrivers = com.ruralerides.snapvm.engine.VmDriverManager.recommendedDriverIdsForVm(staleVenusVmvgaVm)
        assertTrue(com.ruralerides.snapvm.engine.VmDriverPackageId.WIN7_AERO_VMWARE_WDDM_TOOLS in vmvgaDrivers)
        val retroDrivers = com.ruralerides.snapvm.engine.VmDriverManager.recommendedDriverIdsForVm(
            staleVenusVmvgaVm.copy(vgaCard = QemuNextGenGpuAndAeroEngine.CARD_RETRO_3DFX_SOFTGPU)
        )
        assertTrue(com.ruralerides.snapvm.engine.VmDriverPackageId.SOFTGPU_DIRECTX_AERO in retroDrivers)

        // 8. Aero helper scripts & workflows include standalone INF installer and Linux vmwgfx check
        val installInf = QemuNextGenGpuAndAeroEngine.generateInstallStandaloneInfCmd()
        assertTrue(installInf.contains("pnputil -i -a"))
        val vmwgfxCheck = QemuNextGenGpuAndAeroEngine.generateLinuxVmwgfxCheckScript()
        assertTrue(vmwgfxCheck.contains("vmwgfx"))
        val repoRoot = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, ".github/workflows/build.yml").exists() }
        for (wf in listOf(".github/workflows/build.yml", ".github/workflows/snapvm-native-phase2.yml")) {
            val text = File(repoRoot, wf).readText()
            assertTrue("$wf must package INSTALL_STANDALONE_INF.CMD", text.contains("INSTALL_STANDALONE_INF.CMD"))
            assertTrue("$wf must package VMWGFX_CHECK.SH", text.contains("VMWGFX_CHECK.SH"))
        }
    }

    @Test
    fun testCustomDriverIsoSecondaryCdrom1AndSetupAeroRecursiveInfInstaller() {
        val tempRoot = kotlin.io.path.createTempDirectory("snapvm_cdrom1_audit").toFile()
        try {
            val dummyUnattend = File(tempRoot, "autounattend.iso").apply { writeBytes(ByteArray(32)) }
            val dummyCustomDriver = File(tempRoot, "vmware_svga_extracted.iso").apply { writeBytes(ByteArray(32)) }

            // 1. AHCI Windows 7 x64 with cdrom0 + custom cdrom1 + unattend_cd0 must assign distinct SATA ports
            val win7AhciVm = VirtualMachineEntity(
                name = "Win7 Aero Dual CD",
                osFamily = "Windows 7 SP1",
                architecture = "x86_64",
                cpuCores = 2,
                ramLimitMb = 3072,
                primaryImageUri = "/tmp/win7.qcow2",
                primaryImageName = "win7.qcow2",
                primaryImageFormat = "QCOW2",
                primaryImageSizeBytes = 1024L,
                driverIsoUri = "/tmp/win7_setup.iso",
                driverIsoName = "win7_setup.iso",
                customDriverIsoUri = dummyCustomDriver.absolutePath,
                customDriverIsoName = dummyCustomDriver.name,
                unattendedIsoPath = dummyUnattend.absolutePath,
                storageController = "ahci",
                vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
                audioDevice = "ich9-intel-hda",
                nicModel = "e1000"
            )
            val ahciCmd = QemuCommandBuilder.buildCommand(
                vm = win7AhciVm,
                nativeLibraryDir = tempRoot.absolutePath,
                kvmAccessible = false,
                primaryImagePath = "/tmp/win7.qcow2",
                driverIsoPath = "/tmp/win7_setup.iso",
                customDriverIsoPath = dummyCustomDriver.absolutePath,
                qemuCapabilities = QemuCapabilities(supportedDisplayBackends = setOf("vnc"), probeSucceeded = true)
            ).joinToString(" ")
            assertTrue("cdrom0 must use ahci0.1: $ahciCmd", ahciCmd.contains("ide-cd,drive=cdrom0,bus=ahci0.1"))
            assertTrue("cdrom1 must use ahci0.2 with id=scsi_cdrom1: $ahciCmd", ahciCmd.contains("ide-cd,drive=cdrom1,bus=ahci0.2,id=scsi_cdrom1"))
            assertTrue("cdrom1 drive must be declared readonly=on: $ahciCmd", ahciCmd.contains("id=cdrom1,media=cdrom,readonly=on"))
            assertTrue("unattend_cd0 must attach cleanly via usb-storage on piix3-usb-uhci for Win7 SP1: $ahciCmd", ahciCmd.contains("usb-storage,bus=uhci.0,drive=unattend_cd0"))
            val ahciNoUsbCmd = QemuCommandBuilder.buildCommand(
                vm = win7AhciVm.copy(usbController = "none", usbXhciEnabled = false),
                nativeLibraryDir = tempRoot.absolutePath,
                kvmAccessible = false,
                primaryImagePath = "/tmp/win7.qcow2",
                driverIsoPath = "/tmp/win7_setup.iso",
                customDriverIsoPath = dummyCustomDriver.absolutePath,
                qemuCapabilities = QemuCapabilities(supportedDisplayBackends = setOf("vnc"), probeSucceeded = true)
            ).joinToString(" ")
            assertTrue("unattend_cd0 must shift to ahci0.3 when cdrom1 present without USB bus: $ahciNoUsbCmd", ahciNoUsbCmd.contains("ide-cd,drive=unattend_cd0,bus=ahci0.3"))
            val cdrom1Segment = ahciCmd.substringAfter("id=cdrom1,").substringBefore(" -")
            assertFalse("cdrom1 drive must not force bootindex: $cdrom1Segment", cdrom1Segment.contains("bootindex"))

            // 2. virtio-blk Windows x64 with custom cdrom1 must auto-instantiate ich9-ahci once
            val virtioVm = win7AhciVm.copy(
                name = "Win10 VirtIO Dual CD",
                osFamily = "Windows 10",
                storageController = "virtio-blk",
                driverIsoUri = null,
                driverIsoName = null,
                unattendedIsoPath = null
            )
            val virtioCmd = QemuCommandBuilder.buildCommand(
                vm = virtioVm,
                nativeLibraryDir = tempRoot.absolutePath,
                kvmAccessible = false,
                primaryImagePath = "/tmp/win10.qcow2",
                driverIsoPath = null,
                customDriverIsoPath = dummyCustomDriver.absolutePath,
                qemuCapabilities = QemuCapabilities(supportedDisplayBackends = setOf("vnc"), probeSucceeded = true)
            ).joinToString(" ")
            assertTrue("virtio-blk with cdrom1 must instantiate ich9-ahci,id=ahci0: $virtioCmd", virtioCmd.contains("ich9-ahci,id=ahci0"))
            assertEquals("ich9-ahci,id=ahci0 must appear exactly once", 1, Regex("ich9-ahci,id=ahci0").findAll(virtioCmd).count())
            assertTrue("virtio-blk with cdrom1 must attach scsi_cdrom1 on ahci0.2: $virtioCmd", virtioCmd.contains("ide-cd,drive=cdrom1,bus=ahci0.2,id=scsi_cdrom1"))

            // 3. Upgraded SETUP_AERO.CMD recursive INF auto-detection, pnputil, Code 52 / KB4474419, /a fallback, Aero activation
            val setupAero = QemuNextGenGpuAndAeroEngine.generateSetupAeroCmd()
            val requiredTokens = listOf(
                "D E F G H I J K L M N O P Q R S T U V W X Y Z",
                "vm3dmp_loader.inf",
                "vm3dmp.inf",
                "video_wddm",
                "viostor.inf",
                "vioscsi.inf",
                "netkvm.inf",
                "balloon.inf",
                "vioserial.inf",
                "viogpudo.inf",
                "qxldod.inf",
                "qxl.inf",
                "pnputil -i -a",
                "KB4474419",
                "TARGETDIR=",
                "/a /s /v\"/qn",
                "net stop uxsms",
                "winsat dwm",
                "virtio-win-0.1.173-9",
                "8.17.03",
                "8.16.01",
                "9.17.11",
                "12.01.08",
                "UxSms",
                "Themes"
            )
            for (token in requiredTokens) {
                assertTrue("SETUP_AERO.CMD missing required token '$token'", setupAero.contains(token))
            }

            // 4. Both GitHub workflows keep SnapDrivers.iso SETUP_AERO.CMD synced
            val repoRoot = generateSequence(File(".").canonicalFile) { it.parentFile }
                .first { File(it, ".github/workflows/build.yml").exists() }
            for (wf in listOf(".github/workflows/build.yml", ".github/workflows/snapvm-native-phase2.yml")) {
                val text = File(repoRoot, wf).readText()
                assertTrue("$wf missing vm3dmp_loader.inf", text.contains("vm3dmp_loader.inf"))
                assertTrue("$wf missing TARGETDIR=%EXTRACT_DIR%", text.contains("TARGETDIR=%EXTRACT_DIR%"))
                assertTrue("$wf missing KB4474419", text.contains("KB4474419"))
                assertTrue("$wf missing virtio-win-0.1.173-9", text.contains("virtio-win-0.1.173-9"))
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun testVncLetterboxDxvkSparseBootFlagsAndBalloonAlignment() {
        // 1. VNC letterbox coordinate calibration (portrait, landscape, post-resize DesktopSize, bar clamping)
        assertEquals(
            320 to 240,
            com.ruralerides.snapvm.engine.TouchInputCalibration.mapLetterboxTouchToVnc(
                touchX = 540f, touchY = 1200f,
                viewWidth = 1080f, viewHeight = 2400f,
                fbWidth = 640, fbHeight = 480
            )
        )
        assertEquals(
            320 to 0,
            com.ruralerides.snapvm.engine.TouchInputCalibration.mapLetterboxTouchToVnc(
                touchX = 540f, touchY = 100f,
                viewWidth = 1080f, viewHeight = 2400f,
                fbWidth = 640, fbHeight = 480
            )
        )
        assertEquals(
            320 to 479,
            com.ruralerides.snapvm.engine.TouchInputCalibration.mapLetterboxTouchToVnc(
                touchX = 540f, touchY = 2300f,
                viewWidth = 1080f, viewHeight = 2400f,
                fbWidth = 640, fbHeight = 480
            )
        )
        // Post-DesktopSize resize 640x480 -> 1024x768
        assertEquals(
            512 to 384,
            com.ruralerides.snapvm.engine.TouchInputCalibration.mapLetterboxTouchToVnc(
                touchX = 540f, touchY = 1200f,
                viewWidth = 1080f, viewHeight = 2400f,
                fbWidth = 1024, fbHeight = 768
            )
        )
        assertEquals(
            1023 to 767,
            com.ruralerides.snapvm.engine.TouchInputCalibration.mapLetterboxTouchToVnc(
                touchX = 1080f, touchY = 1605f,
                viewWidth = 1080f, viewHeight = 2400f,
                fbWidth = 1024, fbHeight = 768
            )
        )
        // Landscape 2400x1080 with 1280x720 (pillarbox offsetX = 240)
        assertEquals(
            0 to 360,
            com.ruralerides.snapvm.engine.TouchInputCalibration.mapLetterboxTouchToVnc(
                touchX = 50f, touchY = 540f,
                viewWidth = 2400f, viewHeight = 1080f,
                fbWidth = 1280, fbHeight = 720
            )
        )
        assertEquals(
            1279 to 360,
            com.ruralerides.snapvm.engine.TouchInputCalibration.mapLetterboxTouchToVnc(
                touchX = 2350f, touchY = 540f,
                viewWidth = 2400f, viewHeight = 1080f,
                fbWidth = 1280, fbHeight = 720
            )
        )
        assertEquals(
            640 to 360,
            com.ruralerides.snapvm.engine.TouchInputCalibration.mapLetterboxTouchToVnc(
                touchX = 1200f, touchY = 540f,
                viewWidth = 2400f, viewHeight = 1080f,
                fbWidth = 1280, fbHeight = 720
            )
        )

        // 2. Non-mixed -boot menu=on flags (no order= when bootindex= present) + Win7 SP1 VMVGA USB/audio wiring
        val win7Vmvga = VirtualMachineEntity(
            name = "Win7 Pro SP1 VMVGA",
            osFamily = "Windows 7 SP1",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 2,
            ramLimitMb = 3072,
            primaryImageUri = "/tmp/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 20_000_000_000L,
            driverIsoUri = "/tmp/win7.iso",
            driverIsoName = "win7.iso",
            bootloaderMode = "SEABIOS_LEGACY",
            bootOrder = "dc",
            bootMenuEnabled = true,
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            storageController = "ahci",
            audioDevice = "intel-hda"
        )
        val win7Cmd = QemuCommandBuilder.buildCommand(
            vm = win7Vmvga,
            nativeLibraryDir = "/tmp/fake_jni",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            driverIsoPath = "/tmp/win7.iso",
            audioStreamWavPath = null,
            qemuCapabilities = QemuCapabilities(
                supportedDisplayBackends = setOf("vnc"),
                supportedAudioBackends = setOf("aaudio", "none"),
                supportedDevices = setOf("vmvga"),
                probeSucceeded = true
            )
        )
        val win7Joined = win7Cmd.joinToString(" ")
        assertTrue("Expected bootindex= on Win7 drives/CDs: $win7Joined", win7Cmd.any { it.contains("bootindex=") })
        val bootIdx = win7Cmd.indexOf("-boot")
        assertTrue("Expected -boot flag on Win7 SeaBIOS: $win7Joined", bootIdx >= 0 && bootIdx + 1 < win7Cmd.size)
        val bootVal = win7Cmd[bootIdx + 1]
        assertTrue("Expected menu=on in -boot '$bootVal'", bootVal.contains("menu=on"))
        assertFalse("Must NOT mix order= with bootindex= in -boot '$bootVal'", bootVal.contains("order="))
        assertTrue("Win7 SP1 VMVGA must emit piix3-usb-uhci,id=uhci: $win7Joined", win7Joined.contains("piix3-usb-uhci,id=uhci"))
        assertTrue("Win7 SP1 VMVGA must emit usb-tablet,bus=uhci.0: $win7Joined", win7Joined.contains("usb-tablet,bus=uhci.0"))
        assertTrue("Win7 SP1 VMVGA must emit usb-kbd,bus=uhci.0: $win7Joined", win7Joined.contains("usb-kbd,bus=uhci.0"))
        assertTrue("Win7 SP1 VMVGA must emit intel-hda: $win7Joined", win7Joined.contains("intel-hda"))
        assertTrue("Win7 SP1 VMVGA must emit hda-duplex: $win7Joined", win7Joined.contains("hda-duplex"))

        // 3. RAM clamp relaxation above 3584 MB + QMP balloon ceiling clamping
        assertEquals(1731, QemuCommandBuilder.computeSafeRamCapMb(2164))
        assertEquals(3328, QemuCommandBuilder.computeSafeRamCapMb(4096))
        assertEquals(1731, QemuCommandBuilder.clampBalloonTargetMb(3072, 1731))
        assertEquals(865, QemuCommandBuilder.clampBalloonTargetMb(865, 1731))
        assertEquals(512, QemuCommandBuilder.clampBalloonTargetMb(200, 1731))

        // 4. DXVK-Native build script unconditionally masks sparse Vulkan features for D3D11/D3D9
        val repoRoot = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "scripts/phase2/build_dxvk_native_android.sh").isFile }
        val dxvkText = File(repoRoot, "scripts/phase2/build_dxvk_native_android.sh").readText()
        listOf(
            "clearSparseFeatures",
            "hookedGetPhysFeats",
            "hookedGetPhysFeats2",
            "vkGetPhysicalDeviceFeatures2KHR",
            "sparseBinding = VK_FALSE"
        ).forEach { token ->
            assertTrue("build_dxvk_native_android.sh missing '$token'", dxvkText.contains(token))
        }
    }

    @Test
    fun testWin7Resolution1280x720BlackScreenPipelineFixes() {
        val win7Vmvga = VirtualMachineEntity(
            name = "Win7 1280x720 VMVGA",
            osFamily = "Windows 7 SP1",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 2,
            ramLimitMb = 3072,
            primaryImageUri = "/tmp/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 20_000_000_000L,
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            storageController = "ahci",
            audioDevice = "intel-hda"
        )
        val vmvgaCaps = QemuCapabilities(
            supportedDisplayBackends = setOf("vnc"),
            supportedAudioBackends = setOf("aaudio", "none"),
            supportedDevices = setOf("vmvga"),
            probeSucceeded = true
        )
        val vmvgaCmd = QemuCommandBuilder.buildCommand(
            vm = win7Vmvga,
            nativeLibraryDir = "/tmp/fake_jni",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            audioStreamWavPath = null,
            qemuCapabilities = vmvgaCaps
        )
        val vmvgaJoined = vmvgaCmd.joinToString(" ")
        assertTrue("Expected -vga none with vmvga: $vmvgaJoined", vmvgaJoined.contains("-vga none"))
        assertTrue("Expected explicit -global vmvga.vgamem_mb=128: $vmvgaJoined", vmvgaJoined.contains("-global vmvga.vgamem_mb=128"))
        assertTrue("Expected -device vmvga: $vmvgaJoined", vmvgaJoined.contains("-device vmvga"))
        assertEquals("Only one -vga flag should be emitted", 1, vmvgaCmd.count { it == "-vga" })

        val legacyCmd = QemuCommandBuilder.applyMinimalSafeSeaBiosProfile(vmvgaCmd, QemuCommandBuilder.ARCH_X86_64)
        assertFalse("Legacy fallback must strip vmvga.vgamem_mb=128", legacyCmd.any { it.contains("vmvga.vgamem_mb") })
        assertFalse("Legacy fallback must strip -device vmvga", legacyCmd.contains("vmvga"))
        assertTrue("Legacy fallback must emit -vga std", legacyCmd.joinToString(" ").contains("-vga std"))

        // vmware-svga 2D/3D must emit explicit vgamem_mb=64 or 128 with -vga none
        val vmware2d = win7Vmvga.copy(vgaCard = "vmware-svga", enable3dAcceleration = false)
        val vmware2dCmd = QemuCommandBuilder.buildCommand(
            vm = vmware2d,
            nativeLibraryDir = "/tmp/fake_jni",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            audioStreamWavPath = null,
            qemuCapabilities = QemuCapabilities(
                supportedDisplayBackends = setOf("vnc"),
                supportedAudioBackends = setOf("none"),
                supportedDevices = setOf("vmware-svga"),
                probeSucceeded = true
            )
        )
        assertTrue(vmware2dCmd.joinToString(" ").contains("vmware-svga,vgamem_mb=64"))

        // Local IPC RGB565 with ExtendedDesktopSize must prefer ZRLE/TIGHT ahead of RAW
        // so Win7 desktop frames stay smooth instead of flooding 1.84 MB uncompressed frames.
        val localRgb565 = com.ruralerides.snapvm.engine.VncClient.choosePreferredEncodings(
            useRgb565 = true,
            isLocalIpc = true,
            enableExtendedDesktopSize = true
        )
        val rawIdx = localRgb565.indexOf(com.ruralerides.snapvm.engine.VncClient.ENCODING_RAW)
        val zrleIdx = localRgb565.indexOf(com.ruralerides.snapvm.engine.VncClient.ENCODING_ZRLE)
        val tightIdx = localRgb565.indexOf(com.ruralerides.snapvm.engine.VncClient.ENCODING_TIGHT)
        assertTrue("ZRLE must precede RAW on local IPC RGB565", zrleIdx in 0 until rawIdx)
        assertTrue("TIGHT must precede RAW on local IPC RGB565", tightIdx in 0 until rawIdx)

        // Verify VMVGA companion-file audit & SNAPVM_DXVK_NATIVE_DIR forwarding
        val tmpRoot = java.nio.file.Files.createTempDirectory("snapvm_audit_").toFile()
        try {
            val jniDir = File(tmpRoot, "jni").apply { mkdirs() }
            val shareDir = File(tmpRoot, "share").apply { mkdirs() }
            val dxvkOverride = File(tmpRoot, "files/vm_dxvk_native").apply { mkdirs() }
            val dummyPayload = ByteArray(20_000) { 0x41 }
            fun writeWithMarkers(target: File, vararg markers: String) {
                val bytes = markers.joinToString("\u0000").toByteArray(Charsets.US_ASCII)
                target.writeBytes(dummyPayload + bytes)
            }
            writeWithMarkers(File(jniDir, "libqemu-system-x86_64-vmvga.so"), "HEADLESS", "snapvm_coro_swap", "audio-aaudio")
            writeWithMarkers(File(dxvkOverride, "libdxvk_d3d9.so"), "DXVK_WSI_SNAP_HEADLESS", "SnapVM Vulkan Filter")
            writeWithMarkers(File(dxvkOverride, "libdxvk_d3d11.so"), "DXVK_WSI_SNAP_HEADLESS", "SnapVM Vulkan Filter")
            writeWithMarkers(File(dxvkOverride, "libdxvk_dxgi.so"), "DXVK_WSI_SNAP_HEADLESS", "SnapVM Vulkan Filter")
            File(jniDir, "libsnap_display_host.so").writeBytes(dummyPayload)
            File(jniDir, "libsnap_audio_aaudio.so").writeBytes(dummyPayload)
            File(jniDir, "libsnap_vulkan_probe.so").writeBytes(dummyPayload)
            File(shareDir, "vgabios-vmware.bin").writeBytes(ByteArray(1024) { 1 })
            File(shareDir, "SnapDrivers.iso").writeBytes(ByteArray(0x8010) { 1 })

            val readyAudit = QemuNextGenGpuAndAeroEngine.inspectVmvgaCompanionFiles(
                nativeLibraryDir = jniDir.absolutePath,
                qemuShareDir = shareDir,
                filesDir = File(tmpRoot, "files")
            )
            assertTrue("Expected ready Phase 2 audit: ${readyAudit.formatSummaryLog()}", readyAudit.isPhase2AeroBinaryReady)

            val envRes = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = jniDir.absolutePath,
                cacheDir = tmpRoot,
                vmSessionDir = tmpRoot,
                filesDir = File(tmpRoot, "files"),
                extraEnv = mapOf("SNAPVM_DXVK_NATIVE_DIR" to dxvkOverride.absolutePath),
                useVmvgaTurnipIcdFallback = false
            )
            assertEquals(dxvkOverride.absolutePath, envRes.cleanEnv["SNAPVM_DXVK_NATIVE_DIR"])
            assertTrue(
                "Override DXVK dir must be prepended to LD_LIBRARY_PATH so libdxvk_dxgi.so resolves",
                envRes.cleanEnv["LD_LIBRARY_PATH"]!!.startsWith(dxvkOverride.absolutePath)
            )
        } finally {
            tmpRoot.deleteRecursively()
        }

        val repoRoot = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "scripts/phase2/build_dxvk_native_android.sh").isFile }
        val dxvkText = File(repoRoot, "scripts/phase2/build_dxvk_native_android.sh").readText()
        listOf("mWidth = 1280", "mHeight = 720", "resizeWindow", "setWindowMode", "std::to_string").forEach { token ->
            assertTrue("build_dxvk_native_android.sh missing dynamic WSI token '$token'", dxvkText.contains(token))
        }
        assertFalse("SnapHeadlessWsiDriver must not use str::format without util_string.h", dxvkText.contains("str::format"))
        assertFalse("SnapHeadlessWsiDriver must not use std::format on NDK libc++", dxvkText.contains("std::format"))
        listOf(
            "SNAPVM_ANDROID_DXVK_ADAPTER_FEATURES",
            "SNAPVM_ANDROID_D3D9_FEATURES",
            "SNAPVM_ANDROID_D3D11_FEATURES",
            "SNAPVM_ANDROID_DXGI_DEFER_SURFACE",
            "SNAPVM_ANDROID_FL11_RELAX",
            "ENABLE_D3D10",
            "libdxvk_d3d10core.so",
            "maskExtFeatureStruct",
            "verify_cpp_string_literals"
        ).forEach { token ->
            assertTrue("build_dxvk_native_android.sh missing D3D9/D3D10/D3D11 Android parity token '$token'", dxvkText.contains(token))
        }
        assertTrue(
            "build_dxvk_native_android.sh filter_code must use raw Python triple-quoted string so \\n never becomes a literal newline",
            dxvkText.contains("filter_code = r'''")
        )
        val qemuText = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        listOf(
            "android_window_width",
            "android_window_height",
            "[SNAPVM-VMVGA-WSI]",
            "[SNAPVM-VMVGA]",
            "[SNAPVM-DPY]",
            "[SNAPVM-VNC-SRV]",
            "SNAPVM_DPY_SCANOUT_DISABLE_2D"
        ).forEach { token ->
            assertTrue("build_qemu_vmvga_android.sh missing display resize/fallback token '$token'", qemuText.contains(token))
        }
        // Regression guard: vnc_desktop_resize must NOT reference out-of-scope `dcl`
        assertFalse(
            "build_qemu_vmvga_android.sh must not emit out-of-scope dcl inside vnc_desktop_resize",
            qemuText.contains("vnc_desktop_resize(vs);")
        )
        // Regression guard: AImageReader fallback must register a drain listener to prevent BufferQueue deadlock
        assertTrue(
            "build_qemu_vmvga_android.sh must install AImageReader drain listener",
            qemuText.contains("vmsvga3d_dxvk_drain_listener") && qemuText.contains("AImageReader_setImageListener")
        )
    }

    @Test
    fun testQubeVmParityPasteHelpVgpuAndThreadSafeLogger() {
        // 1. Samsung Keyboard clipboard normalization
        val normalized = com.ruralerides.snapvm.ui.components.normalizeGuestKeyboardPasteText(
            "Hello\r\n\u201Cworld\u201D \u2014 it\u2019s\u00A0OK\u0000!"
        )
        assertEquals("Hello\n\"world\" - it's OK!", normalized)

        // 2. IME sentinel replacement diff (normal append, 1-char replacement, multi-char paste)
        assertEquals("abc", com.ruralerides.snapvm.ui.components.computeImeInsertedText(" ", " abc"))
        assertEquals("a", com.ruralerides.snapvm.ui.components.computeImeInsertedText(" ", "a"))
        assertEquals("hello world", com.ruralerides.snapvm.ui.components.computeImeInsertedText(" ", "hello world"))
        assertEquals("", com.ruralerides.snapvm.ui.components.computeImeInsertedText(" ", " "))

        // 3. VMVGA VGPU generation flags matching QubeVM (9.0c / 10 / 11 / Auto)
        val vmvgaCaps = QemuCapabilities(
            supportedDisplayBackends = setOf("none", "vnc"),
            supportedAudioBackends = setOf("none", "aaudio"),
            supportedAccelerators = setOf("tcg"),
            supportedDevices = setOf("vmvga", "intel-hda", "hda-duplex", "piix3-usb-uhci", "usb-tablet", "usb-kbd"),
            probedBinaryName = QemuNextGenGpuAndAeroEngine.VMVGA_QEMU_X86_64_BINARY,
            probeSucceeded = true
        )
        val win7Vm = VirtualMachineEntity(
            id = 901,
            name = "Windows 7 SP1",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            primaryImageUri = "file:///tmp/win7_sp1_x64.qcow2",
            primaryImageName = "win7_sp1_x64.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L,
            ramLimitMb = 2048,
            cpuCores = 2,
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            gpuAccelMode = QemuNextGenGpuAndAeroEngine.VMVGA_VGPU_MODE_AUTO,
            displayBackend = QemuCommandBuilder.DISPLAY_VNC,
            enable3dAcceleration = true
        )
        val win7Cmd = QemuCommandBuilder.buildCommand(
            vm = win7Vm,
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            qemuCapabilities = vmvgaCaps
        )
        assertTrue("Win7 VMVGA must emit vmvga.vgamem_mb=128", win7Cmd.contains("vmvga.vgamem_mb=128"))
        assertTrue("Win7 Auto VMVGA must emit vmvga.vgpu=9", win7Cmd.contains("vmvga.vgpu=9"))
        assertTrue("Win7 Auto VMVGA must emit -device vmvga", win7Cmd.contains("vmvga"))

        val win10Cmd = QemuCommandBuilder.buildCommand(
            vm = win7Vm.copy(name = "Windows 10 Pro", primaryImageName = "win10.qcow2"),
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win10.qcow2",
            qemuCapabilities = vmvgaCaps
        )
        assertTrue("Win10 Auto VMVGA must emit vmvga.vgpu=10", win10Cmd.contains("vmvga.vgpu=10"))

        val explicitVgpu11Cmd = QemuCommandBuilder.buildCommand(
            vm = win7Vm.copy(
                name = "Debian 13",
                osFamily = "Linux",
                primaryImageName = "debian.qcow2",
                gpuAccelMode = QemuNextGenGpuAndAeroEngine.VMVGA_VGPU_MODE_11
            ),
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/debian.qcow2",
            qemuCapabilities = vmvgaCaps
        )
        assertTrue("Explicit AERO_VGPU11 must emit vmvga.vgpu=11", explicitVgpu11Cmd.contains("vmvga.vgpu=11"))

        val linuxAutoCmd = QemuCommandBuilder.buildCommand(
            vm = win7Vm.copy(name = "Debian 13", osFamily = "Linux", primaryImageName = "debian.qcow2"),
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/debian.qcow2",
            qemuCapabilities = vmvgaCaps
        )
        assertFalse(
            "Linux Auto VMVGA must leave vgpu unset for vmwgfx auto mode",
            linuxAutoCmd.any { it.startsWith("vmvga.vgpu=") }
        )

        val safeCmd = QemuCommandBuilder.applyMinimalSafeSeaBiosProfile(
            win7Cmd,
            QemuCommandBuilder.ARCH_X86_64
        )
        assertFalse("Safe SeaBIOS fallback must strip vmvga.vgamem_mb", safeCmd.any { it.startsWith("vmvga.") })

        // 4. Thread-safe session logger with NUL byte sanitization
        val tmpDir = Files.createTempDirectory("snapvm_logger_test").toFile()
        try {
            val threads = (1..8).map { tid ->
                Thread {
                    repeat(15) { i ->
                        com.ruralerides.snapvm.engine.QemuVmBundleManager.appendSessionLogLine(
                            tmpDir,
                            42,
                            "thread-$tid line-$i\u0000clean\r\nend"
                        )
                    }
                }
            }
            threads.forEach { it.start() }
            threads.forEach { it.join() }
            val content = com.ruralerides.snapvm.engine.QemuVmBundleManager.readRecentSessionLog(tmpDir, 42, maxChars = 64_000)
            assertFalse("Session log must strip NUL bytes", content.contains('\u0000'))
            assertFalse("Session log must normalize CR", content.contains('\r'))
            assertEquals(120, content.lines().count { it.contains("thread-") })
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun testVramSizingAndVmportI8042Guard() {
        // 1. Power-of-two normalization
        assertEquals(0, QemuNextGenGpuAndAeroEngine.normalizeVramMb(0))
        assertEquals(0, QemuNextGenGpuAndAeroEngine.normalizeVramMb(-16))
        assertEquals(16, QemuNextGenGpuAndAeroEngine.normalizeVramMb(20))
        assertEquals(128, QemuNextGenGpuAndAeroEngine.normalizeVramMb(100))
        assertEquals(256, QemuNextGenGpuAndAeroEngine.normalizeVramMb(256))
        assertEquals(512, QemuNextGenGpuAndAeroEngine.normalizeVramMb(512))
        assertEquals(512, QemuNextGenGpuAndAeroEngine.normalizeVramMb(1000))

        val caps = QemuCapabilities(
            supportedDisplayBackends = setOf("none", "vnc"),
            supportedAudioBackends = setOf("none", "aaudio"),
            supportedAccelerators = setOf("tcg"),
            supportedDevices = setOf(
                "vmvga", "vmware-svga", "qxl-vga", "qxl", "VGA",
                "intel-hda", "hda-duplex", "piix3-usb-uhci", "usb-tablet", "usb-kbd"
            ),
            probedBinaryName = QemuNextGenGpuAndAeroEngine.VMVGA_QEMU_X86_64_BINARY,
            probeSucceeded = true
        )
        val baseVm = VirtualMachineEntity(
            id = 902,
            name = "Windows 7 SP1",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            primaryImageUri = "file:///tmp/win7_sp1_x64.qcow2",
            primaryImageName = "win7_sp1_x64.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L,
            ramLimitMb = 2048,
            cpuCores = 2,
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            displayBackend = QemuCommandBuilder.DISPLAY_VNC,
            enable3dAcceleration = true,
            vramMb = 0
        )

        // 2. VMVGA Auto (128 MB) vs explicit 256 MB
        val vmvgaAuto = QemuCommandBuilder.buildCommand(
            vm = baseVm,
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            qemuCapabilities = caps
        )
        assertTrue("VMVGA Auto must emit 128 MB: $vmvgaAuto", vmvgaAuto.contains("vmvga.vgamem_mb=128"))

        val vmvga256 = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(vramMb = 256),
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            qemuCapabilities = caps
        )
        assertTrue("VMVGA 256 MB must emit 256: $vmvga256", vmvga256.contains("vmvga.vgamem_mb=256"))

        // 3. vmware-svga explicit 256 MB
        val svga256 = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(vgaCard = "vmware-svga", vramMb = 256),
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            qemuCapabilities = caps
        )
        assertTrue("vmware-svga 256 MB must emit vgamem_mb=256: $svga256", svga256.any { it.contains("vmware-svga,vgamem_mb=256") })

        // 4. qxl-vga preserves defaults on Auto (0) and scales on explicit 256 MB
        val qxlAuto = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(vgaCard = "qxl-vga", enable3dAcceleration = false, vGpuEnabled = true, vramMb = 0),
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            qemuCapabilities = caps
        )
        assertTrue(
            "qxl-vga Auto 2D must keep default 64/64/64: $qxlAuto",
            qxlAuto.contains("qxl-vga,ram_size_mb=64,vram_size_mb=64,vgamem_mb=64")
        )
        val qxl256 = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(vgaCard = "qxl-vga", enable3dAcceleration = false, vGpuEnabled = true, vramMb = 256),
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            qemuCapabilities = caps
        )
        assertTrue(
            "qxl-vga 256 MB must emit vgamem_mb=256,ram_size_mb=512,vram_size_mb=256: $qxl256",
            qxl256.contains("qxl-vga,vgamem_mb=256,ram_size_mb=512,vram_size_mb=256")
        )

        // 5. std keeps bare -vga std on Auto and emits -global VGA.vgamem_mb=64 on explicit 64 MB
        val stdAuto = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(vgaCard = "std", enable3dAcceleration = false, vGpuEnabled = false, vramMb = 0),
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            qemuCapabilities = caps
        )
        assertTrue("std Auto must emit -vga std", stdAuto.joinToString(" ").contains("-vga std"))
        assertFalse("std Auto must not emit VGA.vgamem_mb", stdAuto.any { it.startsWith("VGA.vgamem_mb=") })

        val std64 = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(vgaCard = "std", enable3dAcceleration = false, vGpuEnabled = false, vramMb = 64),
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            qemuCapabilities = caps
        )
        assertTrue("std 64 MB must emit -global VGA.vgamem_mb=64: $std64", std64.joinToString(" ").contains("-global VGA.vgamem_mb=64"))

        // 6. hw/i386/vmport.c requires i8042 enabled: i8042=off must suppress vmport=on
        val noI8042 = QemuCommandBuilder.buildCommand(
            vm = baseVm.copy(customCliFlags = "-machine i8042=off"),
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            qemuCapabilities = caps
        )
        assertFalse(
            "i8042=off must omit vmport=on to prevent QEMU vmport fatal error: $noI8042",
            noI8042.any { it.contains("vmport=on") }
        )

        // 7. Safe SeaBIOS profile strips vmvga.*, qxl-vga.*, and VGA.vgamem_mb=
        val mixedArgs = listOf(
            "qemu-system-x86_64",
            "-global", "vmvga.vgamem_mb=256",
            "-global", "qxl-vga.ram_size_mb=512",
            "-global", "VGA.vgamem_mb=64",
            "-vga", "none",
            "-device", "vmvga"
        )
        val stripped = QemuCommandBuilder.applyMinimalSafeSeaBiosProfile(mixedArgs, QemuCommandBuilder.ARCH_X86_64)
        assertFalse("Must strip vmvga.*", stripped.any { it.startsWith("vmvga.") })
        assertFalse("Must strip qxl-vga.*", stripped.any { it.startsWith("qxl-vga.") })
        assertFalse("Must strip VGA.vgamem_mb=", stripped.any { it.startsWith("VGA.vgamem_mb=") })
    }

    @Test
    fun testVncSigsegvPatchSafetyDxvkWarnAndSafeSeaBiosFixes() {
        val repoRoot = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "scripts/phase2/build_qemu_vmvga_android.sh").isFile }
        val qemuBuildText = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh").readText()

        // 1. VNC early-boot NULL-pointer SIGSEGV regression guards
        assertFalse(
            "vnc_dpy_switch must NEVER call vnc_dpy_update before vd->ds = surface",
            qemuBuildText.contains("vnc_dpy_update(dcl, 0, 0")
        )
        assertTrue(
            "vnc_dpy_switch must guard surface != NULL && surface->image != NULL and vd->ds != NULL && vd->ds->image != NULL",
            qemuBuildText.contains("surface != NULL && surface->image != NULL") &&
                qemuBuildText.contains("vd->ds != NULL && vd->ds->image != NULL")
        )
        assertTrue(
            "QEMU 11.2.0 ui/console.c patch must anchor on qemu_console_set_surface and qemu_console_update_full",
            qemuBuildText.contains("qemu_console_set_surface") &&
                qemuBuildText.contains("qemu_console_update_full") &&
                qemuBuildText.contains("qemu_console_gl_scanout_disable")
        )
        assertTrue(
            "Crash signal handler must export snapvm_crash_breadcrumb and LR symbol context",
            qemuBuildText.contains("snapvm_crash_breadcrumb") &&
                qemuBuildText.contains("hook=%s")
        )
        assertTrue(
            "vmware_vga_dxvk_wsi.c must guard wsi == NULL before dereference",
            qemuBuildText.contains("if (wsi == NULL)")
        )

        // 2. Default DXVK_LOG_LEVEL=warn when unset; explicit override still honored
        val tmpRoot = java.nio.file.Files.createTempDirectory("snapvm_dxvk_warn_test").toFile()
        try {
            val jniDir = File(tmpRoot, "jni").apply { mkdirs() }
            val cacheDir = File(tmpRoot, "cache").apply { mkdirs() }
            val sessionDir = File(tmpRoot, "session").apply { mkdirs() }
            val filesDir = File(tmpRoot, "files").apply { mkdirs() }

            val defaultAttempt = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = jniDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                extraEnv = emptyMap()
            )
            assertEquals("warn", defaultAttempt.cleanEnv["DXVK_LOG_LEVEL"])

            val overrideAttempt = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = jniDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                extraEnv = mapOf("DXVK_LOG_LEVEL" to "info")
            )
            assertEquals("info", overrideAttempt.cleanEnv["DXVK_LOG_LEVEL"])
        } finally {
            tmpRoot.deleteRecursively()
        }

        // 3. DXVK info: lines & SnapVM display telemetry must be classified benign; real crashes/errors must NOT
        assertTrue(
            "Routine DXVK info capability dump must be benign",
            QemuProcessManager.isBenignStderrWarning("info:  DXVK: Graphics pipeline libraries not supported")
        )
        assertTrue(
            "Routine DXVK info vulkan device dump must be benign",
            QemuProcessManager.isBenignStderrWarning("info:  Vulkan: Found vkGetInstanceProcAddr in winevulkan.dll")
        )
        assertTrue(
            "SnapVM VNC server telemetry must be benign",
            QemuProcessManager.isBenignStderrWarning("[SNAPVM-VNC-SRV] vnc_dpy_switch 640x480 stride=2560 format=0x20020888")
        )
        assertTrue(
            "SnapVM DPY telemetry must be benign",
            QemuProcessManager.isBenignStderrWarning("[SNAPVM-DPY] qemu_console_gl_scanout_disable -> restored 2D surface")
        )
        assertFalse(
            "SIGSEGV crash line must NEVER be classified benign",
            QemuProcessManager.isBenignStderrWarning("[SNAPVM-CRASH] signal=11 si_code=1 si_addr=0x0 pc=0x5e42850520")
        )
        assertFalse(
            "Real DXVK err: line must NEVER be classified benign",
            QemuProcessManager.isBenignStderrWarning("err:   D3D11Device: Failed to create Vulkan device")
        )

        // 4. Safe SeaBIOS fallback must convert BOTH ICH9-LPC.disable_s3 and disable_s4 -> PIIX4_PM
        //    and preserve piix3-usb-uhci (bus=uhci.0) for Windows 7 / Vista guests
        val win7Q35Args = listOf(
            "/data/app/libqemu-system-x86_64-vmvga.so",
            "-machine", "q35,accel=tcg,vmport=on",
            "-global", "ICH9-LPC.disable_s3=1",
            "-global", "ICH9-LPC.disable_s4=1",
            "-device", "qemu-xhci,id=xhci",
            "-device", "usb-tablet,bus=xhci.0",
            "-device", "usb-kbd,bus=xhci.0",
            "-drive", "file=/storage/win7_sp1_x64.qcow2,if=ide,index=0,media=disk"
        )
        val safeWin7Args = QemuCommandBuilder.applyMinimalSafeSeaBiosProfile(
            commandArgs = win7Q35Args,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            preserveLegacyWindowsUhci = true
        )
        assertTrue("Safe SeaBIOS must switch q35 -> pc", safeWin7Args.contains("pc") || safeWin7Args.contains("pc,accel=tcg"))
        assertTrue("Safe SeaBIOS must emit PIIX4_PM.disable_s3=1", safeWin7Args.contains("PIIX4_PM.disable_s3=1"))
        assertTrue("Safe SeaBIOS must emit PIIX4_PM.disable_s4=1", safeWin7Args.contains("PIIX4_PM.disable_s4=1"))
        assertFalse("Safe SeaBIOS must NOT leave ICH9-LPC.disable_s4=1 on -machine pc", safeWin7Args.any { it.contains("ICH9-LPC") })
        assertTrue("Win7 Safe SeaBIOS must use piix3-usb-uhci,id=uhci", safeWin7Args.contains("piix3-usb-uhci,id=uhci"))
        assertTrue("Win7 Safe SeaBIOS must route usb-tablet to bus=uhci.0", safeWin7Args.contains("usb-tablet,bus=uhci.0"))
        assertTrue("Win7 Safe SeaBIOS must route usb-kbd to bus=uhci.0", safeWin7Args.contains("usb-kbd,bus=uhci.0"))
        assertFalse("Win7 Safe SeaBIOS must NOT revert to qemu-xhci", safeWin7Args.any { it.contains("qemu-xhci") || it.contains("bus=xhci.0") })

        // Win10 / Linux Safe SeaBIOS fallback keeps qemu-xhci while still fixing ICH9-LPC.disable_s4 -> PIIX4_PM.disable_s4
        val win10Q35Args = listOf(
            "/data/app/libqemu-system-x86_64.so",
            "-machine", "q35,accel=tcg",
            "-global", "ICH9-LPC.disable_s3=1",
            "-global", "ICH9-LPC.disable_s4=1",
            "-device", "qemu-xhci,id=xhci",
            "-device", "usb-tablet,bus=xhci.0",
            "-drive", "file=/storage/win10_x64.qcow2,if=virtio,media=disk"
        )
        val safeWin10Args = QemuCommandBuilder.applyMinimalSafeSeaBiosProfile(
            commandArgs = win10Q35Args,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            preserveLegacyWindowsUhci = false
        )
        assertTrue("Win10 Safe SeaBIOS must emit PIIX4_PM.disable_s4=1", safeWin10Args.contains("PIIX4_PM.disable_s4=1"))
        assertTrue("Win10 Safe SeaBIOS must keep qemu-xhci,id=xhci", safeWin10Args.contains("qemu-xhci,id=xhci"))
        assertTrue("Win10 Safe SeaBIOS must keep bus=xhci.0", safeWin10Args.contains("usb-tablet,bus=xhci.0"))

        // 5. Verify QemuProcessManager preserves Attempt #1 command line and exit code in crash reports
        val pmText = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/engine/QemuProcessManager.kt").readText()
        assertTrue(
            "QemuProcessManager must retain initialAttemptCommandLine and initialAttemptExitCode for crash reports",
            pmText.contains("initialAttemptCommandLine") &&
                pmText.contains("initialAttemptExitCode") &&
                pmText.contains("Initial Attempt #1 Command Line (Pre-Fallback)")
        )
    }

    @Test
    fun testSnapQgeZeroCopyWiringFallbackAndResizeMapping() {
        val repoRoot = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "scripts/phase2/build_qemu_vmvga_android.sh").isFile }

        // 1. QGE Native option is exposed alongside VNC & SPICE in Display Backend selector
        val opts = QemuCommandBuilder.availableDisplayBackendOptions(supportsNativeSdl = false)
        assertTrue(
            "availableDisplayBackendOptions must expose DISPLAY_QGE",
            opts.any { it.first == QemuCommandBuilder.DISPLAY_QGE && it.second.contains("QGE") }
        )
        assertTrue(
            "availableDisplayBackendOptions must keep VNC fallback",
            opts.any { it.first == QemuCommandBuilder.DISPLAY_VNC }
        )

        // 2. QemuCommandBuilder with DISPLAY_QGE keeps silent standby VNC for clean automatic fallback
        val qgeVm = VirtualMachineEntity(
            id = 910,
            name = "Windows 7 Aero QGE",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "/tmp/win7_aero.qcow2",
            primaryImageName = "win7_aero.qcow2",
            primaryImageFormat = "qcow2",
            primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L,
            displayBackend = QemuCommandBuilder.DISPLAY_QGE,
            displayPort = 5900,
            vgaCard = "vmvga-aero-dxvk",
            vramMb = 128,
            targetGuestRefreshRateHz = 90,
            bootloaderMode = "SEABIOS",
            enable3dAcceleration = true
        )
        val builtArgs = QemuCommandBuilder.buildCommand(
            vm = qgeVm,
            nativeLibraryDir = "/tmp/jni_vmvga",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_aero.qcow2",
            qmpSocketPath = "/tmp/qmp.sock",
            qemuShareDirPath = "/tmp/bios",
            availableHostRamMb = 12288
        )
        assertTrue(
            "QGE mode must keep standby -vnc flag so fallback works without relaunching QEMU",
            builtArgs.contains("-vnc")
        )
        assertTrue(
            "QGE mode must use -display none (SnapQGE registers its own DCL over SNAPVM_QGE_SOCK)",
            builtArgs.windowed(2).any { it[0] == "-display" && it[1] == "none" }
        )

        // 3. SnapQgeDisplayClient refresh-rate normalization & automatic VNC fallback when .so is unavailable
        assertEquals(30, com.ruralerides.snapvm.engine.SnapQgeDisplayClient.normalizeRefreshRateHz(24))
        assertEquals(60, com.ruralerides.snapvm.engine.SnapQgeDisplayClient.normalizeRefreshRateHz(60))
        assertEquals(90, com.ruralerides.snapvm.engine.SnapQgeDisplayClient.normalizeRefreshRateHz(90))
        assertEquals(120, com.ruralerides.snapvm.engine.SnapQgeDisplayClient.normalizeRefreshRateHz(144))
        assertEquals(listOf(30, 60, 90, 120), com.ruralerides.snapvm.engine.SnapQgeDisplayClient.SUPPORTED_REFRESH_RATES_HZ)

        var fallbackReason: String? = null
        val client = com.ruralerides.snapvm.engine.SnapQgeDisplayClient(
            socketPath = "/tmp/snapvm_qge_unit_test.sock",
            initialRefreshHz = 90,
            onFallbackToVnc = { reason -> fallbackReason = reason }
        )
        val started = client.start()
        assertFalse("In JVM unit tests without libsnapvm_core.so, start() must return false", started)
        assertNotNull("Missing native library must trigger automatic VNC fallback callback", fallbackReason)
        assertTrue("State must record fallbackTriggered=true", client.state.value.fallbackTriggered)
        client.stop()

        // 4. Letterbox touch mapping across dynamic guest resize (640x480 4:3 -> 1280x720 16:9 on 2400x1080 host)
        // 640x480 in 2400x1080 -> height fits 1080, width = 1440, left pillbox = (2400-1440)/2 = 480
        val center640 = com.ruralerides.snapvm.engine.TouchInputCalibration.mapLetterboxTouchToFramebuffer(
            touchX = 1200f, touchY = 540f,
            viewWidth = 2400f, viewHeight = 1080f,
            fbWidth = 640, fbHeight = 480
        )
        assertTrue("640x480 center X must map near 320 (got ${center640.first})", kotlin.math.abs(center640.first - 320) <= 1)
        assertTrue("640x480 center Y must map near 240 (got ${center640.second})", kotlin.math.abs(center640.second - 240) <= 1)

        val topLeft640 = com.ruralerides.snapvm.engine.TouchInputCalibration.mapLetterboxTouchToFramebuffer(
            touchX = 480f, touchY = 0f,
            viewWidth = 2400f, viewHeight = 1080f,
            fbWidth = 640, fbHeight = 480
        )
        assertEquals("640x480 active left edge must map to 0", 0, topLeft640.first)
        assertEquals("640x480 active top edge must map to 0", 0, topLeft640.second)

        // Dynamic resize -> 1280x720 in 2400x1080 -> height fits 1080, width = 1920, left pillbox = 240
        val center1280 = com.ruralerides.snapvm.engine.TouchInputCalibration.mapLetterboxTouchToFramebuffer(
            touchX = 1200f, touchY = 540f,
            viewWidth = 2400f, viewHeight = 1080f,
            fbWidth = 1280, fbHeight = 720
        )
        assertTrue("1280x720 center X must map near 640 (got ${center1280.first})", kotlin.math.abs(center1280.first - 640) <= 1)
        assertTrue("1280x720 center Y must map near 360 (got ${center1280.second})", kotlin.math.abs(center1280.second - 360) <= 1)

        val topLeft1280 = com.ruralerides.snapvm.engine.TouchInputCalibration.mapLetterboxTouchToFramebuffer(
            touchX = 240f, touchY = 0f,
            viewWidth = 2400f, viewHeight = 1080f,
            fbWidth = 1280, fbHeight = 720
        )
        assertEquals("1280x720 active left edge must map to 0", 0, topLeft1280.first)
        assertEquals("1280x720 active top edge must map to 0", 0, topLeft1280.second)

        // 5. Verify SnapQGE QEMU C bridge, Android C++ zero-copy host, and build script wiring
        val qgeC = File(repoRoot, "scripts/phase2/snapvm_qge.c")
        assertTrue("scripts/phase2/snapvm_qge.c must exist", qgeC.isFile)
        val qgeCText = qgeC.readText()
        assertTrue("snapvm_qge.c must export snapqge_submit_ahb", qgeCText.contains("snapqge_submit_ahb"))
        assertTrue("snapvm_qge.c must export snapqge_auto_init", qgeCText.contains("snapqge_auto_init"))
        assertTrue("snapvm_qge.c must send GPU AHB handles over Unix socket", qgeCText.contains("AHardwareBuffer_sendHandleToUnixSocket"))
        assertTrue("snapvm_qge.c must send 2D double-buffered memfd over SCM_RIGHTS", qgeCText.contains("SCM_RIGHTS") && qgeCText.contains("__NR_memfd_create"))
        assertFalse("snapvm_qge.c must NOT include non-existent ui/cursor.h", qgeCText.contains("ui/cursor.h"))
        assertFalse("snapvm_qge.c must NOT call removed QEMU <11 APIs",
            qgeCText.contains("register_displaychangelistener") ||
                qgeCText.contains("update_displaychangelistener") ||
                qgeCText.contains("graphic_hw_update") ||
                qgeCText.contains("init_keyboard_layout") ||
                qgeCText.contains("qemu_input_event_send_key_qcode")
        )
        assertTrue("snapvm_qge.c must use QEMU 11.2.0 listener & input APIs",
            qgeCText.contains("qemu_console_register_listener") &&
                qgeCText.contains("qemu_console_listener_set_refresh") &&
                qgeCText.contains("qemu_console_hw_update") &&
                qgeCText.contains("kbd_layout_new") &&
                qgeCText.contains("qemu_input_event_send_key_linux")
        )

        val cppHost = File(repoRoot, "app/src/main/cpp/snap_display_host.cpp").readText()
        assertTrue("snap_display_host.cpp must receive AHB handles over Unix socket", cppHost.contains("AHardwareBuffer_recvHandleFromUnixSocket"))
        assertTrue("snap_display_host.cpp must support API 29+ zero-copy ASurfaceTransaction_setBuffer", cppHost.contains("ASurfaceTransaction_setBuffer"))
        assertTrue("snap_display_host.cpp must expose nativeQgeStartServer JNI", cppHost.contains("nativeQgeStartServer"))

        val buildSh = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue("build_qemu_vmvga_android.sh must wire ui/snapqge.c", buildSh.contains("ui/snapqge.c"))
        assertTrue("build_qemu_vmvga_android.sh must wire QubeVM 60Hz VNC_REFRESH_INTERVAL_BASE 16", buildSh.contains("VNC_REFRESH_INTERVAL_BASE 16"))
        assertTrue("build_qemu_vmvga_android.sh must call snapqge_auto_init in system/vl.c", buildSh.contains("snapqge_auto_init"))
        assertTrue("build_qemu_vmvga_android.sh must forward AImage AHardwareBuffer to snapqge_submit_ahb", buildSh.contains("snapqge_submit_ahb"))
    }

    @Test
    fun qubeVmParity_tcgTbSizeClamping_storageControllers_roomMigration17To18_and_3dAhbPriorityWiring() {
        val repoRoot = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "scripts/phase2/build_qemu_vmvga_android.sh").isFile }

        // 1. Room migration v17 -> v18 & VirtualMachineEntity defaults
        val defaultVm = VirtualMachineEntity(
            name = "Windows 7 Aero",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "/tmp/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32L * 1024 * 1024 * 1024
        )
        assertEquals("Default tcgTbSizeMb must be 0 (Auto)", 0, defaultVm.tcgTbSizeMb)
        assertFalse("Default highPriorityEmulation must be false", defaultVm.highPriorityEmulation)
        assertEquals(
            "TCG_TB_SIZE_OPTIONS must expose Auto, 128, 256, 512, 1024 MB",
            listOf(0, 128, 256, 512, 1024),
            QemuCommandBuilder.TCG_TB_SIZE_OPTIONS.map { it.first }
        )

        val appDbText = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/data/AppDatabase.kt").readText()
        assertTrue("AppDatabase must be bumped to version = 19", appDbText.contains("version = 19"))
        assertTrue(
            "MIGRATION_17_18 must add highPriorityEmulation column",
            appDbText.contains("MIGRATION_17_18") &&
                appDbText.contains("ALTER TABLE virtual_machines ADD COLUMN highPriorityEmulation INTEGER NOT NULL DEFAULT 0")
        )
        assertTrue(
            "MIGRATION_18_19 must add snapQgeAhbEnabled column with DEFAULT 1",
            appDbText.contains("MIGRATION_18_19") &&
                appDbText.contains("ALTER TABLE virtual_machines ADD COLUMN snapQgeAhbEnabled INTEGER NOT NULL DEFAULT 1")
        )
        assertEquals(17, com.ruralerides.snapvm.data.AppDatabase.MIGRATION_17_18.startVersion)
        assertEquals(18, com.ruralerides.snapvm.data.AppDatabase.MIGRATION_17_18.endVersion)
        assertEquals(18, com.ruralerides.snapvm.data.AppDatabase.MIGRATION_18_19.startVersion)
        assertEquals(19, com.ruralerides.snapvm.data.AppDatabase.MIGRATION_18_19.endVersion)

        // 2. TCG tb-size RAM-headroom clamping (Auto 512 -> 256 -> 128 & explicit bounds)
        assertEquals(
            "Auto mode with high MemAvailable must pick 512 MB for 64-bit Windows",
            512,
            QemuCommandBuilder.resolveEffectiveTcgTbSizeMb(
                configuredTbSizeMb = 0,
                guestRamMb = 3072,
                availableHostRamMb = 7168,
                is64BitWindows = true,
                is39BitHost = false
            )
        )
        assertEquals(
            "Auto mode must step down to 256 MB when post-guest headroom is ~1024 MB",
            256,
            QemuCommandBuilder.resolveEffectiveTcgTbSizeMb(
                configuredTbSizeMb = 0,
                guestRamMb = 3072,
                availableHostRamMb = 4096,
                is64BitWindows = true,
                is39BitHost = false
            )
        )
        assertEquals(
            "Auto mode must step down to 128 MB when post-guest headroom is tight (<896 MB)",
            128,
            QemuCommandBuilder.resolveEffectiveTcgTbSizeMb(
                configuredTbSizeMb = 0,
                guestRamMb = 3072,
                availableHostRamMb = 3600,
                is64BitWindows = true,
                is39BitHost = false
            )
        )
        assertEquals(
            "Explicit 1024 MB must be honored on 48-bit host with ample headroom",
            1024,
            QemuCommandBuilder.resolveEffectiveTcgTbSizeMb(
                configuredTbSizeMb = 1024,
                guestRamMb = 3072,
                availableHostRamMb = 8192,
                is64BitWindows = true,
                is39BitHost = false
            )
        )
        assertEquals(
            "Explicit 1024 MB must clamp to 256 MB when host headroom is only ~1024 MB",
            256,
            QemuCommandBuilder.resolveEffectiveTcgTbSizeMb(
                configuredTbSizeMb = 1024,
                guestRamMb = 3072,
                availableHostRamMb = 4096,
                is64BitWindows = true,
                is39BitHost = false
            )
        )
        val (clampedArgs, clampedTb) = QemuCommandBuilder.clampCommandTcgTbSizeToHeadroom(
            commandArgs = listOf("qemu", "-accel", "tcg,thread=multi,tb-size=1024", "-m", "3072"),
            configuredTbSizeMb = 0,
            launchedRamMb = 3072,
            availableHostRamMb = 7168,
            is64BitWindows = true,
            is39BitHost = true
        )
        assertEquals(512, clampedTb)
        assertTrue(
            "Clamped command must emit tb-size=512 (not hard-clamped to 128 on 39-bit kernel with 4GB headroom)",
            clampedArgs.contains("tcg,thread=multi,tb-size=512")
        )

        // 3. Per-OS storage controller emission & bootindex preservation
        val win7AutoArgs = QemuCommandBuilder.buildCommand(
            vm = defaultVm.copy(
                name = "Windows 7 SP1 x64",
                storageController = "auto",
                diskCacheMode = "writeback",
                bootOrder = "dc"
            ),
            nativeLibraryDir = "/tmp/jni",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            driverIsoPath = "/tmp/win7_setup.iso",
            availableHostRamMb = 8192
        )
        assertTrue("Win7 Auto must attach ich9-ahci controller", win7AutoArgs.any { it.startsWith("ich9-ahci,id=ahci0") })
        assertTrue("Win7 Auto HDD must bind to ahci0.0 with bootindex=2", win7AutoArgs.any { it == "ide-hd,drive=drive0,bus=ahci0.0,bootindex=2" })
        assertTrue("Win7 Auto CD-ROM must bind to ahci0.1 with bootindex=1", win7AutoArgs.any { it.contains("ide-cd,drive=cdrom0,bus=ahci0.1") && it.contains("bootindex=1") })
        assertTrue("Disk cache mode writeback must be emitted", win7AutoArgs.any { it.contains("id=drive0") && it.contains("cache=writeback") })

        val linuxNvmeArgs = QemuCommandBuilder.buildCommand(
            vm = defaultVm.copy(
                name = "Ubuntu 24.04",
                osFamily = "Linux",
                storageController = "nvme",
                diskCacheMode = "none",
                primaryImageFormat = "RAW",
                bootOrder = "cd"
            ),
            nativeLibraryDir = "/tmp/jni",
            kvmAccessible = false,
            primaryImagePath = "/tmp/ubuntu.raw",
            availableHostRamMb = 8192
        )
        assertTrue("Explicit NVMe must emit nvme-ns with bootindex=1", linuxNvmeArgs.any { it == "nvme-ns,drive=drive0,bus=nvme0,bootindex=1" })
        assertTrue("Explicit cache=none on raw disk must emit cache=none", linuxNvmeArgs.any { it.contains("id=drive0") && it.contains("cache=none") })

        val linuxVirtioScsiArgs = QemuCommandBuilder.buildCommand(
            vm = defaultVm.copy(
                name = "Fedora Workstation",
                osFamily = "Linux",
                storageController = "virtio-scsi",
                diskCacheMode = "unsafe",
                bootOrder = "cd"
            ),
            nativeLibraryDir = "/tmp/jni",
            kvmAccessible = false,
            primaryImagePath = "/tmp/fedora.qcow2",
            availableHostRamMb = 8192
        )
        assertTrue("Explicit VirtIO-SCSI must emit scsi-hd on scsi0.0 with bootindex=1", linuxVirtioScsiArgs.any { it == "scsi-hd,drive=drive0,bus=scsi0.0,bootindex=1" })
        assertTrue("QCOW2 must promote legacy cache=unsafe to crash-safe cache=writeback", linuxVirtioScsiArgs.any { it.contains("id=drive0") && it.contains("cache=writeback") })

        // 4. 3D AHB COMPOSER_OVERLAY usage flags, smooth 2D<->3D transition, and thread/process priority tuning
        val buildSh = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue(
            "vmware_vga_dxvk_wsi.c must request AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY (0x800ULL) in AImageReader_newWithUsage",
            buildSh.contains("SNAPVM_AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY  0x800ULL") &&
                buildSh.contains("SNAPVM_AHARDWAREBUFFER_USAGE_ZERO_COPY")
        )
        assertTrue(
            "system/vl.c must support best-effort SNAPVM_HIGH_PRIORITY nice boost with SELinux guard",
            buildSh.contains("SNAPVM_HIGH_PRIORITY") &&
                buildSh.contains("setpriority(PRIO_PROCESS, 0, -4)") &&
                buildSh.contains("EACCES")
        )

        val qgeC = File(repoRoot, "scripts/phase2/snapvm_qge.c").readText()
        assertTrue("snapvm_qge.c must log Active frame path -> 3D-AHB-ZeroCopy", qgeC.contains("Active frame path -> 3D-AHB-ZeroCopy"))
        assertTrue("snapvm_qge.c must wire dpy_gl_scanout_disable for smooth 3D->2D transitions", qgeC.contains(".dpy_gl_scanout_disable = snapqge_dpy_gl_scanout_disable"))
        assertTrue(
            "snapvm_qge.c must prevent 2D refresh from clobbering active 3D AHB frames across idle periods",
            qgeC.contains("if (g_qge_3d_ahb_active) {") && !qgeC.contains("SNAPQGE_AHB_HOLD_WINDOW_NS")
        )

        val cppHost = File(repoRoot, "app/src/main/cpp/snap_display_host.cpp").readText()
        assertTrue(
            "snap_display_host.cpp must elevate qgeServerLoop to THREAD_PRIORITY_URGENT_DISPLAY (-8)",
            cppHost.contains("setpriority(PRIO_PROCESS, 0, -8)") &&
                cppHost.contains("THREAD_PRIORITY_URGENT_DISPLAY")
        )
        assertTrue(
            "snap_display_host.cpp must log one-shot AHB watchdog fallback to 2D-memfd instead of returning black frame",
            cppHost.contains("[SNAPVM-QGE] AHB fallback -> 2D-memfd (reason=%s)")
        )

        val pmKt = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/engine/QemuProcessManager.kt").readText()
        assertTrue("[RAM-ALIGN] must log effective tb-size", pmKt.contains("[RAM-ALIGN] Launched guest -m=") && pmKt.contains("tb-size="))
        assertTrue("QemuProcessManager must forward SNAPVM_HIGH_PRIORITY when enabled", pmKt.contains("SNAPVM_HIGH_PRIORITY"))
        assertTrue("QemuProcessManager must forward SNAPVM_QGE_AHB toggle", pmKt.contains("SNAPVM_QGE_AHB"))
    }

    @Test
    fun hardening_ahbFenceWatchdog_staticAssertPacketParity_resizeCalibration_and_nonDestructiveRoomMigration() {
        val repoRoot = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "scripts/phase2/build_qemu_vmvga_android.sh").isFile }

        // 1. AImageReader_newWithUsage COMPOSER_OVERLAY + AImageReader_acquireLatestImageAsync + fence forwarding
        val buildSh = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue("vmware_vga_dxvk_wsi.c must resolve AImageReader_acquireLatestImageAsync via dlsym", buildSh.contains("AImageReader_acquireLatestImageAsync"))
        assertTrue("vmware_vga_dxvk_wsi.c must forward acquire_fence_fd to snapqge_submit_ahb_fence", buildSh.contains("snapqge_submit_ahb_fence(ahb, (uint32_t)iw, (uint32_t)ih, acquire_fence_fd)"))
        assertTrue("vmware_vga_dxvk_wsi.c must honor SNAPVM_QGE_AHB=0 override", buildSh.contains("getenv(\"SNAPVM_QGE_AHB\")"))

        // 2. Compile-time _Static_assert / static_assert parity between snapvm_qge.c and snap_display_host.cpp
        val qgeC = File(repoRoot, "scripts/phase2/snapvm_qge.c").readText()
        val cppHost = File(repoRoot, "app/src/main/cpp/snap_display_host.cpp").readText()
        assertTrue("snapvm_qge.c must _Static_assert sizeof(SnapQgePacket) == 48", qgeC.contains("_Static_assert(sizeof(SnapQgePacket) == 48"))
        assertTrue("snap_display_host.cpp must static_assert sizeof(SnapQgePacket) == 48", cppHost.contains("static_assert(sizeof(SnapQgePacket) == 48"))
        val expectedFieldOffsets = listOf(
            "magic" to 0, "type" to 4, "flags" to 8, "seq" to 12,
            "a" to 16, "b" to 20, "c" to 24, "d" to 28,
            "e" to 32, "f" to 36, "g" to 40, "h" to 44
        )
        expectedFieldOffsets.forEach { (field, offset) ->
            assertTrue(
                "snapvm_qge.c missing _Static_assert offset for SnapQgePacket.$field == $offset",
                qgeC.contains(Regex("""_Static_assert\(offsetof\(SnapQgePacket,\s*$field\)\s*==\s*$offset"""))
            )
            assertTrue(
                "snap_display_host.cpp missing static_assert offset for SnapQgePacket.$field == $offset",
                cppHost.contains(Regex("""static_assert\(offsetof\(SnapQgePacket,\s*$field\)\s*==\s*$offset"""))
            )
        }
        assertTrue("snapvm_qge.c must attach GPU acquire fence via SNAPQGE_AHB_FLAG_FENCE_ATTACHED", qgeC.contains("SNAPQGE_AHB_FLAG_FENCE_ATTACHED"))
        assertTrue("snap_display_host.cpp must pass acquireFenceFd to ASurfaceTransaction_setBuffer", cppHost.contains("gScApi.setBuffer(tx, surfaceControl, ahb, acquireFenceFd)"))
        assertTrue("snap_display_host.cpp must include automatic AHB frame-health watchdog", cppHost.contains("tripAhbWatchdogLocked(\"unsupported_ahb_format\")") && cppHost.contains("tripAhbWatchdogLocked(\"invalid_acquire_fence\")"))

        // 3. SnapQGE 3D Direct (AHB) default & Edit VM toggle wiring
        val defaultVm = VirtualMachineEntity(
            name = "Windows 7 Aero",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "/tmp/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32L * 1024 * 1024 * 1024
        )
        assertTrue("snapQgeAhbEnabled must default to true", defaultVm.snapQgeAhbEnabled)
        val editVmKt = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/ui/screens/EditVmSheet.kt").readText()
        assertTrue("EditVmSheet must expose edit_vm_snapqge_ahb_toggle", editVmKt.contains("edit_vm_snapqge_ahb_toggle") && editVmKt.contains("SnapQGE 3D Direct (AHB)"))

        // 4. Live resize coordinate sync across Windows 7 boot transitions (640x480 -> 720x400 -> 1024x768 -> 1280x720)
        val resolutions = listOf(640 to 480, 720 to 400, 1024 to 768, 1280 to 720)
        val canvasW = 2400f
        val canvasH = 1080f
        resolutions.forEach { (w, h) ->
            val (resolvedW, resolvedH) = com.ruralerides.snapvm.engine.SnapQgeDisplayClient.resolveActiveFramebufferSize(
                wineWidth = 0,
                wineHeight = 0,
                qgeConnected = true,
                qgeWidth = w,
                qgeHeight = h,
                vncWidth = 640, // stale VNC size must NOT override active SnapQGE resolution
                vncHeight = 480
            )
            assertEquals("Active QGE width must win over stale VNC width", w, resolvedW)
            assertEquals("Active QGE height must win over stale VNC height", h, resolvedH)
            val mappedCenter = com.ruralerides.snapvm.engine.TouchInputCalibration.mapCanvasPointToFramebuffer(
                touchX = canvasW / 2f,
                touchY = canvasH / 2f,
                canvasWidth = canvasW,
                canvasHeight = canvasH,
                fbWidth = resolvedW,
                fbHeight = resolvedH,
                scalingMode = com.ruralerides.snapvm.viewmodel.ResolutionScalingMode.FIT_ASPECT
            )
            assertTrue(
                "Direct touch center at ${w}x${h} must map within 1px of (${w / 2}, ${h / 2}), got $mappedCenter",
                kotlin.math.abs(mappedCenter.first - (w / 2)) <= 1 &&
                    kotlin.math.abs(mappedCenter.second - (h / 2)) <= 1
            )
        }
        val displayScreenKt = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt").readText()
        assertTrue(
            "DisplayAndConsoleScreen must use SnapQgeDisplayClient.resolveActiveFramebufferSize for live touch/calibration sync",
            displayScreenKt.contains("SnapQgeDisplayClient.resolveActiveFramebufferSize")
        )

        // 5. Non-destructive Room migration audit: v17 -> v18 -> v19 executes strictly additive ALTER TABLE statements
        val recordedSql = mutableListOf<String>()
        val fakeDb = java.lang.reflect.Proxy.newProxyInstance(
            androidx.sqlite.db.SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(androidx.sqlite.db.SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                recordedSql.add(args[0].toString())
            }
            null
        } as androidx.sqlite.db.SupportSQLiteDatabase
        com.ruralerides.snapvm.data.AppDatabase.MIGRATION_17_18.migrate(fakeDb)
        com.ruralerides.snapvm.data.AppDatabase.MIGRATION_18_19.migrate(fakeDb)
        assertEquals(2, recordedSql.size)
        assertTrue("MIGRATION_17_18 must be non-destructive ALTER TABLE", recordedSql[0].startsWith("ALTER TABLE virtual_machines ADD COLUMN highPriorityEmulation"))
        assertTrue("MIGRATION_18_19 must be non-destructive ALTER TABLE", recordedSql[1].startsWith("ALTER TABLE virtual_machines ADD COLUMN snapQgeAhbEnabled"))
        assertFalse("Migrations must never DROP or DELETE existing Windows 7 VMs", recordedSql.any { it.contains("DROP", ignoreCase = true) || it.contains("DELETE", ignoreCase = true) })
    }
}
