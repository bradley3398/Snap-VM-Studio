package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.OsVisualTheme
import com.ruralerides.snapvm.ui.theme.SnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.colorSchemeForOsTheme
import com.ruralerides.snapvm.ui.theme.themeTokensFor
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Shared custom-themed ecosystem logo catalog for SnapVM Studio.
 * Every emblem renders via crisp resolution-independent Compose Canvas geometry
 * and dynamically adapts to the active [OsVisualTheme] / [MaterialTheme.colorScheme].
 */
enum class SnapEcosystemLogoKind(
    val id: String,
    val displayName: String,
    val shortBadge: String,
    val isDistro: Boolean = false
) {
    SNAPVM_STUDIO("snapvm_studio", "SnapVM Studio", "SnapVM", isDistro = false),
    LINUX("linux", "Linux", "Linux", isDistro = false),
    WINE("wine", "Wine / Proton", "Wine", isDistro = false),
    QEMU("qemu", "QEMU Hypervisor", "QEMU", isDistro = false),
    WINDOWS("windows", "Windows", "Win", isDistro = false),
    UBUNTU("ubuntu", "Ubuntu", "Ubuntu", isDistro = true),
    DEBIAN("debian", "Debian", "Debian", isDistro = true),
    ALPINE("alpine", "Alpine Linux", "Alpine", isDistro = true),
    ARCH("arch", "Arch Linux", "Arch", isDistro = true),
    FEDORA("fedora", "Fedora", "Fedora", isDistro = true),
    KALI("kali", "Kali Linux", "Kali", isDistro = true),
    VOID("void", "Void Linux", "Void", isDistro = true),
    CUSTOM_LINUX("custom_linux", "Custom Linux", "Rootfs", isDistro = true);

    companion object {
        val coreEngineLogos: List<SnapEcosystemLogoKind> = listOf(LINUX, WINE, QEMU, WINDOWS)
        val distroOrbitLogos: List<SnapEcosystemLogoKind> = listOf(UBUNTU, DEBIAN, ALPINE, ARCH, FEDORA, KALI, VOID)

        fun forDistroId(distroId: String?): SnapEcosystemLogoKind {
            val low = distroId.orEmpty().trim().lowercase(Locale.ROOT)
            return when {
                low.contains("ubuntu") -> UBUNTU
                low.contains("debian") -> DEBIAN
                low.contains("alpine") -> ALPINE
                low.contains("arch") -> ARCH
                low.contains("fedora") -> FEDORA
                low.contains("kali") -> KALI
                low.contains("void") -> VOID
                low.contains("custom") -> CUSTOM_LINUX
                else -> LINUX
            }
        }

        fun forVm(
            osFamily: String?,
            name: String?,
            engineType: String?
        ): SnapEcosystemLogoKind {
            val engine = engineType.orEmpty().uppercase(Locale.ROOT)
            if (engine == VirtualizationEngineType.FEX_WINE_DXVK || engine == VirtualizationEngineType.BOX64_FEX) {
                return WINE
            }
            val combined = "${osFamily.orEmpty()} ${name.orEmpty()}".lowercase(Locale.ROOT)
            return when {
                combined.contains("ubuntu") -> UBUNTU
                combined.contains("debian") -> DEBIAN
                combined.contains("alpine") -> ALPINE
                combined.contains("arch") -> ARCH
                combined.contains("fedora") -> FEDORA
                combined.contains("kali") -> KALI
                combined.contains("void") -> VOID
                combined.contains("wine") || combined.contains("proton") -> WINE
                combined.contains("windows") || combined.contains("win11") || combined.contains("win10") ||
                    combined.contains("win7") || combined.contains("winxp") -> WINDOWS
                combined.contains("linux") || combined.contains("microdroid") -> LINUX
                else -> QEMU
            }
        }

        fun forEngineName(engineIdOrName: String?): SnapEcosystemLogoKind {
            val low = engineIdOrName.orEmpty().lowercase(Locale.ROOT)
            return when {
                low.contains("wine") || low.contains("proton") || low.contains("box64") || low.contains("fex") -> WINE
                low.contains("linux") || low.contains("proot") || low.contains("snaplinux") -> LINUX
                low.contains("windows") -> WINDOWS
                low.contains("qemu") || low.contains("avf") || low.contains("crosvm") || low.contains("bochs") -> QEMU
                else -> SNAPVM_STUDIO
            }
        }

        fun forSessionEngine(engine: SnapDisplayPortPool.EngineKind, title: String? = null): SnapEcosystemLogoKind = when (engine) {
            SnapDisplayPortPool.EngineKind.QEMU -> QEMU
            SnapDisplayPortPool.EngineKind.WINE -> WINE
            SnapDisplayPortPool.EngineKind.LINUX -> {
                if (!title.isNullOrBlank()) {
                    val distro = forDistroId(title)
                    if (distro != CUSTOM_LINUX) distro else LINUX
                } else {
                    LINUX
                }
            }
        }
    }
}

