package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapQgeDisplayClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Contract tests for Phase 4 (Items 1, 2, 3a, and CI cache-key bump):
 *  - Item 1: Upstream qemus/qemu-vmvga PR #563 audit & idempotent zero-count CB guard.
 *  - Item 2: Win10/11 (vgpu>=10 / svga3d_dx_capable ONLY) D3D11 DXGI zero-copy 3D-AHB
 *            with strict D3D9/D3D11 single-swapchain mutual exclusion and CPU-readback + 2D-memfd fallback.
 *  - Item 3a: QGE C refresh ceiling unlocked to 240 Hz (4 ms floor) + Kotlin QGE-only wiring,
 *             while leaving locked app/src/main/cpp/snap_display_host.cpp untouched pending approval.
 *  - Item 4: .github/workflows/build.yml Phase 2 bundle cache key bumped to trigger clean rebuild.
 */
class Phase4D3d11AhbAnd240HzContractTest {

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (dir != null) {
            if (File(dir, "scripts/phase2/build_qemu_vmvga_android.sh").exists()) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate SnapVM repository root containing scripts/phase2/build_qemu_vmvga_android.sh")
    }

    @Test
    fun `item1 upstream pr563 audit and idempotent constant buffer guard are wired`() {
        val src = File(resolveRepoRoot(), "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue(
            "build_qemu_vmvga_android.sh must audit qemus/qemu-vmvga HEAD for PR #563",
            src.contains("PR #563") && src.contains("VMVGA_HEAD_SHA=") && src.contains("SO-skip=")
        )
        assertTrue(
            "Zero-count constant-buffer guard must be idempotent and fail loudly on context drift",
            src.contains("SNAPVM_PHASE4_SKIP_ZERO_CONSTANTS") &&
                src.contains("if (count == 0u)") &&
                src.contains("Phase 4 Item 1 context drift around set_constant()")
        )
    }

    @Test
    fun `item2 win10_11 d3d11 dxgi 3d_ahb is strictly gated and mutually exclusive with d3d9`() {
        val src = File(resolveRepoRoot(), "scripts/phase2/build_qemu_vmvga_android.sh").readText()

        // LP64 struct layout safety checks
        assertTrue(src.contains("_Static_assert(sizeof(SnapVmDxgiGuid) == 16"))
        assertTrue(src.contains("_Static_assert(sizeof(SnapVmDxgiSwapChainDesc) == 72"))
        assertTrue(src.contains("_Static_assert(offsetof(SnapVmDxgiSwapChainDesc, OutputWindow) == 48"))
        assertTrue(src.contains("_Static_assert(sizeof(SnapVmD3D11Texture2DDesc) == 44"))

        // D3D11 DXGI swapchain functions & header declarations
        assertTrue(src.contains("bool vmsvga3d_dxvk_present_d3d11_surface_ahb("))
        assertTrue(src.contains("bool vmsvga3d_dxvk_d3d11_ahb_check_delivery("))
        assertTrue(src.contains("SNAPVM_IID_IDXGIDEVICE"))
        assertTrue(src.contains("SNAPVM_IID_IDXGIFACTORY"))
        assertTrue(src.contains("SNAPVM_IID_ID3D11TEXTURE2D"))
        assertTrue(src.contains("SNAPVM_DXGI_FORMAT_B8G8R8A8_UNORM"))
        assertTrue(src.contains("SNAPVM_DXGI_FORMAT_B8G8R8X8_UNORM"))

        // Strict single-swapchain mutual exclusion (D3D9 <-> D3D11) and WSI resize/reset teardown
        assertTrue(
            "D3D9 path must tear down any active D3D11 DXGI swapchain before recreating its swapchain",
            src.contains("snapvm_dxvk_d3d11_ahb_swapchain_release_locked(NULL, false);")
        )
        val d3d11DeclIdx = src.indexOf("static SnapVmD3D11AhbSwapchainState snapvm_d3d11_ahb_sc = { 0 };")
        val d3d11FirstUseIdx = src.indexOf("snapvm_d3d11_ahb_sc.")
        assertTrue(
            "snapvm_d3d11_ahb_sc must be declared before any field access (prevents Clang undeclared-identifier CI failure)",
            d3d11DeclIdx > 0 && d3d11FirstUseIdx > d3d11DeclIdx
        )
        assertTrue(
            "D3D11 path must tear down any active D3D9 swapchain before calling DXGI CreateSwapChain",
            src.contains("snapvm_dxvk_ahb_swapchain_release_locked(snapvm_ahb_sc.owner, false);")
        )
        assertTrue(
            "WSI resize and reset must release D3D11 swapchain before recreating/deleting AImageReader",
            src.contains("snapvm_dxvk_d3d11_ahb_swapchain_release_locked(dxvk, false);") &&
                src.contains("snapvm_dxvk_d3d11_ahb_swapchain_release_locked(dxvk, true);")
        )

        // Safe fallback & telemetry
        assertTrue(src.contains("[SNAPVM-VMVGA-AHB] Live D3D11 DXGI Screen-Target -> AImageReader -> 3D-AHB active sid=%u %ux%u bb=%u"))
        assertTrue(src.contains("d3d11_ahb_present_failed_3x"))
        assertTrue(src.contains("d3d11_zero_ahb_delivered_after_presents"))
        assertTrue(src.contains("d3d11AhbPresents=%llu"))

        // Strictly gated on vgpu>=10 (svga3d_dx_capable && !d3d9_resident && d3d11_resident)
        assertTrue(
            "D3D11 3D-AHB fast path in vmware_vga_3d.c must be strictly gated on svga3d_dx_capable && !d3d9_resident && d3d11_resident",
            src.contains("if (!defer_active_publish && s->svga3d_dx_capable && !d3d9_resident && d3d11_resident &&")
        )
        // Win7/Vista D3D9 3D-AHB path remains intact right above it
        assertTrue(
            "Win7/Vista D3D9 3D-AHB fast path must remain intact",
            src.contains("if (!defer_active_publish && d3d9_resident &&") &&
                src.contains("vmsvga3d_dxvk_present_surface_ahb(s->dxvk, surface->dxvk_surface, s->screen_width, s->screen_height)")
        )
    }

