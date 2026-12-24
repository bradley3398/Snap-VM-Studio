package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.RootfsSafeIo
import com.ruralerides.snapvm.engine.SnapEndgameSuiteEngine
import com.ruralerides.snapvm.engine.SnapGpuDriverManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SnapEndgameSuiteTest {

    @Test
    fun driverFeedJsonParser_acceptsObjectAndArray_andRejectsNonHttps() {
        val sampleSha = "a".repeat(64)
        val objJson = """
            {
              "drivers": [
                {
                  "id": "turnip_v25",
                  "name": "Turnip v25.0",
                  "version": "25.0.0",
                  "family": "turnip",
                  "gpuSeries": "Adreno 7xx",
                  "downloadUrl": "https://github.com/example/releases/download/v25/turnip.zip",
                  "sha256": "sha256:$sampleSha"
                },
                {
                  "id": "insecure_drv",
                  "name": "Bad HTTP Driver",
                  "downloadUrl": "http://example.com/turnip.zip",
                  "sha256": "$sampleSha"
                }
              ]
            }
        """.trimIndent()
        val parsed = SnapGpuDriverManager.parseDriverFeedJson(objJson).getOrThrow()
        assertEquals(1, parsed.size)
        assertEquals("turnip_v25", parsed[0].id)
        assertEquals(sampleSha, parsed[0].sha256)
        assertEquals(SnapGpuDriverManager.OpenSourceDriverFamily.MESA_TURNIP, parsed[0].family)

        val arrJson = """
            [
              {
                "name": "PanVK Build",
                "browser_download_url": "https://github.com/example/releases/download/v1/panvk.zip",
                "digest": "sha256:${"b".repeat(64)}"
              }
            ]
        """.trimIndent()
        val parsedArr = SnapGpuDriverManager.parseDriverFeedJson(arrJson).getOrThrow()
        assertEquals(1, parsedArr.size)
        assertEquals(SnapGpuDriverManager.OpenSourceDriverFamily.MESA_PANVK, parsedArr[0].family)
    }

    @Test
    fun sha256Verification_andFeedUrlPersistence_enforceIntegrity() {
        val tempRoot = Files.createTempDirectory("snap_drv_sha_").toFile()
        try {
            val file = File(tempRoot, "payload.zip").apply { writeText("hello-turnip", Charsets.UTF_8) }
            val goodSha = SnapGpuDriverManager.computeSha256Hex(file)
            assertEquals(64, goodSha.length)
            assertTrue(SnapGpuDriverManager.verifyFileSha256(file, goodSha))
            assertTrue(SnapGpuDriverManager.verifyFileSha256(file, "sha256:$goodSha"))
            assertFalse(SnapGpuDriverManager.verifyFileSha256(file, "0".repeat(64)))
            assertFalse(SnapGpuDriverManager.verifyFileSha256(file, "not-a-sha"))
            assertFalse(SnapGpuDriverManager.verifyFileSha256(File(tempRoot, "missing.zip"), goodSha))

            assertTrue(SnapGpuDriverManager.saveDriverFeedUrl(tempRoot, "https://example.com/drivers.json").isSuccess)
            assertEquals("https://example.com/drivers.json", SnapGpuDriverManager.loadDriverFeedUrl(tempRoot))
            assertTrue(SnapGpuDriverManager.saveDriverFeedUrl(tempRoot, "http://insecure.example.com/drivers.json").isFailure)
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun nonAdrenoGpuCompatProfiles_obeyArchitectureRules() {
        val adreno = SnapGpuDriverManager.resolveGpuCompatProfile("Adreno (TM) 750")
        assertEquals(SnapGpuDriverManager.GpuCompatProfile.ADRENO, adreno.profile)
        assertFalse(adreno.enableSoftwareBcn)
        assertEquals("all", adreno.recommendedEnvFlags["DISABLE_BCN"])
        assertEquals("0", adreno.recommendedEnvFlags["SNAPVM_SW_BCN_EMULATION"])

        val mali = SnapGpuDriverManager.resolveGpuCompatProfile("Mali-G720 Immortalis")
        assertEquals(SnapGpuDriverManager.GpuCompatProfile.MALI, mali.profile)
        assertTrue(mali.enableSoftwareBcn)
        assertTrue(mali.maliSpecConstantFix)
        assertEquals("1", mali.recommendedEnvFlags["SNAPVM_BC7_FALLBACK"])
        assertEquals(SnapGpuDriverManager.OpenSourceDriverFamily.MESA_PANVK, mali.recommendedDriver)

        val xclipse = SnapGpuDriverManager.resolveGpuCompatProfile("Samsung Xclipse 940")
        assertEquals(SnapGpuDriverManager.GpuCompatProfile.XCLIPSE, xclipse.profile)
        assertEquals(SnapGpuDriverManager.OpenSourceDriverFamily.MESA_RADV, xclipse.recommendedDriver)
        assertEquals("1", xclipse.recommendedEnvFlags["SNAPVM_BC7_FALLBACK"])

        val powerVr = SnapGpuDriverManager.resolveGpuCompatProfile("PowerVR Rogue GE8320")
        assertEquals(SnapGpuDriverManager.GpuCompatProfile.POWERVR, powerVr.profile)
        assertTrue(powerVr.enableSoftwareBcn)
        assertEquals("4.3", powerVr.recommendedEnvFlags["MESA_GL_VERSION_OVERRIDE"])

        val unknown = SnapGpuDriverManager.resolveGpuCompatProfile("MysteryVendor X1")
        assertEquals(SnapGpuDriverManager.GpuCompatProfile.UNKNOWN, unknown.profile)
        assertTrue(unknown.enableSoftwareBcn)
    }

    @Test
    fun sleepWakeFreezeState_excludesBackgroundTime_andTracksReconnects() {
        var state = SnapEndgameSuiteEngine.ViewerFreezeState(sessionStartMs = 1_000L)
        assertEquals(9_000L, state.effectivePlaytimeMs(10_000L))

        // Enter background at t=10s (idempotent second call at t=12s)
        state = state.onEnterBackground(10_000L).onEnterBackground(12_000L)
        assertTrue(state.isPausedByLifecycle)
        assertEquals(9_000L, state.effectivePlaytimeMs(40_000L))

        // Resume at t=40s (30s paused)
        state = state.onResumeForeground(nowMs = 40_000L, pulseEndpointReachable = true, rebindController = true)
        assertFalse(state.isPausedByLifecycle)
        assertTrue(state.audioReady)
        assertEquals(1, state.controllerReconnectCount)
        assertEquals(14_000L, state.effectivePlaytimeMs(45_000L))

        // Second sleep 5s, audio down on wake
        state = state.onEnterBackground(45_000L).onResumeForeground(50_000L, pulseEndpointReachable = false, rebindController = true)
        assertFalse(state.audioReady)
        assertEquals(2, state.controllerReconnectCount)
        assertEquals(14_000L, state.effectivePlaytimeMs(50_000L))

        assertEquals("00:05", SnapEndgameSuiteEngine.formatDurationMmSs(5_000L))
        assertEquals("02:03", SnapEndgameSuiteEngine.formatDurationMmSs(123_000L))
        assertEquals("1:05:09", SnapEndgameSuiteEngine.formatDurationMmSs(3_909_000L))
    }

    @Test
    fun localAiServerRecipe_defaultsLocalhost_andQuotesModelSafely() {
        val llama = SnapEndgameSuiteEngine.buildLocalAiServerRecipe(
            backend = SnapEndgameSuiteEngine.LocalAiBackend.LLAMA_CPP,
            bindHost = "evil.host.example",
            port = 8080,
            useVulkanIfAvailable = true,
            modelPath = "/root/models/my 'quoted' model.gguf"
        )
        assertEquals("127.0.0.1", llama.bindHost)
        assertTrue(llama.localhostOnlySafe)
        assertTrue(llama.shellCommand.contains("vulkaninfo"))
        assertTrue(llama.shellCommand.contains("-ngl 0"))
        assertTrue(llama.shellCommand.contains("--host 127.0.0.1 --port 8080"))
        assertTrue(llama.shellCommand.contains("'\"'\"'"))

        val ollamaCpu = SnapEndgameSuiteEngine.buildLocalAiServerRecipe(
            backend = SnapEndgameSuiteEngine.LocalAiBackend.OLLAMA,
            useVulkanIfAvailable = false
        )
        assertEquals(11434, ollamaCpu.port)
        assertTrue(ollamaCpu.localhostOnlySafe)
        assertTrue(ollamaCpu.shellCommand.contains("OLLAMA_HOST=127.0.0.1:11434"))
        assertTrue(ollamaCpu.shellCommand.contains("OLLAMA_NUM_GPU=0"))
    }

    @Test
    fun simpleModePrefs_andQuickCards_roundTrip() {
        val tempRoot = Files.createTempDirectory("snap_ui_mode_").toFile()
        try {
            assertFalse(SnapEndgameSuiteEngine.loadSimpleMode(tempRoot))
            SnapEndgameSuiteEngine.saveSimpleMode(tempRoot, true)
            assertTrue(SnapEndgameSuiteEngine.loadSimpleMode(tempRoot))
            SnapEndgameSuiteEngine.saveSimpleMode(tempRoot, false)
            assertFalse(SnapEndgameSuiteEngine.loadSimpleMode(tempRoot))
            assertEquals(3, SnapEndgameSuiteEngine.SIMPLE_MODE_QUICK_CARDS.size)
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }

    @Test
    fun fullStudioBackup_roundTrips_andRejectsTamperOrZipSlip() {
        val srcDir = Files.createTempDirectory("snap_bkp_src_").toFile()
        val dstDir = Files.createTempDirectory("snap_bkp_dst_").toFile()
        val zipFile = File(srcDir.parentFile, "snap_test_backup_${System.nanoTime()}.zip")
        val tamperedZip = File(srcDir.parentFile, "snap_test_tampered_${System.nanoTime()}.zip")
        val zipSlipZip = File(srcDir.parentFile, "snap_test_zipslip_${System.nanoTime()}.zip")
        try {
            File(srcDir, "game.snaprecipe.json").writeText("""{"title":"Demo"}""", Charsets.UTF_8)
            File(srcDir, "controller_layouts").mkdirs()
            File(srcDir, "controller_layouts/default.json").writeText("""{"layout":"xbox"}""", Charsets.UTF_8)
            File(srcDir, "save_vaults/game1").mkdirs()
            File(srcDir, "save_vaults/game1/save.dat").writeText("SAVE-PAYLOAD-1", Charsets.UTF_8)
            File(srcDir, "driver_feed_url.txt").writeText("https://example.com/feed.json", Charsets.UTF_8)
            SnapEndgameSuiteEngine.saveSimpleMode(srcDir, true)

            val exp = SnapEndgameSuiteEngine.exportFullStudioBackup(srcDir, zipFile).getOrThrow()
            assertEquals(5, exp.entriesPacked)
            assertEquals(64, exp.manifestSha256.length)

            val imp = SnapEndgameSuiteEngine.importFullStudioBackup(zipFile, dstDir).getOrThrow()
            assertEquals(5, imp.entriesRestored)
            assertEquals(5, imp.verifiedCount)
            assertEquals(0, imp.skippedEntries)
            assertEquals("SAVE-PAYLOAD-1", File(dstDir, "save_vaults/game1/save.dat").readText(Charsets.UTF_8))
            assertTrue(SnapEndgameSuiteEngine.loadSimpleMode(dstDir))

            // Tamper with one file inside the zip (keep original manifest.json)
            ZipInputStream(zipFile.inputStream()).use { zis ->
                ZipOutputStream(FileOutputStream(tamperedZip)).use { zos ->
                    while (true) {
                        val e = zis.nextEntry ?: break
                        zos.putNextEntry(ZipEntry(e.name))
                        if (e.name == "driver_feed_url.txt") {
                            zos.write("https://evil.example/tampered.json".toByteArray(Charsets.UTF_8))
                        } else {
                            zis.copyTo(zos)
                        }
                        zos.closeEntry()
                        zis.closeEntry()
                    }
                }
            }
            val tamperRes = SnapEndgameSuiteEngine.importFullStudioBackup(tamperedZip, Files.createTempDirectory("snap_t_").toFile().also { RootfsSafeIo.deleteDirectoryNoFollow(it) })
            assertTrue(tamperRes.isFailure)
            assertTrue(tamperRes.exceptionOrNull()?.message.orEmpty().contains("SHA-256"))

            // Zip-Slip path traversal entry
            ZipOutputStream(FileOutputStream(zipSlipZip)).use { zos ->
                zos.putNextEntry(ZipEntry("../escape.sh"))
                zos.write("echo pwned".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            val slipRes = SnapEndgameSuiteEngine.importFullStudioBackup(zipSlipZip, dstDir)
            assertTrue(slipRes.isFailure)
            assertTrue(slipRes.exceptionOrNull()?.message.orEmpty().contains("unsafe path"))
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(srcDir)
            RootfsSafeIo.deleteDirectoryNoFollow(dstDir)
            zipFile.delete()
            tamperedZip.delete()
            zipSlipZip.delete()
        }
    }

    @Test
    fun builtInDriverRepos_prioritizeMatchingGpu_andParseGitHubReleases() {
        val adrenoOrder = SnapGpuDriverManager.prioritizeReposForGpu("Adreno (TM) 830")
        assertEquals(SnapGpuDriverManager.OpenSourceDriverFamily.MESA_TURNIP, adrenoOrder.first().family)

        val maliOrder = SnapGpuDriverManager.prioritizeReposForGpu("Mali-G720 Immortalis")
        assertEquals(SnapGpuDriverManager.OpenSourceDriverFamily.MESA_PANVK, maliOrder.first().family)

        val sampleDigest = "c".repeat(64)
        val ghJson = """
            [
              {
                "tag_name": "v25.2.0-r4",
                "name": "Mesa Turnip v25.2.0",
                "published_at": "2026-12-01T10:00:00Z",
                "assets": [
                  {
                    "name": "turnip_a830_v25.zip",
                    "browser_download_url": "https://github.com/whitebelyash/AdrenoToolsDrivers/releases/download/v25/turnip_a830_v25.zip",
                    "size": 3145728,
                    "digest": "sha256:$sampleDigest"
                  },
                  {
                    "name": "README.md",
                    "browser_download_url": "https://github.com/whitebelyash/AdrenoToolsDrivers/releases/download/v25/README.md",
                    "size": 1024
                  },
                  {
                    "name": "turnip_debug_symbols.zip",
                    "browser_download_url": "https://github.com/whitebelyash/AdrenoToolsDrivers/releases/download/v25/turnip_debug_symbols.zip",
                    "size": 99999
                  },
                  {
                    "name": "insecure.zip",
                    "browser_download_url": "http://example.com/insecure.zip",
                    "size": 1234
                  }
                ]
              }
            ]
        """.trimIndent()
        val repo = SnapGpuDriverManager.BUILT_IN_DRIVER_REPOS.first()
        val parsed = SnapGpuDriverManager.parseGitHubReleasesJson(
            jsonText = ghJson,
            source = repo,
            recommendedFamily = SnapGpuDriverManager.OpenSourceDriverFamily.MESA_TURNIP
        ).getOrThrow()
        assertEquals(1, parsed.size)
        assertEquals("turnip_a830_v25", parsed[0].name)
        assertEquals("v25.2.0-r4", parsed[0].version)
        assertEquals(sampleDigest, parsed[0].sha256)
        assertEquals(3145728L, parsed[0].sizeBytes)
        assertEquals("2026-12-01", parsed[0].publishedAt)
        assertTrue(parsed[0].isRecommendedForHost)

        val panvkRepo = SnapGpuDriverManager.BUILT_IN_DRIVER_REPOS.first { it.family == SnapGpuDriverManager.OpenSourceDriverFamily.MESA_PANVK }
        val panvkEntry = SnapGpuDriverManager.DriverFeedEntry(
            id = "panvk_1",
            name = "mali-panvk-g720",
            version = "v1.0",
            family = SnapGpuDriverManager.OpenSourceDriverFamily.MESA_PANVK,
            gpuSeries = panvkRepo.gpuSeries,
            downloadUrl = "https://github.com/JimVulkan/mali-panvk/releases/download/v1/mali.zip",
            sha256 = "",
            repoSlug = panvkRepo.ownerRepo,
            isRecommendedForHost = false
        )
        val combined = parsed + panvkEntry
        assertEquals(1, SnapGpuDriverManager.filterDiscoveredDrivers(combined, recommendedOnly = true).size)
        assertEquals(1, SnapGpuDriverManager.filterDiscoveredDrivers(combined, query = "830").size)
        assertEquals(1, SnapGpuDriverManager.filterDiscoveredDrivers(combined, familyFilter = SnapGpuDriverManager.OpenSourceDriverFamily.MESA_PANVK).size)
        assertEquals(2, SnapGpuDriverManager.filterDiscoveredDrivers(combined).size)
    }
}
