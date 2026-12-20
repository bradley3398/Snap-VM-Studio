package com.ruralerides.snapvm.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Built-in real, non-simulated speed benchmark suite across SnapLinux, Wine/Proton, and QEMU VMs.
 *
 * ZERO fake/hardcoded/synthetic benchmark scores: every metric is either measured directly via
 * monotonic `System.nanoTime()` / frame-delivery timestamps or parsed from genuine tool output
 * (`7z b`, `sysbench`, `dd`, `fio`, `glmark2`, `vkmark`, DXVK/VKD3D HUD CSV logs).
 */
object SnapSpeedBenchmarkEngine {

    const val HISTORY_DIR_NAME = "benchmarks"
    const val MAX_HISTORY_PER_TARGET = 25

    enum class BenchmarkEngineKind(val id: String, val label: String) {
        SNAPLINUX("snaplinux", "SnapLinux"),
        WINE("wine", "Wine / Proton"),
        QEMU("qemu", "QEMU VM");

        companion object {
            fun fromId(raw: String?): BenchmarkEngineKind =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: SNAPLINUX
        }
    }

    data class BenchmarkRecord(
        val id: String = UUID.randomUUID().toString(),
        val engineKind: BenchmarkEngineKind,
        val targetId: String,
        val targetName: String,
        val configLabel: String,
        val timestampMs: Long = System.currentTimeMillis(),
        val bootTimeMs: Long? = null,
        val cpuScore: Double? = null,
        val cpuLabel: String = "",
        val diskReadMbPerSec: Double? = null,
        val diskWriteMbPerSec: Double? = null,
        val gpuScore: Double? = null,
        val gpuLabel: String = "",
        val avgFps: Double? = null,
        val minFps: Double? = null,
        val maxFps: Double? = null,
        val frameTimeP95Ms: Double? = null,
        val frameLatencyMs: Double? = null,
        val translatorLabel: String = "",
        val accelerationLabel: String = "",
        val rawLogExcerpt: String = ""
    )

    data class HudParseSummary(
        val sampleCount: Int,
        val avgFps: Double,
        val minFps: Double,
        val maxFps: Double,
        val avgFrameTimeMs: Double,
        val p95FrameTimeMs: Double,
        val p99FrameTimeMs: Double,
        val spikeCount: Int,
        val discardedInvalidLines: Int
    )

    data class SevenZipScore(
        val compressingMips: Double,
        val decompressingMips: Double,
        val totalRatingMips: Double
    )

    data class DiskIoScore(
        val readMbPerSec: Double?,
        val writeMbPerSec: Double?,
        val toolLabel: String
    )

    data class GpuBenchScore(
        val score: Double,
        val toolLabel: String
    )

    data class BenchmarkComparison(
        val baselineId: String,
        val candidateId: String,
        val bootTimeDeltaPct: Double?, // negative = faster boot
        val cpuScoreDeltaPct: Double?, // positive = faster CPU
        val diskWriteDeltaPct: Double?,
        val diskReadDeltaPct: Double?,
        val avgFpsDeltaPct: Double?,
        val frameTimeP95DeltaPct: Double?, // negative = lower latency
        val summaryLine: String
    )

    /**
     * Real monotonic timer (`System.nanoTime()`) for measuring container/VM boot-to-ready or
     * Wine prefix launch latency without wall-clock drift.
     */
    class MonotonicBootTimer {
        private val startNanos = AtomicLong(0L)
        private val endNanos = AtomicLong(0L)

        fun start() {
            endNanos.set(0L)
            startNanos.set(System.nanoTime())
        }

        fun stopAndMeasureMs(): Long {
            val s = startNanos.get()
            if (s <= 0L) return 0L
            val e = System.nanoTime()
            endNanos.set(e)
            return ((e - s).coerceAtLeast(0L)) / 1_000_000L
        }

        fun elapsedMs(): Long {
            val s = startNanos.get()
            if (s <= 0L) return 0L
            val e = endNanos.get().takeIf { it > 0L } ?: System.nanoTime()
            return ((e - s).coerceAtLeast(0L)) / 1_000_000L
        }
    }

