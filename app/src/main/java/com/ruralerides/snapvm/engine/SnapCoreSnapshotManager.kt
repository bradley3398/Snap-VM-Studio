package com.ruralerides.snapvm.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal object PureBase64 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val DECODE_TABLE = IntArray(128) { -1 }.apply {
        for (i in ALPHABET.indices) this[ALPHABET[i].code] = i
    }

    fun encode(input: ByteArray): String {
        val sb = StringBuilder(((input.size + 2) / 3) * 4)
        var i = 0
        while (i < input.size) {
            val b0 = input[i++].toInt() and 0xFF
            val hasB1 = i < input.size
            val b1 = if (hasB1) input[i++].toInt() and 0xFF else 0
            val hasB2 = i < input.size
            val b2 = if (hasB2) input[i++].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(ALPHABET[(triple ushr 18) and 0x3F])
            sb.append(ALPHABET[(triple ushr 12) and 0x3F])
            sb.append(if (hasB1) ALPHABET[(triple ushr 6) and 0x3F] else '=')
            sb.append(if (hasB2) ALPHABET[triple and 0x3F] else '=')
        }
        return sb.toString()
    }

    fun decode(input: String): ByteArray {
        val out = ByteArrayOutputStream((input.length * 3) / 4)
        var acc = 0
        var bits = 0
        for (ch in input) {
            if (ch == '=' || ch.isWhitespace()) continue
            val code = ch.code
            if (code >= 128) continue
            val v = DECODE_TABLE[code]
            if (v < 0) continue
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((acc ushr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }
}

/**
 * Full serializable CPU + RAM + NVRAM + Media metadata snapshot for instant freeze/resume without reboot.
 */
data class SnapCoreVmSnapshot(
    val id: String,
    val label: String,
    val timestampMs: Long,
    val registers: SnapCoreX86Registers,
    val videoMode: Int,
    val cursorRow: Int,
    val cursorCol: Int,
    val halted: Boolean,
    val totalInstructions: Long,
    val bootSourceName: String,
    val ramGzipBase64: String,
    val nvramJson: String,
    val mountedMediaSummary: List<String> = emptyList()
) {
    fun toSnapJson(): String {
        fun esc(s: String): String = s
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")

        val mediaJoined = mountedMediaSummary.joinToString(";;")
        return buildString {
            append("{")
            append("\"format\":\"SNAPVM_SNAPSHOT_V1\",")
            append("\"id\":\"${esc(id)}\",")
            append("\"label\":\"${esc(label)}\",")
            append("\"timestampMs\":$timestampMs,")
            append("\"ax\":${registers.ax},")
            append("\"bx\":${registers.bx},")
            append("\"cx\":${registers.cx},")
            append("\"dx\":${registers.dx},")
            append("\"si\":${registers.si},")
            append("\"di\":${registers.di},")
            append("\"bp\":${registers.bp},")
            append("\"sp\":${registers.sp},")
            append("\"cs\":${registers.cs},")
            append("\"ds\":${registers.ds},")
            append("\"es\":${registers.es},")
            append("\"ss\":${registers.ss},")
            append("\"ip\":${registers.ip},")
            append("\"flags\":${registers.flags},")
            append("\"videoMode\":$videoMode,")
            append("\"cursorRow\":$cursorRow,")
            append("\"cursorCol\":$cursorCol,")
            append("\"halted\":$halted,")
            append("\"totalInstructions\":$totalInstructions,")
            append("\"bootSourceName\":\"${esc(bootSourceName)}\",")
            append("\"nvramJson\":\"${esc(nvramJson)}\",")
            append("\"mountedMedia\":\"${esc(mediaJoined)}\",")
            append("\"ramGzipBase64\":\"$ramGzipBase64\"")
            append("}")
        }
    }

    companion object {
        fun compressRam(ram: ByteArray): String {
            val baos = ByteArrayOutputStream()
            GZIPOutputStream(baos).use { gz -> gz.write(ram) }
            return PureBase64.encode(baos.toByteArray())
        }

        fun decompressRam(gzipBase64: String, expectedSize: Int = SnapCoreX86Cpu.RAM_SIZE): ByteArray {
            val compressed = PureBase64.decode(gzipBase64)
            val raw = GZIPInputStream(ByteArrayInputStream(compressed)).use { it.readBytes() }
            if (raw.size == expectedSize) return raw
            val out = ByteArray(expectedSize)
            System.arraycopy(raw, 0, out, 0, minOf(raw.size, expectedSize))
            return out
        }

        fun fromSnapJson(json: String): SnapCoreVmSnapshot? {
            if (!json.contains("SNAPVM_SNAPSHOT_V1")) return null
            val fields = parseSnapshotJson(json)
            val id = fields["id"] ?: return null
            val ramB64 = fields["ramGzipBase64"] ?: return null
            return SnapCoreVmSnapshot(
                id = id,
                label = fields["label"] ?: "Imported Snapshot",
                timestampMs = fields["timestampMs"]?.toLongOrNull() ?: System.currentTimeMillis(),
                registers = SnapCoreX86Registers(
                    ax = fields["ax"]?.toIntOrNull() ?: 0,
                    bx = fields["bx"]?.toIntOrNull() ?: 0,
                    cx = fields["cx"]?.toIntOrNull() ?: 0,
                    dx = fields["dx"]?.toIntOrNull() ?: 0,
                    si = fields["si"]?.toIntOrNull() ?: 0,
                    di = fields["di"]?.toIntOrNull() ?: 0,
                    bp = fields["bp"]?.toIntOrNull() ?: 0,
                    sp = fields["sp"]?.toIntOrNull() ?: 0x7BFE,
                    cs = fields["cs"]?.toIntOrNull() ?: 0,
                    ds = fields["ds"]?.toIntOrNull() ?: 0,
                    es = fields["es"]?.toIntOrNull() ?: 0,
                    ss = fields["ss"]?.toIntOrNull() ?: 0,
                    ip = fields["ip"]?.toIntOrNull() ?: 0x7C00,
                    flags = fields["flags"]?.toIntOrNull() ?: 0x0202
                ),
                videoMode = fields["videoMode"]?.toIntOrNull() ?: 0x03,
                cursorRow = fields["cursorRow"]?.toIntOrNull() ?: 0,
                cursorCol = fields["cursorCol"]?.toIntOrNull() ?: 0,
                halted = fields["halted"]?.toBooleanStrictOrNull() ?: false,
                totalInstructions = fields["totalInstructions"]?.toLongOrNull() ?: 0L,
                bootSourceName = fields["bootSourceName"] ?: "Restored Snapshot",
                ramGzipBase64 = ramB64,
                nvramJson = fields["nvramJson"] ?: SnapUefiNvramConfig().serialize(),
                mountedMediaSummary = fields["mountedMedia"]
                    ?.takeIf { it.isNotBlank() }
                    ?.split(";;")
                    ?.filter { it.isNotBlank() }
                    ?: emptyList()
            )
        }

        private fun parseSnapshotJson(json: String): Map<String, String> {
            val map = mutableMapOf<String, String>()
            var i = 0
            val n = json.length
            fun skipWs() { while (i < n && (json[i].isWhitespace() || json[i] == ',' || json[i] == '{' || json[i] == '}')) i++ }
            fun readQuoted(): String {
                if (i >= n || json[i] != '"') return ""
                i++ // skip opening quote
                val sb = StringBuilder()
                while (i < n) {
                    val c = json[i++]
                    if (c == '\\' && i < n) {
                        when (val esc = json[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            else -> sb.append(esc)
                        }
                    } else if (c == '"') {
                        break
                    } else {
                        sb.append(c)
                    }
                }
                return sb.toString()
            }

            while (i < n) {
                skipWs()
                if (i >= n || json[i] != '"') break
                val key = readQuoted()
                while (i < n && (json[i].isWhitespace() || json[i] == ':')) i++
                if (i >= n) break
                val value = if (json[i] == '"') {
                    readQuoted()
                } else {
                    val start = i
                    while (i < n && json[i] != ',' && json[i] != '}' && !json[i].isWhitespace()) i++
                    json.substring(start, i)
                }
                map[key] = value
            }
            return map
        }
    }
}

/**
 * Persistent local Snapshot Store (filesDir/snapcore_snapshots .snap files) supporting Save, Restore,
 * Clone, Delete, Export .snap JSON, and Import .snap JSON.
 */
class SnapCoreSnapshotManager(private val snapshotsDir: File) {
    private val _snapshots = MutableStateFlow<List<SnapCoreVmSnapshot>>(emptyList())
    val snapshots: StateFlow<List<SnapCoreVmSnapshot>> = _snapshots.asStateFlow()

    init {
        reloadFromDisk()
    }

    fun reloadFromDisk() {
        snapshotsDir.mkdirs()
        val loaded = snapshotsDir.listFiles { f -> f.isFile && f.name.endsWith(".snap") }
            ?.mapNotNull { file ->
                runCatching { SnapCoreVmSnapshot.fromSnapJson(file.readText(Charsets.UTF_8)) }.getOrNull()
            }
            ?.sortedByDescending { it.timestampMs }
            ?: emptyList()
        _snapshots.value = loaded
    }

    fun saveSnapshot(
        label: String,
        cpu: SnapCoreX86Cpu,
        bootSourceName: String,
        nvramConfig: SnapUefiNvramConfig,
        mediaSlots: SnapCoreMediaSlotsState
    ): SnapCoreVmSnapshot {
        snapshotsDir.mkdirs()
        val cleanLabel = label.trim().ifEmpty {
            String.format(Locale.US, "Snapshot @ %04X:%04X", cpu.cs and 0xFFFF, cpu.ip and 0xFFFF)
        }
        val snap = SnapCoreVmSnapshot(
            id = UUID.randomUUID().toString().take(12),
            label = cleanLabel,
            timestampMs = System.currentTimeMillis(),
            registers = cpu.snapshotRegisters(),
            videoMode = cpu.videoMode,
            cursorRow = cpu.cursorRow,
            cursorCol = cpu.cursorCol,
            halted = cpu.halted,
            totalInstructions = cpu.totalInstructions,
            bootSourceName = bootSourceName,
            ramGzipBase64 = SnapCoreVmSnapshot.compressRam(cpu.ram),
            nvramJson = nvramConfig.serialize(),
            mountedMediaSummary = mediaSlots.allMounted().map { it.toMetadataString() }
        )
        writeSnapshotFile(snap)
        reloadFromDisk()
        return snap
    }

    fun cloneSnapshot(snapshotId: String): SnapCoreVmSnapshot? {
        val original = _snapshots.value.firstOrNull { it.id == snapshotId } ?: return null
        val cloned = original.copy(
            id = UUID.randomUUID().toString().take(12),
            label = "${original.label} (Clone)",
            timestampMs = System.currentTimeMillis()
        )
        writeSnapshotFile(cloned)
        reloadFromDisk()
        return cloned
    }

    fun deleteSnapshot(snapshotId: String): Boolean {
        val file = File(snapshotsDir, "$snapshotId.snap")
        val deleted = if (file.exists()) file.delete() else false
        reloadFromDisk()
        return deleted
    }

    fun exportSnapshotJson(snapshotId: String): String? {
        val snap = _snapshots.value.firstOrNull { it.id == snapshotId } ?: return null
        return snap.toSnapJson()
    }

    fun importSnapshotJson(rawJson: String): SnapCoreVmSnapshot? {
        val parsed = SnapCoreVmSnapshot.fromSnapJson(rawJson) ?: return null
        val imported = parsed.copy(
            id = UUID.randomUUID().toString().take(12),
            timestampMs = System.currentTimeMillis()
        )
        writeSnapshotFile(imported)
        reloadFromDisk()
        return imported
    }

    private fun writeSnapshotFile(snapshot: SnapCoreVmSnapshot) {
        snapshotsDir.mkdirs()
        File(snapshotsDir, "${snapshot.id}.snap").writeText(snapshot.toSnapJson(), Charsets.UTF_8)
    }
}
