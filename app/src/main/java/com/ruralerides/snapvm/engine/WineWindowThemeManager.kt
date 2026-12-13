package com.ruralerides.snapvm.engine

import android.content.Context
import androidx.compose.ui.graphics.Color

enum class WindowTitlebarTheme(
    val displayName: String,
    val titlebarColor: Color,
    val textColor: Color,
    val borderColor: Color,
    val buttonBgColor: Color,
    val cornerRadiusDp: Int,
    val isGlass: Boolean,
    val isRetroBevel: Boolean
) {
    WIN11_FLUENT(
        displayName = "Windows 11 Fluent Dark",
        titlebarColor = Color(0xFF202020),
        textColor = Color(0xFFF3F3F3),
        borderColor = Color(0xFF333333),
        buttonBgColor = Color(0xFF2D2D2D),
        cornerRadiusDp = 8,
        isGlass = false,
        isRetroBevel = false
    ),
    WIN10_TEAL(
        displayName = "Windows 10 Dark Teal",
        titlebarColor = Color(0xFF0F2933),
        textColor = Color(0xFFFFFFFF),
        borderColor = Color(0xFF26A69A),
        buttonBgColor = Color(0xFF163C4A),
        cornerRadiusDp = 2,
        isGlass = false,
        isRetroBevel = false
    ),
    WIN7_AERO(
        displayName = "Windows 7 Aero Glass",
        titlebarColor = Color(0xB31C3D5A), // translucent glass blue
        textColor = Color(0xFFFFFFFF),
        borderColor = Color(0x8085B2D4),
        buttonBgColor = Color(0x6629527A),
        cornerRadiusDp = 6,
        isGlass = true,
        isRetroBevel = false
    ),
    WIN95_CLASSIC(
        displayName = "Windows 95 Classic",
        titlebarColor = Color(0xFF000080), // navy blue
        textColor = Color(0xFFFFFFFF),
        borderColor = Color(0xFFC0C0C0),
        buttonBgColor = Color(0xFFC0C0C0),
        cornerRadiusDp = 0,
        isGlass = false,
        isRetroBevel = true
    );

    companion object {
        private const val PREFS_NAME = "snapvm_window_theme_prefs"
        private const val KEY_THEME = "selected_window_theme"

        fun load(context: Context): WindowTitlebarTheme {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val name = prefs.getString(KEY_THEME, WIN11_FLUENT.name)
            return entries.find { it.name.equals(name, true) } ?: WIN11_FLUENT
        }

        fun save(context: Context, theme: WindowTitlebarTheme) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_THEME, theme.name).apply()
        }
    }
}
