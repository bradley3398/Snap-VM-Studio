package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.VncClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class SnapLinuxNativeXorgBackendTest {

    @Test
    fun containerConfigDefaultsToNativeXorgVncAndRoundTripsBothBackends() {
        val tempDir = Files.createTempDirectory("snaplinux_xorg_cfg_").toFile()
        try {
            val defaultCfg = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "c_default",
                name = "Debian Trixie",
                distroId = "debian_13"
            )
            assertEquals(
                SnapLinuxContainerConfigStore.LinuxDisplayBackend.XORG_NATIVE_VNC,
                defaultCfg.displayBackend
            )

            // Persist & reload XORG_NATIVE_VNC
            assertTrue(SnapLinuxContainerConfigStore.saveConfig(tempDir, defaultCfg).isFile)
            val loadedNative = SnapLinuxContainerConfigStore.loadConfig(tempDir)
            assertEquals(
                SnapLinuxContainerConfigStore.LinuxDisplayBackend.XORG_NATIVE_VNC,
                loadedNative?.displayBackend
            )

            // Switch to EMBEDDED_X11 and verify persistence
            val embeddedCfg = defaultCfg.copy(
                displayBackend = SnapLinuxContainerConfigStore.LinuxDisplayBackend.EMBEDDED_X11
            )
            assertTrue(SnapLinuxContainerConfigStore.saveConfig(tempDir, embeddedCfg).isFile)
            val loadedEmbedded = SnapLinuxContainerConfigStore.loadConfig(tempDir)
            assertEquals(
                SnapLinuxContainerConfigStore.LinuxDisplayBackend.EMBEDDED_X11,
                loadedEmbedded?.displayBackend
            )

            // Legacy JSON without displayBackend field upgrades cleanly to XORG_NATIVE_VNC
            File(tempDir, "config.json").writeText(
                """{"containerId":"c_legacy","name":"Legacy Debian","distroId":"debian_13"}"""
            )
            val upgradedLegacy = SnapLinuxContainerConfigStore.loadConfig(tempDir)
            assertEquals(
                SnapLinuxContainerConfigStore.LinuxDisplayBackend.XORG_NATIVE_VNC,
                upgradedLegacy?.displayBackend
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun desktopSessionScriptLaunchesUpstreamXtigervncAndCleansUpOnTrap() {
        val nativeScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            displayNumber = 12,
            dpi = 144,
            useNativeXorgVnc = true,
            vncPort = 5912,
            screenWidth = 1600,
            screenHeight = 900
        )

        assertTrue("Script must export local UNIX DISPLAY :12", nativeScript.contains("export DISPLAY=\":12\""))
        assertTrue("Script must probe Xtigervnc or Xvnc", nativeScript.contains("Xtigervnc") && nativeScript.contains("Xvnc"))
        assertTrue("Script must bind RFB port 5912 on localhost", nativeScript.contains("-rfbport 5912") && nativeScript.contains("-localhost"))
        assertTrue("Script must set geometry 1600x900", nativeScript.contains("-geometry 1600x900"))
        assertTrue("Script must enable AcceptSetDesktopSize for live RandR resize", nativeScript.contains("-AcceptSetDesktopSize=1"))
        assertTrue("Script must disable TCP X11 listener", nativeScript.contains("-nolisten tcp"))
        assertTrue("Script must wait for X11 UNIX socket /tmp/.X11-unix/X12", nativeScript.contains("/tmp/.X11-unix/X12"))
        assertTrue("Script must enable real X.Org MIT-SHM for GTK/Qt", nativeScript.contains("export GDK_DISABLE_SHM=\"0\"") && nativeScript.contains("export QT_X11_NO_MITSHM=\"0\""))
        assertTrue(
            "Script must terminate Xtigervnc PID on exit trap",
            nativeScript.contains("kill \"\$XORG_VNC_PID\"") && nativeScript.contains("\"\${XORG_VNC_PID:-}\"")
        )

        val embeddedScript = SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            displayNumber = 12,
            dpi = 144,
            useNativeXorgVnc = false
        )
        assertTrue("Embedded X11 mode uses TCP 127.0.0.1:12", embeddedScript.contains("export DISPLAY=\"127.0.0.1:12\""))
        assertTrue("Embedded X11 mode keeps GDK_DISABLE_SHM=1", embeddedScript.contains("export GDK_DISABLE_SHM=\"1\""))
        assertFalse("Embedded X11 mode must not start Xtigervnc", embeddedScript.contains("-rfbport"))
    }

    @Test
    fun provisioningIncludesUpstreamXorgVncServerAcrossAllDistroPackageManagers() {
        val aptPkgs = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            SnapLinuxContainerEngine.PackageManagerKind.APT
        )
        val apkPkgs = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            SnapLinuxContainerEngine.PackageManagerKind.APK
        )
        val dnfPkgs = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            SnapLinuxContainerEngine.PackageManagerKind.DNF
        )
        val pacmanPkgs = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
            SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN
        )
        val cliPkgs = SnapLinuxHardeningAndProvisionEngine.tier1CoreDesktopPackages(
            SnapLinuxContainerEngine.DesktopGuiProfile.TERMINAL_ONLY,
            SnapLinuxContainerEngine.PackageManagerKind.APT
        )

        assertTrue("APT GUI tier1 must install tigervnc-standalone-server", aptPkgs.contains("tigervnc-standalone-server"))
        assertTrue("APK GUI tier1 must install tigervnc", apkPkgs.contains("tigervnc"))
        assertTrue("DNF GUI tier1 must install tigervnc-server-minimal", dnfPkgs.contains("tigervnc-server-minimal"))
        assertTrue("PACMAN GUI tier1 must install tigervnc", pacmanPkgs.contains("tigervnc"))
        assertFalse("Terminal-only profile must not pull Xorg VNC server", cliPkgs.contains("tigervnc-standalone-server"))

        // Quick 1-package Warm Boot upgrade script works for all 4 package managers
        assertTrue(
            SnapLinuxHardeningAndProvisionEngine.generateQuickXorgVncInstallScript(
                SnapLinuxContainerEngine.PackageManagerKind.APT
            ).contains("tigervnc-standalone-server")
        )
        assertTrue(
            SnapLinuxHardeningAndProvisionEngine.generateQuickXorgVncInstallScript(
                SnapLinuxContainerEngine.PackageManagerKind.APK
            ).contains("apk add --no-cache tigervnc")
        )
        assertTrue(
            SnapLinuxHardeningAndProvisionEngine.generateQuickXorgVncInstallScript(
                SnapLinuxContainerEngine.PackageManagerKind.DNF
            ).contains("tigervnc-server-minimal")
        )
        assertTrue(
            SnapLinuxHardeningAndProvisionEngine.generateQuickXorgVncInstallScript(
                SnapLinuxContainerEngine.PackageManagerKind.PACMAN
            ).contains("pacman -Sy --noconfirm --needed tigervnc")
        )

        // Binary detection in container rootfs
        val rootfs = Files.createTempDirectory("snaplinux_xorg_bin_").toFile()
        try {
            assertFalse(SnapLinuxHardeningAndProvisionEngine.hasNativeXorgVncBinary(rootfs))
            val binFile = File(rootfs, "usr/bin/Xtigervnc")
            binFile.parentFile?.mkdirs()
            binFile.writeText("#!/bin/sh\n")
            assertTrue(SnapLinuxHardeningAndProvisionEngine.hasNativeXorgVncBinary(rootfs))
        } finally {
            rootfs.deleteRecursively()
        }
    }

    @Test
    fun vncClientBuildsValidRfbSetDesktopSizePacketAndAdvertisesExtendedDesktopSize() {
        val packet = VncClient.buildSetDesktopSizePacket(width = 1920, height = 1080)
        assertEquals(24, packet.size)

        val buf = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        assertEquals(251, buf.get().toInt() and 0xFF) // RFB SetDesktopSize message type
        assertEquals(0, buf.get().toInt() and 0xFF)   // padding
        assertEquals(1920, buf.short.toInt() and 0xFFFF)
        assertEquals(1080, buf.short.toInt() and 0xFFFF)
        assertEquals(1, buf.get().toInt() and 0xFF)   // number-of-screens
        assertEquals(0, buf.get().toInt() and 0xFF)   // padding
        assertEquals(0, buf.int)                      // screen ID (default 0)
        assertEquals(0, buf.short.toInt() and 0xFFFF) // x-position
        assertEquals(0, buf.short.toInt() and 0xFFFF) // y-position
        assertEquals(1920, buf.short.toInt() and 0xFFFF)
        assertEquals(1080, buf.short.toInt() and 0xFFFF)
        assertEquals(0, buf.int)                      // flags

        // Encodings advertisement
        val withExt = VncClient.choosePreferredEncodings(
            useRgb565 = false,
            isLocalIpc = true,
            enableExtendedDesktopSize = true
        )
        assertTrue("ExtendedDesktopSize (-308) must be advertised when enabled", withExt.contains(-308))

        val legacyDefault = VncClient.choosePreferredEncodings(
            useRgb565 = true,
            isLocalIpc = false
        )
        assertEquals("Legacy encoding list count preserved for compatibility", 4, legacyDefault.size)
        assertFalse(legacyDefault.contains(-308))
    }
}
