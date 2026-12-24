package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapVirgl3dSidecar
import com.ruralerides.snapvm.engine.TermuxX11Bridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Verifies the shared direct-GPU / 3D viewer integration for both Linux and Wine:
 * - `SnapVirgl3dSidecar` socket conventions, bundling probe, and graceful fallback when binary missing
 * - `TermuxX11Bridge` package ID, official releases URL, and GPU-specific recommendations
 * - `AndroidManifest.xml` declares `<package android:name="com.termux.x11" />` in `<queries>`
 */
class DirectGpuViewerBridgeTest {

    @Test
    fun virglSidecarPathsMatchLinuxAndWineConventions() {
        val root = Files.createTempDirectory("snap_virgl_test_").toFile()
        try {
            val linuxSock = SnapVirgl3dSidecar.socketFileForLinux(root)
            assertEquals("tmp/.virgl_test", linuxSock.relativeTo(root).invariantSeparatorsPath)

            val wineSock = SnapVirgl3dSidecar.socketFileForWine(root, 7)
            assertEquals("virgl/virgl_wine_7.sock", wineSock.relativeTo(root).invariantSeparatorsPath)
            assertTrue("Parent virgl directory must be created", wineSock.parentFile!!.isDirectory)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun virglSidecarHandlesMissingBinaryGracefully() {
        val emptyDir = Files.createTempDirectory("snap_virgl_empty_").toFile()
        try {
            assertFalse(SnapVirgl3dSidecar.isBundled(""))
            assertFalse(SnapVirgl3dSidecar.isBundled(emptyDir.absolutePath))
            val logs = mutableListOf<String>()
            val started = SnapVirgl3dSidecar.start(
                tag = "unit_test_missing",
                nativeLibraryDir = emptyDir.absolutePath,
                cacheDir = emptyDir,
                socketFile = File(emptyDir, "test.sock"),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                onLog = { logs.add(it) }
            )
            assertFalse("Must return false when libvirgl_test_server.so is absent", started)
            assertFalse(SnapVirgl3dSidecar.isRunning("unit_test_missing"))
            assertNull(SnapVirgl3dSidecar.activeSocket("unit_test_missing"))
            assertTrue(logs.any { it.contains("not bundled") })
        } finally {
            SnapVirgl3dSidecar.stop("unit_test_missing")
            emptyDir.deleteRecursively()
        }
    }

    @Test
    fun termuxX11BridgeProvidesAccurateGpuRecommendationsAndManifestVisibility() {
        assertEquals("com.termux.x11", TermuxX11Bridge.PACKAGE_NAME)
        assertTrue(TermuxX11Bridge.RELEASES_URL.startsWith("https://github.com/termux/termux-x11"))

        val adrenoReady = TermuxX11Bridge.recommendBestGpuPath(
            isAdrenoGpu = true,
            virglBundled = true,
            termuxX11Installed = true
        )
        assertTrue(adrenoReady.bestEngineLabel.contains("Termux:X11"))
        assertTrue(adrenoReady.summary.contains("DRI3"))

        val maliBuiltIn = TermuxX11Bridge.recommendBestGpuPath(
            isAdrenoGpu = false,
            virglBundled = true,
            termuxX11Installed = false
        )
        assertTrue(maliBuiltIn.bestEngineLabel.contains("VirGL"))

        val manifest = File("src/main/AndroidManifest.xml")
            .takeIf { it.isFile }
            ?: File("app/src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml must exist", manifest.isFile)
        val manifestText = manifest.readText(Charsets.UTF_8)
        assertTrue(
            "AndroidManifest must declare com.termux.x11 in <queries>",
            manifestText.contains("""<package android:name="com.termux.x11" />""")
        )
    }
}
