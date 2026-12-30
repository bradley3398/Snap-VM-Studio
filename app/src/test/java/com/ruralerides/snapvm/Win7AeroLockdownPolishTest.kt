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

    @Test
    fun qgeOwnershipDetachesVncAndEmitsProvenanceTags() {
        val root = repoRoot()
        val displayScreenKt = File(root, "app/src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt").readText()
        assertTrue(
            "IsolatedVmDisplayCanvas must observe activeQgeClient.state and detach VNC while QGE owns the surface",
            displayScreenKt.contains("val qgeOwnsDisplay = activeQgeClient != null &&") &&
                displayScreenKt.contains("view.detachClient()") &&
                displayScreenKt.contains("active_display_backend_badge")
        )

        val surfaceViewKt = File(root, "app/src/main/java/com/ruralerides/snapvm/ui/components/NativeDisplaySurfaceView.kt").readText()
        assertTrue(
            "surfaceCreated must guard latestBitmap restore from attachedClient on !isQgeZeroCopyActive()",
            surfaceViewKt.contains("if (!isQgeZeroCopyActive()) {\n            attachedClient?.latestNativeBitmap()?.let { latestBitmap = it }\n        }") &&
                surfaceViewKt.contains("setVncAttachedState(true)") &&
                surfaceViewKt.contains("setVncAttachedState(false)")
        )

        val qgeClientKt = File(root, "app/src/main/java/com/ruralerides/snapvm/engine/SnapQgeDisplayClient.kt").readText()
        assertTrue(
            "[SNAPVM-QGE-HOST] must include backend, owner, and vncAttached fields plus post-resume helper",
            qgeClientKt.contains("backend=\$backend owner=\$owner vncAttached=\$vncFlag") &&
                qgeClientKt.contains("fun logPostResumeSummary(") &&
                qgeClientKt.contains("fun activeBackendBadgeLabel(): String")
        )
    }

    @Test
    fun consoleLogRingRetainsStartupAndQgeHeadersUnderHighFrequencyFlood() {
        val ring = ArrayDeque<com.ruralerides.snapvm.engine.ConsoleLogLine>()
        ring.addLast(com.ruralerides.snapvm.engine.ConsoleLogLine("00:00:01", "SYSTEM", "[SNAPVM-BUILD-FP] app=1.0 sha256=6aa13b5959a6"))
        ring.addLast(com.ruralerides.snapvm.engine.ConsoleLogLine("00:00:02", "PREFLIGHT", "preflight ok"))
        ring.addLast(com.ruralerides.snapvm.engine.ConsoleLogLine("00:00:03", "CMD", "qemu-system-x86_64 -accel tcg"))
        ring.addLast(com.ruralerides.snapvm.engine.ConsoleLogLine("00:00:04", "SYSTEM", "[SNAPVM-QGE] initialized qgeRev=qge_rev_2026_12_30_b"))
        ring.addLast(com.ruralerides.snapvm.engine.ConsoleLogLine("00:00:05", "SYSTEM", "[SNAPVM-QGE-HOST] frame_active backend=QGE owner=QGE_2D_MEMFD vncAttached=0"))
        ring.addLast(com.ruralerides.snapvm.engine.ConsoleLogLine("00:00:06", "STDERR", "[SNAPVM-SLIRP] loaded DNS=8.8.8.8 from resolv.conf"))

        // Add 300 duplicate pinned lines and 1200 noisy d3d9_rb lines to force overflow beyond 1200.
        repeat(300) { i ->
            ring.addLast(com.ruralerides.snapvm.engine.ConsoleLogLine("00:01:00", "SYSTEM", "[SNAPVM-QGE-HOST] frame_active dup=$i"))
        }
        repeat(1200) { i ->
            ring.addLast(com.ruralerides.snapvm.engine.ConsoleLogLine("00:02:00", "STDERR", "[SNAPVM-VMVGA-READBACK] d3d9_rb sid=6 rbOk=$i"))
        }

        QemuProcessManager.trimConsoleLogRing(ring, maxSize = 1200, maxPinned = 240)
        assertEquals(1200, ring.size)
        assertTrue(ring.any { it.text.contains("[SNAPVM-BUILD-FP]") })
        assertTrue(ring.any { it.stream == "PREFLIGHT" })
        assertTrue(ring.any { it.stream == "CMD" })
        assertTrue(ring.any { it.text.contains("qgeRev=qge_rev_2026_12_30_b") })
        assertTrue(ring.any { it.text.contains("owner=QGE_2D_MEMFD") })
        assertTrue(ring.any { it.text.contains("[SNAPVM-SLIRP]") })

        val pmKt = File(repoRoot(), "app/src/main/java/com/ruralerides/snapvm/engine/QemuProcessManager.kt").readText()
        assertTrue(
            "QemuProcessManager must emit post_screen_on and post_dns_reload QGE owner summaries",
            pmKt.contains("emitQgeOwnerSummary(\"post_screen_on\")") &&
                pmKt.contains("emitQgeOwnerSummary(\"post_dns_reload\")")
        )
    }

    @Test
    fun phase2AeroReadbackCadenceGuardsHold() {
        val buildScript = File(repoRoot(), "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue(
            "build_qemu_vmvga_android.sh must unlock async readback after recovery with SNAPVM_FORCE_SYNC_READBACK override",
            buildScript.contains("SNAPVM_FORCE_SYNC_READBACK") &&
                buildScript.contains("snapvm_rb_settled_async_ok") &&
                buildScript.contains("if (!snapvm_rb_settled_async_ok)")
        )
        assertTrue(
            "build_qemu_vmvga_android.sh must throttle redundant shadow snapvm_sample_rgb_stats calls after recovery",
            buildScript.contains("snapvm_want_shadow_sample") &&
                buildScript.contains("(snapvm_watchdog_tripped && !snapvm_watchdog_recovery_logged)")
        )
        assertTrue(
            "build_qemu_vmvga_android.sh must compute clamped dirty-rect union for vmvga_console_update",
            buildScript.contains("Dirty-rect union enabled") &&
                buildScript.contains("int64_t ux0 = (int64_t)s->screen_width;") &&
                buildScript.contains("vmvga_console_update(s->vga.con, (int)ux0, (int)uy0, (int)(ux1 - ux0), (int)(uy1 - uy0));")
        )
    }
}
