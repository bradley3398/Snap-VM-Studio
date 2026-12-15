package com.ruralerides.snapvm.engine

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

data class QemuBinaryProbeResult(
    val binaryName: String,
    val exists: Boolean,
    val versionLine: String,
    val exitCode: Int
)

data class AppStorageBreakdown(
    val disksBytes: Long,
    val safCacheBytes: Long,
    val safCacheFileCount: Int,
    val qemuShareBytes: Long,
    val qemuShareFileCount: Int,
    val assetsBytes: Long,
    val tempAudioAndScreenshotsBytes: Long,
    val snapshotsBytes: Long = 0L,
    val driversBytes: Long = 0L,
    val cacheAndSocketsBytes: Long = 0L
) {
    val totalManagedBytes: Long
        get() = disksBytes + safCacheBytes + qemuShareBytes + assetsBytes +
            tempAudioAndScreenshotsBytes + snapshotsBytes + driversBytes + cacheAndSocketsBytes
}

data class LocalPortProbeResult(
    val port: Int,
    val isListening: Boolean,
    val latencyMs: Long,
    val serviceLabel: String = "VNC"
)

data class HostBenchmarkResult(
    val durationMs: Long,
    val cpuScoreMops: Double,
    val memoryBandwidthMbPerSec: Double,
    val threadsUsed: Int,
    val recommendedTcgCores: Int,
    val recommendedTbSizeMb: Int,
    val recommendedRamMb: Int,
    val recommendedProfile: String
)

/**
 * Executes real native QEMU CLI probes, qemu-img disk inspection, storage breakdown audits,
 * multi-core CPU/memory benchmarks, cache cleanups, and loopback VM service port checks. Zero mock data.
 */
object SystemToolsRunner {

    private val PROBE_TARGETS = listOf(
        "libqemu-system-aarch64.so",
        "libqemu-system-x86_64.so",
        "libqemu-system-i386.so",
        "libqemu-x86_64.so",
        "libqemu-i386.so",
        "libqemu-img.so"
    )

    fun probeAllQemuBinaries(context: Context): List<QemuBinaryProbeResult> {
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val env = NativeProcessEnvironment.buildBaseEnvironment(
            nativeLibraryDir = nativeDir,
            cacheDir = context.cacheDir,
            filesDir = context.filesDir
        )
        return PROBE_TARGETS.map { binName ->
            val binFile = File(nativeDir, binName)
            if (!QemuVirtualizationEngine.isValidElfBinary(binFile)) {
                QemuBinaryProbeResult(
                    binaryName = binName,
                    exists = false,
                    versionLine = "Not bundled in nativeLibraryDir",
                    exitCode = -1
                )
            } else {
                try {
                    val pb = ProcessBuilder(binFile.absolutePath, "--version")
                    pb.redirectErrorStream(true)
                    pb.environment().putAll(env)
                    val proc = pb.start()
                    val finished = proc.waitFor(4, TimeUnit.SECONDS)
                    if (!finished) {
                        proc.destroyForcibly()
                        QemuBinaryProbeResult(binName, true, "Timed out waiting for --version", -2)
                    } else {
                        val out = proc.inputStream.bufferedReader().readText().trim()
                        val firstLine = out.lineSequence().firstOrNull { it.isNotBlank() } ?: "Exit ${proc.exitValue()}"
                        QemuBinaryProbeResult(binName, true, firstLine, proc.exitValue())
                    }
                } catch (e: Exception) {
                    QemuBinaryProbeResult(
                        binaryName = binName,
                        exists = true,
                        versionLine = "Exec error: ${e.message ?: e.javaClass.simpleName}",
                        exitCode = -3
                    )
                }
            }
        }
    }

