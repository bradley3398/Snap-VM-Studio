package com.ruralerides.snapvm.engine

import java.util.Locale

/**
 * Result of assembling 16-bit x86 assembly or raw hex into a 512-byte bootable MBR sector.
 */
data class SnapCoreAssembleResult(
    val success: Boolean,
    val bootSector: ByteArray? = null,
    val codeByteLength: Int = 0,
    val errorMessage: String? = null,
    val listingLines: List<String> = emptyList()
)

/**
 * Clean-room, two-pass 16-bit Real-Mode x86 Micro-Assembler + Raw Hex Boot Sector Builder.
 * Supports authentic 16-bit x86 assembly (`ORG`, labels, `MOV`, `XOR`, `ADD`, `SUB`, `CMP`, `INC`, `DEC`,
 * `PUSH`, `POP`, `INT`, `IN`, `OUT`, `JMP`, `JZ`/`JE`, `JNZ`/`JNE`, `CALL`, `RET`, `LODSB`, `STOSB`,
 * `CLI`, `STI`, `HLT`, `NOP`, `DB`, `DW`) as well as raw hex bytes, auto-padding to 512 bytes with 0x55AA.
 */
object SnapCoreMicroAssembler {

    const val DEFAULT_SANDBOX_ASM: String = """; SnapCore-x86 Boot Sector Sandbox (16-bit Real Mode)
; Auto-assembled to 512 bytes with 0x55AA MBR signature!
ORG 0x7C00

start:
    CLI
    XOR AX, AX
    MOV DS, AX
    MOV ES, AX
    MOV SS, AX
    MOV SP, 0x7C00
    STI

    ; Set 80x25 Color Text Mode (INT 10h AH=00 AL=03)
    MOV AX, 0x0003
    INT 0x10

    ; Print greeting to VGA & COM1 Serial (0x3F8)
    MOV SI, msg_banner
    CALL print_str

    ; Trigger a short PC Speaker tone via PIT Ch2 (0x42) + Port 0x61
    MOV AL, 0xB6
    OUT 0x43, AL
    MOV AX, 0x0550
    OUT 0x42, AL
    MOV AL, AH
    OUT 0x42, AL
    IN AL, 0x61
    OR AL, 0x03
    OUT 0x61, AL
    MOV CX, 0x1FFF
beep_delay:
    DEC CX
    JNZ beep_delay
    IN AL, 0x61
    AND AL, 0xFC
    OUT 0x61, AL

    ; Echo keyboard or COM1 input forever
echo_loop:
    MOV AH, 0x00
    INT 0x16
    MOV AH, 0x0E
    MOV BX, 0x000E
    INT 0x10
    MOV DX, 0x03F8
    OUT DX, AL
    JMP echo_loop

print_str:
    LODSB
    OR AL, AL
    JZ print_done
    MOV AH, 0x0E
    MOV BX, 0x000B
    INT 0x10
    MOV DX, 0x03F8
    OUT DX, AL
    JMP print_str
print_done:
    RET

msg_banner:
    DB "=== SnapCore Boot Sector Sandbox ===", 0x0D, 0x0A
    DB "Real 16-bit x86 MBR assembled live @ 0x7C00!", 0x0D, 0x0A
    DB "PC Speaker + VGA INT 10h + COM1 0x3F8 active.", 0x0D, 0x0A
    DB "Type below to echo to VGA & COM1 > ", 0
"""

    fun buildDefaultSandboxBootSector(): ByteArray {
        val result = assemble(DEFAULT_SANDBOX_ASM, rawHexMode = false)
        return result.bootSector ?: SnapCoreBootRomAssembler.buildInteractiveShellBootSector()
    }

    fun assemble(source: String, rawHexMode: Boolean = false): SnapCoreAssembleResult {
        return if (rawHexMode) assembleRawHex(source) else assembleX86(source)
    }

