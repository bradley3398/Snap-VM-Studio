package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Universal multi-vendor CPU topology classifier, thermal headroom reader,
 * and audio compatibility guard.
 *
 * Strictly avoids hardcoded Samsung/Qualcomm model assumptions (no fixed 2+6,
 * no fixed thermal_zone indices, and zero /dev/kgsl-3d0 probes).
 */
object UniversalTopologyAndThermalEngine {

    enum class AudioCompatibilityMode(val id: String, val label: String, val bufferMultiplier: Int) {
        AUTO_AAUDIO("auto_aaudio", "Auto AAudio (Low Latency)", 1),
        SAFE_BUFFER_BT_SYNC("safe_buffer_bt", "Safe Buffer / Bluetooth Sync", 3)
    }

    data class CpuCluster(
        val tierLabel: String, // "Prime", "Performance", "Efficiency", "Uniform"
        val maxFreqKhz: Long,
        val coreIndices: List<Int>
    )

    data class CpuTopologyProfile(
        val totalCores: Int,
        val clusters: List<CpuCluster>,
        val layoutSignature: String, // e.g., "2+6", "1+3+4", "1+2+3+2", "1+5+2", "4+4", "8-flat"
        val fastCoreIndices: List<Int>,
        val efficiencyCoreIndices: List<Int>,
        val recommendedVmCoreMaskHex: String,
        val isHeterogeneous: Boolean
    )

    data class ThermalReading(
        val sourceLabel: String,
        val temperatureC: Float,
        val thermalStatusCode: Int, // PowerManager.THERMAL_STATUS_* (0=NONE..6=SHUTDOWN)
        val thermalStatusLabel: String,
        val headroomFraction: Float?, // 0..1+ from PowerManager.getThermalHeadroom() when supported
        val shouldThrottleEco: Boolean,
        val ceilingExceeded: Boolean
    )

    data class DeviceReadinessSnapshot(
        val socLabel: String,
        val gpuFamily: String,
        val ramTierLabel: String,
        val totalRamMb: Long,
        val maxPanelHz: Int,
        val vulkanSupported: Boolean,
        val ahbSupported: Boolean,
        val avfCapsLabel: String,
        val avfSupportsCustomVm: Boolean,
        val telephonyAvailable: Boolean,
        val biometricAvailable: Boolean,
        val foldableAvailable: Boolean,
        val gamepadConnected: Boolean,
        val externalDisplayAvailable: Boolean,
        val topology: CpuTopologyProfile,
        val thermal: ThermalReading
    )

    const val THERMAL_CEILING_C = 82.0f
    const val ECO_SOFT_THROTTLE_C = 79.0f

    /**
     * Pure JVM classifier: groups cores by max frequency (tolerance 5% to absorb
     * minor governor rounding) and produces deterministic cluster layouts such as
     * `2+6`, `1+3+4`, `1+2+3+2`, `1+5+2`, `4+4`, or flat `8-flat` on x86_64/uniform CPUs.
     */
    fun classifyCpuTopology(maxFreqKhzByCore: Map<Int, Long>): CpuTopologyProfile {
        if (maxFreqKhzByCore.isEmpty()) {
            val fallbackCores = (0 until Runtime.getRuntime().availableProcessors().coerceAtLeast(1)).toList()
            return CpuTopologyProfile(
                totalCores = fallbackCores.size,
                clusters = listOf(CpuCluster("Uniform", 0L, fallbackCores)),
                layoutSignature = "${fallbackCores.size}-flat",
                fastCoreIndices = fallbackCores,
                efficiencyCoreIndices = emptyList(),
                recommendedVmCoreMaskHex = computeMaskHex(fallbackCores),
                isHeterogeneous = false
            )
        }

        val sorted = maxFreqKhzByCore.entries.sortedWith(
            compareByDescending<Map.Entry<Int, Long>> { it.value }.thenBy { it.key }
        )
        val rawBuckets = mutableListOf<MutableList<Pair<Int, Long>>>()
        for (entry in sorted) {
            val matching = rawBuckets.firstOrNull { bucket ->
                val ref = bucket.first().second
                if (ref <= 0L || entry.value <= 0L) ref == entry.value
                else kotlin.math.abs(ref - entry.value).toDouble() / ref.toDouble() <= 0.05
            }
            if (matching != null) {
                matching.add(entry.key to entry.value)
            } else {
                rawBuckets.add(mutableListOf(entry.key to entry.value))
            }
        }

        if (rawBuckets.size == 1) {
            val cores = rawBuckets[0].map { it.first }.sorted()
            val freq = rawBuckets[0].first().second
            return CpuTopologyProfile(
                totalCores = cores.size,
                clusters = listOf(CpuCluster("Uniform", freq, cores)),
                layoutSignature = "${cores.size}-flat",
                fastCoreIndices = cores,
                efficiencyCoreIndices = emptyList(),
                recommendedVmCoreMaskHex = computeMaskHex(cores),
                isHeterogeneous = false
            )
        }

        val clusters = rawBuckets.mapIndexed { idx, bucket ->
            val cores = bucket.map { it.first }.sorted()
            val maxFreq = bucket.maxOf { it.second }
            val label = when {
                idx == 0 && cores.size <= 2 -> "Prime"
                idx == rawBuckets.lastIndex -> "Efficiency"
                else -> "Performance"
            }
            CpuCluster(label, maxFreq, cores)
        }

        // Signature order: smallest/highest-clock first is standard mobile notation (e.g., 1+3+4, 2+6, 1+2+3+2, 1+5+2, 4+4)
        val signature = clusters.joinToString("+") { it.coreIndices.size.toString() }
        val effCores = clusters.last().coreIndices
        val fastCores = clusters.dropLast(1).flatMap { it.coreIndices }.sorted()

        return CpuTopologyProfile(
            totalCores = maxFreqKhzByCore.size,
            clusters = clusters,
            layoutSignature = signature,
            fastCoreIndices = if (fastCores.isNotEmpty()) fastCores else maxFreqKhzByCore.keys.sorted(),
            efficiencyCoreIndices = effCores,
            recommendedVmCoreMaskHex = computeMaskHex(
                if (fastCores.size >= 2) fastCores else maxFreqKhzByCore.keys.sorted()
            ),
            isHeterogeneous = true
        )
    }

