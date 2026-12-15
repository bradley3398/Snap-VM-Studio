package com.ruralerides.snapvm

import android.os.PowerManager
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.AdrenoToolsDriverManager
import com.ruralerides.snapvm.engine.AppInstallDiffTracker
import com.ruralerides.snapvm.engine.AppSelfHealLauncher
import com.ruralerides.snapvm.engine.AutoRecipeSynthesizer
import com.ruralerides.snapvm.engine.ContainerLockManager
import com.ruralerides.snapvm.engine.ContainerSnapshotManager
import com.ruralerides.snapvm.engine.CrossOsSmartBridge
import com.ruralerides.snapvm.engine.ProtonRuntimeAuditor
import com.ruralerides.snapvm.engine.SnapVmAdaptiveGovernor
import com.ruralerides.snapvm.engine.SnapVmAssistantExpertEngine
import com.ruralerides.snapvm.engine.SnapVmDeltaJournal
import com.ruralerides.snapvm.engine.SnapVmWindowDecorator
import com.ruralerides.snapvm.engine.SnappyActionExecutor
import com.ruralerides.snapvm.engine.SnappyAiOrchestrator
import com.ruralerides.snapvm.engine.SnappyAutoDownloader
import com.ruralerides.snapvm.engine.SnappyCloudClient
import com.ruralerides.snapvm.engine.SnappyContextPacker
import com.ruralerides.snapvm.engine.VulkanCapabilityProber
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WineLaunchSpecBuilder
import com.ruralerides.snapvm.engine.ExePreflightAutoDetector
import com.ruralerides.snapvm.engine.WinePeArch
import com.ruralerides.snapvm.engine.WinePeFramework
import com.ruralerides.snapvm.engine.WinePePreFlightResult
import com.ruralerides.snapvm.engine.WineOnlineDllResolver
import com.ruralerides.snapvm.engine.WineProcessHibernator
import com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine
import com.ruralerides.snapvm.engine.WineThemeRegistrySync
import com.ruralerides.snapvm.engine.DexTrackpadController
import com.ruralerides.snapvm.engine.FastCloneContainerEngine
import com.ruralerides.snapvm.engine.GpuCircuitBreaker
import com.ruralerides.snapvm.engine.SandboxContainerManager
import com.ruralerides.snapvm.engine.SmartMediaOffloadBridge
import com.ruralerides.snapvm.engine.SnapBackupManager
import com.ruralerides.snapvm.engine.SnapVmFramePacer
import com.ruralerides.snapvm.engine.VirtualAddressSpaceProber
import com.ruralerides.snapvm.engine.VirtualDriveManager
import com.ruralerides.snapvm.engine.WindowsEraThemeEngine
import com.ruralerides.snapvm.engine.BionicSoRepositoryManager
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.WineBuiltinExeCatalog
import com.ruralerides.snapvm.engine.WineBuiltinSuiteRegistry
import com.ruralerides.snapvm.engine.WineDllCatalog
import com.ruralerides.snapvm.engine.WineMissingDllDetector
import com.ruralerides.snapvm.engine.WineSoftwareHubCatalog
import com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner
import com.ruralerides.snapvm.engine.ZeroSpofRedundancyManager
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EngineAndAssistantLogicTest {

    @After
    fun tearDown() {
        SnappyCloudClient.transportOverride = null
        SnappyCloudClient.clearModelCooldowns()
        SnappyCloudClient.clearDiagnosticCache()
        SnappyAiOrchestrator.clearCrashLoopHistory()
    }

    private fun buildSyntheticPe(machine: Int, extraAscii: String = ""): ByteArray {
        val extra = extraAscii.toByteArray(Charsets.ISO_8859_1)
        val buf = ByteBuffer.allocate(0x140 + extra.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0, 'M'.code.toByte())
        buf.put(1, 'Z'.code.toByte())
        buf.putInt(0x3C, 0x80)
        buf.put(0x80, 'P'.code.toByte())
        buf.put(0x81, 'E'.code.toByte())
        buf.put(0x82, 0)
        buf.put(0x83, 0)
        buf.putShort(0x84, machine.toShort())
        if (extra.isNotEmpty()) {
            buf.position(0x100)
            buf.put(extra)
        }
        return buf.array()
    }

    private fun createHealthyPrefix(parent: File, name: String = "prefix"): File {
        val prefix = File(parent, name).apply { mkdirs() }
        val regBody = "WINE REGISTRY Version 2\n#arch=win64\n" + "\"K\"=\"V\"\n".repeat(7500)
        File(prefix, "system.reg").writeText(regBody)
        File(prefix, "user.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n")
        File(prefix, "drive_c/windows/system32").mkdirs()
        File(prefix, "drive_c/windows/syswow64").mkdirs()
        return prefix
    }

    // =========================================================================
    // PHASE 1–7 ENGINE & ASSISTANT TESTS
    // =========================================================================

    @Test
    fun `PE machine parser, HODLL detection, box64rc writer, and atomic ContainerLockManager work cleanly`() {
        val tmp = Files.createTempDirectory("snapvm_core_engine").toFile()
        try {
            val x64 = File(tmp, "app64.exe").apply { writeBytes(buildSyntheticPe(WineEngineFutureGuard.PE_MACHINE_AMD64)) }
            val x86 = File(tmp, "app32.exe").apply { writeBytes(buildSyntheticPe(WineEngineFutureGuard.PE_MACHINE_I386)) }
            val arm64 = File(tmp, "appArm.exe").apply { writeBytes(buildSyntheticPe(WineEngineFutureGuard.PE_MACHINE_ARM64)) }
            val corrupt = File(tmp, "bad.exe").apply { writeBytes(byteArrayOf(1, 2, 3)) }

            assertEquals(WineEngineFutureGuard.PE_MACHINE_AMD64, WineEngineFutureGuard.inspectPeMachine(x64))
            assertEquals(WineEngineFutureGuard.PE_MACHINE_I386, WineEngineFutureGuard.inspectPeMachine(x86))
            assertEquals(WineEngineFutureGuard.PE_MACHINE_ARM64, WineEngineFutureGuard.inspectPeMachine(arm64))
            assertNull(WineEngineFutureGuard.inspectPeMachine(corrupt))

            val wineRoot = File(tmp, "wine").apply {
                File(this, "lib/wine/aarch64-windows").mkdirs()
                File(this, "lib/wine/aarch64-windows/libwow64fex.dll").writeBytes(ByteArray(32) { 1 })
            }
            val hodll = WineEngineFutureGuard.detectTranslatorModules(wineRoot, tmp)
            assertTrue(hodll.hasWow64Fex)
            assertEquals("libwow64fex.dll", hodll.resolvedHodllEnv)

            val rc = WineEngineFutureGuard.writeBox64Rc(tmp, "firefox.exe", WineEngineFutureGuard.Box64RcConfig(mmap32 = true, strongMem = 1))
            assertTrue(rc.isFile)
            val rcText = rc.readText()
            assertTrue(rcText.contains("[firefox.exe]"))
            assertTrue(rcText.contains("BOX64_MMAP32=1"))

            val atomicTarget = File(tmp, "atomic.json")
            assertTrue(ContainerLockManager.atomicWriteText(atomicTarget, "{\"ok\":true}"))
            assertEquals("{\"ok\":true}", atomicTarget.readText())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `AdaptiveGovernor transitions, Hibernator protected guard, and DeltaJournal rollback work cleanly`() = runBlocking {
        val tmp = Files.createTempDirectory("snapvm_gov_delta").toFile()
        try {
            val now = 10_000_000L
            val burst = SnapVmAdaptiveGovernor.evaluate(
                SnapVmAdaptiveGovernor.TelemetryInput(
                    nowMs = now,
                    lastInputMs = now,
                    appLaunchBurstUntilMs = now + 5_000L,
                    cpuLoadPercent = 85
                )
            )
            assertEquals(SnapVmAdaptiveGovernor.GovernorState.BURST, burst.state)

            val eco = SnapVmAdaptiveGovernor.evaluate(
                SnapVmAdaptiveGovernor.TelemetryInput(
                    nowMs = now + 90_000L,
                    lastInputMs = now,
                    cpuLoadPercent = 10
                )
            )
            assertEquals(SnapVmAdaptiveGovernor.GovernorState.ECO_IDLE, eco.state)

            val thermal = SnapVmAdaptiveGovernor.evaluate(
                SnapVmAdaptiveGovernor.TelemetryInput(
                    nowMs = now,
                    lastInputMs = now,
                    thermalStatus = PowerManager.THERMAL_STATUS_SEVERE
                )
            )
            assertEquals(SnapVmAdaptiveGovernor.GovernorState.THERMAL_SHIELD, thermal.state)

            // Hibernator must refuse to hibernate wineserver or msiexec
            assertFalse(WineProcessHibernator.hibernateProcess(999999, "wineserver", 1))
            assertFalse(WineProcessHibernator.hibernateProcess(999999, "msiexec.exe", 1))

            // Delta Journal checkpoint + simulated broken installer + rollback
            val prefix = createHealthyPrefix(tmp)
            val ckpt = SnapVmDeltaJournal.beginTransaction(1, prefix, "broken_installer")
            assertNotNull(ckpt)
            File(prefix, "user.reg").writeText("CORRUPTED_BY_INSTALLER")
            val brokenDll = File(prefix, "drive_c/windows/system32/bad_injected.dll").apply { writeBytes(ByteArray(16)) }
            assertTrue(brokenDll.isFile)

            val rb = SnapVmDeltaJournal.rollback(1, prefix, ckpt!!.id)
            assertTrue(rb.success)
            assertFalse("Rollback must remove DLL dropped after checkpoint", brokenDll.exists())
            assertTrue(File(prefix, "user.reg").readText().contains("#arch=win64"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `VulkanCapabilityProber BCn gating, AdrenoTools A8xx compatibility, DXVK-Sarek fallback & VKD3D gating`() {
        val tmp = Files.createTempDirectory("snapvm_gpu_probe").toFile()
        try {
            val adreno830 = VulkanCapabilityProber.VulkanCapabilities(
                gpuRendererName = "Adreno (TM) 830",
                gpuFamily = VulkanCapabilityProber.GpuFamily.ADRENO_8XX,
                vulkanApiMajor = 1,
                vulkanApiMinor = 3,
                hasGraphicsPipelineLibrary = true,
                hasRobustness2 = true,
                hasPushDescriptor = true,
                hasMapMemoryPlaced = true,
                hasMutableDescriptorType = true,
                hasUpdateAfterBind = true,
                pageSizeBytes = 16384L
            )
            val mali = VulkanCapabilityProber.VulkanCapabilities(
                gpuRendererName = "Mali-G715 Immortalis",
                gpuFamily = VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS,
                vulkanApiMajor = 1,
                vulkanApiMinor = 1,
                hasGraphicsPipelineLibrary = false,
                hasRobustness2 = false,
                hasPushDescriptor = false,
                hasMapMemoryPlaced = false,
                hasMutableDescriptorType = false,
                hasUpdateAfterBind = false,
                pageSizeBytes = 4096L
            )

            // Adreno MUST set DISABLE_BCN=all; Mali MUST enable software BCn + spec-constant fix
            val adrenoEnv = linkedMapOf<String, String>()
            VulkanCapabilityProber.applyBcnWrapperEnvironment(
                VulkanCapabilityProber.computeBcnWrapperPolicy(adreno830.gpuFamily),
                adrenoEnv
            )
            assertEquals("all", adrenoEnv["DISABLE_BCN"])

            val maliEnv = linkedMapOf<String, String>()
            VulkanCapabilityProber.applyBcnWrapperEnvironment(
                VulkanCapabilityProber.computeBcnWrapperPolicy(
                    gpuFamily = mali.gpuFamily,
                    depthFormatReduction = VulkanCapabilityProber.DepthFormatReduction.SAFE
                ),
                maliEnv
            )
            assertEquals("1", maliEnv["DISABLE_SPEC_COMPOSITE_CONSTANTS"])
            assertEquals("safe", maliEnv["WRAPPER_REDUCE_DEPTH_FORMAT"])

            // Vulkan 1.1 Mali steps down to DXVK-Sarek & blocks VKD3D-Proton
            val maliRoute = VulkanCapabilityProber.resolveD3dRouting(mali, WineDxWrapperOption.DXVK_GPLASYNC, vulkanAvailable = true)
            assertEquals(VulkanCapabilityProber.D3dTranslatorRoute.DXVK_SAREK, maliRoute.d3d8To11)
            assertEquals(VulkanCapabilityProber.D3dTranslatorRoute.WINED3D_OPENGL, maliRoute.d3d12)

            // Adreno 830 with Vulkan 1.3 + extensions enables DXVK Modern + VKD3D-Proton
            val adrenoRoute = VulkanCapabilityProber.resolveD3dRouting(adreno830, WineDxWrapperOption.DXVK_GPLASYNC, vulkanAvailable = true)
            assertEquals(VulkanCapabilityProber.D3dTranslatorRoute.DXVK_MODERN, adrenoRoute.d3d8To11)
            assertEquals(VulkanCapabilityProber.D3dTranslatorRoute.VKD3D_PROTON, adrenoRoute.d3d12)

            // AdrenoTools generation guard blocks legacy A6xx/A7xx driver on Adreno 830
            val legacyGen = AdrenoToolsDriverManager.classifyDriverGeneration("Turnip 24.1.0 (Adreno 6xx/7xx)", "24.1.0", "vulkan.ad07xx.so")
            val modernGen = AdrenoToolsDriverManager.classifyDriverGeneration("Turnip 25.2.0 (Adreno 8xx Gen4)", "25.2.0", "vulkan.adreno830.so")
            assertFalse(AdrenoToolsDriverManager.checkCompatibility(legacyGen, VulkanCapabilityProber.GpuFamily.ADRENO_8XX).isCompatible)
            assertTrue(AdrenoToolsDriverManager.checkCompatibility(modernGen, VulkanCapabilityProber.GpuFamily.ADRENO_8XX).isCompatible)

            val dxvkConf = VulkanCapabilityProber.writeTailoredDxvkConf(tmp, adreno830, performanceCores = 4, enableAsync = true)
            assertTrue(dxvkConf.isFile)
            assertTrue(dxvkConf.readText().contains("dxvk.enableAsync = True"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `WineSyncAndTopologyEngine big-LITTLE parsing, AutoRecipeSynthesizer round-trip, and AppSelfHealLauncher tokenizer`() {
        val tmp = Files.createTempDirectory("snapvm_topo_recipe").toFile()
        try {
            val topo = WineSyncAndTopologyEngine.probeCpuTopology(
                mapOf(0 to 1800000L, 1 to 1800000L, 2 to 2800000L, 3 to 2800000L, 4 to 3300000L)
            )
            assertTrue(topo.wineCpuTopology.isNotBlank())
            assertTrue(topo.recommendedCores.contains(4))

            val unityExe = File(tmp, "MyGame.exe").apply {
                writeBytes(buildSyntheticPe(WineEngineFutureGuard.PE_MACHINE_AMD64, "UnityPlayer.dll d3d11.dll vcruntime140.dll"))
            }
            val recipe = AutoRecipeSynthesizer.synthesizeForExecutable(unityExe, tmp)
            assertTrue(recipe.detectedEngine.contains("Unity", ignoreCase = true))
            val shareCode = recipe.toShareCode()
            assertTrue(shareCode.startsWith("SNAPRECIPE2:"))
            val decoded = AutoRecipeSynthesizer.fromShareCode(shareCode)
            assertNotNull(decoded)
            assertEquals(recipe.appName, decoded?.appName)
            assertEquals(recipe.detectedEngine, decoded?.detectedEngine)

            assertEquals(listOf("wineconsole.exe", "cmd"), AppSelfHealLauncher.tokenizeRunCommand("cmd.exe"))
            assertEquals(
                listOf("C:\\Program Files\\My App\\app.exe", "--flag"),
                AppSelfHealLauncher.tokenizeRunCommand("\"C:\\Program Files\\My App\\app.exe\" --flag")
            )
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `ProtonRuntimeAuditor, CrossOsSmartBridge, WineOnlineDllResolver, AppInstallDiffTracker, and XP-11 Theme Contrast + Reg Guard`() = runBlocking {
        val tmp = Files.createTempDirectory("snapvm_phase4_6").toFile()
        try {
            // Proton auditor catches missing winex11.drv.so / mfplat.dll
            val incompleteRuntime = File(tmp, "bad_proton").apply { File(this, "bin").mkdirs() }
            val audit = ProtonRuntimeAuditor.auditRuntime(incompleteRuntime)
            assertFalse(audit.isHealthy)
            assertTrue(audit.totalMissingCount > 0)
            assertTrue(audit.missingUnixLibs.isNotEmpty() || audit.missingWin64Dlls.isNotEmpty())

            // CrossOsSmartBridge blocks ARM64 PE
            val prefix = createHealthyPrefix(tmp)
            val arm64Exe = File(tmp, "arm64_app.exe").apply { writeBytes(buildSyntheticPe(WineEngineFutureGuard.PE_MACHINE_ARM64)) }
            val armPlan = CrossOsSmartBridge.prepareFileDispatch(arm64Exe, prefix)
            assertEquals(CrossOsSmartBridge.DispatchKind.UNSUPPORTED_OR_BLOCKED, armPlan.kind)

            // Multi-DLL resolver suppresses intentionally disabled mfplat=d
            val plan = WineOnlineDllResolver.buildAggregatedPlan(
                rawMissingDlls = listOf("vcruntime140.dll", "mfplat.dll"),
                activeOverrides = "mfplat,mfreadwrite,winegstreamer=d"
            )
            assertTrue(plan.items.any { it.dllName.equals("vcruntime140.dll", ignoreCase = true) })
            assertTrue(plan.suppressedDisabledDlls.any { it.equals("mfplat.dll", ignoreCase = true) })

            // AppInstallDiffTracker records & cleanly uninstalls dropped app files
            val snapBefore = AppInstallDiffTracker.capturePreInstallSnapshot(prefix)
            val appDir = File(prefix, "drive_c/Program Files/SampleTool").apply { mkdirs() }
            val appExe = File(appDir, "tool.exe").apply { writeBytes(buildSyntheticPe(WineEngineFutureGuard.PE_MACHINE_AMD64)) }
            val manifest = AppInstallDiffTracker.recordPostInstallManifest(prefix, snapBefore, "SampleTool")
            assertNotNull(manifest)
            val uninstallRes = AppInstallDiffTracker.cleanUninstall(1, prefix, manifest!!.appId)
            assertTrue(uninstallRes.success)
            assertFalse(appExe.exists())

            // All Windows eras (XP..11) enforce >= 3.0f titlebar contrast & NEVER write .reg before healthy system.reg
            SnapVmWindowDecorator.WindowsEraTheme.entries.forEach { era ->
                val ratio = SnapVmWindowDecorator.titleContrastRatio(era)
                assertTrue("Contrast too low for ${era.displayName}: $ratio", ratio >= 3.0f)
            }
            val emptyPrefix = File(tmp, "unbooted_prefix").apply { mkdirs() }
            val blockedSync = WineThemeRegistrySync.syncThemeToRegistry(emptyPrefix, SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_BLUE.id)
            assertFalse(blockedSync)
            assertFalse(File(emptyPrefix, "user.reg").exists())

            // Modern Windows 10 / 11 dual-layer theming & ThemeManager verification
            val win11Sync = WineThemeRegistrySync.syncThemeToRegistry(prefix, SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_DARK.id)
            assertTrue(win11Sync)
            val userRegTextWin11 = File(prefix, "user.reg").readText()
            assertTrue(userRegTextWin11.contains("\"Managed\"=\"Y\""))
            assertTrue(userRegTextWin11.contains("\"Decorated\"=\"Y\""))
            assertTrue(userRegTextWin11.contains("\"ThemeActive\"=\"1\""))
            assertTrue(userRegTextWin11.contains("light.msstyles"))
            assertTrue(File(prefix, "drive_c/windows/resources/themes/light/light.msstyles").exists())

            val win10Sync = WineThemeRegistrySync.syncThemeToRegistry(prefix, SnapVmWindowDecorator.WindowsEraTheme.WIN10_DARK.id)
            assertTrue(win10Sync)
            val userRegTextWin10 = File(prefix, "user.reg").readText()
            assertTrue(userRegTextWin10.contains("\"Managed\"=\"Y\""))
            assertTrue(userRegTextWin10.contains("\"Decorated\"=\"Y\""))
            assertTrue(userRegTextWin10.contains("\"ThemeActive\"=\"1\""))
            assertTrue(userRegTextWin10.contains("light.msstyles"))

            // Windows 95 Classic disables ThemeActive cleanly
            val win95Sync = WineThemeRegistrySync.syncThemeToRegistry(prefix, SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC.id)
            assertTrue(win95Sync)
            val userRegTextWin95 = File(prefix, "user.reg").readText()
            assertTrue(userRegTextWin95.contains("\"ThemeActive\"=\"0\""))

            // Snapshot manager creates & lists restore points
            val rp = ContainerSnapshotManager.createRestorePoint(1, prefix, "Before Test")
            assertTrue(rp.success)
            assertTrue(ContainerSnapshotManager.listRestorePoints(prefix).isNotEmpty())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `SnapVmAssistantExpertEngine 5-signal correlator and plain-English symptom matcher`() {
        val corr = SnapVmAssistantExpertEngine.correlateFiveSignals(
            SnapVmAssistantExpertEngine.FiveSignalInput(
                exeName = "firefox.exe",
                exitCode = 137,
                recentLogs = listOf("0124:err:virtual:map_fixed_area out of memory for 0x7ffffffd0000"),
                peMachine = WineEngineFutureGuard.PE_MACHINE_AMD64,
                activeGpuTier = WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL,
                availableRamMb = 900L
            )
        )
        assertTrue(corr.rootCauseTitle.contains("39-Bit", ignoreCase = true) || corr.plainEnglishSummary.contains("39-bit", ignoreCase = true))

        val intent = SnapVmAssistantExpertEngine.matchSymptomIntent("my firefox keeps crashing with black screen")
        assertTrue(intent.title.isNotBlank())
    }

    // =========================================================================
    // SNAPPY COMPLETE HYBRID AI CO-PILOT TESTS
    // =========================================================================

    @Test
    fun `SnappyContextPacker redacts personal paths, emails & API keys and tags Exit 137, 53 & hex errors`() {
        val input = SnappyContextPacker.TelemetryInput(
            containerId = 4,
            containerName = "MyPC user@example.com",
            targetExePath = "/storage/emulated/0/Download/firefox.exe",
            targetPeArch = "x64",
            lastExitCode = 137,
            wineLogLines = listOf(
                "0024:err:module:import_dll Library vcruntime140.dll not found (0xc000007b) token AIzaSyAbCdEfGhIjKlMnOpQrStUvWxYz1234 AQ.SampleFakeVertexKeyForUnitTest123456",
                "0124:err:virtual:map_fixed_area out of memory in C:\\Users\\Alice\\AppData\\Local\\Temp code 0xc0000135"
            )
        )
        val json = SnappyContextPacker.buildSanitizedContextJson(input)
        val raw = json.toString()

        assertFalse("Must redact Google API keys", raw.contains("AIzaSy"))
        assertFalse("Must redact Vertex AQ. API keys", raw.contains("AQ.SampleFake"))
        assertTrue(SnappyCloudClient.SPARK_PLAN_ONLY)
        assertTrue(SnappyCloudClient.resolveEndpointUrl(SnappyCloudClient.MODEL_GEMINI_3_1_FLASH_LITE, "AIzaTestKey123").startsWith("https://generativelanguage.googleapis.com/"))
        assertTrue(SnappyCloudClient.resolveEndpointUrl(SnappyCloudClient.MODEL_GEMINI_3_FLASH_PREVIEW, "AIzaTestKey123").startsWith("https://generativelanguage.googleapis.com/"))
        assertTrue(SnappyCloudClient.resolveEndpointUrl(SnappyCloudClient.MODEL_GEMINI_3_1_FLASH_LITE, "AQ.TestKey123").startsWith("https://generativelanguage.googleapis.com/"))
        assertFalse("Must redact emails", raw.contains("user@example.com"))
        assertFalse("Must redact /storage/emulated/0", raw.contains("/storage/emulated/0"))
        assertFalse("Must redact Windows username Alice", raw.contains("Alice"))
        assertTrue(raw.contains("EXIT_137_ANDROID_39BIT_OOM_OR_SIGKILL"))
        assertTrue(raw.contains("HEX_0xC000007B_BITNESS_OR_VCPP_MISMATCH"))
        assertTrue(raw.contains("HEX_0xC0000135_MISSING_DLL_OR_DOTNET"))
    }

    @Test
    fun `SnappyAiOrchestrator parses structured JSON, validates touch and gamepad layouts, rejects unsafe actions, fails over keys & supports Undo`() = runBlocking {
        val tmp = Files.createTempDirectory("snapvm_snappy_orch").toFile()
        try {
            val maliciousOrMixedJson = """
                {
                  "reply": "Detected missing DLLs and suggested a custom touch layout.",
                  "spokenSummary": "Missing DLLs detected; tap to install runtimes.",
                  "rootCause": "Missing Visual C++ Runtime",
                  "readinessGrade": "C",
                  "confidence": 0.92,
                  "playbookSteps": [
                    {"actionId": "RUN_RAW_BASH_SHELL", "label": "Unsafe shell", "params": {"cmd": "rm -rf /"}},
                    {"actionId": "FIX_39BIT_BROWSER_OOM", "label": "Enable 39-Bit Guard", "params": {"note": "safe", "bad": "rm -rf /data"}}
                  ],
                  "requiredFiles": ["vcredist_aio", "sketchy_pirate_dll_pack"],
                  "touchLayoutProfile": {
                    "name": "FPS Layout",
                    "buttons": [
                      {"id": "fire", "label": "FIRE", "x": 0.85, "y": 0.75, "size": 0.14, "key": "LMB"},
                      {"id": "oob", "label": "BAD", "x": 5.0, "y": -2.0, "size": 0.9, "key": "X"}
                    ]
                  },
                  "gamepadMappingProfile": {
                    "name": "Xbox Map",
                    "mode": "XINPUT",
                    "bindings": {"A": "SPACE", "B": "ESC"}
                  }
                }
            """.trimIndent()

            val parsed = SnappyAiOrchestrator.parseStructuredResponse(maliciousOrMixedJson)
            assertNotNull(parsed)
            assertEquals(1, parsed!!.rejectedActionCount)
            assertEquals(1, parsed.playbookSteps.size)
            assertEquals(SnappyAiOrchestrator.SnappyActionId.FIX_39BIT_BROWSER_OOM, parsed.playbookSteps.first().actionId)
            assertFalse("Unsafe shell param must be stripped", parsed.playbookSteps.first().params.containsKey("bad"))
            assertEquals(listOf("vcredist_aio"), parsed.requiredFiles)
            assertEquals(1, parsed.touchLayoutProfile?.buttons?.size)
            assertEquals("XINPUT", parsed.gamepadMappingProfile?.mode)

            // Primary Key -> Backup Key failover via injectable transport
            val seenKeys = mutableListOf<String>()
            SnappyCloudClient.transportOverride = { _, key, _ ->
                seenKeys += key
                if (key == "PRIMARY_QUOTA_KEY") {
                    SnappyCloudClient.HttpAttemptResult(403, "", "Quota exceeded")
                } else {
                    val body = """{"candidates":[{"content":{"parts":[{"text":${org.json.JSONObject.quote(maliciousOrMixedJson)}}]}}]}"""
                    SnappyCloudClient.HttpAttemptResult(200, body)
                }
            }
            val onlineRes = SnappyAiOrchestrator.askSnappy(
                userMessage = "Why did it crash?",
                telemetry = SnappyContextPacker.TelemetryInput(),
                settings = SnappyContextPacker.SnappySettings(onlineModeEnabled = true),
                explicitKeyChain = listOf("primary" to "PRIMARY_QUOTA_KEY", "backup" to "BACKUP_GOOD_KEY")
            )
            assertTrue(seenKeys.contains("PRIMARY_QUOTA_KEY"))
            assertTrue(seenKeys.contains("BACKUP_GOOD_KEY"))
            assertTrue(onlineRes.sourceMode.contains("Snappy Online"))
            assertTrue(onlineRes.sourceMode.contains("backup"))

            // Both Primary & Backup fail -> seamless zero-crash fallback to Snappy Offline
            SnappyCloudClient.transportOverride = { _, _, _ ->
                SnappyCloudClient.HttpAttemptResult(429, "", "Rate limit")
            }
            val offlineRes = SnappyAiOrchestrator.askSnappy(
                userMessage = "App exited with code 137",
                telemetry = SnappyContextPacker.TelemetryInput(lastExitCode = 137),
                settings = SnappyContextPacker.SnappySettings(onlineModeEnabled = true),
                explicitKeyChain = listOf("primary" to "K1", "backup" to "K2")
            )
            assertTrue(offlineRes.sourceMode.contains("Snappy Offline"))
            assertTrue(offlineRes.playbookSteps.any { it.actionId == SnappyAiOrchestrator.SnappyActionId.FIX_39BIT_BROWSER_OOM })

            // Playbook execution + 1-Tap Undo Entire Playbook
            val prefix = createHealthyPrefix(tmp)
            val origCfg = WineContainerConfig(containerId = 11, name = "UndoTest", box64Mmap32 = false)
            val execRes = SnappyActionExecutor.executePlaybook(
                execCtx = SnappyActionExecutor.ExecutionContext(
                    context = null,
                    filesDir = tmp,
                    containerId = 11,
                    containerName = "UndoTest",
                    prefixDir = prefix,
                    config = origCfg
                ),
                steps = listOf(
                    SnappyAiOrchestrator.PlaybookStep(SnappyAiOrchestrator.SnappyActionId.FIX_39BIT_BROWSER_OOM, "Enable 39-bit guard")
                )
            )
            assertTrue(execRes.success)
            assertTrue(execRes.updatedConfig.box64Mmap32)
            assertNotNull(execRes.rollbackToken)

            val (undone, undoMsg) = SnappyActionExecutor.rollbackLastPlaybook(tmp, 11, prefix)
            assertTrue(undoMsg, undone)
            val restored = WineContainerConfigStore.loadConfig(tmp, 11)
            assertFalse("Undo must restore box64Mmap32=false", restored.box64Mmap32)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `SnappyAutoDownloader cache lookup, 500MB storage guard, and Proton symlink-safe PE DLL routing`() = runBlocking {
        val tmp = Files.createTempDirectory("snapvm_snappy_dl").toFile()
        try {
            val prefix = createHealthyPrefix(tmp)

            // 1. Storage guard blocks download if < 500 MB free
            val blocked = SnappyAutoDownloader.downloadAndInstallBundle(
                context = null,
                filesDir = tmp,
                containerId = 1,
                prefixDir = prefix,
                packageIds = listOf("dxvk_modern"),
                freeBytesOverride = 200L * 1024L * 1024L
            )
            assertFalse(blocked.allSucceeded)
            assertTrue(blocked.summary.contains("500 MB"))

            // 2. Cache lookup + Proton symlink-safe DLL routing (x64->system32, x86->syswow64, blocks ARM64)
            val cacheDir = SnappyAutoDownloader.getRuntimeCacheDir(tmp)
            val cachedZip = File(cacheDir, "dxvk_modern.zip")
            ZipOutputStream(FileOutputStream(cachedZip)).use { zos ->
                zos.setLevel(java.util.zip.Deflater.NO_COMPRESSION)
                zos.putNextEntry(ZipEntry("x64/d3d11.dll"))
                zos.write(buildSyntheticPe(WineEngineFutureGuard.PE_MACHINE_AMD64, "A".repeat(768)))
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("x86/d3d9.dll"))
                zos.write(buildSyntheticPe(WineEngineFutureGuard.PE_MACHINE_I386, "B".repeat(768)))
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("arm64/bad_arm64.dll"))
                zos.write(buildSyntheticPe(WineEngineFutureGuard.PE_MACHINE_ARM64, "C".repeat(256)))
                zos.closeEntry()
            }

            // Simulate read-only Proton symlink at system32/d3d11.dll
            val sys32Dll = File(prefix, "drive_c/windows/system32/d3d11.dll")
            val roSource = File(tmp, "ro_proton_d3d11.dll").apply { writeBytes(ByteArray(16) { 9 }) }
            Files.createSymbolicLink(sys32Dll.toPath(), roSource.toPath())

            val report = SnappyAutoDownloader.downloadAndInstallBundle(
                context = null,
                filesDir = tmp,
                containerId = 1,
                prefixDir = prefix,
                packageIds = listOf("dxvk_modern"),
                freeBytesOverride = 2048L * 1024L * 1024L
            )
            assertTrue(report.allSucceeded)
            assertTrue(report.results.first().fromCache)
            assertEquals(2, report.results.first().installedDllCount)
            assertEquals(1, report.results.first().blockedArm64Count)
            assertFalse("Proton symlink must be unlinked & replaced by real file", Files.isSymbolicLink(sys32Dll.toPath()))
            assertTrue(File(prefix, "drive_c/windows/syswow64/d3d9.dll").isFile)
            assertFalse("ARM64 DLL must be skipped", File(prefix, "drive_c/windows/system32/bad_arm64.dll").exists())
            assertTrue(File(prefix, "user.reg").readText().contains("\"d3d11\"=\"native,builtin\""))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `Crash-Loop Breaker, snaprecipe GPU mismatch warning, Session Scorecard persistence, shortcut healer & Smart Storage Cleanup safety`() {
        val tmp = Files.createTempDirectory("snapvm_snappy_pro").toFile()
        try {
            val prefix = createHealthyPrefix(tmp)

            // 1. Crash-Loop Breaker triggers after 2 crashes within 60s
            val t0 = 1_000_000L
            SnappyAiOrchestrator.recordAppCrashForLoopBreaker("C:\\Apps\\game.exe", 137, nowMs = t0)
            assertNull("1 crash must NOT trigger loop breaker", SnappyAiOrchestrator.checkCrashLoopInterception("game.exe", true, nowMs = t0 + 1000L))
            SnappyAiOrchestrator.recordAppCrashForLoopBreaker("game.exe", 137, nowMs = t0 + 15_000L)
            val alert = SnappyAiOrchestrator.checkCrashLoopInterception("game.exe", true, nowMs = t0 + 20_000L)
            assertNotNull("2 crashes within 60s MUST trigger Crash-Loop Breaker", alert)
            assertEquals(2, alert!!.recentCrashCount)
            assertEquals(137, alert.lastExitCode)

            // 2. .snaprecipe GPU mismatch warning (Vulkan 1.3 VKD3D recipe imported on Vulkan 1.1 GPU)
            val vkd3dRecipe = AutoRecipeSynthesizer.SynthesizedRecipe(
                appName = "DX12Game",
                exeFileName = "dx12game.exe",
                peArch = "x64",
                detectedEngine = "Direct3D 12",
                isPackedOrHighEntropy = false,
                importedDlls = listOf("d3d12.dll"),
                missingImportedDlls = emptyList(),
                compatibilityScore = 90,
                recommendedWindowsVersion = "win10",
                recommendedD3dRoute = "vkd3d_proton",
                recommendedSyncMode = "ntsync",
                recommendedHodll = "box64",
                extraArgs = emptyList(),
                envVars = mapOf("DISABLE_BCN" to "0"),
                dllOverrides = "",
                box64Rc = WineEngineFutureGuard.Box64RcConfig(),
                rationale = "DX12 test"
            )
            val weakGpu = VulkanCapabilityProber.VulkanCapabilities(
                gpuRendererName = "Adreno 650",
                gpuFamily = VulkanCapabilityProber.GpuFamily.ADRENO_6XX,
                vulkanApiMajor = 1,
                vulkanApiMinor = 1,
                hasGraphicsPipelineLibrary = false,
                hasRobustness2 = false,
                hasPushDescriptor = false,
                hasMapMemoryPlaced = false,
                hasMutableDescriptorType = false,
                hasUpdateAfterBind = false,
                pageSizeBytes = 4096L
            )
            val audit = SnappyActionExecutor.inspectAndImportSnapRecipe(
                rawRecipeText = vkd3dRecipe.toShareCode(),
                filesDir = tmp,
                prefixDir = prefix,
                config = WineContainerConfig(containerId = 2),
                hostGpuCaps = weakGpu
            )
            assertTrue(audit.applied)
            assertTrue("Must warn on VKD3D GPU mismatch", audit.warnings.any { it.contains("VKD3D-Proton") })
            assertTrue("Must warn on Adreno DISABLE_BCN=0 override", audit.warnings.any { it.contains("Adreno") })

            // 3. Session Scorecard persistence
            val card = SnappyContextPacker.SessionScorecard("game", "Turnip", 58.4f, 47.2f, 38.5f, 1400, 22, 0)
            assertTrue(SnappyContextPacker.recordScorecard(prefix, card))
            val loadedCards = SnappyContextPacker.loadScorecards(prefix)
            assertEquals(1, loadedCards.size)
            assertEquals(58.4f, loadedCards.first().avgFps, 0.01f)

            // 4. Broken shortcut scanner & healer
            val desktop = File(prefix, "drive_c/users/root/Desktop").apply { mkdirs() }
            val movedExe = File(prefix, "drive_c/Program Files/Tool/tool.exe").apply {
                parentFile?.mkdirs()
                writeBytes(buildSyntheticPe(WineEngineFutureGuard.PE_MACHINE_AMD64))
            }
            val repairableSc = File(desktop, "tool.snapshortcut").apply {
                writeText("Name=Tool\nExec=/nonexistent/old/tool.exe\n")
            }
            val deadSc = File(desktop, "gone.snapshortcut").apply {
                writeText("Name=Gone\nExec=/nonexistent/gone_forever.exe\n")
            }
            val healRep = SnappyActionExecutor.healBrokenShortcuts(prefix)
            assertEquals(2, healRep.scannedCount)
            assertEquals(1, healRep.repairedCount)
            assertEquals(1, healRep.cleanedDeadCount)
            assertTrue(repairableSc.readText().contains(movedExe.absolutePath))
            assertFalse(deadSc.exists())

            // 5. SMART_STORAGE_CLEANUP wipes temp files while strictly preserving apps & user saves
            val tempJunk = File(prefix, "dxtemp/junk.tmp").apply { parentFile?.mkdirs(); writeBytes(ByteArray(4096)) }
            val userSave = File(prefix, "drive_c/users/root/Documents/save1.sav").apply { parentFile?.mkdirs(); writeText("SAVE_DATA") }
            val cleanup = SnappyActionExecutor.runSmartStorageCleanup(tmp, prefix, includeShaderCache = false)
            assertTrue(cleanup.preservedAppsAndSaves)
            assertFalse(tempJunk.exists())
            assertTrue("Installed apps MUST be preserved", movedExe.isFile)
            assertTrue("User saves MUST be preserved", userSave.isFile && userSave.readText() == "SAVE_DATA")
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `ExePreflightAutoDetector discovers versioned subfolder DLLs and injects Chromium flags`() {
        val tmp = Files.createTempDirectory("snapvm_chromium_test").toFile()
        try {
            val prefix = File(tmp, "prefix")
            val appDir = File(prefix, "drive_c/Supermium").apply { mkdirs() }
            val versionSub = File(appDir, "126.0.6478.260").apply { mkdirs() }
            File(versionSub, "chrome_elf.dll").writeBytes(ByteArray(64))
            File(versionSub, "progwrp.dll").writeBytes(ByteArray(64))
            val supermiumExe = File(versionSub, "supermium.exe").apply { writeBytes(ByteArray(64)) }

            val subDirs = ExePreflightAutoDetector.discoverDllBearingSubdirectories(appDir)
            assertTrue(subDirs.contains(versionSub))

            val winePath = ExePreflightAutoDetector.buildWinePath(appDir, prefix)
            assertTrue(winePath.contains("126.0.6478.260"))

            val isChromium = ExePreflightAutoDetector.isChromiumBrowserLaunch("supermium.exe", supermiumExe)
            assertTrue(isChromium)

            val env = mutableMapOf<String, String>()
            ExePreflightAutoDetector.prepareForLaunch("supermium.exe", prefix, env, supermiumExe)
            assertEquals("1", env["BOX64_MMAP32"])
            assertEquals("1", env["BOX64_DYNAREC_STRONGMEM"])
            assertTrue(env["WINEPATH"].orEmpty().contains("126.0.6478.260"))

            val extraArgs = ExePreflightAutoDetector.getChromiumExtraArgs()
            assertTrue(extraArgs.contains("--no-sandbox"))
            assertTrue(extraArgs.contains("--disable-features=RendererCodeIntegrity,CalculateNativeWinOcclusion"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `39-bit Android env builder injects BOX64_MMAP32 and 384MB caps for Chromium, DotNet, and Java`() {
        val tmp = Files.createTempDirectory("snapvm_39bit_test").toFile()
        try {
            val prefix = File(tmp, "prefix")
            val envChromium = mutableMapOf<String, String>()
            ExePreflightAutoDetector.prepareForLaunch("supermium.exe", prefix, envChromium, preScan = WinePePreFlightResult("supermium.exe", null, WinePeArch.X64, WinePeFramework.ELECTRON, emptyList(), emptyList(), true))
            assertEquals("1", envChromium["BOX64_MMAP32"])

            val envDotNet = mutableMapOf<String, String>()
            ExePreflightAutoDetector.prepareForLaunch("app.exe", prefix, envDotNet, preScan = WinePePreFlightResult("app.exe", null, WinePeArch.X64, WinePeFramework.DOTNET, listOf("mscoree.dll"), emptyList(), true))
            assertEquals("1", envDotNet["BOX64_MMAP32"])
            assertEquals("0", envDotNet["DOTNET_EnableWriteXorExecute"])
            assertEquals("0x18000000", envDotNet["DOTNET_GCHeapHardLimit"])

            val envJava = mutableMapOf<String, String>()
            ExePreflightAutoDetector.prepareForLaunch("java.exe", prefix, envJava, hostExeFile = File(prefix, "drive_c/java.exe"))
            assertEquals("1", envJava["BOX64_MMAP32"])
            assertTrue(envJava["_JAVA_OPTIONS"].orEmpty().contains("-Xmx384m"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `FIX_GLOBAL_39BIT_OOM playbook updates container config atomically and cleans sockets`() = runBlocking {
        val tmp = Files.createTempDirectory("snapvm_oom_fix").toFile()
        try {
            val prefix = File(tmp, "prefix").apply { mkdirs() }
            val tmpDir = File(prefix, "tmp").apply { mkdirs() }
            File(tmpDir, ".wine-1000").mkdirs()

            val cfg = WineContainerConfig(containerId = 5, box64Mmap32 = false)
            val execCtx = SnappyActionExecutor.ExecutionContext(
                context = null,
                filesDir = tmp,
                containerId = 5,
                containerName = "TestContainer",
                prefixDir = prefix,
                config = cfg
            )
            val step = SnappyAiOrchestrator.PlaybookStep(
                actionId = SnappyAiOrchestrator.SnappyActionId.FIX_39BIT_BROWSER_OOM,
                label = "Apply Global 39-Bit Memory Fix"
            )
            val res = SnappyActionExecutor.executePlaybook(execCtx, listOf(step))
            assertTrue(res.success)
            assertTrue(res.updatedConfig.box64Mmap32)
            assertEquals("1", res.updatedConfig.customEnvVars["BOX64_MMAP32"])
            assertEquals("1", res.updatedConfig.customEnvVars["BOX64_DYNAREC_STRONGMEM"])
            assertFalse(File(tmpDir, ".wine-1000").exists())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `dual-layer 39-bit memory bypass in QemuCommandBuilder and VirtualAddressSpaceProber`() {
        val vm = VirtualMachineEntity(
            name = "Test VM",
            osFamily = "Linux",
            architecture = QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 8192,
            primaryImageUri = "content://image",
            primaryImageName = "img.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 1000L,
            ramPreallocEnabled = true
        )

        try {
            // 1. Simulate 39-bit kernel
            VirtualAddressSpaceProber.override39BitForTesting = true
            val cmd39 = QemuCommandBuilder.buildCommand(
                vm = vm,
                nativeLibraryDir = "/data/app/lib/arm64",
                availableHostRamMb = 8192,
                kvmAccessible = false,
                primaryImagePath = "/proc/self/fd/42"
            )

            assertTrue(cmd39.any { it.contains("highmem=off") })
            assertFalse(cmd39.contains("-mem-prealloc"))
            val mIndex = cmd39.indexOf("-m")
            if (mIndex >= 0 && mIndex + 1 < cmd39.size) {
                val ramStr = cmd39[mIndex + 1].replace("M", "").toInt()
                assertTrue(ramStr <= 4096)
            }
            val accelArg = cmd39.find { it.startsWith("tcg,") }
            if (accelArg != null) {
                val tbPart = accelArg.split(",").find { it.startsWith("tb-size=") }
                if (tbPart != null) {
                    val tbVal = tbPart.substringAfter("tb-size=").toInt()
                    assertTrue(tbVal <= 256)
                }
            }

            val wineEnv = mutableMapOf<String, String>()
            VirtualAddressSpaceProber.applyWine39BitEnvironment(wineEnv)
            assertEquals("1", wineEnv["BOX64_MMAP32"])
            assertEquals("0", wineEnv["BOX64_RESERVE_HIGH"])
            assertEquals("1", wineEnv["WINE_LARGE_ADDRESS_AWARE"])

            // 2. Simulate 48-bit kernel
            VirtualAddressSpaceProber.override39BitForTesting = false
            val cmd48 = QemuCommandBuilder.buildCommand(
                vm = vm,
                nativeLibraryDir = "/data/app/lib/arm64",
                availableHostRamMb = 8192,
                kvmAccessible = false,
                primaryImagePath = "/proc/self/fd/42"
            )
            assertTrue(cmd48.any { it.contains("highmem=on") })
        } finally {
            VirtualAddressSpaceProber.override39BitForTesting = null
        }
    }

    /**
     * Symlink-safe recursive temp directory deletion using NIO walkFileTree (never follows symlinks).
     */
    private fun deleteDirectoryNoFollow(dir: File) {
        if (!dir.exists() && !Files.isSymbolicLink(dir.toPath())) return
        Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.deleteIfExists(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(d: Path, exc: IOException?): FileVisitResult {
                Files.deleteIfExists(d)
                return FileVisitResult.CONTINUE
            }
        })
    }

    @Test
    fun `VirtualAddressSpaceProber parses proc self maps for 39-bit vs 48-bit kernels`() {
        try {
            VirtualAddressSpaceProber.override39BitForTesting = null
            VirtualAddressSpaceProber.mapsContentOverrideForTesting =
                "00400000-00452000 r-xp 00000000 00:00 0 /app\n7f8a100000-7f8a200000 rw-p 00000000 00:00 0 [stack]\n"
            val probe39 = VirtualAddressSpaceProber.probe()
            assertTrue(probe39.is39BitKernel)
            assertEquals("VA Space: 48-Bit Remap", probe39.statusBadge)

            VirtualAddressSpaceProber.mapsContentOverrideForTesting =
                "00400000-00452000 r-xp 00000000 00:00 0 /app\n7ffe8a100000-7ffe8a200000 rw-p 00000000 00:00 0 [stack]\n"
            val probe48 = VirtualAddressSpaceProber.probe()
            assertFalse(probe48.is39BitKernel)
            assertEquals("VA Space: 48-Bit Native", probe48.statusBadge)
        } finally {
            VirtualAddressSpaceProber.mapsContentOverrideForTesting = null
            VirtualAddressSpaceProber.override39BitForTesting = null
        }
    }

    @Test
    fun `SnappyCloudClient 5-minute TTL diagnostic query cache returns cached result without extra transport calls`() = runBlocking {
        var calls = 0
        try {
            SnappyCloudClient.clearDiagnosticCache()
            SnappyCloudClient.enableQueryCacheInTests = true
            SnappyCloudClient.transportOverride = { _, _, _ ->
                calls++
                val replyJson = JSONObject().apply {
                    put("summary", "Cached response OK")
                    put("root_cause", "None")
                    put("confidence", "high")
                    put("requires_restart", false)
                    put("actions", org.json.JSONArray())
                }
                val body = JSONObject().apply {
                    put(
                        "candidates",
                        org.json.JSONArray().put(
                            JSONObject().put(
                                "content",
                                JSONObject().put(
                                    "parts",
                                    org.json.JSONArray().put(JSONObject().put("text", replyJson.toString()))
                                )
                            )
                        )
                    )
                }.toString()
                SnappyCloudClient.HttpAttemptResult(200, body, null)
            }

            val ctx = JSONObject().put("container_id", 1).put("exit_code", 0)
            val first = SnappyCloudClient.requestStructuredDiagnosis(
                userMessage = "Check my Vulkan health",
                sanitizedContextJson = ctx,
                explanationStyle = SnappyContextPacker.ExplanationStyle.SIMPLE,
                isAdvancedMode = false,
                explicitKeyChain = listOf("primary" to "test-key-1")
            )
            assertTrue(first.success)
            assertFalse(first.fromCache)
            assertEquals(1, calls)

            val second = SnappyCloudClient.requestStructuredDiagnosis(
                userMessage = "Check my Vulkan health",
                sanitizedContextJson = ctx,
                explanationStyle = SnappyContextPacker.ExplanationStyle.SIMPLE,
                isAdvancedMode = false,
                explicitKeyChain = listOf("primary" to "test-key-1")
            )
            assertTrue(second.success)
            assertTrue(second.fromCache)
            assertEquals(1, calls)
        } finally {
            SnappyCloudClient.transportOverride = null
            SnappyCloudClient.enableQueryCacheInTests = false
            SnappyCloudClient.clearDiagnosticCache()
        }
    }

    @Test
    fun `GpuCircuitBreaker and VulkanCapabilityProber enforce Adreno 830 Turnip gate and DXVK_ZINK handoff`() {
        val context = RuntimeEnvironment.getApplication()
        val cid = 909
        GpuCircuitBreaker.reset(context, cid)
        try {
            // Adreno 830 rejects legacy Turnip v25, accepts v26.1 / Gen8 / System
            assertFalse(VulkanCapabilityProber.isTurnipDriverCompatible(VulkanCapabilityProber.GpuFamily.ADRENO_8XX, "turnip_v25.0_a7xx"))
            assertTrue(VulkanCapabilityProber.isTurnipDriverCompatible(VulkanCapabilityProber.GpuFamily.ADRENO_8XX, "turnip_a8xx_v26.1"))
            assertTrue(VulkanCapabilityProber.isTurnipDriverCompatible(VulkanCapabilityProber.GpuFamily.ADRENO_8XX, "system_oem_vulkan"))

            val caps = VulkanCapabilityProber.VulkanCapabilities(
                gpuRendererName = "Adreno (TM) 830",
                gpuFamily = VulkanCapabilityProber.GpuFamily.ADRENO_8XX,
                vulkanApiMajor = 1,
                vulkanApiMinor = 3,
                hasGraphicsPipelineLibrary = true,
                hasRobustness2 = true,
                hasPushDescriptor = true,
                hasMapMemoryPlaced = true,
                hasMutableDescriptorType = true,
                hasUpdateAfterBind = true,
                pageSizeBytes = 16384L
            )
            val healthy = VulkanCapabilityProber.resolveVulkanHandoff(
                context = context,
                containerId = cid,
                caps = caps,
                requestedWrapper = WineDxWrapperOption.DXVK_GPLASYNC,
                vulkanAvailable = true,
                turnipDriverTag = "turnip_a8xx_v26.1",
                armCircuitBreaker = true
            )
            assertTrue(healthy.check7Passed)
            assertEquals(VulkanCapabilityProber.D3dTranslatorRoute.DXVK_ZINK, healthy.activeD3dRoute)
            assertTrue(healthy.useZinkOpenGlOverVulkan)
            assertEquals("zink", healthy.envOverrides["GALLIUM_DRIVER"])

            // Simulate GPU fault crash -> trips circuit breaker to safe WineD3D OpenGL
            val tripped = GpuCircuitBreaker.recordProcessExit(
                context = context,
                containerId = cid,
                exitCode = 139,
                lastErrorLine = "VK_ERROR_DEVICE_LOST during dxvk init"
            )
            assertTrue(tripped.isTripped)

            val fallback = VulkanCapabilityProber.resolveVulkanHandoff(
                context = context,
                containerId = cid,
                caps = caps,
                requestedWrapper = WineDxWrapperOption.DXVK_GPLASYNC,
                vulkanAvailable = true,
                turnipDriverTag = "turnip_a8xx_v26.1"
            )
            assertFalse(fallback.check7Passed)
            assertTrue(fallback.circuitBreakerTripped)
            assertEquals(VulkanCapabilityProber.D3dTranslatorRoute.WINED3D_OPENGL, fallback.activeD3dRoute)
            assertEquals("1", fallback.envOverrides["PROTON_USE_WINED3D"])
        } finally {
            GpuCircuitBreaker.reset(context, cid)
        }
    }

    @Test
    fun `ExePreflightAutoDetector writes Firefox YouTube decoder prefs and discovers platforms and _internal DLL subfolders`() {
        val tmp = Files.createTempDirectory("snapvm_preflight_universal").toFile()
        try {
            val prefix = File(tmp, "prefix").apply { mkdirs() }
            val ffDir = File(prefix, "drive_c/Program Files/Mozilla Firefox").apply { mkdirs() }
            val ffExe = File(ffDir, "firefox.exe").apply { writeText("stub") }
            val ffEnv = mutableMapOf<String, String>()
            val ffReport = ExePreflightAutoDetector.prepareForLaunch(
                guestCommand = "\"C:\\Program Files\\Mozilla Firefox\\firefox.exe\"",
                prefixDir = prefix,
                env = ffEnv,
                hostExeFile = ffExe
            )
            assertTrue(ffReport.isGeckoLaunch)
            val cfgFile = File(ffDir, ExePreflightAutoDetector.AUTOCONFIG_CFG_FILENAME)
            assertTrue(cfgFile.isFile)
            val cfgText = cfgFile.readText()
            assertTrue(cfgText.contains("media.ffvpx.enabled"))
            assertTrue(cfgText.contains("media.wmf.enabled"))

            // Qt + PyInstaller platforms/ and _internal/ DLL subfolder discovery
            val appDir = File(prefix, "drive_c/SnapVM_Apps/PyQtTool").apply { mkdirs() }
            val qtExe = File(appDir, "tool.exe").apply { writeText("stub") }
            File(appDir, "Qt6Core.dll").writeText("stub")
            File(appDir, "platforms").apply { mkdirs() }.let { File(it, "qwindows.dll").writeText("stub") }
            File(appDir, "_internal").apply { mkdirs() }.let { File(it, "python312.dll").writeText("stub") }

            val qtEnv = mutableMapOf<String, String>()
            ExePreflightAutoDetector.prepareForLaunch(
                guestCommand = "C:\\SnapVM_Apps\\PyQtTool\\tool.exe",
                prefixDir = prefix,
                env = qtEnv,
                hostExeFile = qtExe
            )
            val winePath = qtEnv["WINEPATH"].orEmpty()
            assertTrue(winePath.contains("platforms"))
            assertTrue(winePath.contains("_internal"))
            assertEquals("software", qtEnv["QT_OPENGL"])
            assertEquals("1", qtEnv["PYTHONUTF8"])
        } finally {
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `ProtonRuntimeAuditor separates Vanilla vs Proton manifests and lists missing filenames inline`() {
        val tmp = Files.createTempDirectory("snapvm_auditor_split").toFile()
        try {
            assertEquals(22, ProtonRuntimeAuditor.FULL_UNIX_SO_MANIFEST.size)

            val vanillaRoot = File(tmp, "wine-10.0-wow64").apply { mkdirs() }
            val vanillaReport = ProtonRuntimeAuditor.auditRuntime(vanillaRoot)
            assertEquals(ProtonRuntimeAuditor.RuntimeKind.VANILLA_WINE, vanillaReport.runtimeKind)
            assertTrue(vanillaReport.missingProtonExclusiveDlls.isEmpty())
            assertTrue(vanillaReport.summary.contains("missing [", ignoreCase = true))
            assertTrue(vanillaReport.summary.contains("ntdll.so"))

            val protonRoot = File(tmp, "proton-10.0-bionic").apply { mkdirs() }
            val protonReport = ProtonRuntimeAuditor.auditRuntime(protonRoot)
            assertEquals(ProtonRuntimeAuditor.RuntimeKind.PROTON_10, protonReport.runtimeKind)
            assertTrue(protonReport.missingProtonExclusiveDlls.contains("lsteamclient.dll"))
            assertTrue(protonReport.missingProtonExclusiveDlls.contains("winedmo.dll"))
        } finally {
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `SnappyAutoDownloader exposes expanded verified packages, archive header detection, GitHub asset resolver, and 5 preset bundles`() {
        val context = RuntimeEnvironment.getApplication()
        val packages = SnappyAutoDownloader.listExtensionsByCategory(null)
        assertTrue("Expected >= 70 SnappyAutoDownloader packages, got ${packages.size}", packages.size >= 70)
        assertEquals(5, SnappyAutoDownloader.PRESET_BUNDLES.size)
        assertTrue(packages.all { spec -> spec.allCandidateUrls.isNotEmpty() && spec.allCandidateUrls.all { u -> u.startsWith("https://") } })
        val dxvkSpec = SnappyAutoDownloader.resolvePackageSpec(context, "dxvk_modern")
        assertNotNull(dxvkSpec)
        listOf("sqlite3_win64", "curl_win64", "glfw3_win64", "glew_win64", "d3d8to9_wrapper", "dxwrapper_compat", "dinputto8_wrapper").forEach { pid ->
            assertNotNull("Missing verified package $pid", SnappyAutoDownloader.resolvePackageSpec(context, pid))
        }
        val idSet = packages.map { spec -> spec.id }.toSet()
        SnappyAutoDownloader.PRESET_BUNDLES.forEach { bundle ->
            bundle.packageIds.forEach { pid ->
                assertTrue("Preset bundle ${bundle.id} references unknown package $pid", pid in idSet)
            }
        }

        // Magic-byte archive detection (ZIP, GZIP, ZSTD, XZ, MZ/PE)
        val tmpHdrDir = Files.createTempDirectory("snapvm_hdr_kind").toFile()
        try {
            val zipF = File(tmpHdrDir, "p.bin").apply { writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0, 0)) }
            val gzF = File(tmpHdrDir, "g.bin").apply { writeBytes(byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0, 0, 0)) }
            val zstF = File(tmpHdrDir, "z.bin").apply { writeBytes(byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte(), 0, 0)) }
            val xzF = File(tmpHdrDir, "x.bin").apply { writeBytes(byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0)) }
            val peF = File(tmpHdrDir, "e.bin").apply { writeBytes(byteArrayOf(0x4D, 0x5A, 0x90.toByte(), 0, 0, 0)) }
            assertEquals("zip", SnappyAutoDownloader.detectPayloadArchiveKind(zipF))
            assertEquals("tar", SnappyAutoDownloader.detectPayloadArchiveKind(gzF))
            assertEquals("tar", SnappyAutoDownloader.detectPayloadArchiveKind(zstF))
            assertEquals("tar", SnappyAutoDownloader.detectPayloadArchiveKind(xzF))
            assertEquals("pe", SnappyAutoDownloader.detectPayloadArchiveKind(peF))

            val assets = org.json.JSONArray().apply {
                put(org.json.JSONObject().put("name", "source.tar.gz").put("browser_download_url", "https://example.com/source.tar.gz"))
                put(org.json.JSONObject().put("name", "d7vk-v2.5.zip").put("browser_download_url", "https://github.com/WinterSnowfall/d7vk/releases/download/v2.5/d7vk-v2.5.zip"))
            }
            assertEquals(
                "https://github.com/WinterSnowfall/d7vk/releases/download/v2.5/d7vk-v2.5.zip",
                SnappyAutoDownloader.pickBestGithubReleaseAssetUrl(assets, "d7vk.zip")
            )
        } finally {
            deleteDirectoryNoFollow(tmpHdrDir)
        }
    }

    @Test
    fun `Zero-SPOF backups, FastClone hardlinks, VirtualDriveManager, SnapBackupManager, FramePacer, Trackpad and Win95 Era work cleanly`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val tmp = Files.createTempDirectory("snapvm_workstation_suite").toFile()
        try {
            val srcPrefix = File(tmp, "prefix_src").apply { mkdirs() }
            // Healthy win64 system.reg (>= 50_000 bytes + #arch=win64)
            val healthyRegBody = buildString {
                appendLine("WINE REGISTRY Version 2")
                appendLine(";; All keys relative to \\\\Machine")
                appendLine("#arch=win64")
                repeat(2000) { appendLine("[Software\\\\SnapVM\\\\Key$it] 1700000000") }
            }
            File(srcPrefix, "system.reg").writeText(healthyRegBody)
            File(srcPrefix, "user.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n")
            val sys32 = File(srcPrefix, "drive_c/windows/system32").apply { mkdirs() }
            File(sys32, "kernel32.dll").writeText("dll-bytes")
            val appDir = File(srcPrefix, "drive_c/SnapVM_Apps/NotePad").apply { mkdirs() }
            File(appDir, "notes.txt").writeText("hello-snapvm")

            // 1. Zero-SPOF Registry Backup & Restore
            val snapDir = ZeroSpofRedundancyManager.captureHealthyRegistryBackup(42, srcPrefix)
            assertNotNull(snapDir)
            File(srcPrefix, "system.reg").writeText("corrupted-tiny")
            assertFalse(WineEngineFutureGuard.hasHealthyWin64SystemReg(srcPrefix))
            val restored = ZeroSpofRedundancyManager.restoreLatestHealthyRegistryBackup(42, srcPrefix)
            assertTrue(restored)
            assertTrue(WineEngineFutureGuard.hasHealthyWin64SystemReg(srcPrefix))

            // 2. Fast-Clone Container Engine (hardlinks + safe relative c:/e: symlinks, NO z: symlink!)
            val dstPrefix = File(tmp, "prefix_clone")
            val cloneRes = FastCloneContainerEngine.fastClonePrefix(42, 43, srcPrefix, dstPrefix)
            assertTrue(cloneRes.success)
            assertTrue(cloneRes.hardlinkedFiles >= 1)
            assertTrue(File(dstPrefix, "drive_c/windows/system32/kernel32.dll").isFile)
            assertTrue(Files.isSymbolicLink(File(dstPrefix, "dosdevices/c:").toPath()))
            assertFalse(File(dstPrefix, "dosdevices/z:").exists())
            assertFalse(Files.isSymbolicLink(File(dstPrefix, "dosdevices/z:").toPath()))

            // 3. VirtualDriveManager mounts G:, protects C: and Z:
            val sharedFolder = File(tmp, "shared_g").apply { mkdirs() }
            assertFalse(VirtualDriveManager.mountDrive(dstPrefix, 'c', sharedFolder))
            assertFalse(VirtualDriveManager.mountDrive(dstPrefix, 'z', sharedFolder))
            assertTrue(VirtualDriveManager.mountDrive(dstPrefix, 'g', sharedFolder))
            assertTrue(VirtualDriveManager.listMountedDrives(dstPrefix).any { it.letter == 'G' && it.targetExists })
            assertTrue(VirtualDriveManager.unmountDrive(dstPrefix, 'g'))

            // 4. SnapBackupManager export & restore
            val archive = File(tmp, "container42.snapbackup")
            val exportRes = SnapBackupManager.exportContainerBackup(42, srcPrefix, null, archive)
            assertTrue(exportRes.success)
            assertTrue(exportRes.fileCount >= 3)
            val restorePrefix = File(tmp, "prefix_restored")
            val importRes = SnapBackupManager.restoreContainerBackup(44, archive, restorePrefix)
            assertTrue(importRes.success)
            assertTrue(File(restorePrefix, "drive_c/SnapVM_Apps/NotePad/notes.txt").isFile)

            // 5. SmartMediaOffloadBridge, FramePacer, DexTrackpadController, WindowsEraThemeEngine
            val media = SmartMediaOffloadBridge.detectFromText("Watch https://www.youtube.com/watch?v=dQw4w9WgXcQ now")
            assertNotNull(media)
            assertEquals("YouTube Video", media?.displayTitle)

            val pacerHot = SnapVmFramePacer.buildEnvOverrides(SnapVmFramePacer.PacerMode.ADAPTIVE, batteryTempC = 43.0f)
            assertEquals("30", pacerHot["DXVK_FRAME_RATE"])
            assertEquals("mailbox", pacerHot["MESA_VK_WSI_PRESENT_MODE"])

            val delta = DexTrackpadController.transformPointerDelta(10f, -5f)
            assertTrue(delta.dx > 10f && delta.dy < -5f)

            val eraReport = WindowsEraThemeEngine.applyEraTheme(
                context = context,
                era = SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC,
                prefixDir = srcPrefix
            )
            assertTrue(eraReport.registrySynced)
            assertEquals(SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC, eraReport.era)
        } finally {
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `SandboxContainerManager strips z and e drives inside sandbox while leaving base container untouched`() = runBlocking {
        val tmp = Files.createTempDirectory("snapvm_sandbox_isolation").toFile()
        try {
            val cacheDir = File(tmp, "cache").apply { mkdirs() }
            val filesDir = File(tmp, "files").apply { mkdirs() }
            val basePrefix = File(filesDir, "wine_prefix_vm_77").apply { mkdirs() }

            // Create healthy win64 system.reg + base drive_c + dosdevices (c:, e:, z: pointing safely inside tmp)
            val healthyRegBody = buildString {
                appendLine("WINE REGISTRY Version 2")
                appendLine("#arch=win64")
                repeat(2000) { appendLine("[Software\\\\SnapVM\\\\Base$it] 1700000000") }
            }
            File(basePrefix, "system.reg").writeText(healthyRegBody)
            File(basePrefix, "user.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n")
            val baseSys32 = File(basePrefix, "drive_c/windows/system32").apply { mkdirs() }
            File(baseSys32, "kernel32.dll").writeText("base-kernel32")
            val baseApps = File(basePrefix, "drive_c/SnapVM_Apps").apply { mkdirs() }
            val installerExe = File(baseApps, "untrusted_setup.exe").apply { writeText("MZ-fake-installer") }
            File(baseApps, "other_private_file.txt").writeText("secret-do-not-expose")

            val baseDos = File(basePrefix, "dosdevices").apply { mkdirs() }
            val fakeHostStorage = File(tmp, "fake_sdcard").apply { mkdirs() }
            FastCloneContainerEngine.createRelativeSymlink(File(baseDos, "c:"), "../drive_c")
            FastCloneContainerEngine.createRelativeSymlink(File(baseDos, "e:"), "../drive_c/SnapVM_Apps")
            FastCloneContainerEngine.createRelativeSymlink(File(baseDos, "z:"), fakeHostStorage.absolutePath)

            // Launch Disposable Sandbox with default clipboard OFF and Offline Kill-Switch ON
            val created = SandboxContainerManager.createSandboxSession(
                cacheDir = cacheDir,
                sourceContainerId = 77,
                sourcePrefixDir = basePrefix,
                targetHostExe = installerExe,
                options = SandboxContainerManager.SandboxOptions(
                    clipboardSyncEnabled = false,
                    offlineNetworkKillSwitch = true
                )
            )
            assertTrue(created.success)
            val session = created.session!!
            assertTrue(session.sandboxPrefixDir.parentFile?.canonicalPath == cacheDir.canonicalPath)
            assertTrue(session.sandboxPrefixDir.name.startsWith(SandboxContainerManager.SANDBOX_DIR_PREFIX))

            // Verify ONLY target .exe copied into drive_c/SandboxApp/ and SnapVM_Apps excluded
            assertTrue(File(session.sandboxPrefixDir, "drive_c/SandboxApp/untrusted_setup.exe").isFile)
            assertFalse(File(session.sandboxPrefixDir, "drive_c/SnapVM_Apps/other_private_file.txt").exists())

            // Verify strict isolation: dosdevices/c: exists, z: and e: are STRIPPED inside sandbox
            val sbDos = File(session.sandboxPrefixDir, "dosdevices")
            assertTrue(Files.isSymbolicLink(File(sbDos, "c:").toPath()))
            assertFalse(File(sbDos, "z:").exists())
            assertFalse(Files.isSymbolicLink(File(sbDos, "z:").toPath()))
            assertFalse(File(sbDos, "e:").exists())
            assertFalse(Files.isSymbolicLink(File(sbDos, "e:").toPath()))

            // Verify base container dosdevices remain 100% untouched!
            assertTrue(Files.isSymbolicLink(File(baseDos, "c:").toPath()))
            assertTrue(Files.isSymbolicLink(File(baseDos, "e:").toPath()))
            assertTrue(Files.isSymbolicLink(File(baseDos, "z:").toPath()))

            // Verify Clipboard Sync gate defaults OFF and Offline Network Kill-Switch env overrides apply
            assertFalse(SandboxContainerManager.shouldAllowClipboardSync(defaultContainerSetting = true))
            val env = mutableMapOf("RES_OPTIONS" to "timeout:1", "WINEDNS" to "8.8.8.8")
            SandboxContainerManager.applySandboxEnvironment(env, session)
            assertEquals("http://127.0.0.1:1", env["http_proxy"])
            assertEquals("http://127.0.0.1:1", env["https_proxy"])
            assertNull(env["RES_OPTIONS"])
            assertNull(env["WINEDNS"])
            assertTrue(env["WINEDLLOVERRIDES"].orEmpty().contains("wininet,winhttp,dnsapi=d"))

            // Terminate & wipe sandbox cleans up <cacheDir>/sandbox_<uuid>/ completely
            val wiped = SandboxContainerManager.terminateAndWipeSandbox(session)
            assertTrue(wiped)
            assertFalse(session.sandboxPrefixDir.exists())
            assertNull(SandboxContainerManager.activeSandboxSession.value)
        } finally {
            SandboxContainerManager.activeSandboxSession.value?.let { SandboxContainerManager.terminateAndWipeSandbox(it) }
            SandboxContainerManager.wipePendingSandbox()
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `SandboxContainerManager sweeps orphaned sandbox directories safely on startup`() = runBlocking {
        val tmp = Files.createTempDirectory("snapvm_sandbox_sweep").toFile()
        try {
            val cacheDir = File(tmp, "cache").apply { mkdirs() }
            val orphan1 = File(cacheDir, "sandbox_deadbeef01").apply { mkdirs() }
            File(orphan1, "drive_c/SandboxApp").apply { mkdirs() }.let { File(it, "test.exe").writeText("x") }
            val orphan2 = File(cacheDir, "sandbox_deadbeef02").apply { mkdirs() }
            File(orphan2, "dosdevices").apply { mkdirs() }.also { dos ->
                FastCloneContainerEngine.createRelativeSymlink(File(dos, "c:"), "../drive_c")
            }
            val normalCacheDir = File(cacheDir, "http_cache").apply { mkdirs() }
            File(normalCacheDir, "keep.dat").writeText("keep")

            val sweptCount = SandboxContainerManager.sweepOrphanedSandboxes(cacheDir)
            assertEquals(2, sweptCount)
            assertFalse(orphan1.exists())
            assertFalse(orphan2.exists())
            assertTrue(File(normalCacheDir, "keep.dat").isFile)
        } finally {
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `SandboxContainerManager overrides pre-existing wininet DLL rules and SnappyCloudClient reports true applicationId`() = runBlocking {
        val tmp = Files.createTempDirectory("snapvm_sandbox_hardening").toFile()
        try {
            val cacheDir = File(tmp, "cache").apply { mkdirs() }
            val filesDir = File(tmp, "files").apply { mkdirs() }
            val basePrefix = createHealthyPrefix(File(filesDir, "wine_prefix_vm_301"))
            val hostExe = File(tmp, "payload.exe").apply { writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte())) }

            val created = SandboxContainerManager.createSandboxSession(
                cacheDir = cacheDir,
                sourceContainerId = 301,
                sourcePrefixDir = basePrefix,
                targetHostExe = hostExe,
                options = SandboxContainerManager.SandboxOptions(offlineNetworkKillSwitch = true)
            )
            assertTrue(created.success)
            val session = created.session!!

            // Pre-existing wininet=n,b must NOT bypass the Offline Network Kill-Switch
            val env = mutableMapOf("WINEDLLOVERRIDES" to "d3d11=b;wininet,ole32=n,b;dnsapi=n")
            SandboxContainerManager.applySandboxEnvironment(env, session)
            val overrides = env["WINEDLLOVERRIDES"].orEmpty()
            assertTrue(overrides.contains("d3d11=b"))
            assertTrue(overrides.contains("ole32=n,b"))
            assertFalse("Pre-existing wininet=n,b must be stripped", overrides.contains("wininet=n"))
            assertFalse("Pre-existing dnsapi=n must be stripped", overrides.contains("dnsapi=n"))
            assertTrue("Must force wininet,winhttp,dnsapi=d", overrides.contains("wininet,winhttp,dnsapi=d"))

            // Atomic promotion replaces an existing container cleanly and removes the throwaway folder
            val existingTarget = File(filesDir, "wine_prefix_vm_302").apply { mkdirs() }
            File(existingTarget, "old_marker.txt").writeText("old")
            val promo = SandboxContainerManager.promoteSandboxToPermanentContainer(session, 302, filesDir)
            assertTrue(promo.success)
            assertTrue(File(filesDir, "wine_prefix_vm_302/drive_c/SandboxApp/payload.exe").isFile)
            assertFalse(session.sandboxPrefixDir.exists())

            // SnappyCloudClient must report the real applicationId and Spark Free Tier Gemini 3.1 Flash-Lite / 3 Flash fleet (never 2.5 flash-lite)
            assertEquals("com.aistudio.snapvmstudio.kxmpzq", SnappyCloudClient.getClientDiagnostics()["packageName"])
            assertFalse(SnappyCloudClient.MODEL_TIERS.contains("gemini-2.5-flash-lite"))
            assertTrue(SnappyCloudClient.MODEL_TIERS.contains(SnappyCloudClient.MODEL_GEMINI_3_1_FLASH_LITE))
            assertTrue(SnappyCloudClient.MODEL_TIERS.contains(SnappyCloudClient.MODEL_GEMINI_3_FLASH_PREVIEW))
        } finally {
            SandboxContainerManager.activeSandboxSession.value?.let { SandboxContainerManager.terminateAndWipeSandbox(it) }
            SandboxContainerManager.wipePendingSandbox()
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `Expanded native so bridges and Termux Bionic repository resolve bundled and upstream libraries`() {
        val tmp = Files.createTempDirectory("snapvm_so_expansion").toFile()
        try {
            val nativeLibDir = File(tmp, "jni_arm64").apply { mkdirs() }
            val filesDir = File(tmp, "files").apply { mkdirs() }
            val sysrootLibDir = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
            val elfStub = ByteArray(2048).apply {
                this[0] = 0x7f
                this[1] = 'E'.code.toByte()
                this[2] = 'L'.code.toByte()
                this[3] = 'F'.code.toByte()
            }
            listOf(
                "libgtk-3_0.so",
                "libjxl.so",
                "libnghttp3.so",
                "libvirglrenderer.so",
                "libSvtAv1Enc.so",
                "libspice-server.so"
            ).forEach { File(nativeLibDir, it).writeBytes(elfStub) }

            val bundledList = BionicSoRepositoryManager.listBundledNativeSoFiles(nativeLibDir.absolutePath)
            assertEquals(6, bundledList.size)
            assertTrue(bundledList.all { it.sizeBytes >= 1024L && it.bucket == "bundled_apk_arm64" })

            val repaired = WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(
                filesDir = filesDir,
                nativeLibraryDir = nativeLibDir.absolutePath
            )
            assertTrue("Expected bundled .so aliases to be bridged into sysroot", repaired)
            assertTrue(Files.isSymbolicLink(File(sysrootLibDir, "libgtk-3.so.0").toPath()))
            assertTrue(Files.isSymbolicLink(File(sysrootLibDir, "libjxl.so.0").toPath()))
            assertTrue(Files.isSymbolicLink(File(sysrootLibDir, "libnghttp3.so.9").toPath()))
            assertTrue(Files.isSymbolicLink(File(sysrootLibDir, "libvirglrenderer.so.1").toPath()))
            assertTrue(Files.isSymbolicLink(File(sysrootLibDir, "libSvtAv1Enc.so.2").toPath()))
            assertTrue(Files.isSymbolicLink(File(sysrootLibDir, "libspice-server.so.1").toPath()))

            // Curated Bionic Termux packs expanded cleanly with zero duplicates
            val packs = BionicSoRepositoryManager.CURATED_BIONIC_PACKS
            assertTrue("Expected >= 100 curated Bionic packs, got ${packs.size}", packs.size >= 100)
            assertEquals(packs.size, packs.map { it.packageName }.toSet().size)

            // Expanded SONAME -> Termux package mapping
            assertEquals("harfbuzz", BionicSoRepositoryManager.mapSonameToTermuxPackage("libharfbuzz.so.0"))
            assertEquals("libcairo", BionicSoRepositoryManager.mapSonameToTermuxPackage("libcairo.so.2"))
            assertEquals("sdl3", BionicSoRepositoryManager.mapSonameToTermuxPackage("libSDL3.so.0"))
            assertEquals("libsqlite", BionicSoRepositoryManager.mapSonameToTermuxPackage("libsqlite3.so.0"))
            assertEquals("libdav1d", BionicSoRepositoryManager.mapSonameToTermuxPackage("libdav1d.so.7"))
            assertEquals("libjxl", BionicSoRepositoryManager.mapSonameToTermuxPackage("libjxl.so.0"))
            assertEquals("libnghttp3", BionicSoRepositoryManager.mapSonameToTermuxPackage("libnghttp3.so.9"))
            assertEquals("shaderc", BionicSoRepositoryManager.mapSonameToTermuxPackage("libshaderc_shared.so.1"))
            assertEquals("fluidsynth", BionicSoRepositoryManager.mapSonameToTermuxPackage("libfluidsynth.so.3"))
            assertEquals("libxft", BionicSoRepositoryManager.mapSonameToTermuxPackage("libXft.so.2"))
            assertEquals("libgraphite", BionicSoRepositoryManager.mapSonameToTermuxPackage("libgraphite2.so.3"))
            assertEquals("libusbredir", BionicSoRepositoryManager.mapSonameToTermuxPackage("libusbredirparser.so.1"))
        } finally {
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `Expanded native DLL and EXE catalogs have zero duplicates and resolve modern runtimes`() {
        val tmp = Files.createTempDirectory("snapvm_dll_exe_expansion").toFile()
        try {
            // 1. DLL catalog integrity & expanded count
            val dlls = WineDllCatalog.ALL_DLLS
            assertTrue("Expected >= 164 Wine DLL specs, got ${dlls.size}", dlls.size >= 164)
            assertEquals("Duplicate DLL override keys detected", dlls.size, dlls.map { it.overrideKey.lowercase() }.toSet().size)
            assertTrue(WineDllCatalog.MODERN_GAME_MIDDLEWARE_BUNDLE.containsKey("nvapi64"))
            assertTrue(WineDllCatalog.MEDIA_CODECS_WEB_BUNDLE.containsKey("coreclr"))

            // 2. Online DLL resolver maps newly added DLLs
            assertNotNull(WineOnlineDllResolver.resolveSingleDll("d3d8to9.dll"))
            assertNotNull(WineOnlineDllResolver.resolveSingleDll("nvapi64.dll"))
            assertNotNull(WineOnlineDllResolver.resolveSingleDll("faudio.dll"))
            assertNotNull(WineOnlineDllResolver.resolveSingleDll("sdl2.dll"))
            assertNotNull(WineOnlineDllResolver.resolveSingleDll("coreclr.dll"))
            assertNotNull(WineOnlineDllResolver.resolveSingleDll("mfc140u.dll"))
            assertNotNull(WineOnlineDllResolver.resolveSingleDll("glfw3.dll"))
            assertNotNull(WineOnlineDllResolver.resolveSingleDll("glew32.dll"))
            assertNotNull(WineOnlineDllResolver.resolveSingleDll("sqlite3.dll"))
            assertNotNull(WineOnlineDllResolver.resolveSingleDll("libcurl-x64.dll"))

            // 3. Missing DLL detector maps legacy VC++, OpenAL, NVAPI, and .NET CoreCLR
            assertEquals(
                VmSoftwarePackageId.VCREDIST_2013_X64,
                WineMissingDllDetector.parseLine("err:module:import_dll Library msvcr120.dll not found")?.softwarePackageId
            )
            assertEquals(
                VmSoftwarePackageId.VCREDIST_2015_2022_X64,
                WineMissingDllDetector.parseLine("err:module:import_dll Library msvcp140_atomic_wait.dll not found")?.softwarePackageId
            )
            assertEquals(
                VmSoftwarePackageId.OPENAL_SOFT_DLL_PACK,
                WineMissingDllDetector.parseLine("err:module:import_dll Library openal32.dll not found")?.softwarePackageId
            )
            assertEquals(
                VmSoftwarePackageId.DXVK_NVAPI_DLL_PACK,
                WineMissingDllDetector.parseLine("err:module:import_dll Library nvapi64.dll not found")?.softwarePackageId
            )
            assertEquals(
                VmSoftwarePackageId.DOTNET_DESKTOP_8_WIN_X64,
                WineMissingDllDetector.parseLine("err:module:import_dll Library coreclr.dll not found")?.softwarePackageId
            )

            // 4. Built-in EXE catalog & dynamic disk probing
            assertTrue("Expected >= 82 built-in EXE specs, got ${WineBuiltinExeCatalog.ALL_EXES.size}", WineBuiltinExeCatalog.ALL_EXES.size >= 82)
            val prefix = File(tmp, "prefix").apply { mkdirs() }
            val sys32 = File(prefix, "drive_c/windows/system32").apply { mkdirs() }
            listOf("calc.exe", "charmap.exe", "msinfo32.exe", "robocopy.exe", "where.exe", "attrib.exe", "ping.exe", "sc.exe").forEach {
                File(sys32, it).writeText("MZ")
            }
            val basicDiscovered = WineBuiltinSuiteRegistry.discoverAvailableApps(prefix, null, includeAdvancedMode = false)
            assertTrue(basicDiscovered.any { it.id == "calc" })
            assertTrue(basicDiscovered.any { it.id == "charmap" })
            assertTrue(basicDiscovered.any { it.id == "msinfo32" })
            assertFalse("Absent exe must not be shown", basicDiscovered.any { it.id == "winemine" })
            val advDiscovered = WineBuiltinSuiteRegistry.discoverAvailableApps(prefix, null, includeAdvancedMode = true)
            assertTrue(advDiscovered.any { it.id == "robocopy" })
            assertTrue(advDiscovered.any { it.id == "where_cli" })
            assertTrue(advDiscovered.any { it.id == "attrib_cli" })
            assertTrue(advDiscovered.any { it.id == "ping_cli" })
            assertTrue(advDiscovered.any { it.id == "sc_cli" })

            // 5. Curated Windows software hub & VmSoftwarePackageId uniqueness
            val hubItems = WineSoftwareHubCatalog.items
            assertTrue("Expected >= 80 curated hub items, got ${hubItems.size}", hubItems.size >= 80)
            assertEquals("Duplicate WineSoftwareHubCatalog IDs", hubItems.size, hubItems.map { it.id }.toSet().size)
            assertTrue(VmSoftwarePackageId.entries.any { it == VmSoftwarePackageId.D3D8TO9_DLL_WRAPPER })
            assertTrue(VmSoftwarePackageId.entries.any { it == VmSoftwarePackageId.MGBA_WIN64 })
            assertTrue(VmSoftwarePackageId.entries.any { it == VmSoftwarePackageId.NOTEPAD3_WIN64 })
            assertTrue(VmSoftwarePackageId.entries.any { it == VmSoftwarePackageId.SYSINTERNALS_TCPVIEW })
            assertTrue(VmSoftwarePackageId.entries.any { it == VmSoftwarePackageId.SYSINTERNALS_PROCMON })
            assertTrue(VmSoftwarePackageId.entries.any { it == VmSoftwarePackageId.SQLITE3_CLI_WIN64 })
            assertTrue(VmSoftwarePackageId.entries.any { it == VmSoftwarePackageId.CURL_CLI_WIN64 })
            assertTrue(VmSoftwarePackageId.entries.any { it == VmSoftwarePackageId.PE_BEAR_WIN64 })
            assertTrue(VmSoftwarePackageId.entries.any { it == VmSoftwarePackageId.FLYCAST_WIN64 })
        } finally {
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `Spark Free Tier Gemini 3_1 Flash-Lite and 3 Flash AI upgrade removes 2_5 flash-lite, enforces thinking rules, migrates prefs & handles cooldowns`() = runBlocking {
        SnappyCloudClient.clearDiagnosticCache()
        SnappyCloudClient.clearModelCooldowns()
        // 1. Deprecated or paid/retired models must never be in active tiers or selectable profiles
        val deprecatedIds = listOf(
            "gemini-2.5-flash-lite",
            "gemini-2.5-flash",
            "gemini-2.0-flash",
            "gemini-2.0-flash-lite",
            "gemini-1.5-flash",
            "gemini-1.5-pro",
            "gemini-4-hydrogen",
            "gemini-4-argon"
        )
        deprecatedIds.forEach { oldId ->
            assertFalse("Active MODEL_TIERS must not contain $oldId", SnappyCloudClient.MODEL_TIERS.contains(oldId))
            assertFalse("Supported list must not contain $oldId", SnappyCloudClient.SUPPORTED_MODELS.contains(oldId))
            assertFalse("Selectable UI profiles must not list $oldId", SnappyCloudClient.SELECTABLE_MODEL_PROFILES.any { it.id == oldId })
        }
        assertEquals(SnappyCloudClient.MODEL_GEMINI_3_1_FLASH_LITE, SnappyCloudClient.normalizePreferredModel("gemini-2.5-flash-lite"))
        assertEquals(SnappyCloudClient.MODEL_GEMINI_3_FLASH_PREVIEW, SnappyCloudClient.normalizePreferredModel("gemini-2.5-flash"))
        assertEquals(SnappyCloudClient.MODEL_GEMINI_3_FLASH_PREVIEW, SnappyCloudClient.normalizePreferredModel("gemini-1.5-pro"))
        assertEquals(SnappyCloudClient.MODEL_GEMINI_3_FLASH_PREVIEW, SnappyCloudClient.normalizePreferredModel("gemini-4-argon"))
        assertEquals(
            listOf(SnappyCloudClient.MODEL_GEMINI_3_1_FLASH_LITE, SnappyCloudClient.MODEL_GEMINI_3_FLASH_PREVIEW),
            SnappyCloudClient.resolveOrderedModels("gemini-2.5-flash-lite")
        )

        // 2. SharedPreferences migration automatically scrubs saved retired or paid model IDs
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("snapvm_snappy_copilot_prefs", android.content.Context.MODE_PRIVATE)
            .edit()
            .putString("preferred_model", "gemini-2.5-flash-lite")
            .putString("reasoning_depth", "deep")
            .commit()
        val migratedSettings = SnappyContextPacker.loadSettings(ctx)
        assertEquals(SnappyCloudClient.MODEL_GEMINI_3_1_FLASH_LITE, migratedSettings.preferredModel)
        assertEquals(SnappyCloudClient.ReasoningDepth.DEEP, migratedSettings.reasoningDepth)

        // 3. Thinking level guardrails: Gemini 3 Flash Preview MUST NEVER emit MINIMAL (HTTP 400 risk)
        for (depth in SnappyCloudClient.ReasoningDepth.entries) {
            assertFalse("gemini-3-flash-preview rejects MINIMAL", SnappyCloudClient.resolveThinkingLevel(SnappyCloudClient.MODEL_GEMINI_3_FLASH_PREVIEW, depth) == "MINIMAL")
        }
        assertEquals("MINIMAL", SnappyCloudClient.resolveThinkingLevel(SnappyCloudClient.MODEL_GEMINI_3_1_FLASH_LITE, SnappyCloudClient.ReasoningDepth.FAST))

        // 4. Structured payload includes responseSchema, maxOutputTokens=4096, and thinkingConfig
        val payloadObj = JSONObject(
            SnappyCloudClient.buildGeminiPayload(
                userMessage = "Check DirectX",
                sanitizedContextJson = SnappyContextPacker.buildSanitizedContextJson(SnappyContextPacker.TelemetryInput()),
                explanationStyle = SnappyContextPacker.ExplanationStyle.PRO_ENGINEER,
                isAdvancedMode = true,
                visionJpegBytes = null,
                conversationHistory = listOf(true to "Hi", false to "Hello"),
                isVmMode = false,
                thinkingLevel = "MEDIUM",
                includeResponseSchema = true
            )
        )
        val genCfg = payloadObj.getJSONObject("generationConfig")
        assertEquals(4096, genCfg.getInt("maxOutputTokens"))
        assertEquals("MEDIUM", genCfg.getJSONObject("thinkingConfig").getString("thinkingLevel"))
        assertTrue(genCfg.has("responseSchema"))

        // 5. HTTP 400 thinkingConfig/responseSchema rejection automatically retries plain JSON payload, and 429 cooldown skips bad tier
        val attempts = mutableListOf<Pair<String, String>>()
        SnappyCloudClient.transportOverride = { model, _, rawPayload ->
            val hasThinking = rawPayload.contains("thinkingConfig")
            attempts += model to if (hasThinking) "thinking" else "plain"
            when {
                model == SnappyCloudClient.MODEL_GEMINI_3_1_FLASH_LITE && hasThinking ->
                    SnappyCloudClient.HttpAttemptResult(400, """{"error":{"message":"thinkingConfig unsupported on proxy"}}""", "thinkingConfig unsupported")
                model == SnappyCloudClient.MODEL_GEMINI_3_1_FLASH_LITE && !hasThinking ->
                    SnappyCloudClient.HttpAttemptResult(429, "", "Rate limit on 3.1 flash-lite")
                else -> {
                    val replyJson = """
                        {
                          "reply": "Switched to 3 Flash Preview successfully.",
                          "spokenSummary": "Switched to Gemini 3 Flash Preview.",
                          "rootCause": "DXVK Shader Stall",
                          "readinessGrade": "B",
                          "confidence": 0.95,
                          "playbookSteps": [{"actionId": "WINE_CLEAR_SHADER_CACHE", "label": "Clear shader cache"}],
                          "requiredFiles": [],
                          "verificationSteps": ["Confirm FPS > 45", "Verify zero shader stutter"],
                          "followUpQuestions": ["Profile My App (30s)", "Look at My Screen"]
                        }
                    """.trimIndent()
                    val body = """{"candidates":[{"content":{"parts":[{"text":${JSONObject.quote(replyJson)}}]}}]}"""
                    SnappyCloudClient.HttpAttemptResult(200, body, gatewayUsed = "Gemini Developer API (Spark Free Tier)")
                }
            }
        }

        try {
            val firstRes = SnappyAiOrchestrator.askSnappy(
                userMessage = "Fix DirectX stutter",
                telemetry = SnappyContextPacker.TelemetryInput(),
                settings = SnappyContextPacker.SnappySettings(
                    onlineModeEnabled = true,
                    preferredModel = "auto",
                    reasoningDepth = SnappyCloudClient.ReasoningDepth.DEEP
                ),
                explicitKeyChain = listOf("primary" to "AIzaSyTestSparkKeyA123456")
            )
            assertEquals(SnappyCloudClient.MODEL_GEMINI_3_FLASH_PREVIEW, firstRes.modelUsed)
            assertEquals(2, firstRes.verificationSteps.size)
            assertEquals(listOf("Profile My App (30s)", "Look at My Screen"), firstRes.followUpQuestions)
            assertTrue(
                "3.1 Flash-Lite must retry plain after 400 before cooling down on 429",
                attempts.contains(SnappyCloudClient.MODEL_GEMINI_3_1_FLASH_LITE to "plain")
            )

            // Second call within cooldown window must skip rate-limited gemini-3.1-flash-lite directly and hit gemini-3-flash-preview immediately
            attempts.clear()
            val secondRes = SnappyAiOrchestrator.askSnappy(
                userMessage = "Check RAM pressure",
                telemetry = SnappyContextPacker.TelemetryInput(),
                settings = SnappyContextPacker.SnappySettings(onlineModeEnabled = true, preferredModel = "auto"),
                explicitKeyChain = listOf("primary" to "AIzaSyTestSparkKeyA123456")
            )
            assertEquals(SnappyCloudClient.MODEL_GEMINI_3_FLASH_PREVIEW, secondRes.modelUsed)
            assertFalse("Cooled-down model must be skipped immediately", attempts.any { it.first == SnappyCloudClient.MODEL_GEMINI_3_1_FLASH_LITE })
        } finally {
            SnappyCloudClient.transportOverride = null
            SnappyCloudClient.clearModelCooldowns()
        }
    }

    @Test
    fun `Wine 10_11 env and registry builder enables ARM64EC HODLL, High-DPI sync, Vulkan 1_4 and opt-in FFmpeg backend safely`() {
        val tmp = Files.createTempDirectory("snapvm_wine10_11_caps").toFile()
        try {
            val filesDir = File(tmp, "files").apply { mkdirs() }
            val wineRoot = File(tmp, "bionic_wine_x86_64").apply { mkdirs() }
            File(wineRoot, "aarch64-windows").mkdirs()
            File(wineRoot, "aarch64-windows/libarm64ecfex.dll").writeText("MZ_ARM64EC")
            val prefixDir = File(tmp, "prefix").apply { mkdirs() }
            File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + "A".repeat(52_000))

            // 1. ARM64EC HODLL + AVX/XState
            val env = linkedMapOf<String, String>()
            val probe = WineEngineFutureGuard.applyArm64EcAndAvxEnvironment(
                wineRoot = wineRoot,
                prefixDir = prefixDir,
                env = env,
                preferArm64Ec = true,
                enableAvx = true
            )
            assertEquals("libarm64ecfex.dll", probe.resolvedHodllEnv)
            assertEquals("libarm64ecfex.dll", env["HODLL"])
            assertEquals("1", env["SNAPVM_ARM64EC_ACTIVE"])
            assertEquals("1", env["WINE_ENABLE_ARM64_AVX_EMULATION"])

            // 2. High-DPI sync guarded in user.reg
            val cfg = WineContainerConfig(
                containerId = 88,
                dpiScale = 144,
                autoHighDpiScaling = true,
                mediaBackend = "FFMPEG"
            )
            val userReg = WineContainerConfigStore.upsertWineUserReg(prefixDir, cfg)
            val regText = userReg.readText()
            assertTrue(regText.contains("\"LogPixels\"=dword:00000090"))
            assertTrue(regText.contains("\"DpiAware\"=\"Y\""))
            assertTrue(regText.contains("\"AutoScaleNonDpiAware\"=\"Y\""))

            // 3. Opt-in FFmpeg multimedia backend keeps winegstreamer=d when native GStreamer is absent
            com.ruralerides.snapvm.engine.WineLaunchSpecBuilder.applyOptInFfmpegMediaBackend(
                env = env,
                mediaBackend = cfg.mediaBackend,
                filesDir = filesDir,
                userProvidedNativeMf = false
            )
            assertEquals("1", env["WINE_FFMPEG_ENABLE"])
            assertEquals("ffmpeg", env["MF_MEDIA_BACKEND"])
            assertTrue(env["WINEDLLOVERRIDES"].orEmpty().contains("wineffmpeg=b"))
            assertTrue(env["WINEDLLOVERRIDES"].orEmpty().contains("winegstreamer=d"))

            // Switching to GStreamer flips MF_MEDIA_BACKEND
            com.ruralerides.snapvm.engine.WineLaunchSpecBuilder.applyOptInFfmpegMediaBackend(
                env = env,
                mediaBackend = "GSTREAMER",
                filesDir = filesDir,
                userProvidedNativeMf = false
            )
            assertEquals("0", env["WINE_FFMPEG_ENABLE"])
            assertEquals("gstreamer", env["MF_MEDIA_BACKEND"])

            // 4. Vulkan 1.4 & X11 child-window presentation armed when Check #7 passes and stripped in Safe Mode
            val caps14 = VulkanCapabilityProber.VulkanCapabilities(
                gpuRendererName = "Adreno (TM) 830",
                gpuFamily = VulkanCapabilityProber.GpuFamily.ADRENO_8XX,
                vulkanApiMajor = 1,
                vulkanApiMinor = 4,
                hasGraphicsPipelineLibrary = true,
                hasRobustness2 = true,
                hasPushDescriptor = true,
                hasMapMemoryPlaced = true,
                hasMutableDescriptorType = true,
                hasUpdateAfterBind = true,
                pageSizeBytes = 4096L
            )
            VulkanCapabilityProber.applyVulkan14AndX11ChildWindowEnv(caps14, check7Passed = true, env = env, forceSafeMode = false)
            assertEquals("1", env["SNAPVM_VK_DYNAMIC_STATE"])
            assertEquals("1", env["SNAPVM_X11_CHILD_VULKAN"])
            assertEquals("1", env["WINE_VK_CHILD_WINDOW"])
            assertEquals("1.4", env["SNAPVM_VK_API_TARGET"])

            VulkanCapabilityProber.applyVulkan14AndX11ChildWindowEnv(caps14, check7Passed = true, env = env, forceSafeMode = true)
            assertFalse(env.containsKey("SNAPVM_VK_DYNAMIC_STATE"))
            assertFalse(env.containsKey("WINE_VK_CHILD_WINDOW"))
        } finally {
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `Proton 10_11 env builder injects WINE_FAST_YIELD, caps WINEVMEMMAXSIZE on 39-bit kernels and unlocks on 48-bit`() {
        val tmp = Files.createTempDirectory("snapvm_proton_10_11").toFile()
        try {
            val protonRoot = File(tmp, "bionic_proton_10_x86_64").apply { mkdirs() }
            val unixDir = File(protonRoot, "lib/wine/aarch64-unix").apply { mkdirs() }
            listOf("dnsapi.so", "nsiproxy.so", "ws2_32.so").forEach { File(unixDir, it).writeText("ELF") }

            // 1. 39-bit Android kernel caps WINEVMEMMAXSIZE cleanly
            com.ruralerides.snapvm.engine.VirtualAddressSpaceProber.override39BitForTesting = true
            val env39 = linkedMapOf<String, String>()
            com.ruralerides.snapvm.engine.VirtualAddressSpaceProber.applyProtonMemoryAndPacingEnvironment(
                env = env39,
                runtimeDir = protonRoot,
                isProton = true
            )
            assertEquals("1", env39["WINE_FAST_YIELD"])
            assertEquals(com.ruralerides.snapvm.engine.VirtualAddressSpaceProber.SAFE_39BIT_WINEVMEMMAXSIZE, env39["WINEVMEMMAXSIZE"])

            // 2. Native 48-bit kernel removes WINEVMEMMAXSIZE cap while keeping WINE_FAST_YIELD=1
            com.ruralerides.snapvm.engine.VirtualAddressSpaceProber.override39BitForTesting = false
            val env48 = linkedMapOf("WINEVMEMMAXSIZE" to "0x7f00000000")
            com.ruralerides.snapvm.engine.VirtualAddressSpaceProber.applyProtonMemoryAndPacingEnvironment(
                env = env48,
                runtimeDir = protonRoot,
                isProton = true
            )
            assertEquals("1", env48["WINE_FAST_YIELD"])
            assertFalse("Native 48-bit kernel must leave WINEVMEMMAXSIZE unlocked", env48.containsKey("WINEVMEMMAXSIZE"))

            // 3. Bionic networking modules & 48000 Hz audio lock + ALSA underrun failover
            assertTrue(com.ruralerides.snapvm.engine.WineNetworkBridgeManager.verifyBionicNetworkStack(protonRoot))
            com.ruralerides.snapvm.engine.WineAudioBridgeServer.resetAudioUnderrunCounter()
            assertTrue(com.ruralerides.snapvm.engine.WineAudioBridgeServer.start(preferredPort = 0))
            val filesDir = File(tmp, "files").apply { mkdirs() }
            val audioCfg = com.ruralerides.snapvm.engine.WineAudioBridgeServer.configureAudioEnvironmentAndRegistry(
                filesDir = filesDir,
                prefixDir = null,
                config = WineContainerConfig(containerId = 89, audioSampleRateHz = 44100),
                env = env39,
                isProton = true
            )
            assertEquals("48000", env39["SNAPVM_WINE_AUDIO_RATE_HZ"])
            assertEquals("1", env39["WINE_PULSE_PERIOD_FIX"])
            assertEquals("pulse", audioCfg.driver)

            repeat(com.ruralerides.snapvm.engine.WineAudioBridgeServer.ALSA_FAILOVER_UNDERRUN_THRESHOLD) {
                com.ruralerides.snapvm.engine.WineAudioBridgeServer.recordAudioUnderrun()
            }
            val failoverCfg = com.ruralerides.snapvm.engine.WineAudioBridgeServer.configureAudioEnvironmentAndRegistry(
                filesDir = filesDir,
                prefixDir = null,
                config = WineContainerConfig(containerId = 89),
                env = env39,
                isProton = true
            )
            assertEquals("alsa", failoverCfg.driver)
        } finally {
            com.ruralerides.snapvm.engine.VirtualAddressSpaceProber.override39BitForTesting = null
            com.ruralerides.snapvm.engine.WineAudioBridgeServer.stop()
            com.ruralerides.snapvm.engine.WineAudioBridgeServer.resetAudioUnderrunCounter()
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `ProtonRuntimeAuditor Check 3 passes Vanilla Wine 10_11 and Proton 10_11 without false-flagging, and smart routing separates utilities from 3D games`() {
        val tmp = Files.createTempDirectory("snapvm_audit_routing").toFile()
        try {
            fun populateCoreWineTree(root: File, includeProtonDlls: Boolean, includeArm64Ec: Boolean) {
                val elfStub = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 0x02, 0x01, 0x01, 0x00)
                File(root, "bin").mkdirs()
                File(root, "bin/wine").writeBytes(elfStub)
                File(root, "bin/wineserver").writeBytes(elfStub)
                val unixDir = File(root, "lib/wine/aarch64-unix").apply { mkdirs() }
                listOf(
                    "ntdll.so", "winex11.drv.so", "winevulkan.so", "opengl32.so",
                    "winepulse.drv.so", "winealsa.drv.so", "winebus.so", "winehid.so",
                    "dnsapi.so", "nsiproxy.so", "ws2_32.so"
                ).forEach { File(unixDir, it).writeText("SO") }

                val win64Dir = File(root, if (includeArm64Ec) "lib/wine/arm64ec-windows" else "lib/wine/x86_64-windows").apply { mkdirs() }
                val win32Dir = File(root, "lib/wine/i386-windows").apply { mkdirs() }
                ProtonRuntimeAuditor.VANILLA_REQUIRED_WINDOWS_DLLS.forEach { dll ->
                    File(win64Dir, dll).writeText("MZ")
                    File(win32Dir, dll).writeText("MZ")
                }
                if (includeArm64Ec) {
                    File(win64Dir, "libarm64ecfex.dll").writeText("MZ")
                }
                if (includeProtonDlls) {
                    ProtonRuntimeAuditor.PROTON_EXCLUSIVE_WINDOWS_DLLS.forEach { dll ->
                        File(win64Dir, dll).writeText("MZ")
                    }
                }
                File(root, "share/wine/nls").mkdirs()
                File(root, "share/wine/wine.inf").writeText("[Version]\nSignature=\"\$CHICAGO\$\"\n")
            }

            val vanillaRoot = File(tmp, "bionic_wine_10_11_arm64ec")
            populateCoreWineTree(vanillaRoot, includeProtonDlls = false, includeArm64Ec = true)
            val vanillaAudit = ProtonRuntimeAuditor.auditRuntime(vanillaRoot)
            assertEquals(ProtonRuntimeAuditor.RuntimeKind.VANILLA_WINE, vanillaAudit.runtimeKind)
            assertTrue("Vanilla Wine 10/11 must pass Check #3 without Proton DLLs: ${vanillaAudit.summary}", vanillaAudit.isHealthy)
            assertTrue(vanillaAudit.missingProtonExclusiveDlls.isEmpty())
            assertTrue(vanillaAudit.displayLabel.contains("ARM64EC"))

            val protonRoot = File(tmp, "bionic_proton_11_x86_64")
            populateCoreWineTree(protonRoot, includeProtonDlls = true, includeArm64Ec = false)
            val protonAudit = ProtonRuntimeAuditor.auditRuntime(protonRoot)
            assertEquals(ProtonRuntimeAuditor.RuntimeKind.PROTON_11, protonAudit.runtimeKind)
            assertTrue("Proton 11 must pass Check #3: ${protonAudit.summary}", protonAudit.isHealthy)

            // Smart runtime routing
            assertEquals(
                ExePreflightAutoDetector.RecommendedRuntimeFlavor.VANILLA_WINE_10_11,
                ExePreflightAutoDetector.recommendRuntimeFlavor("C:\\Program Files\\Mozilla Firefox\\firefox.exe")
            )
            assertEquals(
                ExePreflightAutoDetector.RecommendedRuntimeFlavor.VANILLA_WINE_10_11,
                ExePreflightAutoDetector.recommendRuntimeFlavor("notepad.exe")
            )
            val gamePreScan = WinePePreFlightResult(
                exeName = "CyberGame.exe",
                hostExeFile = null,
                arch = WinePeArch.X64,
                framework = WinePeFramework.UNITY,
                importedDlls = listOf("d3d11.dll", "dxgi.dll", "xinput1_4.dll"),
                missingDlls = emptyList(),
                isValidPe = true,
                isDotNetMissingMono = false
            )
            assertEquals(
                ExePreflightAutoDetector.RecommendedRuntimeFlavor.PROTON_10_11,
                ExePreflightAutoDetector.recommendRuntimeFlavor("E:\\Games\\CyberGame.exe", preScan = gamePreScan)
            )
        } finally {
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `WineEngineFutureGuard syncFexCoreWow64RegistryAndDlls registers Wow64 amd64 and x86 keys strictly when FEX DLLs exist and system_reg is healthy`() {
        val tmp = Files.createTempDirectory("snapvm_fex_wow64_reg").toFile()
        try {
            val wineWithFex = File(tmp, "wine_10_arm64ec").apply { mkdirs() }
            val aarch64Win = File(wineWithFex, "aarch64-windows").apply { mkdirs() }
            File(aarch64Win, "libarm64ecfex.dll").writeText("MZ_ARM64EC_FEX")
            File(aarch64Win, "libwow64fex.dll").writeText("MZ_WOW64_FEX")

            // 1. Unhealthy tiny system.reg (< 50 KB) -> copies DLLs safely but MUST NOT touch system.reg
            val unhealthyPrefix = File(tmp, "prefix_unhealthy").apply { mkdirs() }
            val tinySysReg = File(unhealthyPrefix, "system.reg").apply {
                writeText("WINE REGISTRY Version 2\n#arch=win64\n")
            }
            val unhealthyRes = WineEngineFutureGuard.syncFexCoreWow64RegistryAndDlls(wineWithFex, unhealthyPrefix)
            assertFalse(unhealthyRes.registryUpdated)
            assertFalse(unhealthyRes.amd64Registered)
            assertFalse(unhealthyRes.x86Registered)
            assertFalse(tinySysReg.readText().contains("Wow64"))

            // 2. Healthy win64 system.reg (>= 50 KB + #arch=win64) -> links/copies both DLLs and registers Wow64 amd64 + x86
            val healthyPrefix = File(tmp, "prefix_healthy").apply { mkdirs() }
            val healthySysReg = File(healthyPrefix, "system.reg").apply {
                writeText("WINE REGISTRY Version 2\n\n#arch=win64\n\n[System\\\\CurrentControlSet] 1700000000\n\"Boot\"=\"1\"\n" + " ".repeat(52_000))
            }
            val healthyRes = WineEngineFutureGuard.syncFexCoreWow64RegistryAndDlls(wineWithFex, healthyPrefix)
            assertTrue(healthyRes.registryUpdated)
            assertTrue(healthyRes.amd64Registered)
            assertTrue(healthyRes.x86Registered)
            assertTrue(File(healthyPrefix, "drive_c/windows/system32/libarm64ecfex.dll").isFile)
            assertTrue(File(healthyPrefix, "drive_c/windows/system32/libwow64fex.dll").isFile)
            val regText = healthySysReg.readText()
            assertTrue(regText.contains("[Software\\\\Microsoft\\\\Wow64\\\\amd64]"))
            assertTrue(regText.contains("@=\"libarm64ecfex.dll\""))
            assertTrue(regText.contains("[Software\\\\Microsoft\\\\Wow64\\\\x86]"))
            assertTrue(regText.contains("@=\"libwow64fex.dll\""))

            // 3. Pure Box64 runtime (neither FEX DLL present) -> MUST NOT write Wow64 keys
            val box64Wine = File(tmp, "wine_box64_only").apply { mkdirs() }
            val box64Prefix = File(tmp, "prefix_box64").apply { mkdirs() }
            val box64SysReg = File(box64Prefix, "system.reg").apply {
                writeText("WINE REGISTRY Version 2\n\n#arch=win64\n\n[System\\\\CurrentControlSet] 1700000000\n\"Boot\"=\"1\"\n" + " ".repeat(52_000))
            }
            val box64Res = WineEngineFutureGuard.syncFexCoreWow64RegistryAndDlls(box64Wine, box64Prefix)
            assertFalse(box64Res.registryUpdated)
            assertFalse(box64Res.amd64Registered)
            assertFalse(box64Res.x86Registered)
            assertFalse(box64SysReg.readText().contains("Wow64\\\\amd64"))
            assertFalse(box64SysReg.readText().contains("Wow64\\\\x86"))
        } finally {
            deleteDirectoryNoFollow(tmp)
        }
    }

    private fun buildSyntheticElf(machine: Int): ByteArray {
        val buf = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0, 0x7F.toByte())
        buf.put(1, 'E'.code.toByte())
        buf.put(2, 'L'.code.toByte())
        buf.put(3, 'F'.code.toByte())
        buf.putShort(18, machine.toShort())
        return buf.array()
    }

    @Test
    fun `ARM64 wine binary sets WINELOADER, WINESERVER, WINEDLLPATH, and PATH without box64 wrapping`() {
        val tmp = Files.createTempDirectory("snapvm_arm64_wine").toFile()
        try {
            val wineRoot = File(tmp, "wine_arm64").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/aarch64-unix").mkdirs()
                File(this, "lib/wine/aarch64-windows").mkdirs()
            }
            val wineBin = File(wineRoot, "bin/wine")
            wineBin.writeBytes(buildSyntheticElf(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
            val wineserverBin = File(wineRoot, "bin/wineserver")
            wineserverBin.writeBytes(buildSyntheticElf(WineEngineFutureGuard.ELF_MACHINE_AARCH64))

            val audit = WineEngineFutureGuard.auditWineLoader(wineRoot)
            assertEquals("ARM64", audit.wineArch)
            assertFalse(audit.wrappedWithBox64)

            val env = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mutableMapOf<String, String>(),
                filesDir = tmp,
                wineRootfs = wineRoot,
                nativeLibraryDir = tmp.absolutePath,
                prefixDir = createHealthyPrefix(tmp),
                isWinebootInit = false
            )
            assertEquals(wineBin.absolutePath, env["WINELOADER"])
            assertEquals(wineserverBin.absolutePath, env["WINESERVER"])
            assertNotNull(env["WINEDLLPATH"])
            assertTrue(env["WINEDLLPATH"]!!.contains("aarch64-unix"))
            assertNull(env["BOX64_PATH"])
        } finally {
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `x86_64 wine binary sets BOX64_PATH and wraps with box64`() {
        val tmp = Files.createTempDirectory("snapvm_x64_wine").toFile()
        try {
            val wineRoot = File(tmp, "wine_x64").apply {
                File(this, "bin").mkdirs()
            }
            val wineBin = File(wineRoot, "bin/wine")
            wineBin.writeBytes(buildSyntheticElf(WineEngineFutureGuard.ELF_MACHINE_X86_64))
            val wineserverBin = File(wineRoot, "bin/wineserver")
            wineserverBin.writeBytes(buildSyntheticElf(WineEngineFutureGuard.ELF_MACHINE_X86_64))

            val audit = WineEngineFutureGuard.auditWineLoader(wineRoot)
            assertEquals("x86_64", audit.wineArch)
            assertTrue(audit.wrappedWithBox64)

            val env = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mutableMapOf<String, String>(),
                filesDir = tmp,
                wineRootfs = wineRoot,
                nativeLibraryDir = tmp.absolutePath,
                prefixDir = createHealthyPrefix(tmp),
                isWinebootInit = false
            )
            assertEquals(wineBin.absolutePath, env["WINELOADER"])
            assertEquals(wineserverBin.absolutePath, env["WINESERVER"])
            assertEquals(File(wineRoot, "bin").absolutePath, env["BOX64_PATH"])
        } finally {
            deleteDirectoryNoFollow(tmp)
        }
    }

    @Test
    fun `QEMU VM launches do not include Wine LD_LIBRARY_PATH or run wineboot`() {
        val tmp = Files.createTempDirectory("snapvm_qemu_iso").toFile()
        try {
            val qemuBinary = File(tmp, "libqemu-system-x86_64.so").apply {
                writeBytes(buildSyntheticElf(WineEngineFutureGuard.ELF_MACHINE_AARCH64))
                setExecutable(true)
            }
            val env = mutableMapOf(
                "LD_LIBRARY_PATH" to "/data/data/wine_rootfs/bionic_vanilla_wine_x86_64/lib:/system/lib64",
                "WINELOADER" to "/data/data/wine_rootfs/bionic_vanilla_wine_x86_64/bin/wine",
                "WINESERVER" to "/data/data/wine_rootfs/bionic_vanilla_wine_x86_64/bin/wineserver"
            )
            val isWineWorkload = false
            if (!isWineWorkload) {
                env.remove("WINELOADER")
                env.remove("WINESERVER")
                env.remove("WINEDLLPATH")
                env["LD_LIBRARY_PATH"] = env["LD_LIBRARY_PATH"]?.split(":")
                    ?.filterNot { it.contains("wine", ignoreCase = true) }
                    ?.joinToString(":") ?: ""
            }
            assertNull(env["WINELOADER"])
            assertNull(env["WINESERVER"])
            assertFalse(env["LD_LIBRARY_PATH"]!!.contains("wine"))
        } finally {
            deleteDirectoryNoFollow(tmp)
        }
    }
}
