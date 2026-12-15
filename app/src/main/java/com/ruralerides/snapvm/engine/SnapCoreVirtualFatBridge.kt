package com.ruralerides.snapvm.engine

import java.io.ByteArrayOutputStream
import java.util.Locale

data class VirtualFatFileInput(
    val fileName: String,
    val data: ByteArray
)

data class VirtualFatFileEntry(
    val shortName83: String,
    val displayName: String,
    val sizeBytes: Int,
    val firstCluster: Int,
    val attributes: Int
)

/**
 * Authentic FAT12 (1.44 MB floppy `fd1`) & FAT16 (16 MB disk `hd1`) Virtual Disk Packer, Browser & Extractor.
 * Builds spec-valid BPB, FAT1/FAT2 allocation tables, 8.3 root directory entries, and cluster chains
 * directly from host files, and reads/extracts files back from any mounted FAT12/FAT16 virtual disk!
 */
object SnapCoreVirtualFatBridge {

    private const val SECTOR_SIZE = 512

    /**
     * Packs host files into a standard 1.44 MB FAT12 floppy disk image (2880 sectors x 512 B).
     */
    fun buildFat12FloppyImage(
        files: List<VirtualFatFileInput>,
        volumeLabel: String = "SNAPSHARED "
    ): ByteArray {
        val totalSectors = 2880
        val sectorsPerCluster = 1
        val reservedSectors = 1
        val numFats = 2
        val rootEntries = 224
        val sectorsPerFat = 9
        val img = ByteArray(totalSectors * SECTOR_SIZE)

        // Boot jump + OEM ID
        img[0] = 0xEB.toByte(); img[1] = 0x3C; img[2] = 0x90.toByte()
        writeAscii(img, 3, "SNAPFAT ", 8)
        writeLe16(img, 11, SECTOR_SIZE)
        img[13] = sectorsPerCluster.toByte()
        writeLe16(img, 14, reservedSectors)
        img[16] = numFats.toByte()
        writeLe16(img, 17, rootEntries)
        writeLe16(img, 19, totalSectors)
        img[21] = 0xF0.toByte() // 3.5" 1.44MB floppy media descriptor
        writeLe16(img, 22, sectorsPerFat)
        writeLe16(img, 24, 18) // sectors per track
        writeLe16(img, 26, 2)  // heads
        img[38] = 0x29 // extended boot signature
        writeLe32(img, 39, 0x2026BC12) // volume serial
        writeAscii(img, 43, volumeLabel, 11)
        writeAscii(img, 54, "FAT12   ", 8)
        img[510] = 0x55
        img[511] = 0xAA.toByte()

        val fat1Offset = reservedSectors * SECTOR_SIZE
        val fat2Offset = fat1Offset + sectorsPerFat * SECTOR_SIZE
        val rootDirOffset = fat2Offset + sectorsPerFat * SECTOR_SIZE
        val rootDirSectors = (rootEntries * 32 + SECTOR_SIZE - 1) / SECTOR_SIZE
        val dataStartOffset = rootDirOffset + rootDirSectors * SECTOR_SIZE

        // Initialize FAT1 media bytes
        setFat12Entry(img, fat1Offset, 0, 0xFF0)
        setFat12Entry(img, fat1Offset, 1, 0xFFF)

        var nextCluster = 2
        var dirIdx = 0
        val usedNames = mutableSetOf<String>()

        for (file in files) {
            if (dirIdx >= rootEntries) break
            val name83 = toUnique83Name(file.fileName, usedNames)
            usedNames.add(name83)

            val clusterSize = sectorsPerCluster * SECTOR_SIZE
            val clustersNeeded = if (file.data.isEmpty()) 0 else (file.data.size + clusterSize - 1) / clusterSize
            val maxClusters = ((img.size - dataStartOffset) / clusterSize) + 2
            if (nextCluster + clustersNeeded > maxClusters) break

            val firstCluster = if (clustersNeeded == 0) 0 else nextCluster
            var remaining = file.data.size
            var srcOffset = 0
            for (c in 0 until clustersNeeded) {
                val curCluster = nextCluster++
                val isLast = (c == clustersNeeded - 1)
                setFat12Entry(img, fat1Offset, curCluster, if (isLast) 0xFFF else nextCluster)
                val destOffset = dataStartOffset + (curCluster - 2) * clusterSize
                val toCopy = minOf(remaining, clusterSize)
                System.arraycopy(file.data, srcOffset, img, destOffset, toCopy)
                srcOffset += toCopy
                remaining -= toCopy
            }

            writeRootDirEntry(img, rootDirOffset + dirIdx * 32, name83, firstCluster, file.data.size)
            dirIdx++
        }

        // Mirror FAT1 -> FAT2
        System.arraycopy(img, fat1Offset, img, fat2Offset, sectorsPerFat * SECTOR_SIZE)
        return img
    }

