package com.ruralerides.snapvm.engine

import androidx.compose.ui.graphics.Color

enum class GamepadSkin(
    val displayName: String,
    val primaryColor: Color,
    val accentColor: Color,
    val buttonBackground: Color,
    val textColor: Color
) {
    CYBERPUNK(
        displayName = "Cyberpunk Neo",
        primaryColor = Color(0xFF0F2933),
        accentColor = Color(0xFF26A69A),
        buttonBackground = Color(0xCC00BCD4),
        textColor = Color(0xFFFFFFFF)
    ),
    WINFOURTEEN(
        displayName = "Windows 11 Dark",
        primaryColor = Color(0xFF1E1E1E),
        accentColor = Color(0xFF0078D4),
        buttonBackground = Color(0xCC333333),
        textColor = Color(0xFFE0E0E0)
    ),
    RETRO_AERO(
        displayName = "Aero Glass Classic",
        primaryColor = Color(0xFF1B365D),
        accentColor = Color(0xFF4A90E2),
        buttonBackground = Color(0xCC2C5282),
        textColor = Color(0xFFFFFFFF)
    ),
    NEON_VAPOR(
        displayName = "Vaporwave Neon",
        primaryColor = Color(0xFF2D1B4E),
        accentColor = Color(0xFFFF71CE),
        buttonBackground = Color(0xCCB967FF),
        textColor = Color(0xFFFFF0F5)
    );

    companion object {
        fun fromName(name: String?): GamepadSkin {
            return entries.find { it.name.equals(name, true) } ?: CYBERPUNK
        }
    }
}
