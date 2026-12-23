package com.ruralerides.snapvm.engine

import android.app.Presentation
import android.content.Context
import android.graphics.Color as AndroidColor
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import android.view.ViewGroup
import android.widget.FrameLayout
import com.ruralerides.snapvm.ui.components.NativeDisplaySurfaceView
import com.ruralerides.snapvm.viewmodel.CursorInputMode
import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode

data class ExternalDisplayInfo(
    val displayId: Int,
    val name: String,
    val widthPx: Int,
    val heightPx: Int,
    val refreshRateHz: Float
)

object ExternalDisplayHelper {
    fun listExternalDisplays(context: Context): List<ExternalDisplayInfo> {
        return runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return emptyList()
            val presentationDisplays = runCatching {
                dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)?.toList().orEmpty()
            }.getOrDefault(emptyList())
            val fallbackNonDefault = runCatching {
                dm.displays?.filter { it != null && it.displayId != Display.DEFAULT_DISPLAY }.orEmpty()
            }.getOrDefault(emptyList())
            val combined = (presentationDisplays + fallbackNonDefault).distinctBy { it.displayId }
            combined.map { disp ->
                val mode = disp.mode
                ExternalDisplayInfo(
                    displayId = disp.displayId,
                    name = disp.name.orEmpty().ifBlank { "External Monitor #${disp.displayId}" },
                    widthPx = mode?.physicalWidth ?: 1920,
                    heightPx = mode?.physicalHeight ?: 1080,
                    refreshRateHz = disp.refreshRate
                )
            }
        }.getOrDefault(emptyList())
    }

    fun findDisplayById(context: Context, displayId: Int): Display? {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return null
        return dm.getDisplay(displayId)
    }
}

/**
 * Hardware-isolated Android Presentation that renders the running VM's `NativeDisplaySurfaceView`
 * strictly over a pure-black background onto an external USB-C or wireless monitor while the
 * phone turns into a dedicated trackpad + keyboard controller.
 */
class VmExternalDisplayPresentation(
    outerContext: Context,
    display: Display,
    private val vncClient: VncClient,
    private val targetFps: Int,
    private val renderScale: Float,
    private val targetWidth: Int = 1920,
    private val targetHeight: Int = 1080,
    private val externalControllerMode: Boolean = false
) : Presentation(outerContext, display) {

    private var surfaceView: NativeDisplaySurfaceView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(context).apply {
            setBackgroundColor(AndroidColor.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val displayView = NativeDisplaySurfaceView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            attachClient(vncClient)
            updateTargetRefreshRate(targetFps)
            updateRenderScale(renderScale)
            updateOverlayState(
                scaling = ResolutionScalingMode.FIT_ASPECT,
                cursor = if (externalControllerMode) CursorInputMode.TRACKPAD_RELATIVE else CursorInputMode.DIRECT_TOUCH,
                cursorX = 0f,
                cursorY = 0f,
                dragging = false,
                buttonMask = 0
            )
        }
        surfaceView = displayView
        container.addView(displayView)
        setContentView(container)
    }

    fun updateDisplaySettings(targetFps: Int, renderScale: Float) {
        surfaceView?.updateTargetRefreshRate(targetFps)
        surfaceView?.updateRenderScale(renderScale)
    }

    override fun onDetachedFromWindow() {
        surfaceView?.detachClient()
        surfaceView = null
        super.onDetachedFromWindow()
    }
}
