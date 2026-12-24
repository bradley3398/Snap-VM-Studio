package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapDisplayPortPool
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineDisplayBackend
import com.ruralerides.snapvm.engine.WineTigerVncBridge
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * Verifies Wine / Proton TigerVNC (Real X.Org) display backend integration:
 * - `WineDisplayBackend` enum & JSON round-trip persistence in `WineContainerConfig`
 * - Disjoint RFB port allocation (`5921..5929`) isolated from QEMU (`5900..5909`) & SnapLinux (`5910..5919`)
 * - Detection of installed SnapLinux rootfs providing `Xtigervnc` / `Xvnc`
 * - Generated `Xtigervnc` PRoot launcher script flags (`-listen tcp`, `-ac`, `-localhost`, `-SecurityTypes None`, `-AlwaysShared`, `trap cleanup`)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WineTigerVncBackendTest {

    @Test
    fun wineContainerConfigPersistsDisplayBackendAndDefaultsToSnapVmX11() {
        val defaultCfg = WineContainerConfig(containerId = 42)
        assertEquals(WineDisplayBackend.SNAPVM_X11, defaultCfg.displayBackend)
        assertEquals(WineDisplayBackend.SNAPVM_X11, WineDisplayBackend.fromId(null))
        assertEquals(WineDisplayBackend.SNAPVM_X11, WineDisplayBackend.fromId("unknown_backend"))

        val tigerCfg = defaultCfg.copy(displayBackend = WineDisplayBackend.XORG_TIGER_VNC)
        val jsonText = tigerCfg.toJson().toString()
        val reloaded = WineContainerConfigStore.fromJson(JSONObject(jsonText), fallbackContainerId = 42)
        assertEquals(WineDisplayBackend.XORG_TIGER_VNC, reloaded.displayBackend)
    }

    @Test
    fun wineTigerVncRfbPortsAreStrictlyDisjointFromQemuAndSnapLinux() {
        val qemuPorts = (SnapDisplayPortPool.QEMU_VNC_PORT_MIN..SnapDisplayPortPool.QEMU_VNC_PORT_MAX).toSet()
        val linuxRfbPorts = (5910..5919).toSet()
        val wineRfbPorts = (SnapDisplayPortPool.WINE_DISPLAY_MIN..SnapDisplayPortPool.WINE_DISPLAY_MAX)
            .map { WineTigerVncBridge.rfbPortForDisplay(it) }
            .toSet()

        assertEquals((5921..5929).toSet(), wineRfbPorts)
        assertTrue("Wine RFB ports must never overlap QEMU VNC ports", wineRfbPorts.intersect(qemuPorts).isEmpty())
        assertTrue("Wine RFB ports must never overlap SnapLinux RFB ports", wineRfbPorts.intersect(linuxRfbPorts).isEmpty())
    }

    @Test
    fun launchScriptConfiguresHeadlessTigerVncForLoopbackTcpWineClients() {
        val script = WineTigerVncBridge.buildTigerVncLaunchScript(
            displayNumber = 3,
            rfbPort = 5923,
            width = 1601, // odd width rounded even for X.Org/RFB
            height = 900,
            dpi = 120,
            startWindowManager = true
        )
        assertTrue("Must clean up processes and locks on exit", script.contains("trap cleanup EXIT INT TERM"))
        assertTrue("Must listen on loopback X11 TCP for Bionic Wine clients", script.contains("-listen tcp"))
        assertTrue("Must disable host access control so Wine Bionic TCP connects cleanly", script.contains("-ac"))
        assertTrue("Must bind RFB port to localhost only", script.contains("-localhost"))
        assertTrue("Must pass exact RFB port", script.contains("-rfbport 5923"))
        assertTrue("Must disable RFB auth over loopback", script.contains("-SecurityTypes None"))
        assertTrue("Must round odd geometry width to even", script.contains("-geometry 1600x900"))
        assertTrue("Must include DPI setting", script.contains("-dpi 120"))
        assertTrue("Must support seamless window manager mode", script.contains("openbox") && script.contains("xfwm4"))
        assertTrue("Must include compatibility fallback launch", script.contains("Retrying with compatibility flags"))
    }

    @Test
    fun findXorgHostRootfsDetectsTigerVncAndReturnsNullWhenAbsent() {
        val tempFiles = Files.createTempDirectory("snap_wine_vnc_files_").toFile()
        try {
            assertNull(WineTigerVncBridge.findXorgHostRootfs(tempFiles))
            assertFalse(WineTigerVncBridge.isTigerVncAvailable(tempFiles))

            val rootfs = File(tempFiles, "snaplinux_containers/debian_test/rootfs")
            val usrBin = File(rootfs, "usr/bin").apply { mkdirs() }
            File(rootfs, "bin").mkdirs()
            File(rootfs, ".snaplinux_meta").writeText("distro=debian-13\ndisplayName=Debian 13\n")
            assertNull(
                "Rootfs without Xtigervnc/Xvnc must not match",
                WineTigerVncBridge.findXorgHostRootfs(tempFiles)
            )

            File(usrBin, "Xtigervnc").apply {
                writeText("#!/bin/sh\n")
                setExecutable(true)
            }
            val found = WineTigerVncBridge.findXorgHostRootfs(tempFiles)
            assertNotNull("Rootfs with Xtigervnc must be discovered", found)
            assertTrue(WineTigerVncBridge.isTigerVncAvailable(tempFiles))
            assertEquals(rootfs.canonicalPath, found!!.canonicalPath)
        } finally {
            tempFiles.deleteRecursively()
        }
    }
}