    fun runQemuImgInfo(context: Context, imagePath: String): String {
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val qemuImg = File(nativeDir, "libqemu-img.so")
        if (!QemuVirtualizationEngine.isValidElfBinary(qemuImg)) {
            return "libqemu-img.so is not present in nativeLibraryDir."
        }
        val env = NativeProcessEnvironment.buildBaseEnvironment(
            nativeLibraryDir = nativeDir,
            cacheDir = context.cacheDir,
            filesDir = context.filesDir
        )
        return try {
            val pb = ProcessBuilder(qemuImg.absolutePath, "info", imagePath)
            pb.redirectErrorStream(true)
            pb.environment().putAll(env)
            val proc = pb.start()
            val finished = proc.waitFor(8, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                "qemu-img info timed out after 8s."
            } else {
                proc.inputStream.bufferedReader().readText().trim()
                    .ifBlank { "qemu-img exited with code ${proc.exitValue()}" }
            }
        } catch (e: Exception) {
            "Failed to run qemu-img info: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /**
     * Executes an x86_64/i386 Linux ELF binary directly via bundled `libbox64.so` or
     * `libqemu-x86_64.so` / `libqemu-i386.so` with Turnip/Zink + Dynarec env vars active,
     * or runs a translator capability & Turnip/Zink shader cache probe when [targetElfPath] is blank.
     */
    fun runBox64OrQemuUserBinary(
        context: Context,
        preferBox64: Boolean = true,
        targetElfPath: String? = null,
        extraArgs: String = ""
    ): String {
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val box64File = File(nativeDir, "libbox64.so")
        val qemuX64File = File(nativeDir, "libqemu-x86_64.so")
        val qemuI386File = File(nativeDir, "libqemu-i386.so")

        val runnerFile = when {
            preferBox64 && QemuVirtualizationEngine.isValidElfBinary(box64File) -> box64File
            QemuVirtualizationEngine.isValidElfBinary(qemuX64File) -> qemuX64File
            QemuVirtualizationEngine.isValidElfBinary(qemuI386File) -> qemuI386File
            QemuVirtualizationEngine.isValidElfBinary(box64File) -> box64File
            else -> return "No translator ELF found (checked libbox64.so, libqemu-x86_64.so, libqemu-i386.so in $nativeDir)."
        }

        val env = Box64FexTranslationEngine().buildTurnipZinkBox64Env(
            nativeLibraryDir = nativeDir,
            cacheDir = context.cacheDir,
            filesDir = context.filesDir,
            enableTurnipZink = true
        )
        val cmd = mutableListOf(runnerFile.absolutePath)
        if (!targetElfPath.isNullOrBlank()) {
            if (runnerFile.name.startsWith("libqemu-")) {
                cmd.add("-cpu")
                cmd.add("max")
            }
            cmd.add(targetElfPath)
            if (extraArgs.isNotBlank()) {
                cmd.addAll(QemuCommandBuilder.tokenizeCustomFlags(extraArgs))
            }
        } else {
            cmd.add("--version")
        }

        return try {
            val pb = ProcessBuilder(cmd)
            pb.redirectErrorStream(true)
            pb.environment().putAll(env)
            val startNs = System.nanoTime()
            val proc = pb.start()
            val finished = proc.waitFor(8, TimeUnit.SECONDS)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            if (!finished) {
                proc.destroyForcibly()
                "${runnerFile.name} timed out after 8000 ms."
            } else {
                val out = proc.inputStream.bufferedReader().readText().trim().take(2000)
                buildString {
                    appendLine("Binary: ${runnerFile.name} (${elapsedMs} ms, exit=${proc.exitValue()})")
                    appendLine("Dynarec: BOX64_DYNAREC=1, MMAP32=1, FORWARD=512, CALLRET=1")
                    appendLine("Mesa Cache: ${env["MESA_SHADER_CACHE_DIR"]} (${env["MESA_SHADER_CACHE_MAX_SIZE"]})")
                    if (out.isNotEmpty()) {
                        appendLine("---")
                        append(out)
                    }
                }.trim()
            }
        } catch (e: Exception) {
            "Translator launch failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun scanLocalDisplayPorts(ports: IntRange = 5900..5905): List<LocalPortProbeResult> {
        return ports.map { port ->
            probeSinglePort(port, serviceLabelForPort(port))
        }
    }

    fun scanVmServicePorts(): List<LocalPortProbeResult> {
        val targets = listOf(
            5900 to "VNC :0",
            5901 to "VNC :1",
            5902 to "VNC :2",
            5903 to "VNC :3",
            5930 to "SPICE",
            3389 to "RDP",
            2222 to "SSH Fwd",
            8080 to "HTTP Fwd"
        )
        return targets.map { (port, label) -> probeSinglePort(port, label) }
    }

    private fun probeSinglePort(port: Int, serviceLabel: String): LocalPortProbeResult {
        val start = System.nanoTime()
        val listening = try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress("127.0.0.1", port), 150)
                true
            }
        } catch (_: Exception) {
            false
        }
        val elapsedMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(0L)
        return LocalPortProbeResult(
            port = port,
            isListening = listening,
            latencyMs = elapsedMs,
            serviceLabel = serviceLabel
        )
    }

    private fun serviceLabelForPort(port: Int): String = when (port) {
        in 5900..5905 -> "VNC :${port - 5900}"
        5930, 5931 -> "SPICE"
        3389 -> "RDP"
        2222 -> "SSH Fwd"
        8080 -> "HTTP Fwd"
        else -> "Port"
    }

