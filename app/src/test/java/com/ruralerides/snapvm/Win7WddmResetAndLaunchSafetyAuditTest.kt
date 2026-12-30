package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.ProcTelemetryReader
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.SnapQgeDisplayClient
import com.ruralerides.snapvm.engine.UniversalDeviceProfileEngine
import com.ruralerides.snapvm.engine.VmRuntimeTunerConfig
import com.ruralerides.snapvm.engine.VncClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies the 3 confirmed fixes from the Samsung SM-S936U (Android 17 / Adreno 830)
 * Windows 7 Aero Glass 3D x64 (vm_15) diagnostic log audit:
 *  1. Bug 1: DXVK Android D3D11 Vulkan feature gating + FL 10_1/10_0 fallback + D3D11/readback diagnostics.
 *  2. Bug 2: Safe vmsvga_reset() / vmsvga_screen_base_clear() / SnapQGE / WSI teardown (no SIGSEGV on system_reset).
 *  3. Bug 3: QCOW2 cache=writeback crash protection, 4-vCPU TCG cap, and 60 Hz default (120 Hz still selectable).
 */
class Win7WddmResetAndLaunchSafetyAuditTest {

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
    fun `bug1 dxvk android d3d11 feature gating and qemu vmvga d3d11 diagnostics are wired`() {
        val repoRoot = resolveRepoRoot()
        val dxvkBuildSh = File(repoRoot, "scripts/phase2/build_dxvk_native_android.sh").readText()
        assertTrue(
            "build_dxvk_native_android.sh must gate desktop-only Vulkan features in D3D11Device::GetDeviceFeatures on __ANDROID__",
            dxvkBuildSh.contains("SNAPVM_ANDROID_D3D11_FEATURES") &&
                dxvkBuildSh.contains("supported.core.features.textureCompressionBC") &&
                dxvkBuildSh.contains("supported.vk12.samplerMirrorClampToEdge")
        )
        assertTrue(
            "build_dxvk_native_android.sh must relax desktop-only FL 11_0 caps on __ANDROID__",
            dxvkBuildSh.contains("SNAPVM_ANDROID_FL11_RELAX")
        )
        assertTrue(
            "build_dxvk_native_android.sh must include DxvkError message in D3D11InternalCreateDevice error log",
            dxvkBuildSh.contains("SNAPVM_D3D11_ERR_DETAIL") &&
                dxvkBuildSh.contains("e.message()")
        )

        val qemuBuildSh = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue(
            "vmware_vga_dxvk.c must support FL 10_1/10_0 fallback and log [SNAPVM-VMVGA-D3D11] instead of silently freeing d3d11_err",
            qemuBuildSh.contains("[SNAPVM-VMVGA-D3D11]") &&
                qemuBuildSh.contains("snapvm_vmvga_dxvk_get_d3d11_diag") &&
                qemuBuildSh.contains("0xa100u")
        )
        assertTrue(
            "vmware_vga.c / vmware_vga_3d.c / vmware_vga_gmr.c must report expanded WDDM readback telemetry in [SNAPVM-VMVGA-DIAG]",
            qemuBuildSh.contains("gmrfbBlits=") &&
                qemuBuildSh.contains("gbUpdates=") &&
                qemuBuildSh.contains("syncRbOk=") &&
                qemuBuildSh.contains("d3d11Hr=0x%08x") &&
                qemuBuildSh.contains("d3d11Fl=0x%x") &&
                qemuBuildSh.contains("[SNAPVM-VMVGA-READBACK]")
        )
    }

