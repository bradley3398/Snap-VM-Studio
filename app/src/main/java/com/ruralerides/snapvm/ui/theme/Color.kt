package com.ruralerides.snapvm.ui.theme

import androidx.compose.ui.graphics.Color

// 1. Default: SnapVM Studio (Deep Dark #0A0F14, Electric Blue #00B4D8, Emerald #10B981)
val HypervisorBackground = Color(0xFF0A0F14)
val HypervisorSurface = Color(0xFF101720)
val HypervisorSurfaceVariant = Color(0xFF16202C)
val HypervisorSurfaceElevated = Color(0xFF1D2938)

val CyanPrimary = Color(0xFF00B4D8)
val CyanPrimaryContainer = Color(0xFF003847)
val OnCyanPrimary = Color(0xFF001E26)

val EmeraldSecondary = Color(0xFF10B981)
val EmeraldContainer = Color(0xFF063B29)
val OnEmeraldSecondary = Color(0xFF002114)

val PurpleTertiary = Color(0xFF38BDF8)
val PurpleContainer = Color(0xFF0C354E)

val AmberWarning = Color(0xFFFFAB00)
val CoralError = Color(0xFFFF5252)

val TextPrimary = Color(0xFFF0F4F8)
val TextSecondary = Color(0xFF94A3B8)
val BorderOutline = Color(0xFF213447)

// 2. Windows 95/Classic (#008080 authentic Win95 teal desktop, #C0C0C0/#D4D0C8 3D bevel, #000080->#1084D0 header, black text)
val Win95Background = Color(0xFF008080)
val Win95Surface = Color(0xFFC0C0C0)
val Win95SurfaceVariant = Color(0xFFD4D0C8)
val Win95NavyHeader = Color(0xFF000080)
val Win95TealAccent = Color(0xFF008080)
val Win95PrimaryContainer = Color(0xFFD2DCEB)
val Win95SecondaryContainer = Color(0xFFC6DFDF)
val Win95HighlightWhite = Color(0xFFFFFFFF)
val Win95ShadowGray = Color(0xFF808080)
val Win95DarkShadow = Color(0xFF404040)
val Win95TextBlack = Color(0xFF000000)
val Win95TextMuted = Color(0xFF2E2E2E)

// 3. Windows XP Luna (Royal blue #0054E3/#245EDC gloss headers, #ECE9D8 beige cards, #3C9E3C green buttons)
val WinXpBackground = Color(0xFFD6E3FA)
val WinXpSurface = Color(0xFFECE9D8)
val WinXpSurfaceVariant = Color(0xFFE0DCC8)
val WinXpRoyalBlue = Color(0xFF245EDC)
val WinXpHeaderDeepBlue = Color(0xFF0054E3)
val WinXpHeaderLightBlue = Color(0xFF3D95FF)
val WinXpPrimaryContainer = Color(0xFFD5E3FF)
val WinXpLunaGreen = Color(0xFF3C9E3C)
val WinXpSecondaryContainer = Color(0xFFD7EED7)
val WinXpOutline = Color(0xFF0831D9)
val WinXpTextBlack = Color(0xFF111111)
val WinXpTextMuted = Color(0xFF4A4A42)

// 4. Windows 7 Aero Glass (Luminous Harmony sky-blue canvas, translucent Aero glass chrome, white specular double rim)
val Win7Background = Color(0xFF184B82)
val Win7GlassCard = Color(0xD6265C94)
val Win7GlassSurfaceVariant = Color(0xE0316CA8)
val Win7AeroCyan = Color(0xFF38BDF8)
val Win7AeroGlow = Color(0xFFA8DCFF)
val Win7PrimaryContainer = Color(0xFF124170)
val Win7Secondary = Color(0xFF5BC2F4)
val Win7SecondaryContainer = Color(0xFF154E78)
val Win7SpecularWhite = Color(0x8CFFFFFF)

// 5. Windows 8.1 Metro (Warm amber-gold #DFAC4C sharp flat frame, pure crisp white interior, #C75050 close)
val Win81Background = Color(0xFFE6A21A)
val Win81Surface = Color(0xFFFFFFFF)
val Win81SurfaceVariant = Color(0xFFF5EFE0)
val Win81AmberChrome = Color(0xFFDFAC4C)
val Win81AmberDark = Color(0xFFA8781F)
val Win81AmberContainer = Color(0xFFFBF1D9)
val Win81CloseRed = Color(0xFFC75050)
val Win81TextBlack = Color(0xFF14110B)
val Win81TextMuted = Color(0xFF544B38)

// 6. Windows 10 Fluent Dark (#1F1F1F frame, #2B2B2B surface, #0078D7 official Windows blue accent, sharp 2.dp corners)
val Win10Background = Color(0xFF1F1F1F)
val Win10Surface = Color(0xFF2B2B2B)
val Win10SurfaceVariant = Color(0xFF383838)
val Win10Primary = Color(0xFF0078D7)
val Win10PrimaryLight = Color(0xFF429CE3)
val Win10PrimaryContainer = Color(0xFF003B66)
val Win10Outline = Color(0xFF3F3F3F)

