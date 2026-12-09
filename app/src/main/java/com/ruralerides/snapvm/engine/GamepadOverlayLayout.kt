package com.ruralerides.snapvm.engine

import org.json.JSONArray
import org.json.JSONObject

data class GamepadMacroButtonSpec(
    val id: String,
    val label: String,
    val qcodes: List<String>,
    val xFraction: Float,
    val yFraction: Float,
    val scale: Float = 1.0f
)

data class GamepadOverlayConfig(
    val opacity: Float = 0.72f,
    val dpadScale: Float = 1.0f,
    val dpadXFraction: Float = 0.14f,
    val dpadYFraction: Float = 0.72f,
    val facePadScale: Float = 1.0f,
    val facePadXFraction: Float = 0.86f,
    val facePadYFraction: Float = 0.72f,
    val dpadAsWasd: Boolean = false,
    val xinputLayout: Boolean = true,
    val autoHideOnPhysicalGamepad: Boolean = true,
    val customMacros: List<GamepadMacroButtonSpec> = defaultMacros()
) {
    fun toJson(): String {
        val root = JSONObject()
        root.put("opacity", opacity.toDouble())
        root.put("dpadScale", dpadScale.toDouble())
        root.put("dpadXFraction", dpadXFraction.toDouble())
        root.put("dpadYFraction", dpadYFraction.toDouble())
        root.put("facePadScale", facePadScale.toDouble())
        root.put("facePadXFraction", facePadXFraction.toDouble())
        root.put("facePadYFraction", facePadYFraction.toDouble())
        root.put("dpadAsWasd", dpadAsWasd)
        root.put("xinputLayout", xinputLayout)
        root.put("autoHideOnPhysicalGamepad", autoHideOnPhysicalGamepad)
        val arr = JSONArray()
        customMacros.forEach { m ->
            arr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("label", m.label)
                    put("qcodes", JSONArray(m.qcodes))
                    put("xFraction", m.xFraction.toDouble())
                    put("yFraction", m.yFraction.toDouble())
                    put("scale", m.scale.toDouble())
                }
            )
        }
        root.put("customMacros", arr)
        return root.toString()
    }

    companion object {
        fun defaultMacros(): List<GamepadMacroButtonSpec> = listOf(
            GamepadMacroButtonSpec("taskmgr", "Ctrl+Shift+Esc", listOf("ctrl", "shift", "esc"), 0.30f, 0.16f, 1.0f),
            GamepadMacroButtonSpec("explorer", "Win+E", listOf("meta_l", "e"), 0.50f, 0.16f, 1.0f),
            GamepadMacroButtonSpec("alt_enter", "Alt+Enter", listOf("alt", "ret"), 0.70f, 0.16f, 1.0f)
        )

        fun fromJson(raw: String?): GamepadOverlayConfig {
            if (raw.isNullOrBlank()) return GamepadOverlayConfig()
            return try {
                val root = JSONObject(raw)
                val arr = root.optJSONArray("customMacros")
                val macros = if (arr != null && arr.length() > 0) {
                    (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        val qArr = o.optJSONArray("qcodes") ?: JSONArray()
                        val qcodes = (0 until qArr.length()).mapNotNull { qIdx -> qArr.optString(qIdx).takeIf { it.isNotBlank() } }
                        GamepadMacroButtonSpec(
                            id = o.optString("id", "macro_$i"),
                            label = o.optString("label", "Key"),
                            qcodes = qcodes,
                            xFraction = o.optDouble("xFraction", 0.5).toFloat().coerceIn(0.05f, 0.95f),
                            yFraction = o.optDouble("yFraction", 0.16).toFloat().coerceIn(0.05f, 0.95f),
                            scale = o.optDouble("scale", 1.0).toFloat().coerceIn(0.6f, 1.6f)
                        )
                    }
                } else {
                    defaultMacros()
                }
                GamepadOverlayConfig(
                    opacity = root.optDouble("opacity", 0.72).toFloat().coerceIn(0.25f, 1.0f),
                    dpadScale = root.optDouble("dpadScale", 1.0).toFloat().coerceIn(0.6f, 1.6f),
                    dpadXFraction = root.optDouble("dpadXFraction", 0.14).toFloat().coerceIn(0.05f, 0.95f),
                    dpadYFraction = root.optDouble("dpadYFraction", 0.72).toFloat().coerceIn(0.10f, 0.92f),
                    facePadScale = root.optDouble("facePadScale", 1.0).toFloat().coerceIn(0.6f, 1.6f),
                    facePadXFraction = root.optDouble("facePadXFraction", 0.86).toFloat().coerceIn(0.05f, 0.95f),
                    facePadYFraction = root.optDouble("facePadYFraction", 0.72).toFloat().coerceIn(0.10f, 0.92f),
                    dpadAsWasd = root.optBoolean("dpadAsWasd", false),
                    xinputLayout = root.optBoolean("xinputLayout", true),
                    autoHideOnPhysicalGamepad = root.optBoolean("autoHideOnPhysicalGamepad", true),
                    customMacros = macros
                )
            } catch (_: Exception) {
                GamepadOverlayConfig()
            }
        }
    }
}
