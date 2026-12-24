package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Companion integration for **Termux:X11 (`com.termux.x11` / Xlorie)** — the best direct-GPU
 * X11 display viewer on Android (`DRI3` + `Present` + zero-copy `AHardwareBuffer`).
 *
 * Uses explicit `<queries><package android:name="com.termux.x11" /></queries>` visibility
 * (Google Play compliant — no broad package scanning).
 */
object TermuxX11Bridge {

    const val PACKAGE_NAME = "com.termux.x11"
    const val RELEASES_URL = "https://github.com/termux/termux-x11/releases"

    data class GpuViewerRecommendation(
        val title: String,
        val summary: String,
        val bestEngineLabel: String
    )

    fun isInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(PACKAGE_NAME, 0)
        true
    }.getOrDefault(false)

    fun buildLaunchIntent(context: Context): Intent? =
        context.packageManager.getLaunchIntentForPackage(PACKAGE_NAME)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun buildReleasesIntent(): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /**
     * Opens **Termux:X11** directly if installed; otherwise opens its official GitHub releases page
     * so users never hit a dead-end button.
     */
    fun launchOrOpenReleases(context: Context): Pair<Boolean, String> {
        val launchIntent = buildLaunchIntent(context)
        return if (launchIntent != null) {
            runCatching { context.startActivity(launchIntent) }
                .fold(
                    onSuccess = { true to "Opened Termux:X11 (DRI3 / AHardwareBuffer 3D viewer)" },
                    onFailure = { false to "Could not launch Termux:X11: ${it.message}" }
                )
        } else {
            runCatching { context.startActivity(buildReleasesIntent()) }
                .fold(
                    onSuccess = { true to "Termux:X11 isn't installed yet — opened official GitHub releases." },
                    onFailure = { false to "Install Termux:X11 from $RELEASES_URL" }
                )
        }
    }

    /**
     * Produces a hardware-accurate recommendation for Linux & Wine direct-GPU 3D acceleration.
     */
    fun recommendBestGpuPath(
        isAdrenoGpu: Boolean,
        virglBundled: Boolean,
        termuxX11Installed: Boolean
    ): GpuViewerRecommendation = when {
        isAdrenoGpu && termuxX11Installed -> GpuViewerRecommendation(
            title = "Best Setup Ready: Termux:X11 + Turnip/Zink",
            summary = "Adreno + Termux:X11 enables DRI3 zero-copy AHardwareBuffer presentation for maximum 3D FPS.",
            bestEngineLabel = "Termux:X11 + Turnip/Zink"
        )
        isAdrenoGpu -> GpuViewerRecommendation(
            title = "Built-in Turnip/Zink + VirGL Ready",
            summary = "Use TigerVNC for rock-solid apps, VirGL for bundled 3D, or install Termux:X11 for DRI3 zero-copy 3D.",
            bestEngineLabel = "Turnip/Zink (+ Termux:X11 for DRI3)"
        )
        virglBundled -> GpuViewerRecommendation(
            title = "Best Built-in: VirGL 3D (virpipe)",
            summary = "Your bundled libvirgl_test_server.so accelerates OpenGL 3D on Mali/Xclipse/PowerVR with zero extra apps.",
            bestEngineLabel = "VirGL 3D (Built-in)"
        )
        else -> GpuViewerRecommendation(
            title = "Compatibility Path: TigerVNC + llvmpipe",
            summary = "Install Termux:X11 for faster DRI3 presentation where supported by your GPU driver.",
            bestEngineLabel = "TigerVNC / Termux:X11"
        )
    }
}