    @Test
    fun `bug2 vmsvga_reset detaches display surface and snapqge before freeing screen_base`() {
        val repoRoot = resolveRepoRoot()
        val qemuBuildSh = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        val snapQgeC = File(repoRoot, "scripts/phase2/snapvm_qge.c").readText()

        assertTrue(
            "snapvm_qge.c must export snapqge_on_vm_reset() to clear DisplaySurface and AHB state under lock",
            snapQgeC.contains("void snapqge_on_vm_reset(void)") &&
                snapQgeC.contains("g_qge_surface = NULL;") &&
                snapQgeC.contains("g_qge_last_surface_data = NULL;") &&
                snapQgeC.contains("[SNAPVM-QGE] vm_reset:")
        )
        assertTrue(
            "vmware_vga.c vmsvga_reset must cancel timers/BH, lock-and-drain WSI, call snapqge_on_vm_reset, and rebind console surface before freeing screen_base",
            qemuBuildSh.contains("SNAPVM_VMVGA_SAFE_RESET") &&
                qemuBuildSh.contains("vmsvga3d_dxvk_wsi_lock_and_drain(s->dxvk)") &&
                qemuBuildSh.contains("snapqge_on_vm_reset") &&
                qemuBuildSh.contains("qemu_create_displaysurface(safe_w, safe_h)") &&
                qemuBuildSh.contains("qemu_bh_cancel(s->cb_bh)")
        )
        assertTrue(
            "vmware_vga_gmr.c vmsvga_screen_base_clear must guard against freeing an active DisplaySurface backing buffer",
            qemuBuildSh.contains("SNAPVM_GMR_SAFE_SCREEN_CLEAR")
        )
        assertTrue(
            "vmware_vga_dxvk_wsi.c must guard AImageReader teardown with atomic teardown flag and trylock",
            qemuBuildSh.contains("vmsvga3d_dxvk_wsi_teardown") &&
                qemuBuildSh.contains("pthread_mutex_trylock(&vmsvga3d_dxvk_aireader_lock)")
        )
    }

    @Test
    fun `bug3 qcow2 promotes unsafe to writeback, tcg caps vcpus at 4, and refresh defaults to 60hz`() {
        // 1. Default entity uses crash-safe writeback and 60 Hz
        val defaultVm = VirtualMachineEntity(
            id = 15,
            name = "Windows 7 Aero Glass 3D x64",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 7,
            ramLimitMb = 3072,
            primaryImageUri = "content://win7.qcow2",
            primaryImageName = "win7_aero.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            vgaCard = "vmvga",
            displayBackend = QemuCommandBuilder.DISPLAY_QGE
        )
        assertEquals("writeback", defaultVm.diskCacheMode)
        assertEquals(60, defaultVm.targetGuestRefreshRateHz)

        // 2. Legacy Room VM (e.g. vm_15) with diskCacheMode="unsafe" and cpuCores=7 is protected
        val legacyVm15 = defaultVm.copy(diskCacheMode = "unsafe", cpuCores = 7)
        val (repairedVm, repairNotes) = QemuCommandBuilder.autoRepairLaunchConfig(
            vm = legacyVm15,
            isSoftwareTcg = true,
            availableHostRamMb = 5000
        )
        assertEquals("writeback", repairedVm.diskCacheMode)
        assertEquals(4, repairedVm.cpuCores)
        assertTrue(repairNotes.any { it.contains("writeback") })
        assertTrue(repairNotes.any { it.contains("4") && it.contains("TCG") })

        // Even if buildCommand is called directly with legacy diskCacheMode="unsafe" & cpuCores=7 under TCG:
        val cmd = QemuCommandBuilder.buildCommand(
            vm = legacyVm15,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/user/0/com.ruralerides.snapvm/files/vms/vm_15/disk.qcow2",
            availableHostRamMb = 5000
        )
        val smpIdx = cmd.indexOf("-smp")
        assertTrue("Expected -smp in command", smpIdx >= 0 && smpIdx + 1 < cmd.size)
        assertEquals("4,sockets=1,cores=4,threads=1", cmd[smpIdx + 1])

        val driveArg = cmd.first { it.contains("id=drive0") }
        assertTrue("QCOW2 drive must emit cache=writeback: $driveArg", driveArg.contains("cache=writeback"))
        assertFalse("QCOW2 drive must never emit cache=unsafe: $driveArg", driveArg.contains("cache=unsafe"))

        // KVM launches are NOT capped at 4 cores; dynamic host ceiling scales safely on low-core devices
        assertEquals(7, QemuCommandBuilder.resolveSafeVcpuCount(requestedCores = 7, useKvm = true))
        assertEquals(4, QemuCommandBuilder.resolveSafeVcpuCount(requestedCores = 7, useKvm = false))
        assertEquals(2, QemuCommandBuilder.defaultMaxTcgVcpus(hostLogicalCores = 4))
        assertEquals(4, QemuCommandBuilder.defaultMaxTcgVcpus(hostLogicalCores = 8))
        assertEquals(1, QemuCommandBuilder.resolveSafeVcpuCount(requestedCores = 7, useKvm = true, isAcpiDisabled = true))

        // Auto-recommendation helpers cap at 4 cores on 8-core flagship SoCs
        assertTrue(ProcTelemetryReader.recommendedTcgCores() in 2..4)
        assertEquals(
            4,
            UniversalDeviceProfileEngine.computeRecommendedVcpus(
                tier = UniversalDeviceProfileEngine.DevicePerformanceTier.ULTRA,
                cpuTopology = null,
                totalCoreCount = 8
            )
        )

        // 3. Display & QGE refresh defaults to 60 Hz while 120 Hz remains selectable
        assertEquals(60, VmRuntimeTunerConfig().refreshRateHz)
        assertEquals(60, VncClient(CoroutineScope(Dispatchers.Unconfined)).targetFps.value)
        assertTrue(120 in SnapQgeDisplayClient.SUPPORTED_REFRESH_RATES_HZ)
        assertEquals(120, SnapQgeDisplayClient.normalizeRefreshRateHz(120))
        assertEquals(60, SnapQgeDisplayClient.normalizeRefreshRateHz(60))
    }

