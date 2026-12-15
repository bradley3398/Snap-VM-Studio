package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.ExePreflightAutoDetector
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.LiveGpuTelemetrySnapshot
import com.ruralerides.snapvm.engine.ProcessTelemetrySnapshot
import com.ruralerides.snapvm.engine.SnapVmAssistantAdvisor
import com.ruralerides.snapvm.engine.SnapVmLocalDoctor
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.VulkanLoaderType
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WineFileExtensionRegistry
import com.ruralerides.snapvm.engine.WineGpuDriverSource
import com.ruralerides.snapvm.engine.WinePeFramework
import com.ruralerides.snapvm.engine.WineSoftwareHubCatalog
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RegressionContractTest {

    private fun resolveRepoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(4) {
            if (File(dir, "app/build.gradle.kts").isFile) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }

    @Test
    fun `build gradle preserves targetSdk 28 and snapvm-dev keystore reference`() {
        val repoRoot = resolveRepoRoot()
        val gradleFile = File(repoRoot, "app/build.gradle.kts")
        assertTrue("app/build.gradle.kts must exist", gradleFile.isFile)
        val content = gradleFile.readText(Charsets.UTF_8)
        assertTrue("targetSdk = 28 must remain pinned", content.contains("targetSdk = 28"))
        assertTrue("snapvm-dev.jks must remain referenced in app/build.gradle.kts", content.contains("snapvm-dev.jks"))
    }

    @Test
    fun `app src main contains zero winetricks and zero WINLATOR-X11 references`() {
        val repoRoot = resolveRepoRoot()
        val mainDir = File(repoRoot, "app/src/main")
        assertTrue("app/src/main must exist", mainDir.isDirectory)

        val winetricksHits = mutableListOf<String>()
        val winlatorX11Hits = mutableListOf<String>()

        mainDir.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java" || it.extension == "xml") }
            .forEach { file ->
                val text = file.readText(Charsets.UTF_8)
                if (text.contains("winetricks", ignoreCase = true)) {
                    winetricksHits.add(file.relativeTo(repoRoot).path)
                }
                if (text.contains("[WINLATOR-X11]", ignoreCase = false)) {
                    winlatorX11Hits.add(file.relativeTo(repoRoot).path)
                }
            }

        assertTrue("Zero winetricks references allowed in app/src/main/, found: $winetricksHits", winetricksHits.isEmpty())
        assertTrue("Zero [WINLATOR-X11] references allowed in app/src/main/, found: $winlatorX11Hits", winlatorX11Hits.isEmpty())
    }

    @Test
    fun `app src main contains zero hardcoded wineserver elf outside WineEngineFutureGuard`() {
        val repoRoot = resolveRepoRoot()
        val mainDir = File(repoRoot, "app/src/main")
        val hits = mutableListOf<String>()

        mainDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "WineEngineFutureGuard.kt" }
            .forEach { file ->
                val text = file.readText(Charsets.UTF_8)
                if (text.contains("wineserver.elf")) {
                    hits.add(file.relativeTo(repoRoot).path)
                }
            }

        assertTrue(
            "Zero hardcoded wineserver.elf references allowed outside WineEngineFutureGuard.kt, found: $hits",
            hits.isEmpty()
        )
    }

    @Test
    fun `ARCHITECTURE_RULES md exists and is non-empty in repo root`() {
        val repoRoot = resolveRepoRoot()
        val rulesFile = File(repoRoot, "ARCHITECTURE_RULES.md")
        assertTrue("ARCHITECTURE_RULES.md must exist in repo root", rulesFile.isFile)
        assertTrue("ARCHITECTURE_RULES.md must be non-empty", rulesFile.length() > 200L)
    }

    @Test
    fun `permanent signing fingerprint, Snappy CI secrets, zero hardcoded API keys, manifest & assets contracts hold`() {
        val repoRoot = resolveRepoRoot()
        val fpFile = File(repoRoot, "app/signing-fingerprint.txt")
        assertTrue("app/signing-fingerprint.txt must exist", fpFile.isFile)
        assertTrue("app/signing-fingerprint.txt must hold pinned SHA-256", fpFile.readText().trim().length >= 90)

        val gradleText = File(repoRoot, "app/build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(gradleText.contains("verifyPermanentSigningKey"))
        assertTrue(gradleText.contains("SIGNING_TOKEN_SHORT"))
        assertTrue(gradleText.contains("SNAPPY_API_KEY"))
        assertTrue(gradleText.contains("SNAPPY_API_KEY_BACKUP"))
        assertTrue(gradleText.contains("SNAPPY_API_KEY_TERTIARY"))
        assertTrue(gradleText.contains("com.aistudio.snapvmstudio.kxmpzq"))

        val ciFile = File(repoRoot, ".github/workflows/snapvm-ci.yml")
        assertTrue(ciFile.isFile)
        val ciText = ciFile.readText(Charsets.UTF_8)
        assertTrue(ciText.contains("SNAPPY_API_KEY"))
        assertTrue(ciText.contains("SNAPPY_API_KEY_BACKUP"))
        assertTrue(ciText.contains("SNAPPY_API_KEY_TERTIARY"))
        assertTrue(ciText.contains(":app:verifyPermanentSigningKey"))

        // Permanent upgrade signing key contracts: zero ephemeral keygen fallbacks, and APK fingerprint audit in every APK workflow
        assertTrue("app/debug.keystore.base64 must exist as permanent backup", File(repoRoot, "app/debug.keystore.base64").isFile)
        assertTrue(gradleText.contains("app/debug.keystore.base64"))
        listOf(
            ".github/workflows/build.yml",
            ".github/workflows/snapvm-ci.yml",
            ".github/workflows/ci-release-gate.yml",
            ".github/workflows/play-publish.yml"
        ).forEach { wfRel ->
            val wfFile = File(repoRoot, wfRel)
            assertTrue("Missing workflow $wfRel", wfFile.isFile)
            val wfText = wfFile.readText(Charsets.UTF_8)
            assertFalse("$wfRel must NEVER generate an ephemeral keytool debug key", wfText.contains("keytool -genkeypair"))
            if (wfRel != ".github/workflows/play-publish.yml") {
                assertTrue(
                    "$wfRel must verify built APK SHA-256 via verify_apk_fingerprint.sh",
                    wfText.contains("verify_apk_fingerprint.sh")
                )
            }
        }
        val fpScript = File(repoRoot, "scripts/verify_apk_fingerprint.sh")
        assertTrue("scripts/verify_apk_fingerprint.sh must exist", fpScript.isFile)
        val fpScriptText = fpScript.readText(Charsets.UTF_8)
        assertTrue("verify_apk_fingerprint.sh must inspect v2/v3 certs via apksigner", fpScriptText.contains("apksigner"))
        assertTrue("verify_apk_fingerprint.sh must retain keytool fallback", fpScriptText.contains("keytool -printcert -jarfile"))

        val manifestText = File(repoRoot, "app/src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertTrue(manifestText.contains("android.intent.action.VIEW"))
        assertTrue(manifestText.contains("SnapVmSessionService"))

        val hardcodedKeyRegex = Regex("""(?:AIza[0-9A-Za-z_\-]{20,}|AQ\.[0-9A-Za-z._\-]{20,})""")
        val keyLeaks = mutableListOf<String>()
        File(repoRoot, "app/src/main").walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "java", "xml", "json") }
            .forEach { file ->
                if (hardcodedKeyRegex.containsMatchIn(file.readText(Charsets.UTF_8))) {
                    keyLeaks += file.relativeTo(repoRoot).path
                }
            }
        assertTrue("Zero hardcoded Google/Gemini API keys permitted in app/src/main, found: $keyLeaks", keyLeaks.isEmpty())

        val requiredAssets = listOf("dll_sources.json", "compat_rules.json", "compat_profiles.json", "catalog.json")
        requiredAssets.forEach { name ->
            val assetFile = File(repoRoot, "app/src/main/assets/$name")
            assertTrue("Missing bundled asset $name", assetFile.isFile && assetFile.length() > 50L)
            val parsed = org.json.JSONObject(assetFile.readText(Charsets.UTF_8))
            assertTrue("Bundled asset $name must parse as non-empty JSON", parsed.length() > 0)
        }
    }

    @Test
    fun `WineEngineFutureGuard discovers valid ELF binaries and rejects non-ELF scripts`() {
        val tempRoot = Files.createTempDirectory("snapvm_elf_test").toFile()
        try {
            val binDir = File(tempRoot, "bin").apply { mkdirs() }
            val elfBytes = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0)
            // Script stub in bin/wine should be skipped in favor of real ELF in bin/wine64
            File(binDir, "wine").writeText("#!/bin/sh\necho stub\n")
            File(binDir, "wine64").writeBytes(elfBytes)
            File(binDir, "wineserver").writeBytes(elfBytes)

            val resolvedWine = WineEngineFutureGuard.resolveWineBinary(tempRoot)
            val resolvedServer = WineEngineFutureGuard.resolveWineserverBinary(tempRoot)
            assertEquals("wine64", resolvedWine?.name)
            assertEquals("wineserver", resolvedServer?.name)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `WineEngineFutureGuard detects ARM64 Windows PE 0xAA64 and allows AMD64 0x8664`() {
        val tempRoot = Files.createTempDirectory("snapvm_pe_test").toFile()
        try {
            fun writeSyntheticPe(file: File, machine: Int) {
                val buf = ByteBuffer.allocate(0x100).order(ByteOrder.LITTLE_ENDIAN)
                buf.put(0, 'M'.code.toByte())
                buf.put(1, 'Z'.code.toByte())
                buf.putInt(0x3C, 0x80)
                buf.put(0x80, 'P'.code.toByte())
                buf.put(0x81, 'E'.code.toByte())
                buf.put(0x82, 0)
                buf.put(0x83, 0)
                buf.putShort(0x84, machine.toShort())
                file.writeBytes(buf.array())
            }

            val arm64Exe = File(tempRoot, "app_arm64.exe").also { writeSyntheticPe(it, WineEngineFutureGuard.PE_MACHINE_ARM64) }
            val x64Exe = File(tempRoot, "app_x64.exe").also { writeSyntheticPe(it, WineEngineFutureGuard.PE_MACHINE_AMD64) }

            assertTrue(WineEngineFutureGuard.isArm64WindowsPe(arm64Exe))
            assertFalse(WineEngineFutureGuard.isArm64WindowsPe(x64Exe))

            val diag = WineEngineFutureGuard.diagnoseAppExit("app_arm64.exe", -1, peMachine = WineEngineFutureGuard.PE_MACHINE_ARM64)
            assertEquals(WineEngineFutureGuard.CrashDiagnosisCategory.ARM64_PE, diag.category)
            assertTrue(diag.message.contains("x64 or x86"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `WineEngineFutureGuard never pairs loader khronos with icd none`() {
        val tempRoot = Files.createTempDirectory("snapvm_vk_test").toFile()
        try {
            val env = linkedMapOf<String, String>()
            val logs = mutableListOf<String>()
            val cfg = WineContainerConfig(
                containerId = 1,
                gpuDriverSource = WineGpuDriverSource.BUNDLED_TURNIP_A8XX
            )
            val res = WineEngineFutureGuard.resolveVerifiedGpuStack(
                filesDir = tempRoot,
                nativeLibraryDir = "",
                config = cfg,
                env = env,
                systemVulkanPath = File(tempRoot, "nonexistent_vulkan.so").absolutePath,
                onLog = { _, line -> logs.add(line) }
            )
            assertFalse(
                "Must never pair loader=khronos with icd=none",
                logs.any { it.contains("loader=khronos") && it.contains("icd=none") }
            )
            assertEquals(WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL, res.tier)
            assertEquals(VulkanLoaderType.MISSING, res.loaderType)
            assertNull(env["VK_ICD_FILENAMES"])
            assertTrue(env["WINEDLLOVERRIDES"].orEmpty().contains("d3d11=b"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `WineEngineFutureGuard snapshots and restores healthy win64 system reg backups`() {
        val prefixDir = Files.createTempDirectory("snapvm_prefix_test").toFile()
        try {
            val sysReg = File(prefixDir, "system.reg")
            val body = buildString {
                appendLine("WINE REGISTRY Version 2")
                appendLine("#arch=win64")
                repeat(1500) { appendLine("\"Key$it\"=\"Value$it-PaddingDataForHealthySize\"") }
            }
            sysReg.writeText(body)
            assertTrue(WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir))

            val ckpt = WineEngineFutureGuard.snapshotRegBackup(prefixDir)
            assertNotNull(ckpt)

            // Corrupt system.reg to 0 bytes
            sysReg.writeText("")
            assertFalse(WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir))

            assertTrue(WineEngineFutureGuard.restoreLatestHealthyRegBackup(prefixDir))
            assertTrue(WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir))
        } finally {
            prefixDir.deleteRecursively()
        }
    }

    @Test
    fun `WineFileExtensionRegistry parses quoted paths and routes shell commands via cmd`() {
        val quoted = WineFileExtensionRegistry.buildLaunchTokensForTarget("\"C:\\Program Files\\Mozilla Firefox\\firefox.exe\" https://example.com")
        assertEquals(listOf("C:\\Program Files\\Mozilla Firefox\\firefox.exe", "https://example.com"), quoted)

        val multi = WineFileExtensionRegistry.buildLaunchTokensForTarget("cd C:\\Apps\nset FOO=1\napp.exe")
        assertEquals("cmd.exe", multi.firstOrNull())
        assertEquals("/c", multi.getOrNull(1))
    }

    @Test
    fun `ExePreflightAutoDetector injects all Gecko env vars, global AutoConfig, and mirrors user js`() {
        val prefixDir = Files.createTempDirectory("snapvm_ff_autoconfig").toFile()
        try {
            val firefoxDir = File(prefixDir, "drive_c/Program Files/Mozilla Firefox").apply { mkdirs() }
            val firefoxExe = File(firefoxDir, "firefox.exe").apply { writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte())) }
            val existingProfile = File(prefixDir, "drive_c/users/root/AppData/Roaming/Mozilla/Firefox/Profiles/abc123.default-esr").apply {
                mkdirs()
            }
            File(existingProfile, "user.js").writeText("user_pref(\"browser.startup.homepage\", \"https://example.com\");\n")

            val env = linkedMapOf("WINEDLLOVERRIDES" to "d3d11=b")
            val report = ExePreflightAutoDetector.prepareForLaunch(
                guestCommand = "\"C:\\Program Files\\Mozilla Firefox\\firefox.exe\"",
                prefixDir = prefixDir,
                env = env,
                hostExeFile = firefoxExe,
                userProvidedNativeMf = false
            )

            assertTrue(report.isGeckoLaunch)
            assertTrue(report.mediaFoundationDisabled)
            assertEquals("1", env["BOX64_MMAP32"])
            assertEquals("1", env["BOX64_DYNAREC_STRONGMEM"])
            assertEquals("1", env["MOZ_DISABLE_CONTENT_SANDBOX"])
            assertEquals("1", env["MOZ_DISABLE_GPU_SANDBOX"])
            assertEquals("1", env["MOZ_DISABLE_RDD_SANDBOX"])
            assertEquals("1", env["MOZ_DISABLE_GMP_SANDBOX"])
            assertEquals("1", env["MOZ_DISABLE_NPAPI_SANDBOX"])
            assertEquals("0", env["MOZ_WEBRENDER"])
            assertEquals("0", env["MOZ_ACCELERATED"])
            assertEquals("1", env["MOZ_CRASHREPORTER_DISABLE"])
            val dllOverrides = env["WINEDLLOVERRIDES"].orEmpty()
            assertTrue(dllOverrides.contains("mfplat=d"))
            assertTrue(dllOverrides.contains("mfreadwrite=d"))
            assertTrue(dllOverrides.contains("winegstreamer=d"))
            assertTrue(dllOverrides.contains("d3d11=b"))

            // Verify global Firefox AutoConfig files
            val loaderJs = File(firefoxDir, "defaults/pref/snapvm-autoconfig.js")
            val cfgFile = File(firefoxDir, "snapvm.cfg")
            assertTrue("Global autoconfig loader JS must be written", loaderJs.isFile)
            assertTrue("Global snapvm.cfg must be written", cfgFile.isFile)

            val loaderText = loaderJs.readText()
            assertTrue(loaderText.contains("pref(\"general.config.filename\", \"snapvm.cfg\");"))
            assertTrue(loaderText.contains("pref(\"general.config.obscure_value\", 0);"))

            val cfgLines = cfgFile.readLines()
            assertTrue("Line 1 of snapvm.cfg MUST be a comment (skipped by Mozilla AutoConfig)", cfgLines.first().startsWith("//"))
            val cfgText = cfgFile.readText()
            val expectedPrefs = listOf(
                "pref(\"security.sandbox.content.level\", 0);",
                "pref(\"security.sandbox.gpu.level\", 0);",
                "pref(\"security.sandbox.rdd.level\", 0);",
                "pref(\"layers.gpu-process.enabled\", false);",
                "pref(\"media.rdd-process.enabled\", false);",
                "pref(\"media.utility-process.enabled\", false);",
                "pref(\"gfx.webrender.software\", true);",
                "pref(\"gfx.webrender.all\", false);",
                "pref(\"layers.acceleration.disabled\", true);",
                "pref(\"media.hardware-video-decoding.enabled\", false);",
                "pref(\"media.av1.enabled\", false);",
                "pref(\"javascript.options.wasm\", false);",
                "pref(\"javascript.options.wasm_baselinejit\", false);",
                "pref(\"javascript.options.wasm_ionjit\", false);",
                "pref(\"browser.cache.memory.capacity\", 32768);",
                "pref(\"dom.ipc.processCount\", 1);",
                "pref(\"browser.tabs.remote.autostart\", false);",
                "pref(\"toolkit.crashreporter.enabled\", false);"
            )
            expectedPrefs.forEach { line ->
                assertTrue("snapvm.cfg missing required pref: $line", cfgText.contains(line))
            }

            // Verify mirrored user.js in existing *.default-esr profile preserves user prefs and adds all 14 safe prefs
            val userJsText = File(existingProfile, "user.js").readText()
            assertTrue(userJsText.contains("user_pref(\"browser.startup.homepage\", \"https://example.com\");"))
            expectedPrefs.forEach { prefLine ->
                val userPrefLine = prefLine.replaceFirst("pref(", "user_pref(")
                assertTrue("user.js missing mirrored pref: $userPrefLine", userJsText.contains(userPrefLine))
            }

            // Verify userProvidedNativeMf=true preserves Media Foundation without disabling mfplat
            val nativeMfEnv = linkedMapOf("WINEDLLOVERRIDES" to "mfplat=n,b")
            val nativeMfReport = ExePreflightAutoDetector.prepareForLaunch(
                guestCommand = "palemoon.exe",
                prefixDir = prefixDir,
                env = nativeMfEnv,
                userProvidedNativeMf = true
            )
            assertTrue(nativeMfReport.isGeckoLaunch)
            assertFalse(nativeMfReport.mediaFoundationDisabled)
            assertEquals("1", nativeMfEnv["MOZ_DISABLE_GPU_SANDBOX"])
            assertEquals("0", nativeMfEnv["MOZ_ACCELERATED"])
            assertEquals("1", nativeMfEnv["MOZ_CRASHREPORTER_DISABLE"])
            assertFalse(nativeMfEnv["WINEDLLOVERRIDES"].orEmpty().contains("winegstreamer=d"))
        } finally {
            prefixDir.deleteRecursively()
        }
    }

    @Test
    fun `Firefox 115 ESR catalog uses 32-bit win URL and SnapVmLocalDoctor diagnoses and fixes exit 137 39-bit OOM`() {
        // 1. Verify VM Software Catalog uses official 32-bit Windows ESR 115 URL
        assertTrue(VmSoftwarePackageId.FIREFOX_ESR_WIN7_X64.primaryUrl.contains("os=win&"))
        assertFalse(VmSoftwarePackageId.FIREFOX_ESR_WIN7_X64.primaryUrl.contains("os=win64"))
        val hubFf = WineSoftwareHubCatalog.items.first { it.id == "firefox_115_esr" }
        assertTrue(hubFf.downloadUrl.contains("os=win&"))
        assertFalse(hubFf.downloadUrl.contains("os=win64"))

        // 2. Verify SnapVmLocalDoctor & WineEngineFutureGuard diagnose exit 137 + map_fixed_area/try_map_free_area
        val oomLine = "0124:err:virtual:map_fixed_area out of memory for 0x2cc050500000"
        val docDiag = SnapVmLocalDoctor.diagnoseAppCrash("firefox.exe", 137, listOf(oomLine))
        assertNotNull(docDiag)
        assertEquals(SnapVmLocalDoctor.ANDROID_39BIT_MEMORY_TITLE, docDiag!!.title)

        val tryMapDiag = SnapVmLocalDoctor.diagnoseAppCrash(
            "firefox.exe",
            137,
            listOf("0124:err:virtual:try_map_free_area mmap() error Cannot allocate memory, range 0x7ffffffd0000")
        )
        assertNotNull(tryMapDiag)
        assertEquals(SnapVmLocalDoctor.ANDROID_39BIT_MEMORY_TITLE, tryMapDiag!!.title)

        val guardDiag = WineEngineFutureGuard.diagnoseAppExit(
            exeName = "firefox.exe",
            exitCode = 137,
            lastErrLine = oomLine
        )
        assertEquals(WineEngineFutureGuard.CrashDiagnosisCategory.MEMORY_39BIT_LIMIT, guardDiag.category)
        assertEquals(SnapVmLocalDoctor.ANDROID_39BIT_MEMORY_TITLE, guardDiag.title)

        // 3. Verify 1-tap fix persists BOX64_MMAP32=1 and writes low-memory snapvm.cfg
        val filesDir = Files.createTempDirectory("snapvm_doctor_39bit").toFile()
        try {
            val prefixDir = File(filesDir, "wine_prefix_vm_77").apply { mkdirs() }
            val ffDir = File(prefixDir, "drive_c/Program Files/Mozilla Firefox").apply { mkdirs() }
            File(ffDir, "firefox.exe").writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte()))
            val cfg = WineContainerConfig(containerId = 77, name = "Browser Box")

            val fixRes = SnapVmLocalDoctor.applyAndroid39BitMemoryFix(filesDir, prefixDir, cfg)
            assertTrue(fixRes.success)
            assertEquals("1", fixRes.updatedConfig.customEnvVars["BOX64_MMAP32"])
            assertEquals("1", fixRes.updatedConfig.customEnvVars["BOX64_DYNAREC_STRONGMEM"])
            val builtEnv = fixRes.updatedConfig.buildRuntimeEnvironment(linkedMapOf(), filesDir, "/data/app/lib/arm64")
            assertEquals("1", builtEnv["BOX64_MMAP32"])
            assertEquals("1", builtEnv["BOX64_DYNAREC_STRONGMEM"])
            val snapCfgText = File(ffDir, "snapvm.cfg").readText()
            assertTrue(snapCfgText.contains("pref(\"javascript.options.wasm\", false);"))
            assertTrue(snapCfgText.contains("pref(\"browser.cache.memory.capacity\", 32768);"))
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun `Smart Assistant expanded crash doctor detects GStreamer, Gecko sandbox, Mono, Vulkan, X11, and Missing DLL`() {
        val gst = SnapVmLocalDoctor.diagnoseAppCrash(
            "video.exe",
            1,
            listOf("wine: Call from 0x1 to unimplemented function winegstreamer.dll.winegstreamer_create_video_decoder")
        )
        assertEquals(SnapVmLocalDoctor.LocalDoctorRuleId.GSTREAMER_VIDEO_DECODER, gst?.ruleId)
        assertEquals(SnapVmLocalDoctor.DoctorFixAction.DISABLE_GSTREAMER_AND_QUARANTINE_GSTGL, gst?.fixAction)

        val mono = SnapVmLocalDoctor.diagnoseAppCrash(
            "dotnetapp.exe",
            53,
            listOf("0024:err:module:import_dll Library mscoree.dll not found")
        )
        assertEquals(SnapVmLocalDoctor.LocalDoctorRuleId.DOTNET_MONO_MISSING, mono?.ruleId)
        assertEquals(SnapVmLocalDoctor.DoctorFixAction.INSTALL_WINE_MONO, mono?.fixAction)

        val dll = SnapVmLocalDoctor.diagnoseAppCrash(
            "game.exe",
            53,
            listOf("0024:err:module:import_dll Library vcruntime140_1.dll not found")
        )
        assertEquals(SnapVmLocalDoctor.LocalDoctorRuleId.MISSING_WINDOWS_DLL, dll?.ruleId)
        assertEquals("vcruntime140_1.dll", dll?.missingDllName)

        val gecko = SnapVmLocalDoctor.diagnoseAppCrash(
            "firefox.exe",
            1,
            listOf("effectiveContentProcessLevel: 6, GPUProcessStatus: Running")
        )
        assertEquals(SnapVmLocalDoctor.LocalDoctorRuleId.GECKO_SANDBOX_CRASH, gecko?.ruleId)
        assertEquals(SnapVmLocalDoctor.DoctorFixAction.WRITE_GECKO_AUTOCONFIG, gecko?.fixAction)

        val vulkan = SnapVmLocalDoctor.diagnoseAppCrash(
            "dxdiag.exe",
            1,
            listOf("vkCreateInstance failed (icd=none)")
        )
        assertEquals(SnapVmLocalDoctor.LocalDoctorRuleId.VULKAN_ICD_INACTIVE, vulkan?.ruleId)
        assertEquals(SnapVmLocalDoctor.DoctorFixAction.SWITCH_TO_WINED3D_OPENGL, vulkan?.fixAction)

        val x11 = SnapVmLocalDoctor.diagnoseAppCrash(
            "notepad.exe",
            1,
            listOf("Application tried to create a window, but no driver could be loaded (nodrv_CreateWindow)")
        )
        assertEquals(SnapVmLocalDoctor.LocalDoctorRuleId.X11_DISPLAY_DISCONNECTED, x11?.ruleId)
    }

    @Test
    fun `Smart Assistant health scanner detects issues and 1-tap repairs flip checks cleanly while honoring system_reg guard`() {
        val filesDir = Files.createTempDirectory("snapvm_smart_health").toFile()
        try {
            val prefixDir = File(filesDir, "wine_prefix_vm_91").apply { mkdirs() }
            val ffDir = File(prefixDir, "drive_c/Program Files/Mozilla Firefox").apply { mkdirs() }
            File(ffDir, "firefox.exe").writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte()))
            val cfg = WineContainerConfig(
                containerId = 91,
                name = "Test Container",
                dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC,
                box64Mmap32 = false
            )

            // Pre-boot: SUPPRESS_CRASH_DIALOG_REG must refuse to write user.reg when system.reg is absent
            val preBootRes = SnapVmLocalDoctor.executeLocalFix(
                filesDir,
                prefixDir,
                cfg,
                SnapVmLocalDoctor.DoctorFixAction.SUPPRESS_CRASH_DIALOG_REG
            )
            assertFalse(preBootRes.success)
            assertFalse(File(prefixDir, "user.reg").exists())

            // Create healthy win64 system.reg (>= 50 KB)
            val healthyReg = "#arch=win64\n" + "a".repeat(52_000)
            File(prefixDir, "system.reg").writeText(healthyReg)

            val initial = SnapVmLocalDoctor.scanContainerHealth(
                filesDir = filesDir,
                prefixDir = prefixDir,
                config = cfg,
                gpuTier = WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL
            )
            assertTrue(initial.scorePercent < 80)
            assertTrue(initial.repairableActions.contains(SnapVmLocalDoctor.DoctorFixAction.ENABLE_39BIT_MEMORY_GUARD))
            assertTrue(initial.repairableActions.contains(SnapVmLocalDoctor.DoctorFixAction.WRITE_GECKO_AUTOCONFIG))
            assertTrue(initial.repairableActions.contains(SnapVmLocalDoctor.DoctorFixAction.SWITCH_TO_WINED3D_OPENGL))

            // Apply all repairable actions sequentially
            var curCfg = cfg
            initial.repairableActions.forEach { action ->
                val res = SnapVmLocalDoctor.executeLocalFix(filesDir, prefixDir, curCfg, action)
                curCfg = res.updatedConfig
            }
            val after = SnapVmLocalDoctor.scanContainerHealth(
                filesDir = filesDir,
                prefixDir = prefixDir,
                config = curCfg,
                gpuTier = WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL
            )
            assertEquals(100, after.scorePercent)
            assertEquals(0, after.failCount)
            assertEquals(0, after.warnCount)
            assertTrue(File(prefixDir, "user.reg").readText().contains("\"ShowCrashDialog\"=dword:00000000"))
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun `Smart Assistant Auto-Tune presets, Bottleneck Advisor, PE Inspector, and Offline Live-Log Chat work end-to-end`() {
        val filesDir = Files.createTempDirectory("snapvm_smart_advisor").toFile()
        try {
            val prefixDir = File(filesDir, "wine_prefix_vm_92").apply { mkdirs() }
            val cfg = WineContainerConfig(
                containerId = 92,
                name = "Workstation",
                screenSize = "1920x1080",
                dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC,
                dxvkStateCacheEnabled = false,
                fpsLimit = 0,
                box64Mmap32 = false
            )

            // 1. Auto-Tune Presets
            val previews = SnapVmAssistantAdvisor.evaluatePresets(cfg, WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL)
            assertEquals(4, previews.size)
            val gamingPreview = previews.first { it.id == SnapVmAssistantAdvisor.SmartTunePresetId.GAMING_TURNIP_DXVK }
            assertNotNull(gamingPreview.warningNote)
            val applied = SnapVmAssistantAdvisor.applyPreset(
                filesDir,
                prefixDir,
                cfg,
                SnapVmAssistantAdvisor.SmartTunePresetId.BROWSER_GECKO_SAFE
            )
            assertTrue(applied.success)
            assertEquals(WineDxWrapperOption.WINED3D_OPENGL, applied.updatedConfig.dxWrapper)
            assertTrue(applied.updatedConfig.box64Mmap32)

            // 2. Real-time Bottleneck Advisor
            val bottleneck = SnapVmAssistantAdvisor.analyzeBottlenecks(
                hostSpecs = HostSystemSpecs(
                    socLabel = "Snapdragon 8 Gen 3",
                    supportedAbis = listOf("arm64-v8a"),
                    cpuCoreCount = 8,
                    totalRamMb = 8192,
                    availableRamMb = 900,
                    hostNetworkConnected = true,
                    hostNetworkTransport = "Wi-Fi",
                    hostRxBytes = 0L,
                    hostTxBytes = 0L,
                    batteryTempC = 44.5f,
                    thermalStatusCode = 3,
                    thermalStatusLabel = "Severe"
                ),
                telemetry = ProcessTelemetrySnapshot(pid = 42, isRunning = true, cpuPercent = 85f, ramRssMb = 1800, ramVmSizeMb = 4200, threadCount = 18, cpuHistory = emptyList(), ramHistoryMb = emptyList(), procStatStatusText = "R"),
                liveGpu = LiveGpuTelemetrySnapshot(gpuBusyPercent = 92, gpuClockMhz = 650, batteryTempC = 44.5f),
                config = cfg,
                gpuTier = WineEngineFutureGuard.VerifiedGpuTier.WINED3D_OPENGL
            )
            assertTrue(bottleneck.advisories.any { it.id == "ram_critical" && it.severity == SnapVmAssistantAdvisor.PressureSeverity.CRITICAL })
            assertTrue(bottleneck.advisories.any { it.id == "gpu_vulkan_inactive" && it.fixAction == SnapVmLocalDoctor.DoctorFixAction.SWITCH_TO_WINED3D_OPENGL })
            assertTrue(bottleneck.advisories.any { it.id == "thermal_throttle" && it.fixAction == SnapVmLocalDoctor.DoctorFixAction.CAP_FPS_30_THERMAL })

            // 3. Pre-Launch PE Inspector blocks ARM64 0xAA64 and inspects x64 Firefox
            fun buildMinimalPe(machine: Int): ByteArray {
                val bytes = ByteArray(128)
                bytes[0] = 'M'.code.toByte()
                bytes[1] = 'Z'.code.toByte()
                bytes[0x3C] = 64 // e_lfanew = 64
                bytes[64] = 'P'.code.toByte()
                bytes[65] = 'E'.code.toByte()
                bytes[68] = (machine and 0xFF).toByte()
                bytes[69] = ((machine ushr 8) and 0xFF).toByte()
                return bytes
            }
            val arm64Exe = File(prefixDir, "arm64_app.exe").apply { writeBytes(buildMinimalPe(WineEngineFutureGuard.PE_MACHINE_ARM64)) }
            val arm64Report = SnapVmAssistantAdvisor.inspectExecutable(arm64Exe, prefixDir, cfg)
            assertTrue(arm64Report.isBlockedArm64)
            assertEquals(SnapVmAssistantAdvisor.CompatibilityVerdict.BLOCKED, arm64Report.verdict)

            val ffExe = File(prefixDir, "firefox.exe").apply { writeBytes(buildMinimalPe(WineEngineFutureGuard.PE_MACHINE_AMD64)) }
            val ffReport = SnapVmAssistantAdvisor.inspectExecutable(ffExe, prefixDir, cfg)
            assertFalse(ffReport.isBlockedArm64)
            assertEquals(WinePeFramework.GECKO, ffReport.framework)
            assertTrue(ffReport.recommendedFixes.contains(SnapVmLocalDoctor.DoctorFixAction.ENABLE_39BIT_MEMORY_GUARD))

            // 4. Offline Interactive Live-Log Chat
            val chatReply = SnapVmAssistantAdvisor.answerLiveQuery(
                query = "Why did my last app crash with exit 137?",
                logLines = listOf("0124:err:virtual:map_fixed_area out of memory for 0x2cc050500000"),
                config = cfg,
                healthReport = null,
                bottleneckReport = bottleneck,
                lastCrash = null,
                containerName = "Workstation"
            )
            assertEquals(SnapVmLocalDoctor.ANDROID_39BIT_MEMORY_TITLE, chatReply.headline)
            assertTrue(chatReply.actions.contains(SnapVmLocalDoctor.DoctorFixAction.ENABLE_39BIT_MEMORY_GUARD))
            assertTrue(chatReply.matchedLogSnippets.any { it.contains("map_fixed_area") })
        } finally {
            filesDir.deleteRecursively()
        }
    }
}

