package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

enum class TouchOverlayPreset(val id: String, val label: String) {
    FPS_WASD("fps_wasd", "FPS / WASD"),
    GAMEPAD_XINPUT("gamepad_xinput", "XInput Pad"),
    DESKTOP_SHORTCUTS("desktop_shortcuts", "Desktop Keys"),
    MOUSE_HOTKEYS("mouse_hotkeys", "Mouse & Macros");

    companion object {
        fun fromId(raw: String): TouchOverlayPreset =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: DESKTOP_SHORTCUTS
    }
}

data class TouchOverlayButton(
    val id: String,
    val label: String,
    val keyBinding: String,
    val xFraction: Float,
    val yFraction: Float,
    val sizeDp: Float = 54f,
    val isCircle: Boolean = true
)

data class TouchOverlayLayoutConfig(
    val containerId: String,
    val preset: TouchOverlayPreset = TouchOverlayPreset.DESKTOP_SHORTCUTS,
    val opacity: Float = 0.68f,
    val scaleMultiplier: Float = 1.0f,
    val buttons: List<TouchOverlayButton> = SnapTouchLayoutStore.defaultButtonsFor(preset)
)

object SnapTouchLayoutStore {

    fun defaultButtonsFor(preset: TouchOverlayPreset): List<TouchOverlayButton> = when (preset) {
        TouchOverlayPreset.FPS_WASD -> listOf(
            TouchOverlayButton("w", "W", "KEY_W", 0.14f, 0.56f, 54f),
            TouchOverlayButton("a", "A", "KEY_A", 0.06f, 0.70f, 54f),
            TouchOverlayButton("s", "S", "KEY_S", 0.14f, 0.84f, 54f),
            TouchOverlayButton("d", "D", "KEY_D", 0.22f, 0.70f, 54f),
            TouchOverlayButton("shift", "RUN", "KEY_SHIFT", 0.06f, 0.54f, 50f, false),
            TouchOverlayButton("space", "JMP", "KEY_SPACE", 0.86f, 0.78f, 60f),
            TouchOverlayButton("e", "USE", "KEY_E", 0.76f, 0.64f, 54f),
            TouchOverlayButton("r", "RLD", "KEY_R", 0.86f, 0.56f, 54f),
            TouchOverlayButton("esc", "ESC", "KEY_ESC", 0.90f, 0.14f, 48f, false)
        )
        TouchOverlayPreset.GAMEPAD_XINPUT -> listOf(
            TouchOverlayButton("up", "▲", "KEY_UP", 0.14f, 0.56f, 52f),
            TouchOverlayButton("left", "◀", "KEY_LEFT", 0.06f, 0.70f, 52f),
            TouchOverlayButton("down", "▼", "KEY_DOWN", 0.14f, 0.84f, 52f),
            TouchOverlayButton("right", "▶", "KEY_RIGHT", 0.22f, 0.70f, 52f),
            TouchOverlayButton("btn_a", "A", "KEY_ENTER", 0.84f, 0.82f, 56f),
            TouchOverlayButton("btn_b", "B", "KEY_ESC", 0.92f, 0.68f, 56f),
            TouchOverlayButton("btn_x", "X", "KEY_SPACE", 0.76f, 0.68f, 56f),
            TouchOverlayButton("btn_y", "Y", "KEY_TAB", 0.84f, 0.54f, 56f),
            TouchOverlayButton("start", "START", "KEY_ENTER", 0.56f, 0.88f, 50f, false)
        )
        TouchOverlayPreset.DESKTOP_SHORTCUTS -> listOf(
            TouchOverlayButton("ctrl", "Ctrl", "KEY_CTRL", 0.05f, 0.84f, 52f, false),
            TouchOverlayButton("alt", "Alt", "KEY_ALT", 0.15f, 0.84f, 52f, false),
            TouchOverlayButton("tab", "Tab", "KEY_TAB", 0.25f, 0.84f, 52f, false),
            TouchOverlayButton("esc", "Esc", "KEY_ESC", 0.35f, 0.84f, 52f, false),
            TouchOverlayButton("win", "Win", "KEY_SUPER", 0.45f, 0.84f, 52f, false),
            TouchOverlayButton("f1", "F1", "KEY_F1", 0.58f, 0.84f, 48f, false),
            TouchOverlayButton("f5", "F5", "KEY_F5", 0.68f, 0.84f, 48f, false),
            TouchOverlayButton("f11", "F11", "KEY_F11", 0.78f, 0.84f, 48f, false),
            TouchOverlayButton("enter", "Ret", "KEY_ENTER", 0.88f, 0.84f, 54f, false)
        )
        TouchOverlayPreset.MOUSE_HOTKEYS -> listOf(
            TouchOverlayButton("lmb", "LMB", "MOUSE_LEFT", 0.08f, 0.78f, 58f, false),
            TouchOverlayButton("rmb", "RMB", "MOUSE_RIGHT", 0.20f, 0.78f, 58f, false),
            TouchOverlayButton("copy", "Copy", "MACRO_CTRL_C", 0.74f, 0.82f, 52f, false),
            TouchOverlayButton("paste", "Paste", "MACRO_CTRL_V", 0.86f, 0.82f, 52f, false),
            TouchOverlayButton("alt_tab", "Switch", "MACRO_ALT_TAB", 0.86f, 0.66f, 52f, false)
        )
    }