    @Test
    fun `guardrail1_2_5 blackscreen watchdog, zero silent errors, lock-and-drain, and unstripped symbol archiving are wired`() {
        val repoRoot = resolveRepoRoot()
        val qemuBuildSh = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        val dxvkBuildSh = File(repoRoot, "scripts/phase2/build_dxvk_native_android.sh").readText()
        val snapQgeC = File(repoRoot, "scripts/phase2/snapvm_qge.c").readText()
        val displayHostCpp = File(repoRoot, "app/src/main/cpp/snap_display_host.cpp").readText()
        val buildWorkflowYml = File(repoRoot, ".github/workflows/build.yml").readText()
        val manualPhase2Yml = File(repoRoot, ".github/workflows/snapvm-native-phase2.yml").readText()

        // Item 1: configurable black-screen watchdog + zero silent errors
        assertTrue(
            "vmware_vga.c must expose configurable black-screen watchdog with CPU readback fallback & error codes",
            qemuBuildSh.contains("SNAPVM_VMVGA_BLACKSCREEN_WATCHDOG_MS") &&
                qemuBuildSh.contains("[SNAPVM-VMVGA-WATCHDOG] fallback=cpu_readback") &&
                qemuBuildSh.contains("lastVkResult=%d lastWsiRc=%d") &&
                qemuBuildSh.contains("snapqge_force_2d_memfd")
        )
        assertTrue(
            "vmware_vga_dxvk_wsi.c must log VkResult, media_status_t, and dlerror on first failure",
            qemuBuildSh.contains("vkCreateAndroidSurfaceKHR failed VkResult=%d") &&
                qemuBuildSh.contains("vkCreateHeadlessSurfaceEXT failed VkResult=%d") &&
                qemuBuildSh.contains("AImageReader acquireLatest failed media_status=%d") &&
                qemuBuildSh.contains("dlopen(libmediandk.so) failed:")
        )
        assertTrue(
            "build_dxvk_native_android.sh must read SNAPVM_DXVK_DEFAULT_W/H/HZ and log VkResult on failure",
            dxvkBuildSh.contains("SNAPVM_DXVK_DEFAULT_W") &&
                dxvkBuildSh.contains("SNAPVM_DXVK_DEFAULT_HZ") &&
                dxvkBuildSh.contains("vkCreateDevice failed VkResult=") &&
                dxvkBuildSh.contains("vkEnumerateDeviceExtensionProperties(count) failed VkResult=")
        )
        assertTrue(
            "snapvm_qge.c must expose black-screen watchdog exports, AHB cache reset, and errno/rc logs",
            snapQgeC.contains("SNAPVM_QGE_BLACKSCREEN_MS") &&
                snapQgeC.contains("snapqge_is_blackscreen_tripped") &&
                snapQgeC.contains("snapqge_force_2d_memfd") &&
                snapQgeC.contains("snapqge_on_mode_switch") &&
                snapQgeC.contains("connect(%s) failed errno=%d") &&
                snapQgeC.contains("AHardwareBuffer_sendHandleToUnixSocket failed rc=%d errno=%d")
        )
        assertTrue(
            "snap_display_host.cpp must log errno/rc on mmap/recvHandle/lock failures and expose nativeQgeFlushForVmReset",
            displayHostCpp.contains("host mmap(memfd %zu bytes) failed errno=%d") &&
                displayHostCpp.contains("AHardwareBuffer_recvHandleFromUnixSocket failed rc=%d errno=%d") &&
                displayHostCpp.contains("AHardwareBuffer_lock fallback failed rc=%d") &&
                displayHostCpp.contains("nativeQgeFlushForVmReset")
        )

        // Item 5: -g1 DWARF line tables + archive unstripped binaries BEFORE strip + CI upload outside jniLibs
        val archiveIdx = qemuBuildSh.indexOf("libqemu-system-x86_64-vmvga.so.unstripped")
        val stripIdx = qemuBuildSh.indexOf("\"\${STRIP}\" --strip-unneeded \"\${BUILD_DIR}/qemu-system-x86_64\"")
        assertTrue("QEMU configure must include -g1 line tables for llvm-addr2line", qemuBuildSh.contains("-O2 -g1 "))
        assertTrue("Unstripped symbol archive must happen BEFORE STRIP", archiveIdx in 1 until stripIdx)
        assertTrue("build.yml must upload snapvm-phase2-symbols-arm64 artifact", buildWorkflowYml.contains("snapvm-phase2-symbols-arm64"))
        assertTrue("snapvm-native-phase2.yml must upload snapvm-phase2-symbols-arm64 artifact", manualPhase2Yml.contains("snapvm-phase2-symbols-arm64"))
    }

