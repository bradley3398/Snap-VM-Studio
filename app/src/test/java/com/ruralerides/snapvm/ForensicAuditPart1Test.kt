package com.ruralerides.snapvm

import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.core.display.SnapDisplayHost
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.licenses.OpenSourceLicensesRegistry
import com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge
import com.ruralerides.snapvm.core.storage.ContainerStorageManager
import com.ruralerides.snapvm.core.thermal.SnapThermalGovernor
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QmpClient
import com.ruralerides.snapvm.engine.QmpResponse
import com.ruralerides.snapvm.service.SnapVmSessionService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ForensicAuditPart1Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildElfHeaderBytes(is64Bit: Boolean, machine: Int): ByteArray {
        val bytes = ByteArray(64)
        bytes[0] = 0x7F
        bytes[1] = 'E'.code.toByte()
        bytes[2] = 'L'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        bytes[4] = if (is64Bit) 2 else 1 // ELFCLASS64 vs ELFCLASS32
        bytes[5] = 1 // ELFDATA2LSB
        bytes[6] = 1 // EV_CURRENT
        bytes[18] = (machine and 0xFF).toByte()
        bytes[19] = ((machine shr 8) and 0xFF).toByte()
        return bytes
    }

    private fun createZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (name, payload) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(payload)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun displayHost_socketsPointerMappingAndRingsWork() {
        val root = tempFolder.newFolder("display_host")
        val host = SnapDisplayHost(root, displayNumber = 2)
        assertTrue(host.start(SnapDisplayHost.DisplayProtocol.WAYLAND, 1920, 1080, 240))

        // Letterboxed 16:9 guest inside 2400x1080 ultrawide view => pillarboxed horizontally
        val center = host.mapTouchToAbsolutePointer(
            touchX = 1200f,
            touchY = 540f,
            viewWidth = 2400f,
            viewHeight = 1080f,
            preserveAspectFit = true
        )
        assertTrue(center.guestX in 958..962)
        assertTrue(center.guestY in 538..542)

        assertTrue(host.submitDamageNotification(10, 20, 300, 200, 7))
        val dmg = host.pollDamageNotification()
        assertNotNull(dmg)
        assertEquals(7, dmg?.frameSeq)

        val env = host.buildClientEnvironment(SnapDisplayHost.DisplayProtocol.WAYLAND)
        assertEquals("wayland-2", env["WAYLAND_DISPLAY"])
        assertEquals(":2", env["DISPLAY"])
        assertTrue(env["SNAPVM_WAYLAND_SOCKET"]!!.contains("sockets"))
        host.stop()
    }

    @Test
    fun audioEngine_unixSocketsAndPcmScaling() {
        val root = tempFolder.newFolder("audio_engine")
        val engine = SnapAudioEngine(root)
        val env = engine.buildClientEnvironment()
        assertTrue(env["PULSE_SERVER"]!!.startsWith("unix:"))
        assertFalse(env["PULSE_SERVER"]!!.contains("4713"))

        // PCM-16 little-endian sample = 10000 scaled by 0.5 => 5000
        val pcm = byteArrayOf((10000 and 0xFF).toByte(), ((10000 shr 8) and 0xFF).toByte())
        val scaled = engine.scalePcm16Copy(pcm, 0, pcm.size, 0.5f)
        val outSample = (scaled[0].toInt() and 0xFF) or (scaled[1].toInt() shl 8)
        assertEquals(5000, outSample)
    }

    @Test
    fun gpuDriverManager_siliconClassificationSlotsAndSecurity() {
        val root = tempFolder.newFolder("gpu_mgr")
        val mgr = GpuDriverManager(root)

        assertEquals(GpuDriverManager.GpuArchitecture.ADRENO_6XX, mgr.classifyGpuArchitecture("Adreno (TM) 650").first)
        assertEquals(GpuDriverManager.GpuArchitecture.ADRENO_7XX, mgr.classifyGpuArchitecture("Adreno (TM) 750").first)
        assertEquals(GpuDriverManager.GpuArchitecture.ADRENO_8XX, mgr.classifyGpuArchitecture("Adreno (TM) 830").first)
        assertEquals(GpuDriverManager.GpuArchitecture.MALI, mgr.classifyGpuArchitecture("Mali-G715-Immortalis").first)
        assertEquals(GpuDriverManager.GpuArchitecture.XCLIPSE, mgr.classifyGpuArchitecture("Samsung Xclipse 940").first)

        // Verify valid ARM64 ELF64 EM_AARCH64 imports into all 3 isolated slots
        val validArm64So = buildElfHeaderBytes(is64Bit = true, machine = 0xB7)
        val validZip = createZipBytes(
            mapOf(
                "meta.json" to """{"name":"Turnip-25.2","driverVersion":"25.2.0","libraryName":"libvulkan_freedreno.so"}""".toByteArray(),
                "libvulkan_freedreno.so" to validArm64So
            )
        )
        for (slot in GpuDriverManager.DriverSlot.entries) {
            val res = mgr.importDriverZipStream(slot, validZip.inputStream(), "turnip.zip")
            assertTrue("Slot $slot should succeed: ${res.error}", res.success)
            if (slot == GpuDriverManager.DriverSlot.GLIBC_LINUX_ICD) {
                val icdPath = res.installed?.icdJsonAbsolutePath
                assertNotNull(icdPath)
                assertTrue(File(icdPath!!).readText().contains("libvulkan_freedreno.so"))
            }
        }

        // Verify x86_64 ELF (EM_X86_64 = 0x3E) is REJECTED
        val x86So = buildElfHeaderBytes(is64Bit = true, machine = 0x3E)
        val badArchZip = createZipBytes(mapOf("libvulkan_freedreno.so" to x86So))
        val badArchRes = mgr.importDriverZipStream(
            GpuDriverManager.DriverSlot.BIONIC_WAYLAND_KGSL,
            badArchZip.inputStream(),
            "bad_arch.zip"
        )
        assertFalse(badArchRes.success)

        // Verify Zip-Slip traversal (both Unix and Windows slashes) is BLOCKED
        val zipSlipBytes = createZipBytes(mapOf("../../evil.so" to validArm64So))
        val slipRes = mgr.importDriverZipStream(
            GpuDriverManager.DriverSlot.ADRENOTOOLS_X11_WSI,
            zipSlipBytes.inputStream(),
            "slip.zip"
        )
        assertFalse(slipRes.success)

        // Verify contradictory TU_DEBUG=sysmem+gmem is sanitized to mutually exclusive
        mgr.updateQuirks(
            GpuDriverManager.GpuQuirkProfile(
                tuEnableSsboEmulation = true,
                tuDebugSysmem = true,
                tuDebugGmem = true,
                tuDebugDeckEmu = true,
                enableOneUiUbwcHint = true
            )
        )
        val a750Hw = GpuDriverManager.GpuHardwareInfo(
            deviceName = "Adreno (TM) 750",
            architecture = GpuDriverManager.GpuArchitecture.ADRENO_7XX.name,
            adrenoModelNumber = 750,
            isSamsungOneUi = true
        )
        val env = mgr.buildRuntimeEnvironment(GpuDriverManager.TargetRuntime.LINUX_GLIBC, hardwareOverride = a750Hw)
        assertEquals("true", env["tu_enable_ssbo_emulation"])
        assertEquals("sysmem,deck_emu", env["TU_DEBUG"])
        assertEquals("enable_tp_ubwc_flag_hint=1", env["FD_DEV_FEATURES"])
        assertEquals("1", env["SNAPVM_DISABLE_SW_BCN_EMULATION"])

        // Verify Mali automatic Vortek/Zink fallback
        val maliHw = GpuDriverManager.GpuHardwareInfo(
            deviceName = "Mali-G720",
            architecture = GpuDriverManager.GpuArchitecture.MALI.name
        )
        val maliEnv = mgr.buildRuntimeEnvironment(GpuDriverManager.TargetRuntime.WINE_WAYLAND, hardwareOverride = maliHw)
        assertEquals("vortek", maliEnv["SNAPVM_GPU_BACKEND"])
    }

    @Test
    fun thermalGovernor_tiersAndPowerEfficiency() {
        val gov = SnapThermalGovernor(context = null)
        assertEquals(SnapThermalGovernor.ThermalTier.NOMINAL, gov.evaluateThermalTier(0.35f, 0, 45f))
        assertEquals(SnapThermalGovernor.ThermalTier.ELEVATED, gov.evaluateThermalTier(0.70f, 1, 55f))
        assertEquals(SnapThermalGovernor.ThermalTier.THROTTLE_APPROACHING, gov.evaluateThermalTier(0.85f, 2, 68f))
        assertEquals(SnapThermalGovernor.ThermalTier.CRITICAL, gov.evaluateThermalTier(0.98f, 4, 85f))
        assertTrue(gov.state.value.powerEfficientDomains.contains(SnapThermalGovernor.HintDomain.HOUSEKEEPING))
    }

    @Test
    fun containerStorageManager_dedupCloneResetAndTraversalGuard() {
        val root = tempFolder.newFolder("storage_mgr")
        val baseSrc = tempFolder.newFolder("proton_base")
        File(baseSrc, "bin").mkdirs()
        File(baseSrc, "bin/wine.bin").writeBytes(ByteArray(32_768) { 0x5A })

        val mgr = ContainerStorageManager(root)
        val layer = mgr.registerReadOnlyBaseLayer(
            layerId = "proton_11_arm64ec",
            displayName = "Proton 11 ARM64EC",
            kind = ContainerStorageManager.LayerKind.WINE_PROTON_RUNTIME,
            sourceDir = baseSrc
        )
        assertEquals(32_768L, layer.sizeBytes)

        val c1 = mgr.createOverlayContainer("game_a", "Game A", layer.layerId)
        val c2 = mgr.createOverlayContainer("game_b", "Game B", layer.layerId)
        mgr.writeOverlayFile(c1.containerId, "user.reg", "REGEDIT4\n".toByteArray())

        // Instant clone duplicates upper delta only
        val c3 = mgr.cloneContainer(c1.containerId, "game_a_clone", "Game A Clone")
        assertTrue(File(c3.upperPath, "user.reg").isFile)

        // 3 containers sharing 32 KiB base layer must report > 0 deduplicated savings
        val summary = mgr.refreshSummary()
        assertEquals(3, summary.containers.size)
        assertTrue(summary.deduplicatedSavingsBytes >= 65_000L)

        // Path traversal must be blocked
        var blocked = false
        try {
            mgr.writeOverlayFile(c2.containerId, "../../escaped.txt", "bad".toByteArray())
        } catch (_: SecurityException) {
            blocked = true
        }
        assertTrue("Path traversal in writeOverlayFile must throw SecurityException", blocked)

        // Reset wipes upper delta while preserving read-only base layer
        assertTrue(mgr.resetContainerOverlay(c1.containerId))
        assertFalse(File(c1.upperPath, "user.reg").exists())
        assertTrue(File(c1.mergedPath, "bin/wine.bin").exists())
    }

    @Test
    fun qemuL2CacheOverflowSafeAndQmpQuiescedSnapshotAlwaysThaws() = runBlocking {
        // Test 2 TB QCOW2 disk (2_199_023_255_552 bytes) — must never overflow 32-bit or 64-bit math
        val opts2Tb = QemuCommandBuilder.computeDynamicQcow2L2CacheOpts(
            diskSizeBytes = 2L * 1024L * 1024L * 1024L * 1024L,
            clusterSizeBytes = 131_072,
            availableHostRamMb = 12_288,
            hostPageSizeBytes = 16_384
        )
        assertTrue(opts2Tb.contains("l2-cache-size=64M"))
        assertTrue(opts2Tb.contains("l2-cache-entry-size=16384"))

        // Verify saveQuiescedSnapshot ALWAYS calls thaw even if savevm throws!
        val qmp = QmpClient()
        var thawed = false
        var threw = false
        try {
            qmp.saveQuiescedSnapshot(
                qmpSocketPath = "/tmp/fake_qmp.sock",
                guestAgentSocketPath = "/tmp/fake_qga.sock",
                tag = "snap_crash_test",
                freezeExecutor = { QmpResponse(true, """{"return":2}""", "Frozen") },
                thawExecutor = {
                    thawed = true
                    QmpResponse(true, """{"return":2}""", "Thawed")
                },
                snapshotExecutor = { _, _ -> throw IllegalStateException("Simulated QMP timeout") }
            )
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertTrue("guest-fsfreeze-thaw MUST run in finally even when savevm throws", thawed)
    }

    @Test
    fun sessionTelemetryParsersMemoryPageAlignmentAndLicenses() {
        val cpu = SnapVmSessionService.parseProcStatCpuLine("cpu  100 20 30 500 50 0 0 0")
        assertEquals(700L to 550L, cpu)

        val mem = SnapVmSessionService.parseProcMemInfoMb("MemTotal: 8388608 kB\nMemAvailable: 4194304 kB\n")
        assertEquals(4096 to 8192, mem)

        val smaps = SnapVmSessionService.parseSmapsRollupMb("Rss: 262144 kB\nPss: 131072 kB\n")
        assertEquals(256 to 128, smaps)

        val ps = SnapMemoryHygieneBridge.runtimePageSizeBytes()
        assertTrue(ps == 4096 || ps == 16384 || ps == 65536)
        assertTrue(OpenSourceLicensesRegistry.entries.size >= 10)
    }
}
