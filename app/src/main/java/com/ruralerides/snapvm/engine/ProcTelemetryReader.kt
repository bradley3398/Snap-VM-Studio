package com.ruralerides.snapvm.engine

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.system.Os
import android.system.OsConstants
import android.view.Display
import java.io.File
import kotlin.math.roundToInt

data class HostSystemSpecs(
    val socLabel: String,
    val supportedAbis: List<String>,
    val cpuCoreCount: Int,
    val totalRamMb: Int,
    val availableRamMb: Int,
    val hostNetworkConnected: Boolean,
    val hostNetworkTransport: String,
    val hostRxBytes: Long,
    val hostTxBytes: Long,
    val vulkanSupported: Boolean = false,
    val vulkanVersionLabel: String = "Checking...",
    val openGlEsVersion: String = "Checking...",
    val adrenoTurnipDetected: Boolean = false,
    val deviceManufacturer: String = Build.MANUFACTURER ?: "Android",
    val deviceModel: String = Build.MODEL ?: "Device",
    val deviceBrand: String = Build.BRAND ?: "",
    val deviceBoard: String = Build.BOARD ?: "",
    val deviceCodename: String = Build.DEVICE ?: "",
    val androidRelease: String = Build.VERSION.RELEASE ?: "",
    val androidSdkInt: Int = Build.VERSION.SDK_INT,
    val securityPatch: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Build.VERSION.SECURITY_PATCH else "N/A",
    val kernelVersion: String = System.getProperty("os.version") ?: "Unknown",
    val cpuMaxFreqMhzByCore: List<Pair<Int, Int>> = emptyList(),
    val cpuCurFreqMhzByCore: List<Pair<Int, Int>> = emptyList(),
    val bigCoreMaskHex: String = "0x0",
    val cpuIsaFeatures: String = "",
    val swapTotalMb: Int = 0,
    val swapFreeMb: Int = 0,
    val cachedRamMb: Int = 0,
    val storageTotalBytes: Long = 0L,
    val storageAvailableBytes: Long = 0L,
    val displayResolutionPx: String = "Unknown",
    val displayRefreshRateHz: Int = 60,
    val supportedRefreshRatesHz: List<Int> = listOf(60),
    val displayDensityDpi: Int = 0,
    val batteryPercent: Int = -1,
    val batteryTempC: Float = 0f,
    val socTempC: Float = 0f,
    val batteryVoltageMv: Int = 0,
    val batteryCharging: Boolean = false,
    val thermalStatusLabel: String = "Normal",
    val thermalStatusCode: Int = 0,
    val hasVirtualizationFrameworkFeature: Boolean = false,
    val kvmDeviceExists: Boolean = false,
    val kvmAccessible: Boolean = false
)

data class ProcessTelemetrySnapshot(
    val pid: Int?,
    val isRunning: Boolean,
    val cpuPercent: Float,
    val ramRssMb: Int,
    val ramVmSizeMb: Int,
    val threadCount: Int,
    val cpuHistory: List<Float>,
    val ramHistoryMb: List<Float>,
    val procStatStatusText: String,
    val diskIoKbPerSec: Int = 0
)

/**
 * Reads genuine Linux procfs/sysfs telemetry (/proc/<pid>/stat, /proc/<pid>/status, /proc/meminfo,
 * /proc/net/dev, /proc/cpuinfo, /sys/devices/system/cpu) and real Android Hardware, Display,
 * Storage, Battery, Thermal, Vulkan, and OpenGL ES capability features.
 */
class ProcTelemetryReader(private val context: Context) {

    private var lastPid: Int? = null
    private var lastProcessJiffies: Long = 0L
    private var lastWallClockNanos: Long = 0L
    private var lastDiskIoBytes: Long = 0L
    private var lastDiskIoTimeNs: Long = 0L

    private val clkTckHz: Long = try {
        val ticks = Os.sysconf(OsConstants._SC_CLK_TCK)
        if (ticks > 0) ticks else 100L
    } catch (_: Throwable) {
        100L
    }

    private val cachedCpuIsaFeatures: String by lazy { readProcCpuInfoFeatures() }
    private val cachedKernelRelease: String by lazy { readKernelVersionString() }