    @Test
    fun `guardrail4 safe2dBoot transiently forces std vga and stock qemu without modifying saved vm_15`() {
        val savedVm15 = VirtualMachineEntity(
            id = 15,
            name = "Windows 7 Aero Glass 3D x64",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "content://win7.qcow2",
            primaryImageName = "win7_aero.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            vgaCard = "vmvga-aero-dxvk",
            enable3dAcceleration = true,
            gpuAccelMode = "VMVGA_AERO_DXVK",
            displayBackend = QemuCommandBuilder.DISPLAY_QGE,
            snapQgeAhbEnabled = true,
            usbController = "piix3-usb-uhci",
            storageController = "ahci",
            bootloaderMode = "SEABIOS_LEGACY",
            diskCacheMode = "writeback"
        )

        val transientSafeVm = QemuCommandBuilder.applySafe2dBootOverrides(savedVm15)

        // Saved Room VM entity remains untouched
        assertEquals("vmvga-aero-dxvk", savedVm15.vgaCard)
        assertTrue(savedVm15.enable3dAcceleration)
        assertEquals(QemuCommandBuilder.DISPLAY_QGE, savedVm15.displayBackend)
        assertTrue(savedVm15.snapQgeAhbEnabled)

        // Transient Safe 2D Boot copy switches cleanly to -vga std + stock QEMU + VNC while keeping disk/USB/RAM/BIOS
        assertEquals("std", transientSafeVm.vgaCard)
        assertFalse(transientSafeVm.enable3dAcceleration)
        assertEquals(QemuCommandBuilder.DISPLAY_VNC, transientSafeVm.displayBackend)
        assertFalse(transientSafeVm.snapQgeAhbEnabled)
        assertEquals(savedVm15.primaryImageUri, transientSafeVm.primaryImageUri)
        assertEquals(savedVm15.storageController, transientSafeVm.storageController)
        assertEquals(savedVm15.usbController, transientSafeVm.usbController)
        assertEquals(savedVm15.ramLimitMb, transientSafeVm.ramLimitMb)
        assertEquals(savedVm15.bootloaderMode, transientSafeVm.bootloaderMode)

        // Binary routing leaves libqemu-system-x86_64-vmvga.so behind and selects stock libqemu-system-x86_64.so
        assertEquals(
            "libqemu-system-x86_64.so",
            QemuCommandBuilder.binaryFileNameForVm(transientSafeVm)
        )

        val cmd = QemuCommandBuilder.buildCommand(
            vm = transientSafeVm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/user/0/com.ruralerides.snapvm/files/vms/vm_15/disk.qcow2",
            availableHostRamMb = 5000
        )
        assertTrue("Safe 2D Boot must emit -vga std or VGA device: $cmd", cmd.contains("-vga") || cmd.any { it.contains("VGA") })
        assertFalse("Safe 2D Boot must NOT emit vmvga device: $cmd", cmd.any { it.contains("vmvga") })
        assertTrue("Safe 2D Boot must preserve cache=writeback on QCOW2", cmd.any { it.contains("cache=writeback") })
    }

