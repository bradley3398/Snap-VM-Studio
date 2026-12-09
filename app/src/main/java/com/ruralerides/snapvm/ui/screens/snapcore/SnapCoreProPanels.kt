package com.ruralerides.snapvm.ui.screens.snapcore

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowLeft
import androidx.compose.material.icons.filled.ArrowRight
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.BlankDiskPreset
import com.ruralerides.snapvm.engine.SnapCoreAssembleResult
import com.ruralerides.snapvm.engine.SnapCoreDriveSlot
import com.ruralerides.snapvm.engine.SnapCoreMediaSlotsState
import com.ruralerides.snapvm.engine.SnapCoreMicroAssembler
import com.ruralerides.snapvm.engine.SnapCoreOpcodeTraceEntry
import com.ruralerides.snapvm.engine.SnapCoreVmProfile
import com.ruralerides.snapvm.engine.SnapCoreVmSnapshot
import com.ruralerides.snapvm.engine.SnapCoreX86Cpu
import com.ruralerides.snapvm.engine.SnapCoreX86Disassembler
import com.ruralerides.snapvm.engine.SnapCoreX86Registers
import com.ruralerides.snapvm.engine.SnapCoreX86Telemetry
import com.ruralerides.snapvm.engine.SnapUefiBootDeviceId
import com.ruralerides.snapvm.engine.VirtualEthernetFrame
import com.ruralerides.snapvm.engine.VirtualFatFileEntry
import com.ruralerides.snapvm.engine.VirtualFatFileInput
import com.ruralerides.snapvm.engine.VirtualHttpFetchResponse
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val PanelCardBg = Color(0xFF131C2E)
private val PanelBorder = Color(0xFF26354E)
private val PanelCyan = Color(0xFF38BDF8)
private val PanelMint = Color(0xFF34D399)
private val PanelAmber = Color(0xFFFBBF24)
private val PanelText = Color(0xFFF1F5F9)
private val PanelMuted = Color(0xFF94A3B8)

/**
 * 1. Mobile-Friendly Control Dock (F2, DEL, F12, ESC, TAB, Ctrl+Alt+Del, Arrow D-Pad + Enter, Touchpad Mode).
 */
