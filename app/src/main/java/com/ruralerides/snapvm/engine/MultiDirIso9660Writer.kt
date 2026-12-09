package com.ruralerides.snapvm.engine

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-Kotlin, spec-compliant Multi-Directory ISO-9660 (ECMA-119) + Joliet (UCS-2BE Level 3) Writer.
 *
 * Supports root files PLUS real subdirectories (`\win7_x86`, `\win7_x64`, `\win_arm64`, `\linux`)
 * with proper PVD (Sector 16), Joliet SVD (Sector 17), Volume Descriptor Terminator (Sector 18),
 * L-Path & M-Path tables for both ISO-9660 and Joliet, and sector-aligned directory extents.
 */
object MultiDirIso9660Writer {

    private const val SECTOR_SIZE = 2048

    private data class FileNode(
        val name: String,
        val isoName: String,
        val bytes: ByteArray,
        var lba: Int = 0
    )

    private data class DirNode(
        val name: String,
        val isoName: String,
        val files: MutableList<FileNode> = mutableListOf(),
        var isoDirLba: Int = 0,
        var isoDirBytes: ByteArray = ByteArray(0),
        var jolietDirLba: Int = 0,
        var jolietDirBytes: ByteArray = ByteArray(0)
    )

    /**
     * Packages [rootFiles] and [subdirectories] (map of subdir name -> map of filename -> bytes)
     * into a spec-valid ISO-9660 + Joliet image written to [outputIsoFile].
     */
    fun writeMultiDirectoryIso(
        rootFiles: Map<String, ByteArray>,
        subdirectories: Map<String, Map<String, ByteArray>>,
        outputIsoFile: File,
        volumeLabel: String = "SNAPDRIVERS"
    ): File {
        val cleanVol = volumeLabel.uppercase(Locale.US).replace(Regex("[^A-Z0-9_]"), "_").take(32).ifBlank { "SNAPDRIVERS" }

        val usedRootIso = mutableSetOf<String>()
        val rootNode = DirNode(name = "", isoName = "")
        for ((name, data) in rootFiles) {
            rootNode.files.add(FileNode(name, makeIso83(name, usedRootIso), data))
        }

        val subDirNodes = mutableListOf<DirNode>()
        for ((dirName, dirFiles) in subdirectories) {
            val cleanDirIso = dirName.uppercase(Locale.US).replace(Regex("[^A-Z0-9_]"), "_").take(8).ifBlank { "DIR" }
            val dn = DirNode(name = dirName, isoName = cleanDirIso)
            val usedSub = mutableSetOf<String>()
            for ((fn, data) in dirFiles) {
                dn.files.add(FileNode(fn, makeIso83(fn, usedSub), data))
            }
            subDirNodes.add(dn)
        }

        // Layout plan:
        // Sectors 0..15 : System Area (zeroed)
        // Sector 16     : Primary Volume Descriptor (PVD)
        // Sector 17     : Joliet Supplementary Volume Descriptor (SVD)
        // Sector 18     : Volume Descriptor Set Terminator
        // Sector 19     : ISO L-Path Table
        // Sector 20     : ISO M-Path Table
        // Sector 21     : Joliet L-Path Table
        // Sector 22     : Joliet M-Path Table
        // Sector 23..   : Directory extents (ISO root, ISO subdirs, Joliet root, Joliet subdirs)
        // After dirs    : File data extents
        val isoLPathLba = 19
        val isoMPathLba = 20
        val jolietLPathLba = 21
        val jolietMPathLba = 22

        // First pass: measure directory sizes so we can assign exact LBAs before finalizing directory records
        var cursorLba = 23
        rootNode.isoDirLba = cursorLba
        val rootIsoDummy = buildDirExtent(rootNode.isoDirLba, rootNode.isoDirLba, subDirNodes, rootNode.files, isJoliet = false)
        cursorLba += sectorsFor(rootIsoDummy.size)

        for (sd in subDirNodes) {
            sd.isoDirLba = cursorLba
            val sdDummy = buildDirExtent(sd.isoDirLba, rootNode.isoDirLba, emptyList(), sd.files, isJoliet = false)
            cursorLba += sectorsFor(sdDummy.size)
        }

        rootNode.jolietDirLba = cursorLba
        val rootJolDummy = buildDirExtent(rootNode.jolietDirLba, rootNode.jolietDirLba, subDirNodes, rootNode.files, isJoliet = true)
        cursorLba += sectorsFor(rootJolDummy.size)

        for (sd in subDirNodes) {
            sd.jolietDirLba = cursorLba
            val sdDummy = buildDirExtent(sd.jolietDirLba, rootNode.jolietDirLba, emptyList(), sd.files, isJoliet = true)
            cursorLba += sectorsFor(sdDummy.size)
        }

        // Assign file LBAs
        for (f in rootNode.files) {
            f.lba = cursorLba
            cursorLba += sectorsFor(f.bytes.size).coerceAtLeast(1)
        }
        for (sd in subDirNodes) {
            for (f in sd.files) {
                f.lba = cursorLba
                cursorLba += sectorsFor(f.bytes.size).coerceAtLeast(1)
            }
        }
        val totalVolumeSectors = cursorLba

        // Second pass: materialize exact directory bytes with true file & subdir LBAs and sizes
        for (sd in subDirNodes) {
            sd.isoDirBytes = padToSectorMultiple(buildDirExtent(sd.isoDirLba, rootNode.isoDirLba, emptyList(), sd.files, isJoliet = false))
            sd.jolietDirBytes = padToSectorMultiple(buildDirExtent(sd.jolietDirLba, rootNode.jolietDirLba, emptyList(), sd.files, isJoliet = true))
        }
        rootNode.isoDirBytes = padToSectorMultiple(buildDirExtent(rootNode.isoDirLba, rootNode.isoDirLba, subDirNodes, rootNode.files, isJoliet = false))
        rootNode.jolietDirBytes = padToSectorMultiple(buildDirExtent(rootNode.jolietDirLba, rootNode.jolietDirLba, subDirNodes, rootNode.files, isJoliet = true))

        val isoLPath = buildPathTable(rootNode.isoDirLba, subDirNodes, isJoliet = false, littleEndian = true)
        val isoMPath = buildPathTable(rootNode.isoDirLba, subDirNodes, isJoliet = false, littleEndian = false)
        val jolLPath = buildPathTable(rootNode.jolietDirLba, subDirNodes, isJoliet = true, littleEndian = true)
        val jolMPath = buildPathTable(rootNode.jolietDirLba, subDirNodes, isJoliet = true, littleEndian = false)

        val pvd = buildVolumeDescriptor(
            isJoliet = false,
            volumeLabel = cleanVol,
            totalSectors = totalVolumeSectors,
            pathTableSize = isoLPath.size,
            lPathLba = isoLPathLba,
            mPathLba = isoMPathLba,
            rootLba = rootNode.isoDirLba,
            rootSize = rootNode.isoDirBytes.size
        )
        val svd = buildVolumeDescriptor(
            isJoliet = true,
            volumeLabel = cleanVol,
            totalSectors = totalVolumeSectors,
            pathTableSize = jolLPath.size,
            lPathLba = jolietLPathLba,
            mPathLba = jolietMPathLba,
            rootLba = rootNode.jolietDirLba,
            rootSize = rootNode.jolietDirBytes.size
        )
        val terminator = ByteArray(SECTOR_SIZE).apply {
            this[0] = 0xFF.toByte()
            "CD001".toByteArray(StandardCharsets.US_ASCII).copyInto(this, 1)
            this[6] = 1
        }

        outputIsoFile.parentFile?.mkdirs()
        outputIsoFile.outputStream().buffered().use { out ->
            out.write(ByteArray(16 * SECTOR_SIZE))
            out.write(pvd)
            out.write(svd)
            out.write(terminator)
            out.write(padSingleSector(isoLPath))
            out.write(padSingleSector(isoMPath))
            out.write(padSingleSector(jolLPath))
            out.write(padSingleSector(jolMPath))

            out.write(rootNode.isoDirBytes)
            for (sd in subDirNodes) out.write(sd.isoDirBytes)
            out.write(rootNode.jolietDirBytes)
            for (sd in subDirNodes) out.write(sd.jolietDirBytes)

            fun writeFileAligned(data: ByteArray) {
                out.write(data)
                val rem = data.size % SECTOR_SIZE
                if (data.isEmpty()) {
                    out.write(ByteArray(SECTOR_SIZE))
                } else if (rem != 0) {
                    out.write(ByteArray(SECTOR_SIZE - rem))
                }
            }
            for (f in rootNode.files) writeFileAligned(f.bytes)
            for (sd in subDirNodes) {
                for (f in sd.files) writeFileAligned(f.bytes)
            }
        }
        return outputIsoFile
    }

