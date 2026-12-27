package com.ruralerides.snapvm.engine

import androidx.compose.ui.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * Section 13 + XoDos-style Desktop Branding Suite:
 * Unified SnapOS Cross-World Theme Generator & Rural Erides Branding Engine.
 *
 * Injects complete, production-ready Linux desktop styling into any SnapLinux PRoot rootfs:
 * - `/usr/share/themes/SnapOS-Obsidian-Rural/` (GTK3/GTK4 CSS + Xfwm4 `themerc` & XPM window buttons)
 * - `/usr/share/icons/SnapOS-Icons/` (`index.theme` inheriting `Papirus-Dark,Adwaita,hicolor` + custom vector SVGs)
 * - `/usr/share/backgrounds/snapos/snapos-obsidian-rural.png` (real generated PNG wallpaper)
 * - `/root/.config/xfce4/xfconf/xfce-perchannel-xml/` (`xsettings.xml`, `xfwm4.xml`, `xfce4-desktop.xml`, `xfce4-panel.xml`)
 * - `/root/Desktop/RuralErides.desktop` (`chmod +x`, `Icon=rural-erides`)
 * - `/usr/local/bin/` executable super-commands (`snap-doctor`, `snap-gpu`, `snap-battery`, `snap-wine`,
 *   `snap-store`, `snap-open-android`, `rural`, `help`, `snapvm-about`)
 */
object SnapOsThemeAndBrandingEngine {

    const val LINUX_THEME_NAME = "SnapOS-Obsidian-Rural"
    const val LINUX_ICON_THEME_NAME = "SnapOS-Icons"
    const val LINUX_CURSOR_THEME_NAME = "SnapOS-Cursor"
    const val LINUX_WALLPAPER_GUEST_PATH = "/usr/share/backgrounds/snapos/snapos-obsidian-rural.png"

    enum class SnapOsThemeId(
        val id: String,
        val displayName: String,
        val subtitle: String,
        val bgHex: String,
        val surfaceHex: String,
        val borderHex: String,
        val primaryAccentHex: String,
        val secondaryAccentHex: String,
        val textHex: String,
        val gtkThemeName: String,
        val isDark: Boolean
    ) {
        CYBER_OBSIDIAN(
            id = "cyber_obsidian",
            displayName = "Cyber Obsidian",
            subtitle = "Razor-sharp #0B0F14 dark studio with #0EA5E9 blue & #10B981 emerald hairlines",
            bgHex = "#0B0F14",
            surfaceHex = "#121821",
            borderHex = "#1E293B",
            primaryAccentHex = "#0EA5E9",
            secondaryAccentHex = "#10B981",
            textHex = "#F1F5F9",
            gtkThemeName = LINUX_THEME_NAME,
            isDark = true
        ),
        WINDOWS_11_MICA(
            id = "win11_mica",
            displayName = "Windows 11 Mica",
            subtitle = "Authentic Microsoft #202020 Mica dark backdrop with #60CDFF Fluent accent",
            bgHex = "#202020",
            surfaceHex = "#2C2C2C",
            borderHex = "#3D3D3D",
            primaryAccentHex = "#60CDFF",
            secondaryAccentHex = "#0067C0",
            textHex = "#F3F3F3",
            gtkThemeName = LINUX_THEME_NAME,
            isDark = true
        ),
        WINDOWS_10_FLUENT(
            id = "win10_fluent",
            displayName = "Windows 10 Fluent",
            subtitle = "Authentic Microsoft #1F1F1F dark shell with #0078D7 accent blue",
            bgHex = "#1F1F1F",
            surfaceHex = "#2B2B2B",
            borderHex = "#3F3F3F",
            primaryAccentHex = "#0078D7",
            secondaryAccentHex = "#429CE3",
            textHex = "#FFFFFF",
            gtkThemeName = LINUX_THEME_NAME,
            isDark = true
        ),
        WINDOWS_81_METRO(
            id = "win81_metro",
            displayName = "Windows 8.1 Metro",
            subtitle = "Authentic flat Microsoft Metro geometry with #0078D7 tile blue",
            bgHex = "#FFFFFF",
            surfaceHex = "#F3F3F3",
            borderHex = "#C8C8C8",
            primaryAccentHex = "#0078D7",
            secondaryAccentHex = "#C75050",
            textHex = "#111111",
            gtkThemeName = LINUX_THEME_NAME,
            isDark = false
        ),
        WINDOWS_7_AERO(
            id = "win7_aero",
            displayName = "Windows 7 Aero",
            subtitle = "Authentic Harmony sky-blue #1B568A Aero Glass with #AED8FA glow",
            bgHex = "#1B568A",
            surfaceHex = "#265C94",
            borderHex = "#8CC2F0",
            primaryAccentHex = "#3399FF",
            secondaryAccentHex = "#AED8FA",
            textHex = "#F4F8FC",
            gtkThemeName = LINUX_THEME_NAME,
            isDark = true
        ),
        WINDOWS_XP_LUNA(
            id = "winxp_luna",
            displayName = "Windows XP Luna",
            subtitle = "Authentic #ECE9D8 cream surface, #0054E3 royal blue titlebar & #3C8F3C green",
            bgHex = "#ECE9D8",
            surfaceHex = "#FFFFFF",
            borderHex = "#0054E3",
            primaryAccentHex = "#0054E3",
            secondaryAccentHex = "#3C8F3C",
            textHex = "#000000",
            gtkThemeName = LINUX_THEME_NAME,
            isDark = false
        ),
        WINDOWS_95_CLASSIC(
            id = "win95_classic",
            displayName = "Windows 95 Classic",
            subtitle = "Authentic #008080 teal desktop, #C0C0C0 bevel gray & #000080 navy header",
            bgHex = "#C0C0C0",
            surfaceHex = "#D4D0C8",
            borderHex = "#808080",
            primaryAccentHex = "#000080",
            secondaryAccentHex = "#008080",
            textHex = "#000000",
            gtkThemeName = LINUX_THEME_NAME,
            isDark = false
        ),
        RURAL_BLUE_GREEN(
            id = "rural_blue_green",
            displayName = "Rural Blue-Green",
            subtitle = "Signature Rural Erides deep pine & teal-cyan palette",
            bgHex = "#081414",
            surfaceHex = "#0E2020",
            borderHex = "#1B3B38",
            primaryAccentHex = "#0EA5E9",
            secondaryAccentHex = "#10B981",
            textHex = "#ECFDF5",
            gtkThemeName = LINUX_THEME_NAME,
            isDark = true
        ),
        CLASSIC_95_98(
            id = "classic_95_98",
            displayName = "Classic 95–98",
            subtitle = "Authentic workstation #C0C0C0 silver chrome & #008080 teal",
            bgHex = "#C0C0C0",
            surfaceHex = "#D4D0C8",
            borderHex = "#808080",
            primaryAccentHex = "#000080",
            secondaryAccentHex = "#1084D0",
            textHex = "#000000",
            gtkThemeName = LINUX_THEME_NAME,
            isDark = false
        );

        fun bgColor(): Color = parseHexColor(bgHex)
        fun surfaceColor(): Color = parseHexColor(surfaceHex)
        fun borderColor(): Color = parseHexColor(borderHex)
        fun primaryAccentColor(): Color = parseHexColor(primaryAccentHex)
        fun secondaryAccentColor(): Color = parseHexColor(secondaryAccentHex)
        fun textColor(): Color = parseHexColor(textHex)
    }

    private fun parseHexColor(hex: String): Color {
        val clean = hex.removePrefix("#")
        val value = clean.toLongOrNull(16) ?: 0x0B0F14L
        return Color(0xFF000000L or value)
    }

    /**
     * Backward-compatible entry point delegating to the full Section 4 desktop theme suite.
     */
    fun writeLinuxDesktopThemeConfigs(distroRoot: File, theme: SnapOsThemeId) {
        injectSnapLinuxDesktopThemeSuite(distroRoot = distroRoot, theme = theme)
    }

    /**
     * Injects the full custom SnapOS Linux GUI Desktop Suite into a PRoot rootfs:
     * 1. `/usr/share/themes/SnapOS-Obsidian-Rural/` (GTK3, GTK4, Xfwm4 `themerc` & XPM window buttons)
     * 2. `/usr/share/icons/SnapOS-Icons/` (`index.theme` + custom vector SVGs for all core apps/places)
     * 3. `/usr/share/backgrounds/snapos/snapos-obsidian-rural.png` (real valid PNG wallpaper)
     * 4. `/root/.config/xfce4/xfconf/xfce-perchannel-xml/` (`xsettings.xml`, `xfwm4.xml`, `xfce4-desktop.xml`, `xfce4-panel.xml`)
     * 5. `/root/.config/gtk-3.0/settings.ini`, `gtk-4.0/settings.ini`, `qt5ct/qt5ct.conf`
     * 6. `/root/Desktop/RuralErides.desktop` (`chmod +x`) & pinned panel `.desktop` launchers
     * 7. `/usr/local/bin/` executable super-commands (`snap-doctor`, `snap-gpu`, `snap-battery`, `snap-wine`,
     *    `snap-store`, `snap-open-android`, `rural`, `help`, `snapvm-about`)
     */
    fun injectSnapLinuxDesktopThemeSuite(
        distroRoot: File,
        theme: SnapOsThemeId = SnapOsThemeId.CYBER_OBSIDIAN,
        dpi: Int = 120,
        apiPort: Int = SnapApiBridgeServer.DEFAULT_PORT,
        apiToken: String = "",
        desktopLayout: SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout =
            SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
        screenWidth: Int = 1280,
        screenHeight: Int = 720,
        isAdrenoGpu: Boolean = false,
        enableMangoHud: Boolean = false,
        use24HourClock: Boolean = false,
        onWarn: (String) -> Unit = {}
    ) {
        val clampedDpi = dpi.coerceIn(96, 240)
        val home = RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.").apply { mkdirs() }

        fun safeStep(stepLabel: String, block: () -> Unit) {
            runCatching(block).onFailure { err ->
                onWarn("[SnapLinux WARN] Non-critical theme step '$stepLabel' skipped: ${RootfsSafeIo.formatIoErrorSummary(err)}")
            }
        }

        // 1. Custom GTK3 / GTK4 / Xfwm4 Theme: /usr/share/themes/SnapOS-Obsidian-Rural/
        safeStep("gtk_xfwm4_theme") { writeObsidianRuralThemeFiles(distroRoot, theme) }

        // 2. Custom SVG Icon Pack & Dark Obsidian X11 Cursor Theme
        safeStep("icon_pack") { writeSnapOsIconPack(distroRoot, theme) }
        safeStep("cursor_theme") { writeSnapOsCursorTheme(distroRoot, home, clampedDpi, onWarn) }

        // 3. Real Generated PNG Wallpaper: /usr/share/backgrounds/snapos/snapos-obsidian-rural.png
        safeStep("wallpaper") {
            val wallpaperFile = RootfsSafeIo.resolveInsideRootfs(
                distroRoot,
                "usr/share/backgrounds/snapos/snapos-obsidian-rural.png"
            )
            if (!wallpaperFile.isFile || wallpaperFile.length() < 1024L) {
                RootfsSafeIo.safeWriteRootfsBytes(
                    rootfsDir = distroRoot,
                    relativePath = "usr/share/backgrounds/snapos/snapos-obsidian-rural.png",
                    bytes = generateObsidianRuralWallpaperPng(width = 640, height = 360)
                )
            }
        }

        // 4. GTK3, GTK4 & Qt5ct user settings
        safeStep("gtk_qt_settings") {
            val cursorPx = if (clampedDpi >= 144) 32 else 24
            val gtkIni = buildString {
                appendLine("[Settings]")
                appendLine("gtk-theme-name=$LINUX_THEME_NAME")
                appendLine("gtk-icon-theme-name=$LINUX_ICON_THEME_NAME")
                appendLine("gtk-cursor-theme-name=$LINUX_CURSOR_THEME_NAME")
                appendLine("gtk-cursor-theme-size=$cursorPx")
                appendLine("gtk-application-prefer-dark-theme=1")
                appendLine("gtk-xft-antialias=1")
                appendLine("gtk-xft-hinting=1")
                appendLine("gtk-xft-hintstyle=hintslight")
                appendLine("gtk-xft-rgba=rgb")
                appendLine("gtk-font-name=DejaVu Sans 10")
            }
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/.config/gtk-3.0/settings.ini", gtkIni)
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/.config/gtk-4.0/settings.ini", gtkIni)
            val userCss = buildObsidianGtkCss(theme)
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/.config/gtk-3.0/gtk.css", userCss)
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/.config/gtk-4.0/gtk.css", userCss)

            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "root/.config/qt5ct/qt5ct.conf",
                buildString {
                    appendLine("[Appearance]")
                    appendLine("style=Fusion")
                    appendLine("icon_theme=$LINUX_ICON_THEME_NAME")
                    appendLine("custom_palette=true")
                    appendLine("[Fonts]")
                    appendLine("general=\"DejaVu Sans,10,-1,5,50,0,0,0,0,0\"")
                }
            )
        }