/**
 * Resolved theme-reactive palette driving all SnapVM ecosystem emblems.
 * Changing [OsVisualTheme] immediately shifts primary, secondary, tertiary, surface, and glow colors.
 */
@Immutable
data class SnapLogoPalette(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val onSurface: Color,
    val glow: Color,
    val isLightSurface: Boolean
) {
    val border: Color
        get() = glow.copy(alpha = 0.42f)
}

/**
 * Pure deterministic palette resolver for [SnapEcosystemLogo], testable without Android UI inflation.
 */
fun resolveSnapLogoPalette(
    colorScheme: ColorScheme,
    tokens: SnapVmThemeTokens
): SnapLogoPalette {
    val glowBase = when {
        tokens.glowBorderColor.alpha > 0.05f -> tokens.glowBorderColor
        tokens.isLightSurface -> colorScheme.primary.copy(alpha = 0.28f)
        else -> colorScheme.primary.copy(alpha = 0.45f)
    }
    return SnapLogoPalette(
        primary = colorScheme.primary,
        secondary = colorScheme.secondary,
        tertiary = colorScheme.tertiary,
        surface = tokens.cardContainerColor,
        surfaceVariant = colorScheme.surfaceVariant,
        onSurface = colorScheme.onSurface,
        glow = glowBase,
        isLightSurface = tokens.isLightSurface
    )
}

/**
 * Pure helper resolving a [SnapLogoPalette] directly from an [OsVisualTheme] preset.
 */
fun resolveSnapLogoPaletteForTheme(osTheme: OsVisualTheme): SnapLogoPalette =
    resolveSnapLogoPalette(colorSchemeForOsTheme(osTheme), themeTokensFor(osTheme))

/**
 * Resolves the primary foreground tint used for a specific [SnapEcosystemLogoKind] under [palette].
 * Ensures distinct visual rhythm across engines and distros while staying 100% locked to the active theme.
 */
fun primaryTintForLogo(kind: SnapEcosystemLogoKind, palette: SnapLogoPalette): Color = when (kind) {
    SnapEcosystemLogoKind.SNAPVM_STUDIO -> palette.primary
    SnapEcosystemLogoKind.QEMU -> palette.primary
    SnapEcosystemLogoKind.WINE -> palette.tertiary
    SnapEcosystemLogoKind.LINUX -> palette.secondary
    SnapEcosystemLogoKind.WINDOWS -> palette.primary
    SnapEcosystemLogoKind.UBUNTU -> palette.primary
    SnapEcosystemLogoKind.DEBIAN -> palette.tertiary
    SnapEcosystemLogoKind.ALPINE -> palette.secondary
    SnapEcosystemLogoKind.ARCH -> palette.primary
    SnapEcosystemLogoKind.FEDORA -> palette.tertiary
    SnapEcosystemLogoKind.KALI -> palette.secondary
    SnapEcosystemLogoKind.VOID -> palette.secondary
    SnapEcosystemLogoKind.CUSTOM_LINUX -> palette.tertiary
}

@Composable
fun resolveSnapLogoPalette(): SnapLogoPalette = resolveSnapLogoPalette(
    colorScheme = MaterialTheme.colorScheme,
    tokens = LocalSnapVmThemeTokens.current
)

enum class SnapLogoContainerStyle {
    NONE,
    CIRCLE_GLOW,
    ROUNDED_BADGE
}

typealias SnapLogoBadgeStyle = SnapLogoContainerStyle

/**
 * Resolution-independent Compose vector/Canvas logo automatically tinted with the active app theme.
 */
