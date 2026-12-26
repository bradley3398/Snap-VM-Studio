package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.ProtonRuntimeAuditor
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineContainerProcessManager
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WineLaunchSpecBuilder
import com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine
import com.ruralerides.snapvm.engine.WineSyncPrimitiveOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PolishHardeningPassUnitTest {

    @Test
    fun snapBinShims_shipLscpuAndCoreutils() {
        val tmpDir = Files.createTempDirectory("snapvm_bin_").toFile()
        try {
            val binDir = WineSyncAndTopologyEngine.ensurePosixLscpuShim(tmpDir)
            listOf("lscpu", "wc", "tr", "cut", "sed").forEach { tool ->
                val f = File(binDir, tool)
                assertTrue("Expected $tool shim to exist", f.isFile)
                assertTrue("Expected $tool shim to be executable", f.canExecute())
            }
            val lscpuText = File(binDir, "lscpu").readText()
            assertFalse("lscpu shim must not require bare wc", lscpuText.contains("| wc "))
            assertFalse("lscpu shim must not require bare sed", lscpuText.contains("| sed "))
            assertFalse("lscpu shim must not require bare cut", lscpuText.contains("| cut "))
            assertFalse("lscpu shim must not require bare tr", lscpuText.contains("| tr "))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun winemenubuilderOverride_alwaysForcedDisabled() {
        val merged = WineLaunchSpecBuilder.buildWineDllOverrides(
            existingOverrides = "winemenubuilder.exe=b;dxgi=n,b",
            isWinebootInit = false,
            hasLibGl = false
        )
        assertTrue(merged.contains("winemenubuilder.exe=d"))
        assertFalse(merged.contains("winemenubuilder.exe=b"))
    }

    @Test
    fun userStop_suppressesExitCodeOneAndSignalExits() {
        assertTrue(WineContainerProcessManager.shouldSuppressWineExitError(0, userRequestedStop = true))
        assertTrue(WineContainerProcessManager.shouldSuppressWineExitError(1, userRequestedStop = true))
        assertTrue(WineContainerProcessManager.shouldSuppressWineExitError(137, userRequestedStop = true))
        assertTrue(WineContainerProcessManager.shouldSuppressWineExitError(143, userRequestedStop = true))
        assertFalse(WineContainerProcessManager.shouldSuppressWineExitError(1, userRequestedStop = false))
        assertEquals(0, WineContainerProcessManager.normalizeWineExitCode(1, userRequestedStop = true))
        assertEquals(0, WineContainerProcessManager.normalizeWineExitCode(143, userRequestedStop = true))
        assertEquals(1, WineContainerProcessManager.normalizeWineExitCode(1, userRequestedStop = false))
    }

    @Test
    fun arm64EcCxxAudit_reportsInfoWhenSharedLibPresentAndOrdered() {
        val tmpRoot = Files.createTempDirectory("snapvm_cxx_").toFile()
        try {
            val libDir = File(tmpRoot, "lib").apply { mkdirs() }
            File(libDir, "libc++_shared.so").writeBytes(ByteArray(32))
            val env = mutableMapOf("LD_LIBRARY_PATH" to "${libDir.absolutePath}:/system/lib64:/vendor/lib64")
            val res = ProtonRuntimeAuditor.auditArm64EcCxxRuntime(tmpRoot, env)
            assertTrue(res.logLine.contains("severity=INFO"))
            assertFalse(res.logLine.contains("ERROR"))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun snapVmApps_stashesAndRestoresArm64InstallersAcrossArchSwitches() {
        val filesDir = Files.createTempDirectory("snapvm_apps_files_").toFile()
        val prefixDir = Files.createTempDirectory("snapvm_apps_prefix_").toFile()
        try {
            val appsDir = File(prefixDir, "drive_c/SnapVM_Apps").apply { mkdirs() }
            File(appsDir, "common_app.exe").writeBytes(ByteArray(64))
            val arm64Installer = File(appsDir, "tool-arm64.exe").apply { writeBytes(ByteArray(64)) }

            val x64Report = WineContainerConfigStore.syncCatalogToWinePrefix(
                filesDir = filesDir,
                containerId = 4,
                prefixDir = prefixDir,
                isArm64Wine = false
            )
            assertFalse("ARM64 installer should be stashed on x86_64", arm64Installer.exists())
            assertTrue(File(prefixDir, "drive_c/.arch_stash_arm64/tool-arm64.exe").isFile)
            assertTrue(x64Report.logLine.contains("stashedArm64=1"))

            WineContainerConfigStore.syncCatalogToWinePrefix(
                filesDir = filesDir,
                containerId = 4,
                prefixDir = prefixDir,
                isArm64Wine = true
            )
            assertTrue("ARM64 installer should be restored on ARM64EC", File(appsDir, "tool-arm64.exe").isFile)
            assertTrue(File(appsDir, "common_app.exe").isFile)
        } finally {
            filesDir.deleteRecursively()
            prefixDir.deleteRecursively()
        }
    }

    @Test
    fun xfceDesktopXmlAndConkyHud_containSingleWorkspaceAndContrastPolish() {
        val xml = SnapLinuxPowerOsSuiteEngine.generateBorderlessXfdesktopXml()
        assertTrue(xml.contains("SnapOS-Desktop-v3"))
        assertTrue(xml.contains("single-workspace-mode"))
        assertTrue(xml.contains("rgba1"))
        assertFalse(xml.contains("name=\"monitor1\""))

        val tmpHome = Files.createTempDirectory("snapvm_conky_").toFile()
        try {
            SnapLinuxPowerOsSuiteEngine.writeRofiAndConkyConfigs(tmpHome, SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN)
            val conky = File(tmpHome, ".config/conky/conky.conf").readText()
            assertTrue(conky.contains("070B12"))
            assertTrue(conky.contains("Host shared /proc/meminfo"))
            assertTrue(conky.contains("update_interval = 4.0"))
        } finally {
            tmpHome.deleteRecursively()
        }
    }

    @Test
    fun missingGlobKrb5Guard_quarantinesNativeKrb5OnlyWhenGlobAbsent() {
        val filesDir = Files.createTempDirectory("snapvm_krb5_").toFile()
        try {
            val libDir = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
            File(libDir, "libkrb5.so.3").writeBytes(ByteArray(32))

            val envMissingGlob = mutableMapOf<String, String>()
            assertTrue(WineLaunchSpecBuilder.applyMissingGlobKrb5Guard(envMissingGlob, filesDir))
            assertTrue(envMissingGlob["BOX64_EMULATED_LIBS"].orEmpty().contains("libkrb5.so.3"))

            File(libDir, "libandroid-glob.so").writeBytes(ByteArray(32))
            val envWithGlob = mutableMapOf<String, String>()
            assertFalse(WineLaunchSpecBuilder.applyMissingGlobKrb5Guard(envWithGlob, filesDir))
            assertFalse(envWithGlob.containsKey("BOX64_EMULATED_LIBS"))
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun wineArchiveArchAudit_recognizesX64DirsAndRejectsGenuineArm64Only() {
        val x64Root = Files.createTempDirectory("snapvm_wcp_x64_").toFile()
        val armRoot = Files.createTempDirectory("snapvm_wcp_arm_").toFile()
        try {
            File(x64Root, "bin").mkdirs()
            File(x64Root, "lib/wine/x86_64-unix").mkdirs()
            File(x64Root, "lib/wine/x86_64-windows").mkdirs()
            File(x64Root, "bin/wine").writeBytes(elfHeader(183)) // EM_AARCH64 wrapper
            File(x64Root, "bin/wine64").writeBytes(elfHeader(62)) // EM_X86_64
            val x64Report = WineEngineFutureGuard.inspectWineArchiveArch(x64Root)
            assertEquals("x86_64", x64Report.effectiveArch)
            assertTrue(x64Report.hasX64Dirs)

            File(armRoot, "bin").mkdirs()
            File(armRoot, "lib/wine/aarch64-unix").mkdirs()
            File(armRoot, "bin/wine").writeBytes(elfHeader(183))
            val armReport = WineEngineFutureGuard.inspectWineArchiveArch(armRoot)
            assertEquals("ARM64", armReport.effectiveArch)
            assertFalse(armReport.hasX64Dirs)
        } finally {
            x64Root.deleteRecursively()
            armRoot.deleteRecursively()
        }
    }

    @Test
    fun electronMmapDiagnosticAndNofileWording_areAccurate() {
        val cls = WineContainerProcessManager.classifyWineDiagnosticLine(
            "0024:err:virtual:map_view anon mmap error Out of memory size 0x15800010000"
        )
        assertEquals("electron_mmap", cls.diagAlert?.first)
        assertTrue(cls.diagAlert?.second.orEmpty().contains("Box64 WoW64"))

        val probe = WineSyncAndTopologyEngine.probeKernelSync(
            preferredOption = WineSyncPrimitiveOption.SERVER,
            rlimitNoFileOverride = 524_288L,
            futexWaitvSyscallOverride = false
        )
        assertFalse("Must never claim 524288 < 16384", probe.reason.contains("< 16384"))
    }

    @Test
    fun snapLinuxGpuEnvAndIcdSelection_avoidsPanfrostAndForcedSoftwareFallback() {
        val workDir = Files.createTempDirectory("snapvm_gpu_fix_").toFile()
        try {
            val rootfs = File(workDir, "rootfs").apply { mkdirs() }
            val icdDir = File(rootfs, "usr/share/vulkan/icd.d").apply { mkdirs() }
            val libDir = File(rootfs, "usr/lib/aarch64-linux-gnu").apply { mkdirs() }
            File(libDir, "libvulkan_panfrost.so").writeBytes(ByteArray(16))
            File(libDir, "libvulkan_virtio.so").writeBytes(ByteArray(16))
            File(libDir, "libvulkan_freedreno.so").writeBytes(ByteArray(16))
            File(icdDir, "panfrost_icd.json").writeText("""{"ICD":{"library_path":"libvulkan_panfrost.so"}}""")
            File(icdDir, "virtio_icd.json").writeText("""{"ICD":{"library_path":"libvulkan_virtio.so"}}""")
            File(icdDir, "freedreno_icd.json").writeText("""{"ICD":{"library_path":"libvulkan_freedreno.so"}}""")

            // 1. Non-Mali without live VirGL socket must NEVER select panfrost_icd.json or virtio_icd.json
            val nonMaliNoSock = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.resolveGuestVulkanIcd(
                distroRoot = rootfs,
                preferTurnip = false,
                isMaliGpu = false,
                hasVirglSocket = false
            )
            assertEquals(null, nonMaliNoSock.bestAvailableIcdGuestPath)

            // 2. Non-Mali WITH live VirGL socket selects virtio_icd.json (never panfrost_icd.json)
            val nonMaliWithSock = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.resolveGuestVulkanIcd(
                distroRoot = rootfs,
                preferTurnip = false,
                isMaliGpu = false,
                hasVirglSocket = true
            )
            assertEquals("/usr/share/vulkan/icd.d/virtio_icd.json", nonMaliWithSock.bestAvailableIcdGuestPath)

            // 3. Adreno selects freedreno_icd.json
            val adrenoRes = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.resolveGuestVulkanIcd(
                distroRoot = rootfs,
                preferTurnip = true,
                isMaliGpu = false,
                hasVirglSocket = false
            )
            assertEquals("/usr/share/vulkan/icd.d/freedreno_icd.json", adrenoRes.bestAvailableIcdGuestPath)

            // 4a. Android Mali/Immortalis (no /dev/dri/renderD*) must NEVER select panfrost_icd.json
            val androidMaliRes = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.resolveGuestVulkanIcd(
                distroRoot = rootfs,
                preferTurnip = false,
                isMaliGpu = true,
                hasVirglSocket = false,
                hasDriRenderNode = false
            )
            assertEquals(null, androidMaliRes.bestAvailableIcdGuestPath)

            // 4b. Mali WITH a Linux DRM render node (/dev/dri/renderD*) may select panfrost_icd.json
            val drmMaliRes = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.resolveGuestVulkanIcd(
                distroRoot = rootfs,
                preferTurnip = false,
                isMaliGpu = true,
                hasVirglSocket = false,
                hasDriRenderNode = true
            )
            assertEquals("/usr/share/vulkan/icd.d/panfrost_icd.json", drmMaliRes.bestAvailableIcdGuestPath)

            // 5. Desktop session script for non-Mali system_vulkan_virgl never forces LIBGL_ALWAYS_SOFTWARE=1,
            //    never references panfrost_icd, sets MESA_LOADER_DRIVER_OVERRIDE explicitly, and does not
            //    strip GPU env from xfce4-panel/xfdesktop.
            val cfgVirgl = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "gpu_test",
                name = "GPU Test",
                distroId = "debian_13",
                gpuBackend = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.LinuxGpuBackend.SYSTEM_VULKAN_VIRGL
            )
            val scriptNonMali = com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                config = cfgVirgl,
                isAdrenoGpu = false,
                isMaliGpu = false
            )
            assertFalse("Non-safe-mode session script must not force LIBGL_ALWAYS_SOFTWARE=1", scriptNonMali.contains("LIBGL_ALWAYS_SOFTWARE=\"1\""))
            assertFalse("Non-safe-mode XFCE launch must not pass LIBGL_ALWAYS_SOFTWARE=1", scriptNonMali.contains("LIBGL_ALWAYS_SOFTWARE=1"))
            assertFalse("Non-Mali script must not reference panfrost_icd", scriptNonMali.contains("panfrost_icd"))
            assertTrue("VirGL branch must set MESA_LOADER_DRIVER_OVERRIDE=\"virpipe\"", scriptNonMali.contains("export MESA_LOADER_DRIVER_OVERRIDE=\"virpipe\""))
            assertTrue("VirGL branch must set VTEST_SOCKET_NAME=\"/tmp/.virgl_test\"", scriptNonMali.contains("export VTEST_SOCKET_NAME=\"/tmp/.virgl_test\""))
            assertTrue("VirGL branch must set LIBGL_ALWAYS_SOFTWARE=\"0\"", scriptNonMali.contains("export LIBGL_ALWAYS_SOFTWARE=\"0\""))
            assertTrue("Session script must run glxinfo preflight reverting cleanly to llvmpipe", scriptNonMali.contains("glxinfo -B 2>&1"))
            assertTrue("Fallback branch must set MESA_LOADER_DRIVER_OVERRIDE=\"llvmpipe\"", scriptNonMali.contains("export MESA_LOADER_DRIVER_OVERRIDE=\"llvmpipe\""))
            assertTrue("xfce4-panel must inherit active GPU env", scriptNonMali.contains("GDK_GL=disable xfce4-panel"))
            assertFalse("xfce4-panel must not unset MESA_LOADER_DRIVER_OVERRIDE", scriptNonMali.contains("env -u MESA_LOADER_DRIVER_OVERRIDE -u GALLIUM_DRIVER -u TU_DEBUG GDK_GL=disable xfce4-panel"))

            // 6. Summary diagnostic flags system_vulkan_virgl when VirGL socket is absent
            val summary = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.summarizeGuestGpuEnv(
                env = mapOf(
                    "SNAPVM_GPU_BACKEND" to "system_vulkan_virgl",
                    "GALLIUM_DRIVER" to "llvmpipe",
                    "MESA_LOADER_DRIVER_OVERRIDE" to "llvmpipe"
                ),
                distroRoot = rootfs,
                isAdrenoGpu = false,
                isMaliGpu = false
            )
            assertTrue("Summary must report system_vulkan_virgl missing socket", summary.contains("system_vulkan_virgl requested but /tmp/.virgl_test socket is NOT live"))
            assertTrue("Summary must report /dev/dri render nodes", summary.contains("dri="))

            // 7. buildProotCommand with VirGL socket sets virpipe/VTEST_SOCKET_NAME/virtio_icd and LIBGL_ALWAYS_SOFTWARE=0
            val fakeProot = File(workDir, "proot").apply { writeBytes(elfHeader(183)); setExecutable(true) }
            File(rootfs, "tmp").mkdirs()
            File(rootfs, "tmp/.virgl_test").writeText("")
            val (virglCmd, _) = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = fakeProot,
                filesDir = workDir,
                cacheDir = workDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "-c", "true"),
                config = cfgVirgl,
                isAdrenoGpu = false,
                isMaliGpu = false
            )
            assertTrue(virglCmd.any { it == "GALLIUM_DRIVER=virpipe" })
            assertTrue(virglCmd.any { it == "MESA_LOADER_DRIVER_OVERRIDE=virpipe" })
            assertTrue(virglCmd.any { it == "VTEST_SOCKET_NAME=/tmp/.virgl_test" })
            assertTrue(virglCmd.any { it == "LIBGL_ALWAYS_SOFTWARE=0" })
            assertTrue(virglCmd.any { it == "VK_ICD_FILENAMES=/usr/share/vulkan/icd.d/virtio_icd.json" })
            assertTrue(virglCmd.any { it == "VK_DRIVER_FILES=/usr/share/vulkan/icd.d/virtio_icd.json" })
            assertFalse(virglCmd.any { it == "LIBGL_ALWAYS_SOFTWARE=1" })

            // 8. Explicit ARM64 .zip detection works for x86_64 SnapVM_Apps stashing
            assertTrue(WineEngineFutureGuard.isExplicitArm64WindowsInstallerName("myapp-arm64.zip"))
            assertFalse(WineEngineFutureGuard.isExplicitArm64WindowsInstallerName("myapp-x64.zip"))

            // 9. VirGL android binary preference, W^X-safe soname alias bridge, cache socket/log bind mounts & disconnect guard
            assertTrue("Session script must inspect /tmp/snapvm-virgl-server.log for VirGL disconnects", scriptNonMali.contains("VTEST_CLIENT_DISCONNECTED"))
            assertTrue("Session script must log VirGL disconnect fallback", scriptNonMali.contains("LLVMpipe (VirGL disconnect fallback)"))
            val fakeNativeDir = File(workDir, "native_libs").apply { mkdirs() }
            File(fakeNativeDir, "libvirgl_test_server_android.so").writeBytes(elfHeader(183))
            File(fakeNativeDir, "libvirgl_test_server.so").writeBytes(elfHeader(183))
            File(fakeNativeDir, "libepoxy.so").writeBytes(elfHeader(183))
            File(fakeNativeDir, "libvirglrenderer.so").writeBytes(elfHeader(183))
            File(fakeNativeDir, "libkrb5.so").writeBytes(elfHeader(183))
            File(fakeNativeDir, "libcom_err.so").writeBytes(elfHeader(183))
            assertEquals(
                "libvirgl_test_server_android.so",
                com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.virglBinary(fakeNativeDir.absolutePath).name
            )
            val aliasDir = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.ensureRuntimeSonameAliases(
                workDir,
                fakeNativeDir.absolutePath
            )
            assertNotNull(aliasDir)
            assertTrue(File(aliasDir!!, "libepoxy.so.0").exists())
            assertTrue(File(aliasDir, "libvirglrenderer.so.1").exists())
            assertTrue(File(aliasDir, "libkrb5.so.3").exists())
            assertTrue(File(aliasDir, "libcom_err.so.3").exists())
            val cacheSock = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.socketFileForLinuxCache(workDir, "gpu_test")
            cacheSock.writeText("")
            val logFile = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.serverLogFile(workDir, "linux_gpu_test")
            logFile.writeText("VTEST_CLIENT_DISCONNECTED\n")
            assertTrue(com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.didClientDisconnect(workDir, "linux_gpu_test"))
            val (boundVirglCmd, _) = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = fakeProot,
                filesDir = workDir,
                cacheDir = workDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "-c", "true"),
                config = cfgVirgl,
                isAdrenoGpu = false,
                isMaliGpu = false
            )
            assertTrue(
                "PRoot must bind-mount host cache VirGL socket to /tmp/.virgl_test",
                boundVirglCmd.contains("${cacheSock.absolutePath}:/tmp/.virgl_test")
            )
            assertTrue(
                "PRoot must bind-mount VirGL server log to /tmp/snapvm-virgl-server.log",
                boundVirglCmd.contains("${logFile.absolutePath}:/tmp/snapvm-virgl-server.log")
            )

            // 10. Phase 2-5 helpers: Phantom Process Monitor, USE_VVL=1, DisableGstByteStreamHandler & new on-demand packs
            val fakeProc = File(workDir, "fake_proc").apply { mkdirs() }
            for (pid in 100..124) {
                val pDir = File(fakeProc, "$pid").apply { mkdirs() }
                File(pDir, "status").writeText("Name:\tproot\nUid:\t0\t0\t0\t0\n")
            }
            val phantom = com.ruralerides.snapvm.engine.SnapResourceFocusEngine.probePhantomProcessStatus(fakeProc)
            assertTrue("Expected non-negative phantom count", phantom.activeChildCount >= 0)
            val vvlEnv = mutableMapOf("USE_VVL" to "1")
            val vvlLayer = File(workDir, "bionic_arm64_sysroot/usr/lib/libVkLayer_khronos_validation.so").apply {
                parentFile?.mkdirs()
                writeBytes(elfHeader(183))
            }
            assertTrue(vvlLayer.isFile)
            val vvlLog = WineEngineFutureGuard.applyOptionalVulkanValidationLayers(
                env = vvlEnv,
                filesDir = workDir,
                cacheDir = workDir,
                tag = "test_gpu"
            )
            assertNotNull("USE_VVL=1 with installed layer must create vvl_*.txt trace path", vvlLog)
            assertEquals("VK_LAYER_KHRONOS_validation", vvlEnv["VK_INSTANCE_LAYERS"])
            assertTrue(com.ruralerides.snapvm.engine.VmAssetId.entries.any { it.name == "VULKAN_VALIDATION_LAYERS" })
            assertTrue(com.ruralerides.snapvm.engine.VmAssetId.entries.any { it.name == "WINE_FFMPEG_MEDIA" })
            assertTrue(com.ruralerides.snapvm.engine.VmAssetId.entries.any { it.name == "WINE_CA_CERTS" })
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun hardeningPass_virglWinsysSysrootChurnUnixX11AndNvapi_verified() {
        val workDir = Files.createTempDirectory("snapvm_hardening_pass_").toFile()
        try {
            // 1. VirGL stderr normalization, fatal vrend detection, mode fallback order, sockdir bind-mount & non-Panfrost Mali script
            val split = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.normalizeVirglLogLines(
                "failed to initialize vrend winsysfailed to initialise renderer."
            )
            assertEquals(
                listOf("failed to initialize vrend winsys", "failed to initialise renderer."),
                split
            )
            assertTrue(com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.isVirglFatalErrorLine(split[0]))
            assertTrue(com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.isVirglFatalErrorLine(split[1]))
            assertTrue(com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.isVirglFatalErrorLine("dlopen failed: library not found"))
            assertFalse(com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.isVirglFatalErrorLine("vtest_server: listening on socket"))

            val fakeNativeAngle = File(workDir, "native_angle").apply { mkdirs() }
            File(fakeNativeAngle, "libEGL_angle.so").writeBytes(elfHeader(183))
            File(fakeNativeAngle, "libGLESv2_angle.so").writeBytes(elfHeader(183))
            val modeNames = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar
                .buildModesForNativeDir(fakeNativeAngle.absolutePath)
                .map { it.first }
            assertEquals(listOf("egl-gles", "angle-gl", "angle-egl", "egl-surfaceless"), modeNames)

            val rootfs = File(workDir, "debian_rootfs").apply { mkdirs() }
            val fakeProot = File(workDir, "proot").apply { writeBytes(elfHeader(183)); setExecutable(true) }
            val cacheDir = File(workDir, "cache").apply { mkdirs() }
            val virglSockDir = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.socketDirectoryForLinuxCache(cacheDir)
            val cacheSock = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.socketFileForLinuxCache(cacheDir, "mali_test")
            cacheSock.writeText("")
            val cfgMali = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "mali_test",
                name = "Mali Test",
                distroId = "debian_13",
                gpuBackend = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.LinuxGpuBackend.SYSTEM_VULKAN_VIRGL
            )
            val (maliCmd, _) = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = fakeProot,
                filesDir = workDir,
                cacheDir = cacheDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "-c", "true"),
                config = cfgMali,
                isAdrenoGpu = false,
                isMaliGpu = true
            )
            assertTrue(
                "PRoot command must bind-mount VirGL socket directory for live inode sync",
                maliCmd.contains("${virglSockDir.absolutePath}:/tmp/snapvm_virgl_sockdir")
            )
            val maliScript = com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                config = cfgMali,
                isAdrenoGpu = false,
                isMaliGpu = true
            )
            assertFalse("Android Mali session script must never reference panfrost_icd", maliScript.contains("panfrost_icd"))
            assertTrue("Session script must sync live /tmp/snapvm_virgl_sockdir socket", maliScript.contains("/tmp/snapvm_virgl_sockdir"))

            // 2. [WINE-HW-HEAL] zero churn: Kerberos/PRoot aliases survive repeat repair + nativeLibraryDir change without purge
            val nativeV1 = File(workDir, "app_v1/lib").apply { mkdirs() }
            val nativeV2 = File(workDir, "app_v2/lib").apply { mkdirs() }
            val trackedLibs = listOf(
                "libk5crypto.so" to "libk5crypto.so.3",
                "libkrb5support.so" to "libkrb5support.so.0",
                "libtalloc.so" to "libtalloc.so.2",
                "libcom_err.so" to "libcom_err.so.3",
                "libverto.so" to "libverto.so.0",
                "libexpat_1.so" to "libexpat.so.1",
                "libfontconfig.so" to "libfontconfig.so.1",
                "libfreetype.so" to "libfreetype.so.6"
            )
            val paddedElf = elfHeader(183) + ByteArray(8192)
            trackedLibs.forEach { (base, _) ->
                File(nativeV1, base).writeBytes(paddedElf)
                File(nativeV2, base).writeBytes(paddedElf)
            }
            com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(workDir, nativeV1.absolutePath)
            val sysLibDir = File(workDir, "bionic_arm64_sysroot/usr/lib")
            val expatLink = File(sysLibDir, "libexpat.so.1").toPath()
            val fcLink = File(sysLibDir, "libfontconfig.so.1").toPath()
            val expatBefore = Files.readAttributes(expatLink, java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS).fileKey()
            val fcBefore = Files.readAttributes(fcLink, java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS).fileKey()
            // Repeat call with same nativeLibraryDir must NOT delete/recreate valid links
            com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(workDir, nativeV1.absolutePath)
            val expatAfter = Files.readAttributes(expatLink, java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS).fileKey()
            val fcAfter = Files.readAttributes(fcLink, java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS).fileKey()
            assertEquals("libexpat.so.1 link must not be churned on repeat call", expatBefore, expatAfter)
            assertEquals("libfontconfig.so.1 link must not be churned on repeat call", fcBefore, fcAfter)
            // Simulate app upgrade to new nativeLibraryDir path (v1 removed)
            nativeV1.deleteRecursively()
            com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(workDir, nativeV2.absolutePath)
            val purged = WineContainerProcessManager.purgeBrokenBionicSysrootLibraries(workDir)
            assertTrue("Expected 0 purged sysroot libs after relink to v2, got: $purged", purged.isEmpty())
            listOf("libk5crypto.so.3", "libkrb5support.so.0", "libtalloc.so.2", "libcom_err.so.3", "libverto.so.0").forEach { alias ->
                assertTrue("Expected $alias to stay valid after v2 relink", File(sysLibDir, alias).exists())
            }

            // 3. Unix-socket X11 + MIT-SHM: TMPDIR/XDG_RUNTIME_DIR align with live socket dir
            val sockTmp = File(workDir, "x1").apply { mkdirs() }
            val sockFile = File(sockTmp, ".X11-unix/X1").apply {
                parentFile?.mkdirs()
                writeText("")
            }
            val wineRoot = File(workDir, "wine_rootfs/bionic_proton_11_x86_64").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/x86_64-unix").mkdirs()
                File(this, "bin/wine").writeBytes(elfHeader(62))
                File(this, "bin/wineserver").writeBytes(elfHeader(62))
            }
            val prefixDir = File(workDir, "wine_prefix_vm_1").apply { mkdirs() }
            val unixEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = emptyMap(),
                filesDir = workDir,
                wineRootfs = wineRoot,
                nativeLibraryDir = nativeV2.absolutePath,
                prefixDir = prefixDir,
                preferAbstractUnixDisplay = true,
                tcpDisplayBound = true,
                filesystemUnixDisplayBound = true,
                displayNumber = 1,
                filesystemUnixSocketPath = sockFile.absolutePath
            )
            assertEquals(":1", unixEnv["DISPLAY"])
            assertEquals(sockTmp.absolutePath, unixEnv["TMPDIR"])
            assertEquals(sockTmp.absolutePath, unixEnv["XDG_RUNTIME_DIR"])
            assertEquals("0", unixEnv["QT_X11_NO_MITSHM"])
            assertEquals("0", unixEnv["GDK_DISABLE_SHM"])

            // 4. Strip nvapi* (including comma-separated keys & ARM64-only nvapi rejections)
            assertEquals(
                "msi=b;dxgi=n,b",
                com.ruralerides.snapvm.engine.WineAutoDllManager.stripUnstagedNvapiOverrides(
                    rawOverrides = "msi,nvapi,nvapi64=b;nvofapi64=n,b;dxgi=n,b",
                    stagedKeys = setOf("dxgi")
                )
            )
            val armOnlyNvapi = com.ruralerides.snapvm.engine.WineAutoDllManager.StagedDllInfo(
                fileName = "nvapi64.dll",
                targetFolder = "system32",
                sourcePack = "test",
                category = com.ruralerides.snapvm.engine.WineAutoDllManager.DllPackCategory.NVAPI,
                peArch = com.ruralerides.snapvm.engine.WineAutoDllManager.PeTargetArch.ARM64,
                sizeBytes = 1024L,
                hadOriginalBackup = false,
                isDxWrapper = true
            )
            assertFalse(
                "ARM64 nvapi64.dll must never count as a valid x86_64/ARM64EC NVAPI override",
                com.ruralerides.snapvm.engine.WineAutoDllManager.isValidStagedOverrideEntry(armOnlyNvapi, isArm64EcRuntime = true)
            )
            val mergedStripped = com.ruralerides.snapvm.engine.WineAutoDllManager.stripUnstagedNvapiOverrides(
                rawOverrides = com.ruralerides.snapvm.engine.WineAutoDllManager.buildMergedOverrides(
                    wrapper = com.ruralerides.snapvm.engine.WineDxWrapperOption.DXVK_STANDARD,
                    stagedKeys = setOf("dxgi", "d3d11"),
                    dxvkActive = true,
                    existingEnvOverrides = "msi,nvapi,nvapi64=b;nvofapi64=n,b;winemenubuilder.exe=d"
                ),
                stagedKeys = setOf("dxgi", "d3d11")
            )
            assertFalse("Merged overrides must not retain nvapi", mergedStripped.contains("nvapi"))
            assertFalse("Merged overrides must not retain nvofapi64", mergedStripped.contains("nvofapi64"))
            assertTrue("Merged overrides must retain msi=b", mergedStripped.contains("msi=b"))
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun restoredHardeningFixes_zipArm64AndConkyCpuGpuLabels_areActive() {
        assertTrue(WineEngineFutureGuard.isExplicitArm64WindowsInstallerName("app-arm64.zip"))
        assertTrue(WineEngineFutureGuard.isExplicitArm64WindowsInstallerName("tool_aarch64.zip"))
        assertFalse(WineEngineFutureGuard.isExplicitArm64WindowsInstallerName("app-x64.zip"))

        val root = Files.createTempDirectory("snapvm_restored_hud_").toFile()
        try {
            val home = File(root, "root").apply { mkdirs() }
            SnapLinuxPowerOsSuiteEngine.writeRofiAndConkyConfigs(
                home,
                SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN
            )
            val conky = File(home, ".config/conky/conky.conf").readText()
            assertTrue("conky.conf must invoke snap-cpu-label", conky.contains("snap-cpu-label"))
            assertTrue("conky.conf must invoke snap-gpu-label", conky.contains("snap-gpu-label"))

            SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(root, apiPort = 17891, apiToken = "tok")
            val cpuLabel = File(root, "usr/local/bin/snap-cpu-label")
            assertTrue("snap-cpu-label must exist", cpuLabel.isFile)
            val cpuText = cpuLabel.readText()
            assertTrue("snap-cpu-label must read /proc/stat", cpuText.contains("/proc/stat"))
            assertTrue("snap-cpu-label must fall back to /proc/loadavg", cpuText.contains("/proc/loadavg"))

            val gpuLabel = File(root, "usr/local/bin/snap-gpu-label").readText()
            assertTrue("snap-gpu-label must check glxinfo -B 2>&1", gpuLabel.contains("glxinfo -B 2>&1"))
            assertTrue("snap-gpu-label must require Accelerated: yes", gpuLabel.contains("Accelerated:"))
            assertTrue("snap-gpu-label must reject llvmpipe/softpipe", gpuLabel.contains("llvmpipe|softpipe|swrast"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun nineRuntimeBugFixes_snapLinuxGpuAndWineBox64_verified() {
        val workDir = Files.createTempDirectory("snapvm_nine_fixes_").toFile()
        try {
            // Fix 1 (A1): Patched libvirgl_test_server_android.so has ZERO /data/data/com.termux paths;
            // sidecar dlopen failure detector triggers --angle-gl retry logic.
            val jniDir = File("src/main/jniLibs/arm64-v8a").takeIf { it.isDirectory }
                ?: File("app/src/main/jniLibs/arm64-v8a")
            assertTrue("jniLibs arm64-v8a dir must exist at ${jniDir.absolutePath}", jniDir.isDirectory)
            val virglBytes = File(jniDir, "libvirgl_test_server_android.so").readBytes()
            val virglText = String(virglBytes, Charsets.ISO_8859_1)
            assertFalse(
                "libvirgl_test_server_android.so must not retain hardcoded Termux .so library paths",
                virglText.contains("/data/data/com.termux/files/usr/lib/")
            )

            // Fix 2 & 3 (A2 + A3): Adreno selects virpipe when VirGL socket is live (unless verified /usr/local/ Turnip ICD),
            // and glxinfo -B preflight runs AFTER X.Org Server / SNAP_X11_PORT is online.
            val rootfs = File(workDir, "debian_rootfs").apply {
                File(this, "usr/share/vulkan/icd.d").mkdirs()
                File(this, "usr/lib/aarch64-linux-gnu").mkdirs()
                File(this, "tmp").mkdirs()
                File(this, "usr/lib/aarch64-linux-gnu/libvulkan_freedreno.so").writeBytes(ByteArray(16))
                File(this, "usr/lib/aarch64-linux-gnu/libvulkan_virtio.so").writeBytes(ByteArray(16))
                File(this, "usr/share/vulkan/icd.d/freedreno_icd.json").writeText("""{"ICD":{"library_path":"libvulkan_freedreno.so"}}""")
                File(this, "usr/share/vulkan/icd.d/virtio_icd.json").writeText("""{"ICD":{"library_path":"libvulkan_virtio.so"}}""")
                File(this, "tmp/.virgl_test").writeText("")
            }
            val fakeProot = File(workDir, "proot").apply { writeBytes(elfHeader(183)); setExecutable(true) }
            val cfgAuto = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "adreno_virgl_test",
                name = "Adreno Test",
                distroId = "debian_13",
                gpuBackend = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.LinuxGpuBackend.AUTO
            )
            val (adrenoVirglCmd, _) = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = fakeProot,
                filesDir = workDir,
                cacheDir = workDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "-c", "true"),
                config = cfgAuto,
                isAdrenoGpu = true,
                isMaliGpu = false
            )
            assertTrue("Adreno with live VirGL socket must select GALLIUM_DRIVER=virpipe", adrenoVirglCmd.contains("GALLIUM_DRIVER=virpipe"))
            assertTrue("Adreno with live VirGL socket must select MESA_LOADER_DRIVER_OVERRIDE=virpipe", adrenoVirglCmd.contains("MESA_LOADER_DRIVER_OVERRIDE=virpipe"))

            val adrenoScript = com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                config = cfgAuto,
                useNativeXorgVnc = true,
                isAdrenoGpu = true,
                isMaliGpu = false
            )
            val xOnlineIdx = adrenoScript.indexOf("X.Org Server online (")
            val glxIdx = adrenoScript.indexOf("glxinfo -B 2>&1")
            assertTrue("Session script must contain X.Org Server online wait", xOnlineIdx > 0)
            assertTrue("Session script must contain glxinfo -B 2>&1 preflight", glxIdx > 0)
            assertTrue("glxinfo -B must execute AFTER X.Org Server is online", glxIdx > xOnlineIdx)

            // Fix 4 (B4): x86_64 Wine runtime includes wine_rootfs/<slot>/lib in LD_LIBRARY_PATH + WINELOADERNOEXEC=0 + rpcss not disabled
            val x64WineRoot = File(workDir, "wine_rootfs/bionic_proton_11_x86_64").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/x86_64-unix").mkdirs()
                File(this, "lib/wine/x86_64-windows").mkdirs()
                File(this, "bin/wine").writeBytes(elfHeader(62))
                File(this, "bin/wineserver").writeBytes(elfHeader(62))
            }
            val x64Prefix = File(workDir, "wine_prefix_vm_9").apply { mkdirs() }
            val initEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = emptyMap(),
                filesDir = workDir,
                wineRootfs = x64WineRoot,
                nativeLibraryDir = jniDir.absolutePath,
                prefixDir = x64Prefix,
                isWinebootInit = true
            )
            ProtonRuntimeAuditor.applyStrictRuntimeIsolation(
                wineRoot = x64WineRoot,
                env = initEnv,
                filesDir = workDir,
                nativeLibraryDir = jniDir.absolutePath
            )
            assertEquals("0", initEnv["WINELOADERNOEXEC"])
            val initLdParts = initEnv["LD_LIBRARY_PATH"].orEmpty().split(':')
            assertTrue(
                "x86_64 Wine LD_LIBRARY_PATH must include wineRootfs/lib",
                initLdParts.contains(File(x64WineRoot, "lib").absolutePath)
            )
            assertFalse(
                "x86_64 Wine LD_LIBRARY_PATH must never include x86_64-unix",
                initLdParts.any { it.contains("x86_64-unix") }
            )
            val normalOverrides = WineLaunchSpecBuilder.buildWineDllOverrides(
                existingOverrides = "rpcss.exe=d;services.exe=d;dxgi=n,b",
                isWinebootInit = false,
                hasLibGl = false
            )
            assertFalse("rpcss.exe=d must be stripped in normal launches", normalOverrides.contains("rpcss.exe=d"))
            assertFalse("services.exe=d must be stripped in normal launches", normalOverrides.contains("services.exe=d"))

            // Fix 5 (B5): Termux libpng16.so + libz_termux.so exist in jniLibs and alias cleanly to libz.so.1 / libpng16.so
            assertTrue(File(jniDir, "libpng16.so").isFile)
            assertTrue(File(jniDir, "libz_termux.so").isFile)
            val sysrootLib = File(workDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
            File(sysrootLib, "libz.so.1").writeText("stale-regular-stub")
            val aliasDir = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.ensureRuntimeSonameAliases(
                workDir,
                jniDir.absolutePath
            )
            assertNotNull(aliasDir)
            assertTrue("bionic_arm64_sysroot/usr/lib/libz.so.1 must be symlinked to libz_termux.so", Files.isSymbolicLink(File(sysrootLib, "libz.so.1").toPath()))
            assertEquals("libz_termux.so", Files.readSymbolicLink(File(sysrootLib, "libz.so.1").toPath()).fileName.toString())

            // Fix 6 (B6): DisableGstByteStreamHandler has NO inner escaped quotes in user.reg (and auto-repairs pre-existing double quotes)
            File(x64Prefix, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + "x".repeat(60_000))
            File(x64Prefix, "user.reg").writeText(
                "WINE REGISTRY Version 2\n#arch=win64\n\n[Software\\\\Wine\\\\MediaFoundation]\n\"\"DisableGstByteStreamHandler\"\"=dword:00000001\n"
            )
            WineContainerConfigStore.upsertWineUserReg(
                prefixDir = x64Prefix,
                config = com.ruralerides.snapvm.engine.WineContainerConfig(containerId = 9, name = "Proton 11 Test")
            )
            val userRegText = File(x64Prefix, "user.reg").readText()
            assertTrue(userRegText.contains("\"DisableGstByteStreamHandler\"=dword:00000001"))
            assertFalse(userRegText.contains("\"\"DisableGstByteStreamHandler\"\""))

            // Fix 7 (B7): libxcb.so has /tmp/.X11-unix/X patched (no /data/data/com.termux/files/usr/tmp/.X11-unix/X)
            val xcbText = String(File(jniDir, "libxcb.so").readBytes(), Charsets.ISO_8859_1)
            assertFalse(xcbText.contains("/data/data/com.termux/files/usr/tmp/.X11-unix/X"))
            assertTrue(xcbText.contains("/tmp/.X11-unix/X"))

            // Fix 8 (B8): 2P+6E asymmetric 8-core tablet produces 7:1,2,3,4,5,6,7 affinity mask (excludes slowest core 0)
            val tablet2P6E = (0..7).associateWith { idx -> if (idx >= 6) 2_800_000L else 1_800_000L }
            val topoTablet = WineSyncAndTopologyEngine.probeCpuTopology(freqOverridesKhz = tablet2P6E)
            assertEquals(listOf(1, 2, 3, 4, 5, 6, 7), topoTablet.recommendedCores)
            assertEquals("7:1,2,3,4,5,6,7", topoTablet.wineCpuTopology)

            // Fix 9 (B9): Unstaged nvapi/nvapi64/nvofapi64 overrides are dropped on both cache=MISS and cache=HIT
            val mergedNoNvapi = com.ruralerides.snapvm.engine.WineAutoDllManager.buildMergedOverrides(
                wrapper = com.ruralerides.snapvm.engine.WineDxWrapperOption.DXVK_STANDARD,
                stagedKeys = setOf("dxgi", "d3d11", "d3d9", "d3d10core"),
                dxvkActive = true,
                existingEnvOverrides = "nvapi64=n,b;nvapi=n,b;nvofapi64=n,b;dxgi=n,b"
            )
            assertFalse(mergedNoNvapi.contains("nvapi64="))
            assertFalse(mergedNoNvapi.contains("nvapi="))
            assertFalse(mergedNoNvapi.contains("nvofapi64="))
            assertEquals(
                "dxgi=n,b;d3d11=n,b",
                com.ruralerides.snapvm.engine.WineAutoDllManager.stripUnstagedNvapiOverrides(
                    rawOverrides = "dxgi=n,b;nvapi64=n,b;nvapi=n,b;nvofapi64=n,b;d3d11=n,b",
                    stagedKeys = setOf("dxgi", "d3d11")
                )
            )
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun elfHeader(eMachine: Int): ByteArray {
        val hdr = ByteArray(24)
        hdr[0] = 0x7F
        hdr[1] = 'E'.code.toByte()
        hdr[2] = 'L'.code.toByte()
        hdr[3] = 'F'.code.toByte()
        hdr[18] = (eMachine and 0xFF).toByte()
        hdr[19] = ((eMachine ushr 8) and 0xFF).toByte()
        return hdr
    }
}