    /**
     * Packs host files into a compact FAT16 disk image (default 4 MB in-RAM friendly or custom MB)
     * suitable for `hd1` / `hd0` mounting.
     */
    fun buildFat16DiskImage(
        files: List<VirtualFatFileInput>,
        sizeMb: Int = 4,
        volumeLabel: String = "SNAPFAT16  "
    ): ByteArray {
        val clampedMb = sizeMb.coerceIn(2, 16)
        val totalSectors = clampedMb * 2048
        val sectorsPerCluster = 4 // 2 KB clusters
        val reservedSectors = 1
        val numFats = 2
        val rootEntries = 512
        val sectorsPerFat = 16
        val img = ByteArray(totalSectors * SECTOR_SIZE)

        img[0] = 0xEB.toByte(); img[1] = 0x3C; img[2] = 0x90.toByte()
        writeAscii(img, 3, "SNAPFAT ", 8)
        writeLe16(img, 11, SECTOR_SIZE)
        img[13] = sectorsPerCluster.toByte()
        writeLe16(img, 14, reservedSectors)
        img[16] = numFats.toByte()
        writeLe16(img, 17, rootEntries)
        writeLe16(img, 19, if (totalSectors <= 65535) totalSectors else 0)
        img[21] = 0xF8.toByte() // Fixed disk media descriptor
        writeLe16(img, 22, sectorsPerFat)
        writeLe16(img, 24, 63)
        writeLe16(img, 26, 16)
        writeLe32(img, 32, totalSectors)
        img[38] = 0x29
        writeLe32(img, 39, 0x2026BC16)
        writeAscii(img, 43, volumeLabel, 11)
        writeAscii(img, 54, "FAT16   ", 8)
        img[510] = 0x55
        img[511] = 0xAA.toByte()

        val fat1Offset = reservedSectors * SECTOR_SIZE
        val fat2Offset = fat1Offset + sectorsPerFat * SECTOR_SIZE
        val rootDirOffset = fat2Offset + sectorsPerFat * SECTOR_SIZE
        val rootDirSectors = (rootEntries * 32 + SECTOR_SIZE - 1) / SECTOR_SIZE
        val dataStartOffset = rootDirOffset + rootDirSectors * SECTOR_SIZE

        writeLe16(img, fat1Offset + 0, 0xFFF8)
        writeLe16(img, fat1Offset + 2, 0xFFFF)

        var nextCluster = 2
        var dirIdx = 0
        val usedNames = mutableSetOf<String>()

        for (file in files) {
            if (dirIdx >= rootEntries) break
            val name83 = toUnique83Name(file.fileName, usedNames)
            usedNames.add(name83)

            val clusterSize = sectorsPerCluster * SECTOR_SIZE
            val clustersNeeded = if (file.data.isEmpty()) 0 else (file.data.size + clusterSize - 1) / clusterSize
            val maxClusters = ((img.size - dataStartOffset) / clusterSize) + 2
            if (nextCluster + clustersNeeded > maxClusters) break

            val firstCluster = if (clustersNeeded == 0) 0 else nextCluster
            var remaining = file.data.size
            var srcOffset = 0
            for (c in 0 until clustersNeeded) {
                val curCluster = nextCluster++
                val isLast = (c == clustersNeeded - 1)
                writeLe16(img, fat1Offset + curCluster * 2, if (isLast) 0xFFFF else nextCluster)
                val destOffset = dataStartOffset + (curCluster - 2) * clusterSize
                val toCopy = minOf(remaining, clusterSize)
                System.arraycopy(file.data, srcOffset, img, destOffset, toCopy)
                srcOffset += toCopy
                remaining -= toCopy
            }

            writeRootDirEntry(img, rootDirOffset + dirIdx * 32, name83, firstCluster, file.data.size)
            dirIdx++
        }

        System.arraycopy(img, fat1Offset, img, fat2Offset, sectorsPerFat * SECTOR_SIZE)
        return img
    }

