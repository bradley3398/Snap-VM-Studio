package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.ui.theme.LocalSnapVmThemeTokens
import com.ruralerides.snapvm.ui.theme.buttonShape
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipBorder
import com.ruralerides.snapvm.ui.theme.snapVmFilterChipColors
import com.ruralerides.snapvm.ui.theme.snapVmPrimaryButtonColors

/**
 * Normalizes multi-character clipboard / IME text (including Samsung Keyboard clipboard chips)
 * before sending keystrokes into a guest VM.
 */
fun normalizeGuestKeyboardPasteText(raw: String): String {
    if (raw.isEmpty()) return ""
    val sb = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        val ch = raw[i]
        when (ch) {
            '\r' -> {
                sb.append('\n')
                if (i + 1 < raw.length && raw[i + 1] == '\n') i++
            }
            '\u2018', '\u2019', '\u2032' -> sb.append('\'')
            '\u201C', '\u201D', '\u2033' -> sb.append('"')
            '\u2013', '\u2014' -> sb.append('-')
            '\u00A0' -> sb.append(' ')
            '\u0000' -> Unit
            else -> sb.append(ch)
        }
        i++
    }
    return sb.toString()
}

/**
 * Computes the newly inserted substring from a soft-keyboard proxy `TextFieldValue` diff,
 * handling both normal appends AND Samsung Keyboard sentinel-replacement pastes where
 * `newText.length == prevText.length`.
 */
fun computeImeInsertedText(prevText: String, newText: String): String {
    if (newText == prevText) return ""
    if (newText.startsWith(prevText)) return newText.substring(prevText.length)
    // Sentinel replacement (e.g., Samsung Keyboard replaces " " with pasted "a" or "hello")
    var prefix = 0
    val minLen = minOf(prevText.length, newText.length)
    while (prefix < minLen && prevText[prefix] == newText[prefix]) prefix++
    var suffix = 0
    while (suffix < minLen - prefix &&
        prevText[prevText.length - 1 - suffix] == newText[newText.length - 1 - suffix]
    ) {
        suffix++
    }
    val end = newText.length - suffix
    return if (end > prefix) newText.substring(prefix, end) else ""
}

/**
 * Compact QubeVM-inspired Display Backend & VMVGA 3D Help Dialog (`?` / `(i)` button).
 */
@Composable
fun DisplayBackendHelpDialog(
    activeDisplayBackend: String = "",
    activeVgaCard: String = "",
    onDismiss: () -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp)
                .testTag("display_backend_help_dialog")
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .heightIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                        contentDescription = null,
                        tint = tokens.primaryAccent,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Display & 3D Acceleration Guide",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close display guide")
                    }
                }

                if (activeDisplayBackend.isNotBlank() || activeVgaCard.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (activeDisplayBackend.isNotBlank()) {
                            Text(
                                text = "Display: $activeDisplayBackend",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.primaryAccent
                            )
                        }
                        if (activeVgaCard.isNotBlank()) {
                            Text(
                                text = "GPU: $activeVgaCard",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DisplayGuideRow(
                        title = "QGE Native (Zero-Copy AHB/memfd)",
                        body = "Crash-isolated QubeVM-style native display engine. QEMU runs in its own child process and streams 3D DXVK frames via AHardwareBuffer (ASurfaceTransaction_setBuffer) and 2D/SeaBIOS frames via double-buffered memfd over a local AF_UNIX socket, paced to your VM Refresh Rate (30-120 Hz) with automatic fallback to VNC on stock binaries."
                    )
                    DisplayGuideRow(
                        title = "VNC (Universal Fallback & Default)",
                        body = "Best universal fallback for Windows 7/Vista Aero (VMVGA + DXVK), Linux desktops, and ARM64 VMs. Uses 62.5 Hz refresh cadence over local IPC with automatic desktop resize and Samsung Keyboard clipboard paste."
                    )
                    DisplayGuideRow(
                        title = "SPICE (Stock x86_64)",
                        body = "Adds integrated SPICE audio/clipboard on stock x86_64 builds. VMVGA Aero VMs automatically switch to VNC/QGE because the QEMU 11.2.0 VMVGA build uses native AAudio."
                    )
                    DisplayGuideRow(
                        title = "RDP / Headless",
                        body = "Turns off local video rendering (-display none) for maximum CPU speed when connecting via 127.0.0.1:3389 or an external client."
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    DisplayGuideRow(
                        title = "Windows 7 Aero Glass (VMVGA + DXVK-Native)",
                        body = "1. Select GPU: vmvga-aero-dxvk (emits vmport=on, vgamem_mb=<VRAM>, and vgpu=9/10/11 — use vmvga (9.0c) for Win7/Vista Aero WDDM 1.1/D3D9Ex, or 10/11 for experimental Win10/11).\n" +
                            "2. Mount your extracted VMware SVGA3D WDDM 8.17.03 .inf disc in CD-ROM 2 (cdrom1).\n" +
                            "3. Run SETUP_AERO.CMD from SnapDrivers.iso to install via pnputil (no VMware hypervisor check), reboot, and run winsat dwm."
                    )
                    DisplayGuideRow(
                        title = "VMVGA 3D Internals (qemus/qemu-vmvga / 808x/VMM / QubeVM)",
                        body = "Compiled from 6 modules: vmware_vga.c (PCI/FIFO/2D), vmware_vga_3d.c (SVGA3D, GBObjects/MOBs, GART, D3D9 cpu-shadow PresentBlt & async readback), vmware_vga_vgpu10.c (DX10/11 COTables & shaders), vmware_vga_dxvk.c (dlopen libdxvk_d3d9/d3d11), vmware_vga_dxvk_wsi.c (Android AImageReader/HEADLESS WSI), and vmport.c (requires i8042 enabled to report vmport-svga-caps)."
                    )
                    DisplayGuideRow(
                        title = "Video Memory (VRAM / vgamem_mb)",
                        body = "Power-of-two sizing matches QEMU & libvirt BAR rules. Use 64 MB for 2D/retro desktops, 128 MB (Auto sweet spot) for Win7 Aero Glass at 720p-1080p, 256 MB for 1440p/dual-monitor, or 512 MB for heavy 3D surfaces."
                    )
                    DisplayGuideRow(
                        title = "Linux 3D (VirGL / Venus / vmwgfx)",
                        body = "Use virtio-vga-gl / virtio-gpu-gl-pci for VirGL 3D, virtio-vga-venus for Vulkan Venus (hostmem=2G, blob=true), or vmvga-aero-dxvk (Auto VGPU) for the inbox Linux vmwgfx driver."
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(
                        onClick = onDismiss,
                        colors = snapVmPrimaryButtonColors(tokens),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.testTag("display_backend_help_done_button")
                    ) {
                        Text("Got It")
                    }
                }
            }
        }
    }
}

