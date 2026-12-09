package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

data class DiskImageInfo(
    val displayName: String,
    val uriOrPath: String,
    val detectedFormat: String, // "QCOW2", "ISO", "VMDK", "VHDX", "IMG", "RAW"
    val physicalSizeBytes: Long,
    val virtualSizeBytes: Long,
    val headerMagicHex: String,
    val summary: String
)

/**
 * Inspects real binary headers of user-selected or user-created disk images
 * (.qcow2, .iso, .img, .vmdk, .vhdx, .raw) via ContentResolver or local File.
 */
class DiskImageParser(private val context: Context) {

    fun inspectUri(uri: Uri, displayName: String, reportedSize: Long): DiskImageInfo {
        val headerBytes = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(65536)
                var totalRead = 0
                while (totalRead < buf.size) {
                    val read = stream.read(buf, totalRead, buf.size - totalRead)
                    if (read <= 0) break
                    totalRead += read
                }
                buf.copyOf(totalRead)
            } ?: ByteArray(0)
        } catch (_: Exception) {
            ByteArray(0)
        }

        val physSize = if (reportedSize > 0L) reportedSize else headerBytes.size.toLong()
        return parseHeaderBytes(displayName, uri.toString(), physSize, headerBytes)
    }

    fun inspectFile(file: File): DiskImageInfo {
        if (!file.exists() || !file.canRead()) {
            return DiskImageInfo(
                displayName = file.name,
                uriOrPath = file.absolutePath,
                detectedFormat = inferFormatFromExtension(file.name),
                physicalSizeBytes = 0L,
                virtualSizeBytes = 0L,
                headerMagicHex = "UNREADABLE",
                summary = "File not readable on storage"
            )
        }
        val physSize = file.length()
        val toRead = physSize.coerceAtMost(65536L).toInt()
        val buf = ByteArray(toRead)
        RandomAccessFile(file, "r").use { it.readFully(buf) }
        return parseHeaderBytes(file.name, file.absolutePath, physSize, buf)
    }

    private fun parseHeaderBytes(
        displayName: String,
        uriOrPath: String,
        physicalSize: Long,
        headerBytes: ByteArray
    ): DiskImageInfo {
        if (headerBytes.size < 16) {
            val fmt = inferFormatFromExtension(displayName)
            return DiskImageInfo(
                displayName = displayName,
                uriOrPath = uriOrPath,
                detectedFormat = fmt,
                physicalSizeBytes = physicalSize,
                virtualSizeBytes = physicalSize,
                headerMagicHex = headerBytes.joinToString(" ") { String.format("%02X", it) },
                summary = "$fmt (${formatSize(physicalSize)})"
            )
        }

        val magicHex = headerBytes.take(8).joinToString(" ") { String.format("%02X", it) }
        val bbBig = ByteBuffer.wrap(headerBytes).order(ByteOrder.BIG_ENDIAN)
        val bbLittle = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)

        // 1. QCOW2 Magic: 0x514649FB ('Q', 'F', 'I', 0xFB)
        if (bbBig.getInt(0) == 0x514649FB) {
            val version = bbBig.getInt(4)
            val virtualSize = bbBig.getLong(24).coerceAtLeast(physicalSize)
            return DiskImageInfo(
                displayName = displayName,
                uriOrPath = uriOrPath,
                detectedFormat = "QCOW2",
                physicalSizeBytes = physicalSize,
                virtualSizeBytes = virtualSize,
                headerMagicHex = magicHex,
                summary = "QCOW2 v$version • Physical: ${formatSize(physicalSize)} • Virtual: ${formatSize(virtualSize)}"
            )
        }

        // 2. ISO-9660 Primary Volume Descriptor at sector 16 (0x8000)
        if (headerBytes.size >= 0x8058) {
            val cdMagic = String(headerBytes, 0x8001, 5, StandardCharsets.US_ASCII)
            if (cdMagic == "CD001") {
                val volId = String(headerBytes, 0x8028, 32, StandardCharsets.US_ASCII).trim()
                return DiskImageInfo(
                    displayName = displayName,
                    uriOrPath = uriOrPath,
                    detectedFormat = "ISO",
                    physicalSizeBytes = physicalSize,
                    virtualSizeBytes = physicalSize,
                    headerMagicHex = "CD001",
                    summary = "ISO-9660 (${volId.ifBlank { "CDROM" }}) • ${formatSize(physicalSize)}"
                )
            }
        }

        // 3. VMDK Sparse ('KDMV' = 0x564D444B little-endian) or Descriptor
        val asciiHeader = String(headerBytes, 0, headerBytes.size.coerceAtMost(32), StandardCharsets.US_ASCII)
        if (bbLittle.getInt(0) == 0x564D444B || asciiHeader.startsWith("# Disk DescriptorFile")) {
            val capacitySectors = if (bbLittle.getInt(0) == 0x564D444B && headerBytes.size >= 20) {
                bbLittle.getLong(12)
            } else {
                physicalSize / 512L
            }
            val virtSize = (capacitySectors * 512L).coerceAtLeast(physicalSize)
            return DiskImageInfo(
                displayName = displayName,
                uriOrPath = uriOrPath,
                detectedFormat = "VMDK",
                physicalSizeBytes = physicalSize,
                virtualSizeBytes = virtSize,
                headerMagicHex = magicHex,
                summary = "VMware VMDK • Virtual: ${formatSize(virtSize)}"
            )
        }

        // 4. VHDX ('vhdxfile')
        val ascii8 = String(headerBytes, 0, 8, StandardCharsets.US_ASCII)
        if (ascii8 == "vhdxfile") {
            return DiskImageInfo(
                displayName = displayName,
                uriOrPath = uriOrPath,
                detectedFormat = "VHDX",
                physicalSizeBytes = physicalSize,
                virtualSizeBytes = physicalSize,
                headerMagicHex = magicHex,
                summary = "Hyper-V VHDX • ${formatSize(physicalSize)}"
            )
        }

        // 4b. Microsoft Virtual PC / Hyper-V VHD v1 ('conectix' header cookie)
        if (ascii8 == "conectix") {
            val virtSize = if (headerBytes.size >= 48) {
                bbBig.getLong(40).coerceAtLeast(physicalSize)
            } else {
                physicalSize
            }
            return DiskImageInfo(
                displayName = displayName,
                uriOrPath = uriOrPath,
                detectedFormat = "VHD",
                physicalSizeBytes = physicalSize,
                virtualSizeBytes = virtSize,
                headerMagicHex = magicHex,
                summary = "Microsoft VHD (vpc) • Virtual: ${formatSize(virtSize)}"
            )
        }

        // 4c. Oracle VirtualBox VDI (signature 0xBEDA107F at offset 64 or "<<< Oracle VM VirtualBox Disk Image >>>")
        if (headerBytes.size >= 384 &&
            (bbLittle.getInt(64) == 0xBEDA107F.toInt() || asciiHeader.startsWith("<<< "))
        ) {
            val virtSize = bbLittle.getLong(368).coerceAtLeast(physicalSize)
            return DiskImageInfo(
                displayName = displayName,
                uriOrPath = uriOrPath,
                detectedFormat = "VDI",
                physicalSizeBytes = physicalSize,
                virtualSizeBytes = virtSize,
                headerMagicHex = "7F 10 DA BE",
                summary = "VirtualBox VDI • Virtual: ${formatSize(virtSize)}"
            )
        }

        // 5. MBR (0x55AA) / GPT ('EFI PART') Raw Image
        val hasMbr = headerBytes.size >= 512 &&
            (headerBytes[510].toInt() and 0xFF) == 0x55 &&
            (headerBytes[511].toInt() and 0xFF) == 0xAA
        val hasGpt = headerBytes.size >= 520 &&
            String(headerBytes, 512, 8, StandardCharsets.US_ASCII) == "EFI PART"
        if (hasMbr || hasGpt) {
            val table = if (hasGpt) "GPT/UEFI" else "MBR"
            return DiskImageInfo(
                displayName = displayName,
                uriOrPath = uriOrPath,
                detectedFormat = "IMG",
                physicalSizeBytes = physicalSize,
                virtualSizeBytes = physicalSize,
                headerMagicHex = magicHex,
                summary = "Raw Disk Image ($table) • ${formatSize(physicalSize)}"
            )
        }

        val fallbackFmt = inferFormatFromExtension(displayName)
        return DiskImageInfo(
            displayName = displayName,
            uriOrPath = uriOrPath,
            detectedFormat = fallbackFmt,
            physicalSizeBytes = physicalSize,
            virtualSizeBytes = physicalSize,
            headerMagicHex = magicHex,
            summary = "$fallbackFmt • ${formatSize(physicalSize)}"
        )
    }

    companion object {
        fun inferFormatFromExtension(name: String): String {
            val lower = name.lowercase()
            return when {
                lower.endsWith(".qcow2") || lower.endsWith(".qcow") -> "QCOW2"
                lower.endsWith(".iso") -> "ISO"
                lower.endsWith(".vmdk") -> "VMDK"
                lower.endsWith(".vhdx") -> "VHDX"
                lower.endsWith(".vhd") || lower.endsWith(".vpc") -> "VHD"
                lower.endsWith(".vdi") -> "VDI"
                lower.endsWith(".img") -> "IMG"
                else -> "RAW"
            }
        }

        fun formatSize(bytes: Long): String {
            if (bytes <= 0L) return "0 B"
            val kb = bytes / 1024.0
            val mb = kb / 1024.0
            val gb = mb / 1024.0
            return when {
                gb >= 1.0 -> String.format("%.2f GB", gb)
                mb >= 1.0 -> String.format("%.1f MB", mb)
                else -> String.format("%.0f KB", kb)
            }
        }
    }
}
