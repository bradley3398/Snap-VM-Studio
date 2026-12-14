package com.ruralerides.snapvm.engine

import android.content.Context
import java.util.Locale

/**
 * Context-Aware Smart X11 Desktop Engine:
 * - Smart Modal Auto-Zoom for small Win32 installer/dialog windows.
 * - Automatic Input Mode Switching (Desktop/Trackpad vs Gamepad/Direct-Touch) with 1-tap override lock.
 * - 2 Virtual Workspaces + 50/50 Side-by-Side Window Snapping + Bounds Clamping.
 * - Simple Mode default (`isAdvancedMode = false`) + 4 Container Templates.
 */
object SmartWindowContextEngine {

    enum class SmartInputMode(val label: String) {
        DESKTOP_TRACKPAD("Desktop / Trackpad"),
        GAMEPAD_DIRECT_TOUCH("Gamepad / Direct-Touch")
    }

    enum class ContainerTemplate(
        val id: String,
        val title: String,
        val subtitle: String,
        val defaultEra: SnapVmWindowDecorator.WindowsEraTheme,
        val defaultWindowsVersion: String,
        val defaultDxWrapper: WineDxWrapperOption,
        val defaultScreenSize: String
    ) {
        WEB_OFFICE_WIN11(
            id = "web_office",
            title = "Web & Office (Win11)",
            subtitle = "Firefox/browsers, Office & tools with 39-bit guard & WineD3D OpenGL",
            defaultEra = SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_DARK,
            defaultWindowsVersion = "win11",
            defaultDxWrapper = WineDxWrapperOption.WINED3D_OPENGL,
            defaultScreenSize = "1280x720"
        ),
        CLASSIC_GAMING_XP_WIN7(
            id = "classic_gaming",
            title = "Classic Gaming (XP/Win7 + D7VK)",
            subtitle = "Retro DirectDraw / D3D1–9 classics with D7VK & Win7 Aero chrome",
            defaultEra = SnapVmWindowDecorator.WindowsEraTheme.WIN7_AERO,
            defaultWindowsVersion = "win7",
            defaultDxWrapper = WineDxWrapperOption.DXVK_SAREK,
            defaultScreenSize = "1024x768"
        ),
        MODERN_3D_PROTON(
            id = "modern_3d",
            title = "Modern 3D / Proton (Win10/11)",
            subtitle = "Turnip/Vulkan + DXVK-GPLAsync + big.LITTLE CPU topology pinning",
            defaultEra = SnapVmWindowDecorator.WindowsEraTheme.WIN10_DARK,
            defaultWindowsVersion = "win10",
            defaultDxWrapper = WineDxWrapperOption.DXVK_GPLASYNC,
            defaultScreenSize = "1280x720"
        ),
        LIGHTWEIGHT(
            id = "lightweight",
            title = "Lightweight Utility",
            subtitle = "Fastest boot & lowest RAM for portable Win32 apps",
            defaultEra = SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_BLUE,
            defaultWindowsVersion = "win10",
            defaultDxWrapper = WineDxWrapperOption.WINED3D_OPENGL,
            defaultScreenSize = "1024x768"
        )
    }

    data class X11WindowHint(
        val windowId: Long,
        val wmName: String,
        val wmClass: String,
        val isTransientModal: Boolean,
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val isFullscreen: Boolean,
        val workspaceIndex: Int = 0,
        val ownerPid: Int = -1
    )

    data class WindowBounds(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    )

    data class ContextAdaptationDecision(
        val shouldAutoZoomModal: Boolean,
        val suggestedZoomScale: Float,
        val recommendedInputMode: SmartInputMode,
        val reason: String
    )

    private const val PREFS_NAME = "snapvm_smart_ux_prefs"
    private const val KEY_ADVANCED_MODE = "snapvm_is_advanced_mode"
    private const val KEY_MODAL_AUTO_ZOOM = "snapvm_modal_auto_zoom"
    private const val KEY_AUTO_INPUT_SWITCH = "snapvm_auto_input_switch"
    private const val KEY_FIRST_RUN_DONE = "snapvm_first_run_wizard_done"

    fun isAdvancedMode(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ADVANCED_MODE, false) // Simple Mode default!

