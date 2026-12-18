package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.AppBrandConfig
import com.ruralerides.snapvm.engine.BootLoopSafeModeGuard
import com.ruralerides.snapvm.engine.ProtonRuntimeAuditor
import com.ruralerides.snapvm.engine.QemuOsIsoCatalog
import com.ruralerides.snapvm.engine.SnapAiLocalEngine
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import com.ruralerides.snapvm.engine.SnapCaptureAndMacrosEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapPerfPowerEngine
import com.ruralerides.snapvm.engine.SnapShellEngine
import com.ruralerides.snapvm.engine.SnapStorageManager
import com.ruralerides.snapvm.engine.SnapStoreAndAppHubEngine
import com.ruralerides.snapvm.engine.SnapSyncAndSnapboxEngine
import com.ruralerides.snapvm.engine.UniversalDeviceProfiler
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineV2SharpnessAndStorageEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * Comprehensive unit test suite verifying all 13 sections of SnapVM Studio v2.0
 * plus the Android 14 ARM64EC `libc++.so` / `liblog.so` linker fix and
 * `WINE-DISPLAY-CONFIG-DIAG` `CurrentControlSet` UTF-16LE symlink sync fix.
 */
class SnapOsV2ApexTest {

    @Test
    fun `universal HAL clusters CPU cores dynamically and routes non-Adreno GPUs safely`() {
        val topo = UniversalDeviceProfiler.clusterCpuFrequencies(
            mapOf(
                0 to 1_800_000L,
                1 to 1_800_000L,
                2 to 2_600_000L,
                3 to 2_600_000L,
                4 to 3_300_000L
            )
        )
        assertEquals(listOf(0, 1), topo.efficiencyCores)
        assertEquals(listOf(2, 3), topo.performanceCores)
        assertEquals(listOf(4), topo.primeCores)
        assertEquals("2,3,4", topo.performanceAndPrimeMask)

        val maliFamily = UniversalDeviceProfiler.classifyGpuVendorFamily("ARM", "Mali-G715 Immortalis")
        assertFalse(maliFamily.supportsTurnip)
        assertEquals(
            UniversalDeviceProfiler.RecommendedGpuDriverPath.NATIVE_VULKAN_ZINK,
            UniversalDeviceProfiler.selectRecommendedGpuPath(maliFamily, is16KbPageDevice = true)
        )

        val adrenoFamily = UniversalDeviceProfiler.classifyGpuVendorFamily("Qualcomm", "Adreno (TM) 830")
        assertTrue(adrenoFamily.supportsTurnip)
        assertEquals(UniversalDeviceProfiler.GpuVendorFamily.ADRENO_8XX, adrenoFamily)

        val guide = UniversalDeviceProfiler.buildOemPhantomKillerGuide("Samsung", 35)
        assertTrue(guide.steps.isNotEmpty())
        assertTrue(guide.adbCommandHint.contains("max_phantom_processes"))
    }

