package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File

/**
 * Unified Windows Era Theme Engine (Windows 95 Classic -> Windows 11 Mica).
 *
 * Coordinates [SnapVmWindowDecorator.WindowsEraTheme] GPU titlebar chrome,
 * [WineThemeRegistrySync] interior Win32 RGB registry palettes, and [X11PostProcessShader]
 * nostalgia pairing in one cohesive API.
 */
object WindowsEraThemeEngine {

    data class EraApplyReport(
        val era: SnapVmWindowDecorator.WindowsEraTheme,
        val registrySynced: Boolean,
        val recommendedShader: X11PostProcessShader.ShaderPreset,
        val summary: String
    )

    fun allEras(): List<SnapVmWindowDecorator.WindowsEraTheme> =
        SnapVmWindowDecorator.WindowsEraTheme.entries

    fun recommendedShaderFor(era: SnapVmWindowDecorator.WindowsEraTheme): X11PostProcessShader.ShaderPreset {
        return when (era) {
            SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC,
            SnapVmWindowDecorator.WindowsEraTheme.XP_CLASSIC -> X11PostProcessShader.ShaderPreset.CRT_CLASSIC
            SnapVmWindowDecorator.WindowsEraTheme.WIN10_DARK,
            SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_DARK -> X11PostProcessShader.ShaderPreset.FSR_SHARP
            else -> X11PostProcessShader.ShaderPreset.NONE
        }
    }

    fun applyEraTheme(
        context: Context,
        era: SnapVmWindowDecorator.WindowsEraTheme,
        prefixDir: File? = null,
        applyRecommendedShader: Boolean = false
    ): EraApplyReport {
        SnapVmWindowDecorator.saveSelectedEra(context, era)
        WineContainerProcessManager.setWineEraTheme(era)
        val shader = recommendedShaderFor(era)
        if (applyRecommendedShader) {
            X11PostProcessShader.saveSelected(context, shader)
        }
        val synced = if (prefixDir != null) {
            WineThemeRegistrySync.syncThemeToRegistry(prefixDir, era.id)
        } else {
            false
        }
        return EraApplyReport(
            era = era,
            registrySynced = synced,
            recommendedShader = shader,
            summary = if (synced) {
                "Applied ${era.displayName} chrome & synced interior Win32 palette."
            } else {
                "Applied ${era.displayName} chrome (registry sync will apply on healthy win64 boot)."
            }
        )
    }
}