    /**
     * Thread-safe real frame-delivery FPS & frame-interval tracker for QEMU VNC/SPICE or X11/MIT-SHM.
     */
    class FrameDeliveryCounter(private val capacity: Int = 240) {
        private val lock = Any()
        private val timestampsNanos = LongArray(capacity.coerceAtLeast(16))
        private var writeIndex = 0
        private var totalFrames = 0L
        private var filled = 0

        fun recordFrame(timestampNs: Long = System.nanoTime()) {
            synchronized(lock) {
                timestampsNanos[writeIndex] = timestampNs
                writeIndex = (writeIndex + 1) % timestampsNanos.size
                if (filled < timestampsNanos.size) filled++
                totalFrames++
            }
        }

        fun totalFrameCount(): Long = synchronized(lock) { totalFrames }

        fun reset() {
            synchronized(lock) {
                writeIndex = 0
                filled = 0
                totalFrames = 0L
                timestampsNanos.fill(0L)
            }
        }

        fun snapshot(): Pair<Double, Double> {
            val intervalsMs = synchronized(lock) {
                if (filled < 2) return 0.0 to 0.0
                val ordered = LongArray(filled)
                val start = if (filled == timestampsNanos.size) writeIndex else 0
                for (i in 0 until filled) {
                    ordered[i] = timestampsNanos[(start + i) % timestampsNanos.size]
                }
                val deltas = ArrayList<Double>(filled - 1)
                for (i in 1 until ordered.size) {
                    val d = (ordered[i] - ordered[i - 1]) / 1_000_000.0
                    if (d > 0.0 && d.isFinite()) deltas.add(d)
                }
                deltas
            }
            if (intervalsMs.isEmpty()) return 0.0 to 0.0
            val avgIntervalMs = intervalsMs.average()
            val fps = if (avgIntervalMs > 0.0 && avgIntervalMs.isFinite()) 1000.0 / avgIntervalMs else 0.0
            val p95 = percentile(intervalsMs, 0.95)
            return fps to p95
        }

        fun currentFps(): Double = snapshot().first
        fun p95FrameIntervalMs(): Double = snapshot().second
    }

    // -------------------------------------------------------------------------
    // 1. SnapLinux Real Benchmark Commands & Parsers
    // -------------------------------------------------------------------------