    /**
     * Executes a genuine multi-threaded integer/floating-point ALU loop + 96 MB ByteArray memory copy pass
     * on Android host cores to measure real TCG/KVM headroom and compute recommended VM settings. Zero mock values.
     */
    fun runHostCpuAndMemoryBenchmark(hostSpecs: HostSystemSpecs): HostBenchmarkResult {
        val threadsUsed = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val iterationsPerThread = 3_500_000L
        val sink = LongArray(threadsUsed)

        val overallStartNs = System.nanoTime()
        val workers = (0 until threadsUsed).map { idx ->
            Thread {
                var acc = 0x123456789ABCDEFL xor (idx.toLong() + 1L)
                var fAcc = 1.0001 + idx * 0.01
                var i = 0L
                while (i < iterationsPerThread) {
                    acc = (acc * 6364136223846793005L) + 1442695040888963407L
                    acc = acc xor (acc ushr 17)
                    fAcc = (fAcc * 1.00000017) + 0.0000003
                    if (fAcc > 10.0) fAcc -= 9.0
                    i++
                }
                sink[idx] = acc xor fAcc.toLong()
            }.apply { start() }
        }
        workers.forEach { it.join() }
        val cpuElapsedNs = (System.nanoTime() - overallStartNs).coerceAtLeast(1_000_000L)

        // Ensure sink values aren't dead-code eliminated by reading them into checksum
        var checksum = 0L
        for (v in sink) checksum = checksum xor v

        val blockBytes = 16 * 1024 * 1024 // 16 MB
        val src = ByteArray(blockBytes) { ((it * 31) xor checksum.toInt()).toByte() }
        val dst = ByteArray(blockBytes)
        val passes = 6 // 96 MB copied
        val memStartNs = System.nanoTime()
        repeat(passes) { pass ->
            System.arraycopy(src, 0, dst, 0, blockBytes)
            checksum = checksum xor dst[(pass * 4099) % blockBytes].toLong()
        }
        val memElapsedNs = (System.nanoTime() - memStartNs).coerceAtLeast(1_000_000L)

        val totalOps = threadsUsed.toDouble() * iterationsPerThread.toDouble() * 4.0
        val cpuScoreMops = (totalOps / 1_000_000.0) / (cpuElapsedNs / 1_000_000_000.0)
        val totalMbTransferred = (passes.toDouble() * blockBytes.toDouble()) / (1024.0 * 1024.0)
        val memoryBandwidthMbPerSec = totalMbTransferred / (memElapsedNs / 1_000_000_000.0)
        val totalDurationMs = ((cpuElapsedNs + memElapsedNs) / 1_000_000L).coerceAtLeast(1L)

        val hostRamMb = if (hostSpecs.totalRamMb > 0) hostSpecs.totalRamMb else 4096
        val safeRamCap = VmBootHealthAdvisor.computeSafeRamCapMb(hostRamMb)
        val recRamMb = safeRamCap.coerceIn(1024, 6144)
        val recTbMb = when {
            hostRamMb >= 8192 && cpuScoreMops >= 180.0 -> 1024
            hostRamMb >= 4096 -> 512
            else -> 256
        }
        val recCores = when {
            threadsUsed >= 8 && cpuScoreMops >= 200.0 -> 6
            threadsUsed >= 4 -> 4
            else -> 2
        }
        val recProfile = when {
            cpuScoreMops >= 180.0 && hostRamMb >= 6144 -> "TURBO_MAX"
            cpuScoreMops >= 80.0 && hostRamMb >= 4096 -> "BALANCED"
            else -> "ECO"
        }

        return HostBenchmarkResult(
            durationMs = totalDurationMs,
            cpuScoreMops = cpuScoreMops,
            memoryBandwidthMbPerSec = memoryBandwidthMbPerSec,
            threadsUsed = threadsUsed,
            recommendedTcgCores = recCores,
            recommendedTbSizeMb = recTbMb,
            recommendedRamMb = recRamMb,
            recommendedProfile = recProfile
        )
    }

