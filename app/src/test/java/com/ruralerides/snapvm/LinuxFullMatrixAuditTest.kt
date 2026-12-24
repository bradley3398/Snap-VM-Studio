package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.RootfsSafeIo
import com.ruralerides.snapvm.engine.SnapAssetIntegrityEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxContainerLogStore
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.SnapLinuxSteamAndGamingEngine
import com.ruralerides.snapvm.engine.SnapLinuxUniversalAdapters
import com.ruralerides.snapvm.engine.SnapLinuxWorkstationToolsEngine
import com.ruralerides.snapvm.engine.SnapOciAndPackageEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapQemuHardeningEngine
import com.ruralerides.snapvm.engine.VmAssetDownloadManager
import com.ruralerides.snapvm.engine.WineAppCompatShims
import com.ruralerides.snapvm.engine.WineAutoDllManager
import com.ruralerides.snapvm.engine.WineBinaryWiringAndStabilityEngine
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineContainerProcessManager
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WineLaunchSpecBuilder
import com.ruralerides.snapvm.engine.WineOleShortcutShim
import com.ruralerides.snapvm.engine.WineV2SharpnessAndStorageEngine
import com.ruralerides.snapvm.engine.WinlatorXServer
import com.ruralerides.snapvm.engine.XRenderEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
                assertTrue(script.contains("export GSETTINGS_BACKEND=\"keyfile\""))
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
        assertTrue(ffCmd.contains("GSETTINGS_BACKEND='keyfile'"))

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

    @Test
    fun `Monolith matrix enforces universal GUI glue, 5 POSIX cache rebuilds, APT recovery, and Pacman hardening`() {
        val distros = SnapLinuxContainerEngine.DISTRO_CATALOG
        val profiles = SnapLinuxContainerEngine.DesktopGuiProfile.entries

        for (distro in distros) {
            for (profile in profiles) {
                val script = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
                    distroId = distro.id,
                    pm = distro.pkgManager,
                    desktopProfile = profile,
                    includeTier2 = true
                )
                assertTrue("${distro.id}x${profile.id} must run update-mime-database", script.contains("update-mime-database"))
                assertTrue("${distro.id}x${profile.id} must run update-desktop-database", script.contains("update-desktop-database"))
                assertTrue("${distro.id}x${profile.id} must run fc-cache -f", script.contains("fc-cache -f"))
                assertTrue("${distro.id}x${profile.id} must run gdk-pixbuf-query-loaders", script.contains("gdk-pixbuf-query-loaders"))
                assertTrue("${distro.id}x${profile.id} must run gtk-update-icon-cache", script.contains("gtk-update-icon-cache"))

                if (distro.pkgManager == SnapLinuxContainerEngine.PackageManagerKind.APT) {
                    assertTrue("APT script must install policy-rc.d exit 101", script.contains("policy-rc.d") && script.contains("exit 101"))
                    assertTrue("APT script must define snap_recover_dpkg", script.contains("snap_recover_dpkg()"))
                    assertTrue("APT script must neutralize udisks2.postinst", script.contains("udisks2.postinst"))
                    assertTrue("APT script must pass Acquire::Retries=3", script.contains("Acquire::Retries=3"))
                    assertTrue("APT script must pass --force-confdef", script.contains("--force-confdef"))
                }
                if (distro.pkgManager == SnapLinuxContainerEngine.PackageManagerKind.PACMAN) {
                    assertTrue("Pacman script must enable DisableSandbox", script.contains("DisableSandbox"))
                    assertTrue("Pacman script must comment out CheckSpace", script.contains("#CheckSpace"))
                }
            }
        }

        // Verify Qt/LXQt/KDE XCB glue packages are present
        val lxqtApt = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
            SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4,
            SnapLinuxContainerEngine.PackageManagerKind.APT
        )
        assertTrue("LXQt APT must include libxcb-cursor0", lxqtApt.contains("libxcb-cursor0"))
        assertTrue("LXQt APT must include libxcb-xkb1", lxqtApt.contains("libxcb-xkb1"))
        assertTrue("LXQt APT must include libxkbcommon-x11-0", lxqtApt.contains("libxkbcommon-x11-0"))
        assertTrue("LXQt APT must include breeze-icon-theme", lxqtApt.contains("breeze-icon-theme"))

        // Verify hardenPacmanConfig helper rewrites /etc/pacman.conf cleanly
        val root = Files.createTempDirectory("snap_pacman_harden_").toFile()
        try {
            val conf = File(root, "etc/pacman.conf").apply {
                parentFile?.mkdirs()
                writeText("[options]\nCheckSpace\n#DisableSandbox\n")
            }
            assertTrue(SnapLinuxHardeningAndProvisionEngine.hardenPacmanConfig(root))
            val updated = conf.readText()
            assertTrue("DisableSandbox must be uncommented", updated.lines().any { it.trim() == "DisableSandbox" })
            assertTrue("CheckSpace must be commented out", updated.lines().any { it.trim() == "#CheckSpace" })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `Strict v3 warm-boot integrity gate rejects missing GUI infra, broken dpkg, and DE mismatch`() {
        val root = Files.createTempDirectory("snap_v3_gate_").toFile()
        try {
            fun seedValidXfce() {
                listOf("startxfce4", "xfwm4", "xfce4-panel", "dbus-launch", "xdg-open").forEach { bin ->
                    File(root, "usr/bin/$bin").apply { parentFile?.mkdirs(); writeText("#!/bin/sh\n"); setExecutable(true, false) }
                }
                File(root, "usr/share/mime/mime.cache").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1, 2, 3, 4)) }
                File(root, "usr/share/X11/xkb/rules").mkdirs()
                File(root, "usr/share/icons/hicolor").mkdirs()
                File(root, "usr/lib/aarch64-linux-gnu/gdk-pixbuf-2.0/2.10.0/loaders.cache").apply {
                    parentFile?.mkdirs()
                    writeText("# loaders\n")
                }
                File(root, "var/cache/fontconfig/abc.cache-9").apply {
                    parentFile?.mkdirs()
                    writeBytes(byteArrayOf(1, 2, 3, 4))
                }
                File(root, "etc/pulse/client.conf").apply {
                    parentFile?.mkdirs()
                    writeText("autospawn = no\nenable-shm = no\ndefault-server = tcp:127.0.0.1:4713\n")
                }
                File(root, "root/.config/glib-2.0/settings").mkdirs()
                File(root, "root/.config/mimeapps.list").apply { parentFile?.mkdirs(); writeText("[Default Applications]\n") }
                listOf("resolv.conf", "hosts", "nsswitch.conf", "passwd", "group", "machine-id", "timezone").forEach { rel ->
                    File(root, "etc/$rel").apply { parentFile?.mkdirs(); writeText("ok\n") }
                }
                SnapLinuxHardeningAndProvisionEngine.markDesktopWarmBootReady(
                    root,
                    "debian_13",
                    SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
                )
            }

            seedValidXfce()
            assertTrue(
                "Fully seeded v3 rootfs must pass warm-boot gate",
                SnapLinuxHardeningAndProvisionEngine.isWarmBootReady(root, SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20)
            )
            assertFalse(
                "Mismatched DE profile must fail warm-boot gate",
                SnapLinuxHardeningAndProvisionEngine.isWarmBootReady(root, SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4)
            )

            // Missing fontconfig cache
            val fcFile = File(root, "var/cache/fontconfig/abc.cache-9")
            fcFile.delete()
            assertFalse(
                "Missing fontconfig cache must fail warm-boot gate",
                SnapLinuxHardeningAndProvisionEngine.isWarmBootReady(root, SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20)
            )
            fcFile.writeBytes(byteArrayOf(1, 2, 3, 4))

            // Directory inside fontconfig must NOT fool hasFontconfigCache (precedence regression)
            fcFile.delete()
            File(root, "var/cache/fontconfig/subdir.cache-9").mkdirs()
            assertFalse(
                "Subdirectory named *.cache-9 must not satisfy hasFontconfigCache",
                SnapLinuxHardeningAndProvisionEngine.hasFontconfigCache(root)
            )
            fcFile.writeBytes(byteArrayOf(1, 2, 3, 4))

            // Broken half-configured dpkg package
            File(root, "var/lib/dpkg/status").apply {
                parentFile?.mkdirs()
                writeText("Package: udisks2\nStatus: install ok half-configured\n\nPackage: bash\nStatus: install ok installed\n")
            }
            assertEquals(listOf("udisks2"), SnapLinuxHardeningAndProvisionEngine.parseDpkgUnconfiguredPackages(root))
            assertFalse(
                "half-configured dpkg package must fail warm-boot gate",
                SnapLinuxHardeningAndProvisionEngine.isWarmBootReady(root, SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20)
            )

            val report = SnapLinuxHardeningAndProvisionEngine.auditRootfsIntegrity(
                distroRoot = root,
                distroId = "debian_13",
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                pm = SnapLinuxContainerEngine.PackageManagerKind.APT,
                containerTitle = "Debian 13 Audit"
            )
            assertFalse(report.allPassed)
            assertTrue(report.formatShareableReport().contains("udisks2"))
            assertTrue(report.formatShareableReport().contains("FAIL="))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `listOrphanContainers and purgeOrphanContainers clean only invalid directories`() {
        val filesDir = Files.createTempDirectory("snap_orphan_ui_").toFile()
        try {
            val containersRoot = File(filesDir, SnapLinuxContainerEngine.CONTAINERS_DIR_NAME)
            val orphan = File(containersRoot, "broken_debian").apply { mkdirs() }
            val valid = File(containersRoot, "healthy_debian")
            File(valid, "rootfs/etc").mkdirs()

            val listed = SnapLinuxHardeningAndProvisionEngine.listOrphanContainers(filesDir)
            assertEquals(listOf("broken_debian"), listed.map { it.dirName })

            val purged = SnapLinuxHardeningAndProvisionEngine.purgeOrphanContainers(filesDir)
            assertEquals(1, purged)
            assertFalse(orphan.exists())
            assertTrue(valid.isDirectory)
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun `PRoot command, session scripts, and Single-App mode export hardened PRoot environment and overflowuid binds`() {
        val filesDir = Files.createTempDirectory("snap_env_files_").toFile()
        val cacheDir = Files.createTempDirectory("snap_env_cache_").toFile()
        val rootfs = File(filesDir, "containers/deb/rootfs").apply { mkdirs() }
        val prootBin = File(filesDir, "proot").apply { writeText("#!/bin/sh\n"); setExecutable(true, false) }
        try {
            val (cmd, _) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = prootBin,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = rootfs,
                guestCommand = listOf("/bin/sh"),
                displayNumber = 10
            )
            assertTrue("buildProotCommand must export GSETTINGS_BACKEND=keyfile", cmd.contains("GSETTINGS_BACKEND=keyfile"))
            assertTrue("buildProotCommand must export GDK_DISABLE_SHM=1", cmd.contains("GDK_DISABLE_SHM=1"))
            assertTrue("buildProotCommand must export LANG=C.UTF-8", cmd.contains("LANG=C.UTF-8"))
            assertTrue("buildProotCommand must export LC_ALL=C.UTF-8", cmd.contains("LC_ALL=C.UTF-8"))
            assertTrue("buildProotCommand must export TMPDIR=/tmp", cmd.contains("TMPDIR=/tmp"))
            assertTrue("buildProotCommand must bind overflowuid", cmd.any { it.endsWith(":/proc/sys/kernel/overflowuid") })
            assertTrue("buildProotCommand must bind overflowgid", cmd.any { it.endsWith(":/proc/sys/kernel/overflowgid") })

            val entry = SnapLinuxWorkstationToolsEngine.DesktopAppEntry(
                id = "test_app",
                name = "Test App",
                execRaw = "mousepad",
                iconName = "text-editor",
                categories = listOf("Utility"),
                isTerminal = false,
                desktopFileRelativePath = "usr/share/applications/test.desktop"
            )
            val launchCmd = entry.buildLaunchCommand(displayEnv = "127.0.0.1:10")
            assertTrue("Single-App must export GSETTINGS_BACKEND='keyfile'", launchCmd.contains("GSETTINGS_BACKEND='keyfile'"))
            assertTrue("Single-App must export GDK_DISABLE_SHM='1'", launchCmd.contains("GDK_DISABLE_SHM='1'"))
            assertTrue("Single-App must export LC_ALL='C.UTF-8'", launchCmd.contains("LC_ALL='C.UTF-8'"))
            assertTrue("Single-App must export TMPDIR='/tmp'", launchCmd.contains("TMPDIR='/tmp'"))

            val sess = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                config = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                    containerId = "env_audit",
                    name = "Env Audit",
                    distroId = "debian_13",
                    desktopProfileId = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20.id
                ),
                displayNumber = 10
            )
            assertTrue("Session script must export GDK_DISABLE_SHM=\"1\"", sess.contains("export GDK_DISABLE_SHM=\"1\""))
            assertTrue("Session script must export TMPDIR=\"/tmp\"", sess.contains("export TMPDIR=\"/tmp\""))
        } finally {
            filesDir.deleteRecursively()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `WinlatorXServer ConvertSelection emits immediate 32-byte SelectionNotify for unowned selection`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 25
        }
        val srv = WinlatorXServer(
            screenWidth = 640,
            screenHeight = 480,
            displayNumber = freeDisplay,
            onLog = { _, _ -> }
        )
        assertTrue("Expected X11 server to start cleanly", srv.start())
        try {
            Socket("127.0.0.1", srv.tcpPort).use { sock ->
                sock.soTimeout = 2000
                val out = sock.getOutputStream()
                val dis = DataInputStream(sock.getInputStream())

                // Standard LSB X11 setup handshake
                val setup = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                setup.put('l'.code.toByte()); setup.put(0)
                setup.putShort(11); setup.putShort(0)
                setup.putShort(0); setup.putShort(0); setup.putShort(0)
                out.write(setup.array()); out.flush()

                val hdr = ByteArray(8)
                dis.readFully(hdr)
                assertEquals(1, hdr[0].toInt() and 0xFF)
                val addWords = ByteBuffer.wrap(hdr, 6, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                dis.readFully(ByteArray(addWords * 4))

                // ConvertSelection (opcode 24, length 6 words = 24 bytes) for an unowned selection atom
                val req = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
                req.put(24); req.put(0); req.putShort(6)
                req.putInt(0x00200001) // requestor (non-existent -> property=None)
                req.putInt(999)        // unowned selection atom
                req.putInt(31)         // target STRING
                req.putInt(1)          // property
                req.putInt(0)          // CurrentTime
                out.write(req.array()); out.flush()

                val ev = ByteArray(32)
                dis.readFully(ev)
                assertEquals("Expected immediate SelectionNotify (event type 31)", 31, ev[0].toInt() and 0xFF)
            }
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `QemuCommandBuilder sanitizes dual primary GPUs, malformed spice playbackcompression, and TCG AVX flags`() {
        val cleaned = com.ruralerides.snapvm.engine.QemuCommandBuilder.enforceSinglePrimaryGpuAndSanitizeFlags(
            listOf(
                "-accel", "tcg,thread=multi",
                "-cpu", "qemu64,+sse4.2,+avx,+avx2,+avx512f",
                "-vga", "std",
                "-device", "qxl-vga,vgamem_mb=64",
                "-device", "virtio-gpu-pci,xres=1280,yres=720",
                "-spice", "port=5900,playbackcompression=off,disable-ticketing=on"
            )
        )
        assertTrue("Must force -vga none when primary -device GPU is present", cleaned.contains("none") && !cleaned.contains("std"))
        assertTrue("Must keep first primary GPU qxl-vga", cleaned.any { it.startsWith("qxl-vga") })
        assertFalse("Must drop second primary GPU virtio-gpu-pci", cleaned.any { it.startsWith("virtio-gpu-pci") })
        val spiceArg = cleaned[cleaned.indexOf("-spice") + 1]
        assertFalse("Must strip malformed playbackcompression=", spiceArg.contains("playbackcompression="))
        assertTrue("Must keep valid spice options", spiceArg.contains("disable-ticketing=on"))
        val cpuArg = cleaned[cleaned.indexOf("-cpu") + 1]
        assertFalse("Must strip +avx under TCG", cpuArg.contains("+avx"))
        assertFalse("Must strip +avx2 under TCG", cpuArg.contains("+avx2"))
        assertTrue("Must keep safe CPU flags", cpuArg.contains("+sse4.2"))
    }

    @Test
    fun `Wine ARM64EC missing FEXCore label and winebth override protect live Proton launches`() {
        val emptyRoot = Files.createTempDirectory("snap_wine_no_fex_").toFile()
        val emptyPrefix = Files.createTempDirectory("snap_wine_prefix_").toFile()
        try {
            val probe = com.ruralerides.snapvm.engine.WineEngineFutureGuard.detectTranslatorModules(
                wineRoot = emptyRoot,
                prefixDir = emptyPrefix,
                selection = com.ruralerides.snapvm.engine.WineEngineFutureGuard.HodllSelection.AUTO,
                preferArm64Ec = true
            )
            assertTrue(
                "Missing FEXCore DLL under ARM64EC must be explicitly reported",
                probe.activeTranslatorLabel.contains("FEXCore DLL missing")
            )
            val overrides = com.ruralerides.snapvm.engine.WineLaunchSpecBuilder.buildWineDllOverrides(
                existingOverrides = "d3d11=n,b;dxgi=n,b",
                isWinebootInit = false,
                hasLibGl = true
            )
            assertTrue("Normal Wine launches must disable unsupported winebth driver", overrides.contains("winebth=d"))
        } finally {
            emptyRoot.deleteRecursively()
            emptyPrefix.deleteRecursively()
        }
    }

    @Test
    fun `X11 _NET_WORKAREA stays synchronized with _NET_NUMBER_OF_DESKTOPS for multi-workspace WMs`() {
        val srv = WinlatorXServer(screenWidth = 1024, screenHeight = 768)
        val root = srv.rootWindowForTest()!!
        val workAreaAtom = srv.atomIdForName("_NET_WORKAREA")!!
        val numDesktopsAtom = srv.atomIdForName("_NET_NUMBER_OF_DESKTOPS")!!
        val cardinalAtom = srv.atomIdForName("CARDINAL") ?: 6

        // Default single workspace => 4 CARDINALs (16 bytes)
        assertEquals(16, root.properties[workAreaAtom]!!.data.size)

        // WM sets _NET_NUMBER_OF_DESKTOPS = 2 => _NET_WORKAREA must contain 8 CARDINALs (32 bytes)
        val twoBytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(2).array()
        srv.applyWindowProperty(
            win = root,
            propertyAtom = numDesktopsAtom,
            typeAtom = cardinalAtom,
            format = 32,
            finalData = twoBytes,
            byteOrder = ByteOrder.LITTLE_ENDIAN
        )
        val wa2 = root.properties[workAreaAtom]!!.data
        assertEquals("Expected 2 workareas (8 CARDINALs / 32 bytes)", 32, wa2.size)
        val buf2 = ByteBuffer.wrap(wa2).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0, buf2.int)
        assertEquals(0, buf2.int)
        assertEquals(1024, buf2.int)
        assertEquals(768, buf2.int)
        assertEquals(0, buf2.int)
        assertEquals(0, buf2.int)
        assertEquals(1024, buf2.int)
        assertEquals(768, buf2.int)

        // Deleting _NET_NUMBER_OF_DESKTOPS resets back to 1 workarea (16 bytes)
        srv.clearWindowProperty(root, numDesktopsAtom)
        assertEquals(16, root.properties[workAreaAtom]!!.data.size)
    }

    @Test
    fun `X11 server client log drops misleading Wine prefix and XFCE4 session avoids Thunar D-Bus race`() {
        val x11Src = File("src/main/java/com/ruralerides/snapvm/engine/WinlatorXServer.kt").readText()
        assertFalse("Generic X11 connection log must not say 'Wine X11 client'", x11Src.contains("Wine X11 client #"))
        assertTrue("Generic X11 connection log must say 'X11 client #'", x11Src.contains("[SNAPVM-X11] X11 client #"))

        val sessionMgrSrc = File("src/main/java/com/ruralerides/snapvm/engine/SnapLinuxDesktopSessionManager.kt").readText()
        assertTrue(
            "Session manager must avoid duplicating [SNAPVM-X11] prefix from WinlatorXServer",
            sessionMgrSrc.contains("msg.startsWith(\"[SNAPVM-X11\")")
        )

        val xfceScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertShSyntaxOk("XFCE4 hardened session script", xfceScript)
        assertTrue("XFCE4 script must poll _NET_SUPPORTING_WM_CHECK up to 6s (24 x 0.25s ticks)", xfceScript.contains("-lt 24") && xfceScript.contains("sleep 0.25"))
        assertTrue("XFCE4 script must pre-start a single thunar --daemon", xfceScript.contains("thunar --daemon"))
    }

    @Test
    fun `All distros and desktop environments use full non-stripped suites and install recommended packages`() {
        val kali = SnapLinuxContainerEngine.DISTRO_CATALOG.first { it.id == "kali_rolling" }
        assertTrue(
            "Kali ARM64 primary rootfs must be full NetHunter archive",
            kali.rootfsUrlArm64.contains("kali-nethunter-rootfs-full-arm64.tar.xz")
        )

        assertFalse(
            "APT installPrefix must not pass --no-install-recommends",
            SnapLinuxContainerEngine.PackageManagerKind.APT.installPrefix.contains("--no-install-recommends")
        )

        val xfceAptT1 = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            SnapLinuxContainerEngine.PackageManagerKind.APT
        )
        assertTrue("XFCE APT Tier 1 must include full xfce4-goodies", xfceAptT1.contains("xfce4-goodies"))

        val lxqtAptT1 = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
            SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4,
            SnapLinuxContainerEngine.PackageManagerKind.APT
        )
        assertTrue("LXQt APT Tier 1 must use full 'lxqt' metapackage", lxqtAptT1.contains("lxqt"))
        assertFalse("LXQt APT Tier 1 must not use stripped 'lxqt-core'", lxqtAptT1.contains("lxqt-core"))

        val mateAptT1 = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
            SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28,
            SnapLinuxContainerEngine.PackageManagerKind.APT
        )
        assertTrue("MATE APT Tier 1 must use full 'mate-desktop-environment'", mateAptT1.contains("mate-desktop-environment"))
        assertTrue("MATE APT Tier 1 must include 'mate-desktop-environment-extras'", mateAptT1.contains("mate-desktop-environment-extras"))
        assertFalse("MATE APT Tier 1 must not use stripped 'mate-desktop-environment-core'", mateAptT1.contains("mate-desktop-environment-core"))

        val kdeAptT1 = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
            SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA,
            SnapLinuxContainerEngine.PackageManagerKind.APT
        )
        assertTrue("KDE APT Tier 1 must include full 'kde-standard'", kdeAptT1.contains("kde-standard"))
        assertTrue("KDE APT Tier 1 must include Dolphin/Konsole/Kate/Okular", listOf("dolphin", "konsole", "kate", "okular").all { it in kdeAptT1 })

        val cliAptT1 = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
            SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY,
            SnapLinuxContainerEngine.PackageManagerKind.APT
        )
        assertTrue("Terminal profile must include full CLI workstation tools", listOf("vim", "tmux", "htop", "python3", "build-essential").all { it in cliAptT1 })

        // Verify Tier 2 keeps full icons, gvfs-backends, and archive tools across all desktop profiles
        val xfceAptT2 = SnapLinuxHardeningAndProvisionEngine.tier2OptionalPlumbingPackages(
            SnapLinuxContainerEngine.PackageManagerKind.APT,
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertTrue("Full APT Tier 2 must include breeze-icon-theme", xfceAptT2.contains("breeze-icon-theme"))
        assertTrue("Full APT Tier 2 must include gvfs-backends", xfceAptT2.contains("gvfs-backends"))
        assertTrue("Full APT Tier 2 must include p7zip-full and unzip", xfceAptT2.contains("p7zip-full") && xfceAptT2.contains("unzip"))

        val xfceScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
            distroId = "debian_trixie",
            pm = SnapLinuxContainerEngine.PackageManagerKind.APT,
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertShSyntaxOk("Debian Trixie XFCE4 full install script", xfceScript)
        assertFalse("Full APT install script must not pass --no-install-recommends", xfceScript.contains("--no-install-recommends"))
        assertTrue("Full XFCE4 install script must include xfce4-goodies", xfceScript.contains("xfce4-goodies"))
    }

    @Test
    fun `Arch Linux ARM enables multi-mirror failover, force-refreshes pacman DB, and rotates stale 404 mirrors`() {
        val root = Files.createTempDirectory("snap_arch_mirror_").toFile()
        try {
            val ml = File(root, "etc/pacman.d/mirrorlist").apply {
                parentFile?.mkdirs()
                writeText("Server = http://mirror.archlinuxarm.org/\$arch/\$repo\n")
            }
            assertTrue("Single GeoIP mirror must be upgraded to multi-mirror failover list", SnapLinuxHardeningAndProvisionEngine.ensureArchArmMirrorlist(root))
            val upgraded = ml.readText()
            val serverLines = upgraded.lineSequence().filter { it.trim().startsWith("Server = ") }.toList()
            assertTrue("Expected at least 8 official Arch ARM mirrors, got ${serverLines.size}", serverLines.size >= 8)
            assertTrue("Regional mirror should precede GeoIP mirror.archlinuxarm.org", serverLines.first().contains("ca.us.mirror.archlinuxarm.org"))
            assertFalse("Second run must be idempotent once >=3 mirrors exist", SnapLinuxHardeningAndProvisionEngine.ensureArchArmMirrorlist(root))
        } finally {
            root.deleteRecursively()
        }

        val pacScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
            distroId = "arch_linux",
            pm = SnapLinuxContainerEngine.PackageManagerKind.PACMAN,
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4
        )
        assertShSyntaxOk("Arch Linux ARM LXQt multi-mirror install script", pacScript)
        assertTrue("Pacman script must enable multi-mirror failover", pacScript.contains("snap_ensure_arch_mirrors"))
        assertTrue("Pacman script must force-refresh DB with pacman -Syy", pacScript.contains("pacman -Syy --noconfirm"))
        assertTrue("Pacman script must rotate stale/404 mirror on failure", pacScript.contains("snap_rotate_arch_mirror"))
        assertTrue("Pacman script must install full lxqt desktop", pacScript.contains(" lxqt ") || pacScript.contains("lxqt "))
    }

    @Test
    fun `hasGuestBinary and hasRealRootfsContent reject 0-byte truncated files while accepting valid files and guest symlinks`() {
        val root = Files.createTempDirectory("snap_zero_guard_").toFile()
        try {
            val binDir = File(root, "bin").apply { mkdirs() }
            val truncatedSh = File(binDir, "sh").apply { createNewFile() }
            assertEquals(0L, truncatedSh.length())
            assertFalse("0-byte truncated /bin/sh must not pass hasGuestBinary", SnapLinuxContainerEngine.hasGuestBinary(root, "sh"))
            assertFalse("0-byte truncated /bin/sh must not pass hasRealRootfsContent", SnapLinuxContainerEngine.hasRealRootfsContent(root))

            // Guest-absolute symlink (appears dangling on Android host) must still pass!
            val symlinkBash = File(binDir, "bash")
            Files.createSymbolicLink(symlinkBash.toPath(), java.nio.file.Paths.get("/bin/busybox"))
            assertTrue("Guest-absolute symlink /bin/bash must pass hasGuestBinary", SnapLinuxContainerEngine.hasGuestBinary(root, "bash"))
            assertTrue("Guest-absolute symlink /bin/bash must pass hasRealRootfsContent", SnapLinuxContainerEngine.hasRealRootfsContent(root))

            // Writing real bytes makes /bin/sh valid
            truncatedSh.writeText("#!/bin/sh\n")
            assertTrue("Non-empty /bin/sh must pass hasGuestBinary", SnapLinuxContainerEngine.hasGuestBinary(root, "sh"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `TERMINAL_ONLY container requires versioned manifest and full CLI tools before warm-booting`() {
        val root = Files.createTempDirectory("snap_cli_warmboot_").toFile()
        try {
            val binDir = File(root, "bin").apply { mkdirs() }
            val usrBinDir = File(root, "usr/bin").apply { mkdirs() }
            File(binDir, "sh").writeText("#!/bin/sh\n")

            // Bare rootfs with only /bin/sh must NOT skip full CLI provisioning
            assertFalse(
                "TERMINAL_ONLY must not warm-boot without manifest and full CLI binaries",
                SnapLinuxHardeningAndProvisionEngine.isWarmBootReady(
                    root,
                    SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY
                )
            )

            // Install git + curl and stamp versioned manifest
            File(usrBinDir, "git").writeText("#!/bin/sh\n")
            File(usrBinDir, "curl").writeText("#!/bin/sh\n")
            SnapLinuxHardeningAndProvisionEngine.markDesktopWarmBootReady(
                distroRoot = root,
                distroId = "debian_trixie",
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY
            )
            assertTrue(
                "TERMINAL_ONLY must warm-boot once manifest + sh/git/curl are present",
                SnapLinuxHardeningAndProvisionEngine.isWarmBootReady(
                    root,
                    SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY
                )
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `SnapAssetIntegrityEngine detects qemu-share firmware, downloaded PRoot binary, and Linux required files`() {
        val filesDir = Files.createTempDirectory("snap_asset_audit_").toFile()
        try {
            // 1. Seed QEMU ROMs & UEFI firmware in real filesDir/qemu-share/
            val shareDir = File(filesDir, "qemu-share").apply { mkdirs() }
            SnapQemuHardeningEngine.REQUIRED_X86_BIOS_ROMS.forEach {
                File(shareDir, it).apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1, 2, 3, 4)) }
            }
            SnapQemuHardeningEngine.REQUIRED_UEFI_FIRMWARE_FILES.forEach {
                File(shareDir, it).apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1, 2, 3, 4)) }
            }

            // 2. Seed downloaded ELF64 ARM64 PRoot in filesDir/snaplinux_bin/proot
            val prootFile = File(SnapLinuxContainerEngine.snapLinuxBinDir(filesDir), "proot").apply {
                parentFile?.mkdirs()
                val elf = ByteArray(128)
                elf[0] = 0x7F; elf[1] = 'E'.code.toByte(); elf[2] = 'L'.code.toByte(); elf[3] = 'F'.code.toByte()
                elf[4] = 2 // ELFCLASS64
                elf[5] = 1 // ELFDATA2LSB
                elf[18] = 0xB7.toByte() // EM_AARCH64 (183)
                elf[19] = 0x00
                writeBytes(elf)
                setExecutable(true, false)
            }
            assertTrue(prootFile.isFile)

            // 3. Seed hardened Linux rootfs
            val linuxRoot = File(filesDir, "snaplinux_containers/c1/rootfs").apply { mkdirs() }
            File(linuxRoot, "bin").mkdirs()
            File(linuxRoot, "bin/sh").writeText("#!/bin/sh\n")
            SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(linuxRoot, "debian_trixie")

            val report = SnapAssetIntegrityEngine.auditAllEngines(
                filesDir = filesDir,
                nativeLibraryDir = null,
                linuxRootDir = linuxRoot
            )
            val romItem = report.items.first { it.name == "BIOS / VGA ROM Pack" }
            val uefiItem = report.items.first { it.name == "UEFI Firmware (CODE/VARS)" }
            val prootItem = report.items.first { it.name == "ARM64 PRoot Binary" }
            val shellItem = report.items.first { it.name == "Core Shell (/bin/sh)" }
            val pulseItem = report.items.first { it.name == "etc/pulse/client.conf" }
            val glibItem = report.items.first { it.name == "root/.config/glib-2.0/settings" }

            assertEquals("QEMU ROMs in qemu-share must report OK", SnapAssetIntegrityEngine.AssetStatus.OK, romItem.status)
            assertEquals("QEMU UEFI in qemu-share must report OK", SnapAssetIntegrityEngine.AssetStatus.OK, uefiItem.status)
            assertEquals("Downloaded PRoot binary must report OK", SnapAssetIntegrityEngine.AssetStatus.OK, prootItem.status)
            assertEquals("Core shell must report OK", SnapAssetIntegrityEngine.AssetStatus.OK, shellItem.status)
            assertEquals("PulseAudio client.conf must report OK", SnapAssetIntegrityEngine.AssetStatus.OK, pulseItem.status)
            assertEquals("GLib settings dir must report OK", SnapAssetIntegrityEngine.AssetStatus.OK, glibItem.status)
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test
    fun `WineV2SharpnessAndStorageEngine preflightVerifyCoreRuntimeDlls auto-repairs missing ucrtbase, vcruntime140, and d3dcompiler_47`() {
        val tmp = Files.createTempDirectory("snap_wine_core_dll_").toFile()
        try {
            val wineRoot = File(tmp, "wine_root").apply { mkdirs() }
            val prefixDir = File(tmp, "prefix").apply { mkdirs() }
            val x64Dir = File(wineRoot, "lib/wine/x86_64-windows").apply { mkdirs() }
            val x86Dir = File(wineRoot, "lib/wine/i386-windows").apply { mkdirs() }
            val dllNames = listOf("ucrtbase.dll", "vcruntime140.dll", "d3dcompiler_47.dll")
            dllNames.forEach { dll ->
                File(x64Dir, dll).writeBytes("MZ-PE64-$dll".toByteArray())
                File(x86Dir, dll).writeBytes("MZ-PE32-$dll".toByteArray())
            }

            val report = kotlinx.coroutines.runBlocking {
                WineV2SharpnessAndStorageEngine.preflightVerifyCoreRuntimeDlls(prefixDir, wineRoot)
            }
            assertTrue("All core runtime DLLs must be present after preflight repair", report.allPresent)
            assertEquals("Expected 6 repaired DLL copies (3 sys32 + 3 syswow64)", 6, report.repairedCount)
            dllNames.forEach { dll ->
                assertTrue("system32/$dll must exist", File(prefixDir, "drive_c/windows/system32/$dll").length() > 0L)
                assertTrue("syswow64/$dll must exist", File(prefixDir, "drive_c/windows/syswow64/$dll").length() > 0L)
            }
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `Linux XML validation is XXE-safe and warm-boot idempotent for Thunar uca, xfce4-panel, and xfce4-desktop`() {
        assertFalse(
            "Empty XML must fail validation",
            SnapLinuxPowerOsSuiteEngine.validateXmlWellFormed("   ")
        )
        assertFalse(
            "DOCTYPE XXE payload must be rejected",
            SnapLinuxPowerOsSuiteEngine.validateXmlWellFormed("<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><a/>")
        )
        assertFalse(
            "Malformed unescaped ampersand must be rejected",
            SnapLinuxPowerOsSuiteEngine.validateXmlWellFormed("<actions><action><name>A & B</name></action></actions>")
        )

        val home = Files.createTempDirectory("snap_xml_idem_").toFile()
        try {
            assertTrue(
                "First call must generate uca.xml",
                SnapLinuxPowerOsSuiteEngine.ensureValidThunarCustomActionsXml(home)
            )
            assertFalse(
                "Second warm-boot call must NOT rewrite valid uca.xml",
                SnapLinuxPowerOsSuiteEngine.ensureValidThunarCustomActionsXml(home)
            )
            assertTrue(
                "First call must generate xfce4-panel.xml",
                SnapLinuxPowerOsSuiteEngine.sanitizeXfcePanelXmlIfNeeded(home)
            )
            assertFalse(
                "Second warm-boot call must NOT rewrite valid xfce4-panel.xml",
                SnapLinuxPowerOsSuiteEngine.sanitizeXfcePanelXmlIfNeeded(home)
            )
            assertTrue(
                "First call must generate xfce4-desktop.xml",
                SnapLinuxPowerOsSuiteEngine.ensureSnapMonitorXfdesktopXmlIfNeeded(home)
            )
            assertFalse(
                "Second warm-boot call must NOT rewrite valid xfce4-desktop.xml",
                SnapLinuxPowerOsSuiteEngine.ensureSnapMonitorXfdesktopXmlIfNeeded(home)
            )
        } finally {
            home.deleteRecursively()
        }
    }

    @Test
    fun `XFCE4 xfwm4 wait gates xprop cleanly, Tier 2 includes xprop across all PMs, and Linux X11 client log is deduplicated`() {
        val xfceScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertShSyntaxOk("XFCE4 xprop-gated session script", xfceScript)
        assertTrue("XFCE4 script must track _wm_has_xprop", xfceScript.contains("_wm_has_xprop=1"))
        assertFalse(
            "XFCE4 script must not break early at 0.6s when xprop is absent",
            xfceScript.contains("elif [ \"\$_wm_wait\" -ge 6 ]")
        )
        assertTrue(
            "XFCE4 6s warning must only fire when xprop was actually available",
            xfceScript.contains("[ \"\$_wm_has_xprop\" -eq 1 ] && [ \"\$_wm_registered\" -eq 0 ]")
        )

        assertTrue(
            "APT Tier 2 must include x11-utils (xprop)",
            SnapLinuxHardeningAndProvisionEngine.tier2OptionalPlumbingPackages(SnapLinuxContainerEngine.PackageManagerKind.APT).contains("x11-utils")
        )
        assertTrue(
            "APK Tier 2 must include xprop",
            SnapLinuxHardeningAndProvisionEngine.tier2OptionalPlumbingPackages(SnapLinuxContainerEngine.PackageManagerKind.APK).contains("xprop")
        )
        assertTrue(
            "PACMAN Tier 2 must include xorg-xprop",
            SnapLinuxHardeningAndProvisionEngine.tier2OptionalPlumbingPackages(SnapLinuxContainerEngine.PackageManagerKind.PACMAN).contains("xorg-xprop")
        )
        assertTrue(
            "DNF Tier 2 must include xprop",
            SnapLinuxHardeningAndProvisionEngine.tier2OptionalPlumbingPackages(SnapLinuxContainerEngine.PackageManagerKind.DNF).contains("xprop")
        )

        val sessionSrc = File("src/main/java/com/ruralerides/snapvm/engine/SnapLinuxDesktopSessionManager.kt").readText()
        assertFalse(
            "Session manager must not emit duplicate X11 client connected log line",
            sessionSrc.contains("connected to DISPLAY=\${candidateLease.displayEnvTcp}")
        )
    }

    @Test
    fun `Wine buildWineProcessEnv honors leased displayNumber and WineContainerProcessManager auto-provisions FEXCore and forwards displayNumber`() {
        val tmp = Files.createTempDirectory("snap_wine_disp_").toFile()
        try {
            val wineRoot = File(tmp, "wine_rootfs/bionic_proton_11_arm64ec").apply { mkdirs() }
            val prefixDir = File(tmp, "wine_prefixes/wine_prefix_vm_3").apply { mkdirs() }
            val env1 = com.ruralerides.snapvm.engine.WineLaunchSpecBuilder.buildWineProcessEnv(
                filesDir = tmp,
                wineRootfs = wineRoot,
                nativeLibraryDir = "",
                prefixDir = prefixDir,
                displayNumber = 1
            )
            assertEquals("Leased display :1 must route to 127.0.0.1:1 (TCP 6001)", "127.0.0.1:1", env1["DISPLAY"])

            val env3 = com.ruralerides.snapvm.engine.WineLaunchSpecBuilder.buildWineProcessEnv(
                filesDir = tmp,
                wineRootfs = wineRoot,
                nativeLibraryDir = "",
                prefixDir = prefixDir,
                displayNumber = 3
            )
            assertEquals("Leased display :3 must route to 127.0.0.1:3 (TCP 6003)", "127.0.0.1:3", env3["DISPLAY"])
        } finally {
            tmp.deleteRecursively()
        }

        val wineMgrSrc = File("src/main/java/com/ruralerides/snapvm/engine/WineContainerProcessManager.kt").readText()
        assertTrue(
            "WineContainerProcessManager must expose activeWineDisplayNumber()",
            wineMgrSrc.contains("private fun activeWineDisplayNumber(): Int")
        )
        assertTrue(
            "WineContainerProcessManager must pass displayNumber = activeWineDisplayNumber() to secondary apps",
            wineMgrSrc.contains("displayNumber = activeWineDisplayNumber()")
        )
        assertTrue(
            "WineContainerProcessManager must auto-provision FEXCORE_ARM64EC_DLL_PACK when missing on ARM64EC launch",
            wineMgrSrc.contains("VmAssetDownloadManager.provisionAssetAndAwait") &&
                wineMgrSrc.contains("VmAssetId.FEXCORE_ARM64EC_DLL_PACK")
        )
    }

    @Test
    fun `FEXCore pack filter rejects non-FEX arm64ec archives and extractor rejects 0-DLL packs while wiring valid PE DLLs`() {
        // 1. Strict filename filter
        assertTrue(com.ruralerides.snapvm.engine.VmAssetDownloadManager.isStrictFexCoreDllPackName("FEXCore-2609.wcp"))
        assertTrue(com.ruralerides.snapvm.engine.VmAssetDownloadManager.isStrictFexCoreDllPackName("fexcore_2508.1.wcp.xz"))
        assertFalse("Must reject dxvk-arm64ec.wcp", com.ruralerides.snapvm.engine.VmAssetDownloadManager.isStrictFexCoreDllPackName("dxvk-2.5.3-arm64ec.wcp"))
        assertFalse("Must reject vkd3d-arm64ec.wcp", com.ruralerides.snapvm.engine.VmAssetDownloadManager.isStrictFexCoreDllPackName("vkd3d-proton-arm64ec.wcp"))
        assertFalse("Must reject wine-arm64ec.wcp", com.ruralerides.snapvm.engine.VmAssetDownloadManager.isStrictFexCoreDllPackName("wine-10-arm64ec.wcp"))
        assertFalse("Must reject proton-arm64ec.wcp", com.ruralerides.snapvm.engine.VmAssetDownloadManager.isStrictFexCoreDllPackName("proton-11-arm64ec.wcp"))
        assertFalse("Must reject Unix-only FEXCore-2609-unix.wcp", com.ruralerides.snapvm.engine.VmAssetDownloadManager.isStrictFexCoreDllPackName("FEXCore-2609-unix.wcp"))

        fun writeTarXz(outFile: File, entries: Map<String, ByteArray>) {
            outFile.outputStream().use { fos ->
                org.tukaani.xz.XZOutputStream(fos, org.tukaani.xz.LZMA2Options(1)).use { xz ->
                    entries.forEach { (path, bytes) ->
                        val header = ByteArray(512)
                        val nameBytes = path.toByteArray(Charsets.UTF_8)
                        System.arraycopy(nameBytes, 0, header, 0, nameBytes.size.coerceAtMost(100))
                        "0000644\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 100)
                        "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 108)
                        "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 116)
                        String.format(java.util.Locale.ROOT, "%011o\u0000", bytes.size).toByteArray(Charsets.US_ASCII).copyInto(header, 124)
                        "00000000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 136)
                        for (i in 148 until 156) header[i] = ' '.code.toByte()
                        header[156] = '0'.code.toByte()
                        "ustar\u000000".toByteArray(Charsets.US_ASCII).copyInto(header, 257)
                        var sum = 0
                        for (b in header) sum += (b.toInt() and 0xFF)
                        String.format(java.util.Locale.ROOT, "%06o\u0000 ", sum).toByteArray(Charsets.US_ASCII).copyInto(header, 148)
                        xz.write(header)
                        xz.write(bytes)
                        val rem = bytes.size % 512
                        if (rem != 0) xz.write(ByteArray(512 - rem))
                    }
                    xz.write(ByteArray(1024))
                }
            }
        }

        val tmp = Files.createTempDirectory("snap_fex_extract_").toFile()
        try {
            val fakePe = ByteArray(2048).apply { this[0] = 0x4D; this[1] = 0x5A } // MZ header
            val arm64Root = File(tmp, "wine_rootfs/bionic_proton_11_arm64ec").apply { mkdirs() }

            // 2. Archive containing only d3d11.dll (0 FEXCore DLLs) MUST throw IOException and delete bad archive
            val badWcp = File(tmp, "dxvk-arm64ec.wcp")
            writeTarXz(badWcp, mapOf("system32/d3d11.dll" to fakePe))
            var threw = false
            try {
                com.ruralerides.snapvm.engine.VmAssetDownloadManager.extractAndInstallFexCoreDllPack(badWcp, tmp)
            } catch (_: java.io.IOException) {
                threw = true
            }
            assertTrue("Non-FEXCore archive must throw IOException to trigger mirror failover", threw)
            assertFalse("Rejected non-FEXCore archive must be deleted", badWcp.exists())

            // 3. Valid FEXCore .wcp MUST extract and wire libarm64ecfex.dll + libwow64fex.dll into all runtime slots
            val goodWcp = File(tmp, "FEXCore-2609.wcp")
            writeTarXz(
                goodWcp,
                mapOf(
                    "system32/libarm64ecfex.dll" to fakePe,
                    "system32/libwow64fex.dll" to fakePe
                )
            )
            val installed = com.ruralerides.snapvm.engine.VmAssetDownloadManager.extractAndInstallFexCoreDllPack(goodWcp, tmp)
            assertEquals("Expected both libarm64ecfex.dll and libwow64fex.dll installed", 2, installed.size)
            assertTrue(File(tmp, "wine_fexcore_dlls/system32/libarm64ecfex.dll").length() == 2048L)
            assertTrue(File(tmp, "wine_fexcore_dlls/system32/libwow64fex.dll").length() == 2048L)
            assertTrue(File(arm64Root, "lib/wine/aarch64-windows/libarm64ecfex.dll").length() == 2048L)
            assertTrue(File(arm64Root, "lib/wine/arm64ec-windows/libarm64ecfex.dll").length() == 2048L)

            val env = linkedMapOf<String, String>()
            val prefixDir = File(tmp, "wine_prefixes/wine_prefix_vm_3").apply { mkdirs() }
            val probe = com.ruralerides.snapvm.engine.WineEngineFutureGuard.applyArm64EcAndAvxEnvironment(
                wineRoot = arm64Root,
                prefixDir = prefixDir,
                env = env,
                preferArm64Ec = true,
                enableAvx = true,
                filesDir = tmp
            )
            assertEquals("libarm64ecfex.dll", env["HODLL64"])
            assertEquals("libwow64fex.dll", env["HODLL"])
            assertTrue("Active translator label should confirm FEXCore", probe.activeTranslatorLabel.contains("FEXCore"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `Pacman PRoot hardening disables unwritable keyring signature blocks and cleans stale locks`() {
        val root = Files.createTempDirectory("snap_pacman_keyring_").toFile()
        try {
            val conf = File(root, "etc/pacman.conf").apply {
                parentFile?.mkdirs()
                writeText(
                    """
                    [options]
                    CheckSpace
                    #DisableSandbox
                    SigLevel    = Required DatabaseOptional
                    LocalFileSigLevel = Required

                    [core]
                    SigLevel = PackageRequired
                    Include = /etc/pacman.d/mirrorlist
                    """.trimIndent() + "\n"
                )
            }
            val dbLock = File(root, "var/lib/pacman/db.lck").apply { parentFile?.mkdirs(); writeText("1234") }
            val staleSock = File(root, "etc/pacman.d/gnupg/S.gpg-agent").apply { parentFile?.mkdirs(); writeText("") }

            assertTrue(SnapLinuxHardeningAndProvisionEngine.hardenPacmanConfig(root))
            val updated = conf.readText()
            assertTrue("Must enable DisableSandbox", updated.lines().any { it.trim() == "DisableSandbox" })
            assertTrue("Must comment out CheckSpace", updated.lines().any { it.trim() == "#CheckSpace" })
            assertTrue("Must rewrite SigLevel to Never for PRoot", updated.lines().any { it.trim() == "SigLevel = Never" })
            assertFalse("Must not leave SigLevel = Required", updated.contains("SigLevel    = Required"))
            assertFalse("Must not leave SigLevel = PackageRequired", updated.contains("PackageRequired"))
            assertTrue("Must set LocalFileSigLevel = Optional", updated.lines().any { it.trim() == "LocalFileSigLevel = Optional" })
            assertFalse("Must remove stale /var/lib/pacman/db.lck", dbLock.exists())
            assertFalse("Must remove stale gnupg agent socket", staleSock.exists())

            val pacScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
                distroId = "arch_linux",
                pm = SnapLinuxContainerEngine.PackageManagerKind.PACMAN,
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                includeTier2 = true
            )
            assertTrue("In-guest PACMAN script must enforce SigLevel = Never", pacScript.contains("SigLevel = Never"))
            assertTrue("In-guest PACMAN script must clean gnupg locks/sockets", pacScript.contains("/etc/pacman.d/gnupg/S.*"))
            assertTrue("In-guest PACMAN script must pass --overwrite '*' to prevent pre-seeded file conflicts", pacScript.contains("--overwrite '*'"))
            assertTrue(
                "PackageManagerKind.PACMAN installPrefix must include --overwrite '*'",
                SnapLinuxContainerEngine.PackageManagerKind.PACMAN.installPrefix.contains("--overwrite '*'")
            )
            assertShSyntaxOk("pacman_keyring_hardened_install.sh", pacScript)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `Recovery Watchdog repair label is PM-aware and SnapAI diagnoses pacman keyring and file conflict errors without GPU false positive`() {
        assertEquals(
            "Repair APT/DPKG",
            SnapLinuxDesktopSessionManager.repairActionLabel(SnapLinuxContainerEngine.PackageManagerKind.APT)
        )
        assertEquals(
            "Repair Pacman / Keyring",
            SnapLinuxDesktopSessionManager.repairActionLabel(SnapLinuxContainerEngine.PackageManagerKind.PACMAN)
        )
        assertEquals(
            "Repair APK",
            SnapLinuxDesktopSessionManager.repairActionLabel(SnapLinuxContainerEngine.PackageManagerKind.APK)
        )
        assertEquals(
            "Repair DNF",
            SnapLinuxDesktopSessionManager.repairActionLabel(SnapLinuxContainerEngine.PackageManagerKind.DNF)
        )

        val overlaySrc = File("src/main/java/com/ruralerides/snapvm/ui/components/SnapLinuxSplashAndRecoveryOverlays.kt")
            .takeIf { it.isFile }
            ?: File("app/src/main/java/com/ruralerides/snapvm/ui/components/SnapLinuxSplashAndRecoveryOverlays.kt")
        val overlayText = overlaySrc.readText()
        assertTrue(
            "Recovery Watchdog button must use dynamic repairActionLabel",
            overlayText.contains("SnapLinuxDesktopSessionManager.repairActionLabel(session.activePackageManager)")
        )
        assertFalse(
            "Recovery Watchdog button must not hardcode Repair APT/DPKG",
            overlayText.contains("Text(\"Repair APT/DPKG\"")
        )

        val liveKeyringLog = """
            Packages (180) libglib2.0-0 libglvnd-1.7.0 xfce4-panel-4.20
            error: keyring is not writable
            error: required key missing from keyring
            error: failed to commit transaction (unexpected error)
            Errors occurred, no packages were upgraded.
            [SnapLinux ERROR] Core XFCE4 Full Desktop install failed (exit=100). Tap 'Repair Pacman / Keyring' or 'Retry Provision'.
        """.trimIndent()

        val report = com.ruralerides.snapvm.engine.SnapAiLocalEngine.analyzeCrashLog(liveKeyringLog)
        assertEquals("HIGH", report.severity)
        assertTrue("Expected Pacman keyring root cause, got: ${report.rootCauseTitle}", report.rootCauseTitle.contains("Keyring", ignoreCase = true))
        assertFalse("Must NOT misdiagnose as No Fatal Crash", report.rootCauseTitle.contains("No Fatal Crash", ignoreCase = true))

        val hint = SnapLinuxDesktopSessionManager.diagnoseLinuxCrashHeuristics(
            liveKeyringLog,
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN
        )
        assertTrue("Hint must mention Pacman keyring & Repair Pacman / Keyring, got: $hint", hint.contains("Repair Pacman / Keyring"))
        assertFalse("Must NOT falsely report GPU driver mismatch on libglib/libglvnd package names", hint.contains("GPU driver mismatch", ignoreCase = true))

        val liveConflictLog = """
            thunar: /usr/share/applications/thunar.desktop exists in filesystem
            Errors occurred, no packages were upgraded.
            [SnapLinux ERROR] Core XFCE4 Full Desktop install failed (exit=100). Tap 'Repair Pacman / Keyring' or 'Retry Provision'.
        """.trimIndent()
        val conflictReport = com.ruralerides.snapvm.engine.SnapAiLocalEngine.analyzeCrashLog(liveConflictLog)
        assertEquals("HIGH", conflictReport.severity)
        assertTrue("Expected Pacman File Conflict title, got: ${conflictReport.rootCauseTitle}", conflictReport.rootCauseTitle.contains("File Conflict", ignoreCase = true))
        val conflictHint = SnapLinuxDesktopSessionManager.diagnoseLinuxCrashHeuristics(
            liveConflictLog,
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN
        )
        assertTrue("Conflict hint must explain --overwrite '*' and Repair Pacman / Keyring, got: $conflictHint", conflictHint.contains("--overwrite") && conflictHint.contains("Repair Pacman / Keyring"))
    }

    @Test
    fun `All package managers and PRoot installers run fully non-interactive with automatic yes confirmation`() {
        val aptScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
            distroId = "debian_13",
            pm = SnapLinuxContainerEngine.PackageManagerKind.APT,
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertTrue("APT must export DEBIAN_FRONTEND=noninteractive", aptScript.contains("DEBIAN_FRONTEND=noninteractive"))
        assertTrue("APT must export DEBCONF_NONINTERACTIVE_SEEN=true", aptScript.contains("DEBCONF_NONINTERACTIVE_SEEN=true"))
        assertTrue("APT must pass -y and --force-confold", aptScript.contains("-y") && aptScript.contains("--force-confold"))
        assertShSyntaxOk("apt_autoyes.sh", aptScript)

        val pacScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
            distroId = "arch_linux",
            pm = SnapLinuxContainerEngine.PackageManagerKind.PACMAN,
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertTrue("Pacman must pass --noconfirm", pacScript.contains("--noconfirm"))
        assertTrue("Pacman must pass --ask=4 to auto-confirm conflict removals", pacScript.contains("--ask=4"))
        assertTrue("Pacman must pass --overwrite '*'", pacScript.contains("--overwrite '*'"))
        assertShSyntaxOk("pacman_autoyes.sh", pacScript)

        val apkScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
            distroId = "alpine",
            pm = SnapLinuxContainerEngine.PackageManagerKind.APK,
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertTrue("APK must pass --no-interactive", apkScript.contains("--no-interactive"))
        assertShSyntaxOk("apk_autoyes.sh", apkScript)

        val dnfScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
            distroId = "fedora",
            pm = SnapLinuxContainerEngine.PackageManagerKind.DNF,
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertTrue("DNF must pass -y --assumeyes", dnfScript.contains("-y --assumeyes"))
        assertShSyntaxOk("dnf_autoyes.sh", dnfScript)

        assertTrue(SnapLinuxContainerEngine.PackageManagerKind.APT.installPrefix.contains("DEBCONF_NONINTERACTIVE_SEEN=true"))
        assertTrue(SnapLinuxContainerEngine.PackageManagerKind.PACMAN.installPrefix.contains("--ask=4"))
        assertTrue(SnapLinuxContainerEngine.PackageManagerKind.APK.installPrefix.contains("--no-interactive"))
        assertTrue(SnapLinuxContainerEngine.PackageManagerKind.DNF.installPrefix.contains("--assumeyes"))

        val containerSrc = File("src/main/java/com/ruralerides/snapvm/engine/SnapLinuxContainerEngine.kt")
            .takeIf { it.isFile }
            ?: File("app/src/main/java/com/ruralerides/snapvm/engine/SnapLinuxContainerEngine.kt")
        val text = containerSrc.readText()
        assertTrue("PRoot script runner must auto-confirm stdin by default", text.contains("autoConfirmStdin: Boolean = true"))
        assertTrue("PRoot runner must write y\\n lines and close stdin", text.contains("stdin.write(\"y\\n\".repeat(128)"))
    }

    @Test
    fun `PRoot runtime adopts proot-distro and debian-noroot flags, stdio device binds, shims, and per-distro hardening`() {
        val tmp = Files.createTempDirectory("snap_proot_distro_parity_").toFile()
        try {
            val filesDir = File(tmp, "files").apply { mkdirs() }
            val cacheDir = File(tmp, "cache").apply { mkdirs() }
            val root = File(tmp, "containers/debian_13/rootfs").apply { mkdirs() }
            File(root, "sbin").mkdirs()

            val fakeProot = File(tmp, "snaplinux_bin/proot").apply {
                parentFile?.mkdirs()
                writeText(
                    """
                    #!/bin/sh
                    cat <<'EOF'
                    Usage: proot [option] ... [command]
                      --link2symlink    Replace hard links with symlinks
                      --kill-on-exit    Kill all processes on command exit
                      --sysvipc         Handle System V IPC syscalls in proot
                      -L                Correct the size returned from lstat for link folders
                    EOF
                    """.trimIndent() + "\n"
                )
                setExecutable(true, false)
            }

            val caps = SnapLinuxHardeningAndProvisionEngine.probeProotCapabilities(fakeProot)
            assertTrue("Must detect --link2symlink from proot --help", caps.supportsLink2Symlink)
            assertTrue("Must detect --kill-on-exit from proot --help", caps.supportsKillOnExit)
            assertTrue("Must detect --sysvipc from proot --help", caps.supportsSysvIpc)
            assertTrue("Must detect -L from proot --help", caps.supportsShortL)

            val (cmd, _) = SnapLinuxContainerEngine.buildProotCommand(
                filesDir = filesDir,
                cacheDir = cacheDir,
                prootBinary = fakeProot,
                distroRoot = root,
                guestCommand = listOf("/bin/sh", "-c", "true")
            )
            assertTrue("Must pass --sysvipc when supported", cmd.contains("--sysvipc"))
            assertTrue("Must pass -L when supported", cmd.contains("-L"))
            assertTrue("Must bind /dev/urandom:/dev/random", cmd.contains("/dev/urandom:/dev/random"))
            assertTrue("Must bind /proc/self/fd:/dev/fd", cmd.contains("/proc/self/fd:/dev/fd"))
            assertTrue("Must bind /proc/self/fd/0:/dev/stdin", cmd.contains("/proc/self/fd/0:/dev/stdin"))
            assertTrue("Must bind /proc/self/fd/1:/dev/stdout", cmd.contains("/proc/self/fd/1:/dev/stdout"))
            assertTrue("Must bind /proc/self/fd/2:/dev/stderr", cmd.contains("/proc/self/fd/2:/dev/stderr"))

            // Debian/APT hardening: /run/dbus, /run/user/0, dual policy-rc.d, ischroot & systemd-detect-virt shims
            SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                distroRoot = root,
                distroId = "debian_13",
                pkgManager = SnapLinuxContainerEngine.PackageManagerKind.APT
            )
            assertTrue("Must pre-create /run/dbus", File(root, "run/dbus").isDirectory)
            assertTrue("Must pre-create /run/user/0", File(root, "run/user/0").isDirectory)
            assertTrue("Must write /usr/sbin/policy-rc.d", File(root, "usr/sbin/policy-rc.d").isFile)
            assertTrue("Must also write /sbin/policy-rc.d when /sbin is a real dir", File(root, "sbin/policy-rc.d").isFile)
            val ischroot = File(root, "usr/local/bin/ischroot")
            assertTrue("Must install PRoot-safe /usr/local/bin/ischroot", ischroot.isFile && ischroot.readText().contains("exit 0"))
            val detectVirt = File(root, "usr/local/bin/systemd-detect-virt")
            assertTrue("Must install PRoot-safe /usr/local/bin/systemd-detect-virt", detectVirt.isFile && detectVirt.readText().contains("echo container"))

            // Arch Pacman hardening: IgnorePkg kernel/firmware/mkinitcpio guard
            val archRoot = File(tmp, "containers/arch_linux/rootfs").apply { mkdirs() }
            File(archRoot, "etc/pacman.conf").apply {
                parentFile?.mkdirs()
                writeText("[options]\nCheckSpace\nSigLevel = Required\n")
            }
            SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                distroRoot = archRoot,
                distroId = "arch_linux",
                pkgManager = SnapLinuxContainerEngine.PackageManagerKind.PACMAN
            )
            val archConf = File(archRoot, "etc/pacman.conf").readText()
            assertTrue("Arch pacman.conf must ignore kernel/firmware packages in PRoot", archConf.contains("IgnorePkg =") && archConf.contains("linux-aarch64") && archConf.contains("mkinitcpio"))

            // Fedora DNF hardening: tsflags=nocaps + assumeyes=True + skip_if_unavailable=True
            val fedoraRoot = File(tmp, "containers/fedora/rootfs").apply { mkdirs() }
            SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                distroRoot = fedoraRoot,
                distroId = "fedora",
                pkgManager = SnapLinuxContainerEngine.PackageManagerKind.DNF
            )
            val dnfConf = File(fedoraRoot, "etc/dnf/dnf.conf").readText()
            assertTrue("Fedora dnf.conf must set tsflags=nocaps", dnfConf.contains("tsflags=nocaps"))
            assertTrue("Fedora dnf.conf must set assumeyes=True", dnfConf.contains("assumeyes=True"))
            val dnfScript = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
                distroId = "fedora",
                pm = SnapLinuxContainerEngine.PackageManagerKind.DNF,
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
            )
            assertTrue("Fedora install script must pass --setopt=tsflags=nocaps", dnfScript.contains("--setopt=tsflags=nocaps"))
            assertTrue("DNF installPrefix must pass --setopt=tsflags=nocaps", SnapLinuxContainerEngine.PackageManagerKind.DNF.installPrefix.contains("--setopt=tsflags=nocaps"))
            assertShSyntaxOk("fedora_nocaps_install.sh", dnfScript)

            // Alpine host-side community repo enablement
            val alpineRoot = File(tmp, "containers/alpine/rootfs").apply { mkdirs() }
            val apkRepos = File(alpineRoot, "etc/apk/repositories").apply {
                parentFile?.mkdirs()
                writeText(
                    """
                    https://dl-cdn.alpinelinux.org/alpine/v3.21/main
                    #https://dl-cdn.alpinelinux.org/alpine/v3.21/community
                    """.trimIndent() + "\n"
                )
            }
            SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                distroRoot = alpineRoot,
                distroId = "alpine",
                pkgManager = SnapLinuxContainerEngine.PackageManagerKind.APK
            )
            assertTrue(
                "Alpine host-side hardening must uncomment community repository",
                apkRepos.readText().lines().any { it.trim() == "https://dl-cdn.alpinelinux.org/alpine/v3.21/community" }
            )
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `deep audit - Linux session scripts pass sh -n for all DEs with dbus-daemon fallback, XDG_CONFIG_DIRS, KDE Plasma 5+6 detect, and live DNS preservation`() {
        val tmp = Files.createTempDirectory("snapvm_deep_linux_session_audit").toFile()
        try {
            val root = File(tmp, "rootfs").apply { mkdirs() }
            val liveDns = listOf("10.0.0.53", "192.168.1.1")
            SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                distroRoot = root,
                distroId = "debian_13",
                pkgManager = SnapLinuxContainerEngine.PackageManagerKind.APT,
                liveDnsServers = liveDns
            )
            val resolv = File(root, "etc/resolv.conf").readText()
            assertTrue("Live host DNS 10.0.0.53 must be preserved in resolv.conf", resolv.contains("nameserver 10.0.0.53"))
            assertTrue("Live host DNS 192.168.1.1 must be preserved in resolv.conf", resolv.contains("nameserver 192.168.1.1"))

            for (profile in SnapLinuxContainerEngine.DesktopGuiProfile.entries) {
                val safeCfg = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                    containerId = "test_${profile.name}",
                    name = "Test ${profile.name}",
                    distroId = "debian_13",
                    safeModeForced = (profile == SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA)
                )
                val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                    desktopProfile = profile,
                    config = safeCfg,
                    enableConkyHud = false,
                    isAdrenoGpu = true,
                    pulseServerEndpoint = "127.0.0.1:4713",
                    dpi = 120,
                    scaleFactor = 1.25f,
                    displayNumber = 10,
                    timezoneId = "UTC"
                )
                assertShSyntaxOk("session_${profile.name}.sh", script)
                assertTrue("${profile.name} must export XDG_CONFIG_DIRS=/etc/xdg", script.contains("export XDG_CONFIG_DIRS=\"/etc/xdg\""))
                assertTrue("${profile.name} must export XDG_CACHE_HOME=/root/.cache", script.contains("export XDG_CACHE_HOME=\"/root/.cache\""))
                assertTrue(
                    "${profile.name} must provide dbus-daemon --session fallback when dbus-run-session is absent",
                    script.contains("dbus-daemon --session --address=\"unix:path=/tmp/runtime-root/bus\"")
                )
            }

            val lxqtScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4
            )
            assertTrue("LXQt must include early-exit Openbox+lxqt-panel fallback", lxqtScript.contains("_lxqt_fallback") && lxqtScript.contains("lxqt-panel"))

            val mateScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28
            )
            assertTrue("MATE must include early-exit Marco+mate-panel fallback", mateScript.contains("_mate_fallback") && mateScript.contains("marco --no-composite"))

            val kdeScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA,
                config = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                    containerId = "test_kde",
                    name = "Test KDE",
                    distroId = "debian_13",
                    safeModeForced = true
                )
            )
            assertTrue("KDE Plasma must dynamically detect Plasma 6 vs 5", kdeScript.contains("export KDE_SESSION_VERSION=\"6\"") && kdeScript.contains("export KDE_SESSION_VERSION=\"5\""))
            assertTrue("KDE Plasma must export KWIN_X11_NO_SYNC_TO_VBLANK=1", kdeScript.contains("export KWIN_X11_NO_SYNC_TO_VBLANK=\"1\""))
            assertTrue("KDE Plasma Safe Mode must export QT_QUICK_BACKEND=software", kdeScript.contains("export QT_QUICK_BACKEND=\"software\""))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `deep audit - Wine Bionic STAGING_SHARED_MEMORY=0 invariant, FEXCore defaults, and 16KB + Stage-1 FEX hardware guard`() {
        val tmp = Files.createTempDirectory("snapvm_deep_wine_audit").toFile()
        try {
            val filesDir = File(tmp, "files").apply { mkdirs() }
            val cacheDir = File(tmp, "cache").apply { mkdirs() }
            val prefixDir = File(tmp, "prefix").apply { mkdirs() }
            val wineRoot = File(filesDir, "wine_rootfs/bionic_proton_11_arm64ec").apply { mkdirs() }
            val wineBin = File(wineRoot, "bin/wine64").apply {
                parentFile?.mkdirs()
                val hdr = ByteArray(64)
                hdr[0] = 0x7F; hdr[1] = 'E'.code.toByte(); hdr[2] = 'L'.code.toByte(); hdr[3] = 'F'.code.toByte()
                hdr[4] = 2; hdr[5] = 1
                hdr[18] = 0xB7.toByte(); hdr[19] = 0x00
                writeBytes(hdr)
            }
            assertTrue(wineBin.isFile)
            File(wineRoot, "lib/wine/aarch64-windows/libarm64ecfex.dll").apply {
                parentFile?.mkdirs()
                writeBytes(ByteArray(128) { 0x4D })
            }
            File(wineRoot, "lib/wine/aarch64-windows/libwow64fex.dll").apply {
                parentFile?.mkdirs()
                writeBytes(ByteArray(128) { 0x4D })
            }

            val wiredEnv = WineBinaryWiringAndStabilityEngine.buildHardenedLaunchEnv(
                filesDir = filesDir,
                cacheDir = cacheDir,
                prefixDir = prefixDir,
                prefixId = "p1",
                displayNumber = 1,
                isArm64EcOrX86_64Proton = true
            )
            assertEquals("Android Bionic Wine must set STAGING_SHARED_MEMORY=0", "0", wiredEnv["STAGING_SHARED_MEMORY"])

            val fexEnv = linkedMapOf("FEX_MULTIBLOCK" to "0")
            val probe = WineEngineFutureGuard.applyArm64EcAndAvxEnvironment(
                wineRoot = wineRoot,
                prefixDir = prefixDir,
                env = fexEnv,
                preferArm64Ec = true,
                enableAvx = true,
                filesDir = filesDir
            )
            assertTrue("Probe must detect libarm64ecfex.dll", probe.hasArm64EcFex)
            assertEquals("1", fexEnv["SNAPVM_ARM64EC_ACTIVE"])
            assertEquals("1", fexEnv["FEX_TSOENABLED"])
            assertEquals("1", fexEnv["FEX_VECTORTSOENABLED"])
            assertEquals("0", fexEnv["FEX_HALFBARRIERTSOENABLED"])
            assertEquals("0", fexEnv["FEX_X87REDUCEDPRECISION"])
            assertEquals("0", fexEnv["FEX_VOLATILEMETADATA"])
            assertEquals("Explicit user override FEX_MULTIBLOCK=0 must be preserved", "0", fexEnv["FEX_MULTIBLOCK"])

            val fex16kEnv = linkedMapOf(
                "SNAPVM_ARM64EC_ACTIVE" to "1",
                "HODLL64" to "libarm64ecfex.dll",
                "FEX_TSOENABLED" to "0",
                "FEX_HALFBARRIERTSOENABLED" to "1"
            )
            WineContainerProcessManager.applyHardwareSafeWineEnv(
                env = fex16kEnv,
                pageSizeBytes = 16384L,
                vaBits = 39,
                hwSafeRetryStage = 0,
                forceSafeMode = false
            )
            assertEquals("1", fex16kEnv["FEX_TSOENABLED"])
            assertEquals("0", fex16kEnv["FEX_HALFBARRIERTSOENABLED"])

            val fexStage1Env = linkedMapOf(
                "SNAPVM_ARM64EC_ACTIVE" to "1",
                "HODLL" to "libarm64ecfex.dll",
                "FEX_MULTIBLOCK" to "1",
                "FEX_X87REDUCEDPRECISION" to "1"
            )
            WineContainerProcessManager.applyHardwareSafeWineEnv(
                env = fexStage1Env,
                pageSizeBytes = 4096L,
                vaBits = 48,
                hwSafeRetryStage = 1,
                forceSafeMode = false
            )
            assertEquals("1", fexStage1Env["FEX_TSOENABLED"])
            assertEquals("1", fexStage1Env["FEX_VECTORTSOENABLED"])
            assertEquals("1", fexStage1Env["FEX_MEMCPYSETTSOENABLED"])
            assertEquals("0", fexStage1Env["FEX_HALFBARRIERTSOENABLED"])
            assertEquals("0", fexStage1Env["FEX_MULTIBLOCK"])
            assertEquals("0", fexStage1Env["FEX_X87REDUCEDPRECISION"])

            val preBootSync = kotlinx.coroutines.runBlocking {
                WineEngineFutureGuard.syncFexCoreWow64RegistryAndDllsLocked(
                    containerId = 9001,
                    wineRoot = wineRoot,
                    prefixDir = prefixDir,
                    filesDir = filesDir
                )
            }
            assertFalse("Before wineboot --init, registryUpdated must be false", preBootSync.registryUpdated)
            val healthyReg = buildString {
                appendLine("WINE REGISTRY Version 2")
                appendLine(";; All keys relative to \\\\Machine")
                appendLine("#arch=win64")
                appendLine()
                repeat(1500) { appendLine("[Software\\\\SnapVM\\\\Pad$it] 1700000000\n\"v\"=\"0123456789abcdef\"") }
            }
            File(prefixDir, "system.reg").writeText(healthyReg)
            val postBootSync = kotlinx.coroutines.runBlocking {
                WineEngineFutureGuard.syncFexCoreWow64RegistryAndDllsLocked(
                    containerId = 9001,
                    wineRoot = wineRoot,
                    prefixDir = prefixDir,
                    filesDir = filesDir
                )
            }
            assertTrue("Post-wineboot FEXCore sync must register system.reg", postBootSync.registryUpdated)
            assertTrue("amd64 Wow64 key must be registered", postBootSync.amd64Registered)
            assertTrue("x86 Wow64 key must be registered", postBootSync.x86Registered)
            val sysRegText = File(prefixDir, "system.reg").readText()
            assertTrue(sysRegText.contains("[Software\\\\Microsoft\\\\Wow64\\\\amd64]"))
            assertTrue(sysRegText.contains("@=\"libarm64ecfex.dll\""))
            assertTrue(sysRegText.contains("[Software\\\\Microsoft\\\\Wow64\\\\x86]"))
            assertTrue(sysRegText.contains("@=\"libwow64fex.dll\""))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `Log severity guard ignores benign dpkg package names while flagging real errors`() {
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.INFO,
            SnapLinuxContainerLogStore.detectSeverity("Setting up libgpg-error-l10n (1.51-4) ...")
        )
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.INFO,
            SnapLinuxContainerLogStore.detectSeverity("Setting up fonts-droid-fallback (1:6.0.1r16-1.1) ...")
        )
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.INFO,
            SnapLinuxContainerLogStore.detectSeverity("Unpacking libgpg-error0:arm64 (1.51-4) ...")
        )
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.ERROR,
            SnapLinuxContainerLogStore.detectSeverity("dpkg: error processing package xfce4 (--configure):")
        )
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.ERROR,
            SnapLinuxContainerLogStore.detectSeverity("E: Unable to locate package broken-pkg")
        )
        assertEquals(
            SnapLinuxContainerLogStore.LogSeverity.ERROR,
            SnapLinuxContainerLogStore.detectSeverity("[SnapLinux ERROR] Core XFCE4 Full Desktop install failed (exit=100).")
        )
    }

    @Test
    fun `Desktop session script suppresses PRoot-hostile screen lockers and passes sh syntax check`() {
        val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            isAdrenoGpu = true,
            dpi = 120,
            scaleFactor = 1.0f,
            displayNumber = 10
        )
        assertTrue(script.contains("light-locker.desktop"))
        assertTrue(script.contains("xfce4-power-manager.desktop"))
        assertTrue(script.contains("xscreensaver.desktop"))
        assertTrue(script.contains("xiccd.desktop"))
        assertTrue(script.contains("Hidden=true"))
        assertTrue(script.contains("sleep 0.25"))

        val tmpScript = File.createTempFile("snaplinux_session_check_", ".sh")
        try {
            tmpScript.writeText(script)
            val proc = ProcessBuilder("/bin/sh", "-n", tmpScript.absolutePath).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            assertEquals("Desktop session script failed sh -n: $out", 0, proc.waitFor())
        } finally {
            tmpScript.delete()
        }
    }

    @Test
    fun `XFCE 4_20 desktop XML includes SnapOS-Desktop-v3 rgba1 image-show and is valid XML`() {
        val xml = SnapLinuxPowerOsSuiteEngine.generateBorderlessXfdesktopXml()
        assertTrue("XML must start at byte 0 with <?xml", xml.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"))
        assertTrue(xml.contains("SnapOS-Desktop-v3"))
        assertTrue(xml.contains("monitorSnapVM-0"))
        assertTrue(xml.contains("name=\"image-show\" type=\"bool\" value=\"true\""))
        assertTrue(xml.contains("name=\"rgba1\" type=\"array\""))
        assertTrue(
            "Generated xfce4-desktop.xml must be well-formed XML",
            SnapLinuxPowerOsSuiteEngine.validateXmlWellFormed(xml)
        )
    }

    @Test
    fun `WinlatorXServer resizeScreen immediately republishes non-null framebuffer and offline pkg installs are auto-yes`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 28
        }
        val srv = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = freeDisplay,
            onLog = { _, _ -> }
        )
        assertTrue(srv.start())
        try {
            val resized = srv.resizeScreen(1024, 640)
            assertTrue("Expected resizeScreen to report true", resized)
            val liveBmp = srv.latestNativeBitmap()
            assertTrue(
                "resizeScreen must force-notify and never leave latestNativeBitmap null",
                liveBmp != null && !liveBmp.isRecycled && liveBmp.width == 1024 && liveBmp.height == 640
            )
        } finally {
            srv.stop()
        }

        val archCmd = SnapOciAndPackageEngine.buildOfflinePackageInstallCommand("/tmp/pkg.pkg.tar.zst", "arch")
        assertTrue(archCmd.contains("--noconfirm"))
        assertTrue(archCmd.contains("--ask=4"))
        assertTrue(archCmd.contains("--overwrite '*'"))

        val alpineCmd = SnapOciAndPackageEngine.buildOfflinePackageInstallCommand("/tmp/pkg.apk", "alpine")
        assertTrue(alpineCmd.contains("--no-interactive"))

        val debCmd = SnapOciAndPackageEngine.buildOfflinePackageInstallCommand("/tmp/pkg.deb", "debian")
        assertTrue(debCmd.contains("DEBIAN_FRONTEND=noninteractive"))
    }

    @Test
    fun `ARM64EC FEXCore installer guard enforces strict TSO and builtin ole32 shell32 CRT overrides for vc_redist`() {
        val oleEnv = linkedMapOf("WINEDLLOVERRIDES" to "d3d11=n,b;ole32=n,b;shell32=n,b")
        WineOleShortcutShim.applyDllOverrides(oleEnv)
        assertTrue(oleEnv["WINEDLLOVERRIDES"].orEmpty().contains("ole32=b"))
        assertTrue(oleEnv["WINEDLLOVERRIDES"].orEmpty().contains("shell32=b"))
        assertFalse(oleEnv["WINEDLLOVERRIDES"].orEmpty().contains("ole32=n"))

        val fexEnv = linkedMapOf(
            "HODLL" to "libarm64ecfex.dll",
            "SNAPVM_ARM64EC_ACTIVE" to "1",
            "FEX_MULTIBLOCK" to "1",
            "FEX_HALFBARRIERTSOENABLED" to "1",
            "FEX_VOLATILEMETADATA" to "1",
            "FEX_X87REDUCEDPRECISION" to "1",
            "WINEDLLOVERRIDES" to "d3d11=n,b;ucrtbase=n,b;vcruntime140=n,b;ole32=n,b;shell32=n,b"
        )
        val logLine = WineContainerProcessManager.applyArm64EcInstallerGuard(
            env = fexEnv,
            commandArgs = listOf("wine", "explorer.exe", "/desktop=SnapVM,1280x720", "E:\\vc_redist.x64.exe")
        )
        assertTrue(logLine != null && logLine.contains("strictInstaller=true"))
        assertEquals("libarm64ecfex.dll", fexEnv["HODLL64"])
        assertNull("applyArm64EcInstallerGuard must strip 64-bit libarm64ecfex.dll out of 32-bit HODLL", fexEnv["HODLL"])
        assertEquals("1", fexEnv["FEX_TSOENABLED"])
        assertEquals("1", fexEnv["FEX_VECTORTSOENABLED"])
        assertEquals("1", fexEnv["FEX_MEMCPYSETTSOENABLED"])
        assertEquals("0", fexEnv["FEX_HALFBARRIERTSOENABLED"])
        assertEquals("0", fexEnv["FEX_MULTIBLOCK"])
        assertEquals("0", fexEnv["FEX_VOLATILEMETADATA"])
        assertEquals("0", fexEnv["FEX_X87REDUCEDPRECISION"])
        val overrides = fexEnv["WINEDLLOVERRIDES"].orEmpty()
        assertTrue(overrides.contains("ole32=b"))
        assertTrue(overrides.contains("shell32=b"))
        assertTrue(overrides.contains("ucrtbase=b,n"))
        assertTrue(overrides.contains("vcruntime140=b,n"))
    }

    @Test
    fun `WinlatorXServer XID slot allocator stays within 29-bit X11 range across 600 client lifecycles`() {
        val srv = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = 31,
            onLog = { _, _ -> }
        )
        // Simulate 600 sequential connects & disconnects (far beyond the old 255-client overflow at 0x20000000)
        val activeSlots = mutableListOf<Int>()
        for (i in 1..600) {
            val slot = srv.allocateClientXidSlot()
            assertTrue("XID slot must stay in 1..255 (got $slot at client #$i)", slot in 1..255)
            val xidBase = slot shl 21
            assertTrue(
                "XID base 0x${xidBase.toString(16)} must stay strictly inside 29-bit X11 limit (< 0x20000000)",
                xidBase in 0x00200000..0x1FE00000
            )
            assertFalse("Active XID slot $slot must not collide while still connected", slot in activeSlots)
            activeSlots.add(slot)
            if (activeSlots.size >= 32) {
                val released = activeSlots.removeAt(0)
                srv.releaseClientXidSlot(released)
            }
        }
        activeSlots.forEach { srv.releaseClientXidSlot(it) }

        // Burst-allocate all 255 slots simultaneously and verify uniqueness
        val all255 = (1..255).map { srv.allocateClientXidSlot() }
        assertEquals("All 255 concurrent clients must receive distinct XID slots", 255, all255.toSet().size)
        all255.forEach { srv.releaseClientXidSlot(it) }
    }

    @Test
    fun `x86_64 Wine boot guard detects stale ARM64 PE binaries and wine-preloader self-alias`() {
        val tmp = Files.createTempDirectory("snapvm_x86_64_guard_").toFile()
        try {
            val wineRoot = File(tmp, "bionic_proton_11_x86_64").apply { mkdirs() }
            val binDir = File(wineRoot, "bin").apply { mkdirs() }
            // Minimal valid 64-bit little-endian x86_64 ELF header (e_machine = 0x003E at offset 18)
            val x86Elf = ByteArray(64).apply {
                this[0] = 0x7F; this[1] = 'E'.code.toByte(); this[2] = 'L'.code.toByte(); this[3] = 'F'.code.toByte()
                this[4] = 2; this[5] = 1
                this[18] = 0x3E; this[19] = 0x00
            }
            val wineBin = File(binDir, "wine").apply { writeBytes(x86Elf) }
            val preloaderAlias = File(binDir, "wine-preloader")
            Files.createSymbolicLink(preloaderAlias.toPath(), wineBin.toPath())
            val realPreloader = File(binDir, "wine-preloader-real").apply { writeBytes(x86Elf) }

            assertTrue(
                "Symlink wine-preloader -> wine must be detected as alias",
                WineContainerProcessManager.isPreloaderAliasToWineBinary(preloaderAlias, wineBin)
            )
            assertFalse(
                "Distinct preloader binary must not be flagged as alias",
                WineContainerProcessManager.isPreloaderAliasToWineBinary(realPreloader, wineBin)
            )

            // Build minimal PE headers: e_lfanew = 0x40 at offset 0x3C, "PE\0\0" at 0x40, Machine at 0x44
            fun makePe(machine: Int): ByteArray = ByteArray(128).apply {
                this[0] = 'M'.code.toByte(); this[1] = 'Z'.code.toByte()
                this[0x3C] = 0x40
                this[0x40] = 'P'.code.toByte(); this[0x41] = 'E'.code.toByte()
                this[0x44] = (machine and 0xFF).toByte()
                this[0x45] = ((machine ushr 8) and 0xFF).toByte()
            }

            val prefixDir = File(tmp, "prefix").apply { mkdirs() }
            val sys32 = File(prefixDir, "drive_c/windows/system32").apply { mkdirs() }
            File(sys32, "wineboot.exe").writeBytes(makePe(WineEngineFutureGuard.PE_MACHINE_AMD64))
            assertFalse(
                "Matching x86_64 wineboot.exe must not trigger mismatch purge",
                WineContainerProcessManager.hasMismatchedArchPrefixPeBinaries(prefixDir, wineRoot)
            )

            File(sys32, "wineboot.exe").writeBytes(makePe(WineEngineFutureGuard.PE_MACHINE_ARM64))
            assertTrue(
                "Stale ARM64 wineboot.exe in prefix must trigger mismatch purge for x86_64 runtime",
                WineContainerProcessManager.hasMismatchedArchPrefixPeBinaries(prefixDir, wineRoot)
            )
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `XRenderEngine forces opaque alpha on RGB24 targets and preserves ARGB32 translucency`() {
        val rgb24Bmp = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888)
        val argb32Bmp = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888)
        val bitmaps = mapOf(100 to rgb24Bmp, 200 to argb32Bmp)
        val engine = XRenderEngine(
            resolveDrawableBitmap = { bitmaps[it] },
            drawToDrawable = { id, block ->
                bitmaps[id]?.let { block(android.graphics.Canvas(it)) }
            },
            isWindowMapped = { true },
            scheduleRecomposite = {},
            trueColorVisualId = 0x21,
            argbVisualId = 0x22,
            isOpaqueDrawable = { id -> id == 100 }
        )

        fun createPic(pid: Int, drawable: Int, fmt: Int) {
            val body = java.nio.ByteBuffer.allocate(16).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(pid).putInt(drawable).putInt(fmt).putInt(0).array()
            engine.handleRequest(4, body, 1, java.nio.ByteOrder.LITTLE_ENDIAN)
        }
        fun fillRect(dstPic: Int, op: Int, r16: Int, g16: Int, b16: Int, a16: Int, w: Int, h: Int) {
            val body = java.nio.ByteBuffer.allocate(24).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .put(op.toByte()).put(0).put(0).put(0)
                .putInt(dstPic)
                .putShort(r16.toShort()).putShort(g16.toShort()).putShort(b16.toShort()).putShort(a16.toShort())
                .putShort(0).putShort(0).putShort(w.toShort()).putShort(h.toShort())
                .array()
            engine.handleRequest(26, body, 2, java.nio.ByteOrder.LITTLE_ENDIAN)
        }

        createPic(1, 100, XRenderEngine.PICTFORMAT_RGB24)
        createPic(2, 200, XRenderEngine.PICTFORMAT_ARGB32)
        // RGB24 fill with alpha=0 MUST still produce alpha=255 (never invisible)
        fillRect(1, op = 1 /* SRC */, r16 = 0x2000, g16 = 0x4000, b16 = 0x8000, a16 = 0x0000, w = 16, h = 16)
        assertEquals(0xFF, android.graphics.Color.alpha(rgb24Bmp.getPixel(4, 4)))

        // ARGB32 fill with alpha=0 stays transparent
        fillRect(2, op = 1 /* SRC */, r16 = 0x0000, g16 = 0x0000, b16 = 0x0000, a16 = 0x0000, w = 16, h = 16)
        assertEquals(0x00, android.graphics.Color.alpha(argb32Bmp.getPixel(4, 4)))
    }

    @Test
    fun `WinlatorXServer resizeScreen keeps wrapped bottom dock on-screen and full-width across rotations`() {
        val srv = WinlatorXServer(
            screenWidth = 930,
            screenHeight = 1600,
            displayNumber = 32,
            onLog = { _, _ -> }
        )
        assertTrue(srv.start())
        try {
            val frameWin = WinlatorXServer.XWindow(
                id = 0x600010,
                parentId = WinlatorXServer.ROOT_WINDOW_ID,
                x = 0,
                y = 1558,
                width = 930,
                height = 42,
                mapped = true
            )
            val panelWin = WinlatorXServer.XWindow(
                id = 0x2600004,
                parentId = frameWin.id,
                x = 0,
                y = 0,
                width = 930,
                height = 42,
                mapped = true,
                isDockWindow = true,
                strutBottom = 42
            )
            srv.registerWindowForTest(frameWin)
            srv.registerWindowForTest(panelWin)

            assertTrue(srv.resizeScreen(1600, 768))
            assertEquals("Wrapped dock must stay anchored at bottom in landscape", 768 - 42, frameWin.y)
            assertEquals("Wrapped full-width dock must expand to landscape width", 1600, frameWin.width)
            assertEquals("Inner dock window must expand to landscape width", 1600, panelWin.width)

            assertTrue(srv.resizeScreen(768, 1600))
            assertEquals("Wrapped dock must stay anchored at bottom in portrait", 1600 - 42, frameWin.y)
            assertEquals("Wrapped full-width dock must fit portrait width", 768, frameWin.width)
            assertEquals("Inner dock window must fit portrait width", 768, panelWin.width)

            val diag = srv.buildWindowTreeDiagSummary()
            assertTrue("Diagnostic summary must report fb and mapped windows: $diag", diag.contains("[SNAPVM-X11-DIAG]") && diag.contains("0x2600004"))
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `ensureSnapMonitorXfdesktopXmlIfNeeded upgrades legacy color1 color2 keys to XFCE 4_20 rgba1`() {
        val tmp = Files.createTempDirectory("snapvm_xfdesktop_mig_").toFile()
        try {
            val xmlFile = File(tmp, "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-desktop.xml")
            xmlFile.parentFile?.mkdirs()
            xmlFile.writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <!-- SnapOS-Desktop-v3 -->
                <channel name="xfce4-desktop" version="1.0">
                  <property name="backdrop" type="empty">
                    <property name="screen0" type="empty">
                      <property name="monitorSnapVM-0" type="empty">
                        <property name="workspace0" type="empty">
                          <property name="color1" type="array"><value type="uint" value="0"/></property>
                        </property>
                      </property>
                    </property>
                  </property>
                </channel>
                """.trimIndent()
            )
            assertTrue(
                "Legacy color1 property must trigger XFCE 4.20 rewrite",
                SnapLinuxPowerOsSuiteEngine.ensureSnapMonitorXfdesktopXmlIfNeeded(tmp)
            )
            val updated = xmlFile.readText(Charsets.UTF_8)
            assertFalse("Legacy color1 must be removed", updated.contains("name=\"color1\""))
            assertTrue("Updated XML must include rgba1", updated.contains("name=\"rgba1\""))
            assertTrue("Updated XML must be valid", SnapLinuxPowerOsSuiteEngine.validateXmlWellFormed(updated))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `isCompatibleBionicX64WineArchive rejects arm64ec aarch64 ambiguous wow64 and glibc`() {
        // Must reject ARM64EC / ARM64 / aarch64 / ambiguous wow64 / glibc archives from x86_64 Vanilla Wine slot
        assertFalse(
            VmAssetDownloadManager.isCompatibleBionicX64WineArchive(
                url = "https://github.com/example/wine-10.0-arm64ec.wcp.xz",
                label = "Wine 10.0 arm64ec",
                explicitType = "Wine",
                requireProton = false
            )
        )
        assertFalse(
            VmAssetDownloadManager.isCompatibleBionicX64WineArchive(
                url = "https://github.com/example/wine-10.0-wow64.wcp",
                label = "Wine 10.0 wow64",
                explicitType = "Wine",
                requireProton = false
            )
        )
        assertFalse(
            VmAssetDownloadManager.isCompatibleBionicX64WineArchive(
                url = "https://github.com/example/wine-10.0-aarch64.wcp.xz",
                label = "Wine 10.0 aarch64",
                explicitType = "Wine",
                requireProton = false
            )
        )
        assertFalse(
            VmAssetDownloadManager.isCompatibleBionicX64WineArchive(
                url = "https://github.com/example/wine-10.0-glibc-x86_64.tar.xz",
                label = "Wine 10.0 glibc x86_64",
                explicitType = "Wine",
                requireProton = false
            )
        )
        assertFalse(
            VmAssetDownloadManager.isCompatibleBionicX64WineArchive(
                url = "https://github.com/example/proton-10.0-x86_64.wcp.xz",
                label = "Proton 10.0 x86_64",
                explicitType = "Proton",
                requireProton = false
            )
        )

        // Must accept valid Vanilla Wine x86_64 / neutral Winlator .wcp archives
        assertTrue(
            VmAssetDownloadManager.isCompatibleBionicX64WineArchive(
                url = "https://github.com/StevenMXZ/Winlator-Contents/releases/download/1.0/wine-9.20.wcp",
                label = "Wine 9.20",
                explicitType = "Wine",
                requireProton = false
            )
        )
        assertTrue(
            VmAssetDownloadManager.isCompatibleBionicX64WineArchive(
                url = "https://github.com/example/wine-10.0-x86_64.wcp.xz",
                label = "Wine 10.0 x86_64 bionic",
                explicitType = "Wine",
                requireProton = false
            )
        )
        assertTrue(
            VmAssetDownloadManager.isCompatibleBionicX64WineArchive(
                url = "https://github.com/example/wine-10.0-amd64-wow64.wcp",
                label = "Wine 10.0 amd64 wow64",
                explicitType = "Wine",
                requireProton = false
            )
        )

        // Proton x86_64 slot must accept x86_64 Proton and reject ARM64EC Proton
        assertTrue(
            VmAssetDownloadManager.isCompatibleBionicX64WineArchive(
                url = "https://github.com/GameNative/proton-wine/releases/download/v11/proton-wine-11.0-x86_64.wcp.xz",
                label = "Proton 11.0 x86_64",
                explicitType = "Proton",
                requireProton = true
            )
        )
        assertFalse(
            VmAssetDownloadManager.isCompatibleBionicX64WineArchive(
                url = "https://github.com/GameNative/proton-wine/releases/download/v11/proton-wine-11.0-arm64ec.wcp.xz",
                label = "Proton 11.0 arm64ec",
                explicitType = "Proton",
                requireProton = true
            )
        )
    }

    @Test
    fun `appendCompatLayerToken merges RunAsInvoker cleanly and avoids duplicates`() {
        assertEquals("RunAsInvoker", WineLaunchSpecBuilder.appendCompatLayerToken(null, "RunAsInvoker"))
        assertEquals("RunAsInvoker", WineLaunchSpecBuilder.appendCompatLayerToken("   ", "RunAsInvoker"))
        assertEquals(
            "WIN7RTM RunAsInvoker",
            WineLaunchSpecBuilder.appendCompatLayerToken("WIN7RTM", "RunAsInvoker")
        )
        assertEquals(
            "WIN7RTM runasinvoker",
            WineLaunchSpecBuilder.appendCompatLayerToken("WIN7RTM runasinvoker", "RunAsInvoker")
        )
    }

    @Test
    fun `ensureWineUacBypassPolicies writes 64-bit and Wow6432Node Policies System keys idempotently`() {
        val prefixDir = Files.createTempDirectory("snap_uac_prefix_").toFile()
        try {
            val sysReg = File(prefixDir, "system.reg")
            val filler = buildString {
                appendLine("WINE REGISTRY Version 2")
                appendLine(";; All keys relative to \\\\Machine")
                appendLine("#arch=win64")
                appendLine()
                appendLine("[Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion] 1700000000")
                appendLine("\"CurrentVersion\"=\"10.0\"")
                appendLine()
                appendLine("[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Policies\\\\System] 1700000000")
                appendLine("\"EnableLUA\"=dword:00000001")
                appendLine("\"ConsentPromptBehaviorAdmin\"=dword:00000005")
                appendLine()
                repeat(1600) { idx ->
                    appendLine("[System\\\\CurrentControlSet\\\\Control\\\\SnapPad$idx] 1700000000")
                    appendLine("\"Value\"=\"padding_entry_for_healthy_system_reg_$idx\"")
                }
            }
            sysReg.writeText(filler, Charsets.UTF_8)
            val userReg = File(prefixDir, "user.reg")
            userReg.writeText(
                """
                WINE REGISTRY Version 2
                ;; All keys relative to \User\S-1-5-21-0-0-0-1000
                #arch=win64

                [Environment] 1700000000
                "TEMP"="C:\\users\\steamuser\\Temp"
                """.trimIndent() + "\n",
                Charsets.UTF_8
            )
            assertTrue("Expected healthy synthetic system.reg (>50KB)", sysReg.length() > 50_000L)

            assertTrue(
                "First call should disable UAC policies in both 64-bit and Wow6432Node hives and persist user __COMPAT_LAYER",
                WineContainerConfigStore.ensureWineUacBypassPolicies(prefixDir)
            )
            val updated = sysReg.readText(Charsets.UTF_8)
            assertTrue(updated.contains("[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Policies\\\\System]"))
            assertTrue(updated.contains("[Software\\\\Wow6432Node\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Policies\\\\System]"))
            assertEquals(2, Regex(""""EnableLUA"=dword:00000000""").findAll(updated).count())
            assertEquals(2, Regex(""""ConsentPromptBehaviorAdmin"=dword:00000000""").findAll(updated).count())
            assertEquals(2, Regex(""""ConsentPromptBehaviorUser"=dword:00000000""").findAll(updated).count())
            assertEquals(2, Regex(""""PromptOnSecureDesktop"=dword:00000000""").findAll(updated).count())
            assertEquals(2, Regex(""""EnableInstallerDetection"=dword:00000000""").findAll(updated).count())
            assertEquals(2, Regex(""""EnableVirtualization"=dword:00000000""").findAll(updated).count())
            assertEquals(2, Regex(""""LocalAccountTokenFilterPolicy"=dword:00000001""").findAll(updated).count())
            assertEquals(2, Regex(""""FilterAdministratorToken"=dword:00000000""").findAll(updated).count())
            assertEquals(2, Regex(""""ValidateAdminCodeSignatures"=dword:00000000""").findAll(updated).count())

            val updatedUserReg = userReg.readText(Charsets.UTF_8)
            assertTrue(
                "user.reg [Environment] must preserve existing TEMP key",
                updatedUserReg.contains("\"TEMP\"=\"C:\\\\users\\\\steamuser\\\\Temp\"")
            )
            assertTrue(
                "user.reg [Environment] must persist __COMPAT_LAYER=RunAsInvoker",
                updatedUserReg.contains("\"__COMPAT_LAYER\"=\"RunAsInvoker\"")
            )

            assertFalse(
                "Second call should be idempotent",
                WineContainerConfigStore.ensureWineUacBypassPolicies(prefixDir)
            )
        } finally {
            prefixDir.deleteRecursively()
        }
    }

    @Test
    fun `WineAppCompatShims applies Mozilla NSIS silent UAC bypass for installers without affecting firefox exe`() {
        val prefixDir = Files.createTempDirectory("snap_nsis_shim_").toFile()
        try {
            assertTrue(WineAppCompatShims.isMozillaNsisInstaller("E:\\Firefox_115_ESR_Win32.exe"))
            assertTrue(WineAppCompatShims.isMozillaNsisInstaller("firefox_esr_installer.exe"))
            assertTrue(WineAppCompatShims.isMozillaNsisInstaller("Thunderbird Setup 115.exe"))
            assertFalse(WineAppCompatShims.isMozillaNsisInstaller("firefox.exe"))
            assertFalse(WineAppCompatShims.isMozillaNsisInstaller("C:\\Program Files\\Mozilla Firefox\\firefox.exe"))

            val installerShim = WineAppCompatShims.applyShims(
                exeName = "E:\\Firefox_115_ESR_Win32.exe",
                prefixDir = prefixDir,
                existingArgs = listOf("E:\\Firefox_115_ESR_Win32.exe")
            )
            assertEquals("Mozilla NSIS Installer (UAC Bypass)", installerShim.profileName)
            assertTrue("Installer shim must append -ms", installerShim.extraArgs.contains("-ms"))
            assertEquals("RunAsInvoker", installerShim.extraEnv["__COMPAT_LAYER"])

            val alreadySilent = WineAppCompatShims.applyShims(
                exeName = "E:\\Firefox_115_ESR_Win32.exe",
                prefixDir = prefixDir,
                existingArgs = listOf("E:\\Firefox_115_ESR_Win32.exe", "-ms")
            )
            assertFalse("Should not duplicate -ms when already supplied", alreadySilent.extraArgs.contains("-ms"))

            val browserShim = WineAppCompatShims.applyShims(
                exeName = "firefox.exe",
                prefixDir = prefixDir,
                existingArgs = emptyList()
            )
            assertEquals("Mozilla Gecko Browser", browserShim.profileName)
            assertFalse("Browser executable must never receive installer -ms flag", browserShim.extraArgs.contains("-ms"))
        } finally {
            prefixDir.deleteRecursively()
        }
    }

    @Test
    fun `X11 server auto-bypasses Wine Run as dialog with Return key and ignores normal windows`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 26
        }
        val logs = java.util.concurrent.CopyOnWriteArrayList<String>()
        val srv = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = freeDisplay,
            onLog = { _, msg -> logs.add(msg) }
        )
        assertTrue(srv.isWineUacDialogTitle("Run as"))
        assertTrue(srv.isWineUacDialogTitle("User Account Control"))
        assertFalse(srv.isWineUacDialogTitle("Mozilla Firefox"))
        assertTrue(srv.start())
        try {
            Socket("127.0.0.1", srv.tcpPort).use { sock ->
                sock.soTimeout = 2000
                val out: OutputStream = sock.getOutputStream()
                val dis = DataInputStream(sock.getInputStream())
                out.write(byteArrayOf(0x6C, 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0))
                out.flush()
                assertEquals(1, dis.readUnsignedByte())
                dis.skipBytes(5)
                val addLenWords = dis.readUnsignedByte() or (dis.readUnsignedByte() shl 8)
                dis.skipBytes(addLenWords * 4)

                val dialogWid = 0x00200020
                // CreateWindow with CWEventMask = KeyPressMask (1) | KeyReleaseMask (2)
                val cw = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN)
                cw.put(1); cw.put(24); cw.putShort(9)
                cw.putInt(dialogWid); cw.putInt(WinlatorXServer.ROOT_WINDOW_ID)
                cw.putShort(100); cw.putShort(100)
                cw.putShort(380); cw.putShort(240)
                cw.putShort(0); cw.putShort(1)
                cw.putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID)
                cw.putInt(0x00000800) // CWEventMask
                cw.putInt(0x00000003) // KeyPressMask | KeyReleaseMask
                out.write(cw.array())

                // ChangeProperty (opcode 18): WM_NAME (atom 39), STRING (atom 31), format 8, "Run as"
                val titleBytes = "Run as".toByteArray(Charsets.ISO_8859_1)
                val pad = (4 - (titleBytes.size % 4)) % 4
                val reqWords = (24 + titleBytes.size + pad) / 4
                val cp = ByteBuffer.allocate(reqWords * 4).order(ByteOrder.LITTLE_ENDIAN)
                cp.put(18); cp.put(0); cp.putShort(reqWords.toShort())
                cp.putInt(dialogWid)
                cp.putInt(39) // WM_NAME
                cp.putInt(31) // STRING
                cp.put(8); cp.put(0); cp.put(0); cp.put(0)
                cp.putInt(titleBytes.size)
                cp.put(titleBytes)
                repeat(pad) { cp.put(0) }
                out.write(cp.array())

                // MapWindow (opcode 8)
                val mw = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                mw.put(8); mw.put(0); mw.putShort(2); mw.putInt(dialogWid)
                out.write(mw.array())
                out.flush()

                var sawKeyPress = false
                var sawKeyRelease = false
                val ev = ByteArray(32)
                val deadline = System.currentTimeMillis() + 2000L
                while (System.currentTimeMillis() < deadline && (!sawKeyPress || !sawKeyRelease)) {
                    dis.readFully(ev)
                    val code = ev[0].toInt() and 0x7F
                    val evWin = ByteBuffer.wrap(ev, 12, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    if (evWin == dialogWid && code == 2) sawKeyPress = true
                    if (evWin == dialogWid && code == 3) sawKeyRelease = true
                }
                assertTrue("Expected Return KeyPress event delivered to Wine 'Run as' dialog", sawKeyPress)
                assertTrue("Expected Return KeyRelease event delivered to Wine 'Run as' dialog", sawKeyRelease)
                assertTrue(
                    "Expected [SNAPVM-X11-UAC] auto-bypass log entry",
                    logs.any { it.contains("[SNAPVM-X11-UAC]") && it.contains("Run as") }
                )
            }
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `X11 GetWindowAttributes reports IsUnviewable for mapped child of unmapped parent and IsViewable once parent maps`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 25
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

                fun createWindow(wid: Int, parent: Int, w: Int, h: Int) {
                    val cw = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
                    cw.put(1); cw.put(24); cw.putShort(8)
                    cw.putInt(wid); cw.putInt(parent)
                    cw.putShort(0); cw.putShort(0)
                    cw.putShort(w.toShort()); cw.putShort(h.toShort())
                    cw.putShort(0); cw.putShort(1)
                    cw.putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID)
                    cw.putInt(0)
                    out.write(cw.array())
                }

                fun mapWindow(wid: Int) {
                    val mw = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    mw.put(8); mw.put(0); mw.putShort(2); mw.putInt(wid)
                    out.write(mw.array())
                }

                fun getMapState(wid: Int): Int {
                    val req = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    req.put(3); req.put(0); req.putShort(2); req.putInt(wid)
                    out.write(req.array())
                    out.flush()
                    val head = ByteArray(32)
                    while (true) {
                        dis.readFully(head)
                        val code = head[0].toInt() and 0xFF
                        if (code == 1) {
                            val tail = ByteArray(12)
                            dis.readFully(tail)
                            return head[26].toInt() and 0xFF
                        }
                        if (code == 0) {
                            throw AssertionError("Unexpected X11 error code=${head[1].toInt() and 0xFF}")
                        }
                        // Skip 32-byte X11 events (ConfigureNotify/MapNotify/FocusIn/Expose)
                    }
                }

                val parentWid = 0x00200010
                val childWid = 0x00200011
                createWindow(parentWid, WinlatorXServer.ROOT_WINDOW_ID, 400, 300)
                createWindow(childWid, parentWid, 400, 26)
                out.flush()
                assertEquals("Unmapped child must report IsUnmapped (0)", 0, getMapState(childWid))

                mapWindow(childWid)
                out.flush()
                assertEquals("Mapped child under unmapped parent must report IsUnviewable (1)", 1, getMapState(childWid))

                mapWindow(parentWid)
                out.flush()
                assertEquals("Mapped child under mapped parent must report IsViewable (2)", 2, getMapState(childWid))
            }
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `X11 MapWindow on WM wrapper frame delivers VisibilityNotify and Expose to panel child and WM disconnect rescues child to root`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 26
        }
        val srv = WinlatorXServer(
            screenWidth = 930,
            screenHeight = 1600,
            displayNumber = freeDisplay,
            enableHostWindowDecorations = false,
            onLog = { _, _ -> }
        )
        assertTrue(srv.start())
        try {
            fun openX11(): Triple<Socket, OutputStream, DataInputStream> {
                val sock = Socket("127.0.0.1", srv.tcpPort).apply { soTimeout = 3000 }
                val out = sock.getOutputStream()
                val dis = DataInputStream(sock.getInputStream())
                out.write(byteArrayOf(0x6C, 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0))
                out.flush()
                assertEquals(1, dis.readUnsignedByte())
                dis.skipBytes(5)
                val addLenWords = dis.readUnsignedByte() or (dis.readUnsignedByte() shl 8)
                dis.skipBytes(addLenWords * 4)
                return Triple(sock, out, dis)
            }

            fun createWindow(out: OutputStream, wid: Int, parent: Int, x: Int, y: Int, w: Int, h: Int, eventMask: Int = 0) {
                val hasMask = eventMask != 0
                val lenBytes = if (hasMask) 36 else 32
                val cw = ByteBuffer.allocate(lenBytes).order(ByteOrder.LITTLE_ENDIAN)
                cw.put(1); cw.put(24); cw.putShort((lenBytes / 4).toShort())
                cw.putInt(wid); cw.putInt(parent)
                cw.putShort(x.toShort()); cw.putShort(y.toShort())
                cw.putShort(w.toShort()); cw.putShort(h.toShort())
                cw.putShort(0); cw.putShort(1)
                cw.putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID)
                cw.putInt(if (hasMask) (1 shl 11) else 0) // CWEventMask
                if (hasMask) cw.putInt(eventMask)
                out.write(cw.array())
            }

            fun reparentWindow(out: OutputStream, wid: Int, newParent: Int, x: Int, y: Int) {
                val rp = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                rp.put(7); rp.put(0); rp.putShort(4)
                rp.putInt(wid); rp.putInt(newParent)
                rp.putShort(x.toShort()); rp.putShort(y.toShort())
                out.write(rp.array())
            }

            fun mapWindow(out: OutputStream, wid: Int) {
                val mw = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                mw.put(8); mw.put(0); mw.putShort(2); mw.putInt(wid)
                out.write(mw.array())
            }

            fun queryParent(out: OutputStream, dis: DataInputStream, wid: Int): Int {
                val qt = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                qt.put(15); qt.put(0); qt.putShort(2); qt.putInt(wid)
                out.write(qt.array())
                out.flush()
                val head = ByteArray(32)
                while (true) {
                    dis.readFully(head)
                    val code = head[0].toInt() and 0xFF
                    if (code == 1) {
                        val bb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
                        val extraWords = bb.getInt(4)
                        if (extraWords > 0) dis.skipBytes(extraWords * 4)
                        return bb.getInt(12)
                    }
                }
            }

            // Client 1 = panel client (xfce4-panel), Client 2 = WM client (xfwm4)
            val (panelSock, panelOut, panelDis) = openX11()
            val (wmSock, wmOut, _) = openX11()
            try {
                val panelWid = 0x00200020
                val frameWid = 0x00400010
                val panelMask = WinlatorXServer.EXPOSURE_MASK or
                    WinlatorXServer.VISIBILITY_CHANGE_MASK or
                    WinlatorXServer.STRUCTURE_NOTIFY_MASK
                createWindow(panelOut, panelWid, WinlatorXServer.ROOT_WINDOW_ID, 0, 1558, 930, 42, panelMask)
                panelOut.flush()
                Thread.sleep(60L)

                // WM creates unmapped frame, reparents panel into frame, maps panel (still IsUnviewable), then maps frame!
                createWindow(wmOut, frameWid, WinlatorXServer.ROOT_WINDOW_ID, 0, 1558, 930, 42)
                reparentWindow(wmOut, panelWid, frameWid, 0, 0)
                mapWindow(wmOut, panelWid)
                wmOut.flush()
                Thread.sleep(80L)

                // Drain pre-frame-map events from panel socket before mapping wrapper frame
                while (panelSock.getInputStream().available() >= 32) {
                    val skip = ByteArray(32)
                    panelDis.readFully(skip)
                }

                // Now WM maps the wrapper frame -> panel child transitions IsUnviewable -> IsViewable and MUST receive VisibilityNotify + Expose!
                mapWindow(wmOut, frameWid)
                wmOut.flush()

                var gotVisibilityForPanel = false
                var gotExposeForPanel = false
                val deadline = System.currentTimeMillis() + 2000L
                val ev = ByteArray(32)
                while (System.currentTimeMillis() < deadline && (!gotVisibilityForPanel || !gotExposeForPanel)) {
                    panelDis.readFully(ev)
                    val evType = ev[0].toInt() and 0x7F
                    val evWin = ByteBuffer.wrap(ev).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
                    if (evType == 15 && evWin == panelWid && (ev[8].toInt() and 0xFF) == 0) {
                        gotVisibilityForPanel = true
                    }
                    if (evType == 12 && evWin == panelWid) {
                        gotExposeForPanel = true
                    }
                }
                assertTrue("Panel child must receive VisibilityNotify(Unobscured) when WM frame maps", gotVisibilityForPanel)
                assertTrue("Panel child must receive Expose when WM frame maps", gotExposeForPanel)

                // Simulate WM exiting -> ICCCM save-set rescue must reparent panel back to ROOT instead of orphaning it!
                wmSock.close()
                Thread.sleep(150L)
                val rescuedParent = queryParent(panelOut, panelDis, panelWid)
                assertEquals(
                    "Panel window must be rescued back to ROOT_WINDOW_ID when WM client disconnects",
                    WinlatorXServer.ROOT_WINDOW_ID,
                    rescuedParent
                )
            } finally {
                runCatching { wmSock.close() }
                runCatching { panelSock.close() }
            }
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `X11 ConfigureWindow decodes signed INT16 coordinates and honors CWSibling Above and Below restacking`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 27
        }
        val srv = WinlatorXServer(
            screenWidth = 1280,
            screenHeight = 720,
            displayNumber = freeDisplay,
            enableHostWindowDecorations = false,
            onLog = { _, _ -> }
        )
        assertTrue(srv.start())
        try {
            Socket("127.0.0.1", srv.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(sock.getInputStream())
                out.write(byteArrayOf(0x6C, 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0))
                out.flush()
                assertEquals(1, dis.readUnsignedByte())
                dis.skipBytes(5)
                val addLenWords = dis.readUnsignedByte() or (dis.readUnsignedByte() shl 8)
                dis.skipBytes(addLenWords * 4)

                fun createWin(wid: Int) {
                    val cw = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
                    cw.put(1); cw.put(24); cw.putShort(8)
                    cw.putInt(wid); cw.putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    cw.putShort(10); cw.putShort(20)
                    cw.putShort(200); cw.putShort(100)
                    cw.putShort(0); cw.putShort(1)
                    cw.putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID)
                    cw.putInt(0)
                    out.write(cw.array())
                }

                fun queryGeom(wid: Int): Pair<Int, Int> {
                    val req = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    req.put(14); req.put(0); req.putShort(2); req.putInt(wid)
                    out.write(req.array())
                    out.flush()
                    val head = ByteArray(32)
                    while (true) {
                        dis.readFully(head)
                        if ((head[0].toInt() and 0xFF) == 1) {
                            val bb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
                            return bb.getShort(12).toInt() to bb.getShort(14).toInt()
                        }
                    }
                }

                fun queryRootChildren(): List<Int> {
                    val req = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    req.put(15); req.put(0); req.putShort(2); req.putInt(WinlatorXServer.ROOT_WINDOW_ID)
                    out.write(req.array())
                    out.flush()
                    val head = ByteArray(32)
                    while (true) {
                        dis.readFully(head)
                        if ((head[0].toInt() and 0xFF) == 1) {
                            val bb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
                            val n = bb.getShort(16).toInt() and 0xFFFF
                            val extra = ByteArray(n * 4)
                            if (extra.isNotEmpty()) dis.readFully(extra)
                            val ebb = ByteBuffer.wrap(extra).order(ByteOrder.LITTLE_ENDIAN)
                            return List(n) { ebb.int }
                        }
                    }
                }

                val wA = 0x00200031
                val wB = 0x00200032
                val wC = 0x00200033
                createWin(wA); createWin(wB); createWin(wC)

                // Send ConfigureWindow with zero-extended negative INT16 x=-100 (0x0000FF9C), y=-24 (0x0000FFE8)
                val cfgNeg = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                cfgNeg.put(12); cfgNeg.put(0); cfgNeg.putShort(5)
                cfgNeg.putInt(wA)
                cfgNeg.putShort(0x03) // CWX | CWY
                cfgNeg.putShort(0)
                cfgNeg.putInt(0x0000FF9C) // -100 with zero upper 16 bits
                cfgNeg.putInt(0x0000FFE8) // -24 with zero upper 16 bits
                out.write(cfgNeg.array())
                out.flush()

                val (rx, ry) = queryGeom(wA)
                assertEquals("ConfigureWindow must decode INT16 x=-100 cleanly", -100, rx)
                assertEquals("ConfigureWindow must decode INT16 y=-24 cleanly", -24, ry)

                // Restack wC Below wB using CWSibling (0x20) | CWStackMode (0x40), stackMode = Below (1)
                val cfgBelow = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                cfgBelow.put(12); cfgBelow.put(0); cfgBelow.putShort(5)
                cfgBelow.putInt(wC)
                cfgBelow.putShort(0x60) // CWSibling | CWStackMode
                cfgBelow.putShort(0)
                cfgBelow.putInt(wB)
                cfgBelow.putInt(1) // Below
                out.write(cfgBelow.array())
                out.flush()

                val orderAfterBelow = queryRootChildren().filter { it in setOf(wA, wB, wC) }
                assertEquals(
                    "CWSibling Below must place wC immediately before wB ([wA, wC, wB])",
                    listOf(wA, wC, wB),
                    orderAfterBelow
                )

                // Restack wA Above wC using CWSibling | CWStackMode, stackMode = Above (0)
                val cfgAbove = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                cfgAbove.put(12); cfgAbove.put(0); cfgAbove.putShort(5)
                cfgAbove.putInt(wA)
                cfgAbove.putShort(0x60)
                cfgAbove.putShort(0)
                cfgAbove.putInt(wC)
                cfgAbove.putInt(0) // Above
                out.write(cfgAbove.array())
                out.flush()

                val orderAfterAbove = queryRootChildren().filter { it in setOf(wA, wB, wC) }
                assertEquals(
                    "CWSibling Above must place wA immediately after wC ([wC, wA, wB])",
                    listOf(wC, wA, wB),
                    orderAfterAbove
                )
            }
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `SnapLinux XFCE4 session script awaits xfconfd readiness, logs panel and desktop output, and auto-recovers exited shell components`() {
        val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            isAdrenoGpu = true,
            displayNumber = 10
        )
        assertTrue("Script must poll xfconfd readiness before launching XFCE components", script.contains("_ensure_xfconfd") && script.contains("xfconf-query -l"))
        assertTrue("Script must capture xfce4-panel logs to /tmp/xfce4-panel.log", script.contains("xfce4-panel --disable-wm-check --sm-client-disable >/tmp/xfce4-panel.log 2>&1 &"))
        assertTrue("Script must capture xfdesktop logs to /tmp/xfdesktop.log", script.contains("xfdesktop --disable-wm-check --sm-client-disable >/tmp/xfdesktop.log 2>&1 &"))
        assertTrue("Script must auto-retry exited xfce4-panel with software GTK2D", script.contains("xfce4-panel exited early; retrying with software GTK2D"))
        assertTrue("Script must auto-retry exited xfdesktop with software GTK2D", script.contains("xfdesktop exited early; retrying with software GTK2D"))
        assertTrue("Script watchdog must respawn stopped panel/desktop components", script.contains("xfce4-panel stopped — respawning") && script.contains("xfdesktop stopped — respawning"))
    }

    @Test
    fun `X11 reparented dock panel stays at 0,0 inside WM frame without double-offset across Map, Strut, Configure, and resizeScreen`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 28
        }
        val srv = WinlatorXServer(
            screenWidth = 930,
            screenHeight = 1600,
            displayNumber = freeDisplay,
            enableHostWindowDecorations = false,
            onLog = { _, _ -> }
        )
        assertTrue(srv.start())
        try {
            val wmSock = Socket("127.0.0.1", srv.tcpPort)
            val panelSock = Socket("127.0.0.1", srv.tcpPort)
            try {
                wmSock.soTimeout = 3000
                panelSock.soTimeout = 3000
                val wmOut = wmSock.getOutputStream()
                val wmDis = DataInputStream(wmSock.getInputStream())
                val panelOut = panelSock.getOutputStream()
                val panelDis = DataInputStream(panelSock.getInputStream())

                fun handshake(out: java.io.OutputStream, dis: DataInputStream): Int {
                    out.write(byteArrayOf(0x6C, 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0))
                    out.flush()
                    assertEquals(1, dis.readUnsignedByte())
                    dis.skipBytes(5)
                    val addLenWords = dis.readUnsignedByte() or (dis.readUnsignedByte() shl 8)
                    val body = ByteArray(addLenWords * 4)
                    dis.readFully(body)
                    return ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
                }

                val wmBase = handshake(wmOut, wmDis)
                val panelBase = handshake(panelOut, panelDis)
                val frameWid = wmBase or 0x101
                val panelWid = panelBase or 0x201

                fun createWin(out: java.io.OutputStream, wid: Int, parent: Int, x: Int, y: Int, w: Int, h: Int) {
                    val cw = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
                    cw.put(1); cw.put(24); cw.putShort(8)
                    cw.putInt(wid); cw.putInt(parent)
                    cw.putShort(x.toShort()); cw.putShort(y.toShort())
                    cw.putShort(w.toShort()); cw.putShort(h.toShort())
                    cw.putShort(0); cw.putShort(1)
                    cw.putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID)
                    cw.putInt(0)
                    out.write(cw.array())
                }

                fun changePropCardinals(out: java.io.OutputStream, wid: Int, propAtom: Int, typeAtom: Int, values: IntArray) {
                    val total = 24 + values.size * 4
                    val bb = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
                    bb.put(18); bb.put(0); bb.putShort((total / 4).toShort())
                    bb.putInt(wid); bb.putInt(propAtom); bb.putInt(typeAtom)
                    bb.put(32); bb.put(0); bb.put(0); bb.put(0)
                    bb.putInt(values.size)
                    for (v in values) bb.putInt(v)
                    out.write(bb.array())
                }

                fun queryGeom(out: java.io.OutputStream, dis: DataInputStream, wid: Int): IntArray {
                    val req = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    req.put(14); req.put(0); req.putShort(2); req.putInt(wid)
                    out.write(req.array()); out.flush()
                    val head = ByteArray(32)
                    while (true) {
                        dis.readFully(head)
                        if ((head[0].toInt() and 0xFF) == 1) {
                            val bb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
                            return intArrayOf(
                                bb.getShort(12).toInt(),
                                bb.getShort(14).toInt(),
                                bb.getShort(16).toInt() and 0xFFFF,
                                bb.getShort(18).toInt() and 0xFFFF
                            )
                        }
                    }
                }

                val netWmType = srv.atomIdForName("_NET_WM_WINDOW_TYPE")!!
                val dockType = srv.atomIdForName("_NET_WM_WINDOW_TYPE_DOCK")!!
                val strutPartial = srv.atomIdForName("_NET_WM_STRUT_PARTIAL")!!
                val atomType = srv.atomIdForName("ATOM") ?: 4
                val cardinalType = srv.atomIdForName("CARDINAL") ?: 6

                // 1. Panel creates dock window and sets type + bottom strut=42
                createWin(panelOut, panelWid, WinlatorXServer.ROOT_WINDOW_ID, 0, 1558, 930, 42)
                changePropCardinals(panelOut, panelWid, netWmType, atomType, intArrayOf(dockType))
                changePropCardinals(panelOut, panelWid, strutPartial, cardinalType, intArrayOf(0, 0, 0, 42, 0, 0, 0, 0, 0, 0, 0, 929))
                panelOut.flush()
                queryGeom(panelOut, panelDis, panelWid)

                // 2. WM creates wrapper frame at (0, 1558), reparents panel at (0, 0), maps frame & panel
                createWin(wmOut, frameWid, WinlatorXServer.ROOT_WINDOW_ID, 0, 1558, 930, 42)
                val rep = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                rep.put(7); rep.put(0); rep.putShort(4)
                rep.putInt(panelWid); rep.putInt(frameWid)
                rep.putShort(0); rep.putShort(0)
                wmOut.write(rep.array())
                val mapFrame = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                mapFrame.put(8); mapFrame.put(0); mapFrame.putShort(2); mapFrame.putInt(frameWid)
                wmOut.write(mapFrame.array())
                val mapPanel = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                mapPanel.put(8); mapPanel.put(0); mapPanel.putShort(2); mapPanel.putInt(panelWid)
                wmOut.write(mapPanel.array())
                wmOut.flush()
                queryGeom(wmOut, wmDis, frameWid)

                // 3. Live portrait resize 930x1600 -> 738x1600, then panel re-asserts strut + ConfigureWindow
                srv.resizeScreen(738, 1600)
                changePropCardinals(panelOut, panelWid, strutPartial, cardinalType, intArrayOf(0, 0, 0, 42, 0, 0, 0, 0, 0, 0, 0, 737))
                val cfg = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                cfg.put(12); cfg.put(0); cfg.putShort(5)
                cfg.putInt(panelWid)
                cfg.putShort(0x0C) // CWWidth | CWHeight
                cfg.putShort(0)
                cfg.putInt(738); cfg.putInt(42)
                panelOut.write(cfg.array())
                panelOut.flush()

                val frameGeom = queryGeom(wmOut, wmDis, frameWid)
                val panelGeom = queryGeom(panelOut, panelDis, panelWid)
                assertEquals("WM frame X must be 0", 0, frameGeom[0])
                assertEquals("WM frame Y must be 1558 (bottom anchored)", 1558, frameGeom[1])
                assertEquals("WM frame width must track 738", 738, frameGeom[2])
                assertEquals("WM frame height must be 42", 42, frameGeom[3])

                assertEquals("Reparented panel relative X must stay 0", 0, panelGeom[0])
                assertEquals("Reparented panel relative Y must stay 0 (NEVER double-offset to 1558!)", 0, panelGeom[1])
                assertEquals("Reparented panel width must match frame (738)", 738, panelGeom[2])
                assertEquals("Reparented panel height must match frame (42)", 42, panelGeom[3])

                val diag = srv.buildWindowTreeDiagSummary()
                assertTrue(
                    "Diag must report panel at abs=0,1558 (on-screen), got: $diag",
                    diag.contains("0x${panelWid.toString(16)}(") && diag.contains("738x42@0,0,abs=0,1558")
                )
            } finally {
                runCatching { wmSock.close() }
                runCatching { panelSock.close() }
            }
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `X11 client disconnect emits UnmapNotify and DestroyNotify to parent WM frame preventing orphan ghost frames`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 29
        }
        val srv = WinlatorXServer(
            screenWidth = 1024,
            screenHeight = 768,
            displayNumber = freeDisplay,
            enableHostWindowDecorations = false,
            onLog = { _, _ -> }
        )
        assertTrue(srv.start())
        try {
            val wmSock = Socket("127.0.0.1", srv.tcpPort)
            val appSock = Socket("127.0.0.1", srv.tcpPort)
            try {
                wmSock.soTimeout = 2500
                appSock.soTimeout = 2500
                val wmOut = wmSock.getOutputStream()
                val wmDis = DataInputStream(wmSock.getInputStream())
                val appOut = appSock.getOutputStream()
                val appDis = DataInputStream(appSock.getInputStream())

                fun handshake(out: java.io.OutputStream, dis: DataInputStream): Int {
                    out.write(byteArrayOf(0x6C, 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0))
                    out.flush()
                    assertEquals(1, dis.readUnsignedByte())
                    dis.skipBytes(5)
                    val addLenWords = dis.readUnsignedByte() or (dis.readUnsignedByte() shl 8)
                    val body = ByteArray(addLenWords * 4)
                    dis.readFully(body)
                    return ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
                }

                val wmBase = handshake(wmOut, wmDis)
                val appBase = handshake(appOut, appDis)
                val frameWid = wmBase or 0x301
                val appWid = appBase or 0x401

                fun createWin(out: java.io.OutputStream, wid: Int, parent: Int, eventMask: Int) {
                    val hasMask = eventMask != 0
                    val cw = ByteBuffer.allocate(if (hasMask) 36 else 32).order(ByteOrder.LITTLE_ENDIAN)
                    cw.put(1); cw.put(24); cw.putShort(if (hasMask) 9 else 8)
                    cw.putInt(wid); cw.putInt(parent)
                    cw.putShort(0); cw.putShort(0)
                    cw.putShort(400); cw.putShort(300)
                    cw.putShort(0); cw.putShort(1)
                    cw.putInt(WinlatorXServer.TRUE_COLOR_VISUAL_ID)
                    cw.putInt(if (hasMask) 0x00000800 else 0)
                    if (hasMask) cw.putInt(eventMask)
                    out.write(cw.array())
                }

                // App creates window
                createWin(appOut, appWid, WinlatorXServer.ROOT_WINDOW_ID, 0)
                appOut.flush()
                // Sync via GetGeometry
                val syncApp = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                syncApp.put(14); syncApp.put(0); syncApp.putShort(2); syncApp.putInt(appWid)
                appOut.write(syncApp.array()); appOut.flush()
                appDis.readFully(ByteArray(32))

                // WM creates frame with SUBSTRUCTURE_NOTIFY_MASK (0x00080000), reparents appWid, maps both
                createWin(wmOut, frameWid, WinlatorXServer.ROOT_WINDOW_ID, 0x00080000)
                val rep = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                rep.put(7); rep.put(0); rep.putShort(4)
                rep.putInt(appWid); rep.putInt(frameWid)
                rep.putShort(0); rep.putShort(0)
                wmOut.write(rep.array())
                val mf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                mf.put(8); mf.put(0); mf.putShort(2); mf.putInt(frameWid)
                wmOut.write(mf.array())
                val ma = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                ma.put(8); ma.put(0); ma.putShort(2); ma.putInt(appWid)
                wmOut.write(ma.array())
                // Sync WM so all map events are processed before app disconnects
                val syncWm = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                syncWm.put(14); syncWm.put(0); syncWm.putShort(2); syncWm.putInt(frameWid)
                wmOut.write(syncWm.array()); wmOut.flush()
                val tmp = ByteArray(32)
                while (true) {
                    wmDis.readFully(tmp)
                    if ((tmp[0].toInt() and 0xFF) == 1) break
                }

                // Abruptly disconnect app client (simulating client exit/crash)
                appSock.close()

                // WM MUST receive both UnmapNotify (18) and DestroyNotify (17) for appWid on frameWid!
                var sawUnmap = false
                var sawDestroy = false
                val deadline = System.currentTimeMillis() + 2000L
                val ev = ByteArray(32)
                while ((!sawUnmap || !sawDestroy) && System.currentTimeMillis() < deadline) {
                    wmDis.readFully(ev)
                    val code = ev[0].toInt() and 0x7F
                    val bb = ByteBuffer.wrap(ev).order(ByteOrder.LITTLE_ENDIAN)
                    val eventWin = bb.getInt(4)
                    val targetWin = bb.getInt(8)
                    if (code == 18 && eventWin == frameWid && targetWin == appWid) sawUnmap = true
                    if (code == 17 && eventWin == frameWid && targetWin == appWid) sawDestroy = true
                }
                assertTrue("WM frame must receive UnmapNotify when framed client disconnects", sawUnmap)
                assertTrue("WM frame must receive DestroyNotify when framed client disconnects", sawDestroy)
            } finally {
                runCatching { wmSock.close() }
                runCatching { appSock.close() }
            }
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `PRoot Firefox wrapper and system prefs disable all PRoot-deadlocking sandboxes, forkserver, Fission bloat, and EGL hangs`() {
        val root = Files.createTempDirectory("snap_ff_proot_").toFile()
        try {
            SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(root, 18923, "test-token")
            val wrapper = File(root, "usr/local/bin/firefox").readText()
            assertShSyntaxOk("PRoot-safe /usr/local/bin/firefox wrapper", wrapper)
            listOf(
                "MOZ_DISABLE_CONTENT_SANDBOX=1",
                "MOZ_DISABLE_GPU_SANDBOX=1",
                "MOZ_DISABLE_RDD_SANDBOX=1",
                "MOZ_DISABLE_GMP_SANDBOX=1",
                "MOZ_DISABLE_SOCKET_PROCESS_SANDBOX=1",
                "MOZ_DISABLE_UTILITY_SANDBOX=1",
                "MOZ_X11_EGL=0",
                "MOZ_WEBRENDER=0",
                "MOZ_ACCELERATED=0",
                "MOZ_USE_XINPUT2=0",
                "GDK_GL=disable",
                "unset MESA_LOADER_DRIVER_OVERRIDE GALLIUM_DRIVER TU_DEBUG"
            ).forEach { expected ->
                assertTrue("Firefox wrapper must contain '$expected'", wrapper.contains(expected))
            }

            val prefs = File(root, "etc/firefox-esr/snapvm-proot.js").readText()
            listOf(
                "pref(\"security.sandbox.content.level\", 0);",
                "pref(\"dom.ipc.forkserver.enable\", false);",
                "pref(\"fission.autostart\", false);",
                "pref(\"dom.ipc.processCount\", 1);",
                "pref(\"gfx.webrender.software\", true);",
                "pref(\"gfx.x11-egl.force-disabled\", true);",
                "pref(\"browser.cache.disk.enable\", false);",
                "pref(\"layout.frame_rate\", 30);"
            ).forEach { expected ->
                assertTrue("Firefox PRoot prefs must contain '$expected'", prefs.contains(expected))
            }

            val policies = File(root, "etc/firefox/policies/policies.json").readText()
            assertTrue("Enterprise policies must disable hardware acceleration", policies.contains("\"HardwareAcceleration\": false"))
            assertTrue("Enterprise policies must disable forkserver", policies.contains("\"dom.ipc.forkserver.enable\""))
            assertTrue("Firefox ESR policies mirror must exist", File(root, "etc/firefox-esr/policies/policies.json").isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `WinlatorXServer SYNC 3_1 CreateCounter, SetCounter, ChangeCounter, and QueryCounter track 64-bit values`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 30
        }
        val srv = WinlatorXServer(
            screenWidth = 800,
            screenHeight = 600,
            displayNumber = freeDisplay,
            enableHostWindowDecorations = false,
            onLog = { _, _ -> }
        )
        assertTrue(srv.start())
        try {
            Socket("127.0.0.1", srv.tcpPort).use { sock ->
                sock.soTimeout = 2500
                val out = sock.getOutputStream()
                val dis = DataInputStream(sock.getInputStream())
                out.write(byteArrayOf(0x6C, 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0))
                out.flush()
                assertEquals(1, dis.readUnsignedByte())
                dis.skipBytes(5)
                val addLenWords = dis.readUnsignedByte() or (dis.readUnsignedByte() shl 8)
                dis.skipBytes(addLenWords * 4)

                val counterId = 0x00200099
                // CreateCounter (minor=2): initial = 10
                val create = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                create.put(WinlatorXServer.SYNC_OPCODE.toByte()); create.put(2); create.putShort(4)
                create.putInt(counterId); create.putInt(0); create.putInt(10)
                out.write(create.array())

                // ChangeCounter (minor=4): delta = +5 -> 15
                val change = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                change.put(WinlatorXServer.SYNC_OPCODE.toByte()); change.put(4); change.putShort(4)
                change.putInt(counterId); change.putInt(0); change.putInt(5)
                out.write(change.array())

                // QueryCounter (minor=5)
                val query = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                query.put(WinlatorXServer.SYNC_OPCODE.toByte()); query.put(5); query.putShort(2)
                query.putInt(counterId)
                out.write(query.array())
                out.flush()

                val reply = ByteArray(32)
                dis.readFully(reply)
                assertEquals(1, reply[0].toInt() and 0xFF)
                val rbb = ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals(0, rbb.getInt(8))
                assertEquals(15, rbb.getInt(12))
            }
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `WinlatorXServer retains CWBackPixmap pixels across FreePixmap so xfwm4 titlebars render visibly`() {
        val freeDisplay = java.net.ServerSocket(0).use { sock ->
            val p = sock.localPort
            if (p >= 6000) p - 6000 else 31
        }
        val srv = WinlatorXServer(
            screenWidth = 400,
            screenHeight = 300,
            displayNumber = freeDisplay,
            enableHostWindowDecorations = false,
            onLog = { _, _ -> }
        )
        assertTrue(srv.start())
        try {
            Socket("127.0.0.1", srv.tcpPort).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val dis = DataInputStream(sock.getInputStream())
                out.write(byteArrayOf(0x6C, 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0))
                out.flush()
                assertEquals(1, dis.readUnsignedByte())
                dis.skipBytes(5)
                val addLenWords = dis.readUnsignedByte() or (dis.readUnsignedByte() shl 8)
                dis.skipBytes(addLenWords * 4)

                val rootId = WinlatorXServer.ROOT_WINDOW_ID
                val pid = 0x00200010
                val gcId = 0x00200011
                val titleWinId = 0x00200012

                // 1. CreatePixmap(depth=24, pid, drawable=root, 8x28)
                val createPix = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                createPix.put(53); createPix.put(24); createPix.putShort(4)
                createPix.putInt(pid); createPix.putInt(rootId); createPix.putShort(8); createPix.putShort(28)
                out.write(createPix.array())

                // 2. CreateGC(gcId, drawable=pid, mask=0)
                val createGc = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                createGc.put(55); createGc.put(0); createGc.putShort(4)
                createGc.putInt(gcId); createGc.putInt(pid); createGc.putInt(0)
                out.write(createGc.array())

                // 3. PutImage(ZPixmap=2, drawable=pid, gc=gcId, 8x28 @ 0,0, depth=24) filled with #0EA5E9 (BGRX = E9 A5 0E FF)
                val pixBytes = ByteArray(8 * 28 * 4)
                for (i in 0 until 8 * 28) {
                    pixBytes[i * 4] = 0xE9.toByte()
                    pixBytes[i * 4 + 1] = 0xA5.toByte()
                    pixBytes[i * 4 + 2] = 0x0E.toByte()
                    pixBytes[i * 4 + 3] = 0xFF.toByte()
                }
                val putImg = ByteBuffer.allocate(24 + pixBytes.size).order(ByteOrder.LITTLE_ENDIAN)
                putImg.put(72); putImg.put(2); putImg.putShort(((24 + pixBytes.size) / 4).toShort())
                putImg.putInt(pid); putImg.putInt(gcId)
                putImg.putShort(8); putImg.putShort(28); putImg.putShort(0); putImg.putShort(0)
                putImg.put(0); putImg.put(24); putImg.putShort(0)
                putImg.put(pixBytes)
                out.write(putImg.array())

                // 4. CreateWindow(titleWinId, parent=root, 10, 10, 120x28, CWBackPixmap=0x01 -> pid)
                val createWin = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN)
                createWin.put(1); createWin.put(24); createWin.putShort(9)
                createWin.putInt(titleWinId); createWin.putInt(rootId)
                createWin.putShort(10); createWin.putShort(10); createWin.putShort(120); createWin.putShort(28)
                createWin.putShort(0); createWin.putShort(1); createWin.putInt(0)
                createWin.putInt(0x00000001) // CWBackPixmap
                createWin.putInt(pid)
                out.write(createWin.array())

                // 5. FreePixmap(pid) immediately — exact xfwm4 pattern!
                val freePix = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                freePix.put(54); freePix.put(0); freePix.putShort(2); freePix.putInt(pid)
                out.write(freePix.array())

                // 6. MapWindow(titleWinId) + ClearArea(titleWinId, 0,0,0,0)
                val mapWin = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                mapWin.put(8); mapWin.put(0); mapWin.putShort(2); mapWin.putInt(titleWinId)
                out.write(mapWin.array())

                val clearArea = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                clearArea.put(61); clearArea.put(0); clearArea.putShort(4)
                clearArea.putInt(titleWinId); clearArea.putShort(0); clearArea.putShort(0); clearArea.putShort(0); clearArea.putShort(0)
                out.write(clearArea.array())

                // Sync via GetInputFocus (opcode 43) so all prior requests finish processing
                val syncReq = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                syncReq.put(43); syncReq.put(0); syncReq.putShort(1)
                out.write(syncReq.array())
                out.flush()

                // Drain events until GetInputFocus reply (type 1)
                val buf = ByteArray(32)
                var gotReply = false
                for (attempt in 0 until 16) {
                    dis.readFully(buf)
                    if ((buf[0].toInt() and 0xFF) == 1) {
                        gotReply = true
                        break
                    }
                }
                assertTrue("Expected GetInputFocus sync reply", gotReply)

                // Verify via GetImage(ZPixmap=2) on titleWinId at (40, 10) 1x1 that the cyan titlebar pixel survived FreePixmap!
                val getImg = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                getImg.put(73); getImg.put(2); getImg.putShort(5)
                getImg.putInt(titleWinId); getImg.putShort(40); getImg.putShort(10); getImg.putShort(1); getImg.putShort(1)
                getImg.putInt(-1)
                out.write(getImg.array())
                out.flush()

                var imgReply: ByteArray? = null
                for (attempt in 0 until 16) {
                    dis.readFully(buf)
                    if ((buf[0].toInt() and 0xFF) == 1) {
                        val extraWords = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
                        val extra = ByteArray(extraWords * 4)
                        if (extra.isNotEmpty()) dis.readFully(extra)
                        imgReply = extra
                        break
                    }
                }
                val pixel = imgReply
                assertNotNull("GetImage must return pixel bytes", pixel)
                assertTrue("GetImage must return at least 4 bytes", pixel!!.size >= 4)
                assertEquals("Blue channel of titlebar pixel must be 0xE9", 0xE9, pixel[0].toInt() and 0xFF)
                assertEquals("Green channel of titlebar pixel must be 0xA5", 0xA5, pixel[1].toInt() and 0xFF)
                assertEquals("Red channel of titlebar pixel must be 0x0E", 0x0E, pixel[2].toInt() and 0xFF)
            }
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `xfwm4 theme, warm-boot self-heal, desktop session script, and Debian Firefox ESR policies enforce OS titlebars and PRoot anti-freeze`() {
        val root = Files.createTempDirectory("snap_titlebar_ff_").toFile()
        try {
            // Seed legacy warm-boot container with borderless_maximize=true
            val legacyXml = File(root, "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfwm4.xml").apply {
                parentFile?.mkdirs()
                writeText("<channel name=\"xfwm4\"><property name=\"borderless_maximize\" type=\"bool\" value=\"true\"/></channel>")
            }
            assertTrue(
                "Warm-boot self-heal must upgrade legacy borderless_maximize=true xfwm4 config and XPMs",
                SnapOsThemeAndBrandingEngine.ensureSnapOsIconActionsAndCssUpToDate(root)
            )
            val upgradedXml = legacyXml.readText()
            assertTrue("xfwm4.xml must disable borderless_maximize", upgradedXml.contains("name=\"borderless_maximize\" type=\"bool\" value=\"false\""))
            assertTrue("xfwm4.xml must disable titleless_maximize", upgradedXml.contains("name=\"titleless_maximize\" type=\"bool\" value=\"false\""))

            val themeDir = File(root, "usr/share/themes/${SnapOsThemeAndBrandingEngine.LINUX_THEME_NAME}/xfwm4")
            listOf(
                "title-1-active.xpm", "title-1-inactive.xpm",
                "close-active.xpm", "close-pressed.xpm", "close-prelight.xpm", "close-inactive.xpm",
                "maximize-active.xpm", "maximize-toggled-active.xpm", "maximize-pressed.xpm",
                "hide-active.xpm", "hide-pressed.xpm",
                "menu-active.xpm", "menu-pressed.xpm"
            ).forEach { name ->
                val f = File(themeDir, name)
                assertTrue("xfwm4 theme asset $name must exist", f.isFile && f.length() > 32L)
            }

            SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(root, 18923, "test-token")
            val esrDistPolicy = File(root, "usr/lib/firefox-esr/distribution/policies.json")
            val esrPref = File(root, "usr/lib/firefox-esr/defaults/pref/snapvm-proot.js")
            val etcEsrPref = File(root, "etc/firefox-esr/firefox-esr.js")
            assertTrue("Debian ESR distribution policies.json must exist", esrDistPolicy.isFile)
            assertTrue("Debian ESR defaults/pref/snapvm-proot.js must exist", esrPref.isFile)
            assertTrue("Debian /etc/firefox-esr/firefox-esr.js must exist", etcEsrPref.isFile)
            val policyTxt = esrDistPolicy.readText()
            assertTrue("Policies must use Status=user to override existing profiles", policyTxt.contains("\"Status\": \"user\""))
            assertTrue("Policies must disable CSD titlebar hiding", policyTxt.contains("\"browser.tabs.inTitlebar\""))
            val wrapperTxt = File(root, "usr/local/bin/firefox").readText()
            assertTrue("Firefox wrapper must export MOZ_DISABLE_GPU=1", wrapperTxt.contains("MOZ_DISABLE_GPU=1"))
            assertTrue("Firefox wrapper must export MOZ_GTK_TITLEBAR_DECORATION=system", wrapperTxt.contains("MOZ_GTK_TITLEBAR_DECORATION=system"))
            assertTrue("Firefox wrapper must export GTK_CSD=0", wrapperTxt.contains("GTK_CSD=0"))

            val sessionScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                isAdrenoGpu = true
            )
            assertShSyntaxOk("XFCE4 session script with xfwm4 software 2D + respawn + GTK_CSD=0", sessionScript)
            assertTrue("Session script must export GTK_CSD=0", sessionScript.contains("export GTK_CSD=\"0\""))
            assertTrue("Session script must export MOZ_GTK_TITLEBAR_DECORATION=system", sessionScript.contains("export MOZ_GTK_TITLEBAR_DECORATION=\"system\""))
            assertTrue("Session script must export MOZ_DISABLE_GPU=1", sessionScript.contains("export MOZ_DISABLE_GPU=\"1\""))
            assertTrue("Session script must isolate xfwm4 from Zink/Mesa overrides", sessionScript.contains("env -u MESA_LOADER_DRIVER_OVERRIDE"))
            assertTrue("Session script must auto-respawn xfwm4 if it exits", sessionScript.contains("xfwm4 stopped — respawning"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `WinlatorXServer SendEvent never echoes WM ButtonPress back to sender or broadcasts on ROOT`() {
        val displayNum = 86
        val server = WinlatorXServer(
            screenWidth = 640,
            screenHeight = 480,
            displayNumber = displayNum,
            enableHostWindowDecorations = false
        )
        assertTrue("WinlatorXServer must start for SendEvent anti-loop audit", server.start())
        try {
            assertTrue("X11 TCP listener must be ready", server.waitForTcpReady(timeoutMs = 3000L))
            Socket("127.0.0.1", 6000 + displayNum).use { wmSock ->
                wmSock.soTimeout = 1500
                val out = wmSock.getOutputStream()
                val inp = DataInputStream(wmSock.getInputStream())

                // Connect WM client (X11 LSB handshake)
                val handshake = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                    .put('l'.code.toByte()).put(0).putShort(11).putShort(0).putShort(0).putShort(0).putShort(0)
                    .array()
                out.write(handshake)
                out.flush()
                val hdr = ByteArray(8)
                inp.readFully(hdr)
                assertEquals("X11 handshake must succeed", 1, hdr[0].toInt() and 0xFF)
                val extraLen = ByteBuffer.wrap(hdr, 6, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                val setupBody = ByteArray(extraLen * 4)
                inp.readFully(setupBody)
                val sb = ByteBuffer.wrap(setupBody).order(ByteOrder.LITTLE_ENDIAN)
                val xidBase = sb.getInt(4)
                val vendorLen = sb.getShort(16).toInt() and 0xFFFF
                val numFormats = sb.get(21).toInt() and 0xFF
                val rootOffset = 32 + ((vendorLen + 3) and 3.inv()) + (numFormats * 8)
                val rootWid = sb.getInt(rootOffset)

                // WM subscribes to ButtonPressMask (0x04) | SubstructureNotifyMask (0x80000) on ROOT
                val cwa = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                    .put(2.toByte()).put(0).putShort(4) // ChangeWindowAttributes
                    .putInt(rootWid)
                    .putInt(0x00000800) // CWEventMask
                    .putInt(0x00080004) // SubstructureNotifyMask | ButtonPressMask
                    .array()
                out.write(cwa)

                // WM creates its own frame window with ButtonPressMask selected
                val frameWid = xidBase + 1
                val createFrame = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN)
                    .put(1.toByte()).put(24.toByte()).putShort(9)
                    .putInt(frameWid).putInt(rootWid)
                    .putShort(0).putShort(0).putShort(300).putShort(200)
                    .putShort(0).putShort(1).putInt(0)
                    .putInt(0x00000800) // CWEventMask
                    .putInt(0x00000004) // ButtonPressMask
                    .array()
                out.write(createFrame)

                // WM sends SendEvent(op25) with ButtonPress(code=4) to PointerWindow(0), ROOT, and frameWid
                for ((dest, mask) in listOf(0 to 0x00000004, rootWid to 0x00080004, rootWid to 0, frameWid to 0x00000004, frameWid to 0)) {
                    val ev = ByteArray(32)
                    ev[0] = 4 // ButtonPress
                    ev[1] = 1 // Button 1
                    val sendEv = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                        .put(25.toByte()).put(0.toByte()).putShort(11) // SendEvent, propagate=False
                        .putInt(dest)
                        .putInt(mask)
                        .put(ev)
                        .array()
                    out.write(sendEv)
                }

                // Follow with GetInputFocus (op43) sync barrier: if ANY synthetic ButtonPress echoed back,
                // it would arrive BEFORE the GetInputFocus reply!
                val getFocus = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                    .put(43.toByte()).put(0).putShort(1)
                    .array()
                out.write(getFocus)
                out.flush()

                // Drain packets up to the GetInputFocus reply (type 1); CreateNotify (16) is expected from CreateWindow,
                // but ZERO synthetic ButtonPress (code 4 / 0x84) events may ever echo back to the WM!
                val packet = ByteArray(32)
                var gotFocusReply = false
                var echoedButtonPressCount = 0
                for (attempt in 0 until 16) {
                    inp.readFully(packet)
                    val pktType = packet[0].toInt() and 0xFF
                    if (pktType == 1) {
                        gotFocusReply = true
                        break
                    }
                    if ((pktType and 0x7F) == 4) {
                        echoedButtonPressCount++
                    }
                }
                assertTrue("Expected GetInputFocus sync reply", gotFocusReply)
                assertEquals(
                    "WM must receive ZERO self-echoed synthetic ButtonPress events from SendEvent(op25)",
                    0,
                    echoedButtonPressCount
                )
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun `Linux guest Vulkan ICD probing, 2D XFCE shell isolation, snap-gpu-run, and Wine winevulkan protection work cleanly`() {
        val root = Files.createTempDirectory("snap_gpu_icd_audit_").toFile()
        try {
            // 1. Dangling ICD JSON pointing to a missing .so must be rejected (never emitted as VK_ICD_FILENAMES!)
            val icdDir = File(root, "usr/share/vulkan/icd.d").apply { mkdirs() }
            val libDir = File(root, "usr/lib/aarch64-linux-gnu").apply { mkdirs() }
            File(icdDir, "freedreno_icd.aarch64.json").writeText(
                """{"ICD":{"library_path":"/usr/lib/aarch64-linux-gnu/libvulkan_freedreno.so","api_version":"1.3.255"}}"""
            )
            val missingLibRes = SnapLinuxContainerEngine.resolveGuestVulkanIcd(root, preferTurnip = true)
            assertNull("Dangling Turnip ICD with missing .so must be rejected", missingLibRes.turnipIcdGuestPath)

            // 2. Once libvulkan_freedreno.so + Lavapipe exist inside distroRoot, both are verified cleanly
            File(libDir, "libvulkan_freedreno.so").writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))
            File(icdDir, "lvp_icd.aarch64.json").writeText(
                """{"ICD":{"library_path":"libvulkan_lvp.so","api_version":"1.3.255"}}"""
            )
            File(libDir, "libvulkan_lvp.so").writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))

            val adrenoRes = SnapLinuxContainerEngine.resolveGuestVulkanIcd(root, preferTurnip = true)
            assertEquals("/usr/share/vulkan/icd.d/freedreno_icd.aarch64.json", adrenoRes.turnipIcdGuestPath)
            assertEquals("/usr/share/vulkan/icd.d/lvp_icd.aarch64.json", adrenoRes.lavapipeIcdGuestPath)
            assertEquals("/usr/share/vulkan/icd.d/freedreno_icd.aarch64.json", adrenoRes.bestAvailableIcdGuestPath)

            val nonAdrenoRes = SnapLinuxContainerEngine.resolveGuestVulkanIcd(root, preferTurnip = false)
            assertEquals("/usr/share/vulkan/icd.d/lvp_icd.aarch64.json", nonAdrenoRes.bestAvailableIcdGuestPath)

            // 3. XFCE4 session script must dynamically verify Turnip ICD + /dev/kgsl-3d0, export VK_DRIVER_FILES,
            //    and isolate xfce4-panel, xfdesktop, xfsettingsd, thunar, and xfce4-notifyd from Zink overrides.
            val script = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                isAdrenoGpu = true
            )
            assertShSyntaxOk("XFCE4 GPU-isolated session script", script)
            assertTrue("Session script must export VK_DRIVER_FILES alongside VK_ICD_FILENAMES", script.contains("export VK_DRIVER_FILES=\"\$_SNAP_TURNIP_ICD\""))
            assertTrue("Session script must isolate xfce4-panel from Zink", script.contains("GDK_GL=disable xfce4-panel"))
            assertTrue("Session script must isolate xfdesktop from Zink", script.contains("GDK_GL=disable xfdesktop"))
            assertTrue("Session script must isolate xfsettingsd from Zink", script.contains("GDK_GL=disable xfsettingsd"))
            assertTrue("Session script must isolate thunar from Zink", script.contains("GDK_GL=disable thunar"))

            // 4. snap-gpu-run and snap-gpu-check wrappers must be installed and pass /bin/sh -n
            SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(distroRoot = root)
            val gpuRun = File(root, "usr/local/bin/snap-gpu-run")
            val gpuCheck = File(root, "usr/local/bin/snap-gpu-check")
            assertTrue("snap-gpu-run must exist", gpuRun.isFile)
            assertTrue("snap-gpu-check must exist", gpuCheck.isFile)
            assertShSyntaxOk("snap-gpu-run", gpuRun.readText())
            assertShSyntaxOk("snap-gpu-check", gpuCheck.readText())
            assertTrue("snap-gpu-run must set both VK_ICD_FILENAMES and VK_DRIVER_FILES", gpuRun.readText().contains("VK_DRIVER_FILES="))

            // 5. WineAutoDllManager must protect winevulkan/vulkan-1 builtin bridge when DXVK/VKD3D is active
            val merged = WineAutoDllManager.buildMergedOverrides(
                wrapper = WineDxWrapperOption.DXVK_GPLASYNC,
                stagedKeys = setOf("d3d11", "dxgi", "d3d12"),
                dxvkActive = true,
                vkd3dActive = true,
                existingEnvOverrides = "winevulkan=d;vulkan-1=d"
            )
            assertTrue("DXVK/VKD3D must restore winevulkan=b over stale disabled override (got: $merged)", merged.contains("winevulkan=b"))
            assertTrue("DXVK/VKD3D must restore vulkan-1=b over stale disabled override (got: $merged)", merged.contains("vulkan-1=b"))
            assertTrue("DXVK/VKD3D must set d3d11=n,b", merged.contains("d3d11=n,b"))
            assertTrue("DXVK/VKD3D must set dxgi=n,b", merged.contains("dxgi=n,b"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `Debian Trixie PRoot link2symlink, conffile non-interactive hardening, stale lock cleanup, and snap_recover_dpkg broken-dep recovery pass real shell execution`() {
        val tempRoot = Files.createTempDirectory("snap_trixie_proot_recovery_").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val distroRoot = File(tempRoot, "containers/debian_13/rootfs").apply { mkdirs() }
            val prootBin = File(tempRoot, "proot").apply {
                writeText("#!/bin/sh\necho --link2symlink\n")
                setExecutable(true, false)
            }

            // 1. PROOT_L2S_DIR must live inside distroRoot/.l2s (Termux proot-distro layout), never unmounted proot_tmp/l2s_*
            val (_, hostEnv) = SnapLinuxContainerEngine.buildProotCommand(
                prootBinary = prootBin,
                filesDir = filesDir,
                cacheDir = cacheDir,
                distroRoot = distroRoot,
                guestCommand = listOf("/bin/sh", "-c", "true")
            )
            val expectedL2sDir = File(distroRoot, ".l2s")
            assertEquals(expectedL2sDir.absolutePath, hostEnv["PROOT_L2S_DIR"])
            assertTrue("PROOT_L2S_DIR must exist inside distroRoot", expectedL2sDir.isDirectory)
            val aptRepair = SnapLinuxContainerEngine.PackageManagerKind.APT.repairCmd
            assertFalse("APT repairCmd must not gate apt-get install -f behind &&", aptRepair.contains("&&"))
            assertTrue(
                "APT repairCmd must run dpkg --configure -a with --force-confdef --force-confold followed by ; and apt-get -f install -y",
                aptRepair.contains("--force-confdef --force-confold </dev/null; ") && aptRepair.contains("apt-get -f install -y")
            )
            val uniRepair = SnapLinuxUniversalAdapters.UniversalPackageManager.APT.repairCommand
            assertFalse("UniversalPackageManager.APT.repairCommand must not use &&", uniRepair.contains("&&"))
            assertTrue(uniRepair.contains("--force-confdef --force-confold </dev/null; ") && uniRepair.contains("apt-get -f install -y"))

            // 2. Plant stale shadow/group locks and dangling pre-fix l2s_* / *.dpkg-new symlinks alongside valid symlinks
            val etcDir = File(distroRoot, "etc").apply { mkdirs() }
            val staleLocks = listOf("group.lock", "gshadow.lock", "passwd.lock", "shadow.lock", ".pwd.lock")
                .map { name -> File(etcDir, name).apply { writeText("999\n") } }
            val usrBin = File(distroRoot, "usr/bin").apply { mkdirs() }
            val klibcBin = File(distroRoot, "usr/lib/klibc/bin").apply { mkdirs() }
            val danglingL2sLink = File(usrBin, "perl.dpkg-new").toPath()
            Files.createSymbolicLink(danglingL2sLink, File("/data/user/0/app/files/proot_tmp/l2s_123/abc").toPath())
            val danglingKlibcLink = File(klibcBin, "zcat.dpkg-tmp").toPath()
            Files.createSymbolicLink(danglingKlibcLink, File("/data/user/0/app/files/proot_tmp/l2s_123/def").toPath())
            val validTarget = File(usrBin, "real_tool").apply { writeText("#!/bin/sh\n") }
            val validLink = File(usrBin, "tool_link").toPath()
            Files.createSymbolicLink(validLink, validTarget.toPath())

            SnapLinuxHardeningAndProvisionEngine.prepareHardenedGuestEnvironment(
                distroRoot = distroRoot,
                distroId = "debian_13",
                pkgManager = SnapLinuxContainerEngine.PackageManagerKind.APT
            )

            val dpkgProotCfg = File(distroRoot, "etc/dpkg/dpkg.cfg.d/99snap-proot")
            assertTrue("99snap-proot dpkg config must be written", dpkgProotCfg.isFile)
            val cfgText = dpkgProotCfg.readText()
            assertTrue(cfgText.contains("force-confdef") && cfgText.contains("force-confold"))
            staleLocks.forEach { lock ->
                assertFalse("Stale shadow/group lock ${lock.name} must be cleared", lock.exists())
            }
            assertFalse("Dangling proot_tmp/l2s_ symlink must be removed", Files.isSymbolicLink(danglingL2sLink))
            assertFalse("Dangling *.dpkg-tmp symlink must be removed", Files.isSymbolicLink(danglingKlibcLink))
            assertTrue("Valid non-dangling symlink must be preserved", Files.isSymbolicLink(validLink) && Files.exists(validLink))

            // 3. Generated APT tier installer script syntax, non-interactive dpkg flags, and pre-Tier-1 audit hook
            val script = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
                distroId = "debian_13",
                pm = SnapLinuxContainerEngine.PackageManagerKind.APT,
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                includeTier2 = true
            )
            assertShSyntaxOk("debian_13_tier_install.sh", script)
            assertTrue(script.contains("DPKG_OPTS=\"--force-confdef --force-confold\""))
            assertTrue(script.contains("avahi-daemon.postinst"))
            assertTrue(script.contains("rtkit.postinst"))
            assertTrue(script.contains("initramfs-tools-core.postinst"))
            assertTrue(script.contains("fuse3.postinst"))
            assertTrue(script.contains("Pre-existing broken dpkg state detected after apt-get update"))

            // 4. Execute the extracted snap_recover_dpkg() function under real /bin/sh with stateful dpkg/apt-get stubs
            //    simulating broken dependencies (dpkg --configure -a fails until apt-get install -f & --reinstall run).
            val hostSh = File("/bin/sh")
            if (hostSh.canExecute()) {
                val fnStart = script.indexOf("snap_recover_dpkg() {")
                assertTrue("snap_recover_dpkg function must be present", fnStart >= 0)
                val fnEnd = script.indexOf("\n}\n", fnStart)
                assertTrue("snap_recover_dpkg function must close cleanly", fnEnd > fnStart)
                val snapRecoverFn = script.substring(fnStart, fnEnd + 3)

                val simRoot = File(tempRoot, "sim_guest").apply { mkdirs() }
                val simBin = File(simRoot, "bin").apply { mkdirs() }
                val simEtc = File(simRoot, "etc").apply { mkdirs() }
                val simInfo = File(simRoot, "var/lib/dpkg/info").apply { mkdirs() }
                val simState = File(simRoot, "state").apply { mkdirs() }
                File(simEtc, "group.lock").writeText("123\n")
                File(simEtc, "passwd.lock").writeText("123\n")
                val avahiPostinst = File(simInfo, "avahi-daemon.postinst").apply { writeText("#!/bin/sh\nexit 1\n") }
                val rtkitArmPostinst = File(simInfo, "rtkit:arm64.postinst").apply { writeText("#!/bin/sh\nexit 1\n") }
                val logFile = File(simState, "calls.log")
                val fixedMarker = File(simState, "apt_fixed")
                val reinstMarker = File(simState, "reinstalled_perl")

                fun writeStub(name: String, body: String) {
                    File(simBin, name).apply {
                        writeText("#!/bin/sh\n$body\n")
                        setExecutable(true, false)
                    }
                }
                writeStub("sleep", "exit 0")
                writeStub(
                    "dpkg",
                    """
                    printf 'dpkg %s\n' "${'$'}*" >> "${logFile.absolutePath}"
                    if [ "${'$'}1" = "--audit" ]; then
                        if [ -f "${fixedMarker.absolutePath}" ] && [ -f "${reinstMarker.absolutePath}" ]; then
                            exit 0
                        fi
                        echo "The following packages are in a mess due to serious problems:"
                        echo " perl"
                        exit 0
                    fi
                    if [ -f "${fixedMarker.absolutePath}" ] && [ -f "${reinstMarker.absolutePath}" ]; then
                        exit 0
                    fi
                    echo "dpkg: dependency problems prevent configuration of libmailtools-perl:"
                    echo " libmailtools-perl depends on perl:any; however: Package perl is not installed."
                    exit 1
                    """.trimIndent()
                )
                writeStub(
                    "dpkg-query",
                    """
                    if [ ! -f "${reinstMarker.absolutePath}" ]; then
                        printf 'perl half-installed\n'
                    fi
                    exit 0
                    """.trimIndent()
                )
                writeStub(
                    "apt-get",
                    """
                    printf 'apt-get %s\n' "${'$'}*" >> "${logFile.absolutePath}"
                    case " ${'$'}* " in
                        *" --reinstall "*) touch "${reinstMarker.absolutePath}" ;;
                    esac
                    case " ${'$'}* " in
                        *" -f "*) touch "${fixedMarker.absolutePath}" ;;
                    esac
                    exit 0
                    """.trimIndent()
                )

                // Rewrite absolute guest paths in the extracted function to simRoot so real /bin/sh runs safely unprivileged
                val sandboxedFn = snapRecoverFn
                    .replace("/etc/", "${simRoot.absolutePath}/etc/")
                    .replace("/var/lib/dpkg/", "${simRoot.absolutePath}/var/lib/dpkg/")

                val harness = File(simRoot, "run_recovery.sh").apply {
                    writeText(
                        """
                        #!/bin/sh
                        set +e
                        export PATH="${simBin.absolutePath}:/usr/bin:/bin"
                        APT_UPDATE_OK=1
                        DPKG_OPTS="--force-confdef --force-confold"
                        APT_OPTS="-y -o Acquire::Retries=3 -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold"
                        $sandboxedFn
                        snap_recover_dpkg
                        """.trimIndent() + "\n"
                    )
                    setExecutable(true, false)
                }

                val proc = ProcessBuilder(hostSh.absolutePath, harness.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                val out = proc.inputStream.bufferedReader().readText()
                assertTrue("snap_recover_dpkg harness timed out", proc.waitFor(10, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals("snap_recover_dpkg must recover and exit 0; output:\n$out", 0, proc.exitValue())

                val calls = logFile.readText()
                assertTrue("Must pass --force-confdef --force-confold to dpkg --configure -a; calls:\n$calls",
                    calls.contains("dpkg --configure -a --force-confdef --force-confold"))
                assertTrue("Must invoke apt-get install --reinstall perl when half-installed; calls:\n$calls",
                    calls.contains("--reinstall perl"))
                assertTrue("Must still invoke apt-get install -f even when dpkg --configure -a returned 1; calls:\n$calls",
                    calls.contains("apt-get install -f"))
                assertFalse("Stale /etc/group.lock must be deleted by snap_recover_dpkg", File(simEtc, "group.lock").exists())
                assertFalse("Stale /etc/passwd.lock must be deleted by snap_recover_dpkg", File(simEtc, "passwd.lock").exists())
                assertTrue("avahi-daemon.postinst must be neutralized to exit 0", avahiPostinst.readText().contains("exit 0"))
                assertTrue("Multi-arch rtkit:arm64.postinst must be neutralized to exit 0", rtkitArmPostinst.readText().contains("exit 0"))
            }
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(tempRoot)
        }
    }
}








