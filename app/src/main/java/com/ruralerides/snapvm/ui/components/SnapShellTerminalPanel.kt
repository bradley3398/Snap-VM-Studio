package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapShellEngine
import com.ruralerides.snapvm.engine.UniversalDeviceProfiler
import kotlinx.coroutines.launch

/**
 * Interactive Multi-Tab SnapShell Terminal Panel:
 * - Multi-tab live shell sessions (PRoot Linux rootfs or host POSIX sh)
 * - Auto-scrolling live stdout/stderr buffer
 * - Red `Ctrl+C / Kill` button
 * - Swipeable extra-keys toolbar (`ESC`, `TAB`, `CTRL`, `ALT`, `↑`, `↓`, `←`, `→`, `|`, `/`, `~`, `Clear`, `Copy`)
 * - Interactive command input bar with Enter-to-run, persistent `pwd`, Up/Down history, and Tab autocomplete
 * - Executable quick super-command chips (`snap-doctor`, `snap-gpu`, `snap-battery`, `snap-wine`, `snap-store`, `snap-open-android`, `rural`, `help`)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SnapShellTerminalPanel(
    activeThemeId: SnapOsThemeAndBrandingEngine.SnapOsThemeId,
    deviceProfile: UniversalDeviceProfiler.UniversalDeviceProfile?,
    installedDistros: List<SnapLinuxContainerEngine.InstalledSnapLinuxInstance>,
    onStatusMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val sessions by SnapShellEngine.SessionManager.sessions.collectAsState()
    val activeTabId by SnapShellEngine.SessionManager.activeTabId.collectAsState()
    val activeSession = remember(sessions, activeTabId) {
        sessions.firstOrNull { it.tabId == activeTabId } ?: sessions.firstOrNull()
    }

    var commandInput by remember { mutableStateOf("") }
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        SnapShellEngine.SessionManager.ensureDefaultTab(context, deviceProfile)
    }

    val lines by (activeSession?.lines ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<String>()) }).collectAsState()
    val currentPwd by (activeSession?.currentPwd ?: remember { kotlinx.coroutines.flow.MutableStateFlow("/root") }).collectAsState()
    val isProot by (activeSession?.isProotBacked ?: remember { kotlinx.coroutines.flow.MutableStateFlow(false) }).collectAsState()
    val isRunning by (activeSession?.isRunning ?: remember { kotlinx.coroutines.flow.MutableStateFlow(false) }).collectAsState()

    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(lines.lastIndex) }
        }
    }

    val cardBg = activeThemeId.surfaceColor()
    val border = activeThemeId.borderColor()
    val accent = activeThemeId.primaryAccentColor()
    val secondary = activeThemeId.secondaryAccentColor()

    fun submitCommand(cmdOverride: String? = null) {
        val raw = (cmdOverride ?: commandInput).trim()
        val session = activeSession ?: return
        if (raw.isEmpty()) return
        if (cmdOverride == null) commandInput = ""
        scope.launch {
            session.sendCommand(raw, context, deviceProfile)
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = cardBg),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshell_terminal_panel")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // Header + Red Ctrl+C / Kill Process button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Terminal, contentDescription = "SnapShell", tint = accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "SnapShell Live Terminal",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF8FAFC)
                        )
                        Text(
                            text = "${if (isProot) "PRoot Linux" else "Host POSIX"} • ${if (isRunning) "LIVE" else "IDLE"} • pwd=$currentPwd",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = if (isProot) secondary else Color(0xFF94A3B8),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Button(
                    onClick = {
                        scope.launch {
                            activeSession?.sendCtrlCAndKill()
                            onStatusMessage("Sent Ctrl+C and reset active shell session.")
                        }
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("snapshell_ctrl_c_kill_btn"),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFDC2626),
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Default.StopCircle, contentDescription = "Ctrl+C Kill Process", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Ctrl+C", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(8.dp))

            // Multi-Tab Session Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                sessions.forEach { tab ->
                    val selected = tab.tabId == activeSession?.tabId
                    Surface(
                        onClick = { SnapShellEngine.SessionManager.switchTab(tab.tabId) },
                        color = if (selected) accent.copy(alpha = 0.20f) else Color(0xFF0A0E14),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (selected) accent else border),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("snapshell_tab_${tab.tabId}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 10.dp, end = if (sessions.size > 1) 2.dp else 10.dp)
                        ) {
                            Text(
                                text = tab.title,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) accent else Color(0xFFCBD5E1)
                            )
                            if (sessions.size > 1) {
                                IconButton(
                                    onClick = { SnapShellEngine.SessionManager.closeTab(tab.tabId) }
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Close ${tab.title}",
                                        tint = Color(0xFF94A3B8),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // + New Host Tab
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val firstDistro = installedDistros.firstOrNull()
                            SnapShellEngine.SessionManager.createTab(
                                context = context,
                                distroId = firstDistro?.distro?.id,
                                distroLabel = firstDistro?.distro?.displayName
                            )
                        }
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("snapshell_new_tab_btn"),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    border = BorderStroke(1.dp, border)
                ) {
                    Icon(Icons.Default.Add, contentDescription = "New Shell Tab", tint = secondary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Tab", fontSize = 12.sp, color = secondary)
                }
            }

            Spacer(Modifier.height(8.dp))

            // Quick Super-Command Chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "snap-doctor",
                    "snap-gpu",
                    "snap-battery",
                    "snap-wine",
                    "snap-store",
                    "snap-open-android https://www.youtube.com/@bradleycallison",
                    "rural",
                    "help"
                ).forEach { cmd ->
                    val chipLabel = cmd.substringBefore(' ')
                    OutlinedButton(
                        onClick = { submitCommand(cmd) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("snapshell_quick_$chipLabel"),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        border = BorderStroke(1.dp, border)
                    ) {
                        Text(chipLabel, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = accent)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Live Streaming Terminal Buffer Viewport
            Surface(
                color = Color(0xFF06090D),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, border),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .testTag("snapshell_output_viewport")
            ) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    itemsIndexed(lines) { _, line ->
                        val lineColor = when {
                            line.startsWith("snapos:") -> secondary
                            line.startsWith("[stderr]") || line.contains("ERROR") -> Color(0xFFFCA5A5)
                            line.startsWith("[SnapShell]") -> accent
                            else -> Color(0xFFE2E8F0)
                        }
                        Text(
                            text = line,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = lineColor
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Swipeable Extra-Keys Toolbar (ESC, TAB, CTRL, ALT, arrows, |, /, ~, Clear, Copy)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("snapshell_extra_keys_bar"),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val extraKeys = listOf("ESC", "TAB", "CTRL", "ALT", "↑", "↓", "←", "→", "|", "/", "~", "Clear", "Copy")
                extraKeys.forEach { key ->
                    val isModifierActive = (key == "CTRL" && ctrlArmed) || (key == "ALT" && altArmed)
                    FilterChip(
                        selected = isModifierActive,
                        onClick = {
                            val session = activeSession ?: return@FilterChip
                            when (key) {
                                "ESC" -> scope.launch { session.sendRawInput("\u001B") }
                                "TAB" -> commandInput = session.autocomplete(commandInput)
                                "CTRL" -> ctrlArmed = !ctrlArmed
                                "ALT" -> altArmed = !altArmed
                                "↑" -> session.historyUp()?.let { commandInput = it }
                                "↓" -> commandInput = session.historyDown()
                                "←" -> scope.launch { session.sendRawInput("\u001B[D") }
                                "→" -> scope.launch { session.sendRawInput("\u001B[C") }
                                "|", "/", "~" -> {
                                    if (ctrlArmed && key == "~") {
                                        ctrlArmed = false
                                    }
                                    commandInput += key
                                }
                                "Clear" -> session.clearBuffer()
                                "Copy" -> {
                                    val txt = session.fullTranscript()
                                    SnapApiBridgeServer.writeClipboardText(context, txt)
                                    onStatusMessage("Copied terminal output (${txt.length} chars) to clipboard.")
                                }
                            }
                        },
                        label = {
                            Text(
                                text = key,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("snapshell_extrakey_${key.lowercase()}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent.copy(alpha = 0.25f),
                            selectedLabelColor = accent,
                            containerColor = Color(0xFF0A0E14),
                            labelColor = Color(0xFFCBD5E1)
                        ),
                        border = BorderStroke(1.dp, if (isModifierActive) accent else border)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Interactive Command Input Bar (Enter-to-run + persistent pwd + Tab + Send)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = commandInput,
                    onValueChange = { next ->
                        if (ctrlArmed && next.length == commandInput.length + 1) {
                            val ch = next.last().lowercaseChar()
                            ctrlArmed = false
                            if (ch == 'c') {
                                scope.launch { activeSession?.sendCtrlCAndKill() }
                            } else if (ch == 'l') {
                                activeSession?.clearBuffer()
                            } else {
                                commandInput = next
                            }
                        } else {
                            commandInput = next
                        }
                    },
                    label = {
                        val prefix = buildString {
                            if (ctrlArmed) append("[CTRL] ")
                            if (altArmed) append("[ALT] ")
                            append("sh:${currentPwd.substringAfterLast('/').ifBlank { "/" }} $")
                        }
                        Text(prefix, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitCommand() }),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("snapshell_input")
                )
                Button(
                    onClick = { submitCommand() },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("snapshell_run_btn"),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0B0F14))
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Run command", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