    fun setAdvancedMode(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ADVANCED_MODE, enabled)
            .apply()
    }

    fun isModalAutoZoomEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_MODAL_AUTO_ZOOM, true)

    fun setModalAutoZoomEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_MODAL_AUTO_ZOOM, enabled)
            .apply()
    }

    fun isAutoInputSwitchEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_INPUT_SWITCH, true)

    fun setAutoInputSwitchEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_INPUT_SWITCH, enabled)
            .apply()
    }

    fun isFirstRunCompleted(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_FIRST_RUN_DONE, false)

    fun markFirstRunCompleted(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FIRST_RUN_DONE, true)
            .apply()
    }

    fun evaluateWindowContext(
        hint: X11WindowHint,
        desktopWidth: Int,
        desktopHeight: Int,
        inputOverrideLocked: Boolean = false,
        currentInputMode: SmartInputMode = SmartInputMode.DESKTOP_TRACKPAD
    ): ContextAdaptationDecision {
        val safeW = desktopWidth.coerceAtLeast(320)
        val safeH = desktopHeight.coerceAtLeast(240)
        val areaFraction = (hint.width.toFloat() * hint.height.toFloat()) / (safeW.toFloat() * safeH.toFloat())
        val lowName = "${hint.wmName} ${hint.wmClass}".lowercase(Locale.ROOT)
        val isDesktopOrInstaller = lowName.contains("firefox") ||
            lowName.contains("explorer") ||
            lowName.contains("winefile") ||
            lowName.contains("setup") ||
            lowName.contains("install") ||
            lowName.contains("notepad") ||
            lowName.contains("wordpad")

        val isSmallModal = hint.isTransientModal || (!hint.isFullscreen && areaFraction in 0.02f..0.28f)
        val zoom = if (isSmallModal) {
            (safeW.toFloat() / (hint.width.coerceAtLeast(200) * 1.45f)).coerceIn(1.25f, 2.0f)
        } else 1.0f

        val nextInputMode = when {
            inputOverrideLocked -> currentInputMode
            hint.isFullscreen && !isDesktopOrInstaller -> SmartInputMode.GAMEPAD_DIRECT_TOUCH
            else -> SmartInputMode.DESKTOP_TRACKPAD
        }

        val reason = when {
            isSmallModal -> "Compact Win32 dialog detected (${hint.width}x${hint.height}); applying gentle ${"%.2f".format(Locale.US, zoom)}x auto-zoom."
            nextInputMode == SmartInputMode.GAMEPAD_DIRECT_TOUCH -> "Fullscreen 3D window focused; auto-switched to Gamepad / Direct-Touch."
            else -> "Desktop application focused; Trackpad / Desktop input active."
        }
        return ContextAdaptationDecision(
            shouldAutoZoomModal = isSmallModal,
            suggestedZoomScale = zoom,
            recommendedInputMode = nextInputMode,
            reason = reason
        )
    }

    fun computeSnapBounds(
        choice: SnapVmWindowDecorator.SnapLayoutChoice,
        desktopWidth: Int,
        desktopHeight: Int,
        taskbarHeightPx: Int = 48
    ): WindowBounds {
        val usableW = desktopWidth.coerceAtLeast(320)
        val usableH = (desktopHeight - taskbarHeightPx).coerceAtLeast(200)
        return when (choice) {
            SnapVmWindowDecorator.SnapLayoutChoice.LEFT_HALF -> WindowBounds(0, 0, usableW / 2, usableH)
            SnapVmWindowDecorator.SnapLayoutChoice.RIGHT_HALF -> WindowBounds(usableW / 2, 0, usableW - (usableW / 2), usableH)
            SnapVmWindowDecorator.SnapLayoutChoice.MAXIMIZE -> WindowBounds(0, 0, usableW, usableH)
            SnapVmWindowDecorator.SnapLayoutChoice.CENTER -> {
                val w = (usableW * 0.72f).toInt().coerceAtLeast(300)
                val h = (usableH * 0.72f).toInt().coerceAtLeast(200)
                WindowBounds((usableW - w) / 2, (usableH - h) / 2, w, h)
            }
        }
    }

    fun clampWindowBounds(
        bounds: WindowBounds,
        desktopWidth: Int,
        desktopHeight: Int,
        taskbarHeightPx: Int = 48
    ): WindowBounds {
        val maxW = desktopWidth.coerceAtLeast(320)
        val maxH = (desktopHeight - taskbarHeightPx).coerceAtLeast(200)
        val clampedW = bounds.width.coerceIn(180, maxW)
        val clampedH = bounds.height.coerceIn(120, maxH)
        val clampedX = bounds.x.coerceIn(0, (maxW - clampedW).coerceAtLeast(0))
        val clampedY = bounds.y.coerceIn(0, (maxH - clampedH).coerceAtLeast(0))
        return WindowBounds(clampedX, clampedY, clampedW, clampedH)
    }

    /**
     * Switches between Virtual Workspace 0 and 1, optionally hibernating apps on the inactive workspace
     * via [WineProcessHibernator] and immediately thawing apps on the target workspace.
     */
    fun switchWorkspace(
        containerId: Int,
        targetWorkspace: Int,
        windows: List<X11WindowHint>,
        hibernateInactive: Boolean = true
    ): Pair<Int, Int> {
        val clamped = targetWorkspace.coerceIn(0, 1)
        val thawed = WineProcessHibernator.resumeWorkspace(containerId, clamped)
        var frozen = 0
        if (hibernateInactive) {
            windows.filter { it.workspaceIndex != clamped && it.ownerPid > 1 }.forEach { w ->
                if (WineProcessHibernator.hibernateProcess(w.ownerPid, w.wmName, containerId, w.workspaceIndex)) {
                    frozen++
                }
            }
        }
        return thawed to frozen
    }
}