    private fun assembleRawHex(source: String): SnapCoreAssembleResult {
        val cleaned = source
            .lines()
            .joinToString(" ") { line -> line.substringBefore(";").substringBefore("//") }
            .replace("0x", "", ignoreCase = true)
            .replace(",", " ")
            .trim()
        if (cleaned.isEmpty()) {
            return SnapCoreAssembleResult(success = false, errorMessage = "Hex input is empty.")
        }
        val tokens = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        val bytes = mutableListOf<Byte>()
        for ((idx, tok) in tokens.withIndex()) {
            if (tok.length > 2) {
                return SnapCoreAssembleResult(
                    success = false,
                    errorMessage = "Invalid hex byte '$tok' at token #${idx + 1} (expected 2-digit hex like B8 or 0xB8)."
                )
            }
            val parsed = tok.toIntOrNull(16)
                ?: return SnapCoreAssembleResult(
                    success = false,
                    errorMessage = "Invalid hex token '$tok' at position #${idx + 1}."
                )
            bytes.add((parsed and 0xFF).toByte())
        }
        if (bytes.size > 510) {
            return SnapCoreAssembleResult(
                success = false,
                errorMessage = "Boot sector payload is ${bytes.size} bytes (max 510 bytes before 0x55AA signature)."
            )
        }
        val sector = ByteArray(512)
        for (i in bytes.indices) sector[i] = bytes[i]
        sector[510] = 0x55
        sector[511] = 0xAA.toByte()
        return SnapCoreAssembleResult(
            success = true,
            bootSector = sector,
            codeByteLength = bytes.size,
            listingLines = listOf("RAW HEX: ${bytes.size} bytes + 0x55AA signature -> 512-byte MBR ready.")
        )
    }

    private data class Fixup(
        val offsetInCode: Int,
        val label: String,
        val kind: FixupKind,
        val lineNo: Int
    )

    private enum class FixupKind { REL8, REL16, ABS16 }

    private val REG16 = mapOf(
        "AX" to 0, "CX" to 1, "DX" to 2, "BX" to 3,
        "SP" to 4, "BP" to 5, "SI" to 6, "DI" to 7
    )
    private val REG8 = mapOf(
        "AL" to 0, "CL" to 1, "DL" to 2, "BL" to 3,
        "AH" to 4, "CH" to 5, "DH" to 6, "BH" to 7
    )
    private val SEG_REG = mapOf("ES" to 0, "CS" to 1, "SS" to 2, "DS" to 3)

