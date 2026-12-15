package com.ruralerides.snapvm.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.engine.AppUpdateManager
import com.ruralerides.snapvm.engine.AppUpdateUiState
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.nestedPanelShape
import com.ruralerides.snapvm.ui.theme.snapVmCardChrome
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors
import com.ruralerides.snapvm.ui.theme.snapVmSunkenPanel
import com.ruralerides.snapvm.ui.theme.snapVmSwitchColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Live GitHub App Updates & Notification Control Panel inside Settings -> Updates.
 * Connects directly to `api.github.com/repos/bradley3398/Snap-VM-Studio/releases/latest` (zero mock data)
 * and manages Android system update notifications.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppUpdatesSettingsSection(
    updateState: AppUpdateUiState,
    autoCheckEnabled: Boolean,
    notificationGranted: Boolean,
    requiresNotificationPermission: Boolean,
    onCheckUpdatesNow: () -> Unit,
    onSetAutoCheckEnabled: (Boolean) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onPostUpdateNotificationNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tokens = LocalSnapVmThemeTokens.current

    fun openExternalUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    val badgeText = when {
        updateState.checking -> "CHECKING..."
        updateState.updateAvailable -> "UPDATE ${updateState.latestTag ?: "READY"}"
        updateState.errorMessage != null -> "OFFLINE"
        updateState.checkedAtEpochMs > 0L -> "UP TO DATE"
        else -> "v${updateState.installedVersionName}"
    }
    val badgeColor = when {
        updateState.updateAvailable -> Color(0xFF10B981)
        updateState.errorMessage != null -> MaterialTheme.colorScheme.error
        else -> tokens.primaryAccent
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .snapVmCardChrome(tokens, isHighlighted = updateState.updateAvailable)
            .padding(14.dp)
            .testTag("settings_app_updates_panel"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = if (updateState.updateAvailable) Icons.Default.NewReleases else Icons.Default.CloudSync,
                    contentDescription = null,
                    tint = badgeColor
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "App Updates & GitHub Releases",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Live check against github.com/${AppUpdateManager.GITHUB_REPO_SLUG}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(tokens.nestedPanelShape())
                    .background(badgeColor.copy(alpha = 0.16f))
                    .border(1.dp, badgeColor.copy(alpha = 0.45f), tokens.nestedPanelShape())
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        // Installed Build + Live GitHub Telemetry Panel
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmSunkenPanel(tokens)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Installed Build",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "v${updateState.installedVersionName} (Build ${updateState.installedVersionCode})",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "GitHub Repository",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val repoSummary = buildString {
                    append(AppUpdateManager.GITHUB_REPO_SLUG)
                    if (updateState.repoIsPublic != null) {
                        append(if (updateState.repoIsPublic) " • Public" else " • Private")
                    }
                    if (updateState.repoStars != null) {
                        append(" • ★${updateState.repoStars}")
                    }
                }
                Text(
                    text = repoSummary,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = tokens.primaryAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (updateState.checkedAtEpochMs > 0L) {
                val formattedTime = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
                    .format(Date(updateState.checkedAtEpochMs))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Last Checked",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = formattedTime,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 4.dp)
            ) {
                Icon(
                    imageVector = when {
                        updateState.errorMessage != null -> Icons.Default.ErrorOutline
                        updateState.updateAvailable -> Icons.Default.NewReleases
                        else -> Icons.Default.CheckCircle
                    },
                    contentDescription = null,
                    tint = badgeColor,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = updateState.errorMessage ?: updateState.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (updateState.errorMessage != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
            }
        }

        // Highlighted Live Update Available Card
        if (updateState.updateAvailable) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(tokens.nestedPanelShape())
                    .background(Color(0xFF10B981).copy(alpha = 0.12f))
                    .border(1.dp, Color(0xFF10B981).copy(alpha = 0.45f), tokens.nestedPanelShape())
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = updateState.latestReleaseName ?: "Release ${updateState.latestTag}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF34D399)
                )
                val metaParts = buildList {
                    updateState.latestTag?.let { add("Tag: $it") }
                    updateState.publishedAtIso?.take(10)?.let { add("Published: $it") }
                    if (!updateState.apkAssetName.isNullOrBlank()) {
                        val sizeText = if (updateState.apkAssetSizeBytes > 0L) {
                            String.format(Locale.US, " (%.1f MB)", updateState.apkAssetSizeBytes / (1024.0 * 1024.0))
                        } else ""
                        add("${updateState.apkAssetName}$sizeText")
                    }
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!updateState.releaseNotes.isNullOrBlank()) {
                    Text(
                        text = updateState.releaseNotes.take(420),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { openExternalUrl(updateState.releasePageUrl) },
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_open_latest_release_btn")
                    ) {
                        Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("View ${updateState.latestTag ?: "Release"}", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onPostUpdateNotificationNow,
                        shape = tokens.buttonShape(),
                        modifier = Modifier.testTag("settings_post_update_notification_btn")
                    ) {
                        Icon(Icons.Default.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Notify", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        // Auto-Check & Update Notification Toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .snapVmSunkenPanel(tokens)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Auto-Check Updates & Push Notification",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Automatically check bradley3398/Snap-VM-Studio on launch and post an Android alert when a new release drops",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = autoCheckEnabled,
                onCheckedChange = onSetAutoCheckEnabled,
                colors = snapVmSwitchColors(tokens),
                modifier = Modifier.testTag("settings_toggle_auto_check_updates")
            )
        }

        // Android 13+ Notification Permission Prompt when needed
        if (!notificationGranted && requiresNotificationPermission) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(tokens.nestedPanelShape())
                    .background(tokens.primaryAccent.copy(alpha = 0.12f))
                    .border(1.dp, tokens.primaryAccent.copy(alpha = 0.35f), tokens.nestedPanelShape())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "Update Notifications Disabled",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Allow POST_NOTIFICATIONS to receive live SnapVM release alerts",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = onRequestNotificationPermission,
                    colors = snapVmPrimaryButtonColors(tokens),
                    shape = tokens.buttonShape(),
                    modifier = Modifier.testTag("settings_updates_enable_notif_btn")
                ) {
                    Text("Allow", maxLines = 1, softWrap = false)
                }
            }
        }

        // Primary Action: Check GitHub Releases Now
        Button(
            onClick = onCheckUpdatesNow,
            enabled = !updateState.checking,
            colors = snapVmPrimaryButtonColors(tokens),
            shape = tokens.buttonShape(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_check_app_updates_btn")
        ) {
            if (updateState.checking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Checking GitHub Releases...", maxLines = 1, softWrap = false)
            } else {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Check GitHub Releases Now", maxLines = 1, softWrap = false)
            }
        }

        // Quick Links: GitHub Repo, Releases, Live Website
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { openExternalUrl(AppUpdateManager.GITHUB_REPO_URL) },
                shape = tokens.buttonShape(),
                modifier = Modifier.testTag("settings_open_github_repo_btn")
            ) {
                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("GitHub Repo", maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                onClick = { openExternalUrl(AppUpdateManager.GITHUB_RELEASES_URL) },
                shape = tokens.buttonShape(),
                modifier = Modifier.testTag("settings_open_github_releases_btn")
            ) {
                Icon(Icons.Default.NewReleases, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("All Releases", maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                onClick = { openExternalUrl(AppUpdateManager.OFFICIAL_WEBSITE_URL) },
                shape = tokens.buttonShape(),
                modifier = Modifier.testTag("settings_open_official_website_btn")
            ) {
                Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Website", maxLines = 1, softWrap = false)
            }
        }
    }
}