    fun layoutFileFor(filesDir: File, containerId: String): File {
        val safeId = containerId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "default" }
        val dir = File(filesDir, "touch_layouts").apply { mkdirs() }
        return File(dir, "$safeId.json")
    }

    fun toJson(config: TouchOverlayLayoutConfig): String {
        val sb = StringBuilder(512)
        sb.append("{\n")
        sb.append("  \"schemaVersion\": 1,\n")
        sb.append("  \"containerId\": \"").append(escapeJson(config.containerId)).append("\",\n")
        sb.append("  \"preset\": \"").append(config.preset.id).append("\",\n")
        sb.append("  \"opacity\": ").append(String.format(Locale.US, "%.3f", config.opacity.coerceIn(0.15f, 1.0f))).append(",\n")
        sb.append("  \"scaleMultiplier\": ").append(String.format(Locale.US, "%.3f", config.scaleMultiplier.coerceIn(0.75f, 1.5f))).append(",\n")
        sb.append("  \"buttons\": [\n")
        config.buttons.forEachIndexed { idx, b ->
            sb.append("    {")
            sb.append("\"id\":\"").append(escapeJson(b.id)).append("\",")
            sb.append("\"label\":\"").append(escapeJson(b.label)).append("\",")
            sb.append("\"keyBinding\":\"").append(escapeJson(b.keyBinding)).append("\",")
            sb.append("\"xFraction\":").append(String.format(Locale.US, "%.4f", b.xFraction.coerceIn(0f, 0.95f))).append(",")
            sb.append("\"yFraction\":").append(String.format(Locale.US, "%.4f", b.yFraction.coerceIn(0f, 0.95f))).append(",")
            sb.append("\"sizeDp\":").append(String.format(Locale.US, "%.1f", b.sizeDp.coerceIn(48f, 96f))).append(",")
            sb.append("\"isCircle\":").append(b.isCircle)
            sb.append("}")
            if (idx < config.buttons.lastIndex) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ]\n")
        sb.append("}\n")
        return sb.toString()
    }

    fun fromJson(raw: String, fallbackContainerId: String = "default"): TouchOverlayLayoutConfig? {
        if (!raw.trimStart().startsWith("{")) return null
        val containerId = extractJsonString(raw, "containerId") ?: fallbackContainerId
        val preset = TouchOverlayPreset.fromId(extractJsonString(raw, "preset") ?: TouchOverlayPreset.DESKTOP_SHORTCUTS.id)
        val opacity = extractJsonNumber(raw, "opacity")?.toFloat()?.coerceIn(0.15f, 1.0f) ?: 0.68f
        val scale = extractJsonNumber(raw, "scaleMultiplier")?.toFloat()?.coerceIn(0.75f, 1.5f) ?: 1.0f

        val buttonsStart = raw.indexOf("\"buttons\"")
        val parsedButtons = mutableListOf<TouchOverlayButton>()
        if (buttonsStart >= 0) {
            val arrOpen = raw.indexOf('[', buttonsStart)
            val arrClose = raw.lastIndexOf(']')
            if (arrOpen >= 0 && arrClose > arrOpen) {
                val arrBody = raw.substring(arrOpen + 1, arrClose)
                val objRegex = Regex("\\{[^\\{\\}]+\\}")
                objRegex.findAll(arrBody).forEach { match ->
                    val obj = match.value
                    val id = extractJsonString(obj, "id") ?: return@forEach
                    val label = extractJsonString(obj, "label") ?: id
                    val key = extractJsonString(obj, "keyBinding") ?: "KEY_SPACE"
                    val x = extractJsonNumber(obj, "xFraction")?.toFloat()?.coerceIn(0f, 0.95f) ?: 0.1f
                    val y = extractJsonNumber(obj, "yFraction")?.toFloat()?.coerceIn(0f, 0.95f) ?: 0.8f
                    val size = extractJsonNumber(obj, "sizeDp")?.toFloat()?.coerceIn(48f, 96f) ?: 52f
                    val isCircle = extractJsonBoolean(obj, "isCircle") ?: true
                    parsedButtons += TouchOverlayButton(id, label, key, x, y, size, isCircle)
                }
            }
        }
        return TouchOverlayLayoutConfig(
            containerId = containerId,
            preset = preset,
            opacity = opacity,
            scaleMultiplier = scale,
            buttons = if (parsedButtons.isNotEmpty()) parsedButtons else defaultButtonsFor(preset)
        )
    }

    fun saveLayout(filesDir: File, config: TouchOverlayLayoutConfig): File {
        val target = layoutFileFor(filesDir, config.containerId)
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(toJson(config), Charsets.UTF_8)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        return target
    }

    fun loadLayout(
        filesDir: File,
        containerId: String,
        defaultPreset: TouchOverlayPreset = TouchOverlayPreset.DESKTOP_SHORTCUTS
    ): TouchOverlayLayoutConfig {
        val file = layoutFileFor(filesDir, containerId)
        if (file.isFile) {
            val parsed = runCatching { fromJson(file.readText(Charsets.UTF_8), containerId) }.getOrNull()
            if (parsed != null) return parsed
        }
        return TouchOverlayLayoutConfig(
            containerId = containerId,
            preset = defaultPreset,
            buttons = defaultButtonsFor(defaultPreset)
        )
    }

    fun dispatchBindingToX11(
        binding: String,
        pressed: Boolean,
        sendKeySym: (Int, Boolean) -> Unit,
        sendMouseButton: (Int, Boolean) -> Unit
    ) {
        when (binding) {
            "MOUSE_LEFT" -> sendMouseButton(1, pressed)
            "MOUSE_RIGHT" -> sendMouseButton(3, pressed)
            "MACRO_CTRL_C" -> if (pressed) {
                sendKeySym(0xFFE3, true); sendKeySym(0x0063, true); sendKeySym(0x0063, false); sendKeySym(0xFFE3, false)
            }
            "MACRO_CTRL_V" -> if (pressed) {
                sendKeySym(0xFFE3, true); sendKeySym(0x0076, true); sendKeySym(0x0076, false); sendKeySym(0xFFE3, false)
            }
            "MACRO_ALT_TAB" -> if (pressed) {
                sendKeySym(0xFFE9, true); sendKeySym(0xFF09, true); sendKeySym(0xFF09, false); sendKeySym(0xFFE9, false)
            }
            else -> {
                val keysym = keySymForBinding(binding) ?: return
                sendKeySym(keysym, pressed)
            }
        }
    }

    fun keySymForBinding(binding: String): Int? = when (binding) {
        "KEY_W" -> 0x0077
        "KEY_A" -> 0x0061
        "KEY_S" -> 0x0073
        "KEY_D" -> 0x0064
        "KEY_E" -> 0x0065
        "KEY_R" -> 0x0072
        "KEY_SPACE" -> 0x0020
        "KEY_SHIFT" -> 0xFFE1
        "KEY_CTRL" -> 0xFFE3
        "KEY_ALT" -> 0xFFE9
        "KEY_TAB" -> 0xFF09
        "KEY_ESC" -> 0xFF1B
        "KEY_SUPER" -> 0xFFEB
        "KEY_ENTER" -> 0xFF0D
        "KEY_UP" -> 0xFF52
        "KEY_DOWN" -> 0xFF54
        "KEY_LEFT" -> 0xFF51
        "KEY_RIGHT" -> 0xFF53
        "KEY_F1" -> 0xFFBE
        "KEY_F5" -> 0xFFC2
        "KEY_F11" -> 0xFFC8
        else -> null
    }

    private fun escapeJson(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")

    private fun extractJsonString(json: String, key: String): String? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json) ?: return null
        return m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
    }

    private fun extractJsonNumber(json: String, key: String): Double? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)").find(json) ?: return null
        return m.groupValues[1].toDoubleOrNull()
    }

    private fun extractJsonBoolean(json: String, key: String): Boolean? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(true|false)").find(json) ?: return null
        return m.groupValues[1].toBooleanStrictOrNull()
    }
}