    private fun buildDirExtent(
        selfLba: Int,
        parentLba: Int,
        subDirs: List<DirNode>,
        files: List<FileNode>,
        isJoliet: Boolean
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        var sectorOffset = 0

        fun appendRec(rec: ByteArray) {
            if (sectorOffset + rec.size > SECTOR_SIZE) {
                baos.write(ByteArray(SECTOR_SIZE - sectorOffset))
                sectorOffset = 0
            }
            baos.write(rec)
            sectorOffset += rec.size
            if (sectorOffset == SECTOR_SIZE) sectorOffset = 0
        }

        val selfSizeEstimate = SECTOR_SIZE
        appendRec(buildDirRecord(byteArrayOf(0x00), selfLba, selfSizeEstimate, isDirectory = true))
        appendRec(buildDirRecord(byteArrayOf(0x01), parentLba, selfSizeEstimate, isDirectory = true))

        for (sd in subDirs) {
            val lba = if (isJoliet) sd.jolietDirLba else sd.isoDirLba
            val size = (if (isJoliet) sd.jolietDirBytes.size else sd.isoDirBytes.size).takeIf { it > 0 } ?: SECTOR_SIZE
            val nameBytes = if (isJoliet) {
                sd.name.toByteArray(StandardCharsets.UTF_16BE)
            } else {
                sd.isoName.toByteArray(StandardCharsets.US_ASCII)
            }
            appendRec(buildDirRecord(nameBytes, lba, size, isDirectory = true))
        }

        for (f in files) {
            val nameBytes = if (isJoliet) {
                "${f.name};1".toByteArray(StandardCharsets.UTF_16BE)
            } else {
                "${f.isoName};1".toByteArray(StandardCharsets.US_ASCII)
            }
            appendRec(buildDirRecord(nameBytes, f.lba, f.bytes.size, isDirectory = false))
        }

        return baos.toByteArray()
    }

