package com.ruralerides.snapvm.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

fun SnapVmThemeTokens.cardShape(): RoundedCornerShape = RoundedCornerShape(
    topStart = cardTopCornerRadius,
    topEnd = cardTopCornerRadius,
    bottomStart = cardBottomCornerRadius,
    bottomEnd = cardBottomCornerRadius
)

fun SnapVmThemeTokens.nestedPanelShape(): RoundedCornerShape {
    val radius = when {
        hasWin95Bevel -> 0.dp
        cardTopCornerRadius <= 6.dp -> 4.dp
        else -> (cardTopCornerRadius - 4.dp).coerceAtLeast(4.dp)
    }
    return RoundedCornerShape(radius)
}

fun SnapVmThemeTokens.buttonShape(): RoundedCornerShape = RoundedCornerShape(buttonCornerRadius)

fun Modifier.snapVmSunkenPanel(
    tokens: SnapVmThemeTokens,
    containerColor: Color = tokens.elevatedSurfaceColor.copy(alpha = if (tokens.isAeroGlass) 0.72f else 0.85f)
): Modifier {
    val shape = tokens.nestedPanelShape()
    return this
        .clip(shape)
        .background(containerColor)
        .then(
            if (tokens.hasWin95Bevel) {
                Modifier.drawWithContent {
                    drawContent()
                    val strokePx = 1.dp.toPx()
                    drawLine(tokens.bevelDarkShadowColor, Offset(0f, 0f), Offset(size.width, 0f), strokePx)
                    drawLine(tokens.bevelDarkShadowColor, Offset(0f, 0f), Offset(0f, size.height), strokePx)
                    drawLine(tokens.bevelLightColor, Offset(0f, size.height - strokePx / 2f), Offset(size.width, size.height - strokePx / 2f), strokePx)
                    drawLine(tokens.bevelLightColor, Offset(size.width - strokePx / 2f, 0f), Offset(size.width - strokePx / 2f, size.height), strokePx)
                }
            } else {
                Modifier.border(1.dp, tokens.borderColor.copy(alpha = 0.45f), shape)
            }
        )
}

/**
 * Applies authentic True OS card surface chrome:
 * - Windows 95 Classic: 0.dp corners, #C0C0C0 surface, classic 3D beveled borders (white top/left, #808080/#404040 bottom/right).
 * - Windows XP Luna: 6.dp top / 0.dp bottom corners, #ECE9D8 warm beige surface, crisp Luna blue frame.
 * - Windows 7 Aero Glass: 8.dp translucent frosted glass card, 1.dp white specular inner border, #38BDF8 cyan glass glow + upper sheen.
 * - Windows 11 Fluent (Mica Dark): #2C2C2C elevated card with 1.dp hairline border and 8.dp corners.
 * - macOS Dark: #1E1E1E graphite surface with 10.dp corners and subtle upper edge highlight.
 * - SnapVM Studio: Deep #101720 surface with subtle cyan/emerald glowing border.
 */