    fun readSysfsCpuFrequencies(cpuRootDir: File = File("/sys/devices/system/cpu")): Map<Int, Long> {
        val out = sortedMapOf<Int, Long>()
        val entries = runCatching { cpuRootDir.listFiles() }.getOrNull() ?: return out
        val cpuRegex = Regex("^cpu(\\d+)$")
        for (dir in entries) {
            if (!dir.isDirectory) continue
            val m = cpuRegex.matchEntire(dir.name) ?: continue
            val idx = m.groupValues[1].toIntOrNull() ?: continue
            val maxFile = File(dir, "cpufreq/cpuinfo_max_freq")
            val freq = runCatching {
                if (maxFile.isFile && maxFile.canRead()) maxFile.readText().trim().toLongOrNull() else null
            }.getOrNull()
            if (freq != null && freq > 0L) {
                out[idx] = freq
            }
        }
        return out
    }

    fun detectTopology(cpuRootDir: File = File("/sys/devices/system/cpu")): CpuTopologyProfile {
        return classifyCpuTopology(readSysfsCpuFrequencies(cpuRootDir))
    }

    /**
     * Multi-vendor thermal zone parser prioritizing explicit SoC/CPU/TSENS/MediaTek/BIG labels
     * and ignoring unrelated sensors (skin/modem/quiet).
     */
    fun selectBestThermalReading(
        thermalZones: List<Pair<String, Float>>,
        batteryTempC: Float,
        thermalStatusCode: Int,
        headroomFraction: Float?
    ): ThermalReading {
        val priorityKeywords = listOf("soc", "cpu", "tsens", "mtktscpu", "big", "ap_therm", "cluster")
        val normalized = thermalZones
            .map { (type, temp) -> type.lowercase(Locale.US) to normalizeTempC(temp) }
            .filter { (_, t) -> t in 5.0f..115.0f }

        var chosen: Pair<String, Float>? = null
        for (kw in priorityKeywords) {
            val match = normalized.filter { (t, _) -> t.contains(kw) }.maxByOrNull { it.second }
            if (match != null) {
                chosen = match
                break
            }
        }
        val finalSource: String
        val finalTemp: Float
        when {
            chosen != null -> {
                finalSource = "sysfs:${chosen.first}"
                finalTemp = chosen.second
            }
            batteryTempC in 5.0f..85.0f -> {
                finalSource = "battery_sensor"
                finalTemp = batteryTempC
            }
            headroomFraction != null -> {
                finalSource = "power_manager_headroom"
                finalTemp = (30f + headroomFraction.coerceIn(0f, 1.5f) * 52f)
            }
            else -> {
                finalSource = "unavailable"
                finalTemp = 0f
            }
        }

        val statusLabel = when (thermalStatusCode) {
            0 -> "Normal"
            1 -> "Light"
            2 -> "Moderate"
            3 -> "Severe"
            4 -> "Critical"
            5 -> "Emergency"
            6 -> "Shutdown"
            else -> "Unknown"
        }
        val eco = finalTemp >= ECO_SOFT_THROTTLE_C ||
            thermalStatusCode >= 3 ||
            (headroomFraction != null && headroomFraction >= 0.90f)
        val ceil = finalTemp >= THERMAL_CEILING_C || thermalStatusCode >= 4

        return ThermalReading(
            sourceLabel = finalSource,
            temperatureC = finalTemp,
            thermalStatusCode = thermalStatusCode,
            thermalStatusLabel = statusLabel,
            headroomFraction = headroomFraction,
            shouldThrottleEco = eco,
            ceilingExceeded = ceil
        )
    }

