package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.SharedPreferences

/**
 * SnapVM Frame Pacer (30fps Battery / 60fps Smooth / Adaptive).
 *
 * Emits DXVK frame-rate caps and Vulkan WSI mailbox presentation hints so Wine/Proton
 * windows pace smoothly without tearing or thermal runaway on mobile GPUs.
 */
object SnapVmFramePacer {
    private const val PREFS_NAME = "snapvm_frame_pacer"
    private const val KEY_MODE = "frame_pacer_mode"

    enum class PacerMode(
        val id: String,
        val label: String,
        val targetFps: Int,
        val description: String
    ) {
        BATTERY_30("30", "30 FPS (Cool)", 30, "Caps DXVK & X11 presentation to 30fps for maximum battery life"),
        SMOOTH_60("60", "60 FPS (Smooth)", 60, "Locks silky 60fps with Vulkan WSI mailbox low-latency pacing"),
        ADAPTIVE("adaptive", "Adaptive", 60, "Runs 60fps normally and scales down to 30fps under thermal load"),
        UNLOCKED("unlocked", "Unlocked (Max Hz)", 0, "Uncaps DXVK/VKD3D/X11 with immediate/low-latency presentation");

        companion object {
            fun fromId(raw: String?): PacerMode =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: ADAPTIVE
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadMode(context: Context): PacerMode =
        PacerMode.fromId(prefs(context).getString(KEY_MODE, PacerMode.ADAPTIVE.id))

    fun saveMode(context: Context, mode: PacerMode) {
        prefs(context).edit().putString(KEY_MODE, mode.id).apply()
    }

    fun resolveEffectiveTargetFps(mode: PacerMode, batteryTempC: Float = 34f): Int {
        return when (mode) {
            PacerMode.BATTERY_30 -> 30
            PacerMode.SMOOTH_60 -> 60
            PacerMode.ADAPTIVE -> if (batteryTempC >= 41.5f) 30 else 60
            PacerMode.UNLOCKED -> 0
        }
    }

    fun buildEnvOverrides(mode: PacerMode, batteryTempC: Float = 34f): Map<String, String> {
        val fps = resolveEffectiveTargetFps(mode, batteryTempC)
        return if (mode == PacerMode.UNLOCKED) {
            linkedMapOf(
                "DXVK_FRAME_RATE" to "0",
                "VKD3D_FRAME_RATE" to "0",
                "MESA_VK_WSI_PRESENT_MODE" to "immediate",
                "vblank_mode" to "0",
                "SNAPVM_TARGET_FPS" to "0"
            )
        } else {
            linkedMapOf(
                "DXVK_FRAME_RATE" to fps.toString(),
                "MESA_VK_WSI_PRESENT_MODE" to "mailbox",
                "SNAPVM_TARGET_FPS" to fps.toString()
            )
        }
    }
}
