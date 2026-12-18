package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

/**
 * Checkpoint 4 / Power & Storage Suite:
 * - `SnapPower`: live Watts / mA / mV / temperature & thermal headroom cruise control (ZERO fake readings)
 * - `SnapStorage`: symlink-safe treemap scanner (`Files.walkFileTree`, no `FOLLOW_LINKS`)
 * - QCOW2 header inspector & safe sparse-check metadata
 * - USB OTG / SAF asset offloader with SHA-256 verification
 */
object SnapPowerAndStorageSuiteEngine {

    // =========================================================================
    // SNAPPOWER — LIVE WATTS, THERMAL HEADROOM & CRUISE CONTROL
    // =========================================================================

    enum class CruiseControlAction(val label: String) {
        NORMAL("Normal • Full Headroom"),
        PAUSE_BG_DOWNLOADS("Pause Background Downloads"),
        CAP_FPS_40("Cruise Cap: 40 FPS"),
        CAP_FPS_30_DIM("Thermal Guard: 30 FPS + Dim"),
        EMERGENCY_THROTTLE("Critical Heat: Pause Heavy VMs")
    }

    data class LivePowerTelemetry(
        val batteryPercent: Int,
        val isCharging: Boolean,
        val voltageMv: Int?,
        val currentMa: Int?,
        val powerWatts: Float?,
        val batteryTempC: Float?,
        val thermalHeadroomC: Float?,
        val cruiseAction: CruiseControlAction,
        val thermalHeadroomScore: Float? = null
    )

    fun computeWattsFromMvAndMa(voltageMv: Int?, currentMa: Int?): Float? {
        if (voltageMv == null || currentMa == null || voltageMv <= 0) return null
        return ((voltageMv.toFloat() / 1000f) * (abs(currentMa).toFloat() / 1000f))
    }

    fun evaluateCruiseControl(
        batteryPercent: Int,
        isCharging: Boolean,
        batteryTempC: Float?,
        throttleThresholdC: Float = 44.0f
    ): Pair<Float?, CruiseControlAction> {
        val headroom = batteryTempC?.let { throttleThresholdC - it }
        val action = when {
            batteryTempC != null && batteryTempC >= throttleThresholdC + 2.0f -> CruiseControlAction.EMERGENCY_THROTTLE
            batteryTempC != null && batteryTempC >= throttleThresholdC -> CruiseControlAction.CAP_FPS_30_DIM
            batteryTempC != null && batteryTempC >= throttleThresholdC - 3.0f -> CruiseControlAction.CAP_FPS_40
            !isCharging && batteryPercent <= 15 -> CruiseControlAction.CAP_FPS_30_DIM
            !isCharging && batteryPercent <= 25 -> CruiseControlAction.PAUSE_BG_DOWNLOADS
            else -> CruiseControlAction.NORMAL
        }
        return headroom to action
    }