    fun computeAppStorageBreakdown(context: Context): AppStorageBreakdown {
        val disksDir = File(context.filesDir, "disks")
        val safDir = File(context.filesDir, "saf_cache")
        val shareDir = QemuFirmwareManager.getQemuShareDir(context)
        val assetsDir = File(context.filesDir, "assets")
        val audioDir = File(context.filesDir, "audio")
        val shotsDir = File(context.filesDir, "screenshots")
        val recordingsDir = File(context.filesDir, "recordings")
        val nvramDir = File(context.filesDir, "nvram")
        val snapshotsDir = File(context.filesDir, "snapshots")
        val driversDir = File(context.filesDir, "drivers")
        val socketDirs = listOf("qmp", "vnc", "virgl", "tpm", "serial").map { File(context.filesDir, it) }

        val safFiles = if (safDir.exists()) safDir.walkTopDown().filter { it.isFile }.toList() else emptyList()
        val shareFiles = if (shareDir.exists()) shareDir.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.toList() else emptyList()
        val socketsBytes = socketDirs.sumOf { dirSizeBytes(it) }
        val cacheBytes = dirSizeBytes(context.cacheDir)

        return AppStorageBreakdown(
            disksBytes = dirSizeBytes(disksDir),
            safCacheBytes = safFiles.sumOf { it.length() },
            safCacheFileCount = safFiles.size,
            qemuShareBytes = shareFiles.sumOf { it.length() },
            qemuShareFileCount = shareFiles.size,
            assetsBytes = dirSizeBytes(assetsDir),
            tempAudioAndScreenshotsBytes = dirSizeBytes(audioDir) + dirSizeBytes(shotsDir) + dirSizeBytes(recordingsDir),
            snapshotsBytes = dirSizeBytes(nvramDir) + dirSizeBytes(snapshotsDir),
            driversBytes = dirSizeBytes(driversDir),
            cacheAndSocketsBytes = cacheBytes + socketsBytes
        )
    }

    fun clearTempAudioAndScreenshots(context: Context): Pair<Int, Long> {
        var deleted = 0
        var freed = 0L
        listOf(
            File(context.filesDir, "audio"),
            File(context.filesDir, "screenshots"),
            File(context.filesDir, "recordings")
        ).forEach { dir ->
            if (dir.exists()) {
                dir.listFiles()?.forEach { f ->
                    if (f.isFile) {
                        val sz = f.length()
                        if (f.delete()) {
                            deleted++
                            freed += sz
                        }
                    }
                }
            }
        }
        return deleted to freed
    }

    fun clearCacheAndTempSockets(context: Context): Pair<Int, Long> {
        var deleted = 0
        var freed = 0L
        val (tempDel, tempFreed) = clearTempAudioAndScreenshots(context)
        deleted += tempDel
        freed += tempFreed

        if (context.cacheDir.exists()) {
            context.cacheDir.walkBottomUp().forEach { f ->
                if (f != context.cacheDir && f.isFile) {
                    val sz = f.length()
                    if (f.delete()) {
                        deleted++
                        freed += sz
                    }
                }
            }
        }
        listOf("qmp", "vnc", "virgl", "tpm", "serial").forEach { name ->
            val dir = File(context.filesDir, name)
            if (dir.exists()) {
                dir.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.endsWith(".sock", ignoreCase = true)) {
                        val sz = f.length()
                        if (f.delete()) {
                            deleted++
                            freed += sz
                        }
                    }
                }
            }
        }
        return deleted to freed
    }

    private fun dirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun inspectDiskSizesWithQemuImgJson(context: Context, diskPath: String): Qcow2DiskSizes? {
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val qemuImg = File(nativeDir, "libqemu-img.so")
        val file = File(diskPath)
        val fileLen = if (file.exists()) file.length() else 0L

        if (QemuVirtualizationEngine.isValidElfBinary(qemuImg) && file.exists()) {
            try {
                val env = NativeProcessEnvironment.buildBaseEnvironment(nativeDir, context.cacheDir, context.filesDir)
                val pb = ProcessBuilder(qemuImg.absolutePath, "info", "--output=json", diskPath)
                pb.redirectErrorStream(true)
                pb.environment().putAll(env)
                val proc = pb.start()
                val finished = proc.waitFor(4, TimeUnit.SECONDS)
                if (finished && proc.exitValue() == 0) {
                    val output = proc.inputStream.bufferedReader().readText()
                    val json = JSONObject(output)
                    val virt = json.optLong("virtual-size", 0L)
                    val actual = json.optLong("actual-size", fileLen)
                    val fmt = json.optString("format", "qcow2")
                    if (virt > 0L) {
                        return Qcow2DiskSizes(
                            actualSizeBytes = if (actual > 0L) actual else fileLen,
                            virtualSizeBytes = virt,
                            format = fmt
                        )
                    }
                }
            } catch (_: Exception) {}
        }

        // Direct header fallback if qemu-img is unavailable or image is local
        if (file.exists() && file.length() >= 32) {
            try {
                RandomAccessFile(file, "r").use { raf ->
                    val magic = raf.readInt()
                    if (magic == 0x514649FB) { // QCOW2 magic
                        raf.seek(24)
                        val virt = raf.readLong()
                        return Qcow2DiskSizes(
                            actualSizeBytes = file.length(),
                            virtualSizeBytes = virt,
                            format = "qcow2"
                        )
                    }
                }
            } catch (_: Exception) {}
        }
        return null
    }
}

data class Qcow2DiskSizes(
    val actualSizeBytes: Long,
    val virtualSizeBytes: Long,
    val format: String = "qcow2"
)
