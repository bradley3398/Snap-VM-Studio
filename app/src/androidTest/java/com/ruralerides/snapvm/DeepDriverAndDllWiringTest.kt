package com.ruralerides.snapvm

import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.linux.AvfTier0LinuxBridge
import com.ruralerides.snapvm.core.qemu.QemuLiveSnapshotManager
import com.ruralerides.snapvm.core.qemu.QemuNativeViewerProbe
import com.ruralerides.snapvm.engine.AvfVirtualMachineRunner
import com.ruralerides.snapvm.engine.BionicWineRuntimeOption
import com.ruralerides.snapvm.engine.QemuCapabilities
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.QemuProcessState
import com.ruralerides.snapvm.engine.SafStorageHelper
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapVirgl3dSidecar
import com.ruralerides.snapvm.engine.VncClient
import com.ruralerides.snapvm.engine.WineAutoDllManager
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WineGraphicsDriverOption
import com.ruralerides.snapvm.engine.WineLaunchSpecBuilder
import com.ruralerides.snapvm.engine.WineOleShortcutShim
import com.ruralerides.snapvm.engine.WineTranslatorOption
import com.ruralerides.snapvm.engine.resolveVenusOrSafeGpuCard
import com.ruralerides.snapvm.lab.SnapLabAutomationHooks
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.AssumptionViolatedException
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * On-Device Instrumentation Audit #2: Wine/Proton 10 vs 11 Driver & DLL Matrix,
 * SnapLinux GPU/ICD/VirGL/Env/Resolv/Conky Dual-Token Auth Audit, and
 * QEMU Venus/Viewer/CoW/Force-Kill/AVF Tier-0 Hypervisor Audit.
 *
 * Flushes `<ClassName>_<testName>.json` to `targetContext.getExternalFilesDir("snapvm_lab")`
 * inside every test's `finally` block and never deletes telemetry JSONs on teardown.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class DeepDriverAndDllWiringTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @After
    fun tearDown() {
        SnapLabAutomationHooks.purgeTempTestCacheArtifacts(context)
    }

    @Test
    fun test01_WineProton_DriverAndDllMatrix_Isolation_Overrides_AndGuards() {
        val testName = "test01_WineProton_DriverAndDllMatrix_Isolation_Overrides_AndGuards"
        val notes = linkedMapOf<String, String>()
        var status = "PASS"
        var failureMsg: String? = null
        val workDir = File(context.cacheDir, "test_lab_wine_driver_matrix")
        try {
            if (workDir.exists()) workDir.deleteRecursively()
            workDir.mkdirs()

            // 1. Strict Proton 10 (legacy PROTON_9_0) vs Proton 11 (x64 & ARM64EC) directory isolation
            val slot10Dir = File(workDir, "wine_rootfs/${BionicWineRuntimeOption.PROTON_9_0.dirName}")
            val slot11X64Dir = File(workDir, "wine_rootfs/${BionicWineRuntimeOption.PROTON_11_X64.dirName}")
            val slot11ArmDir = File(workDir, "wine_rootfs/${BionicWineRuntimeOption.PROTON_11_ARM64EC.dirName}")
            assertNotEquals("Proton 10 and Proton 11 x64 slots must be isolated", slot10Dir.name, slot11X64Dir.name)
            assertNotEquals("Proton 11 x64 and ARM64EC slots must be isolated", slot11X64Dir.name, slot11ArmDir.name)
            assertFalse("Legacy Proton 9/10 must stay hidden from user-facing picker", BionicWineRuntimeOption.PROTON_9_0 in BionicWineRuntimeOption.visibleUserOptions)
            assertTrue("Proton 11 x64 must be visible", BionicWineRuntimeOption.PROTON_11_X64 in BionicWineRuntimeOption.visibleUserOptions)
            assertTrue("Proton 11 ARM64EC must be visible", BionicWineRuntimeOption.PROTON_11_ARM64EC in BionicWineRuntimeOption.visibleUserOptions)

            // 2. Stage realistic DXVK + VKD3D-Proton + VC++ DLL packs and verify DLL staging + WINEDLLOVERRIDES
            val prefixDir = File(workDir, "wine_prefix_950").apply { mkdirs() }
            writeFakePeDll(File(workDir, "wine_dxvk_gplasync/x64/d3d11.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x11)
            writeFakePeDll(File(workDir, "wine_dxvk_gplasync/x64/dxgi.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x11)
            writeFakePeDll(File(workDir, "wine_dxvk_gplasync/x32/d3d11.dll"), WineAutoDllManager.PE_MACHINE_I386, WineAutoDllManager.PE_OPT_MAGIC_PE32, 0x12)
            writeFakePeDll(File(workDir, "wine_vkd3d/x64/d3d12.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x22)
            writeFakePeDll(File(workDir, "wine_vkd3d/x64/d3d12core.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x22)
            writeFakePeDll(File(workDir, "wine_vkd3d/x64/dxgi.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x22)
            writeFakePeDll(File(workDir, "wine_vcredist/x64/ucrtbase.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x33)
            writeFakePeDll(File(workDir, "wine_vcredist/x64/vcruntime140.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x33)

            val wineCfg = WineContainerConfig(
                containerId = 950,
                name = "Lab Proton 11 Driver Matrix",
                graphicsDriver = WineGraphicsDriverOption.TURNIP_ADRENO,
                dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC,
                translatorEngine = WineTranslatorOption.BOX64,
                screenSize = "1280x720",
                dpiScale = 96,
                autoHighDpiScaling = true
            )
            val dllSync = WineAutoDllManager.syncPrefixDlls(
                filesDir = workDir,
                prefixDir = prefixDir,
                config = wineCfg,
                isArm64EcRuntime = false
            )
            val finalOverrides = WineLaunchSpecBuilder.buildWineDllOverrides(
                existingOverrides = dllSync.mergedOverrides,
                isWinebootInit = false,
                hasLibGl = true,
                disableWineVulkan = false
            )
            notes["stagedDllCount"] = dllSync.totalStagedCount.toString()
            notes["overridesSample"] = finalOverrides.take(220)

            val sys32 = File(prefixDir, "drive_c/windows/system32")
            assertEquals("DXVK must keep dxgi.dll ownership", 0x11.toByte(), File(sys32, "dxgi.dll").readBytes()[512])
            assertTrue("d3d12.dll must be staged side-by-side", File(sys32, "d3d12.dll").isFile)
            assertTrue("d3d12core.dll must be staged side-by-side", File(sys32, "d3d12core.dll").isFile)
            for (requiredOverride in listOf("d3d12=", "d3d12core=", "dxgi=", "d3d11=", "ucrtbase=", "vcruntime140=", "winebth=d")) {
                assertTrue("WINEDLLOVERRIDES must include $requiredOverride (got $finalOverrides)", finalOverrides.contains(requiredOverride))
            }

            // 3. VK_ICD_FILENAMES & VK_DRIVER_FILES must resolve to real existing files when set
            stageMinimalX8664WineRootFixture(slot11X64Dir)
            val customIcdDir = File(workDir, "custom_gpu_drivers/bundled_turnip").apply { mkdirs() }
            val dummyTurnipSo = File(customIcdDir, "libvulkan_freedreno.so").apply {
                writeBytes(buildMinimalElf64(0xB7 /* EM_AARCH64 */))
            }
            val turnipIcdFile = File(customIcdDir, "freedreno_icd.json").apply {
                writeText("""{"file_format_version":"1.0.0","ICD":{"library_path":"${dummyTurnipSo.absolutePath}","api_version":"1.3.275"}}""")
            }
            val baseEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = linkedMapOf(),
                filesDir = workDir,
                wineRootfs = slot11X64Dir,
                nativeLibraryDir = context.applicationInfo.nativeLibraryDir,
                prefixDir = prefixDir
            )
            val runtimeEnv = wineCfg.buildRuntimeEnvironment(
                baseEnv = baseEnv,
                cacheDir = context.cacheDir,
                nativeLibraryDir = context.applicationInfo.nativeLibraryDir,
                prefixDir = prefixDir,
                filesDir = workDir
            )
            val icdPaths = listOfNotNull(runtimeEnv["VK_ICD_FILENAMES"], runtimeEnv["VK_DRIVER_FILES"])
                .flatMap { it.split(':') }
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            notes["resolvedIcdCount"] = icdPaths.size.toString()
            notes["turnipIcdExists"] = turnipIcdFile.isFile.toString()
            for (path in icdPaths) {
                assertTrue("Configured Vulkan ICD path must exist on disk: $path", File(path).isFile)
            }

            // 4. winebth & wineusb disabled registry (Start=4, ErrorControl=0) prevents ZwLoadDriver c00000e5
            val sysReg = File(prefixDir, "system.reg")
            sysReg.writeText(
                buildString {
                    appendLine("WINE REGISTRY Version 2")
                    appendLine(";; All keys relative to \\\\Machine")
                    appendLine("#arch=win64")
                    appendLine()
                    appendLine("[System\\\\ControlSet001\\\\Control\\\\Class\\\\{4d36e968-e325-11ce-bfc1-08002be10318}] 1700000000")
                    repeat(1200) { idx ->
                        appendLine("\"Entry$idx\"=\"padding_value_for_healthy_system_reg_size_$idx\"")
                    }
                }
            )
            assertTrue("disableUnsupportedAndroidDriversInSystemReg must patch system.reg", WineOleShortcutShim.disableUnsupportedAndroidDriversInSystemReg(prefixDir))
            val patchedReg = sysReg.readText()
            assertTrue("winebth service section must be written", patchedReg.contains("[System\\\\ControlSet001\\\\Services\\\\winebth]"))
            assertTrue("wineusb service section must be written", patchedReg.contains("[System\\\\ControlSet001\\\\Services\\\\wineusb]"))
            assertTrue("Disabled Start=dword:00000004 must be present", patchedReg.contains("\"Start\"=dword:00000004"))
            assertTrue("ErrorControl=dword:00000000 must be present", patchedReg.contains("\"ErrorControl\"=dword:00000000"))

            // 5. ARM64 PE launch guard rejects incompatible x86_64 Wine targets
            val appsDir = File(prefixDir, "drive_c/SnapVM_Apps").apply { mkdirs() }
            val arm64Exe = File(appsDir, "VisualCppRedist_AIO-arm64.exe").apply { writeBytes(ByteArray(2048) { 0x4D }) }
            val x64Exe = File(appsDir, "VisualCppRedist_AIO_x86_x64.exe").apply {
                writeFakePeDll(this, WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x4D)
            }
            assertTrue(
                "ARM64 installer must be blocked on x86_64 Wine",
                WineEngineFutureGuard.shouldBlockArm64PeLaunch("E:\\VisualCppRedist_AIO-arm64.exe", arm64Exe, prefixDir, isArm64WineRuntime = false)
            )
            assertFalse(
                "x86_64 installer must be allowed on x86_64 Wine",
                WineEngineFutureGuard.shouldBlockArm64PeLaunch("E:\\VisualCppRedist_AIO_x86_x64.exe", x64Exe, prefixDir, isArm64WineRuntime = false)
            )

            // 6. Auto High-DPI cap at <= 900p heights prevents installer clipping on 560 DPI phones
            val dpi720 = wineCfg.resolveEffectiveDpiScaleForDensity(560)
            val dpi900 = wineCfg.copy(screenSize = "1600x900").resolveEffectiveDpiScaleForDensity(560)
            notes["dpi720At560"] = dpi720.toString()
            notes["dpi900At560"] = dpi900.toString()
            assertEquals("720p must cap auto DPI at 96", 96, dpi720)
            assertEquals("900p must cap auto DPI at 120", 120, dpi900)
        } catch (skip: AssumptionViolatedException) {
            status = "SKIPPED"
            failureMsg = skip.message
            throw skip
        } catch (t: Throwable) {
            status = "FAIL"
            failureMsg = "${t.javaClass.simpleName}: ${t.message}"
            throw t
        } finally {
            workDir.deleteRecursively()
            notes["status"] = status
            failureMsg?.let { notes["failure"] = it }
            val (_, jsonFile) = SnapLabAutomationHooks.captureAndSaveSnapshot(
                context = context,
                testName = "${javaClass.simpleName}_$testName",
                engine = "wine_drivers",
                extraNotes = notes
            )
            if (status == "PASS") {
                assertTrue("Telemetry JSON must exist and be flushed", jsonFile.exists() && jsonFile.length() > 0L)
            }
        }
    }

    @Test
    fun test02_SnapLinux_GpuIcd_VirglFallback_EnvResolv_AndConkyDualTokenAuth() {
        val testName = "test02_SnapLinux_GpuIcd_VirglFallback_EnvResolv_AndConkyDualTokenAuth"
        val notes = linkedMapOf<String, String>()
        var status = "PASS"
        var failureMsg: String? = null
        val workDir = File(context.cacheDir, "test_lab_linux_driver_audit")
        val wasApiRunning = SnapApiBridgeServer.isRunning()
        try {
            if (workDir.exists()) workDir.deleteRecursively()
            val distroRoot = File(workDir, "debian_13/rootfs").apply { mkdirs() }
            File(distroRoot, "bin").mkdirs()
            File(distroRoot, "bin/sh").apply { writeText("#!/bin/sh\n"); setExecutable(true, false) }
            File(distroRoot, "usr/bin").mkdirs()
            File(distroRoot, "usr/bin/env").apply {
                writeBytes(buildMinimalElf64(0xB7 /* EM_AARCH64 */))
                setExecutable(true, false)
            }
            File(distroRoot, "etc").mkdirs()
            File(distroRoot, "etc/debian_version").writeText("13.0\n")

            // 1. Vulkan ICD probing across /usr/local/share/vulkan/icd.d/ and /usr/share/vulkan/icd.d/
            val localIcdDir = File(distroRoot, "usr/local/share/vulkan/icd.d").apply { mkdirs() }
            val localLibDir = File(distroRoot, "usr/local/lib").apply { mkdirs() }
            File(localLibDir, "libvulkan_freedreno.so").writeBytes(buildMinimalElf64(0xB7))
            File(localIcdDir, "turnip_icd.aarch64.json").writeText(
                """{"ICD":{"library_path":"/usr/local/lib/libvulkan_freedreno.so","api_version":"1.3.275"}}"""
            )
            val resolvedLocal = SnapLinuxContainerEngine.resolveGuestVulkanIcd(distroRoot, preferTurnip = true)
            assertEquals("/usr/local/share/vulkan/icd.d/turnip_icd.aarch64.json", resolvedLocal.turnipIcdGuestPath)

            val usrShareIcdDir = File(distroRoot, "usr/share/vulkan/icd.d").apply { mkdirs() }
            val usrLibDir = File(distroRoot, "usr/lib/aarch64-linux-gnu").apply { mkdirs() }
            File(usrLibDir, "libvulkan_freedreno.so").writeBytes(buildMinimalElf64(0xB7))
            File(usrShareIcdDir, "freedreno_icd.aarch64.json").writeText(
                """{"ICD":{"library_path":"/usr/lib/aarch64-linux-gnu/libvulkan_freedreno.so","api_version":"1.3.275"}}"""
            )
            val resolvedUsr = SnapLinuxContainerEngine.resolveGuestVulkanIcd(distroRoot, preferTurnip = true)
            assertEquals("/usr/share/vulkan/icd.d/freedreno_icd.aarch64.json", resolvedUsr.turnipIcdGuestPath)

            // 2. AUTO backend falls back to VirGL before llvmpipe when Turnip or /dev/kgsl-3d0 is absent
            val noTurnipRoot = File(workDir, "no_turnip/rootfs").apply { mkdirs() }
            File(noTurnipRoot, "usr/bin").mkdirs()
            File(noTurnipRoot, "usr/bin/env").apply { writeBytes(buildMinimalElf64(0xB7)); setExecutable(true, false) }
            File(noTurnipRoot, "tmp").mkdirs()
            File(noTurnipRoot, "tmp/.virgl_test").writeText("") // Active SnapVirgl3dSidecar socket marker

            val fakeProot = File(workDir, "bin/proot").apply {
                parentFile?.mkdirs()
                writeBytes(buildMinimalElf64(0xB7))
                setExecutable(true, false)
            }
            val autoCfg = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "lab_auto_virgl",
                name = "Lab Auto VirGL",
                distroId = "debian_13",
                gpuBackend = SnapLinuxContainerConfigStore.LinuxGpuBackend.AUTO
            )
            val (prootCmd, _) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = fakeProot,
                filesDir = workDir,
                cacheDir = context.cacheDir,
                distroRoot = noTurnipRoot,
                guestCommand = listOf("/bin/sh", "-c", "env"),
                config = autoCfg,
                isAdrenoGpu = true
            )
            notes["virglBundled"] = SnapVirgl3dSidecar.isBundled(context.applicationInfo.nativeLibraryDir).toString()
            assertTrue("AUTO backend without Turnip must fall back to VirGL virpipe when socket exists", prootCmd.any { it == "GALLIUM_DRIVER=virpipe" })
            assertFalse("AUTO backend with active VirGL socket must NOT downgrade to llvmpipe", prootCmd.any { it == "GALLIUM_DRIVER=llvmpipe" })
            assertTrue("PRoot command must wire /usr/bin/env cleanly", prootCmd.contains("/usr/bin/env"))

            val sessionScript = SnapLinuxDesktopSessionManager.writeDesktopSessionScript(
                distroRoot = noTurnipRoot,
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                config = autoCfg,
                isAdrenoGpu = true
            ).readText()
            val virglIdx = sessionScript.indexOf("export GALLIUM_DRIVER=\"virpipe\"")
            val llvmIdx = sessionScript.indexOf("export GALLIUM_DRIVER=\"llvmpipe\"")
            assertTrue("Session script must select VirGL before llvmpipe", virglIdx in 0 until llvmIdx)

            // 3. /etc/resolv.conf provisioning
            SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                distroRoot = distroRoot,
                distroId = "debian_13",
                pkgManager = SnapLinuxContainerEngine.PackageManagerKind.APT,
                liveDnsServers = listOf("8.8.8.8", "1.1.1.1")
            )
            val resolvConf = File(distroRoot, "etc/resolv.conf")
            assertTrue("/etc/resolv.conf must be provisioned", resolvConf.isFile)
            val resolvText = resolvConf.readText()
            assertTrue("resolv.conf must contain 8.8.8.8", resolvText.contains("nameserver 8.8.8.8"))
            assertTrue("resolv.conf must contain 1.1.1.1", resolvText.contains("nameserver 1.1.1.1"))

            // 4. Conky HUD dual-token auth (Authorization: Bearer + X-SnapAPI-Token) without unauthorized errors
            val apiPort = SnapApiBridgeServer.start(context)
            val apiToken = SnapApiBridgeServer.sessionToken
            notes["snapApiPort"] = apiPort.toString()

            SnapOsThemeAndBrandingEngine.injectSnapLinuxDesktopThemeSuite(
                distroRoot = distroRoot,
                apiPort = apiPort,
                apiToken = apiToken
            )
            SnapLinuxPowerOsSuiteEngine.writeRofiAndConkyConfigs(distroRoot)
            SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(distroRoot, apiPort, apiToken)

            val snapBatteryScript = File(distroRoot, "usr/local/bin/snap-battery").readText()
            val snapThermalsScript = File(distroRoot, "usr/local/bin/snap-thermals").readText()
            assertTrue("snap-battery must send Authorization: Bearer header", snapBatteryScript.contains("Authorization: Bearer"))
            assertTrue("snap-battery must send X-SnapAPI-Token header", snapBatteryScript.contains("X-SnapAPI-Token:"))
            assertTrue("snap-thermals must send Authorization: Bearer header", snapThermalsScript.contains("Authorization: Bearer"))
            assertTrue("snap-thermals must send X-SnapAPI-Token header", snapThermalsScript.contains("X-SnapAPI-Token:"))

            val (bearerCode, bearerBody) = httpGet("http://127.0.0.1:$apiPort/v1/telemetry", mapOf("Authorization" to "Bearer $apiToken"))
            val (headerCode, headerBody) = httpGet("http://127.0.0.1:$apiPort/v1/telemetry", mapOf("X-SnapAPI-Token" to apiToken))
            val (dualCode, dualBody) = httpGet(
                "http://127.0.0.1:$apiPort/v1/telemetry",
                mapOf("Authorization" to "Bearer $apiToken", "X-SnapAPI-Token" to apiToken)
            )
            val (unauthCode, _) = httpGet("http://127.0.0.1:$apiPort/v1/telemetry", emptyMap())

            assertEquals("Bearer token auth must return 200", 200, bearerCode)
            assertEquals("X-SnapAPI-Token auth must return 200", 200, headerCode)
            assertEquals("Dual-token auth must return 200", 200, dualCode)
            assertEquals("Missing token must return 401", 401, unauthCode)
            assertFalse("Telemetry response must never contain unauthorized", dualBody.contains("unauthorized", ignoreCase = true))
            val json = JSONObject(dualBody)
            assertTrue("Telemetry JSON must contain batteryPercent", json.has("batteryPercent"))
            notes["liveTelemetryBattery"] = json.optInt("batteryPercent", -1).toString()
            notes["bearerBodyLen"] = bearerBody.length.toString()
            notes["headerBodyLen"] = headerBody.length.toString()
        } catch (skip: AssumptionViolatedException) {
            status = "SKIPPED"
            failureMsg = skip.message
            throw skip
        } catch (t: Throwable) {
            status = "FAIL"
            failureMsg = "${t.javaClass.simpleName}: ${t.message}"
            throw t
        } finally {
            if (!wasApiRunning) runCatching { SnapApiBridgeServer.stop() }
            workDir.deleteRecursively()
            notes["status"] = status
            failureMsg?.let { notes["failure"] = it }
            val (_, jsonFile) = SnapLabAutomationHooks.captureAndSaveSnapshot(
                context = context,
                testName = "${javaClass.simpleName}_$testName",
                engine = "linux_drivers",
                extraNotes = notes
            )
            if (status == "PASS") {
                assertTrue("Telemetry JSON must exist and be flushed", jsonFile.exists() && jsonFile.length() > 0L)
            }
        }
    }

    @Test
    fun test03_Qemu_VenusProbe_ViewerNegotiation_CowDiscard_ForceKill_AndAvfTier0() {
        val testName = "test03_Qemu_VenusProbe_ViewerNegotiation_CowDiscard_ForceKill_AndAvfTier0"
        val notes = linkedMapOf<String, String>()
        var status = "PASS"
        var failureMsg: String? = null
        val workDir = File(context.cacheDir, "test_lab_qemu_hypervisor_audit")
        val pmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            if (workDir.exists()) workDir.deleteRecursively()
            workDir.mkdirs()

            // 1. QEMU Venus (virtio-gpu-gl-venus) capability probing + safe 2D Anti-BSOD fallback
            val venusCaps = QemuCapabilities(
                supportedDisplayBackends = setOf("egl-headless", "vnc", "spice", "sdl"),
                supportedAccelerators = setOf("tcg"),
                supportedDevices = setOf("virtio-gpu-gl-venus", "virtio-gpu-gl-pci", "virtio-gpu-pci"),
                hasDrmRenderNode = true,
                probeSucceeded = true
            )
            val venusRes = resolveVenusOrSafeGpuCard(
                requestedVga = "virtio-gpu-gl-venus",
                requestedGpuAccelMode = "VULKAN_VENUS",
                capabilities = venusCaps,
                hostVulkanReady = true,
                virglBundled = true,
                isArm64Guest = true,
                isLegacyXpCompat = false
            )
            assertEquals("virtio-gpu-gl-venus", venusRes.selectedCard)
            assertEquals("VULKAN_VENUS", venusRes.selectedGpuAccelMode)
            assertTrue("Venus must be enabled when caps + host Vulkan ready", venusRes.venusEnabled)

            val headlessCaps = QemuCapabilities(
                supportedDisplayBackends = setOf("vnc", "none"),
                supportedAccelerators = setOf("tcg"),
                supportedDevices = setOf("virtio-gpu-pci"),
                hasDrmRenderNode = false,
                probeSucceeded = true
            )
            val safe2dRes = resolveVenusOrSafeGpuCard(
                requestedVga = "virtio-gpu-gl-venus",
                requestedGpuAccelMode = "VULKAN_VENUS",
                capabilities = headlessCaps,
                hostVulkanReady = false,
                virglBundled = false,
                isArm64Guest = true,
                isLegacyXpCompat = false
            )
            assertEquals("virtio-gpu-pci", safe2dRes.selectedCard)
            assertEquals("STANDARD_2D", safe2dRes.selectedGpuAccelMode)
            assertFalse("Headless build must not force Venus", safe2dRes.venusEnabled)

            val antiBsodXp = resolveVenusOrSafeGpuCard(
                requestedVga = "virtio-gpu-gl-venus",
                requestedGpuAccelMode = "VULKAN_VENUS",
                capabilities = venusCaps,
                hostVulkanReady = true,
                virglBundled = true,
                isArm64Guest = false,
                isLegacyXpCompat = true
            )
            assertEquals("Legacy XP Anti-BSOD must lock VGA to std", "std", antiBsodXp.selectedCard)
            assertEquals("STANDARD_2D", antiBsodXp.selectedGpuAccelMode)

            // 2. Tight/ZRLE + SPICE/SDL2 viewer negotiation
            val fakeNativeDir = File(workDir, "native_libs").apply { mkdirs() }
            val headlessViewer = QemuNativeViewerProbe.probe(fakeNativeDir, headlessCaps)
            assertEquals(QemuNativeViewerProbe.ViewerBackend.VNC_TIGHT_ZRLE_UNIX, headlessViewer.selectedBackend)
            assertTrue(headlessViewer.supportsTightZrleVnc)

            File(fakeNativeDir, "libSDL2-2.0.so").writeBytes(buildMinimalElf64(0xB7))
            val sdlViewer = QemuNativeViewerProbe.probe(fakeNativeDir, venusCaps, preferSpiceOverSdl = true)
            assertEquals(QemuNativeViewerProbe.ViewerBackend.SDL2_NATIVE, sdlViewer.selectedBackend)

            File(fakeNativeDir, "libspice-server.so").writeBytes(buildMinimalElf64(0xB7))
            val spiceViewer = QemuNativeViewerProbe.probe(fakeNativeDir, venusCaps, preferSpiceOverSdl = true)
            assertEquals(QemuNativeViewerProbe.ViewerBackend.SPICE_NATIVE, spiceViewer.selectedBackend)

            val localEncodings = VncClient.choosePreferredEncodings(useRgb565 = false, isLocalIpc = true)
            val lanEncodings = VncClient.choosePreferredEncodings(useRgb565 = false, isLocalIpc = false)
            assertTrue("Local VNC must advertise ZRLE", VncClient.ENCODING_ZRLE in localEncodings)
            assertTrue("Local VNC must advertise Tight", VncClient.ENCODING_TIGHT in localEncodings)
            assertTrue("LAN VNC must advertise Tight", VncClient.ENCODING_TIGHT in lanEncodings)
            assertTrue("LAN VNC must advertise ZRLE", VncClient.ENCODING_ZRLE in lanEncodings)

            // 3. CoW overlay discard leaving base image SHA-256 unchanged
            val baseDisk = File(workDir, "base_disk.qcow2")
            val overlayDisk = File(workDir, "cow_overlay.qcow2")
            writeValidQcow2Header(baseDisk, 64L * 1024L * 1024L)
            val shaBefore = computeSha256(baseDisk)
            writeValidQcow2Header(overlayDisk, 64L * 1024L * 1024L, backingPath = baseDisk.absolutePath)
            val snapMgr = QemuLiveSnapshotManager(workDir)
            val parsedOverlay = snapMgr.inspectQcow2Header(overlayDisk)
            assertTrue("Overlay must parse as valid QCOW2", parsedOverlay.validQcow2)
            assertEquals(baseDisk.absolutePath, parsedOverlay.backingFilePath)
            assertTrue("Overlay discard must succeed", overlayDisk.delete())
            assertEquals("Base image SHA-256 must be bit-identical after CoW discard", shaBefore, computeSha256(baseDisk))

            // 4. Force Kill VM cleanup lifecycle
            val pm = QemuProcessManager(context, SafStorageHelper(context), pmScope)
            pm.stopActiveVm(force = true)
            pm.shutdown()
            assertEquals("Force-killed idle QemuProcessManager must settle in STOPPED", QemuProcessState.STOPPED, pm.processState.value)

            // 5. AvfTier0LinuxBridge probing on API 35-37 vs PRoot fallback on older APIs + live device probe
            val liveAvf = AvfVirtualMachineRunner.probeAvfCapabilities(context)
            val liveDecision = AvfTier0LinuxBridge.resolveExecutionDecision(
                input = AvfTier0LinuxBridge.Tier0CapabilityInput.fromLiveAvf(liveAvf, availableHostRamMb = 4096L)
            )
            notes["hostSdkInt"] = Build.VERSION.SDK_INT.toString()
            notes["liveAvfTier"] = liveDecision.tier.id
            notes["liveAvfReason"] = liveDecision.reason

            val api37AvfDecision = AvfTier0LinuxBridge.resolveExecutionDecision(
                input = AvfTier0LinuxBridge.Tier0CapabilityInput(
                    sdkInt = 37,
                    isArm64Host = true,
                    hasAvfFeature = true,
                    hasVmmClass = true,
                    hasManageVmPermission = true,
                    canRunNonProtectedVm = true,
                    availableHostRamMb = 6144L
                ),
                requestedRamMb = 3072,
                gpuPlan = GpuDriverManager.HostVulkanPassthroughPlan(
                    architecture = GpuDriverManager.GpuArchitecture.ADRENO_8XX,
                    activeBackendId = "venus",
                    displayLabel = "Venus Vulkan",
                    usesHostVulkanPassthrough = true,
                    usesVenus3d = true,
                    usesVirglFallback = false,
                    recommendedQemuGpuMode = "VULKAN_VENUS",
                    reason = "Lab simulated Adreno 8xx Venus",
                    env = emptyMap()
                )
            )
            assertEquals(AvfTier0LinuxBridge.LinuxExecutionTier.AVF_PKVM_TIER0, api37AvfDecision.tier)
            assertTrue("API 37 AVF Tier-0 must eliminate PRoot ptrace", api37AvfDecision.tier.eliminatesProotPtrace)
            assertTrue("API 37 AVF Tier-0 must enable full browser sandbox", api37AvfDecision.tier.supportsFullBrowserSandbox)
            assertEquals("gfxstream", api37AvfDecision.gpuBackend)

            val vmJson = AvfTier0LinuxBridge.buildFerrochromeLinuxConfigJson(
                vmName = "SnapLinux-API37",
                rootfsDiskPath = "/data/local/tmp/debian.img",
                sharedFolderHostPath = workDir.absolutePath,
                decision = api37AvfDecision
            )
            val parsedVmJson = JSONObject(vmJson)
            assertEquals("gfxstream", parsedVmJson.getJSONObject("gpu").getString("backend"))

            val legacyApi33Decision = AvfTier0LinuxBridge.resolveExecutionDecision(
                input = AvfTier0LinuxBridge.Tier0CapabilityInput(
                    sdkInt = 33,
                    isArm64Host = true,
                    hasAvfFeature = false,
                    canRunNonProtectedVm = false,
                    canRunProtectedVm = false
                )
            )
            assertEquals(AvfTier0LinuxBridge.LinuxExecutionTier.PROOT_TIER1_FALLBACK, legacyApi33Decision.tier)
            assertFalse("Older API without AVF must fall back to PRoot", legacyApi33Decision.tier.eliminatesProotPtrace)
        } catch (skip: AssumptionViolatedException) {
            status = "SKIPPED"
            failureMsg = skip.message
            throw skip
        } catch (t: Throwable) {
            status = "FAIL"
            failureMsg = "${t.javaClass.simpleName}: ${t.message}"
            throw t
        } finally {
            pmScope.cancel()
            workDir.deleteRecursively()
            notes["status"] = status
            failureMsg?.let { notes["failure"] = it }
            val (_, jsonFile) = SnapLabAutomationHooks.captureAndSaveSnapshot(
                context = context,
                testName = "${javaClass.simpleName}_$testName",
                engine = "qemu_hypervisor",
                extraNotes = notes
            )
            if (status == "PASS") {
                assertTrue("Telemetry JSON must exist and be flushed", jsonFile.exists() && jsonFile.length() > 0L)
            }
        }
    }

    // --- Helpers ---

    private fun httpGet(urlStr: String, headers: Map<String, String>): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 3000
            readTimeout = 3000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            code to body
        } finally {
            conn.disconnect()
        }
    }

    private fun buildMinimalElf64(eMachine: Int): ByteArray = ByteArray(64).apply {
        this[0] = 0x7F
        this[1] = 'E'.code.toByte()
        this[2] = 'L'.code.toByte()
        this[3] = 'F'.code.toByte()
        this[4] = 2 // ELFCLASS64
        this[5] = 1 // ELFDATA2LSB
        this[6] = 1 // EV_CURRENT
        this[16] = 2 // ET_EXEC
        this[18] = (eMachine and 0xFF).toByte()
        this[19] = ((eMachine ushr 8) and 0xFF).toByte()
    }

    private fun stageMinimalX8664WineRootFixture(rootDir: File) {
        val binDir = File(rootDir, "bin").apply { mkdirs() }
        val elf = buildMinimalElf64(0x3E /* EM_X86_64 */)
        listOf("wine", "wine64", "wine-preloader").forEach { name ->
            File(binDir, name).apply {
                writeBytes(elf)
                setExecutable(true, false)
            }
        }
    }

    private fun writeFakePeDll(file: File, machine: Int, optMagic: Int, payloadByte: Byte) {
        file.parentFile?.mkdirs()
        val buf = ByteArray(2048) { payloadByte }
        buf[0] = 'M'.code.toByte()
        buf[1] = 'Z'.code.toByte()
        val peOff = 0x80
        ByteBuffer.wrap(buf, 0x3C, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(peOff)
        buf[peOff] = 'P'.code.toByte()
        buf[peOff + 1] = 'E'.code.toByte()
        buf[peOff + 2] = 0
        buf[peOff + 3] = 0
        ByteBuffer.wrap(buf, peOff + 4, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(machine.toShort())
        ByteBuffer.wrap(buf, peOff + 24, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(optMagic.toShort())
        file.writeBytes(buf)
    }

    private fun writeValidQcow2Header(file: File, virtualSizeBytes: Long, backingPath: String? = null) {
        val backingBytes = backingPath?.toByteArray(Charsets.UTF_8)
        val backingOffset = if (backingBytes != null) 72L else 0L
        val backingSize = backingBytes?.size ?: 0
        val totalSize = (72 + backingSize + 511) / 512 * 512
        val bb = ByteBuffer.allocate(totalSize.coerceAtLeast(72)).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(0x514649fb)
        bb.putInt(3)
        bb.putLong(backingOffset)
        bb.putInt(backingSize)
        bb.putInt(16)
        bb.putLong(virtualSizeBytes)
        bb.putInt(0)
        bb.putInt(0)
        bb.putLong(0L)
        bb.putLong(0L)
        bb.putInt(0)
        bb.putInt(0)
        bb.putLong(0L)
        if (backingBytes != null) bb.put(backingBytes)
        file.outputStream().use { it.write(bb.array()) }
    }

    private fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            var n: Int
            while (input.read(buf).also { n = it } != -1) md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
