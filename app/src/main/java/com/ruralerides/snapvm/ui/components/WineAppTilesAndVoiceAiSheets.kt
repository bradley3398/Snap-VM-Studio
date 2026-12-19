package com.ruralerides.snapvm.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.core.content.ContextCompat
import com.ruralerides.snapvm.engine.LiveAutoTuneProposal
import com.ruralerides.snapvm.engine.SnappyAiOrchestrator
import com.ruralerides.snapvm.engine.VoiceCopilotState
import com.ruralerides.snapvm.engine.VoiceListenStatus
import com.ruralerides.snapvm.engine.WineAppTileModel

/**
 * Direct Wine App Tile Grid & Sheet with 1-tap launch, PE-header Auto-Profile synthesis,
 * and Android Home Screen shortcut pinning.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WineAppTilesSheet(
    containerName: String,
    tiles: List<WineAppTileModel>,
    onDismiss: () -> Unit,
    onRefreshTiles: () -> Unit,
    onLaunchAppTile: (WineAppTileModel) -> Unit,
    onAutoProfileAppTile: (WineAppTileModel) -> Unit,
    onPinAppTileToHome: (WineAppTileModel) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "$containerName — App Tiles (${tiles.size})",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Direct launch, PE/IAT auto-profiling & Home Screen pins",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = onRefreshTiles,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wine_tiles_refresh_button")
                ) {
                    Text("Scan")
                }
            }

            if (tiles.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = scheme.surfaceVariant.copy(alpha = 0.45f)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Icon(Icons.Filled.Apps, contentDescription = null, tint = scheme.primary)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "No Windows .exe tiles discovered inside C:\\ yet. Install an app or open Wine File Manager to stage one.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                tiles.forEach { tile ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = scheme.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, scheme.outline.copy(alpha = 0.32f))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tile.app.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = "${tile.peArchLabel} • ${tile.badgeSummary}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.primary,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = tile.app.guestCommand,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { onLaunchAppTile(tile) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("wine_tile_launch_${tile.app.id}")
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Launch")
                                }
                                OutlinedButton(
                                    onClick = { onAutoProfileAppTile(tile) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("wine_tile_autoprofile_${tile.app.id}")
                                ) {
                                    Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Tune")
                                }
                                IconButton(
                                    onClick = { onPinAppTileToHome(tile) },
                                    modifier = Modifier.testTag("wine_tile_pin_${tile.app.id}")
                                ) {
                                    Icon(Icons.Filled.PushPin, contentDescription = "Pin ${tile.app.title} to Home")
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

/**
 * Interactive Voice Co-Pilot, Live Vision Screen Reader & Reversible Auto-Tuner Sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnappyVoiceAndVisionSheet(
    title: String,
    voiceState: VoiceCopilotState,
    autoTuneProposal: LiveAutoTuneProposal,
    latestResponse: SnappyAiOrchestrator.SnappyResponse?,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onStartVoiceQuery: () -> Unit,
    onStopVoiceQuery: () -> Unit,
    onToggleSpeakLatest: () -> Unit,
    onInspectLiveScreen: () -> Unit,
    onApplyAutoTune: () -> Unit,
    onRollbackLastPlaybook: () -> Unit
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var micPermissionNotice by remember { mutableStateOf<String?>(null) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            micPermissionNotice = null
            onStartVoiceQuery()
        } else {
            micPermissionNotice = "Microphone permission is required for hands-free Voice Co-Pilot."
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Live Screen Vision Reader • 2-Way Voice Co-Pilot • Undoable Auto-Tuner",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = scheme.primary)
            }

            if (isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            // Two-Way Voice & Live Vision Controls
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, scheme.outline.copy(alpha = 0.35f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val isListening = voiceState.status == VoiceListenStatus.LISTENING
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (isListening) {
                                    onStopVoiceQuery()
                                } else {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) {
                                        micPermissionNotice = null
                                        onStartVoiceQuery()
                                    } else {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("snappy_voice_mic_button")
                        ) {
                            Icon(
                                imageVector = if (isListening) Icons.Filled.MicOff else Icons.Filled.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isListening) "Stop Mic" else "Ask by Voice")
                        }
                        OutlinedButton(
                            onClick = onInspectLiveScreen,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("snappy_vision_capture_button")
                        ) {
                            Icon(Icons.Filled.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Read Screen")
                        }
                    }

                    val notice = micPermissionNotice
                    if (notice != null) {
                        Text(notice, style = MaterialTheme.typography.bodySmall, color = scheme.error)
                    } else if (!voiceState.lastError.isNullOrBlank()) {
                        Text(voiceState.lastError, style = MaterialTheme.typography.bodySmall, color = scheme.error)
                    } else if (voiceState.partialTranscript.isNotBlank()) {
                        Text("Heard: \"${voiceState.partialTranscript}\"", style = MaterialTheme.typography.bodySmall, color = scheme.primary)
                    }
                }
            }

            // Live Auto-Tuner Card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, scheme.outline.copy(alpha = 0.35f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Speed, contentDescription = null, tint = scheme.secondary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(autoTuneProposal.headline, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    Text(autoTuneProposal.rationale, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    Text(autoTuneProposal.expectedGainSummary, style = MaterialTheme.typography.labelSmall, color = scheme.primary)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onApplyAutoTune,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("snappy_apply_autotune_button")
                        ) {
                            Text("Auto-Tune Now (${autoTuneProposal.steps.size})")
                        }
                        OutlinedButton(
                            onClick = onRollbackLastPlaybook,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("snappy_undo_autotune_button")
                        ) {
                            Text("Undo")
                        }
                    }
                }
            }

            if (latestResponse != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = scheme.primaryContainer.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.3f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${latestResponse.rootCause} • ${latestResponse.sourceMode}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = scheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = onToggleSpeakLatest,
                                modifier = Modifier.testTag("snappy_tts_speak_button")
                            ) {
                                Icon(
                                    imageVector = if (voiceState.isSpeaking) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                                    contentDescription = "Speak diagnosis aloud"
                                )
                            }
                        }
                        HorizontalDivider(color = scheme.outline.copy(alpha = 0.2f))
                        Text(latestResponse.reply, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