    /**
     * Parses any mounted FAT12 or FAT16 virtual disk image and lists all root directory files.
     */
    fun listFiles(diskBytes: ByteArray): List<VirtualFatFileEntry> {
        val layout = parseBpb(diskBytes) ?: return emptyList()
        val entries = mutableListOf<VirtualFatFileEntry>()
        for (i in 0 until layout.rootEntries) {
            val off = layout.rootDirOffset + i * 32
            if (off + 32 > diskBytes.size) break
            val firstByte = diskBytes[off].toInt() and 0xFF
            if (firstByte == 0x00) break // end of dir
            if (firstByte == 0xE5) continue // deleted
            val attr = diskBytes[off + 11].toInt() and 0xFF
            if ((attr and 0x08) != 0 || (attr and 0x10) != 0 || attr == 0x0F) continue // volume label / dir / LFN

            val base = String(diskBytes, off, 8, Charsets.US_ASCII).trimEnd()
            val ext = String(diskBytes, off + 8, 3, Charsets.US_ASCII).trimEnd()
            val display = if (ext.isEmpty()) base else "$base.$ext"
            val shortName83 = String(diskBytes, off, 11, Charsets.US_ASCII)
            val firstCluster = readLe16(diskBytes, off + 26)
            val size = readLe32(diskBytes, off + 28)
            entries.add(VirtualFatFileEntry(shortName83, display, size, firstCluster, attr))
        }
        return entries
    }

    /**
     * Extracts exact file bytes by following the FAT12 or FAT16 cluster chain inside a virtual disk image.
     */
    fun extractFile(diskBytes: ByteArray, entry: VirtualFatFileEntry): ByteArray? {
        val layout = parseBpb(diskBytes) ?: return null
        if (entry.sizeBytes <= 0 || entry.firstCluster < 2) return ByteArray(0)
        val out = ByteArrayOutputStream(entry.sizeBytes)
        val clusterSize = layout.sectorsPerCluster * layout.bytesPerSector
        var cluster = entry.firstCluster
        var remaining = entry.sizeBytes
        var guard = 0
        while (remaining > 0 && cluster >= 2 && guard++ < 65536) {
            val dataOff = layout.dataStartOffset + (cluster - 2) * clusterSize
            if (dataOff < 0 || dataOff >= diskBytes.size) break
            val toRead = minOf(remaining, clusterSize, diskBytes.size - dataOff)
            out.write(diskBytes, dataOff, toRead)
            remaining -= toRead
            val next = if (layout.isFat16) {
                readLe16(diskBytes, layout.fat1Offset + cluster * 2)
            } else {
                getFat12Entry(diskBytes, layout.fat1Offset, cluster)
            }
            val eofThreshold = if (layout.isFat16) 0xFFF8 else 0xFF8
            if (next >= eofThreshold || next < 2) break
            cluster = next
        }
        return out.toByteArray()
    }

    private data class FatLayout(
        val bytesPerSector: Int,
        val sectorsPerCluster: Int,
        val fat1Offset: Int,
        val rootDirOffset: Int,
        val rootEntries: Int,
        val dataStartOffset: Int,
        val isFat16: Boolean
    )

