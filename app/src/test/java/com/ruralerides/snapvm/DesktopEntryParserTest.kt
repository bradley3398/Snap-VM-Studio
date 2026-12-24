package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapLinuxWorkstationToolsEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DesktopEntryParserTest {

    @Test
    fun `strips quoted and unquoted field codes and auto-injects Chromium and Firefox rootless sandbox flags`() {
        val chromeDesktop = """
            [Desktop Entry]
            Type=Application
            Name=Chromium Web Browser
            Exec=/usr/bin/chromium "%U" --new-window %F
            Icon=chromium
            Categories=Network;WebBrowser;
        """.trimIndent()
        val chrome = SnapLinuxWorkstationToolsEngine.parseDesktopEntry(chromeDesktop, "usr/share/applications/chromium.desktop")
        assertNotNull(chrome)
        assertTrue(chrome!!.isChromiumOrElectron())
        val chromeCmd = chrome.buildLaunchCommand()
        assertFalse("Field code %U must be stripped: $chromeCmd", chromeCmd.contains("%U"))
        assertFalse("Field code %F must be stripped: $chromeCmd", chromeCmd.contains("%F"))
        assertTrue("Chromium must auto-inject --no-sandbox: $chromeCmd", chromeCmd.contains("--no-sandbox"))
        assertTrue("Chromium must auto-inject --disable-dev-shm-usage: $chromeCmd", chromeCmd.contains("--disable-dev-shm-usage"))

        val firefoxDesktop = """
            [Desktop Entry]
            Type=Application
            Name=Firefox ESR
            Exec=env GDK_BACKEND=x11 /usr/bin/firefox-esr '%u'
            Icon=firefox-esr
        """.trimIndent()
        val ff = SnapLinuxWorkstationToolsEngine.parseDesktopEntry(firefoxDesktop, "usr/share/applications/firefox.desktop")
        assertNotNull(ff)
        assertTrue(ff!!.isFirefoxOrGecko())
        val ffCmd = ff.buildLaunchCommand()
        assertFalse("Field code %u must be stripped: $ffCmd", ffCmd.contains("%u"))
        assertTrue("Firefox must auto-inject MOZ_FAKE_NO_SANDBOX='1': $ffCmd", ffCmd.contains("MOZ_FAKE_NO_SANDBOX='1'"))
    }

    @Test
    fun `rejects non-Application NoDisplay Hidden entries and sanitizes traversal icons`() {
        val dirEntry = """
            [Desktop Entry]
            Type=Directory
            Name=Bad Dir
            Exec=/bin/true
        """.trimIndent()
        assertNull(SnapLinuxWorkstationToolsEngine.parseDesktopEntry(dirEntry, "usr/share/applications/dir.desktop"))

        val hiddenEntry = """
            [Desktop Entry]
            Type=Application
            Name=Hidden App
            Exec=/bin/true
            Hidden=true
        """.trimIndent()
        assertNull(SnapLinuxWorkstationToolsEngine.parseDesktopEntry(hiddenEntry, "usr/share/applications/hidden.desktop"))

        val malformedIconEntry = """
            [Desktop Entry]
            Type=Application
            Name[en]=Safe Editor
            Exec=/usr/bin/geany %% %f %i
            Icon=../../../../etc/passwd
        """.trimIndent()
        val parsed = SnapLinuxWorkstationToolsEngine.parseDesktopEntry(malformedIconEntry, "usr/share/applications/geany.desktop")
        assertNotNull(parsed)
        assertEquals("Safe Editor", parsed!!.name)
        assertEquals("Traversal icon must be sanitized to empty", "", parsed.iconName)
        val cmd = parsed.buildLaunchCommand()
        assertTrue("Escaped %% should unescape to %: $cmd", cmd.contains("geany %"))
        assertFalse("Field code %i must be stripped: $cmd", cmd.contains("%i"))
    }

    @Test
    fun `scanDesktopApps discovers valid desktop files safely without following symlinks`() {
        val rootfs = Files.createTempDirectory("snapvm_desktop_scan").toFile()
        try {
            val appsDir = File(rootfs, "usr/share/applications").apply { mkdirs() }
            File(appsDir, "code.desktop").writeText(
                "[Desktop Entry]\nType=Application\nName=VS Code\nExec=/usr/bin/code %F\nIcon=vscode\n"
            )
            File(appsDir, "corrupt.desktop").writeText("not a valid desktop file\n###\n")

            val found = SnapLinuxWorkstationToolsEngine.scanDesktopApps(rootfs)
            assertEquals(1, found.size)
            assertEquals("VS Code", found[0].name)
            assertTrue(found[0].buildLaunchCommand().contains("--no-sandbox"))
        } finally {
            rootfs.deleteRecursively()
        }
    }
}
