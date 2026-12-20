package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapStoreAndAppHubEngine
import com.ruralerides.snapvm.engine.TouchInputCalibration
import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SnapOsFixesAndStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun dbusOomScoreAdjPermissionDeniedIsInfoNotError() {
        val sampleLines = listOf(
            "dbus-daemon[21655]: writing oom_score_adj error: Permission denied",
            "dbus-daemon[21671]: writing oom_score_adj error: Permission denied",
            "dbus-daemon[21687]: failed to set fd limit: Operation not permitted"
        )
        sampleLines.forEach { line ->
            val sev = SnapLinuxContainerLogStore.detectSeverity(line)
            assertEquals("Expected INFO for '$line'", SnapLinuxContainerLogStore.LogSeverity.INFO, sev)
        }
        val realErr = SnapLinuxContainerLogStore.detectSeverity("FATAL: Segmentation fault in desktop")
        assertEquals(SnapLinuxContainerLogStore.LogSeverity.ERROR, realErr)
    }

    @Test
    fun desktopSessionScriptGuardsDbusAndExportsDeviceTimezoneWithoutDoubleScaling() {
        val script1x = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            dpi = 120,
            scaleFactor = 1.25f,
            timezoneId = "America/Chicago"
        )
        assertTrue("Script must guard dbus-run-session", script1x.contains("DBUS_SESSION_BUS_ADDRESS"))
        assertTrue("Script must silence DBUS_VERBOSE", script1x.contains("DBUS_VERBOSE"))
        assertTrue("Script must export requested TZ", script1x.contains("America/Chicago"))
        assertTrue("At 1.25x scale GDK_DPI_SCALE should be 1.000", script1x.contains("1.000"))

        val script2x = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            dpi = 192,
            scaleFactor = 2.0f,
            timezoneId = "../evil"
        )
        assertTrue("At 2.0x scale GDK_DPI_SCALE must invert integer GDK_SCALE to 0.500", script2x.contains("0.500"))
        assertFalse("Path traversal TZ must be rejected", script2x.contains("../evil"))
        assertTrue("Invalid TZ falls back to UTC", script2x.contains("\"UTC\""))
    }

    @Test
    fun syncGuestTimezoneWritesEtcTimezoneAndRejectsTraversal() {
        val root = tempFolder.newFolder("rootfs")
        val written = SnapLinuxContainerEngine.syncGuestTimezoneToDevice(root, "America/New_York")
        assertEquals("America/New_York", written)
        val tzFile = File(root, "etc/timezone")
        assertTrue(tzFile.isFile)
        assertEquals("America/New_York\n", tzFile.readText())

        val fallback = SnapLinuxContainerEngine.syncGuestTimezoneToDevice(root, "../../etc/passwd")
        assertEquals("UTC", fallback)
        assertEquals("UTC\n", tzFile.readText())
    }

    @Test
    fun xfcePanelXmlUsesOfficialPositionsAndMatchesDeviceClockFormat() {
        val win11 = SnapLinuxPowerOsSuiteEngine.generateXfce4PanelXml(
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
            screenWidth = 1280,
            screenHeight = 720,
            use24HourClock = false
        )
        assertTrue(win11.contains("SnapOS-Panel-v2"))
        assertTrue("Win11 bottom bar must use S (p=11)", win11.contains("p=11;x=640;y=700"))
        assertTrue("12h clock format expected", win11.contains("%I:%M %p"))
        assertFalse("Legacy East anchor p=8 must never appear", win11.contains("p=8;x="))

        val classic24 = SnapLinuxPowerOsSuiteEngine.generateXfce4PanelXml(
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.CLASSIC_DESKTOP,
            screenWidth = 1920,
            screenHeight = 1080,
            use24HourClock = true
        )
        assertTrue("Classic bottom-left bar must use SW_H (p=10)", classic24.contains("p=10;x=0;y=1060"))
        assertTrue("24h clock format expected", classic24.contains("%H:%M"))

        val macos = SnapLinuxPowerOsSuiteEngine.generateXfce4PanelXml(
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.MACOS_STYLE,
            screenWidth = 1280,
            screenHeight = 720,
            use24HourClock = true
        )
        assertTrue("Top bar must use N (p=2)", macos.contains("p=2;x=640;y=0"))
        assertTrue("Bottom dock must use S (p=11)", macos.contains("p=11;x=640;y=700"))

        val ubuntu = SnapLinuxPowerOsSuiteEngine.generateXfce4PanelXml(
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.UBUNTU_LEFT_DOCK,
            screenWidth = 1280,
            screenHeight = 720,
            use24HourClock = false
        )
        assertTrue("Ubuntu top bar must use N (p=2)", ubuntu.contains("p=2;x=640;y=0"))
        assertTrue("Ubuntu left dock must use W (p=5)", ubuntu.contains("p=5;x=0;y=360"))
    }

    @Test
    fun sanitizeXfcePanelXmlUpgradesLegacyRightEdgeAnchor() {
        val root = tempFolder.newFolder("legacy_rootfs")
        val xmlRel = "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-panel.xml"
        val xmlFile = File(root, xmlRel).apply { parentFile?.mkdirs() }
        xmlFile.writeText("<channel name=\"xfce4-panel\" version=\"1.0\"><property name=\"position\" type=\"string\" value=\"p=8;x=640;y=700\"/></channel>")

        val upgraded = SnapLinuxPowerOsSuiteEngine.sanitizeXfcePanelXmlIfNeeded(
            distroRoot = root,
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
            screenWidth = 1280,
            screenHeight = 720,
            use24HourClock = true
        )
        assertTrue("Legacy p=8 XML should be upgraded", upgraded)
        val after = xmlFile.readText()
        assertTrue(after.contains("SnapOS-Panel-v2"))
        assertTrue(after.contains("p=11;x=640;y=700"))
        assertTrue(after.contains("%H:%M"))
    }

    @Test
    fun themeSuiteWritesDesktopIconLabelCssPreventingTruncation() {
        val root = tempFolder.newFolder("theme_rootfs")
        SnapOsThemeAndBrandingEngine.injectSnapLinuxDesktopThemeSuite(
            distroRoot = root,
            use24HourClock = true
        )
        val gtkCss = File(root, "root/.config/gtk-3.0/gtk.css")
        assertTrue("gtk.css must be created", gtkCss.isFile)
        val content = gtkCss.readText()
        assertTrue("Must widen icon labels", content.contains("cell-text-width-proportion"))
        assertTrue("Must disable icon label ellipsize", content.contains("ellipsize-icon-labels"))

        val panelXml = File(root, "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-panel.xml")
        assertTrue(panelXml.isFile)
        assertTrue(panelXml.readText().contains("%H:%M"))
    }

    @Test
    fun expandedSnapStorePreservesLegacyIdsAndValidatesSearchAndCustomPackages() {
        assertTrue("Expected at least 10 stacks", SnapStoreAndAppHubEngine.SNAPDEV_STACKS.size >= 10)
        assertTrue("Expected at least 60 curated apps", SnapStoreAndAppHubEngine.CURATED_LINUX_APPS.size >= 60)

        // Preserve existing contract IDs
        assertTrue(SnapStoreAndAppHubEngine.SNAPDEV_STACKS.any { it.id == "python_ai" })
        assertTrue(SnapStoreAndAppHubEngine.CURATED_LINUX_APPS.any { it.id == "retroarch" })
        assertTrue(SnapStoreAndAppHubEngine.CURATED_LINUX_APPS.any { it.id == "steam_box64" })

        // Verify unique IDs across catalog
        val appIds = SnapStoreAndAppHubEngine.CURATED_LINUX_APPS.map { it.id }
        assertEquals("App IDs must be unique", appIds.size, appIds.distinct().size)
        val stackIds = SnapStoreAndAppHubEngine.SNAPDEV_STACKS.map { it.id }
        assertEquals("Stack IDs must be unique", stackIds.size, stackIds.distinct().size)

        // Filter & search
        val gamingHits = SnapStoreAndAppHubEngine.filterCuratedApps("psp", "Gaming")
        assertTrue(gamingHits.any { it.id == "ppsspp" })
        val devStackHits = SnapStoreAndAppHubEngine.filterDevStacks("ffmpeg")
        assertTrue(devStackHits.any { it.id == "creator_media" })

        // Custom package validation rejects flags, paths, and shell injection
        val parsed = SnapStoreAndAppHubEngine.parseCustomPackageNames("curl, git; -y \$(evil) `id` /etc/passwd vim+ gtk3.0")
        assertEquals(listOf("curl", "git", "vim+", "gtk3.0"), parsed)
    }

    @Test
    fun aspectFitCoordinateMappingClampsLetterboxAndStaysAccurate() {
        // 1280x720 (16:9) inside 1000x1000 square canvas -> centered vertical band [218.75..781.25]
        val (topLeftX, topLeftY) = TouchInputCalibration.mapCanvasPointToFramebuffer(
            touchX = 0f,
            touchY = 0f,
            canvasWidth = 1000f,
            canvasHeight = 1000f,
            fbWidth = 1280,
            fbHeight = 720,
            scalingMode = ResolutionScalingMode.FIT_ASPECT
        )
        assertEquals(0, topLeftX)
        assertEquals(0, topLeftY)

        val (midX, midY) = TouchInputCalibration.mapCanvasPointToFramebuffer(
            touchX = 500f,
            touchY = 500f,
            canvasWidth = 1000f,
            canvasHeight = 1000f,
            fbWidth = 1280,
            fbHeight = 720,
            scalingMode = ResolutionScalingMode.FIT_ASPECT
        )
        assertTrue("Center X near 640", midX in 638..642)
        assertTrue("Center Y near 360", midY in 358..362)

        val (botRightX, botRightY) = TouchInputCalibration.mapCanvasPointToFramebuffer(
            touchX = 1000f,
            touchY = 1000f,
            canvasWidth = 1000f,
            canvasHeight = 1000f,
            fbWidth = 1280,
            fbHeight = 720,
            scalingMode = ResolutionScalingMode.FIT_ASPECT
        )
        assertEquals(1279, botRightX)
        assertEquals(719, botRightY)
    }
}