// 7. Windows 11 Fluent (Mica Dark: #202020 bg, #2C2C2C elevated cards, hairline border, #60CDFF accents)
val Win11Background = Color(0xFF202020)
val Win11Surface = Color(0xFF2C2C2C)
val Win11SurfaceVariant = Color(0xFF363636)
val Win11Primary = Color(0xFF60CDFF)
val Win11PrimaryContainer = Color(0xFF00456B)
val Win11Secondary = Color(0xFF60CDFF)
val Win11SecondaryContainer = Color(0xFF1A3A4F)
val Win11Tertiary = Color(0xFFA6A6A6)
val Win11Outline = Color(0xFF3F3F44)

// 7. macOS Dark (#1E1E1E surfaces, #0A84FF accent buttons, 10.dp corners, traffic-light status dots)
val MacAquaBackground = Color(0xFF141414)
val MacAquaSurface = Color(0xFF1E1E1E)
val MacAquaSurfaceVariant = Color(0xFF2A2A2D)
val MacAquaPrimary = Color(0xFF0A84FF)
val MacAquaPrimaryContainer = Color(0xFF003875)
val MacAquaSecondary = Color(0xFF30D158)
val MacAquaSecondaryContainer = Color(0xFF0C471B)
val MacAquaTertiary = Color(0xFFFF9F0A)
val MacAquaOutline = Color(0xFF3C3C40)

// Additional Linux Distro Accents (kept for ISO/VM preset compatibility)
val UbuntuBackground = Color(0xFF2C001E)
val UbuntuSurface = Color(0xFF380C2A)
val UbuntuSurfaceVariant = Color(0xFF471637)
val UbuntuPrimary = Color(0xFFE95420)
val UbuntuPrimaryContainer = Color(0xFF692007)
val UbuntuSecondary = Color(0xFF38B44A)
val UbuntuSecondaryContainer = Color(0xFF104218)
val UbuntuTertiary = Color(0xFF77216F)
val UbuntuOutline = Color(0xFF632B52)

val MatrixBackground = Color(0xFF0B0E14)
val MatrixSurface = Color(0xFF131924)
val MatrixSurfaceVariant = Color(0xFF1C2536)
val MatrixPrimary = Color(0xFF367BF0)
val MatrixPrimaryContainer = Color(0xFF0F2D63)
val MatrixSecondary = Color(0xFF00D4FF)
val MatrixSecondaryContainer = Color(0xFF003B4A)
val MatrixTertiary = Color(0xFF00FF66)
val MatrixOutline = Color(0xFF2A364F)

enum class OsVisualTheme(
    val id: String,
    val label: String,
    val badge: String,
    val accentHex: Long,
    val isTrueOsPreset: Boolean = true
) {
    SNAPVM_CYBER("SNAPVM_CYBER", "SnapVM Studio", "Deep Dark • Cyan & Emerald", 0xFF00B4D8, true),
    WINDOWS_95_CLASSIC("WINDOWS_95_CLASSIC", "Windows Classic", "3D Bevel • Cobalt Gradient", 0xFF000080, true),
    WINDOWS_XP_LUNA("WINDOWS_XP_LUNA", "Windows XP Luna", "Royal Blue • Warm Beige", 0xFF245EDC, true),
    WINDOWS_7_AERO("WINDOWS_7_AERO", "Windows 7 Aero Glass", "Sky Glass • Specular Rim", 0xFF38BDF8, true),
    WINDOWS_81_METRO("WINDOWS_81_METRO", "Windows 8.1 Metro", "Amber Gold • Sharp Flat", 0xFFDFAC4C, true),
    WINDOWS_10_FLUENT("WINDOWS_10_FLUENT", "Windows 10 Fluent", "Fluent Dark • #0078D7", 0xFF0078D7, true),
    WINDOWS_11_FLUENT("WINDOWS_11_FLUENT", "Windows 11 Fluent", "Mica Dark • #60CDFF", 0xFF60CDFF, true),
    MACOS_AQUA("MACOS_AQUA", "macOS Dark", "Graphite • #0A84FF", 0xFF0A84FF, true),
    UBUNTU_YARU("UBUNTU_YARU", "Ubuntu 24.04", "Yaru Aubergine", 0xFFE95420, false),
    KALI_MATRIX("KALI_MATRIX", "Kali Linux", "Dragon Blue & Cyan", 0xFF367BF0, false);

    companion object {
        val trueOsPresets: List<OsVisualTheme>
            get() = entries.filter { it.isTrueOsPreset }

        val distroPresets: List<OsVisualTheme>
            get() = entries.filter { !it.isTrueOsPreset }

        fun fromId(id: String?): OsVisualTheme {
            return entries.firstOrNull { it.id == id } ?: SNAPVM_CYBER
        }
    }
}
