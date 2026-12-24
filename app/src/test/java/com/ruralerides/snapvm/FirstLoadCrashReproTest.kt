package com.ruralerides.snapvm

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.engine.ExternalDisplayHelper
import com.ruralerides.snapvm.engine.ProcTelemetryReader
import com.ruralerides.snapvm.engine.SnapExternalDisplayManager
import com.ruralerides.snapvm.engine.VulkanDriverManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FirstLoadCrashReproTest {

    @get:Rule
    val composeTestRule = createEmptyComposeRule()

    private fun dismissSplashAndWait(expectedTag: String) {
        var ready = false
        for (i in 0 until 100) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeTestRule.mainClock.advanceTimeBy(100L)
            composeTestRule.waitForIdle()
            if (composeTestRule.onAllNodesWithTag("startup_splash_enter_button").fetchSemanticsNodes().isNotEmpty()) {
                runCatching {
                    composeTestRule.onNodeWithTag("startup_splash_enter_button").performClick()
                }
            }
            val splashGone = composeTestRule.onAllNodesWithTag("startup_splash_screen").fetchSemanticsNodes().isEmpty()
            val targetPresent = composeTestRule.onAllNodesWithTag(expectedTag).fetchSemanticsNodes().isNotEmpty()
            if (splashGone && targetPresent) {
                ready = true
                break
            }
            Thread.sleep(50L)
        }
        if (!ready) {
            val rootCount = runCatching {
                composeTestRule.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true)
                    .fetchSemanticsNodes().size
            }.getOrDefault(-1)
            val app = ApplicationProvider.getApplicationContext<Application>()
            val prefsDump = app.getSharedPreferences("snapvm_studio_prefs", Context.MODE_PRIVATE).all
            val treeDump = runCatching {
                composeTestRule.onRoot(useUnmergedTree = true).printToString()
            }.getOrElse { it.toString() }
            assertTrue(
                "Splash did not dismiss or '$expectedTag' did not appear; roots=$rootCount, splashNodes=${
                    composeTestRule.onAllNodesWithTag("startup_splash_screen", useUnmergedTree = true).fetchSemanticsNodes().size
                }, targetNodes=${
                    composeTestRule.onAllNodesWithTag(expectedTag, useUnmergedTree = true).fetchSemanticsNodes().size
                }, prefs=$prefsDump\nTree:\n$treeDump",
                ready
            )
        }
    }

    @Test
    fun coldFirstLoad_withWelcomeAndSplash_completesAndRendersWelcome() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        CrashRecoveryStore.clearLastCrashReport(app)
        app.getSharedPreferences("snapvm_studio_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("show_welcome_on_launch", true)
            .commit()

        ActivityScenario.launch(MainActivity::class.java).use {
            dismissSplashAndWait("welcome_screen_root")
            composeTestRule.onNodeWithTag("welcome_screen_root").assertIsDisplayed()
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val crashReport = CrashRecoveryStore.peekLastCrashReport(app)
        assertNull("Expected no crash report on first load, got:\n$crashReport", crashReport)
    }

    @Test
    fun coldLoad_withoutWelcome_navigatesTabsAndWorkspacesWithoutCrashing() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        CrashRecoveryStore.clearLastCrashReport(app)
        app.getSharedPreferences("snapvm_studio_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("show_welcome_on_launch", false)
            .commit()

        ActivityScenario.launch(MainActivity::class.java).use {
            dismissSplashAndWait("nav_tab_machines")

            listOf(
                "nav_tab_disks_snapshots",
                "nav_tab_telemetry",
                "nav_tab_display_console",
                "nav_tab_assistant",
                "nav_tab_setup_assets",
                "nav_tab_machines"
            ).forEach { tag ->
                if (composeTestRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()) {
                    composeTestRule.onNodeWithTag(tag).performClick()
                    composeTestRule.waitForIdle()
                }
            }

            if (composeTestRule.onAllNodesWithTag("mode_switch_wine").fetchSemanticsNodes().isNotEmpty()) {
                composeTestRule.onNodeWithTag("mode_switch_wine").performClick()
                composeTestRule.waitForIdle()
                listOf(
                    "wine_nav_tab_viewer",
                    "wine_nav_tab_binaries",
                    "wine_nav_tab_assistant",
                    "wine_nav_tab_settings",
                    "wine_nav_tab_containers"
                ).forEach { tag ->
                    if (composeTestRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()) {
                        composeTestRule.onNodeWithTag(tag).performClick()
                        composeTestRule.waitForIdle()
                    }
                }
            }

            if (composeTestRule.onAllNodesWithTag("mode_switch_snapos_v2").fetchSemanticsNodes().isNotEmpty()) {
                composeTestRule.onNodeWithTag("mode_switch_snapos_v2").performClick()
                composeTestRule.waitForIdle()
            }
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val crashReport = CrashRecoveryStore.peekLastCrashReport(app)
        assertNull("Expected no crash report navigating workspaces, got:\n$crashReport", crashReport)
    }

    @Test
    @Suppress("DEPRECATION")
    fun coldStartHelpers_displayTelemetryAndTrimMemory_remainSafe() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val displays = ExternalDisplayHelper.listExternalDisplays(app)
        assertNotNull(displays)

        val profile = SnapExternalDisplayManager.resolveExternalDisplayProfile(
            widthPx = 0,
            heightPx = 0,
            refreshHz = 0f,
            displayId = 2,
            displayName = ""
        )
        assertEquals("External Monitor", profile.displayName)
        assertTrue(profile.widthPx >= 800)
        assertTrue(profile.heightPx >= 600)

        val reader = ProcTelemetryReader(app)
        val initialSpecs = reader.readLightweightInitialSpecs()
        assertTrue(initialSpecs.cpuCoreCount >= 1)
        assertTrue(initialSpecs.totalRamMb >= 1)

        val fullSpecs = reader.readHostSpecs()
        assertTrue(fullSpecs.cpuCoreCount >= 1)
        assertTrue(fullSpecs.totalRamMb >= 1)

        val nonEglGpu = VulkanDriverManager.probeHostGpu(allowEglProbe = false)
        assertFalse(nonEglGpu.probedViaEgl)
        assertTrue(nonEglGpu.rendererString.isNotBlank())

        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
    }

    @Test
    fun concurrentStartupGpuAndSystemScanProbes_completeSafelyWithoutCrashing() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val results = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
        val threads = (0 until 4).map { idx ->
            Thread {
                val ok = runCatching {
                    val gpu = VulkanDriverManager.probeHostGpu(allowEglProbe = idx % 2 == 0)
                    assertTrue(gpu.rendererString.isNotBlank())
                    val profile = com.ruralerides.snapvm.engine.DeviceHardwareProfiler.getOrProbeProfile(app, forceRescan = true)
                    assertTrue(profile.glRenderer.isNotBlank())
                    val glPair = com.ruralerides.snapvm.engine.UniversalDeviceProfiler.probeGlStringsSafely()
                    assertNotNull(glPair.first)
                    assertNotNull(glPair.second)
                    true
                }.getOrDefault(false)
                results.add(ok)
            }.apply { start() }
        }
        threads.forEach { it.join(5000L) }
        assertEquals(4, results.size)
        assertTrue("All concurrent GPU probes should succeed safely", results.all { it })

        val scanResult = kotlinx.coroutines.runBlocking {
            com.ruralerides.snapvm.engine.StartupSystemScanner.runLiveScan(app)
        }
        assertTrue(scanResult.stages.isNotEmpty())
        assertTrue(scanResult.ranEntirelyOffMainThread)
    }

    @Test
    fun coldLoad_withExistingAndCorruptLinuxContainerConfigs_doesNotCrash() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        CrashRecoveryStore.clearLastCrashReport(app)
        app.getSharedPreferences("snapvm_studio_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("show_welcome_on_launch", false)
            .commit()

        val containersRoot = java.io.File(app.filesDir, "snaplinux_containers").apply { mkdirs() }
        val legacyDir = java.io.File(containersRoot, "debian_trixie_test").apply { mkdirs() }
        java.io.File(legacyDir, "config.json").writeText(
            """{"id":"debian_trixie_test","distroId":"debian","name":"Debian Trixie","desktopEnvironment":"XFCE4"}"""
        )
        val corruptDir = java.io.File(containersRoot, "corrupt_container_test").apply { mkdirs() }
        java.io.File(corruptDir, "config.json").writeText("{not valid json")

        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                dismissSplashAndWait("nav_tab_machines")
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val crashReport = CrashRecoveryStore.peekLastCrashReport(app)
            assertNull("Expected no crash report with legacy/corrupt Linux configs, got:\n$crashReport", crashReport)
        } finally {
            legacyDir.deleteRecursively()
            corruptDir.deleteRecursively()
        }
    }

    @Test
    fun engineGpuProbers_neverTerminateSharedProcessEglDisplay() {
        val engineDir = listOf(
            java.io.File("src/main/java/com/ruralerides/snapvm/engine"),
            java.io.File("app/src/main/java/com/ruralerides/snapvm/engine")
        ).firstOrNull { it.isDirectory }
        assertNotNull("Expected engine source directory to exist", engineDir)

        val eglProberFiles = listOf(
            "VulkanDriverManager.kt",
            "DeviceHardwareProfiler.kt",
            "UniversalDeviceProfiler.kt"
        )
        val eglTerminateCallRegex = Regex("""(?<!//)\bEGL14\.eglTerminate\s*\(""")
        eglProberFiles.forEach { fileName ->
            val srcFile = java.io.File(engineDir!!, fileName)
            assertTrue("Expected $fileName to exist", srcFile.isFile)
            val nonCommentCode = srcFile.readLines()
                .filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") }
                .joinToString("\n")
            assertFalse(
                "$fileName must never call EGL14.eglTerminate() on shared EGL_DEFAULT_DISPLAY",
                eglTerminateCallRegex.containsMatchIn(nonCommentCode)
            )
        }
    }
}

