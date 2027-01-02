package com.ruralerides.snapvm.engine

import java.io.File

/**
 * Sections 5D, 5E & 13: SnapLinux Power-User OS Suite Engine.
 *
 * Generates genuine, PRoot-native desktop plumbing & power-user configs inside any Linux container:
 * - Borderless `xfce4-desktop.xml` (honoring `_NET_WM_WINDOW_TYPE_DESKTOP` without framed windows)
 * - 4-Mode Desktop Layout Switcher (`xfce4-panel.xml`):
 *   1. SnapOS Flagship (Windows 11 Centered Taskbar)
 *   2. Classic Desktop (Left Start + Bottom Bar)
 *   3. macOS Style (Top Menu Bar + Floating Bottom Dock)
 *   4. Ubuntu Left Dock
 * - Aero Window Tiling & OS Hotkeys (`xfce4-keyboard-shortcuts.xml`: Super+Arrows, Alt+Tab, Super+D, Super+Space, F12)
 * - 12 Thunar Swiss-Army Custom Right-Click Actions (`~/.config/Thunar/uca.xml`)
 * - Obsidian `rofi` Spotlight theme (`~/.config/rofi/`) & click-through `conky` HUD (`~/.config/conky/conky.conf`)
 * - PRoot Service Manager (`/usr/local/bin/snap-svc`: dbus, clipboard-sync, pulseaudio-bridge, ssh-server :2222,
 *   vnc-server, local-http, code-server, syncthing, snapai-server)
 * - Unified `snapos-settings`, `snap-webapp` PWA builder, `snap-clean-cache`, PRoot-safe `/usr/local/bin/firefox`
 *   wrapper, `snap-gamemode`, `snap-cron`, and full SnapAPI CLI tools (`snap-notify`, `snap-clip`, `snap-thermals`,
 *   `snap-tts`, `snap-logs`, `snap-snapshot`, `snap-share`, `snap-export`, `snap-linux`, `snap-vm`).
 */
object SnapLinuxPowerOsSuiteEngine {

    enum class SnapOsDesktopLayout(
        val id: String,
        val label: String,
        val shortLabel: String,
        val description: String
    ) {
        SNAPOS_FLAGSHIP_WIN11(
            id = "win11_centered",
            label = "SnapOS Flagship (Win11 Centered)",
            shortLabel = "Win11 Center",
            description = "Centered bottom obsidian taskbar with SnapOS menu, pinned apps, tasklist, tray & clock."
        ),
        CLASSIC_DESKTOP(
            id = "classic_bottom",
            label = "Classic Desktop (Left Start)",
            shortLabel = "Classic",
            description = "Traditional bottom taskbar with left Start menu, quick-launch strip, window bar & system tray."
        ),
        MACOS_STYLE(
            id = "macos_dock",
            label = "macOS Style (Top Bar + Dock)",
            shortLabel = "macOS",
            description = "Slim top menu bar with clock & tray plus centered floating obsidian bottom app dock."
        ),
        UBUNTU_LEFT_DOCK(
            id = "ubuntu_left_dock",
            label = "Ubuntu Left Dock",
            shortLabel = "Ubuntu Dock",
            description = "Vertical left-edge app dock paired with a slim top status/menu bar."
        );

        companion object {
            fun fromId(raw: String?): SnapOsDesktopLayout =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: SNAPOS_FLAGSHIP_WIN11
        }
    }

    /**
     * Generates borderless `xfce4-desktop.xml` configuring native wallpaper backdrop & desktop icons
     * directly on the root desktop surface (never spawning a separate framed desktop window).
     */
    fun generateBorderlessXfdesktopXml(
        wallpaperPath: String = SnapOsThemeAndBrandingEngine.LINUX_WALLPAPER_GUEST_PATH
    ): String = buildString {
        fun appendWorkspace(name: String) {
            append("        <property name=\"").append(name).append("\" type=\"empty\">\n")
            append("          <property name=\"color-style\" type=\"int\" value=\"0\"/>\n")
            append("          <property name=\"image-show\" type=\"bool\" value=\"true\"/>\n")
            append("          <property name=\"image-style\" type=\"int\" value=\"5\"/>\n")
            append("          <property name=\"last-image\" type=\"string\" value=\"").append(wallpaperPath).append("\"/>\n")
            append("          <property name=\"rgba1\" type=\"array\">\n")
            append("            <value type=\"double\" value=\"0.06\"/>\n")
            append("            <value type=\"double\" value=\"0.09\"/>\n")
            append("            <value type=\"double\" value=\"0.16\"/>\n")
            append("            <value type=\"double\" value=\"1.0\"/>\n")
            append("          </property>\n")
            append("          <property name=\"rgba2\" type=\"array\">\n")
            append("            <value type=\"double\" value=\"0.04\"/>\n")
            append("            <value type=\"double\" value=\"0.07\"/>\n")
            append("            <value type=\"double\" value=\"0.12\"/>\n")
            append("            <value type=\"double\" value=\"1.0\"/>\n")
            append("          </property>\n")
            append("        </property>\n")
        }
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<!-- SnapOS-Desktop-v3 -->\n")
        append("<channel name=\"xfce4-desktop\" version=\"1.0\">\n")
        append("  <property name=\"desktop-icons\" type=\"empty\">\n")
        append("    <property name=\"style\" type=\"int\" value=\"2\"/>\n")
        append("    <property name=\"icon-size\" type=\"uint\" value=\"40\"/>\n")
        append("    <property name=\"single-click\" type=\"bool\" value=\"true\"/>\n")
        append("    <property name=\"use-custom-font-size\" type=\"bool\" value=\"true\"/>\n")
        append("    <property name=\"font-size\" type=\"double\" value=\"9.5\"/>\n")
        append("    <property name=\"show-tooltips\" type=\"bool\" value=\"true\"/>\n")
        append("    <property name=\"show-thumbnails\" type=\"bool\" value=\"false\"/>\n")
        append("    <property name=\"file-icons\" type=\"empty\">\n")
        append("      <property name=\"show-thumbnails\" type=\"bool\" value=\"false\"/>\n")
        append("      <property name=\"show-home\" type=\"bool\" value=\"true\"/>\n")
        append("      <property name=\"show-filesystem\" type=\"bool\" value=\"false\"/>\n")
        append("      <property name=\"show-trash\" type=\"bool\" value=\"true\"/>\n")
        append("      <property name=\"show-removable\" type=\"bool\" value=\"false\"/>\n")
        append("    </property>\n")
        append("  </property>\n")
        append("  <property name=\"desktop-menu\" type=\"empty\">\n")
        append("    <property name=\"show\" type=\"bool\" value=\"true\"/>\n")
        append("  </property>\n")
        append("  <property name=\"backdrop\" type=\"empty\">\n")
        append("    <property name=\"single-workspace-mode\" type=\"bool\" value=\"true\"/>\n")
        append("    <property name=\"single-workspace-number\" type=\"int\" value=\"0\"/>\n")
        append("    <property name=\"screen0\" type=\"empty\">\n")
        append("      <property name=\"monitor0\" type=\"empty\">\n")
        appendWorkspace("workspace0")
        appendWorkspace("workspace1")
        append("      </property>\n")
        append("      <property name=\"monitorscreen\" type=\"empty\">\n")
        appendWorkspace("workspace0")
        append("      </property>\n")
        append("      <property name=\"monitorVNC-0\" type=\"empty\">\n")
        appendWorkspace("workspace0")
        append("      </property>\n")
        append("      <property name=\"monitorSnapVM-0\" type=\"empty\">\n")
        appendWorkspace("workspace0")
        appendWorkspace("workspace1")
        append("      </property>\n")
        append("      <property name=\"monitordefault\" type=\"empty\">\n")
        appendWorkspace("workspace0")
        append("      </property>\n")
        append("      <property name=\"monitorVirtual-0\" type=\"empty\">\n")
        appendWorkspace("workspace0")
        append("      </property>\n")
        append("    </property>\n")
        append("  </property>\n")
        append("</channel>\n")
    }

