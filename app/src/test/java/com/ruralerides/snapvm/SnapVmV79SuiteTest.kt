package com.ruralerides.snapvm

import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.ruralerides.snapvm.engine.Qemu112CapabilityEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapResourceFocusEngine
import com.ruralerides.snapvm.engine.SnapVmWindowDecorator
import com.ruralerides.snapvm.engine.UniversalDeviceProfileEngine
import com.ruralerides.snapvm.engine.UniversalDeviceProfiler
import com.ruralerides.snapvm.engine.WineThemeRegistrySync
import com.ruralerides.snapvm.ui.components.SnapLegalNotices
import com.ruralerides.snapvm.ui.theme.OsVisualTheme
import com.ruralerides.snapvm.ui.theme.themeTokensFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SnapVmV79SuiteTest {

    @Test
    fun `UniversalDeviceProfileEngine tiers 3GB 6GB 12GB RAM accurately`() {
        val lite = UniversalDeviceProfileEngine.evaluate(
            supportedAbis = listOf("arm64-v8a"),
            apiLevel = 30,
            totalRamMb = 3072L,
            gpuRendererRaw = "Mali-G57 MC2",
            kgslReadable = false,
            systemVulkanAvailable = true
        )
        assertEquals(UniversalDeviceProfileEngine.DevicePerformanceTier.LITE, lite.tier)
        assertTrue("Lite QEMU cap must be <= 40% of 3072 MB", lite.recommendedQemuRamMb <= (3072 * 0.40).toInt())
        assertEquals(128, lite.recommendedTbSizeMb)
        assertEquals(2, lite.recommendedVcpus)
        assertEquals("LXQt", lite.tier.recommendedDesktop)
        assertTrue(lite.tier.singleEngineFocusEnforced)

        val standard = UniversalDeviceProfileEngine.evaluate(
            supportedAbis = listOf("arm64-v8a"),
            apiLevel = 34,
            totalRamMb = 6144L,
            gpuRendererRaw = "Adreno (TM) 730",
            kgslReadable = true
        )
        assertEquals(UniversalDeviceProfileEngine.DevicePerformanceTier.STANDARD, standard.tier)
        assertEquals(256, standard.recommendedTbSizeMb)
        assertEquals("XFCE4", standard.tier.recommendedDesktop)
        assertTrue(standard.recommendedVcpus in 2..4)

        val ultra = UniversalDeviceProfileEngine.evaluate(
            supportedAbis = listOf("arm64-v8a"),
            apiLevel = 36,
            totalRamMb = 12288L,
            gpuRendererRaw = "Adreno (TM) 830",
            kgslReadable = true,
            avfTier0Available = true
        )
        assertEquals(UniversalDeviceProfileEngine.DevicePerformanceTier.ULTRA, ultra.tier)
        assertEquals(512, ultra.recommendedTbSizeMb)
        assertTrue(ultra.avfTier0Available)
        assertTrue(ultra.tier.externalDisplayPresets.any { it.contains("3440×1440") })
        assertTrue(ultra.toDiagnosticLogLine().contains("[SNAPVM-DEVICE]"))
    }

    @Test
    fun `UniversalDeviceProfileEngine routes Adreno Mali Xclipse PowerVR and ABIs safely`() {
        val adrenoOk = UniversalDeviceProfileEngine.routeGpu("Adreno (TM) 830", kgslReadable = true)
        assertEquals(UniversalDeviceProfileEngine.UniversalGpuRoute.ADRENO_TURNIP_ZINK, adrenoOk.route)
        assertTrue(adrenoOk.route.usesTurnip)

        val adrenoBlocked = UniversalDeviceProfileEngine.routeGpu("Adreno (TM) 830", kgslReadable = false, virglSocketActive = false)
        assertEquals(UniversalDeviceProfileEngine.UniversalGpuRoute.LLVMPIPE_SOFTWARE, adrenoBlocked.route)

        val mali = UniversalDeviceProfileEngine.routeGpu("ARM Mali-G720 Immortalis", kgslReadable = false, systemVulkanAvailable = true)
        assertEquals(UniversalDeviceProfileEngine.UniversalGpuRoute.NATIVE_VULKAN, mali.route)
        assertFalse(mali.route.probesAdrenoKgsl)
        assertEquals("1", mali.environmentOverrides["SNAPVM_SKIP_KGSL_PROBE"])

        val xclipse = UniversalDeviceProfileEngine.routeGpu("Samsung Xclipse 940", kgslReadable = false, virglSocketActive = true)
        assertEquals(UniversalDeviceProfileEngine.UniversalGpuRoute.VIRGL_SOCKET, xclipse.route)
        assertFalse(xclipse.route.probesAdrenoKgsl)

        val powervr = UniversalDeviceProfileEngine.routeGpu("PowerVR Rogue GE8320", kgslReadable = false, systemVulkanAvailable = false)
        assertEquals(UniversalDeviceProfileEngine.UniversalGpuRoute.LLVMPIPE_SOFTWARE, powervr.route)
        assertFalse(powervr.route.probesAdrenoKgsl)

        assertEquals(UniversalDeviceProfileEngine.AbiRuntimeRoute.ARM64_V8A, UniversalDeviceProfileEngine.selectAbiRoute(listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals(UniversalDeviceProfileEngine.AbiRuntimeRoute.X86_64, UniversalDeviceProfileEngine.selectAbiRoute(listOf("x86_64", "x86")))
        val armv7 = UniversalDeviceProfileEngine.selectAbiRoute(listOf("armeabi-v7a"))
        assertEquals(UniversalDeviceProfileEngine.AbiRuntimeRoute.ARMEABI_V7A_LIMITED, armv7)
        assertFalse(armv7.isFull64BitSupported)
        assertTrue(armv7.summary.contains("32-bit"))
    }

    @Test
    fun `UniversalDeviceProfiler classifies Snapdragon 8 Elite 2+6 all-big CPU topology`() {
        val freqs = linkedMapOf(
            0 to 3_532_800L, 1 to 3_532_800L, 2 to 3_532_800L,
            3 to 3_532_800L, 4 to 3_532_800L, 5 to 3_532_800L,
            6 to 4_473_600L, 7 to 4_473_600L
        )
        val topo = UniversalDeviceProfiler.clusterCpuFrequencies(freqs)
        assertEquals(2, topo.primeCores.size)
        assertEquals(6, topo.performanceCores.size)
        assertEquals(0, topo.efficiencyCores.size)
        assertTrue(topo.summary().contains("Prime:2 Perf:6 Eff:0"))
    }

    @Test
    fun `SnapResourceFocusEngine handles API 26 to 36 capability guards and thermal mapping`() {
        val api26 = SnapResourceFocusEngine.evaluateCapabilities(Build.VERSION_CODES.O)
        assertTrue(api26.supportsSustainedPerformanceApi)
        assertFalse(api26.supportsThermalStatusApi)
        assertFalse(api26.supportsAdpfHintApi)
        assertFalse(api26.supportsGameStateApi)

        val api31 = SnapResourceFocusEngine.evaluateCapabilities(Build.VERSION_CODES.S)
        assertTrue(api31.supportsAdpfHintApi)
        assertTrue(api31.supportsThermalHeadroomApi)
        assertFalse(api31.supportsGameStateApi)

        val api33 = SnapResourceFocusEngine.evaluateCapabilities(Build.VERSION_CODES.TIRAMISU)
        assertTrue(api33.supportsGameStateApi)

        val api36 = SnapResourceFocusEngine.evaluateCapabilities(36)
        assertTrue(api36.supportsAdpfHintApi && api36.supportsGameStateApi)

        assertEquals(SnapResourceFocusEngine.ThermalLevel.NORMAL, SnapResourceFocusEngine.mapThermalStatus(PowerManager.THERMAL_STATUS_NONE))
        assertEquals(SnapResourceFocusEngine.ThermalLevel.SEVERE, SnapResourceFocusEngine.mapThermalStatus(PowerManager.THERMAL_STATUS_SEVERE))
        assertTrue(SnapResourceFocusEngine.ThermalLevel.CRITICAL.shouldReduceEffects)

        val checklist = SnapResourceFocusEngine.getBackgroundFocusChecklist()
        assertEquals(3, checklist.size)
        assertTrue(checklist.any { it.settingsAction == Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS })
        assertTrue(checklist.any { it.settingsAction == Settings.ACTION_APPLICATION_DETAILS_SETTINGS })
        assertTrue(checklist.any { it.settingsAction == Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS })
        assertTrue(SnapResourceFocusEngine.ADVANCED_ADB_SHIZUKU_GUIDE.contains("max_phantom_processes"))
    }

    @Test
    fun `Qemu112CapabilityEngine parses versions probes flags and handles 32-bit EDK2 drop`() {
        val v112 = Qemu112CapabilityEngine.parseVersionOutput("QEMU emulator version 11.2.0 (snapvm-android)")
        assertNotNull(v112)
        assertEquals("11.2.0", v112!!.formatted)
        assertTrue(v112.isAtLeast11_2)
        assertTrue(v112.dropped32BitEdk2)
        assertNull(Qemu112CapabilityEngine.parseVersionOutput("no version here"))

        val fullProbe = Qemu112CapabilityEngine.buildProbeSnapshot(
            versionOutput = "QEMU emulator version 11.2.0",
            accelHelpOutput = "Accelerators supported in QEMU binary:\ntcg\nkvm",
            audiodevHelpOutput = "Available audio backends:\nnone\npa\nwav",
            deviceHelpOutput = "name \"virtio-sound-pci\", bus PCI\nname \"virtio-9p-pci\", bus PCI\nname \"usb-redir\", bus USB",
            supportsZstdCompression = true
        )
        assertTrue(fullProbe.supportsPulseAudio)
        assertTrue(fullProbe.supportsVirtioSound)
        assertTrue(fullProbe.supportsVirtio9p)
        assertTrue(fullProbe.supportsUsbRedir)
        val fullFlags = Qemu112CapabilityEngine.buildSafeOptimizationFlags(fullProbe, enableUsbRedir = true)
        assertTrue(fullFlags.contains("fua=on"))
        assertTrue(fullFlags.contains("pa,id=snap_audio,out.latency=60000"))
        assertTrue(fullFlags.contains("virtio-sound-pci,audiodev=snap_audio"))

        val trimmedProbe = Qemu112CapabilityEngine.buildProbeSnapshot(
            versionOutput = "QEMU emulator version 9.2.1",
            accelHelpOutput = "tcg",
            audiodevHelpOutput = "none",
            deviceHelpOutput = "name \"virtio-gpu-pci\""
        )
        val safeFlags = Qemu112CapabilityEngine.buildSafeOptimizationFlags(trimmedProbe, enableUsbRedir = true)
        assertFalse(safeFlags.contains("fua=on"))
        assertFalse(safeFlags.any { it.contains("virtio-sound") })
        assertFalse(safeFlags.any { it.contains("usb-redir") })

        assertEquals("seabios_legacy", Qemu112CapabilityEngine.resolveFirmwareRecommendation("i386", fullProbe))
        assertEquals("snapuefi_aa64", Qemu112CapabilityEngine.resolveFirmwareRecommendation("aarch64", fullProbe))
        assertEquals("snapuefi_x64", Qemu112CapabilityEngine.resolveFirmwareRecommendation("x86_64", fullProbe))
    }

    @Test
    fun `authentic Microsoft themes GTK3 menu spacing and GPU env summary are truthful`() {
        val cssWin10 = SnapOsThemeAndBrandingEngine.buildObsidianGtkCss(
            SnapOsThemeAndBrandingEngine.SnapOsThemeId.WINDOWS_10_FLUENT
        )
        val cssWin11 = SnapOsThemeAndBrandingEngine.buildObsidianGtkCss(
            SnapOsThemeAndBrandingEngine.SnapOsThemeId.WINDOWS_11_MICA
        )
        assertTrue(cssWin10.contains("menubar > menuitem"))
        assertTrue(cssWin10.contains("padding: 4px 10px"))
        assertTrue(cssWin10.contains("#0078D7"))
        assertTrue(cssWin11.contains("#60CDFF"))
        assertTrue(cssWin10 != cssWin11)

        val win10Tokens = themeTokensFor(OsVisualTheme.WINDOWS_10_FLUENT)
        assertEquals(2, win10Tokens.cardTopCornerRadius.value.toInt())

        val win95Reg = WineThemeRegistrySync.resolveHighContrastPalette(SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC)
        assertEquals("0 128 128", win95Reg.desktopBackground)

        val tmpRoot = Files.createTempDirectory("snapvm_gpu_sum").toFile()
        try {
            val swSummary = SnapLinuxContainerEngine.summarizeGuestGpuEnv(
                env = mapOf("GALLIUM_DRIVER" to "llvmpipe", "LIBGL_ALWAYS_SOFTWARE" to "1"),
                distroRoot = tmpRoot,
                isAdrenoGpu = true
            )
            assertTrue(swSummary.contains("[SNAPVM-GPU]"))
            assertTrue(swSummary.contains("SW-LLVMPIPE"))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun `v79 version metadata and GPLv2 non-affiliation legal notices are present`() {
        assertEquals(79, BuildConfig.VERSION_CODE)
        assertEquals("79.0.0", BuildConfig.VERSION_NAME)
        assertTrue(SnapLegalNotices.GPLV2_SOURCE_OFFER.contains("GPL-2.0"))
        assertTrue(SnapLegalNotices.TRADEMARK_NON_AFFILIATION_CLAUSE.contains("NOT affiliated"))
        assertTrue(SnapLegalNotices.UPSTREAM_LEDGER.any { it.project.contains("QEMU 11.2.0") })
        assertTrue(SnapLegalNotices.USER_RESPONSIBILITY_DISCLAIMER.contains("AS IS"))

        // Resolve repo root from module working directory (`app/`) or root
        val candidates = listOf(File(".."), File("."))
        val repoRoot = candidates.firstOrNull { File(it, "settings.gradle.kts").isFile }
        if (repoRoot != null) {
            assertTrue("THIRD_PARTY_NOTICES.md missing", File(repoRoot, "THIRD_PARTY_NOTICES.md").isFile)
            assertTrue("DISCLAIMER.md missing", File(repoRoot, "DISCLAIMER.md").isFile)
            assertTrue("GPLv2_SOURCE_OFFER.md missing", File(repoRoot, "GPLv2_SOURCE_OFFER.md").isFile)
            assertTrue("QEMU 11.2.0 workflow missing", File(repoRoot, ".github/workflows/build-qemu-11-2-android.yml").isFile)
            assertTrue("QEMU 11.2.0 patches missing", File(repoRoot, "qemu-patches/11.2.0/0001-android-16kb-page-align.patch").isFile)
        }
    }
}
