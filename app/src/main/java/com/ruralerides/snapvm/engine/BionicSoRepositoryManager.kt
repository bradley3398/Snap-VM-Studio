package com.ruralerides.snapvm.engine

import android.content.Context
import android.net.Uri
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Locale
import java.util.zip.ZipInputStream

enum class ElfClassification(
    val badge: String,
    val description: String
) {
    ARM64_BIONIC_COMPATIBLE(
        badge = "ARM64 Bionic",
        description = "AArch64 ELF compatible with Android Bionic / Wine host"
    ),
    BOX64_X86_64_COMPATIBLE(
        badge = "Box64 x86_64",
        description = "x86-64 ELF routed to Box64 dynamic recompiler"
    ),
    BOX64_X86_32_COMPATIBLE(
        badge = "Box64 x86 (32-bit)",
        description = "32-bit x86 ELF routed to Box64 / WoW64"
    ),
    ARM64_GLIBC_INCOMPATIBLE(
        badge = "ARM64 glibc (Quarantined)",
        description = "AArch64 ELF linked against GNU glibc (ld-linux-aarch64 / GLIBC_*) — incompatible with Android Bionic"
    ),
    UNKNOWN_OR_INVALID(
        badge = "Invalid / Non-ELF",
        description = "Not a valid ELF shared library or executable"
    )
}

data class ElfInspectionResult(
    val fileName: String,
    val isValidElf: Boolean,
    val bits: Int,
    val eMachine: Int,
    val eType: Int,
    val ptInterp: String?,
    val neededLibs: List<String>,
    val hasGlibcSymbols: Boolean,
    val classification: ElfClassification,
    val diagnosticNote: String
)

/**
 * Inspects ELF headers (`e_ident`, `e_machine`, `PT_INTERP`, `PT_DYNAMIC` + `.dynstr` `DT_NEEDED`)
 * to classify `.so` libraries and binaries for Android Bionic vs Box64 x86 vs incompatible GNU glibc.
 */
object ElfSoInspector {

    private const val EM_386 = 3
    private const val EM_X86_64 = 62
    private const val EM_AARCH64 = 183

    private const val PT_LOAD = 1
    private const val PT_DYNAMIC = 2
    private const val PT_INTERP = 3

    private const val DT_NULL = 0L
    private const val DT_NEEDED = 1L
    private const val DT_STRTAB = 5L
    private const val DT_SYMTAB = 6L
    private const val DT_STRSZ = 10L
    private const val DT_SYMENT = 11L

    val REQUIRED_SYSV_SHM_SYMBOLS: Set<String> = setOf("shmget", "shmat", "shmdt", "shmctl")

    data class SysvShmValidationResult(
        val file: File,
        val isArm64Bionic: Boolean,
        val is16KbAligned: Boolean,
        val exportedSymbols: Set<String>,
        val missingSymbols: Set<String>,
        val isValid: Boolean,
        val note: String
    )

    private data class LoadSegment(
        val vaddr: Long,
        val memsz: Long,
        val offset: Long,
        val filesz: Long
    )

    fun inspect(file: File): ElfInspectionResult {
        if (!file.isFile || file.length() < 52L) {
            return ElfInspectionResult(
                fileName = file.name,
                isValidElf = false,
                bits = 0,
                eMachine = 0,
                eType = 0,
                ptInterp = null,
                neededLibs = emptyList(),
                hasGlibcSymbols = false,
                classification = ElfClassification.UNKNOWN_OR_INVALID,
                diagnosticNote = "File missing or smaller than ELF header"
            )
        }
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val ehdr = ByteArray(64)
                val readHdr = raf.read(ehdr)
                if (readHdr < 52 ||
                    ehdr[0] != 0x7F.toByte() ||
                    ehdr[1] != 'E'.code.toByte() ||
                    ehdr[2] != 'L'.code.toByte() ||
                    ehdr[3] != 'F'.code.toByte()
                ) {
                    return@use ElfInspectionResult(
                        fileName = file.name,
                        isValidElf = false,
                        bits = 0,
                        eMachine = 0,
                        eType = 0,
                        ptInterp = null,
                        neededLibs = emptyList(),
                        hasGlibcSymbols = false,
                        classification = ElfClassification.UNKNOWN_OR_INVALID,
                        diagnosticNote = "Missing 0x7F ELF magic bytes"
                    )
                }

                val eiClass = ehdr[4].toInt() and 0xFF
                val bits = when (eiClass) {
                    1 -> 32
                    2 -> 64
                    else -> 0
                }
                val littleEndian = (ehdr[5].toInt() and 0xFF) != 2
                val bb = ByteBuffer.wrap(ehdr).order(if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
                val eType = bb.getShort(16).toInt() and 0xFFFF
                val eMachine = bb.getShort(18).toInt() and 0xFFFF

                val ePhoff: Long
                val ePhentsize: Int
                val ePhnum: Int
                if (bits == 64 && readHdr >= 64) {
                    ePhoff = bb.getLong(32)
                    ePhentsize = bb.getShort(54).toInt() and 0xFFFF
                    ePhnum = bb.getShort(56).toInt() and 0xFFFF
                } else if (bits == 32) {
                    ePhoff = bb.getInt(28).toLong() and 0xFFFFFFFFL
                    ePhentsize = bb.getShort(42).toInt() and 0xFFFF
                    ePhnum = bb.getShort(44).toInt() and 0xFFFF
                } else {
                    ePhoff = 0L
                    ePhentsize = 0
                    ePhnum = 0
                }

                val fileLen = raf.length()
                val loadSegments = mutableListOf<LoadSegment>()
                var ptInterp: String? = null
                var dynOffset = -1L
                var dynSize = 0L

                if (ePhoff > 0L && ePhentsize >= 32 && ePhnum in 1..256 && ePhoff < fileLen) {
                    val safePhBytes = minOf(ePhentsize * ePhnum, 256 * 64)
                    val phBuf = ByteArray(safePhBytes)
                    raf.seek(ePhoff)
                    val gotPh = raf.read(phBuf)
                    val phBb = ByteBuffer.wrap(phBuf, 0, gotPh.coerceAtLeast(0))
                        .order(if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)

                    val actualCount = minOf(ePhnum, gotPh / ePhentsize)
                    for (i in 0 until actualCount) {
                        val base = i * ePhentsize
                        val pType = phBb.getInt(base)
                        val pOffset: Long
                        val pVaddr: Long
                        val pFilesz: Long
                        val pMemsz: Long
                        if (bits == 64 && ePhentsize >= 56) {
                            pOffset = phBb.getLong(base + 8)
                            pVaddr = phBb.getLong(base + 16)
                            pFilesz = phBb.getLong(base + 32)
                            pMemsz = phBb.getLong(base + 40)
                        } else if (bits == 32 && ePhentsize >= 32) {
                            pOffset = phBb.getInt(base + 4).toLong() and 0xFFFFFFFFL
                            pVaddr = phBb.getInt(base + 8).toLong() and 0xFFFFFFFFL
                            pFilesz = phBb.getInt(base + 16).toLong() and 0xFFFFFFFFL
                            pMemsz = phBb.getInt(base + 20).toLong() and 0xFFFFFFFFL
                        } else {
                            continue
                        }
                        when (pType) {
                            PT_LOAD -> loadSegments += LoadSegment(pVaddr, pMemsz, pOffset, pFilesz)
                            PT_DYNAMIC -> {
                                dynOffset = pOffset
                                dynSize = pFilesz
                            }
                            PT_INTERP -> if (pOffset in 1 until fileLen && pFilesz in 1..512) {
                                val interpBytes = ByteArray(pFilesz.toInt())
                                raf.seek(pOffset)
                                val r = raf.read(interpBytes)
                                if (r > 0) {
                                    ptInterp = String(interpBytes, 0, r, Charsets.UTF_8)
                                        .substringBefore('\u0000')
                                        .trim()
                                }
                            }
                        }
                    }
                }

                val neededOffsets = mutableListOf<Long>()
                var strTabAddr = -1L
                var strTabSize = 0L

                if (dynOffset in 1 until fileLen && dynSize >= 16L) {
                    val safeDynSize = minOf(dynSize, 256L * 1024L).toInt()
                    val dynBytes = ByteArray(safeDynSize)
                    raf.seek(dynOffset)
                    val gotDyn = raf.read(dynBytes)
                    val dynBb = ByteBuffer.wrap(dynBytes, 0, gotDyn.coerceAtLeast(0))
                        .order(if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
                    val entrySize = if (bits == 64) 16 else 8
                    var off = 0
                    while (off + entrySize <= gotDyn) {
                        val tag = if (bits == 64) dynBb.getLong(off) else dynBb.getInt(off).toLong()
                        val value = if (bits == 64) dynBb.getLong(off + 8) else (dynBb.getInt(off + 4).toLong() and 0xFFFFFFFFL)
                        if (tag == DT_NULL) break
                        when (tag) {
                            DT_NEEDED -> neededOffsets += value
                            DT_STRTAB -> strTabAddr = value
                            DT_STRSZ -> strTabSize = value
                        }
                        off += entrySize
                    }
                }

                var dynStrText = ""
                val neededLibs = mutableListOf<String>()
                if (strTabAddr >= 0L) {
                    val strFileOffset = vaddrToFileOffset(strTabAddr, loadSegments, strTabAddr)
                    if (strFileOffset in 0 until fileLen) {
                        val safeLen = minOf(
                            if (strTabSize > 0L) strTabSize else 256L * 1024L,
                            minOf(512L * 1024L, fileLen - strFileOffset)
                        ).toInt()
                        if (safeLen > 0) {
                            val strBytes = ByteArray(safeLen)
                            raf.seek(strFileOffset)
                            val gotStr = raf.read(strBytes)
                            if (gotStr > 0) {
                                dynStrText = String(strBytes, 0, gotStr, Charsets.ISO_8859_1)
                                for (idx in neededOffsets) {
                                    if (idx in 0 until gotStr) {
                                        val s = readCString(strBytes, idx.toInt(), gotStr)
                                        if (s.isNotBlank()) neededLibs += s
                                    }
                                }
                            }
                        }
                    }
                }

                val hasGlibcMarker =
                    ptInterp?.contains("ld-linux-aarch64", ignoreCase = true) == true ||
                        neededLibs.any {
                            it == "libc.so.6" ||
                                it == "libpthread.so.0" ||
                                it == "libdl.so.2" ||
                                it == "ld-linux-aarch64.so.1"
                        } ||
                        (dynStrText.contains("GLIBC_") && !neededLibs.contains("libc.so"))

                val classification = when {
                    eMachine == EM_X86_64 && bits == 64 -> ElfClassification.BOX64_X86_64_COMPATIBLE
                    eMachine == EM_386 && bits == 32 -> ElfClassification.BOX64_X86_32_COMPATIBLE
                    eMachine == EM_AARCH64 && bits == 64 && hasGlibcMarker -> ElfClassification.ARM64_GLIBC_INCOMPATIBLE
                    eMachine == EM_AARCH64 && bits == 64 -> ElfClassification.ARM64_BIONIC_COMPATIBLE
                    else -> ElfClassification.UNKNOWN_OR_INVALID
                }

                val note = when (classification) {
                    ElfClassification.ARM64_BIONIC_COMPATIBLE ->
                        "ARM64 Bionic ELF (${neededLibs.size} DT_NEEDED)"
                    ElfClassification.BOX64_X86_64_COMPATIBLE ->
                        "x86_64 ELF routed for Box64 (${neededLibs.size} DT_NEEDED)"
                    ElfClassification.BOX64_X86_32_COMPATIBLE ->
                        "x86 32-bit ELF routed for Box64 (${neededLibs.size} DT_NEEDED)"
                    ElfClassification.ARM64_GLIBC_INCOMPATIBLE ->
                        "Incompatible ARM64 GNU glibc binary (${ptInterp ?: neededLibs.firstOrNull { it.contains(".so.6") || it.contains("ld-linux") } ?: "GLIBC_*"})"
                    ElfClassification.UNKNOWN_OR_INVALID ->
                        "Unsupported ELF architecture (e_machine=$eMachine, ${bits}-bit)"
                }

                ElfInspectionResult(
                    fileName = file.name,
                    isValidElf = true,
                    bits = bits,
                    eMachine = eMachine,
                    eType = eType,
                    ptInterp = ptInterp,
                    neededLibs = neededLibs.distinct(),
                    hasGlibcSymbols = hasGlibcMarker,
                    classification = classification,
                    diagnosticNote = note
                )
            }
        }.getOrElse { t ->
            ElfInspectionResult(
                fileName = file.name,
                isValidElf = false,
                bits = 0,
                eMachine = 0,
                eType = 0,
                ptInterp = null,
                neededLibs = emptyList(),
                hasGlibcSymbols = false,
                classification = ElfClassification.UNKNOWN_OR_INVALID,
                diagnosticNote = "ELF inspection error: ${t.message}"
            )
        }
    }