fun Modifier.snapVmCardChrome(
    tokens: SnapVmThemeTokens,
    containerColor: Color = tokens.cardContainerColor,
    isHighlighted: Boolean = false,
    isError: Boolean = false
): Modifier {
    val shape = tokens.cardShape()
    val primaryBorderColor = when {
        isError -> Color(0xFFFF5252)
        isHighlighted -> if (tokens.theme == OsVisualTheme.MACOS_AQUA) tokens.primaryAccent.copy(alpha = 0.9f) else tokens.secondaryAccent.copy(alpha = 0.85f)
        else -> tokens.borderColor
    }
    val glowAlpha = if (isHighlighted) 0.45f else 0.24f

    return this
        .clip(shape)
        .background(containerColor)
        .then(
            if (tokens.hasWin95Bevel) {
                Modifier.drawWithContent {
                    drawContent()
                    val strokePx = 1.5.dp.toPx()
                    val insetPx = strokePx
                    // Outer highlight (top & left = white)
                    drawLine(
                        color = tokens.bevelLightColor,
                        start = Offset(0f, 0f),
                        end = Offset(size.width, 0f),
                        strokeWidth = strokePx
                    )
                    drawLine(
                        color = tokens.bevelLightColor,
                        start = Offset(0f, 0f),
                        end = Offset(0f, size.height),
                        strokeWidth = strokePx
                    )
                    // Outer dark shadow (bottom & right = #404040)
                    drawLine(
                        color = tokens.bevelDarkShadowColor,
                        start = Offset(0f, size.height - strokePx / 2f),
                        end = Offset(size.width, size.height - strokePx / 2f),
                        strokeWidth = strokePx
                    )
                    drawLine(
                        color = tokens.bevelDarkShadowColor,
                        start = Offset(size.width - strokePx / 2f, 0f),
                        end = Offset(size.width - strokePx / 2f, size.height),
                        strokeWidth = strokePx
                    )
                    // Inner medium shadow (bottom & right = #808080)
                    drawLine(
                        color = tokens.bevelShadowColor,
                        start = Offset(insetPx, size.height - insetPx - strokePx / 2f),
                        end = Offset(size.width - insetPx, size.height - insetPx - strokePx / 2f),
                        strokeWidth = strokePx
                    )
                    drawLine(
                        color = tokens.bevelShadowColor,
                        start = Offset(size.width - insetPx - strokePx / 2f, insetPx),
                        end = Offset(size.width - insetPx - strokePx / 2f, size.height - insetPx),
                        strokeWidth = strokePx
                    )
                    if (isHighlighted || isError) {
                        drawRect(
                            color = primaryBorderColor,
                            topLeft = Offset(insetPx * 1.5f, insetPx * 1.5f),
                            size = Size(size.width - insetPx * 3f, size.height - insetPx * 3f),
                            style = Stroke(width = 1.dp.toPx())
                        )
                    }
                }
            } else if (tokens.isAeroGlass) {
                Modifier
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.09f),
                                Color.Transparent,
                                tokens.primaryAccent.copy(alpha = 0.05f)
                            )
                        )
                    )
                    .border(width = 1.dp, color = primaryBorderColor, shape = shape)
                    .drawWithContent {
                        drawContent()
                        val cornerPx = tokens.cardTopCornerRadius.toPx()
                        val inset = 1.2.dp.toPx()
                        // Subtle 1.dp white specular inner border
                        drawRoundRect(
                            color = tokens.specularInnerBorderColor,
                            topLeft = Offset(inset, inset),
                            size = Size((size.width - inset * 2f).coerceAtLeast(1f), (size.height - inset * 2f).coerceAtLeast(1f)),
                            cornerRadius = CornerRadius((cornerPx - inset).coerceAtLeast(0f)),
                            style = Stroke(width = 1.dp.toPx())
                        )
                        // Subtle cyan glass glow rim
                        drawRoundRect(
                            color = tokens.glowBorderColor.copy(alpha = glowAlpha),
                            topLeft = Offset(0.5.dp.toPx(), 0.5.dp.toPx()),
                            size = Size((size.width - 1.dp.toPx()).coerceAtLeast(1f), (size.height - 1.dp.toPx()).coerceAtLeast(1f)),
                            cornerRadius = CornerRadius(cornerPx),
                            style = Stroke(width = 2.5.dp.toPx())
                        )
                    }
            } else if (tokens.theme == OsVisualTheme.SNAPVM_CYBER) {
                Modifier
                    .border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                if (isError) Color(0xFFFF5252) else tokens.primaryAccent.copy(alpha = 0.65f),
                                if (isHighlighted) tokens.secondaryAccent.copy(alpha = 0.85f) else tokens.secondaryAccent.copy(alpha = 0.4f)
                            )
                        ),
                        shape = shape
                    )
                    .drawWithContent {
                        drawContent()
                        val cornerPx = tokens.cardTopCornerRadius.toPx()
                        drawRoundRect(
                            color = tokens.glowBorderColor.copy(alpha = glowAlpha),
                            cornerRadius = CornerRadius(cornerPx),
                            style = Stroke(width = 2.2.dp.toPx())
                        )
                    }
            } else if (tokens.theme == OsVisualTheme.MACOS_AQUA) {
                Modifier
                    .border(width = tokens.borderWidth, color = primaryBorderColor, shape = shape)
                    .drawWithContent {
                        drawContent()
                        val inset = 1.dp.toPx()
                        drawLine(
                            color = tokens.specularInnerBorderColor,
                            start = Offset(tokens.cardTopCornerRadius.toPx(), inset),
                            end = Offset((size.width - tokens.cardTopCornerRadius.toPx()).coerceAtLeast(inset), inset),
                            strokeWidth = 0.8.dp.toPx()
                        )
                    }
            } else {
                Modifier.border(width = tokens.borderWidth, color = primaryBorderColor, shape = shape)
            }
        )
}

