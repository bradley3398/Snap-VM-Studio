package com.ruralerides.snapvm.core.qemu

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Real QCOW2 Binary Header Inspector & Atomic QMP Live Snapshot Manager (`QemuLiveSnapshotManager`).
 *
 * - Parses real QCOW2 v2/v3 headers (`QFI\xfb` magic, version, backing file path, cluster bits,
 *   virtual size, and actual allocated host disk size) directly from disk with zero mocking.
 * - Generates injection-safe QMP JSON-RPC payloads for live hot-snapshots (`blockdev-snapshot-sync`),
 *   VM state save/restore (`savevm`/`loadvm` via `human-monitor-command`), dynamic RAM ballooning
 *   (`balloon`), pause/resume (`stop`/`cont`), and graceful ACPI shutdown (`system_powerdown`).
 * - Persists per-VM snapshot metadata catalogs atomically (`.tmp` + `FileDescriptor.sync()` + rename).
 */
class QemuLiveSnapshotManager(
    private val filesDir: File
) {
    companion object {
        const val QCOW2_MAGIC = 0x514649FB // "QFI\xfb" big-endian
        private const val SNAPSHOTS_ROOT = "qemu_phase4_snapshots"
    }

    data class Qcow2HeaderInfo(
        val filePath: String,
        val validQcow2: Boolean,
        val version: Int = 0,
        val clusterSizeBytes: Int = 0,
        val virtualSizeBytes: Long = 0L,
        val physicalSizeBytes: Long = 0L,
        val backingFilePath: String? = null,
        val error: String? = null
    ) {
        val thinProvisionSavedBytes: Long
            get() = (virtualSizeBytes - physicalSizeBytes).coerceAtLeast(0L)
    }

    data class VmSnapshotRecord(
        val snapshotId: String,
        val vmId: String,
        val label: String,
        val overlayFilePath: String?,
        val backingFilePath: String?,
        val includesRamState: Boolean,
        val createdAtEpochMs: Long
    )

    private val snapshotsRoot: File = File(filesDir, SNAPSHOTS_ROOT)
    private val ioLock = Any()

    init {
        snapshotsRoot.mkdirs()
    }

    /**
     * Parses a real QCOW2 v2/v3 binary header (big-endian layout per QEMU QCOW2 specification).
     */
    fun inspectQcow2Header(diskFile: File): Qcow2HeaderInfo {
        if (!diskFile.isFile) {
            return Qcow2HeaderInfo(diskFile.absolutePath, validQcow2 = false, error = "Disk image does not exist")
        }
        val physicalBytes = diskFile.length()
        if (physicalBytes < 72L) {
            return Qcow2HeaderInfo(
                diskFile.absolutePath,
                validQcow2 = false,
                physicalSizeBytes = physicalBytes,
                error = "File too small for QCOW2 header ($physicalBytes bytes)"
            )
        }
        return runCatching {
            FileInputStream(diskFile).use { fis ->
                val hdr = ByteArray(72)
                if (fis.read(hdr) != 72) {
                    return@use Qcow2HeaderInfo(diskFile.absolutePath, validQcow2 = false, error = "Truncated QCOW2 header")
                }
                val bb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN)
                val magic = bb.int
                if (magic != QCOW2_MAGIC) {
                    return@use Qcow2HeaderInfo(
                        diskFile.absolutePath,
                        validQcow2 = false,
                        physicalSizeBytes = physicalBytes,
                        error = "Invalid QCOW2 magic 0x${magic.toUInt().toString(16)}"
                    )
                }
                val version = bb.int
                val backingOffset = bb.long
                val backingSize = bb.int
                val clusterBits = bb.int
                val virtualSize = bb.long

                if (version !in 2..3 || clusterBits !in 9..21 || virtualSize < 0L) {
                    return@use Qcow2HeaderInfo(
                        diskFile.absolutePath,
                        validQcow2 = false,
                        version = version,
                        physicalSizeBytes = physicalBytes,
                        error = "Invalid QCOW2 fields (version=$version, clusterBits=$clusterBits)"
                    )
                }

                var backingPath: String? = null
                if (backingOffset >= 72L && backingSize in 1..4096 && backingOffset + backingSize <= physicalBytes) {
                    val toSkip = backingOffset - 72L
                    var skipped = 0L
                    while (skipped < toSkip) {
                        val s = fis.skip(toSkip - skipped)
                        if (s <= 0L) break
                        skipped += s
                    }
                    val pathBytes = ByteArray(backingSize)
                    val read = fis.read(pathBytes)
                    if (read == backingSize) {
                        backingPath = String(pathBytes, Charsets.UTF_8).trimEnd('\u0000')
                    }
                }

                Qcow2HeaderInfo(
                    filePath = diskFile.absolutePath,
                    validQcow2 = true,
                    version = version,
                    clusterSizeBytes = 1 shl clusterBits,
                    virtualSizeBytes = virtualSize,
                    physicalSizeBytes = physicalBytes,
                    backingFilePath = backingPath
                )
            }
        }.getOrElse { err ->
            Qcow2HeaderInfo(
                diskFile.absolutePath,
                validQcow2 = false,
                physicalSizeBytes = physicalBytes,
                error = err.message ?: "QCOW2 read error"
            )
        }
    }

    // --- Injection-Safe QMP JSON-RPC Builders ---

    fun buildQmpCapabilitiesHandshake(): String =
        JSONObject().put("execute", "qmp_capabilities").toString()

    fun buildQmpExternalLiveSnapshotCommand(
        deviceId: String = "drive0",
        snapshotFilePath: String,
        format: String = "qcow2"
    ): String {
        val safeDev = sanitizeIdentifier(deviceId, "drive0")
        val safeFmt = if (format.equals("raw", ignoreCase = true)) "raw" else "qcow2"
        return JSONObject().apply {
            put("execute", "blockdev-snapshot-sync")
            put(
                "arguments",
                JSONObject().apply {
                    put("device", safeDev)
                    put("snapshot-file", snapshotFilePath)
                    put("format", safeFmt)
                }
            )
        }.toString()
    }

    fun buildQmpSaveVmStateCommand(snapshotTag: String): String {
        val safeTag = sanitizeSnapshotTag(snapshotTag)
        return JSONObject().apply {
            put("execute", "human-monitor-command")
            put("arguments", JSONObject().put("command-line", "savevm $safeTag"))
        }.toString()
    }

    fun buildQmpLoadVmStateCommand(snapshotTag: String): String {
        val safeTag = sanitizeSnapshotTag(snapshotTag)
        return JSONObject().apply {
            put("execute", "human-monitor-command")
            put("arguments", JSONObject().put("command-line", "loadvm $safeTag"))
        }.toString()
    }

    fun buildQmpDeleteVmStateCommand(snapshotTag: String): String {
        val safeTag = sanitizeSnapshotTag(snapshotTag)
        return JSONObject().apply {
            put("execute", "human-monitor-command")
            put("arguments", JSONObject().put("command-line", "delvm $safeTag"))
        }.toString()
    }

    fun buildQmpBalloonTargetCommand(targetRamMb: Int): String {
        val clampedBytes = targetRamMb.coerceIn(256, 32768).toLong() * 1024L * 1024L
        return JSONObject().apply {
            put("execute", "balloon")
            put("arguments", JSONObject().put("value", clampedBytes))
        }.toString()
    }

    fun buildQmpLifecycleCommand(action: String): String {
        val allowed = setOf("stop", "cont", "system_powerdown", "system_reset", "quit", "query-status", "query-block", "query-cpus-fast")
        val clean = action.trim().lowercase(Locale.US)
        require(clean in allowed) { "Unsupported QMP lifecycle command: $action" }
        return JSONObject().put("execute", clean).toString()
    }

    // --- Atomic Snapshot Catalog Persistence ---

    fun listSnapshots(vmId: String): List<VmSnapshotRecord> = synchronized(ioLock) {
        val file = indexFile(vmId)
        if (!file.isFile) return@synchronized emptyList()
        runCatching {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("snapshotId", "").ifBlank { continue }
                    add(
                        VmSnapshotRecord(
                            snapshotId = id,
                            vmId = o.optString("vmId", vmId),
                            label = o.optString("label", id),
                            overlayFilePath = if (o.isNull("overlayFilePath")) null else o.optString("overlayFilePath").ifBlank { null },
                            backingFilePath = if (o.isNull("backingFilePath")) null else o.optString("backingFilePath").ifBlank { null },
                            includesRamState = o.optBoolean("includesRamState", false),
                            createdAtEpochMs = o.optLong("createdAtEpochMs", 0L)
                        )
                    )
                }
            }.sortedByDescending { it.createdAtEpochMs }
        }.getOrDefault(emptyList())
    }

    fun registerSnapshot(record: VmSnapshotRecord): List<VmSnapshotRecord> = synchronized(ioLock) {
        val clean = record.copy(
            snapshotId = sanitizeSnapshotTag(record.snapshotId),
            label = record.label.trim().ifBlank { record.snapshotId }
        )
        val updated = (listSnapshots(clean.vmId).filterNot { it.snapshotId == clean.snapshotId } + clean)
            .sortedByDescending { it.createdAtEpochMs }
        writeIndexLocked(clean.vmId, updated)
        updated
    }

    fun deleteSnapshotRecord(vmId: String, snapshotId: String, deleteOverlayFile: Boolean = false): List<VmSnapshotRecord> =
        synchronized(ioLock) {
            val existing = listSnapshots(vmId)
            val target = existing.firstOrNull { it.snapshotId == snapshotId }
            if (deleteOverlayFile && target?.overlayFilePath != null) {
                runCatching { File(target.overlayFilePath).delete() }
            }
            val updated = existing.filterNot { it.snapshotId == snapshotId }
            writeIndexLocked(vmId, updated)
            updated
        }

    fun sanitizeSnapshotTag(raw: String): String {
        val clean = raw.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_-]+"), "_")
            .trim('_', '-')
            .take(48)
        return clean.ifBlank { "snap_${System.currentTimeMillis()}" }
    }

    private fun sanitizeIdentifier(raw: String, fallback: String): String {
        val clean = raw.replace(Regex("[^a-zA-Z0-9._-]+"), "").take(48)
        return clean.ifBlank { fallback }
    }

    private fun indexFile(vmId: String): File =
        File(snapshotsRoot, "snaps_${sanitizeIdentifier(vmId, "vm")}.json")

    private fun writeIndexLocked(vmId: String, list: List<VmSnapshotRecord>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("snapshotId", s.snapshotId)
                    put("vmId", s.vmId)
                    put("label", s.label)
                    put("overlayFilePath", s.overlayFilePath ?: JSONObject.NULL)
                    put("backingFilePath", s.backingFilePath ?: JSONObject.NULL)
                    put("includesRamState", s.includesRamState)
                    put("createdAtEpochMs", s.createdAtEpochMs)
                }
            )
        }
        writeTextAtomically(indexFile(vmId), arr.toString(2))
    }

    private fun writeTextAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp.${Thread.currentThread().id}")
        FileOutputStream(tmp).use { fos ->
            fos.write(content.toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }
}