    @Test
    fun `boot-loop Safe Mode engages after 2 crashes and applies llvmpipe overrides`() {
        val tmpDir = createTempDirectory("snapvm_safemode").toFile()
        try {
            val s1 = BootLoopSafeModeGuard.recordCrash(tmpDir, "container_1", "SIGSEGV in vk", nowMs = 1000L)
            assertFalse(s1.safeModeActive)
            val s2 = BootLoopSafeModeGuard.recordCrash(tmpDir, "container_1", "SIGSEGV in vk", nowMs = 5000L)
            assertTrue(s2.safeModeActive)
            assertEquals(2, s2.consecutiveCrashes)

            val env = mutableMapOf("MESA_LOADER_DRIVER_OVERRIDE" to "zink", "TU_DEBUG" to "noconform")
            BootLoopSafeModeGuard.applySafeModeEnvironment(env)
            assertEquals("llvmpipe", env["GALLIUM_DRIVER"])
            assertEquals("/dev/null", env["VK_ICD_FILENAMES"])
            assertFalse(env.containsKey("TU_DEBUG"))

            val cleared = BootLoopSafeModeGuard.clearSafeMode(tmpDir, "container_1")
            assertFalse(cleared.safeModeActive)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `ARM64EC Cxx audit quarantines libc++_so shadow preserves libc++_shared_so and orders system libs after app paths`() {
        val tmp = createTempDirectory("snapvm_arm64ec_cxx").toFile()
        try {
            val nativeDir = File(tmp, "nativeLib").apply { mkdirs() }
            val sysrootUsrLib = File(tmp, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
            val runtimeRoot = File(tmp, "wine_rootfs/bionic_proton_11_arm64ec").apply { mkdirs() }
            val runtimeLib = File(runtimeRoot, "lib").apply { mkdirs() }
            File(runtimeRoot, "lib/wine/aarch64-unix").mkdirs()

            File(nativeDir, "libc++_shared.so").writeText("ELF_MOCK_CXX_SHARED")
            File(sysrootUsrLib, "libc++_shared.so").writeText(
                "ELF_MOCK__ZNSt3__112basic_stringIcNS_11char_traitsIcEENS_9allocatorIcEEE6assignERKS5_mm"
            )
            // Create the offending Android 14 shadow symlink/file in sysroot and runtime
            val sysrootShadow = File(sysrootUsrLib, "libc++.so").apply { writeText("BAD_SHADOW") }
            val runtimeShadow = File(runtimeLib, "libc++.so").apply { writeText("BAD_SHADOW") }

            val env = mutableMapOf(
                "LD_LIBRARY_PATH" to "/system/lib64:${runtimeLib.absolutePath}:${sysrootUsrLib.absolutePath}:/vendor/lib64:${nativeDir.absolutePath}"
            )

            val audit = ProtonRuntimeAuditor.auditArm64EcCxxRuntime(
                wineRoot = runtimeRoot,
                env = env,
                filesDir = tmp,
                nativeLibraryDir = nativeDir.absolutePath
            )

            assertTrue(audit.logLine.startsWith("[WINE-ARM64EC-CXX-AUDIT]"))
            assertFalse("sysroot libc++.so shadow must be quarantined", sysrootShadow.exists())
            assertFalse("runtime libc++.so shadow must be quarantined", runtimeShadow.exists())
            assertTrue("libc++_shared.so must remain preserved", File(sysrootUsrLib, "libc++_shared.so").exists())
            assertTrue(audit.foundLibcxxShared.any { it.hasAssignSymbol })
            assertTrue(audit.systemLibsOrderedAfterAppPaths)

            val ldParts = env["LD_LIBRARY_PATH"].orEmpty().split(':')
            val idxSys = ldParts.indexOf("/system/lib64")
            val idxVendor = ldParts.indexOf("/vendor/lib64")
            val idxSysroot = ldParts.indexOf(sysrootUsrLib.absolutePath)
            val idxNative = ldParts.indexOf(nativeDir.absolutePath)
            assertTrue(idxSysroot in 0 until idxSys)
            assertTrue(idxNative in 0 until idxSys)
            assertTrue(idxVendor > idxNative)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `WINE-DISPLAY-CONFIG-DIAG recognizes UTF-16LE REG_LINK CurrentControlSet without re-triggering wineboot loop`() {
        val prefix = createTempDirectory("snapvm_reg_sync").toFile()
        try {
            File(prefix, "drive_c/windows/system32").mkdirs()
            val filler = "\n".repeat(120) + "[Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion]\n\"CurrentVersion\"=\"10.0\"\n" +
                "; " + "x".repeat(55_000) + "\n"
            // UTF-16LE hex(6) encoding of "\Registry\Machine\System\ControlSet001"
            val targetStr = "\\Registry\\Machine\\System\\ControlSet001"
            val hexBytes = targetStr.toByteArray(Charsets.UTF_16LE).joinToString(",") { "%02x".format(it) }
            val sysReg = File(prefix, "system.reg")
            sysReg.writeText(
                """
                WINE REGISTRY Version 2
                #arch=win64
                $filler
                [Software\\Wine\\Drivers] 1700000000
                "Graphics"="x11"

                [System\\Select] 1700000000
                "Current"=dword:00000001

                [System\\CurrentControlSet] 1700000000
                "SymbolicLinkValue"=hex(6):$hexBytes

                [System\\ControlSet001\\Control\\Video\\{00000000-0000-0000-0000-000000000000}\\0000] 1700000000
                "Attach.ToDesktop"=dword:00000001
                "DefaultSettings.XResolution"=dword:00000500
                "DefaultSettings.YResolution"=dword:000002d0

                [System\\ControlSet001\\Control\\GraphicsDrivers\\Configuration\\SIMULATED_1414_0000_00000000\\00] 1700000000
                "Flags"=dword:00000001
                "PrimSurfSize.cx"=dword:00000500
                "PrimSurfSize.cy"=dword:000002d0

                [System\\ControlSet001\\Control\\GraphicsDrivers\\Configuration\\SIMULATED_1414_0000_00000000\\00\\00] 1700000000
                "ActiveSize.cx"=dword:00000500
                "ActiveSize.cy"=dword:000002d0

                [System\\ControlSet001\\Control\\GraphicsDrivers\\Connectivity\\SIMULATED_1414_0000_00000000] 1700000000
                "SetId"="SIMULATED_1414_0000_00000000"
                """.trimIndent()
            )
            File(prefix, "user.reg").writeText(
                """
                WINE REGISTRY Version 2
                [Software\\Wine\\Drivers] 1700000000
                "Graphics"="x11"
                """.trimIndent()
            )

            val res = WineContainerConfigStore.auditAndRepairSystemDisplayConfig(prefix, "1280x720")
            assertTrue(res.healthySystemReg)
            assertTrue(res.hadControlVideo)
            assertFalse("Healthy symlink-backed ControlSet001 should not re-trigger repair", res.repaired)
            assertFalse("Healthy display config should not loop wineboot --update", res.needsWinebootUpdate)
        } finally {
            prefix.deleteRecursively()
        }
    }

    @Test
    fun `Wine v2 sharpness DLL overrides Chromium flags and StatFs 3x preflight behave deterministically`() {
        val tmp = createTempDirectory("snapvm_v2_storage").toFile()
        try {
            val args = WineV2SharpnessAndStorageEngine.decorateWindowsCommandArgs("supermium.exe", listOf("--user-data-dir=C:\\tmp"))
            assertTrue("--no-sandbox" in args)
            assertTrue("--disable-gpu" in args)
            assertTrue("--in-process-gpu" in args)

            val parsed = WineV2SharpnessAndStorageEngine.parseDllOverrides("d3d11=n,b;winegstreamer=d")
            assertEquals(2, parsed.size)
            assertEquals("d3d11=n,b;winegstreamer=d", WineV2SharpnessAndStorageEngine.serializeDllOverrides(parsed))

            val okCheck = SnapStorageManager.checkDownloadAndExtractPreflight(
                targetDir = tmp,
                compressedBytes = 100_000_000L,
                unpackedEstimateBytes = 200_000_000L,
                overrideAvailableBytes = 800_000_000L
            )
            assertTrue(okCheck.allowed)

            val failCheck = SnapStorageManager.checkDownloadAndExtractPreflight(
                targetDir = tmp,
                compressedBytes = 100_000_000L,
                unpackedEstimateBytes = 200_000_000L,
                overrideAvailableBytes = 500_000_000L // needs 100 + 3*200 = 700MB
            )
            assertFalse(failCheck.allowed)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `QEMU ISO catalog SnapShell SnapLinux SnapStore SnapAI SnapSync and Themes work end-to-end`() = runBlocking {
        val tmp = createTempDirectory("snapvm_v2_suite").toFile()
        try {
            // Section 3: QEMU ISO catalog, EDID, hostfwd, VirtIO-9p, LAN VNC PIN
            assertTrue(QemuOsIsoCatalog.VERIFIED_OPEN_SOURCE_ISOS.size >= 6)
            assertEquals(1280 to 720, QemuOsIsoCatalog.resolveEdidResolutionForViewport(1920, 1080))
            val netArgs = QemuOsIsoCatalog.buildVirtioNetArgs(listOf(QemuOsIsoCatalog.PortForwardRule("tcp", 2222, 22)))
            assertTrue(netArgs.any { it.contains("hostfwd=tcp::2222-:22") })
            val vnc = QemuOsIsoCatalog.createLanVncShareSession("192.168.1.50", 5900)
            assertEquals(6, vnc.oneTimePin.length)

            // Section 4: SnapShell provisioning & anonymizer
            val shellRoot = SnapShellEngine.ensureProvisioned(tmp)
            assertTrue(File(shellRoot, "bin/snap-doctor").isFile)
            assertTrue(File(shellRoot, "bin/rural").isFile)
            val scrubbed = SnapShellEngine.anonymizeDiagnosticText("path=/data/user/0/com.example/files token=abcdef1234567890 user@example.com")
            assertFalse(scrubbed.contains("user@example.com"))
            assertFalse(scrubbed.contains("/data/user/0/"))

            // Section 5 & 6 & 13: SnapLinux configs, RuralErides.desktop, Cross-World routing & Themes
            val linuxRoot = File(tmp, "snaplinux/ubuntu_26_04").apply { mkdirs() }
            SnapLinuxContainerEngine.writeSharpnessAndIntegrationConfigs(
                filesDir = tmp,
                distroRoot = linuxRoot,
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                themeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.RURAL_BLUE_GREEN
            )
            assertTrue(File(linuxRoot, "etc/profile.d/snapvm_hidpi.sh").isFile)
            assertTrue(File(linuxRoot, "usr/local/bin/snap-appimage").isFile)
            assertTrue(File(linuxRoot, "root/Desktop/RuralErides.desktop").readText().contains(AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL))
            assertTrue(File(linuxRoot, "root/.config/gtk-3.0/settings.ini").isFile)

            assertEquals(
                SnapStoreAndAppHubEngine.CrossWorldRouteTarget.SNAPLINUX_APPIMAGE,
                SnapStoreAndAppHubEngine.resolveCrossWorldFileRoute("Obsidian.AppImage").target
            )
            assertEquals(
                SnapStoreAndAppHubEngine.CrossWorldRouteTarget.WINE_CONTAINER,
                SnapStoreAndAppHubEngine.resolveCrossWorldFileRoute("setup.exe").target
            )

            // Section 7: SnapAI Crash Analyzer & Jailed MCP Tool Bridge
            val diag = SnapAiLocalEngine.analyzeCrashLog("dlopen failed: cannot locate symbol referenced by /system/lib64/liblog.so")
            assertEquals("CRITICAL", diag.severity)
            val mcpBlocked = SnapAiLocalEngine.executeMcpWorkspaceTool(tmp, "read_file", "../../etc/passwd")
            assertFalse(mcpBlocked.success)

            // Section 8 & 10: SnapAPI URL validation & SnapPerf thermal downshift
            assertTrue(SnapApiBridgeServer.isSafeExternalUrl(AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL))
            assertFalse(SnapApiBridgeServer.isSafeExternalUrl("file:///etc/passwd"))
            val topo = UniversalDeviceProfiler.clusterCpuFrequencies(mapOf(0 to 1800000L, 1 to 2600000L, 2 to 3200000L))
            val hot = SnapPerfPowerEngine.resolveTuning(SnapPerfPowerEngine.PowerProfile.PERFORMANCE_TURBO, topo, batteryTempC = 44.0f)
            assertTrue(hot.thermallyDownshifted)
            assertEquals(SnapPerfPowerEngine.PowerProfile.BALANCED_DAILY, hot.effectiveProfile)

            // Section 11 & 12: Portable .snapbox v2 export/import & Macros
            val exportRes = SnapSyncAndSnapboxEngine.exportSnapboxV2(
                filesDir = tmp,
                containerName = "TestBox",
                engineDomain = "WINE",
                sourceFiles = emptyList(),
                deviceProfile = null
            )
            assertTrue(exportRes.isSuccess)
            val snapboxFile = exportRes.getOrThrow()
            assertNotNull(snapboxFile)

            val macro = SnapCaptureAndMacrosEngine.ContainerMacro("m1", "global", SnapCaptureAndMacrosEngine.MacroLifecycleHook.ON_BOOT, "snap-doctor")
            SnapCaptureAndMacrosEngine.saveMacros(tmp, listOf(macro))
            assertEquals(1, SnapCaptureAndMacrosEngine.loadMacros(tmp).size)
        } finally {
            tmp.deleteRecursively()
        }
    }
}
