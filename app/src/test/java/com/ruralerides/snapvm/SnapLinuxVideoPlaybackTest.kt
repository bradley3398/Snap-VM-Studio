package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SmartMediaOffloadBridge
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Verifies end-to-end Linux video playback fixes:
 * - Firefox ESR 128+/140+ in-process audio/video codec prefs (`media.allow-audio-non-utility`,
 *   `media.cubeb.sandbox = false`, `media.ffmpeg.enabled`, `media.ffvpx.enabled`, RDD/Utility disabled)
 * - PRoot-safe `/etc/mpv/mpv.conf` & `/usr/local/bin/snap-video` player launcher
 * - Desktop icons (`SnapVideo.desktop`) and `snap-xdg-open` video routing
 * - Warm-boot & on-demand FFmpeg + MPV codec installer scripts across APT/APK/PACMAN/DNF
 * - `SmartMediaOffloadBridge` YouTube & local video detection for 60fps Android hardware handoff
 */
class SnapLinuxVideoPlaybackTest {

    @Test
    fun firefoxProfileEnablesInProcessAudioVideoDecodersAndWritesMpvConfig() {
        val root = Files.createTempDirectory("snap_video_ff_").toFile()
        try {
            SnapLinuxPowerOsSuiteEngine.installProotSafeFirefoxPerformanceProfile(root)

            val prefsFile = File(root, "etc/firefox-esr/snapvm-proot.js")
            assertTrue("Firefox PRoot prefs file must exist", prefsFile.isFile)
            val prefs = prefsFile.readText(Charsets.UTF_8)
            assertTrue("Must allow in-process audio when utility process is disabled", prefs.contains("media.allow-audio-non-utility\", true"))
            assertTrue("Must disable cubeb sandbox for PulseAudio over TCP", prefs.contains("media.cubeb.sandbox\", false"))
            assertTrue("Must enable FFmpeg decoder", prefs.contains("media.ffmpeg.enabled\", true"))
            assertTrue("Must enable bundled ffvpx VP8/VP9/AV1 decoder", prefs.contains("media.ffvpx.enabled\", true"))
            assertTrue("Must route FFmpeg in-process (RDD off)", prefs.contains("media.rdd-ffmpeg.enabled\", false"))
            assertTrue("Must route FFmpeg in-process (Utility off)", prefs.contains("media.utility-ffmpeg.enabled\", false"))
            assertTrue("Must set PulseAudio cubeb backend", prefs.contains("media.cubeb.backend\", \"pulse\""))

            val policiesFile = File(root, "etc/firefox-esr/policies/policies.json")
            assertTrue("Firefox enterprise policies.json must exist", policiesFile.isFile)
            val policies = policiesFile.readText(Charsets.UTF_8)
            assertTrue("policies.json must set media.allow-audio-non-utility", policies.contains("\"media.allow-audio-non-utility\""))
            assertTrue("policies.json must set media.cubeb.sandbox", policies.contains("\"media.cubeb.sandbox\""))
            assertTrue("policies.json must set media.ffmpeg.enabled", policies.contains("\"media.ffmpeg.enabled\""))

            val mpvConf = File(root, "etc/mpv/mpv.conf")
            assertTrue("PRoot-safe /etc/mpv/mpv.conf must exist", mpvConf.isFile)
            val mpvText = mpvConf.readText(Charsets.UTF_8)
            assertTrue("mpv.conf must use X11 video output", mpvText.contains("vo=x11"))
            assertTrue("mpv.conf must disable unsupported PRoot hwdec", mpvText.contains("hwdec=no"))
            assertTrue("mpv.conf must use PulseAudio output", mpvText.contains("ao=pulse"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun powerScriptsInstallSnapVideoPlayerAndPulseAudioFirefoxWrapper() {
        val root = Files.createTempDirectory("snap_video_scripts_").toFile()
        try {
            SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(root)

            val snapVideo = File(root, "usr/local/bin/snap-video")
            assertTrue("/usr/local/bin/snap-video must exist", snapVideo.isFile)
            val videoScript = snapVideo.readText(Charsets.UTF_8)
            assertTrue("snap-video must configure PULSE_SERVER", videoScript.contains("PULSE_SERVER"))
            assertTrue("snap-video must run mpv with X11 + PulseAudio", videoScript.contains("--vo=x11") && videoScript.contains("--ao=pulse"))
            assertTrue("snap-video must auto-install codecs if mpv is missing", videoScript.contains("snap-install-video-codecs.sh"))
            assertTrue("snap-video must support Android 60fps handoff", videoScript.contains("snap-open-android"))

            val firefoxWrapper = File(root, "usr/local/bin/firefox")
            assertTrue("/usr/local/bin/firefox wrapper must exist", firefoxWrapper.isFile)
            assertTrue("firefox wrapper must export PULSE_SERVER", firefoxWrapper.readText(Charsets.UTF_8).contains("PULSE_SERVER"))

            val xdgOpen = File(root, "usr/local/bin/snap-xdg-open")
            assertTrue("/usr/local/bin/snap-xdg-open must exist", xdgOpen.isFile)
            val xdgText = xdgOpen.readText(Charsets.UTF_8)
            assertTrue("snap-xdg-open must route video files to snap-video", xdgText.contains(".mp4") && xdgText.contains("/usr/local/bin/snap-video"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun desktopLaunchersIncludeSnapOsVideoPlayerShortcut() {
        val root = Files.createTempDirectory("snap_video_desktop_").toFile()
        try {
            SnapOsThemeAndBrandingEngine.writeSnapOsDesktopLaunchers(root)
            val desktopIcon = File(root, "root/Desktop/SnapVideo.desktop")
            val appEntry = File(root, "usr/share/applications/snap-video.desktop")
            assertTrue("Desktop SnapVideo.desktop must exist", desktopIcon.isFile)
            assertTrue("Application menu snap-video.desktop must exist", appEntry.isFile)
            assertTrue("SnapVideo.desktop must execute /usr/local/bin/snap-video", desktopIcon.readText(Charsets.UTF_8).contains("Exec=/usr/local/bin/snap-video"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun codecInstallerScriptsAndDetectionCoverAllPackageManagers() {
        val root = Files.createTempDirectory("snap_video_codecs_").toFile()
        try {
            assertFalse("Empty rootfs must report missing video codec stack", SnapLinuxHardeningAndProvisionEngine.hasVideoCodecStack(root))

            val binDir = File(root, "usr/bin").apply { mkdirs() }
            File(binDir, "ffmpeg").writeText("#!/bin/sh\n")
            assertFalse("Only ffmpeg without mpv must still report incomplete stack", SnapLinuxHardeningAndProvisionEngine.hasVideoCodecStack(root))

            File(binDir, "mpv").writeText("#!/bin/sh\n")
            assertTrue("Both ffmpeg and mpv present must report ready", SnapLinuxHardeningAndProvisionEngine.hasVideoCodecStack(root))

            SnapLinuxContainerEngine.PackageManagerKind.entries.forEach { pm ->
                val script = SnapLinuxHardeningAndProvisionEngine.generateQuickVideoCodecsInstallScript(pm)
                assertTrue("Script for ${pm.binary} must install mpv", script.contains("mpv"))
                assertTrue("Script for ${pm.binary} must install ffmpeg", script.contains("ffmpeg"))
            }

            val written = SnapLinuxHardeningAndProvisionEngine.writeQuickVideoCodecsInstallScript(
                root,
                SnapLinuxContainerEngine.PackageManagerKind.APT
            )
            assertTrue("Codec install script must be written to rootfs", written.isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun desktopProfilesBundleFfmpegAndMpv() {
        val guiProfiles = listOf(
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            SnapLinuxContainerEngine.DesktopGuiProfile.LXQT_2_4,
            SnapLinuxContainerEngine.DesktopGuiProfile.MATE_1_28,
            SnapLinuxContainerEngine.DesktopGuiProfile.KDE_PLASMA
        )
        guiProfiles.forEach { profile ->
            assertTrue("${profile.name} aptPackages must include ffmpeg", "ffmpeg" in profile.aptPackages)
            assertTrue("${profile.name} aptPackages must include mpv", "mpv" in profile.aptPackages)
            assertTrue("${profile.name} apkPackages must include ffmpeg", "ffmpeg" in profile.apkPackages)
            assertTrue("${profile.name} apkPackages must include mpv", "mpv" in profile.apkPackages)
            assertTrue("${profile.name} pacmanPackages must include ffmpeg", "ffmpeg" in profile.pacmanPackages)
            assertTrue("${profile.name} pacmanPackages must include mpv", "mpv" in profile.pacmanPackages)
            assertTrue("${profile.name} dnfPackages must include mpv", "mpv" in profile.dnfPackages)
        }
    }

    @Test
    fun smartMediaOffloadBridgeDetectsYoutubeAndLocalVideos() {
        val yt = SmartMediaOffloadBridge.detectFromText("https://www.youtube.com/watch?v=liQ2z2P_abc")
        assertNotNull("YouTube watch URL must be detected", yt)
        assertEquals("YouTube Video", yt?.displayTitle)
        assertFalse("YouTube URL must not be flagged as local file", yt!!.isLocalFile)

        val dir = Files.createTempDirectory("snap_video_local_").toFile()
        try {
            val mp4 = File(dir, "sample_demo.mp4").apply { writeBytes(ByteArray(16)) }
            val local = SmartMediaOffloadBridge.detectFromLocalFile(mp4)
            assertNotNull("Local .mp4 must be detected", local)
            assertTrue("Local .mp4 must be marked isLocalFile", local!!.isLocalFile)
            assertEquals("sample_demo.mp4", local.displayTitle)
        } finally {
            dir.deleteRecursively()
        }
    }
}
