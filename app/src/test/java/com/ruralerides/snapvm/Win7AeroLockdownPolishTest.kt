package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.QemuProcessManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Win7AeroLockdownPolishTest {

    private fun repoRoot(): File {
        val cwd = File(".").canonicalFile
        return if (File(cwd, "scripts/phase2/build_qemu_vmvga_android.sh").exists()) {
            cwd
        } else {
            cwd.parentFile ?: cwd
        }
    }

    @Test
    fun wddmWatchdogGraceAndCleanShutdownConstantsMatchLockdownPolicy() {
        assertEquals(8_000, QemuProcessManager.resolveQgeBlackscreenMs(usesVmvgaSideBySideBinary = true))
        assertEquals(2_000, QemuProcessManager.resolveQgeBlackscreenMs(usesVmvgaSideBySideBinary = false))
        assertEquals(8_000, QemuProcessManager.resolveVmvgaBlackscreenWatchdogMs())
        assertEquals(45, QemuProcessManager.CLEAN_SHUTDOWN_ACPI_TIMEOUT_SEC)
        assertTrue(QemuProcessManager.QMP_QUIT_GRACE_WAIT_MS >= 2_000L)
        assertTrue(QemuProcessManager.SIGTERM_GRACE_WAIT_MS >= 1_000L)
    }

    @Test
    fun switchbackRaceAndStaleFrameClearInvariantsHold() {
        val root = repoRoot()
        val hostCpp = File(root, "app/src/main/cpp/snap_display_host.cpp").readText()
        assertTrue(
            "nativeQgeSetAhbEnabled must reset qgePresentMode alongside qgePresentedSeq",
            hostCpp.contains("ctx->qgePresentedSeq = 0;") && hostCpp.contains("ctx->qgePresentMode = 0;")
        )

        val qgeClientKt = File(root, "app/src/main/java/com/ruralerides/snapvm/engine/SnapQgeDisplayClient.kt").readText()
        assertTrue(
            "logHostDiagIfMilestone must gate modeChanged on presentedSeq > 0",
            qgeClientKt.contains("val modeChanged = presentedSeq > 0 && presentMode != 0 && presentMode != lastLoggedHostPresentMode")
        )

        val surfaceViewKt = File(root, "app/src/main/java/com/ruralerides/snapvm/ui/components/NativeDisplaySurfaceView.kt").readText()
        assertTrue(
            "VNC frameListener must bail out while QGE is active",
            surfaceViewKt.contains("if (isQgeZeroCopyActive()) return@NativeFrameListener")
        )
        assertTrue(
            "renderFrameInternal must bail out while QGE is active",
            surfaceViewKt.contains("if (renderReleased || !surfaceReady || h264HardwareDecodeActive || isQgeZeroCopyActive()) return")
        )
        assertTrue(
            "attachQgeClient must clear stale VNC latestBitmap and clear surface when no QGE frame copied yet",
            surfaceViewKt.contains("clearSurfaceToBlackLocked()") && surfaceViewKt.contains("lastQgePresentNs = 0L")
        )
    }

    @Test
    fun phase2VmvgaWatchdogAndD3d9RbTelemetryPreserveStandingRevisions() {
        val root = repoRoot()
        val buildScript = File(root, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue("vmvga_rev_2026_12_30_b must remain untouched", buildScript.contains("rev=vmvga_rev_2026_12_30_b"))
        assertTrue("VMVGA watchdog default delay should be 8000ms", buildScript.contains("uint64_t ms = 8000ULL;"))
        assertTrue(
            "VMVGA watchdog must gate on live pixels and D3D9 pipeline",
            buildScript.contains("const bool has_live_pixels = (diag_qge_last_nz > 0 || snapvm_diag_last_screen_nz > 0);") &&
                buildScript.contains("const bool has_live_d3d9_pipeline =") &&
                buildScript.contains("(zero_3d_frames || (qge_black && !has_live_pixels))")
        )
        assertTrue(
            "d3d9_rb cap must reset on SID change, raise to 32, and keep periodic screen sampling active",
            buildScript.contains("if (sid != snapvm_d3d9_rb_last_sid)") &&
                buildScript.contains("const bool want_d3d9_rb_log = (snapvm_d3d9_rb_log_count < 32U);") &&
                buildScript.contains("(snapvm_diag_d3d9_rb_ok & 31ULL) == 0ULL")
        )

        val qgeC = File(root, "scripts/phase2/snapvm_qge.c").readText()
        assertTrue("qge_rev_2026_12_30_b must remain untouched", qgeC.contains("qge_rev_2026_12_30_b"))
    }

    @Test
    fun githubWorkflowsLinkJnigraphicsForSnapDisplayHost() {
        val root = repoRoot()
        val buildYml = File(root, ".github/workflows/build.yml").readText()
        val phase2Yml = File(root, ".github/workflows/snapvm-native-phase2.yml").readText()
        val expected = "\"snap_display_host.cpp:libsnap_display_host.so:-landroid -llog -ljnigraphics\""
        assertTrue("build.yml must link -ljnigraphics for snap_display_host.cpp", buildYml.contains(expected))
        assertTrue("snapvm-native-phase2.yml must link -ljnigraphics for snap_display_host.cpp", phase2Yml.contains(expected))
    }

    @Test
    fun libslirpResolvConfFallbackWiringAndCacheBumpHold() {
        val root = repoRoot()
        val pmKt = File(root, "app/src/main/java/com/ruralerides/snapvm/engine/QemuProcessManager.kt").readText()
        assertTrue(
            "QemuProcessManager must export SNAPVM_RESOLV_CONF pointing to the session resolv.conf",
            pmKt.contains("put(\"SNAPVM_RESOLV_CONF\", sessionResolvConfPath)")
        )

        val buildScript = File(root, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue(
            "build_qemu_vmvga_android.sh must patch libslirp with .snapvm_slirp_resolv_v1 stamp and non-recursive helper",
            buildScript.contains(".snapvm_slirp_resolv_v1") &&
                buildScript.contains("SNAPVM_SLIRP_RESOLV_CONF") &&
                buildScript.contains("snapvm_slirp_fopen_resolv") &&
                buildScript.contains("snapvm_slirp_log_dns_loaded") &&
                buildScript.contains("nameserver 8.8.8.8") &&
                buildScript.indexOf("replace_outside_comments(src)") < buildScript.indexOf("helper = (")
        )

        val buildYml = File(root, ".github/workflows/build.yml").readText()
        val phase2Yml = File(root, ".github/workflows/snapvm-native-phase2.yml").readText()
        assertTrue("build.yml sysroot cache key must bump to slirp4.9.1-resolv1", buildYml.contains("slirp4.9.1-resolv1"))
        assertTrue("snapvm-native-phase2.yml sysroot cache key must bump to slirp4.9.1-resolv1", phase2Yml.contains("slirp4.9.1-resolv1"))
    }
}
