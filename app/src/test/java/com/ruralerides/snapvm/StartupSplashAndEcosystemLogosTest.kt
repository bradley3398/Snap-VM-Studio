package com.ruralerides.snapvm

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.engine.AdrenoToolsDriverManager
import com.ruralerides.snapvm.engine.QemuElf16KbInspector
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.SafStorageHelper
import com.ruralerides.snapvm.engine.SnapGpuDriverManager
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapLinuxWorkstationToolsEngine
import com.ruralerides.snapvm.engine.StartupScanStatus
import com.ruralerides.snapvm.engine.StartupSystemScanner
import com.ruralerides.snapvm.engine.TurnipDriverManager
import com.ruralerides.snapvm.engine.VulkanCapabilityProber
import com.ruralerides.snapvm.engine.VulkanDriverManager
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineGraphicsDriverOption
import com.ruralerides.snapvm.ui.components.SnapEcosystemLogoKind
import com.ruralerides.snapvm.ui.components.primaryTintForLogo
import com.ruralerides.snapvm.ui.components.resolveSnapLogoPaletteForTheme
import com.ruralerides.snapvm.ui.theme.OsVisualTheme
import com.ruralerides.snapvm.viewmodel.VmManagerViewModel
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StartupSplashAndEcosystemLogosTest {

    @Test
    fun startupLiveScanner_runsEntirelyOffMainThreadWithRealStages() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val mainThreadName = Looper.getMainLooper().thread.name
        val result = StartupSystemScanner.runLiveScan(ctx)

        assertEquals("Expected all 6 live hardware/engine scan stages", 6, result.stages.size)
        assertTrue(
            "StartupSystemScanner MUST execute all I/O strictly off the main thread",
            result.ranEntirelyOffMainThread
        )
        assertTrue(
            "Every stage must record a worker thread distinct from main thread",
            result.stages.all { it.ranOffMainThread && it.workerThreadName.isNotBlank() && it.workerThreadName != mainThreadName }
        )
        assertTrue(
            "Every stage must end in a terminal PASS or WARN status",
            result.stages.all { it.status == StartupScanStatus.PASS || it.status == StartupScanStatus.WARN }
        )
        assertEquals(
            "passCount + warnCount must equal total stages",
            6,
            result.passCount + result.warnCount
        )
        assertTrue("Non-negative duration expected", result.totalDurationMs >= 0L)
    }

    @Test
    fun coldStartSplashLifecycle_runsOnceAndNeverReplaysOnResumeOrRotation() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = VmManagerViewModel(app)

        assertTrue("Splash should be visible initially on cold start", vm.startupScanState.value.shouldShowSplash)
        assertFalse("Cold-start flag starts false before scan launch", vm.startupScanState.value.hasRunColdStartScan)

        // Trigger cold scan once; repeated calls (e.g. onResume/rotation) must be idempotent no-ops
        vm.startColdStartupScanIfNeeded()
        assertTrue("Cold-start flag latches on first start", vm.startupScanState.value.hasRunColdStartScan)
        vm.startColdStartupScanIfNeeded()

        // Complete transition once
        vm.completeStartupSplashTransition()
        assertFalse("Splash must hide after dismissal", vm.startupScanState.value.shouldShowSplash)
        assertTrue("Cold-start flag stays latched after dismissal", vm.startupScanState.value.hasRunColdStartScan)

        // Simulate resume/rotation calling startColdStartupScanIfNeeded again — must NOT re-show splash
        vm.startColdStartupScanIfNeeded()
        assertFalse("Splash must NEVER replay after cold-start dismissal", vm.startupScanState.value.shouldShowSplash)
    }

    @Test
    fun ecosystemLogos_reactImmediatelyToAllCustomThemes() {
        val allThemes = OsVisualTheme.entries
        val allLogos = SnapEcosystemLogoKind.entries
        assertEquals("All 13 ecosystem logos must be registered", 13, allLogos.size)
        assertTrue("Multiple custom themes must exist", allThemes.size >= 8)

        val palettes = allThemes.associateWith { theme ->
            resolveSnapLogoPaletteForTheme(theme)
        }

        // Verify distinct palettes across themes so switching themes immediately updates icon colors
        val distinctPrimaries = palettes.values.map { it.primary }.toSet()
        assertTrue("Themes must yield distinct logo primary colors", distinctPrimaries.size >= 4)
        assertTrue(
            "Theme catalog must include both dark and light surface palettes",
            palettes.values.any { it.isLightSurface } && palettes.values.any { !it.isLightSurface }
        )

        for ((theme, palette) in palettes) {
            for (logo in allLogos) {
                val tint = primaryTintForLogo(logo, palette)
                assertTrue("Logo $logo under $theme must have visible alpha", tint.alpha > 0.5f)
            }
        }
    }

    @Test
    fun faultyGpuDrivers_areBlockedAndShaderCacheClearsOnSwitch() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tempRoot = Files.createTempDirectory("snapvm_perm_drv_").toFile()
        try {
            // 1. Corrupt ZIP rejected
            val corruptZip = File(tempRoot, "corrupt.zip").apply {
                writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00))
            }
            assertFalse(
                AdrenoToolsDriverManager.importAdrenoToolsZip(
                    tempRoot,
                    corruptZip,
                    VulkanCapabilityProber.GpuFamily.ADRENO_8XX
                ).success
            )
            assertTrue(SnapGpuDriverManager.importDriverZip(tempRoot, corruptZip.inputStream(), "corrupt").isFailure)

            // 2. x86_64 ELF rejected
            val x86So = File(tempRoot, "libvulkan_x86.so").apply {
                writeBytes(buildSyntheticElf(eMachine = 62, pAlign = 0x4000L))
            }
            assertFalse(QemuElf16KbInspector.validateAndroidVulkanDriverSo(x86So).isValid)

            // 3. Desktop Linux glibc ARM64 driver rejected across all 3 managers
            val glibcZip = File(tempRoot, "glibc.zip").apply {
                writeBytes(
                    buildDriverZip(
                        """{"name":"Mesa Turnip v26.0 A8xx","driverVersion":"26.0.0","libraryName":"libvulkan_freedreno.so"}""",
                        "libvulkan_freedreno.so",
                        buildSyntheticElf(eMachine = 183, pAlign = 0x4000L, embeddedAscii = "libc.so.6\u0000")
                    )
                )
            }
            assertFalse(
                AdrenoToolsDriverManager.importAdrenoToolsZip(
                    tempRoot,
                    glibcZip,
                    VulkanCapabilityProber.GpuFamily.ADRENO_8XX
                ).success
            )
            assertTrue(SnapGpuDriverManager.importDriverZip(tempRoot, glibcZip.inputStream(), "glibc").isFailure)
            assertTrue(TurnipDriverManager.importAdrenoToolsZipFile(tempRoot, glibcZip).isFailure)

            // 4. 4 KB unaligned ARM64 driver rejected
            val align4kZip = File(tempRoot, "align4k.zip").apply {
                writeBytes(
                    buildDriverZip(
                        """{"name":"Mesa Turnip v26.0 A8xx 4KB","driverVersion":"26.0.0","libraryName":"libvulkan_freedreno.so"}""",
                        "libvulkan_freedreno.so",
                        buildSyntheticElf(eMachine = 183, pAlign = 0x1000L)
                    )
                )
            }
            assertFalse(
                AdrenoToolsDriverManager.importAdrenoToolsZip(
                    tempRoot,
                    align4kZip,
                    VulkanCapabilityProber.GpuFamily.ADRENO_8XX
                ).success
            )
            assertTrue(SnapGpuDriverManager.importDriverZip(tempRoot, align4kZip.inputStream(), "4k").isFailure)

            // 5. Legacy A7xx blocked on Adreno 830, valid Gen 8 v26.x accepted with TU_DEBUG=sysmem,noconform
            val legacyZip = File(tempRoot, "a7xx.zip").apply {
                writeBytes(
                    buildDriverZip(
                        """{"name":"Mesa Turnip v25.0 A7xx","driverVersion":"25.0.0","libraryName":"libvulkan_freedreno.so"}""",
                        "libvulkan_freedreno.so",
                        buildSyntheticElf(eMachine = 183, pAlign = 0x4000L)
                    )
                )
            }
            assertFalse(
                AdrenoToolsDriverManager.importAdrenoToolsZip(
                    tempRoot,
                    legacyZip,
                    VulkanCapabilityProber.GpuFamily.ADRENO_8XX
                ).success
            )

            val validA830Zip = File(tempRoot, "a830.zip").apply {
                writeBytes(
                    buildDriverZip(
                        """{"name":"Mesa Turnip Gen 8 v26.1 A830","driverVersion":"26.1.0","libraryName":"libvulkan_freedreno.so"}""",
                        "libvulkan_freedreno.so",
                        buildSyntheticElf(eMachine = 183, pAlign = 0x4000L)
                    )
                )
            }
            val imported = SnapGpuDriverManager.importDriverZip(tempRoot, validA830Zip.inputStream(), "a830")
            assertTrue("Valid 16KB Gen 8 Turnip driver must import cleanly", imported.isSuccess)
            val env = SnapGpuDriverManager.buildVulkanBypassEnv(imported.getOrThrow(), nativeBcnEnabled = true)
            assertEquals("sysmem,noconform", env["TU_DEBUG"])

            // 6. Shader cache auto-cleared when switching active Vulkan driver
            val mesaDir = File(ctx.cacheDir, "mesa_shader_cache").apply { mkdirs() }
            val staleFile = File(mesaDir, "old.cache").apply { writeBytes(ByteArray(16)) }
            VulkanDriverManager.setActiveDriverId(ctx, "driver_1")
            staleFile.writeBytes(ByteArray(16))
            assertTrue(staleFile.exists())
            VulkanDriverManager.setActiveDriverId(ctx, "driver_2")
            assertFalse("Stale shader cache must be cleared on driver switch", staleFile.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun wineShaderCacheIsolation_debian12Mirror_safeAppQuoting_andThreadSafeLogs() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tempRoot = Files.createTempDirectory("snapvm_perm_reg_").toFile()
        try {
            val prefixDir = File(tempRoot, "prefix").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }

            // Wine isolated shader cache & user flag precedence
            val cfgTurnip = WineContainerConfig(
                containerId = 1,
                graphicsDriver = WineGraphicsDriverOption.TURNIP_ADRENO,
                dxWrapper = WineDxWrapperOption.DXVK_STANDARD,
                dxvkAsyncEnabled = true,
                customTurnipDriverId = "turnip_a830"
            )
            val cfgVkd3d = cfgTurnip.copy(
                graphicsDriver = WineGraphicsDriverOption.ADRENO_PROPRIETARY_VK,
                dxWrapper = WineDxWrapperOption.VKD3D_PROTON,
                vkd3dConfigMode = "no_upload_hvv",
                customTurnipDriverId = null
            )
            val env1 = cfgTurnip.buildRuntimeEnvironment(mapOf("WINEPREFIX" to prefixDir.absolutePath), cacheDir, tempRoot.absolutePath, prefixDir, tempRoot)
            val env2 = cfgVkd3d.buildRuntimeEnvironment(mapOf("WINEPREFIX" to prefixDir.absolutePath), cacheDir, tempRoot.absolutePath, prefixDir, tempRoot)
            assertNotEquals("MESA_SHADER_CACHE_DIR must isolate across driver/wrapper switches", env1["MESA_SHADER_CACHE_DIR"], env2["MESA_SHADER_CACHE_DIR"])
            assertEquals("1", env1["DXVK_ASYNC"])
            assertEquals("no_upload_hvv", env2["VKD3D_CONFIG"])

            // Debian 12 mirror suite regression
            val deb12Script = SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
                distroId = "debian_12",
                pm = SnapLinuxContainerEngine.PackageManagerKind.APT,
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
            )
            assertTrue("Debian 12 mirror fallback must use bookworm", deb12Script.contains("bookworm"))
            assertFalse("Debian 12 mirror fallback must not hardcode trixie", deb12Script.contains("trixie"))

            // Safe POSIX single-quoting in Linux DesktopAppEntry
            val appEntry = SnapLinuxWorkstationToolsEngine.DesktopAppEntry(
                id = "test_app",
                name = "Test App",
                execRaw = "xfce4-terminal %U",
                iconName = "utilities-terminal",
                categories = listOf("System"),
                isTerminal = true,
                desktopFileRelativePath = "usr/share/applications/test.desktop"
            )
            val cmd = appEntry.buildLaunchCommand(
                extraEnv = mapOf("GOOD_KEY" to "hello \$USER 'world'", "BAD KEY!" to "nope"),
                displayEnv = "127.0.0.1:10"
            )
            assertFalse("Unsafe env key must be dropped", cmd.contains("BAD KEY!"))
            assertTrue("Value must be POSIX single-quoted", cmd.contains("'hello \$USER '\"'\"'world'\"'\"''"))

            // Concurrent QemuProcessManager.appendLog safety
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val pm = QemuProcessManager(ctx, SafStorageHelper(ctx), scope)
                val pool = Executors.newFixedThreadPool(4)
                val latch = CountDownLatch(4)
                val errors = AtomicInteger(0)
                repeat(4) { t ->
                    pool.submit {
                        try {
                            repeat(100) { i -> pm.appendLog("STDOUT", "worker=$t msg=$i") }
                        } catch (_: Throwable) {
                            errors.incrementAndGet()
                        } finally {
                            latch.countDown()
                        }
                    }
                }
                assertTrue(latch.await(10, TimeUnit.SECONDS))
                pool.shutdownNow()
                assertEquals(0, errors.get())
                assertTrue(pm.consoleLogs.value.size <= 400)
            } finally {
                scope.cancel()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun buildSyntheticElf(eMachine: Int, pAlign: Long, embeddedAscii: String = ""): ByteArray {
        val totalSize = 64 + 56 + embeddedAscii.length + 16
        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0x7F); buf.put('E'.code.toByte()); buf.put('L'.code.toByte()); buf.put('F'.code.toByte())
        buf.put(2) // ELF64
        buf.put(1) // Little endian
        buf.put(1) // Version
        buf.position(16)
        buf.putShort(3) // ET_DYN
        buf.putShort(eMachine.toShort())
        buf.putInt(1)
        buf.putLong(0L)
        buf.putLong(64L) // e_phoff
        buf.putLong(0L)
        buf.putInt(0)
        buf.putShort(64)
        buf.putShort(56) // e_phentsize
        buf.putShort(1)  // e_phnum
        buf.position(64)
        buf.putInt(1) // PT_LOAD
        buf.putInt(5)
        buf.putLong(0L); buf.putLong(0L); buf.putLong(0L)
        buf.putLong(0x1000L); buf.putLong(0x1000L)
        buf.putLong(pAlign)
        if (embeddedAscii.isNotEmpty()) {
            buf.put(embeddedAscii.toByteArray(Charsets.US_ASCII))
        }
        return buf.array()
    }

    private fun buildDriverZip(metaJson: String, soName: String, soBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("meta.json"))
            zos.write(metaJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry(soName))
            zos.write(soBytes)
            zos.closeEntry()
        }
        return out.toByteArray()
    }
}
