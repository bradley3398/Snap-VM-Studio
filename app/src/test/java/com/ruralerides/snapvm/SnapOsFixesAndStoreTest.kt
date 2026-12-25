package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.SnapLinuxSteamAndGamingEngine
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

        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.INFO,
            SnapLinuxContainerLogStore.detectSeverity("[CMD] WINEDEBUG=err+all,fixme-all,warn-all")
        )
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.INFO,
            SnapLinuxContainerLogStore.detectSeverity(
                "[SYSTEM] [WINE-ARM64EC-CXX-AUDIT] runtime=bionic_proton_11_x86_64 libc++_shared=[nativeLibDir:/lib/libc++_shared.so(1423696B,assignSym=false)] quarantined_libc++.so=[none]"
            )
        )
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.INFO,
            SnapLinuxContainerLogStore.detectSeverity(
                "** Message: 13:14:24.627: Unable to migrate old setting /backdrop/screen0/monitor1/brightness; monitor 1 is not currently attached"
            )
        )
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.ERROR,
            SnapLinuxContainerLogStore.detectSeverity("0024:err:module:import_dll Library foo.dll not found")
        )
        val mmapLine = "anon mmap error Out of memory, size 0x15800010000"
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.ERROR,
            SnapLinuxContainerLogStore.detectSeverity(mmapLine)
        )
        assertTrue(
            SnapLinuxContainerLogStore.diagnoseErrors(listOf(mmapLine)).any { it.code == "ELECTRON_VA_OOM" }
        )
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
        assertTrue(win11.contains("SnapOS-Panel-v3"))
        assertTrue("Win11 bottom bar must use S (p=10)", win11.contains("p=10;x=640;y=700"))
        assertTrue("12h clock format expected", win11.contains("%I:%M %p"))
        assertFalse("Right-edge anchor p=5 must never appear", win11.contains("p=5;x="))

        val classic24 = SnapLinuxPowerOsSuiteEngine.generateXfce4PanelXml(
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.CLASSIC_DESKTOP,
            screenWidth = 1920,
            screenHeight = 1080,
            use24HourClock = true
        )
        assertTrue("Classic bottom bar must use S (p=10)", classic24.contains("p=10;x=0;y=1060"))
        assertTrue("24h clock format expected", classic24.contains("%H:%M"))

        val macos = SnapLinuxPowerOsSuiteEngine.generateXfce4PanelXml(
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.MACOS_STYLE,
            screenWidth = 1280,
            screenHeight = 720,
            use24HourClock = true
        )
        assertTrue("Top bar must use NW (p=6)", macos.contains("p=6;x=0;y=0"))
        assertTrue("Bottom dock must use S (p=10)", macos.contains("p=10;x=640;y=700"))

        val ubuntu = SnapLinuxPowerOsSuiteEngine.generateXfce4PanelXml(
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.UBUNTU_LEFT_DOCK,
            screenWidth = 1280,
            screenHeight = 720,
            use24HourClock = false
        )
        assertTrue("Ubuntu top bar must use NW (p=6)", ubuntu.contains("p=6;x=0;y=0"))
        assertTrue("Ubuntu left dock must use W (p=8)", ubuntu.contains("p=8;x=0;y=360"))
        assertFalse("Ubuntu dock must never use SE right-edge anchor p=5", ubuntu.contains("p=5;x="))
    }

    @Test
    fun sanitizeXfcePanelXmlUpgradesLegacyRightEdgeAnchor() {
        val root = tempFolder.newFolder("legacy_rootfs")
        val xmlRel = "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-panel.xml"
        val xmlFile = File(root, xmlRel).apply { parentFile?.mkdirs() }
        xmlFile.writeText("<channel name=\"xfce4-panel\" version=\"1.0\"><property name=\"position\" type=\"string\" value=\"p=5;x=0;y=360\"/></channel>")

        val upgraded = SnapLinuxPowerOsSuiteEngine.sanitizeXfcePanelXmlIfNeeded(
            distroRoot = root,
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
            screenWidth = 1280,
            screenHeight = 720,
            use24HourClock = true
        )
        assertTrue("Legacy p=5 XML should be upgraded", upgraded)
        val after = xmlFile.readText()
        assertTrue(after.contains("SnapOS-Panel-v3"))
        assertTrue(after.contains("p=10;x=640;y=700"))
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

    @Test
    fun posixTzFallbackMatchesDeviceOffsetWhenZoneinfoMissingAndAllowsColonsInSessionScript() {
        val dec20UtcMs = 1797724800000L // 2026-12-20T00:00:00Z (winter standard time)
        val chicago = java.util.TimeZone.getTimeZone("America/Chicago")
        assertEquals("CST6", SnapLinuxContainerEngine.buildPosixTzString(chicago, dec20UtcMs))

        val kolkata = java.util.TimeZone.getTimeZone("Asia/Kolkata")
        assertEquals("IST-5:30", SnapLinuxContainerEngine.buildPosixTzString(kolkata, dec20UtcMs))

        val utc = java.util.TimeZone.getTimeZone("UTC")
        assertEquals("UTC0", SnapLinuxContainerEngine.buildPosixTzString(utc, dec20UtcMs))

        // Without /usr/share/zoneinfo/America/Chicago, resolveGuestTzExport falls back to POSIX CST6
        val minimalRoot = tempFolder.newFolder("minimal_tz_rootfs")
        val resolvedMinimal = SnapLinuxContainerEngine.resolveGuestTzExport(minimalRoot, "America/Chicago", dec20UtcMs)
        assertEquals("CST6", resolvedMinimal)
        assertTrue(File(minimalRoot, "etc/profile.d/snapvm_tz.sh").readText().contains("export TZ=\"CST6\""))

        // With /usr/share/zoneinfo/America/Chicago present, IANA name is exported directly
        val fullRoot = tempFolder.newFolder("full_tz_rootfs")
        File(fullRoot, "usr/share/zoneinfo/America/Chicago").apply {
            parentFile?.mkdirs()
            writeText("TZif2")
        }
        val resolvedFull = SnapLinuxContainerEngine.resolveGuestTzExport(fullRoot, "America/Chicago", dec20UtcMs)
        assertEquals("America/Chicago", resolvedFull)

        // Session script must accept colon POSIX TZ strings like IST-5:30 without reverting to UTC
        val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            timezoneId = "IST-5:30"
        )
        assertTrue("Session script must export IST-5:30", script.contains("export TZ=\"IST-5:30\""))
        assertTrue("Session script must launch dbus-run-session", script.contains("dbus-run-session"))
    }

    @Test
    fun snapOsIconThemeIncludesGeanyStockActionsAndSelfHealsWarmBootContainers() {
        val root = tempFolder.newFolder("icons_rootfs")
        assertTrue(
            "Warm-boot self-heal must install missing stock actions and widened CSS",
            SnapOsThemeAndBrandingEngine.ensureSnapOsIconActionsAndCssUpToDate(root)
        )
        assertFalse(
            "Second call should be a fast no-op",
            SnapOsThemeAndBrandingEngine.ensureSnapOsIconActionsAndCssUpToDate(root)
        )

        val indexTheme = File(root, "usr/share/icons/SnapOS-Icons/index.theme").readText()
        assertTrue(indexTheme.contains("scalable/actions"))
        assertTrue(indexTheme.contains("elementary-xfce"))
        assertTrue(indexTheme.contains("Tango"))

        val requiredGeanyIcons = listOf(
            "document-new", "document-open", "document-save", "document-revert",
            "go-previous", "go-next", "system-run", "edit-clear", "application-exit"
        )
        requiredGeanyIcons.forEach { iconName ->
            val svg = File(root, "usr/share/icons/SnapOS-Icons/scalable/actions/$iconName.svg")
            assertTrue("Missing SnapOS-Icons action SVG: $iconName", svg.isFile)
            assertTrue(svg.readText().contains("<svg"))
        }
    }

    @Test
    fun desktopConfigEnablesSingleClickAndLaunchersHaveNoSilentXi2Gate() {
        val root = tempFolder.newFolder("launchers_rootfs")
        val legacyDesktop = File(root, "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-desktop.xml").apply {
            parentFile?.mkdirs()
            writeText("<channel name=\"xfce4-desktop\" version=\"1.0\"><property name=\"monitorSnapVM-0\" type=\"empty\"/></channel>")
        }
        assertTrue(
            "Legacy xfce4-desktop.xml must upgrade to SnapOS-Desktop-v3",
            SnapLinuxPowerOsSuiteEngine.ensureSnapMonitorXfdesktopXmlIfNeeded(root)
        )
        val desktopXml = legacyDesktop.readText()
        assertTrue("Desktop icons must open on single tap", desktopXml.contains("<property name=\"single-click\" type=\"bool\" value=\"true\"/>"))
        assertTrue(desktopXml.contains("SnapOS-Desktop-v3"))

        SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(root)
        val settingsScript = File(root, "usr/local/bin/snapos-settings")
        val firefoxScript = File(root, "usr/local/bin/firefox")
        assertTrue(settingsScript.isFile)
        assertTrue(firefoxScript.isFile)
        val settingsBody = settingsScript.readText()
        assertFalse("snapos-settings must not gate GUI on broken HAS_XI2 check", settingsBody.contains("HAS_XI2"))
        assertTrue("snapos-settings must offer xfce4-settings-manager fallback", settingsBody.contains("xfce4-settings-manager"))
        assertTrue("snapos-settings must offer xfce4-terminal visible fallback", settingsBody.contains("xfce4-terminal"))
        assertTrue("firefox wrapper must offer visible xfce4-terminal install prompt", firefoxScript.readText().contains("xfce4-terminal"))

        // Verify valid POSIX /bin/sh syntax for both scripts
        listOf(settingsScript, firefoxScript).forEach { scriptFile ->
            val proc = ProcessBuilder("/bin/sh", "-n", scriptFile.absolutePath).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            assertEquals("POSIX /bin/sh -n failed for ${scriptFile.name}: $out", 0, proc.waitFor())
        }
    }

    @Test
    fun logStoreClassifiesGtkWarningsAsWarnAndDbusOomAsInfo() {
        val dbusLine = "dbus-daemon[21655]: writing oom_score_adj error: Permission denied"
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.INFO,
            SnapLinuxContainerLogStore.detectSeverity(dbusLine)
        )
        assertTrue(SnapLinuxDesktopSessionManager.isBenignDbusRlimitWarning(dbusLine))

        val geanyGtkWarn = "(geany:32200): Gtk-WARNING **: 00:08:30.607: Error loading theme icon 'document-new' for stock: Icon 'document-new' not present in theme SnapOS-Icons"
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.WARN,
            SnapLinuxContainerLogStore.detectSeverity(geanyGtkWarn)
        )
    }

    @Test
    fun panelLaunchersAlignOneToOneWithXfcePanelXmlAndAllWrapperScriptsPassPosixSyntax() {
        val root = tempFolder.newFolder("panel_align_rootfs")
        // Seed a stale mismatched launcher-2/snapshell.desktop (legacy bug) to verify Warm Boot purge
        val staleLauncher = File(root, "root/.config/xfce4/panel/launcher-2/snapshell.desktop").apply {
            parentFile?.mkdirs()
            writeText("[Desktop Entry]\nName=Stale\n")
        }
        assertTrue(staleLauncher.isFile)

        SnapOsThemeAndBrandingEngine.refreshSnapOsLaunchersAndScripts(root)
        SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(root)
        SnapLinuxSteamAndGamingEngine.writeProotSafeSteamLauncher(root, isAdrenoGpu = false)

        // Verify stale file was purged and every plugin-2..9 matches its exact launcher-N folder
        assertFalse("Stale mismatched snapshell.desktop in launcher-2 must be purged", staleLauncher.exists())
        val expectedPanelMap = mapOf(
            2 to "firefox.desktop",
            3 to "thunar.desktop",
            4 to "snapshell.desktop",
            5 to "mousepad.desktop",
            6 to "snapstore.desktop",
            7 to "steam-snapos.desktop",
            8 to "snapai.desktop",
            9 to "snapos-settings.desktop"
        )
        val panelXml = SnapLinuxPowerOsSuiteEngine.generateXfce4PanelXml(
            layout = SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.UBUNTU_LEFT_DOCK
        )
        expectedPanelMap.forEach { (pluginId, desktopName) ->
            assertTrue("xfce4-panel.xml plugin-$pluginId must reference $desktopName", panelXml.contains("plugin-$pluginId") && panelXml.contains(desktopName))
            val panelFile = File(root, "root/.config/xfce4/panel/launcher-$pluginId/$desktopName")
            assertTrue("Missing aligned panel launcher: ${panelFile.path}", panelFile.isFile)
            val appFile = File(root, "usr/share/applications/$desktopName")
            assertTrue("Missing /usr/share/applications/$desktopName", appFile.isFile)
            assertTrue("Launcher $desktopName must use absolute /usr/local/bin Exec path", panelFile.readText().contains("Exec=/usr/local/bin/"))
            assertFalse("Launcher $desktopName must not contain broken single-quoted sh -c", panelFile.readText().contains("sh -c '"))
        }

        // Verify all wrapper scripts exist and pass POSIX /bin/sh -n syntax check
        val wrapperNames = listOf(
            "snap-files", "snap-shell", "snap-editor", "snap-store-gui",
            "snap-ai-gui", "snap-steam", "exo-open", "snapos-settings", "firefox"
        )
        wrapperNames.forEach { scriptName ->
            val f = File(root, "usr/local/bin/$scriptName")
            assertTrue("Missing wrapper script /usr/local/bin/$scriptName", f.isFile)
            val proc = ProcessBuilder("/bin/sh", "-n", f.absolutePath).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            assertEquals("POSIX /bin/sh -n failed for $scriptName: $out", 0, proc.waitFor())
        }

        // Verify snap-desktop-session.sh exports GDK_CORE_DEVICE_EVENTS=1 and /usr/local/bin in PATH
        val sessionScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertTrue("Session script must export GDK_CORE_DEVICE_EVENTS=1 for GTK3 Core X11 clicks", sessionScript.contains("export GDK_CORE_DEVICE_EVENTS=\"1\""))
        assertTrue("Session script must prepend /usr/local/bin to PATH", sessionScript.contains("export PATH=\"/usr/local/bin:"))
        assertTrue("Session script must chmod 0755 desktop & panel launchers", sessionScript.contains("chmod 0755 /root/Desktop/*.desktop"))
    }

    @Test
    fun desktopSessionProvidesLiveSystemDbusAndCompactXfcePanelArrowButtonCss() {
        val sessionScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertTrue(
            "Desktop session script must launch a PRoot-safe system dbus-daemon on /run/dbus/system_bus_socket",
            sessionScript.contains("/run/dbus/system_bus_socket") &&
                sessionScript.contains("dbus-daemon --config-file=/tmp/snapvm-system-dbus.conf")
        )
        assertTrue(
            "Desktop session script must export DBUS_SYSTEM_BUS_ADDRESS",
            sessionScript.contains("export DBUS_SYSTEM_BUS_ADDRESS=")
        )
        val scriptFile = tempFolder.newFile("snapvm_desktop_session_check.sh")
        scriptFile.writeText(sessionScript)
        val proc = ProcessBuilder("/bin/sh", "-n", scriptFile.absolutePath).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        assertEquals("Generated desktop session script must pass POSIX /bin/sh -n: $out", 0, proc.waitFor())

        // Existing warm-boot container with old GTK3 CSS (lacking .xfce4-panel button rule) must self-heal
        val root = tempFolder.newFolder("panel_css_rootfs")
        File(root, "usr/share/icons/SnapOS-Icons/scalable/actions/document-new.svg").apply {
            parentFile?.mkdirs()
            writeText("<svg/>")
        }
        val userGtk3 = File(root, "root/.config/gtk-3.0/gtk.css").apply {
            parentFile?.mkdirs()
            writeText("/* Legacy CSS */\nXfdesktopIconView { -XfdesktopIconView-cell-text-width-proportion: 3.6; }\nbutton { padding: 4px 10px; border: 1px solid #1E293B; }\n")
        }
        assertTrue(
            "Warm-boot self-heal must upgrade legacy GTK CSS missing .xfce4-panel button rules",
            SnapOsThemeAndBrandingEngine.ensureSnapOsIconActionsAndCssUpToDate(root)
        )
        val upgradedCss = userGtk3.readText()
        assertTrue("Upgraded CSS must contain .xfce4-panel button rule", upgradedCss.contains(".xfce4-panel button"))
        assertTrue("Upgraded CSS must keep panel button padding compact (0px 2px)", upgradedCss.contains("padding: 0px 2px;"))
        assertTrue("Upgraded CSS must clear min-width for XfceArrowButton", upgradedCss.contains("min-width: 0px;"))
        assertFalse(
            "Second self-heal pass should be a fast no-op",
            SnapOsThemeAndBrandingEngine.ensureSnapOsIconActionsAndCssUpToDate(root)
        )
    }

    @Test
    fun desktopSessionHardensWmDiagnosticsDisablesSessionManagerAndA11yBus() {
        val sessionScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertTrue("xfsettingsd must disable SM client", sessionScript.contains("xfsettingsd --sm-client-disable"))
        assertTrue("xfce4-panel must disable SM client", sessionScript.contains("xfce4-panel --disable-wm-check --sm-client-disable"))
        assertTrue("xfdesktop must disable SM client", sessionScript.contains("xfdesktop --disable-wm-check --sm-client-disable"))
        assertTrue("org.a11y.Bus must be masked to match NO_AT_BRIDGE=1", sessionScript.contains("org.a11y.Bus"))
        assertTrue("xfwm4 stderr/stdout must be captured to /tmp/xfwm4.log", sessionScript.contains("xfwm4 --compositor=off --replace >/tmp/xfwm4.log 2>&1 &"))
        assertTrue("openbox fallback must be wired when xfwm4 exits early", sessionScript.contains("openbox --replace &"))
        assertTrue("XFCE helpers.rc must route WebBrowser to custom-WebBrowser", sessionScript.contains("WebBrowser=custom-WebBrowser"))
        assertTrue("custom-WebBrowser.desktop must invoke /usr/local/bin/firefox", sessionScript.contains("X-XFCE-Commands=/usr/local/bin/firefox"))

        val scriptFile = tempFolder.newFile("snapvm_wm_hardening_check.sh")
        scriptFile.writeText(sessionScript)
        val proc = ProcessBuilder("/bin/sh", "-n", scriptFile.absolutePath).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        assertEquals("Desktop session script failed /bin/sh -n: $out", 0, proc.waitFor())
    }

    @Test
    fun firefoxWrapperDetectsSnapStubAndShellEditorUseDisableServer() {
        val root = tempFolder.newFolder("wrappers_v2_rootfs")
        SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(root)

        val firefoxFile = File(root, "usr/local/bin/firefox")
        val shellFile = File(root, "usr/local/bin/snap-shell")
        val editorFile = File(root, "usr/local/bin/snap-editor")
        val xwwwFile = File(root, "usr/local/bin/x-www-browser")
        val wwwFile = File(root, "usr/local/bin/www-browser")
        val logoutFile = File(root, "usr/local/bin/xfce4-session-logout")

        assertTrue("x-www-browser wrapper must exist", xwwwFile.isFile)
        assertTrue("x-www-browser must delegate to /usr/local/bin/firefox", xwwwFile.readText().contains("/usr/local/bin/firefox"))
        assertTrue("www-browser wrapper must exist", wwwFile.isFile)
        assertTrue("xfce4-session-logout wrapper must exist", logoutFile.isFile)
        assertTrue("xfce4-session-logout must cleanly stop XFCE components", logoutFile.readText().contains("xfce4-panel") && logoutFile.readText().contains("xfwm4"))

        val ffText = firefoxFile.readText()
        assertTrue("firefox wrapper must detect Ubuntu snap stub", ffText.contains("is_snap_stub"))
        assertTrue("firefox wrapper must configure nosnap.pref", ffText.contains("nosnap.pref"))
        assertTrue("firefox wrapper must reference Mozilla PPA for native .deb Firefox", ffText.contains("ppa:mozillateam/ppa"))
        assertTrue("firefox wrapper must write standalone installer script", ffText.contains("/tmp/snap-install-browser.sh"))
        assertTrue("firefox wrapper must launch xfce4-terminal with --disable-server", ffText.contains("xfce4-terminal --disable-server"))

        assertTrue("snap-shell must pass --disable-server to xfce4-terminal", shellFile.readText().contains("xfce4-terminal --disable-server"))
        assertTrue("snap-editor must pass --disable-server to mousepad", editorFile.readText().contains("mousepad --disable-server"))
        assertTrue("snap-editor must pass --disable-server to xfce4-terminal", editorFile.readText().contains("xfce4-terminal --disable-server"))

        listOf(firefoxFile, shellFile, editorFile, xwwwFile, wwwFile, logoutFile).forEach { f ->
            val proc = ProcessBuilder("/bin/sh", "-n", f.absolutePath).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            assertEquals("POSIX /bin/sh -n failed for ${f.name}: $out", 0, proc.waitFor())
        }

        // Execute the exact is_snap_stub function against a simulated Ubuntu 24.04 snap stub and a non-stub binary
        val snapStub = tempFolder.newFile("fake_ubuntu_firefox_stub").apply {
            writeText("#!/bin/sh\necho \"Command '/usr/bin/firefox' requires the firefox snap to be installed.\"\nexit 1\n")
            setExecutable(true)
        }
        val realBin = tempFolder.newFile("fake_real_firefox").apply {
            writeText("#!/bin/sh\nexit 0\n")
            setExecutable(true)
        }
        val fnBlock = ffText.substringAfter("is_snap_stub() {").substringBefore("\n}")
        val probeScript = "is_snap_stub() {\n$fnBlock\n}\n" +
            "if is_snap_stub '${snapStub.absolutePath}'; then echo STUB_YES; else echo STUB_NO; fi\n" +
            "if is_snap_stub '${realBin.absolutePath}'; then echo REAL_STUB_YES; else echo REAL_STUB_NO; fi\n"
        val probeProc = ProcessBuilder("/bin/sh", "-c", probeScript).redirectErrorStream(true).start()
        val probeOut = probeProc.inputStream.bufferedReader().readText()
        assertEquals(0, probeProc.waitFor())
        assertTrue("Expected fake Ubuntu snap stub to be detected: $probeOut", probeOut.contains("STUB_YES"))
        assertTrue("Expected non-stub executable to NOT be skipped: $probeOut", probeOut.contains("REAL_STUB_NO"))
    }
}



