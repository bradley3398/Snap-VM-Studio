package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.AdrenoToolsDriverManager
import com.ruralerides.snapvm.engine.AvfVirtualMachineRunner
import com.ruralerides.snapvm.engine.QemuCapabilities
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuDiskCreator
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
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
        assertTrue(wfText.contains("v11.1.1"))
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
}