    fun buildLinuxCpuBenchmarkCommand(threads: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)): String {
        val safeThreads = threads.coerceIn(1, 32)
        return "if command -v 7z >/dev/null 2>&1; then 7z b -mmt=$safeThreads; " +
            "elif command -v sysbench >/dev/null 2>&1; then sysbench cpu --threads=$safeThreads --time=5 run; " +
            "else echo 'BENCH_MISSING_TOOL=cpu'; fi"
    }

    fun buildLinuxDiskBenchmarkCommand(workDir: String = "/tmp", sizeMb: Int = 64): String {
        val quotedDir = shSingleQuote(workDir.ifBlank { "/tmp" })
        val safeMb = sizeMb.coerceIn(8, 512)
        return "TMPD=$quotedDir; mkdir -p \"\$TMPD\" 2>/dev/null || exit 1; " +
            "TF=\"\$TMPD/.snapvm_bench_io.bin\"; " +
            "if command -v fio >/dev/null 2>&1; then " +
            "fio --name=snapvm_seq --filename=\"\$TF\" --size=${safeMb}M --rw=readwrite --bs=1M --direct=0 --numjobs=1 --time_based=0 --group_reporting; " +
            "elif command -v dd >/dev/null 2>&1; then " +
            "dd if=/dev/zero of=\"\$TF\" bs=1M count=$safeMb 2>&1; " +
            "dd if=\"\$TF\" of=/dev/null bs=1M count=$safeMb 2>&1; " +
            "else echo 'BENCH_MISSING_TOOL=disk'; fi; " +
            "rm -f \"\$TF\" 2>/dev/null || true"
    }

    fun buildLinuxGpuBenchmarkCommand(): String =
        "if command -v vkmark >/dev/null 2>&1; then vkmark --size 1280x720 --present-mode immediate; " +
            "elif command -v glmark2 >/dev/null 2>&1; then glmark2 --size 1280x720 --run-forever=0; " +
            "elif command -v glxgears >/dev/null 2>&1; then timeout 5 glxgears -info 2>&1 || true; " +
            "else echo 'BENCH_MISSING_TOOL=gpu'; fi"

    fun buildLinuxFrameLatencyProbeCommand(display: String = ":0"): String {
        val quotedDisplay = shSingleQuote(display.ifBlank { ":0" })
        return "DISPLAY=$quotedDisplay; export DISPLAY; " +
            "if command -v xdpyinfo >/dev/null 2>&1; then " +
            "START=\$(date +%s%N 2>/dev/null || date +%s); " +
            "xdpyinfo >/dev/null 2>&1; RC=\$?; " +
            "END=\$(date +%s%N 2>/dev/null || date +%s); " +
            "echo \"SNAPVM_X11_PROBE rc=\$RC start=\$START end=\$END\"; " +
            "else echo 'BENCH_MISSING_TOOL=x11_probe'; fi"
    }

    // -------------------------------------------------------------------------
    // 2. Wine & QEMU Real Benchmark Commands
    // -------------------------------------------------------------------------

    fun buildWine7zBenchmarkCommand(sevenZipExe: String = "C:\\Program Files\\7-Zip\\7z.exe"): String {
        val clean = sevenZipExe.trim().replace("\"", "")
        return "\"$clean\" b"
    }

    fun buildQemuGuestCpuBenchmarkCommand(osFamily: String): String =
        if (osFamily.contains("win", ignoreCase = true)) {
            "powershell -NoProfile -Command \"\$sw=[System.Diagnostics.Stopwatch]::StartNew(); 1..200000 | ForEach-Object { \$x=[Math]::Sqrt(\$_) } | Out-Null; \$sw.Stop(); Write-Output ('SNAPVM_QEMU_CPU_MS=' + \$sw.ElapsedMilliseconds)\""
        } else {
            buildLinuxCpuBenchmarkCommand(2)
        }

    fun buildQemuGuestDiskBenchmarkCommand(osFamily: String): String =
        if (osFamily.contains("win", ignoreCase = true)) {
            "winsat disk -seq -read -write -drive c"
        } else {
            buildLinuxDiskBenchmarkCommand("/tmp", 32)
        }

    // -------------------------------------------------------------------------
    // 3. Fuzz-Hardened Real Output Parsers (zero NaN/Inf/0-FPS crashes)
    // -------------------------------------------------------------------------

    fun parse7zBenchmarkOutput(raw: String): SevenZipScore? {
        if (raw.isBlank()) return null
        val totRegex = Regex("""(?m)^\s*Tot:\s+\d+\s+\d+\s+(\d+(?:\.\d+)?)\s+(\d+(?:\.\d+)?)""")
        val totLine = totRegex.find(raw)
        if (totLine != null) {
            val comp = totLine.groupValues[1].toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
            val decomp = totLine.groupValues[2].toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
            if (comp != null && decomp != null) {
                return SevenZipScore(comp, decomp, (comp + decomp) / 2.0)
            }
        }
        val avrRegex = Regex("""(?m)^\s*Avr:\s+.*?(\d{2,})\s+(\d{2,})\s*$""")
        val avr = avrRegex.find(raw)
        if (avr != null) {
            val comp = avr.groupValues[1].toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
            val decomp = avr.groupValues[2].toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
            if (comp != null && decomp != null) {
                return SevenZipScore(comp, decomp, (comp + decomp) / 2.0)
            }
        }
        return null
    }

    fun parseSysbenchCpuOutput(raw: String): Double? {
        if (raw.isBlank()) return null
        val match = Regex("""events per second:\s*([0-9]+(?:\.[0-9]+)?)""", RegexOption.IGNORE_CASE).find(raw)
        return match?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
    }

    fun parseDdThroughputOutput(raw: String): DiskIoScore? {
        if (raw.isBlank()) return null
        val rx = Regex("""([0-9]+(?:\.[0-9]+)?)\s*(GB|GiB|MB|MiB|kB|KB|KiB|B)/s""", RegexOption.IGNORE_CASE)
        val rates = rx.findAll(raw).mapNotNull { m ->
            val v = m.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
            if (!v.isFinite() || v <= 0.0) return@mapNotNull null
            when (m.groupValues[2].lowercase(Locale.ROOT)) {
                "gb", "gib" -> v * 1024.0
                "mb", "mib" -> v
                "kb", "kib" -> v / 1024.0
                "b" -> v / (1024.0 * 1024.0)
                else -> null
            }
        }.toList()
        if (rates.isEmpty()) return null
        return DiskIoScore(
            writeMbPerSec = rates.getOrNull(0),
            readMbPerSec = rates.getOrNull(1),
            toolLabel = "dd"
        )
    }

    fun parseFioOutput(raw: String): DiskIoScore? {
        if (raw.isBlank()) return null
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) {
            return runCatching {
                val root = JSONObject(trimmed)
                val job = root.optJSONArray("jobs")?.optJSONObject(0) ?: return@runCatching null
                val readKb = job.optJSONObject("read")?.optDouble("bw", 0.0) ?: 0.0
                val writeKb = job.optJSONObject("write")?.optDouble("bw", 0.0) ?: 0.0
                val readMb = if (readKb.isFinite() && readKb > 0.0) readKb / 1024.0 else null
                val writeMb = if (writeKb.isFinite() && writeKb > 0.0) writeKb / 1024.0 else null
                if (readMb == null && writeMb == null) null else DiskIoScore(readMb, writeMb, "fio")
            }.getOrNull()
        }
        fun extractBw(tag: String): Double? {
            val m = Regex("""(?i)\b$tag:.*?\bBW=([0-9]+(?:\.[0-9]+)?)(GiB|MiB|KiB|GB|MB|KB|B)/s""").find(raw)
                ?: return null
            val v = m.groupValues[1].toDoubleOrNull() ?: return null
            if (!v.isFinite() || v <= 0.0) return null
            return when (m.groupValues[2].lowercase(Locale.ROOT)) {
                "gib", "gb" -> v * 1024.0
                "mib", "mb" -> v
                "kib", "kb" -> v / 1024.0
                "b" -> v / (1024.0 * 1024.0)
                else -> null
            }
        }
        val readMb = extractBw("READ")
        val writeMb = extractBw("WRITE")
        return if (readMb == null && writeMb == null) null else DiskIoScore(readMb, writeMb, "fio")
    }

    fun parseGlmark2OrVkmarkOutput(raw: String): GpuBenchScore? {
        if (raw.isBlank()) return null
        val gl = Regex("""glmark2\s+Score:\s*([0-9]+(?:\.[0-9]+)?)""", RegexOption.IGNORE_CASE).find(raw)
        if (gl != null) {
            val s = gl.groupValues[1].toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
            if (s != null) return GpuBenchScore(s, "glmark2")
        }
        val vk = Regex("""vkmark\s+Score:\s*([0-9]+(?:\.[0-9]+)?)""", RegexOption.IGNORE_CASE).find(raw)
        if (vk != null) {
            val s = vk.groupValues[1].toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
            if (s != null) return GpuBenchScore(s, "vkmark")
        }
        return null
    }

    fun parseX11FrameLatencyMs(raw: String): Double? {
        if (raw.isBlank()) return null
        val m = Regex("""SNAPVM_X11_PROBE\s+rc=(\d+)\s+start=(\d+)\s+end=(\d+)""").find(raw) ?: return null
        val rc = m.groupValues[1].toIntOrNull() ?: return null
        if (rc != 0) return null
        val start = m.groupValues[2].toLongOrNull() ?: return null
        val end = m.groupValues[3].toLongOrNull() ?: return null
        if (end < start) return null
        val diff = end - start
        return if (m.groupValues[2].length >= 16) diff / 1_000_000.0 else diff * 1000.0
    }

    /**
     * Parses DXVK / VKD3D-Proton HUD CSV or key=value logs robustly.
     * Safely discards NaN, Infinity, 0-FPS, negative, empty, or malformed lines.
     */
    fun parseDxvkHudLog(raw: String): HudParseSummary? {
        if (raw.isBlank()) return null
        val fpsSamples = mutableListOf<Double>()
        val ftSamples = mutableListOf<Double>()
        var discarded = 0

        for (rawLine in raw.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val low = line.lowercase(Locale.ROOT)
            if (low.startsWith("fps") && low.contains("frametime") && !low.contains('=') && !low.contains(':')) continue

            var parsedFps: Double? = null
            var parsedFt: Double? = null

            // Style 1: key=value tokens (e.g. "fps=59.8 frametime=16.7ms")
            val fpsKv = Regex("""\bfps\s*[:=]\s*([-+]?[0-9]*\.?[0-9]+|nan|inf|-inf)""", RegexOption.IGNORE_CASE).find(line)
            val ftKv = Regex("""\bframetime\s*[:=]\s*([-+]?[0-9]*\.?[0-9]+|nan|inf|-inf)""", RegexOption.IGNORE_CASE).find(line)
            if (fpsKv != null || ftKv != null) {
                parsedFps = fpsKv?.groupValues?.get(1)?.toDoubleOrNull()
                parsedFt = ftKv?.groupValues?.get(1)?.toDoubleOrNull()
            } else if (line.contains(',')) {
                // Style 2: CSV "fps,frametime" (e.g. "60.2,16.61")
                val parts = line.split(',')
                if (parts.size >= 2) {
                    parsedFps = parts[0].trim().toDoubleOrNull()
                    parsedFt = parts[1].trim().removeSuffix("ms").trim().toDoubleOrNull()
                }
            }

            val fpsPresent = parsedFps != null
            val ftPresent = parsedFt != null
            val fpsValid = fpsPresent && parsedFps!!.isFinite() && parsedFps > 0.0 && parsedFps <= 10_000.0
            val ftValid = ftPresent && parsedFt!!.isFinite() && parsedFt > 0.0 && parsedFt <= 60_000.0

            // Reject if neither metric is valid OR if an explicitly provided field is corrupt (e.g. -5,10 or NaN,16.6)
            if ((!fpsValid && !ftValid) || (fpsPresent && !fpsValid) || (ftPresent && !ftValid)) {
                discarded++
                continue
            }

            val effectiveFps = when {
                fpsValid -> parsedFps!!
                ftValid -> (1000.0 / parsedFt!!).coerceAtMost(10_000.0)
                else -> continue
            }
            val effectiveFt = when {
                ftValid -> parsedFt!!
                else -> 1000.0 / effectiveFps
            }

            if (effectiveFps.isFinite() && effectiveFps > 0.0 && effectiveFt.isFinite() && effectiveFt > 0.0) {
                fpsSamples.add(effectiveFps)
                ftSamples.add(effectiveFt)
            } else {
                discarded++
            }
        }

        if (fpsSamples.isEmpty()) return null
        val avgFps = fpsSamples.average()
        val avgFt = ftSamples.average()
        val spikeThreshold = avgFt * 2.5
        val spikeCount = ftSamples.count { it > spikeThreshold && it > 33.4 }

        return HudParseSummary(
            sampleCount = fpsSamples.size,
            avgFps = avgFps,
            minFps = fpsSamples.minOrNull() ?: 0.0,
            maxFps = fpsSamples.maxOrNull() ?: 0.0,
            avgFrameTimeMs = avgFt,
            p95FrameTimeMs = percentile(ftSamples, 0.95),
            p99FrameTimeMs = percentile(ftSamples, 0.99),
            spikeCount = spikeCount,
            discardedInvalidLines = discarded
        )
    }

    // -------------------------------------------------------------------------
    // 4. Atomic Persistence & Side-by-Side Comparison
    // -------------------------------------------------------------------------

    private fun historyFile(filesDir: File, engineKind: BenchmarkEngineKind, targetId: String): File {
        val safeTarget = targetId.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_-]"), "_").take(64).ifBlank { "default" }
        val dir = File(filesDir, HISTORY_DIR_NAME).apply { mkdirs() }
        return File(dir, "history_${engineKind.id}_$safeTarget.json")
    }

    suspend fun saveRecordAsync(filesDir: File, record: BenchmarkRecord): Boolean = withContext(Dispatchers.IO) {
        saveRecord(filesDir, record)
    }

    fun saveRecord(filesDir: File, record: BenchmarkRecord): Boolean {
        val file = historyFile(filesDir, record.engineKind, record.targetId)
        val existing = loadHistory(filesDir, record.engineKind, record.targetId)
        val updated = (listOf(record) + existing.filterNot { it.id == record.id })
            .sortedByDescending { it.timestampMs }
            .take(MAX_HISTORY_PER_TARGET)
        val arr = JSONArray()
        updated.forEach { arr.put(encodeRecord(it)) }
        return ContainerLockManager.atomicWriteText(file, arr.toString(2))
    }

    suspend fun loadHistoryAsync(
        filesDir: File,
        engineKind: BenchmarkEngineKind,
        targetId: String
    ): List<BenchmarkRecord> = withContext(Dispatchers.IO) {
        loadHistory(filesDir, engineKind, targetId)
    }

    fun loadHistory(
        filesDir: File,
        engineKind: BenchmarkEngineKind,
        targetId: String
    ): List<BenchmarkRecord> {
        val file = historyFile(filesDir, engineKind, targetId)
        if (!file.isFile || file.length() == 0L) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(StandardCharsets.UTF_8))
            val out = mutableListOf<BenchmarkRecord>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { decodeRecord(it) }?.let { out.add(it) }
            }
            out.sortedByDescending { it.timestampMs }
        }.getOrDefault(emptyList())
    }

    fun deleteHistory(filesDir: File, engineKind: BenchmarkEngineKind, targetId: String): Boolean {
        val file = historyFile(filesDir, engineKind, targetId)
        return if (file.exists()) runCatching { file.delete() }.getOrDefault(false) else true
    }

    fun compareRecords(baseline: BenchmarkRecord, candidate: BenchmarkRecord): BenchmarkComparison {
        fun pct(old: Double?, new: Double?): Double? {
            if (old == null || new == null || !old.isFinite() || !new.isFinite() || old <= 0.0) return null
            return ((new - old) / old) * 100.0
        }
        val bootDelta = pct(baseline.bootTimeMs?.toDouble(), candidate.bootTimeMs?.toDouble())
        val cpuDelta = pct(baseline.cpuScore, candidate.cpuScore)
        val writeDelta = pct(baseline.diskWriteMbPerSec, candidate.diskWriteMbPerSec)
        val readDelta = pct(baseline.diskReadMbPerSec, candidate.diskReadMbPerSec)
        val fpsDelta = pct(baseline.avgFps, candidate.avgFps)
        val ftDelta = pct(baseline.frameTimeP95Ms, candidate.frameTimeP95Ms)

        val parts = buildList {
            bootDelta?.let { add(String.format(Locale.US, "boot %+.1f%%", it)) }
            cpuDelta?.let { add(String.format(Locale.US, "cpu %+.1f%%", it)) }
            fpsDelta?.let { add(String.format(Locale.US, "fps %+.1f%%", it)) }
            ftDelta?.let { add(String.format(Locale.US, "p95 %+.1f%%", it)) }
            writeDelta?.let { add(String.format(Locale.US, "diskW %+.1f%%", it)) }
        }
        return BenchmarkComparison(
            baselineId = baseline.id,
            candidateId = candidate.id,
            bootTimeDeltaPct = bootDelta,
            cpuScoreDeltaPct = cpuDelta,
            diskWriteDeltaPct = writeDelta,
            diskReadDeltaPct = readDelta,
            avgFpsDeltaPct = fpsDelta,
            frameTimeP95DeltaPct = ftDelta,
            summaryLine = if (parts.isEmpty()) "No overlapping metrics to compare" else parts.joinToString(" | ")
        )
    }

    fun buildQemuProfileMetricsSummary(
        architecture: String,
        accelerationLabel: String,
        bootTimeMs: Long?,
        fpsCounter: FrameDeliveryCounter
    ): String {
        val (fps, p95) = fpsCounter.snapshot()
        val bootPart = if (bootTimeMs != null && bootTimeMs > 0L) "${bootTimeMs}ms" else "n/a"
        return String.format(
            Locale.US,
            "arch=%s accel=%s boot=%s vncFps=%.1f p95=%.1fms frames=%d",
            architecture, accelerationLabel, bootPart, fps, p95, fpsCounter.totalFrameCount()
        )
    }

    private fun percentile(values: List<Double>, p: Double): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val idx = (ceil(sorted.size * p).roundToInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    private fun shSingleQuote(raw: String): String = "'" + raw.replace("'", "'\"'\"'") + "'"

    private fun encodeRecord(r: BenchmarkRecord): JSONObject = JSONObject().apply {
        put("id", r.id)
        put("engineKind", r.engineKind.id)
        put("targetId", r.targetId)
        put("targetName", r.targetName)
        put("configLabel", r.configLabel)
        put("timestampMs", r.timestampMs)
        r.bootTimeMs?.let { put("bootTimeMs", it) }
        r.cpuScore?.takeIf { it.isFinite() }?.let { put("cpuScore", it) }
        put("cpuLabel", r.cpuLabel)
        r.diskReadMbPerSec?.takeIf { it.isFinite() }?.let { put("diskReadMbPerSec", it) }
        r.diskWriteMbPerSec?.takeIf { it.isFinite() }?.let { put("diskWriteMbPerSec", it) }
        r.gpuScore?.takeIf { it.isFinite() }?.let { put("gpuScore", it) }
        put("gpuLabel", r.gpuLabel)
        r.avgFps?.takeIf { it.isFinite() }?.let { put("avgFps", it) }
        r.minFps?.takeIf { it.isFinite() }?.let { put("minFps", it) }
        r.maxFps?.takeIf { it.isFinite() }?.let { put("maxFps", it) }
        r.frameTimeP95Ms?.takeIf { it.isFinite() }?.let { put("frameTimeP95Ms", it) }
        r.frameLatencyMs?.takeIf { it.isFinite() }?.let { put("frameLatencyMs", it) }
        put("translatorLabel", r.translatorLabel)
        put("accelerationLabel", r.accelerationLabel)
        put("rawLogExcerpt", r.rawLogExcerpt.take(1024))
    }

    private fun decodeRecord(o: JSONObject): BenchmarkRecord? {
        val targetId = o.optString("targetId")
        if (targetId.isBlank()) return null
        fun optFinite(key: String): Double? =
            if (o.has(key) && !o.isNull(key)) o.optDouble(key).takeIf { it.isFinite() } else null
        return BenchmarkRecord(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            engineKind = BenchmarkEngineKind.fromId(o.optString("engineKind")),
            targetId = targetId,
            targetName = o.optString("targetName", targetId),
            configLabel = o.optString("configLabel", ""),
            timestampMs = o.optLong("timestampMs", 0L),
            bootTimeMs = if (o.has("bootTimeMs") && !o.isNull("bootTimeMs")) o.optLong("bootTimeMs") else null,
            cpuScore = optFinite("cpuScore"),
            cpuLabel = o.optString("cpuLabel", ""),
            diskReadMbPerSec = optFinite("diskReadMbPerSec"),
            diskWriteMbPerSec = optFinite("diskWriteMbPerSec"),
            gpuScore = optFinite("gpuScore"),
            gpuLabel = o.optString("gpuLabel", ""),
            avgFps = optFinite("avgFps"),
            minFps = optFinite("minFps"),
            maxFps = optFinite("maxFps"),
            frameTimeP95Ms = optFinite("frameTimeP95Ms"),
            frameLatencyMs = optFinite("frameLatencyMs"),
            translatorLabel = o.optString("translatorLabel", ""),
            accelerationLabel = o.optString("accelerationLabel", ""),
            rawLogExcerpt = o.optString("rawLogExcerpt", "")
        )
    }
}