    @Test
    fun `non-explicit launches stay at 60hz until Live Tuner explicitly picks 120hz`() {
        val repoRoot = resolveRepoRoot()

        // Non-explicit global 120/144 or VM 120 Hz normalizes to 60 Hz
        assertEquals(
            60,
            SnapQgeDisplayClient.resolveLaunchRefreshRateHz(
                savedGlobalDefaultFps = 120,
                vmTargetRefreshHz = 120,
                tunerRefreshHz = 60,
                refreshHzExplicit = false
            )
        )
        assertEquals(
            60,
            SnapQgeDisplayClient.resolveLaunchRefreshRateHz(
                savedGlobalDefaultFps = 144,
                vmTargetRefreshHz = 60,
                tunerRefreshHz = 120,
                refreshHzExplicit = false
            )
        )
        assertEquals(
            60,
            SnapQgeDisplayClient.resolveLaunchRefreshRateHz(
                savedGlobalDefaultFps = null,
                vmTargetRefreshHz = 120,
                tunerRefreshHz = 60,
                refreshHzExplicit = false
            )
        )
        // Explicit Live Tuner choice of 120 Hz is honored
        assertEquals(
            120,
            SnapQgeDisplayClient.resolveLaunchRefreshRateHz(
                savedGlobalDefaultFps = 60,
                vmTargetRefreshHz = 60,
                tunerRefreshHz = 120,
                refreshHzExplicit = true
            )
        )
        // Explicit 30 / 90 Hz choices are preserved
        assertEquals(
            90,
            SnapQgeDisplayClient.resolveLaunchRefreshRateHz(
                savedGlobalDefaultFps = 120,
                vmTargetRefreshHz = 60,
                tunerRefreshHz = 90,
                refreshHzExplicit = true
            )
        )

        val vmSrc = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/viewmodel/VmManagerViewModel.kt").readText()
        assertTrue(
            "VmManagerViewModel.launchVm must resolve effectiveFps via SnapQgeDisplayClient.resolveLaunchRefreshRateHz",
            vmSrc.contains("SnapQgeDisplayClient.resolveLaunchRefreshRateHz(")
        )

        val surfaceSrc = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/ui/components/NativeDisplaySurfaceView.kt").readText()
        assertTrue(
            "NativeDisplaySurfaceView.attachQgeClient must sync from client state instead of calling client.setRefreshRate",
            surfaceSrc.contains("targetRefreshHz = client.state.value.targetRefreshHz.coerceIn(30, 144)") &&
                surfaceSrc.contains("pushToQge: Boolean = false")
        )

        val screenSrc = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt").readText()
        assertTrue(
            "DisplayAndConsoleScreen must default vncTargetFps to 60 and pass pushToQge = false",
            screenSrc.contains("vncTargetFps: Int = 60,") &&
                screenSrc.contains("pushToQge = false")
        )

        val autoCfgSrc = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/engine/UniversalAutoConfigEngine.kt").readText()
        assertFalse(
            "UniversalAutoConfigEngine must not auto-promote guest refresh rate to 120 Hz on >8GB devices",
            autoCfgSrc.contains("profile.supportedRefreshRatesHz.contains(120) && !is8GbOrLess) 120 else 60")
        )
    }