    private fun buildDirRecord(
        nameBytes: ByteArray,
        extentLba: Int,
        dataLength: Int,
        isDirectory: Boolean
    ): ByteArray {
        val rawLen = 33 + nameBytes.size
        val recLen = if (rawLen % 2 == 1) rawLen + 1 else rawLen
        val rec = ByteArray(recLen)
        rec[0] = recLen.toByte()
        putBothEndianInt(rec, 2, extentLba)
        putBothEndianInt(rec, 10, dataLength)
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        rec[18] = (cal.get(Calendar.YEAR) - 1900).coerceIn(0, 255).toByte()
        rec[19] = (cal.get(Calendar.MONTH) + 1).toByte()
        rec[20] = cal.get(Calendar.DAY_OF_MONTH).toByte()
        rec[21] = cal.get(Calendar.HOUR_OF_DAY).toByte()
        rec[22] = cal.get(Calendar.MINUTE).toByte()
        rec[23] = cal.get(Calendar.SECOND).toByte()
        rec[25] = if (isDirectory) 0x02 else 0x00
        putBothEndianShort(rec, 28, 1)
        rec[32] = nameBytes.size.toByte()
        nameBytes.copyInto(rec, 33)
        return rec
    }

    private fun buildPathTable(
        rootLba: Int,
        subDirs: List<DirNode>,
        isJoliet: Boolean,
        littleEndian: Boolean
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        fun writeEntry(nameBytes: ByteArray, lba: Int, parentIdx: Int) {
            val pad = if (nameBytes.size % 2 == 1) 1 else 0
            val entry = ByteArray(8 + nameBytes.size + pad)
            entry[0] = nameBytes.size.toByte()
            if (littleEndian) {
                putLeInt(entry, 2, lba)
                putLeShort(entry, 6, parentIdx)
            } else {
                putBeInt(entry, 2, lba)
                putBeShort(entry, 6, parentIdx)
            }
            nameBytes.copyInto(entry, 8)
            baos.write(entry)
        }
        writeEntry(byteArrayOf(0x00), rootLba, 1)
        for (sd in subDirs) {
            val lba = if (isJoliet) sd.jolietDirLba else sd.isoDirLba
            val nb = if (isJoliet) sd.name.toByteArray(StandardCharsets.UTF_16BE) else sd.isoName.toByteArray(StandardCharsets.US_ASCII)
            writeEntry(nb, lba, 1)
        }
        return baos.toByteArray()
    }

