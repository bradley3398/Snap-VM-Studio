package com.ruralerides.snapvm.core.display

import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Modular **Xlorie** native engine adapter (DRI3 + Present + `AHardwareBuffer`).
 *
 * Automatically detects and validates a verified, 16 KB-aligned `libXlorie.so` (either bundled
 * in `nativeLibraryDir` or imported on-demand into `filesDir/runtimes/xlorie/`), keeping the base
 * APK slim. When `libXlorie.so` is absent or fails ELF64 16 KB alignment verification, seamlessly
 * falls back to SnapVM's C++-accelerated [WinlatorXServer] + [SnapNativeSurfaceBlitter] path.
 */
object XlorieNativeEngineAdapter {

    const val XLORIE_SO_NAME = "libXlorie.so"
    const val REQUIRED_PAGE_ALIGNMENT_BYTES = 0x4000L // 16 KB ELF LOAD alignment

    enum class X11PresentationBackend(val id: String, val label: String) {
        XLORIE_DRI3_AHB("xlorie_dri3_ahb", "Xlorie Native (DRI3 + Present + AHardwareBuffer)"),
        WINLATOR_NATIVE_BLITTER("winlator_native_blitter", "WinlatorXServer + C++ ANativeWindow Blitter"),
        WINLATOR_JVM_SAFE("winlator_jvm_safe", "WinlatorXServer Safe Double-Buffer")
    }

    data class ElfAlignmentCheck(
        val validElf64: Boolean,
        val minLoadAlignBytes: Long,
        val is16KbAligned: Boolean,
        val reason: String
    )

    data class XlorieProbeStatus(
        val selectedBackend: X11PresentationBackend,
        val xlorieSoPath: String?,
        val xlorieVerified16Kb: Boolean,
        val dri3PresentSupported: Boolean,
        val nativeBlitterReady: Boolean,
        val reason: String
    )

    /**
     * Pure-Kotlin ELF64 `PT_LOAD` segment alignment inspector (zero external tools required).
     * Verifies magic `\x7FELF`, 64-bit class (`EI_CLASS == 2`), little-endian (`EI_DATA == 1`),
     * and checks every `PT_LOAD` program header has `p_align >= 0x4000` (16 KB).
     */
    fun inspectElf64LoadAlignment(soFile: File): ElfAlignmentCheck {
        if (!soFile.exists() || !soFile.isFile || soFile.length() < 64L) {
            return ElfAlignmentCheck(false, 0L, false, "File missing or smaller than ELF64 header.")
        }
        return runCatching {
            val header = ByteArray(64)
            FileInputStream(soFile).use { input ->
                if (input.read(header) < 64) {
                    return ElfAlignmentCheck(false, 0L, false, "Truncated ELF64 header.")
                }
                val isElf = header[0] == 0x7F.toByte() && header[1] == 'E'.code.toByte() &&
                    header[2] == 'L'.code.toByte() && header[3] == 'F'.code.toByte()
                if (!isElf) return ElfAlignmentCheck(false, 0L, false, "Not an ELF binary.")
                val eiClass = header[4].toInt() and 0xFF
                val eiData = header[5].toInt() and 0xFF
                if (eiClass != 2 || eiData != 1) {
                    return ElfAlignmentCheck(false, 0L, false, "Expected 64-bit little-endian ELF (arm64-v8a).")
                }
                val hdrBuf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                val phoff = hdrBuf.getLong(32)
                val phentsize = hdrBuf.getShort(54).toInt() and 0xFFFF
                val phnum = hdrBuf.getShort(56).toInt() and 0xFFFF
                if (phoff <= 0L || phentsize < 56 || phnum <= 0 || phnum > 128) {
                    return ElfAlignmentCheck(false, 0L, false, "Invalid ELF64 program header table.")
                }
                val tableSize = phentsize * phnum
                if (phoff + tableSize > soFile.length()) {
                    return ElfAlignmentCheck(false, 0L, false, "ELF64 program headers exceed file length.")
                }
                val ch = input.channel
                ch.position(phoff)
                val phBuf = ByteBuffer.allocate(tableSize).order(ByteOrder.LITTLE_ENDIAN)
                while (phBuf.hasRemaining()) {
                    if (ch.read(phBuf) <= 0) break
                }
                phBuf.flip()
                var minAlign = Long.MAX_VALUE
                var foundLoad = false
                for (i in 0 until phnum) {
                    val base = i * phentsize
                    val pType = phBuf.getInt(base)
                    if (pType == 1) { // PT_LOAD
                        foundLoad = true
                        val pAlign = phBuf.getLong(base + 48)
                        if (pAlign < minAlign) minAlign = pAlign
                    }
                }
                if (!foundLoad) {
                    return ElfAlignmentCheck(true, 0L, false, "No PT_LOAD segments found.")
                }
                val aligned = minAlign >= REQUIRED_PAGE_ALIGNMENT_BYTES
                ElfAlignmentCheck(
                    validElf64 = true,
                    minLoadAlignBytes = minAlign,
                    is16KbAligned = aligned,
                    reason = if (aligned) {
                        "Verified 16 KB aligned ELF64 (min PT_LOAD p_align=0x${minAlign.toString(16)})."
                    } else {
                        "Rejected non-16KB ELF64 (min PT_LOAD p_align=0x${minAlign.toString(16)} < 0x4000)."
                    }
                )
            }
        }.getOrElse { err ->
            ElfAlignmentCheck(false, 0L, false, "ELF inspection failed: ${err.message}")
        }
    }

    fun probeXlorieOrFallback(
        nativeLibraryDir: File?,
        filesDir: File?,
        nativeBlitterReady: Boolean = NativeDisplayJniBridge.isNativeLoaded
    ): XlorieProbeStatus {
        val candidates = listOfNotNull(
            nativeLibraryDir?.let { File(it, XLORIE_SO_NAME) },
            filesDir?.let { File(it, "runtimes/xlorie/$XLORIE_SO_NAME") }
        )
        for (candidate in candidates) {
            if (!candidate.exists() || !candidate.isFile) continue
            val align = inspectElf64LoadAlignment(candidate)
            if (align.validElf64 && align.is16KbAligned) {
                return XlorieProbeStatus(
                    selectedBackend = X11PresentationBackend.XLORIE_DRI3_AHB,
                    xlorieSoPath = candidate.absolutePath,
                    xlorieVerified16Kb = true,
                    dri3PresentSupported = true,
                    nativeBlitterReady = nativeBlitterReady,
                    reason = "Verified 16 KB-aligned $XLORIE_SO_NAME found at ${candidate.name}; DRI3 + Present + AHardwareBuffer enabled."
                )
            }
        }
        return if (nativeBlitterReady) {
            XlorieProbeStatus(
                selectedBackend = X11PresentationBackend.WINLATOR_NATIVE_BLITTER,
                xlorieSoPath = null,
                xlorieVerified16Kb = false,
                dri3PresentSupported = false,
                nativeBlitterReady = true,
                reason = "Optional libXlorie.so not installed; using C++ ANativeWindow/AHardwareBuffer blitter in WinlatorXServer."
            )
        } else {
            XlorieProbeStatus(
                selectedBackend = X11PresentationBackend.WINLATOR_JVM_SAFE,
                xlorieSoPath = null,
                xlorieVerified16Kb = false,
                dri3PresentSupported = false,
                nativeBlitterReady = false,
                reason = "Optional libXlorie.so not installed; using safe double-buffered WinlatorXServer."
            )
        }
    }
}
