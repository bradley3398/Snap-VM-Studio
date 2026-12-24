package com.ruralerides.snapvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.core.diagnostics.SnapStudioTelemetryAggregator
import com.ruralerides.snapvm.core.diagnostics.SnapUnifiedBenchmarkRunner
import com.ruralerides.snapvm.core.licenses.OpenSourceLicensesRegistry
import com.ruralerides.snapvm.core.thermal.SnapThermalGovernor
import com.ruralerides.snapvm.engine.SnapSpeedBenchmarkEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StudioPhase5DiagnosticsTest {

    private lateinit var filesDir: File
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = File(context.cacheDir, "phase5_test_${System.nanoTime()}").apply { mkdirs() }
        filesDir = File(root, "files").apply { mkdirs() }
        cacheDir = File(root, "cache").apply { mkdirs() }
    }

    @Test
    fun telemetryAggregatorParsesKernelProcDataCapturesReportAndExportsAtomicJsonBundle() {
        val aggregator = SnapStudioTelemetryAggregator(filesDir)

        val memMap = aggregator.parseProcMemInfo(
            """
            MemTotal:       12288000 kB
            MemFree:         2048000 kB
            MemAvailable:    6144000 kB
            SwapTotal:       4096000 kB
            SwapFree:        3072000 kB
            """.trimIndent()
        )
        assertEquals(12288000L, memMap["MemTotal"])
        assertEquals(6144000L, memMap["MemAvailable"])
        assertEquals(4096000L, memMap["SwapTotal"])

        val (rssKb, threads) = aggregator.parseProcSelfStatus(
            """
            Name:   snapvm
            VmRSS:    184320 kB
            Threads:        24
            """.trimIndent()
        )
        assertEquals(184320L, rssKb)
        assertEquals(24, threads)

        val fdLimit = aggregator.parseOpenFilesSoftLimit(
            """
            Limit                     Soft Limit           Hard Limit           Units
            Max open files            4096                 32768                files
            """.trimIndent()
        )
        assertEquals(4096, fdLimit)

        val report = aggregator.captureReport()
        assertTrue(report.kernel.hostPageSizeBytes >= 4096)
        assertTrue(report.findings.isNotEmpty())

        val exportedFile = aggregator.exportDiagnosticBundle(report)
        assertTrue(exportedFile.isFile)
        assertTrue(exportedFile.length() > 100L)

        val decoded = JSONObject(exportedFile.readText())
        assertEquals(1, decoded.getInt("schemaVersion"))
        assertTrue(decoded.getJSONObject("kernel").getInt("hostPageSizeBytes") >= 4096)
        assertTrue(decoded.getJSONArray("findings").length() >= 3)
    }

    @Test
    fun telemetryHealthFindingsDetectThermalAndFdPressureAccurately() {
        val aggregator = SnapStudioTelemetryAggregator(filesDir)
        val stressedKernel = SnapStudioTelemetryAggregator.KernelMemorySnapshot(
            memTotalKb = 8_000_000L,
            memAvailableKb = 500_000L, // > 93% used
            swapTotalKb = 2_000_000L,
            swapFreeKb = 100_000L,
            processRssKb = 1_200_000L,
            processThreads = 48,
            openFdCount = 850,
            fdSoftLimit = 1024, // ~83% used -> WARNING
            loadAvg1m = 6.5,
            hostPageSizeBytes = 16384
        )
        val criticalThermal = SnapThermalGovernor.ThermalGovernorState(
            tier = SnapThermalGovernor.ThermalTier.CRITICAL,
            recommendedFpsCap = 30,
            recommendedShaderThreads = 0,
            warningBanner = "Critical thermal throttling"
        )
        val inventory = SnapStudioTelemetryAggregator.SubsystemInventory(
            gpuRendererSummary = "Adreno 750",
            installedGpuDriversCount = 2,
            storageBaseLayersCount = 1,
            storageContainersCount = 1,
            wineRuntimesCount = 1,
            wineProfilesCount = 2,
            fexCacheSizeBytes = 1024L * 1024L,
            linuxBestTierLabel = "PRoot Wayland",
            ociCachedManifestsCount = 1,
            qemuRecommendedTierLabel = "KVM",
            qemuProfilesCount = 1,
            qemuSnapshotsCount = 1
        )

        val findings = aggregator.evaluateHealthFindings(stressedKernel, criticalThermal, inventory)
        val ids = findings.map { it.id }.toSet()
        assertTrue(ids.contains("fd_pressure_high"))
        assertTrue(ids.contains("ram_pressure_high"))
        assertTrue(ids.contains("thermal_throttling"))
        assertTrue(findings.all { it.severity == SnapStudioTelemetryAggregator.FindingSeverity.WARNING })
    }

    @Test
    fun unifiedBenchmarkRunnerExecutesRealHostSuitePersistsAndComputesDelta() = runBlocking {
        val runner = SnapUnifiedBenchmarkRunner(filesDir, cacheDir)

        val run1 = runner.runLiveHostSuite(
            cpuMegabytesPerThread = 1,
            diskPayloadMb = 2,
            random4kReads = 32,
            memoryCopyMb = 4
        )
        assertTrue(run1.cpuThroughputMbPerSec > 0.0)
        assertTrue(run1.seqWriteMbPerSec > 0.0)
        assertTrue(run1.seqReadMbPerSec > 0.0)
        assertTrue(run1.random4kReadIops >= 1.0)
        assertTrue(run1.memoryCopyMbPerSec > 0.0)
        assertTrue(run1.hostPageSizeBytes >= 4096)
        // Verify temp I/O file cleaned up
        val leftover = File(cacheDir, "snapvm_bench_probe").listFiles().orEmpty()
        assertEquals(0, leftover.size)

        val run2 = runner.runLiveHostSuite(
            cpuMegabytesPerThread = 1,
            diskPayloadMb = 2,
            random4kReads = 32,
            memoryCopyMb = 4
        )
        assertNotNull(run2.comparisonWithPrevious)
        assertNotNull(run2.comparisonWithPrevious?.cpuScoreDeltaPct)

        val history = SnapSpeedBenchmarkEngine.loadHistory(
            filesDir,
            SnapSpeedBenchmarkEngine.BenchmarkEngineKind.QEMU,
            SnapUnifiedBenchmarkRunner.HOST_BENCHMARK_TARGET_ID
        )
        assertEquals(2, history.size)
    }

    @Test
    fun openSourceLicenseRegistryPassesSpdxAuditAndExportsFullNotices() {
        val audit = OpenSourceLicensesRegistry.auditLicenseCompliance()
        assertTrue("License audit issues: ${audit.issues}", audit.compliant)
        assertTrue(audit.totalEntries >= 15)
        assertEquals(audit.totalEntries, audit.uniqueIds)
        assertTrue(audit.copyleftIsolatedCount >= 4)
        assertTrue(audit.permissiveCount >= 8)

        val notices = OpenSourceLicensesRegistry.exportNoticeText()
        assertTrue(notices.contains("QEMU System Emulators"))
        assertTrue(notices.contains("FEX-Emu / FEXCore"))
        assertTrue(notices.contains("DXVK & VKD3D-Proton"))
        assertTrue(notices.contains("VirGLRenderer & VirtIO-GPU Vulkan Venus"))
        assertTrue(notices.contains("QEMU Guest Agent (QGA)"))
        assertTrue(notices.contains("Open Container Initiative (OCI)"))
    }
}