    @Test
    fun `item3a qge c ceiling is 240hz with 4ms floor and grace window preserved`() {
        val repoRoot = resolveRepoRoot()
        val qgeSrc = File(repoRoot, "scripts/phase2/snapvm_qge.c").readText()

        assertTrue(qgeSrc.contains("if (hz > 240) hz = 240;"))
        assertTrue(qgeSrc.contains("if (ms < 4) ms = 4;"))
        assertTrue(qgeSrc.contains("int effective_ms = (g_qge_3d_ahb_active && ms > 4) ? 4 : ms;"))
        assertTrue(qgeSrc.contains("int want_dcl_ms = (g_qge_requested_refresh_ms > 4) ? 4 : g_qge_requested_refresh_ms;"))
        assertFalse("Old 144 Hz clamp must be replaced in snapvm_qge.c", qgeSrc.contains("if (hz > 144) hz = 144;"))
        assertFalse("Old 6 ms clamp must be replaced in snapvm_qge.c", qgeSrc.contains("if (ms < 6) ms = 6;"))

        // 500 ms active-AHB grace window and 2D-memfd fallback remain intact
        assertTrue(qgeSrc.contains("#define SNAPQGE_ACTIVE_AHB_GRACE_NS     (500000000ULL)"))
        assertTrue(qgeSrc.contains("void snapqge_force_2d_memfd(const char *reason)"))

        // Kotlin QGE-only wiring allows 240 Hz while preserving existing public contracts
        val surfaceSrc = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/ui/components/NativeDisplaySurfaceView.kt").readText()
        assertTrue(surfaceSrc.contains("attachedQgeClient?.setRefreshRate(clamped)"))
        assertFalse(surfaceSrc.contains("attachedQgeClient?.setRefreshRate(clamped.coerceAtMost(144))"))
        assertTrue(surfaceSrc.contains("targetRefreshHz = client.state.value.targetRefreshHz.coerceIn(30, 144)"))

        val clientSrc = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/engine/SnapQgeDisplayClient.kt").readText()
        assertTrue(clientSrc.contains("hz.coerceIn(30, 240)"))
        assertEquals(120, SnapQgeDisplayClient.normalizeRefreshRateHz(144))
        assertEquals(listOf(30, 60, 90, 120), SnapQgeDisplayClient.SUPPORTED_REFRESH_RATES_HZ)

        // User-approved unlock: snap_display_host.cpp now paces up to 240 Hz end-to-end
        val hostCpp = File(repoRoot, "app/src/main/cpp/snap_display_host.cpp").readText()
        assertTrue(hostCpp.contains("std::clamp(qgeDisplayFrameRateHz, 30.0f, 240.0f)"))
        assertTrue(hostCpp.contains("std::clamp<int>(hz, 15, 240)"))
        assertTrue(hostCpp.contains("std::clamp<int>(clamped, 30, 240)"))
        assertTrue(hostCpp.contains("std::clamp<int>(hz, 30, 240)"))
        assertFalse(hostCpp.contains("std::clamp(qgeDisplayFrameRateHz, 30.0f, 144.0f)"))
        assertFalse(hostCpp.contains("std::clamp<int>(hz, 15, 144)"))
        assertFalse(hostCpp.contains("std::clamp<int>(clamped, 30, 144)"))
        assertFalse(hostCpp.contains("std::clamp<int>(hz, 30, 144)"))
    }

    @Test
    fun `item4 ci cache key is bumped and locked invariants remain untouched`() {
        val repoRoot = resolveRepoRoot()
        val workflow = File(repoRoot, ".github/workflows/build.yml").readText()
        assertTrue(
            "build.yml must bump Phase 2 bundle cache key to full4-phase4-d3d11ahb-240hz",
            workflow.contains("snapvm-phase2-bundle-v11.2.0-full4-phase4-d3d11ahb-240hz-")
        )
        assertTrue("Guest Studio build step must remain intact", workflow.contains("SnapVMStudio.exe"))
        assertTrue("xorriso ISO injection must remain intact", workflow.contains("xorriso"))
        assertTrue("CD001 check must remain intact", workflow.contains("CD001"))

        val gradle = File(repoRoot, "app/build.gradle.kts").readText()
        assertTrue("targetSdk = 28 must remain locked", gradle.contains("targetSdk = 28"))
        assertTrue("verifyPermanentSigningKey must remain locked", gradle.contains("verifyPermanentSigningKey"))
    }
}
