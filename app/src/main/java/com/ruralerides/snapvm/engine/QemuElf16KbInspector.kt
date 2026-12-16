package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Inspects ELF64 binaries for Android 15/16/17 16 KB (0x4000) page-size compliance.
 *
 * Verifies that all `PT_LOAD` segments satisfy:
 *   1. `p_align >= 0x4000` (16,384 bytes)
 *   2. `p_offset % 0x4000 == p_vaddr % 0x4000` (equal page congruence)
 *
 * Binaries compiled with default 4 KB page sizes (`-Wl,-z,max-page-size=4096`) will crash with
 * `SIGBUS` (`exit=135`) or `SIGSEGV` (`exit=139`) immediately when loaded by the Android Bionic
 * dynamic linker on 16 KB page-size kernels.
 */
object QemuElf16KbInspector {

    const val PAGE_SIZE_16KB: Long = 16384L
    const val PAGE_SIZE_4KB: Long = 4096L

    data class ElfAlignmentCheck(
        val is64BitElf: Boolean,
        val is16KbAligned: Boolean,
        val minLoadAlignment: Long,
        val maxLoadAlignment: Long,
        val segmentCount: Int,
        val diagnosticSummary: String
    )

    /**
     * Inspects the program headers of an ELF binary to verify 16 KB segment alignment.
     */
    fun inspectElfLoadAlignment(file: File): ElfAlignmentCheck {
        if (!file.exists() || !file.isFile || file.length() < 64L) {
            return ElfAlignmentCheck(
                is64BitElf = false,
                is16KbAligned = false,
                minLoadAlignment = 0L,
                maxLoadAlignment = 0L,
                segmentCount = 0,
                diagnosticSummary = "File missing or smaller than 64-byte ELF header"
            )
        }

        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val hdr = ByteArray(64)
                raf.readFully(hdr)

                // Verify ELF magic: 0x7F 'E' 'L' 'F'
                if (hdr[0] != 0x7F.toByte() || hdr[1] != 'E'.code.toByte() ||
                    hdr[2] != 'L'.code.toByte() || hdr[3] != 'F'.code.toByte()
                ) {
                    return@runCatching ElfAlignmentCheck(
                        is64BitElf = false,
                        is16KbAligned = false,
                        minLoadAlignment = 0L,
                        maxLoadAlignment = 0L,
                        segmentCount = 0,
                        diagnosticSummary = "Not an ELF binary (missing 0x7F ELF magic)"
                    )
                }

                val is64Bit = hdr[4] == 2.toByte()
                if (!is64Bit) {
                    return@runCatching ElfAlignmentCheck(
                        is64BitElf = false,
                        is16KbAligned = false,
                        minLoadAlignment = PAGE_SIZE_4KB,
                        maxLoadAlignment = PAGE_SIZE_4KB,
                        segmentCount = 0,
                        diagnosticSummary = "32-bit ELF binary (ELFCLASS32; requires 64-bit arm64-v8a host execution)"
                    )
                }

                val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
                val ePhoff = bb.getLong(32)
                val ePhentsize = bb.getShort(54).toInt() and 0xFFFF
                val ePhnum = bb.getShort(56).toInt() and 0xFFFF

                if (ePhoff <= 0L || ePhentsize < 56 || ePhnum !in 1..256) {
                    return@runCatching ElfAlignmentCheck(
                        is64BitElf = true,
                        is16KbAligned = false,
                        minLoadAlignment = 0L,
                        maxLoadAlignment = 0L,
                        segmentCount = 0,
                        diagnosticSummary = "Corrupted or missing ELF program header table (e_phnum=$ePhnum, e_phoff=$ePhoff)"
                    )
                }

                var minAlign = Long.MAX_VALUE
                var maxAlign = 0L
                var loadSegmentCount = 0
                var allSegmentsCompliant = true
                val phBuf = ByteArray(ePhentsize)

                for (i in 0 until ePhnum) {
                    val pos = ePhoff + i.toLong() * ePhentsize.toLong()
                    if (pos + ePhentsize > raf.length()) break
                    raf.seek(pos)
                    raf.readFully(phBuf)

                    val pbb = ByteBuffer.wrap(phBuf).order(ByteOrder.LITTLE_ENDIAN)
                    val pType = pbb.getInt(0)
                    if (pType == 1) { // PT_LOAD
                        loadSegmentCount++
                        val pOffset = pbb.getLong(8)
                        val pVaddr = pbb.getLong(16)
                        val pAlign = pbb.getLong(48)

                        minAlign = minOf(minAlign, pAlign)
                        maxAlign = maxOf(maxAlign, pAlign)

                        val isCongruent = (pOffset % PAGE_SIZE_16KB) == (pVaddr % PAGE_SIZE_16KB)
                        if (pAlign < PAGE_SIZE_16KB || !isCongruent) {
                            allSegmentsCompliant = false
                        }
                    }
                }

                if (loadSegmentCount == 0) {
                    return@runCatching ElfAlignmentCheck(
                        is64BitElf = true,
                        is16KbAligned = false,
                        minLoadAlignment = 0L,
                        maxLoadAlignment = 0L,
                        segmentCount = 0,
                        diagnosticSummary = "No PT_LOAD segments found in ELF binary"
                    )
                }

                val summary = if (allSegmentsCompliant) {
                    "Compliant 16KB ($loadSegmentCount LOAD segments, min_align=0x${minAlign.toString(16)}, max_align=0x${maxAlign.toString(16)})"
                } else {
                    "Non-compliant 16KB ($loadSegmentCount LOAD segments, min_align=0x${minAlign.toString(16)}, max_align=0x${maxAlign.toString(16)} < 0x4000)"
                }

                ElfAlignmentCheck(
                    is64BitElf = true,
                    is16KbAligned = allSegmentsCompliant,
                    minLoadAlignment = if (minAlign == Long.MAX_VALUE) 0L else minAlign,
                    maxLoadAlignment = maxAlign,
                    segmentCount = loadSegmentCount,
                    diagnosticSummary = summary
                )
            }
        }.getOrElse { err ->
            ElfAlignmentCheck(
                is64BitElf = false,
                is16KbAligned = false,
                minLoadAlignment = 0L,
                maxLoadAlignment = 0L,
                segmentCount = 0,
                diagnosticSummary = "ELF program header inspection failed: ${err.message}"
            )
        }
    }

    /**
     * Resolves external fallback QEMU binaries (such as from Termux) that may be 16 KB aligned
     * when the bundled binary encounters unaligned page-size faults on Android 15/16/17.
     */
    fun findExternalFallbackQemuBinary(context: Context?, architecture: String): File? {
        val candidates = when (architecture) {
            QemuCommandBuilder.ARCH_X86_64 -> listOfNotNull(
                File("/data/data/com.termux/files/usr/bin/qemu-system-x86_64"),
                context?.let { File(it.filesDir, "qemu-system-x86_64") }
            )
            QemuCommandBuilder.ARCH_I386 -> listOfNotNull(
                File("/data/data/com.termux/files/usr/bin/qemu-system-i386"),
                context?.let { File(it.filesDir, "qemu-system-i386") }
            )
            QemuCommandBuilder.ARCH_AARCH64 -> listOfNotNull(
                File("/data/data/com.termux/files/usr/bin/qemu-system-aarch64"),
                context?.let { File(it.filesDir, "qemu-system-aarch64") }
            )
            else -> emptyList()
        }
        return candidates.firstOrNull { it.exists() && it.canExecute() }
    }
}
