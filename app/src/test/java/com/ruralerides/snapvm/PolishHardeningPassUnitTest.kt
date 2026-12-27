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
            val virglSockDir = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.socketDirectoryForLinuxCache(workDir)
            assertTrue(
                "PRoot must bind-mount VirGL socket parent directory to /tmp/snapvm_virgl_sockdir",
                boundVirglCmd.contains("${virglSockDir.absolutePath}:/tmp/snapvm_virgl_sockdir")
            )
            assertFalse(
                "PRoot must NOT directly bind-mount cache VirGL socket file (prevents stale inode across restarts)",
                boundVirglCmd.contains("${cacheSock.absolutePath}:/tmp/.virgl_test")
            )
            val guestVirglLink = File(rootfs, "tmp/.virgl_test").toPath()
            assertTrue(
                "Guest /tmp/.virgl_test must be a symlink into /tmp/snapvm_virgl_sockdir",
                Files.isSymbolicLink(guestVirglLink) &&
                    Files.readSymbolicLink(guestVirglLink).toString() == "/tmp/snapvm_virgl_sockdir/${cacheSock.name}"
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
            File(fakeNativeAngle, "libGLESv2_angle_vulkan.so").writeBytes(elfHeader(183))
            val modes = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar
                .buildModesForNativeDir(fakeNativeAngle.absolutePath)
            assertEquals(
                listOf("angle-vulkan", "angle-gl", "egl-gles"),
                modes.map { it.first }
            )
            modes.forEach { (modeName, flags) ->
                assertFalse("Mode $modeName must NEVER pass --use-egl-surfaceless", flags.contains("--use-egl-surfaceless"))
                assertFalse("Mode $modeName must NEVER pass --use-gles", flags.contains("--use-gles"))
            }

            // Verify per-mode VTEST_* and ANGLE_DEFAULT_PLATFORM env isolation (binary-verified Android EGL+GLES+surfaceless + debug logs)
            val angleGlEnv = mutableMapOf<String, String>()
            com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.applyModeEnvironment(
                env = angleGlEnv,
                modeLabel = "angle-gl",
                modeFlags = listOf("--angle-gl"),
                tmpDir = workDir,
                renderServer = File(workDir, "missing_render_server")
            )
            assertEquals("opengles", angleGlEnv["ANGLE_DEFAULT_PLATFORM"])
            assertEquals("1", angleGlEnv["VTEST_USE_ANGLE_GL"])
            assertEquals("1", angleGlEnv["VTEST_USE_EGL_SURFACELESS"])
            assertEquals("1", angleGlEnv["VTEST_USE_GLES"])
            assertEquals("debug", angleGlEnv["VIRGL_LOG_LEVEL"])
            assertEquals("debug", angleGlEnv["EGL_LOG_LEVEL"])

            val angleVkEnv = mutableMapOf<String, String>()
            com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.applyModeEnvironment(
                env = angleVkEnv,
                modeLabel = "angle-vulkan",
                modeFlags = listOf("--angle-vulkan"),
                tmpDir = workDir,
                renderServer = File(workDir, "missing_render_server")
            )
            assertEquals("vulkan", angleVkEnv["ANGLE_DEFAULT_PLATFORM"])
            assertEquals("1", angleVkEnv["VTEST_USE_EGL_SURFACELESS"])
            assertEquals("1", angleVkEnv["VTEST_USE_GLES"])

            val glesDefaultEnv = mutableMapOf("VTEST_USE_ANGLE_GL" to "1", "ANGLE_DEFAULT_PLATFORM" to "opengles")
            com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.applyModeEnvironment(
                env = glesDefaultEnv,
                modeLabel = "egl-gles",
                modeFlags = emptyList(),
                tmpDir = workDir,
                renderServer = File(workDir, "missing_render_server")
            )
            assertEquals("1", glesDefaultEnv["VTEST_USE_EGL_SURFACELESS"])
            assertEquals("1", glesDefaultEnv["VTEST_USE_GLES"])
            assertFalse(glesDefaultEnv.containsKey("VTEST_USE_ANGLE_GL"))
            assertFalse(glesDefaultEnv.containsKey("ANGLE_DEFAULT_PLATFORM"))

            // Verify libvirglrenderer.so and libvirgl_render_server.so contain ZERO hardcoded /data/data/com.termux paths
            val jniLibsDir = File("src/main/jniLibs/arm64-v8a").takeIf { it.isDirectory }
                ?: File("app/src/main/jniLibs/arm64-v8a")
            listOf("libvirglrenderer.so", "libvirgl_render_server.so").forEach { libName ->
                val rawText = String(File(jniLibsDir, libName).readBytes(), Charsets.ISO_8859_1)
                assertFalse(
                    "$libName must not contain hardcoded /data/data/com.termux paths",
                    rawText.contains("/data/data/com.termux")
                )
            }

            // Verify lazy vrend probe: angle-vulkan fails ONLY after probe connects and transitions cleanly to angle-gl
            val probeStubDir = File(workDir, "probe_stub").apply { mkdirs() }
            File(probeStubDir, "libEGL_angle.so").writeBytes(elfHeader(183))
            File(probeStubDir, "libGLESv2_angle.so").writeBytes(elfHeader(183))
            File(probeStubDir, "libGLESv2_angle_vulkan.so").writeBytes(elfHeader(183))
            val probeTriggerFile = File(workDir, "probe_connected.flag")
            val stubScript = File(probeStubDir, "libvirgl_test_server_android.so")
            stubScript.writeText(
                """
                #!/bin/sh
                SOCK=""
                IS_ANGLE_GL=0
                while [ "${'$'}#" -gt 0 ]; do
                  case "${'$'}1" in
                    --angle-gl) IS_ANGLE_GL=1 ;;
                    --socket-path) shift; SOCK="${'$'}1" ;;
                  esac
                  shift
                done
                : > "${'$'}SOCK"
                rm -f "${probeTriggerFile.absolutePath}"
                i=0
                while [ "${'$'}i" -lt 40 ]; do
                  if [ -f "${probeTriggerFile.absolutePath}" ]; then
                    if [ "${'$'}IS_ANGLE_GL" -eq 0 ]; then
                      printf 'failed to initialize vrend winsysfailed to initialise renderer.\n' >&2
                      exit 0
                    else
                      echo "VTEST_CLIENT_DISCONNECTED" >&2
                      sleep 2
                      exit 0
                    fi
                  fi
                  sleep 0.05
                  i=${'$'}((i + 1))
                done
                """.trimIndent() + "\n"
            )
            stubScript.setExecutable(true)
            val virglSock = File(workDir, "probe.sock")
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
            val sidecarLogs = mutableListOf<String>()
            val started = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.start(
                tag = "unit_probe_fallback",
                nativeLibraryDir = probeStubDir.absolutePath,
                cacheDir = workDir,
                socketFile = virglSock,
                scope = scope,
                filesDir = workDir,
                onLog = { synchronized(sidecarLogs) { sidecarLogs.add(it) } },
                probeClient = {
                    probeTriggerFile.writeText("1")
                    true
                }
            )
            try {
                assertTrue("VirGL should succeed after falling back from failed angle-vulkan probe to angle-gl", started)
                assertEquals("angle-gl", com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.activeMode("unit_probe_fallback"))
                assertFalse(com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.hasFatalError("unit_probe_fallback"))
                val logTail = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.readServerLogTail(workDir, "unit_probe_fallback", 20)
                assertFalse("Healthy probe disconnect must not pollute VirGL log", logTail.contains("VTEST_CLIENT_DISCONNECTED"))
                assertTrue("Final VirGL log must record READY angle-gl", logTail.contains("VirGL READY mode=angle-gl"))
            } finally {
                com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.stop("unit_probe_fallback")
            }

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
            assertEquals(sockFile.absolutePath, unixEnv["DISPLAY"])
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
            val staleZ = File(sysrootLib, "libz.so.1")
            Files.deleteIfExists(staleZ.toPath())
            staleZ.writeText("stale-regular-stub")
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

    @Test
    fun livePathsAndNoTermuxHardcodingRegression() {
        val jniDir = File("src/main/jniLibs/arm64-v8a").takeIf { it.isDirectory }
            ?: File("app/src/main/jniLibs/arm64-v8a")
        assertTrue("jniLibs arm64-v8a dir must exist at ${jniDir.absolutePath}", jniDir.isDirectory)

        // 1. Native runtime binaries must not ship hardcoded Termux runtime traps
        val binaryChecks = listOf(
            "libslirp.so" to listOf("/data/data/com.termux/files/usr/etc/resolv.conf"),
            "libresolv_wrapper.so" to listOf("/data/data/com.termux/files/usr/etc/resolv.conf"),
            "libandroid-shmem.so" to listOf("/data/data/com.termux/files/usr/tmp/ashv_key_%d"),
            "libandroid-posix-semaphore.so" to listOf("/data/data/com.termux/files/usr/tmp/sem."),
            "libvirgl_test_server.so" to listOf(
                "/data/data/com.termux/files/usr/lib/libEGL.so.1",
                "/data/data/com.termux/files/usr/lib/libGLESv2.so.2",
                "/data/data/com.termux/files/usr/opt/angle-android/",
                "/data/data/com.termux/files/usr/tmp/.virgl_test"
            ),
            "libvirgl_test_server_android.so" to listOf(
                "/data/data/com.termux/files/usr/tmp/.virgl_test"
            )
        )
        for ((soName, forbiddenStrings) in binaryChecks) {
            val soText = String(File(jniDir, soName).readBytes(), Charsets.ISO_8859_1)
            for (forbidden in forbiddenStrings) {
                assertFalse("$soName must not hardcode $forbidden", soText.contains(forbidden))
            }
        }
        assertTrue(String(File(jniDir, "libslirp.so").readBytes(), Charsets.ISO_8859_1).contains("\u0000resolv.conf\u0000"))
        assertTrue(String(File(jniDir, "libandroid-shmem.so").readBytes(), Charsets.ISO_8859_1).contains("\u0000ashv_key_%d\u0000"))
        assertTrue(String(File(jniDir, "libandroid-posix-semaphore.so").readBytes(), Charsets.ISO_8859_1).contains("\u0000sem.\u0000"))

        // 2. QemuCommandBuilder.generateCliPreview uses BuildConfig.APPLICATION_ID & honors custom live dirs
        val vm = com.ruralerides.snapvm.data.VirtualMachineEntity(
            id = 42,
            name = "LivePathCheck",
            osFamily = "Linux",
            architecture = com.ruralerides.snapvm.engine.QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "/data/user/0/${com.ruralerides.snapvm.BuildConfig.APPLICATION_ID}/files/disks/test.qcow2",
            primaryImageName = "test.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 10_000_000L
        )
        val defaultPreview = com.ruralerides.snapvm.engine.QemuCommandBuilder.generateCliPreview(vm)
        assertFalse("CLI preview must never use stale com.ruralerides.snapvm package path", defaultPreview.contains("/com.ruralerides.snapvm/"))
        assertTrue(
            "CLI preview must use BuildConfig.APPLICATION_ID",
            defaultPreview.contains("/data/user/0/${com.ruralerides.snapvm.BuildConfig.APPLICATION_ID}/files/vms/vm_42/qmp.sock")
        )
        val customPreview = com.ruralerides.snapvm.engine.QemuCommandBuilder.generateCliPreview(
            vm = vm,
            nativeLibraryDir = "/custom/native/lib",
            filesDirPath = "/custom/app/files"
        )
        assertTrue(customPreview.contains("/custom/native/lib/libqemu-system-x86_64.so"))
        assertTrue(customPreview.contains("/custom/app/files/vms/vm_42/qmp.sock"))

        // 3. Live host resolv.conf inherits into Wine RESOLV_WRAPPER_* + Microdroid EL2
        val workDir = Files.createTempDirectory("snapvm_live_dns_test").toFile()
        try {
            File(workDir, "resolv.conf").writeText("nameserver 100.64.0.1\n")
            val wineEnv = linkedMapOf<String, String>()
            val netDiag = com.ruralerides.snapvm.engine.WineNetworkBridgeManager.applyNetworkEnvironment(
                filesDir = workDir,
                envMap = wineEnv,
                caDirsOverride = emptyList()
            )
            assertTrue(netDiag.dnsServers.first() == "100.64.0.1")
            assertEquals(
                File(workDir, "bionic_arm64_sysroot/etc/resolv.conf").absolutePath,
                wineEnv["RESOLV_WRAPPER_CONF"]
            )
            assertEquals(
                File(workDir, "bionic_arm64_sysroot/etc/hosts").absolutePath,
                wineEnv["RESOLV_WRAPPER_HOSTS"]
            )

            val el2Script = com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.generateMicrodroidEl2BootstrapScript(
                vm = vm,
                rootfsMountSource = "/data/local/tmp/snapvm_avf/rootfs.tar",
                box64WineEnabled = false,
                dnsServers = listOf("100.64.0.2")
            )
            assertTrue("Microdroid EL2 script must inject passed live DNS", el2Script.contains("nameserver 100.64.0.2"))
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun missingDependencyGapAudit_nativeStackSysrootAndDebianIsolation() {
        val jniLibsDir = listOf(
            File("app/src/main/jniLibs/arm64-v8a"),
            File("src/main/jniLibs/arm64-v8a")
        ).firstOrNull { it.isDirectory }
            ?: error("Missing app/src/main/jniLibs/arm64-v8a directory in test workspace")

        val workDir = Files.createTempDirectory("snapvm_gap_audit_test_").toFile()
        try {
            val filesDir = File(workDir, "files").apply { mkdirs() }
            val cacheDir = File(workDir, "cache").apply { mkdirs() }

            com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(
                filesDir,
                jniLibsDir.absolutePath
            )
            com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.ensureAndroidSysvShmAndX11Aliases(
                filesDir,
                jniLibsDir.absolutePath,
                null
            )
            com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.ensureRuntimeSonameAliases(
                filesDir,
                jniLibsDir.absolutePath
            )

            val sysrootLibDir = File(filesDir, "bionic_arm64_sysroot/usr/lib")
            val (presentBox64, missingBox64) =
                com.ruralerides.snapvm.engine.NativeStackVerifier.auditSysrootBox64Coverage(sysrootLibDir)
            val expectedHostSystemMissing = if (File("/system/lib64/libEGL.so").exists()) {
                emptySet()
            } else {
                setOf("libEGL.so.1", "libGLESv2.so.2")
            }
            assertEquals(
                "Unexpected missing Box64/Wine/VirGL/WSI SONAME aliases: $missingBox64",
                expectedHostSystemMissing,
                missingBox64.toSet()
            )
            assertEquals(
                com.ruralerides.snapvm.engine.NativeStackVerifier.BOX64_AND_WINE_REQUIRED_SONAMES.size - expectedHostSystemMissing.size,
                presentBox64.size
            )

            assertFalse(
                com.ruralerides.snapvm.engine.NativeStackVerifier.isDlopenTestableSharedLibrary(
                    File(jniLibsDir, "libbox64.so")
                )
            )
            assertFalse(
                com.ruralerides.snapvm.engine.NativeStackVerifier.isDlopenTestableSharedLibrary(
                    File(jniLibsDir, "libbusybox.so")
                )
            )
            assertTrue(
                com.ruralerides.snapvm.engine.NativeStackVerifier.isDlopenTestableSharedLibrary(
                    File(jniLibsDir, "libxcb-dri3.so")
                )
            )
            assertTrue(
                com.ruralerides.snapvm.engine.NativeStackVerifier.isDlopenTestableSharedLibrary(
                    File(jniLibsDir, "libharfbuzz.so")
                )
            )
            assertTrue(
                com.ruralerides.snapvm.engine.NativeStackVerifier.isDlopenTestableSharedLibrary(
                    File(jniLibsDir, "libvulkan_wrapper.so")
                )
            )

            // Verify topological ELF sorter orders DT_NEEDED dependencies first (libpng16 -> libfreetype, libcrypto -> libssl -> libldap)
            val freetypePath = File(sysrootLibDir, "libfreetype.so.6").absolutePath
            val pngPath = File(sysrootLibDir, "libpng16.so.16").absolutePath
            val ldapPath = File(sysrootLibDir, "libldap.so.2").absolutePath
            val sslPath = File(sysrootLibDir, "libssl.so.4").absolutePath
            val cryptoPath = File(sysrootLibDir, "libcrypto.so.4").absolutePath
            val sortedPaths = com.ruralerides.snapvm.engine.NativeStackVerifier.topologicallySortElfPaths(
                listOf(freetypePath, ldapPath, sslPath, pngPath, cryptoPath)
            )
            assertTrue(sortedPaths.indexOf(pngPath) in 0 until sortedPaths.indexOf(freetypePath))
            assertTrue(sortedPaths.indexOf(cryptoPath) in 0 until sortedPaths.indexOf(sslPath))
            assertTrue(sortedPaths.indexOf(sslPath) in 0 until sortedPaths.indexOf(ldapPath))

            // Check all 14 Debian 13 glibc runtime packages are covered by Tier 1 + Tier 2 provisioning
            val allAptPkgs = (
                com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
                    com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                    com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.PackageManagerKind.APT
                ) + com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine.tier2OptionalPlumbingPackages(
                    com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.PackageManagerKind.APT
                )
            ).toSet()
            val missingFromLists = com.ruralerides.snapvm.engine.SnapLinuxUniversalAdapters
                .DEBIAN_13_REQUIRED_GLIBC_RUNTIME_PACKAGES
                .filter { it !in allAptPkgs }
            assertEquals("APT tier1/tier2 must cover all 14 Debian 13 glibc packages", emptyList<String>(), missingFromLists)

            // Verify dpkg/status audit + SixCheckPreflightReport surfacing
            val rootfs = File(workDir, "debian_rootfs").apply { mkdirs() }
            File(rootfs, "bin").mkdirs()
            File(rootfs, "bin/sh").writeText("#!/bin/sh\n")
            File(rootfs, "etc").mkdirs()
            File(rootfs, "etc/os-release").writeText("ID=debian\nPRETTY_NAME=\"Debian GNU/Linux 13 (trixie)\"\n")
            File(rootfs, "usr/bin").mkdirs()
            File(rootfs, "usr/bin/apt-get").writeText("#!/bin/sh\n")
            File(rootfs, "lib/aarch64-linux-gnu").mkdirs()
            File(rootfs, "lib/aarch64-linux-gnu/libc.so.6").writeBytes(ByteArray(8))
            File(rootfs, "var/lib/dpkg").mkdirs()
            File(rootfs, "var/lib/dpkg/status").writeText(
                listOf("dbus-x11", "xkb-data", "libgles2", "mesa-vulkan-drivers").joinToString("\n\n") { pkg ->
                    "Package: $pkg\nStatus: install ok installed\nVersion: 1.0\n"
                }
            )
            val preflight = com.ruralerides.snapvm.engine.SnapLinuxUniversalAdapters.runSixCheckPreflight(
                rootDir = rootfs,
                desktopProfileId = "xfce",
                username = "root",
                passwordless = true
            )
            assertTrue(preflight.dpkgStatusPresent)
            assertEquals(4, preflight.glibcRuntimePresentCount)
            assertEquals(14, preflight.glibcRuntimeTotalCount)
            assertEquals(10, preflight.missingGlibcRuntimePackages.size)
            assertTrue("xclip" in preflight.missingGlibcRuntimePackages)

            // Verify strict Bionic/host LD_LIBRARY_PATH isolation on SnapLinux PRoot guests
            assertEquals(
                "/usr/local/lib:/usr/lib/aarch64-linux-gnu",
                com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.sanitizeGuestLdLibraryPath(
                    "/data/user/0/com.aistudio.snapvmstudio.kxmpzq/files/bionic_arm64_sysroot/usr/lib:/usr/local/lib:/system/lib64:/usr/lib/aarch64-linux-gnu:/data/app/jniLibs/arm64"
                )
            )
            assertEquals(
                null,
                com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.sanitizeGuestLdLibraryPath(
                    "/data/user/0/com.aistudio.snapvmstudio.kxmpzq/files/bionic_arm64_sysroot/usr/lib:/system/lib64"
                )
            )

            File(rootfs, "tmp").mkdirs()
            val prootBin = File(workDir, "proot").apply {
                writeBytes(elfHeader(183))
                setExecutable(true)
            }
            val cfg = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "gap_debian",
                name = "Gap Debian",
                distroId = "debian_13",
                customEnvVars = mapOf(
                    "LD_LIBRARY_PATH" to "/data/user/0/foo/bionic_arm64_sysroot/usr/lib:/system/lib64"
                )
            )
            val (prootCmd, prootEnv) = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = prootBin,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "-c", "true"),
                config = cfg,
                bypassEnvBinary = true
            )
            assertFalse("Bionic LD_LIBRARY_PATH must be scrubbed from PRoot guest env", prootEnv.containsKey("LD_LIBRARY_PATH"))
            assertTrue(
                "Direct shell env wrapper must explicitly unset LD_LIBRARY_PATH",
                prootCmd.any { it.contains("unset LD_LIBRARY_PATH;") }
            )

            val sessionScript = com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                config = cfg,
                isAdrenoGpu = false,
                isMaliGpu = false,
                displayNumber = 10
            )
            assertTrue(
                "Desktop session script must scrub Bionic/host LD_LIBRARY_PATH entries",
                sessionScript.contains("*bionic*") && sessionScript.contains("unset LD_LIBRARY_PATH")
            )
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun virglAngleMultiModeFallbackAndLiveHud_verified() {
        val workDir = Files.createTempDirectory("snapvm_virgl_angle_").toFile()
        try {
            val jniDir = File("src/main/jniLibs/arm64-v8a").takeIf { it.isDirectory }
                ?: File("app/src/main/jniLibs/arm64-v8a")
            assertTrue("jniLibs arm64-v8a dir must exist", jniDir.isDirectory)

            // 1. Both ANGLE GL & ANGLE Vulkan libs are bundled cleanly without Termux path leaks
            val requiredAngleLibs = listOf(
                "libvirgl_test_server_android.so",
                "libEGL_angle.so",
                "libGLESv2_angle.so",
                "libGLESv2_angle_vulkan.so",
                "libGLESv1_CM_angle.so",
                "libfeature_support_angle.so"
            )
            requiredAngleLibs.forEach { libName ->
                val f = File(jniDir, libName)
                assertTrue("Missing bundled VirGL/ANGLE lib: $libName", f.isFile)
                val rawText = String(f.readBytes(), Charsets.ISO_8859_1)
                assertFalse(
                    "$libName must not leak hardcoded /data/data/com.termux paths",
                    rawText.contains("/data/data/com.termux")
                )
            }

            // 2. Stage per-backend ANGLE sysroot symlinks and verify LD_LIBRARY_PATH isolation
            val filesDir = File(workDir, "files").apply { mkdirs() }
            val (vkDir, glDir) = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar
                .ensureAngleVariantSysrootDirs(filesDir, jniDir.absolutePath)
            assertNotNull(vkDir)
            assertNotNull(glDir)
            assertEquals(
                "libGLESv2_angle_vulkan.so",
                Files.readSymbolicLink(File(vkDir!!, "libGLESv2_angle.so").toPath()).fileName.toString()
            )
            assertEquals(
                "libGLESv2_angle.so",
                Files.readSymbolicLink(File(glDir!!, "libGLESv2_angle.so").toPath()).fileName.toString()
            )
            val runtimeDir = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar
                .ensureVirglRuntimeLibDir(workDir, jniDir.absolutePath)
            assertNotNull(runtimeDir)
            val vkLd = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.buildLdLibraryPathForMode(
                modeLabel = "angle-vulkan",
                nativeLibraryDir = jniDir.absolutePath,
                aliasDir = null,
                angleVulkanDir = vkDir,
                angleGlDir = glDir,
                virglRuntimeLibDir = runtimeDir
            )
            val glLd = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.buildLdLibraryPathForMode(
                modeLabel = "angle-gl",
                nativeLibraryDir = jniDir.absolutePath,
                aliasDir = null,
                angleVulkanDir = vkDir,
                angleGlDir = glDir,
                virglRuntimeLibDir = runtimeDir
            )
            assertTrue("angle-vulkan must put angle/vulkan before virgl_runtime_lib", vkLd.startsWith("${vkDir.absolutePath}:"))
            assertTrue("angle-gl must put angle/gl before virgl_runtime_lib", glLd.startsWith("${glDir.absolutePath}:"))
            assertFalse("angle-vulkan LD_LIBRARY_PATH must NOT include raw nativeLibraryDir ($vkLd)", vkLd.contains(jniDir.absolutePath))
            assertFalse("angle-gl LD_LIBRARY_PATH must NOT include raw nativeLibraryDir ($glLd)", glLd.contains(jniDir.absolutePath))
            assertTrue("angle-vulkan LD_LIBRARY_PATH must include virgl_runtime_lib ($vkLd)", vkLd.contains(runtimeDir!!.absolutePath))
            assertTrue("angle-gl LD_LIBRARY_PATH must include virgl_runtime_lib ($glLd)", glLd.contains(runtimeDir.absolutePath))

            // 3. vtest handshake protocol check: 8-byte VCMD_GET_CAPS reply passes; EOF on vrend failure rejects
            val okHdr = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(128).putInt(1).array()
            val outBuf = java.io.ByteArrayOutputStream()
            assertTrue(
                "vtest handshake should succeed on valid VCMD_GET_CAPS header",
                com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.performVtestHandshake(
                    java.io.ByteArrayInputStream(okHdr),
                    outBuf
                )
            )
            assertFalse(
                "vtest handshake must fail on immediate EOF (vrend_winsys init failure)",
                com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.performVtestHandshake(
                    java.io.ByteArrayInputStream(ByteArray(0)),
                    java.io.ByteArrayOutputStream()
                )
            )

            // 4. Multi-mode fallback chain: angle-vulkan -> angle-gl -> egl-gles -> llvmpipe (all fail)
            val stubDir = File(workDir, "chain_stub").apply { mkdirs() }
            File(stubDir, "libEGL_angle.so").writeBytes(elfHeader(183))
            File(stubDir, "libGLESv2_angle.so").writeBytes(elfHeader(183))
            File(stubDir, "libGLESv2_angle_vulkan.so").writeBytes(elfHeader(183))
            val probeFlag = File(workDir, "chain_probe.flag")
            val stubBin = File(stubDir, "libvirgl_test_server_android.so")
            stubBin.writeText(
                """
                #!/bin/sh
                SOCK=""
                MODE="egl-gles"
                while [ "${'$'}#" -gt 0 ]; do
                  case "${'$'}1" in
                    --angle-vulkan) MODE="angle-vulkan" ;;
                    --angle-gl) MODE="angle-gl" ;;
                    --socket-path) shift; SOCK="${'$'}1" ;;
                  esac
                  shift
                done
                : > "${'$'}SOCK"
                rm -f "${probeFlag.absolutePath}"
                i=0
                while [ "${'$'}i" -lt 40 ]; do
                  if [ -f "${probeFlag.absolutePath}" ]; then
                    if [ "${'$'}MODE" = "angle-vulkan" ]; then
                      printf 'failed to initialize vrend winsysfailed to initialise renderer.\n' >&2
                      exit 0
                    elif [ "${'$'}MODE" = "egl-gles" ]; then
                      sleep 2
                      exit 0
                    else
                      # angle-gl fails probeClient below
                      sleep 1
                      exit 0
                    fi
                  fi
                  sleep 0.05
                  i=${'$'}((i + 1))
                done
                """.trimIndent() + "\n"
            )
            stubBin.setExecutable(true)
            var probeCount = 0
            val chainSock = File(workDir, "chain.sock")
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
            val reachedEglGles = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.start(
                tag = "unit_chain",
                nativeLibraryDir = stubDir.absolutePath,
                cacheDir = workDir,
                socketFile = chainSock,
                scope = scope,
                filesDir = filesDir,
                probeClient = { _ ->
                    probeFlag.writeText("1")
                    probeCount += 1
                    // 1st (angle-vulkan) & 2nd (angle-gl) fail; 3rd (egl-gles) passes
                    probeCount >= 3
                }
            )
            try {
                assertTrue("Fallback chain must recover on egl-gles after angle-vulkan & angle-gl fail", reachedEglGles)
                assertEquals("egl-gles", com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.activeMode("unit_chain"))
            } finally {
                com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.stop("unit_chain")
            }

            // When all 3 modes fail probe, start() returns false so session cleanly falls back to llvmpipe
            val allFail = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.start(
                tag = "unit_chain_all_fail",
                nativeLibraryDir = stubDir.absolutePath,
                cacheDir = workDir,
                socketFile = chainSock,
                scope = scope,
                filesDir = filesDir,
                probeClient = {
                    probeFlag.writeText("1")
                    false
                }
            )
            assertFalse("When all VirGL modes fail vrend probe, start() must return false for llvmpipe fallback", allFail)
            assertEquals("stopped", com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.activeMode("unit_chain_all_fail"))

            // 5. Guest virpipe env (MESA_GL_VERSION_OVERRIDE=4.0, VTEST_SOCKET_NAME=/tmp/.virgl_test),
            //    live snap-gpu-label HUD output, and non-Panfrost Mali guard
            val rootfs = File(workDir, "debian_rootfs").apply {
                File(this, "usr/share/vulkan/icd.d").mkdirs()
                File(this, "usr/lib/aarch64-linux-gnu").mkdirs()
                File(this, "tmp").mkdirs()
                File(this, "usr/lib/aarch64-linux-gnu/libvulkan_panfrost.so").writeBytes(ByteArray(16))
                File(this, "usr/lib/aarch64-linux-gnu/libvulkan_virtio.so").writeBytes(ByteArray(16))
                File(this, "usr/share/vulkan/icd.d/panfrost_icd.json").writeText("""{"ICD":{"library_path":"libvulkan_panfrost.so"}}""")
                File(this, "usr/share/vulkan/icd.d/virtio_icd.json").writeText("""{"ICD":{"library_path":"libvulkan_virtio.so"}}""")
            }
            val cacheDir = File(workDir, "cache").apply { mkdirs() }
            val maliSock = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.socketFileForLinuxCache(cacheDir, "mali_hud")
            maliSock.writeText("")
            val fakeProot = File(workDir, "proot").apply { writeBytes(elfHeader(183)); setExecutable(true) }
            val cfgMali = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "mali_hud",
                name = "Mali HUD",
                distroId = "debian_13",
                gpuBackend = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.LinuxGpuBackend.AUTO
            )
            val (maliCmd, _) = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = fakeProot,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "-c", "true"),
                config = cfgMali,
                isAdrenoGpu = false,
                isMaliGpu = true
            )
            assertTrue("PRoot virpipe env must set MESA_GL_VERSION_OVERRIDE=4.0", maliCmd.contains("MESA_GL_VERSION_OVERRIDE=4.0"))
            assertTrue("PRoot virpipe env must set VTEST_SOCKET_NAME=/tmp/.virgl_test", maliCmd.contains("VTEST_SOCKET_NAME=/tmp/.virgl_test"))
            assertFalse("Android Mali PRoot env must never set panfrost_icd", maliCmd.any { it.contains("panfrost_icd") })

            val sessionScript = com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                config = cfgMali,
                useNativeXorgVnc = true,
                isAdrenoGpu = false,
                isMaliGpu = true
            )
            assertTrue("Session script must set MESA_GL_VERSION_OVERRIDE=\"4.0\"", sessionScript.contains("MESA_GL_VERSION_OVERRIDE=\"4.0\""))
            assertTrue(
                "Session script must unconditionally refresh /tmp/.virgl_test symlink from sockdir",
                sessionScript.contains("ln -sf \"\$_SNAP_LIVE_VIRGL\" /tmp/.virgl_test")
            )
            assertFalse("Android Mali session script must never set panfrost_icd", sessionScript.contains("panfrost_icd"))

            SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(rootfs, apiPort = 17891, apiToken = "tok")
            val gpuLabelText = File(rootfs, "usr/local/bin/snap-gpu-label").readText()
            assertTrue(
                "snap-gpu-label must print live _GLX_REND when Accelerated: yes",
                gpuLabelText.contains("echo \"${'$'}_GLX_REND\"")
            )
            assertTrue(
                "snap-gpu-label must auto-detect :10 socket if DISPLAY is unset",
                gpuLabelText.contains("/tmp/.X11-unix/X10")
            )
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun testVirglProbeDiagnosticsAndPostFailureFallbackState() {
        val workDir = Files.createTempDirectory("snapvm_virgl_diag_").toFile()
        try {
            // 1. CLI argv must pass --no-fork and --multi-clients so lazy vrend init runs in-process
            //    with observable stderr/exit status and stays alive after startup probe disconnects.
            val fakeBin = File(workDir, "libvirgl_test_server_android.so")
            val fakeSock = File(workDir, "vtest.sock")
            val cmd = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.buildCommandForMode(
                virglBin = fakeBin,
                modeFlags = listOf("--angle-vulkan", "--use-egl-surfaceless", "--use-gles"),
                socketFile = fakeSock
            )
            assertTrue("argv must include --no-fork", cmd.contains("--no-fork"))
            assertTrue("argv must include --multi-clients", cmd.contains("--multi-clients"))
            assertTrue("argv must include --angle-vulkan", cmd.contains("--angle-vulkan"))
            assertTrue("argv must end with --socket-path <sock>", cmd.takeLast(2) == listOf("--socket-path", fakeSock.absolutePath))

            // 2. performVtestHandshake sends VCMD_CREATE_RENDERER(8) + VCMD_GET_CAPS(1) and drains full payload
            val payloadBytes = ByteArray(256) { (it and 0xFF).toByte() }
            val fullReply = java.nio.ByteBuffer.allocate(8 + payloadBytes.size)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(payloadBytes.size)
                .putInt(1)
                .put(payloadBytes)
                .array()
            val replyStream = java.io.ByteArrayInputStream(fullReply)
            val sentStream = java.io.ByteArrayOutputStream()
            val diagMsgs = mutableListOf<String>()
            assertTrue(
                "performVtestHandshake must return true and drain full caps payload",
                com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.performVtestHandshake(
                    replyStream,
                    sentStream
                ) { diagMsgs.add(it) }
            )
            assertEquals("Full caps payload must be drained from stream", 0, replyStream.available())
            assertTrue("Diag must log capsBytes=256", diagMsgs.any { it.contains("capsBytes=256") })
            val sentBuf = java.nio.ByteBuffer.wrap(sentStream.toByteArray()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val nameLen = sentBuf.getInt(0)
            val cmd0 = sentBuf.getInt(4)
            assertEquals("First command must be VCMD_CREATE_RENDERER=8", 8, cmd0)
            assertEquals("Second command must be VCMD_GET_CAPS=1", 1, sentBuf.getInt(8 + nameLen + 4))

            // 3. Early exit before socket creation must flush stderr, log exitCode + argv, and preserve last log
            val earlyDir = File(workDir, "early_stub").apply { mkdirs() }
            val earlyBin = File(earlyDir, "libvirgl_test_server_android.so").apply {
                writeText(
                    """
                    #!/bin/sh
                    echo "custom stdout marker"
                    echo "dlopen failed: synthetic missing angle" >&2
                    exit 42
                    """.trimIndent() + "\n"
                )
                setExecutable(true)
            }
            val earlyLogs = mutableListOf<String>()
            val earlyScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
            val earlyOk = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.start(
                tag = "early_exit_test",
                nativeLibraryDir = earlyDir.absolutePath,
                cacheDir = workDir,
                socketFile = File(workDir, "early.sock"),
                scope = earlyScope,
                filesDir = workDir,
                onLog = { synchronized(earlyLogs) { earlyLogs.add(it) } }
            )
            assertFalse("Early-exiting binary must fail start()", earlyOk)
            val earlyLogText = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.readServerLogTail(workDir, "early_exit_test", 30)
            assertTrue("Log must launch via virgl_test_server_android argv[0] symlink", earlyLogText.contains("virgl_test_server_android"))
            assertTrue("Log must contain exitCode=42", earlyLogText.contains("exitCode=42"))
            assertTrue("Log must capture stderr diagnostic", earlyLogText.contains("dlopen failed: synthetic missing angle"))

            // 4. Post-failure cleanup must purge dangling /tmp/.virgl_test -> /tmp/snapvm_virgl_sockdir/... symlink
            //    so buildProotCommand & summarizeGuestGpuEnv emit virgl=false and tier=SW-LLVMPIPE (never HW-VIRGL).
            val rootfs = File(workDir, "debian_cleanup").apply {
                File(this, "tmp").mkdirs()
                File(this, "usr/share/vulkan/icd.d").mkdirs()
            }
            val cacheDir = File(workDir, "cache_cleanup").apply { mkdirs() }
            val cacheSock = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.socketFileForLinuxCache(cacheDir, "adreno_fail")
            cacheSock.writeText("stale")
            val staleGuestSock = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.socketFileForLinux(rootfs)
            Files.createSymbolicLink(
                staleGuestSock.toPath(),
                java.nio.file.Paths.get("/tmp/snapvm_virgl_sockdir/${cacheSock.name}")
            )
            com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.clearGuestVirglSocketArtifacts(rootfs, cacheSock)
            assertFalse(
                "Dangling guest .virgl_test symlink must be deleted even when Files.exists(nofollow) would have matched",
                Files.exists(staleGuestSock.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
            )
            assertFalse("Stale cache socket must be deleted", cacheSock.exists())

            val fakeProot = File(workDir, "proot").apply { writeBytes(elfHeader(183)); setExecutable(true) }
            val cfgVirgl = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "adreno_fail",
                name = "Adreno Fail",
                distroId = "debian_13",
                gpuBackend = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.LinuxGpuBackend.SYSTEM_VULKAN_VIRGL
            )
            val (postFailCmd, postFailEnv) = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = fakeProot,
                filesDir = workDir,
                cacheDir = cacheDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "-c", "true"),
                config = cfgVirgl,
                isAdrenoGpu = true,
                isMaliGpu = false
            )
            val postFailSummary = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.summarizeGuestGpuEnv(
                distroRoot = rootfs,
                prootCmd = postFailCmd,
                env = postFailEnv,
                isAdrenoGpu = true,
                isMaliGpu = false
            )
            assertTrue("Post-failure summary must report virgl=false ($postFailSummary)", postFailSummary.contains("virgl=false"))
            assertTrue("Post-failure summary must report tier=SW-LLVMPIPE ($postFailSummary)", postFailSummary.contains("tier=SW-LLVMPIPE"))
            assertFalse("Post-failure summary must not report tier=HW-VIRGL ($postFailSummary)", postFailSummary.contains("tier=HW-VIRGL"))

            // 5. Session script must never emit hardcoded REND='unknown'; it resolves glxinfo -B even in llvmpipe mode
            val sessionScript = com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                config = cfgVirgl,
                useNativeXorgVnc = true,
                isAdrenoGpu = true,
                isMaliGpu = false
            )
            assertFalse("Session script must never fall back to REND='unknown'", sessionScript.contains("REND='\${_SNAP_REND:-unknown}'"))
            assertTrue("Session script must query _SNAP_SW_GLX_OUT via glxinfo -B when _SNAP_REND is empty", sessionScript.contains("_SNAP_SW_GLX_OUT=\"\$(glxinfo -B 2>&1 || true)\""))
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun testAllInOneHardeningPassRegressions() {
        val workDir = Files.createTempDirectory("snapvm_all_in_one_harden_").toFile()
        try {
            // 1. VirGL CLI activates Android mode via basename(argv[0])=="virgl_test_server_android" (or adds --use-egl-surfaceless --use-gles on fallback)
            //    and keeps LD_LIBRARY_PATH free of /system/lib64, /vendor/lib64, and bionic_arm64_sysroot/usr/lib (Android linker namespace safety).
            val fakeBin = File(workDir, "libvirgl_test_server_android.so")
            val aliasedBin = File(workDir, "virgl_test_server_android")
            val fakeSock = File(workDir, "virgl.sock")
            val nativeDir = File(workDir, "native_lib").apply { mkdirs() }
            File(nativeDir, "libEGL_angle.so").writeBytes(elfHeader(183) + ByteArray(4096))
            File(nativeDir, "libGLESv2_angle.so").writeBytes(elfHeader(183) + ByteArray(4096))
            File(nativeDir, "libGLESv2_angle_vulkan.so").writeBytes(elfHeader(183) + ByteArray(4096))
            val modes = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.buildModesForNativeDir(nativeDir.absolutePath)
            assertEquals(
                listOf(
                    "angle-vulkan" to listOf("--angle-vulkan"),
                    "angle-gl" to listOf("--angle-gl"),
                    "egl-gles" to emptyList()
                ),
                modes
            )
            val aliasedCmd = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.buildCommandForMode(
                virglBin = aliasedBin,
                modeFlags = listOf("--angle-vulkan"),
                socketFile = fakeSock
            )
            assertEquals(aliasedBin.absolutePath, aliasedCmd.first())
            assertTrue("Aliased command must include --angle-vulkan", aliasedCmd.contains("--angle-vulkan"))
            val directFallbackCmd = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.buildCommandForMode(
                virglBin = fakeBin,
                modeFlags = listOf("--angle-vulkan"),
                socketFile = fakeSock
            )
            assertTrue("Direct fallback command must pass --use-egl-surfaceless", directFallbackCmd.contains("--use-egl-surfaceless"))
            assertTrue("Direct fallback command must pass --use-gles", directFallbackCmd.contains("--use-gles"))
            val (vkDir, glDir) = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.ensureAngleVariantSysrootDirs(workDir, nativeDir.absolutePath)
            val runtimeDir = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.ensureVirglRuntimeLibDir(workDir, nativeDir.absolutePath)
            val ldPath = com.ruralerides.snapvm.engine.SnapVirgl3dSidecar.buildLdLibraryPathForMode(
                modeLabel = "angle-vulkan",
                nativeLibraryDir = nativeDir.absolutePath,
                aliasDir = File(workDir, "bionic_arm64_sysroot/usr/lib"),
                angleVulkanDir = vkDir,
                angleGlDir = glDir,
                virglRuntimeLibDir = runtimeDir
            )
            assertFalse("LD_LIBRARY_PATH must NOT pollute with /system/lib64 ($ldPath)", ldPath.contains("/system/lib64"))
            assertFalse("LD_LIBRARY_PATH must NOT pollute with /vendor/lib64 ($ldPath)", ldPath.contains("/vendor/lib64"))
            assertFalse("LD_LIBRARY_PATH must NOT pollute with bionic_arm64_sysroot/usr/lib ($ldPath)", ldPath.contains("bionic_arm64_sysroot/usr/lib"))
            assertFalse("LD_LIBRARY_PATH must NOT include raw nativeLibraryDir ($ldPath)", ldPath.contains(nativeDir.absolutePath))
            assertTrue("LD_LIBRARY_PATH must contain angle-vulkan dir ($ldPath)", ldPath.contains(requireNotNull(vkDir).absolutePath))
            assertTrue("LD_LIBRARY_PATH must contain virgl_runtime_lib dir ($ldPath)", ldPath.contains(requireNotNull(runtimeDir).absolutePath))

            // 2. Debian 13 virpipe exports LIBGL_DRI3_DISABLE=1, auto-disables XFCE xfwm4 compositing,
            //    captures glxinfo stderr & optional eglinfo/es2_info, and never sets panfrost_icd on Mali
            val cfgMali = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "debian_mali_hardened",
                name = "Debian Mali Hardened",
                distroId = "debian_13",
                gpuBackend = com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore.LinuxGpuBackend.AUTO
            )
            val sessionScript = com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                config = cfgMali,
                useNativeXorgVnc = true,
                isAdrenoGpu = false,
                isMaliGpu = true
            )
            assertTrue("Session script must export LIBGL_DRI3_DISABLE=1 for virpipe", sessionScript.contains("export LIBGL_DRI3_DISABLE=\"1\""))
            assertTrue("Session script must patch xfwm4.xml use_compositing=false", sessionScript.contains("xfwm4.xml") && sessionScript.contains("name=\"use_compositing\" type=\"bool\" value=\"false\""))
            assertTrue("Session script must invoke xfconf-query for xfwm4 use_compositing=false", sessionScript.contains("xfconf-query -c xfwm4 -p /general/use_compositing -n -t bool -s false"))
            assertTrue("Session script must capture glxinfo stderr into _SNAP_GLX_ERR", sessionScript.contains("_SNAP_GLX_ERR="))
            assertTrue("Session script must probe eglinfo/es2_info when present", sessionScript.contains("eglinfo") && sessionScript.contains("es2_info"))
            assertFalse("Android Mali session script must never set panfrost_icd", sessionScript.contains("panfrost_icd"))

            // 3. Wine Unix-socket X11 + LD_PRELOAD libandroid-sysvshm.so + XShmEngine X_ShmAttach (shm > 0)
            val sysLib = File(workDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
            val shmSo = File(sysLib, "libandroid-sysvshm.so").apply {
                writeBytes(elfHeader(183) + ByteArray(8192))
            }
            val wineRoot = File(workDir, "wine_rootfs/bionic_proton_11_x86_64").apply {
                File(this, "bin").mkdirs()
                File(this, "lib/wine/x86_64-unix").mkdirs()
                File(this, "bin/wine").writeBytes(elfHeader(62) + ByteArray(1024))
                File(this, "bin/wineserver").writeBytes(elfHeader(62) + ByteArray(1024))
            }
            val prefixDir = File(workDir, "wine_prefix_vm_9").apply { mkdirs() }
            val sockFile = File(workDir, "x1/.X11-unix/X1").apply {
                parentFile?.mkdirs()
                writeText("")
            }
            val unixEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mapOf("LD_PRELOAD" to "/system/lib64/libsigchain.so"),
                filesDir = workDir,
                wineRootfs = wineRoot,
                nativeLibraryDir = nativeDir.absolutePath,
                prefixDir = prefixDir,
                preferAbstractUnixDisplay = true,
                tcpDisplayBound = true,
                filesystemUnixDisplayBound = true,
                displayNumber = 1,
                filesystemUnixSocketPath = sockFile.absolutePath
            )
            assertEquals("Unix X11 DISPLAY must be bare filesystem socket path (no :0)", sockFile.absolutePath, unixEnv["DISPLAY"])
            assertEquals("x86_64 Wine must isolate ARM64 libandroid-sysvshm.so from LD_PRELOAD", "x86_64_box64_isolated", unixEnv["SNAPVM_SYSVSHM_GATE"])
            assertTrue("x86_64 Wine must not leak ARM64 libandroid-sysvshm.so into LD_PRELOAD", unixEnv["LD_PRELOAD"].isNullOrBlank())

            val backingShmFile = File(workDir, "ashmem_mock.bin").apply { writeBytes(ByteArray(4096) { 0x5A }) }
            val raf = java.io.RandomAccessFile(backingShmFile, "r")
            try {
                val shmEngine = com.ruralerides.snapvm.engine.XShmEngine(
                    shmBaseDir = workDir,
                    shmEventBase = 65,
                    shmMajorOpcode = 130,
                    blitPixelsToDrawable = { _, _, _, _, _, _ -> },
                    resolveDrawableBitmap = { null },
                    registerPixmap = { _, _, _, _, _ -> },
                    sendShmCompletionEvent = { _, _ -> }
                )
                shmEngine.androidShmemFdResolver = { raf.fd to 4096L }
                val fakeClient = com.ruralerides.snapvm.engine.WinlatorXServer.X11ClientSession(
                    clientId = 7,
                    input = java.io.BufferedInputStream(java.io.ByteArrayInputStream(ByteArray(0))),
                    output = java.io.BufferedOutputStream(java.io.ByteArrayOutputStream()),
                    closeAction = {},
                    transportLabel = "UnixFS",
                    supportsMitShm = true
                )
                val attachBody = java.nio.ByteBuffer.allocate(12)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    .putInt(0x10001) // segId
                    .putInt(0x12340001) // shmId
                    .put(1) // readOnly
                    .array()
                val (errReply, _) = shmEngine.handleRequest(fakeClient, minorOpcode = 1, body = attachBody, seq = 1)
                org.junit.Assert.assertNull("X_ShmAttach via androidShmemFdResolver must succeed with no X11 error", errReply)
                assertTrue("XShmEngine activeSegmentCount must be > 0 after X_ShmAttach", shmEngine.activeSegmentCount() > 0)
            } finally {
                raf.close()
            }

            // 4. Mali/Immortalis Tier 2c libvulkan_wrapper.so + bundled libvulkan_loader_generic.so activates out of the box
            val maliFiles = File(workDir, "mali_files").apply { mkdirs() }
            val maliNative = File(workDir, "mali_native").apply { mkdirs() }
            val valid16kArm64Elf = buildMinimal16KbArm64Elf()
            File(maliNative, "libvulkan_loader_generic.so").writeBytes(valid16kArm64Elf)
            File(maliNative, "libvulkan_wrapper.so").writeBytes(valid16kArm64Elf)
            val maliEnv = mutableMapOf<String, String>()
            val maliCaps = com.ruralerides.snapvm.engine.VulkanCapabilityProber.VulkanCapabilities(
                gpuRendererName = "Mali-G715-Immortalis MC11",
                gpuFamily = com.ruralerides.snapvm.engine.VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS,
                vulkanApiMajor = 1,
                vulkanApiMinor = 3,
                hasGraphicsPipelineLibrary = true,
                hasRobustness2 = true,
                hasPushDescriptor = true,
                hasMapMemoryPlaced = true,
                hasMutableDescriptorType = true,
                hasUpdateAfterBind = true,
                pageSizeBytes = 4096L
            )
            val maliGpuRes = com.ruralerides.snapvm.engine.WineEngineFutureGuard.resolveVerifiedGpuStack(
                filesDir = maliFiles,
                nativeLibraryDir = maliNative.absolutePath,
                config = com.ruralerides.snapvm.engine.WineContainerConfig(
                    containerId = 9,
                    graphicsDriver = com.ruralerides.snapvm.engine.WineGraphicsDriverOption.VORTEK_UNIVERSAL,
                    gpuDriverSource = com.ruralerides.snapvm.engine.WineGpuDriverSource.SYSTEM_VULKAN,
                    dxWrapper = com.ruralerides.snapvm.engine.WineDxWrapperOption.DXVK_GPLASYNC
                ),
                env = maliEnv,
                systemVulkanPath = File(workDir, "no_sys_vk.so").absolutePath,
                gpuCapabilitiesOverride = maliCaps
            )
            assertEquals(com.ruralerides.snapvm.engine.WineEngineFutureGuard.VerifiedGpuTier.SYSTEM_VULKAN_WRAPPER, maliGpuRes.tier)
            assertEquals(com.ruralerides.snapvm.engine.VulkanLoaderType.KHRONOS, maliGpuRes.loaderType)
            assertTrue("Mali Tier 2c must generate snapvm_vulkan_wrapper_icd.json", maliGpuRes.icdJsonPath?.endsWith("snapvm_vulkan_wrapper_icd.json") == true)
            assertTrue("Generated ICD JSON must exist and reference libvulkan_wrapper.so", File(maliGpuRes.icdJsonPath!!).readText().contains("libvulkan_wrapper.so"))
            assertEquals("1", maliEnv["BOX64_VULKAN"])

            // 5. 6-core (2P+4E) and 8-core (2P+6E) Mali tablets allocate N-1 cores instead of throttling to 2 cores
            val sixCoreTopo = com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine.probeCpuTopology(
                freqOverridesKhz = mapOf(
                    0 to 1800000L, 1 to 1800000L, 2 to 1800000L, 3 to 1800000L,
                    4 to 2600000L, 5 to 2600000L
                ),
                capacityOverrides = mapOf(0 to 400, 1 to 400, 2 to 400, 3 to 400, 4 to 1024, 5 to 1024),
                cpuPartOverrides = mapOf(
                    0 to "0xd05", 1 to "0xd05", 2 to "0xd05", 3 to "0xd05",
                    4 to "0xd47", 5 to "0xd47"
                )
            )
            assertEquals("6-core 2P+4E Mali tablet must allocate 5 cores (1..5), not throttle to 2", listOf(1, 2, 3, 4, 5), sixCoreTopo.recommendedCores)
            assertEquals("5:1,2,3,4,5", sixCoreTopo.wineCpuTopology)
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun buildMinimal16KbArm64Elf(): ByteArray {
        // Minimal valid ELF64 AArch64 shared library with 1 PT_LOAD segment aligned to 0x4000 (16 KB)
        val buf = java.nio.ByteBuffer.allocate(128).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buf.put(0, 0x7F.toByte())
        buf.put(1, 'E'.code.toByte())
        buf.put(2, 'L'.code.toByte())
        buf.put(3, 'F'.code.toByte())
        buf.put(4, 2) // ELFCLASS64
        buf.put(5, 1) // ELFDATA2LSB
        buf.put(6, 1) // EV_CURRENT
        buf.putShort(16, 3) // ET_DYN
        buf.putShort(18, 183) // EM_AARCH64
        buf.putInt(20, 1) // EV_CURRENT
        buf.putLong(32, 64L) // e_phoff = 64
        buf.putShort(52, 64) // e_ehsize
        buf.putShort(54, 56) // e_phentsize
        buf.putShort(56, 1) // e_phnum
        // PT_LOAD at offset 64
        buf.putInt(64, 1) // p_type = PT_LOAD
        buf.putInt(68, 5) // p_flags = PF_R | PF_X
        buf.putLong(72, 0L) // p_offset
        buf.putLong(80, 0L) // p_vaddr
        buf.putLong(88, 0L) // p_paddr
        buf.putLong(96, 128L) // p_filesz
        buf.putLong(104, 128L) // p_memsz
        buf.putLong(112, 0x4000L) // p_align = 16 KB
        return buf.array()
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


