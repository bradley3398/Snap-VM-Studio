package com.ruralerides.snapvm.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.StartupScanStage
import com.ruralerides.snapvm.engine.StartupScanStageId
import com.ruralerides.snapvm.engine.StartupScanStatus
import com.ruralerides.snapvm.engine.StartupScanUiState
import com.ruralerides.snapvm.ui.theme.LocalOsVisualTheme
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Seamless animated startup splash screen driven by [StartupSystemScanner].
 *
 * Renders the centered animated SnapVM Studio emblem encircled by smoothly orbiting custom-themed
 * ecosystem logos (inner ring: Linux, Wine, QEMU, Windows; outer ring: Ubuntu, Debian, Alpine,
 * Arch, Fedora, Kali, Void) and real-time concurrent `Dispatchers.IO` scan stage badges.
 *
 * Transitions automatically into the workspace once the real scan finishes (with a brief visual
 * handoff beat only AFTER live scan results arrive so users can glimpse PASS/WARN badges, plus
 * an immediate button if tapped). Never replays on rotation or Activity resume.
 */
@Composable
fun SnapStartupSplashScreen(
    scanState: StartupScanUiState,
    onEnterWorkspace: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = resolveSnapLogoPalette()
    val tokens = LocalSnapVmThemeTokens.current
    val osTheme = LocalOsVisualTheme.current
    val cs = MaterialTheme.colorScheme

    LaunchedEffect(scanState.isCompleted) {
        if (scanState.isCompleted) {
            delay(480L)
            onEnterWorkspace()
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "snapvm_splash_orbit")
    val innerOrbitDeg by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "inner_orbit_deg"
    )
    val outerOrbitDeg by infiniteTransition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 26000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "outer_orbit_deg"
    )
    val centerPulse by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "center_pulse"
    )

    val animatedProgress by animateFloatAsState(
        targetValue = scanState.progressFraction,
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "scan_progress"
    )

    Surface(
        modifier = modifier
            .fillMaxSize()
            .testTag("startup_splash_screen"),
        color = cs.background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            palette.glow.copy(alpha = 0.22f),
                            palette.secondary.copy(alpha = 0.08f),
                            cs.background
                        )
                    )
                )
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                val isWide = maxWidth >= 680.dp
                val orbitBoxSize = if (isWide) 276.dp else 238.dp

                Column(
                    modifier = Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Orbiting Ecosystem Hero
                    Box(
                        modifier = Modifier
                            .size(orbitBoxSize)
                            .testTag("startup_splash_orbit_hero"),
                        contentAlignment = Alignment.Center
                    ) {
                        val innerRadiusDp = if (isWide) 78.dp else 66.dp
                        val outerRadiusDp = if (isWide) 122.dp else 104.dp

                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val center = Offset(size.width / 2f, size.height / 2f)
                            drawCircle(
                                color = palette.primary.copy(alpha = 0.22f),
                                radius = innerRadiusDp.toPx(),
                                center = center,
                                style = Stroke(width = 1.4.dp.toPx())
                            )
                            drawCircle(
                                color = palette.secondary.copy(alpha = 0.16f),
                                radius = outerRadiusDp.toPx(),
                                center = center,
                                style = Stroke(width = 1.1.dp.toPx())
                            )
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        palette.glow.copy(alpha = 0.34f * centerPulse),
                                        Color.Transparent
                                    ),
                                    center = center,
                                    radius = innerRadiusDp.toPx() * 0.92f
                                ),
                                radius = innerRadiusDp.toPx() * 0.92f,
                                center = center
                            )
                        }

                        // Inner Orbit: Core Engines (Linux, Wine, QEMU, Windows)
                        val coreEngines = SnapEcosystemLogoKind.coreEngineLogos
                        coreEngines.forEachIndexed { idx, kind ->
                            val angleRad = ((innerOrbitDeg + idx * (360f / coreEngines.size)) * PI / 180.0)
                            val radiusPx = with(androidx.compose.ui.platform.LocalDensity.current) {
                                innerRadiusDp.toPx()
                            }
                            val x = (cos(angleRad) * radiusPx).roundToInt()
                            val y = (sin(angleRad) * radiusPx).roundToInt()
                            SnapEcosystemLogo(
                                kind = kind,
                                size = 34.dp,
                                style = SnapLogoBadgeStyle.CIRCLE_GLOW,
                                palette = palette,
                                modifier = Modifier
                                    .offset { IntOffset(x, y) }
                                    .testTag("splash_orbit_${kind.name.lowercase()}")
                            )
                        }

                        // Outer Orbit: All 7 Catalog Linux Distros
                        val distroEmblems = SnapEcosystemLogoKind.distroOrbitLogos
                        distroEmblems.forEachIndexed { idx, kind ->
                            val angleRad = ((outerOrbitDeg + idx * (360f / distroEmblems.size)) * PI / 180.0)
                            val radiusPx = with(androidx.compose.ui.platform.LocalDensity.current) {
                                outerRadiusDp.toPx()
                            }
                            val x = (cos(angleRad) * radiusPx).roundToInt()
                            val y = (sin(angleRad) * radiusPx).roundToInt()
                            SnapEcosystemLogo(
                                kind = kind,
                                size = 28.dp,
                                style = SnapLogoBadgeStyle.CIRCLE_GLOW,
                                palette = palette,
                                modifier = Modifier
                                    .offset { IntOffset(x, y) }
                                    .testTag("splash_orbit_${kind.name.lowercase()}")
                            )
                        }

                        // Center Pulsing SnapVM Studio Emblem
                        SnapEcosystemLogo(
                            kind = SnapEcosystemLogoKind.SNAPVM_STUDIO,
                            size = 76.dp,
                            style = SnapLogoBadgeStyle.ROUNDED_BADGE,
                            palette = palette,
                            modifier = Modifier
                                .scale(centerPulse)
                                .testTag("splash_center_snapvm_logo")
                        )
                    }

                    // Title + Active Theme Subtitle
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "SnapVM Studio",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = cs.onBackground
                        )
                        Text(
                            text = if (scanState.isCompleted) {
                                "Live System Scan Ready • ${scanState.passCount} Pass" +
                                    (if (scanState.warnCount > 0) " • ${scanState.warnCount} Warn" else "") +
                                    " (${scanState.totalDurationMs} ms)"
                            } else {
                                "Live Hardware, Engine & Container Scan • ${osTheme.label}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Live Progress Bar
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .testTag("startup_splash_progress"),
                        color = palette.primary,
                        trackColor = cs.surfaceVariant.copy(alpha = 0.55f)
                    )

                    // Live Concurrent Scan Stage Cards
                    Surface(
                        shape = RoundedCornerShape(tokens.cardTopCornerRadius),
                        color = cs.surfaceContainerLow.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            scanState.stages.forEach { stage ->
                                StartupScanStageRow(
                                    stage = stage,
                                    palette = palette
                                )
                            }
                        }
                    }

                    if (scanState.isCompleted) {
                        Button(
                            onClick = onEnterWorkspace,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("startup_splash_enter_button")
                        ) {
                            Text(
                                text = "Enter SnapVM Studio",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun StartupScanStageRow(
    stage: StartupScanStage,
    palette: SnapLogoPalette
) {
    val cs = MaterialTheme.colorScheme
    val logoKind = when (stage.id) {
        StartupScanStageId.ENGINES -> SnapEcosystemLogoKind.QEMU
        StartupScanStageId.GPU_16KB -> SnapEcosystemLogoKind.SNAPVM_STUDIO
        StartupScanStageId.VMS -> SnapEcosystemLogoKind.WINDOWS
        StartupScanStageId.WINE -> SnapEcosystemLogoKind.WINE
        StartupScanStageId.LINUX -> SnapEcosystemLogoKind.LINUX
        StartupScanStageId.HARDWARE -> SnapEcosystemLogoKind.SNAPVM_STUDIO
    }

    val statusColor = when (stage.status) {
        StartupScanStatus.SCANNING -> palette.primary
        StartupScanStatus.PASS -> Color(0xFF10B981)
        StartupScanStatus.WARN -> Color(0xFFF59E0B)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("splash_stage_${stage.id.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SnapEcosystemLogo(
            kind = logoKind,
            size = 30.dp,
            style = SnapLogoBadgeStyle.CIRCLE_GLOW,
            palette = palette
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                text = stage.title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stage.summary,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (stage.detail.isNotBlank()) {
                Text(
                    text = stage.detail,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = cs.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Live Status Badge
        Surface(
            shape = CircleShape,
            color = statusColor.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                when (stage.status) {
                    StartupScanStatus.SCANNING -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.8.dp,
                            color = statusColor
                        )
                        Text(
                            text = "SCAN",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = statusColor,
                            fontSize = 10.sp
                        )
                    }
                    StartupScanStatus.PASS -> {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "${stage.title} passed",
                            tint = statusColor,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "PASS",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = statusColor,
                            fontSize = 10.sp
                        )
                    }
                    StartupScanStatus.WARN -> {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = "${stage.title} warning",
                            tint = statusColor,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "WARN",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = statusColor,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }
    }
}
