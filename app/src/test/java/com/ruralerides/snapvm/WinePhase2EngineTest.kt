package com.ruralerides.snapvm

import com.github.luben.zstd.ZstdOutputStream
import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.core.display.SnapDisplayHost
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.input.SnapGamepadXInputBridge
import com.ruralerides.snapvm.core.storage.ContainerStorageManager
import com.ruralerides.snapvm.core.thermal.SnapThermalGovernor
import com.ruralerides.snapvm.core.wine.WinePrefixBootstrapper
import com.ruralerides.snapvm.core.wine.WineProfileEngine
import com.ruralerides.snapvm.core.wine.WineRuntimeManager
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Unmocked Phase 2 Inside-Wine Engine Verification Suite (`WinePhase2EngineTest`).
 *
 * Validates real binary header parsing, `.wcp`/`.tar.zst` and `.zip` security gates,
 * FEX DiskCache atomic LRU pruning, Native Wayland vs X11 fallback switching,
 * granular per-app FEXCore TSO/x87/Oryon/Sync/Affinity profiles, dynamic sysfs cluster
 * probing, and zero-config deduplicated prefix bootstrapping wired into Phase 1 backbone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WinePhase2EngineTest {

    private fun buildElfBytes(elfClass: Int, eMachine: Int): ByteArray {
        val data = ByteArray(64)
        data[0] = 0x7F
        data[1] = 'E'.code.toByte()
        data[2] = 'L'.code.toByte()
        data[3] = 'F'.code.toByte()
        data[4] = elfClass.toByte() // 2 = ELFCLASS64, 1 = ELFCLASS32
        data[5] = 1 // ELFDATA2LSB
        data[6] = 1 // EV_CURRENT
        data[18] = (eMachine and 0xFF).toByte()
        data[19] = ((eMachine ushr 8) and 0xFF).toByte()
        return data
    }

    private fun buildPeBytes(machineType: Int): ByteArray {
        val data = ByteArray(128)
        data[0] = 'M'.code.toByte()
        data[1] = 'Z'.code.toByte()
        val peOffset = 0x40
        data[60] = (peOffset and 0xFF).toByte()
        data[61] = ((peOffset ushr 8) and 0xFF).toByte()
        data[peOffset] = 'P'.code.toByte()
        data[peOffset + 1] = 'E'.code.toByte()
        data[peOffset + 2] = 0
        data[peOffset + 3] = 0
        data[peOffset + 4] = (machineType and 0xFF).toByte()
        data[peOffset + 5] = ((machineType ushr 8) and 0xFF).toByte()
        return data
    }

    private fun writeWcpTarZst(destFile: File, entries: Map<String, ByteArray>) {
        FileOutputStream(destFile).use { fos ->
            ZstdOutputStream(fos).use { zstOut ->
                TarArchiveOutputStream(zstOut).use { tarOut ->
                    tarOut.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                    entries.forEach { (name, bytes) ->
                        val entry = TarArchiveEntry(name).apply {
                            size = bytes.size.toLong()
                            mode = 0b111101101 // 0755
                        }
                        tarOut.putArchiveEntry(entry)
                        tarOut.write(bytes)
                        tarOut.closeArchiveEntry()
                    }
                    tarOut.finish()
                }
            }
        }
    }

    private fun createZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun createSyntheticCpuSysfs(root: File): File {
        val cpuRoot = File(root, "sysfs_cpu").apply { mkdirs() }
        val freqs = mapOf(
            0 to 1_800_000L, // Efficiency
            1 to 1_800_000L,
            2 to 1_800_000L,
            3 to 1_800_000L,
            4 to 2_800_000L, // Performance
            5 to 2_800_000L,
            6 to 2_800_000L,
            7 to 3_300_000L  // Prime
        )
        freqs.forEach { (id, khz) ->
            val cpufreqDir = File(cpuRoot, "cpu$id/cpufreq").apply { mkdirs() }
            File(cpufreqDir, "cpuinfo_max_freq").writeText("$khz\n")
        }
        return cpuRoot
    }

    @Test
    fun installValidProtonArm64EcWcpTarZstAndVerifyFexCorePlusWowBox64Fallback() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase2_rt_test").toFile()
        try {
            val storage = ContainerStorageManager(tmpRoot)
            val runtimeMgr = WineRuntimeManager(tmpRoot, storage)

            val arm64Elf = buildElfBytes(elfClass = 2, eMachine = 0x00B7)
            val fexArm64EcDll = buildPeBytes(WineRuntimeManager.PE_MACHINE_ARM64EC)
            val wowBox64Dll = buildPeBytes(WineRuntimeManager.PE_MACHINE_ARM64)
            val profileMeta = """
                {
                  "name": "Bionic Proton 11.0-1 ARM64EC",
                  "versionName": "11.0-1-arm64ec",
                  "type": "proton-bionic",
                  "arch": "arm64ec"
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)

            val wcpFile = File(tmpRoot, "proton-11.0-1-arm64ec.wcp")
            writeWcpTarZst(
                wcpFile,
                linkedMapOf(
                    "profile.json" to profileMeta,
                    "bin/wine" to arm64Elf,
                    "bin/wineserver" to arm64Elf,
                    "lib/wine/aarch64-unix/libarm64ecfex.so" to arm64Elf,
                    "lib/wine/aarch64-unix/libwow64fex.so" to arm64Elf,
                    "lib/wine/aarch64-unix/libbox64.so" to arm64Elf,
                    "lib/wine/aarch64-windows/libarm64ecfex.dll" to fexArm64EcDll,
                    "lib/wine/aarch64-windows/wowbox64.dll" to wowBox64Dll
                )
            )

            val res = runtimeMgr.installRuntimePackageFile(wcpFile)
            assertTrue("Expected valid ARM64EC .wcp install to succeed: ${res.error}", res.success)
            val rt = res.runtime
            assertNotNull(rt)
            assertTrue(rt!!.isBionicProton)
            assertTrue(rt.isArm64Ec)
            assertTrue(rt.hasCompleteFexArm64EcPair)
            assertTrue(rt.hasFexWow64Companion)
            assertTrue(rt.hasWowBox64Fallback)
            assertEquals(5, rt.verifiedArm64ElfCount)
            assertNotNull(storage.getBaseLayer(rt.baseLayerId))

            // 64-bit default uses FEXCore ARM64EC with native ARM64 unixcall library paths
            val env64 = runtimeMgr.buildFexRuntimeEnvironment(rt, is32BitWorkload = false)
            assertEquals("1", env64["FEX_RPMALLOC_ONDEMAND"])
            assertEquals("rpmalloc", env64["FEX_ALLOCATOR"])
            assertEquals("256", env64["FEX_CODEBUFFERSIZE"])
            assertEquals("libarm64ecfex.dll", env64["HODLL64"])
            assertEquals("libwow64fex.dll", env64["HODLL"])
            assertEquals("aarch64", env64["SNAPVM_WINE_UNIXCALL_ARCH"])
            assertEquals("1", env64["SNAPVM_NATIVE_ARM64_VULKAN_AUDIO"])
            assertTrue(env64["WINE_UNIX_LIB_PATH"].orEmpty().contains("aarch64-unix"))

            // 32-bit default uses FEXCore WoW64; 32-bit with WowBox64 fallback selects wowbox64.dll
            val env32Fex = runtimeMgr.buildFexRuntimeEnvironment(rt, is32BitWorkload = true)
            assertEquals("fexcore_wow64", env32Fex["SNAPVM_WINE_TRANSLATOR_MODE"])

            val env32Box = runtimeMgr.buildFexRuntimeEnvironment(
                runtime = rt,
                fexConfig = WineRuntimeManager.FexRuntimeConfig(preferWowBox64For32Bit = true),
                is32BitWorkload = true
            )
            assertEquals("wowbox64_fallback", env32Box["SNAPVM_WINE_TRANSLATOR_MODE"])
            assertEquals("wowbox64.dll", env32Box["HODLL"])
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun rejectsZipSlipUnixAndWindowsTraversalAndNonArm64ElfBinaries() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase2_sec_test").toFile()
        try {
            val runtimeMgr = WineRuntimeManager(tmpRoot)
            val arm64Elf = buildElfBytes(elfClass = 2, eMachine = 0x00B7)
            val x8664Elf = buildElfBytes(elfClass = 2, eMachine = 0x003E)

            // 1. Unix Zip-Slip
            val unixSlipZip = createZipBytes(mapOf("../escape.so" to arm64Elf))
            val unixRes = runtimeMgr.installRuntimePackageStream(unixSlipZip.inputStream(), "slip_unix.zip")
            assertFalse("Unix ../ Zip-Slip must be blocked", unixRes.success)
            assertTrue(unixRes.error.orEmpty().contains("Zip-Slip", ignoreCase = true))

            // 2. Windows backslash Zip-Slip
            val winSlipZip = createZipBytes(mapOf("..\\..\\escape.so" to arm64Elf))
            val winRes = runtimeMgr.installRuntimePackageStream(winSlipZip.inputStream(), "slip_win.zip")
            assertFalse("Windows ..\\ Zip-Slip must be blocked", winRes.success)
            assertTrue(winRes.error.orEmpty().contains("Zip-Slip", ignoreCase = true))

            // 3. Non-ARM64 (x86_64) ELF rejection
            val badElfZip = createZipBytes(mapOf("lib/wine/aarch64-unix/libarm64ecfex.so" to x8664Elf))
            val badElfRes = runtimeMgr.installRuntimePackageStream(badElfZip.inputStream(), "bad_arch.zip")
            assertFalse("x86_64 ELF must be rejected", badElfRes.success)
            assertTrue(badElfRes.error.orEmpty().contains("EM_AARCH64", ignoreCase = true))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun fexDiskCacheCapPersistenceAndAtomicLruPruning() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase2_cache_test").toFile()
        try {
            val mgr = WineRuntimeManager(tmpRoot)
            // Verify clamping into 1–4 GB range (1024..4096 MB)
            val clampedLow = mgr.updateFexConfig(WineRuntimeManager.FexRuntimeConfig(diskCacheCapMb = 256))
            assertEquals(1024, clampedLow.diskCacheCapMb)
            val clampedHigh = mgr.updateFexConfig(WineRuntimeManager.FexRuntimeConfig(diskCacheCapMb = 8192))
            assertEquals(4096, clampedHigh.diskCacheCapMb)

            // Persist valid 3 GB cap and verify fresh instance reloads it
            mgr.updateFexConfig(WineRuntimeManager.FexRuntimeConfig(diskCacheCapMb = 3072, codeBufferSizeMb = 512))
            val reloaded = WineRuntimeManager(tmpRoot)
            assertEquals(3072, reloaded.state.value.fexConfig.diskCacheCapMb)
            assertEquals(512, reloaded.state.value.fexConfig.codeBufferSizeMb)

            // Populate 5 real 10 KiB cache files with staggered modification timestamps
            val cacheDir = reloaded.getFexDiskCacheDir()
            val payload = ByteArray(10 * 1024) { 0x5A }
            val baseTime = 1_700_000_000_000L
            val files = (1..5).map { idx ->
                File(cacheDir, "fex_block_$idx.bin").apply {
                    writeBytes(payload)
                    setLastModified(baseTime + idx * 60_000L)
                }
            }
            assertEquals(50L * 1024L, reloaded.measureFexDiskCacheBytes())

            // Prune down to 25 KiB cap -> oldest 3 files (1, 2, 3) removed, newest 2 (4, 5) kept
            val prune = reloaded.pruneFexDiskCacheLru(capBytesOverride = 25L * 1024L)
            assertEquals(50L * 1024L, prune.beforeBytes)
            assertEquals(20L * 1024L, prune.afterBytes)
            assertEquals(3, prune.prunedFilesCount)
            assertEquals(30L * 1024L, prune.freedBytes)
            assertFalse(files[0].exists())
            assertFalse(files[1].exists())
            assertFalse(files[2].exists())
            assertTrue(files[3].exists())
            assertTrue(files[4].exists())
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun waylandDefaultAndOneTapX11XlorieFallbackToggle() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase2_disp_test").toFile()
        try {
            val profileEngine = WineProfileEngine(tmpRoot)
            val displayHost = SnapDisplayHost(tmpRoot, displayNumber = 0)
            val gpuMgr = GpuDriverManager(tmpRoot)
            val prefixDir = File(tmpRoot, "prefix_disp").apply { mkdirs() }
            val sysfs = createSyntheticCpuSysfs(tmpRoot)

            // Default container setting MUST be Native Wayland (winewayland.drv)
            val defaultSettings = profileEngine.loadContainerSettings("ctr_1")
            assertEquals(WineProfileEngine.WineDisplayDriverMode.WAYLAND, defaultSettings.displayDriverMode)

            val profile = profileEngine.loadOrDefaultAppProfile("ctr_1", "eldenring.exe")
            val waylandResolved = profileEngine.buildProfileEnvironment(
                containerId = "ctr_1",
                prefixDir = prefixDir,
                profile = profile,
                displayHost = displayHost,
                gpuDriverManager = gpuMgr,
                cpuSysfsRoot = sysfs
            )
            assertEquals(WineProfileEngine.WineDisplayDriverMode.WAYLAND, waylandResolved.effectiveDisplayMode)
            assertEquals("wayland", waylandResolved.env["WINE_GRAPHICS_DRIVER"])
            assertEquals("winewayland.drv", waylandResolved.env["SNAPVM_WINE_DISPLAY_DRV"])
            assertEquals("wayland-0", waylandResolved.env["WAYLAND_DISPLAY"])
            assertNull("DISPLAY must be cleared in Wayland mode", waylandResolved.env["DISPLAY"])

            // One-tap toggle to Xlorie/X11 fallback for legacy apps
            profileEngine.setContainerDisplayDriver("ctr_1", WineProfileEngine.WineDisplayDriverMode.X11_XLORIE)
            val x11Resolved = profileEngine.buildProfileEnvironment(
                containerId = "ctr_1",
                prefixDir = prefixDir,
                profile = profile,
                displayHost = displayHost,
                gpuDriverManager = gpuMgr,
                cpuSysfsRoot = sysfs
            )
            assertEquals(WineProfileEngine.WineDisplayDriverMode.X11_XLORIE, x11Resolved.effectiveDisplayMode)
            assertEquals("x11", x11Resolved.env["WINE_GRAPHICS_DRIVER"])
            assertEquals("winex11.drv", x11Resolved.env["SNAPVM_WINE_DISPLAY_DRV"])
            assertEquals(":0", x11Resolved.env["DISPLAY"])
            assertNull("WAYLAND_DISPLAY must be cleared in X11 fallback mode", x11Resolved.env["WAYLAND_DISPLAY"])
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun perAppFexProfilePersistenceEnvSyncFallbackAndDynamicCpuAffinity() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase2_prof_test").toFile()
        try {
            val engine = WineProfileEngine(tmpRoot)
            val displayHost = SnapDisplayHost(tmpRoot)
            val gpuMgr = GpuDriverManager(tmpRoot)
            val prefixDir = File(tmpRoot, "prefix_prof").apply { mkdirs() }
            val sysfs = createSyntheticCpuSysfs(tmpRoot)

            // Verify real sysfs Prime / Performance / Efficiency cluster detection
            val topo = engine.probeCpuTopology(sysfs)
            assertEquals(listOf(0, 1, 2, 3), topo.efficiencyCoreIds)
            assertEquals(listOf(4, 5, 6), topo.performanceCoreIds)
            assertEquals(listOf(7), topo.primeCoreIds)

            val primePerfAff = engine.computeCpuAffinity(WineProfileEngine.CpuAffinityMode.AUTO_PRIME_PERF, topo)
            assertEquals("0xf0", primePerfAff.hexMask)
            assertEquals("4-7", primePerfAff.coreListSpec)
            assertEquals(listOf("taskset", "0xf0"), primePerfAff.tasksetPrefix)

            val primeOnlyAff = engine.computeCpuAffinity(WineProfileEngine.CpuAffinityMode.PRIME_ONLY, topo)
            assertEquals("0x80", primeOnlyAff.hexMask)
            assertEquals("7", primeOnlyAff.coreListSpec)

            // Save granular per-app profile and reload from disk
            val customProfile = WineProfileEngine.PerAppWineFexProfile(
                executableKey = "Cyberpunk2077.exe",
                displayName = "Cyberpunk 2077",
                fexTsoEnabled = true,
                fexVectorTsoEnabled = true,
                fexMemcpySetTsoEnabled = true,
                fexHalfBarrierTsoEnabled = false,
                fexX87ReducedPrecision = true,
                fexMultiblock = true,
                fexSmcChecks = WineProfileEngine.FexSmcChecksMode.NONE,
                fexEnableX87Fip = true,
                qualcommOryonRngWorkaround = true,
                syncMode = WineProfileEngine.WineSyncMode.NTSYNC,
                wineFastYield = true,
                cpuAffinityMode = WineProfileEngine.CpuAffinityMode.AUTO_PRIME_PERF
            )
            engine.saveAppProfile("ctr_cp", customProfile)
            val reloaded = engine.loadAppProfile("ctr_cp", "C:\\Games\\Cyberpunk2077.exe")
            assertNotNull(reloaded)
            assertEquals("cyberpunk2077.exe", reloaded!!.executableKey)
            assertTrue(reloaded.fexVectorTsoEnabled)
            assertTrue(reloaded.fexMemcpySetTsoEnabled)
            assertFalse(reloaded.fexHalfBarrierTsoEnabled)
            assertTrue(reloaded.fexEnableX87Fip)
            assertTrue(reloaded.qualcommOryonRngWorkaround)
            assertEquals(WineProfileEngine.FexSmcChecksMode.NONE, reloaded.fexSmcChecks)

            val adreno830 = GpuDriverManager.GpuHardwareInfo(
                deviceName = "Adreno (TM) 830",
                architecture = GpuDriverManager.GpuArchitecture.ADRENO_8XX.name,
                adrenoModelNumber = 830,
                isSamsungOneUi = true
            )
            val quirks830 = gpuMgr.computeRecommendedQuirks(adreno830)
            val thermalWarm = SnapThermalGovernor.ThermalGovernorState(
                tier = SnapThermalGovernor.ThermalTier.ELEVATED,
                recommendedShaderThreads = 2,
                recommendedFpsCap = 45
            )

            // Case A: /dev/ntsync absent -> graceful fallback to FSync
            val missingNtsync = File(tmpRoot, "no_ntsync")
            val envFallback = engine.buildProfileEnvironment(
                containerId = "ctr_cp",
                prefixDir = prefixDir,
                profile = reloaded,
                displayHost = displayHost,
                gpuDriverManager = gpuMgr,
                thermalState = thermalWarm,
                gpuHardwareOverride = adreno830,
                gpuQuirksOverride = quirks830,
                cpuSysfsRoot = sysfs,
                ntsyncDeviceFile = missingNtsync
            )
            assertTrue(envFallback.ntsyncFellBackToFsync)
            assertEquals(WineProfileEngine.WineSyncMode.FSYNC, envFallback.effectiveSyncMode)
            assertEquals("1", envFallback.env["WINEFSYNC"])
            assertEquals("0", envFallback.env["WINENTSYNC"])
            assertEquals("1", envFallback.env["FEX_TSOENABLED"])
            assertEquals("1", envFallback.env["FEX_VECTORTSOENABLED"])
            assertEquals("1", envFallback.env["FEX_MEMCPYSETTSOENABLED"])
            assertEquals("0", envFallback.env["FEX_HALFBARRIERTSOENABLED"])
            assertEquals("1", envFallback.env["FEX_X87REDUCEDPRECISION"])
            assertEquals("1", envFallback.env["FEX_MULTIBLOCK"])
            assertEquals("none", envFallback.env["FEX_SMCCHECKS"])
            assertEquals("enablex87fip", envFallback.env["FEX_JITFEATURES"])
            assertEquals("1", envFallback.env["FEX_DISABLE_RNDR"])
            assertEquals("1", envFallback.env["WINE_FAST_YIELD"])
            assertEquals("0xf0", envFallback.env["SNAPVM_CPU_AFFINITY_MASK"])
            assertEquals("1", envFallback.env["DXVK_STATE_CACHE"])
            assertEquals("1", envFallback.env["DXVK_GPLASYNCCACHE"])
            assertTrue(envFallback.env["VKD3D_SHADER_CACHE_PATH"].orEmpty().endsWith("shader_cache/vkd3d"))
            assertEquals("2", envFallback.env["DXVK_NUM_COMPILER_THREADS"])
            assertEquals("2", envFallback.env["VKD3D_WORKER_THREADS"])
            assertEquals("45", envFallback.env["DXVK_FRAME_RATE"])
            assertEquals("sysmem", envFallback.env["TU_DEBUG"])
            assertEquals("enable_tp_ubwc_flag_hint=1", envFallback.env["FD_DEV_FEATURES"])

            // Case B: /dev/ntsync present -> native WINENTSYNC=1
            val presentNtsync = File(tmpRoot, "dev_ntsync").apply { writeText("ntsync") }
            val envNtsync = engine.buildProfileEnvironment(
                containerId = "ctr_cp",
                prefixDir = prefixDir,
                profile = reloaded,
                displayHost = displayHost,
                gpuDriverManager = gpuMgr,
                cpuSysfsRoot = sysfs,
                ntsyncDeviceFile = presentNtsync
            )
            assertFalse(envNtsync.ntsyncFellBackToFsync)
            assertEquals(WineProfileEngine.WineSyncMode.NTSYNC, envNtsync.effectiveSyncMode)
            assertEquals("1", envNtsync.env["WINENTSYNC"])
            assertEquals("0", envNtsync.env["WINEFSYNC"])
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun zeroConfigPrefixBootstrapperOverlayDeduplicationAudioAndGamepadIntegration() {
        val tmpRoot = Files.createTempDirectory("snapvm_phase2_boot_test").toFile()
        try {
            val storage = ContainerStorageManager(tmpRoot)
            val runtimeMgr = WineRuntimeManager(tmpRoot, storage)
            val profileEngine = WineProfileEngine(tmpRoot)
            val bootstrapper = WinePrefixBootstrapper(tmpRoot, storage, runtimeMgr, profileEngine)
            val displayHost = SnapDisplayHost(tmpRoot)
            val audioEngine = SnapAudioEngine(tmpRoot)
            val gpuMgr = GpuDriverManager(tmpRoot)
            val gamepadBridge = SnapGamepadXInputBridge()
            val sysfs = createSyntheticCpuSysfs(tmpRoot)

            // Connect a real gamepad slot so launch spec reflects live XInput bridge state
            val slot = gamepadBridge.registerDevice(deviceId = 42, deviceName = "Xbox Series X Controller")
            assertEquals(0, slot)

            val prefixA = bootstrapper.provisionPrefix(
                containerId = "game_alpha",
                displayName = "Alpha Prefix",
                existingCustomOverrides = "d3d11=n;custom_mod=n,b"
            )
            val prefixB = bootstrapper.provisionPrefix(
                containerId = "game_beta",
                displayName = "Beta Prefix"
            )
            // Both prefixes share the exact same deduplicated read-only base layer
            assertEquals(prefixA.baseLayerId, prefixB.baseLayerId)
            assertTrue(File(prefixA.prefixDir, "drive_c/windows/system32").isDirectory)
            assertTrue(File(prefixA.prefixDir, "drive_c/windows/Fonts").isDirectory)

            // Strictly obey ARCHITECTURE_RULES.md: ZERO pre-boot .reg files created!
            val regFiles = prefixA.prefixDir.walkTopDown().filter { it.isFile && it.extension.equals("reg", true) }.toList()
            assertTrue("Bootstrapper must NEVER write pre-boot .reg files", regFiles.isEmpty())

            // Verify merged WINEDLLOVERRIDES include DXVK, VKD3D, VC++, Mono/Gecko, and preserve user overrides
            assertTrue(prefixA.mergedDllOverrides.contains("d3d11=n"))
            assertTrue(prefixA.mergedDllOverrides.contains("d3d12core=n,b"))
            assertTrue(prefixA.mergedDllOverrides.contains("vcruntime140=n,b"))
            assertTrue(prefixA.mergedDllOverrides.contains("mscoree=n,b"))
            assertTrue(prefixA.mergedDllOverrides.contains("mshtml=n,b"))
            assertTrue(prefixA.mergedDllOverrides.contains("custom_mod=n,b"))

            val spec = bootstrapper.buildLaunchSpec(
                containerId = "game_alpha",
                executablePath = "C:\\Games\\Alpha.exe",
                executableArgs = listOf("-dx11"),
                displayHost = displayHost,
                audioEngine = audioEngine,
                gpuDriverManager = gpuMgr,
                gamepadBridge = gamepadBridge,
                cpuSysfsRoot = sysfs
            )
            assertEquals("taskset", spec.argv[0])
            assertEquals("0xf0", spec.argv[1])
            assertTrue(spec.argv.contains("C:\\Games\\Alpha.exe"))
            assertTrue(spec.argv.contains("-dx11"))
            assertEquals("wayland", spec.env["WINE_GRAPHICS_DRIVER"])
            assertEquals("pulse", spec.env["WINE_AUDIO_DRIVER"])
            assertTrue(spec.env["PULSE_SERVER"].orEmpty().startsWith("unix:"))
            assertEquals("1", spec.env["SNAPVM_XINPUT_ENABLED"])
            assertEquals("1", spec.env["SNAPVM_XINPUT_CONNECTED_SLOTS"])
            assertEquals("20", spec.env["SNAPVM_XINPUT_PACKET_BYTES"])
            assertTrue(spec.env["WINE_MONO_CACHE_DIR"].orEmpty().endsWith("mono"))
            assertTrue(spec.env["WINE_GECKO_CACHE_DIR"].orEmpty().endsWith("gecko"))
            assertTrue(spec.env["WINE_FONT_DIR"].orEmpty().endsWith("Fonts"))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }
}
