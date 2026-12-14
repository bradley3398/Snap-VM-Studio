package com.ruralerides.snapvm.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Compact collapsible Quick-Pill floating dock designed to keep the live Wine / QEMU viewport
 * edge-to-edge while giving 1-tap access to Apps/Hotplug, AI Vision+Voice, LAN/QR, and HUD.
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
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .statusBarsPadding()
            .navigationBarsPadding(),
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
                label = if (expanded) "Hide" else "Tools",
                highlighted = !expanded,
                onClick = onToggleExpanded,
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
                        onClick = onOpenPrimaryDeck,
                        testTag = "quick_pill_primary_deck_button"
                    )
                    PillActionItem(
                        icon = Icons.Filled.AutoAwesome,
                        label = "Snap AI",
                        highlighted = true,
                        onClick = onOpenAiVoiceSheet,
                        testTag = "quick_pill_ai_button"
                    )
                    PillActionItem(
                        icon = Icons.Filled.Lan,
                        label = "LAN & QR",
                        highlighted = false,
                        onClick = onOpenLanDropSheet,
                        testTag = "quick_pill_lan_button"
                    )
                    PillActionItem(
                        icon = Icons.Filled.Speed,
                        label = "HUD",
                        highlighted = hudVisible,
                        onClick = onToggleHud,
                        testTag = "quick_pill_hud_button"
                    )
                    if (onCycleScaling != null) {
                        PillActionItem(
                            icon = Icons.Filled.Tune,
                            label = "Fit",
                            highlighted = false,
                            onClick = onCycleScaling,
                            testTag = "quick_pill_scale_button"
                        )
                    }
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
