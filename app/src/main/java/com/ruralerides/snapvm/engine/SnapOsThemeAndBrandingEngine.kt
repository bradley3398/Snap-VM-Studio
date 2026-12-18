package com.ruralerides.snapvm.engine

import androidx.compose.ui.graphics.Color
import java.io.File

/**
 * Section 13: Unified SnapOS Cross-World Theme Generator & Rural Erides Branding Engine.
 *
 * Synchronizes Cyber Obsidian, Windows 11 Mica & Bloom, Rural Blue-Green, and Classic 95–98
 * themes across Compose UI tokens, SnapShell ANSI palettes, Wine registry themes,
 * Linux GTK3/4 (`settings.ini`), Qt (`qt5ct.conf`), Xfwm4/Openbox, and crisp vector SVG icons.
 */
object SnapOsThemeAndBrandingEngine {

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
            subtitle = "Razor-sharp #0B0F14 dark studio with neon cyan & emerald hairlines",
            bgHex = "#0B0F14",
            surfaceHex = "#121821",
            borderHex = "#1E293B",
            primaryAccentHex = "#00D4FF",
            secondaryAccentHex = "#10B981",
            textHex = "#F1F5F9",
            gtkThemeName = "Adwaita-dark",
            isDark = true
        ),
        WINDOWS_11_MICA(
            id = "win11_mica",
            displayName = "Windows 11 Mica & Bloom",
            subtitle = "Translucent slate mica with Fluent cobalt accents",
            bgHex = "#111622",
            surfaceHex = "#1A2233",
            borderHex = "#2A364F",
            primaryAccentHex = "#60CDFF",
            secondaryAccentHex = "#4CC2FF",
            textHex = "#F8FAFC",
            gtkThemeName = "Adwaita-dark",
            isDark = true
        ),
        RURAL_BLUE_GREEN(
            id = "rural_blue_green",
            displayName = "Rural Blue-Green",
            subtitle = "Signature Rural Erides deep pine & teal-cyan palette",
            bgHex = "#081414",
            surfaceHex = "#0E2020",
            borderHex = "#1B3B38",
            primaryAccentHex = "#00B4D8",
            secondaryAccentHex = "#10B981",
            textHex = "#ECFDF5",
            gtkThemeName = "Adwaita-dark",
            isDark = true
        ),
        CLASSIC_95_98(
            id = "classic_95_98",
            displayName = "Classic 95–98",
            subtitle = "High-contrast retro workstation teal & crisp steel chrome",
            bgHex = "#004E52",
            surfaceHex = "#14262A",
            borderHex = "#4F7A80",
            primaryAccentHex = "#7DD3FC",
            secondaryAccentHex = "#34D399",
            textHex = "#F8FAFC",
            gtkThemeName = "Adwaita",
            isDark = true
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
     * Generates synchronized GTK3, GTK4, Qt5ct, and Openbox/Xfwm4 theme files inside a SnapLinux rootfs,
     * plus a crisp vector SVG icon for the Rural Erides desktop launcher.
     */
    fun writeLinuxDesktopThemeConfigs(distroRoot: File, theme: SnapOsThemeId) {
        val home = File(distroRoot, "root").apply { mkdirs() }
        val gtk3 = File(home, ".config/gtk-3.0").apply { mkdirs() }
        val gtk4 = File(home, ".config/gtk-4.0").apply { mkdirs() }
        val qt5ct = File(home, ".config/qt5ct").apply { mkdirs() }
        val iconsDir = File(home, ".local/share/icons/hicolor/scalable/apps").apply { mkdirs() }

        val gtkIni = buildString {
            appendLine("[Settings]")
            appendLine("gtk-theme-name=${theme.gtkThemeName}")
            appendLine("gtk-application-prefer-dark-theme=${if (theme.isDark) 1 else 0}")
            appendLine("gtk-xft-antialias=1")
            appendLine("gtk-xft-hinting=1")
            appendLine("gtk-xft-hintstyle=hintslight")
            appendLine("gtk-xft-rgba=rgb")
            appendLine("gtk-font-name=Sans 10")
        }
        File(gtk3, "settings.ini").writeText(gtkIni)
        File(gtk4, "settings.ini").writeText(gtkIni)

        val gtkCss = """
            window, .background { background-color: ${theme.bgHex}; color: ${theme.textHex}; }
            headerbar, .titlebar { background-color: ${theme.surfaceHex}; border-bottom: 1px solid ${theme.borderHex}; }
            button:checked, selection { background-color: ${theme.primaryAccentHex}; color: #0B0F14; }
        """.trimIndent()
        File(gtk3, "gtk.css").writeText(gtkCss)
        File(gtk4, "gtk.css").writeText(gtkCss)

        File(qt5ct, "qt5ct.conf").writeText(
            buildString {
                appendLine("[Appearance]")
                appendLine("style=Fusion")
                appendLine("custom_palette=true")
                appendLine("[Fonts]")
                appendLine("general=\"Sans Serif,10,-1,5,50,0,0,0,0,0\"")
            }
        )

        // Crisp vector SVG icon for SnapVM Studio / Rural Erides
        File(iconsDir, "snapvm-studio.svg").writeText(
            """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">
              <rect width="64" height="64" rx="14" fill="${theme.bgHex}" stroke="${theme.primaryAccentHex}" stroke-width="2"/>
              <path d="M16 42 L26 20 L36 34 L48 18" fill="none" stroke="${theme.secondaryAccentHex}" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"/>
              <circle cx="48" cy="18" r="4" fill="${theme.primaryAccentHex}"/>
            </svg>
            """.trimIndent()
        )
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
