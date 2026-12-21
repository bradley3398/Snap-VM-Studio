package com.ruralerides.snapvm.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.ruralerides.snapvm.engine.HardwarePointerCaptureCallbacks
import com.ruralerides.snapvm.engine.HardwarePointerCaptureState
import com.ruralerides.snapvm.engine.PointerCaptureHostView
import kotlinx.coroutines.delay

/**
 * Brief, non-blocking pill hint displayed when Android Pointer Capture engages.
 * Automatically fades after ~3.5s so it never obstructs gameplay or desktop work.
 */
@Composable
fun PointerCaptureHintPill(
    isCaptured: Boolean,
    modifier: Modifier = Modifier,
    accentColor: Color = Color(0xFF38BDF8),
    testTag: String = "pointer_capture_hint_pill"
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(isCaptured) {
        if (isCaptured) {
            visible = true
            delay(3600L)
            visible = false
        } else {
            visible = false
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        Surface(
            color = Color(0xCC0B1220),
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.6f)),
            modifier = Modifier.testTag(testTag)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Mouse,
                    contentDescription = "Mouse Captured",
                    tint = accentColor,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = HardwarePointerCaptureState.CAPTURE_HINT_TEXT,
                    color = Color(0xFFE2E8F0),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/**
 * Transparent AndroidView overlay enabling true `View.requestPointerCapture()` and
 * `PointerIcon.TYPE_NULL` (zero double cursor) over any Compose-rendered guest display.
 * Finger touches always return `false` and pass straight through to Compose gestures.
 */
@Composable
fun PointerCaptureOverlayLayer(
    captureEnabled: Boolean,
    sensitivity: Float,
    callbacks: HardwarePointerCaptureCallbacks,
    onHostViewReady: (PointerCaptureHostView?) -> Unit = {},
    modifier: Modifier = Modifier,
    testTag: String = "pointer_capture_overlay_layer"
) {
    AndroidView(
        factory = { ctx ->
            PointerCaptureHostView(ctx).apply {
                captureController.setCaptureEnabled(captureEnabled)
                captureController.setSensitivity(sensitivity)
                captureController.callbacks = callbacks
                onHostViewReady(this)
            }
        },
        update = { hostView ->
            hostView.captureController.setCaptureEnabled(captureEnabled)
            hostView.captureController.setSensitivity(sensitivity)
            hostView.captureController.callbacks = callbacks
            onHostViewReady(hostView)
        },
        onRelease = { hostView ->
            hostView.captureController.releaseCapture()
            onHostViewReady(null)
        },
        modifier = modifier.testTag(testTag)
    )
}
