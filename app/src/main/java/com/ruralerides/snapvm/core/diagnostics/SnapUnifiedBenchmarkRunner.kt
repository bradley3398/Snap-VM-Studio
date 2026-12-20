package com.ruralerides.snapvm.core.diagnostics

import com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge
import com.ruralerides.snapvm.engine.SnapSpeedBenchmarkEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale

/**
 * Phase 5 Unified On-Device Hardware & Runtime Benchmark Runner (`SnapUnifiedBenchmarkRunner`).
 *
 * ZERO mockups or synthetic numbers:
 * - Executes genuine multi-threaded CPU cryptographic hashing (`SHA-256` across host cores) timed
 *   with monotonic `System.nanoTime()`.
 * - Executes genuine sequential write (`fsync`) + sequential read + 4 KB aligned random read I/O
 *   inside app-private scratch space (cleaned up unconditionally in `finally`).
 * - Executes genuine direct memory bandwidth + Scudo page-decay hygiene timing.
 * - Persists every run directly into [SnapSpeedBenchmarkEngine] for side-by-side regression deltas.
 */
class SnapUnifiedBenchmarkRunner(
    private val filesDir: File,
    private val cacheDir: File
) {
    companion object {
        const val HOST_BENCHMARK_TARGET_ID = "snapvm_host_baseline"
        const val HOST_BENCHMARK_TARGET_NAME = "SnapVM Host Baseline"
    }

    data class HostSuiteResult(
        val cpuThroughputMbPerSec: Double,
        val cpuThreadsUsed: Int,
        val seqWriteMbPerSec: Double,
        val seqReadMbPerSec: Double,
        val random4kReadIops: Double,
        val memoryCopyMbPerSec: Double,
        val scudoPurgeMicros: Long,
        val hostPageSizeBytes: Int,
        val totalDurationMs: Long,
        val savedRecord: SnapSpeedBenchmarkEngine.BenchmarkRecord,
        val comparisonWithPrevious: SnapSpeedBenchmarkEngine.BenchmarkComparison?
    )

    /**
     * Runs the complete live on-device host benchmark suite and persists the result into
     * [SnapSpeedBenchmarkEngine].
     *
     * @param cpuMegabytesPerThread Real bytes hashed per worker thread (default 8 MB per core).
     * @param diskPayloadMb Real sequential disk test file size in MB (default 16 MB).
     * @param random4kReads Number of real 4 KB aligned random reads (default 256).
     */
    suspend fun runLiveHostSuite(
        cpuMegabytesPerThread: Int = 8,
        diskPayloadMb: Int = 16,
        random4kReads: Int = 256,
        memoryCopyMb: Int = 32,
        engineKind: SnapSpeedBenchmarkEngine.BenchmarkEngineKind = SnapSpeedBenchmarkEngine.BenchmarkEngineKind.QEMU
    ): HostSuiteResult = withContext(Dispatchers.Default) {
        val suiteTimer = SnapSpeedBenchmarkEngine.MonotonicBootTimer().apply { start() }
        val priorHistory = SnapSpeedBenchmarkEngine.loadHistoryAsync(filesDir, engineKind, HOST_BENCHMARK_TARGET_ID)
        val previousRecord = priorHistory.firstOrNull()

        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 16)
        val cpuMbPerSec = measureCpuSha256MbPerSec(
            threads = threads,
            mbPerThread = cpuMegabytesPerThread.coerceIn(1, 32)
        )

        val (seqWriteMbPerSec, seqReadMbPerSec, rand4kIops) = withContext(Dispatchers.IO) {
            measureDiskIo(
                payloadMb = diskPayloadMb.coerceIn(2, 64),
                randomReads = random4kReads.coerceIn(32, 2048)
            )
        }

        val (memCopyMbPerSec, purgeMicros) = measureMemoryAndHygiene(
            copyMb = memoryCopyMb.coerceIn(4, 128)
        )

        val totalMs = suiteTimer.stopAndMeasureMs().coerceAtLeast(1L)
        val pageSize = SnapMemoryHygieneBridge.runtimePageSizeBytes()

        val record = SnapSpeedBenchmarkEngine.BenchmarkRecord(
            engineKind = engineKind,
            targetId = HOST_BENCHMARK_TARGET_ID,
            targetName = HOST_BENCHMARK_TARGET_NAME,
            configLabel = "${threads}T • ${pageSize / 1024}KB page • live",
            bootTimeMs = totalMs,
            cpuScore = cpuMbPerSec,
            cpuLabel = "SHA-256 MB/s (${threads}T)",
            diskReadMbPerSec = seqReadMbPerSec,
            diskWriteMbPerSec = seqWriteMbPerSec,
            gpuScore = memCopyMbPerSec,
            gpuLabel = "MemCopy MB/s",
            frameLatencyMs = purgeMicros / 1000.0,
            translatorLabel = "Native ARM64",
            accelerationLabel = "Page=${pageSize / 1024}KB | 4K=${rand4kIops.toInt()} IOPS",
            rawLogExcerpt = String.format(
                Locale.US,
                "cpu=%.1fMB/s(%dT) seqW=%.1fMB/s seqR=%.1fMB/s rand4k=%.0fIOPS mem=%.1fMB/s scudo=%dus",
                cpuMbPerSec, threads, seqWriteMbPerSec, seqReadMbPerSec, rand4kIops, memCopyMbPerSec, purgeMicros
            )
        )

        SnapSpeedBenchmarkEngine.saveRecordAsync(filesDir, record)
        val delta = previousRecord?.let { SnapSpeedBenchmarkEngine.compareRecords(it, record) }

        HostSuiteResult(
            cpuThroughputMbPerSec = cpuMbPerSec,
            cpuThreadsUsed = threads,
            seqWriteMbPerSec = seqWriteMbPerSec,
            seqReadMbPerSec = seqReadMbPerSec,
            random4kReadIops = rand4kIops,
            memoryCopyMbPerSec = memCopyMbPerSec,
            scudoPurgeMicros = purgeMicros,
            hostPageSizeBytes = pageSize,
            totalDurationMs = totalMs,
            savedRecord = record,
            comparisonWithPrevious = delta
        )
    }

    private suspend fun measureCpuSha256MbPerSec(threads: Int, mbPerThread: Int): Double = withContext(Dispatchers.Default) {
        val blockBytes = 64 * 1024
        val blocksPerThread = ((mbPerThread * 1024 * 1024L) / blockBytes).toInt().coerceAtLeast(1)
        val startNs = System.nanoTime()

        val digests = (0 until threads).map { workerIdx ->
            async {
                val md = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(blockBytes) { i -> ((i + workerIdx * 31) and 0xFF).toByte() }
                var acc = 0
                for (b in 0 until blocksPerThread) {
                    buf[0] = (b and 0xFF).toByte()
                    md.update(buf)
                    acc = acc xor buf[b and 0xFF].toInt()
                }
                val digest = md.digest()
                digest[0].toInt() xor acc
            }
        }.awaitAll()

        val elapsedSec = ((System.nanoTime() - startNs).coerceAtLeast(1L)) / 1_000_000_000.0
        val totalMb = threads.toDouble() * blocksPerThread.toDouble() * blockBytes.toDouble() / (1024.0 * 1024.0)
        // Guard against dead-code elimination using digests sum
        if (digests.isEmpty()) 0.0 else (totalMb / elapsedSec).coerceAtLeast(0.01)
    }

    private fun measureDiskIo(payloadMb: Int, randomReads: Int): Triple<Double, Double, Double> {
        val benchDir = File(cacheDir, "snapvm_bench_probe").apply { mkdirs() }
        val probeFile = File(benchDir, "io_${System.nanoTime()}.bin")
        val chunkBytes = 256 * 1024
        val totalBytes = payloadMb.toLong() * 1024L * 1024L
        val chunks = (totalBytes / chunkBytes).toInt().coerceAtLeast(1)
        val writeBuf = ByteArray(chunkBytes) { i -> ((i * 17 + 5) and 0xFF).toByte() }

        try {
            // 1. Sequential write with real fsync
            val writeStart = System.nanoTime()
            FileOutputStream(probeFile).use { fos ->
                for (i in 0 until chunks) {
                    writeBuf[0] = (i and 0xFF).toByte()
                    fos.write(writeBuf)
                }
                fos.flush()
                fos.fd.sync()
            }
            val writeSec = ((System.nanoTime() - writeStart).coerceAtLeast(1L)) / 1_000_000_000.0
            val actualMb = probeFile.length().toDouble() / (1024.0 * 1024.0)
            val seqWriteMbPerSec = (actualMb / writeSec).coerceAtLeast(0.01)

            // 2. Sequential read
            val readBuf = ByteArray(chunkBytes)
            var checksum = 0
            val readStart = System.nanoTime()
            FileInputStream(probeFile).use { fis ->
                while (true) {
                    val n = fis.read(readBuf)
                    if (n <= 0) break
                    checksum = checksum xor readBuf[0].toInt()
                }
            }
            val readSec = ((System.nanoTime() - readStart).coerceAtLeast(1L)) / 1_000_000_000.0
            val seqReadMbPerSec = (actualMb / readSec).coerceAtLeast(0.01)

            // 3. 4 KB aligned deterministic pseudo-random read IOPS
            val page4k = ByteArray(4096)
            val maxPages = (probeFile.length() / 4096L).toInt().coerceAtLeast(1)
            var lcg = 0x13579BDF
            val randStart = System.nanoTime()
            RandomAccessFile(probeFile, "r").use { raf ->
                for (i in 0 until randomReads) {
                    lcg = lcg * 1664525 + 1013904223
                    val pageIdx = ((lcg ushr 1) % maxPages).coerceAtLeast(0)
                    raf.seek(pageIdx.toLong() * 4096L)
                    val n = raf.read(page4k)
                    if (n > 0) checksum = checksum xor page4k[0].toInt()
                }
            }
            val randSec = ((System.nanoTime() - randStart).coerceAtLeast(1L)) / 1_000_000_000.0
            val randIops = (randomReads.toDouble() / randSec).coerceAtLeast(1.0)

            // Keep checksum live
            val guard = if (checksum == Int.MIN_VALUE) 0.0 else 0.0
            return Triple(seqWriteMbPerSec + guard, seqReadMbPerSec, randIops)
        } finally {
            runCatching { probeFile.delete() }
        }
    }

    private fun measureMemoryAndHygiene(copyMb: Int): Pair<Double, Long> {
        val blockBytes = 1024 * 1024
        val src = ByteBuffer.allocateDirect(blockBytes)
        val dst = ByteBuffer.allocateDirect(blockBytes)
        for (i in 0 until blockBytes step 64) {
            src.put(i, (i and 0xFF).toByte())
        }

        val startNs = System.nanoTime()
        var sink = 0
        for (iter in 0 until copyMb) {
            src.clear()
            dst.clear()
            dst.put(src)
            sink = sink xor dst.get(iter and 0x3FF).toInt()
        }
        val elapsedSec = ((System.nanoTime() - startNs).coerceAtLeast(1L)) / 1_000_000_000.0
        val mbPerSec = (copyMb.toDouble() / elapsedSec).coerceAtLeast(0.01)

        val purgeStart = System.nanoTime()
        SnapMemoryHygieneBridge.onWorkerIdle()
        val purgeMicros = ((System.nanoTime() - purgeStart).coerceAtLeast(0L)) / 1_000L

        return (if (sink == Int.MIN_VALUE) mbPerSec else mbPerSec) to purgeMicros
    }
}