    /**
     * Fast, zero-disk-scan initial host snapshot for ViewModel field construction on Main Thread.
     * Immediately replaced off-thread by `readHostSpecs()` inside `startRealProcTelemetryPolling()`.
     */
    fun readLightweightInitialSpecs(): HostSystemSpecs {
        val am = runCatching {
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()
        val memInfo = ActivityManager.MemoryInfo()
        runCatching { am?.getMemoryInfo(memInfo) }
        val totalMb = (memInfo.totalMem / (1024L * 1024L)).toInt().coerceAtLeast(1024)
        val availMb = (memInfo.availMem / (1024L * 1024L)).toInt().coerceAtLeast(0)
        val socLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim().ifBlank { Build.HARDWARE }
        } else {
            Build.HARDWARE
        }
        return HostSystemSpecs(
            socLabel = socLabel,
            supportedAbis = Build.SUPPORTED_ABIS?.toList() ?: emptyList(),
            cpuCoreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
            totalRamMb = totalMb,
            availableRamMb = availMb,
            hostNetworkConnected = false,
            hostNetworkTransport = "Checking...",
            hostRxBytes = 0L,
            hostTxBytes = 0L
        )
    }

    fun readHostSpecs(): HostSystemSpecs {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        runCatching { am?.getMemoryInfo(memInfo) }

        val meminfoMap = readProcMemInfoKb()
        val totalKb = meminfoMap["MemTotal"] ?: (memInfo.totalMem / 1024L)
        val availKb = meminfoMap["MemAvailable"] ?: (memInfo.availMem / 1024L)
        val swapTotalKb = meminfoMap["SwapTotal"] ?: 0L
        val swapFreeKb = meminfoMap["SwapFree"] ?: 0L
        val cachedKb = (meminfoMap["Cached"] ?: 0L) + (meminfoMap["Buffers"] ?: 0L)

        val socLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim().ifBlank { Build.HARDWARE }
        } else {
            Build.HARDWARE
        }

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = runCatching {
            val net = cm?.activeNetwork
            net?.let { cm.getNetworkCapabilities(it) }
        }.getOrNull()
        val connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val transport = when {
            caps == null -> "Disconnected"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "Other Active Network"
        }

        val (rxBytes, txBytes) = readProcNetDevTotals()

        val pm = context.packageManager
        val glEsVersion = runCatching {
            am?.deviceConfigurationInfo?.glEsVersion ?: "2.0"
        }.getOrDefault("2.0")

