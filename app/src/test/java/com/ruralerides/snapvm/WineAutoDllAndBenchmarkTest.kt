package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapSpeedBenchmarkEngine
import com.ruralerides.snapvm.engine.WineAudioBridgeServer
import com.ruralerides.snapvm.engine.WineAutoDllManager
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WineAutoDllAndBenchmarkTest {

    private fun tempDir(prefix: String): File =
        Files.createTempDirectory(prefix).toFile().apply { deleteOnExit() }

    private fun writePe(file: File, machine: Int, optMagic: Int, size: Int = 2048): File {
        file.parentFile?.mkdirs()
        val bytes = ByteArray(size.coerceAtLeast(128))
        bytes[0] = 'M'.code.toByte()
        bytes[1] = 'Z'.code.toByte()
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x3C, 0x40)
            put(0x40, 'P'.code.toByte())
            put(0x41, 'E'.code.toByte())
            putShort(0x44, machine.toShort())
            putShort(0x54, 0xF0.toShort())
            putShort(0x58, optMagic.toShort())
        }
        file.writeBytes(bytes)
        return file
    }

    @Test
    fun peHeaderEnforcementRoutesValidAndBlocksCorruptOrSwapped() {
        val dir = tempDir("auto_dll_pe")
        assertEquals(
            WineAutoDllManager.PeTargetArch.X64,
            WineAutoDllManager.inspectDllPeHeader(writePe(File(dir, "x64/d3d11.dll"), 0x8664, 0x020B)).arch
        )
        assertEquals(
            WineAutoDllManager.PeTargetArch.X86,
            WineAutoDllManager.inspectDllPeHeader(writePe(File(dir, "x86/d3d9.dll"), 0x014C, 0x010B)).arch
        )
        assertFalse(
            WineAutoDllManager.inspectDllPeHeader(
                writePe(File(dir, "x64/ec.dll"), 0xA641, 0x020B),
                isArm64EcRuntime = false
            ).isValidForWindowsTarget
        )
        assertEquals(
            WineAutoDllManager.PeTargetArch.ARM64EC,
            WineAutoDllManager.inspectDllPeHeader(
                writePe(File(dir, "x64/ec.dll"), 0xA641, 0x020B),
                isArm64EcRuntime = true
            ).arch
        )
        assertFalse(
            WineAutoDllManager.inspectDllPeHeader(writePe(File(dir, "x64/pure_arm.dll"), 0xAA64, 0x020B), true)
                .isValidForWindowsTarget
        )
        assertFalse(
            WineAutoDllManager.inspectDllPeHeader(writePe(File(dir, "x64/swapped32.dll"), 0x014C, 0x010B))
                .isValidForWindowsTarget
        )
        assertFalse(
            WineAutoDllManager.inspectDllPeHeader(writePe(File(dir, "x86/swapped64.dll"), 0x8664, 0x020B))
                .isValidForWindowsTarget
        )
        assertFalse(WineAutoDllManager.inspectDllPeHeader(File(dir, "empty.dll").apply { writeBytes(ByteArray(0)) }).isValidForWindowsTarget)
        assertFalse(WineAutoDllManager.inspectDllPeHeader(File(dir, "bad.dll").apply { writeBytes(ByteArray(256) { 1 }) }).isValidForWindowsTarget)
    }

    @Test
    fun stagingManifestCacheRestageAndWineD3dRollbackRestoreExactBuiltinBytes() {
        val filesDir = tempDir("auto_dll_files")
        val prefixDir = tempDir("auto_dll_prefix")
        val target = writePe(File(prefixDir, "drive_c/windows/system32/d3d11.dll"), 0x8664, 0x020B, 1400)
        val originalBytes = target.readBytes()
        val packFile = writePe(File(filesDir, "wine_dxvk_gplasync/x64/d3d11.dll"), 0x8664, 0x020B, 2800)

        val dxvkCfg = WineContainerConfig(containerId = 7, name = "Bench", dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC)
        val first = WineAutoDllManager.syncPrefixDlls(filesDir, prefixDir, dxvkCfg)
        assertFalse(first.cacheHit)
        assertEquals(2800L, target.length())

        val second = WineAutoDllManager.syncPrefixDlls(filesDir, prefixDir, dxvkCfg)
        assertTrue(second.cacheHit)

        writePe(packFile, 0x8664, 0x020B, 3200)
        val third = WineAutoDllManager.syncPrefixDlls(filesDir, prefixDir, dxvkCfg)
        assertFalse(third.cacheHit)
        assertEquals(3200L, target.length())

        val rollback = WineAutoDllManager.syncPrefixDlls(
            filesDir,
            prefixDir,
            dxvkCfg.copy(dxWrapper = WineDxWrapperOption.WINED3D_OPENGL)
        )
        assertTrue(rollback.restoredBuiltinCount >= 1)
        assertTrue(target.readBytes().contentEquals(originalBytes))
    }

    @Test
    fun mergedOverridesCoordinateDxgiAndRespectUserCustomOverrides() {
        val merged = WineAutoDllManager.buildMergedOverrides(
            wrapper = WineDxWrapperOption.VKD3D_PROTON,
            stagedKeys = setOf("d3d9", "d3d11", "d3d12", "d3d12core", "dxgi", "ddraw"),
            dxvkActive = true,
            vkd3dActive = true,
            ddrawActive = true,
            userCustomOverrides = mapOf("dxgi" to "builtin", "myshim" to "native"),
            gstreamerMissing = true
        )
        val pairs = merged.split(';').map { it.substringBefore('=') to it.substringAfter('=') }
        assertEquals(pairs.size, pairs.map { it.first }.distinct().size)
        val map = pairs.toMap()
        assertEquals("b", map["dxgi"])
        assertEquals("n", map["myshim"])
        assertEquals("n,b", map["d3d12"])
        assertEquals("n,b", map["d3d12core"])
        assertEquals("n,b", map["ddraw"])
        assertEquals("d", map["mfplat"])
    }

    @Test
    fun shaderCacheIsolationPreventsPoisoningAcrossDriverAndWrapperSwitches() {
        val prefixDir = tempDir("shader_iso")
        val legacyCache = File(prefixDir, "stale.dxvk-cache").apply { writeText("old") }
        val a = WineAutoDllManager.ensureShaderCacheIsolation(prefixDir, "TURNIP_VULKAN", "DXVK_GPLASYNC")
        val b = WineAutoDllManager.ensureShaderCacheIsolation(prefixDir, "SYSTEM_VULKAN", "VKD3D_PROTON")
        assertTrue(b.invalidatedPrevious)
        assertFalse(legacyCache.exists())
        assertTrue(a.cacheRootDir != b.cacheRootDir)
    }

    @Test
    fun benchmarkParsersHandleKeyValueHudLogsFuzzAndPersistence() = runBlocking {
        val hud = """
            fps,frametime
            NaN,NaN
            0,0
            60.0,16.6
            fps=55.0 frametime=18.2ms
            fps=12.0 frametime=83.3ms
        """.trimIndent()
        val parsed = SnapSpeedBenchmarkEngine.parseDxvkHudLog(hud)
        assertNotNull(parsed)
        assertEquals(3, parsed!!.sampleCount)
        assertEquals(2, parsed.discardedInvalidLines)
        assertNull(SnapSpeedBenchmarkEngine.parseDxvkHudLog("NaN,Infinity\ngarbage"))

        assertEquals(4500.0, SnapSpeedBenchmarkEngine.parse7zBenchmarkOutput("Tot: 200 200 4000 5000")!!.totalRatingMips, 0.1)
        assertEquals(500.0, SnapSpeedBenchmarkEngine.parseFioOutput("""{"jobs":[{"read":{"bw":512000},"write":{"bw":256000}}]}""")!!.readMbPerSec!!, 0.1)

        val filesDir = tempDir("bench_store")
        val r1 = SnapSpeedBenchmarkEngine.BenchmarkRecord(
            engineKind = SnapSpeedBenchmarkEngine.BenchmarkEngineKind.SNAPLINUX,
            targetId = "ubuntu",
            targetName = "Ubuntu",
            configLabel = "base",
            bootTimeMs = 1000L,
            cpuScore = 100.0
        )
        val r2 = r1.copy(id = "r2", configLabel = "fast", bootTimeMs = 500L, cpuScore = 150.0)
        assertTrue(SnapSpeedBenchmarkEngine.saveRecordAsync(filesDir, r1))
        assertTrue(SnapSpeedBenchmarkEngine.saveRecordAsync(filesDir, r2))
        assertEquals(2, SnapSpeedBenchmarkEngine.loadHistoryAsync(filesDir, r1.engineKind, "ubuntu").size)
        val cmp = SnapSpeedBenchmarkEngine.compareRecords(r1, r2)
        assertEquals(-50.0, cmp.bootTimeDeltaPct!!, 0.1)
        assertEquals(50.0, cmp.cpuScoreDeltaPct!!, 0.1)
    }

    @Test
    fun audioBridgeSurvivesResetStormWithoutLeakedClients() {
        assertTrue(WineAudioBridgeServer.start(preferredPort = 0))
        try {
            val port = WineAudioBridgeServer.currentServerEndpoint().substringAfterLast(':').toInt()
            assertTrue(WineAudioBridgeServer.waitForTcpReady(1500))
            repeat(10) {
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", port), 400)
                    s.setSoLinger(true, 0)
                    s.getOutputStream().write(byteArrayOf(0, 1, 2))
                }
            }
            Thread.sleep(200)
            assertTrue(WineAudioBridgeServer.isRunning())
        } finally {
            WineAudioBridgeServer.stop(stopWatchdog = true)
        }
        assertEquals(0, WineAudioBridgeServer.activeClientCount())
    }

    @Test
    fun stripNvapiOverridesOnBothCacheMissAndCacheHit() {
        val filesDir = tempDir("nvapi_strip_files")
        val prefixDir = tempDir("nvapi_strip_prefix")
        val dllCfg = WineContainerConfig(
            containerId = 1,
            name = "NVAPI Strip Test",
            dxWrapper = WineDxWrapperOption.WINED3D_OPENGL
        )
        val missRes = WineAutoDllManager.syncPrefixDlls(
            filesDir = filesDir,
            prefixDir = prefixDir,
            config = dllCfg,
            isArm64EcRuntime = false,
            existingEnvOverrides = "msi,nvapi,nvapi64=b;nvofapi64=n,b;winemenubuilder.exe=d"
        )
        assertFalse("cache=MISS expected on first sync", missRes.cacheHit)
        assertFalse("cache=MISS must strip nvapi", missRes.mergedOverrides.contains("nvapi"))
        assertFalse("cache=MISS must strip nvofapi64", missRes.mergedOverrides.contains("nvofapi64"))
        assertTrue("cache=MISS must preserve msi=b", missRes.mergedOverrides.contains("msi=b"))

        val hitRes = WineAutoDllManager.syncPrefixDlls(
            filesDir = filesDir,
            prefixDir = prefixDir,
            config = dllCfg,
            isArm64EcRuntime = false,
            existingEnvOverrides = "msi,nvapi,nvapi64=b;nvofapi64=n,b;winemenubuilder.exe=d"
        )
        assertTrue("Second identical sync must hit cache=HIT", hitRes.cacheHit)
        assertFalse("cache=HIT must strip nvapi", hitRes.mergedOverrides.contains("nvapi"))
        assertFalse("cache=HIT must strip nvofapi64", hitRes.mergedOverrides.contains("nvofapi64"))
        assertTrue("cache=HIT must preserve msi=b", hitRes.mergedOverrides.contains("msi=b"))
    }
}
