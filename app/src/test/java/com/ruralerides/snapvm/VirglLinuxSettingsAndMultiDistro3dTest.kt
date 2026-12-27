package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxGlobalSettingsStore
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapVirgl3dSidecar
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.VulkanLoaderManager
import com.ruralerides.snapvm.engine.AssetDownloadPhase
import com.ruralerides.snapvm.engine.VmAssetDownloadManager
import com.ruralerides.snapvm.engine.WineAppCompatShims
import com.ruralerides.snapvm.engine.WineContainerProcessManager
import com.ruralerides.snapvm.engine.WineLaunchSpecBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VirglLinuxSettingsAndMultiDistro3dTest {

    @Test
    fun testVirglAndroidArgv0SymlinkAndPreferredModeOrdering() {
        val workDir = Files.createTempDirectory("snapvm_virgl_argv0_").toFile()
        try {
            val nativeDir = File(workDir, "jni").apply { mkdirs() }
            val elf64Arm64 = ByteArray(64).apply {
                this[0] = 0x7F; this[1] = 'E'.code.toByte(); this[2] = 'L'.code.toByte(); this[3] = 'F'.code.toByte()
                this[18] = 183.toByte(); this[19] = 0
            }
            val serverBin = File(nativeDir, "libvirgl_test_server_android.so").apply { writeBytes(elf64Arm64) }
            File(nativeDir, "libEGL_angle.so").writeBytes(elf64Arm64)
            File(nativeDir, "libGLESv2_angle.so").writeBytes(elf64Arm64)
            File(nativeDir, "libGLESv2_angle_vulkan.so").writeBytes(elf64Arm64)

            val symlink = SnapVirgl3dSidecar.ensureAndroidArgv0Symlink(workDir, serverBin)
            assertEquals("virgl_test_server_android", symlink.name)
            assertTrue("Symlink must exist and resolve to target", symlink.exists())

            val glFirst = SnapVirgl3dSidecar.buildModesForNativeDir(nativeDir.absolutePath, preferredMode = "angle-gl")
            assertEquals(listOf("angle-gl", "angle-vulkan", "egl-gles"), glFirst.map { it.first })

            val eglFirst = SnapVirgl3dSidecar.buildModesForNativeDir(nativeDir.absolutePath, preferredMode = "egl-gles")
            assertEquals(listOf("egl-gles", "angle-vulkan", "angle-gl"), eglFirst.map { it.first })
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun testSnapLinuxGlobalSettingsRoundTripApplyAndCleanup() {
        val workDir = Files.createTempDirectory("snapvm_linux_settings_").toFile()
        val cacheDir = File(workDir, "cache").apply { mkdirs() }
        try {
            val defaults = SnapLinuxGlobalSettingsStore.LinuxGlobalSettings(
                virglMode = SnapLinuxGlobalSettingsStore.VirglModePreference.ANGLE_GL,
                virglVerboseDebug = false,
                displayTransport = SnapLinuxGlobalSettingsStore.LinuxDisplayTransport.DIRECT_X11_MIT_SHM,
                disableDri3PresentWaitFence = true,
                enableExperimentalMaliPanvk = false,
                defaultScreenWidth = 1920,
                defaultScreenHeight = 1080,
                defaultDpi = 168
            )
            assertEquals(SnapLinuxGlobalSettingsStore.VirglModePreference.ANGLE_GL, defaults.virglMode)
            assertEquals(SnapLinuxGlobalSettingsStore.LinuxDisplayTransport.DIRECT_X11_MIT_SHM, defaults.displayTransport)
            assertEquals(168, defaults.defaultDpi)

            val virglLog = File(cacheDir, "virgl_logs/test.log").apply { parentFile?.mkdirs(); writeText("logdata") }
            val virglTmp = File(cacheDir, "virgl_tmp/stale.sock").apply { parentFile?.mkdirs(); writeBytes(ByteArray(2048)) }
            val freedTmp = SnapLinuxGlobalSettingsStore.cleanLinuxTempCaches(cacheDir)
            assertTrue("Expected reclaimed bytes > 0, got $freedTmp", freedTmp > 0L)
            assertFalse(virglLog.exists())
            assertFalse(virglTmp.exists())
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun testAllLinuxDistrosAndDesktopProfilesIncludeFull3dPackages() {
        val guiProfiles = SnapLinuxContainerEngine.DesktopGuiProfile.entries.filter {
            it != SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY
        }
        val requiredByPm = mapOf(
            SnapLinuxContainerEngine.PackageManagerKind.APT to listOf("libgl1-mesa-dri", "libegl-mesa0", "libgles2", "mesa-vulkan-drivers"),
            SnapLinuxContainerEngine.PackageManagerKind.APK to listOf("mesa-dri-gallium", "mesa-egl", "mesa-gles", "mesa-vulkan-virtio", "mesa-vulkan-freedreno"),
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN to listOf("mesa", "vulkan-icd-loader", "vulkan-virtio", "vulkan-freedreno"),
            SnapLinuxContainerEngine.PackageManagerKind.DNF to listOf("mesa-dri-drivers", "mesa-libEGL", "mesa-libGLES", "mesa-vulkan-drivers")
        )
        requiredByPm.forEach { (pm, expectedPkgs) ->
            guiProfiles.forEach { profile ->
                val tier1 = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(profile, pm)
                val tier2 = SnapLinuxHardeningAndProvisionEngine.tier2OptionalPlumbingPackages(pm, profile)
                val profilePkgs = profile.packagesFor(pm)
                expectedPkgs.forEach { pkg ->
                    assertTrue("Tier1 $pm/${profile.id} missing 3D package $pkg", pkg in tier1)
                    assertTrue("Tier2 $pm/${profile.id} missing 3D package $pkg", pkg in tier2)
                    assertTrue("DesktopGuiProfile $pm/${profile.id} missing 3D package $pkg", pkg in profilePkgs)
                }
            }
        }
        // Distro-agnostic VirGL session script check for Alpine / Arch / Fedora
        listOf("alpine_3_21", "arch_linux", "fedora_41", "ubuntu_24_04", "kali_rolling").forEach { distroId ->
            val cfg = SnapLinuxContainerConfigStore.createSmartDefaults(distroId, distroId, distroId)
            val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                config = cfg,
                useNativeXorgVnc = true,
                isAdrenoGpu = true,
                isMaliGpu = false
            )
            assertTrue("$distroId must support virpipe VirGL 3D", script.contains("export GALLIUM_DRIVER=\"virpipe\""))
            assertFalse("$distroId disconnect log must not hardcode Debian 13", script.contains("Debian 13 virpipe"))
        }
    }

    @Test
    fun testDownloadCatalogsContainNoFixed404OrCleartextUrls() {
        assertTrue(VulkanLoaderManager.FALLBACK_DEB_URL.contains("1.4.372"))
        assertFalse(VulkanLoaderManager.FALLBACK_DEB_URL.contains("1.4.371"))

        val arch = SnapLinuxContainerEngine.DISTRO_CATALOG.first { it.id == "arch_linux" }
        assertTrue("Arch Linux ARM primary must use HTTPS", arch.rootfsUrlArm64.startsWith("https://"))
        assertTrue("Arch Linux ARM must include LXC fallback", arch.fallbackUrlsArm64.contains("lxc://archlinux/current"))

        val ubuntu24 = SnapLinuxContainerEngine.DISTRO_CATALOG.first { it.id == "ubuntu_24_04" }
        assertFalse("Ubuntu 24.04 must not keep 404 24.04.2 URL", ubuntu24.fallbackUrlsArm64.any { it.contains("24.04.2") })

        assertTrue(VmAssetId.KALI_LINUX_ARM64_ISO.defaultUrl.contains("2026.4"))
        assertTrue(VmAssetId.KALI_LIVE_X64_ISO.defaultUrl.contains("2026.4"))
        assertTrue(VmAssetId.FREEBSD_14_X64_ISO.defaultUrl.contains("15.2"))
        assertTrue(VmAssetId.FREEBSD_14_ARM64_QCOW2.defaultUrl.contains("15.2-RELEASE"))
        assertTrue(VmAssetId.KOLIBRIOS_INSTANT_GUI_ISO.defaultUrl.contains("/en_US/latest-iso.7z"))
        assertTrue(VmSoftwarePackageId.FILEZILLA_CLIENT_WIN64.fallbackUrl.orEmpty().contains("filezilla-project.org"))
        assertTrue(VmSoftwarePackageId.HWINFO_PORTABLE_ZIP.fallbackUrl.orEmpty().contains("hwinfo.com"))
    }

    @Test
    fun testVirglHermeticRuntimeLibExcludesNativeDirAndLibjxl() {
        val workDir = Files.createTempDirectory("snapvm_virgl_hermetic_").toFile()
        try {
            val cacheDir = File(workDir, "cache").apply { mkdirs() }
            val filesDir = File(workDir, "files").apply { mkdirs() }
            val nativeDir = File(workDir, "app_lib/arm64").apply { mkdirs() }
            val elf = ByteArray(64).apply {
                this[0] = 0x7F; this[1] = 'E'.code.toByte(); this[2] = 'L'.code.toByte(); this[3] = 'F'.code.toByte()
                this[18] = 183.toByte(); this[19] = 0
            }
            // Seed VirGL/ANGLE closure + forbidden shadowing libs (libjxl*, libvulkan_loader_generic.so, stray lib)
            listOf(
                "libvirgl_test_server_android.so",
                "libvirglrenderer.so",
                "libepoxy.so",
                "libEGL_angle.so",
                "libGLESv1_CM_angle.so",
                "libGLESv2_angle.so",
                "libGLESv2_angle_vulkan.so",
                "libfeature_support_angle.so",
                "libjxl.so",
                "libjxl_cms.so",
                "libjxl_threads.so",
                "libvulkan_loader_generic.so",
                "libunrelated_ffmpeg.so"
            ).forEach { File(nativeDir, it).writeBytes(elf) }

            // Pre-seed stale forbidden symlinks inside virgl_runtime_lib to confirm purge
            val staleRuntimeDir = File(cacheDir, "virgl_runtime_lib").apply { mkdirs() }
            File(staleRuntimeDir, "libjxl.so").writeBytes(elf)
            File(staleRuntimeDir, "libvulkan_loader_generic.so").writeBytes(elf)
            File(staleRuntimeDir, "libunrelated_ffmpeg.so").writeBytes(elf)

            val runtimeDir = SnapVirgl3dSidecar.ensureVirglRuntimeLibDir(cacheDir, nativeDir.absolutePath)
            assertTrue("virgl_runtime_lib must be created", runtimeDir != null && runtimeDir.isDirectory)
            val entries = runtimeDir!!.list().orEmpty().toSet()
            assertTrue("libvirgl_test_server_android.so missing", "libvirgl_test_server_android.so" in entries)
            assertTrue("libvirglrenderer.so missing", "libvirglrenderer.so" in entries)
            assertTrue("libepoxy.so missing", "libepoxy.so" in entries)
            assertTrue("libEGL_angle.so missing", "libEGL_angle.so" in entries)
            assertTrue("libGLESv2_angle.so missing", "libGLESv2_angle.so" in entries)
            assertTrue("libGLESv2_angle_vulkan.so missing", "libGLESv2_angle_vulkan.so" in entries)
            assertFalse("virgl_runtime_lib must NOT contain any libjxl*", entries.any { it.startsWith("libjxl") })
            assertFalse("virgl_runtime_lib must NOT contain libvulkan_loader_generic.so", "libvulkan_loader_generic.so" in entries)
            assertFalse("virgl_runtime_lib must NOT contain unrelated libs", "libunrelated_ffmpeg.so" in entries)

            val (vkDir, glDir) = SnapVirgl3dSidecar.ensureAngleVariantSysrootDirs(filesDir, nativeDir.absolutePath)
            for (mode in listOf("angle-vulkan", "angle-gl", "egl-gles")) {
                val ldPath = SnapVirgl3dSidecar.buildLdLibraryPathForMode(
                    modeLabel = mode,
                    nativeLibraryDir = nativeDir.absolutePath,
                    aliasDir = File(filesDir, "bionic_arm64_sysroot/usr/lib"),
                    angleVulkanDir = vkDir,
                    angleGlDir = glDir,
                    virglRuntimeLibDir = runtimeDir
                )
                val segments = ldPath.split(':').filter { it.isNotBlank() }
                assertFalse("Mode $mode must NOT include raw nativeLibraryDir: $ldPath", segments.any { it == nativeDir.absolutePath })
                assertTrue("Mode $mode must include virgl_runtime_lib: $ldPath", segments.any { it == runtimeDir.absolutePath })
                assertFalse("Mode $mode must NOT expose any libjxl* file", segments.any { seg ->
                    File(seg).list().orEmpty().any { it.startsWith("libjxl") }
                })
            }
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun testGuestGlxinfoBadMatchDoesNotFallbackToLlvmPipe() {
        val cfg = SnapLinuxContainerConfigStore.createSmartDefaults("debian_13", "Debian 13", "debian_13")
        val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            config = cfg,
            useNativeXorgVnc = true,
            isAdrenoGpu = true,
            isMaliGpu = false
        )
        assertTrue("Script must detect X_GetImage BadMatch explicitly", script.contains("BadMatch|X_GetImage|Major opcode"))
        assertTrue("Script must retry glxinfo once with MESA_GL_VERSION_OVERRIDE=4.1COMPAT", script.contains("MESA_GL_VERSION_OVERRIDE=\"4.1COMPAT\" glxinfo -B"))
        assertTrue("Script must probe surfaceless eglinfo fallback", script.contains("EGL_PLATFORM=surfaceless eglinfo -B"))
        assertTrue("Script must keep virpipe when VirGL socket is live despite BadMatch", script.contains("Ignoring transient X_GetImage BadMatch"))

        // Execute the exact preflight shell block with fake glxinfo emitting X_GetImage BadMatch and fake eglinfo returning virgl
        val startMarker = "_SNAP_REND=\"\""
        val endMarker = "echo \"[SNAPVM-GPU-GUEST] kgsl_r="
        val startIdx = script.indexOf(startMarker)
        val endIdx = script.indexOf(endMarker)
        assertTrue("Preflight block markers must exist", startIdx in 0 until endIdx)
        val preflightSnippet = script.substring(startIdx, endIdx + script.substring(endIdx).indexOf('\n'))

        val workDir = Files.createTempDirectory("snapvm_badmatch_sh_").toFile()
        try {
            val fakeBin = File(workDir, "bin").apply { mkdirs() }
            val fakeGlx = File(fakeBin, "glxinfo").apply {
                writeText(
                    """
                    #!/bin/sh
                    echo "X Error of failed request:  BadMatch (invalid parameter attributes)" >&2
                    echo "  Major opcode of failed request:  73 (X_GetImage)" >&2
                    exit 1
                    """.trimIndent() + "\n"
                )
                setExecutable(true)
            }
            val fakeEgl = File(fakeBin, "eglinfo").apply {
                writeText(
                    """
                    #!/bin/sh
                    echo "OpenGL ES profile renderer string: virgl (Adreno (TM) 830)"
                    exit 0
                    """.trimIndent() + "\n"
                )
                setExecutable(true)
            }
            assertTrue(fakeGlx.canExecute() && fakeEgl.canExecute())
            // Substitute /tmp/.virgl_test and /tmp/snapvm-* with temp paths for isolated execution
            val testSock = File(workDir, "virgl.sock")
            val pyCreateSock = ProcessBuilder(
                "python3", "-c",
                "import socket; s=socket.socket(socket.AF_UNIX); s.bind('${testSock.absolutePath}'); import time; time.sleep(2)"
            ).start()
            try {
                repeat(20) { if (!testSock.exists()) Thread.sleep(50) }
                val statusFile = File(workDir, "gpu-status")
                val errFile = File(workDir, "glxinfo-err.log")
                val srvLog = File(workDir, "virgl-server.log").apply { writeText("=== VirGL READY ===\n") }
                val adapted = preflightSnippet
                    .replace("/tmp/.virgl_test", testSock.absolutePath)
                    .replace("/tmp/snapvm-gpu-status", statusFile.absolutePath)
                    .replace("/tmp/snapvm-glxinfo-err.log", errFile.absolutePath)
                    .replace("/tmp/snapvm-virgl-server.log", srvLog.absolutePath)
                val fullShell = "export PATH=\"${fakeBin.absolutePath}:\$PATH\"\nexport GALLIUM_DRIVER=\"virpipe\"\nexport MESA_LOADER_DRIVER_OVERRIDE=\"virpipe\"\n$adapted\necho \"FINAL_DRIVER=\$GALLIUM_DRIVER\"\n"
                val proc = ProcessBuilder("sh", "-c", fullShell).redirectErrorStream(true).start()
                val out = proc.inputStream.bufferedReader().readText()
                proc.waitFor()
                assertTrue("Expected GALLIUM_DRIVER=virpipe to stay active, got:\n$out", out.contains("FINAL_DRIVER=virpipe"))
                assertTrue("Expected real virgl renderer string in output, got:\n$out", out.contains("virgl (Adreno (TM) 830)"))
                assertFalse("Must NOT revert to llvmpipe on X_GetImage BadMatch, got:\n$out", out.contains("reverting cleanly to llvmpipe"))
                assertEquals("virgl (Adreno (TM) 830)", statusFile.readText().trim())
            } finally {
                pyCreateSock.destroyForcibly()
            }
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun testWineLaunchSpecPrunesRejectedAndAbsentNvapiOverrides() {
        fun buildMinimalPe(machine: Int, optMagic: Int): ByteArray {
            val buf = ByteArray(128)
            val bb = java.nio.ByteBuffer.wrap(buf).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            buf[0] = 'M'.code.toByte()
            buf[1] = 'Z'.code.toByte()
            bb.putInt(0x3C, 0x40) // e_lfanew = 64
            buf[0x40] = 'P'.code.toByte()
            buf[0x41] = 'E'.code.toByte()
            bb.putShort(0x44, machine.toShort())
            bb.putShort(0x58, optMagic.toShort())
            return buf
        }

        val workDir = Files.createTempDirectory("snapvm_nvapi_prune_").toFile()
        try {
            val prefixDir = File(workDir, "wine_prefix_1").apply { mkdirs() }
            val sys32 = File(prefixDir, "drive_c/windows/system32").apply { mkdirs() }
            val wineRoot = File(workDir, "wine_rootfs/bionic_proton_11_x86_64").apply { mkdirs() }

            // 1. Absent nvapi64/nvofapi64 -> pruned cleanly from buildWineProcessEnv WINEDLLOVERRIDES
            val absentEnv = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mapOf("WINEDLLOVERRIDES" to "dxgi=n,b;nvapi64=n,b;nvofapi64=n,b;msi,nvapi,nvapi64=b;d3d11=n,b"),
                filesDir = workDir,
                wineRootfs = wineRoot,
                nativeLibraryDir = "",
                prefixDir = prefixDir
            )
            val absentOverrides = absentEnv["WINEDLLOVERRIDES"].orEmpty()
            assertFalse("Absent nvapi64=n,b must be omitted: $absentOverrides", absentOverrides.contains("nvapi64="))
            assertFalse("Absent nvofapi64=n,b must be omitted: $absentOverrides", absentOverrides.contains("nvofapi64="))
            assertFalse("Absent nvapi must be stripped from comma group: $absentOverrides", absentOverrides.contains("nvapi"))
            assertTrue("Unrelated dxgi=n,b must remain: $absentOverrides", absentOverrides.contains("dxgi=n,b"))
            assertTrue("Non-nvapi sibling msi=b must remain: $absentOverrides", absentOverrides.contains("msi=b"))

            // 2. Pure ARM64 (0xAA64) nvapi64.dll rejected on both x86_64 and ARM64EC
            File(sys32, "nvapi64.dll").writeBytes(buildMinimalPe(machine = 0xAA64, optMagic = 0x20B))
            File(sys32, "nvofapi64.dll").writeBytes(buildMinimalPe(machine = 0xAA64, optMagic = 0x20B))
            val arm64Rejected = WineLaunchSpecBuilder.buildWineDllOverrides(
                existingOverrides = "dxgi=n,b;nvapi64=n,b;nvofapi64=n,b",
                isWinebootInit = false,
                hasLibGl = true,
                prefixDir = prefixDir,
                wineRootfs = wineRoot,
                isArm64EcRuntime = true
            )
            assertFalse("Pure ARM64 nvapi64 must be pruned: $arm64Rejected", arm64Rejected.contains("nvapi64="))
            assertFalse("Pure ARM64 nvofapi64 must be pruned: $arm64Rejected", arm64Rejected.contains("nvofapi64="))

            // 3. Explicit disabled override (nvapi64=d) is preserved
            val explicitDisabled = WineLaunchSpecBuilder.pruneRejectedNvapiOverrides(
                rawOverrides = "dxgi=n,b;nvapi64=d;nvofapi64=n,b",
                validNvapiKeys = emptySet()
            )
            assertTrue("Explicit nvapi64=d must be preserved: $explicitDisabled", explicitDisabled.contains("nvapi64=d"))
            assertFalse("Active nvofapi64=n,b must be pruned: $explicitDisabled", explicitDisabled.contains("nvofapi64="))

            // 4. Valid x86_64 PE32+ (0x8664 / 0x20B) keeps nvapi64=n,b; ARM64EC (0xA641 / 0x20B) kept only on ARM64EC
            File(sys32, "nvapi64.dll").writeBytes(buildMinimalPe(machine = 0x8664, optMagic = 0x20B))
            File(sys32, "nvofapi64.dll").writeBytes(buildMinimalPe(machine = 0xA641, optMagic = 0x20B))
            val x64Overrides = WineLaunchSpecBuilder.buildWineDllOverrides(
                existingOverrides = "nvapi64=n,b;nvofapi64=n,b;dxgi=n,b",
                isWinebootInit = false,
                hasLibGl = true,
                prefixDir = prefixDir,
                wineRootfs = wineRoot,
                isArm64EcRuntime = false
            )
            assertTrue("Valid x64 nvapi64 must be kept: $x64Overrides", x64Overrides.contains("nvapi64=n,b"))
            assertFalse("ARM64EC nvofapi64 must be pruned on non-ARM64EC runtime: $x64Overrides", x64Overrides.contains("nvofapi64="))

            val arm64EcOverrides = WineLaunchSpecBuilder.buildWineDllOverrides(
                existingOverrides = "nvapi64=n,b;nvofapi64=n,b;dxgi=n,b",
                isWinebootInit = false,
                hasLibGl = true,
                prefixDir = prefixDir,
                wineRootfs = wineRoot,
                isArm64EcRuntime = true
            )
            assertTrue("Valid x64 nvapi64 must be kept on ARM64EC: $arm64EcOverrides", arm64EcOverrides.contains("nvapi64=n,b"))
            assertTrue("Valid ARM64EC nvofapi64 must be kept on ARM64EC: $arm64EcOverrides", arm64EcOverrides.contains("nvofapi64=n,b"))
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun testWineSysrootNativeDepsAndElectronWinedbg731Guard() {
        val workDir = Files.createTempDirectory("snapvm_wine_sysroot_electron_").toFile()
        try {
            val nativeDir = File(workDir, "native_arm64").apply { mkdirs() }
            val sysLibDir = File(workDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
            val prefixDir = File(workDir, "prefix_1").apply { mkdirs() }

            // 1. Seed native libs matching real bundled jniLibs layout
            val expectedSources = listOf(
                "libandroid-glob.so",
                "libandroid-support.so",
                "libandroid-shmem.so",
                "libz_termux.so",
                "libz_1.so",
                "libpng16.so"
            )
            expectedSources.forEach { name ->
                File(nativeDir, name).writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2))
            }

            val linked = WineLaunchSpecBuilder.ensureSysrootNativeDeps(workDir, nativeDir.absolutePath)
            val expectedLinks = listOf(
                "libandroid-glob.so",
                "libandroid-support.so",
                "libandroid-shmem.so",
                "libandroid-sysvshm.so",
                "libz.so.1",
                "libz_1.so",
                "libpng16.so",
                "libpng16.so.16"
            )
            expectedLinks.forEach { linkName ->
                assertTrue("Expected sysroot dep $linkName to be wired: $linked", linked.contains(linkName))
                val file = File(sysLibDir, linkName)
                assertTrue("Expected sysroot dep $linkName to exist on disk", file.exists() && file.length() > 0L)
            }
            val hostLdPath = WineLaunchSpecBuilder.buildHostLdLibraryPath(
                filesDir = workDir,
                nativeLibraryDir = nativeDir.absolutePath,
                isSwLlvmPipe = false
            )
            assertTrue("Host LD_LIBRARY_PATH must include bionic_arm64_sysroot/usr/lib: $hostLdPath", hostLdPath.contains(sysLibDir.absolutePath))
            assertFalse("Host LD_LIBRARY_PATH must exclude /system/lib64: $hostLdPath", hostLdPath.contains("/system/lib64"))
            assertFalse("Host LD_LIBRARY_PATH must exclude /vendor/lib64: $hostLdPath", hostLdPath.contains("/vendor/lib64"))

            // 2. Fallback: when libkrb5.so.3 exists without libandroid-glob.so, Box64 emulates libkrb5
            File(sysLibDir, "libandroid-glob.so").delete()
            File(sysLibDir, "libkrb5.so.3").writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2))
            val fallbackEnv = mutableMapOf<String, String>()
            val guardApplied = WineLaunchSpecBuilder.applyMissingGlobKrb5Guard(fallbackEnv, workDir)
            assertTrue("Expected missing-glob krb5 guard to activate", guardApplied)
            val emulated = fallbackEnv["BOX64_EMULATED_LIBS"].orEmpty()
            assertTrue("BOX64_EMULATED_LIBS must include libkrb5.so.3: $emulated", emulated.contains("libkrb5.so.3"))
            assertTrue("BOX64_EMULATED_LIBS must include libkrb5.so: $emulated", emulated.contains("libkrb5.so"))

            // 3. FreeTube / Electron VA Guard profile
            val shim = WineAppCompatShims.applyShims(
                exeName = "FreeTube.exe",
                prefixDir = prefixDir,
                existingArgs = emptyList()
            )
            assertEquals("Electron / Chromium App (VA Guard)", shim.profileName)
            assertEquals("1", shim.extraEnv["BOX64_MMAP32"])
            assertEquals("0", shim.extraEnv["BOX64_DYNACACHE"])
            assertEquals("1", shim.extraEnv["SNAPVM_ELECTRON_VA_GUARD"])
            assertTrue("Expected V8 heap cap flag: ${shim.extraArgs}", shim.extraArgs.contains("--js-flags=--max-old-space-size=512"))
            assertTrue("Expected GPU sandbox disable flag: ${shim.extraArgs}", shim.extraArgs.contains("--disable-gpu-sandbox"))

            // 4. Diagnostic classification for anon mmap OOM & winedbg --auto exit code 731
            val mmapDiag = WineContainerProcessManager.classifyWineDiagnosticLine(
                "0124:err:virtual:try_map_free_area anon mmap error Out of memory"
            )
            assertEquals("electron_mmap", mmapDiag.diagAlert?.first)

            val winedbgDiag = WineContainerProcessManager.classifyWineDiagnosticLine(
                "0124:err:seh:start_debugger Couldn't start debugger L\"winedbg --auto 288 260\" (731)"
            )
            assertEquals("winedbg_731", winedbgDiag.diagAlert?.first)
            assertTrue(
                "Expected winedbg 731 hint to mention Electron/VA limit: ${winedbgDiag.diagAlert?.second}",
                winedbgDiag.diagAlert?.second.orEmpty().contains("731")
            )

            // 5. Log store diagnoses both ELECTRON_VA_OOM and WINEDBG_731
            val diagnoses = SnapLinuxContainerLogStore.diagnoseErrors(
                listOf(
                    "0124:err:virtual:try_map_free_area anon mmap error Out of memory",
                    "0124:err:seh:start_debugger Couldn't start debugger L\"winedbg --auto 288 260\" (731)"
                )
            )
            val codes = diagnoses.map { it.code }.toSet()
            assertTrue("Expected ELECTRON_VA_OOM diagnosis: $codes", codes.contains("ELECTRON_VA_OOM"))
            assertTrue("Expected WINEDBG_731 diagnosis: $codes", codes.contains("WINEDBG_731"))

            // 6. ARM64EC Proton 11 LD_LIBRARY_PATH hygiene + unmapped window diagnostic + netprofm hygiene
            val proton11Root = File(workDir, "wine_rootfs/bionic_proton_11_arm64ec").apply { mkdirs() }
            File(proton11Root, "lib/wine/aarch64-unix").apply { mkdirs() }
            val arm64Env = WineLaunchSpecBuilder.buildWineProcessEnv(
                baseEnv = mapOf("LD_LIBRARY_PATH" to "/system/lib64:/vendor/lib64:${nativeDir.absolutePath}"),
                filesDir = workDir,
                wineRootfs = proton11Root,
                nativeLibraryDir = nativeDir.absolutePath,
                prefixDir = prefixDir
            )
            val arm64Ld = arm64Env["LD_LIBRARY_PATH"].orEmpty().split(':')
            assertFalse("ARM64EC LD_LIBRARY_PATH must omit /system/lib64: $arm64Ld", arm64Ld.contains("/system/lib64"))
            assertFalse("ARM64EC LD_LIBRARY_PATH must omit /vendor/lib64: $arm64Ld", arm64Ld.contains("/vendor/lib64"))

            val unmappedDiag = WineContainerProcessManager.buildUnmappedWindowDiagnostic(
                elapsedSec = 10,
                clientId = 1,
                isArm64Ec = true,
                runtimeName = "bionic_proton_11_arm64ec",
                shmBlits = 0L,
                putImageCount = 0L,
                ldPreload = "${sysLibDir.absolutePath}/libandroid-sysvshm.so",
                hasSysvShmOnDisk = true
            )
            assertTrue("Expected preloaded_but_0_blits status: $unmappedDiag", unmappedDiag.contains("shm=preloaded_but_0_blits"))
            assertTrue("Expected winefile.exe fallback hint: $unmappedDiag", unmappedDiag.contains("winefile.exe"))
            assertTrue("Expected libandroid-shmem.so guidance: $unmappedDiag", unmappedDiag.contains("libandroid-shmem.so"))
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun testRuntimeCatalogDeduplicatesInFlightAndAlreadyActiveDownloads() {
        val url = "https://github.com/GameNative/proton-wine/releases/latest/download/proton-wine-11.0-3-arm64ec.wcp.xz"
        val fileName = "proton-wine-11.0-3-arm64ec.wcp.xz"

        // 1. In-flight DOWNLOADING -> SKIP_IN_FLIGHT
        assertEquals(
            VmAssetDownloadManager.Companion.RuntimeDownloadGuardDecision.SKIP_IN_FLIGHT,
            VmAssetDownloadManager.evaluateRuntimeDownloadGuard(
                currentPhase = AssetDownloadPhase.DOWNLOADING,
                currentDownloadUrl = url,
                requestedDownloadUrl = url,
                isJobActive = true,
                isSlotExtracting = false,
                requestedFileName = fileName,
                archiveExistsOnDisk = false,
                rootfsAlreadyReady = false,
                installedVersionLabel = null,
                requestedVersionLabel = "Proton 11.0-3 ARM64EC"
            )
        )

        // 2. In-flight VERIFYING_SHA256 / extracting -> SKIP_IN_FLIGHT (prevents cancelling extraction)
        assertEquals(
            VmAssetDownloadManager.Companion.RuntimeDownloadGuardDecision.SKIP_IN_FLIGHT,
            VmAssetDownloadManager.evaluateRuntimeDownloadGuard(
                currentPhase = AssetDownloadPhase.VERIFYING_SHA256,
                currentDownloadUrl = "https://mirror.example.com/$fileName",
                requestedDownloadUrl = url,
                isJobActive = false,
                isSlotExtracting = true,
                requestedFileName = fileName,
                archiveExistsOnDisk = true,
                rootfsAlreadyReady = false,
                installedVersionLabel = null,
                requestedVersionLabel = "Proton 11.0-3 ARM64EC"
            )
        )

        // 3. Already VERIFIED_READY with archive + rootfs + version -> SKIP_ALREADY_ACTIVATED
        assertEquals(
            VmAssetDownloadManager.Companion.RuntimeDownloadGuardDecision.SKIP_ALREADY_ACTIVATED,
            VmAssetDownloadManager.evaluateRuntimeDownloadGuard(
                currentPhase = AssetDownloadPhase.VERIFIED_READY,
                currentDownloadUrl = url,
                requestedDownloadUrl = url,
                isJobActive = false,
                isSlotExtracting = false,
                requestedFileName = fileName,
                archiveExistsOnDisk = true,
                rootfsAlreadyReady = true,
                installedVersionLabel = "Proton 11.0-3 ARM64EC",
                requestedVersionLabel = "Proton 11.0-3 ARM64EC"
            )
        )

        // 4. Explicit forceRedownload or missing rootfs -> PROCEED
        assertEquals(
            VmAssetDownloadManager.Companion.RuntimeDownloadGuardDecision.PROCEED,
            VmAssetDownloadManager.evaluateRuntimeDownloadGuard(
                currentPhase = AssetDownloadPhase.VERIFIED_READY,
                currentDownloadUrl = url,
                requestedDownloadUrl = url,
                isJobActive = false,
                isSlotExtracting = false,
                requestedFileName = fileName,
                archiveExistsOnDisk = true,
                rootfsAlreadyReady = true,
                installedVersionLabel = "Proton 11.0-3 ARM64EC",
                requestedVersionLabel = "Proton 11.0-3 ARM64EC",
                forceRedownload = true
            )
        )
        assertEquals(
            VmAssetDownloadManager.Companion.RuntimeDownloadGuardDecision.PROCEED,
            VmAssetDownloadManager.evaluateRuntimeDownloadGuard(
                currentPhase = AssetDownloadPhase.VERIFIED_READY,
                currentDownloadUrl = url,
                requestedDownloadUrl = url,
                isJobActive = false,
                isSlotExtracting = false,
                requestedFileName = fileName,
                archiveExistsOnDisk = true,
                rootfsAlreadyReady = false,
                installedVersionLabel = "Proton 11.0-3 ARM64EC",
                requestedVersionLabel = "Proton 11.0-3 ARM64EC"
            )
        )
    }

    @Test
    fun testVirglStaleGlError1282RateLimitedAndDemotedToWarn() {
        val raw = "vrend_renderer_fill_caps: Entering with stale GL error: 1282"
        assertTrue(SnapVirgl3dSidecar.isBenignStaleGlErrorLine(raw))
        assertFalse(SnapVirgl3dSidecar.isVirglFatalErrorLine(raw))

        val first = SnapVirgl3dSidecar.formatVirglStreamLogLine("linux_deb13", "egl-gles", true, raw, staleGlCount = 1)
        assertNotNull(first)
        assertTrue(first!!.contains("WARN"))
        assertTrue(first.contains(raw))
        for (i in 2..24) {
            assertNull(
                "Repeated stale GL error #$i must be suppressed to avoid flooding logs",
                SnapVirgl3dSidecar.formatVirglStreamLogLine("linux_deb13", "egl-gles", true, raw, staleGlCount = i)
            )
        }
        val summary = SnapVirgl3dSidecar.formatVirglStreamLogLine("linux_deb13", "egl-gles", true, raw, staleGlCount = 25)
        assertNotNull(summary)
        assertTrue(summary!!.contains("suppressed 24"))

        // Non-stale line stays intact
        val normal = SnapVirgl3dSidecar.formatVirglStreamLogLine("linux_deb13", "egl-gles", true, "GLSL feature level 430", staleGlCount = 0)
        assertEquals("[VIRGL-3D:linux_deb13:egl-gles] stderr: GLSL feature level 430", normal)

        // LogStore classifies stale GL error 1282 as WARN, never ERROR
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.WARN,
            SnapLinuxContainerLogStore.detectSeverity(raw)
        )
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.WARN,
            SnapLinuxContainerLogStore.detectSeverity(first)
        )
    }

    @Test
    fun testGuardedBadMatchDemotedToWarnAndDriTelemetryReconciled() {
        val guardedNotice = "[SNAPVM-GPU-GUEST] WARN: Ignoring transient X_GetImage BadMatch from glxinfo while VirGL socket is live — keeping GALLIUM_DRIVER=virpipe (REND='virgl (Adreno (TM) 830)' EGL_REND='virgl (Adreno (TM) 830)')"
        val guardedSummary = "[SNAPVM-GPU-GUEST] kgsl_r=no dri=none(host=/dev/dri/renderD128) host_dri=/dev/dri/renderD128 virgl_s=yes VTEST_SOCK=/tmp/.virgl_test GALLIUM_DRIVER=virpipe MESA_OVERRIDE=virpipe GLX_ERR='transient_X_GetImage_BadMatch(guarded)' badmatch_guarded=1"
        val legacyRawSummary = "[SNAPVM-GPU-GUEST] kgsl_r=no dri=none virgl_s=yes VTEST_SOCK=/tmp/.virgl_test GALLIUM_DRIVER=virpipe GLX_ERR='X Error of failed request: BadMatch Major opcode of failed request: 73 (X_GetImage)'"
        val realDisconnect = "[SNAPVM-GPU-GUEST] VirGL vtest client disconnected (virpipe/resource_create_front) — reverting cleanly to llvmpipe (glx_err='VTEST_CLIENT_ERROR')"

        assertEquals(SnapLinuxContainerLogStore.LogSeverity.WARN, SnapLinuxContainerLogStore.detectSeverity(guardedNotice))
        assertEquals(SnapLinuxContainerLogStore.LogSeverity.WARN, SnapLinuxContainerLogStore.detectSeverity(guardedSummary))
        assertEquals(SnapLinuxContainerLogStore.LogSeverity.WARN, SnapLinuxContainerLogStore.detectSeverity(legacyRawSummary))
        assertEquals(SnapLinuxContainerLogStore.LogSeverity.ERROR, SnapLinuxContainerLogStore.detectSeverity(realDisconnect))

        val cfg = SnapLinuxContainerConfigStore.createSmartDefaults("debian_13", "Debian 13", "debian_13")
        val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            config = cfg,
            useNativeXorgVnc = true,
            isAdrenoGpu = true,
            isMaliGpu = false
        )
        assertTrue(script.contains("/dev/dri/renderD128"))
        assertTrue(script.contains("SNAPVM_HOST_DRI_NODES"))
        assertTrue(script.contains("host_dri="))
        assertTrue(script.contains("badmatch_guarded="))
        assertTrue(script.contains("transient_X_GetImage_BadMatch(guarded)"))
        assertTrue(script.contains("WARN: Ignoring transient X_GetImage BadMatch"))
    }

    @Test
    fun testAdreno8xxPrefersFreedrenoTurnipOverVirtioIcdWhenVirglActive() {
        val workDir = Files.createTempDirectory("snapvm_adreno8xx_icd_").toFile()
        try {
            val rootfs = File(workDir, "debian_13").apply { mkdirs() }
            val icdDir = File(rootfs, "usr/share/vulkan/icd.d").apply { mkdirs() }
            val libDir = File(rootfs, "usr/lib/aarch64-linux-gnu").apply { mkdirs() }
            val fakeElf = ByteArray(64).apply {
                this[0] = 0x7F; this[1] = 'E'.code.toByte(); this[2] = 'L'.code.toByte(); this[3] = 'F'.code.toByte()
                this[4] = 2; this[5] = 1; this[6] = 1; this[16] = 3; this[18] = (183 and 0xFF).toByte()
            }
            val fakeProot = File(workDir, "proot").apply { writeBytes(fakeElf); setExecutable(true) }
            File(rootfs, "tmp").mkdirs()
            File(rootfs, "tmp/.virgl_test").writeText("")

            File(libDir, "libvulkan_freedreno.so").writeBytes(fakeElf)
            File(libDir, "libvulkan_virtio.so").writeBytes(fakeElf)
            File(libDir, "libvulkan_lvp.so").writeBytes(fakeElf)
            val freedrenoJson = File(icdDir, "freedreno_icd.json").apply {
                writeText("""{"ICD":{"library_path":"libvulkan_freedreno.so"}}""")
            }
            File(icdDir, "virtio_icd.json").writeText("""{"ICD":{"library_path":"libvulkan_virtio.so"}}""")
            File(icdDir, "lvp_icd.json").writeText("""{"ICD":{"library_path":"libvulkan_lvp.so"}}""")

            val cfgVirgl = SnapLinuxContainerConfigStore.createSmartDefaults("debian_13", "Debian 13", "debian_13")
                .copy(gpuBackend = SnapLinuxContainerConfigStore.LinuxGpuBackend.SYSTEM_VULKAN_VIRGL)
            val (adrenoVirglCmd, _) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = fakeProot,
                filesDir = workDir,
                cacheDir = workDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "-c", "true"),
                config = cfgVirgl,
                isAdrenoGpu = true,
                isMaliGpu = false
            )
            assertTrue("Adreno 8xx must prefer freedreno_icd.json over virtio_icd.json, got=$adrenoVirglCmd",
                adrenoVirglCmd.any { it == "VK_ICD_FILENAMES=/usr/share/vulkan/icd.d/freedreno_icd.json" })
            assertTrue(adrenoVirglCmd.any { it == "VK_DRIVER_FILES=/usr/share/vulkan/icd.d/freedreno_icd.json" })
            assertFalse(adrenoVirglCmd.any { it == "VK_ICD_FILENAMES=/usr/share/vulkan/icd.d/virtio_icd.json" })
            assertTrue(adrenoVirglCmd.any { it.startsWith("SNAPVM_HOST_DRI_NODES=") })

            // AUTO mode on Adreno with live VirGL socket also prefers freedreno_icd.json over virtio_icd.json
            val cfgAuto = cfgVirgl.copy(gpuBackend = SnapLinuxContainerConfigStore.LinuxGpuBackend.AUTO)
            val (adrenoAutoCmd, _) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = fakeProot,
                filesDir = workDir,
                cacheDir = workDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "-c", "true"),
                config = cfgAuto,
                isAdrenoGpu = true,
                isMaliGpu = false
            )
            assertTrue(adrenoAutoCmd.any { it == "VK_ICD_FILENAMES=/usr/share/vulkan/icd.d/freedreno_icd.json" })

            // When freedreno_icd.json is absent, virtio_icd.json remains a valid fallback on Adreno VirGL
            freedrenoJson.delete()
            val (fallbackCmd, _) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = fakeProot,
                filesDir = workDir,
                cacheDir = workDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh", "-c", "true"),
                config = cfgVirgl,
                isAdrenoGpu = true,
                isMaliGpu = false
            )
            assertTrue("virtio_icd.json must stay available as fallback when freedreno_icd.json is absent",
                fallbackCmd.any { it == "VK_ICD_FILENAMES=/usr/share/vulkan/icd.d/virtio_icd.json" })

            // Session script routes Adreno VirGL through adreno_virgl ICD order
            val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                config = cfgVirgl,
                useNativeXorgVnc = true,
                isAdrenoGpu = true,
                isMaliGpu = false
            )
            assertTrue(script.contains("_snap_pick_fallback_vk_icd adreno_virgl"))
            val adrenoOrderIdx = script.indexOf("if [ \"\$_mode\" = \"adreno_virgl\" ]")
            assertTrue(adrenoOrderIdx >= 0)
            val orderBlock = script.substring(adrenoOrderIdx, script.indexOf("elif [ \"\$_mode\" = \"virgl\" ]", adrenoOrderIdx))
            assertTrue(orderBlock.indexOf("freedreno_icd.json") < orderBlock.indexOf("virtio_icd.json"))
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun testSnapOsGpuDiagnosticsAndLauncherAlignment() {
        val workDir = Files.createTempDirectory("snapvm_snapos_gpu_diag_").toFile()
        try {
            val rootfs = File(workDir, "debian_13").apply { mkdirs() }
            com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(rootfs)
            com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine.refreshSnapOsLaunchersAndScripts(
                rootfs,
                apiPort = 17891,
                apiToken = "tok123"
            )

            val snapGpu = File(rootfs, "usr/local/bin/snap-gpu").readText()
            val snapGpuRun = File(rootfs, "usr/local/bin/snap-gpu-run").readText()
            val snapGpuCheck = File(rootfs, "usr/local/bin/snap-gpu-check").readText()

            // Syntax check all three POSIX shell helpers
            listOf(
                "snap-gpu" to snapGpu,
                "snap-gpu-run" to snapGpuRun,
                "snap-gpu-check" to snapGpuCheck
            ).forEach { (name, body) ->
                val proc = ProcessBuilder("sh", "-n")
                    .redirectErrorStream(true)
                    .start()
                proc.outputStream.bufferedWriter().use { it.write(body) }
                val err = proc.inputStream.bufferedReader().readText()
                assertEquals("$name failed sh -n: $err", 0, proc.waitFor())
            }

            // Guest DRI consistency + BadMatch / 1282 demotion + Turnip note
            assertTrue(snapGpu.contains("ABSENT (dri=none in guest)"))
            assertTrue(snapGpu.contains("Host DRM note:"))
            assertTrue(snapGpu.contains("prefer freedreno_icd.json over virtio_icd.json"))
            assertTrue(snapGpu.contains("transient X_GetImage BadMatch ignored while VirGL socket is live"))
            assertTrue(snapGpu.contains("vrend_renderer_fill_caps.*stale GL error"))

            assertTrue(snapGpuCheck.contains("ABSENT (dri=none in guest)"))
            assertTrue(snapGpuCheck.contains("Host DRM Note :"))
            assertTrue(snapGpuCheck.contains("prefer freedreno_icd.json over virtio_icd.json"))
            assertTrue(snapGpuCheck.contains("transient X_GetImage BadMatch ignored while VirGL socket is live"))
            assertTrue(snapGpuCheck.contains("vrend_renderer_fill_caps.*stale GL error"))

            // snap-gpu-run prefers Turnip freedreno_icd when KGSL is readable even when VirGL socket is live
            val virglIdx = snapGpuRun.indexOf("elif [ -S /tmp/.virgl_test ]; then")
            val llvmpipeIdx = snapGpuRun.indexOf("export GALLIUM_DRIVER=llvmpipe", virglIdx)
            assertTrue(virglIdx >= 0 && llvmpipeIdx > virglIdx)
            val virglBranch = snapGpuRun.substring(virglIdx, llvmpipeIdx)
            assertTrue(virglBranch.contains("if [ -n \"\$_ICD\" ] && [ -r /dev/kgsl-3d0 ]; then"))
            assertTrue(virglBranch.indexOf("\$_ICD") in 0 until virglBranch.indexOf("virtio_icd"))
        } finally {
            workDir.deleteRecursively()
        }
    }
}