@Composable
fun SnapVmWindowHeaderStrip(
    title: String,
    tokens: SnapVmThemeTokens,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    when (tokens.theme) {
        OsVisualTheme.WINDOWS_95_CLASSIC -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .background(Brush.horizontalGradient(tokens.headerGradientColors))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.onHeaderText,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Win95CaptionButton("_")
                    Win95CaptionButton("□")
                    Spacer(modifier = Modifier.width(2.dp))
                    Win95CaptionButton("×")
                }
            }
        }

        OsVisualTheme.WINDOWS_XP_LUNA -> {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF3D95FF),
                                Color(0xFF0054E3),
                                Color(0xFF0042CC)
                            )
                        )
                    )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .background(Color.White.copy(alpha = 0.48f))
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.onHeaderText,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.9f),
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(end = 4.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Brush.verticalGradient(listOf(Color(0xFF4C9DFE), Color(0xFF0048CC))))
                                .border(0.8.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(3.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(modifier = Modifier.padding(top = 4.dp).size(width = 6.dp, height = 1.5.dp).background(Color.White))
                        }
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Brush.verticalGradient(listOf(Color(0xFF4C9DFE), Color(0xFF0048CC))))
                                .border(0.8.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(3.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(modifier = Modifier.size(7.dp).border(1.2.dp, Color.White))
                        }
                        // Iconic glossy red XP Close square
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Brush.verticalGradient(listOf(Color(0xFFF37A65), Color(0xFFD93B25))))
                                .border(1.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(3.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "×",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
        }

        OsVisualTheme.WINDOWS_7_AERO -> {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(tokens.headerGradientColors))
            ) {
                // Upper Aero glass specular gleam
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.White.copy(alpha = 0.36f), Color.White.copy(alpha = 0.04f))
                            )
                        )
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFA8DCFF))
                                .border(0.8.dp, Color.White.copy(alpha = 0.8f), CircleShape)
                        )
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.onHeaderText,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFE8F4FD),
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(end = 6.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(18.dp)
                                .height(14.dp)
                                .clip(RoundedCornerShape(bottomStart = 3.dp))
                                .background(Color.White.copy(alpha = 0.24f))
                                .border(0.6.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(bottomStart = 3.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(modifier = Modifier.size(width = 6.dp, height = 1.5.dp).background(Color.White))
                        }
                        Box(
                            modifier = Modifier
                                .width(18.dp)
                                .height(14.dp)
                                .background(Color.White.copy(alpha = 0.24f))
                                .border(0.6.dp, Color.White.copy(alpha = 0.5f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(modifier = Modifier.size(6.dp).border(1.dp, Color.White))
                        }
                        // Iconic Aero crimson glass close pill
                        Box(
                            modifier = Modifier
                                .width(26.dp)
                                .height(14.dp)
                                .clip(RoundedCornerShape(bottomEnd = 3.dp))
                                .background(Brush.verticalGradient(listOf(Color(0xFFE35B4D), Color(0xFFB51F16))))
                                .border(0.8.dp, Color.White.copy(alpha = 0.72f), RoundedCornerShape(bottomEnd = 3.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "×",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        OsVisualTheme.WINDOWS_81_METRO -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .background(tokens.headerSolidColor)
                    .padding(start = 10.dp, end = 0.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.onHeaderText,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(vertical = 6.dp)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textMutedColorOrSecondary(),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                    Box(
                        modifier = Modifier.size(width = 22.dp, height = 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(modifier = Modifier.size(width = 7.dp, height = 1.2.dp).background(Win81TextBlack))
                    }
                    Box(
                        modifier = Modifier.size(width = 22.dp, height = 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(modifier = Modifier.size(7.dp).border(1.1.dp, Win81TextBlack))
                    }
                    Box(
                        modifier = Modifier
                            .size(width = 28.dp, height = 20.dp)
                            .background(Win81CloseRed),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "×",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        OsVisualTheme.WINDOWS_10_FLUENT -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .background(Win10Background)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(12.dp)
                            .background(Win10Primary)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = Win10PrimaryLight,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Text(text = "─", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                    Text(text = "□", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                    Text(text = "×", style = MaterialTheme.typography.labelSmall, color = tokens.textPrimary)
                }
            }
        }

        OsVisualTheme.WINDOWS_11_FLUENT -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .background(Color(0xFF27272A))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(12.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(tokens.primaryAccent)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.primaryAccent,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        OsVisualTheme.MACOS_AQUA -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .background(tokens.elevatedSurfaceColor)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MacTrafficLightDots()
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = subtitle ?: title,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        OsVisualTheme.UBUNTU_YARU -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .background(tokens.headerSolidColor)
                    .padding(horizontal = 14.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(tokens.primaryAccent))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.primaryAccent,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        OsVisualTheme.KALI_MATRIX -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .background(tokens.headerSolidColor)
                    .padding(horizontal = 14.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = tokens.secondaryAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        OsVisualTheme.SNAPVM_CYBER -> Unit
    }
}

@Composable
fun MacTrafficLightDots(
    dotSize: Dp = 9.dp,
    modifier: Modifier = Modifier
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
    ) {
        Box(modifier = Modifier.size(dotSize).clip(CircleShape).background(Color(0xFFFF5F57)))
        Box(modifier = Modifier.size(dotSize).clip(CircleShape).background(Color(0xFFFEBC2E)))
        Box(modifier = Modifier.size(dotSize).clip(CircleShape).background(Color(0xFF28C840)))
    }
}

@Composable
private fun Win95CaptionButton(glyph: String) {
    Box(
        modifier = Modifier
            .size(16.dp)
            .background(Win95Surface)
            .drawWithContent {
                drawContent()
                val s = 1.dp.toPx()
                drawLine(Win95HighlightWhite, Offset(0f, 0f), Offset(size.width, 0f), s)
                drawLine(Win95HighlightWhite, Offset(0f, 0f), Offset(0f, size.height), s)
                drawLine(Win95DarkShadow, Offset(0f, size.height - s / 2f), Offset(size.width, size.height - s / 2f), s)
                drawLine(Win95DarkShadow, Offset(size.width - s / 2f, 0f), Offset(size.width - s / 2f, size.height), s)
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = glyph,
            style = MaterialTheme.typography.labelSmall,
            color = Win95TextBlack,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun snapVmPrimaryButtonColors(tokens: SnapVmThemeTokens): ButtonColors {
    return ButtonDefaults.buttonColors(
        containerColor = tokens.primaryActionContainer,
        contentColor = tokens.primaryActionContent
    )
}

@Composable
fun snapVmTonalButtonColors(tokens: SnapVmThemeTokens): ButtonColors {
    return ButtonDefaults.filledTonalButtonColors(
        containerColor = tokens.tonalActionContainer,
        contentColor = tokens.tonalActionContent
    )
}

@Composable
fun snapVmFilterChipColors(tokens: SnapVmThemeTokens): SelectableChipColors {
    return FilterChipDefaults.filterChipColors(
        selectedContainerColor = tokens.chipSelectedContainerColor,
        selectedLabelColor = tokens.chipSelectedLabelColor,
        selectedLeadingIconColor = tokens.chipSelectedLabelColor,
        containerColor = tokens.chipUnselectedContainerColor,
        labelColor = tokens.textPrimary,
        iconColor = tokens.textSecondary
    )
}

fun snapVmFilterChipBorder(tokens: SnapVmThemeTokens, selected: Boolean): BorderStroke {
    return BorderStroke(
        width = if (selected || tokens.hasWin95Bevel) 1.dp else 0.8.dp,
        color = when {
            selected -> tokens.primaryAccent
            tokens.hasWin95Bevel -> tokens.bevelDarkShadowColor
            else -> tokens.borderColor.copy(alpha = 0.7f)
        }
    )
}

@Composable
fun snapVmSwitchColors(tokens: SnapVmThemeTokens): SwitchColors {
    return SwitchDefaults.colors(
        checkedThumbColor = tokens.switchCheckedThumbColor,
        checkedTrackColor = tokens.switchCheckedTrackColor,
        checkedBorderColor = tokens.switchCheckedTrackColor,
        uncheckedThumbColor = tokens.textSecondary,
        uncheckedTrackColor = tokens.elevatedSurfaceColor,
        uncheckedBorderColor = tokens.borderColor
    )
}

fun snapVmButtonContentPadding(): PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 10.dp)

private fun SnapVmThemeTokens.textMutedColorOrSecondary(): Color = textSecondary