@Composable
fun SnapTouchControllerOverlay(
    containerId: String,
    visible: Boolean,
    onKeyPress: (keyBinding: String, pressed: Boolean) -> Unit,
    onDismiss: () -> Unit = {},
    defaultPreset: TouchOverlayPreset = TouchOverlayPreset.DESKTOP_SHORTCUTS,
    modifier: Modifier = Modifier
) {
    if (!visible) return
    val context = LocalContext.current
    val density = LocalDensity.current

    var config by remember(containerId) {
        mutableStateOf(SnapTouchLayoutStore.loadLayout(context.filesDir, containerId, defaultPreset))
    }
    var editMode by remember { mutableStateOf(false) }

    LaunchedEffect(containerId) {
        config = SnapTouchLayoutStore.loadLayout(context.filesDir, containerId, defaultPreset)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("snap_touch_controller_overlay")
    ) {
        val maxWpx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
        val maxHpx = with(density) { maxHeight.toPx().coerceAtLeast(1f) }

        config.buttons.forEach { btn ->
            val effectiveDp = (btn.sizeDp * config.scaleMultiplier).coerceIn(48f, 96f)
            val xPx = (btn.xFraction * maxWpx).roundToInt()
            val yPx = (btn.yFraction * maxHpx).roundToInt()

            Surface(
                shape = if (btn.isCircle) CircleShape else RoundedCornerShape(12.dp),
                color = Color(0xFF0F172A).copy(alpha = config.opacity),
                border = BorderStroke(
                    width = if (editMode) 1.5.dp else 1.dp,
                    color = if (editMode) Color(0xFF38BDF8) else Color(0xFF94A3B8).copy(alpha = 0.7f)
                ),
                modifier = Modifier
                    .offset { IntOffset(xPx, yPx) }
                    .size(effectiveDp.dp)
                    .testTag("touch_btn_${btn.id}")
                    .pointerInput(editMode, btn.id, maxWpx, maxHpx) {
                        if (editMode) {
                            detectDragGestures(
                                onDragEnd = { SnapTouchLayoutStore.saveLayout(context.filesDir, config) }
                            ) { change, dragAmount ->
                                change.consume()
                                config = config.copy(
                                    buttons = config.buttons.map { existing ->
                                        if (existing.id == btn.id) {
                                            existing.copy(
                                                xFraction = (existing.xFraction + dragAmount.x / maxWpx).coerceIn(0f, 0.90f),
                                                yFraction = (existing.yFraction + dragAmount.y / maxHpx).coerceIn(0.08f, 0.90f)
                                            )
                                        } else existing
                                    }
                                )
                            }
                        } else {
                            detectTapGestures(
                                onPress = {
                                    onKeyPress(btn.keyBinding, true)
                                    tryAwaitRelease()
                                    onKeyPress(btn.keyBinding, false)
                                }
                            )
                        }
                    }
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Text(
                        text = btn.label,
                        color = Color(0xFFF8FAFC),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Surface(
            color = Color(0xDD0B1220),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 40.dp, end = 12.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            if (editMode) {
                                SnapTouchLayoutStore.saveLayout(context.filesDir, config)
                            }
                            editMode = !editMode
                        },
                        modifier = Modifier.testTag("touch_overlay_edit_toggle")
                    ) {
                        Icon(
                            imageVector = if (editMode) Icons.Default.Check else Icons.Default.Edit,
                            contentDescription = if (editMode) "Save Layout" else "Customize Touch Controls",
                            tint = Color(0xFF38BDF8)
                        )
                    }
                    if (editMode) {
                        IconButton(
                            onClick = {
                                config = config.copy(buttons = SnapTouchLayoutStore.defaultButtonsFor(config.preset))
                                SnapTouchLayoutStore.saveLayout(context.filesDir, config)
                            },
                            modifier = Modifier.testTag("touch_overlay_reset_button")
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = "Reset Preset", tint = Color(0xFFE2E8F0))
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("touch_overlay_close_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Hide Touch Overlay", tint = Color(0xFFE2E8F0))
                    }
                }

                if (editMode) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TouchOverlayPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = config.preset == preset,
                                onClick = {
                                    config = config.copy(
                                        preset = preset,
                                        buttons = SnapTouchLayoutStore.defaultButtonsFor(preset)
                                    )
                                    SnapTouchLayoutStore.saveLayout(context.filesDir, config)
                                },
                                label = { Text(preset.label, fontSize = 10.sp) }
                            )
                        }
                    }
                    Text(
                        text = "Opacity ${(config.opacity * 100).roundToInt()}% • Drag buttons to reposition",
                        color = Color(0xFF94A3B8),
                        fontSize = 10.sp
                    )
                    Slider(
                        value = config.opacity,
                        onValueChange = { config = config.copy(opacity = it) },
                        onValueChangeFinished = { SnapTouchLayoutStore.saveLayout(context.filesDir, config) },
                        valueRange = 0.25f..0.95f
                    )
                }
            }
        }
    }
}
