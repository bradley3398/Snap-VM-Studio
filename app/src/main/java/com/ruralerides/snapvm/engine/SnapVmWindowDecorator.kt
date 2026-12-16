package com.ruralerides.snapvm.engine

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ViewQuilt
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
            displayName = "Windows 95/98 Classic",
            topCornerRadiusDp = 0,
            borderWidthDp = 2,
            titleGradientColors = listOf(0xFF000080, 0xFF1084D0),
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
            titleGradientColors = listOf(0xFF0054E3, 0xFF3D95FF, 0xFF0042CC),
            inactiveTitleColor = 0xFF7A96DF,
            borderColorArgb = 0xFF0831D9,
            titleTextColorArgb = 0xFFFFFFFF,
            closeButtonColorArgb = 0xFFE84D28,
            captionButtonBgArgb = 0xFF2B73EC,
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
            closeButtonColorArgb = 0xFFE84D28,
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
            closeButtonColorArgb = 0xFFE84D28,
            captionButtonBgArgb = 0xFFA3A8BD,
            spoofWinVersion = "winxp"
        ),
        XP_CLASSIC(
            id = "XP_CLASSIC",
            eraGroup = "XP",
            displayName = "Windows XP/2000 Classic",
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
            titleGradientColors = listOf(0xDDAED8FA, 0xCC68ACE6, 0xCC4B8ED2),
            inactiveTitleColor = 0xAA9CC4EA,
            borderColorArgb = 0xDDE8F4FD,
            titleTextColorArgb = 0xFF0F1B29,
            closeButtonColorArgb = 0xFFE04338,
            captionButtonBgArgb = 0x55FFFFFF,
            isGlassAero = true,
            hasTitleShadow = true,
            spoofWinVersion = "win7"
        ),
        WIN81_METRO(
            id = "WIN81_METRO",
            eraGroup = "8.1",
            displayName = "Windows 8.1 Metro (Amber)",
            topCornerRadiusDp = 0,
            borderWidthDp = 2,
            titleGradientColors = listOf(0xFFDFAC4C, 0xFFDFAC4C),
            inactiveTitleColor = 0xFFEBEBEB,
            borderColorArgb = 0xFFDFAC4C,
            titleTextColorArgb = 0xFF14110B,
            closeButtonColorArgb = 0xFFC75050,
            captionButtonBgArgb = 0xFFDFAC4C,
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
        val isClassicHorizontal = era == WindowsEraTheme.WIN95_CLASSIC || era == WindowsEraTheme.XP_CLASSIC
        val bgBrush = if (isActive) {
            if (isClassicHorizontal && era.titleGradientColors.size >= 2) {
                Brush.horizontalGradient(era.titleGradientColors.map { Color(it) })
            } else if (era.titleGradientColors.size >= 2) {
                Brush.verticalGradient(era.titleGradientColors.map { Color(it) })
            } else {
                val c = Color(era.titleGradientColors.first())
                Brush.verticalGradient(listOf(c, c))
            }
        } else {
            val c = Color(era.inactiveTitleColor)
            Brush.verticalGradient(listOf(c, c))
        }

        val titlebarHeight = when (era.eraGroup) {
            "95" -> 26.dp
            "XP" -> if (era == WindowsEraTheme.XP_CLASSIC) 26.dp else 30.dp
            "Vista", "7" -> 32.dp
            "8.1" -> 30.dp
            "10" -> 32.dp
            "11" -> 36.dp
            else -> 32.dp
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
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bgBrush)
                    .height(titlebarHeight)
            ) {
                // Period-accurate specular sheen for Aero and Luna
                if (isActive && era.isGlassAero) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(titlebarHeight / 2)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.White.copy(alpha = 0.44f), Color.White.copy(alpha = 0.06f))
                                )
                            )
                    )
                } else if (isActive && era.eraGroup == "XP" && era != WindowsEraTheme.XP_CLASSIC) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(Color.White.copy(alpha = 0.45f))
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = if (era.eraGroup == "10" || era.eraGroup == "11" || era.eraGroup == "7") 8.dp else 6.dp, end = 0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Left side: Window Icon + Title
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Era-appropriate window icon
                        if (!era.centerTitle) {
                            Icon(
                                imageVector = when (era.eraGroup) {
                                    "95" -> Icons.Default.DesktopWindows
                                    "XP" -> Icons.Default.Apps
                                    "Vista", "7" -> Icons.Default.ViewQuilt
                                    else -> Icons.Default.DesktopWindows
                                },
                                contentDescription = null,
                                tint = when {
                                    era.eraGroup == "95" || era == WindowsEraTheme.XP_CLASSIC -> Color(0xFF8CD5FF)
                                    era.eraGroup == "XP" -> Color(0xFFFFD700)
                                    era == WindowsEraTheme.WIN7_AERO -> Color(0xFF1F6CC4)
                                    era.eraGroup == "Vista" -> Color(0xFF80D8FF)
                                    else -> Color(era.titleTextColorArgb)
                                },
                                modifier = Modifier.size(if (era.eraGroup == "95" || era == WindowsEraTheme.XP_CLASSIC) 14.dp else 16.dp)
                            )
                        }

                        Text(
                            text = title.ifBlank { "Windows App" },
                            style = TextStyle(
                                color = Color(era.titleTextColorArgb),
                                fontSize = if (era.eraGroup == "95" || era == WindowsEraTheme.XP_CLASSIC) 12.sp else 13.sp,
                                fontWeight = when (era.eraGroup) {
                                    "95", "XP" -> FontWeight.Bold
                                    "10", "8.1" -> FontWeight.Medium
                                    else -> FontWeight.SemiBold
                                },
                                shadow = if (era.hasTitleShadow) {
                                    if (era == WindowsEraTheme.WIN7_AERO) {
                                        Shadow(Color.White.copy(alpha = 0.85f), Offset(0f, 0f), 4f)
                                    } else {
                                        Shadow(Color.Black.copy(alpha = 0.75f), Offset(1f, 1f), 2f)
                                    }
                                } else null
                            ),
                            textAlign = if (era.centerTitle) TextAlign.Center else TextAlign.Start,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (era.centerTitle) Modifier.fillMaxWidth() else Modifier
                        )
                    }

                    // Right side: Period-accurate Caption Buttons
                    when (era.eraGroup) {
                        "95" -> Classic3DCaptionButtons(onMinimize, onMaximize, onClose)
                        "XP" -> if (era == WindowsEraTheme.XP_CLASSIC) {
                            Classic3DCaptionButtons(onMinimize, onMaximize, onClose, faceColor = 0xFFD4D0C8)
                        } else {
                            LunaCaptionButtons(era, onMinimize, onMaximize, onClose)
                        }
                        "Vista", "7" -> AeroCaptionButtons(onMinimize, onMaximize, onClose)
                        "8.1" -> Windows81CaptionButtons(era, onMinimize, onMaximize, onClose)
                        "10" -> Windows10CaptionButtons(era, onMinimize, onMaximize, onClose)
                        else -> Windows11CaptionButtons(
                            era = era,
                            snapMenuOpen = snapMenuOpen,
                            onToggleSnapMenu = { snapMenuOpen = it },
                            onMinimize = onMinimize,
                            onMaximize = onMaximize,
                            onClose = onClose,
                            onSnapLayout = onSnapLayout
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun Classic3DCaptionButtons(
        onMinimize: () -> Unit,
        onMaximize: () -> Unit,
        onClose: () -> Unit,
        faceColor: Long = 0xFFC0C0C0
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(end = 4.dp)
        ) {
            ClassicBeveledButton(onClick = onMinimize, testTag = "window_btn_minimize", faceColor = faceColor) {
                Box(
                    modifier = Modifier
                        .padding(top = 5.dp)
                        .size(width = 7.dp, height = 2.dp)
                        .background(Color.Black)
                )
            }
            ClassicBeveledButton(onClick = onMaximize, testTag = "window_btn_maximize", faceColor = faceColor) {
                Canvas(modifier = Modifier.size(9.dp)) {
                    drawRect(color = Color.Black, size = this.size, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f))
                    drawRect(color = Color.Black, size = androidx.compose.ui.geometry.Size(this.size.width, 2.5f))
                }
            }
            ClassicBeveledButton(onClick = onClose, testTag = "window_btn_close", faceColor = faceColor) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close window",
                    tint = Color.Black,
                    modifier = Modifier.size(11.dp)
                )
            }
        }
    }

    @Composable
    private fun ClassicBeveledButton(
        onClick: () -> Unit,
        testTag: String,
        faceColor: Long = 0xFFC0C0C0,
        content: @Composable () -> Unit
    ) {
        Box(
            modifier = Modifier
                .size(width = 16.dp, height = 14.dp)
                .clickable(onClick = onClick)
                .testTag(testTag)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = this.size.width
                val h = this.size.height
                // 3D face
                drawRect(color = Color(faceColor), size = this.size)
                // Top & Left Highlight (White)
                drawLine(color = Color.White, start = Offset(0f, 0f), end = Offset(w, 0f), strokeWidth = 2f)
                drawLine(color = Color.White, start = Offset(0f, 0f), end = Offset(0f, h), strokeWidth = 2f)
                // Bottom & Right Outer Shadow (Black)
                drawLine(color = Color.Black, start = Offset(0f, h - 1f), end = Offset(w, h - 1f), strokeWidth = 2f)
                drawLine(color = Color.Black, start = Offset(w - 1f, 0f), end = Offset(w - 1f, h), strokeWidth = 2f)
                // Bottom & Right Inner Shadow (Dark Gray)
                drawLine(color = Color(0xFF808080), start = Offset(1f, h - 2f), end = Offset(w - 1f, h - 2f), strokeWidth = 1.5f)
                drawLine(color = Color(0xFF808080), start = Offset(w - 2f, 1f), end = Offset(w - 2f, h - 1f), strokeWidth = 1.5f)
            }
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                content()
            }
        }
    }

    @Composable
    private fun LunaCaptionButtons(
        era: WindowsEraTheme,
        onMinimize: () -> Unit,
        onMaximize: () -> Unit,
        onClose: () -> Unit
    ) {
        val btnGrad = when (era) {
            WindowsEraTheme.XP_LUNA_OLIVE -> listOf(Color(0xFFA4BA67), Color(0xFF55721C))
            WindowsEraTheme.XP_LUNA_SILVER -> listOf(Color(0xFFD6DAE5), Color(0xFF898F9F))
            else -> listOf(Color(0xFF4C9DFE), Color(0xFF0050E0), Color(0xFF0038B0))
        }
        val closeGrad = listOf(Color(0xFFF25A41), Color(0xFFD83018), Color(0xFFA01E0A))

        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(end = 6.dp)
        ) {
            // Minimize Pill
            Box(
                modifier = Modifier
                    .size(21.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Brush.verticalGradient(btnGrad))
                    .border(1.dp, Color.White.copy(alpha = 0.65f), RoundedCornerShape(3.dp))
                    .clickable(onClick = onMinimize)
                    .testTag("window_btn_minimize")
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.White.copy(alpha = 0.5f))
                )
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(modifier = Modifier.size(width = 8.dp, height = 2.dp).background(Color.White))
                }
            }

            // Maximize Pill
            Box(
                modifier = Modifier
                    .size(21.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Brush.verticalGradient(btnGrad))
                    .border(1.dp, Color.White.copy(alpha = 0.65f), RoundedCornerShape(3.dp))
                    .clickable(onClick = onMaximize)
                    .testTag("window_btn_maximize")
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.White.copy(alpha = 0.5f))
                )
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.size(9.dp)) {
                        drawRect(color = Color.White, size = this.size, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f))
                        drawRect(color = Color.White, size = androidx.compose.ui.geometry.Size(this.size.width, 2.5f))
                    }
                }
            }

            // Close Pill (Iconic Crimson)
            Box(
                modifier = Modifier
                    .size(width = 23.dp, height = 21.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Brush.verticalGradient(closeGrad))
                    .border(1.dp, Color.White.copy(alpha = 0.75f), RoundedCornerShape(3.dp))
                    .clickable(onClick = onClose)
                    .testTag("window_btn_close")
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.White.copy(alpha = 0.6f))
                )
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close window",
                        tint = Color.White,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }

    @Composable
    private fun AeroCaptionButtons(
        onMinimize: () -> Unit,
        onMaximize: () -> Unit,
        onClose: () -> Unit
    ) {
        Row(
            modifier = Modifier.padding(end = 0.dp),
            horizontalArrangement = Arrangement.spacedBy(1.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .size(width = 30.dp, height = 22.dp)
                    .clip(RoundedCornerShape(bottomStart = 3.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0.08f))
                        )
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(bottomStart = 3.dp))
                    .clickable(onClick = onMinimize)
                    .testTag("window_btn_minimize"),
                contentAlignment = Alignment.Center
            ) {
                Box(modifier = Modifier.size(width = 10.dp, height = 2.dp).background(Color.White))
            }
            Box(
                modifier = Modifier
                    .size(width = 30.dp, height = 22.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0.08f))
                        )
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.4f))
                    .clickable(onClick = onMaximize)
                    .testTag("window_btn_maximize"),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(10.dp)) {
                    drawRect(color = Color.White, size = this.size, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6f))
                    drawRect(color = Color.White, size = androidx.compose.ui.geometry.Size(this.size.width, 2.5f))
                }
            }
            Box(
                modifier = Modifier
                    .size(width = 48.dp, height = 22.dp)
                    .clip(RoundedCornerShape(bottomEnd = 3.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFFE53935), Color(0xFFC62828), Color(0xFF8E0000))
                        )
                    )
                    .border(1.dp, Color(0xFFFF8A80).copy(alpha = 0.7f), RoundedCornerShape(bottomEnd = 3.dp))
                    .clickable(onClick = onClose)
                    .testTag("window_btn_close"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(Color(0xFFFFD54F).copy(alpha = 0.75f))
                        .align(Alignment.TopCenter)
                )
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close window",
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }

    @Composable
    private fun Windows81CaptionButtons(
        era: WindowsEraTheme,
        onMinimize: () -> Unit,
        onMaximize: () -> Unit,
        onClose: () -> Unit
    ) {
        val fgColor = Color(era.titleTextColorArgb)
        Row(
            verticalAlignment = Alignment.Top,
            modifier = Modifier
                .height(30.dp)
                .padding(end = 4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = 30.dp, height = 22.dp)
                    .clickable(onClick = onMinimize)
                    .testTag("window_btn_minimize"),
                contentAlignment = Alignment.Center
            ) {
                Box(modifier = Modifier.size(width = 9.dp, height = 1.5.dp).background(fgColor))
            }
            Box(
                modifier = Modifier
                    .size(width = 30.dp, height = 22.dp)
                    .clickable(onClick = onMaximize)
                    .testTag("window_btn_maximize"),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(9.dp)) {
                    drawRect(color = fgColor, size = this.size, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.4f))
                    drawRect(color = fgColor, size = androidx.compose.ui.geometry.Size(this.size.width, 2.2f))
                }
            }
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 22.dp)
                    .background(Color(era.closeButtonColorArgb))
                    .clickable(onClick = onClose)
                    .testTag("window_btn_close"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close window",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }

    @Composable
    private fun Windows10CaptionButtons(
        era: WindowsEraTheme,
        onMinimize: () -> Unit,
        onMaximize: () -> Unit,
        onClose: () -> Unit
    ) {
        val fgColor = Color(era.titleTextColorArgb)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(32.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = 46.dp, height = 32.dp)
                    .clickable(onClick = onMinimize)
                    .testTag("window_btn_minimize"),
                contentAlignment = Alignment.Center
            ) {
                Box(modifier = Modifier.size(width = 10.dp, height = 1.dp).background(fgColor))
            }
            Box(
                modifier = Modifier
                    .size(width = 46.dp, height = 32.dp)
                    .clickable(onClick = onMaximize)
                    .testTag("window_btn_maximize"),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(10.dp)) {
                    drawRect(color = fgColor, size = this.size, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2f))
                }
            }
            Box(
                modifier = Modifier
                    .size(width = 48.dp, height = 32.dp)
                    .background(Color(0xFFE81123))
                    .clickable(onClick = onClose)
                    .testTag("window_btn_close"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close window",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun Windows11CaptionButtons(
        era: WindowsEraTheme,
        snapMenuOpen: Boolean,
        onToggleSnapMenu: (Boolean) -> Unit,
        onMinimize: () -> Unit,
        onMaximize: () -> Unit,
        onClose: () -> Unit,
        onSnapLayout: (SnapLayoutChoice) -> Unit
    ) {
        val fgColor = Color(era.titleTextColorArgb)
        val isDark = era == WindowsEraTheme.WIN11_MICA_DARK
        val btnBg = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)

        Row(
            modifier = Modifier.padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = 40.dp, height = 28.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(btnBg)
                    .clickable(onClick = onMinimize)
                    .testTag("window_btn_minimize"),
                contentAlignment = Alignment.Center
            ) {
                Box(modifier = Modifier.size(width = 10.dp, height = 1.2.dp).background(fgColor))
            }

            Box {
                Box(
                    modifier = Modifier
                        .size(width = 40.dp, height = 28.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(btnBg)
                        .combinedClickable(
                            onClick = onMaximize,
                            onLongClick = { onToggleSnapMenu(true) }
                        )
                        .testTag("window_btn_maximize"),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(10.dp)) {
                        drawRect(color = fgColor, size = this.size, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2f))
                    }
                }
                DropdownMenu(
                    expanded = snapMenuOpen,
                    onDismissRequest = { onToggleSnapMenu(false) }
                ) {
                    SnapLayoutChoice.entries.forEach { choice ->
                        DropdownMenuItem(
                            text = { Text(choice.label) },
                            onClick = {
                                onToggleSnapMenu(false)
                                onSnapLayout(choice)
                            }
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 28.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFFC42B1C))
                    .clickable(onClick = onClose)
                    .testTag("window_btn_close"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close window",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }
}
