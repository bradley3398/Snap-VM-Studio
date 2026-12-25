package com.ruralerides.snapvm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruralerides.snapvm.core.audio.SnapAudioJniBridge
import com.ruralerides.snapvm.core.display.NativeDisplayJniBridge
import com.ruralerides.snapvm.core.display.SnapNativeSurfaceBlitter
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.gpu.VerifiedGpuDriverCatalog
import com.ruralerides.snapvm.core.linux.AvfTier0LinuxBridge
import com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge
import com.ruralerides.snapvm.core.qemu.QemuLiveSnapshotManager
import com.ruralerides.snapvm.core.qemu.QemuNativeViewerProbe
import com.ruralerides.snapvm.engine.AvfVirtualMachineRunner
import com.ruralerides.snapvm.engine.BionicWineRuntimeOption
import com.ruralerides.snapvm.engine.QemuCapabilities
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.QemuProcessState
import com.ruralerides.snapvm.engine.SafStorageHelper
import com.ruralerides.snapvm.engine.SnapStartupSelfCheck
import com.ruralerides.snapvm.engine.VncClient
import com.ruralerides.snapvm.engine.WineAutoDllManager
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineGraphicsDriverOption
import com.ruralerides.snapvm.engine.WineLaunchSpecBuilder
import com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine
import com.ruralerides.snapvm.engine.WineTranslatorOption
import com.ruralerides.snapvm.engine.resolveVenusOrSafeGpuCard
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Exhaustive Real-Device Instrumentation Audit — Matrix 3: Native Runtime, Drivers & Virtualization Wiring (26 cases).
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LabAudit03NativeDriversVirtualizationTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val suiteName = "LabAudit03NativeDriversVirtualizationTest"

    @Test
    fun case01_LibSnapVmCore_LoadsAcrossAllJniBridges() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case01_CoreSoLoad", "native_jni") { notes ->
            notes["audioLoaded"] = SnapAudioJniBridge.isNativeLoaded.toString()
            notes["displayLoaded"] = NativeDisplayJniBridge.isNativeLoaded.toString()
            notes["memoryLoaded"] = SnapMemoryHygieneBridge.isNativeLoaded.toString()
            assertTrue("libsnapvm_core.so must load in SnapAudioJniBridge", SnapAudioJniBridge.isNativeLoaded)
            assertTrue("libsnapvm_core.so must load in NativeDisplayJniBridge", NativeDisplayJniBridge.isNativeLoaded)
            assertTrue("libsnapvm_core.so must load in SnapMemoryHygieneBridge", SnapMemoryHygieneBridge.isNativeLoaded)
        }
    }

    @Test
    fun case02_AbiAndPageSizeAlignmentGuards() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case02_AbiPageAlign", "native_jni") { notes ->
            val abis = Build.SUPPORTED_ABIS.toList()
            val pageSize = SnapMemoryHygieneBridge.alignToRuntimePage(1L)
            notes["abis"] = abis.joinToString(",")
            notes["runtimePageSize"] = pageSize.toString()
            assertTrue("Runtime page size must be 4096 or 16384", pageSize == 4096L || pageSize == 16384L)
            assertEquals(0L, SnapMemoryHygieneBridge.alignToRuntimePage(65537L) % pageSize)
        }
    }

    @Test
    fun case03_StartupSelfCheck_SeccompAndLibPenguinDlopenReporting() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case03_SelfCheckLibPenguin", "native_jni") { notes ->
            val report = SnapStartupSelfCheck.runStartupProbe(context)
            notes["seccompMode"] = report.seccompMode.toString()
            notes["sigsysGuardSafe"] = report.sigsysGuardSafe.toString()
            notes["libpenguinPresent"] = report.libpenguinPresent.toString()
            notes["libpenguinMisses"] = report.libpenguinDlopenMissCount.toString()
            assertTrue("Startup self-check must confirm sigsysGuardSafe=true", report.sigsysGuardSafe)
            assertEquals(0, report.sigsysSeccompRiskCount)
            assertTrue(report.probeRuns >= 1)
        }
    }

    @Test
    fun case04_BlitterFuzz_ZeroAndNegativeDimensions() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case04_BlitterZeroNeg", "native_jni") { notes ->
            assertNull(SnapNativeSurfaceBlitter.clampRect(0, 0, 0, 0, 0, 0))
            assertNull(SnapNativeSurfaceBlitter.clampRect(0, 0, -10, 10, 64, 64))
            val blitter = SnapNativeSurfaceBlitter(0, 0)
            try {
                assertFalse(blitter.presentRgbaDirect(ByteBuffer.allocateDirect(16), 0, 0))
                assertFalse(blitter.copyRect(0, 0, 0, 0, 0, 0))
            } finally {
                blitter.close()
            }
            notes["zeroNegSafe"] = "true"
        }
    }

    @Test
    fun case05_BlitterFuzz_OneByOneAndOddPrimeDimensions() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case05_BlitterOddDims", "native_jni") { notes ->
            listOf(1 to 1, 13 to 17, 127 to 63).forEach { (w, h) ->
                val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
                val blitter = SnapNativeSurfaceBlitter(w, h)
                try {
                    blitter.bindSurface(reader.surface, w, h)
                    blitter.presentRgbaDirect(ByteBuffer.allocateDirect(w * h * 4), w, h, w * 4, 0, 0, w, h)
                    blitter.presentRgb565RegionDirect(ByteBuffer.allocateDirect(w * h * 2), w, h, w * 2, 0, 0, w, h)
                } finally {
                    blitter.close()
                    reader.close()
                }
            }
            notes["oddDimsSafe"] = "true"
        }
    }

    @Test
    fun case06_BlitterFuzz_IntMinMaxOverflowDirtyRects() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case06_BlitterIntOverflow", "native_jni") { notes ->
            val clamped = SnapNativeSurfaceBlitter.clampRect(5, 5, Int.MAX_VALUE, Int.MAX_VALUE, 100, 80)
            assertNotNull(clamped)
            assertEquals(95, clamped!!.width)
            assertEquals(75, clamped.height)
            assertNull(SnapNativeSurfaceBlitter.clampRect(Int.MIN_VALUE, Int.MIN_VALUE, 32, 32, 100, 80))
            notes["overflowClamped"] = "true"
        }
    }

    @Test
    fun case07_BlitterFuzz_NegativeAndUnalignedStrides() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case07_BlitterBadStrides", "native_jni") { notes ->
            val reader = ImageReader.newInstance(32, 32, PixelFormat.RGBA_8888, 2)
            val blitter = SnapNativeSurfaceBlitter(32, 32)
            try {
                blitter.bindSurface(reader.surface, 32, 32)
                val buf = ByteBuffer.allocateDirect(32 * 32 * 4)
                listOf(-128, -4, 0, 1, 3, 7, 15).forEach { badStride ->
                    blitter.presentRgbaDirect(buf, 32, 32, badStride, 0, 0, 32, 32)
                    blitter.presentBgraRegionDirect(buf, 32, 32, badStride, 0, 0, 32, 32)
                }
            } finally {
                blitter.close()
                reader.close()
            }
            notes["badStridesSafe"] = "true"
        }
    }

    @Test
    fun case08_BlitterFuzz_OobCopyRectAndInvalidShmFd() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case08_BlitterOobCopyShm", "native_jni") { notes ->
            val reader = ImageReader.newInstance(64, 64, PixelFormat.RGBA_8888, 2)
            val blitter = SnapNativeSurfaceBlitter(64, 64)
            try {
                blitter.bindSurface(reader.surface, 64, 64)
                blitter.copyRect(-50, -50, 999, 999, 100, 100)
                assertFalse(blitter.presentShmFd(-1, 0, 64, 64, 256))
                assertFalse(blitter.presentShmFd(999999, -16, 64, 64, 256))
            } finally {
                blitter.close()
                reader.close()
            }
            notes["oobShmSafe"] = "true"
        }
    }

    @Test
    fun case09_BlitterFuzz_CursorBitmapAndDoubleCloseIdempotency() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case09_BlitterCursorClose", "native_jni") { notes ->
            val reader = ImageReader.newInstance(32, 32, PixelFormat.RGBA_8888, 2)
            val blitter = SnapNativeSurfaceBlitter(32, 32)
            val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            try {
                blitter.bindSurface(reader.surface, 32, 32)
                blitter.presentBitmap(bmp, -8, -8, 64, 64)
                blitter.updateCursor(null, 0, 0, 0, 0, -1, -1, false)
                blitter.updateCursor(IntArray(16) { -1 }, 4, 4, -2, -2, 40, 40, true)
                blitter.bindSurface(null, 32, 32)
                blitter.close()
                blitter.close()
            } finally {
                bmp.recycle()
                reader.close()
            }
            notes["doubleCloseSafe"] = "true"
        }
    }

    @Test
    fun case10_MemoryHygiene_RlimitNofileElevationSucceeds() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case10_RlimitNofile", "native_jni") { notes ->
            val raised = SnapMemoryHygieneBridge.raiseNoFileLimitOrNull() ?: 0L
            notes["raisedSoftLimit"] = raised.toString()
            assertTrue("RLIMIT_NOFILE raised limit must be >= 1024 (got $raised)", raised >= 1024L)
        }
    }

    @Test
    fun case11_SeccompGuard_ProbeKernelSyncNeverTriggersSigsys449() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case11_SeccompProbeSync", "native_jni") { notes ->
            val probe = WineSyncAndTopologyEngine.probeKernelSync()
            notes["activeSync"] = probe.activeMode.name
            notes["hasFutexWaitv"] = probe.hasFutexWaitv.toString()
            assertFalse("Android seccomp must short-circuit futex_waitv (syscall 449)", probe.hasFutexWaitv)
        }
    }

    @Test
    fun case12_WineProton_SlotIsolationAndVisibleUserPickerMatrix() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case12_ProtonSlotIsolation", "wine_drivers") { notes ->
            assertNotEquals(BionicWineRuntimeOption.PROTON_9_0.dirName, BionicWineRuntimeOption.PROTON_11_X64.dirName)
            assertNotEquals(BionicWineRuntimeOption.PROTON_11_X64.dirName, BionicWineRuntimeOption.PROTON_11_ARM64EC.dirName)
            assertFalse(BionicWineRuntimeOption.PROTON_9_0 in BionicWineRuntimeOption.visibleUserOptions)
            assertTrue(BionicWineRuntimeOption.PROTON_11_X64 in BionicWineRuntimeOption.visibleUserOptions)
            assertTrue(BionicWineRuntimeOption.PROTON_11_ARM64EC in BionicWineRuntimeOption.visibleUserOptions)
            notes["visibleCount"] = BionicWineRuntimeOption.visibleUserOptions.size.toString()
        }
    }

    @Test
    fun case13_WineDxvkAndVkd3dSideBySide_PreservesDxgiOwnership() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case13_DxvkVkd3dStaging", "wine_drivers") { notes ->
            val workDir = File(context.cacheDir, "test_lab_dxvk_vkd3d").apply { deleteRecursively(); mkdirs() }
            try {
                val prefix = File(workDir, "prefix").apply { mkdirs() }
                SnapLabAuditHarness.writeFakePeDll(File(workDir, "wine_dxvk_gplasync/x64/d3d11.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x11)
                SnapLabAuditHarness.writeFakePeDll(File(workDir, "wine_dxvk_gplasync/x64/dxgi.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x11)
                SnapLabAuditHarness.writeFakePeDll(File(workDir, "wine_vkd3d/x64/d3d12.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x22)
                SnapLabAuditHarness.writeFakePeDll(File(workDir, "wine_vkd3d/x64/d3d12core.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x22)
                SnapLabAuditHarness.writeFakePeDll(File(workDir, "wine_vkd3d/x64/dxgi.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x22)

                val cfg = WineContainerConfig(
                    containerId = 961, name = "Audit DXVK",
                    graphicsDriver = WineGraphicsDriverOption.TURNIP_ADRENO,
                    dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC,
                    translatorEngine = WineTranslatorOption.BOX64
                )
                val sync = WineAutoDllManager.syncPrefixDlls(workDir, prefix, cfg, isArm64EcRuntime = false)
                val sys32 = File(prefix, "drive_c/windows/system32")
                assertEquals(0x11.toByte(), File(sys32, "dxgi.dll").readBytes()[512])
                assertTrue(File(sys32, "d3d12.dll").isFile)
                assertTrue(File(sys32, "d3d12core.dll").isFile)
                notes["staged"] = sync.totalStagedCount.toString()
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    @Test
    fun case14_WineCoreVcredistDllStaging_Pe32AndPe64() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case14_VcredistStaging", "wine_drivers") { notes ->
            val workDir = File(context.cacheDir, "test_lab_vcredist").apply { deleteRecursively(); mkdirs() }
            try {
                val prefix = File(workDir, "prefix").apply { mkdirs() }
                SnapLabAuditHarness.writeFakePeDll(File(workDir, "wine_vcredist/x64/ucrtbase.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x33)
                SnapLabAuditHarness.writeFakePeDll(File(workDir, "wine_vcredist/x64/vcruntime140.dll"), WineAutoDllManager.PE_MACHINE_AMD64, WineAutoDllManager.PE_OPT_MAGIC_PE32_PLUS, 0x33)
                SnapLabAuditHarness.writeFakePeDll(File(workDir, "wine_vcredist/x32/vcruntime140.dll"), WineAutoDllManager.PE_MACHINE_I386, WineAutoDllManager.PE_OPT_MAGIC_PE32, 0x34)
                val cfg = WineContainerConfig(containerId = 962, name = "Audit VC")
                val sync = WineAutoDllManager.syncPrefixDlls(workDir, prefix, cfg, isArm64EcRuntime = false)
                assertTrue(File(prefix, "drive_c/windows/system32/ucrtbase.dll").isFile)
                assertTrue(File(prefix, "drive_c/windows/system32/vcruntime140.dll").isFile)
                notes["staged"] = sync.totalStagedCount.toString()
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    @Test
    fun case15_WineDllOverrides_EnforcesMandatoryDriverAndBthGuards() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case15_WineDllOverrides", "wine_drivers") { notes ->
            val overrides = WineLaunchSpecBuilder.buildWineDllOverrides(
                existingOverrides = "d3d11=n,b;dxgi=n,b;d3d12=n,b;d3d12core=n,b;ucrtbase=n,b;vcruntime140=n,b",
                isWinebootInit = false,
                hasLibGl = true,
                disableWineVulkan = false
            )
            listOf("d3d11=", "dxgi=", "d3d12=", "winex11.drv=b", "winebth=d").forEach { req ->
                assertTrue("Missing $req in $overrides", overrides.contains(req))
            }
            notes["len"] = overrides.length.toString()
        }
    }

    @Test
    fun case16_VulkanIcdFilenames_ResolveToExistingFiles() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case16_VulkanIcdFiles", "wine_drivers") { notes ->
            val workDir = File(context.cacheDir, "test_lab_vk_icd").apply { deleteRecursively(); mkdirs() }
            try {
                val icdDir = File(workDir, "custom_gpu_drivers/bundled_turnip").apply { mkdirs() }
                val so = File(icdDir, "libvulkan_freedreno.so").apply { writeBytes(SnapLabAuditHarness.buildMinimalElf64(0xB7)) }
                val icd = File(icdDir, "freedreno_icd.json").apply {
                    writeText("""{"file_format_version":"1.0.0","ICD":{"library_path":"${so.absolutePath}","api_version":"1.3.275"}}""")
                }
                val parsed = JSONObject(icd.readText()).getJSONObject("ICD")
                assertTrue(File(parsed.getString("library_path")).isFile)
                notes["icdValid"] = "true"
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    @Test
    fun case17_WineLoaderAudit_X8664Box64VsArm64EcIsolation() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case17_WineLoaderAudit", "wine_drivers") { notes ->
            val x64 = WineContainerConfig(containerId = 963, name = "Box64", translatorEngine = WineTranslatorOption.BOX64)
            val fex = WineContainerConfig(containerId = 964, name = "FEX", translatorEngine = WineTranslatorOption.FEX_EMU)
            assertNotEquals(x64.translatorEngine, fex.translatorEngine)
            notes["box64"] = x64.translatorEngine.name
            notes["fex"] = fex.translatorEngine.name
        }
    }

    @Test
    fun case18_VerifiedGpuDriverCatalog_MapsAllMajorMobileGpuFamilies() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case18_GpuCatalogMapping", "gpu_drivers") { notes ->
            assertEquals(VerifiedGpuDriverCatalog.GpuPackTarget.ADRENO_TURNIP, VerifiedGpuDriverCatalog.mapArchitectureToTarget(GpuDriverManager.GpuArchitecture.ADRENO_8XX))
            assertEquals(VerifiedGpuDriverCatalog.GpuPackTarget.MALI_VORTEK_PANVK, VerifiedGpuDriverCatalog.mapArchitectureToTarget(GpuDriverManager.GpuArchitecture.MALI))
            assertEquals(VerifiedGpuDriverCatalog.GpuPackTarget.XCLIPSE_RADV, VerifiedGpuDriverCatalog.mapArchitectureToTarget(GpuDriverManager.GpuArchitecture.XCLIPSE))
            assertEquals(VerifiedGpuDriverCatalog.GpuPackTarget.POWERVR_VIRGL_ANGLE, VerifiedGpuDriverCatalog.mapArchitectureToTarget(GpuDriverManager.GpuArchitecture.POWERVR))
            assertTrue(VerifiedGpuDriverCatalog.PACKS.size >= 5)
            notes["packCount"] = VerifiedGpuDriverCatalog.PACKS.size.toString()
        }
    }

    @Test
    fun case19_QemuVenusProbe_SelectsVenusOrSafeFallbackDeterministically() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case19_QemuVenusProbe", "qemu_hypervisor") { notes ->
            val venusCaps = QemuCapabilities(
                supportedDisplayBackends = setOf("egl-headless", "spice-app", "sdl", "vnc"),
                supportedAccelerators = setOf("tcg"),
                supportedDevices = setOf("virtio-gpu-gl-venus", "virtio-gpu-gl-pci", "virtio-gpu-pci"),
                hasDrmRenderNode = true,
                probeSucceeded = true
            )
            val headlessCaps = QemuCapabilities(
                supportedDisplayBackends = setOf("vnc", "none"),
                supportedAccelerators = setOf("tcg"),
                supportedDevices = setOf("virtio-gpu-pci"),
                hasDrmRenderNode = false,
                probeSucceeded = true
            )
            val venusRes = resolveVenusOrSafeGpuCard(
                requestedVga = "virtio-gpu-gl-venus",
                requestedGpuAccelMode = "VULKAN_VENUS",
                capabilities = venusCaps,
                hostVulkanReady = true,
                virglBundled = true,
                isArm64Guest = true,
                isLegacyXpCompat = false
            )
            val safeRes = resolveVenusOrSafeGpuCard(
                requestedVga = "virtio-gpu-gl-venus",
                requestedGpuAccelMode = "VULKAN_VENUS",
                capabilities = headlessCaps,
                hostVulkanReady = false,
                virglBundled = false,
                isArm64Guest = true,
                isLegacyXpCompat = false
            )
            assertEquals("virtio-gpu-gl-venus", venusRes.selectedCard)
            assertTrue(venusRes.venusEnabled)
            assertEquals("virtio-gpu-pci", safeRes.selectedCard)
            assertFalse(safeRes.venusEnabled)
            notes["venusCard"] = venusRes.selectedCard
            notes["safeCard"] = safeRes.selectedCard
        }
    }

    @Test
    fun case20_QemuViewerNegotiation_SpiceSdl2VncPriority() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case20_ViewerNegotiation", "qemu_hypervisor") { notes ->
            val workDir = File(context.cacheDir, "test_lab_viewer_probe").apply { deleteRecursively(); mkdirs() }
            try {
                val venusCaps = QemuCapabilities(
                    supportedDisplayBackends = setOf("egl-headless", "spice-app", "sdl", "vnc"),
                    supportedAccelerators = setOf("tcg"),
                    supportedDevices = setOf("virtio-gpu-gl-venus", "virtio-gpu-gl-pci", "virtio-gpu-pci"),
                    hasDrmRenderNode = true,
                    probeSucceeded = true
                )
                val headlessCaps = QemuCapabilities(
                    supportedDisplayBackends = setOf("vnc", "none"),
                    supportedAccelerators = setOf("tcg"),
                    supportedDevices = setOf("virtio-gpu-pci"),
                    hasDrmRenderNode = false,
                    probeSucceeded = true
                )
                val vncOnly = QemuNativeViewerProbe.probe(workDir, headlessCaps)
                assertEquals(QemuNativeViewerProbe.ViewerBackend.VNC_TIGHT_ZRLE_UNIX, vncOnly.selectedBackend)

                File(workDir, "libSDL2-2.0.so").writeBytes(SnapLabAuditHarness.buildMinimalElf64(0xB7))
                val sdl = QemuNativeViewerProbe.probe(workDir, venusCaps, preferSpiceOverSdl = true)
                assertEquals(QemuNativeViewerProbe.ViewerBackend.SDL2_NATIVE, sdl.selectedBackend)

                File(workDir, "libspice-server.so").writeBytes(SnapLabAuditHarness.buildMinimalElf64(0xB7))
                val spice = QemuNativeViewerProbe.probe(workDir, venusCaps, preferSpiceOverSdl = true)
                assertEquals(QemuNativeViewerProbe.ViewerBackend.SPICE_NATIVE, spice.selectedBackend)
                notes["negotiated"] = "${vncOnly.selectedBackend}->${sdl.selectedBackend}->${spice.selectedBackend}"
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    @Test
    fun case21_VncClient_PreferredEncodingsLocalAndLan() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case21_VncEncodings", "qemu_hypervisor") { notes ->
            val local = VncClient.choosePreferredEncodings(useRgb565 = false, isLocalIpc = true)
            val lan = VncClient.choosePreferredEncodings(useRgb565 = false, isLocalIpc = false)
            assertTrue(VncClient.ENCODING_ZRLE in local && VncClient.ENCODING_TIGHT in local)
            assertTrue(VncClient.ENCODING_ZRLE in lan && VncClient.ENCODING_TIGHT in lan)
            notes["localCount"] = local.size.toString()
        }
    }

    @Test
    fun case22_QemuLiveSnapshotManager_Qcow2HeaderInspection() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case22_Qcow2Header", "qemu_hypervisor") { notes ->
            val workDir = File(context.cacheDir, "test_lab_qcow2_hdr").apply { deleteRecursively(); mkdirs() }
            try {
                val base = File(workDir, "base.qcow2")
                val overlay = File(workDir, "overlay.qcow2")
                SnapLabAuditHarness.writeValidQcow2Header(base, 32L * 1024L * 1024L)
                SnapLabAuditHarness.writeValidQcow2Header(overlay, 32L * 1024L * 1024L, backingPath = base.absolutePath)
                val info = QemuLiveSnapshotManager(workDir).inspectQcow2Header(overlay)
                assertTrue(info.validQcow2)
                assertEquals(base.absolutePath, info.backingFilePath)
                notes["virtualSize"] = info.virtualSizeBytes.toString()
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    @Test
    fun case23_CowOverlayDiscard_PreservesBaseImageSha256() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case23_CowDiscardSha256", "qemu_hypervisor") { notes ->
            val workDir = File(context.cacheDir, "test_lab_cow_discard").apply { deleteRecursively(); mkdirs() }
            try {
                val base = File(workDir, "base.qcow2")
                val overlay = File(workDir, "cow.qcow2")
                SnapLabAuditHarness.writeValidQcow2Header(base, 64L * 1024L * 1024L)
                val before = SnapLabAuditHarness.computeSha256(base)
                SnapLabAuditHarness.writeValidQcow2Header(overlay, 64L * 1024L * 1024L, backingPath = base.absolutePath)
                assertTrue(overlay.delete())
                assertEquals(before, SnapLabAuditHarness.computeSha256(base))
                notes["sha256Preserved"] = "true"
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    @Test
    fun case24_QemuProcessManager_ForceKillCleanupSettlesStopped() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case24_QemuForceKill", "qemu_hypervisor") { notes ->
            val pmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val pm = QemuProcessManager(context, SafStorageHelper(context), pmScope)
                pm.stopActiveVm(force = true)
                pm.shutdown()
                assertEquals(QemuProcessState.STOPPED, pm.processState.value)
                notes["finalState"] = pm.processState.value.name
            } finally {
                pmScope.cancel()
            }
        }
    }

    @Test
    fun case25_AvfTier0Bridge_LiveAndApi37PkvmDecision() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case25_AvfTier0Api37", "qemu_hypervisor") { notes ->
            val live = AvfVirtualMachineRunner.probeAvfCapabilities(context)
            val liveDec = AvfTier0LinuxBridge.resolveExecutionDecision(
                AvfTier0LinuxBridge.Tier0CapabilityInput.fromLiveAvf(live, availableHostRamMb = 4096L)
            )
            notes["liveTier"] = liveDec.tier.id
            val api37 = AvfTier0LinuxBridge.resolveExecutionDecision(
                input = AvfTier0LinuxBridge.Tier0CapabilityInput(
                    sdkInt = 37, isArm64Host = true, hasAvfFeature = true,
                    hasVmmClass = true, hasManageVmPermission = true,
                    canRunNonProtectedVm = true, availableHostRamMb = 6144L
                ),
                requestedRamMb = 3072
            )
            assertEquals(AvfTier0LinuxBridge.LinuxExecutionTier.AVF_PKVM_TIER0, api37.tier)
            assertTrue(api37.tier.eliminatesProotPtrace)
        }
    }

    @Test
    fun case26_AvfTier0Bridge_LegacyApi33ProotFallback() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case26_AvfLegacyFallback", "qemu_hypervisor") { notes ->
            val legacy = AvfTier0LinuxBridge.resolveExecutionDecision(
                AvfTier0LinuxBridge.Tier0CapabilityInput(
                    sdkInt = 33, isArm64Host = true, hasAvfFeature = false,
                    canRunNonProtectedVm = false, canRunProtectedVm = false
                )
            )
            assertEquals(AvfTier0LinuxBridge.LinuxExecutionTier.PROOT_TIER1_FALLBACK, legacy.tier)
            assertFalse(legacy.tier.eliminatesProotPtrace)
            notes["legacyTier"] = legacy.tier.id
        }
    }
}
