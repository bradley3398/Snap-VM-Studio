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
import com.ruralerides.snapvm.engine.ExePreflightAutoDetector
import com.ruralerides.snapvm.engine.WinePeArch
import com.ruralerides.snapvm.engine.WinePeFramework
import com.ruralerides.snapvm.engine.WinePePreFlightResult
import com.ruralerides.snapvm.engine.WineOnlineDllResolver
import com.ruralerides.snapvm.engine.WineProcessHibernator
import com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine
import com.ruralerides.snapvm.engine.WineThemeRegistrySync
import com.ruralerides.snapvm.engine.VirtualAddressSpaceProber
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EngineAndAssistantLogicTest {

    @After
    fun tearDown() {
        SnappyCloudClient.transportOverride = null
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
        assertTrue(SnappyCloudClient.resolveEndpointUrl("gemini-3.5-flash-lite", "AQ.TestKey123").startsWith("https://aiplatform.googleapis.com/"))
        assertTrue(SnappyCloudClient.resolveEndpointUrl("gemini-3.5-flash-lite", "AIzaTestKey123").startsWith("https://generativelanguage.googleapis.com/"))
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
            assertEquals("0x00010000-0x7f00000000", wineEnv["WINEPRELOADRESERVE"])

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
}
