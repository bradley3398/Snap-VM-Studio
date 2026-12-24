package com.ruralerides.snapvm

import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost
import com.ruralerides.snapvm.core.display.XlorieNativeEngineAdapter
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.gpu.VerifiedGpuDriverCatalog
import com.ruralerides.snapvm.core.qemu.QemuNativeViewerProbe
import com.ruralerides.snapvm.core.runtime.OptionalRuntimePacksRegistry
import com.ruralerides.snapvm.core.wine.WcpComponentManager
import com.ruralerides.snapvm.core.wine.WineArm64EcRoutingPolicy
import com.ruralerides.snapvm.engine.MediaOffloadController
import com.ruralerides.snapvm.engine.QemuCapabilities
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.VncClient
import com.ruralerides.snapvm.engine.resolveVenusOrSafeGpuCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.Deflater

/**
 * Comprehensive verification tests for Wave 1 (Priorities 1–4) and Wave 2:
 * - Play-safe MediaCodec / sandboxed WebView offload (zero `yt-dlp`)
 * - Verified GPU driver packs across Adreno, Mali/Immortalis, Exynos Xclipse, PowerVR/onn. 12.1"
 * - QEMU Venus/Rutabaga probing & safe fallback
 * - Native AAudio lock-free ring buffer backend selection & AudioTrack fallback
 * - Tight/ZRLE encoding negotiation & ZRLE solid/raw tile decoding + SPICE/SDL2 probe
 * - AVF Tier-0 promotion vs PRoot/QEMU fallback
 * - Xlorie ELF64 16 KB alignment check & WinlatorXServer fallback
 * - `.wcp` manifest/archive/SHA-256/zip-slip verification & ARM64EC vs Box64 routing
 * - Optional runtime pack registry (DOSBox-X, 86Box, llama.cpp/LiteRT, Wireless-ADB/Shizuku opt-in)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Wave1AndWave2VerificationTest {

    @Test
    fun mediaOffloadRoutesWebAndLocalWithoutYtDlp() {
        assertTrue(MediaOffloadController.isWebVideoUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(MediaOffloadController.isWebVideoUrl("https://youtu.be/dQw4w9WgXcQ"))
        assertTrue(MediaOffloadController.isLocalMediaPath("/root/SnapShared/demo.mp4"))
        assertTrue(MediaOffloadController.isLocalMediaPath("/root/SnapShared/clip.mkv"))
        assertEquals(
            MediaOffloadController.PlaybackMode.WEB_HARDWARE_WEBVIEW,
            MediaOffloadController.resolvePlaybackMode("https://www.youtube.com/watch?v=abc123", webOffloadToggleOn = true)
        )
        assertEquals(
            MediaOffloadController.PlaybackMode.EXTERNAL_APP,
            MediaOffloadController.resolvePlaybackMode("https://www.youtube.com/watch?v=abc123", webOffloadToggleOn = false)
        )
        assertEquals(
            MediaOffloadController.PlaybackMode.LOCAL_MEDIACODEC,
            MediaOffloadController.resolvePlaybackMode("/root/SnapShared/movie.webm", webOffloadToggleOn = false)
        )

        // Confirm zero yt-dlp / ytdl calls in generated quick codec install scripts & feature packs
        val creatorPack = SnapLinuxHardeningAndProvisionEngine.FEATURE_PACKS
            .firstOrNull { it.id == "creator_media" }
        assertNotNull(creatorPack)
        assertFalse(creatorPack!!.description.contains("yt-dlp", ignoreCase = true))
        assertFalse(creatorPack.aptPackages.any { it.contains("yt-dlp", ignoreCase = true) })
        assertFalse(creatorPack.apkPackages.any { it.contains("yt-dlp", ignoreCase = true) })
        assertFalse(creatorPack.pacmanPackages.any { it.contains("yt-dlp", ignoreCase = true) })
        assertFalse(creatorPack.dnfPackages.any { it.contains("yt-dlp", ignoreCase = true) })

        for (pm in SnapLinuxContainerEngine.PackageManagerKind.entries) {
            val script = SnapLinuxHardeningAndProvisionEngine.generateQuickVideoCodecsInstallScript(pm)
            assertFalse("yt-dlp leaked into ${pm.name} codec script", script.contains("yt-dlp", ignoreCase = true))
        }
    }

    @Test
    fun verifiedGpuDriverPacksMapEveryFamilySafely() {
        val adreno = VerifiedGpuDriverCatalog.selectPacksForRenderer("Adreno (TM) 830").first()
        assertEquals("adreno_turnip_zink_dxvk", adreno.id)
        assertTrue(adreno.forceTurnip)

        val mali = VerifiedGpuDriverCatalog.selectPacksForRenderer("Mali-G715 Immortalis").first()
        assertEquals("mali_vortek_panvk_virgl", mali.id)
        assertFalse(mali.forceTurnip)

        val xclipse = VerifiedGpuDriverCatalog.selectPacksForRenderer("Samsung Xclipse 940").first()
        assertEquals("xclipse_radv_native_zink", xclipse.id)
        assertFalse(xclipse.forceTurnip)

        val powerVr = VerifiedGpuDriverCatalog.selectPacksForRenderer("PowerVR Rogue GE8322 onn 12.1").first()
        assertEquals("powervr_virgl_angle_mediacodec", powerVr.id)
        assertFalse(powerVr.forceLlvmPipe)
        assertFalse(powerVr.forceTurnip)
        assertTrue(powerVr.enableMediaCodecOffload)

        val hwPowerVr = GpuDriverManager.GpuHardwareInfo(
            architecture = GpuDriverManager.GpuArchitecture.POWERVR.name,
            deviceName = "PowerVR GE8322"
        )
        assertEquals("powervr_virgl_angle_mediacodec", VerifiedGpuDriverCatalog.selectRecommendedPack(hwPowerVr).id)
    }

    @Test
    fun qemuVenusProbeAndSafeFallback() {
        val venusCap = QemuCapabilities(
            supportedDisplayBackends = setOf("egl-headless", "vnc"),
            supportedDevices = setOf("virtio-gpu-gl-pci", "virtio-gpu-rutabaga"),
            hasDrmRenderNode = true
        )
        val venusRes = resolveVenusOrSafeGpuCard(
            requestedVga = "virtio-gpu-gl-venus",
            requestedGpuAccelMode = "VULKAN_VENUS",
            capabilities = venusCap,
            hostVulkanReady = true,
            virglBundled = true,
            isArm64Guest = true
        )
        assertTrue(venusRes.venusEnabled)
        assertEquals("virtio-gpu-gl-venus", venusRes.selectedCard)

        val headlessCap = QemuCapabilities(
            supportedDisplayBackends = setOf("vnc"),
            supportedDevices = setOf("virtio-gpu-pci"),
            hasDrmRenderNode = false
        )
        val safe2dRes = resolveVenusOrSafeGpuCard(
            requestedVga = "virtio-gpu-gl-venus",
            requestedGpuAccelMode = "VULKAN_VENUS",
            capabilities = headlessCap,
            hostVulkanReady = false,
            virglBundled = false,
            isArm64Guest = true
        )
        assertFalse(safe2dRes.venusEnabled)
        assertEquals("virtio-gpu-pci", safe2dRes.selectedCard)

        val xpGuardrail = resolveVenusOrSafeGpuCard(
            requestedVga = "virtio-gpu-gl-venus",
            requestedGpuAccelMode = "VULKAN_VENUS",
            capabilities = venusCap,
            hostVulkanReady = true,
            virglBundled = true,
            isArm64Guest = false,
            isLegacyXpCompat = true
        )
        assertEquals("std", xpGuardrail.selectedCard)
    }

    @Test
    fun aAudioBackendSelectionFallsBackOnOlderApi() {
        assertEquals(
            SnapAudioEngine.AudioBackendKind.AAUDIO_EXCLUSIVE,
            SnapAudioRuntimeHost.decidePreferredBackend(sdkInt = 35, nativeLibraryLoaded = true, aAudioAvailable = true)
        )
        assertEquals(
            SnapAudioEngine.AudioBackendKind.AAUDIO_SHARED,
            SnapAudioRuntimeHost.decidePreferredBackend(sdkInt = 28, nativeLibraryLoaded = true, aAudioAvailable = true)
        )
        assertEquals(
            SnapAudioEngine.AudioBackendKind.AUDIOTRACK_LOW_LATENCY,
            SnapAudioRuntimeHost.decidePreferredBackend(sdkInt = 28, nativeLibraryLoaded = false, aAudioAvailable = false)
        )
    }

    @Test
    fun vncTightZrleNegotiationAndSpiceSdlProbe() {
        val localEnc = VncClient.choosePreferredEncodings(useRgb565 = false, isLocalIpc = true, enableExtendedDesktopSize = true)
        assertTrue(localEnc.contains(VncClient.ENCODING_ZRLE))
        assertTrue(localEnc.contains(VncClient.ENCODING_TIGHT))
        assertTrue(localEnc.contains(VncClient.ENCODING_EXTENDED_DESKTOP_SIZE))

        // Verify ZRLE solid-tile decoding for a 4x4 RGB565 tile
        val rgb565Fb = ByteArray(4 * 4 * 2)
        val zrleSolid = byteArrayOf(0x01, 0x34, 0x12) // subencoding=1 (solid), pixel=0x1234 LE
        VncClient.decodeZrleTilesIntoFramebuffer(
            src = zrleSolid,
            rx = 0, ry = 0, rw = 4, rh = 4,
            fbWidth = 4, fbHeight = 4,
            useRgb565 = true,
            rgb565Bytes = rgb565Fb,
            argb32Pixels = IntArray(0)
        )
        assertEquals(0x34.toByte(), rgb565Fb[0])
        assertEquals(0x12.toByte(), rgb565Fb[1])
        assertEquals(0x34.toByte(), rgb565Fb[30])
        assertEquals(0x12.toByte(), rgb565Fb[31])

        // Probe SPICE/SDL2 fallback to Tight/ZRLE Unix-socket VNC on headless QEMU
        val tempDir = Files.createTempDirectory("snapvm_viewer_probe").toFile()
        try {
            File(tempDir, "libspice-server.so").writeBytes(ByteArray(16))
            val headless = QemuCapabilities(supportedDisplayBackends = setOf("vnc"))
            val report = QemuNativeViewerProbe.probe(tempDir, headless)
            assertEquals(QemuNativeViewerProbe.ViewerBackend.VNC_TIGHT_ZRLE_UNIX, report.selectedBackend)
            assertTrue(report.spiceLibraryBundled)
            assertFalse(report.qemuSupportsSpice)

            val fullSpice = QemuCapabilities(supportedDisplayBackends = setOf("spice", "vnc"))
            val spiceReport = QemuNativeViewerProbe.probe(tempDir, fullSpice)
            assertEquals(QemuNativeViewerProbe.ViewerBackend.SPICE_NATIVE, spiceReport.selectedBackend)

            assertTrue(QemuNativeViewerProbe.shouldPromoteAvfTier0(sdkInt = 35, avfSupported = true, gunyahOrKvmAccessible = true))
            assertFalse(QemuNativeViewerProbe.shouldPromoteAvfTier0(sdkInt = 34, avfSupported = true, gunyahOrKvmAccessible = true))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun xlorieElf64AlignmentCheckAndFallback() {
        val tempDir = Files.createTempDirectory("snapvm_xlorie_test").toFile()
        try {
            val missing = XlorieNativeEngineAdapter.probeXlorieOrFallback(tempDir, tempDir, nativeBlitterReady = true)
            assertEquals(XlorieNativeEngineAdapter.X11PresentationBackend.WINLATOR_NATIVE_BLITTER, missing.selectedBackend)

            val xlorieDir = File(tempDir, "runtimes/xlorie").apply { mkdirs() }
            val badSo = File(xlorieDir, XlorieNativeEngineAdapter.XLORIE_SO_NAME)
            badSo.writeBytes(buildMinimalElf64WithLoadAlign(0x1000L)) // 4 KB — MUST reject!
            val rejected = XlorieNativeEngineAdapter.probeXlorieOrFallback(tempDir, tempDir, nativeBlitterReady = false)
            assertEquals(XlorieNativeEngineAdapter.X11PresentationBackend.WINLATOR_JVM_SAFE, rejected.selectedBackend)

            badSo.writeBytes(buildMinimalElf64WithLoadAlign(0x4000L)) // 16 KB — MUST accept!
            val accepted = XlorieNativeEngineAdapter.probeXlorieOrFallback(tempDir, tempDir, nativeBlitterReady = true)
            assertEquals(XlorieNativeEngineAdapter.X11PresentationBackend.XLORIE_DRI3_AHB, accepted.selectedBackend)
            assertTrue(accepted.dri3PresentSupported)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun wcpManifestValidationAndArm64EcRouting() {
        val manifestJson = """
            {
              "type": "Wine",
              "versionName": "Proton-9.0-ARM64EC",
              "versionCode": 42,
              "description": "Bionic ARM64EC Wine runtime",
              "arm64ec": true
            }
        """.trimIndent()
        val parsed = WcpComponentManager.parseProfileJson(manifestJson).getOrThrow()
        assertEquals(WcpComponentManager.WcpComponentType.WINE_PROTON_ARM64EC, parsed.type)
        assertTrue(parsed.isArm64Ec)
        assertEquals("Proton-9.0-ARM64EC", parsed.versionName)

        assertTrue(WcpComponentManager.isSafeArchiveEntryPath("bin/wine"))
        assertFalse(WcpComponentManager.isSafeArchiveEntryPath("../../evil.so"))
        assertFalse(WcpComponentManager.isSafeArchiveEntryPath("/etc/passwd"))

        val tempDir = Files.createTempDirectory("snapvm_wcp_test").toFile()
        try {
            val zstWcp = File(tempDir, "proton-arm64ec.wcp")
            zstWcp.writeBytes(byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte()) + ByteArray(32))
            val valid = WcpComponentManager.validateArchive(zstWcp, profileJsonOverride = manifestJson)
            assertTrue(valid.valid)
            assertEquals("tar.zst", valid.format)

            val badSha = WcpComponentManager.validateArchive(zstWcp, expectedSha256Hex = "0".repeat(64))
            assertFalse(badSha.valid)
        } finally {
            tempDir.deleteRecursively()
        }

        val flagship = WineArm64EcRoutingPolicy.selectExecutionPath(
            is64BitWindowsApp = true,
            isLegacyApp = false,
            hostRamMb = 12288,
            arm64EcPackInstalled = true,
            fexCorePackInstalled = true
        )
        assertEquals(WineArm64EcRoutingPolicy.WineTranslatorPath.BIONIC_ARM64EC_FEXCORE, flagship.path)

        val legacy32 = WineArm64EcRoutingPolicy.selectExecutionPath(
            is64BitWindowsApp = false,
            isLegacyApp = true,
            hostRamMb = 12288,
            arm64EcPackInstalled = true,
            fexCorePackInstalled = true
        )
        assertEquals(WineArm64EcRoutingPolicy.WineTranslatorPath.BOX64_DYNAREC, legacy32.path)

        val budgetRam = WineArm64EcRoutingPolicy.selectExecutionPath(
            is64BitWindowsApp = true,
            isLegacyApp = false,
            hostRamMb = 4096,
            arm64EcPackInstalled = true,
            fexCorePackInstalled = true
        )
        assertEquals(WineArm64EcRoutingPolicy.WineTranslatorPath.BOX64_DYNAREC, budgetRam.path)
    }

    @Test
    fun optionalRuntimePacksAndNonProotFallback() {
        val ids = OptionalRuntimePacksRegistry.OPTIONAL_PACKS.map { it.id }.toSet()
        assertTrue(ids.contains("dosbox_x_retro"))
        assertTrue(ids.contains("box86_retro_pc"))
        assertTrue(ids.contains("llama_cpp_arm64"))
        assertTrue(ids.contains("litert_npu_runner"))

        val defaultAccel = OptionalRuntimePacksRegistry.resolveAcceleratorMode(
            requestedMode = OptionalRuntimePacksRegistry.NonProotAcceleratorMode.SHIZUKU_OPT_IN,
            userOptedIn = false,
            wirelessAdbPairedAndAlive = false,
            shizukuBinderReady = true
        )
        assertEquals(OptionalRuntimePacksRegistry.NonProotAcceleratorMode.PROOT_DEFAULT, defaultAccel.activeMode)

        val shizukuFallback = OptionalRuntimePacksRegistry.resolveAcceleratorMode(
            requestedMode = OptionalRuntimePacksRegistry.NonProotAcceleratorMode.SHIZUKU_OPT_IN,
            userOptedIn = true,
            wirelessAdbPairedAndAlive = false,
            shizukuBinderReady = false
        )
        assertEquals(OptionalRuntimePacksRegistry.NonProotAcceleratorMode.PROOT_DEFAULT, shizukuFallback.activeMode)
        assertTrue(shizukuFallback.fallbackToProot)

        val adbActive = OptionalRuntimePacksRegistry.resolveAcceleratorMode(
            requestedMode = OptionalRuntimePacksRegistry.NonProotAcceleratorMode.WIRELESS_ADB_OPT_IN,
            userOptedIn = true,
            wirelessAdbPairedAndAlive = true,
            shizukuBinderReady = false
        )
        assertEquals(OptionalRuntimePacksRegistry.NonProotAcceleratorMode.WIRELESS_ADB_OPT_IN, adbActive.activeMode)

        val tempDir = Files.createTempDirectory("snapvm_ai_packs").toFile()
        try {
            assertEquals("Ollama (http://127.0.0.1:11434)", OptionalRuntimePacksRegistry.selectLocalAiBackend(tempDir, true, true))
            val llama = File(tempDir, "runtimes/ai/llama_cpp/llama-cli").apply { parentFile?.mkdirs() }
            llama.writeBytes(ByteArray(8))
            assertEquals("llama.cpp (vulkan)", OptionalRuntimePacksRegistry.selectLocalAiBackend(tempDir, true, true))
            assertEquals("llama.cpp (arm64-dotprod-i8mm)", OptionalRuntimePacksRegistry.selectLocalAiBackend(tempDir, true, false))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun buildMinimalElf64WithLoadAlign(alignBytes: Long): ByteArray {
        val buf = ByteBuffer.allocate(64 + 56).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0, 0x7F.toByte())
        buf.put(1, 'E'.code.toByte())
        buf.put(2, 'L'.code.toByte())
        buf.put(3, 'F'.code.toByte())
        buf.put(4, 2.toByte()) // ELF64
        buf.put(5, 1.toByte()) // Little-endian
        buf.putLong(32, 64L)   // e_phoff = 64
        buf.putShort(54, 56)   // e_phentsize = 56
        buf.putShort(56, 1)    // e_phnum = 1
        // PT_LOAD program header at offset 64
        buf.putInt(64, 1)      // p_type = PT_LOAD
        buf.putLong(64 + 48, alignBytes) // p_align
        return buf.array()
    }
}
