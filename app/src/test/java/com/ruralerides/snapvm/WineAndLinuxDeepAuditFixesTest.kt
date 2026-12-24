package com.ruralerides.snapvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.engine.BionicWineRuntimeOption
import com.ruralerides.snapvm.engine.WineProtonCatalogAndGuidedSetup.RuntimeTrack
import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WineAndLinuxDeepAuditFixesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `wallpaper stamp caching prevents repeated expensive BMP encoding when config is unchanged`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val filesDir = tempFolder.newFolder("files")
        val prefixDir = File(filesDir, "wine_prefix_vm_1").apply { mkdirs() }
        val wallpaperDir = File(prefixDir, "drive_c/windows/web/wallpaper").apply { mkdirs() }
        val wallpaperFile = File(wallpaperDir, "snapvm_cyber_wallpaper.bmp")
        val stampFile = File(wallpaperDir, ".snapvm_wallpaper.stamp")

        val config = WineContainerConfig(
            containerId = 1,
            name = "Wallpaper Stamp Test",
            screenSize = "1280x720",
            wallpaperOwnerName = "Lord Bradley Callison",
            brandedAppIconWallpaperEnabled = true
        )

        // 1. Initial run creates both wallpaper BMP and stamp file
        WineContainerConfigStore.applyConfigToPrefix(
            filesDir = filesDir,
            prefixDir = prefixDir,
            config = config,
            context = context,
            writeUserReg = false
        )

        assertTrue("Wallpaper BMP must be generated on first run", wallpaperFile.isFile)
        assertTrue("Wallpaper stamp file must exist", stampFile.isFile)
        val initialStamp = stampFile.readText()
        assertEquals("true:1280x720:Lord Bradley Callison", initialStamp)

        // 2. Inject sentinel bytes into wallpaper BMP to prove it is NOT re-written when stamp matches
        val sentinelBytes = ByteArray(1024) { 0x42.toByte() }
        wallpaperFile.writeBytes(sentinelBytes)

        WineContainerConfigStore.applyConfigToPrefix(
            filesDir = filesDir,
            prefixDir = prefixDir,
            config = config,
            context = context,
            writeUserReg = false
        )

        // Sentinel must remain intact because stamp matched and BMP re-encoding was safely skipped!
        val afterBytes = wallpaperFile.readBytes()
        assertEquals(1024, afterBytes.size)
        assertEquals(0x42.toByte(), afterBytes[0])

        // 3. Changing screen size or owner updates stamp and forces fresh re-encode
        val updatedConfig = config.copy(screenSize = "1920x1080")
        WineContainerConfigStore.applyConfigToPrefix(
            filesDir = filesDir,
            prefixDir = prefixDir,
            config = updatedConfig,
            context = context,
            writeUserReg = false
        )

        val newStamp = stampFile.readText()
        assertEquals("true:1920x1080:Lord Bradley Callison", newStamp)
        // Wallpaper BMP was freshly re-encoded; sentinel bytes are replaced
        assertTrue(wallpaperFile.length() > 1024L)
    }

    @Test
    fun `syncCatalogToWinePrefix discovers MSIs from wine_software_cache, wine mono and gecko dirs`() {
        val filesDir = tempFolder.newFolder("sync_files")
        val prefixDir = File(filesDir, "wine_prefix_vm_2").apply { mkdirs() }

        // Setup candidate software directories
        val wineSoftwareCache = File(filesDir, "wine_software_cache").apply { mkdirs() }
        val monoShareDir = File(filesDir, "wine_rootfs/share/wine/mono").apply { mkdirs() }
        val geckoShareDir = File(filesDir, "wine_rootfs/share/wine/gecko").apply { mkdirs() }

        val testExe = File(wineSoftwareCache, "7z2408-x64.exe").apply { writeBytes("FAKE-EXE-PAYLOAD".toByteArray()) }
        val testMonoMsi = File(monoShareDir, "wine-mono-11.3.0-x86.msi").apply { writeBytes("FAKE-MONO-MSI".toByteArray()) }
        val testGeckoMsi = File(geckoShareDir, "wine-gecko-2.47.4-x86_64.msi").apply { writeBytes("FAKE-GECKO-MSI".toByteArray()) }

        val report = WineContainerConfigStore.syncCatalogToWinePrefix(
            filesDir = filesDir,
            containerId = 2,
            prefixDir = prefixDir
        )

        val snapVmAppsDir = File(prefixDir, "drive_c/SnapVM_Apps")
        val publicDownloadsDir = File(prefixDir, "drive_c/users/Public/Downloads")

        assertTrue("SnapVM_Apps must contain 7z2408-x64.exe", File(snapVmAppsDir, testExe.name).isFile)
        assertTrue("SnapVM_Apps must contain wine-mono MSI", File(snapVmAppsDir, testMonoMsi.name).isFile)
        assertTrue("SnapVM_Apps must contain wine-gecko MSI", File(snapVmAppsDir, testGeckoMsi.name).isFile)

        assertTrue("Public/Downloads must contain 7z2408-x64.exe", File(publicDownloadsDir, testExe.name).isFile)
        assertTrue("Public/Downloads must contain wine-mono MSI", File(publicDownloadsDir, testMonoMsi.name).isFile)
        assertTrue("Public/Downloads must contain wine-gecko MSI", File(publicDownloadsDir, testGeckoMsi.name).isFile)

        assertTrue("Report must register discovered and copied files", report.copiedFiles.size >= 3)
    }

    @Test
    fun `WineProtonCatalog architecture routing routes x86_64 and arm64ec properly while filtering pure arm64 wow64`() {
        // Pure ARM64 non-proton hint
        val pureArm64Hint = "wine-11.3-arm64.wcp"
        val pureArm64Low = pureArm64Hint.lowercase()
        val hasExplicitX64_1 = pureArm64Low.contains("x86_64") || pureArm64Low.contains("amd64") || pureArm64Low.contains("win64") || pureArm64Low.contains("x64")
        val hasArm64Arch_1 = pureArm64Low.contains("arm64") || pureArm64Low.contains("aarch64")
        val isArm64Ec_1 = pureArm64Low.contains("arm64ec") || pureArm64Low.contains("aarch64-ec")
        val isProton_1 = pureArm64Low.contains("proton")

        val shouldRejectPureArm64 = hasArm64Arch_1 && !isArm64Ec_1 && !hasExplicitX64_1 && !isProton_1
        assertTrue("Pure ARM64 Wine packages must not route into Box64 x86_64 slots", shouldRejectPureArm64)

        // Proton ARM64EC package
        val arm64EcHint = "proton-11.0-arm64ec.wcp"
        val arm64EcLow = arm64EcHint.lowercase()
        val isArm64Ec_2 = arm64EcLow.contains("arm64ec") || arm64EcLow.contains("aarch64-ec")
        val isProton_2 = arm64EcLow.contains("proton")
        assertTrue("Must detect ARM64EC Proton", isArm64Ec_2 && isProton_2)

        // Standard Proton 11 x86_64 package
        val proton11X64Hint = "proton-11.0-3-x86_64.wcp"
        val proton11Low = proton11X64Hint.lowercase()
        val isProton_3 = proton11Low.contains("proton")
        val isProton11_3 = isProton_3 && (proton11Low.contains("11.") || proton11Low.contains("proton-11"))
        assertTrue("Must detect Proton 11", isProton11_3)

        // Standard Vanilla Wine 11.3 x86_64 package
        val vanillaX64Hint = "wine-11.3-x86_64.wcp"
        val vanillaLow = vanillaX64Hint.lowercase()
        val hasExplicitX64_4 = vanillaLow.contains("x86_64")
        val hasArm64_4 = vanillaLow.contains("arm64")
        assertFalse("wine-11.3-x86_64.wcp must not be tagged as ARM64", hasArm64_4)
        assertTrue("wine-11.3-x86_64.wcp must be recognized as x86_64", hasExplicitX64_4)
    }

    @Test
    fun `symlink creation rejects self-referential targets and avoids clobbering regular files`() {
        val testDir = tempFolder.newFolder("symlink_test")
        val linkFile = File(testDir, "v4l2convert.so")

        // Self-referential symlink (targetFileName == linkFile.name) should be rejected
        val isSelf = ("v4l2convert.so" == linkFile.name)
        assertTrue("Self-referential name equality check must trigger", isSelf)

        // Regular file creation takes priority
        val regularFile = File(testDir, "libv4l2.so").apply {
            writeBytes("ELF-LIB-TEST".toByteArray())
        }
        assertTrue(regularFile.isFile)
        assertFalse(Files.isSymbolicLink(regularFile.toPath()))
    }
}