@Composable
fun SnapEcosystemLogo(
    kind: SnapEcosystemLogoKind,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    containerStyle: SnapLogoContainerStyle = SnapLogoContainerStyle.NONE,
    paletteOverride: SnapLogoPalette? = null,
    contentDescription: String? = kind.displayName,
    style: SnapLogoContainerStyle? = null,
    palette: SnapLogoPalette? = null
) {
    val effectiveStyle = style ?: containerStyle
    val resolvedPalette = palette ?: paletteOverride ?: resolveSnapLogoPalette(
        colorScheme = MaterialTheme.colorScheme,
        tokens = LocalSnapVmThemeTokens.current
    )
    val accent = primaryTintForLogo(kind, resolvedPalette)
    val semanticModifier = if (contentDescription != null) {
        Modifier.semantics {
            this.contentDescription = contentDescription
            this.role = Role.Image
        }
    } else {
        Modifier
    }

    when (effectiveStyle) {
        SnapLogoContainerStyle.NONE -> {
            Canvas(
                modifier = modifier
                    .size(size)
                    .then(semanticModifier)
                    .testTag("snap_logo_${kind.id}")
            ) {
                drawEcosystemLogo(kind, resolvedPalette)
            }
        }
        SnapLogoContainerStyle.CIRCLE_GLOW -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                accent.copy(alpha = if (resolvedPalette.isLightSurface) 0.18f else 0.28f),
                                resolvedPalette.surface.copy(alpha = if (resolvedPalette.isLightSurface) 0.94f else 0.88f)
                            )
                        )
                    )
                    .border(
                        width = 1.25.dp,
                        brush = Brush.linearGradient(listOf(accent.copy(alpha = 0.85f), resolvedPalette.glow)),
                        shape = CircleShape
                    )
                    .then(semanticModifier)
                    .testTag("snap_logo_${kind.id}"),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(size * 0.62f)) {
                    drawEcosystemLogo(kind, resolvedPalette)
                }
            }
        }
        SnapLogoContainerStyle.ROUNDED_BADGE -> {
            val shape = RoundedCornerShape((size.value * 0.28f).dp)
            Box(
                modifier = modifier
                    .size(size)
                    .clip(shape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                accent.copy(alpha = if (resolvedPalette.isLightSurface) 0.16f else 0.22f),
                                resolvedPalette.secondary.copy(alpha = if (resolvedPalette.isLightSurface) 0.12f else 0.14f)
                            )
                        )
                    )
                    .border(1.dp, accent.copy(alpha = 0.55f), shape)
                    .then(semanticModifier)
                    .testTag("snap_logo_${kind.id}"),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(size * 0.66f)) {
                    drawEcosystemLogo(kind, resolvedPalette)
                }
            }
        }
    }
}

/**
 * Compact status/engine badge combining a theme-reactive [SnapEcosystemLogo] and crisp label.
 */
