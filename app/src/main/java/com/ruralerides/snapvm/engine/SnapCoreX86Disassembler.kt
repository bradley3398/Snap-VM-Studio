package com.ruralerides.snapvm.engine

import java.util.Locale

/**
 * Display shader modes supported by the SnapCore VGA/GOP viewport.
 */
enum class SnapCoreDisplayShader(val id: String, val label: String) {
    CRISP_PIXEL("CRISP", "Crisp Pixel"),
    CRT_SCANLINES("CRT", "CRT Scanlines"),
    GREEN_PHOSPHOR("GREEN", "Green Phosphor"),
    AMBER_PHOSPHOR("AMBER", "Amber Phosphor")
}

/**
 * One-click insertable x86 assembly template for the Boot Sector Sandbox Helper.
 */
data class SnapCoreAsmTemplate(
    val id: String,
    val title: String,
    val subtitle: String,
    val code: String
)

/**
 * Plain-English instruction decode result for the live `CS:IP` x86 Reference Helper.
 */
data class DecodedX86Instruction(
    val addressHex: String,
    val rawBytesHex: String,
    val mnemonic: String,
    val plainEnglish: String
)

/**
 * Real x86-16/32 instruction decoder + CPU flag explainer + 5 bootable assembly templates
 * for the SnapCore Boot Sector Sandbox Reference Helper.
 */
object SnapCoreX86Disassembler {

