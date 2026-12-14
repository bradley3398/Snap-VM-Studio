package com.ruralerides.snapvm.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ruralerides.snapvm.engine.DiscoveredLanPeer
import com.ruralerides.snapvm.engine.LanRemoteServerAndQr
import com.ruralerides.snapvm.engine.SharedFolderFileItem

/**
 * Live LAN mDNS/NSD Peer Discovery, QR Web File Drop Portal & Multi-Bridge Control Sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanDiscoveryAndDropSheet(
    peers: List<DiscoveredLanPeer>,
    isDiscovering: Boolean,
    isAdvertising: Boolean,
    nsdStatusText: String,
    shareRunning: Boolean,
    shareLanMode: Boolean,
    lanDropUrl: String,
    lanDropToken: String,
    guestWebDavPath: String,
    sharedFiles: List<SharedFolderFileItem>,
    onDismiss: () -> Unit,
    onToggleDiscovery: (Boolean) -> Unit,
    onToggleLanDropServer: (Boolean) -> Unit,
    onUploadFileToDrop: () -> Unit,
    onDeleteDropFile: (SharedFolderFileItem) -> Unit,
    onConnectLanPeer: (DiscoveredLanPeer) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val qrBitmap: Bitmap? = remember(lanDropUrl, shareLanMode, shareRunning) {
        if (shareRunning && shareLanMode && lanDropUrl.isNotBlank()) {
            LanRemoteServerAndQr.generateQrBitmap(lanDropUrl, sizePx = 380)
        } else {
            null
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
                        text = "LAN VM Discovery & QR Drop Portal",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = nsdStatusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                Icon(Icons.Filled.QrCode2, contentDescription = null, tint = scheme.primary)
            }

            // QR Web File Drop Portal Card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, scheme.outline.copy(alpha = 0.35f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Wi-Fi LAN Drop Portal + Token", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Drag-and-drop installers & files from any phone/PC on your Wi-Fi",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = shareRunning && shareLanMode,
                            onCheckedChange = onToggleLanDropServer,
                            modifier = Modifier.testTag("lan_drop_toggle_switch")
                        )
                    }

                    if (shareRunning && lanDropUrl.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (qrBitmap != null) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = "LAN Drop QR Code",
                                    modifier = Modifier.size(116.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("URL: $lanDropUrl", style = MaterialTheme.typography.labelSmall)
                                if (lanDropToken.isNotBlank()) {
                                    Text("OTP Token: $lanDropToken", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = scheme.primary)
                                }
                                Text("Guest WebDAV: $guestWebDavPath", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                OutlinedButton(
                                    onClick = { clipboard.setText(AnnotatedString(lanDropUrl)) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("lan_copy_url_button")
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Copy Portal URL")
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onUploadFileToDrop,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("lan_add_drop_file_button")
                        ) {
                            Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Stage File to Drop")
                        }
                    }

                    if (sharedFiles.isNotEmpty()) {
                        HorizontalDivider(color = scheme.outline.copy(alpha = 0.25f))
                        sharedFiles.take(5).forEach { fileItem ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${fileItem.name} (${fileItem.sizeBytes / 1024L} KB)",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1
                                )
                                IconButton(
                                    onClick = { onDeleteDropFile(fileItem) },
                                    modifier = Modifier.testTag("lan_delete_file_${fileItem.name}")
                                ) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Remove ${fileItem.name}")
                                }
                            }
                        }
                    }
                }
            }

            // NSD mDNS Peer Discovery Card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, scheme.outline.copy(alpha = 0.35f))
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Lan, contentDescription = null, tint = scheme.secondary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text("mDNS / NSD LAN Peers (${peers.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = if (isAdvertising) "Broadcasting this device on Wi-Fi" else "Scan for SnapVM & VNC hosts",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(
                            onClick = { onToggleDiscovery(!isDiscovering) },
                            modifier = Modifier.testTag("lan_nsd_scan_button")
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = if (isDiscovering) "Stop Scan" else "Scan LAN")
                        }
                    }

                    if (peers.isEmpty()) {
                        Text(
                            text = if (isDiscovering) "Listening for _snapvm._tcp and _rfb._tcp services on your Wi-Fi..." else "Tap Scan to discover nearby VNC displays and SnapVM drop portals.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                    } else {
                        peers.forEach { peer ->
                            HorizontalDivider(color = scheme.outline.copy(alpha = 0.2f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(peer.displayTitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text("${peer.kind.label} • ${peer.hostIp}:${peer.port}", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                }
                                OutlinedButton(
                                    onClick = { onConnectLanPeer(peer) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("lan_connect_peer_${peer.port}")
                                ) {
                                    Text("Open")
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