    private fun assembleX86(source: String): SnapCoreAssembleResult {
        var origin = 0x7C00
        val code = mutableListOf<Byte>()
        val labels = mutableMapOf<String, Int>()
        val fixups = mutableListOf<Fixup>()
        val listing = mutableListOf<String>()

        fun emit(vararg values: Int) {
            for (v in values) code.add((v and 0xFF).toByte())
        }

        fun emit16(v: Int) {
            emit(v and 0xFF, (v ushr 8) and 0xFF)
        }

        val lines = source.lines()
        for ((index, rawLine) in lines.withIndex()) {
            val lineNo = index + 1
            val stripped = stripCommentRespectingStrings(rawLine).trim()
            if (stripped.isEmpty()) continue

            var rest = stripped
            // Handle optional leading label:
            val colonIdx = findLabelColon(rest)
            if (colonIdx >= 0) {
                val labelName = rest.substring(0, colonIdx).trim()
                if (labelName.isEmpty() || !labelName.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                    return SnapCoreAssembleResult(false, errorMessage = "Line $lineNo: Invalid label '$labelName'.")
                }
                labels[labelName.lowercase(Locale.US)] = origin + code.size
                rest = rest.substring(colonIdx + 1).trim()
                if (rest.isEmpty()) continue
            }

            val startOffset = code.size
            val spaceIdx = rest.indexOfFirst { it.isWhitespace() }
            val mnemonic = (if (spaceIdx < 0) rest else rest.substring(0, spaceIdx)).uppercase(Locale.US)
            val operandStr = if (spaceIdx < 0) "" else rest.substring(spaceIdx + 1).trim()

            try {
                when (mnemonic) {
                    "ORG" -> {
                        val v = parseNumber(operandStr) ?: error("Invalid ORG address '$operandStr'")
                        origin = v and 0xFFFF
                    }
                    "DB" -> {
                        val items = splitOperandsRespectingStrings(operandStr)
                        if (items.isEmpty()) error("DB requires at least one byte or string")
                        for (item in items) {
                            val t = item.trim()
                            if ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("'") && t.endsWith("'"))) {
                                val inner = t.substring(1, t.length - 1)
                                for (ch in inner) emit(ch.code and 0xFF)
                            } else {
                                val num = parseNumber(t) ?: error("Invalid DB value '$t'")
                                emit(num and 0xFF)
                            }
                        }
                    }
                    "DW" -> {
                        val items = splitOperandsRespectingStrings(operandStr)
                        for (item in items) {
                            val t = item.trim()
                            val num = parseNumber(t)
                            if (num != null) {
                                emit16(num)
                            } else {
                                fixups.add(Fixup(code.size, t.lowercase(Locale.US), FixupKind.ABS16, lineNo))
                                emit16(0)
                            }
                        }
                    }
                    "NOP" -> emit(0x90)
                    "CLI" -> emit(0xFA)
                    "STI" -> emit(0xFB)
                    "CLD" -> emit(0xFC)
                    "STD" -> emit(0xFD)
                    "HLT" -> emit(0xF4)
                    "RET" -> emit(0xC3)
                    "IRET" -> emit(0xCF)
                    "LODSB" -> emit(0xAC)
                    "LODSW" -> emit(0xAD)
                    "STOSB" -> emit(0xAA)
                    "STOSW" -> emit(0xAB)
                    "MOVSB" -> emit(0xA4)
                    "INT" -> {
                        val n = parseNumber(operandStr) ?: error("Invalid INT vector '$operandStr'")
                        emit(0xCD, n and 0xFF)
                    }
                    "PUSH" -> {
                        val op = operandStr.uppercase(Locale.US)
                        when {
                            op in REG16 -> emit(0x50 + REG16.getValue(op))
                            op == "ES" -> emit(0x06)
                            op == "CS" -> emit(0x0E)
                            op == "SS" -> emit(0x16)
                            op == "DS" -> emit(0x1E)
                            else -> error("Unsupported PUSH operand '$operandStr'")
                        }
                    }
                    "POP" -> {
                        val op = operandStr.uppercase(Locale.US)
                        when {
                            op in REG16 -> emit(0x58 + REG16.getValue(op))
                            op == "ES" -> emit(0x07)
                            op == "SS" -> emit(0x17)
                            op == "DS" -> emit(0x1F)
                            else -> error("Unsupported POP operand '$operandStr'")
                        }
                    }
                    "INC" -> {
                        val op = operandStr.uppercase(Locale.US)
                        when {
                            op in REG16 -> emit(0x40 + REG16.getValue(op))
                            op in REG8 -> emit(0xFE, 0xC0 + REG8.getValue(op))
                            else -> error("Unsupported INC operand '$operandStr'")
                        }
                    }
                    "DEC" -> {
                        val op = operandStr.uppercase(Locale.US)
                        when {
                            op in REG16 -> emit(0x48 + REG16.getValue(op))
                            op in REG8 -> emit(0xFE, 0xC8 + REG8.getValue(op))
                            else -> error("Unsupported DEC operand '$operandStr'")
                        }
                    }
                    "MOV" -> {
                        val ops = splitOperandsRespectingStrings(operandStr)
                        if (ops.size != 2) error("MOV requires 2 operands")
                        val dst = ops[0].trim().uppercase(Locale.US)
                        val srcRaw = ops[1].trim()
                        val src = srcRaw.uppercase(Locale.US)
                        when {
                            dst in SEG_REG && src in REG16 -> {
                                emit(0x8E, 0xC0 or (SEG_REG.getValue(dst) shl 3) or REG16.getValue(src))
                            }
                            dst in REG16 && src in SEG_REG -> {
                                emit(0x8C, 0xC0 or (SEG_REG.getValue(src) shl 3) or REG16.getValue(dst))
                            }
                            dst in REG16 && src in REG16 -> {
                                emit(0x89, 0xC0 or (REG16.getValue(src) shl 3) or REG16.getValue(dst))
                            }
                            dst in REG8 && src in REG8 -> {
                                emit(0x88, 0xC0 or (REG8.getValue(src) shl 3) or REG8.getValue(dst))
                            }
                            dst in REG16 -> {
                                emit(0xB8 + REG16.getValue(dst))
                                val imm = parseNumber(srcRaw)
                                if (imm != null) {
                                    emit16(imm)
                                } else {
                                    fixups.add(Fixup(code.size, srcRaw.lowercase(Locale.US), FixupKind.ABS16, lineNo))
                                    emit16(0)
                                }
                            }
                            dst in REG8 -> {
                                val imm = parseNumber(srcRaw) ?: error("MOV $dst requires immediate byte, got '$srcRaw'")
                                emit(0xB0 + REG8.getValue(dst), imm and 0xFF)
                            }
                            else -> error("Unsupported MOV '$dst, $srcRaw'")
                        }
                    }
                    "XOR", "OR", "AND", "ADD", "SUB", "CMP" -> {
                        val ops = splitOperandsRespectingStrings(operandStr)
                        if (ops.size != 2) error("$mnemonic requires 2 operands")
                        val dst = ops[0].trim().uppercase(Locale.US)
                        val srcRaw = ops[1].trim()
                        val src = srcRaw.uppercase(Locale.US)
                        val aluRegOp8 = mapOf("ADD" to 0x00, "OR" to 0x08, "AND" to 0x20, "SUB" to 0x28, "XOR" to 0x30, "CMP" to 0x38)
                        val aluRegOp16 = mapOf("ADD" to 0x01, "OR" to 0x09, "AND" to 0x21, "SUB" to 0x29, "XOR" to 0x31, "CMP" to 0x39)
                        val aluAlImm = mapOf("ADD" to 0x04, "OR" to 0x0C, "AND" to 0x24, "SUB" to 0x2C, "XOR" to 0x34, "CMP" to 0x3C)
                        val aluSubOp = mapOf("ADD" to 0, "OR" to 1, "AND" to 4, "SUB" to 5, "XOR" to 6, "CMP" to 7)
                        when {
                            dst in REG16 && src in REG16 -> {
                                emit(aluRegOp16.getValue(mnemonic), 0xC0 or (REG16.getValue(src) shl 3) or REG16.getValue(dst))
                            }
                            dst in REG8 && src in REG8 -> {
                                emit(aluRegOp8.getValue(mnemonic), 0xC0 or (REG8.getValue(src) shl 3) or REG8.getValue(dst))
                            }
                            dst == "AL" -> {
                                val imm = parseNumber(srcRaw) ?: error("Invalid immediate '$srcRaw'")
                                emit(aluAlImm.getValue(mnemonic), imm and 0xFF)
                            }
                            dst in REG8 -> {
                                val imm = parseNumber(srcRaw) ?: error("Invalid immediate '$srcRaw'")
                                emit(0x80, 0xC0 or (aluSubOp.getValue(mnemonic) shl 3) or REG8.getValue(dst), imm and 0xFF)
                            }
                            dst in REG16 -> {
                                val imm = parseNumber(srcRaw) ?: error("Invalid immediate '$srcRaw'")
                                emit(0x81, 0xC0 or (aluSubOp.getValue(mnemonic) shl 3) or REG16.getValue(dst))
                                emit16(imm)
                            }
                            else -> error("Unsupported $mnemonic '$dst, $srcRaw'")
                        }
                    }
                    "IN" -> {
                        val ops = splitOperandsRespectingStrings(operandStr)
                        if (ops.size != 2) error("IN requires 2 operands (e.g., IN AL, 0x61 or IN AL, DX)")
                        val dst = ops[0].trim().uppercase(Locale.US)
                        val src = ops[1].trim().uppercase(Locale.US)
                        if (dst != "AL") error("IN supports AL destination")
                        if (src == "DX") {
                            emit(0xEC)
                        } else {
                            val port = parseNumber(ops[1].trim()) ?: error("Invalid IN port '${ops[1]}'")
                            emit(0xE4, port and 0xFF)
                        }
                    }
                    "OUT" -> {
                        val ops = splitOperandsRespectingStrings(operandStr)
                        if (ops.size != 2) error("OUT requires 2 operands (e.g., OUT 0x61, AL or OUT DX, AL)")
                        val dst = ops[0].trim().uppercase(Locale.US)
                        val src = ops[1].trim().uppercase(Locale.US)
                        if (src != "AL") error("OUT supports AL source")
                        if (dst == "DX") {
                            emit(0xEE)
                        } else {
                            val port = parseNumber(ops[0].trim()) ?: error("Invalid OUT port '${ops[0]}'")
                            emit(0xE6, port and 0xFF)
                        }
                    }
                    "JMP" -> {
                        emit(0xE9)
                        fixups.add(Fixup(code.size, operandStr.lowercase(Locale.US), FixupKind.REL16, lineNo))
                        emit16(0)
                    }
                    "CALL" -> {
                        emit(0xE8)
                        fixups.add(Fixup(code.size, operandStr.lowercase(Locale.US), FixupKind.REL16, lineNo))
                        emit16(0)
                    }
                    "JZ", "JE" -> {
                        emit(0x74)
                        fixups.add(Fixup(code.size, operandStr.lowercase(Locale.US), FixupKind.REL8, lineNo))
                        emit(0)
                    }
                    "JNZ", "JNE" -> {
                        emit(0x75)
                        fixups.add(Fixup(code.size, operandStr.lowercase(Locale.US), FixupKind.REL8, lineNo))
                        emit(0)
                    }
                    "JC", "JB" -> {
                        emit(0x72)
                        fixups.add(Fixup(code.size, operandStr.lowercase(Locale.US), FixupKind.REL8, lineNo))
                        emit(0)
                    }
                    "JNC", "JAE" -> {
                        emit(0x73)
                        fixups.add(Fixup(code.size, operandStr.lowercase(Locale.US), FixupKind.REL8, lineNo))
                        emit(0)
                    }
                    "LOOP" -> {
                        emit(0xE2)
                        fixups.add(Fixup(code.size, operandStr.lowercase(Locale.US), FixupKind.REL8, lineNo))
                        emit(0)
                    }
                    else -> error("Unknown instruction '$mnemonic'")
                }
            } catch (e: IllegalStateException) {
                return SnapCoreAssembleResult(false, errorMessage = "Line $lineNo: ${e.message}")
            }

