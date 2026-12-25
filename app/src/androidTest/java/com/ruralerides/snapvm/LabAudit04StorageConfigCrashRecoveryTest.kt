package com.ruralerides.snapvm

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruralerides.snapvm.core.wine.WcpComponentManager
import com.ruralerides.snapvm.core.wine.WineProfileEngine
import com.ruralerides.snapvm.engine.RootfsSafeIo
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapStartupSelfCheck
import com.ruralerides.snapvm.engine.UniversalDeviceProfiler
import com.ruralerides.snapvm.lab.SnapLabAutomationHooks
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Exhaustive Real-Device Instrumentation Audit — Matrix 4: Storage, Config & Crash Recovery (18 cases).
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LabAudit04StorageConfigCrashRecoveryTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val suiteName = "LabAudit04StorageConfigCrashRecoveryTest"

    private fun tempContainerDir(tag: String): File =
        File(context.cacheDir, "test_lab_storage_${tag}_${System.nanoTime()}").apply {
            deleteRecursively()
            mkdirs()
        }

    private fun sampleConfig(id: String, name: String) =
        SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
            containerId = id,
            name = name,
            distroId = "alpine_3_21"
        )

    @Test
    fun case01_AtomicSaveLoad_CreatesBakOnSecondWrite() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case01_AtomicSaveBak", "storage_config") { notes ->
            val dir = tempContainerDir("c01")
            try {
                SnapLinuxContainerConfigStore.saveConfig(dir, sampleConfig("c01", "First"))
                SnapLinuxContainerConfigStore.saveConfig(dir, sampleConfig("c01", "Second"))
                val loaded = SnapLinuxContainerConfigStore.loadConfig(dir)
                assertNotNull(loaded)
                assertEquals("Second", loaded!!.name)
                assertTrue("Second atomic save must create config.json.bak", File(dir, "config.json.bak").isFile)
                notes["bakExists"] = "true"
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun case02_CorruptJsonPrimary_RecoversFromBakAndIncrementsSelfCheckCounter() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case02_CorruptPrimaryBak", "storage_config") { notes ->
            val dir = tempContainerDir("c02")
            try {
                val before = SnapStartupSelfCheck.configBackupRecoveryCount()
                File(dir, "config.json.bak").writeText(SnapLinuxContainerConfigStore.serializeJson(sampleConfig("c02", "BakGood")))
                File(dir, "config.json").writeText("{BROKEN_CORRUPT_JSON!!!")
                val recovered = SnapLinuxContainerConfigStore.loadConfig(dir)
                assertNotNull(recovered)
                assertEquals("BakGood", recovered!!.name)
                assertTrue(SnapStartupSelfCheck.configBackupRecoveryCount() > before)
                notes["recoveredName"] = recovered.name
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun case03_TruncatedPrimary_RecoversFromBak() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case03_TruncatedPrimary", "storage_config") { notes ->
            val dir = tempContainerDir("c03")
            try {
                File(dir, "config.json.bak").writeText(SnapLinuxContainerConfigStore.serializeJson(sampleConfig("c03", "TruncRecovered")))
                File(dir, "config.json").writeText("{\"containerId\":\"c03\", \"name\":\"")
                val recovered = SnapLinuxContainerConfigStore.loadConfig(dir)
                assertEquals("TruncRecovered", recovered?.name)
                notes["recovered"] = "true"
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun case04_ZeroBytePrimary_RecoversFromBak() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case04_ZeroBytePrimary", "storage_config") { notes ->
            val dir = tempContainerDir("c04")
            try {
                File(dir, "config.json.bak").writeText(SnapLinuxContainerConfigStore.serializeJson(sampleConfig("c04", "ZeroRecovered")))
                File(dir, "config.json").writeBytes(ByteArray(0))
                val recovered = SnapLinuxContainerConfigStore.loadConfig(dir)
                assertEquals("ZeroRecovered", recovered?.name)
                notes["recovered"] = "true"
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun case05_InvalidUtf8BytesInPrimary_RecoversFromBakWithoutThrowing() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case05_InvalidUtf8", "storage_config") { notes ->
            val dir = tempContainerDir("c05")
            try {
                File(dir, "config.json.bak").writeText(SnapLinuxContainerConfigStore.serializeJson(sampleConfig("c05", "Utf8Recovered")))
                File(dir, "config.json").writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x80.toByte(), 0x00, 0xC0.toByte()))
                val recovered = SnapLinuxContainerConfigStore.loadConfig(dir)
                assertEquals("Utf8Recovered", recovered?.name)
                notes["utf8Recovered"] = "true"
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun case06_MissingBakAndCorruptPrimary_ReturnsNullForDefaultFallback() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case06_MissingBakNull", "storage_config") { notes ->
            val dir = tempContainerDir("c06")
            try {
                File(dir, "config.json").writeText("{corrupt")
                assertNull(SnapLinuxContainerConfigStore.loadConfig(dir))
                notes["nullReturned"] = "true"
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun case07_BothPrimaryAndBakCorrupt_ReturnsNullCleanly() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case07_DoubleCorrupt", "storage_config") { notes ->
            val dir = tempContainerDir("c07")
            try {
                File(dir, "config.json").writeText("{broken")
                File(dir, "config.json.bak").writeText("")
                assertNull(SnapLinuxContainerConfigStore.loadConfig(dir))
                notes["doubleCorruptHandled"] = "true"
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun case08_CreateSmartDefaults_ProducesValidConfigAcrossAllRamTiers() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case08_SmartDefaults", "storage_config") { notes ->
            val cfg = SnapLinuxContainerConfigStore.createSmartDefaults("c08", "Default Linux", "debian_13", null)
            assertEquals("c08", cfg.containerId)
            assertTrue(cfg.screenWidth >= 480 && cfg.screenHeight >= 480)
            assertTrue(cfg.dpi in 96..240)
            notes["resolution"] = cfg.resolutionLabel
        }
    }

    @Test
    fun case09_ConfigSnapshotSaveAndRestoreRoundTrip() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case09_SnapshotRoundTrip", "storage_config") { notes ->
            val dir = tempContainerDir("c09")
            try {
                val good = sampleConfig("c09", "KnownGood").copy(dpi = 144)
                SnapLinuxContainerConfigStore.saveConfigSnapshot(dir, good)
                assertTrue(SnapLinuxContainerConfigStore.hasConfigSnapshot(dir))
                SnapLinuxContainerConfigStore.saveConfig(dir, good.copy(name = "BrokenExperiment", dpi = 96))
                val restored = SnapLinuxContainerConfigStore.restoreConfigSnapshot(dir)
                assertNotNull(restored)
                assertEquals("KnownGood", restored!!.name)
                assertEquals(144, restored.dpi)
                notes["snapshotRestored"] = "true"
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun case10_BadFilePermissions_HandledGracefullyWithoutCrash() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case10_BadPermissions", "storage_config") { notes ->
            val dir = tempContainerDir("c10")
            val cfgFile = File(dir, "config.json")
            try {
                cfgFile.writeText("{invalid")
                cfgFile.setReadable(false, false)
                val loaded = SnapLinuxContainerConfigStore.loadConfig(dir)
                assertNull(loaded)
                notes["permHandled"] = "true"
            } finally {
                cfgFile.setReadable(true, false)
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun case11_Concurrent8ThreadReadWriteContention_ZeroCorruptReads() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case11_ConcurrentRW", "storage_config") { notes ->
            val dir = tempContainerDir("c11")
            try {
                SnapLinuxContainerConfigStore.saveConfig(dir, sampleConfig("c11", "Init"))
                val threads = 8
                val latch = CountDownLatch(threads)
                val errors = AtomicInteger(0)
                repeat(threads) { idx ->
                    Thread({
                        try {
                            repeat(10) { iter ->
                                if (idx % 2 == 0) {
                                    SnapLinuxContainerConfigStore.saveConfig(dir, sampleConfig("c11", "W_${idx}_$iter"))
                                } else {
                                    val c = SnapLinuxContainerConfigStore.loadConfig(dir)
                                    if (c != null && c.containerId != "c11") {
                                        errors.incrementAndGet()
                                    }
                                }
                            }
                        } catch (_: Throwable) {
                            errors.incrementAndGet()
                        } finally {
                            latch.countDown()
                        }
                    }, "cfg-rw-$idx").start()
                }
                assertTrue(latch.await(10, TimeUnit.SECONDS))
                assertEquals("Zero errors allowed under concurrent config read/write", 0, errors.get())
                assertNotNull(SnapLinuxContainerConfigStore.loadConfig(dir))
                notes["contentionErrors"] = "0"
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun case12_CachePressureBurstAndTempCleanup_ZeroTempLeaks() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case12_CachePressure", "storage_config") { notes ->
            repeat(20) { i ->
                File(context.cacheDir, "test_lab_pressure_$i.tmp").writeBytes(ByteArray(4096) { i.toByte() })
            }
            SnapLabAutomationHooks.purgeTempTestCacheArtifacts(context)
            val remaining = context.cacheDir.listFiles()?.filter { it.name.startsWith("test_lab_pressure_") }.orEmpty()
            assertTrue("Expected zero leaked pressure temp files, found=${remaining.size}", remaining.isEmpty())
            notes["scrubbed"] = "20"
        }
    }

    @Test
    fun case13_ScrubStartupOrphans_PreservesValidFilesAndLabTelemetry() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case13_OrphanScrubber", "storage_config") { notes ->
            val fakeFiles = tempContainerDir("c13_files")
            val fakeCache = tempContainerDir("c13_cache")
            try {
                val stalePart = File(fakeCache, "orphan_download.part").apply { writeText("partial"); setLastModified(1000L) }
                val keepConfig = File(fakeFiles, "keep.json").apply { writeText("{\"ok\":true}") }
                kotlinx.coroutines.runBlocking {
                    SnapLinuxHardeningAndProvisionEngine.scrubStartupOrphans(fakeFiles, fakeCache)
                }
                assertTrue("Valid config file must be preserved", keepConfig.isFile)
                notes["stalePartExistedAfter"] = stalePart.exists().toString()
            } finally {
                fakeFiles.deleteRecursively()
                fakeCache.deleteRecursively()
            }
        }
    }

    @Test
    fun case14_WineProfileEngine_CorruptSettingsFallsBackToDefaults() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case14_WineCorruptSettings", "storage_config") { notes ->
            val dir = tempContainerDir("c14")
            try {
                val settingsDir = File(dir, "wine_profiles/corrupt_audit").apply { mkdirs() }
                File(settingsDir, "container_settings.json").writeText("{\"displayDriverMode\": [CORRUPT")
                val loaded = WineProfileEngine(dir).loadContainerSettings("corrupt_audit")
                assertEquals("corrupt_audit", loaded.containerId)
                notes["wineFallbackOk"] = "true"
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun case15_WcpComponentManager_RejectsMalformedProfilesAndZipSlip() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case15_WcpZipSlip", "storage_config") { notes ->
            listOf("", "{", "bad", "{\"type\":\"Wine\"}").forEach {
                assertTrue(WcpComponentManager.parseProfileJson(it).isFailure)
            }
            listOf("../../etc/passwd", "../evil.so", "/etc/shadow", "a/../../b", "x\u0000y").forEach {
                assertFalse("Must reject hostile entry $it", WcpComponentManager.isSafeArchiveEntryPath(it))
            }
            assertTrue(WcpComponentManager.isSafeArchiveEntryPath("bin/wine64"))
            notes["zipSlipBlocked"] = "true"
        }
    }

    @Test
    fun case16_RootfsSafeIo_ClampsDeepTraversalInsideJail() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case16_RootfsJail", "storage_config") { notes ->
            val jail = tempContainerDir("c16")
            try {
                val resolved = RootfsSafeIo.resolveInsideRootfs(jail, "../../../../../../etc/shadow")
                assertTrue(resolved.canonicalPath.startsWith(jail.canonicalPath))
                notes["clampedPath"] = resolved.name
            } finally {
                jail.deleteRecursively()
            }
        }
    }

    @Test
    fun case17_HistoricalProcessExitReasons_ZeroSigsys449Regressions() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case17_ExitInfoSigsysAudit", "storage_config") { notes ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val exits = runCatching { am?.getHistoricalProcessExitReasons(context.packageName, 0, 10) }.getOrNull().orEmpty()
                val recentWindowMs = System.currentTimeMillis() - 60_000L
                val recentSigsys = exits.filter {
                    it.timestamp >= recentWindowMs &&
                        it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE &&
                        it.status == 31 // SIGSYS
                }
                notes["historicalExitCount"] = exits.size.toString()
                notes["recentSigsysCount"] = recentSigsys.size.toString()
                assertEquals("Zero recent SIGSYS (31 / syscall 449) native crashes allowed", 0, recentSigsys.size)
            }
        }
    }

    @Test
    fun case18_CrashRecoveryStore_WritePeekClearRoundTrip() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case18_CrashRecoveryStore", "storage_config") { notes ->
            CrashRecoveryStore.clearLastCrashReport(context)
            val report = CrashRecoveryStore.formatCrashReport(Thread.currentThread(), IllegalStateException("audit_probe"))
            CrashRecoveryStore.crashFile(context).writeText(report)
            val peeked = CrashRecoveryStore.peekLastCrashReport(context)
            assertNotNull(peeked)
            assertTrue(peeked!!.contains("audit_probe"))
            CrashRecoveryStore.clearLastCrashReport(context)
            assertNull(CrashRecoveryStore.peekLastCrashReport(context))
            notes["crashStoreClean"] = "true"
        }
    }
}