    fun readLivePowerTelemetry(
        context: Context,
        throttleThresholdC: Float = 44.0f
    ): LivePowerTelemetry {
        val sticky = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pct = if (level >= 0) ((level * 100) / scale).coerceIn(0, 100) else 0
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val charging = plugged != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING
        val voltageMv = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)?.takeIf { it > 0 }
        val tempRaw = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.takeIf { it > 0 }
        val tempC = tempRaw?.div(10f)

        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val currentUa = runCatching {
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        }.getOrNull()?.takeIf { it != Int.MIN_VALUE && it != 0 }
        // Normalize OEM values: many devices report µA (> 10_000) while a few report mA
        val currentMa = currentUa?.let { if (abs(it) > 20_000) it / 1000 else it }
        val watts = computeWattsFromMvAndMa(voltageMv, currentMa)
        val (headroom, action) = evaluateCruiseControl(pct, charging, tempC, throttleThresholdC)
        val pmHeadroom = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                pm?.getThermalHeadroom(10)?.takeIf { !it.isNaN() && it > 0f }
            }.getOrNull()
        } else {
            null
        }
        return LivePowerTelemetry(
            batteryPercent = pct,
            isCharging = charging,
            voltageMv = voltageMv,
            currentMa = currentMa,
            powerWatts = watts,
            batteryTempC = tempC,
            thermalHeadroomC = headroom,
            cruiseAction = action,
            thermalHeadroomScore = pmHeadroom
        )
    }

    // =========================================================================
    // SNAPSTORAGE — SYMLINK-SAFE VISUAL TREEMAP SCANNER
    // =========================================================================

    enum class StorageCategory(val label: String) {
        LINUX_CONTAINERS("Linux Containers"),
        WINE_PREFIXES("Wine / Proton Prefixes"),
        VM_DISKS("VM Disks & ISOs"),
        CUSTOM_DRIVERS("GPU Drivers & Tools"),
        SAVES_BACKUPS("Saves & Backups"),
        CACHES_TEMP("Caches & Temp"),
        OTHER("Other App Data")
    }

    data class StorageBucket(
        val category: StorageCategory,
        val bytes: Long,
        val fileCount: Long,
        val percentOfTotal: Float
    )

    data class TreemapScanReport(
        val totalBytes: Long,
        val totalFiles: Long,
        val buckets: List<StorageBucket>
    )

    fun classifyRelativePath(relPath: String): StorageCategory {
        val low = relPath.replace('\\', '/').lowercase(Locale.ROOT)
        return when {
            low.startsWith("snaplinux_containers/") -> StorageCategory.LINUX_CONTAINERS
            low.startsWith("wine_prefixes/") || low.startsWith("wine_prefix_") -> StorageCategory.WINE_PREFIXES
            low.startsWith("vm_disks/") || low.startsWith("disks/") || low.endsWith(".qcow2") || low.endsWith(".iso") -> StorageCategory.VM_DISKS
            low.startsWith("custom_gpu_drivers/") -> StorageCategory.CUSTOM_DRIVERS
            low.startsWith("snapshared/saves/") || low.contains("backup") || low.contains("snapshot") -> StorageCategory.SAVES_BACKUPS
            low.contains("cache") || low.startsWith("tmp/") || low.endsWith(".part") -> StorageCategory.CACHES_TEMP
            else -> StorageCategory.OTHER
        }
    }

    fun scanStorageTreemap(filesDir: File, maxDepth: Int = 8): TreemapScanReport {
        val bytesMap = mutableMapOf<StorageCategory, Long>()
        val countMap = mutableMapOf<StorageCategory, Long>()
        val rootPath = filesDir.toPath().toAbsolutePath().normalize()

        if (filesDir.isDirectory) {
            runCatching {
                Files.walkFileTree(
                    rootPath,
                    emptySet(), // strictly NO FOLLOW_LINKS
                    maxDepth,
                    object : SimpleFileVisitor<Path>() {
                        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                            if (attrs.isRegularFile && !attrs.isSymbolicLink) {
                                val rel = runCatching { rootPath.relativize(file).toString() }.getOrDefault("")
                                val cat = classifyRelativePath(rel)
                                bytesMap[cat] = (bytesMap[cat] ?: 0L) + attrs.size()
                                countMap[cat] = (countMap[cat] ?: 0L) + 1L
                            }
                            return FileVisitResult.CONTINUE
                        }

                        override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult =
                            FileVisitResult.CONTINUE
                    }
                )
            }
        }
        val totalBytes = bytesMap.values.sum()
        val totalFiles = countMap.values.sum()
        val buckets = StorageCategory.entries.mapNotNull { cat ->
            val b = bytesMap[cat] ?: 0L
            val c = countMap[cat] ?: 0L
            if (b == 0L && c == 0L) null
            else StorageBucket(
                category = cat,
                bytes = b,
                fileCount = c,
                percentOfTotal = if (totalBytes > 0L) (b.toFloat() * 100f / totalBytes.toFloat()) else 0f
            )
        }.sortedByDescending { it.bytes }
        return TreemapScanReport(totalBytes, totalFiles, buckets)
    }

    fun formatBytesHuman(bytes: Long): String = when {
        bytes >= 1_073_741_824L -> "%.2f GB".format(Locale.ROOT, bytes / 1_073_741_824.0)
        bytes >= 1_048_576L -> "%.1f MB".format(Locale.ROOT, bytes / 1_048_576.0)
        bytes >= 1_024L -> "%.0f KB".format(Locale.ROOT, bytes / 1_024.0)
        else -> "$bytes B"
    }

    // =========================================================================
    // QCOW2 HEADER INSPECTOR & RECLAIMABLE SPACE ESTIMATOR
    // =========================================================================

    data class Qcow2HeaderInfo(
        val file: File,
        val isValidQcow2: Boolean,
        val version: Int,
        val virtualSizeBytes: Long,
        val onDiskSizeBytes: Long,
        val clusterBits: Int,
        val hasBackingFile: Boolean,
        val compactionRecommended: Boolean
    )

    fun inspectQcow2Header(file: File): Qcow2HeaderInfo {
        val onDisk = if (file.isFile) file.length() else 0L
        if (!file.isFile || onDisk < 72L) {
            return Qcow2HeaderInfo(file, false, 0, 0L, onDisk, 0, false, false)
        }
        return runCatching {
            val hdr = ByteArray(72)
            RandomAccessFile(file, "r").use { raf -> raf.readFully(hdr) }
            val buf = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN)
            val magic = buf.int // 'Q','F','I',0xfb == 0x514649FB
            val version = buf.int
            val backingOffset = buf.long
            buf.int // backingSize
            val clusterBits = buf.int
            val virtualSize = buf.long
            val valid = magic == 0x514649FB && version in 2..3 && virtualSize >= 0L
            val reclaimRatio = if (virtualSize > 0L) onDisk.toDouble() / virtualSize.toDouble() else 0.0
            Qcow2HeaderInfo(
                file = file,
                isValidQcow2 = valid,
                version = if (valid) version else 0,
                virtualSizeBytes = if (valid) virtualSize else 0L,
                onDiskSizeBytes = onDisk,
                clusterBits = if (valid) clusterBits else 0,
                hasBackingFile = valid && backingOffset > 0L,
                compactionRecommended = valid && onDisk > 128L * 1024L * 1024L && reclaimRatio > 0.65
            )
        }.getOrDefault(Qcow2HeaderInfo(file, false, 0, 0L, onDisk, 0, false, false))
    }

    // =========================================================================
    // SHA-256 VERIFIED OTG / ASSET COPY
    // =========================================================================

    data class VerifiedCopyResult(
        val destination: File,
        val bytesCopied: Long,
        val sha256Hex: String,
        val verifiedMatch: Boolean
    )

    fun sha256OfFile(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { inp ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun copyFileWithSha256Verify(source: File, destination: File, deleteSourceAfterVerify: Boolean = false): VerifiedCopyResult {
        require(source.isFile) { "Source file does not exist: ${source.name}" }
        destination.parentFile?.mkdirs()
        val tmp = File(destination.parentFile, ".${destination.name}.part")
        source.inputStream().use { inp ->
            tmp.outputStream().use { out -> inp.copyTo(out) }
        }
        val srcHash = sha256OfFile(source)
        val tmpHash = sha256OfFile(tmp)
        val matched = srcHash == tmpHash
        if (!matched) {
            tmp.delete()
            return VerifiedCopyResult(destination, 0L, tmpHash, false)
        }
        RootfsSafeIo.deleteDirectoryNoFollow(destination)
        if (!tmp.renameTo(destination)) {
            tmp.copyTo(destination, overwrite = true)
            tmp.delete()
        }
        val bytes = destination.length()
        if (deleteSourceAfterVerify) {
            source.delete()
        }
        return VerifiedCopyResult(destination, bytes, srcHash, true)
    }
}
