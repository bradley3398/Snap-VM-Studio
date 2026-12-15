package com.ruralerides.snapvm.engine

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min

/**
 * True Windows Era Window Decorator (XP Luna / Classic -> Vista Aero -> Win7 Aero ->
 * Win8.1 Metro -> Win10 Fluent Dark/Light -> Win11 Mica Dark/Light) with Snap Layouts popover.
 */
object SnapVmWindowDecorator {

    enum class WindowsEraTheme(
        val id: String,
        val eraGroup: String,
        val displayName: String,
        val topCornerRadiusDp: Int,
        val borderWidthDp: Int,
        val titleGradientColors: List<Long>,
        val inactiveTitleColor: Long,
        val borderColorArgb: Long,
        val titleTextColorArgb: Long,
        val closeButtonColorArgb: Long,
        val captionButtonBgArgb: Long,
        val centerTitle: Boolean = false,
        val isGlassAero: Boolean = false,
        val hasTitleShadow: Boolean = false,
        val supportsSnapLayouts: Boolean = false,
        val spoofWinVersion: String = "win10"
    ) {
        WIN95_CLASSIC(
            id = "WIN95_CLASSIC",
            eraGroup = "95",
            displayName = "Windows 95 Classic",
            topCornerRadiusDp = 0,
            borderWidthDp = 2,
            titleGradientColors = listOf(0xFF000080, 0xFF000080),
            inactiveTitleColor = 0xFF808080,
            borderColorArgb = 0xFFC0C0C0,
            titleTextColorArgb = 0xFFFFFFFF,
            closeButtonColorArgb = 0xFFC0C0C0,
            captionButtonBgArgb = 0xFFC0C0C0,
            spoofWinVersion = "win95"
        ),
        XP_LUNA_BLUE(
            id = "XP_LUNA_BLUE",
            eraGroup = "XP",
            displayName = "Windows XP Luna (Blue)",
            topCornerRadiusDp = 8,
            borderWidthDp = 3,
            titleGradientColors = listOf(0xFF0058E6, 0xFF3A93FF, 0xFF0046D5),
            inactiveTitleColor = 0xFF7A96DF,
            borderColorArgb = 0xFF0831D9,
            titleTextColorArgb = 0xFFFFFFFF,
            closeButtonColorArgb = 0xFFE0422A,
            captionButtonBgArgb = 0xFF2874EE,
            hasTitleShadow = true,
            spoofWinVersion = "winxp"
        ),
        XP_LUNA_OLIVE(
            id = "XP_LUNA_OLIVE",
            eraGroup = "XP",
            displayName = "Windows XP Luna (Olive)",
            topCornerRadiusDp = 8,
            borderWidthDp = 3,
            titleGradientColors = listOf(0xFF6B8E23, 0xFFA4BA67, 0xFF55721C),
            inactiveTitleColor = 0xFF9CAF78,
            borderColorArgb = 0xFF4F6B1C,
            titleTextColorArgb = 0xFFFFFFFF,
            closeButtonColorArgb = 0xFFE0422A,
            captionButtonBgArgb = 0xFF7B9B3B,
            hasTitleShadow = true,
            spoofWinVersion = "winxp"
        ),
        XP_LUNA_SILVER(
            id = "XP_LUNA_SILVER",
            eraGroup = "XP",
            displayName = "Windows XP Luna (Silver)",
            topCornerRadiusDp = 8,
            borderWidthDp = 3,
            titleGradientColors = listOf(0xFF8C92A8, 0xFFC5C9D8, 0xFF7B8198),
            inactiveTitleColor = 0xFFB8BCCB,
            borderColorArgb = 0xFF6C7288,
            titleTextColorArgb = 0xFF101828,
            closeButtonColorArgb = 0xFFE0422A,
            captionButtonBgArgb = 0xFFA3A8BD,
            spoofWinVersion = "winxp"
        ),
        XP_CLASSIC(
            id = "XP_CLASSIC",
            eraGroup = "XP",
            displayName = "Windows XP Classic",
            topCornerRadiusDp = 0,
            borderWidthDp = 2,
            titleGradientColors = listOf(0xFF0A246A, 0xFFA6CAF0),
            inactiveTitleColor = 0xFF808080,
            borderColorArgb = 0xFFD4D0C8,
            titleTextColorArgb = 0xFFFFFFFF,
            closeButtonColorArgb = 0xFFD4D0C8,
            captionButtonBgArgb = 0xFFD4D0C8,
            spoofWinVersion = "winxp"
        ),
        VISTA_AERO(
            id = "VISTA_AERO",
            eraGroup = "Vista",
            displayName = "Windows Vista Aero Glass",
            topCornerRadiusDp = 6,
            borderWidthDp = 2,
            titleGradientColors = listOf(0xCC1B2B34, 0xB82F4F5A, 0xCC132027),
            inactiveTitleColor = 0x99354B56,
            borderColorArgb = 0xAA6FA2B8,
            titleTextColorArgb = 0xFFFFFFFF,
            closeButtonColorArgb = 0xFFD94A38,
            captionButtonBgArgb = 0x663A5966,
            isGlassAero = true,
            hasTitleShadow = true,
            spoofWinVersion = "vista"
        ),
        WIN7_AERO(
            id = "WIN7_AERO",
            eraGroup = "7",
            displayName = "Windows 7 Aero Sky Glass",
            topCornerRadiusDp = 6,
            borderWidthDp = 2,
            titleGradientColors = listOf(0xCC4A90D9, 0xB874B6F0, 0xCC3A78BD),
            inactiveTitleColor = 0x997CA9D4,
            borderColorArgb = 0xAA9ED0FA,
            titleTextColorArgb = 0xFFFFFFFF,
            closeButtonColorArgb = 0xFFD8432E,
            captionButtonBgArgb = 0x66437CB8,
            isGlassAero = true,
            hasTitleShadow = true,
            spoofWinVersion = "win7"
        ),
        WIN81_METRO(
            id = "WIN81_METRO",
            eraGroup = "8.1",
            displayName = "Windows 8.1 Metro Flat",
            topCornerRadiusDp = 0,
            borderWidthDp = 2,
            titleGradientColors = listOf(0xFF0078D7, 0xFF0078D7),
            inactiveTitleColor = 0xFF6B7785,
            borderColorArgb = 0xFF0078D7,
            titleTextColorArgb = 0xFFFFFFFF,
            closeButtonColorArgb = 0xFFC75050,
            captionButtonBgArgb = 0xFF0064B5,
            centerTitle = true,
            spoofWinVersion = "win81"
        ),
        WIN10_DARK(
            id = "WIN10_DARK",
            eraGroup = "10",
            displayName = "Windows 10 Fluent Dark",
            topCornerRadiusDp = 0,
            borderWidthDp = 1,
            titleGradientColors = listOf(0xFF1F1F1F, 0xFF1F1F1F),
            inactiveTitleColor = 0xFF2B2B2B,
            borderColorArgb = 0xFF0078D4,
            titleTextColorArgb = 0xFFF8FAFC,
            closeButtonColorArgb = 0xFFE81123,
            captionButtonBgArgb = 0xFF2D2D2D,
            spoofWinVersion = "win10"
        ),
        WIN10_LIGHT(
            id = "WIN10_LIGHT",
            eraGroup = "10",
            displayName = "Windows 10 Fluent Light",
            topCornerRadiusDp = 0,
            borderWidthDp = 1,
            titleGradientColors = listOf(0xFFFFFFFF, 0xFFFFFFFF),
            inactiveTitleColor = 0xFFF1F5F9,
            borderColorArgb = 0xFF0078D4,
            titleTextColorArgb = 0xFF0F172A,
            closeButtonColorArgb = 0xFFE81123,
            captionButtonBgArgb = 0xFFE2E8F0,
            spoofWinVersion = "win10"
        ),
        WIN11_MICA_DARK(
            id = "WIN11_MICA_DARK",
            eraGroup = "11",
            displayName = "Windows 11 Mica Dark",
            topCornerRadiusDp = 8,
            borderWidthDp = 1,
            titleGradientColors = listOf(0xEE20242A, 0xEE1A1E24),
            inactiveTitleColor = 0xDD272B33,
            borderColorArgb = 0xFF38BDF8,
            titleTextColorArgb = 0xFFF8FAFC,
            closeButtonColorArgb = 0xFFE81123,
            captionButtonBgArgb = 0xFF2B313B,
            supportsSnapLayouts = true,
            spoofWinVersion = "win11"
        ),
        WIN11_MICA_LIGHT(
            id = "WIN11_MICA_LIGHT",
            eraGroup = "11",
            displayName = "Windows 11 Mica Light",
            topCornerRadiusDp = 8,
            borderWidthDp = 1,
            titleGradientColors = listOf(0xEEF3F5F8, 0xEEE9EDF3),
            inactiveTitleColor = 0xDDE5E9F0,
            borderColorArgb = 0xFF0EA5E9,
            titleTextColorArgb = 0xFF0F172A,
            closeButtonColorArgb = 0xFFE81123,
            captionButtonBgArgb = 0xFFE2E8F0,
            supportsSnapLayouts = true,
            spoofWinVersion = "win11"
        );

        companion object {
            fun fromId(raw: String?): WindowsEraTheme =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: WIN11_MICA_DARK
        }
    }

