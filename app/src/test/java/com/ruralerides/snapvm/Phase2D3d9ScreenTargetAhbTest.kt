package com.ruralerides.snapvm

import android.content.SharedPreferences
import com.ruralerides.snapvm.engine.LiveDisplayPathMode
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.VmRuntimeTunerConfig
import com.ruralerides.snapvm.engine.VmRuntimeTunerStore
import com.ruralerides.snapvm.engine.VmvgaVulkanIcdMode
import com.ruralerides.snapvm.ui.components.NativeDisplaySurfaceView
import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression & contract tests for the surgical vgpu=9 D3D9 Screen-Target -> AImageReader -> 3D-AHB
 * pass:
 *  - Opt-in Live Tuner toggle (default false) + SharedPreferences persistence + auto-suppression
 *  - QemuProcessManager env wiring & defense-in-depth suppression
 *  - NativeDisplaySurfaceView renderScale < 1.0f AHB viewport + pan normalization
 *  - SnapQGE BQL-safe MediaNDK disconnect + cursor IPC parity with snap_display_host.cpp
 *  - Phase 2 DXVK/QEMU script contracts + standing constraints preserved untouched
 */
class Phase2D3d9ScreenTargetAhbTest {

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private val removals = linkedSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply {
                if (key != null) { pending[key] = value; removals.remove(key) }
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) { pending[key] = values?.toMutableSet(); removals.remove(key) }
            }
            override fun putInt(key: String?, value: Int) = apply {
                if (key != null) { pending[key] = value; removals.remove(key) }
            }
            override fun putLong(key: String?, value: Long) = apply {
                if (key != null) { pending[key] = value; removals.remove(key) }
            }
            override fun putFloat(key: String?, value: Float) = apply {
                if (key != null) { pending[key] = value; removals.remove(key) }
            }
            override fun putBoolean(key: String?, value: Boolean) = apply {
                if (key != null) { pending[key] = value; removals.remove(key) }
            }
            override fun remove(key: String?) = apply {
                if (key != null) { removals.add(key); pending.remove(key) }
            }
            override fun clear() = apply { clearAll = true; pending.clear(); removals.clear() }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                data.putAll(pending)
            }
        }
    }

    @Test
    fun testD3d9AhbToggleDefaultsFalsePersistsAndAutoSuppressesCorrectly() {
        val prefs = InMemorySharedPreferences()
        val defaults = VmRuntimeTunerStore.loadFromPrefs(prefs, vmId = 15)
        assertFalse("D3D9 Screen-Target 3D-AHB must default to false", defaults.vmvgaD3d9AhbPresent)
        assertFalse(defaults.isEffectiveD3d9AhbPresentEnabled(supportsAhbDirect = true))

        // Persist opt-in true and reload
        val saved = VmRuntimeTunerStore.saveToPrefs(
            prefs,
            vmId = 15,
            defaults.copy(vmvgaD3d9AhbPresent = true)
        )
        assertTrue(saved.vmvgaD3d9AhbPresent)
        val reloaded = VmRuntimeTunerStore.loadFromPrefs(prefs, vmId = 15)
        assertTrue("Opt-in toggle must round-trip via SharedPreferences", reloaded.vmvgaD3d9AhbPresent)
        assertTrue(reloaded.isEffectiveD3d9AhbPresentEnabled(supportsAhbDirect = true))

        // Auto-suppression rules
        assertFalse(
            "Must auto-suppress on 2D-memfd Safe",
            reloaded.copy(displayPathMode = LiveDisplayPathMode.MEMFD_2D_SAFE)
                .isEffectiveD3d9AhbPresentEnabled(supportsAhbDirect = true)
        )
        assertFalse(
            "Must auto-suppress on VNC Fallback",
            reloaded.copy(displayPathMode = LiveDisplayPathMode.VNC_FALLBACK)
                .isEffectiveD3d9AhbPresentEnabled(supportsAhbDirect = true)
        )
        assertFalse(
            "Must auto-suppress when Force Sync Readback is enabled",
            reloaded.copy(vmvgaForceSyncReadback = true)
                .isEffectiveD3d9AhbPresentEnabled(supportsAhbDirect = true)
        )
        assertFalse(
            "Must auto-suppress when device lacks AHB direct support",
            reloaded.isEffectiveD3d9AhbPresentEnabled(supportsAhbDirect = false)
        )
        assertFalse(
            "Must auto-suppress on Auto-Heal VNC quirk",
            reloaded.copy(autoHealVncFallback = true)
                .isEffectiveD3d9AhbPresentEnabled(supportsAhbDirect = true)
        )
        assertFalse(
            "Must auto-suppress on System Vulkan when Auto-Heal AHB quirk is active",
            reloaded.copy(
                autoHealAhbFallback = true,
                vmvgaVulkanIcdMode = VmvgaVulkanIcdMode.SYSTEM_DEFAULT
            ).isEffectiveD3d9AhbPresentEnabled(supportsAhbDirect = true)
        )
        assertTrue(
            "Turnip Custom A/B mode bypasses stale System-Vulkan AHB quirk for 3D-AHB testing",
            reloaded.copy(
                autoHealAhbFallback = true,
                vmvgaVulkanIcdMode = VmvgaVulkanIcdMode.TURNIP_CUSTOM
            ).isEffectiveD3d9AhbPresentEnabled(supportsAhbDirect = true)
        )
    }

    @Test
    fun testBuildVmvgaAttemptEnvironmentHonorsAndSuppressesD3d9AhbPresent() {
        val tmpRoot = File(System.getProperty("java.io.tmpdir"), "snapvm_d3d9_ahb_test").apply {
            mkdirs()
        }
        val cacheDir = File(tmpRoot, "cache").apply { mkdirs() }
        val sessionDir = File(tmpRoot, "session").apply { mkdirs() }
        val filesDir = File(tmpRoot, "files").apply { mkdirs() }
        val qgeEnv = mapOf(
            "SNAPVM_QGE_SOCK" to File(sessionDir, "qge.sock").absolutePath,
            "SNAPVM_QGE_AHB" to "1"
        )

        // Default off: env var must not leak even if caller passed it in extraEnv, and WSI must be HEADLESS
        val offCfg = QemuProcessManager.buildVmvgaAttemptEnvironment(
            nativeLibraryDir = tmpRoot.absolutePath,
            cacheDir = cacheDir,
            vmSessionDir = sessionDir,
            filesDir = filesDir,
            extraEnv = qgeEnv + ("SNAPVM_VMVGA_D3D9_AHB_PRESENT" to "1") + ("DXVK_WSI_DRIVER" to "SDL2"),
            enableD3d9AhbPresent = false
        )
        assertNull(offCfg.cleanEnv["SNAPVM_VMVGA_D3D9_AHB_PRESENT"])
        assertEquals("HEADLESS", offCfg.cleanEnv["DXVK_WSI_DRIVER"])

        // Enabled + QGE socket + QGE AHB=1 + sync readback off -> emits =1 and DXVK_WSI_DRIVER=SDL2
        val onCfg = QemuProcessManager.buildVmvgaAttemptEnvironment(
            nativeLibraryDir = tmpRoot.absolutePath,
            cacheDir = cacheDir,
            vmSessionDir = sessionDir,
            filesDir = filesDir,
            extraEnv = qgeEnv,
            forceSyncReadback = false,
            enableD3d9AhbPresent = true
        )
        assertEquals("1", onCfg.cleanEnv["SNAPVM_VMVGA_D3D9_AHB_PRESENT"])
        assertEquals("SDL2", onCfg.cleanEnv["DXVK_WSI_DRIVER"])

        // Suppressed when Force Sync Readback is on
        val syncSuppressed = QemuProcessManager.buildVmvgaAttemptEnvironment(
            nativeLibraryDir = tmpRoot.absolutePath,
            cacheDir = cacheDir,
            vmSessionDir = sessionDir,
            filesDir = filesDir,
            extraEnv = qgeEnv,
            forceSyncReadback = true,
            enableD3d9AhbPresent = true
        )
        assertNull(syncSuppressed.cleanEnv["SNAPVM_VMVGA_D3D9_AHB_PRESENT"])
        assertEquals("HEADLESS", syncSuppressed.cleanEnv["DXVK_WSI_DRIVER"])
        assertEquals("1", syncSuppressed.cleanEnv["SNAPVM_FORCE_SYNC_READBACK"])

        // Suppressed when SNAPVM_QGE_AHB=0 (2D-memfd Safe)
        val memfdSuppressed = QemuProcessManager.buildVmvgaAttemptEnvironment(
            nativeLibraryDir = tmpRoot.absolutePath,
            cacheDir = cacheDir,
            vmSessionDir = sessionDir,
            filesDir = filesDir,
            extraEnv = qgeEnv + ("SNAPVM_QGE_AHB" to "0"),
            enableD3d9AhbPresent = true
        )
        assertNull(memfdSuppressed.cleanEnv["SNAPVM_VMVGA_D3D9_AHB_PRESENT"])
        assertEquals("HEADLESS", memfdSuppressed.cleanEnv["DXVK_WSI_DRIVER"])

        // Suppressed when SNAPVM_QGE_SOCK is missing (VNC Fallback)
        val vncSuppressed = QemuProcessManager.buildVmvgaAttemptEnvironment(
            nativeLibraryDir = tmpRoot.absolutePath,
            cacheDir = cacheDir,
            vmSessionDir = sessionDir,
            filesDir = filesDir,
            extraEnv = mapOf("SNAPVM_QGE_AHB" to "1"),
            enableD3d9AhbPresent = true
        )
        assertNull(vncSuppressed.cleanEnv["SNAPVM_VMVGA_D3D9_AHB_PRESENT"])
        assertEquals("HEADLESS", vncSuppressed.cleanEnv["DXVK_WSI_DRIVER"])
    }

    @Test
    fun testNativeDisplaySurfaceViewNormalizesAhbViewportForRenderScale() {
        // 16:9 guest (1280x720) in a 2400x1080 landscape SurfaceView at renderScale=1.0
        val fullScale = NativeDisplaySurfaceView.computeNormalizedAhbViewportRect(
            layoutWidth = 2400,
            layoutHeight = 1080,
            surfaceWidth = 2400,
            surfaceHeight = 1080,
            fbWidth = 1280,
            fbHeight = 720,
            scalingMode = ResolutionScalingMode.FIT_ASPECT
        )
        assertEquals(240, fullScale.left)
        assertEquals(0, fullScale.top)
        assertEquals(2160, fullScale.right)
        assertEquals(1080, fullScale.bottom)

        // renderScale=0.75 shrinks surface buffer to 1800x810 while layout stays 2400x1080.
        // Viewport must stay inside 1800x810 surface-buffer coordinates (never overflow to 2160x1080).
        val scaled75 = NativeDisplaySurfaceView.computeNormalizedAhbViewportRect(
            layoutWidth = 2400,
            layoutHeight = 1080,
            surfaceWidth = 1800,
            surfaceHeight = 810,
            fbWidth = 1280,
            fbHeight = 720,
            scalingMode = ResolutionScalingMode.FIT_ASPECT
        )
        assertEquals(180, scaled75.left)
        assertEquals(0, scaled75.top)
        assertEquals(1620, scaled75.right)
        assertEquals(810, scaled75.bottom)

        // Zoom + pan offsets are in layout pixels and must scale by surfaceWidth/layoutWidth (0.75x)
        val zoomedPannedFull = NativeDisplaySurfaceView.computeNormalizedAhbViewportRect(
            layoutWidth = 2400,
            layoutHeight = 1080,
            surfaceWidth = 2400,
            surfaceHeight = 1080,
            fbWidth = 1280,
            fbHeight = 720,
            scalingMode = ResolutionScalingMode.FIT_ASPECT,
            zoomScale = 2.0f,
            panOffsetX = 120f,
            panOffsetY = -80f
        )
        val zoomedPanned75 = NativeDisplaySurfaceView.computeNormalizedAhbViewportRect(
            layoutWidth = 2400,
            layoutHeight = 1080,
            surfaceWidth = 1800,
            surfaceHeight = 810,
            fbWidth = 1280,
            fbHeight = 720,
            scalingMode = ResolutionScalingMode.FIT_ASPECT,
            zoomScale = 2.0f,
            panOffsetX = 120f,
            panOffsetY = -80f
        )
        assertEquals((zoomedPannedFull.left * 0.75f).toInt(), zoomedPanned75.left)
        assertEquals((zoomedPannedFull.top * 0.75f).toInt(), zoomedPanned75.top)
        assertEquals((zoomedPannedFull.right * 0.75f).toInt(), zoomedPanned75.right)
        assertEquals((zoomedPannedFull.bottom * 0.75f).toInt(), zoomedPanned75.bottom)
    }

    @Test
    fun testQgeBqlSafetyAndCursorOverlayProtocolParity() {
        val qgeC = File("../scripts/phase2/snapvm_qge.c").readText()
        val displayCpp = File("src/main/cpp/snap_display_host.cpp").readText()

        // Standing revision locked untouched
        assertTrue(qgeC.contains("qge_rev_2026_12_30_b"))

        // Protocol constants match on both sides
        assertTrue(Regex("""#define\s+SNAPQGE_MSG_CURSOR_SHAPE\s+4u""").containsMatchIn(qgeC))
        assertTrue(Regex("""#define\s+SNAPQGE_MSG_CURSOR_POS\s+5u""").containsMatchIn(qgeC))
        assertTrue(Regex("""#define\s+SNAPQGE_MAX_CURSOR_DIM\s+128\b""").containsMatchIn(qgeC))
        for (token in listOf(
            "SNAPQGE_MSG_CURSOR_SHAPE = 4u",
            "SNAPQGE_MSG_CURSOR_POS = 5u",
            "SNAPQGE_MAX_CURSOR_DIM = 128"
        )) {
            assertTrue("snap_display_host.cpp missing $token", displayCpp.contains(token))
        }

        // BQL fix: MediaNDK AHB submit path must never invoke qemu_set_fd_handler or reconnect
        assertTrue(qgeC.contains("snapqge_disconnect_deferred_locked"))
        assertTrue(qgeC.contains("snapqge_flush_deferred_disconnect_locked"))
        assertTrue(qgeC.contains("snapqge_send_all_ex_locked"))
        val submitBlockStart = qgeC.indexOf("void snapqge_submit_ahb_fence(void *ahb_ptr, uint32_t width, uint32_t height, int acquire_fence_fd)\n{")
        val submitBlockEnd = qgeC.indexOf("void snapqge_submit_ahb(void *ahb_ptr", submitBlockStart)
        assertTrue(submitBlockStart > 0 && submitBlockEnd > submitBlockStart)
        val submitFnCode = qgeC.substring(submitBlockStart, submitBlockEnd)
            .replace(Regex("""/\*[\s\S]*?\*/"""), "")
            .replace(Regex("""//[^\n]*"""), "")
        assertFalse(
            "snapqge_submit_ahb_fence (MediaNDK thread) must NOT call snapqge_try_connect_locked",
            submitFnCode.contains("snapqge_try_connect_locked")
        )
        assertFalse(
            "snapqge_submit_ahb_fence (MediaNDK thread) must NOT call qemu_set_fd_handler",
            submitFnCode.contains("qemu_set_fd_handler")
        )
        assertTrue(submitFnCode.contains("snapqge_disconnect_deferred_locked"))

        // DisplayChangeListener mouse_set + cursor_define wired
        assertTrue(Regex("""\.dpy_mouse_set\s*=\s*snapqge_dpy_mouse_set""").containsMatchIn(qgeC))
        assertTrue(Regex("""\.dpy_cursor_define\s*=\s*snapqge_dpy_cursor_define""").containsMatchIn(qgeC))
        assertTrue(qgeC.contains("snapqge_send_cursor_shape_locked"))
        assertTrue(qgeC.contains("snapqge_send_cursor_pos_locked"))

        // Host child ASurfaceControl cursor overlay above 3D_SC_AHB
        assertTrue(displayCpp.contains("ASurfaceTransaction_setBufferTransparency"))
        assertTrue(displayCpp.contains("\"SnapQGE-Cursor\""))
        assertTrue(displayCpp.contains("updateAhbCursorOverlayLocked"))
        assertTrue(displayCpp.contains("releaseCursorSurfaceControlLocked"))
        assertTrue(displayCpp.contains("applySurfaceControlGeometryLocked(tx, cursorSurfaceControl"))
        assertTrue(displayCpp.contains("pkt.type == SNAPQGE_MSG_CURSOR_SHAPE"))
        assertTrue(displayCpp.contains("pkt.type == SNAPQGE_MSG_CURSOR_POS"))
    }

    @Test
    fun testPhase2ScriptsD3d9ScreenTargetAhbContractsAndStandingLocks() {
        val dxvkScript = File("../scripts/phase2/build_dxvk_native_android.sh").readText()
        val vmvgaScript = File("../scripts/phase2/build_qemu_vmvga_android.sh").readText()
        val appGradle = File("build.gradle.kts").readText()
        val buildWorkflow = File("../.github/workflows/build.yml").readText()
        val liveTunerSheet = File("src/main/java/com/ruralerides/snapvm/ui/components/LiveDisplayInputTunerSheet.kt").readText()

        // 1. DXVK: khrSwapchain Optional (never Disabled, never Required on Android),
        //    Sdl2WsiDriver compiled alongside SnapHeadlessWSI, WSI diagnostics & no blocked surface extensions
        assertTrue(dxvkScript.contains("khrSwapchain=Optional, khrSurface=Optional on Android"))
        assertFalse(dxvkScript.contains("DxvkExtMode::Disabled"))
        for (marker in listOf(
            "[SNAPVM-VMVGA-WSI] init hint=",
            "chosenName = b->name.c_str();",
            "[SNAPVM-VMVGA-WSI] getInstanceExtensions driver=",
            "[SNAPVM-VMVGA-WSI] Sdl2WsiDriver host dlopen:",
            "[SNAPVM-VMVGA-WSI] createSdl2WsiDriver failed:",
            "if [[ \"\${opt}\" == \"native_sdl2\" ]]; then",
            "assert b\"Sdl2WsiDriver\" in data"
        )) {
            assertTrue("build_dxvk_native_android.sh missing $marker", dxvkScript.contains(marker))
        }
        assertFalse(
            "Vulkan filter must never block VK_KHR_surface",
            dxvkScript.contains("\"VK_KHR_surface\") == 0) return true")
        )
        assertFalse(
            "Vulkan filter must never block VK_KHR_android_surface",
            dxvkScript.contains("\"VK_KHR_android_surface\") == 0) return true")
        )

        // 2. QEMU VMVGA: runtime SDL2 vs HEADLESS WSI selection, CreateAdditionalSwapChain + StretchRect + Present,
        //    swapchain-before-AImageReader teardown on resize & reset, 3-failure latch, zero-AHB-delivery watchdog,
        //    exported SDL_Vulkan_* visibility, maxImages >= 4 + media_status log
        for (marker in listOf(
            "#define VMSVGA3D_DXVK_WSI_VALUE \"HEADLESS\"",
            "snapvm_dxvk_wsi_driver_value(void)",
            "if \"snapvm_dxvk_wsi_driver_value(void)\" not in patched:",
            "g_setenv(VMSVGA3D_DXVK_WSI_ENV, target_wsi, true)",
            "if _wsi_subs <= 0:",
            "SNAPVM_VMVGA_D3D9_AHB_PRESENT",
            "bool vmsvga3d_dxvk_present_surface_ahb(VMSVGA3DDxvk *dxvk, VMSVGA3DDxvkSurface *surface, uint32_t width, uint32_t height)",
            "bool vmsvga3d_dxvk_ahb_check_delivery(VMSVGA3DDxvk *dxvk, uint64_t total_presents)",
            "pp.hDeviceWindow = vmsvga3d_dxvk_wsi_window(dxvk->wsi);",
            "vmsvga3d_dxvk_present_surface_ahb(s->dxvk, surface->dxvk_surface, s->screen_width, s->screen_height)",
            "vmsvga3d_dxvk_ahb_check_delivery(s->dxvk, snapvm_diag_presents + 1ULL)",
            "SNAPVM_D3D9_AHB_ZERO_DELIVERY_MAX_PRESENTS      = 16u",
            "#define SNAPVM_D3D9_AHB_ZERO_DELIVERY_MAX_NS 1000000000ULL",
            "reason=zero_ahb_delivered_after_presents",
            "snapvm_ahb_sc.disabled = true;",
            "snapqge_force_2d_memfd(\"zero_ahb_delivered_after_presents\")",
            "snapvm_dxvk_ahb_swapchain_release_locked",
            "d3d9_ahb_present_failed_3x",
            "snapqge_force_2d_memfd(\"d3d9_ahb_present_failed_3x\")",
            "SNAPVM_WSI_EXPORT int SDL_Vulkan_GetInstanceExtensions(",
            "[SNAPVM-VMVGA-WSI] SDL_Vulkan_GetInstanceExtensions -> [%s, %s]",
            "-Wl,--export-dynamic",
            "AImageReader_newWithUsage",
            "media_status=%d",
            "SNAPVM_AHARDWAREBUFFER_USAGE_ZERO_COPY"
        )) {
            assertTrue("build_qemu_vmvga_android.sh missing $marker", vmvgaScript.contains(marker))
        }
        assertFalse(
            "Must not regress to broken snapvm_dxvk_wsi_driver_value() substring check",
            vmvgaScript.contains("\"snapvm_dxvk_wsi_driver_value()\" in patched")
        )
        assertFalse(
            "vmsvga3d_dxvk_present_surface_ahb must NEVER use undeclared VMSVGA3DSurface * inside vmware_vga_dxvk.{c,h}",
            vmvgaScript.contains("vmsvga3d_dxvk_present_surface_ahb(VMSVGA3DDxvk *dxvk, VMSVGA3DSurface *surface")
        )
        assertFalse(
            "snapvm_vmvga_wsi_get_last_errors is defined non-weak in vmware_vga_dxvk_wsi.c (same unity TU) and must never be re-declared weak",
            vmvgaScript.contains("extern void snapvm_vmvga_wsi_get_last_errors(int32_t *vk_res_out, int32_t *media_rc_out) __attribute__((weak));")
        )
        assertFalse(
            "snapvm_vmvga_wsi_get_diag is defined non-weak in vmware_vga_dxvk_wsi.c (same unity TU) and must never be re-declared weak",
            vmvgaScript.contains("extern void snapvm_vmvga_wsi_get_diag(uint64_t *acquire_ok, uint64_t *acquire_err, uint64_t *ahb_sent) __attribute__((weak));")
        )
        assertTrue(
            "re.subn must use lambda _: _wsi_fn_new so \\n is not turned into a literal newline",
            vmvgaScript.contains("_wsi_fn_pat.subn(lambda _: _wsi_fn_new, patched, count=1)")
        )
        assertFalse(
            "vmware_vga_3d.c call site must pass surface->dxvk_surface, not state->surfaces[sid]",
            vmvgaScript.contains("vmsvga3d_dxvk_present_surface_ahb(s->dxvk, state->surfaces[sid]")
        )

        // 3. Live Tuner UI toggle testTag present
        assertTrue(liveTunerSheet.contains("live_tuner_vmvga_d3d9_ahb_present_switch"))
        assertTrue(liveTunerSheet.contains("D3D9 Screen-Target 3D-AHB (Experimental)"))

        // 4. Standing constraints STILL locked untouched
        assertTrue("targetSdk = 28 must remain untouched", appGradle.contains("targetSdk = 28"))
        assertTrue("rev=vmvga_rev_2026_12_30_b must remain untouched", vmvgaScript.contains("vmvga_rev_2026_12_30_b"))
        assertTrue("slirp4.9.1-resolv1 cache key must remain untouched", buildWorkflow.contains("slirp4.9.1-resolv1"))
    }
}