    @Test
    fun `phase2 watchdog forces sync readback, rebinds DisplaySurface, splits counters, and emits 5s follow-up diag`() {
        val repoRoot = resolveRepoRoot()
        val qemuBuildSh = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh").readText()

        // 1. Unambiguous D3D11 vs vGPU9 dxCapable logging
        assertTrue(
            "SVGA_REG_ENABLE and DIAG must print both dxvkD3d11Ready and dxCapable",
            qemuBuildSh.contains("dxvkD3d11Ready=%u dxCapable=%u") &&
                qemuBuildSh.contains("vmsvga3d_dxvk_d3d11_ready(s->dxvk)")
        )

        // 2. snapvm_force_cpu_readback wired + DisplaySurface explicitly bound to screen_base
        assertTrue(
            "snapvm_force_cpu_readback must force allow_async=false, copy_to_screen=true, and bind DisplaySurface to screen_base",
            qemuBuildSh.contains("snapvm_ensure_console_bound_to_screen_base") &&
                qemuBuildSh.contains("snapvm_forced_cpu_rb") &&
                qemuBuildSh.contains("allow_async = false;") &&
                qemuBuildSh.contains("rebound DisplaySurface -> screen_base") &&
                qemuBuildSh.contains("s->screen_frontend_deferred = false;") &&
                qemuBuildSh.contains("s->screen_frontend_hold_frames = 0;") &&
                qemuBuildSh.contains("snapvm_forced_cpu_rb ? true : !direct_screen_readback")
        )

        // 3. Real GPU readback counters separated from CPU shadow-only presents + HRESULT/alias error logs
        assertTrue(
            "DIAG must split d3d9RbOk, d3d11RbOk, and cpuShadowOnly and log stage/HRESULT on D3D9 readback failure",
            qemuBuildSh.contains("d3d9RbOk=%llu d3d11RbOk=%llu cpuShadowOnly=%llu") &&
                qemuBuildSh.contains("snapvm_diag_cpu_shadow_only++") &&
                qemuBuildSh.contains("d3d9 readback_rects failed stage=") &&
                qemuBuildSh.contains("scanout alias mismatch")
        )

        // 4. Post-watchdog 5s follow-up DIAG with residency and pixel non-zero sampling
        assertTrue(
            "Watchdog must schedule one follow-up post_watchdog DIAG 5s after triggering",
            qemuBuildSh.contains("snapvm_diag_followup_due_ns = now_ns + 5000000000ULL") &&
                qemuBuildSh.contains("\\\"post_watchdog\\\"") &&
                qemuBuildSh.contains("shadowNonZero=%u screenNonZero=%u") &&
                qemuBuildSh.contains("d3d9Resident=%u d3d11Resident=%u deferred=%u")
        )

        // 5. Win7 vmvga.vgpu=9 stays unchanged
        val aeroSrc = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/engine/QemuNextGenGpuAndAeroEngine.kt").readText()
        assertTrue(
            "resolveVgpuGeneration must keep Win7 default at vgpu=9",
            aeroSrc.contains("if (isWin10Or11) 10 else 9")
        )
    }

    @Test
    fun `qge and vmvga pixel handoff diagnostics, full-frame rebinds, active_depth, and ahb quirk guard are wired`() {
        val repoRoot = resolveRepoRoot()
        val qpm = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/engine/QemuProcessManager.kt").readText()
        val qgeC = File(repoRoot, "scripts/phase2/snapvm_qge.c").readText()
        val qemuBuildSh = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh").readText()

        // (A) Kotlin: do not re-persist AHB Auto-Heal quirk when SNAPVM_QGE_AHB=0 is already active
        assertTrue(
            "onAhbWatchdogFallback must guard recordAutoHealAhbFallback with launchAhbEnabled",
            qpm.contains("if (launchAhbEnabled) {\n                                VmRuntimeTunerStore.recordAutoHealAhbFallback") &&
                qpm.contains("Skipping Auto-Heal AHB quirk persistence (SNAPVM_QGE_AHB=0 already active")
        )

        // (B1) snapvm_qge.c: console getter, full-frame dirty bounds on switch/rebind/force_2d, src+dst RGB logs
        assertTrue(
            "snapvm_qge.c must export snapqge_get_console, reset sample guards, enforce full-frame dirty bounds, and log src+dst RGB stats",
            qgeC.contains("void *snapqge_get_console(void)") &&
                qgeC.contains("snapqge_set_full_dirty_locked(w, h)") &&
                qgeC.contains("snapqge_set_full_dirty_locked(live_w, live_h)") &&
                qgeC.contains("snapqge_set_full_dirty_locked(fw, fh)") &&
                qgeC.contains("srcNz=%d/%d dstNz=%d/%d") &&
                qgeC.contains("firstSrcRgb=0x%06x firstDstRgb=0x%06x") &&
                qgeC.contains("qemu_console_lookup_default() returned NULL at auto_init") &&
                qgeC.contains("dpy_switch %dx%d fmt=0x%x stride=%d con=%p ds=%p oldSrc=%p newSrc=%p")
        )

        // (B2) build_qemu_vmvga_android.sh: active_depth-aware rebind, immediate update, con/frontData/scrBase/firstRgb diag, GMR clear log
        assertTrue(
            "build_qemu_vmvga_android.sh must bind with active_depth, call vmvga_console_update immediately, and log con/surface/RGB diagnostics",
            qemuBuildSh.contains("extern void *snapqge_get_console(void) __attribute__((weak));") &&
                qemuBuildSh.contains("s->active_depth ? s->active_depth : 32U") &&
                qemuBuildSh.contains("vmvga_console_update(s->vga.con, 0, 0, (int)s->screen_width, (int)s->screen_height);") &&
                qemuBuildSh.contains("oldData=%p newData=%p con=%p depth=%u") &&
                qemuBuildSh.contains("shadowFirstRgb=0x%06x screenFirstRgb=0x%06x") &&
                qemuBuildSh.contains("con=%p qgeCon=%p conMatch=%u frontData=%p scrBase=%p frontMatch=%u backingValid=%u") &&
                qemuBuildSh.contains("[SNAPVM-VMVGA-GMR] screen_base_clear detached") &&
                !qemuBuildSh.contains("snapvm_count_nonzero_sample")
        )
    }