        // 5. Pre-wired XFCE4 per-channel XMLs (borderless xfdesktop + 4-mode layout switcher + Aero shortcuts)
        safeStep("xfce4_xmls") {
            writeXfce4PerChannelXmls(distroRoot, clampedDpi, desktopLayout, screenWidth, screenHeight, use24HourClock)
        }
        safeStep("compositor_panel_guards") {
            writeCompositorAndPanelGuards(distroRoot)
        }

        // 6. Pinned Application `.desktop` entries + `/root/Desktop/RuralErides.desktop`
        safeStep("desktop_launchers") { writeSnapOsDesktopLaunchers(distroRoot) }

        // 7. Executable super-commands in `/usr/local/bin/`
        safeStep("super_commands") { writeGuestSuperCommandScripts(distroRoot, apiPort, apiToken) }

        // 8. Full Power-OS Suite: 12 Thunar uca.xml actions, rofi Spotlight, conky HUD, snap-svc,
        //    snapos-settings, snap-webapp, snap-clean-cache, PRoot-safe firefox wrapper & snap-steam
        safeStep("xfce4_shortcuts") { SnapLinuxPowerOsSuiteEngine.writeXfce4KeyboardShortcutsXml(home) }
        safeStep("thunar_uca") { SnapLinuxPowerOsSuiteEngine.writeThunarCustomActionsXml(home) }
        safeStep("rofi_conky") { SnapLinuxPowerOsSuiteEngine.writeRofiAndConkyConfigs(home, theme) }
        safeStep("proot_power_scripts") {
            SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(distroRoot, apiPort, apiToken)
        }
        safeStep("steam_launcher") {
            SnapLinuxSteamAndGamingEngine.writeProotSafeSteamLauncher(
                distroRoot = distroRoot,
                isAdrenoGpu = isAdrenoGpu,
                enableMangoHud = enableMangoHud
            )
        }
    }

    internal fun buildObsidianGtkCss(theme: SnapOsThemeId): String {
        val selectedFg = if (theme.isDark) "#0B0F14" else "#FFFFFF"
        val isSquare = theme == SnapOsThemeId.WINDOWS_95_CLASSIC ||
            theme == SnapOsThemeId.CLASSIC_95_98 ||
            theme == SnapOsThemeId.WINDOWS_81_METRO ||
            theme == SnapOsThemeId.WINDOWS_10_FLUENT
        val btnRadius = when (theme) {
            SnapOsThemeId.WINDOWS_95_CLASSIC, SnapOsThemeId.CLASSIC_95_98, SnapOsThemeId.WINDOWS_81_METRO -> "0px"
            SnapOsThemeId.WINDOWS_10_FLUENT -> "2px"
            SnapOsThemeId.WINDOWS_XP_LUNA, SnapOsThemeId.WINDOWS_7_AERO -> "4px"
            else -> "6px"
        }
        val menuRadius = if (isSquare) "0px" else "6px"
        return """
        /* SnapOS Theme v2 (${theme.displayName}) GTK3/GTK4 Theme */
        @define-color theme_bg_color ${theme.bgHex};
        @define-color theme_base_color ${theme.surfaceHex};
        @define-color theme_fg_color ${theme.textHex};
        @define-color theme_selected_bg_color ${theme.primaryAccentHex};
        @define-color theme_selected_fg_color $selectedFg;
        @define-color borders ${theme.borderHex};
        @define-color accent_blue ${theme.primaryAccentHex};
        @define-color accent_green ${theme.secondaryAccentHex};

        window, .background, dialog {
            background-color: ${theme.bgHex};
            color: ${theme.textHex};
        }
        headerbar, .titlebar, menubar, toolbar, .xfce4-panel, panel {
            background-color: ${theme.surfaceHex};
            color: ${theme.textHex};
            border: 1px solid ${theme.borderHex};
        }
        menubar {
            padding: 2px 4px;
        }
        menubar > menuitem {
            padding: 4px 10px;
            margin: 0px 1px;
            border-radius: $btnRadius;
        }
        menu, popover, .popup {
            background-color: ${theme.surfaceHex};
            color: ${theme.textHex};
            border: 1px solid ${theme.borderHex};
            border-radius: $menuRadius;
            padding: 4px;
        }
        menu menuitem {
            padding: 6px 14px;
            min-height: 22px;
            border-radius: $btnRadius;
        }
        menuitem:hover, modelbutton:hover, row:selected, treeview.view:selected {
            background-color: ${theme.primaryAccentHex};
            color: $selectedFg;
        }
        button {
            background-color: ${theme.surfaceHex};
            color: ${theme.textHex};
            border: 1px solid ${theme.borderHex};
            border-radius: $btnRadius;
            padding: 4px 10px;
        }
        button:hover {
            border-color: ${theme.primaryAccentHex};
            background-color: ${theme.bgHex};
        }
        button:checked, button.suggested-action {
            background-color: ${theme.secondaryAccentHex};
            color: $selectedFg;
            border-color: ${theme.secondaryAccentHex};
        }
        /* Compact panel buttons & XfceArrowButton so horizontal extents never exceed 20px allocation */
        .xfce4-panel button,
        .xfce4-panel button.flat,
        .xfce4-panel button.toggle,
        .xfce4-panel .toggle,
        panel button {
            padding: 0px 2px;
            margin: 0px;
            border: 0px solid transparent;
            border-radius: $btnRadius;
            min-width: 0px;
            min-height: 0px;
            background-color: transparent;
        }
        .xfce4-panel button:hover,
        panel button:hover {
            background-color: ${theme.bgHex};
            border-color: ${theme.primaryAccentHex};
        }
        .xfce4-panel button:checked,
        .xfce4-panel button:active,
        panel button:checked,
        panel button:active {
            background-color: ${theme.borderHex};
            color: ${theme.textHex};
        }
        .xfce4-panel arrow {
            min-width: 0px;
            min-height: 0px;
            padding: 0px;
            margin: 0px;
        }
        entry, textview, treeview {
            background-color: ${theme.bgHex};
            color: ${theme.textHex};
            border: 1px solid ${theme.borderHex};
        }
        entry {
            padding: 4px 8px;
            border-radius: $btnRadius;
        }
        treeview.view {
            padding: 3px 6px;
        }
        scrollbar slider {
            background-color: ${theme.borderHex};
            border-radius: $btnRadius;
        }
        scrollbar slider:hover {
            background-color: ${theme.primaryAccentHex};
        }
        /* Keep desktop icon labels readable without 2-character truncation */
        XfdesktopIconView,
        XfdesktopIconView.view {
            -XfdesktopIconView-cell-spacing: 6;
            -XfdesktopIconView-cell-padding: 6;
            -XfdesktopIconView-cell-text-width-proportion: 3.6;
            -XfdesktopIconView-ellipsize-icon-labels: 0;
            -XfdesktopIconView-label-alpha: 65;
            color: #F8FAFC;
            background-color: transparent;
        }
        XfdesktopIconView.view .label,
        XfdesktopIconView.view label {
            text-shadow: 0 1px 2px rgba(0, 0, 0, 0.92);
            font-size: 9pt;
        }
        """.trimIndent() + "\n"
    }

    private fun writeObsidianRuralThemeFiles(distroRoot: File, theme: SnapOsThemeId) {
        val baseRel = "usr/share/themes/$LINUX_THEME_NAME"
        val xfwm4Rel = "$baseRel/xfwm4"

        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "$baseRel/index.theme",
            """
            [Desktop Entry]
            Type=X-GNOME-Metatheme
            Name=$LINUX_THEME_NAME
            Comment=SnapVM Studio Obsidian & Rural Blue/Green Desktop Theme
            Encoding=UTF-8

            [X-GNOME-Metatheme]
            GtkTheme=$LINUX_THEME_NAME
            MetacityTheme=$LINUX_THEME_NAME
            IconTheme=$LINUX_ICON_THEME_NAME
            """.trimIndent() + "\n"
        )

        val css = buildObsidianGtkCss(theme)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$baseRel/gtk-3.0/gtk.css", css)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$baseRel/gtk-4.0/gtk.css", css)

        data class Xfwm4Palette(
            val activeBody: String,
            val inactiveBody: String,
            val activeText: String,
            val closeBadge: String,
            val closePressed: String,
            val maxBadge: String,
            val hideBadge: String,
            val glyphOnAccent: String,
            val topAccent: String
        )
        val xfwm = when (theme) {
            SnapOsThemeId.WINDOWS_95_CLASSIC, SnapOsThemeId.CLASSIC_95_98 -> Xfwm4Palette(
                activeBody = "#000080", inactiveBody = "#808080", activeText = "#FFFFFF",
                closeBadge = "#C0C0C0", closePressed = "#808080", maxBadge = "#C0C0C0",
                hideBadge = "#C0C0C0", glyphOnAccent = "#000000", topAccent = "#1084D0"
            )
            SnapOsThemeId.WINDOWS_XP_LUNA -> Xfwm4Palette(
                activeBody = "#0054E3", inactiveBody = "#7A96DF", activeText = "#FFFFFF",
                closeBadge = "#D55B34", closePressed = "#A93D1E", maxBadge = "#2B73EC",
                hideBadge = "#2B73EC", glyphOnAccent = "#FFFFFF", topAccent = "#3D95FF"
            )
            SnapOsThemeId.WINDOWS_7_AERO -> Xfwm4Palette(
                activeBody = "#3574B0", inactiveBody = "#7FA4C8", activeText = "#FFFFFF",
                closeBadge = "#E04338", closePressed = "#A92D24", maxBadge = "#4A8FD1",
                hideBadge = "#4A8FD1", glyphOnAccent = "#FFFFFF", topAccent = "#AED8FA"
            )
            SnapOsThemeId.WINDOWS_81_METRO -> Xfwm4Palette(
                activeBody = "#0078D7", inactiveBody = "#EBEBEB", activeText = "#FFFFFF",
                closeBadge = "#C75050", closePressed = "#9C3434", maxBadge = "#0063B1",
                hideBadge = "#0063B1", glyphOnAccent = "#FFFFFF", topAccent = "#0078D7"
            )
            SnapOsThemeId.WINDOWS_10_FLUENT -> Xfwm4Palette(
                activeBody = "#1F1F1F", inactiveBody = "#2B2B2B", activeText = "#FFFFFF",
                closeBadge = "#E81123", closePressed = "#B50B19", maxBadge = "#3A3A3A",
                hideBadge = "#3A3A3A", glyphOnAccent = "#FFFFFF", topAccent = "#0078D7"
            )
            SnapOsThemeId.WINDOWS_11_MICA -> Xfwm4Palette(
                activeBody = "#202020", inactiveBody = "#2C2C2C", activeText = "#F3F3F3",
                closeBadge = "#E81123", closePressed = "#B50B19", maxBadge = "#333333",
                hideBadge = "#333333", glyphOnAccent = "#F3F3F3", topAccent = "#60CDFF"
            )
            else -> Xfwm4Palette(
                activeBody = "#141C27", inactiveBody = "#0D121A", activeText = "#F1F5F9",
                closeBadge = "#EF4444", closePressed = "#B91C1C", maxBadge = theme.secondaryAccentHex,
                hideBadge = theme.primaryAccentHex, glyphOnAccent = "#0B0F14", topAccent = theme.primaryAccentHex
            )
        }
        val titleActiveBody = xfwm.activeBody
        val titleInactiveBody = xfwm.inactiveBody
        val titleActiveText = xfwm.activeText
        val closeBadge = xfwm.closeBadge
        val closePressedBadge = xfwm.closePressed
        val maxBadge = xfwm.maxBadge
        val hideBadge = xfwm.hideBadge
        val glyphOnAccent = xfwm.glyphOnAccent
        val titleActiveTopAccent = xfwm.topAccent

        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "$xfwm4Rel/themerc",
            """
            # SnapVM-Theme-v2 (${theme.displayName}) Xfwm4 Window Manager Theme
            active_text_color=$titleActiveText
            inactive_text_color=#CBD5E1
            active_text_shadow_color=$titleActiveBody
            inactive_text_shadow_color=$titleInactiveBody
            active_border_color=$titleActiveTopAccent
            inactive_border_color=${theme.borderHex}
            active_color_1=$titleActiveBody
            active_color_2=$titleActiveTopAccent
            inactive_color_1=$titleInactiveBody
            inactive_color_2=$titleInactiveBody
            button_offset=4
            button_spacing=4
            full_width_title=true
            maximized_offset=0
            shadow_delta_height=0
            shadow_delta_width=0
            shadow_opacity=0
            show_app_icon=true
            title_horizontal_offset=8
            title_shadow_active=false
            title_shadow_inactive=false
            title_vertical_offset_active=0
            title_vertical_offset_inactive=0
            """.trimIndent() + "\n"
        )

        // Crisp 28px-tall titlebar XPMs + matching 24x24 visible Minimize/Maximize/Close/Menu buttons
        val titleActiveXpm = titlebarXpm(width = 8, height = 28, topAccentHex = titleActiveTopAccent, bodyHex = titleActiveBody, borderHex = theme.borderHex)
        val titleInactiveXpm = titlebarXpm(width = 8, height = 28, topAccentHex = theme.borderHex, bodyHex = titleInactiveBody, borderHex = theme.borderHex)
        listOf(
            "title-1-active.xpm", "title-2-active.xpm", "title-3-active.xpm", "title-4-active.xpm", "title-5-active.xpm",
            "top-left-active.xpm", "top-right-active.xpm"
        ).forEach { RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/$it", titleActiveXpm) }
        listOf(
            "title-1-inactive.xpm", "title-2-inactive.xpm", "title-3-inactive.xpm", "title-4-inactive.xpm", "title-5-inactive.xpm",
            "top-left-inactive.xpm", "top-right-inactive.xpm"
        ).forEach { RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/$it", titleInactiveXpm) }

        val borderActiveXpm = solidXpm(width = 3, height = 3, hex = titleActiveTopAccent, borderHex = titleActiveTopAccent)
        val borderInactiveXpm = solidXpm(width = 3, height = 3, hex = theme.borderHex, borderHex = theme.borderHex)
        listOf("left-active.xpm", "right-active.xpm", "bottom-active.xpm", "bottom-left-active.xpm", "bottom-right-active.xpm")
            .forEach { RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/$it", borderActiveXpm) }
        listOf("left-inactive.xpm", "right-inactive.xpm", "bottom-inactive.xpm", "bottom-left-inactive.xpm", "bottom-right-inactive.xpm")
            .forEach { RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/$it", borderInactiveXpm) }

        val closeGlyphHex = if (theme == SnapOsThemeId.WINDOWS_95_CLASSIC || theme == SnapOsThemeId.CLASSIC_95_98) "#000000" else "#FFFFFF"
        val closeActive = glyphButtonXpm(bgHex = titleActiveBody, badgeHex = closeBadge, glyphHex = closeGlyphHex, kind = "close")
        val closePressed = glyphButtonXpm(bgHex = titleActiveBody, badgeHex = closePressedBadge, glyphHex = closeGlyphHex, kind = "close")
        val closeInactive = glyphButtonXpm(bgHex = titleInactiveBody, badgeHex = "#475569", glyphHex = "#E2E8F0", kind = "close")
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/close-active.xpm", closeActive)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/close-prelight.xpm", closeActive)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/close-pressed.xpm", closePressed)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/close-inactive.xpm", closeInactive)

        val maxActive = glyphButtonXpm(bgHex = titleActiveBody, badgeHex = maxBadge, glyphHex = glyphOnAccent, kind = "maximize")
        val maxPressed = glyphButtonXpm(bgHex = titleActiveBody, badgeHex = theme.borderHex, glyphHex = glyphOnAccent, kind = "maximize")
        val maxInactive = glyphButtonXpm(bgHex = titleInactiveBody, badgeHex = "#475569", glyphHex = "#E2E8F0", kind = "maximize")
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/maximize-active.xpm", maxActive)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/maximize-prelight.xpm", maxActive)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/maximize-pressed.xpm", maxPressed)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/maximize-inactive.xpm", maxInactive)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/maximize-toggled-active.xpm", maxActive)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/maximize-toggled-prelight.xpm", maxActive)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/maximize-toggled-pressed.xpm", maxPressed)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/maximize-toggled-inactive.xpm", maxInactive)

        val hideActive = glyphButtonXpm(bgHex = titleActiveBody, badgeHex = hideBadge, glyphHex = glyphOnAccent, kind = "hide")
        val hidePressed = glyphButtonXpm(bgHex = titleActiveBody, badgeHex = theme.borderHex, glyphHex = glyphOnAccent, kind = "hide")
        val hideInactive = glyphButtonXpm(bgHex = titleInactiveBody, badgeHex = "#475569", glyphHex = "#E2E8F0", kind = "hide")
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/hide-active.xpm", hideActive)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/hide-prelight.xpm", hideActive)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/hide-pressed.xpm", hidePressed)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/hide-inactive.xpm", hideInactive)

        val menuActive = glyphButtonXpm(bgHex = titleActiveBody, badgeHex = theme.borderHex, glyphHex = titleActiveTopAccent, kind = "menu")
        val menuPressed = glyphButtonXpm(bgHex = titleActiveBody, badgeHex = titleActiveTopAccent, glyphHex = glyphOnAccent, kind = "menu")
        val menuInactive = glyphButtonXpm(bgHex = titleInactiveBody, badgeHex = theme.borderHex, glyphHex = "#94A3B8", kind = "menu")
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/menu-active.xpm", menuActive)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/menu-prelight.xpm", menuActive)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/menu-pressed.xpm", menuPressed)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$xfwm4Rel/menu-inactive.xpm", menuInactive)
    }

    private fun titlebarXpm(width: Int, height: Int, topAccentHex: String, bodyHex: String, borderHex: String): String = buildString {
        appendLine("/* XPM */")
        appendLine("static char * title_xpm[] = {")
        appendLine("\"$width $height 3 1\",")
        appendLine("\"t c $topAccentHex\",")
        appendLine("\"a c $bodyHex\",")
        appendLine("\"b c $borderHex\",")
        for (y in 0 until height) {
            val ch = when {
                y < 2 -> 't'
                y == height - 1 -> 'b'
                else -> 'a'
            }
            val row = ch.toString().repeat(width)
            appendLine("\"$row\"${if (y == height - 1) "" else ","}")
        }
        appendLine("};")
    }

    private fun solidXpm(width: Int, height: Int, hex: String, borderHex: String): String = buildString {
        appendLine("/* XPM */")
        appendLine("static char * xpm[] = {")
        appendLine("\"$width $height 2 1\",")
        appendLine("\"a c $hex\",")
        appendLine("\"b c $borderHex\",")
        for (y in 0 until height) {
            val ch = if (y == height - 1) 'b' else 'a'
            val row = ch.toString().repeat(width)
            appendLine("\"$row\"${if (y == height - 1) "" else ","}")
        }
        appendLine("};")
    }

    private fun glyphButtonXpm(bgHex: String, badgeHex: String, glyphHex: String, kind: String): String = buildString {
        val rows = when (kind) {
            "close" -> listOf(
                "....................",
                "....................",
                ".....oooooooooo.....",
                "...oooooooooooooo...",
                "..oooooooooooooooo..",
                "..ooooXooooooXoooo..",
                "..oooooXooooXooooo..",
                "..ooooooXooXoooooo..",
                "..oooooooXXooooooo..",
                "..oooooooXXooooooo..",
                "..ooooooXooXoooooo..",
                "..oooooXooooXooooo..",
                "..ooooXooooooXoooo..",
                "..oooooooooooooooo..",
                "...oooooooooooooo...",
                ".....oooooooooo.....",
                "....................",
                "....................",
                "....................",
                "...................."
            )
            "maximize" -> listOf(
                "....................",
                "....................",
                ".....oooooooooo.....",
                "...oooooooooooooo...",
                "..oooooooooooooooo..",
                "..ooooXXXXXXXXoooo..",
                "..ooooXXXXXXXXoooo..",
                "..ooooXooooooXoooo..",
                "..ooooXooooooXoooo..",
                "..ooooXooooooXoooo..",
                "..ooooXooooooXoooo..",
                "..ooooXooooooXoooo..",
                "..ooooXXXXXXXXoooo..",
                "..oooooooooooooooo..",
                "...oooooooooooooo...",
                ".....oooooooooo.....",
                "....................",
                "....................",
                "....................",
                "...................."
            )
            "hide" -> listOf(
                "....................",
                "....................",
                ".....oooooooooo.....",
                "...oooooooooooooo...",
                "..oooooooooooooooo..",
                "..oooooooooooooooo..",
                "..oooooooooooooooo..",
                "..oooooooooooooooo..",
                "..oooooooooooooooo..",
                "..ooooXXXXXXXXoooo..",
                "..ooooXXXXXXXXoooo..",
                "..oooooooooooooooo..",
                "..oooooooooooooooo..",
                "..oooooooooooooooo..",
                "...oooooooooooooo...",
                ".....oooooooooo.....",
                "....................",
                "....................",
                "....................",
                "...................."
            )
            else -> listOf(
                "....................",
                "....................",
                ".....oooooooooo.....",
                "...oooooooooooooo...",
                "..oooooooooooooooo..",
                "..ooooXXXXXXXXoooo..",
                "..oooooooooooooooo..",
                "..oooooooooooooooo..",
                "..ooooXXXXXXXXoooo..",
                "..oooooooooooooooo..",
                "..oooooooooooooooo..",
                "..ooooXXXXXXXXoooo..",
                "..oooooooooooooooo..",
                "..oooooooooooooooo..",
                "...oooooooooooooo...",
                ".....oooooooooo.....",
                "....................",
                "....................",
                "....................",
                "...................."
            )
        }
        appendLine("/* XPM */")
        appendLine("static char * btn_xpm[] = {")
        appendLine("\"20 20 3 1\",")
        appendLine("\". c $bgHex\",")
        appendLine("\"o c $badgeHex\",")
        appendLine("\"X c $glyphHex\",")
        rows.forEachIndexed { idx, r ->
            appendLine("\"$r\"${if (idx == rows.lastIndex) "" else ","}")
        }
        appendLine("};")
    }

    /**
     * Self-heals existing Warm-Boot containers that predate the SnapOS-Icons stock action SVGs
     * (`document-new`, `document-open`, `document-save`, `go-previous`, `system-run`, etc.),
     * the widened desktop icon label CSS, or the visible `xfwm4` titlebar/button XPM theme.
     */
    fun ensureSnapOsIconActionsAndCssUpToDate(
        distroRoot: File,
        theme: SnapOsThemeId = SnapOsThemeId.CYBER_OBSIDIAN
    ): Boolean {
        val sentinel = RootfsSafeIo.resolveInsideRootfs(
            distroRoot,
            "usr/share/icons/$LINUX_ICON_THEME_NAME/scalable/actions/document-new.svg"
        )
        val cssFile = RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.config/gtk-3.0/gtk.css")
        val existingCss = runCatching {
            if (cssFile.isFile) cssFile.readText(Charsets.UTF_8) else ""
        }.getOrDefault("")
        val xfwm4XmlFile = RootfsSafeIo.resolveInsideRootfs(
            distroRoot,
            "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfwm4.xml"
        )
        val existingXfwm4Xml = runCatching {
            if (xfwm4XmlFile.isFile) xfwm4XmlFile.readText(Charsets.UTF_8) else ""
        }.getOrDefault("")
        val closePressedXpm = RootfsSafeIo.resolveInsideRootfs(
            distroRoot,
            "usr/share/themes/$LINUX_THEME_NAME/xfwm4/close-pressed.xpm"
        )
        val themercFile = RootfsSafeIo.resolveInsideRootfs(
            distroRoot,
            "usr/share/themes/$LINUX_THEME_NAME/xfwm4/themerc"
        )
        val existingThemerc = runCatching {
            if (themercFile.isFile) themercFile.readText(Charsets.UTF_8) else ""
        }.getOrDefault("")
        val videoIconSentinel = RootfsSafeIo.resolveInsideRootfs(
            distroRoot,
            "usr/share/icons/$LINUX_ICON_THEME_NAME/scalable/apps/multimedia-video-player.svg"
        )
        val needsIcons = !sentinel.isFile || !videoIconSentinel.isFile
        val needsCss = !existingCss.contains("-XfdesktopIconView-cell-text-width-proportion: 3.6") ||
            !existingCss.contains(".xfce4-panel button") ||
            !existingCss.contains("menubar > menuitem") ||
            !existingCss.contains(theme.displayName)
        val needsXfwm4 = !closePressedXpm.isFile ||
            !existingThemerc.contains("# SnapVM-Theme-v2 (${theme.displayName})") ||
            !existingXfwm4Xml.contains("name=\"titleless_maximize\"") ||
            existingXfwm4Xml.contains("name=\"borderless_maximize\" type=\"bool\" value=\"true\"")
        if (!needsIcons && !needsCss && !needsXfwm4) return false
        if (needsIcons) {
            writeSnapOsIconPack(distroRoot, theme)
        }
        if (needsCss) {
            val css = buildObsidianGtkCss(theme)
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/.config/gtk-3.0/gtk.css", css)
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/.config/gtk-4.0/gtk.css", css)
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "usr/share/themes/$LINUX_THEME_NAME/gtk-3.0/gtk.css", css)
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "usr/share/themes/$LINUX_THEME_NAME/gtk-4.0/gtk.css", css)
        }
        if (needsXfwm4) {
            writeObsidianRuralThemeFiles(distroRoot, theme)
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "root/.config/xfce4/xfconf/xfce-perchannel-xml/xfwm4.xml",
                buildXfwm4Xml()
            )
        }
        return true
    }

    private fun writeSnapOsIconPack(distroRoot: File, theme: SnapOsThemeId) {
        val iconBase = "usr/share/icons/$LINUX_ICON_THEME_NAME"
        val appsRel = "$iconBase/scalable/apps"
        val placesRel = "$iconBase/scalable/places"
        val actionsRel = "$iconBase/scalable/actions"

        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "$iconBase/index.theme",
            """
            [Icon Theme]
            Name=$LINUX_ICON_THEME_NAME
            Comment=SnapVM Studio Custom Obsidian & Rural Blue/Green SVG Icon Theme
            Inherits=Papirus-Dark,elementary-xfce-dark,elementary-xfce,Tango,gnome,Adwaita,AdwaitaLegacy,hicolor
            Directories=scalable/apps,scalable/places,scalable/actions

            [scalable/apps]
            Size=64
            MinSize=16
            MaxSize=256
            Context=Applications
            Type=Scalable

            [scalable/places]
            Size=64
            MinSize=16
            MaxSize=256
            Context=Places
            Type=Scalable

            [scalable/actions]
            Size=24
            MinSize=16
            MaxSize=256
            Context=Actions
            Type=Scalable
            """.trimIndent() + "\n"
        )

        // Standard GTK/Freedesktop stock action SVGs (eliminates Geany, Thunar, Mousepad & XFCE missing-icon warnings)
        fun actionSvg(inner: String): String =
            "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"24\" height=\"24\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"#E2E8F0\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\">$inner</svg>\n"

        val stockActions = mapOf(
            "document-new" to actionSvg("<path d=\"M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z\" stroke=\"#0EA5E9\"/><polyline points=\"14 2 14 8 20 8\" stroke=\"#0EA5E9\"/><line x1=\"12\" y1=\"11\" x2=\"12\" y2=\"17\" stroke=\"#10B981\"/><line x1=\"9\" y1=\"14\" x2=\"15\" y2=\"14\" stroke=\"#10B981\"/>"),
            "document-open" to actionSvg("<path d=\"M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z\" stroke=\"#0EA5E9\"/>"),
            "document-save" to actionSvg("<path d=\"M19 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11l5 5v11a2 2 0 0 1-2 2z\" stroke=\"#10B981\"/><polyline points=\"17 21 17 13 7 13 7 21\"/><polyline points=\"7 3 7 8 15 8\"/>"),
            "document-save-as" to actionSvg("<path d=\"M19 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11l5 5v11a2 2 0 0 1-2 2z\" stroke=\"#0EA5E9\"/><polyline points=\"17 21 17 13 7 13 7 21\"/><polyline points=\"7 3 7 8 15 8\"/>"),
            "document-revert" to actionSvg("<polyline points=\"1 4 1 10 7 10\" stroke=\"#0EA5E9\"/><path d=\"M3.51 15a9 9 0 1 0 2.13-9.36L1 10\"/>"),
            "document-print" to actionSvg("<polyline points=\"6 9 6 2 18 2 18 9\"/><path d=\"M6 18H4a2 2 0 0 1-2-2v-5a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v5a2 2 0 0 1-2 2h-2\"/><rect x=\"6\" y=\"14\" width=\"12\" height=\"8\" stroke=\"#0EA5E9\"/>"),
            "go-previous" to actionSvg("<line x1=\"19\" y1=\"12\" x2=\"5\" y2=\"12\" stroke=\"#0EA5E9\"/><polyline points=\"12 19 5 12 12 5\" stroke=\"#0EA5E9\"/>"),
            "go-next" to actionSvg("<line x1=\"5\" y1=\"12\" x2=\"19\" y2=\"12\" stroke=\"#0EA5E9\"/><polyline points=\"12 5 19 12 12 19\" stroke=\"#0EA5E9\"/>"),
            "go-up" to actionSvg("<line x1=\"12\" y1=\"19\" x2=\"12\" y2=\"5\" stroke=\"#0EA5E9\"/><polyline points=\"5 12 12 5 19 12\" stroke=\"#0EA5E9\"/>"),
            "go-home" to actionSvg("<path d=\"M3 9l9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z\" stroke=\"#0EA5E9\"/><polyline points=\"9 22 9 12 15 12 15 22\"/>"),
            "system-run" to actionSvg("<polygon points=\"5 3 19 12 5 21 5 3\" fill=\"#10B981\" stroke=\"#10B981\"/>"),
            "edit-clear" to actionSvg("<path d=\"M21 4H8l-7 8 7 8h13a2 2 0 0 0 2-2V6a2 2 0 0 0-2-2z\" stroke=\"#0EA5E9\"/><line x1=\"18\" y1=\"9\" x2=\"12\" y2=\"15\"/><line x1=\"12\" y1=\"9\" x2=\"18\" y2=\"15\"/>"),
            "edit-copy" to actionSvg("<rect x=\"9\" y=\"9\" width=\"13\" height=\"13\" rx=\"2\" stroke=\"#0EA5E9\"/><path d=\"M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1\"/>"),
            "edit-cut" to actionSvg("<circle cx=\"6\" cy=\"6\" r=\"3\" stroke=\"#0EA5E9\"/><circle cx=\"6\" cy=\"18\" r=\"3\" stroke=\"#0EA5E9\"/><line x1=\"20\" y1=\"4\" x2=\"8.12\" y2=\"15.88\"/><line x1=\"14.47\" y1=\"14.48\" x2=\"20\" y2=\"20\"/>"),
            "edit-paste" to actionSvg("<path d=\"M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2\" stroke=\"#0EA5E9\"/><rect x=\"8\" y=\"2\" width=\"8\" height=\"4\" rx=\"1\" stroke=\"#10B981\"/>"),
            "edit-undo" to actionSvg("<polyline points=\"9 14 4 9 9 4\" stroke=\"#0EA5E9\"/><path d=\"M20 20v-7a4 4 0 0 0-4-4H4\"/>"),
            "edit-redo" to actionSvg("<polyline points=\"15 14 20 9 15 4\" stroke=\"#0EA5E9\"/><path d=\"M4 20v-7a4 4 0 0 1 4-4h12\"/>"),
            "edit-find" to actionSvg("<circle cx=\"11\" cy=\"11\" r=\"7\" stroke=\"#0EA5E9\"/><line x1=\"21\" y1=\"21\" x2=\"16.65\" y2=\"16.65\" stroke=\"#10B981\"/>"),
            "edit-delete" to actionSvg("<polyline points=\"3 6 5 6 21 6\" stroke=\"#F87171\"/><path d=\"M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6\" stroke=\"#F87171\"/>"),
            "edit-select-all" to actionSvg("<rect x=\"4\" y=\"4\" width=\"16\" height=\"16\" rx=\"2\" stroke=\"#0EA5E9\" stroke-dasharray=\"3 2\"/>"),
            "application-exit" to actionSvg("<path d=\"M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4\" stroke=\"#F87171\"/><polyline points=\"16 17 21 12 16 7\" stroke=\"#F87171\"/><line x1=\"21\" y1=\"12\" x2=\"9\" y2=\"12\" stroke=\"#F87171\"/>"),
            "window-close" to actionSvg("<line x1=\"18\" y1=\"6\" x2=\"6\" y2=\"18\" stroke=\"#F87171\"/><line x1=\"6\" y1=\"6\" x2=\"18\" y2=\"18\" stroke=\"#F87171\"/>"),
            "view-refresh" to actionSvg("<polyline points=\"23 4 23 10 17 10\" stroke=\"#0EA5E9\"/><path d=\"M20.49 15a9 9 0 1 1-2.12-9.36L23 10\"/>"),
            "list-add" to actionSvg("<line x1=\"12\" y1=\"5\" x2=\"12\" y2=\"19\" stroke=\"#10B981\"/><line x1=\"5\" y1=\"12\" x2=\"19\" y2=\"12\" stroke=\"#10B981\"/>"),
            "list-remove" to actionSvg("<line x1=\"5\" y1=\"12\" x2=\"19\" y2=\"12\" stroke=\"#F87171\"/>"),
            "process-stop" to actionSvg("<circle cx=\"12\" cy=\"12\" r=\"9\" stroke=\"#F87171\"/><rect x=\"9\" y=\"9\" width=\"6\" height=\"6\" fill=\"#F87171\" stroke=\"#F87171\"/>"),
            "help-about" to actionSvg("<circle cx=\"12\" cy=\"12\" r=\"9\" stroke=\"#0EA5E9\"/><line x1=\"12\" y1=\"16\" x2=\"12\" y2=\"12\"/><line x1=\"12\" y1=\"8\" x2=\"12.01\" y2=\"8\"/>"),
            "dialog-information" to actionSvg("<circle cx=\"12\" cy=\"12\" r=\"9\" stroke=\"#0EA5E9\"/><line x1=\"12\" y1=\"16\" x2=\"12\" y2=\"12\"/><line x1=\"12\" y1=\"8\" x2=\"12.01\" y2=\"8\"/>"),
            "dialog-warning" to actionSvg("<path d=\"M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z\" stroke=\"#FBBF24\"/><line x1=\"12\" y1=\"9\" x2=\"12\" y2=\"13\" stroke=\"#FBBF24\"/><line x1=\"12\" y1=\"17\" x2=\"12.01\" y2=\"17\" stroke=\"#FBBF24\"/>"),
            "dialog-error" to actionSvg("<circle cx=\"12\" cy=\"12\" r=\"9\" stroke=\"#F87171\"/><line x1=\"15\" y1=\"9\" x2=\"9\" y2=\"15\" stroke=\"#F87171\"/><line x1=\"9\" y1=\"9\" x2=\"15\" y2=\"15\" stroke=\"#F87171\"/>"),
            "folder-new" to actionSvg("<path d=\"M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z\" stroke=\"#0EA5E9\"/><line x1=\"12\" y1=\"11\" x2=\"12\" y2=\"17\" stroke=\"#10B981\"/><line x1=\"9\" y1=\"14\" x2=\"15\" y2=\"14\" stroke=\"#10B981\"/>")
        )
        stockActions.forEach { (name, svg) ->
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "$actionsRel/$name.svg", svg)
        }

        // Folders
        val folderSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">
              <path d="M6 16a6 6 0 0 1 6-6h15l5 6h20a6 6 0 0 1 6 6v26a6 6 0 0 1-6 6H12a6 6 0 0 1-6-6z" fill="#121821" stroke="#0EA5E9" stroke-width="2.5"/>
              <path d="M6 24h52v24a6 6 0 0 1-6 6H12a6 6 0 0 1-6-6z" fill="#0E2233" stroke="#10B981" stroke-width="2"/>
            </svg>
        """.trimIndent()
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$placesRel/folder.svg", folderSvg)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$placesRel/user-home.svg", folderSvg)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/system-file-manager.svg", folderSvg)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/thunar.svg", folderSvg)

        // Terminal / SnapShell
        val termSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">
              <rect x="4" y="8" width="56" height="48" rx="10" fill="#0B0F14" stroke="#0EA5E9" stroke-width="2.5"/>
              <path d="M16 24l10 8-10 8" fill="none" stroke="#10B981" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"/>
              <line x1="30" y1="40" x2="46" y2="40" stroke="#0EA5E9" stroke-width="4" stroke-linecap="round"/>
            </svg>
        """.trimIndent()
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/utilities-terminal.svg", termSvg)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/snapshell.svg", termSvg)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/org.xfce.terminal.svg", termSvg)

        // Web Browser
        val browserSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">
              <circle cx="32" cy="32" r="26" fill="#0B0F14" stroke="#0EA5E9" stroke-width="3"/>
              <ellipse cx="32" cy="32" rx="12" ry="25" fill="none" stroke="#10B981" stroke-width="2.5"/>
              <line x1="8" y1="32" x2="56" y2="32" stroke="#0EA5E9" stroke-width="2.5"/>
              <line x1="12" y1="20" x2="52" y2="20" stroke="#1E293B" stroke-width="2"/>
              <line x1="12" y1="44" x2="52" y2="44" stroke="#1E293B" stroke-width="2"/>
            </svg>
        """.trimIndent()
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/web-browser.svg", browserSvg)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/firefox.svg", browserSvg)

        // App Store / SnapStore
        val storeSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">
              <rect x="8" y="16" width="48" height="40" rx="8" fill="#121821" stroke="#10B981" stroke-width="2.5"/>
              <path d="M22 18v-4a10 10 0 0 1 20 0v4" fill="none" stroke="#0EA5E9" stroke-width="3" stroke-linecap="round"/>
              <path d="M24 36l6 6 12-12" fill="none" stroke="#10B981" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
        """.trimIndent()
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/snapstore.svg", storeSvg)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/system-software-install.svg", storeSvg)

        // Local AI / SnapAI
        val aiSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">
              <rect x="6" y="6" width="52" height="52" rx="14" fill="#0B0F14" stroke="#0EA5E9" stroke-width="2.5"/>
              <circle cx="32" cy="32" r="10" fill="#10B981"/>
              <circle cx="18" cy="18" r="4" fill="#0EA5E9"/>
              <circle cx="46" cy="18" r="4" fill="#0EA5E9"/>
              <circle cx="18" cy="46" r="4" fill="#0EA5E9"/>
              <circle cx="46" cy="46" r="4" fill="#0EA5E9"/>
              <path d="M21 21l6 6M43 21l-6 6M21 43l6-6M43 43l-6-6" stroke="#1E293B" stroke-width="2.5"/>
            </svg>
        """.trimIndent()
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/snapai.svg", aiSvg)

        // Settings
        val settingsSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">
              <circle cx="32" cy="32" r="22" fill="#121821" stroke="#0EA5E9" stroke-width="4" stroke-dasharray="8 4"/>
              <circle cx="32" cy="32" r="9" fill="#0B0F14" stroke="#10B981" stroke-width="3"/>
            </svg>
        """.trimIndent()
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/preferences-system.svg", settingsSvg)

        // Wine / Proton Bridge
        val wineSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">
              <rect x="8" y="8" width="21" height="21" rx="4" fill="#0EA5E9"/>
              <rect x="35" y="8" width="21" height="21" rx="4" fill="#10B981"/>
              <rect x="8" y="35" width="21" height="21" rx="4" fill="#10B981"/>
              <rect x="35" y="35" width="21" height="21" rx="4" fill="#0EA5E9"/>
            </svg>
        """.trimIndent()
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/wine.svg", wineSvg)

        // Rural Erides Icon
        val ruralSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">
              <rect width="64" height="64" rx="14" fill="${theme.bgHex}" stroke="#0EA5E9" stroke-width="2.5"/>
              <path d="M14 44 L26 20 L36 34 L48 18" fill="none" stroke="#10B981" stroke-width="4.5" stroke-linecap="round" stroke-linejoin="round"/>
              <circle cx="48" cy="18" r="5" fill="#0EA5E9"/>
            </svg>
        """.trimIndent()
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/rural-erides.svg", ruralSvg)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/snapvm-studio.svg", ruralSvg)

        // Steam Gaming Icon
        val steamSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">
              <circle cx="32" cy="32" r="26" fill="#0B0F14" stroke="#0EA5E9" stroke-width="3"/>
              <circle cx="40" cy="24" r="9" fill="none" stroke="#10B981" stroke-width="3.5"/>
              <circle cx="24" cy="40" r="6" fill="#0EA5E9"/>
              <line x1="28" y1="36" x2="35" y2="29" stroke="#F1F5F9" stroke-width="4" stroke-linecap="round"/>
            </svg>
        """.trimIndent()
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/steam.svg", steamSvg)

        // SnapOS Video Player Icon (prevents blank white document icon on minimal themes)
        val videoSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64">
              <rect x="6" y="10" width="52" height="44" rx="10" fill="#0B0F14" stroke="#0EA5E9" stroke-width="3"/>
              <polygon points="26,21 26,43 45,32" fill="#10B981"/>
            </svg>
        """.trimIndent()
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$appsRel/multimedia-video-player.svg", videoSvg)

        // Mirror rural-erides, steam, and video player into hicolor fallback as well
        val hicolorRel = "root/.local/share/icons/hicolor/scalable/apps"
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$hicolorRel/rural-erides.svg", ruralSvg)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$hicolorRel/snapvm-studio.svg", ruralSvg)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$hicolorRel/steam.svg", steamSvg)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "$hicolorRel/multimedia-video-player.svg", videoSvg)

        // Remove any stale icon-theme.cache so GTK3 never skips newly-written SVGs
        runCatching {
            val staleCache = RootfsSafeIo.resolveInsideRootfs(distroRoot, "$iconBase/icon-theme.cache")
            if (staleCache.isFile) staleCache.delete()
        }
    }

    private fun writeSnapOsCursorTheme(
        distroRoot: File,
        home: File,
        dpi: Int,
        onWarn: (String) -> Unit = {}
    ) {
        val cursorPx = if (dpi >= 144) 32 else 24
        val defaultThemeBody = "[Icon Theme]\nInherits=$LINUX_CURSOR_THEME_NAME,Adwaita\n"

        // Always write user-level cursor theme & ~/.icons/default/index.theme first
        runCatching {
            val cursorDir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "usr/share/icons/$LINUX_CURSOR_THEME_NAME/cursors")
            cursorDir.mkdirs()
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "usr/share/icons/$LINUX_CURSOR_THEME_NAME/index.theme",
                """
                [Icon Theme]
                Name=$LINUX_CURSOR_THEME_NAME
                Comment=SnapOS Dark Obsidian X11 Pointer Theme
                Inherits=Adwaita,DMZ-Black,default
                """.trimIndent() + "\n"
            )
        }.onFailure { err ->
            onWarn("[SnapLinux WARN] Cursor theme metadata write skipped: ${RootfsSafeIo.formatIoErrorSummary(err)}")
        }

        // Safely replace Debian's /usr/share/icons/default/index.theme (often a dangling symlink -> /etc/alternatives/x-cursor-theme)
        runCatching {
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "usr/share/icons/default/index.theme",
                defaultThemeBody
            )
        }.onFailure { err ->
            onWarn("[SnapLinux WARN] Global default cursor symlink replace skipped: ${RootfsSafeIo.formatIoErrorSummary(err)}")
        }

        // Always write <rootfs>/root/.icons/default/index.theme and .Xresources
        RootfsSafeIo.safeWriteUnder(distroRoot, File(home, ".icons/default/index.theme"), defaultThemeBody)
        RootfsSafeIo.safeWriteUnder(
            distroRoot,
            File(home, ".Xresources"),
            """
            Xft.dpi: $dpi
            Xcursor.theme: $LINUX_CURSOR_THEME_NAME
            Xcursor.size: $cursorPx
            """.trimIndent() + "\n"
        )
    }

    private fun writeXfce4PerChannelXmls(
        distroRoot: File,
        dpi: Int,
        desktopLayout: SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout =
            SnapLinuxPowerOsSuiteEngine.SnapOsDesktopLayout.SNAPOS_FLAGSHIP_WIN11,
        screenWidth: Int = 1280,
        screenHeight: Int = 720,
        use24HourClock: Boolean = false
    ) {
        val xfconfRel = "root/.config/xfce4/xfconf/xfce-perchannel-xml"
        val cursorPx = if (dpi >= 144) 32 else 24

        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "$xfconfRel/xsettings.xml",
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <channel name="xsettings" version="1.0">
              <property name="Net" type="empty">
                <property name="ThemeName" type="string" value="$LINUX_THEME_NAME"/>
                <property name="IconThemeName" type="string" value="$LINUX_ICON_THEME_NAME"/>
                <property name="DoubleClickTime" type="int" value="450"/>
                <property name="DoubleClickDistance" type="int" value="16"/>
              </property>
              <property name="Xft" type="empty">
                <property name="DPI" type="int" value="$dpi"/>
                <property name="Antialias" type="int" value="1"/>
                <property name="Hinting" type="int" value="1"/>
                <property name="HintStyle" type="string" value="hintslight"/>
                <property name="RGBA" type="string" value="rgb"/>
              </property>
              <property name="Gtk" type="empty">
                <property name="FontName" type="string" value="DejaVu Sans 10"/>
                <property name="CursorThemeName" type="string" value="$LINUX_CURSOR_THEME_NAME"/>
                <property name="CursorThemeSize" type="int" value="$cursorPx"/>
              </property>
            </channel>
            """.trimIndent() + "\n"
        )

        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "$xfconfRel/xfwm4.xml",
            buildXfwm4Xml()
        )

        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "$xfconfRel/xfce4-desktop.xml",
            SnapLinuxPowerOsSuiteEngine.generateBorderlessXfdesktopXml(LINUX_WALLPAPER_GUEST_PATH)
        )

        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "$xfconfRel/xfce4-panel.xml",
            SnapLinuxPowerOsSuiteEngine.generateXfce4PanelXml(
                layout = desktopLayout,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                use24HourClock = use24HourClock
            )
        )
    }

    internal fun buildXfwm4Xml(): String = """
        <?xml version="1.0" encoding="UTF-8"?>
        <channel name="xfwm4" version="1.0">
          <property name="general" type="empty">
            <property name="theme" type="string" value="$LINUX_THEME_NAME"/>
            <property name="use_compositing" type="bool" value="false"/>
            <property name="borderless_maximize" type="bool" value="false"/>
            <property name="titleless_maximize" type="bool" value="false"/>
            <property name="show_frame_shadow" type="bool" value="false"/>
            <property name="frame_opacity" type="int" value="100"/>
            <property name="shadow_opacity" type="int" value="0"/>
            <property name="workspace_count" type="int" value="2"/>
            <property name="button_layout" type="string" value="O|HMC"/>
            <property name="title_font" type="string" value="DejaVu Sans Bold 10"/>
            <property name="placement_mode" type="string" value="center"/>
            <property name="placement_ratio" type="int" value="20"/>
            <property name="raise_on_click" type="bool" value="true"/>
            <property name="click_to_focus" type="bool" value="true"/>
            <property name="tile_on_move" type="bool" value="true"/>
            <property name="snap_to_border" type="bool" value="true"/>
          </property>
        </channel>
    """.trimIndent() + "\n"

    /**
     * Builds a hardened, PRoot-safe `/root/.config/lxqt/panel.conf`.
     * When PulseAudio is enabled, includes `volume` pointing cleanly at the native bridge sink.
     * When disabled, omits `volume` so `lxqt-panel` never spins trying to reconnect.
     */
    fun buildLxqtPanelConf(pulseAudioEnabled: Boolean = true): String = buildString {
        appendLine("[General]")
        appendLine("__userfile__=true")
        appendLine("panels=panel1")
        appendLine()
        appendLine("[panel1]")
        appendLine("alignment=0")
        appendLine("background-color=@Variant(\\0\\0\\0\\x43\\x1\\xff\\xff\\x12\\x12\\x18\\x18\\x21\\x21\\0\\0)")
        appendLine("background-image=")
        appendLine("desktop=0")
        appendLine("font-color=@Variant(\\0\\0\\0\\x43\\x1\\xff\\xff\\xe2\\xe2\\xe8\\xe8\\xf0\\xf0\\0\\0)")
        appendLine("hidable=false")
        appendLine("hide-on-overlap=false")
        appendLine("iconSize=22")
        appendLine("lineCount=1")
        appendLine("lockPanel=true")
        appendLine("opacity=96")
        appendLine("panelSize=36")
        val pluginsLine = if (pulseAudioEnabled) {
            "mainmenu,desktopswitch,taskbar,statusnotifier,tray,volume,clock"
        } else {
            "mainmenu,desktopswitch,taskbar,statusnotifier,tray,clock"
        }
        appendLine("plugins=$pluginsLine")
        appendLine("position=Bottom")
        appendLine("reserve-space=true")
        appendLine("show-delay=0")
        appendLine("visible-margin=false")
        appendLine("width=100")
        appendLine("width-percent=true")
        if (pulseAudioEnabled) {
            appendLine()
            appendLine("[volume]")
            appendLine("alignment=Right")
            appendLine("device=0")
            appendLine("muteOnMiddleClick=true")
            appendLine("showOnDesktop=false")
            appendLine("step=5")
            appendLine("type=volume")
        }
    }

    /**
     * Writes borderless desktop/dock rules for Openbox and edge-pinned LXQt panel guards so
     * desktop surfaces and docks never render inside floating framed windows on any DE.
     */
    internal fun writeCompositorAndPanelGuards(distroRoot: File, pulseAudioEnabled: Boolean = true) {
        val openboxRc = """
            <?xml version="1.0" encoding="UTF-8"?>
            <openbox_config xmlns="http://openbox.org/3.4/rc">
              <applications>
                <application type="desktop">
                  <decor>no</decor>
                  <layer>below</layer>
                  <skip_taskbar>yes</skip_taskbar>
                  <skip_pager>yes</skip_pager>
                  <focus>no</focus>
                  <position force="yes"><x>0</x><y>0</y></position>
                </application>
                <application type="dock">
                  <decor>no</decor>
                  <layer>above</layer>
                  <skip_taskbar>yes</skip_taskbar>
                  <skip_pager>yes</skip_pager>
                  <focus>no</focus>
                </application>
                <application type="splash">
                  <decor>no</decor>
                  <skip_taskbar>yes</skip_taskbar>
                  <skip_pager>yes</skip_pager>
                </application>
              </applications>
            </openbox_config>
        """.trimIndent() + "\n"
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/.config/openbox/rc.xml", openboxRc)

        RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "root/.config/lxqt/panel.conf",
            buildLxqtPanelConf(pulseAudioEnabled = pulseAudioEnabled)
        )
    }

    /**
     * Refreshes all pinned panel launchers (`launcher-2`..`launcher-9`), `/usr/share/applications` `.desktop` files,
     * `/root/Desktop/RuralErides.desktop`, and `/usr/local/bin` super-command scripts on Warm Boot so
     * existing containers self-heal launcher/panel mismatches without re-provisioning.
     */
    fun refreshSnapOsLaunchersAndScripts(
        distroRoot: File,
        apiPort: Int = SnapApiBridgeServer.DEFAULT_PORT,
        apiToken: String = ""
    ) {
        writeSnapOsDesktopLaunchers(distroRoot)
        writeGuestSuperCommandScripts(distroRoot, apiPort, apiToken)
    }

    /**
     * Writes `/root/Desktop/RuralErides.desktop`, `/usr/share/applications` `.desktop` files, and exact 1-to-1
     * XFCE panel `launcher-2`..`launcher-9` entries matching `xfce4-panel.xml` (`plugin-2`..`plugin-9`).
     */
    fun writeSnapOsDesktopLaunchers(distroRoot: File) {
        val ruralDesktopContent = buildString {
            appendLine("[Desktop Entry]")
            appendLine("Version=1.0")
            appendLine("Type=Application")
            appendLine("Name=Rural Erides")
            appendLine("Comment=SnapVM Studio Official Channel (${AppBrandConfig.BRAND_ORG})")
            appendLine("Exec=/usr/local/bin/snap-open-android ${AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL}")
            appendLine("Path=/root")
            appendLine("Icon=rural-erides")
            appendLine("Terminal=false")
            appendLine("Categories=Network;WebBrowser;")
            appendLine("X-SnapVM-Trusted=true")
        }
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/Desktop/RuralErides.desktop", ruralDesktopContent, executable = true)

        val videoPlayerDesktopContent = buildString {
            appendLine("[Desktop Entry]")
            appendLine("Version=1.0")
            appendLine("Type=Application")
            appendLine("Name=Video Player")
            appendLine("Comment=Watch YouTube streams & local MP4/MKV/WebM videos smoothly (MPV + FFmpeg)")
            appendLine("Exec=/usr/local/bin/snap-video %U")
            appendLine("Path=/root")
            appendLine("Icon=multimedia-video-player")
            appendLine("Terminal=false")
            appendLine("Categories=AudioVideo;Video;Player;")
            appendLine("MimeType=video/mp4;video/x-matroska;video/webm;video/quicktime;video/x-msvideo;video/mpeg;video/ogg;")
            appendLine("X-SnapVM-Trusted=true")
        }
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/Desktop/SnapVideo.desktop", videoPlayerDesktopContent, executable = true)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "usr/share/applications/snap-video.desktop", videoPlayerDesktopContent, executable = true)

        // Exact 1-to-1 order matching xfce4-panel.xml plugin-2 .. plugin-9:
        //   plugin-2 = firefox.desktop          plugin-6 = snapstore.desktop
        //   plugin-3 = thunar.desktop           plugin-7 = steam-snapos.desktop
        //   plugin-4 = snapshell.desktop        plugin-8 = snapai.desktop
        //   plugin-5 = mousepad.desktop         plugin-9 = snapos-settings.desktop
        data class PanelLauncherSpec(
            val pluginId: Int,
            val fileName: String,
            val name: String,
            val execCmd: String,
            val iconName: String,
            val categories: String
        )
        val panelLaunchers = listOf(
            PanelLauncherSpec(2, "firefox.desktop", "Web Browser", "/usr/local/bin/firefox", "web-browser", "Network;WebBrowser;"),
            PanelLauncherSpec(3, "thunar.desktop", "Files (Thunar)", "/usr/local/bin/snap-files", "system-file-manager", "System;FileTools;FileManager;"),
            PanelLauncherSpec(4, "snapshell.desktop", "SnapShell Terminal", "/usr/local/bin/snap-shell", "snapshell", "System;TerminalEmulator;"),
            PanelLauncherSpec(5, "mousepad.desktop", "Text Editor (Mousepad)", "/usr/local/bin/snap-editor", "accessories-text-editor", "Utility;TextEditor;"),
            PanelLauncherSpec(6, "snapstore.desktop", "SnapStore Hub", "/usr/local/bin/snap-store-gui", "snapstore", "System;PackageManager;"),
            PanelLauncherSpec(7, "steam-snapos.desktop", "Steam (SnapOS Gaming)", "/usr/local/bin/snap-steam", "steam", "Game;"),
            PanelLauncherSpec(8, "snapai.desktop", "SnapAI Local", "/usr/local/bin/snap-ai-gui", "snapai", "Utility;Development;"),
            PanelLauncherSpec(9, "snapos-settings.desktop", "Settings", "/usr/local/bin/snapos-settings", "preferences-system", "Settings;System;")
        )

        panelLaunchers.forEach { spec ->
            val content = buildString {
                appendLine("[Desktop Entry]")
                appendLine("Version=1.0")
                appendLine("Type=Application")
                appendLine("Name=${spec.name}")
                appendLine("Exec=${spec.execCmd}")
                appendLine("Path=/root")
                appendLine("Icon=${spec.iconName}")
                appendLine("Terminal=false")
                appendLine("Categories=${spec.categories}")
                appendLine("X-SnapVM-Trusted=true")
            }
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "usr/share/applications/${spec.fileName}", content, executable = true)
            // Purge any stale mismatched `.desktop` files inside `launcher-<pluginId>/` from older builds
            val launcherDir = RootfsSafeIo.resolveInsideRootfs(distroRoot, "root/.config/xfce4/panel/launcher-${spec.pluginId}")
            if (launcherDir.isDirectory) {
                launcherDir.listFiles()?.forEach { existing ->
                    if (existing.isFile && existing.name.endsWith(".desktop") && existing.name != spec.fileName) {
                        runCatching { existing.delete() }
                    }
                }
            }
            RootfsSafeIo.safeWriteRootfsText(
                distroRoot,
                "root/.config/xfce4/panel/launcher-${spec.pluginId}/${spec.fileName}",
                content,
                executable = true
            )
        }
    }

    private fun writeGuestSuperCommandScripts(distroRoot: File, apiPort: Int, apiToken: String) {
        val safeToken = apiToken.replace("'", "")
        val apiBaseExpr = "\${SNAPAPI_URL:-http://127.0.0.1:$apiPort}"
        val apiTokenExpr = "\${SNAPAPI_TOKEN:-$safeToken}"
        val scripts = mapOf(
            "rural" to """
                #!/bin/sh
                echo "=================================================="
                echo "  ${AppBrandConfig.BRAND_ORG} — ${AppBrandConfig.APP_NAME} ${AppBrandConfig.SUITE_NAME}"
                echo "  Creator : ${AppBrandConfig.CREATOR_NAME}"
                echo "  YouTube : ${AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL}"
                echo "  GitHub  : ${AppBrandConfig.GITHUB_REPO_URL}"
                echo "=================================================="
            """.trimIndent(),
            "snap-open-android" to """
                #!/bin/sh
                URL="${'$'}1"
                if [ -z "${'$'}URL" ]; then
                  echo "Usage: snap-open-android <https://url>"
                  exit 1
                fi
                API_BASE="$apiBaseExpr"
                API_TOK="$apiTokenExpr"
                if command -v curl >/dev/null 2>&1; then
                  if [ -n "${'$'}API_TOK" ]; then
                    curl -sS -X POST -H "Authorization: Bearer ${'$'}API_TOK" -H "Content-Type: application/json" \
                      -d "{\"url\":\"${'$'}URL\"}" "${'$'}API_BASE/v1/open" || true
                  else
                    curl -sS -X POST -H "Content-Type: application/json" \
                      -d "{\"url\":\"${'$'}URL\"}" "${'$'}API_BASE/v1/open" || true
                  fi
                else
                  echo "[snap-open-android] Host URL request: ${'$'}URL"
                fi
            """.trimIndent(),
            "snap-open-url" to """
                #!/bin/sh
                exec /usr/local/bin/snap-open-android "${'$'}@"
            """.trimIndent(),
            "snap-open-media" to """
                #!/bin/sh
                TARGET="${'$'}1"
                if [ -z "${'$'}TARGET" ]; then
                  echo "Usage: snap-open-media <https://url | /path/to/video.mp4>"
                  exit 1
                fi
                API_BASE="$apiBaseExpr"
                API_TOK="$apiTokenExpr"
                if command -v curl >/dev/null 2>&1; then
                  if [ -n "${'$'}API_TOK" ]; then
                    curl -sS -X POST -H "Authorization: Bearer ${'$'}API_TOK" -H "Content-Type: application/json" \
                      -d "{\"target\":\"${'$'}TARGET\"}" "${'$'}API_BASE/v1/open-media" || true
                  else
                    curl -sS -X POST -H "Content-Type: application/json" \
                      -d "{\"target\":\"${'$'}TARGET\"}" "${'$'}API_BASE/v1/open-media" || true
                  fi
                else
                  echo "[snap-open-media] Host media offload request: ${'$'}TARGET"
                fi
            """.trimIndent(),
            "snap-battery" to """
                #!/bin/sh
                API_BASE="$apiBaseExpr"
                API_TOK="$apiTokenExpr"
                if command -v curl >/dev/null 2>&1; then
                  if [ -n "${'$'}API_TOK" ]; then
                    curl -sS --max-time 2 -H "Authorization: Bearer ${'$'}API_TOK" -H "X-SnapAPI-Token: ${'$'}API_TOK" "${'$'}API_BASE/v1/telemetry"
                  else
                    curl -sS --max-time 2 "${'$'}API_BASE/v1/telemetry"
                  fi
                  echo ""
                else
                  echo "SnapAPI Telemetry endpoint: ${'$'}API_BASE/v1/telemetry"
                fi
            """.trimIndent(),
            "snap-doctor" to """
                #!/bin/sh
                API_BASE="$apiBaseExpr"
                API_TOK="$apiTokenExpr"
                echo "=== SnapLinux Guest Doctor ==="
                uname -a
                echo "DISPLAY=${'$'}DISPLAY | PULSE_SERVER=${'$'}PULSE_SERVER"
                if [ -x /usr/local/bin/snap-gpu-label ]; then
                  echo "GPU Active: ${'$'}(/usr/local/bin/snap-gpu-label)"
                fi
                echo "Browser Sandbox Note: Inner Linux seccomp sandbox is disabled inside PRoot because Android blocks nested user-namespaces/seccomp. Host Android app sandbox remains active. For sensitive logins or 60fps YouTube, use Open in Android or SnapOS Video Player (MPV)."
                if [ -f /etc/os-release ]; then grep -E '^(PRETTY_NAME|VERSION)=' /etc/os-release; fi
                df -h / 2>/dev/null || true
                if command -v curl >/dev/null 2>&1; then
                  echo "--- Host SnapAPI Telemetry ---"
                  if [ -n "${'$'}API_TOK" ]; then
                    curl -sS --max-time 2 -H "Authorization: Bearer ${'$'}API_TOK" "${'$'}API_BASE/v1/telemetry" || true
                  else
                    curl -sS --max-time 2 "${'$'}API_BASE/v1/telemetry" || true
                  fi
                  echo ""
                fi
            """.trimIndent(),
            "snap-gpu" to """
                #!/bin/sh
                echo "=== SnapLinux GPU / Vulkan / Display Check ==="
                if [ -x /usr/local/bin/snap-gpu-label ]; then
                  echo "Active Renderer: ${'$'}(/usr/local/bin/snap-gpu-label)"
                fi
                echo "DISPLAY=${'$'}DISPLAY | GPU_BACKEND=${'$'}{SNAPVM_GPU_BACKEND:-auto}"
                echo "GALLIUM_DRIVER=${'$'}{GALLIUM_DRIVER:-unset} | MESA_LOADER_DRIVER_OVERRIDE=${'$'}{MESA_LOADER_DRIVER_OVERRIDE:-unset}"
                echo "VK_ICD_FILENAMES=${'$'}{VK_ICD_FILENAMES:-unset} | VK_DRIVER_FILES=${'$'}{VK_DRIVER_FILES:-unset}"
                echo "LIBGL_ALWAYS_SOFTWARE=${'$'}{LIBGL_ALWAYS_SOFTWARE:-0}"
                [ -r /dev/kgsl-3d0 ] && echo "Adreno KGSL device: READABLE (/dev/kgsl-3d0)" || { [ -e /dev/kgsl-3d0 ] && echo "Adreno KGSL device: PRESENT BUT SELINUX-BLOCKED" || echo "Adreno KGSL device: ABSENT (/dev/kgsl-3d0 not exposed)"; }
                _DRI_NODES=${'$'}(ls /dev/dri/renderD* 2>/dev/null | tr '\n' ' ' | sed 's/ *$//')
                if [ -n "${'$'}_DRI_NODES" ]; then
                  echo "DRM render nodes: ${'$'}_DRI_NODES (guest visible)"
                else
                  echo "DRM render nodes: ABSENT (dri=none in guest)"
                  if [ -n "${'$'}{SNAPVM_HOST_DRI_NODES:-}" ] && [ "${'$'}{SNAPVM_HOST_DRI_NODES}" != "none" ]; then
                    echo "Host DRM note: host reports ${'$'}{SNAPVM_HOST_DRI_NODES} (not exposed inside guest PRoot)"
                  fi
                fi
                [ -S /tmp/.virgl_test ] && echo "VirGL socket (/tmp/.virgl_test): LIVE (socket active)" || echo "VirGL socket (/tmp/.virgl_test): ABSENT (not wired to a live VirGL server)"
                if [ "${'$'}{SNAPVM_GPU_BACKEND:-}" = "system_vulkan_virgl" ] && [ ! -S /tmp/.virgl_test ]; then
                  echo "DIAGNOSTIC: GPU_BACKEND=system_vulkan_virgl requested, but /tmp/.virgl_test is NOT live — hardware acceleration is NOT active."
                fi
                if [ ! -e /dev/kgsl-3d0 ] && [ -z "${'$'}_DRI_NODES" ] && [ ! -S /tmp/.virgl_test ]; then
                  echo "DIAGNOSTIC: Both Adreno KGSL and /dev/dri render nodes are absent and no VirGL socket is live; software rasterization will be used."
                fi
                ls -la /usr/share/vulkan/icd.d/ 2>/dev/null || echo "No guest Vulkan ICD manifests found in /usr/share/vulkan/icd.d/"
                if [ -r /dev/kgsl-3d0 ]; then
                  if ls /usr/share/vulkan/icd.d/freedreno_icd*.json >/dev/null 2>&1; then
                    case "${'$'}{VK_ICD_FILENAMES:-}" in
                      *virtio_icd*) echo "NOTE: /dev/kgsl-3d0 is readable and freedreno_icd.json is installed; prefer freedreno_icd.json over virtio_icd.json for Vulkan." ;;
                    esac
                  else
                    echo "TIP: Install Turnip Vulkan ICD -> apt: mesa-vulkan-drivers | apk: mesa-vulkan-freedreno | pacman: vulkan-freedreno | dnf: mesa-vulkan-drivers"
                  fi
                fi
                if command -v vulkaninfo >/dev/null 2>&1; then vulkaninfo --summary 2>&1 | head -n 28; fi
                if command -v glxinfo >/dev/null 2>&1; then
                  _SNAP_GLX_DIAG=${'$'}(glxinfo -B 2>&1 || true)
                  if [ -S /tmp/.virgl_test ] && printf '%s' "${'$'}_SNAP_GLX_DIAG" | grep -qiE 'BadMatch|X_GetImage|Major opcode[^0-9]*73'; then
                    echo "WARN: transient X_GetImage BadMatch ignored while VirGL socket is live"
                    printf '%s\n' "${'$'}_SNAP_GLX_DIAG" | grep -viE 'X Error of failed request|Major opcode of failed request|Minor opcode|Value in failed request|Serial number' | head -n 20
                  else
                    printf '%s\n' "${'$'}_SNAP_GLX_DIAG" | head -n 20
                  fi
                else
                  echo "Install mesa-demos/mesa-utils for glxinfo"
                fi
                if [ -s /tmp/snapvm-virgl-server.log ]; then
                  echo "--- VirGL Server Log Tail ---"
                  _STALE_1282=${'$'}(grep -ciE 'vrend_renderer_fill_caps.*stale GL error' /tmp/snapvm-virgl-server.log 2>/dev/null || echo 0)
                  grep -viE 'vrend_renderer_fill_caps.*stale GL error' /tmp/snapvm-virgl-server.log 2>/dev/null | tail -n 12 || true
                  if [ "${'$'}{_STALE_1282:-0}" -gt 0 ]; then
                    echo "WARN (non-fatal): suppressed ${'$'}_STALE_1282 repeated vrend_renderer_fill_caps stale GL error: 1282 line(s)"
                  fi
                  if grep -qiE 'VTEST_CLIENT_DISCONNECTED|resource_create_front|EGL_BAD_ACCESS' /tmp/snapvm-virgl-server.log 2>/dev/null; then
                    echo "DIAGNOSTIC: VirGL server reported client disconnect or EGL error — fell back to llvmpipe"
                  fi
                fi
            """.trimIndent(),
            "snap-wine" to """
                #!/bin/sh
                echo "SnapVM Studio Wine/Proton Bridge: Shared folder at /root/SnapShared"
                ls -la /root/SnapShared 2>/dev/null || true
            """.trimIndent(),
            "snap-store" to """
                #!/bin/sh
                ACTION="${'$'}{1:-status}"
                shift 2>/dev/null || true
                echo "=== SnapStore Package Hub (CLI) ==="
                if command -v apk >/dev/null 2>&1; then
                  PM="apk"
                elif command -v apt-get >/dev/null 2>&1; then
                  PM="apt"
                elif command -v pacman >/dev/null 2>&1; then
                  PM="pacman"
                elif command -v dnf >/dev/null 2>&1; then
                  PM="dnf"
                else
                  echo "No supported package manager found."; exit 1
                fi
                case "${'$'}ACTION" in
                  search)
                    Q="${'$'}*"
                    [ -z "${'$'}Q" ] && { echo "Usage: snap-store search <query>"; exit 1; }
                    case "${'$'}PM" in
                      apk) apk search "${'$'}Q" | head -n 40 ;;
                      apt) apt-cache search "${'$'}Q" | head -n 40 ;;
                      pacman) pacman -Ss "${'$'}Q" | head -n 40 ;;
                      dnf) dnf search "${'$'}Q" | head -n 40 ;;
                    esac ;;
                  install)
                    [ -z "${'$'}*" ] && { echo "Usage: snap-store install <pkg...>"; exit 1; }
                    case "${'$'}PM" in
                      apk) apk update && apk add --no-interactive "${'$'}@" ;;
                      apt) apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y "${'$'}@" ;;
                      pacman) pacman -Sy --noconfirm --ask=4 --overwrite '*' "${'$'}@" ;;
                      dnf) dnf install -y "${'$'}@" ;;
                    esac ;;
                  update)
                    case "${'$'}PM" in
                      apk) apk update && apk upgrade --no-interactive ;;
                      apt) apt-get update && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y ;;
                      pacman) pacman -Syu --noconfirm --ask=4 --overwrite '*' ;;
                      dnf) dnf upgrade -y ;;
                    esac ;;
                  catalog)
                    echo "Stacks: python_ai, web_node, systems_c_rust, java_kotlin, devops_cloud, data_science, sec_re, creator_media, retro_gaming"
                    echo "Usage: snap-store search <term> | snap-store install <pkg> | snap-store update" ;;
                  *)
                    echo "Package manager: ${'$'}PM"
                    echo "Commands: snap-store catalog | search <term> | install <pkg...> | update"
                    case "${'$'}PM" in
                      apk) apk info | head -n 20 ;;
                      apt) dpkg -l | grep '^ii' | head -n 20 ;;
                      pacman) pacman -Q | head -n 20 ;;
                      dnf) rpm -qa | head -n 20 ;;
                    esac ;;
                esac
            """.trimIndent(),
            "snap-ai" to """
                #!/bin/sh
                echo "=== SnapAI Local Endpoint (127.0.0.1:11434) ==="
                if command -v curl >/dev/null 2>&1; then
                  curl -sS "http://127.0.0.1:11434/v1/models" || echo "Local AI server offline. Start it from the SnapAI tab."
                  echo ""
                fi
            """.trimIndent(),
            "help" to """
                #!/bin/sh
                echo "SnapOS v2.0 Super-Commands:"
                echo "  snap-doctor  snap-gpu  snap-battery  snap-wine  snap-store  snap-ai  snap-open-android  rural  help"
            """.trimIndent(),
            "snapvm-about" to """
                #!/bin/sh
                echo "${AppBrandConfig.APP_NAME} (${AppBrandConfig.SUITE_NAME}) • ${AppBrandConfig.BRAND_ORG}"
                echo "Creator: ${AppBrandConfig.CREATOR_NAME}"
                echo "YouTube: ${AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL}"
            """.trimIndent()
        )
        scripts.forEach { (name, body) ->
            RootfsSafeIo.safeWriteRootfsText(distroRoot, "usr/local/bin/$name", body + "\n", executable = true)
        }
    }

    /**
     * Generates a real, standards-compliant PNG wallpaper (`snapos-obsidian-rural.png`) in pure Kotlin
     * using `#0B0F14` -> `#121821` obsidian gradient, subtle `#1E293B` grid lines, and a glowing
     * `#0EA5E9` Rural Blue / `#10B981` Rural Green accent horizon curve. Zero Android Bitmap
     * dependency so it executes identically on Android devices and JVM unit tests.
     */
    fun generateObsidianRuralWallpaperPng(width: Int = 640, height: Int = 360): ByteArray {
        val rawScanlines = ByteArray(height * (1 + width * 3))
        var pos = 0
        for (y in 0 until height) {
            rawScanlines[pos++] = 0 // PNG filter type: None
            val fy = y.toFloat() / height.toFloat()
            for (x in 0 until width) {
                val fx = x.toFloat() / width.toFloat()
                // Obsidian base gradient (#0B0F14 -> #121821)
                var r = (11f + fy * 7f).toInt()
                var g = (15f + fy * 9f).toInt()
                var b = (20f + fy * 13f).toInt()

                // Subtle 32px technical grid (#1E293B)
                if (x % 32 == 0 || y % 32 == 0) {
                    r = (r + 12).coerceAtMost(255)
                    g = (g + 16).coerceAtMost(255)
                    b = (b + 24).coerceAtMost(255)
                }

                // Dual Rural Blue (#0EA5E9) & Rural Green (#10B981) horizon glow
                val dxBlue = fx - 0.28f
                val dyBlue = fy - 0.62f
                val blueGlow = (1f - (dxBlue * dxBlue * 4.5f + dyBlue * dyBlue * 9.0f)).coerceIn(0f, 1f)

                val dxGreen = fx - 0.72f
                val dyGreen = fy - 0.42f
                val greenGlow = (1f - (dxGreen * dxGreen * 4.5f + dyGreen * dyGreen * 9.0f)).coerceIn(0f, 1f)

                r = (r + (14f * blueGlow * 0.55f) + (16f * greenGlow * 0.50f)).toInt().coerceIn(0, 255)
                g = (g + (165f * blueGlow * 0.42f) + (185f * greenGlow * 0.45f)).toInt().coerceIn(0, 255)
                b = (b + (233f * blueGlow * 0.52f) + (129f * greenGlow * 0.38f)).toInt().coerceIn(0, 255)

                rawScanlines[pos++] = r.toByte()
                rawScanlines[pos++] = g.toByte()
                rawScanlines[pos++] = b.toByte()
            }
        }

        val compressedIdat = ByteArrayOutputStream().apply {
            DeflaterOutputStream(this, Deflater(Deflater.DEFAULT_COMPRESSION)).use { dos ->
                dos.write(rawScanlines)
            }
        }.toByteArray()

        val out = ByteArrayOutputStream()
        val dos = DataOutputStream(out)
        // PNG Signature
        dos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

        // IHDR chunk (8-bit RGB)
        val ihdr = ByteArrayOutputStream().apply {
            DataOutputStream(this).apply {
                writeInt(width)
                writeInt(height)
                writeByte(8) // bit depth
                writeByte(2) // color type: Truecolor RGB
                writeByte(0) // compression
                writeByte(0) // filter
                writeByte(0) // interlace
            }
        }.toByteArray()
        writePngChunk(dos, "IHDR", ihdr)
        writePngChunk(dos, "IDAT", compressedIdat)
        writePngChunk(dos, "IEND", ByteArray(0))
        dos.flush()
        return out.toByteArray()
    }

    private fun writePngChunk(dos: DataOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        dos.writeInt(data.size)
        dos.write(typeBytes)
        dos.write(data)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }
        dos.writeInt(crc.value.toInt())
    }

    /**
     * Builds the branded Rural Erides / SnapVM Studio v2.0 fastfetch MOTD banner.
     */
    fun buildFastfetchMotd(profile: UniversalDeviceProfiler.UniversalDeviceProfile?): String = buildString {
        appendLine("   _____                   _    ____  ___   ___    ___ ")
        appendLine("  / ___/____  ____ _____  | |  / /  |/  /  |__ \\  / _ \\")
        appendLine("  \\__ \\/ __ \\/ __ `/ __ \\ | | / / /|_/ /   __/ / / / / /")
        appendLine(" ___/ / / / / /_/ / /_/ / | |/ / /  / /   / __/_/ /_/ / ")
        appendLine("/____/_/ /_/\\__,_/ .___/  |___/_/  /_/   /____(_)____/  ")
        appendLine("                /_/   ${AppBrandConfig.BRAND_ORG} • ${AppBrandConfig.VERSION_TAG}")
        appendLine("────────────────────────────────────────────────────────")
        appendLine("  Creator  : ${AppBrandConfig.CREATOR_NAME}")
        appendLine("  YouTube  : ${AppBrandConfig.RURAL_ERIDES_YOUTUBE_URL}")
        appendLine("  GitHub   : ${AppBrandConfig.GITHUB_REPO_URL}")
        if (profile != null) {
            appendLine("  Host SoC : ${profile.manufacturer} ${profile.model} (SDK ${profile.sdkInt})")
            appendLine("  CPU HAL  : ${profile.cpuTopology.summary()}")
            appendLine("  GPU HAL  : ${profile.gpuVendorFamily.displayName} -> ${profile.recommendedGpuPath.label}")
            appendLine("  Memory   : ${profile.totalRamMb} MB (${profile.ramTier.label}) | Page: ${profile.kernel.pageSizeBytes / 1024} KB")
        }
    }
}
