package com.ruralerides.snapvm

import android.content.SharedPreferences
import com.ruralerides.snapvm.engine.LiveDisplayPathMode
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.VmRuntimeTunerConfig
import com.ruralerides.snapvm.engine.VmRuntimeTunerStore
import com.ruralerides.snapvm.engine.VmvgaVulkanIcdMode
import com.ruralerides.snapvm.engine.Win7VmvgaDiagParser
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
        val submitBlockStart = qgeC.indexOf("bool snapqge_submit_ahb_fence_ex(void *ahb_ptr, uint32_t width, uint32_t height, int acquire_fence_fd)\n{")
        val submitBlockEnd = qgeC.indexOf("void snapqge_submit_ahb_fence(void *ahb_ptr", submitBlockStart)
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

    @Test
    fun testAhbSocketResolutionHonestAccountingAndWelcomeWatchdogFix() {
        val qgeC = File("../scripts/phase2/snapvm_qge.c").readText()
        val displayCpp = File("src/main/cpp/snap_display_host.cpp").readText()
        val vmvgaScript = File("../scripts/phase2/build_qemu_vmvga_android.sh").readText()

        // 1. Explicit RTLD_DEFAULT -> libnativewindow.so -> /system/lib64/libnativewindow.so -> libandroid.so
        //    probe order (avoids Android 17 libandroid.so -> libdng_sdk.so -> bundled libjxl.so collision)
        //    plus dlerror() logging and immediate AHB-disable latch on permanent lookup failure
        val probeStart = qgeC.indexOf("static void snapqge_probe_libandroid_ahb_locked(void)")
        val probeEnd = qgeC.indexOf("bool snapqge_is_ahb_enabled(void)", probeStart)
        assertTrue("Missing snapqge_probe_libandroid_ahb_locked", probeStart > 0 && probeEnd > probeStart)
        val probeBody = qgeC.substring(probeStart, probeEnd)
        val rtldDefaultIdx = probeBody.indexOf("dlsym(RTLD_DEFAULT, \"AHardwareBuffer_sendHandleToUnixSocket\")")
        val nativeWinIdx = probeBody.indexOf("\"libnativewindow.so\"")
        val sysNativeWinIdx = probeBody.indexOf("\"/system/lib64/libnativewindow.so\"")
        val libAndroidIdx = probeBody.indexOf("\"libandroid.so\"")
        val sysLibAndroidIdx = probeBody.indexOf("\"/system/lib64/libandroid.so\"")
        assertTrue("Must probe RTLD_DEFAULT first", rtldDefaultIdx > 0)
        assertTrue("Must probe libnativewindow.so after RTLD_DEFAULT", nativeWinIdx > rtldDefaultIdx)
        assertTrue("Must probe /system/lib64/libnativewindow.so after libnativewindow.so", sysNativeWinIdx > nativeWinIdx)
        assertTrue("Must fall back to libandroid.so only after libnativewindow.so", libAndroidIdx > sysNativeWinIdx)
        assertTrue("Must fall back to /system/lib64/libandroid.so after libandroid.so", sysLibAndroidIdx > libAndroidIdx)
        assertTrue(probeBody.contains("[SNAPVM-QGE] resolved AHardwareBuffer_sendHandleToUnixSocket via %s"))
        assertTrue(probeBody.contains("[SNAPVM-QGE] resolved AHardwareBuffer_sendHandleToUnixSocket via RTLD_DEFAULT"))
        assertTrue(
            "Permanent symbol lookup failure must latch g_qge_ahb_enabled = false immediately inside probe",
            probeBody.contains("g_qge_ahb_enabled = false;")
        )
        assertTrue(qgeC.contains("\"libandroid.so\", \"/system/lib64/libandroid.so\""))
        assertTrue(qgeC.contains("dlopen(lib_paths[i], RTLD_NOW | RTLD_LOCAL)"))
        assertTrue(qgeC.contains("dlsym(g_libandroid_handle, \"AHardwareBuffer_sendHandleToUnixSocket\")"))
        assertTrue(qgeC.contains("dlopen(%s) for AHardwareBuffer_sendHandleToUnixSocket failed: %s"))
        assertTrue(qgeC.contains("dlsym(AHardwareBuffer_sendHandleToUnixSocket) from %s failed: %s"))
        val submitStart = qgeC.indexOf("if (g_ahb_send_fn == NULL) {", probeEnd)
        val submitUnavailEnd = qgeC.indexOf("return false;", submitStart)
        assertTrue(submitStart > 0 && submitUnavailEnd > submitStart)
        assertTrue(
            "snapqge_submit_ahb_fence_ex must latch g_qge_ahb_enabled = false when symbol unavailable",
            qgeC.substring(submitStart, submitUnavailEnd).contains("g_qge_ahb_enabled = false;")
        )
        assertFalse(
            "snapvm_qge.c must never disable AHardwareBuffer_sendHandleToUnixSocket behind __ANDROID_API__",
            qgeC.contains("__ANDROID_API__")
        )
        assertTrue(displayCpp.contains("{\"libandroid.so\", \"/system/lib64/libandroid.so\"}"))
        assertTrue(displayCpp.contains("dlsym(AHardwareBuffer_recvHandleFromUnixSocket) from %s failed: %s"))
        assertTrue(displayCpp.contains("AHardwareBuffer_recvHandleFromUnixSocket unavailable (dlsym returned NULL)"))
        assertTrue(displayCpp.contains("cursor ASurfaceControl_createFromWindow(SnapQGE-Cursor) failed"))
        assertTrue(displayCpp.contains("3D_SC_AHB ASurfaceTransaction_create failed"))

        // 2. Honest ahbSent accounting: only increment when snapqge_submit_ahb_fence_ex returns true
        assertTrue(qgeC.contains("bool snapqge_submit_ahb_fence_ex("))
        assertTrue(qgeC.contains("bool snapqge_is_ahb_enabled(void)"))
        assertTrue(vmvgaScript.contains("extern bool snapqge_submit_ahb_fence_ex("))
        assertTrue(vmvgaScript.contains("extern bool snapqge_is_ahb_enabled(void)"))
        assertTrue(vmvgaScript.contains("if (ahb_sent_ok) {"))
        val wsiStart = vmvgaScript.indexOf("if (&snapqge_submit_ahb_fence_ex != NULL) {")
        val wsiEnd = vmvgaScript.indexOf("} else if (!vmsvga3d_dxvk_ahb_drain_err_logged)", wsiStart)
        assertTrue(wsiStart > 0 && wsiEnd > wsiStart)
        val wsiDispatchBlock = vmvgaScript.substring(wsiStart, wsiEnd)
        assertEquals(
            "snapvm_wsi_ahb_sent must only be incremented once inside the ahb_sent_ok branch",
            1,
            Regex("""__atomic_fetch_add\(&snapvm_wsi_ahb_sent,\s*1""").findAll(wsiDispatchBlock).count()
        )

        // 3. No premature AUTO_AHB_TO_MEMFD -> MEMFD_2D_SAFE demotion during 2D Welcome
        assertTrue(vmvgaScript.contains("snapvm_diag_ahb_arm_ns"))
        assertTrue(vmvgaScript.contains("has_2d_welcome_pixels"))
        assertTrue(vmvgaScript.contains("ahb_delivery_timed_out"))
        assertTrue(vmvgaScript.contains("!has_2d_welcome_pixels"))
        assertTrue(vmvgaScript.contains("(qge_black && !has_live_pixels)"))

        val benignWelcomeLine =
            "[SNAPVM-VMVGA-WATCHDOG] fallback=cpu_readback reason=zero_presents_and_zero_ahb delayMs=8000 dxvkD3d11Ready=1 dxCapable=1 d3d11Hr=0x00000000 d3d11Fl=0xb000 lastVkResult=0 lastWsiRc=0 screenDef=1 presents=0 ahbSent=0"
        assertFalse(
            "Benign 2D Welcome zero_presents_and_zero_ahb must NOT demote AUTO_AHB_TO_MEMFD",
            QemuProcessManager.shouldDemoteLiveDisplayPathOnWatchdog(
                benignWelcomeLine,
                LiveDisplayPathMode.AUTO_AHB_TO_MEMFD
            )
        )
        val realAhbFailureLine =
            "[SNAPVM-QGE] AHB fallback -> 2D-memfd (reason=ahb_recv_handle_failed)"
        assertTrue(
            "Real AHB receiver failure MUST demote AUTO_AHB_TO_MEMFD",
            QemuProcessManager.shouldDemoteLiveDisplayPathOnWatchdog(
                realAhbFailureLine,
                LiveDisplayPathMode.AUTO_AHB_TO_MEMFD
            )
        )
        assertTrue(
            "AUTO_AHB_TO_MEMFD session must restore when real 3D-AHB frames begin arriving",
            QemuProcessManager.shouldRestoreAutoAhbOnLiveFrame(
                line = "[SNAPVM-QGE] Active frame path -> 3D-AHB-ZeroCopy (1280x720)",
                launchDisplayPath = LiveDisplayPathMode.AUTO_AHB_TO_MEMFD,
                currentMode = LiveDisplayPathMode.MEMFD_2D_SAFE
            )
        )
        assertFalse(
            "User-selected MEMFD_2D_SAFE session must NOT auto-switch to AUTO_AHB_TO_MEMFD",
            QemuProcessManager.shouldRestoreAutoAhbOnLiveFrame(
                line = "[SNAPVM-QGE] Active frame path -> 3D-AHB-ZeroCopy (1280x720)",
                launchDisplayPath = LiveDisplayPathMode.MEMFD_2D_SAFE,
                currentMode = LiveDisplayPathMode.MEMFD_2D_SAFE
            )
        )
    }

    @Test
    fun testD3d9AhbHookRunsBeforeAsyncReadbackAndEmitsPostD3d9Diag() {
        val vmvgaScript = File("../scripts/phase2/build_qemu_vmvga_android.sh").readText()

        // 1. vmsvga3d_dxvk_ahb_present_allowed helper exists at file scope and must NOT gate on
        //    snapvm_force_cpu_readback or !s->screen_direct_active
        val helperStart = vmvgaScript.indexOf("static bool vmsvga3d_dxvk_ahb_present_allowed(")
        val helperEnd = vmvgaScript.indexOf("static bool vmsvga3d_screen_target_flush_live_mode(", helperStart)
        assertTrue("Missing vmsvga3d_dxvk_ahb_present_allowed helper", helperStart > 0 && helperEnd > helperStart)
        val helperBody = vmvgaScript.substring(helperStart, helperEnd)
        assertFalse(
            "vmsvga3d_dxvk_ahb_present_allowed must NOT block on snapvm_force_cpu_readback",
            helperBody.contains("snapvm_force_cpu_readback")
        )
        assertFalse(
            "vmsvga3d_dxvk_ahb_present_allowed must NOT block on screen_direct_active",
            helperBody.contains("screen_direct_active")
        )

        // 2. D3D9 Screen-Target 3D-AHB fast-path runs strictly BEFORE async readback branch
        val ahbHookIdx = vmvgaScript.indexOf(
            "vmsvga3d_dxvk_present_surface_ahb(s->dxvk, surface->dxvk_surface, s->screen_width, s->screen_height)"
        )
        val asyncAnchorIdx = vmvgaScript.indexOf("if (allow_async && async_candidate &&", ahbHookIdx)
        val syncAnchorIdx = vmvgaScript.indexOf("if (d3d9_resident) {\\n\"\n            \"                batch_readback =")
        assertTrue("Missing AHB fast-path call inside vmsvga3d_screen_target_flush_live_mode", ahbHookIdx > 0)
        assertTrue(
            "AHB fast-path must appear strictly BEFORE async readback branch",
            asyncAnchorIdx > ahbHookIdx
        )
        assertTrue(
            "AHB fast-path call site must not be duplicated inside the sync readback branch",
            Regex("""vmsvga3d_dxvk_present_surface_ahb\(s->dxvk,\s*surface->dxvk_surface""")
                .findAll(vmvgaScript).count() == 1
        )
        assertTrue(
            "AHB fast-path must gate on vmsvga3d_dxvk_ahb_present_allowed",
            vmvgaScript.contains("vmsvga3d_dxvk_ahb_present_allowed(s, snapvm_force_sync_rb_env)")
        )
        assertTrue(
            "AHB fast-path must clear dirty rects and reset write tracking before returning true",
            vmvgaScript.substring(ahbHookIdx, asyncAnchorIdx).contains("state->screen_target_dirty_count = 0;") &&
                vmvgaScript.substring(ahbHookIdx, asyncAnchorIdx).contains("vmsvga3d_screen_target_write_tracking_reset_live(")
        )
        assertFalse(
            "Legacy rb_res_anchor hook must be gone",
            syncAnchorIdx >= 0 && vmvgaScript.substring(0, syncAnchorIdx).contains("rb_res_anchor =")
        )

        // 3. post_d3d9_res emits independently of watchdog trips and includes qgeAhbFrames
        assertTrue(vmvgaScript.contains("bool watchdog_window_due ="))
        assertTrue(vmvgaScript.contains("if (watchdog_window_due || d3d9_res_due) {"))
        assertTrue(vmvgaScript.contains("if (watchdog_window_due) {"))
        assertTrue(
            "diag_phase must prefer post_d3d9_res over initial when d3d9_res_due fires early",
            vmvgaScript.contains("followup_due ? \\\"post_watchdog\\\" : (d3d9_res_due ? \\\"post_d3d9_res\\\"")
        )
        assertTrue(
            "snapvm_diag_d3d9_res_emitted must be set on d3d9_res_due even before initial diag",
            vmvgaScript.contains("} else if (d3d9_res_due) {\\n\"\n            \"                    snapvm_diag_d3d9_res_emitted = true;")
        )
        assertTrue(
            "[SNAPVM-VMVGA-DIAG] must report qgeAhbFrames alongside qgeShmFrames",
            vmvgaScript.contains("qgeShmFrames=%llu qgeAhbFrames=%llu qgeDpyUpdates=%llu")
        )
    }

    @Test
    fun testQgeStaysLatchedOn3dAhbAcrossIdleAndReleasesOnReal2dTransitions() {
        val qgeC = File("../scripts/phase2/snapvm_qge.c").readText()

        // 1. No 500 ms idle timeout reversion anywhere in snapvm_qge.c
        assertFalse(
            "SNAPQGE_AHB_HOLD_WINDOW_NS idle timeout must be removed",
            qgeC.contains("SNAPQGE_AHB_HOLD_WINDOW_NS")
        )

        val refreshStart = qgeC.indexOf("static void snapqge_dpy_refresh(DisplayChangeListener *dcl)")
        val mouseStart = qgeC.indexOf("static void snapqge_dpy_mouse_set(", refreshStart)
        assertTrue(refreshStart > 0 && mouseStart > refreshStart)
        val refreshBody = qgeC.substring(refreshStart, mouseStart)
        assertTrue(refreshBody.contains("if (g_qge_3d_ahb_active) {"))
        assertFalse(
            "snapqge_dpy_refresh must NEVER clear g_qge_3d_ahb_active on idle elapsed time",
            refreshBody.contains("g_qge_3d_ahb_active = false;")
        )
        assertFalse(
            "snapqge_dpy_refresh must NEVER revert on (now - g_qge_last_ahb_ns)",
            refreshBody.contains("now - g_qge_last_ahb_ns")
        )
        assertTrue(
            "snapqge_dpy_refresh must flush dirty cursor shape before the 3D-AHB early return",
            refreshBody.indexOf("snapqge_send_cursor_shape_locked();") <
                refreshBody.indexOf("if (g_qge_3d_ahb_active) {")
        )
        assertTrue(
            "snapqge_dpy_refresh must flush cursor pos before the 3D-AHB early return",
            refreshBody.indexOf("snapqge_send_cursor_pos_locked();") <
                refreshBody.indexOf("if (g_qge_3d_ahb_active) {")
        )

        // 2. Cursor IPC stays unconditional in mouse_set & cursor_define while 3D-AHB is latched
        val cursorDefineStart = qgeC.indexOf("static void snapqge_dpy_cursor_define(", mouseStart)
        val opsStart = qgeC.indexOf("static const DisplayChangeListenerOps g_qge_ops", cursorDefineStart)
        assertTrue(cursorDefineStart > 0 && opsStart > cursorDefineStart)
        val mouseBody = qgeC.substring(mouseStart, cursorDefineStart)
        val cursorDefineBody = qgeC.substring(cursorDefineStart, opsStart)
        assertTrue(
            mouseBody.indexOf("snapqge_send_cursor_pos_locked();") <
                mouseBody.indexOf("if (!g_qge_3d_ahb_active)")
        )
        assertTrue(
            cursorDefineBody.indexOf("snapqge_send_cursor_shape_locked();") <
                cursorDefineBody.indexOf("if (!g_qge_3d_ahb_active)")
        )

        // 3. Real 2D transitions cleanly release g_qge_3d_ahb_active back to 2D-memfd
        val updateStart = qgeC.indexOf("static void snapqge_dpy_update(DisplayChangeListener *dcl")
        val switchStart = qgeC.indexOf("static void snapqge_dpy_switch(DisplayChangeListener *dcl", updateStart)
        val glDisableStart = qgeC.indexOf("static void snapqge_dpy_gl_scanout_disable(", switchStart)
        assertTrue(updateStart > 0 && switchStart > updateStart && glDisableStart > switchStart)
        val updateBody = qgeC.substring(updateStart, switchStart)
        val switchBody = qgeC.substring(switchStart, glDisableStart)
        assertTrue(
            "snapqge_dpy_update with dirty damage must release g_qge_3d_ahb_active",
            updateBody.contains("if (g_qge_3d_ahb_active) {") &&
                updateBody.contains("g_qge_3d_ahb_active = false;")
        )
        assertTrue(
            "snapqge_dpy_switch must release g_qge_3d_ahb_active and push new 2D surface",
            switchBody.contains("g_qge_3d_ahb_active = false;") &&
                switchBody.contains("snapqge_push_surface_locked(ds, 0, 0, w, h);")
        )
        val forceStart = qgeC.indexOf("void snapqge_force_2d_memfd(const char *reason)\n{")
        val modeSwitchStart = qgeC.indexOf("void snapqge_on_mode_switch(void)\n{", forceStart)
        assertTrue(forceStart > 0 && modeSwitchStart > forceStart)
        val forceBody = qgeC.substring(forceStart, modeSwitchStart)
        assertTrue(
            "snapqge_force_2d_memfd must reset AHB cache (clearing g_qge_3d_ahb_active) and switch to path 1",
            forceBody.contains("snapqge_reset_ahb_cache_locked();") &&
                forceBody.contains("g_qge_active_path = 1;")
        )
        assertTrue(
            "snapqge_submit_ahb_fence_ex must release g_qge_3d_ahb_active on send failure",
            qgeC.contains("} else {\n        g_qge_3d_ahb_active = false;\n        g_qge_last_ahb_ns = 0;\n    }")
        )
    }

    @Test
    fun viewerReentryRestoresLastAhbAndCursorAndGuardsOwnership() {
        val displayCpp = File("src/main/cpp/snap_display_host.cpp").readText()
        val surfaceViewKt = File("src/main/java/com/ruralerides/snapvm/ui/components/NativeDisplaySurfaceView.kt").readText()
        val displayScreenKt = File("src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt").readText()
        val viewModelKt = File("src/main/java/com/ruralerides/snapvm/viewmodel/VmManagerViewModel.kt").readText()

        // 1. Native host preserves last viewport + cursor dirty state and immediately restores 3D-AHB on bind
        assertTrue(displayCpp.contains("int qgeSavedRestoreDstL = 0;"))
        assertTrue(displayCpp.contains("cursorPosDirty = cursorVisible && !cursorPixels.empty();"))
        assertTrue(displayCpp.contains("bool restoreLastFrameOnSurfaceAttachLocked()"))
        assertTrue(displayCpp.contains("const bool restored = ctx->restoreLastFrameOnSurfaceAttachLocked();"))
        assertTrue(displayCpp.contains("Restored 3D_SC_AHB frame seq=%d cursor=%d on surface re-entry"))
        assertTrue(displayCpp.contains("nativeQgeReapplyLastFrame"))
        assertTrue(displayCpp.contains("AHardwareBuffer_acquire"))
        assertTrue(displayCpp.contains("} while (pr < 0 && errno == EINTR);"))

        // 2. NativeDisplaySurfaceView re-applies last 3D-AHB / 2D-memfd frame on attach/surfaceCreated/surfaceChanged/ON_RESUME without tearing down unchanged SurfaceControl
        assertTrue(surfaceViewKt.contains("private fun reapplyQgeAhbFrameNow(qge: SnapQgeDisplayClient, forceReapply: Boolean = true): Boolean"))
        assertTrue(surfaceViewKt.contains("private fun bindSurfaceForQgeAhbIfNeeded(qge: SnapQgeDisplayClient, fbW: Int, fbH: Int): Boolean"))
        val surfaceCreatedIdx = surfaceViewKt.indexOf("override fun surfaceCreated(holder: SurfaceHolder)")
        val surfaceChangedIdx = surfaceViewKt.indexOf("override fun surfaceChanged(holder: SurfaceHolder")
        val surfaceDestroyedIdx = surfaceViewKt.indexOf("override fun surfaceDestroyed(holder: SurfaceHolder)")
        assertTrue(surfaceCreatedIdx > 0 && surfaceChangedIdx > surfaceCreatedIdx && surfaceDestroyedIdx > surfaceChangedIdx)
        val createdBody = surfaceViewKt.substring(surfaceCreatedIdx, surfaceChangedIdx)
        val changedBody = surfaceViewKt.substring(surfaceChangedIdx, surfaceDestroyedIdx)
        assertTrue(createdBody.contains("reapplyQgeAhbFrameNow(qge, forceReapply = true)"))
        assertTrue(createdBody.contains("requestQgeShmRender(qge)"))
        assertTrue(changedBody.contains("reapplyQgeAhbFrameNow(qge, forceReapply = true)"))
        assertTrue(changedBody.contains("requestQgeShmRender(qge)"))

        // 3. Socket ownership guards prevent VNC from hijacking active/connecting QGE sessions
        assertTrue(displayScreenKt.contains("} else if (activeQgeClient != null && !qgeFallbackTriggered) {"))
        assertTrue(displayScreenKt.contains("androidx.lifecycle.Lifecycle.Event.ON_RESUME -> targetView.onViewerResumed()"))
        assertTrue(displayScreenKt.contains("targetView.onViewerResumed()"))
        assertTrue(viewModelKt.contains("if (qgeClient.isConnected || (qgeState.active && !qgeState.fallbackTriggered))"))

        // 4. Ballooning defers MODERATE/HIGH background shrinks while live 3D-AHB owns the display, but still shrinks on CRITICAL
        val moderateAhb = QemuProcessManager.evaluateBackgroundBalloonShrink(
            isBackground = true,
            ceilingMb = 4096,
            memAvailableMb = 2200,
            memTotalMb = 12000,
            qgeAhbActive = true
        )
        assertFalse("Must defer non-critical background balloon shrink during live 3D-AHB", moderateAhb.shouldApply)
        assertTrue(moderateAhb.reason.contains("qge_3d_ahb_active_defer"))

        val criticalAhb = QemuProcessManager.evaluateBackgroundBalloonShrink(
            isBackground = true,
            ceilingMb = 4096,
            memAvailableMb = 600,
            memTotalMb = 12000,
            qgeAhbActive = true
        )
        assertTrue("Must still reclaim RAM on CRITICAL pressure to avoid LMKD kill", criticalAhb.shouldApply)
    }

    @Test
    fun viewerResumeHardeningAndOomShieldGuards() {
        val jniKt = File("src/main/java/com/ruralerides/snapvm/core/display/NativeDisplayJniBridge.kt").readText()
        val qgeClientKt = File("src/main/java/com/ruralerides/snapvm/engine/SnapQgeDisplayClient.kt").readText()
        val surfaceViewKt = File("src/main/java/com/ruralerides/snapvm/ui/components/NativeDisplaySurfaceView.kt").readText()
        val processMgrKt = File("src/main/java/com/ruralerides/snapvm/engine/QemuProcessManager.kt").readText()
        val vmViewerKt = File("src/main/java/com/ruralerides/snapvm/ui/screens/SnapQemuVmViewer.kt").readText()

        assertTrue(jniKt.contains("external fun nativeQgeReapplyLastFrame("))
        assertTrue(qgeClientKt.contains("fun reapplyLastFrame(dstLeft: Int, dstTop: Int, dstRight: Int, dstBottom: Int): Int"))
        assertTrue(qgeClientKt.contains("private var stoppedByCaller: Boolean = false"))
        assertTrue(qgeClientKt.contains("if (stoppedByCaller) return"))

        assertTrue(surfaceViewKt.contains("fun onViewerResumed()"))
        assertTrue(surfaceViewKt.contains("override fun onWindowVisibilityChanged(visibility: Int)"))

        // Background->foreground QGE restoration must happen even when virtioBalloonEnabled=false or VM was paused
        val bgStart = processMgrKt.indexOf("fun onAppBackgroundStateChanged(isBackground: Boolean, vm: VirtualMachineEntity?)")
        val balloonGuard = processMgrKt.indexOf("if (!targetVm.virtioBalloonEnabled || _processState.value != QemuProcessState.RUNNING) return", bgStart)
        val fgRestore = processMgrKt.indexOf("if (_activeQgeDisplayClient.value == null)", bgStart)
        assertTrue("Foreground QGE restore must run before balloon/RUNNING early return", fgRestore in (bgStart + 1) until balloonGuard)

        // Periodic OOM-shield reclaim must also defer HIGH pressure during active 3D-AHB while still reclaiming CRITICAL
        assertFalse(
            QemuProcessManager.shouldApplyOomShieldBalloonReclaim(
                memAvailableMb = 1000,
                memTotalMb = 12000,
                qgeAhbActive = true
            )
        )
        assertTrue(
            QemuProcessManager.shouldApplyOomShieldBalloonReclaim(
                memAvailableMb = 300,
                memTotalMb = 12000,
                qgeAhbActive = true
            )
        )
        assertTrue(
            QemuProcessManager.shouldApplyOomShieldBalloonReclaim(
                memAvailableMb = 1000,
                memTotalMb = 12000,
                qgeAhbActive = false
            )
        )

        // Clean exit must never persist AHB/VNC quirks
        assertTrue(processMgrKt.contains("if (_isShuttingDownCleanly.value) {\n                                return@SnapQgeDisplayClient"))
        assertTrue(processMgrKt.contains("!isWatchdogRecovery && !_isShuttingDownCleanly.value && (text.contains(\"[SNAPVM-VMVGA-WATCHDOG]\")"))

        // Dedicated QMP pause/resume viewer resolves cacheDir/vm_runtime socket path
        assertTrue(vmViewerKt.contains("File(context.cacheDir, \"vm_runtime/qmp_vm_\${vmId}.sock\")"))
    }

    @Test
    fun watchdogBannerSuppressesTransientBootHandoffOnHealthy3dAhb() {
        val logLines = listOf(
            "[SNAPVM-VMVGA-DIAG] phase=early_boot screenNonZero=0/256 d3d9Res=0",
            "[SNAPVM-QGE-WATCHDOG] zero_presents_and_zero_ahb elapsedMs=8000",
            "[SNAPVM-QGE-HOST] frame_active backend=QGE owner=QGE_3D_AHB vncAttached=0 seq=904 presented=904 1280x720 shmRecv=12 ahbRecv=904 shmNz=0/256 firstRgb=0x000000 mode=3D_SC_AHB err=0"
        )
        val report = Win7VmvgaDiagParser.parse(logLines)
        assertTrue(
            "Healthy 3D_SC_AHB host frame with ahbRecv=904 and err=0 must mark post-watchdog recovery even when shmNz=0/256",
            report.hasPostWatchdogRecovery
        )
        assertTrue(
            Win7VmvgaDiagParser.shouldSuppressTransientWatchdogBanner(
                qgeFallbackEvent = null,
                hasPostWatchdogRecovery = report.hasPostWatchdogRecovery,
                qgeLiveHealthyAhb = false,
                qgeLiveFrameSeq = 0
            )
        )
        assertTrue(
            Win7VmvgaDiagParser.shouldSuppressTransientWatchdogBanner(
                qgeFallbackEvent = null,
                hasPostWatchdogRecovery = false,
                qgeLiveHealthyAhb = true,
                qgeLiveFrameSeq = 12
            )
        )
        assertFalse(
            "Unrecovered watchdog with no live 3D-AHB frames must remain visible",
            Win7VmvgaDiagParser.shouldSuppressTransientWatchdogBanner(
                qgeFallbackEvent = null,
                hasPostWatchdogRecovery = false,
                qgeLiveHealthyAhb = false,
                qgeLiveFrameSeq = 0
            )
        )
        assertFalse(
            "Genuine QGE->VNC fallback event must never be suppressed",
            Win7VmvgaDiagParser.shouldSuppressTransientWatchdogBanner(
                qgeFallbackEvent = "SnapQGE socket timed out",
                hasPostWatchdogRecovery = true,
                qgeLiveHealthyAhb = true,
                qgeLiveFrameSeq = 904
            )
        )

        val displayScreenKt = File("src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt").readText()
        assertTrue(displayScreenKt.contains("Win7VmvgaDiagParser.shouldSuppressTransientWatchdogBanner("))
    }

    @Test
    fun rtldDefaultProbeLogsOnlyWhenAllProbesFail() {
        val qgeC = File("../scripts/phase2/snapvm_qge.c").readText()
        val probeStart = qgeC.indexOf("static void snapqge_probe_libandroid_ahb_locked(void)")
        val probeEnd = qgeC.indexOf("bool snapqge_is_ahb_enabled(void)", probeStart)
        assertTrue(probeStart > 0 && probeEnd > probeStart)
        val probeBody = qgeC.substring(probeStart, probeEnd)

        assertTrue("Must buffer intermediate probe errors instead of eagerly logging RTLD_DEFAULT miss", probeBody.contains("char probe_errs[1024];"))
        val rtldMissSection = probeBody.substringBefore("const char *lib_paths[4]")
        assertFalse(
            "Must NOT eagerly fprintf(stderr, ...) on expected RTLD_DEFAULT miss before probing libnativewindow.so",
            rtldMissSection.contains("dlsym(AHardwareBuffer_sendHandleToUnixSocket) from %s failed") &&
                rtldMissSection.indexOf("fprintf(stderr,\n            \"[SNAPVM-QGE] dlsym") >= 0
        )
        val forLoopIdx = probeBody.indexOf("for (int i = 0; i < 4; i++)")
        val loopEndIdx = probeBody.indexOf("if (probe_err_len > 0)", forLoopIdx)
        val disableIdx = probeBody.indexOf("g_qge_ahb_enabled = false;", loopEndIdx)
        assertTrue("Must flush buffered dlerror() lines only after all probes fail", loopEndIdx > forLoopIdx && disableIdx > loopEndIdx)
        assertTrue(probeBody.substring(loopEndIdx, disableIdx).contains("fprintf(stderr, \"%s\", probe_errs);"))
    }

    @Test
    fun resumeReapplyGatedToGenuineSurfaceAndLifecycleTransitions() {
        // 1. Exercise QgeSurfaceResumeGate across Compose update recompositions, duplicate callbacks, and genuine transitions
        val gate = com.ruralerides.snapvm.ui.components.NativeDisplaySurfaceView.QgeSurfaceResumeGate()
        val clientA = Any()
        val surface1 = Any()
        val surface2 = Any()

        // Attaching client before a Surface exists must not fire reapply
        assertFalse(gate.onAttachClient(clientA))

        // First surfaceCreated with attached client fires once, then marks applied at 1280x720
        assertTrue(gate.onSurfaceCreated(surface1))
        gate.markReapplied(surface1, 1280, 720)

        // Repeated AndroidView(update = ...) attaches for the same client (30 Hz recomposition) must NEVER re-fire
        repeat(50) {
            assertFalse("Same client attach must never re-fire reapply", gate.onAttachClient(clientA))
        }

        // Duplicate surfaceChanged with identical Surface instance and identical 1280x720 dimensions must NOT re-fire
        assertFalse(gate.onSurfaceChanged(surface1, 1280, 720))

        // Initial/duplicate onResumeOrShow on an already-applied, unpaused Surface must NOT re-fire
        assertFalse(gate.onResumeOrShow(surface1))

        // Genuine ON_PAUSE / background hide -> ON_RESUME transition fires ONCE (then back-to-back visibility/lifecycle resume is deduped)
        gate.onPauseOrHide()
        assertTrue("First resume after pause must reapply frame", gate.onResumeOrShow(surface1))
        gate.markReapplied(surface1, 1280, 720)
        assertFalse("Duplicate resume callback on same surface must be suppressed", gate.onResumeOrShow(surface1))

        // Genuine dimension change on surfaceChanged (e.g. layout resize / resolution switch) fires ONCE, duplicate does not
        assertTrue("Changed dimensions must reapply frame once", gate.onSurfaceChanged(surface1, 1560, 720))
        gate.markReapplied(surface1, 1560, 720)
        assertFalse("Unchanged dimensions after resize must not re-fire", gate.onSurfaceChanged(surface1, 1560, 720))

        // Genuine surfaceDestroyed -> new surfaceCreated fires ONCE
        gate.onSurfaceDestroyed()
        assertTrue("New Surface after surfaceDestroyed must reapply frame once", gate.onSurfaceCreated(surface2))
        gate.markReapplied(surface2, 1560, 720)
        assertFalse(gate.onSurfaceChanged(surface2, 1560, 720))

        // Detaching and re-attaching a client while Surface is bound fires ONCE
        gate.onDetachClient()
        assertFalse(gate.onSurfaceCreated(surface2))
        assertTrue("Attaching client to an already-ready surface must restore once", gate.onAttachClient(clientA))

        // 2. Verify SnapQgeDisplayClient.shouldLogResumeReapply suppresses 5x-in-42ms spam on identical seq
        assertTrue(
            com.ruralerides.snapvm.engine.SnapQgeDisplayClient.shouldLogResumeReapply(
                seq = 1396,
                lastLoggedSeq = -1,
                nowMs = 10_000L,
                lastLoggedMs = 0L
            )
        )
        assertFalse(
            "Same seq within min interval (e.g. 42ms later) must not emit duplicate resume_reapply log",
            com.ruralerides.snapvm.engine.SnapQgeDisplayClient.shouldLogResumeReapply(
                seq = 1396,
                lastLoggedSeq = 1396,
                nowMs = 10_042L,
                lastLoggedMs = 10_000L
            )
        )
        assertTrue(
            "New frame seq after a genuine resume should log again",
            com.ruralerides.snapvm.engine.SnapQgeDisplayClient.shouldLogResumeReapply(
                seq = 1397,
                lastLoggedSeq = 1396,
                nowMs = 10_042L,
                lastLoggedMs = 10_000L
            )
        )
        assertTrue(
            "Same seq after cooldown interval (>= 1000ms) may log on genuine subsequent resume",
            com.ruralerides.snapvm.engine.SnapQgeDisplayClient.shouldLogResumeReapply(
                seq = 1396,
                lastLoggedSeq = 1396,
                nowMs = 11_000L,
                lastLoggedMs = 10_000L
            )
        )

        // 3. Structural guards against regressions in Compose collector & SurfaceView attachQgeClient
        val surfaceViewKt = File("src/main/java/com/ruralerides/snapvm/ui/components/NativeDisplaySurfaceView.kt").readText()
        val displayScreenKt = File("src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt").readText()
        val qgeClientKt = File("src/main/java/com/ruralerides/snapvm/engine/SnapQgeDisplayClient.kt").readText()

        val attachStart = surfaceViewKt.indexOf("fun attachQgeClient(client: SnapQgeDisplayClient?)")
        val detachStart = surfaceViewKt.indexOf("fun detachQgeClient()", attachStart)
        assertTrue(attachStart > 0 && detachStart > attachStart)
        val attachBody = surfaceViewKt.substring(attachStart, detachStart)
        val sameClientReturn = attachBody.substringBefore("attachedQgeClient?.let { unbindQgeAhbSurfaceIfBound(it) }")
        assertFalse(
            "attachQgeClient same-client fast path must NOT call reapplyQgeAhbFrameNow on AndroidView recompositions",
            sameClientReturn.contains("reapplyQgeAhbFrameNow")
        )
        assertTrue(
            "IsolatedVmDisplayCanvas must collect distinctUntilChanged routing flags instead of raw frameSeq state",
            displayScreenKt.contains("import kotlinx.coroutines.flow.distinctUntilChanged") &&
                displayScreenKt.contains(".distinctUntilChanged()") &&
                displayScreenKt.contains("Triple(it.connected, it.fallbackTriggered, it.isZeroCopyAhb)") &&
                displayScreenKt.contains("androidx.lifecycle.Lifecycle.Event.ON_PAUSE") &&
                displayScreenKt.contains("androidx.lifecycle.Lifecycle.Event.ON_STOP -> targetView.onViewerPaused()")
        )
        assertTrue(
            "SnapQgeDisplayClient must rate-limit/dedupe resume_reapply host diagnostic logs",
            qgeClientKt.contains("const val RESUME_REAPPLY_LOG_MIN_INTERVAL_MS = 1000L") &&
                qgeClientKt.contains("shouldLogResumeReapply(")
        )
    }

    @Test
    fun coldLaunchPreservesVcpusTbCacheAndDisableS3S4AgainstIdleOrColdThermalSpikes() {
        val gov = com.ruralerides.snapvm.engine.ThermalThrottleGovernor
        val vm15 = com.ruralerides.snapvm.data.VirtualMachineEntity(
            id = 15,
            name = "Windows 7 Aero",
            osFamily = "Windows",
            engineType = com.ruralerides.snapvm.engine.VirtualizationEngineType.QEMU,
            architecture = com.ruralerides.snapvm.engine.QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 6,
            ramLimitMb = 3072,
            primaryImageUri = "/tmp/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            vgaCard = "vmvga-aero-dxvk",
            performancePreset = "TURBO_MAX",
            tcgTbSizeMb = 1024,
            pinPerformanceCores = true,
            nativeSpeedMode = true,
            noHpetOnX86 = true
        )

        // 1. Idle (no active VM / dex2oat post-install CPU burst) must NEVER trip or latch SoC throttling
        assertFalse(
            "Idle SoC spike before VM launch must not trip throttle",
            gov.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 86.0f,
                thresholdC = gov.DEFAULT_THRESHOLD_C,
                thermalStatusCode = android.os.PowerManager.THERMAL_STATUS_NONE,
                batteryLevelPercent = 78,
                isCharging = false,
                batteryTempC = 28.0f,
                consecutiveSocHotTicks = 5,
                hasActiveVm = false,
                coldStartGraceElapsed = true
            )
        )
        assertFalse(
            "Returning to idle must immediately clear prior SoC throttle dwell instead of poisoning next launch",
            gov.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 84.0f,
                thresholdC = gov.DEFAULT_THRESHOLD_C,
                thermalStatusCode = android.os.PowerManager.THERMAL_STATUS_NONE,
                batteryLevelPercent = 78,
                isCharging = false,
                batteryTempC = 28.0f,
                consecutiveSocHotTicks = 3,
                nowMs = 102_000L,
                lastTransitionMs = 100_000L,
                minDwellMs = gov.MIN_THROTTLE_DWELL_MS,
                hasActiveVm = false,
                coldStartGraceElapsed = true
            )
        )

        // 2. Cold-start warmup grace window (< 10s) must ignore transient SoC tsens spikes even when active
        assertFalse(
            gov.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 85.0f,
                thresholdC = gov.DEFAULT_THRESHOLD_C,
                thermalStatusCode = android.os.PowerManager.THERMAL_STATUS_NONE,
                batteryLevelPercent = 78,
                isCharging = false,
                batteryTempC = 28.0f,
                consecutiveSocHotTicks = 3,
                hasActiveVm = true,
                coldStartGraceElapsed = false
            )
        )

        // 3. Sustained 82°C SoC ceiling STILL engages when a VM IS running and cold-start grace has elapsed
        assertTrue(
            "82°C SoC ceiling must still trigger after cold-start grace while a VM is active",
            gov.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 82.5f,
                thresholdC = gov.DEFAULT_THRESHOLD_C,
                thermalStatusCode = android.os.PowerManager.THERMAL_STATUS_NONE,
                batteryLevelPercent = 78,
                isCharging = false,
                batteryTempC = 32.0f,
                consecutiveSocHotTicks = 3,
                hasActiveVm = true,
                coldStartGraceElapsed = true
            )
        )

        // 4. Cold-launch override guard keeps full vCPUs (6->4), 1024MB TB->512MB, and ICH9-LPC disable_s3/s4
        val coldStatus = com.ruralerides.snapvm.engine.ThermalThrottleStatus(
            enabled = true,
            isThrottled = true,
            socTempC = 84.0f,
            batteryTempC = 28.0f,
            batteryWarning = false,
            batteryTempTriggered = false,
            batteryTriggered = false,
            thermalStatusCode = android.os.PowerManager.THERMAL_STATUS_NONE,
            actionMode = com.ruralerides.snapvm.engine.ThermalThrottleAction.REDUCE_BOTH,
            throttledVcpuCap = 2
        )
        val coldSafeVm = gov.applyLaunchThermalOverride(
            vm = vm15,
            status = coldStatus,
            nowMs = 5_000L,
            viewModelCreatedAtMs = 1_000L
        )
        assertEquals(6, coldSafeVm.cpuCores)
        assertEquals(1024, coldSafeVm.tcgTbSizeMb)
        assertTrue(coldSafeVm.nativeSpeedMode)

        val (repairedColdVm, _) = com.ruralerides.snapvm.engine.QemuCommandBuilder.autoRepairLaunchConfig(
            vm = coldSafeVm,
            isSoftwareTcg = true,
            availableHostRamMb = 7000
        )
        assertEquals(4, repairedColdVm.cpuCores)
        val cmdArgs = com.ruralerides.snapvm.engine.QemuCommandBuilder.buildCommand(
            vm = repairedColdVm,
            nativeLibraryDir = "/tmp/fake_libs",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7.qcow2",
            driverIsoPath = null,
            uefiBiosPath = null,
            qmpSocketPath = null,
            sharedFolderHostPath = null
        )
        val (clampedArgs, resolvedTb) = com.ruralerides.snapvm.engine.QemuCommandBuilder.clampCommandTcgTbSizeToHeadroom(
            commandArgs = cmdArgs,
            configuredTbSizeMb = repairedColdVm.tcgTbSizeMb,
            launchedRamMb = repairedColdVm.ramLimitMb,
            availableHostRamMb = 7000,
            is64BitWindows = true,
            is39BitHost = true
        )
        assertEquals(512, resolvedTb)
        val cmdLine = clampedArgs.joinToString(" ")
        assertTrue("Cold launch must emit -smp cores=4 (never -smp 2): $cmdLine", cmdLine.contains("cores=4"))
        assertFalse(cmdLine.contains("cores=2"))
        assertTrue("Cold launch must emit -global ICH9-LPC.disable_s3=1: $cmdLine", cmdLine.contains("ICH9-LPC.disable_s3=1"))
        assertTrue("Cold launch must emit -global ICH9-LPC.disable_s4=1: $cmdLine", cmdLine.contains("ICH9-LPC.disable_s4=1"))

        // 5. Real hardware thermal emergency still overrides even on cold start
        val battEmergency = coldStatus.copy(batteryTempTriggered = true, batteryTempC = 49.0f)
        val emergencyVm = gov.applyLaunchThermalOverride(
            vm = vm15,
            status = battEmergency,
            nowMs = 5_000L,
            viewModelCreatedAtMs = 1_000L
        )
        assertEquals(2, emergencyVm.cpuCores)
        assertEquals(256, emergencyVm.tcgTbSizeMb)
        assertFalse(emergencyVm.nativeSpeedMode)
    }

    @Test
    fun backgroundResumeSurfaceTeardownCachedAhbFenceAndZeroSpamContract() {
        val displayCpp = File("src/main/cpp/snap_display_host.cpp").readText()
        val surfaceViewKt = File("src/main/java/com/ruralerides/snapvm/ui/components/NativeDisplaySurfaceView.kt").readText()
        val qgeClientKt = File("src/main/java/com/ruralerides/snapvm/engine/SnapQgeDisplayClient.kt").readText()

        // 1. Synchronous teardown on surfaceDestroyed -> nativeBindSurface(null) via detachSurfaceLocked()
        assertTrue(
            "SurfaceControlApi must load ASurfaceTransaction_reparent for clean child detachment",
            displayCpp.contains("dlsym(handle, \"ASurfaceTransaction_reparent\")")
        )
        val detachStart = displayCpp.indexOf("void detachSurfaceLocked()")
        val releaseQgeStart = displayCpp.indexOf("void releaseQgeBuffersLocked()", detachStart)
        assertTrue(detachStart > 0 && releaseQgeStart > detachStart)
        val detachBody = displayCpp.substring(detachStart, releaseQgeStart)
        assertTrue(
            "detachSurfaceLocked must synchronously release cursor SC, main SC, pending fence FD, and ANativeWindow",
            detachBody.contains("releaseCursorSurfaceControlLocked();") &&
                detachBody.contains("releaseSurfaceControlLocked();") &&
                detachBody.contains("ANativeWindow_release(window);") &&
                detachBody.contains("window = nullptr;") &&
                detachBody.contains("windowConsumerMode = WindowConsumerMode::NONE;")
        )
        val bindStart = displayCpp.indexOf("Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeBindSurface(")
        val presentRgbaStart = displayCpp.indexOf("Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentRgbaDirect(", bindStart)
        assertTrue(bindStart > 0 && presentRgbaStart > bindStart)
        val bindBody = displayCpp.substring(bindStart, presentRgbaStart)
        assertTrue(
            "nativeBindSurface must lock ctx->lock and call detachSurfaceLocked() before returning on null surface",
            bindBody.contains("std::lock_guard<std::mutex> guard(ctx->lock);") &&
                bindBody.contains("ctx->detachSurfaceLocked();") &&
                bindBody.contains("if (!surface) return JNI_TRUE;")
        )
        assertFalse(
            "nativeBindSurface must NOT eagerly call ANativeWindow_setBuffersGeometry or ANativeWindow_lock before 3D ASurfaceControl",
            bindBody.contains("ANativeWindow_setBuffersGeometry(") || bindBody.contains("ANativeWindow_lock(")
        )

        // 2. Background packet drain while window == nullptr + balanced cachedAhb retain/release
        assertTrue(
            "NativeDisplayContext must hold dedicated cachedAhb with balanced acquire/release helpers",
            displayCpp.contains("SnapAHardwareBuffer* cachedAhb = nullptr;") &&
                displayCpp.contains("void setCachedAhbLocked(SnapAHardwareBuffer* nextAhb, int w, int h, uint32_t seq)") &&
                displayCpp.contains("gAhbApi.acquire(nextAhb);") &&
                displayCpp.contains("void releaseCachedAhbLocked()")
        )
        val ahbFrameStart = displayCpp.indexOf("} else if (pkt.type == SNAPQGE_MSG_AHB_FRAME) {")
        val cursorShapeStart = displayCpp.indexOf("} else if (pkt.type == SNAPQGE_MSG_CURSOR_SHAPE) {", ahbFrameStart)
        assertTrue(ahbFrameStart > 0 && cursorShapeStart > ahbFrameStart)
        val ahbFrameBody = displayCpp.substring(ahbFrameStart, cursorShapeStart)
        assertTrue(
            "Background packet drain must retain cachedAhb and immediately close incoming fence FDs when window == nullptr",
            ahbFrameBody.contains("setCachedAhbLocked(qgeAhbSlots[slot], pkt.a, pkt.b, pkt.seq);") &&
                ahbFrameBody.contains("if (window == nullptr)") &&
                ahbFrameBody.contains("close(incomingFenceFd);")
        )

        // 3. Cached resume_reapply MUST ALWAYS pass fenceFd = -1 and never mix ANativeWindow_lock with ASurfaceControl
        val presentStart = displayCpp.indexOf("int presentPendingQgeLocked(")
        val restoreStart = displayCpp.indexOf("bool restoreLastFrameOnSurfaceAttachLocked()", presentStart)
        assertTrue(presentStart > 0 && restoreStart > presentStart)
        val presentBody = displayCpp.substring(presentStart, restoreStart)
        assertTrue(
            "forceReapply must select cachedAhb, close any stale pending fence, and unconditionally pass -1 to setBuffer",
            presentBody.contains("SnapAHardwareBuffer* ahb = forceReapply") &&
                presentBody.contains("if (forceReapply)") &&
                presentBody.contains("acquireFenceFd = -1;") &&
                presentBody.contains("gScApi.setBuffer(tx, surfaceControl, ahb, acquireFenceFd);")
        )
        assertTrue(
            "3D-AHB path must guard against ANW_2D consumer conflict, recreate stale SurfaceControl on forceReapply, and log failure stages before safe 2D fallback",
            presentBody.contains("windowConsumerMode == WindowConsumerMode::ANW_2D") &&
                presentBody.contains("if (forceReapply && surfaceControl)") &&
                presentBody.contains("stage=createFromWindow(SnapQGE) failed") &&
                presentBody.contains("3D_SC_AHB ASurfaceTransaction_create failed stage=createTx")
        )
        assertFalse(
            "3D-AHB path must never mix ANativeWindow_lock/clearParentWindowBlackOnceLocked with ASurfaceControl_createFromWindow",
            displayCpp.contains("clearParentWindowBlackOnceLocked")
        )

        // 4. Kotlin SurfaceHolder.surfaceDestroyed synchronous unbind + SnapQgeDisplayClient rwlock JNI guard
        val destroyedStart = surfaceViewKt.indexOf("override fun surfaceDestroyed(holder: SurfaceHolder)")
        val visStart = surfaceViewKt.indexOf("override fun onWindowVisibilityChanged(visibility: Int)", destroyedStart)
        assertTrue(destroyedStart > 0 && visStart > destroyedStart)
        val destroyedBody = surfaceViewKt.substring(destroyedStart, visStart)
        assertTrue(
            "surfaceDestroyed must synchronously force-unbind QGE surface before returning to Android",
            destroyedBody.contains("stopQgeChoreographer()") &&
                destroyedBody.contains("unbindQgeAhbSurfaceIfBound(it, forceUnbind = true)")
        )
        assertTrue(
            "SnapQgeDisplayClient must protect nativeHandle JNI calls against stop() teardown via ReentrantReadWriteLock",
            qgeClientKt.contains("private val hostRwLock = ReentrantReadWriteLock()") &&
                qgeClientKt.contains("private inline fun <T> withNativeHandle(") &&
                qgeClientKt.contains("if (surface != null && !surface.isValid)")
        )

        // 5. Preserve zero resume_reapply spam across active rendering + background->foreground cycle
        val gate = com.ruralerides.snapvm.ui.components.NativeDisplaySurfaceView.QgeSurfaceResumeGate()
        val client = Any()
        val surfaceBeforeBg = Any()
        val surfaceAfterFg = Any()
        assertFalse(gate.onAttachClient(client))
        assertTrue(gate.onSurfaceCreated(surfaceBeforeBg))
        gate.markReapplied(surfaceBeforeBg, 1280, 720)
        // Normal active rendering recompositions: 0 spam
        repeat(60) {
            assertFalse(gate.onAttachClient(client))
            assertFalse(gate.onSurfaceChanged(surfaceBeforeBg, 1280, 720))
        }
        // Background -> surfaceDestroyed -> Foreground -> new surfaceCreated + surfaceChanged
        gate.onPauseOrHide()
        gate.onSurfaceDestroyed()
        assertTrue("New Surface after backgrounding must reapply once", gate.onSurfaceCreated(surfaceAfterFg))
        gate.markReapplied(surfaceAfterFg, 1280, 720)
        assertFalse("Identical surfaceChanged immediately after restore must not re-fire", gate.onSurfaceChanged(surfaceAfterFg, 1280, 720))
        assertFalse("Identical ON_RESUME immediately after restore must not re-fire", gate.onResumeOrShow(surfaceAfterFg))
    }

    @Test
    fun dpyUpdateActiveAhb500MsGraceWindowAndImmediateExitPathsContract() {
        val qgeC = File("../scripts/phase2/snapvm_qge.c").readText()

        // 1. 500 ms active-AHB grace window macro & rev invariant
        assertTrue(
            "snapvm_qge.c must define SNAPQGE_ACTIVE_AHB_GRACE_NS as 500_000_000ULL (500 ms)",
            qgeC.contains("#define SNAPQGE_ACTIVE_AHB_GRACE_NS     (500000000ULL)")
        )
        assertTrue(
            "SNAPQGE_BUILD_REV must remain locked at qge_rev_2026_12_30_b",
            qgeC.contains("#define SNAPQGE_BUILD_REV               \"qge_rev_2026_12_30_b\"")
        )

        // 2. snapqge_dpy_update suppresses latch release while (now_ns - last_ahb_submit_ns) < 500 ms,
        //    and releases once >= 500 ms have elapsed.
        val updateStart = qgeC.indexOf("static void snapqge_dpy_update(DisplayChangeListener *dcl")
        val switchStart = qgeC.indexOf("static void snapqge_dpy_switch(DisplayChangeListener *dcl", updateStart)
        val glDisableStart = qgeC.indexOf("static void snapqge_dpy_gl_scanout_disable(", switchStart)
        assertTrue(updateStart > 0 && switchStart > updateStart && glDisableStart > switchStart)
        val updateBody = qgeC.substring(updateStart, switchStart)
        assertTrue(
            "snapqge_dpy_update must compare (now_ns - last_ahb_submit_ns) < SNAPQGE_ACTIVE_AHB_GRACE_NS and return early",
            updateBody.contains("const uint64_t now_ns = snapqge_now_ns();") &&
                updateBody.contains("const uint64_t last_ahb_submit_ns = g_qge_last_ahb_ns;") &&
                updateBody.contains("(now_ns - last_ahb_submit_ns) < SNAPQGE_ACTIVE_AHB_GRACE_NS") &&
                updateBody.contains("snapqge_unlock();\n            return;")
        )
        val graceIdx = updateBody.indexOf("SNAPQGE_ACTIVE_AHB_GRACE_NS")
        val releaseIdx = updateBody.indexOf("g_qge_3d_ahb_active = false;")
        assertTrue(
            "500 ms grace check must precede the 3D-AHB latch release in snapqge_dpy_update",
            graceIdx in 1 until releaseIdx
        )

        // 3. Explicit 2D exit paths MUST remain immediate (no grace window suppression):
        //    snapqge_dpy_switch (UAC/shutdown/mode switch), snapqge_force_2d_memfd, snapqge_on_vm_reset
        val switchBody = qgeC.substring(switchStart, glDisableStart)
        assertTrue(
            "snapqge_dpy_switch must release 3D-AHB latch immediately without grace suppression",
            switchBody.contains("g_qge_3d_ahb_active = false;") &&
                !switchBody.contains("SNAPQGE_ACTIVE_AHB_GRACE_NS")
        )
        val forceStart = qgeC.indexOf("void snapqge_force_2d_memfd(const char *reason)\n{")
        val modeSwitchStart = qgeC.indexOf("void snapqge_on_mode_switch(void)\n{", forceStart)
        val vmResetStart = qgeC.indexOf("void snapqge_on_vm_reset(void)\n{", modeSwitchStart)
        val getConStart = qgeC.indexOf("void *snapqge_get_console(void)\n{", vmResetStart)
        assertTrue(forceStart > 0 && modeSwitchStart > forceStart && vmResetStart > modeSwitchStart && getConStart > vmResetStart)
        val forceBody = qgeC.substring(forceStart, modeSwitchStart)
        val vmResetBody = qgeC.substring(vmResetStart, getConStart)
        assertTrue(
            "snapqge_force_2d_memfd must immediately reset AHB cache without grace suppression",
            forceBody.contains("snapqge_reset_ahb_cache_locked();") &&
                !forceBody.contains("SNAPQGE_ACTIVE_AHB_GRACE_NS")
        )
        assertTrue(
            "snapqge_on_vm_reset must immediately reset AHB cache without grace suppression",
            vmResetBody.contains("snapqge_reset_ahb_cache_locked();") &&
                !vmResetBody.contains("SNAPQGE_ACTIVE_AHB_GRACE_NS")
        )
    }
}
