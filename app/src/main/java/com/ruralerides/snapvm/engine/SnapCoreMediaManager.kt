package com.ruralerides.snapvm.engine

import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Virtual drive slots managed by the SnapCore Storage & Media Manager and mapped directly to BIOS INT 13h.
 */
enum class SnapCoreDriveSlot(
    val id: String,
    val label: String,
    val biosDriveNumber: Int,
    val shortName: String
) {
    FD0("fd0", "Floppy Drive (fd0 • 0x00)", 0x00, "fd0"),
    HD0("hd0", "Primary HDD (hd0 • 0x80)", 0x80, "hd0"),
    CD0("cd0", "Virtual CD-ROM (cd0 • 0xE0)", 0xE0, "cd0");

    companion object {
        fun fromId(id: String?): SnapCoreDriveSlot =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: HD0
    }
}

enum class BlankDiskPreset(val label: String, val sizeBytes: Long, val defaultSlot: SnapCoreDriveSlot, val fileExtension: String) {
    FLOPPY_1_44MB("1.44 MB Floppy (fd0)", 1_474_560L, SnapCoreDriveSlot.FD0, "img"),
    RAW_HDD_16MB("16 MB Raw Disk (hd0)", 16L * 1024L * 1024L, SnapCoreDriveSlot.HD0, "img"),
    RAW_HDD_64MB("64 MB Raw Disk (hd0)", 64L * 1024L * 1024L, SnapCoreDriveSlot.HD0, "img")
}

data class SnapCoreMountedMedia(
    val slot: SnapCoreDriveSlot,
    val name: String,
    val totalSizeBytes: Long,
    val inMemoryBytes: ByteArray,
    val backingFilePath: String? = null,
    val hasValidMbrSignature: Boolean = SnapUefiBootResolver.hasValidMbrSignature(inMemoryBytes)
) {
    fun toMetadataString(): String =
        "${slot.id}|${name.replace("|", "_")}|$totalSizeBytes|$hasValidMbrSignature|${backingFilePath ?: ""}"
}

data class SnapCoreMediaSlotsState(
    val fd0: SnapCoreMountedMedia? = null,
    val hd0: SnapCoreMountedMedia? = null,
    val cd0: SnapCoreMountedMedia? = null
) {
    fun get(slot: SnapCoreDriveSlot): SnapCoreMountedMedia? = when (slot) {
        SnapCoreDriveSlot.FD0 -> fd0
        SnapCoreDriveSlot.HD0 -> hd0
        SnapCoreDriveSlot.CD0 -> cd0
    }

    fun allMounted(): List<SnapCoreMountedMedia> = listOfNotNull(fd0, hd0, cd0)
}

/**
 * Storage & Media Manager supporting real `.img`, `.iso`, `.bin`, `.flp` mounting into `fd0`, `hd0`, `cd0`
 * plus a real Blank Disk Generator (1.44 MB floppy, 16 MB HDD, 64 MB HDD) wired directly to SnapCore INT 13h
 * and SnapUEFI Boot Manager.
 */
class SnapCoreMediaManager(private val mediaDir: File) {
    private val _slots = MutableStateFlow(SnapCoreMediaSlotsState())
    val slots: StateFlow<SnapCoreMediaSlotsState> = _slots.asStateFlow()

    fun mountBytes(
        slot: SnapCoreDriveSlot,
        name: String,
        bytes: ByteArray,
        totalSizeBytes: Long = bytes.size.toLong(),
        backingFilePath: String? = null
    ): SnapCoreMountedMedia {
        // Keep up to 4 MB directly in RAM buffer for instant zero-latency INT 13h reads
        val clamped = if (bytes.size > MAX_IN_MEMORY_BYTES) bytes.copyOf(MAX_IN_MEMORY_BYTES) else bytes.copyOf()
        val mounted = SnapCoreMountedMedia(
            slot = slot,
            name = name,
            totalSizeBytes = maxOf(totalSizeBytes, clamped.size.toLong()),
            inMemoryBytes = clamped,
            backingFilePath = backingFilePath,
            hasValidMbrSignature = SnapUefiBootResolver.hasValidMbrSignature(clamped)
        )
        setSlot(slot, mounted)
        return mounted
    }

    fun mountFile(slot: SnapCoreDriveSlot, file: File): SnapCoreMountedMedia? {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        val readLen = minOf(file.length(), MAX_IN_MEMORY_BYTES.toLong()).toInt()
        val buf = ByteArray(readLen)
        file.inputStream().use { input ->
            var off = 0
            while (off < readLen) {
                val n = input.read(buf, off, readLen - off)
                if (n <= 0) break
                off += n
            }
        }
        return mountBytes(
            slot = slot,
            name = file.name,
            bytes = buf,
            totalSizeBytes = file.length(),
            backingFilePath = file.absolutePath
        )
    }

    fun eject(slot: SnapCoreDriveSlot) {
        setSlot(slot, null)
    }

    /**
     * Generates a real blank disk file on disk (1.44 MB floppy, 16 MB or 64 MB sparse raw disk),
     * optionally stamping a bootable SnapCore MBR if requested, and mounts it immediately into its slot.
     */
    fun createBlankDisk(
        preset: BlankDiskPreset,
        customName: String? = null,
        installSandboxBootSector: Boolean = false
    ): SnapCoreMountedMedia {
        mediaDir.mkdirs()
        val safeBase = (customName?.trim()?.takeIf { it.isNotEmpty() }
            ?: preset.name.lowercase() + "_" + (System.currentTimeMillis() % 100_000))
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val fileName = if (safeBase.endsWith(".${preset.fileExtension}", ignoreCase = true)) {
            safeBase
        } else {
            "$safeBase.${preset.fileExtension}"
        }
        val outFile = File(mediaDir, fileName)
        val initialBufferSize = minOf(preset.sizeBytes, 1_474_560L).toInt()
        val memBytes = ByteArray(initialBufferSize)
        if (installSandboxBootSector) {
            val mbr = SnapCoreMicroAssembler.buildDefaultSandboxBootSector()
            System.arraycopy(mbr, 0, memBytes, 0, minOf(mbr.size, memBytes.size))
        }
        RandomAccessFile(outFile, "rw").use { raf ->
            raf.setLength(preset.sizeBytes)
            if (installSandboxBootSector) {
                raf.seek(0L)
                raf.write(memBytes, 0, 512)
            }
        }
        return mountBytes(
            slot = preset.defaultSlot,
            name = fileName,
            bytes = memBytes,
            totalSizeBytes = preset.sizeBytes,
            backingFilePath = outFile.absolutePath
        )
    }

    private fun setSlot(slot: SnapCoreDriveSlot, media: SnapCoreMountedMedia?) {
        val cur = _slots.value
        _slots.value = when (slot) {
            SnapCoreDriveSlot.FD0 -> cur.copy(fd0 = media)
            SnapCoreDriveSlot.HD0 -> cur.copy(hd0 = media)
            SnapCoreDriveSlot.CD0 -> cur.copy(cd0 = media)
        }
    }

    companion object {
        const val MAX_IN_MEMORY_BYTES = 4 * 1024 * 1024
    }
}
