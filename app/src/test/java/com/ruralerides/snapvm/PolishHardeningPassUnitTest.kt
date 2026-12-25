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

            // 4. Genuine Mali selects panfrost_icd.json
            val maliRes = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.resolveGuestVulkanIcd(
                distroRoot = rootfs,
                preferTurnip = false,
                isMaliGpu = true,
                hasVirglSocket = false
            )
            assertEquals("/usr/share/vulkan/icd.d/panfrost_icd.json", maliRes.bestAvailableIcdGuestPath)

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
            assertTrue("VirGL branch must set MESA_LOADER_DRIVER_OVERRIDE=\"virgl\"", scriptNonMali.contains("export MESA_LOADER_DRIVER_OVERRIDE=\"virgl\""))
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

            // 7. buildProotCommand with VirGL socket sets virpipe/virgl/virtio_icd and no LIBGL_ALWAYS_SOFTWARE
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
            assertTrue(virglCmd.any { it == "MESA_LOADER_DRIVER_OVERRIDE=virgl" })
            assertTrue(virglCmd.any { it == "VK_ICD_FILENAMES=/usr/share/vulkan/icd.d/virtio_icd.json" })
            assertTrue(virglCmd.any { it == "VK_DRIVER_FILES=/usr/share/vulkan/icd.d/virtio_icd.json" })
            assertFalse(virglCmd.any { it == "LIBGL_ALWAYS_SOFTWARE=1" })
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