    private fun parseBpb(disk: ByteArray): FatLayout? {
        if (disk.size < 512) return null
        val bps = readLe16(disk, 11)
        val spc = disk[13].toInt() and 0xFF
        val reserved = readLe16(disk, 14)
        val numFats = disk[16].toInt() and 0xFF
        val rootEntries = readLe16(disk, 17)
        val spf = readLe16(disk, 22)
        if (bps != 512 || spc == 0 || numFats == 0 || rootEntries == 0 || spf == 0) return null
        val fsType = String(disk, 54, 8, Charsets.US_ASCII)
        val isFat16 = fsType.startsWith("FAT16") || (disk.size > 2_000_000 && !fsType.startsWith("FAT12"))
        val fat1Offset = reserved * bps
        val rootDirOffset = fat1Offset + numFats * spf * bps
        val rootSectors = (rootEntries * 32 + bps - 1) / bps
        val dataStartOffset = rootDirOffset + rootSectors * bps
        if (dataStartOffset >= disk.size) return null
        return FatLayout(bps, spc, fat1Offset, rootDirOffset, rootEntries, dataStartOffset, isFat16)
    }

    private fun writeRootDirEntry(img: ByteArray, offset: Int, name83: String, firstCluster: Int, sizeBytes: Int) {
        writeAscii(img, offset, name83, 11)
        img[offset + 11] = 0x20 // ARCHIVE attribute
        writeLe16(img, offset + 26, firstCluster)
        writeLe32(img, offset + 28, sizeBytes)
    }

    private fun toUnique83Name(rawName: String, used: Set<String>): String {
        val clean = rawName.substringAfterLast('/').substringAfterLast('\\')
            .uppercase(Locale.US)
            .replace(Regex("[^A-Z0-9._-]"), "_")
        val dotIdx = clean.lastIndexOf('.')
        val rawBase = (if (dotIdx > 0) clean.substring(0, dotIdx) else clean).replace(".", "")
        val rawExt = if (dotIdx > 0 && dotIdx < clean.length - 1) clean.substring(dotIdx + 1) else ""
        var base = rawBase.take(8).ifEmpty { "FILE" }
        val ext = rawExt.take(3)
        var candidate = base.padEnd(8, ' ') + ext.padEnd(3, ' ')
        var suffix = 1
        while (candidate in used && suffix < 99) {
            val tag = "~$suffix"
            base = (rawBase.take(8 - tag.length) + tag).take(8)
            candidate = base.padEnd(8, ' ') + ext.padEnd(3, ' ')
            suffix++
        }
        return candidate
    }

    private fun setFat12Entry(img: ByteArray, fatOffset: Int, cluster: Int, value: Int) {
        val byteIdx = fatOffset + (cluster * 3) / 2
        if (byteIdx + 1 >= img.size) return
        val v = value and 0xFFF
        if ((cluster and 1) == 0) {
            img[byteIdx] = (v and 0xFF).toByte()
            img[byteIdx + 1] = (((img[byteIdx + 1].toInt() and 0xF0) or ((v ushr 8) and 0x0F))).toByte()
        } else {
            img[byteIdx] = (((img[byteIdx].toInt() and 0x0F) or ((v shl 4) and 0xF0))).toByte()
            img[byteIdx + 1] = ((v ushr 4) and 0xFF).toByte()
        }
    }

    private fun getFat12Entry(img: ByteArray, fatOffset: Int, cluster: Int): Int {
        val byteIdx = fatOffset + (cluster * 3) / 2
        if (byteIdx + 1 >= img.size) return 0xFFF
        val lo = img[byteIdx].toInt() and 0xFF
        val hi = img[byteIdx + 1].toInt() and 0xFF
        return if ((cluster and 1) == 0) {
            (lo or ((hi and 0x0F) shl 8)) and 0xFFF
        } else {
            ((lo ushr 4) or (hi shl 4)) and 0xFFF
        }
    }

    private fun writeAscii(buf: ByteArray, offset: Int, text: String, len: Int) {
        for (i in 0 until len) {
            val ch = if (i < text.length) text[i].code and 0x7F else ' '.code
            buf[offset + i] = ch.toByte()
        }
    }

    private fun writeLe16(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeLe32(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun readLe16(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)

    private fun readLe32(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)
}
