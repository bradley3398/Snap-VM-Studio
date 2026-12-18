package com.ruralerides.snapvm.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/**
 * Checkpoint 3 / Section 7:
 * - Real-time Display Upscaling Shaders (`Native 1:1`, `CAS Sharp`, `Integer Pixel-Perfect`, `CRT Scanlines`)
 * - FPS Cap presets (`30/40/60/90/120/Uncapped`)
 * - Gyroscope-to-Mouse / Right-Stick aiming filter with sensitivity, deadzone & hold-to-aim trigger
 * - 2-Player Local Controller Routing & 8-slot Radial Quick-Wheel model
 * - QEMU Pro Viewer Param Notebook (per-VM raw CLI overrides + hot-swap media history)
 */
object SnapInputAndDisplayShaderEngine {

    enum class UpscalerMode(val label: String, val description: String) {
        NATIVE_1_1("Native 1:1", "Direct pixel mapping with zero post-processing"),
        CAS_SHARP("CAS Sharp", "Contrast-Adaptive Sharpening for crisp 720p/900p -> 2560×1080"),
        INTEGER_PIXEL_PERFECT("Integer Pixel", "Nearest-neighbor exact integer scale for retro 2D/DOS"),
        RETRO_CRT_SCANLINES("CRT Scanlines", "Subtle phosphor scanline overlay for classic titles")
    }

    val FPS_CAP_PRESETS: List<Pair<Int, String>> = listOf(
        30 to "30 FPS",
        40 to "40 FPS",
        60 to "60 FPS",
        90 to "90 FPS",
        120 to "120 FPS",
        0 to "Uncapped"
    )

    data class GyroAimConfig(
        val enabled: Boolean = false,
        val sensitivity: Float = 1.6f,
        val deadzoneRadPerSec: Float = 0.04f,
        val invertY: Boolean = false,
        val holdToActivateTrigger: Boolean = true
    )

    data class AimDelta(val dx: Float, val dy: Float)

    /**
     * Converts raw Android gyroscope angular velocity (`rad/s`) into smoothed pointer/right-stick
     * aiming deltas, applying deadzone clamping and hold-to-aim gating.
     */
    fun computeGyroAimDelta(
        gyroXRadPerSec: Float,
        gyroYRadPerSec: Float,
        config: GyroAimConfig,
        triggerHeld: Boolean
    ): AimDelta {
        if (!config.enabled) return AimDelta(0f, 0f)
        if (config.holdToActivateTrigger && !triggerHeld) return AimDelta(0f, 0f)

        val yaw = if (abs(gyroYRadPerSec) < config.deadzoneRadPerSec) 0f else gyroYRadPerSec
        val pitch = if (abs(gyroXRadPerSec) < config.deadzoneRadPerSec) 0f else gyroXRadPerSec
        val dx = if (yaw == 0f) 0f else -yaw * config.sensitivity * 10f
        val dy = if (pitch == 0f) 0f else (if (config.invertY) pitch else -pitch) * config.sensitivity * 10f
        return AimDelta(dx, dy)
    }

    data class RadialWheelSlot(
        val index: Int,
        val label: String,
        val commandOrKey: String
    )

    val DEFAULT_RADIAL_WHEEL: List<RadialWheelSlot> = listOf(
        RadialWheelSlot(0, "Save State", "F5"),
        RadialWheelSlot(1, "Load State", "F9"),
        RadialWheelSlot(2, "FPS HUD", "HUD_TOGGLE"),
        RadialWheelSlot(3, "Keyboard", "IME_TOGGLE"),
        RadialWheelSlot(4, "CAS Sharp", "UPSCALER_CAS"),
        RadialWheelSlot(5, "Alt+Tab", "ALT_TAB"),
        RadialWheelSlot(6, "Audio Mute", "AUDIO_MUTE"),
        RadialWheelSlot(7, "Screenshot", "SCREENSHOT")
    )

    // =========================================================================
    // 2-PLAYER LOCAL CONTROLLER ROUTING
    // =========================================================================

    data class ControllerSlotAssignment(
        val deviceId: Int,
        val deviceName: String,
        val playerSlot: Int // 1 or 2
    )

    fun assignControllersToPlayers(connectedDevices: List<Pair<Int, String>>): List<ControllerSlotAssignment> =
        connectedDevices.take(2).mapIndexed { idx, (id, name) ->
            ControllerSlotAssignment(deviceId = id, deviceName = name, playerSlot = idx + 1)
        }

    // =========================================================================
    // QEMU PRO VIEWER PARAM NOTEBOOK
    // =========================================================================

    data class QemuParamNotebook(
        val vmId: String,
        val rawExtraArgs: String = "",
        val lastFloppyPath: String = "",
        val lastCdromPath: String = "",
        val recentIsoHistory: List<String> = emptyList()
    ) {
        fun tokenizedExtraArgs(): List<String> =
            rawExtraArgs.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    }

    private fun notebookFile(filesDir: File, vmId: String): File {
        val safe = vmId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(40)
        return File(filesDir, "qemu_notebooks/$safe.json").apply { parentFile?.mkdirs() }
    }

    fun saveQemuParamNotebook(filesDir: File, notebook: QemuParamNotebook) {
        val arr = JSONArray()
        notebook.recentIsoHistory.distinct().take(12).forEach { arr.put(it) }
        val json = JSONObject()
            .put("vmId", notebook.vmId)
            .put("rawExtraArgs", notebook.rawExtraArgs)
            .put("lastFloppyPath", notebook.lastFloppyPath)
            .put("lastCdromPath", notebook.lastCdromPath)
            .put("recentIsoHistory", arr)
        RootfsSafeIo.safeWriteFileAtomic(notebookFile(filesDir, notebook.vmId), json.toString(2))
    }

    fun loadQemuParamNotebook(filesDir: File, vmId: String): QemuParamNotebook {
        val f = notebookFile(filesDir, vmId)
        if (!f.isFile) return QemuParamNotebook(vmId = vmId)
        return runCatching {
            val o = JSONObject(f.readText(Charsets.UTF_8))
            val histArr = o.optJSONArray("recentIsoHistory")
            val hist = buildList {
                if (histArr != null) {
                    for (i in 0 until histArr.length()) {
                        val s = histArr.optString(i)
                        if (s.isNotBlank()) add(s)
                    }
                }
            }
            QemuParamNotebook(
                vmId = vmId,
                rawExtraArgs = o.optString("rawExtraArgs", ""),
                lastFloppyPath = o.optString("lastFloppyPath", ""),
                lastCdromPath = o.optString("lastCdromPath", ""),
                recentIsoHistory = hist
            )
        }.getOrDefault(QemuParamNotebook(vmId = vmId))
    }
}
