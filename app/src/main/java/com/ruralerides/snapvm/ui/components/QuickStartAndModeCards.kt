package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ruralerides.snapvm.engine.SnapResourceFocusEngine
import com.ruralerides.snapvm.engine.SnapUxModeAndAutoDefaultsEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Persisted Simple Mode (Smart Auto) vs. Pro Mode (All Knobs) control card +
 * Screen-Off Auto-Pause endurance switch.
 */
@Composable
fun StudioSimpleProModeCard(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uxMode by SnapUxModeAndAutoDefaultsEngine.uxMode.collectAsStateWithLifecycle()
    val focusState by SnapResourceFocusEngine.state.collectAsStateWithLifecycle()
    var autoProfile by remember { mutableStateOf<SnapUxModeAndAutoDefaultsEngine.SmartAutoDefaultsProfile?>(null) }

    LaunchedEffect(context) {
        SnapUxModeAndAutoDefaultsEngine.loadPersistedMode(context)
        autoProfile = withContext(Dispatchers.IO) {
            SnapUxModeAndAutoDefaultsEngine.resolveForHostDevice(context)
        }
    }

    val colorScheme = MaterialTheme.colorScheme
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("studio_simple_pro_mode_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (uxMode == SnapUxModeAndAutoDefaultsEngine.StudioUxMode.SIMPLE) {
                        Icons.Default.AutoAwesome
                    } else {
                        Icons.Default.Tune
                    },
                    contentDescription = "Experience Mode",
                    tint = colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Studio Experience & Endurance",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onSurface
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = uxMode == SnapUxModeAndAutoDefaultsEngine.StudioUxMode.SIMPLE,
                    onClick = {
                        SnapUxModeAndAutoDefaultsEngine.setUxMode(
                            context,
                            SnapUxModeAndAutoDefaultsEngine.StudioUxMode.SIMPLE
                        )
                    },
                    label = { Text("Simple (Smart Auto)") },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("ux_mode_simple_chip")
                )
                FilterChip(
                    selected = uxMode == SnapUxModeAndAutoDefaultsEngine.StudioUxMode.PRO,
                    onClick = {
                        SnapUxModeAndAutoDefaultsEngine.setUxMode(
                            context,
                            SnapUxModeAndAutoDefaultsEngine.StudioUxMode.PRO
                        )
                    },
                    label = { Text("Pro Mode (All Knobs)") },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("ux_mode_pro_chip")
                )
            }

            Text(
                text = uxMode.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant
            )

            autoProfile?.let { profile ->
                Surface(
                    color = colorScheme.primaryContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = profile.summaryBadge,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "${profile.hardwareTier.badgeText} • CPU ${profile.cpuMaskSummary} • QEMU ${profile.recommendedQemuCores} vCPU / ${profile.recommendedQemuRamMb} MB",
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.BatterySaver,
                        contentDescription = "Auto-Pause on Screen Off",
                        tint = colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Auto-Pause on Screen Off",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = "Cleanly QMP-pauses QEMU & throttles X11 when pocketed",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = focusState.autoPauseOnScreenOffEnabled,
                    onCheckedChange = { enabled ->
                        SnapResourceFocusEngine.setAutoPauseOnScreenOff(context, enabled)
                    },
                    modifier = Modifier.testTag("auto_pause_screen_off_switch")
                )
            }
        }
    }
}

/**
 * Guided 60-Second Quick-Start card for empty Linux, Wine, and QEMU workspaces.
 */
@Composable
fun GuidedQuickStartCard(
    engine: SnapUxModeAndAutoDefaultsEngine.WorkspaceEngine,
    onQuickStartClick: (SnapUxModeAndAutoDefaultsEngine.SmartAutoDefaultsProfile) -> Unit,
    modifier: Modifier = Modifier,
    secondaryActionLabel: String? = null,
    onSecondaryActionClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var profile by remember { mutableStateOf<SnapUxModeAndAutoDefaultsEngine.SmartAutoDefaultsProfile?>(null) }

    LaunchedEffect(context) {
        profile = withContext(Dispatchers.IO) {
            SnapUxModeAndAutoDefaultsEngine.resolveForHostDevice(context)
        }
    }

    val resolved = profile ?: return
    val spec = remember(engine, resolved) {
        SnapUxModeAndAutoDefaultsEngine.buildQuickStartCard(engine, resolved)
    }
    val colorScheme = MaterialTheme.colorScheme

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("quick_start_card_${engine.name.lowercase()}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = colorScheme.secondaryContainer.copy(alpha = 0.55f)),
        border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Bolt,
                    contentDescription = "Quick Start",
                    tint = colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = spec.headline,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onSurface
                )
            }

            Surface(
                color = colorScheme.primary.copy(alpha = 0.14f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = spec.tierBadge,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            Text(
                text = spec.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant
            )

            Text(
                text = spec.autoSummary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSecondaryContainer
            )

            Spacer(Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onQuickStartClick(resolved) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("quick_start_cta_${engine.name.lowercase()}")
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(spec.primaryCtaLabel)
                }

                if (!secondaryActionLabel.isNullOrBlank() && onSecondaryActionClick != null) {
                    FilledTonalButton(
                        onClick = onSecondaryActionClick,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("quick_start_secondary_${engine.name.lowercase()}")
                    ) {
                        Text(secondaryActionLabel)
                    }
                }
            }
        }
    }
}