        val vulkanFeature = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && pm != null) {
            runCatching {
                val features: Array<android.content.pm.FeatureInfo>? = pm.systemAvailableFeatures
                features?.firstOrNull {
                    it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION
                }
            }.getOrNull()
        } else {
            null
        }
        val hasVulkanLevel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && pm != null) {
            runCatching { pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL) }.getOrDefault(false)
        } else {
            false
        }
        val vulkanLibExists = File("/vendor/lib64/libvulkan.so").exists() ||
            File("/system/lib64/libvulkan.so").exists()
        val vulkanSupported = vulkanFeature != null || hasVulkanLevel || vulkanLibExists
        val vulkanVerLabel = if (vulkanFeature != null) {
            val rawVer = vulkanFeature.version
            val major = (rawVer shr 22) and 0x3FF
            val minor = (rawVer shr 12) and 0x3FF
            "Vulkan $major.$minor"
        } else if (vulkanSupported) {
            "Vulkan Hardware Ready"
        } else {
            "Unavailable"
        }

        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.orEmpty() else ""
        val hwStr = Build.HARDWARE.orEmpty()
        val adrenoTurnip = File(nativeDir, "libvulkan_freedreno.so").exists() ||
            File("/vendor/lib64/hw/vulkan.adreno.so").exists() ||
            File("/dev/kgsl-3d0").exists() ||
            socLabel.contains("QTI", ignoreCase = true) ||
            socLabel.contains("Qualcomm", ignoreCase = true) ||
            socLabel.contains("SM8", ignoreCase = true) ||
            socModel.contains("SM8", ignoreCase = true) ||
            socModel.contains("SM7", ignoreCase = true) ||
            socModel.contains("QTI", ignoreCase = true) ||
            hwStr.contains("qcom", ignoreCase = true)

        val (maxFreqs, curFreqs) = readPerCoreFrequenciesMhz()
        val (_, bigMaskHex) = readPerformanceCpuMask()

        val (storageTotal, storageAvail) = try {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.totalBytes to stat.availableBytes
        } catch (_: Throwable) {
            0L to 0L
        }

        val (displayRes, activeHz, supportedHz, densityDpi) = readDisplayInfo()
        val (battPct, rawBattTempC, battVoltMv, battCharging) = readBatteryInfo()
        // Keep batteryTempC strictly bound to BatteryManager.EXTRA_TEMPERATURE so CPU/SoC
        // thermal zones cannot mask battery heat (or trigger 55C SoC limits on battery cells).
        val battTempC = if (rawBattTempC > 0f && rawBattTempC.isFinite()) rawBattTempC else 0f
        val socTempC = readSocThermalZoneTempC()
        val thermalCode = readThermalStatusCode()
        val thermalLabel = readThermalStatusLabel(thermalCode)

        val hasAvfFeature = try {
            pm?.hasSystemFeature("android.software.virtualization_framework") == true
        } catch (_: Throwable) {
            false
        }
        val kvmFile = File("/dev/kvm")
        val kvmExists = kvmFile.exists()
        val kvmRw = kvmExists && kvmFile.canRead() && kvmFile.canWrite()

        return HostSystemSpecs(
            socLabel = socLabel,
            supportedAbis = Build.SUPPORTED_ABIS?.toList() ?: emptyList(),
            cpuCoreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
            totalRamMb = (totalKb / 1024L).toInt().coerceAtLeast(1),
            availableRamMb = (availKb / 1024L).toInt().coerceAtLeast(0),
            hostNetworkConnected = connected,
            hostNetworkTransport = transport,
            hostRxBytes = rxBytes,
            hostTxBytes = txBytes,
            vulkanSupported = vulkanSupported,
            vulkanVersionLabel = vulkanVerLabel,
            openGlEsVersion = glEsVersion,
            adrenoTurnipDetected = adrenoTurnip,
            deviceManufacturer = Build.MANUFACTURER ?: "Android",
            deviceModel = Build.MODEL ?: "Device",
            deviceBrand = Build.BRAND ?: "",
            deviceBoard = Build.BOARD ?: "",
            deviceCodename = Build.DEVICE ?: "",
            androidRelease = Build.VERSION.RELEASE ?: "",
            androidSdkInt = Build.VERSION.SDK_INT,
            securityPatch = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Build.VERSION.SECURITY_PATCH else "N/A",
            kernelVersion = cachedKernelRelease,
            cpuMaxFreqMhzByCore = maxFreqs,
            cpuCurFreqMhzByCore = curFreqs,
            bigCoreMaskHex = bigMaskHex,
            cpuIsaFeatures = cachedCpuIsaFeatures,
            swapTotalMb = (swapTotalKb / 1024L).toInt(),
            swapFreeMb = (swapFreeKb / 1024L).toInt(),
            cachedRamMb = (cachedKb / 1024L).toInt(),
            storageTotalBytes = storageTotal,
            storageAvailableBytes = storageAvail,
            displayResolutionPx = displayRes,
            displayRefreshRateHz = activeHz,
            supportedRefreshRatesHz = supportedHz,
            displayDensityDpi = densityDpi,
            batteryPercent = battPct,
            batteryTempC = battTempC,
            socTempC = socTempC,
            batteryVoltageMv = battVoltMv,
            batteryCharging = battCharging,
            thermalStatusLabel = thermalLabel,
            thermalStatusCode = thermalCode,
            hasVirtualizationFrameworkFeature = hasAvfFeature,
            kvmDeviceExists = kvmExists,
            kvmAccessible = kvmRw
        )
    }

    private fun readDisplayInfo(): Quad<String, Int, List<Int>, Int> {
        val dmMetrics = context.resources.displayMetrics
        var resText = "${dmMetrics.widthPixels}x${dmMetrics.heightPixels}"
        var activeHz = 60
        var supportedHz = listOf(60)
        val dpi = dmMetrics.densityDpi
        try {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            if (display != null) {
                val mode = display.mode
                if (mode != null) {
                    resText = "${mode.physicalWidth}x${mode.physicalHeight}"
                    activeHz = mode.refreshRate.roundToInt().coerceAtLeast(30)
                }
                val modes = display.supportedModes
                    ?.map { it.refreshRate.roundToInt() }
                    ?.distinct()
                    ?.sorted()
                    .orEmpty()
                if (modes.isNotEmpty()) {
                    supportedHz = modes
                }
            }
        } catch (_: Throwable) {
        }
        return Quad(resText, activeHz, supportedHz, dpi)
    }

    private fun readBatteryInfo(): Quad<Int, Float, Int, Boolean> {
        return try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
            val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            Quad(pct, tempTenths / 10f, voltageMv, charging)
        } catch (_: Throwable) {
            Quad(-1, 0f, 0, false)
        }
    }

    private fun readThermalStatusCode(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        return try {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            powerManager?.currentThermalStatus ?: 0
        } catch (_: Throwable) {
            0
        }
    }

    private fun readThermalStatusLabel(code: Int): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "Unavailable (API < 29)"
        return when (code) {
            PowerManager.THERMAL_STATUS_NONE -> "Cool (Nominal)"
            PowerManager.THERMAL_STATUS_LIGHT -> "Light Warmth"
            PowerManager.THERMAL_STATUS_MODERATE -> "Moderate Load"
            PowerManager.THERMAL_STATUS_SEVERE -> "Severe Throttling"
            PowerManager.THERMAL_STATUS_CRITICAL -> "Critical Heat"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency Thermal"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown Imminent"
            else -> "Nominal"
        }
    }

    private fun readSocThermalZoneTempC(): Float {
        return try {
            val thermalDir = File("/sys/class/thermal")
            val zones = thermalDir.listFiles { f -> f.isDirectory && f.name.startsWith("thermal_zone") }
                ?: return 0f
            val readings = mutableListOf<Pair<String, Float>>()
            for (zone in zones) {
                val tempFile = File(zone, "temp")
                if (!tempFile.exists() || !tempFile.canRead()) continue
                val raw = runCatching { tempFile.readText().trim().toFloatOrNull() }.getOrNull() ?: continue
                val celsius = if (raw > 200f) raw / 1000f else raw
                if (celsius !in 15f..115f) continue
                val typeFile = File(zone, "type")
                val zoneType = if (typeFile.exists() && typeFile.canRead()) {
                    runCatching { typeFile.readText().trim() }.getOrDefault("")
                } else {
                    ""
                }
                readings.add(zoneType to celsius)
            }
            selectSocThermalZoneTempC(readings)
        } catch (_: Exception) {
            0f
        }
    }

    private fun readPerCoreFrequenciesMhz(): Pair<List<Pair<Int, Int>>, List<Pair<Int, Int>>> {
        val maxList = mutableListOf<Pair<Int, Int>>()
        val curList = mutableListOf<Pair<Int, Int>>()
        try {
            val cpuDir = File("/sys/devices/system/cpu")
            val dirs = cpuDir.listFiles { f -> f.isDirectory && f.name.matches(Regex("cpu\\d+")) }
                ?.sortedBy { it.name.removePrefix("cpu").toIntOrNull() ?: 99 }
                ?: emptyList()
            for (coreDir in dirs) {
                val idx = coreDir.name.removePrefix("cpu").toIntOrNull() ?: continue
                val maxFile = File(coreDir, "cpufreq/cpuinfo_max_freq")
                val curFile = File(coreDir, "cpufreq/scaling_cur_freq")
                val maxMhz = if (maxFile.exists() && maxFile.canRead()) {
                    ((maxFile.readText().trim().toLongOrNull() ?: 0L) / 1000L).toInt()
                } else {
                    0
                }
                val curMhz = if (curFile.exists() && curFile.canRead()) {
                    ((curFile.readText().trim().toLongOrNull() ?: 0L) / 1000L).toInt()
                } else {
                    0
                }
                maxList.add(idx to maxMhz)
                curList.add(idx to curMhz)
            }
        } catch (_: Exception) {
        }
        return maxList to curList
    }

    private fun readProcCpuInfoFeatures(): String {
        return try {
            val file = File("/proc/cpuinfo")
            if (!file.exists() || !file.canRead()) return ""
            file.useLines { lines ->
                val featLine = lines.firstOrNull {
                    it.startsWith("Features", ignoreCase = true) || it.startsWith("flags", ignoreCase = true)
                }
                featLine?.substringAfter(':')?.trim() ?: ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun readKernelVersionString(): String {
        return try {
            val f = File("/proc/version")
            if (f.exists() && f.canRead()) {
                f.readText().trim().take(120)
            } else {
                System.getProperty("os.version") ?: "Unknown"
            }
        } catch (_: Exception) {
            System.getProperty("os.version") ?: "Unknown"
        }
    }

    fun sampleProcessTelemetry(
        pid: Int?,
        allocatedCores: Int,
        previousHistory: ProcessTelemetrySnapshot?
    ): ProcessTelemetrySnapshot {
        if (pid == null || pid <= 0) {
            resetCpuBaseline()
            return ProcessTelemetrySnapshot(
                pid = null,
                isRunning = false,
                cpuPercent = 0f,
                ramRssMb = 0,
                ramVmSizeMb = 0,
                threadCount = 0,
                cpuHistory = emptyList(),
                ramHistoryMb = emptyList(),
                procStatStatusText = "No active QEMU process (Stopped)"
            )
        }

        val statFile = File("/proc/$pid/stat")
        val statusFile = File("/proc/$pid/status")
        if (!statFile.exists() || !statFile.canRead()) {
            resetCpuBaseline()
            return ProcessTelemetrySnapshot(
                pid = pid,
                isRunning = false,
                cpuPercent = 0f,
                ramRssMb = 0,
                ramVmSizeMb = 0,
                threadCount = 0,
                cpuHistory = previousHistory?.cpuHistory ?: emptyList(),
                ramHistoryMb = previousHistory?.ramHistoryMb ?: emptyList(),
                procStatStatusText = "/proc/$pid/stat unreadable or exited"
            )
        }

        val jiffies = parseProcStatJiffies(statFile)
        val nowNanos = System.nanoTime()

        val cpuPct = if (jiffies != null && lastPid == pid && lastWallClockNanos > 0L) {
            val deltaJiffies = (jiffies - lastProcessJiffies).coerceAtLeast(0L)
            val deltaSec = ((nowNanos - lastWallClockNanos) / 1_000_000_000.0).coerceAtLeast(0.05)
            val cpuTimeSec = deltaJiffies.toDouble() / clkTckHz.toDouble()
            val normCores = allocatedCores.coerceAtLeast(1).toDouble()
            ((cpuTimeSec / (deltaSec * normCores)) * 100.0).toFloat().coerceIn(0f, 100f)
        } else {
            0f
        }

        if (jiffies != null) {
            lastPid = pid
            lastProcessJiffies = jiffies
            lastWallClockNanos = nowNanos
        }

        val statusFields = parseProcStatus(statusFile)
        val rssMb = ((statusFields["VmRSS"] ?: 0L) / 1024L).toInt()
        val vmSizeMb = ((statusFields["VmSize"] ?: 0L) / 1024L).toInt()
        val threads = (statusFields["Threads"] ?: 0L).toInt()

        val nextCpuHistory = ((previousHistory?.cpuHistory ?: emptyList()) + cpuPct).takeLast(30)
        val nextRamHistory = ((previousHistory?.ramHistoryMb ?: emptyList()) + rssMb.toFloat()).takeLast(30)

        val diskKbPerSec = sampleDiskIoKbPerSec(pid, nowNanos)

        return ProcessTelemetrySnapshot(
            pid = pid,
            isRunning = true,
            cpuPercent = cpuPct,
            ramRssMb = rssMb,
            ramVmSizeMb = vmSizeMb,
            threadCount = threads,
            cpuHistory = nextCpuHistory,
            ramHistoryMb = nextRamHistory,
            procStatStatusText = "/proc/$pid/stat & /proc/$pid/status active",
            diskIoKbPerSec = diskKbPerSec
        )
    }

    private fun sampleDiskIoKbPerSec(pid: Int, nowNanos: Long): Int {
        return try {
            val ioFile = File("/proc/$pid/io")
            if (!ioFile.exists() || !ioFile.canRead()) return 0
            var readB = 0L
            var writeB = 0L
            ioFile.forEachLine { line ->
                when {
                    line.startsWith("read_bytes:") -> readB = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                    line.startsWith("write_bytes:") -> writeB = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                }
            }
            val totalB = readB + writeB
            val rateKb = if (lastDiskIoTimeNs > 0L && totalB >= lastDiskIoBytes) {
                val deltaSec = ((nowNanos - lastDiskIoTimeNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                (((totalB - lastDiskIoBytes) / 1024.0) / deltaSec).toInt().coerceAtLeast(0)
            } else {
                0
            }
            lastDiskIoBytes = totalB
            lastDiskIoTimeNs = nowNanos
            rateKb
        } catch (_: Exception) {
            0
        }
    }

    private fun resetCpuBaseline() {
        lastPid = null
        lastProcessJiffies = 0L
        lastWallClockNanos = 0L
        lastDiskIoBytes = 0L
        lastDiskIoTimeNs = 0L
    }

    private fun parseProcStatJiffies(statFile: File): Long? {
        return try {
            val line = statFile.readText().trim()
            val closeParen = line.lastIndexOf(')')
            if (closeParen == -1 || closeParen + 2 >= line.length) return null
            val fieldsAfterComm = line.substring(closeParen + 2).trim().split(Regex("\\s+"))
            if (fieldsAfterComm.size <= 12) return null
            val utime = fieldsAfterComm[11].toLongOrNull() ?: 0L
            val stime = fieldsAfterComm[12].toLongOrNull() ?: 0L
            utime + stime
        } catch (_: Exception) {
            null
        }
    }

    private fun parseProcStatus(statusFile: File): Map<String, Long> {
        val result = mutableMapOf<String, Long>()
        if (!statusFile.exists() || !statusFile.canRead()) return result
        try {
            statusFile.forEachLine { line ->
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim()
                    if (key == "VmRSS" || key == "VmSize" || key == "Threads") {
                        val numeric = line.substring(colon + 1)
                            .trim()
                            .split(Regex("\\s+"))
                            .firstOrNull()
                            ?.toLongOrNull()
                        if (numeric != null) {
                            result[key] = numeric
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    private fun readProcMemInfoKb(): Map<String, Long> {
        val map = mutableMapOf<String, Long>()
        try {
            val file = File("/proc/meminfo")
            if (file.exists() && file.canRead()) {
                file.forEachLine { line ->
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).trim()
                        if (key in setOf("MemTotal", "MemAvailable", "SwapTotal", "SwapFree", "Cached", "Buffers")) {
                            val kb = line.substring(colon + 1)
                                .trim()
                                .split(Regex("\\s+"))
                                .firstOrNull()
                                ?.toLongOrNull()
                            if (kb != null) map[key] = kb
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun readProcNetDevTotals(): Pair<Long, Long> {
        return try {
            val unsupported = android.net.TrafficStats.UNSUPPORTED.toLong()
            val uid = android.os.Process.myUid()
            val rawRx = android.net.TrafficStats.getTotalRxBytes()
            val rawTx = android.net.TrafficStats.getTotalTxBytes()
            val totalRx = when {
                rawRx != unsupported && rawRx >= 0L -> rawRx
                else -> android.net.TrafficStats.getUidRxBytes(uid).takeIf { it != unsupported && it >= 0L } ?: 0L
            }
            val totalTx = when {
                rawTx != unsupported && rawTx >= 0L -> rawTx
                else -> android.net.TrafficStats.getUidTxBytes(uid).takeIf { it != unsupported && it >= 0L } ?: 0L
            }
            totalRx to totalTx
        } catch (_: Exception) {
            0L to 0L
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    companion object {
        private val BATTERY_OR_PERIPHERAL_ZONE_TOKENS = listOf(
            "battery", "batt", "bms", "chg", "charger", "usb", "flash", "skin", "quiet", "xo-therm", "wlc"
        )
        private val SOC_CPU_GPU_ZONE_TOKENS = listOf(
            "cpu", "soc", "tsens", "gpu", "gpuss", "ap_", "ap-", "big", "prime", "cluster", "core", "nspss", "ddr"
        )

        /**
         * Selects the hottest valid SoC/CPU/GPU thermal zone reading in °C while explicitly
         * excluding battery/charger/skin sensors so CPU and battery limits stay strictly separated.
         */
        fun selectSocThermalZoneTempC(readings: List<Pair<String, Float>>): Float {
            val valid = readings.filter { (_, c) -> c.isFinite() && c in 15f..115f }
            if (valid.isEmpty()) return 0f
            val nonBattery = valid.filter { (type, _) ->
                val low = type.lowercase()
                BATTERY_OR_PERIPHERAL_ZONE_TOKENS.none { token -> low.contains(token) }
            }
            if (nonBattery.isEmpty()) return 0f
            val socMatches = nonBattery.filter { (type, _) ->
                val low = type.lowercase()
                SOC_CPU_GPU_ZONE_TOKENS.any { token -> low.contains(token) }
            }
            val pool = if (socMatches.isNotEmpty()) socMatches else nonBattery
            return pool.maxOf { it.second }
        }

        /**
         * Reads real Linux kernel sysfs cpuinfo_max_freq entries to identify Prime/Big performance cores
         * on big.LITTLE / DynamiQ ARM64 SoCs and returns (coreIndices, tasksetHexMask).
         */
        fun readPerformanceCpuMask(minCoreCount: Int = 1): Pair<List<Int>, String> {
            val freqs = mutableListOf<Pair<Int, Long>>()
            try {
                val cpuDir = File("/sys/devices/system/cpu")
                cpuDir.listFiles { f -> f.isDirectory && f.name.matches(Regex("cpu\\d+")) }?.forEach { coreDir ->
                    val idx = coreDir.name.removePrefix("cpu").toIntOrNull() ?: return@forEach
                    val maxFreqFile = File(coreDir, "cpufreq/cpuinfo_max_freq")
                    val freqKhz = if (maxFreqFile.exists() && maxFreqFile.canRead()) {
                        maxFreqFile.readText().trim().toLongOrNull() ?: 0L
                    } else {
                        0L
                    }
                    freqs.add(idx to freqKhz)
                }
            } catch (_: Exception) {
            }

            if (freqs.isEmpty()) {
                val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 16)
                val targetCount = minCoreCount.coerceIn(1, cores)
                val defaultIndices = if (cores >= 4) ((cores / 2) until cores).toList() else (0 until cores).toList()
                val indices = if (defaultIndices.size >= targetCount) defaultIndices else (cores - targetCount until cores).toList()
                var mask = 0L
                indices.forEach { if (it in 0..62) mask = mask or (1L shl it) }
                return indices to "0x${mask.coerceAtLeast(1L).toString(16)}"
            }

            return selectPerformanceCpuMask(freqs, minCoreCount)
        }

        internal fun selectPerformanceCpuMask(
            freqs: List<Pair<Int, Long>>,
            minCoreCount: Int = 1
        ): Pair<List<Int>, String> {
            if (freqs.isEmpty()) return listOf(0) to "0x1"
            val minFreq = freqs.minOf { it.second }
            val maxFreq = freqs.maxOf { it.second }
            val thresholdKhz = (maxFreq * 0.65).toLong()
            val selected = if (maxFreq > minFreq) {
                freqs.filter { (_, f) -> f >= WineSyncAndTopologyEngine.EFFICIENCY_CLUSTER_MAX_KHZ || f >= thresholdKhz || f > minFreq }
                    .map { it.first }
                    .toMutableSet()
            } else {
                freqs.map { it.first }.toMutableSet()
            }
            val needed = minCoreCount.coerceIn(1, freqs.size)
            if (selected.size < needed) {
                freqs.sortedByDescending { it.second }.forEach { (idx, _) ->
                    if (selected.size < needed) {
                        selected.add(idx)
                    }
                }
            }
            val fastCores = selected.sorted()
            var bitmask = 0L
            fastCores.forEach { idx ->
                if (idx in 0..62) {
                    bitmask = bitmask or (1L shl idx)
                }
            }
            if (bitmask == 0L) bitmask = 1L
            return fastCores to "0x${bitmask.toString(16)}"
        }

        /**
         * Reads `/sys/devices/system/cpu/cpuN/cpufreq/cpuinfo_max_freq` to select the top-clock
         * Prime cores (e.g., Snapdragon 8 Elite's 2 Prime Oryon cores) for 2-vCPU Turbo pinning,
         * falling back cleanly to [readPerformanceCpuMask] if sysfs is restricted or uniform.
         */
        fun readPrimeCoreCpuMask(maxPrimeCount: Int = 2): Pair<List<Int>, String> {
            val freqs = mutableListOf<Pair<Int, Long>>()
            try {
                val cpuDir = File("/sys/devices/system/cpu")
                cpuDir.listFiles { f -> f.isDirectory && f.name.matches(Regex("cpu\\d+")) }?.forEach { coreDir ->
                    val idx = coreDir.name.removePrefix("cpu").toIntOrNull() ?: return@forEach
                    val maxFreqFile = File(coreDir, "cpufreq/cpuinfo_max_freq")
                    val freqKhz = if (maxFreqFile.exists() && maxFreqFile.canRead()) {
                        maxFreqFile.readText().trim().toLongOrNull() ?: 0L
                    } else {
                        0L
                    }
                    if (freqKhz > 0L) freqs.add(idx to freqKhz)
                }
            } catch (_: Exception) {
            }
            if (freqs.isEmpty()) {
                return readPerformanceCpuMask(minCoreCount = maxPrimeCount.coerceAtLeast(1))
            }
            return selectPrimeCoreCpuMask(freqs, maxPrimeCount)
        }

        internal fun selectPrimeCoreCpuMask(
            freqs: List<Pair<Int, Long>>,
            maxPrimeCount: Int = 2
        ): Pair<List<Int>, String> {
            val positive = freqs.filter { it.second > 0L }
            if (positive.isEmpty()) return selectPerformanceCpuMask(freqs, minCoreCount = maxPrimeCount.coerceAtLeast(1))
            val target = maxPrimeCount.coerceIn(1, positive.size)
            val maxFreq = positive.maxOf { it.second }
            val topCluster = positive.filter { it.second == maxFreq }.sortedBy { it.first }
            val picked = if (topCluster.size >= target) {
                topCluster.take(target).map { it.first }
            } else {
                positive
                    .sortedWith(compareByDescending<Pair<Int, Long>> { it.second }.thenBy { it.first })
                    .take(target)
                    .map { it.first }
                    .sorted()
            }
            var bitmask = 0L
            picked.forEach { idx ->
                if (idx in 0..62) {
                    bitmask = bitmask or (1L shl idx)
                }
            }
            if (bitmask == 0L) bitmask = 1L
            return picked to "0x${bitmask.toString(16)}"
        }

        /**
         * Returns the optimal vCPU count for software MTTCG on ARM64 SoCs:
         * capped at 4 cores (`2..4`) so an 8-core SoC reserves host cores for DXVK/Vulkan,
         * SnapQGE composition, AAudio, and Android SurfaceFlinger instead of starving them.
         */
        fun recommendedTcgCores(): Int {
            val (fastCores, _) = readPerformanceCpuMask()
            return fastCores.size.coerceIn(2, 4)
        }

        /**
         * Identifies Little/Efficiency cores on big.LITTLE ARM64 SoCs so thermal throttling can
         * migrate hot QEMU vCPU threads off high-wattage Prime/Big cores while staying responsive.
         */
        fun readEfficiencyCpuMask(): Pair<List<Int>, String> {
            val freqs = mutableListOf<Pair<Int, Long>>()
            try {
                val cpuDir = File("/sys/devices/system/cpu")
                cpuDir.listFiles { f -> f.isDirectory && f.name.matches(Regex("cpu\\d+")) }?.forEach { coreDir ->
                    val idx = coreDir.name.removePrefix("cpu").toIntOrNull() ?: return@forEach
                    val maxFreqFile = File(coreDir, "cpufreq/cpuinfo_max_freq")
                    val freqKhz = if (maxFreqFile.exists() && maxFreqFile.canRead()) {
                        maxFreqFile.readText().trim().toLongOrNull() ?: 0L
                    } else {
                        0L
                    }
                    freqs.add(idx to freqKhz)
                }
            } catch (_: Exception) {
            }
            if (freqs.isEmpty()) {
                val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 16)
                val indices = if (cores >= 4) (0 until (cores / 2)).toList() else (0 until cores).toList()
                var mask = 0L
                indices.forEach { if (it in 0..62) mask = mask or (1L shl it) }
                return indices to "0x${mask.coerceAtLeast(1L).toString(16)}"
            }
            val minFreq = freqs.minOf { it.second }
            val effCores = freqs.filter { it.second == minFreq }.map { it.first }.sorted()
                .ifEmpty { freqs.map { it.first }.sorted().take(2) }
            var bitmask = 0L
            effCores.forEach { idx ->
                if (idx in 0..62) {
                    bitmask = bitmask or (1L shl idx)
                }
            }
            if (bitmask == 0L) bitmask = 1L
            return effCores to "0x${bitmask.toString(16)}"
        }
    }
}
