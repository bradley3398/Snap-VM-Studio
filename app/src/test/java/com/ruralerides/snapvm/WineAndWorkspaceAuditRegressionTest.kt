package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.BionicWineRuntimeOption
import com.ruralerides.snapvm.engine.HostSystemSpecs
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapSyncAndSnapboxEngine
import com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix
import com.ruralerides.snapvm.engine.VmSoftwareManager
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.WineAutoDllManager
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineContainerProcessManager
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WineFileWiringAndCustomImport
import com.ruralerides.snapvm.engine.WineLaunchSpecBuilder
import com.ruralerides.snapvm.engine.WineOleShortcutShim
import com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup
import com.ruralerides.snapvm.engine.WineUserAccount
import com.ruralerides.snapvm.engine.WineUserAccountManager
import com.ruralerides.snapvm.ui.screens.SnapOsHubSection
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WineAndWorkspaceAuditRegressionTest {

    private fun writeFakePeDll(file: File, machine: Int, optMagic: Int, payloadByte: Byte = 0x55) {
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

    @Test
    fun `VCREDIST_AIO_WIN github asset resolver never falls back to arm64 exe`() {
        val assets = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("name", "VisualCppRedist_AIO-arm64.exe")
                    put("browser_download_url", "https://example.invalid/VisualCppRedist_AIO-arm64.exe")
                }
            )
            put(
                JSONObject().apply {
                    put("name", "VisualCppRedist_AIO_x86_x64.exe")
                    put("browser_download_url", "https://example.invalid/VisualCppRedist_AIO_x86_x64.exe")
                }
            )
            put(
                JSONObject().apply {
                    put("name", "VisualCppRedist_AIO_x86_x64_88.zip")
                    put("browser_download_url", "https://example.invalid/VisualCppRedist_AIO_x86_x64_88.zip")
                }
            )
        }
        val pkg = VmSoftwarePackageId.VCREDIST_AIO_WIN
        val picked = VmSoftwareManager.selectBestGithubReleaseAsset(
            assets = assets,
            pattern = pkg.githubAssetPattern!!,
            supportedArchs = pkg.supportedArchs,
            supportedOsFamilies = pkg.supportedOsFamilies
        )
        assertNotNull(picked)
        assertEquals("VisualCppRedist_AIO_x86_x64.exe", picked!!.second)

        val zipOnlyAssets = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("name", "VisualCppRedist_AIO-arm64.exe")
                    put("browser_download_url", "https://example.invalid/VisualCppRedist_AIO-arm64.exe")
                }
            )
            put(
                JSONObject().apply {
                    put("name", "VisualCppRedist_AIO_x86_x64_88.zip")
                    put("browser_download_url", "https://example.invalid/VisualCppRedist_AIO_x86_x64_88.zip")
                }
            )
        }
        val pickedZip = VmSoftwareManager.selectBestGithubReleaseAsset(
            assets = zipOnlyAssets,
            pattern = pkg.githubAssetPattern,
            supportedArchs = pkg.supportedArchs,
            supportedOsFamilies = pkg.supportedOsFamilies
        )
        assertNotNull(pickedZip)
        assertEquals("VisualCppRedist_AIO_x86_x64_88.zip", pickedZip!!.second)
    }

    @Test
    fun `auto High-DPI scaling is capped by virtual desktop height to prevent off-screen installers`() {
        val cfg720 = WineContainerConfig(containerId = 1, screenSize = "1280x720", dpiScale = 96, autoHighDpiScaling = true)
        val cfg900 = WineContainerConfig(containerId = 1, screenSize = "1600x900", dpiScale = 96, autoHighDpiScaling = true)
        val cfg1080 = WineContainerConfig(containerId = 1, screenSize = "1920x1080", dpiScale = 96, autoHighDpiScaling = true)
        val cfg1440 = WineContainerConfig(containerId = 1, screenSize = "2560x1440", dpiScale = 96, autoHighDpiScaling = true)
        val cfg4k = WineContainerConfig(containerId = 1, screenSize = "3840x2160", dpiScale = 96, autoHighDpiScaling = true)
        val explicit144 = WineContainerConfig(containerId = 1, screenSize = "1280x720", dpiScale = 144, autoHighDpiScaling = true)

        assertEquals(96, cfg720.resolveEffectiveDpiScaleForDensity(560))
        assertEquals(120, cfg900.resolveEffectiveDpiScaleForDensity(560))
        assertEquals(120, cfg1080.resolveEffectiveDpiScaleForDensity(560))
        assertEquals(144, cfg1440.resolveEffectiveDpiScaleForDensity(560))
        assertEquals(192, cfg4k.resolveEffectiveDpiScaleForDensity(560))
        assertEquals(144, explicit144.resolveEffectiveDpiScaleForDensity(560))
        assertEquals(144, explicit144.resolveEffectiveDpiScale(context = null))
    }

    @Test
    fun `shouldBlockArm64PeLaunch blocks ARM64 SFX installer by name on x86_64 Wine and sync prunes it`() {
        val root = Files.createTempDirectory("snapvm_arm64_sfx_test").toFile()
        try {
            val prefix = File(root, "wine_prefix_vm_1").apply { mkdirs() }
            val appsDir = File(prefix, "drive_c/SnapVM_Apps").apply { mkdirs() }
            val arm64Sfx = File(appsDir, "VisualCppRedist_AIO-arm64.exe").apply { writeBytes(ByteArray(2048) { 0x4D }) }
            val x64Exe = File(appsDir, "VisualCppRedist_AIO_x86_x64.exe").apply { writeBytes(ByteArray(2048) { 0x4D }) }

            assertTrue(
                WineEngineFutureGuard.shouldBlockArm64PeLaunch(
                    guestCommand = "E:\\VisualCppRedist_AIO-arm64.exe",
                    hostTargetFile = arm64Sfx,
                    prefixDir = prefix,
                    isArm64WineRuntime = false
                )
            )
            assertFalse(
                WineEngineFutureGuard.shouldBlockArm64PeLaunch(
                    guestCommand = "E:\\VisualCppRedist_AIO_x86_x64.exe",
                    hostTargetFile = x64Exe,
                    prefixDir = prefix,
                    isArm64WineRuntime = false
                )
            )

            WineContainerConfigStore.syncCatalogToWinePrefix(
                filesDir = root,
                containerId = 1,
                prefixDir = prefix,
                isArm64Wine = false
            )
            assertFalse("Stale ARM64 installer must be pruned from x86_64 E:\\", arm64Sfx.exists())
            assertTrue("x86_x64 installer must remain intact", x64Exe.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `winebth ZwLoadDriver guard disables service in system reg, live reg file, DLL overrides, and log classifier`() {
        val prefix = Files.createTempDirectory("snapvm_winebth_guard_test").toFile()
        try {
            val sysReg = File(prefix, "system.reg")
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
            assertTrue(WineOleShortcutShim.disableUnsupportedAndroidDriversInSystemReg(prefix))
            val updated = sysReg.readText()
            assertTrue(updated.contains("[System\\\\ControlSet001\\\\Services\\\\winebth]"))
            assertTrue(updated.contains("\"Start\"=dword:00000004"))
            assertTrue(updated.contains("\"ErrorControl\"=dword:00000000"))

            val overrides = WineLaunchSpecBuilder.buildWineDllOverrides(
                existingOverrides = "d3d11=n,b;vulkan-1=d",
                isWinebootInit = false,
                hasLibGl = true,
                disableWineVulkan = false
            )
            assertTrue(overrides.contains("winebth=d"))
            assertTrue(overrides.contains("winebth.sys=d"))
            assertFalse("vulkan-1=d must be stripped when Vulkan is enabled", overrides.contains("vulkan-1=d"))

            val bootOverrides = WineLaunchSpecBuilder.buildWineDllOverrides(
                existingOverrides = null,
                isWinebootInit = true,
                hasLibGl = true
            )
            assertTrue(bootOverrides.contains("winebth.sys=d"))

            val liveReg = WineUserAccountManager.buildLiveUacAndAccountRegFileContent(
                WineUserAccount(username = "Bradley", domain = "LOCALHOST", passwordless = true)
            )
            assertTrue(liveReg.contains("[HKEY_LOCAL_MACHINE\\System\\CurrentControlSet\\Services\\winebth]"))
            assertTrue(liveReg.contains("\"Start\"=dword:00000004"))

            assertTrue(
                WineContainerProcessManager.isBenignWineDiagnosticLine(
                    "00c8:err:ntoskrnl:ZwLoadDriver failed to create driver L\"\\Registry\\Machine\\System\\CurrentControlSet\\Services\\winebth\": c00000e5"
                )
            )
            assertTrue(
                WineContainerProcessManager.isBenignWineDiagnosticLine(
                    "01e8:err:seh:install_bpf Native libs are being loaded in low addresses, not installing seccomp."
                )
            )
            assertFalse(
                WineContainerProcessManager.isBenignWineDiagnosticLine(
                    "00c8:err:ntoskrnl:ZwLoadDriver failed to create driver L\"\\Registry\\Machine\\System\\CurrentControlSet\\Services\\customdrv\": c00000e5"
                )
            )
        } finally {
            prefix.deleteRecursively()
        }
    }

    @Test
    fun `WineAutoDllManager stages VKD3D-Proton side-by-side with DXVK without overwriting DXVK dxgi and splits x64 vs x86`() {
        val root = Files.createTempDirectory("snapvm_wine_dll_loading_test").toFile()
        try {
            val prefix = File(root, "wine_prefix_vm_1").apply { mkdirs() }
            // Create DXVK (x64 + x86) with dxgi payload byte 0x11
            writeFakePeDll(File(root, "wine_dxvk_gplasync/x64/d3d11.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x11)
            writeFakePeDll(File(root, "wine_dxvk_gplasync/x64/dxgi.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x11)
            writeFakePeDll(File(root, "wine_dxvk_gplasync/x32/d3d11.dll"), WineAutoDllManager.PE_MACHINE_I386, WineAutoDllManager.PE_OPT_MAGIC_PE32, 0x12)
            // Create VKD3D-Proton (x64 + x86) with dxgi payload byte 0x22 (must NOT overwrite DXVK's dxgi)
            writeFakePeDll(File(root, "wine_vkd3d/x64/d3d12.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x22)
            writeFakePeDll(File(root, "wine_vkd3d/x64/d3d12core.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x22)
            writeFakePeDll(File(root, "wine_vkd3d/x64/dxgi.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x22)
            writeFakePeDll(File(root, "wine_vkd3d/x86/d3d12.dll"), WineAutoDllManager.PE_MACHINE_I386, WineAutoDllManager.PE_OPT_MAGIC_PE32, 0x23)

            val cfg = WineContainerConfig(containerId = 1, dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC)
            val sync = WineAutoDllManager.syncPrefixDlls(
                filesDir = root,
                prefixDir = prefix,
                config = cfg,
                isArm64EcRuntime = false
            )
            val sys32 = File(prefix, "drive_c/windows/system32")
            val syswow64 = File(prefix, "drive_c/windows/syswow64")
            assertTrue("64-bit d3d11.dll staged in system32", File(sys32, "d3d11.dll").isFile)
            assertTrue("64-bit d3d12.dll staged in system32", File(sys32, "d3d12.dll").isFile)
            assertTrue("64-bit d3d12core.dll staged in system32", File(sys32, "d3d12core.dll").isFile)
            assertTrue("32-bit d3d11.dll staged in syswow64", File(syswow64, "d3d11.dll").isFile)
            assertTrue("32-bit d3d12.dll staged in syswow64", File(syswow64, "d3d12.dll").isFile)
            assertEquals("DXVK must retain ownership of dxgi.dll", 0x11.toByte(), File(sys32, "dxgi.dll").readBytes()[512])
            assertTrue("Merged overrides must enable d3d12=n,b", sync.mergedOverrides.contains("d3d12=n,b"))
            assertTrue("Merged overrides must enable d3d12core=n,b", sync.mergedOverrides.contains("d3d12core=n,b"))
            assertTrue("Merged overrides must enable d3d11=n,b", sync.mergedOverrides.contains("d3d11=n,b"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `SnapLinux resolves local Turnip ICDs, falls back to VirGL before llvmpipe, and provisions GLX and ALSA-Pulse drivers`() {
        val distroRoot = Files.createTempDirectory("snapvm_linux_drv_test").toFile()
        try {
            // 1. Validate /usr/local/share/vulkan/icd.d/turnip_icd.aarch64.json discovery with matching .so
            val icdDir = File(distroRoot, "usr/local/share/vulkan/icd.d").apply { mkdirs() }
            val libDir = File(distroRoot, "usr/local/lib").apply { mkdirs() }
            File(libDir, "libvulkan_freedreno.so").writeBytes(ByteArray(64) { 0x7F })
            File(icdDir, "turnip_icd.aarch64.json").writeText(
                """{"ICD":{"library_path":"/usr/local/lib/libvulkan_freedreno.so","api_version":"1.3.275"}}"""
            )
            val resolved = SnapLinuxContainerEngine.resolveGuestVulkanIcd(distroRoot, preferTurnip = true)
            assertEquals("/usr/local/share/vulkan/icd.d/turnip_icd.aarch64.json", resolved.turnipIcdGuestPath)

            // 2. Validate session script includes /usr/local ICD validation + VirGL virpipe fallback before llvmpipe
            val scriptFile = SnapLinuxDesktopSessionManager.writeDesktopSessionScript(
                distroRoot = distroRoot,
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                config = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                    containerId = "debian_13_test",
                    name = "Debian 13 Test",
                    distroId = "debian_13",
                    gpuBackend = SnapLinuxContainerConfigStore.LinuxGpuBackend.AUTO
                ),
                isAdrenoGpu = true
            )
            val script = scriptFile.readText()
            assertTrue(script.contains("_snap_icd_ok()"))
            assertTrue(script.contains("/usr/local/share/vulkan/icd.d/turnip_icd.aarch64.json"))
            assertTrue(script.contains("elif [ -S /tmp/.virgl_test ]; then"))
            assertTrue(script.contains("export GALLIUM_DRIVER=\"virpipe\""))

            // 3. Validate essential Linux graphics + audio driver packages across package managers
            val aptPkgs = SnapLinuxHardeningAndProvisionEngine.tier2OptionalPlumbingPackages(SnapLinuxContainerEngine.PackageManagerKind.APT)
            assertTrue("libglx-mesa0" in aptPkgs)
            assertTrue("libasound2-plugins" in aptPkgs)
            val apkPkgs = SnapLinuxHardeningAndProvisionEngine.tier2OptionalPlumbingPackages(SnapLinuxContainerEngine.PackageManagerKind.APK)
            assertTrue("mesa-vulkan-swrast" in apkPkgs)
            assertTrue("alsa-plugins-pulse" in apkPkgs)
        } finally {
            distroRoot.deleteRecursively()
        }
    }

    @Test
    fun `Proton 9 and 10 are excluded from user-facing runtime pickers and guided recommendations`() {
        assertFalse(BionicWineRuntimeOption.PROTON_9_0 in BionicWineRuntimeOption.visibleUserOptions)
        assertEquals(
            listOf(
                BionicWineRuntimeOption.VANILLA_WINE,
                BionicWineRuntimeOption.PROTON_11_X64,
                BionicWineRuntimeOption.PROTON_11_ARM64EC
            ),
            BionicWineRuntimeOption.visibleUserOptions
        )
        assertFalse(
            WineFileWiringAndCustomImport.CustomImportTarget.PROTON_9_10 in
                WineFileWiringAndCustomImport.CustomImportTarget.visibleUserTargets
        )
        val retroSpecs = HostSystemSpecs(
            socLabel = "Snapdragon 8 Elite",
            supportedAbis = listOf("arm64-v8a"),
            cpuCoreCount = 8,
            totalRamMb = 12288,
            availableRamMb = 6400,
            hostNetworkConnected = true,
            hostNetworkTransport = "Wi-Fi",
            hostRxBytes = 0L,
            hostTxBytes = 0L,
            vulkanSupported = true,
            vulkanVersionLabel = "Vulkan 1.3",
            adrenoTurnipDetected = true,
            deviceManufacturer = "Samsung",
            deviceModel = "Galaxy S25 Ultra"
        )
        val retroHw = UniversalCompatibilityMatrix.classifyHostProfile(
            gpuRenderer = "Adreno (TM) 830",
            isVulkan13OrHigher = true,
            virtualAddressBits = 48,
            pageSizeBytes = 16384L,
            hasKvmDevice = false
        )
        val retroPlan = WineProtonCatalogAndGuidedSetup.buildGuidedSetupPlan(
            hostSpecs = retroSpecs,
            hwProfile = retroHw,
            goal = WineProtonCatalogAndGuidedSetup.GuidedWorkloadGoal.CLASSIC_RETRO_32BIT
        )
        assertEquals(BionicWineRuntimeOption.PROTON_11_X64, retroPlan.recommendedSlot)
    }

    @Test
    fun `Linux workspace no longer contains QEMU ISOs and defaults to SnapLinux`() {
        val names = SnapOsHubSection.entries.map { it.name }
        assertFalse("QEMU_ISOS must live in VMs workspace, not Linux workspace", "QEMU_ISOS" in names)
        assertEquals(SnapOsHubSection.SNAPLINUX, SnapOsHubSection.entries.first())
    }

    @Test
    fun `exportSnapboxV2 deduplicates identically named config files from multiple containers`() = runBlocking {
        val root = Files.createTempDirectory("snapvm_snapbox_export_test").toFile()
        try {
            val c1 = File(root, "linux/debian_13").apply { mkdirs() }
            val c2 = File(root, "linux/ubuntu_24").apply { mkdirs() }
            val f1 = File(c1, "config.json").apply { writeText("{\"id\":\"debian_13\"}") }
            val f2 = File(c2, "config.json").apply { writeText("{\"id\":\"ubuntu_24\"}") }

            val res = SnapSyncAndSnapboxEngine.exportSnapboxV2(
                filesDir = root,
                containerName = "SnapVM_Workspace",
                engineDomain = "LINUX",
                sourceFiles = listOf(f1, f2),
                deviceProfile = null
            )
            assertTrue("exportSnapboxV2 must succeed without duplicate ZipEntry exception: ${res.exceptionOrNull()}", res.isSuccess)
            val archive = res.getOrThrow()
            ZipFile(archive).use { zip ->
                val entries = zip.entries().toList().map { it.name }
                assertTrue("manifest.json" in entries)
                assertTrue(entries.count { it.startsWith("payload/") } == 2)
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
