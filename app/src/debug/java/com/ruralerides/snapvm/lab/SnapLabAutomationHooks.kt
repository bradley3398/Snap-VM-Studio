package com.ruralerides.snapvm.lab

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Process
import java.io.File
import java.io.FileInputStream
import java.net.InetSocketAddress
import java.net.Socket
import org.json.JSONArray
import org.json.JSONObject

/**
 * Debug-only Real-Device Automated QA Lab Hooks.
 *
 * This class is strictly compiled into debug builds and androidTest targets (located in `src/debug/`),
 * guaranteeing zero debug hooks, debug receivers, or test instrumentation are ever shipped in release APKs.
 */
object SnapLabAutomationHooks {

    private const val TAG = "SnapLabHooks"
    private const val DEFAULT_TIMEOUT_SEC = 30

    /**
     * Arguments supplied to test runner via `am instrument -e <key> <value>`
     * or [androidx.test.platform.app.InstrumentationRegistry.getArguments].
     */
    data class LabTestArguments(
        val engine: String = "ui_crawl", // "wine" | "linux" | "qemu" | "ui_crawl"
        val profile: String = "default",
        val timeoutSec: Int = DEFAULT_TIMEOUT_SEC,
        val workload: String = ""
    ) {
        companion object {
            fun fromBundle(bundle: Bundle?): LabTestArguments {
                if (bundle == null) return LabTestArguments()
                val engineArg = bundle.getString("engine", "ui_crawl").trim().lowercase()
                val profileArg = bundle.getString("profile", "default").trim()
                val timeoutArg = bundle.getString("timeoutSec")?.toIntOrNull()
                    ?: bundle.getInt("timeoutSec", DEFAULT_TIMEOUT_SEC)
                val workloadArg = bundle.getString("workload", "").trim()
                return LabTestArguments(
                    engine = engineArg,
                    profile = profileArg,
                    timeoutSec = timeoutArg.coerceIn(5, 600),
                    workload = workloadArg
                )
            }
        }
    }

