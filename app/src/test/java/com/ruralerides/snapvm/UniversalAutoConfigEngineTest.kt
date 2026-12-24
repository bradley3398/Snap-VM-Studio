package com.ruralerides.snapvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.DebugBundleExporter
import com.ruralerides.snapvm.engine.DeviceHardwareProfile
import com.ruralerides.snapvm.engine.HostCpuFeatureFlags
import com.ruralerides.snapvm.engine.HostCpuTopologyClass
import com.ruralerides.snapvm.engine.HostGpuFamily
import com.ruralerides.snapvm.engine.HostRamTier
import com.ruralerides.snapvm.engine.HostVirtualizationTier
import com.ruralerides.snapvm.engine.NativeBinaryAuditor
import com.ruralerides.snapvm.engine.RuntimeManifestRepository
import com.ruralerides.snapvm.engine.SnapVmArchiveManager
import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner
import com.ruralerides.snapvm.engine.UniversalAutoConfigEngine
import com.ruralerides.snapvm.engine.VmBootWatchdog
import com.ruralerides.snapvm.engine.VmExecutionBackendRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UniversalAutoConfigEngineTest {

    // 1. Galaxy S25+ (Snapdragon 8 Elite / Adreno 830 / 12 GB RAM / All-Big 2+6 Oryon)
    private fun profileGalaxyS25PlusSnapdragon8Elite(): DeviceHardwareProfile {
        return DeviceHardwareProfile(
            deviceModel = "SM-S936U",
            socModel = "SM8750 Snapdragon 8 Elite",
            primaryAbi = "arm64-v8a",
            supportedAbis = listOf("arm64-v8a"),
            coreCount = 8,
            bigCoreIndices = listOf(0, 1, 2, 3, 4, 5, 6, 7),
            littleCoreIndices = emptyList(),
            clusterMaxFreqKhz = listOf(3530000L, 4320000L),
            cpuTopology = HostCpuTopologyClass.ALL_BIG,
            cpuFeatures = HostCpuFeatureFlags(
                hasAsimd = true,
                hasAtomicsLse = true,
                hasPac = true,
                hasSsbs = true,
                hasSve = false
            ),
            glRenderer = "Adreno (TM) 830",
            glVendor = "Qualcomm",
            gpuFamily = HostGpuFamily.ADRENO_8XX,
            vulkanApiVersion = "1.3.280",
            supportsAhbExternalMemory = true,
            supportsNativeBcnCompression = true,
            totalRamMb = 12288,
            availableRamMb = 7800,
            ramTier = HostRamTier.FLAGSHIP_12GB,
            virtualizationTier = HostVirtualizationTier.TIER_4_USERSPACE_QEMU_TCG_ONLY,
            supportedRefreshRatesHz = listOf(60, 120),
            supportsLtpoVariableRefresh = true,
            nativeAudioSampleRateHz = 48000,
            nativeAudioFramesPerBurst = 192,
            supportsLowLatencyAAudioMmap = true
        )
    }

    // 2. Google Pixel 9/10 (Tensor G4 / Mali-G715 / 12 GB RAM / Tier 3 Protected Microdroid EL2)
    private fun profileGooglePixelTensorG4(): DeviceHardwareProfile {
        return DeviceHardwareProfile(
            deviceModel = "Pixel 9 Pro",
            socModel = "Google Tensor G4",
            primaryAbi = "arm64-v8a",
            supportedAbis = listOf("arm64-v8a"),
            coreCount = 8,
            bigCoreIndices = listOf(4, 5, 6, 7),
            littleCoreIndices = listOf(0, 1, 2, 3),
            clusterMaxFreqKhz = listOf(1950000L, 3100000L),
            cpuTopology = HostCpuTopologyClass.BIG_LITTLE,
            cpuFeatures = HostCpuFeatureFlags(
                hasAsimd = true,
                hasAtomicsLse = true,
                hasPac = true,
                hasSsbs = true,
                hasSve = true
            ),
            glRenderer = "Mali-G715 Immortalis",
            glVendor = "ARM",
            gpuFamily = HostGpuFamily.ARM_MALI_IMMORTALIS,
            vulkanApiVersion = "1.3.270",
            supportsAhbExternalMemory = true,
            supportsNativeBcnCompression = false,
            totalRamMb = 12288,
            availableRamMb = 7200,
            ramTier = HostRamTier.FLAGSHIP_12GB,
            virtualizationTier = HostVirtualizationTier.TIER_3_PROTECTED_AVF_ONLY,
            supportedRefreshRatesHz = listOf(60, 120),
            supportsLtpoVariableRefresh = true,
            nativeAudioSampleRateHz = 48000,
            nativeAudioFramesPerBurst = 192,
            supportsLowLatencyAAudioMmap = true
        )
    }

    // 3. MediaTek Dimensity 9300/9400 (All-Big / Immortalis-G720 / 16 GB RAM)
    private fun profileDimensity9400AllBig(): DeviceHardwareProfile {
        return DeviceHardwareProfile(
            deviceModel = "Vivo X200 Pro",
            socModel = "MediaTek Dimensity 9400 (MT6991)",
            primaryAbi = "arm64-v8a",
            supportedAbis = listOf("arm64-v8a"),
            coreCount = 8,
            bigCoreIndices = listOf(0, 1, 2, 3, 4, 5, 6, 7),
            littleCoreIndices = emptyList(),
            clusterMaxFreqKhz = listOf(2400000L, 3620000L),
            cpuTopology = HostCpuTopologyClass.ALL_BIG,
            cpuFeatures = HostCpuFeatureFlags(
                hasAsimd = true,
                hasAtomicsLse = true,
                hasPac = true,
                hasSsbs = true,
                hasSve = true
            ),
            glRenderer = "Immortalis-G720",
            glVendor = "ARM",
            gpuFamily = HostGpuFamily.ARM_MALI_IMMORTALIS,
            vulkanApiVersion = "1.3.280",
            supportsAhbExternalMemory = true,
            supportsNativeBcnCompression = false,
            totalRamMb = 16384,
            availableRamMb = 11000,
            ramTier = HostRamTier.ULTRA_16GB_PLUS,
            virtualizationTier = HostVirtualizationTier.TIER_4_USERSPACE_QEMU_TCG_ONLY,
            supportedRefreshRatesHz = listOf(60, 120),
            supportsLtpoVariableRefresh = true,
            nativeAudioSampleRateHz = 48000,
            nativeAudioFramesPerBurst = 192,
            supportsLowLatencyAAudioMmap = true
        )
    }

    // 4. Samsung Exynos 2400 (Xclipse 940 RDNA / 8 GB RAM / big.LITTLE)
    private fun profileExynos2400Xclipse940(): DeviceHardwareProfile {
        return DeviceHardwareProfile(
            deviceModel = "SM-S921B",
            socModel = "Samsung Exynos 2400 (s5e9945)",
            primaryAbi = "arm64-v8a",
            supportedAbis = listOf("arm64-v8a"),
            coreCount = 10,
            bigCoreIndices = listOf(4, 5, 6, 7, 8, 9),
            littleCoreIndices = listOf(0, 1, 2, 3),
            clusterMaxFreqKhz = listOf(1950000L, 3200000L),
            cpuTopology = HostCpuTopologyClass.BIG_LITTLE,
            cpuFeatures = HostCpuFeatureFlags(
                hasAsimd = true,
                hasAtomicsLse = true,
                hasPac = true,
                hasSsbs = true,
                hasSve = false
            ),
            glRenderer = "Samsung Xclipse 940",
            glVendor = "Samsung",
            gpuFamily = HostGpuFamily.SAMSUNG_XCLIPSE_RDNA,
            vulkanApiVersion = "1.3.275",
            supportsAhbExternalMemory = true,
            supportsNativeBcnCompression = true,
            totalRamMb = 8192,
            availableRamMb = 4400,
            ramTier = HostRamTier.MID_8GB,
            virtualizationTier = HostVirtualizationTier.TIER_4_USERSPACE_QEMU_TCG_ONLY,
            supportedRefreshRatesHz = listOf(60, 120),
            supportsLtpoVariableRefresh = true,
            nativeAudioSampleRateHz = 48000,
            nativeAudioFramesPerBurst = 192,
            supportsLowLatencyAAudioMmap = true
        )
    }

    // 5. Budget Snapdragon 680 (Adreno 610 / 4 GB RAM / Budget Entry)
    private fun profileBudgetSnapdragon680(): DeviceHardwareProfile {
        return DeviceHardwareProfile(
            deviceModel = "SM-A057F",
            socModel = "Snapdragon 680 SM6225",
            primaryAbi = "arm64-v8a",
            supportedAbis = listOf("arm64-v8a"),
            coreCount = 8,
            bigCoreIndices = listOf(4, 5, 6, 7),
            littleCoreIndices = listOf(0, 1, 2, 3),
            clusterMaxFreqKhz = listOf(1900000L, 2400000L),
            cpuTopology = HostCpuTopologyClass.BUDGET_ENTRY,
            cpuFeatures = HostCpuFeatureFlags(
                hasAsimd = true,
                hasAtomicsLse = false,
                hasPac = false,
                hasSsbs = false,
                hasSve = false
            ),
            glRenderer = "Adreno (TM) 610",
            glVendor = "Qualcomm",
            gpuFamily = HostGpuFamily.ADRENO_6XX,
            vulkanApiVersion = "1.1.128",
            supportsAhbExternalMemory = false,
            supportsNativeBcnCompression = false,
            totalRamMb = 4096,
            availableRamMb = 1800,
            ramTier = HostRamTier.LOW_4_6GB,
            virtualizationTier = HostVirtualizationTier.TIER_4_USERSPACE_QEMU_TCG_ONLY,
            supportedRefreshRatesHz = listOf(60),
            supportsLtpoVariableRefresh = false,
            nativeAudioSampleRateHz = 48000,
            nativeAudioFramesPerBurst = 240,
            supportsLowLatencyAAudioMmap = false
        )
    }

    @Test
    fun verifyOptimalAutoConfigAcrossAll5HardwareProfiles() {
        val s25 = UniversalAutoConfigEngine.computeOptimalConfig(profileGalaxyS25PlusSnapdragon8Elite())
        assertEquals(6, s25.recommendedVCpuCount)
        assertEquals(6144, s25.recommendedGuestRamMb)
        assertTrue(s25.forceTuDebugSysmem)
        assertTrue(s25.enableQcow232MbL2Cache)
        assertEquals("QUALCOMM_SGSR", s25.recommendedUpscalerShader)

        val pixel = UniversalAutoConfigEngine.computeOptimalConfig(profileGooglePixelTensorG4())
        assertFalse(pixel.forceTuDebugSysmem)
        assertEquals("AMD_FSR_1_0", pixel.recommendedUpscalerShader)
        assertTrue(pixel.offerProtectedMicrodroidEl2)

        val dimensity = UniversalAutoConfigEngine.computeOptimalConfig(profileDimensity9400AllBig())
        assertEquals(6, dimensity.recommendedVCpuCount)
        assertEquals(8192, dimensity.recommendedGuestRamMb)
        assertTrue(dimensity.enableQcow232MbL2Cache)

        val exynos = UniversalAutoConfigEngine.computeOptimalConfig(profileExynos2400Xclipse940())
        assertEquals(4096, exynos.recommendedGuestRamMb)
        assertEquals("AMD_FSR_1_0", exynos.recommendedUpscalerShader)

        val budget = UniversalAutoConfigEngine.computeOptimalConfig(profileBudgetSnapdragon680())
        assertEquals(4, budget.recommendedVCpuCount)
        assertEquals(2048, budget.recommendedGuestRamMb)
        assertEquals("SCALE_540P", budget.recommendedRenderResolutionScale)
        assertEquals("SAFE_DEFAULT", budget.recommendedBox64DynarecPreset)
        assertTrue(budget.enableLauncherLowRamMode)
    }

    @Test
    fun verifyWineSoftwareVsGamingProfilesAcrossAll5HardwareTiers() {
        val allProfiles = listOf(
            profileGalaxyS25PlusSnapdragon8Elite(),
            profileGooglePixelTensorG4(),
            profileDimensity9400AllBig(),
            profileExynos2400Xclipse940(),
            profileBudgetSnapdragon680()
        )

        for (profile in allProfiles) {
            val softwareConfig = UniversalAutoConfigEngine.computeWineEnvironmentConfig(
                profile = profile,
                environmentType = SnapVmUserspaceContainerTuner.WineEnvironmentType.SOFTWARE
            )
            val gamingConfig = UniversalAutoConfigEngine.computeWineEnvironmentConfig(
                profile = profile,
                environmentType = SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING
            )

            // 1. Software & Productivity invariants
            assertEquals(SnapVmUserspaceContainerTuner.WineEnvironmentType.SOFTWARE, softwareConfig.environmentType)
            assertEquals("SAFE_DEFAULT", softwareConfig.box64DynarecPreset)
            assertEquals("ENABLED_SAFE", softwareConfig.fexTsoMode)
            assertEquals("OFF", softwareConfig.displayUpscalerMode)
            assertEquals("NATIVE", softwareConfig.guestRenderResolutionScale)
            assertTrue(softwareConfig.wine1123WaylandWin32uSwapchain)
            assertFalse(softwareConfig.aaudioMmapExclusive)
            assertTrue(softwareConfig.hostToGuestClipboardSyncEnabled)
            assertFalse(softwareConfig.gameStateUninterruptibleMode)
            assertFalse(softwareConfig.hardwareMouseCaptureEnabled)
            assertFalse(softwareConfig.vkd3dNonBlockingFencePolling)

            // 2. Gaming & 3D invariants
            assertEquals(SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING, gamingConfig.environmentType)
            assertEquals("AUTO_UNALIGNED", gamingConfig.fexTsoMode)
            assertNotEquals("OFF", gamingConfig.displayUpscalerMode)
            assertNotEquals("NATIVE", gamingConfig.guestRenderResolutionScale)
            assertEquals("DXVK_GPLASYNC", gamingConfig.dxvkPresetMode)
            assertTrue(gamingConfig.gameStateUninterruptibleMode)
            assertTrue(gamingConfig.hardwareMouseCaptureEnabled)
            assertTrue(gamingConfig.ntsyncAndroidEnabled)

            // Verify budget 4-6GB tier uses 540p while 8GB+ uses 720p in GAMING mode
            if (profile.ramTier == HostRamTier.LOW_4_6GB) {
                assertEquals("SCALE_540P", gamingConfig.guestRenderResolutionScale)
            } else {
                assertEquals("SCALE_720P", gamingConfig.guestRenderResolutionScale)
            }
        }
    }

    @Test
    fun verifyThinPrefixContainerIsolationForSoftwareAndGaming() {
        val context: Context = ApplicationProvider.getApplicationContext()

        val softwarePrefix = SnapVmUserspaceContainerTuner.provisionIsolatedWineEnvironmentPrefix(
            filesDir = context.filesDir,
            environmentType = SnapVmUserspaceContainerTuner.WineEnvironmentType.SOFTWARE,
            containerId = "office_suite"
        )
        val gamingPrefix = SnapVmUserspaceContainerTuner.provisionIsolatedWineEnvironmentPrefix(
            filesDir = context.filesDir,
            environmentType = SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING,
            containerId = "dx12_title"
        )

        // Both share the same read-only base runtime directory (`proton11_shared_base`)
        assertEquals(
            softwarePrefix.sharedBaseDir.absolutePath,
            gamingPrefix.sharedBaseDir.absolutePath
        )
        assertTrue(softwarePrefix.sharedBaseDir.exists())

        // But have strictly isolated prefix directories
        assertNotEquals(
            softwarePrefix.prefixDir.absolutePath,
            gamingPrefix.prefixDir.absolutePath
        )
        assertTrue(softwarePrefix.prefixDir.absolutePath.contains("software_prefixes"))
        assertTrue(gamingPrefix.prefixDir.absolutePath.contains("gaming_prefixes"))

        // Software prefix mounts C:\SnapVM_Software and desktop shell tools
        assertNotNull(softwarePrefix.mountedSoftwareDir)
        assertTrue(softwarePrefix.mountedSoftwareDir!!.exists())

        // Gaming prefix has dxvk.conf
        assertTrue(File(gamingPrefix.prefixDir, "dxvk.conf").exists())
    }

    @Test
    fun verifyPass11HardeningModules() {
        val context: Context = ApplicationProvider.getApplicationContext()

        // 1. NativeBinaryAuditor
        val auditReport = NativeBinaryAuditor.auditAllComponents(context, forceRefresh = true)
        assertEquals(NativeBinaryAuditor.ComponentId.entries.size, auditReport.totalCount)
        assertNotNull(auditReport.getUiBadgeOrNull(NativeBinaryAuditor.ComponentId.PASST_NETWORK))

        // 2. VmBootWatchdog
        val vm = VirtualMachineEntity(
            id = 42,
            name = "Test Win11",
            osFamily = "WINDOWS",
            architecture = "aarch64",
            cpuCores = 6,
            ramLimitMb = 4096,
            primaryImageUri = "",
            primaryImageName = "win11.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 0L,
            vgaCard = "virtio-gpu-gl-pci",
            box64DynarecPreset = "EXTREME",
            fexSmcChecksMode = "OFF_FAST",
            qcow2L2Cache32Mb = true,
            l2CacheSizeMb = 32
        )
        val crash1 = VmBootWatchdog.recordSessionExit(context, vm, uptimeMs = 5_000L, exitCode = 139)
        assertFalse(crash1.shouldOfferSafeModePrompt)
        val crash2 = VmBootWatchdog.recordSessionExit(context, vm, uptimeMs = 8_000L, exitCode = 1)
        assertTrue(crash2.shouldOfferSafeModePrompt)

        val safeVm = VmBootWatchdog.buildSafeModeRecoveredVm(vm)
        assertEquals("virtio-gpu-pci", safeVm.vgaCard)
        assertEquals("SAFE_DEFAULT", safeVm.box64DynarecPreset)
        assertEquals("ENABLED_SAFE", safeVm.fexSmcChecksMode)
        assertFalse(safeVm.qcow2L2Cache32Mb)
        assertEquals(16, safeVm.l2CacheSizeMb)

        // 3. DebugBundleExporter sanitization
        val sanitized = DebugBundleExporter.sanitizeDiagnosticString(
            "-drive file=/storage/emulated/0/Download/PersonalDocs/win11.qcow2,password=MySecret123"
        )
        assertFalse(sanitized.contains("PersonalDocs"))
        assertFalse(sanitized.contains("MySecret123"))
        assertTrue(sanitized.contains("<REDACTED>"))

        // 4. SnapVmArchiveManager export/import round-trip
        val archiveFile = File(context.cacheDir, "test_backup.snapvm")
        SnapVmArchiveManager.exportSnapVmArchive(vm.copy(wineEnvironmentType = "GAMING"), archiveFile)
        val imported = SnapVmArchiveManager.importSnapVmArchive(archiveFile)
        assertEquals(SnapVmArchiveManager.CURRENT_SCHEMA_VERSION, imported.schemaVersion)
        assertEquals("GAMING", imported.restoredVm.wineEnvironmentType)

        // 5. RuntimeManifestRepository SHA-256 verification & rollback
        val packFile = File(context.cacheDir, "dummy_turnip.bin").apply { writeText("turnip_v26_binary_payload") }
        val validSha = RuntimeManifestRepository.computeSha256Hex(packFile)
        val stageRes = RuntimeManifestRepository.verifyAndStageRuntimePack(
            packFile = packFile,
            expectedSha256Hex = validSha,
            installRootDir = File(context.cacheDir, "runtime_packs"),
            packId = "turnip_adreno830",
            version = "26.0.0-r8"
        )
        assertTrue(stageRes.isSuccess)

        // 6. VmExecutionBackendRouter
        val wineVm = vm.copy(engineType = "PROTON_11_BIONIC_ARM64EC", wineEnvironmentType = "SOFTWARE")
        val selectedBackend = VmExecutionBackendRouter.resolveBestBackend(
            profileGalaxyS25PlusSnapdragon8Elite(),
            wineVm
        )
        assertEquals("NATIVE_BIONIC_WINE_CONTAINER", selectedBackend.backendId)
    }
}
