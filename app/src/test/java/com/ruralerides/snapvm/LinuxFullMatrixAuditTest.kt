package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.SnapLinuxSteamAndGamingEngine
import com.ruralerides.snapvm.engine.SnapLinuxWorkstationToolsEngine
import com.ruralerides.snapvm.engine.WinlatorXServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.net.Socket

/**
 * Proactive Full-Matrix Linux Audit Test Suite.
 *
 * Verifies every supported distro x every supported DesktopGuiProfile,
 * all PRoot-safe wrappers & distro-stub guards, system file integrity,
 * nested Wayland + Single-App Rootless Mode, `.desktop` launcher validity,
 * POSIX `/bin/sh -n` syntax, and X11 keymap/modifier state bitmask delivery.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LinuxFullMatrixAuditTest {

    private fun assertShSyntaxOk(label: String, script: String) {
        assertFalse("$label must use Unix LF only (no CRLF)", script.contains("\r"))
        val tmp = Files.createTempFile("snap_sh_audit_", ".sh").toFile()
        try {
            tmp.writeText(script, Charsets.UTF_8)
            val proc = ProcessBuilder("/bin/sh", "-n", tmp.absolutePath)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            assertEquals("POSIX sh -n failed for $label:\n$out", 0, code)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `Every distro x every desktop profile generates valid POSIX install scripts with XKB and cache hooks`() {
        val distros = SnapLinuxContainerEngine.DISTRO_CATALOG
        val profiles = SnapLinuxContainerEngine.DesktopGuiProfile.entries
        assertTrue("Expected at least 6 distros in catalog", distros.size >= 6)
        assertTrue("Expected at least 6 desktop profiles", profiles.size >= 6)

        var checked = 0
        for (distro in distros) {
            for (profile in profiles) {
                val script = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
                    distroId = distro.id,
                    pm = distro.pkgManager,
                    desktopProfile = profile,
                    includeTier2 = true
                )
                assertShSyntaxOk("${distro.id} x ${profile.id}", script)
                assertTrue(
                    "${distro.id} x ${profile.id} must rebuild fontconfig cache",
                    script.contains("fc-cache -f")
                )
                assertTrue(
                    "${distro.id} x ${profile.id} must refresh desktop database",
                    script.contains("update-desktop-database")
                )
                // Qt-based DEs must include xkb data in Tier 1
                if (profile == SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4 ||
                    profile == SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA
                ) {
                    val t1 = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(profile, distro.pkgManager)
                    assertTrue(
                        "${distro.id} x ${profile.id} Tier 1 must include xkb-data/xkeyboard-config",
                        t1.contains("xkb-data") || t1.contains("xkeyboard-config")
                    )
                }
                checked++
            }
        }
        assertEquals(distros.size * profiles.size, checked)
    }

    @Test
    fun `Every desktop profile session script exports XKB, XDG, sandbox, and display invariants`() {
        val profiles = SnapLinuxContainerEngine.DesktopGuiProfile.entries
        for (profile in profiles) {
            for (safeMode in listOf(false, true)) {
                val cfg = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                    containerId = "audit_${profile.id}",
                    name = profile.label,
                    distroId = "debian_13",
                    desktopProfileId = profile.id,
                    safeModeForced = safeMode
                )
                val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                    desktopProfile = profile,
                    config = cfg,
                    isAdrenoGpu = false,
                    displayNumber = 10
                )
                assertShSyntaxOk("session_${profile.id}_safe_$safeMode", script)
                assertTrue(script.contains("export DISPLAY=\"127.0.0.1:10\""))
                assertTrue(script.contains("export XDG_RUNTIME_DIR=\"/tmp/runtime-root\""))
                assertTrue(script.contains("export XDG_DATA_DIRS=\"/root/.local/share:/usr/local/share:/usr/share\""))
                assertTrue(script.contains("export QT_XKB_CONFIG_ROOT=\"/usr/share/X11/xkb\""))
                assertTrue(script.contains("export XKB_CONFIG_ROOT=\"/usr/share/X11/xkb\""))
                assertTrue(script.contains("export QT_QPA_PLATFORM=\"xcb\""))
                assertTrue(script.contains("export QT_XCB_NO_XI2=\"1\""))
                assertTrue(script.contains("export GDK_BACKEND=\"x11\""))
                assertTrue(script.contains("export GDK_CORE_DEVICE_EVENTS=\"1\""))
                assertTrue(script.contains("export SDL_VIDEODRIVER=\"x11\""))
                assertTrue(script.contains("export MOZ_ENABLE_WAYLAND=\"0\""))
                assertTrue(script.contains("export MOZ_DISABLE_CONTENT_SANDBOX=\"1\""))
                assertTrue(script.contains("export ELECTRON_DISABLE_SANDBOX=\"1\""))
                assertTrue(script.contains("chmod 1777 /tmp /var/tmp /dev/shm"))
                assertTrue(script.contains("chmod 0700 /tmp/runtime-root"))
                assertFalse("Must never use bash /dev/tcp in /bin/sh session script", script.contains("/dev/tcp"))
            }
        }
    }

    @Test
    fun `Every PRoot wrapper script and desktop shortcut passes sh -n and resolves cleanly`() {
        val root = Files.createTempDirectory("snap_matrix_wrappers_").toFile()
        try {
            SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(root, apiPort = 9090, apiToken = "tok123")
            SnapLinuxSteamAndGamingEngine.writeProotSafeSteamLauncher(root, isAdrenoGpu = false, enableMangoHud = false)

            val expectedWrappers = listOf(
                "snap-svc", "firefox", "chromium", "chromium-browser", "sensible-browser",
                "x-www-browser", "www-browser", "xdg-open", "snap-xdg-open",
                "snap", "systemctl", "loginctl", "pkexec", "gksudo",
                "xflock4", "xdg-screensaver",
                "snap-session-logout", "xfce4-session-logout", "lxqt-leave", "mate-session-save",
                "snapos-settings", "snap-files", "snap-shell", "snap-editor",
                "snap-store-gui", "snap-ai-gui", "snap-boot-check", "snap-webapp",
                "snap-notify", "snap-clip", "snap-tts", "snap-print-pdf",
                "snap-gif-record", "snap-clean-cache", "snap-gamemode", "exo-open", "snap-steam"
            )
            for (name in expectedWrappers) {
                val f = File(root, "usr/local/bin/$name")
                assertTrue("Missing wrapper /usr/local/bin/$name", f.isFile)
                val body = f.readText(Charsets.UTF_8)
                assertShSyntaxOk("wrapper:$name", body)
                assertFalse("Wrapper $name must not use bash-only /dev/tcp", body.contains("/dev/tcp"))
                assertFalse("Wrapper $name must not default to :0 display", body.contains("DISPLAY:-127.0.0.1:0"))
            }

            // XFCE helper default must point to PRoot-safe /usr/local/bin/firefox
            val helpersRc = File(root, "root/.config/xfce4/helpers.rc")
            assertTrue(helpersRc.isFile)
            assertTrue(helpersRc.readText().contains("WebBrowser=custom-WebBrowser"))
            val helperDesktop = File(root, "root/.local/share/xfce4/helpers/custom-WebBrowser.desktop")
            assertTrue(helperDesktop.isFile)
            assertTrue(helperDesktop.readText().contains("/usr/local/bin/firefox"))

            // Every written .desktop launcher must have valid Exec= pointing to an existing /usr/local/bin wrapper
            val desktopFiles = buildList {
                File(root, "usr/share/applications").listFiles()?.filter { it.extension == "desktop" }?.let(::addAll)
                File(root, "root/Desktop").listFiles()?.filter { it.extension == "desktop" }?.let(::addAll)
            }
            assertTrue("Expected desktop shortcuts", desktopFiles.size >= 8)
            for (df in desktopFiles) {
                val text = df.readText(Charsets.UTF_8)
                val execLine = text.lineSequence().firstOrNull { it.startsWith("Exec=") }
                val iconLine = text.lineSequence().firstOrNull { it.startsWith("Icon=") }
                assertTrue("${df.name} missing Exec=", !execLine.isNullOrBlank())
                assertTrue("${df.name} missing Icon=", !iconLine.isNullOrBlank())
                val bin = execLine!!.removePrefix("Exec=").trim().substringBefore(' ')
                if (bin.startsWith("/usr/local/bin/")) {
                    val target = File(root, bin.removePrefix("/"))
                    assertTrue("${df.name} references missing target $bin", target.isFile)
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `Hardened guest environment generates complete system files across every distro`() {
        for (distro in SnapLinuxContainerEngine.DISTRO_CATALOG) {
            val root = Files.createTempDirectory("snap_env_${distro.id}_").toFile()
            try {
                SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                    distroRoot = root,
                    distroId = distro.id,
                    pkgManager = distro.pkgManager,
                    liveDnsServers = listOf("1.1.1.1")
                )
                assertTrue("etc/resolv.conf missing for ${distro.id}", File(root, "etc/resolv.conf").readText().contains("nameserver 1.1.1.1"))
                assertTrue("etc/hosts missing for ${distro.id}", File(root, "etc/hosts").readText().contains("127.0.0.1"))
                assertTrue("etc/nsswitch.conf missing for ${distro.id}", File(root, "etc/nsswitch.conf").readText().contains("hosts: files dns"))
                assertTrue("etc/passwd missing for ${distro.id}", File(root, "etc/passwd").readText().contains("root:x:0:0:"))
                assertTrue("etc/group missing for ${distro.id}", File(root, "etc/group").readText().contains("root:x:0:"))
                assertTrue("etc/mtab missing for ${distro.id}", File(root, "etc/mtab").isFile)
                assertTrue("etc/machine-id missing for ${distro.id}", File(root, "etc/machine-id").readText().trim().length == 32)
                assertTrue("var/lib/dbus/machine-id missing for ${distro.id}", File(root, "var/lib/dbus/machine-id").isFile)
                assertTrue("etc/timezone missing for ${distro.id}", File(root, "etc/timezone").isFile)
                assertTrue("tmp/runtime-root missing for ${distro.id}", File(root, "tmp/runtime-root").isDirectory)
                val mime = File(root, "root/.config/mimeapps.list")
                assertTrue("mimeapps.list missing for ${distro.id}", mime.isFile)
                assertTrue(mime.readText().contains("x-scheme-handler/https=firefox.desktop"))

                if (distro.pkgManager == SnapLinuxContainerEngine.PackageManagerKind.APT) {
                    val src = File(root, "etc/apt/sources.list").readText()
                    if (distro.id.contains("ubuntu")) {
                        assertTrue("${distro.id} must use ports.ubuntu.com", src.contains("ports.ubuntu.com"))
                        assertFalse("${distro.id} must never use archive.ubuntu.com", src.contains("archive.ubuntu.com"))
                    }
                    assertTrue("${distro.id} missing policy-rc.d", File(root, "usr/sbin/policy-rc.d").isFile)
                }
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun `Single-App Rootless Mode and nested Wayland export toolkit XKB env and guard Snap stubs`() {
        val ffEntry = SnapLinuxWorkstationToolsEngine.DesktopAppEntry(
            id = "firefox",
            name = "Firefox",
            execRaw = "/usr/bin/firefox %u",
            iconName = "firefox",
            categories = listOf("Network"),
            isTerminal = false,
            desktopFileRelativePath = "usr/share/applications/firefox.desktop"
        )
        val ffCmd = ffEntry.buildLaunchCommand(displayEnv = "127.0.0.1:12")
        assertTrue("Must rewrite /usr/bin/firefox snap stub path to /usr/local/bin/firefox", ffCmd.contains("exec /usr/local/bin/firefox"))
        assertTrue(ffCmd.contains("QT_XKB_CONFIG_ROOT='/usr/share/X11/xkb'"))
        assertTrue(ffCmd.contains("QT_XCB_NO_XI2='1'"))
        assertTrue(ffCmd.contains("XKB_CONFIG_ROOT='/usr/share/X11/xkb'"))
        assertTrue(ffCmd.contains("XDG_RUNTIME_DIR='/tmp/runtime-root'"))
        assertTrue(ffCmd.contains("MOZ_ENABLE_WAYLAND='0'"))
        assertTrue(ffCmd.contains("MOZ_DISABLE_CONTENT_SANDBOX='1'"))

        val chromEntry = SnapLinuxWorkstationToolsEngine.DesktopAppEntry(
            id = "chromium",
            name = "Chromium",
            execRaw = "/usr/bin/chromium %U",
            iconName = "chromium",
            categories = listOf("Network"),
            isTerminal = false,
            desktopFileRelativePath = "usr/share/applications/chromium.desktop"
        )
        val chromCmd = chromEntry.buildLaunchCommand(displayEnv = "127.0.0.1:12")
        assertTrue("Must rewrite /usr/bin/chromium to /usr/local/bin/chromium", chromCmd.contains("exec /usr/local/bin/chromium"))
        assertTrue(chromCmd.contains("--no-sandbox"))
        assertTrue(chromCmd.contains("--disable-dev-shm-usage"))

        val westonBare = SnapLinuxWorkstationToolsEngine.buildNestedWaylandWestonCommand(displayEnv = "127.0.0.1:10")
        assertShSyntaxOk("weston_bare", westonBare)
        assertTrue(westonBare.contains("XKB_CONFIG_ROOT=/usr/share/X11/xkb"))
        assertTrue(westonBare.contains("XDG_RUNTIME_DIR=/tmp/runtime-root"))
        assertTrue(westonBare.contains("wayfire"))

        val westonApp = SnapLinuxWorkstationToolsEngine.buildNestedWaylandWestonCommand(
            displayEnv = "127.0.0.1:10",
            appCommand = "foot"
        )
        assertShSyntaxOk("weston_app", westonApp)
        assertTrue(westonApp.contains("WAYLAND_DISPLAY=wayland-1 foot"))
    }

    @Test
    fun `X11 keymap round-trip, US shifted symbols, modifier mask tracking, and GetModifierMapping are complete`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 19
        }
        val srv = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = freeDisplay,
            onLog = { _, _ -> }
        )
        // 1. Keysym <-> Keycode round-trip for navigation, modifiers, locks, F1-F12, and printable ASCII
        val requiredSyms = listOf(
            0xFF1B, 0xFF08, 0xFF09, 0xFF0D, 0x0020, 0xFFFF, 0xFF63, // Esc, BackSpace, Tab, Enter, Space, Del, Ins
            0xFF50, 0xFF57, 0xFF55, 0xFF56,                         // Home, End, PgUp, PgDn
            0xFF51, 0xFF52, 0xFF53, 0xFF54,                         // Left, Up, Right, Down
            0xFFE1, 0xFFE2, 0xFFE3, 0xFFE4, 0xFFE9, 0xFFEA,         // Shift, Ctrl, Alt L/R
            0xFFEB, 0xFFEC, 0xFE03, 0xFFE5, 0xFF7F, 0xFF14,         // Super L/R, AltGr, Caps, Num, Scroll
            0xFF61, 0xFF13, 0xFF67                                  // Print, Pause, Menu
        ) + (0xFFBE..0xFFC9).toList() + (0x21..0x7E).toList()
        for (sym in requiredSyms) {
            val kc = srv.keySymToX11Keycode(sym)
            assertTrue("Missing keycode for keysym 0x${sym.toString(16)}", kc > 0)
            assertEquals("Keysym round-trip mismatch for 0x${sym.toString(16)}", sym, srv.x11KeycodeToKeySym(kc))
        }
        // Unknown non-ASCII keysym must return 0 (never silent Spacebar 65!)
        assertEquals(0, srv.keySymToX11Keycode(0x01001F600))

        // 2. US shifted punctuation & digits
        assertEquals('!'.code, srv.shiftedKeySymForUsLayout('1'.code))
        assertEquals('@'.code, srv.shiftedKeySymForUsLayout('2'.code))
        assertEquals('#'.code, srv.shiftedKeySymForUsLayout('3'.code))
        assertEquals('$'.code, srv.shiftedKeySymForUsLayout('4'.code))
        assertEquals('|'.code, srv.shiftedKeySymForUsLayout('\\'.code))
        assertEquals('~'.code, srv.shiftedKeySymForUsLayout('`'.code))
        assertEquals('?'.code, srv.shiftedKeySymForUsLayout('/'.code))
        assertEquals('A'.code, srv.shiftedKeySymForUsLayout('a'.code))

        // 3. Modifier mask bit assignments
        assertEquals(0x01, srv.keySymToModifierMaskBit(0xFFE1))
        assertEquals(0x04, srv.keySymToModifierMaskBit(0xFFE3))
        assertEquals(0x08, srv.keySymToModifierMaskBit(0xFFE9))
        assertEquals(0x40, srv.keySymToModifierMaskBit(0xFFEB))
        assertEquals(0x40, srv.keySymToModifierMaskBit(0xFFEC))
        assertEquals(0x80, srv.keySymToModifierMaskBit(0xFE03))

        // 4. Live wire-protocol check: op119 GetModifierMapping & Ctrl+C KeyPress state=0x04
        assertTrue("Expected X11 server to bind loopback test port", srv.start())
        try {
            Socket("127.0.0.1", srv.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out: OutputStream = sock.getOutputStream()
                val dis = DataInputStream(sock.getInputStream())
                // Little-endian X11 setup request (12 bytes)
                out.write(byteArrayOf(0x6C, 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0))
                out.flush()
                val status = dis.readUnsignedByte()
                assertEquals(1, status)
                dis.skipBytes(5)
                val addLenWords = (dis.readUnsignedByte()) or (dis.readUnsignedByte() shl 8)
                dis.skipBytes(addLenWords * 4)

                // seq=1: op119 GetModifierMapping
                out.write(byteArrayOf(119, 0, 1, 0))
                out.flush()
                val hdr = ByteArray(32)
                dis.readFully(hdr)
                assertEquals(1, hdr[0].toInt() and 0xFF)
                val modPayload = ByteArray(16)
                dis.readFully(modPayload)
                assertEquals(50, modPayload[0].toInt() and 0xFF)   // Shift_L
                assertEquals(37, modPayload[4].toInt() and 0xFF)   // Control_L
                assertEquals(64, modPayload[6].toInt() and 0xFF)   // Alt_L
                assertEquals(77, modPayload[8].toInt() and 0xFF)   // Num_Lock (Mod2)
                assertEquals(133, modPayload[12].toInt() and 0xFF) // Super_L (Mod4)
                assertEquals(134, modPayload[13].toInt() and 0xFF) // Super_R (Mod4)
                assertEquals(92, modPayload[14].toInt() and 0xFF)  // ISO_Level3_Shift (Mod5)

                // Subscribe root window to KeyPressMask | KeyReleaseMask via op2 ChangeWindowAttributes
                val cwa = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                cwa.put(2); cwa.put(0); cwa.putShort(4)
                cwa.putInt(WinlatorXServer.ROOT_WINDOW_ID)
                cwa.putInt(0x00000800) // CWEventMask
                cwa.putInt(0x00000003) // KeyPressMask | KeyReleaseMask
                out.write(cwa.array())
                out.flush()

                // Give server a moment to process op2, then inject Ctrl_L down + 'c' down
                Thread.sleep(60)
                srv.injectKeyEvent(0xFFE3, true)     // Control_L down (state before = 0)
                srv.injectKeyEvent('c'.code, true)   // 'c' down (state MUST have ControlMask = 0x04!)
                srv.releaseAllModifierKeys()

                val ev1 = ByteArray(32); dis.readFully(ev1)
                val ev2 = ByteArray(32); dis.readFully(ev2)
                assertEquals("Expected KeyPress for Control_L", 2, ev1[0].toInt() and 0xFF)
                assertEquals("Expected KeyPress for 'c'", 2, ev2[0].toInt() and 0xFF)
                val stateForC = (ev2[28].toInt() and 0xFF) or ((ev2[29].toInt() and 0xFF) shl 8)
                assertTrue("Ctrl+C KeyPress must carry ControlMask (0x04), got 0x${stateForC.toString(16)}", (stateForC and 0x04) != 0)
            }
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `Alpine community branch derivation never hardcodes stale version and inferDistro covers fedora and void`() {
        val root = Files.createTempDirectory("snap_alpine_repo_").toFile()
        try {
            File(root, "etc/apk").mkdirs()
            File(root, "etc/apk/repositories").writeText("https://dl-cdn.alpinelinux.org/alpine/v3.22/main\n")
            SnapLinuxContainerEngine.writeSharpnessAndIntegrationConfigs(
                filesDir = root,
                distroRoot = root,
                distroId = "alpine_3_21",
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                dpi = 120,
                scaleFactor = 1.25f,
                dnsServers = listOf("1.1.1.1")
            )
            val repos = File(root, "etc/apk/repositories").readText()
            assertTrue("Expected derived v3.22 community repo, got:\n$repos", repos.contains("v3.22/community"))
            assertFalse("Must not hardcode v3.21 when main is v3.22", repos.contains("v3.21/community"))
        } finally {
            root.deleteRecursively()
        }

        assertEquals("fedora_41", SnapLinuxContainerEngine.inferDistroIdFromFilename("fedora-41-aarch64.tar.xz"))
        assertEquals("custom_void_linux", SnapLinuxContainerEngine.inferDistroIdFromFilename("void-aarch64-ROOTFS.tar.xz"))
    }

    @Test
    fun `XI2 XISelectEvents delivers 84-byte GenericEvents for motion, buttons, scroll wheel, and keys`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 21
        }
        val srv = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = freeDisplay,
            onLog = { _, _ -> }
        )
        assertTrue("Expected X11 server to bind loopback test port", srv.start())
        try {
            Socket("127.0.0.1", srv.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out: OutputStream = sock.getOutputStream()
                val dis = DataInputStream(sock.getInputStream())
                // Little-endian X11 setup request
                out.write(byteArrayOf(0x6C, 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0))
                out.flush()
                assertEquals(1, dis.readUnsignedByte())
                dis.skipBytes(5)
                val addLenWords = dis.readUnsignedByte() or (dis.readUnsignedByte() shl 8)
                dis.skipBytes(addLenWords * 4)

                // Query XInputExtension major opcode via op98
                val extName = "XInputExtension".toByteArray(Charsets.ISO_8859_1)
                val extPad = (4 - (extName.size % 4)) % 4
                val qExtLenWords = 2 + (extName.size + extPad) / 4
                val qExt = ByteBuffer.allocate(qExtLenWords * 4).order(ByteOrder.LITTLE_ENDIAN)
                qExt.put(98); qExt.put(0); qExt.putShort(qExtLenWords.toShort())
                qExt.putShort(extName.size.toShort()); qExt.putShort(0)
                qExt.put(extName)
                out.write(qExt.array())
                out.flush()
                val qReply = ByteArray(32); dis.readFully(qReply)
                assertEquals(1, qReply[0].toInt() and 0xFF)
                assertEquals(1, qReply[8].toInt() and 0xFF) // present
                val xiOpcode = qReply[9].toInt() and 0xFF
                assertEquals(WinlatorXServer.XI_OPCODE, xiOpcode)

                // XISelectEvents (minor op 46) on ROOT_WINDOW_ID for XIAllMasterDevices (1)
                val xiMask = (1 shl 2) or (1 shl 3) or (1 shl 4) or (1 shl 5) or (1 shl 6)
                val sel = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                sel.put(xiOpcode.toByte()); sel.put(46); sel.putShort(5) // length=5 words (20 bytes)
                sel.putInt(WinlatorXServer.ROOT_WINDOW_ID)
                sel.putShort(1) // num_masks
                sel.putShort(0) // pad
                sel.putShort(1) // XIAllMasterDevices
                sel.putShort(1) // mask_len = 1 word (4 bytes)
                sel.putInt(xiMask)
                out.write(sel.array())
                out.flush()
                Thread.sleep(60)

                fun readNextXEvent(): ByteArray {
                    val head = ByteArray(32)
                    dis.readFully(head)
                    val evType = head[0].toInt() and 0xFF
                    if (evType == 35) {
                        val lenWords = ByteBuffer.wrap(head, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                        val full = ByteArray(32 + lenWords * 4)
                        System.arraycopy(head, 0, full, 0, 32)
                        dis.readFully(full, 32, lenWords * 4)
                        return full
                    }
                    return head
                }

                // Wait for XI_Motion(6), XI_ButtonPress(4), XI_ButtonRelease(5), scroll Button4, XI_KeyPress(2)
                srv.injectPointerEvent(120, 240, 0)
                srv.injectPointerEvent(120, 240, 1)
                srv.injectPointerEvent(120, 240, 0)
                srv.injectScrollWheel(120, 240, verticalSteps = 1)
                srv.injectKeyEvent('a'.code, true)

                val received = mutableListOf<ByteArray>()
                val deadline = System.currentTimeMillis() + 2500L
                while (received.size < 12 && System.currentTimeMillis() < deadline) {
                    val ev = try { readNextXEvent() } catch (_: java.net.SocketTimeoutException) { break }
                    if ((ev[0].toInt() and 0xFF) == 35) {
                        received += ev
                        if (received.any {
                                ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).getShort(8).toInt() == 2
                            }
                        ) break
                    }
                }

                fun findXi2(evtype: Int, detail: Int? = null): ByteBuffer? =
                    received.map { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN) }
                        .firstOrNull { bb ->
                            itHasHeader(bb, xiOpcode, evtype) && (detail == null || bb.getInt(16) == detail)
                        }

                val motion = findXi2(6)
                assertTrue("Expected XI_Motion GenericEvent", motion != null)
                assertEquals(84, motion!!.capacity())
                assertEquals(120 shl 16, motion.getInt(32))
                assertEquals(240 shl 16, motion.getInt(36))

                assertTrue("Expected XI_ButtonPress detail=1", findXi2(4, 1) != null)
                assertTrue("Expected XI_ButtonRelease detail=1", findXi2(5, 1) != null)
                assertTrue("Expected XI_ButtonPress scroll Button4 (detail=4)", findXi2(4, 4) != null)
                assertTrue("Expected XI_ButtonRelease scroll Button4 (detail=4)", findXi2(5, 4) != null)
                val keyA = findXi2(2, srv.keySymToX11Keycode('a'.code))
                assertTrue("Expected XI_KeyPress for 'a'", keyA != null)
            }
        } finally {
            srv.stop()
        }
    }

    private fun itHasHeader(bb: ByteBuffer, xiOpcode: Int, evtype: Int): Boolean =
        (bb.get(0).toInt() and 0xFF) == 35 &&
            (bb.get(1).toInt() and 0xFF) == xiOpcode &&
            bb.getInt(4) == 13 &&
            (bb.getShort(8).toInt() and 0xFFFF) == evtype

    @Test
    fun `XShape empty input region passes clicks through and click-to-focus emits FocusIn`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 22
        }
        val srv = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = freeDisplay,
            onLog = { _, _ -> }
        )
        assertTrue(srv.start())
        try {
            Socket("127.0.0.1", srv.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out: OutputStream = sock.getOutputStream()
                val dis = DataInputStream(sock.getInputStream())
                out.write(byteArrayOf(0x6C, 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0))
                out.flush()
                assertEquals(1, dis.readUnsignedByte())
                dis.skipBytes(5)
                val addLenWords = dis.readUnsignedByte() or (dis.readUnsignedByte() shl 8)
                dis.skipBytes(addLenWords * 4)

                // Query SHAPE opcode
                val shapeName = "SHAPE".toByteArray(Charsets.ISO_8859_1)
                val pad = (4 - (shapeName.size % 4)) % 4
                val qLen = 2 + (shapeName.size + pad) / 4
                val q = ByteBuffer.allocate(qLen * 4).order(ByteOrder.LITTLE_ENDIAN)
                q.put(98); q.put(0); q.putShort(qLen.toShort())
                q.putShort(shapeName.size.toShort()); q.putShort(0); q.put(shapeName)
                out.write(q.array()); out.flush()
                val qReply = ByteArray(32); dis.readFully(qReply)
                val shapeOp = qReply[9].toInt() and 0xFF

                fun createAndMapWindow(wid: Int, x: Int, y: Int, w: Int, h: Int, mask: Int) {
                    val cw = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN)
                    cw.put(1); cw.put(24); cw.putShort(9) // op1 CreateWindow, 9 words
                    cw.putInt(wid)
                    cw.putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    cw.putShort(x.toShort()); cw.putShort(y.toShort())
                    cw.putShort(w.toShort()); cw.putShort(h.toShort())
                    cw.putShort(0); cw.putShort(1) // border, InputOutput
                    cw.putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID)
                    cw.putInt(0x00000800) // CWEventMask
                    cw.putInt(mask)
                    out.write(cw.array())

                    val mw = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    mw.put(8); mw.put(0); mw.putShort(2); mw.putInt(wid) // op8 MapWindow
                    out.write(mw.array())
                }

                // FocusChangeMask(1<<21) | ButtonPressMask(1<<2) | ButtonReleaseMask(1<<3)
                val winMask = (1 shl 21) or (1 shl 2) or (1 shl 3)
                val bottomWid = 0x00200001
                val topOverlayWid = 0x00200002
                createAndMapWindow(bottomWid, 100, 100, 200, 200, winMask)
                createAndMapWindow(topOverlayWid, 100, 100, 200, 200, winMask)

                // Set empty ShapeInput (destKind=2, op=0 ShapeSet) on topOverlayWid so clicks pass through!
                val sh = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                sh.put(shapeOp.toByte()); sh.put(1); sh.putShort(4) // minor=1 ShapeRectangles, 4 words
                sh.put(0) // ShapeSet
                sh.put(2) // ShapeInput
                sh.putShort(0) // pad
                sh.putInt(topOverlayWid)
                sh.putShort(0); sh.putShort(0) // x/y offset
                out.write(sh.array())
                out.flush()
                Thread.sleep(80)

                // Click inside overlap (150, 150) — must hit bottomWid and emit FocusIn(9) + ButtonPress(4)
                srv.injectPointerClick(150, 150, 1)

                var sawFocusInOnBottom = false
                var sawButtonPressOnBottom = false
                val deadline = System.currentTimeMillis() + 2000L
                while (System.currentTimeMillis() < deadline && !(sawFocusInOnBottom && sawButtonPressOnBottom)) {
                    val ev = ByteArray(32)
                    try { dis.readFully(ev) } catch (_: java.net.SocketTimeoutException) { break }
                    val code = ev[0].toInt() and 0xFF
                    if (code == 9) { // FocusIn
                        val eventWin = ByteBuffer.wrap(ev, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                        if (eventWin == bottomWid) sawFocusInOnBottom = true
                    } else if (code == 4) { // ButtonPress
                        val eventWin = ByteBuffer.wrap(ev, 12, 4).order(ByteOrder.LITTLE_ENDIAN).int
                        if (eventWin == bottomWid) sawButtonPressOnBottom = true
                    }
                }
                assertTrue("Expected ButtonPress to pass through input-shaped overlay to bottom window", sawButtonPressOnBottom)
                assertTrue("Expected FocusIn on bottom window upon click-to-focus", sawFocusInOnBottom)
            }
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `scrubStartupOrphans removes aged orphaned container dirs while preserving valid and fresh ones`() {
        val filesDir = Files.createTempDirectory("snap_orphan_files_").toFile()
        val cacheDir = Files.createTempDirectory("snap_orphan_cache_").toFile()
        try {
            val containersRoot = File(filesDir, SnapLinuxContainerEngine.CONTAINERS_DIR_NAME)
            val orphanDir = File(containersRoot, "debian_desktop").apply { mkdirs() }
            orphanDir.setLastModified(System.currentTimeMillis() - 3_600_000L)

            val validDir = File(containersRoot, "debian_desktop_2")
            File(validDir, "rootfs/etc").mkdirs()
            validDir.setLastModified(System.currentTimeMillis() - 3_600_000L)

            val freshIncomplete = File(containersRoot, "fresh_partial").apply { mkdirs() }
            freshIncomplete.setLastModified(System.currentTimeMillis())

            val report = kotlinx.coroutines.runBlocking {
                SnapLinuxHardeningAndProvisionEngine.scrubStartupOrphans(filesDir, cacheDir)
            }
            assertFalse("Aged orphaned container dir must be removed", orphanDir.exists())
            assertTrue("Valid container with rootfs/etc must be preserved", validDir.isDirectory)
            assertTrue("Fresh in-progress container dir must be preserved", freshIncomplete.isDirectory)
            assertTrue("Report should count removed orphan", report.removedPartFiles >= 1)
        } finally {
            filesDir.deleteRecursively()
            cacheDir.deleteRecursively()
        }
    }
}
