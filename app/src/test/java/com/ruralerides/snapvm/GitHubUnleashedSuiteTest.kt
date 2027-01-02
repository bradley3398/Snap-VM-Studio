package com.ruralerides.snapvm

import android.view.KeyEvent
import com.ruralerides.snapvm.engine.SnapAndroidAppLauncherBridge
import com.ruralerides.snapvm.engine.SnapDirectStorageManager
import com.ruralerides.snapvm.engine.SnapGitHubSelfUpdater
import com.ruralerides.snapvm.engine.SnapGuestRelayServer
import com.ruralerides.snapvm.engine.SnapLinkFeature
import com.ruralerides.snapvm.engine.SnapLinkPrefs
import com.ruralerides.snapvm.engine.SnapModularPackManager
import com.ruralerides.snapvm.engine.SnapShizukuSupercharger
import com.ruralerides.snapvm.service.SnapVmKeyCaptureAccessibilityService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GitHubUnleashedSuiteTest {

    private fun repoFile(rel: String): File {
        val candidates = listOf(File(rel), File("..", rel))
        return candidates.firstOrNull { it.exists() } ?: File(rel)
    }

    @Test
    fun u1_manifestAndFileProviderAndPrivacyConfigLocked() {
        val manifest = repoFile("app/src/main/AndroidManifest.xml").readText()
        val required = listOf(
            "MANAGE_EXTERNAL_STORAGE",
            "REQUEST_INSTALL_PACKAGES",
            "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            "SYSTEM_ALERT_WINDOW",
            "QUERY_ALL_PACKAGES",
            "BIND_ACCESSIBILITY_SERVICE",
            ".service.SnapVmKeyCaptureAccessibilityService",
            ".service.SnapFloatingOverlayService"
        )
        for (item in required) {
            assertTrue("Missing $item in AndroidManifest.xml", manifest.contains(item))
        }

        val a11yXml = repoFile("app/src/main/res/xml/snapvm_key_capture_config.xml").readText()
        assertTrue("Accessibility config MUST set canRetrieveWindowContent=\"false\"", a11yXml.contains("android:canRetrieveWindowContent=\"false\""))
        assertTrue("Accessibility config MUST request flagRequestFilterKeyEvents", a11yXml.contains("flagRequestFilterKeyEvents"))

        val filePaths = repoFile("app/src/main/res/xml/file_paths.xml").readText()
        assertTrue("FileProvider must expose apk_updates path", filePaths.contains("name=\"apk_updates\" path=\"updates/\""))

        val gradle = repoFile("app/build.gradle.kts").readText()
        assertTrue(gradle.contains("targetSdk = 28"))

        val buildYml = repoFile(".github/workflows/build.yml").readText()
        assertTrue(buildYml.contains("snapvm-phase2-bundle-v11.2.0-full4-phase4-d3d11ahb-240hz-"))
    }

    @Test
    fun u1_optInTogglesDefaultFalseAndAppsEndpointReturns403WhenDisabled() {
        val prefs = SnapLinkPrefs(prefs = null)
        assertFalse(prefs.isEnabled(SnapLinkFeature.ANDROID_APP_LAUNCHER))
        assertFalse(prefs.isEnabled(SnapLinkFeature.SYSTEM_KEY_CAPTURE))
        assertFalse(prefs.isEnabled(SnapLinkFeature.FLOATING_HUD))

        val tempRoot = java.nio.file.Files.createTempDirectory("snapvm_unleashed_test_").toFile()
        val relayLogs = java.util.Collections.synchronizedList(mutableListOf<String>())
        val relay = SnapGuestRelayServer(
            sharedFabricDir = File(tempRoot, "shared").apply { mkdirs() },
            downloadCacheDir = File(tempRoot, "cache").apply { mkdirs() },
            bindPort = 0,
            logCallback = { tag, msg -> relayLogs.add("$tag: $msg") }
        )
        try {
            assertTrue(relay.start())
            val conn = (URL("http://127.0.0.1:${relay.actualPort}/api/phone/apps").openConnection() as HttpURLConnection)
            conn.requestMethod = "GET"
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            val code = try {
                conn.responseCode
            } catch (e: Exception) {
                throw AssertionError("HTTP call failed (relayLogs=$relayLogs): ${e.message}", e)
            }
            assertEquals("Unexpected status (relayLogs=$relayLogs)", 403, code)
            val err = BufferedReader(InputStreamReader(conn.errorStream)).readText()
            assertTrue(err.contains("disabled_by_user"))
            conn.disconnect()
        } finally {
            relay.stop()
            tempRoot.deleteRecursively()
        }

        assertTrue(SnapAndroidAppLauncherBridge.isValidPackageName("com.android.settings"))
        assertFalse(SnapAndroidAppLauncherBridge.isValidPackageName("../evil;rm"))
    }

    @Test
    fun u1_directStorageCanonicalSafetyAndSafFallback() {
        val ungranted = SnapDirectStorageManager.validateDirectBindPath(
            "/sdcard/Downloads/win7.iso",
            allFilesGranted = false
        )
        assertFalse(ungranted.allowed)
        assertEquals("saf_fallback_permission_not_granted", ungranted.reason)

        val traversal = SnapDirectStorageManager.validateDirectBindPath(
            "/sdcard/Downloads/../../data/system/foo.img",
            allFilesGranted = true
        )
        assertFalse(traversal.allowed)

        val privateAndroidData = SnapDirectStorageManager.validateDirectBindPath(
            "/storage/emulated/0/Android/data/com.other.app/files/disk.qcow2",
            allFilesGranted = true
        )
        assertFalse(privateAndroidData.allowed)

        val ok = SnapDirectStorageManager.validateDirectBindPath(
            "/sdcard/SnapVM/win10.qcow2",
            allFilesGranted = true
        )
        assertTrue(ok.allowed)
    }

    @Test
    fun u2_keyCaptureClassifiesOnlyTargetCombos() {
        assertEquals(
            SnapVmKeyCaptureAccessibilityService.InterceptedCombo.META_WIN,
            SnapVmKeyCaptureAccessibilityService.classifyInterceptedCombo(KeyEvent.KEYCODE_META_LEFT, false, false, false)
        )
        assertEquals(
            SnapVmKeyCaptureAccessibilityService.InterceptedCombo.ALT_TAB,
            SnapVmKeyCaptureAccessibilityService.classifyInterceptedCombo(KeyEvent.KEYCODE_TAB, true, false, false)
        )
        assertEquals(
            SnapVmKeyCaptureAccessibilityService.InterceptedCombo.WIN_R,
            SnapVmKeyCaptureAccessibilityService.classifyInterceptedCombo(KeyEvent.KEYCODE_R, false, false, true)
        )
        assertEquals(
            SnapVmKeyCaptureAccessibilityService.InterceptedCombo.CTRL_ALT_DEL,
            SnapVmKeyCaptureAccessibilityService.classifyInterceptedCombo(KeyEvent.KEYCODE_FORWARD_DEL, true, true, false)
        )
        assertEquals(
            null,
            SnapVmKeyCaptureAccessibilityService.classifyInterceptedCombo(KeyEvent.KEYCODE_A, false, false, false)
        )
    }

    @Test
    fun u3_selfUpdaterSemverAndStrictSha256Verification() {
        assertTrue(SnapGitHubSelfUpdater.isNewerVersion("79.0.0", "v80.0.0"))
        assertTrue(SnapGitHubSelfUpdater.isNewerVersion("79.0.0", "79.1.0"))
        assertFalse(SnapGitHubSelfUpdater.isNewerVersion("79.0.0", "v79.0.0"))
        assertFalse(SnapGitHubSelfUpdater.isNewerVersion("80.0.0", "79.9.9"))

        assertTrue(SnapGitHubSelfUpdater.isAllowedHttpsUrl("https://api.github.com/repos/bradley3398/Snap-VM-Studio/releases/latest"))
        assertTrue(SnapGitHubSelfUpdater.isAllowedHttpsUrl("https://objects.githubusercontent.com/some/path/app.apk"))
        assertFalse(SnapGitHubSelfUpdater.isAllowedHttpsUrl("http://github.com/bradley3398/Snap-VM-Studio/releases/download/v80/app.apk"))
        assertFalse(SnapGitHubSelfUpdater.isAllowedHttpsUrl("https://evil.example.com/app.apk"))

        val goodHash = "a".repeat(64)
        val badHash = "b".repeat(64)
        val sums = "$goodHash  SnapVM-arm64-v8a.apk\n"
        assertTrue(SnapGitHubSelfUpdater.verifySha256AgainstManifest("SnapVM-arm64-v8a.apk", goodHash, sums).first)
        assertFalse(SnapGitHubSelfUpdater.verifySha256AgainstManifest("SnapVM-arm64-v8a.apk", badHash, sums).first)
        assertFalse(SnapGitHubSelfUpdater.verifySha256AgainstManifest("Other.apk", goodHash, sums).first)
        assertFalse(SnapGitHubSelfUpdater.verifySha256AgainstManifest("SnapVM-arm64-v8a.apk", goodHash, null).first)
    }

    @Test
    fun u3_modularPackManagerGuardsAndAdrenoGate() {
        assertTrue(SnapModularPackManager.isValidPackId("pack_llamacpp_arm64"))
        assertFalse(SnapModularPackManager.isValidPackId("../escape"))
        assertFalse(SnapModularPackManager.isValidPackId("bad/id"))
        assertTrue(SnapModularPackManager.isAllowedHttpsPackUrl("https://github.com/ggml-org/llama.cpp/releases/latest"))
        assertFalse(SnapModularPackManager.isAllowedHttpsPackUrl("http://github.com/ggml-org/llama.cpp/releases/latest"))
        assertFalse(SnapModularPackManager.isAllowedHttpsPackUrl("https://untrusted.example/pack.zip"))

        val turnip = SnapModularPackManager.CATALOG.first { it.id == "pack_turnip_adreno" }
        assertTrue(SnapModularPackManager.isPackCompatibleWithGpu(turnip, "Adreno (TM) 830"))
        assertFalse(SnapModularPackManager.isPackCompatibleWithGpu(turnip, "Mali-G720"))
        assertFalse(SnapModularPackManager.isPackCompatibleWithGpu(turnip, "Xclipse 940"))
    }

    @Test
    fun u4_shizukuAllowlistRejectsArbitraryCommandsAndBuildsAdbScript() {
        val pkg = "com.aistudio.snapvmstudio.kxmpzq"
        val phantomCmds = SnapShizukuSupercharger.commandsForAction(
            SnapShizukuSupercharger.ShizukuPowerAction.DISABLE_PHANTOM_PROCESS_KILLER, pkg
        )
        assertEquals(3, phantomCmds.size)
        assertTrue(SnapShizukuSupercharger.isAllowlistedCommand(phantomCmds.first(), pkg))
        assertFalse(SnapShizukuSupercharger.isAllowlistedCommand("rm -rf /sdcard", pkg))
        assertFalse(SnapShizukuSupercharger.isAllowlistedCommand("am set-standby-bucket $pkg active; id", pkg))

        val script = SnapShizukuSupercharger.buildAdbFallbackScript(pkg)
        assertTrue(script.contains("adb shell device_config put activity_manager max_phantom_processes 2147483647"))
        assertTrue(script.contains("adb shell dumpsys deviceidle whitelist +$pkg"))
    }
}
