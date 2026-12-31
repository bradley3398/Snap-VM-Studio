package com.ruralerides.snapvm.ui.components

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.SmartWindowContextEngine
import com.ruralerides.snapvm.engine.SnapWorkstationEcosystemEngine
import java.io.File

/**
 * First-Five-Minutes 3-lane onboarding destinations backed by existing
 * `SmartWindowContextEngine` SharedPreferences (zero Room schema migration)
 * and synced with `SnapWorkstationEcosystemEngine` to prevent double-prompting.
 */
enum class FirstRunLane(
    val id: String,
    val badge: String,
    val title: String,
    val subtitle: String,
    val mappedTrack: SnapWorkstationEcosystemEngine.StarterTrack
) {
    LINUX_DESKTOP(
        id = "linux_desktop",
        badge = "NO ISO NEEDED",
        title = "Instant SnapVM Linux Desktop",
        subtitle = "Launch Debian, Arch, Fedora, or Alpine desktops in minutes with rootless audio and X11 display.",
        mappedTrack = SnapWorkstationEcosystemEngine.StarterTrack.LINUX_WORKSTATION
    ),
    WINE_PROTON(
        id = "wine_proton",
        badge = "FASTEST WINDOWS APPS",
        title = "Windows Apps & Games (Wine / Proton)",
        subtitle = "Run supported Windows software directly via ARM64EC Wine/Proton with zero QEMU overhead.",
        mappedTrack = SnapWorkstationEcosystemEngine.StarterTrack.GAMING_CONSOLE
    ),
    QEMU_FULL_OS(
        id = "qemu_full_os",
        badge = "FULL OS + AERO GLASS",
        title = "Full OS / Windows 7 Aero (QEMU 11.2.0)",
        subtitle = "Boot custom ISOs, Windows 7 Aero Glass 3D, or SnapUEFI/SnapBIOS VMs with SnapQGE.",
        mappedTrack = SnapWorkstationEcosystemEngine.StarterTrack.WINDOWS_VM_LAB
    )
}

object FirstRunLaneOnboardingStore {
    /**
     * Checks whether the one-time 3-lane chooser should appear.
     * Existing upgraded users who already finished `snap_onboarding_state.json`
     * are silently marked done in `SmartWindowContextEngine` so they are never re-prompted.
     */
    fun shouldShowFirstRunWizard(context: Context): Boolean {
        if (SmartWindowContextEngine.isFirstRunCompleted(context)) {
            return false
        }
        val legacyState = SnapWorkstationEcosystemEngine.loadOnboardingState(context.filesDir)
        if (legacyState.completed) {
            SmartWindowContextEngine.markFirstRunCompleted(context)
            return false
        }
        return true
    }

    /**
     * Persists completion in both `SmartWindowContextEngine` (SharedPreferences)
     * and `SnapWorkstationEcosystemEngine` (`snap_onboarding_state.json`) so
     * `SnapOnboardingWizardDialog` never double-prompts.
     */
    fun markCompleted(
        context: Context,
        selectedLane: FirstRunLane?,
        completedAtMs: Long = System.currentTimeMillis()
    ) {
        markCompletedWithFilesDir(
            context = context,
            filesDir = context.filesDir,
            selectedLane = selectedLane,
            completedAtMs = completedAtMs
        )
    }

    internal fun markCompletedWithFilesDir(
        context: Context,
        filesDir: File,
        selectedLane: FirstRunLane?,
        completedAtMs: Long = System.currentTimeMillis()
    ) {
        SmartWindowContextEngine.markFirstRunCompleted(context)
        val track = selectedLane?.mappedTrack ?: SnapWorkstationEcosystemEngine.StarterTrack.LINUX_WORKSTATION
        SnapWorkstationEcosystemEngine.saveOnboardingState(
            filesDir,
            SnapWorkstationEcosystemEngine.OnboardingState(
                completed = true,
                selectedTrack = track,
                completedAtMs = completedAtMs
            )
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FirstRunLaneWizardSheet(
    onSelectLane: (FirstRunLane) -> Unit,
    onSkip: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cs = MaterialTheme.colorScheme

    ModalBottomSheet(
        onDismissRequest = onSkip,
        sheetState = sheetState,
        containerColor = cs.surface,
        contentColor = cs.onSurface,
        modifier = Modifier.testTag("first_run_lane_wizard_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .align(Alignment.CenterHorizontally)
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "What do you want to run?",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = cs.onSurface
            )
            Text(
                text = "Pick a starting lane — all three engines stay unlocked in the studio anytime.",
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(4.dp))

            FirstRunLane.entries.forEach { lane ->
                val accent = when (lane) {
                    FirstRunLane.LINUX_DESKTOP -> cs.secondary
                    FirstRunLane.WINE_PROTON -> cs.tertiary
                    FirstRunLane.QEMU_FULL_OS -> cs.primary
                }
                val icon: ImageVector = when (lane) {
                    FirstRunLane.LINUX_DESKTOP -> Icons.Default.Computer
                    FirstRunLane.WINE_PROTON -> Icons.Default.SportsEsports
                    FirstRunLane.QEMU_FULL_OS -> Icons.Default.DesktopWindows
                }
                FirstRunLaneCard(
                    lane = lane,
                    icon = icon,
                    accent = accent,
                    onClick = { onSelectLane(lane) }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onSkip,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("first_run_skip_to_studio_btn")
                ) {
                    Text(
                        text = "Skip to Studio",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun FirstRunLaneCard(
    lane: FirstRunLane,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cs.surfaceVariant.copy(alpha = 0.48f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("first_run_lane_${lane.id}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(accent.copy(alpha = 0.14f), Color.Transparent)
                    )
                )
                .padding(horizontal = 14.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = lane.title,
                        tint = accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = accent.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = lane.badge,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = lane.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = lane.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Open ${lane.title}",
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