    fun decodeAt(cpu: SnapCoreX86Cpu, seg: Int = cpu.cs, off: Int = cpu.ip): DecodedX86Instruction {
        val linearAddr = if (cpu.protectedModeEnabled) off else (((seg and 0xFFFF) shl 4) + (off and 0xFFFF)) and 0xFFFFF
        val b0 = cpu.read8(linearAddr)
        val b1 = cpu.read8(linearAddr + 1)
        val b2 = cpu.read8(linearAddr + 2)
        val addrHex = String.format(Locale.US, "%04X:%04X (0x%05X)", seg and 0xFFFF, off and 0xFFFF, linearAddr)

        val reg16Names = arrayOf("AX", "CX", "DX", "BX", "SP", "BP", "SI", "DI")
        val reg8Names = arrayOf("AL", "CL", "DL", "BL", "AH", "CH", "DH", "BH")

        val (len, mnem, desc) = when {
            b0 == 0x90 -> Triple(1, "NOP", "No operation — advances instruction pointer by 1 byte.")
            b0 == 0xFA -> Triple(1, "CLI", "Clear Interrupt Flag (IF=0) to disable maskable hardware IRQs.")
            b0 == 0xFB -> Triple(1, "STI", "Set Interrupt Flag (IF=1) to enable maskable hardware IRQs.")
            b0 == 0xFC -> Triple(1, "CLD", "Clear Direction Flag (DF=0) so string ops auto-increment SI/DI.")
            b0 == 0xFD -> Triple(1, "STD", "Set Direction Flag (DF=1) so string ops auto-decrement SI/DI.")
            b0 == 0xF4 -> Triple(1, "HLT", "Halt CPU execution until the next keyboard/timer interrupt.")
            b0 == 0xC3 -> Triple(1, "RET", "Pop return IP from stack SS:SP and return from subroutine.")
            b0 == 0xCF -> Triple(1, "IRET", "Return from interrupt handler (pops IP, CS, and FLAGS).")
            b0 == 0xAC -> Triple(1, "LODSB", "Load byte at [DS:SI] into AL and advance SI.")
            b0 == 0xAA -> Triple(1, "STOSB", "Store AL into [ES:DI] (VRAM/buffer) and advance DI.")
            b0 == 0xCD -> {
                val vec = String.format(Locale.US, "0x%02X", b1)
                val hint = when (b1) {
                    0x10 -> "Call BIOS Video Services (set VGA mode, print teletype, write pixel)."
                    0x12 -> "Query BIOS conventional RAM size (returns 640 KB in AX)."
                    0x13 -> "Call BIOS Disk Services (read sectors from fd0/hd0/cd0)."
                    0x15 -> "Call BIOS System Services (extended RAM / E801 / A20)."
                    0x16 -> "Call BIOS Keyboard Services (wait/poll key from queue)."
                    0x1A -> "Read Real-Time Clock tick counter into CX:DX."
                    else -> "Invoke software interrupt vector $vec."
                }
                Triple(2, "INT $vec", hint)
            }
            b0 in 0xB0..0xB7 -> {
                val r = reg8Names[b0 - 0xB0]
                Triple(2, "MOV $r, 0x${String.format(Locale.US, "%02X", b1)}", "Load 8-bit immediate 0x${String.format(Locale.US, "%02X", b1)} into $r.")
            }
            b0 in 0xB8..0xBF -> {
                val r = reg16Names[b0 - 0xB8]
                val imm16 = b1 or (b2 shl 8)
                Triple(3, "MOV $r, 0x${String.format(Locale.US, "%04X", imm16)}", "Load 16-bit immediate 0x${String.format(Locale.US, "%04X", imm16)} into $r.")
            }
            b0 in 0x40..0x47 -> Triple(1, "INC ${reg16Names[b0 - 0x40]}", "Increment 16-bit register ${reg16Names[b0 - 0x40]} by 1.")
            b0 in 0x48..0x4F -> Triple(1, "DEC ${reg16Names[b0 - 0x48]}", "Decrement 16-bit register ${reg16Names[b0 - 0x48]} by 1 and update ZF/SF.")
            b0 in 0x50..0x57 -> Triple(1, "PUSH ${reg16Names[b0 - 0x50]}", "Push ${reg16Names[b0 - 0x50]} onto the stack (SS:SP -= 2).")
            b0 in 0x58..0x5F -> Triple(1, "POP ${reg16Names[b0 - 0x58]}", "Pop 16-bit word from stack into ${reg16Names[b0 - 0x58]}.")
            b0 == 0x74 -> Triple(2, "JZ/JE rel8", "Jump short if Zero Flag (ZF=1) is set.")
            b0 == 0x75 -> Triple(2, "JNZ/JNE rel8", "Jump short if Zero Flag (ZF=0) is clear.")
            b0 == 0xEB -> Triple(2, "JMP short", "Unconditional short relative jump.")
            b0 == 0xE9 -> Triple(3, "JMP near", "Unconditional 16-bit relative jump.")
            b0 == 0xE8 -> Triple(3, "CALL near", "Push next IP onto stack and call subroutine.")
            b0 == 0xE2 -> Triple(2, "LOOP rel8", "Decrement CX and branch if CX != 0.")
            b0 == 0xE4 -> Triple(2, "IN AL, 0x${String.format(Locale.US, "%02X", b1)}", "Read 8-bit hardware I/O port 0x${String.format(Locale.US, "%02X", b1)} into AL.")
            b0 == 0xE6 -> Triple(2, "OUT 0x${String.format(Locale.US, "%02X", b1)}, AL", "Write AL to hardware I/O port 0x${String.format(Locale.US, "%02X", b1)} (PIT/Speaker/A20).")
            b0 == 0xEC -> Triple(1, "IN AL, DX", "Read I/O port addressed by DX (e.g., 0x3F8 COM1 RX) into AL.")
            b0 == 0xEE -> Triple(1, "OUT DX, AL", "Write AL to I/O port addressed by DX (e.g., 0x3F8 COM1 TX).")
            b0 == 0x3C -> Triple(2, "CMP AL, 0x${String.format(Locale.US, "%02X", b1)}", "Compare AL against 0x${String.format(Locale.US, "%02X", b1)} and set ZF/CF/SF.")
            b0 == 0x31 -> Triple(2, "XOR r/m16, r16", "Bitwise XOR 16-bit registers (commonly zeroes a register when src == dst).")
            b0 == 0x08 -> Triple(2, "OR r/m8, r8", "Bitwise OR 8-bit registers (commonly tests if AL == 0).")
            b0 == 0x8E -> Triple(2, "MOV sreg, r16", "Load segment register (DS/ES/SS) from 16-bit register.")
            b0 == 0x0F && b1 == 0x20 -> Triple(3, "MOV r32, CR0", "Read Control Register CR0 (PE bit 0 = Protected Mode).")
            b0 == 0x0F && b1 == 0x22 -> Triple(3, "MOV CR0, r32", "Write Control Register CR0 (setting bit 0 switches to 32-bit Protected Mode!).")
            b0 == 0x0F && b1 == 0x01 -> Triple(3, "LGDT / LIDT", "Load Global or Interrupt Descriptor Table Register (GDTR/IDTR).")
            else -> Triple(1, String.format(Locale.US, "OP 0x%02X", b0), "Execute x86 opcode 0x${String.format(Locale.US, "%02X", b0)} at $addrHex.")
        }

        val rawHex = (0 until len).joinToString(" ") {
            String.format(Locale.US, "%02X", cpu.read8(linearAddr + it))
        }
        return DecodedX86Instruction(
            addressHex = addrHex,
            rawBytesHex = rawHex,
            mnemonic = mnem,
            plainEnglish = desc
        )
    }

