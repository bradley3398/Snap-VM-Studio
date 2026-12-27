package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File

/**
 * Global settings store dedicated EXCLUSIVELY to the **SnapLinux** subsystem
 * (no Wine/Proton or QEMU settings bleed into this store).
 */
object SnapLinuxGlobalSettingsStore {

    private const val PREFS_NAME = "snap_linux_global_settings_v1"

    enum class LinuxDisplayTransport(val id: String, val label: String, val detail: String) {
        XTIGERVNC_RFB("xtigervnc", "Xtigervnc RFB (Universal)", "Stable VNC framebuffer transport compatible with all distros"),
        DIRECT_X11_MIT_SHM("direct_x11_shm", "Direct X11 + MIT-SHM (Low-Latency)", "Binds in-app WinlatorXServer Unix socket into PRoot to bypass VNC encode/decode")
    }

    enum class VirglModePreference(val id: String, val label: String) {
        AUTO("auto", "Auto Fallback (ANGLE-Vulkan → ANGLE-GL → Native EGL)"),
        ANGLE_VULKAN("angle-vulkan", "ANGLE Vulkan (Prefer Adreno / Mali Vulkan)"),
        ANGLE_GL("angle-gl", "ANGLE OpenGL ES"),
        EGL_GLES("egl-gles", "Native Android EGL / GLES"),
        ANGLE_NULL("angle-null", "ANGLE Vulkan-Null (Diagnostic Probe)")
    }

    data class LinuxGlobalSettings(
        val virglMode: VirglModePreference = VirglModePreference.AUTO,
        val virglVerboseDebug: Boolean = true,
        val displayTransport: LinuxDisplayTransport = LinuxDisplayTransport.XTIGERVNC_RFB,
        val disableDri3PresentWaitFence: Boolean = false,
        val enableExperimentalMaliPanvk: Boolean = false,
        val defaultScreenWidth: Int = 1280,
        val defaultScreenHeight: Int = 720,
        val defaultDpi: Int = 120,
        val defaultPulseAudioEnabled: Boolean = true,
        val defaultPulseLatencyMs: Int = 60,
        val defaultProotLink2Symlink: Boolean = true,
        val defaultProotSeccomp: Boolean = true,
        val defaultXfwmCompositorOff: Boolean = true,
        val autoStartVirglOnBoot: Boolean = true
    )

    fun load(context: Context): LinuxGlobalSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val modeId = prefs.getString("virgl_mode", VirglModePreference.AUTO.id) ?: VirglModePreference.AUTO.id
        val transportId = prefs.getString("display_transport", LinuxDisplayTransport.XTIGERVNC_RFB.id)
            ?: LinuxDisplayTransport.XTIGERVNC_RFB.id
        return LinuxGlobalSettings(
            virglMode = VirglModePreference.entries.firstOrNull { it.id == modeId } ?: VirglModePreference.AUTO,
            virglVerboseDebug = prefs.getBoolean("virgl_verbose_debug", true),
            displayTransport = LinuxDisplayTransport.entries.firstOrNull { it.id == transportId }
                ?: LinuxDisplayTransport.XTIGERVNC_RFB,
            disableDri3PresentWaitFence = prefs.getBoolean("dri3_disable_present_wait", false),
            enableExperimentalMaliPanvk = prefs.getBoolean("mali_panvk_opt_in", false),
            defaultScreenWidth = prefs.getInt("default_w", 1280).coerceIn(640, 3840),
            defaultScreenHeight = prefs.getInt("default_h", 720).coerceIn(480, 2160),
            defaultDpi = prefs.getInt("default_dpi", 120).coerceIn(96, 240),
            defaultPulseAudioEnabled = prefs.getBoolean("pulse_enabled", true),
            defaultPulseLatencyMs = prefs.getInt("pulse_latency_ms", 60).coerceIn(20, 250),
            defaultProotLink2Symlink = prefs.getBoolean("proot_link2symlink", true),
            defaultProotSeccomp = prefs.getBoolean("proot_seccomp", true),
            defaultXfwmCompositorOff = prefs.getBoolean("xfwm_compositor_off", true),
            autoStartVirglOnBoot = prefs.getBoolean("auto_start_virgl", true)
        )
    }

    fun save(context: Context, settings: LinuxGlobalSettings) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("virgl_mode", settings.virglMode.id)
            .putBoolean("virgl_verbose_debug", settings.virglVerboseDebug)
            .putString("display_transport", settings.displayTransport.id)
            .putBoolean("dri3_disable_present_wait", settings.disableDri3PresentWaitFence)
            .putBoolean("mali_panvk_opt_in", settings.enableExperimentalMaliPanvk)
            .putInt("default_w", settings.defaultScreenWidth)
            .putInt("default_h", settings.defaultScreenHeight)
            .putInt("default_dpi", settings.defaultDpi)
            .putBoolean("pulse_enabled", settings.defaultPulseAudioEnabled)
            .putInt("pulse_latency_ms", settings.defaultPulseLatencyMs)
            .putBoolean("proot_link2symlink", settings.defaultProotLink2Symlink)
            .putBoolean("proot_seccomp", settings.defaultProotSeccomp)
            .putBoolean("xfwm_compositor_off", settings.defaultXfwmCompositorOff)
            .putBoolean("auto_start_virgl", settings.autoStartVirglOnBoot)
            .apply()
    }

    /**
     * Synchronously cleans SnapLinux-only temporary caches (VirGL probe logs/sockets,
     * downloaded Mesa overlay tarballs, PRoot temp staging) without touching Wine or QEMU files.
     */
    fun cleanLinuxTempCaches(cacheDir: File): Long {
        var reclaimed = 0L
        val targets = listOf(
            File(cacheDir, "virgl_logs"),
            File(cacheDir, "virgl_tmp"),
            File(cacheDir, "mesa_overlays"),
            File(cacheDir, "linux_downloads")
        )
        for (dir in targets) {
            if (!dir.exists()) continue
            reclaimed += computeRegularBytes(dir)
            runCatching { RootfsSafeIo.deleteDirectoryNoFollow(dir) }
        }
        return reclaimed
    }

    private fun computeRegularBytes(root: File): Long {
        var bytes = 0L
        runCatching {
            root.walkTopDown().forEach { f ->
                if (f.isFile && !java.nio.file.Files.isSymbolicLink(f.toPath())) {
                    bytes += f.length()
                }
            }
        }
        return bytes
    }
}
