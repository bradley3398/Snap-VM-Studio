package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.VmAssetId
import com.ruralerides.snapvm.engine.VmDriverPackageId
import com.ruralerides.snapvm.engine.VmSoftwarePackageId
import com.ruralerides.snapvm.engine.WineAppCompatShims
import com.ruralerides.snapvm.engine.WineBuiltinExeCatalog
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineDllCatalog
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineFixesAndDxToolkit
import com.ruralerides.snapvm.engine.WineSoftwareHubCatalog
import com.ruralerides.snapvm.ui.screens.EXTREME_PATCHES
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WineDxToolsAndCatalogTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun setupFakeWineEnv(): Triple<File, File, WineContainerConfig> {
        val filesDir = tempFolder.newFolder("files")
        val prefixDir = File(filesDir, "wine_prefix_vm_99").apply {
            mkdirs()
            File(this, "drive_c/windows/system32").mkdirs()
            File(this, "drive_c/windows/syswow64").mkdirs()
            File(this, "drive_c/windows/temp").mkdirs()
            File(this, "system.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n" + ";pad\n".repeat(12_000))
            File(this, "user.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n")
            File(this, "userdef.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n")
        }
        val config = WineContainerConfig(
            containerId = 99,
            name = "DX Test Container"
        )
        WineContainerConfigStore.save(filesDir, config)
        return Triple(filesDir, prefixDir, config)
    }

    private fun seedDummyDll(file: File, sizeBytes: Int = 4096) {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(sizeBytes) { 0x4D })
    }

    @Test
    fun `inspectDirectXEnvironment audits all 18 DLLs detects downloaded packs and parses dxdiag report`() {
        val (filesDir, prefixDir, config) = setupFakeWineEnv()

        // Seed downloaded native packs
        seedDummyDll(File(filesDir, "wine_dxvk_gplasync/x64/d3d11.dll"))
        seedDummyDll(File(filesDir, "wine_dxvk_gplasync/x32/d3d11.dll"))
        seedDummyDll(File(filesDir, "wine_vkd3d/x64/d3d12.dll"))
        seedDummyDll(File(filesDir, "wine_d8vk_ddraw/ddraw.dll"))
        seedDummyDll(File(prefixDir, "drive_c/windows/system32/d3d9.dll"), 8192)

        // Write a real-style dxdiag.exe /t report
        val reportFile = File(prefixDir, "drive_c/dxdiag_report.txt")
        reportFile.writeText(
            """
            ------------------
            System Information
            ------------------
                  Operating System: Windows 10 Pro 64-bit (10.0, Build 19045)
                         Processor: SnapVM Virtual x86_64 CPU (8 CPUs)
                            Memory: 8192MB RAM
                   DirectX Version: DirectX 12
            ---------------
            Display Devices
            ---------------
                         Card name: Turnip Adreno 740 (Vulkan 1.3)
                    Display Memory: 4096 MB
                       Driver Name: dxvk_d3d11.dll
            -------------
            Sound Devices
            -------------
                       Description: Wine PulseAudio / AAudio Output
            """.trimIndent()
        )

        val snapshot = WineFixesAndDxToolkit.inspectDirectXEnvironment(filesDir, prefixDir, config)
        assertEquals(18, snapshot.dllMatrix.size)
        assertTrue(snapshot.installedPacks.contains("DXVK-GPLAsync"))
        assertTrue(snapshot.installedPacks.contains("VKD3D-Proton DX12"))
        assertTrue(snapshot.installedPacks.contains("CNC-DDraw / D8VK"))

        val d3d9Entry = snapshot.dllMatrix.first { it.dllName == "d3d9.dll" }
        assertTrue(d3d9Entry.inSystem32)
        assertEquals(8L, d3d9Entry.system32SizeKb)

        val d3d11Entry = snapshot.dllMatrix.first { it.dllName == "d3d11.dll" }
        assertTrue(d3d11Entry.nativePackAvailable)
        assertEquals("DXVK-GPLAsync", d3d11Entry.nativePackSource)

        val parsed = snapshot.parsedDxDiagReport
        assertNotNull(parsed)
        assertEquals("DirectX 12", parsed!!.directXVersion)
        assertEquals("Windows 10 Pro 64-bit (10.0, Build 19045)", parsed.operatingSystem)
        assertEquals("Turnip Adreno 740 (Vulkan 1.3)", parsed.displayCardName)
        assertEquals("4096 MB", parsed.displayMemory)
        assertEquals("dxvk_d3d11.dll", parsed.displayDriver)
        assertEquals("Wine PulseAudio / AAudio Output", parsed.soundDevice)
    }

    @Test
    fun `applyDxRendererPreset updates config dxvk conf user reg and deploys native DLLs`() {
        val (filesDir, prefixDir, config) = setupFakeWineEnv()
        seedDummyDll(File(filesDir, "wine_dxvk_gplasync/x64/d3d11.dll"), 4096)
        seedDummyDll(File(filesDir, "wine_dxvk_gplasync/x32/d3d11.dll"), 4096)
        seedDummyDll(File(filesDir, "wine_dxvk_gplasync/x64/dxgi.dll"), 4096)

        val result = WineFixesAndDxToolkit.applyDxRendererPreset(
            filesDir = filesDir,
            prefixDir = prefixDir,
            config = config,
            preset = WineFixesAndDxToolkit.DxRendererPreset.DXVK_GPLASYNC_RECOMMENDED
        )

        assertTrue(result.success)
        assertEquals(WineDxWrapperOption.DXVK_GPLASYNC, result.updatedConfig?.dxWrapper)
        assertEquals("vulkan", result.updatedConfig?.d3dRendererBackend)
        assertEquals("native,builtin", result.updatedConfig?.customDllOverrides?.get("d3d11"))
        assertTrue(File(prefixDir, "drive_c/windows/system32/d3d11.dll").isFile)
        assertTrue(File(prefixDir, "drive_c/windows/syswow64/d3d11.dll").isFile)
        assertTrue(File(prefixDir, "drive_c/windows/system32/dxgi.dll").isFile)
        assertTrue(File(prefixDir, "dxvk.conf").isFile)

        // Switch to WineD3D OpenGL safe mode
        val safeResult = WineFixesAndDxToolkit.applyDxRendererPreset(
            filesDir = filesDir,
            prefixDir = prefixDir,
            config = result.updatedConfig!!,
            preset = WineFixesAndDxToolkit.DxRendererPreset.WINED3D_OPENGL_SAFE
        )
        assertTrue(safeResult.success)
        assertEquals(WineDxWrapperOption.WINED3D_OPENGL, safeResult.updatedConfig?.dxWrapper)
        assertEquals("gl", safeResult.updatedConfig?.d3dRendererBackend)
        assertEquals("builtin", safeResult.updatedConfig?.customDllOverrides?.get("d3d11"))
    }

    @Test
    fun `all 11 WineQuickFixId actions execute cleanly including registry backup and restore roundtrip`() {
        val (filesDir, prefixDir, initialConfig) = setupFakeWineEnv()
        seedDummyDll(File(filesDir, "wine_dxvk_gplasync/x64/d3d9.dll"), 4096)
        seedDummyDll(File(filesDir, "wine_faudio_openal/x64/openal32.dll"), 4096)

        var currentConfig = initialConfig
        val nonMaintenanceFixes = listOf(
            WineFixesAndDxToolkit.WineQuickFixId.DEPLOY_INSTALLED_DX_DLLS,
            WineFixesAndDxToolkit.WineQuickFixId.FIX_BLACK_SCREEN_DDRAW,
            WineFixesAndDxToolkit.WineQuickFixId.FIX_AUDIO_CRACKLING,
            WineFixesAndDxToolkit.WineQuickFixId.FIX_MISSING_FONTS_UI,
            WineFixesAndDxToolkit.WineQuickFixId.FIX_HTTPS_TLS_NETWORK,
            WineFixesAndDxToolkit.WineQuickFixId.FIX_MOUSE_CAPTURE_3D,
            WineFixesAndDxToolkit.WineQuickFixId.FIX_HIGH_RAM_LAA_VRAM,
            WineFixesAndDxToolkit.WineQuickFixId.FIX_DOTNET_COM_INSTALLERS,
            WineFixesAndDxToolkit.WineQuickFixId.CLEAN_SHADER_CACHES_OPTIMIZE_DXVK
        )

        nonMaintenanceFixes.forEach { fixId ->
            val res = WineFixesAndDxToolkit.applyWineFix(filesDir, prefixDir, currentConfig, fixId)
            assertTrue("Fix ${fixId.name} should succeed: ${res.summary}", res.success)
            res.updatedConfig?.let { currentConfig = it }
        }

        // Verify key side effects
        assertTrue(File(prefixDir, "drive_c/windows/system32/d3d9.dll").isFile)
        assertTrue(File(prefixDir, "drive_c/windows/system32/openal32.dll").isFile)
        val userRegText = File(prefixDir, "user.reg").readText()
        assertTrue(userRegText.contains("Direct3D"))
        assertTrue(userRegText.contains("FontSubstitutes"))
        assertTrue(userRegText.contains("SecureProtocols"))
        assertTrue(userRegText.contains("MouseWarpOverride"))
        assertTrue(currentConfig.videoMemorySizeMb >= 4096)

        // Backup -> mutate -> restore round-trip
        val sentinel = "WINE REGISTRY Version 2\n# SNAPVM_SENTINEL_BACKUP\n"
        File(prefixDir, "user.reg").writeText(sentinel)

        val backupRes = WineFixesAndDxToolkit.applyWineFix(
            filesDir,
            prefixDir,
            currentConfig,
            WineFixesAndDxToolkit.WineQuickFixId.BACKUP_REGISTRY_HIVES
        )
        assertTrue(backupRes.success)

        // Mutate hive
        File(prefixDir, "user.reg").writeText("CORRUPTED_BY_INSTALLER")

        val restoreRes = WineFixesAndDxToolkit.applyWineFix(
            filesDir,
            prefixDir,
            currentConfig,
            WineFixesAndDxToolkit.WineQuickFixId.RESTORE_LATEST_REGISTRY_BACKUP
        )
        assertTrue(restoreRes.success)
        assertEquals(sentinel, File(prefixDir, "user.reg").readText())
    }

    @Test
    fun `expanded software catalog native binary packs and built-in Wine tools meet integrity checks`() {
        // WineSoftwareHubCatalog
        val hubItems = WineSoftwareHubCatalog.items
        assertTrue("Expected at least 50 curated Wine apps, got ${hubItems.size}", hubItems.size >= 50)
        assertEquals(hubItems.size, hubItems.map { it.id }.toSet().size)
        val requiredLegacyIds = listOf(
            "k_meleon", "pale_moon", "firefox_esr", "supermium",
            "core_fonts", "wine_mono", "wine_gecko", "steam", "cpu_z"
        )
        requiredLegacyIds.forEach { reqId ->
            assertTrue("Missing required legacy catalog item: $reqId", hubItems.any { it.id == reqId })
        }
        hubItems.forEach { item ->
            assertTrue("URL must be HTTPS for ${item.id}", item.downloadUrl.startsWith("https://"))
        }

        // VmSoftwarePackageId new additions
        val newPackages = listOf(
            VmSoftwarePackageId.DXVK_GPLASYNC_DLL_PACK,
            VmSoftwarePackageId.DXVK_NVAPI_DLL_PACK,
            VmSoftwarePackageId.CNC_DDRAW_WIN_ZIP,
            VmSoftwarePackageId.GPU_CAPS_VIEWER_WIN,
            VmSoftwarePackageId.HWINFO_PORTABLE_ZIP,
            VmSoftwarePackageId.VCREDIST_2013_X64,
            VmSoftwarePackageId.VCREDIST_2013_X86,
            VmSoftwarePackageId.DOTNET_FRAMEWORK_48_OFFLINE,
            VmSoftwarePackageId.LIBREWOLF_WIN64,
            VmSoftwarePackageId.QBITTORRENT_WIN64,
            VmSoftwarePackageId.OBSIDIAN_WIN64,
            VmSoftwarePackageId.MPCHC_WIN64,
            VmSoftwarePackageId.HANDBRAKE_WIN64,
            VmSoftwarePackageId.LAZPAINT_PORTABLE_ZIP,
            VmSoftwarePackageId.DOUBLE_COMMANDER_PORTABLE_ZIP,
            VmSoftwarePackageId.CRYSTALDISKMARK_PORTABLE_ZIP,
            VmSoftwarePackageId.AUTOHOTKEY_V2_WIN64,
            VmSoftwarePackageId.DOSBOX_X_WIN64_ZIP
        )
        newPackages.forEach { pkg ->
            assertTrue("Package ${pkg.name} must have HTTPS URL", pkg.primaryUrl.startsWith("https://"))
            assertTrue("Package ${pkg.name} must have non-blank fileName", pkg.fileName.isNotBlank())
        }

        // 7 new native Wine binary packs in VmAssetId
        val newAssets = listOf(
            VmAssetId.DXVK_GPLASYNC_PACK,
            VmAssetId.DXVK_LEGACY_1103_PACK,
            VmAssetId.DXVK_NVAPI_PACK,
            VmAssetId.D8VK_CNC_DDRAW_PACK,
            VmAssetId.FAUDIO_OPENAL_PACK,
            VmAssetId.TURNIP_MESA_VK_PACK,
            VmAssetId.ZINK_MESA_GL_PACK
        )
        newAssets.forEach { asset ->
            assertTrue("${asset.name} must be marked as Wine asset", asset.isWineAsset)
            assertTrue("${asset.name} must have HTTPS URL", asset.defaultUrl.startsWith("https://"))
        }
        assertEquals(VmAssetId.entries.size, VmAssetId.entries.map { it.fileName }.toSet().size)

        // Expanded built-in Wine tools, DX tool actions, EXTREME_PATCHES, and DLL catalog
        assertTrue(WineBuiltinExeCatalog.ALL_EXES.size >= 60)
        assertTrue(WineBuiltinExeCatalog.ALL_EXES.any { it.command.contains("dxdiag.exe /t") })
        assertTrue(WineBuiltinExeCatalog.ALL_EXES.any { it.command.equals("msinfo32.exe", ignoreCase = true) })
        assertTrue(WineFixesAndDxToolkit.DX_TOOL_ACTIONS.size >= 14)
        assertTrue(EXTREME_PATCHES.size >= 10)
        assertTrue(WineDllCatalog.ALL_DLLS.any { it.fileName == "d3d11on12.dll" })
        assertTrue(WineDllCatalog.ALL_DLLS.any { it.fileName == "d3dx9_42.dll" })
        assertTrue(WineDllCatalog.ALL_DLLS.any { it.fileName == "nvofapi64.dll" })
    }

    @Test
    fun `expanded WineAppCompatShims cover Electron Java Unreal Unity Creative and Emulators`() {
        val (_, prefixDir, _) = setupFakeWineEnv()

        val electron = WineAppCompatShims.applyShims("Obsidian.exe", prefixDir, emptyList(), "/etc/ssl/ca.pem")
        assertEquals("Electron / Chromium App (VA Guard)", electron.profileName)
        assertTrue(electron.extraArgs.contains("--no-sandbox"))
        assertEquals("/etc/ssl/ca.pem", electron.extraEnv["NODE_EXTRA_CA_CERTS"])

        val javaApp = WineAppCompatShims.applyShims("prismlauncher.exe", prefixDir, emptyList())
        assertEquals("Java / JVM App", javaApp.profileName)
        assertEquals("4.6", javaApp.extraEnv["MESA_GL_VERSION_OVERRIDE"])

        val unreal = WineAppCompatShims.applyShims("FactoryGame-Win64-Shipping.exe", prefixDir, emptyList())
        assertEquals("Unreal Engine Title", unreal.profileName)
        assertTrue(unreal.extraArgs.contains("-dx11"))
        assertEquals("1", unreal.extraEnv["DXVK_ASYNC"])

        // Unity folder auto-detection via UnityPlayer.dll
        val unityGameDir = File(prefixDir, "drive_c/Games/MyUnityGame").apply { mkdirs() }
        File(unityGameDir, "UnityPlayer.dll").writeText("pe")
        val unity = WineAppCompatShims.applyShims("C:\\Games\\MyUnityGame\\HollowTest.exe", prefixDir, emptyList())
        assertEquals("Unity Engine Title", unity.profileName)
        assertTrue(unity.extraArgs.contains("-force-d3d11"))

        val blender = WineAppCompatShims.applyShims("blender.exe", prefixDir, emptyList())
        assertEquals("Creative 2D/3D Suite", blender.profileName)

        val retro = WineAppCompatShims.applyShims("retroarch.exe", prefixDir, emptyList())
        assertEquals("Media & Emulator Runtime", retro.profileName)
        assertFalse(retro.extraEnv.isEmpty())
    }

    @Test
    fun `all app download catalogs use valid HTTPS URLs with zero known-404 links and synced mirrors`() {
        val knownDeadSubstrings = listOf(
            "K-Meleon76.4.7.exe",
            "palemoon-33.5.0",
            "FileZilla_3.68.1",
            "/stable/24.8.4/",
            "/stable/krita/5.2.6/",
            "kali-2024.4",
            "ubuntu-24.04.2",
            "debian-live-12.9.0",
            "kolibrios.org/en/download",
            "hwi_816.zip"
        )

        fun assertValidCatalogUrl(label: String, url: String) {
            assertTrue("$label URL must use HTTPS: $url", url.startsWith("https://"))
            assertFalse("$label URL must not contain whitespace: $url", url.any { it.isWhitespace() })
            knownDeadSubstrings.forEach { dead ->
                assertFalse(
                    "$label still contains known-404 substring '$dead': $url",
                    url.contains(dead, ignoreCase = true)
                )
            }
        }

        // 1. VmSoftwarePackageId
        VmSoftwarePackageId.entries.forEach { pkg ->
            assertTrue("${pkg.name} must have non-blank fileName", pkg.fileName.isNotBlank())
            assertValidCatalogUrl("VmSoftwarePackageId.${pkg.name}.primaryUrl", pkg.primaryUrl)
            pkg.fallbackUrl?.let { assertValidCatalogUrl("VmSoftwarePackageId.${pkg.name}.fallbackUrl", it) }
        }

        // 2. WineSoftwareHubCatalog
        WineSoftwareHubCatalog.items.forEach { item ->
            assertTrue("${item.id} must have non-blank name", item.name.isNotBlank())
            assertTrue("${item.id} must have non-blank fileName", item.fileName.isNotBlank())
            assertValidCatalogUrl("WineSoftwareHubCatalog.${item.id}.downloadUrl", item.downloadUrl)
        }

        // 3. VmAssetId
        VmAssetId.entries.forEach { asset ->
            assertTrue("${asset.name} must have non-blank fileName", asset.fileName.isNotBlank())
            assertValidCatalogUrl("VmAssetId.${asset.name}.defaultUrl", asset.defaultUrl)
            asset.fallbackUrl?.let { assertValidCatalogUrl("VmAssetId.${asset.name}.fallbackUrl", it) }
        }

        // 4. VmDriverPackageId
        VmDriverPackageId.entries.forEach { drv ->
            assertTrue("${drv.name} must have non-blank fileName", drv.fileName.isNotBlank())
            assertValidCatalogUrl("VmDriverPackageId.${drv.name}.primaryUrl", drv.primaryUrl)
            drv.fallbackUrl?.let { assertValidCatalogUrl("VmDriverPackageId.${drv.name}.fallbackUrl", it) }
        }

        // 5. Verify key mirrored packages between VmSoftwarePackageId and WineSoftwareHubCatalog stay in sync
        val hubById = WineSoftwareHubCatalog.items.associateBy { it.id }
        val syncedPairs = listOf(
            "k_meleon" to VmSoftwarePackageId.KMELEON_BROWSER_WIN,
            "pale_moon" to VmSoftwarePackageId.PALEMOON_BROWSER_WIN64,
            "wine_mono" to VmSoftwarePackageId.WINE_MONO_RUNTIME,
            "seven_zip" to VmSoftwarePackageId.SEVEN_ZIP_WIN_X64,
            "vlc" to VmSoftwarePackageId.VLC_MEDIA_PLAYER_WIN64,
            "gimp" to VmSoftwarePackageId.GIMP_WIN_X64,
            "libreoffice_win64" to VmSoftwarePackageId.LIBREOFFICE_WIN_X64,
            "krita_win64" to VmSoftwarePackageId.KRITA_WIN_X64,
            "blender_lts_win64" to VmSoftwarePackageId.BLENDER_WIN_X64,
            "retroarch_win64" to VmSoftwarePackageId.RETROARCH_WIN_X64
        )
        syncedPairs.forEach { (hubId, vmPkg) ->
            val hubItem = hubById[hubId]
            assertNotNull("Expected WineSoftwareHubCatalog item '$hubId'", hubItem)
            assertEquals(
                "WineSoftwareHubCatalog.$hubId and VmSoftwarePackageId.${vmPkg.name} URLs drifted out of sync",
                vmPkg.primaryUrl,
                hubItem!!.downloadUrl
            )
        }
    }
}
