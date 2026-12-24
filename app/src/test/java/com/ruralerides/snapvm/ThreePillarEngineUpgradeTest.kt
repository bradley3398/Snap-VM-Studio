package com.ruralerides.snapvm

import com.ruralerides.snapvm.core.display.SnapNativeSurfaceBlitter
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.linux.AvfTier0LinuxBridge
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThreePillarEngineUpgradeTest {

    @Test
    fun `native surface blitter clamps dirty rects safely and falls back gracefully without NDK lib`() {
        val clipped = SnapNativeSurfaceBlitter.clampRect(x = -10, y = 20, w = 200, h = 150, maxW = 100, maxH = 120)
        assertNotNull(clipped)
        assertEquals(0, clipped!!.left)
        assertEquals(20, clipped.top)
        assertEquals(100, clipped.right)
        assertEquals(120, clipped.bottom)

        // Integer overflow safety
        val overflowed = SnapNativeSurfaceBlitter.clampRect(x = Int.MAX_VALUE - 5, y = 0, w = 100, h = 100, maxW = 1280, maxH = 720)
        assertNull(overflowed)
        assertNull(SnapNativeSurfaceBlitter.clampRect(x = 10, y = 10, w = 0, h = 50, maxW = 1280, maxH = 720))

        SnapNativeSurfaceBlitter(1280, 720).use { blitter ->
            assertFalse("JVM test environment should report non-native fallback cleanly", blitter.isNativeActive)
            assertEquals(SnapNativeSurfaceBlitter.BlitterBackend.JVM_HARDWARE_CANVAS, blitter.activeBackend())
            assertFalse(blitter.copyRect(0, 0, 10, 10, 100, 100))
        }
    }

    @Test
    fun `gpu driver manager plans Vortek Venus Zink VirGL accurately across all phone and tablet GPU families`() {
        val dir = Files.createTempDirectory("snap_gpu_passthrough_").toFile()
        try {
            val mgr = GpuDriverManager(dir)

            // 1. Adreno 830 (Galaxy S25+ class) -> Turnip + Venus ready
            val adrenoHw = GpuDriverManager.GpuHardwareInfo(
                deviceName = "Adreno (TM) 830",
                vendorId = 0x5143,
                vulkanApiVersion = "1.3.295",
                architecture = GpuDriverManager.GpuArchitecture.ADRENO_8XX.name,
                adrenoModelNumber = 830,
                isSamsungOneUi = true,
                probedViaNativeVulkan = true,
                vortekReady = true,
                venusReady = true
            )
            val adrenoPlan = mgr.buildHostVulkanPassthroughPlan(adrenoHw)
            assertEquals("turnip", adrenoPlan.activeBackendId)
            assertTrue(adrenoPlan.usesHostVulkanPassthrough && adrenoPlan.usesVenus3d)
            assertEquals("VULKAN_VENUS", adrenoPlan.recommendedQemuGpuMode)
            assertEquals("1", adrenoPlan.env["SNAPVM_DISABLE_SW_BCN_EMULATION"])

            // 2. ARM Mali / Immortalis with Venus extensions -> Host Vulkan Venus
            assertEquals(GpuDriverManager.GpuArchitecture.MALI, mgr.classifyGpuArchitecture("Immortalis-G720 MC12", "mali", 0x13B5).first)
            val maliVenusHw = GpuDriverManager.GpuHardwareInfo(
                deviceName = "Immortalis-G720 MC12",
                vendorId = 0x13B5,
                vulkanApiVersion = "1.3.277",
                architecture = GpuDriverManager.GpuArchitecture.MALI.name,
                vortekReady = true,
                venusReady = true
            )
            val maliPlan = mgr.buildHostVulkanPassthroughPlan(maliVenusHw)
            assertEquals("venus", maliPlan.activeBackendId)
            assertTrue(maliPlan.usesHostVulkanPassthrough && maliPlan.usesVenus3d)
            assertEquals("1", maliPlan.env["VORTEK_ENABLE_PASSTHROUGH"])

            // 3. ARM Mali older (Vortek only) -> Vortek Host Vulkan
            val maliVortekHw = maliVenusHw.copy(venusReady = false, vortekReady = true)
            val maliVortekPlan = mgr.buildHostVulkanPassthroughPlan(maliVortekHw)
            assertEquals("vortek", maliVortekPlan.activeBackendId)
            assertEquals("nofp16", maliVortekPlan.env["PAN_MESA_DEBUG"])

            // 4. Samsung Xclipse (RDNA) -> System Vulkan + Zink
            assertEquals(GpuDriverManager.GpuArchitecture.XCLIPSE, mgr.classifyGpuArchitecture("Samsung Xclipse 940", "s5e9945", 0x1002).first)
            val xclipseHw = GpuDriverManager.GpuHardwareInfo(
                deviceName = "Samsung Xclipse 940",
                vendorId = 0x1002,
                vulkanApiVersion = "1.3.260",
                architecture = GpuDriverManager.GpuArchitecture.XCLIPSE.name,
                vortekReady = true
            )
            val xclipsePlan = mgr.buildHostVulkanPassthroughPlan(xclipseHw)
            assertEquals("zink", xclipsePlan.activeBackendId)
            assertEquals("lazy", xclipsePlan.env["ZINK_DESCRIPTORS"])

            // 5. PowerVR budget tablet (onn. / MediaTek) without Venus/Vortek -> VirGL GLES sidecar
            assertEquals(GpuDriverManager.GpuArchitecture.POWERVR, mgr.classifyGpuArchitecture("PowerVR Rogue GE8320", "powervr", 0x1010).first)
            val pvrOldHw = GpuDriverManager.GpuHardwareInfo(
                deviceName = "PowerVR Rogue GE8320",
                vendorId = 0x1010,
                vulkanApiVersion = "1.0.82",
                architecture = GpuDriverManager.GpuArchitecture.POWERVR.name,
                vortekReady = false,
                venusReady = false
            )
            val pvrPlan = mgr.buildHostVulkanPassthroughPlan(pvrOldHw, virglBundled = true)
            assertEquals("virgl", pvrPlan.activeBackendId)
            assertTrue(pvrPlan.usesVirglFallback)
            assertEquals("VIRGL_OPENGL_ES", pvrPlan.recommendedQemuGpuMode)

            // 6. Maleoon, Intel/AMD, Tegra classification
            assertEquals(GpuDriverManager.GpuArchitecture.MALEOON, mgr.classifyGpuArchitecture("Maleoon 910", "", 0).first)
            assertEquals(GpuDriverManager.GpuArchitecture.INTEL_AMD, mgr.classifyGpuArchitecture("Intel(R) Arc Graphics", "", 0x8086).first)
            assertEquals(GpuDriverManager.GpuArchitecture.TEGRA, mgr.classifyGpuArchitecture("NVIDIA Tegra Orin", "", 0x10DE).first)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `AVF pKVM Tier-0 bridge chooses real kernel on Android 15-17, keeps browser sandbox enabled, and falls back cleanly to PRoot on Android 14`() {
        val dir = Files.createTempDirectory("snap_avf_tier0_").toFile()
        try {
            val gpuMgr = GpuDriverManager(dir)
            val venusPlan = gpuMgr.buildHostVulkanPassthroughPlan(
                GpuDriverManager.GpuHardwareInfo(
                    deviceName = "Adreno (TM) 830",
                    vendorId = 0x5143,
                    vulkanApiVersion = "1.3.295",
                    architecture = GpuDriverManager.GpuArchitecture.ADRENO_8XX.name,
                    vortekReady = true,
                    venusReady = true
                )
            )

            // Android 16 flagship with unlocked pKVM -> Tier 0, real kernel, full Firefox sandbox ON
            val tier0Decision = AvfTier0LinuxBridge.resolveExecutionDecision(
                input = AvfTier0LinuxBridge.Tier0CapabilityInput(
                    sdkInt = 36,
                    hasAvfFeature = true,
                    hasManageVmPermission = true,
                    canRunNonProtectedVm = true,
                    canRunProtectedVm = true,
                    apexCrosvmExists = true,
                    availableHostRamMb = 6000L
                ),
                requestedRamMb = 8192,
                gpuPlan = venusPlan
            )
            assertEquals(AvfTier0LinuxBridge.LinuxExecutionTier.AVF_PKVM_TIER0, tier0Decision.tier)
            assertTrue(tier0Decision.tier.eliminatesProotPtrace)
            assertTrue(tier0Decision.tier.supportsFullBrowserSandbox)
            assertEquals("0", tier0Decision.guestRuntimeEnv["MOZ_DISABLE_CONTENT_SANDBOX"])
            assertEquals("gfxstream", tier0Decision.gpuBackend)
            assertTrue(tier0Decision.gpuContextTypes.contains("venus"))
            assertTrue("Safe RAM cap must be <= 60% of 6000MB", tier0Decision.safeMemoryMb <= 3600)

            val cfgJson = AvfTier0LinuxBridge.buildFerrochromeLinuxConfigJson(
                vmName = "Ubuntu Tier0",
                rootfsDiskPath = "/data/ubuntu/disk.img",
                sharedFolderHostPath = "/data/SnapShared",
                decision = tier0Decision
            )
            val parsed = JSONObject(cfgJson)
            assertEquals("match_host", parsed.getString("cpu_topology"))
            assertEquals("gfxstream", parsed.getJSONObject("gpu").getString("backend"))
            assertTrue(parsed.getJSONObject("gpu").getBoolean("vulkan"))

            // Android 14 tablet without AVF/KVM -> honest PRoot Tier-1 fallback
            val tabletFallback = AvfTier0LinuxBridge.resolveExecutionDecision(
                input = AvfTier0LinuxBridge.Tier0CapabilityInput(
                    sdkInt = 34,
                    hasAvfFeature = false,
                    gunyahAccessible = false,
                    kvmAccessible = false,
                    availableHostRamMb = 4096L
                ),
                requestedRamMb = 2048
            )
            assertEquals(AvfTier0LinuxBridge.LinuxExecutionTier.PROOT_TIER1_FALLBACK, tabletFallback.tier)
            assertFalse(tabletFallback.tier.eliminatesProotPtrace)
            assertEquals("proot_android_sandbox", tabletFallback.guestRuntimeEnv["SNAPVM_BROWSER_SANDBOX_MODE"])
        } finally {
            dir.deleteRecursively()
        }
    }
}