    fun explainActiveFlags(regs: SnapCoreX86Registers, a20Enabled: Boolean, protectedMode: Boolean): String {
        val active = buildList {
            if (regs.cf) add("CF=1 (Carry/Borrow)")
            if (regs.zf) add("ZF=1 (Last Result Zero / Equal)")
            if (regs.sf) add("SF=1 (Negative Sign)")
            if (regs.of) add("OF=1 (Signed Overflow)")
            if (regs.ifFlag) add("IF=1 (IRQs Enabled)")
            if (regs.df) add("DF=1 (String Decrement)")
            add(if (protectedMode) "CR0.PE=1 (32-bit Protected Mode)" else "CR0.PE=0 (16-bit Real Mode)")
            add(if (a20Enabled) "A20=ON (>1MB Unlocked)" else "A20=OFF (1MB Wrap)")
        }
        return active.joinToString(" • ")
    }

    val TEMPLATES: List<SnapCoreAsmTemplate> = listOf(
        SnapCoreAsmTemplate(
            id = "kbd_echo",
            title = "Keyboard Echo Loop",
            subtitle = "INT 16h wait + INT 10h cyan teletype + COM1 mirror",
            code = """; Keyboard Echo Loop (16-bit Real Mode)
ORG 0x7C00
start:
    CLI
    XOR AX, AX
    MOV DS, AX
    MOV SS, AX
    MOV SP, 0x7C00
    STI
    MOV AX, 0x0003
    INT 0x10
    MOV SI, hdr
    CALL puts
loop_key:
    MOV AH, 0x00
    INT 0x16
    MOV AH, 0x0E
    MOV BX, 0x000B
    INT 0x10
    MOV DX, 0x03F8
    OUT DX, AL
    JMP loop_key
puts:
    LODSB
    OR AL, AL
    JZ done
    MOV AH, 0x0E
    MOV BX, 0x000A
    INT 0x10
    JMP puts
done:
    RET
hdr:
    DB "SnapCore Keyboard Echo Ready > ", 0
"""
        ),
        SnapCoreAsmTemplate(
            id = "vga_bars",
            title = "VGA Color Bars",
            subtitle = "Mode 13h 320x200 256-color rainbow palette stripes",
            code = """; VGA Mode 13h Color Bars
ORG 0x7C00
start:
    MOV AX, 0x0013
    INT 0x10
    MOV AX, 0xA000
    MOV ES, AX
    XOR BX, BX
frame:
    XOR DI, DI
    MOV CX, 64000
pix:
    MOV AX, DI
    ADD AX, BX
    STOSB
    LOOP pix
    INC BX
    JMP frame
"""
        ),
        SnapCoreAsmTemplate(
            id = "speaker_melody",
            title = "PC Speaker Melody",
            subtitle = "Drives PIT Ch2 (0x42/0x43) + Port 0x61 musical triad",
            code = """; PC Speaker 3-Note Melody (PIT 0x42 + Port 0x61)
ORG 0x7C00
start:
    MOV AX, 0x0003
    INT 0x10
    MOV SI, title_txt
    CALL puts
    MOV AL, 0xB6
    OUT 0x43, AL
    ; Note 1: A4 (440 Hz -> divisor 0x0A97)
    MOV AX, 0x0A97
    CALL play_note
    ; Note 2: C#5 (554 Hz -> divisor 0x0869)
    MOV AX, 0x0869
    CALL play_note
    ; Note 3: E5 (659 Hz -> divisor 0x0712)
    MOV AX, 0x0712
    CALL play_note
    HLT
play_note:
    OUT 0x42, AL
    MOV AL, AH
    OUT 0x42, AL
    IN AL, 0x61
    OR AL, 0x03
    OUT 0x61, AL
    MOV CX, 0x9FFF
wait_loop:
    DEC CX
    JNZ wait_loop
    IN AL, 0x61
    AND AL, 0xFC
    OUT 0x61, AL
    RET
puts:
    LODSB
    OR AL, AL
    JZ done
    MOV AH, 0x0E
    MOV BX, 0x000E
    INT 0x10
    JMP puts
done:
    RET
title_txt:
    DB "Playing A-Major Triad on SnapCore PC Speaker!", 0x0D, 0x0A, 0
"""
        ),
        SnapCoreAsmTemplate(
            id = "com1_hello",
            title = "COM1 Serial Hello",
            subtitle = "Streams Bradley Callison banner to UART 0x3F8 & reads RX",
            code = """; COM1 Serial Hello & UART Echo (0x3F8 / 0x3FD)
ORG 0x7C00
start:
    XOR AX, AX
    MOV DS, AX
    MOV SI, msg
tx_loop:
    LODSB
    OR AL, AL
    JZ rx_poll
    MOV DX, 0x03F8
    OUT DX, AL
    MOV AH, 0x0E
    MOV BX, 0x000A
    INT 0x10
    JMP tx_loop
rx_poll:
    MOV DX, 0x03FD
    IN AL, DX
    AND AL, 0x01
    JZ rx_poll
    MOV DX, 0x03F8
    IN AL, DX
    OUT DX, AL
    MOV AH, 0x0E
    MOV BX, 0x000E
    INT 0x10
    JMP rx_poll
msg:
    DB "SnapUEFI COM1 UART Online (Bradley Callison)", 0x0D, 0x0A, 0
"""
        ),
        SnapCoreAsmTemplate(
            id = "multiboot_pm32",
            title = "Multiboot 32-bit Stub",
            subtitle = "Enables Fast A20 (Port 0x92), sets Protected Mode & prints status",
            code = """; Multiboot 32-bit Protected Mode Stub (Fast A20 + CR0.PE)
ORG 0x7C00
start:
    CLI
    XOR AX, AX
    MOV DS, AX
    MOV SS, AX
    MOV SP, 0x7C00
    ; Enable Fast A20 Gate via System Control Port A (0x92)
    IN AL, 0x92
    OR AL, 0x02
    OUT 0x92, AL
    MOV AX, 0x0003
    INT 0x10
    MOV SI, msg_pm
    CALL puts
    ; Switch CPU into 32-bit Protected Mode via SnapCore CR0.PE opcode (0F 20 C0 / 0C 01 / 0F 22 C0)
    DB 0x0F, 0x20, 0xC0
    OR AL, 0x01
    DB 0x0F, 0x22, 0xC0
    HLT
puts:
    LODSB
    OR AL, AL
    JZ done
    MOV AH, 0x0E
    MOV BX, 0x000B
    INT 0x10
    MOV DX, 0x03F8
    OUT DX, AL
    JMP puts
done:
    RET
msg_pm:
    DB "A20 Gate ENABLED -> Entering 32-bit Protected Mode (CR0.PE=1)!", 0x0D, 0x0A, 0
"""
        )
    )
}
