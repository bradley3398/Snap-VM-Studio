package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.SharedPreferences

/**
 * [SNAPVM-X11] Post-Process Display Shader & Upscaler Selector.
 *
 * Supports crisp integer scaling, FSR-style edge sharpening, CRT scanline nostalgia
 * (paired cleanly with Win95/Win98/XP themes), and Warm Night Shift eye-comfort mode.
 */
object X11PostProcessShader {
    private const val PREFS_NAME = "snapvm_x11_shaders"
    private const val KEY_SHADER = "selected_shader"

    enum class ShaderPreset(
        val id: String,
        val displayName: String,
        val description: String,
        val sharpenStrength: Float,
        val scanlineAlpha: Float,
        val warmTintFactor: Float
    ) {
        NONE("none", "Native Crisp", "Zero post-processing, raw 1:1 X11 pixels", 0f, 0f, 0f),
        FSR_SHARP("fsr_sharp", "FSR Edge Sharp", "Subtle contrast-adaptive sharpening for 720p -> 1440p upscaling", 0.65f, 0f, 0f),
        CRT_CLASSIC("crt_classic", "Retro CRT Scanlines", "Subtle horizontal scanlines for Windows 95/98/XP classics", 0.25f, 0.16f, 0.05f),
        NIGHT_WARM("night_warm", "Night Comfort", "Reduces harsh blue glare for late-night Windows productivity", 0.15f, 0f, 0.22f);

        companion object {
            fun fromId(raw: String?): ShaderPreset =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: NONE
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadSelected(context: Context): ShaderPreset =
        ShaderPreset.fromId(prefs(context).getString(KEY_SHADER, ShaderPreset.NONE.id))

    fun saveSelected(context: Context, preset: ShaderPreset) {
        prefs(context).edit().putString(KEY_SHADER, preset.id).apply()
    }
}