    enum class SnapLayoutChoice(val label: String) {
        LEFT_HALF("Snap Left 50%"),
        RIGHT_HALF("Snap Right 50%"),
        MAXIMIZE("Maximize"),
        CENTER("Center Window")
    }

    private const val PREFS_NAME = "snapvm_era_theme_prefs"
    private const val KEY_ERA_THEME = "selected_windows_era_theme"
    private const val KEY_TASKBAR_SYNC = "taskbar_era_sync_enabled"

    fun loadSelectedEra(context: Context): WindowsEraTheme {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WindowsEraTheme.fromId(prefs.getString(KEY_ERA_THEME, WindowsEraTheme.WIN11_MICA_DARK.id))
    }

    fun saveSelectedEra(context: Context, era: WindowsEraTheme) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ERA_THEME, era.id)
            .apply()
    }

    fun isTaskbarEraSyncEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TASKBAR_SYNC, true)

    fun setTaskbarEraSyncEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_TASKBAR_SYNC, enabled)
            .apply()
    }

    /**
     * Computes WCAG-style relative contrast ratio between title text and primary titlebar stop
     * so unit tests verify every Windows era guarantees crisp readability.
     */
    fun titleContrastRatio(era: WindowsEraTheme): Float {
        val fg = Color(era.titleTextColorArgb).luminance()
        val bg = Color(era.titleGradientColors.first()).luminance()
        val lighter = max(fg, bg)
        val darker = min(fg, bg)
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun EraTitlebarChrome(
        title: String,
        era: WindowsEraTheme,
        isActive: Boolean = true,
        onMinimize: () -> Unit,
        onMaximize: () -> Unit,
        onClose: () -> Unit,
        onSnapLayout: (SnapLayoutChoice) -> Unit = {},
        modifier: Modifier = Modifier
    ) {
        var snapMenuOpen by remember { mutableStateOf(false) }
        val shape = RoundedCornerShape(topStart = era.topCornerRadiusDp.dp, topEnd = era.topCornerRadiusDp.dp)
        val bgBrush = if (isActive) {
            if (era.titleGradientColors.size >= 2) {
                Brush.verticalGradient(era.titleGradientColors.map { Color(it) })
            } else {
                val c = Color(era.titleGradientColors.first())
                Brush.verticalGradient(listOf(c, c))
            }
        } else {
            val c = Color(era.inactiveTitleColor)
            Brush.verticalGradient(listOf(c, c))
        }

        Surface(
            shape = shape,
            color = Color.Transparent,
            border = BorderStroke(era.borderWidthDp.dp, Color(era.borderColorArgb)),
            modifier = modifier
                .fillMaxWidth()
                .clip(shape)
                .testTag("snapvm_era_titlebar_${era.id.lowercase()}")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bgBrush)
                    .height(34.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title.ifBlank { "Windows App" },
                    style = TextStyle(
                        color = Color(era.titleTextColorArgb),
                        fontSize = 13.sp,
                        fontWeight = if (era.eraGroup == "XP") FontWeight.Bold else FontWeight.SemiBold,
                        shadow = if (era.hasTitleShadow) Shadow(Color.Black.copy(alpha = 0.7f), Offset(1f, 1f), 2f) else null
                    ),
                    textAlign = if (era.centerTitle) TextAlign.Center else TextAlign.Start,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                // Minimize
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(if (era.eraGroup == "XP" || era.eraGroup == "11") 4.dp else 0.dp))
                        .background(Color(era.captionButtonBgArgb))
                        .combinedClickable(onClick = onMinimize)
                        .testTag("window_btn_minimize"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = "Minimize window",
                        tint = Color(era.titleTextColorArgb),
                        modifier = Modifier.size(14.dp)
                    )
                }

                // Maximize (long-press opens Windows 11 Snap Layouts popover)
                Box {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(if (era.eraGroup == "XP" || era.eraGroup == "11") 4.dp else 0.dp))
                            .background(Color(era.captionButtonBgArgb))
                            .combinedClickable(
                                onClick = onMaximize,
                                onLongClick = { if (era.supportsSnapLayouts) snapMenuOpen = true }
                            )
                            .testTag("window_btn_maximize"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CropSquare,
                            contentDescription = "Maximize or snap window",
                            tint = Color(era.titleTextColorArgb),
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = snapMenuOpen,
                        onDismissRequest = { snapMenuOpen = false }
                    ) {
                        SnapLayoutChoice.entries.forEach { choice ->
                            DropdownMenuItem(
                                text = { Text(choice.label) },
                                onClick = {
                                    snapMenuOpen = false
                                    onSnapLayout(choice)
                                }
                            )
                        }
                    }
                }

                // Close
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(if (era.eraGroup == "XP" || era.eraGroup == "11") 4.dp else 0.dp))
                        .background(Color(era.closeButtonColorArgb))
                        .combinedClickable(onClick = onClose)
                        .testTag("window_btn_close"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close window",
                        tint = if (era == WindowsEraTheme.XP_CLASSIC || era == WindowsEraTheme.WIN95_CLASSIC) Color.Black else Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}