    private fun buildVolumeDescriptor(
        isJoliet: Boolean,
        volumeLabel: String,
        totalSectors: Int,
        pathTableSize: Int,
        lPathLba: Int,
        mPathLba: Int,
        rootLba: Int,
        rootSize: Int
    ): ByteArray {
        val vd = ByteArray(SECTOR_SIZE)
        vd[0] = if (isJoliet) 2 else 1
        "CD001".toByteArray(StandardCharsets.US_ASCII).copyInto(vd, 1)
        vd[6] = 1
        if (isJoliet) {
            writeUcs2BePadded(vd, 8, 32, "SNAPVM STUDIO")
            writeUcs2BePadded(vd, 40, 32, volumeLabel)
            // Joliet UCS-2 Level 3 escape sequence: %/E
            vd[88] = 0x25; vd[89] = 0x2F; vd[90] = 0x45
        } else {
            writeAsciiPadded(vd, 8, 32, "SNAPVM STUDIO")
            writeAsciiPadded(vd, 40, 32, volumeLabel)
        }
        putBothEndianInt(vd, 80, totalSectors)
        putBothEndianShort(vd, 120, 1)
        putBothEndianShort(vd, 124, 1)
        putBothEndianShort(vd, 128, SECTOR_SIZE)
        putBothEndianInt(vd, 132, pathTableSize)
        putLeInt(vd, 140, lPathLba)
        putBeInt(vd, 148, mPathLba)

        val rootRec = buildDirRecord(byteArrayOf(0x00), rootLba, rootSize, isDirectory = true)
        rootRec.copyInto(vd, 156, 0, minOf(rootRec.size, 34))

        if (isJoliet) {
            writeUcs2BePadded(vd, 318, 128, SnapDriversHardwareSpec.AUTHOR)
            writeUcs2BePadded(vd, 574, 128, "SNAPDRIVERS STUDIO V2.0")
        } else {
            writeAsciiPadded(vd, 318, 128, SnapDriversHardwareSpec.AUTHOR.uppercase(Locale.US))
            writeAsciiPadded(vd, 574, 128, "SNAPDRIVERS STUDIO V2.0")
        }
        vd[881] = 1 // File Structure Version
        return vd
    }

    private fun makeIso83(raw: String, used: MutableSet<String>): String {
        val dot = raw.lastIndexOf('.')
        val base = (if (dot > 0) raw.substring(0, dot) else raw).uppercase(Locale.US).replace(Regex("[^A-Z0-9_]"), "_").ifBlank { "FILE" }
        val ext = (if (dot > 0) raw.substring(dot + 1) else "").uppercase(Locale.US).replace(Regex("[^A-Z0-9]"), "").take(3)
        var cand = if (ext.isNotEmpty()) "${base.take(8)}.$ext" else base.take(8)
        var n = 1
        while (!used.add(cand)) {
            val suf = "_$n"
            val b = base.take((8 - suf.length).coerceAtLeast(1)) + suf
            cand = if (ext.isNotEmpty()) "$b.$ext" else b
            n++
        }
        return cand
    }

    private fun sectorsFor(bytes: Int): Int = ((bytes + SECTOR_SIZE - 1) / SECTOR_SIZE).coerceAtLeast(1)

    private fun padSingleSector(data: ByteArray): ByteArray =
        ByteArray(SECTOR_SIZE).also { data.copyInto(it, 0, 0, minOf(data.size, SECTOR_SIZE)) }

    private fun padToSectorMultiple(data: ByteArray): ByteArray {
        val total = sectorsFor(data.size) * SECTOR_SIZE
        return ByteArray(total).also { data.copyInto(it, 0, 0, data.size) }
    }

    private fun writeAsciiPadded(dst: ByteArray, offset: Int, len: Int, text: String) {
        for (i in 0 until len) dst[offset + i] = ' '.code.toByte()
        val b = text.toByteArray(StandardCharsets.US_ASCII)
        b.copyInto(dst, offset, 0, minOf(b.size, len))
    }

    private fun writeUcs2BePadded(dst: ByteArray, offset: Int, len: Int, text: String) {
        val b = text.toByteArray(StandardCharsets.UTF_16BE)
        val n = minOf(b.size, len - (len % 2))
        b.copyInto(dst, offset, 0, n)
        var i = offset + n
        while (i + 1 < offset + len) {
            dst[i] = 0x00; dst[i + 1] = 0x20; i += 2
        }
    }

    private fun putLeShort(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v and 0xFF).toByte(); buf[off + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    private fun putBeShort(buf: ByteArray, off: Int, v: Int) {
        buf[off] = ((v ushr 8) and 0xFF).toByte(); buf[off + 1] = (v and 0xFF).toByte()
    }

    private fun putBothEndianShort(buf: ByteArray, off: Int, v: Int) {
        putLeShort(buf, off, v); putBeShort(buf, off + 2, v)
    }

    private fun putLeInt(buf: ByteArray, off: Int, v: Int) {
        ByteBuffer.wrap(buf, off, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(v)
    }

    private fun putBeInt(buf: ByteArray, off: Int, v: Int) {
        ByteBuffer.wrap(buf, off, 4).order(ByteOrder.BIG_ENDIAN).putInt(v)
    }

    private fun putBothEndianInt(buf: ByteArray, off: Int, v: Int) {
        putLeInt(buf, off, v); putBeInt(buf, off + 4, v)
    }
}
