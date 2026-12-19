package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.WineAudioBridgeServer

/**
 * Unified Multi-Session Switcher Strip displaying every live QEMU (`5900–5909`),
 * Wine/Proton (`:1–:9`), and SnapLinux (`:10–:19`) session so users can switch viewers
 * seamlessly without tearing down any other running engine.
 */
@Composable
fun SnapMultiSessionSwitcherStrip(
    currentSessionKey: String? = null,
    onSelectSession: (SnapDisplayPortPool.ActiveSessionEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    val sessions by SnapDisplayPortPool.activeSessions.collectAsState()
    if (sessions.isEmpty()) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("snap_multi_session_switcher"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val palette = resolveSnapLogoPalette()
        sessions.forEach { entry ->
            val isCurrent = entry.sessionKey == currentSessionKey
            val logoKind = SnapEcosystemLogoKind.forSessionEngine(entry.engine, entry.title)
            val accent = primaryTintForLogo(logoKind, palette)
            Surface(
                onClick = { onSelectSession(entry) },
                color = if (isCurrent) accent.copy(alpha = 0.22f) else palette.surface.copy(alpha = 0.92f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (isCurrent) accent else palette.border),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("session_pill_${entry.engine.name.lowercase()}_${entry.ownerId}")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SnapEcosystemLogo(
                        kind = logoKind,
                        size = 24.dp,
                        style = SnapLogoBadgeStyle.CIRCLE_GLOW,
                        palette = palette,
                        contentDescription = entry.engine.label
                    )
                    Column {
                        Text(
                            text = entry.title,
                            color = palette.onSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = entry.endpointLabel,
                            color = accent,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

/**
 * Per-engine PulseAudio TCP (`127.0.0.1:4713`) Mixer Panel providing independent
 * volume & mute sliders for Linux, Wine/Proton, and QEMU plus mic passthrough toggle.
 */
@Composable
fun SnapPerEngineAudioMixerCard(
    modifier: Modifier = Modifier
) {
    val mixer by WineAudioBridgeServer.mixerState.collectAsState()
    Surface(
        color = Color(0xFF0B1220),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Color(0xFF1E293B)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("snap_per_engine_audio_mixer")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "PulseAudio Mixer (${WineAudioBridgeServer.currentServerEndpoint()})",
                    color = Color(0xFF38BDF8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (mixer.micPassthroughEnabled) Icons.Default.Mic else Icons.Default.MicOff,
                        contentDescription = "Microphone Passthrough",
                        tint = if (mixer.micPassthroughEnabled) Color(0xFF34D399) else Color(0xFF64748B),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Mic", color = Color(0xFFCBD5E1), fontSize = 11.sp)
                    Spacer(Modifier.width(6.dp))
                    Switch(
                        checked = mixer.micPassthroughEnabled,
                        onCheckedChange = { WineAudioBridgeServer.setMicPassthrough(it) },
                        modifier = Modifier.testTag("mixer_mic_passthrough_switch")
                    )
                }
            }
            val palette = resolveSnapLogoPalette()
            AudioMixerRow(
                label = "Linux",
                logoKind = SnapEcosystemLogoKind.LINUX,
                accent = primaryTintForLogo(SnapEcosystemLogoKind.LINUX, palette),
                volume = mixer.linuxVolume,
                muted = mixer.linuxMuted,
                onVolumeChange = { WineAudioBridgeServer.setEngineVolume(SnapDisplayPortPool.EngineKind.LINUX, it) },
                onToggleMute = { WineAudioBridgeServer.setEngineMuted(SnapDisplayPortPool.EngineKind.LINUX, !mixer.linuxMuted) }
            )
            AudioMixerRow(
                label = "Wine",
                logoKind = SnapEcosystemLogoKind.WINE,
                accent = primaryTintForLogo(SnapEcosystemLogoKind.WINE, palette),
                volume = mixer.wineVolume,
                muted = mixer.wineMuted,
                onVolumeChange = { WineAudioBridgeServer.setEngineVolume(SnapDisplayPortPool.EngineKind.WINE, it) },
                onToggleMute = { WineAudioBridgeServer.setEngineMuted(SnapDisplayPortPool.EngineKind.WINE, !mixer.wineMuted) }
            )
            AudioMixerRow(
                label = "QEMU",
                logoKind = SnapEcosystemLogoKind.QEMU,
                accent = primaryTintForLogo(SnapEcosystemLogoKind.QEMU, palette),
                volume = mixer.qemuVolume,
                muted = mixer.qemuMuted,
                onVolumeChange = { WineAudioBridgeServer.setEngineVolume(SnapDisplayPortPool.EngineKind.QEMU, it) },
                onToggleMute = { WineAudioBridgeServer.setEngineMuted(SnapDisplayPortPool.EngineKind.QEMU, !mixer.qemuMuted) }
            )
        }
    }
}

@Composable
private fun AudioMixerRow(
    label: String,
    logoKind: SnapEcosystemLogoKind,
    accent: Color,
    volume: Float,
    muted: Boolean,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SnapEcosystemLogo(
            kind = logoKind,
            size = 20.dp,
            style = SnapLogoBadgeStyle.CIRCLE_GLOW,
            contentDescription = label
        )
        Spacer(Modifier.width(4.dp))
        IconButton(
            onClick = onToggleMute,
            modifier = Modifier.testTag("mixer_mute_${label.lowercase()}")
        ) {
            Icon(
                imageVector = if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = if (muted) "Unmute $label" else "Mute $label",
                tint = if (muted) Color(0xFFEF4444) else accent,
                modifier = Modifier.size(20.dp)
            )
        }
        Text(
            text = label,
            color = Color(0xFFE2E8F0),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(48.dp)
        )
        Slider(
            value = if (muted) 0f else volume,
            onValueChange = { onVolumeChange(it) },
            valueRange = 0f..1.5f,
            modifier = Modifier
                .weight(1f)
                .height(36.dp)
                .testTag("mixer_slider_${label.lowercase()}"),
            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent)
        )
        Text(
            text = "${((if (muted) 0f else volume) * 100).toInt()}%",
            color = Color(0xFF94A3B8),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(40.dp)
        )
    }
}