@Composable
private fun DisplayGuideRow(title: String, body: String) {
    val tokens = LocalSnapVmThemeTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = tokens.textPrimary
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = tokens.textSecondary
        )
    }
}

/**
 * Reusable power-of-two Video Memory (`vgamem_mb`) selector matching QubeVM, QEMU, and libvirt.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VramSizeSelectorRow(
    vgaCard: String,
    selectedVramMb: Int,
    isAero3dActive: Boolean,
    tagPrefix: String,
    onSelectVramMb: (Int) -> Unit
) {
    val tokens = LocalSnapVmThemeTokens.current
    val effectiveMb = QemuNextGenGpuAndAeroEngine.resolveEffectiveVramMb(
        vgaCard = vgaCard,
        requestedVramMb = selectedVramMb,
        isAero3dActive = isAero3dActive
    )
    val applies = QemuNextGenGpuAndAeroEngine.vramSizeAppliesToCard(vgaCard)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = if (applies) {
                "Video Memory (VRAM / vgamem_mb — Effective: $effectiveMb MB):"
            } else {
                "Video Memory (VRAM — Auto-managed by $vgaCard):"
            },
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textSecondary
        )
        if (applies) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                QemuNextGenGpuAndAeroEngine.VRAM_SIZE_OPTIONS.forEach { (mb, label) ->
                    val isSelected = QemuNextGenGpuAndAeroEngine.normalizeVramMb(selectedVramMb) == mb
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectVramMb(mb) },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                        colors = snapVmFilterChipColors(tokens),
                        border = snapVmFilterChipBorder(tokens, isSelected),
                        shape = tokens.buttonShape(),
                        modifier = Modifier.testTag("${tagPrefix}_vram_chip_$mb")
                    )
                }
            }
            Text(
                text = when {
                    effectiveMb >= 512 -> "512 MB: heavy 3D / multi-head; uses extra host RAM and PCI BAR space."
                    effectiveMb >= 256 -> "256 MB: great for 1080p/1440p desktops, dual monitors, and D3D9/D3D11 surfaces."
                    effectiveMb >= 128 -> "128 MB: recommended sweet spot for Windows 7/Vista Aero Glass (VMVGA + DXVK)."
                    else -> "16-64 MB: best for 2D desktops, retro Windows 9x/XP, and low-RAM devices."
                },
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary.copy(alpha = 0.85f)
            )
        }
    }
}
