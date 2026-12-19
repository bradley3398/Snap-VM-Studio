package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruralerides.snapvm.engine.WineWindowSummary
import kotlin.math.roundToInt

/**
 * Draggable Floating Touch Control Dock with Live X11 Window Switcher for Phone Touchscreen Mode.
 *
 * Designed for one-handed phone control:
 * - Collapses to a compact draggable 48.dp pill showing open window count
 * - Expands to a crisp dark glass dock with:
 *   1. Live X11 Window Switcher chips (tap any open Linux app to focus & raise it immediately)
 *   2. Trackpad / Direct Touch switch + instant Right-Click
 *   3. Keyboard, Clipboard, SnapShared File Bridge, 1-Tap Fast Checkpoint, Auto-Fit, and Live Perf HUD
 */
@Composable
fun SnapLinuxTouchControlDock(
    isTrackpadMode: Boolean,
    autoFitEnabled: Boolean,
    showPerfHud: Boolean,
    openWindows: List<WineWindowSummary>,
    onToggleTrackpadMode: () -> Unit,
    onInstantRightClick: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onOpenClipboardBridge: () -> Unit,
    onOpenFileBridge: () -> Unit,
    onOpenSnapshots: () -> Unit,
    onToggleAutoFit: () -> Unit,
    onTogglePerfHud: () -> Unit,
    onFocusWindow: (Int) -> Unit,
    isPortrait: Boolean = false,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    androidx.compose.runtime.LaunchedEffect(isPortrait) {
        dragOffsetX = 0f
        dragOffsetY = 0f
    }

    Box(
        modifier = modifier
            .offset { IntOffset(dragOffsetX.roundToInt(), dragOffsetY.roundToInt()) }
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    dragOffsetX += dragAmount.x
                    dragOffsetY += dragAmount.y
                }
            }
            .testTag("snaplinux_touch_control_dock")
    ) {
        if (!expanded) {
            Surface(
                onClick = { expanded = true },
                shape = RoundedCornerShape(999.dp),
                color = Color(0xE60B1320),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.65f)),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("touch_dock_collapsed_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Widgets,
                        contentDescription = "Open floating touch dock",
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (openWindows.isNotEmpty()) "Controls • ${openWindows.size}" else "Controls",
                        color = Color(0xFFF1F5F9),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xF00A121D),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.55f)),
                shadowElevation = 12.dp,
                modifier = Modifier
                    .widthIn(min = 276.dp, max = 352.dp)
                    .testTag("touch_dock_expanded_panel")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Widgets,
                                contentDescription = null,
                                tint = Color(0xFF38BDF8),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "SNAPTOUCH DOCK",
                                color = Color(0xFFF8FAFC),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.7.sp
                            )
                        }
                        IconButton(
                            onClick = { expanded = false },
                            modifier = Modifier.testTag("touch_dock_collapse_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Collapse touch dock",
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Live Window Switcher Strip (tap to raise & focus any running Linux app window)
                    if (openWindows.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            openWindows.forEach { win ->
                                Surface(
                                    onClick = { onFocusWindow(win.windowId) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (win.isFocused) Color(0xFF0EA5E9).copy(alpha = 0.25f) else Color(0xFF111C2D),
                                    border = BorderStroke(
                                        1.dp,
                                        if (win.isFocused) Color(0xFF38BDF8) else Color(0xFF1E293B)
                                    ),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("touch_dock_win_${win.windowId}")
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 10.dp)
                                    ) {
                                        Text(
                                            text = win.title.ifBlank { "Window" },
                                            color = if (win.isFocused) Color(0xFF38BDF8) else Color(0xFFE2E8F0),
                                            fontSize = 11.sp,
                                            fontWeight = if (win.isFocused) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 128.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Row 1: Pointer & Input Controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DockActionTile(
                            icon = if (isTrackpadMode) Icons.Rounded.Mouse else Icons.Rounded.TouchApp,
                            label = if (isTrackpadMode) "Trackpad" else "Touch",
                            active = isTrackpadMode,
                            onClick = onToggleTrackpadMode,
                            tag = "touch_dock_pointer_btn",
                            modifier = Modifier.weight(1f)
                        )
                        DockActionTile(
                            icon = Icons.Rounded.Mouse,
                            label = "R-Click",
                            active = false,
                            onClick = onInstantRightClick,
                            tag = "touch_dock_rclick_btn",
                            modifier = Modifier.weight(1f)
                        )
                        DockActionTile(
                            icon = Icons.Rounded.Keyboard,
                            label = "Keys",
                            active = false,
                            onClick = onToggleKeyboard,
                            tag = "touch_dock_keys_btn",
                            modifier = Modifier.weight(1f)
                        )
                        DockActionTile(
                            icon = Icons.Rounded.ScreenRotation,
                            label = "Auto-Fit",
                            active = autoFitEnabled,
                            onClick = onToggleAutoFit,
                            tag = "touch_dock_autofit_btn",
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Row 2: Bridge, Files, Snapshots, Live Perf HUD
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DockActionTile(
                            icon = Icons.Rounded.ContentPaste,
                            label = "Clip",
                            active = false,
                            onClick = {
                                expanded = false
                                onOpenClipboardBridge()
                            },
                            tag = "touch_dock_clip_btn",
                            modifier = Modifier.weight(1f)
                        )
                        DockActionTile(
                            icon = Icons.Rounded.FolderShared,
                            label = "Files",
                            active = false,
                            onClick = {
                                expanded = false
                                onOpenFileBridge()
                            },
                            tag = "touch_dock_files_btn",
                            modifier = Modifier.weight(1f)
                        )
                        DockActionTile(
                            icon = Icons.Rounded.BookmarkAdd,
                            label = "Snap",
                            active = false,
                            onClick = {
                                expanded = false
                                onOpenSnapshots()
                            },
                            tag = "touch_dock_snap_btn",
                            modifier = Modifier.weight(1f)
                        )
                        DockActionTile(
                            icon = Icons.Rounded.Speed,
                            label = "HUD",
                            active = showPerfHud,
                            onClick = onTogglePerfHud,
                            tag = "touch_dock_hud_btn",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DockActionTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (active) Color(0xFF0EA5E9).copy(alpha = 0.24f) else Color(0xFF111C2D),
        border = BorderStroke(
            1.dp,
            if (active) Color(0xFF38BDF8) else Color(0xFF1E293B)
        ),
        modifier = modifier
            .height(50.dp)
            .testTag(tag)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) Color(0xFF38BDF8) else Color(0xFFCBD5E1),
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                color = if (active) Color(0xFF38BDF8) else Color(0xFFE2E8F0),
                fontSize = 9.5.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}