    fun readThermal(context: Context): ThermalReading {
        val pm = runCatching { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
        val statusCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
            runCatching { pm.currentThermalStatus }.getOrDefault(0)
        } else 0
        val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && pm != null) {
            runCatching {
                val v = pm.getThermalHeadroom(10)
                if (v.isNaN() || v < 0f) null else v
            }.getOrNull()
        } else null

        val battTemp = runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            if (tenths > 0) tenths / 10.0f else -1f
        }.getOrDefault(-1f)

        val zones = readThermalZones()
        return selectBestThermalReading(zones, battTemp, statusCode, headroom)
    }

    private fun readThermalZones(root: File = File("/sys/class/thermal")): List<Pair<String, Float>> {
        val list = mutableListOf<Pair<String, Float>>()
        val dirs = runCatching { root.listFiles() }.getOrNull() ?: return list
        for (d in dirs) {
            if (!d.isDirectory || !d.name.startsWith("thermal_zone")) continue
            val type = runCatching { File(d, "type").takeIf { it.canRead() }?.readText()?.trim() }.getOrNull() ?: continue
            val raw = runCatching { File(d, "temp").takeIf { it.canRead() }?.readText()?.trim()?.toFloatOrNull() }.getOrNull() ?: continue
            list.add(type to raw)
        }
        return list
    }

    fun normalizeTempC(raw: Float): Float {
        return when {
            raw > 1000f -> raw / 1000f // millidegrees Celsius
            raw > 150f -> raw / 10f // decidegrees Celsius
            else -> raw
        }
    }

    fun registerThermalStatusListener(
        context: Context,
        onChanged: (statusCode: Int, label: String) -> Unit
    ): (() -> Unit)? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return null
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            val label = when (status) {
                PowerManager.THERMAL_STATUS_NONE -> "Normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Light"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
                else -> "Unknown"
            }
            onChanged(status, label)
        }
        return try {
            pm.addThermalStatusListener(context.mainExecutor, listener);
            { runCatching { pm.removeThermalStatusListener(listener) } }
        } catch (_: Throwable) {
            null
        }
    }

    fun computeAvfCapsLabel(hasVirtualizationFeature: Boolean, capsMask: Int): Pair<String, Boolean> {
        if (!hasVirtualizationFeature && capsMask == 0) {
            return "Unavailable (TCG Mode)" to false
        }
        val supportsCustom = (capsMask and 0x2) != 0
        val label = when {
            supportsCustom -> "AVF Caps 0x${capsMask.toString(16).uppercase(Locale.US)} (Custom VM Ready)"
            capsMask != 0 -> "AVF Caps 0x${capsMask.toString(16).uppercase(Locale.US)} (Protected Only)"
            else -> "AVF Feature Present (Standard)"
        }
        return label to supportsCustom
    }

    fun recommendAudioMode(bluetoothAudioActive: Boolean, isBudgetTier: Boolean): AudioCompatibilityMode {
        return if (bluetoothAudioActive || isBudgetTier) {
            AudioCompatibilityMode.SAFE_BUFFER_BT_SYNC
        } else {
            AudioCompatibilityMode.AUTO_AAUDIO
        }
    }

    private fun computeMaskHex(cores: List<Int>): String {
        var mask = 0L
        for (c in cores) {
            if (c in 0..62) mask = mask or (1L shl c)
        }
        return "0x" + mask.toString(16).uppercase(Locale.US)
    }

    fun formatReadinessSummary(snap: DeviceReadinessSnapshot): String {
        return "${snap.socLabel} • ${snap.gpuFamily} • ${snap.ramTierLabel} (${(snap.totalRamMb / 1024.0).roundToInt()} GB) • " +
            "${snap.maxPanelHz} Hz • CPU ${snap.topology.layoutSignature} • ${snap.avfCapsLabel}"
    }
}
