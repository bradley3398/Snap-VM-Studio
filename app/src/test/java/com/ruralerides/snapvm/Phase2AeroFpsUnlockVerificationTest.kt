package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.VmRuntimeTunerConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Verifies Phase 2 Aero FPS Unlock Options 1–3:
 * 1. Async/direct readback unlock once settled + geometry resize sync re-arm + opt-in
 *    "Force Sync Readback (Safe Rollback)" toggle injecting both SNAPVM_VMVGA_FORCE_SYNC_RB=1
 *    and SNAPVM_FORCE_SYNC_READBACK=1.
 * 2. Geometry-aware dirty-rect full-screen first-frame update + deduplicated screen_base rebinds.
 * 3. Elimination of steady-state every-32nd-frame CPU RGB walks in both shadow and screen_base
 *    paths (gated behind SNAPVM_VMVGA_DIAG_SAMPLE=1 while preserving initial settle / resize /
 *    SID switch / watchdog diagnostics).
 */
class Phase2AeroFpsUnlockVerificationTest {

    private fun repoRoot(): File =
        generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "scripts/phase2/build_qemu_vmvga_android.sh").exists() }

    @Test
    fun `option 1 async direct readback unlock, resize sync re-arm, and dual rollback env vars`() {
        val script = File(repoRoot(), "scripts/phase2/build_qemu_vmvga_android.sh").readText()

        // Dual env rollback vars accepted
        assertTrue(script.contains("""getenv(\"SNAPVM_VMVGA_FORCE_SYNC_RB\")"""))
        assertTrue(script.contains("""getenv(\"SNAPVM_FORCE_SYNC_READBACK\")"""))

        // Brief sync settlement re-armed on geometry changes
        assertTrue(script.contains("static uint32_t snapvm_resize_settle_frames = 0;"))
        assertTrue(script.contains("snapvm_resize_settle_frames = 4U;"))
        assertTrue(script.contains("snapvm_resize_settle_frames == 0U &&"))
        assertTrue(script.contains("!snapvm_geometry_dirty &&"))

        // Unlock direct_screen_readback & stop forcing copy_to_screen=true once settled
        assertTrue(script.contains("const bool snapvm_recovery_active = snapvm_force_cpu_readback;"))
        assertTrue(script.contains("const bool snapvm_forced_cpu_rb = snapvm_recovery_active && !snapvm_rb_settled_async_ok;"))
        assertTrue(script.contains("if (snapvm_forced_cpu_rb) {"))
        assertTrue(script.contains("snapvm_forced_cpu_rb ? true : !direct_screen_readback"))
    }

    @Test
    fun `option 2 geometry-aware dirty-rect first-frame full update and deduplicated console rebinds`() {
        val script = File(repoRoot(), "scripts/phase2/build_qemu_vmvga_android.sh").readText()

        // Geometry-dirty tracking forces full-screen update on frame 1 after resize
        assertTrue(script.contains("static bool snapvm_geometry_dirty = false;"))
        assertTrue(script.contains("snapvm_geometry_dirty = true;"))
        assertTrue(script.contains("!snapvm_geometry_dirty &&"))
        assertTrue(script.contains("snapvm_geometry_dirty = false;"))

        // Deduplicated snapvm_ensure_console_bound_to_screen_base on steady-state settled frames
        assertTrue(script.contains("if (!snapvm_rb_settled_async_ok) {"))
        assertTrue(script.contains("if (snapvm_geometry_dirty || !s->svga_surface_bound) {"))
        assertTrue(script.contains("if (!snapvm_rb_settled_async_ok || snapvm_geometry_dirty || !s->svga_surface_bound) {"))
    }

    @Test
    fun `option 3 steady-state every-32nd-frame CPU RGB walks gated on explicit diag env in both shadow and screen_base`() {
        val script = File(repoRoot(), "scripts/phase2/build_qemu_vmvga_android.sh").readText()

        assertTrue(script.contains("""getenv(\"SNAPVM_VMVGA_DIAG_SAMPLE\")"""))
        val gatedToken = "(snapvm_diag_sample_env != 0 && (snapvm_diag_d3d9_rb_ok & 31ULL) == 0ULL)"
        val occurrences = script.split(gatedToken).size - 1
        assertEquals(
            "Both shadow and screen_base every-32nd-frame sampling must be gated on snapvm_diag_sample_env != 0",
            2,
            occurrences
        )
    }

    @Test
    fun `option 1 live tuner toggle defaults off, persists, renders in UI, and injects both env vars on launch`() {
        // Default false in VmRuntimeTunerConfig
        assertFalse(VmRuntimeTunerConfig().vmvgaForceSyncReadback)

        val root = repoRoot()
        val storeSrc = File(root, "app/src/main/java/com/ruralerides/snapvm/engine/VmRuntimeTunerStore.kt").readText()
        assertTrue(storeSrc.contains("val vmvgaForceSyncReadback: Boolean = false"))
        assertTrue(storeSrc.contains("vmvga_force_sync_rb"))

        val uiSrc = File(root, "app/src/main/java/com/ruralerides/snapvm/ui/components/LiveDisplayInputTunerSheet.kt").readText()
        assertTrue(uiSrc.contains("Force Sync Readback (Safe Rollback)"))
        assertTrue(uiSrc.contains("live_tuner_vmvga_force_sync_rb_switch"))

        // QemuProcessManager env injection when false vs true
        val tempRoot = Files.createTempDirectory("snapvm_force_sync_rb").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val sessionDir = File(filesDir, "vms/vm_15").apply { mkdirs() }
            val nativeLibDir = File(tempRoot, "lib64").apply { mkdirs() }

            val defaultAttempt = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeLibDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                forceSyncReadback = false
            )
            assertNull(defaultAttempt.cleanEnv["SNAPVM_VMVGA_FORCE_SYNC_RB"])
            assertNull(defaultAttempt.cleanEnv["SNAPVM_FORCE_SYNC_READBACK"])

            val rollbackAttempt = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeLibDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                forceSyncReadback = true
            )
            assertEquals("1", rollbackAttempt.cleanEnv["SNAPVM_VMVGA_FORCE_SYNC_RB"])
            assertEquals("1", rollbackAttempt.cleanEnv["SNAPVM_FORCE_SYNC_READBACK"])
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `standing constraints remain untouched`() {
        val root = repoRoot()
        val gradle = File(root, "app/build.gradle.kts").readText()
        assertTrue(gradle.contains("targetSdk = 28"))

        val buildScript = File(root, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue(buildScript.contains("vmvga_rev_2026_12_30_b"))

        val qge = File(root, "scripts/phase2/snapvm_qge.c").readText()
        assertTrue(qge.contains("qge_rev_2026_12_30_b"))
    }
}