@Composable
fun SnapCoreMobileControlDock(
    touchpadEnabled: Boolean,
    onToggleTouchpad: () -> Unit,
    onPressF2: () -> Unit,
    onPressDel: () -> Unit,
    onPressF12: () -> Unit,
    onPressEsc: () -> Unit,
    onPressTab: () -> Unit,
    onCtrlAltDel: () -> Unit,
    onArrowUp: () -> Unit,
    onArrowDown: () -> Unit,
    onArrowLeft: () -> Unit,
    onArrowRight: () -> Unit,
    onEnter: () -> Unit,
    onTouchpadDrag: (Float, Float) -> Unit,
    onTouchpadClick: () -> Unit,
    onSendText: (String) -> Unit
) {
    var quickInput by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(PanelCardBg)
            .border(1.dp, PanelBorder, RoundedCornerShape(10.dp))
            .padding(8.dp)
            .testTag("snapcore_mobile_control_dock"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // One-tap firmware & hotkey row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            DockKeyButton("F2", PanelCyan, onPressF2)
            DockKeyButton("DEL", PanelCyan, onPressDel)
            DockKeyButton("F12", PanelMint, onPressF12)
            DockKeyButton("ESC", PanelAmber, onPressEsc)
            DockKeyButton("TAB", PanelText, onPressTab)
            DockKeyButton("Ctrl+Alt+Del", Color(0xFFF87171), onCtrlAltDel)
            FilterChip(
                selected = touchpadEnabled,
                onClick = onToggleTouchpad,
                label = { Text(if (touchpadEnabled) "Touchpad ON" else "Touchpad", fontSize = 10.sp) }
            )
        }

        // D-Pad + Enter OR Touchpad Gesture Pad
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (touchpadEnabled) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(74.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF0A101E))
                        .border(1.dp, PanelCyan.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                onTouchpadDrag(dragAmount.x, dragAmount.y)
                            }
                        }
                        .clickable { onTouchpadClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("Drag to move UEFI cursor • Tap to Click", color = PanelCyan, fontSize = 10.sp)
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(onClick = onArrowLeft, modifier = Modifier.size(36.dp).background(Color(0xFF1E293B), RoundedCornerShape(8.dp))) {
                        Icon(Icons.Default.ArrowLeft, contentDescription = "Left", tint = PanelText)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(onClick = onArrowUp, modifier = Modifier.size(36.dp).background(Color(0xFF1E293B), RoundedCornerShape(8.dp))) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = "Up", tint = PanelText)
                        }
                        IconButton(onClick = onArrowDown, modifier = Modifier.size(36.dp).background(Color(0xFF1E293B), RoundedCornerShape(8.dp))) {
                            Icon(Icons.Default.ArrowDownward, contentDescription = "Down", tint = PanelText)
                        }
                    }
                    IconButton(onClick = onArrowRight, modifier = Modifier.size(36.dp).background(Color(0xFF1E293B), RoundedCornerShape(8.dp))) {
                        Icon(Icons.Default.ArrowRight, contentDescription = "Right", tint = PanelText)
                    }
                }
                Button(onClick = onEnter, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                    Text("ENTER", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Text send input for live guest keyboard
            OutlinedTextField(
                value = quickInput,
                onValueChange = { quickInput = it },
                placeholder = { Text("Type keys...", fontSize = 10.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = {
                    if (quickInput.isNotEmpty()) {
                        onSendText(quickInput)
                        quickInput = ""
                    } else {
                        onEnter()
                    }
                },
                modifier = Modifier.size(40.dp).background(PanelCyan.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
            ) {
                Icon(Icons.Default.Send, contentDescription = "Send Keys", tint = PanelCyan)
            }
        }
    }
}

@Composable
private fun DockKeyButton(label: String, tint: Color, onClick: () -> Unit) {
    Surface(
        color = Color(0xFF1B273F),
        shape = RoundedCornerShape(6.dp),
        border = androidx.compose.foundation.BorderStroke(0.8.dp, tint.copy(alpha = 0.5f)),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
        )
    }
}

/**
 * 2. Live CPU Debugger, Breakpoints, RAM Hex + ASCII Inspector (with modified-byte highlight) & Rolling 500-Opcode Trace Log.
 */
@Composable
fun SnapCoreDebuggerPanel(
    cpu: SnapCoreX86Cpu,
    registers: SnapCoreX86Registers,
    telemetry: SnapCoreX86Telemetry,
    breakpoints: Set<Int>,
    ramRevision: Long,
    onTogglePause: () -> Unit,
    onStep: () -> Unit,
    onReset: () -> Unit,
    onAddBreakpoint: (Int) -> Unit,
    onRemoveBreakpoint: (Int) -> Unit,
    onExportTraceTxt: () -> Unit
) {
    var bpInput by remember { mutableStateOf("0x7C00") }
    var hexBaseAddr by remember { mutableIntStateOf(0x7C00) }
    var prevSlice by remember { mutableStateOf<ByteArray?>(null) }
    var prevAddr by remember { mutableIntStateOf(-1) }
    var showTraceLog by remember { mutableStateOf(false) }

    val currentSlice = remember(hexBaseAddr, ramRevision) {
        cpu.readMemorySlice(hexBaseAddr, 128)
    }
    val diffMask = remember(currentSlice, hexBaseAddr) {
        val old = if (prevAddr == hexBaseAddr) prevSlice else null
        BooleanArray(currentSlice.size) { i -> old != null && i < old.size && old[i] != currentSlice[i] }.also {
            prevSlice = currentSlice.copyOf()
            prevAddr = hexBaseAddr
        }
    }
    val traceEntries: List<SnapCoreOpcodeTraceEntry> = remember(ramRevision, showTraceLog) {
        if (showTraceLog) cpu.getOpcodeTraceLog().takeLast(60).reversed() else emptyList()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(6.dp)
            .testTag("snapcore_debugger_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Execution Controls
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = onTogglePause, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), modifier = Modifier.weight(1f)) {
                Icon(if (telemetry.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (telemetry.isPaused) "Resume" else "Pause", fontSize = 11.sp)
            }
            OutlinedButton(onClick = onStep, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("Step", fontSize = 11.sp)
            }
            OutlinedButton(onClick = onReset, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("Reset", fontSize = 11.sp)
            }
        }

        telemetry.hitBreakpointAddr?.let { hit ->
            Text(
                text = String.format(Locale.US, "BREAKPOINT HIT @ 0x%05X — Paused (tap Step or Resume)", hit),
                color = PanelAmber,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }

        // Registers Grid
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(PanelCardBg)
                .border(1.dp, PanelBorder, RoundedCornerShape(8.dp))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = String.format(
                    Locale.US,
                    "AX=%04X  BX=%04X  CX=%04X  DX=%04X",
                    registers.ax, registers.bx, registers.cx, registers.dx
                ),
                color = PanelText, fontSize = 11.sp, fontFamily = FontFamily.Monospace
            )
            Text(
                text = String.format(
                    Locale.US,
                    "SI=%04X  DI=%04X  BP=%04X  SP=%04X",
                    registers.si, registers.di, registers.bp, registers.sp
                ),
                color = PanelText, fontSize = 11.sp, fontFamily = FontFamily.Monospace
            )
            Text(
                text = String.format(
                    Locale.US,
                    "CS:IP=%04X:%04X  DS=%04X  ES=%04X  SS=%04X",
                    registers.cs, registers.ip, registers.ds, registers.es, registers.ss
                ),
                color = PanelCyan, fontSize = 11.sp, fontFamily = FontFamily.Monospace
            )
            Text(
                text = "FLAGS=${String.format(Locale.US, "%04X", registers.flags)} [CF=${if (registers.cf) 1 else 0} ZF=${if (registers.zf) 1 else 0} SF=${if (registers.sf) 1 else 0} OF=${if (registers.of) 1 else 0} IF=${if (registers.ifFlag) 1 else 0}]  CR0=${String.format(Locale.US, "%08X", telemetry.cr0)} A20=${if (telemetry.a20Enabled) "ON" else "OFF"}",
                color = PanelMint, fontSize = 10.sp, fontFamily = FontFamily.Monospace
            )
        }

        // Breakpoints
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = bpInput,
                onValueChange = { bpInput = it },
                label = { Text("Breakpoint Hex", fontSize = 10.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    val parsed = bpInput.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16)
                    if (parsed != null) onAddBreakpoint(parsed)
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text("+ BP", fontSize = 11.sp)
            }
            OutlinedButton(
                onClick = { onAddBreakpoint(0x7C00) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Text("0x7C00", fontSize = 10.sp)
            }
        }
        if (breakpoints.isNotEmpty()) {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                breakpoints.forEach { bp ->
                    FilterChip(
                        selected = true,
                        onClick = { onRemoveBreakpoint(bp) },
                        label = { Text(String.format(Locale.US, "BP 0x%05X ×", bp), fontSize = 10.sp) }
                    )
                }
            }
        }

        // RAM Hex + ASCII Inspector
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            listOf("0x0000 IVT" to 0x0000, "0x7C00 Boot" to 0x7C00, "0xB8000 VRAM" to 0xB8000, "0xF0000 SMBIOS" to 0xF0000).forEach { (lbl, addr) ->
                FilterChip(
                    selected = hexBaseAddr == addr,
                    onClick = { hexBaseAddr = addr },
                    label = { Text(lbl, fontSize = 10.sp) }
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF070B14))
                .border(1.dp, PanelBorder, RoundedCornerShape(8.dp))
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            for (row in 0 until 8) {
                val off = row * 16
                val addr = hexBaseAddr + off
                val hexPart = (0 until 16).joinToString(" ") { col ->
                    String.format(Locale.US, "%02X", currentSlice[off + col].toInt() and 0xFF)
                }
                val asciiPart = (0 until 16).map { col ->
                    val b = currentSlice[off + col].toInt() and 0xFF
                    if (b in 32..126) b.toChar() else '.'
                }.joinToString("")
                val rowModified = (0 until 16).any { col -> diffMask[off + col] }
                Text(
                    text = String.format(Locale.US, "%05X: %s  %s", addr, hexPart, asciiPart),
                    color = if (rowModified) PanelAmber else Color(0xFFCBD5E1),
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Clip
                )
            }
        }

        // Rolling 500-Opcode Trace Log Toggle + Export
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = showTraceLog,
                onClick = { showTraceLog = !showTraceLog },
                label = { Text("Opcode Trace (${cpu.getOpcodeTraceLog().size}/500)", fontSize = 10.sp) }
            )
            OutlinedButton(onClick = onExportTraceTxt, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Export .txt", fontSize = 10.sp)
            }
        }
        if (showTraceLog) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 140.dp)
                    .verticalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF04070E))
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                traceEntries.forEach { entry ->
                    Text(entry.formatLine(), color = PanelMint, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

/**
 * 3. Instant VM Snapshots Panel (Save, Restore, Clone, Delete, Export/Import .snap JSON).
 */
@Composable
fun SnapCoreSnapshotsPanel(
    snapshots: List<SnapCoreVmSnapshot>,
    onSaveSnapshot: (String) -> Unit,
    onRestoreSnapshot: (SnapCoreVmSnapshot) -> Unit,
    onCloneSnapshot: (String) -> Unit,
    onDeleteSnapshot: (String) -> Unit,
    onExportSnapshot: (String) -> Unit,
    onImportSnapshot: () -> Unit
) {
    var labelInput by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("MM/dd HH:mm:ss", Locale.US) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(6.dp)
            .testTag("snapcore_snapshots_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = labelInput,
                onValueChange = { labelInput = it },
                placeholder = { Text("Snapshot label...", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = { onSaveSnapshot(labelInput); labelInput = "" }) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Save", fontSize = 11.sp)
            }
            OutlinedButton(onClick = onImportSnapshot, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                Icon(Icons.Default.Upload, contentDescription = "Import .snap", modifier = Modifier.size(16.dp))
            }
        }

        if (snapshots.isEmpty()) {
            Text("No snapshots saved yet. Tap Save to freeze CPU registers, 1 MB RAM & NVRAM cleanly.", color = PanelMuted, fontSize = 11.sp)
        } else {
            snapshots.forEach { snap ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(PanelCardBg)
                        .border(1.dp, PanelBorder, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(snap.label, color = PanelText, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text(
                        "${fmt.format(Date(snap.timestampMs))} • CS:IP=${String.format(Locale.US, "%04X:%04X", snap.registers.cs, snap.registers.ip)} • ${snap.bootSourceName}",
                        color = PanelMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = { onRestoreSnapshot(snap) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) {
                            Text("Restore", fontSize = 10.sp)
                        }
                        OutlinedButton(onClick = { onCloneSnapshot(snap.id) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Clone", modifier = Modifier.size(13.dp))
                        }
                        OutlinedButton(onClick = { onExportSnapshot(snap.id) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) {
                            Icon(Icons.Default.Download, contentDescription = "Export .snap", modifier = Modifier.size(13.dp))
                        }
                        OutlinedButton(onClick = { onDeleteSnapshot(snap.id) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFFF87171), modifier = Modifier.size(13.dp))
                        }
                    }
                }
            }
        }
    }
}

/**
 * 4. Storage & Media Manager (fd0/hd0/cd0 + Create Blank Disk + HTTP Range URL Streaming + Virtual FAT12/16 Shared Drive Browser & Extractor).
 */
@Composable
fun SnapCoreMediaAndFatPanel(
    slots: SnapCoreMediaSlotsState,
    sharedFiles: List<VirtualFatFileInput>,
    rangeStreamStatus: String?,
    onMountFileForSlot: (SnapCoreDriveSlot) -> Unit,
    onEjectSlot: (SnapCoreDriveSlot) -> Unit,
    onBootSlot: (SnapCoreDriveSlot) -> Unit,
    onCreateBlankDisk: (BlankDiskPreset, Boolean) -> Unit,
    onMountHttpRangeUrl: (SnapCoreDriveSlot, String) -> Unit,
    onAddSharedHostFile: () -> Unit,
    onRemoveSharedFile: (Int) -> Unit,
    onPackAndMountFat: (Boolean) -> Unit,
    onListFatFiles: (SnapCoreDriveSlot) -> List<VirtualFatFileEntry>,
    onExtractFatFile: (SnapCoreDriveSlot, VirtualFatFileEntry) -> Unit
) {
    var rangeUrl by remember { mutableStateOf("") }
    var browseSlot by remember { mutableStateOf(SnapCoreDriveSlot.FD0) }
    val fatEntries = remember(slots, browseSlot) { onListFatFiles(browseSlot) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(6.dp)
            .testTag("snapcore_media_fat_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Virtual Drive Slots (Wired to INT 13h & SnapUEFI Boot Manager)", color = PanelCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        SnapCoreDriveSlot.entries.forEach { slot ->
            val media = slots.get(slot)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(PanelCardBg)
                    .border(1.dp, PanelBorder, RoundedCornerShape(8.dp))
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(slot.label, color = PanelText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = media?.let { "${it.name} (${it.totalSizeBytes / 1024} KB • 0x55AA=${it.hasValidMbrSignature})" } ?: "Empty",
                        color = if (media != null) PanelMint else PanelMuted,
                        fontSize = 10.sp
                    )
                }
                OutlinedButton(onClick = { onMountFileForSlot(slot) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(28.dp)) {
                    Text("Mount", fontSize = 10.sp)
                }
                if (media != null) {
                    Spacer(Modifier.width(4.dp))
                    OutlinedButton(onClick = { onBootSlot(slot) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(28.dp)) {
                        Text("Boot", fontSize = 10.sp, color = PanelMint)
                    }
                    Spacer(Modifier.width(4.dp))
                    OutlinedButton(onClick = { onEjectSlot(slot) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp), modifier = Modifier.height(28.dp)) {
                        Text("×", fontSize = 11.sp, color = Color(0xFFF87171))
                    }
                }
            }
        }

        // Blank Disk Generator
        Text("Create Blank Virtual Disk", color = PanelCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BlankDiskPreset.entries.forEach { preset ->
                OutlinedButton(onClick = { onCreateBlankDisk(preset, true) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                    Text("+ ${preset.label}", fontSize = 10.sp)
                }
            }
        }

        // HTTP Range Streaming URL
        Text("URL ISO / IMG Streaming (HTTP Range Block Cache)", color = PanelCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = rangeUrl,
                onValueChange = { rangeUrl = it },
                placeholder = { Text("https://.../image.iso or .img", fontSize = 10.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = { onMountHttpRangeUrl(SnapCoreDriveSlot.CD0, rangeUrl) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                Text("Stream", fontSize = 10.sp)
            }
        }
        rangeStreamStatus?.let { Text(it, color = PanelAmber, fontSize = 10.sp) }

        // Host-to-Guest Virtual FAT12/FAT16 Shared Drive + Extractor
        Text("Shared Folder (Virtual FAT12 / FAT16 Bridge & File Extractor)", color = PanelCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            OutlinedButton(onClick = onAddSharedHostFile, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                Text("Drop Host File", fontSize = 10.sp)
            }
            Button(onClick = { onPackAndMountFat(false) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Text("Pack FAT12 -> fd0", fontSize = 10.sp)
            }
            Button(onClick = { onPackAndMountFat(true) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Text("Pack FAT16 -> hd0", fontSize = 10.sp)
            }
        }
        if (sharedFiles.isNotEmpty()) {
            sharedFiles.forEachIndexed { idx, file ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("• ${file.fileName} (${file.data.size} B)", color = PanelText, fontSize = 10.sp, modifier = Modifier.weight(1f))
                    Text("Remove", color = Color(0xFFF87171), fontSize = 10.sp, modifier = Modifier.clickable { onRemoveSharedFile(idx) })
                }
            }
        }

        // FAT Disk Browser & Extractor
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Inspect FAT:", color = PanelMuted, fontSize = 10.sp)
            listOf(SnapCoreDriveSlot.FD0, SnapCoreDriveSlot.HD0).forEach { s ->
                FilterChip(selected = browseSlot == s, onClick = { browseSlot = s }, label = { Text(s.shortName, fontSize = 10.sp) })
            }
        }
        if (fatEntries.isEmpty()) {
            Text("No FAT12/FAT16 files detected on ${browseSlot.shortName}. Pack host files above to inspect & extract.", color = PanelMuted, fontSize = 10.sp)
        } else {
            fatEntries.forEach { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(PanelCardBg)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${entry.displayName} (${entry.sizeBytes} B)", color = PanelMint, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { onExtractFatFile(browseSlot, entry) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(26.dp)) {
                        Text("Extract", fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

/**
 * 5. x86 Boot Sector Editor, Micro-Assembler & Live CS:IP Plain-English Reference Helper.
 */
@Composable
fun SnapCoreAssemblerPanel(
    cpu: SnapCoreX86Cpu,
    registers: SnapCoreX86Registers,
    telemetry: SnapCoreX86Telemetry,
    onAssembleAndBoot: (String, Boolean, SnapCoreDriveSlot, Boolean) -> SnapCoreAssembleResult
) {
    var codeText by remember { mutableStateOf(SnapCoreMicroAssembler.DEFAULT_SANDBOX_ASM) }
    var rawHexMode by remember { mutableStateOf(false) }
    var targetSlot by remember { mutableStateOf(SnapCoreDriveSlot.HD0) }
    var lastResult by remember { mutableStateOf<SnapCoreAssembleResult?>(null) }
    var showRefHelper by remember { mutableStateOf(true) }

    val decoded = remember(registers.cs, registers.ip, telemetry.instructionsExecuted) {
        SnapCoreX86Disassembler.decodeAt(cpu, registers.cs, registers.ip)
    }
    val flagsExplain = remember(registers.flags, telemetry.a20Enabled, telemetry.protectedModeEnabled) {
        SnapCoreX86Disassembler.explainActiveFlags(registers, telemetry.a20Enabled, telemetry.protectedModeEnabled)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(6.dp)
            .testTag("snapcore_assembler_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Collapsible x86 Reference & Live CS:IP Instruction Helper
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("x86 Live Decoder & Template Helper", color = PanelCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            FilterChip(selected = showRefHelper, onClick = { showRefHelper = !showRefHelper }, label = { Text(if (showRefHelper) "Hide Ref" else "Show Ref", fontSize = 10.sp) })
        }
        if (showRefHelper) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(PanelCardBg)
                    .border(1.dp, PanelBorder, RoundedCornerShape(8.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("${decoded.addressHex}  [${decoded.rawBytesHex}]  ${decoded.mnemonic}", color = PanelAmber, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                Text(decoded.plainEnglish, color = PanelText, fontSize = 10.sp)
                Text(flagsExplain, color = PanelMint, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                Text("1-Click Insert Templates:", color = PanelMuted, fontSize = 9.sp)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    SnapCoreX86Disassembler.TEMPLATES.forEach { tpl ->
                        OutlinedButton(
                            onClick = { rawHexMode = false; codeText = tpl.code },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp)
                        ) {
                            Text(tpl.title, fontSize = 10.sp)
                        }
                    }
                }
            }
        }

        // Mode & Target Drive Row
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = !rawHexMode, onClick = { rawHexMode = false }, label = { Text("x86-16 ASM", fontSize = 10.sp) })
            FilterChip(selected = rawHexMode, onClick = { rawHexMode = true }, label = { Text("Raw Hex", fontSize = 10.sp) })
            FilterChip(selected = targetSlot == SnapCoreDriveSlot.HD0, onClick = { targetSlot = SnapCoreDriveSlot.HD0 }, label = { Text("hd0", fontSize = 10.sp) })
            FilterChip(selected = targetSlot == SnapCoreDriveSlot.FD0, onClick = { targetSlot = SnapCoreDriveSlot.FD0 }, label = { Text("fd0", fontSize = 10.sp) })
        }

        OutlinedTextField(
            value = codeText,
            onValueChange = { codeText = it },
            label = { Text(if (rawHexMode) "Hex Bytes (auto-padded to 512 B + 0x55AA)" else "16-bit x86 Assembly (ORG 0x7C00)", fontSize = 10.sp) },
            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 130.dp, max = 200.dp)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = { lastResult = onAssembleAndBoot(codeText, rawHexMode, targetSlot, true) },
                modifier = Modifier.weight(1f).testTag("assemble_and_boot_button")
            ) {
                Text("Assemble & Boot in SnapCore", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = { lastResult = onAssembleAndBoot(codeText, rawHexMode, targetSlot, false) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text("Mount Only", fontSize = 10.sp)
            }
        }

        lastResult?.let { res ->
            Text(
                text = if (res.success) {
                    "OK: Assembled ${res.codeByteLength}/510 bytes + 0x55AA MBR signature -> 512 B image ready."
                } else {
                    "Assemble Error: ${res.errorMessage}"
                },
                color = if (res.success) PanelMint else Color(0xFFF87171),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

/**
 * 6. Bidirectional COM1 Serial Terminal (0x3F8) + Virtual LAN Packet Inspector + HTTP Fetch Bridge.
 */
@Composable
fun SnapCoreCom1AndLanPanel(
    serialOutput: String,
    packets: List<VirtualEthernetFrame>,
    rxCount: Long,
    txCount: Long,
    lastFetch: VirtualHttpFetchResponse?,
    httpBridgeEnabled: Boolean,
    onSendCom1: (String) -> Unit,
    onClearCom1: () -> Unit,
    onSendArpProbe: () -> Unit,
    onSendCustomLanFrame: (String) -> Unit,
    onClearPackets: () -> Unit,
    onTriggerHttpFetch: (String) -> Unit
) {
    var com1Input by remember { mutableStateOf("") }
    var lanMsg by remember { mutableStateOf("PING SNAPCORE VIRTUAL LAN") }
    var fetchUrl by remember { mutableStateOf("https://example.com") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(6.dp)
            .testTag("snapcore_com1_lan_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // COM1 UART Terminal
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("COM1 Serial UART (0x3F8 / 0x3FD)", color = PanelCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text("Clear", color = PanelAmber, fontSize = 10.sp, modifier = Modifier.clickable(onClick = onClearCom1))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp, max = 110.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF04070E))
                .border(1.dp, PanelBorder, RoundedCornerShape(8.dp))
                .verticalScroll(rememberScrollState())
                .padding(6.dp)
        ) {
            Text(
                text = serialOutput.ifEmpty { "(Awaiting guest OUT 0x3F8 serial bytes...)" },
                color = PanelMint,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = com1Input,
                onValueChange = { com1Input = it },
                placeholder = { Text("Send UART RX text to guest...", fontSize = 10.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = { if (com1Input.isNotEmpty()) { onSendCom1(com1Input + "\n"); com1Input = "" } }) {
                Text("Send", fontSize = 10.sp)
            }
        }

        // Virtual LAN Packet Inspector
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Virtual LAN NIC (TX:$txCount / RX:$rxCount)", color = PanelCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text("Clear", color = PanelAmber, fontSize = 10.sp, modifier = Modifier.clickable(onClick = onClearPackets))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = lanMsg, onValueChange = { lanMsg = it }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = { onSendCustomLanFrame(lanMsg) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                Text("TX Frame", fontSize = 10.sp)
            }
            OutlinedButton(onClick = onSendArpProbe, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                Text("ARP", fontSize = 10.sp)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 120.dp)
                .verticalScroll(rememberScrollState())
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF04070E))
                .border(1.dp, PanelBorder, RoundedCornerShape(8.dp))
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (packets.isEmpty()) {
                Text("No Ethernet frames captured yet. Tap ARP or TX Frame.", color = PanelMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            } else {
                packets.takeLast(20).reversed().forEach { pkt ->
                    Text(
                        text = "[${pkt.direction}] ${pkt.srcMac} -> ${pkt.dstMac} ${pkt.etherTypeLabel}(${pkt.etherTypeHex}) | ${pkt.payloadHexPreview}",
                        color = if (pkt.direction == "TX") PanelCyan else PanelMint,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        // HTTP Fetch Bridge
        Text(
            text = "HTTP Fetch Bridge (${if (httpBridgeEnabled) "ENABLED in SnapUEFI" else "Disabled — enable in SnapUEFI Hardware"})",
            color = if (httpBridgeEnabled) PanelMint else PanelAmber,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = fetchUrl, onValueChange = { fetchUrl = it }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = { onTriggerHttpFetch(fetchUrl) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Text("GET", fontSize = 10.sp)
            }
        }
        lastFetch?.let { f ->
            Text(
                text = f.error?.let { "Error: $it" } ?: "HTTP ${f.statusCode} (${f.byteLength} B): ${f.bodyPreview.take(160)}",
                color = if (f.error == null) PanelMint else Color(0xFFF87171),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

/**
 * 7. Multi-VM Profile Library Panel (VirtualBox-style isolated VMs + .snapvm Export / Import).
 */
@Composable
fun SnapCoreProfilesPanel(
    profiles: List<SnapCoreVmProfile>,
    activeProfileId: String,
    onSwitchProfile: (String) -> Unit,
    onCreateProfile: (String, String, Int, SnapUefiBootDeviceId) -> Unit,
    onCloneProfile: (String) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onExportProfile: (String) -> Unit,
    onImportProfile: () -> Unit
) {
    var newName by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(6.dp)
            .testTag("snapcore_profiles_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                placeholder = { Text("New VM profile name...", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    if (newName.isNotBlank()) {
                        onCreateProfile(newName.trim(), "Isolated SnapCore Workstation", 64, SnapUefiBootDeviceId.BUILTIN_BIOS_SHELL)
                        newName = ""
                    }
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text("+ New", fontSize = 11.sp)
            }
            OutlinedButton(onClick = onImportProfile, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                Icon(Icons.Default.Upload, contentDescription = "Import .snapvm", modifier = Modifier.size(16.dp))
            }
        }

        profiles.forEach { profile ->
            val isActive = profile.id == activeProfileId
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isActive) Color(0xFF152945) else PanelCardBg)
                    .border(1.dp, if (isActive) PanelCyan else PanelBorder, RoundedCornerShape(8.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (isActive) "${profile.name} (ACTIVE)" else profile.name,
                            color = if (isActive) PanelCyan else PanelText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        Text("${profile.ramMb} MB RAM • ${profile.description}", color = PanelMuted, fontSize = 10.sp)
                    }
                    if (!isActive) {
                        Button(onClick = { onSwitchProfile(profile.id) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp), modifier = Modifier.height(28.dp)) {
                            Text("Switch", fontSize = 10.sp)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { onCloneProfile(profile.id) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(26.dp)) {
                        Text("Clone", fontSize = 10.sp)
                    }
                    OutlinedButton(onClick = { onExportProfile(profile.id) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(26.dp)) {
                        Text("Export .snapvm", fontSize = 10.sp)
                    }
                    if (profiles.size > 1) {
                        OutlinedButton(onClick = { onDeleteProfile(profile.id) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(26.dp)) {
                            Text("Delete", fontSize = 10.sp, color = Color(0xFFF87171))
                        }
                    }
                }
            }
        }
    }
}
