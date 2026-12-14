package com.ruralerides.snapvm.engine

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.data.VmSnapshotEntity
import java.io.File
import java.text.DateFormat
import java.util.Date

data class SnapshotFieldDelta(
    val fieldName: String,
    val leftValue: String,
    val rightValue: String
)

data class QmpSnapshotDiffReport(
    val leftTag: String,
    val rightTag: String,
    val timeDeltaLabel: String,
    val fieldDeltas: List<SnapshotFieldDelta>,
    val blockDeviceSummaries: List<String>,
    val summary: String
)

data class ParsedQemuImgSnapshot(
    val id: String,
    val tag: String,
    val vmSizeLabel: String,
    val dateLabel: String,
    val vmClockLabel: String
)

/**
 * Pure-Kotlin snapshot diff engine and `qemu-img snapshot -l` / QMP block backing-chain analyzer.
 */
object QmpSnapshotDiffEngine {

    fun parseQemuImgSnapshotTable(rawOutput: String): List<ParsedQemuImgSnapshot> {
        if (rawOutput.isBlank()) return emptyList()
        val rows = mutableListOf<ParsedQemuImgSnapshot>()
        val rowRegex = Regex("""^\s*(\d+)\s+(\S+)\s+(.+?)\s+(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2})\s+(\S+).*$""")
        rawOutput.lineSequence().forEach { line ->
            val match = rowRegex.matchEntire(line)
            if (match != null) {
                rows += ParsedQemuImgSnapshot(
                    id = match.groupValues[1],
                    tag = match.groupValues[2],
                    vmSizeLabel = match.groupValues[3],
                    dateLabel = match.groupValues[4],
                    vmClockLabel = match.groupValues[5]
                )
            }
        }
        return rows
    }

    fun compareVmSnapshots(
        left: VmSnapshotEntity?,
        right: VmSnapshotEntity?,
        vm: VirtualMachineEntity?,
        inspector: QmpLiveInspectorSnapshot?
    ): QmpSnapshotDiffReport {
        val leftLabel = left?.tag ?: "Baseline"
        val rightLabel = right?.tag ?: "Live State"

        val deltas = mutableListOf<SnapshotFieldDelta>()
        val leftDesc = left?.description?.trim().orEmpty()
        val rightDesc = right?.description?.trim().orEmpty()
        if (leftDesc != rightDesc) {
            deltas += SnapshotFieldDelta(
                fieldName = "Snapshot Metadata",
                leftValue = leftDesc.ifBlank { "(none)" },
                rightValue = rightDesc.ifBlank { "(none)" }
            )
        }

        if (vm != null) {
            val isWarmTagRight = right != null && right.tag == vm.warmBootSnapshotTag
            val isWarmTagLeft = left != null && left.tag == vm.warmBootSnapshotTag
            if (isWarmTagLeft != isWarmTagRight) {
                deltas += SnapshotFieldDelta(
                    fieldName = "Warm-Resume Slot",
                    leftValue = if (isWarmTagLeft) "Active Warm Resume" else "Standard",
                    rightValue = if (isWarmTagRight) "Active Warm Resume" else "Standard"
                )
            }
            deltas += SnapshotFieldDelta(
                fieldName = "Disk Format & Cache",
                leftValue = "${vm.primaryImageFormat} (${vm.diskCacheMode})",
                rightValue = "${vm.primaryImageFormat} (L2=${if (vm.l2CacheSizeMb > 0) "${vm.l2CacheSizeMb}MB" else "Auto"})"
            )
            val balloonLive = inspector?.balloonActualMb?.let { "${it} MB" } ?: "${vm.ramLimitMb} MB"
            deltas += SnapshotFieldDelta(
                fieldName = "Allocated Memory",
                leftValue = "${vm.ramLimitMb} MB",
                rightValue = balloonLive
            )
        }

        val leftTime = left?.createdAt ?: 0L
        val rightTime = right?.createdAt ?: System.currentTimeMillis()
        val diffMinutes = kotlin.math.abs(rightTime - leftTime) / 60_000L
        val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val timeLabel = when {
            left == null && right == null -> "No snapshots selected"
            diffMinutes < 1L -> "< 1 min apart"
            diffMinutes < 60L -> "$diffMinutes min apart"
            else -> "${diffMinutes / 60L}h ${diffMinutes % 60L}m apart (${fmt.format(Date(rightTime))})"
        }

        val blockLines = inspector?.blockDevices?.map { dev ->
            val fileLabel = dev.insertedFile?.let { File(it).name } ?: "Empty Tray"
            val fmtLabel = dev.driverFormat ?: "raw"
            val backingLabel = dev.backingFile?.let { " -> backing: ${File(it).name}" } ?: ""
            val state = if (dev.trayOpen) "OPEN" else if (dev.readOnly) "RO" else "RW"
            "${dev.device}: $fileLabel [$fmtLabel, $state]$backingLabel"
        }.orEmpty()

        val diskSizeMb = vm?.primaryImageUri
            ?.takeIf { !it.startsWith("content://") && it.isNotBlank() }
            ?.let { path -> File(path).takeIf { it.exists() }?.length()?.div(1024L * 1024L) }
        val summary = buildString {
            append("Comparing '$leftLabel' -> '$rightLabel' ($timeLabel). ")
            if (diskSizeMb != null) append("Disk footprint: ${diskSizeMb} MB. ")
            append("${blockLines.size} live QMP block slot(s) inspected.")
        }

        return QmpSnapshotDiffReport(
            leftTag = leftLabel,
            rightTag = rightLabel,
            timeDeltaLabel = timeLabel,
            fieldDeltas = deltas,
            blockDeviceSummaries = blockLines,
            summary = summary
        )
    }
}
