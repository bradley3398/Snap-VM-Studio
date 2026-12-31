package com.ruralerides.snapvm.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Compact collapsible Quick-Pill floating dock designed to keep the live Wine / QEMU viewport
 * edge-to-edge without blocking Windows toolbars or browser address bars.
 * Auto-fades into a slim top-edge handle after 3s of inactivity and supports 1-tap hiding of
 * both the Quick-Pill bar and the floating Snappy AI orb.
 */
@Composable
fun QuickPillDockOverlay(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    primaryDeckLabel: String,
    primaryDeckIsVmHotplug: Boolean,
    hudVisible: Boolean,
    onOpenPrimaryDeck: () -> Unit,
    onOpenAiVoiceSheet: () -> Unit,
    onOpenLanDropSheet: () -> Unit,
    onToggleHud: () -> Unit,
    onCycleScaling: (() -> Unit)? = null,
    enabled: Boolean = true,
    autoFadeEnabled: Boolean = true,
    aiOrbVisible: Boolean = true,
    onToggleAiOrbVisible: (() -> Unit)? = null,
    onHideDock: (() -> Unit)? = null,
    onShowDock: (() -> Unit)? = null,
    applyStatusBarsPadding: Boolean = true,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    var tuckedToEdge by remember(enabled) { mutableStateOf(!enabled) }
    var interactionNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(enabled) {
        if (!enabled) {
            tuckedToEdge = true
        }
    }

    LaunchedEffect(expanded, tuckedToEdge, autoFadeEnabled, interactionNonce, enabled) {
        if (enabled && autoFadeEnabled && !expanded && !tuckedToEdge) {
            delay(3_000L)
            tuckedToEdge = true
        }
    }

    if (!enabled || tuckedToEdge) {
        Box(
            modifier = modifier
                .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
                .heightIn(min = 48.dp)
                .clickable {
                    if (!enabled) {
                        onShowDock?.invoke()
                    }
                    tuckedToEdge = false
                    interactionNonce++
                }
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .testTag(if (!enabled) "quick_pill_restore_handle" else "quick_pill_edge_handle"),
            contentAlignment = Alignment.TopCenter
        ) {
            Box(
                modifier = Modifier
                    .width(46.dp)
                    .height(4.dp)
                    .alpha(0.55f)
                    .clip(RoundedCornerShape(3.dp))
                    .background(scheme.onSurface.copy(alpha = 0.7f))
            )
        }
        return
    }

    Surface(
        modifier = modifier
            .then(
                if (applyStatusBarsPadding) {
                    Modifier
                        .statusBarsPadding()
                        .navigationBarsPadding()
                } else {
                    Modifier
                }
            ),
        shape = RoundedCornerShape(28.dp),
        color = scheme.surface.copy(alpha = 0.92f),
        contentColor = scheme.onSurface,
        border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.45f)),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            PillActionItem(
                icon = if (expanded) Icons.Filled.Close else Icons.Filled.AutoAwesome,
                label = if (expanded) "Collapse" else "Tools",
                highlighted = !expanded,
                onClick = {
                    interactionNonce++
                    onToggleExpanded()
                },
                testTag = "quick_pill_toggle_button"
            )

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + scaleIn(initialScale = 0.92f),
                exit = fadeOut() + scaleOut(targetScale = 0.92f)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PillActionItem(
                        icon = if (primaryDeckIsVmHotplug) Icons.Filled.Usb else Icons.Filled.Apps,
                        label = primaryDeckLabel,
                        highlighted = false,
                        onClick = {
                            interactionNonce++
                            onOpenPrimaryDeck()
                        },
                        testTag = "quick_pill_primary_deck_button"
                    )
                    PillActionItem(
                        icon = Icons.Filled.AutoAwesome,
                        label = "Snap AI",
                        highlighted = true,
                        onClick = {
                            interactionNonce++
                            onOpenAiVoiceSheet()
                        },
                        testTag = "quick_pill_ai_button"
                    )
                    PillActionItem(
                        icon = Icons.Filled.Lan,
                        label = "LAN & QR",
                        highlighted = false,
                        onClick = {
                            interactionNonce++
                            onOpenLanDropSheet()
                        },
                        testTag = "quick_pill_lan_button"
                    )
                    PillActionItem(
                        icon = Icons.Filled.Speed,
                        label = "HUD",
                        highlighted = hudVisible,
                        onClick = {
                            interactionNonce++
                            onToggleHud()
                        },
                        testTag = "quick_pill_hud_button"
                    )
                    if (onCycleScaling != null) {
                        PillActionItem(
                            icon = Icons.Filled.Tune,
                            label = "Fit",
                            highlighted = false,
                            onClick = {
                                interactionNonce++
                                onCycleScaling()
                            },
                            testTag = "quick_pill_scale_button"
                        )
                    }
                    if (onToggleAiOrbVisible != null) {
                        PillActionItem(
                            icon = if (aiOrbVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            label = if (aiOrbVisible) "Hide AI" else "Show AI",
                            highlighted = !aiOrbVisible,
                            onClick = {
                                interactionNonce++
                                onToggleAiOrbVisible()
                            },
                            testTag = "quick_pill_toggle_ai_button"
                        )
                    }
                    PillActionItem(
                        icon = Icons.Filled.VisibilityOff,
                        label = "Hide Pill",
                        highlighted = false,
                        onClick = {
                            if (expanded) onToggleExpanded()
                            tuckedToEdge = true
                            onHideDock?.invoke()
                        },
                        testTag = "quick_pill_hide_bar_button"
                    )
                }
            }
        }
    }
}

@Composable
private fun PillActionItem(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 48.dp)
            .testTag(testTag),
        shape = RoundedCornerShape(22.dp),
        color = if (highlighted) scheme.primaryContainer else scheme.surfaceVariant.copy(alpha = 0.65f),
        contentColor = if (highlighted) scheme.onPrimaryContainer else scheme.onSurface
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}
