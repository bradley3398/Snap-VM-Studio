package com.ruralerides.snapvm.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.TouchApp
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Compact, draggable virtual mouse control puck for Pure Fullscreen mode.
 *
 * Users can drag it anywhere along the viewport (bounded to stay on-screen) so it never covers
 * active app UI. Collapses to a subtle 48.dp puck; expands to quick Trackpad/Touch toggle,
 * Left Click, Right Click, Drag Lock (1-finger effortless window/slider drag), Scroll Up/Down,
 * and Quick Menu trigger.
 */
@Composable
fun FullscreenDraggableMousePuck(
    isTrackpadMode: Boolean,
    isDragLocked: Boolean,
    maxWidthPx: Float,
    maxHeightPx: Float,
    accentColor: Color,
    secondaryColor: Color,
    onToggleTrackpadMode: () -> Unit,
    onLeftClick: () -> Unit,
    onRightClick: () -> Unit,
    onToggleDragLock: () -> Unit,
    onScrollStep: (Int) -> Unit,
    onOpenQuickMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var puckWidthPx by remember { mutableFloatStateOf(160f) }
    var puckHeightPx by remember { mutableFloatStateOf(160f) }

    val clampX = (maxWidthPx - puckWidthPx).coerceAtLeast(0f)
    val clampY = (maxHeightPx - puckHeightPx).coerceAtLeast(0f)
    val clampedOffsetX = offsetX.coerceIn(-clampX, 0f)
    val clampedOffsetY = offsetY.coerceIn(-clampY, 0f)

    Box(
        modifier = modifier
            .offset {
                IntOffset(
                    clampedOffsetX.roundToInt(),
                    clampedOffsetY.roundToInt()
                )
            }
            .onSizeChanged { sz ->
                if (sz.width > 0) puckWidthPx = sz.width.toFloat()
                if (sz.height > 0) puckHeightPx = sz.height.toFloat()
            }
            .pointerInput(maxWidthPx, maxHeightPx, puckWidthPx, puckHeightPx) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    val cx = (maxWidthPx - puckWidthPx).coerceAtLeast(0f)
                    val cy = (maxHeightPx - puckHeightPx).coerceAtLeast(0f)
                    offsetX = (offsetX + dragAmount.x).coerceIn(-cx, 0f)
                    offsetY = (offsetY + dragAmount.y).coerceIn(-cy, 0f)
                }
            }
            .testTag("fullscreen_draggable_mouse_puck")
    ) {
        if (!expanded) {
            Surface(
                onClick = { expanded = true },
                shape = RoundedCornerShape(999.dp),
                color = Color(0xCC0B1320),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isDragLocked) secondaryColor else accentColor.copy(alpha = 0.72f)
                ),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .height(48.dp)
                    .alpha(if (isDragLocked || isTrackpadMode) 0.92f else 0.72f)
                    .testTag("fullscreen_mouse_puck_collapsed")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DragIndicator,
                        contentDescription = "Drag Mouse Control",
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier.size(16.dp)
                    )
                    Icon(
                        imageVector = if (isTrackpadMode) Icons.Rounded.Mouse else Icons.Rounded.TouchApp,
                        contentDescription = "Mouse Controls",
                        tint = if (isDragLocked) secondaryColor else accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = when {
                            isDragLocked -> "DRAG"
                            isTrackpadMode -> "Mouse"
                            else -> "Touch"
                        },
                        color = Color(0xFFF1F5F9),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        } else {
            AnimatedVisibility(visible = true, enter = fadeIn(), exit = fadeOut()) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xEB0B1320),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.8f)),
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("fullscreen_mouse_puck_expanded")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DragIndicator,
                            contentDescription = "Drag Mouse Bar",
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier
                                .padding(start = 6.dp, end = 2.dp)
                                .size(18.dp)
                        )
                        IconButton(
                            onClick = onToggleTrackpadMode,
                            modifier = Modifier.testTag("fs_mouse_mode_toggle")
                        ) {
                            Icon(
                                imageVector = if (isTrackpadMode) Icons.Rounded.Mouse else Icons.Rounded.TouchApp,
                                contentDescription = if (isTrackpadMode) "Switch to Direct Touch" else "Switch to Trackpad Mouse",
                                tint = accentColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Surface(
                            onClick = onLeftClick,
                            shape = RoundedCornerShape(8.dp),
                            color = accentColor.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("fs_mouse_left_click")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 10.dp)
                            ) {
                                Text("L", color = Color(0xFFF8FAFC), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Surface(
                            onClick = onRightClick,
                            shape = RoundedCornerShape(8.dp),
                            color = secondaryColor.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, secondaryColor.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .height(48.dp)
                                .testTag("fs_mouse_right_click")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 10.dp)
                            ) {
                                Text("R", color = Color(0xFFF8FAFC), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        IconButton(
                            onClick = onToggleDragLock,
                            modifier = Modifier.testTag("fs_mouse_drag_lock")
                        ) {
                            Icon(
                                imageVector = if (isDragLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                contentDescription = if (isDragLocked) "Release Drag Lock" else "Hold Left Button Drag Lock",
                                tint = if (isDragLocked) secondaryColor else Color(0xFFCBD5E1),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { onScrollStep(2) },
                            modifier = Modifier.testTag("fs_mouse_scroll_up")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowUpward,
                                contentDescription = "Scroll Up",
                                tint = Color(0xFFCBD5E1),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = { onScrollStep(-2) },
                            modifier = Modifier.testTag("fs_mouse_scroll_down")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowDownward,
                                contentDescription = "Scroll Down",
                                tint = Color(0xFFCBD5E1),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = onOpenQuickMenu,
                            modifier = Modifier.testTag("fs_mouse_quick_menu")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Menu,
                                contentDescription = "Open Fullscreen Quick Menu",
                                tint = Color(0xFFE2E8F0),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { expanded = false },
                            modifier = Modifier.testTag("fs_mouse_collapse")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Collapse Mouse Controls",
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