    @Test
    fun `stderr ahb guard, qge_black on-demand diag hook, and capped d3d9 failure logging are wired`() {
        val repoRoot = resolveRepoRoot()
        val qpm = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/engine/QemuProcessManager.kt").readText()
        val qgeC = File(repoRoot, "scripts/phase2/snapvm_qge.c").readText()
        val qemuBuildSh = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh").readText()

        // (A) Kotlin: stderr watchdog loop must guard recordAutoHealAhbFallback with launchAhbEnabled
        assertTrue(
            "stderr watchdog listener must guard recordAutoHealAhbFallback with launchAhbEnabled",
            qpm.contains("if (launchAhbEnabled) {\n                                            VmRuntimeTunerStore.recordAutoHealAhbFallback") &&
                qpm.contains("source=stderr_watchdog")
        )

        // (B1) snapvm_qge.c: declare weak snapvm_vmvga_on_qge_black and invoke it on sustained_all_black
        assertTrue(
            "snapvm_qge.c must declare weak snapvm_vmvga_on_qge_black and invoke it on sustained_all_black",
            qgeC.contains("extern void snapvm_vmvga_on_qge_black(void) __attribute__((weak));") &&
                qgeC.contains("if (&snapvm_vmvga_on_qge_black != NULL) {\n                    snapvm_vmvga_on_qge_black();\n                }")
        )

        // (B2) build_qemu_vmvga_android.sh: strong atomic snapvm_vmvga_on_qge_black(), phase=qge_black, and D3D9 failure logging
        assertTrue(
            "build_qemu_vmvga_android.sh must export snapvm_vmvga_on_qge_black(), drain phase=qge_black, and wire capped D3D9 failure logs",
            qemuBuildSh.contains("void snapvm_vmvga_on_qge_black(void)") &&
                qemuBuildSh.contains("__atomic_store_n(&snapvm_diag_qge_black_requested, true, __ATOMIC_RELEASE);") &&
                qemuBuildSh.contains("\\\"qge_black\\\"") &&
                qemuBuildSh.contains("d3d9FailStage=%s d3d9FailHr=0x%08x") &&
                qemuBuildSh.contains("static void snapvm_dxvk_log_d3d9_fail(const char *stage, uint32_t sid, int32_t hr)") &&
                qemuBuildSh.contains("void snapvm_vmvga_dxvk_get_d3d9_diag(const char **stage_out, uint32_t *hr_out)") &&
                qemuBuildSh.contains("[SNAPVM-VMVGA-D3D9] fail stage=%s sid=%u hr=0x%08x") &&
                qemuBuildSh.contains("snapvm_dxvk_log_d3d9_fail(operation, surface->sid, result);") &&
                qemuBuildSh.contains("\"create_device_hw\"") &&
                qemuBuildSh.contains("\"create_device_sw\"") &&
                qemuBuildSh.contains("\"create_vs\"") &&
                qemuBuildSh.contains("\"create_ps\"") &&
                qemuBuildSh.contains("\"draw_primitive\"") &&
                qemuBuildSh.contains("\"draw_indexed_primitive\"") &&
                qemuBuildSh.contains("\"upload_video_update\"") &&
                qemuBuildSh.contains("\"upload_level_update_2d\"") &&
                qemuBuildSh.contains("\"upload_buffer_lock\"") &&
                qemuBuildSh.contains("\"upload_buffer_range_lock\"") &&
                qemuBuildSh.contains("\"legacy_present_ensure_rt\"") &&
                qemuBuildSh.contains("\"legacy_present_lock\"") &&
                qemuBuildSh.contains("\"surface_stretch_rect\"") &&
                qemuBuildSh.contains("\"clear_exec\"") &&
                qemuBuildSh.contains("\"gb_query_create\"")
        )
    }