    /**
     * Generates `xfce4-panel.xml` matching the selected [SnapOsDesktopLayout] with SnapOS menu,
     * pinned launchers (Web Browser, Thunar, SnapShell, Mousepad, SnapStore, Steam, SnapAI, SnapOS Settings),
     * active tasklist, workspace pager, show-desktop, clipboard, system tray, clock (`%I:%M %p`), and power menu.
     */
    fun generateXfce4PanelXml(
        layout: SnapOsDesktopLayout,
        screenWidth: Int = 1280,
        screenHeight: Int = 720,
        use24HourClock: Boolean = false
    ): String {
        val midX = (screenWidth / 2).coerceAtLeast(320)
        val bottomY = (screenHeight - 20).coerceAtLeast(240)
        val midY = (screenHeight / 2).coerceAtLeast(240)
        val panelHeight = if (maxOf(screenWidth, screenHeight) >= 2400) 38 else 42
        val clockFormat = if (use24HourClock) "%H:%M" else "%I:%M %p"

        val panelsSection = when (layout) {
            SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11 -> """
              <property name="panels" type="array">
                <value type="int" value="1"/>
                <property name="dark-mode" type="bool" value="true"/>
                <property name="panel-1" type="empty">
                  <property name="position" type="string" value="p=10;x=$midX;y=$bottomY"/>
                  <property name="length" type="uint" value="100"/>
                  <property name="position-locked" type="bool" value="true"/>
                  <property name="size" type="uint" value="$panelHeight"/>
                  <property name="background-style" type="uint" value="1"/>
                  <property name="background-rgba" type="array">
                    <value type="double" value="0.070588"/>
                    <value type="double" value="0.094118"/>
                    <value type="double" value="0.129412"/>
                    <value type="double" value="0.96"/>
                  </property>
                  <property name="plugin-ids" type="array">
                    <value type="int" value="14"/>
                    <value type="int" value="1"/>
                    <value type="int" value="2"/>
                    <value type="int" value="3"/>
                    <value type="int" value="4"/>
                    <value type="int" value="5"/>
                    <value type="int" value="6"/>
                    <value type="int" value="7"/>
                    <value type="int" value="8"/>
                    <value type="int" value="9"/>
                    <value type="int" value="10"/>
                    <value type="int" value="15"/>
                    <value type="int" value="11"/>
                    <value type="int" value="12"/>
                    <value type="int" value="13"/>
                    <value type="int" value="16"/>
                  </property>
                </property>
              </property>
            """.trimIndent()

            SnapOsDesktopLayout.CLASSIC_DESKTOP -> """
              <property name="panels" type="array">
                <value type="int" value="1"/>
                <property name="dark-mode" type="bool" value="true"/>
                <property name="panel-1" type="empty">
                  <property name="position" type="string" value="p=10;x=0;y=$bottomY"/>
                  <property name="length" type="uint" value="100"/>
                  <property name="position-locked" type="bool" value="true"/>
                  <property name="size" type="uint" value="40"/>
                  <property name="background-style" type="uint" value="1"/>
                  <property name="background-rgba" type="array">
                    <value type="double" value="0.070588"/>
                    <value type="double" value="0.094118"/>
                    <value type="double" value="0.129412"/>
                    <value type="double" value="0.98"/>
                  </property>
                  <property name="plugin-ids" type="array">
                    <value type="int" value="1"/>
                    <value type="int" value="2"/>
                    <value type="int" value="3"/>
                    <value type="int" value="4"/>
                    <value type="int" value="5"/>
                    <value type="int" value="6"/>
                    <value type="int" value="7"/>
                    <value type="int" value="8"/>
                    <value type="int" value="9"/>
                    <value type="int" value="10"/>
                    <value type="int" value="15"/>
                    <value type="int" value="11"/>
                    <value type="int" value="12"/>
                    <value type="int" value="13"/>
                    <value type="int" value="16"/>
                  </property>
                </property>
              </property>
            """.trimIndent()

            SnapOsDesktopLayout.MACOS_STYLE -> """
              <property name="panels" type="array">
                <value type="int" value="1"/>
                <value type="int" value="2"/>
                <property name="dark-mode" type="bool" value="true"/>
                <property name="panel-1" type="empty">
                  <property name="position" type="string" value="p=6;x=0;y=0"/>
                  <property name="length" type="uint" value="100"/>
                  <property name="position-locked" type="bool" value="true"/>
                  <property name="size" type="uint" value="28"/>
                  <property name="background-style" type="uint" value="1"/>
                  <property name="background-rgba" type="array">
                    <value type="double" value="0.043137"/>
                    <value type="double" value="0.058824"/>
                    <value type="double" value="0.078431"/>
                    <value type="double" value="0.92"/>
                  </property>
                  <property name="plugin-ids" type="array">
                    <value type="int" value="1"/>
                    <value type="int" value="10"/>
                    <value type="int" value="15"/>
                    <value type="int" value="11"/>
                    <value type="int" value="13"/>
                    <value type="int" value="16"/>
                  </property>
                </property>
                <property name="panel-2" type="empty">
                  <property name="position" type="string" value="p=10;x=$midX;y=$bottomY"/>
                  <property name="length" type="uint" value="1"/>
                  <property name="position-locked" type="bool" value="true"/>
                  <property name="size" type="uint" value="48"/>
                  <property name="background-style" type="uint" value="1"/>
                  <property name="background-rgba" type="array">
                    <value type="double" value="0.070588"/>
                    <value type="double" value="0.094118"/>
                    <value type="double" value="0.129412"/>
                    <value type="double" value="0.92"/>
                  </property>
                  <property name="plugin-ids" type="array">
                    <value type="int" value="2"/>
                    <value type="int" value="3"/>
                    <value type="int" value="4"/>
                    <value type="int" value="5"/>
                    <value type="int" value="6"/>
                    <value type="int" value="7"/>
                    <value type="int" value="8"/>
                    <value type="int" value="9"/>
                    <value type="int" value="12"/>
                  </property>
                </property>
              </property>
            """.trimIndent()

            SnapOsDesktopLayout.UBUNTU_LEFT_DOCK -> """
              <property name="panels" type="array">
                <value type="int" value="1"/>
                <value type="int" value="2"/>
                <property name="dark-mode" type="bool" value="true"/>
                <property name="panel-1" type="empty">
                  <property name="position" type="string" value="p=6;x=0;y=0"/>
                  <property name="length" type="uint" value="100"/>
                  <property name="position-locked" type="bool" value="true"/>
                  <property name="size" type="uint" value="28"/>
                  <property name="background-style" type="uint" value="1"/>
                  <property name="background-rgba" type="array">
                    <value type="double" value="0.043137"/>
                    <value type="double" value="0.058824"/>
                    <value type="double" value="0.078431"/>
                    <value type="double" value="0.95"/>
                  </property>
                  <property name="plugin-ids" type="array">
                    <value type="int" value="1"/>
                    <value type="int" value="10"/>
                    <value type="int" value="15"/>
                    <value type="int" value="11"/>
                    <value type="int" value="13"/>
                    <value type="int" value="16"/>
                  </property>
                </property>
                <property name="panel-2" type="empty">
                  <property name="mode" type="uint" value="1"/>
                  <property name="position" type="string" value="p=8;x=0;y=$midY"/>
                  <property name="length" type="uint" value="100"/>
                  <property name="position-locked" type="bool" value="true"/>
                  <property name="size" type="uint" value="44"/>
                  <property name="background-style" type="uint" value="1"/>
                  <property name="background-rgba" type="array">
                    <value type="double" value="0.070588"/>
                    <value type="double" value="0.094118"/>
                    <value type="double" value="0.129412"/>
                    <value type="double" value="0.95"/>
                  </property>
                  <property name="plugin-ids" type="array">
                    <value type="int" value="2"/>
                    <value type="int" value="3"/>
                    <value type="int" value="4"/>
                    <value type="int" value="5"/>
                    <value type="int" value="6"/>
                    <value type="int" value="7"/>
                    <value type="int" value="8"/>
                    <value type="int" value="9"/>
                    <value type="int" value="12"/>
                  </property>
                </property>
              </property>
            """.trimIndent()
        }

        val indentedPanels = panelsSection.prependIndent("  ")
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<!-- SnapOS Desktop Layout: ${layout.id} -->\n")
            append("<!-- SnapOS-Panel-v3 -->\n")
            append("<channel name=\"xfce4-panel\" version=\"1.0\">\n")
            append("  <property name=\"configver\" type=\"int\" value=\"2\"/>\n")
            append(indentedPanels).append("\n")
            append(
                """
                  <property name="plugins" type="empty">
                <property name="plugin-1" type="string" value="applicationsmenu">
                  <property name="button-title" type="string" value="SnapOS"/>
                  <property name="button-icon" type="string" value="rural-erides"/>
                  <property name="show-button-title" type="bool" value="true"/>
                </property>
                <property name="plugin-2" type="string" value="launcher">
                  <property name="items" type="array">
                    <value type="string" value="firefox.desktop"/>
                  </property>
                </property>
                <property name="plugin-3" type="string" value="launcher">
                  <property name="items" type="array">
                    <value type="string" value="thunar.desktop"/>
                  </property>
                </property>
                <property name="plugin-4" type="string" value="launcher">
                  <property name="items" type="array">
                    <value type="string" value="snapshell.desktop"/>
                  </property>
                </property>
                <property name="plugin-5" type="string" value="launcher">
                  <property name="items" type="array">
                    <value type="string" value="mousepad.desktop"/>
                  </property>
                </property>
                <property name="plugin-6" type="string" value="launcher">
                  <property name="items" type="array">
                    <value type="string" value="snapstore.desktop"/>
                  </property>
                </property>
                <property name="plugin-7" type="string" value="launcher">
                  <property name="items" type="array">
                    <value type="string" value="steam-snapos.desktop"/>
                  </property>
                </property>
                <property name="plugin-8" type="string" value="launcher">
                  <property name="items" type="array">
                    <value type="string" value="snapai.desktop"/>
                  </property>
                </property>
                <property name="plugin-9" type="string" value="launcher">
                  <property name="items" type="array">
                    <value type="string" value="snapos-settings.desktop"/>
                  </property>
                </property>
                <property name="plugin-10" type="string" value="tasklist">
                  <property name="grouping" type="uint" value="1"/>
                  <property name="show-handle" type="bool" value="false"/>
                </property>
                <property name="plugin-11" type="string" value="pager">
                  <property name="rows" type="uint" value="1"/>
                </property>
                <property name="plugin-12" type="string" value="showdesktop"/>
                <property name="plugin-13" type="string" value="systray">
                  <property name="icon-size" type="int" value="20"/>
                  <property name="square-icons" type="bool" value="true"/>
                </property>
                <property name="plugin-14" type="string" value="separator">
                  <property name="expand" type="bool" value="true"/>
                  <property name="style" type="uint" value="0"/>
                </property>
                <property name="plugin-15" type="string" value="separator">
                  <property name="expand" type="bool" value="true"/>
                  <property name="style" type="uint" value="0"/>
                </property>
                <property name="plugin-16" type="string" value="clock">
                  <property name="digital-format" type="string" value="$clockFormat"/>
                  <property name="show-frame" type="bool" value="false"/>
                  <property name="mode" type="uint" value="2"/>
                </property>
                  </property>
                """.trimIndent().prependIndent("  ")
            )
            append("\n</channel>\n")
        }
    }

    /**
     * Removes any `actions` or `power-manager` plugin nodes (and their IDs in `plugin-ids`)
     * from an existing `xfce4-panel.xml` string so `wrapper-2.0` stops querying unavailable
     * `org.xfce.SessionManager` / `org.freedesktop.login1` D-Bus methods in PRoot.
     */
    fun stripActionsPluginFromPanelXml(rawXml: String): String {
        return runCatching {
            val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { isExpandEntityReferences = false }
            }
            val builder = factory.newDocumentBuilder()
            val doc = rawXml.byteInputStream(Charsets.UTF_8).use { builder.parse(it) }
            val props = doc.getElementsByTagName("property")
            val blockedIds = mutableSetOf<String>()
            val toRemove = mutableListOf<org.w3c.dom.Node>()
            for (i in 0 until props.length) {
                val el = props.item(i) as? org.w3c.dom.Element ?: continue
                val name = el.getAttribute("name")
                val value = el.getAttribute("value")
                if (name.startsWith("plugin-") && value in setOf("actions", "power-manager", "xfce4-power-manager")) {
                    val idStr = name.removePrefix("plugin-").trim()
                    if (idStr.isNotEmpty()) blockedIds += idStr
                    toRemove += el
                }
            }
            toRemove.forEach { node -> node.parentNode?.removeChild(node) }
            if (blockedIds.isNotEmpty()) {
                val values = doc.getElementsByTagName("value")
                val valToRemove = mutableListOf<org.w3c.dom.Node>()
                for (i in 0 until values.length) {
                    val el = values.item(i) as? org.w3c.dom.Element ?: continue
                    val parentEl = el.parentNode as? org.w3c.dom.Element ?: continue
                    if (parentEl.getAttribute("name") == "plugin-ids" && el.getAttribute("value") in blockedIds) {
                        valToRemove += el
                    }
                }
                valToRemove.forEach { node -> node.parentNode?.removeChild(node) }
            }
            val tf = javax.xml.transform.TransformerFactory.newInstance()
            val transformer = tf.newTransformer().apply {
                setOutputProperty(javax.xml.transform.OutputKeys.ENCODING, "UTF-8")
                setOutputProperty(javax.xml.transform.OutputKeys.INDENT, "yes")
            }
            val sw = java.io.StringWriter()
            transformer.transform(javax.xml.transform.dom.DOMSource(doc), javax.xml.transform.stream.StreamResult(sw))
            sw.toString()
        }.getOrElse {
            generateXfce4PanelXml(SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11)
        }
    }

    /**
     * Ensures both user and system `xfce4-panel.xml` inside [distroRoot] omit the `actions`
     * plugin (`CanShutdown` / `CanRestart` / `CanSuspend` / `CanHibernate` / `CanHybridSleep`).
     */
    fun sanitizeXfcePanelXmlIfNeeded(
        distroRoot: File,
        layout: SnapOsDesktopLayout = SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
        screenWidth: Int = 1280,
        screenHeight: Int = 720,
        use24HourClock: Boolean = false
    ): Boolean {
        var modified = false
        val userRel = "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-panel.xml"
        val userPanelFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, userRel)
        val userContent = runCatching {
            if (userPanelFile.isFile) userPanelFile.readText(Charsets.UTF_8) else ""
        }.getOrDefault("")
        val hasLegacyAnchor = userContent.contains("p=5;x=") ||
            userContent.contains("p=1;x=24") ||
            !userContent.contains("SnapOS-Panel-v3")
        val hasBadPlugin = userContent.contains("value=\"actions\"") ||
            userContent.contains("power-manager") ||
            userContent.contains("plugin-17") ||
            userContent.isBlank() ||
            hasLegacyAnchor ||
            !validateXmlWellFormed(userContent)
        if (hasBadPlugin) {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                userRel,
                generateXfce4PanelXml(
                    layout = layout,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    use24HourClock = use24HourClock
                )
            )
            modified = true
        }

        val sysRel = "etc/xdg/xfce4/xfconf/xfce-perchannel-xml/xfce4-panel.xml"
        val sysPanelFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, sysRel)
        if (sysPanelFile.isFile && !java.nio.file.Files.isSymbolicLink(sysPanelFile.toPath())) {
            val sysContent = runCatching { sysPanelFile.readText(Charsets.UTF_8) }.getOrDefault("")
            if (sysContent.contains("value=\"actions\"") || sysContent.contains("power-manager")) {
                RootfsSafeIo.safeWriteRootfsText(distroRoot, sysRel, stripActionsPluginFromPanelXml(sysContent))
                modified = true
            }
        }
        return modified
    }

    /**
     * Ensures `root/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-desktop.xml` is well-formed XML
     * and includes `monitorSnapVM-0` (matching the live RandR output name of SNAPVM-X11) so `xfdesktop`
     * renders the SnapOS wallpaper and desktop icons instead of falling back to the default grey screen.
     */
    fun ensureSnapMonitorXfdesktopXmlIfNeeded(
        distroRoot: File,
        wallpaperPath: String = SnapOsThemeAndBrandingEngine.LINUX_WALLPAPER_GUEST_PATH
    ): Boolean {
        val desktopRel = "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-desktop.xml"
        val desktopFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, desktopRel)
        val existing = if (desktopFile.isFile && !java.nio.file.Files.isSymbolicLink(desktopFile.toPath())) {
            runCatching { desktopFile.readText(Charsets.UTF_8) }.getOrDefault("")
        } else ""
        val needsWrite = existing.isBlank() ||
            !existing.contains("monitorSnapVM-0") ||
            !existing.contains("SnapOS-Desktop-v3") ||
            !existing.contains("single-workspace-mode") ||
            !existing.contains("name=\"rgba1\"") ||
            !existing.contains("name=\"rgba2\"") ||
            existing.contains("name=\"monitor1\"") ||
            existing.contains("name=\"color1\"") ||
            existing.contains("name=\"color2\"") ||
            !validateXmlWellFormed(existing)
        if (!needsWrite) return false
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            desktopRel,
            generateBorderlessXfdesktopXml(wallpaperPath)
        )
        return true
    }

    /**
     * Generates XFCE4 keyboard shortcuts XML for Aero Window Tiling (`Super+Arrows`),
     * `Super+D` (Show Desktop), `Super+Space` (`rofi` Spotlight), and `F12` (Quake Drop-Down Terminal).
     */
    fun writeXfce4KeyboardShortcutsXml(home: File): File {
        val xfconfDir = File(home, ".config/xfce4/xfconf/xfce-perchannel-xml").apply { mkdirs() }
        val file = File(xfconfDir, "xfce4-keyboard-shortcuts.xml")
        RootfsSafeIo.safeWriteFileAtomic(
            file,
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <channel name="xfce4-keyboard-shortcuts" version="1.0">
              <property name="commands" type="empty">
                <property name="custom" type="empty">
                  <property name="override" type="bool" value="true"/>
                  <property name="&lt;Super&gt;space" type="string" value="rofi -show drun -show-icons"/>
                  <property name="F12" type="string" value="xfce4-terminal --drop-down"/>
                  <property name="&lt;Super&gt;e" type="string" value="thunar /root/SnapShared"/>
                  <property name="&lt;Super&gt;Return" type="string" value="xfce4-terminal"/>
                  <property name="&lt;Super&gt;i" type="string" value="snapos-settings"/>
                </property>
              </property>
              <property name="xfwm4" type="empty">
                <property name="custom" type="empty">
                  <property name="override" type="bool" value="true"/>
                  <property name="&lt;Super&gt;Left" type="string" value="tile_left_key"/>
                  <property name="&lt;Super&gt;Right" type="string" value="tile_right_key"/>
                  <property name="&lt;Super&gt;Up" type="string" value="maximize_window_key"/>
                  <property name="&lt;Super&gt;Down" type="string" value="tile_down_key"/>
                  <property name="&lt;Super&gt;d" type="string" value="show_desktop_key"/>
                  <property name="&lt;Alt&gt;Tab" type="string" value="cycle_windows_key"/>
                  <property name="&lt;Alt&gt;F4" type="string" value="close_window_key"/>
                </property>
              </property>
            </channel>
            """.trimIndent() + "\n"
        )
        return file
    }

    /**
     * Writes Thunar Swiss-Army Right-Click Custom Actions (`~/.config/Thunar/uca.xml`):
     * 12 power-user actions covering SnapShell, Code Editor, Script runner, Proton 11 `.exe`/`.msi`,
     * QEMU `.iso`/`.qcow2`, SnapAppImage, `ffmpeg` media converter, `tesseract-ocr` text extractor,
     * `.tar.zst`/`.zip`/`.7z` compression & extraction, diff/SHA256 checksum, OpenSSL encrypt/decrypt,
     * and Android Share Sheet handoff.
     */
    private data class UcaActionDef(
        val id: String,
        val icon: String,
        val name: String,
        val command: String,
        val description: String,
        val patterns: String,
        val flagsXml: String
    )

    fun escapeXmlText(raw: String): String = buildString(raw.length + 16) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    fun validateXmlWellFormed(xmlContent: String): Boolean {
        if (xmlContent.isBlank()) return false
        val lowered = xmlContent.lowercase(java.util.Locale.ROOT)
        if (lowered.contains("<!doctype") || lowered.contains("<!entity")) return false
        return runCatching {
            val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                // Guard Apache/Xerces-specific features individually: Android's Harmony/Expat
                // DocumentBuilderFactory throws ParserConfigurationException on unknown features.
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { isExpandEntityReferences = false }
            }
            val builder = factory.newDocumentBuilder()
            builder.setErrorHandler(org.xml.sax.helpers.DefaultHandler())
            xmlContent.byteInputStream(Charsets.UTF_8).use { inp ->
                builder.parse(inp)
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Checks `<home>/.config/Thunar/uca.xml` and self-heals/overwrites it if missing or malformed
     * (e.g., stale unescaped `&` on line 16 from earlier builds). Returns `true` if rewritten.
     */
    fun ensureValidThunarCustomActionsXml(home: File): Boolean {
        val file = File(home, ".config/Thunar/uca.xml")
        if (file.isFile) {
            val existing = runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
            if (existing.isNotBlank() && validateXmlWellFormed(existing)) {
                return false
            }
        }
        writeThunarCustomActionsXml(home)
        return true
    }

    fun buildThunarCustomActionsXml(): String {
        val actions = listOf(
            UcaActionDef(
                id = "snapos-uca-01",
                icon = "utilities-terminal",
                name = "Open in SnapShell Here",
                command = "xfce4-terminal --working-directory=%f",
                description = "Open SnapShell terminal in this directory",
                patterns = "*",
                flagsXml = "<directories/>"
            ),
            UcaActionDef(
                id = "snapos-uca-02",
                icon = "accessories-text-editor",
                name = "Open in Code Editor",
                command = "sh -c 'if command -v code >/dev/null 2>&1; then code --no-sandbox %F; elif command -v geany >/dev/null 2>&1; then geany %F; else mousepad %F; fi'",
                description = "Edit selected file in VS Code, Geany, or Mousepad",
                patterns = "*",
                flagsXml = "<text-files/><other-files/>"
            ),
            UcaActionDef(
                id = "snapos-uca-03",
                icon = "system-run",
                name = "Run Script in SnapShell",
                command = "xfce4-terminal -H -e \"sh -c 'chmod +x %f; %f'\"",
                description = "Execute shell or Python script in SnapShell",
                patterns = "*.sh;*.py",
                flagsXml = "<text-files/><other-files/>"
            ),
            UcaActionDef(
                id = "snapos-uca-04",
                icon = "wine",
                name = "Open in SnapVM Proton 11 / Wine Prefix",
                command = "snap-wine run %f",
                description = "Launch Windows .exe or .msi inside SnapVM Wine/Proton 11 prefix",
                patterns = "*.exe;*.msi;*.EXE;*.MSI",
                flagsXml = "<other-files/>"
            ),
            UcaActionDef(
                id = "snapos-uca-05",
                icon = "computer",
                name = "Boot in SnapVM QEMU",
                command = "snap-vm boot-iso %f",
                description = "Boot ISO or attach QCOW2 disk in SnapVM QEMU",
                patterns = "*.iso;*.qcow2;*.img;*.vmdk",
                flagsXml = "<other-files/>"
            ),
            UcaActionDef(
                id = "snapos-uca-06",
                icon = "application-x-executable",
                name = "Run via SnapAppImage (FUSE-less)",
                command = "snap-appimage %f",
                description = "Execute AppImage via --appimage-extract-and-run",
                patterns = "*.AppImage;*.appimage",
                flagsXml = "<other-files/>"
            ),
            UcaActionDef(
                id = "snapos-uca-07",
                icon = "applications-multimedia",
                name = "Convert Media (ffmpeg)",
                command = "sh -c 'if command -v zenity >/dev/null 2>&1 && [ -n \"\$DISPLAY\" ]; then FMT=\$(zenity --list --title=\"Convert Media\" --column=\"Format\" mp4 mp3 wav gif webp png 2>/dev/null); else printf \"Format (mp4/mp3/wav/gif/webp/png): \"; read -r FMT; fi; [ -n \"\$FMT\" ] && ffmpeg -y -i %f \"%f.\$FMT\" && snap-notify \"Media Converted\" \"%n.\$FMT\"'",
                description = "Convert video, audio, or image using ffmpeg",
                patterns = "*",
                flagsXml = "<audio-files/><video-files/><image-files/>"
            ),
            UcaActionDef(
                id = "snapos-uca-08",
                icon = "edit-find",
                name = "Extract Text from Image (OCR)",
                command = "sh -c 'TXT=\$(tesseract %f stdout 2>/dev/null); printf \"%s\" \"\$TXT\" | xclip -selection clipboard 2>/dev/null; snap-clip set \"\$TXT\"; snap-notify \"OCR Complete\" \"Copied extracted text to clipboard\"'",
                description = "Extract text via tesseract-ocr into Linux and Android clipboards",
                patterns = "*.png;*.jpg;*.jpeg;*.webp;*.bmp;*.tiff",
                flagsXml = "<image-files/>"
            ),
            UcaActionDef(
                id = "snapos-uca-09",
                icon = "package-x-generic",
                name = "Compress (.tar.zst / .zip / .7z)",
                command = "sh -c 'if command -v zenity >/dev/null 2>&1 && [ -n \"\$DISPLAY\" ]; then FMT=\$(zenity --list --title=\"Compress Archive\" --column=\"Type\" tar.zst zip 7z 2>/dev/null); else FMT=zip; fi; case \"\$FMT\" in tar.zst) tar --zstd -cf \"%f.tar.zst\" -C %d %n;; zip) zip -r \"%f.zip\" %n;; 7z) 7z a \"%f.7z\" %f;; esac'",
                description = "Compress selection into .tar.zst, .zip, or .7z archive",
                patterns = "*",
                flagsXml = "<directories/><other-files/><text-files/><image-files/><audio-files/><video-files/>"
            ),
            UcaActionDef(
                id = "snapos-uca-10",
                icon = "document-properties",
                name = "Compare Files & SHA256 Checksum",
                command = "sh -c 'if [ \$# -ge 2 ]; then if command -v meld >/dev/null 2>&1; then meld \"\$1\" \"\$2\"; else diff -u \"\$1\" \"\$2\" | (command -v zenity >/dev/null 2>&1 && [ -n \"\$DISPLAY\" ] && zenity --text-info --title=\"Diff Compare\" 2>/dev/null || cat); fi; else OUT=\"SHA256: \$(sha256sum \"\$1\" | cut -d\" \" -f1)\\nMD5: \$(md5sum \"\$1\" | cut -d\" \" -f1)\"; (command -v zenity >/dev/null 2>&1 && [ -n \"\$DISPLAY\" ] && zenity --info --title=\"File Checksums\" --text=\"\$OUT\" 2>/dev/null) || printf \"%b\\n\" \"\$OUT\"; fi' -- %F",
                description = "Compare two files (meld/diff) or compute SHA-256 and MD5 checksums",
                patterns = "*",
                flagsXml = "<other-files/><text-files/><image-files/><audio-files/><video-files/>"
            ),
            UcaActionDef(
                id = "snapos-uca-11",
                icon = "dialog-password",
                name = "Encrypt / Decrypt File (OpenSSL)",
                command = "sh -c 'if command -v zenity >/dev/null 2>&1 && [ -n \"\$DISPLAY\" ]; then PASS=\$(zenity --password --title=\"OpenSSL AES-256 Passphrase\" 2>/dev/null); else printf \"Passphrase: \"; stty -echo 2>/dev/null; read -r PASS; stty echo 2>/dev/null; echo; fi; [ -z \"\$PASS\" ] && exit 0; case %n in *.enc) openssl enc -d -aes-256-cbc -pbkdf2 -in %f -out \"%f.dec\" -pass \"pass:\$PASS\";; *) openssl enc -aes-256-cbc -salt -pbkdf2 -in %f -out \"%f.enc\" -pass \"pass:\$PASS\";; esac'",
                description = "Password-encrypt or decrypt file using OpenSSL AES-256-CBC",
                patterns = "*",
                flagsXml = "<other-files/><text-files/>"
            ),
            UcaActionDef(
                id = "snapos-uca-12",
                icon = "document-send",
                name = "Send to Android Share Sheet",
                command = "snap-open-android %f",
                description = "Share file or open URL via Android native share sheet",
                patterns = "*",
                flagsXml = "<other-files/><text-files/><image-files/><audio-files/><video-files/>"
            )
        )
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<actions>\n")
            for (a in actions) {
                append("  <action>\n")
                append("    <icon>").append(escapeXmlText(a.icon)).append("</icon>\n")
                append("    <name>").append(escapeXmlText(a.name)).append("</name>\n")
                append("    <unique-id>").append(escapeXmlText(a.id)).append("</unique-id>\n")
                append("    <command>").append(escapeXmlText(a.command)).append("</command>\n")
                append("    <description>").append(escapeXmlText(a.description)).append("</description>\n")
                append("    <patterns>").append(escapeXmlText(a.patterns)).append("</patterns>\n")
                append("    ").append(a.flagsXml).append("\n")
                append("  </action>\n")
            }
            append("</actions>\n")
        }
    }

    fun writeThunarCustomActionsXml(home: File): File {
        val thunarDir = File(home, ".config/Thunar").apply { mkdirs() }
        val file = File(thunarDir, "uca.xml")
        RootfsSafeIo.safeWriteFileAtomic(file, buildThunarCustomActionsXml())
        return file
    }

    /**
     * Writes `rofi` Spotlight (`~/.config/rofi/config.rasi` + `snapos-obsidian.rasi`)
     * and click-through `conky` Obsidian HUD (`~/.config/conky/conky.conf`).
     */
    fun writeRofiAndConkyConfigs(
        home: File,
        theme: SnapOsThemeAndBrandingEngine.SnapOsThemeId = SnapOsThemeAndBrandingEngine.SnapOsThemeId.CYBER_OBSIDIAN
    ) {
        val rofiDir = File(home, ".config/rofi").apply { mkdirs() }
        RootfsSafeIo.safeWriteFileAtomic(
            File(rofiDir, "config.rasi"),
            """
            configuration {
                modi: "drun,window,run,filebrowser,calc,emoji";
                show-icons: true;
                icon-theme: "${SnapOsThemeAndBrandingEngine.LINUX_ICON_THEME_NAME}";
                font: "DejaVu Sans 11";
                display-drun: "SnapOS Apps";
                display-window: "Windows";
                display-run: "Run";
                display-filebrowser: "Files";
                display-calc: "Calc";
                display-emoji: "Emoji";
            }
            @theme "~/.config/rofi/snapos-obsidian.rasi"
            """.trimIndent() + "\n"
        )
        RootfsSafeIo.safeWriteFileAtomic(
            File(rofiDir, "snapos-obsidian.rasi"),
            """
            * {
                bg: ${theme.bgHex};
                bg-alt: ${theme.surfaceHex};
                border-col: ${theme.borderHex};
                fg: ${theme.textHex};
                accent: ${theme.primaryAccentHex};
                accent-alt: ${theme.secondaryAccentHex};
                background-color: @bg;
                text-color: @fg;
            }
            window {
                width: 560px;
                border: 2px;
                border-color: @accent;
                border-radius: 10px;
                padding: 12px;
            }
            inputbar {
                background-color: @bg-alt;
                border: 1px;
                border-color: @border-col;
                border-radius: 6px;
                padding: 8px 10px;
                margin: 0px 0px 10px 0px;
            }
            listview {
                lines: 8;
                spacing: 4px;
            }
            element selected {
                background-color: @accent;
                text-color: @bg;
                border-radius: 6px;
            }
            """.trimIndent() + "\n"
        )

        val conkyDir = File(home, ".config/conky").apply { mkdirs() }
        RootfsSafeIo.safeWriteFileAtomic(
            File(conkyDir, "conky.conf"),
            """
            conky.config = {
                alignment = 'top_right',
                background = true,
                double_buffer = true,
                gap_x = 14,
                gap_y = 44,
                border_inner_margin = 10,
                minimum_width = 238,
                own_window = true,
                own_window_class = 'Conky',
                own_window_type = 'desktop',
                own_window_transparent = false,
                own_window_colour = '070B12',
                own_window_hints = 'undecorated,below,sticky,skip_taskbar,skip_pager',
                draw_borders = true,
                border_width = 1,
                draw_shades = false,
                draw_outline = false,
                default_color = 'E2E8F0',
                color1 = '38BDF8',
                color2 = '34D399',
                font = 'DejaVu Sans Mono:size=9',
                update_interval = 4.0,
            }
            conky.text = [[
            ${'$'}{color1}SNAPOS v2.0 • OBSIDIAN HUD${'$'}color
            ${'$'}{hr 1}
            ${'$'}{color2}Host :${'$'}color ${'$'}nodename (${'$'}machine)
            ${'$'}{color2}CPU  :${'$'}color ${'$'}{execi 4 snap-cpu-label 2>/dev/null || echo 'Active'}  ${'$'}{cpubar 6,85}
            ${'$'}{color2}RAM* :${'$'}color ${'$'}mem / ${'$'}memmax (${'$'}memperc%)
            ${'$'}{color2}Disk :${'$'}color ${'$'}{fs_used /} / ${'$'}{fs_size /}
            ${'$'}{color2}GPU  :${'$'}color ${'$'}{execi 60 snap-gpu-label 2>/dev/null || echo 'LLVMpipe (CPU)'}
            ${'$'}{color2}Power:${'$'}color ${'$'}{execi 30 snap-battery-label 2>/dev/null || echo 'Online'}
            ${'$'}{color1}*Host shared /proc/meminfo${'$'}color
            ]]
            """.trimIndent() + "\n"
        )
    }

    /**
     * Installs the full PRoot-native service manager (`snap-svc`), `snapos-settings`,
     * `snap-webapp`, `snap-clean-cache`, PRoot-safe `/usr/local/bin/firefox` wrapper,
     * `snap-gamemode`, `snap-cron`, complete SnapAPI CLI wrappers, quiet MOTD, and `fastfetch` config.
     */
    fun writeProotServiceManagerAndPowerScripts(
        distroRoot: File,
        apiPort: Int = SnapApiBridgeServer.DEFAULT_PORT,
        apiToken: String = ""
    ) {
        val usrLocalBin = File(distroRoot, "usr/local/bin").apply { mkdirs() }
        val etcDir = File(distroRoot, "etc").apply { mkdirs() }
        val home = File(distroRoot, "root").apply { mkdirs() }
        val safeToken = apiToken.replace("'", "")
        val apiBaseExpr = "\${SNAPAPI_URL:-http://127.0.0.1:$apiPort}"
        val apiTokenExpr = "\${SNAPAPI_TOKEN:-$safeToken}"

        // Quiet Rural Erides MOTD
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "etc/motd",
            "SnapVM Studio v2.0 • Keep It Rural Y'all — @bradleycallison\n"
        )

        val scripts = linkedMapOf(
            // PRoot Service Manager (replaces systemd inside PRoot cleanly with PID files, lock hygiene, and accurate state reporting)
            "snap-svc" to """
                #!/bin/sh
                PID_DIR="/var/run/snap-svc"
                mkdir -p "${'$'}PID_DIR" 2>/dev/null || true
                CMD="${'$'}{1:-status}"
                SVC="${'$'}2"

                CORE_SVCS="dbus clipboard-sync pulseaudio-bridge"
                OPTIONAL_SVCS="ssh-server vnc-server local-http code-server syncthing aria2-rpc snapai-server"

                lan_ip() {
                  ip route get 1.1.1.1 2>/dev/null | awk '{for(i=1;i<=NF;i++) if(${'$'}i=="src") print ${'$'}(i+1)}' | head -n1
                }

                pid_alive() {
                  _p="${'$'}1"
                  [ -n "${'$'}_p" ] && kill -0 "${'$'}_p" 2>/dev/null
                }

                clear_stale_pid() {
                  _pf="${'$'}PID_DIR/${'$'}1.pid"
                  if [ -f "${'$'}_pf" ]; then
                    _p="${'$'}(cat "${'$'}_pf" 2>/dev/null)"
                    if ! pid_alive "${'$'}_p"; then
                      rm -f "${'$'}_pf" 2>/dev/null || true
                    fi
                  fi
                }

                pulse_port_open() {
                  _host="127.0.0.1"
                  _port="4713"
                  case "${'$'}{PULSE_SERVER:-}" in
                    tcp:*:*) _hp="${'$'}{PULSE_SERVER#tcp:}"; _host="${'$'}{_hp%%:*}"; _port="${'$'}{_hp##*:}" ;;
                  esac
                  if command -v python3 >/dev/null 2>&1; then
                    python3 -c "import socket,sys; s=socket.socket(); s.settimeout(0.25); sys.exit(0 if s.connect_ex(('${'$'}_host',int('${'$'}_port')))==0 else 1)" 2>/dev/null
                    return ${'$'}?
                  elif command -v nc >/dev/null 2>&1; then
                    nc -z -w 1 "${'$'}_host" "${'$'}_port" >/dev/null 2>&1
                    return ${'$'}?
                  fi
                  return 1
                }

                svc_installed() {
                  case "${'$'}1" in
                    dbus) command -v dbus-daemon >/dev/null 2>&1 ;;
                    clipboard-sync) return 0 ;;
                    pulseaudio-bridge) return 0 ;;
                    ssh-server) command -v dropbear >/dev/null 2>&1 || command -v sshd >/dev/null 2>&1 ;;
                    vnc-server) command -v x11vnc >/dev/null 2>&1 || command -v Xtigervnc >/dev/null 2>&1 ;;
                    local-http) command -v python3 >/dev/null 2>&1 ;;
                    code-server) command -v code-server >/dev/null 2>&1 ;;
                    syncthing) command -v syncthing >/dev/null 2>&1 ;;
                    aria2-rpc) command -v aria2c >/dev/null 2>&1 ;;
                    snapai-server) command -v llama-server >/dev/null 2>&1 ;;
                    *) return 1 ;;
                  esac
                }

                ensure_dbus_dirs_and_clean_lock() {
                  mkdir -p /run/dbus /var/run/dbus 2>/dev/null || true
                  chmod 0755 /run/dbus /var/run/dbus 2>/dev/null || true
                  clear_stale_pid dbus
                  if [ -e /run/dbus/system_bus_socket ] && ! pgrep -f 'dbus-daemon.*(--system|snapvm-system-dbus)' >/dev/null 2>&1; then
                    rm -f /run/dbus/system_bus_socket /var/run/dbus/system_bus_socket 2>/dev/null || true
                  fi
                }

                start_svc() {
                  case "${'$'}1" in
                    core)
                      start_svc dbus
                      start_svc clipboard-sync
                      start_svc pulseaudio-bridge
                      ;;
                    dbus)
                      ensure_dbus_dirs_and_clean_lock
                      if [ -S /run/dbus/system_bus_socket ]; then
                        _dp="${'$'}(pgrep -f 'dbus-daemon.*(--system|snapvm-system-dbus)' 2>/dev/null | head -n1)"
                        [ -n "${'$'}_dp" ] && echo "${'$'}_dp" > "${'$'}PID_DIR/dbus.pid"
                        echo "[snap-svc] dbus already running${'$'}{_dp:+ (PID=${'$'}_dp)}"
                      elif command -v dbus-daemon >/dev/null 2>&1; then
                        rm -f /run/dbus/system_bus_socket 2>/dev/null || true
                        if [ -f /tmp/snapvm-system-dbus.conf ]; then
                          dbus-daemon --config-file=/tmp/snapvm-system-dbus.conf --nofork --nopidfile >/tmp/snap-dbus.log 2>&1 &
                          echo ${'$'}! > "${'$'}PID_DIR/dbus.pid"
                        else
                          dbus-daemon --system --fork >/tmp/snap-dbus.log 2>&1 || echo "[snap-svc] dbus system bus skipped (session bus active)"
                          _dp="${'$'}(pgrep -f 'dbus-daemon.*--system' 2>/dev/null | head -n1)"
                          [ -n "${'$'}_dp" ] && echo "${'$'}_dp" > "${'$'}PID_DIR/dbus.pid"
                        fi
                        _w=0
                        while [ "${'$'}_w" -lt 15 ]; do
                          [ -S /run/dbus/system_bus_socket ] && break
                          sleep 0.05
                          _w=${'$'}((_w + 1))
                        done
                        if [ -S /run/dbus/system_bus_socket ]; then
                          chmod 0666 /run/dbus/system_bus_socket 2>/dev/null || true
                          ln -sf /run/dbus/system_bus_socket /var/run/dbus/system_bus_socket 2>/dev/null || true
                          echo "[snap-svc] dbus ready (/run/dbus/system_bus_socket)"
                        fi
                      else
                        echo "[snap-svc] dbus-daemon not installed."
                        exit 1
                      fi
                      ;;
                    clipboard-sync)
                      clear_stale_pid clipboard-sync
                      if [ -f "${'$'}PID_DIR/clipboard-sync.pid" ]; then
                        echo "[snap-svc] clipboard-sync already running (PID=${'$'}(cat "${'$'}PID_DIR/clipboard-sync.pid"))"
                        return 0
                      fi
                      (while true; do sleep 3; done) >/dev/null 2>&1 &
                      echo ${'$'}! > "${'$'}PID_DIR/clipboard-sync.pid"
                      echo "[snap-svc] clipboard-sync running (PID=${'$'}!)"
                      ;;
                    pulseaudio-bridge)
                      export PULSE_SERVER="${'$'}{PULSE_SERVER:-tcp:127.0.0.1:4713}"
                      echo "${'$'}PULSE_SERVER" > "${'$'}PID_DIR/pulseaudio-bridge.endpoint"
                      if pulse_port_open; then
                        echo "[snap-svc] pulseaudio-bridge active -> ${'$'}PULSE_SERVER"
                      else
                        echo "[snap-svc] pulseaudio-bridge configured -> ${'$'}PULSE_SERVER (host endpoint not reachable yet)"
                      fi
                      ;;
                    ssh-server)
                      clear_stale_pid ssh-server
                      IP=${'$'}(lan_ip); IP=${'$'}{IP:-127.0.0.1}
                      if command -v dropbear >/dev/null 2>&1; then
                        dropbear -R -E -p 127.0.0.1:2222 -P "${'$'}PID_DIR/ssh-server.pid" >/tmp/snap-ssh.log 2>&1 &
                      elif command -v sshd >/dev/null 2>&1; then
                        mkdir -p /run/sshd
                        ssh-keygen -A >/dev/null 2>&1 || true
                        /usr/sbin/sshd -p 2222 -o ListenAddress=127.0.0.1 -o PermitRootLogin=yes -o PidFile="${'$'}PID_DIR/ssh-server.pid" >/tmp/snap-ssh.log 2>&1 &
                      else
                        echo "[snap-svc] Install dropbear or openssh-server first via SnapStore."
                        exit 1
                      fi
                      echo "[snap-svc] ssh-server listening on loopback port 2222"
                      echo "  Connect: ssh -p 2222 root@127.0.0.1 (LAN: ${'$'}IP via adb forward)"
                      ;;
                    vnc-server)
                      clear_stale_pid vnc-server
                      if command -v x11vnc >/dev/null 2>&1; then
                        x11vnc -localhost -display "${'$'}{DISPLAY:-127.0.0.1:10}" -rfbport 5901 -forever -shared -bg >/tmp/snap-vnc.log 2>&1 &
                        echo ${'$'}! > "${'$'}PID_DIR/vnc-server.pid"
                        echo "[snap-svc] vnc-server active on 127.0.0.1:5901"
                      else
                        echo "[snap-svc] Install x11vnc or tigervnc-standalone-server first."
                        exit 1
                      fi
                      ;;
                    local-http)
                      clear_stale_pid local-http
                      python3 -m http.server 8080 --bind 127.0.0.1 --directory /root/SnapShared >/tmp/snap-http.log 2>&1 &
                      echo ${'$'}! > "${'$'}PID_DIR/local-http.pid"
                      echo "[snap-svc] local-http serving /root/SnapShared on http://127.0.0.1:8080"
                      ;;
                    code-server)
                      clear_stale_pid code-server
                      if command -v code-server >/dev/null 2>&1; then
                        code-server --bind-addr 127.0.0.1:8443 --auth none /root/SnapShared >/tmp/snap-code.log 2>&1 &
                        echo ${'$'}! > "${'$'}PID_DIR/code-server.pid"
                        echo "[snap-svc] code-server active on http://127.0.0.1:8443"
                      else
                        echo "[snap-svc] code-server not installed. Install via SnapStore."
                        exit 1
                      fi
                      ;;
                    syncthing)
                      clear_stale_pid syncthing
                      if command -v syncthing >/dev/null 2>&1; then
                        syncthing serve --no-browser --gui-address=127.0.0.1:8384 >/tmp/snap-syncthing.log 2>&1 &
                        echo ${'$'}! > "${'$'}PID_DIR/syncthing.pid"
                        echo "[snap-svc] syncthing running (PID=${'$'}!)"
                      else
                        echo "[snap-svc] syncthing not installed."
                        exit 1
                      fi
                      ;;
                    aria2-rpc)
                      clear_stale_pid aria2-rpc
                      if command -v aria2c >/dev/null 2>&1; then
                        mkdir -p /root/SnapShared/Downloads
                        aria2c --enable-rpc --rpc-listen-all=false --rpc-listen-port=6800 --dir=/root/SnapShared/Downloads --daemon=false >/tmp/snap-aria2.log 2>&1 &
                        echo ${'$'}! > "${'$'}PID_DIR/aria2-rpc.pid"
                        echo "[snap-svc] aria2-rpc listening on http://127.0.0.1:6800/jsonrpc"
                      else
                        echo "[snap-svc] Install aria2 first via SnapStore or Networking Feature Pack."
                        exit 1
                      fi
                      ;;
                    snapai-server)
                      if command -v llama-server >/dev/null 2>&1; then
                        echo "[snap-svc] Use SnapAI tab or 'snap-ai' to launch llama-server on 127.0.0.1:11434"
                      else
                        echo "[snap-svc] snapai-server binary not installed yet."
                      fi
                      ;;
                    *)
                      echo "Unknown service: ${'$'}1"
                      exit 1
                      ;;
                  esac
                }

                stop_svc() {
                  _pf="${'$'}PID_DIR/${'$'}1.pid"
                  if [ -f "${'$'}_pf" ]; then
                    PID=${'$'}(cat "${'$'}_pf" 2>/dev/null)
                    if pid_alive "${'$'}PID"; then
                      kill "${'$'}PID" 2>/dev/null || true
                      echo "[snap-svc] Stopped ${'$'}1 (PID=${'$'}PID)"
                    else
                      echo "[snap-svc] Cleared stale PID lock for ${'$'}1 (PID=${'$'}PID)"
                    fi
                    rm -f "${'$'}_pf" 2>/dev/null || true
                  else
                    echo "[snap-svc] ${'$'}1 is not running"
                  fi
                  [ "${'$'}1" = "dbus" ] && rm -f /run/dbus/system_bus_socket /var/run/dbus/system_bus_socket 2>/dev/null || true
                  [ "${'$'}1" = "pulseaudio-bridge" ] && rm -f "${'$'}PID_DIR/pulseaudio-bridge.endpoint" 2>/dev/null || true
                }

                status_one() {
                  s="${'$'}1"
                  _pf="${'$'}PID_DIR/${'$'}s.pid"
                  if [ -f "${'$'}_pf" ]; then
                    _p="${'$'}(cat "${'$'}_pf" 2>/dev/null)"
                    if pid_alive "${'$'}_p"; then
                      echo "  [RUNNING] ${'$'}s (PID=${'$'}_p)"
                      return 0
                    else
                      echo "  [CRASHED] ${'$'}s (stale PID=${'$'}_p)"
                      return 0
                    fi
                  fi
                  if [ "${'$'}s" = "dbus" ]; then
                    if [ -S /run/dbus/system_bus_socket ]; then
                      _dp="${'$'}(pgrep -f 'dbus-daemon.*(--system|snapvm-system-dbus)' 2>/dev/null | head -n1)"
                      echo "  [UNMONITORED] dbus (socket active${'$'}{_dp:+, PID=${'$'}_dp})"
                      return 0
                    elif ! svc_installed dbus; then
                      echo "  [NOT INSTALLED] dbus"
                      return 0
                    fi
                  elif [ "${'$'}s" = "pulseaudio-bridge" ]; then
                    if pulse_port_open; then
                      if [ -f "${'$'}PID_DIR/pulseaudio-bridge.endpoint" ]; then
                        echo "  [RUNNING] pulseaudio-bridge (-> ${'$'}(cat "${'$'}PID_DIR/pulseaudio-bridge.endpoint"))"
                      else
                        echo "  [UNMONITORED] pulseaudio-bridge (host TCP endpoint live)"
                      fi
                      return 0
                    elif [ -f "${'$'}PID_DIR/pulseaudio-bridge.endpoint" ]; then
                      echo "  [CRASHED] pulseaudio-bridge (endpoint unreachable)"
                      return 0
                    fi
                  fi
                  if ! svc_installed "${'$'}s"; then
                    echo "  [NOT INSTALLED] ${'$'}s (optional)"
                  else
                    echo "  [STOPPED] ${'$'}s (never started)"
                  fi
                }

                case "${'$'}CMD" in
                  start) start_svc "${'$'}SVC" ;;
                  stop) stop_svc "${'$'}SVC" ;;
                  status|list)
                    echo "Core services:"
                    for s in ${'$'}CORE_SVCS; do status_one "${'$'}s"; done
                    echo "Optional services (opt-in):"
                    for s in ${'$'}OPTIONAL_SVCS; do status_one "${'$'}s"; done
                    ;;
                  *)
                    echo "Usage: snap-svc {start|stop|status|list} <service|core>"
                    echo "Core: dbus, clipboard-sync, pulseaudio-bridge"
                    echo "Optional: ssh-server (port 2222), vnc-server, local-http, code-server, syncthing, aria2-rpc, snapai-server"
                    ;;
                esac
            """.trimIndent(),

            // PRoot-safe Firefox / Chromium wrapper (disables PRoot-deadlocking sandboxes/forkserver/EGL, tunes low-process 2D WebRender, and skips Ubuntu snap stubs)
            "firefox" to """
                #!/bin/sh
                export MOZ_SHM_NO_SEALS=1
                export MOZ_DISABLE_CONTENT_SANDBOX=1
                export MOZ_DISABLE_GPU_SANDBOX=1
                export MOZ_DISABLE_RDD_SANDBOX=1
                export MOZ_DISABLE_GMP_SANDBOX=1
                export MOZ_DISABLE_NPAPI_SANDBOX=1
                export MOZ_DISABLE_SOCKET_PROCESS_SANDBOX=1
                export MOZ_DISABLE_UTILITY_SANDBOX=1
                export MOZ_FAKE_NO_SANDBOX=1
                export MOZ_ENABLE_WAYLAND=0
                export MOZ_X11_EGL=0
                export MOZ_WEBRENDER=0
                export MOZ_ACCELERATED=0
                export MOZ_DISABLE_GPU=1
                export MOZ_CRASHREPORTER_DISABLE=1
                export MOZ_USE_XINPUT2=0
                export MOZ_GTK_TITLEBAR_DECORATION=system
                export GTK_CSD=0
                export GTK_USE_PORTAL=0
                export NO_AT_BRIDGE=1
                export GDK_DISABLE_SHM=1
                export GDK_GL=disable
                unset LIBGL_ALWAYS_SOFTWARE
                export PULSE_SERVER="${'$'}{PULSE_SERVER:-tcp:127.0.0.1:4713}"
                unset MESA_LOADER_DRIVER_OVERRIDE GALLIUM_DRIVER TU_DEBUG
                if [ -f /etc/firefox-esr/snapvm-proot.js ]; then
                  for _mozroot in "/root/.mozilla/firefox" "${'$'}{HOME:-/root}/.mozilla/firefox"; do
                    [ -d "${'$'}_mozroot" ] || continue
                    for _prof in "${'$'}_mozroot"/*; do
                      if [ -d "${'$'}_prof" ]; then
                        case "${'$'}(basename "${'$'}_prof")" in
                          "Crash Reports"|"Pending Pings") continue ;;
                        esac
                        if [ -f "${'$'}_prof/prefs.js" ] || [ -f "${'$'}_prof/times.json" ] || [ -f "${'$'}_prof/user.js" ]; then
                          sed 's/^pref(/user_pref(/g' /etc/firefox-esr/snapvm-proot.js > "${'$'}_prof/user.js" 2>/dev/null || true
                          if ! pgrep -f 'firefox-esr|firefox-bin|/usr/lib/firefox' >/dev/null 2>&1; then
                            rm -f "${'$'}_prof/.parentlock" "${'$'}_prof/lock" 2>/dev/null || true
                          fi
                        fi
                      fi
                    done
                  done
                fi
                is_snap_stub() {
                  [ ! -f "${'$'}1" ] && return 0
                  [ ! -x "${'$'}1" ] && return 0
                  _sz=${'$'}(wc -c < "${'$'}1" 2>/dev/null || echo 999999)
                  if [ "${'$'}_sz" -lt 16384 ]; then
                    if grep -qE 'requires the firefox snap|snap (install|run) firefox' "${'$'}1" 2>/dev/null; then
                      return 0
                    fi
                  fi
                  return 1
                }
                for BIN in /usr/bin/firefox-esr /usr/bin/firefox /usr/lib/firefox/firefox /usr/lib/firefox-esr/firefox-esr /usr/bin/chromium /usr/bin/chromium-browser /usr/bin/falkon /usr/bin/midori /usr/bin/epiphany-browser /usr/bin/netsurf-gtk3; do
                  if [ -x "${'$'}BIN" ] && ! is_snap_stub "${'$'}BIN"; then
                    case "${'$'}BIN" in
                      *chromium*) exec "${'$'}BIN" --no-sandbox --disable-dev-shm-usage --disable-gpu --disable-gpu-compositing "${'$'}@" ;;
                      *) exec "${'$'}BIN" "${'$'}@" ;;
                    esac
                  fi
                done
                write_installer() {
                  cat > /tmp/snap-install-browser.sh <<'SNAPBR'
                #!/bin/sh
                echo "Ubuntu /usr/bin/firefox is a Snap stub (unsupported in PRoot)."
                echo "Installing native browser package (no snap)..."
                if command -v apt-get >/dev/null 2>&1; then
                  if grep -qi ubuntu /etc/os-release 2>/dev/null; then
                    printf "Package: snapd\nPin: release a=*\nPin-Priority: -1\n\nPackage: firefox*\nPin: release o=Ubuntu*\nPin-Priority: -1\n" > /etc/apt/preferences.d/nosnap.pref
                    apt-get update && apt-get install -y software-properties-common && add-apt-repository -y ppa:mozillateam/ppa && printf "Package: firefox*\nPin: release o=LP-PPA-mozillateam\nPin-Priority: 1001\n" > /etc/apt/preferences.d/mozilla && apt-get update && apt-get install -y firefox || apt-get install -y chromium falkon netsurf-gtk3
                  else
                    apt-get update && (apt-get install -y firefox-esr || apt-get install -y chromium || apt-get install -y falkon)
                  fi
                elif command -v apk >/dev/null 2>&1; then
                  apk add firefox || apk add chromium
                elif command -v pacman >/dev/null 2>&1; then
                  pacman -Sy --noconfirm --overwrite '*' firefox
                elif command -v dnf >/dev/null 2>&1; then
                  dnf install -y firefox
                fi
                echo "Done! You can now launch Web Browser."
                SNAPBR
                  chmod +x /tmp/snap-install-browser.sh
                }
                if [ -n "${'$'}DISPLAY" ] && command -v zenity >/dev/null 2>&1; then
                  if zenity --question --title="Native Browser Required (No Snap)" --ok-label="Install Native Firefox" --cancel-label="Close" --text="Ubuntu's /usr/bin/firefox is a Snap stub (unsupported in PRoot).\nInstall native .deb Firefox (Mozilla PPA) or ESR right now?"; then
                    write_installer
                    if command -v xfce4-terminal >/dev/null 2>&1; then
                      exec xfce4-terminal --disable-server --title="Installing Native Firefox" --hold -e /tmp/snap-install-browser.sh
                    elif command -v qterminal >/dev/null 2>&1; then
                      exec qterminal -e /tmp/snap-install-browser.sh
                    elif command -v mate-terminal >/dev/null 2>&1; then
                      exec mate-terminal --title="Installing Native Firefox" -e /tmp/snap-install-browser.sh
                    elif command -v konsole >/dev/null 2>&1; then
                      exec konsole --hold -e /tmp/snap-install-browser.sh
                    fi
                  fi
                elif [ -n "${'$'}DISPLAY" ]; then
                  write_installer
                  if command -v xfce4-terminal >/dev/null 2>&1; then
                    exec xfce4-terminal --disable-server --title="Install Native Firefox (No Snap)" --hold -e /tmp/snap-install-browser.sh
                  elif command -v qterminal >/dev/null 2>&1; then
                    exec qterminal -e /tmp/snap-install-browser.sh
                  elif command -v mate-terminal >/dev/null 2>&1; then
                    exec mate-terminal --title="Install Native Firefox (No Snap)" -e /tmp/snap-install-browser.sh
                  elif command -v konsole >/dev/null 2>&1; then
                    exec konsole --hold -e /tmp/snap-install-browser.sh
                  fi
                else
                  echo "[SnapLinux] /usr/bin/firefox is a Snap stub or missing. Install native firefox-esr / Mozilla PPA .deb / chromium."
                fi
                exit 0
            """.trimIndent(),

            // Unified SnapOS Settings Control Center (always opens a visible GUI or terminal window when DISPLAY is active)
            "snapos-settings" to """
                #!/bin/sh
                open_de_settings() {
                  if command -v xfce4-settings-manager >/dev/null 2>&1; then
                    exec xfce4-settings-manager
                  elif command -v lxqt-config >/dev/null 2>&1; then
                    exec lxqt-config
                  elif command -v mate-control-center >/dev/null 2>&1; then
                    exec mate-control-center
                  elif command -v systemsettings >/dev/null 2>&1; then
                    exec systemsettings
                  elif command -v systemsettings5 >/dev/null 2>&1; then
                    exec systemsettings5
                  fi
                }
                if [ "${'$'}1" != "--cli" ] && [ -n "${'$'}DISPLAY" ]; then
                  if command -v zenity >/dev/null 2>&1; then
                    CHOICE=${'$'}(zenity --list --title="SnapOS Settings Control Center" --width=480 --height=400 \
                      --column="Action" --column="Description" \
                      "desktop" "Desktop & Display Settings" \
                      "resolution" "Change Display Resolution (xrandr)" \
                      "nightlight" "Eye-Care Night Light (sct 4500K / 3500K / Off)" \
                      "audio" "Audio & Microphone Mixer (pavucontrol)" \
                      "services" "PRoot Background Services (snap-svc status)" \
                      "clean" "One-Click System Cache Cleaner" \
                      "gpu" "GPU & Vulkan Diagnostics (snap-gpu)" \
                      "about" "About SnapVM Studio v2.0" 2>/dev/null) || CHOICE=""
                    case "${'$'}CHOICE" in
                      desktop|xfce) open_de_settings ;;
                      resolution)
                        RES=${'$'}(zenity --list --title="Select Resolution" --column="Mode" 1280x720 1600x900 1920x1080 2560x1080 2560x1440 3440x1440 3840x2160 2>/dev/null)
                        [ -n "${'$'}RES" ] && command -v xrandr >/dev/null 2>&1 && xrandr -s "${'$'}RES" 2>/dev/null || true
                        ;;
                      nightlight)
                        TEMP=${'$'}(zenity --list --title="Eye-Care Night Light" --column="Kelvin" 6500 4500 3500 2>/dev/null)
                        [ -n "${'$'}TEMP" ] && command -v sct >/dev/null 2>&1 && sct "${'$'}TEMP" 2>/dev/null || true
                        ;;
                      audio) pavucontrol >/dev/null 2>&1 & ;;
                      services) zenity --info --title="snap-svc Status" --text="${'$'}(snap-svc status)" 2>/dev/null || snap-svc status ;;
                      clean) snap-clean-cache ;;
                      gpu) zenity --info --title="SnapOS GPU Diagnostics" --text="${'$'}(snap-gpu)" 2>/dev/null || snap-gpu ;;
                      about) zenity --info --title="About SnapOS" --text="${'$'}(snapvm-about)" 2>/dev/null || snapvm-about ;;
                    esac
                    exit 0
                  else
                    open_de_settings
                    if command -v xfce4-terminal >/dev/null 2>&1; then
                      exec xfce4-terminal --disable-server --title="SnapOS Settings" --hold -e /bin/sh -c 'echo "=== SnapOS Control Center ==="; snap-svc status 2>/dev/null || true; echo ""; snap-gpu 2>/dev/null || true; echo ""; snapvm-about 2>/dev/null || true'
                    elif command -v qterminal >/dev/null 2>&1; then
                      exec qterminal -e /bin/sh -c 'echo "=== SnapOS Control Center ==="; snap-svc status 2>/dev/null || true; snap-gpu 2>/dev/null || true; exec /bin/sh'
                    elif command -v mate-terminal >/dev/null 2>&1; then
                      exec mate-terminal --title="SnapOS Settings" -e /bin/sh -c 'echo "=== SnapOS Control Center ==="; snap-svc status 2>/dev/null || true; snap-gpu 2>/dev/null || true; exec /bin/sh'
                    elif command -v konsole >/dev/null 2>&1; then
                      exec konsole --hold -e /bin/sh -c 'echo "=== SnapOS Control Center ==="; snap-svc status 2>/dev/null || true; snap-gpu 2>/dev/null || true'
                    fi
                  fi
                fi
                echo "=== SnapOS Control Center ==="
                snap-svc status 2>/dev/null || true
                snap-gpu 2>/dev/null || true
                snapvm-about 2>/dev/null || true
            """.trimIndent(),

            // PWA Desktop Web-App Builder
            "snap-webapp" to """
                #!/bin/sh
                NAME="${'$'}1"
                URL="${'$'}2"
                if [ -z "${'$'}NAME" ] || [ -z "${'$'}URL" ]; then
                  echo "Usage: snap-webapp <AppName> <https://url>"
                  exit 1
                fi
                SLUG=${'$'}(echo "${'$'}NAME" | tr '[:upper:] ' '[:lower:]_' | tr -cd 'a-z0-9_-')
                FILE="/usr/share/applications/snapwebapp-${'$'}SLUG.desktop"
                cat > "${'$'}FILE" <<EOF
                [Desktop Entry]
                Version=1.0
                Type=Application
                Name=${'$'}NAME
                Exec=/usr/local/bin/firefox --new-window "${'$'}URL"
                Icon=web-browser
                Terminal=false
                Categories=Network;WebBrowser;
                EOF
                chmod +x "${'$'}FILE"
                cp "${'$'}FILE" "/root/Desktop/snapwebapp-${'$'}SLUG.desktop" 2>/dev/null || true
                echo "[snap-webapp] Created standalone PWA launcher: ${'$'}FILE"
            """.trimIndent(),

            // One-Click System Cache Cleaner
            "snap-clean-cache" to """
                #!/bin/sh
                BEFORE=${'$'}(du -sk /var/cache /tmp /root/.cache 2>/dev/null | awk '{s+=${'$'}1} END {print s+0}')
                if command -v apt-get >/dev/null 2>&1; then apt-get clean 2>/dev/null || true; fi
                if command -v apk >/dev/null 2>&1; then rm -rf /var/cache/apk/* 2>/dev/null || true; fi
                if command -v pacman >/dev/null 2>&1; then rm -rf /var/cache/pacman/pkg/* 2>/dev/null || true; fi
                if command -v dnf >/dev/null 2>&1; then dnf clean all 2>/dev/null || true; fi
                rm -rf /root/.cache/thumbnails/* /tmp/*.tmp 2>/dev/null || true
                AFTER=${'$'}(du -sk /var/cache /tmp /root/.cache 2>/dev/null | awk '{s+=${'$'}1} END {print s+0}')
                FREED_KB=${'$'}((BEFORE - AFTER))
                [ "${'$'}FREED_KB" -lt 0 ] && FREED_KB=0
                FREED_MB=${'$'}((FREED_KB / 1024))
                MSG="SnapOS Cache Cleaner freed ${'$'}FREED_MB MB (${'$'}FREED_KB KB)."
                echo "[snap-clean-cache] ${'$'}MSG"
                if command -v zenity >/dev/null 2>&1 && [ -n "${'$'}DISPLAY" ]; then
                  zenity --info --title="SnapOS Cache Cleaner" --text="${'$'}MSG" 2>/dev/null || true
                fi
            """.trimIndent(),

            // Verified GPU Launcher (probes real guest Glibc Vulkan ICDs + /dev/kgsl-3d0 + live VirGL socket)
            "snap-gpu-run" to """
                #!/bin/sh
                _ICD=""
                for _c in /usr/share/vulkan/icd.d/freedreno_icd.aarch64.json /usr/share/vulkan/icd.d/freedreno_icd.json /etc/vulkan/icd.d/freedreno_icd.aarch64.json /etc/vulkan/icd.d/freedreno_icd.json; do
                  if [ -f "${'$'}_c" ]; then _ICD="${'$'}_c"; break; fi
                done
                if [ -n "${'$'}_ICD" ] && [ -r /dev/kgsl-3d0 ]; then
                  unset LIBGL_ALWAYS_SOFTWARE
                  export VK_ICD_FILENAMES="${'$'}_ICD"
                  export VK_DRIVER_FILES="${'$'}_ICD"
                  export MESA_LOADER_DRIVER_OVERRIDE=zink
                  export GALLIUM_DRIVER=zink
                  export TU_DEBUG=noconform
                  export MESA_VK_WSI_PRESENT_MODE=mailbox
                  export ZINK_DESCRIPTORS=lazy
                  export MESA_GL_VERSION_OVERRIDE=4.6
                  export MESA_GLES_VERSION_OVERRIDE=3.2
                elif [ -S /tmp/.virgl_test ]; then
                  unset TU_DEBUG LIBGL_ALWAYS_SOFTWARE
                  export GALLIUM_DRIVER=virpipe
                  export MESA_LOADER_DRIVER_OVERRIDE=virgl
                  export MESA_GL_VERSION_OVERRIDE=4.3
                  unset VK_ICD_FILENAMES VK_DRIVER_FILES
                  if [ -n "${'$'}_ICD" ] && [ -r /dev/kgsl-3d0 ]; then
                    export VK_ICD_FILENAMES="${'$'}_ICD"
                    export VK_DRIVER_FILES="${'$'}_ICD"
                  else
                    for _v in /usr/share/vulkan/icd.d/virtio_icd.aarch64.json /usr/share/vulkan/icd.d/virtio_icd.json /etc/vulkan/icd.d/virtio_icd.aarch64.json /etc/vulkan/icd.d/virtio_icd.json; do
                      if [ -f "${'$'}_v" ]; then
                        export VK_ICD_FILENAMES="${'$'}_v"
                        export VK_DRIVER_FILES="${'$'}_v"
                        break
                      fi
                    done
                  fi
                else
                  unset TU_DEBUG LIBGL_ALWAYS_SOFTWARE
                  export GALLIUM_DRIVER=llvmpipe
                  export MESA_LOADER_DRIVER_OVERRIDE=llvmpipe
                  unset VK_ICD_FILENAMES VK_DRIVER_FILES
                  for _l in /usr/share/vulkan/icd.d/lvp_icd.aarch64.json /usr/share/vulkan/icd.d/lvp_icd.json; do
                    if [ -f "${'$'}_l" ]; then
                      export VK_ICD_FILENAMES="${'$'}_l"
                      export VK_DRIVER_FILES="${'$'}_l"
                      break
                    fi
                  done
                fi
                mkdir -p /root/.cache/mesa_shader_cache 2>/dev/null || true
                export MESA_SHADER_CACHE_DIR=/root/.cache/mesa_shader_cache
                export MESA_SHADER_CACHE_DISABLE=0
                if [ ${'$'}# -eq 0 ]; then
                  echo "Usage: snap-gpu-run <command> [args...]"
                  exit 0
                fi
                exec "${'$'}@"
            """.trimIndent(),

            // Live concise CPU label for Conky HUD (safe on Android 8+ where /proc/stat may be SELinux-restricted)
            "snap-cpu-label" to """
                #!/bin/sh
                _CORES=${'$'}(nproc 2>/dev/null || getconf _NPROCESSORS_ONLN 2>/dev/null || echo "?")
                if [ -r /proc/stat ]; then
                  _LINE=${'$'}(head -n1 /proc/stat 2>/dev/null)
                  if [ -n "${'$'}_LINE" ]; then
                    _STATE="/tmp/.snap-cpu-stat"
                    _CUR=${'$'}(printf '%s' "${'$'}_LINE" | awk '{u=${'$'}2+${'$'}3+${'$'}4; i=${'$'}5+${'$'}6; t=u+${'$'}7+${'$'}8+${'$'}9+i; print u, t}')
                    _CU=${'$'}(printf '%s' "${'$'}_CUR" | awk '{print ${'$'}1}')
                    _CT=${'$'}(printf '%s' "${'$'}_CUR" | awk '{print ${'$'}2}')
                    if [ -f "${'$'}_STATE" ]; then
                      _PU=${'$'}(awk '{print ${'$'}1}' "${'$'}_STATE" 2>/dev/null)
                      _PT=${'$'}(awk '{print ${'$'}2}' "${'$'}_STATE" 2>/dev/null)
                      printf '%s %s\n' "${'$'}_CU" "${'$'}_CT" > "${'$'}_STATE" 2>/dev/null || true
                      _DU=${'$'}((_CU - ${'$'}{_PU:-0}))
                      _DT=${'$'}((_CT - ${'$'}{_PT:-0}))
                      if [ "${'$'}_DT" -gt 0 ] && [ "${'$'}_DU" -ge 0 ]; then
                        _PCT=${'$'}((_DU * 100 / _DT))
                        [ "${'$'}_PCT" -gt 100 ] && _PCT=100
                        echo "${'$'}_PCT% (${'$'}_CORES c)"
                        exit 0
                      fi
                    else
                      printf '%s %s\n' "${'$'}_CU" "${'$'}_CT" > "${'$'}_STATE" 2>/dev/null || true
                    fi
                  fi
                fi
                if [ -r /proc/loadavg ]; then
                  _LOAD=${'$'}(awk '{print ${'$'}1}' /proc/loadavg 2>/dev/null)
                  if [ -n "${'$'}_LOAD" ]; then
                    echo "load ${'$'}_LOAD (${'$'}_CORES c)"
                    exit 0
                  fi
                fi
                echo "${'$'}_CORES cores"
            """.trimIndent(),

            // Live concise GPU label for Conky HUD and diagnostics (requires real glxinfo Accelerated: yes when available)
            "snap-gpu-label" to """
                #!/bin/sh
                _ICD=""
                for _c in /usr/share/vulkan/icd.d/freedreno_icd.aarch64.json /usr/share/vulkan/icd.d/freedreno_icd.json /etc/vulkan/icd.d/freedreno_icd.aarch64.json /etc/vulkan/icd.d/freedreno_icd.json; do
                  if [ -f "${'$'}_c" ]; then _ICD="${'$'}_c"; break; fi
                done
                _DRI=${'$'}(ls /dev/dri/renderD* 2>/dev/null | head -n1)
                if [ -z "${'$'}{DISPLAY:-}" ] && [ -S /tmp/.X11-unix/X10 ]; then
                  export DISPLAY=":10"
                fi
                _GLX_HW=""
                _GLX_SW=""
                _GLX_REND=""
                if command -v glxinfo >/dev/null 2>&1 && [ -n "${'$'}{DISPLAY:-}" ]; then
                  _GLX_OUT=${'$'}(glxinfo -B 2>&1 || true)
                  _GLX_REND=${'$'}(printf '%s\n' "${'$'}_GLX_OUT" | sed -n 's/^[[:space:]]*OpenGL renderer string:[[:space:]]*//p' | head -n1)
                  if printf '%s' "${'$'}_GLX_OUT" | grep -qi 'Accelerated:[[:space:]]*yes' && \
                     ! printf '%s' "${'$'}_GLX_OUT" | grep -qiE 'OpenGL renderer string:.*(llvmpipe|softpipe|swrast)'; then
                    _GLX_HW="1"
                  elif printf '%s' "${'$'}_GLX_OUT" | grep -qiE 'Accelerated:[[:space:]]*no|OpenGL renderer string:.*(llvmpipe|softpipe|swrast)'; then
                    _GLX_SW="1"
                  fi
                fi
                if [ "${'$'}{LIBGL_ALWAYS_SOFTWARE:-0}" = "1" ]; then
                  if [ -r /dev/kgsl-3d0 ] && [ -z "${'$'}_ICD" ]; then
                    echo "LLVMpipe (no Turnip ICD)"
                  elif [ -e /dev/kgsl-3d0 ] && [ ! -r /dev/kgsl-3d0 ]; then
                    echo "LLVMpipe (KGSL blocked)"
                  elif [ "${'$'}{SNAPVM_GPU_BACKEND:-}" = "system_vulkan_virgl" ] && [ ! -S /tmp/.virgl_test ]; then
                    echo "LLVMpipe (no live VirGL socket)"
                  elif [ ! -e /dev/kgsl-3d0 ] && [ -z "${'$'}_DRI" ]; then
                    echo "LLVMpipe (no KGSL/DRI)"
                  else
                    echo "LLVMpipe (CPU)"
                  fi
                elif [ "${'$'}_GLX_SW" = "1" ]; then
                  if [ -n "${'$'}_GLX_REND" ]; then
                    echo "${'$'}_GLX_REND"
                  elif [ -S /tmp/.virgl_test ]; then
                    echo "LLVMpipe (VirGL fallback)"
                  else
                    echo "LLVMpipe (CPU)"
                  fi
                elif [ "${'$'}_GLX_HW" = "1" ] && [ -n "${'$'}_GLX_REND" ]; then
                  echo "${'$'}_GLX_REND"
                elif [ "${'$'}_GLX_HW" = "1" ] && [ -S /tmp/.virgl_test ]; then
                  echo "VirGL (HW)"
                elif [ "${'$'}_GLX_HW" = "1" ] && [ "${'$'}{GALLIUM_DRIVER:-}" = "freedreno" ]; then
                  echo "Freedreno (Adreno HW)"
                elif [ "${'$'}_GLX_HW" = "1" ]; then
                  echo "Turnip+Zink (HW)"
                elif [ -s /tmp/snapvm-gpu-status ]; then
                  head -n1 /tmp/snapvm-gpu-status
                elif [ -n "${'$'}_ICD" ] && [ -r /dev/kgsl-3d0 ] && [ "${'$'}{GALLIUM_DRIVER:-}" != "virpipe" ]; then
                  if [ "${'$'}{GALLIUM_DRIVER:-}" = "freedreno" ]; then
                    echo "Freedreno (Adreno HW)"
                  else
                    echo "Turnip+Zink (HW)"
                  fi
                elif [ -S /tmp/.virgl_test ] && ! command -v glxinfo >/dev/null 2>&1; then
                  echo "VirGL (socket live)"
                elif [ "${'$'}{SNAPVM_GPU_BACKEND:-}" = "system_vulkan_virgl" ]; then
                  echo "LLVMpipe (no live VirGL socket)"
                elif [ -r /dev/kgsl-3d0 ] && [ -z "${'$'}_ICD" ]; then
                  echo "LLVMpipe (no Turnip ICD)"
                elif [ -e /dev/kgsl-3d0 ] && [ ! -r /dev/kgsl-3d0 ]; then
                  echo "LLVMpipe (KGSL blocked)"
                elif [ ! -e /dev/kgsl-3d0 ] && [ -z "${'$'}_DRI" ]; then
                  echo "LLVMpipe (no KGSL/DRI)"
                else
                  echo "LLVMpipe (CPU)"
                fi
            """.trimIndent(),

            // Clean one-line host battery/thermal label for Conky HUD (avoids raw JSON or unauthorized errors)
            "snap-battery-label" to """
                #!/bin/sh
                if [ -x /usr/local/bin/snap-battery ]; then
                  _RAW=${'$'}(/usr/local/bin/snap-battery 2>/dev/null)
                  if printf '%s' "${'$'}_RAW" | grep -q '"batteryPercent"'; then
                    if command -v python3 >/dev/null 2>&1; then
                      printf '%s' "${'$'}_RAW" | python3 -c 'import json,sys; d=json.loads(sys.stdin.read()); p=d.get("batteryPercent","?"); c="+" if d.get("isCharging") else ""; t=d.get("batteryTempC",""); th=d.get("thermalStatus","Nominal"); print(f"{p}%{c}  {t}C  {th}")' 2>/dev/null && exit 0
                    fi
                    _P=${'$'}(printf '%s' "${'$'}_RAW" | sed -n 's/.*"batteryPercent":\([0-9]*\).*/\1/p')
                    _T=${'$'}(printf '%s' "${'$'}_RAW" | sed -n 's/.*"thermalStatus":"\([^"]*\)".*/\1/p')
                    [ -n "${'$'}_P" ] && { echo "${'$'}_P%  ${'$'}{_T:-Nominal}"; exit 0; }
                  fi
                fi
                echo "Host Ready"
            """.trimIndent(),

            // Live GPU / Vulkan ICD / Mesa diagnostic probe
            "snap-gpu-check" to """
                #!/bin/sh
                echo "=== SnapLinux GPU & Vulkan ICD Diagnostics ==="
                if [ -x /usr/local/bin/snap-gpu-label ]; then
                  echo "Active Mode   : ${'$'}(/usr/local/bin/snap-gpu-label)"
                fi
                if [ -r /dev/kgsl-3d0 ]; then
                  echo "KGSL Node     : /dev/kgsl-3d0 (readable)"
                elif [ -e /dev/kgsl-3d0 ]; then
                  echo "KGSL Node     : /dev/kgsl-3d0 (SELinux restricted)"
                else
                  echo "KGSL Node     : ABSENT (no /dev/kgsl-3d0 exposed)"
                fi
                _DRI_NODES=${'$'}(ls /dev/dri/renderD* 2>/dev/null | tr '\n' ' ' | sed 's/ *$//')
                if [ -n "${'$'}_DRI_NODES" ]; then
                  echo "DRM Render    : ${'$'}_DRI_NODES (guest visible)"
                else
                  echo "DRM Render    : ABSENT (dri=none in guest)"
                  if [ -n "${'$'}{SNAPVM_HOST_DRI_NODES:-}" ] && [ "${'$'}{SNAPVM_HOST_DRI_NODES}" != "none" ]; then
                    echo "Host DRM Note : host reports ${'$'}{SNAPVM_HOST_DRI_NODES} (not exposed inside guest PRoot)"
                  fi
                fi
                [ -S /tmp/.virgl_test ] && echo "VirGL Socket  : /tmp/.virgl_test (LIVE)" || echo "VirGL Socket  : ABSENT (not wired to a live VirGL server)"
                if [ "${'$'}{SNAPVM_GPU_BACKEND:-}" = "system_vulkan_virgl" ] && [ ! -S /tmp/.virgl_test ]; then
                  echo "DIAGNOSTIC    : GPU_BACKEND=system_vulkan_virgl requested, but /tmp/.virgl_test is NOT live — HW accel inactive"
                fi
                echo "VK_ICD_FILES  : ${'$'}{VK_ICD_FILENAMES:-unset}"
                echo "VK_DRIVER     : ${'$'}{VK_DRIVER_FILES:-unset}"
                echo "GALLIUM       : ${'$'}{GALLIUM_DRIVER:-unset}"
                echo "MESA_OVERRIDE : ${'$'}{MESA_LOADER_DRIVER_OVERRIDE:-unset}"
                echo "LIBGL_SW      : ${'$'}{LIBGL_ALWAYS_SOFTWARE:-0}"
                echo "Installed ICDs:"
                ls -1 /usr/share/vulkan/icd.d/*.json /etc/vulkan/icd.d/*.json 2>/dev/null || echo "  (none found)"
                if [ -r /dev/kgsl-3d0 ]; then
                  if ls /usr/share/vulkan/icd.d/freedreno_icd*.json >/dev/null 2>&1; then
                    case "${'$'}{VK_ICD_FILENAMES:-}" in
                      *virtio_icd*) echo "NOTE          : KGSL readable + freedreno_icd.json installed — prefer freedreno_icd.json over virtio_icd.json" ;;
                    esac
                  else
                    echo "TIP: Install Turnip ICD -> apt: mesa-vulkan-drivers | apk: mesa-vulkan-freedreno | pacman: vulkan-freedreno | dnf: mesa-vulkan-drivers"
                  fi
                fi
                if command -v vulkaninfo >/dev/null 2>&1; then
                  vulkaninfo --summary 2>&1 | head -n 24 || true
                fi
                if command -v glxinfo >/dev/null 2>&1; then
                  _SNAP_GLX_DIAG=${'$'}(glxinfo -B 2>&1 || true)
                  if [ -S /tmp/.virgl_test ] && printf '%s' "${'$'}_SNAP_GLX_DIAG" | grep -qiE 'BadMatch|X_GetImage|Major opcode[^0-9]*73'; then
                    echo "WARN          : transient X_GetImage BadMatch ignored while VirGL socket is live"
                    printf '%s\n' "${'$'}_SNAP_GLX_DIAG" | grep -E "Accelerated:|OpenGL vendor|OpenGL renderer|OpenGL version" || true
                  else
                    printf '%s\n' "${'$'}_SNAP_GLX_DIAG" | grep -E "Accelerated:|OpenGL vendor|OpenGL renderer|OpenGL version|Error:|couldn't find" || true
                  fi
                fi
                if [ -s /tmp/snapvm-virgl-server.log ]; then
                  echo "--- VirGL Server Log Tail ---"
                  _STALE_1282=${'$'}(grep -ciE 'vrend_renderer_fill_caps.*stale GL error' /tmp/snapvm-virgl-server.log 2>/dev/null || echo 0)
                  grep -viE 'vrend_renderer_fill_caps.*stale GL error' /tmp/snapvm-virgl-server.log 2>/dev/null | tail -n 12 || true
                  if [ "${'$'}{_STALE_1282:-0}" -gt 0 ]; then
                    echo "WARN (non-fatal): suppressed ${'$'}_STALE_1282 repeated vrend_renderer_fill_caps stale GL error: 1282 line(s)"
                  fi
                  if grep -qiE 'VTEST_CLIENT_DISCONNECTED|resource_create_front|EGL_BAD_ACCESS' /tmp/snapvm-virgl-server.log 2>/dev/null; then
                    echo "DIAGNOSTIC    : VirGL server reported client disconnect or EGL error — fell back to llvmpipe"
                  fi
                fi
            """.trimIndent(),

            // GameMode & Performance Launcher (delegates GPU ICD discovery to snap-gpu-run)
            "snap-gamemode" to """
                #!/bin/sh
                export BOX64_DYNAREC=1
                export BOX86_DYNAREC=1
                export MANGOHUD=1
                export vblank_mode="${'$'}{vblank_mode:-0}"
                export MESA_VK_WSI_PRESENT_MODE="${'$'}{MESA_VK_WSI_PRESENT_MODE:-immediate}"
                if [ ${'$'}# -eq 0 ]; then
                  echo "Usage: snap-gamemode <command> [args...]"
                  exit 0
                fi
                if command -v mangohud >/dev/null 2>&1; then
                  exec /usr/local/bin/snap-gpu-run mangohud "${'$'}@"
                else
                  exec /usr/local/bin/snap-gpu-run "${'$'}@"
                fi
            """.trimIndent(),

            // SnapAPI Bridges (JSON-escaped so quotes/backslashes/newlines never corrupt payloads)
            "snap-notify" to """
                #!/bin/sh
                TITLE="${'$'}{1:-SnapOS}"
                BODY="${'$'}{2:-Task complete}"
                API_BASE="$apiBaseExpr"
                API_TOK="$apiTokenExpr"
                if command -v curl >/dev/null 2>&1; then
                  if command -v python3 >/dev/null 2>&1; then
                    PAYLOAD=${'$'}(python3 -c 'import json,sys; print(json.dumps({"title":sys.argv[1],"body":sys.argv[2]}))' "${'$'}TITLE" "${'$'}BODY" 2>/dev/null)
                  else
                    _T=${'$'}(printf '%s' "${'$'}TITLE" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr '\n' ' ')
                    _B=${'$'}(printf '%s' "${'$'}BODY" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr '\n' ' ')
                    PAYLOAD="{\"title\":\"${'$'}_T\",\"body\":\"${'$'}_B\"}"
                  fi
                  if [ -n "${'$'}API_TOK" ]; then
                    curl -sS --max-time 2 -X POST -H "Authorization: Bearer ${'$'}API_TOK" -H "Content-Type: application/json" \
                      -d "${'$'}PAYLOAD" "${'$'}API_BASE/v1/notify" >/dev/null 2>&1 || true
                  else
                    curl -sS --max-time 2 -X POST -H "Content-Type: application/json" \
                      -d "${'$'}PAYLOAD" "${'$'}API_BASE/v1/notify" >/dev/null 2>&1 || true
                  fi
                fi
                echo "[snap-notify] ${'$'}TITLE: ${'$'}BODY"
            """.trimIndent(),

            "snap-clip" to """
                #!/bin/sh
                ACTION="${'$'}{1:-get}"
                API_BASE="$apiBaseExpr"
                API_TOK="$apiTokenExpr"
                if [ "${'$'}ACTION" = "set" ]; then
                  shift
                  TEXT="${'$'}*"
                  if command -v python3 >/dev/null 2>&1; then
                    PAYLOAD=${'$'}(python3 -c 'import json,sys; print(json.dumps({"text":sys.argv[1]}))' "${'$'}TEXT" 2>/dev/null)
                  else
                    _T=${'$'}(printf '%s' "${'$'}TEXT" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr '\n' ' ')
                    PAYLOAD="{\"text\":\"${'$'}_T\"}"
                  fi
                  if [ -n "${'$'}API_TOK" ]; then
                    curl -sS --max-time 2 -X POST -H "Authorization: Bearer ${'$'}API_TOK" -H "Content-Type: application/json" \
                      -d "${'$'}PAYLOAD" "${'$'}API_BASE/v1/clip" >/dev/null 2>&1 || true
                  else
                    curl -sS --max-time 2 -X POST -H "Content-Type: application/json" \
                      -d "${'$'}PAYLOAD" "${'$'}API_BASE/v1/clip" >/dev/null 2>&1 || true
                  fi
                else
                  if [ -n "${'$'}API_TOK" ]; then
                    curl -sS --max-time 2 -H "Authorization: Bearer ${'$'}API_TOK" "${'$'}API_BASE/v1/clip" 2>/dev/null || true
                  else
                    curl -sS --max-time 2 "${'$'}API_BASE/v1/clip" 2>/dev/null || true
                  fi
                fi
            """.trimIndent(),

            "snap-thermals" to """
                #!/bin/sh
                API_BASE="$apiBaseExpr"
                API_TOK="$apiTokenExpr"
                if [ -n "${'$'}API_TOK" ]; then
                  curl -sS --max-time 2 -H "Authorization: Bearer ${'$'}API_TOK" -H "X-SnapAPI-Token: ${'$'}API_TOK" "${'$'}API_BASE/v1/telemetry" 2>/dev/null || echo '{"status":"bridge_offline"}'
                else
                  curl -sS --max-time 2 "${'$'}API_BASE/v1/telemetry" 2>/dev/null || echo '{"status":"bridge_offline"}'
                fi
                echo ""
            """.trimIndent(),

            "snap-tts" to """
                #!/bin/sh
                TEXT="${'$'}*"
                API_BASE="$apiBaseExpr"
                API_TOK="$apiTokenExpr"
                if [ -z "${'$'}TEXT" ]; then echo "Usage: snap-tts <text>"; exit 1; fi
                if command -v python3 >/dev/null 2>&1; then
                  PAYLOAD=${'$'}(python3 -c 'import json,sys; print(json.dumps({"text":sys.argv[1]}))' "${'$'}TEXT" 2>/dev/null)
                else
                  _T=${'$'}(printf '%s' "${'$'}TEXT" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr '\n' ' ')
                  PAYLOAD="{\"text\":\"${'$'}_T\"}"
                fi
                if [ -n "${'$'}API_TOK" ]; then
                  curl -sS --max-time 2 -X POST -H "Authorization: Bearer ${'$'}API_TOK" -H "Content-Type: application/json" \
                    -d "${'$'}PAYLOAD" "${'$'}API_BASE/v1/tts" >/dev/null 2>&1 || true
                else
                  curl -sS --max-time 2 -X POST -H "Content-Type: application/json" \
                    -d "${'$'}PAYLOAD" "${'$'}API_BASE/v1/tts" >/dev/null 2>&1 || true
                fi
                echo "[snap-tts] Spoken: ${'$'}TEXT"
            """.trimIndent(),

            "snap-xdg-open" to """
                #!/bin/sh
                TARGET="${'$'}1"
                if [ -z "${'$'}TARGET" ]; then
                  echo "Usage: snap-xdg-open <url|path>"
                  exit 1
                fi
                case "${'$'}TARGET" in
                  http://*|https://*)
                    if [ "${'$'}{SNAP_OPEN_URLS_IN_ANDROID:-0}" = "1" ]; then
                      exec snap-open-android "${'$'}TARGET"
                    else
                      exec /usr/local/bin/firefox "${'$'}TARGET"
                    fi
                    ;;
                  file://*)
                    CLEAN="${'$'}{TARGET#file://}"
                    if [ -d "${'$'}CLEAN" ]; then
                      exec /usr/local/bin/snap-files "${'$'}CLEAN"
                    elif [ -f "${'$'}CLEAN" ]; then
                      case "${'$'}CLEAN" in
                        *.mp4|*.MP4|*.mkv|*.MKV|*.webm|*.WEBM|*.mov|*.MOV|*.avi|*.AVI|*.m4v|*.M4V|*.flv|*.FLV|*.ogv|*.OGV|*.m3u8|*.M3U8)
                          exec /usr/local/bin/snap-video "${'$'}CLEAN"
                          ;;
                        *)
                          exec /usr/local/bin/snap-editor "${'$'}CLEAN"
                          ;;
                      esac
                    fi
                    exec snap-open-android "${'$'}TARGET"
                    ;;
                  *)
                    if [ -d "${'$'}TARGET" ]; then
                      exec /usr/local/bin/snap-files "${'$'}TARGET"
                    elif [ -f "${'$'}TARGET" ]; then
                      case "${'$'}TARGET" in
                        *.mp4|*.MP4|*.mkv|*.MKV|*.webm|*.WEBM|*.mov|*.MOV|*.avi|*.AVI|*.m4v|*.M4V|*.flv|*.FLV|*.ogv|*.OGV|*.m3u8|*.M3U8)
                          exec /usr/local/bin/snap-video "${'$'}TARGET"
                          ;;
                        *.txt|*.md|*.log|*.sh|*.py|*.js|*.json|*.xml|*.yaml|*.yml|*.ini|*.conf|*.cfg)
                          exec /usr/local/bin/snap-editor "${'$'}TARGET"
                          ;;
                      esac
                    fi
                    exec snap-open-android "${'$'}TARGET"
                    ;;
                esac
            """.trimIndent(),

            "snap-logs" to """
                #!/bin/sh
                echo "=== SnapLinux Logs (/tmp) ==="
                ls -lh /tmp/*.log 2>/dev/null || echo "No daemon logs yet."
            """.trimIndent(),

            "snap-snapshot" to """
                #!/bin/sh
                echo "Use SnapLinux Container Card -> Snapshot / Restore for zstd Time Machine snapshots."
                ls -lh /root/SnapShared/Snapshots 2>/dev/null || true
            """.trimIndent(),

            "snap-share" to """
                #!/bin/sh
                echo "Shared Android folder: /root/SnapShared"
                echo "Wine drive_c mount  : /mnt/WineDrives"
                ls -la /root/SnapShared 2>/dev/null || true
            """.trimIndent(),

            "snap-export" to """
                #!/bin/sh
                echo "Export .snapbox archives from the SnapSync tab in SnapVM Studio."
            """.trimIndent(),

            "snap-linux" to """
                #!/bin/sh
                echo "=== SnapLinux Container Info ==="
                uname -a
                if [ -f /etc/os-release ]; then cat /etc/os-release | head -n 6; fi
                echo "Machine ID: ${'$'}(cat /etc/machine-id 2>/dev/null || echo unset)"
                echo "SHM Mount : ${'$'}(df -h /dev/shm 2>/dev/null | tail -n1)"
            """.trimIndent(),

            "snap-vm" to """
                #!/bin/sh
                echo "SnapVM QEMU Bridge: manage VMs and ISOs from the QEMU tab in SnapVM Studio."
            """.trimIndent(),

            "snap-cron" to """
                #!/bin/sh
                CRON_FILE="/root/.config/snapos/cron.jobs"
                mkdir -p /root/.config/snapos
                if [ "${'$'}1" = "add" ] && [ -n "${'$'}2" ]; then
                  shift
                  echo "${'$'}*" >> "${'$'}CRON_FILE"
                  echo "[snap-cron] Added job: ${'$'}*"
                else
                  echo "=== SnapOS Scheduled Jobs (${'$'}CRON_FILE) ==="
                  cat "${'$'}CRON_FILE" 2>/dev/null || echo "(none)"
                fi
            """.trimIndent(),

            // Post-boot automated self-check writing /tmp/snap-boot-health.json
            "snap-boot-check" to """
                #!/bin/sh
                PULSE_OK=false
                if command -v nc >/dev/null 2>&1 && nc -z -w 1 127.0.0.1 4713 >/dev/null 2>&1; then
                  PULSE_OK=true
                elif command -v python3 >/dev/null 2>&1 && python3 -c 'import socket; s=socket.socket(); s.settimeout(0.5); s.connect(("127.0.0.1",4713)); s.close()' 2>/dev/null; then
                  PULSE_OK=true
                elif command -v pactl >/dev/null 2>&1 && pactl info >/dev/null 2>&1; then
                  PULSE_OK=true
                fi
                SHARED_OK=false
                if [ -w /root/SnapShared ]; then SHARED_OK=true; fi
                WINE_BRIDGE_OK=false
                if [ -d /mnt/WinePrefixes ]; then WINE_BRIDGE_OK=true; fi
                XCLIP_OK=false
                if command -v xclip >/dev/null 2>&1 || command -v xsel >/dev/null 2>&1; then XCLIP_OK=true; fi
                GPU_RENDERER="unknown"
                if command -v glxinfo >/dev/null 2>&1; then
                  GPU_RENDERER=${'$'}(glxinfo -B 2>/dev/null | grep -i "OpenGL renderer" | head -n1 | cut -d: -f2- | tr -d '"' | xargs)
                fi
                [ -z "${'$'}GPU_RENDERER" ] && GPU_RENDERER="${'$'}{GALLIUM_DRIVER:-llvmpipe}"
                cat > /tmp/snap-boot-health.json <<EOF
                {"pulseAudioOk":${'$'}PULSE_OK,"sharedStorageWritable":${'$'}SHARED_OK,"winePrefixesMounted":${'$'}WINE_BRIDGE_OK,"clipboardToolsOk":${'$'}XCLIP_OK,"gpuRenderer":"${'$'}GPU_RENDERER","checkedAtEpoch":${'$'}(date +%s)}
                EOF
                cat /tmp/snap-boot-health.json
            """.trimIndent(),

            // Virtual PDF Printer to Android ~/SnapShared/Prints/
            "snap-print-pdf" to """
                #!/bin/sh
                SRC="${'$'}1"
                OUT_DIR="/root/SnapShared/Prints"
                mkdir -p "${'$'}OUT_DIR"
                if [ -z "${'$'}SRC" ] || [ ! -f "${'$'}SRC" ]; then
                  echo "Usage: snap-print-pdf <file.txt|file.md|file.html|file.pdf>"
                  exit 1
                fi
                BASE=${'$'}(basename "${'$'}SRC")
                OUT="${'$'}OUT_DIR/${'$'}BASE-${'$'}(date +%Y%m%d-%H%M%S).pdf"
                case "${'$'}SRC" in
                  *.pdf|*.PDF) cp "${'$'}SRC" "${'$'}OUT" ;;
                  *)
                    if command -v libreoffice >/dev/null 2>&1; then
                      libreoffice --headless --convert-to pdf --outdir "${'$'}OUT_DIR" "${'$'}SRC" >/dev/null 2>&1 && OUT="${'$'}OUT_DIR/${'$'}{BASE%.*}.pdf"
                    elif command -v python3 >/dev/null 2>&1; then
                      python3 -c 'import sys; txt=open(sys.argv[1],errors="replace").read().replace("(","[").replace(")","]"); body=f"%PDF-1.4\n1 0 obj<< /Type /Catalog /Pages 2 0 R >>endobj\n2 0 obj<< /Type /Pages /Kids [3 0 R] /Count 1 >>endobj\n3 0 obj<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R >>endobj\n4 0 obj<< /Length {len(txt)+32} >>stream\nBT /F1 10 Tf 36 750 Td ({txt[:1800]}) Tj ET\nendstream endobj\ntrailer<< /Root 1 0 R >>\n%%EOF"; open(sys.argv[2],"w").write(body)' "${'$'}SRC" "${'$'}OUT"
                    else
                      cp "${'$'}SRC" "${'$'}OUT"
                    fi
                    ;;
                esac
                snap-notify "SnapOS PDF Print" "Saved ${'$'}OUT"
                echo "[snap-print-pdf] Saved: ${'$'}OUT"
            """.trimIndent(),

            // X11 Desktop Clip / GIF Recorder to ~/SnapShared/Captures/
            "snap-gif-record" to """
                #!/bin/sh
                SECS="${'$'}{1:-6}"
                OUT_DIR="/root/SnapShared/Captures"
                mkdir -p "${'$'}OUT_DIR"
                OUT="${'$'}OUT_DIR/snap_capture_${'$'}(date +%Y%m%d_%H%M%S).gif"
                if ! command -v ffmpeg >/dev/null 2>&1; then
                  echo "[snap-gif-record] Install Creator & Media Feature Pack (ffmpeg) first."
                  exit 1
                fi
                RES=${'$'}(xrandr 2>/dev/null | awk '/\*/{print ${'$'}1; exit}')
                RES=${'$'}{RES:-1280x720}
                ffmpeg -y -t "${'$'}SECS" -video_size "${'$'}RES" -framerate 15 -f x11grab -i "${'$'}{DISPLAY:-127.0.0.1:10}" -vf "fps=12,scale=800:-1:flags=lanczos" "${'$'}OUT" >/tmp/snap-gif.log 2>&1
                snap-notify "SnapCapture GIF Ready" "Saved ${'$'}OUT"
                echo "[snap-gif-record] Saved: ${'$'}OUT"
            """.trimIndent(),

            // Crash-proof File Manager launcher (ensures /root/SnapShared exists & falls back gracefully across all DEs)
            "snap-files" to """
                #!/bin/sh
                mkdir -p /root/SnapShared 2>/dev/null || true
                TARGET="${'$'}{1:-/root/SnapShared}"
                [ ! -d "${'$'}TARGET" ] && TARGET="/root"
                for FM in thunar pcmanfm-qt caja dolphin pcmanfm nautilus nemo; do
                  if command -v "${'$'}FM" >/dev/null 2>&1; then
                    exec "${'$'}FM" "${'$'}TARGET"
                  fi
                done
                if command -v xfce4-terminal >/dev/null 2>&1; then
                  exec xfce4-terminal --disable-server --working-directory="${'$'}TARGET" --title="SnapFiles"
                elif command -v qterminal >/dev/null 2>&1; then
                  exec qterminal -w "${'$'}TARGET"
                elif command -v mate-terminal >/dev/null 2>&1; then
                  exec mate-terminal --working-directory="${'$'}TARGET" --title="SnapFiles"
                elif command -v lxterminal >/dev/null 2>&1; then
                  exec lxterminal --working-directory="${'$'}TARGET" --title="SnapFiles"
                elif command -v konsole >/dev/null 2>&1; then
                  exec konsole --workdir "${'$'}TARGET"
                fi
            """.trimIndent(),

            // Crash-proof Terminal launcher (--disable-server prevents 25s GApplication D-Bus timeout in PRoot)
            "snap-shell" to """
                #!/bin/sh
                if command -v xfce4-terminal >/dev/null 2>&1; then
                  exec xfce4-terminal --disable-server --title="SnapShell" "${'$'}@"
                elif command -v qterminal >/dev/null 2>&1; then
                  exec qterminal "${'$'}@"
                elif command -v mate-terminal >/dev/null 2>&1; then
                  exec mate-terminal "${'$'}@"
                elif command -v lxterminal >/dev/null 2>&1; then
                  exec lxterminal "${'$'}@"
                elif command -v konsole >/dev/null 2>&1; then
                  exec konsole "${'$'}@"
                elif command -v xterm >/dev/null 2>&1; then
                  exec xterm -T "SnapShell" "${'$'}@"
                fi
            """.trimIndent(),

            // Crash-proof Text Editor launcher (standalone flags prevent 25s GApplication D-Bus timeout in PRoot)
            "snap-editor" to """
                #!/bin/sh
                for ED in mousepad geany leafpad featherpad pluma kwrite kate gedit; do
                  if command -v "${'$'}ED" >/dev/null 2>&1; then
                    if [ "${'$'}ED" = "mousepad" ] && mousepad --help 2>&1 | grep -q -- '--disable-server'; then
                      exec mousepad --disable-server "${'$'}@"
                    fi
                    exec "${'$'}ED" "${'$'}@"
                  fi
                done
                ED_CLI="vi"
                command -v nano >/dev/null 2>&1 && ED_CLI="nano"
                if command -v xfce4-terminal >/dev/null 2>&1; then
                  exec xfce4-terminal --disable-server --title="SnapOS Editor" -e "${'$'}ED_CLI" "${'$'}@"
                elif command -v qterminal >/dev/null 2>&1; then
                  exec qterminal -e "${'$'}ED_CLI" "${'$'}@"
                elif command -v mate-terminal >/dev/null 2>&1; then
                  exec mate-terminal --title="SnapOS Editor" -e "${'$'}ED_CLI" "${'$'}@"
                elif command -v konsole >/dev/null 2>&1; then
                  exec konsole -e "${'$'}ED_CLI" "${'$'}@"
                fi
            """.trimIndent(),

            // Interactive SnapStore Terminal Hub (stays open instead of flashing and closing in 50ms)
            "snap-store-gui" to """
                #!/bin/sh
                if command -v xfce4-terminal >/dev/null 2>&1; then
                  exec xfce4-terminal --disable-server --title="SnapStore Hub" -e "/bin/sh -c 'snap-store; echo \"\"; echo \"Examples: snap-store search firefox | snap-store install htop\"; exec /bin/sh'"
                elif command -v qterminal >/dev/null 2>&1; then
                  exec qterminal -e /bin/sh -c 'snap-store; echo ""; exec /bin/sh'
                elif command -v mate-terminal >/dev/null 2>&1; then
                  exec mate-terminal --title="SnapStore Hub" -e "/bin/sh -c 'snap-store; echo \"\"; exec /bin/sh'"
                elif command -v lxterminal >/dev/null 2>&1; then
                  exec lxterminal --title="SnapStore Hub" -e "/bin/sh -c 'snap-store; echo \"\"; exec /bin/sh'"
                elif command -v konsole >/dev/null 2>&1; then
                  exec konsole -e /bin/sh -c 'snap-store; echo ""; exec /bin/sh'
                elif command -v xterm >/dev/null 2>&1; then
                  exec xterm -T "SnapStore Hub" -e /bin/sh -c 'snap-store; echo ""; exec /bin/sh'
                else
                  exec /usr/local/bin/snap-store "${'$'}@"
                fi
            """.trimIndent(),

            // Interactive SnapAI Terminal Hub (stays open instead of closing immediately)
            "snap-ai-gui" to """
                #!/bin/sh
                if command -v xfce4-terminal >/dev/null 2>&1; then
                  exec xfce4-terminal --disable-server --title="SnapAI Local" -e "/bin/sh -c 'snap-ai; echo \"\"; exec /bin/sh'"
                elif command -v qterminal >/dev/null 2>&1; then
                  exec qterminal -e /bin/sh -c 'snap-ai; echo ""; exec /bin/sh'
                elif command -v mate-terminal >/dev/null 2>&1; then
                  exec mate-terminal --title="SnapAI Local" -e "/bin/sh -c 'snap-ai; echo \"\"; exec /bin/sh'"
                elif command -v lxterminal >/dev/null 2>&1; then
                  exec lxterminal --title="SnapAI Local" -e "/bin/sh -c 'snap-ai; echo \"\"; exec /bin/sh'"
                elif command -v konsole >/dev/null 2>&1; then
                  exec konsole -e /bin/sh -c 'snap-ai; echo ""; exec /bin/sh'
                elif command -v xterm >/dev/null 2>&1; then
                  exec xterm -T "SnapAI Local" -e /bin/sh -c 'snap-ai; echo ""; exec /bin/sh'
                else
                  exec /usr/local/bin/snap-ai "${'$'}@"
                fi
            """.trimIndent(),

            // Override Debian/Ubuntu alternatives so XFCE mime-helper never hits /usr/bin/x-www-browser snap stub
            "x-www-browser" to """
                #!/bin/sh
                exec /usr/local/bin/firefox "${'$'}@"
            """.trimIndent(),

            "www-browser" to """
                #!/bin/sh
                exec /usr/local/bin/firefox "${'$'}@"
            """.trimIndent(),

            "sensible-browser" to """
                #!/bin/sh
                exec /usr/local/bin/firefox "${'$'}@"
            """.trimIndent(),

            // PRoot-safe Chromium wrapper (skips Ubuntu Snap stub and forces --no-sandbox --disable-dev-shm-usage --disable-gpu-sandbox)
            "chromium" to """
                #!/bin/sh
                export ELECTRON_DISABLE_SANDBOX=1
                export PULSE_SERVER="${'$'}{PULSE_SERVER:-tcp:127.0.0.1:4713}"
                for BIN in /usr/bin/chromium /usr/lib/chromium/chromium /usr/bin/chromium-browser; do
                  if [ -x "${'$'}BIN" ]; then
                    _sz=${'$'}(wc -c < "${'$'}BIN" 2>/dev/null || echo 999999)
                    if [ "${'$'}_sz" -lt 16384 ] && grep -qE 'requires the chromium snap|snap (install|run) chromium' "${'$'}BIN" 2>/dev/null; then
                      continue
                    fi
                    exec "${'$'}BIN" --no-sandbox --disable-dev-shm-usage --disable-gpu-sandbox --autoplay-policy=no-user-gesture-required "${'$'}@"
                  fi
                done
                exec /usr/local/bin/firefox "${'$'}@"
            """.trimIndent(),

            "chromium-browser" to """
                #!/bin/sh
                exec /usr/local/bin/chromium "${'$'}@"
            """.trimIndent(),

            // Dedicated SnapOS Video Player (MPV local playback + Android Hardware MediaCodec / WebView Offload — Play-safe, zero yt-dlp)
            "snap-video" to """
                #!/bin/sh
                export PULSE_SERVER="${'$'}{PULSE_SERVER:-tcp:127.0.0.1:4713}"
                export GDK_DISABLE_SHM=1
                TARGET="${'$'}{1:-}"
                run_codec_installer() {
                  if [ -x /usr/local/bin/snap-install-video-codecs.sh ]; then
                    if [ -n "${'$'}DISPLAY" ] && command -v xfce4-terminal >/dev/null 2>&1; then
                      xfce4-terminal --disable-server --title="Installing FFmpeg + MPV Video Codecs" -e "/bin/sh -c '/usr/local/bin/snap-install-video-codecs.sh; echo \"\"; echo \"Done! Press Enter to close.\"; read _k'"
                    else
                      /usr/local/bin/snap-install-video-codecs.sh
                    fi
                  fi
                }
                offload_to_android() {
                  _src="${'$'}1"
                  if [ -x /usr/local/bin/snap-open-media ]; then
                    exec /usr/local/bin/snap-open-media "${'$'}_src"
                  fi
                  exec /usr/local/bin/snap-open-android "${'$'}_src"
                }
                play_local_or_offload() {
                  _src="${'$'}1"
                  case "${'$'}_src" in
                    http://*|https://*)
                      offload_to_android "${'$'}_src"
                      ;;
                  esac
                  if command -v mpv >/dev/null 2>&1; then
                    exec mpv --vo=x11 --hwdec=no --ao=pulse --profile=fast --vd-lavc-threads=4 --vd-lavc-fast --framedrop=vo --cache=yes --demuxer-max-bytes=32M --osc=yes --force-window=immediate "${'$'}_src"
                  fi
                  offload_to_android "${'$'}_src"
                }
                if [ -n "${'$'}TARGET" ]; then
                  play_local_or_offload "${'$'}TARGET"
                fi
                if [ -n "${'$'}DISPLAY" ] && command -v zenity >/dev/null 2>&1; then
                  CHOICE=${'$'}(zenity --list --title="SnapOS Video Player" --width=460 --height=290 \
                    --text="Play local videos or web/YouTube streams smoothly at 60fps:" \
                    --column="Action" --column="Details" \
                    "android" "Watch YouTube / Web URL in Hardware Player (60fps)" \
                    "file_hw" "Open Local Video in Android MediaCodec (60fps)" \
                    "file" "Open Local Video File in Linux MPV" \
                    "codecs" "Install / Repair FFmpeg + MPV Local Codecs" 2>/dev/null)
                  case "${'$'}CHOICE" in
                    android)
                      URL=${'$'}(zenity --entry --title="Hardware 60fps Web Video Player" --width=460 --text="Paste YouTube or web video URL:" 2>/dev/null)
                      [ -n "${'$'}URL" ] && offload_to_android "${'$'}URL"
                      ;;
                    file_hw)
                      FILE=${'$'}(zenity --file-selection --title="Select Video File" --filename="/root/SnapShared/" --file-filter="Video files | *.mp4 *.mkv *.webm *.mov *.avi *.m4v *.ts" 2>/dev/null)
                      [ -n "${'$'}FILE" ] && offload_to_android "${'$'}FILE"
                      ;;
                    file)
                      FILE=${'$'}(zenity --file-selection --title="Select Video File" --filename="/root/SnapShared/" --file-filter="Video files | *.mp4 *.mkv *.webm *.mov *.avi *.m4v *.flv *.ogv" 2>/dev/null)
                      [ -n "${'$'}FILE" ] && play_local_or_offload "${'$'}FILE"
                      ;;
                    codecs)
                      run_codec_installer
                      ;;
                  esac
                  exit 0
                fi
                echo "Usage: snap-video <https-url | local-video-file>"
                exit 0
            """.trimIndent(),

            // PRoot-safe Electron & VS Code wrappers (prevent sandbox/shm/GPU process deadlocks under Android 16)
            "electron" to """
                #!/bin/sh
                export ELECTRON_DISABLE_SANDBOX=1
                for BIN in /usr/bin/electron /usr/lib/electron/electron; do
                  if [ -x "${'$'}BIN" ]; then
                    exec "${'$'}BIN" --no-sandbox --disable-dev-shm-usage --disable-gpu-sandbox "${'$'}@"
                  fi
                done
                echo "[SnapLinux] Electron binary not installed in container." >&2
                exit 1
            """.trimIndent(),

            "code" to """
                #!/bin/sh
                export ELECTRON_DISABLE_SANDBOX=1
                for BIN in /usr/bin/code /usr/share/code/bin/code /usr/share/code/code; do
                  if [ -x "${'$'}BIN" ]; then
                    exec "${'$'}BIN" --no-sandbox --disable-dev-shm-usage --disable-gpu-sandbox --user-data-dir=/root/.config/Code "${'$'}@"
                  fi
                done
                exec /usr/local/bin/snap-editor "${'$'}@"
            """.trimIndent(),

            "xdg-open" to """
                #!/bin/sh
                exec /usr/local/bin/snap-xdg-open "${'$'}@"
            """.trimIndent(),

            // PRoot-safe Snap stub guard (prevents hanging on snapd.socket)
            "snap" to """
                #!/bin/sh
                echo "[SnapLinux] Snap packages (snapd) are unsupported inside rootless PRoot." >&2
                echo "Use 'snap-store' or your distro's native package manager (apt/apk/pacman/dnf) instead." >&2
                exit 1
            """.trimIndent(),

            // PRoot-safe systemctl shim delegating supported units to snap-svc instead of failing on systemd PID 1
            "systemctl" to """
                #!/bin/sh
                CMD="${'$'}{1:-status}"
                UNIT="${'$'}{2:-}"
                case "${'$'}CMD" in
                  status|start|stop|restart)
                    if [ -n "${'$'}UNIT" ]; then
                      exec /usr/local/bin/snap-svc "${'$'}CMD" "${'$'}{UNIT%.service}"
                    fi
                    exec /usr/local/bin/snap-svc status
                    ;;
                  is-active|is-enabled)
                    echo "inactive"
                    exit 3
                    ;;
                  list-units)
                    exec /usr/local/bin/snap-svc status
                    ;;
                  poweroff|reboot|halt|suspend|hibernate)
                    exec /usr/local/bin/snap-session-logout --logout
                    ;;
                  daemon-reload)
                    echo "[SnapLinux] PRoot container mode: no systemd PID 1 daemon-reload needed."
                    exit 0
                    ;;
                  *)
                    echo "[SnapLinux] systemctl '${'$'}CMD' is unavailable in PRoot container mode (no systemd PID 1)." >&2
                    exit 0
                    ;;
                esac
            """.trimIndent(),

            // PRoot-safe loginctl shim (avoids org.freedesktop.login1 D-Bus hangs/errors)
            "loginctl" to """
                #!/bin/sh
                case "${'$'}{1:-}" in
                  terminate-session|terminate-user|poweroff|reboot)
                    exec /usr/local/bin/snap-session-logout --logout
                    ;;
                  lock-session|lock-sessions)
                    exec /usr/local/bin/xflock4
                    ;;
                  list-sessions)
                    echo "SESSION  UID USER SEAT  TTY"
                    echo "      1    0 root seat0 -"
                    exit 0
                    ;;
                  *)
                    exit 0
                    ;;
                esac
            """.trimIndent(),

            // PRoot-safe pkexec & gksudo (already fake root -0 inside PRoot; avoids polkit agent failures)
            "pkexec" to """
                #!/bin/sh
                while [ "${'$'}#" -gt 0 ]; do
                  case "${'$'}1" in
                    --user) shift 2 2>/dev/null || shift ;;
                    --keep-cwd|--disable-internal-agent) shift ;;
                    --) shift; break ;;
                    -*) shift ;;
                    *) break ;;
                  esac
                done
                if [ "${'$'}#" -eq 0 ]; then exec /bin/sh; fi
                exec "${'$'}@"
            """.trimIndent(),

            "gksudo" to """
                #!/bin/sh
                while [ "${'$'}#" -gt 0 ]; do
                  case "${'$'}1" in
                    -u|--user|-m|--message|-D|--description) shift 2 2>/dev/null || shift ;;
                    --) shift; break ;;
                    -*) shift ;;
                    *) break ;;
                  esac
                done
                if [ "${'$'}#" -eq 0 ]; then exec /bin/sh; fi
                exec "${'$'}@"
            """.trimIndent(),

            // PRoot-safe screen lock wrappers (no hung screensaver / D-Bus lock daemon)
            "xflock4" to """
                #!/bin/sh
                /usr/local/bin/snap-notify "SnapOS" "Screen lock is managed by your Android device lock screen." >/dev/null 2>&1 || true
                exit 0
            """.trimIndent(),

            "xdg-screensaver" to """
                #!/bin/sh
                if [ "${'$'}{1:-}" = "lock" ]; then
                  exec /usr/local/bin/xflock4
                fi
                exit 0
            """.trimIndent(),

            // Universal PRoot-safe logout wrapper across XFCE, LXQt, MATE, KDE, i3, Openbox, Fluxbox, Weston
            "snap-session-logout" to """
                #!/bin/sh
                FORCE=0
                for _arg in "${'$'}@"; do
                  case "${'$'}_arg" in
                    --fast|--logout|--halt|--reboot|--poweroff|--force) FORCE=1 ;;
                  esac
                done
                if [ "${'$'}FORCE" -eq 0 ] && [ -n "${'$'}DISPLAY" ] && command -v zenity >/dev/null 2>&1; then
                  zenity --question --title="Log Out of SnapOS" --ok-label="Log Out" --cancel-label="Cancel" --text="End the current Linux desktop session?" || exit 0
                fi
                if command -v i3-msg >/dev/null 2>&1; then i3-msg exit >/dev/null 2>&1 || true; fi
                if command -v openbox >/dev/null 2>&1; then openbox --exit >/dev/null 2>&1 || true; fi
                for _p in xfce4-panel xfdesktop xfsettingsd xfwm4 lxqt-session lxqt-panel pcmanfm-qt mate-session mate-panel caja marco plasma_session ksmserver plasmashell kwin_x11 i3 openbox fluxbox weston wayfire; do
                  pkill -TERM -x "${'$'}_p" 2>/dev/null || true
                done
                exit 0
            """.trimIndent(),

            // PRoot-safe logout wrapper for foreground-attached XFCE sessions (no org.xfce.SessionManager daemon)
            "xfce4-session-logout" to """
                #!/bin/sh
                if [ -x /usr/local/bin/snap-session-logout ]; then
                  exec /usr/local/bin/snap-session-logout "${'$'}@"
                fi
                for _p in xfce4-panel xfdesktop xfsettingsd xfwm4 openbox; do
                  pkill -TERM -x "${'$'}_p" 2>/dev/null || true
                done
                exit 0
            """.trimIndent(),

            // PRoot-safe logout wrapper for LXQt sessions
            "lxqt-leave" to """
                #!/bin/sh
                case "${'$'}*" in
                  *--lockscreen*) exec /usr/local/bin/xflock4 ;;
                  *) exec /usr/local/bin/snap-session-logout --logout ;;
                esac
            """.trimIndent(),

            // PRoot-safe logout wrapper for MATE sessions
            "mate-session-save" to """
                #!/bin/sh
                exec /usr/local/bin/snap-session-logout "${'$'}@"
            """.trimIndent()
        )

        scripts.forEach { (name, body) ->
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "usr/local/bin/$name", body + "\n", executable = true)
        }

        // Write a safe `/usr/local/bin/exo-open` fallback ONLY when `/usr/bin/exo-open` is absent so
        // clicking XFCE's built-in `Home` desktop folder icon always launches Thunar/FileManager.
        val systemExoOpen = RootfsSafeIo.resolveInsideRootfs(distroRoot, "usr/bin/exo-open")
        if (!systemExoOpen.exists()) {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "usr/local/bin/exo-open",
                """
                #!/bin/sh
                if [ "${'$'}1" = "--launch" ]; then
                  KIND="${'$'}2"
                  shift 2 2>/dev/null || true
                  case "${'$'}KIND" in
                    FileManager*) exec /usr/local/bin/snap-files "${'$'}@" ;;
                    WebBrowser*) exec /usr/local/bin/firefox "${'$'}@" ;;
                    TerminalEmulator*) exec /usr/local/bin/snap-shell "${'$'}@" ;;
                  esac
                fi
                for ARG in "${'$'}@"; do
                  case "${'$'}ARG" in
                    http://*|https://*) exec /usr/local/bin/firefox "${'$'}ARG" ;;
                    /*|file://*)
                      CLEAN="${'$'}{ARG#file://}"
                      exec /usr/local/bin/snap-files "${'$'}CLEAN"
                      ;;
                  esac
                done
                exec /usr/local/bin/snap-files /root
                """.trimIndent() + "\n",
                executable = true
            )
        }

        // Write SnapOS Settings + Mousepad + Steam `.desktop` files so pinned launchers always resolve
        val extraEntries = listOf(
            Triple("snapos-settings.desktop", "Settings", "/usr/local/bin/snapos-settings") to "preferences-system",
            Triple("mousepad.desktop", "Text Editor (Mousepad)", "/usr/local/bin/snap-editor") to "accessories-text-editor",
            Triple("steam-snapos.desktop", "Steam (SnapOS Gaming)", "/usr/local/bin/snap-steam") to "steam"
        )
        extraEntries.forEach { (triple, icon) ->
            val (fileName, name, exec) = triple
            val body = """
                [Desktop Entry]
                Version=1.0
                Type=Application
                Name=$name
                Exec=$exec
                Path=/root
                Icon=$icon
                Terminal=false
                Categories=System;Utility;Game;
                X-SnapVM-Trusted=true
            """.trimIndent() + "\n"
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "usr/share/applications/$fileName", body, executable = true)
        }
        // Ensure XFCE helper defaults point to our PRoot-safe /usr/local/bin/firefox wrapper even before first session boot
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "root/.config/xfce4/helpers.rc",
            "[Default]\nWebBrowser=custom-WebBrowser\n"
        )
        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "root/.local/share/xfce4/helpers/custom-WebBrowser.desktop",
            """
            [Desktop Entry]
            Version=1.0
            Icon=web-browser
            Type=X-XFCE-Helper
            Name=SnapOS Web Browser
            StartupNotify=false
            X-XFCE-Binaries=firefox;
            X-XFCE-Category=WebBrowser
            X-XFCE-Commands=/usr/local/bin/firefox
            X-XFCE-CommandsWithParameter=/usr/local/bin/firefox "%s"
            """.trimIndent() + "\n",
            executable = true
        )
        // Pre-trusted Desktop shortcuts (pointing directly to crash-proof `/usr/local/bin/` wrappers)
        listOf(
            "WebBrowser.desktop" to ("Web Browser" to ("/usr/local/bin/firefox" to "web-browser")),
            "SnapShell.desktop" to ("SnapShell" to ("/usr/local/bin/snap-shell" to "snapshell")),
            "SnapStore.desktop" to ("SnapStore" to ("/usr/local/bin/snap-store-gui" to "snapstore")),
            "Steam.desktop" to ("Steam" to ("/usr/local/bin/snap-steam" to "steam")),
            "SnapOS-Settings.desktop" to ("Settings" to ("/usr/local/bin/snapos-settings" to "preferences-system"))
        ).forEach { (fileName, spec) ->
            val (title, execIcon) = spec
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "root/Desktop/$fileName",
                """
                [Desktop Entry]
                Version=1.0
                Type=Application
                Name=$title
                Exec=${execIcon.first}
                Path=/root
                Icon=${execIcon.second}
                Terminal=false
                X-SnapVM-Trusted=true
                """.trimIndent() + "\n",
                executable = true
            )
        }
        installProotSafeFirefoxPerformanceProfile(distroRoot)
        disableIdleProotBackgroundDaemons(distroRoot)
    }

    /**
     * Android 16 32-process Phantom Process Killer defense: disables idle background D-Bus hogs
     * (`tumblerd` / `Thumbnailer1`, screen lockers, Tracker, Baloo, PackageKit notifiers) inside
     * PRoot so user apps never hit Android's child-process ceiling.
     */
    fun disableIdleProotBackgroundDaemons(distroRoot: File) {
        val maskedAutostarts = listOf(
            "xfce4-screensaver.desktop",
            "light-locker.desktop",
            "xscreensaver.desktop",
            "mate-screensaver.desktop",
            "tracker-miner-fs-3.desktop",
            "tracker-miner-rss-3.desktop",
            "baloo_file.desktop",
            "org.freedesktop.PackageKit.desktop",
            "update-notifier.desktop",
            "xfce4-power-manager.desktop"
        )
        val hiddenDesktopEntry = """
            [Desktop Entry]
            Type=Application
            Name=Disabled in SnapLinux PRoot
            Exec=/bin/true
            Hidden=true
            NoDisplay=true
            X-GNOME-Autostart-enabled=false
            X-XFCE-Autostart-Override=true
        """.trimIndent() + "\n"
        maskedAutostarts.forEach { fileName ->
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/.config/autostart/$fileName", hiddenDesktopEntry)
        }
        // Mask D-Bus Thumbnailer1 (`tumblerd`) & PackageKit activation inside user D-Bus service dir
        val maskedServices = listOf(
            "org.freedesktop.thumbnails.Thumbnailer1.service" to "org.freedesktop.thumbnails.Thumbnailer1",
            "org.freedesktop.thumbnails.Cache1.service" to "org.freedesktop.thumbnails.Cache1",
            "org.freedesktop.thumbnails.Manager1.service" to "org.freedesktop.thumbnails.Manager1",
            "org.freedesktop.PackageKit.service" to "org.freedesktop.PackageKit"
        )
        maskedServices.forEach { (svcFile, dbusName) ->
            val body = "[D-BUS Service]\nName=$dbusName\nExec=/bin/true\n"
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/.local/share/dbus-1/services/$svcFile", body)
        }
    }

    /**
     * Installs system-wide PRoot-safe Firefox / Firefox ESR preferences and Enterprise Policies so
     * Firefox never deadlocks on Linux ForkServer/seccomp/EGL-Zink probes and stays fast & responsive
     * under Android PRoot (pure 2D Software WebRender, low process count, RAM cache, 30 FPS paint cap).
     */
    fun installProotSafeFirefoxPerformanceProfile(distroRoot: File) {
        val prefsJs = """
            // SnapVM Studio — PRoot-safe Firefox Performance, Video Playback, Titlebar & Anti-Freeze Profile
            pref("security.sandbox.content.level", 0);
            pref("security.sandbox.gpu.level", 0);
            pref("security.sandbox.rdd.level", 0);
            pref("security.sandbox.socket.process.level", 0);
            pref("security.sandbox.utility.level", 0);
            pref("dom.ipc.forkserver.enable", false);
            pref("dom.ipc.processPrelaunch.enabled", false);
            pref("fission.autostart", false);
            pref("dom.ipc.processCount", 1);
            pref("dom.ipc.processCount.webIsolated", 1);
            pref("layers.gpu-process.enabled", false);
            pref("media.rdd-process.enabled", false);
            pref("media.utility-process.enabled", false);
            pref("media.allow-audio-non-utility", true);
            pref("media.rdd-ffmpeg.enabled", false);
            pref("media.rdd-vpx.enabled", false);
            pref("media.rdd-opus.enabled", false);
            pref("media.rdd-vorbis.enabled", false);
            pref("media.rdd-wav.enabled", false);
            pref("media.rdd-theora.enabled", false);
            pref("media.utility-ffmpeg.enabled", false);
            pref("media.utility-ffvpx.enabled", false);
            pref("media.utility-opus.enabled", false);
            pref("media.utility-vorbis.enabled", false);
            pref("media.utility-wav.enabled", false);
            pref("media.ffmpeg.enabled", true);
            pref("media.ffvpx.enabled", true);
            pref("media.mediasource.enabled", true);
            pref("media.mediasource.mp4.enabled", true);
            pref("media.mediasource.webm.enabled", true);
            pref("media.mediasource.vp9.enabled", false);
            pref("media.av1.enabled", false);
            pref("media.mp4.enabled", true);
            pref("media.webm.enabled", true);
            pref("media.suspend-bkgnd-video.enabled", true);
            pref("media.suspend-bkgnd-video.delay-ms", 3000);
            pref("media.cubeb.sandbox", false);
            pref("media.cubeb.backend", "pulse");
            pref("media.autoplay.default", 0);
            pref("media.gmp-gmpopenh264.enabled", true);
            pref("media.gmp-gmpopenh264.autoupdate", false);
            pref("media.eme.enabled", false);
            pref("network.process.enabled", false);
            pref("gfx.webrender.software", true);
            pref("gfx.webrender.software.opengl", false);
            pref("gfx.webrender.all", false);
            pref("gfx.webrender.compositor", false);
            pref("gfx.x11-egl.force-disabled", true);
            pref("gfx.canvas.accelerated", false);
            pref("layers.acceleration.disabled", true);
            pref("widget.dmabuf.force-enabled", false);
            pref("widget.dmabuf.webgl.enabled", false);
            pref("media.ffmpeg.vaapi.enabled", false);
            pref("media.hardware-video-decoding.enabled", false);
            pref("webgl.disabled", true);
            pref("accessibility.force_disabled", 1);
            pref("browser.tabs.inTitlebar", 0);
            pref("browser.tabs.remote.warmup.enabled", false);
            pref("toolkit.cosmeticAnimations.enabled", false);
            pref("general.smoothScroll", false);
            pref("layout.frame_rate", 30);
            pref("network.dns.disableIPv6", true);
            pref("network.http.http3.enabled", false);
            pref("browser.cache.disk.enable", false);
            pref("browser.cache.memory.enable", true);
            pref("browser.cache.memory.capacity", 65536);
            pref("image.mem.decode_bytes_at_a_time", 65536);
            pref("browser.sessionstore.interval", 60000);
            pref("browser.startup.homepage_override.mstone", "ignore");
            pref("datareporting.policy.firstRunURL", "");
            // Real browser protections that work cleanly inside PRoot (where Android blocks nested seccomp sandbox)
            pref("browser.safebrowsing.malware.enabled", true);
            pref("browser.safebrowsing.phishing.enabled", true);
            pref("privacy.trackingprotection.enabled", true);
            pref("network.cookie.cookieBehavior", 5);
        """.trimIndent() + "\n"

        // Use Status="user" so existing profiles already created before this update immediately apply
        // anti-freeze PRoot settings, fast H.264/MP4 YouTube decoding (no slow CPU AV1/VP9), and Safe Browsing!
        val policiesJson = """
            {
              "policies": {
                "DisableTelemetry": true,
                "DisableFirefoxStudies": true,
                "DisablePocket": true,
                "DontCheckDefaultBrowser": true,
                "OverrideFirstRunPage": "",
                "HardwareAcceleration": false,
                "Preferences": {
                  "security.sandbox.content.level": { "Value": 0, "Status": "user" },
                  "security.sandbox.gpu.level": { "Value": 0, "Status": "user" },
                  "security.sandbox.rdd.level": { "Value": 0, "Status": "user" },
                  "security.sandbox.socket.process.level": { "Value": 0, "Status": "user" },
                  "security.sandbox.utility.level": { "Value": 0, "Status": "user" },
                  "dom.ipc.forkserver.enable": { "Value": false, "Status": "user" },
                  "dom.ipc.processPrelaunch.enabled": { "Value": false, "Status": "user" },
                  "fission.autostart": { "Value": false, "Status": "user" },
                  "dom.ipc.processCount": { "Value": 1, "Status": "user" },
                  "dom.ipc.processCount.webIsolated": { "Value": 1, "Status": "user" },
                  "layers.gpu-process.enabled": { "Value": false, "Status": "user" },
                  "media.rdd-process.enabled": { "Value": false, "Status": "user" },
                  "media.utility-process.enabled": { "Value": false, "Status": "user" },
                  "media.allow-audio-non-utility": { "Value": true, "Status": "user" },
                  "media.rdd-ffmpeg.enabled": { "Value": false, "Status": "user" },
                  "media.rdd-vpx.enabled": { "Value": false, "Status": "user" },
                  "media.rdd-opus.enabled": { "Value": false, "Status": "user" },
                  "media.rdd-vorbis.enabled": { "Value": false, "Status": "user" },
                  "media.rdd-wav.enabled": { "Value": false, "Status": "user" },
                  "media.rdd-theora.enabled": { "Value": false, "Status": "user" },
                  "media.utility-ffmpeg.enabled": { "Value": false, "Status": "user" },
                  "media.utility-ffvpx.enabled": { "Value": false, "Status": "user" },
                  "media.utility-opus.enabled": { "Value": false, "Status": "user" },
                  "media.utility-vorbis.enabled": { "Value": false, "Status": "user" },
                  "media.utility-wav.enabled": { "Value": false, "Status": "user" },
                  "media.ffmpeg.enabled": { "Value": true, "Status": "user" },
                  "media.ffvpx.enabled": { "Value": true, "Status": "user" },
                  "media.mediasource.enabled": { "Value": true, "Status": "user" },
                  "media.mediasource.mp4.enabled": { "Value": true, "Status": "user" },
                  "media.mediasource.webm.enabled": { "Value": true, "Status": "user" },
                  "media.mediasource.vp9.enabled": { "Value": false, "Status": "user" },
                  "media.av1.enabled": { "Value": false, "Status": "user" },
                  "media.mp4.enabled": { "Value": true, "Status": "user" },
                  "media.webm.enabled": { "Value": true, "Status": "user" },
                  "media.suspend-bkgnd-video.enabled": { "Value": true, "Status": "user" },
                  "media.suspend-bkgnd-video.delay-ms": { "Value": 3000, "Status": "user" },
                  "media.cubeb.sandbox": { "Value": false, "Status": "user" },
                  "media.cubeb.backend": { "Value": "pulse", "Status": "user" },
                  "media.autoplay.default": { "Value": 0, "Status": "user" },
                  "media.gmp-gmpopenh264.enabled": { "Value": true, "Status": "user" },
                  "media.gmp-gmpopenh264.autoupdate": { "Value": false, "Status": "user" },
                  "media.eme.enabled": { "Value": false, "Status": "user" },
                  "network.process.enabled": { "Value": false, "Status": "user" },
                  "gfx.webrender.software": { "Value": true, "Status": "user" },
                  "gfx.webrender.software.opengl": { "Value": false, "Status": "user" },
                  "gfx.webrender.all": { "Value": false, "Status": "user" },
                  "gfx.webrender.compositor": { "Value": false, "Status": "user" },
                  "gfx.x11-egl.force-disabled": { "Value": true, "Status": "user" },
                  "gfx.canvas.accelerated": { "Value": false, "Status": "user" },
                  "layers.acceleration.disabled": { "Value": true, "Status": "user" },
                  "widget.dmabuf.force-enabled": { "Value": false, "Status": "user" },
                  "widget.dmabuf.webgl.enabled": { "Value": false, "Status": "user" },
                  "media.ffmpeg.vaapi.enabled": { "Value": false, "Status": "user" },
                  "media.hardware-video-decoding.enabled": { "Value": false, "Status": "user" },
                  "webgl.disabled": { "Value": true, "Status": "user" },
                  "accessibility.force_disabled": { "Value": 1, "Status": "user" },
                  "browser.tabs.inTitlebar": { "Value": 0, "Status": "user" },
                  "browser.tabs.remote.warmup.enabled": { "Value": false, "Status": "user" },
                  "toolkit.cosmeticAnimations.enabled": { "Value": false, "Status": "user" },
                  "general.smoothScroll": { "Value": false, "Status": "user" },
                  "layout.frame_rate": { "Value": 30, "Status": "user" },
                  "network.dns.disableIPv6": { "Value": true, "Status": "user" },
                  "network.http.http3.enabled": { "Value": false, "Status": "user" },
                  "browser.cache.disk.enable": { "Value": false, "Status": "user" },
                  "browser.cache.memory.enable": { "Value": true, "Status": "user" },
                  "browser.cache.memory.capacity": { "Value": 65536, "Status": "user" },
                  "image.mem.decode_bytes_at_a_time": { "Value": 65536, "Status": "user" },
                  "browser.safebrowsing.malware.enabled": { "Value": true, "Status": "user" },
                  "browser.safebrowsing.phishing.enabled": { "Value": true, "Status": "user" },
                  "privacy.trackingprotection.enabled": { "Value": true, "Status": "user" },
                  "network.cookie.cookieBehavior": { "Value": 5, "Status": "user" }
                }
              }
            }
        """.trimIndent() + "\n"

        // Write to BOTH /etc/firefox-esr + /etc/firefox AND Debian/Ubuntu/Arch /usr/lib/firefox*/
        // preference & distribution policy directories so Firefox ESR 128/140 always loads them.
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/firefox-esr/snapvm-proot.js", prefsJs)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/firefox-esr/firefox-esr.js", prefsJs)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/firefox/syspref.js", prefsJs)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "usr/lib/firefox-esr/defaults/pref/snapvm-proot.js", prefsJs)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "usr/lib/firefox-esr/browser/defaults/preferences/snapvm-proot.js", prefsJs)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "usr/lib/firefox/defaults/pref/snapvm-proot.js", prefsJs)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/firefox/policies/policies.json", policiesJson)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/firefox-esr/policies/policies.json", policiesJson)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "usr/lib/firefox-esr/distribution/policies.json", policiesJson)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "usr/lib/firefox/distribution/policies.json", policiesJson)

        // PRoot-optimized MPV video player configuration (X11 local playback + fast H.264/VP9 + PulseAudio; no yt-dlp)
        val mpvConf = """
            # SnapVM Studio — PRoot-safe MPV Video Player Defaults (Local Media)
            vo=x11
            hwdec=no
            ao=pulse
            profile=fast
            vd-lavc-threads=4
            vd-lavc-fast=yes
            framedrop=vo
            cache=yes
            demuxer-max-bytes=32M
            osc=yes
            force-window=immediate
        """.trimIndent() + "\n"
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/mpv/mpv.conf", mpvConf)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/.config/mpv/mpv.conf", mpvConf)
    }
}
