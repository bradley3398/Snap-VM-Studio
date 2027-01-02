package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapAiOfflineAdvisor
import com.ruralerides.snapvm.engine.SnapLinkBridge
import com.ruralerides.snapvm.engine.SnapLinkFeature
import com.ruralerides.snapvm.engine.SnapLinkPrefs
import com.ruralerides.snapvm.engine.SnapOtpExtractor
import com.ruralerides.snapvm.engine.SnapPrintBridge
import com.ruralerides.snapvm.engine.UniversalFormFactorEngine
import com.ruralerides.snapvm.engine.UniversalOemSurvivalGuide
import com.ruralerides.snapvm.engine.UniversalTopologyAndThermalEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UniversalUpgradeM1ToM3Test {

    private fun repoFile(rel: String): File {
        val candidates = listOf(File(rel), File("..", rel))
        return candidates.firstOrNull { it.exists() } ?: File(rel)
    }

    @Test
    fun m1_cpuTopologyClassifiesHeterogeneousClusters() {
        val freqMap = mapOf(
            0 to 1_800_000L, 1 to 1_800_000L, 2 to 1_800_000L, 3 to 1_800_000L,
            4 to 2_800_000L, 5 to 2_800_000L, 6 to 2_800_000L,
            7 to 4_320_000L
        )
        val profile = UniversalTopologyAndThermalEngine.classifyCpuTopology(freqMap)
        assertTrue(profile.totalCores == 8)
        assertTrue(profile.fastCoreIndices.contains(7))
        assertTrue(profile.efficiencyCoreIndices.contains(0))
        assertTrue(profile.isHeterogeneous)
    }

    @Test
    fun m1_thermalNormalizationHandlesMillidegreesAndNormalC() {
        assertEquals(42.0f, UniversalTopologyAndThermalEngine.normalizeTempC(42_000f), 0.1f)
        assertEquals(55.5f, UniversalTopologyAndThermalEngine.normalizeTempC(55.5f), 0.1f)
    }

    @Test
    fun m1_oemDetectionAndFormFactorWork() {
        val samsungPlan = UniversalOemSurvivalGuide.buildPlan("com.ruralerides.snapvm", "samsung", "samsung", 35)
        assertTrue(samsungPlan.headline.contains("Samsung", ignoreCase = true))
        val xiaomiPlan = UniversalOemSurvivalGuide.buildPlan("com.ruralerides.snapvm", "Xiaomi", "Redmi", 34)
        assertTrue(xiaomiPlan.tips.isNotEmpty())
        val zeroMove = UniversalFormFactorEngine.mapGamepadToDesktopMouse(0.05f, 0.05f, 0f, 0f, 0f, 0f, false, false)
        assertEquals(0f, zeroMove.dx, 0.001f)
        val activeMove = UniversalFormFactorEngine.mapGamepadToDesktopMouse(0.9f, -0.8f, 0f, 0f, 0f, 0f, false, false)
        assertTrue(activeMove.dx > 0f)
    }

    @Test
    fun m2_snapLinkDefaultsAllFeaturesOff() {
        val prefs = SnapLinkPrefs(prefs = null)
        for (f in SnapLinkFeature.entries) {
            assertFalse("Feature ${f.name} must default OFF", prefs.isEnabled(f))
        }
        prefs.setEnabled(SnapLinkFeature.CALLS, true)
        assertTrue(prefs.isEnabled(SnapLinkFeature.CALLS))
        assertFalse(prefs.isEnabled(SnapLinkFeature.SMS_CONTACTS))
    }

    @Test
    fun m2_otpExtractorRespects90sTtlAndSingleConsume() {
        var now = 1_000_000L
        val ext = SnapOtpExtractor(clockMs = { now })
        val got = ext.ingest("Your verification code is 482913.", "BankApp")
        assertNotNull(got)
        assertEquals("482913", got?.code)
        assertEquals("482913", ext.peekActive()?.code)
        assertEquals("482913", ext.consume()?.code)
        assertNull(ext.peekActive())

        ext.ingest("Login OTP: 774411", "Email")
        now += 91_000L
        assertNull(ext.peekActive())
    }

    @Test
    fun m2_mmsIdGuardPrintLimitAndFnv1aHash() {
        assertTrue(SnapLinkBridge.isValidNumericMmsId("12345"))
        assertFalse(SnapLinkBridge.isValidNumericMmsId("../etc/passwd"))
        assertFalse(SnapLinkBridge.isValidNumericMmsId("12;DROP"))

        assertTrue(SnapPrintBridge.validateJob("doc.pdf", 1024).ok)
        assertFalse(SnapPrintBridge.validateJob("malware.exe", 1024).ok)
        assertFalse(SnapPrintBridge.validateJob("huge.pdf", SnapPrintBridge.MAX_PRINT_BYTES + 1).ok)

        val h1 = SnapLinkBridge.fnv1a64Hex("hello".toByteArray())
        val h2 = SnapLinkBridge.fnv1a64Hex("hello".toByteArray())
        val h3 = SnapLinkBridge.fnv1a64Hex("world".toByteArray())
        assertEquals(h1, h2)
        assertTrue(h1 != h3)
    }

    @Test
    fun m3_offlineAdvisorCoversBsodPciAndClipboard() {
        val bsod = SnapAiOfflineAdvisor.diagnose("bsod", "INACCESSIBLE_BOOT_DEVICE STOP 0x0000007B")
        assertTrue(bsod.reply.contains("viostor", ignoreCase = true) || bsod.reply.contains("0x7B", ignoreCase = true))
        val pci = SnapAiOfflineAdvisor.diagnose("pci", "PCI\\VEN_15AD&DEV_0405")
        assertTrue(pci.reply.contains("VMVGA", ignoreCase = true) || pci.reply.contains("SVGA", ignoreCase = true))
        val sum = SnapAiOfflineAdvisor.transformClipboard("summarize", "First sentence. Second sentence. Third sentence. Fourth sentence.")
        assertTrue(sum.isNotBlank())
        val replies = SnapAiOfflineAdvisor.suggestReplies("Alex", "Are you free?", "Messages")
        assertTrue(replies.isNotEmpty())
    }

    @Test
    fun m3_secretPlumbingAndHeaderSecurityContract() {
        val gradle = repoFile("app/build.gradle.kts").readText()
        assertTrue(gradle.contains("targetSdk = 28"))
        assertTrue(gradle.contains("SNAPAI_GEMINI_MASKED"))
        assertTrue(gradle.contains("GEMINI_API_KEY"))

        val aiEngine = repoFile("app/src/main/java/com/ruralerides/snapvm/engine/SnapAiEngine.kt").readText()
        assertTrue(aiEngine.contains("x-goog-api-key"))
        assertTrue(aiEngine.contains("X-Android-Package"))
        assertTrue(aiEngine.contains("X-Android-Cert"))

        val manifest = repoFile("app/src/main/AndroidManifest.xml").readText()
        val requiredSnapLinkPermissions = listOf(
            "READ_PHONE_STATE", "CALL_PHONE", "ANSWER_PHONE_CALLS",
            "READ_CALL_LOG", "READ_CONTACTS", "READ_SMS",
            "RECEIVE_SMS", "SEND_SMS", "BLUETOOTH_CONNECT",
            "BIND_NOTIFICATION_LISTENER_SERVICE"
        )
        for (p in requiredSnapLinkPermissions) {
            assertTrue("Missing GitHub-sideload SnapLink permission/binding $p in AndroidManifest.xml", manifest.contains(p))
        }
        assertTrue(manifest.contains("android.hardware.telephony"))
        assertTrue(manifest.contains("android:required=\"false\""))
        assertTrue(manifest.contains(".service.SnapNotificationMirrorService"))
        assertTrue(manifest.contains(".service.SnapSmsOtpReceiver"))
        assertTrue(manifest.contains("android.service.notification.NotificationListenerService"))

        val offBridge = SnapLinkBridge(context = null, prefs = SnapLinkPrefs(prefs = null))
        assertEquals(403, offBridge.handleCallAction("dial", "5551234").first)
        assertEquals(403, offBridge.queryCallLog().first)
        assertEquals(403, offBridge.querySmsThreads().first)
        assertEquals(403, offBridge.querySmsMessages("5551234").first)
        assertEquals(403, offBridge.readMmsImagePart("12").first)
        assertEquals(403, offBridge.sendSms("5551234", "hi").first)
        assertEquals(403, offBridge.replyNotification("k", "hi").first)
        assertEquals(403, offBridge.getImageClipboard().first)
        assertEquals(403, offBridge.handleMediaRemote("play_pause").first)
        assertEquals(403, offBridge.saveImageToGallery(byteArrayOf(1, 2, 3), "test.png").first)

        val settingsUi = repoFile("app/src/main/java/com/ruralerides/snapvm/ui/components/SnapWorkstationDrawerAndSettings.kt").readText()
        assertTrue(settingsUi.contains("ACTION_APPLICATION_DETAILS_SETTINGS"))
        assertTrue(settingsUi.contains("ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        assertTrue(settingsUi.contains("Allow restricted settings"))
    }

    @Test
    fun m5_m6_studioTabsIsoExtrasAndWorkflowsPresent() {
        val requiredFiles = listOf(
            "scripts/guest-helpers/snapvm_guest_studio/tab_phonelink.c",
            "scripts/guest-helpers/snapvm_guest_studio/tab_ai.c",
            "scripts/guest-helpers/snapvm_guest_studio/tab_diag.c",
            "scripts/guest-helpers/iso_extras/START_HERE.CMD",
            "scripts/guest-helpers/iso_extras/AUTORUN.INF",
            "scripts/guest-helpers/iso_extras/README_SNAPDRIVERS.TXT",
            "scripts/guest-helpers/iso_extras/TOOLS/Install_Context_Menus.cmd",
            "scripts/guest-helpers/iso_extras/TOOLS/Ask_SnapAI.cmd",
            "scripts/guest-helpers/iso_extras/TOOLS/Fix_Old_Windows_TLS.cmd",
            "scripts/guest-helpers/iso_extras/TOOLS/Sync_Clock_From_Phone.cmd",
            "scripts/guest-helpers/iso_extras/TOOLS/SnapRescue.cmd",
            "scripts/guest-helpers/iso_extras/TOOLS/Mount_HostShare.cmd",
            "scripts/guest-helpers/iso_extras/TOOLS/Touch_Friendly_Setup.cmd",
            "scripts/guest-helpers/iso_extras/LINUX/install_snapvm_guest.sh"
        )
        for (rel in requiredFiles) {
            assertTrue("Missing $rel", repoFile(rel).exists())
        }

        val bench = repoFile("scripts/guest-helpers/snapvm_guest_studio/benchmark_d3d9.c").readText()
        assertTrue(bench.contains("Bench_OpenUfoTestWindow"))
        assertTrue(bench.contains("snapmark_last.ini"))
        assertTrue(bench.contains("FILE_FLAG_NO_BUFFERING"))

        val buildYml = repoFile(".github/workflows/build.yml").readText()
        assertTrue(buildYml.contains("snapvm-phase2-bundle-v11.2.0-full4-phase4-d3d11ahb-240hz-"))
        assertTrue(buildYml.contains("GEMINI_API_KEY: \${{ secrets.GEMINI_API_KEY }}"))
        assertTrue(buildYml.contains("scripts/guest-helpers/iso_extras"))

        val p2Yml = repoFile(".github/workflows/snapvm-native-phase2.yml").readText()
        assertTrue(p2Yml.contains("scripts/guest-helpers/iso_extras"))
        assertTrue(p2Yml.contains("assert b\"TOOLS\" in iso"))
        assertTrue(p2Yml.contains("assert b\"LINUX\" in iso"))
    }
}