    @Test
    fun `vnc quirk guard, cursor dirty mark, sid zero evict diagnostics, overwrite guard, and qubevm patches are wired`() {
        val repoRoot = resolveRepoRoot()
        val qpm = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/engine/QemuProcessManager.kt").readText()
        val qgeC = File(repoRoot, "scripts/phase2/snapvm_qge.c").readText()
        val qemuBuildSh = File(repoRoot, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        val aeroSrc = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/engine/QemuNextGenGpuAndAeroEngine.kt").readText()

        // (A) Kotlin: VNC fallback quirk guard matching launchAhbEnabled
        assertTrue(
            "onFallbackToVnc must guard recordAutoHealVncFallback against re-persisting when already in VNC fallback",
            qpm.contains("val shouldPersistVncQuirk =") &&
                qpm.contains("if (shouldPersistVncQuirk) {\n                                VmRuntimeTunerStore.recordAutoHealVncFallback") &&
                qpm.contains("Skipping Auto-Heal VNC quirk persistence")
        )

        // (B1) snapvm_qge.c: cursor_define marks full dirty bounds under lock
        val cursorDefineStart = qgeC.indexOf("static void snapqge_dpy_cursor_define(")
        val cursorDefineEnd = qgeC.indexOf("static const DisplayChangeListenerOps", cursorDefineStart)
        val cursorDefineBody = qgeC.substring(cursorDefineStart, cursorDefineEnd)
        assertTrue(
            "snapqge_dpy_cursor_define must mark full dirty bounds inside snapqge_lock()",
            cursorDefineBody.contains("snapqge_lock();") &&
                cursorDefineBody.contains("snapqge_live_surface_locked(dcl)") &&
                cursorDefineBody.contains("snapqge_set_full_dirty_locked(surface_width(ds), surface_height(ds));") &&
                cursorDefineBody.contains("snapqge_unlock();")
        )

        // (B2) build_qemu_vmvga_android.sh: SID/ZERO/EVICT/GB-UPDATE/cpuShadowOnly, overwrite guard, QubeVM cursor/FIFO
        assertTrue(
            "build_qemu_vmvga_android.sh must wire capped SID/ZERO/EVICT/GB-UPDATE/cpuShadowOnly hooks, black-overwrite guard, and QubeVM cursor/FIFO patches",
            qemuBuildSh.contains("static void snapvm_log_sid_transition_fields(") &&
                qemuBuildSh.contains("[SNAPVM-VMVGA-SID] event=bind") &&
                qemuBuildSh.contains("[SNAPVM-VMVGA-SID] event=suppress_black_overwrite") &&
                qemuBuildSh.contains("[SNAPVM-VMVGA-SID] event=cpu_shadow_only") &&
                qemuBuildSh.contains("[SNAPVM-VMVGA-SID] event=gb_update path=2d-cpu") &&
                qemuBuildSh.contains("[SNAPVM-VMVGA-SID] event=gb_update path=3d") &&
                qemuBuildSh.contains("[SNAPVM-VMVGA-ZERO] path=2d") &&
                qemuBuildSh.contains("[SNAPVM-VMVGA-ZERO] path=3d") &&
                qemuBuildSh.contains("[SNAPVM-VMVGA-EVICT]") &&
                qemuBuildSh.contains("vmsvga3d_d3d10_mob_subresource_layout_live(&snap_entry, snap_surf, 0, &snap_mob_layout)") &&
                qemuBuildSh.contains("vmsvga3d_mob_read(s, snap_mob, snap_mob_layout.subresource_offset") &&
                qemuBuildSh.contains("SNAPVM_QUBE_CURSOR_BYPASS3") &&
                qemuBuildSh.contains("SNAPVM_QUBE_RGBA_CURSOR_BYPASS3") &&
                qemuBuildSh.contains("SNAPVM_QUBE_EARLY_FIFO_CAPS")
        )

        // Win7 vmvga.vgpu=9 stays unchanged
        assertTrue(aeroSrc.contains("if (isWin10Or11) 10 else 9"))
    }
}
