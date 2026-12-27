package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxGlobalSettingsStore
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapVirgl3dSidecar
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.VulkanLoaderManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