@Composable
fun SnapEcosystemBadgePill(
    kind: SnapEcosystemLogoKind,
    label: String = kind.shortBadge,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false
) {
    val palette = resolveSnapLogoPalette(MaterialTheme.colorScheme, LocalSnapVmThemeTokens.current)
    val accent = primaryTintForLogo(kind, palette)
    val bgAlpha = if (emphasized) {
        if (palette.isLightSurface) 0.20f else 0.26f
    } else {
        if (palette.isLightSurface) 0.10f else 0.14f
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(accent.copy(alpha = bgAlpha))
            .border(1.dp, accent.copy(alpha = if (emphasized) 0.65f else 0.35f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("snap_badge_${kind.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        SnapEcosystemLogo(
            kind = kind,
            size = 14.dp,
            contentDescription = null
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (palette.isLightSurface) palette.onSurface else accent,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Interactive 48.dp+ touch-target quick-launch tile featuring a themed [SnapEcosystemLogo].
 */
@Composable
fun SnapEcosystemQuickTile(
    kind: SnapEcosystemLogoKind,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSnapVmThemeTokens.current
    val palette = resolveSnapLogoPalette(MaterialTheme.colorScheme, tokens)
    val accent = primaryTintForLogo(kind, palette)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
            .heightIn(min = 56.dp)
            .testTag("snap_quick_tile_${kind.id}")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SnapEcosystemLogo(
                kind = kind,
                size = 34.dp,
                containerStyle = SnapLogoContainerStyle.ROUNDED_BADGE,
                contentDescription = title
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// =============================================================================
// Resolution-Independent Canvas Vector Drawing Primitives
// =============================================================================

private fun DrawScope.drawEcosystemLogo(
    kind: SnapEcosystemLogoKind,
    palette: SnapLogoPalette
) {
    when (kind) {
        SnapEcosystemLogoKind.SNAPVM_STUDIO -> drawSnapVmStudioLogo(palette)
        SnapEcosystemLogoKind.LINUX -> drawLinuxTuxLogo(palette)
        SnapEcosystemLogoKind.WINE -> drawWineChaliceLogo(palette)
        SnapEcosystemLogoKind.QEMU -> drawQemuHypervisorLogo(palette)
        SnapEcosystemLogoKind.WINDOWS -> drawWindowsPanesLogo(palette)
        SnapEcosystemLogoKind.UBUNTU -> drawUbuntuCircleLogo(palette)
        SnapEcosystemLogoKind.DEBIAN -> drawDebianSwirlLogo(palette)
        SnapEcosystemLogoKind.ALPINE -> drawAlpinePeaksLogo(palette)
        SnapEcosystemLogoKind.ARCH -> drawArchApexLogo(palette)
        SnapEcosystemLogoKind.FEDORA -> drawFedoraLoopLogo(palette)
        SnapEcosystemLogoKind.KALI -> drawKaliDragonCrestLogo(palette)
        SnapEcosystemLogoKind.VOID -> drawVoidOrbitLogo(palette)
        SnapEcosystemLogoKind.CUSTOM_LINUX -> drawCustomLinuxCubeLogo(palette)
    }
}

/**
 * SnapVM Studio isometric triple-deck hypervisor chip + socket pins (matches monochrome launcher geometry).
 */
private fun DrawScope.drawSnapVmStudioLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f

    // Top isometric guest plane
    val topPlane = Path().apply {
        moveTo(cx, h * 0.10f)
        lineTo(w * 0.88f, h * 0.30f)
        lineTo(cx, h * 0.50f)
        lineTo(w * 0.12f, h * 0.30f)
        close()
    }
    drawPath(
        path = topPlane,
        brush = Brush.linearGradient(
            colors = listOf(palette.primary, palette.secondary),
            start = Offset(w * 0.12f, h * 0.10f),
            end = Offset(w * 0.88f, h * 0.50f)
        )
    )

    // Core glowing silicon diamond inside top plane
    val innerCore = Path().apply {
        moveTo(cx, h * 0.21f)
        lineTo(w * 0.65f, h * 0.30f)
        lineTo(cx, h * 0.39f)
        lineTo(w * 0.35f, h * 0.30f)
        close()
    }
    drawPath(innerCore, color = palette.surface.copy(alpha = 0.88f))
    drawCircle(
        color = palette.tertiary,
        radius = min(w, h) * 0.055f,
        center = Offset(cx, h * 0.30f)
    )

    // Middle hypervisor ribbon deck
    val midDeck = Path().apply {
        moveTo(w * 0.12f, h * 0.44f)
        lineTo(cx, h * 0.64f)
        lineTo(w * 0.88f, h * 0.44f)
        lineTo(w * 0.88f, h * 0.54f)
        lineTo(cx, h * 0.74f)
        lineTo(w * 0.12f, h * 0.54f)
        close()
    }
    drawPath(midDeck, color = palette.secondary)

    // Bottom host silicon deck
    val botDeck = Path().apply {
        moveTo(w * 0.12f, h * 0.64f)
        lineTo(cx, h * 0.84f)
        lineTo(w * 0.88f, h * 0.64f)
        lineTo(w * 0.88f, h * 0.74f)
        lineTo(cx, h * 0.94f)
        lineTo(w * 0.12f, h * 0.74f)
        close()
    }
    drawPath(botDeck, color = palette.tertiary.copy(alpha = 0.92f))

    // Socket pins along bottom edge
    val pinStroke = Stroke(width = min(w, h) * 0.055f, cap = StrokeCap.Round)
    drawLine(palette.primary, Offset(w * 0.28f, h * 0.84f), Offset(w * 0.28f, h * 0.94f), strokeWidth = pinStroke.width, cap = StrokeCap.Round)
    drawLine(palette.primary, Offset(w * 0.40f, h * 0.90f), Offset(w * 0.40f, h * 0.98f), strokeWidth = pinStroke.width, cap = StrokeCap.Round)
    drawLine(palette.primary, Offset(w * 0.60f, h * 0.90f), Offset(w * 0.60f, h * 0.98f), strokeWidth = pinStroke.width, cap = StrokeCap.Round)
    drawLine(palette.primary, Offset(w * 0.72f, h * 0.84f), Offset(w * 0.72f, h * 0.94f), strokeWidth = pinStroke.width, cap = StrokeCap.Round)
}

/**
 * Stylized geometric Linux penguin emblem (Tux silhouette).
 */
private fun DrawScope.drawLinuxTuxLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f

    // Outer body silhouette
    drawOval(
        color = palette.secondary,
        topLeft = Offset(w * 0.20f, h * 0.30f),
        size = Size(w * 0.60f, h * 0.56f)
    )
    // Head
    drawCircle(
        color = palette.secondary,
        radius = min(w, h) * 0.21f,
        center = Offset(cx, h * 0.26f)
    )
    // Flippers
    val leftWing = Path().apply {
        moveTo(w * 0.22f, h * 0.42f)
        quadraticTo(w * 0.06f, h * 0.56f, w * 0.16f, h * 0.72f)
        lineTo(w * 0.26f, h * 0.62f)
        close()
    }
    val rightWing = Path().apply {
        moveTo(w * 0.78f, h * 0.42f)
        quadraticTo(w * 0.94f, h * 0.56f, w * 0.84f, h * 0.72f)
        lineTo(w * 0.74f, h * 0.62f)
        close()
    }
    drawPath(leftWing, color = palette.secondary)
    drawPath(rightWing, color = palette.secondary)

    // Belly patch
    drawOval(
        color = palette.surface.copy(alpha = 0.92f),
        topLeft = Offset(w * 0.32f, h * 0.44f),
        size = Size(w * 0.36f, h * 0.36f)
    )
    // Eyes
    drawCircle(palette.surface, radius = min(w, h) * 0.048f, center = Offset(w * 0.42f, h * 0.23f))
    drawCircle(palette.surface, radius = min(w, h) * 0.048f, center = Offset(w * 0.58f, h * 0.23f))
    // Beak & feet in theme primary/tertiary
    val beak = Path().apply {
        moveTo(w * 0.43f, h * 0.29f)
        lineTo(w * 0.57f, h * 0.29f)
        lineTo(cx, h * 0.38f)
        close()
    }
    drawPath(beak, color = palette.primary)
    drawRoundRect(
        color = palette.primary,
        topLeft = Offset(w * 0.24f, h * 0.82f),
        size = Size(w * 0.21f, h * 0.10f),
        cornerRadius = CornerRadius(w * 0.05f, w * 0.05f)
    )
    drawRoundRect(
        color = palette.primary,
        topLeft = Offset(w * 0.55f, h * 0.82f),
        size = Size(w * 0.21f, h * 0.10f),
        cornerRadius = CornerRadius(w * 0.05f, w * 0.05f)
    )
}

/**
 * Stylized faceted Wine / Proton chalice with glowing liquid meniscus.
 */
private fun DrawScope.drawWineChaliceLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f
    val strokeW = min(w, h) * 0.08f

    // Wine liquid fill inside lower bowl
    val liquid = Path().apply {
        moveTo(w * 0.26f, h * 0.36f)
        quadraticTo(cx, h * 0.29f, w * 0.74f, h * 0.36f)
        quadraticTo(w * 0.73f, h * 0.62f, cx, h * 0.64f)
        quadraticTo(w * 0.27f, h * 0.62f, w * 0.26f, h * 0.36f)
        close()
    }
    drawPath(
        path = liquid,
        brush = Brush.verticalGradient(
            colors = listOf(palette.tertiary, palette.primary),
            startY = h * 0.30f,
            endY = h * 0.65f
        )
    )

    // Glass rim + bowl outline
    val bowl = Path().apply {
        moveTo(w * 0.22f, h * 0.14f)
        lineTo(w * 0.78f, h * 0.14f)
        lineTo(w * 0.74f, h * 0.42f)
        quadraticTo(w * 0.72f, h * 0.64f, cx, h * 0.65f)
        quadraticTo(w * 0.28f, h * 0.64f, w * 0.26f, h * 0.42f)
        close()
    }
    drawPath(
        path = bowl,
        color = palette.primary,
        style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )

    // Stem & base
    drawLine(
        color = palette.primary,
        start = Offset(cx, h * 0.65f),
        end = Offset(cx, h * 0.88f),
        strokeWidth = strokeW,
        cap = StrokeCap.Round
    )
    drawLine(
        color = palette.secondary,
        start = Offset(w * 0.30f, h * 0.89f),
        end = Offset(w * 0.70f, h * 0.89f),
        strokeWidth = strokeW,
        cap = StrokeCap.Round
    )

    // Specular droplet glint
    drawCircle(
        color = palette.secondary,
        radius = min(w, h) * 0.055f,
        center = Offset(w * 0.61f, h * 0.43f)
    )
}

/**
 * QEMU hypervisor emblem: precision virtualization ring + high-speed twin chevrons & core dot.
 */
private fun DrawScope.drawQemuHypervisorLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f
    val cy = h * 0.5f
    val r = min(w, h) * 0.38f
    val strokeW = min(w, h) * 0.095f

    // Segmented outer hypervisor ring
    drawArc(
        color = palette.primary,
        startAngle = -145f,
        sweepAngle = 250f,
        useCenter = false,
        topLeft = Offset(cx - r, cy - r),
        size = Size(r * 2f, r * 2f),
        style = Stroke(width = strokeW, cap = StrokeCap.Round)
    )
    // Q tail / execution vector slash
    drawLine(
        color = palette.secondary,
        start = Offset(cx + r * 0.28f, cy + r * 0.26f),
        end = Offset(w * 0.89f, h * 0.88f),
        strokeWidth = strokeW * 1.05f,
        cap = StrokeCap.Round
    )
    // Twin turbo chevrons inside ring
    val chevron = Path().apply {
        moveTo(cx - r * 0.35f, cy - r * 0.34f)
        lineTo(cx + r * 0.06f, cy)
        lineTo(cx - r * 0.35f, cy + r * 0.34f)
    }
    drawPath(
        path = chevron,
        color = palette.tertiary,
        style = Stroke(width = strokeW * 0.82f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
    drawCircle(
        color = palette.secondary,
        radius = min(w, h) * 0.08f,
        center = Offset(cx + r * 0.36f, cy - r * 0.14f)
    )
}

/**
 * Crisp 4-pane isometric Windows emblem tinted with theme primary/secondary/tertiary.
 */
private fun DrawScope.drawWindowsPanesLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val gap = min(w, h) * 0.055f
    val midX = w * 0.48f
    val midY = h * 0.50f

    // Top-left pane
    val tl = Path().apply {
        moveTo(w * 0.12f, h * 0.20f)
        lineTo(midX - gap * 0.5f, h * 0.14f)
        lineTo(midX - gap * 0.5f, midY - gap * 0.5f)
        lineTo(w * 0.12f, midY - gap * 0.5f)
        close()
    }
    // Top-right pane
    val tr = Path().apply {
        moveTo(midX + gap * 0.5f, h * 0.14f)
        lineTo(w * 0.88f, h * 0.09f)
        lineTo(w * 0.88f, midY - gap * 0.5f)
        lineTo(midX + gap * 0.5f, midY - gap * 0.5f)
        close()
    }
    // Bottom-left pane
    val bl = Path().apply {
        moveTo(w * 0.12f, midY + gap * 0.5f)
        lineTo(midX - gap * 0.5f, midY + gap * 0.5f)
        lineTo(midX - gap * 0.5f, h * 0.86f)
        lineTo(w * 0.12f, h * 0.80f)
        close()
    }
    // Bottom-right pane
    val br = Path().apply {
        moveTo(midX + gap * 0.5f, midY + gap * 0.5f)
        lineTo(w * 0.88f, midY + gap * 0.5f)
        lineTo(w * 0.88f, h * 0.91f)
        lineTo(midX + gap * 0.5f, h * 0.86f)
        close()
    }

    drawPath(tl, color = palette.primary)
    drawPath(tr, color = palette.secondary)
    drawPath(bl, color = palette.tertiary)
    drawPath(br, color = palette.primary.copy(alpha = 0.85f))
}

/**
 * Ubuntu Circle of Friends: segmented orbital ring + 3 radial node circles.
 */
private fun DrawScope.drawUbuntuCircleLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f
    val cy = h * 0.5f
    val ringR = min(w, h) * 0.30f
    val strokeW = min(w, h) * 0.11f

    // 3 arc segments
    for (i in 0 until 3) {
        val start = i * 120f + 16f
        drawArc(
            color = if (i == 1) palette.secondary else palette.primary,
            startAngle = start,
            sweepAngle = 88f,
            useCenter = false,
            topLeft = Offset(cx - ringR, cy - ringR),
            size = Size(ringR * 2f, ringR * 2f),
            style = Stroke(width = strokeW, cap = StrokeCap.Round)
        )
    }
    // 3 outer nodes
    val nodeOrbit = min(w, h) * 0.36f
    val nodeR = min(w, h) * 0.105f
    for (i in 0 until 3) {
        val rad = ((i * 120.0 - 60.0) * PI / 180.0)
        val nx = cx + (nodeOrbit * cos(rad)).toFloat()
        val ny = cy + (nodeOrbit * sin(rad)).toFloat()
        drawCircle(palette.surface, radius = nodeR * 1.25f, center = Offset(nx, ny))
        drawCircle(if (i == 0) palette.tertiary else palette.primary, radius = nodeR, center = Offset(nx, ny))
    }
}

/**
 * Debian logarithmic inward spiral swirl.
 */
private fun DrawScope.drawDebianSwirlLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val cx = w * 0.52f
    val cy = h * 0.46f
    val maxR = min(w, h) * 0.40f
    val strokeW = min(w, h) * 0.095f

    val spiral = Path()
    val steps = 42
    for (i in 0..steps) {
        val t = i.toFloat() / steps.toFloat()
        val angle = (-1.15f + t * 10.2f).toDouble()
        val r = maxR * (1f - t * 0.78f)
        val px = cx + (r * cos(angle)).toFloat()
        val py = cy + (r * sin(angle)).toFloat()
        if (i == 0) spiral.moveTo(px, py) else spiral.lineTo(px, py)
    }
    drawPath(
        path = spiral,
        brush = Brush.linearGradient(listOf(palette.tertiary, palette.primary)),
        style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
    // Tail curve
    val tail = Path().apply {
        moveTo(cx - maxR * 0.55f, cy + maxR * 0.55f)
        quadraticTo(w * 0.36f, h * 0.86f, w * 0.60f, h * 0.90f)
    }
    drawPath(
        path = tail,
        color = palette.primary,
        style = Stroke(width = strokeW * 0.82f, cap = StrokeCap.Round)
    )
}

/**
 * Alpine Linux sharp twin mountain peaks inside a hexagonal alpine crest.
 */
private fun DrawScope.drawAlpinePeaksLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val strokeW = min(w, h) * 0.08f

    // Outer alpine hexagon crest
    val hex = Path().apply {
        moveTo(w * 0.50f, h * 0.08f)
        lineTo(w * 0.90f, h * 0.28f)
        lineTo(w * 0.90f, h * 0.72f)
        lineTo(w * 0.50f, h * 0.92f)
        lineTo(w * 0.10f, h * 0.72f)
        lineTo(w * 0.10f, h * 0.28f)
        close()
    }
    drawPath(
        path = hex,
        color = palette.secondary,
        style = Stroke(width = strokeW, join = StrokeJoin.Round)
    )
    // Twin sharp alpine peaks
    val peaks = Path().apply {
        moveTo(w * 0.18f, h * 0.68f)
        lineTo(w * 0.42f, h * 0.30f)
        lineTo(w * 0.55f, h * 0.52f)
        lineTo(w * 0.68f, h * 0.36f)
        lineTo(w * 0.84f, h * 0.68f)
    }
    drawPath(
        path = peaks,
        color = palette.primary,
        style = Stroke(width = strokeW * 1.15f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}

/**
 * Arch Linux sharp triangular "A" apex with inner arch cutout.
 */
private fun DrawScope.drawArchApexLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f

    val outerA = Path().apply {
        moveTo(cx, h * 0.08f)
        quadraticTo(w * 0.64f, h * 0.44f, w * 0.88f, h * 0.88f)
        quadraticTo(w * 0.68f, h * 0.78f, w * 0.58f, h * 0.76f)
        quadraticTo(w * 0.56f, h * 0.56f, cx, h * 0.56f)
        quadraticTo(w * 0.44f, h * 0.56f, w * 0.42f, h * 0.76f)
        quadraticTo(w * 0.32f, h * 0.78f, w * 0.12f, h * 0.88f)
        quadraticTo(w * 0.36f, h * 0.44f, cx, h * 0.08f)
        close()
    }
    drawPath(
        path = outerA,
        brush = Brush.verticalGradient(
            colors = listOf(palette.primary, palette.secondary),
            startY = h * 0.08f,
            endY = h * 0.90f
        )
    )
    // Subtle chevron slash accent
    drawLine(
        color = palette.surface.copy(alpha = 0.85f),
        start = Offset(w * 0.36f, h * 0.42f),
        end = Offset(w * 0.52f, h * 0.48f),
        strokeWidth = min(w, h) * 0.055f,
        cap = StrokeCap.Round
    )
}

/**
 * Fedora rounded infinity / stylized "f" emblem inside a speech-shield bubble.
 */
private fun DrawScope.drawFedoraLoopLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val strokeW = min(w, h) * 0.10f

    // Shield bubble outline
    val shield = Path().apply {
        moveTo(w * 0.50f, h * 0.10f)
        cubicTo(w * 0.82f, h * 0.10f, w * 0.90f, h * 0.28f, w * 0.90f, h * 0.50f)
        cubicTo(w * 0.90f, h * 0.78f, w * 0.74f, h * 0.90f, w * 0.48f, h * 0.90f)
        lineTo(w * 0.14f, h * 0.90f)
        lineTo(w * 0.14f, h * 0.54f)
        cubicTo(w * 0.14f, h * 0.24f, w * 0.26f, h * 0.10f, w * 0.50f, h * 0.10f)
        close()
    }
    drawPath(
        path = shield,
        color = palette.tertiary,
        style = Stroke(width = strokeW * 0.88f, join = StrokeJoin.Round)
    )

    // Interlocking "f" loop
    drawCircle(
        color = palette.primary,
        radius = min(w, h) * 0.14f,
        center = Offset(w * 0.62f, h * 0.38f),
        style = Stroke(width = strokeW * 0.92f)
    )
    drawCircle(
        color = palette.secondary,
        radius = min(w, h) * 0.14f,
        center = Offset(w * 0.39f, h * 0.63f),
        style = Stroke(width = strokeW * 0.92f)
    )
    drawLine(
        color = palette.primary,
        start = Offset(w * 0.50f, h * 0.38f),
        end = Offset(w * 0.50f, h * 0.64f),
        strokeWidth = strokeW * 0.95f,
        cap = StrokeCap.Round
    )
    drawLine(
        color = palette.primary,
        start = Offset(w * 0.36f, h * 0.50f),
        end = Offset(w * 0.64f, h * 0.50f),
        strokeWidth = strokeW * 0.85f,
        cap = StrokeCap.Round
    )
}

/**
 * Kali Linux angular cyber-dragon crest & sweeping arc.
 */
private fun DrawScope.drawKaliDragonCrestLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val strokeW = min(w, h) * 0.085f

    // Sweeping dragon spine & tail
    val dragon = Path().apply {
        moveTo(w * 0.16f, h * 0.24f)
        cubicTo(w * 0.44f, h * 0.08f, w * 0.84f, h * 0.20f, w * 0.78f, h * 0.48f)
        cubicTo(w * 0.74f, h * 0.68f, w * 0.46f, h * 0.68f, w * 0.34f, h * 0.56f)
        quadraticTo(w * 0.56f, h * 0.80f, w * 0.86f, h * 0.88f)
    }
    drawPath(
        path = dragon,
        brush = Brush.linearGradient(listOf(palette.secondary, palette.primary)),
        style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
    // Sharp dragon crest spikes
    val crest = Path().apply {
        moveTo(w * 0.22f, h * 0.42f)
        lineTo(w * 0.44f, h * 0.32f)
        lineTo(w * 0.36f, h * 0.48f)
        lineTo(w * 0.56f, h * 0.42f)
    }
    drawPath(
        path = crest,
        color = palette.tertiary,
        style = Stroke(width = strokeW * 0.85f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
}

/**
 * Void Linux interlocking crescent orbital arcs around a central void core.
 */
private fun DrawScope.drawVoidOrbitLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f
    val cy = h * 0.5f
    val r = min(w, h) * 0.38f
    val strokeW = min(w, h) * 0.12f

    // Upper-right green/secondary crescent
    drawArc(
        color = palette.secondary,
        startAngle = -125f,
        sweepAngle = 155f,
        useCenter = false,
        topLeft = Offset(cx - r, cy - r),
        size = Size(r * 2f, r * 2f),
        style = Stroke(width = strokeW, cap = StrokeCap.Round)
    )
    // Lower-left primary crescent
    drawArc(
        color = palette.primary,
        startAngle = 55f,
        sweepAngle = 155f,
        useCenter = false,
        topLeft = Offset(cx - r, cy - r),
        size = Size(r * 2f, r * 2f),
        style = Stroke(width = strokeW, cap = StrokeCap.Round)
    )
    // Central void core dot
    drawCircle(
        color = palette.tertiary,
        radius = min(w, h) * 0.14f,
        center = Offset(cx, cy)
    )
}

/**
 * Custom Linux rootfs container hexagon with `>_` shell prompt.
 */
private fun DrawScope.drawCustomLinuxCubeLogo(palette: SnapLogoPalette) {
    val w = size.width
    val h = size.height
    val strokeW = min(w, h) * 0.085f

    drawRoundRect(
        color = palette.tertiary,
        topLeft = Offset(w * 0.12f, h * 0.16f),
        size = Size(w * 0.76f, h * 0.68f),
        cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
        style = Stroke(width = strokeW)
    )
    val prompt = Path().apply {
        moveTo(w * 0.28f, h * 0.38f)
        lineTo(w * 0.44f, h * 0.50f)
        lineTo(w * 0.28f, h * 0.62f)
    }
    drawPath(
        path = prompt,
        color = palette.primary,
        style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
    drawLine(
        color = palette.secondary,
        start = Offset(w * 0.52f, h * 0.62f),
        end = Offset(w * 0.72f, h * 0.62f),
        strokeWidth = strokeW,
        cap = StrokeCap.Round
    )
}