    /**
     * Structured real-device telemetry snapshot saved to `snapvm_lab/<test_name>.json`.
     */
    data class LabTelemetrySnapshot(
        val testName: String,
        val timestampMs: Long = System.currentTimeMillis(),
        val engine: String,
        val cpuMask: String,
        val activeCoreCount: Int,
        val gpuVendor: String,
        val gpuTier: String,
        val ldLibraryPathLeaks: List<String>,
        val seccompMode: String,
        val x11Transport: String,
        val qmpStatus: String = "n/a",
        val qemuPciTree: List<String> = emptyList(),
        val wineSyncMechanism: String = "n/a",
        val turnipIcdPath: String = "",
        val activePids: List<Int> = emptyList(),
        val rssKb: Long = 0L,
        val heapAllocatedMb: Long = 0L,
        val extraNotes: Map<String, String> = emptyMap()
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("testName", testName)
            put("timestampMs", timestampMs)
            put("engine", engine)
            put("cpuMask", cpuMask)
            put("activeCoreCount", activeCoreCount)
            put("gpuVendor", gpuVendor)
            put("gpuTier", gpuTier)
            put("ldLibraryPathLeaks", JSONArray(ldLibraryPathLeaks))
            put("seccompMode", seccompMode)
            put("x11Transport", x11Transport)
            put("qmpStatus", qmpStatus)
            put("qemuPciTree", JSONArray(qemuPciTree))
            put("wineSyncMechanism", wineSyncMechanism)
            put("turnipIcdPath", turnipIcdPath)
            put("activePids", JSONArray(activePids))
            put("rssKb", rssKb)
            put("heapAllocatedMb", heapAllocatedMb)
            val notesObj = JSONObject()
            extraNotes.forEach { (k, v) -> notesObj.put(k, v) }
            put("extraNotes", notesObj)
        }
    }

    /**
     * Reads CPU topology: returns online core mask (e.g. "0-7") and total available processors.
     */
    fun readCpuTopology(): Pair<String, Int> {
        val onlineFile = File("/sys/devices/system/cpu/online")
        val mask = if (onlineFile.canRead()) {
            runCatching { onlineFile.readText().trim() }.getOrDefault("0-7")
        } else {
            val presentFile = File("/sys/devices/system/cpu/present")
            if (presentFile.canRead()) {
                runCatching { presentFile.readText().trim() }.getOrDefault("0-7")
            } else {
                "0-${Runtime.getRuntime().availableProcessors() - 1}"
            }
        }
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        return mask to cores
    }

    /**
     * Reads real Seccomp filter status from `/proc/self/status`.
     * Seccomp: 0 = disabled, 1 = strict, 2 = filter (Android standard).
     */
    fun readSeccompMode(): String {
        val statusFile = File("/proc/self/status")
        if (!statusFile.canRead()) return "unknown"
        return runCatching {
            statusFile.useLines { lines ->
                for (line in lines) {
                    if (line.startsWith("Seccomp:", ignoreCase = true)) {
                        val mode = line.substringAfter(":").trim()
                        return@useLines when (mode) {
                            "0" -> "0 (disabled)"
                            "1" -> "1 (strict)"
                            "2" -> "2 (filter)"
                            else -> mode
                        }
                    }
                }
                "not_reported"
            }
        }.getOrDefault("read_error")
    }

    /**
     * Detects LD_LIBRARY_PATH leaks: checks if vendor proprietary GL paths or forbidden traversal paths leak.
     * When Turnip ICD is active, proprietary Adreno/Mali Vulkan ICDs must not contaminate the environment.
     */
    fun detectLdLibraryLeaks(
        activeLdLibraryPath: String?,
        isTurnipActive: Boolean = false
    ): List<String> {
        val leaks = mutableListOf<String>()
        if (activeLdLibraryPath.isNullOrBlank()) return leaks

        val paths = activeLdLibraryPath.split(':').map { it.trim() }.filter { it.isNotEmpty() }
        for (path in paths) {
            // Check path traversal
            if (path.contains("..")) {
                leaks.add("TRAVERSAL_PATH:$path")
            }
            // Check non-existent directory leak
            val dir = File(path)
            if (!dir.exists()) {
                leaks.add("NON_EXISTENT_DIR:$path")
            }
            // When Turnip is explicitly requested, vendor proprietary Vulkan paths must not be prioritized
            if (isTurnipActive && (path.contains("/vendor/lib64/hw") || path.contains("vulkan.adreno.so"))) {
                leaks.add("VENDOR_PROP_OVERRIDE:$path")
            }
        }
        return leaks
    }

    /**
     * Inspects active X11 transport: checks abstract / filesystem Unix socket, or loopback TCP 6000.
     */
    fun inspectX11Transport(filesDir: File? = null): String {
        // Check Unix domain socket in filesDir/tmp/.X11-unix/X0 or /tmp/.X11-unix/X0
        val socketCandidates = listOfNotNull(
            filesDir?.let { File(it, "tmp/.X11-unix/X0") },
            File("/data/data/com.ruralerides.snapvm/files/tmp/.X11-unix/X0"),
            File("/tmp/.X11-unix/X0")
        )
        for (sock in socketCandidates) {
            if (sock.exists()) {
                return "unix_shm"
            }
        }

        // Test TCP port 6000 loopback
        var tcpReachable = false
        runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", 6000), 200)
                tcpReachable = true
            }
        }
        if (tcpReachable) return "tcp"

        return "none_or_abstract"
    }

    /**
     * Reads process VmRSS (Resident Set Size) in KB from `/proc/self/statm` or `/proc/self/status`.
     */
    fun readProcessRssKb(): Long {
        val statm = File("/proc/self/statm")
        if (statm.canRead()) {
            val parts = runCatching { statm.readText().trim().split("\\s+".toRegex()) }.getOrNull()
            if (parts != null && parts.size >= 2) {
                val pages = parts[1].toLongOrNull() ?: 0L
                return pages * 4L // 4KB page standard
            }
        }
        return 0L
    }

    /**
     * Reads Java heap allocated memory in MB.
     */
    fun readHeapAllocatedMb(): Long {
        val runtime = Runtime.getRuntime()
        val usedBytes = runtime.totalMemory() - runtime.freeMemory()
        return (usedBytes / (1024L * 1024L)).coerceAtLeast(1L)
    }

    /**
     * Resolves the real GPU/SoC vendor & tier (e.g. `Qualcomm (Adreno)` instead of OEM
     * `Build.MANUFACTURER` such as `samsung` on Qualcomm-powered Galaxy devices).
     */
    fun detectHostGpuVendorAndTier(context: Context): Pair<String, String> {
        fun readProp(key: String): String = runCatching {
            val cls = Class.forName("android.os.SystemProperties")
            val get = cls.getMethod("get", String::class.java, String::class.java)
            (get.invoke(null, key, "") as? String).orEmpty().trim()
        }.getOrDefault("")

        val kgslModel = runCatching {
            File("/sys/class/kgsl/kgsl-3d0/gpu_model").takeIf { it.canRead() }?.readText()?.trim().orEmpty()
        }.getOrDefault("")
        val hasKgslNode = File("/dev/kgsl-3d0").exists() || kgslModel.isNotEmpty()
        val roVulkan = readProp("ro.hardware.vulkan")
        val roEgl = readProp("ro.hardware.egl")
        val roPlatform = readProp("ro.board.platform")
        val socMfg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER.orEmpty() else ""
        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.orEmpty() else ""
        val hw = Build.HARDWARE.orEmpty()
        val board = Build.BOARD.orEmpty()

        val probeBlob = listOf(kgslModel, roVulkan, roEgl, roPlatform, socMfg, socModel, hw, board)
            .joinToString(" ")
            .lowercase()

        val vendor = when {
            hasKgslNode || probeBlob.contains("adreno") || probeBlob.contains("qcom") || probeBlob.contains("qualcomm") ->
                "Qualcomm (Adreno)"
            probeBlob.contains("xclipse") || probeBlob.contains("exynos") ->
                "Samsung (Xclipse)"
            probeBlob.contains("mali") || probeBlob.contains("immortalis") || probeBlob.contains("mediatek") ->
                "ARM (Mali)"
            probeBlob.contains("powervr") || probeBlob.contains("img") ->
                "Imagination (PowerVR)"
            socMfg.isNotBlank() && !socMfg.equals("unknown", ignoreCase = true) ->
                socMfg
            hw.isNotBlank() -> hw
            else -> Build.MANUFACTURER
        }

        val tierDetail = listOf(kgslModel, socModel, roVulkan, hw)
            .firstOrNull { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
            ?: Build.HARDWARE
        val tier = if (hw.isNotBlank() && !tierDetail.equals(hw, ignoreCase = true)) {
            "$tierDetail ($hw)"
        } else {
            tierDetail
        }
        return vendor to tier
    }

    /**
     * Gathers a live telemetry snapshot and writes it into `snapvm_lab/<test_name>.json`.
     */
    fun captureAndSaveSnapshot(
        context: Context,
        testName: String,
        engine: String,
        gpuVendor: String = "",
        gpuTier: String = "",
        ldLibraryPath: String? = null,
        isTurnipActive: Boolean = false,
        qmpStatus: String = "n/a",
        qemuPciTree: List<String> = emptyList(),
        wineSyncMechanism: String = "n/a",
        turnipIcdPath: String = "",
        extraNotes: Map<String, String> = emptyMap()
    ): Pair<LabTelemetrySnapshot, File> {
        val (cpuMask, coreCount) = readCpuTopology()
        val seccomp = readSeccompMode()
        val x11 = inspectX11Transport(context.filesDir)
        val leaks = detectLdLibraryLeaks(ldLibraryPath, isTurnipActive)
        val rss = readProcessRssKb()
        val heap = readHeapAllocatedMb()
        val (detectedGpuVendor, detectedGpuTier) = detectHostGpuVendorAndTier(context)
        val resolvedGpuVendor = gpuVendor.ifBlank { detectedGpuVendor }
        val resolvedGpuTier = gpuTier.ifBlank { detectedGpuTier }

        val snapshot = LabTelemetrySnapshot(
            testName = testName,
            engine = engine,
            cpuMask = cpuMask,
            activeCoreCount = coreCount,
            gpuVendor = resolvedGpuVendor,
            gpuTier = resolvedGpuTier,
            ldLibraryPathLeaks = leaks,
            seccompMode = seccomp,
            x11Transport = x11,
            qmpStatus = qmpStatus,
            qemuPciTree = qemuPciTree,
            wineSyncMechanism = wineSyncMechanism,
            turnipIcdPath = turnipIcdPath,
            activePids = listOf(Process.myPid()),
            rssKb = rss,
            heapAllocatedMb = heap,
            extraNotes = extraNotes
        )

        val payloadBytes = snapshot.toJson().toString(2).toByteArray(Charsets.UTF_8)
        val extDir = context.getExternalFilesDir("snapvm_lab")
        val intDir = File(context.filesDir, "snapvm_lab")

        fun writeAndSync(dir: File): File {
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, "${testName}.json")
            java.io.FileOutputStream(outFile).use { fos ->
                fos.write(payloadBytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            return outFile
        }

        val extFile = extDir?.let { runCatching { writeAndSync(it) }.getOrNull() }
        val intFile = runCatching { writeAndSync(intDir) }.getOrNull()
        val primaryFile = extFile ?: intFile ?: writeAndSync(extDir ?: intDir)
        return snapshot to primaryFile
    }

    /**
     * Cleans only temporary test cache artifacts (`test_lab_*`, `test_cow_*`) while preserving
     * all persisted `snapvm_lab/<test_name>.json` telemetry files.
     */
    fun purgeTempTestCacheArtifacts(context: Context) {
        runCatching {
            context.cacheDir.listFiles()?.filter {
                it.name.startsWith("test_lab_") || it.name.startsWith("test_cow_")
            }?.forEach { it.deleteRecursively() }
        }
    }

    /**
     * Purges all laboratory test artifacts (intended for one-time pre-suite cleanup only).
     */
    fun purgeAllLabArtifacts(context: Context) {
        runCatching {
            val extLab = context.getExternalFilesDir("snapvm_lab")
            if (extLab != null && extLab.exists()) {
                extLab.listFiles()?.forEach { if (it.isFile) it.delete() }
            }
            val intLab = File(context.filesDir, "snapvm_lab")
            if (intLab.exists()) {
                intLab.listFiles()?.forEach { if (it.isFile) it.delete() }
            }
            purgeTempTestCacheArtifacts(context)
        }
    }
}