            if (code.size > startOffset) {
                val hexBytes = (startOffset until minOf(code.size, startOffset + 6))
                    .joinToString(" ") { String.format(Locale.US, "%02X", code[it].toInt() and 0xFF) }
                listing.add(String.format(Locale.US, "%04X: %-18s %s", origin + startOffset, hexBytes, stripped))
            }
        }

        // Pass 2: resolve label fixups
        for (fx in fixups) {
            val target = labels[fx.label]
                ?: return SnapCoreAssembleResult(false, errorMessage = "Line ${fx.lineNo}: Undefined label '${fx.label}'.")
            when (fx.kind) {
                FixupKind.REL8 -> {
                    val rel = target - (origin + fx.offsetInCode + 1)
                    if (rel < -128 || rel > 127) {
                        return SnapCoreAssembleResult(
                            false,
                            errorMessage = "Line ${fx.lineNo}: Short jump to '${fx.label}' out of range ($rel bytes)."
                        )
                    }
                    code[fx.offsetInCode] = (rel and 0xFF).toByte()
                }
                FixupKind.REL16 -> {
                    val rel = target - (origin + fx.offsetInCode + 2)
                    code[fx.offsetInCode] = (rel and 0xFF).toByte()
                    code[fx.offsetInCode + 1] = ((rel ushr 8) and 0xFF).toByte()
                }
                FixupKind.ABS16 -> {
                    code[fx.offsetInCode] = (target and 0xFF).toByte()
                    code[fx.offsetInCode + 1] = ((target ushr 8) and 0xFF).toByte()
                }
            }
        }

        if (code.size > 510) {
            return SnapCoreAssembleResult(
                success = false,
                errorMessage = "Assembled code is ${code.size} bytes (exceeds 510-byte MBR limit before 0x55AA)."
            )
        }

        val sector = ByteArray(512)
        for (i in code.indices) sector[i] = code[i]
        sector[510] = 0x55
        sector[511] = 0xAA.toByte()

        return SnapCoreAssembleResult(
            success = true,
            bootSector = sector,
            codeByteLength = code.size,
            listingLines = listing
        )
    }

    private fun stripCommentRespectingStrings(line: String): String {
        var inDouble = false
        var inSingle = false
        for (i in line.indices) {
            val c = line[i]
            if (c == '"' && !inSingle) inDouble = !inDouble
            else if (c == '\'' && !inDouble) inSingle = !inSingle
            else if (c == ';' && !inDouble && !inSingle) return line.substring(0, i)
        }
        return line
    }

    private fun findLabelColon(line: String): Int {
        var inDouble = false
        var inSingle = false
        for (i in line.indices) {
            val c = line[i]
            if (c == '"' && !inSingle) inDouble = !inDouble
            else if (c == '\'' && !inDouble) inSingle = !inSingle
            else if (c == ':' && !inDouble && !inSingle) return i
        }
        return -1
    }

    private fun splitOperandsRespectingStrings(s: String): List<String> {
        if (s.isBlank()) return emptyList()
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var inDouble = false
        var inSingle = false
        for (c in s) {
            if (c == '"' && !inSingle) {
                inDouble = !inDouble
                cur.append(c)
            } else if (c == '\'' && !inDouble) {
                inSingle = !inSingle
                cur.append(c)
            } else if (c == ',' && !inDouble && !inSingle) {
                result.add(cur.toString().trim())
                cur.setLength(0)
            } else {
                cur.append(c)
            }
        }
        if (cur.isNotEmpty()) result.add(cur.toString().trim())
        return result
    }

    private fun parseNumber(token: String): Int? {
        val t = token.trim()
        if (t.isEmpty()) return null
        if (t.length == 3 && t.startsWith("'") && t.endsWith("'")) {
            return t[1].code
        }
        return when {
            t.startsWith("0x", ignoreCase = true) -> t.substring(2).toIntOrNull(16)
            t.endsWith("h", ignoreCase = true) && t.length > 1 && t.first().isDigit() ->
                t.dropLast(1).toIntOrNull(16)
            t.startsWith("0b", ignoreCase = true) -> t.substring(2).toIntOrNull(2)
            else -> t.toIntOrNull(10)
        }
    }
}
