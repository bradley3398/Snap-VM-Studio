package com.ruralerides.snapvm

import android.os.PowerManager
import com.ruralerides.snapvm.engine.HwBridgeIoDisposition
import com.ruralerides.snapvm.engine.QemuFirmwareManager
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.SnapHwBridgeClient
import com.ruralerides.snapvm.engine.ThermalThrottleGovernor
import com.ruralerides.snapvm.engine.Win7VmvgaDiagParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.file.Files

class SmS936uMediaThermalLogHygieneTest {

    private fun writeSizedFile(file: File, sizeBytes: Int) {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(sizeBytes) { 0x5A })
    }

    @Test
    fun snapDriversIsoResolverPrioritizesSourcesAndRejectsTruncatedFiles() {
        val tempRoot = Files.createTempDirectory("snapdrivers_resolver_").toFile()
        try {
            val tiny = File(tempRoot, "filesDir/SnapDrivers.iso")
            writeSizedFile(tiny, 1024)
            val safIso = File(tempRoot, "saf_cache/SnapDrivers.iso")
            writeSizedFile(safIso, 0x9000)
            val fabricIso = File(tempRoot, "snap_shared_fabric/SnapDrivers.iso")
            writeSizedFile(fabricIso, 0xA000)
            val assetIso = File(tempRoot, "qemu-share/SnapDrivers.iso")
            writeSizedFile(assetIso, 0xB000)

            val resolved = QemuFirmwareManager.resolveSnapDriversIsoFromCandidates(
                listOf(
                    "filesDir" to tiny,
                    "saf_cache" to safIso,
                    "snap_shared_fabric" to fabricIso,
                    "assets/qemu-share" to assetIso
                )
            )
            assertNotNull(resolved)
            assertEquals("saf_cache", resolved?.sourceLabel)
            assertEquals(safIso.absolutePath, resolved?.file?.absolutePath)

            val missing = QemuFirmwareManager.resolveSnapDriversIsoFromCandidates(
                listOf(
                    "filesDir" to tiny,
                    "missing" to File(tempRoot, "does_not_exist/SnapDrivers.iso")
                )
            )
            assertNull(missing)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun thermalGovernorEnforcesSustainedCoolTicksAndPostSpikeCooldown() {
        assertEquals(82f, ThermalThrottleGovernor.DEFAULT_THRESHOLD_C)
        assertEquals(15_000L, ThermalThrottleGovernor.MIN_THROTTLE_DWELL_MS)
        assertEquals(20_000L, ThermalThrottleGovernor.MIN_RESTORE_COOLDOWN_MS)
        assertEquals(3, ThermalThrottleGovernor.SOC_CONSECUTIVE_COOL_TICKS)

        var coolTicks = 0
        coolTicks = ThermalThrottleGovernor.updateConsecutiveCoolTicks(coolTicks, 76f, 82f)
        assertEquals(1, coolTicks)
        coolTicks = ThermalThrottleGovernor.updateConsecutiveCoolTicks(coolTicks, 78f, 82f)
        assertEquals(0, coolTicks)
        coolTicks = ThermalThrottleGovernor.updateConsecutiveCoolTicks(coolTicks, 75f, 82f)
        coolTicks = ThermalThrottleGovernor.updateConsecutiveCoolTicks(coolTicks, 74f, 82f)
        assertEquals(2, coolTicks)

        // Even after 15s dwell, only 2/3 cool ticks keeps throttle held
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 74f,
                thresholdC = 82f,
                thermalStatusCode = PowerManager.THERMAL_STATUS_LIGHT,
                hysteresisC = ThermalThrottleGovernor.SOC_HYSTERESIS_C,
                batteryTempC = 38f,
                consecutiveSocHotTicks = 0,
                nowMs = 150_000L,
                lastTransitionMs = 100_000L,
                minDwellMs = ThermalThrottleGovernor.MIN_THROTTLE_DWELL_MS,
                osThermalReleaseMaxCode = PowerManager.THERMAL_STATUS_LIGHT,
                consecutiveSocCoolTicks = coolTicks,
                requiredSocCoolTicks = ThermalThrottleGovernor.SOC_CONSECUTIVE_COOL_TICKS,
                postSpikeCooldownMs = ThermalThrottleGovernor.MIN_RESTORE_COOLDOWN_MS,
                lastHotSpikeMs = 120_000L
            )
        )

        // Even with 3/3 cool ticks, post-spike cooldown (10s < 20s) holds throttle
        coolTicks = ThermalThrottleGovernor.updateConsecutiveCoolTicks(coolTicks, 73f, 82f)
        assertEquals(3, coolTicks)
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 73f,
                thresholdC = 82f,
                thermalStatusCode = PowerManager.THERMAL_STATUS_LIGHT,
                hysteresisC = ThermalThrottleGovernor.SOC_HYSTERESIS_C,
                batteryTempC = 38f,
                consecutiveSocHotTicks = 0,
                nowMs = 130_000L,
                lastTransitionMs = 100_000L,
                minDwellMs = ThermalThrottleGovernor.MIN_THROTTLE_DWELL_MS,
                osThermalReleaseMaxCode = PowerManager.THERMAL_STATUS_LIGHT,
                consecutiveSocCoolTicks = coolTicks,
                requiredSocCoolTicks = ThermalThrottleGovernor.SOC_CONSECUTIVE_COOL_TICKS,
                postSpikeCooldownMs = ThermalThrottleGovernor.MIN_RESTORE_COOLDOWN_MS,
                lastHotSpikeMs = 120_000L
            )
        )

        // Once dwell, sustained cool ticks, and 20s post-spike cooldown all pass -> releases cleanly
        assertFalse(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 73f,
                thresholdC = 82f,
                thermalStatusCode = PowerManager.THERMAL_STATUS_LIGHT,
                hysteresisC = ThermalThrottleGovernor.SOC_HYSTERESIS_C,
                batteryTempC = 38f,
                consecutiveSocHotTicks = 0,
                nowMs = 145_000L,
                lastTransitionMs = 100_000L,
                minDwellMs = ThermalThrottleGovernor.MIN_THROTTLE_DWELL_MS,
                osThermalReleaseMaxCode = PowerManager.THERMAL_STATUS_LIGHT,
                consecutiveSocCoolTicks = coolTicks,
                requiredSocCoolTicks = ThermalThrottleGovernor.SOC_CONSECUTIVE_COOL_TICKS,
                postSpikeCooldownMs = ThermalThrottleGovernor.MIN_RESTORE_COOLDOWN_MS,
                lastHotSpikeMs = 120_000L
            )
        )
    }

    @Test
    fun hwBridgeTreatsEconnresetAndEofAsCleanDisconnectOnPeerExit() {
        assertEquals(
            HwBridgeIoDisposition.BENIGN_SHUTDOWN,
            SnapHwBridgeClient.classifyIoFailure(
                throwable = EOFException("hwbridge EOF after 0/12 bytes"),
                everConnected = true,
                isShuttingDown = false,
                peerExited = true
            )
        )
        assertEquals(
            HwBridgeIoDisposition.BENIGN_SHUTDOWN,
            SnapHwBridgeClient.classifyIoFailure(
                throwable = IOException("Connection reset by peer (ECONNRESET)"),
                everConnected = true,
                isShuttingDown = false,
                peerExited = true
            )
        )
        assertEquals(
            HwBridgeIoDisposition.BENIGN_SHUTDOWN,
            SnapHwBridgeClient.classifyIoFailure(
                throwable = IOException("Broken pipe (EPIPE)"),
                everConnected = true,
                isShuttingDown = false,
                peerExited = true
            )
        )
        assertEquals(
            HwBridgeIoDisposition.REAL_ERROR,
            SnapHwBridgeClient.classifyIoFailure(
                throwable = IOException("Connection reset by peer (ECONNRESET)"),
                everConnected = true,
                isShuttingDown = false,
                peerExited = false
            )
        )
    }

    @Test
    fun wddmSampleClearlyLabelsThreeDAhbZeroCopySampling() {
        val ahbLine = "[SNAPVM-QGE-DIAG] wddm_sample w=1280 h=720 nonZero=-1/0 ahbFrames=240 dpyUpdates=48"
        val cpuLine = "[SNAPVM-QGE-DIAG] wddm_sample w=1024 h=768 nonZero=256/256 ahbFrames=0 dpyUpdates=12"

        val annotatedAhb = QemuProcessManager.annotateWddmAhbSampleLine(ahbLine)
        assertTrue(annotatedAhb.contains("sampleMode=3D_AHB_ZERO_COPY"))
        assertEquals(annotatedAhb, QemuProcessManager.annotateWddmAhbSampleLine(annotatedAhb))
        assertEquals(cpuLine, QemuProcessManager.annotateWddmAhbSampleLine(cpuLine))

        val ahbReport = Win7VmvgaDiagParser.parse(listOf(ahbLine))
        assertNotNull(ahbReport.latestQgeSample)
        assertTrue(ahbReport.latestQgeSample?.isAhbZeroCopySample == true)
        assertEquals("3D_AHB_ZERO_COPY", ahbReport.latestQgeSample?.sampleModeLabel)
        assertTrue(ahbReport.toFormattedSummary().contains("3D_AHB_ZERO_COPY"))

        val cpuReport = Win7VmvgaDiagParser.parse(listOf(cpuLine))
        assertFalse(cpuReport.latestQgeSample?.isAhbZeroCopySample == true)
        assertEquals("CPU_READBACK", cpuReport.latestQgeSample?.sampleModeLabel)
    }

    @Test
    fun sourceWiringGuardsConfirmMediaMenuThermalAndLogHygieneFixes() {
        val repoRoot = generateSequence(File(".").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "app/src/main/java").isDirectory }
            ?: error("Could not locate repo root")

        val displaySrc = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt").readText()
        val hudCustomIdx = displaySrc.indexOf("Swap Driver ISO (cdrom1)")
        val hudSnapIdx = displaySrc.indexOf("hud_mount_snapdrivers_iso_item")
        assertTrue("Expected SnapDrivers ISO directly beneath Custom Driver ISO in HUD Media menu", hudCustomIdx in 1 until hudSnapIdx)
        val dialogCustomIdx = displaySrc.indexOf("qmp_mount_custom_driver_iso_button")
        val dialogSnapIdx = displaySrc.indexOf("qmp_mount_snapdrivers_iso_button")
        assertTrue("Expected SnapDrivers ISO directly beneath Driver ISO chip in Control Center", dialogCustomIdx in 1 until dialogSnapIdx)

        val qpmSrc = File(repoRoot, "app/src/main/java/com/ruralerides/snapvm/engine/QemuProcessManager.kt").readText()
        assertTrue(qpmSrc.contains("configuredTb=\$tbCfgLabel"))
        assertTrue(qpmSrc.contains("hwBridgeClient.markShuttingDown()\n        hwBridgeClient.stop()"))
        assertTrue(qpmSrc.contains("setProcessThreadsPriority(pid, QEMU_WORKER_TARGET_NICE, protectAudioThreads = true)"))
        assertTrue(qpmSrc.contains("boostProcessThreadsPriority(pid, protectAudioThreads = protectAudioThreads)"))
    }
}