    private fun vaddrToFileOffset(addr: Long, loads: List<LoadSegment>, fallback: Long): Long {
        for (seg in loads) {
            if (addr >= seg.vaddr && addr < seg.vaddr + seg.filesz) {
                return seg.offset + (addr - seg.vaddr)
            }
        }
        return fallback
    }

    private fun readCString(buf: ByteArray, start: Int, limit: Int): String {
        var end = start
        while (end < limit && buf[end] != 0.toByte()) {
            end++
        }
        return String(buf, start, end - start, Charsets.UTF_8)
    }

    /**
     * Checks whether an ELF shared library exports all [requiredSymbols] by parsing ELF64
     * `DT_SYMTAB` + `DT_STRTAB` (matching defined symbols with `st_shndx != 0`) and falling
     * back to exact NUL-delimited `.dynstr` symbol matches when `DT_SYMTAB` bounds are omitted.
     */
    fun findExportedSymbols(file: File, requiredSymbols: Set<String>): Set<String> {
        if (!file.isFile || file.length() < 64L || requiredSymbols.isEmpty()) return emptySet()
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val ehdr = ByteArray(64)
                if (raf.read(ehdr) < 64) return@use emptySet()
                if (ehdr[0] != 0x7F.toByte() || ehdr[1] != 'E'.code.toByte() ||
                    ehdr[2] != 'L'.code.toByte() || ehdr[3] != 'F'.code.toByte()
                ) return@use emptySet()
                val bits = if (ehdr[4].toInt() == 2) 64 else if (ehdr[4].toInt() == 1) 32 else return@use emptySet()
                val littleEndian = ehdr[5].toInt() != 2
                val bb = ByteBuffer.wrap(ehdr).order(if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
                val ePhoff = if (bits == 64) bb.getLong(32) else (bb.getInt(28).toLong() and 0xFFFFFFFFL)
                val ePhentsize = if (bits == 64) (bb.getShort(54).toInt() and 0xFFFF) else (bb.getShort(42).toInt() and 0xFFFF)
                val ePhnum = if (bits == 64) (bb.getShort(56).toInt() and 0xFFFF) else (bb.getShort(44).toInt() and 0xFFFF)
                val fileLen = raf.length()
                if (ePhoff <= 0L || ePhentsize < 32 || ePhnum !in 1..256 || ePhoff >= fileLen) return@use emptySet()

                val phBytes = ByteArray(minOf(ePhentsize * ePhnum, 256 * 64))
                raf.seek(ePhoff)
                val gotPh = raf.read(phBytes)
                val phBb = ByteBuffer.wrap(phBytes, 0, gotPh.coerceAtLeast(0))
                    .order(if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
                val loads = mutableListOf<LoadSegment>()
                var dynOff = -1L
                var dynSize = 0L
                val count = minOf(ePhnum, gotPh / ePhentsize)
                for (i in 0 until count) {
                    val base = i * ePhentsize
                    val pType = phBb.getInt(base)
                    val pOffset = if (bits == 64) phBb.getLong(base + 8) else (phBb.getInt(base + 4).toLong() and 0xFFFFFFFFL)
                    val pVaddr = if (bits == 64) phBb.getLong(base + 16) else (phBb.getInt(base + 8).toLong() and 0xFFFFFFFFL)
                    val pFilesz = if (bits == 64) phBb.getLong(base + 32) else (phBb.getInt(base + 16).toLong() and 0xFFFFFFFFL)
                    val pMemsz = if (bits == 64) phBb.getLong(base + 40) else (phBb.getInt(base + 20).toLong() and 0xFFFFFFFFL)
                    if (pType == PT_LOAD) loads += LoadSegment(pVaddr, pMemsz, pOffset, pFilesz)
                    if (pType == PT_DYNAMIC) {
                        dynOff = pOffset
                        dynSize = pFilesz
                    }
                }
                if (dynOff !in 1 until fileLen || dynSize < 16L) return@use emptySet()

                val dynBytes = ByteArray(minOf(dynSize, 256L * 1024L).toInt())
                raf.seek(dynOff)
                val gotDyn = raf.read(dynBytes)
                val dynBb = ByteBuffer.wrap(dynBytes, 0, gotDyn.coerceAtLeast(0))
                    .order(if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
                val entrySize = if (bits == 64) 16 else 8
                var strTabAddr = -1L
                var strTabSize = 0L
                var symTabAddr = -1L
                var symEntSize = if (bits == 64) 24L else 16L
                var off = 0
                while (off + entrySize <= gotDyn) {
                    val tag = if (bits == 64) dynBb.getLong(off) else dynBb.getInt(off).toLong()
                    val value = if (bits == 64) dynBb.getLong(off + 8) else (dynBb.getInt(off + 4).toLong() and 0xFFFFFFFFL)
                    if (tag == DT_NULL) break
                    when (tag) {
                        DT_STRTAB -> strTabAddr = value
                        DT_STRSZ -> strTabSize = value
                        DT_SYMTAB -> symTabAddr = value
                        DT_SYMENT -> if (value >= 16L) symEntSize = value
                    }
                    off += entrySize
                }
                if (strTabAddr < 0L) return@use emptySet()
                val strFileOff = vaddrToFileOffset(strTabAddr, loads, strTabAddr)
                if (strFileOff !in 0 until fileLen) return@use emptySet()
                val safeStrLen = minOf(
                    if (strTabSize > 0L) strTabSize else 256L * 1024L,
                    minOf(512L * 1024L, fileLen - strFileOff)
                ).toInt()
                if (safeStrLen <= 0) return@use emptySet()
                val strBytes = ByteArray(safeStrLen)
                raf.seek(strFileOff)
                val gotStr = raf.read(strBytes)
                if (gotStr <= 0) return@use emptySet()

                val found = mutableSetOf<String>()
                // 1. Prefer ELF64/ELF32 DT_SYMTAB defined-symbol inspection when DT_SYMTAB lies before DT_STRTAB
                if (symTabAddr >= 0L) {
                    val symFileOff = vaddrToFileOffset(symTabAddr, loads, symTabAddr)
                    val symSpan = if (strFileOff > symFileOff) {
                        minOf(strFileOff - symFileOff, 256L * 1024L)
                    } else {
                        minOf(fileLen - symFileOff, 64L * 1024L)
                    }
                    if (symFileOff in 0 until fileLen && symSpan >= symEntSize) {
                        val symBytes = ByteArray(symSpan.toInt())
                        raf.seek(symFileOff)
                        val gotSym = raf.read(symBytes)
                        val symBb = ByteBuffer.wrap(symBytes, 0, gotSym.coerceAtLeast(0))
                            .order(if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
                        val step = symEntSize.toInt()
                        var pos = 0
                        while (pos + step <= gotSym) {
                            val stName = symBb.getInt(pos)
                            val stShndx = if (bits == 64) {
                                symBb.getShort(pos + 6).toInt() and 0xFFFF
                            } else {
                                symBb.getShort(pos + 14).toInt() and 0xFFFF
                            }
                            if (stShndx != 0 && stName in 1 until gotStr) {
                                val symName = readCString(strBytes, stName, gotStr)
                                if (symName in requiredSymbols) {
                                    found.add(symName)
                                }
                            }
                            pos += step
                        }
                    }
                }
                // 2. Fallback: exact NUL-delimited entries in .dynstr when DT_SYMTAB wasn't embedded
                if (found.isEmpty()) {
                    var idx = 0
                    while (idx < gotStr) {
                        if (strBytes[idx] == 0.toByte()) {
                            idx++
                            continue
                        }
                        val token = readCString(strBytes, idx, gotStr)
                        if (token in requiredSymbols) {
                            found.add(token)
                        }
                        idx += token.length + 1
                    }
                }
                found
            }
        }.getOrDefault(emptySet())
    }

    /**
     * Verifies that a `libandroid-shmem.so` / `libandroid-sysvshm.so` candidate is an ARM64
     * Bionic ELF, satisfies 16 KB ELF LOAD alignment, and exports `shmget`, `shmat`, `shmdt`,
     * and `shmctl`.
     */
    fun verifySysvShmLibrary(file: File): SysvShmValidationResult {
        val elf = inspect(file)
        val isArm64 = elf.isValidElf && elf.classification == ElfClassification.ARM64_BIONIC_COMPATIBLE
        val alignReport = QemuElf16KbInspector.inspectElfLoadAlignment(file)
        val is16Kb = alignReport.is64BitElf && (alignReport.segmentCount == 0 || alignReport.is16KbAligned)
        val exported = if (isArm64) findExportedSymbols(file, REQUIRED_SYSV_SHM_SYMBOLS) else emptySet()
        val missing = REQUIRED_SYSV_SHM_SYMBOLS - exported
        val valid = isArm64 && is16Kb && missing.isEmpty()
        val note = when {
            !isArm64 -> "Not an ARM64 Bionic ELF (${elf.diagnosticNote})"
            !is16Kb -> "Not 16KB aligned (minAlign=0x${alignReport.minLoadAlignment.toString(16)})"
            missing.isNotEmpty() -> "Missing SysV SHM exports: ${missing.joinToString(",")}"
            else -> "Verified ARM64 16KB SysV SHM library (${exported.size}/4 symbols)"
        }
        return SysvShmValidationResult(
            file = file,
            isArm64Bionic = isArm64,
            is16KbAligned = is16Kb,
            exportedSymbols = exported,
            missingSymbols = missing,
            isValid = valid,
            note = note
        )
    }
}

data class CuratedBionicSoPack(
    val packageName: String,
    val title: String,
    val purpose: String
)

data class TermuxAptPackageEntry(
    val packageName: String,
    val version: String,
    val filename: String,
    val sizeBytes: Long,
    val depends: List<String>,
    val description: String,
    val repoBaseUrl: String,
    val provides: List<String> = emptyList()
) {
    val downloadUrl: String
        get() = repoBaseUrl.trimEnd('/') + "/" + filename.trimStart('/')
}

data class TermuxCatalogFetchResult(
    val entries: List<TermuxAptPackageEntry>,
    val fromCache: Boolean,
    val fromRateLimitFallback: Boolean,
    val noticeMessage: String? = null,
    val cooldownRemainingSec: Int = 0
)

data class SoInstallResult(
    val installedCount: Int,
    val arm64BionicCount: Int,
    val x86_64Count: Int,
    val x86_32Count: Int,
    val quarantinedCount: Int,
    val symlinksHealed: Int,
    val installedFiles: List<String>,
    val quarantinedFiles: List<String>,
    val warnings: List<String>
)

data class MissingSonameFinding(
    val soname: String,
    val requiredBy: List<String>,
    val suggestedTermuxPackage: String?
)

data class SoDependencyScanReport(
    val scannedElfCount: Int,
    val missingFindings: List<MissingSonameFinding>,
    val suggestedPackages: List<String>,
    val arm64CustomCount: Int,
    val x8664CustomCount: Int,
    val x8632CustomCount: Int,
    val quarantinedCount: Int,
    val summaryText: String
)

data class CustomSoFileEntry(
    val fileName: String,
    val absolutePath: String,
    val bucket: String,
    val sizeBytes: Long,
    val isSymlink: Boolean,
    val inspection: ElfInspectionResult?
)

data class CustomGithubReleaseAsset(
    val ownerRepo: String,
    val releaseTag: String,
    val publishedAt: String,
    val assetFileName: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

data class CustomGithubFeedResult(
    val ownerRepo: String,
    val assets: List<CustomGithubReleaseAsset>,
    val fromCache: Boolean,
    val fromRateLimitFallback: Boolean,
    val noticeMessage: String? = null,
    val cooldownRemainingSec: Int = 0
)

/**
 * Manages live Termux ARM64 Bionic `.so` repository downloads, `.deb`/archive `.so` extraction,
 * `ElfSoInspector` ABI classification/quarantine, SONAME dependency scanning & 1-tap repair,
 * custom URL / custom GitHub `owner/repo` feeds, and `healSoSymlinks()`.
 */
object BionicSoRepositoryManager {

    const val TERMUX_MAIN_BASE_URL = "https://packages-cf.termux.dev/apt/termux-main/"
    const val TERMUX_X11_BASE_URL = "https://packages-cf.termux.dev/apt/termux-x11/"
    const val TERMUX_MAIN_PACKAGES_URL =
        "https://packages-cf.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages"
    const val TERMUX_X11_PACKAGES_URL =
        "https://packages-cf.termux.dev/apt/termux-x11/dists/x11/main/binary-aarch64/Packages"

    private const val PREFS_NAME = "snapvm_so_repo_prefs"
    private const val KEY_CUSTOM_GITHUB_REPOS = "custom_github_repos_json"

    val CURATED_BIONIC_PACKS: List<CuratedBionicSoPack> = listOf(
        CuratedBionicSoPack("openssl", "OpenSSL 3 (libssl / libcrypto)", "HTTPS & TLS for Wine, browsers, and Steam"),
        CuratedBionicSoPack("gnutls", "GnuTLS (libgnutls.so.30)", "Wine secur32/schannel HTTPS handshake runtime"),
        CuratedBionicSoPack("freetype", "FreeType 2 (libfreetype.so.6)", "Core font glyph rasterizer for Wine GDI"),
        CuratedBionicSoPack("fontconfig", "Fontconfig (libfontconfig.so.1)", "System & prefix font discovery for Wine"),
        CuratedBionicSoPack("harfbuzz", "HarfBuzz (libharfbuzz.so.0)", "Complex text shaping for DirectWrite & browsers"),
        CuratedBionicSoPack("openal-soft", "OpenAL Soft (libopenal.so.1)", "3D hardware-accelerated PC game audio"),
        CuratedBionicSoPack("sdl2", "SDL2 (libSDL2-2.0.so.0)", "Game controller, windowing & audio layer"),
        CuratedBionicSoPack("sdl2-image", "SDL2_image (libSDL2_image-2.0.so.0)", "PNG/JPEG/WebP image loader for SDL2 apps"),
        CuratedBionicSoPack("sdl2-mixer", "SDL2_mixer (libSDL2_mixer-2.0.so.0)", "Multi-channel audio mixer for SDL2 games"),
        CuratedBionicSoPack("sdl2-ttf", "SDL2_ttf (libSDL2_ttf-2.0.so.0)", "TrueType font rendering for SDL2 engines"),
        CuratedBionicSoPack("sdl3", "SDL3 (libSDL3.so.0)", "Next-gen SDL3 input, audio & GPU abstraction"),
        CuratedBionicSoPack("vulkan-loader-generic", "Vulkan Loader (libvulkan.so.1)", "ICD loader bridging Wine/DXVK to Turnip"),
        CuratedBionicSoPack("mesa", "Mesa 3D (libGL / libEGL / Zink)", "OpenGL & EGL translation layer for WineD3D"),
        CuratedBionicSoPack("mesa-vulkan-icd-freedreno", "Mesa Turnip Adreno ICD", "Open-source Vulkan 1.3 driver for Qualcomm Adreno"),
        CuratedBionicSoPack("libdrm", "libdrm (libdrm.so.2)", "Direct Rendering Manager buffer & sync bridge"),
        CuratedBionicSoPack("libepoxy", "libepoxy (libepoxy.so.0)", "OpenGL/EGL function pointer dispatch library"),
        CuratedBionicSoPack("libwayland", "Wayland Client (libwayland-client.so.0)", "Wayland display client & EGL surface runtime"),
        CuratedBionicSoPack("virglrenderer", "VirGL Renderer (libvirglrenderer.so.1)", "Hardware-accelerated Gallium3D guest GPU bridge"),
        CuratedBionicSoPack("libpng", "libpng16 (libpng16.so.16)", "PNG decoding for Wine UI, themes & games"),
        CuratedBionicSoPack("libjpeg-turbo", "libjpeg-turbo (libjpeg / libturbojpeg)", "Fast JPEG codec for WIC & game textures"),
        CuratedBionicSoPack("libwebp", "libwebp (libwebp.so.7)", "WebP image & animation decoder for browsers"),
        CuratedBionicSoPack("libtiff", "libtiff (libtiff.so.6)", "TIFF image codec for Wine WIC & graphics tools"),
        CuratedBionicSoPack("libjxl", "libjxl (libjxl.so.0)", "JPEG XL next-gen image codec library"),
        CuratedBionicSoPack("libdav1d", "dav1d AV1 (libdav1d.so.7)", "High-speed ARM64 NEON AV1 video decoder"),
        CuratedBionicSoPack("zlib", "zlib (libz.so.1)", "Core compression library for ELF & installers"),
        CuratedBionicSoPack("zstd", "Zstandard (libzstd.so.1)", "Fast Zstd decompression for archives & Vulkan"),
        CuratedBionicSoPack("liblz4", "LZ4 (liblz4.so.1)", "Ultra-fast lossless compression for caches"),
        CuratedBionicSoPack("xz-utils", "liblzma / XZ (liblzma.so.5)", "XZ/LZMA archive & package decompression"),
        CuratedBionicSoPack("libbz2", "bzip2 (libbz2.so.1.0)", "BZip2 compression library for installers"),
        CuratedBionicSoPack("brotli", "Brotli (libbrotlidec.so.1)", "HTTP & font Brotli compression runtime"),
        CuratedBionicSoPack("libarchive", "libarchive (libarchive.so.13)", "Multi-format archive extraction engine"),
        CuratedBionicSoPack("pulseaudio", "PulseAudio (libpulse.so.0)", "Low-latency Wine audio backend"),
        CuratedBionicSoPack("alsa-lib", "ALSA (libasound.so.2)", "Direct ALSA audio backend for Wine"),
        CuratedBionicSoPack("libsndfile", "libsndfile (libsndfile.so.1)", "WAV/FLAC/OGG PCM audio file I/O"),
        CuratedBionicSoPack("libvorbis", "libvorbis (libvorbis.so.0)", "Ogg Vorbis audio decoder for PC games"),
        CuratedBionicSoPack("libopus", "libopus (libopus.so.0)", "Opus voice & media audio codec"),
        CuratedBionicSoPack("libflac", "libFLAC (libFLAC.so.12)", "Lossless FLAC audio codec library"),
        CuratedBionicSoPack("mpg123", "mpg123 (libmpg123.so.0)", "MP3 audio codec for legacy Windows games"),
        CuratedBionicSoPack("gstreamer", "GStreamer 1.0 (libgstreamer-1.0.so.0)", "Core multimedia pipeline for Wine Media Foundation"),
        CuratedBionicSoPack("gst-plugins-base", "GStreamer Base Plugins", "Audio/video converter & playback plugins"),
        CuratedBionicSoPack("gst-plugins-good", "GStreamer Good Plugins", "MP4/Matroska/WAV/FLAC demuxers & codecs"),
        CuratedBionicSoPack("libx11", "libX11 (libX11.so.6)", "X11 client transport for SnapVM X11 display"),
        CuratedBionicSoPack("libxext", "libXext (libXext.so.6)", "X11 MIT-SHM & shape extensions"),
        CuratedBionicSoPack("libxrandr", "libXrandr (libXrandr.so.2)", "Resolution & fullscreen display mode switching"),
        CuratedBionicSoPack("libxrender", "libXrender (libXrender.so.1)", "Alpha blending & subpixel UI rendering"),
        CuratedBionicSoPack("libxfixes", "libXfixes (libXfixes.so.3)", "X11 cursor & selection region fixes"),
        CuratedBionicSoPack("libxi", "libXi (libXi.so.6)", "Raw mouse & multi-pointer input extension"),
        CuratedBionicSoPack("libxcursor", "libXcursor (libXcursor.so.1)", "Animated & hardware Wine mouse cursors"),
        CuratedBionicSoPack("libxcomposite", "libXcomposite (libXcomposite.so.1)", "X11 window compositing for hardware overlays"),
        CuratedBionicSoPack("libxdamage", "libXdamage (libXdamage.so.1)", "Dirty-region tracking for X11/Mesa acceleration"),
        CuratedBionicSoPack("libxinerama", "libXinerama (libXinerama.so.1)", "Multi-monitor geometry extension for Wine"),
        CuratedBionicSoPack("libxss", "libXss (libXss.so.1)", "X11 screensaver inhibit extension for games"),
        CuratedBionicSoPack("libxkbcommon", "libxkbcommon (libxkbcommon.so.0)", "Keyboard layout & dead-key state engine"),
        CuratedBionicSoPack("libxcb", "libxcb (libxcb.so.1)", "X11 C-binding protocol transport library"),
        CuratedBionicSoPack("libxshmfence", "libxshmfence (libxshmfence.so.1)", "DRI3 shared-memory synchronization fences"),
        CuratedBionicSoPack("libxxf86vm", "libXxf86vm (libXxf86vm.so.1)", "Classic fullscreen video mode extension"),
        CuratedBionicSoPack("libxml2", "libxml2 (libxml2.so.2)", "XML/SVG parsing for Wine MSXML & Fontconfig"),
        CuratedBionicSoPack("libcurl", "libcurl (libcurl.so.4)", "HTTP/2 & HTTP/3 transfer library for launchers"),
        CuratedBionicSoPack("libsqlite", "SQLite 3 (libsqlite3.so.0)", "Embedded SQL database engine for apps & browsers"),
        CuratedBionicSoPack("libusb", "libusb 1.0 (libusb-1.0.so.0)", "USB OTG gamepad & device passthrough library"),
        CuratedBionicSoPack("glib", "GLib 2.0 (libglib-2.0.so.0)", "Core event loop & object runtime for GTK/GStreamer"),
        CuratedBionicSoPack("libcairo", "Cairo 2D (libcairo.so.2)", "2D vector drawing engine for GTK & apps"),
        CuratedBionicSoPack("pango", "Pango (libpango-1.0.so.0)", "Internationalized text layout engine"),
        CuratedBionicSoPack("dbus", "D-Bus (libdbus-1.so.3)", "IPC message bus for PulseAudio & desktop bridges"),
        CuratedBionicSoPack("libgcrypt", "libgcrypt (libgcrypt.so.20)", "Cryptographic cipher primitives for GnuTLS/Wine"),
        CuratedBionicSoPack("libuuid", "libuuid (libuuid.so.1)", "DCE-compatible UUID generator for Wine COM/OLE"),
        CuratedBionicSoPack("shaderc", "Google Shaderc (libshaderc_shared.so.1)", "GLSL/HLSL to SPIR-V shader compiler used by VK/DXVK tools"),
        CuratedBionicSoPack("glslang", "Khronos glslang", "Official Khronos SPIR-V shader front-end & optimizer libraries"),
        CuratedBionicSoPack("spirv-tools", "Khronos SPIRV-Tools", "SPIR-V validation, linking & optimization shared libraries"),
        CuratedBionicSoPack("ocl-icd", "OpenCL ICD Loader (libOpenCL.so.1)", "OpenCL compute runtime dispatch library for creative & scientific apps"),
        CuratedBionicSoPack("angle-android", "ANGLE on Android (libGLESv2 / libEGL)", "Khronos OpenGL ES over Vulkan translation layer"),
        CuratedBionicSoPack("ffmpeg", "FFmpeg 9 Shared Libraries (libavcodec / libavformat)", "Hardware/NEON accelerated video & audio decode libraries"),
        CuratedBionicSoPack("gst-plugins-bad", "GStreamer Bad Plugins", "H.265/HEVC, AAC, Opus, WebRTC & modern media codecs"),
        CuratedBionicSoPack("gst-plugins-ugly", "GStreamer Ugly Plugins", "MPEG-2, DVD & x264 media decoder plugins for Wine"),
        CuratedBionicSoPack("libass", "libass (libass.so.9)", "Hardware/alpha-blended ASS/SSA subtitle renderer for media players"),
        CuratedBionicSoPack("libplacebo", "libplacebo (libplacebo.so)", "Vulkan GPU-accelerated video scaling, HDR tone-mapping & shaders"),
        CuratedBionicSoPack("fluidsynth", "FluidSynth (libfluidsynth.so.3)", "SoundFont (.sf2/.sf3) real-time MIDI synthesizer for classic games"),
        CuratedBionicSoPack("portaudio", "PortAudio (libportaudio.so.2)", "Cross-platform low-latency audio I/O for synthesizers & DAWs"),
        CuratedBionicSoPack("jack2", "JACK2 Audio Kit (libjack.so.0)", "Low-latency pro-audio routing server & client library"),
        CuratedBionicSoPack("libmodplug", "libmodplug (libmodplug.so.1)", "MOD/XM/S3M/IT tracker music synthesizer for PC demos & games"),
        CuratedBionicSoPack("libmad", "libmad (libmad.so.0)", "High-precision fixed-point MPEG audio decoder"),
        CuratedBionicSoPack("libtheora", "libtheora (libtheora.so.0)", "Ogg Theora open video codec library"),
        CuratedBionicSoPack("libvpx", "libvpx (libvpx.so.9)", "VP8 & VP9 video codec library for browsers & WebM playback"),
        CuratedBionicSoPack("libx264", "x264 (libx264.so)", "High-speed H.264/AVC encoder & decoder library"),
        CuratedBionicSoPack("libx265", "x265 (libx265.so)", "High Efficiency Video Coding (HEVC / H.265) library"),
        CuratedBionicSoPack("rav1e", "rav1e (librav1e.so.0)", "Rust-based fast AV1 encoder shared library"),
        CuratedBionicSoPack("svt-av1", "SVT-AV1 (libSvtAv1Enc.so)", "Scalable Video Technology AV1 codec library"),
        CuratedBionicSoPack("libxmp", "libxmp (libxmp.so.4)", "Extended Module Player synthesizer for classic tracker formats"),
        CuratedBionicSoPack("libbs2b", "libbs2b (libbs2b.so.0)", "Bauer stereophonic-to-binaural headphone DSP library"),
        CuratedBionicSoPack("wavpack", "WavPack (libwavpack.so.1)", "Lossless/hybrid PCM audio compression shared library"),
        CuratedBionicSoPack("libbluray", "libbluray (libbluray.so.2)", "Blu-ray disc playback & navigation shared library"),
        CuratedBionicSoPack("libdvdread", "libdvdread (libdvdread.so.8)", "DVD-Video structure & sector reading library"),
        CuratedBionicSoPack("libdvdnav", "libdvdnav (libdvdnav.so.4)", "DVD interactive menu navigation shared library"),
        CuratedBionicSoPack("libxft", "libXft (libXft.so.2)", "X11 FreeType anti-aliased client-side font library"),
        CuratedBionicSoPack("libxt", "libXt (libXt.so.6)", "X11 Toolkit Intrinsics library for Motif/Xaw utilities"),
        CuratedBionicSoPack("libxtst", "libXtst (libXtst.so.6)", "X11 RECORD & XTest synthetic input injection library"),
        CuratedBionicSoPack("libxv", "libXv (libXv.so.1)", "X11 XVideo hardware YUV overlay extension library"),
        CuratedBionicSoPack("libdecor", "libdecor (libdecor-0.so.0)", "Wayland client-side window decoration plugin library"),
        CuratedBionicSoPack("libslirp", "libslirp (libslirp.so.0)", "Userspace TCP/IP NAT networking stack for QEMU/slirp"),
        CuratedBionicSoPack("libspice-server", "SPICE Server (libspice-server.so.1)", "Remote display, clipboard & USB redirection server library"),
        CuratedBionicSoPack("elfutils", "elfutils (libelf.so.1 / libdw.so.1)", "ELF & DWARF debug symbol inspection shared libraries"),
        CuratedBionicSoPack("liblzo", "LZO (liblzo2.so.2)", "Real-time lossless compression library for QEMU & VMs"),
        CuratedBionicSoPack("libgraphite", "Graphite2 (libgraphite2.so.3)", "Smart complex-script font rendering engine for HarfBuzz"),
        CuratedBionicSoPack("libusbredir", "usbredir (libusbredirparser.so.1)", "USB over network/SPICE protocol parser library"),
        CuratedBionicSoPack("libavif", "libavif (libavif.so.16)", "AV1 Image File Format (AVIF) encoder/decoder library"),
        CuratedBionicSoPack("libspeex", "Speex (libspeex.so.1)", "Open-source voice & low-bitrate audio codec library"),
        CuratedBionicSoPack("fribidi", "FriBidi (libfribidi.so.0)", "Unicode bidirectional (RTL/LTR) text layout library"),
        CuratedBionicSoPack("libunistring", "GNU libunistring (libunistring.so.5)", "Unicode string & IDN manipulation library for GnuTLS/cURL"),
        CuratedBionicSoPack("libidn2", "GNU libidn2 (libidn2.so.0)", "Internationalized domain name TLS validation library"),
        CuratedBionicSoPack("libsoup3", "libsoup 3 (libsoup-3.0.so.0)", "HTTP/HTTPS client/server runtime for GLib & WebKit"),
        CuratedBionicSoPack("icu", "ICU Unicode (libicuuc / libicui18n)", "Internationalization & locale tables for browsers & Proton"),
        CuratedBionicSoPack("python", "Python 3 Bionic Shared (libpython3)", "Embeddable CPython 3 shared runtime for automation tools"),
        CuratedBionicSoPack("libunwind", "libunwind (libunwind.so.1)", "Low-overhead ARM64 stack unwinding for LLVM, Wine & tracers"),
        CuratedBionicSoPack("xcb-util", "xcb-util (libxcb-util.so.1)", "XCB window & property helper utilities for winex11.drv"),
        CuratedBionicSoPack("xcb-util-wm", "xcb-util-wm (libxcb-ewmh/icccm)", "X11 ICCCM & EWMH window manager hint protocols for Wine"),
        CuratedBionicSoPack("xcb-util-keysyms", "xcb-util-keysyms (libxcb-keysyms.so.1)", "XCB keyboard symbol mapping for raw keycodes"),
        CuratedBionicSoPack("xcb-util-image", "xcb-util-image (libxcb-image.so.0)", "XCB SHM pixmap & cursor blitting helpers"),
        CuratedBionicSoPack("libaom", "AV1 libaom (libaom.so.3)", "Reference AV1 video encoder/decoder for FFmpeg & browsers"),
        CuratedBionicSoPack("libva", "VA-API (libva.so.2)", "Video Acceleration API bridge for Proton winedmo/FFmpeg"),
        CuratedBionicSoPack("libvdpau", "VDPAU (libvdpau.so.1)", "Video Decode & Presentation API Unix compatibility library"),
        CuratedBionicSoPack("krb5", "MIT Kerberos 5 (libkrb5 / libgssapi)", "Enterprise SSPI / NTLM / Kerberos network auth for Wine"),
        CuratedBionicSoPack("openjpeg", "OpenJPEG (libopenjp2.so.7)", "JPEG 2000 image decoding for PDF readers, browsers & CAD"),
        CuratedBionicSoPack("lcms2", "Little CMS 2 (liblcms2.so.2)", "ICC color management engine for Wine WIC & creative suites"),
        CuratedBionicSoPack("giflib", "giflib (libgif.so.7)", "Animated GIF decoding for browsers & Electron apps"),
        CuratedBionicSoPack("libheif", "libheif (libheif.so.1)", "HEIC / AVIF container image decoder library")
    )

    val SONAME_TO_TERMUX_PACKAGE: Map<String, String> = mapOf(
        "libvulkan.so.1" to "vulkan-loader-generic",
        "libvulkan.so" to "vulkan-loader-generic",
        "libgl.so.1" to "mesa",
        "libegl.so.1" to "mesa",
        "libgbm.so.1" to "mesa",
        "libdrm.so.2" to "libdrm",
        "libepoxy.so.0" to "libepoxy",
        "libwayland-client.so.0" to "libwayland",
        "libwayland-cursor.so.0" to "libwayland",
        "libwayland-egl.so.1" to "libwayland",
        "libvirglrenderer.so.1" to "virglrenderer",
        "libgnutls.so.30" to "gnutls",
        "libgnutls.so" to "gnutls",
        "libssl.so.3" to "openssl",
        "libcrypto.so.3" to "openssl",
        "libssl.so.1.1" to "openssl",
        "libcrypto.so.1.1" to "openssl",
        "libgmp.so.10" to "libgmp",
        "libnettle.so.8" to "libnettle",
        "libhogweed.so.6" to "libnettle",
        "libtasn1.so.6" to "libtasn1",
        "libp11-kit.so.0" to "p11-kit",
        "libidn2.so.0" to "libidn2",
        "libunistring.so.5" to "libunistring",
        "libgcrypt.so.20" to "libgcrypt",
        "libgcrypt.so" to "libgcrypt",
        "libgpg-error.so.0" to "libgpg-error",
        "libgpg-error.so" to "libgpg-error",
        "libfreetype.so.6" to "freetype",
        "libfreetype.so" to "freetype",
        "libfontconfig.so.1" to "fontconfig",
        "libfontconfig.so" to "fontconfig",
        "libharfbuzz.so.0" to "harfbuzz",
        "libfribidi.so.0" to "fribidi",
        "libcairo.so.2" to "libcairo",
        "libcairo-gobject.so.2" to "libcairo",
        "libpixman-1.so.0" to "libpixman",
        "libpango-1.0.so.0" to "pango",
        "libpangocairo-1.0.so.0" to "pango",
        "libpangoft2-1.0.so.0" to "pango",
        "libgtk-3.so.0" to "gtk3",
        "libgdk-3.so.0" to "gtk3",
        "libgdk_pixbuf-2.0.so.0" to "gdk-pixbuf",
        "libopenal.so.1" to "openal-soft",
        "libopenal.so" to "openal-soft",
        "libsdl2-2.0.so.0" to "sdl2",
        "libsdl2.so" to "sdl2",
        "libsdl2_image-2.0.so.0" to "sdl2-image",
        "libsdl2_mixer-2.0.so.0" to "sdl2-mixer",
        "libsdl2_ttf-2.0.so.0" to "sdl2-ttf",
        "libsdl3.so.0" to "sdl3",
        "libz.so.1" to "zlib",
        "libz.so" to "zlib",
        "libzstd.so" to "zstd",
        "libzstd.so.1" to "zstd",
        "liblz4.so.1" to "liblz4",
        "liblzma.so" to "xz-utils",
        "liblzma.so.5" to "xz-utils",
        "libbz2.so" to "libbz2",
        "libbz2.so.1.0" to "libbz2",
        "libbrotlidec.so.1" to "brotli",
        "libbrotlicommon.so.1" to "brotli",
        "libbrotlienc.so.1" to "brotli",
        "libarchive.so.13" to "libarchive",
        "libpng16.so.16" to "libpng",
        "libpng16.so" to "libpng",
        "libjpeg.so.8" to "libjpeg-turbo",
        "libjpeg.so.62" to "libjpeg-turbo",
        "libturbojpeg.so.0" to "libjpeg-turbo",
        "libwebp.so.7" to "libwebp",
        "libwebpdemux.so.2" to "libwebp",
        "libsharpyuv.so.0" to "libwebp",
        "libtiff.so.6" to "libtiff",
        "libtiff.so.5" to "libtiff",
        "libjxl.so.0" to "libjxl",
        "libdav1d.so.7" to "libdav1d",
        "libaom.so.3" to "libaom",
        "libpulse.so.0" to "pulseaudio",
        "libpulse-simple.so.0" to "pulseaudio",
        "libasound.so.2" to "alsa-lib",
        "libsndfile.so.1" to "libsndfile",
        "libvorbis.so.0" to "libvorbis",
        "libvorbisenc.so.2" to "libvorbis",
        "libopus.so.0" to "libopus",
        "libflac.so.12" to "libflac",
        "libmp3lame.so.0" to "libmp3lame",
        "libmpg123.so.0" to "mpg123",
        "libsamplerate.so.0" to "libsamplerate",
        "libx11.so.6" to "libx11",
        "libx11-xcb.so.1" to "libx11",
        "libxext.so.6" to "libxext",
        "libxrandr.so.2" to "libxrandr",
        "libxrender.so.1" to "libxrender",
        "libxfixes.so.3" to "libxfixes",
        "libxi.so.6" to "libxi",
        "libxcursor.so.1" to "libxcursor",
        "libxcomposite.so.1" to "libxcomposite",
        "libxdamage.so.1" to "libxdamage",
        "libxinerama.so.1" to "libxinerama",
        "libxss.so.1" to "libxss",
        "libxxf86vm.so.1" to "libxxf86vm",
        "libxshmfence.so.1" to "libxshmfence",
        "libxkbcommon.so.0" to "libxkbcommon",
        "libxcb.so.1" to "libxcb",
        "libxcb-shm.so.0" to "libxcb",
        "libxcb-render.so.0" to "libxcb",
        "libxau.so.6" to "libxau",
        "libxdmcp.so.6" to "libxdmcp",
        "libxml2.so.2" to "libxml2",
        "libexpat.so.1" to "libexpat",
        "libglib-2.0.so.0" to "glib",
        "libgobject-2.0.so.0" to "glib",
        "libgio-2.0.so.0" to "glib",
        "libgmodule-2.0.so.0" to "glib",
        "libpcre2-8.so.0" to "pcre2",
        "libffi.so.8" to "libffi",
        "libiconv.so" to "libiconv",
        "libiconv.so.2" to "libiconv",
        "libintl.so" to "gettext",
        "libintl.so.8" to "gettext",
        "libdbus-1.so.3" to "dbus",
        "libcurl.so.4" to "libcurl",
        "libnghttp2.so.14" to "libnghttp2",
        "libnghttp3.so.9" to "libnghttp3",
        "libngtcp2.so.16" to "libngtcp2",
        "libssh2.so.1" to "libssh2",
        "libssh.so.4" to "libssh",
        "libsasl2.so.3" to "libsasl",
        "libsqlite3.so.0" to "libsqlite",
        "libncursesw.so.6" to "ncurses",
        "libdb-18.1.so" to "libdb",
        "libslirp.so.0" to "libslirp",
        "libspice-server.so.1" to "libspice-server",
        "libandroid-glob.so" to "libandroid-glob",
        "libandroid-posix-semaphore.so" to "libandroid-posix-semaphore",
        "libandroid-execinfo.so" to "libandroid-execinfo",
        "libandroid-shmem.so" to "libandroid-shmem",
        "libandroid-sysvshm.so" to "libandroid-shmem",
        "libandroid-support.so" to "libandroid-support",
        "libusb-1.0.so.0" to "libusb",
        "libusb-1.0.so" to "libusb",
        "libuuid.so.1" to "libuuid",
        "libgstreamer-1.0.so.0" to "gstreamer",
        "libgstbase-1.0.so.0" to "gstreamer",
        "libgstapp-1.0.so.0" to "gst-plugins-base",
        "libgstvideo-1.0.so.0" to "gst-plugins-base",
        "libgstaudio-1.0.so.0" to "gst-plugins-base",
        "libgstallocators-1.0.so.0" to "gst-plugins-base",
        "liborc-0.4.so.0" to "liborc",
        "libshaderc_shared.so.1" to "shaderc",
        "libopencl.so.1" to "ocl-icd",
        "libass.so.9" to "libass",
        "libfluidsynth.so.3" to "fluidsynth",
        "libportaudio.so.2" to "portaudio",
        "libjack.so.0" to "jack2",
        "libmodplug.so.1" to "libmodplug",
        "libmad.so.0" to "libmad",
        "libtheora.so.0" to "libtheora",
        "libtheoradec.so.1" to "libtheora",
        "libvpx.so.9" to "libvpx",
        "librav1e.so.0" to "rav1e",
        "libsvtav1enc.so.2" to "svt-av1",
        "libsvtav1enc.so.3" to "svt-av1",
        "libxmp.so.4" to "libxmp",
        "libbs2b.so.0" to "libbs2b",
        "libwavpack.so.1" to "wavpack",
        "libbluray.so.2" to "libbluray",
        "libdvdread.so.8" to "libdvdread",
        "libdvdnav.so.4" to "libdvdnav",
        "libxft.so.2" to "libxft",
        "libxt.so.6" to "libxt",
        "libxtst.so.6" to "libxtst",
        "libxv.so.1" to "libxv",
        "libdecor-0.so.0" to "libdecor",
        "libelf.so.1" to "elfutils",
        "libdw.so.1" to "elfutils",
        "liblzo2.so.2" to "liblzo",
        "libgraphite2.so.3" to "libgraphite",
        "libusbredirparser.so.1" to "libusbredir",
        "libavif.so.16" to "libavif",
        "libspeex.so.1" to "libspeex",
        "libsoup-3.0.so.0" to "libsoup3",
        "libunwind.so.1" to "libunwind",
        "libopenblas.so" to "openblas",
        "libavcodec.so.61" to "ffmpeg",
        "libavcodec.so.60" to "ffmpeg",
        "libavformat.so.61" to "ffmpeg",
        "libavformat.so.60" to "ffmpeg",
        "libavutil.so.59" to "ffmpeg",
        "libavutil.so.58" to "ffmpeg",
        "libswscale.so.8" to "ffmpeg",
        "libswscale.so.7" to "ffmpeg",
        "libswresample.so.5" to "ffmpeg",
        "libswresample.so.4" to "ffmpeg",
        "libavfilter.so.10" to "ffmpeg",
        "libplacebo.so.349" to "libplacebo",
        "libxcb-util.so.1" to "xcb-util",
        "libxcb-ewmh.so.2" to "xcb-util-wm",
        "libxcb-icccm.so.4" to "xcb-util-wm",
        "libxcb-keysyms.so.1" to "xcb-util-keysyms",
        "libxcb-image.so.0" to "xcb-util-image",
        "libva.so.2" to "libva",
        "libvdpau.so.1" to "libvdpau",
        "libkrb5.so.3" to "krb5",
        "libgssapi_krb5.so.2" to "krb5",
        "libopenjp2.so.7" to "openjpeg",
        "liblcms2.so.2" to "lcms2",
        "libgif.so.7" to "giflib",
        "libheif.so.1" to "libheif",
        "libllvm.so" to "libllvm",
        "libspirv-tools-shared.so" to "spirv-tools",
        "libspirv-tools.so" to "spirv-tools",
        "libspirv.so" to "glslang",
        "libglslang.so" to "glslang"
    )

    private val ANDROID_SYSTEM_PROVIDED_SONAMES = setOf(
        "libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so",
        "libstdc++.so", "libc++_shared.so", "libnativewindow.so", "libmediandk.so",
        "libOpenSLES.so", "libaaudio.so", "libGLESv2.so", "libGLESv3.so", "libEGL.so",
        "libvulkan.so", "ld-android.so", "libz.so"
    )

    fun customSoRootDir(filesDir: File): File = File(filesDir, "custom_so").apply { mkdirs() }
    fun arm64BionicDir(filesDir: File): File = File(customSoRootDir(filesDir), "arm64_bionic").apply { mkdirs() }
    fun x86_64Dir(filesDir: File): File = File(customSoRootDir(filesDir), "x86_64").apply { mkdirs() }
    fun x86_32Dir(filesDir: File): File = File(customSoRootDir(filesDir), "x86_32").apply { mkdirs() }
    fun quarantineDir(filesDir: File): File = File(customSoRootDir(filesDir), "quarantine").apply { mkdirs() }

    fun mapSonameToTermuxPackage(soname: String): String? {
        val low = soname.trim().lowercase(Locale.ROOT)
        SONAME_TO_TERMUX_PACKAGE[low]?.let { return it }
        return when {
            low.startsWith("libpulsecommon-") -> "pulseaudio"
            low.startsWith("libssl.so") || low.startsWith("libcrypto.so") -> "openssl"
            low.startsWith("libgnutls.so") -> "gnutls"
            low.startsWith("libfreetype.so") -> "freetype"
            low.startsWith("libfontconfig.so") -> "fontconfig"
            low.startsWith("libharfbuzz.so") -> "harfbuzz"
            low.startsWith("libcairo") -> "libcairo"
            low.startsWith("libpango") -> "pango"
            low.startsWith("libopenal.so") -> "openal-soft"
            low.startsWith("libsdl2_image") -> "sdl2-image"
            low.startsWith("libsdl2_mixer") -> "sdl2-mixer"
            low.startsWith("libsdl2_ttf") -> "sdl2-ttf"
            low.startsWith("libsdl2") -> "sdl2"
            low.startsWith("libsdl3") -> "sdl3"
            low.startsWith("libavcodec") || low.startsWith("libavformat") ||
                low.startsWith("libavutil") || low.startsWith("libswscale") ||
                low.startsWith("libswresample") || low.startsWith("libavfilter") -> "ffmpeg"
            low.startsWith("libplacebo") -> "libplacebo"
            low.startsWith("libxcb-ewmh") || low.startsWith("libxcb-icccm") -> "xcb-util-wm"
            low.startsWith("libxcb-keysyms") -> "xcb-util-keysyms"
            low.startsWith("libxcb-image") -> "xcb-util-image"
            low.startsWith("libxcb-util") -> "xcb-util"
            low.startsWith("libkrb5") || low.startsWith("libk5crypto") || low.startsWith("libgssapi_krb5") -> "krb5"
            low.startsWith("libva.so") || low.startsWith("libva-") -> "libva"
            low.startsWith("libvulkan.so") -> "vulkan-loader-generic"
            low.startsWith("libdrm.so") -> "libdrm"
            low.startsWith("libwayland-") -> "libwayland"
            low.startsWith("libgstaudio") || low.startsWith("libgstvideo") ||
                low.startsWith("libgstpbutils") || low.startsWith("libgstriff") ||
                low.startsWith("libgsttag") || low.startsWith("libgstapp") ||
                low.startsWith("libgstallocators") -> "gst-plugins-base"
            low.startsWith("libgst") -> "gstreamer"
            low.startsWith("libqt6") -> "qt6-qtbase"
            low.startsWith("libqt5") -> "qt5-qtbase"
            low.startsWith("libpython3") -> "python"
            low.startsWith("libllvm") -> "libllvm"
            low.startsWith("libspirv-tools") -> "spirv-tools"
            low.startsWith("libspirv") || low.startsWith("libglslang") -> "glslang"
            low.startsWith("libandroid-glob") -> "libandroid-glob"
            low.startsWith("libandroid-posix-semaphore") -> "libandroid-posix-semaphore"
            low.startsWith("libandroid-execinfo") -> "libandroid-execinfo"
            low.startsWith("libandroid-shmem") || low.startsWith("libandroid-sysvshm") -> "libandroid-shmem"
            low.startsWith("libandroid-support") -> "libandroid-support"
            low.startsWith("libiconv") -> "libiconv"
            low.startsWith("libintl") -> "gettext"
            low.startsWith("libbz2") -> "libbz2"
            low.startsWith("libicu") -> "icu"
            low.startsWith("libunistring") -> "libunistring"
            low.startsWith("libidn2") -> "libidn2"
            low.startsWith("libsoup") -> "libsoup3"
            low.startsWith("libgmp") -> "libgmp"
            low.startsWith("libnettle") || low.startsWith("libhogweed") -> "libnettle"
            low.startsWith("libtasn1") -> "libtasn1"
            low.startsWith("libp11-kit") -> "p11-kit"
            low.startsWith("libgpg-error") -> "libgpg-error"
            low.startsWith("libgcrypt") -> "libgcrypt"
            low.startsWith("libunwind") -> "libunwind"
            low.startsWith("libopenblas") -> "openblas"
            low.startsWith("libavcodec") || low.startsWith("libavformat") ||
                low.startsWith("libavutil") || low.startsWith("libswscale") ||
                low.startsWith("libswresample") -> "ffmpeg"
            low.startsWith("libshaderc") -> "shaderc"
            low.startsWith("libopencl") -> "ocl-icd"
            low.startsWith("libass.so") -> "libass"
            low.startsWith("libplacebo.so") -> "libplacebo"
            low.startsWith("libfluidsynth.so") -> "fluidsynth"
            low.startsWith("libportaudio.so") -> "portaudio"
            low.startsWith("libjack.so") -> "jack2"
            low.startsWith("libmodplug.so") -> "libmodplug"
            low.startsWith("libtheora") -> "libtheora"
            low.startsWith("libvpx.so") -> "libvpx"
            low.startsWith("libx264.so") -> "libx264"
            low.startsWith("libx265.so") -> "libx265"
            low.startsWith("librav1e.so") -> "rav1e"
            low.startsWith("libsvtav1") -> "svt-av1"
            low.startsWith("libxmp.so") -> "libxmp"
            low.startsWith("libwavpack.so") -> "wavpack"
            low.startsWith("libbluray.so") -> "libbluray"
            low.startsWith("libdvdread.so") -> "libdvdread"
            low.startsWith("libdvdnav.so") -> "libdvdnav"
            low.startsWith("libxft.so") -> "libxft"
            low.startsWith("libxt.so") -> "libxt"
            low.startsWith("libxtst.so") -> "libxtst"
            low.startsWith("libxv.so") -> "libxv"
            low.startsWith("libdecor-") -> "libdecor"
            low.startsWith("libelf.so") || low.startsWith("libdw.so") -> "elfutils"
            low.startsWith("liblzo2.so") -> "liblzo"
            low.startsWith("libgraphite2.so") -> "libgraphite"
            low.startsWith("libusbredir") -> "libusbredir"
            low.startsWith("libavif.so") -> "libavif"
            low.startsWith("libspeex.so") -> "libspeex"
            low.startsWith("libpng") -> "libpng"
            low.startsWith("libjpeg") || low.startsWith("libturbojpeg") -> "libjpeg-turbo"
            low.startsWith("libwebp") || low.startsWith("libsharpyuv") -> "libwebp"
            low.startsWith("libtiff") -> "libtiff"
            low.startsWith("libjxl") -> "libjxl"
            low.startsWith("libdav1d") -> "libdav1d"
            low.startsWith("libaom") -> "libaom"
            low.startsWith("libzstd.so") -> "zstd"
            low.startsWith("liblz4.so") -> "liblz4"
            low.startsWith("liblzma.so") -> "xz-utils"
            low.startsWith("libbrotli") -> "brotli"
            low.startsWith("libarchive.so") -> "libarchive"
            low.startsWith("libxml2.so") -> "libxml2"
            low.startsWith("libcurl.so") -> "libcurl"
            low.startsWith("libsqlite3.so") -> "libsqlite"
            low.startsWith("libmpg123.so") -> "mpg123"
            low.startsWith("libvorbis") -> "libvorbis"
            low.startsWith("libopus.so") -> "libopus"
            low.startsWith("libflac.so") -> "libflac"
            low.startsWith("libsndfile.so") -> "libsndfile"
            low.startsWith("libdbus-1.so") -> "dbus"
            low.startsWith("libxcb") -> "libxcb"
            low.startsWith("libglib-") || low.startsWith("libgobject-") || low.startsWith("libgio-") -> "glib"
            else -> null
        }
    }

    private val TERMUX_SYSTEM_BASE_SKIP_PACKAGES = setOf(
        "libc", "libm", "libdl", "liblog", "libandroid", "libc++",
        "termux-tools", "termux-exec", "termux-keyring", "termux-licenses", "termux-am",
        "bash", "dash", "sh", "coreutils", "findutils", "grep", "sed", "gawk",
        "dpkg", "apt", "busybox", "util-linux", "procps", "diffutils", "patch",
        "tar", "gzip", "unzip", "zip", "debianutils", "resolv-conf", "ca-certificates",
        "command-not-found", "dos2unix", "ed", "inetutils", "less", "net-tools",
        "psmisc", "readline"
    )

    fun resolveTermuxPackageWithCatalogFallback(
        soname: String,
        catalog: List<TermuxAptPackageEntry>
    ): String? {
        mapSonameToTermuxPackage(soname)?.let { return it }
        if (catalog.isEmpty()) return null
        val low = soname.trim().lowercase(Locale.ROOT)
        val baseWithoutSo = low.substringBefore(".so")
        if (baseWithoutSo.length < 4) return null
        val strippedVersion = baseWithoutSo.replace(Regex("""[-_]\d+(\.\d+)*$"""), "")
        val bareStem = strippedVersion.removePrefix("lib")
        val candidates = linkedSetOf(
            baseWithoutSo,
            strippedVersion,
            if (bareStem.length >= 2) "lib$bareStem" else "",
            if (bareStem.length >= 2) bareStem else ""
        ).filter { it.length >= 2 }

        val byPkg = catalog.associateBy { it.packageName.lowercase(Locale.ROOT) }
        for (c in candidates) {
            if (c in byPkg) return byPkg[c]?.packageName
        }
        for (c in candidates) {
            val provMatch = catalog.firstOrNull { entry ->
                entry.provides.any { it.equals(c, ignoreCase = true) }
            }
            if (provMatch != null) return provMatch.packageName
        }
        return null
    }

    fun resolveTransitiveTermuxDependencies(
        requestedPackages: List<String>,
        catalog: List<TermuxAptPackageEntry>,
        maxPackages: Int = 64
    ): List<TermuxAptPackageEntry> {
        if (requestedPackages.isEmpty() || catalog.isEmpty()) return emptyList()
        val byName = catalog.associateBy { it.packageName.lowercase(Locale.ROOT) }
        val byProvides = LinkedHashMap<String, TermuxAptPackageEntry>()
        for (entry in catalog) {
            for (prov in entry.provides) {
                byProvides.putIfAbsent(prov.lowercase(Locale.ROOT), entry)
            }
        }

        fun lookup(name: String): TermuxAptPackageEntry? {
            val key = name.trim().lowercase(Locale.ROOT)
            return byName[key] ?: byProvides[key]
        }

        val ordered = LinkedHashMap<String, TermuxAptPackageEntry>()
        val visiting = HashSet<String>()

        fun visit(pkgName: String, isRootRequest: Boolean) {
            val key = pkgName.trim().lowercase(Locale.ROOT)
            if (key.isBlank() || ordered.size >= maxPackages) return
            if (!isRootRequest && key in TERMUX_SYSTEM_BASE_SKIP_PACKAGES) return
            if (key in ordered || !visiting.add(key)) return
            val entry = lookup(key) ?: run {
                visiting.remove(key)
                return
            }
            val canonicalKey = entry.packageName.lowercase(Locale.ROOT)
            if (canonicalKey in ordered) {
                visiting.remove(key)
                return
            }
            for (dep in entry.depends) {
                val depKey = dep.trim().lowercase(Locale.ROOT)
                if (depKey.isNotBlank() && depKey !in TERMUX_SYSTEM_BASE_SKIP_PACKAGES) {
                    visit(depKey, isRootRequest = false)
                }
            }
            visiting.remove(key)
            if (ordered.size < maxPackages) {
                ordered[canonicalKey] = entry
            }
        }

        for (req in requestedPackages) {
            visit(req, isRootRequest = true)
        }
        return ordered.values.toList()
    }

    fun parseTermuxPackagesText(
        text: String,
        repoBaseUrl: String
    ): List<TermuxAptPackageEntry> {
        if (text.isBlank()) return emptyList()
        val entries = mutableListOf<TermuxAptPackageEntry>()
        var pkg = ""
        var ver = ""
        var filename = ""
        var sizeBytes = 0L
        var depends = emptyList<String>()
        var provides = emptyList<String>()
        var desc = ""

        fun parsePkgList(raw: String): List<String> = raw
            .split(',')
            .flatMap { it.split('|') }
            .map { it.trim().substringBefore(' ').substringBefore('(').trim() }
            .filter { it.isNotBlank() }

        fun flush() {
            if (pkg.isNotBlank() && filename.isNotBlank()) {
                entries += TermuxAptPackageEntry(
                    packageName = pkg,
                    version = ver.ifBlank { "latest" },
                    filename = filename,
                    sizeBytes = sizeBytes,
                    depends = depends,
                    description = desc,
                    repoBaseUrl = repoBaseUrl,
                    provides = provides
                )
            }
            pkg = ""
            ver = ""
            filename = ""
            sizeBytes = 0L
            depends = emptyList()
            provides = emptyList()
            desc = ""
        }

        text.lineSequence().forEach { line ->
            when {
                line.isBlank() -> flush()
                line.startsWith("Package: ") -> pkg = line.substring(9).trim()
                line.startsWith("Version: ") -> ver = line.substring(9).trim()
                line.startsWith("Filename: ") -> filename = line.substring(10).trim()
                line.startsWith("Size: ") -> sizeBytes = line.substring(6).trim().toLongOrNull() ?: 0L
                line.startsWith("Depends: ") -> depends = parsePkgList(line.substring(9))
                line.startsWith("Provides: ") -> provides = parsePkgList(line.substring(10))
                line.startsWith("Description: ") -> if (desc.isBlank()) desc = line.substring(13).trim()
            }
        }
        flush()
        return entries
    }

    fun fetchTermuxCatalog(
        cacheDir: File,
        forceRefresh: Boolean = false
    ): Result<TermuxCatalogFetchResult> {
        val mainRes = UpstreamRepoCacheManager.fetchText(
            cacheDir = cacheDir,
            url = TERMUX_MAIN_PACKAGES_URL,
            forceRefresh = forceRefresh
        )
        val x11Res = UpstreamRepoCacheManager.fetchText(
            cacheDir = cacheDir,
            url = TERMUX_X11_PACKAGES_URL,
            forceRefresh = forceRefresh
        )

        if (mainRes.isFailure && x11Res.isFailure) {
            return Result.failure(
                mainRes.exceptionOrNull()
                    ?: x11Res.exceptionOrNull()
                    ?: IllegalStateException("Failed to fetch Termux aarch64 Packages index")
            )
        }

        val combined = LinkedHashMap<String, TermuxAptPackageEntry>()
        mainRes.getOrNull()?.let { res ->
            parseTermuxPackagesText(res.bodyText, TERMUX_MAIN_BASE_URL).forEach { entry ->
                combined.putIfAbsent(entry.packageName, entry)
            }
        }
        x11Res.getOrNull()?.let { res ->
            parseTermuxPackagesText(res.bodyText, TERMUX_X11_BASE_URL).forEach { entry ->
                combined.putIfAbsent(entry.packageName, entry)
            }
        }

        val mainOk = mainRes.getOrNull()
        val x11Ok = x11Res.getOrNull()
        val fromCache = (mainOk?.fromCache != false) && (x11Ok?.fromCache != false)
        val rateFallback = (mainOk?.fromRateLimitFallback == true) || (x11Ok?.fromRateLimitFallback == true)
        val notice = mainOk?.noticeMessage ?: x11Ok?.noticeMessage
        val cooldown = maxOf(mainOk?.cooldownRemainingSec ?: 0, x11Ok?.cooldownRemainingSec ?: 0)

        return Result.success(
            TermuxCatalogFetchResult(
                entries = combined.values.sortedBy { it.packageName.lowercase(Locale.ROOT) },
                fromCache = fromCache,
                fromRateLimitFallback = rateFallback,
                noticeMessage = notice,
                cooldownRemainingSec = cooldown
            )
        )
    }

    val X11_RUNTIME_SONAME_PAIRS: List<Pair<String, String>> = listOf(
        "libX11.so.6" to "libX11.so",
        "libX11-xcb.so.1" to "libX11-xcb.so",
        "libXext.so.6" to "libXext.so",
        "libXrandr.so.2" to "libXrandr.so",
        "libXfixes.so.3" to "libXfixes.so",
        "libXcursor.so.1" to "libXcursor.so",
        "libXi.so.6" to "libXi.so",
        "libxcb.so.1" to "libxcb.so"
    )

    /**
     * Ensures bidirectional unversioned <-> versioned X11 SONAME aliases (e.g. `libX11.so` <->
     * `libX11.so.6`, `libXext.so` <-> `libXext.so.6`, `libxcb.so` <-> `libxcb.so.1`, etc.)
     * exist directly inside the active Wine/Proton runtime's own `lib/` and `lib64/` directories
     * so `winex11.so` resolves Proton's bundled X11 stack first instead of falling through to sysroot.
     */
    fun ensureRuntimeX11SonameAliases(runtimeRootfs: File): List<String> {
        if (!runtimeRootfs.isDirectory) return emptyList()
        val created = mutableListOf<String>()
        val runtimeLibDirs = listOf(
            File(runtimeRootfs, "lib"),
            File(runtimeRootfs, "lib64"),
            File(runtimeRootfs, "usr/lib"),
            File(runtimeRootfs, "lib/wine/bionic_proton_11_arm64ec/lib")
        ).filter { it.isDirectory }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }

        for (dir in runtimeLibDirs) {
            for ((versioned, unversioned) in X11_RUNTIME_SONAME_PAIRS) {
                val verFile = File(dir, versioned)
                val unvFile = File(dir, unversioned)
                val verValid = verFile.exists() && verFile.length() > 0L
                val unvValid = unvFile.exists() && unvFile.length() > 0L
                if (verValid && !unvValid) {
                    if (createRelativeAliasVerified(unvFile, versioned, dir)) {
                        created.add("${runtimeRootfs.name}/${dir.name}/$unversioned->$versioned")
                    }
                } else if (unvValid && !verValid) {
                    if (createRelativeAliasVerified(verFile, unversioned, dir)) {
                        created.add("${runtimeRootfs.name}/${dir.name}/$versioned->$unversioned")
                    }
                }
            }
            repairSonameLinksInFlatDir(dir)
        }
        return created
    }

    private fun createRelativeAliasVerified(linkFile: File, targetFileName: String, dir: File): Boolean {
        if (linkFile.exists() || Files.isSymbolicLink(linkFile.toPath())) {
            runCatching { Files.deleteIfExists(linkFile.toPath()) }
        }
        val linked = runCatching {
            Files.createSymbolicLink(linkFile.toPath(), java.nio.file.Paths.get(targetFileName))
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false) || runCatching {
            Os.symlink(targetFileName, linkFile.absolutePath)
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false)
        if (linked && linkFile.exists() && linkFile.length() > 0L) return true
        val target = File(dir, targetFileName)
        if (target.exists() && target.length() > 0L) {
            return runCatching {
                target.copyTo(linkFile, overwrite = true)
                chmod0755(linkFile)
                linkFile.exists() && linkFile.length() > 0L
            }.getOrDefault(false)
        }
        return false
    }

    fun healSoSymlinks(filesDir: File, extraRuntimeRootfs: List<File> = emptyList()): Int {
        var total = 0
        val targets = buildList {
            add(arm64BionicDir(filesDir))
            add(x86_64Dir(filesDir))
            add(x86_32Dir(filesDir))
            add(File(filesDir, "bionic_arm64_sysroot/usr/lib"))
            extraRuntimeRootfs.forEach { rt ->
                add(File(rt, "lib"))
                add(File(rt, "lib64"))
            }
        }
        for (dir in targets) {
            if (dir.isDirectory) {
                total += repairSonameLinksInFlatDir(dir)
            }
        }
        for (rt in extraRuntimeRootfs) {
            total += ensureRuntimeX11SonameAliases(rt).size
        }
        return total
    }

    private fun repairSonameLinksInFlatDir(dir: File): Int {
        if (!dir.isDirectory) return 0
        var healed = 0
        val rawEntries = dir.listFiles { f -> f.isFile || Files.isSymbolicLink(f.toPath()) }.orEmpty()

        // 1. Clean dangling / broken symbolic links first so they can be recreated cleanly
        for (f in rawEntries) {
            val p = f.toPath()
            if (Files.isSymbolicLink(p) && !Files.exists(p)) {
                if (runCatching { Files.deleteIfExists(p) }.getOrDefault(false)) {
                    healed++
                }
            }
        }

        val files = dir.listFiles { f -> f.isFile || Files.isSymbolicLink(f.toPath()) }.orEmpty()
        // 2. Group dot-versioned SONAMEs (e.g. libfoo.so.1.2.3 -> libfoo.so, libfoo.so.1, libfoo.so.1.2)
        val dotGroups = mutableMapOf<String, MutableList<File>>()
        // 3. Group hyphen-versioned SONAMEs (e.g. libLLVM-19.so / libLLVM-19.1.so -> libLLVM.so)
        val hyphenRegex = Regex("""^(lib[A-Za-z0-9_+]+)-(\d+(?:\.\d+)*)\.so$""")
        val hyphenGroups = mutableMapOf<String, MutableList<File>>()

        for (f in files) {
            val name = f.name
            val soIdx = name.indexOf(".so.")
            if (soIdx > 0) {
                val baseSo = name.substring(0, soIdx + 3) // e.g. libfoo.so
                dotGroups.getOrPut(baseSo) { mutableListOf() }.add(f)
            } else {
                val m = hyphenRegex.matchEntire(name)
                if (m != null) {
                    val baseSo = "${m.groupValues[1]}.so" // e.g. libLLVM.so
                    hyphenGroups.getOrPut(baseSo) { mutableListOf() }.add(f)
                }
            }
        }

        for ((baseSo, versions) in dotGroups) {
            val realTarget = versions
                .filter { !Files.isSymbolicLink(it.toPath()) && it.isFile && it.length() > 0L }
                .maxByOrNull { it.name.length }
                ?: continue

            val parts = realTarget.name.removePrefix("$baseSo.").split('.').filter { it.isNotBlank() }
            val linkNames = LinkedHashSet<String>()
            linkNames += baseSo // libfoo.so
            if (parts.isNotEmpty()) {
                linkNames += "$baseSo.${parts[0]}" // libfoo.so.1
            }
            if (parts.size >= 2) {
                linkNames += "$baseSo.${parts[0]}.${parts[1]}" // libfoo.so.1.2
            }
            for (linkName in linkNames) {
                if (linkName == realTarget.name) continue
                val linkFile = File(dir, linkName)
                if (!linkFile.exists() && !Files.isSymbolicLink(linkFile.toPath())) {
                    if (createRelativeAliasVerified(linkFile, realTarget.name, dir)) {
                        healed++
                    }
                }
            }
        }

        for ((baseSo, versions) in hyphenGroups) {
            val realTarget = versions
                .filter { !Files.isSymbolicLink(it.toPath()) && it.isFile && it.length() > 0L }
                .maxByOrNull { it.name.length }
                ?: continue
            val linkFile = File(dir, baseSo)
            if (baseSo != realTarget.name && !linkFile.exists() && !Files.isSymbolicLink(linkFile.toPath())) {
                if (createRelativeAliasVerified(linkFile, realTarget.name, dir)) {
                    healed++
                }
            }
        }
        return healed
    }

    private fun chmod0755(file: File) {
        runCatching { Os.chmod(file.absolutePath, 0b111_101_101) }
            .onFailure {
                file.setReadable(true, false)
                file.setExecutable(true, false)
            }
    }

    fun installLibrariesFromArchiveOrFile(
        filesDir: File,
        sourceFile: File,
        displayName: String = sourceFile.name
    ): Result<SoInstallResult> = runCatching {
        require(sourceFile.isFile && sourceFile.length() > 0L) {
            "Library package '${sourceFile.name}' is missing or empty."
        }
        val lower = displayName.lowercase(Locale.ROOT)
        val stageRoot = File(customSoRootDir(filesDir), ".stage_${System.currentTimeMillis()}").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        try {
            when {
                lower.endsWith(".deb") || hasArMagic(sourceFile) -> {
                    val diag = WinlatorSysrootProvisioner.unpackDebDataWithDiagnostics(sourceFile, stageRoot)
                    if (diag.extractedFileCount <= 0) {
                        throw IllegalStateException("Failed to unpack .deb archive '$displayName'")
                    }
                }
                lower.endsWith(".zip") || lower.endsWith(".wcp") && hasZipMagic(sourceFile) -> {
                    unzipToDirectory(sourceFile, stageRoot)
                }
                lower.endsWith(".tar.gz") || lower.endsWith(".tgz") ||
                    lower.endsWith(".tar.xz") || lower.endsWith(".txz") ||
                    lower.endsWith(".tar.zst") || lower.endsWith(".tzst") ||
                    lower.endsWith(".wcp") || lower.endsWith(".wcp.xz") || lower.endsWith(".wcp.zst") ||
                    lower.endsWith(".tar") -> {
                    VmAssetDownloadManager.unpackArchiveToDirectory(sourceFile, stageRoot)
                }
                lower.endsWith(".so") || lower.contains(".so.") -> {
                    sourceFile.copyTo(File(stageRoot, File(displayName).name), overwrite = true)
                }
                else -> {
                    // Fallback: inspect ELF or try tar/zip unpack
                    if (ElfSoInspector.inspect(sourceFile).isValidElf) {
                        sourceFile.copyTo(File(stageRoot, File(displayName).name), overwrite = true)
                    } else if (hasZipMagic(sourceFile)) {
                        unzipToDirectory(sourceFile, stageRoot)
                    } else {
                        VmAssetDownloadManager.unpackArchiveToDirectory(sourceFile, stageRoot)
                    }
                }
            }

            var arm64Count = 0
            var x8664Count = 0
            var x8632Count = 0
            var quarantinedCount = 0
            val installedFiles = mutableListOf<String>()
            val quarantinedFiles = mutableListOf<String>()
            val warnings = mutableListOf<String>()

            val bionicOut = arm64BionicDir(filesDir)
            val x64Out = x86_64Dir(filesDir)
            val x32Out = x86_32Dir(filesDir)
            val quarOut = quarantineDir(filesDir)

            // 1. Copy regular .so / .so.* files classified by ElfSoInspector
            val seenTargets = mutableMapOf<String, File>() // baseName -> destination folder
            stageRoot.walkTopDown().forEach { f ->
                if (!f.isFile || Files.isSymbolicLink(f.toPath())) return@forEach
                val n = f.name
                if (!n.endsWith(".so") && !n.contains(".so.")) return@forEach
                val inspection = ElfSoInspector.inspect(f)
                if (!inspection.isValidElf) return@forEach

                val targetDir = when (inspection.classification) {
                    ElfClassification.ARM64_BIONIC_COMPATIBLE -> {
                        arm64Count++
                        installedFiles += "arm64_bionic/$n"
                        bionicOut
                    }
                    ElfClassification.BOX64_X86_64_COMPATIBLE -> {
                        x8664Count++
                        installedFiles += "x86_64/$n"
                        x64Out
                    }
                    ElfClassification.BOX64_X86_32_COMPATIBLE -> {
                        x8632Count++
                        installedFiles += "x86_32/$n"
                        x32Out
                    }
                    ElfClassification.ARM64_GLIBC_INCOMPATIBLE -> {
                        quarantinedCount++
                        quarantinedFiles += "quarantine/$n"
                        warnings += "$n quarantined: ${inspection.diagnosticNote}"
                        quarOut
                    }
                    ElfClassification.UNKNOWN_OR_INVALID -> {
                        warnings += "Skipped $n: ${inspection.diagnosticNote}"
                        null
                    }
                } ?: return@forEach

                val dest = File(targetDir, n)
                f.copyTo(dest, overwrite = true)
                chmod0755(dest)
                seenTargets[n] = targetDir
            }

            // 2. Recreate symbolic links in the matching destination directory
            stageRoot.walkTopDown().forEach { entry ->
                val p = entry.toPath()
                if (!Files.isSymbolicLink(p)) return@forEach
                val n = entry.name
                if (!n.endsWith(".so") && !n.contains(".so.")) return@forEach
                val rawTarget = runCatching { Files.readSymbolicLink(p).toString() }.getOrNull() ?: return@forEach
                val targetName = File(rawTarget).name
                val targetDir = seenTargets[targetName] ?: bionicOut
                val destLink = File(targetDir, n)
                runCatching { Files.deleteIfExists(destLink.toPath()) }
                val ok = runCatching {
                    Os.symlink(targetName, destLink.absolutePath)
                    true
                }.getOrDefault(false)
                if (!ok) {
                    val realFile = File(targetDir, targetName)
                    if (realFile.isFile) {
                        runCatching {
                            realFile.copyTo(destLink, overwrite = true)
                            chmod0755(destLink)
                        }
                    }
                }
            }

            val totalInstalled = arm64Count + x8664Count + x8632Count
            if (totalInstalled == 0 && quarantinedCount == 0) {
                val detail = if (warnings.isNotEmpty()) " (${warnings.joinToString("; ")})" else ""
                throw IllegalStateException(
                    "Downloaded package '$displayName' extracted 0 installable .so libraries$detail. " +
                        "If installing LLVM, use package 'libllvm' instead of 'llvm'."
                )
            }

            val healed = healSoSymlinks(filesDir)
            SoInstallResult(
                installedCount = totalInstalled,
                arm64BionicCount = arm64Count,
                x86_64Count = x8664Count,
                x86_32Count = x8632Count,
                quarantinedCount = quarantinedCount,
                symlinksHealed = healed,
                installedFiles = installedFiles,
                quarantinedFiles = quarantinedFiles,
                warnings = warnings
            )
        } finally {
            runCatching { stageRoot.deleteRecursively() }
        }
    }

    fun importFromUri(
        context: Context,
        uri: Uri,
        displayName: String
    ): Result<SoInstallResult> {
        val safeName = displayName.substringAfterLast('/').ifBlank { "library.so" }
        val tmpFile = File(context.cacheDir, "so_import_${System.currentTimeMillis()}_$safeName")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpFile).use { out -> input.copyTo(out, 65536) }
            } ?: return Result.failure(IllegalStateException("Could not open selected library file."))
            installLibrariesFromArchiveOrFile(context.filesDir, tmpFile, safeName)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { tmpFile.delete() }
        }
    }

    fun downloadAndInstallFromUrl(
        context: Context,
        filesDir: File,
        rawUrl: String,
        shouldCancel: () -> Boolean = { false },
        onProgress: (ResumableDownloadProgress) -> Unit = {}
    ): Result<SoInstallResult> {
        val url = rawUrl.trim()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            return Result.failure(IllegalArgumentException("Enter a valid http:// or https:// URL"))
        }
        val fileName = url.substringAfterLast('/').substringBefore('?').ifBlank { "library_pack.zip" }
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "library_pack.zip" }
        val dlDir = File(context.cacheDir, "so_dl").apply { mkdirs() }
        val targetFile = File(dlDir, safeName)
        val dl = ResumableHttpDownloader.download(
            url = url,
            targetFile = targetFile,
            context = context,
            notificationTitle = "SnapVM .so Download: $safeName",
            resumeIfPossible = true,
            shouldCancel = shouldCancel,
            onProgress = onProgress
        )
        if (dl.isFailure) {
            return Result.failure(dl.exceptionOrNull() ?: IllegalStateException("Download failed"))
        }
        val res = installLibrariesFromArchiveOrFile(filesDir, targetFile, safeName)
        if (res.isSuccess) {
            runCatching { targetFile.delete() }
        }
        return res
    }

    fun downloadAndInstallTermuxPackages(
        context: Context,
        filesDir: File,
        packageNames: List<String>,
        existingCatalog: List<TermuxAptPackageEntry>? = null,
        shouldCancel: () -> Boolean = { false },
        onProgress: (String, Float) -> Unit = { _, _ -> }
    ): Result<SoInstallResult> = runCatching {
        val uniquePkgs = packageNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        require(uniquePkgs.isNotEmpty()) { "No Termux packages selected." }

        onProgress("Loading Termux aarch64 catalog...", 0.05f)
        val catalog = existingCatalog?.takeIf { it.isNotEmpty() }
            ?: fetchTermuxCatalog(context.cacheDir, forceRefresh = false).getOrThrow().entries
        val requestedSet = uniquePkgs.map { it.lowercase(Locale.ROOT) }.toSet()
        val resolved = resolveTransitiveTermuxDependencies(uniquePkgs, catalog, maxPackages = 64)
        if (resolved.isEmpty()) {
            throw IllegalStateException("None of the requested packages (${uniquePkgs.joinToString()}) were found in Termux aarch64 index.")
        }
        val extraDepsCount = (resolved.size - requestedSet.size).coerceAtLeast(0)
        if (extraDepsCount > 0) {
            onProgress("Resolved $extraDepsCount required runtime dependency package(s)...", 0.08f)
        }

        val dlDir = File(context.cacheDir, "termux_deb_dl").apply { mkdirs() }
        var totalArm64 = 0
        var totalX64 = 0
        var totalX32 = 0
        var totalQuar = 0
        val allInstalled = mutableListOf<String>()
        val allQuarantined = mutableListOf<String>()
        val allWarnings = mutableListOf<String>()

        resolved.forEachIndexed { idx, entry ->
            if (shouldCancel()) throw IllegalStateException("Cancelled")
            val stepFracBase = idx.toFloat() / resolved.size.toFloat()
            val stepFracSpan = 1f / resolved.size.toFloat()
            val debFile = File(dlDir, "${entry.packageName}.deb")
            val isRoot = entry.packageName.lowercase(Locale.ROOT) in requestedSet
            onProgress(
                "Downloading ${entry.packageName}${if (!isRoot) " (dep)" else ""} (${idx + 1}/${resolved.size})...",
                stepFracBase + stepFracSpan * 0.1f
            )
            val dl = ResumableHttpDownloader.download(
                url = entry.downloadUrl,
                targetFile = debFile,
                context = context,
                notificationTitle = "SnapVM .so Pack: ${entry.packageName}",
                resumeIfPossible = true,
                shouldCancel = shouldCancel,
                onProgress = { prog ->
                    val sub = if (prog.totalBytes > 0L) prog.downloadedBytes.toFloat() / prog.totalBytes.toFloat() else 0.5f
                    onProgress(
                        "${entry.packageName}: ${prog.statusText}",
                        (stepFracBase + stepFracSpan * (0.1f + 0.7f * sub)).coerceIn(0f, 0.98f)
                    )
                }
            )
            dl.getOrThrow()

            onProgress("Extracting & verifying ${entry.packageName}...", stepFracBase + stepFracSpan * 0.85f)
            val installRes = installLibrariesFromArchiveOrFile(filesDir, debFile, debFile.name)
            runCatching { debFile.delete() }
            installRes.onSuccess { res ->
                totalArm64 += res.arm64BionicCount
                totalX64 += res.x86_64Count
                totalX32 += res.x86_32Count
                totalQuar += res.quarantinedCount
                allInstalled += res.installedFiles
                allQuarantined += res.quarantinedFiles
                allWarnings += res.warnings
            }.onFailure { err ->
                val warnMsg = "${entry.packageName}: ${err.message ?: "0 installable .so files"}"
                allWarnings += warnMsg
                if (isRoot && resolved.size == 1) {
                    throw IllegalStateException(warnMsg, err)
                }
            }
        }

        val healed = healSoSymlinks(filesDir)
        val totalCount = totalArm64 + totalX64 + totalX32
        if (totalCount == 0 && totalQuar == 0) {
            throw IllegalStateException(
                "Installed 0 .so libraries from ${resolved.joinToString { it.packageName }}." +
                    if (allWarnings.isNotEmpty()) " ${allWarnings.joinToString("; ")}" else ""
            )
        }
        onProgress("Completed ($totalCount .so files installed)", 1f)
        SoInstallResult(
            installedCount = totalCount,
            arm64BionicCount = totalArm64,
            x86_64Count = totalX64,
            x86_32Count = totalX32,
            quarantinedCount = totalQuar,
            symlinksHealed = healed,
            installedFiles = allInstalled,
            quarantinedFiles = allQuarantined,
            warnings = allWarnings
        )
    }

    fun scanSoDependencies(
        filesDir: File,
        nativeLibraryDir: String,
        wineRootfs: File? = null,
        cachedCatalog: List<TermuxAptPackageEntry>? = null
    ): SoDependencyScanReport {
        val providedNames = HashSet<String>(ANDROID_SYSTEM_PROVIDED_SONAMES)
        val searchDirs = buildList {
            add(arm64BionicDir(filesDir))
            add(x86_64Dir(filesDir))
            add(x86_32Dir(filesDir))
            add(File(filesDir, "bionic_arm64_sysroot/usr/lib"))
            if (nativeLibraryDir.isNotBlank()) add(File(nativeLibraryDir))
            if (wineRootfs != null) {
                add(File(wineRootfs, "lib"))
                add(File(wineRootfs, "lib/wine/x86_64-unix"))
                add(File(wineRootfs, "lib/wine/i386-unix"))
            }
            add(File("/system/lib64"))
            add(File("/vendor/lib64"))
        }
        for (dir in searchDirs) {
            if (!dir.isDirectory) continue
            dir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".so") || f.name.contains(".so.")) {
                    providedNames += f.name
                }
            }
        }

        val elfTargets = mutableListOf<File>()
        listOf(
            arm64BionicDir(filesDir),
            x86_64Dir(filesDir),
            x86_32Dir(filesDir),
            File(filesDir, "gpu_drivers"),
            File(filesDir, "engines")
        ).forEach { dir ->
            if (dir.isDirectory) {
                dir.walkTopDown().maxDepth(2).forEach { f ->
                    if (f.isFile && !Files.isSymbolicLink(f.toPath()) &&
                        (f.name.endsWith(".so") || f.name.contains(".so."))
                    ) {
                        elfTargets += f
                    }
                }
            }
        }
        val sysrootLib = File(filesDir, "bionic_arm64_sysroot/usr/lib")
        if (sysrootLib.isDirectory) {
            sysrootLib.listFiles()?.forEach { f ->
                if (f.isFile && !Files.isSymbolicLink(f.toPath()) &&
                    (f.name.endsWith(".so") || f.name.contains(".so.")) &&
                    elfTargets.size < 160
                ) {
                    elfTargets += f
                }
            }
        }

        val missingMap = LinkedHashMap<String, MutableSet<String>>()
        var scannedCount = 0
        for (elf in elfTargets) {
            val info = ElfSoInspector.inspect(elf)
            if (!info.isValidElf) continue
            scannedCount++
            for (needed in info.neededLibs) {
                if (needed !in providedNames && !needed.startsWith("libc.so.6") && !needed.startsWith("ld-linux")) {
                    missingMap.getOrPut(needed) { LinkedHashSet() }.add(elf.name)
                }
            }
        }

        val catalogList = cachedCatalog.orEmpty()
        val findings = missingMap.entries.map { (soname, callers) ->
            MissingSonameFinding(
                soname = soname,
                requiredBy = callers.toList().sorted(),
                suggestedTermuxPackage = resolveTermuxPackageWithCatalogFallback(soname, catalogList)
            )
        }.sortedBy { it.soname }

        val suggestedPkgs = findings.mapNotNull { it.suggestedTermuxPackage }.distinct()
        val armCount = arm64BionicDir(filesDir).listFiles()?.size ?: 0
        val x64Count = x86_64Dir(filesDir).listFiles()?.size ?: 0
        val x32Count = x86_32Dir(filesDir).listFiles()?.size ?: 0
        val quarCount = quarantineDir(filesDir).listFiles()?.size ?: 0

        val summary = if (findings.isEmpty()) {
            "Scanned $scannedCount ELF binary(ies) — all DT_NEEDED SONAME dependencies satisfied."
        } else {
            "Scanned $scannedCount ELF binary(ies) — ${findings.size} missing SONAME(s), ${suggestedPkgs.size} downloadable Termux package(s)."
        }

        return SoDependencyScanReport(
            scannedElfCount = scannedCount,
            missingFindings = findings,
            suggestedPackages = suggestedPkgs,
            arm64CustomCount = armCount,
            x8664CustomCount = x64Count,
            x8632CustomCount = x32Count,
            quarantinedCount = quarCount,
            summaryText = summary
        )
    }

    fun listInstalledCustomSoFiles(filesDir: File, inspectElfs: Boolean = false): List<CustomSoFileEntry> {
        val buckets = listOf(
            "arm64_bionic" to arm64BionicDir(filesDir),
            "x86_64" to x86_64Dir(filesDir),
            "x86_32" to x86_32Dir(filesDir),
            "quarantine" to quarantineDir(filesDir)
        )
        val out = mutableListOf<CustomSoFileEntry>()
        for ((bucket, dir) in buckets) {
            if (!dir.isDirectory) continue
            dir.listFiles()?.sortedBy { it.name.lowercase(Locale.ROOT) }?.forEach { f ->
                val isSym = Files.isSymbolicLink(f.toPath())
                out += CustomSoFileEntry(
                    fileName = f.name,
                    absolutePath = f.absolutePath,
                    bucket = bucket,
                    sizeBytes = if (isSym) 0L else f.length(),
                    isSymlink = isSym,
                    inspection = if (inspectElfs && !isSym && f.isFile) ElfSoInspector.inspect(f) else null
                )
            }
        }
        return out
    }

    fun listBundledNativeSoFiles(nativeLibraryDir: String): List<CustomSoFileEntry> {
        if (nativeLibraryDir.isBlank()) return emptyList()
        val dir = File(nativeLibraryDir)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && (it.name.endsWith(".so") || it.name.contains(".so.")) }
            ?.sortedBy { it.name.lowercase(Locale.ROOT) }
            ?.map { f ->
                CustomSoFileEntry(
                    fileName = f.name,
                    absolutePath = f.absolutePath,
                    bucket = "bundled_apk_arm64",
                    sizeBytes = f.length(),
                    isSymlink = false,
                    inspection = null
                )
            }
            .orEmpty()
    }

    fun deleteCustomSoFile(absolutePath: String): Boolean {
        val f = File(absolutePath)
        return runCatching { Files.deleteIfExists(f.toPath()) }.getOrDefault(false)
    }

    fun loadCustomGithubRepos(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_CUSTOM_GITHUB_REPOS, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optString(i, "").trim().takeIf { it.contains('/') }
            }.distinct()
        }.getOrDefault(emptyList())
    }

    fun addCustomGithubRepo(context: Context, ownerRepoRaw: String): List<String> {
        val cleaned = ownerRepoRaw.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .trim('/')
        if (!cleaned.contains('/')) return loadCustomGithubRepos(context)
        val current = (loadCustomGithubRepos(context) + cleaned).distinct()
        saveCustomGithubRepos(context, current)
        return current
    }

    fun removeCustomGithubRepo(context: Context, ownerRepo: String): List<String> {
        val updated = loadCustomGithubRepos(context).filterNot { it.equals(ownerRepo, ignoreCase = true) }
        saveCustomGithubRepos(context, updated)
        return updated
    }

    private fun saveCustomGithubRepos(context: Context, repos: List<String>) {
        val arr = JSONArray().apply { repos.forEach { put(it) } }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_GITHUB_REPOS, arr.toString())
            .apply()
    }

    fun fetchCustomGithubRepoReleases(
        cacheDir: File,
        ownerRepo: String,
        forceRefresh: Boolean = false
    ): Result<CustomGithubFeedResult> {
        val cleanRepo = ownerRepo.trim().trim('/')
        val url = "https://api.github.com/repos/$cleanRepo/releases?per_page=15"
        val fetched = UpstreamRepoCacheManager.fetchText(
            cacheDir = cacheDir,
            url = url,
            forceRefresh = forceRefresh,
            acceptHeader = "application/vnd.github+json"
        )
        return fetched.map { res ->
            val assets = mutableListOf<CustomGithubReleaseAsset>()
            runCatching {
                val trimmed = res.bodyText.trim()
                if (trimmed.startsWith("[")) {
                    val arr = JSONArray(trimmed)
                    for (i in 0 until arr.length()) {
                        val rel = arr.optJSONObject(i) ?: continue
                        val tag = rel.optString("tag_name", "").ifBlank { rel.optString("name", "release") }
                        val pub = rel.optString("published_at", "").take(10)
                        val relAssets = rel.optJSONArray("assets") ?: continue
                        for (a in 0 until relAssets.length()) {
                            val asset = relAssets.optJSONObject(a) ?: continue
                            val name = asset.optString("name", "").trim()
                            val dlUrl = asset.optString("browser_download_url", "").trim()
                            if (name.isBlank() || dlUrl.isBlank()) continue
                            val low = name.lowercase(Locale.ROOT)
                            val supported = low.endsWith(".so") || low.contains(".so.") ||
                                low.endsWith(".zip") || low.endsWith(".wcp") ||
                                low.endsWith(".tar.xz") || low.endsWith(".tar.gz") ||
                                low.endsWith(".tar.zst") || low.endsWith(".deb")
                            if (!supported) continue
                            assets += CustomGithubReleaseAsset(
                                ownerRepo = cleanRepo,
                                releaseTag = tag,
                                publishedAt = pub.ifBlank { "—" },
                                assetFileName = name,
                                downloadUrl = dlUrl,
                                sizeBytes = asset.optLong("size", 0L)
                            )
                        }
                    }
                }
            }
            CustomGithubFeedResult(
                ownerRepo = cleanRepo,
                assets = assets,
                fromCache = res.fromCache,
                fromRateLimitFallback = res.fromRateLimitFallback,
                noticeMessage = res.noticeMessage,
                cooldownRemainingSec = res.cooldownRemainingSec
            )
        }
    }

    private fun hasArMagic(file: File): Boolean = runCatching {
        FileInputStream(file).use { fis ->
            val buf = ByteArray(8)
            fis.read(buf) == 8 && String(buf, Charsets.US_ASCII) == "!<arch>\n"
        }
    }.getOrDefault(false)

    private fun hasZipMagic(file: File): Boolean = runCatching {
        FileInputStream(file).use { fis ->
            val buf = ByteArray(2)
            fis.read(buf) == 2 && buf[0] == 'P'.code.toByte() && buf[1] == 'K'.code.toByte()
        }
    }.getOrDefault(false)

    private fun unzipToDirectory(zipFile: File, destDir: File) {
        destDir.mkdirs()
        var entryCount = 0
        FileInputStream(zipFile).use { fis ->
            ZipInputStream(fis).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    entryCount++
                    if (entryCount > 4096) {
                        throw SecurityException("Archive exceeded maximum entry limit.")
                    }
                    if (!entry.isDirectory) {
                        val rel = entry.name.replace('\\', '/').trimStart('/')
                        if (RootfsSafeIo.isArchiveEntryPathSafe(rel)) {
                            val out = File(destDir, rel)
                            if (RootfsSafeIo.isPathWithinRoot(destDir, out)) {
                                out.parentFile?.mkdirs()
                                FileOutputStream(out).use { fos -> zis.copyTo(fos, 32768) }
                            } else {
                                throw SecurityException("Archive entry escaped destination dir: ${entry.name}")
                            }
                        } else {
                            throw SecurityException("Rejected unsafe archive entry path: ${entry.name}")
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
    }
}
